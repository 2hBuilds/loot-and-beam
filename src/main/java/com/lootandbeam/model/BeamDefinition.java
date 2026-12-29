package com.lootandbeam.model;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * A named beam: an ordered stack of layers rendered on the same tile centre. Stock beams are single-layer
 * definitions generated from the catalogue; custom beams are what the builder saves. Persisted as JSON.
 *
 * <p>A SAVED beam is the CENTRE half of a drop's effect — beams, spell effects and the centre-only creatures,
 * at most {@link #MAX_CENTRE_LAYERS} of them. The riders that circle it are the other half and live in an
 * {@link OrbitDefinition}'s rings. A definition is still FLAT, though, and three things put both halves in
 * one: the builder's working definition, a legacy preset saved before orbits existed, and what
 * {@code BeamRegistry.resolve} composes for the renderer (centre pieces, then the riders of ring 1, ring 2 and so on).
 * {@link #MAX_LAYERS} is the bound on that flat list, so it is the sum of the centre half and every ring.
 *
 * <p>Bounds are storage, never drawing: {@link #MAX_OBJECTS} is how many objects one pile DRAWS, and a layer
 * can cost several of those ({@link BeamLayer#objectCost}). A definition holding its full {@link #MAX_LAYERS}
 * can ask for more than the pool — {@code ObjectBudget.plan} decides what actually appears.
 */
public class BeamDefinition {
	/**
	 * Storage bound on the CENTRE half: the most centre pieces a saved beam holds. Six stacked pieces is already
	 * a lot of the pile's pool ({@link #MAX_OBJECTS}); it is the layer list's room, not a promise.
	 */
	public static final int MAX_CENTRE_LAYERS = 10;
	/**
	 * Storage bound on {@link #layers}: the most a FLAT definition holds ({@link #normalize} drops the rest) —
	 * the centre half plus every orbit ring, {@link #MAX_CENTRE_LAYERS} + {@link OrbitDefinition#MAX_RINGS}
	 * x {@link OrbitDefinition.Lane#MAX_RING_LAYERS} = 58, so composing a full beam with a full orbit never
	 * truncates. A beam SAVED on its own is bounded by {@link #MAX_CENTRE_LAYERS} instead (the store and the
	 * builder refuse per half), and this is NOT the drawing budget — that is {@link #MAX_OBJECTS}.
	 */
	public static final int MAX_LAYERS = MAX_CENTRE_LAYERS
		+ OrbitDefinition.MAX_RINGS * OrbitDefinition.Lane.MAX_RING_LAYERS;
	/**
	 * How many RuneLiteObjects one pile may register in total: our own budget for frame time, since RuneLite 1.13
	 * put no limit on a tile (measured in game 2026-12-18). Everything a beam registers - its layers, their
	 * half-cycle overlay copies, their count copies - must fit in this; the builder budgets against it
	 * ({@code ObjectBudget.plan}, the one rule both sides read).
	 */
	public static final int MAX_OBJECTS = ObjectBudget.POOL;

	/** Stable id: the StockEffect name for stock beams, a UUID string for custom ones. */
	public String id;
	public String name;
	public List<BeamLayer> layers = new ArrayList<>();
	public boolean custom;
	/** For custom beams started from a stock one: that stock name, for the "based on" label. */
	public String createdFrom;

	public BeamDefinition() {
	}

	public static BeamDefinition stock(String effectName, String displayName) {
		BeamDefinition d = new BeamDefinition();
		d.id = effectName;
		d.name = displayName;
		d.custom = false;
		d.layers.add(new BeamLayer(effectName));
		return d;
	}

	public static BeamDefinition newCustom(String name) {
		BeamDefinition d = new BeamDefinition();
		d.id = UUID.randomUUID().toString();
		d.name = name;
		d.custom = true;
		return d;
	}

	public BeamDefinition copyAsCustom(String newName) {
		BeamDefinition d = newCustom(newName);
		d.createdFrom = custom ? createdFrom : id;
		for (BeamLayer l : layers) {
			d.layers.add(l.copy());
		}
		return d;
	}

	/**
	 * Drop nulls, clamp values and enforce the FLAT layer cap {@link #MAX_LAYERS} (after loading from disk). A
	 * definition does not know whether it is a saved centre-only beam or a composed one, so the per-half bound
	 * {@link #MAX_CENTRE_LAYERS} is the store's and the builder's rule, not this one's.
	 */
	public void normalize() {
		if (layers == null) {
			layers = new ArrayList<>();
		}
		layers.removeIf(l -> l == null || l.effect == null || l.effect.isEmpty());
		while (layers.size() > MAX_LAYERS) {
			layers.remove(layers.size() - 1);
		}
		for (BeamLayer l : layers) {
			l.normalize();
		}
		if (name == null || name.trim().isEmpty()) {
			name = custom ? "Custom beam" : id;
		}
	}

	public boolean isEmpty() {
		for (BeamLayer l : layers) {
			if (l.enabled) {
				return false;
			}
		}
		return true;
	}
}
