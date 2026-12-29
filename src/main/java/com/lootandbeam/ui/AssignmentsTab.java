package com.lootandbeam.ui;

import com.lootandbeam.model.Assignment;
import com.lootandbeam.model.BeamDefinition;
import com.lootandbeam.model.BeamLayer;
import com.lootandbeam.registry.BeamRegistry;
import com.lootandbeam.store.BeamStore;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.annotation.Nullable;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.Timer;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.components.IconTextField;

/**
 * The <b>Items</b> tab: every item → effect mapping in the store, one row per item NAME (a name that maps to
 * several ids shows once; Change and Remove act on all of them, the same identity rule {@link AssignFlow}
 * writes by). Filter box, Export (the store's JSON bundle to the clipboard) and Import (paste a bundle; counts
 * are reported).
 *
 * <p><b>Two halves per row.</b> An assignment points at a BEAM (the centre pieces) and at an ORBIT (the riders
 * that circle them), each into its own library and each changeable without the other
 * ({@link com.lootandbeam.model.Assignment}). A row's second line is the pairing as the registry names it -
 * "Modern beam + Olmlet", or the one name when the item has only that half - and its tool tip spells out which
 * halves the item has ("Beam: Modern beam - Orbit: none"). <b>Change</b> is the same door as a drop row and as
 * the inventory's "Set beam": the Build tab, bound to that item, holding the pair it wears (proposal addendum
 * M1). <b>Remove</b> takes the whole assignment away, both halves at once (G12).
 *
 * <p><b>Remove is one click, and it takes EVERYTHING off the item</b> (contract N2, 2026-09-11). It is not only
 * the assignment any more: the library halves that belong to this item alone - a custom beam or orbit no OTHER
 * item wears - go with it, which is what the user asked for ("a one click option to delete all plugin custom
 * beams and orbits for a selected item"). {@link RemoveFlow} is the whole rule; this tab is its notice, its
 * timer and its Undo.
 *
 * <p><b>And it can be taken back.</b> A removal writes the store straight away (there is no "are you sure": a
 * modal for a two-second mistake is worse than the mistake) and the count line turns into "Removed Dragon bones"
 * with an Undo button beside it for {@value #NOTICE_MS} ms - the Build tab's own notice idiom. Undo puts the
 * library halves back under their own ids, with their pictures, and then re-writes every {@link Assignment} the
 * removal captured, both halves and the name exactly as they were; letting the ten seconds run out is what makes
 * a removal final. The Undo stands HERE whichever door did the removing - this tab's own button, the Build tab's
 * For line, the inventory's "Remove beam" or the dev bridge - because every one of them lands on this tab
 * ({@code LootAndBeamPanel.removeBeamFor}).
 *
 * <p>The tab's header also carries the one switch that belongs to no row: "Mark items from inventory
 * (shift-click)", which turns {@link InventoryMarker}'s "Set beam" menu entry on. It is the SAME setting as
 * RuneLite's own config item ({@code markFromInventory}, on by default since F17) - the box writes through
 * {@link MarkPref} and follows a change made in the config panel through {@link #markFromInventoryChanged()}.
 *
 * <p><b>With nothing assigned</b> the tab names BOTH ways in (F17): the count line says {@value #EMPTY_COUNT}
 * and a hint stands where the rows would be - {@value #EMPTY_HINT} - wrapped over as many lines as the column
 * needs ({@link #wrap}). It is not on the count line because that is ONE fitted line of 213 px, the sentence is
 * over twice that, and a first-time reader shown "No assignments yet. Shift + rig..." has been told nothing.
 *
 * <p>Export and Import go through {@link Prompts} so the tests can answer their dialogs without a window. An
 * import made while the store cannot read its files is WARNED about rather than refused ({@link #NOT_SAVING}):
 * the store keeps what was imported in memory and writes it on the next readable re-enable, so a cheerful
 * "Imported 3 assignment(s)" would be the one thing the user must not be told.
 */
final class AssignmentsTab extends JPanel {
	/**
	 * The tick box's label; the tests and the operator guide name it. It has to say shift, because the entry
	 * only appears on shift + right-click ({@link InventoryMarker}) and a label promising a plain right-click
	 * would read as a bug the first time someone tried it - but the whole phrase does not fit: measured in the
	 * RuneScape small font this box uses, "Mark items from inventory (shift + right-click)" is 246 px against
	 * the 213 px the column gives (LootAndBeamPanelTest pins the bound), and every shorter rewording that keeps
	 * "shift + right-click" is still over. So the label is abbreviated and the tool tip below spells the gesture
	 * out in full.
	 */
	static final String MARK_LABEL = "Mark items from inventory (shift-click)";

	/**
	 * What a row (and a drop-row badge) says when NEITHER half of an assignment resolves any more - a preset
	 * that was deleted, or a stock name this build does not know. It cannot say "beam": the half that is left
	 * may be the orbit.
	 */
	static final String UNKNOWN_LABEL = "(unknown effect)";

	/** What a row's second line reads for a half the item does not have; only ever seen in the tool tip. */
	static final String NO_HALF = "none";

	/** The count line while nothing is assigned - short, because the count line is one fitted line (F17). */
	static final String EMPTY_COUNT = "No assignments yet.";

	/**
	 * The first-time hint under it, naming BOTH ways of giving an item a beam (F17, user decision D2): the
	 * inventory entry, which is the loop that needs no wiki lookup, and the drop row, which is the one the
	 * Drops tab is for. Wrapped over the column rather than fitted to one line.
	 */
	static final String EMPTY_HINT = "Shift + right-click an item you carry, or click a drop row.";

	/**
	 * How long a removal's Undo (and any other one-off line) stays on the count line, ms. The same ten seconds
	 * the Build tab gives its own removals, and the reason Remove needs no confirmation dialog.
	 */
	static final int NOTICE_MS = 10_000;

	/**
	 * The panel's banner ({@link LootAndBeamPanel#STORE_WARNING} - one sentence, one home), repeated by an
	 * import made while the store cannot read its files (F12): what was imported is real and usable this
	 * session, but nothing on disk was changed by it.
	 */
	static final String NOT_SAVING = LootAndBeamPanel.STORE_WARNING;

	/** What the empty-state hint has to wrap inside: the column, less its own 4 px of padding each side. */
	private static final int HINT_W = Ui.CONTENT_WIDTH - 12 - 8;
	/** The width the Undo button and its 2 px surround take off the count line while it is offered, px. */
	private static final int UNDO_W = 50;
	/** The count line's own height: what a small-font label needs inside a button-high row. */
	private static final int LINE_H = 20;

	/**
	 * The Remove button's tool tip (N2): the whole of what one click does, in the order it happens, with the way
	 * back at the end. It says "Library entries" rather than "beams and orbits" because the sentence is already
	 * about the item's beam and orbit and the second half is about the SAVED halves behind them.
	 */
	static final String REMOVE_TIP = "Remove the beam and orbit from this item. Library entries only this item"
		+ " uses go too. Undo puts everything back.";
	/** The Undo button's tool tip: the three things it puts back, which is more than the assignment. */
	static final String UNDO_TIP = "Put back the beam, the orbit and the library entries of this item";

	/** The count line after a removal; the Undo button stands at its right for {@value #NOTICE_MS} ms. */
	static final String PRIORITY_OFF_TIP = MarkButtons.PRIORITY_OFF_TIP;
	static final String PRIORITY_ON_TIP = MarkButtons.PRIORITY_ON_TIP;
	/** The pairing line of an item with its bell on and no beam or orbit. */
	static final String ALERT_ONLY = "Alert only";

	static String removedText(String itemName) {
		return "Removed " + itemName;
	}

	/**
	 * What a row's Change button asks the panel for: {@code LootAndBeamPanel.openBuilderFor}, the Build tab
	 * bound to that item (M1). The name is all it needs - the panel reads the pair the item wears the same way
	 * the row's own second line reads it, and loads that onto the bench.
	 */
	interface ChangeAction {
		/**
		 * @param itemName the row's item name, which is what an assignment is written by
		 */
		void change(String itemName);
	}

	/**
	 * Told after a removal actually landed, whichever door asked for it (N2). The panel's side is the Build tab:
	 * a bench BOUND to that item is showing something that no longer exists, so it lets the item go and empties
	 * itself ({@code BuilderTab.itemRemoved}). Null in a tab built without a panel.
	 */
	interface RemovedAction {
		/**
		 * @param itemName the name the door asked for, not the store's spelling: what the bench was bound by
		 */
		void removed(String itemName);
	}

	/**
	 * The header tick box's one setting, wherever the panel keeps it (RuneLite's config in the client, a field
	 * in a build that has not been handed a {@code ConfigManager}).
	 */
	interface MarkPref {
		boolean markFromInventory();

		void setMarkFromInventory(boolean on);
	}

	/**
	 * The two modal questions this tab asks - the paste box and the box that says how it went - behind a seam,
	 * the same shape {@code BuilderTab.Prompts} uses, so a test can answer them without putting a window on the
	 * tester's screen. The real ones are {@link SwingPrompts}.
	 */
	interface Prompts {
		/**
		 * The Import paste box.
		 *
		 * @return what was pasted, or null when the box was cancelled
		 */
		@Nullable String paste();

		/**
		 * A message box.
		 *
		 * @param type one of {@link JOptionPane}'s message types
		 */
		void message(String text, String title, int type);
	}

	private final BeamStore store;
	private final BeamRegistry registry;
	private final ChangeAction change;
	/** Told after a removal landed, so the Build tab can let go of a bench bound to that item; may be null. */
	@Nullable private final RemovedAction removedAction;
	private final MarkPref markPref;
	/**
	 * The whole rule behind Remove and its Undo (N2). It lives here because this tab is where the Undo stands,
	 * and every other door - the Build tab's For line, the inventory entry, the dev bridge - reaches it through
	 * {@code LootAndBeamPanel.removeBeamFor}, which calls {@link #removeFor(String)} on this tab.
	 */
	private final RemoveFlow flow;
	private final IconTextField filter = new IconTextField();
	private final JCheckBox markBox = new JCheckBox(MARK_LABEL);
	private final JLabel count = Ui.hint("");
	/** The count line and, while a removal can still be taken back, the Undo button on its right. */
	private final JPanel countRow = new JPanel(new BorderLayout(4, 0));
	private final JButton undoBtn;
	private final Timer noticeTimer;
	private final JPanel rows = Ui.column();
	/**
	 * What the rows say, top to bottom, before the column's width cuts them:
	 * "&lt;item&gt; - &lt;beam&gt; + &lt;orbit&gt;" per row, with the one name the item has when it has only one
	 * half. This is the text the row is BUILT from - on the screen the item is the bold first line and the
	 * pairing the second, each cut to the column's width with the whole of it in its tool tip.
	 */
	final List<String> lines = new ArrayList<>();
	/** Set while {@link #markFromInventoryChanged()} moves the box, so a listener cannot write the value back. */
	private boolean updatingMark;
	/** What the count line says when no notice is up: how many rows are shown, or the empty state. */
	private String countText = "";
	/** The one-off line standing in front of the count, and whether it is standing. */
	private String noticeText = "";
	private boolean noticeActive;
	/** Who answers the modal questions; the real dialogs unless a test installs its own ({@link #prompts}). */
	private Prompts prompts = new SwingPrompts();

	/**
	 * @param change   called when a row's Change button is pressed; the panel answers with the bound Build tab
	 * @param markPref the "Mark items from inventory" setting the header's tick box reads and writes
	 */
	AssignmentsTab(BeamStore store, BeamRegistry registry, ChangeAction change, MarkPref markPref) {
		this(store, registry, change, markPref, null, NOTICE_MS);
	}

	/**
	 * {@link #AssignmentsTab(BeamStore, BeamRegistry, ChangeAction, MarkPref)} with the notice window as a knob,
	 * so a test can watch the Undo expire without waiting {@value #NOTICE_MS} ms for it.
	 */
	AssignmentsTab(BeamStore store, BeamRegistry registry, ChangeAction change, MarkPref markPref, int noticeMs) {
		this(store, registry, change, markPref, null, noticeMs);
	}

	/**
	 * The whole of it (N2): {@code removedAction} is told after a removal landed, so a Build tab bound to that
	 * item can let it go. The panel passes one; a tab built without a panel passes null and a removal is simply
	 * a removal.
	 */
	AssignmentsTab(BeamStore store, BeamRegistry registry, ChangeAction change, MarkPref markPref,
		@Nullable RemovedAction removedAction, int noticeMs) {
		this.store = store;
		this.registry = registry;
		this.change = change;
		this.removedAction = removedAction;
		this.markPref = markPref;
		this.flow = new RemoveFlow(store);

		setLayout(new BorderLayout(0, 4));
		setBorder(new EmptyBorder(4, 6, 6, 6));
		setBackground(ColorScheme.DARK_GRAY_COLOR);

		filter.setIcon(IconTextField.Icon.SEARCH);
		filter.setPreferredSize(new Dimension(Ui.CONTENT_WIDTH - 12, 30));
		filter.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		filter.setHoverBackgroundColor(ColorScheme.DARK_GRAY_HOVER_COLOR);
		filter.getDocument().addDocumentListener(new DocumentListener() {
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
		filter.addClearListener(this::refresh);

		markBox.setOpaque(false);
		markBox.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		markBox.setFont(FontManager.getRunescapeSmallFont());
		markBox.setFocusPainted(false);
		// The label is a sentence and the column is 225 px minus its scroll bar: the default margin and icon gap
		// are what push it over, and losing them keeps the whole of it readable instead of "...(shift-clic".
		markBox.setMargin(new Insets(0, 0, 0, 0));
		markBox.setIconTextGap(2);
		markBox.setToolTipText("Shift + right-click an item you are carrying to give it a beam and orbit,"
			+ " then drop it to see the effect");
		markBox.setSelected(markPref.markFromInventory());
		// An ActionListener, not an ItemListener: setSelected must be able to follow the config panel without
		// writing the value straight back (markFromInventoryChanged), and only a real click fires this.
		markBox.addActionListener(e -> onMarkBox());

		// The removal's Undo, and the row it stands on. 42 px is the width the Build tab measured for this
		// button in the small font (a narrower one cannot draw its own label), and 20 px the height.
		undoBtn = Ui.smallButton("Undo", UNDO_TIP, e -> undoRemove());
		Ui.fixed(undoBtn, 42, LINE_H);
		noticeTimer = new Timer(Math.max(1, noticeMs), e -> clearNotice());
		noticeTimer.setRepeats(false);
		countRow.setBackground(ColorScheme.DARK_GRAY_COLOR);

		JPanel top = Ui.column();
		top.add(markBox);
		top.add(filter);
		top.add(Ui.grid(4,
			Ui.button("Export", "Copy every custom beam, orbit, effect default and assignment to the clipboard"
				+ " as JSON", e -> export()),
			Ui.button("Import", "Paste a 2h Loot and Beam export to merge it in", e -> importPaste())));
		top.add(countRow);
		add(top, BorderLayout.NORTH);
		add(rows, BorderLayout.CENTER);
		refresh();
	}

	/**
	 * EDT. The setting changed somewhere else - RuneLite's config panel, or the dev bridge's {@code mark=} - so
	 * the box follows it. Idempotent, and safe to call when it is already where it should be.
	 */
	void markFromInventoryChanged() {
		boolean on = markPref.markFromInventory();
		if (markBox.isSelected() == on) {
			return;
		}
		updatingMark = true;
		try {
			markBox.setSelected(on);
		} finally {
			updatingMark = false;
		}
	}

	/** The header's tick box, for the tests (which click it and read it back). */
	JCheckBox markBox() {
		return markBox;
	}

	/** Test seam: answers the tab's modal questions without a dialog ({@link Prompts}). */
	void prompts(@Nullable Prompts p) {
		prompts = p == null ? new SwingPrompts() : p;
	}

	/**
	 * From the panel's {@code stop()}: the notice timer is stopped and a removal still waiting to be undone is
	 * let go, so nothing of this tab fires after the plugin is disabled. Nothing is written - the Undo was the
	 * only thing here that could still write, and it goes with the offer.
	 */
	void stop() {
		clearNotice();
		flow.stop();
	}

	/**
	 * What the count line says now, whole: the one-off notice while one stands, the row count otherwise. The
	 * label itself carries this cut to the column's width, with the whole of it in its tool tip.
	 */
	String countLine() {
		return noticeActive ? noticeText : countText;
	}

	/** Whether the last Remove can still be taken back - which is exactly when the Undo button is on the row. */
	boolean undoOffered() {
		return noticeActive && flow.canUndo();
	}

	/**
	 * The item whose removal can still be taken back, or null - what the dev bridge answers as
	 * {@code state.removeUndo}.
	 */
	@Nullable String undoItem() {
		RemoveFlow.Removal r = flow.pending();
		return undoOffered() && r != null ? r.itemName() : null;
	}

	/** What the last removal took, while its Undo still stands: the dev bridge's {@code removed} / {@code restored}. */
	@Nullable RemoveFlow.Removal pendingRemoval() {
		return undoOffered() ? flow.pending() : null;
	}

	private void onMarkBox() {
		if (!updatingMark) {
			markPref.setMarkFromInventory(markBox.isSelected());
		}
	}

	/** EDT. Re-reads the store. */
	void refresh() {
		rows.removeAll();
		lines.clear();
		String needle = filter.getText() == null ? "" : filter.getText().trim().toLowerCase(Locale.ROOT);
		Map<String, List<Assignment>> byName = new LinkedHashMap<>();
		for (Assignment a : store.assignments()) {
			String name = a.itemName == null || a.itemName.isEmpty() ? "Item " + a.itemId : a.itemName;
			byName.computeIfAbsent(name.toLowerCase(Locale.ROOT), k -> new ArrayList<>()).add(a);
		}
		int shown = 0;
		for (List<Assignment> group : byName.values()) {
			Assignment first = shownOf(group);
			String name = first.itemName == null || first.itemName.isEmpty() ? "Item " + first.itemId : first.itemName;
			// Both halves as one name - "Modern beam + Olmlet", or the one the item has. The one-argument
			// displayName cannot be used here: it answers null for an orbit-only assignment, which would show a
			// perfectly good pet as "(unknown effect)".
			String pairing = pairName(first);
			// The filter reads what the row shows, so typing "olmlet" finds the items wearing that orbit.
			if (!needle.isEmpty() && !name.toLowerCase(Locale.ROOT).contains(needle)
				&& !pairing.toLowerCase(Locale.ROOT).contains(needle)) {
				continue;
			}
			rows.add(row(name, group, pairing, badgeColor(first)));
			lines.add(name + " - " + pairing);
			shown++;
		}
		if (byName.isEmpty()) {
			// Both ways in, where the rows would be (F17). The count line cannot carry them: it is one fitted
			// line of 213 px and the sentence is over twice that.
			countText = EMPTY_COUNT;
			rows.add(emptyHint());
		} else {
			countText = shown + " of " + byName.size() + " items";
		}
		// The notice outranks the count while it stands: a rebuild is what a removal CAUSES (the store's own
		// listener calls this), and it must not wipe the Undo the removal just offered.
		syncCountRow();
		rows.revalidate();
		rows.repaint();
	}

	/**
	 * {@value #EMPTY_HINT}, wrapped over the column where the rows would be: a whole sentence meant to be read,
	 * not a line cut to an ellipsis.
	 *
	 * <p>Wrapped by hand and not by an HTML label. {@code <html><body style='width: 197px'>} - the idiom the
	 * store warning above the tabs uses - measured 264 px here: the sidebar's RuneScape faces are the game's own
	 * bitmap fonts, and Swing's HTML view does not lay every one of them out to the width it is given. The
	 * sidebar never scrolls sideways, so a label that decides its own width is a clipped label.
	 */
	private static JPanel emptyHint() {
		JPanel col = Ui.column(1);
		col.setBorder(new EmptyBorder(4, 4, 4, 4));
		for (String line : wrap(EMPTY_HINT, HINT_W)) {
			JLabel l = Ui.hint("");
			l.setText(Ui.fit(l.getFont(), line, HINT_W));
			l.setToolTipText(EMPTY_HINT);
			col.add(l);
		}
		return col;
	}

	/**
	 * Greedy word wrap in the tab's small font: as many words to a line as {@code width} px will take, and a
	 * word too long for a line of its own kept whole (the caller fits it).
	 */
	static List<String> wrap(String text, int width) {
		FontMetrics fm = new JLabel().getFontMetrics(FontManager.getRunescapeSmallFont());
		List<String> lines = new ArrayList<>();
		StringBuilder line = new StringBuilder();
		for (String word : text.trim().split("\\s+")) {
			if (word.isEmpty()) {
				continue;
			}
			String candidate = line.length() == 0 ? word : line + " " + word;
			if (line.length() > 0 && fm.stringWidth(candidate) > width) {
				lines.add(line.toString());
				line = new StringBuilder(word);
			} else {
				line = new StringBuilder(candidate);
			}
		}
		if (line.length() > 0) {
			lines.add(line.toString());
		}
		return lines;
	}

	/** The row of a name that the pairing line describes: one with a beam or orbit, when there is one. */
	private static Assignment shownOf(List<Assignment> group) {
		return group.stream().filter(Assignment::hasEffect).findFirst().orElse(group.get(0));
	}

	/** The pairing as one line: "Modern beam + Olmlet", the one half the item has, or {@link #UNKNOWN_LABEL}. */
	private String pairName(Assignment a) {
		if (!a.hasEffect()) {
			return ALERT_ONLY;
		}
		String name = registry.displayName(a.beamId, a.orbitId);
		return name == null || name.trim().isEmpty() ? UNKNOWN_LABEL : name;
	}

	/**
	 * Which halves this item has, spelled out for the row's tool tip - the line itself only has room for the
	 * pairing, and "Olmlet" alone does not say whether it is the beam or the orbit.
	 *
	 * <p>A name behind several ids (a noted stack, a clue step, a broken variant) says how many ITEMS it
	 * covers. Never "item ids": the number is the game's business, and a player reading "2 item ids" has been
	 * told about an implementation instead of about their bones.
	 */
	private String halves(Assignment a, int ids) {
		String beam = registry.displayName(a.beamId);
		String orbit = registry.orbitName(a.orbitId);
		return "Beam: " + (beam == null ? NO_HALF : beam) + " - Orbit: " + (orbit == null ? NO_HALF : orbit)
			+ (ids > 1 ? " - " + ids + " items" : "");
	}

	private JPanel row(String name, List<Assignment> group, String pairing, @Nullable Color swatch) {
		JPanel row = new JPanel(new BorderLayout(6, 0));
		row.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		row.setBorder(new EmptyBorder(3, 4, 3, 4));

		JPanel text = new JPanel(new GridLayout(2, 1));
		text.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		JLabel nameLabel = Ui.bold(Ui.fit(FontManager.getRunescapeBoldFont(), name, 120));
		if (!nameLabel.getText().equals(name)) {
			nameLabel.setToolTipText(name);
		}
		Assignment first = shownOf(group);
		JLabel effect = Ui.hint(Ui.fit(FontManager.getRunescapeSmallFont(), pairing, 108));
		effect.setIcon(Ui.swatch(swatch, 9));
		effect.setIconTextGap(4);
		// The line itself is cut to the column, so the tool tip carries both names whole - and says which is
		// which, because one name alone does not tell you whether it is the beam or the orbit.
		effect.setToolTipText(first.hasEffect() ? halves(first, group.size()) : ALERT_ONLY + ": no beam or orbit");
		text.add(nameLabel);
		text.add(effect);
		row.add(text, BorderLayout.CENTER);

		JPanel buttons = new JPanel(new GridLayout(2, 1, 0, 2));
		buttons.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		buttons.add(Ui.smallButton("Change", "Open the Build tab on this item's beam and orbit",
			e -> change.change(name)));
		// EVERYTHING this item has (N2): both halves of the assignment, and the library entries no other item
		// wears. One click, no confirmation: the count line offers it back for ten seconds instead.
		buttons.add(Ui.smallButton("Remove", REMOVE_TIP, e -> removeFor(name)));
		JPanel east = new JPanel(new BorderLayout(2, 0));
		east.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		east.add(marks(name, group, buttons.getComponent(0).getPreferredSize().height), BorderLayout.WEST);
		east.add(buttons, BorderLayout.CENTER);
		row.add(east, BorderLayout.EAST);
		return row;
	}

	/** The star over the bell, beside Change / Remove; each button is as tall as the one next to it. */
	private JPanel marks(String name, List<Assignment> group, int height) {
		boolean priority = group.stream().anyMatch(Assignment::isPriority);
		boolean alert = group.stream().anyMatch(Assignment::isAlert);
		JButton star = MarkButtons.button(e -> {
			setPriorityFor(name, !priority);
			refresh();
		});
		MarkButtons.showStar(star, priority, group.stream().anyMatch(Assignment::hasEffect));
		JButton bell = MarkButtons.button(e -> {
			setAlertFor(name, !alert);
			refresh();
		});
		MarkButtons.showBell(bell, alert);
		JPanel col = new JPanel(new GridLayout(2, 1, 0, 2));
		col.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		col.add(Ui.fixed(star, MarkButtons.WIDTH, height));
		col.add(Ui.fixed(bell, MarkButtons.WIDTH, height));
		return col;
	}

	// ---------------------------------------------------------------- priority

	/** Marks (or unmarks) every assigned item id called {@code itemName}: the one rule every priority door uses. */
	void setPriorityFor(String itemName, boolean on) {
		String key = normalize(itemName);
		for (Assignment a : store.assignments()) {
			if (a.itemName != null && key.equals(normalize(a.itemName))) {
				store.setPriority(a.itemId, on);
			}
		}
	}

	/** The bell of every row called {@code itemName}: the same by-name write every alert door makes. */
	void setAlertFor(String itemName, boolean on) {
		AssignFlow.setAlertOnRows(store, itemName, on);
	}

	/** The same name rule as {@link AssignFlow} and {@link RemoveFlow}. */
	private static String normalize(String name) {
		return name.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
	}

	/** The swatch beside the pairing: the first colour the composed effect actually draws with. */
	@Nullable private Color badgeColor(Assignment a) {
		BeamDefinition d = registry.resolve(a.beamId, a.orbitId);
		if (d == null) {
			return null;
		}
		for (BeamLayer l : d.layers) {
			if (l != null && l.enabled) {
				return Ui.parseHex(l.color1);
			}
		}
		return null;
	}

	// ---------------------------------------------------------------- removing, and taking it back

	/**
	 * EDT. <b>The removal, whichever door asked for it</b> (N2): this tab's own Remove button, and
	 * {@code LootAndBeamPanel.removeBeamFor} for the Build tab's For line, the inventory's "Remove beam" and the
	 * dev bridge. One click, no dialog - {@link RemoveFlow} takes the assignment away from every id behind the
	 * name AND deletes the library halves only this item wears, having captured all of it first - and the count
	 * line turns into "Removed &lt;item&gt;" with the Undo beside it for {@value #NOTICE_MS} ms.
	 *
	 * @return false when nothing at all is set on that name: nothing is written, nothing is said
	 */
	boolean removeFor(String itemName) {
		if (!flow.remove(itemName)) {
			return false;
		}
		RemoveFlow.Removal r = flow.pending();
		// The rows first (the removed one goes), then the line: refresh() paints whatever notice is standing,
		// and this one is not standing yet.
		refresh();
		notice(removedText(r == null ? itemName : r.itemName()));
		if (removedAction != null) {
			// A bench BOUND to this item is showing something that has just stopped existing (N2 rule 4).
			removedAction.removed(itemName);
		}
		return true;
	}

	/**
	 * EDT. "Undo" on the count line: the library halves go back under their own ids with their pictures, then
	 * every {@link Assignment} the removal captured is written back whole - both halves and the name it was
	 * stored under - and the line goes back to the count.
	 *
	 * @return false when there was nothing to put back
	 */
	boolean undoRemove() {
		if (!undoOffered()) {
			return false;
		}
		boolean back = flow.undo();
		clearNotice();
		refresh();
		return back;
	}

	/**
	 * The one-off line that stands in front of the count for {@value #NOTICE_MS} ms. The Undo button is on the
	 * row exactly while {@link RemoveFlow} holds a removal, so a line with nothing to take back (an import, an
	 * export) is only a line.
	 */
	private void notice(String text) {
		noticeActive = true;
		noticeText = text;
		syncCountRow();
		noticeTimer.restart();
	}

	/** A one-off line with nothing behind it; it also spends a removal still waiting to be undone. */
	private void say(String text) {
		flow.forget();
		notice(text);
	}

	/** The notice's ten seconds are up (or it was taken back): the count line is the count again. */
	private void clearNotice() {
		noticeTimer.stop();
		noticeActive = false;
		noticeText = "";
		flow.forget();
		syncCountRow();
	}

	/**
	 * EDT. Paints the count line and puts the Undo button on its right while there is one, pinning the label to
	 * what is left of the column so the row can never grow past it (the sidebar does not scroll sideways).
	 */
	private void syncCountRow() {
		boolean undo = undoOffered();
		countRow.removeAll();
		countRow.add(count, BorderLayout.CENTER);
		if (undo) {
			// Ui.tight(2, ...) = the button plus 2 px each side: 42 + 4 = 46, and the row's own BorderLayout
			// puts another 4 px between it and the label. 163 + 4 + 46 = the column.
			countRow.add(Ui.tight(2, undoBtn), BorderLayout.EAST);
		}
		int w = Ui.CONTENT_WIDTH - 12 - (undo ? UNDO_W : 0);
		Ui.fixed(count, w, LINE_H);
		Ui.setFitted(count, countLine(), w);
		countRow.revalidate();
		countRow.repaint();
	}

	// ---------------------------------------------------------------- the whole library as text

	private void export() {
		try {
			String json = store.exportJson();
			Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(json), null);
			// The bundle carries four halves now (beams, orbits, your per-effect defaults, assignments); the
			// line names the three a player counts. On the count line, fitted, for ten seconds.
			say("Copied " + store.customBeams().size() + " beams, " + store.customOrbits().size()
				+ " orbits, " + store.assignments().size() + " assignments to the clipboard.");
		} catch (RuntimeException e) {
			prompts.message("Could not copy to the clipboard: " + e.getMessage(), "Export",
				JOptionPane.ERROR_MESSAGE);
		}
	}

	private void importPaste() {
		String pasted = prompts.paste();
		String text = pasted == null ? "" : pasted.trim();
		if (text.isEmpty()) {
			return;
		}
		try {
			int[] n = store.importJson(text);
			refresh();
			// Warn, do not refuse (F12): the import is in memory and usable this session, and the store writes
			// it as soon as its files are readable again - but "Imported 3 assignment(s)" would read as "saved".
			if (store.isLoaded()) {
				prompts.message(importedText(n), "Import", JOptionPane.INFORMATION_MESSAGE);
			} else {
				prompts.message(NOT_SAVING, "Import", JOptionPane.WARNING_MESSAGE);
			}
		} catch (IllegalArgumentException e) {
			prompts.message(e.getMessage(), "Import failed", JOptionPane.ERROR_MESSAGE);
		}
	}

	/**
	 * What the import dialog says when the store is reading and writing normally.
	 *
	 * @param counts the store's tally: {beams, assignments, orbits, defaults} - the last two arrived with the
	 *               orbit libraries, and an older store hands back the first two alone, so the tail is read
	 *               only when it is there
	 */
	static String importedText(int[] counts) {
		StringBuilder said = new StringBuilder("Imported ").append(at(counts, 0)).append(" custom beam(s)");
		if (counts != null && counts.length > 2) {
			said.append(", ").append(at(counts, 2)).append(" orbit(s)");
		}
		said.append(" and ").append(at(counts, 1)).append(" assignment(s)");
		if (counts != null && counts.length > 3 && counts[3] > 0) {
			said.append(", plus ").append(counts[3]).append(" effect default(s)");
		}
		return said.append('.').toString();
	}

	/** One count out of the store's import tally, 0 for a tally that is shorter than this build expects. */
	private static int at(int[] counts, int index) {
		return counts != null && index < counts.length ? counts[index] : 0;
	}

	/** The real dialogs, which is what the tab uses in the client. */
	private final class SwingPrompts implements Prompts {
		@Override @Nullable public String paste() {
			JTextArea area = new JTextArea(8, 24);
			area.setLineWrap(true);
			JScrollPane scroll = new JScrollPane(area);
			scroll.setPreferredSize(new Dimension(320, 160));
			int choice = JOptionPane.showConfirmDialog(AssignmentsTab.this, scroll,
				"Paste a 2h Loot and Beam export", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
			return choice == JOptionPane.OK_OPTION ? area.getText() : null;
		}

		@Override public void message(String text, String title, int type) {
			JOptionPane.showMessageDialog(AssignmentsTab.this, text, title, type);
		}
	}
}
