package com.lootandbeam.ui;

import com.lootandbeam.LootAndBeamConfig;
import com.lootandbeam.catalog.StockEffect;
import com.lootandbeam.effects.BeamManager;
import com.lootandbeam.identity.ItemNameIndex;
import com.lootandbeam.lookup.utils.Constants;
import com.lootandbeam.lookup.views.ItemRowActions;
import com.lootandbeam.lookup.views.LookupPanel;
import com.lootandbeam.model.Assignment;
import com.lootandbeam.model.BeamDefinition;
import com.lootandbeam.model.BeamLayer;
import com.lootandbeam.registry.BeamRegistry;
import com.lootandbeam.store.BeamStore;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.GridLayout;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import javax.annotation.Nullable;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingUtilities;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.DrawManager;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.PluginPanel;
import net.runelite.client.ui.components.colorpicker.ColorPickerManager;
import net.runelite.client.ui.components.materialtabs.MaterialTab;
import net.runelite.client.ui.components.materialtabs.MaterialTabGroup;

/**
 * The Loot and Beam sidebar: four tabs - <b>Drops</b> (the forked Loot Lookup panel), <b>Build</b> (the
 * workbench that makes a beam and an orbit), <b>Saved</b> (the saved beams and orbits next to the catalogue's
 * own) and <b>Items</b> (every item → beam and orbit mapping).
 *
 * <p><b>One door (proposal addendum M, 2026-09-09).</b> An item points at a BEAM (the centre pieces) and at an
 * ORBIT (the riders that circle them), each into its own library and each changeable without the other - and
 * there is exactly ONE way to give an item either: {@link #openBuilderFor(String)}, the Build tab BOUND to that
 * item. Every "Set beam" ends there: the drop row's click and its button, the shift + right-click on an item
 * you are carrying ({@link InventoryMarker}), and the Items tab's Change. The bench opens holding the item's
 * current pair when it has one and empty when it does not, its Save reads "Save for &lt;item&gt;", and that Save
 * comes back here through {@link BuilderTab.SaveFor} as one whole write of both halves
 * ({@link #assignByName(String, String, String)}). There is no menu of beams, no typed item name and no dialog:
 * the picker popup was retired with this addendum (M3), and with it the Presets cards' "Use for item" (F19).
 *
 * <p><b>And one door OUT</b> (contract N2, 2026-09-11): {@link #removeBeamFor(String)}, which takes the beam,
 * the orbit AND the library halves only that item wears off it in one click and lands on the Items tab, where
 * the ten-second Undo stands. The Items tab's own Remove button, the Build tab's For line, the inventory's
 * "Remove beam" and the dev bridge's {@code remove=} are all that one door.
 *
 * <p>Every write goes through {@link AssignFlow}, which turns the item's NAME into every canonical id behind it
 * and remembers a choice made before the game's item list is built (the row's badge says "(pending)" until it
 * lands). Nothing of this panel can outlive the sidebar.
 *
 * <p><b>Wiring for the plugin.</b> No {@code @Inject} here; construct it with explicit dependencies from
 * {@code startUp} (RuneLite always runs startUp / shutDown on the EDT - it asserts so), never
 * from the client thread:
 *
 * <pre>{@code
 * lookupPanel = new LookupPanel(lookupConfig, okHttpClient, dropValues, nameSuggest);
 * panel = new LootAndBeamPanel(lookupPanel, client, clientThread, beamManager, beamStore, itemNameIndex,
 *     drawManager);                                  // or the 8-arg overload with a ColorPickerManager
 * panel.setConfigManager(configManager);              // optional: stores "Animate effect pictures"
 * // ... and in the plugin's @Subscribe onConfigChanged(ConfigChanged e):  panel.onConfigChanged(e);
 * navButton = NavigationButton.builder().tooltip("Loot and Beam").icon(icon).priority(5).panel(panel).build();
 * clientToolbar.addNavigation(navButton);
 * // shutDown():
 * clientToolbar.removeNavigation(navButton);
 * panel.stop();                                       // clears the preview, stops the timers
 * }</pre>
 *
 * The constructor installs {@link #getItemRowActions()} into the {@link LookupPanel} itself
 * ({@code lookup.setItemRowActions}), so the plugin does not need to; the getter exists for tests and for
 * a plugin that builds the lookup elsewhere. Pass the 8-arg overload an injected
 * {@link ColorPickerManager} to get RuneLite's live colour picker in the builder; with {@code null} the
 * builder falls back to Swing's {@code JColorChooser}.
 *
 * <p><b>Who owns the preview (hardening contract F4, 2026-09-09).</b> The panel tells the
 * {@link PreviewService} whether what stands in the world is OWNED: {@code activeTab == TAB_BUILD &&
 * builderTab.wantsPreview()} ({@link PreviewService#setKeepAlive}) - while that is true the service's 90 s
 * timeout leaves the bench alone, a scene load gives it back and the liveness check re-fires it. Anything else
 * standing in the world (the Saved tab's one-shot preview) is nobody's and goes as it always did.
 *
 * <p><b>Two more rules of the doors and the store.</b> Every door into the Build tab - the three on the Saved
 * tab ({@link #showBuilderNew}, {@link #showBuilderNewOrbit}, {@link #showBuilderFor}) and the bound one
 * ({@link #openBuilderFor}) - asks {@link BuilderTab#canLeave()} BEFORE the tab switch (F14): a Cancel leaves
 * the user where they were, with the bench and its preview untouched. And while the store cannot read its files
 * ({@link BeamStore#isLoaded()} false after its load) a red line above the tabs says so ({@link #STORE_WARNING},
 * F12) - a warning, not a refusal: every write still lands in memory and persists on the next readable
 * re-enable.
 *
 * <p><b>The tab constants keep their old names.</b> {@link #TAB_PRESETS} is the tab the sidebar now calls
 * "Saved" and {@link #TAB_ASSIGNMENTS} the one it calls "Items" (F18 renamed the labels, not the code):
 * {@code DevCommands} and every script address them by these names and by {@code tab=presets} /
 * {@code tab=assignments}.
 *
 * <p><b>Threading.</b> Everything in this package runs on the EDT except: {@link PreviewService} hops to the
 * client thread for {@code showPreview / clearPreview} and the frame crop, and scales images on its own
 * daemon thread; the store listener fires on the store's IO thread (after a load) or the mutating thread
 * (after each mutation) and is re-posted here with {@code SwingUtilities.invokeLater}, coalesced to one
 * refresh per burst. The store's maps and the index's lookup are safe to read from the EDT.
 */
public class LootAndBeamPanel extends PluginPanel implements PreviewService.Sink {
	/** Tab indices, in the order they are shown. Package-private: {@code DevCommands} addresses tabs by them. */
	static final int TAB_DROPS = 0;
	static final int TAB_BUILD = 1;
	static final int TAB_PRESETS = 2;
	static final int TAB_ASSIGNMENTS = 3;
	/** The red line above the tabs while the store cannot read its files (F12). */
	static final String STORE_WARNING = "2h Loot and Beam cannot read its saved data - what you change now is kept"
		+ " for this session only. Re-enable the plugin once ~/.runelite/loot-and-beam is readable.";

	/**
	 * The Drops tab itself - the forked Loot Lookup panel this one was handed. The only reader outside this
	 * class is {@code DevCommands}, for the N1 sort toggle
	 * ({@link com.lootandbeam.lookup.views.LookupPanel#getSortOption()} / {@code setSortOption}), which is a
	 * widget on that panel's own toolbar and has no other door. Nothing in this class reaches into it: the row
	 * hook and the badges go the other way, through {@code LookupPanel.setItemRowActions}.
	 */
	@Nullable final LookupPanel lookup;
	final BeamStore store;
	private final BeamRegistry registry;
	/** The preview service this panel owns, for the tests and the dev commands to READ (its owner, its last request). */
	final PreviewService preview;
	/** Item name → beam, and the memory of a choice made before the item list was built. */
	final AssignFlow assignFlow;
	/** The captured pictures of the saved halves, which the Saved tab's cards show. */
	private final PresetPictures presetPictures;
	final PresetsTab presetsTab;
	final BuilderTab builderTab;
	final AssignmentsTab assignmentsTab;
	/** "Mark items from inventory": the Assignments tab's tick box and the config item, kept as one setting. */
	private final MarkPrefs markPrefs = new MarkPrefs();
	private final RowActions rowActions = new RowActions();
	private final Runnable storeListener;
	/** Set while a coalesced {@link #onStoreChanged()} is queued on the EDT; see the constructor. */
	private final AtomicBoolean refreshQueued = new AtomicBoolean();
	private final MaterialTabGroup tabGroup;
	private final MaterialTab[] tabs = new MaterialTab[4];
	/**
	 * The row of tabs, above the scroll pane; the top half of {@link #shotComponents()}, and what the test that
	 * measures the row against the column reads.
	 */
	final JPanel tabBar;
	/**
	 * {@link #STORE_WARNING}, at the top of the tab bar; hidden while the store reads its files. A wrapped HTML
	 * label rather than a fitted one: this line is meant to be read whole, not cut to an ellipsis.
	 */
	private final JLabel storeWarning = new JLabel();
	/** The support pair's row, above the warning and the tabs, so it is there on every tab; empty until handed one. */
	private final JPanel supportRow = new JPanel(new BorderLayout());
	/** What the scroll pane scrolls - the open tab's whole content, however tall. See {@link #shotComponents()}. */
	private final JPanel display;
	private volatile Function<StockEffect, BufferedImage> thumbnails = Thumbnails::placeholder;
	/** Lower-cased item name → one of its assignments; rebuilt on every store change (immutable snapshot). */
	private volatile Map<String, Assignment> byName = Collections.emptyMap();
	/** Which tab is open, as {@link #onTabSelected} last left it; {@code DevCommands} and the tests read it. */
	int activeTab = TAB_DROPS;
	/**
	 * RuneLite's config, once the plugin hands it over ({@link #setConfigManager}). Until then the one panel
	 * setting the tabs own ("Animate effect pictures", the moving effect and preset pictures) lives in
	 * {@link #animateGridSession} for the life of the client, so the tick box works even in a build whose
	 * plugin has not been wired up yet.
	 */
	@Nullable private volatile ConfigManager configManager;
	@Nullable private volatile LootAndBeamConfig config;
	private volatile boolean animateGridSession;
	/** {@link #animateGridSession}'s twin for "Mark items from inventory"; see {@link #configManager}. */
	private volatile boolean markFromInventorySession;
	private volatile boolean stopped;

	public LootAndBeamPanel(LookupPanel lookup, Client client, ClientThread clientThread, BeamManager beamManager,
		BeamStore store, ItemNameIndex index, DrawManager drawManager) {
		this(lookup, client, clientThread, beamManager, store, index, drawManager, null);
	}

	/** @param colorPickerManager RuneLite's injectable picker manager, or null for the JColorChooser fallback */
	public LootAndBeamPanel(LookupPanel lookup, Client client, ClientThread clientThread, BeamManager beamManager,
		BeamStore store, ItemNameIndex index, DrawManager drawManager, @Nullable ColorPickerManager colorPickerManager) {
		super(false);
		this.lookup = lookup;
		this.store = store;
		this.registry = BeamRegistry.of(store);
		this.preview = new PreviewService(client, clientThread, beamManager, drawManager);
		this.preview.setSink(this);
		// The bundled catalogue PNGs (Thumbnails.bundled falls back to the generated swatches until they are
		// captured). Installed before the tabs are built so their first render already uses them.
		this.thumbnails = Thumbnails::bundled;
		this.preview.setThumbnails(Thumbnails::bundled);
		this.assignFlow = new AssignFlow(store, index, () -> !stopped, this::onPendingApplied);

		setLayout(new BorderLayout());
		setBackground(ColorScheme.DARK_GRAY_COLOR);

		// Listen before the tabs' first read of the store (BuilderTab's constructor calls refreshSaved(), which
		// reads customBeams(); AssignmentsTab's calls refresh()): the store's open() load publishes on the IO
		// thread and fires the listeners once, and a fire landing between those reads and addListener would leave
		// the saved list stale until some unrelated change (the assignments tab re-reads on tab selection, the
		// builder does not) and the badge map stale until the next one.
		//
		// Coalesced, because one user action mutates the store once per item id: a bound Save and the Items
		// tab's Remove walk every id sharing an item name (ItemNameIndex groups them; a clue
		// scroll has dozens to hundreds), and the store fires the listener on each mutation. Uncoalesced, one
		// choice would queue that many full panel rebuilds - name map, preset pictures, saved list, every
		// assignment row, every lookup badge - on the EDT. The flag is cleared BEFORE the refresh runs, so a fire
		// that lands while onStoreChanged is reading the store queues a fresh pass instead of being swallowed by
		// the one already in flight; nothing is lost. The queued body only ever runs after this constructor has
		// returned (invokeLater, and the panel is built on the EDT from startUp), so it always sees the tab
		// fields assigned.
		storeListener = () -> {
			if (refreshQueued.compareAndSet(false, true)) {
				SwingUtilities.invokeLater(() -> {
					refreshQueued.set(false);
					onStoreChanged();
				});
			}
		};
		store.addListener(storeListener);

		// Unwind that registration if anything below throws (missing icon, LAF failure): startUp propagates, the
		// plugin's panel field is never assigned, so stop() never runs and the lambda would keep firing
		// onStoreChanged() at a half-built panel on the client-lifetime store for the rest of the session.
		try {
			// The Saved tab holds the saved beams and orbits next to the catalogue's own, so it takes the store
			// and the three builder doors: "+ New beam" / "Build on this" pass a null or seed effect to
			// showBuilderNew, "+ New orbit" is showBuilderNewOrbit, and "Edit" opens the card's saved half. It
			// assigns nothing - a card is half of an effect, and an item is given both halves at once from the
			// bench that is bound to it (M3).
			AnimatePrefs animatePrefs = new AnimatePrefs();
			presetPictures = new PresetPictures(store);
			presetsTab = new PresetsTab(preview, store, presetPictures, () -> thumbnails,
				this::showBuilderNew, this::showBuilderNewOrbit, this::showBuilderFor, animatePrefs::animateGrid);
			// The bound Save is the WHOLE write (both halves, a missing half removes that half: the bench is what
			// you see), and every effect joining the bench is seeded through the registry, so the player's own
			// default size and lift for a pet reach the bench the way they reach the drop.
			builderTab = new BuilderTab(store, preview, new ColorChooser(colorPickerManager), () -> thumbnails,
				(itemName, beamId, orbitId) -> assignByName(itemName, beamId, orbitId), registry::seed,
				animatePrefs, new RemoveDoor());
			builderTab.marks(new MarkDoor());
			// The bench OWNS the preview while the Build tab shows it (F4): the service's safety timeout leaves it
			// alone, a scene load gives it back, the liveness check re-fires it. Anything else standing in the world
			// (the Saved tab's one-shot) is nobody's and is removed as before.
			preview.setKeepAlive(() -> activeTab == TAB_BUILD && builderTab.wantsPreview());
			// Change is the same door as a drop row and as the inventory entry: the Build tab, bound to that item
			// (M1). The tab's header also carries the one switch that is not about a row - "Mark items from
			// inventory".
			// The Items tab owns the removal and its Undo (N2); every other door reaches them through
			// removeBeamFor. A removal that lands is told back to the Build tab, which lets an item go when the
			// bench it was showing has just stopped existing.
			assignmentsTab = new AssignmentsTab(store, registry, this::openBuilderFor, markPrefs,
				this::onItemRemoved, AssignmentsTab.NOTICE_MS);

			display = new JPanel();
			display.setBackground(ColorScheme.DARK_GRAY_COLOR);
			tabGroup = new MaterialTabGroup(display);
			tabGroup.setLayout(new GridLayout(1, 4, 6, 0));
			tabGroup.setBackground(ColorScheme.DARK_GRAY_COLOR);
			tabs[TAB_DROPS] = tab(TabIcons.DROPS, TabIcons.DROPS_TIP, Ui.north(lookup), TAB_DROPS);
			tabs[TAB_BUILD] = tab(TabIcons.BUILD, TabIcons.BUILD_TIP, Ui.north(builderTab), TAB_BUILD);
			tabs[TAB_PRESETS] = tab(TabIcons.SAVED, TabIcons.SAVED_TIP, Ui.north(presetsTab), TAB_PRESETS);
			tabs[TAB_ASSIGNMENTS] = tab(TabIcons.ITEMS, TabIcons.ITEMS_TIP, Ui.north(assignmentsTab),
				TAB_ASSIGNMENTS);

			JScrollPane scroll = new JScrollPane(display);
			scroll.setBorder(null);
			scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
			scroll.setVerticalScrollBarPolicy(ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED);
			scroll.getVerticalScrollBar().setUnitIncrement(16);
			scroll.getViewport().setBackground(ColorScheme.DARK_GRAY_COLOR);

			tabBar = new JPanel(new BorderLayout(0, 4));
			tabBar.setBackground(ColorScheme.DARK_GRAY_COLOR);
			tabBar.setBorder(new javax.swing.border.EmptyBorder(4, 6, 4, 6));
			// The store warning (F12) stands above the tabs, in the tab bar so a picture of the sidebar
			// (shotComponents) carries it; hidden until a store load says the files cannot be read.
			storeWarning.setFont(FontManager.getRunescapeSmallFont());
			storeWarning.setForeground(ColorScheme.PROGRESS_ERROR_COLOR);
			storeWarning.setText("<html><body style='width: " + (Ui.CONTENT_WIDTH - 12 - 16) + "px'>"
				+ STORE_WARNING + "</body></html>");
			storeWarning.setToolTipText(STORE_WARNING);
			storeWarning.setVisible(false);
			supportRow.setOpaque(false);
			JPanel above = new JPanel(new BorderLayout(0, 4));
			above.setOpaque(false);
			above.add(supportRow, BorderLayout.NORTH);
			above.add(storeWarning, BorderLayout.CENTER);
			tabBar.add(above, BorderLayout.NORTH);
			tabBar.add(tabGroup, BorderLayout.CENTER);
			add(tabBar, BorderLayout.NORTH);
			add(scroll, BorderLayout.CENTER);

			lookup.setItemRowActions(rowActions);

			// First fill of the badge map; every later change arrives through the listener registered above.
			rebuildNameMap();

			tabGroup.select(tabs[TAB_DROPS]);
		} catch (RuntimeException | Error e) {
			// stopped first: it also disarms any refresh the listener already queued on the EDT.
			stopped = true;
			store.removeListener(storeListener);
			throw e;
		}
	}

	private MaterialTab tab(String label, String tooltip, JComponent content, int index) {
		MaterialTab t = TabIcons.tab(label, tooltip, tabGroup, content);
		t.setOnSelectEvent(() -> {
			onTabSelected(index);
			return true;
		});
		tabGroup.addTab(t);
		return t;
	}

	// ---------------------------------------------------------------- public API for the plugin

	/**
	 * EDT. Puts the support pair (the Discord mark and the settings icon) at the right end of its own row above
	 * the tabs; four tab words and the pair do not fit one row ({@code SupportRowTest} measures it).
	 */
	public void setSupportPair(JComponent pair) {
		supportRow.add(pair, BorderLayout.EAST);
		tabBar.revalidate();
	}

	/** The row hook the drop-table views call; already installed into the lookup by the constructor. */
	public ItemRowActions getItemRowActions() {
		return rowActions;
	}

	/** Resolves beam ids the same way the panel does (for the plugin's ItemSpawned path, if it wants it). */
	public BeamRegistry getRegistry() {
		return registry;
	}

	/**
	 * Hands the panel RuneLite's config, so the two settings its tabs own ("Animate effect pictures", the moving
	 * effect and preset pictures, and "Mark items from inventory", the right-click entry) are stored per profile
	 * instead of only for this client run. Optional and any thread: call it from {@code startUp} right after the
	 * panel is built.
	 *
	 * <pre>{@code
	 * panel = new LootAndBeamPanel(...);
	 * panel.setConfigManager(configManager);          // @Inject ConfigManager
	 * // and in the plugin's existing @Subscribe onConfigChanged(ConfigChanged e):
	 * panel.onConfigChanged(e);
	 * }</pre>
	 */
	public void setConfigManager(@Nullable ConfigManager configManager) {
		this.configManager = configManager;
		// The proxy reads the interface's own default for an item the profile has never stored.
		this.config = configManager == null ? null : configManager.getConfig(LootAndBeamConfig.class);
		SwingUtilities.invokeLater(() -> {
			animatePrefChanged();
			markPrefChanged();
		});
	}

	/**
	 * From the plugin's {@code @Subscribe onConfigChanged}: the config panel (or another window) changed one of
	 * ours, so the tabs follow it. Two keys are ours to answer here - "animateGrid" (the builder's moving
	 * pictures) and "markFromInventory" (the Assignments tab's tick box, which is the same switch the config
	 * panel shows); every forked Loot Lookup key is the plugin's own business. Any thread; the tabs are touched
	 * on the EDT.
	 */
	public void onConfigChanged(@Nullable ConfigChanged event) {
		if (stopped || event == null || !Constants.CONFIG_GROUP.equals(event.getGroup())) {
			return;
		}
		if ("animateGrid".equals(event.getKey())) {
			SwingUtilities.invokeLater(this::animatePrefChanged);
		} else if ("markFromInventory".equals(event.getKey())) {
			SwingUtilities.invokeLater(this::markPrefChanged);
		}
	}

	/**
	 * EDT. Opens the Build tab on a brand-new beam, with <b>Beam</b> lit (proposal addendum H11). With a
	 * {@code seed} that effect is already in the build as a KEPT chip, in hand, exactly as a cell click turns a
	 * layer on ("Build on this" from the Saved tab, I7); without one the beam grid opens straight away.
	 *
	 * <p>A seed that RIDES is not a beam at all: {@link BuilderTab#openNew} sends it on to
	 * {@link #showBuilderNewOrbit()}'s door, so "Build on this" on a pet card lands on Orbit 1.
	 */
	public void showBuilderNew(@Nullable StockEffect seed) {
		if (stopped || !builderTab.canLeave()) {
			return;
		}
		showBuilderTab();
		builderTab.openNew(seed);
	}

	/**
	 * EDT. Opens the Build tab on a brand-new, empty ORBIT - "+ New orbit" on the Saved tab: no centre piece,
	 * and <b>Orbit 1</b> lit, so the pets grid and the inner lane's rows are what the tab is showing (H11).
	 */
	public void showBuilderNewOrbit() {
		if (stopped || !builderTab.canLeave()) {
			return;
		}
		showBuilderTab();
		builderTab.openNewOrbit(null);
	}

	/** EDT. Opens the Build tab on a saved beam. */
	public void showBuilderFor(String beamId) {
		showBuilderFor(beamId, null);
	}

	/**
	 * EDT. Opens the Build tab on ONE saved half, alone on the bench as its card shows it - a beam or an orbit,
	 * whichever id is given ("Edit" on a card in the Saved tab passes exactly one; a beam id wins when both
	 * are). Nothing happens when neither is.
	 *
	 * <p>The half that is opened is the one the tab lights (H11): a beam id lands on <b>Beam</b>, an orbit id
	 * on <b>Orbit 1</b> with that orbit's riders as its chips.
	 *
	 * <p>Like the other two doors it asks {@link BuilderTab#canLeave()} first (F14) - but only for a half the
	 * store still holds: one that has gone is refused by the tab with a notice and touches no bench, so there is
	 * nothing to ask about.
	 */
	public void showBuilderFor(@Nullable String beamId, @Nullable String orbitId) {
		boolean beam = beamId != null && !beamId.isEmpty();
		if (stopped || (!beam && (orbitId == null || orbitId.isEmpty()))) {
			return;
		}
		boolean stored = beam ? store.getCustomBeam(beamId) != null : store.getCustomOrbit(orbitId) != null;
		if (stored && !builderTab.canLeave()) {
			return;
		}
		showBuilderTab();
		if (beam) {
			builderTab.open(beamId);
		} else {
			builderTab.openOrbit(orbitId);
		}
	}

	/**
	 * EDT. <b>The one door</b> (proposal addendum M1): the Build tab, BOUND to this item. Every "Set beam" in
	 * the plugin ends here - a click on a drop row, that row's own button, the shift + right-click on an item in
	 * the inventory ({@link InventoryMarker}), and Change on the Items tab.
	 *
	 * <p>It asks {@link BuilderTab#canLeave()} FIRST (F14), so a bench with unsaved work gets its Save / Discard
	 * / Cancel question before anything moves: a Cancel leaves the user exactly where they were, on the tab they
	 * pressed and with the bench untouched. Then the Build tab is selected and
	 * {@link BuilderTab#bindTo(String, String, String)} loads the item's own pair onto the bench - the beam and
	 * the orbit it wears now, read the way the row badge reads them (a choice still waiting for the game's item
	 * list counts, so a second visit shows what was just chosen), or an EMPTY bench when it wears neither.
	 *
	 * <p>Nothing is closed and nothing is written: the write happens when the user presses "Save for
	 * &lt;item&gt;" on the bench, which comes back through {@link BuilderTab.SaveFor}.
	 */
	public void openBuilderFor(String itemName) {
		String name = trimmed(itemName);
		if (name == null || !builderTab.canLeave()) {
			return;
		}
		showBuilderTab();
		builderTab.bindTo(name, currentBeamId(name), currentOrbitId(name));
	}

	/**
	 * EDT. {@link #openBuilderFor(String)} for the inventory entry ({@link InventoryMarker}), which is the only
	 * caller that has a place on the game canvas to offer.
	 *
	 * <p>The anchor and the point are IGNORED: the door is the Build tab in the sidebar, not a menu over the
	 * game. They stay in the signature because the client thread works them out at the moment of the click and
	 * cannot be asked again afterwards.
	 */
	public void pickBeamForItem(String itemName, Component anchor, int x, int y) {
		openBuilderFor(itemName);
	}

	/**
	 * EDT. <b>The other one door</b> (contract N2, 2026-09-11): ONE CLICK TAKES EVERYTHING OFF AN ITEM. The
	 * assignment goes from every id behind the name, and so do the library halves only this item wears - a
	 * custom beam or orbit no other item points at ({@link RemoveFlow}). Nothing is asked first: the Items tab
	 * offers the whole thing back for {@value AssignmentsTab#NOTICE_MS} ms instead, which is why this ends
	 * THERE, with "Removed &lt;item&gt;" and the Undo button on its count line.
	 *
	 * <p>Every remove door comes through here: the Items tab's own Remove button, the Build tab's For line, the
	 * inventory's "Remove beam" ({@link InventoryMarker}) and the dev bridge's {@code remove=}. A bench BOUND to
	 * that item lets it go and empties itself on the way ({@link BuilderTab#itemRemoved}) - no
	 * {@link BuilderTab#canLeave()} question, because what it was showing has just been removed on purpose.
	 *
	 * @return false when nothing at all is set on that name: nothing is written and nothing is said
	 */
	public boolean removeBeamFor(String itemName) {
		String name = trimmed(itemName);
		if (name == null) {
			return false;
		}
		// The tab does the removal itself (it owns the flow, the notice and the Undo) and tells the Build tab.
		boolean removed = assignmentsTab.removeFor(name);
		if (removed) {
			selectTab(TAB_ASSIGNMENTS);
		}
		return removed;
	}

	/** EDT. Marks every assigned item called {@code itemName} priority, or takes the mark away. */
	public void setPriorityFor(String itemName, boolean on) {
		String name = trimmed(itemName);
		if (name != null) {
			assignmentsTab.setPriorityFor(name, on);
		}
	}

	/**
	 * EDT. Turns the drop alert of every item called {@code itemName} on or off: the one write behind the Build
	 * tab's bell and the inventory entry. An item with nothing saved gets an alert-only entry.
	 */
	public void setAlertFor(String itemName, boolean on) {
		String name = trimmed(itemName);
		if (name != null) {
			afterAssign(name, assignFlow.applyAlert(name, on) == AssignFlow.Outcome.UNKNOWN_NAME);
		}
	}

	/**
	 * EDT. Gives every item id called {@code itemName} the beam, leaving whatever orbit it has alone, or takes
	 * their beam away with a null {@code beamId}. This is the two-argument call every caller written before
	 * orbits made, and it still means exactly what it meant: the BEAM half. A name the game's item list does not
	 * know is refused out loud; a name chosen before that list is built is remembered and lands by itself (the
	 * row badge says "(pending)" meanwhile).
	 */
	public void assignByName(String itemName, @Nullable String beamId) {
		String name = trimmed(itemName);
		if (name != null) {
			afterAssign(name, assignFlow.applyBeam(name, beamId) == AssignFlow.Outcome.UNKNOWN_NAME);
		}
	}

	/**
	 * EDT. Gives every item id called {@code itemName} BOTH halves at once - the bound bench's "Save for
	 * &lt;item&gt;" ({@link BuilderTab.SaveFor}) and the dev bridge's {@code assign=}. A null half is written as
	 * "none", so an item told to take a beam and no orbit loses the orbit it had: what you see on the bench is
	 * what the item gets, and an EMPTY bench saved for an item clears it (the tab asks first).
	 */
	public void assignByName(String itemName, @Nullable String beamId, @Nullable String orbitId) {
		String name = trimmed(itemName);
		if (name == null) {
			return;
		}
		afterAssign(name, assignFlow.applyBoth(name, beamId, orbitId) == AssignFlow.Outcome.UNKNOWN_NAME);
	}

	/**
	 * EDT. The BEAM half alone for every item id called {@code itemName}; null takes that half away. No door in
	 * the sidebar writes one half any more (the bench writes both), but the dev bridge and the Items tab's Undo
	 * still do.
	 */
	public void assignBeamByName(String itemName, @Nullable String beamId) {
		assignByName(itemName, beamId);
	}

	/** EDT. The ORBIT half alone for every item id called {@code itemName}; null takes that half away. */
	public void assignOrbitByName(String itemName, @Nullable String orbitId) {
		String name = trimmed(itemName);
		if (name != null) {
			afterAssign(name, assignFlow.applyOrbit(name, orbitId) == AssignFlow.Outcome.UNKNOWN_NAME);
		}
	}

	/**
	 * From the plugin's {@code shutDown} (any thread; RuneLite runs shutDown on the EDT). Drops anything waiting
	 * for the item list, removes the preview from the world (queued on the client thread), stops the debounce
	 * and capture pipeline, and detaches from the store. Idempotent.
	 */
	public void stop() {
		stopped = true;
		store.removeListener(storeListener);
		if (SwingUtilities.isEventDispatchThread()) {
			stopTabs();
		} else {
			SwingUtilities.invokeLater(this::stopTabs);
		}
		preview.stop();
	}

	/**
	 * From the plugin's {@code GameStateChanged} handler (client thread). The workbench preview PINS the tile
	 * it stands on to the scene it was picked in, so LOGIN_SCREEN, HOPPING and LOADING drop the pin
	 * ({@link PreviewService#onGameState}); every other state is ignored. Safe before the tabs are laid out
	 * and after {@link #stop()}.
	 */
	public void onGameState(@Nullable GameState state) {
		preview.onGameState(state);
	}

	private void stopTabs() {
		assignFlow.stop();
		builderTab.stop();
		assignmentsTab.stop();
		// Stops the preset pictures' frame timer (and clears the preview, which preview.stop() then finishes).
		presetsTab.onHidden();
	}

	// ---------------------------------------------------------------- Activatable (sidebar shown / hidden)

	@Override public void onActivate() {
		// The store's load may have finished before this panel registered its listener (open() runs before the
		// panel is built), so the sidebar opening is the second moment the warning is judged.
		syncStoreWarning();
		if (activeTab == TAB_BUILD) {
			builderTab.onShown();
		} else if (activeTab == TAB_PRESETS) {
			presetsTab.onShown();
		}
	}

	@Override public void onDeactivate() {
		if (activeTab == TAB_BUILD) {
			builderTab.onHidden();
		} else if (activeTab == TAB_PRESETS) {
			presetsTab.onHidden(); // clears the preview itself
		} else {
			preview.clear();
		}
	}

	// ---------------------------------------------------------------- internals (EDT)

	/** Selects the builder tab; already-selected is not an error (MaterialTabGroup.select returns false). */
	private void showBuilderTab() {
		selectTab(TAB_BUILD);
	}

	/**
	 * The Build tab is being LEFT for another tab: only the preview leaves the world
	 * ({@link BuilderTab#onHidden()}). Nothing on the bench is provisional (proposal addendum I: every layer a
	 * cell turned on is a kept chip), so a tab switch has nothing to drop, and every layer is exactly as it was
	 * when the tab comes back.
	 *
	 * <p>Only a tab SWITCH leaves the tab. Closing the sidebar ({@link #onDeactivate()}) hides the tab that is
	 * still the open one, and the bench is exactly as it was when it comes back.
	 */
	private void leaveBuildTab() {
		builderTab.onHidden();
	}

	private void onTabSelected(int tab) {
		if (tab == activeTab) {
			return;
		}
		// The outgoing tab first: the builder's and the Saved tab's onHidden() both clear the preview
		// themselves, so calling either AFTER the incoming tab's onShown() would take its fresh request down.
		if (activeTab == TAB_BUILD) {
			leaveBuildTab();
		} else if (activeTab == TAB_PRESETS) {
			presetsTab.onHidden();
		} else {
			preview.clear();
		}
		activeTab = tab;
		if (tab == TAB_BUILD) {
			builderTab.onShown();
		} else if (tab == TAB_PRESETS) {
			presetsTab.onShown();
		} else if (tab == TAB_ASSIGNMENTS) {
			assignmentsTab.refresh();
		}
	}

	/** EDT, from the coalesced store listener: one full rebuild per burst of mutations. Does nothing after stop(). */
	private void onStoreChanged() {
		if (stopped) {
			return;
		}
		syncStoreWarning();
		rebuildNameMap();
		presetPictures.invalidate(null); // before the tabs re-read the pictures
		presetsTab.refresh();
		builderTab.refreshSaved();
		assignmentsTab.refresh();
		lookup.refreshBadges();
	}

	/**
	 * EDT. The red line above the tabs (F12) follows {@link BeamStore#isLoaded()}: shown while the store's load
	 * failed (its files cannot be read - the store refuses every write to disk and keeps the edits in memory),
	 * hidden while it loaded. Judged on every store fire and whenever the sidebar opens. A warning, never a
	 * refusal: Save keeps working, and the Build tab's save notice says "this session only".
	 */
	private void syncStoreWarning() {
		boolean warn = !store.isLoaded();
		if (storeWarning.isVisible() != warn) {
			storeWarning.setVisible(warn);
			tabBar.revalidate();
			tabBar.repaint();
		}
	}

	/**
	 * EDT, from the Items tab after a removal landed (N2): a bench BOUND to that item is showing a beam that has
	 * just stopped existing, so it lets the item go and empties itself. Nothing else in the panel needs telling -
	 * the store's own listener refreshes the rows, the saved list and the badges.
	 */
	private void onItemRemoved(String itemName) {
		if (!stopped) {
			builderTab.itemRemoved(itemName);
		}
	}

	/** EDT, from {@link AssignFlow}: the item list finished building and everything waiting for it landed. */
	private void onPendingApplied() {
		if (!stopped) {
			// The writes (if any) refresh everything else through the store listener; this takes the
			// "(pending)" off the badges of names that turned out not to be items at all.
			lookup.refreshBadges();
		}
	}

	/** EDT. "Animate effect pictures" changed (config panel, or the builder's own tick box). */
	private void animatePrefChanged() {
		if (!stopped) {
			builderTab.animateGridChanged();
			presetsTab.animateChanged();
		}
	}

	/** EDT. "Mark items from inventory" changed (config panel, the dev bridge, or the tab's own tick box). */
	private void markPrefChanged() {
		if (!stopped) {
			assignmentsTab.markFromInventoryChanged();
		}
	}

	private void rebuildNameMap() {
		Map<String, Assignment> m = new HashMap<>();
		for (Assignment a : store.assignments()) {
			if (a.itemName != null && !a.itemName.isEmpty()) {
				// A row with a beam or orbit speaks for the name before an alert-only one.
				m.merge(normalize(a.itemName), a, (old, next) -> old.hasEffect() ? old : next);
			}
		}
		byName = Collections.unmodifiableMap(m);
	}

	private static String normalize(String name) {
		return name.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
	}

	/**
	 * The name a write is made under, or null when there is nothing to write: no name at all, or a panel the
	 * plugin has already let go of ({@link #stop()}), which must take no more choices.
	 */
	@Nullable private String trimmed(@Nullable String itemName) {
		if (stopped || itemName == null) {
			return null;
		}
		String name = itemName.trim();
		return name.isEmpty() ? null : name;
	}

	/** What every write ends with: the refusal if the item list has never heard of the name, then the badges. */
	private void afterAssign(String itemName, boolean unknownName) {
		if (unknownName) {
			JOptionPane.showMessageDialog(this, itemName + " is not in the game's item list", "Set beam",
				JOptionPane.WARNING_MESSAGE);
		}
		// The store's listener rebuilds the name map too, but it is COALESCED onto a later pass of the EDT, and
		// a caller that writes and reads back in the same breath - the dev bridge's assign=, which answers with
		// what the item carries now - would be told the item still has nothing. A write made through this panel
		// is therefore visible to currentBeamId / currentOrbitId at once; the listener's later pass repeats it
		// for free (one pass over the assignments) and is what catches every write made anywhere else.
		rebuildNameMap();
		// The store's own change refreshes the badges through the listener, but a PENDING choice writes nothing
		// and still has to show up as "(pending)".
		lookup.refreshBadges();
	}

	/**
	 * The BEAM an item shows now: the choice still waiting for the item list if there is one (that is what its
	 * badge says), otherwise the assignment in the store. This is one of the two halves
	 * {@link #openBuilderFor} loads onto the bound bench, and exactly what the row badge shows.
	 */
	@Nullable String currentBeamId(String itemName) {
		String pending = assignFlow.pendingBeamId(itemName);
		if (pending != null) {
			return pending;
		}
		Assignment a = byName.get(normalize(itemName));
		return a == null ? null : a.beamId;
	}

	/** {@link #currentBeamId} for the other half: the ORBIT the item shows now, pending choice first. */
	@Nullable String currentOrbitId(String itemName) {
		String pending = assignFlow.pendingOrbitId(itemName);
		if (pending != null) {
			return pending;
		}
		Assignment a = byName.get(normalize(itemName));
		return a == null ? null : a.orbitId;
	}

	@Override public void onPreviewImage(BufferedImage image) {
		if (activeTab == TAB_BUILD) {
			builderTab.onPreviewImage(image);
		} else if (activeTab == TAB_PRESETS) {
			presetsTab.onPreviewImage(image); // dropped on any other tab
		}
	}

	@Override public void onPreviewStatus(String status) {
		if (activeTab == TAB_BUILD) {
			builderTab.onPreviewStatus(status);
		} else if (activeTab == TAB_PRESETS) {
			presetsTab.onPreviewStatus(status); // dropped on any other tab
		}
	}

	/**
	 * The workbench's three pictures. Without these overrides the interface default would route the CENTRE slot
	 * to {@link #onPreviewImage(BufferedImage)} and DROP the flanks, so the builder would only ever get one of
	 * its three pictures. The one-picture sink (the Saved tab) still sees the centre alone.
	 */
	@Override public void onPreviewImage(WorkbenchTiles.Slot slot, BufferedImage image) {
		if (activeTab == TAB_BUILD) {
			builderTab.onPreviewImage(slot, image);
		} else if (activeTab == TAB_PRESETS && slot == WorkbenchTiles.Slot.CENTRE) {
			presetsTab.onPreviewImage(image);
		}
	}

	@Override public void onPreviewStatus(WorkbenchTiles.Slot slot, String status) {
		if (activeTab == TAB_BUILD) {
			builderTab.onPreviewStatus(slot, status);
		} else if (activeTab == TAB_PRESETS && slot == WorkbenchTiles.Slot.CENTRE) {
			presetsTab.onPreviewStatus(status);
		}
	}

	// ---------------------------------------------------------------- seams (DevCommands, tests)

	/**
	 * EDT. Selects a tab by index, through the tab group - never {@link #onTabSelected} directly, which is the
	 * group's callback and would leave the row of tabs painted on the wrong one.
	 */
	void selectTab(int tab) {
		if (stopped || tab < 0 || tab >= tabs.length || tabs[tab] == null) {
			return;
		}
		tabGroup.select(tabs[tab]);
	}

	/**
	 * EDT. What a picture of this sidebar is made of, top to bottom: the row of tabs, then the SCROLLED
	 * CONTENT itself rather than the window onto it. {@code DevCommands}'s {@code shot} prints these stacked
	 * into one image.
	 *
	 * <p>Why the content and not this panel: it is a {@code PluginPanel(false)}, so RuneLite puts it in the
	 * sidebar unwrapped and sizes it to the space the sidebar has, and everything a tab shows lives in the
	 * scroll pane below the tabs and is as tall as it likes. Printing this component alone therefore stops
	 * where the visible slice stops - the first live shot of the Build tab came out 242x880, cut through the
	 * middle of the effect grid. The scroll pane's VIEW is the whole of it, at any scroll position.
	 */
	List<Component> shotComponents() {
		return Arrays.asList(tabBar, display);
	}

	/**
	 * EDT. Takes the last removal back (N2) - the Items tab's Undo button, and the dev bridge's
	 * {@code undoremove}: the library halves return under their own ids with their pictures, then every
	 * assignment row as it was.
	 *
	 * @return false when there is nothing to put back (nothing was removed, or its ten seconds are spent)
	 */
	boolean undoRemoveBeam() {
		return !stopped && assignmentsTab.undoRemove();
	}

	/** The item whose removal can still be taken back, or null: the bridge's {@code state.removeUndo}. */
	@Nullable String removeUndoItem() {
		return stopped ? null : assignmentsTab.undoItem();
	}

	/** What that removal took - rows, beam ids, orbit ids - or null while none can be taken back. */
	@Nullable RemoveFlow.Removal pendingRemoval() {
		return stopped ? null : assignmentsTab.pendingRemoval();
	}

	/**
	 * Whether shift + right-clicking an item in the inventory offers "Set beam" - the Items tab's tick box and
	 * RuneLite's own config item, which are one setting. Read by {@code DevCommands}'s {@code state}.
	 */
	boolean markFromInventory() {
		return markPrefs.markFromInventory();
	}

	/** EDT. Flips that setting from outside the tab ({@code DevCommands}'s {@code mark=on|off}); the box follows. */
	void setMarkFromInventory(boolean on) {
		markPrefs.setMarkFromInventory(on);
		markPrefChanged();
	}

	/** True while the red store warning (F12) stands above the tabs. */
	boolean storeWarningShown() {
		return storeWarning.isVisible();
	}

	/**
	 * The builder's "Animate all" tick box, backed by the config item when the plugin has handed one over and
	 * by a field for the life of the client when it has not. The write goes through {@code ConfigManager}, which
	 * posts a {@code ConfigChanged} of its own - the tab has already applied the change, and reading it back is
	 * a no-op, so the round trip is harmless.
	 */
	private final class AnimatePrefs implements BuilderTab.AnimatePref {
		@Override public boolean animateGrid() {
			LootAndBeamConfig c = config;
			return c == null ? animateGridSession : c.animateGrid();
		}

		@Override public void setAnimateGrid(boolean on) {
			animateGridSession = on;
			ConfigManager m = configManager;
			if (m != null) {
				m.setConfiguration(Constants.CONFIG_GROUP, "animateGrid", on);
			}
		}
	}

	/**
	 * "Mark items from inventory", the Items tab's tick box, backed the same way {@link AnimatePrefs}
	 * backs the builder's: the config item when the plugin has handed a {@code ConfigManager} over, and a field
	 * for the life of the client when it has not. The plugin's menu hook reads the CONFIG item directly, so
	 * without a manager the box moves the panel only - which is the unwired build, never the client.
	 */
	private final class MarkPrefs implements AssignmentsTab.MarkPref {
		@Override public boolean markFromInventory() {
			LootAndBeamConfig c = config;
			return c == null ? markFromInventorySession : c.markFromInventory();
		}

		@Override public void setMarkFromInventory(boolean on) {
			markFromInventorySession = on;
			ConfigManager m = configManager;
			if (m != null) {
				m.setConfiguration(Constants.CONFIG_GROUP, "markFromInventory", on);
			}
		}
	}

	/**
	 * The Build tab's For line Remove button (N2): whether the bound item wears anything, and the door that
	 * takes it all off.
	 *
	 * <p>The question is the STORE's, not the badge's (OPEN-ITEMS 1.8): {@link RemoveFlow#remove} matches rows
	 * that are IN {@code store.assignments()}, so a button put on the line for a choice still waiting for the
	 * game's item list (the badge's "(pending)") would stand there and do nothing when pressed - no notice, no
	 * tab switch. Gated on the store it is the same rule as every other remove door: the Items tab draws its
	 * rows from the store, and the inventory entry is gated on {@code store.hasAssignment}. The wait is short
	 * and the button appears the moment the choice lands, because that write fires the store's listener and the
	 * tab re-judges the line on every {@code refreshSaved()}.
	 */
	private final class RemoveDoor implements BuilderTab.RemoveFor {
		@Override public boolean assigned(String itemName) {
			Assignment a = itemName == null || stopped ? null : byName.get(normalize(itemName));
			return a != null && a.hasEffect();
		}

		@Override public void remove(String itemName) {
			removeBeamFor(itemName);
		}
	}

	/** The Build tab's star and bell, on the item the bench is bound to. */
	private final class MarkDoor implements BuilderTab.Marks {
		@Override public boolean canPrioritise(String itemName) {
			Assignment a = byName.get(normalize(itemName));
			return a != null && a.hasEffect();
		}

		@Override public boolean priority(String itemName) {
			Assignment a = byName.get(normalize(itemName));
			return a != null && a.isPriority();
		}

		@Override public boolean alert(String itemName) {
			Boolean waiting = assignFlow.pendingAlert(itemName);
			if (waiting != null) {
				return waiting;
			}
			Assignment a = byName.get(normalize(itemName));
			return a != null && a.isAlert();
		}

		@Override public void setPriority(String itemName, boolean on) {
			setPriorityFor(itemName, on);
			rebuildNameMap();
		}

		@Override public void setAlert(String itemName, boolean on) {
			setAlertFor(itemName, on);
		}
	}

	/**
	 * The row hook: click = the Build tab bound to that item ({@link #openBuilderFor}, which is also what the
	 * row's own "Set beam" button does, F20); badge = the pairing that item has (or is waiting for) and its
	 * colour. The badge names BOTH halves - "Modern beam + Olmlet", or the one name when the item has only that
	 * half - because either can be changed on its own and the row is the only place the player sees the result.
	 *
	 * <p>{@code source} and {@code (x, y)} are where the click landed, which the picker popup used to open
	 * against; the Build tab is in the sidebar and ignores them (M3).
	 */
	private final class RowActions implements ItemRowActions {
		@Override public void onItemClicked(String itemName, Component source, int x, int y) {
			if (itemName != null) {
				openBuilderFor(itemName);
			}
		}

		@Override @Nullable public String badgeText(String itemName) {
			if (itemName == null) {
				return null;
			}
			// A choice made before the item list was built has not been written yet, but it is what the player
			// picked, so it is what the row says - with the wait spelled out. Each half is read the same way, so
			// a beam already stored shows beside an orbit that is still waiting.
			String beamId = currentBeamId(itemName);
			String orbitId = currentOrbitId(itemName);
			if (beamId == null && orbitId == null) {
				return null;
			}
			String name = registry.displayName(beamId, orbitId);
			String label = name != null ? name : AssignmentsTab.UNKNOWN_LABEL;
			return assignFlow.isPending(itemName) ? label + " (pending)" : label;
		}

		@Override public String badgeTip(String itemName, String badge) {
			Assignment a = itemName == null ? null : byName.get(normalize(itemName));
			return a != null && a.isPriority() ? badge + " (priority)" : badge;
		}

		@Override @Nullable public Color badgeColor(String itemName) {
			BeamDefinition d = itemName == null ? null
				: registry.resolve(currentBeamId(itemName), currentOrbitId(itemName));
			if (d == null) {
				return Ui.NEUTRAL_SWATCH;
			}
			for (BeamLayer l : d.layers) {
				if (l != null && l.enabled) {
					Color c = Ui.parseHex(l.color1);
					return c != null ? c : Ui.NEUTRAL_SWATCH;
				}
			}
			return Ui.NEUTRAL_SWATCH;
		}
	}
}
