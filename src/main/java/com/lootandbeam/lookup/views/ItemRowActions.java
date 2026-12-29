/*
 * Loot and Beam addition to the forked Loot Lookup views (not part of upstream loot-lookup-plugin).
 * Licensed under the same BSD-2 terms as the rest of this package; see LICENSE-loot-lookup.txt.
 */
package com.lootandbeam.lookup.views;

import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import javax.annotation.Nullable;
import javax.swing.ImageIcon;
import net.runelite.client.ui.ColorScheme;

/**
 * Hook the drop-table rows call so the rest of Loot and Beam can react to an item without the views knowing
 * anything about beams. When a {@code LookupPanel} has no actions installed (null), every row behaves exactly
 * as upstream Loot Lookup: a click opens the item's wiki page and no badge is drawn.
 *
 * <p>All three methods are called on the Swing EDT - {@link #badgeText} and {@link #badgeColor} while a row
 * is being built or refreshed, so they must be cheap and must not block.
 */
public interface ItemRowActions {
	/**
	 * Left-click on a row (list or grid view). Replaces the upstream "open the wiki page" click.
	 *
	 * <p>The click's own position comes with it, because Loot and Beam answers it with a menu that opens where
	 * the pointer is: {@code source} is the component the click landed on and {@code x} / {@code y} are the
	 * point inside it, exactly as {@link java.awt.event.MouseEvent#getX()} reports them.
	 */
	void onItemClicked(String itemName, Component source, int x, int y);

	/** Short text for the row badge (a beam name), or null when the item has nothing to show. */
	@Nullable String badgeText(String itemName);

	/** The badge as its tool tip reads it, with anything about the item that the short text leaves out. */
	default String badgeTip(String itemName, String badge) {
		return badge;
	}

	/** Swatch colour for the badge; only consulted when {@link #badgeText} returned non-null. May be null. */
	@Nullable Color badgeColor(String itemName);

	/** The 9px badge swatch the rows draw; neutral grey when the colour is null. */
	static ImageIcon swatch(@Nullable Color colour) {
		int size = 9;
		BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		try {
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g.setColor(colour == null ? ColorScheme.MEDIUM_GRAY_COLOR : colour);
			g.fillRoundRect(0, 0, size, size, 3, 3);
			g.setColor(ColorScheme.BORDER_COLOR);
			g.drawRoundRect(0, 0, size - 1, size - 1, 3, 3);
		} finally {
			g.dispose();
		}
		return new ImageIcon(img);
	}
}
