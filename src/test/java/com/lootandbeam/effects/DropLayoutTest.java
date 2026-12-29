package com.lootandbeam.effects;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import net.runelite.api.coords.WorldPoint;
import org.junit.Test;

/** {@link DropLayout}: rank, big drops, and the two passes over the screen budget and the tile pools. */
public class DropLayoutTest
{
	private static final long BIG = 1_000_000;

	private static DropLayout.Drop drop(int tile, boolean priority, long value, long recency, int wanted)
	{
		return new DropLayout.Drop(new WorldPoint(3200 + tile, 3200, 0), 1, priority, value, recency, wanted);
	}

	private static List<Integer> objects(List<DropLayout.Share> shares)
	{
		return shares.stream().map(s -> s.objects).collect(Collectors.toList());
	}

	private static List<DropLayout.Share> layout(int budget, long bigValue, DropLayout.Drop... drops)
	{
		return DropLayout.layout(Arrays.asList(drops), budget, bigValue);
	}

	@Test
	public void nothingInNothingOut()
	{
		assertTrue(DropLayout.layout(Collections.emptyList(), 75, BIG).isEmpty());
	}

	@Test
	public void priorityRanksFirstThenValueThenTheNewest()
	{
		// Budget 1: exactly one drop is shown, the top of the rank.
		assertEquals(Arrays.asList(0, 1), objects(layout(1, 0, drop(0, false, 900, 2, 1), drop(1, true, 1, 1, 1))));
		assertEquals(Arrays.asList(0, 1), objects(layout(1, 0, drop(0, false, 10, 2, 1), drop(1, false, 11, 1, 1))));
		assertEquals(Arrays.asList(0, 1), objects(layout(1, 0, drop(0, false, 10, 1, 1), drop(1, false, 10, 2, 1))));
		assertEquals(Arrays.asList(1, 0), objects(layout(1, 0, drop(0, true, 10, 1, 1), drop(1, true, 9, 2, 1))));
	}

	@Test
	public void everyDropGetsOneBeforeAnyGetsMore()
	{
		final List<DropLayout.Share> s = layout(10, 0,
			drop(0, false, 3, 1, 8), drop(1, false, 2, 2, 8), drop(2, false, 1, 3, 8));
		assertEquals(Arrays.asList(8, 1, 1), objects(s));
		assertFalse(s.get(0).small);
		assertTrue("left with one of the eight it wanted", s.get(1).small);
		assertFalse("small for want of budget keeps its size", s.get(1).quiet);

		assertEquals(Arrays.asList(8, 3, 1),
			objects(layout(12, 0, drop(0, false, 3, 1, 8), drop(1, false, 2, 2, 8), drop(2, false, 1, 3, 8))));
	}

	@Test
	public void aDropThatWantsOneIsNotSmall()
	{
		assertFalse(layout(5, 0, drop(0, false, 1, 1, 1)).get(0).small);
	}

	@Test
	public void noBudgetAndNothingToDrawShowNothing()
	{
		assertEquals(Arrays.asList(0), objects(layout(0, 0, drop(0, false, 1, 1, 4))));
		assertEquals(Arrays.asList(0, 4), objects(layout(9, 0, drop(0, false, 2, 1, 0), drop(0, false, 1, 2, 4))));
		assertFalse(layout(0, 0, drop(0, false, 1, 1, 4)).get(0).small);
	}

	@Test
	public void oneTileNeverExceedsItsPool()
	{
		assertEquals(Arrays.asList(59, 1, 40), objects(layout(500, 0,
			drop(0, false, 3, 1, 60), drop(0, false, 2, 2, 60), drop(1, false, 1, 3, 40))));

		final List<DropLayout.Drop> pile = new ArrayList<>();
		for (int i = 0; i < 70; i++)
		{
			pile.add(drop(0, false, 100 - i, i, 2));
		}
		final List<Integer> shares = objects(DropLayout.layout(pile, 500, 0));
		assertEquals(60, shares.stream().mapToInt(Integer::intValue).sum());
		assertEquals(0, (int) shares.get(60));
	}

	@Test
	public void aBigDropQuietsItsOwnTileOnly()
	{
		final List<DropLayout.Share> s = layout(75, BIG,
			drop(0, false, BIG, 1, 10), drop(0, false, 5, 2, 10), drop(1, false, 5, 3, 10));
		assertEquals(Arrays.asList(10, 1, 10), objects(s));
		assertTrue(s.get(1).quiet);
		assertTrue(s.get(1).small);
		assertFalse(s.get(0).quiet);
		assertFalse(s.get(2).quiet);
	}

	@Test
	public void twoBigDropsOnOneTileAreBothWhole()
	{
		final List<DropLayout.Share> s = layout(75, BIG,
			drop(0, false, BIG, 1, 10), drop(0, true, 0, 2, 10), drop(0, false, BIG - 1, 3, 10));
		assertEquals(Arrays.asList(10, 10, 1), objects(s));
		assertFalse(s.get(0).quiet);
		assertFalse(s.get(1).quiet);
		assertTrue(s.get(2).quiet);
	}

	@Test
	public void bigDropValueZeroLeavesOnlyPriority()
	{
		assertFalse(layout(75, 0, drop(0, false, BIG * 9, 1, 3), drop(0, false, 5, 2, 3)).get(1).quiet);
		final List<DropLayout.Share> s = layout(75, 0, drop(0, true, 0, 1, 3), drop(0, false, BIG * 9, 2, 3));
		assertTrue(s.get(1).quiet);
		assertEquals(Arrays.asList(3, 1), objects(s));
	}

	@Test
	public void theScreenBudgetHoldsOverManyPiles()
	{
		final List<DropLayout.Drop> piles = new ArrayList<>();
		for (int i = 0; i < 12; i++)
		{
			piles.add(drop(i, false, i, i, 17));
		}
		assertEquals(75, objects(DropLayout.layout(piles, 75, BIG)).stream().mapToInt(Integer::intValue).sum());
	}
}
