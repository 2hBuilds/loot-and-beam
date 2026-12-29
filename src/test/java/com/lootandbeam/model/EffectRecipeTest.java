package com.lootandbeam.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

/**
 * {@link EffectRecipe}: the optional walk animation an orbiting layer loops, the animation's ground dip, the
 * mini scale a creature trio is seeded at, and {@link EffectRecipe#isOneShot()} — the one question the repeat
 * asks of a recipe.
 */
public class EffectRecipeTest
{
	@Test
	public void miniScaleDefaultsToFullSizeAndIsSetAndClampedByTheBuilder()
	{
		assertEquals("unmeasured = the recipe's own size", 100, EffectRecipe.model(1).build().miniScalePct);
		assertEquals(100, EffectRecipe.npc(2).animation(27).build().miniScalePct);
		final EffectRecipe r = EffectRecipe.npc(2).animation(27).walk(21).mini(12).build();
		assertEquals(12, r.miniScalePct);
		assertEquals("the mini scale is not the recipe's base scale", 128, r.baseScaleY);
		assertEquals("nor its walk", 21, r.walkAnimationId);
		assertEquals("clamped to what a layer's scale may hold", 5, EffectRecipe.model(1).mini(0).build().miniScalePct);
		assertEquals(1000, EffectRecipe.model(1).mini(5000).build().miniScalePct);
		assertEquals("mini(100) clears it again", 100, EffectRecipe.model(1).mini(35).mini(100).build().miniScalePct);
	}

	@Test
	public void walkAnimationDefaultsToNone()
	{
		assertEquals(-1, EffectRecipe.model(1).build().walkAnimationId);
		assertEquals(-1, EffectRecipe.npc(2).animation(808).build().walkAnimationId);
		assertEquals(-1, EffectRecipe.droppedItem().build().walkAnimationId);
	}

	@Test
	public void builderSetsTheWalkAnimation()
	{
		final EffectRecipe r = EffectRecipe.npc(2).animation(808).walk(819).build();
		assertEquals(819, r.walkAnimationId);
		assertEquals("the idle is untouched", 808, r.animationId);
		assertEquals(-1, r.entranceAnimationId);
		assertEquals(-1, r.exitAnimationId);
		assertTrue(r.loop);
	}

	@Test
	public void walkSitsBesideTheOtherAnimations()
	{
		final EffectRecipe r = EffectRecipe.model(1).entrance(1).exit(2).walk(3).animation(4).loop(false).build();
		assertEquals(1, r.entranceAnimationId);
		assertEquals(2, r.exitAnimationId);
		assertEquals(3, r.walkAnimationId);
		assertEquals(4, r.animationId);
		assertEquals("walk(-1) clears it again", -1, EffectRecipe.model(1).walk(3).walk(-1).build().walkAnimationId);
	}

	/**
	 * {@link EffectRecipe#centreOnly}: the flag that keeps a mesh too small to shrink off the ring altogether
	 * (campaign ORBIT 5). Off unless a lab verdict turns it on.
	 */
	@Test
	public void centreOnlyDefaultsToOffAndIsSetByTheBuilder()
	{
		assertFalse("anything may ride the ring until the lab says otherwise",
			EffectRecipe.model(1).build().centreOnly);
		assertFalse(EffectRecipe.npc(2).animation(27).mini(25).build().centreOnly);
		assertTrue(EffectRecipe.npc(2).animation(27).centreOnly().build().centreOnly);
		assertTrue(EffectRecipe.npc(2).centreOnly(true).build().centreOnly);
		assertFalse("centreOnly(false) clears it again",
			EffectRecipe.npc(2).centreOnly().centreOnly(false).build().centreOnly);
		final EffectRecipe r = EffectRecipe.npc(2).animation(27).mini(100).centreOnly().build();
		assertTrue(r.centreOnly);
		assertEquals("the flag is not the size", 100, r.miniScalePct);
		assertEquals(-1, r.walkAnimationId);
	}

	/**
	 * {@link EffectRecipe#defaultLift}: the lift a fresh layer starts at, for the meshes whose idle bakes in a
	 * hover the ring has to undo. Signed - the snakeling's is negative.
	 */
	@Test
	public void defaultLiftDefaultsToTheGroundAndIsSetByTheBuilder()
	{
		assertEquals("on the ground unless measured otherwise", 0, EffectRecipe.model(1).build().defaultLift);
		assertEquals(0, EffectRecipe.npc(2).animation(27).build().defaultLift);
		assertEquals(4, EffectRecipe.npc(2).animation(27).lift(4).build().defaultLift);
		assertEquals("a hovering idle needs pulling down", -20, EffectRecipe.npc(2).lift(-20).build().defaultLift);
		assertEquals("lift(0) clears it again", 0, EffectRecipe.model(1).lift(24).lift(0).build().defaultLift);
		final EffectRecipe r = EffectRecipe.npc(2).animation(27).dip(16).lift(10).mini(25).build();
		assertEquals("the lift is a placement, not the animation's dip", 16, r.groundDip);
		assertEquals(10, r.defaultLift);
		assertEquals(25, r.miniScalePct);
	}

	@Test
	public void groundDipDefaultsToNoneAndIsSetByTheBuilder()
	{
		assertEquals("an animation that never sinks is the default", 0, EffectRecipe.model(1).build().groundDip);
		assertEquals(0, EffectRecipe.npc(2).animation(27).build().groundDip);
		final EffectRecipe r = EffectRecipe.npc(2).animation(27).walk(21).dip(16).build();
		assertEquals(16, r.groundDip);
		assertEquals("the dip is not one of the animation ids", 27, r.animationId);
		assertEquals(21, r.walkAnimationId);
		assertEquals("dip(0) clears it again", 0, EffectRecipe.model(1).dip(16).dip(0).build().groundDip);
	}

	/**
	 * {@link EffectRecipe#isOneShot()}: the one question the repeat asks (2026-09-08). It is {@code loop} read
	 * the other way round and nothing else - an entrance or an exit animation does not make a looping idle a
	 * one-shot, and a one-shot with neither is still one.
	 */
	@Test
	public void isOneShotIsTheLoopFlagReadTheOtherWayRound()
	{
		assertFalse("a recipe loops unless it says otherwise", EffectRecipe.model(1).build().isOneShot());
		assertTrue(EffectRecipe.model(1).animation(9260).loop(false).build().isOneShot());
		assertFalse("loop(true) clears it again",
			EffectRecipe.model(1).loop(false).loop(true).build().isOneShot());
		assertFalse("a rise -> hold -> lower chain loops its hold",
			EffectRecipe.model(1).animation(2).entrance(1).exit(3).build().isOneShot());
		assertTrue("and an entrance in front of a one-shot leaves it one",
			EffectRecipe.model(1).animation(2).entrance(1).loop(false).build().isOneShot());
		final EffectRecipe r = EffectRecipe.npc(2).animation(27).walk(21).loop(false).build();
		assertTrue(r.isOneShot());
		assertFalse("and it is exactly !loop", r.loop);
	}
}
