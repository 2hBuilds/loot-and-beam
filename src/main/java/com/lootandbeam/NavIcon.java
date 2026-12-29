package com.lootandbeam;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

/**
 * The sidebar button's icon, 16 x 16 px: an open chest, its beam and two pets on an orbit, and, unless the player
 * chose "Chest only", the 2hBuilds coin top-left ({@link CoinGlyph}) laid on top of it as the last layer, so the coin
 * is always whole; the light runs under it. Drawn in code, so it needs no image file.
 */
public final class NavIcon {
	/** The sidebar icon size. */
	public static final int SIZE = 16;

	/** The picture, a letter a pixel: {@link #COLOURS} holds each letter's colour, a dot is empty. */
	private static final String[] PICTURE = {
		".....111123WW321",
		"......11123WWYO1",
		".......1123WWOo1",
		".......1123Wu321",
		"........123uu321",
		".........WFuW32.",
		".........FfWW3..",
		".........abbbbc.",
		"........bk4WW4kc",
		"........bk4WW4kc",
		"........aaaaabbb",
		"........bGGKKGGc",
		"........bGGbbGGc",
		"........bGGGGGGc",
		"........bggggggc",
		"........cccccccc"
	};
	private static final String LETTERS = "1234WabcGgkKuYOoFf";
	private static final int[] COLOURS = {
		0x6B48D6F0, 0xB248D6F0, 0xF248D6F0, 0xFF48D6F0, 0xFFFAFAFF, 0xFFE2A068,
		0xFFAA6838, 0xFF683C20, 0xFF227446, 0xFF12482E, 0xFF0C2828, 0xFF100E14,
		0xFF243EA4, 0xFFFFF4B4, 0xFFF48E20, 0xFFBA5612, 0xFFFF7CC4, 0xFFBE3284
	};

	private NavIcon() {
	}

	/** A new 16 x 16 ARGB image of the icon the choice asks for. */
	public static BufferedImage create(LootAndBeamConfig.SidebarIcon choice) {
		BufferedImage img = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
		for (int y = 0; y < SIZE; y++) {
			for (int x = 0; x < SIZE; x++) {
				int letter = LETTERS.indexOf(PICTURE[y].charAt(x));
				if (letter >= 0) {
					img.setRGB(x, y, COLOURS[letter]);
				}
			}
		}
		if (choice.coin()) {
			Graphics2D g = img.createGraphics();
			CoinGlyph.paint(g);
			g.dispose();
		}
		return img;
	}
}
