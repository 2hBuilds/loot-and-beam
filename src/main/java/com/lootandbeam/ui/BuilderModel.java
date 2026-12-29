package com.lootandbeam.ui;

import com.lootandbeam.catalog.StockEffect;
import com.lootandbeam.model.BeamDefinition;
import com.lootandbeam.model.BeamLayer;
import com.lootandbeam.model.EffectDefaults;
import com.lootandbeam.model.EffectRecipe;
import com.lootandbeam.model.ObjectBudget;
import com.lootandbeam.model.OrbitDefinition;
import com.lootandbeam.model.OrbitDefinition.Direction;
import com.lootandbeam.model.OrbitDefinition.Lane;
import com.lootandbeam.model.OrbitDefinition.Pattern;
import java.awt.Color;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import javax.annotation.Nullable;

/**
 * The builder's edit state without any Swing: the working {@link BeamDefinition}, the two halves it is made of
 * and their dirty flags, the layer operations (toggle an effect on or off, remove, move, enable, edit) and the
 * STEP the builder is in. {@link BuilderTab} is a thin view over this so the rules are unit-tested in isolation.
 *
 * <p><b>The two halves.</b> The workbench holds ONE flat definition ({@link #working()}), exactly what the
 * renderer takes, but it is saved as two things and an item points at both: a BEAM (the centre pieces - beams,
 * spell effects, the centre-only creatures - {@link #beamSnapshot()}) and an ORBIT (the riders that circle it,
 * {@link #orbitSnapshot()}). Which half a layer belongs to is the catalogue's partition,
 * {@link StockEffect#isRiderLayer}: a creature, a dropped item or a piece of scenery that is not centre-only
 * rides, everything else - a beam, a spell, a kitten, a name the catalogue does not know - stands in the middle.
 * The riders are split into the orbit's rings (up to {@link OrbitDefinition#MAX_RINGS}) by the radius they circle
 * at ({@link BeamLayer#orbitRadius}); the builder keeps every ring's radius different. The two halves are loaded together
 * ({@link #load(BeamDefinition, OrbitDefinition)}) or one at a time ({@link #loadBeam}, {@link #loadOrbit}),
 * and each is dirty on its own ({@link #isBeamDirty()} / {@link #isOrbitDirty()}): a half is unsaved when its
 * content differs from what it was last loaded or marked saved with, so an edit dirties the half its layer
 * belongs to and nothing else, and a lane setting dirties the orbit. {@link #load(BeamDefinition)} is the legacy
 * flat load - a preset saved before orbits existed - whose riders are read into rings off the riders themselves
 * (each ring's direction from the sign of its first rider, its pace snapped onto
 * {@link OrbitDefinition#SPEEDS}, grouped, seed 0).
 *
 * <p>Storage is bounded PER HALF, never as one list: {@link BeamDefinition#MAX_CENTRE_LAYERS} centre pieces,
 * {@link Lane#MAX_RING_LAYERS} rider layers on each ring (never more than the ring has places)
 * ({@link #hasStorageRoom(StockEffect)}), because that is what each saved half can hold. The flat
 * {@link BeamDefinition#MAX_LAYERS} is the sum of them and is only ever reached by holding all of them.
 *
 * <p><b>The step machine.</b> The tab is always in exactly one {@link Step}:
 * <ul>
 * <li>{@link Step#IDLE} - a beam is open (or nothing is), nothing in progress. The effect grid is on this
 * screen and every cell is a TOGGLE: {@link #toggleEffect} adds a layer or takes one away at once, so there
 * is no "add" to commit and nothing to cancel.</li>
 * <li>{@link Step#EDITING} - a layer row was tapped. Edits go straight into the working definition through the
 * existing {@link #editLayer} path.</li>
 * </ul>
 *
 * <p><b>One thing at a time, and the cells are pure toggles (I1).</b> The tab shows ONE {@link Thing} at a time
 * - the beam in the middle, or one of the two orbits round it ({@link #thing()} / {@link #setThing}, which also
 * moves the lane cursor {@link #lane()}). A click on a catalogue cell is the ONE door into the build,
 * {@link #toggleEffect}: an effect that is not in the beam is turned ON at once - a KEPT layer from that moment,
 * seeded from the model's seed, standing on the lit thing (on a full ring another rider gives up a place) - and it becomes
 * the SELECTED chip, the layer in hand whose settings the panel edits. A click on a lit cell turns that layer
 * OFF: it is removed with the same ten-second undo the x on a chip offers ({@link #restoreRemoved()}). Nothing on
 * the bench is ever provisional - there is no try-out, no "Add layer" and nothing to cancel - so no boundary (a
 * load, a Save, a switch of the selector) has anything to drop, and what {@link #beamSnapshot()},
 * {@link #orbitSnapshot()} and the two dirty flags read is simply what the user built.
 *
 * <p><b>Turning a cell on again starts from the defaults.</b> A layer toggled off is gone, and nothing remembers
 * the size, lift or colour it was given: clicking that cell again seeds a fresh layer ({@link #seedLayer})
 * exactly as the first click did. The way back to the layer AS IT WAS is the undo, which is a different thing and
 * holds only the LAST removed layer - any other change to the beam drops it ({@link #forgetRemoved()}).
 *
 * <p>Every layer is a CHIP ({@link #chips()}, in layer order): what the "In this build:" list shows, one ROW per
 * layer since addendum K (the tab deals the rows beam first, then Orbit 1, then Orbit 2), each labelled as
 * {@link Chip#label()} gives it. One chip may be SELECTED ({@link #selectedChip()} / {@link #selectChip}, by
 * LAYER index - the index every other layer verb takes, and the one {@link Chip#index} carries), which is the
 * layer IN HAND - the row with the gold frame, and what the dev bridge's size / lift / repeat verbs write on;
 * selecting lights that chip's thing, and a cell turned on selects the layer it just made.
 *
 * <p><b>The pictures.</b> The workbench's centre slot is {@link #snapshot()}, the whole beam as it
 * stands, in both steps. It is a deep copy, so the panel, the preview worker and the client thread can never
 * write through to the model. It is NOT gated here: {@code PreviewService.gate} runs {@link #previewCopy} per
 * slot at the render boundary, which is where the current code puts that gate, and the panel still wants to
 * draw a layer the engine refuses.
 *
 * <p><b>The object budget.</b> Which copies of which layers register, and which keep their half-cycle
 * overlay, is the one rule the renderer follows too: {@link ObjectBudget#plan} - centre pieces in layer order,
 * then the ring copies, then the overlays that still fit (an overlay is the first thing a full pool costs an
 * effect). There is no per-tile limit since RuneLite 1.13, only the pile's pool of
 * {@link ObjectBudget#POOL} objects ({@link #maxObjects()}). {@link #budgetLabel()} is what that plan registers
 * for the working beam and {@link #objectCost} what it draws of one layer; the riders round it are
 * {@link #riderCount()} against {@link #riderCapacity()}.
 * {@link #canAddEffect} says no when the half the effect would be stored in is full, when the pool of
 * {@link #maxObjects()} has not one object left, or when its ring has no place for a rider even with every other
 * rider on it cut to one copy. {@link #toggleEffect} cuts nothing off other layers for the pool: the newcomer
 * takes the most of its seeded copies the pool still has room for (never less than one), and a FULL RING is
 * made room on by a rider holding several places giving one up ({@link #lastMadeRoom()} says so). So the pool of
 * 60 is split any way the player likes between the centre and the rings, and a row never says x3 while two
 * copies appear. {@link #canSetCount}, {@link #canEnable} and a dot on an EMPTY place ({@link #setSlot})
 * are refused when the pool would not draw every copy of the change with every layer that draws now still
 * drawing as many copies. A dot on a place another pet holds is a SWAP, which costs the pool nothing and is
 * never refused.
 *
 * <p><b>The orbit, and its PLACES (J1).</b> The riders stand on up to six rings at once if the user wants, and
 * each ring has its own size ({@link #setRadius}), places ({@link #setPlaces}) and decides which way it turns and how fast ({@link #setDirection}, {@link #setSpeed} -
 * {@link Direction#IDLE} parks the riders on their spokes; the pace is a magnitude on
 * {@link OrbitDefinition#SPEEDS} and the direction supplies the sign). WHERE they stand is the lane's SLOT MAP
 * and nothing else: fixed places at fixed angles, each holding one copy of
 * one pet or nothing ({@link #slots}, {@link #setSlot}, {@link #clearSlot}). The map is the source of truth - a
 * layer's {@link BeamLayer#count} is the places that name it, its {@link BeamLayer#copyPhases} their angles in
 * slot order and its {@link BeamLayer#orbitPhase} the first of them ({@link #applySlots}, which is
 * {@link Lane#normalize()} itself) - so a rider with no place is not on the bench at all, gaps are allowed
 * (three riders need not be spread evenly any more), and the whole lane still turns together. {@link #fill} is
 * the QUICK FILL (J4) that re-paints a lane's map with the pets it already carries, evenly spread by a
 * {@link Pattern}; it adds no copy and takes none away, and {@link Lane#pattern} keeps the one last applied.
 * A joining rider goes onto the
 * CURRENT ring ({@link #lane()} / {@link #setLane}). The riders standing
 * round the pile are {@link ObjectBudget.Plan#riders()}, the number this class shows.
 *
 * <p><b>The knobs.</b> The tab never writes a {@link BeamLayer} field itself: size steps through
 * {@link #stepSize} along {@link #SIZE_STEPS}, height through {@link #stepLift} in {@link #LIFT_STEP}s, the
 * places a rider holds through the dots ({@link #setSlot} / {@link #clearSlot}, with {@link #setCount} as the
 * count-shaped way of saying the same thing),
 * and anything else through {@link #editLayer}. Every one of them says whether anything changed, and a real
 * change shows in the dirty flag of the half it touched. A new rider starts from the seed the model was given
 * ({@link #BuilderModel(Function, Predicate)} - the registry's seed, which lays the player's own default size and
 * lift over {@link StockEffect#defaultLayer()}) at the size ITS LANE seeds ({@link #seedLayerOn}: the outer lane's
 * riders stand a tile further off, so they start at {@link StockEffect#OUTER_RIDER_SEED_SCALE} where the pile's
 * start at {@link StockEffect#RIDER_SEED_SCALE} - unless the player has stored a size of their own for that
 * effect, which the SECOND thing the model is given answers ({@link #hasStoredSize}) and which overrides either
 * lane), and {@link #defaultEntryFrom} reads a layer's size and lift back as such a default.
 *
 * <p>Not thread-safe by design: the tab owns it and touches it on the EDT only. Anything handed to another
 * thread (the preview, the store) goes through {@link #snapshot()} or one of the snapshots above.
 */
public final class BuilderModel {
	/** What the builder is doing; see the class javadoc. */
	public enum Step {
		IDLE,
		EDITING
	}

	/**
	 * The one thing the Build tab is showing (H1): the beam in the middle, or one of the rings round it.
	 * Exactly one is lit ({@link BuilderModel#thing()}), and it decides which grid the tab offers and where a
	 * joining layer stands. It is the same choice as the ring cursor, said the tab's way: {@link #ORBIT_1} is
	 * ring 1 (index 0), {@link #ORBIT_2} ring 2 and so on up to {@link #ORBIT_6}, and {@link #BEAM} is no ring at
	 * all - the centre pieces, which are what the riders circle.
	 */
	public enum Thing {
		/** The centre pieces - beams, spell effects, centre-only creatures. No ring. */
		BEAM(-1, "Beam", "beam"),
		ORBIT_1(0, "Orbit 1", "orbit1"),
		ORBIT_2(1, "Orbit 2", "orbit2"),
		ORBIT_3(2, "Orbit 3", "orbit3"),
		ORBIT_4(3, "Orbit 4", "orbit4"),
		ORBIT_5(4, "Orbit 5", "orbit5"),
		ORBIT_6(5, "Orbit 6", "orbit6");

		private final int ring;
		private final String label;
		private final String key;

		Thing(int ring, String label, String key) {
			this.ring = ring;
			this.label = label;
			this.key = key;
		}

		/** The ring (0-based) this thing stands for; {@link #NO_RING} (-1) for {@link #BEAM}. */
		public int ring() {
			return ring;
		}

		/** What the selector button reads ("Beam", "Orbit 1", "Orbit 2", ...) and what a chip's suffix names. */
		public String label() {
			return label;
		}

		/** The dev bridge's word for it: {@code thing=beam|orbit1|...|orbit6} (H9). */
		public String key() {
			return key;
		}

		/** The thing a ring belongs to: {@code ORBIT_<ring+1>}; {@link #BEAM} for {@link #NO_RING} or an index out of range. */
		public static Thing of(int ring) {
			return ring >= 0 && ring < OrbitDefinition.MAX_RINGS ? values()[ring + 1] : BEAM;
		}
	}

	/** The ring index of a centre piece: no ring. */
	public static final int NO_RING = -1;

	/** What {@link #toggleEffect} did with the cell that was clicked. */
	public enum Toggle {
		/** The effect was not in the beam, so a layer of it was appended - and it is the chip in hand (I1). */
		ADDED,
		/** The effect was already a layer, so that layer was taken out (with the usual one-layer undo). */
		REMOVED,
		/**
		 * Nothing changed: not even one copy of the effect could be made room for
		 * ({@link BuilderModel#canAddEffect}) - {@link BuilderModel#maxObjects()} single-copy layers already draw,
		 * or the wide ring is full of single riders - or the half it would be stored in is full
		 * ({@link BuilderModel#hasStorageRoom(StockEffect)}).
		 */
		REFUSED_FULL
	}

	// ---------------------------------------------------------------- presets the tab offers (proposal 2.2 C/D)

	/** Spin button "None": {@link BeamLayer#spinSpeed} in JAU per client tick. */
	public static final int SPIN_NONE = 0;
	/** Spin button "Slow" - about one turn every 10 s. */
	public static final int SPIN_SLOW = 4;
	/** Spin button "Fast" - about one turn every 3.5 s. */
	public static final int SPIN_FAST = 12;
	/** "Float" tick box on: {@link BeamLayer#bobAmplitude} in local units (128 = one tile). */
	public static final int FLOAT_AMPLITUDE = 32;
	/** "Float" tick box on: {@link BeamLayer#bobPeriodTicks} (20 ms each), the {@code BeamLayer} default. */
	public static final int FLOAT_PERIOD = 50;
	/** Ring speed "Parked" on the legacy speed row: the lane is {@link Direction#IDLE}, its riders stand on their spokes. */
	public static final int RING_SPEED_PARKED = 0;
	/**
	 * The sizes "Bigger" / "Smaller" step through ({@link #stepSize}), percent of the effect's own scale: fine
	 * at the small end, where a quarter-tile mini lives, coarser above. A value between two entries (a
	 * catalogue mini at 12%, an imported 300%) lands on the table with one press.
	 */
	public static final int[] SIZE_STEPS = {10, 15, 20, 25, 30, 40, 50, 65, 80, 100, 125, 150};
	/** How far one "Up" / "Down" press moves {@link BeamLayer#heightOffset}, local units (128 = one tile). */
	public static final int LIFT_STEP = 4;

	/**
	 * The centre piece {@link #newDefinition} starts a beam with: the modern lootbeam, the campaign's verdict on
	 * what a beam should look like before anything is added to it (report section 2, MODERN &gt; CLASSIC &gt;
	 * FIRE as a centre). Skipped in the impossible case that the catalogue ever marks it unverified.
	 */
	private static final StockEffect SEED = StockEffect.MODERN;

	/** Prefix of the generated beam names; see {@link #nextDefaultName}. */
	private static final String DEFAULT_NAME_PREFIX = "Beam ";
	/** What the orbit half of a legacy flat preset is called on the bench, after the beam's name. */
	private static final String ORBIT_NAME_SUFFIX = " orbit";
	/** Name of a piece definition whose layer names no catalogue entry and carries no usable label. */
	private static final String PIECE_FALLBACK_NAME = "Layer";
	/** One swatch on the colour row: a label and the colour it sets. */
	public static final class NamedColour {
		public final String name;
		public final Color color;

		public NamedColour(String name, Color color) {
			this.name = name;
			this.color = color;
		}

		/** RRGGBB, no hash - the form {@link BeamLayer#color1} stores. */
		public String hex() {
			return Ui.toHex(color);
		}

		@Override public String toString() {
			return name;
		}
	}

	/**
	 * The fixed swatch row (proposal 2.2: {@code [S][G][R][G][B][P][W][+]}). The leading "Stock" swatch is NOT
	 * in here because it is not a colour: stock means {@code color1 == null}, i.e. the recipe's own colours, and
	 * that is what the layer editor writes for a null {@link Color}. The trailing {@code [+]} is the live
	 * RuneLite colour picker, which produces any colour at all.
	 */
	public static final List<NamedColour> PALETTE = palette();

	/**
	 * Where a joining effect's layer comes from: {@link StockEffect#defaultLayer()} on its own, or the registry's
	 * seed, which lays the player's per-effect default over it. Never returns a shared object to us - and if it
	 * ever did, {@link #seedLayer} copies what it is given.
	 */
	private final Function<StockEffect, BeamLayer> seeder;

	/**
	 * Whether the player has stored a SIZE of their own for that effect ({@link EffectDefaults.Entry#scalePct}) -
	 * the one thing that beats the lane's seed size, since a size the player chose is their answer on either lane
	 * ({@link #seedLayerOn}, K7/L2). The tab passes the store's own answer. Asked only when a rider joins the
	 * outer lane, and never for a centre piece.
	 */
	private final Predicate<StockEffect> hasStoredSize;

	@Nullable private BeamDefinition working;
	/**
	 * The orbit half's identity (id, name, custom, createdFrom) and the settings of its two lanes (direction,
	 * speed, pattern, seed). Its rider lists are always EMPTY: the riders live in {@link #working}, and
	 * {@link #orbitSnapshot()} puts the two together. Fresh for a bench that was not given an orbit.
	 */
	private OrbitDefinition orbit = freshOrbit();
	/** The ring cursor (0-based): the ring a joining rider is added to ({@link #lane()}); see {@link #setLane}. */
	private int ringCursor = 0;

	/** The beam half as it was last loaded or marked saved; null with nothing loaded. */
	@Nullable private BeamDefinition savedBeam;
	/** The orbit half as it was last loaded or marked saved; null with nothing loaded or no riders then. */
	@Nullable private OrbitDefinition savedOrbit;
	/** The beam half exists nowhere else yet ({@link #newDefinition}): unsaved whatever it holds. */
	private boolean beamForced;
	/** The same for the orbit half. */
	private boolean orbitForced;

	/** The layer {@link Step#EDITING} is editing, or -1 while {@link Step#IDLE}. */
	private int editingIndex = -1;
	/** The thing the tab is showing (H1); the bench opens on the beam. A cursor: it dirties nothing. */
	private Thing thing = Thing.BEAM;
	/** The selected chip as a LAYER index, or -1 - {@link #selectedChip()}: the layer in hand (I3). */
	private int selectedIndex = -1;
	/** The last removed layer, kept for one undo; cleared by the next mutation or {@link #forgetRemoved()}. */
	@Nullable private BeamLayer removedLayer;
	private int removedIndex = -1;
	/**
	 * The ring maps as they stood when {@link #removedLayer} left the bench, so {@link #restoreRemoved()}
	 * puts it back IN ITS PLACES - and, when it was pushed out of its last place by a dot ({@link #setSlot}),
	 * takes that place back off the pet that took it. Null for a removal recorded with nothing loaded.
	 */
	@Nullable private List<String[]> removedMaps;
	/**
	 * The rider {@link #applySlots} last took off the bench because no place named it, and the index it stood
	 * at - what a dot that pushed a pet out of its last place offers as the Undo. Read immediately after the
	 * call that could drop one: the next {@link #applySlots} clears it.
	 */
	@Nullable private BeamLayer droppedLayer;
	private int droppedIndex = -1;

	/**
	 * What the last {@link #toggleEffect} cut off other layers to make room for the new one,
	 * one line per trimmed layer in layer order ("Baby green dragon now x2"); empty when nothing was trimmed.
	 * Cleared at the start of every toggle, add and lane change, and with the beam on {@link #load}.
	 */
	private final List<String> madeRoom = new ArrayList<>();

	/** Where {@link #reshuffle} draws a lane's next seed from. */
	private final Random shuffles = new Random();

	/** The recipe the renderer would draw a layer with: its verified catalogue effect's, or null - the plan's input. */
	private static final Function<BeamLayer, EffectRecipe> RECIPES = l -> {
		StockEffect e = renderableEffect(l);
		return e == null ? null : e.getRecipe();
	};

	/** A model whose joining layers are the catalogue's own {@link StockEffect#defaultLayer()}. */
	public BuilderModel() {
		this(StockEffect::defaultLayer, e -> false);
	}

	/**
	 * The model as the tab builds it (L2): joining layers come from {@code seeder} - the registry's seed, which
	 * lays the player's own default size and lift for that effect over the catalogue's layer - and
	 * {@code hasStoredSize} is the store's answer to "has this player stored a SIZE for that effect"
	 * ({@link EffectDefaults.Entry#scalePct}), which is the one thing that beats the size a lane seeds
	 * ({@link #seedLayerOn}). A null seed result falls back to {@link StockEffect#defaultLayer()}; whatever the
	 * seed returns is copied, never kept.
	 */
	public BuilderModel(Function<StockEffect, BeamLayer> seeder, Predicate<StockEffect> hasStoredSize) {
		this.seeder = seeder;
		this.hasStoredSize = hasStoredSize;
	}

	/** Deep copy that keeps the id (unlike {@code copyAsCustom}, which mints a new one). */
	public static BeamDefinition deepCopy(BeamDefinition src) {
		BeamDefinition d = new BeamDefinition();
		d.id = src.id;
		d.name = src.name;
		d.custom = src.custom;
		d.createdFrom = src.createdFrom;
		if (src.layers != null) {
			for (BeamLayer l : src.layers) {
				if (l != null) {
					d.layers.add(l.copy());
				}
			}
		}
		return d;
	}

	/**
	 * The copy handed to the renderer: {@link #deepCopy} with every layer whose effect is unknown to the
	 * catalogue or not {@link StockEffect#isVerified() verified} switched off. The pickers never offer such
	 * effects, but a custom beam from custom-beams.json or an Import paste can name one, and this is the UI's
	 * last gate before {@code BeamManager.showWorkbench}: an unproven (model, animation) pairing never reaches a
	 * RuneLiteObject from here. Layers are disabled, not dropped, and the source is untouched, so the builder
	 * keeps showing and saving the layer as the user left it. The result may be {@link BeamDefinition#isEmpty()}.
	 */
	public static BeamDefinition previewCopy(BeamDefinition src) {
		BeamDefinition d = deepCopy(src);
		for (BeamLayer l : d.layers) {
			if (!isRenderable(l)) {
				l.enabled = false;
			}
		}
		return d;
	}

	/** True when the layer names a verified catalogue effect - the only kind the renderer may be given. */
	public static boolean isRenderable(@Nullable BeamLayer l) {
		return renderableEffect(l) != null;
	}

	/**
	 * True when the Orbit grid offers this effect: it rides an orbit ({@link StockEffect#isRiderEffect()} - a
	 * creature, a dropped item or a piece of scenery that the catalogue has not marked centre-only; a kitten or a
	 * hellpuppy is illegible at rider size, so it stays a centre piece) AND its pairing is
	 * {@link StockEffect#isVerified() verified}, since nothing unverified is offered anywhere. Beams and spell
	 * effects are what the riders circle and never join them. Which HALF a layer already in the beam belongs to
	 * is the partition alone, {@link StockEffect#isRiderLayer} ({@link #laneOf}).
	 */
	public static boolean isRiderEffect(@Nullable StockEffect e) {
		return e != null && e.isRiderEffect() && e.isVerified();
	}

	// ---------------------------------------------------------------- the working definition

	/**
	 * The LEGACY flat load: a private copy of {@code def} becomes the working definition - both halves in one
	 * list, as a preset saved before orbits existed holds them - with the riders read into the two lanes off the
	 * riders themselves: each lane's direction from the sign of its first rider's
	 * {@link BeamLayer#orbitSpeed} (0 is {@link Direction#IDLE}), its pace that speed snapped onto
	 * {@link OrbitDefinition#SPEEDS} (an idle lane at {@link OrbitDefinition#DEFAULT_SPEED}), grouped, seed 0 -
	 * and then written back onto every rider of the lane, so the riders agree with the lane they are read as. Such
	 * a preset carries no SLOT MAP either, so each lane is PLACED once, by the old even spread snapped onto its
	 * places ({@link Lane#normalize()}), and is a slot orbit from then on. The
	 * orbit half is a NEW custom orbit named after the beam ("&lt;name&gt; orbit"); the current lane is the
	 * first rider's, or the pile for a beam with none. Both halves start clean, and everything that belonged to
	 * the bench that was open goes: the chip selection, the step in progress, the removal undo.
	 */
	public void load(@Nullable BeamDefinition def) {
		if (def == null) {
			clear();
			return;
		}
		String name = def.name == null ? "" : def.name.trim();
		BeamDefinition d = deepCopy(def);
		d.normalize();
		OrbitDefinition o = freshOrbit();
		o.name = name.isEmpty() ? o.name : name + ORBIT_NAME_SUFFIX;
		// A preset from before the rings knew two radii (40 and 128): anything else snaps to the nearer of them.
		for (BeamLayer l : d.layers) {
			if (isOrbitLayer(l)) {
				l.orbitRadius = legacyRadius(l.orbitRadius);
			}
		}
		deriveLanes(o, d.layers);
		// No map: a flat preset was saved before the slot rings, so its riders are PLACED by the old even spread
		// snapped onto the places, once (Lane.normalize derives a map for a lane that has none and keeps it).
		for (Lane l : o.rings) {
			l.slots = null;
		}
		install(d, o, firstRiderLane(o, d.layers));
	}

	/**
	 * Loads the two halves onto the bench: the beam's centre pieces, then the orbit's inner riders, then its
	 * outer riders - the order the registry composes and the renderer registers. Either may be null: no beam is an
	 * empty centre under a fresh custom beam ("+ New orbit"), no orbit is a bench with no riders. A rider layer
	 * inside {@code beam} is IGNORED - a saved beam holds centre pieces only, and a flat legacy preset goes
	 * through {@link #load(BeamDefinition)}. Both halves start clean, with the orbit's own lane settings, on the
	 * lane of its first rider (the pile when it has none). Everything of the previous bench goes, as for
	 * {@link #load(BeamDefinition)}; both null is the same as {@code load(null)}: nothing open.
	 */
	public void load(@Nullable BeamDefinition beam, @Nullable OrbitDefinition orbit) {
		if (beam == null && orbit == null) {
			clear();
			return;
		}
		BeamDefinition d = beam == null ? emptyCentre() : centreOnly(beam);
		OrbitDefinition o = addRiders(d, orbit);
		install(d, settingsOf(o), firstLane(o));
	}

	/**
	 * Replaces the CENTRE half only: the working beam's centre pieces become copies of {@code beam}'s non-rider
	 * layers (none for null, under a fresh custom beam), the working definition takes the beam's id, name and
	 * provenance, and the beam half starts clean - the riders, their lanes and the orbit's dirty flag are
	 * untouched. The centre pieces go first in the list, the riders after them. Any step in progress, the chip
	 * selection, the removal undo and the notice goes. With nothing open this is {@code load(beam, null)}.
	 */
	public void loadBeam(@Nullable BeamDefinition beam) {
		if (working == null) {
			load(beam, null);
			return;
		}
		BeamDefinition d = beam == null ? emptyCentre() : centreOnly(beam);
		for (BeamLayer l : working.layers) {
			if (isOrbitLayer(l)) {
				d.layers.add(l);
			}
		}
		working = d;
		beamForced = false;
		savedBeam = beamSnapshot();
		resetBench();
	}

	/**
	 * Replaces the ORBIT half only - BOTH lanes: every rider layer leaves the bench and copies of {@code orbit}'s
	 * inner riders then its outer riders join after the centre pieces, on their lane's ring and pace, with the
	 * orbit's identity and lane settings, re-spread by each lane's pattern; the current lane becomes the lane of
	 * its first rider. Null empties the orbit half under a fresh custom orbit. The orbit half starts clean - the
	 * centre pieces and the beam's dirty flag are untouched. Any step in progress, the chip selection, the
	 * removal undo and the notice goes. With nothing open this is {@code load(null, orbit)}.
	 */
	public void loadOrbit(@Nullable OrbitDefinition orbit) {
		if (working == null) {
			load(null, orbit);
			return;
		}
		working.layers.removeIf(BuilderModel::isOrbitLayer);
		OrbitDefinition o = addRiders(working, orbit);
		this.orbit = settingsOf(o);
		ringCursor = firstLane(o);
		writeLanes();
		applySlots();
		orbitForced = false;
		savedOrbit = orbitSnapshot();
		resetBench();
	}

	/**
	 * Starts a brand-new custom beam on the workbench, SEEDED with the modern lootbeam as its centre piece and
	 * with the current lane on the pile at {@link OrbitDefinition#DEFAULT_SPEED} - so the workbench never opens on an
	 * empty tile and the first creature the user clicks is already a ring of riders round a beam (the campaign's
	 * best-looking default, report section 2). It exists nowhere else yet, so its beam half starts dirty - with
	 * explicit saving the tab shows "Unsaved changes." until Save writes it to the store. There is no orbit yet.
	 *
	 * @param name usually {@link #nextDefaultName}; blank falls back to {@code BeamDefinition.normalize}'s
	 * "Custom beam"
	 * @return the live working definition (the same object {@link #working()} returns)
	 */
	public BeamDefinition newDefinition(@Nullable String name) {
		load(BeamDefinition.newCustom(name == null ? "" : name.trim()), null);
		if (SEED.isVerified()) {
			working.layers.add(seedLayer(SEED));
		}
		beamForced = true;
		return working;
	}

	public boolean hasDefinition() {
		return working != null;
	}

	/** The live working definition (mutable, EDT only); null when nothing is loaded. */
	@Nullable public BeamDefinition working() {
		return working;
	}

	/** An independent copy of the whole flat definition, safe to hand to other threads; null when nothing is loaded. */
	@Nullable public BeamDefinition snapshot() {
		return working == null ? null : deepCopy(working);
	}

	/**
	 * The BEAM half: a copy of the working definition holding its centre pieces only (every layer that is not
	 * a rider by the catalogue's partition, {@link StockEffect#isRiderLayer}), in their order, under the working
	 * id, name and provenance - what Save writes to the beam library. Null when nothing is loaded; may hold no
	 * layers at all (a bench that is only an orbit). Every centre piece on the bench is in it: nothing here is
	 * provisional (I1), so what this hands the store is what the user sees.
	 */
	@Nullable public BeamDefinition beamSnapshot() {
		if (working == null) {
			return null;
		}
		BeamDefinition d = deepCopy(working);
		d.layers.removeIf(BuilderModel::isOrbitLayer);
		return d;
	}

	/**
	 * The ORBIT half: the bench's orbit (its id, name and provenance, the two lanes' direction, pace, pattern and
	 * seed) with copies of the working riders dealt into the lanes by the ring each stands on
	 * (the ring whose radius it stands at, {@link #laneOfRider}),
	 * normalized, so every rider carries its lane's ring and signed pace - what Save writes to the orbit
	 * library. NULL when there are no rider layers on the bench (or nothing is loaded): an empty orbit is no
	 * orbit, and the bound Save writes no orbit id for it.
	 */
	@Nullable public OrbitDefinition orbitSnapshot() {
		if (working == null) {
			return null;
		}
		OrbitDefinition o = orbit.copy();
		boolean any = false;
		for (BeamLayer l : working.layers) {
			if (isOrbitLayer(l)) {
				o.rings.get(laneOfRider(l)).riders.add(l.copy());
				any = true;
			}
		}
		if (!any) {
			return null;
		}
		o.normalize();
		return o;
	}

	/** Either half is unsaved: {@link #isBeamDirty()} or {@link #isOrbitDirty()}. */
	public boolean isDirty() {
		return isBeamDirty() || isOrbitDirty();
	}

	/**
	 * The BEAM half is unsaved: its centre pieces or its name differ from what it was loaded or last
	 * {@link #markBeamSaved() marked saved} with, or it is a brand-new beam that exists nowhere else yet
	 * ({@link #newDefinition}). An edit to a rider or to a lane never dirties it.
	 */
	public boolean isBeamDirty() {
		return working != null && (beamForced || !sameBeam(beamSnapshot(), savedBeam));
	}

	/**
	 * The ORBIT half is unsaved: its riders (in either lane) or a lane's direction, pace, pattern or seed differ
	 * from what it was loaded or last {@link #markOrbitSaved() marked saved} with - which includes the last rider
	 * leaving a loaded orbit, and the first rider joining a bench that had none. Otherwise never true while the
	 * bench has no riders and had none when it was loaded or saved; an edit to a centre piece or to the name never
	 * dirties it (renaming an orbit is not an edit to it, as {@link OrbitDefinition#equals} says).
	 */
	public boolean isOrbitDirty() {
		if (working == null) {
			return false;
		}
		OrbitDefinition now = orbitSnapshot();
		return !Objects.equals(now, savedOrbit) || (now != null && orbitForced);
	}

	/** The beam half has just been written to the store: what is on the bench now is what is on disk. */
	public void markBeamSaved() {
		if (working == null) {
			return;
		}
		beamForced = false;
		savedBeam = beamSnapshot();
	}

	/**
	 * The orbit half has just been written to the store (or its riders removed from it): the bench is what is on
	 * disk.
	 */
	public void markOrbitSaved() {
		if (working == null) {
			return;
		}
		orbitForced = false;
		savedOrbit = orbitSnapshot();
	}

	// ---------------------------------------------------------------- the orbit's identity

	/** The bench's orbit id - the id {@link #orbitSnapshot()} carries; null when nothing is loaded. */
	@Nullable public String orbitId() {
		return working == null ? null : orbit.id;
	}

	/** The bench's orbit name - the name {@link #orbitSnapshot()} carries; null when nothing is loaded. */
	@Nullable public String orbitName() {
		return working == null ? null : orbit.name;
	}

	/**
	 * Names the bench's orbit (the Save dialog's name for a new orbit, or a rename). Not an edit to the orbit -
	 * the store entry is what carries the name, and {@link OrbitDefinition#equals} leaves it out - so it never
	 * dirties the orbit half. Blank is refused.
	 *
	 * @return true when the name changed
	 */
	public boolean setOrbitName(@Nullable String name) {
		if (working == null) {
			return false;
		}
		String n = name == null ? "" : name.trim();
		if (n.isEmpty() || n.equals(orbit.name)) {
			return false;
		}
		orbit.name = n;
		return true;
	}

	// ---------------------------------------------------------------- names

	/**
	 * "Beam 1", "Beam 2", ... - the smallest free number at or above 1, comparing trimmed and case-insensitively
	 * so a saved "beam 2" is not offered again. Null and null entries are treated as "nothing is taken"; names
	 * that are not of this shape are simply not in the way.
	 *
	 * @param existingNames every beam name already in the catalogue (the store's custom beams)
	 */
	public static String nextDefaultName(@Nullable Collection<String> existingNames) {
		Set<String> taken = new HashSet<>();
		if (existingNames != null) {
			for (String n : existingNames) {
				if (n != null) {
					taken.add(n.trim().toLowerCase(Locale.ROOT));
				}
			}
		}
		// At most taken.size() + 1 turns: one of the first taken.size() + 1 candidates cannot be in the set.
		for (int i = 1; ; i++) {
			String name = DEFAULT_NAME_PREFIX + i;
			if (!taken.contains(name.toLowerCase(Locale.ROOT))) {
				return name;
			}
		}
	}

	/**
	 * What to call a beam once it has parts: the first layer's effect name on its own, or "&lt;first&gt; with
	 * &lt;second&gt;" from two layers on (proposal 2.2 state E, e.g. "Modern beam with Fire"). A layer whose
	 * effect is not in the catalogue contributes its stored effect name, so an imported beam still gets a
	 * readable suggestion.
	 *
	 * @return null when there is nothing to name it after (no definition, no layers) - the caller falls back to
	 * {@link #nextDefaultName}
	 */
	@Nullable public static String suggestedName(@Nullable BeamDefinition def) {
		if (def == null || def.layers == null) {
			return null;
		}
		String first = null;
		String second = null;
		for (BeamLayer l : def.layers) {
			String label = effectLabel(l);
			if (label == null) {
				continue;
			}
			if (first == null) {
				first = label;
			} else {
				second = label;
				break;
			}
		}
		if (first == null) {
			return null;
		}
		return second == null ? first : first + " with " + second;
	}

	/** The catalogue display name for a layer's effect, its raw effect name when unknown, null when it has none. */
	@Nullable private static String effectLabel(@Nullable BeamLayer l) {
		if (l == null || l.effect == null || l.effect.isEmpty()) {
			return null;
		}
		StockEffect e = StockEffect.byName(l.effect);
		return e == null ? l.effect : e.getDisplayName();
	}

	// ---------------------------------------------------------------- the object budget

	/** How many layers the working beam holds in all, both halves - its storage, not what it draws ({@link #budgetLabel()}). */
	public int layerCount() {
		return working == null ? 0 : working.layers.size();
	}

	/** Centre pieces a saved beam stores ({@link BeamDefinition#MAX_CENTRE_LAYERS}); {@link #centreLayerCount()} is used. */
	public int maxCentreLayers() {
		return BeamDefinition.MAX_CENTRE_LAYERS;
	}

	/** Layers stored in the centre half - every layer that is not a rider by the partition, shown or not, drawn or not. */
	public int centreLayerCount() {
		if (working == null) {
			return 0;
		}
		int n = 0;
		for (BeamLayer l : working.layers) {
			if (!isOrbitLayer(l)) {
				n++;
			}
		}
		return n;
	}

	/** Rider layers stored on ring {@code ring}, shown or not; 0 for {@link #NO_RING} or a ring that does not exist. */
	public int riderLayerCount(int ring) {
		return working == null || !isLane(ring) ? 0 : ridersOn(ring).size();
	}

	/** The pile's drawing budget: {@link ObjectBudget#POOL} registered objects. */
	public int maxObjects() {
		return ObjectBudget.POOL;
	}

	/**
	 * The registered objects the layer at {@code layerIndex} costs in the plan of the beam AS IT STANDS: the
	 * copies the plan DRAWS (which may be fewer than its count), doubled when the plan kept its half-cycle
	 * overlay; 0 when the plan draws none of it - it is hidden, names an effect the catalogue does not know or
	 * has not verified ({@link #isRenderable}), had no room left in the pool after the objects registered before it, or the
	 * index is bad.
	 */
	public int objectCost(int layerIndex) {
		ObjectBudget.Slot s = validIndex(layerIndex) ? plan().slot(layerIndex) : null;
		return s == null ? 0 : s.objects();
	}

	/**
	 * True when {@link #toggleEffect} would put {@code e} in the beam: the half it would be stored in has room
	 * ({@link #hasStorageRoom(StockEffect)}), the pool of {@link #maxObjects()} still has an object for one copy of
	 * it ({@link #copiesDrawn()} below the pool - overlays do not count, they register last and are the first thing
	 * the pool drops), and, for a rider, its ring has a place for it: a free one, or one that a rider holding more
	 * than a single place can give up ({@link #freePlace}). Nothing is cut from another layer for it. False for
	 * null.
	 */
	public boolean canAddEffect(@Nullable StockEffect e) {
		if (e == null || !hasStorageRoom(e) || copiesDrawn() >= maxObjects()) {
			return false;
		}
		return !isRiderEffect(e) || ringHasPlace(lane());
	}

	/**
	 * Whether the half {@code e} would be stored in has a slot free: the centre half ({@link #maxCentreLayers()})
	 * for a centre piece - or for null, which is what a name the catalogue does not know is stored as - and the
	 * CURRENT ring ({@link #lane()}) for a rider by the partition
	 * ({@link StockEffect#isRiderEffect()}). Nothing to do with the drawing budget; false with nothing loaded.
	 */
	public boolean hasStorageRoom(@Nullable StockEffect e) {
		return e != null && e.isRiderEffect() ? hasStorageRoomIn(lane()) : hasStorageRoomIn(NO_RING);
	}

	/**
	 * "n of 60 objects" for the Build tab's header - what the plan registers against {@link #maxObjects()}: every
	 * object of the pile, centre pieces, riders on every ring and overlays alike. The riders on their own are
	 * {@link #riderCount()}.
	 */
	public String budgetLabel() {
		ObjectBudget.Plan p = plan();
		return p.used + " of " + maxObjects() + " objects";
	}

	/**
	 * What the last {@link #toggleEffect} cut off OTHER layers to make room for the new one:
	 * one entry per trimmed layer, in layer order, as "&lt;display name&gt; now x&lt;count&gt;" (the count it
	 * was left with, e.g. "Baby green dragon now x2") - the pet whose place a joining pet took on a full ring, or
	 * whose place a dot took ({@link #setSlot}). Empty when nothing was trimmed - a toggle off, a refused click,
	 * an emptied place, an effect that fitted as it was. The tab reads it as the status notice, since a cut copy
	 * is a change the user did not ask for and cannot see anywhere else. Cleared at the start of every toggle,
	 * add, dot and ring change.
	 *
	 * @return an immutable snapshot
	 */
	public List<String> lastMadeRoom() {
		return Collections.unmodifiableList(new ArrayList<>(madeRoom));
	}

	/**
	 * A storage slot is free in one half: the centre half for {@link #NO_RING}, the ring otherwise. Nothing to do
	 * with the drawing budget.
	 */
	private boolean hasStorageRoomIn(int half) {
		if (working == null) {
			return false;
		}
		if (half == NO_RING) {
			return centreLayerCount() < BeamDefinition.MAX_CENTRE_LAYERS;
		}
		return half < orbit.rings.size() && riderLayerCount(half) < orbit.rings.get(half).maxLayers();
	}

	/**
	 * Copies the plan draws, overlays not counted: what the layers spend of the pool before the finishing
	 * touches. The number {@link #canAddEffect} judges a new single copy against.
	 */
	private int copiesDrawn() {
		int n = 0;
		for (ObjectBudget.Slot s : plan().slots) {
			n += s.copies;
		}
		return n;
	}

	/** Objects of the pool no layer has asked for: {@link #maxObjects()} less {@link #copiesDrawn()}. */
	public int poolRoom() {
		return maxObjects() - copiesDrawn();
	}

	/**
	 * True when ring {@code ring} has a place for one more pet: a free one, or one a rider holding more than a
	 * single place can give up ({@link #freePlace}) - a full ring is made room on, not refused.
	 */
	private boolean ringHasPlace(int ring) {
		if (working == null || ring < 0 || ring >= orbit.rings.size()) {
			return false;
		}
		Lane lane = orbit.rings.get(ring);
		for (int k = 0; k < lane.slotCount(); k++) {
			if (lane.isFree(k)) {
				return true;
			}
		}
		for (BeamLayer l : ridersOn(ring)) {
			if (lane.slotsOf(l.effect).length > 1) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The plan of the working beam as it stands (an empty plan with nothing loaded) - the whole truth about
	 * what draws, for the tab and the tests in this package; every public answer here is read off it.
	 */
	ObjectBudget.Plan plan() {
		return plan(working == null ? Collections.<BeamLayer>emptyList() : working.layers);
	}

	/** The shared budget rule over any layer list, with the renderer's view of what draws. */
	private static ObjectBudget.Plan plan(List<BeamLayer> layers) {
		return ObjectBudget.plan(layers, RECIPES);
	}

	/**
	 * Whether a proposed layer list is acceptable: the plan of {@code candidate} draws EVERY copy of the layer at
	 * {@code index} (when it is shown and renderable; a hidden or never-drawn one has nothing to draw) and every
	 * layer the plan of the working beam draws now still draws as many copies - the candidate holds the very same
	 * objects but the one being changed, so they are matched by identity. That is the pool of
	 * {@link #maxObjects()} speaking: nothing goes over it. An overlay may come or go: that is the plan's own
	 * overlay drop, not a trim.
	 */
	private boolean fits(List<BeamLayer> candidate, int index) {
		ObjectBudget.Plan then = plan(candidate);
		BeamLayer subject = candidate.get(index);
		if (subject.enabled && isRenderable(subject) && then.slot(index).copies != clampCount(subject.count)) {
			return false;
		}
		ObjectBudget.Plan now = plan();
		for (int i = 0; i < working.layers.size(); i++) {
			if (!now.drawn(i)) {
				continue;
			}
			BeamLayer l = working.layers.get(i);
			for (int j = 0; j < candidate.size(); j++) {
				if (candidate.get(j) == l && then.slot(j).copies < now.slot(i).copies) {
					return false;
				}
			}
		}
		return true;
	}

	/** The clamp {@code BeamLayer.normalize} applies to a count, so an unnormalized layer never reads as free. */
	private static int clampCount(int count) {
		return Math.max(1, Math.min(BeamLayer.MAX_COUNT, count));
	}

	/** The working layers with the one at {@code index} replaced by {@code replacement}: a candidate for {@link #fits}. */
	private List<BeamLayer> withReplaced(int index, BeamLayer replacement) {
		List<BeamLayer> candidate = new ArrayList<>(working.layers);
		candidate.set(index, replacement);
		return candidate;
	}

	/** The verified catalogue effect a layer names - the only kind the renderer draws - or null. */
	@Nullable private static StockEffect renderableEffect(@Nullable BeamLayer l) {
		StockEffect e = l == null ? null : StockEffect.byName(l.effect);
		return e != null && e.isVerified() ? e : null;
	}

	/**
	 * Appends {@code l} to the working beam, PLACES it and fits it to the pool. Call only after
	 * {@link #canAddEffect} said yes: that promises an object of the pool and, for a rider, a place on its ring.
	 *
	 * <p>A RIDER is placed first: its seeded copies are spread evenly over its ring
	 * ({@link Lane#putEvenly} - a new creature's four fill an empty pile), and a ring with
	 * none left gives up the last place of whichever pet holds the most ({@link #freePlace}), so a full ring is
	 * made room on rather than refused. Its {@link BeamLayer#count} is then simply the places it got.
	 *
	 * <p>The new layer keeps only as many of its seeded copies as the pool still has objects for; nothing is cut
	 * from any OTHER layer for the pool. A layer the renderer never draws just joins as it is. Every layer that
	 * lost a place to {@link #freePlace} is written to {@link #lastMadeRoom()}, never the new one.
	 */
	private void append(BeamLayer l) {
		Map<BeamLayer, Integer> before = counts();
		int room = poolRoom();
		working.layers.add(l);
		if (!isRenderable(l)) {
			applySlots(); // never drawn, never charged, nothing to make room for
			return;
		}
		int seeded = Math.min(clampCount(l.count), room);
		if (isOrbitLayer(l)) {
			Lane lane = laneSettings(laneOfRider(l));
			if (lane.putEvenly(l.effect, seeded) == 0) {
				freePlace(lane, l.effect);
				lane.putEvenly(l.effect, seeded);
			}
			applySlots();
		} else {
			l.count = seeded;
		}
		reportTrims(before, l);
	}

	/**
	 * Empties one place of {@code lane} for a pet joining it: the rider standing there with the MOST places
	 * gives up its last one - the latest such rider when several tie. The joining pet itself is never the victim.
	 */
	private void freePlace(Lane lane, @Nullable String joining) {
		int bestPlaces = 2;
		String best = null;
		for (BeamLayer l : ridersOn(orbit.rings.indexOf(lane))) {
			int places = lane.slotsOf(l.effect).length;
			if (places >= bestPlaces && !Objects.equals(l.effect, joining)) {
				best = l.effect;
				bestPlaces = places;
			}
		}
		if (best != null) {
			int[] mine = lane.slotsOf(best);
			lane.clear(mine[mine.length - 1]);
		}
	}

	/** The slot maps of every ring, copies, in ring order. */
	private List<String[]> slotMaps() {
		List<String[]> out = new ArrayList<>();
		for (Lane l : orbit.rings) {
			out.add(l.slotMap());
		}
		return out;
	}

	/** Puts every ring's map back (for the rings that still exist). */
	private void putSlotMaps(List<String[]> maps) {
		for (int i = 0; i < maps.size() && i < orbit.rings.size(); i++) {
			orbit.rings.get(i).slots = maps.get(i).clone();
		}
	}

	/** Where {@code l} stands in the working layers BY IDENTITY (never by {@link BeamLayer#equals}), or -1. */
	private int indexOfSame(@Nullable BeamLayer l) {
		for (int i = 0; working != null && i < working.layers.size(); i++) {
			if (working.layers.get(i) == l) {
				return i;
			}
		}
		return -1;
	}

	/** Every layer's copies as they stand, by layer - what a trim is measured against ({@link #reportTrims}). */
	private Map<BeamLayer, Integer> counts() {
		Map<BeamLayer, Integer> out = new IdentityHashMap<>();
		if (working != null) {
			for (BeamLayer l : working.layers) {
				if (l != null) {
					out.put(l, clampCount(l.count));
				}
			}
		}
		return out;
	}

	/**
	 * One "&lt;effect&gt; now x&lt;count&gt;" line per layer that really lost copies since {@code before}, in
	 * layer order. {@code except} - the layer that has just joined, whose own seeded count is not a cut - is
	 * never reported, and neither is a layer that was not on the bench when {@code before} was taken.
	 */
	private void reportTrims(Map<BeamLayer, Integer> before, @Nullable BeamLayer except) {
		if (working == null) {
			return;
		}
		for (BeamLayer l : working.layers) {
			Integer was = l == except ? null : before.get(l);
			if (was != null && clampCount(l.count) < was) {
				madeRoom.add(effectLabel(l) + " now x" + clampCount(l.count));
			}
		}
	}

	// ---------------------------------------------------------------- layer operations

	/**
	 * Where that effect sits in the beam. One layer per effect is what the grid's toggles maintain, so this is
	 * both "is that cell lit" and "which layer would the cell take away"; an imported beam that names the same
	 * effect twice answers with the first of them.
	 *
	 * @return the layer's index, or -1 when nothing is loaded, the name is null, or no layer has it
	 */
	public int indexOfEffect(@Nullable String effectName) {
		if (working == null || effectName == null) {
			return -1;
		}
		for (int i = 0; i < working.layers.size(); i++) {
			if (effectName.equals(working.layers.get(i).effect)) {
				return i;
			}
		}
		return -1;
	}

	/**
	 * A cell of the effect grid was clicked - the ONE door into the build (I1): the effect joins the beam if it is
	 * not in it, and leaves if it is. There is nothing to commit and nothing to cancel; the middle tile is the
	 * beam, so it changes as the user clicks.
	 *
	 * <p>An effect turned ON is a KEPT layer from that moment and becomes the SELECTED chip
	 * ({@link #selectedChip()}), its thing lit with it. It starts from the model's seed ({@link #seedLayer}),
	 * NEVER from settings it had before - only the ten-second undo brings a removed layer back. A rider joins the
	 * CURRENT lane ({@link #lane()}); {@link #append} says how it is placed and fitted to the pool. What was cut
	 * is in {@link #lastMadeRoom()}; the click is {@link Toggle#REFUSED_FULL} only when {@link #canAddEffect}
	 * says no (I2).
	 *
	 * <p>An effect turned OFF goes through {@link #removeLayer}, so it fills the one-layer undo the tab offers for
	 * ten seconds exactly as the x on a chip does.
	 *
	 * @return what happened, or null when nothing could ({@link Step#EDITING}, no beam open, no effect)
	 */
	@Nullable public Toggle toggleEffect(@Nullable StockEffect effect) {
		madeRoom.clear();
		if (step() != Step.IDLE || working == null || effect == null) {
			return null;
		}
		int index = indexOfEffect(effect.name());
		if (index >= 0) {
			removeLayer(index);
			return Toggle.REMOVED;
		}
		// The tab greys the unlit cells when the beam is full; this is the hard gate behind them.
		if (!canAddEffect(effect)) {
			return Toggle.REFUSED_FULL;
		}
		append(seedLayer(effect));
		selectChip(working.layers.size() - 1);
		mutated();
		return Toggle.ADDED;
	}

	// ---------------------------------------------------------------- the selector and the chips (H2, I1, I3)

	/**
	 * The thing the Build tab is showing (H1): the beam, or one of the two orbits. {@link Thing#BEAM} on a fresh
	 * bench, and never changed by loading anything - it is the tab's own selector, which the Presets doors point
	 * where they want (H11).
	 */
	public Thing thing() {
		return thing;
	}

	/**
	 * Lights {@code thing}: the tab shows that section, a joining layer goes there, and the lane cursor follows
	 * it ({@link #setLane} - {@link Thing#ORBIT_1} points at the pile, {@link Thing#ORBIT_2} at the ring around
	 * it; {@link Thing#BEAM} leaves the lane cursor where it was, since a centre piece stands on no lane). A
	 * cursor and nothing more: it dirties nothing, drops nothing and never touches a layer. Null is ignored.
	 */
	public void setThing(@Nullable Thing thing) {
		if (thing == null || thing == this.thing || thing.ring() >= orbit.rings.size()) {
			return;
		}
		lightThing(thing);
	}

	/** Lights a thing and moves the lane cursor with it, dropping nothing: what a chip selection does too. */
	private void lightThing(Thing t) {
		thing = t;
		// setLane refuses NO_RING, so BEAM leaves the ring cursor exactly where it was.
		setLane(t.ring());
	}

	/**
	 * One chip of the "In this build:" row (H2): one layer of the working beam, as the tab shows it - the layer
	 * index it stands for, the catalogue entry it names, the copies it draws and which thing it belongs to.
	 * A plain value: it is read off the beam when {@link BuilderModel#chips()} is called and never follows it.
	 */
	public static final class Chip {
		/**
		 * What goes between the effect and the orbit it rides on - the middle dot H2 draws, which the tab's own
		 * headings ("Orbit 1 · on the pile") use too and which every RuneScape face has.
		 */
		public static final String SEPARATOR = " · ";

		/**
		 * The LAYER index this chip stands for - what {@link BuilderModel#selectChip} takes and what every layer
		 * verb (size, lift, copies, remove) takes, not the chip's place in the row.
		 */
		public final int index;
		/** The catalogue entry the layer names, or null when the catalogue does not know it (an imported beam). */
		@Nullable public final StockEffect effect;
		/** The copies the layer draws ({@link BeamLayer#count}), which is what "xN" on the chip says. */
		public final int count;
		/** The half the layer belongs to: the beam in the middle, or one of the two orbits. */
		public final Thing thing;
		/** What to call it: the catalogue's display name, the raw effect name, or "Layer" for a layer with none. */
		private final String name;

		/**
		 * @param name what to call the effect; blank falls back to {@code effect}'s display name and then to
		 * "Layer", so a chip always reads as something
		 */
		public Chip(int index, @Nullable StockEffect effect, @Nullable String name, int count, @Nullable Thing thing) {
			this.index = index;
			this.effect = effect;
			this.count = count;
			this.thing = thing == null ? Thing.BEAM : thing;
			String given = name == null ? "" : name.trim();
			String fallback = effect == null ? "" : effect.getDisplayName();
			this.name = !given.isEmpty() ? given : (fallback.isEmpty() ? PIECE_FALLBACK_NAME : fallback);
		}

		/**
		 * What the chip button reads: the effect's name, "xN" while it draws more than one copy, and the orbit it
		 * rides on - "Modern beam", "Olmlet x3 · Orbit 1", "Rocky x4 · Orbit 2". A centre piece carries no suffix:
		 * the beam is what the two orbits are named against.
		 */
		public String label() {
			StringBuilder b = new StringBuilder(name);
			if (count > 1) {
				b.append(" x").append(count);
			}
			if (thing != Thing.BEAM) {
				b.append(SEPARATOR).append(thing.label());
			}
			return b.toString();
		}

		@Override public String toString() {
			return label();
		}
	}

	/**
	 * The chips of the "In this build:" row (H2): every layer of the working beam, in layer order - nothing on the
	 * bench is provisional (I1), so every one of them is in the build. Empty with nothing loaded.
	 *
	 * @return an immutable snapshot; the {@link Chip#index} of each is its layer index
	 */
	public List<Chip> chips() {
		if (working == null) {
			return Collections.<Chip>emptyList();
		}
		List<Chip> out = new ArrayList<>();
		for (int i = 0; i < working.layers.size(); i++) {
			BeamLayer l = working.layers.get(i);
			if (l == null) {
				continue;
			}
			out.add(new Chip(i, StockEffect.byName(l.effect), effectLabel(l), clampCount(l.count), Thing.of(halfOf(l))));
		}
		return Collections.unmodifiableList(out);
	}

	/**
	 * The selected chip as a LAYER index ({@link Chip#index}), or -1 while none is selected - the layer IN HAND
	 * (I3, K2): the row of the build list that wears the gold frame, and what the dev bridge's size, lift and
	 * repeat verbs act on (the rows' own arrows edit their own layer). A cell turned on puts its new layer here
	 * ({@link #toggleEffect}).
	 */
	public int selectedChip() {
		return selectedIndex;
	}

	/**
	 * Selects the chip at LAYER index {@code index} ({@link Chip#index}) and lights the thing it belongs to, so
	 * the tab jumps to that section - its cell is on the screen, its row wears the gold frame (K2). The index this
	 * class keeps follows its layer through every removal, insertion and move ({@link #afterRemoval}).
	 *
	 * <p>-1 clears the selection, and so does anything that is not a chip - an index past the layers, say.
	 */
	public void selectChip(int index) {
		if (working == null || index < 0 || index >= working.layers.size()) {
			selectedIndex = -1;
			return;
		}
		selectedIndex = index;
		lightThing(Thing.of(halfOf(working.layers.get(index))));
	}

	/**
	 * Keeps the selection pointing at the same layer after the one at {@code index} left the list: it steps back
	 * over it, and a selection that WAS it is forgotten - a removed chip is not in hand. The edit step's own index
	 * is {@link #removeLayer}'s business, since removing what is being edited also ends the step.
	 */
	private void afterRemoval(int index) {
		if (selectedIndex == index) {
			selectedIndex = -1;
		} else if (selectedIndex > index) {
			selectedIndex--;
		}
	}

	/** The same bookkeeping for an insertion at {@code index}: a selection at or after it moves up one. */
	private void afterInsert(int index) {
		if (selectedIndex >= index) {
			selectedIndex++;
		}
	}

	/** And for a layer moving from {@code from} to {@code to}: the selection travels with the layers. */
	private void afterMove(int from, int to) {
		selectedIndex = movedIndex(selectedIndex, from, to);
	}

	/** Where the layer now at {@code i} ends up once the layer at {@code from} is taken out and put back at {@code to}. */
	private static int movedIndex(int i, int from, int to) {
		if (i < 0 || from == to) {
			return i;
		}
		if (i == from) {
			return to;
		}
		if (from < to) {
			return i > from && i <= to ? i - 1 : i;
		}
		return i >= to && i < from ? i + 1 : i;
	}

	/**
	 * Removes the layer and remembers it for one {@link #restoreRemoved()} - the tab runs the ten-second Undo
	 * timer, and the model only ever holds the LAST removed layer, which comes back exactly as it was, IN ITS
	 * PLACES ({@link #rememberRemoval} keeps the two lane maps with it). Nothing else remembers it: turning its
	 * cell on again seeds a fresh layer (I1). Removing the layer currently being edited ends the edit - its
	 * baseline goes with it, so the undo left is this one.
	 */
	public boolean removeLayer(int index) {
		if (!validIndex(index)) {
			return false;
		}
		madeRoom.clear();
		List<String[]> mapsWere = slotMaps();
		BeamLayer removed = working.layers.remove(index);
		afterRemoval(index);
		// The places it stood in empty themselves: a map may not name an effect no rider carries.
		applySlots();
		// mutated() forgets the previous undo before this one is remembered.
		mutated();
		rememberRemoval(removed, index, mapsWere);
		shiftEditing(index);
		return true;
	}

	/**
	 * Remembers one removal for {@link #restoreRemoved()}: the layer, the index it stood at and the two lane
	 * maps as they were, which is what puts a rider back IN ITS PLACES - and takes a place back off the pet that
	 * pushed it out ({@link #setSlot}). Call after {@link #mutated()}, which forgets the previous memory.
	 */
	private void rememberRemoval(BeamLayer removed, int index, List<String[]> maps) {
		removedLayer = removed;
		removedIndex = index;
		removedMaps = maps;
	}

	/**
	 * True while the last removed layer can still be put back: it left, and nothing has been changed since. It
	 * always fits - the undo restores the PLACEMENT it left too, both lane maps as they stood, so the bench goes
	 * back to exactly the state it was in, which drew - and any other change to the beam drops the memory
	 * ({@link #mutated()}), so there is never anything in the way.
	 */
	public boolean canRestoreRemoved() {
		return working != null && removedLayer != null;
	}

	/**
	 * Puts the last removed layer back where it was, with every ring map as it was - so a rider stands in
	 * its own places again, and a pet that had taken the last of them loses it (and leaves, if that was its only
	 * one). The memory holds one layer and is consumed here, so a second call is refused; any other mutation in
	 * between drops it too.
	 */
	public boolean restoreRemoved() {
		if (!canRestoreRemoved()) {
			return false;
		}
		BeamLayer l = removedLayer;
		int index = Math.max(0, Math.min(removedIndex, working.layers.size()));
		working.layers.add(index, l);
		afterInsert(index);
		if (removedMaps != null) {
			putSlotMaps(removedMaps);
		}
		if (index <= editingIndex) {
			editingIndex++;
		}
		applySlots();
		mutated();
		return true;
	}

	/** Drops the pending removal undo (the tab's ten-second timer expired, or the banner was dismissed). */
	public void forgetRemoved() {
		removedLayer = null;
		removedIndex = -1;
		removedMaps = null;
	}

	/**
	 * Moves the layer at {@code index} by {@code delta} places (-1 = up, +1 = down). The order inside a half is
	 * that half's content (centre pieces register in order; a lane deals its riders in order), so a move that
	 * passes a layer of the same half dirties that half; passing a layer of the other half changes neither.
	 *
	 * @return the layer's new index, or -1 when the move is impossible (bad index, already at the edge)
	 */
	public int moveLayer(int index, int delta) {
		if (!validIndex(index) || delta == 0) {
			return -1;
		}
		int target = index + delta;
		if (target < 0 || target >= working.layers.size()) {
			return -1;
		}
		BeamLayer l = working.layers.remove(index);
		working.layers.add(target, l);
		afterMove(index, target);
		applySlots();
		mutated();
		return target;
	}

	public boolean setEnabled(int index, boolean enabled) {
		if (!validIndex(index)) {
			return false;
		}
		BeamLayer l = working.layers.get(index);
		if (l.enabled != enabled) {
			if (enabled && !canEnable(index)) {
				return false;
			}
			l.enabled = enabled;
			applySlots();
			mutated();
		}
		return true;
	}

	/**
	 * True when the eye can show the layer at {@code index} again: it is shown already, or the plan draws it at
	 * its current count with every layer that draws now still drawing ({@link #fits} - nothing is trimmed for
	 * it; an overlay may go). Hiding is always allowed; {@link #setEnabled} refuses a show this returns false
	 * for, so a shown layer is always a drawn one.
	 */
	public boolean canEnable(int index) {
		if (!validIndex(index)) {
			return false;
		}
		BeamLayer l = working.layers.get(index);
		if (l.enabled) {
			return true;
		}
		BeamLayer shown = l.copy();
		shown.enabled = true;
		return fits(withReplaced(index, shown), index);
	}

	/** Names the beam half (the working definition's name); a change dirties the beam. */
	public boolean setName(@Nullable String name) {
		if (working == null) {
			return false;
		}
		String n = name == null ? "" : name.trim();
		if (!n.equals(working.name)) {
			working.name = n;
			mutated();
		}
		return true;
	}

	/** Applies an edit to one layer, re-clamps its numeric fields and dirties the half the layer belongs to. */
	public boolean editLayer(int index, Consumer<BeamLayer> edit) {
		if (!validIndex(index)) {
			return false;
		}
		BeamLayer l = working.layers.get(index);
		edit.accept(l);
		l.normalize();
		mutated();
		return true;
	}

	@Nullable public BeamLayer layer(int index) {
		return validIndex(index) ? working.layers.get(index) : null;
	}

	/**
	 * The layer's size and lift as a per-effect default ({@link EffectDefaults.Entry#of}) - what "Use this size
	 * as my default for Olmlet" stores for the layer's effect. Null for an index that is not a layer.
	 */
	@Nullable public EffectDefaults.Entry defaultEntryFrom(int index) {
		return validIndex(index) ? EffectDefaults.Entry.of(working.layers.get(index)) : null;
	}

	/**
	 * Which ring (0-based) the layer at {@code index} stands on - the ring whose radius it circles at, ring 0 for a
	 * rider an older file parked on the centre - or {@link #NO_RING} for a centre piece - a layer the partition
	 * ({@link StockEffect#isRiderLayer}) does not call a rider - or a bad index. What a selected cell shows as its
	 * ring.
	 */
	public int laneOf(int index) {
		if (!validIndex(index)) {
			return NO_RING;
		}
		BeamLayer l = working.layers.get(index);
		return isOrbitLayer(l) ? laneOfRider(l) : NO_RING;
	}

	// ---------------------------------------------------------------- the knobs (size, height, copies)

	/**
	 * "Bigger" / "Smaller": moves the layer's {@link BeamLayer#scalePct} one entry along {@link #SIZE_STEPS} -
	 * up ({@code direction > 0}) to the first step above its value, down to the first step below it - so a size
	 * between two steps lands on the table with one press. At either end of the table nothing changes.
	 *
	 * @return true when the size changed
	 */
	public boolean stepSize(int layerIndex, int direction) {
		if (!validIndex(layerIndex) || direction == 0) {
			return false;
		}
		BeamLayer l = working.layers.get(layerIndex);
		int next = nextSizeStep(l.scalePct, direction);
		if (next == l.scalePct) {
			return false;
		}
		l.scalePct = next;
		l.normalize();
		mutated();
		return true;
	}

	/**
	 * The entry of {@link #SIZE_STEPS} one press from {@code scalePct}: the first above it going up, the first
	 * below it going down, or {@code scalePct} itself when the table has nothing further that way.
	 */
	static int nextSizeStep(int scalePct, int direction) {
		if (direction > 0) {
			for (int step : SIZE_STEPS) {
				if (step > scalePct) {
					return step;
				}
			}
		} else if (direction < 0) {
			for (int i = SIZE_STEPS.length - 1; i >= 0; i--) {
				if (SIZE_STEPS[i] < scalePct) {
					return SIZE_STEPS[i];
				}
			}
		}
		return scalePct;
	}

	/**
	 * "Up" / "Down": moves the layer's {@link BeamLayer#heightOffset} by {@code direction} {@link #LIFT_STEP}s,
	 * inside the bounds {@link BeamLayer#normalize} allows. At a bound nothing changes.
	 *
	 * @return true when the height changed
	 */
	public boolean stepLift(int layerIndex, int direction) {
		if (!validIndex(layerIndex) || direction == 0) {
			return false;
		}
		BeamLayer l = working.layers.get(layerIndex);
		int before = l.heightOffset;
		l.heightOffset = before + direction * LIFT_STEP;
		l.normalize();
		if (l.heightOffset == before) {
			return false;
		}
		mutated();
		return true;
	}

	/**
	 * True when the layer may draw {@code n} copies: 1..{@link BeamLayer#MAX_COUNT}, and the plan draws it with
	 * that many while every layer that draws now still draws ({@link #fits}) - nothing else is trimmed for it,
	 * though an overlay may go (its own, or another layer's: the plan's overlay drop). Judged as if the layer
	 * were shown, so a hidden layer cannot be given copies it could not come back with. A layer the renderer
	 * never draws may hold any count.
	 *
	 * <p>A RIDER's copies are its PLACES (J1), so this also asks its lane for them: it keeps the ones it holds
	 * and takes the first free places for the rest, and there must be that many - no place is taken off another
	 * pet for a count, which is what the dots are for ({@link #setSlot}).
	 */
	public boolean canSetCount(int layerIndex, int n) {
		if (!validIndex(layerIndex) || n < 1 || n > BeamLayer.MAX_COUNT) {
			return false;
		}
		BeamLayer l = working.layers.get(layerIndex);
		BeamLayer counted = l.copy();
		counted.enabled = true;
		if (isOrbitLayer(l)) {
			Lane lane = laneSettings(laneOfRider(l));
			int[] places = placesFor(lane, l.effect, n);
			if (places == null) {
				return false;
			}
			placeAt(counted, lane, places);
			counted.normalize();
		} else {
			counted.count = n;
		}
		return fits(withReplaced(layerIndex, counted), layerIndex);
	}

	/**
	 * Sets how many copies the layer draws - the count-shaped way of saying what the dots say (J5): a RIDER keeps
	 * the places it holds and takes the first free ones for the rest, or gives up its last ones, and its
	 * {@link BeamLayer#count} then follows the map like every other rider's. A centre piece simply takes the
	 * number.
	 *
	 * @return true when the count changed; false when it was already {@code n}, or {@link #canSetCount} says no
	 */
	public boolean setCount(int layerIndex, int n) {
		if (!canSetCount(layerIndex, n)) {
			return false;
		}
		BeamLayer l = working.layers.get(layerIndex);
		if (clampCount(l.count) == n) {
			return false;
		}
		if (isOrbitLayer(l)) {
			Lane lane = laneSettings(laneOfRider(l));
			int[] places = placesFor(lane, l.effect, n);
			for (int k : lane.slotsOf(l.effect)) {
				lane.clear(k);
			}
			for (int k : places) {
				lane.put(k, l.effect);
			}
		} else {
			l.count = n;
		}
		applySlots();
		mutated();
		return true;
	}

	/**
	 * The places {@code effect} would hold on {@code lane} at {@code n} copies, in slot order: the ones it holds
	 * now (its first {@code n} of them when it is losing copies) and then the free places in slot order for the
	 * rest. Null when the lane has not that many places to give - no place is ever taken off another pet here.
	 */
	@Nullable private static int[] placesFor(Lane lane, @Nullable String effect, int n) {
		int[] mine = lane.slotsOf(effect);
		int[] out = new int[n];
		int found = 0;
		for (int i = 0; i < mine.length && found < n; i++) {
			out[found++] = mine[i];
		}
		for (int k = 0; k < lane.slotCount() && found < n; k++) {
			if (lane.isFree(k)) {
				out[found++] = k;
			}
		}
		if (found < n) {
			return null;
		}
		Arrays.sort(out);
		return out;
	}

	// ---------------------------------------------------------------- the orbit (legacy per-layer knobs)

	/**
	 * THE SLOT MAPS ARE READ ONTO THE RIDERS (J1) - the whole of "the map is where they stand". Each ring is
	 * handed the riders standing on it and {@link Lane#normalize()} does the rest: a rider's
	 * {@link BeamLayer#count} becomes the places that name it, its {@link BeamLayer#copyPhases} their angles in
	 * slot order and its {@link BeamLayer#orbitPhase} the first of them, and the ring's radius and signed pace are
	 * written on top. That is exactly what {@link BeamLayer#copyPhase} hands the renderer copy by copy
	 * ({@code ActiveBeam}) and what the budget places the copies by ({@code ObjectBudget}), so what the dots show
	 * is what appears.
	 *
	 * <p>A ring with no map yet - a flat preset saved before the slot rings - gets one DERIVED from its riders
	 * (the old even spread snapped onto the places) and keeps it, so a legacy orbit is placed once and is a slot
	 * orbit from then on. A rider no place names has nowhere to stand and LEAVES the bench, which is how a pet
	 * pushed out of its last place by a dot goes; the caller reads {@link #droppedLayer} straight afterwards and
	 * decides whether to offer that as the Undo. A HIDDEN rider keeps its places (it simply draws nothing), so
	 * showing it again puts it back where it was and the gap it left is its own.
	 *
	 * <p>Runs after every change to the set of riders, their places, their order or a ring's pace (a join, a
	 * removal, a restore, a dot, a fill, a move, an eye, a ring change). Centre pieces are left exactly as
	 * they are.
	 */
	private void applySlots() {
		droppedLayer = null;
		droppedIndex = -1;
		if (working == null) {
			return;
		}
		for (int ring = 0; ring < orbit.rings.size(); ring++) {
			Lane settings = laneSettings(ring);
			List<BeamLayer> mine = ridersOn(ring);
			settings.riders = new ArrayList<>(mine);
			settings.normalize();
			List<BeamLayer> kept = settings.riders;
			// The settings object holds the ring's decisions and its map, never its riders: those live in the
			// working definition, and orbitSnapshot() is what puts the two back together.
			settings.riders = new ArrayList<>();
			for (BeamLayer l : mine) {
				if (!holds(kept, l)) {
					dropRider(l);
				}
			}
		}
	}

	/** True when {@code list} holds that very layer (by identity, never by {@link BeamLayer#equals}). */
	private static boolean holds(List<BeamLayer> list, BeamLayer l) {
		for (BeamLayer o : list) {
			if (o == l) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Takes a rider no place names off the bench, keeping the chip selection and the edit step in step with the
	 * shorter list, and remembers it in {@link #droppedLayer} for the caller.
	 */
	private void dropRider(BeamLayer l) {
		int index = indexOfSame(l);
		if (index < 0) {
			return;
		}
		working.layers.remove(index);
		afterRemoval(index);
		shiftEditing(index);
		droppedLayer = l;
		droppedIndex = index;
	}

	// ---------------------------------------------------------------- the rings

	/** How many rings the orbit has now: {@link #MIN_RINGS}..{@link #maxRings()}. */
	public int ringCount() {
		return orbit.rings.size();
	}

	/** Most rings an orbit holds ({@link OrbitDefinition#MAX_RINGS}). */
	public static int maxRings() {
		return OrbitDefinition.MAX_RINGS;
	}

	/** Fewest rings the bench keeps: the two a fresh orbit starts with. */
	public static final int MIN_RINGS = 2;

	/** True when "Add ring" would do something: a bench is open and the orbit has fewer than {@link #maxRings()}. */
	public boolean canAddRing() {
		return working != null && ringCount() < maxRings();
	}

	/**
	 * "Add ring": a new empty ring at the end of the orbit - the first of the sizes on the list that no ring uses,
	 * {@link Lane#DEFAULT_PLACES} places, clockwise at Slow - and the tab lights it ({@link #setThing}).
	 * Dirties the orbit.
	 *
	 * @return true when a ring was added; false at {@link #maxRings()} or with nothing loaded
	 */
	public boolean addRing() {
		if (!canAddRing()) {
			return false;
		}
		madeRoom.clear();
		Lane ring = Lane.defaultFor(orbit.rings.size(), orbit.rings);
		ring.normalize();
		orbit.rings.add(ring);
		mutated();
		lightThing(Thing.of(orbit.rings.size() - 1));
		return true;
	}

	/** True when {@link #removeRing} would do something: the ring exists and more than {@link #MIN_RINGS} are left. */
	public boolean canRemoveRing(int ring) {
		return working != null && ring >= 0 && ring < ringCount() && ringCount() > MIN_RINGS;
	}

	/**
	 * "Remove ring": takes ring {@code ring} out of the orbit together with every rider standing on it. The rings
	 * after it move up one number (their riders are told apart by radius, so none of them moves on screen) and the
	 * lit thing steps back to the nearest ring. Dirties the orbit.
	 *
	 * @return true when the ring was removed
	 */
	public boolean removeRing(int ring) {
		if (!canRemoveRing(ring)) {
			return false;
		}
		madeRoom.clear();
		for (BeamLayer l : ridersOn(ring)) {
			dropRider(l);
		}
		orbit.rings.remove(ring);
		mutated();
		ringCursor = Math.max(0, Math.min(ringCursor > ring ? ringCursor - 1 : ringCursor, orbit.rings.size() - 1));
		if (thing != Thing.BEAM) {
			thing = Thing.of(ringCursor);
		}
		return true;
	}

	/** Ring {@code ring}'s radius, local units (128 = one tile); the first ring's for a ring that does not exist. */
	public int radius(int ring) {
		return laneSettings(ring).radius;
	}

	/**
	 * Resizes ring {@code ring}: clamped to {@link BeamLayer#MIN_ORBIT_RADIUS}..{@link BeamLayer#MAX_ORBIT_RADIUS}
	 * and written onto every rider of the ring. Two rings never share a radius (a rider's ring is told by its
	 * radius), so a size another ring already uses is refused. Dirties the orbit.
	 *
	 * @return true when the radius changed
	 */
	public boolean setRadius(int ring, int radius) {
		if (working == null || !isLane(ring)) {
			return false;
		}
		int target = Math.max(BeamLayer.MIN_ORBIT_RADIUS, Math.min(BeamLayer.MAX_ORBIT_RADIUS, radius));
		Lane settings = laneSettings(ring);
		if (settings.radius == target) {
			return false;
		}
		for (int i = 0; i < orbit.rings.size(); i++) {
			if (i != ring && orbit.rings.get(i).radius == target) {
				return false;
			}
		}
		for (BeamLayer l : ridersOn(ring)) {
			l.orbitRadius = target;
		}
		settings.radius = target;
		writeLane(ring);
		mutated();
		return true;
	}

	/**
	 * The size that is one press from ring {@code ring}'s radius along {@link OrbitDefinition#SIZES}: the next one
	 * out ({@code direction > 0}) or in ({@code direction < 0}) that no other ring uses, or the ring's own radius
	 * when the list has nothing further that way.
	 */
	public int nextSize(int ring, int direction) {
		int now = radius(ring);
		int best = now;
		for (int size : OrbitDefinition.SIZES) {
			boolean taken = false;
			for (int i = 0; i < orbit.rings.size(); i++) {
				taken |= i != ring && orbit.rings.get(i).radius == size;
			}
			if (taken) {
				continue;
			}
			if (direction > 0 && size > now) {
				return size;
			}
			if (direction < 0 && size < now) {
				best = size;
			}
		}
		return best;
	}

	/** "Bigger" / "Smaller" on a ring: {@link #setRadius} to {@link #nextSize}. */
	public boolean stepRadius(int ring, int direction) {
		return working != null && isLane(ring) && direction != 0 && setRadius(ring, nextSize(ring, direction));
	}

	/** What a ring size is called on the Build tab: "On pile 40", "Close 96", "Around 128", ... "Widest 512"; "Radius 150" for any other. */
	public static String sizeName(int radius) {
		String[] names = {"On pile", "Close", "Around", "Wide", "Far", "Very far", "Widest"};
		for (int i = 0; i < OrbitDefinition.SIZES.length; i++) {
			if (OrbitDefinition.SIZES[i] == radius) {
				return names[i] + " " + radius;
			}
		}
		return "Radius " + radius;
	}

	/** How many places ring {@code ring} has, {@link Lane#MIN_PLACES}..{@link Lane#MAX_PLACES}. */
	public int places(int ring) {
		return laneSettings(ring).places;
	}

	/**
	 * Gives ring {@code ring} {@code n} places, clamped to {@link Lane#MIN_PLACES}..{@link Lane#MAX_PLACES}: every
	 * copy keeps the place nearest its angle, and a ring made smaller than its copies loses the ones that no place
	 * is left for (a pet that loses its last one leaves the bench). Dirties the orbit.
	 *
	 * @return true when the number of places changed
	 */
	public boolean setPlaces(int ring, int n) {
		if (working == null || !isLane(ring)) {
			return false;
		}
		madeRoom.clear();
		Lane settings = laneSettings(ring);
		Map<BeamLayer, Integer> before = counts();
		if (!settings.resize(n)) {
			return false;
		}
		applySlots();
		mutated();
		reportTrims(before, null);
		return true;
	}

	// ---------------------------------------------------------------- the ring cursor and its settings

	/**
	 * The CURRENT ring (0-based): where a joining rider is added ({@link #toggleEffect}). Always a ring that exists:
	 * ring 0 for a bench with no riders, the first rider's ring after a load. The tab points it at the ring of
	 * the selected rider cell (or its "Add to" toggle), the dev bridge with {@code lane=}.
	 */
	public int lane() {
		return Math.max(0, Math.min(ringCursor, orbit.rings.size() - 1));
	}

	/**
	 * Points the current ring at {@code ring} without moving anybody: the next rider joins there. A cursor, not
	 * content - it dirties nothing and drops no undo.
	 *
	 * @return true when it changed; false for {@link #NO_RING} (a centre piece is not on a ring), a ring that does
	 * not exist, or with nothing loaded
	 */
	public boolean setLane(int ring) {
		if (working == null || !isLane(ring) || ringCursor == ring) {
			return false;
		}
		ringCursor = ring;
		return true;
	}

	/** Which way ring {@code ring} turns; a ring that does not exist reads as the first. */
	public Direction direction(int ring) {
		return laneSettings(ring).direction;
	}

	/** The pace of ring {@code ring} as a MAGNITUDE on {@link OrbitDefinition#SPEEDS}, whether or not it is idle. */
	public int speed(int ring) {
		return laneSettings(ring).speed;
	}

	/** How ring {@code ring} deals its riders round the circle. */
	public Pattern pattern(int ring) {
		return laneSettings(ring).pattern;
	}

	/** The seed {@link Pattern#SHUFFLED} deals ring {@code ring} from; {@link #reshuffle} rerolls it. */
	public int seed(int ring) {
		return laneSettings(ring).seed;
	}

	/**
	 * Turns ring {@code ring} one way or the other, or parks it ({@link Direction#IDLE}: the riders stand on their
	 * spokes - a parked orbit is a placement). Writes the signed pace ({@link Lane#signedSpeed()}) onto every
	 * rider of that ring. Dirties the orbit.
	 *
	 * @return true when the direction or any rider changed; false for a non-ring, nothing loaded, or the
	 * direction it already turns
	 */
	public boolean setDirection(int ring, @Nullable Direction direction) {
		if (working == null || !isLane(ring) || direction == null) {
			return false;
		}
		Lane settings = laneSettings(ring);
		if (settings.direction == direction) {
			return false;
		}
		madeRoom.clear();
		settings.direction = direction;
		writeLane(ring);
		applySlots();
		mutated();
		return true;
	}

	/**
	 * Sets the pace of ring {@code ring}: one of the three magnitudes of {@link OrbitDefinition#SPEEDS} - anything
	 * else is a value no button offers and is refused rather than clamped (0 is not a pace: park the ring with
	 * {@link #setDirection}). The direction is untouched, so an idle ring keeps its riders parked and remembers
	 * the pace for when it turns again. Writes the signed pace onto every rider of the ring. Dirties the orbit.
	 *
	 * @return true when the pace changed
	 */
	public boolean setSpeed(int ring, int speed) {
		if (working == null || !isLane(ring) || !isLaneSpeed(speed)) {
			return false;
		}
		Lane settings = laneSettings(ring);
		if (settings.speed == speed) {
			return false;
		}
		settings.speed = speed;
		writeLane(ring);
		mutated();
		return true;
	}

	/**
	 * THE QUICK FILL (J4), which is what the old "Pattern" row became: re-paints ring {@code ring}'s map with the
	 * pets it already carries and the copies they already have, in rider order, spread evenly round the circle by
	 * {@code pattern} - {@link Pattern#GROUPED} keeps a pet's copies together (A A A B B B),
	 * {@link Pattern#ALTERNATING} takes turns (A B A B), {@link Pattern#SHUFFLED} permutes the grouped order by
	 * the ring's stored seed, so a saved orbit deals the same hand every time. It ADDS NO COPY AND TAKES NONE
	 * AWAY: it only moves them, so nothing can be refused. The pattern becomes the ring's, so {@link #pattern}
	 * always says which fill was last applied; a NULL pattern keeps the one it has, which is what "Shuffle again"
	 * fills with ({@link #reshuffle}). Dirties the orbit when anything moved.
	 *
	 * <p>Does nothing at all for a non-ring or with nothing loaded.
	 *
	 * @return true when the pattern or any rider's places changed
	 */
	public boolean fill(int ring, @Nullable Pattern pattern) {
		if (working == null || !isLane(ring)) {
			return false;
		}
		madeRoom.clear();
		Lane settings = laneSettings(ring);
		Pattern was = settings.pattern;
		String[] map = settings.slotMap();
		settings.riders = ridersOn(ring);
		settings.fill(pattern);
		settings.riders = new ArrayList<>();
		applySlots();
		boolean changed = (pattern != null && was != pattern) || !Arrays.equals(map, settings.slotMap());
		if (changed) {
			mutated();
		}
		return changed;
	}

	/**
	 * "Shuffle": rerolls the seed of ring {@code ring} and fills its map again with the pattern it has
	 * ({@link #fill}). The seed is stored with the orbit, so a saved orbit deals the same hand every time; it
	 * only shows while the ring is {@link Pattern#SHUFFLED}, but it is kept whatever the pattern. Dirties the
	 * orbit.
	 *
	 * @return true when the seed changed (a reroll landing on the same seed is not a change)
	 */
	public boolean reshuffle(int ring) {
		if (working == null || !isLane(ring)) {
			return false;
		}
		Lane settings = laneSettings(ring);
		int next = shuffles.nextInt();
		if (next == settings.seed) {
			return false;
		}
		settings.seed = next;
		fill(ring, null);
		return true;
	}

	// ---------------------------------------------------------------- the places (J1, J3)

	/**
	 * THE SLOT MAP of ring {@code ring} as it stands: the catalogue name standing in each of its fixed places or
	 * null for an empty one, {@link #places(int)} entries, place {@code k} at {@link Lane#slotAngle(int)}. A COPY
	 * the caller may keep - the dots of the Orbit grids are drawn from it (J2), and it is what the state of the dev
	 * bridge carries.
	 *
	 * <p>A non-ring reads as the first ring, as every other getter here does.
	 */
	public String[] slots(int ring) {
		return laneSettings(ring).slotMap();
	}

	/**
	 * A click on a DOT of ring {@code ring} (J3): {@code pet} is put in place {@code k}.
	 *
	 * <ul>
	 * <li>A pet that is not on the bench is TURNED ON first - a kept layer from that moment, seeded exactly as
	 * THIS ring's cell would seed it ({@link #seedLayerOn}, so a dot on a wide ring seeds the outer size) but
	 * standing in this ONE place, the one that was clicked.</li>
	 * <li>A pet that already rides THIS ring gains that place: one more copy, at that angle.</li>
	 * <li>A pet that rides ANOTHER ring MOVES here, into that one place, AT THE SIZE IT HAS: a pet stands on one
	 * ring at a time, as its cell has always said ({@link #indexOfEffect}), and a move is not a seed.</li>
	 * <li>Whatever held the place loses that copy, and with its last one it leaves the bench with the usual
	 * ten-second Undo ({@link #restoreRemoved()}, which puts the place back too).</li>
	 * </ul>
	 *
	 * <p>The pet ends as the SELECTED chip - the layer in hand, whose settings the panel edits - exactly as a cell
	 * click leaves it (I3).
	 *
	 * <p>Taking over a place another pet holds costs the pool nothing and is never refused. Taking an EMPTY place
	 * is one more copy, so it is refused when the pool would not draw it with every layer that draws now still
	 * drawing as many copies ({@link #fits}) - the same rule as {@link #canSetCount} and {@link #canEnable},
	 * because a dot is a fine knob and not the cell's own make-room. Refused too for a pet the Orbit grids do not
	 * offer ({@link #isRiderEffect}), a place that is not the ring's, a ring that does not exist, a pet already
	 * standing in that very place (a yellow dot is CLEARED, {@link #clearSlot}, not set), and while an edit step
	 * is running.
	 *
	 * @return true when the map changed
	 */
	public boolean setSlot(int ring, int k, @Nullable StockEffect pet) {
		madeRoom.clear();
		if (step() != Step.IDLE || working == null || !isLane(ring) || !isRiderEffect(pet)) {
			return false;
		}
		Lane settings = laneSettings(ring);
		if (k < 0 || k >= settings.slotCount()) {
			return false;
		}
		String name = pet.name();
		if (name.equals(settings.holder(k))) {
			return false;
		}
		int existing = indexOfEffect(name);
		if (settings.isFree(k)) {
			// An empty place is one more copy - and, for a pet that does not ride this ring yet, one more layer
			// stored on it. Taking a place another pet holds asks the ring for neither.
			boolean joiningLane = existing < 0 || laneOf(existing) != ring;
			if ((joiningLane && !hasStorageRoomIn(ring)) || !drawsWithTheNewPlace(ring, pet, k, existing)) {
				return false;
			}
		}
		Map<BeamLayer, Integer> before = counts();
		List<String[]> mapsWere = slotMaps();
		BeamLayer joined;
		if (existing < 0) {
			joined = seedLayerOn(pet, ring);
			working.layers.add(joined);
		} else {
			joined = working.layers.get(existing);
			// A pet stands on one ring at a time: pointing it at this ring is what moves it, and the places it
			// held on the other ring empty themselves (a map may not name an effect no rider of it carries).
			joined.orbitRadius = settings.radius;
		}
		settings.put(k, name);
		applySlots();
		BeamLayer pushedOut = droppedLayer;
		int pushedOutAt = droppedIndex;
		mutated();
		if (pushedOut != null) {
			rememberRemoval(pushedOut, pushedOutAt, mapsWere);
		}
		selectChip(indexOfSame(joined));
		reportTrims(before, joined);
		return true;
	}

	/**
	 * A click on a YELLOW dot (J3): place {@code k} of ring {@code ring} is emptied, so the pet standing there
	 * loses that copy - and with its last one the layer itself leaves the bench, with the ten-second Undo, which
	 * puts the place back with it. Refused for a place that is already empty, one that is not the ring's, a ring
	 * that does not exist, and while an edit step is running.
	 *
	 * @return true when the map changed
	 */
	public boolean clearSlot(int ring, int k) {
		madeRoom.clear();
		if (step() != Step.IDLE || working == null || !isLane(ring)) {
			return false;
		}
		Lane settings = laneSettings(ring);
		if (k < 0 || k >= settings.slotCount() || settings.isFree(k)) {
			return false;
		}
		List<String[]> mapsWere = slotMaps();
		settings.clear(k);
		applySlots();
		BeamLayer emptied = droppedLayer;
		int emptiedAt = droppedIndex;
		mutated();
		if (emptied != null) {
			rememberRemoval(emptied, emptiedAt, mapsWere);
		}
		return true;
	}

	/**
	 * True when the pool would draw the copy a dot puts in an EMPTY place, with every layer that draws now still
	 * drawing as many copies ({@link #fits}) - the rule a count and an eye are judged by. The candidate is the
	 * pet's layer as it would be: a fresh one standing in that place alone, or the one it has with that place
	 * added to the ones it holds on this ring (none, when it is moving here from another one).
	 */
	private boolean drawsWithTheNewPlace(int ring, StockEffect pet, int k, int existing) {
		Lane settings = laneSettings(ring);
		List<BeamLayer> candidate = new ArrayList<>(working.layers);
		BeamLayer shown;
		int index;
		if (existing < 0) {
			shown = seedLayerOn(pet, ring);
			candidate.add(shown);
			index = candidate.size() - 1;
			placeAt(shown, settings, new int[]{k});
		} else {
			shown = working.layers.get(existing).copy();
			shown.orbitRadius = settings.radius;
			candidate.set(existing, shown);
			index = existing;
			int[] mine = laneOf(existing) == ring ? settings.slotsOf(shown.effect) : new int[0];
			int[] places = new int[mine.length + 1];
			System.arraycopy(mine, 0, places, 0, mine.length);
			places[mine.length] = k;
			Arrays.sort(places);
			placeAt(shown, settings, places);
		}
		shown.enabled = true;
		shown.normalize();
		return fits(candidate, index);
	}

	/** Stands {@code l} in {@code places} of {@code lane}, as {@link Lane#normalize()} would: count, phase, hand. */
	private static void placeAt(BeamLayer l, Lane lane, int[] places) {
		int[] phases = new int[places.length];
		for (int i = 0; i < places.length; i++) {
			phases[i] = lane.slotAngle(places[i]);
		}
		l.count = phases.length;
		l.orbitPhase = phases[0];
		l.copyPhases = phases;
	}

	/** True for one of the three magnitudes {@link #setSpeed} accepts ({@link OrbitDefinition#SPEEDS}). */
	public static boolean isLaneSpeed(int speed) {
		for (int s : OrbitDefinition.SPEEDS) {
			if (s == speed) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The settings of ring {@code ring} on the bench; a ring that does not exist (and {@link #NO_RING}) reads as
	 * the first one, so a getter never has to ask.
	 */
	private Lane laneSettings(int ring) {
		return orbit.rings.get(ring < 0 || ring >= orbit.rings.size() ? 0 : ring);
	}

	/** True for a ring that exists on the bench. */
	private boolean isLane(int ring) {
		return ring >= 0 && ring < orbit.rings.size();
	}

	/** Writes ring {@code ring}'s radius and signed pace onto every rider standing on it, as {@link Lane#normalize} would. */
	private void writeLane(int ring) {
		Lane settings = laneSettings(ring);
		for (BeamLayer l : ridersOn(ring)) {
			l.orbitRadius = settings.radius;
			l.orbitSpeed = settings.signedSpeed();
			l.normalize();
		}
	}

	/** {@link #writeLane} for every ring. */
	private void writeLanes() {
		for (int ring = 0; ring < orbit.rings.size(); ring++) {
			writeLane(ring);
		}
	}

	/** Rider copies the plan actually draws, on every ring together. */
	public int riderCount() {
		return plan().riders();
	}

	/** How many riders the current ring can carry in total - {@link #riderCapacity(int)} of {@link #lane()}. */
	public int riderCapacity() {
		return riderCapacity(lane());
	}

	/** How many rider copies ring {@code ring} holds at most: its places. 0 for a ring that does not exist or with nothing loaded. */
	public int riderCapacity(int ring) {
		return working == null || !isLane(ring) ? 0 : laneSettings(ring).places;
	}

	/**
	 * A fresh layer of {@code e} as it joins THIS beam on the CURRENT ring ({@link #lane()}) - what a cell of
	 * the grid seeds ({@link #toggleEffect}), and what {@link #newDefinition} seeds its centre
	 * piece with. {@link #seedLayerOn} on the cursor's ring.
	 */
	private BeamLayer seedLayer(StockEffect e) {
		return seedLayerOn(e, lane());
	}

	/**
	 * A fresh layer of {@code e} standing on a NAMED ring - what a dot on that ring seeds
	 * ({@link #setSlot}), since the dot says which ring it is on and the cursor may be pointing anywhere. THE ONE
	 * PLACE a layer is seeded for a known ring, so the ring's own seed size is applied here.
	 *
	 * <p>What the seed hands out ({@link StockEffect#defaultLayer()}, or the registry's seed with the player's
	 * per-effect default laid over it) is copied, never kept. A rider by the partition
	 * ({@link StockEffect#isRiderEffect()}, verified or not, so that the ring a layer is STORED on is the ring it
	 * was given) is then pointed at that ring's radius and signed pace.
	 *
	 * <p><b>A ring away from the pile seeds bigger (K7).</b> A rider joining a ring wider than the pile starts at
	 * {@link StockEffect#OUTER_RIDER_SEED_SCALE} (35) instead of {@link StockEffect#RIDER_SEED_SCALE} (25): out
	 * there it stands a tile or more off, so the pile's size reads as a dot. Only when NOTHING ELSE has chosen a
	 * size for it, though - a stored per-effect size ({@link EffectDefaults}) is the player's own answer and wins
	 * on every ring, and whether one is stored is what the model was told ({@link #hasStoredSize}, L2), not
	 * something read off the seeded layer. Nothing else re-seeds: loading a saved orbit and moving a rider
	 * between rings (a dot on another ring) leave every size alone.
	 */
	private BeamLayer seedLayerOn(StockEffect e, int ring) {
		BeamLayer seeded = seeder.apply(e);
		BeamLayer l = seeded == null ? e.defaultLayer() : seeded.copy();
		l.effect = e.name();
		if (e.isRiderEffect()) {
			Lane lane = laneSettings(ring);
			l.orbitRadius = lane.radius;
			l.orbitSpeed = lane.signedSpeed();
			if (lane.radius > OUTER_SEED_FROM_RADIUS && !hasStoredSize.test(e)) {
				l.scalePct = StockEffect.OUTER_RIDER_SEED_SCALE;
			}
		}
		l.normalize();
		return l;
	}

	/** Rings wider than this seed the bigger rider size: anything past the pile ring (40) and its near neighbours. */
	private static final int OUTER_SEED_FROM_RADIUS = 84;

	/** True when the layer is in the ORBIT half: the catalogue's partition, {@link StockEffect#isRiderLayer}. */
	private static boolean isOrbitLayer(@Nullable BeamLayer l) {
		return StockEffect.isRiderLayer(l);
	}

	/** The ring a rider layer stands on: the ring whose radius it circles at, ring 0 for a radius no ring has. */
	private int laneOfRider(BeamLayer l) {
		return ringOf(orbit, l);
	}

	/** {@link #laneOfRider} for any orbit. */
	private static int ringOf(OrbitDefinition o, BeamLayer l) {
		for (int i = 0; i < o.rings.size(); i++) {
			if (o.rings.get(i).radius == l.orbitRadius) {
				return i;
			}
		}
		return 0;
	}

	/** The storage half of a layer: its ring for a rider, {@link #NO_RING} for a centre piece. */
	private int halfOf(BeamLayer l) {
		return isOrbitLayer(l) ? laneOfRider(l) : NO_RING;
	}

	/**
	 * What a radius stored by a preset from before the rings reads as: below the smallest ring the centre (0), a
	 * size the builder offers as itself, anything else the nearer of the two old rings (40, up to 84; else 128).
	 */
	private static int legacyRadius(int radius) {
		if (radius < BeamLayer.MIN_ORBIT_RADIUS) {
			return 0;
		}
		for (int size : OrbitDefinition.SIZES) {
			if (size == radius) {
				return radius;
			}
		}
		return radius <= OUTER_SEED_FROM_RADIUS ? OrbitDefinition.PILE_RADIUS : OrbitDefinition.AROUND_RADIUS;
	}

	/**
	 * Reads the rings of a LEGACY flat definition off its riders (contract G5): a ring is added for every other
	 * radius the riders stand at (up to the most an orbit holds), and each ring takes its direction from the sign
	 * of its first rider's {@link BeamLayer#orbitSpeed} ({@link Direction#of}: 0 is idle), its pace from that speed
	 * snapped onto {@link OrbitDefinition#SPEEDS} ({@link OrbitDefinition#nearestSpeed}; an idle ring at
	 * {@link OrbitDefinition#DEFAULT_SPEED}), grouped, seed 0. A ring with no riders keeps the defaults, so the
	 * first creature clicked joins clockwise at Slow.
	 */
	private static void deriveLanes(OrbitDefinition into, List<BeamLayer> layers) {
		for (BeamLayer l : layers) {
			if (isOrbitLayer(l) && l.orbitRadius >= BeamLayer.MIN_ORBIT_RADIUS && into.rings.size() < OrbitDefinition.MAX_RINGS) {
				boolean known = false;
				for (Lane ring : into.rings) {
					known |= ring.radius == l.orbitRadius;
				}
				if (!known) {
					into.rings.add(new Lane(l.orbitRadius, Lane.DEFAULT_PLACES));
				}
			}
		}
		for (int i = 0; i < into.rings.size(); i++) {
			for (BeamLayer l : layers) {
				if (!isOrbitLayer(l) || ringOf(into, l) != i) {
					continue;
				}
				Lane settings = into.rings.get(i);
				settings.direction = Direction.of(l.orbitSpeed);
				settings.speed = settings.direction == Direction.IDLE
					? OrbitDefinition.DEFAULT_SPEED : OrbitDefinition.nearestSpeed(l.orbitSpeed);
				settings.pattern = Pattern.GROUPED;
				settings.seed = 0;
				break;
			}
		}
	}

	/** The ring of the first rider in a flat legacy list - what its ring row was on - or ring 0 when there is none. */
	private static int firstRiderLane(OrbitDefinition o, List<BeamLayer> layers) {
		for (BeamLayer l : layers) {
			if (isOrbitLayer(l)) {
				return ringOf(o, l);
			}
		}
		return 0;
	}

	/** The first ring of an orbit that stores a rider (shown or not), or ring 0 when none does. */
	private static int firstLane(@Nullable OrbitDefinition o) {
		for (int i = 0; o != null && i < o.rings.size(); i++) {
			Lane l = o.rings.get(i);
			if (l != null && l.riders != null && !l.riders.isEmpty()) {
				return i;
			}
		}
		return 0;
	}

	// ---------------------------------------------------------------- the step machine

	public Step step() {
		return editingIndex < 0 ? Step.IDLE : Step.EDITING;
	}

	/**
	 * Enters {@link Step#EDITING} on one layer (its row was tapped). Edits themselves go through
	 * {@link #editLayer}.
	 *
	 * @return false when a step is already running or the index is not a layer
	 */
	public boolean beginEdit(int layerIndex) {
		if (step() != Step.IDLE || !validIndex(layerIndex)) {
			return false;
		}
		editingIndex = layerIndex;
		return true;
	}

	/** The layer {@link Step#EDITING} is editing, or -1 in any other step. */
	public int editingIndex() {
		return editingIndex;
	}

	/** "Done": keeps the edits and ends the step. */
	public void finishEdit() {
		editingIndex = -1;
	}

	// ---------------------------------------------------------------- internals

	/** Keeps the edit step on its layer after the one at {@code index} left the list, ending it if that was it. */
	private void shiftEditing(int index) {
		if (editingIndex == index) {
			finishEdit();
		} else if (index < editingIndex) {
			editingIndex--;
		}
	}

	/** The working riders standing on ring {@code ring}, in layer order: a new list. */
	private List<BeamLayer> ridersOn(int ring) {
		List<BeamLayer> out = new ArrayList<>();
		for (BeamLayer l : working.layers) {
			if (isOrbitLayer(l) && laneOfRider(l) == ring) {
				out.add(l);
			}
		}
		return out;
	}

	/**
	 * Every change to the working definition: the removal undo is stale. The dirty flags need no marking - each
	 * half is dirty exactly while its content differs from what was loaded or saved ({@link #isBeamDirty()},
	 * {@link #isOrbitDirty()}).
	 */
	private void mutated() {
		forgetRemoved();
	}

	/** Nothing open: no working definition, a fresh orbit, both baselines gone, every memory of the bench cleared. */
	private void clear() {
		working = null;
		orbit = freshOrbit();
		ringCursor = 0;
		savedBeam = null;
		savedOrbit = null;
		beamForced = false;
		orbitForced = false;
		resetBench();
	}

	/**
	 * Makes {@code d} (already composed and normalized) the working definition under the orbit identity and
	 * lane settings {@code settings}, on {@code current}: the lanes are written onto their riders, the riders
	 * dealt, both halves marked clean, and every memory of the previous bench dropped.
	 */
	private void install(BeamDefinition d, OrbitDefinition settings, int current) {
		working = d;
		orbit = settings;
		ringCursor = current;
		writeLanes();
		applySlots();
		beamForced = false;
		orbitForced = false;
		savedBeam = beamSnapshot();
		savedOrbit = orbitSnapshot();
		resetBench();
	}

	/**
	 * What loading one half drops: the step in progress, the chip selection (the layer list was rebuilt), the
	 * removal undo and the notice.
	 */
	private void resetBench() {
		selectedIndex = -1;
		finishEdit();
		forgetRemoved();
		madeRoom.clear();
	}

	/** A fresh custom beam with no centre pieces, normalized ("Custom beam"): the beam half of a load given no beam. */
	private static BeamDefinition emptyCentre() {
		BeamDefinition d = BeamDefinition.newCustom("");
		d.normalize();
		return d;
	}

	/** Appends copies of {@code orbit}'s riders to {@code into}; returns the normalized orbit they came from. */
	@Nullable private static OrbitDefinition addRiders(BeamDefinition into, @Nullable OrbitDefinition orbit) {
		if (orbit == null) {
			return null;
		}
		OrbitDefinition o = orbit.copy();
		o.normalize();
		for (BeamLayer r : o.allRiders()) {
			into.layers.add(r.copy());
		}
		return o;
	}

	/** A deep copy of {@code beam} holding its centre pieces only, normalized: what the beam half of a load takes. */
	private static BeamDefinition centreOnly(BeamDefinition beam) {
		BeamDefinition d = deepCopy(beam);
		d.layers.removeIf(BuilderModel::isOrbitLayer);
		d.normalize();
		return d;
	}

	/**
	 * The identity and lane settings of {@code o} with its rider lists EMPTIED - the shape {@link #orbit} keeps -
	 * or {@link #freshOrbit()} for null.
	 */
	private static OrbitDefinition settingsOf(@Nullable OrbitDefinition o) {
		if (o == null) {
			return freshOrbit();
		}
		OrbitDefinition s = o.copy();
		s.normalize();
		s.ring(MIN_RINGS - 1);
		s.normalize();
		for (Lane ring : s.rings) {
			ring.riders.clear();
		}
		return s;
	}

	/** A new custom orbit that exists nowhere yet, with default lanes (clockwise at Slow, grouped, seed 0). */
	private static OrbitDefinition freshOrbit() {
		OrbitDefinition o = OrbitDefinition.newCustom("");
		o.ring(MIN_RINGS - 1);
		o.normalize();
		return o;
	}

	/** The beam half's content equality: the centre pieces and the name; null equals only null. */
	private static boolean sameBeam(@Nullable BeamDefinition a, @Nullable BeamDefinition b) {
		if (a == null || b == null) {
			return a == b;
		}
		return Objects.equals(a.name, b.name) && Objects.equals(a.layers, b.layers);
	}

	private boolean validIndex(int index) {
		return working != null && index >= 0 && index < working.layers.size();
	}

	private static List<NamedColour> palette() {
		List<NamedColour> out = new ArrayList<>();
		out.add(new NamedColour("Gold", new Color(0xFFD700)));
		out.add(new NamedColour("Red", new Color(0xE03030)));
		out.add(new NamedColour("Green", new Color(0x30D050)));
		out.add(new NamedColour("Blue", new Color(0x3080FF)));
		out.add(new NamedColour("Purple", new Color(0xA040E0)));
		out.add(new NamedColour("White", new Color(0xFFFFFF)));
		return Collections.unmodifiableList(out);
	}
}
