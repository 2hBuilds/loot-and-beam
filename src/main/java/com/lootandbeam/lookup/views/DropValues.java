/*
 * Loot and Beam addition to the forked Loot Lookup views (not part of upstream loot-lookup-plugin).
 * Licensed under the same BSD-2 terms as the rest of this package; see LICENSE-loot-lookup.txt.
 */
package com.lootandbeam.lookup.views;

import com.lootandbeam.identity.ItemNameIndex;
import com.lootandbeam.lookup.osrswiki.WikiItem;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.Consumer;
import javax.annotation.Nullable;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.ItemMapping;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What a drop row is WORTH right now, in gp (contract N4, 2026-09-13). One seam, so the panel never touches
 * the game itself: hand it the rows of a lookup and it hands back a side map of values, on the EDT.
 *
 * <p><b>Where a price comes from - the Bank Price Movement plugin's rule, copied and not re-invented</b>
 * ({@code com/bankpricemovement/PriceService.java}, class javadoc "The two sides of a movement" and
 * {@code rewrittenByItemMapping}):
 * <ul>
 * <li>"now" is {@code ItemManager.getItemPriceWithSource(id, false)} - RuneLite's own copy of the Jagex GUIDE
 * price, the {@code price} field of its price table and never the "use wiki prices" toggle. Nothing is
 * fetched for it: the client already holds the table and refreshes it every thirty minutes;</li>
 * <li>it is read on the CLIENT THREAD and nowhere else. {@code ItemManager.getItemPriceWithSource} reads the
 * item composition first ({@code ItemManager.java:339}, to fold a noted id onto its unnoted one), which is a
 * read of the game's definition cache; the bank plugin's class javadoc sets out the evidence at length;</li>
 * <li><b>the carve-out:</b> an id {@code ItemMapping.map(id)} rewrites is NEVER asked for. For such an id
 * RuneLite abandons its price table and answers the SUM of the mapped tradeable components
 * ({@code ItemManager.java:348-363}) - another item's price. Ring of wealth (5) is the standing example.</li>
 * </ul>
 *
 * <p><b>From a name to an id.</b> A drop row carries a NAME, so {@link ItemNameIndex#idsFor(String)} - the
 * index the plugin already assigns beams by, noted variants folded - turns it into the canonical ids and the
 * FIRST of them is asked for. Before that index is ready (the first seconds after login) nothing is asked at
 * all and every row falls back to the wiki's own price column; the next lookup after it is ready is live.
 *
 * <p><b>The fallback is always the wiki column</b> ({@link WikiItem#getExchangePrice()}): for a rewritten id,
 * for a name the game cannot place, for a row asked about before the index was ready, and for an item
 * RuneLite has no price for (a pet, an untradeable). {@link Value#guide()} says which of the two a row got,
 * and the tool tip says it in words.
 *
 * <p><b>The value of a row is unit x quantity</b> ({@link WikiItem#getQuantity()}, which the scraper sets to
 * the LOW end of a range; 0 or unknown counts as 1), because "50 coins" and "one coin" are not worth the
 * same and the number the eye wants is what the drop is worth. The wiki's "Nothing" row is never valued.
 *
 * <p><b>The two sources are not the same kind of number, and only one of them is multiplied.</b> RuneLite's
 * table is a price PER ITEM, so a row's value is that price times the row's quantity. The wiki's Price column
 * is already the value of the DROP - it scales with the quantity, which is why the scraper can read a RANGE
 * out of it ("21,000-30,000" against a quantity of "21,000-30,000", the two low ends parsed into
 * {@code exchangePrice} and {@code quantity}). Multiplying that one too would price 21,000 coins at 441
 * million. So the fallback takes the column AS the value and divides to say what one is worth in the tool
 * tip, which is the same arithmetic run backwards.
 *
 * <p><b>One hop per lookup.</b> {@link #resolve} does every name-to-id and every {@code ItemMapping} test on
 * the calling thread (both are pure), makes ONE {@code ClientThread.invoke} for the whole table, reads each
 * distinct id once inside it, and comes back through the {@code edt} consumer carrying the request sequence
 * number it was given - so the panel's last-request-wins rule (F10) survives the extra hop.
 */
public class DropValues {
	private static final Logger log = LoggerFactory.getLogger(DropValues.class);

	/** What the tool tip calls RuneLite's own guide price. */
	public static final String SOURCE_GUIDE = "RuneLite guide price";

	/** And what it calls the wiki's price column, which is what a row falls back to. */
	public static final String SOURCE_WIKI = "wiki price";

	/** The wiki's own "no drop" row: not an item, never valued, and always last in a sort. */
	static final String NOTHING = "Nothing";

	private final ItemNameIndex names;
	private final ItemManager itemManager;
	private final ClientThread clientThread;
	private final Consumer<Runnable> edt;

	/**
	 * @param names        the plugin's item-name index; {@code idsFor} is safe from any thread
	 * @param itemManager  RuneLite's price table; only ever read on the client thread (class javadoc)
	 * @param clientThread the one hop per lookup
	 * @param edt          {@code SwingUtilities::invokeLater} in the plugin, {@code Runnable::run} in a test -
	 *                     the only way an answer ever reaches the panel
	 */
	public DropValues(final ItemNameIndex names, final ItemManager itemManager, final ClientThread clientThread,
		Consumer<Runnable> edt) {
		this.names = names;
		this.itemManager = itemManager;
		this.clientThread = clientThread;
		this.edt = edt;
	}

	/** Where a finished {@link #resolve} lands: the sequence number it was asked under, and its answer. */
	@FunctionalInterface public interface Sink {
		void accept(int seq, Values values);
	}

	/**
	 * Values every row of one lookup and hands the result to {@code sink} on the EDT.
	 *
	 * <p>Called from the EDT; returns at once. The sink is called exactly once, even when there is nothing to
	 * ask about (an empty answer, so a caller never waits for something that will not come).
	 *
	 * @param seq  the lookup's request sequence number, handed straight back to the sink
	 * @param rows every row of the lookup - all sections, so switching the section tab needs no second hop
	 * @param sink where the answer goes
	 */
	public void resolve(final int seq, @Nullable final Collection<WikiItem> rows, final Sink sink) {
		// Pure work, done here: the name index and ItemMapping need no game state, so the client thread is
		// only ever holding the price reads themselves.
		Map<WikiItem, Integer> wanted = new IdentityHashMap<>();
		if (rows != null) {
			for (final WikiItem row : rows) {
				int id = idFor(row);
				if (id >= 0) {
					wanted.put(row, id);
				}
			}
		}
		if (wanted.isEmpty()) {
			edt.accept(() -> sink.accept(seq, Values.EMPTY));
			return;
		}
		clientThread.invoke(() -> {
			// One read per distinct id: a merged "All drops by value" table lists the same item many times.
			Map<Integer, Integer> priceById = new HashMap<>();
			Map<WikiItem, Value> live = new IdentityHashMap<>();
			for (final Map.Entry<WikiItem, Integer> entry : wanted.entrySet()) {
				int id = entry.getValue();
				Integer unit = priceById.get(id);
				if (unit == null) {
					unit = guidePrice(id);
					priceById.put(id, unit);
				}
				if (unit > 0) {
					live.put(entry.getKey(), Value.ofGuidePrice(unit, entry.getKey()));
				}
			}
			Values values = new Values(live);
			edt.accept(() -> sink.accept(seq, values));
		});
	}

	/**
	 * The canonical id to ask RuneLite about for this row, or -1 for a row that is not asked about at all:
	 * the "Nothing" row, a nameless row, anything before the index is ready, a name the game does not know,
	 * and an id {@link #rewrittenByItemMapping} answers true for. Every one of those falls back to the wiki
	 * column.
	 */
	private int idFor(@Nullable final WikiItem row) {
		if (row == null || names == null || !names.isReady()) {
			return -1;
		}
		String name = row.getName();
		if (name == null || name.trim().isEmpty() || NOTHING.equals(name)) {
			return -1;
		}
		int[] ids = names.idsFor(name);
		if (ids.length == 0) {
			return -1;
		}
		int id = ids[0];
		return rewrittenByItemMapping(id) ? -1 : id;
	}

	/**
	 * Client thread only. RuneLite's guide price for one id, or 0 when it has none - a composition the client
	 * cannot serve is not worth a failed lookup, the row simply falls back to the wiki column.
	 */
	private int guidePrice(final int id) {
		try {
			// RuneLite 1.13.0 made this a long (it was an int up to 1.12.39); this line compiles against both
			return (int) Math.min(Integer.MAX_VALUE, (long) itemManager.getItemPriceWithSource(id, false));
		} catch (final RuntimeException e) {
			log.debug("loot-and-beam: no guide price for item {}", id, e);
			return 0;
		}
	}

	/**
	 * Whether {@code ItemManager.getItemPriceWithSource} would answer something OTHER than this item's own
	 * guide price - the bank plugin's carve-out, the same test {@code ItemManager.java:348} makes before it
	 * abandons its price table and sums the mapped tradeable components instead.
	 *
	 * <p>Pure and safe on any thread: {@code ItemMapping}'s static initialiser only expands its own table
	 * through {@code ItemVariationMapping} (a classpath resource). A throw out of that initialisation reads as
	 * "not mapped", which is the behaviour of asking RuneLite directly.
	 */
	static boolean rewrittenByItemMapping(final int id) {
		try {
			return ItemMapping.map(id) != null;
		} catch (final RuntimeException | LinkageError e) {
			log.debug("loot-and-beam: ItemMapping could not be consulted for item {}", id, e);
			return false;
		}
	}

	/**
	 * What one drop row is worth: the value, what one of them costs, the quantity that relates the two, and
	 * which of the two sources answered. Immutable.
	 *
	 * <p>Which of the unit and the value is the MEASURED one depends on the source (class javadoc): the guide
	 * price is per item and the value is derived from it, the wiki column is the drop's value and the unit is
	 * derived from that.
	 */
	public static final class Value {
		private final long unit;
		private final long quantity;
		private final long value;
		private final boolean guide;
		private final String quantityText;

		Value(final long unit, final long quantity, final long value, final boolean guide,
			String quantityText) {
			this.unit = unit;
			this.quantity = quantity;
			this.value = value;
			this.guide = guide;
			this.quantityText = quantityText;
		}

		/**
		 * One row at RuneLite's guide price of {@code unit} gp EACH: the value is that times the row's own
		 * quantity (the LOW end of a range, and 0 or unknown counts as one).
		 */
		static Value ofGuidePrice(final long unit, final WikiItem row) {
			long quantity = quantityOf(row);
			return new Value(unit, quantity, unit * quantity, true, quantityText(row, quantity));
		}

		/**
		 * One row at the wiki's own price column, which is ALREADY the value of the whole drop (class
		 * javadoc). Nothing is multiplied; the unit is what the tool tip divides back out of it.
		 */
		static Value ofWikiColumn(final long value, final WikiItem row) {
			long quantity = quantityOf(row);
			return new Value(value / quantity, quantity, value, false, quantityText(row, quantity));
		}

		/** The row's quantity, never less than one: a drop of "unknown many" is a drop of one. */
		private static long quantityOf(final WikiItem row) {
			return Math.max(1L, row.getQuantity());
		}

		/** The wiki's own quantity text for the tool tip ("1-3", "100 (noted)"), or the number it used. */
		private static String quantityText(final WikiItem row, final long quantity) {
			String text = row.getQuantityStr();
			return text == null || text.trim().isEmpty() ? String.valueOf(quantity) : text;
		}

		/** How many of them the row drops (the low end of a range; never less than one). */
		public long quantity() {
			return quantity;
		}

		/** What the whole drop is worth - the figure the row shows. */
		public long value() {
			return value;
		}

		/** True for RuneLite's guide price, false for the wiki's own price column. */
		public boolean guide() {
			return guide;
		}

		/** The label: at most {@value GpFormat#MAX_LENGTH} characters (see {@link GpFormat#compact(long)}). */
		public String compact() {
			return GpFormat.compact(value);
		}

		/** The label's tool tip: {@code "12,345 gp each x 1-3 - RuneLite guide price"}. */
		public String tooltip() {
			return GpFormat.withCommas(unit) + " gp each x " + quantityText + " - "
					+ (guide ? SOURCE_GUIDE : SOURCE_WIKI);
		}
	}

	/**
	 * One lookup's values, keyed by the ROW - a side map, so the scrape record stays the scrape. Identity
	 * keyed on purpose: two sub-tables can list the same item at different quantities, and those are two rows
	 * worth two different things.
	 */
	public static final class Values {
		/** Nothing resolved: every row falls back to the wiki column, which is the pre-N4 behaviour. */
		public static final Values EMPTY = new Values(Collections.emptyMap());

		private final Map<WikiItem, Value> live;

		Values(final Map<WikiItem, Value> live) {
			this.live = live;
		}

		/**
		 * What this row is worth: RuneLite's guide price where one was resolved for it, the wiki's own price
		 * column otherwise, and null for a row with no price at all ("Not sold", 0 gp, the "Nothing" row).
		 */
		@Nullable public Value valueOf(@Nullable final WikiItem row) {
			if (row == null) {
				return null;
			}
			Value resolved = live.get(row);
			return resolved != null ? resolved : fromWiki(row);
		}

		/** How many rows the game priced. */
		public int size() {
			return live.size();
		}
	}

	/** A row valued at the wiki's own price column, or null when the column has no price to give. */
	@Nullable public static Value fromWiki(@Nullable final WikiItem row) {
		if (row == null || NOTHING.equals(row.getName())) {
			return null;
		}
		// The column is the DROP's value, not one item's - see the class javadoc.
		int value = row.getExchangePrice();
		return value > 0 ? Value.ofWikiColumn(value, row) : null;
	}

	/**
	 * Dearest first - the ONE comparator behind both the per-section {@link SortOption#PRICE} sort and the
	 * flat {@link SortOption#VALUE} table.
	 *
	 * <p>Stable, and every row with nothing to compare ("Not sold", 0 gp, the "Nothing" row) sorts after
	 * every row that has a figure, in the order it was handed over - which is wiki order.
	 *
	 * @param values what the game answered for this lookup; null reads as {@link Values#EMPTY}
	 * @param priceType the price the rows are SHOWING; {@link PriceType#HA} is the wiki's alch column, as it
	 *                  always was, and null reads as {@link PriceType#GE}
	 */
	public static Comparator<WikiItem> dearestFirst(@Nullable final Values values,
		@Nullable final PriceType priceType) {
		Values resolved = values == null ? Values.EMPTY : values;
		return (a, b) -> {
			long left = rank(resolved, a, priceType);
			long right = rank(resolved, b, priceType);
			if ((left > 0) != (right > 0)) {
				// One of them has no price to compare: it belongs below anything that has one.
				return left > 0 ? -1 : 1;
			}
			if (left <= 0) {
				// Neither has one, so neither moves: wiki order survives the sort.
				return 0;
			}
			return Long.compare(right, left);
		};
	}

	/**
	 * What a row is sorted by: its gp VALUE in GE mode (the guide price where the game gave one, the wiki
	 * column otherwise, times the quantity), and the wiki's alch column in high-alch mode, untouched by any
	 * of this. 0 means "nothing to compare".
	 */
	static long rank(final Values values, @Nullable final WikiItem row, @Nullable final PriceType priceType) {
		if (row == null || NOTHING.equals(row.getName())) {
			return 0L;
		}
		if (priceType == PriceType.HA) {
			return Math.max(row.getAlchemyPrice(), 0);
		}
		Value value = values.valueOf(row);
		return value == null ? Math.max(row.getExchangePrice(), 0) : value.value();
	}
}
