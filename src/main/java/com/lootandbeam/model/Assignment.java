package com.lootandbeam.model;

import javax.annotation.Nullable;

/**
 * One item &rarr; beam and orbit mapping. Item ids are canonical (un-noted, un-placeholdered).
 *
 * <p>An assignment has TWO independent halves, the centre {@link #beamId} and the {@link #orbitId} of the
 * riders that circle it, each pointing into its own library and each changeable without the other. Either
 * may be absent and the item gets exactly what is there: a beam only (what every assignment written before
 * orbits existed holds), an orbit only (riders round an empty tile - what assigning a pet straight from the
 * catalogue means), or both. An item may also have neither half and only its drop {@link #alert}. With none of
 * the three it is not an assignment at all - {@link #isValid()} is that one rule, and the store drops what fails
 * it as it loads or imports.
 */
public class Assignment {
	public int itemId;
	/** Display name captured when assigned, so the Assignments tab needs no lookup to list it. */
	public String itemName;
	/**
	 * {@code BeamDefinition.id}: a StockEffect name or a custom UUID. Null - or absent from the file - when
	 * the item has no centre beam, and then the orbit is the whole effect.
	 */
	@Nullable public String beamId;
	/**
	 * {@code OrbitDefinition.id}: a StockEffect name (a pet's stock orbit) or a custom UUID. Null - or absent
	 * from the file - when the item has no orbit, which is every assignment written before orbits existed.
	 * The field is optional in the JSON in both directions, so the persisted shape of a beam-only assignment
	 * is exactly what it was.
	 */
	@Nullable public String orbitId;
	/**
	 * True when the player marked the item PRIORITY: it ranks before every unmarked drop, whatever its price.
	 * Null - and absent from the file - when it is not, so an unmarked assignment is written as it always was.
	 */
	@Nullable public Boolean priority;
	/**
	 * True when the item's bell is on: RuneLite notifies when it drops. Null - and absent from the file - when it
	 * is not. An item may have this and no beam or orbit.
	 */
	@Nullable public Boolean alert;

	public Assignment() {
	}

	/**
	 * A beam-only assignment; {@link #orbitId} stays null. Kept as it was for every caller that predates
	 * orbits.
	 */
	public Assignment(int itemId, String itemName, @Nullable String beamId) {
		this(itemId, itemName, beamId, null);
	}

	public Assignment(int itemId, String itemName, @Nullable String beamId, @Nullable String orbitId) {
		this.itemId = itemId;
		this.itemName = itemName;
		this.beamId = beamId;
		this.orbitId = orbitId;
	}

	public boolean isPriority() {
		return Boolean.TRUE.equals(priority);
	}

	public boolean isAlert() {
		return Boolean.TRUE.equals(alert);
	}

	/** This assignment with other halves: the item, its name and its bell stay, and the mark while a half does. */
	public Assignment withHalves(@Nullable String newBeamId, @Nullable String newOrbitId) {
		Assignment a = new Assignment(itemId, itemName, newBeamId, newOrbitId);
		a.priority = a.hasEffect() ? priority : null;
		a.alert = alert;
		return a;
	}

	/** Whether {@link #beamId} names something: null and the empty string both mean "no beam". */
	public boolean hasBeam() {
		return beamId != null && !beamId.isEmpty();
	}

	/** Whether {@link #orbitId} names something: null and the empty string both mean "no orbit". */
	public boolean hasOrbit() {
		return orbitId != null && !orbitId.isEmpty();
	}

	/** Whether the item shows something on the ground: EITHER half names something. */
	public boolean hasEffect() {
		return hasBeam() || hasOrbit();
	}

	/**
	 * Whether this assignment is worth keeping: a half names something, or the bell is on. It says nothing about
	 * whether the ids still resolve - a deleted beam or an unverified stock name degrades to nothing at the
	 * registry, not here.
	 */
	public boolean isValid() {
		return hasEffect() || isAlert();
	}
}
