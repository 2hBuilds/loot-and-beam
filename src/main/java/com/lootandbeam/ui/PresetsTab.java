package com.lootandbeam.ui;

import com.lootandbeam.catalog.StockEffect;
import com.lootandbeam.model.Assignment;
import com.lootandbeam.model.BeamDefinition;
import com.lootandbeam.model.BeamLayer;
import com.lootandbeam.model.EffectDefaults;
import com.lootandbeam.model.EffectKind;
import com.lootandbeam.model.OrbitDefinition;
import com.lootandbeam.store.BeamStore;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import javax.annotation.Nullable;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.border.EmptyBorder;
import net.runelite.client.ui.ColorScheme;

/**
 * The <b>Saved</b> tab: every BEAM and every ORBIT a drop can be given, in one scrolling list, each with a
 * picture of what it looks like - and, while the mouse is on it (or always, with "Animate all"), a moving one.
 *
 * <p>A drop's effect is two halves that are saved, listed and assigned on their own (proposal 2026-09-07,
 * sections B and G1): the BEAM is what stands in the middle of the pile, the ORBIT is what circles it. So this
 * tab has two libraries and one catalogue:
 *
 * <ul>
 * <li><b>"+ New beam"</b> opens the Build tab on a brand-new beam ({@code build.accept(null)}), with Beam lit;
 * <b>"+ New orbit"</b> opens it on a brand-new orbit ({@code newOrbit.run()}), with Orbit 1 lit (H11).</li>
 * <li><b>{@value #SAVED_BEAMS}</b> - what the Build tab has saved as beams ({@link BeamStore#customBeams()}, by
 * name then id). Their pictures are the REAL thing: the frames the Build tab captured of the beam standing in
 * the world when it was saved ({@link PresetPictures}). One saved before that, or saved while logged out, has
 * none and falls back to {@link Thumbnails#composite} of its layers.</li>
 * <li><b>{@value #SAVED_ORBITS}</b> - the same for {@link BeamStore#customOrbits()}, whose pictures live under
 * the orbit picture key ({@link BeamStore#orbitPictureKey}) and whose summary line is the two lanes in words
 * ({@link #layerSummary(OrbitDefinition)}).</li>
 * <li><b>{@value #CATALOGUE}</b> - the VERIFIED catalogue constants ({@link StockEffect#isVerified()}) under a
 * sub-label per {@link EffectKind}; unverified entries exist for the lab and never reach a user-facing list.
 * An entry that rides ({@link StockEffect#isRiderEffect()}) is an ORBIT card - the pet's four at the size the
 * player chose for it - and everything else is a BEAM card, so a kitten (centre-only) stays a beam.</li>
 * </ul>
 *
 * <p><b>A card assigns nothing</b> (F19, proposal addendum M3). The typed-item-name "Use for item" button is
 * gone: a card is HALF of what a drop shows, and an item is given both halves at once from a bench that is
 * bound to it - which is where the player already is when they are thinking about that item. What is left is
 * <b>Edit</b>, the pair this tab hands the panel with one of the two ids null, which opens that half in the
 * Build tab - a beam id lights Beam, an orbit id lights Orbit 1 with that orbit's riders as its chips
 * (proposal addendum H11).
 *
 * <p><b>"Build on this"</b> on a catalogue card hands the panel the effect itself ({@code build.accept(e)}),
 * and the half the entry belongs to is the thing the Build tab lights: a rider arrives as a KEPT chip on
 * Orbit 1, in hand, exactly as a cell click turns a layer on (H11, I7); anything else as a kept beam chip.
 *
 * <p><b>Preview in-world</b> (the {@code ...} menu) stands the thing on a tile in FRONT of the player through
 * {@link PreviewService#showNow(BeamDefinition)} and shows the cropped frame at the top of the tab; an orbit is
 * flattened to its riders first ({@link #asDefinition}), which is the order the registry composes at a real
 * drop. There is no "Stop preview" button: {@link #onHidden()} clears the preview whenever this tab is left or
 * the sidebar is closed, and {@link PreviewService} removes anything left standing after its own timeout
 * (nobody owns a one-shot preview, so the timeout applies to it; the Build tab's bench is another matter).
 *
 * <p><b>Delete</b> (the {@code ...} menu of a saved card; hardening contract F9) asks first, in a line that
 * counts the items wearing the half - "Delete 'Gold'? 4 items use it - they keep their orbit."
 * ({@link #deleteMessage}) - and then offers a ten-second Undo on the tab's status line, the Build tab's
 * removal pattern: the definition and every item that wore it are captured before the delete, and Undo writes
 * the definition back ({@link BeamStore#saveCustomBeam} / {@link BeamStore#saveCustomOrbit}) and re-assigns each
 * item's half ({@link BeamStore#assignBeam} / {@link BeamStore#assignOrbit}). Its pictures went with the delete
 * and come back on the next Save, as the Undo's tooltip says.
 *
 * <p><b>The width rule</b> (UX proposal 2026-09-02, section 2.5): the sidebar column is
 * {@link Ui#CONTENT_WIDTH} px and the panel's scroll pane never scrolls sideways, so no row may ask for more.
 * Everything here is laid out at {@value #W} px inside a 6 px margin, and a card is two single-level lines -
 * the picture and the text, then one button and a small {@code ...} menu for the rest - never a grid inside
 * a grid. The button is PINNED ({@value #BTN_W} px). The two "new" buttons share one pinned row the same way.
 *
 * <p><b>Animation</b>: one {@value #FRAME_MS} ms timer for the whole tab, running only while the tab is on
 * screen AND something wants frames - the card under the mouse, or every card at once while "Animate all" is
 * ticked. A card whose beam ships no frames keeps its still picture; a frame swap only ever changes the
 * picture on a label pinned to {@value #ICON} px, so nothing re-lays-out as it plays.
 *
 * <p>EDT only. {@link #refresh()} re-reads the store (the panel's coalesced store listener calls it);
 * {@link #rebuild()} also re-renders every picture (the thumbnail provider changed).
 */
final class PresetsTab extends JPanel implements PreviewService.Sink {
	/** Usable width inside the tab's margin - exactly the width the preview crop is scaled to. */
	private static final int W = PreviewService.IMAGE_WIDTH;
	/** Padding inside a card, on every side. */
	private static final int ROW_PAD = 4;
	/** The picture on a card: the size the Build tab captures its stills and strip frames at. */
	private static final int ICON = Thumbnails.STRIP_FRAME;
	private static final int GAP = 6;
	/** What is left for a card's name and summary once the picture and the gap are taken out: 213-8-64-6. */
	private static final int TEXT_W = W - 2 * ROW_PAD - ICON - GAP;
	/**
	 * The {@code ...} menu button: 9 px of text in the RuneScape small font, plus its margins. Three dots and
	 * not U+22EE, which measures 2 px in that face (no glyph of its own) - the same choice the builder made.
	 */
	private static final int MENU_W = 24;
	/**
	 * The card's one action button ("Edit" for something saved, "Build on this" for a catalogue entry). The
	 * line is 205 px inside the card's padding and the menu takes {@value #MENU_W} plus its 4 px gutter, so 177
	 * are left. It used to share them with "Use for item"; that door is gone (F19, M3) and the button that is
	 * left takes the whole width rather than half of it.
	 */
	private static final int BTN_W = W - 2 * ROW_PAD - MENU_W - 4;
	/** Gap between the two "new" buttons, which share the top row inside {@value #W} px. */
	private static final int NEW_GAP = 5;
	/** Each "new" button: half the column, less half the gap between them. */
	private static final int NEW_BTN_W = (W - NEW_GAP) / 2;
	/** One frame of a moving picture, ms - the pace the Build tab captures its strips at. */
	private static final int FRAME_MS = 150;
	/** How long a delete's Undo stays on the status line (F9): the Build tab's ten seconds. */
	static final int UNDO_MS = 10_000;
	/** The Undo button's tip: what comes back, and what does not until the next Save. */
	static final String UNDO_TIP = "Put it back, and give it back to the items that used it;"
		+ " its pictures come back on the next Save";
	/**
	 * What separates the two halves of a summary line ("Orbit 1: ... - Orbit 2: ..."). An ASCII hyphen and not a
	 * middle dot: the sidebar's RuneScape faces are the game's own bitmap fonts, and a glyph they do not carry
	 * is drawn as a box, so every separator in this package is one of these.
	 */
	private static final String SEPARATOR = " - ";

	static final String IDLE_STATUS = "Preview stands the beam in front of you.";
	static final String SAVED_BEAMS = "Saved beams";
	static final String SAVED_ORBITS = "Saved orbits";
	static final String CATALOGUE = "Catalogue";
	static final String NEW_BEAM = "+ New beam";
	static final String NEW_ORBIT = "+ New orbit";
	static final String NO_SAVED_BEAMS = "No saved beams yet - build one in the Build tab.";
	static final String NO_SAVED_ORBITS = "No saved orbits yet - build one in the Build tab.";
	static final String NONE_VERIFIED = "Nothing verified yet.";
	static final String NO_LAYERS = "no layers yet";
	static final String NO_RIDERS = "no riders yet";
	/** What a ring of an orbit is called before its number, everywhere the user can read it (F18). */
	static final String ORBIT_WORD = "Orbit ";
	/** What a catalogue card says about an entry that rides an orbit rather than standing in the middle. */
	static final String ORBIT_HINT = "orbits the drop";
	static final String PREVIEW_ITEM = "Preview in-world";
	static final String DELETE_ITEM = "Delete";
	static final String DELETE_BEAM_TITLE = "Delete beam";
	static final String DELETE_ORBIT_TITLE = "Delete orbit";

	private final PreviewService preview;
	private final BeamStore store;
	/** The captured pictures of the saved beams and orbits, cached across rebuilds by the panel. */
	private final PresetPictures pictures;
	private final Supplier<Function<StockEffect, BufferedImage>> thumbnails;
	/**
	 * {@code LootAndBeamPanel.showBuilderNew}: null starts an empty beam with Beam lit, an effect arrives as a
	 * kept chip on the thing it belongs to (a rider on Orbit 1, anything else on Beam).
	 */
	private final Consumer<StockEffect> build;
	/** {@code LootAndBeamPanel.showBuilderNewOrbit}: the Build tab on a brand-new, empty orbit, Orbit 1 lit. */
	private final Runnable newOrbit;
	/**
	 * {@code LootAndBeamPanel.showBuilderFor}: opens a saved half in the Build tab, and that half is the thing
	 * the tab lights - a beam id Beam, an orbit id Orbit 1. Exactly one of the two ids is non-null.
	 */
	private final BiConsumer<String, String> edit;
	/** {@code LootAndBeamConfig.animateGrid}: play every picture all the time, not only the one under the mouse. */
	private final BooleanSupplier animateAll;

	final JPanel root = Ui.column();
	private final JPanel previewPanel = new JPanel(new BorderLayout(0, 2));
	private final JLabel previewImage = new JLabel("", JLabel.CENTER);
	final JLabel previewStatus = Ui.hint("");
	/** The status line and, while a delete can be undone, the Undo button at its right (F9). */
	final JPanel statusRow = new JPanel(new BorderLayout(4, 0));
	final JButton undoBtn;
	final Timer undoTimer;
	/** The delete that can still be undone, or null. */
	@Nullable Deleted deleted;
	/**
	 * The status the preview last sent while the Undo line stood in its place, painted when the offer ends;
	 * null when the line under the offer is the idle one.
	 */
	@Nullable private String statusBehindUndo;
	/**
	 * Who answers "delete?": a Yes / No box with the tab as its parent, unless a test installs its own
	 * ({@link #confirmer}). Given the message and the title.
	 */
	BiPredicate<String, String> confirmer = this::askDelete;
	final JPanel savedBeams = Ui.column();
	final JPanel savedOrbits = Ui.column();
	final JPanel catalogue = Ui.column();
	JButton newBeamBtn;
	JButton newOrbitBtn;

	/** Every card on the screen, saved beams, then saved orbits, then the catalogue, in the order they are shown. */
	final List<Card> cards = new ArrayList<>();
	/** {@value #ICON}-px stills for the catalogue cards, keyed by effect name; dropped by {@link #rebuild()}. */
	private final Map<String, BufferedImage> stills = new HashMap<>();
	/** The same for their frames: {@link Thumbnails#strip} is cached, the resize to {@value #ICON} is not. */
	private final Map<String, List<BufferedImage>> frames = new HashMap<>();

	final Timer frameTimer;
	private int frameTick;
	@Nullable Card hoverCard;
	private boolean shown;

	PresetsTab(PreviewService preview, BeamStore store, PresetPictures pictures,
		Supplier<Function<StockEffect, BufferedImage>> thumbnails, Consumer<StockEffect> build, Runnable newOrbit,
		BiConsumer<String, String> edit, BooleanSupplier animateAll) {
		this.preview = preview;
		this.store = store;
		this.pictures = pictures;
		this.thumbnails = thumbnails;
		this.build = build;
		this.newOrbit = newOrbit;
		this.edit = edit;
		this.animateAll = animateAll;
		this.frameTimer = new Timer(FRAME_MS, e -> onFrameTick());

		setLayout(new BorderLayout());
		setBackground(ColorScheme.DARK_GRAY_COLOR);
		root.setBorder(new EmptyBorder(4, 6, 6, 6));
		add(root, BorderLayout.CENTER);

		// The picture is added to the panel by the first crop that arrives (an empty box would cost 130 px at
		// the top of the list for nothing); the status line is always there, and carries the delete's Undo
		// button at its right for the ten seconds one is offered (F9).
		previewImage.setOpaque(true);
		previewImage.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		previewPanel.setBackground(ColorScheme.DARK_GRAY_COLOR);
		Ui.setFitted(previewStatus, IDLE_STATUS, W);
		statusRow.setBackground(ColorScheme.DARK_GRAY_COLOR);
		undoBtn = Ui.smallButton("Undo", UNDO_TIP, e -> undoDelete());
		// 20 px, not 18: the small font wants 12 px of line inside a button's 8 px of insets (the Build tab measured it).
		Ui.fixed(undoBtn, 42, 20);
		undoTimer = new Timer(UNDO_MS, e -> expireUndo());
		undoTimer.setRepeats(false);
		syncStatusRow();
		previewPanel.add(statusRow, BorderLayout.SOUTH);

		// One row, two doors: a beam is what stands in the middle of a drop, an orbit is what circles it, and
		// they are built, saved and given to items separately.
		newBeamBtn = Ui.fixed(Ui.button(NEW_BEAM,
			"Build a beam to stand in the middle of a drop, then save it here", e -> build.accept(null)),
			NEW_BTN_W, 26);
		newOrbitBtn = Ui.fixed(Ui.button(NEW_ORBIT,
			"Build an orbit of pets and objects to circle a drop, then save it here", e -> newOrbit.run()),
			NEW_BTN_W, 26);
		root.add(Ui.fixed(Ui.grid(NEW_GAP, newBeamBtn, newOrbitBtn), W, 26));
		root.add(previewPanel);
		root.add(savedBeams);
		root.add(savedOrbits);
		root.add(catalogue);
		rebuild();
	}

	// ---------------------------------------------------------------- lifecycle (called by the panel)

	/** EDT. Re-renders everything, pictures included (after the thumbnail provider changes). */
	void rebuild() {
		stills.clear();
		frames.clear();
		rebuildSavedBeams();
		rebuildSavedOrbits();
		rebuildCatalogue();
		afterRebuild();
	}

	/**
	 * EDT, on every store change: the two saved libraries and their pictures. The catalogue never changes while
	 * the client runs - a stored size default moves what a card PREVIEWS, which is read when the preview is
	 * asked for, not what it says or shows - and re-rendering it would throw away frames that cost a resize each.
	 */
	void refresh() {
		rebuildSavedBeams();
		rebuildSavedOrbits();
		afterRebuild();
	}

	/** The tab became visible: the pictures may move again, and the status line starts from the idle line. */
	void onShown() {
		shown = true;
		statusBehindUndo = null;
		paintStatus(IDLE_STATUS);
		syncFrameTimer();
	}

	/**
	 * The tab was hidden (tab switch, sidebar closed, shutdown): the pictures stop and anything this tab stood
	 * in the world comes down. Clearing the preview is this tab's own job, exactly as it is the builder's, so
	 * the panel must call this BEFORE the incoming tab's {@code onShown()} - never after.
	 */
	void onHidden() {
		shown = false;
		hoverCard = null;
		syncFrameTimer();
		// syncFrameTimer stopped it; belt and braces, because nothing of ours may keep ticking.
		frameTimer.stop();
		preview.clear();
	}

	/**
	 * EDT, from the panel's {@code ConfigChanged} hook (and from a tab switch): "Animate all" was changed
	 * somewhere else, so the timer follows it. Reading only - the tick box that writes it lives in the Build tab.
	 */
	void animateChanged() {
		if (!animateAll.getAsBoolean()) {
			stillPictures();
		}
		syncFrameTimer();
	}

	// ---------------------------------------------------------------- the three sections

	private void rebuildSavedBeams() {
		rebuildSection(savedBeams, SAVED_BEAMS, NO_SAVED_BEAMS,
			named(store.customBeams(), d -> d.id, PresetsTab::name), this::savedBeamCard);
	}

	private void rebuildSavedOrbits() {
		rebuildSection(savedOrbits, SAVED_ORBITS, NO_SAVED_ORBITS,
			named(store.customOrbits(), o -> o.id, PresetsTab::name), this::savedOrbitCard);
	}

	/**
	 * One library's section, top to bottom: its orange header, then a card per entry - or, with nothing saved,
	 * the hint that says so where the cards would be.
	 */
	private static <T> void rebuildSection(JPanel section, String header, String empty, List<T> list,
		Function<T, CardPanel> card) {
		section.removeAll();
		section.add(Ui.header(header));
		if (list.isEmpty()) {
			section.add(hint(empty));
			return;
		}
		for (T t : list) {
			section.add(card.apply(t));
		}
	}

	/**
	 * A store snapshot with the id-less entries dropped, sorted by name with the id as the tie-break: the
	 * store's own sort leaves two beams of the same name in the map's arbitrary order, which would let them
	 * swap places between refreshes.
	 */
	private static <T> List<T> named(Iterable<T> src, Function<T, String> id, Function<T, String> name) {
		List<T> list = new ArrayList<>();
		for (T t : src) {
			String key = t == null ? null : id.apply(t);
			if (key != null && !key.isEmpty()) {
				list.add(t);
			}
		}
		list.sort(Comparator
			.comparing((T t) -> name.apply(t).toLowerCase(Locale.ROOT))
			.thenComparing(t -> id.apply(t)));
		return list;
	}

	private void rebuildCatalogue() {
		catalogue.removeAll();
		catalogue.add(Ui.header(CATALOGUE));
		int total = 0;
		for (EffectKind kind : EffectKind.values()) {
			boolean any = false;
			for (StockEffect e : StockEffect.ofKind(kind)) {
				if (!e.isVerified()) {
					continue;
				}
				if (!any) {
					catalogue.add(kindLabel(kind.getLabel()));
					any = true;
				}
				catalogue.add(catalogueCard(e));
				total++;
			}
		}
		if (total == 0) {
			catalogue.add(hint(NONE_VERIFIED));
		}
	}

	/**
	 * Collects the cards of every section in display order, drops a hover that belongs to a card that is no
	 * longer on the screen (a refresh replaces every widget), and paints.
	 */
	private void afterRebuild() {
		cards.clear();
		collect(savedBeams);
		collect(savedOrbits);
		collect(catalogue);
		if (hoverCard != null && !cards.contains(hoverCard)) {
			hoverCard = null;
		}
		syncFrameTimer();
		revalidate();
		repaint();
	}

	private void collect(JPanel section) {
		for (Component c : section.getComponents()) {
			if (c instanceof CardPanel) {
				cards.add(((CardPanel) c).card);
			}
		}
	}

	// ---------------------------------------------------------------- cards

	private CardPanel savedBeamCard(BeamDefinition def) {
		String name = name(def);
		return buildCard(def.id, name, layerSummary(def), false, savedBeamStill(def), capturedFrames(def.id),
			"Edit", "Open '" + name + "' in the Build tab",
			() -> edit.accept(def.id, null),
			() -> def,
			() -> confirmDelete(def.id, name, false));
	}

	private CardPanel savedOrbitCard(OrbitDefinition orbit) {
		String name = name(orbit);
		return buildCard(orbit.id, name, layerSummary(orbit), true, savedOrbitStill(orbit),
			capturedFrames(BeamStore.orbitPictureKey(orbit.id)),
			"Edit", "Open '" + name + "' in the Build tab",
			() -> edit.accept(null, orbit.id),
			() -> asDefinition(orbit),
			() -> confirmDelete(orbit.id, name, true));
	}

	/**
	 * One catalogue entry. An effect that rides ({@link StockEffect#isRiderEffect()}) is the ORBIT half - the
	 * ring it seeds, at the size the player chose for it - and everything else is the BEAM half, so "Build on
	 * this" starts the half the entry belongs to and leaves the other one alone.
	 */
	private CardPanel catalogueCard(StockEffect effect) {
		String name = effect.getDisplayName();
		boolean orbit = effect.isRiderEffect();
		return buildCard(effect.name(), name, catalogueSummary(effect), orbit, catalogueStill(effect),
			catalogueFrames(effect),
			"Build on this", "Start a new " + (orbit ? "orbit" : "beam") + " from " + name,
			() -> build.accept(effect),
			() -> orbit ? asDefinition(stockOrbit(effect)) : effect.stockBeam(),
			null);
	}

	/**
	 * The one card builder the three kinds of card share. {@code preview} is asked for the definition only when
	 * the {@code ...} menu's "Preview in-world" is chosen, so a catalogue entry composes its orbit at the size
	 * the player has chosen for it BY THEN, exactly as it did when each card built its own listener.
	 *
	 * @param actionText "Edit" for something saved, "Build on this" for a catalogue entry
	 * @param onDelete   the menu's second item, or null for a catalogue entry (nothing to delete)
	 */
	private CardPanel buildCard(String key, String name, String summary, boolean orbit, BufferedImage still,
		List<BufferedImage> movie, String actionText, String actionTip, Runnable onAction,
		Supplier<BeamDefinition> preview, @Nullable Runnable onDelete) {
		Card card = new Card(key, name, summary, orbit, still, movie);
		card.build(actionText, actionTip, onAction, () -> showPreview(preview.get(), name), onDelete);
		return card.panel;
	}

	/** What a catalogue card says under its name: which section it comes from, and which half of a drop it is. */
	private static String catalogueSummary(StockEffect effect) {
		StringBuilder out = new StringBuilder(effect.getKind().getLabel());
		if (!effect.getRecipe().loop) {
			out.append(" (plays once)");
		}
		if (effect.isRiderEffect()) {
			out.append(SEPARATOR).append(ORBIT_HINT);
		}
		return out.toString();
	}

	/**
	 * What a beam is made of, in one line: every layer that is switched on, in order, with how many of it
	 * there are when that is more than one - "Baby green dragon x3, Lightning strike, Fire".
	 *
	 * @return {@value #NO_LAYERS} when nothing is enabled (an empty beam, or one whose every layer is hidden)
	 */
	static String layerSummary(@Nullable BeamDefinition def) {
		String layers = def == null ? "" : layerList(def.layers);
		return layers.isEmpty() ? NO_LAYERS : layers;
	}

	/**
	 * What an ORBIT is made of, in one line: each lane that has a rider on it, named, with what it holds and
	 * which way it turns - "Orbit 1: Olmlet x3 clockwise{@value #SEPARATOR}Orbit 2: Rocky x4 counter". A lane
	 * with nothing on it is left out entirely rather than written as empty, so the common one-lane orbit reads
	 * as one phrase.
	 *
	 * <p>"Orbit 1", "Orbit 2" and so on, never "inner" and "outer" (F18, user decision D5): the Build tab shows
	 * the rings by number, and one plugin may only have one name for a thing.
	 *
	 * @return {@value #NO_RIDERS} when neither lane would draw anything
	 */
	static String layerSummary(@Nullable OrbitDefinition orbit) {
		StringBuilder out = new StringBuilder();
		if (orbit != null && orbit.rings != null) {
			for (int i = 0; i < orbit.rings.size(); i++) {
				String ring = laneSummary(orbit.rings.get(i));
				if (!ring.isEmpty()) {
					out.append(out.length() == 0 ? "" : SEPARATOR).append(ORBIT_WORD).append(i + 1).append(": ").append(ring);
				}
			}
		}
		return out.length() == 0 ? NO_RIDERS : out.toString();
	}

	/** One lane: what rides it and which way it goes ("Olmlet x3 clockwise"); "" when nothing would draw. */
	private static String laneSummary(@Nullable OrbitDefinition.Lane lane) {
		if (lane == null) {
			return "";
		}
		String layers = layerList(lane.riders);
		return layers.isEmpty() ? "" : layers + " " + directionWord(lane.direction);
	}

	/**
	 * The word for a lane's direction. "counter" and not "counterclockwise": the summary is truncated to
	 * {@value #TEXT_W} px on the card (the whole line stays as its tooltip) and the long word would cost the
	 * rider names their room.
	 */
	static String directionWord(@Nullable OrbitDefinition.Direction direction) {
		if (direction == OrbitDefinition.Direction.IDLE) {
			return "parked";
		}
		if (direction == OrbitDefinition.Direction.COUNTERCLOCKWISE) {
			return "counter";
		}
		// null is what a file written by hand can hold; the model normalizes it to CLOCKWISE.
		return "clockwise";
	}

	/** Every layer that is switched on, in order, "xN" when there is more than one of it; "" for none at all. */
	private static String layerList(@Nullable List<BeamLayer> layers) {
		if (layers == null) {
			return "";
		}
		StringBuilder out = new StringBuilder();
		for (BeamLayer l : layers) {
			if (l == null || !l.enabled) {
				continue;
			}
			StockEffect e = StockEffect.byName(l.effect);
			// An effect the catalogue no longer knows keeps its stored name: the user named it, and "(unknown)"
			// would hide which layer it is.
			String label = e == null ? (l.effect == null ? "" : l.effect.trim()) : e.getDisplayName();
			if (label.isEmpty()) {
				continue;
			}
			if (out.length() > 0) {
				out.append(", ");
			}
			out.append(label);
			int count = Math.max(1, Math.min(BeamLayer.MAX_COUNT, l.count));
			if (count > 1) {
				out.append(" x").append(count);
			}
		}
		return out.toString();
	}

	/**
	 * An orbit as the one flat definition everything below the model takes: its riders, inner lane first, as
	 * copies. This is the order {@code BeamRegistry.resolve} appends them to a beam's centre pieces at a real
	 * drop, so what the preview stands in front of the player is what the item would get - and the copies mean
	 * the preview can never write back into the stored orbit.
	 */
	static BeamDefinition asDefinition(@Nullable OrbitDefinition orbit) {
		BeamDefinition def = new BeamDefinition();
		if (orbit == null) {
			return def;
		}
		def.id = orbit.id;
		def.name = orbit.name;
		for (BeamLayer rider : orbit.allRiders()) {
			if (rider != null) {
				def.layers.add(rider.copy());
			}
		}
		return def;
	}

	/**
	 * The catalogue's orbit for a rider AT THE PLAYER'S OWN SIZE: {@link StockEffect#stockOrbit()} with the
	 * stored {@link EffectDefaults.Entry} laid over every rider, which is the same overlay
	 * {@code BeamRegistry.seed} makes when the drop itself spawns. So the card's preview and the drop agree,
	 * and an effect with no default of its own is the catalogue seed exactly.
	 */
	private OrbitDefinition stockOrbit(StockEffect effect) {
		OrbitDefinition orbit = effect.stockOrbit();
		EffectDefaults.Entry entry = store.effectDefault(effect.name());
		if (entry != null && !entry.isEmpty()) {
			for (BeamLayer rider : orbit.allRiders()) {
				entry.apply(rider);
			}
		}
		orbit.normalize();
		return orbit;
	}

	// ---------------------------------------------------------------- pictures

	/** The provider's picture for a catalogue entry at {@value #ICON} px, cached; never null, never mis-sized. */
	private BufferedImage catalogueStill(StockEffect effect) {
		BufferedImage cached = stills.get(effect.name());
		if (cached != null) {
			return cached;
		}
		BufferedImage img;
		try {
			img = thumbs().apply(effect);
		} catch (RuntimeException e) {
			// A broken provider must not take the list down; the generated swatch stands in.
			img = null;
		}
		BufferedImage out = img == null ? Thumbnails.placeholder(effect, ICON) : Thumbnails.resize(img, ICON);
		stills.put(effect.name(), out);
		return out;
	}

	/** A catalogue entry's shipped animation, at the size a card draws it; EMPTY for one that ships no strip. */
	private List<BufferedImage> catalogueFrames(StockEffect effect) {
		List<BufferedImage> cached = frames.get(effect.name());
		if (cached != null) {
			return cached;
		}
		List<BufferedImage> fixed = resized(Thumbnails.strip(effect));
		frames.put(effect.name(), fixed);
		return fixed;
	}

	/** Every frame at {@value #ICON} px, in order (immutable) - the one resize the two frame sources share. */
	private static List<BufferedImage> resized(List<BufferedImage> src) {
		List<BufferedImage> out = new ArrayList<>(src.size());
		for (BufferedImage f : src) {
			out.add(Thumbnails.resize(f, ICON));
		}
		return Collections.unmodifiableList(out);
	}

	/**
	 * A saved beam's picture: the last frame the Build tab captured of it standing in the world. One that has
	 * none - saved while logged out, or saved before this plugin captured any - falls back to the composite of
	 * its layers' thumbnails, and to a plain swatch when not even that has content
	 * ({@link Thumbnails#composite} would write "No enabled layers" across a 64 px box).
	 */
	private BufferedImage savedBeamStill(BeamDefinition def) {
		BufferedImage captured = capturedStill(def.id);
		return captured != null ? captured : composite(def);
	}

	/** {@link #savedBeamStill} for an orbit: its own captured picture ({@link BeamStore#orbitPictureKey}), else its riders. */
	private BufferedImage savedOrbitStill(OrbitDefinition orbit) {
		BufferedImage captured = capturedStill(BeamStore.orbitPictureKey(orbit.id));
		return captured != null ? captured : composite(asDefinition(orbit));
	}

	/** The captured still under a picture key at {@value #ICON} px, or null when nothing was ever captured. */
	@Nullable private BufferedImage capturedStill(String pictureKey) {
		BufferedImage captured;
		try {
			captured = pictures.still(pictureKey, ICON);
		} catch (RuntimeException e) {
			// A picture that will not load must not take the list down; the composite says the same thing.
			captured = null;
		}
		return captured == null ? null : Thumbnails.resize(captured, ICON);
	}

	/** The layers drawn one over another, or the plain swatch when none of them is an effect this build knows. */
	private BufferedImage composite(BeamDefinition def) {
		if (!drawable(def)) {
			return Thumbnails.placeholder(null, ICON);
		}
		try {
			return Thumbnails.composite(def, thumbs(), ICON, ICON);
		} catch (RuntimeException e) {
			return Thumbnails.placeholder(null, ICON);
		}
	}

	/** The captured frames under a picture key at {@value #ICON} px; EMPTY when there is no strip on disk. */
	private List<BufferedImage> capturedFrames(String pictureKey) {
		List<BufferedImage> src;
		try {
			src = pictures.strip(pictureKey, ICON);
		} catch (RuntimeException e) {
			src = Collections.emptyList();
		}
		return src == null || src.isEmpty() ? Collections.emptyList() : resized(src);
	}

	/** True when at least one enabled layer names an effect the catalogue still knows, so a composite has content. */
	private static boolean drawable(@Nullable BeamDefinition def) {
		if (def == null || def.layers == null) {
			return false;
		}
		for (BeamLayer l : def.layers) {
			if (l != null && l.enabled && StockEffect.byName(l.effect) != null) {
				return true;
			}
		}
		return false;
	}

	private Function<StockEffect, BufferedImage> thumbs() {
		Function<StockEffect, BufferedImage> f = thumbnails.get();
		return f == null ? Thumbnails::placeholder : f;
	}

	// ---------------------------------------------------------------- animation

	/** One frame on: every card, or the one under the mouse. Stops itself when neither wants a frame. */
	void onFrameTick() {
		boolean all = animateAll.getAsBoolean();
		if (!shown || !(all || hoverCard != null)) {
			syncFrameTimer();
			return;
		}
		frameTick++;
		if (all) {
			for (Card c : cards) {
				c.showFrame(frameTick);
			}
			return;
		}
		hoverCard.showFrame(frameTick);
	}

	/** Runs the one frame timer exactly while something on the screen wants frames. */
	private void syncFrameTimer() {
		boolean wanted = shown && (animateAll.getAsBoolean() || hoverCard != null);
		if (wanted == frameTimer.isRunning()) {
			return;
		}
		if (wanted) {
			frameTimer.start();
		} else {
			frameTimer.stop();
			// Whatever frame each card stopped on is not its picture: the list goes back to the stills, so it
			// looks the same when it comes back as it did before it went away.
			stillPictures();
		}
	}

	/** Every card back to its still picture (the frames stopped, or were never playing). */
	private void stillPictures() {
		for (Card c : cards) {
			c.showStill();
		}
	}

	/** The pointer entered one of a card's parts; the card plays until it leaves all of them. */
	void onCardEnter(Card card) {
		if (hoverCard == card) {
			return;
		}
		Card previous = hoverCard;
		hoverCard = card;
		if (previous != null && !animateAll.getAsBoolean()) {
			previous.showStill();
		}
		syncFrameTimer();
	}

	/**
	 * The pointer left one of a card's parts. Moving from the picture to the name is an exit from the picture
	 * and an entry into the name, so the card is only left when the pointer is outside the whole card.
	 */
	void onCardExit(Card card, @Nullable MouseEvent e) {
		if (hoverCard != card) {
			return;
		}
		if (e != null && e.getSource() instanceof Component) {
			Point p = SwingUtilities.convertPoint((Component) e.getSource(), e.getPoint(), card.panel);
			if (card.panel.contains(p)) {
				return;
			}
		}
		hoverCard = null;
		if (!animateAll.getAsBoolean()) {
			card.showStill();
		}
		syncFrameTimer();
	}

	// ---------------------------------------------------------------- preview

	/**
	 * Stands the beam (or an orbit's riders) in front of the player. The crop lands at the top of the tab,
	 * which is usually scrolled off when a card far down the list is used, so the picture is brought into view
	 * (Swing scrolls the least it can, and does nothing when the box is already visible).
	 */
	private void showPreview(BeamDefinition def, String name) {
		Ui.setFitted(previewStatus, "Standing " + name + " in front of you...", W);
		preview.showNow(def);
		previewPanel.scrollRectToVisible(new Rectangle(0, 0, previewPanel.getWidth(), previewPanel.getHeight()));
	}

	@Override public void onPreviewImage(BufferedImage image) {
		previewImage.setIcon(new ImageIcon(image));
		Ui.fixed(previewImage, W, Math.max(24, image.getHeight()));
		if (previewImage.getParent() == null) {
			previewPanel.add(previewImage, BorderLayout.CENTER);
		}
		revalidate();
		repaint();
	}

	@Override public void onPreviewStatus(String status) {
		paintStatus(status);
	}

	/**
	 * The status line, with the Undo offer ranking above the preview's lines: while a delete can be undone the
	 * line is the delete's and the preview's latest is kept behind it, painted when the offer ends.
	 */
	private void paintStatus(String status) {
		if (deleted != null) {
			statusBehindUndo = status;
			return;
		}
		Ui.setFitted(previewStatus, status, W);
	}

	/** The status label pinned to what is left of the column beside the Undo button, while there is one. */
	private void syncStatusRow() {
		boolean undo = deleted != null;
		statusRow.removeAll();
		statusRow.add(previewStatus, BorderLayout.CENTER);
		if (undo) {
			// Ui.tight(2, ...) = the button plus 2 px each side: 42 + 4 = 46; the row's own gap adds 4 more.
			statusRow.add(Ui.tight(2, undoBtn), BorderLayout.EAST);
		}
		Ui.fixed(previewStatus, W - (undo ? 50 : 0), Math.max(18, previewStatus.getPreferredSize().height));
		statusRow.revalidate();
		statusRow.repaint();
	}

	// ---------------------------------------------------------------- delete

	/**
	 * The one destructive action in the tab, so it asks first and says how many items wear the half
	 * ({@link #deleteMessage}): the store keeps the OTHER half of every assignment that pointed here and drops
	 * only this one, and an item left with neither half has no effect at all. Then the delete can be undone
	 * for {@value #UNDO_MS} ms from the status line: what is captured here is what {@link #undoDelete} writes back.
	 */
	private void confirmDelete(String id, String name, boolean orbit) {
		List<Integer> users = orbit ? store.itemsUsingOrbit(id) : store.itemsUsing(id);
		if (!confirmer.test(deleteMessage(name, orbit, users.size()), orbit ? DELETE_ORBIT_TITLE : DELETE_BEAM_TITLE)) {
			return;
		}
		Deleted d = orbit ? Deleted.orbit(store.getCustomOrbit(id), name) : Deleted.beam(store.getCustomBeam(id), name);
		if (d == null) {
			return;
		}
		for (int itemId : users) {
			Assignment a = store.getAssignment(itemId);
			if (a != null) {
				d.wearers.add(a.withHalves(a.beamId, a.orbitId));
			}
		}
		if (orbit) {
			store.deleteCustomOrbit(id);
		} else {
			store.deleteCustomBeam(id);
		}
		offerUndo(d);
	}

	/** The Yes / No box, with the tab as its parent (the real {@link #confirmer}). */
	boolean askDelete(String message, String title) {
		return JOptionPane.showConfirmDialog(this, message, title, JOptionPane.YES_NO_OPTION,
			JOptionPane.WARNING_MESSAGE) == JOptionPane.YES_OPTION;
	}

	/**
	 * What the delete dialog asks (F9): the name, and how many items wear this half and what they keep -
	 * "Delete 'Gold'? 4 items use it - they keep their orbit." ("1 item uses it - it keeps its orbit."); with no
	 * item using it, the question alone.
	 */
	static String deleteMessage(String name, boolean orbit, int items) {
		String ask = "Delete '" + name + "'?";
		if (items <= 0) {
			return ask;
		}
		String keeps = orbit ? "beam" : "orbit";
		return items == 1
			? ask + " 1 item uses it - it keeps its " + keeps + "."
			: ask + " " + items + " items use it - they keep their " + keeps + ".";
	}

	/** A delete's Undo offer: "Deleted beam 'Gold'." and the button, for {@value #UNDO_MS} ms. */
	private void offerUndo(Deleted d) {
		deleted = d;
		statusBehindUndo = null;
		Ui.setFitted(previewStatus, "Deleted " + (d.orbit ? "orbit '" : "beam '") + d.name + "'.", W);
		syncStatusRow();
		undoTimer.restart();
	}

	/** The ten seconds are up: the offer goes, and the line under it is painted. */
	void expireUndo() {
		if (deleted == null) {
			return;
		}
		deleted = null;
		String behind = statusBehindUndo;
		statusBehindUndo = null;
		syncStatusRow();
		Ui.setFitted(previewStatus, behind == null ? IDLE_STATUS : behind, W);
	}

	/**
	 * Undo: the half goes back into its library under its own id and every item that wore it wears it again
	 * (the other half of each is whatever the item has NOW, so a change made in between is kept). The pictures
	 * are gone with the delete and come back on the next Save.
	 */
	private void undoDelete() {
		Deleted d = deleted;
		if (d == null) {
			return;
		}
		undoTimer.stop();
		deleted = null;
		statusBehindUndo = null;
		if (d.orbit) {
			store.saveCustomOrbit(d.orbitDef.copy());
			for (Assignment a : d.wearers) {
				boolean gone = !store.hasAssignment(a.itemId);
				store.assignOrbit(a.itemId, a.itemName, d.orbitDef.id);
				if (gone) {
					store.setPriority(a.itemId, a.isPriority());
				}
			}
		} else {
			store.saveCustomBeam(BuilderModel.deepCopy(d.beamDef));
			for (Assignment a : d.wearers) {
				boolean gone = !store.hasAssignment(a.itemId);
				store.assignBeam(a.itemId, a.itemName, d.beamDef.id);
				if (gone) {
					store.setPriority(a.itemId, a.isPriority());
				}
			}
		}
		syncStatusRow();
		Ui.setFitted(previewStatus, "Put back " + (d.orbit ? "orbit '" : "beam '") + d.name + "'"
			+ (d.wearers.isEmpty() ? "." : " and its " + (d.wearers.size() == 1 ? "item." : d.wearers.size() + " items.")), W);
	}

	/** What a delete took, kept for its Undo: the definition (a copy) and the assignments that wore it. */
	static final class Deleted {
		final boolean orbit;
		final String name;
		@Nullable final BeamDefinition beamDef;
		@Nullable final OrbitDefinition orbitDef;
		final List<Assignment> wearers = new ArrayList<>();

		private Deleted(boolean orbit, String name, @Nullable BeamDefinition beamDef, @Nullable OrbitDefinition orbitDef) {
			this.orbit = orbit;
			this.name = name;
			this.beamDef = beamDef;
			this.orbitDef = orbitDef;
		}

		@Nullable static Deleted beam(@Nullable BeamDefinition def, String name) {
			return def == null ? null : new Deleted(false, name, BuilderModel.deepCopy(def), null);
		}

		@Nullable static Deleted orbit(@Nullable OrbitDefinition def, String name) {
			return def == null ? null : new Deleted(true, name, null, def.copy());
		}
	}

	// ---------------------------------------------------------------- small helpers

	private static String name(@Nullable BeamDefinition def) {
		return def == null || def.name == null || def.name.trim().isEmpty() ? "(unnamed beam)" : def.name;
	}

	private static String name(@Nullable OrbitDefinition orbit) {
		return orbit == null || orbit.name == null || orbit.name.trim().isEmpty() ? "(unnamed orbit)" : orbit.name;
	}

	/** A full-width hint whose text can never widen the column (truncated, with the whole line as its tooltip). */
	private static JLabel hint(String text) {
		JLabel l = Ui.hint("");
		Ui.setFitted(l, text, W);
		return l;
	}

	/** A kind's sub-heading inside {@value #CATALOGUE}: bold text under the orange section header. */
	private static JLabel kindLabel(String text) {
		JLabel l = Ui.bold(text);
		l.setBorder(new EmptyBorder(6, 0, 2, 0));
		return l;
	}

	private static JPanel dark(JPanel p) {
		p.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		return p;
	}

	/** Whether a button can draw its own label inside the width it is pinned to; "" when it can. */
	static String overflow(JButton b) {
		java.awt.FontMetrics fm = b.getFontMetrics(b.getFont());
		java.awt.Insets in = b.getInsets();
		java.awt.Dimension d = b.getPreferredSize();
		int w = fm.stringWidth(b.getText());
		return w > d.width - in.left - in.right
			? "'" + b.getText() + "' needs " + w + " px in " + (d.width - in.left - in.right)
			: "";
	}

	// ---------------------------------------------------------------- the card

	/**
	 * The panel a card is built into. It exists only so {@link #collect} can pick the cards back out of a
	 * section without keeping a parallel list that a rebuild could leave stale.
	 */
	private static final class CardPanel extends JPanel {
		private final Card card;

		CardPanel(Card card) {
			super(new BorderLayout(0, 3));
			this.card = card;
		}
	}

	/**
	 * One saved beam, saved orbit or catalogue entry, two single-level lines inside the {@value PresetsTab#W}
	 * px column:
	 *
	 * <pre>
	 * | [64 x 64]  Name                      |  64 + 6 + 135 = 205
	 * |            what it is made of        |
	 * | [        Edit         ]        [...] |  177 (pinned) + 4 + 24 = 205
	 * </pre>
	 *
	 * The rest of the actions are the {@code ...} menu, because a second button would leave neither room to
	 * draw its own label.
	 */
	final class Card {
		/**
		 * What the card acts on: a beam id, an orbit id, or a {@link StockEffect#name()} for a catalogue entry -
		 * and what the tests address it by. Unique across the tab: the two libraries mint their own UUIDs and a
		 * catalogue entry is one half or the other, never both.
		 */
		final String key;
		final String title;
		final String summary;
		/** True when this card is the ORBIT half of a drop, false when it is the BEAM half. */
		final boolean orbit;
		final CardPanel panel;
		final JLabel icon = new JLabel("", JLabel.CENTER);
		private final BufferedImage still;
		/** The moving picture, already at {@value PresetsTab#ICON} px; empty when this card has none. */
		private final List<BufferedImage> movie;
		/** Which frame is on the label, or -1 for the still picture. */
		private int frame = -1;
		JButton actionBtn;
		JButton menuBtn;
		private Runnable onPreview;
		@Nullable private Runnable onDelete;

		Card(String key, String title, String summary, boolean orbit, BufferedImage still, List<BufferedImage> movie) {
			this.key = key;
			this.title = title;
			this.summary = summary;
			this.orbit = orbit;
			this.still = still;
			this.movie = movie;
			this.panel = new CardPanel(this);
		}

		/**
		 * @param actionText "Edit" for something saved, "Build on this" for a catalogue entry
		 * @param onDelete the menu's second item, or null for a catalogue entry (nothing to delete)
		 */
		void build(String actionText, String actionTip, Runnable onAction, Runnable onPreview,
			@Nullable Runnable onDelete) {
			this.onPreview = onPreview;
			this.onDelete = onDelete;
			panel.setBackground(ColorScheme.DARKER_GRAY_COLOR);
			panel.setBorder(new EmptyBorder(ROW_PAD, ROW_PAD, ROW_PAD, ROW_PAD));

			icon.setIcon(new ImageIcon(still));
			icon.setToolTipText(title);
			icon.setOpaque(false);
			Ui.fixed(icon, ICON, ICON);

			JLabel name = Ui.bold("");
			Ui.setFitted(name, title, TEXT_W);
			Ui.fixed(name, TEXT_W, 18);
			JLabel note = Ui.hint("");
			Ui.setFitted(note, summary, TEXT_W);
			Ui.fixed(note, TEXT_W, 16);

			// Anchored north so the two lines of text sit at the top of the 64 px picture, not spread down it.
			JPanel text = dark(new JPanel(new BorderLayout()));
			JPanel stack = dark(Ui.column());
			stack.add(name);
			stack.add(note);
			text.add(stack, BorderLayout.NORTH);
			JPanel line1 = dark(Ui.bar(GAP, icon, text, null));

			actionBtn = Ui.fixed(Ui.smallButton(actionText, actionTip, e -> onAction.run()), BTN_W, 20);
			JPanel buttons = dark(Ui.grid(4, actionBtn));

			JButton more = Ui.smallButton("...", "More for " + title, e -> {
				Component source = (Component) e.getSource();
				menu().show(source, 0, source.getHeight());
			});
			// MEASURED: the three dots are 9 px in the sidebar's small face, and Ui.smallButton's 5 px side
			// margins leave only 8 inside a 24 px button - the label would be drawn clipped. The margin comes
			// off (the border stays, so it still looks like the two buttons beside it) and 16 px are left.
			more.setMargin(new Insets(1, 1, 1, 1));
			menuBtn = Ui.fixed(more, MENU_W, 20);

			JPanel line2 = dark(Ui.bar(4, null, buttons, menuBtn));

			panel.add(line1, BorderLayout.CENTER);
			panel.add(line2, BorderLayout.SOUTH);

			// The listener goes on every part that takes mouse events of its own: a tooltip alone makes a label a
			// mouse target (ToolTipManager registers itself on it), so without this the card would never see the
			// pointer enter its name, its picture or its buttons.
			MouseAdapter hover = new MouseAdapter() {
				@Override public void mouseEntered(MouseEvent e) {
					onCardEnter(Card.this);
				}

				@Override public void mouseExited(MouseEvent e) {
					onCardExit(Card.this, e);
				}
			};
			for (Component c : new Component[]{panel, icon, name, note, line1, line2, actionBtn, menuBtn}) {
				c.addMouseListener(hover);
			}
		}

		/**
		 * The {@code ...} menu, built fresh on every press: "Preview in-world" for anything, and "Delete" for a
		 * saved beam or orbit (a catalogue entry cannot be deleted - it is the catalogue).
		 */
		JPopupMenu menu() {
			JPopupMenu menu = new JPopupMenu();
			JMenuItem show = new JMenuItem(PREVIEW_ITEM);
			show.addActionListener(a -> onPreview.run());
			menu.add(show);
			if (onDelete != null) {
				JMenuItem del = new JMenuItem(DELETE_ITEM);
				del.addActionListener(a -> onDelete.run());
				menu.add(del);
			}
			return menu;
		}

		/** Draws the {@code tick}th frame; a card that ships none keeps its still. */
		void showFrame(int tick) {
			if (movie.isEmpty()) {
				return;
			}
			int next = Math.floorMod(tick, movie.size());
			if (next == frame) {
				return;
			}
			frame = next;
			// setIcon only - the label is pinned to ICON px, so a frame swap never re-lays the card out.
			icon.setIcon(new ImageIcon(movie.get(frame)));
		}

		/** Back to the one still picture (the frames stopped playing, or never started). */
		void showStill() {
			if (frame < 0) {
				return;
			}
			frame = -1;
			icon.setIcon(new ImageIcon(still));
		}

		/** Every button that cannot draw its own label inside the width it is pinned to; "" when they all can. */
		String overflow() {
			StringBuilder out = new StringBuilder();
			for (JButton b : new JButton[]{actionBtn, menuBtn}) {
				String o = PresetsTab.overflow(b);
				if (!o.isEmpty()) {
					out.append(out.length() == 0 ? "" : "; ").append(o);
				}
			}
			return out.toString();
		}
	}
}
