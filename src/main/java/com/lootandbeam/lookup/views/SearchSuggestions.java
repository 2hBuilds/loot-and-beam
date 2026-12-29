/*
 * Loot and Beam addition to the forked Loot Lookup views (not part of upstream loot-lookup-plugin).
 * Licensed under the same BSD-2 terms as the rest of this package; see LICENSE-loot-lookup.txt.
 */
package com.lootandbeam.lookup.views;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Rectangle;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import javax.annotation.Nullable;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JTextField;
import javax.swing.ListCellRenderer;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import javax.swing.border.LineBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.components.IconTextField;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import lombok.Getter;

/**
 * Autofill under the Drops search box (contract N5, 2026-09-13): type "vor" and a short list drops down with
 * "Vorkath" in it. Purely a Swing component - it never touches the client, and it never decides WHAT to
 * offer: the names come from the {@code suggest} function it is handed (in the plugin, the live
 * {@code NpcNameIndex}), and picking one is the caller's {@code onPick} (in the plugin, the same lookup the
 * Enter key already runs).
 *
 * <p>One door: {@link #attach(IconTextField, Function, Consumer, Predicate)} wires the whole thing onto a
 * field and hands back the attached instance so the panel and its tests can read what is on offer. Nothing
 * else opens, closes or fills the popup. Since the box searches for items as well (N6), it is also told which
 * of the offered names are ITEMS, which are the lines marked with a small grey "{@value #ITEM_MARKER}".
 *
 * <p><b>What it does.</b> A {@code DocumentListener} on the field re-asks on every keystroke. The popup is a
 * non-focusable {@link JPopupMenu} holding a {@link JList} of at most {@value #MAX_ROWS} names in the small
 * font, shown directly under the field at the field's width - the caret never leaves the box, so the user
 * keeps typing straight through it. Down/Up move the highlight (wrapping), Enter takes the highlighted line,
 * Escape closes, so does losing focus or a click elsewhere, and a click on a line takes it. Enter with
 * nothing highlighted is NOT consumed: the field's own action listener runs the lookup exactly as it does
 * today.
 *
 * <p><b>What it refuses.</b> Nothing is offered for fewer than {@value #MIN_CHARS} typed characters, nothing
 * when the suggest function answers nothing (an index that is still building answers nothing), and nothing
 * when the single match is the text already typed - a one-line popup that repeats the box is noise.
 *
 * <p><b>Off screen.</b> {@link #isOpen()} is the logical state: when the field is not showing (a headless
 * test, or the panel not on the sidebar) the lines are prepared but no popup window is asked for, because
 * asking would create one. On screen the two are the same thing.
 */
public final class SearchSuggestions {
	private static final Logger log = LoggerFactory.getLogger(SearchSuggestions.class);

	/** The most lines ever offered at once. */
	public static final int MAX_ROWS = 8;

	/** Fewer typed characters than this and nothing is offered. */
	public static final int MIN_CHARS = 2;

	/**
	 * The word an item line carries at its right, small and grey (N6). Monster lines stay plain, because
	 * monsters are what this box has always searched and what it still leads with.
	 */
	public static final String ITEM_MARKER = "item";

	private final IconTextField field;
	private final Function<String, List<String>> suggest;
	private final Consumer<String> onPick;

	private final DefaultListModel<String> model = new DefaultListModel<>();
	private final JList<String> list = new JList<>(model);
	private final JPopupMenu popup = new JPopupMenu();

	/** True while lines are on offer; see the class note about being off screen. */
	@Getter private boolean open;

	/** True while {@link #pick} is writing the picked name into the field, so that write offers nothing. */
	private boolean picking;

	/**
	 * Wire suggestions onto a search field, told which names are items (contract N6a): those lines carry a
	 * small grey "{@value #ITEM_MARKER}" at their right and the rest stay plain. Near-miss lines are NOT
	 * marked differently - they simply come after the exact ones, which is what live suggestions means.
	 *
	 * @param field   the search box; its document, its keys and its focus are all listened to
	 * @param suggest what to offer for the text typed so far, best first; more than {@value #MAX_ROWS} lines
	 *                are trimmed to the first {@value #MAX_ROWS}, and null or empty means "offer nothing"
	 * @param onPick  what a picked name does - called after the name has been written into the field
	 * @param isItem  asked for each line as it is drawn, so it must be a lookup and not a search; null marks
	 *                nothing
	 * @return the attached instance, so the caller can read what is on offer
	 */
	public static SearchSuggestions attach(IconTextField field, Function<String, List<String>> suggest,
		Consumer<String> onPick, @Nullable Predicate<String> isItem) {
		return new SearchSuggestions(field, suggest, onPick, isItem);
	}

	private SearchSuggestions(IconTextField field, Function<String, List<String>> suggest, Consumer<String> onPick,
		@Nullable Predicate<String> isItem) {
		this.field = Objects.requireNonNull(field, "field");
		this.suggest = Objects.requireNonNull(suggest, "suggest");
		this.onPick = Objects.requireNonNull(onPick, "onPick");

		buildList(isItem);
		buildPopup();
		listen();
	}

	// ---------------------------------------------------------------- what the panel and its tests can read

	/** The lines currently on offer, in the order they are shown; empty when nothing is. */
	public List<String> suggestions() {
		List<String> shown = new ArrayList<>(model.size());
		for (int i = 0; i < model.size(); i++) {
			shown.add(model.get(i));
		}
		return Collections.unmodifiableList(shown);
	}

	/** The highlighted line, or null when none is - Enter with none is the field's own Enter. */
	@Nullable public String highlighted() {
		return list.getSelectedValue();
	}

	/**
	 * The popup itself: non-focusable, under the field, never shown or hidden by anyone but this class.
	 * Exposed so the panel's tests can see what the user would see.
	 */
	public JPopupMenu popup() {
		return popup;
	}

	// ---------------------------------------------------------------- construction

	private void buildList(@Nullable Predicate<String> isItem) {
		list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		// The field keeps the caret: the list is not in the focus cycle, and BasicListUI must not grab focus
		// when a line is clicked either.
		list.setFocusable(false);
		list.setRequestFocusEnabled(false);
		list.setVisibleRowCount(MAX_ROWS);
		list.setFont(FontManager.getRunescapeSmallFont());
		list.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		list.setForeground(ColorScheme.TEXT_COLOR);
		list.setCellRenderer(new SuggestionRenderer(isItem));
		list.addMouseListener(new MouseAdapter() {
			@Override public void mouseClicked(MouseEvent e) {
				String name = nameAt(e);
				if (name != null) {
					pick(name);
				}
			}
		});
		list.addMouseMotionListener(new MouseAdapter() {
			@Override public void mouseMoved(MouseEvent e) {
				int index = list.locationToIndex(e.getPoint());
				if (index >= 0) {
					list.setSelectedIndex(index);
				}
			}
		});
	}

	private void buildPopup() {
		popup.setFocusable(false);
		popup.setLightWeightPopupEnabled(true);
		popup.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		popup.setBorder(new LineBorder(ColorScheme.BORDER_COLOR));
		popup.setLayout(new BorderLayout());
		popup.add(list, BorderLayout.CENTER);
		popup.addPopupMenuListener(new PopupMenuListener() {
			@Override public void popupMenuWillBecomeVisible(PopupMenuEvent e) {
			}

			@Override public void popupMenuWillBecomeInvisible(PopupMenuEvent e) {
				// Swing closes popups behind our back (a click anywhere else in the client does it), so the
				// state is read back from the popup, never assumed.
				markClosed();
			}

			@Override public void popupMenuCanceled(PopupMenuEvent e) {
				markClosed();
			}
		});
	}

	private void listen() {
		field.getDocument().addDocumentListener(new DocumentListener() {
			@Override public void insertUpdate(DocumentEvent e) {
				refresh();
			}

			@Override public void removeUpdate(DocumentEvent e) {
				refresh();
			}

			@Override public void changedUpdate(DocumentEvent e) {
				refresh();
			}
		});

		// IconTextField.addKeyListener forwards to the inner JTextField, and a KeyListener sees a key press
		// BEFORE that field's own key bindings do - which is what lets Enter be taken from the box when a
		// line is highlighted, and left to it when none is.
		field.addKeyListener(new KeyAdapter() {
			@Override public void keyPressed(KeyEvent e) {
				onKeyPressed(e);
			}
		});

		JTextField inner = innerTextField(field);
		if (inner != null) {
			inner.addFocusListener(new FocusAdapter() {
				@Override public void focusLost(FocusEvent e) {
					Component opposite = e.getOppositeComponent();
					if (opposite != null && (opposite == list || SwingUtilities.isDescendingFrom(opposite, popup))) {
						return; // the click landed inside the popup; its own handler is about to pick
					}
					close();
				}
			});
		}
	}

	// ---------------------------------------------------------------- the keystroke path

	private void onKeyPressed(KeyEvent e) {
		if (!open) {
			return; // nothing on offer: every key behaves exactly as it did before this class existed
		}
		switch (e.getKeyCode()) {
			case KeyEvent.VK_DOWN:
				move(1);
				e.consume();
				break;
			case KeyEvent.VK_UP:
				move(-1);
				e.consume();
				break;
			case KeyEvent.VK_ENTER: {
				String picked = highlighted();
				if (picked == null) {
					// Nothing highlighted: the box's own Enter runs the lookup on what was typed, as today.
					close();
					return;
				}
				e.consume();
				pick(picked);
				break;
			}
			case KeyEvent.VK_ESCAPE:
				close();
				e.consume();
				break;
			default:
				break;
		}
	}

	/** Re-ask for what the box now holds, and show, re-fill or close accordingly. */
	private void refresh() {
		if (picking) {
			return; // our own write of the picked name
		}
		String typed = typedText();
		if (typed.length() < MIN_CHARS) {
			close();
			return;
		}
		List<String> found;
		try {
			found = suggest.apply(typed);
		} catch (RuntimeException ex) {
			// A document listener must not throw: an exception here lands in the middle of the edit that
			// caused it and can leave the box in a half-changed state.
			log.warn("suggestions for \"{}\" failed", typed, ex);
			found = null;
		}
		List<String> lines = firstLines(found);
		if (lines.isEmpty()) {
			close();
			return;
		}
		if (lines.size() == 1 && typed.equalsIgnoreCase(lines.get(0).trim())) {
			close(); // the only thing on offer is what is already in the box
			return;
		}
		show(lines);
	}

	/** The answer as it will be shown: nothing blank, nothing null, never more than {@value #MAX_ROWS}. */
	private static List<String> firstLines(@Nullable List<String> found) {
		if (found == null) {
			return Collections.emptyList();
		}
		List<String> lines = new ArrayList<>(Math.min(found.size(), MAX_ROWS));
		for (String name : found) {
			if (name == null || name.trim().isEmpty()) {
				continue;
			}
			lines.add(name);
			if (lines.size() == MAX_ROWS) {
				break;
			}
		}
		return lines;
	}

	private void show(List<String> lines) {
		if (!sameAsShown(lines)) {
			model.clear();
			for (String name : lines) {
				model.addElement(name);
			}
			list.clearSelection(); // a new set of lines starts with nothing highlighted
		}
		open = true;
		if (!field.isShowing()) {
			// Off screen: the lines are ready but there is no window to hang a popup on, and asking
			// PopupFactory for one here would create a window (and throw in a headless test).
			return;
		}
		int width = Math.max(field.getWidth() > 0 ? field.getWidth() : field.getPreferredSize().width, 1);
		// Clear any width we set last time before measuring, or the height would freeze at the first answer.
		list.setPreferredSize(null);
		Dimension pref = list.getPreferredSize();
		list.setPreferredSize(new Dimension(Math.max(width - 2, 1), pref.height)); // 2 px for the border
		if (popup.isVisible()) {
			popup.pack();
		} else {
			popup.show(field, 0, field.getHeight());
		}
	}

	/** Take a line: it goes into the box, the popup goes away, and the caller is told. */
	private void pick(String name) {
		if (name == null) {
			return;
		}
		close();
		picking = true;
		try {
			field.setText(name);
		} finally {
			picking = false;
		}
		onPick.accept(name);
	}

	private void close() {
		if (popup.isVisible()) {
			popup.setVisible(false); // fires popupMenuWillBecomeInvisible -> markClosed
		}
		markClosed();
	}

	/** The state a closed popup is in, whether we closed it or Swing did. */
	private void markClosed() {
		open = false;
		list.clearSelection();
		model.clear();
	}

	private void move(int delta) {
		int size = model.size();
		if (size == 0) {
			return;
		}
		int current = list.getSelectedIndex();
		int next = current < 0
			? (delta > 0 ? 0 : size - 1)
			: Math.floorMod(current + delta, size);
		list.setSelectedIndex(next);
		list.ensureIndexIsVisible(next);
	}

	// ---------------------------------------------------------------- small helpers

	private String typedText() {
		String text = field.getText();
		return text == null ? "" : text.trim();
	}

	private boolean sameAsShown(List<String> lines) {
		if (model.size() != lines.size()) {
			return false;
		}
		for (int i = 0; i < lines.size(); i++) {
			if (!model.get(i).equals(lines.get(i))) {
				return false;
			}
		}
		return true;
	}

	@Nullable private String nameAt(MouseEvent e) {
		int index = list.locationToIndex(e.getPoint());
		if (index < 0 || index >= model.size()) {
			return null;
		}
		Rectangle cell = list.getCellBounds(index, index);
		if (cell == null || !cell.contains(e.getPoint())) {
			return null; // the click was in the empty space below the last line
		}
		return model.get(index);
	}

	/** The {@link JTextField} inside an {@link IconTextField}: the component that actually holds focus. */
	@Nullable private static JTextField innerTextField(JComponent parent) {
		for (Component child : parent.getComponents()) {
			if (child instanceof JTextField) {
				return (JTextField) child;
			}
			if (child instanceof JComponent) {
				JTextField found = innerTextField((JComponent) child);
				if (found != null) {
					return found;
				}
			}
		}
		return null;
	}

	/**
	 * One name per line, small font, RuneLite colours, the highlighted line lifted out of the dark - and, on
	 * an item line, a small grey "{@value #ITEM_MARKER}" pushed to the right by the name's own cell (N6).
	 *
	 * <p>Two labels in a {@link BorderLayout} rather than one label of marked-up text: the marker has to sit
	 * at the RIGHT edge of a cell whose width the list decides, which html inside a label cannot do without
	 * being told that width, and being told it would freeze the popup at one width.
	 */
	private static final class SuggestionRenderer extends JPanel implements ListCellRenderer<String> {
		private static final EmptyBorder PADDING = new EmptyBorder(2, 6, 2, 6);

		@Nullable private final Predicate<String> isItem;
		private final JLabel name = new JLabel();
		private final JLabel marker = new JLabel(ITEM_MARKER);

		private SuggestionRenderer(@Nullable Predicate<String> isItem) {
			super(new BorderLayout(6, 0));
			this.isItem = isItem;
			setBorder(PADDING);
			name.setFont(FontManager.getRunescapeSmallFont());
			marker.setFont(FontManager.getRunescapeSmallFont());
			marker.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
			add(name, BorderLayout.CENTER);
			add(marker, BorderLayout.EAST);
		}

		@Override public Component getListCellRendererComponent(JList<? extends String> list, String value, int index,
			boolean selected, boolean focused) {
			String text = value == null ? "" : value;
			name.setText(text);
			marker.setVisible(marks(text));
			setBackground(selected ? ColorScheme.DARKER_GRAY_HOVER_COLOR : ColorScheme.DARKER_GRAY_COLOR);
			name.setForeground(selected ? Color.WHITE : ColorScheme.TEXT_COLOR);
			return this;
		}

		/** A renderer runs on every paint, so a seam that throws must cost a marker and not the popup. */
		private boolean marks(String text) {
			if (isItem == null) {
				return false;
			}
			try {
				return isItem.test(text);
			} catch (RuntimeException e) {
				return false;
			}
		}
	}
}
