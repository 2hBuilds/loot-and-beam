package com.lootandbeam.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import net.runelite.api.coords.WorldPoint;
import org.junit.Test;

/** {@link WorkbenchTiles}: the off-screen tile, the flank axis, and the pin ({@link WorkbenchTiles.Anchor}). */
public class WorkbenchTilesTest
{
	@Test
	public void anOffScreenTileKeepsItsScenePositionAndHasNoCanvasPoint()
	{
		final WorkbenchTiles.Tile t = WorkbenchTiles.Tile.offScreen(50, 48);
		assertEquals(50, t.sceneX);
		assertEquals(48, t.sceneY);
		assertFalse(t.onScreen);
		assertEquals(Integer.MIN_VALUE, t.canvasX);
		assertEquals(Integer.MIN_VALUE, t.canvasY);
		assertTrue(t.toString(), t.toString().contains("off screen"));
		assertEquals(t, WorkbenchTiles.Tile.offScreen(50, 48));
		assertEquals(t.hashCode(), WorkbenchTiles.Tile.offScreen(50, 48).hashCode());
		assertNotEquals(t, WorkbenchTiles.Tile.offScreen(50, 49));
		assertNotEquals(t, new WorkbenchTiles.Tile(50, 48, Integer.MIN_VALUE, Integer.MIN_VALUE));

		final WorkbenchTiles.Tile on = new WorkbenchTiles.Tile(50, 48, 400, 244);
		assertTrue(on.onScreen);
		assertTrue(on.toString(), on.toString().contains("400,244"));
	}

	@Test
	public void theFlankAxisIsEastWestByDefaultAndNormalised()
	{
		final WorkbenchTiles.Tile c = new WorkbenchTiles.Tile(50, 48, 400, 244);
		final WorkbenchTiles plain = new WorkbenchTiles(null, c, null);
		assertEquals(1, plain.axisX);
		assertEquals(0, plain.axisY);
		assertEquals(1, WorkbenchTiles.none().axisX);

		final WorkbenchTiles ns = new WorkbenchTiles(null, c, null, 0, 1);
		assertEquals(0, ns.axisX);
		assertEquals(1, ns.axisY);
		assertEquals("only whether Y is zero matters", 1, new WorkbenchTiles(null, c, null, 5, -3).axisY);
		assertEquals(0, new WorkbenchTiles(null, c, null, 5, -3).axisX);
		assertEquals(1, new WorkbenchTiles(null, c, null, 0, 0).axisX);
		assertTrue(ns.toString(), ns.toString().contains("axis=0,1"));
	}

	@Test
	public void anAnchorCarriesTheCentreViewPlaneAndAxis()
	{
		final WorkbenchTiles.Anchor a = new WorkbenchTiles.Anchor(new WorldPoint(3200, 3400, 1), 0, 1, 0);
		assertEquals(new WorldPoint(3200, 3400, 1), a.centre);
		assertEquals(0, a.worldViewId);
		assertEquals(1, a.plane());
		assertEquals(1, a.axisX);
		assertEquals(0, a.axisY);
		assertEquals(6, WorkbenchTiles.Anchor.REACH);

		final WorkbenchTiles.Anchor ns = new WorkbenchTiles.Anchor(new WorldPoint(3200, 3400, 1), 7, 4, 9);
		assertEquals("only whether Y is zero matters", 0, ns.axisX);
		assertEquals(1, ns.axisY);
		assertEquals(7, ns.worldViewId);

		assertEquals(a, new WorkbenchTiles.Anchor(new WorldPoint(3200, 3400, 1), 0, 2, 0));
		assertEquals(a.hashCode(), new WorkbenchTiles.Anchor(new WorldPoint(3200, 3400, 1), 0, 2, 0).hashCode());
		assertNotEquals(a, ns);
		assertNotEquals(a, new WorkbenchTiles.Anchor(new WorldPoint(3200, 3400, 0), 0, 1, 0));
		assertNotEquals(a, new WorkbenchTiles.Anchor(new WorldPoint(3200, 3400, 1), 1, 1, 0));
		assertTrue(a.toString(), a.toString().contains("worldView=0"));

		try
		{
			new WorkbenchTiles.Anchor(null, 0, 1, 0);
			fail("a pin needs a centre");
		}
		catch (IllegalArgumentException expected)
		{
			// expected
		}
	}
}
