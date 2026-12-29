package com.lootandbeam.ui;

import java.awt.Canvas;
import java.awt.Component;
import java.awt.Dimension;
import java.util.function.BooleanSupplier;
import java.util.function.IntPredicate;
import javax.annotation.Nullable;
import javax.swing.SwingUtilities;
import net.runelite.api.Client;
import net.runelite.api.ItemComposition;
import net.runelite.api.KeyCode;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.events.MenuOpened;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.game.ItemManager;

/**
 * "Mark items from inventory": SHIFT + right-click an item you are carrying and give it a beam, without hunting
 * the item down in a wiki drop table first. The whole point is the loop the Drops tab cannot give you - assign,
 * drop the item, watch the real drop path - so the entry goes on the INVENTORY and nowhere else.
 *
 * <p><b>One door (proposal addendum M1, 2026-09-09).</b> The entry reads {@value #OPTION} and opens the BUILD
 * TAB BOUND TO THAT ITEM - the same place a drop row's click and the Items tab's Change go. There is no menu of
 * beams any more: the bench holds the item's beam and orbit when it has them, a fresh empty bench when it does
 * not, and its Save reads "Save for &lt;item&gt;".
 *
 * <p><b>And a second entry when the item already has one</b> (contract N2, 2026-09-11): {@value #REMOVE_OPTION},
 * directly UNDER {@value #OPTION} and carrying the same item name. One click takes the beam, the orbit and the
 * library halves only that item wears off it, and opens the sidebar on the Items tab where the ten-second Undo
 * stands ({@code LootAndBeamPanel.removeBeamFor}). It is gated by a predicate the plugin passes - a client-thread
 * {@code store.hasAssignment(itemManager.canonicalize(id))} - so an item with nothing on it never sees an entry
 * that would do nothing, and an off switch still costs one boolean and no lookup.
 *
 * <p><b>Priority.</b> The same item also gets {@value #PRIORITY_OPTION} (or {@value #UNPRIORITY_OPTION} while it
 * is marked), between {@value #OPTION} and {@value #REMOVE_OPTION}, under the same gates.
 *
 * <p><b>Alert.</b> Every item that gets {@value #OPTION} also gets {@value #ALERT_OPTION} (or
 * {@value #UNALERT_OPTION} while its bell is on), under the priority entry and above the remove one.
 *
 * <p><b>Why shift.</b> An inventory right-click is a menu the player uses constantly, and a permanent extra
 * entry on every item is in the way of the ones the game put there. Shift is the client's own convention for
 * "the extra options": the bundled Inventory Tags plugin gates its whole inventory entry on
 * {@code client.isKeyPressed(KeyCode.KC_SHIFT)} as the first line of its {@code onMenuOpened}
 * (1.12.37, InventoryTagsPlugin:166), and this does the same - after the setting, so an off switch still costs
 * one boolean and no key read.
 *
 * <p><b>Which menu, and why {@code MenuOpened}.</b> {@code MenuEntryAdded} fires once for every entry of every
 * menu the client builds, whether or not anyone right-clicks; {@code MenuOpened} fires once, when the player
 * actually opens a menu, and its entries can still be added to and can carry an {@code onClick} callback
 * (1.12.37: {@code Menu.createMenuEntry(int)} and {@code MenuEntry.onClick(Consumer)}). The plugin is already
 * subscribed to it for the "Lookup Drops" entry, so this costs no second subscription, and with the setting off
 * the first line here is a boolean read and nothing else.
 *
 * <p><b>Which widget.</b> Only {@code InterfaceID.Inventory.ITEMS} - the real backpack. The bank's copy of your
 * inventory ({@code Bankside.ITEMS}), the deposit box, shops and trade screens are all different components and
 * are left alone, so the entry never appears in a window where dropping is not the next thing you would do. The
 * entry is filed under the item's own Examine, exactly as the bundled Inventory Tags plugin files its "Inventory
 * tag" ({@code InventoryTagsPlugin.onMenuOpened}, 1.12.37), which puts it at the bottom of the menu just above
 * Cancel rather than over the item's real options.
 *
 * <p><b>Plugin Hub rule.</b> Nothing here takes an id from the user: the click opens the Build tab, whose cells
 * are the player's saved halves and the catalogue's verified constants. The item's NAME is read from the game's
 * own item list (canonicalised first, so a noted stack marks the item itself), and an id with no name gets no
 * entry at all.
 *
 * <p><b>Threading.</b> {@link #onMenuOpened} is a client-thread event handler and reads game state there;
 * {@link Opener#open} is handed to Swing with {@code invokeLater} and runs on the EDT.
 */
public final class InventoryMarker {
	/**
	 * The option text of the entry this adds - what the player right-clicks, and what the tests assert. Short
	 * on purpose (user, 2026-09-09: "i like set beam better since its short"), and the same three words the
	 * button at the end of every drop row carries, so the two doors read as one thing.
	 */
	public static final String OPTION = "Set beam";
	/**
	 * The option text of the second entry (N2), which appears only on an item that HAS a beam and stands
	 * directly under {@value #OPTION}. Three words again, and the same three the Items tab's button and the For
	 * line's button use, so the one gesture reads as one thing wherever it is met.
	 */
	public static final String REMOVE_OPTION = "Remove beam";
	/** The priority entry's text on an item that is not marked, and on one that is. */
	public static final String PRIORITY_OPTION = "Mark priority";
	public static final String UNPRIORITY_OPTION = "Unmark priority";
	/** The alert entry's text on an item whose bell is off, and on one whose bell is on. */
	public static final String ALERT_OPTION = "Alert when it drops";
	public static final String UNALERT_OPTION = "Stop alerting";
	/** The option text of the entry the new one is filed under, and its op id on an inventory item. */
	static final String EXAMINE = "Examine";
	static final int EXAMINE_OP = 10;
	/** The colour the game paints an item name in a menu; only used when the Examine entry carries no target. */
	private static final String ITEM_COLOUR = "ff9040";

	/**
	 * What the click does. {@code LootAndBeamPanel.openBuilderFor}, in practice; a seam so this class can be
	 * driven without a sidebar (or a screen).
	 */
	public interface Opener {
		/**
		 * EDT. Open the Build tab bound to {@code itemName}.
		 *
		 * <p>{@code anchor} and {@code (x, y)} are where the pointer was when the entry was clicked, in the
		 * client canvas's own space. The Build tab is in the sidebar and needs neither, so the panel ignores
		 * them; they are still worked out and passed because they are the only chance the client thread has to
		 * say where the click landed, and a door that wants to put something over the game (a future one-shot
		 * preview, say) cannot get them back afterwards.
		 *
		 * @param anchor the client canvas
		 */
		void open(String itemName, Component anchor, int x, int y);
	}

	/**
	 * What the {@value #REMOVE_OPTION} click does (N2): {@code LootAndBeamPanel.removeBeamFor} with the sidebar
	 * opened on the Items tab, exactly as the {@value #OPTION} door opens it. No anchor and no point - the whole
	 * answer to this click is in the sidebar, and there is nothing to place over the game.
	 */
	public interface Remover {
		/** EDT. Take the beam, the orbit and this item's own library halves off it. */
		void remove(String itemName);
	}

	/** What the priority click does: {@code LootAndBeamPanel.setPriorityFor}. */
	public interface Prioritiser {
		/** EDT. Mark every assigned item of that name priority, or take the mark away. */
		void setPriority(String itemName, boolean on);
	}

	/** What the alert click does: {@code LootAndBeamPanel.setAlertFor}. */
	public interface Alerter {
		/** EDT. Turn the drop alert of every item of that name on or off. */
		void setAlert(String itemName, boolean on);
	}

	private final Client client;
	private final ItemManager itemManager;
	private final BooleanSupplier enabled;
	private final Opener opener;
	/**
	 * Whether the item under the pointer already has a beam, by its RAW widget item id (N2). The plugin
	 * canonicalises and asks the store; this class only decides whether to draw the second entry, and asks
	 * nothing at all while the setting is off or shift is not held.
	 */
	@Nullable private final IntPredicate assigned;
	@Nullable private final Remover remover;
	/** Whether that raw item id is marked priority; asked only about an item that has a beam. */
	@Nullable private final IntPredicate priority;
	@Nullable private final Prioritiser prioritiser;
	@Nullable private IntPredicate alerting;
	@Nullable private Alerter alerter;

	/**
	 * @param enabled the "Mark items from inventory" setting; read on every menu, so keep it a plain config read
	 * @param opener  where a click goes (EDT)
	 */
	public InventoryMarker(Client client, ItemManager itemManager, BooleanSupplier enabled, Opener opener) {
		this(client, itemManager, enabled, opener, null, null);
	}

	/**
	 * The whole of it (N2).
	 *
	 * @param assigned whether that raw item id already has a beam - a client-thread store read the plugin owns;
	 *                 null leaves the {@value #REMOVE_OPTION} entry out altogether
	 * @param remover  where its click goes (EDT)
	 */
	public InventoryMarker(Client client, ItemManager itemManager, BooleanSupplier enabled, Opener opener,
		@Nullable IntPredicate assigned, @Nullable Remover remover) {
		this(client, itemManager, enabled, opener, assigned, remover, null, null);
	}

	/**
	 * With the priority entry as well.
	 *
	 * @param priority    whether that raw item id is marked priority (client thread)
	 * @param prioritiser where its click goes (EDT)
	 */
	public InventoryMarker(Client client, ItemManager itemManager, BooleanSupplier enabled, Opener opener,
		@Nullable IntPredicate assigned, @Nullable Remover remover, @Nullable IntPredicate priority,
		@Nullable Prioritiser prioritiser) {
		this.priority = priority;
		this.prioritiser = prioritiser;
		this.client = client;
		this.itemManager = itemManager;
		this.enabled = enabled;
		this.opener = opener;
		this.assigned = assigned;
		this.remover = remover;
	}

	/**
	 * Adds the alert entry.
	 *
	 * @param alerting whether that raw item id has its bell on (client thread)
	 * @param alerter  where the click goes (EDT)
	 */
	public void alerts(IntPredicate alerting, Alerter alerter) {
		this.alerting = alerting;
		this.alerter = alerter;
	}

	/**
	 * Client thread, from the plugin's {@code @Subscribe onMenuOpened}. Adds ONE {@value #OPTION} entry when the
	 * setting is on, shift is held and the menu belongs to an item in the inventory - and, for an item that
	 * already has a beam, a {@value #REMOVE_OPTION} entry directly under it (N2); does nothing at all otherwise.
	 * The order of the three gates is deliberate: the setting first (a boolean, so an off switch reads nothing
	 * else), then the key, then the walk over the menu.
	 */
	public void onMenuOpened(@Nullable MenuOpened event) {
		if (event == null || !enabled.getAsBoolean()) {
			return;
		}
		// Shift + right-click only, the way the bundled Inventory Tags plugin gates its own inventory entry
		// (InventoryTagsPlugin.onMenuOpened, 1.12.37). A plain right-click on an item is left exactly as the
		// game built it.
		if (!client.isKeyPressed(KeyCode.KC_SHIFT)) {
			return;
		}
		MenuEntry[] entries = event.getMenuEntries();
		if (entries == null) {
			return;
		}
		for (int i = 0; i < entries.length; i++) {
			MenuEntry entry = entries[i];
			if (!isInventoryExamine(entry)) {
				continue;
			}
			// An item the game's own list cannot name could never be assigned to, so it gets no entry rather
			// than an entry that opens onto a refusal.
			String name = itemName(entry.getWidget().getItemId());
			if (name == null) {
				return;
			}
			// The Examine entry's own index: the menu array is reversed (last = top), so taking Examine's slot
			// pushes Examine up one and leaves this at the bottom, immediately above Cancel.
			String target = target(entry, name);
			client.getMenu()
				.createMenuEntry(i)
				.setOption(OPTION)
				.setTarget(target)
				.setType(MenuAction.RUNELITE)
				.onClick(e -> openBuilder(name));
			// The same slot again pushes "Set beam" up one, so each later entry lands directly UNDER the ones before:
			// priority, alert, then remove. Priority and remove only for an item with a beam or orbit.
			boolean has = assigned != null && assigned.test(entry.getWidget().getItemId());
			if (has && priority != null && prioritiser != null) {
				boolean on = !priority.test(entry.getWidget().getItemId());
				client.getMenu()
					.createMenuEntry(i)
					.setOption(on ? PRIORITY_OPTION : UNPRIORITY_OPTION)
					.setTarget(target)
					.setType(MenuAction.RUNELITE)
					.onClick(e -> SwingUtilities.invokeLater(() -> prioritiser.setPriority(name, on)));
			}
			if (alerting != null && alerter != null) {
				boolean on = !alerting.test(entry.getWidget().getItemId());
				Alerter door = alerter;
				client.getMenu()
					.createMenuEntry(i)
					.setOption(on ? ALERT_OPTION : UNALERT_OPTION)
					.setTarget(target)
					.setType(MenuAction.RUNELITE)
					.onClick(e -> SwingUtilities.invokeLater(() -> door.setAlert(name, on)));
			}
			if (has && remover != null) {
				client.getMenu()
					.createMenuEntry(i)
					.setOption(REMOVE_OPTION)
					.setTarget(target)
					.setType(MenuAction.RUNELITE)
					.onClick(e -> removeBeam(name));
			}
			return;
		}
	}

	// ---------------------------------------------------------------- the menu entry

	/** True for the Examine of an item in the real inventory - not the bank's copy, a shop or a trade window. */
	private static boolean isInventoryExamine(@Nullable MenuEntry entry) {
		if (entry == null || !EXAMINE.equals(entry.getOption()) || entry.getIdentifier() != EXAMINE_OP) {
			return false;
		}
		Widget w = entry.getWidget();
		return w != null && w.getId() == InterfaceID.Inventory.ITEMS && w.getItemId() > 0;
	}

	/** The item's name in the usual menu colour: the Examine entry's own target, or one built from the name. */
	private static String target(MenuEntry entry, String name) {
		String t = entry.getTarget();
		return t == null || t.trim().isEmpty() ? "<col=" + ITEM_COLOUR + ">" + name + "</col>" : t;
	}

	/**
	 * Client thread. The item's name as the game's item list spells it, canonicalised first so a noted stack
	 * and a placeholder mark the item itself - which is also the only form {@code ItemNameIndex} holds, and
	 * therefore the only form an assignment can be written by. Null when there is no usable name.
	 */
	@Nullable private String itemName(int itemId) {
		if (itemId <= 0) {
			return null;
		}
		ItemComposition c;
		try {
			c = itemManager.getItemComposition(itemManager.canonicalize(itemId));
		} catch (RuntimeException e) {
			return null;
		}
		String name = c == null || c.getName() == null ? "" : c.getName().trim();
		// "null" is what the client calls an id with no definition; the index skips those too.
		return name.isEmpty() || "null".equals(name) ? null : name;
	}

	// ---------------------------------------------------------------- the click

	/**
	 * Client thread, from the entry's {@code onClick}. Reads where the pointer is while the client can still
	 * say, then hands the door to Swing. The anchor is the client CANVAS, not the sidebar - the click happened
	 * over the game - and the point is scaled and clamped onto it; what the door does with either is
	 * {@link Opener}'s business.
	 */
	private void openBuilder(String itemName) {
		Canvas canvas = client.getCanvas();
		if (canvas == null) {
			return;
		}
		int x = 0;
		int y = 0;
		net.runelite.api.Point p = client.getMouseCanvasPosition();
		if (p != null) {
			x = p.getX();
			y = p.getY();
			// Stretched mode: the client reports the mouse in the game's own (unstretched) space, while the
			// canvas a popup is placed against is the stretched one.
			if (client.isStretchedEnabled()) {
				Dimension real = client.getRealDimensions();
				Dimension stretched = client.getStretchedDimensions();
				if (real != null && stretched != null && real.width > 0 && real.height > 0) {
					x = x * stretched.width / real.width;
					y = y * stretched.height / real.height;
				}
			}
		}
		int px = clamp(x, canvas.getWidth());
		int py = clamp(y, canvas.getHeight());
		SwingUtilities.invokeLater(() -> opener.open(itemName, canvas, px, py));
	}

	/**
	 * Client thread, from the {@value #REMOVE_OPTION} entry's {@code onClick} (N2). Nothing of the game is read:
	 * the whole answer is in the sidebar, so the name goes straight to Swing.
	 */
	private void removeBeam(String itemName) {
		Remover door = remover;
		if (door != null) {
			SwingUtilities.invokeLater(() -> door.remove(itemName));
		}
	}

	/** Keeps the menu's corner inside the canvas, whatever the client reported. */
	private static int clamp(int v, int size) {
		return Math.max(0, Math.min(v, Math.max(0, size - 1)));
	}
}
