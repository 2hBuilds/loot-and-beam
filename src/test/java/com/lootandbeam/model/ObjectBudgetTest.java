package com.lootandbeam.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.Test;

/**
 * {@link ObjectBudget#plan}: the one budget rule the renderer and the builder share. Since RuneLite 1.13 (measured
 * in game 2026-12-18) a tile has no object limit, so the rule is ONE POOL of {@link ObjectBudget#POOL} objects per
 * pile, spent in registration order (centre pieces, then ring copies, then overlays), first-fit per copy. Where an
 * object stands costs nothing.
 */
public class ObjectBudgetTest
{
	private static final EffectRecipe PLAIN = EffectRecipe.model(1).build();
	private static final EffectRecipe FLAME = EffectRecipe.model(2).halfCycleOverlay(true).build();

	private final Map<String, EffectRecipe> catalogue = new HashMap<>();
	private final List<BeamLayer> asked = new ArrayList<>();
	/** The catalogue as a plan input, remembering every layer it was asked about. */
	private final Function<BeamLayer, EffectRecipe> recipes = l ->
	{
		asked.add(l);
		return l.effect == null ? null : catalogue.get(l.effect);
	};

	public ObjectBudgetTest()
	{
		catalogue.put("BEAM", PLAIN);
		catalogue.put("ORB", PLAIN);
		catalogue.put("PET", PLAIN);
		catalogue.put("FLAME", FLAME);
		catalogue.put("SMOKE", FLAME);
	}

	/** A centre piece: no orbit radius, so every copy of it parks on the drop tile. */
	private static BeamLayer layer(String effect, int count)
	{
		final BeamLayer l = new BeamLayer(effect);
		l.count = count;
		return l;
	}

	/** A rider: {@code radius} is the ring it circles at, {@code phase} where its first copy stands. */
	private static BeamLayer rider(String effect, int count, int radius, int phase)
	{
		final BeamLayer l = layer(effect, count);
		l.orbitRadius = radius;
		l.orbitPhase = phase;
		return l;
	}

	/** The same rider TURNING, at the catalogue's default pace. */
	private static BeamLayer turning(String effect, int count, int radius, int phase)
	{
		final BeamLayer l = rider(effect, count, radius, phase);
		l.orbitSpeed = BeamLayer.DEFAULT_RING_SPEED;
		return l;
	}

	private ObjectBudget.Plan plan(BeamLayer... layers)
	{
		return ObjectBudget.plan(Arrays.asList(layers), recipes);
	}

	/** A list of {@code n} single-copy beams, each one object. */
	private static BeamLayer[] beams(int n)
	{
		final BeamLayer[] out = new BeamLayer[n];
		for (int i = 0; i < n; i++)
		{
			out[i] = layer("BEAM", 1);
		}
		return out;
	}

	private static BeamLayer[] concat(BeamLayer[] a, BeamLayer... b)
	{
		final BeamLayer[] out = Arrays.copyOf(a, a.length + b.length);
		System.arraycopy(b, 0, out, a.length, b.length);
		return out;
	}

	/** One slot's whole story on one line, so a failing assertion says what the plan did. */
	private static void assertSlot(ObjectBudget.Plan p, int index, boolean drawn, int copies, boolean overlay)
	{
		final ObjectBudget.Slot s = p.slots.get(index);
		assertEquals("slot " + index + " index", index, s.index);
		assertEquals("slot " + index + " drawn: " + s, drawn, s.drawn);
		assertEquals("slot " + index + " copies: " + s, copies, s.copies);
		assertEquals("slot " + index + " overlay: " + s, overlay, s.overlay);
	}

	@Test
	public void thePoolIsSixtyAndTheBuilderOffersTheSame()
	{
		assertEquals("our own budget, set 2026-12-18", 60, ObjectBudget.POOL);
		assertEquals(ObjectBudget.POOL, BeamDefinition.MAX_OBJECTS);
	}

	@Test
	public void nothingPlansNothing()
	{
		final ObjectBudget.Plan empty = ObjectBudget.plan(Collections.<BeamLayer>emptyList(), recipes);
		assertTrue(empty.slots.isEmpty());
		assertEquals(0, empty.used);
		assertEquals(0, empty.riders());
		assertNull(empty.slot(0));
		assertFalse(empty.drawn(0));
		final ObjectBudget.Plan none = ObjectBudget.plan(null, recipes);
		assertTrue("a null list is an empty one", none.slots.isEmpty());
		assertEquals(0, none.used);
		assertTrue("nothing was asked about", asked.isEmpty());
	}

	@Test
	public void nullHiddenAndUnknownLayersAreSkippedAndCostNothing()
	{
		final BeamLayer hidden = layer("BEAM", 3);
		hidden.enabled = false;
		final BeamLayer unknown = layer("NOPE", 2);
		final BeamLayer nameless = new BeamLayer(null);
		final ObjectBudget.Plan p = plan(null, hidden, unknown, nameless, layer("BEAM", 1));
		assertEquals("one slot per layer, nulls included", 5, p.slots.size());
		assertSlot(p, 0, false, 0, false);
		assertSlot(p, 1, false, 0, false);
		assertSlot(p, 2, false, 0, false);
		assertSlot(p, 3, false, 0, false);
		assertSlot(p, 4, true, 1, false);
		assertEquals("only the drawn beam is charged", 1, p.used);
		assertEquals("the recipe is asked once per shown non-null layer, never for a null or hidden one", 3, asked.size());
		assertTrue(asked.contains(unknown));
		assertTrue(asked.contains(nameless));
		assertFalse(asked.contains(hidden));
	}

	@Test
	public void aBeamOfExactlyTheWholePoolRegistersAllOfIt()
	{
		// Seven centre layers of eight copies is 56, plus a four-rider trio on the pile: 60 objects.
		final BeamLayer[] seven = new BeamLayer[7];
		for (int i = 0; i < seven.length; i++)
		{
			seven[i] = layer("BEAM", 8);
		}
		final ObjectBudget.Plan p = plan(concat(seven, rider("PET", 4, 40, 0)));
		for (int i = 0; i < 7; i++)
		{
			assertSlot(p, i, true, 8, false);
		}
		assertSlot(p, 7, true, 4, false);
		assertEquals(ObjectBudget.POOL, p.used);

		final ObjectBudget.Plan sixty = plan(beams(60));
		assertEquals("sixty single beams all draw", 60, sixty.used);
		for (int i = 0; i < 60; i++)
		{
			assertTrue("beam " + i, sixty.drawn(i));
		}
	}

	@Test
	public void anAskOverThePoolIsTrimmedToSixtyCentrePiecesFirst()
	{
		// 8 x 8 centre copies = 64 is already past the pool; a ring of 6 behind them gets nothing at all.
		final BeamLayer[] centre = new BeamLayer[8];
		for (int i = 0; i < centre.length; i++)
		{
			centre[i] = layer("BEAM", 8);
		}
		final ObjectBudget.Plan p = plan(concat(centre, rider("PET", 6, 128, 0)));
		for (int i = 0; i < 7; i++)
		{
			assertSlot(p, i, true, 8, false);
		}
		assertSlot(p, 7, true, 4, false);
		assertSlot(p, 8, false, 0, false);
		assertEquals(ObjectBudget.POOL, p.used);
	}

	@Test
	public void seventyObjectsAreTrimmedToSixtyRidersBeforeCentrePiecesAndOverlaysBeforeCopies()
	{
		// 52 centre copies + 8 outer riders = 60 copies; flames add overlays, which must be the first to go.
		final BeamLayer[] centre = new BeamLayer[6];
		for (int i = 0; i < 5; i++)
		{
			centre[i] = layer("BEAM", 8);
		}
		centre[5] = layer("FLAME", 8); // 48 copies, then the flame's 8 -> 48, riders 8 -> 56 copies, overlay 8 more = 64
		final BeamLayer ring = rider("PET", 8, 128, 0);
		final ObjectBudget.Plan p = plan(concat(centre, ring));
		for (int i = 0; i < 6; i++)
		{
			assertSlot(p, i, true, 8, false);
		}
		assertSlot(p, 6, true, 8, false);
		assertEquals("56 copies; the flame's 8 overlays would be the 64th..71st objects and are dropped whole", 56, p.used);

		// Ask for 70 copies: 8 x 8 + 6 more. Centre pieces are kept, the later ring copies are what is lost.
		final BeamLayer[] big = new BeamLayer[8];
		for (int i = 0; i < 8; i++)
		{
			big[i] = layer("BEAM", 8);
		}
		final BeamLayer ringBig = rider("PET", 6, 40, 0);
		final ObjectBudget.Plan q = plan(concat(big, ringBig));
		int centreCopies = 0;
		for (int i = 0; i < 8; i++)
		{
			centreCopies += q.slots.get(i).copies;
		}
		assertEquals("the pool is spent on the centre pieces in layer order", 60, centreCopies);
		assertSlot(q, 8, false, 0, false);
		assertEquals(60, q.used);
	}

	@Test
	public void anOverlayIsDroppedBeforeAnyCopyIsAndAllOrNothingPerLayer()
	{
		// 57 beams + a flame x3: the copies take 60, there is nothing left for the three overlays.
		final ObjectBudget.Plan tight = plan(concat(beams(57), layer("FLAME", 3)));
		assertSlot(tight, 57, true, 3, false);
		assertEquals(60, tight.used);

		// 56 beams + a flame x2: 58 copies leave exactly two for the flame's two overlays.
		final ObjectBudget.Plan fits = plan(concat(beams(56), layer("FLAME", 2)));
		assertSlot(fits, 56, true, 2, true);
		assertEquals(60, fits.used);

		// 57 beams + a flame x2: 59 copies, one object left for two overlays - all or nothing, so none.
		final ObjectBudget.Plan one = plan(concat(beams(57), layer("FLAME", 2)));
		assertSlot(one, 57, true, 2, false);
		assertEquals(59, one.used);
	}

	@Test
	public void anOverlayNeverCostsACopyThatAnotherLayerAsked()
	{
		// The flame is FIRST, and still gives its overlay up so the 59 beams behind it keep their copies.
		final ObjectBudget.Plan p = plan(concat(new BeamLayer[]{layer("FLAME", 1)}, beams(59)));
		assertSlot(p, 0, true, 1, false);
		for (int i = 1; i <= 59; i++)
		{
			assertTrue("beam " + i, p.drawn(i));
		}
		assertEquals(60, p.used);

		// Riders register before overlays too: the flame's overlay goes, never a rider.
		final ObjectBudget.Plan q = plan(layer("FLAME", 1), rider("PET", 4, 40, 0));
		assertSlot(q, 0, true, 1, true);
		assertSlot(q, 1, true, 4, false);
		final ObjectBudget.Plan r = plan(concat(new BeamLayer[]{layer("FLAME", 1)}, concat(beams(54),
			rider("PET", 5, 128, 0))));
		assertSlot(r, 0, true, 1, false);
		assertEquals("flame 1 + 54 beams + 5 riders = 60 copies, no room for the overlay", 60, r.used);
		assertSlot(r, 55, true, 5, false);
	}

	@Test
	public void overlaysAreGrantedInLayerOrderWhileTheyFit()
	{
		final ObjectBudget.Plan pair = plan(layer("FLAME", 1), layer("SMOKE", 1));
		assertSlot(pair, 0, true, 1, true);
		assertSlot(pair, 1, true, 1, true);
		assertEquals(4, pair.used);

		// 56 beams + two flames x1 -> 58 copies, room for two overlays: one each.
		final ObjectBudget.Plan both = plan(concat(beams(56), layer("FLAME", 1), layer("SMOKE", 1)));
		assertSlot(both, 56, true, 1, true);
		assertSlot(both, 57, true, 1, true);
		// 57 beams + two flames: 59 copies, one object left: the earliest flame keeps its overlay.
		final ObjectBudget.Plan first = plan(concat(beams(57), layer("FLAME", 1), layer("SMOKE", 1)));
		assertSlot(first, 57, true, 1, true);
		assertSlot(first, 58, true, 1, false);
		assertEquals(60, first.used);
	}

	@Test
	public void aCentreOverlayIsGrantedBeforeARidersOverlay()
	{
		// 57 beams + a centre flame + a pile-ring flame x1: 59 copies, one object left, and the centre piece has it.
		final ObjectBudget.Plan p = plan(concat(beams(57), rider("SMOKE", 1, 40, 0),
			layer("FLAME", 1)));
		assertSlot(p, 58, true, 1, true);
		assertSlot(p, 57, true, 1, false);
	}

	@Test
	public void whereARiderStandsCostsNothing()
	{
		// The 1.12 rule charged a slot on each neighbour a ring crossed; now a turning wide ring of eight with
		// an overlay is just sixteen objects of the pool, and a parked one at any phase is the same.
		final ObjectBudget.Plan turn = plan(turning("FLAME", 8, 128, 0));
		assertSlot(turn, 0, true, 8, true);
		assertEquals(16, turn.used);
		assertEquals(8, turn.riders());
		final ObjectBudget.Plan parked = plan(rider("FLAME", 8, 128, 100));
		assertSlot(parked, 0, true, 8, true);
		assertEquals(16, parked.used);
		final ObjectBudget.Plan pile = plan(layer("BEAM", 8), rider("PET", 4, 40, 0),
			turning("PET", 8, 128, 0));
		assertEquals(20, pile.used);
		assertEquals(12, pile.riders());
	}

	@Test
	public void countsAreChargedClampedAndTheLayerIsNotWritten()
	{
		final BeamLayer many = layer("PET", 99);
		final BeamLayer none = layer("BEAM", 0);
		final BeamLayer negative = layer("ORB", -7);
		final ObjectBudget.Plan p = plan(many);
		assertSlot(p, 0, true, BeamLayer.MAX_COUNT, false);
		assertEquals("99 clamps to the whole pool of 60", 60, p.used);
		final ObjectBudget.Plan one = plan(none);
		assertSlot(one, 0, true, 1, false);
		assertEquals(1, one.used);
		final ObjectBudget.Plan full = plan(many, none);
		assertSlot(full, 1, false, 0, false);
		assertEquals("the plan reads, never writes", 99, many.count);
		assertEquals(0, none.count);
		final ObjectBudget.Plan q = plan(negative);
		assertSlot(q, 0, true, 1, false);
		assertEquals(-7, negative.count);
	}

	@Test
	public void ridersCountsOnlyTheRingLayersDrawnCopies()
	{
		final ObjectBudget.Plan p = plan(layer("BEAM", 3), rider("PET", 4, 40, 0),
			rider("PET", 5, 128, 0));
		assertEquals("both rings count", 9, p.riders());
		assertEquals(12, p.used);
		assertFalse(p.slots.get(0).ring);
		assertTrue(p.slots.get(1).ring);
		assertTrue(p.slots.get(2).ring);
	}

	@Test
	public void theSlotsAreOnePerLayerInOrderAndImmutable()
	{
		final ObjectBudget.Plan p = plan(layer("BEAM", 1), layer("FLAME", 2), layer("NOPE", 1));
		assertEquals(3, p.slots.size());
		for (int i = 0; i < 3; i++)
		{
			assertEquals(i, p.slots.get(i).index);
			assertEquals(p.slots.get(i), p.slot(i));
		}
		assertNull(p.slot(-1));
		assertNull(p.slot(3));
		assertEquals(p.slots.get(1).objects(), 4);
		assertEquals(0, p.slots.get(2).objects());
		try
		{
			p.slots.add(null);
			fail("the slot list is read-only");
		}
		catch (UnsupportedOperationException expected)
		{
			// as it should
		}
	}

	/** The items on one tile share the pool: a later beam plans against what is left of it. */
	@Test
	public void aSmallerPoolTrimsInTheSameOrderAndIsClamped()
	{
		final List<BeamLayer> layers = Arrays.asList(rider("PET", 4, 40, 0), layer("FLAME", 3));
		final ObjectBudget.Plan p = ObjectBudget.plan(layers, recipes, 5);
		assertEquals(5, p.used);
		assertEquals("the centre piece first", 3, p.slot(1).copies);
		assertEquals(2, p.slot(0).copies);
		assertFalse("no room for its overlay", p.slot(1).overlay);
		assertEquals(0, ObjectBudget.plan(layers, recipes, 0).used);
		assertEquals(0, ObjectBudget.plan(layers, recipes, -3).used);
		assertEquals(ObjectBudget.plan(layers, recipes).used, ObjectBudget.plan(layers, recipes, 1000).used);
	}

}
