/*
 * Loot and Beam addition to the forked Loot Lookup views (not part of upstream loot-lookup-plugin).
 * Licensed under the same BSD-2 terms as the rest of this package; see LICENSE-loot-lookup.txt.
 */
package com.lootandbeam.lookup.views;

import java.awt.Color;
import java.util.Locale;

/**
 * How a gp figure is printed on a drop row (contract N4, 2026-09-13, the user's own format:
 * "0-999gp, 1.0k-999.99k, 1.00m-999.99m, 1.00b-999.99b ... only ever max 7 chars wide including the commas
 * and unit").
 *
 * <p><b>The rule.</b> {@link #compact(long)} is never longer than {@value #MAX_LENGTH} characters:
 * <ul>
 * <li>{@code 0..999} - the number and {@code "gp"}: {@code "0gp"}, {@code "999gp"};</li>
 * <li>{@code 1,000..999,999} - thousands with two decimals: {@code "1.00k"} .. {@code "999.99k"};</li>
 * <li>{@code 1,000,000..999,999,999} - millions: {@code "1.00m"} .. {@code "999.99m"};</li>
 * <li>{@code 1,000,000,000} and up - billions: {@code "1.00b"} .. {@code "999.99b"}, and anything past
 * {@code 999,999,999,999} is printed as {@code "999.99b"} rather than growing an eighth character.</li>
 * </ul>
 *
 * <p><b>Truncated, never rounded up.</b> {@code 999,999} is {@code "999.99k"} and not {@code "1000.00k"} -
 * rounding at a tier boundary is exactly what would produce an eight-character label, and a value that reads
 * one unit low is honest where a label that overflows its column is not. Two decimals throughout (the user's
 * "1.0k" is read as illustrative) so the column is the same width on every row and the eye can compare down
 * it without reading the digits.
 *
 * <p>No commas ever appear in the compact text - they are what the width would be spent on. They belong to
 * {@link #withCommas(long)}, which prints the exact figure for the label's tool tip.
 *
 * <p>A negative figure is printed as its absolute value: nothing in a drop table is worth less than nothing,
 * so a minus sign there is a bug in the input and not something to spend a character on.
 *
 * <p><b>And what COLOUR it is printed in</b> (contract N8a, 2026-09-14, the user's "in the actual game once
 * your cash stack gets above 10M it becomes a green color we should have the same look for ours"):
 * {@link #tierColour(long, Color, Color, Color)}, the three bands the GAME itself draws a stack quantity in.
 * See that method. (N7b, 2026-09-13, had five bands borrowed from the bundled Ground Items plugin; N8a replaced
 * them with the client's own, which is the scale the user already reads without having learned it; N9a,
 * 2026-09-14, handed all three colours to the user - the thresholds are still the game's.)
 *
 * <p>Pure: no Swing, no client, no locale. The digits are assembled with {@link Locale#ROOT} so the same
 * value reads the same on every machine (a German default locale would otherwise print {@code "1.234"} for
 * a thousand and turn the decimal point into a comma). {@link Color} is a plain AWT value class - no toolkit
 * is started by naming one - so the colour rule is as testable as the digits are.
 */
public final class GpFormat {
	/** What {@link #compact(long)} promises: no label it returns is ever wider than this many characters. */
	public static final int MAX_LENGTH = 7;

	/** The largest figure that still prints its own value; past it every label reads {@code "999.99b"}. */
	public static final long CEILING = 999_999_999_999L;

	// ---------------------------------------------------------------- the value tiers (N8a)

	/**
	 * Where the WHITE band starts: {@value}. This figure, {@link #TIER_GREEN} and the two colours below are the
	 * GAME's own - the client draws the quantity on an item stack in exactly these three colours, and this panel
	 * now says a number the same way the inventory says it.
	 *
	 * <p><b>Read out of the client, not off a wiki page</b> (2026-09-14): in
	 * {@code injected-client-1.12.37.jar}, class {@code op} - the one that implements
	 * {@code net.runelite.api.ItemComposition} - static method {@code bk(int)} builds the quantity string as
	 * {@code "<col=ffff00>" + n} below 100,000, {@code "<col=ffffff>" + n / 1000 + "K"} below 10,000,000, and
	 * {@code "<col=00ff80>" + n / 1000000 + "M"} above it. Class {@code lh}, method {@code ag(int, int)} carries
	 * the same three bands and the same three tags.
	 *
	 * <p>The two THRESHOLDS are fixed - there is no config item for either, because they are not this plugin's
	 * numbers to move: the whole value of the scale is that it is the one already on the screen. The three
	 * COLOURS are the user's (contract N9a, 2026-09-14: "have a way in the plugin settings to change these
	 * colors using a color wheel or other easy method") - {@link com.lootandbeam.LootAndBeamConfig#priceColor()},
	 * {@link com.lootandbeam.LootAndBeamConfig#valueColourMid()} and
	 * {@link com.lootandbeam.LootAndBeamConfig#valueColourHigh()} - and each of them SHIPS as the game's own,
	 * the yellow, {@link #WHITE_COLOUR} and {@link #GREEN_COLOUR} below.
	 */
	public static final long TIER_WHITE = 100_000L;

	/** Where the GREEN band starts: {@value} - the 10M the user asked for, the client's own second threshold. */
	public static final long TIER_GREEN = 10_000_000L;

	/**
	 * What the middle band SHIPS as: {@code 0xFFFFFF}, the client's {@code <col=ffffff>}. Since N9a this is the
	 * default of {@link com.lootandbeam.LootAndBeamConfig#valueColourMid()} rather than the band itself - a user
	 * who opens the picker paints that band in whatever they choose, and this is what they started from.
	 */
	public static final Color WHITE_COLOUR = new Color(0xFFFFFF);

	/**
	 * What the top band SHIPS as: {@code 0x00FF80}, the client's {@code <col=00ff80>} - the 10M green. The
	 * default of {@link com.lootandbeam.LootAndBeamConfig#valueColourHigh()}, as above.
	 */
	public static final Color GREEN_COLOUR = new Color(0x00FF80);

	private static final long THOUSAND = 1_000L;
	private static final long MILLION = 1_000_000L;
	private static final long BILLION = 1_000_000_000L;

	private GpFormat() {
	}

	/**
	 * The row's value in at most {@value #MAX_LENGTH} characters (see the class note for the tiers).
	 *
	 * @param gp a gp figure; negative reads as its absolute value
	 */
	public static String compact(final long gp) {
		long value = magnitude(gp);
		if (value < THOUSAND) {
			return value + "gp";
		}
		if (value < MILLION) {
			return scaled(value, THOUSAND, "k");
		}
		if (value < BILLION) {
			return scaled(value, MILLION, "m");
		}
		return scaled(Math.min(value, CEILING), BILLION, "b");
	}

	/**
	 * The exact figure with thousands separators, for the tool tip that stands behind the compact label
	 * ({@code "12,345 gp each x 1-3 - RuneLite guide price"}). Negative reads as its absolute value, as above.
	 */
	public static String withCommas(final long gp) {
		return String.format(Locale.ROOT, "%,d", magnitude(gp));
	}

	/**
	 * What colour a label showing {@code value} gp is painted in (contract N8a, 2026-09-14; the three colours
	 * became the user's own in N9a, the same day).
	 *
	 * <p>The BANDS are the ones the client draws a stack quantity in, unaltered: under {@link #TIER_WHITE},
	 * from 100,000, and from 10,000,000. Nobody has to learn that scale - a player has been reading it on every
	 * coin stack since the day they started, which is exactly why the user asked for it ("once your cash stack
	 * gets above 10M it becomes a green color we should have the same look for ours"). The COLOURS are three
	 * config items ({@code priceColor}, {@code valueColourMid}, {@code valueColourHigh}), each of which ships as
	 * the game's own and each of which has RuneLite's colour picker behind it, because the user asked for that
	 * too ("have a way in the plugin settings to change these colors using a color wheel or other easy method").
	 *
	 * <p>It is the VALUE that is banded, not the item: a row of 250 coins is a 250 gp row, and a row of a
	 * million of them is a middle-band one. A fallback figure (the wiki's own price column, where the game could
	 * not price the row) is banded by exactly the same rule - the colour describes the number on the row,
	 * whatever answered for it - and so is the high-alch column.
	 *
	 * <p>Every colour is handed straight back, as the very object it came in as: a caller that passes null for a
	 * band gets null back there, and nothing in here has an opinion about anybody's colour. A caller must read
	 * all three from the config on every paint, so a change made in RuneLite's config panel is on the next row
	 * that is drawn and not on the next client run.
	 *
	 * @param value    the gp figure the label is showing; banded by its magnitude, the way
	 *                 {@link #compact(long)} prints it, so a label reading "250.00k" is in the middle band
	 *                 whichever sign the input carried
	 * @param under100k the colour of everything below {@link #TIER_WHITE} - {@code Value colour (under 100k)}
	 * @param mid      {@link #TIER_WHITE} up to {@link #TIER_GREEN} - {@code Value colour (100k to 10m)}
	 * @param high     {@link #TIER_GREEN} and up - {@code Value colour (10m and up)}
	 */
	public static Color tierColour(final long value, final Color under100k, final Color mid, final Color high) {
		switch (tier(value)) {
			case 2:
				return high;
			case 1:
				return mid;
			default:
				return under100k;
		}
	}

	/**
	 * Which band {@code value} falls in: 0 under {@link #TIER_WHITE}, 1 from 100k, 2 from 10m - the three
	 * colours of {@link #tierColour(long, Color, Color, Color)} in that order.
	 *
	 * <p>Each threshold belongs to the band it OPENS, which is the client's own rule and not an approximation of
	 * it: the quantity string is built with {@code <col=ffff00>} while {@code n < 100000} and with
	 * {@code <col=ffffff>} while {@code n < 10000000}, so 99,999 is yellow, 100,000 is white, 9,999,999 is white
	 * and 10,000,000 is green - on the item stack and here alike.
	 */
	public static int tier(final long value) {
		long shown = magnitude(value);
		if (shown >= TIER_GREEN) {
			return 2;
		}
		if (shown >= TIER_WHITE) {
			return 1;
		}
		return 0;
	}

	/**
	 * How big the figure is, sign discarded. {@code -Long.MIN_VALUE} is {@code Long.MIN_VALUE} again (two's
	 * complement has no positive twin for it), and a negative slipping through here would print as a
	 * twenty-character label, so that one value is clamped to {@link #CEILING} - which is where every figure
	 * that large ends up anyway.
	 */
	private static long magnitude(final long gp) {
		if (gp >= 0) {
			return gp;
		}
		long positive = -gp;
		return positive < 0 ? CEILING : positive;
	}

	/**
	 * {@code value / divisor} to two TRUNCATED decimals, with the unit letter after it. The division is done
	 * in integers - {@code value * 100 / divisor} would overflow nothing here but a double would start losing
	 * digits above 2^53, and the truncation has to be exact for the boundary strings the contract names.
	 */
	private static String scaled(final long value, final long divisor, final String unit) {
		long whole = value / divisor;
		long hundredths = (value % divisor) * 100L / divisor;
		return String.format(Locale.ROOT, "%d.%02d%s", whole, hundredths, unit);
	}
}
