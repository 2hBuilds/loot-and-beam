package com.lootandbeam.ui;

import com.lootandbeam.model.Assignment;
import com.lootandbeam.model.BeamDefinition;
import com.lootandbeam.model.BeamLayer;
import com.lootandbeam.model.OrbitDefinition;
import com.lootandbeam.store.BeamStore;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import javax.annotation.Nullable;

/**
 * <b>"Remove beam": one click takes EVERYTHING off an item</b> (contract N2, 2026-09-11). The user's words:
 * "ive set a custom beam and orbits for blighted manta ray but i want a one click option to delete all plugin
 * custom beams and orbits for a selected item if it already has an existing beam". So a removal is not only the
 * assignment: the library halves that belong to that item go with it, and the way back is an <b>Undo</b> rather
 * than a question asked beforehand.
 *
 * <p><b>What "belongs to that item" means.</b> A half is the item's OWN when it is a custom one
 * ({@link BeamStore#getCustomBeam} / {@link BeamStore#getCustomOrbit} holds it) and no OTHER item wears it
 * ({@link BeamStore#itemsUsing} / {@link BeamStore#itemsUsingOrbit} names only the ids this removal is taking).
 * A half another item also wears is left where it is - it is theirs too, and taking one item's beam off is no
 * reason to empty it for them (the same rule the bound Save follows, OPEN-ITEMS 2.4). A catalogue name used as
 * an id is in no library at all and is simply unassigned.
 *
 * <p><b>Capture before write.</b> Everything Undo needs - the whole {@link Assignment} rows, a deep copy of each
 * own half and the two PNGs the Build tab captured for it ({@link BeamStore#loadPicture},
 * {@link BeamStore#loadPictureStrip}) - is read BEFORE a single write, because the store drops a deleted half's
 * pictures itself. Then the rows go ({@link BeamStore#unassign}) and only then the halves
 * ({@link BeamStore#deleteCustomBeam} / {@link BeamStore#deleteCustomOrbit}), so the delete never has to rewrite
 * an assignment that is already gone.
 *
 * <p><b>Undo puts the halves back FIRST</b>, under their ORIGINAL ids - {@link BeamStore#saveCustomBeam} and
 * {@link BeamStore#saveCustomOrbit} store what they are handed under {@code def.id} and mint nothing
 * ({@code RemoveFlowTest} pins it) - with their pictures, and only then the rows, so no row is ever written
 * pointing at a half the library does not hold yet.
 *
 * <p><b>One removal at a time.</b> A second {@link #remove} spends the first, and so do {@link #forget()} (the
 * Items tab's ten seconds running out, or a one-off line taking the count row) and {@link #stop()}. There is no
 * stack: the Undo is a ten-second escape from a mis-click, not a history.
 *
 * <p>EDT only, like the rest of this package. Nothing here is a widget - the notice, its timer and the Undo
 * button are {@link AssignmentsTab}'s, and the doors that call in are {@code LootAndBeamPanel.removeBeamFor}
 * (the Build tab's For line, the inventory entry, the dev bridge) and the Items tab's own Remove button.
 */
final class RemoveFlow {
	/**
	 * One removal, exactly as it was captured: what was unassigned and which library halves went with it. Handed
	 * back by {@link RemoveFlow#pending()} while the Undo still stands, and the shape the dev bridge answers
	 * {@code remove=} and {@code undoremove} with.
	 */
	static final class Removal {
		/** The item's name as the STORE spells it (so the notice reads like the row did). */
		private final String itemName;
		private final List<Assignment> rows;
		private final List<SavedBeam> beams;
		private final List<SavedOrbit> orbits;

		private Removal(String itemName, List<Assignment> rows, List<SavedBeam> beams, List<SavedOrbit> orbits) {
			this.itemName = itemName;
			this.rows = rows;
			this.beams = beams;
			this.orbits = orbits;
		}

		String itemName() {
			return itemName;
		}

		/** How many assignment rows were taken away: one per item id behind the name. */
		int rows() {
			return rows.size();
		}

		/** The ids of the custom beams that went with the item, in the order they were deleted. */
		List<String> beamIds() {
			List<String> ids = new ArrayList<>(beams.size());
			for (SavedBeam b : beams) {
				ids.add(b.def.id);
			}
			return Collections.unmodifiableList(ids);
		}

		/** {@link #beamIds()} for the other library. */
		List<String> orbitIds() {
			List<String> ids = new ArrayList<>(orbits.size());
			for (SavedOrbit o : orbits) {
				ids.add(o.def.id);
			}
			return Collections.unmodifiableList(ids);
		}
	}

	/** A captured custom beam: the definition as it stood, plus the two pictures the store held for it. */
	private static final class SavedBeam {
		private final BeamDefinition def;
		@Nullable private final BufferedImage still;
		@Nullable private final BufferedImage strip;

		private SavedBeam(BeamDefinition def, @Nullable BufferedImage still, @Nullable BufferedImage strip) {
			this.def = def;
			this.still = still;
			this.strip = strip;
		}
	}

	/** {@link SavedBeam} for the orbit library; its picture key is {@link BeamStore#orbitPictureKey}. */
	private static final class SavedOrbit {
		private final OrbitDefinition def;
		@Nullable private final BufferedImage still;
		@Nullable private final BufferedImage strip;

		private SavedOrbit(OrbitDefinition def, @Nullable BufferedImage still, @Nullable BufferedImage strip) {
			this.def = def;
			this.still = still;
			this.strip = strip;
		}
	}

	private final BeamStore store;
	/** The one removal that can still be taken back, or null; see the class note. */
	@Nullable private Removal pending;

	RemoveFlow(BeamStore store) {
		this.store = store;
	}

	/**
	 * EDT. Takes the beam, the orbit and the item's own library halves away in one write - no dialog, no
	 * question. What it took is remembered for {@link #undo()} until something spends it.
	 *
	 * @param itemName the item's name as any door spells it; matched against every stored assignment under the
	 *                 panel's own key rule (trim, collapse whitespace, lower-case), so the spelling need not be
	 *                 the stored one
	 * @return false when nothing at all is set on that name (nothing is written, and a removal already
	 * remembered is left alone)
	 */
	boolean remove(@Nullable String itemName) {
		String key = normalize(itemName);
		if (key.isEmpty()) {
			return false;
		}
		List<Assignment> rows = new ArrayList<>();
		for (Assignment a : store.assignments()) {
			if (a != null && key.equals(normalize(a.itemName))) {
				rows.add(a);
			}
		}
		if (rows.isEmpty()) {
			return false;
		}
		// The ids this removal is taking: a half worn ONLY by these is the item's own.
		Set<Integer> mine = new HashSet<>();
		for (Assignment a : rows) {
			mine.add(a.itemId);
		}
		// Read everything Undo needs while it is all still there - the store drops a deleted half's pictures.
		List<SavedBeam> beams = new ArrayList<>();
		for (String id : halfIds(rows, true)) {
			BeamDefinition def = store.getCustomBeam(id);
			if (def != null && ownedOnlyBy(store.itemsUsing(id), mine)) {
				beams.add(new SavedBeam(copy(def), store.loadPicture(id), store.loadPictureStrip(id)));
			}
		}
		List<SavedOrbit> orbits = new ArrayList<>();
		for (String id : halfIds(rows, false)) {
			OrbitDefinition def = store.getCustomOrbit(id);
			if (def != null && ownedOnlyBy(store.itemsUsingOrbit(id), mine)) {
				String key2 = BeamStore.orbitPictureKey(id);
				orbits.add(new SavedOrbit(def.copy(), store.loadPicture(key2), store.loadPictureStrip(key2)));
			}
		}
		// The rows first, so deleting a half has no assignment left to rewrite.
		for (Assignment a : rows) {
			store.unassign(a.itemId);
		}
		for (SavedBeam b : beams) {
			store.deleteCustomBeam(b.def.id);
		}
		for (SavedOrbit o : orbits) {
			store.deleteCustomOrbit(o.def.id);
		}
		pending = new Removal(storedName(rows, itemName), rows, beams, orbits);
		return true;
	}

	/**
	 * EDT. Puts the last removal back whole: the own halves first, under the ids they had and with their
	 * pictures, then every assignment row exactly as it was. The removal is spent either way - there is one
	 * Undo, not a history.
	 *
	 * @return false when there is nothing to put back
	 */
	boolean undo() {
		Removal r = pending;
		if (r == null) {
			return false;
		}
		pending = null;
		// The halves BEFORE the rows: a row must never point at a half the library does not hold yet.
		for (SavedBeam b : r.beams) {
			store.saveCustomBeam(copy(b.def));
			if (b.still != null) {
				store.savePictures(b.def.id, b.still, b.strip);
			}
		}
		for (SavedOrbit o : r.orbits) {
			store.saveCustomOrbit(o.def.copy());
			if (o.still != null) {
				store.savePictures(BeamStore.orbitPictureKey(o.def.id), o.still, o.strip);
			}
		}
		for (Assignment a : r.rows) {
			// The bell first: a row with no beam or orbit is kept only because it is on.
			store.setAlert(a.itemId, a.itemName, a.isAlert());
			store.assign(a.itemId, a.itemName, a.beamId, a.orbitId);
			store.setPriority(a.itemId, a.isPriority());
		}
		return true;
	}

	/** Whether the last removal can still be taken back. */
	boolean canUndo() {
		return pending != null;
	}

	/** The removal that can still be taken back, or null: what the dev bridge reports and the notice names. */
	@Nullable Removal pending() {
		return pending;
	}

	/** Spends the removal without writing anything: the Items tab's ten seconds ran out, or a new line took the row. */
	void forget() {
		pending = null;
	}

	/** From the panel's {@code stop()}: the plugin has let go, so nothing here may write into the store again. */
	void stop() {
		forget();
	}

	// ---------------------------------------------------------------- helpers

	/** Every distinct beam id (or orbit id) the captured rows name, in the order they first appear. */
	private static Set<String> halfIds(List<Assignment> rows, boolean beam) {
		Set<String> ids = new LinkedHashSet<>();
		for (Assignment a : rows) {
			String id = beam ? a.beamId : a.orbitId;
			if (id != null && !id.isEmpty()) {
				ids.add(id);
			}
		}
		return ids;
	}

	/** True when every item wearing the half is one this removal is taking: then the half is the item's own. */
	private static boolean ownedOnlyBy(List<Integer> wearers, Set<Integer> mine) {
		for (Integer id : wearers) {
			if (id != null && !mine.contains(id)) {
				return false;
			}
		}
		return true;
	}

	/** The name the STORE spells the item by (the first row's), falling back to what the door asked for. */
	private static String storedName(List<Assignment> rows, @Nullable String asked) {
		for (Assignment a : rows) {
			if (a.itemName != null && !a.itemName.trim().isEmpty()) {
				return a.itemName;
			}
		}
		return asked == null ? "" : asked.trim();
	}

	/**
	 * A deep copy of a beam definition under the SAME id - {@link BeamDefinition#copyAsCustom} mints a new one,
	 * and what Undo puts back has to be the half the item pointed at, not a namesake.
	 */
	private static BeamDefinition copy(BeamDefinition def) {
		BeamDefinition d = new BeamDefinition();
		d.id = def.id;
		d.name = def.name;
		d.custom = def.custom;
		d.createdFrom = def.createdFrom;
		if (def.layers != null) {
			for (BeamLayer l : def.layers) {
				if (l != null) {
					d.layers.add(l.copy());
				}
			}
		}
		return d;
	}

	/** The panel's own key rule ({@code AssignFlow}), so a door, a row and an assignment agree on one name. */
	private static String normalize(@Nullable String name) {
		return name == null ? "" : name.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
	}
}
