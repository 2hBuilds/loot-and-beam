/*
 * Loot and Beam addition to the forked Loot Lookup views (not part of upstream loot-lookup-plugin).
 * Licensed under the same BSD-2 terms as the rest of this package; see LICENSE-loot-lookup.txt.
 */
package com.lootandbeam.lookup.views;

import com.lootandbeam.LootAndBeamConfig;
import com.lootandbeam.lookup.osrswiki.DropSource;
import com.lootandbeam.lookup.osrswiki.WikiScraper;
import com.lootandbeam.lookup.utils.Util;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.ItemListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import javax.annotation.Nullable;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.PluginPanel;
import net.runelite.client.ui.components.IconTextField;
import okhttp3.OkHttpClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import lombok.Getter;

/**
 * The other half of the lookup (contract N6c, 2026-09-13): a drop table read backwards. Where
 * {@link TableResultsPanel} shows what one monster drops, this shows what drops one item - the wiki's own
 * sources table for the item, parsed by {@link WikiScraper#parseItemSources} into {@link DropSource} rows.
 *
 * <p><b>What it shows.</b> A header with the item's picture, its name and the same <b>Set beam</b> button
 * every drop row carries - the whole point of looking an item up in this plugin is usually to give it a beam,
 * and the item is right there. Under it a count line, and then one row per source, MOST COMMON FIRST: the
 * source's name in the bold font, its combat level in grey, how many drop at a time, and the rarity in the
 * user's own common / rare / super-rare colours, obeying the toolbar's percent toggle exactly as a drop row
 * does. A click anywhere on a row is a monster lookup for that source ({@link SourceClick}), so an item's
 * page and a monster's page are one step apart in either direction.
 *
 * <p><b>What it refuses.</b> At most {@value #MAX_ROWS} rows are built, however many the page carried: a
 * common item has hundreds of sources, every row is a Swing component in a sidebar, and a list nobody can
 * read to the end is not worth the frames. The count line says so ("shown 200 of 289"). The wiki caps very
 * long lists on its own too, and where the page said its list is not exhaustive the count line's tool tip
 * carries the page's link to the full one.
 *
 * <p><b>The width rule.</b> Every row is laid out in {@value #ROW_WIDTH} px - the sidebar column less the
 * lookup panel's own border - and the panel's scroll pane never scrolls sideways, so a row that asks for
 * more is a row with something cut off. The name is the part that gives way, with the whole name in the
 * row's tool tip. {@code ItemSourcesPanelTest} pins it at the widest real names.
 */
public class ItemSourcesPanel extends JPanel {
	private static final Logger log = LoggerFactory.getLogger(ItemSourcesPanel.class);

	/** As many rows as this view will ever build, however long the wiki's list is. */
	public static final int MAX_ROWS = 200;

	/**
	 * What the header's picture cell says once the download has ended without a picture (OPEN-ITEMS 1.9).
	 * Public because it is the contract - the test reads the cell by it.
	 */
	public static final String NO_PICTURE_TOOLTIP = "The wiki had no picture for this item";

	/** The sidebar's 225 px column less the 6 px border each side of the lookup panel this hangs inside. */
	private static final int ROW_WIDTH = PluginPanel.PANEL_WIDTH - 2 * PluginPanel.BORDER_OFFSET;

	/** The header's picture cell: a fixed box, so a big wiki picture cannot widen the header. */
	private static final int PICTURE_WIDTH = 40;
	private static final int PICTURE_HEIGHT = 36;

	/** The header's button is {@link WikiItemPanel}'s own, so the header is laid out around its width. */
	private static final int SET_BEAM_RESERVED_WIDTH = WikiItemPanel.SET_BEAM_BUTTON_WIDTH + 6;

	/** A row's own fixed costs: 2 px of padding each side and 2 px of cell border each side. */
	private static final int ROW_HORIZONTAL_PADDING = 10;
	/** The least space between the name and the level/quantity column, so they never visually touch. */
	private static final int NAME_RIGHT_GAP = 6;

	private static final Color BG_COLOR = ColorScheme.DARKER_GRAY_COLOR;
	private static final Color HOVER_COLOR = BG_COLOR.brighter();
	private static final Color HEADER_BG_COLOR = ColorScheme.DARKER_GRAY_COLOR.darker();

	/**
	 * What a click on a source row does: look that monster up. The level is the combat-level hint the monster
	 * lookup already takes for choosing which drop-table tab to open (0 = no hint), which is why it is here
	 * and not looked up again.
	 *
	 * <p>A seam inside this package - {@link LookupPanel#itemSources()} is the view, and that panel is the one
	 * thing that implements this: a click runs its own monster lookup for the source, with this level.
	 * Public only because the panel's tests live in {@code com.lootandbeam.lookup}, the same reason
	 * {@link WikiItemPanel#refreshValue} and {@code LookupPanel.buildSortMenu} are public.
	 */
	public interface SourceClick {
		void onSourceClicked(String sourceName, int combatLevel);
	}

	/**
	 * The item these sources are for - the name the header shows and the Set beam button hands the hook.
	 *
	 * <p>The four readers below are public for the same reason {@link WikiItemPanel#refreshValue} is: the
	 * rules they answer for (the cap, the order, the count line) are pinned by tests in
	 * {@code com.lootandbeam.lookup}, and the dev bridge's {@code state.itemSources} answers out of them too.
	 */
	@Getter private final String itemName;
	private final DropSource[] shown;
	private final int total;
	private final LootAndBeamConfig config;
	private final OkHttpClient okHttpClient;
	private final JButton percentBtn;
	private final ItemRowActions actions;
	private final SourceClick sourceClick;

	private final JLabel countLabel = new JLabel();
	private final List<SourceRow> rows = new ArrayList<>();
	private final ItemListener percentListener = evt -> refreshRarityLabels();
	private boolean listeningToPercent;

	public ItemSourcesPanel(String itemName, DropSource[] sources, LootAndBeamConfig config,
		OkHttpClient okHttpClient, JButton percentButton, ItemRowActions actions, SourceClick sourceClick) {
		this(itemName, DropSource.Table.of(sources), config, okHttpClient, percentButton, actions, sourceClick);
	}

	/**
	 * The whole answer from one item page: its rows, its own picture and its "there are more of these" note.
	 *
	 * @param itemName      the item as the user asked for it - the name the Set beam button hands the hook
	 * @param table         what {@code WikiTables#sources} answered; null is an empty page
	 * @param percentButton the toolbar's rarity toggle; this panel listens to it while it is on screen
	 * @param actions       the row hook; null draws no Set beam button (upstream Loot Lookup has no beams)
	 * @param sourceClick   what a row click does; null makes the rows plain, unclickable text
	 */
	public ItemSourcesPanel(String itemName, DropSource.Table table, LootAndBeamConfig config,
		OkHttpClient okHttpClient, JButton percentButton, ItemRowActions actions, SourceClick sourceClick) {
		DropSource.Table answered = table == null ? DropSource.Table.EMPTY : table;
		this.itemName = itemName == null ? "" : itemName;
		this.config = config;
		this.okHttpClient = okHttpClient;
		this.percentBtn = percentButton;
		this.actions = actions;
		this.sourceClick = sourceClick;

		DropSource[] ordered = mostCommonFirst(answered.getSources());
		this.total = ordered.length;
		this.shown = ordered.length > MAX_ROWS ? Arrays.copyOf(ordered, MAX_ROWS) : ordered;

		setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
		setBackground(BG_COLOR);
		setBorder(new EmptyBorder(0, 0, 5, 0));

		add(buildHeader(answered.getImageUrl()));
		add(buildCountLine(answered));

		JPanel rowsPanel = new JPanel();
		rowsPanel.setLayout(new BoxLayout(rowsPanel, BoxLayout.Y_AXIS));
		rowsPanel.setBackground(BG_COLOR);
		for (DropSource source : shown) {
			SourceRow row = new SourceRow(source);
			rows.add(row);
			rowsPanel.add(row);
		}
		add(rowsPanel);

		if (percentBtn != null) {
			// One listener for the whole view, not one per row: the button is the toolbar's and outlives
			// every lookup, so a listener per row would pile up on it lookup after lookup. Taken off again
			// in removeNotify, when this view leaves the screen.
			percentBtn.addItemListener(percentListener);
			listeningToPercent = true;
		}
	}

	/**
	 * Rarest last: the order a player reads this list in is "who should I kill", and that is the common end.
	 * A row whose rarity the parser could not read goes to the bottom rather than pretending to be certain.
	 */
	private static DropSource[] mostCommonFirst(DropSource[] sources) {
		DropSource[] ordered = sources.clone();
		Arrays.sort(ordered, Comparator
			.comparingDouble((DropSource source) -> source.getRarity() < 0 ? -1.0 : source.getRarity())
			.reversed()
			.thenComparing(DropSource::getDisplayName));
		return ordered;
	}

	// ---------------------------------------------------------------- the header

	private JPanel buildHeader(@Nullable String pageImageUrl) {
		JPanel header = new JPanel(new BorderLayout());
		header.setBackground(HEADER_BG_COLOR);
		header.setBorder(new EmptyBorder(3, 2, 3, 2));

		JPanel left = new JPanel();
		left.setLayout(new BoxLayout(left, BoxLayout.X_AXIS));
		left.setOpaque(false);
		left.add(buildPicture(pageImageUrl));

		boolean withButton = actions != null && !itemName.trim().isEmpty();
		int nameWidth = ROW_WIDTH - PICTURE_WIDTH - 8 - (withButton ? SET_BEAM_RESERVED_WIDTH : 0);
		Font nameFont = FontManager.getRunescapeBoldFont();
		JLabel nameLabel = new JLabel(Util.truncateToFit(nameFont, itemName, nameWidth));
		nameLabel.setFont(nameFont);
		nameLabel.setForeground(ColorScheme.BRAND_ORANGE);
		nameLabel.setAlignmentY(Component.CENTER_ALIGNMENT);
		if (!nameLabel.getText().equals(itemName)) {
			nameLabel.setToolTipText(itemName);
		}
		left.add(nameLabel);

		header.add(left, BorderLayout.WEST);
		if (withButton) {
			// The same door, the same words as a drop row's own button: this item, to the beam builder.
			header.add(WikiItemPanel.setBeamButton(
				button -> actions.onItemClicked(itemName, button, 0, button.getHeight())), BorderLayout.EAST);
		}
		return header;
	}

	/**
	 * The item's picture, downloaded through the fork's own image loading. The URL is the page's own infobox
	 * picture where the parse found one, and the wiki's file-naming convention where it did not.
	 */
	private JPanel buildPicture(@Nullable String pageImageUrl) {
		JPanel container = new JPanel(new BorderLayout());
		container.setOpaque(false);
		Dimension box = new Dimension(PICTURE_WIDTH, PICTURE_HEIGHT);
		container.setPreferredSize(box);
		container.setMinimumSize(box);
		container.setMaximumSize(box);
		container.setBorder(new EmptyBorder(0, 2, 0, 6));

		JLabel image = new JLabel();
		// The same animated spinner every drop row shows while its picture is on the way. See the note in
		// WikiItemPanel#buildImagePanel for why this getResource( stays as it is.
		image.setIcon(new ImageIcon(IconTextField.class.getResource(IconTextField.Icon.LOADING_DARKER.getFile())));
		container.add(image, BorderLayout.WEST);

		String url = pageImageUrl != null && !pageImageUrl.isEmpty()
			? pageImageUrl
			: WikiScraper.getItemImageUrl(itemName);
		try {
			// The failure arm is not optional (OPEN-ITEMS 1.9): this URL is a GUESS whenever the page
			// carried no infobox picture - the wiki's own file-naming convention for the item's name - and a
			// guess that misses answers 404. With only a success callback the spinner above would go on
			// spinning for as long as the view is open, which reads as "still loading" over a list that is
			// complete. The picture is the one part of this view that is allowed to be missing, so the cell
			// simply empties and says why; the sources under it are untouched.
			Util.downloadImage(okHttpClient, url, picture -> image.setIcon(new ImageIcon(picture)),
				() -> noPicture(image));
		} catch (Exception e) {
			log.error("Failed to download the item picture for '{}'", itemName, e);
		}
		return container;
	}

	/**
	 * The picture cell when the wiki had none to give (OPEN-ITEMS 1.9): the spinner comes down, the cell keeps
	 * its fixed box so the header does not move, and the reason is in the tool tip rather than on the line -
	 * the header has 213 px and this is a footnote, exactly as the count line's own note is. EDT.
	 */
	private void noPicture(JLabel image) {
		image.setIcon(null);
		image.setToolTipText(NO_PICTURE_TOOLTIP);
	}

	// ---------------------------------------------------------------- the count line

	private JPanel buildCountLine(DropSource.Table table) {
		JPanel line = new JPanel(new BorderLayout());
		line.setBackground(BG_COLOR);
		line.setBorder(new EmptyBorder(4, 4, 4, 4));

		countLabel.setFont(FontManager.getRunescapeSmallFont());
		countLabel.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		countLabel.setHorizontalAlignment(JLabel.CENTER);
		countLabel.setText(countText());
		if (table.hasMoreNote()) {
			// The page itself said its list is capped. Said in the tool tip rather than on the line, because
			// the line has 213 px and this is a footnote, not the answer.
			countLabel.setToolTipText("The wiki says this list is not exhaustive: " + table.getMoreUrl());
		}
		line.add(countLabel, BorderLayout.CENTER);
		return line;
	}

	private String countText() {
		if (total == 0) {
			return "No sources";
		}
		if (shown.length < total) {
			return "shown " + shown.length + " of " + total;
		}
		return total == 1 ? "1 source" : total + " sources";
	}

	// ---------------------------------------------------------------- one source

	/**
	 * A source: name over rarity on the left, level over quantity on the right - the drop row's own shape
	 * without the picture, because the wiki's sources table has none and a name is what the row is for.
	 */
	private final class SourceRow extends JPanel {
		private final DropSource source;
		private final JLabel rarityLabel = new JLabel();
		private final JPanel padding = new JPanel(new BorderLayout());
		private final JPanel leftColumn = new JPanel(new GridLayout(2, 1));
		private final JPanel rightColumn = new JPanel(new GridLayout(2, 1));
		/** The room the left column has: the rarity is re-fitted into the same width the name was. */
		private final int textWidth;

		private SourceRow(DropSource source) {
			this.source = source;

			setLayout(new BorderLayout());
			setBackground(BG_COLOR);
			setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, ColorScheme.DARK_GRAY_COLOR));

			Font smallFont = FontManager.getRunescapeSmallFont();
			Font boldFont = FontManager.getRunescapeBoldFont();

			String levelText = source.getSourceLevel().isEmpty() ? "" : "lvl " + source.getSourceLevel();
			// The two "show this column" switches are the drop rows' own, so one lookup does not show a
			// column the other hides.
			String quantityText = config != null && !config.showQuantity()
				? "" : source.getQuantityLabelText();
			int rightWidth = Math.max(Util.getStringWidth(smallFont, levelText),
				Util.getStringWidth(smallFont, quantityText));
			int nameWidth = ROW_WIDTH - ROW_HORIZONTAL_PADDING - rightWidth
				- (rightWidth > 0 ? NAME_RIGHT_GAP : 0);
			this.textWidth = nameWidth;

			String fullName = source.getDisplayName();
			JLabel nameLabel = new JLabel(Util.truncateToFit(boldFont, fullName, nameWidth));
			nameLabel.setFont(boldFont);
			nameLabel.setForeground(ColorScheme.TEXT_COLOR);
			nameLabel.setHorizontalAlignment(JLabel.LEFT);

			rarityLabel.setFont(smallFont);
			// The drop row's own rule, so one lookup's colours mean the same as the other's.
			rarityLabel.setForeground(WikiItemPanel.rarityColour(config, source.getRarity()));
			rarityLabel.setHorizontalAlignment(JLabel.LEFT);
			setRarityLabelText();

			leftColumn.setBackground(BG_COLOR);
			leftColumn.setBorder(new EmptyBorder(2, 2, 2, 2));
			leftColumn.add(nameLabel);
			leftColumn.add(rarityLabel);

			JLabel levelLabel = new JLabel(levelText);
			levelLabel.setFont(smallFont);
			levelLabel.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
			levelLabel.setHorizontalAlignment(JLabel.RIGHT);

			JLabel quantityLabel = new JLabel(quantityText);
			quantityLabel.setFont(smallFont);
			quantityLabel.setForeground(ColorScheme.TEXT_COLOR);
			quantityLabel.setHorizontalAlignment(JLabel.RIGHT);

			rightColumn.setBackground(BG_COLOR);
			rightColumn.setBorder(new EmptyBorder(2, 2, 2, 0));
			rightColumn.add(levelLabel);
			rightColumn.add(quantityLabel);

			padding.setBackground(BG_COLOR);
			padding.setBorder(new EmptyBorder(1, 1, 1, 1));
			padding.add(leftColumn, BorderLayout.WEST);
			padding.add(rightColumn, BorderLayout.EAST);
			add(padding);

			padding.setToolTipText(Util.rowTip(nameLabel.getText().equals(fullName) ? null : fullName, source.getNote()));

			if (sourceClick != null) {
				Util.showHandCursorOnHover(padding);
				padding.addMouseListener(new MouseAdapter() {
					@Override public void mouseClicked(MouseEvent evt) {
						if (SwingUtilities.isLeftMouseButton(evt)) {
							// The name the wiki links to, never the "(Post-quest)" label the row draws, and
							// the level as the tab hint the monster lookup takes.
							sourceClick.onSourceClicked(source.getSourceName(), source.getCombatLevel());
						}
					}

					@Override public void mouseEntered(MouseEvent evt) {
						hover(true);
					}

					@Override public void mouseExited(MouseEvent evt) {
						hover(false);
					}
				});
			}
		}

		private void hover(boolean on) {
			Color colour = on ? HOVER_COLOR : BG_COLOR;
			setBackground(colour);
			padding.setBackground(colour);
			leftColumn.setBackground(colour);
			rightColumn.setBackground(colour);
		}

		private void setRarityLabelText() {
			if (config != null && !config.showRarity()) {
				rarityLabel.setText("");
				return;
			}
			String text = source.getRarityLabelText(percentBtn != null && percentBtn.isSelected());
			rarityLabel.setText(Util.truncateToFit(FontManager.getRunescapeSmallFont(), text, textWidth));
		}

		private void refreshRarity() {
			setRarityLabelText();
			revalidate();
			repaint();
		}
	}

	private void refreshRarityLabels() {
		for (SourceRow row : rows) {
			row.refreshRarity();
		}
	}

	// ---------------------------------------------------------------- what the panel can be asked

	/** How many rows were actually built - never more than {@value #MAX_ROWS}. */
	public int getShownRowCount() {
		return shown.length;
	}

	/** How many sources the page carried, which is not the same thing. */
	public int getTotalSourceCount() {
		return total;
	}

	/** The rows in the order they are drawn, most common first. */
	public String[] getShownSourceNames() {
		String[] names = new String[shown.length];
		for (int i = 0; i < shown.length; i++) {
			names[i] = shown[i].getDisplayName();
		}
		return names;
	}

	/** What the line under the header says: "89 sources", "shown 200 of 289", "No sources". */
	public String getCountText() {
		return countLabel.getText();
	}

	@Override public void addNotify() {
		super.addNotify();
		if (!listeningToPercent && percentBtn != null) {
			percentBtn.addItemListener(percentListener);
			listeningToPercent = true;
		}
	}

	@Override public void removeNotify() {
		if (listeningToPercent && percentBtn != null) {
			percentBtn.removeItemListener(percentListener);
			listeningToPercent = false;
		}
		super.removeNotify();
	}
}
