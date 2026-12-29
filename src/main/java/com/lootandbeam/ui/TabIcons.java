package com.lootandbeam.ui;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.SwingConstants;
import javax.swing.border.Border;
import javax.swing.border.CompoundBorder;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.components.materialtabs.MaterialTab;
import net.runelite.client.ui.components.materialtabs.MaterialTabGroup;

/**
 * The sidebar's four tabs: <b>Drops | Build | Saved | Items</b>, as short TEXT labels in the RuneScape small
 * font (hardening contract F18, user decision D5, 2026-09-09).
 *
 * <p>They used to be four 16 px pictures drawn in code, because four words in the default face do not fit the
 * 225 px sidebar - {@link MaterialTab} pads 10 px each side, and four tabs plus the group's gaps came out over
 * the column. A picture nobody has seen before says nothing, though: the tooltip was doing all the work. So the
 * labels are words, and the room comes from the two places that had it to give - the small font, and
 * {@value #PAD} px of side padding in place of MaterialTab's 10. The class keeps its name because the tabs are
 * still built here and nothing else in the package refers to them.
 *
 * <p>{@link MaterialTab#select()} and {@link MaterialTab#unselect()} put the 10 px borders back every time the
 * selection moves, so the narrow ones are re-applied in an override of each - which is also why the borders are
 * static: the super constructor calls {@code unselect()} before any field of the subclass exists.
 *
 * <p>{@code LootAndBeamPanelTest} measures the strip: nothing in the sidebar may ask for more than the column
 * ({@link Ui#CONTENT_WIDTH} less the panel's margins), because it never scrolls sideways.
 */
final class TabIcons {
	static final String DROPS = "Drops";
	static final String BUILD = "Build";
	static final String SAVED = "Saved";
	static final String ITEMS = "Items";

	static final String DROPS_TIP = "Drops - wiki drop tables";
	static final String BUILD_TIP = "Build - make a beam and an orbit";
	static final String SAVED_TIP = "Saved - your beams and orbits";
	static final String ITEMS_TIP = "Items - which item gets which beam and orbit";

	/**
	 * Side padding inside a tab, px: MaterialTab's own is 10, and four of those do not fit the column.
	 * MEASURED at {@value #PAD}: the strip comes out 206 px inside the 225 px sidebar, so the widest word
	 * ("Drops") draws whole with room to spare ({@code LootAndBeamPanelTest.theFourTabsAreShortWordsThatFitTheColumn}).
	 */
	private static final int PAD = 6;
	/** MaterialTab's selected border with {@value #PAD} px sides: the brand underline, then the padding. */
	private static final Border SELECTED = new CompoundBorder(
		BorderFactory.createMatteBorder(0, 0, 1, 0, ColorScheme.BRAND_ORANGE),
		BorderFactory.createEmptyBorder(5, PAD, 4, PAD));
	private static final Border UNSELECTED = BorderFactory.createEmptyBorder(5, PAD, 5, PAD);

	private TabIcons() {
	}

	/**
	 * One tab of the strip. The caller adds it to the group and hangs its {@code onSelectEvent} on it, exactly
	 * as it would a tab built with {@code new MaterialTab(...)}.
	 *
	 * @param label   the word on the tab - one short word, so four of them fit the column
	 * @param tooltip the full name of the tab, which the word cannot carry
	 */
	static MaterialTab tab(String label, String tooltip, MaterialTabGroup group, JComponent content) {
		MaterialTab t = new TextTab(label, group, content);
		t.setToolTipText(tooltip);
		return t;
	}

	/** A {@link MaterialTab} that keeps the narrow padding whichever way the selection moves. */
	private static final class TextTab extends MaterialTab {
		TextTab(String label, MaterialTabGroup group, JComponent content) {
			super(label, group, content);
			setFont(FontManager.getRunescapeSmallFont());
			setHorizontalAlignment(SwingConstants.CENTER);
			// The super constructor has just called unselect() - through the override below, so the border is
			// already the narrow one; this is here for a future MaterialTab that stops doing that.
			setBorder(UNSELECTED);
		}

		@Override public boolean select() {
			boolean selected = super.select();
			if (selected) {
				setBorder(SELECTED);
			}
			return selected;
		}

		@Override public void unselect() {
			super.unselect();
			setBorder(UNSELECTED);
		}
	}
}
