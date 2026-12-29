package com.lootandbeam.ui;

import com.lootandbeam.lookup.utils.Util;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.event.ActionListener;
import java.awt.image.BufferedImage;
import javax.annotation.Nullable;
import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFormattedTextField;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSlider;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;
import javax.swing.border.EmptyBorder;
import javax.swing.text.DefaultFormatter;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.PluginPanel;

/**
 * Small widget factory shared by the Loot and Beam tabs so every row, header and button looks the same as the
 * rest of the RuneLite sidebar. Everything here is EDT-only and stateless.
 */
final class Ui {
	/** Usable width of a tab's content: the sidebar panel minus its scrollbar. */
	static final int CONTENT_WIDTH = PluginPanel.PANEL_WIDTH;
	/** Swatch colour for a beam that keeps its stock colours (no colour1). */
	static final Color NEUTRAL_SWATCH = ColorScheme.MEDIUM_GRAY_COLOR;

	private Ui() {
	}

	// ---------------------------------------------------------------- colours

	/** Parses RRGGBB / #RRGGBB (the {@code BeamLayer} colour format); null for null, blank or malformed input. */
	@Nullable static Color parseHex(@Nullable String hex) {
		if (hex == null) {
			return null;
		}
		String h = hex.trim();
		if (h.startsWith("#")) {
			h = h.substring(1);
		}
		if (h.length() != 6) {
			return null;
		}
		try {
			return new Color(Integer.parseInt(h, 16));
		} catch (NumberFormatException e) {
			return null;
		}
	}

	/** RRGGBB, no hash - what {@code BeamLayer.color1/color2} store. */
	static String toHex(Color c) {
		return String.format("%02X%02X%02X", c.getRed(), c.getGreen(), c.getBlue());
	}

	static BufferedImage swatchImage(@Nullable Color c, int size) {
		BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		try {
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g.setColor(c == null ? NEUTRAL_SWATCH : c);
			g.fillRoundRect(0, 0, size, size, 3, 3);
			g.setColor(ColorScheme.BORDER_COLOR);
			g.drawRoundRect(0, 0, size - 1, size - 1, 3, 3);
		} finally {
			g.dispose();
		}
		return img;
	}

	static Icon swatch(@Nullable Color c, int size) {
		return new ImageIcon(swatchImage(c, size));
	}

	/**
	 * A copy of {@code src} with a black veil over it. The workbench uses it for the catalogue composites, so a
	 * picture that is only an approximation never looks like a live crop of the world.
	 *
	 * @param amount 0 = untouched, 1 = black
	 */
	static BufferedImage dim(BufferedImage src, float amount) {
		BufferedImage out = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = out.createGraphics();
		try {
			g.drawImage(src, 0, 0, null);
			g.setColor(new Color(0f, 0f, 0f, Math.max(0f, Math.min(1f, amount))));
			g.fillRect(0, 0, src.getWidth(), src.getHeight());
		} finally {
			g.dispose();
		}
		return out;
	}

	// ---------------------------------------------------------------- text

	static JLabel header(String text) {
		JLabel label = new JLabel(text);
		label.setFont(FontManager.getRunescapeBoldFont());
		label.setForeground(ColorScheme.BRAND_ORANGE);
		label.setBorder(new EmptyBorder(6, 0, 2, 0));
		return label;
	}

	static JLabel hint(String text) {
		JLabel label = new JLabel(text);
		label.setFont(FontManager.getRunescapeSmallFont());
		label.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		label.setBorder(new EmptyBorder(2, 0, 2, 0));
		return label;
	}

	static JLabel label(String text) {
		JLabel label = new JLabel(text);
		label.setFont(FontManager.getRunescapeSmallFont());
		label.setForeground(ColorScheme.TEXT_COLOR);
		return label;
	}

	static JLabel bold(String text) {
		JLabel label = new JLabel(text);
		label.setFont(FontManager.getRunescapeBoldFont());
		label.setForeground(ColorScheme.TEXT_COLOR);
		return label;
	}

	/** Truncates with an ellipsis so a label never grows the 225px column. */
	static String fit(Font font, String text, int width) {
		return Util.truncateToFit(font, text == null ? "" : text, Math.max(10, width));
	}

	/** A small caption over a picture (centred, no side padding). */
	static JLabel caption(String text) {
		JLabel label = new JLabel(text, JLabel.CENTER);
		label.setFont(FontManager.getRunescapeSmallFont());
		label.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		return label;
	}

	/**
	 * Sets a small-font label's text truncated to {@code width}, with the full text as its tooltip - the width
	 * rule in one call, for every label whose text comes from a beam name, an effect name or a status line.
	 */
	static void setFitted(JLabel label, @Nullable String text, int width) {
		String full = text == null ? "" : text;
		label.setText(fit(label.getFont() == null ? FontManager.getRunescapeSmallFont() : label.getFont(), full, width));
		label.setToolTipText(full.isEmpty() ? null : full);
	}

	// ---------------------------------------------------------------- controls

	static JButton button(String text, @Nullable String tooltip, ActionListener onClick) {
		JButton b = new JButton(text);
		b.setToolTipText(tooltip);
		b.setFocusPainted(false);
		b.addActionListener(onClick);
		return b;
	}

	/** A compact button for row-level actions (small font, tight margins). */
	static JButton smallButton(String text, @Nullable String tooltip, ActionListener onClick) {
		JButton b = button(text, tooltip, onClick);
		b.setFont(FontManager.getRunescapeSmallFont());
		b.setMargin(new Insets(1, 5, 1, 5));
		return b;
	}

	/**
	 * A 15-px-class button for the controls that live INSIDE a grid cell: no margin at all and the same 2 px
	 * ring {@link #markSelected} draws, so the glyph keeps every pixel the cell can spare and the button does
	 * not change size when it is ringed. {@link #smallButton}'s 5 px side margins would leave nothing to draw
	 * in at this width.
	 */
	static JButton tinyButton(String text, @Nullable String tooltip, ActionListener onClick) {
		JButton b = button(text, tooltip, onClick);
		b.setFont(FontManager.getRunescapeSmallFont());
		b.setMargin(new Insets(0, 0, 0, 0));
		b.setHorizontalAlignment(JButton.CENTER);
		markSelected(b, false);
		return b;
	}

	/** An integer spinner that commits on every valid keystroke, so typing a value updates the model at once. */
	static JSpinner spinner(int value, int min, int max, int step) {
		JSpinner sp = new JSpinner(new SpinnerNumberModel(Math.max(min, Math.min(max, value)), min, max, step));
		JSpinner.DefaultEditor editor = (JSpinner.DefaultEditor) sp.getEditor();
		JFormattedTextField tf = editor.getTextField();
		tf.setColumns(4);
		if (tf.getFormatter() instanceof DefaultFormatter) {
			((DefaultFormatter) tf.getFormatter()).setCommitsOnValidEdit(true);
		}
		return sp;
	}

	static int intValue(JSpinner sp) {
		return ((Number) sp.getValue()).intValue();
	}

	/**
	 * A square button carrying a colour swatch - one cell of the workbench's colour row. {@code null} draws the
	 * neutral swatch, which is what "stock colours" means everywhere in this package.
	 */
	static JButton swatchButton(@Nullable Color c, int size, @Nullable String tooltip, ActionListener onClick) {
		JButton b = new JButton(swatch(c, size));
		b.setToolTipText(tooltip);
		b.setFocusPainted(false);
		b.setMargin(new Insets(0, 0, 0, 0));
		b.addActionListener(onClick);
		markSelected(b, false);
		// size + 6 leaves the 2 px selection border room on each side without moving the swatch.
		return fixed(b, size + 6, size + 6);
	}

	/** Ringed in the brand colour when chosen, a thin border otherwise; the size never changes either way. */
	static void markSelected(JComponent c, boolean selected) {
		c.setBorder(BorderFactory.createLineBorder(selected ? ColorScheme.BRAND_ORANGE : ColorScheme.BORDER_COLOR, 2));
	}

	/** A slider on the panel background, fixed to {@code width}; {@code step} > 1 snaps to that many units. */
	static JSlider slider(int min, int max, int value, int step, int width) {
		JSlider s = new JSlider(min, max, Math.max(min, Math.min(max, value)));
		s.setOpaque(false);
		s.setBackground(ColorScheme.DARK_GRAY_COLOR);
		if (step > 1) {
			s.setMinorTickSpacing(step);
			s.setSnapToTicks(true);
		}
		return fixed(s, width, 20);
	}

	// ---------------------------------------------------------------- layout

	/**
	 * Pins a component's width and height. The workbench's width rule (no row wider than the 225 px sidebar)
	 * only holds if the components that could grow - pictures, combo boxes, sliders, grid cells - are pinned,
	 * because a column stretches its rows to the widest one and the panel's scroll pane never scrolls sideways.
	 */
	static <T extends JComponent> T fixed(T c, int width, int height) {
		Dimension d = new Dimension(width, height);
		c.setPreferredSize(d);
		c.setMinimumSize(d);
		c.setMaximumSize(d);
		return c;
	}

	/** {@link #fixed} on the width alone, keeping the component's own preferred height. */
	static <T extends JComponent> T fixedWidth(T c, int width) {
		return fixed(c, width, c.getPreferredSize().height);
	}

	/** One line: something on the left, something filling the middle, something on the right. Any may be null. */
	static JPanel bar(int gap, @Nullable JComponent west, @Nullable JComponent centre, @Nullable JComponent east) {
		JPanel p = new JPanel(new BorderLayout(gap, 0));
		p.setBackground(ColorScheme.DARK_GRAY_COLOR);
		if (west != null) {
			p.add(west, BorderLayout.WEST);
		}
		if (centre != null) {
			p.add(centre, BorderLayout.CENTER);
		}
		if (east != null) {
			p.add(east, BorderLayout.EAST);
		}
		return p;
	}

	/** A left-aligned row of small components with a tight gap and no vertical padding (swatches, S/M/L). */
	static JPanel tight(int gap, JComponent... items) {
		JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, gap, 0));
		p.setBackground(ColorScheme.DARK_GRAY_COLOR);
		for (JComponent c : items) {
			p.add(c);
		}
		return p;
	}

	/** A fixed-width label for the left column of a control row ("Colour", "Size", "Height"). */
	static JLabel rowLabel(String text, int width, @Nullable String tooltip) {
		JLabel l = label(text);
		l.setToolTipText(tooltip);
		return fixed(l, width, l.getPreferredSize().height);
	}

	/**
	 * A control row: the fixed-width {@link #rowLabel} on the left and a {@link #tight} group of buttons filling
	 * the rest of it - the shape of every preset row on the workbench (Repeat, Default, Spin, Copies, Order,
	 * Direction, Speed and the two swatch rows).
	 *
	 * @param gap the row's own gap, between the label and the group
	 * @param itemGap the gap between the buttons of the group
	 */
	static JPanel buttonRow(int gap, String label, int width, @Nullable String tooltip, int itemGap,
		JComponent... items) {
		return bar(gap, rowLabel(label, width, tooltip), tight(itemGap, items), null);
	}

	/** Label on the left, control on the right, the LabPanel row idiom. */
	static JPanel row(String name, @Nullable String tooltip, JComponent control) {
		JPanel row = new JPanel(new BorderLayout(4, 0));
		row.setBackground(ColorScheme.DARK_GRAY_COLOR);
		JLabel label = label(name);
		if (tooltip != null) {
			label.setToolTipText(tooltip);
			control.setToolTipText(tooltip);
		}
		row.add(label, BorderLayout.CENTER);
		row.add(control, BorderLayout.EAST);
		return row;
	}

	/** A vertical stack (top to bottom, full width) on the panel background. */
	static JPanel column() {
		return column(3);
	}

	/** {@link #column()} with a chosen gap between its rows, for stacks as tight as a grid cell's controls. */
	static JPanel column(int vgap) {
		JPanel p = new JPanel();
		p.setLayout(new net.runelite.client.ui.DynamicGridLayout(0, 1, 0, vgap));
		p.setBackground(ColorScheme.DARK_GRAY_COLOR);
		return p;
	}

	/** Equal-width cells in one line, for button rows. */
	static JPanel grid(int gap, JComponent... items) {
		JPanel p = new JPanel(new GridLayout(1, items.length, gap, 0));
		p.setBackground(ColorScheme.DARK_GRAY_COLOR);
		for (JComponent c : items) {
			p.add(c);
		}
		return p;
	}

	/** Anchors {@code c} to the top of a BorderLayout holder so a scrolled tab does not stretch it vertically. */
	static JPanel north(JComponent c) {
		JPanel holder = new JPanel(new BorderLayout());
		holder.setBackground(ColorScheme.DARK_GRAY_COLOR);
		holder.add(c, BorderLayout.NORTH);
		return holder;
	}
}
