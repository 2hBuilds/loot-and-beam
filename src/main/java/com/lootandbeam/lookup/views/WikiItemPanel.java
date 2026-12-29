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

import lombok.extern.slf4j.Slf4j;

import com.lootandbeam.LootAndBeamConfig;
import com.lootandbeam.lookup.osrswiki.WikiItem;
import com.lootandbeam.lookup.osrswiki.WikiScraper;
import com.lootandbeam.lookup.utils.Util;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.PluginPanel;
import net.runelite.client.ui.components.IconTextField;
// Loot and Beam (N9): the client's own shadowed label - the value on a row is drawn the way the game draws a
// number on a coin stack, black one pixel behind it.
import net.runelite.client.ui.components.shadowlabel.JShadowedLabel;
import net.runelite.client.util.LinkBrowser;
import okhttp3.OkHttpClient;

import javax.annotation.Nullable;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
// Loot and Beam (fixes 2026-09-17): the percent button's listener is held as a field now (OPEN-ITEMS 1.12),
// and the value label keeps its own UI across a theme switch (1.21).
import javax.swing.plaf.LabelUI;
import java.awt.*;
import java.awt.event.ItemListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
// Loot and Beam (hub 2026-09-17): what a press of the shared Set beam button does, handed in by its caller.
import java.util.function.Consumer;

import static com.lootandbeam.lookup.utils.Icons.EXTERNAL_LINK_ICON;

@Slf4j public class WikiItemPanel extends JPanel {
    // Loot and Beam: the text of the row's own beam button and what it promises. Public because the label is
    // the contract (F20) - the tests and the live checks look the row up by it.
    public static final String SET_BEAM_TEXT = "Set beam";
    public static final String SET_BEAM_TOOLTIP = "Choose a beam and orbit for this item";

    // Loot and Beam (N10): what the value slot is painted in when what stands in it is a WORD rather than a
    // figure - "Not sold", the empty "Nothing" row, and any word that slot is given after this was written.
    // The user, on seeing N9 live (2026-09-14): "the colors look great except the ones that are words like Not
    // sold please put those as a dull gray color with the black outline". ColorScheme.LIGHT_GRAY_COLOR is the
    // client's own body-text grey, new Color(165, 165, 165) - read out of
    // runelite-client/src/main/java/net/runelite/client/ui/ColorScheme.java line 43 in the 1.12.37 clone. Beside
    // the yellow of the bottom band (0xFFFF00) on the row's near-black background it is dull and not bright: its
    // relative luminance is 0.38 against the yellow's 0.93, a little over a third, which is the "dull" the user
    // asked for - so the picked-up constant stands and no hand-mixed grey was needed. The word keeps the black
    // shadow, because it is the same JShadowedLabel the figures are drawn in; only the foreground changes.
    // It is deliberately NOT a config item: a word is in no band and so has no band colour to pick (N9a gave
    // the three BANDS their pickers). Public because it is the contract - GridItem and the tests both name it.
    public static final Color WORD_COLOUR = ColorScheme.LIGHT_GRAY_COLOR;

    private LootAndBeamConfig config;
    private final OkHttpClient okHttpClient;

    private WikiItem item;
    private String imageUrl;
    private String itemName;

    // Loot and Beam (N4): what this lookup's rows are worth. EMPTY = nothing was resolved (upstream's own
    // constructors, or the moment before the client thread answers), and then every row falls back to the
    // wiki's own price column, which is the behaviour of before N4.
    private DropValues.Values values = DropValues.Values.EMPTY;

    private JButton percentBtn;

    // Loot and Beam row hook; null keeps upstream behaviour (click = wiki page, no badge, no link icon).
    private final ItemRowActions actions;
    private final JLabel badgeLabel = new JLabel();
    private boolean badgeShown;

    private final Color bgColor = ColorScheme.DARKER_GRAY_COLOR;
    private final Color hoverColor = bgColor.brighter();

    private final JLabel rarityLabel = new JLabel();
    // Loot and Beam (fixes 2026-09-17), OPEN-ITEMS 1.12: the row's one listener on the TOOLBAR's percent
    // button, kept as a field so it can be taken off again. It used to be a lambda handed straight to
    // addItemListener and never removed - and that button is the panel's, not the table's, so it outlives
    // every table built over it: each rebuild (a sort, a filter, a tab, a value landing) left another row's
    // worth of listeners attached to a live button, and the cost of one percent toggle grew with the number
    // of lookups made this client run, on the EDT. The view next door does exactly this (ItemSourcesPanel).
    private final ItemListener percentListener = evt -> setRarityLabelText();
    private boolean listeningToPercent;
    // Loot and Beam (N9): the row's VALUE line, and the one label in the row that carries a shadow. The user in
    // the live session: "maybe its the black secondary outline behind each number we need (the shadow)" - the
    // game draws every number on a stack with one, and the value now reads the same way. JShadowedLabel is
    // RuneLite's own (net.runelite.client.ui.components.shadowlabel): its UI paints the string twice, first in
    // black at +1,+1 and then in the label's foreground - so the colour rule of N8/N9a is untouched, the
    // foreground is still what the band paints. The quantity above it is deliberately left plain.
    private final JShadowedLabel priceLabel = new ValueLabel();
    private final JLabel quantityLabel = new JLabel();
    private final JLabel itemNameLabel = new JLabel();
    private final JPanel imageContainer = new JPanel(new BorderLayout());
    private final JPanel linesPanel = new JPanel(new GridLayout(2, 1));

    // Loot and Beam: the width a row really has. This panel is a PluginPanel, but in Loot and Beam it is not
    // the sidebar's own panel - it hangs inside one, and a PluginPanel's border takes BORDER_OFFSET off each
    // side, so a row is laid out in 213 px, not the 225 upstream measured against. Every sidebar row in this
    // plugin is held to the same 213 (WikiItemPanelTest pins it), and a wider one is a clipped one: the
    // panel's scroll pane never scrolls sideways.
    private static final int ROW_WIDTH = PluginPanel.PANEL_WIDTH - 2 * PluginPanel.BORDER_OFFSET;
    // Fixed layout costs: paddingContainer (4px) + imageContainer (~40px) + linesPanel padding (4px) + quantityLabel padding (2px)
    private static final int FIXED_HORIZONTAL_PADDING = 50;
    // Minimum gap between the name and the right-side labels so they never visually touch
    private static final int NAME_RIGHT_GAP = 5;
    private static final int QUANTITY_RIGHT = 2;
    // Loot and Beam: width of the wiki-link icon (20px) plus its borders at the row's right edge
    private static final int LINK_ICON_RESERVED_WIDTH = 26;
    // Loot and Beam: the Set beam button is sized from its own text so the arithmetic below is exact under
    // any look and feel - the small font's "Set beam" (45 px), 3 px of padding each side and the 1 px border.
    // Loot and Beam (hub 2026-09-17): package-private, because the sources view lays its own header out
    // around the same button (ItemSourcesPanel.SET_BEAM_RESERVED_WIDTH).
    static final int SET_BEAM_BUTTON_WIDTH =
            Util.getStringWidth(FontManager.getRunescapeSmallFont(), SET_BEAM_TEXT) + 8;
    // One line of the small font (12 px) with 3 px above and below: tall enough to press, short enough to sit
    // inside a row that is two or three lines high.
    private static final int SET_BEAM_BUTTON_HEIGHT = 18;
    // The button's width plus the 3 px that keep it off the wiki icon.
    private static final int SET_BEAM_RESERVED_WIDTH = SET_BEAM_BUTTON_WIDTH + 3;
    // Loot and Beam (N9): JShadowedLabelUI draws the text a second time at +1,+1, which the preferred size knows
    // nothing about: one pixel of border keeps the end of the shadow from being clipped.
    private static final int SHADOW_ROOM = 1;
    // Loot and Beam (OPEN-ITEMS 1.20): what the rate gives up for that shadow, the pixel plus one of slack. Public
    // because the row tests live in the package next door.
    public static final int SHADOW_RESERVE = SHADOW_ROOM + 1;

    private int getAvailableTextWidth() {
        return ROW_WIDTH - FIXED_HORIZONTAL_PADDING
                - (hasLinkIcon() ? LINK_ICON_RESERVED_WIDTH : 0)
                - (hasSetBeamButton() ? SET_BEAM_RESERVED_WIDTH : 0);
    }

    private boolean hasLinkIcon() {
        return actions != null && !config.disableItemsLinks();
    }

    /**
     * Loot and Beam: a row carries the Set beam button whenever there is something to set a beam on. A row
     * with no item name is a header or a separator, not a drop - there is no item to give a beam to, and the
     * row hook is never called for one.
     */
    private boolean hasSetBeamButton() {
        return actions != null && item.getName() != null && !item.getName().trim().isEmpty();
    }

    /** What the quantity's shortest text and the gap before it take from the name's line. */
    private int quantityWidth() {
        if (config == null || !config.showQuantity()) {
            return 0;
        }
        Font font = FontManager.getRunescapeSmallFont();
        int width = Math.min(Util.getStringWidth(font, item.getQuantityLabelTextShort()),
                Util.getStringWidth(font, item.getQuantityValueText()));
        return width == 0 ? 0 : width + QUANTITY_RIGHT + NAME_RIGHT_GAP;
    }

    /** What the value, its shadow and the gap before it leave for the rate on the second line. */
    private int rateWidth() {
        if (config == null || !config.showPrice()) {
            return getAvailableTextWidth();
        }
        final DropValues.Value value = gpValue();
        String price = value != null ? value.compact()
                : (config.priceType() == PriceType.HA
                        ? item.getAlchemyPriceLabelTextScaled() : item.getExchangePriceLabelTextScaled());
        int width = Util.getStringWidth(FontManager.getRunescapeSmallFont(), price);
        return getAvailableTextWidth() - (width == 0 ? 0 : width + SHADOW_RESERVE + NAME_RIGHT_GAP);
    }

    /**
     * The whole name where it fits, the poison suffix dropped where it does not, and an ellipsis where even that
     * is too wide. Only the quantity shares the name's line, so a value landing later never changes it.
     */
    private String fitName() {
        Font nameFont = FontManager.getRunescapeBoldFont();
        int availableNameWidth = getAvailableTextWidth() - quantityWidth();

        String name = item.getName();
        if (Util.getStringWidth(nameFont, name) > availableNameWidth) {
            // Only remove known-redundant suffixes (poison variants shown on icon)
            name = name.replaceAll("\\s*\\(p\\+?\\+?\\)", "").trim();
        }
        return Util.truncateToFit(nameFont, name, availableNameWidth);
    }

    /**
     * Loot and Beam (N4): what this row is worth right now, or null when there is nothing to value - the
     * "Nothing" row, a "Not sold" row, a 0 gp row, and every row while the panel is showing high-alch prices
     * (that column is the wiki's own and is unchanged by N4).
     */
    @Nullable private DropValues.Value gpValue() {
        if (config == null || config.priceType() == PriceType.HA) {
            return null;
        }
        return values.valueOf(item);
    }

    public WikiItemPanel(WikiItem item, LootAndBeamConfig config, boolean showSeparator, OkHttpClient okHttpClient,
            JButton percentButton) {
        this(item, config, showSeparator, okHttpClient, percentButton, null);
    }

    public WikiItemPanel(WikiItem item, LootAndBeamConfig config, boolean showSeparator, OkHttpClient okHttpClient,
            JButton percentButton, ItemRowActions actions) {
        this(item, config, showSeparator, okHttpClient, percentButton, actions, null);
    }

    // Loot and Beam (N4): the lookup's values, so the row's second line can show what the drop is worth.
    public WikiItemPanel(WikiItem item, LootAndBeamConfig config, boolean showSeparator, OkHttpClient okHttpClient,
            JButton percentButton, ItemRowActions actions, DropValues.Values values) {
        this.values = values == null ? DropValues.Values.EMPTY : values;
        this.item = item;
        this.config = config;

        this.imageUrl = item.getImageUrl();
        this.itemName = item.getName();
        this.okHttpClient = okHttpClient;

        this.percentBtn = percentButton;
        this.actions = actions;
        badgeLabel.setFont(FontManager.getRunescapeSmallFont());
        badgeLabel.setForeground(ColorScheme.TEXT_COLOR);
        badgeLabel.setIconTextGap(4);

        itemName = fitName();

        // Loot and Beam (fixes 2026-09-17), OPEN-ITEMS 1.12: the same listener, held so removeNotify can take
        // it off the toolbar's button when this row leaves the screen.
        percentButton.addItemListener(percentListener);
        listeningToPercent = true;

        setBorder(new EmptyBorder(0, 0, 5, 0));
        setLayout(new BorderLayout());
        setBackground(bgColor);

        JPanel container = new JPanel(new BorderLayout());

        JPanel paddingContainer = new JPanel(new BorderLayout());
        int padding = 2;
        paddingContainer.setBorder(new EmptyBorder(padding, padding, padding, padding));

        if (showSeparator)
            container.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, ColorScheme.DARK_GRAY_COLOR));
        paddingContainer.setBackground(bgColor);

        paddingContainer.add(buildImagePanel(), BorderLayout.WEST);
        paddingContainer.add(buildLines());

        container.add(paddingContainer);

        // Loot and Beam: the right end of the row - the Set beam button, then the wiki icon. Transparent, so
        // the row's background (and the hover colour behind it) shows through exactly as the icon alone did.
        JPanel rightEnd = new JPanel();
        rightEnd.setLayout(new BoxLayout(rightEnd, BoxLayout.X_AXIS));
        rightEnd.setOpaque(false);
        if (hasSetBeamButton()) {
            // The row's hook, with the button's own position rather than a click point: what the hook opens
            // stands beside the button that asked for it. The name is the item's full name, never the
            // truncated label.
            rightEnd.add(setBeamButton(btn -> actions.onItemClicked(item.getName(), btn, 0, btn.getHeight())));
        }
        if (hasLinkIcon()) {
            // Loot and Beam: the row itself (and its Set beam button) now opens the builder, so the wiki page
            // lives on this link icon at the very end of the row.
            JLabel linkLabel = new JLabel(EXTERNAL_LINK_ICON);
            linkLabel.setToolTipText("Open the wiki page");
            linkLabel.setBorder(new EmptyBorder(0, 2, 0, 4));
            linkLabel.setAlignmentY(Component.CENTER_ALIGNMENT);
            Util.showHandCursorOnHover(linkLabel);
            linkLabel.addMouseListener(new MouseAdapter() {
                @Override public void mouseClicked(MouseEvent evt) {
                    openWikiPage();
                }
            });
            rightEnd.add(linkLabel);
        }
        if (rightEnd.getComponentCount() > 0) {
            container.add(rightEnd, BorderLayout.EAST);
        }

        rarityLabel.setFont(FontManager.getRunescapeSmallFont());
        rarityLabel.setForeground(rarityColour(config, item.getRarity()));

        priceLabel.setFont(FontManager.getRunescapeSmallFont());
        // Loot and Beam (N7, bands replaced by N8): the price label's colour is not one colour any more - it
        // is the band the VALUE on the row falls in (GpFormat.tierColour), so it is set by setPriceLabelText
        // with the text it goes with, and re-set from there whenever a value lands on a row that is already
        // drawn. Setting it here as well would paint over the band, because buildRightPanel above has run.
        // Loot and Beam (N10): and it is only a FIGURE that is banded - a word in that slot is WORD_COLOUR,
        // which is one more reason the colour belongs with the text and not here (see valueColour below).

        if (actions != null || !config.disableItemsLinks()) {
            Util.showHandCursorOnHover(container);
            container.addMouseListener(new MouseAdapter() {
                @Override public void mouseClicked(MouseEvent evt) {
                    if (actions != null) {
                        // Loot and Beam: a left-click anywhere on the row is the same door as its Set beam
                        // button; the link icon at the right is the one part of the row that still opens the
                        // wiki page.
                        if (SwingUtilities.isLeftMouseButton(evt)) {
                            // The click's own component and point go with the name, so whatever the hook opens
                            // can stand where the pointer is.
                            actions.onItemClicked(item.getName(), (Component) evt.getSource(), evt.getX(), evt.getY());
                        }
                        return;
                    }
                    openWikiPage();
                }

                @Override public void mouseEntered(MouseEvent evt) {
                    setBackground(hoverColor);
                    paddingContainer.setBackground(hoverColor);
                    linesPanel.setBackground(hoverColor);
                    imageContainer.setBackground(hoverColor);
                }

                @Override public void mouseExited(MouseEvent evt) {
                    setBackground(bgColor);
                    paddingContainer.setBackground(bgColor);
                    linesPanel.setBackground(bgColor);
                    imageContainer.setBackground(bgColor);
                }
            });
            if (actions != null) {
                // Loot and Beam: the badge's tooltip registers it with ToolTipManager, which makes the label a
                // mouse target, so clicks and hover on the badge line would stop there instead of reaching the
                // row listener above. Forward them to the container as if the label were transparent.
                badgeLabel.addMouseListener(new MouseAdapter() {
                    @Override public void mouseClicked(MouseEvent evt) {
                        forward(evt);
                    }

                    @Override public void mouseEntered(MouseEvent evt) {
                        forward(evt);
                    }

                    @Override public void mouseExited(MouseEvent evt) {
                        forward(evt);
                    }

                    private void forward(MouseEvent evt) {
                        container.dispatchEvent(SwingUtilities.convertMouseEvent(badgeLabel, evt, container));
                    }
                });
            }
        }
        container.setToolTipText(rowTip());

        add(container);
        refreshBadge();
    }

    /**
     * Loot and Beam (F20): the door to the beam builder. Same name, same hook, same answer as a click
     * anywhere else on the row - spelled out, because a plain row click is not a thing anyone expects to
     * change what an item does in the world, and because the row also has a wiki icon that does something
     * else. Sized from its own text and given its own border, so it measures the same under RuneLite's look
     * and feel and under a test's: the row's width arithmetic above depends on it.
     *
     * <p>Loot and Beam (hub 2026-09-17): {@code static}, and the press is handed in, because the item's
     * sources view puts the same button in its own header ({@code ItemSourcesPanel.buildHeader}) - the same
     * text, the same tool tip, the same fifteen properties, which were written out twice.
     *
     * @param onPressed what a press does, given the button itself so what it opens can stand beside it
     */
    static JButton setBeamButton(Consumer<JButton> onPressed) {
        JButton btn = new JButton(SET_BEAM_TEXT);
        btn.setFont(FontManager.getRunescapeSmallFont());
        btn.setToolTipText(SET_BEAM_TOOLTIP);
        btn.setForeground(ColorScheme.TEXT_COLOR);
        btn.setBackground(ColorScheme.DARKER_GRAY_HOVER_COLOR);
        btn.setFocusPainted(false);
        btn.setMargin(new Insets(0, 0, 0, 0));
        btn.setBorder(BorderFactory.createLineBorder(ColorScheme.BORDER_COLOR));
        Dimension size = new Dimension(SET_BEAM_BUTTON_WIDTH, SET_BEAM_BUTTON_HEIGHT);
        btn.setPreferredSize(size);
        btn.setMinimumSize(size);
        btn.setMaximumSize(size);
        btn.setAlignmentY(Component.CENTER_ALIGNMENT);
        Util.showHandCursorOnHover(btn);
        btn.addActionListener(evt -> onPressed.accept(btn));
        return btn;
    }

    /**
     * Loot and Beam: the wiki page this row's icon opens. Behind a method so a test can prove the icon still
     * opens the right page without a browser window opening on whoever is running the tests.
     */
    protected void openWikiPage() {
        String wikiUrl = WikiScraper.getWikiUrl(item.getName());
        try {
            // Plugin Hub requires LinkBrowser over Desktop#browse. It can still throw
            // IllegalArgumentException on a malformed URL built from a wiki item name,
            // which upstream's URL/URI conversion also threw, so keep swallowing it.
            LinkBrowser.browse(wikiUrl);
        } catch (Exception e) {
        }
    }

    /**
     * Loot and Beam: shows or hides the beam badge (swatch + beam name) as a third line under the rarity,
     * from the row hook's current answer. Called on construction and whenever assignments change.
     */
    void refreshBadge() {
        String text = actions != null ? actions.badgeText(item.getName()) : null;
        boolean show = text != null;
        if (show) {
            badgeLabel.setIcon(ItemRowActions.swatch(actions.badgeColor(item.getName())));
            badgeLabel.setText(Util.truncateToFit(FontManager.getRunescapeSmallFont(), text, getAvailableTextWidth() - 20));
            badgeLabel.setToolTipText(actions.badgeTip(item.getName(), text));
        }
        if (show != badgeShown) {
            badgeShown = show;
            linesPanel.setLayout(new GridLayout(show ? 3 : 2, 1));
            if (show) {
                linesPanel.add(badgeLabel);
            } else {
                linesPanel.remove(badgeLabel);
            }
            linesPanel.revalidate();
            linesPanel.repaint();
        }
    }

    private void downloadImage(JLabel imageLabel) {
        try {
            Util.downloadImage(this.okHttpClient, this.imageUrl, (image) -> {
                BufferedImage img = item.isNoted() ? Util.getNotedImg(image) : image;
                imageLabel.setIcon(new ImageIcon(img));
                imageContainer.setBorder(new EmptyBorder(0, 5, 0, Math.max(30 - image.getWidth(), 5)));
            }, () -> {
                // No such picture on the wiki: an empty cell as wide as a picture, not a spinner for ever.
                imageLabel.setIcon(null);
                imageContainer.setBorder(new EmptyBorder(0, 5, 0, 30));
            });
        } catch (Exception error) {
            log.error("Failed to download item image", error);
        }
    }

    private JPanel buildImagePanel() {
        imageContainer.setSize(30, imageContainer.getHeight());
        JLabel imageLabel = new JLabel();
        // Loot and Beam (hub 2026-09-17): the note below corrected - the Thumbnails probes it named are gone.
        // Loot and Beam: this getResource( STAYS. IconTextField.Icon.LOADING_DARKER is loading_spinner_darker.gif,
        // an ANIMATED GIF, and ImageIO - what ImageUtil.loadImageResource reads through - returns a SINGLE FRAME,
        // so swapping it would freeze the spinner. This is a spinner resource; ui/Thumbnails.java now reads its
        // own PNGs through one getResourceAsStream read. See docs/hub-prep-2026-09-07.md section 5.2.
        imageLabel.setIcon(new ImageIcon(IconTextField.class.getResource(IconTextField.Icon.LOADING_DARKER.getFile()))); // set
                                                                                                                         // loading
                                                                                                                         // icon

        // Loot and Beam: called straight, not on a raw Thread per row. downloadImage only builds a Request
        // and enqueues it on the shared OkHttpClient (which never blocks the caller) and its callback hops to
        // the EDT itself, so the thread this used to start had nothing to do but start and die - one thread
        // per drop row, up to a few hundred on a big table. GridItem.java already calls it this way.
        downloadImage(imageLabel);

        imageLabel.setSize(35, imageLabel.getWidth());

        imageContainer.add(imageLabel, BorderLayout.WEST);
        imageContainer.setSize(30, imageContainer.getHeight());
        imageContainer.setBackground(bgColor);
        return imageContainer;
    }

    /** The name and the quantity on one line, the rate and the value on the next; the badge gets its own. */
    private JPanel buildLines() {
        linesPanel.setBorder(new EmptyBorder(2, 2, 2, 0));
        linesPanel.setBackground(bgColor);

        itemNameLabel.setText(itemName);
        itemNameLabel.setBorder(new EmptyBorder(0, 0, 3, 0));
        itemNameLabel.setFont(FontManager.getRunescapeBoldFont());

        setRarityLabelText();
        setQuantityLabelText();
        quantityLabel.setFont(FontManager.getRunescapeSmallFont());
        quantityLabel.setBorder(new EmptyBorder(0, 0, 3, QUANTITY_RIGHT));

        setPriceLabelText();
        // Loot and Beam (N9): the one pixel the shadow needs, on the two sides it is drawn towards.
        priceLabel.setBorder(new EmptyBorder(0, 0, SHADOW_ROOM, SHADOW_ROOM));

        linesPanel.add(line(itemNameLabel, quantityLabel));
        linesPanel.add(line(rarityLabel, priceLabel));
        return linesPanel;
    }

    private static JPanel line(JLabel left, JLabel right) {
        JPanel line = new JPanel(new BorderLayout(NAME_RIGHT_GAP, 0));
        line.setOpaque(false);
        right.setHorizontalAlignment(JLabel.RIGHT);
        line.add(left);
        line.add(right, BorderLayout.EAST);
        return line;
    }

    void setQuantityLabelText() {
        if (config != null && !config.showQuantity()) {
            quantityLabel.setText("");
            return;
        }

        Font font = FontManager.getRunescapeSmallFont();
        int nameWidth = Util.getStringWidth(FontManager.getRunescapeBoldFont(), itemName);
        int availableWidth = getAvailableTextWidth() - nameWidth - NAME_RIGHT_GAP;

        String fullText = item.getQuantityLabelText();
        String shortText = item.getQuantityLabelTextShort();
        String minText = item.getQuantityValueText();

        String text = Util.fitText(font, new String[]{fullText, shortText, minText}, availableWidth);
        quantityLabel.setText(text);

        if (!text.equals(fullText)) {
            quantityLabel.setToolTipText(fullText);
        }
    }

    private String rowTip() {
        String name = itemName.endsWith("…") ? item.getName() : null;
        if (rarityLabel.getText().endsWith("*") && item.getRarityStr().contains(";")) {
            name = (name == null ? "" : name + ", ") + item.getRarityStr();
        }
        return Util.rowTip(name, item.getNote());
    }

    void setRarityLabelText() {
        String rate = item.getRarityLabelText(percentBtn.isSelected());
        // Two rates ("1/409.6; 1/208") that would run into the price: the first alone, and both on hover.
        if (rate.contains(";") && item.getRarity() >= 0
                && Util.getStringWidth(FontManager.getRunescapeSmallFont(), rate) > rateWidth()) {
            rate = Util.convertDecimalToFraction(item.getRarity()) + "*";
        }
        rarityLabel.setText(rate);
        if (config != null && !config.showRarity()) {
            rarityLabel.setText("");
        }
    }

    /**
     * Loot and Beam (N4): re-reads the row's gp value from a newly resolved side map and re-labels the second
     * line in place - no rebuild, so no picture is downloaded twice.
     *
     * <p>Public so it can be pinned from {@code com.lootandbeam.lookup}, where the row tests live -
     * the same reason {@code LookupPanel.buildSortMenu} and {@code TableResultsPanel.mergeByValue} are.
     */
    public void refreshValue(DropValues.Values values) {
        this.values = values == null ? DropValues.Values.EMPTY : values;
        setRarityLabelText();
        Component container = getComponentCount() > 0 ? getComponent(0) : null;
        if (container instanceof JComponent) {
            ((JComponent) container).setToolTipText(rowTip());
        }
        setPriceLabelText();
        // The row is on screen and the value label may be wider than the layout last measured.
        revalidate();
        repaint();
    }

    void setPriceLabelText() {
        priceLabel.setText("");
        priceLabel.setToolTipText(null);
        // Loot and Beam (N7, N10): an empty slot has no figure in it, so it starts at the word colour - the
        // empty "Nothing" row and a row with the value switched off both END there, and an empty label shows
        // no ink either way; each branch below paints the band of the figure it actually puts there over the
        // top.
        setPriceLabelColour("", 0);
        // Loot and Beam (N4): the second line of the row is the drop's VALUE - RuneLite's guide price for
        // one, times the quantity - in the compact format, where the orange boxes of the user's picture were.
        // The tool tip carries the exact unit price, the quantity and which of the two sources answered.
        final DropValues.Value value = config != null && config.showPrice() ? gpValue() : null;
        if (value != null) {
            // Loot and Beam (N10): the text and the figure it was printed from, handed over together - this is
            // the branch where a number has just been through GpFormat.compact, so what lands in the slot is a
            // figure by construction and the band is what paints it.
            final String compact = value.compact();
            priceLabel.setText(compact);
            priceLabel.setToolTipText(value.tooltip());
            // Loot and Beam (N7): the band of what the row is worth - the wiki's own column included, because
            // the colour describes the number on the row and not which source answered for it.
            setPriceLabelColour(compact, value.value());
            return;
        }
        if (config != null && config.showPrice()) {
            String text = config.priceType() == PriceType.HA
                    ? item.getAlchemyPriceLabelTextScaled() : item.getExchangePriceLabelTextScaled();
            String preciseText = config.priceType() == PriceType.HA
                    ? item.getAlchemyPriceLabelTextFull() : item.getExchangePriceLabelTextFull();

            priceLabel.setText(text);
            // Loot and Beam (N7): high alch is the wiki's own alch column (N4 left it alone), and it is banded
            // by the same rule - it is a gp figure like any other. The GE side never reaches here with a
            // figure to band: gpValue() has already fallen back to the wiki column, so what is left is the
            // "Not sold" / 0 gp / "Nothing" row.
            // Loot and Beam (N10): and THAT is the branch the user pointed at - the text WikiItem hands over
            // here is a figure on the alch side and a word ("Not sold", or "" for the "Nothing" row) on the
            // GE side, so the text goes with the figure and valueColour decides which of the two it is.
            setPriceLabelColour(text,
                    config.priceType() == PriceType.HA ? Math.max(item.getAlchemyPrice(), 0) : 0);

            if (!text.equals(preciseText)) {
                priceLabel.setToolTipText(preciseText);
            }
        }
    }

    /**
     * Loot and Beam (N8): paints the price label in the band {@code shown} gp falls in - "Value colour (under
     * 100k)" below {@link GpFormat#TIER_WHITE}, then the 100k band and the 10m band. One place, so the row and
     * its re-label can never disagree.
     *
     * <p>Loot and Beam (N9): all THREE band colours are config items, and all three are read HERE, every time a
     * label is painted - never cached in a field at construction. A colour changed in RuneLite's config panel
     * reaches the rows through {@code LootAndBeamPlugin.onConfigChanged}, which rebuilds the Drops tab for these
     * keys exactly as it does for every other forked-panel key.
     *
     * <p>Loot and Beam (N10): and the band is for a FIGURE. {@code text} is what is going into the slot, so a
     * word goes in grey - see {@link #valueColour(String, long, Color, Color, Color)}.
     */
    private void setPriceLabelColour(String text, long shown) {
        if (config == null) {
            return;
        }
        priceLabel.setForeground(valueColour(text, shown, config.priceColor(), config.valueColourMid(),
                config.valueColourHigh()));
    }

    /**
     * Loot and Beam (N10): what a value slot showing {@code text} is painted in - the band colour of the figure
     * {@code shown}, or {@link #WORD_COLOUR} when {@code text} is a WORD and there is no figure in it to band.
     *
     * <p>The user, on seeing the bands live (2026-09-14): "the colors look great except the ones that are words
     * like Not sold please put those as a dull gray color with the black outline". A band colour says how much
     * something is worth; "Not sold" is not worth a small amount, it is not a number at all, and painting it in
     * the bottom band's yellow said the opposite of what it means. It reads now as what it is - a note beside
     * the figures rather than one of them.
     *
     * <p>The rule is here, and it is {@code static}, because the GRID says the same thing in its tool tip
     * ({@code GridItem.setTooltipText}): one decision, one grey, two views that cannot drift apart. It leaves
     * {@link GpFormat} alone - the digits and the bands are the same rule they were.
     *
     * @param text      the text going into the slot; null reads as a word
     * @param shown     the figure it was printed from, where it was printed from one - ignored for a word
     * @param under100k the bottom band's colour, as {@link GpFormat#tierColour(long, Color, Color, Color)} takes it
     * @param mid       the middle band's colour
     * @param high      the top band's colour
     */
    public static Color valueColour(String text, long shown, Color under100k, Color mid, Color high) {
        return isFigure(text) ? GpFormat.tierColour(shown, under100k, mid, high) : WORD_COLOUR;
    }

    /**
     * Loot and Beam (hub 2026-09-17): what a rarity is painted in - the user's own common / rare / super-rare
     * colours, by the thresholds this fork has always used (1/100 is rare, 1/1000 is super rare, and a rarity
     * nothing could read is common). The rule is here, beside {@link #valueColour}, because a drop row, a grid
     * cell's tool tip ({@code GridItem}) and the item's sources view ({@code ItemSourcesPanel}) all say it:
     * one ladder, three views that cannot drift apart. Each of them keeps its own MOMENT - the row and the
     * cell work their colour out as they are built, a source row as it lays its rarity out.
     *
     * @param config the user's colours; null (a panel built with no config) is the client's plain text colour
     * @param rarity the drop's chance, as the wiki gave it; zero or less is a rarity that could not be read
     */
    static Color rarityColour(LootAndBeamConfig config, double rarity) {
        if (config == null) {
            return ColorScheme.TEXT_COLOR;
        }
        if (rarity <= 0) {
            return config.commonColor();
        }
        if (rarity <= 0.001) {
            return config.superRareColor();
        }
        return rarity <= 0.01 ? config.rareColor() : config.commonColor();
    }

    /**
     * Loot and Beam (N10): was this text printed from a NUMBER, or is it a word?
     *
     * <p>The question the rule asks is provenance - the slot shows a figure when a value went through a
     * formatter to produce it - and this asks that question of the TEXT rather than of the caller, because the
     * caller does not always know the answer. One of the two branches of {@link #setPriceLabelText()} does: a
     * value has just been through {@link GpFormat#compact(long)} there. The other is handed a finished string by
     * {@link com.lootandbeam.lookup.osrswiki.WikiItem}, which decides inside itself whether to print the figure
     * or to say {@code "Not sold"} (or nothing at all, for the wiki's "Nothing" row). Deciding it again out here
     * - by repeating those conditions, or by matching the words WikiItem uses today - is exactly what goes stale:
     * a word added there tomorrow would come back through this branch and be painted as a 0 gp figure, in the
     * bottom band's yellow, which is the bug the user is looking at.
     *
     * <p>A digit cannot reach this slot except out of a formatter - {@link GpFormat#compact(long)},
     * {@code Util.rsScaledPrice} or the {@code NumberFormat} inside {@code WikiItem} - so "does a digit stand in
     * it" IS "was it produced from a value", and it answers for text nobody has written yet. In the compact
     * branch the two readings agree by construction: every string {@link GpFormat#compact(long)} returns carries
     * digits. {@link Character#isDigit(char)} and not {@code '0' <= c <= '9'}, because {@code WikiItem} formats
     * through the DEFAULT locale and a locale can number in digits that are not the Arabic ones.
     *
     * <p>Empty is a word: there is no figure in it, it is the "Nothing" row and the value-switched-off row, and
     * a colour on an empty label is ink nobody sees either way.
     *
     * <p>Where the reading stops (N10 checker, 2026-09-14): it is the text that is asked, so a word that
     * happens to CARRY a digit - "F2P only", "Tier 2 drop" - would read as a figure and be banded. No string
     * this slot can be given today is such a word (the catalogue is in the wave note: the value's compact
     * label, {@code Util.rsScaledPrice}, {@code WikiItem}'s own gp columns, "Not sold" and ""), so nothing is
     * mispainted now; if one is ever added, the answer is to hand the provenance DOWN from
     * {@link com.lootandbeam.lookup.osrswiki.WikiItem} - to have it say whether it printed a figure - and not
     * to start matching words here, which is the staleness this rule exists to avoid.
     */
    public static boolean isFigure(String text) {
        if (text == null) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            if (Character.isDigit(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Loot and Beam (fixes 2026-09-17), OPEN-ITEMS 1.12: the row takes its listener off the toolbar's percent
     * button on the way out. {@code SwingUtil.fastRemoveAll} - which is how every rebuild of the Drops tab
     * takes the old table down - calls this on every child it removes, so one rebuild now hands back exactly
     * the listeners it added.
     */
    @Override public void removeNotify() {
        if (listeningToPercent && percentBtn != null) {
            percentBtn.removeItemListener(percentListener);
            listeningToPercent = false;
        }
        super.removeNotify();
    }

    /** And puts it back if the same row is shown again, so a re-added row still obeys the toggle. */
    @Override public void addNotify() {
        super.addNotify();
        if (!listeningToPercent && percentBtn != null) {
            percentBtn.addItemListener(percentListener);
            listeningToPercent = true;
        }
    }

    /**
     * Loot and Beam (fixes 2026-09-17), OPEN-ITEMS 1.21: the value label, and the one thing it does that a
     * plain {@link JShadowedLabel} does not - it keeps its shadow across a look-and-feel change.
     *
     * <p>{@code JShadowedLabel} installs its shadow-painting UI in its own constructor and nowhere else.
     * RuneLite switches theme by calling {@code SwingUtilities.updateComponentTreeUI}, which asks every
     * component to {@code updateUI()}, and {@code JLabel.updateUI()} installs the look and feel's PLAIN label
     * UI - so the black shadow behind every value on screen disappeared until the next lookup rebuilt the
     * rows. Re-installing the UI the constructor gave us is the whole fix; the UI class itself is not public,
     * which is why it is kept rather than made again.
     */
    private static final class ValueLabel extends JShadowedLabel {
        /** Null only while {@link JLabel}'s own constructor is running - see {@link #updateUI()}. */
        private final LabelUI shadowUI;

        private ValueLabel() {
            super();
            shadowUI = getUI();
        }

        @Override public void updateUI() {
            if (shadowUI == null) {
                // JLabel's constructor calls updateUI before JShadowedLabel's own constructor has installed
                // anything: there is no shadow UI to keep yet, and the next line of that constructor is the
                // one that installs it.
                super.updateUI();
                return;
            }
            setUI(shadowUI);
        }
    }
}
