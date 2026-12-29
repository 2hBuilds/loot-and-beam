/*
 * Copyright (c) 2022, Tom Donohue
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * 1. Redistributions of source code must retain the above copyright notice, this
 *    list of conditions and the following disclaimer.
 *
 * 2. Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
 * DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE
 * FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL
 * DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR
 * SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER
 * CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY,
 * OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE
 * OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 *
 * Forked from the Loot Lookup plugin (https://github.com/donth77/loot-lookup-plugin)
 * as the "lookup" module of Loot and Beam. Full upstream licence text is in
 * LICENSE-loot-lookup.txt alongside this package.
 */
package com.lootandbeam.lookup.views;

import com.lootandbeam.LootAndBeamConfig;
// Loot and Beam (N6): the one index behind the search box - every monster name and every item name.
import com.lootandbeam.identity.SearchIndex;
// Loot and Beam (N6c): one row of an item page's sources table - the other thing this panel can show.
import com.lootandbeam.lookup.osrswiki.DropSource;
import com.lootandbeam.lookup.osrswiki.DropTableSection;
import com.lootandbeam.lookup.osrswiki.WikiItem;
import com.lootandbeam.lookup.osrswiki.WikiScraper;
import com.lootandbeam.lookup.osrswiki.WikiTables;
import com.lootandbeam.lookup.utils.Constants;
import com.lootandbeam.lookup.utils.Util;
import net.runelite.client.ui.ColorScheme;
// Loot and Beam (N6): the small font the notice's heading and its candidate lines are drawn in.
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.PluginPanel;
import net.runelite.client.ui.components.IconTextField;
import net.runelite.client.ui.components.PluginErrorPanel;
import net.runelite.client.util.LinkBrowser;
import net.runelite.client.util.SwingUtil;
import okhttp3.OkHttpClient;

import javax.annotation.Nullable;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.plaf.basic.BasicButtonUI;
import java.awt.*;
import java.awt.event.ActionListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
// Loot and Beam: the request sequence and the scraper seam below, and (N4) the rows a value lookup collects.
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
// Loot and Beam (N5): the names offered under the search box come in as a function of what is typed.
import java.util.function.Function;
// Loot and Beam (N6): the door an exact ITEM name can be sent out of instead of this panel's sources view.
import java.util.function.Consumer;

import static com.lootandbeam.lookup.utils.Icons.*;

public class LookupPanel extends PluginPanel {
    /**
     * Loot and Beam (F17): what the Drops tab says before anything has been looked up. Two short sentences,
     * one per route, because the inventory route (shift + right-click) is invisible until someone is told it
     * is there, and this panel is where a new player lands.
     */
    public static final String EMPTY_STATE =
            "Look up a monster, then Set beam on a drop. Or shift + right-click an item you carry.";

    // Loot and Beam: a JLabel wraps HTML only when it is told how wide it may be. Left alone this sentence
    // reports itself as one 416 px line, is given the ~193 px the error panel has (the 213 px row width less
    // its own 10 px of padding each side), and paints the rest below its own height, where nothing shows it.
    // Swing's CSS reads one px as 1.3 device pixels, so 140 here is about 182 real px - three lines, inside
    // the room, measured 2026-09-09.
    private static final int EMPTY_STATE_WRAP_PX = 140;

    /**
     * Loot and Beam (N4): the sort button is a three-way MENU since the third order was added, so its tool
     * tip names the order the tables are in rather than the one press would give - three states cannot be
     * told from a tool tip that only ever names one of them.
     */
    public static final String SORT_TOOLTIP_PREFIX = "Sort drops: ";

    /** Loot and Beam (N4): what the sort button says while the tables are in {@code option}'s order. */
    public static String sortTooltip(@Nullable SortOption option) {
        return SORT_TOOLTIP_PREFIX + (option == null ? SortOption.DEFAULT : option).label();
    }

    /**
     * Loot and Beam (N6b): how many near misses Enter weighs up when what was typed is not a name in itself.
     * Six, because the panel shows them as clickable lines and a list longer than that is a menu.
     */
    public static final int CANDIDATES = 6;

    /**
     * Loot and Beam (N6b): the line above the results after Enter ran something OTHER than what was typed.
     * It names both, because a page the user did not ask for and cannot see the reason for is worse than no
     * page at all.
     */
    public static String showingBanner(String shown, String typed) {
        return "Showing " + shown + " (you typed " + typed + ")";
    }

    /** Loot and Beam (N6b): what stands over the candidates when Enter fired nothing. */
    public static final String DID_YOU_MEAN = "Did you mean:";

    // Loot and Beam (N6b): the notice's own wrap width, in the same Swing CSS pixels the empty state above
    // uses (about 1.3 device pixels each), so a long "Showing ... (you typed ...)" wraps inside the 213 px
    // column instead of running off the side of a panel that cannot scroll sideways.
    private static final int NOTICE_WRAP_PX = 150;

    // Loot and Beam (N6b): what a candidate line leaves the name, once its padding and the "item" marker are
    // paid for out of the 213 px row.
    private static final int CANDIDATE_NAME_PX = PluginPanel.PANEL_WIDTH - 2 * PluginPanel.BORDER_OFFSET - 46;

    /** The wiki could not be reached and there is no saved copy to show. */
    public static final String WIKI_DOWN = "Can't reach the wiki. Try again in a moment.";

    private static final DateTimeFormatter SAVED_DAY = DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH);

    private WikiTables wiki;
    // The lookup whose tables are on screen, so its second answer keeps the open tab.
    private int paintedSeq;

    private LootAndBeamConfig config;
    private OkHttpClient okHttpClient;
    private TableResultsPanel tablePanel;
    private DropTableSection[] dropTableSections;
    private ViewOption viewOption = ViewOption.LIST;
    // Loot and Beam (N1): the order the rows inside each sub-table are drawn in, and the config value that
    // was last read - so a change made in the config panel can be told apart from a press of the toggle.
    private SortOption sortOption = SortOption.DEFAULT;
    private SortOption configSortOption = SortOption.DEFAULT;

    // Loot and Beam (N5): what the search box offers for the text typed so far (null = no name index behind
    // this panel, and then the box behaves exactly as it did before N5), and the autofill attached to it.
    private final Function<String, List<String>> nameSuggest;
    private SearchSuggestions suggestions;
    // Loot and Beam (N6): the one index behind the box - monsters and items ranked together, monsters first.
    // Null = no index behind this panel (a test, or any caller with no client), and then Enter does exactly
    // what it did before N6 with whatever is typed.
    @Nullable private SearchIndex searchIndex;
    // Loot and Beam (N6b): rule 2's door - what an exact ITEM name does. Unset (the client's own case) it is
    // this panel's own sources view below; a caller that installs one owns the item lookup instead, which is
    // how the tests watch rule 2 without a wiki behind it.
    @Nullable private Consumer<String> itemLookup;

    // Loot and Beam (N6c): the OTHER thing this body can be showing - one item's "what drops this" table,
    // fetched off the item's own wiki page. All three are null while a monster's drop tables are on screen
    // (or nothing is), and `itemSources != null` is what "the panel is in item mode" means everywhere below:
    // the name is what the wiki-link button points at, the table is what a rebuild redraws from, and the
    // panel is the view itself.
    @Nullable private String itemSourceName;
    @Nullable private DropSource.Table itemSources;
    @Nullable private ItemSourcesPanel itemSourcesPanel;
    // True while the PANEL is writing the box's text (a right-click in game, "Lookup Drops"). The autofill
    // answers a keystroke and only a keystroke: a name the plugin filled in is a lookup already happening, and
    // a list of near-misses dropping over the table the user just asked for is noise.
    private boolean fillingSearchField;

    // Loot and Beam (N4): the seam that prices a lookup's rows (null = no client behind this panel, and then
    // every row falls back to the wiki's own price column), and the answer for the lookup on screen.
    private final DropValues dropValues;
    private DropValues.Values values = DropValues.Values.EMPTY;
    // When the sort menu was last dismissed, so the click that closed it does not re-open it (the filter
    // popover's own idiom, TableResultsPanel.toggleFilterMenu).
    private long sortMenuClosedAt = 0L;

    private IconTextField monsterSearchField = new IconTextField();

    // Loot and Beam (N6b): the banner (or the "Did you mean:" heading) and the clickable candidate lines,
    // between the search box and the results. Invisible - and so of no height at all - whenever it is empty.
    private final JPanel noticePanel = new JPanel();
    @Nullable private String noticeText;
    private final List<String> noticeCandidates = new ArrayList<>();

    private final JPanel mainPanel = new JPanel();

    private final JPanel actionsContainer = new JPanel();

    private final JPanel actionsLeft = new JPanel();
    private final JButton collapseBtn = new JButton();

    private final JPanel actionsRight = new JPanel();
    private final JButton percentBtn = new JButton();

    JRadioButton listBtn = new JRadioButton();
    JRadioButton gridBtn = new JRadioButton();
    JToggleButton externalLinkBtn = new JToggleButton();
    private final JButton filterBtn = new JButton();
    private final JPanel filterBtnContainer = new JPanel();
    // Loot and Beam (N1): the sort toggle and its cell on the toolbar.
    private final JButton sortBtn = new JButton();
    private final JPanel sortBtnContainer = new JPanel();
    private final JPanel externalLinkBtnContainer = new JPanel();
    private final JPanel listBtnContainer = new JPanel();
    private final JPanel gridBtnContainer = new JPanel();
    ButtonGroup viewOptionGroup = new ButtonGroup();

    private final PluginErrorPanel errorPanel = new PluginErrorPanel();

    private int targetCombatLevel = 0;
    private int targetMonsterId = -1;

    // Loot and Beam row hook, passed to every table built from here; null = upstream behaviour.
    private ItemRowActions itemRowActions;

    // Loot and Beam: how many lookups have been ASKED for. Bumped by every request and read by every
    // completion, so the answer to the newest question is the only one that reaches the panel.
    private final AtomicInteger requestSeq = new AtomicInteger();

    /**
     * Loot and Beam (N4): with the value seam, the one thing in this panel that touches the game. It is
     * asked once per finished lookup and answers on the EDT; without it (a test, or any caller that has no
     * client) every row shows the wiki's own price column, exactly as the panel did before N4.
     *
     * <p>Loot and Beam (N5): and the name seam - what the search box offers while a monster name is being
     * typed ("vor" -> "Vorkath"). In the plugin it is the client's own NPC definitions
     * ({@code NpcNameIndex.suggest}); without it (a test, or any caller that has no client) no autofill is
     * attached at all and the box behaves exactly as it did before N5.
     *
     * <p>Loot and Beam (hub 2026-09-17): the two shorter constructors are gone - this is the only door, and
     * a caller that wants neither seam passes null for both.
     *
     * @param nameSuggest up to {@link SearchSuggestions#MAX_ROWS} names for the text typed so far, best
     *                    first; asked on the EDT for every keystroke, so it must not touch the game
     */
    public LookupPanel(LootAndBeamConfig config, OkHttpClient okHttpClient, @Nullable DropValues dropValues,
                       @Nullable Function<String, List<String>> nameSuggest) {
        this.dropValues = dropValues;
        this.nameSuggest = nameSuggest;
        this.config = config;
        this.okHttpClient = okHttpClient;
        wiki = new WikiTables(okHttpClient, null, null);

        if (config != null) {
            viewOption = config.viewOption();
            // Loot and Beam (N1): the Drops tab opens on the sort the config asks for, exactly as it opens
            // on the view option above.
            sortOption = configSortOption = sortFromConfig(config);
        }

        // Layout
        setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
        setBackground(ColorScheme.DARK_GRAY_COLOR);

        // Main Panel

        mainPanel.setLayout(new BoxLayout(mainPanel, BoxLayout.Y_AXIS));
        mainPanel.setBackground(ColorScheme.DARK_GRAY_COLOR);

        // Search Field

        buildSearchField();

        // Loot and Beam (N6b): the notice between the box and the results.

        buildNoticePanel();

        // Actions Container

        actionsContainer.setLayout(new BorderLayout());
        actionsContainer.setBackground(ColorScheme.DARKER_GRAY_COLOR);
        actionsContainer.setPreferredSize(new Dimension(0, 29));

        // View Controls

        actionsLeft.setLayout(new BoxLayout(actionsLeft, BoxLayout.X_AXIS));
        actionsLeft.setBackground(ColorScheme.DARKER_GRAY_COLOR);

        actionsRight.setLayout(new BoxLayout(actionsRight, BoxLayout.X_AXIS));
        actionsRight.setBackground(ColorScheme.DARKER_GRAY_COLOR);

        // Collapse Button

        buildButton(collapseBtn, EXPAND_ICON, COLLAPSE_ICON, "Expand All", "Collapse All", evt -> {
            collapseBtn.setSelected(!collapseBtn.isSelected());
            tablePanel.toggleCollapse();
        });

        // Loot and Beam (hub 2026-09-17): List Button, and the row's five hand-rolled controls, built by bare().

        bare(listBtn, LIST_ICON_FADED, "List", false, true);
        listBtn.setRolloverIcon(LIST_ICON_HOVER);
        listBtn.setSelectedIcon(LIST_ICON);
        listBtn.addActionListener(evt -> {
            this.viewOption = ViewOption.LIST;
            refreshMainPanel();
        });
        listBtn.setSelected(viewOption == ViewOption.LIST);
        listBtnContainer.setLayout(new BorderLayout());
        listBtnContainer.setBackground(ColorScheme.DARKER_GRAY_COLOR);
        listBtnContainer.setBorder(new EmptyBorder(0, 0, 0, 0));


        // Grid Button

        bare(gridBtn, GRID_ICON_FADED, "Grid", false, true);
        gridBtn.setRolloverIcon(GRID_ICON_HOVER);
        gridBtn.setSelectedIcon(GRID_ICON);
        gridBtn.addActionListener(evt -> {
            this.viewOption = ViewOption.GRID;
            refreshMainPanel();
        });
        gridBtn.setSelected(viewOption == ViewOption.GRID);
        gridBtnContainer.setLayout(new BorderLayout());
        gridBtnContainer.setBackground(ColorScheme.DARKER_GRAY_COLOR);
        gridBtnContainer.setBorder(new EmptyBorder(0, 0, 0, 0));


        viewOptionGroup.add(listBtn);
        viewOptionGroup.add(gridBtn);

        // Percent Button

        buildButton(percentBtn, PERCENT_ICON_FADED, PERCENT_ICON, "Toggle Rarity Percentage", "Toggle Rarity Percentage", evt -> {
            percentBtn.setSelected(!percentBtn.isSelected());
        });

        // Filter Button

        bare(filterBtn, FILTER_ICON_FADED, "Filter sections", true, false);
        filterBtn.setRolloverIcon(FILTER_ICON_HOVER);
        filterBtn.addActionListener((evt) -> {
            if (tablePanel != null) {
                tablePanel.toggleFilterMenu(filterBtn, this::updateFilterButtonIcon);
            }
        });
        filterBtnContainer.setLayout(new BorderLayout());
        filterBtnContainer.setBackground(ColorScheme.DARKER_GRAY_COLOR);

        // Sort Button

        // Loot and Beam (N1, widened by N4): a click opens a three-line menu - wiki order, dearest first
        // inside each section, or every drop in one list by value - with the current one ticked. It is a
        // menu and not a toggle because there are three orders now, and a toggle cannot say which of three
        // you are in. The icon is lit whenever the tables are not in the wiki's own order. Nothing is
        // fetched for a change: the rows carry the wiki prices and the panel already holds the gp values, so
        // a choice only rebuilds what is on screen.
        // Its icon and its tool tip are updateSortButton's - they say which of the three orders the tables
        // are in - so it is the one control here that is built without either.
        bare(sortBtn, null, null, true, true);
        sortBtn.setSelectedIcon(SORT_PRICE_ICON);
        sortBtn.addActionListener(evt -> toggleSortMenu());
        updateSortButton();
        sortBtnContainer.setLayout(new BorderLayout());
        sortBtnContainer.setBackground(ColorScheme.DARKER_GRAY_COLOR);
        sortBtnContainer.setBorder(new EmptyBorder(0, 0, 0, 0));

        // External Link Button

        bare(externalLinkBtn, EXTERNAL_LINK_ICON, "Wiki", true, false);
        externalLinkBtn.setRolloverIcon(EXTERNAL_LINK_ICON_HOVER);
        externalLinkBtn.addActionListener((evt) -> {
            String wikiUrl = wikiUrl();
            try {
                // Plugin Hub requires LinkBrowser over Desktop#browse. It can still throw
                // IllegalArgumentException on a malformed URL built from user-typed text, which
                // upstream's URL/URI conversion also threw, so keep swallowing it.
                LinkBrowser.browse(wikiUrl);
            } catch (Exception e) {
            }
        });
        externalLinkBtnContainer.setLayout(new BorderLayout());


        // Error Panel - Empty State
        // Loot and Beam (F17): the first thing anyone sees in this plugin, so it names BOTH ways to give an
        // item a beam - the drop row and the inventory - in the words the buttons themselves use ("Set beam").
        errorPanel.setContent(Constants.PLUGIN_NAME,
                "<div style='width: " + EMPTY_STATE_WRAP_PX + "px'>" + EMPTY_STATE + "</div>");


        add(monsterSearchField);
        // Loot and Beam (N6b): above the results and below the box, which is where a line about what was
        // typed belongs. It is its own child of the panel, so a rebuild of the results leaves it standing.
        add(noticePanel);
        add(mainPanel);
        add(errorPanel);

    }


    void rebuildMainPanel() {
        // Loot and Beam (N1): a "Sort drops" changed in the config panel is picked up here, on the next
        // rebuild, and flips the toolbar toggle with it. First of all, before anything is torn down:
        // SwingUtil.fastRemoveAll runs a secondary event loop, so the panel must not be left half-decided
        // while other queued work runs.
        adoptConfigSortOption();

        // Loot and Beam (fixes 2026-09-17), OPEN-ITEMS 1.13: what the table on screen is showing beyond the
        // scraped answer - the groups the filter has hidden, the groups that are folded away - read BEFORE
        // the teardown, and carried only when the new table is the SAME answer drawn again. A new lookup
        // brings a new sections array, so its filter starts clean exactly as it always did.
        final TableResultsPanel.ViewState carried =
                tablePanel != null && tablePanel.sections() == dropTableSections
                        ? TableResultsPanel.ViewState.of(tablePanel) : null;

        remove(errorPanel);
        SwingUtil.fastRemoveAll(mainPanel);
        // Loot and Beam (fixes 2026-09-17), OPEN-ITEMS 1.17: fastRemoveAll runs a SECONDARY EVENT LOOP (one
        // per child it takes down), so anything queued on the EDT - an item lookup's own completion among it
        // - can run in the middle of that teardown. When it does, the panel is in item mode by the time the
        // loop hands control back, and the item view that completion drew has just been taken down again by
        // this very teardown. Carrying on here would clear the answer it landed with and paint the monster's
        // tables over it, and the user would be left looking at the page they navigated away from with no
        // sign that anything was dropped. The answer is on the panel: draw it.
        if (itemSources != null) {
            rebuildItemPanel();
            return;
        }
        // Loot and Beam (N6c): a monster's drop tables and an item's sources are the two things this body can
        // hold, and this is the monster one. Whatever the other left behind went out with the old children.
        clearItemSources();

        int defaultSelectedIndex = getSelectedIndexForCombatLevel(targetCombatLevel);
        tablePanel = new TableResultsPanel(config, okHttpClient, dropTableSections, viewOption, collapseBtn, percentBtn, tablePanel != null ? tablePanel.getSelectedIndex() : defaultSelectedIndex, itemRowActions, sortOption, values, carried);

        // Loot and Beam (N6c): the whole toolbar - every control below acts on a drop table, and there is one.
        buildToolbar(false);

        // A rebuild run inside the teardown above (the wiki answering over a saved copy) has drawn already.
        mainPanel.removeAll();
        mainPanel.add(Box.createRigidArea(new Dimension(0, 10)));
        mainPanel.add(actionsContainer);
        mainPanel.add(Box.createRigidArea(new Dimension(0, 10)));

        mainPanel.add(tablePanel);

        mainPanel.revalidate();
        mainPanel.repaint();
    }

    /**
     * Loot and Beam (N6c): the row of controls over the results, in the shape the results under it can use.
     *
     * <p>Over a DROP TABLE it is the toolbar as it always was - collapse, list / grid, filter, sort, the
     * percent toggle, the wiki link. Over an ITEM's sources the first five are drop-table controls with
     * nothing to act on (no sections to collapse or filter, no grid of pictures, and the order is the wiki's
     * own rarity order), so they are left off and the two that still mean something stay: the percent toggle,
     * which a source row's rarity obeys exactly as a drop row's does, and the wiki link, which in that mode
     * points at the item's own page.
     *
     * <p>It always builds the row from nothing - {@code SwingUtil.fastRemoveAll} recurses, so every rebuild
     * empties these containers first - which is what keeps the two shapes from mixing.
     */
    private void buildToolbar(boolean itemMode) {
        actionsLeft.removeAll();
        actionsRight.removeAll();
        if (!itemMode) {
            actionsLeft.add(Box.createRigidArea(new Dimension(5, 0)));
            actionsLeft.add(collapseBtn);

            listBtnContainer.add(listBtn, BorderLayout.CENTER);
            actionsRight.add(listBtnContainer);
            actionsRight.add(Box.createRigidArea(new Dimension(6, 0)));
            gridBtnContainer.add(gridBtn, BorderLayout.CENTER);
            actionsRight.add(gridBtnContainer);
            actionsRight.add(Box.createRigidArea(new Dimension(6, 0)));
            filterBtnContainer.add(filterBtn, BorderLayout.CENTER);
            actionsRight.add(filterBtnContainer);
            updateFilterButtonIcon();
            // Loot and Beam (N1): the sort toggle stands with the filter - both change what the tables show.
            actionsRight.add(Box.createRigidArea(new Dimension(6, 0)));
            sortBtnContainer.add(sortBtn, BorderLayout.CENTER);
            actionsRight.add(sortBtnContainer);
        }
        if (config != null & config.showRarity()) actionsRight.add(percentBtn);
        externalLinkBtnContainer.add(externalLinkBtn, BorderLayout.CENTER);
        actionsRight.add(externalLinkBtnContainer);

        actionsContainer.add(actionsLeft, BorderLayout.WEST);
        actionsContainer.add(actionsRight, BorderLayout.EAST);
    }

    /**
     * Loot and Beam (N6c): the body while an ITEM is what was looked up - the item-mode toolbar over
     * {@link ItemSourcesPanel}, built from the answer this panel is holding. Nothing is fetched here: a
     * rebuild (the percent column coming and going with the config item, a sort set from the dev bridge) is
     * the same answer drawn again. EDT.
     */
    private void rebuildItemPanel() {
        if (itemSources == null) {
            return;
        }
        remove(errorPanel);
        SwingUtil.fastRemoveAll(mainPanel);
        // Loot and Beam (fixes 2026-09-17), OPEN-ITEMS 1.17: the same hazard the other way round. A MONSTER
        // answer landing inside the teardown's own event loop takes the item view down (onDropsCompleted
        // clears it) and draws its tables, and this method would then paint an empty sources view over them.
        if (itemSources == null) {
            if (dropTableSections != null && dropTableSections.length > 0) {
                rebuildMainPanel();
            } else {
                // Nothing to show either way: the empty state, rather than a blank panel with no error card.
                resetMainPanel();
            }
            return;
        }

        // The old view's listener on the shared percent button went with removeNotify, which fastRemoveAll
        // calls on every child it takes out - see ItemSourcesPanel#removeNotify.
        itemSourcesPanel = new ItemSourcesPanel(itemSourceName, itemSources, config, okHttpClient, percentBtn,
                itemRowActions, this::onSourceClicked);

        buildToolbar(true);

        // A rebuild run inside the teardown above (the wiki answering over a saved copy) has drawn already.
        mainPanel.removeAll();
        mainPanel.add(Box.createRigidArea(new Dimension(0, 10)));
        mainPanel.add(actionsContainer);
        mainPanel.add(Box.createRigidArea(new Dimension(0, 10)));

        mainPanel.add(itemSourcesPanel);

        mainPanel.revalidate();
        mainPanel.repaint();
    }

    void resetMainPanel() {
        SwingUtil.fastRemoveAll(mainPanel);
        mainPanel.revalidate();
        mainPanel.repaint();
        add(errorPanel);
    }

    void buildSearchField() {
        monsterSearchField.setIcon(IconTextField.Icon.SEARCH);
        monsterSearchField.setPreferredSize(new Dimension(PluginPanel.PANEL_WIDTH - 20, 30));
        monsterSearchField.setBackground(ColorScheme.DARKER_GRAY_COLOR);
        monsterSearchField.setHoverBackgroundColor(ColorScheme.DARK_GRAY_HOVER_COLOR);
        monsterSearchField.setMinimumSize(new Dimension(0, 30));

        // Loot and Beam (N6b): every way into a lookup goes through search(), which is where the Enter rules
        // live - the exact name, the item, the near miss it offers rather than guesses at, and the blank text
        // that does nothing at all.
        monsterSearchField.addActionListener(
                evt -> {
                    search(monsterSearchField.getText());
                });
        monsterSearchField.addMouseListener(
                new MouseAdapter() {
                    @Override public void mouseClicked(MouseEvent evt) {
                        search(monsterSearchField.getText());
                    }
                });
        monsterSearchField.addClearListener(
                () -> {
                    reset();
                });

        // Loot and Beam (N5): autofill under the box - "vor" offers "Vorkath". Taking a line does exactly what
        // pressing Enter on a typed name does, through the same method with the same F10 guard, so a pick is one
        // lookup and not two: SearchSuggestions consumes the Enter it acts on, and the action listener above
        // never sees it. With nothing highlighted the Enter is left alone and that listener runs, as today.
        if (nameSuggest != null) {
            attachSuggestions();
        }
    }

    /**
     * Loot and Beam (N6): the autofill, wired once. A picked line goes through {@link #search} like anything
     * else typed into the box - the popup offers item names too now, and picking one must reach the item's
     * sources and not a monster lookup of its name. The marker seam is this panel's own index, so the lines
     * are marked from the same answer they were ranked by.
     */
    private void attachSuggestions() {
        suggestions = SearchSuggestions.attach(monsterSearchField, this::offer, this::search, this::isItemLine);
    }

    /** Loot and Beam (N6b): the notice's frame; it holds nothing and shows nothing until something is said. */
    private void buildNoticePanel() {
        noticePanel.setLayout(new BoxLayout(noticePanel, BoxLayout.Y_AXIS));
        noticePanel.setBackground(ColorScheme.DARK_GRAY_COLOR);
        noticePanel.setBorder(new EmptyBorder(8, 0, 0, 0));
        // Its own alignment is left as the default its siblings have: a BoxLayout with children of DIFFERENT
        // alignments lines them up against each other rather than against the panel, and this one hangs
        // between the search box and the results. Inside it, everything is left-aligned.
        noticePanel.setVisible(false);
    }

    /**
     * Loot and Beam (N5): what the autofill is told for the text in the box - the name seam's answer, except
     * while the PANEL is the one writing that text ({@link #lookupMonsterDrops}, the right-click in game),
     * when it is nothing at all and the list closes. The seam itself is asked for {@link #suggest} either way:
     * that is a question about the index, not about the box.
     */
    private List<String> offer(String typed) {
        return fillingSearchField ? Collections.emptyList() : names(typed);
    }

    /**
     * Loot and Beam (N6): what the box offers for this text - the whole index when one is installed (monsters
     * and items, monsters first, near misses after the exact ones), and the N5 name seam when one is not.
     * Never null, and it touches nothing of the game. EDT.
     */
    private List<String> names(String typed) {
        if (searchIndex != null) {
            return searchIndex.suggestNames(typed, SearchSuggestions.MAX_ROWS);
        }
        return nameSuggest == null ? Collections.emptyList() : nameSuggest.apply(typed);
    }

    /** Loot and Beam (N6): true for an offered line the popup marks as an item. EDT. */
    private boolean isItemLine(String name) {
        return searchIndex != null && searchIndex.kindOf(name) == SearchIndex.Kind.ITEM;
    }

    /**
     * Loot and Beam (N6): installs the one index the box searches - every monster name and every item name -
     * and, if the panel was built without the N5 name seam, attaches the autofill to it. Null takes the index
     * away again (the autofill, once attached, stays and simply has nothing to offer). EDT.
     *
     * <p>It is a setter and not a constructor argument because the plugin builds this panel before the index
     * has anything in it, exactly as it installs {@link #setItemRowActions the row hook} after the fact.
     */
    public void setSearchIndex(@Nullable SearchIndex searchIndex) {
        this.searchIndex = searchIndex;
        if (searchIndex != null && suggestions == null) {
            attachSuggestions();
        }
    }

    /**
     * Loot and Beam (N6b/N6c): rule 2's door - what an exact ITEM name does. Unset, which is the client's own
     * case, it is this panel's own sources view ({@link #searchForItemName}); a door installed here owns the
     * item lookup instead and nothing is fetched, which is how the tests watch rule 2 with no wiki behind
     * them. Called on the EDT with the catalogue's own spelling of the name. EDT.
     */
    public void setItemLookup(@Nullable Consumer<String> itemLookup) {
        this.itemLookup = itemLookup;
    }

    /** Installs the look-ups that keep saved copies. EDT. */
    public void setWikiTables(WikiTables wiki) {
        this.wiki = wiki;
    }

    /**
     * Loot and Beam (N5): the autofill attached to the search box, or null when this panel was built with no
     * name seam behind it (every test but N5's, and any caller with no client). Read-only - nothing outside
     * {@link SearchSuggestions} itself opens, fills or closes it. EDT.
     */
    @Nullable public SearchSuggestions suggestions() {
        return suggestions;
    }

    /**
     * Loot and Beam (N5): what the search box would offer for this text - the dev bridge's {@code suggest=}
     * reads the live index through here, so a script sees the same names the popup shows. Empty while the
     * index is still building, for fewer than two typed characters (the index's own floor), and for a panel
     * with no name seam. Never null. EDT.
     *
     * <p>The two rules that are the POPUP's and not the index's are not applied here: a blank line is dropped
     * and the list is capped, but a single match that is already typed in full is still answered - the popup
     * hides that one because a one-line popup repeating the box is noise, while a script asking after an exact
     * name wants to be told the index holds it.
     */
    public List<String> suggest(@Nullable String typed) {
        if (typed == null) {
            return Collections.emptyList();
        }
        final List<String> found = names(typed);
        if (found == null) {
            return Collections.emptyList();
        }
        final List<String> lines = new ArrayList<>(Math.min(found.size(), SearchSuggestions.MAX_ROWS));
        for (String name : found) {
            if (name == null || name.trim().isEmpty()) {
                continue;
            }
            lines.add(name);
            if (lines.size() == SearchSuggestions.MAX_ROWS) {
                break;
            }
        }
        return Collections.unmodifiableList(lines);
    }

    /**
     * Loot and Beam (N6): the same answer with its reasons - which catalogue each name came from, which tier
     * put it there and how many edits away it is - for the dev bridge's richer {@code suggest=}. Empty for a
     * panel with no index behind it. Never null. EDT.
     */
    public List<SearchIndex.Entry> suggestEntries(@Nullable String typed) {
        if (searchIndex == null || typed == null) {
            return Collections.emptyList();
        }
        return searchIndex.suggest(typed, SearchSuggestions.MAX_ROWS);
    }

    /**
     * Loot and Beam (hub 2026-09-17): what the hand-rolled toolbar controls are made of - the list and grid
     * toggles, the filter, the sort and the wiki link, which is every button here that {@link #buildButton}
     * does not build (those two carry a modal tool tip and a selected icon instead).
     *
     * <p>The order is the part that matters and it is kept exactly: {@code removeButtonDecorations} first,
     * then the panel's own background, THEN the plain button UI, and the tight box last of all.
     * {@code setUI(BasicButtonUI)} re-installs the look and feel's own button border over the margin
     * {@code SwingUtil.removeButtonDecorations} cleared, which is worth tens of px per button, and a seventh
     * control on a 213 px row cannot pay that: the buttons that take it back do so after the UI is in, and
     * the sort button is the width of its icon because of those two lines.
     *
     * @param icon   the button's icon, or null for one whose icon says which state it is in and is set below
     * @param tip    its tool tip, or null for the same reason - on a button this fresh both are no-ops
     * @param ownUI  install the plain button UI over the look and feel's own
     * @param tight  pull the box in to the icon: no margin, no border
     */
    private static void bare(AbstractButton btn, Icon icon, String tip, boolean ownUI, boolean tight) {
        SwingUtil.removeButtonDecorations(btn);
        btn.setBackground(ColorScheme.DARKER_GRAY_COLOR);
        if (ownUI) {
            btn.setUI(new BasicButtonUI());
        }
        if (tight) {
            btn.setMargin(new Insets(0, 0, 0, 0));
            btn.setBorder(new EmptyBorder(0, 0, 0, 0));
        }
        btn.setIcon(icon);
        btn.setToolTipText(tip);
        Util.showHandCursorOnHover(btn);
    }

    void buildButton(JButton btn, ImageIcon icon, ImageIcon selectedIcon, String on, String off, ActionListener listener) {
        SwingUtil.removeButtonDecorations(btn);
        btn.setIcon(icon);
        btn.setSelectedIcon(selectedIcon);
        btn.setBackground(ColorScheme.DARKER_GRAY_COLOR);
        btn.setUI(new BasicButtonUI());

        SwingUtil.addModalTooltip(btn, on, off);
        Util.showHandCursorOnHover(btn);
        btn.addActionListener(listener);
    }

    /**
     * Swap the filter toolbar icon between its active and inactive states
     * based on whether the current table panel has any hidden sections.
     * Called when the filter popover toggles an entry and when the table
     * panel is rebuilt.
     */
    void updateFilterButtonIcon() {
        boolean active = tablePanel != null && tablePanel.hasActiveFilter();
        filterBtn.setIcon(active ? FILTER_ICON : FILTER_ICON_FADED);
    }

    /**
     * Loot and Beam (N1): the order the rows inside each sub-table are drawn in right now. EDT.
     */
    public SortOption getSortOption() {
        return sortOption;
    }

    /**
     * Loot and Beam (N1): switches the sort as a line of the toolbar's sort menu does - the button follows
     * the new state (icon and tooltip), and the tables on screen are rebuilt in the new order. Nothing is
     * fetched and nothing is looked up again: the rows carry the wiki prices and the panel already holds
     * whatever gp values the client answered with. EDT.
     *
     * <p>It does NOT write the config item: {@code dropSort} is what the tab OPENS with, the way
     * {@code defaultViewOption} is, and the toolbar is how this lookup is read.
     */
    public void setSortOption(@Nullable SortOption sort) {
        this.sortOption = sort == null ? SortOption.DEFAULT : sort;
        updateSortButton();
        refreshMainPanel();
    }

    /**
     * Loot and Beam (N4): the sort button reads the state it is in - lit for either of the two sorted orders,
     * faded for the wiki's own, with the current order named in its tool tip.
     */
    private void updateSortButton() {
        final boolean sorted = sortOption != SortOption.DEFAULT;
        sortBtn.setIcon(sorted ? SORT_PRICE_ICON : SORT_PRICE_ICON_FADED);
        sortBtn.setSelected(sorted);
        sortBtn.setToolTipText(sortTooltip(sortOption));
    }

    /**
     * Opens the sort menu, unless this very click is the one that dismissed it - Swing hides a popup before
     * it fires the button's action listener, so without the timestamp the button could never close its own
     * menu. The filter button beside it works exactly this way.
     */
    private void toggleSortMenu() {
        if (System.currentTimeMillis() - sortMenuClosedAt < 250) {
            return;
        }
        final JPopupMenu menu = buildSortMenu();
        menu.show(sortBtn, 0, sortBtn.getHeight());
    }

    /**
     * Loot and Beam (N4): the three orders as a menu of radio lines, the current one ticked. Built apart from
     * showing it so a test can read and press the lines without a popup window on whoever is running the
     * tests (and so {@link #toggleSortMenu()} stays one statement). EDT.
     */
    public JPopupMenu buildSortMenu() {
        final JPopupMenu menu = new JPopupMenu();
        menu.setBackground(ColorScheme.DARKER_GRAY_COLOR);
        // Loot and Beam (hub 2026-09-17): the filter popover's own listener - one menu-closing rule for the
        // two menus on this toolbar (TableResultsPanel.closedAt).
        menu.addPopupMenuListener(TableResultsPanel.closedAt(at -> sortMenuClosedAt = at));

        final ButtonGroup group = new ButtonGroup();
        for (SortOption option : SortOption.values()) {
            final JRadioButtonMenuItem item = new JRadioButtonMenuItem(option.label(), option == sortOption);
            item.setBackground(ColorScheme.DARKER_GRAY_COLOR);
            item.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
            item.addActionListener(evt -> setSortOption(option));
            group.add(item);
            menu.add(item);
        }
        return menu;
    }

    /**
     * Loot and Beam (N4): asks the value seam what every row of the lookup {@code seq} is worth. One hop to
     * the client thread for the whole answer; the panel is not held up by it - the tables are already on
     * screen with the wiki's prices when this is called, and {@link #onValuesResolved} replaces them.
     *
     * <p>Nothing is asked while the panel is showing HIGH ALCH prices: that column is the wiki's own and N4
     * did not touch it.
     */
    private void requestValues(int seq) {
        if (dropValues == null || dropTableSections == null || dropTableSections.length == 0) {
            return;
        }
        if (config != null && config.priceType() == PriceType.HA) {
            return;
        }
        final List<WikiItem> rows = new ArrayList<>();
        for (DropTableSection section : dropTableSections) {
            // Every section, not only the one on screen: the tab strip switches sections without a lookup,
            // and one hop for the page is cheaper than one per tab.
            if (section == null || section.getTable() == null) {
                continue;
            }
            for (Map.Entry<String, WikiItem[]> entry : section.getTable().entrySet()) {
                if (entry.getValue() == null) {
                    continue;
                }
                for (WikiItem row : entry.getValue()) {
                    if (row != null) {
                        rows.add(row);
                    }
                }
            }
        }
        if (rows.isEmpty()) {
            return;
        }
        dropValues.resolve(seq, rows, this::onValuesResolved);
    }

    /**
     * The value seam's answer, on the EDT (contract N4). Dropped when a newer lookup has been asked for -
     * the extra hop must not let an old page's values land on a new page's rows, which is F10's rule
     * carried through the new seam.
     *
     * <p>In wiki order the rows are re-labelled in place, because a rebuild would download every drop's
     * picture a second time. The two sorted orders ARE the values, so those rebuild.
     */
    private void onValuesResolved(int seq, DropValues.Values values) {
        if (seq != requestSeq.get()) {
            return;
        }
        this.values = values == null ? DropValues.Values.EMPTY : values;
        if (sortOption == SortOption.DEFAULT) {
            if (tablePanel != null) {
                tablePanel.refreshValues(this.values);
            }
            return;
        }
        refreshMainPanel();
    }

    /** The sort the config asks for; never null, because an unset or unreadable value is upstream's order. */
    private static SortOption sortFromConfig(LootAndBeamConfig config) {
        SortOption fromConfig = config == null ? null : config.dropSort();
        return fromConfig == null ? SortOption.DEFAULT : fromConfig;
    }

    /**
     * Loot and Beam (N1): follows a change of "Sort drops" made in the config panel, without undoing a choice
     * made on the toolbar. The config value is remembered as it was last read, so only a CHANGE of it moves
     * the panel: pressing the toggle leaves that memory alone, and every later rebuild - a filter, a view
     * switch, a new lookup - keeps the sort the user pressed.
     *
     * <p>{@code LootAndBeamPlugin.onConfigChanged} lists {@code dropSort} with the other forked keys and answers
     * it with {@link #refreshMainPanel()}, so in the client the rebuild is the one the config change itself
     * causes and the toggle flips at once. This method is also what makes a change made while the panel was
     * never rebuilt (or while the plugin is driven without that handler, as in a test) land on the next one.
     */
    private void adoptConfigSortOption() {
        SortOption fromConfig = sortFromConfig(config);
        if (fromConfig == configSortOption) {
            return;
        }
        configSortOption = fromConfig;
        sortOption = fromConfig;
        updateSortButton();
    }

    int getSelectedIndexForCombatLevel(int combatLevel) {
        if (combatLevel > 0) {
            for (int i = 0; i < dropTableSections.length; i++) {
                DropTableSection section = dropTableSections[i];
                String headerTextLower = section.getHeader().toLowerCase();
                if (headerTextLower.contains(String.valueOf(combatLevel))) {
                    return i;
                }

                try {
                    String[] headerTextTokens = headerTextLower.split("\\s+");
                    for (String token : headerTextTokens) {
                        if (token.contains("–")) {
                            String[] rangeTokens = token.split("–");
                            if (rangeTokens.length > 1 && rangeTokens[0].matches("\\d+") && rangeTokens[1].matches("\\d+")) {
                                int rangeLow = Integer.parseInt(rangeTokens[0]);
                                int rangeHigh = Integer.parseInt(rangeTokens[1]);

                                if (combatLevel >= rangeLow && combatLevel <= rangeHigh) {
                                    return i;
                                }
                            }
                        }
                    }
                } catch (Exception e) {}
            }
        }
        return 0;
    }


    /**
     * Loot and Beam (N6b): what Enter does with the text in the box, and the one door every other way in
     * goes through - a click on the box, a line taken from the autofill, a candidate clicked below the box.
     * The text is TRIMMED first, and then, in this order:
     *
     * <ol>
     * <li>a blank or whitespace-only text does NOTHING AT ALL. It used to pass the fork's {@code isEmpty()}
     * guard, lock the box, and reach {@code WikiScraper.sanitizeName}, whose {@code substring(0, 1)} threw on
     * the EDT and left the box disabled and spinning with no clear (x) to escape by (OPEN-ITEMS 1.5);</li>
     * <li>an exact MONSTER name (case-insensitive) is looked up exactly as it always was;</li>
     * <li>otherwise an exact ITEM name goes to that item's sources ({@link #searchForItemName}, N6c);</li>
     * <li>otherwise the index is asked for up to {@value #CANDIDATES} candidates. A clear winner - inside the
     * edit budget for what was typed, and either alone or two whole edits ahead of the next candidate of its
     * own kind - is RUN, with {@link #showingBanner a line above the results} naming both it and what was
     * typed, and the rest of the candidates under it as clickable names. Anything less clear fires nothing:
     * the candidates are offered under "{@value #DID_YOU_MEAN}" and the box keeps the typed text;</li>
     * <li>no candidate at all leaves the fork's own not-found path exactly as it was.</li>
     * </ol>
     *
     * <p>An index that is still building (the walk finishes a few seconds after login) holds no name and is
     * near no name, so every text goes down rule 4 - which is to say the box behaves exactly as it did before
     * this wave until the catalogues arrive, and then starts helping.
     *
     * <p>The answer says what happened, for the dev bridge's {@code search=} and for the tests; the panel has
     * already done all of it by the time it is handed back. EDT.
     */
    public SearchOutcome search(@Nullable String typed) {
        final String text = typed == null ? "" : typed.trim();
        if (text.isEmpty()) {
            return SearchOutcome.nothing(text);
        }
        if (searchIndex == null) {
            // No index behind this panel: the box does what it did before N6 with whatever is typed.
            searchForMonsterName(text, 0, -1);
            return SearchOutcome.ran(text, text, SearchIndex.Kind.NPC, null, Collections.emptyList());
        }
        final SearchIndex.Entry exact = searchIndex.exact(text);
        if (exact != null) {
            // Rules 1 and 2. A name in both catalogues is a monster, which is exact()'s own rule.
            run(exact);
            return SearchOutcome.ran(text, exact.name(), exact.kind(), null, Collections.emptyList());
        }
        final List<SearchIndex.Entry> candidates = searchIndex.suggest(text, CANDIDATES);
        if (candidates.isEmpty()) {
            // Rule 4: nothing to offer, so the fork's own path answers - and its error icon says so.
            searchForMonsterName(text, 0, -1);
            return SearchOutcome.ran(text, text, SearchIndex.Kind.NPC, null, Collections.emptyList());
        }
        final SearchIndex.Entry best = candidates.get(0);
        if (isClearWinner(text, candidates)) {
            run(best);
            final List<SearchIndex.Entry> others = candidates.subList(1, candidates.size());
            final String banner = showingBanner(best.name(), text);
            showNotice(banner, others);
            return SearchOutcome.ran(text, best.name(), best.kind(), banner, others);
        }
        showNotice(DID_YOU_MEAN, candidates);
        return SearchOutcome.offered(text, candidates);
    }

    /**
     * Loot and Beam (N6b): whether the best candidate is clear enough to RUN rather than merely offer - the
     * typo is inside the budget its length buys, and it either stands alone or leads by two whole edits.
     *
     * <p>"Leads" is read against the next candidate OF ITS OWN KIND. A candidate of the other kind is not a
     * rival: this box puts monsters above items by law, so "Vorkath" beside "Vorkath's head" is a decided
     * question and not a coin toss - and the banner names the runner-up as a clickable line anyway, which is
     * what the banner is for.
     */
    private static boolean isClearWinner(String typed, List<SearchIndex.Entry> candidates) {
        final SearchIndex.Entry best = candidates.get(0);
        if (best.distance() > SearchIndex.budgetFor(typed)) {
            return false;
        }
        for (int i = 1; i < candidates.size(); i++) {
            final SearchIndex.Entry other = candidates.get(i);
            if (other.kind() == best.kind()) {
                return other.distance() - best.distance() >= 2;
            }
        }
        return true;
    }

    /**
     * Loot and Beam (N6b): looks up one candidate by its kind, with the catalogue's own spelling of it in the
     * box - so the wiki link beside the results points at the page on screen, and "vorkath" typed in lower
     * case leaves "Vorkath" behind it.
     */
    private void run(SearchIndex.Entry entry) {
        fillSearchField(entry.name());
        if (entry.kind() == SearchIndex.Kind.ITEM) {
            searchForItemName(entry.name());
        } else {
            searchForMonsterName(entry.name(), 0, -1);
        }
    }

    /**
     * Loot and Beam (N6b/N6c): an item's drop sources - the lookup run backwards, "what drops this".
     *
     * <p>It is one wiki page fetched the way a monster's is ({@code WikiTables#sources}, the
     * injected client, the plugin's own User-Agent) and shown as {@link ItemSourcesPanel} where the drop
     * tables would stand. The F10 rule covers it exactly as it covers a monster lookup: the request sequence
     * moves FIRST, so a monster lookup still in flight is abandoned rather than painting its tables over the
     * item the user asked for, and an answer a newer question has overtaken is dropped when it lands.
     *
     * <p>With a door installed by {@link #setItemLookup} that door owns the item instead and nothing is
     * fetched here - the tests watch rule 2 that way, with no wiki behind them. EDT.
     */
    void searchForItemName(String itemName) {
        final String name = itemName == null ? "" : itemName.trim();
        if (name.isEmpty()) {
            return;
        }
        clearNotice();
        // Before anything else, and whichever door this goes out of: moving the sequence is what abandons a
        // monster lookup still in flight, so its answer is dropped rather than painted over this one.
        final int seq = requestSeq.incrementAndGet();

        if (itemLookup != null) {
            monsterSearchField.setIcon(IconTextField.Icon.SEARCH);
            monsterSearchField.setEditable(true);
            itemLookup.accept(name);
            return;
        }

        monsterSearchField.setEditable(false);
        monsterSearchField.setIcon(IconTextField.Icon.LOADING_DARKER);

        final CompletableFuture<DropSource.Table> answer;
        try {
            answer = fetchSources(name);
        } catch (RuntimeException e) {
            // A panel with no client behind it (or a URL the request builder refuses) must not leave the box
            // disabled and spinning: the fork's own rule, and the failure ends as a page with no sources.
            onSourcesCompleted(seq, name, null, e);
            showNotice(WIKI_DOWN, Collections.emptyList());
            return;
        }
        await(seq, savedSources(name), answer, (table, ex) -> {
            onSourcesCompleted(seq, name, table, ex);
            if (WikiTables.isEmpty(table)) {
                dropsUnderItemName(seq, name);
            }
        });
    }

    /** Nothing drops this item, but its page may list drops of its own: "Oak tree" is an item in the game too. */
    private void dropsUnderItemName(int seq, String name) {
        await(seq, savedDrops(name, -1), fetchDrops(name, -1), (sections, ex) -> {
            if (!WikiTables.isEmpty(sections)) {
                targetCombatLevel = 0;
                targetMonsterId = -1;
                onDropsCompleted(seq, sections, null, 0);
            }
        });
    }

    /**
     * Loot and Beam (N6c): the one call into the scraper for an item, behind a method for the reason
     * {@link #fetchDrops} is - a test hands the panel a future it completes itself, with no network.
     */
    protected CompletableFuture<DropSource.Table> fetchSources(String itemName) {
        return wiki.sources(itemName);
    }

    protected CompletableFuture<WikiTables.Copy<DropSource.Table>> savedSources(String itemName) {
        return wiki.savedSources(itemName);
    }

    /**
     * Loot and Beam (N6c): what a finished item lookup does to the panel - the same shape as
     * {@link #onDropsCompleted}, on the EDT, and only for the lookup asked for last.
     *
     * <p>An item nothing drops is NOT an error: the view says "No sources" over the item's own picture and
     * the box comes back with its search icon, because the page was found and read. Only a request that
     * failed outright leaves the error icon behind.
     */
    private void onSourcesCompleted(int seq, String itemName, @Nullable DropSource.Table table,
                                    @Nullable Throwable ex) {
        if (seq != requestSeq.get()) {
            // A newer lookup was asked for while this one was in flight: that one owns the search box now.
            return;
        }

        // The monster half of the panel is not what is on screen any more, and the last lookup's values are
        // keyed by ITS rows: a stale table left standing here would be rebuilt by the next config change.
        this.dropTableSections = new DropTableSection[0];
        this.values = DropValues.Values.EMPTY;
        this.tablePanel = null;

        this.itemSourceName = itemName;
        this.itemSources = ex != null || table == null ? DropSource.Table.EMPTY : table;

        monsterSearchField.setIcon(ex != null ? IconTextField.Icon.ERROR : IconTextField.Icon.SEARCH);
        monsterSearchField.setEditable(true);
        rebuildItemPanel();
    }

    /**
     * Loot and Beam (N6c): a click on a source row - the monster lookup for that source, with the row's own
     * combat level as the tab hint the lookup already takes. An item's page and a monster's page are one
     * click apart in either direction. EDT.
     */
    private void onSourceClicked(String sourceName, int combatLevel) {
        final String name = sourceName == null ? "" : sourceName.trim();
        if (name.isEmpty()) {
            return;
        }
        // The name goes into the box as well, so the wiki link and the next Enter mean the page on screen.
        fillSearchField(name);
        searchForMonsterName(name, combatLevel, -1);
    }

    /**
     * Loot and Beam (N6c): the page the wiki button opens, which follows what the panel is SHOWING - the
     * ITEM's own page while its sources are up, and the monster's page (at the section on screen) otherwise.
     * {@code tablePanel} is null until the first drop table is built and again while an item is showing, and
     * asking for no section is the fork's own default of "#Drops".
     *
     * <p>Apart from the listener so a test can read the URL without a browser opening on whoever is running
     * the tests - public for the reason {@link #buildSortMenu} is, that those tests live in the package next
     * door ({@code com.lootandbeam.lookup}). EDT.
     */
    public String wikiUrl() {
        if (itemSourceName != null) {
            return WikiScraper.getItemWikiUrl(itemSourceName);
        }
        return WikiScraper.getWikiUrlForDrops(monsterSearchField.getText(),
                tablePanel == null ? null : tablePanel.getSelectedHeader(), targetMonsterId);
    }

    /**
     * Loot and Beam (N6c): the sources view on screen, or null while the panel is showing a monster's drop
     * tables (or nothing at all). The dev bridge's {@code state.itemSources} reads it. EDT.
     */
    @Nullable public ItemSourcesPanel itemSources() {
        return itemSourcesPanel;
    }

    /** Loot and Beam (N6c): the panel is no longer showing an item. The widgets go with their container. */
    private void clearItemSources() {
        itemSourceName = null;
        itemSources = null;
        itemSourcesPanel = null;
    }

    /** Loot and Beam (N5/N6): writes the box without the autofill offering anything for it - see offer(). */
    private void fillSearchField(@Nullable String name) {
        final String text = name == null ? "" : name;
        if (text.equals(monsterSearchField.getText())) {
            return;
        }
        fillingSearchField = true;
        try {
            monsterSearchField.setText(text);
        } finally {
            fillingSearchField = false;
        }
    }

    // ---------------------------------------------------------------- the notice (N6b)

    /**
     * Loot and Beam (N6b): the banner or the "Did you mean:" heading the panel is showing, or null when it is
     * showing neither. EDT.
     */
    @Nullable public String noticeText() {
        return noticeText;
    }

    /**
     * Loot and Beam (N6b): the candidate names offered under that line, in the order they are drawn - the
     * runners-up when something ran, all of them when nothing did. Empty when there is no notice. EDT.
     */
    public List<String> noticeCandidates() {
        return Collections.unmodifiableList(new ArrayList<>(noticeCandidates));
    }

    /** Loot and Beam (N6b): takes the notice down. Every new lookup starts by doing this. EDT. */
    private void clearNotice() {
        noticeText = null;
        noticeCandidates.clear();
        noticePanel.removeAll();
        noticePanel.setVisible(false);
        noticePanel.revalidate();
        noticePanel.repaint();
    }

    /** Loot and Beam (N6b): one line, then one clickable line per candidate, items marked as in the popup. */
    private void showNotice(String heading, List<SearchIndex.Entry> candidates) {
        clearNotice();
        noticeText = heading;
        noticePanel.add(noticeHeading(heading));
        for (SearchIndex.Entry candidate : candidates) {
            noticeCandidates.add(candidate.name());
            noticePanel.add(Box.createRigidArea(new Dimension(0, 3)));
            noticePanel.add(candidateRow(candidate));
        }
        noticePanel.setVisible(true);
        // BoxLayout hands spare height to whatever will take it, and a JPanel will take all of it.
        noticePanel.setMaximumSize(new Dimension(Integer.MAX_VALUE, noticePanel.getPreferredSize().height));
        noticePanel.revalidate();
        noticePanel.repaint();
    }

    /**
     * The heading. It is html so that it WRAPS: a JLabel wraps only when the markup says how wide it may be,
     * and left alone "Showing Grotesque Guardians (you typed grotesk guardians)" would report itself as one
     * line far wider than the 213 px column and paint the rest where nothing shows it - the same trap the
     * empty state above is written around.
     */
    private static JLabel noticeHeading(String text) {
        final JLabel label = new JLabel(
                "<html><div style='width: " + NOTICE_WRAP_PX + "px'>" + escape(text) + "</div></html>");
        label.setFont(FontManager.getRunescapeSmallFont());
        label.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }

    /**
     * One candidate: its name (fitted to the column, the whole of it in the tool tip), the grey "item" the
     * popup marks item lines with, and a click that behaves exactly like typing that name and pressing Enter.
     */
    private JPanel candidateRow(SearchIndex.Entry candidate) {
        final JPanel row = new JPanel(new BorderLayout(6, 0));
        row.setBackground(ColorScheme.DARKER_GRAY_COLOR);
        row.setBorder(new EmptyBorder(3, 6, 3, 6));
        row.setAlignmentX(Component.LEFT_ALIGNMENT);

        final JLabel name = new JLabel(Util.truncateToFit(FontManager.getRunescapeSmallFont(),
                candidate.name(), CANDIDATE_NAME_PX));
        name.setFont(FontManager.getRunescapeSmallFont());
        name.setForeground(ColorScheme.TEXT_COLOR);
        name.setToolTipText(candidate.name());
        row.add(name, BorderLayout.CENTER);

        if (candidate.kind() == SearchIndex.Kind.ITEM) {
            final JLabel marker = new JLabel(SearchSuggestions.ITEM_MARKER);
            marker.setFont(FontManager.getRunescapeSmallFont());
            marker.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
            row.add(marker, BorderLayout.EAST);
        }

        final MouseAdapter click = new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent evt) {
                search(candidate.name());
            }
        };
        // On the label as well as the row: a mouse event goes to the deepest component that is listening, so
        // without this a click on the name itself would land on a label that does nothing.
        row.addMouseListener(click);
        name.addMouseListener(click);
        Util.showHandCursorOnHover(row);
        Util.showHandCursorOnHover(name);

        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, row.getPreferredSize().height));
        return row;
    }

    /** The three characters that would otherwise be read as markup by the heading's html. */
    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /**
     * Loot and Beam (N6b): what one press of Enter did with the text - which name (if any) was looked up and
     * as what, the banner if one was printed, and the candidates the panel is offering as clickable lines
     * (the runners-up when something ran, all of them when nothing did). The dev bridge's {@code search=}
     * answers this; nothing in it is a promise about what the wiki will send back.
     */
    public static final class SearchOutcome {
        private final String typed;
        @Nullable private final String ran;
        @Nullable private final SearchIndex.Kind kind;
        @Nullable private final String banner;
        private final List<SearchIndex.Entry> candidates;

        private SearchOutcome(String typed, @Nullable String ran, @Nullable SearchIndex.Kind kind,
                              @Nullable String banner, List<SearchIndex.Entry> candidates) {
            this.typed = typed;
            this.ran = ran;
            this.kind = kind;
            this.banner = banner;
            this.candidates = Collections.unmodifiableList(new ArrayList<>(candidates));
        }

        /** Nothing was typed, so nothing at all happened. */
        private static SearchOutcome nothing(String typed) {
            return new SearchOutcome(typed, null, null, null, Collections.emptyList());
        }

        private static SearchOutcome ran(String typed, String ran, SearchIndex.Kind kind, @Nullable String banner,
                                         List<SearchIndex.Entry> candidates) {
            return new SearchOutcome(typed, ran, kind, banner, candidates);
        }

        private static SearchOutcome offered(String typed, List<SearchIndex.Entry> candidates) {
            return new SearchOutcome(typed, null, null, DID_YOU_MEAN, candidates);
        }

        /** The text as it was taken - trimmed, and empty when the box held nothing but padding. */
        public String typed() {
            return typed;
        }

        /** The name that was looked up, or null when nothing was fired. */
        @Nullable public String ran() {
            return ran;
        }

        /** What it was looked up as, or null when nothing was fired. */
        @Nullable public SearchIndex.Kind kind() {
            return kind;
        }

        /** The line above the results, or the "Did you mean:" heading, or null when there is no notice. */
        @Nullable public String banner() {
            return banner;
        }

        /** The clickable candidates the panel is offering, in the order it draws them. */
        public List<SearchIndex.Entry> candidates() {
            return candidates;
        }

        /** True when a lookup was actually started. */
        public boolean fired() {
            return ran != null;
        }

        @Override public String toString() {
            return "search(" + typed + ") -> " + (ran == null ? "offered " + candidates : ran + " as " + kind);
        }
    }

    void searchForMonsterName(String monsterName, int combatLevel, int monsterId) {
        // Loot and Beam (N6b): TRIMMED before the guard - see search() for the whitespace failure this ends.
        final String name = monsterName == null ? "" : monsterName.trim();
        if (name.isEmpty()) return;

        clearNotice();
        monsterSearchField.setEditable(false);
        monsterSearchField.setIcon(IconTextField.Icon.LOADING_DARKER);

        targetCombatLevel = combatLevel;
        targetMonsterId = monsterId;

        final int seq = requestSeq.incrementAndGet();

        // Loot and Beam: the completion used to run on a scraper thread and touch Swing from there, and it
        // took whatever it was handed - so of two lookups fired in quick succession (a right-click while the
        // last one is still loading) the one that COMPLETED last won, not the one asked for last. Now the
        // whole body hops to the EDT and a completion a newer request has overtaken is dropped there.
        await(seq, savedDrops(name, monsterId), fetchDrops(name, monsterId),
                (sections, ex) -> onDropsCompleted(seq, sections, ex, combatLevel));

    }

    /**
     * Loot and Beam: the one call into the scraper, behind a method so a test can hand the panel a future it
     * completes itself - no network and no static stubbing.
     */
    protected CompletableFuture<DropTableSection[]> fetchDrops(String monsterName, int monsterId) {
        return wiki.drops(monsterName, monsterId);
    }

    protected CompletableFuture<WikiTables.Copy<DropTableSection[]>> savedDrops(String monsterName, int monsterId) {
        return wiki.savedDrops(monsterName, monsterId);
    }

    /**
     * Shows the saved copy first, then the wiki's answer only if it says something else. Both hop to the EDT,
     * the copy's hop queued first, and both are dropped once a newer lookup has been asked for.
     */
    private <T> void await(int seq, CompletableFuture<WikiTables.Copy<T>> saved, CompletableFuture<T> answer,
                           BiConsumer<T, Throwable> paint) {
        final AtomicReference<WikiTables.Copy<T>> shown = new AtomicReference<>();
        saved.handle((copy, failed) -> {
            SwingUtilities.invokeLater(() -> {
                if (copy != null && seq == requestSeq.get()) {
                    shown.set(copy);
                    paint.accept(copy.table, null);
                }
            });
            return null;
        }).thenRun(() -> answer.whenComplete((table, ex) -> SwingUtilities.invokeLater(() -> {
            if (seq != requestSeq.get()) {
                return;
            }
            final WikiTables.Copy<T> copy = shown.get();
            if (ex != null) {
                if (copy == null) {
                    paint.accept(null, ex);
                }
                showNotice(copy == null ? WIKI_DOWN : "Can't reach the wiki. This is your saved copy from "
                        + SAVED_DAY.format(Instant.ofEpochMilli(copy.savedAt).atZone(ZoneId.systemDefault()))
                        + ".", Collections.emptyList());
            } else if (copy == null || !WikiTables.isEmpty(table) && !wiki.same(copy.table, table)) {
                paint.accept(table, null);
            }
        })));
    }

    /**
     * Loot and Beam: what a finished lookup does to the panel. Always on the EDT, always in this order, and
     * only for the lookup the user asked for last.
     *
     * <p>A failure or a null answer ends the same way an empty page does - the error icon with the box
     * editable again - rather than leaving the box disabled and spinning with no way back but the clear (x).
     */
    private void onDropsCompleted(int seq, DropTableSection[] sections, Throwable ex, int combatLevel) {
        if (seq != requestSeq.get()) {
            // A newer lookup was asked for while this one was in flight: that one owns the search box now.
            return;
        }

        final String openTab = seq == paintedSeq && tablePanel != null ? tablePanel.getSelectedHeader() : null;
        paintedSeq = seq;
        this.dropTableSections = ex != null || sections == null ? new DropTableSection[0] : sections;
        // Loot and Beam (N4): the last lookup's values are keyed by ITS rows and mean nothing to these ones.
        this.values = DropValues.Values.EMPTY;
        // Loot and Beam (N6c): a monster answered, so an item's sources are not what this body shows any
        // more. A rebuild takes them down on its own; an answer with no tables to rebuild does not, so the
        // view is cleared here rather than left standing under an error icon that belongs to another page.
        final boolean wasShowingAnItem = itemSourcesPanel != null;
        clearItemSources();

        if (tablePanel != null) {
            tablePanel.resetSelectedIndex();
            tablePanel.setSelectedIndex(getSelectedIndexForCombatLevel(combatLevel));
            for (int i = 0; openTab != null && i < dropTableSections.length; i++) {
                if (openTab.equals(dropTableSections[i].getHeader())) {
                    tablePanel.setSelectedIndex(i);
                }
            }
        }
        monsterSearchField.setIcon(this.dropTableSections.length == 0
                ? IconTextField.Icon.ERROR : IconTextField.Icon.SEARCH);
        monsterSearchField.setEditable(true);
        if (wasShowingAnItem && this.dropTableSections.length == 0) {
            resetMainPanel();
        }
        refreshMainPanel();
        // The table is on screen with the wiki's prices before this is asked, so a client thread that is
        // busy (or a name index that is not built yet) costs a lookup nothing at all.
        requestValues(seq);
    }

    void resetSearchField() {
        monsterSearchField.setIcon(IconTextField.Icon.SEARCH);
        monsterSearchField.setText("");
        monsterSearchField.setEditable(true);
    }

    public void reset() {
        SwingUtilities.invokeLater(() -> {
            // Loot and Beam: the clear (x) abandons a lookup still in flight, and its answer - however it ends
            // - must not repaint the table the user just cleared. Moving the sequence on is what makes
            // onDropsCompleted drop it, exactly as a newer lookup would.
            requestSeq.incrementAndGet();
            // Loot and Beam (N6b): and the notice went with the text it was about.
            clearNotice();
            // Loot and Beam (N6c): so did an item's sources, which are results like any other.
            clearItemSources();
            // Loot and Beam (checker, 2026-09-13): and so did the MONSTER half. Emptying mainPanel is not
            // enough - refreshMainPanel rebuilds from these fields, and every forked config key routes
            // through it (LootAndBeamPlugin.onConfigChanged), so a table left here comes back over the empty
            // state the moment the user touches "Show gp value" or "Sort drops" in the config panel. Cleared
            // BEFORE resetMainPanel, whose fastRemoveAll runs a secondary event loop: nothing queued behind
            // it may find the panel half-decided. Same three fields onSourcesCompleted clears, same reason.
            this.dropTableSections = new DropTableSection[0];
            this.values = DropValues.Values.EMPTY;
            this.tablePanel = null;
            resetSearchField();
            resetMainPanel();
        });
    }

    public void lookupMonsterDrops(String monsterName, int combatLevel, int monsterId) {
        targetCombatLevel = combatLevel;
        targetMonsterId = monsterId;

        SwingUtilities.invokeLater(() -> {
            // Loot and Beam (N5): the name goes in without the autofill offering anything for it - see offer().
            // (N6b): through the shared helper, which is what every path that writes the box now uses.
            fillSearchField(monsterName);
            searchForMonsterName(monsterName, combatLevel, monsterId);
        });
    }

    public void refreshMainPanel() {
        // Loot and Beam (N6c): in item mode the body IS the sources view, and a rebuild redraws that one -
        // the percent toggle comes and goes with its config item over an item's rows exactly as it does over
        // a drop table. Nothing is fetched for it: the answer the panel is holding is drawn again.
        if (itemSources != null) {
            SwingUtilities.invokeLater(() -> {
                rebuildItemPanel();
            });
            return;
        }
        if (dropTableSections != null && dropTableSections.length > 0) {
            SwingUtilities.invokeLater(() -> {
                rebuildMainPanel();
            });
        }
    }

    /**
     * Loot and Beam: installs the row hook (click = assign, badge = assigned beam) used by every table built
     * from now on; null restores upstream behaviour. EDT.
     */
    public void setItemRowActions(ItemRowActions actions) {
        this.itemRowActions = actions;
    }

    /** Loot and Beam: re-reads every visible row's badge in place (no rebuild, no image re-download). EDT. */
    public void refreshBadges() {
        if (tablePanel != null) {
            tablePanel.refreshBadges();
        }
    }

}
