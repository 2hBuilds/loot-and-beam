package com.lootandbeam.model;

import lombok.EqualsAndHashCode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import javax.annotation.Nullable;

/**
 * A named ORBIT: the riders that circle a drop, saved and loaded on their own, independently of the
 * {@link BeamDefinition} that stands in the middle of them. An item points at one of each ({@code Assignment}),
 * and the registry composes the two into the one flat definition the renderer takes — nothing below the model
 * knows the halves apart.
 *
 * <p>An orbit holds up to {@link #MAX_RINGS} RINGS (lanes), all in use at once. Since RuneLite 1.13 only the
 * pile's pool of {@code ObjectBudget.POOL} objects limits what they draw between them (measured in game
 * 2026-12-18), so a player splits the pool over the centre and the rings any way they like. Each ring has its own
 * {@link Lane#radius} (local units, 128 = one tile), its own {@link Lane#places} (1..{@link Lane#MAX_PLACES}
 * riders), its own {@link Direction}, speed and rider layers (up to {@link Lane#MAX_RING_LAYERS}).
 *
 * <p>A ring carries its own {@link Direction} (which way it turns, or {@link Direction#IDLE} to park), its own
 * speed MAGNITUDE (one of {@link #SPEEDS}; the direction supplies the sign) and its own SLOT MAP
 * ({@link Lane#slots}, the user's decision of 2026-09-08): fixed places at fixed angles, each holding one rider
 * copy or nothing. {@link #normalize()} is what writes those decisions
 * down onto the individual {@link BeamLayer}s, which is all the renderer ever reads — the map becomes each
 * rider's {@link BeamLayer#count} and {@link BeamLayer#copyPhases}. {@link Pattern} is no longer a placement:
 * it is the last QUICK FILL applied ({@link Lane#fill}), kept for the state and for reading a legacy file.
 *
 * <p>Persisted as JSON in {@code custom-orbits.json} with plain public fields, exactly like
 * {@link BeamDefinition}: no cache ids anywhere, every effect referenced by its catalogue name. A file written
 * before the rings (two fixed lanes, {@code inner} and {@code outer}) is read by {@link #normalize()} as ring 1
 * (radius 40, four places) and ring 2 (radius 128, eight places), riders, speeds and directions as stored.
 */
// Equality is content only: renaming an orbit is not an edit to it.
@EqualsAndHashCode(of = "rings")
public class OrbitDefinition {
	/**
	 * The three orbit paces a lane may turn at, JAU per client tick, as MAGNITUDES — "Slow", "Normal", "Fast" on
	 * the speed row. The sign is not in here: which way the lane turns is its {@link Direction}, and parking is
	 * {@link Direction#IDLE} rather than a fourth speed (report ORBIT 4: 32 strobes and 64 is unusable, so the
	 * ladder stops at 16). {@link #nearestSpeed} snaps a stored magnitude onto this ladder.
	 */
	public static final int[] SPEEDS = {4, 8, 16};
	/**
	 * The pace a lane turns at until something says otherwise, JAU per client tick — "Slow", about ten seconds a
	 * lap: what a stock orbit and every new lane start at (the user, 2026-12-21: four pets, turning slowly).
	 */
	public static final int DEFAULT_SPEED = SPEEDS[0];
	/** Most rings (lanes) one orbit holds. */
	public static final int MAX_RINGS = 6;
	/** The ring on the drop tile - what the first ring of an orbit and the old "inner" lane are. */
	public static final int PILE_RADIUS = 40;
	/** The ring one tile out - the second ring of a fresh orbit and the old "outer" lane. */
	public static final int AROUND_RADIUS = 128;
	/** The sizes the Build tab offers, local units: On pile, Close, Around, Wide, Far, Very far, Widest. */
	public static final int[] SIZES = {PILE_RADIUS, 96, AROUND_RADIUS, 192, 256, 384, BeamLayer.MAX_ORBIT_RADIUS};

	/** Stable id: the StockEffect name for stock orbits, a UUID string for custom ones. */
	public String id;
	public String name;
	/** The rings, innermost first by convention (but in the order the renderer registers them); at most {@link #MAX_RINGS}. */
	public List<Lane> rings = new ArrayList<>();
	/** Read-only legacy: the old inner lane of a file written before the rings. {@link #normalize()} moves it into {@link #rings} and nulls it. */
	@Nullable public Lane inner;
	/** Read-only legacy: the old outer lane, as {@link #inner}. */
	@Nullable public Lane outer;
	public boolean custom;
	/** For custom orbits started from a stock one: that stock name, for the "based on" label. */
	public String createdFrom;

	public OrbitDefinition() {
	}

	public static OrbitDefinition newCustom(String name) {
		OrbitDefinition o = new OrbitDefinition();
		o.id = UUID.randomUUID().toString();
		o.name = name;
		o.custom = true;
		return o;
	}

	/**
	 * Ring {@code i} (0-based), growing the list with default rings as far as needed (the first is the pile ring,
	 * the second the ring around it, then the next unused size). Null for an index outside 0..{@link #MAX_RINGS}-1.
	 */
	@Nullable public Lane ring(int i) {
		if (i < 0 || i >= MAX_RINGS) {
			return null;
		}
		if (rings == null) {
			rings = new ArrayList<>();
		}
		while (rings.size() <= i) {
			rings.add(Lane.defaultFor(rings.size(), rings));
		}
		return rings.get(i);
	}

	/**
	 * Every rider of the orbit in the order the renderer registers them — ring 1 first, then ring 2 and so on
	 * ({@code BeamRegistry.resolve} appends them to the beam's centre pieces in exactly this order). The
	 * list is new; the layers in it are the live ones, so a caller that keeps them copies them first.
	 */
	public List<BeamLayer> allRiders() {
		List<BeamLayer> out = new ArrayList<>();
		if (rings != null) {
			for (Lane l : rings) {
				if (l != null && l.riders != null) {
					out.addAll(l.riders);
				}
			}
		}
		return out;
	}

	/** A deep copy: same id, name and provenance, its own rings and its own layers. */
	public OrbitDefinition copy() {
		OrbitDefinition o = new OrbitDefinition();
		o.id = id;
		o.name = name;
		o.custom = custom;
		o.createdFrom = createdFrom;
		if (rings != null) {
			for (Lane l : rings) {
				if (l != null) {
					o.rings.add(l.copy());
				}
			}
		}
		o.inner = inner == null ? null : inner.copy();
		o.outer = outer == null ? null : outer.copy();
		return o;
	}

	/** A deep copy under a new id and name, as a custom orbit — "Save as new..." on an orbit you tweaked. */
	public OrbitDefinition copyAsCustom(String newName) {
		OrbitDefinition o = copy();
		o.id = UUID.randomUUID().toString();
		o.name = newName;
		o.createdFrom = custom ? createdFrom : id;
		o.custom = true;
		return o;
	}

	/**
	 * Read an old file's two lanes as rings 1 and 2, drop nulls, cut the list to {@link #MAX_RINGS}, give every ring
	 * a radius of its own, and write each ring's decisions onto its riders (after loading from disk or building a
	 * snapshot) — including the SLOT MAP, which is where every rider stands: each ring derives a map from its
	 * riders when it has none (a file written before the slot rings) and then reads the map back onto them, so
	 * {@link BeamLayer#count} and {@link BeamLayer#copyPhases} always say what the map says. See
	 * {@link Lane#normalize()} for the whole of it.
	 *
	 * <p>Two rings never share a radius (the builder tells a rider's ring by its radius): a later ring that
	 * repeats an earlier one's moves to the first size of {@link #SIZES} nobody uses.
	 */
	public void normalize() {
		if (rings == null) {
			rings = new ArrayList<>();
		}
		if ((inner != null || outer != null) && rings.isEmpty()) {
			Lane first = inner == null ? new Lane(PILE_RADIUS, Lane.PILE_PLACES) : inner;
			Lane second = outer == null ? new Lane(AROUND_RADIUS, Lane.AROUND_PLACES) : outer;
			first.radius = PILE_RADIUS;
			first.places = Lane.PILE_PLACES;
			second.radius = AROUND_RADIUS;
			second.places = Lane.AROUND_PLACES;
			rings.add(first);
			rings.add(second);
		}
		inner = null;
		outer = null;
		rings.removeIf(Objects::isNull);
		while (rings.size() > MAX_RINGS) {
			rings.remove(rings.size() - 1);
		}
		Set<Integer> used = new HashSet<>();
		for (Lane l : rings) {
			l.normalize();
			if (!used.add(l.radius)) {
				l.radius = freeSize(used);
				used.add(l.radius);
				l.normalize();
			}
		}
		if (name == null || name.trim().isEmpty()) {
			name = custom ? "Custom orbit" : id;
		}
	}

	/** The first of {@link #SIZES} not in {@code used}; the widest when every one is (cannot happen with six rings). */
	public static int freeSize(java.util.Collection<Integer> used) {
		for (int size : SIZES) {
			if (!used.contains(size)) {
				return size;
			}
		}
		return SIZES[SIZES.length - 1];
	}

	/** No ring has a rider that would be drawn: an orbit that shows nothing. */
	public boolean isEmpty() {
		if (rings != null) {
			for (Lane l : rings) {
				if (l != null && !l.isEmpty()) {
					return false;
				}
			}
		}
		return true;
	}

	/**
	 * The entry of {@link #SPEEDS} closest to a stored magnitude, the SLOWER one when it sits exactly between
	 * two (12 is Normal, not Fast). The sign is ignored — a lane's speed is a magnitude and its
	 * {@link Direction} carries the sign — so a legacy {@code orbitSpeed} of -12 snaps to 8 as well.
	 */
	public static int nearestSpeed(int speed) {
		long magnitude = Math.abs((long) speed);
		int best = SPEEDS[0];
		long bestGap = Math.abs(magnitude - SPEEDS[0]);
		for (int s : SPEEDS) {
			long gap = Math.abs(magnitude - s);
			if (gap < bestGap) {
				bestGap = gap;
				best = s;
			}
		}
		return best;
	}

	// ---------------------------------------------------------------- lanes

	/**
	 * One ring (lane) of an orbit: the rider layers standing on one circle, plus how that circle behaves — its
	 * {@link #radius}, its {@link #places} and its pace.
	 *
	 * <p>The decisions a ring makes about its riders, all of them written down onto the layers by
	 * {@link #normalize()} because that is all the renderer reads:
	 * <ul>
	 * <li>{@link #direction} and {@link #speed} become each rider's signed {@link BeamLayer#orbitSpeed}
	 *     ({@link #signedSpeed()}).</li>
	 * <li>{@link #radius} becomes each rider's {@link BeamLayer#orbitRadius}.</li>
	 * <li>{@link #slots} — the SLOT MAP, the source of truth for who stands where — becomes each rider's
	 *     {@link BeamLayer#count} and {@link BeamLayer#copyPhases}.</li>
	 * <li>{@link #pattern} and {@link #seed} deal a QUICK FILL of the map ({@link #fill}) and are otherwise a
	 *     record of the last fill applied; {@link #phasesFor} is that deal, and the map's derivation from a
	 *     legacy file.</li>
	 * </ul>
	 */
	// The slot map takes no part: normalize writes it onto the riders' copyPhases, which are compared.
	@EqualsAndHashCode(exclude = "slots")
	public static final class Lane {
		/** Fewest and most places (riders) a ring holds; the top is the pile's whole pool. */
		public static final int MIN_PLACES = 1;
		public static final int MAX_PLACES = ObjectBudget.POOL;
		/** Places of the old inner lane (four, on the pile) and of the old outer one (eight, around it). */
		public static final int PILE_PLACES = 4;
		public static final int AROUND_PLACES = 8;
		/** Places a ring added in the builder starts with. */
		public static final int DEFAULT_PLACES = AROUND_PLACES;
		/** Rider layers one ring stores (never more than it has places). */
		public static final int MAX_RING_LAYERS = 8;
		/**
		 * The sign of {@link BeamLayer#orbitSpeed} that turns a lane CLOCKWISE seen from above. CONFIRMED ON
		 * SCREEN 2026-09-08 - acceptance step 6 of {@code docs/handoff/lab/live-2026-09-08.md}: with one rider
		 * per lane and four frames 150 ms apart ({@code spin1-*.png}), the inner rider's screen angle INCREASED
		 * and the outer rider's DECREASED, so +1 is clockwise on screen. Before that the lab had measured only
		 * that the sign IS the direction (positive = south to west to north to east in the renderer's own
		 * words, {@code LayerController}).
		 *
		 * <p>DO NOT FLIP IT to "settle" the question - it is settled, and because it is one constant the flip
		 * would reverse every ring of every orbit already saved in {@code ~/.runelite/loot-and-beam}, silently.
		 */
		public static final int CLOCKWISE_SIGN = 1;

		/** Local units out from the tile centre (128 = one tile), {@link BeamLayer#MIN_ORBIT_RADIUS}..{@link BeamLayer#MAX_ORBIT_RADIUS}. */
		public int radius = PILE_RADIUS;
		/** How many riders the ring holds, {@link #MIN_PLACES}..{@link #MAX_PLACES}; the length of {@link #slots}. */
		public int places = PILE_PLACES;
		public List<BeamLayer> riders = new ArrayList<>();
		/**
		 * THE SLOT MAP: the catalogue name standing in each of the lane's fixed places, or null for an empty
		 * one — {@link #places} entries, slot {@code k} at
		 * {@link #slotAngle(int)}. It is the source of truth for who stands where: {@link #normalize()} reads
		 * it onto the riders ({@link BeamLayer#count} = the slots that name the layer, {@link
		 * BeamLayer#copyPhases} = their angles in slot order) and drops a rider it does not name. Gaps are
		 * allowed — three riders need not be spread evenly — and the whole lane still turns together.
		 *
		 * <p>ONE LAYER PER NAME. A slot holds a NAME, so a lane carries at most one layer of any one effect;
		 * {@link #normalize()} merges a second layer of the same effect into the first (which takes every slot
		 * of that name) and drops it. That is what the Build tab's toggles produce anyway — a pet is on the
		 * lane or off it.
		 *
		 * <p>Null, and absent from every file written before 2026-09-08, means the lane has no map yet:
		 * {@link #normalize()} derives one from the riders (the {@link #phasesFor} deal snapped to the nearest
		 * free slot) and keeps it, so a legacy orbit is placed once and is a slot orbit from then on.
		 */
		@Nullable public String[] slots;
		/** Which way the lane turns, or {@link Direction#IDLE} to park its riders where they stand. */
		public Direction direction = Direction.CLOCKWISE;
		/** The pace as a MAGNITUDE, JAU per client tick — one of {@link OrbitDefinition#SPEEDS}. */
		public int speed = DEFAULT_SPEED;
		/** The last quick fill applied to the map ({@link #fill}); it deals no rider on its own any more. */
		public Pattern pattern = Pattern.GROUPED;
		/** The roll {@link Pattern#SHUFFLED} deals from, stored so a saved orbit looks the same every time. */
		public int seed;

		public Lane() {
		}

		public Lane(int radius, int places) {
			this.radius = radius;
			this.places = places;
		}

		/** A new ring for position {@code index}: the pile ring, then the ring around it, then the first size not used by {@code existing}. */
		public static Lane defaultFor(int index, List<Lane> existing) {
			Set<Integer> used = new HashSet<>();
			for (Lane l : existing) {
				used.add(l.radius);
			}
			int preferred = index == 0 ? PILE_RADIUS : AROUND_RADIUS;
			int radius = index <= 1 && !used.contains(preferred) ? preferred : freeSize(used);
			return new Lane(radius, index == 0 ? PILE_PLACES : index == 1 ? AROUND_PLACES : DEFAULT_PLACES);
		}

		/** Rider layers this ring stores: its places, at most {@link #MAX_RING_LAYERS}. */
		public int maxLayers() {
			return Math.min(MAX_RING_LAYERS, Math.max(MIN_PLACES, Math.min(MAX_PLACES, places)));
		}

		/**
		 * What every rider's {@link BeamLayer#orbitSpeed} becomes: the {@link #speed} magnitude with the
		 * {@link #direction}'s sign, or 0 while the lane is {@link Direction#IDLE} (parked riders keep their
		 * places round the ring — a parked orbit is a placement).
		 */
		public int signedSpeed() {
			int magnitude = Math.max(0, Math.min(BeamLayer.MAX_ORBIT_SPEED, speed));
			return direction == null ? 0 : direction.sign() * magnitude;
		}

		/**
		 * Copies of shown riders this lane deals a place to — the rider count for the outer
		 * one. Read off the riders' counts, which after {@link #normalize()} are the slots they hold; a hidden
		 * rider keeps its slots but draws nothing, so it counts for nothing here.
		 */
		public int riderCount() {
			int n = 0;
			if (riders != null) {
				for (BeamLayer r : riders) {
					n += r == null || !r.enabled ? 0 : clampCount(r.count);
				}
			}
			return n;
		}

		/** No rider of this lane would be drawn (none at all, or every one of them hidden). */
		public boolean isEmpty() {
			return riderCount() == 0;
		}

		/** A deep copy: its own list, its own layers, its own slot map, the same ring and the same behaviour. */
		public Lane copy() {
			Lane l = new Lane(radius, places);
			l.direction = direction;
			l.speed = speed;
			l.pattern = pattern;
			l.seed = seed;
			l.slots = slots == null ? null : slots.clone();
			if (riders != null) {
				for (BeamLayer r : riders) {
					if (r != null) {
						l.riders.add(r.copy());
					}
				}
			}
			return l;
		}

		/**
		 * Drop the riders that name nothing, cut the list to what this lane stores ({@link #maxLayers()}),
		 * reconcile the riders with the SLOT MAP and write the lane's ring and pace onto every rider that is
		 * left, then normalize the rider itself.
		 *
		 * <p>Two roundings happen here rather than anywhere else. A lane with no pace at all ({@code speed <= 0},
		 * which is what a pre-orbit file's "Parked" ring speed reads as) is a PARKED lane: it becomes
		 * {@link Direction#IDLE} at {@link OrbitDefinition#DEFAULT_SPEED}, so that parking has exactly one
		 * spelling and switching the direction back on gives a pace to see. The radius and the places
		 * are clamped into their ranges ({@link BeamLayer#MIN_ORBIT_RADIUS}.. {@link BeamLayer#MAX_ORBIT_RADIUS},
		 * {@link #MIN_PLACES}..{@link #MAX_PLACES}).
		 *
		 * <p><b>The map and the riders are made to agree, the map winning.</b> A lane with no map yet gets one
		 * derived from its riders ({@link #deriveSlots}) and keeps it. Then, for every rider in list order:
		 * its {@link BeamLayer#count} becomes the number of slots naming it, its {@link BeamLayer#copyPhases}
		 * become those slots' angles in slot order and its {@link BeamLayer#orbitPhase} the first of them; a
		 * rider the map does not name is DROPPED (it has nowhere to stand), and so is a second layer of an
		 * effect an earlier layer already carries (the first one takes every slot of that name). A slot naming
		 * an effect no rider carries is cleared. So a rider joining a lane must be given a slot ({@link
		 * #put(int, String)}, {@link #putEvenly}) — adding it to {@link #riders} alone does not place it.
		 */
		public void normalize() {
			radius = Math.max(BeamLayer.MIN_ORBIT_RADIUS, Math.min(BeamLayer.MAX_ORBIT_RADIUS, radius));
			places = Math.max(MIN_PLACES, Math.min(MAX_PLACES, places));
			if (riders == null) {
				riders = new ArrayList<>();
			}
			riders.removeIf(r -> r == null || r.effect == null || r.effect.isEmpty());
			while (riders.size() > maxLayers()) {
				riders.remove(riders.size() - 1);
			}
			if (direction == null) {
				direction = Direction.CLOCKWISE;
			}
			if (pattern == null) {
				pattern = Pattern.GROUPED;
			}
			if (speed <= 0) {
				direction = Direction.IDLE;
				speed = DEFAULT_SPEED;
			} else {
				speed = Math.min(BeamLayer.MAX_ORBIT_SPEED, speed);
			}
			ensureSlots();
			applySlots();
			int signed = signedSpeed();
			for (BeamLayer r : riders) {
				r.orbitRadius = radius;
				r.orbitSpeed = signed;
				r.normalize();
			}
		}

		// ---------------------------------------------------------------- the slot map (J1)

		/** Places THIS ring holds, {@link #places}. */
		public int slotCount() {
			return places;
		}

		/**
		 * Where slot {@code k} of a ring of {@code places} places stands, JAU 0..2047: {@code k * 2048 / places}.
		 * A {@code k} outside the ring wraps round the circle, so slot {@code places} is slot 0 and slot -1 the last.
		 */
		public static int slotAngle(int k, int places) {
			int n = Math.max(1, places);
			return Math.floorMod(k, n) * BeamLayer.FULL_TURN / n;
		}

		/** Where slot {@code k} of THIS ring stands, JAU 0..2047. */
		public int slotAngle(int k) {
			return slotAngle(k, places);
		}

		/**
		 * Gives the ring {@code n} places (clamped to {@link #MIN_PLACES}..{@link #MAX_PLACES}). Each rider copy keeps
		 * the place nearest the angle it stands at, or the next free one when two collide; a copy with no place
		 * left (the ring shrank below the number of copies) is dropped. THE MAP ONLY, like {@link #put}: a rider that
		 * loses its last copy leaves at the next {@link #normalize()}.
		 *
		 * @return true when the number of places changed
		 */
		public boolean resize(int n) {
			int target = Math.max(MIN_PLACES, Math.min(MAX_PLACES, n));
			if (target == places && hasSlotMap()) {
				return false;
			}
			String[] old = slotsView();
			int was = places;
			places = target;
			String[] map = new String[target];
			for (int k = 0; k < old.length; k++) {
				if (old[k] != null) {
					place(map, k * BeamLayer.FULL_TURN / Math.max(1, old.length), old[k]);
				}
			}
			slots = map;
			return target != was;
		}

		/**
		 * The lane already carries a well-formed map — one entry per place. False for a lane loaded from a file
		 * written before the slot rings (and for a hand-edited map of the wrong length, which says nothing):
		 * {@link #normalize()} derives one then.
		 */
		public boolean hasSlotMap() {
			return slots != null && slots.length == slotCount();
		}

		/**
		 * The map as it stands, a COPY the caller may keep: the effect name in each place or null, one entry
		 * per place. A lane with no map of its own answers with the one {@link #normalize()} would derive for
		 * it, so a reader never has to ask which of the two it is holding.
		 */
		public String[] slotMap() {
			return slotsView().clone();
		}

		/** What stands in slot {@code k}, or null for an empty slot and for a {@code k} outside the lane. */
		@Nullable public String holder(int k) {
			String[] map = slotsView();
			return k < 0 || k >= map.length ? null : map[k];
		}

		/** Slot {@code k} is a place of this lane and nothing stands in it. */
		public boolean isFree(int k) {
			return k >= 0 && k < slotCount() && holder(k) == null;
		}

		/** Which places {@code effect} stands in, in slot order; empty when it stands nowhere. */
		public int[] slotsOf(@Nullable String effect) {
			String[] map = slotsView();
			int n = 0;
			for (String s : map) {
				if (s != null && s.equals(effect)) {
					n++;
				}
			}
			int[] out = new int[n];
			int i = 0;
			for (int k = 0; k < map.length && i < n; k++) {
				if (map[k] != null && map[k].equals(effect)) {
					out[i++] = k;
				}
			}
			return out;
		}

		/**
		 * Put {@code effect} in slot {@code k}, replacing whatever stood there; a null or blank name clears the
		 * slot, and a {@code k} outside the lane does nothing. THE MAP ONLY: the layer the replaced copy
		 * belonged to is the caller's business (it loses that copy at the next {@link #normalize()}, and is
		 * dropped when that was its last one).
		 */
		public void put(int k, @Nullable String effect) {
			ensureSlots();
			if (k >= 0 && k < slots.length) {
				slots[k] = effect == null || effect.isEmpty() ? null : effect;
			}
		}

		/** Empty slot {@code k}: {@link #put(int, String)} with no effect. */
		public void clear(int k) {
			put(k, null);
		}

		/** Empty every place, so the lane holds nothing (what a fresh stock orbit fills from). */
		public void clearSlots() {
			slots = new String[slotCount()];
		}

		/**
		 * Put {@code copies} copies of {@code effect} in free places spread as evenly round the ring as its places
		 * allow — the seed of a pet turned on by its picture (four creatures fill the four places of the pile ring
		 * and take every second place of a ring of eight) and of a stock orbit. When no even spread is free they
		 * take the first free places, in slot order. Places what fits and no more.
		 *
		 * @return how many copies found a place (0 for a blank effect, a lane already full, or {@code copies}
		 *         below 1)
		 */
		public int putEvenly(@Nullable String effect, int copies) {
			if (effect == null || effect.isEmpty() || copies < 1) {
				return 0;
			}
			ensureSlots();
			int n = slots.length;
			for (int from = 0; from < n && copies <= n; from++) {
				int free = 0;
				while (free < copies && slots[(from + free * n / copies) % n] == null) {
					free++;
				}
				if (free == copies) {
					for (int i = 0; i < copies; i++) {
						slots[(from + i * n / copies) % n] = effect;
					}
					return copies;
				}
			}
			int placed = 0;
			for (int k = 0; k < slots.length && placed < copies; k++) {
				if (slots[k] == null) {
					slots[k] = effect;
					placed++;
				}
			}
			return placed;
		}

		/**
		 * THE QUICK FILL (J4): re-paint the map with the pets the lane already carries and the copies they
		 * already have, in rider order, spread evenly round the circle by {@code pattern} — the deal of
		 * {@link #phasesFor} snapped onto the places. It adds no copy and takes none away; it only moves them.
		 * The pattern becomes the lane's, so {@link #pattern} always says which fill was last applied (a null
		 * one keeps it, which is the "Shuffle again" button: roll {@link #seed}, fill again).
		 */
		public void fill(@Nullable Pattern pattern) {
			normalize();
			if (pattern != null) {
				this.pattern = pattern;
			}
			slots = deriveSlots();
			normalize();
		}

		/** The map to read: the lane's own when it has one, else the one {@link #normalize()} would derive. */
		private String[] slotsView() {
			return hasSlotMap() ? slots : deriveSlots();
		}

		/** Give the lane a map of its own if it has none — the legacy placement, run once. */
		private void ensureSlots() {
			if (!hasSlotMap()) {
				slots = deriveSlots();
			}
		}

		/**
		 * The map this lane's riders imply: every copy of every SHOWN rider dealt round the circle by
		 * {@link #phasesFor} and snapped onto the nearest place, in rider order, a copy that lands on a taken
		 * place moving on to the next free one; then the copies of the HIDDEN riders, by the places they
		 * already stand on ({@link BeamLayer#copyPhase}), so hiding a rider never loses it. Copies past the
		 * last free place have nowhere to stand and are dropped.
		 */
		private String[] deriveSlots() {
			String[] map = new String[slotCount()];
			if (riders == null) {
				return map;
			}
			List<int[]> dealt = phasesFor(this);
			for (int i = 0; i < riders.size() && i < dealt.size(); i++) {
				for (int phase : dealt.get(i)) {
					place(map, phase, riders.get(i).effect);
				}
			}
			for (int i = 0; i < riders.size() && i < dealt.size(); i++) {
				BeamLayer r = riders.get(i);
				if (dealt.get(i).length > 0) {
					continue;
				}
				for (int k = 0; k < clampCount(r.count); k++) {
					place(map, r.copyPhase(k), r.effect);
				}
			}
			return map;
		}

		/** One copy into the place nearest {@code phase}, or the first free place after it; nothing when the map is full. */
		private static void place(String[] map, int phase, @Nullable String effect) {
			if (effect == null || effect.isEmpty()) {
				return;
			}
			int n = map.length;
			int nearest = nearestSlot(phase, n);
			for (int step = 0; step < n; step++) {
				int k = (nearest + step) % n;
				if (map[k] == null) {
					map[k] = effect;
					return;
				}
			}
		}

		/** The place nearest a phase, 0..{@code n}-1: {@code round(phase * n / 2048)}, wrapping at the top. */
		private static int nearestSlot(int phase, int n) {
			return (((phase & (BeamLayer.FULL_TURN - 1)) * n + BeamLayer.FULL_TURN / 2) / BeamLayer.FULL_TURN) % n;
		}

		/**
		 * Read the map onto the riders — the whole of "the map is the source of truth", see
		 * {@link #normalize()}. Assumes {@link #ensureSlots()} has run.
		 */
		private void applySlots() {
			Set<String> carried = new HashSet<>();
			for (BeamLayer r : riders) {
				carried.add(r.effect);
			}
			for (int k = 0; k < slots.length; k++) {
				if (slots[k] != null && (slots[k].isEmpty() || !carried.contains(slots[k]))) {
					slots[k] = null;
				}
			}
			Set<String> taken = new HashSet<>();
			for (Iterator<BeamLayer> it = riders.iterator(); it.hasNext(); ) {
				BeamLayer r = it.next();
				int[] mine = taken.add(r.effect) ? slotsOf(r.effect) : new int[0];
				if (mine.length == 0) {
					it.remove();
					continue;
				}
				int[] phases = new int[mine.length];
				for (int i = 0; i < mine.length; i++) {
					phases[i] = slotAngle(mine[i]);
				}
				r.count = phases.length;
				r.orbitPhase = phases[0];
				r.copyPhases = phases;
			}
		}

		/**
		 * THE DEAL a {@link Pattern} makes: where every copy of every rider would stand if the lane spread them
		 * evenly, JAU 0..2047, as a pure function of the lane. It is no longer where they DO stand — the
		 * {@link #slots} map is — and it has exactly two callers left: {@link #fill}, which snaps this deal onto
		 * the places, and {@link #deriveSlots}, which snaps it once for a lane that has no map yet.
		 *
		 * <p>The lane has {@code n} riders in total (every copy of every SHOWN layer: a hidden layer draws
		 * nothing, so it holds no place and the rest close up round it). They are spaced EVENLY whatever the
		 * pattern — slot {@code i} is at {@code i * 2048 / n} — and the pattern only decides which rider takes
		 * which slot: {@link Pattern#GROUPED} deals each layer's copies contiguously (A A A B B B),
		 * {@link Pattern#ALTERNATING} deals round-robin (A B A B, a longer layer's leftovers filling the
		 * remaining slots in order), {@link Pattern#SHUFFLED} permutes the grouped order with
		 * {@code new Random(seed)} so a saved orbit deals the same hand every time.
		 *
		 * @param lane the lane; null or empty gives an empty result
		 * @return one {@code int[]} per entry of {@link #riders}, IN THE SAME ORDER, holding that layer's copy
		 *         phases in slot order — {@code count} of them, or none at all for a hidden layer
		 */
		public static List<int[]> phasesFor(Lane lane) {
			List<int[]> out = new ArrayList<>();
			if (lane == null || lane.riders == null) {
				return out;
			}
			int[] copies = new int[lane.riders.size()];
			List<Integer> grouped = new ArrayList<>();
			for (int i = 0; i < lane.riders.size(); i++) {
				BeamLayer r = lane.riders.get(i);
				copies[i] = r == null || !r.enabled ? 0 : clampCount(r.count);
				out.add(new int[copies[i]]);
				for (int k = 0; k < copies[i]; k++) {
					grouped.add(i);
				}
			}
			int n = grouped.size();
			if (n == 0) {
				return out;
			}
			List<Integer> owners = slotOwners(lane, grouped, copies);
			int[] dealt = new int[lane.riders.size()];
			for (int slot = 0; slot < n; slot++) {
				int layer = owners.get(slot);
				out.get(layer)[dealt[layer]++] = (slot * BeamLayer.FULL_TURN / n) & (BeamLayer.FULL_TURN - 1);
			}
			return out;
		}

		/** Which layer takes each slot of the circle, in slot order: the pattern itself. */
		private static List<Integer> slotOwners(Lane lane, List<Integer> grouped, int[] copies) {
			Pattern p = lane.pattern == null ? Pattern.GROUPED : lane.pattern;
			if (p == Pattern.ALTERNATING) {
				List<Integer> out = new ArrayList<>();
				int[] left = copies.clone();
				boolean any = true;
				while (any) {
					any = false;
					for (int i = 0; i < left.length; i++) {
						if (left[i] > 0) {
							left[i]--;
							out.add(i);
							any = true;
						}
					}
				}
				return out;
			}
			if (p == Pattern.SHUFFLED) {
				List<Integer> out = new ArrayList<>(grouped);
				Collections.shuffle(out, new Random(lane.seed));
				return out;
			}
			return grouped;
		}

		/** {@link BeamLayer#count} as the renderer reads it, whatever an unnormalized file holds. */
		private static int clampCount(int count) {
			return Math.max(1, Math.min(BeamLayer.MAX_COUNT, count));
		}
	}

	/**
	 * Which way a lane turns. The sign it puts on {@link BeamLayer#orbitSpeed} comes from the one constant
	 * {@link Lane#CLOCKWISE_SIGN}, and that constant is settled: +1 IS clockwise on screen, CONFIRMED ON SCREEN
	 * 2026-09-08 (acceptance step 6 of {@code docs/handoff/lab/live-2026-09-08.md} - one rider per lane, four
	 * frames 150 ms apart, {@code spin1-*.png}: the inner CLOCKWISE rider's screen angle INCREASED, the outer
	 * COUNTERCLOCKWISE rider's DECREASED). So this is no longer a live question waiting on a verdict, and the
	 * constant must not be flipped to "settle" it - read its own javadoc for what a flip would silently do to
	 * every orbit already saved under {@code ~/.runelite/loot-and-beam}.
	 */
	public enum Direction {
		CLOCKWISE,
		/** Parked: the riders keep their places round the circle and do not travel (report: a placement, not a stop). */
		IDLE,
		COUNTERCLOCKWISE;

		/** The sign this direction puts on a rider's {@link BeamLayer#orbitSpeed}: +1, 0 or -1 times the constant. */
		public int sign() {
			if (this == IDLE) {
				return 0;
			}
			return this == CLOCKWISE ? Lane.CLOCKWISE_SIGN : -Lane.CLOCKWISE_SIGN;
		}

		/**
		 * The direction a stored signed {@link BeamLayer#orbitSpeed} was travelling: 0 is {@link #IDLE}, and the
		 * rest is read against {@link Lane#CLOCKWISE_SIGN}. What the builder's legacy flat load reads a lane's
		 * direction through.
		 */
		public static Direction of(int signedSpeed) {
			if (signedSpeed == 0) {
				return IDLE;
			}
			return (signedSpeed > 0) == (Lane.CLOCKWISE_SIGN > 0) ? CLOCKWISE : COUNTERCLOCKWISE;
		}
	}

	/**
	 * The QUICK FILLS a lane's slot map may be re-painted with ({@link Lane#fill}, the Build tab's
	 * "Spread: Grouped | Alternating | Shuffled" row): the lane's own pets and the copies they already have,
	 * dealt evenly round the circle ({@link Lane#phasesFor}) and snapped onto its places. A fill adds no copy
	 * and takes none away; the map it paints is where the riders then stand, and {@link Lane#pattern} keeps the
	 * one last applied.
	 */
	public enum Pattern {
		/** Each layer's copies contiguous: the three Olmlets together, the three Rockys opposite them. */
		GROUPED,
		/** Round-robin over the layers: Olmlet, Rocky, Olmlet, Rocky round the circle. */
		ALTERNATING,
		/** The grouped order permuted by {@link Lane#seed}: mixed, but the same mix every time. */
		SHUFFLED
	}
}
