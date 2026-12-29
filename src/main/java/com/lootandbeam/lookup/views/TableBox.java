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
import com.lootandbeam.lookup.osrswiki.WikiItem;
import com.lootandbeam.lookup.utils.Util;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.PluginPanel;
import net.runelite.client.util.SwingUtil;
import okhttp3.OkHttpClient;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.plaf.basic.BasicButtonUI;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;

import static com.lootandbeam.lookup.utils.Icons.COLLAPSE_ICON;
import static com.lootandbeam.lookup.utils.Icons.EXPAND_ICON;

public class TableBox extends JPanel {
    private LootAndBeamConfig config;
    private final OkHttpClient okHttpClient;

    private WikiItem[] items;
    private ViewOption viewOption;
    private String fullHeaderStr;
    private String headerStr;
    private JButton percentBtn;
    private final boolean isPinned;
    // Loot and Beam row hook; null = upstream behaviour.
    private final ItemRowActions itemRowActions;
    // Loot and Beam (N4): what this lookup's rows are worth, handed to every row and cell this box builds.
    private DropValues.Values values;

    private final JButton collapseBtn = new JButton();
    private final JPanel listViewContainer = new JPanel();
    private JPanel gridViewPanel = new JPanel();
    private final JPanel headerContainer = new JPanel();
    private final JPanel leftHeader = new JPanel();

    private final Color HEADER_BG_COLOR = ColorScheme.DARKER_GRAY_COLOR.darker();
    private final Color HOVER_COLOR = ColorScheme.DARKER_GRAY_HOVER_COLOR.darker();

    private final List<WikiItemPanel> itemPanels = new ArrayList<>();
    // Collapse button (~15px) + spacing (5+10px) + optional pin icon (~16px + 5) = ~30-50px
    private static final int HEADER_HORIZONTAL_PADDING = 30;
    private static final int PIN_ICON_RESERVED_WIDTH = 20;

    // Loot and Beam (hub 2026-09-17): the three shorter constructors are gone. (N4): the gp values, threaded down to rows and cells.
    public TableBox(LootAndBeamConfig config, OkHttpClient okHttpClient, WikiItem[] items, ViewOption viewOption, String headerStr, JButton percentButton, boolean isPinned, ItemRowActions itemRowActions, DropValues.Values values) {
        this.values = values == null ? DropValues.Values.EMPTY : values;
        this.itemRowActions = itemRowActions;
        this.config = config;
        this.okHttpClient = okHttpClient;
        this.items = items;
        this.fullHeaderStr = headerStr;
        this.headerStr = headerStr;
        this.viewOption = viewOption;
        this.percentBtn = percentButton;
        this.isPinned = isPinned;

        setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));

        buildHeader();
        buildItemsContainer();
    }

    void buildHeader() {
        buildLeftHeader();
        buildHeaderContainer();
    }

    void buildLeftHeader() {
        // Label

        Font headerFont = FontManager.getRunescapeBoldFont();
        int availableWidth = PluginPanel.PANEL_WIDTH - HEADER_HORIZONTAL_PADDING
                - (isPinned ? PIN_ICON_RESERVED_WIDTH : 0);
        headerStr = Util.truncateToFit(headerFont, headerStr, availableWidth);

        JLabel headerLabel = new JLabel(headerStr);
        headerLabel.setFont(FontManager.getRunescapeBoldFont());
        headerLabel.setForeground(ColorScheme.BRAND_ORANGE);
        headerLabel.setHorizontalAlignment(JLabel.CENTER);

        leftHeader.setLayout(new BoxLayout(leftHeader, BoxLayout.X_AXIS));
        leftHeader.setBackground(HEADER_BG_COLOR);

        buildCollapseBtn();

        leftHeader.add(Box.createRigidArea(new Dimension(5, 0)));
        leftHeader.add(collapseBtn);
        leftHeader.add(Box.createRigidArea(new Dimension(10, 0)));
        leftHeader.add(headerLabel);

    }

    void buildCollapseBtn() {

        SwingUtil.removeButtonDecorations(collapseBtn);
        collapseBtn.setIcon(EXPAND_ICON);
        collapseBtn.setSelectedIcon(COLLAPSE_ICON);
        SwingUtil.addModalTooltip(collapseBtn, "Expand Table", "Collapse Table");
        collapseBtn.setBackground(HEADER_BG_COLOR);
        collapseBtn.setUI(new BasicButtonUI()); // substance breaks the layout
        // Fix a fixed 16x16 bounding box so the expanded (12x8) and collapsed
        // (8x12) chevrons don't end up with different button heights and
        // clip at the bottom of the header row.
        Dimension iconBox = new Dimension(16, 16);
        collapseBtn.setPreferredSize(iconBox);
        collapseBtn.setMinimumSize(iconBox);
        collapseBtn.setMaximumSize(iconBox);
        collapseBtn.setHorizontalAlignment(SwingConstants.CENTER);
        collapseBtn.setVerticalAlignment(SwingConstants.CENTER);
        collapseBtn.addActionListener(evt -> toggleCollapse());
        Util.showHandCursorOnHover(collapseBtn);
    }

    void buildHeaderContainer() {
        headerContainer.setLayout(new BorderLayout());
        headerContainer.setBackground(HEADER_BG_COLOR);
        headerContainer.setPreferredSize(new Dimension(0, 40));

        Util.showHandCursorOnHover(headerContainer);
        headerContainer.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent evt) {
                toggleCollapse();
            }

            @Override public void mouseEntered(MouseEvent evt) {
                headerContainer.setBackground(HOVER_COLOR);
                leftHeader.setBackground(HOVER_COLOR);
                collapseBtn.setBackground(HOVER_COLOR);
            }

            @Override public void mouseExited(MouseEvent evt) {
                headerContainer.setBackground(HEADER_BG_COLOR);
                leftHeader.setBackground(HEADER_BG_COLOR);
                collapseBtn.setBackground(HEADER_BG_COLOR);
            }
        });
        if (headerStr.endsWith("…")) {
            // If header is truncated, show the full text on hover
            headerContainer.setToolTipText(fullHeaderStr);
        }

        headerContainer.add(leftHeader, BorderLayout.WEST);
        if (isPinned) {
            JLabel pinLabel = new JLabel("\uD83D\uDCCC");
            pinLabel.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
            pinLabel.setForeground(ColorScheme.BRAND_ORANGE);
            pinLabel.setBorder(new EmptyBorder(0, 0, 0, 10));
            pinLabel.setToolTipText("Pinned to the top by config");
            headerContainer.add(pinLabel, BorderLayout.EAST);
        }
        add(headerContainer);

    }

    void buildItemsContainer() {
        switch (viewOption) {
            case LIST:
                int i = 0;

                for (WikiItem item : items) {
                    WikiItemPanel itemPanel = new WikiItemPanel(item, config, i > 0, this.okHttpClient, percentBtn, itemRowActions, values);
                    itemPanels.add(itemPanel);
                    listViewContainer.add(itemPanel);
                    i++;
                }

                listViewContainer.setLayout(new BoxLayout(listViewContainer, BoxLayout.Y_AXIS));
                add(listViewContainer);
                break;
            case GRID:
                gridViewPanel = new GridPanel(items, config, percentBtn, okHttpClient, itemRowActions, values);
                add(gridViewPanel);
                break;
        }
    }


    /** Loot and Beam (N4): re-labels every row and cell of this box with newly resolved gp values. */
    void refreshValues(DropValues.Values values) {
        this.values = values == null ? DropValues.Values.EMPTY : values;
        for (WikiItemPanel itemPanel : itemPanels) {
            itemPanel.refreshValue(this.values);
        }
        if (gridViewPanel instanceof GridPanel) {
            ((GridPanel) gridViewPanel).refreshValues(this.values);
        }
    }

    /** Loot and Beam: refreshes the beam badge of every row in this box. */
    void refreshBadges() {
        for (WikiItemPanel itemPanel : itemPanels) {
            itemPanel.refreshBadge();
        }
        if (gridViewPanel instanceof GridPanel) {
            ((GridPanel) gridViewPanel).refreshBadges();
        }
    }

    void collapse() {
        if (!isCollapsed()) {
            collapseBtn.setSelected(true);
            listViewContainer.setVisible(false);
            gridViewPanel.setVisible(false);
        }
    }

    void expand() {
        if (isCollapsed()) {
            collapseBtn.setSelected(false);
            listViewContainer.setVisible(true);
            gridViewPanel.setVisible(true);
        }
    }

    void toggleCollapse() {
        if (isCollapsed()) {
            expand();
        } else {
            collapse();
        }
    }

    boolean isCollapsed() {
        return collapseBtn.isSelected();
    }

    /**
     * Loot and Beam (fixes 2026-09-17), OPEN-ITEMS 1.13: this box's WHOLE header - the sub-table key it was
     * built with, not the truncated string the label shows. It is what the panel writes a collapsed box down
     * by, so that a rebuild (a sort, a filter, a tab) can fold the same group away again.
     */
    String header() {
        return fullHeaderStr;
    }
}
