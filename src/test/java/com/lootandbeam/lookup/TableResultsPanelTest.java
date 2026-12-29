package com.lootandbeam.lookup;

import com.lootandbeam.LootAndBeamConfig;
import com.lootandbeam.identity.ItemNameIndex;
import com.lootandbeam.lookup.osrswiki.DropTableSection;
import com.lootandbeam.lookup.osrswiki.WikiItem;
import com.lootandbeam.lookup.views.DropValues;
import com.lootandbeam.lookup.views.PriceType;
import com.lootandbeam.lookup.views.SortOption;
import com.lootandbeam.lookup.views.TableResultsPanel;
import com.lootandbeam.lookup.views.ViewOption;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.game.ItemManager;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import org.junit.Test;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Contract N1 (2026-09-11): the Drops tab can be read dearest first instead of in wiki order.
 *
 * <p>Two halves. {@link SortOption#apply} is the rule itself - dearest first by the price the row is
 * SHOWING, stable, and everything with no price to show below everything that has one - and it is pinned
 * here on one sub-table of six rows that carries every awkward case at once: two rows of the same price, a
 * "Not sold" row, a 0 gp row and the wiki's own "Nothing" row. The other half is the wiring: a real
 * {@link TableResultsPanel} draws its rows in that order, in the list view and in the grid, and never
 * re-orders the sub-tables themselves.
 *
 * <p>GE and HA are deliberately in conflict in the six rows below: a sort that reads the wrong price cannot
 * pass both. {@code DEFAULT} hands back the scraper's own array, untouched - that is what "wiki order"
 * means, and it is what every existing user sees.
 *
 * <p>Off-screen and off-network. The list view's rows swallow a failed picture download themselves, so a
 * null http client is enough for them; the grid's cells hand the client straight to {@code Util.downloadImage},
 * so the grid test passes a mock whose {@code newCall} answers with a {@link Call} that is never executed.
 */
public class TableResultsPanelTest
{
	// One sub-table in wiki order, with both prices on every row. The GE order and the HA order differ.
	private static final WikiItem BONES = item("Bones", 100, 50);
	private static final WikiItem COINS = item("Coins", 500, 10);
	private static final WikiItem FEATHER = item("Feather", 100, 300);
	/** "Not sold": the wiki prints no exchange price for it, but it alchs. */
	private static final WikiItem RUNE_BAR = item("Rune bar", -1, 200);
	/** The wiki's own "no drop" row. */
	private static final WikiItem NOTHING = item("Nothing", 0, 0);
	/** Worth 0 gp either way. */
	private static final WikiItem CLUE = item("Clue scroll", 0, 0);

	private static final WikiItem[] WIKI_ORDER = {BONES, COINS, FEATHER, RUNE_BAR, NOTHING, CLUE};

	private static final String DROPS = "100% drops";
	private static final String WEAPONS = "Weapons";

	private static final WikiItem SCIMITAR = item("Rune scimitar", 15000, 9000);
	private static final WikiItem DAGGER = item("Iron dagger", 30, 20);
	private static final WikiItem AXE = item("Steel axe", 200, 120);

	private static final WikiItem[] WEAPON_ROWS = {SCIMITAR, DAGGER, AXE};

	// ---------------------------------------------------------------- the rule

	@Test
	public void priceSortsByTheExchangePriceWhenTheTableIsShowingGePrices()
	{
		assertOrder(new WikiItem[]{COINS, BONES, FEATHER, RUNE_BAR, NOTHING, CLUE},
			SortOption.PRICE.apply(WIKI_ORDER, PriceType.GE));
	}

	@Test
	public void priceSortsByTheAlchemyPriceWhenTheTableIsShowingHighAlch()
	{
		assertOrder(new WikiItem[]{FEATHER, RUNE_BAR, BONES, COINS, NOTHING, CLUE},
			SortOption.PRICE.apply(WIKI_ORDER, PriceType.HA));
	}

	/** Two rows of the same price are a tie, and a tie is decided by the wiki, not by the sort. */
	@Test
	public void rowsOfTheSamePriceKeepWikiOrder()
	{
		final WikiItem[] sorted = SortOption.PRICE.apply(WIKI_ORDER, PriceType.GE);
		assertSame("Bones is above Feather on the page, and both are 100 gp", BONES, sorted[1]);
		assertSame(FEATHER, sorted[2]);
	}

	/** "Not sold", 0 gp and "Nothing" all sort the same way: below everything priced, in wiki order. */
	@Test
	public void everyRowWithNoPriceToShowGoesLastInWikiOrder()
	{
		final WikiItem[] sorted = SortOption.PRICE.apply(WIKI_ORDER, PriceType.GE);
		assertOrder(new WikiItem[]{RUNE_BAR, NOTHING, CLUE}, Arrays.copyOfRange(sorted, 3, 6));
	}

	/**
	 * The wiki's "Nothing" row is not an item. Whatever a page prints beside it, it belongs with the rows
	 * that have no price rather than at the head of the table.
	 */
	@Test
	public void theNothingRowIsNeverSortedUpAmongThePricedRows()
	{
		final WikiItem pricedNothing = item("Nothing", 999_999, 999_999);
		final WikiItem[] rows = {pricedNothing, BONES};
		assertOrder(new WikiItem[]{BONES, pricedNothing}, SortOption.PRICE.apply(rows, PriceType.GE));
		assertOrder(new WikiItem[]{BONES, pricedNothing}, SortOption.PRICE.apply(rows, PriceType.HA));
	}

	/** Wiki order is the scraper's own array, not a copy of it: byte for byte the behaviour of today. */
	@Test
	public void defaultHandsBackTheVeryArrayItWasGiven()
	{
		assertSame(WIKI_ORDER, SortOption.DEFAULT.apply(WIKI_ORDER, PriceType.GE));
		assertSame(WIKI_ORDER, SortOption.DEFAULT.apply(WIKI_ORDER, PriceType.HA));
	}

	/**
	 * The sorted rows are a COPY. The array belongs to the scraped drop table, and pressing the toggle a
	 * second time has to find wiki order still in it.
	 */
	@Test
	public void sortingDoesNotTouchTheTableItWasHanded()
	{
		final WikiItem[] rows = WIKI_ORDER.clone();
		final WikiItem[] sorted = SortOption.PRICE.apply(rows, PriceType.GE);
		assertOrder(WIKI_ORDER, rows);
		assertOrder(WIKI_ORDER, SortOption.DEFAULT.apply(rows, PriceType.GE));
		assertSame(COINS, sorted[0]);
	}

	@Test
	public void anEmptyOrSingleRowTableIsHandedBackUntouched()
	{
		final WikiItem[] empty = new WikiItem[0];
		final WikiItem[] one = {BONES};
		assertSame(empty, SortOption.PRICE.apply(empty, PriceType.GE));
		assertSame(one, SortOption.PRICE.apply(one, PriceType.GE));
		assertSame(null, SortOption.PRICE.apply(null, PriceType.GE));
	}

	/** A null price type is the config's own default, GE - the panel must never fall over on one. */
	@Test
	public void aMissingPriceTypeReadsAsTheGePrice()
	{
		assertOrder(SortOption.PRICE.apply(WIKI_ORDER, PriceType.GE),
			SortOption.PRICE.apply(WIKI_ORDER, null));
	}

	// ---------------------------------------------------------------- the panel

	/**
	 * The rows inside each sub-table are sorted; the sub-tables themselves, their order and their headers
	 * are not. Two sub-tables, so a sort that leaked across them would show.
	 */
	@Test
	public void theListViewDrawsEverySubTableSortedAndInItsOwnPlace() throws Exception
	{
		onEdt(() ->
		{
			final Cfg config = new Cfg();
			assertEquals(
				Arrays.asList(DROPS, "Bones", "Coins", "Feather", "Rune bar", "Nothing", "Clue scroll",
					WEAPONS, "Rune scimitar", "Iron dagger", "Steel axe"),
				drawn(panel(config, ViewOption.LIST, SortOption.DEFAULT, null)));

			assertEquals(
				Arrays.asList(DROPS, "Coins", "Bones", "Feather", "Rune bar", "Nothing", "Clue scroll",
					WEAPONS, "Rune scimitar", "Steel axe", "Iron dagger"),
				drawn(panel(config, ViewOption.LIST, SortOption.PRICE, null)));
		});
	}

	/** The same array reaches the grid cells, so the grid reads in the same order as the list. */
	@Test
	public void theGridViewIsSortedTheSameWay() throws Exception
	{
		final OkHttpClient http = mock(OkHttpClient.class);
		when(http.newCall(any(Request.class))).thenReturn(mock(Call.class));

		onEdt(() ->
		{
			final Cfg config = new Cfg();
			assertEquals(
				Arrays.asList(DROPS, "Bones", "Coins", "Feather", "Rune bar", "Nothing", "Clue scroll",
					WEAPONS, "Rune scimitar", "Iron dagger", "Steel axe"),
				drawn(panel(config, ViewOption.GRID, SortOption.DEFAULT, http)));

			assertEquals(
				Arrays.asList(DROPS, "Coins", "Bones", "Feather", "Rune bar", "Nothing", "Clue scroll",
					WEAPONS, "Rune scimitar", "Steel axe", "Iron dagger"),
				drawn(panel(config, ViewOption.GRID, SortOption.PRICE, http)));
		});
	}

	/** The sort follows the price the panel is SHOWING, which is the config's price type. */
	@Test
	public void theTableIsSortedByThePriceTypeTheRowsAreShowing() throws Exception
	{
		onEdt(() ->
		{
			final Cfg config = new Cfg();
			config.priceType = PriceType.HA;
			assertEquals(
				Arrays.asList(DROPS, "Feather", "Rune bar", "Bones", "Coins", "Nothing", "Clue scroll",
					WEAPONS, "Rune scimitar", "Steel axe", "Iron dagger"),
				drawn(panel(config, ViewOption.LIST, SortOption.PRICE, null)));
		});
	}

	/** A panel built with the default sort (the wiki's own order, what upstream built) is the panel of today. */
	@Test
	public void theDefaultSortIsTheWikisOwnOrder() throws Exception
	{
		onEdt(() ->
		{
			final TableResultsPanel panel = new TableResultsPanel(new Cfg(), null, sections(),
				ViewOption.LIST, new JButton(), new JButton(), 0, null, SortOption.DEFAULT, null, null);
			assertEquals(
				Arrays.asList(DROPS, "Bones", "Coins", "Feather", "Rune bar", "Nothing", "Clue scroll",
					WEAPONS, "Rune scimitar", "Iron dagger", "Steel axe"),
				drawn(panel));
		});
	}

	// ---------------------------------------------------------------- "All drops by value" (N4)

	/**
	 * Contract N4 (2026-09-13), the user's own words: "a sort by gp value that ignores all groups and just
	 * displays all drops from that npc sorted by gp value". The sub-tables go, their rows are merged into ONE
	 * table under its own header, and the whole lot is dearest first with the priceless rows at the bottom.
	 */
	@Test
	public void valueMergesTheVisibleSubTablesIntoOneHeadedTable() throws Exception
	{
		onEdt(() ->
		{
			// The two sub-table headers are in what drawn() looks for, so their absence from this list is
			// the assertion that they are gone with the sub-tables themselves.
			assertEquals(
				Arrays.asList(TableResultsPanel.ALL_BY_VALUE_HEADER,
					"Rune scimitar", "Coins", "Steel axe", "Bones", "Feather", "Iron dagger",
					"Rune bar", "Nothing", "Clue scroll"),
				drawn(panel(new Cfg(), ViewOption.LIST, SortOption.VALUE, null)));
		});
	}

	/** The grid reads the merged table in the same order, from the same array. */
	@Test
	public void theMergedTableIsTheSameInTheGrid() throws Exception
	{
		final OkHttpClient http = mock(OkHttpClient.class);
		when(http.newCall(any(Request.class))).thenReturn(mock(Call.class));

		onEdt(() -> assertEquals(
			Arrays.asList(TableResultsPanel.ALL_BY_VALUE_HEADER,
				"Rune scimitar", "Coins", "Steel axe", "Bones", "Feather", "Iron dagger",
				"Rune bar", "Nothing", "Clue scroll"),
			drawn(panel(new Cfg(), ViewOption.GRID, SortOption.VALUE, http))));
	}

	/**
	 * Contract N4: a grid cell shows its price in its tool tip and nowhere else, so that line is where the
	 * compact gp value goes - the same text the list row draws under the quantity.
	 */
	@Test
	public void aGridCellsPriceLineIsTheCompactGpValue() throws Exception
	{
		final OkHttpClient http = mock(OkHttpClient.class);
		when(http.newCall(any(Request.class))).thenReturn(mock(Call.class));

		onEdt(() ->
		{
			final String tip = tooltipOf(panel(new Cfg(), ViewOption.GRID, SortOption.DEFAULT, http),
				"Rune scimitar");
			assertNotNull("the cell has a tool tip", tip);
			assertTrue("15,000 gp reads as 15.00k, not 15,000gp: " + tip, tip.contains(">15.00k<"));
		});
	}

	/** The merge rule itself: every visible row, dearest first, the priceless ones last in wiki order. */
	@Test
	public void theMergeIsDearestFirstWithThePricelessRowsLast()
	{
		assertEquals(
			Arrays.asList("Rune scimitar", "Coins", "Steel axe", "Bones", "Feather", "Iron dagger",
				"Rune bar", "Nothing", "Clue scroll"),
			names(TableResultsPanel.mergeByValue(tables(), null, null, PriceType.GE)));
	}

	/** A sub-table the filter popover has hidden is not in the merged table either. */
	@Test
	public void aHiddenSubTableStaysOutOfTheMergedTable()
	{
		final Set<String> hidden = new HashSet<>(Collections.singletonList(WEAPONS));
		assertEquals(
			Arrays.asList("Coins", "Bones", "Feather", "Rune bar", "Nothing", "Clue scroll"),
			names(TableResultsPanel.mergeByValue(tables(), hidden, null, PriceType.GE)));

		hidden.add(DROPS);
		assertEquals("everything hidden is nothing to draw", Collections.emptyList(),
			names(TableResultsPanel.mergeByValue(tables(), hidden, null, PriceType.GE)));
	}

	/**
	 * The same item in two sub-tables is two drops - two quantities, two rarities - so both rows stand. The
	 * dearer of the two is above the other, because a value is a property of the ROW and not of the item.
	 */
	@Test
	public void duplicateRowsAreKeptAndPricedOneByOne()
	{
		final WikiItem oneCoin = stack("Coins", 1);
		final WikiItem aHundredCoins = stack("Coins", 100);
		final Map<String, WikiItem[]> tables = new LinkedHashMap<>();
		tables.put(DROPS, new WikiItem[]{oneCoin});
		tables.put(WEAPONS, new WikiItem[]{aHundredCoins, DAGGER});

		assertEquals("both rows stand, and each is worth its own quantity",
			Arrays.asList("Coins", "Iron dagger", "Coins"),
			names(TableResultsPanel.mergeByValue(tables, null, null, PriceType.GE)));
	}

	/** High alch is the wiki's alch column here too, exactly as it is inside a sub-table. */
	@Test
	public void theMergedTableFollowsHighAlchWhenThePanelIsShowingIt()
	{
		assertEquals(
			Arrays.asList("Rune scimitar", "Feather", "Rune bar", "Steel axe", "Bones", "Iron dagger",
				"Coins", "Nothing", "Clue scroll"),
			names(TableResultsPanel.mergeByValue(tables(), null, null, PriceType.HA)));
	}

	// ---------------------------------------------------------------- the values reach the boxes (N4)

	/**
	 * Contract N4: "{@code apply} keeps its per-sub-table contract for PRICE (now sorting on the LIVE value
	 * where one exists, wiki value otherwise)". The two rows below are in one order by the wiki's column and
	 * the other by what the client answered, so a sort that reads the wrong figure cannot pass - and the row
	 * has to PRINT the figure it was sorted by, or the table reads as though it were sorted wrong.
	 */
	@Test
	public void priceSortsAndLabelsByTheValueTheClientAnswered() throws Exception
	{
		// Wiki: Coins 500, Bones 100. The game: Bones 5,000, Coins 1. Every honest answer is reversed.
		final DropValues.Values resolved = resolved(new WikiItem[]{BONES, COINS},
			new String[]{"Bones", "Coins"}, new int[]{526, 995}, new int[]{5_000, 1});

		onEdt(() ->
		{
			final TableResultsPanel panel = valuedPanel(SortOption.PRICE, resolved);
			assertEquals(Arrays.asList(DROPS, "Bones", "Coins"), drawn(panel));
			final List<String> labels = allLabels(panel);
			assertTrue("the row prints the value it was sorted by: " + labels, labels.contains("5.00k"));
			assertTrue("and the cheap one its own: " + labels, labels.contains("1gp"));
		});
	}

	/**
	 * The same values on a box built in WIKI order - which is what a tab switch, a filter change and a view
	 * switch all build after the client has answered. Before N4's fix those rebuilds handed the boxes nothing
	 * and every row fell back to the wiki's column, so a table that was showing guide values lost them the
	 * moment anything was pressed.
	 */
	@Test
	public void aBoxBuiltAfterTheClientAnsweredCarriesTheGuideValues() throws Exception
	{
		final DropValues.Values resolved = resolved(new WikiItem[]{BONES, COINS},
			new String[]{"Bones", "Coins"}, new int[]{526, 995}, new int[]{5_000, 1});

		onEdt(() ->
		{
			final List<String> labels = allLabels(valuedPanel(SortOption.DEFAULT, resolved));
			assertTrue("Bones at the guide price: " + labels, labels.contains("5.00k"));
			assertFalse("and not the wiki's 100 gp: " + labels, labels.contains("100gp"));
		});
	}

	/** One sub-table of two rows, drawn with whatever the client answered for them. */
	private static TableResultsPanel valuedPanel(SortOption sort, DropValues.Values values)
	{
		final Map<String, WikiItem[]> table = new LinkedHashMap<>();
		table.put(DROPS, new WikiItem[]{BONES, COINS});
		final DropTableSection[] sections = {new DropTableSection("Drops", table)};
		return new TableResultsPanel(new Cfg(), null, sections, ViewOption.LIST, new JButton(),
			new JButton(), 0, null, sort, values, null);
	}

	/**
	 * A real {@link DropValues.Values}, built the way the panel gets one: through {@link DropValues#resolve}
	 * over a stubbed name index, price table and client thread. Its own constructor is package-private to
	 * {@code views}, and this seam is what fills it - so the map under test is the map the plugin builds.
	 */
	private static DropValues.Values resolved(WikiItem[] rows, String[] itemNames, int[] ids, int[] unitPrices)
	{
		final ItemNameIndex index = mock(ItemNameIndex.class);
		when(index.isReady()).thenReturn(true);
		when(index.idsFor(anyString())).thenReturn(new int[0]);
		final ItemManager itemManager = mock(ItemManager.class);
		for (int i = 0; i < itemNames.length; i++)
		{
			when(index.idsFor(itemNames[i])).thenReturn(new int[]{ids[i]});
			when(itemManager.getItemPriceWithSource(ids[i], false)).thenReturn((long) unitPrices[i]);
		}
		final ClientThread clientThread = mock(ClientThread.class);
		doAnswer(invocation ->
		{
			((Runnable) invocation.getArgument(0)).run();
			return null;
		}).when(clientThread).invoke(any(Runnable.class));

		final DropValues.Values[] answer = {DropValues.Values.EMPTY};
		new DropValues(index, itemManager, clientThread, Runnable::run)
			.resolve(1, Arrays.asList(rows), (seq, values) -> answer[0] = values);
		return answer[0];
	}

	/** Every label the panel draws, in order - the price line included, which {@link #drawn} filters out. */
	private static List<String> allLabels(Container root)
	{
		final List<String> found = new ArrayList<>();
		collectLabels(root, found);
		return found;
	}

	private static void collectLabels(Container root, List<String> found)
	{
		for (Component child : root.getComponents())
		{
			if (child instanceof JLabel)
			{
				final String text = ((JLabel) child).getText();
				if (text != null && !text.isEmpty())
				{
					found.add(text);
				}
			}
			if (child instanceof Container)
			{
				collectLabels((Container) child, found);
			}
		}
	}

	// ---------------------------------------------------------------- the toolbar's percent button (1.12)

	/**
	 * OPEN-ITEMS 1.12 (fixes 2026-09-17): a table hands the toolbar's percent button back every listener it
	 * took, in both views.
	 *
	 * <p>That button belongs to the PANEL and outlives every table built over it, so a listener a row or a
	 * cell never takes off is a listener that piles up - and since N1 and N4 the tables are rebuilt two to six
	 * times as often (a sort, a filter, a tab, values landing), each rebuild leaving another table's worth of
	 * them attached to a live button, with the cost of one percent toggle growing all session on the EDT.
	 * {@code SwingUtil.fastRemoveAll} calls {@code removeNotify} on every child it takes down, which is the
	 * door this test knocks on.
	 */
	@Test
	public void aTableHandsThePercentButtonItsListenersBackWhenItLeavesTheScreen() throws Exception
	{
		final OkHttpClient http = mock(OkHttpClient.class);
		when(http.newCall(any(Request.class))).thenReturn(mock(Call.class));

		onEdt(() ->
		{
			for (ViewOption view : ViewOption.values())
			{
				final JButton percentBtn = new JButton();
				final int before = percentBtn.getItemListeners().length;

				final TableResultsPanel table = new TableResultsPanel(new Cfg(), http, sections(), view,
					new JButton(), percentBtn, 0, null, SortOption.DEFAULT, null, null);
				assertTrue("[" + view + "] the rows listen to the toggle while they are on screen",
					percentBtn.getItemListeners().length > before);

				// The rebuild: the whole table taken down the way fastRemoveAll takes it down.
				table.removeNotify();

				assertEquals("[" + view + "] and not one listener is left behind", before,
					percentBtn.getItemListeners().length);
			}
		});
	}

	// ---------------------------------------------------------------- the panel under test

	private static TableResultsPanel panel(Cfg config, ViewOption view, SortOption sort, OkHttpClient http)
	{
		return new TableResultsPanel(config, http, sections(), view, new JButton(), new JButton(), 0, null,
			sort, null, null);
	}

	/** One section with two sub-tables: the second is there to prove a sort does not cross into it. */
	private static DropTableSection[] sections()
	{
		return new DropTableSection[]{new DropTableSection("Drops", tables())};
	}

	/** Those two sub-tables on their own, for the pure merge rule of N4. */
	private static Map<String, WikiItem[]> tables()
	{
		final Map<String, WikiItem[]> table = new LinkedHashMap<>();
		table.put(DROPS, WIKI_ORDER.clone());
		table.put(WEAPONS, WEAPON_ROWS.clone());
		return table;
	}

	/** Nothing but the price type is set: every other option is the interface's own default. */
	private static final class Cfg implements LootAndBeamConfig
	{
		private PriceType priceType = PriceType.GE;

		@Override
		public PriceType priceType()
		{
			return priceType;
		}
	}

	private static WikiItem item(String name, int exchangePrice, int alchemyPrice)
	{
		return new WikiItem("https://oldschool.runescape.wiki/images/" + name + ".png", name, 1, "1",
			"Always", 1.0, exchangePrice, String.valueOf(exchangePrice), alchemyPrice,
			String.valueOf(alchemyPrice));
	}

	/**
	 * A row of {@code quantity} of a 1 gp item, as the wiki prints one: the Price column is the DROP's value,
	 * so it reads the same as the quantity (N4).
	 */
	private static WikiItem stack(String name, int quantity)
	{
		return new WikiItem("https://oldschool.runescape.wiki/images/" + name + ".png", name, quantity,
			String.valueOf(quantity), "Always", 1.0, quantity, String.valueOf(quantity), quantity,
			String.valueOf(quantity));
	}

	private static void onEdt(Runnable r) throws Exception
	{
		SwingUtilities.invokeAndWait(r);
	}

	// ---------------------------------------------------------------- reading the real widgets

	private static void assertOrder(WikiItem[] expected, WikiItem[] actual)
	{
		assertArrayEquals("expected " + names(expected) + " but the table reads " + names(actual),
			expected, actual);
	}

	private static List<String> names(WikiItem[] rows)
	{
		return names(Arrays.asList(rows));
	}

	private static List<String> names(List<WikiItem> rows)
	{
		final List<String> names = new ArrayList<>();
		for (WikiItem row : rows)
		{
			names.add(row == null ? "null" : row.getName());
		}
		return names;
	}

	/**
	 * Every sub-table header and every item name the panel draws, in the order it draws them. A list row
	 * carries its name in a label; a grid cell carries it in the first line of its tool tip, which is the
	 * only place the name appears there at all.
	 */
	private static List<String> drawn(Container root)
	{
		final Set<String> known = new HashSet<>(Arrays.asList(DROPS, WEAPONS,
			TableResultsPanel.ALL_BY_VALUE_HEADER));
		for (WikiItem row : WIKI_ORDER)
		{
			known.add(row.getName());
		}
		for (WikiItem row : WEAPON_ROWS)
		{
			known.add(row.getName());
		}
		final List<String> found = new ArrayList<>();
		collect(root, known, found);
		return found;
	}

	private static void collect(Container root, Set<String> known, List<String> found)
	{
		for (Component child : root.getComponents())
		{
			boolean named = false;
			if (child instanceof JLabel)
			{
				final String text = ((JLabel) child).getText();
				if (text != null && known.contains(text))
				{
					found.add(text);
					named = true;
				}
			}
			if (!named && child instanceof JComponent)
			{
				final String tip = ((JComponent) child).getToolTipText();
				if (tip != null && tip.startsWith("<html>"))
				{
					final String name = firstLineOf(tip);
					if (known.contains(name))
					{
						found.add(name);
					}
				}
			}
			if (child instanceof Container)
			{
				collect((Container) child, known, found);
			}
		}
	}

	/** The whole tool tip of the grid cell whose first line is this item's name. */
	private static String tooltipOf(Container root, String itemName)
	{
		for (Component child : root.getComponents())
		{
			if (child instanceof JComponent)
			{
				final String tip = ((JComponent) child).getToolTipText();
				if (tip != null && tip.startsWith("<html>") && itemName.equals(firstLineOf(tip)))
				{
					return tip;
				}
			}
			if (child instanceof Container)
			{
				final String found = tooltipOf((Container) child, itemName);
				if (found != null)
				{
					return found;
				}
			}
		}
		return null;
	}

	/** A grid cell's tool tip is "&lt;html&gt;Name&lt;br&gt;x1..."; the name is what comes first. */
	private static String firstLineOf(String tooltip)
	{
		String text = tooltip.substring("<html>".length());
		final int br = text.indexOf("<br>");
		if (br >= 0)
		{
			text = text.substring(0, br);
		}
		final int end = text.indexOf("</html>");
		return end >= 0 ? text.substring(0, end) : text;
	}
}
