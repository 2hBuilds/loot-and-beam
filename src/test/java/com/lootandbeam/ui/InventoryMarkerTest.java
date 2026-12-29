package com.lootandbeam.ui;

import java.awt.Canvas;
import java.awt.Dimension;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import javax.annotation.Nullable;
import javax.swing.SwingUtilities;
import net.runelite.api.Client;
import net.runelite.api.ItemComposition;
import net.runelite.api.KeyCode;
import net.runelite.api.Menu;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.Point;
import net.runelite.api.events.MenuOpened;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.game.ItemManager;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * "Mark items from inventory": the shift + right-click "Set beam" entry on an item you are carrying, and the
 * click that opens the Build tab bound to it (proposal addendum M1) - plus, for an item that already has a beam,
 * the "Remove beam" entry directly under it (contract N2, 2026-09-11) and the click that takes everything off.
 *
 * <p>No client and no screen. The client, its menu, the item manager and every menu entry are mocks; the canvas
 * is a bare {@link Canvas} (never realised, so nothing native is created) and the door is a seam that records
 * what it was asked for. What the panel does with the name is {@code LootAndBeamPanelTest}'s. This is the menu
 * half: when an entry appears, where it appears, what it says, and what a click hands over.
 *
 * <p>The menus below are built the way the client hands them over - <b>reversed</b>, so index 0 is the entry
 * shown at the BOTTOM (Cancel) and the last is the one at the top.
 */
public class InventoryMarkerTest
{
	private static final int DRAGON_BONES = 536;
	private static final int NOTED_DRAGON_BONES = 537;
	private static final String TARGET = "<col=ff9040>Dragon bones</col>";
	/** Where the pointer is when the entry is clicked, in the client's own (unstretched) canvas space. */
	private static final Point MOUSE = new Point(311, 244);

	private Client client;
	private Menu menu;
	private ItemManager itemManager;
	/** The entry the marker creates; RETURNS_SELF so its fluent setters chain the way the real one does. */
	private MenuEntry created;
	/** The SECOND entry of a menu that gets one (N2's "Remove beam"); the stub hands it back on the second call. */
	private MenuEntry createdSecond;
	private Canvas canvas;
	private final AtomicBoolean on = new AtomicBoolean(true);
	private final List<Object[]> opened = new ArrayList<>();
	/** Every item name the "Remove beam" entry handed the panel, in order. */
	private final List<String> removed = new ArrayList<>();
	/** The RAW widget item ids the marker asked the plugin's predicate about, in order. */
	private final List<Integer> asked = new ArrayList<>();
	/** What that predicate answers: the raw ids the store would say already have a beam. */
	private final Set<Integer> assigned = new HashSet<>();
	private InventoryMarker marker;

	@Before
	public void setUp()
	{
		client = mock(Client.class);
		menu = mock(Menu.class);
		itemManager = mock(ItemManager.class);
		created = mock(MenuEntry.class, Mockito.RETURNS_SELF);
		createdSecond = mock(MenuEntry.class, Mockito.RETURNS_SELF);
		canvas = new Canvas();
		canvas.setSize(765, 503);
		opened.clear();
		removed.clear();
		asked.clear();
		assigned.clear();

		when(client.getMenu()).thenReturn(menu);
		when(client.getCanvas()).thenReturn(canvas);
		when(client.getMouseCanvasPosition()).thenReturn(MOUSE);
		// Every test below is a SHIFT + right-click unless it says otherwise; the ones that are not say so by
		// putting the key back down.
		when(client.isKeyPressed(KeyCode.KC_SHIFT)).thenReturn(true);
		// One entry per menu unless the item has a beam, and then two: the first call gets the "Set beam" entry,
		// the second the "Remove beam" one, in the order the marker creates them.
		when(menu.createMenuEntry(anyInt())).thenReturn(created, createdSecond);
		// The default game: nothing is noted, so an id is its own canonical form.
		when(itemManager.canonicalize(anyInt())).thenAnswer(i -> i.getArgument(0));
		names(DRAGON_BONES, "Dragon bones");

		marker = new InventoryMarker(client, itemManager, on::get,
			(name, anchor, x, y) -> opened.add(new Object[]{name, anchor, x, y}),
			// The plugin's own gate: store.hasAssignment(itemManager.canonicalize(id)), recorded here so the
			// tests can see that it is asked with the RAW widget id and only when it is worth asking.
			id ->
			{
				asked.add(id);
				return assigned.contains(id);
			},
			removed::add);
	}

	// ---------------------------------------------------------------- when the entry is added

	@Test
	public void theEntryIsFiledUnderTheItemsExamineAndCarriesItsName()
	{
		marker.onMenuOpened(inventoryMenu(DRAGON_BONES, TARGET));

		verify(client).isKeyPressed(KeyCode.KC_SHIFT);

		// Examine sits at index 1 of the reversed array; taking its slot pushes Examine up one and leaves this
		// entry at the bottom of the menu, immediately above Cancel.
		verify(menu).createMenuEntry(1);
		verify(created).setOption(InventoryMarker.OPTION);
		assertEquals("Set beam", InventoryMarker.OPTION);
		verify(created).setTarget(TARGET);
		verify(created).setType(MenuAction.RUNELITE);
		// One item, one entry - the item's other options must not each get their own.
		verify(menu, times(1)).createMenuEntry(anyInt());
	}

	@Test
	public void nothingIsAddedOrEvenLookedAtWhileTheToggleIsOff()
	{
		on.set(false);
		marker.onMenuOpened(inventoryMenu(DRAGON_BONES, TARGET));

		verify(client, never()).getMenu();
		verifyNoInteractions(menu);
		// Off costs one boolean per menu and nothing else: no key read, no widget walk, no item lookup.
		verify(client, never()).isKeyPressed(anyInt());
		verifyNoInteractions(itemManager);
		assertTrue(opened.isEmpty());

		// And with the key held it is still off: the setting is the outer gate, not the key.
		when(client.isKeyPressed(KeyCode.KC_SHIFT)).thenReturn(true);
		marker.onMenuOpened(inventoryMenu(DRAGON_BONES, TARGET));
		verifyNoInteractions(menu);
		verify(client, never()).isKeyPressed(anyInt());
		assertTrue(opened.isEmpty());
	}

	/**
	 * Shift + right-click ONLY - the way the bundled Inventory Tags plugin offers its own inventory entry
	 * (InventoryTagsPlugin.onMenuOpened, 1.12.37). A plain right-click on an item leaves the menu the game built
	 * it, so nothing of ours is ever in the way of Wear/Use/Drop.
	 */
	@Test
	public void aPlainRightClickGetsNothingEvenWithTheSettingOn()
	{
		when(client.isKeyPressed(KeyCode.KC_SHIFT)).thenReturn(false);

		marker.onMenuOpened(inventoryMenu(DRAGON_BONES, TARGET));

		verify(client).isKeyPressed(KeyCode.KC_SHIFT);
		verify(client, never()).getMenu();
		verifyNoInteractions(menu);
		// The key is checked before the menu is walked, so an unshifted right-click never names the item either.
		verifyNoInteractions(itemManager);
		assertTrue(opened.isEmpty());

		// Hold shift and the same menu gets the entry.
		when(client.isKeyPressed(KeyCode.KC_SHIFT)).thenReturn(true);
		marker.onMenuOpened(inventoryMenu(DRAGON_BONES, TARGET));
		verify(menu, times(1)).createMenuEntry(anyInt());
		verify(created).setOption(InventoryMarker.OPTION);
	}

	@Test
	public void onlyTheRealInventoryGetsIt()
	{
		// The bank's copy of your inventory is a different component, and so are the deposit box, shops and
		// trade screens: dropping an item is not the next thing you would do in any of them.
		marker.onMenuOpened(menuOn(widget(InterfaceID.Bankside.ITEMS, DRAGON_BONES), TARGET));
		verifyNoInteractions(menu);

		// An entry with no widget at all (a ground item, an NPC, the "Walk here" of an empty tile).
		marker.onMenuOpened(menuOn(null, TARGET));
		verifyNoInteractions(menu);

		// The inventory, but not the item's Examine: a "Use X on Y" menu carries no op-10 entry.
		final MenuOpened wrongOp = new MenuOpened();
		wrongOp.setMenuEntries(new MenuEntry[]{
			entry("Cancel", 0, null, ""),
			entry("Examine", 7, widget(InterfaceID.Inventory.ITEMS, DRAGON_BONES), TARGET)});
		marker.onMenuOpened(wrongOp);
		verifyNoInteractions(menu);
	}

	@Test
	public void anItemTheGamesListCannotNameGetsNoEntry()
	{
		names(DRAGON_BONES, "null"); // what the client calls an id with no definition
		marker.onMenuOpened(inventoryMenu(DRAGON_BONES, TARGET));
		verifyNoInteractions(menu);

		names(DRAGON_BONES, "   ");
		marker.onMenuOpened(inventoryMenu(DRAGON_BONES, TARGET));
		verifyNoInteractions(menu);

		names(DRAGON_BONES, null);
		marker.onMenuOpened(inventoryMenu(DRAGON_BONES, TARGET));
		verifyNoInteractions(menu);
	}

	@Test
	public void anEmptyOrAbsentMenuIsNotAnError()
	{
		marker.onMenuOpened(null);
		final MenuOpened empty = new MenuOpened();
		empty.setMenuEntries(new MenuEntry[0]);
		marker.onMenuOpened(empty);
		verifyNoInteractions(menu);
	}

	// ---------------------------------------------------------------- the second entry (N2)

	/** An item with nothing on it gets "Set beam" and nothing else: an entry that would do nothing is not drawn. */
	@Test
	public void anItemWithNoBeamGetsNoRemoveEntry()
	{
		marker.onMenuOpened(inventoryMenu(DRAGON_BONES, TARGET));

		verify(menu, times(1)).createMenuEntry(anyInt());
		verify(created).setOption(InventoryMarker.OPTION);
		verify(created, never()).setOption(InventoryMarker.REMOVE_OPTION);
		assertEquals("and the store was asked about the raw widget id",
			Collections.singletonList(DRAGON_BONES), asked);
	}

	/**
	 * "Remove beam" (contract N2) appears on an item that already has one, directly UNDER "Set beam" and
	 * carrying the same item name. Both entries are created at the Examine's own index: the menu array is
	 * reversed, so the second insert pushes "Set beam" up one and leaves this one below it.
	 */
	@Test
	public void theRemoveEntrySitsDirectlyUnderSetBeam()
	{
		assigned.add(DRAGON_BONES);

		marker.onMenuOpened(inventoryMenu(DRAGON_BONES, TARGET));

		verify(menu, times(2)).createMenuEntry(1);
		verify(menu, times(2)).createMenuEntry(anyInt());
		verify(created).setOption(InventoryMarker.OPTION);
		verify(createdSecond).setOption(InventoryMarker.REMOVE_OPTION);
		assertEquals("Remove beam", InventoryMarker.REMOVE_OPTION);
		verify(createdSecond).setTarget(TARGET);
		verify(createdSecond).setType(MenuAction.RUNELITE);
	}

	/** Clicking it hands the panel the item name and nothing else: the whole answer is in the sidebar. */
	@Test
	public void clickingRemoveBeamHandsThePanelTheItemName() throws Exception
	{
		assigned.add(DRAGON_BONES);
		marker.onMenuOpened(inventoryMenu(DRAGON_BONES, TARGET));

		click(createdSecond);

		assertEquals(Collections.singletonList("Dragon bones"), removed);
		assertTrue("and it is not the Set beam door", opened.isEmpty());
	}

	/**
	 * The gate is the plugin's store read against the RAW widget id (it canonicalises on its own side, exactly
	 * as the name lookup does), and it is only worth asking once the menu really is an inventory item's - so an
	 * off switch, an unshifted click and a menu that is not the inventory's never reach it.
	 */
	@Test
	public void thePredicateIsAskedAboutTheRawIdAndOnlyWhenThereIsAnEntryToDraw()
	{
		on.set(false);
		marker.onMenuOpened(inventoryMenu(NOTED_DRAGON_BONES, TARGET));
		assertTrue("the setting is the outer gate", asked.isEmpty());

		on.set(true);
		when(client.isKeyPressed(KeyCode.KC_SHIFT)).thenReturn(false);
		marker.onMenuOpened(inventoryMenu(NOTED_DRAGON_BONES, TARGET));
		assertTrue("and then the key", asked.isEmpty());

		when(client.isKeyPressed(KeyCode.KC_SHIFT)).thenReturn(true);
		marker.onMenuOpened(menuOn(widget(InterfaceID.Bankside.ITEMS, DRAGON_BONES), TARGET));
		assertTrue("the bank's copy of the inventory is not the inventory", asked.isEmpty());

		when(itemManager.canonicalize(NOTED_DRAGON_BONES)).thenReturn(DRAGON_BONES);
		marker.onMenuOpened(inventoryMenu(NOTED_DRAGON_BONES, TARGET));
		assertEquals("the raw id, which the plugin canonicalises itself",
			Collections.singletonList(NOTED_DRAGON_BONES), asked);
	}

	/** "Mark priority" sits between "Set beam" and "Remove beam", and reads the other way on a marked item. */
	@Test
	public void thePriorityEntrySitsUnderSetBeamAndSaysWhatAClickWillDo() throws Exception
	{
		for (boolean marked : new boolean[]{false, true})
		{
			final MenuEntry set = mock(MenuEntry.class, Mockito.RETURNS_SELF);
			final MenuEntry mark = mock(MenuEntry.class, Mockito.RETURNS_SELF);
			final MenuEntry remove = mock(MenuEntry.class, Mockito.RETURNS_SELF);
			when(menu.createMenuEntry(anyInt())).thenReturn(set, mark, remove);
			final List<String> told = new ArrayList<>();
			assigned.add(DRAGON_BONES);
			final InventoryMarker full = new InventoryMarker(client, itemManager, on::get,
				(name, anchor, x, y) -> opened.add(new Object[]{name, anchor, x, y}),
				assigned::contains, removed::add, id -> marked, (name, value) -> told.add(name + " " + value));

			full.onMenuOpened(inventoryMenu(DRAGON_BONES, TARGET));

			// Creation order is top to bottom: each insert at the same index pushes the earlier ones up.
			verify(set).setOption(InventoryMarker.OPTION);
			verify(mark).setOption(marked ? "Unmark priority" : "Mark priority");
			verify(mark).setTarget(TARGET);
			verify(mark).setType(MenuAction.RUNELITE);
			verify(remove).setOption(InventoryMarker.REMOVE_OPTION);
			click(mark);
			assertEquals(Collections.singletonList("Dragon bones " + !marked), told);
		}
	}

	@Test
	public void noPriorityEntryWithoutABeamOrWithoutShift()
	{
		final InventoryMarker full = new InventoryMarker(client, itemManager, on::get,
			(name, anchor, x, y) -> opened.add(new Object[]{name, anchor, x, y}),
			assigned::contains, removed::add, id -> false, (name, value) -> opened.add(new Object[0]));

		full.onMenuOpened(inventoryMenu(DRAGON_BONES, TARGET));
		verify(menu, times(1)).createMenuEntry(anyInt());
		verify(created).setOption(InventoryMarker.OPTION);

		assigned.add(DRAGON_BONES);
		when(client.isKeyPressed(KeyCode.KC_SHIFT)).thenReturn(false);
		full.onMenuOpened(inventoryMenu(DRAGON_BONES, TARGET));
		verify(menu, times(1)).createMenuEntry(anyInt());
	}

	/** The alert entry is on every item "Set beam" is on, under the priority entry and above the remove one. */
	@Test
	public void theAlertEntrySitsUnderPriorityAndSaysWhatAClickWillDo() throws Exception
	{
		for (boolean on : new boolean[]{false, true})
		{
			final MenuEntry set = mock(MenuEntry.class, Mockito.RETURNS_SELF);
			final MenuEntry mark = mock(MenuEntry.class, Mockito.RETURNS_SELF);
			final MenuEntry alert = mock(MenuEntry.class, Mockito.RETURNS_SELF);
			final MenuEntry remove = mock(MenuEntry.class, Mockito.RETURNS_SELF);
			when(menu.createMenuEntry(anyInt())).thenReturn(set, mark, alert, remove);
			final List<String> told = new ArrayList<>();
			assigned.add(DRAGON_BONES);
			final InventoryMarker full = new InventoryMarker(client, itemManager, this.on::get,
				(name, anchor, x, y) -> opened.add(new Object[]{name, anchor, x, y}),
				assigned::contains, removed::add, id -> false, (name, value) -> told.add("priority"));
			full.alerts(id -> on, (name, value) -> told.add(name + " " + value));

			full.onMenuOpened(inventoryMenu(DRAGON_BONES, TARGET));

			verify(set).setOption(InventoryMarker.OPTION);
			verify(mark).setOption(InventoryMarker.PRIORITY_OPTION);
			verify(alert).setOption(on ? "Stop alerting" : "Alert when it drops");
			verify(alert).setTarget(TARGET);
			verify(remove).setOption(InventoryMarker.REMOVE_OPTION);
			click(alert);
			assertEquals(Collections.singletonList("Dragon bones " + !on), told);
		}
	}

	@Test
	public void anItemWithNoBeamStillGetsTheAlertEntry()
	{
		marker.alerts(id -> false, (name, value) ->
		{
		});

		marker.onMenuOpened(inventoryMenu(DRAGON_BONES, TARGET));

		verify(menu, times(2)).createMenuEntry(anyInt());
		verify(created).setOption(InventoryMarker.OPTION);
		verify(createdSecond).setOption(InventoryMarker.ALERT_OPTION);
	}

	/** A marker built without the N2 pair is the one of addendum M1: "Set beam" and nothing else. */
	@Test
	public void aMarkerWithNoRemoveDoorDrawsOnlyTheSetBeamEntry()
	{
		final InventoryMarker plain = new InventoryMarker(client, itemManager, on::get,
			(name, anchor, x, y) -> opened.add(new Object[]{name, anchor, x, y}));
		assigned.add(DRAGON_BONES);

		plain.onMenuOpened(inventoryMenu(DRAGON_BONES, TARGET));

		verify(menu, times(1)).createMenuEntry(anyInt());
		verify(created).setOption(InventoryMarker.OPTION);
		assertTrue("and nothing was asked of the store", asked.isEmpty());
	}

	// ---------------------------------------------------------------- what a click does

	@Test
	public void clickingItOpensTheBuildTabForThatItemName() throws Exception
	{
		marker.onMenuOpened(inventoryMenu(DRAGON_BONES, TARGET));

		click();

		assertEquals(1, opened.size());
		assertEquals("Dragon bones", opened.get(0)[0]);
		assertSame("the click point is handed over against the game canvas, not the sidebar",
			canvas, opened.get(0)[1]);
		assertEquals(MOUSE.getX(), opened.get(0)[2]);
		assertEquals(MOUSE.getY(), opened.get(0)[3]);
	}

	/**
	 * The store keeps canonical ids and {@code ItemNameIndex} only indexes canonical ids, so a noted stack has
	 * to mark the item itself - which is also why the plugin's {@code ItemSpawned} canonicalises.
	 */
	@Test
	public void aNotedStackMarksTheItemItself() throws Exception
	{
		when(itemManager.canonicalize(NOTED_DRAGON_BONES)).thenReturn(DRAGON_BONES);
		marker.onMenuOpened(inventoryMenu(NOTED_DRAGON_BONES, TARGET));

		verify(itemManager).canonicalize(NOTED_DRAGON_BONES);
		click();
		assertEquals("Dragon bones", opened.get(0)[0]);
	}

	/** With no target on the Examine entry the marker paints the name itself, in the game's item colour. */
	@Test
	public void aTargetlessEntryStillShowsTheItemNameInTheUsualColour()
	{
		marker.onMenuOpened(inventoryMenu(DRAGON_BONES, ""));
		verify(created).setTarget("<col=ff9040>Dragon bones</col>");
	}

	/**
	 * Stretched mode: the client reports the pointer in the game's own space while the canvas a popup is placed
	 * against is the stretched one, so the point has to be scaled or the menu opens in the wrong corner.
	 */
	@Test
	public void theClickPointIsScaledOntoAStretchedCanvasAndClampedToIt() throws Exception
	{
		when(client.isStretchedEnabled()).thenReturn(true);
		when(client.getRealDimensions()).thenReturn(new Dimension(765, 503));
		when(client.getStretchedDimensions()).thenReturn(new Dimension(1530, 1006));
		canvas.setSize(1530, 1006);

		marker.onMenuOpened(inventoryMenu(DRAGON_BONES, TARGET));
		click();
		assertEquals(MOUSE.getX() * 2, opened.get(0)[2]);
		assertEquals(MOUSE.getY() * 2, opened.get(0)[3]);

		// A point the client cannot place (no canvas size yet) never lands outside the canvas.
		opened.clear();
		canvas.setSize(0, 0);
		click();
		assertEquals(0, opened.get(0)[2]);
		assertEquals(0, opened.get(0)[3]);
	}

	// ---------------------------------------------------------------- helpers

	/** Runs the entry's own {@code onClick} callback, then lets the Swing hop it makes finish. */
	private void click() throws Exception
	{
		click(created);
	}

	/** {@link #click()} on a named entry: the second one of a menu that got two (N2). */
	private void click(MenuEntry entry) throws Exception
	{
		@SuppressWarnings("unchecked")
		final ArgumentCaptor<Consumer<MenuEntry>> onClick = ArgumentCaptor.forClass(Consumer.class);
		verify(entry, Mockito.atLeastOnce()).onClick(onClick.capture());
		onClick.getValue().accept(entry);
		// The marker hands the door to the EDT; drain it so the record is there to read.
		SwingUtilities.invokeAndWait(() ->
		{
		});
	}

	private void names(int itemId, @Nullable String name)
	{
		final ItemComposition c = mock(ItemComposition.class);
		when(c.getName()).thenReturn(name);
		when(itemManager.getItemComposition(itemId)).thenReturn(c);
	}

	private static Widget widget(int componentId, int itemId)
	{
		final Widget w = mock(Widget.class);
		when(w.getId()).thenReturn(componentId);
		when(w.getItemId()).thenReturn(itemId);
		return w;
	}

	/** The menu an inventory item really opens, reversed: Cancel, Examine, Drop, Use, Wear. */
	private static MenuOpened inventoryMenu(int itemId, String target)
	{
		return menuOn(widget(InterfaceID.Inventory.ITEMS, itemId), target);
	}

	private static MenuOpened menuOn(@Nullable Widget w, String target)
	{
		final MenuOpened e = new MenuOpened();
		e.setMenuEntries(new MenuEntry[]{
			entry("Cancel", 0, null, ""),
			entry("Examine", InventoryMarker.EXAMINE_OP, w, target),
			entry("Drop", 7, w, target),
			entry("Use", 8, w, target),
			entry("Wear", 9, w, target)});
		return e;
	}

	private static MenuEntry entry(String option, int identifier, @Nullable Widget w, String target)
	{
		final MenuEntry m = mock(MenuEntry.class);
		when(m.getOption()).thenReturn(option);
		when(m.getIdentifier()).thenReturn(identifier);
		when(m.getWidget()).thenReturn(w);
		when(m.getTarget()).thenReturn(target);
		return m;
	}
}
