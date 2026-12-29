package com.lootandbeam;

import net.runelite.api.coords.WorldPoint;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/** Which drops are news, and the one message a tick makes of them. */
public class DropAlertsTest
{
	private static final WorldPoint TILE = new WorldPoint(3200, 3200, 0);
	private final DropAlerts alerts = new DropAlerts();

	@Before
	public void setUp()
	{
		alerts.start(100, false);
	}

	@Test
	public void oneDropIsNamed()
	{
		alerts.spawned(200, TILE, 1, 500, "Twisted bow", 1);
		assertEquals("Twisted bow dropped", alerts.flush(200));
		assertNull("told once", alerts.flush(201));
	}

	@Test
	public void aQuantityIsShownAndSeveralItemsShareOneMessage()
	{
		alerts.spawned(200, TILE, 995, 500, "Coal", 250);
		assertEquals("250 x Coal dropped", alerts.flush(200));

		alerts.spawned(300, TILE, 1, 600, "Twisted bow", 1);
		alerts.spawned(300, TILE, 2, 600, "Bones", 1);
		alerts.spawned(300, TILE, 3, 600, "Coins", 9);
		assertEquals("Twisted bow and 2 more dropped", alerts.flush(300));
	}

	@Test
	public void severalPilesOfOneNameInATickAreOneEntry()
	{
		alerts.spawned(200, TILE, 2, 500, "Bones", 1);
		alerts.spawned(200, TILE, 2, 500, "Bones", 1);
		assertEquals("2 x Bones dropped", alerts.flush(200));
	}

	@Test
	public void aPileSentAgainLaterIsQuietAndANewOneIsNot()
	{
		alerts.spawned(200, TILE, 2, 500, "Bones", 1);
		alerts.flush(200);
		alerts.spawned(260, TILE, 2, 500, "Bones", 1);
		alerts.spawned(261, TILE, 2, 501, "Bones", 1);
		assertNull("the same pile, despawn time a tick either way", alerts.flush(261));

		alerts.spawned(262, TILE, 2, 562, "Bones", 1);
		assertEquals("Bones dropped", alerts.flush(262));
		alerts.spawned(263, TILE, 2, 563, "Bones", 1);
		assertEquals("a drop on the very next tick is new", "Bones dropped", alerts.flush(263));
	}

	@Test
	public void aPileRecordedSilentlyStaysQuiet()
	{
		alerts.spawned(200, TILE, 2, 500, null, 1);
		alerts.spawned(250, TILE, 2, 500, "Bones", 1);
		assertNull(alerts.flush(250));
	}

	@Test
	public void theLoginReplayAndThePluginStartAreQuiet()
	{
		alerts.loggedIn(200);
		alerts.spawned(200, TILE, 2, 500, "Bones", 1);
		assertNull(alerts.flush(200));

		final DropAlerts fresh = new DropAlerts();
		fresh.spawned(10, TILE, 2, 500, "Bones", 1);
		assertNull("before the plugin has started", fresh.flush(10));
		fresh.start(100, true);
		fresh.spawned(101, TILE, 3, 500, "Coins", 1);
		assertNull("inside the start window", fresh.flush(101));
		fresh.spawned(102, TILE, 4, 500, "Coal", 1);
		assertEquals("Coal dropped", fresh.flush(102));
	}

	@Test
	public void aDropThatJoinsYourStackIsADrop()
	{
		alerts.grew(200, "Coal", 50);
		assertEquals("50 x Coal dropped", alerts.flush(200));
		alerts.grew(201, "Coal", -50);
		alerts.grew(201, null, 50);
		assertNull("a stack that shrinks, or has its bell off, is no news", alerts.flush(201));
	}

	@Test
	public void theTickAfterALoginIsQuietButNotTheTickAfterARegionLine()
	{
		alerts.loggedIn(200);
		alerts.spawned(201, TILE, 2, 500, "Bones", 1);
		assertNull("a login's piles may come a tick late", alerts.flush(201));

		alerts.loggedIn(300);
		alerts.spawned(300, TILE, 3, 600, "Coins", 1);
		assertNull(alerts.flush(300));
		alerts.spawned(301, TILE, 4, 601, "Coal", 1);
		assertEquals("Coal dropped", alerts.flush(301));

		alerts.forget();
		alerts.loggedIn(400);
		alerts.spawned(401, TILE, 5, 700, "Bones", 1);
		assertNull("a hop is a login", alerts.flush(401));
	}

	@Test
	public void aDespawnedOrForgottenPileIsNewAgain()
	{
		alerts.spawned(200, TILE, 2, 300, "Bones", 1);
		alerts.flush(200);
		alerts.flush(301);
		alerts.spawned(302, TILE, 2, 300, "Bones", 1);
		assertEquals("Bones dropped", alerts.flush(302));

		alerts.forget();
		alerts.spawned(310, TILE, 2, 300, "Bones", 1);
		assertEquals("Bones dropped", alerts.flush(299));
	}
}
