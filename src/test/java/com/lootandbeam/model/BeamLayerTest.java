package com.lootandbeam.model;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import com.google.gson.Gson;
import org.junit.Test;

/**
 * {@link BeamLayer}: the orbit fields and the copy count ride along in copy/equals/hashCode/normalize like
 * every other one, a layer saved before they existed loads with them off (one copy, no orbit), the ring
 * rings (a stored radius is 0 for the centre or 20..512 for a rider), the measured clamps
 * (alpha 180, lift -32..192), and the copy helpers the renderer and the builder share - the object cost, the
 * ring and the spacing - say what the contract says.
 *
 * <p>The spacing has TWO forms since the orbit patterns: the even fan from {@link BeamLayer#orbitPhase}, and
 * {@link BeamLayer#copyPhases}, the lane's deal written down copy by copy. {@link BeamLayer#copyPhase} is the one
 * reading of both, and the section at the bottom pins it, the mask, the drop of an array that does not name every
 * copy, and the round trip through Gson for a field no older file has.
 *
 * <p>The last section is {@link BeamLayer#repeatSeconds} (2026-09-08): the gap a ONE-SHOT effect plays again on,
 * snapped onto the four the row offers, and absent — so 0, play once — from every file saved before it existed.
 */
public class BeamLayerTest
{
	private static BeamLayer full()
	{
		final BeamLayer l = new BeamLayer("PET");
		l.color1 = "FFD700";
		l.color2 = "00FF00";
		l.scalePct = 150;
		l.heightOffset = 64;
		l.faceOffset = 300;
		l.spinSpeed = 4;
		l.bobAmplitude = 20;
		l.bobPeriodTicks = 40;
		l.alpha = 128;
		l.startPct = 25;
		l.orbitRadius = 40;
		l.orbitSpeed = -8;
		l.orbitPhase = 1024;
		l.orbitWalk = false;
		l.count = 2;
		// A dealt pair: the phase is the first place, the second is not where the fan would have put it.
		l.copyPhases = new int[]{1024, 1536};
		l.repeatSeconds = 4;
		l.enabled = true;
		return l;
	}

	@Test
	public void aNewLayerDoesNotOrbitAndDrawsOnce()
	{
		final BeamLayer l = new BeamLayer("X");
		assertEquals(0, l.orbitRadius);
		assertEquals(0, l.orbitSpeed);
		assertEquals("the circle starts due south of the centre", 0, l.orbitPhase);
		assertTrue("walking is the default once an orbit is switched on", l.orbitWalk);
		assertEquals("one copy", 1, l.count);
		assertFalse(l.onRing());
		assertEquals(512, BeamLayer.MAX_ORBIT_RADIUS);
		assertEquals(20, BeamLayer.MIN_ORBIT_RADIUS);
		assertEquals(64, BeamLayer.MAX_ORBIT_SPEED);
		assertEquals("the whole pool", 60, BeamLayer.MAX_COUNT);
		assertEquals(BeamLayer.MAX_COUNT, ObjectBudget.POOL);
		assertEquals(40, BeamLayer.DEFAULT_RING_RADIUS);
		assertEquals(4, BeamLayer.DEFAULT_RING_SPEED);
		assertEquals(20, BeamLayer.RIDER_RADIUS);
		assertEquals(60, BeamLayer.CENTRE_RADIUS);
		assertEquals(180, BeamLayer.MAX_ALPHA);
		assertEquals(-32, BeamLayer.MIN_HEIGHT_OFFSET);
		assertEquals(192, BeamLayer.MAX_HEIGHT_OFFSET);
		assertTrue("the default ring must survive normalize", BeamLayer.DEFAULT_RING_RADIUS <= BeamLayer.MAX_ORBIT_RADIUS);
	}

	// ---------------------------------------------------------------- the rings (Effect Lab report 2026-09-04, ORBIT 1)

	@Test
	public void theRingRadiiAreTheMeasuredOnesAndTheirNeighbours()
	{
		assertEquals("the pile ring is the default ring", 40, BeamLayer.DEFAULT_RING_RADIUS);
		assertEquals("four tiles out is the largest radius a layer can hold", 512, BeamLayer.MAX_ORBIT_RADIUS);
		// The ring law for a rider of draw radius r: inside the centre tile iff R + r <= 63.
		assertTrue("on the pile: R + r <= 63, the footprint never leaves the drop tile",
			40 + BeamLayer.RIDER_RADIUS <= 63);
		assertTrue("a centre piece never leaves its tile either", BeamLayer.CENTRE_RADIUS <= 63);
	}

	@Test
	public void aLayerIsARiderFromTheSmallestRingRadius()
	{
		final BeamLayer l = new BeamLayer("X");
		for (int r : new int[]{Integer.MIN_VALUE, -5, 0, 19})
		{
			l.orbitRadius = r;
			assertFalse("radius " + r + " is a centre piece", l.onRing());
		}
		for (int r : new int[]{20, 21, 40, 59, 128, 999})
		{
			l.orbitRadius = r;
			assertTrue("radius " + r + " is a rider", l.onRing());
		}
	}

	@Test
	public void normalizeClampsTheOrbitRadiusIntoTheRingRange()
	{
		final BeamLayer l = new BeamLayer("X");
		l.orbitRadius = -5;
		l.orbitSpeed = 65;
		l.orbitPhase = 2048;
		l.normalize();
		assertEquals(0, l.orbitRadius);
		assertFalse(l.onRing());
		assertEquals(64, l.orbitSpeed);
		assertEquals("the phase is a JAU, so it wraps rather than clamping", 0, l.orbitPhase);

		l.orbitRadius = 999;
		l.orbitSpeed = -999;
		l.orbitPhase = -1024;
		l.normalize();
		assertEquals("anything wide clamps to the widest ring", 512, l.orbitRadius);
		assertEquals(BeamLayer.MAX_ORBIT_RADIUS, l.orbitRadius);
		assertEquals(-BeamLayer.MAX_ORBIT_SPEED, l.orbitSpeed);
		assertEquals(1024, l.orbitPhase);

		l.orbitRadius = 40;
		l.orbitSpeed = 8;
		l.orbitPhase = 683;
		l.orbitWalk = false;
		l.normalize();
		assertEquals("a saved preset on the default ring keeps it", 40, l.orbitRadius);
		assertEquals(8, l.orbitSpeed);
		assertEquals(683, l.orbitPhase);
		assertFalse(l.orbitWalk);

		l.orbitRadius = 60;
		l.normalize();
		assertEquals("a radius between the sizes is kept as it is", 60, l.orbitRadius);
		l.orbitRadius = 12;
		l.normalize();
		assertEquals("a tiny radius is no ring at all", 0, l.orbitRadius);
		l.orbitRadius = 20;
		l.normalize();
		assertEquals("20 is the smallest ring", 20, l.orbitRadius);
		l.orbitRadius = 300;
		l.normalize();
		l.normalize();
		assertEquals("normalize is idempotent on every ring", 300, l.orbitRadius);
	}

	// ---------------------------------------------------------------- copy / equals / the older clamps

	@Test
	public void copyCarriesEveryField()
	{
		final BeamLayer original = full();
		final BeamLayer copy = original.copy();
		assertNotSame(original, copy);
		assertEquals(original, copy);
		assertEquals(original.hashCode(), copy.hashCode());
		assertEquals(40, copy.orbitRadius);
		assertEquals(-8, copy.orbitSpeed);
		assertEquals(1024, copy.orbitPhase);
		assertFalse(copy.orbitWalk);
		assertEquals(2, copy.count);
		assertEquals("the repeat gap rides along like every other field", 4, copy.repeatSeconds);
		assertArrayEquals(new int[]{1024, 1536}, copy.copyPhases);
		assertNotSame("the dealt places are copied, not shared", original.copyPhases, copy.copyPhases);
		copy.orbitRadius = 0;
		copy.count = 3;
		copy.copyPhases[1] = 7;
		assertEquals("a copy is independent", 40, original.orbitRadius);
		assertEquals(2, original.count);
		assertArrayEquals("including its dealt places", new int[]{1024, 1536}, original.copyPhases);

		final BeamLayer fanned = full();
		fanned.copyPhases = null;
		assertNull("a layer on the even fan copies as one", fanned.copy().copyPhases);
	}

	@Test
	public void equalsAndHashCodeSeeTheOrbitFieldsAndTheCount()
	{
		final BeamLayer a = full();
		final BeamLayer radius = full();
		radius.orbitRadius = 41;
		final BeamLayer speed = full();
		speed.orbitSpeed = 8;
		final BeamLayer phase = full();
		phase.orbitPhase = 1025;
		final BeamLayer walk = full();
		walk.orbitWalk = true;
		final BeamLayer count = full();
		count.count = 3;
		final BeamLayer dealt = full();
		dealt.copyPhases = new int[]{1024, 1537};
		final BeamLayer fanned = full();
		fanned.copyPhases = null;
		final BeamLayer repeat = full();
		repeat.repeatSeconds = 8;
		final BeamLayer once = full();
		once.repeatSeconds = 0;
		for (BeamLayer other : new BeamLayer[]{radius, speed, phase, walk, count, dealt, fanned, repeat, once})
		{
			assertNotEquals(a, other);
			assertNotEquals(a.hashCode(), other.hashCode());
		}
		assertEquals(a, full());
		assertEquals("the dealt places are compared by value, not by identity", a.hashCode(), full().hashCode());
	}

	@Test
	public void normalizeClampsTheCountToOneUpToMax()
	{
		final BeamLayer l = new BeamLayer("X");
		l.count = 0;
		l.normalize();
		assertEquals("a layer always draws at least once", 1, l.count);
		l.count = -7;
		l.normalize();
		assertEquals(1, l.count);
		l.count = 99;
		l.normalize();
		assertEquals(BeamLayer.MAX_COUNT, l.count);
		assertEquals("one copy per object of the pool", 60, l.count);
		l.count = 2;
		l.normalize();
		assertEquals("in range is untouched", 2, l.count);
	}

	/** The measured clamps (report defect 8 / ORBIT 7): alpha at most 180, lift -32..192; the rest as before. */
	@Test
	public void normalizeClampsAlphaAndLiftToTheMeasuredRanges()
	{
		final BeamLayer l = new BeamLayer("X");
		l.alpha = 999;
		l.heightOffset = 10000;
		l.normalize();
		assertEquals("200 and above blink or destroy authored transparency", BeamLayer.MAX_ALPHA, l.alpha);
		assertEquals(180, l.alpha);
		assertEquals("above 192 leaves the frame", 192, l.heightOffset);

		l.alpha = 181;
		l.heightOffset = -128;
		l.normalize();
		assertEquals(180, l.alpha);
		assertEquals("below -32 sinks into the ground", -32, l.heightOffset);

		l.alpha = 180;
		l.heightOffset = 192;
		l.normalize();
		assertEquals("the bounds themselves are legal", 180, l.alpha);
		assertEquals(192, l.heightOffset);

		l.alpha = -1;
		l.heightOffset = 0;
		l.normalize();
		assertEquals("-1 still means the recipe's default", -1, l.alpha);
		assertEquals(0, l.heightOffset);
		l.alpha = -7;
		l.normalize();
		assertEquals("any negative is the recipe's default", -1, l.alpha);
		l.alpha = 0;
		l.heightOffset = -20;
		l.normalize();
		assertEquals("0 is opaque, kept", 0, l.alpha);
		assertEquals(-20, l.heightOffset);
	}

	@Test
	public void normalizeStillClampsTheOlderFields()
	{
		final BeamLayer l = new BeamLayer("X");
		l.scalePct = 0;
		l.faceOffset = 5000;
		l.spinSpeed = 100;
		l.startPct = -25;
		l.normalize();
		assertEquals(5, l.scalePct);
		assertEquals(5000 & 2047, l.faceOffset);
		assertEquals(64, l.spinSpeed);
		assertEquals(75, l.startPct);
	}

	@Test
	public void aLayerSavedBeforeOrbitsLoadsWithTheOrbitOff()
	{
		final String old = "{\"effect\":\"BEAM\",\"color1\":\"FFD700\",\"scalePct\":120,\"heightOffset\":0,"
			+ "\"faceOffset\":0,\"spinSpeed\":8,\"bobAmplitude\":0,\"bobPeriodTicks\":50,\"alpha\":-1,"
			+ "\"startPct\":0,\"enabled\":true}";
		final BeamLayer l = new Gson().fromJson(old, BeamLayer.class);
		assertEquals(0, l.orbitRadius);
		assertEquals(0, l.orbitSpeed);
		assertEquals(0, l.orbitPhase);
		assertTrue(l.orbitWalk);
		assertEquals("and one copy", 1, l.count);
		final BeamLayer expected = new BeamLayer("BEAM");
		expected.color1 = "FFD700";
		expected.scalePct = 120;
		expected.spinSpeed = 8;
		assertEquals("everything else as saved, the orbit and the count at their defaults", expected, l);
	}

	/** A file from the orbit era but before copies: every orbit field present, no count - it draws once. */
	@Test
	public void aLayerSavedBeforeCopiesLoadsAsOneCopy()
	{
		final String old = "{\"effect\":\"PET\",\"scalePct\":100,\"heightOffset\":0,\"faceOffset\":0,"
			+ "\"spinSpeed\":0,\"bobAmplitude\":0,\"bobPeriodTicks\":50,\"alpha\":-1,\"startPct\":0,"
			+ "\"orbitRadius\":40,\"orbitSpeed\":8,\"orbitPhase\":512,\"orbitWalk\":true,\"enabled\":true}";
		final BeamLayer l = new Gson().fromJson(old, BeamLayer.class);
		assertEquals(1, l.count);
		assertEquals("the orbit came through", 40, l.orbitRadius);
		assertEquals(8, l.orbitSpeed);
		assertEquals(512, l.orbitPhase);
		final BeamLayer expected = new BeamLayer("PET");
		expected.orbitRadius = 40;
		expected.orbitSpeed = 8;
		expected.orbitPhase = 512;
		assertEquals(expected, l);
		l.normalize();
		assertEquals("and the saved ring survives normalize unchanged", 40, l.orbitRadius);
		assertTrue(l.onRing());
	}

	@Test
	public void jsonRoundTripKeepsTheOrbitAndTheCount()
	{
		final Gson gson = new Gson();
		final BeamLayer original = full();
		final String json = gson.toJson(original);
		assertTrue(json.contains("\"orbitRadius\":40"));
		assertTrue(json.contains("\"orbitSpeed\":-8"));
		assertTrue(json.contains("\"orbitPhase\":1024"));
		assertTrue(json.contains("\"orbitWalk\":false"));
		assertTrue(json.contains("\"count\":2"));
		assertTrue("the repeat gap is saved in seconds: " + json, json.contains("\"repeatSeconds\":4"));
		assertTrue("the deal is saved copy by copy: " + json, json.contains("\"copyPhases\":[1024,1536]"));
		assertEquals(original, gson.fromJson(json, BeamLayer.class));
		assertArrayEquals(new int[]{1024, 1536}, gson.fromJson(json, BeamLayer.class).copyPhases);

		// A layer on the even fan writes no array at all, so a lane of single riders saves the file it always did.
		final BeamLayer fanned = full();
		fanned.copyPhases = null;
		final String fannedJson = gson.toJson(fanned);
		assertFalse("null is absent, not [] : " + fannedJson, fannedJson.contains("copyPhases"));
		assertNull(gson.fromJson(fannedJson, BeamLayer.class).copyPhases);
		assertEquals(fanned, gson.fromJson(fannedJson, BeamLayer.class));
	}

	// ---------------------------------------------------------------- the dealt copy phases (G3, wave R1.5)

	/** A file from before the orbit patterns has no array: every copy fans out from the layer's phase, as it did. */
	@Test
	public void aLayerSavedBeforeTheDealLoadsOnTheEvenFan()
	{
		final String old = "{\"effect\":\"PET\",\"scalePct\":100,\"heightOffset\":0,\"faceOffset\":0,"
			+ "\"spinSpeed\":0,\"bobAmplitude\":0,\"bobPeriodTicks\":50,\"alpha\":-1,\"startPct\":0,"
			+ "\"orbitRadius\":40,\"orbitSpeed\":8,\"orbitPhase\":512,\"orbitWalk\":true,\"count\":3,"
			+ "\"enabled\":true}";
		final BeamLayer l = new Gson().fromJson(old, BeamLayer.class);
		assertNull("no deal was ever written for it", l.copyPhases);
		assertEquals(512, l.copyPhase(0));
		assertEquals("the fan, a third of a turn apart", 512 + 682, l.copyPhase(1));
		assertEquals((512 + 1365) & 2047, l.copyPhase(2));
		l.normalize();
		assertNull("and normalize leaves it that way", l.copyPhases);
	}

	/**
	 * With a deal on the layer, {@link BeamLayer#copyPhase} hands out the dealt place for every copy the array
	 * names - masked, so an unnormalized file cannot put a copy off the circle - and falls back to the even fan
	 * for a copy it does not reach, which is what keeps a stale array from leaving a copy without a place.
	 */
	@Test
	public void copyPhaseReadsTheDealAndMasksIt()
	{
		final BeamLayer l = new BeamLayer("PET");
		l.orbitPhase = 100;
		l.count = 3;
		l.copyPhases = new int[]{5000, 100, -1024};
		assertEquals("5000 & 2047", 904, l.copyPhase(0));
		assertEquals(100, l.copyPhase(1));
		assertEquals("a negative wraps rather than clamping", 1024, l.copyPhase(2));

		assertEquals("past the end of the deal: the fan from the phase", (100 + 3 * 2048 / 3) & 2047, l.copyPhase(3));
		assertEquals("and a negative copy index is no index into the deal either: the fan again",
			(100 - 2048 / 3) & 2047, l.copyPhase(-1));

		l.copyPhases = null;
		assertEquals("without a deal the fan is all there is", 100, l.copyPhase(0));
		assertEquals(100 + 682, l.copyPhase(1));
	}

	/**
	 * A deal has to name EVERY copy or it names nothing: {@link BeamLayer#normalize} drops an array whose length is
	 * not the clamped count (a hand-edited file, or a count changed without dealing the lane again) and the layer
	 * goes back to the even fan; an array of the right length has its entries masked like any other phase.
	 */
	@Test
	public void normalizeDropsAMismatchedDealAndMasksAGoodOne()
	{
		final BeamLayer l = new BeamLayer("PET");
		l.count = 3;
		l.copyPhases = new int[]{0, 512};
		l.normalize();
		assertNull("two places for three copies is not a deal", l.copyPhases);

		l.count = 2;
		l.copyPhases = new int[]{0, 512, 1024};
		l.normalize();
		assertNull("nor three for two", l.copyPhases);

		l.count = 3;
		l.copyPhases = new int[]{2048, -1024, 683};
		l.normalize();
		assertArrayEquals("a full hand is kept, every place masked into the turn", new int[]{0, 1024, 683},
			l.copyPhases);
		l.normalize();
		assertArrayEquals("and normalize is idempotent on it", new int[]{0, 1024, 683}, l.copyPhases);

		// The length is judged against the CLAMPED count, which is what the renderer draws.
		l.count = 99;
		l.copyPhases = new int[60];
		for (int k = 0; k < 60; k++)
		{
			l.copyPhases[k] = k * 34;
		}
		l.normalize();
		assertEquals(BeamLayer.MAX_COUNT, l.count);
		assertEquals("sixty places for the sixty copies a clamped count draws", 60, l.copyPhases.length);
		l.count = 99;
		l.copyPhases = new int[]{0, 512, 1024, 1536};
		l.normalize();
		assertNull("four do not name the sixty", l.copyPhases);

		l.count = 1;
		l.copyPhases = new int[]{700};
		l.normalize();
		assertArrayEquals("a single copy may carry its one place", new int[]{700}, l.copyPhases);
		assertEquals(700, l.copyPhase(0));
	}

	/** The object cost is the copies, deal or no deal: where they stand is not what they cost. */
	@Test
	public void aDealDoesNotChangeWhatTheCopiesCost()
	{
		final BeamLayer l = new BeamLayer("PET");
		l.count = 3;
		l.copyPhases = new int[]{0, 341, 682};
		assertEquals(3, l.objectCost(false));
		assertEquals(6, l.objectCost(true));
		assertFalse(l.onRing());
	}

	// ---------------------------------------------------------------- the copy helpers

	@Test
	public void objectCostIsTheCopiesDoubledByAnOverlay()
	{
		final BeamLayer l = new BeamLayer("X");
		assertEquals(1, l.objectCost(false));
		assertEquals("an overlay effect draws two objects per copy", 2, l.objectCost(true));
		l.count = 3;
		assertEquals(3, l.objectCost(false));
		assertEquals(6, l.objectCost(true));
		l.count = 2;
		assertEquals(4, l.objectCost(true));
		l.count = 0;
		assertEquals("an unnormalized count is charged as normalize would clamp it", 1, l.objectCost(false));
		l.count = 25;
		assertEquals(25, l.objectCost(false));
		assertTrue("a layer's cost is inside the pile's pool", l.objectCost(true) <= BeamDefinition.MAX_OBJECTS);
		l.count = 99;
		assertEquals("clamped to the pool", BeamLayer.MAX_COUNT, l.objectCost(false));
	}

	@Test
	public void copyPhaseSpacesTheCopiesEvenlyFromTheLayersPhase()
	{
		final BeamLayer l = new BeamLayer("X");
		l.count = 3;
		assertEquals(0, l.copyPhase(0));
		assertEquals("2048 / 3 by integer division", 682, l.copyPhase(1));
		assertEquals(1365, l.copyPhase(2));

		l.count = 2;
		assertEquals(0, l.copyPhase(0));
		assertEquals("opposite sides of the ring", 1024, l.copyPhase(1));

		l.count = 4;
		assertEquals("four copies: a quarter turn apart", 512, l.copyPhase(1));
		assertEquals(1024, l.copyPhase(2));
		assertEquals(1536, l.copyPhase(3));

		l.orbitPhase = 1500;
		l.count = 2;
		assertEquals("the layer's phase is where the first copy stands", 1500, l.copyPhase(0));
		assertEquals("and the rest wrap round the turn", (1500 + 1024) & 2047, l.copyPhase(1));

		l.count = 1;
		assertEquals("a single copy is at the phase", 1500, l.copyPhase(0));
		l.count = 99;
		assertEquals("an unnormalized count spaces as the clamp would (sixty copies)", (1500 + 2048 / 60) & 2047, l.copyPhase(1));
	}

	// ---------------------------------------------------------------- the one-shot repeat (2026-09-08)

	@Test
	public void aNewLayerPlaysAOneShotOnce()
	{
		assertEquals("0 = the old behaviour, play once and go dark", 0, new BeamLayer("X").repeatSeconds);
		assertArrayEquals("the row reads Once | 2 s | 4 s | 8 s", new int[]{0, 2, 4, 8}, BeamLayer.REPEAT_SECONDS);
	}

	@Test
	public void nearestRepeatSecondsSnapsOntoTheLadder()
	{
		for (int s : BeamLayer.REPEAT_SECONDS)
		{
			assertEquals("a gap on the ladder is kept: " + s, s, BeamLayer.nearestRepeatSeconds(s));
		}
		assertEquals("nothing negative repeats", 0, BeamLayer.nearestRepeatSeconds(-1));
		assertEquals(0, BeamLayer.nearestRepeatSeconds(Integer.MIN_VALUE));
		assertEquals("a tie takes the shorter gap, as OrbitDefinition.nearestSpeed does", 0,
			BeamLayer.nearestRepeatSeconds(1));
		assertEquals(2, BeamLayer.nearestRepeatSeconds(3));
		assertEquals(4, BeamLayer.nearestRepeatSeconds(5));
		assertEquals(4, BeamLayer.nearestRepeatSeconds(6));
		assertEquals(8, BeamLayer.nearestRepeatSeconds(7));
		assertEquals("anything longer than the ladder is its longest gap", 8, BeamLayer.nearestRepeatSeconds(9));
		assertEquals(8, BeamLayer.nearestRepeatSeconds(3600));
		assertEquals(8, BeamLayer.nearestRepeatSeconds(Integer.MAX_VALUE));
	}

	@Test
	public void normalizeSnapsTheRepeatOntoTheLadder()
	{
		final BeamLayer l = new BeamLayer("LIGHTNING_STRIKE");
		l.repeatSeconds = -30;
		l.normalize();
		assertEquals(0, l.repeatSeconds);

		l.repeatSeconds = 5;
		l.normalize();
		assertEquals("a hand-edited gap snaps onto the row", 4, l.repeatSeconds);
		l.normalize();
		assertEquals("and snapping is idempotent", 4, l.repeatSeconds);

		l.repeatSeconds = 999;
		l.normalize();
		assertEquals(8, l.repeatSeconds);
		for (int s : BeamLayer.REPEAT_SECONDS)
		{
			l.repeatSeconds = s;
			l.normalize();
			assertEquals("every gap the row offers survives normalize: " + s, s, l.repeatSeconds);
		}
	}

	/** A file from before the repeat has no field: the one-shot plays once and goes dark, exactly as it did. */
	@Test
	public void aLayerSavedBeforeTheRepeatPlaysOnce()
	{
		final String old = "{\"effect\":\"LIGHTNING_STRIKE\",\"color1\":\"FFD700\",\"scalePct\":100,"
			+ "\"heightOffset\":0,\"faceOffset\":0,\"spinSpeed\":0,\"bobAmplitude\":0,\"bobPeriodTicks\":50,"
			+ "\"alpha\":-1,\"startPct\":0,\"count\":1,\"enabled\":true}";
		final BeamLayer l = new Gson().fromJson(old, BeamLayer.class);
		assertEquals(0, l.repeatSeconds);
		l.normalize();
		assertEquals("and normalize leaves it that way", 0, l.repeatSeconds);
		final BeamLayer expected = new BeamLayer("LIGHTNING_STRIKE");
		expected.color1 = "FFD700";
		assertEquals("everything else as saved, the repeat off", expected, l);
	}
}
