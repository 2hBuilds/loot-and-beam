package com.lootandbeam.effects;

import net.runelite.api.Model;

/**
 * What {@link LayerBuilder} produces for one layer: the lit model plus the per-object settings that come out
 * of the build (the orientation, the recipe's animations, the start offset the recipe and layer add up to). Immutable; the lit model is
 * never mutated after this (animation writes into the client's scratch model), so a half-cycle overlay draws
 * the same instance rather than lighting a second one.
 */
public final class BuiltLayer {
	public final Model model;
	/** Draw-time orientation, 0..2047 JAU: the layer's faceOffset. */
	public final int orientation;
	/** Idle animation id, or -1 for a static model. */
	public final int animationId;
	/** Walk animation an orbiting layer loops instead of the idle, or -1. */
	public final int walkAnimationId;
	/**
	 * Idle animation start offset, 0..99 percent of the loop: the recipe's tuned {@code startPct} plus the
	 * layer's own, wrapped ({@link LayerBuilder#startPercent}). A half-cycle overlay adds 50 to this.
	 */
	public final int startPct;
	/**
	 * Client ticks from one play of a ONE-SHOT effect to the next ({@code BeamLayer.repeatSeconds} in cycles,
	 * {@link LayerBuilder#repeatCycles}), or 0 — meaning play once, then deactivate — for a looping recipe and
	 * for a one-shot the user left on "Once". {@code LayerController.animate} takes it as its repeat.
	 */
	public final int repeatCycles;

	BuiltLayer(Model model, int orientation, int animationId, int walkAnimationId, int startPct, int repeatCycles) {
		this.model = model;
		this.orientation = orientation;
		this.animationId = animationId;
		this.walkAnimationId = walkAnimationId;
		this.startPct = startPct;
		this.repeatCycles = repeatCycles;
	}
}
