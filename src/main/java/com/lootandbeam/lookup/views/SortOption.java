/*
 * Loot and Beam addition to the forked Loot Lookup views (not part of upstream loot-lookup-plugin).
 * Licensed under the same BSD-2 terms as the rest of this package; see LICENSE-loot-lookup.txt.
 */
package com.lootandbeam.lookup.views;

import com.lootandbeam.lookup.osrswiki.WikiItem;
import java.util.Arrays;
import javax.annotation.Nullable;

/**
 * The order the Drops tab draws its rows in (contract N1, 2026-09-11; the third order added by contract N4,
 * 2026-09-13). The first two never touch the sections, the sub-tables or their headers - pins, filters and
 * the tab strip decide those, exactly as they did before - so they only ever re-order the rows within one box.
 *
 * <p>{@link #DEFAULT} is upstream Loot Lookup's behaviour, byte for byte: the rows as the wiki page lists
 * them, in the array the scraper built, not a copy of it.
 *
 * <p>{@link #PRICE} is "dearest first" INSIDE each sub-table, by what the row is showing - its gp value at
 * RuneLite's guide price (N4), the wiki's own column where the game has no price to give, and the alch column
 * when the panel is set to high alch - and every row with no price to show goes after every row that has one,
 * still in wiki order.
 *
 * <p>{@link #VALUE} is the user's "sort by gp value that ignores all groups and just displays all drops from
 * that npc sorted by gp value". It is not a sort of one box but a different TABLE, so it is
 * {@link TableResultsPanel} and not this enum that builds it: the visible sub-tables of the section are
 * merged into one, headed "All drops by value", by the same comparator. {@link #apply} still sorts a single
 * array for it, so a caller that reaches here with {@code VALUE} gets dearest first rather than nothing.
 *
 * <p>The comparator itself lives in {@link DropValues#dearestFirst} - one rule for both sorts, and the same
 * rule that decides what a row's label says.
 */
public enum SortOption {
	/** Wiki order: the rows exactly as the page lists them. */
	DEFAULT("Wiki order"),
	/** Dearest first inside each sub-table; rows with no price last, in wiki order. */
	PRICE("Price, within sections"),
	/** Every visible drop of the section in ONE table, dearest first (contract N4). */
	VALUE("All drops by value");

	private final String label;

	SortOption(final String label) {
		this.label = label;
	}

	/**
	 * What this order is called on the toolbar's sort menu and in the button's tool tip. Public because it is
	 * the contract: the tests and the live checks read the menu by these words.
	 */
	public String label() {
		return label;
	}

	/**
	 * The same words, wherever the order is NAMED (fixes 2026-09-17, OPEN-ITEMS 1.18(a)). RuneLite draws an
	 * enum config item as a dropdown through {@code Text.titleCase}, which prints {@code toString()} when a
	 * constant overrides it and title-cases the constant's NAME when it does not - so "Sort drops" in the
	 * config panel read "Default / Price / Value" while the toolbar's own menu, over the same setting, read
	 * "Wiki order / Price, within sections / All drops by value". One setting cannot have two sets of words.
	 *
	 * <p>It is only what is SHOWN: the stored value is the constant's name either way
	 * ({@code ConfigManager.stringifyValue} writes {@code name()} and reads with {@code Enum.valueOf}), and
	 * the dev bridge prints its own lowercase {@code name()}, so nothing that is written down or scripted
	 * moves - which matters, because {@code dropSort} is a frozen config key.
	 */
	@Override public String toString() {
		return label;
	}

	/**
	 * The rows in this order. {@link #DEFAULT} hands back the very array it was given; the other two return a
	 * sorted COPY, because the array belongs to the scraped drop table and choosing wiki order again has to
	 * find wiki order still in it.
	 *
	 * <p>The sort is stable ({@code Arrays.sort} of objects is a merge sort), which is what keeps two rows of
	 * the same price - and every unpriced row - in the order the wiki listed them.
	 *
	 * @param rows      one sub-table's rows, or null
	 * @param priceType the price the rows are DISPLAYING; null reads as {@link PriceType#GE}, the default
	 */
	public WikiItem[] apply(@Nullable WikiItem[] rows, @Nullable PriceType priceType) {
		return apply(rows, priceType, null);
	}

	/**
	 * The same, with what the game answered for this lookup (contract N4): a row RuneLite has a guide price
	 * for is sorted by its VALUE - that price times the row's quantity - and a row it has none for by the
	 * wiki's own column, exactly as before. High alch is untouched by any of it.
	 *
	 * @param values the lookup's resolved values; null reads as {@link DropValues.Values#EMPTY}
	 */
	public WikiItem[] apply(@Nullable WikiItem[] rows, @Nullable PriceType priceType,
		@Nullable DropValues.Values values) {
		if (this == DEFAULT || rows == null || rows.length < 2) {
			return rows;
		}
		WikiItem[] sorted = Arrays.copyOf(rows, rows.length);
		Arrays.sort(sorted, DropValues.dearestFirst(values, priceType));
		return sorted;
	}
}
