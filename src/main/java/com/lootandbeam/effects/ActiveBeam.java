package com.lootandbeam.effects;

import com.lootandbeam.model.BeamDefinition;
import com.lootandbeam.model.BeamLayer;
import com.lootandbeam.model.EffectRecipe;
import com.lootandbeam.model.ObjectBudget;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import javax.annotation.Nullable;
import net.runelite.api.Client;
import net.runelite.api.coords.LocalPoint;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.game.ItemManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import lombok.Getter;

/**
 * A {@link BeamDefinition} rendered at one tile: one {@link LayerController} per registered copy of every
 * drawn layer. Built on the client thread with the bundled Lootbeam retry idiom ({@code ClientThread.invoke}
 * with a BooleanSupplier that returns false while a model is still streaming). A beam removed while it is
 * still streaming never appears: the {@code removed} flag is checked inside every retry.
 *
 * <p>When {@link #MAX_BUILD_RETRIES} run out with a model still not in the cache, the beam DRAWS THE LAYERS IT
 * HAS: the layers that never streamed are marked failed and named in a {@code log.warn} (a catalogue id whose
 * model no longer exists is visible there and nowhere else), and everything else is placed. Such a beam
 * answers false to {@link #isComplete}, which is how {@code BeamManager} knows a preview placed with holes in
 * it is worth building again.
 *
 * <p>Removal comes in two flavours: {@link #remove()} deactivates every layer at once (scene changes, world
 * view unloads, a rebuild, shutdown); {@link #removeWithExit} is the pickup path, where layers whose recipe
 * has an exit animation play it first and deactivate when it ends.
 *
 * <p>Half-cycle overlay: a layer whose recipe sets {@code halfCycleOverlay} gets a second controller with
 * the same lit model, orientation, radius, spin, bob, orbit and animations, its idle seeked half a loop ahead
 * (start + {@value #OVERLAY_OFFSET_PCT}%), so the dip where a flame or smoke loop restarts is always covered
 * by the other copy — Deluxe's overlay object. The pair is placed, activated and removed together; on
 * pickup only the main copy plays the exit animation (a second identical one-shot on top would just draw
 * denser), the overlay deactivates at once.
 *
 * <p>Count copies: a layer with {@link BeamLayer#count} n gets up to n controllers (plus one overlay controller
 * per kept copy) sharing the one lit model exactly as the overlay does. Copy k stands at
 * {@link BeamLayer#copyPhase}(k) on the ring of radius {@link BeamLayer#orbitRadius}: with
 * {@code orbitSpeed} 0 they park spaced round the ring (the parked-orbit placement of {@link LayerController}),
 * with a speed they orbit spaced. Copies of a centre piece (radius 0) all stand on the tile centre.
 * Each copy plays the exit animation on pickup; the overlays do not.
 *
 * <p>THE BUDGET is the shared plan ({@link ObjectBudget#plan}) — the one rule the builder budgets with too. Since
 * RuneLite 1.13 a tile has no object limit (measured in game 2026-12-18), so nothing about the tile, its scenery
 * or an actor on it is read: the items on a tile share {@link ObjectBudget#POOL} objects, our own budget for
 * frame time, and what this beam registers is exactly what the plan says fits its share.
 *
 * <p>REGISTRATION ORDER is also the trimming order: {@link #place} registers centre pieces first (in layer
 * order), then ring copies (in layer order), then every overlay copy last, so a beam over the pool loses its
 * overlays, then its last riders, before any centre piece.
 *
 * <p>DRAW RADII are not the layer's to choose: every ring copy registers with {@link BeamLayer#RIDER_RADIUS}
 * and every centre piece with {@link BeamLayer#CENTRE_RADIUS}.
 *
 * <p>THE ORBIT CLOCK: the beam reads {@link Client#getGameCycle()} once, at construction, sets it back by
 * {@link BeamManager#ORBIT_HEAD_START} per place on its tile and hands that
 * epoch to every controller it creates, so N riders at {@code copyPhase(k)} stay evenly spaced whether they
 * registered on the same tick or not, and a rider the client refused for a while returns on its own spoke
 * (see {@link LayerController}).
 *
 * <p>Threading: the constructor, {@link #start()}, {@link #remove()} and {@link #removeWithExit} are
 * client-thread only (the constructor reads the game cycle and the scene's tiles).
 */
public final class ActiveBeam {
	private static final Logger log = LoggerFactory.getLogger(ActiveBeam.class);

	/** How many client ticks (20 ms each) to keep retrying while a model streams in from the cache. */
	static final int MAX_BUILD_RETRIES = 150;
	/** How far into the loop, in percent, the half-cycle overlay's idle starts ahead of its layer's. */
	static final int OVERLAY_OFFSET_PCT = 50;

	/** One drawn layer as the plan has it: its recipe, its clamped copy of the layer, and what it registers. */
	private static final class LayerSpec {
		final EffectRecipe recipe;
		final BeamLayer layer;
		/** How many copies to register: the leading ones, as many as the plan found room for. */
		final int copies;
		/** True to register an overlay copy behind each base copy ({@link ObjectBudget.Slot#overlay}). */
		final boolean overlay;
		/** The layer is a rider on a ring ({@link BeamLayer#onRing()}), not a centre piece. */
		final boolean ring;

		LayerSpec(EffectRecipe recipe, BeamLayer layer, int copies, boolean overlay, boolean ring) {
			this.recipe = recipe;
			this.layer = layer;
			this.copies = copies;
			this.overlay = overlay;
			this.ring = ring;
		}

	}

	private final Client client;
	private final ClientThread clientThread;
	private final ItemManager itemManager;
	private final String label;
	@Getter private final LocalPoint tile;
	@Getter private final int plane;
	private final int itemId;
	/** The orbit clock's zero for every controller of this beam. */
	private final long epoch;
	/** This beam's place among the beams on its tile. */
	private final int slot;
	/** A copy of the layers it was built from. */
	private final List<BeamLayer> source = new ArrayList<>();
	private final List<LayerSpec> specs = new ArrayList<>();
	/** Objects the plan reserved for this beam. */
	private final int objects;
	private final BuiltLayer[] built;
	private final boolean[] failed;
	private final List<LayerController> controllers = new ArrayList<>();
	private final BooleanSupplier buildStep = this::attempt;

	private boolean started;
	@Getter private boolean removed;
	private boolean placed;
	/** Set when the retry cap ran out with a model still streaming: what was placed has holes in it. */
	private boolean gaveUp;
	private int attempts;
	/** Layers still playing their exit after {@link #removeWithExit}. */
	private int exitsPending;
	@Nullable private Runnable onExitFinished;

	/**
	 * Client thread. Reads the game cycle (for the orbit epoch) and plans the beam against its share of the pool.
	 *
	 * @param tileCentre the tile centre ({@code LocalPoint.fromScene(sceneX, sceneY, worldView)}), which also
	 *                   names the world view the layers register with
	 * @param itemId     the ground item's id for DROPPED_ITEM layers, or -1
	 * @param pool       the objects this beam may register, at most {@link ObjectBudget#POOL}
	 * @param slot       its place among the beams on the tile, 0 for the first
	 */
	ActiveBeam(Client client, ClientThread clientThread, ItemManager itemManager, EffectResolver resolver,
		BeamDefinition definition, LocalPoint tileCentre, int plane, int itemId, int pool, int slot) {
		this.client = client;
		this.clientThread = clientThread;
		this.itemManager = itemManager;
		this.label = definition.name + " (" + definition.id + ")";
		this.tile = tileCentre;
		this.plane = plane;
		this.itemId = itemId;
		this.slot = slot;
		this.epoch = client.getGameCycle() - (long) BeamManager.ORBIT_HEAD_START * slot;

		// Our own clamped copies: an out-of-range faceOffset, alpha, ring radius or count from disk must never
		// reach the renderer. A layer that is off, has no effect, or names one the catalogue does not know stays
		// null and is skipped by the plan like any other; the recipes are resolved once, here, and read back by
		// identity.
		List<BeamLayer> layers = new ArrayList<>(definition.layers.size());
		Map<BeamLayer, EffectRecipe> recipes = new IdentityHashMap<>();
		for (BeamLayer from : definition.layers) {
			source.add(from == null ? null : from.copy());
			BeamLayer layer = null;
			if (from != null && from.enabled && from.effect != null) {
				EffectRecipe recipe = resolver.resolve(from.effect);
				if (recipe == null) {
					log.debug("{}: unknown effect '{}', layer skipped", label, from.effect);
				} else {
					layer = from.copy();
					layer.normalize();
					recipes.put(layer, recipe);
				}
			}
			layers.add(layer);
		}
		ObjectBudget.Plan plan = ObjectBudget.plan(layers, recipes::get, pool);
		objects = plan.used;
		for (ObjectBudget.Slot planned : plan.slots) {
			BeamLayer layer = layers.get(planned.index);
			if (layer == null) {
				continue;
			}
			if (!planned.drawn) {
				log.debug("{}: layer '{}' (x{}, {}) has no room left in the pool ({} objects planned); not drawn",
					label, layer.effect, layer.count, layer.orbitRadius, plan.used);
				continue;
			}
			if (planned.copies < layer.count) {
				log.debug("{}: layer '{}' draws {} of its {} copies ({})", label, layer.effect, planned.copies,
					layer.count, layer.orbitRadius);
			}
			specs.add(new LayerSpec(recipes.get(layer), layer, planned.copies, planned.overlay, planned.ring));
		}
		built = new BuiltLayer[specs.size()];
		failed = new boolean[specs.size()];
	}

	/** Client thread. Kicks off the build; the first attempt runs inline, retries on later client ticks. */
	void start() {
		if (started) {
			return;
		}
		started = true;
		if (specs.isEmpty()) {
			log.debug("{}: no buildable layers", label);
			return;
		}
		clientThread.invoke(buildStep);
	}

	/** One build attempt. Returns true when finished (placed, removed, failed or given up), false to retry. */
	private boolean attempt() {
		if (removed) {
			return true;
		}
		boolean pending = false;
		for (int i = 0; i < specs.size(); i++) {
			if (built[i] != null || failed[i]) {
				continue;
			}
			LayerSpec s = specs.get(i);
			try {
				built[i] = LayerBuilder.build(client, itemManager, s.recipe, s.layer, itemId);
				if (built[i] == null) {
					pending = true;
				}
			} catch (RuntimeException e) {
				failed[i] = true;
				log.warn("{}: layer {} ({}) cannot build: {}", label, i, s.layer.effect, e.toString());
			}
		}
		if (pending) {
			if (++attempts < MAX_BUILD_RETRIES) {
				return false;
			}
			// Giving up on one layer is no reason to draw none of the others (F13, hardening contract
			// 2026-09-09): mark what never arrived as failed, name it in client.log - a catalogue id whose
			// model does not exist any more shows up here and nowhere else - and place the rest. The plan
			// only over-reserved slots; registerCopies skips a layer that has no build.
			gaveUp = true;
			List<String> missing = new ArrayList<>();
			for (int i = 0; i < specs.size(); i++) {
				if (built[i] == null && !failed[i]) {
					failed[i] = true;
					missing.add(specs.get(i).layer.effect);
				}
			}
			log.warn("{}: gave up on {} after {} client ticks ({} of {} layers still drawn)", label, missing,
				attempts, specs.size() - missing.size(), specs.size());
			place();
			return true;
		}
		place();
		return true;
	}

	/**
	 * Registers the plan in the client's priority order (the class comment): the base copies of every centre
	 * piece, then the base copies of every rider, then the overlay copies of each in the same order — every
	 * pass in layer order.
	 */
	private void place() {
		registerCopies(false, false);
		registerCopies(true, false);
		registerCopies(false, true);
		registerCopies(true, true);
		placed = true;
		if (controllers.isEmpty()) {
			log.debug("{}: nothing to show (every layer failed)", label);
		}
	}

	/**
	 * One registration pass: the base copies ({@code overlay} false) or the overlay copies (true, only for a
	 * layer the plan kept the overlay of) of every built layer that is a rider ({@code ring} true) or a centre
	 * piece (false), in layer order.
	 */
	private void registerCopies(boolean ring, boolean overlay) {
		for (int i = 0; i < specs.size(); i++) {
			BuiltLayer b = built[i];
			LayerSpec s = specs.get(i);
			if (b == null || s.ring != ring || (overlay && !s.overlay)) {
				continue;
			}
			int startPct = overlay ? (b.startPct + OVERLAY_OFFSET_PCT) % 100 : b.startPct;
			for (int copy = 0; copy < s.copies; copy++) {
				controllers.add(newController(s, b, copy, startPct, overlay));
			}
		}
	}

	/**
	 * One registered object for a built layer: copy number {@code copy} of it, at that copy's point of the ring
	 * ({@link BeamLayer#copyPhase}, {@link BeamLayer#orbitRadius}), on the beam's shared orbit clock. Every copy
	 * shares the lit model (never mutated: the animation writes into the client's scratch model). The overlay
	 * copy of a pair differs from its main copy only in its idle start, and gets no exit animation — see the
	 * class comment.
	 */
	private LayerController newController(LayerSpec s, BuiltLayer b, int copy, int startPct, boolean overlay) {
		// faceOffset goes in twice on purpose: b.orientation is the static facing, while an orbiting layer's
		// heading takes the offset on top of its direction of travel — see LayerController.
		LayerController c = new LayerController(client, clientThread, b.model, b.orientation,
			s.layer.faceOffset, s.layer.spinSpeed, s.layer.bobAmplitude, s.layer.bobPeriodTicks,
			s.layer.orbitRadius, s.layer.orbitSpeed, s.layer.copyPhase(copy), s.layer.orbitWalk, epoch);
		c.setRadius(s.ring ? BeamLayer.RIDER_RADIUS : BeamLayer.CENTRE_RADIUS);
		c.animate(s.recipe.entranceAnimationId, b.animationId, b.walkAnimationId, s.recipe.loop, startPct,
			b.repeatCycles);
		c.setExitAnimationId(overlay ? -1 : s.recipe.exitAnimationId);
		// Location (and so the world view) must be set before registering.
		c.place(tile, plane);
		c.activate();
		return c;
	}

	/**
	 * Client thread. Deactivates every layer at once — an exit still playing is cut short — and a build still
	 * in flight will stop without placing anything.
	 */
	public void remove() {
		removed = true;
		for (LayerController c : controllers) {
			c.deactivate();
		}
		controllers.clear();
		exitsPending = 0;
		onExitFinished = null;
	}

	/**
	 * Client thread, for the ItemDespawned path. Every placed layer whose recipe has an exit animation plays
	 * it and deactivates when it ends (see {@link LayerController#exit}); the rest deactivate now, and a beam
	 * still streaming stops without placing anything. {@link #remove()} may follow to cut the exits short.
	 * Only the first removal call does anything.
	 *
	 * @param onExitFinished runs on the client thread once the last exiting layer has deactivated; called only
	 *                       when this method returns true, and never after {@link #remove()} cut the exit short
	 * @return true while at least one layer is still registered playing its exit
	 */
	public boolean removeWithExit(Runnable onExitFinished) {
		if (removed) {
			return false;
		}
		removed = true;
		this.onExitFinished = onExitFinished;
		exitsPending = 0;
		// A copy: each layer's callback removes it from controllers later, on its own client tick.
		for (LayerController c : new ArrayList<>(controllers)) {
			if (c.exit(() -> layerExited(c))) {
				exitsPending++;
			} else {
				controllers.remove(c);
			}
		}
		if (exitsPending == 0) {
			this.onExitFinished = null;
			return false;
		}
		return true;
	}

	/** Client thread (via the layer's invokeLater). */
	private void layerExited(LayerController c) {
		if (!controllers.remove(c)) {
			return; // remove() already cut the exit short and forgot the layer
		}
		if (--exitsPending == 0) {
			Runnable r = onExitFinished;
			onExitFinished = null;
			if (r != null) {
				r.run();
			}
		}
	}

	/** True while layers are still registered playing their exit after {@link #removeWithExit}. */
	public boolean isExiting() {
		return removed && !controllers.isEmpty();
	}

	/**
	 * True once the build has settled and whatever survived it has been registered - false while a model is
	 * still streaming and after removal. A build in which every layer failed, or which gave up on the last
	 * model it was waiting for, still counts as placed: it finished, it just had nothing left to register.
	 * {@link #isShowing} is the question "is anything actually on the tile".
	 */
	public boolean isPlaced() {
		return placed && !removed;
	}

	/**
	 * True while this beam actually has something on the tile: it placed its layers, has not been removed, and
	 * at least one controller survived the build. False for a beam still streaming, one whose every layer
	 * failed to build, and one that gave up on every model it was waiting for — none of those shows anything,
	 * so a caller holding on to it ({@code BeamManager}'s workbench preview slots) must build again rather than
	 * keep an empty tile. A beam that gave up on SOME of its layers is showing (the rest of it stands); that is
	 * what {@link #isComplete} is for.
	 *
	 * <p>Deliberately NOT "and every controller is still registered": the only layer that unregisters itself
	 * behind this class's back is a play-once one ({@link LayerController} {@code finishOneShot}), and
	 * {@link BeamManager#showWorkbench} already refuses to reuse a slot whose definition plays once — a
	 * stronger rule, because it also covers the window while such an animation is still running (reusing it
	 * then would show the tail of a play-once effect, or nothing). Asking the client's registry once per
	 * controller on every preview request would cost more and answer less.
	 */
	public boolean isShowing() {
		return placed && !removed && !controllers.isEmpty();
	}

	/**
	 * True when the build settled with every layer accounted for: each one either built or thrown out by an
	 * exception, and none abandoned with its model still streaming. False while the build is still in flight,
	 * and false for good once {@link #MAX_BUILD_RETRIES} ran out on a layer - that beam stands with a hole in
	 * it, and only a fresh build can fill it once the cache has caught up.
	 *
	 * <p>{@code BeamManager}'s workbench slots use it as the second half of the reuse test: a preview placed
	 * with holes is rebuilt by the next identical request, which is the retry.
	 */
	public boolean isComplete() {
		if (gaveUp) {
			return false;
		}
		for (int i = 0; i < built.length; i++) {
			if (built[i] == null && !failed[i]) {
				return false;
			}
		}
		return true;
	}

	/** Registered controllers right now: every count copy, and the overlay of each, counts (see the class comment). */
	public int layerCount() {
		return controllers.size();
	}

	/** Objects the plan reserved for this beam, whether or not they have been built yet. */
	int objects() {
		return objects;
	}

	/** Whether this beam was built from these layers and reserved this many objects. */
	boolean draws(List<BeamLayer> layers, int count) {
		return objects == count && source.equals(layers);
	}

	int slot() {
		return slot;
	}

	/** The world view the beam's tile belongs to. */
	public int worldViewId() {
		return tile.getWorldView();
	}

	/** The orbit clock's zero every controller of this beam was given. */
	long epoch() {
		return epoch;
	}

	@Override public String toString() {
		return label + " @ " + tile + " plane " + plane;
	}
}
