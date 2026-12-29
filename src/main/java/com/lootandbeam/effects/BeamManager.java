package com.lootandbeam.effects;

import com.lootandbeam.model.BeamDefinition;
import com.lootandbeam.model.BeamLayer;
import com.lootandbeam.model.EffectRecipe;
import com.lootandbeam.model.ObjectBudget;
import com.lootandbeam.ui.PreviewMath;
import com.lootandbeam.ui.WorkbenchTiles;
import java.util.AbstractMap.SimpleImmutableEntry;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import javax.annotation.Nullable;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.api.Client;
import net.runelite.api.CollisionData;
import net.runelite.api.Perspective;
import net.runelite.api.Player;
import net.runelite.api.Tile;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.ItemID;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.game.ItemManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Owns every live beam: one {@link ActiveBeam} per beamed item per loot tile (keyed by {@link WorldPoint} and
 * canonical item id; the beams of one tile share {@link ObjectBudget#POOL} and all stand on its centre) plus up to three previews on the workbench — the row of tiles in front of the player
 * ({@link WorkbenchTiles}; UX proposal 2026-09-02, sections 2.1 / 2.2 "In the world" and 3 E1). A preview
 * never stands on the player's own tile: that tile's drawing budget is shared with the player, and the
 * builder's crop would have the player in it.
 *
 * <p>Threading — EVERY method here must run on the client thread. Event handlers already do; from
 * {@code shutDown} call {@code clientThread.invokeLater(beamManager::removeAll)}; from Swing use
 * {@code clientThread.invoke(...)}.
 *
 * <p>Lifecycle the owning plugin wires (C3): anything that changes the drops → {@link #apply}; {@code ItemDespawned} →
 * {@link #removeWithExit} (layers with an exit animation play it first; {@link #remove} skips that);
 * {@code WorldViewUnloaded} → {@link #dropWorldView}; GameState LOADING / LOGIN_SCREEN / HOPPING →
 * {@link #removeAll} (a LocalPoint is only valid for the current scene and the client sends no despawn
 * events on a scene load); {@code shutDown} → {@link #removeAll} via invokeLater; a change to "Show loot
 * beams" or "Own drops only" → {@link #removeAllDrops} via invokeLater, which is {@link #removeAll} without
 * the previews (the Build tab's bench is not a drop). A beam playing its exit
 * leaves the beam map (a fresh drop there gets its own beam) but stays tracked here until its last layer
 * has deactivated, so those three sweeps can still cut it short, and only {@link #MAX_EXITING} play at once.
 *
 * <p>Previews: {@link #showWorkbench} fills the three slots from a {@link WorkbenchTiles} and three optional
 * definitions, replacing only the slots that need it (a changed tile or layers, a definition that plays once,
 * a beam that never made it onto the tile) so an unchanged slot never flickers;
 * {@link #showPreview} is the single-definition form (the Presets tab's "Preview in-world", the beam picker's
 * hover, today's builder) and
 * uses the centre tile alone. {@link #pickWorkbench} is the one place the tile choice
 * ({@link PreviewMath#pickWorkbench}) is fed from the live client, shared with the preview service so the
 * beams and the crops agree on the tiles - and the one place a tile that is already beaming a drop is kept out
 * of the bench's way ({@link #beamedTiles}, F23). {@link #clearPreview}, {@link #dropWorldView},
 * {@link #removeAll} and {@link #activeCount} cover all three slots.
 *
 * <p>Injection: {@link EffectResolver} has no default binding; the plugin binds its catalogue to it in
 * {@code configure(Binder)}.
 */
@Singleton public class BeamManager {
	private static final Logger log = LoggerFactory.getLogger(BeamManager.class);

	/** Most exit animations playing at once; the oldest is cut short beyond it. */
	static final int MAX_EXITING = 10;
	/** Client ticks each further beam on a tile starts its orbit clock ahead, so equal rings interleave. */
	static final int ORBIT_HEAD_START = 16;

	/** One drop and what {@link DropLayout} gave it. */
	public static final class Showing {
		public final Tile tile;
		public final int itemId;
		public final BeamDefinition definition;
		public final DropLayout.Share share;

		public Showing(Tile tile, int itemId, BeamDefinition definition, DropLayout.Share share) {
			this.tile = tile;
			this.itemId = itemId;
			this.definition = definition;
			this.share = share;
		}
	}

	/**
	 * Stand-in item for DROPPED_ITEM layers when previewing on the workbench tiles, where there is no ground
	 * item. A compile-time constant chosen by us, not user input.
	 */
	static final int PREVIEW_ITEM_ID = ItemID.COINS;

	/** One workbench slot's preview: the beam plus a private copy of the layers it was built from. */
	private static final class PreviewSlot {
		final ActiveBeam beam;
		final List<BeamLayer> layers;
		/** Whether the definition this slot was built from plays once; such a slot is never reused. */
		final boolean oneShot;

		PreviewSlot(ActiveBeam beam, List<BeamLayer> layers, boolean oneShot) {
			this.beam = beam;
			this.layers = layers;
			this.oneShot = oneShot;
		}

		/**
		 * True when this preview already shows {@code def} on {@code tile} and rebuilding it would only make it
		 * flicker: same scene tile, world view and plane, same layers, and the beam really does have all of
		 * itself on the tile — {@link ActiveBeam#isShowing} (one whose every layer failed to build shows
		 * nothing) AND {@link ActiveBeam#isComplete} (one that gave up on a layer whose model never streamed
		 * stands there with holes in it, and the next identical request is the retry that can fill them). A
		 * definition that plays once never matches either: its layers switch themselves off when the animation
		 * ends ({@code LayerController}'s {@code finishOneShot}), so asking for it again can only mean playing
		 * it again. The tile's canvas point is deliberately NOT compared — the camera moves between requests
		 * and the beam does not.
		 */
		boolean matches(WorkbenchTiles.Tile tile, int worldViewId, int plane, BeamDefinition def) {
			if (oneShot || !beam.isShowing() || !beam.isComplete()) {
				return false;
			}
			LocalPoint at = beam.getTile();
			return at.getSceneX() == tile.sceneX && at.getSceneY() == tile.sceneY
				&& beam.worldViewId() == worldViewId && beam.getPlane() == plane
				&& layers.equals(def.layers);
		}
	}

	private final Client client;
	private final ClientThread clientThread;
	private final ItemManager itemManager;
	private final EffectResolver resolver;

	private final Map<Map.Entry<WorldPoint, Integer>, ActiveBeam> beams = new LinkedHashMap<>();
	/** Beams whose exit animation is still playing: off the beam map, still registered, oldest first. */
	private final List<ActiveBeam> exiting = new ArrayList<>();
	/** The workbench previews, at most one per slot. */
	private final Map<WorkbenchTiles.Slot, PreviewSlot> previews = new EnumMap<>(WorkbenchTiles.Slot.class);

	@Inject public BeamManager(Client client, ClientThread clientThread, ItemManager itemManager, EffectResolver resolver) {
		this.client = client;
		this.clientThread = clientThread;
		this.itemManager = itemManager;
		this.resolver = resolver;
	}

	/** Client thread. Objects {@code definition} registers with a whole pool to itself. */
	public int wantedObjects(BeamDefinition definition) {
		return plannedObjects(definition, ObjectBudget.POOL);
	}

	private int plannedObjects(BeamDefinition definition, int pool) {
		return ObjectBudget.plan(definition.layers, l -> l.effect == null ? null : resolver.resolve(l.effect), pool).used;
	}

	/**
	 * Client thread. Makes the loot beams match {@code drops}, the whole picture: a standing beam whose layers
	 * and object count are unchanged is left alone, a changed one is rebuilt, a new one is shown, and a beam
	 * whose drop is missing or has no objects is removed at once. Previews are not touched.
	 */
	public void apply(List<Showing> drops) {
		Map<Map.Entry<WorldPoint, Integer>, Showing> wanted = new LinkedHashMap<>();
		for (Showing s : drops) {
			if (s.share.objects <= 0 || s.definition == null || s.definition.isEmpty()) {
				continue;
			}
			BeamDefinition drawn = s.share.small ? small(s.definition, s.share.quiet) : s.definition;
			wanted.put(key(s.tile.getWorldLocation(), s.itemId), new Showing(s.tile, s.itemId, drawn, s.share));
		}
		// Every removal before the first build, so a rebuilt beam finds its place on the tile free.
		Iterator<Map.Entry<Map.Entry<WorldPoint, Integer>, ActiveBeam>> it = beams.entrySet().iterator();
		while (it.hasNext()) {
			Map.Entry<Map.Entry<WorldPoint, Integer>, ActiveBeam> e = it.next();
			Showing s = wanted.get(e.getKey());
			if (s != null && e.getValue().draws(s.definition.layers, plannedObjects(s.definition, s.share.objects))) {
				wanted.remove(e.getKey());
			} else {
				e.getValue().remove();
				it.remove();
			}
		}
		for (Showing s : wanted.values()) {
			place(s.tile, s.itemId, s.definition, s.share.objects);
		}
	}

	/**
	 * The small form of a beam: one copy of its first enabled layer that resolves, a centre layer for
	 * preference, standing on the tile centre; at half size when {@code quiet}.
	 */
	private BeamDefinition small(BeamDefinition definition, boolean quiet) {
		BeamLayer pick = null;
		for (BeamLayer l : definition.layers) {
			if (l == null || !l.enabled || l.effect == null || resolver.resolve(l.effect) == null) {
				continue;
			}
			if (pick == null || (pick.onRing() && !l.onRing())) {
				pick = l;
			}
		}
		BeamDefinition out = new BeamDefinition();
		out.id = definition.id;
		out.name = definition.name;
		if (pick != null) {
			BeamLayer l = pick.copy();
			l.count = 1;
			l.copyPhases = null;
			l.orbitRadius = 0;
			l.orbitSpeed = 0;
			l.orbitPhase = 0;
			if (quiet) {
				l.scalePct /= 2;
				l.normalize();
			}
			out.layers.add(l);
		}
		return out;
	}

	/**
	 * Client thread. Show {@code definition} for one item on {@code tile}, replacing that item's beam there if
	 * it has one, outside the screen budget: it gets what the other beams leave of the tile's pool, and is not
	 * shown at all when that is nothing. An empty definition (no enabled layers) just removes the existing one.
	 *
	 * @param itemId the ground item's canonical id, which keys the beam and is what DROPPED_ITEM layers draw
	 */
	public void show(Tile tile, int itemId, BeamDefinition definition) {
		WorldPoint wp = tile.getWorldLocation();
		ActiveBeam old = beams.remove(key(wp, itemId));
		if (old != null) {
			old.remove();
		}
		int room = ObjectBudget.POOL - objectsOn(wp);
		if (definition != null && !definition.isEmpty() && room > 0) {
			place(tile, itemId, definition, room);
		}
	}

	private void place(Tile tile, int itemId, BeamDefinition definition, int pool) {
		WorldPoint wp = tile.getWorldLocation();
		LocalPoint centre = tileCentre(tile.getLocalLocation());
		if (centre == null) {
			log.debug("no world view for tile {}, beam not shown", wp);
			return;
		}
		ActiveBeam beam = new ActiveBeam(client, clientThread, itemManager, resolver, definition,
			centre, tile.getPlane(), itemId, pool, freePlace(wp));
		if (beam.objects() == 0) {
			return;
		}
		beams.put(key(wp, itemId), beam);
		beam.start();
	}

	/** The lowest place on a tile that no standing beam holds. */
	private int freePlace(WorldPoint tile) {
		Set<Integer> taken = new HashSet<>();
		for (Map.Entry<Map.Entry<WorldPoint, Integer>, ActiveBeam> e : beams.entrySet()) {
			if (e.getKey().getKey().equals(tile)) {
				taken.add(e.getValue().slot());
			}
		}
		int place = 0;
		while (taken.contains(place)) {
			place++;
		}
		return place;
	}

	/**
	 * Client thread, from {@code ItemDespawned}. Removes one item's beam; layers with an exit animation play it
	 * first, and the beam stays tracked (and counted by {@link #activeCount}) until the last of them has
	 * deactivated.
	 *
	 * @return true when that item had a beam on the tile
	 */
	public boolean removeWithExit(WorldPoint tile, int itemId) {
		ActiveBeam beam = beams.remove(key(tile, itemId));
		if (beam == null) {
			return false;
		}
		// Track before starting the exit so the finish callback can never run against an untracked beam.
		exiting.add(beam);
		if (!beam.removeWithExit(() -> exiting.remove(beam))) {
			exiting.remove(beam);
		}
		while (exiting.size() > MAX_EXITING) {
			exiting.remove(0).remove();
		}
		return true;
	}

	/** Whether that item has a beam standing on the tile (one playing its exit does not count). */
	public boolean hasBeam(WorldPoint tile, int itemId) {
		return beams.containsKey(key(tile, itemId));
	}

	/** Objects of the pool the standing beams on a tile have reserved (exiting beams do not count). */
	public int objectsOn(WorldPoint tile) {
		int n = 0;
		for (Map.Entry<Map.Entry<WorldPoint, Integer>, ActiveBeam> e : beams.entrySet()) {
			if (e.getKey().getKey().equals(tile)) {
				n += e.getValue().objects();
			}
		}
		return n;
	}

	private static Map.Entry<WorldPoint, Integer> key(WorldPoint tile, int itemId) {
		return new SimpleImmutableEntry<>(tile, itemId);
	}

	/** Client thread (from shutDown: {@code clientThread.invokeLater(beamManager::removeAll)}). */
	public void removeAll() {
		removeAllDrops();
		clearPreview();
	}

	/**
	 * Client thread. Removes every LOOT beam - the ones on tiles and the ones still playing their exit - and
	 * leaves the workbench previews standing.
	 *
	 * <p>This is the sweep the two beam config switches use ("Show loot beams", "Own drops only"): they are
	 * about drops, and the Build tab's bench is not a drop, so taking it down with them would delete what the
	 * user is looking at. {@link #removeAll} is the sweep that takes both, for scene loads and shutdown.
	 */
	public void removeAllDrops() {
		for (ActiveBeam beam : beams.values()) {
			beam.remove();
		}
		beams.clear();
		for (ActiveBeam beam : exiting) {
			beam.remove();
		}
		exiting.clear();
	}

	/**
	 * Client thread, from {@code WorldViewUnloaded}. Deactivates then forgets every beam in that world view
	 * (the previews included): the client never unregisters a controller on unload, so a forgotten-but-registered
	 * one leaks for the life of the client.
	 */
	public void dropWorldView(int worldViewId) {
		removeIn(beams.values(), beam -> beam, worldViewId);
		removeIn(exiting, beam -> beam, worldViewId);
		removeIn(previews.values(), slot -> slot.beam, worldViewId);
	}

	private static <T> void removeIn(Collection<T> held, Function<T, ActiveBeam> beamOf, int worldViewId) {
		held.removeIf(t -> {
			ActiveBeam beam = beamOf.apply(t);
			if (beam.worldViewId() != worldViewId) {
				return false;
			}
			beam.remove();
			return true;
		});
	}

	/** Tracked beams (streaming and exiting ones included) plus every workbench preview that is showing. */
	public int activeCount() {
		return beams.size() + exiting.size() + previews.size();
	}

	// ---------------------------------------------------------------- previews

	/**
	 * Client thread. The single-definition preview: {@code definition} alone on the centre tile in front of
	 * the local player ({@link #pickWorkbench} then {@link #showWorkbench}), the flanks cleared. Null or empty
	 * clears every slot; so does not being logged in (no player, nothing in front of the player can be used).
	 * DROPPED_ITEM layers use {@link #PREVIEW_ITEM_ID}.
	 */
	public void showPreview(@Nullable BeamDefinition definition) {
		if (definition == null || definition.isEmpty()) {
			clearPreview();
			return;
		}
		showWorkbench(pickWorkbench(null, definition, null), null, definition, null);
	}

	/**
	 * Client thread. Fills the three workbench slots. For each slot: no tile, or a null / empty definition,
	 * removes whatever the slot held; a slot already showing the same layers on the same tile (world view and
	 * plane included) is left untouched, so the NOW / BEFORE comparison never
	 * flickers — except when the definition plays once ({@link #hasOneShotLayer}: asking for it again means
	 * playing it again) or when the held beam is not actually on the tile ({@link ActiveBeam#isShowing}: its
	 * model never streamed in, or every layer failed to build), both of which are always rebuilt
	 * ({@code PreviewSlot.matches}); anything else replaces the slot's beam with a new {@link ActiveBeam} at
	 * the tile's centre ({@code LocalPoint.fromScene(sceneX, sceneY, wv)}) on the local player's world view
	 * and plane. A removed beam is cut at once (no exit animation) and one still streaming never appears —
	 * the removed flag is checked inside every build retry. Everything is cleared when there is no player.
	 *
	 * @param tiles  the chosen tiles, normally from {@link #pickWorkbench}; null slots stay empty
	 * @param left   the LEFT slot's definition (BEFORE: the beam without the last click or edit), or null
	 * @param centre the CENTRE slot's definition (the beam as it would be), or null
	 * @param right  the RIGHT slot's definition (the toggled effect alone / THIS LAYER), or null
	 */
	public void showWorkbench(@Nullable WorkbenchTiles tiles, @Nullable BeamDefinition left,
		@Nullable BeamDefinition centre, @Nullable BeamDefinition right) {
		Player me = client.getLocalPlayer();
		WorldView wv = me == null ? null : me.getWorldView();
		if (tiles == null || wv == null) {
			clearPreview();
			return;
		}
		int plane = wv.getPlane();
		fill(WorkbenchTiles.Slot.LEFT, tiles.left, left, wv, plane);
		fill(WorkbenchTiles.Slot.CENTRE, tiles.centre, centre, wv, plane);
		fill(WorkbenchTiles.Slot.RIGHT, tiles.right, right, wv, plane);
	}

	private void fill(WorkbenchTiles.Slot slot, @Nullable WorkbenchTiles.Tile tile, @Nullable BeamDefinition def,
		WorldView wv, int plane) {
		if (tile == null || def == null || def.isEmpty()) {
			removeSlot(slot);
			return;
		}
		PreviewSlot held = previews.get(slot);
		if (held != null && held.matches(tile, wv.getId(), plane, def)) {
			return;
		}
		removeSlot(slot);
		LocalPoint centre = LocalPoint.fromScene(tile.sceneX, tile.sceneY, wv);
		ActiveBeam beam = new ActiveBeam(client, clientThread, itemManager, resolver, def, centre, plane,
			PREVIEW_ITEM_ID, ObjectBudget.POOL, 0);
		previews.put(slot, new PreviewSlot(beam, copyLayers(def), hasOneShotLayer(def)));
		beam.start();
	}

	private void removeSlot(WorkbenchTiles.Slot slot) {
		PreviewSlot held = previews.remove(slot);
		if (held != null) {
			held.beam.remove();
		}
	}

	/** Client thread. Removes every workbench preview at once. */
	public void clearPreview() {
		for (PreviewSlot slot : previews.values()) {
			slot.beam.remove();
		}
		previews.clear();
	}

	/** True while any workbench slot holds a preview. */
	public boolean hasPreview() {
		return !previews.isEmpty();
	}

	/** The preview beam in {@code slot}, or null. Package-visible for the tests. */
	@Nullable ActiveBeam previewBeam(WorkbenchTiles.Slot slot) {
		PreviewSlot held = previews.get(slot);
		return held == null ? null : held.beam;
	}

	/**
	 * Client thread. Chooses the workbench tiles near the local player afresh for these definitions (any may
	 * be null): {@link #pickWorkbench(BeamDefinition, BeamDefinition, BeamDefinition, WorkbenchTiles.Anchor)}
	 * with no pin.
	 */
	public WorkbenchTiles pickWorkbench(@Nullable BeamDefinition left, @Nullable BeamDefinition centre,
		@Nullable BeamDefinition right) {
		return pickWorkbench(left, centre, right, null);
	}

	/**
	 * Client thread. Chooses the workbench tiles for these definitions (any may be null), standing on the
	 * pinned tiles when the pin still fits (C7) and picking afresh otherwise:
	 * {@link PreviewMath#reuseWorkbench} / {@link PreviewMath#pickWorkbench} fed from the live client. The
	 * player's scene position comes from its local location, the scene size, plane and collision map from the
	 * player's own world view ({@code Player.getWorldView()} — a boat's sub-view has its own coordinate space,
	 * so the collision flags and the projection below are both taken from that same view), the projection is
	 * {@code Perspective.localToCanvas(client, LocalPoint.fromScene(x, y, wv), plane)}, which returns null for
	 * a tile off screen, and the canvas centre a fresh pick aims at is the middle of the 3D viewport
	 * ({@code getViewportXOffset() + getViewportWidth() / 2}, likewise Y — the offsets matter in resizable
	 * mode, where the canvas is bigger than the viewport). A missing collision map (the API allows null) reads
	 * as "walkable".
	 *
	 * <p>A tile that already carries a LOOT beam is refused like a blocked one (F23, 2026-09-10):
	 * {@link #beamedTiles} answers it from this class's own record of what is standing, so the bench never puts
	 * its copy of a beam on a drop that is already beaming ("2 beams", live 2026-09-10). When every candidate
	 * round the player is beaming the pick comes back empty, which the preview service says as "No room in front
	 * of you - step into the open" and asks for again on its five-second tick (F21), so the bench returns by
	 * itself once the pile is gone.
	 *
	 * <p>The pin fits when it was made in this world view ({@code WorldView.getId()}) on this plane, its
	 * centre is in the current scene ({@code LocalPoint.fromWorld(wv, centre)} non-null), walkable and unbeamed,
	 * and the player is within {@link WorkbenchTiles.Anchor#REACH} tiles (Chebyshev, in scene coordinates) of it. The
	 * camera does not come into it: a pinned centre off screen comes back as
	 * {@link WorkbenchTiles.Tile#offScreen}, still to be stood on. Shared by {@link #showPreview} and the
	 * preview service, so the beams and the crops agree on the tiles.
	 *
	 * @param anchor the pin from the last placement, or null to pick afresh
	 * @return the chosen tiles; {@link WorkbenchTiles#none()} when there is no player (logged out) or nothing
	 * near the player can be used
	 */
	public WorkbenchTiles pickWorkbench(@Nullable BeamDefinition left, @Nullable BeamDefinition centre,
		@Nullable BeamDefinition right, @Nullable WorkbenchTiles.Anchor anchor) {
		Player me = client.getLocalPlayer();
		WorldView wv = me == null ? null : me.getWorldView();
		LocalPoint here = me == null ? null : me.getLocalLocation();
		if (wv == null || here == null) {
			return WorkbenchTiles.none();
		}
		int plane = wv.getPlane();
		int[][] flags = collisionFlags(wv, plane);
		// The rule only asks about tiles inside 0..size-1, but the array is the API's 104x104 and a sub-view
		// may be sized differently, so bounds-check the array itself rather than trust the two agree.
		WorkbenchTiles.CollisionFlags collision = (x, y) ->
			flags != null && x < flags.length && flags[x] != null && y < flags[x].length ? flags[x][y] : 0;
		// localToCanvas answers for any point in front of the camera, however far outside the viewport it lands;
		// "on screen" for the rule is inside the viewport rectangle (resizable mode offsets it into the canvas).
		int viewX = client.getViewportXOffset();
		int viewY = client.getViewportYOffset();
		int viewW = client.getViewportWidth();
		int viewH = client.getViewportHeight();
		WorkbenchTiles.Projector projector = (x, y) -> {
			net.runelite.api.Point p = Perspective.localToCanvas(client, LocalPoint.fromScene(x, y, wv), plane);
			if (p == null || p.getX() < viewX || p.getX() >= viewX + viewW || p.getY() < viewY || p.getY() >= viewY + viewH) {
				return null;
			}
			return new java.awt.Point(p.getX(), p.getY());
		};
		WorkbenchTiles.BeamedTiles beamed = beamedTiles(wv, plane);

		if (anchor != null && anchor.worldViewId == wv.getId() && anchor.plane() == plane) {
			// Null when the pinned tile is not in this scene (the player has walked far, or the scene moved).
			LocalPoint at = LocalPoint.fromWorld(wv, anchor.centre);
			if (at != null && Math.max(Math.abs(at.getSceneX() - here.getSceneX()),
				Math.abs(at.getSceneY() - here.getSceneY())) <= WorkbenchTiles.Anchor.REACH) {
				WorkbenchTiles kept = PreviewMath.reuseWorkbench(at.getSceneX(), at.getSceneY(),
					anchor.axisX, anchor.axisY, wv.getSizeX(), wv.getSizeY(), collision, beamed, projector, false);
				if (kept.hasCentre()) {
					return kept;
				}
				// The pinned tile is blocked or beaming now (F23): pick afresh.
			}
		}
		int canvasCentreX = client.getViewportXOffset() + client.getViewportWidth() / 2;
		int canvasCentreY = client.getViewportYOffset() + client.getViewportHeight() / 2;
		return PreviewMath.pickWorkbench(here.getSceneX(), here.getSceneY(), wv.getSizeX(), wv.getSizeY(),
			collision, beamed, projector, false, canvasCentreX, canvasCentreY);
	}

	/**
	 * Client thread. Which scene tiles of {@code wv} on {@code plane} carry a LOOT beam right now (F23), for the
	 * workbench pick: a tile that is beaming a drop is refused for the bench exactly as a blocked one is, so the
	 * bench's copy of a beam never stands inside - or beside - the real one ("2 beams", live 2026-09-10).
	 *
	 * <p>It reads THIS class's own record and nothing else - never {@code Tile.getGroundItems()}, which knows
	 * nothing about which items are assigned or whether the gate let one through. Both the beams on tiles and the
	 * ones playing their exit animation count: an exit is still a beam in the world for a second or two after its
	 * item was taken. The workbench {@link #previews} deliberately do NOT: a pinned bench must be allowed to stand
	 * on the tile it is already standing on.
	 *
	 * <p>A beam is only in the way when it is in the same coordinate space as the pick, so beams in another world
	 * view (a boat's sub-view) or on another plane are skipped. Their {@link LocalPoint}s were taken from the
	 * current scene (every beam is removed on a scene load), so the scene coordinates are this scene's.
	 *
	 * @return the tiles to skip, or null when there are none - which is the common case and what
	 * {@link PreviewMath} takes as "nothing is beamed"
	 */
	@Nullable private WorkbenchTiles.BeamedTiles beamedTiles(WorldView wv, int plane) {
		Set<Integer> beamed = new HashSet<>();
		for (ActiveBeam beam : beams.values()) {
			addSceneTile(beamed, beam, wv, plane);
		}
		for (ActiveBeam beam : exiting) {
			addSceneTile(beamed, beam, wv, plane);
		}
		return beamed.isEmpty() ? null : (x, y) -> beamed.contains(sceneKey(x, y));
	}

	/** That beam's scene tile, when it is in the view and plane the pick is for. */
	private static void addSceneTile(Set<Integer> beamed, ActiveBeam beam, WorldView wv, int plane) {
		LocalPoint at = beam.getTile();
		if (at == null || beam.worldViewId() != wv.getId() || beam.getPlane() != plane) {
			return;
		}
		beamed.add(sceneKey(at.getSceneX(), at.getSceneY()));
	}

	/** One int per scene tile; the offset keeps a negative coordinate distinct from a positive one. */
	private static int sceneKey(int sceneX, int sceneY) {
		return (sceneX + 1024) * 4096 + (sceneY + 1024);
	}

	/**
	 * Client thread. True when any enabled layer of {@code def} resolves to a recipe that plays once
	 * ({@code loop == false}). Such a layer switches itself off when its animation ends
	 * ({@code LayerController.finishOneShot}), so a picture of it must be taken early: the preview service
	 * keeps only its first capture for such a slot.
	 */
	public boolean hasOneShotLayer(@Nullable BeamDefinition def) {
		if (def == null || def.layers == null) {
			return false;
		}
		for (BeamLayer l : def.layers) {
			EffectRecipe recipe = l == null || !l.enabled || l.effect == null ? null : resolver.resolve(l.effect);
			if (recipe != null && !recipe.loop) {
				return true;
			}
		}
		return false;
	}

	/** Private copies of the layers, so a caller mutating its definition later cannot confuse the comparison. */
	private static List<BeamLayer> copyLayers(BeamDefinition def) {
		if (def.layers == null) {
			return Collections.emptyList();
		}
		List<BeamLayer> out = new ArrayList<>(def.layers.size());
		for (BeamLayer l : def.layers) {
			out.add(l == null ? null : l.copy());
		}
		return out;
	}

	@Nullable private static int[][] collisionFlags(WorldView wv, int plane) {
		CollisionData[] maps = wv.getCollisionMaps();
		if (maps == null || plane < 0 || plane >= maps.length || maps[plane] == null) {
			return null;
		}
		return maps[plane].getFlags();
	}

	@Nullable private LocalPoint tileCentre(@Nullable LocalPoint tileLocal) {
		if (tileLocal == null) {
			return null;
		}
		WorldView wv = client.getWorldView(tileLocal.getWorldView());
		if (wv == null) {
			return null;
		}
		return LocalPoint.fromScene(tileLocal.getSceneX(), tileLocal.getSceneY(), wv);
	}
}
