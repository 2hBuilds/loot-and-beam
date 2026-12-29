package com.lootandbeam.ui;

import com.lootandbeam.ui.PresetsTab.Card;
import java.awt.Component;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.BiPredicate;
import javax.annotation.Nullable;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

/**
 * The test's only door into a built {@link PresetsTab}: one probe stands over one tab and answers what that
 * tab is showing, or presses what the mouse would press. Every one of these used to be a package-private
 * member of the tab itself, so what a test asks is unchanged - the questions simply no longer ship in the
 * plugin's own source. Visibility only: the tab's fields and its {@code Card} are package-private so this
 * class can read them, and nothing here changes what the tab does.
 */
final class PresetsTabProbe
{
	private final PresetsTab tab;

	PresetsTabProbe(PresetsTab tab)
	{
		this.tab = tab;
	}

	/** Every card on the screen, saved beams then saved orbits then the catalogue, by the name each one shows. */
	List<String> cardNames()
	{
		final List<String> out = new ArrayList<>();
		for (Card c : tab.cards)
		{
			out.add(c.title);
		}
		return out;
	}

	/** The same, by the id the card acts on: a beam id, an orbit id, or an effect name for a catalogue entry. */
	List<String> cardKeys()
	{
		final List<String> out = new ArrayList<>();
		for (Card c : tab.cards)
		{
			out.add(c.key);
		}
		return out;
	}

	/** Whether the card is the ORBIT half of a drop; false for a beam card and for a key that is not on screen. */
	boolean isOrbitCard(String key)
	{
		final Card c = card(key);
		return c != null && c.orbit;
	}

	/**
	 * The headers, kind sub-labels and hints of every section, in the order they are stacked - each as its FULL
	 * text, which for the hints is the tooltip {@link Ui#setFitted} left behind when it truncated the label.
	 */
	List<String> sectionLabels()
	{
		final List<String> out = new ArrayList<>();
		for (JPanel section : new JPanel[]{tab.savedBeams, tab.savedOrbits, tab.catalogue})
		{
			for (Component c : section.getComponents())
			{
				if (c instanceof JLabel)
				{
					final JLabel l = (JLabel) c;
					out.add(l.getToolTipText() == null ? l.getText() : l.getToolTipText());
				}
			}
		}
		return out;
	}

	/** The widest any row of the tab asks to be, in px: nothing may pass {@link PreviewService#IMAGE_WIDTH}. */
	int widestRow()
	{
		int widest = 0;
		for (JPanel p : new JPanel[]{tab.root, tab.savedBeams, tab.savedOrbits, tab.catalogue})
		{
			for (Component c : p.getComponents())
			{
				widest = Math.max(widest, c.getPreferredSize().width);
			}
		}
		return widest;
	}

	/** Every button of the tab whose label does not fit the width it is pinned to; "" when they all fit. */
	String buttonOverflow()
	{
		final StringBuilder out = new StringBuilder();
		for (JButton b : new JButton[]{tab.newBeamBtn, tab.newOrbitBtn})
		{
			final String o = PresetsTab.overflow(b);
			if (!o.isEmpty())
			{
				out.append(out.length() == 0 ? "" : "; ").append(o);
			}
		}
		for (Card c : tab.cards)
		{
			final String o = c.overflow();
			if (!o.isEmpty())
			{
				out.append(out.length() == 0 ? "" : "; ").append(c.title).append(": ").append(o);
			}
		}
		return out.toString();
	}

	/** True while the one frame timer is running (a card under the mouse, or "Animate all"). */
	boolean animating()
	{
		return tab.frameTimer.isRunning();
	}

	/** Moves the pointer onto a card by key, or off every card with null - what a real enter/exit does. */
	void hover(@Nullable String key)
	{
		if (key == null)
		{
			if (tab.hoverCard != null)
			{
				tab.onCardExit(tab.hoverCard, null);
			}
			return;
		}
		final Card c = card(key);
		if (c != null)
		{
			tab.onCardEnter(c);
		}
	}

	/** The picture a card is showing right now (the still, or the frame that is up). */
	@Nullable
	BufferedImage cardPicture(String key)
	{
		final Card c = card(key);
		return c == null ? null : (BufferedImage) ((ImageIcon) c.icon.getIcon()).getImage();
	}

	/** What the summary line under a card's name says, before {@link Ui#setFitted} truncates it. */
	@Nullable
	String cardSummary(String key)
	{
		final Card c = card(key);
		return c == null ? null : c.summary;
	}

	/** What a card's action button says: "Edit" for something saved, "Build on this" for a catalogue entry. */
	@Nullable
	String actionText(String key)
	{
		final Card c = card(key);
		return c == null ? null : c.actionBtn.getText();
	}

	/**
	 * Every button on a card's second line, left to right - the action button and the {@code ...} menu, and
	 * since F19 nothing else. Empty for a key that is not on screen.
	 */
	List<String> cardButtons(String key)
	{
		final Card c = card(key);
		return c == null ? Collections.emptyList()
			: Arrays.asList(c.actionBtn.getText(), c.menuBtn.getText());
	}

	/** Presses a card's one button - "Edit" on something saved, "Build on this" on a catalogue entry. */
	void press(String key)
	{
		final Card c = card(key);
		if (c != null)
		{
			c.actionBtn.doClick(0);
		}
	}

	/** What the card's {@code ...} menu offers, in order. */
	List<String> menuItems(String key)
	{
		final Card c = card(key);
		final List<String> out = new ArrayList<>();
		if (c != null)
		{
			for (Component m : c.menu().getComponents())
			{
				if (m instanceof JMenuItem)
				{
					out.add(((JMenuItem) m).getText());
				}
			}
		}
		return out;
	}

	/** Chooses one item of a card's {@code ...} menu by its text; unknown items do nothing. */
	void pressMenu(String key, String item)
	{
		final Card c = card(key);
		if (c == null)
		{
			return;
		}
		for (Component m : c.menu().getComponents())
		{
			if (m instanceof JMenuItem && item.equals(((JMenuItem) m).getText()))
			{
				((JMenuItem) m).doClick(0);
				return;
			}
		}
	}

	/** Presses {@value PresetsTab#NEW_BEAM} at the top of the tab. */
	void pressNewBeam()
	{
		tab.newBeamBtn.doClick(0);
	}

	/** Presses {@value PresetsTab#NEW_ORBIT} at the top of the tab. */
	void pressNewOrbit()
	{
		tab.newOrbitBtn.doClick(0);
	}

	/** One turn of the frame timer, as the timer itself would do it. */
	void tickFrames()
	{
		tab.onFrameTick();
	}

	/** Test seam: answers "delete?" without a dialog ({@code PresetsTab.confirmer}); null puts the real box back. */
	void confirmer(@Nullable BiPredicate<String, String> confirmer)
	{
		tab.confirmer = confirmer == null ? tab::askDelete : confirmer;
	}

	/** True while the status row is offering to undo the last delete. */
	boolean undoOffered()
	{
		return tab.deleted != null && SwingUtilities.isDescendingFrom(tab.undoBtn, tab.statusRow);
	}

	/** Presses the status line's "Undo", exactly as a click does; nothing happens while it is not offered. */
	void pressUndo()
	{
		if (undoOffered())
		{
			tab.undoBtn.doClick(0);
		}
	}

	/** Ends the Undo offer as its {@value PresetsTab#UNDO_MS} ms timer would. */
	void expireUndoNow()
	{
		tab.undoTimer.stop();
		tab.expireUndo();
	}

	/** What the status line under the preview box says, before truncation. */
	String statusText()
	{
		return tab.previewStatus.getToolTipText() == null
			? tab.previewStatus.getText() : tab.previewStatus.getToolTipText();
	}

	/** The width the status row asks for, in px: the label plus the Undo button while it is there. */
	int statusRowWidth()
	{
		return tab.statusRow.getPreferredSize().width;
	}

	@Nullable
	private Card card(String key)
	{
		for (Card c : tab.cards)
		{
			if (c.key.equals(key))
			{
				return c;
			}
		}
		return null;
	}
}
