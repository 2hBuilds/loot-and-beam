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
import com.lootandbeam.lookup.osrswiki.DropTableSection;
import com.lootandbeam.lookup.osrswiki.WikiItem;
import com.lootandbeam.lookup.utils.Util;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.PluginPanel;
import net.runelite.client.ui.components.materialtabs.MaterialTab;
import net.runelite.client.ui.components.materialtabs.MaterialTabGroup;
import net.runelite.client.util.SwingUtil;
import okhttp3.OkHttpClient;

import javax.swing.*;
import javax.swing.border.MatteBorder;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
// Loot and Beam (hub 2026-09-17): where a closing menu puts the moment it closed - see closedAt below.
import java.util.function.LongConsumer;

public class TableResultsPanel extends JPanel {
    private LootAndBeamConfig config;
    private final OkHttpClient okHttpClient;
    private DropTableSection[] dropTableSections;
    private ViewOption viewOption;
    private JButton collapseBtn;
    private JButton percentButton;
    // Loot and Beam row hook, threaded down to every row; null = upstream behaviour.
    private final ItemRowActions itemRowActions;
    // Loot and Beam (N1): the order the rows inside each sub-table are drawn in. DEFAULT = wiki order, the
    // upstream behaviour; the sections, the sub-tables and their headers are never re-ordered by it.
    // VALUE (N4) is the exception: it replaces the sub-tables with one merged table.
    private final SortOption sortOption;
    // Loot and Beam (N4): what this lookup's rows are worth, threaded into every box this panel builds.
    private DropValues.Values values;

    /** Loot and Beam (N4): the header of the one merged table {@link SortOption#VALUE} draws. */
    public static final String ALL_BY_VALUE_HEADER = "All drops by value";

    private final List<TableBox> boxes = new ArrayList<>();
    private int selectedTabIndex;

    private final JPanel dropTableContent = new JPanel();

    // Sub-table keys the user has hidden via the filter popover. Reset
    // whenever a new TableResultsPanel is constructed (on a new search),
    // preserved across tab switches within the same lookup.
    // Loot and Beam (fixes 2026-09-17), OPEN-ITEMS 1.13: and now across a REBUILD of the same lookup too -
    // see ViewState, which LookupPanel carries from the old panel to the new one.
    private final Set<String> hiddenSubTableKeys = new HashSet<>();

    // Loot and Beam (fixes 2026-09-17), OPEN-ITEMS 1.13: the sub-tables the user has collapsed, by header.
    // A box is a new object after every rebuild of the content (a tab switch, a filter, a sort), so the
    // collapsed/expanded state has to live out here to survive one - it used to die with the box, and
    // choosing a sort quietly expanded everything the user had folded away.
    private final Set<String> collapsedHeaders = new HashSet<>();

    // Timestamp of the last filter popup close, used so a button click that
    // dismisses the popup doesn't immediately re-open it in the same tick.
    private long filterMenuClosedAt = 0L;

    // Loot and Beam (hub 2026-09-17): the four shorter constructors are gone; the three notes below are theirs.
    // Loot and Beam (N1): sortOption is the sort the toolbar toggle shows, applied to the rows of every sub-table; null is the wiki's own order.
    // Loot and Beam (N4): values is what those rows are worth - the side map the value column and the VALUE
    // sort both read. Null is "nothing resolved", where every row falls back to the wiki's own price column.
    // Loot and Beam (fixes 2026-09-17), OPEN-ITEMS 1.13: and carried is what the panel this one REPLACES was
    // showing - which groups the filter had hidden and which the user had collapsed. Null is a fresh lookup,
    // which starts with nothing hidden and nothing collapsed, as it always did.
    public TableResultsPanel(LootAndBeamConfig config, OkHttpClient okHttpClient, DropTableSection[] dropTableSections, ViewOption viewOption, JButton collapseButton, JButton percentButton, int selectedTabIndex, ItemRowActions itemRowActions, SortOption sortOption, DropValues.Values values, ViewState carried) {
        if (carried != null) {
            hiddenSubTableKeys.addAll(carried.hidden);
            collapsedHeaders.addAll(carried.collapsed);
        }
        this.values = values == null ? DropValues.Values.EMPTY : values;
        this.sortOption = sortOption == null ? SortOption.DEFAULT : sortOption;
        this.config = config;
        this.okHttpClient = okHttpClient;
        this.dropTableSections = dropTableSections;
        this.viewOption = viewOption;
        this.collapseBtn = collapseButton;
        this.percentButton = percentButton;
        this.selectedTabIndex = selectedTabIndex;
        this.itemRowActions = itemRowActions;

        setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
        dropTableContent.setLayout(new BoxLayout(dropTableContent, BoxLayout.Y_AXIS));

        JScrollPane scrollPane = new JScrollPane(this);
        scrollPane.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_ALWAYS);
        scrollPane.getVerticalScrollBar().setUnitIncrement(25);

        if (dropTableSections.length > 1) {
            MaterialTabGroup tabGroup = new MaterialTabGroup();
            tabGroup.setLayout(new GridLayout(1, dropTableSections.length, 7, 7));

            for (int i = 0; i < dropTableSections.length; i++) {
                MaterialTab tab = new MaterialTab(String.valueOf(i + 1), tabGroup, null);
                buildMaterialTab(tab, i);
                if (i == selectedTabIndex) {
                    tab.select();
                }
                tabGroup.addTab(tab);
            }
            add(tabGroup);
        }
        buildDropTableContent();
        add(dropTableContent);
    }

    void buildMaterialTab(MaterialTab tab, int index) {
        if (index < dropTableSections.length) {
            // Tooltip text
            tab.setToolTipText(dropTableSections[index].getHeader());
            // Switch Tab handler
            tab.setOnSelectEvent(() -> {
                selectedTabIndex = index;

                // Switch tab - update with new drop table content
                SwingUtilities.invokeLater(() -> {
                    remove(dropTableContent);
                    SwingUtil.fastRemoveAll(dropTableContent);
                    buildDropTableContent();
                    add(dropTableContent);
                });
                return true;
            });
            // Tab Decorations
            tab.setOpaque(true);
            tab.setVerticalAlignment(SwingConstants.CENTER);
            tab.setHorizontalAlignment(SwingConstants.CENTER);
            tab.setBackground(ColorScheme.DARKER_GRAY_COLOR);

            tab.addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) {
                    MaterialTab tab = (MaterialTab) e.getSource();
                    tab.setBackground(ColorScheme.DARKER_GRAY_HOVER_COLOR);
                }

                @Override public void mouseExited(MouseEvent e) {
                    MaterialTab tab = (MaterialTab) e.getSource();
                    tab.setBackground(ColorScheme.DARKER_GRAY_COLOR);
                }
            });
            Util.showHandCursorOnHover(tab);
        }
    }

    void buildDropTableContent() {
        // Loot and Beam (fixes 2026-09-17), OPEN-ITEMS 1.13: what the user has folded away, read off the
        // boxes before they go. Every rebuild of this content builds new boxes, and a box knows whether it is
        // collapsed - so unless it is written down here first it is gone.
        rememberCollapsed();
        // Loot and Beam: every box in the list is about to be replaced (a tab switch, a filter change), and
        // the ones already in it have just been taken off the panel. Keeping them would make refreshBadges,
        // refreshValues and toggleCollapse talk to detached rows - and hold every one of them, and its
        // pictures, alive for as long as the lookup lasts.
        boxes.clear();
        DropTableSection selectedSection = selectedTabIndex < dropTableSections.length ? dropTableSections[selectedTabIndex] : null;
        // Loot and Beam (N4): "All drops by value" ignores the groups, so it ignores the pinning that orders
        // them too - there is only one table to put anywhere.
        Map<String, WikiItem[]> dropTables = selectedSection == null
                ? Collections.emptyMap()
                : (sortOption == SortOption.VALUE
                        ? selectedSection.getTable()
                        : reorderPinnedToTop(selectedSection.getTable(), config != null ? config.pinnedSubTables() : ""));

        if (dropTableSections.length > 1) {
            dropTableContent.add(Box.createRigidArea(new Dimension(0, 5)));

            JPanel labelContainer = new JPanel(new BorderLayout());

            Font headerFont = FontManager.getRunescapeBoldFont();
            String dropsHeaderText = Util.truncateToFit(headerFont, selectedSection.getHeader(), PluginPanel.PANEL_WIDTH);

            JLabel sectionHeaderLabel = new JLabel(dropsHeaderText);
            sectionHeaderLabel.setFont(headerFont);
            sectionHeaderLabel.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
            if (!dropsHeaderText.equals(selectedSection.getHeader())) {
                sectionHeaderLabel.setToolTipText(selectedSection.getHeader());
            }

            labelContainer.add(sectionHeaderLabel, BorderLayout.WEST);
            dropTableContent.add(labelContainer);

            dropTableContent.add(Box.createRigidArea(new Dimension(0, 5)));
            JPanel separator = new JPanel();
            separator.setPreferredSize(new Dimension(0, 6));
            separator.setBorder(new MatteBorder(1,0,0,0, ColorScheme.DARKER_GRAY_COLOR));
            dropTableContent.add(separator);
        }

        if (sortOption == SortOption.VALUE) {
            buildAllByValue(dropTables);
            return;
        }

        String pinnedRaw = config != null ? config.pinnedSubTables() : "";
        for (Map.Entry<String, WikiItem[]> entry : dropTables.entrySet()) {
            String tableHeader = entry.getKey();
            if (hiddenSubTableKeys.contains(tableHeader)) {
                continue;
            }
            boolean isPinned = matchesPinKeyword(tableHeader, pinnedRaw);
            // Loot and Beam (N1): the rows of THIS sub-table in the order the toolbar asks for - wiki order
            // (the array untouched) or dearest first by the price the rows are showing. One place for both
            // views: the list rows and the grid cells are built from the array handed to TableBox.
            // Loot and Beam (N4): the lookup's gp values go into BOTH - the sort, so PRICE orders by the very
            // figure the rows print, and the box, so a rebuild after the client answered (a tab switch, a
            // filter, a sort) draws the guide values rather than falling back to the wiki's column.
            WikiItem[] rows = sortOption.apply(entry.getValue(), config != null ? config.priceType() : null, values);
            TableBox tableBox = new TableBox(config, okHttpClient, rows, viewOption, tableHeader, percentButton, isPinned, itemRowActions, values);
            // Loot and Beam (fixes 2026-09-17), OPEN-ITEMS 1.13: folded away before, folded away now.
            restoreCollapsed(tableBox);
            boxes.add(tableBox);

            dropTableContent.add(tableBox);
            dropTableContent.add(Box.createRigidArea(new Dimension(0, 5)));
        }
    }

    /**
     * Loot and Beam (N4), the user's "a sort by gp value that ignores all groups and just displays all drops
     * from that npc sorted by gp value": ONE table headed {@link #ALL_BY_VALUE_HEADER}, holding every row of
     * every VISIBLE sub-table of the section, dearest first.
     *
     * <p>What that means, precisely. A sub-table the filter popover has hidden stays out - hiding a group is
     * how someone says they do not want to see it, and that has to hold here too. Duplicates are KEPT: the
     * same item in two sub-tables is two drops, with two quantities and two rarities, and merging them would
     * be a claim this panel is in no position to make. Pins do not apply (there is nothing to order), the
     * section tab strip stays (this merges the sub-tables of ONE section, not the sections), and rows with no
     * price - "Not sold", 0 gp and the wiki's "Nothing" - go last in the order the page listed them.
     */
    private void buildAllByValue(Map<String, WikiItem[]> dropTables) {
        final List<WikiItem> merged = mergeByValue(dropTables, hiddenSubTableKeys, values,
                config != null ? config.priceType() : null);
        if (merged.isEmpty()) {
            // Every group hidden (or an empty section): the same nothing the list of boxes would draw.
            return;
        }

        TableBox tableBox = new TableBox(config, okHttpClient, merged.toArray(new WikiItem[0]), viewOption,
                ALL_BY_VALUE_HEADER, percentButton, false, itemRowActions, values);
        // Loot and Beam (fixes 2026-09-17): the merged table folds and unfolds like any other box.
        restoreCollapsed(tableBox);
        boxes.add(tableBox);
        dropTableContent.add(tableBox);
        dropTableContent.add(Box.createRigidArea(new Dimension(0, 5)));
    }

    /**
     * Loot and Beam (N4): the rule behind that table, as a function of its inputs alone - every row of every
     * sub-table the filter has not hidden, dearest first.
     *
     * <p>{@code List.sort} is stable, which is what keeps two rows of the same value - and every unpriced row
     * - in the order the wiki listed them, sub-table by sub-table.
     *
     * @param dropTables the section's sub-tables, in the page's own order
     * @param hidden     the sub-table keys the filter popover has unticked; they are left out entirely
     * @param values     what the game answered for this lookup; null reads as the wiki's own price column
     * @param priceType  the price the rows are showing; {@link PriceType#HA} sorts on the alch column
     */
    public static List<WikiItem> mergeByValue(Map<String, WikiItem[]> dropTables, Set<String> hidden,
            DropValues.Values values, PriceType priceType) {
        final List<WikiItem> merged = new ArrayList<>();
        if (dropTables != null) {
            for (Map.Entry<String, WikiItem[]> entry : dropTables.entrySet()) {
                if (entry.getValue() == null || (hidden != null && hidden.contains(entry.getKey()))) {
                    continue;
                }
                for (WikiItem row : entry.getValue()) {
                    if (row != null) {
                        // Duplicates are KEPT: the same item in two sub-tables is two drops, with two
                        // quantities and two rarities, and merging them would be a claim this panel is in no
                        // position to make.
                        merged.add(row);
                    }
                }
            }
        }
        merged.sort(DropValues.dearestFirst(values, priceType));
        return merged;
    }

    /**
     * Loot and Beam (N4): the values the client answered with, after the table was already drawn. Every row's
     * second line is re-labelled in place - no rebuild, so no picture is downloaded a second time. The panel
     * owner rebuilds instead when the ORDER depends on the values (the two sorts).
     */
    void refreshValues(DropValues.Values values) {
        this.values = values == null ? DropValues.Values.EMPTY : values;
        for (TableBox box : boxes) {
            box.refreshValues(this.values);
        }
    }

    /**
     * Pins sections whose keys contain any of the configured pinning
     * keywords (case-insensitive substring match) to the top of the drop
     * panel, preserving both the original ordering of non-pinned entries
     * and the relative order of pinned entries as they appear in the map.
     */
    static Map<String, WikiItem[]> reorderPinnedToTop(Map<String, WikiItem[]> tables, String pinnedRaw) {
        if (tables == null || tables.isEmpty()) {
            return tables;
        }
        if (pinnedRaw == null || pinnedRaw.trim().isEmpty()) {
            return tables;
        }

        LinkedHashMap<String, WikiItem[]> pinned = new LinkedHashMap<>();
        LinkedHashMap<String, WikiItem[]> rest = new LinkedHashMap<>(tables);

        for (String keyword : pinnedRaw.split(",")) {
            String keywordLower = keyword.trim().toLowerCase();
            if (keywordLower.isEmpty()) {
                continue;
            }
            Iterator<Map.Entry<String, WikiItem[]>> it = rest.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<String, WikiItem[]> entry = it.next();
                if (entry.getKey().toLowerCase().contains(keywordLower)) {
                    pinned.put(entry.getKey(), entry.getValue());
                    it.remove();
                }
            }
        }

        if (pinned.isEmpty()) {
            return tables;
        }

        LinkedHashMap<String, WikiItem[]> result = new LinkedHashMap<>(pinned);
        result.putAll(rest);
        return result;
    }

    /**
     * Returns true if the given section key matches any of the comma-separated
     * pinning keywords (case-insensitive substring match).
     */
    static boolean matchesPinKeyword(String key, String pinnedRaw) {
        if (key == null || pinnedRaw == null || pinnedRaw.trim().isEmpty()) {
            return false;
        }
        String keyLower = key.toLowerCase();
        for (String keyword : pinnedRaw.split(",")) {
            String kw = keyword.trim().toLowerCase();
            if (!kw.isEmpty() && keyLower.contains(kw)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns true if the user has hidden at least one section via the
     * filter popover. Used by the toolbar filter button to swap between its
     * active and inactive icons.
     */
    boolean hasActiveFilter() {
        return !hiddenSubTableKeys.isEmpty();
    }

    /**
     * Loot and Beam (fixes 2026-09-17), OPEN-ITEMS 1.13: what the user has done to THIS view of a lookup -
     * which sub-tables the filter popover has hidden and which are folded away - in a form the next
     * {@link TableResultsPanel} over the same lookup can be built with.
     *
     * <p>It exists because choosing a sort does not re-read the wiki: it builds a new panel over the answer
     * the old one was built from, and everything the old panel knew that is not in that answer went with it.
     * The filter was the visible half of that ("I filtered the table down, then sorted it dearest-first, and
     * my filter was gone"), the collapsed groups the quieter one.
     *
     * <p>It carries no rows and no widgets - two sets of strings - so holding one costs nothing and it cannot
     * keep a torn-down table alive.
     */
    public static final class ViewState {
        private final Set<String> hidden;
        private final Set<String> collapsed;

        private ViewState(Set<String> hidden, Set<String> collapsed) {
            this.hidden = hidden;
            this.collapsed = collapsed;
        }

        /** What {@code panel} is showing right now; null for no panel at all. */
        public static ViewState of(TableResultsPanel panel) {
            if (panel == null) {
                return null;
            }
            panel.rememberCollapsed();
            return new ViewState(new HashSet<>(panel.hiddenSubTableKeys), new HashSet<>(panel.collapsedHeaders));
        }

        /** The sub-table keys the filter popover has unticked. */
        public Set<String> hidden() {
            return Collections.unmodifiableSet(hidden);
        }

        /** The headers of the sub-tables that are folded away. */
        public Set<String> collapsed() {
            return Collections.unmodifiableSet(collapsed);
        }
    }

    /**
     * Loot and Beam (fixes 2026-09-17): reads the collapsed/expanded state off the boxes on screen. Called
     * before they are replaced, and by {@link ViewState#of}, so what is written down is always what the user
     * last did rather than what the panel was built with.
     */
    private void rememberCollapsed() {
        for (TableBox box : boxes) {
            final String header = box.header();
            if (header == null) {
                continue;
            }
            if (box.isCollapsed()) {
                collapsedHeaders.add(header);
            } else {
                collapsedHeaders.remove(header);
            }
        }
    }

    /** And puts it back on a box that has just been built. */
    private void restoreCollapsed(TableBox box) {
        if (collapsedHeaders.contains(box.header())) {
            box.collapse();
        }
    }

    /**
     * Loot and Beam (hub 2026-09-17): a popup listener that does the one thing both of this panel's menus
     * need of one - it hands over the moment the menu closed. Swing dismisses a popup BEFORE it fires the
     * button's own action listener, so without that timestamp neither the filter button nor the sort button
     * beside it ({@code LookupPanel.buildSortMenu}, which uses this too) could ever close its own menu.
     *
     * @param stamp given {@code System.currentTimeMillis()} as the menu goes away
     */
    static PopupMenuListener closedAt(LongConsumer stamp) {
        return new PopupMenuListener() {
            @Override public void popupMenuWillBecomeVisible(PopupMenuEvent e) {
            }

            @Override public void popupMenuWillBecomeInvisible(PopupMenuEvent e) {
                stamp.accept(System.currentTimeMillis());
            }

            @Override public void popupMenuCanceled(PopupMenuEvent e) {
            }
        };
    }

    /**
     * Opens the filter popover if it isn't currently active, or skips
     * opening when the most recent close happened within the same click
     * that just closed it. This makes the filter toolbar button behave
     * as a toggle: clicking once shows the menu, clicking again hides it.
     */
    void toggleFilterMenu(Component anchor, Runnable onFilterChanged) {
        // Swing dismisses the popup before firing the button's action
        // listener. If the close timestamp is fresh enough to be from that
        // same click, treat this as "user wanted to close the menu" and
        // leave it closed.
        if (System.currentTimeMillis() - filterMenuClosedAt < 250) {
            return;
        }
        showFilterMenu(anchor, onFilterChanged);
    }

    /**
     * Opens a popup menu anchored under the given component with Check all
     * and Uncheck all shortcuts followed by a JCheckBoxMenuItem for every
     * section in the currently selected drop table. Toggling an item
     * updates the hidden set and re-renders the drop table content in
     * place. The {@code onFilterChanged} callback is invoked after each
     * toggle so the owner of the anchor button can refresh its icon state.
     */
    void showFilterMenu(Component anchor, Runnable onFilterChanged) {
        // Loot and Beam (fixes 2026-09-17): built apart from showing it, the way LookupPanel.buildSortMenu is
        // - a popup window on the machine running the tests is a real window, and the lines are the same
        // objects either way.
        JPopupMenu menu = buildFilterMenu(onFilterChanged);
        if (menu == null) {
            return;
        }
        menu.show(anchor, 0, anchor.getHeight());
    }

    /**
     * Loot and Beam (fixes 2026-09-17): the filter popover's lines - Check all, Uncheck all, and a tick box
     * per sub-table of the section on screen - with no window put on the screen. Null when there is nothing to
     * filter (no section, or a section with no sub-tables), which is when the popover does not open at all.
     *
     * <p>Public for the reason {@code LookupPanel.buildSortMenu} is: the tests that pin what the filter does
     * live in the package next door, and pressing the real line is the only honest way to ask.
     *
     * @param onFilterChanged run after each toggle so the toolbar's own button can re-read its icon; may be null
     */
    public JPopupMenu buildFilterMenu(Runnable onFilterChanged) {
        DropTableSection selectedSection = selectedTabIndex < dropTableSections.length
                ? dropTableSections[selectedTabIndex] : null;
        if (selectedSection == null || selectedSection.getTable() == null
                || selectedSection.getTable().isEmpty()) {
            return null;
        }
        Set<String> allKeys = selectedSection.getTable().keySet();

        JPopupMenu menu = new JPopupMenu();
        menu.setBackground(ColorScheme.DARKER_GRAY_COLOR);
        menu.addPopupMenuListener(closedAt(at -> filterMenuClosedAt = at));

        JMenuItem checkAll = new JMenuItem("Check all");
        checkAll.setBackground(ColorScheme.DARKER_GRAY_COLOR);
        checkAll.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
        checkAll.addActionListener(evt -> {
            hiddenSubTableKeys.clear();
            rebuildAndNotify(onFilterChanged);
        });
        menu.add(checkAll);

        JMenuItem uncheckAll = new JMenuItem("Uncheck all");
        uncheckAll.setBackground(ColorScheme.DARKER_GRAY_COLOR);
        uncheckAll.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
        uncheckAll.addActionListener(evt -> {
            hiddenSubTableKeys.addAll(allKeys);
            rebuildAndNotify(onFilterChanged);
        });
        menu.add(uncheckAll);

        menu.addSeparator();

        for (String key : allKeys) {
            JCheckBoxMenuItem item = new JCheckBoxMenuItem("  " + key, !hiddenSubTableKeys.contains(key));
            item.setIconTextGap(8);
            item.setBackground(ColorScheme.DARKER_GRAY_COLOR);
            item.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
            item.addActionListener(evt -> {
                if (item.isSelected()) {
                    hiddenSubTableKeys.remove(key);
                } else {
                    hiddenSubTableKeys.add(key);
                }
                rebuildAndNotify(onFilterChanged);
            });
            menu.add(item);
        }

        return menu;
    }

    private void rebuildAndNotify(Runnable onFilterChanged) {
        SwingUtilities.invokeLater(() -> {
            remove(dropTableContent);
            SwingUtil.fastRemoveAll(dropTableContent);
            buildDropTableContent();
            add(dropTableContent);
            revalidate();
            repaint();
            if (onFilterChanged != null) {
                onFilterChanged.run();
            }
        });
    }

    /** Loot and Beam: refreshes every row's beam badge in place. */
    void refreshBadges() {
        for (TableBox box : boxes) {
            box.refreshBadges();
        }
    }

    void toggleCollapse() {
        for (TableBox box : boxes) {
            if (!collapseBtn.isSelected()) {
                box.expand();
            } else if (!box.isCollapsed()) {
                box.collapse();
            }
        }
    }

    String getSelectedHeader() {
        DropTableSection selectedSection = selectedTabIndex < dropTableSections.length ? dropTableSections[selectedTabIndex] : null;
        if (selectedSection != null) {
            return selectedSection.getHeader();
        }
        return null;
    }

    int getSelectedIndex() {
        return selectedTabIndex;
    }

    /**
     * Loot and Beam (fixes 2026-09-17), OPEN-ITEMS 1.13: the scraped answer this panel was built from, by
     * IDENTITY. {@code LookupPanel} carries a {@link ViewState} across a rebuild only when the new panel is
     * being built over the very same answer - the same tables, on screen, drawn a second time - and a new
     * lookup always brings a new array, so a filter set on Vorkath's tables can never reach Zulrah's.
     */
    DropTableSection[] sections() {
        return dropTableSections;
    }

    void resetSelectedIndex() {
        selectedTabIndex = 0;
    }

    void setSelectedIndex(int index) {
        selectedTabIndex = index;
    }

}