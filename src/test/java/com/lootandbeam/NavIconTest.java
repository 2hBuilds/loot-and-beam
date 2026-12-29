package com.lootandbeam;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import org.junit.Test;

/**
 * The sidebar icon: the coin whole and on top, and the coin-less choice the same picture with nothing moved. The user
 * picked a picture whose light runs under the coin (number 109, 2026-12-21), so it is not held clear of it.
 */
public class NavIconTest
{
	private static BufferedImage coinAlone()
	{
		final BufferedImage img = new BufferedImage(NavIcon.SIZE, NavIcon.SIZE, BufferedImage.TYPE_INT_ARGB);
		final Graphics2D g = img.createGraphics();
		CoinGlyph.paint(g);
		g.dispose();
		return img;
	}

	@Test
	public void theCoinIsTheTopLayerAndWhole()
	{
		final BufferedImage with = NavIcon.create(LootAndBeamConfig.SidebarIcon.WITH_COIN);
		final BufferedImage without = NavIcon.create(LootAndBeamConfig.SidebarIcon.NO_COIN);
		final BufferedImage coin = coinAlone();
		assertEquals(16, with.getWidth());
		assertEquals(16, with.getHeight());
		for (int y = 0; y < NavIcon.SIZE; y++)
		{
			for (int x = 0; x < NavIcon.SIZE; x++)
			{
				if ((coin.getRGB(x, y) >>> 24) == 255)
				{
					assertEquals("coin pixel " + x + "," + y, coin.getRGB(x, y), with.getRGB(x, y));
				}
				if ((coin.getRGB(x, y) >>> 24) == 0)
				{
					assertEquals("picture pixel " + x + "," + y, without.getRGB(x, y), with.getRGB(x, y));
				}
			}
		}
	}

	@Test
	public void theChestStandsOnTheBottomEdgeBesideTheCoin()
	{
		final BufferedImage picture = NavIcon.create(LootAndBeamConfig.SidebarIcon.NO_COIN);
		for (int x = 0; x < NavIcon.SIZE; x++)
		{
			assertEquals("column " + x, x >= 8, (picture.getRGB(x, 15) >>> 24) == 255);
		}
		for (int y = 0; y < NavIcon.SIZE; y++)
		{
			assertTrue("the light and the chest leave no empty row " + y, (picture.getRGB(11, y) >>> 24) == 255);
		}
	}
}
