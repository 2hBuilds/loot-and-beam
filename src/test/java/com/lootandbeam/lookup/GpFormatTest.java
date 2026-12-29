package com.lootandbeam.lookup;

import com.lootandbeam.lookup.views.GpFormat;
import java.awt.Color;
import java.util.Locale;
import org.junit.After;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Contract N4 (2026-09-13): the gp figure on a drop row, in the user's own format - "0-999gp, 1.0k-999.99k,
 * 1.00m-999.99m, 1.00b-999.99b ... only ever max 7 chars wide including the commas and unit".
 *
 * <p>The width is the whole point of the format, so it is swept rather than sampled: every tier boundary, and
 * a walk from 0 to 10^12 in uneven steps, has to come back seven characters or fewer. Above the boundaries,
 * the two rules that are easy to get wrong - decimals TRUNCATED (999,999 is "999.99k", never "1000.00k",
 * which would be the eighth character) and the same digits under any default locale.
 */
public class GpFormatTest
{
	private final Locale locale = Locale.getDefault();

	@After
	public void tearDown()
	{
		Locale.setDefault(locale);
	}

	// ---------------------------------------------------------------- the tiers, at their edges

	@Test
	public void underAThousandIsTheNumberItself()
	{
		assertEquals("0gp", GpFormat.compact(0));
		assertEquals("1gp", GpFormat.compact(1));
		assertEquals("999gp", GpFormat.compact(999));
	}

	@Test
	public void thousandsCarryTwoDecimalsAndTheLetterK()
	{
		assertEquals("1.00k", GpFormat.compact(1_000));
		assertEquals("1.50k", GpFormat.compact(1_500));
		assertEquals("1.99k", GpFormat.compact(1_999));
		assertEquals("10.00k", GpFormat.compact(10_000));
		assertEquals("999.99k", GpFormat.compact(999_999));
	}

	@Test
	public void millionsAndBillionsReadTheSameWay()
	{
		assertEquals("1.00m", GpFormat.compact(1_000_000));
		assertEquals("2.50m", GpFormat.compact(2_500_000));
		assertEquals("999.99m", GpFormat.compact(999_999_999));
		assertEquals("1.00b", GpFormat.compact(1_000_000_000L));
		assertEquals("2.14b", GpFormat.compact(2_147_483_647L));
		assertEquals("999.99b", GpFormat.compact(999_999_999_999L));
	}

	/**
	 * The whole reason for truncating: at every boundary, rounding up would carry into a four-digit whole
	 * number and print an EIGHT character label ("1000.00k") in a column measured for seven.
	 */
	@Test
	public void decimalsAreTruncatedAndNeverRoundedUp()
	{
		assertEquals("999.99k", GpFormat.compact(999_999));
		assertEquals("999.99m", GpFormat.compact(999_999_999));
		assertEquals("1.00k", GpFormat.compact(1_009));
		assertEquals("1.99m", GpFormat.compact(1_999_999));
	}

	/** Past a trillion there is nothing honest left to print in seven characters, so the ceiling stands. */
	@Test
	public void anythingPastTheCeilingReadsAsTheCeiling()
	{
		assertEquals("999.99b", GpFormat.compact(1_000_000_000_000L));
		assertEquals("999.99b", GpFormat.compact(9_999_999_999_999L));
		assertEquals("999.99b", GpFormat.compact(Long.MAX_VALUE));
	}

	/** Nothing in a drop table is worth less than nothing: a minus sign is a bug in the input, not a label. */
	@Test
	public void aNegativeFigureIsShownAsItsAbsoluteValue()
	{
		assertEquals("999gp", GpFormat.compact(-999));
		assertEquals("1.50k", GpFormat.compact(-1_500));
		assertEquals("999.99b", GpFormat.compact(Long.MIN_VALUE));
	}

	// ---------------------------------------------------------------- the width, swept

	@Test
	public void noValueAnywhereIsWiderThanSevenCharacters()
	{
		assertEquals(7, GpFormat.MAX_LENGTH);
		for (long gp = 0; gp <= 1_000_000_000_000L; gp += gp < 100_000 ? 7 : gp / 97 + 1)
		{
			final String text = GpFormat.compact(gp);
			assertTrue(gp + " prints as " + text + " (" + text.length() + " characters)",
				text.length() <= GpFormat.MAX_LENGTH);
			assertTrue(gp + " prints as " + text + ", which carries a comma", text.indexOf(',') < 0);
		}
	}

	/** Every tier boundary and the value either side of it, by construction rather than by hand. */
	@Test
	public void theBoundariesThemselvesAreSevenCharactersAtMost()
	{
		for (long edge : new long[]{999, 1_000, 999_999, 1_000_000, 999_999_999, 1_000_000_000L,
			999_999_999_999L, 1_000_000_000_000L})
		{
			for (long gp : new long[]{edge - 1, edge, edge + 1})
			{
				assertTrue(gp + " -> " + GpFormat.compact(gp),
					GpFormat.compact(gp).length() <= GpFormat.MAX_LENGTH);
			}
		}
	}

	// ---------------------------------------------------------------- the tool tip's figure

	@Test
	public void theTooltipFigureCarriesThousandsSeparators()
	{
		assertEquals("0", GpFormat.withCommas(0));
		assertEquals("999", GpFormat.withCommas(999));
		assertEquals("12,345", GpFormat.withCommas(12_345));
		assertEquals("2,147,483,647", GpFormat.withCommas(2_147_483_647L));
		assertEquals("12,345", GpFormat.withCommas(-12_345));
	}

	/**
	 * A German (or French, or Indian) default locale must not turn a thousand into "1.234" or move the
	 * decimal point - the digits are the same on every machine, which is what {@link Locale#ROOT} is for.
	 */
	@Test
	public void theFormatDoesNotFollowTheMachinesLocale()
	{
		for (Locale other : new Locale[]{Locale.GERMANY, Locale.FRANCE, new Locale("hi", "IN")})
		{
			Locale.setDefault(other);
			assertEquals(other.toString(), "1.50k", GpFormat.compact(1_500));
			assertEquals(other.toString(), "12,345", GpFormat.withCommas(12_345));
		}
	}

	// ---------------------------------------------------------------- the value bands (N8a)

	/**
	 * Contract N8a (2026-09-14, the user: "in the actual game once your cash stack gets above 10M it becomes a
	 * green color we should have the same look for ours"): the two thresholds are the GAME's own - the client
	 * writes a stack quantity plain below 100,000, as "…K" below 10,000,000 and as "…M" above it, changing
	 * colour at each step (injected-client-1.12.37, class op - the ItemComposition one - method bk(int); class
	 * lh, method ag(int, int) has the same three bands).
	 *
	 * <p>Spelled out here as literals rather than read off the class, because the whole point of them is that
	 * they are somebody else's numbers.
	 */
	@Test
	public void theThresholdsAreTheGamesOwnStackSizeBands()
	{
		assertEquals("the client prints a plain number below this", 100_000L, GpFormat.TIER_WHITE);
		assertEquals("and switches to M - and to green - at this", 10_000_000L, GpFormat.TIER_GREEN);
	}

	/**
	 * And the two colours the upper bands SHIP as, to the hex digit: the client's own {@code <col=ffffff>} and
	 * {@code <col=00ff80>}. Since N9a all three bands are config items and none of the colours is fixed, so
	 * these two constants are defaults - what {@code valueColourMid} and {@code valueColourHigh} start at, the
	 * way the bottom band starts at the client's {@code <col=ffff00>} (all three pinned in
	 * {@code LootAndBeamConfigTest}).
	 */
	@Test
	public void theTwoBandColoursAreTheGamesOnesExactly()
	{
		assertEquals("<col=ffffff>", 0xFFFFFFFF, GpFormat.WHITE_COLOUR.getRGB());
		assertEquals("<col=00ff80>", 0xFF00FF80, GpFormat.GREEN_COLOUR.getRGB());

		// The same two, written the way the client's colour tags spell them.
		assertEquals(Color.decode("#FFFFFF"), GpFormat.WHITE_COLOUR);
		assertEquals(Color.decode("#00FF80"), GpFormat.GREEN_COLOUR);
		assertEquals("a fully opaque colour, like every other one in the panel", 255,
			GpFormat.GREEN_COLOUR.getAlpha());
	}

	/**
	 * Every boundary, from both sides: a threshold belongs to the band it OPENS, so 99,999 is still the base
	 * colour and 100,000 is white. This is the one thing about the rule anybody could get wrong by one, and it
	 * is the client's own rule - it compares {@code n < 100000} and {@code n < 10000000}.
	 */
	@Test
	public void everyBandStartsAtItsOwnThreshold()
	{
		assertEquals(0, GpFormat.tier(0));
		assertEquals(0, GpFormat.tier(1));
		assertEquals(0, GpFormat.tier(99_999));
		assertEquals(1, GpFormat.tier(100_000));
		assertEquals(1, GpFormat.tier(9_999_999));
		assertEquals(2, GpFormat.tier(10_000_000));
		assertEquals("and there is nothing above the last band", 2, GpFormat.tier(999_999_999_999L));
		assertEquals(2, GpFormat.tier(Long.MAX_VALUE));
	}

	/**
	 * The colours those bands hand back, at the same four edges (contract N9a, 2026-09-14, the user in the live
	 * session: "have a way in the plugin settings to change these colors using a color wheel or other easy
	 * method"): ALL THREE are the caller's now - the three config items behind RuneLite's colour pickers - and
	 * the rule's whole job is to pick which of the three a figure falls into.
	 *
	 * <p>Three DISTINCT colours go in, none of them a shipped default, so a band handing back the wrong one
	 * cannot pass here; and each comes back as the very object it was given ({@code assertSame}), because
	 * nothing in this class has an opinion about anybody's colour.
	 */
	@Test
	public void everyBandIsPaintedInItsOwnColourAndAllThreeAreTheUsersOwn()
	{
		final Color under = new Color(1, 2, 3);
		final Color mid = new Color(4, 5, 6);
		final Color high = new Color(7, 8, 9);

		assertSame("0 gp is the bottom band", under, GpFormat.tierColour(0, under, mid, high));
		assertSame("and so is everything up to the first threshold",
			under, GpFormat.tierColour(99_999, under, mid, high));
		assertSame("100k opens the middle band", mid, GpFormat.tierColour(100_000, under, mid, high));
		assertSame(mid, GpFormat.tierColour(9_999_999, under, mid, high));
		assertSame("10m opens the top band", high, GpFormat.tierColour(10_000_000, under, mid, high));
		assertSame(high, GpFormat.tierColour(999_999_999_999L, under, mid, high));
		assertSame("and there is nothing above it", high, GpFormat.tierColour(Long.MAX_VALUE, under, mid, high));

		// The band follows the label, so a negative figure is banded by the magnitude compact() prints.
		assertSame(mid, GpFormat.tierColour(-250_000, under, mid, high));

		// A caller with no colour for a band gets its own null back there, and no exception - and the bands it
		// did name are untouched by the one it did not.
		assertNull(GpFormat.tierColour(99_999, null, mid, high));
		assertNull(GpFormat.tierColour(100_000, under, null, high));
		assertNull(GpFormat.tierColour(10_000_000, under, mid, null));
		assertSame(mid, GpFormat.tierColour(100_000, null, mid, null));
	}

	/**
	 * The shipped scale, through the same rule: hand it the three DEFAULTS and every band reads exactly as the
	 * game's own coin stack does - the client's yellow, {@link GpFormat#WHITE_COLOUR} and
	 * {@link GpFormat#GREEN_COLOUR}. This is what a user who never opens a picker sees, and it is why N9a could
	 * hand the colours over without changing what anybody's panel looks like.
	 */
	@Test
	public void theShippedThreeAreTheGamesOwnCoinStackScale()
	{
		final Color yellow = new Color(0xFFFF00);

		assertSame(yellow, GpFormat.tierColour(99_999, yellow, GpFormat.WHITE_COLOUR, GpFormat.GREEN_COLOUR));
		assertSame("100k and up ships white", GpFormat.WHITE_COLOUR,
			GpFormat.tierColour(100_000, yellow, GpFormat.WHITE_COLOUR, GpFormat.GREEN_COLOUR));
		assertSame("10m and up ships green", GpFormat.GREEN_COLOUR,
			GpFormat.tierColour(10_000_000, yellow, GpFormat.WHITE_COLOUR, GpFormat.GREEN_COLOUR));
	}

	/**
	 * The band follows the LABEL: a figure is banded by the magnitude {@link GpFormat#compact(long)} prints,
	 * so a row that reads "250.00k" is white whichever sign the input carried. (A negative gp figure is a bug
	 * in the input either way - see {@link #aNegativeFigureIsShownAsItsAbsoluteValue}.)
	 */
	@Test
	public void aNegativeFigureIsBandedByTheLabelItPrints()
	{
		assertEquals("250.00k", GpFormat.compact(-250_000));
		assertEquals(1, GpFormat.tier(-250_000));
		assertEquals(0, GpFormat.tier(-99_999));
		assertEquals(2, GpFormat.tier(-10_000_000));
		assertEquals("clamped to the ceiling, as compact() clamps it", 2, GpFormat.tier(Long.MIN_VALUE));
	}
}
