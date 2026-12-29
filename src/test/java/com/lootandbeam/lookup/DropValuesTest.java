package com.lootandbeam.lookup;

import com.lootandbeam.identity.ItemNameIndex;
import com.lootandbeam.lookup.osrswiki.WikiItem;
import com.lootandbeam.lookup.views.DropValues;
import com.lootandbeam.lookup.views.PriceType;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.ItemMapping;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Contract N4 (2026-09-13): where a drop row's gp value comes from. The rule is the Bank Price Movement
 * plugin's, copied rather than re-invented - RuneLite's own guide price
 * ({@code ItemManager.getItemPriceWithSource(id, false)}), read on the CLIENT THREAD, never asked for an id
 * {@code ItemMapping} rewrites, times the row's quantity - and the wiki's own price column behind all of it.
 *
 * <p>Nothing here is on screen and nothing touches a client: the client thread is a stub that records what it
 * was handed and runs it when the test says so, so "the price was read on the client thread" and "the answer
 * came back on the EDT under the sequence it was asked with" are both observable rather than assumed.
 */
public class DropValuesTest
{
	/** Ring of wealth (5) - the id the bank plugin documents: {@code ItemMapping} rewrites it. */
	private static final int RING_OF_WEALTH_5 = 11_980;
	/** The plain ring, which it does not. */
	private static final int RING_OF_WEALTH = 2_572;
	private static final int BONES = 526;
	private static final int COINS = 995;

	private final ItemNameIndex names = mock(ItemNameIndex.class);
	private final ItemManager itemManager = mock(ItemManager.class);
	private final Hop hop = new Hop();
	private final List<Runnable> onEdt = new ArrayList<>();
	private final List<Object[]> answers = new ArrayList<>();

	private DropValues values;

	@Before
	public void setUp()
	{
		when(names.isReady()).thenReturn(true);
		when(names.idsFor(anyString())).thenReturn(new int[0]);
		values = new DropValues(names, itemManager, hop.clientThread, onEdt::add);
	}

	// ---------------------------------------------------------------- the price itself

	/** A row the game can name is worth RuneLite's guide price for one, times what the row drops. */
	@Test
	public void aNamedRowIsPricedAtTheGuidePriceTimesItsQuantity()
	{
		name("Coins", COINS);
		price(COINS, 1);
		name("Bones", BONES);
		price(BONES, 137);

		final WikiItem coins = row("Coins", 250, "250", 3);
		final WikiItem bones = row("Bones", 1, "1", 100);

		final DropValues.Values resolved = resolve(7, coins, bones);

		final DropValues.Value coinValue = resolved.valueOf(coins);
		assertNotNull(coinValue);
		assertEquals("250 coins at 1 gp each", 250L, coinValue.value());
		assertTrue("the game answered for it", coinValue.guide());
		assertEquals("250gp", coinValue.compact());
		assertEquals("1 gp each x 250 - RuneLite guide price", coinValue.tooltip());

		final DropValues.Value bonesValue = resolved.valueOf(bones);
		assertNotNull(bonesValue);
		assertEquals("one lot of bones at 137 gp, not the wiki's 100", 137L, bonesValue.value());
		assertEquals("137gp", bonesValue.compact());
	}

	/** The quantity is a real multiplier, not a decoration: the label is what the drop is WORTH. */
	@Test
	public void theValueIsTheUnitPriceTimesTheQuantity()
	{
		name("Coins", COINS);
		price(COINS, 1);
		final WikiItem coins = row("Coins", 12_500, "10,000-15,000", 1);

		final DropValues.Value value = resolve(1, coins).valueOf(coins);
		assertEquals(12_500L, value.value());
		assertEquals("12.50k", value.compact());
		assertEquals("the tool tip keeps the wiki's own quantity text",
			"1 gp each x 10,000-15,000 - RuneLite guide price", value.tooltip());
	}

	/** A row the wiki gives no quantity for is one of the item, not none of it. */
	@Test
	public void aQuantityOfZeroCountsAsOne()
	{
		name("Bones", BONES);
		price(BONES, 137);
		final WikiItem bones = row("Bones", 0, "", 100);

		final DropValues.Value value = resolve(1, bones).valueOf(bones);
		assertEquals(1L, value.quantity());
		assertEquals(137L, value.value());
		assertEquals("with nothing to quote, the tool tip says the number it used",
			"137 gp each x 1 - RuneLite guide price", value.tooltip());
	}

	// ---------------------------------------------------------------- the fallbacks

	/** A name the game has never heard of falls back to the wiki's own price column, and says so. */
	@Test
	public void anUnknownNameFallsBackToTheWikiColumn()
	{
		final WikiItem mystery = row("Ancient emblem", 1, "1", 4_242);

		final DropValues.Values resolved = resolve(1, mystery);

		assertEquals("nothing was asked of the game", 0, resolved.size());
		final DropValues.Value value = resolved.valueOf(mystery);
		assertNotNull(value);
		assertFalse("and the row knows it is on the wiki's figure", value.guide());
		assertEquals(4_242L, value.value());
		assertEquals("4,242 gp each x 1 - wiki price", value.tooltip());
		verify(itemManager, never()).getItemPriceWithSource(anyInt(), anyBoolean());
	}

	/**
	 * The one carve-out the bank plugin documents: for an id {@code ItemMapping} rewrites, RuneLite answers
	 * the SUM of the mapped tradeable components - another item's price - so it is never asked at all.
	 */
	@Test
	public void anIdItemMappingRewritesIsNeverAskedFor()
	{
		assertNotNull("the fixture rests on it: ItemMapping really rewrites Ring of wealth (5)",
			ItemMapping.map(RING_OF_WEALTH_5));
		assertNull("and really does not rewrite the plain ring", ItemMapping.map(RING_OF_WEALTH));

		name("Ring of wealth (5)", RING_OF_WEALTH_5);
		name("Ring of wealth", RING_OF_WEALTH);
		price(RING_OF_WEALTH_5, 10_832); // what RuneLite would answer: the PLAIN ring's price
		price(RING_OF_WEALTH, 10_832);

		final WikiItem charged = row("Ring of wealth (5)", 1, "1", 13_216);
		final WikiItem plain = row("Ring of wealth", 1, "1", 10_800);

		final DropValues.Values resolved = resolve(1, charged, plain);

		verify(itemManager, never()).getItemPriceWithSource(eq(RING_OF_WEALTH_5), anyBoolean());
		verify(itemManager).getItemPriceWithSource(RING_OF_WEALTH, false);

		final DropValues.Value chargedValue = resolved.valueOf(charged);
		assertFalse("the charged ring is on the wiki's own figure", chargedValue.guide());
		assertEquals(13_216L, chargedValue.value());
		assertTrue("and the plain one is on the game's", resolved.valueOf(plain).guide());
		assertEquals(10_832L, resolved.valueOf(plain).value());
	}

	/** Before the name index has finished building, nothing is asked and every row is the wiki's figure. */
	@Test
	public void nothingIsAskedWhileTheNameIndexIsStillBuilding()
	{
		when(names.isReady()).thenReturn(false);
		name("Coins", COINS);
		// 100 coins, and the wiki's Price column says 100 - that column is the value of the DROP.
		final WikiItem coins = row("Coins", 100, "100", 100);

		final DropValues.Values resolved = resolve(1, coins);

		assertEquals(0, hop.hops);
		verifyNoInteractions(itemManager);
		assertFalse(resolved.valueOf(coins).guide());
		assertEquals(100L, resolved.valueOf(coins).value());
		assertEquals("and the tool tip divides it back out", "1 gp each x 100 - wiki price",
			resolved.valueOf(coins).tooltip());
	}

	/**
	 * The wiki's Price column is ALREADY the value of the whole drop - it moves with the quantity, which is
	 * how it can print a range - so the fallback must NOT multiply it a second time. 21,000 coins are worth
	 * 21,000 gp, not 441 million.
	 */
	@Test
	public void theWikiColumnIsTheDropsValueAndIsNeverMultipliedAgain()
	{
		final WikiItem coins = row("Coins", 21_000, "21,000-30,000", 21_000);

		final DropValues.Value value = resolve(1, coins).valueOf(coins);
		assertEquals(21_000L, value.value());
		assertEquals("21.00k", value.compact());
		assertEquals("1 gp each x 21,000-30,000 - wiki price", value.tooltip());
	}

	/** An item the exchange does not list (a pet) has no guide price: the wiki column stands in. */
	@Test
	public void anItemRuneliteHasNoPriceForFallsBackToo()
	{
		name("Vorki", 21_992);
		price(21_992, 0);
		final WikiItem pet = row("Vorki", 1, "1", 0);

		final DropValues.Values resolved = resolve(1, pet);

		verify(itemManager).getItemPriceWithSource(21_992, false);
		assertNull("no guide price, and the wiki has none either: nothing to show",
			resolved.valueOf(pet));
	}

	/** The wiki's own "no drop" row is not an item; it is never valued and never asked about. */
	@Test
	public void theNothingRowIsNeverValued()
	{
		name("Nothing", 999);
		final WikiItem nothing = row("Nothing", 1, "1", 0);

		assertNull(resolve(1, nothing).valueOf(nothing));
		verifyNoInteractions(itemManager);
	}

	/** A "Not sold" row (the wiki prints -1) has nothing to show either. */
	@Test
	public void aRowWithNoPriceAnywhereHasNoValue()
	{
		final WikiItem unsold = row("Rune bar", 1, "1", -1);
		assertNull(DropValues.Values.EMPTY.valueOf(unsold));
		assertNull(resolve(1, unsold).valueOf(unsold));
	}

	// ---------------------------------------------------------------- the hop

	/** One hop for the whole lookup, and one price read per DISTINCT id however often it is listed. */
	@Test
	public void oneHopPerLookupAndOneReadPerDistinctId()
	{
		name("Bones", BONES);
		price(BONES, 137);
		final WikiItem first = row("Bones", 1, "1", 100);
		final WikiItem second = row("Bones", 5, "5", 100);
		final WikiItem third = row("Bones", 1, "1", 100);

		final DropValues.Values resolved = resolve(1, first, second, third);

		assertEquals("one client-thread hop for the page", 1, hop.hops);
		verify(itemManager, times(1)).getItemPriceWithSource(BONES, false);
		assertEquals("but every row got its own value", 3, resolved.size());
		assertEquals("and the quantities are the rows' own", 685L, resolved.valueOf(second).value());
	}

	/** The price is read on the client thread and the answer is handed over on the EDT, in that order. */
	@Test
	public void thePriceIsReadOnTheClientThreadAndTheAnswerLandsOnTheEdtUnderItsSequence()
	{
		name("Bones", BONES);
		price(BONES, 137);
		final WikiItem bones = row("Bones", 1, "1", 100);

		values.resolve(42, Collections.singletonList(bones), this::record);

		assertEquals("the hop was asked for", 1, hop.pending.size());
		verifyNoInteractions(itemManager);
		assertTrue("and nothing has reached the panel yet", answers.isEmpty());

		hop.run();
		verify(itemManager).getItemPriceWithSource(BONES, false);
		assertTrue("the answer waits for the EDT rather than landing on the client thread",
			answers.isEmpty());
		assertEquals(1, onEdt.size());

		onEdt.remove(0).run();
		assertEquals(1, answers.size());
		assertEquals("the sequence it was asked under travels with the answer", 42, answers.get(0)[0]);
		assertEquals(137L, ((DropValues.Values) answers.get(0)[1]).valueOf(bones).value());
	}

	/** Nothing to ask about still answers - a caller must never wait for something that will not come. */
	@Test
	public void anEmptyLookupAnswersAtOnceWithNothing()
	{
		values.resolve(3, Collections.emptyList(), this::record);
		assertEquals(0, hop.hops);
		assertEquals(1, onEdt.size());
		onEdt.remove(0).run();
		assertEquals(1, answers.size());
		assertEquals(3, answers.get(0)[0]);
		assertEquals(0, ((DropValues.Values) answers.get(0)[1]).size());

		values.resolve(4, null, this::record);
		onEdt.remove(0).run();
		assertEquals(2, answers.size());
	}

	/** A guide price the client throws over is not a failed lookup: that row falls back like any other. */
	@Test
	public void aThrowOutOfTheClientIsJustAMissingPrice()
	{
		name("Bones", BONES);
		when(itemManager.getItemPriceWithSource(BONES, false)).thenThrow(new IllegalStateException("no cache"));
		final WikiItem bones = row("Bones", 1, "1", 100);

		final DropValues.Value value = resolve(1, bones).valueOf(bones);
		assertFalse(value.guide());
		assertEquals(100L, value.value());
	}

	// ---------------------------------------------------------------- the one comparator

	/** Dearest first by VALUE, with everything unpriced after everything priced, in the order given. */
	@Test
	public void theComparatorSortsByValueAndPutsTheUnpricedLast()
	{
		name("Coins", COINS);
		price(COINS, 1);
		final WikiItem coins = row("Coins", 5_000, "5000", 1);          // 5,000 gp of value
		final WikiItem bones = row("Bones", 1, "1", 100);               // the wiki's 100 gp
		final WikiItem unsold = row("Rune bar", 1, "1", -1);
		final WikiItem nothing = row("Nothing", 1, "1", 0);

		final DropValues.Values resolved = resolve(1, coins, bones, unsold, nothing);
		final List<WikiItem> rows = new ArrayList<>(Arrays.asList(bones, unsold, coins, nothing));
		rows.sort(DropValues.dearestFirst(resolved, PriceType.GE));

		assertEquals(Arrays.asList("Coins", "Bones", "Rune bar", "Nothing"), names(rows));
	}

	/** High alch is the wiki's own column, untouched by any of this. */
	@Test
	public void theComparatorLeavesHighAlchToTheWikisAlchColumn()
	{
		name("Coins", COINS);
		price(COINS, 1);
		final WikiItem coins = row("Coins", 5_000, "5000", 1, 0);
		final WikiItem bones = row("Bones", 1, "1", 100, 400);

		final DropValues.Values resolved = resolve(1, coins, bones);
		final List<WikiItem> rows = new ArrayList<>(Arrays.asList(coins, bones));
		rows.sort(DropValues.dearestFirst(resolved, PriceType.HA));

		assertEquals("the alch column decides, not the 5,000 gp of coins",
			Arrays.asList("Bones", "Coins"), names(rows));
	}

	/** With nothing resolved the comparator is the wiki's own figures - the behaviour of before N4. */
	@Test
	public void anEmptyValueMapIsTheWikisOwnOrder()
	{
		final WikiItem coins = row("Coins", 1, "1", 500);
		final WikiItem bones = row("Bones", 1, "1", 100);
		final List<WikiItem> rows = new ArrayList<>(Arrays.asList(bones, coins));
		rows.sort(DropValues.dearestFirst(null, null));
		assertEquals(Arrays.asList("Coins", "Bones"), names(rows));
	}

	// ---------------------------------------------------------------- the pieces under test

	/** A client thread that hands back what it was given, so a test decides when the game answers. */
	private static final class Hop
	{
		private final ClientThread clientThread = mock(ClientThread.class);
		private final List<Runnable> pending = new ArrayList<>();
		private int hops;

		private Hop()
		{
			doAnswer(invocation ->
			{
				hops++;
				pending.add(invocation.getArgument(0));
				return null;
			}).when(clientThread).invoke(any(Runnable.class));
		}

		private void run()
		{
			final List<Runnable> queued = new ArrayList<>(pending);
			pending.clear();
			for (Runnable r : queued)
			{
				r.run();
			}
		}
	}

	/** Asks for every row's value and drains both hops, so the answer is in hand when this returns. */
	private DropValues.Values resolve(int seq, WikiItem... rows)
	{
		values.resolve(seq, Arrays.asList(rows), this::record);
		hop.run();
		while (!onEdt.isEmpty())
		{
			onEdt.remove(0).run();
		}
		assertFalse("nothing answered", answers.isEmpty());
		return (DropValues.Values) answers.get(answers.size() - 1)[1];
	}

	private void record(int seq, DropValues.Values values)
	{
		answers.add(new Object[]{seq, values});
	}

	private void name(String itemName, int... ids)
	{
		when(names.idsFor(itemName)).thenReturn(ids);
	}

	private void price(int id, int gp)
	{
		when(itemManager.getItemPriceWithSource(id, false)).thenReturn((long) gp);
	}

	private static List<String> names(List<WikiItem> rows)
	{
		final List<String> found = new ArrayList<>();
		for (WikiItem row : rows)
		{
			found.add(row.getName());
		}
		return found;
	}

	private static WikiItem row(String name, int quantity, String quantityStr, int exchangePrice)
	{
		return row(name, quantity, quantityStr, exchangePrice, exchangePrice);
	}

	private static WikiItem row(String name, int quantity, String quantityStr, int exchangePrice,
		int alchemyPrice)
	{
		return new WikiItem("https://oldschool.runescape.wiki/images/" + name + ".png", name, quantity,
			quantityStr, "Always", 1.0, exchangePrice, String.valueOf(exchangePrice), alchemyPrice,
			String.valueOf(alchemyPrice));
	}
}
