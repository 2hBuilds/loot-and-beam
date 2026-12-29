package com.lootandbeam.ui;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.Polygon;
import java.awt.RenderingHints;
import java.awt.event.ActionListener;
import java.awt.image.BufferedImage;
import java.util.function.Consumer;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import net.runelite.client.ui.ColorScheme;

/**
 * The priority star and the alert bell, shared by the Items rows and the Build tab's For line: gold and filled
 * while on, a grey outline while off. Both are drawn, because the game's font has neither glyph. The bell on screen is
 * the same one.
 */
public final class MarkButtons {
	static final int WIDTH = 17;
	static final String PRIORITY_OFF_TIP = "Priority: this drop always shows first";
	static final String PRIORITY_ON_TIP = "Priority drop. Click to take the mark off";
	static final String PRIORITY_NEEDS_BEAM_TIP = "Save a beam first";
	static final String ALERT_OFF_TIP = "Alert: tell me when this drops";
	static final String ALERT_ON_TIP = "Alert on. Click to turn it off";
	private static final Color ON_COLOUR = new Color(0xFFC83D);

	private MarkButtons() {
	}

	/** A button with no words; {@link #showStar} or {@link #showBell} gives it its picture and tip. */
	static JButton button(ActionListener onClick) {
		JButton b = Ui.button("", null, onClick);
		b.setMargin(new Insets(0, 0, 0, 0));
		return b;
	}

	/** @param enabled false for an item with no beam or orbit, which cannot be marked */
	static void showStar(JButton b, boolean on, boolean enabled) {
		b.setIcon(star(on));
		b.setEnabled(enabled);
		b.setToolTipText(!enabled ? PRIORITY_NEEDS_BEAM_TIP : on ? PRIORITY_ON_TIP : PRIORITY_OFF_TIP);
	}

	static void showBell(JButton b, boolean on) {
		b.setIcon(bell(on));
		b.setToolTipText(on ? ALERT_ON_TIP : ALERT_OFF_TIP);
	}

	private static ImageIcon star(boolean on) {
		Polygon p = new Polygon();
		for (int i = 0; i < 10; i++) {
			double angle = Math.PI * i / 5 - Math.PI / 2;
			double r = i % 2 == 0 ? 5.5 : 2.5;
			p.addPoint((int) Math.round(5.5 + r * Math.cos(angle)), (int) Math.round(5.5 + r * Math.sin(angle)));
		}
		return draw(g -> paint(g, on, p));
	}

	private static ImageIcon bell(boolean on) {
		return draw(g -> paintBell(g, on));
	}

	/** Paints the bell into 12 x 12. */
	public static void paintBell(Graphics2D g, boolean on) {
		// The dome and its flared rim; the clapper goes under it.
		Polygon p = new Polygon(new int[]{5, 6, 8, 9, 9, 11, 0, 2, 2, 3},
			new int[]{0, 0, 2, 4, 6, 9, 9, 6, 4, 2}, 10);
		paint(g, on, p);
		g.fillRect(4, 10, 4, 2);
	}

	private static void paint(Graphics2D g, boolean on, Polygon shape) {
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setColor(on ? ON_COLOUR : ColorScheme.LIGHT_GRAY_COLOR);
		if (on) {
			g.fillPolygon(shape);
		}
		g.drawPolygon(shape);
	}

	private static ImageIcon draw(Consumer<Graphics2D> painter) {
		BufferedImage img = new BufferedImage(12, 12, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		try {
			painter.accept(g);
		} finally {
			g.dispose();
		}
		return new ImageIcon(img);
	}
}
