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
import net.runelite.client.ui.components.IconTextField;
import okhttp3.OkHttpClient;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
// Loot and Beam (fixes 2026-09-17): the percent button's listener is a field now - OPEN-ITEMS 1.12.
import java.awt.event.ItemListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;

public class GridItem extends JPanel {

    private WikiItem item;
    private LootAndBeamConfig config;
    private JButton percentBtn;

    private String rarityColorStr;
    private String priceColorStr;

    private final JPanel container = new JPanel();
    private final JLabel imageLabel = new JLabel();

    private final Color bgColor = ColorScheme.DARKER_GRAY_COLOR;

    // Loot and Beam row hook; null keeps upstream behaviour (no click, no badge).
    private final ItemRowActions actions;
    private final JLabel badgeLabel = new JLabel();
    private String badgeText;

    // Loot and Beam (N4): what this lookup's rows are worth; EMPTY = the wiki's own price column, as before.
    private DropValues.Values values = DropValues.Values.EMPTY;

    // Loot and Beam (fixes 2026-09-17), OPEN-ITEMS 1.12: this cell's one listener on the TOOLBAR's percent
    // button, held so it can be taken off again. The button belongs to the panel and outlives every grid
    // built over it, so a lambda handed straight to addItemListener piled up lookup after lookup. The list
    // row (WikiItemPanel) and the sources view (ItemSourcesPanel) both do it this way.
    private final ItemListener percentListener = evt -> setTooltipText();
    private boolean listeningToPercent;

    // Loot and Beam (hub 2026-09-17): the two shorter constructors are gone - this is the only door.
    // Loot and Beam (N4): the lookup's values, so a cell's price line reads the list rows' compact gp value.
    public GridItem(WikiItem item, LootAndBeamConfig config, JButton percentButton, OkHttpClient okHttpClient, ItemRowActions actions, DropValues.Values values) {
        this.values = values == null ? DropValues.Values.EMPTY : values;
        this.item = item;
        this.config = config;
        this.percentBtn = percentButton;
        this.actions = actions;

        // Loot and Beam (N7): the price line's colour is the band its VALUE falls in, not one colour for every
        // cell, so it is worked out per label in setTooltipText below - which is also what a value landing
        // after the cell was built goes through (refreshValue).
        // Loot and Beam (hub 2026-09-17): the row's own ladder, which is where that rule lives; the cell says
        // its rarity in tool tip HTML, so the colour it wants is that one written out as hex.
        rarityColorStr = Util.colorToHex(WikiItemPanel.rarityColour(config, item.getRarity()));

        // Loot and Beam (hub 2026-09-17): the note below corrected - the Thumbnails probes it named are gone.
        // Loot and Beam: this getResource( STAYS. IconTextField.Icon.LOADING_DARKER is loading_spinner_darker.gif,
        // an ANIMATED GIF, and ImageIO - what ImageUtil.loadImageResource reads through - returns a SINGLE FRAME,
        // so swapping it would freeze the spinner. This is a spinner resource; ui/Thumbnails.java now reads its
        // own PNGs through one getResourceAsStream read. See docs/hub-prep-2026-09-07.md section 5.2.
        imageLabel.setIcon(new ImageIcon(IconTextField.class.getResource(IconTextField.Icon.LOADING_DARKER.getFile())));
        imageLabel.setVerticalAlignment(SwingConstants.CENTER);
        imageLabel.setHorizontalAlignment(SwingConstants.CENTER);
        container.setBackground(bgColor);

        setBorder(new EmptyBorder(1, 0, 0, 0));
        setLayout(new BorderLayout());

        // Updated to use OkHttpClient
        Util.downloadImage(okHttpClient, item.getImageUrl(), (image) -> {
            BufferedImage img = item.isNoted() ? Util.getNotedImg(image) : image;
            imageLabel.setIcon(new ImageIcon(img));
        }, () -> imageLabel.setIcon(null));

        JPanel bottomText = new JPanel();
        bottomText.setBackground(new Color(0, 0, 0, 0));

        bottomText.setLayout(new BorderLayout());
        Font quantityFont = FontManager.getRunescapeSmallFont();
        int cellWidth = PluginPanel.PANEL_WIDTH / config.gridRowOption().getValue();
        String quantityText = Util.fitText(quantityFont,
                new String[]{item.getQuantityLabelTextShort(), item.getQuantityValueText()},
                cellWidth - 4);
        JLabel quantityLabel = new JLabel(quantityText);

        quantityLabel.setBackground(bgColor);
        quantityLabel.setFont(FontManager.getRunescapeSmallFont());

        setBackground(bgColor);

        setTooltipText();
        // Loot and Beam (fixes 2026-09-17), OPEN-ITEMS 1.12: the same listener, held so removeNotify below
        // can hand it back when this cell leaves the screen.
        percentButton.addItemListener(percentListener);
        listeningToPercent = true;

        container.add(imageLabel);
        add(container, BorderLayout.CENTER);
        if (config.showQuantity()) {
            bottomText.add(quantityLabel, BorderLayout.EAST);
        }
        if (actions != null) {
            // Loot and Beam: left-click assigns a beam; the badge swatch sits in the bottom-left corner.
            Util.showHandCursorOnHover(this);
            addMouseListener(new MouseAdapter() {
                @Override public void mouseClicked(MouseEvent evt) {
                    if (SwingUtilities.isLeftMouseButton(evt)) {
                        // The cell itself is the anchor: the beam picker opens where the pointer is inside it.
                        actions.onItemClicked(item.getName(), GridItem.this, evt.getX(), evt.getY());
                    }
                }
            });
            badgeLabel.setBorder(new EmptyBorder(0, 2, 0, 0));
            bottomText.add(badgeLabel, BorderLayout.WEST);
        }
        add(bottomText, BorderLayout.SOUTH);
        refreshBadge();
    }

    /**
     * Loot and Beam (N4): re-reads the cell's gp value from a newly resolved side map. A grid cell shows its
     * price in its tool tip and nowhere else, so this is the whole of the update - no rebuild, no second
     * picture download.
     */
    void refreshValue(DropValues.Values values) {
        this.values = values == null ? DropValues.Values.EMPTY : values;
        setTooltipText();
    }

    void setTooltipText() {
        // Loot and Beam (N4): the cell's price line is the drop's compact gp VALUE, the same text the list
        // view puts under the quantity; high alch keeps the wiki's own column, as it always did.
        final DropValues.Value value = config.priceType() == PriceType.HA ? null : values.valueOf(item);
        String priceText = value != null ? value.compact()
                : (config.priceType() == PriceType.HA ? item.getAlchemyPriceLabelTextFull() : item.getExchangePriceLabelTextFull());

        // Loot and Beam (N8): and it is coloured by the figure it shows - "Value colour (under 100k)" below
        // GpFormat.TIER_WHITE, then the 100k band and the 10m band. High alch is banded by the alch value the
        // same way; a cell with no figure to show is worth nothing to band, and since N10 it is grey (below).
        final long shown = value != null ? value.value()
                : (config.priceType() == PriceType.HA ? Math.max(item.getAlchemyPrice(), 0) : 0);
        // Loot and Beam (N9): all THREE band colours are config items now, and all three are read here, on the
        // paint - a colour changed in RuneLite's config panel is on the next cell drawn (the plugin rebuilds the
        // tab for these keys, LootAndBeamPlugin.onConfigChanged), never cached in a field from construction.
        // Loot and Beam (N10): and a cell whose price line is a WORD rather than a figure - "Not sold", or the
        // empty line of the wiki's "Nothing" cell - is the dull grey of WikiItemPanel.WORD_COLOUR instead, the
        // same rule the list rows follow and from the same place, so the two views cannot drift apart. (The
        // list's grey carries the black shadow of its JShadowedLabel; a grid cell says its price in tool tip
        // HTML, which Swing draws on its own background, so the grey arrives here as a <font color> and there
        // is no shadow to keep.) The decision is WikiItemPanel.valueColour's: a text a number was printed into
        // is a figure, and anything else is a word - including a word added to WikiItem after this was written.
        priceColorStr = Util.colorToHex(WikiItemPanel.valueColour(priceText, shown, config.priceColor(),
                config.valueColourMid(), config.valueColourHigh()));

        setToolTipText("<html>" + item.getName() +
                (config.showQuantity() ? "<br>" + item.getQuantityLabelText() : "") +
                (config.showRarity() ? "<br><font color=\"" + rarityColorStr + "\">" + item.getRarityLabelText(percentBtn.isSelected()) + "</font>" : "") +
                (config.showPrice() ? "<br><font color=\"" + priceColorStr + "\">" + priceText + "</font>" : "") +
                (badgeText != null ? "<br>Beam: " + actions.badgeTip(item.getName(), badgeText) : "") +
                (item.getNote() != null ? Util.noteHtml(item.getNote()) : "") + "</html>");
    }

    /**
     * Loot and Beam: re-reads the badge (swatch + tooltip line) from the row hook. The beam name goes into the
     * cell's own tooltip only: a tooltip on the swatch label would make it a mouse target and swallow the
     * clicks meant for the cell's listener.
     */
    void refreshBadge() {
        badgeText = actions != null ? actions.badgeText(item.getName()) : null;
        badgeLabel.setIcon(badgeText != null ? ItemRowActions.swatch(actions.badgeColor(item.getName())) : null);
        setTooltipText();
    }

    /**
     * Loot and Beam (fixes 2026-09-17), OPEN-ITEMS 1.12: the cell gives the toolbar's percent button its
     * listener back on the way out, so a rebuild of the grid costs the button nothing.
     */
    @Override public void removeNotify() {
        if (listeningToPercent && percentBtn != null) {
            percentBtn.removeItemListener(percentListener);
            listeningToPercent = false;
        }
        super.removeNotify();
    }

    /** And takes it again if the same cell is shown a second time. */
    @Override public void addNotify() {
        super.addNotify();
        if (!listeningToPercent && percentBtn != null) {
            percentBtn.addItemListener(percentListener);
            listeningToPercent = true;
        }
    }
}