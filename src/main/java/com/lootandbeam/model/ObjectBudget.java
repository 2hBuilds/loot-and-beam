package com.lootandbeam.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;
import javax.annotation.Nullable;

/**
 * THE object budget: which copies of which layers a beam actually registers, and which of them keep their
 * half-cycle overlay. One rule shared by the renderer ({@code ActiveBeam} registers exactly what {@link #plan}
 * says) and the builder ({@code BuilderModel} counts and greys with it), so the builder's header can
 * never promise what the beam does not draw.
 *
 * <p><b>The rule (RuneLite 1.13, measured in game 2026-12-18):</b> the client no longer limits how many objects
 * one tile draws - thousands on one tile all drew, with the GPU plugin on or off, and neither scenery nor an actor
 * standing there hid anything. So there is no per-tile slot model any more. The only limit is our own: ONE POOL
 * of {@link #POOL} registered objects per tile, shared by the beams of the items on it (a beam's centre pieces, every ring copy and every overlay
 * together, wherever they stand), kept so that a pile costs a bounded amount of frame time on modest hardware.
 *
 * <p><b>The walk is registration order,</b> which is also the trimming rule when a beam asks for more than the
 * pool: centre pieces in layer order, then ring copies in layer order, then the
 * half-cycle overlays last - so an overlay is dropped before any copy, and a centre piece before nothing. Inside
 * that the walk is first-fit per copy: a copy takes one object of the pool or is dropped, and the copies that
 * draw are always the leading ones of their layer. A layer that is null, hidden, or whose recipe is null (an
 * effect the catalogue does not know or has not verified) is skipped: not drawn, nothing charged.
 *
 * <p><b>Overlays go last and all together.</b> A layer whose recipe has {@link EffectRecipe#halfCycleOverlay}
 * keeps it only while the pool still has a second object for EVERY drawn copy of that layer; otherwise the layer
 * keeps its copies and silently loses its overlay (an overlay is a finish, not a copy). The plan is pure: the
 * layers are read, never written (an out-of-range count on disk is charged as clamped and left for
 * {@link BeamLayer#normalize}).
 */
public final class ObjectBudget {
	/** Objects one pile may register in total, centre pieces, ring copies and overlays together. Our own budget. */
	public static final int POOL = 60;

	/** What a beam draws of a layer list: a {@link Slot} per layer, in order, and the objects they register. */
	public static final class Plan {
		/** One per layer given, in the same order: {@link Slot#index} is the position in that list. Immutable. */
		public final List<Slot> slots;
		/** Objects registered in all: the sum of {@link Slot#objects()}, never more than {@link #POOL}. */
		public final int used;

		Plan(List<Slot> slots, int used) {
			this.slots = Collections.unmodifiableList(slots);
			this.used = used;
		}

		/** The slot of the layer at {@code index}, or null for an index outside the list. */
		@Nullable public Slot slot(int index) {
			return index >= 0 && index < slots.size() ? slots.get(index) : null;
		}

		/** True when the layer at {@code index} draws at least one copy (false for an index outside the list). */
		public boolean drawn(int index) {
			Slot s = slot(index);
			return s != null && s.drawn;
		}

		/** Rider copies DRAWN round the pile: every copy of every ring layer that fit the pool. */
		public int riders() {
			int n = 0;
			for (Slot s : slots) {
				if (s.ring) {
					n += s.copies;
				}
			}
			return n;
		}

		@Override public String toString() {
			return "Plan" + slots + " = " + used + " of " + POOL + " (" + riders() + " riders)";
		}
	}

	/** What the beam draws of one layer. */
	public static final class Slot {
		/** Position of the layer in the list {@link #plan} was given. */
		public final int index;
		/** True when at least one copy of the layer registers. */
		public final boolean drawn;
		/** Copies that registered: 0..the layer's clamped count; always the leading copies. */
		public final int copies;
		/** True when each drawn copy also registers its half-cycle overlay copy; never true for an undrawn layer. */
		public final boolean overlay;
		/** True for a rider on a ring ({@link BeamLayer#onRing()}), false for a centre piece. */
		public final boolean ring;

		Slot(int index, int copies, boolean overlay, boolean ring) {
			this.index = index;
			this.drawn = copies > 0;
			this.copies = copies;
			this.overlay = overlay;
			this.ring = ring;
		}

		/** Registered objects this slot costs: its drawn copies, doubled by a kept overlay; 0 while not drawn. */
		public int objects() {
			return overlay ? copies * 2 : copies;
		}

		@Override public String toString() {
			return "Slot[" + index + (drawn ? " x" + copies + (overlay ? "+overlay" : "") + (ring ? " ring" : " centre") : " not drawn") + "]";
		}
	}

	private ObjectBudget() {
	}

	/**
	 * Plans {@code layers} against the one pool of {@link #POOL} objects - the class comment is the rule.
	 *
	 * @param layers the beam's layers in draw order; null entries are skipped, a null list plans nothing
	 * @param recipe the layer's recipe, or null for a layer the renderer never draws (unknown or unverified
	 *               effect); asked once per non-null enabled layer, never for a null or hidden one
	 * @return one {@link Slot} per layer, in order, plus the objects they register
	 */
	public static Plan plan(@Nullable List<BeamLayer> layers, Function<BeamLayer, EffectRecipe> recipe) {
		return plan(layers, recipe, POOL);
	}

	/**
	 * The same plan against what is left of the pool: the items on one tile share it.
	 *
	 * @param pool the objects this beam may register, clamped to 0..{@link #POOL}
	 */
	public static Plan plan(@Nullable List<BeamLayer> layers, Function<BeamLayer, EffectRecipe> recipe, int pool) {
		int n = layers == null ? 0 : layers.size();
		EffectRecipe[] recipes = new EffectRecipe[n];
		boolean[] rings = new boolean[n];
		int[] copies = new int[n];
		boolean[] overlay = new boolean[n];
		for (int i = 0; i < n; i++) {
			BeamLayer l = layers.get(i);
			if (l == null || !l.enabled) {
				continue;
			}
			EffectRecipe r = recipe.apply(l);
			if (r == null) {
				continue;
			}
			recipes[i] = r;
			rings[i] = l.onRing();
		}
		int total = Math.max(0, Math.min(POOL, pool));
		int free = total;
		// Pass 1 the centre pieces, pass 2 the ring copies, both in layer order: a full pool costs a rider, never the beam.
		for (int pass = 0; pass < 2; pass++) {
			for (int i = 0; i < n; i++) {
				if (recipes[i] != null && !rings[i] == (pass == 0)) {
					copies[i] = Math.min(free, clampCount(layers.get(i).count));
					free -= copies[i];
				}
			}
		}
		// Pass 3: the half-cycle overlays, in the same registration order, while a second object per copy still fits.
		for (int pass = 0; pass < 2; pass++) {
			for (int i = 0; i < n; i++) {
				if (copies[i] > 0 && recipes[i].halfCycleOverlay && !rings[i] == (pass == 0)
					&& copies[i] <= free) {
					overlay[i] = true;
					free -= copies[i];
				}
			}
		}
		List<Slot> slots = new ArrayList<>(n);
		for (int i = 0; i < n; i++) {
			slots.add(new Slot(i, copies[i], overlay[i], rings[i]));
		}
		return new Plan(slots, total - free);
	}

	/** The clamp {@link BeamLayer#normalize} applies to a count, so an unnormalized layer from disk never reads as free. */
	private static int clampCount(int count) {
		return Math.max(1, Math.min(BeamLayer.MAX_COUNT, count));
	}
}
