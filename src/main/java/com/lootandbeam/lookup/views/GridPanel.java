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
import net.runelite.client.ui.ColorScheme;
import okhttp3.OkHttpClient;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

public class GridPanel extends JPanel {

    private final OkHttpClient okHttpClient;
    // Loot and Beam: the cells, so their badges can be refreshed in place.
    private final List<GridItem> gridItems = new ArrayList<>();

    // Loot and Beam (hub 2026-09-17): the two shorter constructors are gone. (N4): the lookup's gp values, handed to every cell.
    public GridPanel(WikiItem[] items, LootAndBeamConfig config, JButton percentButton, OkHttpClient okHttpClient, ItemRowActions actions, DropValues.Values values) {
        this.okHttpClient = okHttpClient;
        int itemsPerRow = config.gridRowOption().getValue();
        final int rowSize = ((items.length % itemsPerRow == 0) ? 0 : 1) + items.length / itemsPerRow;
        setLayout(new GridLayout(rowSize, itemsPerRow, 0, 0));
        setBorder(new EmptyBorder(0,0,0,0));


        for (int i = 0; i < rowSize * itemsPerRow; i++) {
            final JPanel slotContainer = new JPanel();
            slotContainer.setLayout(new BoxLayout(slotContainer, BoxLayout.X_AXIS));

            if(i < items.length) {
                slotContainer.setBackground(ColorScheme.DARKER_GRAY_COLOR);
                GridItem gridItem = new GridItem(items[i], config, percentButton, okHttpClient, actions, values);
                gridItems.add(gridItem);
                slotContainer.add(gridItem);
                slotContainer.add(Box.createRigidArea(new Dimension(1,0)));
                slotContainer.setBorder(BorderFactory.createLineBorder(ColorScheme.DARK_GRAY_COLOR, 1));
            }
            add(slotContainer);
        }
    }

    /** Loot and Beam: refreshes the beam badge of every cell. */
    void refreshBadges() {
        for (GridItem gridItem : gridItems) {
            gridItem.refreshBadge();
        }
    }

    /** Loot and Beam (N4): re-labels every cell's price line with newly resolved gp values. */
    void refreshValues(DropValues.Values values) {
        for (GridItem gridItem : gridItems) {
            gridItem.refreshValue(values);
        }
    }
}
