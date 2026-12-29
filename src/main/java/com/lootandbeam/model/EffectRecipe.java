package com.lootandbeam.model;

/**
 * A curated, immutable description of how to build one effect from cache assets. Instances exist only as
 * constants inside the shipped catalogue; nothing here is ever typed by a user (Plugin Hub rule: no
 * ID-based input). Units follow the RuneLite API: scale in 1/128ths (128 = unchanged), rotation in JAU
 * (0..2047), lighting offsets added to ModelData defaults.
 */
public final class EffectRecipe {
	public enum SourceKind {
		/** One or more raw cache model ids, merged. */
		MODEL,
		/** An NPC id: its (transformed) definition's models, colours and scale. */
		NPC,
		/** The dropped item's own inventory model (resolved at spawn time from the ground item). */
		DROPPED_ITEM
	}

	public final SourceKind sourceKind;
	public final int[] sourceIds;
	public final int animationId;
	public final boolean loop;
	public final int entranceAnimationId;
	public final int exitAnimationId;
	/**
	 * Walk cycle for a layer that moves on an orbit ({@code BeamLayer.orbitRadius > 0} with {@code orbitWalk}):
	 * it loops instead of the idle while the layer travels. -1 = none, the idle plays while orbiting too.
	 */
	public final int walkAnimationId;
	/** Packed-HSL face groups driven by the user's primary colour; empty = keep-luminance recolour of all faces. */
	public final short[] primaryGroups;
	/** Packed-HSL face groups driven by the user's secondary colour; empty = no secondary colour. */
	public final short[] secondaryGroups;
	public final short[] bakedFind;
	public final short[] bakedReplace;
	/** Face groups to hide (transparency 254). */
	public final short[] hiddenGroups;
	public final int ambientAdd;
	public final int contrastAdd;
	public final int baseScaleX;
	public final int baseScaleY;
	public final int baseScaleZ;
	public final int defaultTransparency;
	/** Vertex translation applied before lighting, in 1/128ths of a tile (RS Y is negative-up). */
	public final int translateX;
	public final int translateY;
	public final int translateZ;
	/** Animation start offset, percent of the loop (0..99), so a looping effect does not start on a dip. */
	public final int startPct;
	/**
	 * How far this effect's animation pushes the mesh below the ground at its lowest frame, in local units at
	 * FULL scale (128 = one tile); 0 = it never dips. An animation's vertex translation is absolute — it is
	 * applied to the animated mesh, so it does not shrink with a scaled-down layer — and a model at 10% scale
	 * therefore sinks nearly the whole of this into the floor. {@code LayerBuilder} lifts a shrunken layer by
	 * the part of the dip its scale no longer covers; at full scale nothing moves. Measure it in the Effect
	 * Lab (spawn at 100% and at 10%, step the animation to its lowest frame, read the gap) — never guess it.
	 */
	public final int groundDip;
	/** Render a second copy half a cycle out of phase (continuous flame/smoke); doubles the per-frame cost. */
	public final boolean halfCycleOverlay;
	/**
	 * The layer scale, in percent of this recipe's own scale, at which ONE copy stands about a quarter of a tile
	 * tall. 100 (the default) = the recipe is already that size, or nobody has measured it. Measured by eye in
	 * the Effect Lab, never computed: a creature's mesh, its size and its idle all move the number.
	 *
	 * <p>A HINT ONLY since 2026-09-07: what seeds a rider is {@code StockEffect.RIDER_SEED_SCALE} (25) for every
	 * effect alike, and a stored per-effect default overrides that; this number is what the UI shows beside the
	 * size and what a default may adopt. A {@link #centreOnly} effect still stands at it.
	 */
	public final int miniScalePct;
	/**
	 * This effect only works as the CENTRE piece of a beam, never as a rider on the ring: its mesh is under about
	 * two thirds of a tile at full size, so shrinking it to the quarter-tile a rider needs leaves a smudge (the
	 * brute-force campaign of 2026-09-04, ORBIT 5: kitten, hellpuppy and the rest of the sub-tile pets). The
	 * builder's Orbit grid hides these and {@code StockEffect.defaultLayer()} seeds them as one centre copy at
	 * {@link #miniScalePct} rather than as a ring of four.
	 */
	public final boolean centreOnly;
	/**
	 * The lift a fresh layer of this effect starts at ({@code BeamLayer.heightOffset}), local units, positive =
	 * up; 0 (the default) = it sits on the ground. Only for meshes whose own idle bakes in a hover the ring has
	 * to undo (a snakeling floats about 20 units: campaign ORBIT 6) or that read better a touch off the floor
	 * (an olmlet at 4). A lab measurement, not a guess.
	 */
	public final int defaultLift;

	private EffectRecipe(Builder b) {
		this.miniScalePct = b.miniScalePct;
		this.centreOnly = b.centreOnly;
		this.defaultLift = b.defaultLift;
		this.translateX = b.translateX;
		this.translateY = b.translateY;
		this.translateZ = b.translateZ;
		this.startPct = b.startPct;
		this.groundDip = b.groundDip;
		this.halfCycleOverlay = b.halfCycleOverlay;
		this.sourceKind = b.sourceKind;
		this.sourceIds = b.sourceIds.clone();
		this.animationId = b.animationId;
		this.loop = b.loop;
		this.entranceAnimationId = b.entranceAnimationId;
		this.exitAnimationId = b.exitAnimationId;
		this.walkAnimationId = b.walkAnimationId;
		this.primaryGroups = b.primaryGroups.clone();
		this.secondaryGroups = b.secondaryGroups.clone();
		this.bakedFind = b.bakedFind.clone();
		this.bakedReplace = b.bakedReplace.clone();
		this.hiddenGroups = b.hiddenGroups.clone();
		this.ambientAdd = b.ambientAdd;
		this.contrastAdd = b.contrastAdd;
		this.baseScaleX = b.baseScaleX;
		this.baseScaleY = b.baseScaleY;
		this.baseScaleZ = b.baseScaleZ;
		this.defaultTransparency = b.defaultTransparency;
	}

	/**
	 * True when this recipe's animation plays ONCE and stops ({@link #loop} false): a lightning strike, a rising
	 * column, a burst. The one question the repeat asks — a one-shot layer reads
	 * {@code BeamLayer.repeatSeconds} and plays again on that timer instead of leaving the pile dark for the
	 * rest of the drop's life ({@code LayerController}); a looping recipe never ends, so it reads nothing.
	 */
	public boolean isOneShot() {
		return !loop;
	}

	public static Builder model(int... modelIds) {
		return new Builder(SourceKind.MODEL, modelIds);
	}

	public static Builder npc(int npcId) {
		return new Builder(SourceKind.NPC, new int[]{npcId});
	}

	public static Builder droppedItem() {
		return new Builder(SourceKind.DROPPED_ITEM, new int[0]);
	}

	public static final class Builder {
		private final SourceKind sourceKind;
		private final int[] sourceIds;
		private int animationId = -1;
		private boolean loop = true;
		private int entranceAnimationId = -1;
		private int exitAnimationId = -1;
		private int walkAnimationId = -1;
		private short[] primaryGroups = new short[0];
		private short[] secondaryGroups = new short[0];
		private short[] bakedFind = new short[0];
		private short[] bakedReplace = new short[0];
		private short[] hiddenGroups = new short[0];
		private int ambientAdd;
		private int contrastAdd;
		private int baseScaleX = 128;
		private int baseScaleY = 128;
		private int baseScaleZ = 128;
		private int defaultTransparency = -1;
		private int translateX;
		private int translateY;
		private int translateZ;
		private int startPct;
		private int groundDip;
		private boolean halfCycleOverlay;
		private int miniScalePct = 100;
		private boolean centreOnly;
		private int defaultLift;

		private Builder(SourceKind sourceKind, int[] sourceIds) {
			this.sourceKind = sourceKind;
			this.sourceIds = sourceIds;
		}

		public Builder animation(int id) {
			this.animationId = id;
			return this;
		}

		public Builder loop(boolean loop) {
			this.loop = loop;
			return this;
		}

		public Builder entrance(int id) {
			this.entranceAnimationId = id;
			return this;
		}

		public Builder exit(int id) {
			this.exitAnimationId = id;
			return this;
		}

		/** The walk cycle an orbiting layer loops instead of the idle; -1 (the default) = none. */
		public Builder walk(int id) {
			this.walkAnimationId = id;
			return this;
		}

		public Builder primaryGroups(int... groups) {
			this.primaryGroups = toShorts(groups);
			return this;
		}

		public Builder secondaryGroups(int... groups) {
			this.secondaryGroups = toShorts(groups);
			return this;
		}

		public Builder hidden(int... groups) {
			this.hiddenGroups = toShorts(groups);
			return this;
		}

		public Builder light(int ambientAdd, int contrastAdd) {
			this.ambientAdd = ambientAdd;
			this.contrastAdd = contrastAdd;
			return this;
		}

		public Builder scale(int x, int y, int z) {
			this.baseScaleX = x;
			this.baseScaleY = y;
			this.baseScaleZ = z;
			return this;
		}

		public Builder transparency(int alpha) {
			this.defaultTransparency = alpha;
			return this;
		}

		/** Vertex translation in 1/128ths of a tile; negative Y raises the model. */
		public Builder translate(int x, int y, int z) {
			this.translateX = x;
			this.translateY = y;
			this.translateZ = z;
			return this;
		}

		public Builder startPct(int pct) {
			this.startPct = Math.floorMod(pct, 100);
			return this;
		}

		/**
		 * Ground dip of this effect's animation in local units at full scale ({@link EffectRecipe#groundDip});
		 * 0 (the default) = it never sinks. A lab measurement, not a guess.
		 */
		public Builder dip(int localUnits) {
			this.groundDip = localUnits;
			return this;
		}

		public Builder halfCycleOverlay(boolean v) {
			this.halfCycleOverlay = v;
			return this;
		}

		/**
		 * The scale at which one copy of this effect is about a quarter tile ({@link EffectRecipe#miniScalePct}),
		 * in percent of the recipe's own scale; clamped to the 5..1000 a layer's scale may hold. 100 (the
		 * default) = as it is. A lab measurement, not a guess - and a hint since 2026-09-07, see the field.
		 */
		public Builder mini(int scalePct) {
			this.miniScalePct = Math.max(5, Math.min(1000, scalePct));
			return this;
		}

		/**
		 * Marks this effect a centre piece only ({@link EffectRecipe#centreOnly}) - too small a mesh to survive
		 * the shrink a ring rider needs. A lab verdict, not a preference.
		 */
		public Builder centreOnly() {
			return centreOnly(true);
		}

		/** {@link #centreOnly()} with the flag spelled out, so a constant can turn it back off. */
		public Builder centreOnly(boolean v) {
			this.centreOnly = v;
			return this;
		}

		/**
		 * The lift a fresh layer of this effect starts at ({@link EffectRecipe#defaultLift}), local units,
		 * positive = up; 0 (the default) = on the ground. A lab measurement, not a guess.
		 */
		public Builder lift(int localUnits) {
			this.defaultLift = localUnits;
			return this;
		}

		public EffectRecipe build() {
			return new EffectRecipe(this);
		}

		private static short[] toShorts(int[] values) {
			short[] out = new short[values.length];
			for (int i = 0; i < values.length; i++) {
				out[i] = (short) values[i];
			}
			return out;
		}
	}
}
