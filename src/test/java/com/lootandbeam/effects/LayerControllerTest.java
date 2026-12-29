package com.lootandbeam.effects;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.lootandbeam.model.BeamLayer;
import java.util.LinkedHashSet;
import java.util.Set;
import net.runelite.api.Animation;
import net.runelite.api.AnimationController;
import net.runelite.api.Model;
import net.runelite.api.Perspective;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import org.junit.Test;
import org.mockito.InOrder;

/**
 * {@link LayerController} against a mocked client: placement sets z from the tile height and re-registers
 * across world views (the two things the base controller does not do), tick drives spin/bob, and the
 * entrance→idle handoff and one-shot despawn go through {@code clientThread.invokeLater} rather than
 * happening inside {@code onFinished}. The orbit section: the circle, its bound, its direction, its phase
 * (two layers half a lap apart), the heading as orientation with the layer's faceOffset and NOT the recipe's
 * rotation, a parked orbit standing still off the tile centre, the ground height re-read per tick, and the
 * walk cycle standing in for the idle. The ring section pins the two measured rings (the pile ring keeps a
 * rider's footprint inside the tile, the wide ring keeps it off the centre and on a neighbour). The clock
 * section pins the SHARED ORBIT CLOCK: the angle comes from {@code client.getGameCycle() - epoch}, so copies
 * registered on different ticks, or one the client stopped ticking for a while, keep their spacing.
 */
public class LayerControllerTest
{
	private final MockScene scene = new MockScene();
	private final Model base = mock(Model.class);
	/** The client's game cycle - the shared orbit clock every controller reads. Advanced by {@link #advance}. */
	private int cycle;

	public LayerControllerTest()
	{
		when(scene.client.getGameCycle()).thenAnswer(inv -> cycle);
	}

	/**
	 * One client tick for the orbit clock AND the given controllers - what the client does every frame for
	 * the objects it draws. A controller left out is one the client is not ticking (refused, or not registered).
	 */
	private void advance(int ticks, LayerController... controllers)
	{
		cycle += ticks;
		for (LayerController c : controllers)
		{
			c.tick(ticks);
		}
	}

	/** An orbiter on the shipped limit and a given epoch: what {@code ActiveBeam} builds. */
	private LayerController epochOrbiter(int radius, int speed, int phase, long epoch)
	{
		return new LayerController(scene.client, scene.clientThread, base, 0, 0, 0, 0, 50, radius, speed, phase,
			false, epoch);
	}

	private LayerController controller(int orientation, int spin, int bobAmp, int bobPeriod)
	{
		return new LayerController(scene.client, scene.clientThread, base, orientation, 0, spin, bobAmp,
			bobPeriod, 0, 0, 0, false, 0L);
	}

	private static LocalPoint centre(int sx, int sy, int worldView)
	{
		return new LocalPoint(sx * 128 + 64, sy * 128 + 64, worldView);
	}

	@Test
	public void placeSetsPositionLevelWorldViewAndTileHeight()
	{
		scene.addWorldView(3, -240);
		final LayerController c = controller(512, 0, 0, 50);
		final LocalPoint lp = centre(10, 20, 3);
		c.place(lp, 1);
		assertEquals(lp.getX(), c.getX());
		assertEquals(lp.getY(), c.getY());
		assertEquals(1, c.getLevel());
		assertEquals(3, c.worldViewId());
		assertEquals("z must be the tile height, not the base class's 0", -240, c.getZ());
		assertEquals(-240, c.getBaseZ());
		assertEquals(512, c.getOrientation());
		assertFalse("placing does not register", c.isActive());
	}

	@Test
	public void orientationIsMaskedIntoRange()
	{
		assertEquals(2047 & 5000, controller(5000, 0, 0, 50).getOrientation());
		assertEquals(2047 & -1, controller(-1, 0, 0, 50).getOrientation());
	}

	@Test
	public void activateRegistersAndDeactivateRemoves()
	{
		scene.addWorldView(0, 0);
		final LayerController c = controller(0, 0, 0, 50);
		c.place(centre(1, 1, 0), 0);
		c.activate();
		assertTrue(c.isActive());
		assertTrue(scene.registered.contains(c));
		c.deactivate();
		assertFalse(c.isActive());
		assertTrue(scene.registered.isEmpty());
	}

	@Test
	public void movingToAnotherWorldViewWhileActiveReRegisters()
	{
		scene.addWorldView(3, -240);
		scene.addWorldView(7, 100);
		final LayerController c = controller(0, 0, 0, 50);
		c.place(centre(5, 5, 3), 0);
		c.activate();
		c.place(centre(6, 6, 7), 0);

		final InOrder order = inOrder(scene.client);
		order.verify(scene.client).removeRuneLiteObject(c);
		order.verify(scene.client).registerRuneLiteObject(c);
		verify(scene.client, times(2)).registerRuneLiteObject(c);
		assertTrue(c.isActive());
		assertEquals(7, c.worldViewId());
		assertEquals("z follows the new world view's heights", 100, c.getZ());
	}

	@Test
	public void movingWithinTheSameWorldViewDoesNotReRegister()
	{
		scene.addWorldView(3, -240);
		final LayerController c = controller(0, 0, 0, 50);
		c.place(centre(5, 5, 3), 0);
		c.activate();
		c.place(centre(6, 6, 3), 0);
		verify(scene.client, times(1)).registerRuneLiteObject(c);
		verify(scene.client, never()).removeRuneLiteObject(c);
	}

	@Test
	public void placeWhileInactiveNeverRegisters()
	{
		scene.addWorldView(3, 0);
		scene.addWorldView(7, 0);
		final LayerController c = controller(0, 0, 0, 50);
		c.place(centre(5, 5, 3), 0);
		c.place(centre(5, 5, 7), 0);
		verify(scene.client, never()).registerRuneLiteObject(any());
	}

	@Test
	public void tickSpinsAndBobsAroundTheTileHeight()
	{
		scene.addWorldView(0, -240);
		final LayerController c = controller(100, 8, 40, 40);
		c.place(centre(2, 2, 0), 0);
		c.tick(10);
		assertEquals(10, c.getTicks());
		assertEquals(180, c.getOrientation());
		assertEquals("bob up = smaller z", -280, c.getZ());
		c.tick(10);
		assertEquals(260, c.getOrientation());
		assertEquals(-240, c.getZ());
		c.tick(10);
		assertEquals("bob down = larger z", -200, c.getZ());
		assertEquals("base z is untouched by the bob", -240, c.getBaseZ());
	}

	@Test
	public void staticLayerLeavesOrientationAndZAlone()
	{
		scene.addWorldView(0, -240);
		final LayerController c = controller(100, 0, 0, 50);
		c.place(centre(2, 2, 0), 0);
		c.tick(37);
		assertEquals(100, c.getOrientation());
		assertEquals(-240, c.getZ());
	}

	@Test
	public void placeKeepsTheBobPhase()
	{
		scene.addWorldView(0, -240);
		final LayerController c = controller(0, 0, 40, 40);
		c.tick(10);
		c.place(centre(2, 2, 0), 0);
		assertEquals(-280, c.getZ());
	}

	@Test
	public void staticLayerReturnsTheBaseModelWithoutAnimating()
	{
		final LayerController c = controller(0, 0, 0, 50);
		assertNull(c.getAnimationController());
		assertSame(base, c.getModel());
		c.animate(-1, -1, -1, true, 0, 0);
		assertNull(c.getAnimationController());
		assertSame(base, c.getModel());
		c.tick(5);
		verify(scene.client, never()).applyTransformations(any(), any(), anyInt(), any(), anyInt());
	}

	@Test
	public void idleAnimationSeeksToTheStartPercent()
	{
		final Animation idle = maya(9260, 20);
		final LayerController c = controller(0, 0, 0, 50);
		c.animate(-1, 9260, -1, true, 50, 0);
		final AnimationController ac = c.getAnimationController();
		assertNotNull(ac);
		assertSame(idle, ac.getAnimation());
		assertEquals(10, ac.getFrame());
	}

	@Test
	public void getModelAnimatesTheBaseWhenAnAnimationIsInstalled()
	{
		maya(9260, 20);
		final Model scratch = mock(Model.class);
		when(scene.client.applyTransformations(any(), any(), anyInt(), any(), anyInt())).thenReturn(scratch);
		final LayerController c = controller(0, 0, 0, 50);
		c.animate(-1, 9260, -1, true, 0, 0);
		assertSame(scratch, c.getModel());
	}

	@Test
	public void loopingIdleLoops()
	{
		final Animation idle = maya(9260, 5);
		final LayerController c = controller(0, 0, 0, 50);
		c.animate(-1, 9260, -1, true, 0, 0);
		final AnimationController ac = c.getAnimationController();
		c.tick(5);
		assertSame("loop() keeps the animation", idle, ac.getAnimation());
		assertEquals(0, ac.getFrame());
		assertTrue("nothing was deferred", scene.queued.isEmpty());
	}

	@Test
	public void entranceHandsOffToIdleOnlyThroughInvokeLater()
	{
		final Animation entrance = maya(10604, 5);
		final Animation idle = maya(9260, 20);
		final LayerController c = controller(0, 0, 0, 50);
		c.animate(10604, 9260, -1, true, 25, 0);
		final AnimationController ac = c.getAnimationController();
		assertSame(entrance, ac.getAnimation());

		c.tick(5); // entrance finishes inside this tick
		assertEquals("the handoff was deferred, not run inside onFinished", 1, scene.queued.size());
		assertNull("AnimationController nulls the finished animation until the handoff runs", ac.getAnimation());
		assertSame("meanwhile the base model shows", base, c.getModel());

		scene.tick();
		assertSame(idle, ac.getAnimation());
		assertEquals("the idle honours the start offset", 5, ac.getFrame());

		scene.tick();
		assertSame("a second run of the queue does nothing", idle, ac.getAnimation());
	}

	@Test
	public void missingEntranceAnimationGoesStraightToIdle()
	{
		final Animation idle = maya(9260, 20);
		when(scene.client.loadAnimation(10604)).thenReturn(null);
		final LayerController c = controller(0, 0, 0, 50);
		c.animate(10604, 9260, -1, true, 0, 0);
		assertSame(idle, c.getAnimationController().getAnimation());
	}

	@Test
	public void oneShotIdleDeactivatesThroughInvokeLater()
	{
		maya(9260, 5);
		scene.addWorldView(0, 0);
		final LayerController c = controller(0, 0, 0, 50);
		c.animate(-1, 9260, -1, false, 0, 0);
		c.place(centre(1, 1, 0), 0);
		c.activate();
		c.tick(5);
		assertTrue("still registered until the deferred removal runs", c.isActive());
		assertEquals(1, scene.queued.size());
		scene.tick();
		assertFalse(c.isActive());
	}

	@Test
	public void exitPlaysTheExitAnimationThenDeactivatesThroughInvokeLater()
	{
		maya(9260, 20);
		final Animation exitAnim = maya(10606, 5);
		scene.addWorldView(0, 0);
		final LayerController c = controller(0, 0, 0, 50);
		c.animate(-1, 9260, -1, true, 0, 0);
		c.setExitAnimationId(10606);
		c.place(centre(1, 1, 0), 0);
		c.activate();
		final int[] exited = {0};
		assertTrue(c.exit(() -> exited[0]++));
		assertTrue(c.isExiting());
		final AnimationController ac = c.getAnimationController();
		assertSame("the idle is replaced by the exit", exitAnim, ac.getAnimation());
		assertEquals("from its first frame", 0, ac.getFrame());

		c.tick(4);
		assertTrue(c.isActive());
		assertTrue(scene.queued.isEmpty());
		c.tick(1); // the exit finishes inside this tick
		assertTrue("still registered until the deferred removal runs", c.isActive());
		assertEquals("deactivate was deferred, not run inside onFinished", 1, scene.queued.size());
		assertEquals(0, exited[0]);

		scene.tick();
		assertFalse(c.isActive());
		assertFalse(c.isExiting());
		assertEquals(1, exited[0]);

		c.tick(LayerController.MAX_EXIT_TICKS); // far past the deadline: the fallback must not fire again
		scene.tick();
		assertEquals(1, exited[0]);
		verify(scene.client, times(1)).removeRuneLiteObject(c);
	}

	@Test
	public void exitWithoutAnExitAnimationDeactivatesAtOnce()
	{
		scene.addWorldView(0, 0);
		final LayerController c = controller(0, 0, 0, 50);
		c.place(centre(1, 1, 0), 0);
		c.activate();
		final int[] exited = {0};
		assertFalse(c.exit(() -> exited[0]++));
		assertFalse(c.isActive());
		assertFalse(c.isExiting());
		assertEquals("the callback is only for a deferred exit", 0, exited[0]);
		assertTrue(scene.queued.isEmpty());
	}

	@Test
	public void exitWhoseAnimationCannotLoadDeactivatesAtOnce()
	{
		when(scene.client.loadAnimation(10606)).thenReturn(null);
		scene.addWorldView(0, 0);
		final LayerController c = controller(0, 0, 0, 50);
		c.setExitAnimationId(10606);
		c.place(centre(1, 1, 0), 0);
		c.activate();
		assertFalse(c.exit(null));
		assertFalse(c.isActive());
		assertTrue(scene.queued.isEmpty());
	}

	@Test
	public void exitOnAStaticLayerInstallsAControllerForIt()
	{
		final Animation exitAnim = maya(10606, 5);
		final Model scratch = mock(Model.class);
		when(scene.client.applyTransformations(any(), any(), anyInt(), any(), anyInt())).thenReturn(scratch);
		scene.addWorldView(0, 0);
		final LayerController c = controller(0, 0, 0, 50);
		assertNull(c.getAnimationController());
		c.setExitAnimationId(10606);
		c.place(centre(1, 1, 0), 0);
		c.activate();
		assertTrue(c.exit(null));
		assertNotNull(c.getAnimationController());
		assertSame(exitAnim, c.getAnimationController().getAnimation());
		assertSame("the exit animates the base model", scratch, c.getModel());
	}

	@Test
	public void exitDeadlineCutsOffAnExitThatNeverFinishes()
	{
		final Animation exitAnim = maya(10606, 5);
		scene.addWorldView(0, 0);
		final LayerController c = controller(0, 0, 0, 50);
		c.setExitAnimationId(10606);
		c.place(centre(1, 1, 0), 0);
		c.activate();
		final int[] exited = {0};
		assertTrue(c.exit(() -> exited[0]++));
		final AnimationController ac = c.getAnimationController();
		// The B3 failure mode: something re-arms the finished exit to loop, so our onFinished never runs.
		ac.setOnFinished(AnimationController::loop);

		for (int t = 1; t < LayerController.MIN_EXIT_TICKS; t++)
		{
			c.tick(1);
		}
		assertSame("the exit is looping", exitAnim, ac.getAnimation());
		assertTrue(c.isActive());
		assertTrue("nothing queued before the deadline", scene.queued.isEmpty());

		c.tick(1); // the deadline (2 x 5 ticks, floored at MIN_EXIT_TICKS) is reached
		assertEquals("the fallback is deferred through invokeLater like the normal path", 1, scene.queued.size());
		assertTrue(c.isActive());
		scene.tick();
		assertFalse(c.isActive());
		assertFalse(c.isExiting());
		assertEquals(1, exited[0]);

		c.tick(1);
		assertTrue("the deadline fires once", scene.queued.isEmpty());
	}

	@Test
	public void exitWinsOverAnEntranceHandoffStillQueued()
	{
		maya(10604, 5);
		maya(9260, 20);
		final Animation exitAnim = maya(10606, 5);
		scene.addWorldView(0, 0);
		final LayerController c = controller(0, 0, 0, 50);
		c.animate(10604, 9260, -1, true, 0, 0);
		c.setExitAnimationId(10606);
		c.place(centre(1, 1, 0), 0);
		c.activate();
		c.tick(5); // the entrance finishes: the idle handoff is queued
		assertEquals(1, scene.queued.size());

		assertTrue(c.exit(null));
		final AnimationController ac = c.getAnimationController();
		assertSame(exitAnim, ac.getAnimation());
		scene.tick(); // the stale handoff runs...
		assertSame("...and must not swap the exit for the idle", exitAnim, ac.getAnimation());
	}

	@Test
	public void classicExitAnimationFinishesByItsFrameLengths()
	{
		final Animation classic = mock(Animation.class);
		when(classic.getId()).thenReturn(10606);
		when(classic.isMayaAnim()).thenReturn(false);
		when(classic.getFrameLengths()).thenReturn(new int[]{2, 2});
		when(scene.client.loadAnimation(10606)).thenReturn(classic);
		scene.addWorldView(0, 0);
		final LayerController c = controller(0, 0, 0, 50);
		c.setExitAnimationId(10606);
		c.place(centre(1, 1, 0), 0);
		c.activate();
		assertTrue(c.exit(null));
		c.tick(3); // 3 > 2: frame 1 with one tick elapsed
		assertTrue(scene.queued.isEmpty());
		c.tick(2); // 3 > 2 again: past the last frame, onFinished fires
		assertEquals(1, scene.queued.size());
		scene.tick();
		assertFalse(c.isActive());
	}

	@Test
	public void exitIsOnlyHonouredOnce()
	{
		maya(10606, 5);
		scene.addWorldView(0, 0);
		final LayerController c = controller(0, 0, 0, 50);
		c.setExitAnimationId(10606);
		c.place(centre(1, 1, 0), 0);
		c.activate();
		assertTrue(c.exit(null));
		assertFalse("a second call does nothing", c.exit(null));
		assertTrue(c.isActive());
		assertTrue(c.isExiting());
	}

	@Test
	public void animationLengthBranchesOnMayaBeforeTouchingFrameLengths()
	{
		assertEquals(37, LayerController.animationLength(maya(1, 37)));
		final Animation classic = mock(Animation.class);
		when(classic.getFrameLengths()).thenReturn(new int[]{3, 4, 5});
		assertEquals(12, LayerController.animationLength(classic));
		assertEquals("no frame lengths = unknown", 0, LayerController.animationLength(mock(Animation.class)));
	}

	@Test
	public void exitOnALayerAOneShotIdleAlreadyRemovedIsANoOp()
	{
		maya(9260, 5);
		maya(10606, 5);
		scene.addWorldView(0, 0);
		final LayerController c = controller(0, 0, 0, 50);
		c.animate(-1, 9260, -1, false, 0, 0);
		c.setExitAnimationId(10606);
		c.place(centre(1, 1, 0), 0);
		c.activate();
		c.tick(5); // the one-shot finishes...
		scene.tick(); // ...and its deferred deactivate runs
		assertFalse(c.isActive());

		final int[] exited = {0};
		assertFalse("nothing registered to play an exit on", c.exit(() -> exited[0]++));
		assertFalse(c.isExiting());
		assertTrue("nothing deferred", scene.queued.isEmpty());
		assertEquals(0, exited[0]);
		verify(scene.client, never()).loadAnimation(10606);
		verify(scene.client, times(1)).removeRuneLiteObject(c);
		assertFalse("terminal: a later call is still a no-op", c.exit(() -> exited[0]++));
		assertEquals(0, exited[0]);
	}

	@Test
	public void exitBetweenAOneShotFinishAndItsDeferredDeactivateKeepsTheLayerForTheExit()
	{
		maya(9260, 5);
		final Animation exitAnim = maya(10606, 5);
		scene.addWorldView(0, 0);
		final LayerController c = controller(0, 0, 0, 50);
		c.animate(-1, 9260, -1, false, 0, 0);
		c.setExitAnimationId(10606);
		c.place(centre(1, 1, 0), 0);
		c.activate();
		c.tick(5); // the one-shot finishes: its deactivate is queued, not run
		assertEquals(1, scene.queued.size());
		assertTrue(c.isActive());

		final int[] exited = {0};
		assertTrue(c.exit(() -> exited[0]++));
		final AnimationController ac = c.getAnimationController();
		assertSame(exitAnim, ac.getAnimation());
		scene.tick(); // the stale one-shot deactivate runs...
		assertTrue("...and must leave the exiting layer on the scene", c.isActive());
		assertTrue(c.isExiting());
		assertEquals(0, exited[0]);

		c.tick(5); // the exit finishes
		assertEquals(1, scene.queued.size());
		scene.tick();
		assertFalse(c.isActive());
		assertFalse(c.isExiting());
		assertEquals(1, exited[0]);
		verify(scene.client, times(1)).removeRuneLiteObject(c);

		c.tick(LayerController.MAX_EXIT_TICKS); // far past the deadline: nothing fires twice
		scene.tick();
		assertEquals(1, exited[0]);
		verify(scene.client, times(1)).removeRuneLiteObject(c);
	}

	// ---------------------------------------------------------------- orbit

	/** An orbiting layer with no spin and no bob, starting at the circle's south point. */
	private LayerController orbiter(int orientation, int radius, int speed, boolean walk)
	{
		return orbiter(orientation, radius, speed, 0, walk);
	}

	/**
	 * An orbiting layer with no spin and no bob. The recipe contributes no rotation here, so the layer's
	 * faceOffset IS its base orientation — {@link #theRecipeRotationNeverTurnsAMovingLayer} is the test that
	 * pulls the two apart.
	 */
	private LayerController orbiter(int orientation, int radius, int speed, int phase, boolean walk)
	{
		return new LayerController(scene.client, scene.clientThread, base, orientation, orientation, 0, 0, 50,
			radius, speed, phase, walk, 0L);
	}

	/** Where a layer {@code angle} JAU along a circle of {@code radius} should be, from the real trig. */
	private static int[] expectedOffset(int radius, int angle)
	{
		final double a = (angle & 2047) * Perspective.UNIT;
		return new int[]{(int) Math.round(-radius * Math.sin(a)), (int) Math.round(-radius * Math.cos(a))};
	}

	private static void assertNear(String what, int expected, int actual, int tolerance)
	{
		assertTrue(what + ": expected " + expected + " +/- " + tolerance + ", got " + actual,
			Math.abs(expected - actual) <= tolerance);
	}

	private static void assertOnCircle(String what, LocalPoint centre, int radius, int angle, LayerController c)
	{
		final int[] o = expectedOffset(radius, angle);
		assertNear(what + " x", centre.getX() + o[0], c.getX(), 2);
		assertNear(what + " y", centre.getY() + o[1], c.getY(), 2);
	}

	@Test
	public void orbitMovesAlongACircleOfTheGivenRadiusEveryTick()
	{
		scene.addWorldView(0, -240);
		final LocalPoint lp = centre(10, 20, 0);
		final LayerController c = orbiter(0, 40, 8, false);
		c.place(lp, 0);
		assertEquals("the circle starts due south of the centre", lp.getX(), c.getX());
		assertEquals(lp.getY() - 40, c.getY());
		assertEquals(0, c.getLevel());
		assertEquals(0, c.worldViewId());
		assertEquals(-240, c.getZ());

		int angle = 0;
		for (int t = 1; t <= 300; t++)
		{
			advance(1, c);
			angle += 8;
			assertOnCircle("tick " + t, lp, 40, angle, c);
		}
		advance(3, c); // several client ticks in one frame advance the arc by all of them
		angle += 24;
		assertOnCircle("a 3-tick frame", lp, 40, angle, c);

		// A layer spawned now takes the current cycle as its epoch (what ActiveBeam does), so it starts at its phase.
		final LayerController quarters = epochOrbiter(40, 8, 0, cycle);
		quarters.place(lp, 0);
		assertEquals(lp.getY() - 40, quarters.getY());
		advance(64, quarters);
		assertOnCircle("a quarter lap: west", lp, 40, 512, quarters);
		assertNear("west", lp.getX() - 40, quarters.getX(), 2);
		advance(64, quarters);
		assertOnCircle("half a lap: north", lp, 40, 1024, quarters);
		assertNear("north", lp.getY() + 40, quarters.getY(), 2);
		advance(64, quarters);
		assertOnCircle("three quarters: east", lp, 40, 1536, quarters);
		assertNear("east", lp.getX() + 40, quarters.getX(), 2);
		advance(64, quarters);
		assertEquals("a full lap: back at the start", lp.getX(), quarters.getX());
		assertEquals(lp.getY() - 40, quarters.getY());
	}

	/**
	 * The pile ring (40) with the rider draw radius (20): the footprint the client charges, (x +/- 20) >> 7 on
	 * both axes, never leaves the centre tile at any angle - so a rider on it costs the drop tile one slot and
	 * no neighbour anything, and can never blink (report 2026-09-04, ORBIT 1).
	 */
	@Test
	public void thePileRingKeepsARidersFootprintInsideTheTile()
	{
		scene.addWorldView(0, 0);
		final LocalPoint lp = centre(3, 4, 0);
		final int r = BeamLayer.RIDER_RADIUS;
		for (int speed : new int[]{1, 7, -13})
		{
			final LayerController c = orbiter(0, BeamLayer.DEFAULT_RING_RADIUS, speed, false);
			c.place(lp, 0);
			for (int t = 0; t <= 2048; t++)
			{
				assertEquals("speed " + speed + " tick " + t + " west edge", lp.getSceneX(), (c.getX() - r) >> 7);
				assertEquals("speed " + speed + " tick " + t + " east edge", lp.getSceneX(), (c.getX() + r) >> 7);
				assertEquals("speed " + speed + " tick " + t + " south edge", lp.getSceneY(), (c.getY() - r) >> 7);
				assertEquals("speed " + speed + " tick " + t + " north edge", lp.getSceneY(), (c.getY() + r) >> 7);
				assertEquals("same world view throughout", 0, c.getWorldView());
				advance(1, c);
			}
		}
	}

	/**
	 * The wide ring (128) with the rider draw radius (20): the footprint never touches the centre tile (that
	 * needs |dx| < 64 + r AND |dy| < 64 + r; on the worst diagonal 128 / sqrt 2 = 90 > 84), and the rider
	 * stands on one of the eight neighbours at every angle, visiting all eight over a lap - never blinking, and
	 * never costing the drop tile a slot.
	 */
	@Test
	public void theWideRingKeepsARiderOffTheCentreTileAndOnANeighbour()
	{
		scene.addWorldView(0, 0);
		final LocalPoint lp = centre(10, 20, 0);
		final LayerController c = orbiter(0, 128, 1, false);
		assertEquals(128, c.getOrbitRadius());
		c.place(lp, 0);
		final Set<String> tiles = new LinkedHashSet<>();
		final int r = BeamLayer.RIDER_RADIUS;
		for (int t = 0; t <= 2048; t++)
		{
			final int dx = c.getX() - lp.getX();
			final int dy = c.getY() - lp.getY();
			assertTrue("tick " + t + ": (" + dx + "," + dy + ") would put the centre tile in the footprint",
				Math.abs(dx) >= 64 + r || Math.abs(dy) >= 64 + r);
			final LocalPoint at = c.getLocation();
			final int away = Math.max(Math.abs(at.getSceneX() - lp.getSceneX()), Math.abs(at.getSceneY() - lp.getSceneY()));
			assertEquals("tick " + t + ": on a neighbour, never the centre, never further", 1, away);
			tiles.add(at.getSceneX() + "," + at.getSceneY());
			assertEquals("same world view throughout", 0, c.getWorldView());
			advance(1, c);
		}
		assertEquals("a lap visits all eight neighbours", 8, tiles.size());
	}

	@Test
	public void orbitRadiusIsClampedToTheWidestRing()
	{
		scene.addWorldView(0, 0);
		final LayerController big = orbiter(0, 900, 8, false);
		assertEquals(LayerController.MAX_ORBIT_RADIUS, big.getOrbitRadius());
		final LocalPoint lp = centre(3, 4, 0);
		big.place(lp, 0);
		assertEquals(lp.getY() - LayerController.MAX_ORBIT_RADIUS, big.getY());
		assertEquals("a negative radius is no orbit", 0, orbiter(0, -5, 8, false).getOrbitRadius());
		assertEquals(512, LayerController.MAX_ORBIT_RADIUS);
		assertEquals("the saved layer's bound is the same number", BeamLayer.MAX_ORBIT_RADIUS, LayerController.MAX_ORBIT_RADIUS);
	}

	// ---------------------------------------------------------------- the shared orbit clock

	/**
	 * Three riders a third of a lap apart, registered on three different ticks (the second seven ticks late,
	 * the third thirty more), are still exactly a third of a lap apart at every tick after: the angle is
	 * {@code phase + speed * (cycle - epoch)}, never this object's own tick count (report defect 1).
	 */
	@Test
	public void copiesRegisteredOnDifferentTicksStayEvenlySpacedOnTheSharedClock()
	{
		scene.addWorldView(0, 0);
		final LocalPoint lp = centre(10, 20, 0);
		cycle = 1000;
		final long epoch = cycle;
		final LayerController a = epochOrbiter(40, 8, 0, epoch);
		a.place(lp, 0);
		advance(7, a);
		final LayerController b = epochOrbiter(40, 8, 682, epoch);
		b.place(lp, 0);
		assertOnCircle("b arrives seven ticks late but on its spoke", lp, 40, 682 + 8 * 7, b);
		advance(30, a, b);
		final LayerController c = epochOrbiter(40, 8, 1365, epoch);
		c.place(lp, 0);
		for (int t = 0; t < 300; t++)
		{
			final int elapsed = cycle - 1000;
			assertOnCircle("tick " + t + " a", lp, 40, 8 * elapsed, a);
			assertOnCircle("tick " + t + " b", lp, 40, 682 + 8 * elapsed, b);
			assertOnCircle("tick " + t + " c", lp, 40, 1365 + 8 * elapsed, c);
			assertEquals("tick " + t + " b heading", (a.getOrientation() + 682) & 2047, b.getOrientation());
			assertEquals("tick " + t + " c heading", (a.getOrientation() + 1365) & 2047, c.getOrientation());
			advance(1, a, b, c);
		}
		assertEquals(37 + 300, a.getTicks());
		assertEquals("the per-object tick counts differ - only the walk clock uses them", 30 + 300, b.getTicks());
		assertEquals(300, c.getTicks());
	}

	/**
	 * A rider the client stopped ticking for a while (refused for want of a slot, or re-registered) comes back
	 * on its own spoke the moment it is ticked again - not where it left off.
	 */
	@Test
	public void aCopyThatMissedTicksReturnsOnItsSpoke()
	{
		scene.addWorldView(0, 0);
		final LocalPoint lp = centre(10, 20, 0);
		final LayerController south = epochOrbiter(40, 8, 0, 0);
		final LayerController north = epochOrbiter(40, 8, 1024, 0);
		south.place(lp, 0);
		north.place(lp, 0);
		advance(10, south, north);
		// The north copy is refused for 50 ticks: the client never ticks it, the south one carries on.
		advance(50, south);
		assertOnCircle("south", lp, 40, 8 * 60, south);
		assertOnCircle("north, untouched for 50 ticks, is where it was left", lp, 40, 1024 + 8 * 10, north);
		// One tick later it is drawn again: straight back onto the opposite spoke.
		advance(1, south, north);
		assertOnCircle("south", lp, 40, 8 * 61, south);
		assertOnCircle("north, back on its spoke", lp, 40, 1024 + 8 * 61, north);
		assertNear("x mirrored", lp.getX() - (south.getX() - lp.getX()), north.getX(), 1);
		assertNear("y mirrored", lp.getY() - (south.getY() - lp.getY()), north.getY(), 1);
		assertEquals((south.getOrientation() + 1024) & 2047, north.getOrientation());
		// A re-place (a world-view re-registration goes through place) keeps the spoke too.
		north.place(lp, 0);
		assertOnCircle("after a re-place", lp, 40, 1024 + 8 * 61, north);
		assertEquals("the per-object tick count is what it is: it drives the walk, not the orbit", 11, north.getTicks());
	}

	/** The epoch is the clock's zero: at its epoch a layer is at its phase; the shipped 7/12/13-arg constructors use 0. */
	@Test
	public void theEpochIsTheClocksZeroAndTheOtherConstructorsUseZero()
	{
		scene.addWorldView(0, 0);
		final LocalPoint lp = centre(3, 3, 0);
		cycle = 1000;
		final LayerController fresh = epochOrbiter(40, 8, 0, 1000);
		assertEquals(1000L, fresh.getEpoch());
		assertEquals("built at its epoch: the heading at the circle's start", 512, fresh.getOrientation());
		fresh.place(lp, 0);
		assertEquals("at its epoch the layer is at its phase: due south", lp.getY() - 40, fresh.getY());
		advance(64, fresh);
		assertEquals("a quarter lap later", lp.getX() - 40, fresh.getX());
		assertEquals(lp.getY(), fresh.getY());

		final LayerController absolute = orbiter(0, 40, 8, false);
		assertEquals("the 12-arg constructor is on the absolute clock", 0L, absolute.getEpoch());
		absolute.place(lp, 0);
		assertOnCircle("cycle 1064 on epoch 0", lp, 40, 8 * 1064, absolute);
		assertEquals(0L, controller(0, 0, 0, 50).getEpoch());
		assertEquals(0L, orbiter(0, 40, 8, false).getEpoch());
		assertEquals("a clock read before the epoch wraps the other way", 2024, LayerController.orbitAngle(0, 8, -3L));
		assertEquals("and a huge elapsed count does not overflow", (int) ((8L * 30_000_000_000L) & 2047),
			LayerController.orbitAngle(0, 8, 30_000_000_000L));
	}

	// ---------------------------------------------------------------- the radius clamp

	/** No saved beam can ever be handed a circle beyond the widest ring. */
	@Test
	public void theOrbitIsClampedToTheWidestRing()
	{
		assertEquals(512, LayerController.MAX_ORBIT_RADIUS);
		assertEquals(512, orbiter(0, 999, 8, false).getOrbitRadius());
		assertEquals(512, orbiter(0, 513, 8, false).getOrbitRadius());
		assertEquals("a ring between the old two is drawn where it is saved", 300, orbiter(0, 300, 8, false).getOrbitRadius());
		assertEquals("under the limit is untouched (the controller clamps; BeamLayer is what snaps)", 61,
			orbiter(0, 61, 8, false).getOrbitRadius());
		assertEquals(0, orbiter(0, -5, 8, false).getOrbitRadius());
		assertEquals(0, controller(0, 0, 0, 50).getOrbitRadius());
		assertEquals(512, epochOrbiter(999, 8, 0, 5).getOrbitRadius());
	}

	/**
	 * A circle wider than the tile walks the layer onto its neighbours. It keeps moving with
	 * {@code setLocation} and never re-registers while it does: the world view is the same on every tile of
	 * the scene.
	 */
	@Test
	public void aWideOrbitLeavesTheTileWithoutReRegistering()
	{
		scene.addWorldView(0, 0);
		final LocalPoint lp = centre(10, 20, 0);
		final LayerController c = orbiter(0, 100, 8, false);
		c.place(lp, 0);
		c.activate();
		assertEquals("100 units south of a tile centre is the tile to the south", lp.getSceneY() - 1,
			c.getLocation().getSceneY());
		assertEquals(lp.getSceneX(), c.getLocation().getSceneX());

		final Set<String> tiles = new LinkedHashSet<>();
		for (int t = 0; t < 256; t++) // 256 ticks x 8 JAU = one full lap
		{
			final LocalPoint at = c.getLocation();
			tiles.add(at.getSceneX() + "," + at.getSceneY());
			assertOnCircle("tick " + t, lp, 100, 8 * t, c);
			assertEquals("the world view never changes", 0, c.getWorldView());
			advance(1, c);
		}
		assertTrue("a lap of radius 100 must cross tile boundaries, visited: " + tiles, tiles.size() >= 5);
		assertTrue(tiles.contains(lp.getSceneX() + "," + (lp.getSceneY() - 1)));
		assertTrue(tiles.contains((lp.getSceneX() - 1) + "," + lp.getSceneY()));
		assertTrue(tiles.contains(lp.getSceneX() + "," + (lp.getSceneY() + 1)));
		assertTrue(tiles.contains((lp.getSceneX() + 1) + "," + lp.getSceneY()));
		verify(scene.client, times(1)).registerRuneLiteObject(c);
		verify(scene.client, never()).removeRuneLiteObject(c);
		assertTrue(c.isActive());
	}

	@Test
	public void negativeSpeedOrbitsTheOtherWay()
	{
		scene.addWorldView(0, 0);
		final LocalPoint lp = centre(10, 20, 0);
		final LayerController forward = orbiter(0, 40, 8, false);
		final LayerController backward = orbiter(0, 40, -8, false);
		forward.place(lp, 0);
		backward.place(lp, 0);
		assertEquals("both start at the same point", forward.getX(), backward.getX());
		assertEquals(forward.getY(), backward.getY());
		assertEquals(-8, backward.getOrbitSpeed());

		advance(32, forward, backward);
		assertTrue("positive speed heads west first", forward.getX() < lp.getX());
		assertTrue("negative speed heads east first", backward.getX() > lp.getX());
		assertNear("mirror images in x", lp.getX() - forward.getX(), backward.getX() - lp.getX(), 1);
		assertEquals("same y", forward.getY(), backward.getY());
		assertOnCircle("forward at 256", lp, 40, 256, forward);
		assertOnCircle("backward at -256", lp, 40, -256, backward);

		advance(32, forward, backward);
		assertNear("west point", lp.getX() - 40, forward.getX(), 2);
		assertNear("east point", lp.getX() + 40, backward.getX(), 2);
	}

	@Test
	public void orbitingLayerFacesAlongItsDirectionOfTravel()
	{
		scene.addWorldView(0, 0);
		final LocalPoint lp = centre(10, 20, 0);
		final LayerController c = orbiter(0, 40, 8, false);
		assertEquals("before placing: the heading at the circle's start (west)", 512, c.getOrientation());
		c.place(lp, 0);
		assertEquals("south of the centre, heading west", 512, c.getOrientation());
		int x = c.getX();
		int y = c.getY();
		for (int step = 1; step <= 64; step++)
		{
			advance(8, c); // 64 JAU of arc, about 8 units of travel: well above the rounding of the positions
			final int o = c.getOrientation();
			assertEquals("step " + step, LayerController.orbitFacing(64 * step, 8, 0), o);
			// A model at orientation o faces (-sin o, -cos o); the move it just made must point that way.
			final double a = o * Perspective.UNIT;
			final int dx = c.getX() - x;
			final int dy = c.getY() - y;
			final double along = dx * -Math.sin(a) + dy * -Math.cos(a);
			final double across = dx * -Math.cos(a) + dy * Math.sin(a);
			assertTrue("step " + step + ": facing " + o + " but moved (" + dx + "," + dy + ")", along > 0);
			assertTrue("step " + step + ": the heading is the tangent, not off to one side", Math.abs(across) < along);
			x = c.getX();
			y = c.getY();
		}
		assertEquals("two laps later, the start heading again", 512, c.getOrientation());

		final LayerController backward = orbiter(0, 40, -8, false);
		backward.place(lp, 0);
		assertEquals("the other way round: heading east", 1536, backward.getOrientation());
		advance(8, backward);
		assertTrue(backward.getX() > lp.getX());
		assertEquals(LayerController.orbitFacing(-64, -8, 0), backward.getOrientation());
	}

	@Test
	public void orbitFacingWinsOverSpinAndKeepsTheFaceOffset()
	{
		scene.addWorldView(0, 0);
		final LayerController c = new LayerController(scene.client, scene.clientThread, base, 100, 100, 8, 0, 50,
			40, 8, 0, false, 0L);
		c.place(centre(1, 1, 0), 0);
		assertEquals("heading west plus the offset", 612, c.getOrientation());
		advance(10, c);
		assertEquals("the orbit heading with the offset, not the spin", (80 + 512 + 100) & 2047, c.getOrientation());
	}

	/**
	 * T3: the recipe's baseRotation (a spotanim's rotation, or a mesh that is authored facing the wrong way)
	 * is folded into the base orientation, and that must NOT turn a moving layer away from its heading — only
	 * the layer's own faceOffset may. Here the recipe adds 512 on top of a faceOffset of 100.
	 */
	@Test
	public void theRecipeRotationNeverTurnsAMovingLayer()
	{
		scene.addWorldView(0, 0);
		final LayerController c = new LayerController(scene.client, scene.clientThread, base, (512 + 100) & 2047,
			100, 0, 0, 50, 40, 8, 0, true, 0L);
		assertEquals("before placing: the tangent plus the faceOffset only", 612, c.getOrientation());
		c.place(centre(1, 1, 0), 0);
		assertEquals(612, c.getOrientation());
		for (int step = 1; step <= 32; step++)
		{
			advance(8, c);
			assertEquals("step " + step + ": tangent + faceOffset, with no 512 of recipe rotation on top",
				LayerController.orbitFacing(64 * step, 8, 100), c.getOrientation());
		}
	}

	@Test
	public void zeroOrbitRadiusLeavesTheLayerOnItsCentreWithSpinAndIdle()
	{
		final Animation idle = maya(9260, 20);
		maya(800, 10);
		scene.addWorldView(0, -240);
		final LocalPoint lp = centre(2, 2, 0);
		final LayerController c = new LayerController(scene.client, scene.clientThread, base, 100, 0, 8, 0, 50,
			0, 8, 0, true, 0L);
		c.animate(-1, 9260, 800, true, 0, 0);
		c.place(lp, 0);
		c.tick(10);
		assertEquals(lp.getX(), c.getX());
		assertEquals(lp.getY(), c.getY());
		assertEquals("spin applies", 180, c.getOrientation());
		assertEquals(-240, c.getZ());
		assertEquals(0, c.getOrbitRadius());
		assertFalse("no walk without an orbit", c.isWalking());
		assertSame(idle, c.getAnimationController().getAnimation());
		verify(scene.client, never()).loadAnimation(800);
	}

	@Test
	public void orbitReReadsTheGroundHeightAtEveryNewPoint()
	{
		final WorldView wv = scene.addWorldView(0, -100);
		// Tile (10,20) slopes: its two east corners sit 200 units higher (scene z grows downward).
		final int[][][] heights = wv.getTileHeights();
		heights[0][11][20] = -300;
		heights[0][11][21] = -300;
		clearInvocations(wv); // the read above is this test's, not the controller's
		final LocalPoint lp = centre(10, 20, 0);
		final LayerController c = orbiter(0, 40, 8, false);
		c.place(lp, 0);
		final int atStart = c.getZ();
		final LocalPoint start = c.getLocation();
		advance(64, c); // the west point
		final int atWest = c.getZ();
		final int baseWest = c.getBaseZ();
		final LocalPoint west = c.getLocation();
		advance(128, c); // the east point
		final int atEast = c.getZ();
		final LocalPoint east = c.getLocation();
		// One read per place and per tick — counted before this test's own lookups below add to it.
		verify(wv, times(3)).getTileHeights();

		assertEquals("south of the centre, half way across: the mid height", -200, atStart);
		assertEquals(Perspective.getTileHeight(scene.client, start, 0), atStart);
		assertEquals("the height at the west point, not the centre's", Perspective.getTileHeight(scene.client, west, 0), atWest);
		assertEquals(atWest, baseWest);
		assertTrue("nearer the low west edge", atWest > atStart);
		assertEquals(Perspective.getTileHeight(scene.client, east, 0), atEast);
		assertTrue("nearer the high east edge", atEast < atStart);
	}

	@Test
	public void bobRidesOnTheOrbitsGroundHeight()
	{
		final WorldView wv = scene.addWorldView(0, -100);
		final int[][][] heights = wv.getTileHeights();
		heights[0][11][20] = -300;
		heights[0][11][21] = -300;
		final LocalPoint lp = centre(10, 20, 0);
		final LayerController c = new LayerController(scene.client, scene.clientThread, base, 0, 0, 0, 40, 40,
			40, 8, 0, false, 0L);
		c.place(lp, 0);
		assertEquals("no bob at tick 0", -200, c.getZ());
		advance(10, c); // a quarter bob period: 40 up, and 80 JAU further round
		final int ground = Perspective.getTileHeight(scene.client, c.getLocation(), 0);
		assertEquals(ground, c.getBaseZ());
		assertEquals("bob up = smaller z, from the ground at the new point", ground - 40, c.getZ());
	}

	/**
	 * T1: the orbit phase is what spaces layers out around a tile. Two layers half a lap apart (phase 0 and
	 * 1024) must be on opposite sides of the circle at EVERY tick, and facing opposite ways with it.
	 */
	@Test
	public void orbitPhasePutsTwoLayersOnOppositeSidesOfTheCircle()
	{
		scene.addWorldView(0, 0);
		final LocalPoint lp = centre(10, 20, 0);
		final LayerController south = orbiter(0, 40, 8, 0, false);
		final LayerController north = orbiter(0, 40, 8, 1024, false);
		assertEquals(0, south.getOrbitPhase());
		assertEquals(1024, north.getOrbitPhase());
		south.place(lp, 0);
		north.place(lp, 0);
		assertEquals("phase 0 starts due south of the centre", lp.getY() - 40, south.getY());
		assertEquals("phase 1024 starts due north of it", lp.getY() + 40, north.getY());

		for (int t = 0; t <= 300; t++)
		{
			assertOnCircle("tick " + t + " south", lp, 40, 8 * t, south);
			assertOnCircle("tick " + t + " north", lp, 40, 1024 + 8 * t, north);
			assertNear("tick " + t + " x is mirrored", lp.getX() - (south.getX() - lp.getX()), north.getX(), 1);
			assertNear("tick " + t + " y is mirrored", lp.getY() - (south.getY() - lp.getY()), north.getY(), 1);
			assertEquals("tick " + t + " heading", (south.getOrientation() + 1024) & 2047, north.getOrientation());
			advance(1, south, north);
		}
	}

	@Test
	public void anOutOfRangePhaseIsMaskedIntoTheCircle()
	{
		scene.addWorldView(0, 0);
		final LocalPoint lp = centre(1, 1, 0);
		final LayerController wrapped = orbiter(0, 40, 8, 1024 + 2048, false);
		assertEquals(1024, wrapped.getOrbitPhase());
		wrapped.place(lp, 0);
		assertEquals(lp.getY() + 40, wrapped.getY());
		final LayerController negative = orbiter(0, 40, 8, -512, false);
		assertEquals(1536, negative.getOrbitPhase());
	}

	/**
	 * T2: a radius with speed 0 is a placement, not an orbit. The layer stands at its phase point — a
	 * deliberate offset from the tile centre — and is a normal static layer in every other way: spin turns
	 * it, its facing is the base orientation (recipe rotation included) rather than a heading, and it plays
	 * its idle, not its walk cycle.
	 */
	@Test
	public void aParkedOrbitStandsAtItsPhasePointAndSpinsAsUsual()
	{
		final Animation idle = maya(9260, 20);
		maya(800, 10);
		final WorldView wv = scene.addWorldView(0, -240);
		final LocalPoint lp = centre(4, 5, 0);
		// baseOrientation 612 = a faceOffset of 100 with 512 of recipe rotation folded in.
		final LayerController c = new LayerController(scene.client, scene.clientThread, base, 612, 100, 8, 0, 50,
			40, 0, 512, true, 0L);
		c.animate(-1, 9260, 800, true, 0, 0);
		assertEquals("its normal facing, not a heading", 612, c.getOrientation());
		assertSame("parked layers idle", idle, c.getAnimationController().getAnimation());
		assertFalse(c.isWalking());

		c.place(lp, 0);
		assertEquals("phase 512 stands due west of the centre", lp.getX() - 40, c.getX());
		assertEquals(lp.getY(), c.getY());
		assertEquals(-240, c.getZ());
		assertEquals(612, c.getOrientation());

		advance(10, c); // the shared clock moves on: a parked layer does not
		assertEquals("it never moves off its phase point", lp.getX() - 40, c.getX());
		assertEquals(lp.getY(), c.getY());
		assertEquals("spin applies as it would with no orbit at all", (612 + 80) & 2047, c.getOrientation());
		assertEquals(-240, c.getZ());
		verify(wv, times(1)).getTileHeights(); // the place's lookup only: a parked layer re-reads nothing
		assertEquals(0, c.getOrbitSpeed());
		assertEquals(40, c.getOrbitRadius());
	}

	@Test
	public void aParkedOrbitStillBobsAboutItsPhasePoint()
	{
		scene.addWorldView(0, -100);
		final LocalPoint lp = centre(4, 5, 0);
		final LayerController c = new LayerController(scene.client, scene.clientThread, base, 0, 0, 0, 40, 40,
			40, 0, 1024, false, 0L);
		c.place(lp, 0);
		assertEquals(lp.getY() + 40, c.getY());
		assertEquals(-100, c.getZ());
		advance(10, c); // a quarter bob period: 40 up
		assertEquals(lp.getY() + 40, c.getY());
		assertEquals(-140, c.getZ());
	}

	@Test
	public void orbitKeepsItsPhaseAcrossAPlace()
	{
		scene.addWorldView(0, 0);
		final LayerController c = orbiter(0, 40, 8, false);
		c.place(centre(1, 1, 0), 0);
		advance(64, c);
		final LocalPoint b = centre(5, 6, 0);
		c.place(b, 0);
		assertNear("still at the west point, of the new circle", b.getX() - 40, c.getX(), 2);
		assertNear("", b.getY(), c.getY(), 2);
		assertEquals(1024, c.getOrientation());
	}

	@Test
	public void walkReplacesTheIdleWhileMovingOnTheOrbit()
	{
		maya(9260, 20);
		final Animation walk = maya(800, 10);
		final LayerController c = orbiter(0, 40, 8, true);
		c.animate(-1, 9260, 800, true, 50, 0);
		final AnimationController ac = c.getAnimationController();
		assertNotNull(ac);
		assertSame(walk, ac.getAnimation());
		assertTrue(c.isWalking());
		assertEquals("the start offset seeks the walk", 5, ac.getFrame());
		verify(scene.client, never()).loadAnimation(9260);
	}

	@Test
	public void walkNeedsOrbitWalkAWalkIdAndMovement()
	{
		final Animation idle = maya(9260, 20);
		final Animation walk = maya(800, 10);

		final LayerController noFlag = orbiter(0, 40, 8, false);
		noFlag.animate(-1, 9260, 800, true, 0, 0);
		assertSame("orbitWalk off: the idle", idle, noFlag.getAnimationController().getAnimation());
		assertFalse(noFlag.isWalking());

		final LayerController noWalk = orbiter(0, 40, 8, true);
		noWalk.animate(-1, 9260, -1, true, 0, 0);
		assertSame("no walk animation: the idle", idle, noWalk.getAnimationController().getAnimation());
		assertFalse(noWalk.isWalking());

		final LayerController parked = orbiter(0, 40, 0, true);
		parked.animate(-1, 9260, 800, true, 0, 0);
		assertSame("parked on the circle: the idle", idle, parked.getAnimationController().getAnimation());
		assertFalse(parked.isWalking());

		final LayerController walkOnly = orbiter(0, 40, 8, true);
		walkOnly.animate(-1, -1, 800, true, 0, 0);
		assertNotNull("a walk with no idle still gets a controller", walkOnly.getAnimationController());
		assertSame(walk, walkOnly.getAnimationController().getAnimation());
		assertTrue(walkOnly.isWalking());

		final LayerController nothing = orbiter(0, 40, 8, true);
		nothing.animate(-1, -1, -1, true, 0, 0);
		assertNull("nothing to play at all: static", nothing.getAnimationController());
	}

	@Test
	public void walkAlwaysLoopsEvenForAOneShotRecipe()
	{
		maya(9260, 5);
		final Animation walk = maya(800, 5);
		scene.addWorldView(0, 0);
		final LayerController c = orbiter(0, 40, 8, true);
		c.animate(-1, 9260, 800, false, 0, 0);
		c.place(centre(1, 1, 0), 0);
		c.activate();
		c.tick(5); // the walk cycle ends...
		assertSame("...and loops", walk, c.getAnimationController().getAnimation());
		assertTrue(c.isActive());
		assertTrue("no deferred deactivate", scene.queued.isEmpty());

		final LayerController idleOnly = orbiter(0, 40, 8, false);
		idleOnly.animate(-1, 9260, 800, false, 0, 0);
		idleOnly.place(centre(2, 2, 0), 0);
		idleOnly.activate();
		idleOnly.tick(5);
		assertEquals("the one-shot idle still despawns the layer", 1, scene.queued.size());
	}

	@Test
	public void walkThatCannotLoadFallsBackToTheIdle()
	{
		final Animation idle = maya(9260, 20);
		when(scene.client.loadAnimation(800)).thenReturn(null);
		final LayerController c = orbiter(0, 40, 8, true);
		c.animate(-1, 9260, 800, true, 0, 0);
		assertSame(idle, c.getAnimationController().getAnimation());
		assertFalse(c.isWalking());
	}

	@Test
	public void entranceHandsOffToTheWalkThroughInvokeLater()
	{
		final Animation entrance = maya(10604, 5);
		maya(9260, 20);
		final Animation walk = maya(800, 10);
		final LayerController c = orbiter(0, 40, 8, true);
		c.animate(10604, 9260, 800, true, 0, 0);
		final AnimationController ac = c.getAnimationController();
		assertSame(entrance, ac.getAnimation());
		c.tick(5);
		assertEquals(1, scene.queued.size());
		assertFalse("not walking until the handoff runs", c.isWalking());
		scene.tick();
		assertSame(walk, ac.getAnimation());
		assertTrue(c.isWalking());
	}

	@Test
	public void exitReplacesTheWalkWhileTheLayerKeepsCircling()
	{
		maya(9260, 20);
		maya(800, 10);
		final Animation exitAnim = maya(10606, 5);
		scene.addWorldView(0, 0);
		final LocalPoint lp = centre(1, 1, 0);
		final LayerController c = orbiter(0, 40, 8, true);
		c.animate(-1, 9260, 800, true, 0, 0);
		c.setExitAnimationId(10606);
		c.place(lp, 0);
		c.activate();
		assertTrue(c.exit(null));
		assertSame(exitAnim, c.getAnimationController().getAnimation());
		assertFalse(c.isWalking());
		advance(4, c);
		assertOnCircle("still moving during the exit", lp, 40, 32, c);
		advance(1, c);
		scene.tick();
		assertFalse(c.isActive());
	}

	// ---------------------------------------------------------------- the one-shot repeat (2026-09-08)

	/** A centre piece on a given epoch: no orbit, no spin, no bob — the shape a one-shot beam layer has. */
	private LayerController repeater(long epoch)
	{
		return new LayerController(scene.client, scene.clientThread, base, 0, 0, 0, 0, 50, 0, 0, 0, false, epoch);
	}

	/**
	 * THE REPEAT. A one-shot idle given a gap does not deactivate when it ends: it HIDES — still registered, so
	 * the client keeps ticking it, but drawing nothing — and comes back on the beam's grid, from frame 0.
	 */
	@Test
	public void aRepeatingOneShotHidesInsteadOfDeactivatingAndComesBack()
	{
		final Animation idle = maya(9260, 5);
		final Model scratch = mock(Model.class);
		when(scene.client.applyTransformations(any(), any(), anyInt(), any(), anyInt())).thenReturn(scratch);
		scene.addWorldView(0, 0);
		final LayerController c = repeater(0);
		c.animate(-1, 9260, -1, false, 0, 200);
		c.place(centre(1, 1, 0), 0);
		c.activate();
		assertEquals(200, c.getRepeatCycles());
		assertFalse(c.isHidden());
		assertSame("the first play draws", scratch, c.getModel());

		advance(5, c); // the idle finishes inside this tick
		assertTrue("still registered", c.isActive());
		assertFalse("nothing happens inside onFinished", c.isHidden());
		assertEquals(1, scene.queued.size());
		scene.tick();
		assertTrue("hidden, not removed", c.isHidden());
		assertTrue(c.isActive());
		assertNull("and nothing is drawn while it waits", c.getModel());
		assertEquals("due one gap after the play began, on the beam's own grid", 200, c.nextRepeat());
		verify(scene.client, never()).removeRuneLiteObject(c);

		advance(194, c); // cycle 199: one short of its turn
		assertTrue(c.isHidden());
		assertNull(c.getModel());
		advance(1, c); // cycle 200: due
		assertFalse("shown again", c.isHidden());
		final AnimationController ac = c.getAnimationController();
		assertSame("the same idle goes back on", idle, ac.getAnimation());
		assertEquals("from frame 0, not from the start percent", 0, ac.getFrame());
		assertSame(scratch, c.getModel());
		assertEquals("and nothing is due while it plays", Long.MAX_VALUE, c.nextRepeat());

		advance(5, c); // the second play finishes
		scene.tick();
		assertTrue(c.isHidden());
		assertEquals("the next turn is the next point of the same grid", 400, c.nextRepeat());
		assertTrue("it never leaves the scene on its own", c.isActive());
	}

	/** The first play honours the start percent; every repeat begins at frame 0, because the gap is the effect. */
	@Test
	public void theRepeatStartsFromFrameZeroWhateverTheStartPercent()
	{
		maya(9260, 20);
		final LayerController c = repeater(0);
		c.animate(-1, 9260, -1, false, 50, 100);
		final AnimationController ac = c.getAnimationController();
		assertEquals("the first play is seeked", 10, ac.getFrame());
		advance(20, c);
		scene.tick();
		assertTrue(c.isHidden());
		advance(80, c); // cycle 100
		assertFalse(c.isHidden());
		assertEquals(0, ac.getFrame());
	}

	/** Repeat 0 is the behaviour every one-shot had before: it plays once and the layer leaves the scene. */
	@Test
	public void aRepeatOfZeroStillDeactivatesTheOneShot()
	{
		maya(9260, 5);
		scene.addWorldView(0, 0);
		final LayerController c = repeater(0);
		c.animate(-1, 9260, -1, false, 0, 0);
		c.place(centre(1, 1, 0), 0);
		c.activate();
		assertEquals(0, c.getRepeatCycles());
		advance(5, c);
		scene.tick();
		assertFalse(c.isActive());
		assertFalse("it went for good, it did not hide", c.isHidden());
		assertEquals(Long.MAX_VALUE, c.nextRepeat());

	}

	/** A looping idle never ends, so there is nothing for a repeat to do: it loops as it always did. */
	@Test
	public void aLoopingIdleIgnoresTheRepeat()
	{
		final Animation idle = maya(9260, 5);
		scene.addWorldView(0, 0);
		final LayerController c = repeater(0);
		c.animate(-1, 9260, -1, true, 0, 200);
		c.place(centre(1, 1, 0), 0);
		c.activate();
		advance(5, c);
		assertSame("loop() keeps the animation", idle, c.getAnimationController().getAnimation());
		assertTrue("nothing was deferred", scene.queued.isEmpty());
		assertFalse(c.isHidden());
		assertTrue(c.isActive());
		advance(400, c);
		assertFalse("and it is still never hidden", c.isHidden());
		assertTrue(c.isActive());
	}

	/** A walk cycle loops whatever the recipe says, so an orbiting rider is untouched by the repeat. */
	@Test
	public void aWalkCycleIgnoresTheRepeat()
	{
		maya(9260, 5);
		final Animation walk = maya(800, 5);
		scene.addWorldView(0, 0);
		final LayerController c = orbiter(0, 40, 8, true);
		c.animate(-1, 9260, 800, false, 0, 200);
		c.place(centre(1, 1, 0), 0);
		c.activate();
		assertTrue(c.isWalking());
		advance(5, c);
		assertSame("the walk loops", walk, c.getAnimationController().getAnimation());
		assertFalse(c.isHidden());
		assertTrue("no deferred hide or deactivate", scene.queued.isEmpty());

		// A rider whose walk the client cannot load falls back to the one-shot idle, and THAT repeats.
		when(scene.client.loadAnimation(800)).thenReturn(null);
		final LayerController noWalk = orbiter(0, 40, 8, true);
		noWalk.animate(-1, 9260, 800, false, 0, 200);
		noWalk.place(centre(2, 2, 0), 0);
		noWalk.activate();
		assertFalse(noWalk.isWalking());
		advance(5, noWalk);
		scene.tick();
		assertTrue("the same rule applies to a one-shot rider", noWalk.isHidden());
		assertTrue(noWalk.isActive());
	}

	/**
	 * THE SCHEDULE IS THE BEAM'S, not each layer's: two copies of one beam registered on different ticks strike
	 * on the same cycle, for the same reason the orbit reads the shared clock.
	 */
	@Test
	public void twoLayersOfOneBeamStrikeOnTheSameCycle()
	{
		maya(9260, 5);
		final LayerController first = repeater(0);
		first.animate(-1, 9260, -1, false, 0, 200);
		advance(7); // the second copy was refused for seven ticks and only registers now
		final LayerController late = repeater(0);
		late.animate(-1, 9260, -1, false, 0, 200);

		advance(5, first, late);
		scene.tick();
		assertTrue(first.isHidden());
		assertTrue(late.isHidden());
		assertEquals("the same point of the beam's grid", 200, first.nextRepeat());
		assertEquals(200, late.nextRepeat());

		advance(187, first, late); // cycle 199
		assertTrue(first.isHidden());
		assertTrue(late.isHidden());
		advance(1, first, late); // cycle 200
		assertFalse("both strike together", first.isHidden());
		assertFalse(late.isHidden());

		// A beam that spawned later has its own grid: same gap, offset by its epoch.
		final LayerController otherBeam = repeater(50);
		otherBeam.animate(-1, 9260, -1, false, 0, 200);
		advance(5, otherBeam);
		scene.tick();
		assertEquals("epoch 50 + one gap", 250, otherBeam.nextRepeat());
	}

	/** Picking the loot up while a repeat waits in the dark: the exit is shown, not played into a hidden layer. */
	@Test
	public void anExitOnAHiddenLayerShowsItAgain()
	{
		maya(9260, 5);
		final Animation exitAnim = maya(10606, 5);
		scene.addWorldView(0, 0);
		final LayerController c = repeater(0);
		c.animate(-1, 9260, -1, false, 0, 200);
		c.setExitAnimationId(10606);
		c.place(centre(1, 1, 0), 0);
		c.activate();
		advance(5, c);
		scene.tick();
		assertTrue(c.isHidden());

		final int[] exited = {0};
		assertTrue(c.exit(() -> exited[0]++));
		assertFalse("the goodbye must be visible", c.isHidden());
		assertEquals("and the repeat is off", Long.MAX_VALUE, c.nextRepeat());
		assertSame(exitAnim, c.getAnimationController().getAnimation());

		advance(5, c);
		scene.tick();
		assertFalse(c.isActive());
		assertEquals(1, exited[0]);
		advance(400, c);
		assertFalse("and it never comes back", c.isHidden());
		assertFalse(c.isActive());
	}

	/** A one-shot that ends after an exit has begun still yields to it — with a repeat as without one. */
	@Test
	public void anExitStartedBeforeTheDeferredHideStillWins()
	{
		maya(9260, 5);
		final Animation exitAnim = maya(10606, 5);
		scene.addWorldView(0, 0);
		final LayerController c = repeater(0);
		c.animate(-1, 9260, -1, false, 0, 200);
		c.setExitAnimationId(10606);
		c.place(centre(1, 1, 0), 0);
		c.activate();
		advance(5, c); // the idle finishes; the hide is queued
		assertTrue(c.exit(null));
		scene.tick(); // the queued hide runs now, after the exit began
		assertFalse("it must not hide the exit", c.isHidden());
		assertTrue(c.isActive());
		assertSame(exitAnim, c.getAnimationController().getAnimation());
	}

	private Animation maya(int id, int duration)
	{
		final Animation a = mock(Animation.class);
		when(a.getId()).thenReturn(id);
		when(a.isMayaAnim()).thenReturn(true);
		when(a.getDuration()).thenReturn(duration);
		when(a.getNumFrames()).thenReturn(duration);
		when(scene.client.loadAnimation(id)).thenReturn(a);
		return a;
	}
}
