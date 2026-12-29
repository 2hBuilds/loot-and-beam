package com.lootandbeam.model;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import com.google.gson.Gson;
import com.lootandbeam.model.OrbitDefinition.Direction;
import com.lootandbeam.model.OrbitDefinition.Lane;
import com.lootandbeam.model.OrbitDefinition.Pattern;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.Test;

/**
 * {@link OrbitDefinition}: the two lanes, what {@link OrbitDefinition#normalize()} writes onto the riders, the
 * phases each {@link Pattern} deals, and the JSON shape the store persists. Pure model, no client.
 */
public class OrbitDefinitionTest
{
	/** The same Gson the store uses for {@link BeamDefinition} - no adapters, plain public fields. */
	private final Gson gson = new Gson();

	// ---------------------------------------------------------------- helpers

	private static BeamLayer rider(String effect)
	{
		final BeamLayer l = new BeamLayer(effect);
		l.count = 1;
		return l;
	}

	private static BeamLayer rider(String effect, int count)
	{
		final BeamLayer l = rider(effect);
		l.count = count;
		return l;
	}

	/** Ring 0 is the old inner lane (radius 40, four places), anything else the old outer one (128, eight). */
	private static Lane newLane(int ring)
	{
		return ring == 0 ? new Lane(40, 4) : new Lane(128, 8);
	}

	private static Lane lane(int ring, Direction direction, int speed, BeamLayer... riders)
	{
		final Lane l = newLane(ring);
		l.direction = direction;
		l.speed = speed;
		l.riders.addAll(Arrays.asList(riders));
		return l;
	}

	private static OrbitDefinition orbit(Lane inner, Lane outer)
	{
		final OrbitDefinition o = OrbitDefinition.newCustom("orbit");
		o.rings.add(inner);
		o.rings.add(outer);
		return o;
	}

	/** Every phase the lane deals, layer by layer, flattened - what the whole circle looks like. */
	private static List<Integer> allPhases(List<int[]> phases)
	{
		final List<Integer> out = new ArrayList<>();
		for (int[] p : phases)
		{
			for (int phase : p)
			{
				out.add(phase);
			}
		}
		return out;
	}

	private static List<Integer> boxed(int... values)
	{
		final List<Integer> out = new ArrayList<>();
		for (int v : values)
		{
			out.add(v);
		}
		return out;
	}

	// ---------------------------------------------------------------- normalize: the lane writes itself onto its riders

	@Test
	public void normalizeWritesTheLaneRadiusAndTheSignedSpeedOntoEveryRider()
	{
		final OrbitDefinition o = orbit(
			lane(0, Direction.CLOCKWISE, 8, rider("OLMLET", 3)),
			lane(1, Direction.COUNTERCLOCKWISE, 16, rider("ROCKY"), rider("BEAVER")));
		o.normalize();

		assertEquals(40, o.ring(0).riders.get(0).orbitRadius);
		assertEquals("clockwise is the constant's sign", Lane.CLOCKWISE_SIGN * 8, o.ring(0).riders.get(0).orbitSpeed);
		for (BeamLayer r : o.ring(1).riders)
		{
			assertEquals(128, r.orbitRadius);
			assertEquals("counterclockwise is the other one", -Lane.CLOCKWISE_SIGN * 16, r.orbitSpeed);
		}
		assertEquals(40, o.ring(0).radius);
		assertEquals(128, o.ring(1).radius);
	}

	/** A lane taken out of its orbit knows its own radius, so a builder snapshot normalizes the same way. */
	@Test
	public void aLaneNormalizesOntoItsOwnRadiusWithoutItsOrbit()
	{
		final Lane l = lane(1, Direction.CLOCKWISE, 4, rider("ROCKY"));
		l.normalize();
		assertEquals(128, l.riders.get(0).orbitRadius);

		final Lane wide = new Lane(300, 6);
		wide.riders.add(rider("ROCKY"));
		wide.normalize();
		assertEquals(300, wide.riders.get(0).orbitRadius);
	}

	@Test
	public void aRingsRadiusAndPlacesAreClampedIntoRange()
	{
		final Lane tiny = new Lane(-9, 0);
		tiny.normalize();
		assertEquals(BeamLayer.MIN_ORBIT_RADIUS, tiny.radius);
		assertEquals(Lane.MIN_PLACES, tiny.places);
		final Lane huge = new Lane(99999, 999);
		huge.normalize();
		assertEquals(BeamLayer.MAX_ORBIT_RADIUS, huge.radius);
		assertEquals(Lane.MAX_PLACES, huge.places);
		assertEquals(60, Lane.MAX_PLACES);
		assertEquals(512, huge.radius);
		assertTrue(huge.hasSlotMap());
		assertEquals(60, huge.slotMap().length);
	}

	@Test
	public void anOrbitHoldsAtMostSixRings()
	{
		assertEquals(6, OrbitDefinition.MAX_RINGS);
		final OrbitDefinition o = OrbitDefinition.newCustom("many");
		for (int i = 0; i < 9; i++)
		{
			o.rings.add(new Lane(OrbitDefinition.SIZES[i % OrbitDefinition.SIZES.length] + (i >= 7 ? 1 : 0), 4));
		}
		o.normalize();
		assertEquals(6, o.rings.size());
		assertNull("ring() refuses a seventh", o.ring(6));
	}

	@Test
	public void twoRingsNeverShareARadius()
	{
		final OrbitDefinition o = OrbitDefinition.newCustom("twins");
		o.rings.add(new Lane(128, 8));
		o.rings.add(new Lane(128, 8));
		o.rings.add(new Lane(40, 4));
		o.normalize();
		assertEquals(128, o.rings.get(0).radius);
		assertEquals("the repeat moves to the first size nobody uses so far", 40, o.rings.get(1).radius);
		assertEquals("and the next repeat after it", 96, o.rings.get(2).radius);
		final Set<Integer> seen = new HashSet<>();
		for (Lane l : o.rings)
		{
			assertTrue("radius " + l.radius + " is used once", seen.add(l.radius));
		}
	}

	@Test
	public void ringGrowsTheListWithDefaultRings()
	{
		final OrbitDefinition o = new OrbitDefinition();
		assertEquals(40, o.ring(0).radius);
		assertEquals(4, o.ring(0).places);
		assertEquals(128, o.ring(1).radius);
		assertEquals(8, o.ring(1).places);
		assertEquals("the next size nobody uses", 96, o.ring(2).radius);
		assertEquals(3, o.rings.size());
		assertNull(o.ring(-1));
	}

	@Test
	public void resizingARingKeepsEachCopyNearItsAngle()
	{
		final Lane l = lane(0, Direction.CLOCKWISE, 8, rider("A", 2), rider("B", 1));
		l.normalize();
		assertArrayEquals(new String[]{"A", "A", null, "B"}, l.slotMap());
		assertTrue(l.resize(8));
		assertEquals(8, l.places);
		assertArrayEquals("the copies keep their angles", new String[]{"A", null, "A", null, null, null, "B", null},
			l.slotMap());
		assertFalse("same size again changes nothing", l.resize(8));
		l.normalize();
		assertEquals(2, l.riders.get(0).count);
		assertEquals(512, l.riders.get(0).copyPhases[1]);
		assertEquals(1536, l.riders.get(1).copyPhases[0]);
		assertTrue(l.resize(2));
		l.normalize();
		assertEquals(2, l.places);
		assertEquals("only two places are left for three copies", 2, l.riderCount());
		l.resize(0);
		assertEquals("never fewer than one place", 1, l.places);
	}

	/** A stray radius from a hand-edited or pre-orbit file is the lane's, not its own. */
	@Test
	public void normalizeSnapsAStrayRiderRadiusOntoItsLane()
	{
		final BeamLayer stray = rider("ROCKY");
		stray.orbitRadius = 59;
		final OrbitDefinition o = orbit(newLane(0), lane(1, Direction.CLOCKWISE, 8, stray));
		o.normalize();
		assertEquals(128, stray.orbitRadius);
	}

	@Test
	public void normalizeTruncatesARingAtItsPlacesAndAtEightLayers()
	{
		final Lane inner = newLane(0);
		final Lane outer = newLane(1);
		final Lane wide = new Lane(256, 20);
		for (int i = 0; i < 12; i++)
		{
			inner.riders.add(rider("IN" + i));
			outer.riders.add(rider("OUT" + i));
			wide.riders.add(rider("WIDE" + i));
		}
		final OrbitDefinition o = orbit(inner, outer);
		o.rings.add(wide);
		o.normalize();

		assertEquals("four places, four layers", 4, o.ring(0).riders.size());
		assertEquals("eight places, eight layers", 8, o.ring(1).riders.size());
		assertEquals("twenty places, still at most eight layers", Lane.MAX_RING_LAYERS, o.ring(2).riders.size());
		assertEquals("the first four are the ones kept", "IN3", o.ring(0).riders.get(3).effect);
		assertEquals("OUT7", o.ring(1).riders.get(7).effect);
		assertEquals(4, o.ring(0).maxLayers());
		assertEquals(8, o.ring(1).maxLayers());
	}

	@Test
	public void anIdleLaneParksItsRidersAtSpeedZero()
	{
		final OrbitDefinition o = orbit(
			lane(0, Direction.IDLE, 16, rider("OLMLET", 3)), newLane(1));
		o.normalize();
		assertEquals(0, o.ring(0).signedSpeed());
		assertEquals("parked, but still on its ring", 40, o.ring(0).riders.get(0).orbitRadius);
		assertEquals(0, o.ring(0).riders.get(0).orbitSpeed);
		assertEquals("the pace it would turn at is remembered", 16, o.ring(0).speed);
	}

	/** A pre-orbit file's "Parked" ring speed (0) is a parked lane, not a lane crawling at nothing. */
	@Test
	public void aLaneWithNoPaceAtAllIsParkedAtTheDefaultPace()
	{
		final Lane l = lane(0, Direction.CLOCKWISE, 0, rider("OLMLET"));
		l.normalize();
		assertEquals(Direction.IDLE, l.direction);
		assertEquals(OrbitDefinition.DEFAULT_SPEED, l.speed);
		assertEquals(0, l.riders.get(0).orbitSpeed);
	}

	@Test
	public void normalizeDropsRidersThatNameNothingAndFillsTheGaps()
	{
		final Lane l = newLane(0);
		l.riders.add(null);
		l.riders.add(new BeamLayer());
		l.riders.add(rider(""));
		l.riders.add(rider("OLMLET"));
		l.direction = null;
		l.pattern = null;
		final OrbitDefinition o = new OrbitDefinition();
		o.rings.add(l);
		o.rings.add(null);
		o.custom = true;
		o.normalize();

		assertEquals(1, o.ring(0).riders.size());
		assertEquals("OLMLET", o.ring(0).riders.get(0).effect);
		assertEquals(Direction.CLOCKWISE, o.ring(0).direction);
		assertEquals(Pattern.GROUPED, o.ring(0).pattern);
		assertEquals("a missing ring is simply not there", 1, o.rings.size());
		assertEquals("Custom orbit", o.name);
	}

	@Test
	public void normalizeClampsThePaceToWhatTheRendererAccepts()
	{
		final Lane l = lane(0, Direction.CLOCKWISE, 9999, rider("OLMLET"));
		l.normalize();
		assertEquals(BeamLayer.MAX_ORBIT_SPEED, l.speed);
		assertEquals(Lane.CLOCKWISE_SIGN * BeamLayer.MAX_ORBIT_SPEED, l.riders.get(0).orbitSpeed);
	}

	/**
	 * The SLOT MAP owns the phases now (J1), so normalize writes them rather than leaving them: a lane with no
	 * map of its own places its riders once, onto the nearest free slots, and a phase that stood between two
	 * places moves onto one. A saved orbit carries its map, so it loads back exactly as it was saved - the round
	 * trip below.
	 */
	@Test
	public void normalizeMovesAStrayPhaseOntoASlot()
	{
		final BeamLayer r = rider("OLMLET", 2);
		r.orbitPhase = 700;
		final OrbitDefinition o = orbit(lane(0, Direction.CLOCKWISE, 8, r), newLane(1));
		o.normalize();
		assertEquals("the deal of two copies is 0 and 1024, which ARE slots 0 and 2", 0, r.orbitPhase);
		assertArrayEquals(new int[]{0, 1024}, r.copyPhases);
		assertArrayEquals("and the map says the same", new String[]{"OLMLET", null, "OLMLET", null}, o.ring(0).slotMap());

		final OrbitDefinition again = o.copy();
		again.normalize();
		assertEquals("a placed orbit does not move again", o, again);
		assertArrayEquals(new int[]{0, 1024}, again.ring(0).riders.get(0).copyPhases);
	}

	// ---------------------------------------------------------------- copy, empty, equality

	@Test
	public void copyIsDeepAndKeepsTheIdentity()
	{
		final OrbitDefinition o = orbit(
			lane(0, Direction.CLOCKWISE, 8, rider("OLMLET", 3)),
			lane(1, Direction.COUNTERCLOCKWISE, 16, rider("ROCKY", 2)));
		o.ring(0).pattern = Pattern.SHUFFLED;
		o.ring(0).seed = 42;
		o.normalize();

		final OrbitDefinition c = o.copy();
		assertEquals(o.id, c.id);
		assertEquals(o, c);
		assertNotSame(o.ring(0), c.ring(0));
		assertNotSame(o.ring(0).riders, c.ring(0).riders);
		assertNotSame(o.ring(0).riders.get(0), c.ring(0).riders.get(0));
		assertEquals(Pattern.SHUFFLED, c.ring(0).pattern);
		assertEquals(42, c.ring(0).seed);
		assertEquals(128, c.ring(1).radius);

		o.ring(0).riders.get(0).scalePct = 77;
		o.ring(1).riders.add(rider("BEAVER"));
		o.ring(0).seed = 9;
		assertEquals("the copy does not follow the original", 100, c.ring(0).riders.get(0).scalePct);
		assertEquals(1, c.ring(1).riders.size());
		assertEquals(42, c.ring(0).seed);
	}

	@Test
	public void copyAsCustomTakesANewIdAndRecordsWhereItCameFrom()
	{
		final OrbitDefinition stock = new OrbitDefinition();
		stock.id = "OLMLET";
		stock.name = "Olmlet";
		stock.ring(0).riders.add(rider("OLMLET", 3));
		stock.normalize();

		final OrbitDefinition mine = stock.copyAsCustom("Trio");
		assertNotEquals(stock.id, mine.id);
		assertEquals("Trio", mine.name);
		assertTrue(mine.custom);
		assertEquals("OLMLET", mine.createdFrom);
		assertEquals("the same riders", stock, mine);
		assertNotSame(stock.ring(0).riders.get(0), mine.ring(0).riders.get(0));

		final OrbitDefinition again = mine.copyAsCustom("Trio 2");
		assertEquals("provenance stays the stock one", "OLMLET", again.createdFrom);
	}

	@Test
	public void anOrbitIsEmptyWhenNeitherLaneWouldDrawARider()
	{
		final OrbitDefinition o = OrbitDefinition.newCustom("empty");
		assertTrue(o.isEmpty());

		final BeamLayer hidden = rider("OLMLET");
		hidden.enabled = false;
		o.ring(0).riders.add(hidden);
		assertTrue("a hidden rider draws nothing", o.isEmpty());
		assertEquals(0, o.ring(0).riderCount());

		o.ring(1).riders.add(rider("ROCKY", 4));
		assertFalse(o.isEmpty());
		assertEquals(4, o.ring(1).riderCount());
	}

	@Test
	public void equalityIsTheTwoLanesAndNotTheName()
	{
		final OrbitDefinition a = orbit(
			lane(0, Direction.CLOCKWISE, 8, rider("OLMLET", 3)), newLane(1));
		final OrbitDefinition b = orbit(
			lane(0, Direction.CLOCKWISE, 8, rider("OLMLET", 3)), newLane(1));
		a.normalize();
		b.normalize();
		b.name = "another name";
		assertEquals(a, b);
		assertEquals(a.hashCode(), b.hashCode());

		b.ring(0).direction = Direction.COUNTERCLOCKWISE;
		assertNotEquals("a direction is content", a, b);
		b.ring(0).direction = Direction.CLOCKWISE;
		b.ring(0).seed = 7;
		assertNotEquals("so is the roll a shuffle deals from", a, b);
		b.ring(0).seed = 0;
		b.ring(1).riders.add(rider("ROCKY"));
		assertNotEquals("so is the other lane", a, b);
	}

	@Test
	public void allRidersReadsInnerLaneFirstThenOuter()
	{
		final OrbitDefinition o = orbit(
			lane(0, Direction.CLOCKWISE, 8, rider("OLMLET", 3)),
			lane(1, Direction.CLOCKWISE, 8, rider("ROCKY"), rider("BEAVER")));
		o.normalize();
		final List<BeamLayer> all = o.allRiders();
		assertEquals(3, all.size());
		assertEquals("OLMLET", all.get(0).effect);
		assertEquals("ROCKY", all.get(1).effect);
		assertEquals("BEAVER", all.get(2).effect);
		assertEquals("the live layers, in a new list", o.ring(0).riders.get(0), all.get(0));
	}

	@Test
	public void ringIIsTheIthRingOfTheOrbit()
	{
		final OrbitDefinition o = OrbitDefinition.newCustom("lanes");
		final Lane second = o.ring(1);
		assertSame(o.rings.get(0), o.ring(0));
		assertSame(o.rings.get(1), second);
		assertSame(second, o.ring(1));
	}

	// ---------------------------------------------------------------- speeds

	@Test
	public void speedsAreThreeMagnitudesAndNearestSnapsOntoThem()
	{
		assertArrayEquals(new int[]{4, 8, 16}, OrbitDefinition.SPEEDS);
		assertEquals("a new ring turns at Slow", OrbitDefinition.SPEEDS[0], OrbitDefinition.DEFAULT_SPEED);
		assertEquals("nothing slower than Slow", 4, OrbitDefinition.nearestSpeed(0));
		assertEquals(4, OrbitDefinition.nearestSpeed(3));
		assertEquals("a tie goes to the slower one", 4, OrbitDefinition.nearestSpeed(6));
		assertEquals(8, OrbitDefinition.nearestSpeed(7));
		assertEquals(8, OrbitDefinition.nearestSpeed(12));
		assertEquals(16, OrbitDefinition.nearestSpeed(13));
		assertEquals("nothing faster than Fast", 16, OrbitDefinition.nearestSpeed(999));
		assertEquals("the sign is the direction's, not the speed's", 16, OrbitDefinition.nearestSpeed(-16));
		assertEquals("a nonsense magnitude snaps rather than overflowing", 16,
			OrbitDefinition.nearestSpeed(Integer.MIN_VALUE));
	}

	@Test
	public void directionReadsAndWritesTheSignOfAStoredSpeed()
	{
		assertEquals(Direction.IDLE, Direction.of(0));
		assertEquals(Direction.CLOCKWISE, Direction.of(Lane.CLOCKWISE_SIGN * 8));
		assertEquals(Direction.COUNTERCLOCKWISE, Direction.of(-Lane.CLOCKWISE_SIGN * 8));
		assertEquals(0, Direction.IDLE.sign());
		assertEquals(Lane.CLOCKWISE_SIGN, Direction.CLOCKWISE.sign());
		assertEquals(-Lane.CLOCKWISE_SIGN, Direction.COUNTERCLOCKWISE.sign());
	}

	// ---------------------------------------------------------------- phases: the patterns

	/** However many riders a lane carries, they are spaced evenly - the pattern only says who stands where. */
	@Test
	public void everyPatternSpacesTheWholeLaneEvenly()
	{
		for (Pattern pattern : Pattern.values())
		{
			for (int n = 1; n <= 8; n++)
			{
				final Lane l = newLane(1);
				l.pattern = pattern;
				l.seed = n;
				for (int i = 0; i < n; i++)
				{
					l.riders.add(rider("R" + i));
				}
				final List<Integer> phases = allPhases(Lane.phasesFor(l));
				assertEquals(pattern + " with " + n + " riders", n, phases.size());
				final List<Integer> expected = new ArrayList<>();
				for (int i = 0; i < n; i++)
				{
					expected.add(i * BeamLayer.FULL_TURN / n);
				}
				Collections.sort(phases);
				assertEquals(pattern + " with " + n + " riders", expected, phases);
			}
		}
	}

	/** One layer of three copies is the common case: the same three places {@link BeamLayer#copyPhase} gives. */
	@Test
	public void aLoneTrioStandsWhereTheRendererPutsIt()
	{
		final Lane l = lane(0, Direction.CLOCKWISE, 8, rider("OLMLET", 3));
		final int[] phases = Lane.phasesFor(l).get(0);
		assertArrayEquals(new int[]{0, 682, 1365}, phases);

		final BeamLayer r = l.riders.get(0);
		r.orbitPhase = phases[0];
		assertEquals(phases[1], r.copyPhase(1));
		assertEquals(phases[2], r.copyPhase(2));
	}

	@Test
	public void groupedKeepsEachLayersCopiesTogether()
	{
		final Lane l = lane(0, Direction.CLOCKWISE, 8, rider("A", 3), rider("B", 3));
		l.pattern = Pattern.GROUPED;
		final List<int[]> phases = Lane.phasesFor(l);
		assertEquals(2, phases.size());
		assertArrayEquals(new int[]{0, 341, 682}, phases.get(0));
		assertArrayEquals(new int[]{1024, 1365, 1706}, phases.get(1));
	}

	@Test
	public void alternatingDealsRoundRobin()
	{
		final Lane l = lane(1, Direction.CLOCKWISE, 8, rider("A", 2), rider("B", 2));
		l.pattern = Pattern.ALTERNATING;
		final List<int[]> phases = Lane.phasesFor(l);
		assertArrayEquals(new int[]{0, 1024}, phases.get(0));
		assertArrayEquals(new int[]{512, 1536}, phases.get(1));
	}

	@Test
	public void alternatingLetsTheLongerLayersLeftoversFillTheRest()
	{
		final Lane l = lane(1, Direction.CLOCKWISE, 8, rider("A", 3), rider("B", 1));
		l.pattern = Pattern.ALTERNATING;
		final List<int[]> phases = Lane.phasesFor(l);
		assertArrayEquals("A takes slots 0, 2 and 3", new int[]{0, 1024, 1536}, phases.get(0));
		assertArrayEquals("B takes slot 1", new int[]{512}, phases.get(1));
	}

	@Test
	public void shuffledIsThePermutationOneSeedAlwaysDeals()
	{
		final Lane a = lane(1, Direction.CLOCKWISE, 8, rider("A", 3), rider("B", 3));
		a.pattern = Pattern.SHUFFLED;
		a.seed = 5;
		final Lane b = a.copy();

		final List<int[]> first = Lane.phasesFor(a);
		final List<int[]> again = Lane.phasesFor(b);
		for (int i = 0; i < first.size(); i++)
		{
			assertArrayEquals("the same seed deals the same hand", first.get(i), again.get(i));
		}

		final Lane grouped = a.copy();
		grouped.pattern = Pattern.GROUPED;
		final List<Integer> shuffledPhases = allPhases(first);
		final List<Integer> groupedPhases = allPhases(Lane.phasesFor(grouped));
		assertEquals("every copy still has a place", groupedPhases.size(), shuffledPhases.size());
		assertEquals("and it is one of the grouped places", boxed(0, 341, 682, 1024, 1365, 1706),
			sorted(shuffledPhases));
		assertEquals("each layer keeps its copies", 3, first.get(0).length);
		assertEquals(3, first.get(1).length);

		boolean anyDifferent = false;
		for (int seed = 0; seed < 20 && !anyDifferent; seed++)
		{
			final Lane other = a.copy();
			other.seed = seed;
			anyDifferent = !Arrays.equals(first.get(0), Lane.phasesFor(other).get(0));
		}
		assertTrue("another seed deals another hand", anyDifferent);
	}

	@Test
	public void aHiddenRiderHoldsNoPlaceAndTheRestCloseUp()
	{
		final BeamLayer hidden = rider("B", 3);
		hidden.enabled = false;
		final Lane l = lane(0, Direction.CLOCKWISE, 8, rider("A", 2), hidden, rider("C", 2));
		final List<int[]> phases = Lane.phasesFor(l);
		assertEquals("one entry per layer, in layer order", 3, phases.size());
		assertArrayEquals(new int[]{0, 512}, phases.get(0));
		assertArrayEquals("nothing for the hidden one", new int[0], phases.get(1));
		assertArrayEquals(new int[]{1024, 1536}, phases.get(2));
	}

	@Test
	public void anEmptyLaneDealsNothing()
	{
		assertTrue(Lane.phasesFor(null).isEmpty());
		assertTrue(Lane.phasesFor(newLane(0)).isEmpty());

		final BeamLayer hidden = rider("A");
		hidden.enabled = false;
		final Lane all = lane(0, Direction.CLOCKWISE, 8, hidden);
		final List<int[]> phases = Lane.phasesFor(all);
		assertEquals(1, phases.size());
		assertArrayEquals(new int[0], phases.get(0));
	}

	/** An unnormalized count from disk is dealt as the renderer would read it, so no place is dealt twice. */
	@Test
	public void anImpossibleCopyCountIsDealtAsTheRendererReadsIt()
	{
		final Lane l = lane(0, Direction.CLOCKWISE, 8, rider("A", 99), rider("B", 0));
		final List<int[]> phases = Lane.phasesFor(l);
		assertEquals(BeamLayer.MAX_COUNT, phases.get(0).length);
		assertEquals(1, phases.get(1).length);
		assertEquals(BeamLayer.MAX_COUNT + 1, allPhases(phases).size());
	}

	// ---------------------------------------------------------------- the slot map (J1)

	@Test
	public void aRingHoldsAsManyPlacesAsItIsGivenAtFixedAngles()
	{
		assertEquals(4, Lane.PILE_PLACES);
		assertEquals("one per neighbour", 8, Lane.AROUND_PLACES);
		assertEquals("a layer may hold every object of the pool", ObjectBudget.POOL, BeamLayer.MAX_COUNT);
		assertEquals(4, newLane(0).slotCount());
		assertEquals(8, newLane(1).slotCount());
		assertEquals(60, new Lane(512, 60).slotCount());

		for (int k = 0; k < 4; k++)
		{
			assertEquals("inner slot " + k, k * 512, Lane.slotAngle(k, 4));
		}
		for (int k = 0; k < 8; k++)
		{
			assertEquals("outer slot " + k, k * 256, Lane.slotAngle(k, 8));
		}
		assertEquals(1536, newLane(0).slotAngle(3));
		assertEquals("past the last place wraps round the circle", 0, Lane.slotAngle(8, 8));
		assertEquals("and so does a place before the first", 1792, Lane.slotAngle(-1, 8));
		assertEquals("sixty places, two thousand and forty-eight JAU: 34 a place", 34, Lane.slotAngle(1, 60));
	}

	/** The map is what the riders say: count, copy phases and the first copy's phase, gaps and all. */
	@Test
	public void normalizeReadsTheSlotMapOntoTheRiders()
	{
		final Lane l = lane(1, Direction.CLOCKWISE, 8, rider("A"), rider("B"));
		l.slots = new String[]{"A", null, "B", null, "A", null, null, "A"};
		l.normalize();

		final BeamLayer a = l.riders.get(0);
		final BeamLayer b = l.riders.get(1);
		assertEquals("the slots it holds are its copies", 3, a.count);
		assertArrayEquals("their angles, in slot order", new int[]{0, 1024, 1792}, a.copyPhases);
		assertEquals("and the first of them is the layer's phase", 0, a.orbitPhase);
		assertEquals(1, b.count);
		assertArrayEquals(new int[]{512}, b.copyPhases);
		assertEquals(512, b.orbitPhase);
		assertEquals("what the renderer reads, copy by copy", 1024, a.copyPhase(1));
		assertArrayEquals("4 of the 8 places are taken", new String[]{"A", null, "B", null, "A", null, null, "A"},
			l.slotMap());
		assertArrayEquals(new int[]{0, 4, 7}, l.slotsOf("A"));
		assertArrayEquals(new int[0], l.slotsOf("NOBODY"));
		assertEquals("A", l.holder(0));
		assertNull(l.holder(1));
		assertNull("outside the lane is nobody", l.holder(99));
		assertTrue(l.isFree(1));
		assertFalse(l.isFree(0));
		assertFalse("outside the lane is not free either", l.isFree(8));
	}

	@Test
	public void normalizeDropsARiderTheMapDoesNotName()
	{
		final Lane l = lane(0, Direction.CLOCKWISE, 8, rider("A"), rider("GHOST"));
		l.slots = new String[]{"A", null, null, null};
		l.normalize();
		assertEquals("a rider with nowhere to stand is not a rider", 1, l.riders.size());
		assertEquals("A", l.riders.get(0).effect);
	}

	/** A slot holds a NAME, so one lane carries one layer per effect: the first takes every slot of that name. */
	@Test
	public void normalizeMergesASecondLayerOfTheSameEffect()
	{
		final BeamLayer first = rider("A", 1);
		first.scalePct = 40;
		final BeamLayer second = rider("A", 1);
		second.scalePct = 90;
		final Lane l = lane(0, Direction.CLOCKWISE, 8, first, second);
		l.slots = new String[]{"A", "A", null, null};
		l.normalize();

		assertEquals(1, l.riders.size());
		assertSame("the first layer is the one kept", first, l.riders.get(0));
		assertEquals("with both places", 2, first.count);
		assertArrayEquals(new int[]{0, 512}, first.copyPhases);
		assertEquals("and its own settings", 40, first.scalePct);
	}

	@Test
	public void normalizeClearsASlotNamingAnEffectNoRiderCarries()
	{
		final Lane l = lane(0, Direction.CLOCKWISE, 8, rider("A"));
		l.slots = new String[]{"A", "GONE", "", null};
		l.normalize();
		assertArrayEquals("an orphan place is an empty place", new String[]{"A", null, null, null}, l.slotMap());
	}

	/**
	 * A lane written before the slot rings has no map: it is placed ONCE, by the deal it was saved with snapped
	 * onto the nearest place, and carries the map from then on.
	 */
	@Test
	public void aLaneWithNoMapIsPlacedByItsDealAndKeepsIt()
	{
		final Lane l = lane(0, Direction.CLOCKWISE, 8, rider("OLMLET", 3));
		assertFalse("nothing on disk before 2026-09-08 had one", l.hasSlotMap());
		l.normalize();

		assertTrue(l.hasSlotMap());
		assertArrayEquals("0, 682 and 1365 snap onto slots 0, 1 and 3",
			new String[]{"OLMLET", "OLMLET", null, "OLMLET"}, l.slotMap());
		assertEquals("no copy is lost", 3, l.riders.get(0).count);
		assertArrayEquals(new int[]{0, 512, 1536}, l.riders.get(0).copyPhases);

		final String[] placed = l.slotMap();
		l.normalize();
		assertArrayEquals("and it is not placed again", placed, l.slotMap());
	}

	/** Two copies that snap onto one place cannot share it: the second takes the next free place. */
	@Test
	public void aCopyThatLandsOnATakenPlaceMovesToTheNextFreeOne()
	{
		final BeamLayer a = rider("A", 1);
		a.orbitPhase = 100;    // slot 0
		final BeamLayer b = rider("B", 1);
		b.orbitPhase = 130;    // slot 0 as well
		final Lane l = newLane(0);
		l.riders.add(a);
		l.riders.add(b);
		l.pattern = null;      // no deal of its own: normalize fills the defaults first
		l.normalize();
		assertArrayEquals("the deal spaces them, so they take 0 and 2", new String[]{"A", null, "B", null},
			l.slotMap());
		assertEquals(0, a.orbitPhase);
		assertEquals(1024, b.orbitPhase);
	}

	/** The pile holds four: a legacy lane with more copies than places loses the surplus as it is placed. */
	@Test
	public void aLaneWithMoreCopiesThanPlacesLosesTheSurplus()
	{
		final Lane l = lane(0, Direction.CLOCKWISE, 8, rider("A", 3), rider("B", 3));
		l.normalize();
		for (int k = 0; k < Lane.PILE_PLACES; k++)
		{
			assertFalse("place " + k + " is taken", l.isFree(k));
		}
		assertEquals("three of A and one of B: six copies do not fit four places",
			3, l.riders.get(0).count);
		assertEquals(1, l.riders.get(1).count);
		assertEquals("nothing is left without a place", 4, l.riderCount());
	}

	/** A hidden rider holds no place in the deal, so it is placed by the places it already stood on. */
	@Test
	public void aHiddenRiderIsPlacedWhereItStoodAndKeepsItsSlots()
	{
		final BeamLayer hidden = rider("B", 1);
		hidden.enabled = false;
		hidden.orbitPhase = 1024;
		final Lane l = lane(0, Direction.CLOCKWISE, 8, rider("A", 2), hidden);
		l.normalize();

		assertEquals("hiding a rider never loses it", 2, l.riders.size());
		assertArrayEquals("the shown pair is dealt slots 0 and 2, so B's own place is taken and it moves to 3",
			new String[]{"A", null, "A", "B"}, l.slotMap());
		assertEquals(2, l.riders.get(0).count);
		assertEquals(1, hidden.count);
		assertArrayEquals(new int[]{1536}, hidden.copyPhases);
		assertEquals("and it draws nothing while it is hidden", 2, l.riderCount());
	}

	@Test
	public void putAndClearMoveOneCopyAndTheRestFollowOnNormalize()
	{
		final Lane l = lane(1, Direction.CLOCKWISE, 8, rider("A", 2));
		l.normalize();
		assertArrayEquals(new int[]{0, 1024}, l.riders.get(0).copyPhases);

		l.put(5, "A");
		l.clear(0);
		l.normalize();
		assertArrayEquals(new int[]{1024, 1280}, l.riders.get(0).copyPhases);
		assertEquals(1024, l.riders.get(0).orbitPhase);
		assertEquals(2, l.riders.get(0).count);

		l.put(1, "");
		l.put(99, "A");
		l.put(-1, "A");
		assertArrayEquals("a blank name clears, and a place outside the lane is not a place",
			new String[]{null, null, null, null, "A", "A", null, null}, l.slotMap());

		l.clear(4);
		l.clear(5);
		l.normalize();
		assertEquals("its last place gone, the rider goes with it", 0, l.riders.size());
		assertTrue(l.isEmpty());
	}

	@Test
	public void putEvenlySpreadsTheCopiesRoundTheRing()
	{
		final Lane eight = new Lane(128, 8);
		assertEquals(4, eight.putEvenly("A", 4));
		assertArrayEquals(new String[]{"A", null, "A", null, "A", null, "A", null}, eight.slotMap());
		assertEquals("a second effect takes the places between", 4, eight.putEvenly("B", 4));
		assertArrayEquals(new String[]{"A", "B", "A", "B", "A", "B", "A", "B"}, eight.slotMap());

		final Lane wide = new Lane(128, 18);
		assertEquals(4, wide.putEvenly("A", 4));
		final String[] expected = new String[18];
		for (int k : new int[]{0, 4, 9, 13})
		{
			expected[k] = "A";
		}
		assertArrayEquals(expected, wide.slotMap());
	}

	@Test
	public void putEvenlyFallsBackToTheFirstFreePlaces()
	{
		// Only 1, 2, 3, 6 and 7 free: neither every-second-place spread is open.
		final Lane scattered = new Lane(128, 8);
		// put() makes the slot map on a fresh lane.
		for (int k : new int[]{0, 4, 5})
		{
			scattered.put(k, "X");
		}
		assertEquals(4, scattered.putEvenly("A", 4));
		assertArrayEquals(new String[]{"X", "A", "A", "A", "X", "X", "A", null}, scattered.slotMap());

		final Lane small = newLane(0);
		assertEquals("only what fits", 4, small.putEvenly("A", 6));
		assertArrayEquals(new String[]{"A", "A", "A", "A"}, small.slotMap());

		final Lane one = newLane(0);
		one.put(0, "X");
		assertEquals(1, one.putEvenly("A", 1));
		assertArrayEquals(new String[]{"X", "A", null, null}, one.slotMap());
	}

	@Test
	public void putEvenlyTakesThePlacesInOrderAndStopsWhenTheLaneIsFull()
	{
		final Lane l = newLane(0);
		assertEquals(3, l.putEvenly("A", 3));
		assertArrayEquals(new String[]{"A", "A", "A", null}, l.slotMap());
		assertEquals("only one place is left", 1, l.putEvenly("B", 3));
		assertArrayEquals(new String[]{"A", "A", "A", "B"}, l.slotMap());
		assertEquals("and then none", 0, l.putEvenly("C", 1));
		assertEquals(0, l.putEvenly(null, 2));
		assertEquals(0, l.putEvenly("", 2));
		assertEquals(0, l.putEvenly("C", 0));

		l.clearSlots();
		assertArrayEquals(new String[Lane.PILE_PLACES], l.slotMap());
		assertTrue("clearing keeps the map, it does not take it away", l.hasSlotMap());
	}

	/** The quick fill re-paints the map with the pets already there and the copies they already have (J4). */
	@Test
	public void fillRepaintsTheMapWithoutAddingOrLosingACopy()
	{
		final Lane l = lane(0, Direction.CLOCKWISE, 8, rider("A", 2), rider("B", 1));
		l.normalize();
		assertArrayEquals("grouped by default", new String[]{"A", "A", null, "B"}, l.slotMap());

		l.fill(Pattern.ALTERNATING);
		assertEquals("the fill is remembered", Pattern.ALTERNATING, l.pattern);
		assertArrayEquals(new String[]{"A", "B", null, "A"}, l.slotMap());
		assertEquals("no copy added or lost", 2, l.riders.get(0).count);
		assertEquals(1, l.riders.get(1).count);
		assertArrayEquals(new int[]{0, 1536}, l.riders.get(0).copyPhases);
		assertArrayEquals(new int[]{512}, l.riders.get(1).copyPhases);

		l.fill(Pattern.GROUPED);
		assertArrayEquals("and back again", new String[]{"A", "A", null, "B"}, l.slotMap());
		l.fill(null);
		assertEquals("a null pattern keeps the one it has - the Shuffle again button", Pattern.GROUPED, l.pattern);
		assertArrayEquals(new String[]{"A", "A", null, "B"}, l.slotMap());
	}

	@Test
	public void fillShufflesTheSamePlacesForOneSeed()
	{
		final Lane a = lane(1, Direction.CLOCKWISE, 8, rider("A", 3), rider("B", 3));
		a.seed = 5;
		a.normalize();
		final Lane b = a.copy();

		a.fill(Pattern.SHUFFLED);
		b.fill(Pattern.SHUFFLED);
		assertArrayEquals("the same seed paints the same map", a.slotMap(), b.slotMap());
		assertEquals("six places taken, three each", 3, a.slotsOf("A").length);
		assertEquals(3, a.slotsOf("B").length);
		assertEquals(3, a.riders.get(0).count);
		assertEquals(3, a.riders.get(1).count);
	}

	/** One pet in every place of a ring is the most copies a layer may draw there - up to the whole pool of sixty. */
	@Test
	public void aLayerMayHoldEveryPlaceOfARing()
	{
		final Lane l = lane(1, Direction.CLOCKWISE, 8, rider("ROCKY", 1));
		l.slots = new String[]{"ROCKY", "ROCKY", "ROCKY", "ROCKY", "ROCKY", "ROCKY", "ROCKY", "ROCKY"};
		l.normalize();
		assertEquals(8, l.riders.get(0).count);
		assertArrayEquals(new int[]{0, 256, 512, 768, 1024, 1280, 1536, 1792}, l.riders.get(0).copyPhases);
		assertEquals(8, l.riderCount());

		final Lane sixty = new Lane(384, 60);
		sixty.riders.add(rider("ROCKY", 1));
		sixty.slots = new String[60];
		Arrays.fill(sixty.slots, "ROCKY");
		sixty.normalize();
		assertEquals(BeamLayer.MAX_COUNT, sixty.riders.get(0).count);
		assertEquals(60, sixty.riderCount());
		assertEquals(384, sixty.riders.get(0).orbitRadius);
	}

	@Test
	public void copyTakesItsOwnSlotMap()
	{
		final Lane l = lane(0, Direction.CLOCKWISE, 8, rider("A", 2));
		l.normalize();
		final Lane c = l.copy();
		assertArrayEquals(l.slotMap(), c.slotMap());
		l.put(3, "A");
		assertNull("the copy does not follow the original", c.holder(3));
	}

	// ---------------------------------------------------------------- JSON

	@Test
	public void jsonRoundTripKeepsTheSlotMap()
	{
		final OrbitDefinition o = orbit(
			lane(0, Direction.CLOCKWISE, 8, rider("OLMLET", 1), rider("ROCKY", 1)),
			lane(1, Direction.CLOCKWISE, 8, rider("BEAVER", 2)));
		o.ring(0).slots = new String[]{"ROCKY", null, null, "OLMLET"};
		o.ring(1).slots = new String[]{null, "BEAVER", null, null, null, null, "BEAVER", null};
		o.normalize();

		final String json = gson.toJson(o);
		assertTrue("the map is in the file: " + json, json.contains("\"slots\""));
		final OrbitDefinition back = gson.fromJson(json, OrbitDefinition.class);
		assertTrue("and it comes back whole, before any normalize", back.ring(0).hasSlotMap() && back.ring(1).hasSlotMap());
		back.normalize();

		assertEquals(o, back);
		assertArrayEquals(new String[]{"ROCKY", null, null, "OLMLET"}, back.ring(0).slotMap());
		assertArrayEquals(new int[]{1536}, back.ring(0).riders.get(0).copyPhases);
		assertArrayEquals("the gap is kept, not closed up", new int[]{256, 1536},
			back.ring(1).riders.get(0).copyPhases);
		assertEquals(2, back.ring(1).riders.get(0).count);
	}

	/** A file written before the slot rings has no map at all, and is placed as it loads. */
	@Test
	public void aJsonOrbitWithoutASlotMapIsPlacedOnLoad()
	{
		final String json = "{\"id\":\"x\",\"custom\":true,\"inner\":{\"mode\":\"ON_PILE\",\"direction\":\"CLOCKWISE\","
			+ "\"speed\":8,\"pattern\":\"GROUPED\",\"riders\":[{\"effect\":\"OLMLET\",\"count\":3,\"orbitRadius\":40}]}}";
		final OrbitDefinition o = gson.fromJson(json, OrbitDefinition.class);
		assertNull(o.inner.slots);
		assertFalse(o.inner.hasSlotMap());
		o.normalize();
		assertTrue(o.ring(0).hasSlotMap() && o.ring(1).hasSlotMap());
		assertArrayEquals(new String[]{"OLMLET", "OLMLET", null, "OLMLET"}, o.ring(0).slotMap());
		assertArrayEquals("eight empty places for the lane that was not in the file at all",
			new String[8], o.ring(1).slotMap());
		assertEquals(3, o.ring(0).riders.get(0).count);
	}

	/** A file written before the rings: two fixed lanes, `inner` and `outer`, each with its `mode` and its riders. */
	@Test
	public void anOldTwoLaneJsonLoadsAsRingsOneAndTwo()
	{
		final String json = "{\"id\":\"old\",\"name\":\"Old orbit\",\"custom\":true,"
			+ "\"inner\":{\"mode\":\"ON_PILE\",\"riders\":[{\"effect\":\"OLMLET\",\"count\":3,\"orbitRadius\":40,"
			+ "\"orbitSpeed\":8}],\"slots\":[\"OLMLET\",\"OLMLET\",null,\"OLMLET\"],\"direction\":\"CLOCKWISE\",\"speed\":8,"
			+ "\"pattern\":\"GROUPED\",\"seed\":0},"
			+ "\"outer\":{\"mode\":\"AROUND\",\"riders\":[{\"effect\":\"ROCKY\",\"count\":2,\"orbitRadius\":128,"
			+ "\"orbitSpeed\":-16},{\"effect\":\"BEAVER\",\"count\":1,\"orbitRadius\":128,\"orbitSpeed\":-16}],"
			+ "\"direction\":\"COUNTERCLOCKWISE\",\"speed\":16,\"pattern\":\"SHUFFLED\",\"seed\":11}}";
		final OrbitDefinition o = gson.fromJson(json, OrbitDefinition.class);
		o.normalize();

		assertEquals(2, o.rings.size());
		assertNull(o.inner);
		assertNull(o.outer);
		final Lane one = o.ring(0);
		final Lane two = o.ring(1);
		assertEquals("ring 1 is the old inner lane", 40, one.radius);
		assertEquals(4, one.places);
		assertEquals(Direction.CLOCKWISE, one.direction);
		assertEquals(8, one.speed);
		assertArrayEquals(new String[]{"OLMLET", "OLMLET", null, "OLMLET"}, one.slotMap());
		assertEquals(3, one.riders.get(0).count);
		assertEquals(40, one.riders.get(0).orbitRadius);
		assertEquals("ring 2 is the old outer lane", 128, two.radius);
		assertEquals(8, two.places);
		assertEquals(Direction.COUNTERCLOCKWISE, two.direction);
		assertEquals(16, two.speed);
		assertEquals(Pattern.SHUFFLED, two.pattern);
		assertEquals(11, two.seed);
		assertEquals(2, two.riders.size());
		assertEquals("ROCKY", two.riders.get(0).effect);
		assertEquals(2, two.riders.get(0).count);
		assertEquals(-Lane.CLOCKWISE_SIGN * 16, two.riders.get(0).orbitSpeed);
		assertEquals(128, two.riders.get(1).orbitRadius);

		final String saved = gson.toJson(o);
		assertTrue("a new save uses the new shape: " + saved,
			saved.contains("\"rings\"") && !saved.contains("\"inner\"") && !saved.contains("\"outer\""));
		final OrbitDefinition again = gson.fromJson(saved, OrbitDefinition.class);
		again.normalize();
		assertEquals("and it reads back the same", o, again);
	}

	@Test
	public void jsonRoundTripKeepsEveryRing()
	{
		final OrbitDefinition o = orbit(
			lane(0, Direction.CLOCKWISE, 8, rider("OLMLET", 3)),
			lane(1, Direction.COUNTERCLOCKWISE, 16, rider("ROCKY", 2), rider("BEAVER")));
		o.name = "Trio and friends";
		o.createdFrom = "OLMLET";
		o.ring(1).pattern = Pattern.SHUFFLED;
		o.ring(1).seed = 11;
		o.normalize();

		final String json = gson.toJson(o);
		final OrbitDefinition back = gson.fromJson(json, OrbitDefinition.class);
		back.normalize();

		assertEquals(o.id, back.id);
		assertEquals("Trio and friends", back.name);
		assertTrue(back.custom);
		assertEquals("OLMLET", back.createdFrom);
		assertEquals(o, back);
		assertEquals(40, back.ring(0).radius);
		assertEquals(128, back.ring(1).radius);
		assertEquals(Direction.COUNTERCLOCKWISE, back.ring(1).direction);
		assertEquals(16, back.ring(1).speed);
		assertEquals(Pattern.SHUFFLED, back.ring(1).pattern);
		assertEquals(11, back.ring(1).seed);
		assertEquals(3, back.ring(0).riders.get(0).count);
		assertEquals(-Lane.CLOCKWISE_SIGN * 16, back.ring(1).riders.get(0).orbitSpeed);
		assertEquals("no ids in the file, only catalogue names", "ROCKY", back.ring(1).riders.get(0).effect);
		assertTrue("the shape is plain fields: " + json, json.contains("\"rings\"") && !json.contains("\"inner\"") && !json.contains("\"outer\""));
	}

	/** A file written before a field existed, and one written by hand: normalize fills every gap. */
	@Test
	public void aSparseJsonObjectLoadsAsAnEmptyClockwiseOrbit()
	{
		final OrbitDefinition o = gson.fromJson("{\"id\":\"x\",\"custom\":true}", OrbitDefinition.class);
		o.normalize();
		assertTrue(o.rings.isEmpty());
		assertEquals(40, o.ring(0).radius);
		assertEquals(128, o.ring(1).radius);
		assertEquals(Direction.CLOCKWISE, o.ring(0).direction);
		assertEquals(OrbitDefinition.DEFAULT_SPEED, o.ring(0).speed);
		assertEquals(Pattern.GROUPED, o.ring(0).pattern);
		assertTrue(o.isEmpty());
		assertEquals("Custom orbit", o.name);
	}

	// ---------------------------------------------------------------- the storage bounds (G11)

	@Test
	public void aFlatDefinitionHoldsTheCentreHalfAndEveryRing()
	{
		assertEquals(10, BeamDefinition.MAX_CENTRE_LAYERS);
		assertEquals(58, BeamDefinition.MAX_LAYERS);
		assertEquals("the bench and a legacy preset hold every half at once",
			BeamDefinition.MAX_CENTRE_LAYERS + OrbitDefinition.MAX_RINGS * Lane.MAX_RING_LAYERS,
			BeamDefinition.MAX_LAYERS);
		assertEquals("a full bench of single copies is just inside the pool", 58,
			Math.min(BeamDefinition.MAX_LAYERS, BeamDefinition.MAX_OBJECTS));
	}

	@Test
	public void aFlatDefinitionOfBothHalvesIsNotTruncated()
	{
		final BeamDefinition d = BeamDefinition.newCustom("composed");
		for (int i = 0; i < BeamDefinition.MAX_CENTRE_LAYERS; i++)
		{
			d.layers.add(new BeamLayer("CENTRE" + i));
		}
		final OrbitDefinition o = OrbitDefinition.newCustom("full");
		for (int ring = 0; ring < OrbitDefinition.MAX_RINGS; ring++)
		{
			final Lane lane = o.ring(ring);
			lane.places = Lane.MAX_RING_LAYERS;
			for (int i = 0; i < Lane.MAX_RING_LAYERS; i++)
			{
				lane.riders.add(rider("R" + ring + "_" + i));
			}
		}
		o.normalize();
		d.layers.addAll(o.allRiders());
		d.normalize();

		assertEquals(BeamDefinition.MAX_LAYERS, d.layers.size());
		assertEquals("CENTRE0", d.layers.get(0).effect);
		assertEquals("ring 1 before ring 2", "R0_0", d.layers.get(BeamDefinition.MAX_CENTRE_LAYERS).effect);
		assertEquals("R5_7", d.layers.get(BeamDefinition.MAX_LAYERS - 1).effect);
	}

	private static List<Integer> sorted(List<Integer> values)
	{
		final List<Integer> out = new ArrayList<>(values);
		Collections.sort(out);
		return out;
	}
}
