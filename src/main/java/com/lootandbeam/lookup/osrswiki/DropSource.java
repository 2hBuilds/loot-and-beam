/*
 * Loot and Beam addition to the forked Loot Lookup wiki module (not part of upstream loot-lookup-plugin).
 * Licensed under the same BSD-2 terms as the rest of this package; see LICENSE-loot-lookup.txt.
 */
package com.lootandbeam.lookup.osrswiki;

import com.lootandbeam.lookup.utils.Util;
import javax.annotation.Nullable;
import lombok.Getter;
import lombok.Setter;

/**
 * One row of an item page's sources table on the OSRS wiki (contract N6c, 2026-09-13) - the mirror image of
 * {@link WikiItem}, which is one row of a MONSTER page's drop table. A monster page answers "what does this
 * drop"; an item page answers "what drops this", and that is what a {@code DropSource} is: a source, its
 * combat level, how many drop at a time and how often.
 *
 * <p>The fields are exactly the four columns the wiki's table carries - see
 * {@link WikiScraper#parseItemSources} for the live table's headers and classes - plus two things the parse
 * would otherwise throw away:
 * <ul>
 * <li>{@link #getSourceVersion() the version label}. The wiki writes a source's page variant inside the link
 * as {@code <span class="beast-version">Post-quest</span>}, so the cell reads "Vorkath Post-quest". The
 * variant is a wiki page anchor, not a monster name: a lookup for "Vorkath Post-quest" resolves to nothing,
 * while "Vorkath" is the page. So the name and the label are kept apart - {@link #getSourceName()} is what
 * the monster lookup is given, {@link #getDisplayName()} is what the row shows, and two rows of the same
 * monster ("Goblin (Drop table 2)" and "Goblin (Drop table 3)") still read as two rows.</li>
 * <li>{@link #getCombatLevel()}, the first number of the level cell. The cell can be blank (a source with no
 * combat level, e.g. a Farmer), or several levels at once ("76; 81"), so the string is kept as the wiki
 * wrote it and the int is only the hint the monster lookup takes for picking a drop-table tab.</li>
 * </ul>
 *
 * <p>Immutable, and it holds no Swing and no client state: the parse builds these off the EDT and the view
 * only reads them.
 */
public final class DropSource {
	/** The monster (or chest, or activity) that drops the item, as the wiki's link names its page. */
	@Getter private final String sourceName;
	/** The page variant the wiki printed beside the name ("Post-quest", "Members", "Drop table 2"); may be "". */
	@Getter private final String sourceVersion;
	/** The level cell as the wiki wrote it: one level, several ("76; 81"), or blank. */
	@Getter private final String sourceLevel;
	@Getter private final String quantityStr;
	@Getter private final String rarityStr;
	/** The rarity as a fraction of 1 (1/128 = 0.0078), or -1 when the cell said nothing the parser reads. */
	@Getter private final double rarity;
	/** The wiki's footnotes on this row, or null; set by the parse only. */
	@Getter @Setter private String note;

	public DropSource(String sourceName, String sourceVersion, String sourceLevel, String quantityStr,
		String rarityStr, double rarity) {
		this.sourceName = sourceName == null ? "" : sourceName;
		this.sourceVersion = sourceVersion == null ? "" : sourceVersion;
		this.sourceLevel = sourceLevel == null ? "" : sourceLevel;
		this.quantityStr = quantityStr == null ? "" : quantityStr;
		this.rarityStr = rarityStr == null ? "" : rarityStr;
		this.rarity = rarity;
	}

	/** What a row shows: the name, with the wiki's variant label in brackets when there is one. */
	public String getDisplayName() {
		return sourceVersion.isEmpty() ? sourceName : sourceName + " (" + sourceVersion + ")";
	}

	/**
	 * The combat level the monster lookup is given as its tab hint - the first number of the level cell, or 0
	 * when the cell carries none (which is what the search box itself passes when nobody said a level).
	 */
	public int getCombatLevel() {
		int i = 0;
		while (i < sourceLevel.length() && !Character.isDigit(sourceLevel.charAt(i))) {
			i++;
		}
		int start = i;
		while (i < sourceLevel.length() && Character.isDigit(sourceLevel.charAt(i))) {
			i++;
		}
		if (start == i) {
			return 0;
		}
		try {
			return Integer.parseInt(sourceLevel.substring(start, i));
		} catch (NumberFormatException e) {
			return 0;
		}
	}

	/** "x1", "x1-5", "x100 (noted)" - the drop-row idiom, over whatever the quantity cell said. */
	public String getQuantityLabelText() {
		return quantityStr.isEmpty() ? "" : "x" + quantityStr;
	}

	/**
	 * The rarity the row prints, under the same rule as a drop row ({@link WikiItem#getRarityLabelText}): the
	 * wiki's own words where they are words ("Always", a list, a multiplier), the fraction otherwise, and the
	 * percentage instead whenever the toolbar's percent toggle is down.
	 */
	public String getRarityLabelText(boolean percentMode) {
		return WikiItem.rarityLabel(rarityStr, rarity, percentMode, note);
	}

	@Override public String toString() {
		return getDisplayName() + " lvl " + sourceLevel + " " + getQuantityLabelText() + " " + rarityStr;
	}

	/**
	 * What one item page answered: its sources, its own picture, and whether the page said its list is not
	 * exhaustive.
	 *
	 * <p>The last of those is the reason this holder exists at all. The wiki caps a long sources table itself
	 * and prints a {@code div.seealso} above it pointing at the full autolist, so "89 sources" on a page like
	 * Bones is 89 of more than 89. The panel cannot say that honestly unless the parse carries it, which a
	 * plain array of sources cannot.
	 */
	public static final class Table {
		public static final Table EMPTY = new Table(new DropSource[0], null, null);

		@Getter private final DropSource[] sources;
		private final String moreUrl;
		private final String imageUrl;

		public Table(DropSource[] sources, @Nullable String moreUrl, @Nullable String imageUrl) {
			this.sources = sources == null ? new DropSource[0] : sources;
			this.moreUrl = moreUrl;
			this.imageUrl = imageUrl;
		}

		/** A table of nothing but rows - what a caller that never saw the page can still say. */
		public static Table of(DropSource[] sources) {
			return new Table(sources, null, null);
		}

		/** True when the page itself said its list is not the whole list. */
		public boolean hasMoreNote() {
			return moreUrl != null;
		}

		/** Where the page said the exhaustive list lives, or null when it said nothing. */
		@Nullable public String getMoreUrl() {
			return moreUrl;
		}

		/** The item's own picture, taken from the page's infobox, or null when the page had none. */
		@Nullable public String getImageUrl() {
			return imageUrl;
		}
	}
}
