package com.lootandbeam.effects;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import net.runelite.api.Perspective;
import org.junit.Test;

/**
 * The per-tick arithmetic {@link LayerController} runs on the render path: spin, bob, orbit, the seek frame, and
 * the grid a repeating one-shot comes back on.
 */
public class LayerControllerMathTest
{
	@Test
	public void bobIsASineWaveOfTheGivenAmplitudeAndPeriod()
	{
		assertEquals(0, LayerController.bobOffset(0, 40, 40));
		assertEquals("quarter period = full amplitude up", 40, LayerController.bobOffset(10, 40, 40));
		assertEquals("half period = back at rest", 0, LayerController.bobOffset(20, 40, 40));
		assertEquals("three quarters = full amplitude down", -40, LayerController.bobOffset(30, 40, 40));
		assertEquals("next cycle repeats", 40, LayerController.bobOffset(50, 40, 40));
	}

	@Test
	public void bobWrapsNegativeTicksAndIsZeroWhenDisabled()
	{
		assertEquals(LayerController.bobOffset(30, 40, 40), LayerController.bobOffset(-10, 40, 40));
		assertEquals(0, LayerController.bobOffset(10, 0, 40));
		assertEquals(0, LayerController.bobOffset(10, 40, 0));
		assertEquals(0, LayerController.bobOffset(10, -5, 40));
	}

	@Test
	public void bobNeverExceedsTheAmplitude()
	{
		for (int t = 0; t < 200; t++)
		{
			final int off = LayerController.bobOffset(t, 33, 7);
			assertTrue(off >= -33 && off <= 33);
		}
	}

	@Test
	public void spinAdvancesByJauPerTickAndStaysInRange()
	{
		assertEquals(80, LayerController.spinOrientation(0, 8, 10));
		assertEquals("wraps at 2048", 0, LayerController.spinOrientation(2040, 8, 1));
		assertEquals("negative spin turns the other way", 2040, LayerController.spinOrientation(0, -8, 1));
		assertEquals(0, LayerController.spinOrientation(0, 0, 123456));
		assertEquals("one full turn every 256 ticks at speed 8", 100, LayerController.spinOrientation(100, 8, 256));
	}

	@Test
	public void spinSurvivesIntOverflowOfTheTickProduct()
	{
		// 8 * 300_000_001 overflows int; 2048 divides 2^32 so the wrapped product is still right modulo 2048.
		assertEquals((int) ((8L * 300_000_001L) % 2048), LayerController.spinOrientation(0, 8, 300_000_001));
		for (int t = Integer.MAX_VALUE - 5; t < Integer.MAX_VALUE; t++)
		{
			final int o = LayerController.spinOrientation(17, 64, t);
			assertTrue(o >= 0 && o <= 2047);
		}
	}

	@Test
	public void startFrameIsAPercentOfTheFrameCount()
	{
		assertEquals(0, LayerController.startFrame(20, 0));
		assertEquals(10, LayerController.startFrame(20, 50));
		assertEquals(19, LayerController.startFrame(20, 99));
		assertEquals("100% is a whole loop, so frame 0", 0, LayerController.startFrame(20, 100));
		assertEquals("percent wraps", 10, LayerController.startFrame(20, 150));
		assertEquals("negative percent wraps too", 15, LayerController.startFrame(20, -25));
		assertEquals(0, LayerController.startFrame(0, 50));
		assertEquals(0, LayerController.startFrame(-3, 50));
		assertTrue("no overflow on a long maya duration", LayerController.startFrame(Integer.MAX_VALUE, 99) > 0);
	}

	@Test
	public void exitDeadlineIsTwiceTheAnimationLengthWithinBounds()
	{
		assertEquals("short exits get the floor", LayerController.MIN_EXIT_TICKS, LayerController.exitTicks(5));
		assertEquals(100, LayerController.exitTicks(50));
		assertEquals("long exits get the ceiling", LayerController.MAX_EXIT_TICKS, LayerController.exitTicks(1000));
		assertEquals("unknown length gets the full allowance", LayerController.MAX_EXIT_TICKS, LayerController.exitTicks(0));
		assertEquals(LayerController.MAX_EXIT_TICKS, LayerController.exitTicks(-1));
		assertEquals("no overflow", LayerController.MAX_EXIT_TICKS, LayerController.exitTicks(Integer.MAX_VALUE));
		assertTrue(LayerController.MIN_EXIT_TICKS < LayerController.MAX_EXIT_TICKS);
	}

	// ---------------------------------------------------------------- orbit

	@Test
	public void orbitAngleAdvancesByJauPerTickAndStaysInRange()
	{
		assertEquals(80, LayerController.orbitAngle(0, 8, 10));
		assertEquals("wraps at 2048", 0, LayerController.orbitAngle(0, 8, 256));
		assertEquals("negative speed goes the other way", 2040, LayerController.orbitAngle(0, -8, 1));
		assertEquals(0, LayerController.orbitAngle(0, 0, 123456));
		assertEquals((int) ((8L * 300_000_001L) % 2048), LayerController.orbitAngle(0, 8, 300_000_001));
		for (int t = Integer.MAX_VALUE - 5; t < Integer.MAX_VALUE; t++)
		{
			final int a = LayerController.orbitAngle(0, 64, t);
			assertTrue(a >= 0 && a <= 2047);
		}
	}

	@Test
	public void orbitAngleStartsAtThePhaseAndKeepsTheGapBetweenTwoOfThem()
	{
		assertEquals("the phase IS the angle at tick 0", 1024, LayerController.orbitAngle(1024, 8, 0));
		assertEquals("a parked layer stays on its phase for ever", 683, LayerController.orbitAngle(683, 0, 999));
		assertEquals(1024 + 80, LayerController.orbitAngle(1024, 8, 10));
		assertEquals("the phase wraps with everything else", 0, LayerController.orbitAngle(1024, 8, 128));
		assertEquals("an out-of-range phase is masked", LayerController.orbitAngle(1, 8, 3),
			LayerController.orbitAngle(1 + 2048, 8, 3));
		assertEquals(LayerController.orbitAngle(1024, 8, 3), LayerController.orbitAngle(-1024, 8, 3));
		// Half a lap apart at tick 0 is half a lap apart for ever, whatever the speed: the T1 requirement.
		for (int speed : new int[]{0, 1, 8, -8, 64, -64})
		{
			for (int t = 0; t < 600; t += 7)
			{
				final int a = LayerController.orbitAngle(0, speed, t);
				final int b = LayerController.orbitAngle(1024, speed, t);
				assertEquals("speed " + speed + " tick " + t, (a + 1024) & 2047, b);
			}
		}
	}

	@Test
	public void orbitOffsetsFollowTheCompass()
	{
		// The offset is where a model at that orientation faces: 0 = south, 512 = west, 1024 = north, 1536 = east.
		assertEquals(0, LayerController.orbitOffsetX(40, 0));
		assertEquals(-40, LayerController.orbitOffsetY(40, 0));
		assertEquals(-40, LayerController.orbitOffsetX(40, 512));
		assertEquals(0, LayerController.orbitOffsetY(40, 512));
		assertEquals(0, LayerController.orbitOffsetX(40, 1024));
		assertEquals(40, LayerController.orbitOffsetY(40, 1024));
		assertEquals(40, LayerController.orbitOffsetX(40, 1536));
		assertEquals(0, LayerController.orbitOffsetY(40, 1536));
		assertEquals("45 degrees: both components at r/sqrt(2)", -28, LayerController.orbitOffsetX(40, 256));
		assertEquals(-28, LayerController.orbitOffsetY(40, 256));
		assertEquals("the angle is masked like every other JAU", LayerController.orbitOffsetX(40, 512),
			LayerController.orbitOffsetX(40, 512 + 2048));
		assertEquals(LayerController.orbitOffsetX(40, 1536), LayerController.orbitOffsetX(40, -512));
	}

	@Test
	public void orbitOffsetMatchesTheRealTrigAndNeverExceedsTheRadius()
	{
		for (int r : new int[]{1, 17, 40, LayerController.MAX_ORBIT_RADIUS})
		{
			for (int a = 0; a < 2048; a++)
			{
				final int x = LayerController.orbitOffsetX(r, a);
				final int y = LayerController.orbitOffsetY(r, a);
				assertTrue("r " + r + " a " + a + " x", Math.abs(x) <= r);
				assertTrue("r " + r + " a " + a + " y", Math.abs(y) <= r);
				final double rad = a * Perspective.UNIT;
				assertEquals("r " + r + " a " + a + " x", -r * Math.sin(rad), x, 1.0);
				assertEquals("r " + r + " a " + a + " y", -r * Math.cos(rad), y, 1.0);
				assertEquals("on the circle", r, Math.hypot(x, y), 1.0);
			}
		}
	}

	@Test
	public void orbitOffsetIsZeroForNoRadius()
	{
		for (int a = 0; a < 2048; a += 37)
		{
			assertEquals(0, LayerController.orbitOffsetX(0, a));
			assertEquals(0, LayerController.orbitOffsetY(0, a));
		}
	}

	@Test
	public void orbitFacingIsTheTangentPlusTheFaceOffset()
	{
		assertEquals("at the start, going forward: west", 512, LayerController.orbitFacing(0, 8, 0));
		assertEquals("going backward: east", 1536, LayerController.orbitFacing(0, -8, 0));
		assertEquals("the speed-0 branch is only the sign convention: the controller never asks when parked",
			512, LayerController.orbitFacing(0, 0, 0));
		assertEquals("at the west point going forward: north", 1024, LayerController.orbitFacing(512, 8, 0));
		assertEquals("at the west point going backward: south", 0, LayerController.orbitFacing(512, -8, 0));
		assertEquals("faceOffset turns the model relative to the heading", 1124, LayerController.orbitFacing(512, 8, 100));
		assertEquals("masked", (1600 + 512) & 2047, LayerController.orbitFacing(1600, 8, 0));
		assertEquals((100 - 512 + 2047 + 1) & 2047, LayerController.orbitFacing(100, -1, 0));
		for (int a = 0; a < 2048; a += 7)
		{
			final int o = LayerController.orbitFacing(a, 8, 300);
			assertTrue(o >= 0 && o <= 2047);
		}
	}

	@Test
	public void orbitFacingPointsTheWayTheOffsetMoves()
	{
		// A model at orientation o faces (-sin o, -cos o). Between angle a and a + speed the offset moves along the
		// tangent; the heading at a + speed must have a positive component along that move, both ways round.
		// Arcs of 32+ JAU (about 6 units at radius 60) keep the unit rounding of the offsets well below the move.
		for (int speed : new int[]{32, -32, 64, -64})
		{
			for (int a = 0; a < 2048; a += 16)
			{
				final int r = 60;
				final int dx = LayerController.orbitOffsetX(r, a + speed) - LayerController.orbitOffsetX(r, a);
				final int dy = LayerController.orbitOffsetY(r, a + speed) - LayerController.orbitOffsetY(r, a);
				final double o = LayerController.orbitFacing(a + speed, speed, 0) * Perspective.UNIT;
				final double along = dx * -Math.sin(o) + dy * -Math.cos(o);
				assertTrue("speed " + speed + " angle " + a + ": moved (" + dx + "," + dy + ")", along > 0);
			}
		}
	}

	// ---------------------------------------------------------------- the one-shot repeat's grid (2026-09-08)

	/**
	 * The next play is the first point of {@code epoch + n * repeatCycles} strictly after the play that just
	 * ended began — a GRID anchored to the beam, not a stopwatch started by each layer, so every copy of one
	 * beam lands on the same cycle.
	 */
	@Test
	public void theNextRepeatIsTheNextPointOfTheBeamsGrid()
	{
		assertEquals("the first play began on the epoch", 200L, LayerController.nextRepeatCycle(0, 0, 200));
		assertEquals("and every one after it is a gap on", 400L, LayerController.nextRepeatCycle(0, 200, 200));
		assertEquals(600L, LayerController.nextRepeatCycle(0, 400, 200));
		assertEquals("a beam that spawned later has the same grid, offset by its epoch",
			1250L, LayerController.nextRepeatCycle(1050, 1050, 200));
		assertEquals(1450L, LayerController.nextRepeatCycle(1050, 1250, 200));
	}

	@Test
	public void aLayerThatStartedOffTheGridIsPulledBackOntoIt()
	{
		// A copy the client refused for seven ticks, or one whose entrance ran long: its next turn is the beam's
		// point, not seven ticks after it, which is what keeps two copies of one beam striking together.
		assertEquals(200L, LayerController.nextRepeatCycle(0, 7, 200));
		assertEquals(200L, LayerController.nextRepeatCycle(0, 199, 200));
		assertEquals("the point itself is a start, so the next one is a gap on", 400L,
			LayerController.nextRepeatCycle(0, 200, 200));
		assertEquals(400L, LayerController.nextRepeatCycle(0, 201, 200));
	}

	@Test
	public void aPlayThatOverranItsGapIsDueAtOnce()
	{
		// A 5 s animation on a 2 s gap: the grid point it should have started on is already behind it, so the
		// tick that finds it hidden restarts it immediately instead of leaving it dark until the next one.
		final long due = LayerController.nextRepeatCycle(0, 0, 100);
		assertEquals(100L, due);
		assertTrue("already past when the 250-tick play ended", 250 >= due);
		assertEquals("and the next turn counts from that restart", 300L, LayerController.nextRepeatCycle(0, 250, 100));
	}

	@Test
	public void nothingIsEverDueWithoutARepeat()
	{
		assertEquals(Long.MAX_VALUE, LayerController.nextRepeatCycle(0, 0, 0));
		assertEquals(Long.MAX_VALUE, LayerController.nextRepeatCycle(1050, 1200, -5));
	}

	/** A clock read before its epoch (a hop, a lab burst) still lands on the grid rather than in the past. */
	@Test
	public void aStartBeforeTheEpochStillLandsOnTheGrid()
	{
		assertEquals(0L, LayerController.nextRepeatCycle(0, -1, 200));
		assertEquals(-200L, LayerController.nextRepeatCycle(0, -201, 200));
		for (long start = -500; start <= 500; start++)
		{
			final long next = LayerController.nextRepeatCycle(0, start, 200);
			assertTrue("strictly after the start: " + start, next > start);
			assertTrue("and never more than a gap after it", next - start <= 200);
			assertEquals("always on the grid: " + start, 0L, Math.floorMod(next, 200L));
		}
	}
}
