package com.lootandbeam.ui;

import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import net.runelite.client.ui.ColorScheme;

/**
 * The container walkers the panel tests measure a built-but-never-realised Swing tree with: nothing here knows
 * anything about Loot and Beam, it only walks components, reads what they draw and dispatches the events the
 * mouse would. It lives in the test source set because only a test ever asks these questions.
 */
final class SwingProbe
{
	/** A left click in the middle of a row's label, dispatched to it as the mouse would. */
	static void click(JComponent target)
	{
		target.dispatchEvent(new MouseEvent(target, MouseEvent.MOUSE_CLICKED, System.currentTimeMillis(), 0,
			Math.max(1, target.getPreferredSize().width / 2), Math.max(1, target.getPreferredSize().height / 2), 1,
			false, MouseEvent.BUTTON1));
	}

	/** Whether {@link Ui#markSelected} last ringed that button in the brand colour. */
	static boolean ringed(JButton b)
	{
		return b.getBorder() instanceof javax.swing.border.LineBorder
			&& ((javax.swing.border.LineBorder) b.getBorder()).getLineColor().equals(ColorScheme.BRAND_ORANGE);
	}

	/**
	 * Lays {@code c} out at the size it asks for - its rows, and everything inside them - so a test can measure
	 * where a row really lands. Nothing in a tab is ever realised in a test, so no layout happens by itself.
	 */
	static void layOut(java.awt.Container c)
	{
		c.doLayout();
		for (java.awt.Component child : c.getComponents())
		{
			if (child instanceof java.awt.Container)
			{
				layOut((java.awt.Container) child);
			}
		}
	}

	/** Where a widget's top edge falls in {@code section}'s own coordinates, however deep in its rows it sits. */
	static int yInSection(java.awt.Container section, JComponent c)
	{
		int y = 0;
		for (java.awt.Component p = c; p != null && p != section; p = p.getParent())
		{
			y += p.getY();
		}
		return y;
	}

	/** The row of {@code section} a widget sits in, counting from the top; -1 while it is not on the screen. */
	static int sectionRow(java.awt.Container section, java.awt.Component c)
	{
		java.awt.Component row = c;
		while (row != null && row.getParent() != section)
		{
			row = row.getParent();
		}
		final java.awt.Component[] rows = section.getComponents();
		for (int i = 0; row != null && i < rows.length; i++)
		{
			if (rows[i] == row)
			{
				return i;
			}
		}
		return -1;
	}

	/** The menu's rows, top to bottom, as they read; a dead one carries " (disabled)". */
	static List<String> menuItems(java.awt.Component[] items)
	{
		final List<String> out = new ArrayList<>();
		for (java.awt.Component c : items)
		{
			if (c instanceof JMenuItem)
			{
				out.add(((JMenuItem) c).getText() + (c.isEnabled() ? "" : " (disabled)"));
			}
		}
		return out;
	}

	/** Clicks one row of a menu by its text, exactly as the mouse does; a dead row does nothing. */
	static void press(java.awt.Component[] items, String text)
	{
		for (java.awt.Component c : items)
		{
			if (c instanceof JMenuItem && !(c instanceof JMenu) && text.equals(((JMenuItem) c).getText()))
			{
				if (c.isEnabled())
				{
					((JMenuItem) c).doClick(0);
				}
				return;
			}
		}
	}

	/** The width the widest row under {@code c} asks for, in px, rows of rows included. */
	static int widest(java.awt.Container c)
	{
		int w = 0;
		for (java.awt.Component child : c.getComponents())
		{
			if (child instanceof JPanel && ((JPanel) child).getLayout() instanceof net.runelite.client.ui.DynamicGridLayout)
			{
				w = Math.max(w, widest((java.awt.Container) child));
			}
			else
			{
				w = Math.max(w, child.getPreferredSize().width);
			}
		}
		return w;
	}

	/** Every button under {@code c} that draws text rather than a picture. */
	static void collectButtons(java.awt.Container c, List<JButton> into)
	{
		for (java.awt.Component child : c.getComponents())
		{
			if (child instanceof JButton && ((JButton) child).getIcon() == null && !((JButton) child).getText().isEmpty())
			{
				into.add((JButton) child);
			}
			else if (child instanceof java.awt.Container)
			{
				collectButtons((java.awt.Container) child, into);
			}
		}
	}

	/**
	 * Every one of these buttons that cannot draw its own text inside the size it is pinned to, measured in the
	 * face the sidebar actually uses. A button too small for its label is not an error Swing reports - it draws
	 * an ellipsis or clips the glyph - so the test has to measure it.
	 *
	 * @return "" when they all fit, otherwise what is too big for what
	 */
	static String overflow(JButton... buttons)
	{
		final StringBuilder out = new StringBuilder();
		for (JButton b : buttons)
		{
			final java.awt.FontMetrics fm = b.getFontMetrics(b.getFont());
			final java.awt.Insets in = b.getInsets();
			final java.awt.Dimension d = b.getPreferredSize();
			final int w = fm.stringWidth(b.getText());
			final int h = fm.getAscent() + fm.getDescent();
			if (w > d.width - in.left - in.right || h > d.height - in.top - in.bottom)
			{
				out.append(out.length() == 0 ? "" : "; ").append('\'').append(b.getText()).append("' needs ")
					.append(w).append('x').append(h).append(" in ")
					.append(d.width - in.left - in.right).append('x').append(d.height - in.top - in.bottom);
			}
		}
		return out.toString();
	}

	private SwingProbe()
	{
	}
}
