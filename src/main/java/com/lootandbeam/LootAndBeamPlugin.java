package com.lootandbeam;

import com.google.gson.Gson;
import com.google.inject.Binder;
import com.google.inject.Provides;
import com.lootandbeam.lookup.osrswiki.WikiTables;
import com.lootandbeam.catalog.CatalogResolver;
import com.lootandbeam.effects.BeamManager;
import com.lootandbeam.effects.DropLayout;
import com.lootandbeam.effects.EffectResolver;
import com.lootandbeam.identity.ItemNameIndex;
import com.lootandbeam.identity.NpcNameIndex;
import com.lootandbeam.identity.SearchIndex;
import com.lootandbeam.lookup.utils.Constants;
import com.lootandbeam.lookup.views.DropValues;
import com.lootandbeam.lookup.views.LookupPanel;
import com.lootandbeam.lookup.views.SearchSuggestions;
import com.lootandbeam.model.Assignment;
import com.lootandbeam.model.BeamDefinition;
import com.lootandbeam.store.BeamStore;
import com.lootandbeam.ui.InventoryMarker;
import com.lootandbeam.ui.LootAndBeamPanel;
import java.awt.Color;
import java.awt.Component;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.annotation.Nullable;
import javax.inject.Inject;
import javax.swing.SwingUtilities;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.KeyCode;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.NPC;
import net.runelite.api.Scene;
import net.runelite.api.Tile;
import net.runelite.api.TileItem;
import net.runelite.api.WorldView;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.ItemDespawned;
import net.runelite.api.events.ItemQuantityChanged;
import net.runelite.api.events.ItemSpawned;
import net.runelite.api.events.MenuEntryAdded;
import net.runelite.api.events.MenuOpened;
import net.runelite.api.events.WorldViewUnloaded;
import net.runelite.client.Notifier;
import net.runelite.client.RuneLiteProperties;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.config.Notification;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.ProfileChanged;
import net.runelite.client.game.ItemManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.DrawManager;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.ui.components.colorpicker.ColorPickerManager;
import net.runelite.client.util.LinkBrowser;
import okhttp3.OkHttpClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Loot and Beam: the Loot Lookup drop-table panel (forked, BSD-2, Tom Donohue) plus per-item drop effects.
 *
 * Wiring (see docs/loot-and-beam-design.md): the store loads on its IO thread; the item-name index builds
 * on the client thread after login; every change to what is on the ground, to the store or to the two layout
 * settings queues one {@link #layout()} pass, which builds the list of beamed drops, asks {@link DropLayout}
 * who gets how many objects and hands that to BeamManager, composing each item's beam and orbit halves through
 * the registry; ItemDespawned plays that item's exit at once; the two beam config switches sweep the drops they
 * forbid and rescan for the ones they allow; scene changes and world-view unloads sweep. Everything that
 * touches the game runs on the client thread (event handlers do; shutDown, the rescan, the layout pass and the
 * config sweep hop).
 *
 * <p>An item with a beam beams WHENEVER it is on the ground (user decision D1, F3), not only when it lands.
 * Two mechanisms cover that: the client's own replay - it posts GameStateChanged(LOGGED_IN) and then one
 * ItemSpawned per pile in the same call - puts the beams back after every teleport, region line, world hop and
 * relog, so nothing is suppressed there; and {@link #rescan()} walks the tiles already loaded whenever the
 * store says something changed (an assignment written, a preset edited) or a config switch widens what may
 * beam. Only the plugin's own start still suppresses the replay, because the store may not have loaded yet -
 * its load fires the same rescan a moment later.
 *
 * <p>The beam is not the only mark an assigned item carries: {@link #onMenuEntryAdded} paints its NAME in the
 * player's colour wherever the client writes it - every line of the ground right-click menu and the hover text
 * at the top left (contract N3, switch {@code menuHighlight}).
 *
 * Plugin Hub rule: every effect the user can pick is a catalogue constant; there is no id input anywhere.
 */
@PluginDescriptor(
	name = Constants.PLUGIN_NAME,
	description = "Wiki drop tables in the sidebar, and loot beams with orbiting pets for the items you choose (v"
		+ Version.CURRENT + ")",
	tags = {"loot", "drops", "beam", "pets", "wiki"},
	// What getPluginDirectory() names the data directory after, and the old ~/.runelite folder it moves there.
	internalName = BeamStore.DIR_NAME,
	legacyDataDirectory = BeamStore.DIR_NAME
)
public class LootAndBeamPlugin extends Plugin {
	private static final Logger log = LoggerFactory.getLogger(LootAndBeamPlugin.class);

	/**
	 * The value colour that was stored in every profile before N7b: {@code ColorScheme.GRAND_EXCHANGE_ALCH},
	 * {@code new Color(240, 207, 123)}, which RuneLite writes into the profile as the string {@code "-995461"}
	 * ({@code ConfigManager.objectToString}, 1.12.37:1275, stringifies a Color as its {@code getRGB()}).
	 *
	 * <p><b>Written out by hand, not read from {@code ColorScheme}.</b> {@link #applyValueColourDefaultOnce} is
	 * a migration: it has to go on meaning the one exact colour that used to be shipped, whatever RuneLite may
	 * later do with a constant of its own. A literal cannot drift; a reference can.
	 */
	private static final Color LEGACY_PRICE_COLOUR = new Color(240, 207, 123);

	/** The key of every {@code @ConfigItem} of {@link LootAndBeamConfig}; {@code ResetToDefaultTest} holds it to that. */
	private static final String[] RESET_KEYS = {
		"defaultViewOption", "showRarity", "showQuantity", "showPrice", "priceType", "rightClickMenuOption",
		"excludedMonsters", "pinnedSubTables", "disableItemLinks", "gridRowOption", "commonColor", "rareColor",
		"superRareColor", "priceColor", "valueColourMid", "valueColourHigh", "dropSort", "enableBeams",
		"ownDropsOnly", "screenBudget", "bigDropValue", "alertSound", "alertVolume", "alertNotification", "alertBell",
		"animateGrid", "markFromInventory", "menuHighlight", "menuColour", LootAndBeamConfig.SIDEBAR_ICON
	};

	@Inject private Client client;

	@Inject private ClientThread clientThread;

	@Inject private ClientToolbar clientToolbar;

	@Inject private ConfigManager configManager;

	@Inject private LootAndBeamConfig config;

	@Inject private OkHttpClient okHttpClient;
	@Inject private Gson gson;

	@Inject private ItemManager itemManager;

	@Inject private DrawManager drawManager;

	@Inject private ColorPickerManager colorPickerManager;

	@Inject private BeamManager beamManager;

	@Inject private BeamStore store;

	@Inject private ItemNameIndex itemNameIndex;

	/**
	 * N5: every monster name the game itself knows, for the Drops search box's autofill. Built beside
	 * {@link #itemNameIndex} and on the same two occasions - it walks the client's own NPC definitions on the
	 * client thread, so there is nothing to build before login and nothing to fetch ever.
	 */
	@Inject private NpcNameIndex npcNameIndex;

	/**
	 * N6: the two indexes above read as ONE catalogue - every monster name and every item name, ranked
	 * together with the monsters first and near misses after the exact matches. It holds no names of its own
	 * and builds nothing: it re-reads whichever of the two has published a list, so the search box starts
	 * helping the moment either walk finishes and nothing has to be rebuilt when the other one does.
	 */
	@Inject private SearchIndex searchIndex;

	private LookupPanel lookupPanel;
	private LootAndBeamPanel panel;
	private NavigationButton navButton;
	/** The settings menu and the support pair that opens it; on the EDT only. */
	private SettingsMenu settingsMenu;
	/** The picture the sidebar button shows now. */
	private LootAndBeamConfig.SidebarIcon shownIcon;
	/**
	 * "Mark items from inventory": the shift + right-click "Set beam" entry on an item you are carrying. Built
	 * in {@link #startUp} and dropped in {@link #shutDown}; it answers {@code onMenuOpened} and does nothing at
	 * all while {@link LootAndBeamConfig#markFromInventory()} is off.
	 */
	private InventoryMarker inventoryMarker;

	/** Which ground-item spawns and despawns matter, and what lies where. */
	private final DropGate gate = new DropGate();

	/** Which drops of an item with its bell on are new, and what this tick's notification says. */
	private final DropAlerts dropAlerts = new DropAlerts();

	@Inject private Notifier notifier;

	@Inject private AlertPlayer alertPlayer;

	@Inject private OverlayManager overlayManager;

	@Inject private LootBellOverlay bell;

	/**
	 * Set while a {@link #rescan} is queued on the client thread, so a burst of store changes costs ONE walk of
	 * the scene. The flag is cleared before that walk runs, so a change landing during it queues a fresh pass
	 * instead of being swallowed - the panel's own store listener is coalesced the same way and for the same
	 * reason: one user action mutates the store once per item id (AssignFlow writes every id of an item name,
	 * and a clue scroll has dozens).
	 */
	private final AtomicBoolean rescanQueued = new AtomicBoolean();

	/** Set while a {@link #layout()} is queued, so a burst of events costs one pass. */
	private final AtomicBoolean layoutQueued = new AtomicBoolean();

	/**
	 * F3: the store's own news is what tells the plugin that an item's beam has changed. Registered in
	 * {@link #startUp} (before {@code store.open()}, whose load fires the listeners from the store's IO thread)
	 * and removed in {@link #shutDown}; every fire queues one rescan of the tiles already loaded, so a beam
	 * assigned to something lying at the player's feet shows up without a re-drop.
	 */
	private final Runnable storeListener = this::queueRescan;

	@Override public void configure(Binder binder) {
		binder.bind(EffectResolver.class).to(CatalogResolver.class);
	}

	@Provides LootAndBeamConfig provideConfig(ConfigManager configManager) {
		return configManager.getConfig(LootAndBeamConfig.class);
	}

	// ---------------------------------------------------------------- lifecycle

	@Override protected void startUp() {
		// Before open(): the load runs on the store's IO thread and fires the listeners once when it publishes,
		// so a listener added after this line can lose that fire - and with it the one rescan that beams the
		// piles already lying around the player when the plugin is switched on (F3). Nothing else in startUp is
		// allowed to keep it: if a later step throws, the plugin is never started and this client-lifetime store
		// would go on calling a listener of a plugin that is not running.
		store.addListener(storeListener);
		try {
			startPlugin();
		} catch (RuntimeException | Error e) {
			store.removeListener(storeListener);
			throw e;
		}
	}

	private void startPlugin() {
		alertPlayer.start();
		// N7a, and BEFORE the panel below is built: the panel reads showPrice while it lays out its first
		// table, so the key has to have been put back to its default by then or the first lookup of the run
		// still comes up without values.
		applyGpValueDefaultOnce();
		// N8b, and before the panel for the same reason: every row reads priceColor as it is laid out, so a
		// profile still carrying the pre-N7b alch gold has to have been freed of it by now or the first lookup
		// of the run comes up in a colour its owner never chose.
		applyValueColourDefaultOnce();

		// The directory is RuneLite's to name, and only the plugin can ask for it; the first ask also moves the
		// old ~/.runelite/loot-and-beam folder there.
		store.useDirectory(this::getPluginDirectory);
		store.open();

		// N4: the third argument is the value seam - the item name index the plugin already builds for
		// assignments, RuneLite's guide-price table, and the one client-thread hop a lookup makes to read it.
		// Its answers land back on the EDT through SwingUtilities::invokeLater, which is the only thread the
		// forked panel may be touched from.
		// N5: the fourth is the name seam - what the search box offers while a monster name is being typed. It
		// is asked on the EDT for every keystroke, so it reads the index's own published snapshot and touches
		// nothing of the game; the index itself is walked on the client thread by buildAsync below.
		lookupPanel = new LookupPanel(config, okHttpClient,
			new DropValues(itemNameIndex, itemManager, clientThread, SwingUtilities::invokeLater),
			typed -> npcNameIndex.suggest(typed, SearchSuggestions.MAX_ROWS));
		// N6: and then the whole catalogue, monsters AND items, over the top of that seam - the box offers
		// item names too, an exact item opens its wiki sources instead of a monster page, and a near miss is
		// offered rather than guessed at. It is installed rather than passed in because it is asked for names
		// on every keystroke and there are none to give until the client has been logged in for a moment.
		lookupPanel.setSearchIndex(searchIndex);
		// Saved copies of every look-up go in the plugin's own folder.
		lookupPanel.setWikiTables(new WikiTables(okHttpClient, gson, this::getPluginDirectory));
		panel = new LootAndBeamPanel(lookupPanel, client, clientThread, beamManager, store, itemNameIndex,
			drawManager, colorPickerManager);
		// The builder's "Animate effect pictures" tick box is stored in the profile through this; without it the
		// box holds for the client run only and the config panel's own item never reaches the builder.
		panel.setConfigManager(configManager);
		// Shift + right-click an inventory item -> "Set beam", which opens the sidebar on the Build tab bound to
		// that item (M1). The supplier is the config item the tick box on the Items tab writes, so both switches
		// are the same switch. The second entry (N2), "Remove beam", is gated on a client-thread store read -
		// against the item's CANONICAL id, the only form an assignment is ever written by - so an item with
		// nothing on it never gets an entry that would do nothing.
		inventoryMarker = new InventoryMarker(client, itemManager, config::markFromInventory, this::pickBeamForItem,
			id -> store.hasAssignment(itemManager.canonicalize(id)), this::removeBeamForItem,
			id -> store.isPriority(itemManager.canonicalize(id)), (name, on) -> {
				if (panel != null) {
					panel.setPriorityFor(name, on);
				}
			});
		inventoryMarker.alerts(id -> store.isAlert(itemManager.canonicalize(id)), (name, on) -> {
			if (panel != null) {
				panel.setAlertFor(name, on);
			}
		});
		settingsMenu = new SettingsMenu(config,
			(key, value) -> configManager.setConfiguration(Constants.CONFIG_GROUP, key, value),
			this::resetSettings, () -> alertPlayer.preview(config.alertSound(), config.alertVolume()),
			LinkBrowser::browse);
		panel.setSupportPair(settingsMenu.supportPair());
		shownIcon = config.sidebarIcon();
		navButton = navigationButton(shownIcon);
		clientToolbar.addNavigation(navButton);
		overlayManager.add(bell);
		log.info("{} {} started on RuneLite {}", Constants.PLUGIN_NAME, Version.CURRENT,
			RuneLiteProperties.getVersion());

		clientThread.invoke(() -> {
			dropAlerts.start(client.getTickCount(), client.getGameState() == GameState.LOGGED_IN);
			if (client.getGameState() == GameState.LOGGED_IN) {
				// The client replays ItemSpawned for everything already on the ground the moment a plugin
				// starts, and the store may still be loading: those replays are ignored, and the rescan the
				// store's load fires is what beams those piles (DropGate.START_SUPPRESS_TICKS).
				gate.suppressFrom(client.getTickCount());
				itemNameIndex.buildAsync();
				// N5: the search box's names, walked the same way and on the same occasions - the plugin can be
				// switched on with the player already in the world, and then no LOGGED_IN is coming.
				npcNameIndex.buildAsync();
			}
		});
	}

	/**
	 * Contract N7a (2026-09-13, the user in the live session: "have this on as default"): puts
	 * {@code showPrice} back to its interface default ONCE per profile, so the gp value on every drop row is
	 * on for everyone and not only for accounts that had never run the plugin before.
	 *
	 * <p><b>Why a default alone was not enough.</b> {@code ConfigManager.setDefaultConfiguration} writes a
	 * default only where the profile has nothing stored (1.12.37, ConfigManager.java:1081-1156: it reads the
	 * current value first and {@code continue}s when one is there). Every profile that has ever run this
	 * plugin has {@code lootandbeam.showPrice} written into it - RuneLite stored the old default there the
	 * first time - so flipping the default in {@link LootAndBeamConfig#showPrice()} changed nothing for any of
	 * them. Unsetting the key is what lets the new default through: the config proxy reads the interface
	 * default whenever the profile has no value.
	 *
	 * <p><b>Exactly once.</b> The marker {@link LootAndBeamConfig#GP_VALUE_DEFAULT_APPLIED} is written in the
	 * same breath, and its presence - not its value - is the whole test. A user who turns the value off after
	 * this has run keeps it off through every later start, which is the difference between applying a default
	 * and overriding a choice. The marker is a raw key in the frozen group and never appears in the config
	 * panel (see its javadoc).
	 *
	 * <p>Package-private for {@code LootAndBeamWiringTest}: {@code startUp} builds the whole Swing sidebar and
	 * needs a client toolbar, so the one call the test can make is this one.
	 */
	void applyGpValueDefaultOnce() {
		if (configManager == null) {
			// Nothing to read and nothing to write: a test that never injected one, never a running client.
			return;
		}
		if (configManager.getConfiguration(Constants.CONFIG_GROUP, LootAndBeamConfig.GP_VALUE_DEFAULT_APPLIED)
			!= null) {
			// Already done for this profile. Whatever showPrice says now is the user's own answer.
			return;
		}
		// Unset, not "set true": the default lives on the interface, and this way a later change of that
		// default is what a profile picks up rather than a value frozen into it on one particular launch.
		configManager.unsetConfiguration(Constants.CONFIG_GROUP, LootAndBeamConfig.SHOW_PRICE_KEY);
		configManager.setConfiguration(Constants.CONFIG_GROUP, LootAndBeamConfig.GP_VALUE_DEFAULT_APPLIED, "1");
		log.debug("loot-and-beam: applied the Show gp value default to this profile (once)");
	}

	/**
	 * Contract N8b (2026-09-14): lets the NEW value colour ({@link Constants#DEFAULT_PRICE_COLOR}, the game's
	 * own yellow) reach a profile that is still carrying the pre-N7b default it never chose - and only such a
	 * profile.
	 *
	 * <p><b>Why it is needed at all</b> is {@link #applyGpValueDefaultOnce}'s story exactly: RuneLite stores a
	 * plugin's defaults into the profile the first time it starts, so this user's profile holds
	 * {@code lootandbeam.priceColor=-995461} - the old {@link #LEGACY_PRICE_COLOUR} gold - and a changed default
	 * on the interface can never be seen through it.
	 *
	 * <p><b>Why it is safe.</b> It unsets the key ONLY when what is stored is that old default to the digit. Any
	 * other colour is somebody who opened the picker and chose, and a migration that overwrote that would be a
	 * bug, not a default. The marker {@link LootAndBeamConfig#VALUE_COLOUR_DEFAULT_APPLIED} is written either
	 * way, so this runs once per profile whatever it decided, and a user who later picks the old gold back keeps
	 * it forever.
	 *
	 * <p>A SECOND marker rather than N7a's: every profile that ran N7 already carries that one, so reusing it
	 * would skip exactly the profiles this exists for.
	 *
	 * <p>Package-private for {@code LootAndBeamWiringTest}, like its sibling.
	 */
	void applyValueColourDefaultOnce() {
		if (configManager == null) {
			// Nothing to read and nothing to write: a test that never injected one, never a running client.
			return;
		}
		if (configManager.getConfiguration(Constants.CONFIG_GROUP,
			LootAndBeamConfig.VALUE_COLOUR_DEFAULT_APPLIED) != null) {
			// Already done for this profile. Whatever colour is stored now is the user's own answer.
			return;
		}
		// Read as a Color rather than as its raw string: ConfigManager parses the stored value through
		// ColorUtil.fromString (1.12.37:1180), which is the only thing that knows every shape it could be in,
		// and null comes back both for "nothing stored" and for a value it cannot parse - in either case there
		// is no old default here to replace. getRGB() is the comparison because that is what was written.
		Color stored = configManager.getConfiguration(Constants.CONFIG_GROUP,
			LootAndBeamConfig.PRICE_COLOR_KEY, Color.class);
		if (stored != null && stored.getRGB() == LEGACY_PRICE_COLOUR.getRGB()) {
			configManager.unsetConfiguration(Constants.CONFIG_GROUP, LootAndBeamConfig.PRICE_COLOR_KEY);
			log.debug("loot-and-beam: cleared the pre-N7b value colour so the new default applies (once)");
		}
		configManager.setConfiguration(Constants.CONFIG_GROUP,
			LootAndBeamConfig.VALUE_COLOUR_DEFAULT_APPLIED, "1");
	}

	@Override protected void shutDown() {
		// The store outlives the plugin (it is a client-lifetime singleton), so its news must stop reaching a
		// plugin that is no longer running; a rescan already queued finds no panel and shows nothing.
		store.removeListener(storeListener);
		alertPlayer.stop();
		// The menu hook points at the panel below; nothing may add an entry once that panel is gone.
		inventoryMarker = null;
		if (navButton != null) {
			clientToolbar.removeNavigation(navButton);
			navButton = null;
		}
		shownIcon = null;
		if (settingsMenu != null) {
			settingsMenu.close();
			settingsMenu = null;
		}
		if (panel != null) {
			panel.stop();
			panel = null;
		}
		lookupPanel = null;
		overlayManager.remove(bell);
		// shutDown runs on the EDT; the gate is only ever touched on the client thread, so it is cleared there.
		// ClientThread's queue is FIFO: a restart's own clientThread.invoke (suppressFrom) queues behind this.
		clientThread.invokeLater(() -> {
			beamManager.clearPreview();
			beamManager.removeAll();
			gate.clear();
			dropAlerts.stop();
			bell.clear();
		});
		// The store answers ClientShutdown itself (the client never calls shutDown on exit, and it
		// unregisters this plugin from the event bus before shutDown, so a subscriber here would miss an exit
		// that follows a disable); close() queues the final write and the store's flush() hands it to the exit.
		store.close();
	}

	/** The sidebar button with the picture {@code icon} asks for; its tooltip, place and panel never change. */
	private NavigationButton navigationButton(LootAndBeamConfig.SidebarIcon icon) {
		return NavigationButton.builder()
			.tooltip(Constants.PLUGIN_NAME)
			.icon(NavIcon.create(icon))
			.priority(Constants.DEFAULT_PRIORITY)
			.panel(panel)
			.build();
	}

	/**
	 * Shows the picture the "Sidebar icon" setting asks for (Swing thread). A button's icon cannot change, so a
	 * different picture swaps the button, with the settings menu closed first; {@link IconSwap} opens our panel
	 * again when it was showing. Nothing happens after shutDown, which has dropped the button.
	 */
	private void applyIcon() {
		if (navButton == null || panel == null) {
			return;
		}
		LootAndBeamConfig.SidebarIcon wanted = config.sidebarIcon();
		if (wanted == shownIcon) {
			return;
		}
		boolean wasShowing = panel.isShowing();
		if (settingsMenu != null) {
			settingsMenu.close();
		}
		NavigationButton old = navButton;
		navButton = navigationButton(wanted);
		shownIcon = wanted;
		new IconSwap<NavigationButton>(clientToolbar::removeNavigation, clientToolbar::addNavigation,
			clientToolbar::openPanel, () -> navButton, SwingUtilities::invokeLater)
			.swap(old, navButton, wasShowing);
	}

	/**
	 * "Reset to default": every setting a player sees back to its default. Saved beams, orbits, marks, bells and
	 * the one-time migration markers are not settings and are not touched. The defaults are written back at once
	 * because RuneLite's settings page cannot open on a choice with nothing stored.
	 */
	void resetSettings() {
		for (String key : RESET_KEYS) {
			configManager.unsetConfiguration(Constants.CONFIG_GROUP, key);
		}
		configManager.setDefaultConfiguration(config, false);
	}

	/** For test code: the sidebar while the plugin is on, null otherwise. */
	LootAndBeamPanel panel() {
		return panel;
	}

	// ---------------------------------------------------------------- game events (client thread)

	@Subscribe public void onGameStateChanged(GameStateChanged event) {
		switch (event.getGameState()) {
			case LOGGED_IN:
				// The piles replayed in this tick were already there: they must not alert.
				dropAlerts.loggedIn(client.getTickCount());
				// NOTHING is suppressed here (F3, user decision D1). The client posts this event and then
				// replays one ItemSpawned per pile in the SAME call at the same tick, so the window that used
				// to be armed here threw the replay away and every pile already lying there lost its beam on
				// every teleport, region line, hop and relog. The replay is now what puts them back.
				if (!itemNameIndex.isReady()) {
					itemNameIndex.buildAsync();
				}
				// N5: and the NPC names beside them. Both are asked on every login until they are built, because
				// the cache the walk reads is only there once a world has been entered; a built index is left
				// alone (the names do not change inside a client run).
				if (!npcNameIndex.isReady()) {
					npcNameIndex.buildAsync();
				}
				break;
			case LOADING:
			case LOGIN_SCREEN:
			case HOPPING:
				// Seen piles outlive a scene load (the client re-sends them), not a world.
				if (event.getGameState() != GameState.LOADING) {
					dropAlerts.forget();
				}
				// A LocalPoint is only valid for the current scene and the client sends no despawns on a
				// scene load: drop every beam and let fresh ItemSpawned events rebuild what is still there -
				// which they now really do (see LOGGED_IN above). One consequence, and it is wanted: an effect
				// that plays once (an explosion, a puff) plays again on a pile that was already lying there,
				// once per scene load, because that is the only way the pile can be beamed at all.
				beamManager.removeAll();
				gate.clear();
				bell.clear();
				break;
			default:
				break;
		}
		// The workbench preview pins its tile to the scene; the panel drops the pin on the same three states.
		LootAndBeamPanel p = panel;
		if (p != null) {
			p.onGameState(event.getGameState());
		}
	}

	@Subscribe public void onWorldViewUnloaded(WorldViewUnloaded event) {
		beamManager.dropWorldView(event.getWorldView().getId());
		gate.dropWorldView(event.getWorldView().getId());
		bell.dropWorldView(event.getWorldView().getId());
		queueLayout();
	}

	/**
	 * An item with a beam assigned is recorded whenever it lands, your own drops included; the only ownership
	 * rule is ownDropsOnly, which is about other players' loot.
	 */
	@Subscribe public void onItemSpawned(ItemSpawned event) {
		TileItem item = event.getItem();
		// Before the beam gates: an alert does not depend on the beam switches.
		noteForAlert(event.getTile(), item, item.getQuantity(), 0);
		if (!gate.acceptsSpawn(client.getTickCount(), config.enableBeams(), config.ownDropsOnly(),
			item.getOwnership())) {
			return;
		}
		int canonical = itemManager.canonicalize(item.getId());
		Tile tile = event.getTile();
		if (!gate.isShown(tile.getWorldLocation(), canonical) && definitionFor(canonical) == null) {
			return;
		}
		gate.shown(tile, canonical, item.getQuantity());
		queueLayout();
	}

	@Subscribe public void onItemQuantityChanged(ItemQuantityChanged event) {
		TileItem item = event.getItem();
		// A drop that joins your stack is a drop too. It may carry a new despawn time: record that as well, so a
		// re-send of the pile stays quiet.
		noteForAlert(event.getTile(), item, 0, event.getNewQuantity() - event.getOldQuantity());
		if (!gate.acceptsSpawn(DropGate.RESCAN_TICK, config.enableBeams(), config.ownDropsOnly(),
			item.getOwnership())) {
			return;
		}
		WorldPoint wp = event.getTile().getWorldLocation();
		int canonical = itemManager.canonicalize(item.getId());
		if (!gate.isShown(wp, canonical)) {
			return;
		}
		gate.changed(wp, canonical, (long) event.getNewQuantity() - event.getOldQuantity());
		queueLayout();
	}

	/** Client thread. Records your own (or your group's) pile: one that landed, or one that {@code grew}. */
	private void noteForAlert(Tile tile, TileItem item, int landed, int grew) {
		if (!isYours(item)) {
			return;
		}
		bell.landed(tile);
		int canonical = itemManager.canonicalize(item.getId());
		String name = alertName(item);
		dropAlerts.spawned(client.getTickCount(), tile.getWorldLocation(), canonical, item.getDespawnTime(), name,
			landed);
		dropAlerts.grew(client.getTickCount(), name, grew);
	}

	private static boolean isYours(TileItem item) {
		return item.getOwnership() == TileItem.OWNERSHIP_SELF || item.getOwnership() == TileItem.OWNERSHIP_GROUP;
	}

	/** The item's name when it is yours (or your group's) and its bell is on, else null. */
	@Nullable private String alertName(TileItem item) {
		int canonical = itemManager.canonicalize(item.getId());
		Assignment a = isYours(item) ? store.getAssignment(canonical) : null;
		return a == null || !a.isAlert() ? null : a.itemName == null ? "Item " + canonical : a.itemName;
	}

	/** One notification for everything that dropped this tick, and the bell. */
	@Subscribe public void onGameTick(GameTick event) {
		bell.tick(this::alertName);
		String message = dropAlerts.flush(client.getTickCount());
		if (message == null) {
			return;
		}
		bell.glow();
		Notification alert = config.alertNotification();
		notifier.notify(alert, message);
		if (alert.isEnabled()) {
			alertPlayer.play(config.alertSound(), config.alertVolume());
		}
	}

	/** A profile switch announces every setting that differs, then this: none of that is the player picking a sound. */
	@Subscribe public void onProfileChanged(ProfileChanged event) {
		alertPlayer.cancelPreview();
	}

	/** Any thread: queues ONE {@link #layout()} on the client thread however many changes arrive. */
	private void queueLayout() {
		if (layoutQueued.compareAndSet(false, true)) {
			clientThread.invokeLater(() -> {
				layoutQueued.set(false);
				layout();
			});
		}
	}

	/**
	 * Client thread. Ranks every beamed drop on the ground, shares the screen's objects out among them and
	 * makes the standing beams match. A beam whose share and layers did not change is not restarted.
	 */
	private void layout() {
		if (panel == null) {
			return;
		}
		List<DropGate.Stack> stacks = new ArrayList<>();
		List<BeamDefinition> definitions = new ArrayList<>();
		List<DropLayout.Drop> drops = new ArrayList<>();
		for (DropGate.Stack s : gate.stacks()) {
			BeamDefinition def = definitionFor(s.itemId);
			if (def == null) {
				continue;
			}
			stacks.add(s);
			definitions.add(def);
			drops.add(new DropLayout.Drop(s.point, s.itemId, store.getAssignment(s.itemId).isPriority(),
				valueOf(s.itemId, s.quantity), s.recency, beamManager.wantedObjects(def)));
		}
		List<DropLayout.Share> shares = DropLayout.layout(drops,
			Math.max(10, Math.min(500, config.screenBudget())), Math.max(0, config.bigDropValue()));
		List<BeamManager.Showing> showing = new ArrayList<>(shares.size());
		for (int i = 0; i < shares.size(); i++) {
			DropGate.Stack s = stacks.get(i);
			showing.add(new BeamManager.Showing(s.tile, s.itemId, definitions.get(i), shares.get(i)));
		}
		beamManager.apply(showing);
	}

	/** Guide price times quantity; coins count 1 each, and an item with no price is worth 0. */
	private long valueOf(int canonicalItemId, long quantity) {
		long price = 1;
		if (canonicalItemId != ItemID.COINS) {
			try {
				// a long since RuneLite 1.13.0, an int before: this compiles against both
				price = (long) itemManager.getItemPriceWithSource(canonicalItemId, false);
			} catch (RuntimeException e) {
				log.debug("no guide price for item {}", canonicalItemId, e);
				return 0;
			}
		}
		if (price <= 0 || quantity <= 0) {
			return 0;
		}
		return price > Long.MAX_VALUE / quantity ? Long.MAX_VALUE : price * quantity;
	}

	/**
	 * Any thread, from the store's listener: queues ONE {@link #rescan()} on the client thread however many
	 * changes arrive (AssignFlow writes one assignment per item id, and the store fires on each).
	 */
	private void queueRescan() {
		if (rescanQueued.compareAndSet(false, true)) {
			clientThread.invokeLater(() -> {
				// Cleared BEFORE the walk, so a change landing during it queues a fresh pass rather than being
				// swallowed by the one in flight.
				rescanQueued.set(false);
				rescan();
			});
		}
	}

	/**
	 * Client thread. Walks the tiles already loaded, records what lies there and lays the beams out again - the
	 * other half of "an item with a beam beams whenever it is on the ground" (F3, user decision D1). The scene
	 * replay covers a scene load; this covers everything that changes while the scene stands still: a beam
	 * assigned, changed or taken away, a priority mark, a preset edited, and the two config switches turning
	 * the permissive way ({@link #onBeamSwitchChanged}).
	 *
	 * <p>Only while LOGGED_IN, and only the TOP-LEVEL world view: during a LOADING the scene is the one going
	 * away. An item in a sub-view (a boat since Sailing) is picked up on its next spawn instead.
	 *
	 * <p>Package-private so {@code LootAndBeamWiringTest} can drive it the way the store listener does.
	 */
	void rescan() {
		if (panel == null || client.getGameState() != GameState.LOGGED_IN) {
			return;
		}
		WorldView wv = client.getTopLevelWorldView();
		Scene scene = wv == null ? null : wv.getScene();
		Tile[][][] tiles = scene == null ? null : scene.getTiles();
		int plane = wv == null ? -1 : wv.getPlane();
		if (tiles == null || plane < 0 || plane >= tiles.length || tiles[plane] == null) {
			return;
		}
		for (Tile[] column : tiles[plane]) {
			if (column == null) {
				continue;
			}
			for (Tile tile : column) {
				if (tile != null) {
					restock(tile);
				}
			}
		}
		layout();
	}

	private void restock(Tile tile) {
		List<TileItem> items = tile.getGroundItems();
		if (items == null) {
			return;
		}
		Map<Integer, List<TileItem>> found = new LinkedHashMap<>();
		for (TileItem item : items) {
			if (item != null && gate.acceptsSpawn(DropGate.RESCAN_TICK, config.enableBeams(),
				config.ownDropsOnly(), item.getOwnership())) {
				found.computeIfAbsent(itemManager.canonicalize(item.getId()), k -> new ArrayList<>()).add(item);
			}
		}
		found.forEach((id, stacks) -> {
			if (gate.isShown(tile.getWorldLocation(), id) || definitionFor(id) != null) {
				gate.restock(tile, id, stacks.size(), stacks.stream().mapToLong(TileItem::getQuantity).sum());
			}
		});
	}

	/** The picked-up item's exit starts at once; the layout pass then hands its room on. */
	@Subscribe public void onItemDespawned(ItemDespawned event) {
		WorldPoint wp = event.getTile().getWorldLocation();
		if (!gate.hasShown(wp)) {
			return;
		}
		int canonical = itemManager.canonicalize(event.getItem().getId());
		if (!gate.isShown(wp, canonical)) {
			return;
		}
		gate.despawned(wp, canonical, event.getItem().getQuantity());
		if (!gate.isShown(wp, canonical)) {
			beamManager.removeWithExit(wp, canonical);
		}
		queueLayout();
	}

	/**
	 * The definition an item on the ground beams with, or null when it has no assignment, the panel is gone,
	 * or neither half of the assignment resolves any more.
	 *
	 * <p>An assignment has two independent halves ({@code Assignment.beamId}, {@code Assignment.orbitId}) and
	 * the registry composes them into the ONE flat definition the renderer takes: the beam's centre pieces,
	 * then the orbit's inner riders, then its outer riders. Either half may be absent - a beam with no orbit
	 * is every assignment written before orbits existed, an orbit with no beam is a pet assigned straight from
	 * the catalogue - and a half that no longer resolves (deleted, or an unverified stock name) is simply
	 * dropped, so the item still shows the half that is left.
	 */
	@Nullable private BeamDefinition definitionFor(int canonicalItemId) {
		Assignment a = store.getAssignment(canonicalItemId);
		if (a == null || !a.hasEffect()) {
			return null;
		}
		LootAndBeamPanel p = panel;
		BeamDefinition def = p == null ? null : p.getRegistry().resolve(a.beamId, a.orbitId);
		if (def == null || def.isEmpty()) {
			log.debug("assignment for item {} points at unknown/empty beam {} + orbit {}", canonicalItemId,
				a.beamId, a.orbitId);
			return null;
		}
		return def;
	}

	// ---------------------------------------------------------------- Loot Lookup behaviour (ported)

	@Subscribe public void onConfigChanged(ConfigChanged event) {
		// The panel owns one item of ours (animateGrid, the builder's moving effect pictures); it checks the
		// group and key itself and hops to the EDT. Before the lookup gate: that panel may be built without it.
		LootAndBeamPanel p = panel;
		if (p != null) {
			p.onConfigChanged(event);
		}
		if (Constants.CONFIG_GROUP.equals(event.getGroup())
			&& LootAndBeamConfig.SIDEBAR_ICON.equals(event.getKey())) {
			SwingUtilities.invokeLater(this::applyIcon);
			return;
		}
		if (!Constants.CONFIG_GROUP.equals(event.getGroup())) {
			return;
		}
		// The two beam switches act on the beams that are ALREADY standing, not only on the next drop (F7).
		// Before the lookup gate below: they must work whether or not the drop-table panel was ever built.
		if ("enableBeams".equals(event.getKey()) || "ownDropsOnly".equals(event.getKey())) {
			onBeamSwitchChanged();
			return;
		}
		if ("alertSound".equals(event.getKey()) || "alertVolume".equals(event.getKey())) {
			// Only a change the player made plays: a default being stored has no old value, a reset no new one.
			if (event.getOldValue() != null && event.getNewValue() != null) {
				alertPlayer.preview(config.alertSound(), config.alertVolume());
			}
			return;
		}
		if ("screenBudget".equals(event.getKey()) || "bigDropValue".equals(event.getKey())) {
			queueLayout();
			return;
		}
		if (lookupPanel == null) {
			return;
		}
		switch (event.getKey()) {
			case "showRarity":
			case "showQuantity":
			case "showPrice":
			case "priceType":
			case "disableItemLinks":
			case "commonColor":
			case "rareColor":
			case "superRareColor":
			case "priceColor":
			// N9a (2026-09-14): the two other value bands are colours of the forked panel exactly as
			// "priceColor" is, so they take the same route - one rebuild, in which every row reads all three
			// from the config as it paints. Without these two lines a colour picked in RuneLite's config panel
			// would wait for a rebuild the user happened to cause (a view switch, a new lookup).
			case "valueColourMid":
			case "valueColourHigh":
			case "gridRowOption":
			// N1 (2026-09-11): "Sort drops" is a forked-panel key like the ten above it, so it takes the same
			// route - one rebuild, in which the panel adopts the new value and flips its toolbar toggle with it
			// (LookupPanel.adoptConfigSortOption). Without this line the change would wait for the next rebuild
			// the user happened to cause.
			case "dropSort":
				lookupPanel.refreshMainPanel();
				break;
			default:
				break;
		}
	}

	/**
	 * "Show loot beams" or "Own drops only" was changed (F7). Both used to gate NEW spawns only, so a beam
	 * already standing kept playing until its item despawned or the scene reloaded; now the switch acts on what
	 * is standing, at once and in both directions.
	 *
	 * <p>The values are READ BACK from the config rather than taken from {@code ConfigChanged.getNewValue()}:
	 * a reset to default posts null there.
	 *
	 * <p>Four transitions, three shapes:
	 * <ul>
	 * <li>beams off: sweep, and nothing may beam until they are switched back on;</li>
	 * <li>beams on, own drops only off: nothing to forbid, so only the {@link #rescan()} that puts the piles
	 *     lying on the ground back (this is also "own drops only" being UNticked, which widens what may beam);</li>
	 * <li>beams on, own drops only on: sweep first - someone else's loot must stop beaming this instant - then
	 *     rescan, which brings ours back.</li>
	 * </ul>
	 *
	 * <p>The sweep is {@link BeamManager#removeAllDrops()}, not {@code removeAll()}: the Build tab's workbench
	 * preview is not a drop and must not be taken down with them.
	 */
	private void onBeamSwitchChanged() {
		boolean beamsEnabled = config.enableBeams();
		boolean ownDropsOnly = config.ownDropsOnly();
		clientThread.invokeLater(() -> {
			if (!beamsEnabled) {
				beamManager.removeAllDrops();
				gate.clear();
				return;
			}
			if (ownDropsOnly) {
				beamManager.removeAllDrops();
				gate.clear();
			}
			rescan();
		});
	}

	/**
	 * Two entries, both filed next to an Examine: "Lookup Drops" on attackable or pickpocketable NPCs (upstream
	 * Loot Lookup behaviour) and "Set beam" on an item in the inventory ({@link InventoryMarker}, on unless the
	 * player turns it off, and then only on shift). The marker runs FIRST because the NPC half returns early
	 * on its own settings.
	 *
	 * <p>Both compute their insert index from {@code event.getMenuEntries()}, which is the snapshot the client
	 * posted and does not grow when the other half inserts into the live menu. They cannot both fire for one
	 * menu - a right-click is either on the world or on the inventory widget, never both - so neither index can
	 * go stale; anything that changed that would have to read the live menu instead.
	 */
	@Subscribe public void onMenuOpened(MenuOpened event) {
		InventoryMarker marker = inventoryMarker;
		if (marker != null) {
			marker.onMenuOpened(event);
		}
		if (!shouldShowRightClickMenuOption() || lookupPanel == null) {
			return;
		}
		MenuEntry[] menuEntries = event.getMenuEntries();
		// All from ONE entry: several NPCs can lie under the mouse, and only some of them have drops.
		MenuEntry found = null;
		NPC monster = null;

		for (MenuEntry menuEntry : menuEntries) {
			MenuAction type = menuEntry.getType();
			if (type != MenuAction.EXAMINE_NPC
				&& type != MenuAction.NPC_FIRST_OPTION
				&& type != MenuAction.NPC_SECOND_OPTION
				&& type != MenuAction.NPC_THIRD_OPTION
				&& type != MenuAction.NPC_FOURTH_OPTION
				&& type != MenuAction.NPC_FIFTH_OPTION) {
				continue;
			}
			NPC target;
			try {
				target = client.getTopLevelWorldView().npcs().byIndex(menuEntry.getIdentifier());
			} catch (ArrayIndexOutOfBoundsException ignored) {
				continue;
			}
			if (target == null) {
				continue;
			}
			String option = menuEntry.getOption();
			if (("Attack".equals(option) && target.getCombatLevel() > 0) || "Pickpocket".equals(option)) {
				found = menuEntry;
				monster = target;
			}
		}

		if (found == null || isMonsterExcluded(monster.getName())) {
			return;
		}
		String name = monster.getName();
		int level = monster.getCombatLevel();
		int id = monster.getId();
		client.getMenu()
			.createMenuEntry(menuEntries.length - 2)
			.setOption("Lookup Drops")
			.setTarget(found.getTarget())
			.setIdentifier(found.getIdentifier())
			.setParam1(found.getParam1())
			.setType(MenuAction.of(MenuAction.RUNELITE.getId()))
			.onClick(evt -> {
				selectNavButton();
				lookupPanel.lookupMonsterDrops(name, level, id);
			});
	}

	private boolean shouldShowRightClickMenuOption() {
		switch (config.rightClickMenuOption()) {
			case ALWAYS_SHOW:
				return true;
			case HOLD_SHIFT:
				return client.isKeyPressed(KeyCode.KC_SHIFT);
			case DISABLE:
			default:
				return false;
		}
	}

	private boolean isMonsterExcluded(String name) {
		String excluded = config.excludedMonsters();
		if (excluded == null || excluded.trim().isEmpty()) {
			return false;
		}
		for (String entry : excluded.split(",")) {
			String trimmed = entry.trim();
			if (!trimmed.isEmpty() && trimmed.equalsIgnoreCase(name)) {
				return true;
			}
		}
		return false;
	}

	// ---------------------------------------------------------------- marked items in the ground menu (N3)

	/**
	 * Contract N3 (2026-09-11): a ground item that has a beam gets its NAME painted in the player's colour
	 * wherever the client writes that name - every line of the right-click menu, and the hover text at the
	 * top left, which is simply the first entry. The beam is the loud half of "that one is mine"; this is the
	 * half that works in a pile of twenty lines before any of them has been read.
	 *
	 * <p><b>Why priority -1.</b> The bundled Ground Items plugin subscribes to this same event at the default
	 * priority 0 and rewrites the same tag for its own value tiers; higher priorities run first, so -1 puts this
	 * AFTER it and a marked item keeps our colour instead of its price band. It also means its " (12)" quantity
	 * suffix is already on the target when we get there - {@link GroundMenuColour#recolour} keeps it, along with
	 * any colouring it gave the OPTION, which is a different field and is not ours to touch.
	 *
	 * <p><b>The entry.</b> {@code event.getMenuEntry()} IS the entry that was just added (1.12.37,
	 * {@code MenuEntryAdded} holds it and {@code GroundItemsPlugin.onMenuEntryAdded}:482 reads it exactly so).
	 * The older idiom - the last element of {@code client.getMenu().getMenuEntries()} - is not the same thing
	 * here: for a shift + right-clicked {@code EXAMINE_ITEM_GROUND}, Ground Items has by now appended its own
	 * "Color" submenu parent with {@code createMenuEntry(-1)} ("-1 inserts at the end"), so the last element
	 * would be THAT entry and this would colour the wrong line.
	 *
	 * <p><b>Cost.</b> The switch first, so off is one boolean read and no allocation at all; then the type test
	 * (a map lookup in {@code MenuAction.of}); then one canonicalize and one map read, and only for a ground
	 * item. Nothing is allocated for an item with no beam. Client thread throughout - it is an event handler,
	 * and {@link BeamStore#hasAssignment} reads a concurrent map.
	 */
	@Subscribe(priority = -1) public void onMenuEntryAdded(MenuEntryAdded event) {
		if (!config.menuHighlight()) {
			return;
		}
		if (!GroundMenuColour.isGroundItemEntry(MenuAction.of(event.getType()))) {
			return;
		}
		// On every one of those types the identifier is the ITEM ID (GroundItemsPlugin:478 and :531 read it the
		// same way). Canonicalised first, because a canonical id is the only form an assignment is ever written
		// by - so a noted stack lying on the ground is the same item as the one the player marked.
		if (!store.hasAssignment(itemManager.canonicalize(event.getIdentifier()))) {
			return;
		}
		Color colour = config.menuColour();
		if (colour == null) {
			// A stored value the config panel cannot parse. Nothing is better than an exception per menu entry.
			return;
		}
		// getType() above already went through this entry, so it is not null.
		MenuEntry entry = event.getMenuEntry();
		String target = entry.getTarget();
		String coloured = GroundMenuColour.recolour(target, colour);
		// recolour hands the SAME reference back when there is nothing in the target to colour (it is null or
		// empty), so this writes to the menu only when the string really changed - and never writes a null one.
		if (coloured != target) {
			entry.setTarget(coloured);
		}
	}

	// ---------------------------------------------------------------- the sidebar doors (inventory entries)

	/**
	 * EDT, from {@link InventoryMarker}: the Build tab BOUND to an item the player shift + right-clicked in the
	 * inventory (proposal addendum M1) - the same door a drop row and the Items tab's Change go through.
	 *
	 * <p>The sidebar is OPENED first, exactly as "Lookup Drops" opens it. The door used to be a popup menu over
	 * the game canvas, which needed no panel on screen; now the whole answer to the click IS the panel, and a
	 * click that appears to do nothing is the opposite of what this entry is for.
	 */
	private void pickBeamForItem(String itemName, Component anchor, int x, int y) {
		LootAndBeamPanel p = panel;
		if (p != null) {
			selectNavButton();
			p.pickBeamForItem(itemName, anchor, x, y);
		}
	}

	/**
	 * EDT, from {@link InventoryMarker}'s second entry (contract N2): one click takes the beam, the orbit and the
	 * library halves only that item wears off it. The sidebar is opened exactly as the "Set beam" door opens it,
	 * and the panel lands on the Items tab, where the ten-second Undo stands.
	 */
	private void removeBeamForItem(String itemName) {
		LootAndBeamPanel p = panel;
		if (p != null) {
			selectNavButton();
			p.removeBeamFor(itemName);
		}
	}

	private void selectNavButton() {
		NavigationButton nav = navButton;
		if (nav != null) {
			SwingUtilities.invokeLater(() -> clientToolbar.openPanel(nav));
		}
	}
}
