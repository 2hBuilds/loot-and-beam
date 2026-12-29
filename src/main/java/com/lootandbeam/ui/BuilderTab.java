package com.lootandbeam.ui;

import com.lootandbeam.catalog.StockEffect;
import com.lootandbeam.model.BeamDefinition;
import com.lootandbeam.model.BeamLayer;
import com.lootandbeam.model.EffectDefaults;
import com.lootandbeam.model.EffectKind;
import com.lootandbeam.model.OrbitDefinition;
import com.lootandbeam.model.OrbitDefinition.Direction;
import com.lootandbeam.model.OrbitDefinition.Lane;
import com.lootandbeam.model.OrbitDefinition.Pattern;
import com.lootandbeam.store.BeamStore;
import com.lootandbeam.ui.BuilderModel.Chip;
import com.lootandbeam.ui.BuilderModel.Thing;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.Point;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import javax.annotation.Nullable;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JSlider;
import javax.swing.JSpinner;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.border.EmptyBorder;
import javax.swing.event.ChangeListener;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;

/**
 * "Build", the WORKBENCH, one thing at a time (rings-and-beams proposal 2026-09-07, addendum H of 2026-09-08,
 * which overrides G8 and C13, addendum I of the same day - pure ON/OFF cells and the Repeat row - which
 * overrides H3, H4, H5 and H9, addendum J of 12:55 - the SLOT RINGS in the orbit cells - which overrides I1
 * for those cells and the copies and pattern rows, addendum K of 16:40 - THE LIST IS THE EDITOR - which
 * overrides H2's chips and the settings panel of H3/H4/I3, and addendum L of 22:40 - SAVE ONLY SAVES, the K7
 * corner closed, one pet per build - which confirms H6 as built): a thin view over {@link BuilderModel} that
 * stands the bench on a tile in front of the player and lets the user work on ONE thing at a time - the beam in
 * the middle, or one of the two orbits round it. The bench itself is only ever seen in the WORLD; the panel holds
 * the controls and says where to look.
 *
 * <p><b>The selector (H1).</b> The first row of the tab is three toggle buttons, {@code Beam | Orbit 1 | Orbit 2}
 * ({@link Thing}), exactly one of them lit, and a small {@code Load} button at its right end. Every orbit is a
 * ring with its own size, places, speed and direction; rings 3 to 6, once added with "Add ring", get a row of
 * their own buttons under it. Under the rows a grey hint says so.
 * Nothing else stands above the preview.
 *
 * <p><b>The bench is the WORLD (H2, and the user's decision of 2026-09-08 10:48).</b> There is no
 * picture of the bench in the panel: the build stands on the workbench tile in front of the player and is
 * watched THERE. Where the picture was, one compact row says so - the grey {@value #LIVE_HINT} with "Re-place"
 * at its right end (the workbench tile is pinned once it is found, and only that button moves it,
 * {@link PreviewService#repin()}). What stands on it is the CENTRE workbench slot and nothing else: every
 * request this tab makes carries the centre definition and null for both flank slots
 * ({@link #workbenchRequest()}), so {@link com.lootandbeam.effects.BeamManager#showWorkbench} clears the flanks
 * and nothing stands beside the bench. The layer turned on, the one turned off and every edit are watched
 * happening on that one tile - which is why the panel's own crop of it is gone: the "YOUR BEAM"
 * box that stood here until 2026-09-08 (and the pair of before/after crops before that) showed the user a
 * second, later copy of what was already in front of them. Under the live row is the tab's ONE status line:
 * what the tab has to say (a removal and its ten-second undo, what Save wrote, what a full ring cost another rider)
 * and, from the preview, only a PROBLEM the user has to act on ({@link #onPreviewStatus(String)}: "Preview tile
 * is off screen...", "No room in front of you..."); the service's ordinary progress lines say nothing here now
 * that no picture waits on them.
 *
 * <p><b>The build list IS the editor (K1, K2 - the user's decision of 2026-09-08 16:40).</b> Directly under the
 * status line, under the title "In this build:" (with the budget - "n of 60 objects",
 * {@link BuilderModel#budgetLabel()} - at its right end), stands ONE ROW PER LAYER that is on, above the grid so it
 * is seen without scrolling: the beam layers first, then the Orbit 1 riders, then the Orbit 2 riders
 * ({@link #orderedChips()}), and every row is editable IN PLACE - no selection step is needed to edit, what you
 * built is what you edit. A row ({@link LayerRow}) is two lines inside a thin frame, {@value #W} px wide: line 1
 * is the layer's {@value #ROW_THUMB} px thumbnail, its name (truncated to the room left, the whole label -
 * "Olmlet x3 · Orbit 1", {@link Chip#label()} - in its tooltip), the size arrows {@code <} 25% {@code >}, which
 * step {@link BuilderModel#SIZE_STEPS} as the old cell strip did ({@link BuilderModel#stepSize}), and an
 * {@code x} that removes the layer with the ten-second Undo ({@link #removeLayer}); line 2 is
 * {@code Lift v on ground ^} ({@link BuilderModel#stepLift}), the {@code Orbit 1} / {@code Orbit 2} tag of a rider
 * (a centre piece carries none), and a {@code more v} button that FOLDS OUT, under the row, the layer's remaining
 * knobs: for a beam layer the colour and accent swatches, spin, copies, fade, turn, float, start, the Repeat row of
 * a one-shot effect (below), order, and the exact numbers; for a rider the {@code Default: Use as my default |
 * Reset} row (your own starting size and lift for that pet, {@link BeamStore#setEffectDefault}). ONE fold is open
 * at a time - opening another closes the first ({@link #toggleFold}) - and its knobs are bound to the row's OWN
 * layer ({@link #foldIndex()}), whichever row is selected. Clicking the row's thumbnail or its name SELECTS the
 * row ({@link #selectChip}): it takes the gold frame, its thing is lit so its cell shows in the grid below - with
 * its slot ring, for a rider - and its cell is drawn a shade brighter; nothing else happens on select. The selected
 * row is the layer IN HAND that the dev bridge's {@code size=} / {@code lift=} / {@code repeat=} write on
 * ({@link #editLayer(Consumer)}). With nothing on, the list is the one grey line {@value #NOTHING_YET}.
 *
 * <p><b>What went with it (K3).</b> The chips row, the settings panel under the grid (its knobs are in the rows
 * and their folds) and the {@code Remove layer} button (the row's {@code x}) are gone. The hints "Click a beam
 * to add it." / "Click a pet to add it to Orbit 1." ({@link #BEAM_HINT}, {@link #orbitHint}) stand under the grid
 * only while the WHOLE build is empty. The lane rows stay under the orbit grid: they are per lane, not per layer.
 *
 * <p><b>One section at a time (H3, H4, with the Spread row of J4).</b> While Beam is lit the
 * tab shows the catalogue grid of centre effects (beams, spell effects, centre-only creatures, scenery beams);
 * while an orbit is lit, the pets-and-objects grid with that lane's three rows under it -
 * {@code Direction: Counter | Idle | Clockwise}, {@code Speed: Slow | Normal | Fast} and
 * {@code Spread: Grouped | Alternating | Shuffled} (and a {@code Shuffle} row while Shuffled) - the first two one
 * lane-level {@link BuilderModel} call each ({@code setDirection}, {@code setSpeed}) on the lit lane, the third a
 * QUICK FILL of that lane's slot map ({@link BuilderModel#fill}, below). That lane's heading - "Orbit 1 · on the
 * pile" with "n places" ({@link BuilderModel#riderCapacity(int)}) at its right - stands on a row of its
 * OWN above the "Animate all" row that heads the grid. Nothing per layer stands under the grid any more (K3).
 *
 * <p><b>Every cell is an ON/OFF switch (I1, I2 - the user's decisions of 2026-09-08 12:25 and 12:42; K4).</b> A
 * click on a cell that is not in the build turns that layer ON at once ({@link #clickEffect} is
 * {@link BuilderModel#toggleEffect}): it is a KEPT layer from that moment - its row appears in the list and is
 * selected, the cell gets the gold frame and the tick, the world shows it - seeded with its defaults (the
 * catalogue's layer with the player's per-effect default of section C laid over it), so it can be tweaked in its
 * row straight away. A click on a lit cell turns the layer OFF, whether or not it is the one in hand: removed,
 * with the ten-second Undo on the status line ({@link #removeLayer}), its row gone,
 * the cell plain. Turned on again it starts from the defaults - a size changed and then removed is not
 * remembered; the Undo, which puts the very layer back (in hand, when that is where it was taken from), is the
 * way to have it as it was. There is no try-out, no dashed frame, no "Add layer" and no "Cancel": what stands in
 * the world IS the build, so nothing is dropped by a switch of the selector, a load, a save or a tab switch. A
 * click that cannot join is refused (I2, {@link BuilderModel#canAddEffect}), and only such a cell is
 * dimmed, with the tooltip that says why. Every other cell says what its click does: "click to add", "click to
 * remove".
 *
 * <p><b>The ring in a LIT orbit cell (J1-J3 of 2026-09-08 12:55, narrowed by the user at 15:50).</b> An orbit lane
 * has FIXED places at fixed angles - four on the pile (0, 512, 1024 and 1536 JAU), eight around it
 * ({@code k x 256}) - and a rider copy stands in exactly one of them: the lane's SLOT MAP ({@link Lane#slots}) is
 * where every rider is, and a layer's copies are the places it holds. So a cell of the Orbit 1 / Orbit 2 grids
 * whose pet IS IN THE BUILD on the lit lane draws, OVER its picture, a ring of dots at that lane's slot angles
 * ({@link GridCell.RingIcon}): GREY for an empty place, ORANGE for one held by another pet, YELLOW for one held by
 * this cell's own pet. EVERY OTHER CELL shows its plain picture and nothing else - a pet that is not in the build,
 * a pet that rides the other orbit, a centre piece - because the ring on all of them buried the pictures the grid
 * is there to show (seen live 2026-09-08 15:50, which narrows J2's "on every cell, lit or not"). A pet is in the
 * build ONCE (L3): on the OTHER orbit's grid its cell still wears the tick, draws no ring, and says so in its tip -
 * "Olmlet rides Orbit 1 - click turns it off; click again to bring it here." ({@link GridCell#tooltip}). The ring is the
 * mark of a pet that is IN: it goes up the moment the cell is turned on, holding the places the seed took, and
 * comes down with it. A dot is {@value #DOT_D} px with a {@value #DOT_HIT} px hit area (a click 5 px off its
 * centre still lands), its angle 0 is due south, at the bottom of the picture, as it is in the world, and its tip
 * says what a click does: "Slot 1: empty - click to put Olmlet here", "Slot 1: Rocky - click to replace it with
 * Olmlet", "Slot 1: Olmlet - click to clear" ({@link GridCell#dotTip}). A click on a dot puts THAT CELL's pet on
 * that place ({@link #clickSlot}, through {@link BuilderModel#setSlot} / {@link BuilderModel#clearSlot}): another
 * pet's copy on the place is overwritten (its layer loses that copy, and a layer left with no place is removed
 * with the ten-second Undo, exactly as a cell click removes one), and a yellow dot is cleared (the last copy
 * removes the layer, Undo). The model still turns a pet ON for a dot of its own ({@link BuilderModel#setSlot}),
 * but only the dev bridge's {@code slot=<k>|<EFFECT>} can ask for that now: a cell with no ring has no dots, so a
 * click anywhere on it is the plain ON switch. The picture itself is the ON/OFF switch of the whole pet, its
 * seed's copies going into the first free places. The ring follows every change of the model - a row's x, the
 * lane rows, the Undo, a load - because {@link #syncCells} reads the map, and where that pet stands
 * ({@link BuilderModel#laneOf}), back off the model each time. A rider's row has NO Copies row in its fold (the
 * dots ARE the copies), and the lane's third row is {@code Spread: Grouped | Alternating | Shuffled} (+ Shuffle):
 * a QUICK FILL ({@link BuilderModel#fill}) that re-paints the map with the lane's pets and the copies they already have, in
 * that order, evenly spread round the circle - it adds no copy and takes none away, and the row rings the fill
 * last applied ({@link BuilderModel#pattern}).
 *
 * <p><b>Repeat for one-shot effects (I4).</b> An effect whose recipe does not loop - a strike, a column, a
 * burst; {@link com.lootandbeam.model.EffectRecipe#isOneShot()} - plays again on a timer:
 * {@link BeamLayer#repeatSeconds} in {0, 2, 4, 8}, seeded at {@link StockEffect#ONE_SHOT_REPEAT_SECONDS} and
 * drawn by the renderer on the beam's shared clock (hidden when a play ends, started again every
 * {@code repeatSeconds} x 50 cycles). The fold of such a layer's row carries the row
 * {@code Repeat: Once | 2 s | 4 s | 8 s} - a {@value #REPEAT_LABEL_W} px label and four ringed buttons, 212 px -
 * bound to that layer through {@link #editFoldLayer}; a looping layer's fold has no such row. The footnote under
 * the grid reads "* = repeats (see Repeat)", and a one-shot cell's tip ends "repeats every 4 s by default" until it
 * is lit.
 *
 * <p><b>The bench holds TWO HALVES, from two libraries.</b> The BEAM is what stands in the middle of the tile
 * and lives in {@code custom-beams.json}; the ORBIT is what circles it - the riders on their two lanes - and
 * lives in {@code custom-orbits.json}. The {@code Load} menu (H7) is the way to swap ONE half under the other:
 * {@code Load beam} (No beam, then the saved beams), {@code Load orbit} (No orbit, then the saved orbits), then
 * Rename, Save as new and Delete for each half - the behaviours the old combos and their {@code ...} menus had,
 * prompts included: a load asks Save / Discard / Cancel while THAT half is dirty. Giving an item what is on the
 * bench is not a door of its own any more: it is what Save does while the bench is BOUND (below).
 *
 * <p><b>Bound to an item: ONE FLOW (M1, M2, M4 of 2026-09-09).</b> Every way of giving an item a beam - the
 * inventory's "Set beam", a drop row, the Items tab's "Change" - opens this tab BOUND to that item
 * ({@link #bindTo}, from {@code LootAndBeamPanel.openBuilderFor}, which asks {@link #canLeave()} first). The bench
 * then holds the item's own pair, so a second visit EDITS what the item wears rather than starting again; an item
 * with nothing gets a fresh, EMPTY bench - no seeded beam, {@value #NOTHING_YET} - because what is built from here
 * is built for that item. Under the selector stands the {@value #FOR_PREFIX} line with the item's name, a
 * {@value #REMOVE_FOR_LABEL} button while the item actually wears something (contract N2, 2026-09-11: one click
 * takes the beam, the orbit AND the library halves only that item uses off it, {@link RemoveFlow}, and the panel
 * lands on the Items tab where the ten-second Undo stands - {@link #canLeave()} is not asked, because the bench is
 * being emptied on purpose) and a small
 * {@code x} that lets it go ({@link #unbind()}: plain building, the bench untouched), and the Save button reads
 * "Save for Dragon bones" ({@link #saveButtonText()}). That press ({@link #saveForItem}) writes both halves - a
 * half NEW to its library is named after the item ("Dragon bones beam" / "Dragon bones orbit") with no dialog at
 * all, a half loaded from a library is written in place under its own name, exactly as H6 says - and then hands
 * the pair to {@link SaveFor}, which writes it onto every id of that name; the status line says
 * {@code "Saved and set for Dragon bones - drop one to see it."}, the bench STEPS OUT OF THE WORLD (F22: the
 * preview comes down and the bench itself is untouched, because what there is to look at now is a drop of that
 * item, not a second copy of the beam standing beside it - an edit, "Re-place" or a return to this tab brings it
 * back, {@link #stepAsidePreview()}) and the bench stays bound and clean. An EMPTY bound bench saved is
 * how an item LOSES its beam: one confirm ({@link #removeQuestion}) and the item is cleared, nothing written to
 * either library. The Load menu keeps its place in this: {@code Load beam "Gold"} then Save for the item is how
 * one build is reused on many items without rebuilding it, and {@code No beam} / {@code No orbit} there is how
 * one half alone is taken off the item. The binding ends with the {@code x}, with Discard, and with a "+ New"
 * door from the Presets tab; loading a saved half KEEPS it (it loads into the bench), and so does a tab switch -
 * the bench survives one (I1), and so does what it is for.
 *
 * <p><b>Saving is explicit, ONE Save writes every unsaved half, and Save only saves (H6, confirmed as built by
 * L1; while the bench is bound to an item the button is the bound Save of M2 above, which asks no name and
 * assigns).</b> The Save button never renames: a half that is NEW to its library is asked a name in the one dialog (a
 * field for each such half, the beam prefilled from {@link #savePrefill}, the orbit from {@link #orbitPrefill}:
 * "Olmlet trio", "Olmlet and Rocky", and a line "updates 'Trio' (used by 3 items)" for a half the store already
 * has), a KNOWN half is written in place with no dialog at all, and Rename, Save as new and Delete are explicit
 * actions of the Load menu. The button's TOOLTIP says what the press will do, computed from the bench every time
 * the button is synced ({@link #saveTip}, through {@link #syncDirty}): "Saves 'Gold' and 'Trio' in place. Gold
 * is used by 3 items. Rename or copy from the Load menu." for known halves (the "used by" sentence only for a
 * half an item uses), "Asks a name for the new beam." / "... the new orbit." for a new half (both when both are
 * new; the asking sentence first when one half is new and the other known), and "Nothing to save." when the
 * bench is clean. A name longer than {@value #TIP_NAME_CHARS} characters is cut to an ellipsis in the tip
 * ({@link #tipName}), so the longest tip stays short enough to read. The writes go through
 * {@link BeamStore#saveCustomBeam} and {@link BeamStore#saveCustomOrbit}. The ONE status line under the buttons
 * names the loaded halves and says which is on disk - "Gold saved - Trio unsaved." ({@link #savedStateText()}).
 * An EMPTY beam that was never saved is "No beam" and is not written (nor an orbit with no riders); a stored
 * half emptied on the bench is written empty, since the bench is what you see. Discard reloads both halves from
 * the store. Leaving a dirty bench (another beam or orbit from the Presets tab, a new one) asks
 * Save / Discard / Cancel.
 *
 * <p><b>Unchanged rules (H8).</b> A full ring makes room (a rider holding several places gives one up and the
 * status line says so, {@link BuilderModel#lastMadeRoom()}); every
 * cell a click would do something to is drawn at full brightness, and only a cell that cannot join at all
 * ({@link BuilderModel#canAddEffect}) is drawn from
 * the half-brightness copy; the per-half storage bounds; the per-pet defaults (a right-click on a pet cell
 * offers them too); pictures captured on Save; the pinned workbench; the {@value #W} px width rule - every row
 * is laid out at {@value #W} px inside a 6 px margin, with {@link Ui#fixed} on everything that could grow, and
 * {@code BuilderTabTest} measures the widest row in the sidebar's own face.
 *
 * <p><b>The pictures move.</b> An effect that ships an animation strip ({@link Thumbnails#strip}) plays it
 * while the pointer is on its cell, and every cell of the shown section plays while "Animate all" is ticked
 * ({@code LootAndBeamConfig.animateGrid}). One {@value #FRAME_MS} ms timer serves both and runs only while a
 * grid is really on the screen.
 *
 * <p><b>The step machine</b> of {@link BuilderModel} ({@link BuilderModel.Step#EDITING}) is no longer a screen of
 * this tab: the rows and their folds edit their layers straight through the model while the model stays
 * {@link BuilderModel.Step#IDLE}. The dev bridge's {@code edit=} / {@code done} still enter and leave it through
 * {@code DevCommands.beginEdit} / {@code DevCommands.endStep} (test source set since the 2026-09-17 hub reduction;
 * they also select the row), and every tab action that the model refuses inside a step ends the step first.
 *
 * <p><b>The bench owns the preview while the tab shows it (hardening contract F4, F8, 2026-09-09).</b>
 * {@link #wantsPreview()} - the tab is on screen and the bench has something to stand - is what the panel hands
 * {@link PreviewService#setKeepAlive}: while it is true the service's 90 s safety timeout leaves the bench
 * alone, puts it back after a scene load and re-fires it when the liveness check finds nothing standing; the two
 * lines it says then ({@link PreviewService#SCENE_RELOADED}, {@link PreviewService#PREVIEW_RESTORED}) are shown
 * on the status line for {@value #PREVIEW_NOTE_MS} ms over the routine lines of the re-spawn, and then treated
 * as routine. The beam picker opened over this tab takes the preview slot for its hover and hands it back
 * through {@code restorePreview()} when it closes. The Presets tab's doors ask {@link #canLeave()} BEFORE the
 * tab switch, so a Cancel leaves the user where they were.
 *
 * <p><b>The bench tells the truth about the library (F9, F12).</b> {@link #refreshSaved()} remembers which half
 * it last saw in the store; a half whose id has since left the store (deleted on the Presets tab) reads
 * "Gold unsaved (deleted from the library)" with Save enabled, and the bound Save writes it back before it hands
 * the id over - an id the store does not hold is never assigned ({@value #SAVE_FIRST}). While the store cannot read its files
 * ({@link BeamStore#isLoaded()} false) every save notice ends "(this session only - see the notice above)" - the
 * panel's red banner says why - and the write itself still happens: the store keeps the edits for the session.
 *
 * <p>EDT only. Widgets are refreshed from the model under the {@code updating} guard so a programmatic
 * {@code setValue} never writes back. The preview is cleared whenever the tab is hidden ({@link #onHidden()}:
 * tab switch, sidebar closed, plugin stop) and re-requested when it is shown again; while hidden the tab
 * neither asks the world for anything nor takes a status from it - another tab, or the beam picker's hover
 * preview, owns the tiles then. The modal questions go through {@link Prompts}, so the tests can answer them
 * without a dialog.
 */
final class BuilderTab extends JPanel implements PreviewService.Sink {
	/** The Load menu's first row of "Load beam": the bench keeps its orbit and loses its centre pieces. */
	static final String NO_BEAM_ITEM = "No beam";
	/** The Load menu's first row of "Load orbit": every rider leaves the bench; the beam stays. */
	static final String NO_ORBIT_ITEM = "No orbit";
	/**
	 * The most characters of a half's name the Save button's tip carries (L1): a longer one is cut to an ellipsis
	 * ({@link #tipName}), so the longest tip - two known halves, both used by items - stays under 200 characters
	 * (the user raised the cut from 12 to 20 on 2026-09-09 so a name like "Ring test orbit" reads whole).
	 */
	static final int TIP_NAME_CHARS = 20;
	/** The Load menu's two submenus and six actions (H7), as they read. */
	static final String LOAD_BEAM_MENU = "Load beam";
	static final String LOAD_ORBIT_MENU = "Load orbit";
	static final String RENAME_BEAM_ITEM = "Rename beam...";
	static final String RENAME_ORBIT_ITEM = "Rename orbit...";
	static final String SAVE_BEAM_AS_NEW_ITEM = "Save beam as new...";
	static final String SAVE_ORBIT_AS_NEW_ITEM = "Save orbit as new...";
	static final String DELETE_BEAM_ITEM = "Delete beam...";
	static final String DELETE_ORBIT_ITEM = "Delete orbit...";
	/** What separates the two halves on the status line: "Gold saved - Trio unsaved." */
	static final String HALVES_SEPARATOR = " - ";
	/** The grey line under the selector (H1); 199 px in the sidebar's small face, inside the column. */
	static final String SELECTOR_HINT = "Up to 6 orbits · 60 objects in all";
	/**
	 * The head of the line under the selector while the bench is BOUND to an item (M1): "For: Dragon bones". The
	 * name is fitted to what the line has left ({@link #FOR_LABEL_W}) with the whole of it in the tooltip, and the
	 * {@code x} at the row's right end unbinds.
	 */
	static final String FOR_PREFIX = "For: ";
	/** The tooltip of the {@code x} at the right end of the For line (M4): it lets the item go, and nothing else. */
	static final String UNBIND_TIP = "Build without setting it on an item; nothing on the bench changes";
	/**
	 * The word on the For line's Remove button (N2), between the item's name and the {@code x}. It stands there
	 * only while the bound item HAS something to take off, so a bench opened on an item with nothing never shows
	 * a button that would do nothing.
	 */
	static final String REMOVE_FOR_LABEL = "Remove";
	/** What the Save button says while the bench is not bound to anything (H6). */
	static final String SAVE_LABEL = "Save";
	/**
	 * The grey half of the live row (H2): where the panel's picture of the bench used to be, the words that say
	 * where to look instead. 150 px in the sidebar's small face (measured 2026-09-08), which is what the row's
	 * arithmetic is built on ({@link #REPLACE_BTN_W}, {@link #LIVE_GAP}).
	 */
	static final String LIVE_HINT = "Live on the tile in front of you";
	/** The title of the build list (K1): one row per layer that is on. */
	static final String LIST_TITLE = "In this build:";
	/** The build list with no layer in the build (K1); 202 px in the small face, inside the column. */
	static final String NOTHING_YET = "Nothing yet - pick a beam or orbit above.";
	/**
	 * The grey line under the Beam grid while the WHOLE build is empty (K3; I3's hint, narrowed): 107 px in the
	 * small face. With anything on, nothing per layer stands under the grid - the rows are the editor.
	 */
	static final String BEAM_HINT = "Click a beam to add it.";
	/** The {@code more} button of a row (K2), closed and open: it folds the layer's remaining knobs out under the row. */
	static final String MORE_CLOSED = "more v";
	static final String MORE_OPEN = "less ^";
	/** The four words of the Repeat row (I4), one per entry of {@link BeamLayer#REPEAT_SECONDS}: 0, 2, 4, 8 seconds. */
	static final String[] REPEAT_LABELS = {"Once", "2 s", "4 s", "8 s"};
	/**
	 * The footnote under a grid that offers a one-shot effect (I4): the star on a cell means the effect plays
	 * again on the Repeat row's gap. It read "* = plays once." until 2026-09-08, when one-shots started repeating.
	 */
	static final String ONE_SHOT_NOTE = "* = repeats (see Repeat).";
	/** The label of the lane's third row (J4): the quick fills that re-paint the lit lane's slot map. It read "Pattern" until 2026-09-08. */
	static final String SPREAD_LABEL = "Spread";
	/**
	 * A dot of the ring a LIT orbit cell draws (J2): its diameter, and the diameter of the area a click on it lands in
	 * - at least 12 px, so a click 5 px off the dot's centre still hits it ({@link GridCell.RingIcon#dotAt}). Eight
	 * dots on a ring of radius {@value #RING_R} are 18 px apart, so no two hit areas overlap.
	 */
	static final int DOT_D = 9;
	static final int DOT_HIT = 13;
	/**
	 * The radius of the ring the dots stand on, px out from the centre of the {@value #GRID_THUMB} px picture. 24
	 * keeps every dot inside the picture (32 - 24 - 5 = 3 px to spare) and keeps the diagonal dots of the eight-place
	 * ring clear of the {@value #RIDER_TICK} px tick badge in the corner (their halos are 12 px apart, centre to
	 * centre, and 11 would touch).
	 */
	static final int RING_R = 24;
	/**
	 * The tick badge a lit RIDER cell wears, px: the smallest {@link #withTick} draws, so it fits in the corner
	 * beside the ring. A centre cell keeps the 16 px badge it always had; nothing shares its corner.
	 */
	private static final int RIDER_TICK = 9;
	/** The three dot colours of J2: an empty place, one held by another pet, one held by this cell's pet. */
	static final Color DOT_EMPTY = new Color(160, 160, 160);
	static final Color DOT_OTHER = ColorScheme.BRAND_ORANGE;
	static final Color DOT_MINE = new Color(255, 232, 64);
	/** The dark halo round every dot, so a grey dot reads on a grey picture and a yellow one on a gold beam. */
	private static final Color DOT_HALO = new Color(0, 0, 0, 170);
	/** How long the removal undo, and any other one-off notice, stays on the status line. */
	private static final int NOTICE_MS = 10_000;
	/**
	 * How long the preview's two return lines (a scene load, the liveness re-fire; F4) stay on the status line
	 * before they count as routine: the re-spawn's own "Previewing..." follows within a frame and must not wipe
	 * them before they are read. A notice of the tab's own still outranks them; a PROBLEM replaces them at once.
	 */
	static final int PREVIEW_NOTE_MS = 3_000;
	/** What the status line says of a half whose id left the store behind the bench (F9), after its name. */
	static final String DELETED_SUFFIX = " unsaved (deleted from the library)";
	/** The end of every save notice while the store cannot read its files (F12); the panel's banner says why. */
	static final String SESSION_ONLY_SUFFIX = " (this session only - see the notice above).";
	/**
	 * The bound Save refused to hand the item an id (F9): it wrote what it could and a half the bench shows is
	 * STILL not in the library, so nothing was assigned rather than a dangling id being written into the item.
	 */
	static final String SAVE_FIRST = "Not set: a half of this bench is not in the library.";
	/** Status line for a bench with nothing in it: the tiles in front of the player stay empty. */
	private static final String NOTHING_IN_WORLD = "Nothing in the world yet.";
	/**
	 * The two things {@link PreviewService} says while all is well: "Previewing in front of you..." while it
	 * stands the bench up, and "Live preview from the tile in front of you." once its crop arrives. Nothing in
	 * this tab waits on that crop any more, so neither is worth a line of the sidebar ({@link #onPreviewStatus}).
	 * Every OTHER status is shown, so a line this class has never heard of reaches the user instead of being
	 * swallowed - which is the way round that costs a little noise rather than a lost warning.
	 */
	private static final String PREVIEW_WORKING = "Previewing in front of you";
	private static final String PREVIEW_LIVE = "Live preview from";
	/** The generated orbit names: "Orbit 1", and what {@code OrbitDefinition.normalize} calls a nameless one. */
	private static final String ORBIT_NAME_PREFIX = "Orbit ";
	private static final String NAMELESS_ORBIT = "Custom orbit";

	/**
	 * Usable width inside the tab's margin: the sidebar column less the 6 px each side. It is spelled as the
	 * preview's own image width because that is the same number and the whole panel is measured against it.
	 */
	private static final int W = PreviewService.IMAGE_WIDTH;
	/** Left column of a settings row ("Colour", "Size", "Lift", "Copies", "Default"). */
	private static final int LABEL_W = 40;
	/**
	 * Left column of the three lane rows: "Direction" is 45 px in the small face, so the 40 px the settings
	 * rows use would draw it with an ellipsis. With a 2 px gap and three 53 px buttons 1 px apart the row is
	 * 46 + 2 + 4 + 159 = 211 px; the Spread row's 47 + 64 + 48 (for "Alternating", 56 px of text) is the same 211.
	 */
	private static final int LANE_LABEL_W = 46;
	/** One of the selector's three buttons: "Orbit 2" is 35 px of text; three of them, 2 px apart, and the Load button make 211 px. */
	private static final int THING_BTN_W = 49;
	/**
	 * "Load v" inside a 2 px ring at the right end of the selector row. The chevron is the ASCII one the Adjust
	 * fold uses: the RuneScape faces have no U+25BE (the small face draws it as a 2 px missing-glyph sliver),
	 * which is why H7's {@code Load ▾} is not spelled with it here.
	 */
	private static final int LOAD_BTN_W = 52;
	private static final int SWATCH = 14;
	private static final int GRID_COLUMNS = 3;
	static final int GRID_THUMB = 64;
	private static final int GRID_GAP = 6;
	/** A cell: its picture, its name, and the slack the grid has always had under it. */
	private static final int CELL_H = GRID_THUMB + 20;
	/**
	 * A ROW of the build list (K2), inside its 2 px frame ({@link Ui#markSelected}: gold while the row is selected),
	 * so its two lines have {@value #W} - 4 = 209 px between them. Line 1 is the {@value #ROW_THUMB} px thumbnail, the
	 * name, and at the right {@code <} {@value #SIZE_VALUE_W} px {@code >} {@code x} in a 2 px flow
	 * (2 + 20 + 2 + 30 + 2 + 20 + 2 + 18 + 2 = 98), which leaves the name {@value #ROW_NAME_W} px after the two
	 * {@value #ROW_GAP} px gaps. Line 2 is "Lift" ({@value #LIFT_LABEL_W}) then {@code v} {@value #LIFT_VALUE_W} px
	 * {@code ^} (2 + 20 + 2 + 52 + 2 + 20 + 2 = 100), the lane tag in the middle, and {@code more v}
	 * ({@value #MORE_BTN_W}) at the right: 122 + 4 + 39 + 4 + 40 = 209. {@code BuilderTabTest} measures every row
	 * rather than trusting the arithmetic.
	 */
	private static final int ROW_THUMB = 24;
	private static final int ROW_GAP = 4;
	/** The {@code x} at the right end of a row's first line, the width the chips' one had. */
	private static final int ROW_X_W = 18;
	/**
	 * The For line's name (M1): the column less the {@code x} that unbinds and the gap before it, so
	 * {@value #W} - {@value #ROW_GAP} - {@value #ROW_X_W} px are left for "For: &lt;item&gt;" - fitted, with the
	 * whole of it in the tooltip. {@code BuilderTabTest} measures the row rather than trusting the arithmetic.
	 */
	private static final int FOR_LABEL_W = W - ROW_GAP - ROW_X_W;
	/**
	 * The Remove button on the For line (N2), left of the {@code x}: {@value #REMOVE_FOR_LABEL} in the sidebar's
	 * small face inside a margin-less {@link Ui#tinyButton}'s 2 px ring. {@code BuilderTabTest} measures whether
	 * it can draw its own word ({@link #rowOverflow()}) rather than trusting this number.
	 */
	private static final int FOR_REMOVE_W = 48;
	/**
	 * What the name has left while that button stands on the row: the two buttons sit in a gapless flow, so the
	 * line gives up exactly the button's own width and the {@code x} does not move.
	 */
	private static final int FOR_LABEL_REMOVE_W = FOR_LABEL_W - FOR_REMOVE_W;
	/** "Lift" is 16 px in the small face; the label heads the row's second line. */
	private static final int LIFT_LABEL_W = 22;
	/** "more v" / "less ^" in a margin-less ringed button: 29 px of text inside the 2 px ring. */
	private static final int MORE_BTN_W = 40;
	/** The row's frame, each side: what {@link Ui#markSelected} draws. */
	static final int ROW_FRAME = 2;
	/** Between a row's two lines. */
	private static final int ROW_LINE_GAP = 2;
	/** Save / Discard side by side (2 x 104 + 4 = 212 px, inside the column). */
	private static final int ACTION_BTN_W = 104;
	/** How long one frame of an effect's animation strip stays up ({@link Thumbnails#strip}). */
	private static final int FRAME_MS = 150;
	private static final int SLIDER_W = 100;
	private static final int VALUE_W = 55;
	/** A button on the fold's three-button Spin row; the words on them are four letters or fewer. */
	private static final int SMALL_BTN_W = 40;
	/** One of the Copies row's four ("x1".."x4"): 40 + 4 + 4 x 38 + 2 x 5 = 206 px, inside the column. */
	private static final int COPIES_BTN_W = 38;
	/**
	 * The Repeat row (I4: "label 46 px, four ringed buttons"): its label column is the lane rows' one, so "Repeat"
	 * (35 px in the small face) and "Direction" share a left edge, and its four buttons are the Copies row's
	 * width - 46 + 4 + 2 x 5 + 4 x 38 = 212 px, inside the column. A ringed button keeps 34 px for its word
	 * (the 2 px ring is its only inset) and "Once", the widest, is 24 (measured 2026-09-08).
	 */
	private static final int REPEAT_LABEL_W = LANE_LABEL_W;
	private static final int REPEAT_BTN_W = COPIES_BTN_W;
	/**
	 * "Use as my default" on the Default row: 89 px of text in the sidebar's small face (measured 2026-09-07)
	 * inside a 2 px ring, so 96; with "Reset" at {@value #DEFAULT_RESET_W} the row is 40 + 4 + 6 + 96 + 60 = 206 px.
	 */
	private static final int DEFAULT_USE_W = 96;
	private static final int DEFAULT_RESET_W = 60;
	/** One of the direction and speed rows' three buttons; "Clockwise" (48 px) is the widest word. */
	private static final int LANE_BTN_W = 53;
	/** The Spread row's three: "Grouped" (42 px), "Alternating" (56 px), "Shuffled" (44 px), each inside a 2 px ring. */
	private static final int GROUPED_BTN_W = 47;
	private static final int ALTERNATING_BTN_W = 64;
	private static final int SHUFFLED_BTN_W = 48;
	/** "Shuffle" (38 px of text) on its own row under the Spread row, while the lane is Shuffled. */
	private static final int SHUFFLE_BTN_W = 44;
	/** The {@code <} {@code >} and {@code v} {@code ^} of a row's Size and Lift steps (K2). */
	private static final int STEP_BTN_W = 20;
	/**
	 * "150%" (24 px) between the size steps; "on ground" (50 px), "-15/64 tile" or "3/2 tile" between the lift
	 * steps ({@link #heightText}) - {@code BuilderTabTest} measures every lift the arrows and the spinner can reach.
	 */
	private static final int SIZE_VALUE_W = 30;
	private static final int LIFT_VALUE_W = 52;
	/** The right-hand group of a row's first line: the two size steps, the value and the {@code x}, 2 px apart. */
	private static final int ROW_SIZE_GROUP_W = 2 + STEP_BTN_W + 2 + SIZE_VALUE_W + 2 + STEP_BTN_W + 2 + ROW_X_W + 2;
	/** What the name of a row has: the line less the thumbnail, the size group and the two gaps between them. */
	private static final int ROW_NAME_W = W - 2 * ROW_FRAME - ROW_THUMB - ROW_GAP - ROW_SIZE_GROUP_W - ROW_GAP;
	/** The left-hand group of a row's second line: the "Lift" label and its two steps round the value. */
	private static final int ROW_LIFT_GROUP_W = LIFT_LABEL_W + 2 + STEP_BTN_W + 2 + LIFT_VALUE_W + 2 + STEP_BTN_W + 2;
	/** What the lane tag ("Orbit 1", 35 px) of a row has: the line less the lift group, the more button and the gaps. */
	private static final int ROW_TAG_W = W - 2 * ROW_FRAME - ROW_LIFT_GROUP_W - ROW_GAP - MORE_BTN_W - ROW_GAP;
	/**
	 * "Re-place", at the right end of the live row; {@link PreviewService#repin()} behind it. "Re-place" is 44 px
	 * of text in the small face inside a button's 8 px side insets, so 60 is the least it can draw itself at and
	 * this is that with 1 px of slack: 150 px of {@link #LIVE_HINT} + {@value #LIVE_GAP} + 61 = the {@value #W} px
	 * column, measured 2026-09-08.
	 */
	private static final int REPLACE_BTN_W = 61;
	/**
	 * Between the live row's line and its button. BorderLayout charges one gap per side child, so the line is the
	 * bar's CENTRE (one gap, for the button) rather than its WEST (which would cost two and break the column).
	 */
	private static final int LIVE_GAP = 2;
	/** The unit {@link #heightText} reads a lift against, local units: 128 = one tile ({@link BeamLayer#heightOffset}). */
	private static final int TILE_UNITS = 128;
	/** One of the Add ring / Remove ring buttons: 46 + 4 + 2 x 76 + 2 = 204 px, inside the column. */
	private static final int RING_EDIT_BTN_W = 76;
	/** The value between a size row's two steps: "Very far 384" in the small face. */
	private static final int SIZE_NAME_W = 92;

	/**
	 * The one config item this tab owns: {@code LootAndBeamConfig.animateGrid} ("Animate effect pictures"),
	 * behind the "Animate all" tick box above the grid. {@link LootAndBeamPanel} wires this to RuneLite's
	 * {@code ConfigManager} once the plugin hands it one and to a per-session flag until then, so the box
	 * always does something; {@link BuilderTab#animateGridChanged()} pulls the value back in when the config
	 * is changed anywhere else.
	 */
	interface AnimatePref {
		boolean animateGrid();

		void setAnimateGrid(boolean on);
	}

	/**
	 * What the bound Save hands the panel (M2): the item this bench is FOR, and the two ids to set on every id
	 * that carries that name - either null for a half the bench does not have, which takes that half off the item,
	 * and BOTH null for an empty bench, which takes the beam off it altogether. The panel's side is
	 * {@code LootAndBeamPanel} through {@code AssignFlow}; the tab knows nothing about item ids, only the name it
	 * was bound to.
	 */
	public interface SaveFor {
		void apply(String itemName, @Nullable String beamId, @Nullable String orbitId);
	}

	/**
	 * The For line's Remove button (contract N2, 2026-09-11), which is the panel's on both counts: whether the
	 * bound item HAS anything to take off right now - {@code LootAndBeamPanel.currentBeamId} /
	 * {@code currentOrbitId}, a pending choice included, which is exactly what the drop row's badge shows - and
	 * the door that takes it, {@code LootAndBeamPanel.removeBeamFor}, which removes and lands on the Items tab
	 * where the Undo stands. The tab knows nothing about item ids or libraries, only the name it is bound to.
	 *
	 * <p>Null in a tab built without a panel: the button is then simply never on the row.
	 */
	interface RemoveFor {
		/** EDT. Whether that item wears a beam or an orbit (or has just been given one). */
		boolean assigned(String itemName);

		/** EDT. Take everything off it; the panel answers by calling {@link BuilderTab#itemRemoved(String)} back. */
		void remove(String itemName);
	}

	/**
	 * The For line's star and bell, the panel's on both counts: what the bound item has, and the by-name writes.
	 * Null (a tab built without a panel) leaves both off the row.
	 */
	interface Marks {
		/** Whether the item has a beam or orbit, which a priority mark needs. */
		boolean canPrioritise(String itemName);

		boolean priority(String itemName);

		boolean alert(String itemName);

		void setPriority(String itemName, boolean on);

		void setAlert(String itemName, boolean on);
	}

	/**
	 * What one dot of an orbit cell's ring stands for (J2): the place is empty, another pet's copy stands in it,
	 * or this cell's pet's does. Each has its colour ({@link BuilderTab#dotColour}) and its tip ({@link GridCell#dotTip}).
	 */
	enum DotState {
		/** Nobody stands here: GREY. A click puts this cell's pet in the place. */
		EMPTY,
		/** Another pet's copy stands here: ORANGE. A click replaces it with this cell's pet. */
		OTHER,
		/** This cell's pet stands here: YELLOW. A click clears the place. */
		MINE
	}

	/**
	 * The modal questions the tab asks - Save / Discard / Cancel before a half is replaced, a name for a new
	 * half, "delete?", the Save form - behind one seam, so {@code BuilderTabTest} can answer them without a
	 * dialog on the screen. The default is {@link JOptionPane} with the tab as the parent.
	 */
	interface Prompts {
		/** A choice among {@code options}: the index chosen, or -1 when the box was closed. */
		int choose(String message, String title, Object[] options);

		/** A one-line name, prefilled with {@code initial}; null when cancelled. */
		@Nullable String ask(String message, @Nullable String initial);

		/** An OK / Cancel warning. */
		boolean confirm(String message, String title);

		/** An OK / Cancel box around a form (the Save dialog). */
		boolean form(JComponent form, String title);
	}

	final BeamStore store;
	private final PreviewService preview;
	private final ColorChooser colours;
	private final Supplier<Function<StockEffect, BufferedImage>> thumbnails;
	/**
	 * Where the bound Save sends the pair (M2): {@code LootAndBeamPanel.openBuilderFor}'s other half, which writes
	 * both ids onto every id of the bound item's name. See {@link SaveFor}.
	 */
	private final SaveFor saveFor;
	/** The For line's Remove button and what it does (N2); null in a build with no panel behind it. */
	@Nullable private final RemoveFor removeFor;
	/** Where the "Animate all" tick box reads from and writes to; see {@link AnimatePref}. */
	private final AnimatePref animatePref;
	private final BuilderModel model;
	/** Who answers the modal questions; the real dialogs unless a test installs its own ({@link #prompts(Prompts)}). */
	private Prompts prompts = new SwingPrompts();

	final JPanel root = Ui.column();

	// ---- the selector row (H1)
	final Map<Thing, JButton> thingButtons = new EnumMap<>(Thing.class);
	private final JButton loadBtn;
	private final JPanel selectorRow;
	/** Orbit 3..6 buttons, under the selector while the orbit has more than two rings. */
	private final JPanel moreRingsRow;
	final JLabel selectorHint = Ui.hint("");

	// ---- the For line (M1): who this build is for, while the bench is bound to an item
	/**
	 * The item this bench is FOR ({@link #bindTo}), or null while it is plain building. It is the whole of the
	 * binding: the For line under the selector, the Save button's words and what that press does all read it, and
	 * nothing else about the bench changes with it.
	 */
	@Nullable String boundItem;
	final JLabel forLabel = Ui.label("");
	/** The small {@code x} at the right end of the For line: {@link #unbind()}, no question asked. */
	final JButton unbindBtn;
	/**
	 * The For line's Remove button (N2), left of the {@code x}. It is in the tree from the start and made
	 * VISIBLE only while the bound item has something to take off ({@link #syncForLine()}) - a flow row skips an
	 * invisible child, so the {@code x} stands where it always did when the button is away.
	 */
	final JButton removeForBtn;
	/** The priority star and the alert bell of the bound item, shown once {@link #marks} has given a door. */
	final JButton starForBtn;
	final JButton bellForBtn;
	@Nullable private Marks marks;
	/** The buttons at the right end of the For line, gapless: star, bell, Remove (when it stands), {@code x}. */
	private final JPanel forButtons;
	private final JPanel forRow;

	// ---- the live row (H2): the bench stands in the world, and this says where to look
	final JLabel liveLabel = Ui.hint(LIVE_HINT);
	/** "Re-place": drop the pinned workbench tile and pick another one in front of the player. */
	final JButton replaceBtn;
	final JPanel liveRow;

	// ---- status line (under the live row)
	private final JLabel statusLabel = Ui.hint("");
	final JButton undoBtn;
	final JPanel statusRow = new JPanel(new BorderLayout(4, 0));
	private final Timer noticeTimer;
	/** The preview's last PROBLEM, or "" while it has none to report; see {@link #onPreviewStatus(String)}. */
	private String previewProblem = "";
	/**
	 * The preview's return line ({@link PreviewService#SCENE_RELOADED} / {@link PreviewService#PREVIEW_RESTORED})
	 * for {@value #PREVIEW_NOTE_MS} ms after it arrived, or "" - shown under a notice of the tab's own and over
	 * the routine lines and the last problem; see {@link #onPreviewStatus(String)}.
	 */
	String previewNote = "";
	final Timer noteTimer;
	private String noticeText = "";
	private boolean noticeActive;
	/**
	 * The beam id this tab last saw IN THE STORE ({@link #refreshSaved()}), or null: a bench whose beam carries
	 * this id and is no longer stored was deleted behind the bench ({@link #beamDeleted()}, F9).
	 */
	@Nullable private String knownBeamId;
	/** The same for the orbit half. */
	@Nullable private String knownOrbitId;
	/**
	 * The layer the last removal took out of HAND (a second click on its own cell, the {@code x} of the selected
	 * row), or null when the removal took out a layer that was not in hand: what the Undo on the
	 * status line puts back in hand ({@link #reselectRestored()}). Held by identity, written by every removal and
	 * spent by the restore, so it can never point at a layer of some other undo; a stale one is simply not on the
	 * bench and is never matched.
	 */
	@Nullable private BeamLayer removedFromHand;

	// ---- the build list (K1, K2)
	private final JLabel listTitle;
	final JLabel budgetLabel = Ui.hint("");
	private final JPanel listHeader;
	/** The rows, one per layer, each followed by the fold while its fold is open; or the one "Nothing yet" line. */
	final JPanel buildList = Ui.column(ROW_LINE_GAP);
	final JLabel listEmpty = Ui.hint("");
	/** The rows as laid out, top to bottom: beam layers, then Orbit 1 riders, then Orbit 2 riders. */
	final List<LayerRow> rows = new ArrayList<>();
	/**
	 * The layer whose row's fold is OPEN, or null for none - "which row's fold is open" is the one piece of state K
	 * adds, and it is the tab's (K5). Held by IDENTITY rather than by index: the model edits a layer in place and
	 * puts the very same object back on Undo, while its index moves under every removal and insertion. A layer
	 * that is no longer on the bench closes the fold on the next rebuild ({@link #rebuildRows}).
	 */
	@Nullable private BeamLayer foldLayer;
	/**
	 * The ONE fold, re-parented under whichever row has it open: its rows are assembled by {@link #syncFoldRows}
	 * for the kind of layer it is open on - a beam layer's swatches, Repeat row and adjust rows, a rider's Default
	 * row - and every knob in it edits that layer ({@link #foldIndex()}).
	 */
	final JPanel foldPanel = Ui.column();

	// ---- the one section on show (H3, H4)
	final JPanel sectionPanel = Ui.column();
	private final List<GridCell> cells = new ArrayList<>();
	/** The rows of three cells of the two grids, built once: the centre effects, and the riders. */
	private final List<JPanel> centreRows = new ArrayList<>();
	private final List<JPanel> riderRows = new ArrayList<>();
	final JLabel gridNote = Ui.hint("");
	final JCheckBox animateBox = new JCheckBox("Animate all");
	private final JPanel animateRow;
	/** The lit orbit's heading ("Orbit 1 · on the pile") with "up to n riders" at its right. */
	final JLabel laneTitle;
	final JLabel laneHint = Ui.hint("");
	/** The heading's OWN row, above {@link #animateRow}; pinned to the height a heading line really needs. */
	final JPanel laneHeader;
	/** The three lane rows (and the Shuffle row), bound to whichever lane is lit. */
	final LaneRows laneRows;
	/** "Click a beam to add it." / "Click a pet to add it to Orbit 1." under the grid while the whole build is empty (K3). */
	final JLabel gridHint = Ui.hint("");
	/**
	 * One timer for the whole grid ({@value #FRAME_MS} ms): it plays the cell under the mouse, or every cell of
	 * the shown section that has a strip while "Animate all" is on, and stops itself the moment neither is true.
	 */
	final Timer frameTimer;
	/** Frames since the timer last started; each cell takes this modulo its own strip length. */
	private int frameTick;
	@Nullable private GridCell hoverCell;
	/** What {@link AnimatePref#animateGrid()} last said - what the tick box shows and the timer obeys. */
	private boolean animateAll;

	// ---- the fold of a BEAM layer's row (K2): the knobs that are not on its two lines
	private final SwatchRow colourSwatches;
	private final SwatchRow accentSwatches;
	/**
	 * The Repeat row of a ONE-SHOT centre piece (I4): {@code Once | 2 s | 4 s | 8 s}, one button per entry of
	 * {@link BeamLayer#REPEAT_SECONDS}, each writing its seconds into the fold's layer. In the fold only while
	 * that layer plays once ({@link #isOneShot}).
	 */
	final JButton[] repeatButtons = new JButton[BeamLayer.REPEAT_SECONDS.length];
	final JPanel repeatRow;
	/** The adjust rows of a beam layer's fold, in the order {@link #buildFold} puts them; the Copies row is one of them. */
	private final List<JComponent> adjustRows = new ArrayList<>();
	// Built by buildFold(), which the constructor calls - so not final (the copies array is: buildFold fills its slots).
	private JButton spinNone;
	private JButton spinSlow;
	private JButton spinFast;
	/** The Copies row's buttons, x1 at index 0 through x4 at index 3. */
	final JButton[] copies = new JButton[4];
	/**
	 * "Copies x1 x2 x3 x4", in the fold of a CENTRE piece only: a rider's copies are the places it holds on
	 * its lane, set by the dots in its cell (J3), so a rider's fold has no such row (since 2026-09-08).
	 */
	JPanel copiesRow;
	private final JSlider fadeSlider = Ui.slider(-1, 252, -1, 0, SLIDER_W);
	private final JLabel fadeValue = Ui.hint("");
	private final JSlider turnSlider = Ui.slider(0, 2047, 0, 0, SLIDER_W);
	private final JLabel turnValue = Ui.hint("");
	private final JCheckBox floatBox = new JCheckBox("on");
	private final JSlider startSlider = Ui.slider(0, 99, 0, 0, SLIDER_W);
	private final JLabel startValue = Ui.hint("");
	private JButton orderUp;
	private JButton orderDown;
	private final JSpinner exactSize = Ui.spinner(100, 5, 1000, 5);
	private final JSpinner exactHeight = Ui.spinner(0, -2048, 4096, 16);
	/** Exact copies of the layer whose fold is open, 1..{@link BeamLayer#MAX_COUNT}: how a rider reaches the pool's 60. */
	private final JSpinner exactCopies = Ui.spinner(1, 1, BeamLayer.MAX_COUNT, 1);
	private JPanel exactCopiesRow;

	// ---- the fold of a RIDER's row (K2): the Default row, and nothing else
	final JButton useDefaultBtn;
	final JButton resetDefaultBtn;
	final JPanel defaultRow;

	// ---- the bottom of the tab (H6)
	final JButton saveBtn;
	final JButton discardBtn;
	/** "Gold saved - Trio unsaved.": which halves are on the bench and which are on disk. */
	private final JLabel savedLabel = Ui.hint("");
	final JPanel saveRow;
	private final JLabel emptyLabel = Ui.hint("Nothing open.");
	private final JLabel emptyHint = Ui.hint("Load one above, or start one on the Presets tab.");

	/** Scaled copies of the provider's thumbnails, keyed by effect and size; dropped when the provider changes. */
	private final Map<String, BufferedImage> thumbCache = new HashMap<>();

	private boolean updating;
	/**
	 * The tab is the one on screen and owns the preview slot ({@link #onShown()} / {@link #onHidden()}). While
	 * it is false nothing is requested from {@link PreviewService} and nothing the service (or the assign
	 * dialog holding the slot) publishes is accepted - see the preview sink below.
	 */
	private boolean shown;
	/**
	 * Bumped whenever what a colour swatch would write to changes - another layer in hand, another beam.
	 * RuneLite's colour picker is MODELESS and keeps reporting colours after Done, so every callback carries the
	 * token it was opened with and is dropped once this has moved on (otherwise a picker left open on one layer
	 * recolours the next one selected).
	 */
	private int pickerToken;
	/** The open beam's name was typed by the user (Rename, or the first Save prompt), not generated. */
	private boolean userNamed;
	/** The same for the orbit half: its name was typed, or came from the store. */
	private boolean userNamedOrbit;

	/**
	 * @param saveFor where the bound Save sends the pair (M2): the item this bench is for and both ids, which the
	 * panel writes onto every id of that name (a null half takes that half off the item)
	 * @param seeder where a joining effect's layer comes from - the registry's {@code seed}, which lays the
	 * player's per-effect default over the catalogue's layer; null derives the same overlay from the store
	 * ({@link #seedFrom}), which a tab built without a registry (the tests) relies on
	 */
	BuilderTab(BeamStore store, PreviewService preview, ColorChooser colours,
		Supplier<Function<StockEffect, BufferedImage>> thumbnails, SaveFor saveFor,
		@Nullable Function<StockEffect, BeamLayer> seeder, AnimatePref animatePref) {
		this(store, preview, colours, thumbnails, saveFor, seeder, animatePref, null);
	}

	/**
	 * The whole of it (N2): {@code removeFor} is the For line's Remove button - whether the bound item has
	 * anything to take off, and the door that takes it. Null leaves that button off the row altogether.
	 */
	BuilderTab(BeamStore store, PreviewService preview, ColorChooser colours,
		Supplier<Function<StockEffect, BufferedImage>> thumbnails, SaveFor saveFor,
		@Nullable Function<StockEffect, BeamLayer> seeder, AnimatePref animatePref,
		@Nullable RemoveFor removeFor) {
		this.store = store;
		this.preview = preview;
		this.colours = colours;
		this.thumbnails = thumbnails;
		this.saveFor = saveFor;
		this.removeFor = removeFor;
		this.animatePref = animatePref;
		// The model is told two things (L2): where a joining layer comes from, and whether the player has STORED a
		// size for an effect - the store's own answer, so a stored 25 holds on Orbit 2 instead of reading as
		// "nothing chosen" (the K7 corner). Both are read at the moment a layer joins, never up front.
		this.model = new BuilderModel(seeder != null ? seeder : e -> seedFrom(store, e), e -> hasStoredSize(store, e));
		this.animateAll = animatePref.animateGrid();
		frameTimer = new Timer(FRAME_MS, e -> onFrameTick());

		setLayout(new BorderLayout());
		setBackground(ColorScheme.DARK_GRAY_COLOR);
		root.setBorder(new EmptyBorder(4, 6, 6, 6));
		add(root, BorderLayout.CENTER);

		// ------------------------------------------------------------ the selector (H1)
		// Three ringed buttons 2 px apart and the Load button: 2 + 3 x 49 + 2 x 2 + 2 = 155, + 4 + 52 = 211 px.
		JButton beamBtn = ringButton(Thing.BEAM.label(),
			"The beam: what stands in the middle of the tile", e -> setThing(Thing.BEAM), THING_BTN_W);
		for (Thing t : Thing.values()) {
			if (t != Thing.BEAM) {
				thingButtons.put(t, ringButton(t.label(), t.label() + ": the riders of ring " + (t.ring() + 1)
					+ "; every ring has its own size, places, speed and direction", e -> setThing(t), THING_BTN_W));
			}
		}
		thingButtons.put(Thing.BEAM, beamBtn);
		JButton orbit1Btn = thingButtons.get(Thing.ORBIT_1);
		JButton orbit2Btn = thingButtons.get(Thing.ORBIT_2);
		moreRingsRow = Ui.fixedWidth(Ui.tight(2, thingButtons.get(Thing.ORBIT_3), thingButtons.get(Thing.ORBIT_4),
			thingButtons.get(Thing.ORBIT_5), thingButtons.get(Thing.ORBIT_6)), W);
		loadBtn = ringButton("Load v", "Load a saved beam or orbit onto the bench; rename, copy or delete one",
			e -> showLoadMenu(), LOAD_BTN_W);
		selectorRow = Ui.fixedWidth(Ui.bar(4, Ui.tight(2, beamBtn, orbit1Btn, orbit2Btn), null, loadBtn), W);
		Ui.setFitted(selectorHint, SELECTOR_HINT, W);
		selectorHint.setToolTipText("Each orbit is a ring of riders with its own size, places, speed and direction; the whole pile draws up to 60 objects");

		// ------------------------------------------------------------ the For line (M1)
		// Under the selector while the bench is BOUND: the item every press of Save will set this build on, and
		// the x that lets it go. It is a row of the tab only while there is an item (rebuildRoot), so plain
		// building looks exactly as it did. The x is the build rows' own glyph and width, so the two read alike.
		unbindBtn = Ui.fixed(Ui.tinyButton("×", UNBIND_TIP, e -> unbind()), ROW_X_W, 20);
		// N2: one click takes the whole thing off the item. It stands here rather than beside Save because it is
		// about the ITEM, not about the bench, and this is the only line that names the item.
		removeForBtn = Ui.fixed(Ui.tinyButton(REMOVE_FOR_LABEL, null, e -> onRemoveForPressed()), FOR_REMOVE_W, 20);
		removeForBtn.setVisible(false);
		// A gapless flow, so an invisible Remove costs the row nothing and the x never moves.
		starForBtn = Ui.fixed(MarkButtons.button(e -> {
			if (boundItem != null && marks != null) {
				marks.setPriority(boundItem, !marks.priority(boundItem));
				syncForLine();
			}
		}), MarkButtons.WIDTH, 20);
		bellForBtn = Ui.fixed(MarkButtons.button(e -> {
			if (boundItem != null && marks != null) {
				marks.setAlert(boundItem, !marks.alert(boundItem));
				syncForLine();
			}
		}), MarkButtons.WIDTH, 20);
		starForBtn.setVisible(false);
		bellForBtn.setVisible(false);
		forButtons = Ui.tight(0, starForBtn, bellForBtn, removeForBtn, unbindBtn);
		Ui.fixed(forLabel, FOR_LABEL_W, 20);
		forRow = Ui.fixedWidth(Ui.bar(ROW_GAP, null, forLabel, forButtons), W);

		// ------------------------------------------------------------ the live row (H2), then the status line
		// The bench stands in the WORLD, so this row says where to look instead of drawing a second copy of it:
		// the grey line in the bar's CENTRE and the button pinned at its right end, 150 + 2 + 61 = the column.
		liveLabel.setToolTipText(
			"Your build is standing on a tile in front of you; Re-place moves it to another one");
		// The preview stands on a tile it PINNED (PreviewService.repin), so a camera turn or a walk that leaves it
		// behind is not a re-pick: this is the one button that says "pick another one".
		replaceBtn = Ui.smallButton("Re-place", "Stand the preview on another tile in front of you",
			e -> repinPreview());
		Ui.fixed(replaceBtn, REPLACE_BTN_W, 20);
		liveRow = Ui.fixedWidth(Ui.bar(LIVE_GAP, null, liveLabel, replaceBtn), W);
		statusRow.setBackground(ColorScheme.DARK_GRAY_COLOR);
		undoBtn = Ui.smallButton("Undo", "Put the layer back where it was", e -> restoreRemoved());
		// 20 px, not 18: the small font wants 12 px of line inside a button's 8 px of insets, and a button that
		// cannot draw its own label is not something Swing reports (BuilderTabTest measures it).
		Ui.fixed(undoBtn, 42, 20);
		noticeTimer = new Timer(NOTICE_MS, e -> expireNotice());
		noticeTimer.setRepeats(false);
		noteTimer = new Timer(PREVIEW_NOTE_MS, e -> expireNote());
		noteTimer.setRepeats(false);

		// ------------------------------------------------------------ the build list (K1)
		// "In this build:" on the left, "3 of 60 objects" against the right edge of the same row. The
		// budget is the CENTRE of the bar rather than a pinned EAST child: what is left after the title is all
		// the room there is, so the text is fitted to what it gets (rebuildRows). It counts what the client will
		// DRAW, not the layers stored: a pile registers at most 60 objects (our own budget; RuneLite 1.13 has no
		// per-tile limit), and ", n around" counts the riders on the outer lane. The rows themselves are built by rebuildRows.
		budgetLabel.setHorizontalAlignment(JLabel.RIGHT);
		budgetLabel.setToolTipText("How many of the " + model.maxObjects()
			+ " objects a pile may draw that this bench uses, and how many stand around it");
		listTitle = Ui.header(LIST_TITLE);
		listTitle.setToolTipText("Every layer of the build, one row each: change it on its row, its x takes it out, more folds out the rest");
		listHeader = Ui.fixedWidth(Ui.bar(4, listTitle, budgetLabel, null), W);
		Ui.setFitted(listEmpty, NOTHING_YET, W);

		// ------------------------------------------------------------ the grids and the lane rows (H3, H4)
		animateBox.setOpaque(false);
		animateBox.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		animateBox.setFont(FontManager.getRunescapeSmallFont());
		animateBox.setFocusPainted(false);
		animateBox.setToolTipText("Play every picture all the time; off, only the one under the mouse moves");
		animateBox.setSelected(animateAll);
		animateBox.addActionListener(e -> onAnimateBox());
		Ui.fixed(animateBox, 110, 16);
		animateRow = Ui.fixedWidth(Ui.bar(4, animateBox, null, null), W);
		laneTitle = Ui.header("");
		laneHint.setHorizontalAlignment(JLabel.RIGHT);
		// The heading's own row, ABOVE the tick box row, pinned to the height a heading line really needs -
		// measured off probes, not taken from the bar as it stands (which is what Ui.fixedWidth would do): both
		// labels are still EMPTY here, and an empty JLabel is only its own insets tall, so the row was pinned at
		// 8 px while the bold face wants 24, and the heading was drawn CLIPPED, straight across the "Animate all"
		// box under it (found live 2026-09-08: r3-04-orbit1, r3-05-orbit2). Only the probes' HEIGHT is used;
		// their text is a sample of the longest heading and hint, and neither probe is kept.
		int laneHeaderHeight = Math.max(Ui.header("Orbit 1 · on the pile").getPreferredSize().height,
			Ui.hint("up to 8 riders").getPreferredSize().height);
		laneHeader = Ui.fixed(Ui.bar(4, laneTitle, laneHint, null), W, laneHeaderHeight);
		laneRows = new LaneRows();
		buildGrids();

		// ------------------------------------------------------------ the fold of a beam layer's row (K2)
		// Every knob here edits the layer whose row has the fold open (foldIndex), not the selected one.
		colourSwatches = new SwatchRow("Colour", "The effect's main recolour group; Stock keeps its own colours",
			c -> editColour(true, c), () -> layerColour(true));
		accentSwatches = new SwatchRow("Accent", "The effect's second recolour group", c -> editColour(false, c),
			() -> layerColour(false));

		// The Repeat row (I4), for a one-shot centre piece only: 46 + 4 + (2 + 4 x 38 + 3 x 2 + 2) = 212 px.
		for (int i = 0; i < BeamLayer.REPEAT_SECONDS.length; i++) {
			repeatButtons[i] = repeatPreset(BeamLayer.REPEAT_SECONDS[i], REPEAT_LABELS[i]);
		}
		repeatRow = Ui.buttonRow(4, "Repeat", REPEAT_LABEL_W,
			"How often this effect plays again - it does not loop on its own; every copy strikes on the drop's shared clock",
			2, repeatButtons);
		buildFold();

		// ------------------------------------------------------------ the fold of a rider's row (K2)
		useDefaultBtn = ringButton("Use as my default",
			"Remember this size and lift for every new one of this pet", e -> useAsDefault(foldIndex()),
			DEFAULT_USE_W);
		resetDefaultBtn = ringButton("Reset", "Forget my default; new ones come at the catalogue size",
			e -> resetDefault(foldIndex()), DEFAULT_RESET_W);
		defaultRow = Ui.buttonRow(4, "Default", LABEL_W,
			"Your own starting size and lift for this pet - a seed for new ones, never a change to saved orbits",
			2, useDefaultBtn, resetDefaultBtn);

		// ------------------------------------------------------------ the bottom of the tab (H6)
		// Neither the words nor the tip are fixed text: syncDirty computes both from the bench with every sync -
		// "Save" and what the press would write (L1), or "Save for <item>" and what it will set (M2).
		saveBtn = Ui.fixed(Ui.smallButton(SAVE_LABEL, saveTip(false, false, null, 0, null, 0), e -> saveNow()),
			ACTION_BTN_W, 22);
		discardBtn = Ui.fixed(Ui.smallButton("Discard", "Go back to the saved version of both halves",
			e -> discard()), ACTION_BTN_W, 22);
		Ui.fixed(savedLabel, W, 18);
		// The bar's own gap is 0 because BorderLayout adds it to the preferred width of a WEST child whether or
		// not anything follows it.
		saveRow = Ui.bar(0, Ui.grid(4, saveBtn, discardBtn), null, null);
		Ui.setFitted(emptyHint, emptyHint.getText(), W);

		refreshSaved();
		syncAll();
	}

	/**
	 * The seed a tab built without a registry uses: the catalogue's layer with the player's stored default for
	 * that effect laid over it and clamped - the same overlay {@code BeamRegistry.seed} applies, so the bench
	 * agrees with the drop whichever constructor built it.
	 */
	private static BeamLayer seedFrom(BeamStore store, StockEffect effect) {
		BeamLayer l = effect.defaultLayer();
		EffectDefaults.Entry mine = store.effectDefault(effect.name());
		if (mine != null) {
			mine.apply(l);
		}
		l.normalize();
		return l;
	}

	/**
	 * The store's answer to the model's second question (L2,
	 * {@link BuilderModel#BuilderModel(Function, java.util.function.Predicate)}): the player has stored a SIZE
	 * for {@code effect} ({@link EffectDefaults.Entry#scalePct}; a lift-only default chooses no size). Read from
	 * the store at the moment a rider joins, as {@link #seedFrom} reads it, and false without a store to ask.
	 */
	private static boolean hasStoredSize(@Nullable BeamStore store, StockEffect effect) {
		EffectDefaults.Entry mine = store == null ? null : store.effectDefault(effect.name());
		return mine != null && mine.scalePct != null;
	}

	/** One ringed button pinned to {@code width}: a selector button, a lane button, a step button. The ring is drawn from the start. */
	private static JButton ringButton(String text, @Nullable String tooltip, java.awt.event.ActionListener onClick, int width) {
		JButton b = Ui.smallButton(text, tooltip, onClick);
		Ui.markSelected(b, false);
		return Ui.fixed(b, width, 20);
	}

	/**
	 * One button of the Repeat row (I4): {@code seconds} is what it writes into {@link BeamLayer#repeatSeconds}
	 * of the layer whose fold is open, through the model's edit path ({@link #editFoldLayer}), so the world
	 * follows the press.
	 */
	private JButton repeatPreset(int seconds, String text) {
		String tip = seconds == 0 ? "Plays once when the drop lands, then stays dark"
			: "Plays again every " + seconds + " seconds"
			+ (seconds == StockEffect.ONE_SHOT_REPEAT_SECONDS ? " - what a new one starts at" : "");
		return ringButton(text, tip, e -> editFoldLayer(l -> l.repeatSeconds = seconds), REPEAT_BTN_W);
	}

	/**
	 * The grey line under the riders grid while the WHOLE build is empty (K3, I3's words): "Click a pet to add
	 * it to Orbit 1." - 146 px in the small face, inside the column.
	 */
	static String orbitHint(Thing thing) {
		return "Click a pet to add it to " + thing.label() + ".";
	}

	/** Test seam: answers the tab's modal questions without a dialog ({@link Prompts}). */
	void prompts(Prompts p) {
		prompts = p == null ? new SwingPrompts() : p;
	}

	// ---------------------------------------------------------------- lifecycle (called by the panel)

	/** The tab became visible: re-run the preview for whatever is on the workbench. */
	void onShown() {
		shown = true;
		// The config may have been changed while another tab was up, and nothing forwarded it here.
		animateGridChanged();
		syncFrameTimer();
		// Whatever the preview was complaining about when this tab was last up is old news: the request below
		// says how the world looks now, and a problem that still stands comes back with it.
		previewProblem = "";
		dropNote();
		paintCurrentStatus();
		requestPreview();
	}

	/**
	 * The tab was hidden (tab switch, sidebar closed, shutdown): remove the previews from the world. The bench
	 * itself is left exactly as it was for when the tab comes back - nothing on it is provisional (I1), so a tab
	 * switch keeps every layer that was turned on.
	 */
	void onHidden() {
		shown = false;
		hoverCell = null;
		syncFrameTimer();
		preview.clear();
	}

	/** From the panel's {@code stop()}: nothing of ours may outlive the plugin. Idempotent. */
	void stop() {
		noticeTimer.stop();
		noteTimer.stop();
		// RuneLite's colour picker is modeless and outlives the tab: a picker left open reports into the token
		// it was opened with, and this makes every such report stale.
		invalidatePickers();
		onHidden();
		// onHidden stops it through syncFrameTimer; belt and braces, because nothing of ours may keep ticking.
		frameTimer.stop();
	}

	/**
	 * EDT, on every store change: the Load menu reads the store when it opens, so all that has to follow a
	 * change is what the bench says about itself - whether its halves are still stored, and the status line.
	 *
	 * <p>It also REMEMBERS which halves it saw stored ({@link #knownBeamId}, {@link #knownOrbitId}): a half that
	 * was in the store at the last sync and is not now was deleted behind the bench (the Presets tab's Delete,
	 * an import), and from here on it reads unsaved and Save writes it back ({@link #beamDeleted()}, F9). The
	 * memory is by id, so a bench that moves onto another beam or orbit starts clean.
	 */
	void refreshSaved() {
		BeamDefinition working = model.working();
		if (beamStored()) {
			knownBeamId = working.id;
		} else if (!beamDeleted()) {
			knownBeamId = null;
		}
		if (orbitStored()) {
			knownOrbitId = model.orbitId();
		} else if (!orbitDeleted()) {
			knownOrbitId = null;
		}
		syncForLine();
		syncDirty();
	}

	/**
	 * EDT, from {@link LootAndBeamPanel}'s {@code ConfigChanged} hook (and from {@link #onShown()}, for a change
	 * made while another tab was up): "Animate effect pictures" was changed somewhere else, so the tick box and
	 * the timer follow it. Writing the box's own change back is {@link #onAnimateBox()}; this only reads.
	 */
	void animateGridChanged() {
		boolean on = animatePref.animateGrid();
		if (on == animateAll && animateBox.isSelected() == on) {
			return;
		}
		animateAll = on;
		boolean outer = updating;
		updating = true;
		try {
			animateBox.setSelected(on);
		} finally {
			updating = outer;
		}
		if (!on) {
			stillPictures();
		}
		syncFrameTimer();
	}

	// ---------------------------------------------------------------- bound to an item (M1, M4)

	/** Gives the For line its star and bell. */
	void marks(Marks door) {
		marks = door;
		syncForLine();
	}

	/**
	 * BINDS the bench to an item and puts that item's own beam and orbit on it (M1) - the one door every "Set
	 * beam" comes through ({@code LootAndBeamPanel.openBuilderFor}: the inventory entry, a drop row, the Items
	 * tab's Change). Nothing is asked here: the caller has already asked {@link #canLeave()}, so a bench that
	 * needed saving has been saved, discarded, or the whole thing was cancelled before this was reached.
	 *
	 * <p>Both ids null is an item with nothing yet, and it gets a FRESH, EMPTY bench - no seeded beam, no orbit,
	 * {@value #NOTHING_YET} - whose halves are already named after the item, so the Save that follows writes
	 * "Dragon bones beam" without asking. Otherwise each id is looked up the way the renderer looks it up: a
	 * saved half by id, else the catalogue's own ({@link #beamFor}, {@link #orbitFor}), so an item wearing a
	 * stock beam opens on that beam. A half whose id names nothing any more is simply absent - the other still
	 * loads, and the Save that follows sets what the bench really shows.
	 *
	 * @param itemName the item's name as the drop rows and the inventory spell it; blank unbinds instead
	 */
	void bindTo(String itemName, @Nullable String beamId, @Nullable String orbitId) {
		String item = itemName == null ? "" : itemName.trim();
		if (item.isEmpty()) {
			unbind();
			return;
		}
		clearNotice();
		boundItem = item;
		BeamDefinition beam = beamFor(beamId);
		OrbitDefinition orbit = orbitFor(orbitId == null ? "" : orbitId);
		if (beam == null && orbit == null) {
			// A fresh, EMPTY bench: nothing stands on the tile until the user turns something on, and both halves
			// carry the item's name from the start, so the status line and the Save button say what will be written.
			model.load(BeamDefinition.newCustom(itemBeamName(item)), null);
			model.setOrbitName(itemOrbitName(item));
			model.setThing(Thing.BEAM);
			userNamed = true;
			userNamedOrbit = true;
		} else {
			model.load(beam, orbit);
			model.setThing(beam != null ? Thing.BEAM : Thing.of(model.lane()));
			// A stored half's name is one somebody chose (or the item's own), so a later prompt offers it back.
			userNamed = beam != null;
			userNamedOrbit = orbit != null;
		}
		reload();
	}

	/**
	 * Lets the item go (M4): the {@code x} on the For line, the Discard button, a "+ New" door, and the dev
	 * bridge's {@code for=}. The bench itself is untouched - what stands in the world stays there and Save goes
	 * back to being the plain Save of H6 - because unbinding means "I am just building now", not "throw this
	 * away". Idempotent, and it asks nothing.
	 */
	void unbind() {
		if (boundItem == null) {
			return;
		}
		boundItem = null;
		syncForLine();
		syncDirty();
		rebuildRoot();
	}

	/** The item this bench is bound to (M5: {@code state.forItem}), or null while it is plain building. */
	@Nullable String boundItem() {
		return boundItem;
	}

	/**
	 * The For line's Remove button (N2). It hands the panel the bound item and nothing else; the panel does the
	 * whole removal, calls {@link #itemRemoved(String)} back and lands on the Items tab, where the Undo stands.
	 *
	 * <p>{@link #canLeave()} is NOT asked, and that is the point: the bench is being emptied ON PURPOSE, so a
	 * "save your changes?" box about work that is about to be thrown away would be a question with no good
	 * answer. The button is only on the row while the item HAS something to lose.
	 */
	private void onRemoveForPressed() {
		String item = boundItem;
		RemoveFor door = removeFor;
		if (item != null && door != null) {
			door.remove(item);
		}
	}

	/**
	 * EDT, from the panel after a removal landed (N2 rule 4), whichever door asked for it - this tab's own
	 * Remove button, the Items tab's, the inventory's "Remove beam" or the dev bridge.
	 *
	 * <p>A bench bound to THAT item lets it go and empties itself, with no prompt: what it was showing has just
	 * stopped existing on purpose, so there is nothing to offer to save. The status line then reads
	 * {@link #removedForNotice} - the same sentence an empty bound Save leaves. Any other bench is left exactly
	 * as it is: a half that was deleted under it already reads "(deleted from the library)" (F9).
	 */
	void itemRemoved(@Nullable String itemName) {
		String item = boundItem;
		if (item == null || !normalized(item).equals(normalized(itemName))) {
			return;
		}
		boundItem = null;
		model.load(null);
		userNamed = false;
		userNamedOrbit = false;
		invalidatePickers();
		clearNotice();
		refreshSaved();
		syncAll();
		preview.clear();
		notice(removedForNotice(item));
	}

	/** The panel's own key rule, so a door's spelling of an item and the bench's binding agree. */
	private static String normalized(@Nullable String name) {
		return name == null ? "" : name.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
	}

	/**
	 * A beam half by the id an assignment holds: a saved custom beam, else the catalogue's own beam for a
	 * verified stock name ({@link StockEffect#stockBeam()}), which is what the renderer draws for that id. A
	 * stock RIDER name has no centre piece to be a beam of and answers null, exactly as
	 * {@code BeamRegistry.resolveBeam} does - the item's riders live in its orbit half.
	 */
	@Nullable private BeamDefinition beamFor(@Nullable String beamId) {
		String id = beamId == null ? "" : beamId.trim();
		if (id.isEmpty()) {
			return null;
		}
		BeamDefinition saved = store.getCustomBeam(id);
		if (saved != null) {
			return saved;
		}
		StockEffect e = StockEffect.byName(id.toUpperCase(Locale.ROOT));
		return e != null && e.isVerified() && !e.isRiderEffect() ? e.stockBeam() : null;
	}

	// ---------------------------------------------------------------- entry points for the Presets tab (H11)

	/**
	 * "+ New beam" / "Build on this": starts a new bench with <b>Beam</b> lit. "+ New beam" is not an empty
	 * workbench - {@link BuilderModel#newDefinition} seeds the default centre piece, so there is something to
	 * look at and something to hang riders off from the first frame - and it has NO orbit: the orbit half is a
	 * fresh, empty one until a pet is tried.
	 *
	 * <p>"Build on this" means build on THAT effect, so a {@code seed} REPLACES what the model seeded rather
	 * than joining it, and arrives exactly as a cell click turns a layer on - a kept layer with its row, in hand (H11, I7) -
	 * standing on the workbench tile from the first frame. A seed that is the default centre piece is already
	 * there and is left alone. A seed that RIDES (a pet from a stock orbit card) is a new ORBIT, not a new beam:
	 * {@link #openNewOrbit}.
	 *
	 * <p>A brand-new bench is UNBOUND (M4): "+ New" is plain building. Loading a saved half onto the bench keeps
	 * whatever it is for ({@link #open}, {@link #openOrbit}, the Load menu) - that is reuse, not a new start.
	 */
	void openNew(@Nullable StockEffect seed) {
		if (seed != null && BuilderModel.isRiderEffect(seed)) {
			openNewOrbit(seed);
			return;
		}
		if (!confirmLeave()) {
			return;
		}
		clearNotice();
		boundItem = null;
		model.newDefinition(BuilderModel.nextDefaultName(savedNames()));
		// The fresh orbit half is "Orbit n" rather than the model's nameless "Custom orbit" (a rename dirties nothing).
		model.setOrbitName(nextOrbitName());
		model.setThing(Thing.BEAM);
		userNamed = false;
		userNamedOrbit = false;
		invalidatePickers();
		if (seed != null && model.indexOfEffect(seed.name()) < 0) {
			while (model.layerCount() > 0) {
				model.removeLayer(0);
			}
			// The seeded layer was never the user's, so it is not something to offer to put back.
			model.forgetRemoved();
			keep(seed);
		}
		refreshSaved();
		redraw();
	}

	/**
	 * "+ New orbit" from the Presets tab, and "Build on this" on a stock orbit card: an EMPTY centre under a
	 * fresh beam that is "No beam" until something stands on it, a fresh orbit, and <b>Orbit 1</b> lit (H11). A
	 * rider {@code seed} joins the inner lane at once as a kept layer in hand, with its row (as its four, at your default size,
	 * I7), so the orbit is on the tile from the first frame; anything else is ignored. Unbound, as "+ New beam" is (M4).
	 */
	void openNewOrbit(@Nullable StockEffect seed) {
		if (!confirmLeave()) {
			return;
		}
		clearNotice();
		boundItem = null;
		model.load(BeamDefinition.newCustom(BuilderModel.nextDefaultName(savedNames())),
			OrbitDefinition.newCustom(nextOrbitName()));
		model.setThing(Thing.ORBIT_1);
		userNamed = false;
		userNamedOrbit = false;
		invalidatePickers();
		if (seed != null && BuilderModel.isRiderEffect(seed)) {
			keep(seed);
		}
		refreshSaved();
		redraw();
	}

	/**
	 * Opens a saved beam by id (a card's "Edit" in the Presets tab, the dev bridge): the beam ALONE on the
	 * bench, as its card shows it - no orbit - with <b>Beam</b> lit. The Load menu does not come here: it swaps
	 * the beam half and keeps the orbit ({@link #switchHalf}).
	 */
	void open(String beamId) {
		BeamDefinition d = beamId == null ? null : store.getCustomBeam(beamId);
		if (d == null) {
			notice("That beam is no longer saved.");
			refreshSaved();
			return;
		}
		if (!confirmLeave()) {
			return;
		}
		clearNotice();
		model.load(d, null);
		model.setThing(Thing.BEAM);
		// A stored beam's name is one somebody chose, so a later Save prompt offers it back.
		userNamed = true;
		userNamedOrbit = false;
		reload();
	}

	/**
	 * Opens a saved orbit by id (an orbit card's "Edit", the dev bridge's {@code openorbit=}): the orbit ALONE,
	 * its riders circling an empty tile, as its card shows it, with its riders as the rows and the lane of its
	 * first rider lit - <b>Orbit 1</b> unless every rider is on the outer lane (H11). The Load menu swaps the
	 * orbit half under the beam instead ({@link #switchHalf}).
	 */
	void openOrbit(String orbitId) {
		OrbitDefinition o = orbitId == null ? null : store.getCustomOrbit(orbitId);
		if (o == null) {
			notice("That orbit is no longer saved.");
			refreshSaved();
			return;
		}
		if (!confirmLeave()) {
			return;
		}
		clearNotice();
		model.load(null, o);
		model.setThing(Thing.of(model.lane()));
		userNamed = false;
		userNamedOrbit = true;
		reload();
	}

	/**
	 * A seed from a Presets door (H11, I7): turned on exactly as a cell click turns a layer on
	 * ({@link BuilderModel#toggleEffect}) - a kept layer with its row, in hand. The callers redraw and ask the world themselves.
	 */
	private void keep(StockEffect seed) {
		model.finishEdit();
		model.toggleEffect(seed);
	}

	// ---------------------------------------------------------------- which halves the bench has

	/**
	 * The bench HAS a beam half: centre pieces on the tile, or a beam that is in the store (which may have been
	 * emptied on the bench - the bench is what you see, and Save writes it empty). A new beam with nothing on it
	 * is "No beam": nothing to save, nothing to give an item.
	 */
	boolean beamPresent() {
		BeamDefinition snap = model.beamSnapshot();
		return snap != null && (!snap.layers.isEmpty() || beamStored());
	}

	/** The bench's beam is in the store under its id. */
	private boolean beamStored() {
		BeamDefinition working = model.working();
		return working != null && working.id != null && store.getCustomBeam(working.id) != null;
	}

	/** The bench HAS an orbit half: a kept rider on either lane, or an orbit that is in the store. */
	boolean orbitPresent() {
		return model.hasDefinition() && (model.orbitSnapshot() != null || orbitStored());
	}

	/** The bench's orbit is in the store under its id. */
	private boolean orbitStored() {
		String id = model.orbitId();
		return id != null && store.getCustomOrbit(id) != null;
	}

	/**
	 * The bench's beam was in the store when this tab last looked ({@link #refreshSaved()}) and is not now: it
	 * was deleted behind the bench (F9). Read live off the store, so it is true from the moment of the delete,
	 * not from the coalesced refresh that follows it.
	 */
	private boolean beamDeleted() {
		BeamDefinition working = model.working();
		return working != null && working.id != null && working.id.equals(knownBeamId) && !beamStored();
	}

	/** {@link #beamDeleted()} for the orbit half. */
	private boolean orbitDeleted() {
		String id = model.orbitId();
		return id != null && id.equals(knownOrbitId) && !orbitStored();
	}

	/**
	 * The beam half is present and differs from what is on disk, or is not on disk at all - which since F9
	 * includes a beam that WAS on disk until the library let it go ({@link #beamDeleted()}).
	 */
	private boolean beamNeedsSave() {
		return beamPresent() && (model.isBeamDirty() || beamDeleted());
	}

	/** The orbit half is present and differs from what is on disk (or is not on disk at all, or is not any more). */
	private boolean orbitNeedsSave() {
		return orbitPresent() && (model.isOrbitDirty() || orbitDeleted());
	}

	/**
	 * Either half needs writing: what Save and Discard are enabled by, and what leaving the bench asks about.
	 * Package-private so {@code BuilderTabTest} can read the decision behind the Save button.
	 */
	boolean needsSave() {
		return model.hasDefinition() && (beamNeedsSave() || orbitNeedsSave());
	}

	/**
	 * ONE half needs writing - exactly what {@link #confirmLeaveHalf(boolean)} asks before the Load menu
	 * replaces that half, which since F9 includes a half the library let go of behind the bench. Package-private
	 * for the dev bridge, whose {@code load=} and {@code openorbit=} replace a half with no prompt at all and so
	 * have to ask this question themselves (OPEN-ITEMS 1.6), and for {@code BuilderTabTest}.
	 *
	 * @param beam true for the centre half, false for the riders
	 */
	boolean halfNeedsSave(boolean beam) {
		return beam ? beamNeedsSave() : orbitNeedsSave();
	}

	/** The beam id the bound Save would give the item, or null while the bench has no beam half. */
	@Nullable String benchBeamId() {
		BeamDefinition working = model.working();
		return working != null && beamPresent() ? working.id : null;
	}

	/** The orbit id the bound Save would give the item, or null while the bench has no orbit half. */
	@Nullable String benchOrbitId() {
		return orbitPresent() ? model.orbitId() : null;
	}

	/**
	 * "Gold saved - Trio unsaved.": the ONE status line under Save / Discard (H6, H7) - each half by its name,
	 * saved or unsaved, or "No beam" / "No orbit" for a half the bench does not have - so the user still sees
	 * what is on the bench now that the combos are gone. A half the library let go of behind the bench reads
	 * "Gold unsaved (deleted from the library)" ({@link #DELETED_SUFFIX}, F9). "" with nothing open.
	 */
	String savedStateText() {
		if (!model.hasDefinition()) {
			return "";
		}
		String beam = !beamPresent() ? NO_BEAM_ITEM
			: beamName() + (beamDeleted() ? DELETED_SUFFIX : beamNeedsSave() ? " unsaved" : " saved");
		String orbit = !orbitPresent() ? NO_ORBIT_ITEM
			: orbitName() + (orbitDeleted() ? DELETED_SUFFIX : orbitNeedsSave() ? " unsaved" : " saved");
		return beam + HALVES_SEPARATOR + orbit + ".";
	}

	/** The beam half's name as the status line says it; "Beam" for a blank one. */
	private String beamName() {
		BeamDefinition working = model.working();
		String name = working == null || working.name == null ? "" : working.name.trim();
		return name.isEmpty() ? "Beam" : name;
	}

	/** The orbit half's name as the status line says it; "Orbit" for a blank one. */
	private String orbitName() {
		String name = model.orbitName() == null ? "" : model.orbitName().trim();
		return name.isEmpty() ? "Orbit" : name;
	}

	// ---------------------------------------------------------------- the Load menu (H7)

	private void showLoadMenu() {
		loadMenu().show(loadBtn, 0, loadBtn.getHeight());
	}

	/**
	 * The Load menu, built from the store and the bench each time it opens: {@code Load beam} ("No beam", then
	 * the saved beams), {@code Load orbit} ("No orbit", then the saved orbits), a separator, then Rename, Save as
	 * new and Delete for each half - exactly what the two combos and their {@code ...} menus used to do. A row
	 * that has nothing to act on is disabled rather than hidden, and the half that is on the bench is disabled
	 * in its list (there is nothing to swap it for).
	 */
	JPopupMenu loadMenu() {
		JPopupMenu menu = new JPopupMenu();
		menu.add(loadHalfMenu(true));
		menu.add(loadHalfMenu(false));
		menu.addSeparator();
		boolean has = model.hasDefinition();
		menu.add(item(RENAME_BEAM_ITEM, e -> renameHalf(true), has));
		menu.add(item(RENAME_ORBIT_ITEM, e -> renameHalf(false), has));
		menu.add(item(SAVE_BEAM_AS_NEW_ITEM, e -> saveHalfAsNewPrompt(true), has && beamPresent()));
		menu.add(item(SAVE_ORBIT_AS_NEW_ITEM, e -> saveHalfAsNewPrompt(false), has && model.orbitSnapshot() != null));
		menu.add(item(DELETE_BEAM_ITEM, e -> deleteHalf(true), has && beamStored()));
		menu.add(item(DELETE_ORBIT_ITEM, e -> deleteHalf(false), has && orbitStored()));
		return menu;
	}

	/**
	 * "Load beam" / "Load orbit": No beam (No orbit), then every saved beam (orbit) by name; the one on the
	 * bench is disabled.
	 */
	JMenu loadHalfMenu(boolean beam) {
		JMenu sub = new JMenu(beam ? LOAD_BEAM_MENU : LOAD_ORBIT_MENU);
		sub.setToolTipText(beam ? "Swap the beam half; the orbit stays where it is"
			: "Swap the orbit half; the beam stays where it is");
		boolean present = model.hasDefinition() && (beam ? beamPresent() : orbitPresent());
		sub.add(item(beam ? NO_BEAM_ITEM : NO_ORBIT_ITEM, e -> clearHalf(beam), present));
		if (beam) {
			BeamDefinition working = model.working();
			String onBench = present && working != null ? working.id : null;
			for (BeamDefinition d : store.customBeams()) {
				boolean here = d.id != null && d.id.equals(onBench);
				JMenuItem mi = item(String.valueOf(d.name), e -> switchHalf(true, d.id), !here);
				mi.setToolTipText(here ? "On the bench now" : d.name + "  (" + layerWord(d.layers == null ? 0 : d.layers.size()) + ")");
				sub.add(mi);
			}
		} else {
			String onBench = present ? model.orbitId() : null;
			for (OrbitDefinition o : store.customOrbits()) {
				boolean here = o.id != null && o.id.equals(onBench);
				JMenuItem mi = item(String.valueOf(o.name), e -> switchHalf(false, o.id), !here);
				int n = ridersOf(o);
				mi.setToolTipText(here ? "On the bench now" : o.name + "  (" + n + (n == 1 ? " rider)" : " riders)"));
				sub.add(mi);
			}
		}
		return sub;
	}

	/** Rider copies an orbit holds on all its rings. */
	private static int ridersOf(OrbitDefinition o) {
		int n = 0;
		if (o.rings != null) {
			for (Lane ring : o.rings) {
				n += ring == null ? 0 : ring.riderCount();
			}
		}
		return n;
	}

	private static String layerWord(int n) {
		return n + (n == 1 ? " layer" : " layers");
	}

	private static JMenuItem item(String text, java.awt.event.ActionListener onClick, boolean enabled) {
		JMenuItem mi = new JMenuItem(text);
		mi.addActionListener(onClick);
		mi.setEnabled(enabled);
		return mi;
	}

	/** A saved orbit by id, else a verified rider's stock orbit by its catalogue name; null for anything else. */
	@Nullable OrbitDefinition orbitFor(String id) {
		if (id.isEmpty()) {
			return null;
		}
		OrbitDefinition saved = store.getCustomOrbit(id);
		if (saved != null) {
			return saved;
		}
		StockEffect e = StockEffect.byName(id.toUpperCase(Locale.ROOT));
		return BuilderModel.isRiderEffect(e) ? e.stockOrbit() : null;
	}

	/**
	 * "Load beam" / "Load orbit" on a saved one ({@code id}): that half is swapped, the other half stays where it
	 * is. Asks while dirty.
	 */
	private void switchHalf(boolean beam, String id) {
		BeamDefinition d = beam && id != null ? store.getCustomBeam(id) : null;
		OrbitDefinition o = !beam && id != null ? store.getCustomOrbit(id) : null;
		if (d == null && o == null) {
			notice(beam ? "That beam is no longer saved." : "That orbit is no longer saved.");
			return;
		}
		if (!confirmLeaveHalf(beam)) {
			return;
		}
		if (beam) {
			loadBeamNow(d);
		} else {
			loadOrbitNow(o);
		}
	}

	/**
	 * "No beam" / "No orbit": that half leaves the bench (the centre pieces, or every rider) and the other half
	 * stays - the riders keep circling the empty tile, or the beam stands alone. Asks while dirty.
	 */
	private void clearHalf(boolean beam) {
		if (!model.hasDefinition() || !confirmLeaveHalf(beam)) {
			return;
		}
		if (beam) {
			loadBeamNow(null);
		} else {
			loadOrbitNow(null);
		}
	}

	/**
	 * The beam half replaced with nothing asked: {@code beam} (a stored one; null = "No beam") through
	 * {@link BuilderModel#loadBeam}. A loaded beam lights <b>Beam</b>; taking the beam away leaves the selector
	 * where it is. With nothing open a beam opens alone.
	 */
	void loadBeamNow(@Nullable BeamDefinition beam) {
		clearNotice();
		if (!model.hasDefinition()) {
			if (beam == null) {
				return;
			}
			model.load(beam, null);
		} else {
			model.loadBeam(beam);
		}
		if (beam != null) {
			model.setThing(Thing.BEAM);
		}
		userNamed = beam != null;
		reload();
	}

	/**
	 * The orbit half replaced with nothing asked: {@code orbit} (a stored one or a stock one; null = "No orbit")
	 * through {@link BuilderModel#loadOrbit}. A loaded orbit lights the lane of its first rider (Orbit 1 unless
	 * every rider is outer); taking the orbit away leaves the selector where it is.
	 */
	void loadOrbitNow(@Nullable OrbitDefinition orbit) {
		clearNotice();
		if (!model.hasDefinition()) {
			if (orbit == null) {
				return;
			}
			model.load(null, orbit);
		} else {
			model.loadOrbit(orbit);
		}
		if (orbit != null) {
			model.setThing(Thing.of(model.lane()));
		}
		userNamedOrbit = orbit != null;
		reload();
	}

	// ---------------------------------------------------------------- rename, save as new, delete (the Load menu's tail)

	/** The Load menu's Rename for one half: a one-field prompt, then {@link #renameHalf(boolean, String)}. */
	private void renameHalf(boolean beam) {
		BeamDefinition working = model.working();
		if (working == null) {
			return;
		}
		renameHalf(beam, prompts.ask(beam ? "Name for this beam:" : "Name for this orbit:",
			beam ? working.name : model.orbitName()));
	}

	/**
	 * A Rename with the name given: the beam half takes it and is unsaved until Save writes it. A rename is not
	 * an edit to an orbit ({@code OrbitDefinition} compares lanes, not names), so a STORED orbit is renamed in
	 * the store at once rather than waiting for a Save that nothing would enable; an unsaved one keeps the name
	 * for its first Save.
	 *
	 * @param beam true for the beam half, false for the orbit half
	 */
	void renameHalf(boolean beam, @Nullable String name) {
		if (name == null || name.trim().isEmpty() || !model.hasDefinition()) {
			return;
		}
		if (beam) {
			model.setName(name);
			userNamed = true;
		} else {
			model.setOrbitName(name);
			userNamedOrbit = true;
			OrbitDefinition stored = model.orbitId() == null ? null : store.getCustomOrbit(model.orbitId());
			if (stored != null) {
				stored.name = name.trim();
				store.saveCustomOrbit(stored);
			}
		}
		refreshSaved();
		syncAll();
	}

	/** The Load menu's Save as new for one half: a one-field prompt, then {@link #saveHalfAsNew(boolean, String)}. */
	private void saveHalfAsNewPrompt(boolean beam) {
		BeamDefinition snap = beam ? model.beamSnapshot() : null;
		if (beam ? snap == null || !beamPresent() : model.orbitSnapshot() == null) {
			return;
		}
		String name = prompts.ask(beam ? "Name for the new beam:" : "Name for the new orbit:",
			copyName(beam ? snap.name : model.orbitName()));
		if (name != null) {
			saveHalfAsNew(beam, name);
		}
	}

	/**
	 * "Save beam as new..." / "Save orbit as new...": what is on the bench is written as a NEW beam (blank name:
	 * "&lt;name&gt; copy") or - the copy for an orbit tweaked for one item only - a NEW orbit, under {@code name},
	 * and the bench moves onto it, clean, leaving the original as the store holds it. Nothing happens without a
	 * beam half, or with no rider on the bench.
	 *
	 * @param beam true for the beam half, false for the orbit half
	 */
	void saveHalfAsNew(boolean beam, @Nullable String name) {
		BeamDefinition beamSnap = beam ? model.beamSnapshot() : null;
		OrbitDefinition orbitSnap = beam ? null : model.orbitSnapshot();
		if (beam ? beamSnap == null || !beamPresent() : orbitSnap == null) {
			return;
		}
		String chosen = name == null || name.trim().isEmpty()
			? copyName(beam ? beamSnap.name : model.orbitName()) : name.trim();
		String key;
		if (beam) {
			BeamDefinition copy = beamSnap.copyAsCustom(chosen);
			store.saveCustomBeam(copy);
			model.loadBeam(copy);
			userNamed = true;
			key = copy.id;
		} else {
			OrbitDefinition copy = orbitSnap.copyAsCustom(chosen);
			store.saveCustomOrbit(copy);
			model.loadOrbit(copy);
			userNamedOrbit = true;
			key = BeamStore.orbitPictureKey(copy.id);
		}
		reload();
		notice(savedNotice((beam ? "a new beam '" : "a new orbit '") + chosen + "'"));
		capturePictures(java.util.Collections.singletonList(key));
	}

	/**
	 * "Saved beam 'Gold'." - or, while the store cannot read its files ({@link BeamStore#isLoaded()} false, the
	 * panel's red banner up), "Saved beam 'Gold' (this session only - see the notice above)." (F12). The write
	 * is made either way: the store keeps it for the session and persists it on the next readable re-enable.
	 */
	private String savedNotice(String what) {
		return "Saved " + what + (store.isLoaded() ? "." : SESSION_ONLY_SUFFIX);
	}

	/**
	 * The second line of the Load menu's two delete prompts: how many ITEMS wear the half and what each keeps
	 * and loses - "4 items use it and will keep their orbit and lose the beam." - in the player's words, never
	 * "item ids" (F15). "" when nothing wears it. Package-private so {@code BuilderTabTest} can pin the words.
	 */
	static String usersLine(int using, String keeps, String loses) {
		if (using <= 0) {
			return "";
		}
		return using == 1
			? "\n1 item uses it and will keep its " + keeps + " and lose the " + loses + "."
			: "\n" + using + " items use it and will keep their " + keeps + " and lose the " + loses + ".";
	}

	private static String copyName(@Nullable String name) {
		return (name == null || name.trim().isEmpty() ? "Custom" : name.trim()) + " copy";
	}

	/**
	 * The Load menu's Delete for one half: the confirm box (its second line {@link #usersLine}), then
	 * {@link #deleteHalfWithoutPrompt(boolean)}.
	 */
	private void deleteHalf(boolean beam) {
		BeamDefinition working = model.working();
		if (beam ? working == null || !beamStored() : !orbitStored()) {
			return;
		}
		String msg;
		if (beam) {
			int using = store.itemsUsing(working.id).size();
			msg = "Delete the beam '" + working.name + "'?" + usersLine(using, "orbit", "beam");
		} else {
			int using = store.itemsUsingOrbit(model.orbitId()).size();
			msg = "Delete the orbit '" + model.orbitName() + "'?" + usersLine(using, "beam", "orbit");
		}
		if (!prompts.confirm(msg, beam ? "Delete beam" : "Delete orbit")) {
			return;
		}
		deleteHalfWithoutPrompt(beam);
	}

	/**
	 * A Delete with nothing asked: the stored beam goes (its items keep their orbit half) and the bench keeps its
	 * orbit under an empty centre - or the stored orbit goes (its items keep their beam half), the riders leave
	 * the bench and the beam stays. The bench is left empty when it had no other half.
	 *
	 * @param beam true for the beam half, false for the orbit half
	 */
	void deleteHalfWithoutPrompt(boolean beam) {
		BeamDefinition working = model.working();
		if (beam ? working == null || !beamStored() : !orbitStored()) {
			return;
		}
		if (beam) {
			store.deleteCustomBeam(working.id);
			if (orbitPresent()) {
				model.loadBeam(null);
			} else {
				model.load(null);
			}
			userNamed = false;
		} else {
			store.deleteCustomOrbit(model.orbitId());
			if (beamPresent()) {
				model.loadOrbit(null);
			} else {
				model.load(null);
			}
			userNamedOrbit = false;
		}
		afterHalfGone();
	}

	/** After a half was deleted: the open pickers and the notice go, and the world follows the bench. */
	private void afterHalfGone() {
		invalidatePickers();
		clearNotice();
		refreshSaved();
		syncAll();
		if (model.hasDefinition()) {
			requestPreview();
		} else {
			preview.clear();
		}
	}

	// ---------------------------------------------------------------- saving (explicit; one Save, two libraries)

	/** The Save button while the bench is bound (M2), before it is fitted to the button: "Save for Dragon bones". */
	static String saveForLabel(String item) {
		return "Save for " + item;
	}

	/** The Save button's tooltip while the bench is bound and something stands on it (M2). */
	static String saveForTip(String item) {
		return "Saves the beam and the orbit and sets them on every " + item + ".";
	}

	/**
	 * The Save button's tooltip while the bench is bound and EMPTY: that press writes nothing and takes the
	 * item's beam away, so the tip says so and agrees with the one confirm that follows ({@link #removeQuestion}).
	 */
	static String removeForTip(String item) {
		return "Takes the beam and the orbit off every " + item + ".";
	}

	/** The ONE confirm an empty bound bench asks before the item loses its beam (M2). */
	static String removeQuestion(String item) {
		return "Remove the beam from " + item + "?";
	}

	/**
	 * The tooltip of the For line's Remove button (N2) - a different thing from {@link #removeForTip}, which is
	 * what the SAVE button says on an empty bound bench. This press asks nothing and takes everything, so the tip
	 * names the way back and where it stands.
	 */
	static String removeBeamTip(String item) {
		return "Remove the beam and orbit from " + item + " (Undo on the Items tab)";
	}

	/**
	 * The status line after a bound Save (M2, with F22's second half of 2026-09-10): the beam is now the item's,
	 * so the next thing to look at is a drop of that item - which is also why the bench itself steps out of the
	 * world at this moment ({@link #stepAsidePreview()}).
	 */
	static String savedForNotice(String item) {
		return "Saved and set for " + item + " - drop one to see it.";
	}

	/** The status line after an empty bound bench took the item's beam off it (M2). */
	static String removedForNotice(String item) {
		return "Removed the beam from " + item + ".";
	}

	/** What a NEW beam half is called when the bound Save writes it (M2): no dialog, the item's own name. */
	static String itemBeamName(String item) {
		return item + " beam";
	}

	/** What a NEW orbit half is called when the bound Save writes it (M2). */
	static String itemOrbitName(String item) {
		return item + " orbit";
	}

	/**
	 * What a press of the Save button does, whichever kind of bench it is on: the BOUND Save of M2 while the
	 * bench is for an item ({@link #saveForItem}), the plain Save of H6 otherwise ({@link #save()}). Every other
	 * caller of "save this bench now" - the leave prompt ({@link #canLeave()}, {@link #confirmLeave()}), the dev
	 * bridge's {@code save} - comes through here too, so a bound bench is never written without being set.
	 *
	 * @return true when nothing is left unsaved and, while bound, the item was set
	 */
	boolean saveNow() {
		return boundItem != null ? saveForItem() : save();
	}

	/**
	 * The BOUND Save (M2): "Save for Dragon bones". No dialog of any kind - a half NEW to its library is named
	 * after the item ({@link #itemBeamName}, {@link #itemOrbitName}), a half the library already holds is written
	 * in place under its own name (so "Load beam Gold, Save for Dragon bones" gives the item Gold and leaves Gold
	 * called Gold) - and then both ids go to {@link SaveFor}, which sets them on every id of that name. The status
	 * line says {@link #savedForNotice} and the bench stays bound and clean.
	 *
	 * <p>An EMPTY bench ({@link BuilderModel#layerCount()} 0) means the item is to lose its beam: ONE confirm
	 * ({@link #removeQuestion}) and the item is cleared with two nulls. Nothing is written to either library then
	 * - a stored half emptied on the bench belongs to every OTHER item that wears it, and taking one item's beam
	 * off is no reason to empty it for them; Save while the bench is unbound is still the way to write that.
	 *
	 * <p><b>And the bench steps out of the world (F22, 2026-09-10).</b> A press that SETS ends with
	 * {@link #stepAsidePreview()}: the workbench preview comes down while the bench itself stays exactly as it is
	 * - loaded, bound, clean, every row where it was - because what the user is meant to look at now is a drop of
	 * the item, not a second copy of the beam standing on the next tile (which is what they saw, and read as "2
	 * beams", live 2026-09-10). Any edit, "Re-place", or leaving and coming back to this tab brings it back. The
	 * unbound Save changes nothing about the world: that press writes a library half and the bench is still the
	 * thing being worked on.
	 *
	 * @return true when the item was set (or cleared); false when the confirm was refused, when a half could not
	 * be written, or when a half is still missing from the library ({@value #SAVE_FIRST})
	 */
	private boolean saveForItem() {
		String item = boundItem;
		if (item == null || !model.hasDefinition()) {
			return false;
		}
		if (model.layerCount() == 0) {
			if (!prompts.confirm(removeQuestion(item), "Remove the beam")) {
				return false;
			}
			saveFor.apply(item, null, null);
			refreshSaved();
			syncAll();
			notice(removedForNotice(item));
			return true;
		}
		// Only a half that is NEW to its library is given a name: naming a half the store already holds would
		// RENAME it under every other item that wears it, and Save only saves (L1).
		String beamName = beamNeedsSave() && !beamStored() ? itemBeamName(item) : null;
		String orbitName = orbitNeedsSave() && !orbitStored() ? itemOrbitName(item) : null;
		if (!saveAs(beamName, orbitName)) {
			return false;
		}
		String beamId = benchBeamId();
		String orbitId = benchOrbitId();
		if (beamMissingFromStore(beamId) || orbitMissingFromStore(orbitId)) {
			// F9: the library still does not hold a half the bench shows, so nothing dangling is written into
			// the item. The save notice saveAs left on the line is replaced by the refusal.
			notice(SAVE_FIRST);
			return false;
		}
		saveFor.apply(item, beamId, orbitId);
		refreshSaved();
		syncAll();
		notice(savedForNotice(item));
		stepAsidePreview();
		return true;
	}

	/**
	 * F22. The bench steps out of the world after a bound Save: the preview objects come down, the bench and
	 * everything about it stay. It is {@link PreviewService#stepAside()} and not {@link PreviewService#clear()}
	 * because the REQUEST is kept - so "Re-place" alone stands it up again, the service's own rules leave it
	 * alone until then (no 90 s expiry chatter, no liveness re-fire, no return after a teleport), and any edit
	 * asks for it in the ordinary way through {@link #requestPreview()}.
	 *
	 * <p>It goes after the writes, and so after {@link #capturePictures}: the pictures of both halves are taken
	 * from the bench as it stands, and the service holds the objects until that burst has had its frames.
	 *
	 * <p>Only while this tab is the one on screen ({@link #shown}), which is the same test the pictures use
	 * ({@link #canCapturePictures()}): a hidden tab has already cleared its preview ({@link #onHidden()}), so
	 * there is nothing of ours to take down, and whatever IS standing belongs to another tab - the dev bridge's
	 * {@code save} reaches this press from any tab, and taking the Saved tab's hover preview down is not its
	 * business. Coming back to this tab stands the bench up again either way ({@link #onShown()}), which is what
	 * F22 says a return does.
	 */
	private void stepAsidePreview() {
		if (!shown) {
			return;
		}
		preview.stepAside();
	}

	/**
	 * The Save button while the bench is NOT bound (H6): ONE dialog names every half that is NEW (a name field
	 * each, prefilled from
	 * {@link #savePrefill} and {@link #orbitPrefill}) and says "updates 'Trio' (used by 3 items)" for a half the
	 * store already has; a bench whose unsaved halves are all known needs no dialog at all. Then
	 * {@link #saveAs(String, String)} writes them, which is also what the dev bridge calls. The button's tip
	 * ({@link #saveTipNow}) says which of these the press will do before it is pressed (L1); the button never
	 * renames - that is the Load menu's.
	 *
	 * @return true when nothing is left unsaved (a cancelled dialog writes nothing)
	 */
	private boolean save() {
		if (!model.hasDefinition()) {
			return false;
		}
		if (!needsSave()) {
			return true;
		}
		boolean beamNew = beamNeedsSave() && !beamStored();
		boolean orbitNew = orbitNeedsSave() && !orbitStored();
		String beamName = null;
		String orbitName = null;
		if (beamNew || orbitNew) {
			JPanel form = new JPanel();
			form.setLayout(new net.runelite.client.ui.DynamicGridLayout(0, 1, 0, 4));
			JTextField beamField = new JTextField(beamNew ? savePrefill(model.beamSnapshot()) : "", 24);
			JTextField orbitField = new JTextField(orbitNew ? orbitPrefill() : "", 24);
			if (beamNew) {
				form.add(new JLabel("Name the beam (Saved beams):"));
				form.add(beamField);
			} else if (beamNeedsSave()) {
				form.add(new JLabel(updatesLine("Beam", model.working().name, store.itemsUsing(model.working().id).size())));
			}
			if (orbitNew) {
				form.add(new JLabel("Name the orbit (Saved orbits):"));
				form.add(orbitField);
			} else if (orbitNeedsSave()) {
				form.add(new JLabel(updatesLine("Orbit", model.orbitName(), store.itemsUsingOrbit(model.orbitId()).size())));
			}
			if (!prompts.form(form, "Save")) {
				return false;
			}
			beamName = beamNew ? beamField.getText() : null;
			orbitName = orbitNew ? orbitField.getText() : null;
		}
		return saveAs(beamName, orbitName);
	}

	/** "Beam: updates 'Gold' (used by 3 items)" - the dialog's line for a half the store already holds. */
	static String updatesLine(String half, @Nullable String name, int items) {
		return half + ": updates '" + (name == null ? "" : name) + "'"
			+ (items > 0 ? " (used by " + items + (items == 1 ? " item)" : " items)") : "");
	}

	/**
	 * The Save button's tip as the bench stands (L1): each half that needs a write is either NEW to its library
	 * (the press asks a name) or KNOWN (written in place, under the name the bench shows - {@link #beamName()},
	 * {@link #orbitName()} - with how many item ids use it, {@link BeamStore#itemsUsing} /
	 * {@link BeamStore#itemsUsingOrbit}); "Nothing to save." with nothing to write, and with nothing open.
	 */
	private String saveTipNow() {
		if (!needsSave()) {
			return saveTip(false, false, null, 0, null, 0);
		}
		boolean beamKnown = beamNeedsSave() && beamStored();
		boolean orbitKnown = orbitNeedsSave() && orbitStored();
		return saveTip(beamNeedsSave() && !beamKnown, orbitNeedsSave() && !orbitKnown,
			beamKnown ? beamName() : null, beamKnown ? store.itemsUsing(model.working().id).size() : 0,
			orbitKnown ? orbitName() : null, orbitKnown ? store.itemsUsingOrbit(model.orbitId()).size() : 0);
	}

	/**
	 * What the Save button's tip says (L1), from what the press would do to each half: {@code newBeam} /
	 * {@code newOrbit} for a half NEW to its library (the press asks a name for it), {@code knownBeam} /
	 * {@code knownOrbit} the name of a half the store already has and that needs a write (null for a half that
	 * is new or clean), {@code beamItems} / {@code orbitItems} how many item ids use that known half. The
	 * asking sentence comes first - "Asks a name for the new beam.", "... the new orbit.", "Asks a name for the
	 * new beam and the new orbit." - then "Saves 'Gold' and 'Trio' in place." (or the one name), then "Gold is
	 * used by 3 items." for each known half an item uses ("1 item"), then "Rename or copy from the Load menu.";
	 * "Nothing to save." when there is nothing at all. A name is cut to {@value #TIP_NAME_CHARS} characters
	 * ({@link #tipName}), which keeps the longest tip - two known halves, both used - under 200 characters.
	 */
	static String saveTip(boolean newBeam, boolean newOrbit, @Nullable String knownBeam, int beamItems,
		@Nullable String knownOrbit, int orbitItems) {
		StringBuilder tip = new StringBuilder();
		if (newBeam && newOrbit) {
			tip.append("Asks a name for the new beam and the new orbit.");
		} else if (newBeam) {
			tip.append("Asks a name for the new beam.");
		} else if (newOrbit) {
			tip.append("Asks a name for the new orbit.");
		}
		String beam = knownBeam == null ? null : tipName(knownBeam);
		String orbit = knownOrbit == null ? null : tipName(knownOrbit);
		if (beam != null || orbit != null) {
			String names = beam != null && orbit != null ? "'" + beam + "' and '" + orbit + "'"
				: "'" + (beam != null ? beam : orbit) + "'";
			sentence(tip, "Saves " + names + " in place.");
			if (beam != null && beamItems > 0) {
				sentence(tip, beam + " is used by " + beamItems + (beamItems == 1 ? " item." : " items."));
			}
			if (orbit != null && orbitItems > 0) {
				sentence(tip, orbit + " is used by " + orbitItems + (orbitItems == 1 ? " item." : " items."));
			}
			sentence(tip, "Rename or copy from the Load menu.");
		}
		return tip.length() == 0 ? "Nothing to save." : tip.toString();
	}

	/** Appends a sentence to the tip, one space after whatever is there already. */
	private static void sentence(StringBuilder tip, String text) {
		if (tip.length() > 0) {
			tip.append(' ');
		}
		tip.append(text);
	}

	/**
	 * A half's name as the Save tip carries it: whole up to {@value #TIP_NAME_CHARS} characters, else its first
	 * {@code TIP_NAME_CHARS - 1} and an ellipsis - the same mark {@link Ui#fit} leaves on a label, cut here by
	 * count rather than by pixels, since a tip is read and not laid out.
	 */
	static String tipName(String name) {
		String n = name.trim();
		return n.length() <= TIP_NAME_CHARS ? n : n.substring(0, TIP_NAME_CHARS - 1) + "\u2026";
	}

	/**
	 * The legacy one-name form, kept for the dev bridge's {@code save[=name]}: {@link #saveAs(String, String)}
	 * with the beam under {@code name} and the orbit, if one needs writing, under {@link #orbitPrefill}'s
	 * choice. A null or blank name keeps whatever {@link #savePrefill} would have offered.
	 *
	 * @return true when nothing is left unsaved afterwards
	 */
	boolean saveAs(@Nullable String name) {
		return saveAs(name, null);
	}

	/**
	 * Writes what is on the workbench into the store with no prompt and no dialog of any kind - so the dev
	 * bridge ({@code DevCommands}) can save without a person at the keyboard. Every half that needs saving is
	 * written to its own library: the beam
	 * ({@link BuilderModel#beamSnapshot()}, {@link BeamStore#saveCustomBeam}) and the orbit
	 * ({@link BuilderModel#orbitSnapshot()}, {@link BeamStore#saveCustomOrbit}); a half that is clean is written
	 * anyway when it is given a name that differs from its own (a rename-and-save). A half the bench does not
	 * have ({@link #benchBeamId()} / {@link #benchOrbitId()} null) is never written. Null or blank names fall
	 * back to {@link #savePrefill} and {@link #orbitPrefill}.
	 *
	 * <p>The PICTURES are taken after the writes, and only from the world: one burst of crops of the workbench as
	 * it stands right now ({@link PreviewService#captureCentre}), the last of which is the still and all of
	 * which are the strip the Presets tab plays, saved under every key written - the beam's id, the orbit's
	 * {@link BeamStore#orbitPictureKey}. Nothing is captured while the tab is off screen or while the bench is
	 * empty ({@link #canCapturePictures()}), and a burst that comes back with no frame - an off-screen tile, a
	 * preview that is not standing - simply leaves the half without a picture.
	 *
	 * @return true when nothing is left unsaved afterwards; false with nothing open, or when a half could not
	 * be written
	 */
	boolean saveAs(@Nullable String beamName, @Nullable String orbitName) {
		if (!model.hasDefinition()) {
			return false;
		}
		List<String> written = new ArrayList<>();
		List<String> keys = new ArrayList<>();
		boolean beamNamed = beamName != null && !beamName.trim().isEmpty();
		boolean orbitNamed = orbitName != null && !orbitName.trim().isEmpty();
		if (beamNeedsSave() || (beamNamed && beamPresent())) {
			saveBeamHalf(beamName, written, keys);
		}
		if (orbitNeedsSave() || (orbitNamed && orbitPresent())) {
			saveOrbitHalf(orbitName, written, keys);
		}
		refreshSaved();
		syncAll();
		notice(written.isEmpty() ? "Nothing to save." : savedNotice(String.join(" and ", written)));
		capturePictures(keys);
		return !needsSave();
	}

	/**
	 * ONE half alone (the dev bridge's {@code savebeam[=name]} / {@code saveorbit[=name]}); see
	 * {@link #saveAs(String, String)}.
	 *
	 * @param beam true for the beam half, false for the orbit half
	 */
	boolean saveHalfAs(boolean beam, @Nullable String name) {
		if (!model.hasDefinition() || (beam ? !beamPresent() : !orbitPresent())) {
			return false;
		}
		List<String> written = new ArrayList<>();
		List<String> keys = new ArrayList<>();
		if (beam) {
			saveBeamHalf(name, written, keys);
		} else {
			saveOrbitHalf(name, written, keys);
		}
		refreshSaved();
		syncAll();
		notice(written.isEmpty() ? "Nothing to save." : savedNotice(written.get(0)));
		capturePictures(keys);
		return (beam ? beamStored() : orbitStored()) && !halfNeedsSave(beam);
	}

	/**
	 * Writes the beam half: named ({@code name}, or {@link #savePrefill} for a blank one), through
	 * {@link BeamStore#saveCustomBeam}, then {@link BuilderModel#markBeamSaved()}. A beam whose centre pieces
	 * all left the bench is written EMPTY when the store has it - the bench is what you see.
	 */
	private void saveBeamHalf(@Nullable String name, List<String> written, List<String> keys) {
		BeamDefinition snap = model.beamSnapshot();
		if (snap == null || !beamPresent()) {
			return;
		}
		String chosen = name == null || name.trim().isEmpty() ? savePrefill(snap) : name.trim();
		if (!chosen.equals(snap.name)) {
			model.setName(chosen);
			snap = model.beamSnapshot();
		}
		// The beam now carries a name that was chosen (typed, or built from what is in it and written down),
		// so a later prompt offers it back instead of naming the beam after its layers again.
		userNamed = true;
		if (snap.custom) {
			store.saveCustomBeam(snap);
			model.markBeamSaved();
		} else {
			// A catalogue beam on the bench: stored under its own id it would sit where the registry looks for
			// the stock one. It becomes a copy under a fresh id, and the bench follows the copy.
			snap = snap.copyAsCustom(chosen);
			store.saveCustomBeam(snap);
			model.loadBeam(snap);
		}
		written.add("beam '" + chosen + "'");
		keys.add(snap.id);
	}

	/**
	 * Writes the orbit half: named ({@code name}, or {@link #orbitPrefill} for a blank one), through
	 * {@link BeamStore#saveCustomOrbit}, then {@link BuilderModel#markOrbitSaved()}. An orbit whose riders all
	 * left the bench is written EMPTY when the store has it ({@link #emptyOrbit()}).
	 */
	private void saveOrbitHalf(@Nullable String name, List<String> written, List<String> keys) {
		if (!orbitPresent()) {
			return;
		}
		String chosen = name == null || name.trim().isEmpty() ? orbitPrefill() : name.trim();
		model.setOrbitName(chosen);
		userNamedOrbit = true;
		OrbitDefinition snap = benchOrbit();
		if (snap.custom) {
			store.saveCustomOrbit(snap);
			model.markOrbitSaved();
		} else {
			// The stock orbit of a pet, put on the bench by the dev bridge's openorbit=OLMLET: stored under its
			// catalogue name it would shadow the catalogue entry. It becomes a copy under a fresh id, which the
			// bench then carries.
			snap = snap.copyAsCustom(chosen);
			store.saveCustomOrbit(snap);
			model.loadOrbit(snap);
		}
		written.add("orbit '" + chosen + "'");
		keys.add(BeamStore.orbitPictureKey(snap.id));
	}

	/**
	 * The orbit half as Save writes it: the live snapshot, or - for a stored orbit emptied on the bench - an
	 * empty orbit under the bench's identity and lane settings.
	 */
	private OrbitDefinition benchOrbit() {
		OrbitDefinition snap = model.orbitSnapshot();
		return snap != null ? snap : emptyOrbit();
	}

	/** The bench's orbit identity and lane settings with no riders at all (see {@link #benchOrbit()}). */
	private OrbitDefinition emptyOrbit() {
		OrbitDefinition stored = model.orbitId() == null ? null : store.getCustomOrbit(model.orbitId());
		OrbitDefinition o = OrbitDefinition.newCustom(model.orbitName());
		o.id = model.orbitId();
		o.createdFrom = stored == null ? null : stored.createdFrom;
		for (int ring = 0; ring < model.ringCount(); ring++) {
			Lane l = o.ring(ring);
			l.radius = model.radius(ring);
			l.places = model.places(ring);
			l.direction = model.direction(ring);
			l.speed = model.speed(ring);
			l.pattern = model.pattern(ring);
			l.seed = model.seed(ring);
		}
		o.normalize();
		return o;
	}

	/**
	 * The still and the animation strip the saved halves are shown with, captured from the tiles in front of
	 * the player: one burst, saved under every key. An orbit with riders on the outer lane stands them on the
	 * neighbours, so the box is {@link PreviewMath#previewTilesWide} of the bench (3 tiles for it, 1 otherwise).
	 * The callback lands on the preview's worker thread and touches nothing on this tab:
	 * {@link BeamStore#savePictures} takes the images from there and writes them on its own IO thread.
	 *
	 * <p>The frames come from the WORLD and from nothing else - the panel has no picture of the bench to copy
	 * (the box that stood here until 2026-09-08 is gone, and the burst never came from it anyway). The service
	 * is the one that knows whether there is anything to photograph: it refuses a burst unless a preview of this
	 * bench is really standing ({@code centreLive}) and drops any frame it cannot crop (an off-screen tile, a
	 * logged-out client), so a burst that comes back empty simply leaves the half without a picture.
	 */
	private void capturePictures(List<String> keys) {
		if (keys.isEmpty() || !canCapturePictures()) {
			return;
		}
		List<String> targets = new ArrayList<>(keys);
		preview.captureCentre(PreviewService.CAPTURE_FRAMES, PreviewService.CAPTURE_INTERVAL_MS,
			Thumbnails.STRIP_FRAME, PreviewMath.previewTilesWide(model.snapshot()), frames -> {
				if (frames.isEmpty()) {
					return;
				}
				BufferedImage still = frames.get(frames.size() - 1);
				BufferedImage strip = Thumbnails.sheet(frames);
				for (String key : targets) {
					store.savePictures(key, still, strip);
				}
			});
	}

	/**
	 * Whether a save may photograph the bench: this tab is the one on screen (so the preview standing in the
	 * world is OURS - a hidden tab has cleared it, and another tab or the picker's hover may have taken the
	 * slot) and there is something on the bench to photograph - which is exactly {@link #wantsPreview()}.
	 * Everything else about the picture is the service's judgement, not this tab's - see {@link #capturePictures}.
	 *
	 * <p>Package-private only so {@link BuilderTabTest} can check the decision without a client behind the
	 * service; before 2026-09-08 the same decision asked the panel's own picture box whether a crop had reached
	 * it yet, which lost the picture of a bench saved in the first half-second after a change.
	 */
	boolean canCapturePictures() {
		return wantsPreview();
	}

	/**
	 * Whether this tab OWNS the preview right now (F4): it is the tab on screen and its bench has something to
	 * stand on a tile ({@link #workbenchRequest()} non-null). The panel hands this to
	 * {@link PreviewService#setKeepAlive} - while it is true the service's safety timeout leaves the bench alone,
	 * a scene load gives it back and the liveness check re-fires it; while it is false (hidden, or an empty
	 * bench) whatever stands in the world is somebody else's, or nobody's, and the service removes it as before.
	 */
	boolean wantsPreview() {
		return shown && workbenchRequest() != null;
	}

	/**
	 * What the beam's name field is filled with: the beam's own name when the user chose it (Rename, or an
	 * earlier Save prompt) or when it is not one of the generated ones, otherwise the name built from the
	 * centre pieces, otherwise the next free "Beam n". Renaming an unsaved beam and then pressing Save used to
	 * throw that name away and offer "Modern beam with Fire" instead.
	 *
	 * <p>Package-private only so the test can check the choice without the modal prompt around it.
	 */
	String savePrefill(BeamDefinition snap) {
		String current = snap.name == null ? "" : snap.name.trim();
		if (!current.isEmpty() && (userNamed || !isGeneratedName(current))) {
			return current;
		}
		String suggested = BuilderModel.suggestedName(snap);
		if (suggested != null && !suggested.trim().isEmpty()) {
			return suggested.trim();
		}
		return current.isEmpty() ? BuilderModel.nextDefaultName(savedNames()) : current;
	}

	/**
	 * What the orbit's name field is filled with: the orbit's own name when the user chose it or it came from
	 * the store, otherwise the name built from its riders ({@link #suggestedOrbitName}: "Olmlet trio",
	 * "Olmlet and Rocky"), otherwise the next free "Orbit n".
	 */
	String orbitPrefill() {
		String current = model.orbitName() == null ? "" : model.orbitName().trim();
		if (!current.isEmpty() && (userNamedOrbit || !isGeneratedOrbitName(current))) {
			return current;
		}
		String suggested = suggestedOrbitName(model.orbitSnapshot());
		if (suggested != null) {
			return suggested;
		}
		return current.isEmpty() ? nextOrbitName() : current;
	}

	/**
	 * What to call an orbit after its riders: one pet as "Olmlet trio" (a pair, a trio, a quartet by its
	 * copies, or the bare name), two as "Olmlet and Rocky", more as "Olmlet, Rocky and Beaver" - the distinct
	 * effects in lane order, inner then outer. Null for no orbit or no riders.
	 */
	@Nullable static String suggestedOrbitName(@Nullable OrbitDefinition orbit) {
		if (orbit == null) {
			return null;
		}
		Map<String, Integer> copies = new LinkedHashMap<>();
		for (BeamLayer l : orbit.allRiders()) {
			if (l == null || l.effect == null || l.effect.isEmpty()) {
				continue;
			}
			StockEffect e = StockEffect.byName(l.effect);
			String label = e == null ? l.effect : e.getDisplayName();
			copies.merge(label, Math.max(1, Math.min(BeamLayer.MAX_COUNT, l.count)), Integer::sum);
		}
		if (copies.isEmpty()) {
			return null;
		}
		List<String> names = new ArrayList<>(copies.keySet());
		if (names.size() == 1) {
			String one = names.get(0);
			switch (copies.get(one)) {
				case 2:
					return one + " pair";
				case 3:
					return one + " trio";
				case 4:
					return one + " quartet";
				default:
					return one;
			}
		}
		String last = names.get(names.size() - 1);
		return String.join(", ", names.subList(0, names.size() - 1)) + " and " + last;
	}

	/** The shape {@link BuilderModel#nextDefaultName} produces ("Beam 1"), which no user typed. */
	private static boolean isGeneratedName(String name) {
		return name.trim().toLowerCase(Locale.ROOT).matches("beam \\d+");
	}

	/**
	 * The orbit names nobody typed: "Orbit n", the nameless one's "Custom orbit", and the "&lt;beam&gt; orbit"
	 * a flat legacy load gives the riders of a beam.
	 */
	private boolean isGeneratedOrbitName(String name) {
		String n = name.trim().toLowerCase(Locale.ROOT);
		if (n.matches("orbit \\d+") || n.equals(NAMELESS_ORBIT.toLowerCase(Locale.ROOT))) {
			return true;
		}
		BeamDefinition working = model.working();
		return working != null && working.name != null
			&& n.equals((working.name.trim() + " orbit").toLowerCase(Locale.ROOT));
	}

	/** "Orbit 1", "Orbit 2", ... - the smallest number no saved orbit already has, case-insensitively. */
	private String nextOrbitName() {
		List<String> taken = new ArrayList<>();
		for (String n : savedOrbitNames()) {
			if (n != null) {
				taken.add(n.trim().toLowerCase(Locale.ROOT));
			}
		}
		for (int i = 1; ; i++) {
			String name = ORBIT_NAME_PREFIX + i;
			if (!taken.contains(name.toLowerCase(Locale.ROOT))) {
				return name;
			}
		}
	}

	/**
	 * Back to the saved version of both halves; for halves that were never saved, back to nothing. Asked about
	 * first: every layer on the bench is a change the user made (I1), so nothing goes without the question.
	 *
	 * <p>Discard also lets the item go (M4): the work that was for it is what was thrown away, so the bench goes
	 * back to plain building rather than pointing at an item it no longer holds anything for.
	 */
	private void discard() {
		if (!needsSave()) {
			return;
		}
		boolean anyStored = beamStored() || orbitStored();
		if (!prompts.confirm(
			anyStored ? "Discard unsaved changes? " + savedStateText()
				: "Discard this bench? Nothing on it has ever been saved.",
			anyStored ? "Discard changes" : "Discard bench")) {
			return;
		}
		boundItem = null;
		discardWithoutPrompt();
	}

	/**
	 * {@link #discard()} with nothing asked: the body of it, so the dev bridge ({@code DevCommands}) can throw
	 * a working bench away without a person at the keyboard. Each half the store has goes back to its saved
	 * version; a half it does not have is gone, and a bench with neither on disk is left empty.
	 */
	void discardWithoutPrompt() {
		BeamDefinition working = model.working();
		if (working == null) {
			return;
		}
		BeamDefinition savedBeam = working.id == null ? null : store.getCustomBeam(working.id);
		OrbitDefinition savedOrbit = model.orbitId() == null ? null : store.getCustomOrbit(model.orbitId());
		if (savedBeam == null && savedOrbit == null) {
			model.load(null);
		} else {
			model.load(savedBeam, savedOrbit);
		}
		// A stored half's name is one somebody chose; a half that never existed leaves no name behind.
		userNamed = savedBeam != null;
		userNamedOrbit = savedOrbit != null;
		afterHalfGone();
	}

	/**
	 * Save / Discard / Cancel before the whole bench is replaced, while a half needs writing. Save here is the
	 * press the button would make ({@link #saveNow()}), so a bound bench is SET on its item on the way out (M4).
	 *
	 * @return false to abandon whatever asked
	 */
	private boolean confirmLeave() {
		if (!needsSave()) {
			return true;
		}
		int r = prompts.choose("Save changes? " + savedStateText(), "Unsaved changes", SAVE_DISCARD_CANCEL);
		if (r == 0) {
			return saveNow();
		}
		return r == 1;
	}

	/**
	 * The panel's question BEFORE it switches to this tab for one of the Presets doors ("+ New beam", "+ New
	 * orbit", "Build on this", "Edit"; F14): the same Save / Discard / Cancel as {@link #confirmLeave()}, asked
	 * while the user is still on the tab they pressed it on. Cancel answers false and the panel stays where it
	 * is - no tab switch, no preview cleared. Save writes the bench - the bound Save while the bench is for an
	 * item, so it is SET on that item too (M4) - and Discard throws the unsaved work away here
	 * and now ({@link #discardWithoutPrompt()}), so the door that follows finds a clean bench and asks nothing
	 * a second time. A clean bench answers true without a question. The binding itself is not this method's to
	 * end: {@link #bindTo} (another item), a "+ New" door and {@link #unbind()} are, and a door that only LOADS a
	 * half keeps it.
	 */
	boolean canLeave() {
		if (!needsSave()) {
			return true;
		}
		int r = prompts.choose("Save changes? " + savedStateText(), "Unsaved changes", SAVE_DISCARD_CANCEL);
		if (r == 0) {
			return saveNow();
		}
		if (r == 1) {
			discardWithoutPrompt();
			return true;
		}
		return false;
	}

	/** The three answers of the Save / Discard / Cancel box, in the order {@link Prompts#choose} numbers them. */
	private static final Object[] SAVE_DISCARD_CANCEL = {"Save", "Discard", "Cancel"};

	/**
	 * The same for ONE half, before the Load menu replaces it: only that half is asked about, and Save writes
	 * only it (a new half is named through a one-field prompt).
	 *
	 * @param beam true for the beam half, false for the orbit half
	 */
	private boolean confirmLeaveHalf(boolean beam) {
		if (beam ? !beamNeedsSave() : !orbitNeedsSave()) {
			return true;
		}
		String name = beam ? model.working().name : model.orbitName();
		int r = prompts.choose("Save changes to the " + (beam ? "beam '" : "orbit '") + name + "'?",
			"Unsaved changes", SAVE_DISCARD_CANCEL);
		if (r != 0) {
			return r == 1;
		}
		String chosen = null;
		if (beam ? !beamStored() : !orbitStored()) {
			chosen = prompts.ask(beam ? "Name the beam:" : "Name the orbit:",
				beam ? savePrefill(model.beamSnapshot()) : orbitPrefill());
			if (chosen == null) {
				return false;
			}
		}
		return saveHalfAs(beam, chosen);
	}

	private List<String> savedNames() {
		List<String> names = new ArrayList<>();
		for (BeamDefinition d : store.customBeams()) {
			names.add(d.name);
		}
		return names;
	}

	private List<String> savedOrbitNames() {
		List<String> names = new ArrayList<>();
		for (OrbitDefinition o : store.customOrbits()) {
			names.add(o.name);
		}
		return names;
	}

	/** A custom beam id the store does not hold - dangling, never to be written into an assignment (F9). */
	private boolean beamMissingFromStore(@Nullable String beamId) {
		BeamDefinition working = model.working();
		return beamId != null && working != null && working.custom && store.getCustomBeam(beamId) == null;
	}

	/** The same for the orbit half: a custom orbit the store does not hold. A stock pet's orbit is the catalogue's. */
	private boolean orbitMissingFromStore(@Nullable String orbitId) {
		if (orbitId == null || store.getCustomOrbit(orbitId) != null) {
			return false;
		}
		OrbitDefinition snap = model.orbitSnapshot();
		return snap != null && snap.custom;
	}

	// ---------------------------------------------------------------- the selector (H1)

	/**
	 * Lights {@code thing} - the selector's three buttons, the dev bridge's {@code thing=}, and where a row
	 * click jumps to: the tab shows that section, and the next layer turned on joins it
	 * ({@link BuilderModel#setThing}). Nothing on the bench moves for it - nothing is provisional (I1), so
	 * nothing is dropped - but a row selected on another thing is unselected, so the gold frame only ever marks a
	 * row whose cell is in the grid on the screen. Lighting the thing that is lit changes nothing.
	 */
	void setThing(@Nullable Thing thing) {
		if (thing == null) {
			return;
		}
		lightThingNow(thing);
		syncAll();
	}

	/**
	 * {@link #setThing} without the redraw: ends the dev bridge's edit step, lights {@code thing} in the model
	 * and unselects a row of another thing, so the gold frame never marks - and the dev bridge's size / lift /
	 * repeat verbs never write on - a layer of a section that is not on the screen. The selector's buttons and a
	 * joining effect ({@link #toggleEffect}, which lights the thing that can hold it first) both come through here.
	 */
	private void lightThingNow(Thing thing) {
		model.finishEdit();
		model.setThing(thing);
		int selected = model.selectedChip();
		if (selected >= 0 && Thing.of(model.laneOf(selected)) != thing) {
			model.selectChip(-1);
		}
	}

	// ---------------------------------------------------------------- the cells (I1, I2) and the rows (K1, K2)

	/**
	 * The layer IN HAND: the selected row - the one whose thumbnail or name was clicked, or the layer a cell just
	 * turned on ({@link BuilderModel#toggleEffect} selects it) - or -1 while nothing is in hand. It wears the gold
	 * frame in the list and the brighter cell in the grid, and it is what the dev bridge's {@code size=} /
	 * {@code lift=} / {@code repeat=} write on ({@link #editLayer(Consumer)}); the rows' own controls do not go
	 * through it - each edits its own layer (K1).
	 */
	private int selectedIndex() {
		return model.selectedChip();
	}

	/**
	 * The layer whose row's fold is OPEN ({@link #foldLayer}, found by identity), or -1 while no fold is: what
	 * every knob in the fold edits ({@link #editFoldLayer}), whichever row is selected.
	 */
	int foldIndex() {
		if (foldLayer == null) {
			return -1;
		}
		for (int i = 0; i < model.layerCount(); i++) {
			if (model.layer(i) == foldLayer) {
				return i;
			}
		}
		return -1;
	}

	/**
	 * What a grid cell does when it is clicked (I1): it is a SWITCH for the one layer it stands for, and nothing
	 * else. The cell of an effect that is not in the build turns it ON, the cell of a kept layer turns it OFF -
	 * whether or not that layer is the one in hand ({@link #toggleEffect}; selecting a layer is the row's job,
	 * K2). A greyed cell ({@link GridCell#clickable()}) does nothing at all (I2). The mouse listener
	 * calls this, and the cell's tip says which of the three it is in.
	 */
	void clickEffect(StockEffect effect) {
		GridCell cell = cellFor(effect);
		if (cell == null || !cell.clickable()) {
			return;
		}
		toggleEffect(effect);
	}

	/**
	 * The ONE door onto the bench (I1) - a cell click, and the dev bridge's {@code toggle=}, which keeps the
	 * meaning every acceptance step was written with: {@link BuilderModel#toggleEffect} on {@code effect}, with
	 * the tab's outcomes.
	 *
	 * <ul>
	 * <li>An effect that is NOT in the build is turned ON: a kept layer at once - seeded from the model's seed,
	 * on the lit lane if it rides, MADE ROOM FOR by cutting copies off the layers standing where it would (said on
	 * the status line, {@link BuilderModel#lastMadeRoom()}) - its row in the list, selected (K4), its cell gold
	 * with the tick, the workbench tile standing the bench with it, and the layer IN HAND (the model selects it).
	 * The lit thing is first made one that can hold it ({@link #thingFor}, through
	 * {@link #lightThingNow}, so a row of the section that leaves the screen is unselected as the selector's own
	 * button would unselect it - even when the click is then refused): under the mouse the two always agree,
	 * since each section offers only its own cells, but the bridge can name any effect from anywhere, and a layer
	 * must never be turned on - nor a row left framed - behind a section that is not on the screen.</li>
	 * <li>A kept layer is turned OFF ({@link #removeLayer}): its row goes, the cell is plain again, the world
	 * follows, and the status line offers the ten-second Undo.</li>
	 * <li>An effect that cannot join ({@link BuilderModel#canAddEffect}: its half's storage is full, or nothing
	 * can be trimmed for it) is refused and nothing moves - its cell is dimmed and says why (I2).</li>
	 * </ul>
	 *
	 * @return what happened; null with nothing open, no effect, or a removal the model refused
	 */
	@Nullable BuilderModel.Toggle toggleEffect(@Nullable StockEffect effect) {
		if (effect == null || !model.hasDefinition()) {
			return null;
		}
		int index = model.indexOfEffect(effect.name());
		if (index >= 0) {
			return removeLayer(index) ? BuilderModel.Toggle.REMOVED : null;
		}
		boolean hadUndo = model.canRestoreRemoved();
		// The thing that can hold the effect is lit first, exactly as its selector button would light it (which
		// also ends the dev bridge's edit step: the model refuses a toggle inside it).
		lightThingNow(thingFor(effect));
		BuilderModel.Toggle result = model.toggleEffect(effect);
		if (result == BuilderModel.Toggle.ADDED) {
			// The bench moved, so a picker left open on one of its layers must not write into it any more.
			invalidatePickers();
			dropSpentRemovalNotice(hadUndo);
			List<String> madeRoom = model.lastMadeRoom();
			if (!madeRoom.isEmpty()) {
				// Layers the model cut down so this one would fit: a change the user did not ask for and cannot
				// see anywhere else, so it is said out loud.
				notice("Made room: " + String.join(", ", madeRoom));
			}
		}
		// Redrawn even when refused: the selector may have moved to the section whose dimmed cell says why.
		syncAll();
		if (result == BuilderModel.Toggle.ADDED) {
			requestPreview();
		}
		return result;
	}

	/**
	 * The thing a joining effect stands on: Beam for a centre piece; for a rider the lit orbit, or - while Beam is
	 * lit - the orbit of the lane cursor ({@link BuilderModel#lane()}, the pile on a fresh bench, else the orbit lit
	 * last), which is the lane {@link BuilderModel#toggleEffect} puts a rider on anyway.
	 */
	private Thing thingFor(StockEffect effect) {
		if (!BuilderModel.isRiderEffect(effect)) {
			return Thing.BEAM;
		}
		return model.thing() == Thing.BEAM ? Thing.of(model.lane()) : model.thing();
	}

	/**
	 * Selects the row standing for LAYER {@code index} (a click on the row's thumbnail or name, the dev bridge's
	 * {@code chip=}): the row takes the gold frame, the selector jumps to the layer's thing so its cell - with its
	 * slot ring, for a rider - is in the grid below, drawn a shade brighter ({@link BuilderModel#selectChip}), and
	 * nothing else happens (K2). -1 clears the selection. Nothing on the bench moves for it.
	 *
	 * @return true when that row is now the selected one
	 */
	boolean selectChip(int index) {
		if (!model.hasDefinition()) {
			return false;
		}
		selectChipNow(index);
		syncAll();
		return index >= 0 && model.selectedChip() == index;
	}

	/** {@link #selectChip} without the redraw: ends the dev bridge's edit step first, then the model's selection. */
	void selectChipNow(int index) {
		model.finishEdit();
		model.selectChip(index);
	}

	/**
	 * The {@code x} on a row (K2), and the dev bridge's {@code removechip=}: the layer at {@code index} leaves the
	 * build ({@link #removeLayer}, with its ten-second undo).
	 *
	 * @return false for an index that is not a layer
	 */
	boolean removeChip(int index) {
		return removeLayer(index);
	}

	/**
	 * Takes the layer at {@code index} out of the build - a click on its lit cell (I1), its row's {@code x} (K2),
	 * the dev bridge - with the ten-second undo on the status line, and watched leaving the
	 * workbench tile. An effect the catalogue knows goes through {@link BuilderModel#toggleEffect}'s removal, a
	 * layer it does not know through the plain one; either way the model remembers the layer for one Undo and
	 * for nothing else - turned on again, its effect starts from the defaults (I1).
	 *
	 * <p>A layer removed while it was the one IN HAND is remembered as such ({@link #removedFromHand}), so the
	 * Undo can give it back in hand: the model clears the selection with the layer it pointed at, and the undo
	 * of the layer that was being tweaked would otherwise land on a bench with nothing selected.
	 *
	 * @return true when the layer left the build; false for an index that is not a layer
	 */
	boolean removeLayer(int index) {
		BeamLayer layer = model.layer(index);
		if (layer == null) {
			return false;
		}
		boolean wasInHand = model.selectedChip() == index;
		StockEffect effect = StockEffect.byName(layer.effect);
		String name = displayName(layer.effect);
		model.finishEdit();
		// The bench moves, so a picker left open on one of its layers must not write into it any more.
		invalidatePickers();
		if (!model.removeLayer(index)) {
			return false;
		}
		removedFromHand = wasInHand ? layer : null;
		// The removal has a ten-second undo, and this notice carries it.
		notice("Removed " + name + ".");
		redraw();
		return true;
	}

	/**
	 * "Undo" on the status line: the layer the last removal took out comes back where it was
	 * ({@link BuilderModel#restoreRemoved()}) - as it was, settings and all, which is what turning it on again
	 * does not do (I1) - and back IN HAND when that is where it was taken from, its row framed gold again.
	 */
	private void restoreRemoved() {
		if (!model.restoreRemoved()) {
			return;
		}
		clearNotice();
		reselectRestored();
		redraw();
	}

	/**
	 * Puts the restored layer back in hand, when the removal took it out of hand ({@link #removedFromHand}). It is
	 * looked up BY IDENTITY - the model puts the very same {@link BeamLayer} object back, and two layers of one
	 * bench can be equal - and the memory is spent either way, so a later Undo of some other layer never selects
	 * this one. {@link #selectChipNow} rather than {@link #selectChip}: the caller redraws for both of us.
	 */
	private void reselectRestored() {
		BeamLayer wanted = removedFromHand;
		removedFromHand = null;
		if (wanted == null) {
			return;
		}
		for (int i = 0; i < model.layerCount(); i++) {
			if (model.layer(i) == wanted) {
				selectChipNow(i);
				return;
			}
		}
	}

	// ---------------------------------------------------------------- the rows and the fold: editing in place (K1, K2)

	/**
	 * An edit to the layer IN HAND - the selected row ({@link #selectedIndex()}) - through
	 * {@link BuilderModel#editLayer}: the dev bridge's {@code repeat=} comes here (K6), and the tests. No control of
	 * the tab does any more: a row's own controls edit the row's layer, and the fold's knobs the fold's
	 * ({@link #editFoldLayer}). Nothing happens while the widgets are being refreshed from the model or while
	 * nothing is in hand.
	 */
	void editLayer(Consumer<BeamLayer> change) {
		editLayerAt(selectedIndex(), change);
	}

	/**
	 * An edit to the layer whose row's fold is OPEN ({@link #foldIndex()}): every swatch, slider, tick box, spinner
	 * and Repeat button of the fold comes here (K2 - the knobs are bound to their own row's layer, not to the
	 * selection). Nothing happens while the fold is being refreshed from the model or while no fold is open.
	 */
	private void editFoldLayer(Consumer<BeamLayer> change) {
		editLayerAt(foldIndex(), change);
	}

	/** {@link BuilderModel#editLayer} on layer {@code index}, then the light redraw; nothing under the {@code updating} guard. */
	private void editLayerAt(int index, Consumer<BeamLayer> change) {
		if (updating || index < 0) {
			return;
		}
		boolean hadUndo = model.canRestoreRemoved();
		if (!model.editLayer(index, change)) {
			return;
		}
		afterLayerChange(hadUndo);
	}

	/** A row's {@code v} / {@code ^} (and the dev bridge's {@code lift=}): {@link BuilderModel#LIFT_STEP} local units on layer {@code index}. */
	void stepLift(int index, int direction) {
		boolean hadUndo = model.canRestoreRemoved();
		afterSetting(model.stepLift(index, direction), hadUndo);
	}

	/** A row's {@code <} / {@code >} (and the dev bridge's {@code size=}): one entry along {@link BuilderModel#SIZE_STEPS} on layer {@code index}. */
	void stepSize(int index, int direction) {
		boolean hadUndo = model.canRestoreRemoved();
		afterSetting(model.stepSize(index, direction), hadUndo);
	}

	/**
	 * Opens the fold of the row standing for LAYER {@code index} - its {@code more} button, and the dev bridge's
	 * optional {@code fold=} (K6) - closing whichever other fold was open: ONE fold at a time (K2). -1, or an index
	 * that is not a layer, closes the fold. Nothing on the bench moves for it, and the selection is untouched: the
	 * fold's knobs edit their own row's layer whichever row is selected.
	 *
	 * @return true when that row's fold is now the open one
	 */
	boolean fold(int index) {
		BeamLayer l = model.layer(index);
		if (l == foldLayer) {
			return l != null;
		}
		foldLayer = l;
		// The colour picker's callback was opened for the layer whose fold WAS open; it must not write on this one.
		invalidatePickers();
		syncAll();
		return l != null;
	}

	/** The {@code more} / {@code less} button of a row: opens its fold, or closes it when it is the open one. */
	private void toggleFold(int index) {
		fold(foldIndex() == index ? -1 : index);
	}

	/**
	 * How many copies of a CENTRE piece stand on the tile (1..{@link BeamLayer#MAX_COUNT}, and they must fit): the
	 * Copies row of a beam layer's fold. A rider's copies are the places it holds on its lane, set dot by dot
	 * ({@link #setSlot}); this is what the model makes of a count on one. The row says "xN", so the rows are rebuilt.
	 */
	void setLayerCount(int index, int n) {
		boolean hadUndo = model.canRestoreRemoved();
		if (!model.setCount(index, n)) {
			return;
		}
		dropSpentRemovalNotice(hadUndo);
		redraw();
	}

	/**
	 * What a change to one layer's settings does once the model has taken it: nothing structural moved, so the
	 * screen is not rebuilt under the mouse - the widgets, the cells and the status row follow, and the change
	 * itself is watched on the workbench tile.
	 *
	 * @param changed what the {@link BuilderModel} call answered
	 * @param hadUndo what {@link BuilderModel#canRestoreRemoved()} answered BEFORE it
	 */
	private void afterSetting(boolean changed, boolean hadUndo) {
		if (changed) {
			afterLayerChange(hadUndo);
		}
	}

	/**
	 * The light path after an edit to one layer. The edit consumed the pending removal
	 * ({@code BuilderModel.mutated -> forgetRemoved}), so the Undo button and the notice that offered it go.
	 * Nothing structural moved - the rows are the same rows, standing for the same layers - so the screen is not
	 * re-assembled under the mouse: the rows' values, the fold's knobs, the cells and the status row follow, and the
	 * edit is then watched happening on the workbench tile, which is the only place the bench is drawn.
	 *
	 * @param hadUndo what {@link BuilderModel#canRestoreRemoved()} answered BEFORE the change
	 */
	private void afterLayerChange(boolean hadUndo) {
		dropSpentRemovalNotice(hadUndo);
		syncRowValues();
		syncFoldValues();
		syncCells();
		syncDirty();
		syncStatusRow();
		requestPreview();
	}

	/**
	 * The fold's "Up" / "Down": the fold's layer one place earlier or later in the beam's paint order; the fold
	 * (held by identity) and the selection travel with it, and its row moves among the rows of its thing.
	 */
	private void moveFoldLayer(int delta) {
		int index = foldIndex();
		if (index < 0) {
			return;
		}
		boolean hadUndo = model.canRestoreRemoved();
		model.finishEdit();
		if (model.moveLayer(index, delta) < 0) {
			return;
		}
		// moveLayer consumed any pending removal (BuilderModel.mutated -> forgetRemoved): drop its notice too.
		dropSpentRemovalNotice(hadUndo);
		redraw();
	}

	// ---------------------------------------------------------------- your default per pet (section C)

	/**
	 * "Use as my default": the layer's size AND lift become the player's default for its effect
	 * ({@link BuilderModel#defaultEntryFrom}, {@link BeamStore#setEffectDefault}). Every NEW layer of that pet
	 * from then on - the next one turned on, the stock orbit in the picker and the Presets tab, the drop itself -
	 * is seeded with it; orbits already saved keep their numbers. The Default row's button in a rider's fold (on
	 * the fold's layer), the cell menu, and the dev bridge's {@code default=use}.
	 *
	 * @return false for an index that is not a layer
	 */
	boolean useAsDefault(int index) {
		BeamLayer l = model.layer(index);
		EffectDefaults.Entry entry = model.defaultEntryFrom(index);
		if (l == null || entry == null || l.effect == null || l.effect.isEmpty()) {
			return false;
		}
		store.setEffectDefault(l.effect, entry);
		notice("Default for " + displayName(l.effect) + ": size " + l.scalePct + "%, lift " + heightText(l.heightOffset) + ".");
		syncAll();
		return true;
	}

	/**
	 * "Reset": forgets the player's default for the layer's effect ({@link BeamStore#clearEffectDefault}); the
	 * next new layer of it comes at the catalogue's seed again. The layer itself is not touched.
	 *
	 * @return false for an index that is not a layer
	 */
	boolean resetDefault(int index) {
		BeamLayer l = model.layer(index);
		if (l == null || l.effect == null || l.effect.isEmpty()) {
			return false;
		}
		return resetDefault(StockEffect.byName(l.effect), displayName(l.effect), l.effect);
	}

	/** {@link #resetDefault(int)} for an effect that need not be on the bench: the cell menu's Reset. */
	boolean resetDefault(StockEffect effect) {
		return effect != null && resetDefault(effect, effect.getDisplayName(), effect.name());
	}

	private boolean resetDefault(@Nullable StockEffect effect, String label, String effectName) {
		store.clearEffectDefault(effectName);
		String seed = effect == null ? "" : " (" + effect.defaultLayer().scalePct + "%)";
		notice(label + " is back to the catalogue's own size" + seed + ".");
		syncAll();
		return true;
	}

	/** The player's stored default for an effect, or null; a copy, so it can be read freely. */
	@Nullable private EffectDefaults.Entry defaultFor(@Nullable StockEffect effect) {
		return effect == null ? null : store.effectDefault(effect.name());
	}

	/**
	 * The size line of a row's size steps and of the Default row's tooltip: "Size 40% - your default
	 * (catalogue 25%)" while the layer stands at the stored default, "Size 50% - your default is 40% (catalogue
	 * 25%)" while it does not, "Size 25% (catalogue 25%)" with no default stored. The catalogue number is what
	 * {@link StockEffect#defaultLayer()} seeds - one size for every rider.
	 */
	String sizeLine(BeamLayer layer, @Nullable StockEffect effect) {
		StringBuilder s = new StringBuilder("Size ").append(layer.scalePct).append('%');
		EffectDefaults.Entry mine = defaultFor(effect);
		if (mine != null && mine.scalePct != null) {
			s.append(mine.scalePct == layer.scalePct ? " - your default" : " - your default is " + mine.scalePct + "%");
		}
		if (effect != null) {
			s.append(" (catalogue ").append(effect.defaultLayer().scalePct).append("%)");
		}
		return s.toString();
	}

	// ---------------------------------------------------------------- the two grids
	//
	// A rider is a CREATURE, ITEM or SCENERY effect whose recipe is not centreOnly (StockEffect.isRiderEffect):
	// a mesh that is only legible at full size (the kitten, the hellpuppy) is no use a quarter of a tile out, so
	// it is offered as a centre piece instead of being hidden - it is verified content either way. The Beam
	// section shows the centre cells, both Orbit sections show the SAME rider cells: a pet is one layer wherever
	// it stands, and its cell says so in every section.

	/** Both grids, built once: rows of three cells, and the cells themselves. */
	private void buildGrids() {
		cells.clear();
		centreRows.clear();
		riderRows.clear();
		List<GridCell> centre = new ArrayList<>();
		List<GridCell> riders = new ArrayList<>();
		for (EffectKind kind : EffectKind.values()) {
			for (StockEffect e : StockEffect.ofKind(kind)) {
				if (!e.isVerified()) {
					continue;
				}
				GridCell cell = new GridCell(e);
				cells.add(cell);
				(e.isRiderEffect() ? riders : centre).add(cell);
			}
		}
		rows(centre, centreRows);
		rows(riders, riderRows);
	}

	/** Rows of three cells, the last one padded with fillers so the cells keep their width. */
	private static void rows(List<GridCell> section, List<JPanel> into) {
		for (int i = 0; i < section.size(); i += GRID_COLUMNS) {
			JPanel row = new JPanel(new GridLayout(1, GRID_COLUMNS, GRID_GAP, 0));
			row.setBackground(ColorScheme.DARK_GRAY_COLOR);
			for (int c = 0; c < GRID_COLUMNS; c++) {
				int at = i + c;
				row.add(at < section.size() ? section.get(at).panel : filler());
			}
			into.add(row);
		}
	}

	private static JPanel filler() {
		JPanel p = new JPanel();
		p.setBackground(ColorScheme.DARK_GRAY_COLOR);
		return Ui.fixed(p, GRID_THUMB, CELL_H);
	}

	@Nullable GridCell cellFor(@Nullable StockEffect effect) {
		for (GridCell c : cells) {
			if (c.effect == effect) {
				return c;
			}
		}
		return null;
	}

	/** True while that cell belongs to the section on show: the centre cells under Beam, the riders under an orbit. */
	boolean onShow(GridCell cell) {
		return cell.effect.isRiderEffect() == (model.thing() != Thing.BEAM);
	}

	// ---------------------------------------------------------------- the lane rows (H4)
	//
	// Each ring has its own size, places, speed and direction; the heading says how many places it holds.

	/**
	 * A lane's direction row: {@code Counter | Idle | Clockwise}. Idle PARKS the riders on their spokes - a
	 * placement, not a removal - and the other two turn them ({@link BuilderModel#setDirection}).
	 */
	void setDirection(int lane, Direction direction) {
		afterLaneChange(model.setDirection(lane, direction));
	}

	/** The Size row's arrows: the ring one size smaller or bigger ({@link BuilderModel#stepRadius}). */
	void stepRadius(int lane, int direction) {
		afterLaneChange(model.stepRadius(lane, direction));
	}

	/** The ring's size in local units, as the dev bridge says it ({@link BuilderModel#setRadius}; clamped, and refused for a size another ring uses). */
	void setRadius(int lane, int radius) {
		afterLaneChange(model.setRadius(lane, radius));
	}

	/** The Places spinner ({@link BuilderModel#setPlaces}): the riders that no longer have a place leave. */
	void setPlaces(int lane, int places) {
		afterLaneChange(model.setPlaces(lane, places));
	}

	/** "Add ring": a new empty ring, lit at once ({@link BuilderModel#addRing}). */
	boolean addRingNow() {
		model.finishEdit();
		boolean added = model.addRing();
		if (added) {
			model.selectChip(-1);
			invalidatePickers();
			redraw();
		}
		return added;
	}

	/** "Remove ring": the lit ring and its riders go ({@link BuilderModel#removeRing}); the status line says so. */
	boolean removeRingNow() {
		int ring = model.thing().ring();
		if (ring < 0) {
			return false;
		}
		model.finishEdit();
		String label = model.thing().label();
		int riders = model.riderLayerCount(ring);
		boolean removed = model.removeRing(ring);
		if (removed) {
			invalidatePickers();
			notice("Removed " + label + (riders == 0 ? "." : " and its " + (riders == 1 ? "rider." : riders + " riders.")));
			redraw();
		}
		return removed;
	}

	/** A lane's speed row: Slow, Normal, Fast (4, 8, 16 - report ORBIT 4: 32 strobes and 64 is unusable). */
	void setLaneSpeed(int lane, int speed) {
		afterLaneChange(model.setSpeed(lane, speed));
	}

	/**
	 * A lane's Spread row (J4), and the dev bridge's {@code fill=} / {@code pattern=}: a QUICK FILL of the lane's
	 * slot map ({@link BuilderModel#fill}) - the pets the lane already carries and the copies they already have,
	 * in rider order, re-dealt evenly round the circle by {@code pattern} (Grouped: A A A B B B; Alternating: A B
	 * A B; Shuffled: the grouped order permuted by the lane's stored seed). It adds no copy and takes none away;
	 * the ring in every cell shows the new places, and the row rings the fill last applied.
	 */
	void setPattern(int lane, Pattern pattern) {
		if (pattern == null || !model.hasDefinition()) {
			return;
		}
		model.fill(lane, pattern);
		// A fill never refuses and never trims; the ring is redrawn even when the deal landed every pet where it was.
		afterLaneChange(true);
	}

	/**
	 * "Shuffle" under a Shuffled lane: rolls the lane's seed ({@link BuilderModel#reshuffle}) and deals the map
	 * again by it - the seed is saved with the orbit, so the same orbit looks the same every time it is drawn.
	 */
	void reshuffle(int lane) {
		afterLaneChange(model.reshuffle(lane));
	}

	// ---------------------------------------------------------------- the slot dots (J3)

	/**
	 * A click on dot {@code k} of {@code effect}'s cell - place {@code k} of the LIT lane's ring, the one a cell
	 * draws while its pet is a kept layer of that lane ({@link GridCell.RingIcon}). The mouse listener of the
	 * cell's picture calls this when the click landed on a dot rather than the picture itself: a yellow dot (this
	 * pet's own place) is cleared ({@link #clearSlot}), any other dot puts this pet there ({@link #setSlot}) -
	 * into an empty place, or over another pet's copy. A cell with no ring has no dots, so its every click is the
	 * plain ON/OFF switch; and nothing happens while Beam is lit, since no ring is drawn then.
	 */
	void clickSlot(@Nullable StockEffect effect, int k) {
		int lane = model.thing().ring();
		if (effect == null || lane < 0 || !model.hasDefinition()) {
			return;
		}
		if (effect.name().equals(holderOf(lane, k))) {
			clearSlot(lane, k);
		} else {
			setSlot(lane, k, effect);
		}
	}

	/**
	 * Puts {@code pet} in place {@code k} of {@code lane} - a dot click, and the dev bridge's {@code slot=<k>} /
	 * {@code slot=<k>|<EFFECT>} - with the J3 rules, which are the model's ({@link BuilderModel#setSlot}): the pet
	 * is turned ON first if it was off (a kept layer at its defaults, in hand, with that one place), another pet's
	 * copy standing there is overwritten - its layer loses that copy, and a layer left with no place at all is
	 * REMOVED, with the ten-second Undo on the status line exactly as a cell click removes one - and a place the
	 * pet already holds is left as it is. The thing of {@code lane} is lit first, as a cell click on that section
	 * would have it lit, so the ring that changed is the one on the screen.
	 *
	 * @return true when the map changed; false with nothing open, no pet, no such place, or a placement the model
	 * refused (no storage left for a fifth name on the pile, say)
	 */
	boolean setSlot(int lane, int k, @Nullable StockEffect pet) {
		return pet != null && changeSlot(lane, k, pet);
	}

	/**
	 * Empties place {@code k} of {@code lane} - a click on a yellow dot, and the dev bridge's {@code clearslot=<k>}
	 * - through {@link BuilderModel#clearSlot}: the copy standing there goes, and when it was its layer's last
	 * one the layer goes with it, with the Undo. An empty place is left empty.
	 *
	 * @return true when the map changed
	 */
	boolean clearSlot(int lane, int k) {
		return changeSlot(lane, k, null);
	}

	/**
	 * The one path under {@link #setSlot} and {@link #clearSlot}: the holder of the place is looked at BEFORE the
	 * model moves, so the tab can tell afterwards whether that pet's layer left the bench (its name is no longer
	 * in the build - one layer per effect) and say "Removed X." with the Undo, putting the layer back IN HAND on
	 * Undo when that is where it was ({@link #removedFromHand}); anything else is a plain change, which spends a
	 * pending undo as every mutation does and says what room the model made, if any. The screen is redrawn
	 * either way, because the thing of the lane was lit first.
	 *
	 * @param pet the pet to put in the place, or null to empty it
	 */
	private boolean changeSlot(int lane, int k, @Nullable StockEffect pet) {
		if (lane < 0 || !model.hasDefinition()) {
			return false;
		}
		String holder = holderOf(lane, k);
		int holderIndex = model.indexOfEffect(holder);
		BeamLayer victim = holderIndex >= 0 ? model.layer(holderIndex) : null;
		boolean victimInHand = victim != null && model.selectedChip() == holderIndex;
		boolean hadUndo = model.canRestoreRemoved();
		lightThingNow(Thing.of(lane));
		boolean changed = pet == null ? model.clearSlot(lane, k) : model.setSlot(lane, k, pet);
		if (changed) {
			// The bench moved, so a picker left open on one of its layers must not write into it any more.
			invalidatePickers();
			if (victim != null && model.indexOfEffect(holder) < 0) {
				// The place was that layer's last: it left the bench, and the status line offers it back.
				removedFromHand = victimInHand ? victim : null;
				notice("Removed " + displayName(holder) + ".");
			} else {
				dropSpentRemovalNotice(hadUndo);
				noticeMadeRoom();
			}
		}
		syncAll();
		if (changed) {
			requestPreview();
		}
		return changed;
	}

	/** What stands in place {@code k} of {@code lane} - the catalogue name, or null for an empty place and for no such place. */
	@Nullable private String holderOf(int lane, int k) {
		String[] map = model.slots(lane);
		return map == null || k < 0 || k >= map.length ? null : map[k];
	}

	/** A catalogue name as the user reads it ("Olmlet"); the raw name for one the catalogue does not know. */
	private static String displayName(@Nullable String effectName) {
		StockEffect e = StockEffect.byName(effectName);
		return e != null ? e.getDisplayName() : String.valueOf(effectName);
	}

	/** What every lane-level change does once the model has taken it: the riders moved, so everything follows. */
	private void afterLaneChange(boolean changed) {
		if (!changed) {
			return;
		}
		noticeMadeRoom();
		redraw();
	}

	/**
	 * "Re-place": the workbench tile is PINNED once it is found ({@link PreviewService#repin()}), so turning the
	 * camera or walking off does not move the preview under the user - this is the one thing that does.
	 */
	/** Says what the last change cut off other layers to make room, when it cut anything. */
	private void noticeMadeRoom() {
		List<String> madeRoom = model.lastMadeRoom();
		if (!madeRoom.isEmpty()) {
			notice("Made room: " + String.join(", ", madeRoom));
		}
	}

	/** After the bench was swapped under the tab: stale pickers, stored state, the panel and the preview. */
	private void reload() {
		invalidatePickers();
		refreshSaved();
		redraw();
	}

	private void redraw() {
		syncAll();
		requestPreview();
	}

	void repinPreview() {
		preview.repin();
		requestPreview();
	}

	/** How many riders that lane has room for, for a bench that is open; what it is worth to one that is not. */
	private int laneCapacity(int lane) {
		return model.hasDefinition() ? model.riderCapacity(lane) : Lane.PILE_PLACES;
	}

	// ---------------------------------------------------------------- the moving pictures
	//
	// Every cell whose effect ships an animation strip (Thumbnails.strip) can play it. Normally only the cell
	// under the mouse does; with "Animate all" ticked every cell of the section on show does at once. One timer
	// serves both - two would fight over the same icons and advance some cells twice per frame - and it runs
	// only while a grid is actually on the screen, so a hidden tab and a tab with no bench open cost nothing.

	/** The tick box: write the choice out (config, or the session flag) and follow it here at once. */
	private void onAnimateBox() {
		if (updating) {
			return;
		}
		boolean on = animateBox.isSelected();
		animatePref.setAnimateGrid(on);
		animateAll = on;
		if (!on) {
			stillPictures();
		}
		syncFrameTimer();
	}

	/** One frame on: the section on show, or the cell under the mouse. Stops itself when neither wants a frame. */
	private void onFrameTick() {
		if (!gridVisible() || !(animateAll || hoverCell != null)) {
			syncFrameTimer();
			return;
		}
		frameTick++;
		if (animateAll) {
			for (GridCell c : cells) {
				if (onShow(c)) {
					c.showFrame(frameTick);
				}
			}
			return;
		}
		hoverCell.showFrame(frameTick);
	}

	/** Runs the frame timer exactly while something on the screen wants frames. */
	private void syncFrameTimer() {
		boolean wanted = gridVisible() && (animateAll || hoverCell != null);
		if (wanted == frameTimer.isRunning()) {
			return;
		}
		if (wanted) {
			frameTimer.start();
		} else {
			frameTimer.stop();
			// Whatever frame each cell stopped on is not its picture: the grid goes back to the stills, so it
			// looks the same when it comes back as it did before it went away.
			stillPictures();
		}
	}

	/** Every cell back to its still picture (the strip stopped, or was never playing). */
	private void stillPictures() {
		for (GridCell c : cells) {
			c.showStill();
		}
	}

	/** A grid is on the screen: the tab is shown and a bench is open. */
	private boolean gridVisible() {
		return shown && model.hasDefinition();
	}

	/** The pointer entered one of a cell's parts; the cell plays until it leaves all of them. */
	private void onCellEnter(GridCell cell) {
		if (hoverCell == cell) {
			return;
		}
		GridCell previous = hoverCell;
		hoverCell = cell;
		if (previous != null && !animateAll) {
			previous.showStill();
		}
		syncFrameTimer();
	}

	/**
	 * The pointer left one of a cell's parts. Moving from the picture to the name is an exit from the picture
	 * and an entry into the name, so the cell is only left when the pointer is outside the whole cell.
	 */
	private void onCellExit(GridCell cell, MouseEvent e) {
		if (hoverCell != cell) {
			return;
		}
		if (e.getSource() instanceof java.awt.Component) {
			Point p = SwingUtilities.convertPoint((java.awt.Component) e.getSource(), e.getPoint(), cell.panel);
			if (cell.panel.contains(p)) {
				return;
			}
		}
		hoverCell = null;
		if (!animateAll) {
			cell.showStill();
		}
		syncFrameTimer();
	}

	// ---------------------------------------------------------------- the fold's widgets (K2)

	/**
	 * The adjust rows of a BEAM layer's fold, built once: Spin, Copies, Fade, Turn, Float, Start, Order, the exact
	 * numbers. {@link #syncFoldRows} assembles them under the swatches and the Repeat row. The Copies row is a beam
	 * layer's alone since 2026-09-08: a rider's copies are the dots of its cell (J3), so a rider's fold has no such row.
	 *
	 * <p>The button rows are a {@link Ui#bar} of a {@value #LABEL_W} px label and a {@link Ui#tight}(2) group, so
	 * each measures {@code 40 + 4 + 2 * (n + 1) + widths}: Spin 172 px with three {@value #SMALL_BTN_W} px
	 * buttons, Copies 206 with four {@value #COPIES_BTN_W} px ones - four at 40 px would have made it 214, one
	 * over the column, which is why that row has a width of its own. {@code BuilderTabTest} measures them all
	 * rather than trusting the arithmetic. The fold stands UNDER its row in the list column, outside the row's
	 * frame, so its rows have the whole {@value #W} px column as the settings panel had.
	 */
	private void buildFold() {
		spinNone = spinPreset("None", "Standing still", BuilderModel.SPIN_NONE);
		spinSlow = spinPreset("Slow", "About one turn every ten seconds", BuilderModel.SPIN_SLOW);
		spinFast = spinPreset("Fast", "About one turn every three and a half seconds", BuilderModel.SPIN_FAST);
		adjustRows.add(Ui.buttonRow(4, "Spin", LABEL_W, "Turn the effect on the spot", 2,
			spinNone, spinSlow, spinFast));

		// Copies: the same centre piece, several times, stacked on the tile centre. The button for a number that
		// would not fit the tile's slots is disabled rather than hidden, so the ceiling is visible.
		for (int i = 0; i < copies.length; i++) {
			copies[i] = copiesPreset(i + 1);
		}
		copiesRow = Ui.buttonRow(4, "Copies", LABEL_W, "How many of this layer stand on the tile", 2, copies);
		adjustRows.add(copiesRow);

		sliderRow("Fade", fadeSlider, fadeValue,
			"How see-through the effect is; the far left keeps the effect's own", e -> onFadeSlider());

		sliderRow("Turn", turnSlider, turnValue,
			"Which way the effect faces: 0 south, 512 west, 1024 north, 1536 east; on an orbit it turns the layer relative to the way it is going",
			e -> onTurnSlider());

		floatBox.setOpaque(false);
		floatBox.setForeground(ColorScheme.TEXT_COLOR);
		floatBox.setFont(FontManager.getRunescapeSmallFont());
		floatBox.setToolTipText("Bob gently up and down");
		floatBox.addActionListener(e -> editFoldLayer(l -> {
			l.bobAmplitude = floatBox.isSelected() ? BuilderModel.FLOAT_AMPLITUDE : 0;
			l.bobPeriodTicks = BuilderModel.FLOAT_PERIOD;
		}));
		adjustRows.add(Ui.bar(4, Ui.rowLabel("Float", LABEL_W, null), floatBox, null));

		sliderRow("Start", startSlider, startValue,
			"Where in its animation the effect starts, as a percent", e -> onStartSlider());

		orderUp = Ui.fixed(Ui.smallButton("Up", "Draw this layer earlier", e -> moveFoldLayer(-1)), 45, 20);
		orderDown = Ui.fixed(Ui.smallButton("Down", "Draw this layer later", e -> moveFoldLayer(1)), 45, 20);
		adjustRows.add(Ui.buttonRow(4, "Order", LABEL_W, null, 2, orderUp, orderDown));

		exactSize.addChangeListener(e -> editFoldLayer(l -> l.scalePct = Ui.intValue(exactSize)));
		adjustRows.add(Ui.row("Exact size %", "100 = the effect's own size (5..1000)", exactSize));
		exactHeight.addChangeListener(e -> editFoldLayer(l -> l.heightOffset = Ui.intValue(exactHeight)));
		adjustRows.add(Ui.row("Exact height", "Local units up; 128 = one tile (-2048..4096)", exactHeight));
		exactCopies.addChangeListener(e -> {
			if (!updating && foldIndex() >= 0) {
				setLayerCount(foldIndex(), Ui.intValue(exactCopies));
			}
		});
		exactCopiesRow = Ui.row("Exact copies", "How many of this layer (1..60); the pile draws 60 objects in all", exactCopies);
	}

	/**
	 * One slider row of the fold - Fade, Turn, Start: the tip on the slider, the listener that writes the value
	 * into the fold's layer, the {@value #VALUE_W} px readout, and the row itself, appended in call order.
	 */
	private void sliderRow(String label, JSlider slider, JLabel value, String tooltip, ChangeListener onChange) {
		slider.setToolTipText(tooltip);
		slider.addChangeListener(onChange);
		Ui.fixed(value, VALUE_W, 16);
		adjustRows.add(Ui.bar(4, Ui.rowLabel(label, LABEL_W, null), slider, value));
	}

	/**
	 * The fold, assembled for the layer it is open on (K2): for a BEAM layer the colour swatches, the accent
	 * swatches when the effect has a second recolour group ({@link #hasAccent}), the Repeat row when it plays once
	 * ({@link #isOneShot}, I4) and then the adjust rows; for a RIDER the Default row alone - its size and lift are
	 * on its row, its copies are the dots of its cell (J3). Empty while no fold is open.
	 */
	private void syncFoldRows() {
		foldPanel.removeAll();
		int index = foldIndex();
		if (index < 0) {
			return;
		}
		if (model.laneOf(index) >= 0) {
			foldPanel.add(defaultRow);
			foldPanel.add(exactCopiesRow);
		} else {
			foldPanel.add(colourSwatches.panel);
			if (hasAccent(index)) {
				foldPanel.add(accentSwatches.panel);
			}
			if (isOneShot(index)) {
				foldPanel.add(repeatRow);
			}
			for (JComponent row : adjustRows) {
				foldPanel.add(row);
			}
			foldPanel.add(exactCopiesRow);
		}
		foldPanel.revalidate();
		foldPanel.repaint();
	}

	private JButton spinPreset(String text, String tooltip, int speed) {
		JButton b = Ui.smallButton(text, tooltip, e -> editFoldLayer(l -> l.spinSpeed = speed));
		return Ui.fixed(b, SMALL_BTN_W, 20);
	}

	/**
	 * One button of the Copies row. The number is what {@link BuilderModel#setCount} takes, on the fold's layer,
	 * and the button is only enabled while that number fits what the tile can draw.
	 */
	private JButton copiesPreset(int n) {
		JButton b = Ui.smallButton("x" + n,
			n == 1 ? "One of this layer" : n + " of this layer on the tile",
			e -> setLayerCount(foldIndex(), n));
		return Ui.fixed(b, COPIES_BTN_W, 20);
	}

	private void onFadeSlider() {
		if (updating) {
			return;
		}
		int v = fadeSlider.getValue();
		editFoldLayer(l -> l.alpha = v < 0 ? -1 : v);
	}

	private void onTurnSlider() {
		if (updating) {
			return;
		}
		int v = turnSlider.getValue();
		editFoldLayer(l -> l.faceOffset = v);
	}

	private void onStartSlider() {
		if (updating) {
			return;
		}
		int v = startSlider.getValue();
		editFoldLayer(l -> l.startPct = v);
	}

	/** The colour the fold's swatch rows ring: the fold's layer's, or null with no fold open. */
	@Nullable private Color layerColour(boolean primary) {
		BeamLayer l = model.layer(foldIndex());
		return l == null ? null : Ui.parseHex(primary ? l.color1 : l.color2);
	}

	private void editColour(boolean primary, @Nullable Color c) {
		String hex = c == null ? null : Ui.toHex(c);
		editFoldLayer(l -> {
			if (primary) {
				l.color1 = hex;
			} else {
				l.color2 = hex;
			}
		});
	}

	// ---------------------------------------------------------------- the preview

	/** Every model change re-requests the workbench (debounced in {@link PreviewService}). */
	void requestPreview() {
		if (!shown) {
			return;
		}
		PreviewService.Workbench w = workbenchRequest();
		if (w == null) {
			preview.clear();
			if (model.hasDefinition()) {
				// A brand-new bench with nothing picked yet: nothing to stand on a tile.
				onPreviewStatus(NOTHING_IN_WORLD);
			}
			return;
		}
		preview.request(w);
	}

	/**
	 * What {@link #requestPreview()} asks the world for, as a pure function of the model: the CENTRE workbench
	 * tile, holding the bench exactly as it stands, and NULL for both flanks, always. The flanks are what
	 * {@link com.lootandbeam.effects.BeamManager#showWorkbench} then clears, so nothing ever stands beside the
	 * bench: one live copy of what is being built, and a layer turned on, one turned off and every edit are seen
	 * happening on it (user decision 2026-09-08).
	 *
	 * <p>Package-private only so {@link BuilderTabTest} can read what the tab would ask for without a client
	 * behind the service.
	 *
	 * @return null when there is nothing to stand on a tile at all (no bench, or an empty one), in which case
	 * the caller clears the preview instead
	 */
	@Nullable PreviewService.Workbench workbenchRequest() {
		if (!model.hasDefinition()) {
			return null;
		}
		BeamDefinition centre = model.snapshot();
		if (centre == null || centre.layers.isEmpty()) {
			return null;
		}
		return PreviewService.Workbench.centreOnly(centre);
	}

	/**
	 * Callbacks from colour pickers opened before this point are ignored; see {@link #pickerToken}. Called
	 * wherever another bench - or another half of one - arrives, so nothing a picker left open over the old one
	 * can still write to what has just been loaded.
	 */
	private void invalidatePickers() {
		pickerToken++;
	}

	// ---------------------------------------------------------------- model -> widgets

	/** A structural change (a click, a row, a fold, a load, the selector): re-assemble the screen from scratch. */
	void syncAll() {
		updating = true;
		try {
			syncSelector();
			rebuildRows();
			syncFoldValues();
			syncCells();
			syncLaneRows();
			syncForLine();
			syncDirty();
		} finally {
			updating = false;
		}
		syncStatusRow();
		rebuildRoot();
		// The grid comes and goes with the open bench; nothing may keep playing behind it.
		syncFrameTimer();
	}

	/**
	 * The rows of the tab, top to bottom (H1, H2, K1, H6, M1): the selector, its hint and - while the bench is
	 * bound to an item - the For line; then, with a bench open, the
	 * live row, the status line, the build list under its title, the ONE section on show,
	 * Save / Discard and the saved-state line - or, with nothing open, two grey lines.
	 * Sections are ADDED and REMOVED rather than hidden: the column layout ({@code DynamicGridLayout}) gives an
	 * invisible child its own empty row, so hiding would leave holes.
	 */
	private void rebuildRoot() {
		root.removeAll();
		root.add(selectorRow);
		if (model.hasDefinition() && model.ringCount() > BuilderModel.MIN_RINGS) {
			root.add(moreRingsRow);
		}
		root.add(selectorHint);
		if (boundItem != null) {
			root.add(forRow);
		}
		if (!model.hasDefinition()) {
			root.add(emptyLabel);
			root.add(emptyHint);
		} else {
			// With a bench open there is something standing on the tile in front of the player, so the row that
			// says so is there too - and the status line under it, empty or not, so nothing shifts when it speaks.
			root.add(liveRow);
			root.add(statusRow);
			root.add(listHeader);
			root.add(buildList);
			rebuildSection();
			root.add(sectionPanel);
			root.add(saveRow);
			root.add(savedLabel);
		}
		root.revalidate();
		root.repaint();
	}

	/**
	 * The ONE section on show (H3, H4, K3), assembled for the lit thing: under Beam the centre grid and its
	 * footnote; under an orbit its heading, the riders grid, the footnote and the three lane rows (and Shuffle while
	 * Shuffled). Nothing per layer stands here any more - the rows above are the editor (K1) - and the grey "Click a
	 * beam to add it." / "Click a pet to add it to Orbit 1." line stands under the grid only while the WHOLE build is
	 * empty (K3), right under the footnote, where the eye lands after the empty list.
	 *
	 * <p>The orbit's heading takes a row of its OWN, above the "Animate all" row that heads the grid - the two are
	 * separate rows of this column and each is pinned tall enough to draw itself, which the heading's row was not
	 * until 2026-09-08 ({@code BuilderTabTest.theLaneHeadingKeepsItsOwnRowAboveTheAnimateAllBox}). Beam has no
	 * lane and so no heading, and its tick box heads the section on its own.
	 */
	private void rebuildSection() {
		sectionPanel.removeAll();
		Thing thing = model.thing();
		boolean beam = thing == Thing.BEAM;
		if (!beam) {
			sectionPanel.add(laneHeader);
		}
		sectionPanel.add(animateRow);
		for (JPanel row : beam ? centreRows : riderRows) {
			sectionPanel.add(row);
		}
		syncGridNote(beam);
		sectionPanel.add(gridNote);
		if (model.layerCount() == 0) {
			Ui.setFitted(gridHint, beam ? BEAM_HINT : orbitHint(thing), W);
			sectionPanel.add(gridHint);
		}
		if (!beam) {
			laneRows.addTo(sectionPanel);
		}
	}

	/**
	 * "* = repeats (see Repeat).  14 available." under the grid on show (I4) - the footnote only while the grid
	 * holds a starred cell; the sentence the line used to carry is the tooltip.
	 */
	private void syncGridNote(boolean beam) {
		int n = 0;
		int oneShots = 0;
		for (GridCell c : cells) {
			if (c.effect.isRiderEffect() != beam) {
				n++;
				if (c.effect.getRecipe().isOneShot()) {
					oneShots++;
				}
			}
		}
		Ui.setFitted(gridNote, (oneShots > 0 ? ONE_SHOT_NOTE + "  " : "") + n + " available.", W);
		gridNote.setToolTipText((oneShots > 0
			? "A starred effect plays once and then again every few seconds; the Repeat row of its settings sets the gap. "
			: "") + "More effects appear here as the lab verifies them.");
	}

	private boolean hasAccent(int index) {
		BeamLayer l = model.layer(index);
		StockEffect e = l == null ? null : StockEffect.byName(l.effect);
		return e != null && e.getRecipe().secondaryGroups.length > 0;
	}

	/** True when the layer at {@code index} names a ONE-SHOT recipe - the one kind the Repeat row is for (I4). */
	private boolean isOneShot(int index) {
		BeamLayer l = model.layer(index);
		StockEffect e = l == null ? null : StockEffect.byName(l.effect);
		return e != null && e.getRecipe().isOneShot();
	}

	/** The selector: the lit thing ringed, all three dead until a bench is open; Load is always alive. */
	private void syncSelector() {
		boolean has = model.hasDefinition();
		for (Map.Entry<Thing, JButton> e : thingButtons.entrySet()) {
			e.getValue().setEnabled(has);
			e.getValue().setVisible(e.getKey().ring() < model.ringCount());
			Ui.markSelected(e.getValue(), has && model.thing() == e.getKey());
		}
	}

	/**
	 * Every cell, from the model: a layer's cell is gold with a tick, the layer in hand is lit a shade brighter,
	 * and every cell a click would do something to is drawn at FULL brightness. The room a cell needs is its own
	 * ({@link BuilderModel#canAddEffect}), which already includes the room the model would MAKE by cutting a copy
	 * off the biggest layer standing where the newcomer would - on the drop tile and on the outer lane alike. So
	 * a cell is dimmed only when not even one copy of it could be drawn however the bench is trimmed, or when the
	 * half it would be stored in is full (I2).
	 *
	 * <p>And the RING (J2, narrowed by the user 2026-09-08 15:50): while an orbit is lit, the cell of every pet
	 * that is IN THE BUILD ON THAT LANE ({@link BuilderModel#laneOf}) is handed the lane's slot map as the model
	 * holds it right now ({@link BuilderModel#slots}) and colours its dots from it; EVERY OTHER CELL is handed no
	 * ring at all and keeps its plain picture - a pet that is not in the build, a pet that rides the other lane, a
	 * centre piece. This is the one place the map is read for the screen, and it is read on every sync, so a cell
	 * turned on, a row's x, a lane row, the Undo and a load all raise, repaint or drop the ring. Under Beam no
	 * rider cell is on the screen, and none draws a ring.
	 */
	private void syncCells() {
		boolean has = model.hasDefinition();
		int inHand = selectedIndex();
		int lane = has ? model.thing().ring() : BuilderModel.NO_RING;
		String[] map = lane < 0 ? null : model.slots(lane);
		for (GridCell cell : cells) {
			int index = has ? model.indexOfEffect(cell.effect.name()) : -1;
			cell.setState(index, index >= 0 && index == inHand, has && (index >= 0 || model.canAddEffect(cell.effect)));
			// The ring is the mark of a pet that is IN, on the lane that is lit - a layer of the build standing on
			// this very lane. The map is null under Beam (and with nothing open), and where it is not, the lane is
			// a real one, so a centre piece - whose laneOf is NONE - never matches it.
			boolean ringed = index >= 0 && map != null && model.laneOf(index) == lane;
			cell.setRing(ringed ? Integer.valueOf(lane) : null, ringed ? map : null);
		}
	}

	/**
	 * The lit orbit's heading and its rows (H4). The heading carries the ring's size and how many RIDERS it has
	 * places for ({@link BuilderModel#riderCapacity(int)}).
	 */
	private void syncLaneRows() {
		Thing thing = model.thing();
		if (thing != Thing.BEAM) {
			int lane = thing.ring();
			int radius = model.hasDefinition() ? model.radius(lane) : OrbitDefinition.PILE_RADIUS;
			laneTitle.setText(thing.label() + " · " + BuilderModel.sizeName(radius).toLowerCase(java.util.Locale.ROOT));
			laneTitle.setToolTipText("The riders of ring " + (lane + 1) + ", circling at radius " + radius
				+ " (128 = one tile out); all the rings and the beam share the pile's " + model.maxObjects() + " objects");
			int capacity = laneCapacity(lane);
			laneHint.setText(capacity + (capacity == 1 ? " place" : " places"));
			laneHint.setToolTipText("How many riders this ring holds; the pile draws " + model.maxObjects()
				+ " objects at most, split any way you like between the beam and the rings");
		}
		laneRows.sync();
	}

	/**
	 * The rows of the build list (K1), in the order the list shows them: the beam layers first, then the Orbit 1
	 * riders, then the Orbit 2 riders - {@link BuilderModel#chips()} (which is layer order) dealt by thing, each
	 * group keeping its layer order. Empty with nothing open.
	 */
	List<Chip> orderedChips() {
		List<Chip> out = new ArrayList<>();
		if (!model.hasDefinition()) {
			return out;
		}
		List<Chip> chips = model.chips();
		for (Thing thing : Thing.values()) {
			for (Chip c : chips) {
				if (c.thing == thing) {
					out.add(c);
				}
			}
		}
		return out;
	}

	/**
	 * The build list (K1, K2): one {@link LayerRow} per layer that is on, in {@link #orderedChips} order, each with
	 * the one fold under it while its fold is open ({@link #foldLayer}, matched by identity - a layer that has left
	 * the bench closes the fold). With nothing in the build the list is the one grey "Nothing yet" line. The budget
	 * at the right of the title is fitted to what the title leaves of the row (its longest line is 24 characters).
	 */
	private void rebuildRows() {
		buildList.removeAll();
		rows.clear();
		boolean has = model.hasDefinition();
		// Ui.fit rather than setFitted: the label's tooltip is the RULE behind the number, which setFitted would
		// overwrite with the number itself.
		budgetLabel.setText(Ui.fit(budgetLabel.getFont(),
			has ? model.budgetLabel() : "0 of " + model.maxObjects() + " objects",
			Math.max(60, W - listTitle.getPreferredSize().width - 8)));
		List<Chip> chips = orderedChips();
		if (chips.isEmpty()) {
			foldLayer = null;
			buildList.add(listEmpty);
			return;
		}
		boolean foldFound = false;
		for (Chip c : chips) {
			LayerRow row = new LayerRow(c);
			rows.add(row);
			buildList.add(row.panel);
			if (foldLayer != null && model.layer(c.index) == foldLayer) {
				foldFound = true;
				syncFoldRows();
				buildList.add(foldPanel);
			}
		}
		if (!foldFound) {
			foldLayer = null;
		}
		syncRowValues();
	}

	/**
	 * Every row's own widgets from its layer - the size and lift values and their steps' tips, the gold frame of
	 * the selected row, the {@code more} button's word - without rebuilding the rows: what a light edit needs.
	 */
	private void syncRowValues() {
		boolean outer = updating;
		updating = true;
		try {
			for (LayerRow row : rows) {
				row.sync();
			}
		} finally {
			updating = outer;
		}
	}

	/** The fold's knobs, from the layer whose fold is open; nothing is touched while no fold is. */
	private void syncFoldValues() {
		int index = foldIndex();
		BeamLayer l = model.layer(index);
		if (l == null) {
			return;
		}
		boolean outer = updating;
		updating = true;
		try {
			colourSwatches.refresh();
			accentSwatches.refresh();
			// The Repeat row rings the NEAREST gap, as the model's normalize snaps the field: a hand-edited 3 in
			// the file reads as 2 s here and strikes every 2 s in the world.
			int repeat = BeamLayer.nearestRepeatSeconds(l.repeatSeconds);
			for (int i = 0; i < repeatButtons.length; i++) {
				Ui.markSelected(repeatButtons[i], repeat == BeamLayer.REPEAT_SECONDS[i]);
			}
			Ui.markSelected(spinNone, l.spinSpeed == BuilderModel.SPIN_NONE);
			Ui.markSelected(spinSlow, l.spinSpeed == BuilderModel.SPIN_SLOW);
			Ui.markSelected(spinFast, l.spinSpeed == BuilderModel.SPIN_FAST);
			for (int i = 0; i < copies.length; i++) {
				syncCopiesButton(copies[i], i + 1, index, l.count);
			}
			fadeSlider.setValue(Math.max(-1, Math.min(252, l.alpha)));
			fadeValue.setText(l.alpha < 0 ? "none" : String.valueOf(l.alpha));
			turnSlider.setValue(l.faceOffset & 2047);
			turnValue.setText(String.valueOf(l.faceOffset & 2047));
			floatBox.setSelected(l.bobAmplitude > 0);
			startSlider.setValue(Math.max(0, Math.min(99, l.startPct)));
			startValue.setText(l.startPct + " %");
			orderUp.setEnabled(index > 0);
			orderDown.setEnabled(index < model.layerCount() - 1);
			exactSize.setValue(l.scalePct);
			exactHeight.setValue(l.heightOffset);
			exactCopies.setValue(Math.max(1, Math.min(BeamLayer.MAX_COUNT, l.count)));
			syncDefaultRow(l);
		} finally {
			updating = outer;
		}
	}

	/** One button of the Copies row: ringed when it is the layer's number, greyed when it would not fit. */
	private void syncCopiesButton(JButton button, int n, int index, int current) {
		Ui.markSelected(button, current == n);
		button.setEnabled(n == current || model.canSetCount(index, n));
	}

	/**
	 * The Default row for the rider whose fold is open: "Use as my default" carries the size line and the pet's
	 * name; "Reset" is dead while no default is stored for that pet, and ringed while the layer stands exactly at
	 * the stored one.
	 */
	private void syncDefaultRow(BeamLayer l) {
		StockEffect e = StockEffect.byName(l.effect);
		String name = displayName(l.effect);
		EffectDefaults.Entry mine = defaultFor(e);
		useDefaultBtn.setToolTipText(sizeLine(l, e) + ", lift " + heightText(l.heightOffset)
			+ " - remember both for every new " + name);
		boolean atDefault = mine != null && mine.scalePct != null && mine.scalePct == l.scalePct
			&& mine.heightOffset != null && mine.heightOffset == l.heightOffset;
		Ui.markSelected(useDefaultBtn, atDefault);
		resetDefaultBtn.setEnabled(mine != null);
		resetDefaultBtn.setToolTipText(mine == null ? "No default of yours for " + name + " yet"
			: "Forget my default for " + name + "; new ones come at the catalogue size");
	}

	/**
	 * A lift as a row reads it between its arrows: "on ground" at nothing, otherwise the EXACT fraction of a tile in
	 * lowest terms - "1/32 tile" after one {@link BuilderModel#LIFT_STEP}, "1/8 tile" at 16, "5/64 tile" for the
	 * 10 the baby dragons are seeded at, "1 tile", "3/2 tile" - and a lift that is not even (only the exact spinner
	 * can type one) in local units, "7 units". Until 2026-09-08 this read whole eighths only, so the Olmlet's seeded
	 * 4 and the first three presses of {@code ^} all read "0/8 tile"; now that every row shows its lift (K2), it says
	 * what the layer has. {@code BuilderTabTest} measures every value the arrows and the spinner can reach.
	 */
	private static String heightText(int heightOffset) {
		if (heightOffset == 0) {
			return "on ground";
		}
		if (heightOffset % 2 != 0) {
			return heightOffset + " units";
		}
		int g = gcd(Math.abs(heightOffset), TILE_UNITS);
		int num = heightOffset / g;
		int den = TILE_UNITS / g;
		if (den == 1) {
			return num + (Math.abs(num) == 1 ? " tile" : " tiles");
		}
		return num + "/" + den + " tile";
	}

	private static int gcd(int a, int b) {
		while (b != 0) {
			int t = a % b;
			a = b;
			b = t;
		}
		return a;
	}

	/**
	 * The For line (M1): "For: Dragon bones" fitted to what the row leaves it, the whole of it in the tooltip,
	 * and "" while the bench is not bound (the row is not in the tree then, {@link #rebuildRoot}).
	 *
	 * <p>And the Remove button of N2, which stands between the name and the {@code x} only while the bound item
	 * actually wears something ({@link RemoveFor#assigned}, which the panel answers from the STORE - a choice
	 * still waiting for the game's item list is not one a removal could take off yet, OPEN-ITEMS 1.8). The name
	 * gives up the button's width when it is there, so the row is the same {@value #W} px either way; it is
	 * re-judged on every sync, and {@link #refreshSaved()} is one, so a bound Save that has just given the item
	 * its pair puts the button on the line at once.
	 */
	private void syncForLine() {
		String item = boundItem;
		boolean canRemove = item != null && removeFor != null && removeFor.assigned(item);
		removeForBtn.setVisible(canRemove);
		removeForBtn.setToolTipText(item == null ? null : removeBeamTip(item));
		boolean marked = item != null && marks != null;
		starForBtn.setVisible(marked);
		bellForBtn.setVisible(marked);
		if (marked) {
			MarkButtons.showStar(starForBtn, marks.priority(item), marks.canPrioritise(item));
			MarkButtons.showBell(bellForBtn, marks.alert(item));
		}
		forButtons.revalidate();
		// The name gives up what the buttons take, so the row is the same width whichever stand on it.
		Ui.setFitted(forLabel, item == null ? "" : FOR_PREFIX + item,
			(canRemove ? FOR_LABEL_REMOVE_W : FOR_LABEL_W) - (marked ? 2 * MarkButtons.WIDTH : 0));
	}

	/**
	 * Save and Discard follow the bench: Discard is enabled while a half needs writing, and so is Save while the
	 * bench is plain, with the tip that says what the press would write ({@link #saveTipNow}, L1) - the one place
	 * the tip is written, on every sync and on every store change ({@link #refreshSaved}), so an item assigned
	 * elsewhere is counted the next time it is read.
	 *
	 * <p>While the bench is BOUND (M2) the button reads "Save for &lt;item&gt;" - fitted to the button by its own
	 * insets, so it always draws its own words, with the whole item name in the tip - and it is enabled whatever
	 * the bench's dirty state is: that press SETS the pair on the item, which is worth doing even when both
	 * halves are already on disk (Load beam "Gold", then Save for the item), and on an empty bench it is how the
	 * item loses its beam.
	 */
	private void syncDirty() {
		boolean dirty = needsSave();
		String item = boundItem;
		boolean bound = item != null && model.hasDefinition();
		saveBtn.setEnabled(bound || dirty);
		if (bound) {
			java.awt.Insets in = saveBtn.getInsets();
			saveBtn.setText(Ui.fit(saveBtn.getFont(), saveForLabel(item), ACTION_BTN_W - in.left - in.right));
			saveBtn.setToolTipText(model.layerCount() == 0 ? removeForTip(item) : saveForTip(item));
		} else {
			saveBtn.setText(SAVE_LABEL);
			saveBtn.setToolTipText(saveTipNow());
		}
		discardBtn.setEnabled(dirty);
		Ui.setFitted(savedLabel, savedStateText(), W);
	}

	// ---------------------------------------------------------------- the status line (under the live row)

	/**
	 * The status line and the one button that can stand on its right: the removal undo, while there is one.
	 * ("Re-place" is not here - it belongs to the live row above, which is about the tile the bench stands on.)
	 * The label is pinned to what is left of the {@value #W} px column so the row can never grow past it, and it
	 * is a row of the tab whether or not there is anything to say, so a notice never shifts what is under it.
	 */
	private void syncStatusRow() {
		boolean undo = model.canRestoreRemoved();
		statusRow.removeAll();
		statusRow.add(statusLabel, BorderLayout.CENTER);
		if (undo) {
			// Ui.tight(2, ...) = the button plus 2 px each side: 42 + 4 = 46; the row's own BorderLayout puts
			// another 4 px between it and the label.
			statusRow.add(Ui.tight(2, undoBtn), BorderLayout.EAST);
		}
		Ui.fixed(statusLabel, W - (undo ? 50 : 0), 20);
		paintCurrentStatus();
		statusRow.revalidate();
		statusRow.repaint();
	}

	/**
	 * A one-off message that outranks the preview's own status for {@value #NOTICE_MS} ms - the removal undo
	 * offer above all, which must not be swept away by the capture that lands half a second later.
	 */
	private void notice(String text) {
		noticeActive = true;
		noticeText = text;
		syncStatusRow();
		noticeTimer.restart();
	}

	private void expireNotice() {
		model.forgetRemoved();
		clearNotice();
		syncStatusRow();
	}

	void clearNotice() {
		noticeTimer.stop();
		noticeActive = false;
		noticeText = "";
		paintCurrentStatus();
	}

	/**
	 * What the status line shows, in rank: a notice of the tab's own while one stands, else the preview's
	 * return line for its {@value #PREVIEW_NOTE_MS} ms, else the preview's last problem, else nothing.
	 */
	String statusText() {
		if (noticeActive) {
			return noticeText;
		}
		return previewNote.isEmpty() ? previewProblem : previewNote;
	}

	private void paintCurrentStatus() {
		paintStatus(statusText());
	}

	/** The preview's return line has been up for {@value #PREVIEW_NOTE_MS} ms: from here on it is routine. */
	void expireNote() {
		dropNote();
		paintCurrentStatus();
	}

	private void dropNote() {
		noteTimer.stop();
		previewNote = "";
	}

	/**
	 * The "Removed X." line exists to carry the Undo button, and every mutation spends the removal it offers
	 * ({@code BuilderModel.mutated -> forgetRemoved}). {@link #syncStatusRow()} takes the button off the row on
	 * its own, but the notice and its ten-second timer would sit there afterwards still offering an undo that
	 * nothing can perform - so they go at the same moment.
	 *
	 * @param hadUndo what {@link BuilderModel#canRestoreRemoved()} answered BEFORE the mutation
	 */
	void dropSpentRemovalNotice(boolean hadUndo) {
		if (hadUndo && !model.canRestoreRemoved()) {
			clearNotice();
		}
	}

	private void paintStatus(@Nullable String text) {
		Ui.setFitted(statusLabel, text, statusLabel.getPreferredSize().width - 4);
	}

	// ---------------------------------------------------------------- preview sink (EDT)
	//
	// The tab draws no picture of the bench any more (the user's decision of 2026-09-08): the build stands on the
	// tile in front of the player, and that is where it is watched. So the PICTURES the service takes are
	// dropped here, and of its STATUSES only a problem the user has to act on reaches the sidebar.
	//
	// Nothing lands here while the tab is hidden either. The panel routes to whichever tab is showing, and
	// another tab (or the beam picker's hover preview) can own the world's tiles while this one still exists, so
	// a status meant for somebody else must not become ours. requestPreview() already refuses to ask for
	// anything while hidden, and onShown() asks again.
	//
	// Both slot forms are the interface's own defaults: they route the CENTRE slot to the plain forms below and
	// drop the flanks, which is exactly right for a tab that asks for the centre alone (workbenchRequest).

	/**
	 * A crop of the workbench tile: nothing to do with it. It is kept as an explicit no-op rather than left to
	 * {@link PreviewService.Sink}'s default because the service still takes these for this tab's requests, and
	 * "the picture goes nowhere" is a decision, not an oversight. The pictures a SAVE writes are taken straight
	 * from the world instead ({@link #capturePictures}).
	 */
	@Override public void onPreviewImage(BufferedImage image) {
		// Nothing: the bench is on the tile in front of the player.
	}

	/**
	 * The preview's status line, filtered: a PROBLEM the user has to act on ("Preview tile is off screen - turn
	 * the camera or press Re-place", "No room in front of you...", "Log in to see the live preview...") is what
	 * the tab's status line shows; the service's ordinary progress lines ({@link #PREVIEW_WORKING},
	 * {@link #PREVIEW_LIVE}) say nothing, since nothing here is waiting on the crop they announce. An ordinary
	 * line does CLEAR a problem that has passed - that is the only news it carries. A notice of the tab's own (a
	 * removal, a save) outranks both until it expires, and {@link #clearNotice()} then paints whatever problem
	 * still stands.
	 *
	 * <p>The service's two RETURN lines (F4: {@link PreviewService#SCENE_RELOADED} after a scene load,
	 * {@link PreviewService#PREVIEW_RESTORED} from the liveness check) are neither: they are shown for
	 * {@value #PREVIEW_NOTE_MS} ms, over the routine lines the re-spawn sends a frame later - which would
	 * otherwise wipe them before they were read - and then count as routine ({@link #isNote}). A problem that
	 * arrives meanwhile replaces the note at once: "putting it back" is no longer the news.
	 */
	@Override public void onPreviewStatus(String status) {
		if (!shown) {
			return;
		}
		if (isNote(status)) {
			previewNote = status;
			noteTimer.restart();
			paintCurrentStatus();
			return;
		}
		String problem = isRoutine(status) ? "" : status;
		if (!problem.isEmpty()) {
			dropNote();
		}
		if (problem.equals(previewProblem)) {
			paintCurrentStatus();
			return;
		}
		previewProblem = problem;
		paintCurrentStatus();
	}

	/**
	 * Whether that status is one of the two the service sends while all is well - or nothing at all. Anything
	 * else is treated as a problem and shown, so a status this class has never heard of reaches the user.
	 */
	private static boolean isRoutine(@Nullable String status) {
		return status == null || status.isEmpty()
			|| status.startsWith(PREVIEW_WORKING) || status.startsWith(PREVIEW_LIVE);
	}

	/** Whether that status is one of the service's two return lines (F4), shown once and then routine. */
	private static boolean isNote(@Nullable String status) {
		return PreviewService.SCENE_RELOADED.equals(status) || PreviewService.PREVIEW_RESTORED.equals(status);
	}

	// ---------------------------------------------------------------- test seams (DevCommands)
	//
	// Visibility only: the actions above are package-private instead of private so the dev bridge can
	// drive the tab the way its buttons and cells do, and the ones below answer what the screen is
	// showing. Nothing here changes what the tab does.

	/** The model behind the tab, for {@code DevCommands} to READ; nothing outside the tab may write to it. */
	BuilderModel model() {
		return model;
	}

	/** True while that effect's cell is drawn as a layer of the build: the gold frame and the tick. */
	boolean effectSelected(StockEffect effect) {
		GridCell cell = cellFor(effect);
		return cell != null && cell.selected();
	}

	/** True while that effect's grid cell answers a click (a cell nothing could make room for does not). */
	boolean effectClickable(StockEffect effect) {
		GridCell cell = cellFor(effect);
		return cell != null && cell.clickable();
	}

	/** What the Save button says on hover, as it stands - the tip {@link #saveTipNow} last wrote on it (L1). */
	String saveTooltip() {
		return saveBtn.getToolTipText();
	}

	// ---------------------------------------------------------------- thumbnails

	private Function<StockEffect, BufferedImage> thumbs() {
		Function<StockEffect, BufferedImage> f = thumbnails.get();
		return f == null ? Thumbnails::placeholder : f;
	}

	/** The provider's picture for an effect at {@code size} px, cached; never null, never the wrong size. */
	private BufferedImage thumb(@Nullable StockEffect effect, int size) {
		if (effect == null) {
			return Thumbnails.placeholder(null, size);
		}
		String key = effect.name() + "@" + size;
		BufferedImage cached = thumbCache.get(key);
		if (cached != null) {
			return cached;
		}
		BufferedImage img;
		try {
			img = thumbs().apply(effect);
		} catch (RuntimeException e) {
			// A broken provider must not take the builder down.
			img = null;
		}
		cached = img == null ? Thumbnails.placeholder(effect, size) : Thumbnails.resize(img, size);
		thumbCache.put(key, cached);
		return cached;
	}

	/**
	 * An effect's animation frames at the size the grid draws them ({@link Thumbnails#strip} ships them at
	 * {@link Thumbnails#STRIP_FRAME}, which is that size today); an empty list for an effect with no strip.
	 */
	private static List<BufferedImage> gridFrames(StockEffect effect) {
		List<BufferedImage> src = Thumbnails.strip(effect);
		List<BufferedImage> out = new ArrayList<>(src.size());
		for (BufferedImage f : src) {
			out.add(Thumbnails.resize(f, GRID_THUMB));
		}
		return out;
	}

	/**
	 * A copy of a grid picture with a tick badge in its top right corner - what a kept layer's cell shows, so
	 * "this effect is in the build" reads at a glance and not only from the border. Drawn rather than a glyph:
	 * the sidebar's RuneScape faces have no tick, and the cached thumbnail itself must not be written to.
	 *
	 * @param badge the badge's diameter, px; never drawn smaller than 9. A centre cell asks for a quarter of its
	 * picture, a rider cell for {@link #RIDER_TICK}, which leaves its ring's corner dots clear of the badge.
	 */
	private static BufferedImage withTick(BufferedImage src, int badge) {
		int w = Math.max(1, src.getWidth());
		int h = Math.max(1, src.getHeight());
		BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = out.createGraphics();
		try {
			g.drawImage(src, 0, 0, null);
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			int d = Math.max(9, Math.min(badge, Math.min(w, h)));
			int x = w - d - 2;
			int y = 2;
			g.setColor(new Color(0, 0, 0, 170));
			g.fillOval(x - 1, y - 1, d + 2, d + 2);
			g.setColor(ColorScheme.BRAND_ORANGE);
			g.fillOval(x, y, d, d);
			g.setColor(Color.BLACK);
			g.setStroke(new BasicStroke(Math.max(1.5f, d / 8f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
			g.drawLine(x + d * 27 / 100, y + d * 52 / 100, x + d * 44 / 100, y + d * 71 / 100);
			g.drawLine(x + d * 44 / 100, y + d * 71 / 100, x + d * 75 / 100, y + d * 29 / 100);
		} finally {
			g.dispose();
		}
		return out;
	}

	// ---------------------------------------------------------------- inner types

	/**
	 * One ROW of the build list (K2): one layer that is on, editable IN PLACE - the editor of that layer, with no
	 * selection step. Two lines inside a 2 px frame ({@link Ui#markSelected}: gold while the row's layer is the one
	 * in hand, the plain border otherwise), {@value BuilderTab#W} px wide in all:
	 *
	 * <ul>
	 * <li>Line 1: the layer's {@value BuilderTab#ROW_THUMB} px thumbnail ({@link BuilderTab#thumb}; the catalogue's
	 * placeholder for an effect it does not know), its name - the chip label without the orbit suffix ("Olmlet
	 * x3"), fitted to {@value BuilderTab#ROW_NAME_W} px with an ellipsis, the whole label in the tip - then at the
	 * right {@code <} 25% {@code >}, which step {@link BuilderModel#SIZE_STEPS} on THIS layer
	 * ({@link BuilderTab#stepSize}), and the {@code x} that takes the layer out with the ten-second Undo
	 * ({@link BuilderTab#removeChip}). A click on the thumbnail or the name SELECTS the row
	 * ({@link BuilderTab#selectChip}) and does nothing else.</li>
	 * <li>Line 2: {@code Lift v on ground ^} ({@link BuilderTab#stepLift} on this layer), the {@code Orbit 1} /
	 * {@code Orbit 2} tag of a rider (blank for a centre piece), and the {@code more v} button that opens the
	 * layer's fold under the row ({@link BuilderTab#toggleFold}) - {@code less ^} while it is open.</li>
	 * </ul>
	 *
	 * <p>A row is a plain value built from one {@link Chip} at rebuild time ({@link BuilderTab#rebuildRows}) and
	 * stands for that chip's LAYER INDEX; {@link #sync} reads the layer's values back off the model, and a light
	 * edit ({@link BuilderTab#afterLayerChange}) only re-syncs, so the mouse never loses the button under it. The
	 * size and lift steps are greyed at the ends of their ladders, and the name is greyed while the layer is hidden
	 * (the dev bridge's eye).
	 */
	final class LayerRow {
		final Chip chip;
		final JPanel panel = new JPanel(new BorderLayout(0, ROW_LINE_GAP));
		final JLabel thumb;
		final JLabel name;
		final JButton smaller;
		final JLabel sizeValue = Ui.hint("");
		final JButton bigger;
		final JButton remove;
		final JLabel liftLabel;
		final JButton liftDown;
		final JLabel liftValue = Ui.hint("");
		final JButton liftUp;
		final JLabel tag;
		final JButton more;
		final JPanel line1;
		final JPanel line2;

		LayerRow(Chip chip) {
			this.chip = chip;
			int index = chip.index;
			String label = chip.label();
			boolean rider = chip.thing != Thing.BEAM;

			// Line 1: the picture and the name select; the steps and the x edit.
			thumb = new JLabel(new ImageIcon(chip.effect == null
				? Thumbnails.placeholder(null, ROW_THUMB) : BuilderTab.this.thumb(chip.effect, ROW_THUMB)));
			Ui.fixed(thumb, ROW_THUMB, ROW_THUMB);
			name = Ui.label(Ui.fit(FontManager.getRunescapeSmallFont(), shortLabel(), ROW_NAME_W));
			Ui.fixed(name, ROW_NAME_W, ROW_THUMB);
			String selectTip = label + (rider ? "" : " (a centre piece)") + " - click to select it";
			thumb.setToolTipText(selectTip);
			name.setToolTipText(selectTip);
			MouseAdapter select = new MouseAdapter() {
				@Override public void mouseClicked(MouseEvent e) {
					if (!SwingUtilities.isRightMouseButton(e)) {
						selectChip(index);
					}
				}
			};
			thumb.addMouseListener(select);
			name.addMouseListener(select);
			thumb.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
			name.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
			smaller = ringButton("<", null, e -> stepSize(index, -1), STEP_BTN_W);
			bigger = ringButton(">", null, e -> stepSize(index, 1), STEP_BTN_W);
			sizeValue.setHorizontalAlignment(JLabel.CENTER);
			Ui.fixed(sizeValue, SIZE_VALUE_W, 20);
			remove = Ui.tinyButton("×", "Take " + label + " out of the build; Undo puts it back",
				e -> removeChip(index));
			Ui.fixed(remove, ROW_X_W, 20);
			line1 = Ui.bar(ROW_GAP, thumb, name, Ui.tight(2, smaller, sizeValue, bigger, remove));

			// Line 2: the lift steps, the lane tag, and the fold button.
			liftLabel = Ui.rowLabel("Lift", LIFT_LABEL_W, "How high off the ground it stands; 128 units = one tile");
			liftDown = ringButton("v", null, e -> stepLift(index, -1), STEP_BTN_W);
			liftUp = ringButton("^", null, e -> stepLift(index, 1), STEP_BTN_W);
			liftValue.setHorizontalAlignment(JLabel.CENTER);
			Ui.fixed(liftValue, LIFT_VALUE_W, 20);
			tag = Ui.hint(rider ? chip.thing.label() : "");
			tag.setHorizontalAlignment(JLabel.CENTER);
			Ui.fixed(tag, ROW_TAG_W, 20);
			tag.setToolTipText(!rider ? null : "Rides " + chip.thing.label() + ", ring " + (chip.thing.ring() + 1)
				+ " of this orbit");
			more = Ui.tinyButton(MORE_CLOSED, null, e -> toggleFold(index));
			Ui.fixed(more, MORE_BTN_W, 20);
			line2 = Ui.bar(ROW_GAP, Ui.tight(0, liftLabel, Ui.tight(2, liftDown, liftValue, liftUp)), tag, more);

			panel.add(line1, BorderLayout.NORTH);
			panel.add(line2, BorderLayout.CENTER);
			tint(panel, ColorScheme.DARKER_GRAY_COLOR);
			Ui.markSelected(panel, false);
		}

		/** The name as the row draws it: the chip label without the orbit suffix - "Olmlet x3", "Modern beam". */
		private String shortLabel() {
			String label = chip.label();
			int at = label.indexOf(Chip.SEPARATOR);
			return at < 0 ? label : label.substring(0, at);
		}

		/** The row's values from its layer: the two numbers, their steps' tips and life, the frame, the fold word. */
		void sync() {
			BeamLayer l = model.layer(chip.index);
			if (l == null) {
				return;
			}
			StockEffect e = StockEffect.byName(l.effect);
			String size = sizeLine(l, e);
			sizeValue.setText(l.scalePct + "%");
			sizeValue.setToolTipText(size);
			smaller.setToolTipText(size + " - click to shrink it");
			bigger.setToolTipText(size + " - click to grow it");
			smaller.setEnabled(l.scalePct > BuilderModel.SIZE_STEPS[0]);
			bigger.setEnabled(l.scalePct < BuilderModel.SIZE_STEPS[BuilderModel.SIZE_STEPS.length - 1]);
			String lift = "Lift: " + heightText(l.heightOffset);
			liftValue.setText(heightText(l.heightOffset));
			liftValue.setToolTipText(lift);
			liftUp.setToolTipText(lift + " - click to raise it");
			liftDown.setToolTipText(lift + " - click to lower it");
			liftUp.setEnabled(l.heightOffset < BeamLayer.MAX_HEIGHT_OFFSET);
			liftDown.setEnabled(l.heightOffset > BeamLayer.MIN_HEIGHT_OFFSET);
			name.setForeground(l.enabled ? ColorScheme.TEXT_COLOR : ColorScheme.MEDIUM_GRAY_COLOR);
			Ui.markSelected(panel, chip.index == model.selectedChip());
			boolean open = foldLayer != null && l == foldLayer;
			more.setText(open ? MORE_OPEN : MORE_CLOSED);
			more.setToolTipText(open ? "Fold this layer's other settings away"
				: "Fold out the rest of this layer's settings: " + (chip.thing == Thing.BEAM
				? "colour, spin, copies, fade, repeat, the exact numbers" : "your default size and lift for this pet"));
			Ui.markSelected(more, open);
		}

		/** The width the row asks for, in px: its wider line plus the frame. */
		int widest() {
			return Math.max(line1.getPreferredSize().width, line2.getPreferredSize().width) + 2 * ROW_FRAME;
		}
	}

	/** Every panel under {@code c}, and {@code c} itself, on {@code back}: a row is one surface, whatever bars it is built of. */
	private static void tint(java.awt.Component c, Color back) {
		if (!(c instanceof JPanel)) {
			return;
		}
		c.setBackground(back);
		for (java.awt.Component child : ((JPanel) c).getComponents()) {
			tint(child, back);
		}
	}

	/**
	 * The lane rows of the lit orbit (H4, J4): the ring's Size row (a step through the sizes, On pile 40 ... Widest
	 * 512) and its Places spinner (1..60), then the direction row ({@code Counter | Idle | Clockwise}), the
	 * speed row ({@code Slow | Normal | Fast}), the SPREAD row ({@code Grouped | Alternating | Shuffled} - the
	 * quick fills of the lane's slot map, {@link BuilderTab#setPattern}) and, while the lane's last fill was
	 * Shuffled, a "Shuffle" row. One set of buttons for both orbits: every button is one lane-level
	 * {@link BuilderModel} call on the lit lane, and {@link #sync} rings what that lane holds. The last row adds a
	 * ring (up to six) or removes the lit one (down to two).
	 */
	final class LaneRows {
		/**
		 * The direction buttons in the order they stand on the row, which is NOT {@link Direction}'s declaration
		 * order - hence the insertion-ordered map rather than an {@code EnumMap}.
		 */
		final Map<Direction, JButton> directions = new LinkedHashMap<>();
		/** The pace buttons, one per {@link OrbitDefinition#SPEEDS} entry and in that order. */
		final JButton[] speeds = new JButton[OrbitDefinition.SPEEDS.length];
		/** The Spread row's buttons in the order they stand on the row. */
		final Map<Pattern, JButton> patterns = new LinkedHashMap<>();
		final JPanel direction;
		final JPanel speed;
		/** The Size row: smaller, the size's name, bigger. */
		final JButton sizeDown;
		final JButton sizeUp;
		final JLabel sizeValue = Ui.hint("");
		final JPanel size;
		/** The Places row: a spinner, 1..{@link Lane#MAX_PLACES}. */
		final JSpinner places = Ui.spinner(Lane.DEFAULT_PLACES, Lane.MIN_PLACES, Lane.MAX_PLACES, 1);
		final JPanel placesRow;
		/** The Rings row: Add ring, Remove ring. */
		final JButton addRing;
		final JButton removeRing;
		final JPanel ringsRow;
		/** The Spread row's label ({@link BuilderTab#SPREAD_LABEL}), kept so the test can read it. */
		final JLabel spreadLabel;
		final JPanel pattern;
		final JButton shuffle;
		final JPanel shuffleRow;

		LaneRows() {
			sizeDown = ringButton("<", "A smaller ring, closer to the pile", e -> stepRadius(litLane(), -1), STEP_BTN_W);
			sizeUp = ringButton(">", "A bigger ring, further from the pile (128 = one tile)", e -> stepRadius(litLane(), 1), STEP_BTN_W);
			sizeValue.setHorizontalAlignment(JLabel.CENTER);
			Ui.fixed(sizeValue, SIZE_NAME_W, 20);
			size = Ui.bar(4, Ui.rowLabel("Size", LANE_LABEL_W, "How far from the pile this ring circles; each ring has its own size"),
				Ui.tight(2, sizeDown, sizeValue, sizeUp), null);
			places.addChangeListener(e -> {
				if (!updating) {
					setPlaces(litLane(), Ui.intValue(places));
				}
			});
			placesRow = Ui.row("Places", "How many riders this ring holds (1..60); the pile draws 60 objects in all", places);
			addRing = ringButton("Add ring", "Add another ring of riders (up to " + BuilderModel.maxRings() + ")",
				e -> addRingNow(), RING_EDIT_BTN_W);
			removeRing = ringButton("Remove ring", "Take this ring and its riders away (at least two stay)",
				e -> removeRingNow(), RING_EDIT_BTN_W);
			ringsRow = Ui.buttonRow(4, "Rings", LANE_LABEL_W, "Up to six rings, each with its own size, places, speed and direction", 2,
				addRing, removeRing);
			Direction[] ways = {Direction.COUNTERCLOCKWISE, Direction.IDLE, Direction.CLOCKWISE};
			String[] wayLabels = {"Counter", "Idle", "Clockwise"};
			String[] wayTips = {"The riders go round the other way",
				"The riders stand still, spaced on their lane", "The riders go round clockwise"};
			for (int i = 0; i < ways.length; i++) {
				Direction d = ways[i];
				directions.put(d, ringButton(wayLabels[i], wayTips[i], e -> setDirection(litLane(), d), LANE_BTN_W));
			}
			direction = Ui.buttonRow(2, "Direction", LANE_LABEL_W,
				"Which way this orbit turns; Idle parks the riders on their spokes", 1,
				directions.values().toArray(new JComponent[0]));

			String[] paceLabels = {"Slow", "Normal", "Fast"};
			String[] paceTips = {"About one lap every ten seconds", "About one lap every five seconds",
				"About one lap every two and a half seconds"};
			for (int i = 0; i < speeds.length; i++) {
				int pace = OrbitDefinition.SPEEDS[i];
				speeds[i] = ringButton(paceLabels[i], paceTips[i], e -> setLaneSpeed(litLane(), pace), LANE_BTN_W);
			}
			speed = Ui.buttonRow(2, "Speed", LANE_LABEL_W, "How fast this orbit turns", 1, speeds);

			// The Spread row (J4): each button re-paints the lit lane's slot map with the pets it already has and
			// the copies they already have - a quick fill, never a change of what is on the lane.
			Pattern[] spreads = {Pattern.GROUPED, Pattern.ALTERNATING, Pattern.SHUFFLED};
			String[] spreadLabels = {"Grouped", "Alternating", "Shuffled"};
			String[] spreadTips = {"Re-deal the lane with each pet's copies together: A A A B B B",
				"Re-deal the lane with the pets taking turns: A B A B",
				"Re-deal the lane at random, kept with the orbit so it looks the same every time"};
			int[] spreadWidths = {GROUPED_BTN_W, ALTERNATING_BTN_W, SHUFFLED_BTN_W};
			for (int i = 0; i < spreads.length; i++) {
				Pattern p = spreads[i];
				patterns.put(p, ringButton(spreadLabels[i], spreadTips[i], e -> setPattern(litLane(), p),
					spreadWidths[i]));
			}
			spreadLabel = Ui.rowLabel(SPREAD_LABEL, LANE_LABEL_W,
				"Spread the pets over the lane's places again, evenly; the dots in the cells show where they land");
			pattern = Ui.bar(2, spreadLabel, Ui.tight(1, patterns.values().toArray(new JComponent[0])), null);

			shuffle = ringButton("Shuffle", "Roll a new random spread for the lane", e -> reshuffle(litLane()), SHUFFLE_BTN_W);
			JLabel shuffleHint = Ui.hint("Rolls a new random spread.");
			shuffleRow = Ui.bar(4, shuffle, shuffleHint, null);
		}

		/** The lane the rows act on: the lit orbit's, and the pile while Beam is lit (the rows are off screen then). */
		private int litLane() {
			return Math.max(0, model.thing().ring());
		}

		/** Rings what the lit lane holds, and deadens everything until a bench is open. */
		void sync() {
			boolean has = model.hasDefinition();
			int lane = litLane();
			for (JButton b : buttons()) {
				b.setEnabled(has);
			}
			sizeValue.setText(has ? BuilderModel.sizeName(model.radius(lane)) : "");
			sizeDown.setEnabled(has && model.nextSize(lane, -1) != model.radius(lane));
			sizeUp.setEnabled(has && model.nextSize(lane, 1) != model.radius(lane));
			places.setEnabled(has);
			if (has) {
				places.setValue(model.places(lane));
			}
			addRing.setEnabled(has && model.canAddRing());
			removeRing.setEnabled(has && model.canRemoveRing(lane));
			Direction d = has ? model.direction(lane) : null;
			for (Map.Entry<Direction, JButton> e : directions.entrySet()) {
				Ui.markSelected(e.getValue(), e.getKey() == d);
			}
			// The row selects the NEAREST pace: a hand-edited 12 in the file survives normalize.
			int s = has ? OrbitDefinition.nearestSpeed(model.speed(lane)) : -1;
			for (int i = 0; i < speeds.length; i++) {
				Ui.markSelected(speeds[i], s == OrbitDefinition.SPEEDS[i]);
			}
			Pattern p = has ? model.pattern(lane) : null;
			for (Map.Entry<Pattern, JButton> e : patterns.entrySet()) {
				Ui.markSelected(e.getValue(), e.getKey() == p);
			}
		}

		/** The rows into the section, the Shuffle row only while the lit lane's last fill was Shuffled. */
		void addTo(JPanel column) {
			column.add(size);
			column.add(placesRow);
			column.add(direction);
			column.add(speed);
			column.add(pattern);
			if (model.hasDefinition() && model.pattern(litLane()) == Pattern.SHUFFLED) {
				column.add(shuffleRow);
			}
			column.add(ringsRow);
		}

		/** The rows as they stand on the screen, for the width rule. */
		List<JComponent> rows() {
			List<JComponent> out = new ArrayList<>(Arrays.asList(size, placesRow, direction, speed, pattern, ringsRow));
			if (shuffleRow.getParent() == sectionPanel) {
				out.add(shuffleRow);
			}
			return out;
		}

		List<JButton> buttons() {
			List<JButton> out = new ArrayList<>(directions.values());
			out.addAll(Arrays.asList(speeds));
			out.addAll(patterns.values());
			out.add(shuffle);
			out.addAll(Arrays.asList(sizeDown, sizeUp, addRing, removeRing));
			return out;
		}
	}

	/**
	 * The colour row: Stock, the six palette colours, and a {@code [+]} that opens the live picker. Stock is the
	 * null colour - the recipe's own colours - and is a swatch, not an absence of one, so "back to stock" is one
	 * tap and never a hidden x button.
	 */
	private final class SwatchRow {
		final JPanel panel;
		private final List<JButton> swatches = new ArrayList<>();
		private final JButton custom;
		private final String title;
		private final Supplier<Color> current;

		SwatchRow(String label, String tooltip, Consumer<Color> apply, Supplier<Color> current) {
			this.title = label;
			this.current = current;

			List<JComponent> row = new ArrayList<>();
			JButton stock = Ui.swatchButton(null, SWATCH, "Stock - the effect's own colours",
				e -> apply.accept(null));
			swatches.add(stock);
			row.add(stock);
			for (BuilderModel.NamedColour n : BuilderModel.PALETTE) {
				JButton b = Ui.swatchButton(n.color, SWATCH, n.name, e -> apply.accept(n.color));
				swatches.add(b);
				row.add(b);
			}
			custom = Ui.smallButton("+", "Pick any other colour...", e -> pickCustom(apply));
			Ui.fixed(custom, SWATCH + 6, SWATCH + 6);
			row.add(custom);
			panel = Ui.buttonRow(4, label, LABEL_W, tooltip, 1, row.toArray(new JComponent[0]));
		}

		private void pickCustom(Consumer<Color> apply) {
			// RuneLite's picker is modeless and goes on reporting colours after Done, so the callback is tied to
			// the target the picker was opened for: once another layer is in hand or the bench has moved on, it is dead.
			int token = pickerToken;
			colours.pick(BuilderTab.this, current.get(), title, c -> {
				if (token == pickerToken) {
					apply.accept(c);
				}
			}, c -> {
			});
		}

		/** Rings whichever swatch matches the value the model holds; the [+] when it is not in the palette. */
		void refresh() {
			Color c = current.get();
			boolean matched = false;
			Ui.markSelected(swatches.get(0), c == null);
			for (int i = 0; i < BuilderModel.PALETTE.size(); i++) {
				boolean on = c != null && BuilderModel.PALETTE.get(i).color.getRGB() == c.getRGB();
				matched |= on;
				Ui.markSelected(swatches.get(i + 1), on);
			}
			Ui.markSelected(custom, c != null && !matched);
		}
	}

	/**
	 * One cell of a grid: a 64-px picture, the name, and a {@code *} when the effect plays once (and so repeats,
	 * I4). The cell draws its own state: ringed GOLD with a tick while its effect is a layer of the build, a
	 * shade brighter while it is the layer in hand, and at full brightness whenever a click would do anything.
	 * The half-brightness copy is for the one state a click cannot leave: an effect that could not be drawn even
	 * after the model cut a copy off everything standing where it would, or whose half is out of storage
	 * ({@link BuilderModel#canAddEffect}, I2).
	 *
	 * <p><b>One click on the picture is an ON/OFF SWITCH of the one layer the cell stands for</b>
	 * ({@link BuilderTab#clickEffect}, I1): ON for an effect that is not in the build, OFF for one that is -
	 * whether or not it is in hand. The tip on the cell says which ("click to add" / "click to remove"), so no
	 * click is a surprise.
	 *
	 * <p><b>The ring of dots (J2, J3, narrowed by the user 2026-09-08 15:50)</b> - a LIT rider cell's: the cell
	 * draws a ring only while its pet is a KEPT LAYER OF THE LANE THAT IS LIT, which is what the gold frame and
	 * the tick say. The picture is a {@link RingIcon}: over the picture it draws one dot per place of that lane
	 * ({@link #ringMap}, handed in by {@link BuilderTab#syncCells} on every sync), at that place's angle - angle 0
	 * due south, at the bottom - GREY for an empty place, ORANGE for another pet's copy, YELLOW for this pet's own
	 * ({@link DotState}). A click that lands on a dot ({@link RingIcon#dotAt}: within {@value BuilderTab#DOT_HIT}
	 * px of its centre) is a click on that PLACE ({@link BuilderTab#clickSlot}) and not on the picture, and the
	 * dot's own tip says what it does ({@link #dotTip}). Every OTHER cell has an empty {@link #ringMap}: no dot is
	 * painted, no point of the picture is a hit area, and a click anywhere on it is the plain ON switch - a pet
	 * that is not in the build, a pet that rides the other orbit, a centre piece, and any rider cell while Beam is
	 * lit. The ring goes up with the pet and comes down with it. The lit rider's tick badge is the small one
	 * ({@link BuilderTab#RIDER_TICK}), so the ring's corner dots have the corner to themselves.
	 *
	 * <p><b>The right-click menu</b> of a rider cell offers "Use as my default for &lt;pet&gt;" (while the pet
	 * is on the bench, since a default is read off its layer) and "Reset &lt;pet&gt; to the catalogue" (while a
	 * default is stored) - the Default row of the pet's fold, one click nearer.
	 *
	 * <p><b>The moving picture.</b> An effect that ships an animation strip ({@link Thumbnails#strip}) plays it
	 * while the pointer is anywhere on the cell, and all the time while "Animate all" is ticked. The tab owns
	 * the one timer; the cell only knows how to draw frame n - and the ring is painted over whichever frame is up.
	 */
	final class GridCell {
		final StockEffect effect;
		final JPanel panel = new JPanel(new BorderLayout(0, 1));
		final RingIcon icon = new RingIcon();
		final JLabel name = Ui.caption("");
		private final JPanel nameHolder;
		/** The provider's picture. */
		BufferedImage base;
		/** The effect's animation frames, empty when it ships no strip; decorated copies are made on demand. */
		private final List<BufferedImage> frames;
		/**
		 * The decorated copies, built once each: slot 0 is the still picture and slot {@code i + 1} frame
		 * {@code i}, so the still and the strip share one cache.
		 */
		private final BufferedImage[] ticked;
		private final BufferedImage[] greyed;
		/** Which frame is on the label, or -1 for the still picture. */
		private int frame = -1;
		/** The layer this cell's effect is, or -1 when it is not on the bench. */
		private int layerIndex = -1;
		/** The layer is the one in hand: its row in the build list wears the gold frame. */
		private boolean inHand;
		private boolean clickable;
		/**
		 * The lane whose ring the cell draws (J2), or null for no ring - which is every cell but one whose pet is
		 * a kept layer of the LIT lane: a pet that is out of the build, one that rides the other orbit, a centre
		 * cell, any rider cell while Beam is lit.
		 */
		@Nullable Integer ringLane;
		/** That lane's slot map as last synced - the holder of each place or null - empty with no ring. */
		String[] ringMap = new String[0];

		GridCell(StockEffect effect) {
			this.effect = effect;
			this.frames = gridFrames(effect);
			this.ticked = new BufferedImage[frames.size() + 1];
			this.greyed = new BufferedImage[frames.size() + 1];
			panel.setBackground(ColorScheme.DARKER_GRAY_COLOR);
			Ui.fixed(panel, GRID_THUMB, CELL_H);
			icon.setOpaque(false);
			Ui.fixed(icon, GRID_THUMB, GRID_THUMB);
			Ui.setFitted(name, effect.getDisplayName() + (effect.getRecipe().isOneShot() ? "*" : ""), GRID_THUMB - 4);
			Ui.fixed(name, GRID_THUMB, 14);
			// The picture sits at the TOP of the cell and the name right under it; Ui.north keeps the name from
			// being stretched with the cell's slack.
			nameHolder = Ui.north(name);
			nameHolder.setBackground(ColorScheme.DARKER_GRAY_COLOR);
			panel.add(icon, BorderLayout.NORTH);
			panel.add(nameHolder, BorderLayout.CENTER);
			setThumb(thumb(effect, GRID_THUMB));

			MouseAdapter mouse = new MouseAdapter() {
				@Override public void mouseClicked(MouseEvent e) {
					if (SwingUtilities.isRightMouseButton(e)) {
						return;
					}
					// A click on one of the picture's dots is a click on that PLACE (J3), not on the picture.
					int k = e.getSource() == icon ? icon.dotAt(e.getPoint()) : -1;
					if (k >= 0) {
						clickSlot(effect, k);
					} else {
						clickEffect(effect);
					}
				}

				@Override public void mousePressed(MouseEvent e) {
					maybeMenu(e);
				}

				@Override public void mouseReleased(MouseEvent e) {
					maybeMenu(e);
				}

				@Override public void mouseEntered(MouseEvent e) {
					onCellEnter(GridCell.this);
				}

				@Override public void mouseExited(MouseEvent e) {
					onCellExit(GridCell.this, e);
				}
			};
			panel.addMouseListener(mouse);
			icon.addMouseListener(mouse);
			name.addMouseListener(mouse);
		}

		/** The platform's popup gesture (press on some, release on others) on a rider cell opens its menu. */
		private void maybeMenu(MouseEvent e) {
			if (!e.isPopupTrigger()) {
				return;
			}
			JPopupMenu menu = menu();
			if (menu != null && e.getComponent() != null) {
				menu.show(e.getComponent(), e.getX(), e.getY());
			}
		}

		/**
		 * The right-click menu: the two default items for a rider effect while a bench is open; null for a centre
		 * piece, which has no lane and no default of its own here.
		 */
		@Nullable JPopupMenu menu() {
			if (!model.hasDefinition() || !effect.isRiderEffect()) {
				return null;
			}
			int index = model.indexOfEffect(effect.name());
			String label = effect.getDisplayName();
			JPopupMenu menu = new JPopupMenu();
			JMenuItem use = item("Use as my default for " + label, e -> useAsDefault(index), index >= 0);
			use.setToolTipText(index >= 0 ? "Remember this layer's size and lift for every new " + label
				: "Put " + label + " on the bench first; a default is read off its layer");
			menu.add(use);
			menu.add(item("Reset " + label + " to the catalogue", e -> resetDefault(effect), defaultFor(effect) != null));
			return menu;
		}

		void setThumb(BufferedImage image) {
			base = image;
			ticked[0] = null;
			greyed[0] = null;
			apply();
		}

		/**
		 * @param layerIndex the layer this cell's effect is, or -1 when it is not on the bench
		 * @param inHand that layer is the one in hand - the selected row of the build list
		 * @param clickable a click would do something: turn the effect on, or off
		 */
		void setState(int layerIndex, boolean inHand, boolean clickable) {
			this.layerIndex = layerIndex;
			this.inHand = inHand;
			this.clickable = clickable;
			apply();
		}

		/**
		 * The ring to draw (J2): the lit lane and its slot map as the model holds it now, or null for no ring.
		 * The map is copied, so the model's own array is never held here; the picture repaints from it.
		 *
		 * @param lane the lane whose places the dots are, or null for no ring - this cell's pet is not a kept
		 * layer of the lit lane (out of the build, or riding the other orbit), it is a centre cell, or Beam is lit
		 * @param map that lane's map, one entry per place: the catalogue name standing there, or null
		 */
		void setRing(@Nullable Integer lane, @Nullable String[] map) {
			String[] next = lane == null || map == null ? new String[0] : map.clone();
			boolean same = Objects.equals(lane, ringLane) && Arrays.equals(next, ringMap);
			ringLane = lane;
			ringMap = next;
			if (!same) {
				icon.repaint();
			}
		}

		/**
		 * How many dots the cell draws: the lit ring's places while this cell's pet
		 * is a kept layer of that lane, and 0 - no dot, no hit area - on every other cell.
		 */
		int dotCount() {
			return ringMap.length;
		}

		/** What dot {@code k} stands for; {@link DotState#EMPTY} for a {@code k} the ring does not have. */
		DotState dotState(int k) {
			String holder = k < 0 || k >= ringMap.length ? null : ringMap[k];
			if (holder == null) {
				return DotState.EMPTY;
			}
			return holder.equals(effect.name()) ? DotState.MINE : DotState.OTHER;
		}

		/**
		 * The tip on dot {@code k} (J2), numbered for a person from 1: "Slot 1: empty - click to put Olmlet here",
		 * "Slot 1: Rocky - click to replace it with Olmlet", "Slot 1: Olmlet - click to clear".
		 */
		String dotTip(int k) {
			String slot = "Slot " + (k + 1) + ": ";
			String pet = effect.getDisplayName();
			switch (dotState(k)) {
				case MINE:
					return slot + pet + " - click to clear";
				case OTHER:
					return slot + displayName(ringMap[k]) + " - click to replace it with " + pet;
				default:
					return slot + "empty - click to put " + pet + " here";
			}
		}

		/** The tick badge this cell wears when lit: the small one on a rider, whose corner the ring's dots share. */
		private int badge() {
			return effect.isRiderEffect() ? RIDER_TICK : Math.max(9, GRID_THUMB / 4);
		}

		/** A layer of the build: the gold frame and the tick. */
		boolean selected() {
			return layerIndex >= 0;
		}

		boolean inHand() {
			return inHand;
		}

		boolean clickable() {
			return clickable;
		}

		private void apply() {
			Ui.markSelected(panel, selected());
			Color back = inHand ? ColorScheme.DARKER_GRAY_HOVER_COLOR : ColorScheme.DARKER_GRAY_COLOR;
			panel.setBackground(back);
			nameHolder.setBackground(back);
			name.setForeground(clickable || layerIndex >= 0 ? ColorScheme.LIGHT_GRAY_COLOR : ColorScheme.MEDIUM_GRAY_COLOR);
			panel.setCursor(Cursor.getPredefinedCursor(clickable ? Cursor.HAND_CURSOR : Cursor.DEFAULT_CURSOR));
			// The one tip goes on all three components. The picture and the name take clicks of their own, so
			// the pointer is over THEM for almost the whole cell and AWT asks them, not the panel, for the
			// tooltip: on the panel alone it would never show. The tip carries the effect's full name too,
			// because that is what the name label's own tooltip (Ui.setFitted, for the truncated caption) said
			// and this replaces it.
			String tip = tooltip();
			panel.setToolTipText(tip);
			icon.setToolTipText(tip);
			name.setToolTipText(tip);
			icon.setIcon(new ImageIcon(decorated(frame >= 0 && frame < frames.size() ? frame : -1)));
		}

		/**
		 * What the cell draws for frame {@code i}, or for the still picture at {@code -1}: the ticked copy while
		 * it is a layer of the build, the shipped picture at full brightness for every cell a click would do
		 * something to, and the half-brightness copy only for a cell that cannot join at all
		 * ({@link BuilderModel#canAddEffect}, which already counts the room the model would make). Each copy is
		 * built the first time it is asked for and kept.
		 */
		BufferedImage decorated(int i) {
			BufferedImage src = i < 0 ? base : frames.get(i);
			int slot = i + 1;
			if (selected()) {
				if (ticked[slot] == null) {
					ticked[slot] = withTick(src, badge());
				}
				return ticked[slot];
			}
			if (!clickable) {
				if (greyed[slot] == null) {
					greyed[slot] = Ui.dim(src, 0.5f);
				}
				return greyed[slot];
			}
			return src;
		}

		/** Draws the strip's {@code tick}th frame; a cell whose effect ships no strip keeps its still. */
		void showFrame(int tick) {
			if (frames.isEmpty()) {
				return;
			}
			int next = Math.floorMod(tick, frames.size());
			if (next == frame) {
				return;
			}
			frame = next;
			icon.setIcon(new ImageIcon(decorated(frame)));
		}

		/** Back to the one shipped picture (the strip stopped playing, or never started). */
		void showStill() {
			if (frame < 0) {
				return;
			}
			frame = -1;
			icon.setIcon(new ImageIcon(decorated(-1)));
		}

		/**
		 * The whole cell in one line: what the effect is, where it stands or would join, what a click does -
		 * "click to add" or "click to remove" (I1), so the switch is never a surprise - and, for a one-shot
		 * effect, how it repeats: a cell not in the build ends "repeats every 4 s by default" (I4), a lit one says
		 * the gap its layer is set to ({@link #repeatOf}). The name leads, because the caption under the picture
		 * is truncated to the cell. A pet is in the build ONCE (L3), so on the OTHER orbit's grid its lit cell -
		 * the tick and no ring - says which orbit it rides and what a click does here: "Olmlet rides Orbit 1 -
		 * click turns it off; click again to bring it here."; on the orbit it rides, the line is the one every lit cell has.
		 */
		private String tooltip() {
			String what = effect.getDisplayName();
			boolean rider = effect.isRiderEffect();
			int lane = model.thing().ring() < 0 ? model.lane() : model.thing().ring();
			Thing joins = Thing.of(lane);
			if (selected()) {
				Thing on = Thing.of(model.laneOf(layerIndex));
				Thing lit = model.thing();
				// A rider that is IN, seen from the OTHER orbit's grid (L3): the tick without the ring.
				if (on != Thing.BEAM && lit != Thing.BEAM && on != lit) {
					return what + " rides " + on.label() + " - click turns it off; click again to bring it here.";
				}
				// One line for a lit cell whether or not it is the one in hand: its click is the OFF switch.
				return what + repeatOf(model.layer(layerIndex))
					+ (on == Thing.BEAM ? " - in this build" : " - in this build on " + on.label())
					+ " - click to remove";
			}
			if (clickable) {
				return what + (rider ? " - click to add to " + joins.label() : " - click to add")
					+ (effect.getRecipe().isOneShot()
					? " - repeats every " + StockEffect.ONE_SHOT_REPEAT_SECONDS + " s by default" : "");
			}
			// The one state a click cannot leave, and which of its causes: the half it would be STORED in is full,
			// or nothing on the tiles it would stand on can be cut to make a place for it.
			if (rider) {
				if (model.hasDefinition() && !model.hasStorageRoom(effect)) {
					int max = Math.min(Lane.MAX_RING_LAYERS, model.places(lane));
					return what + " - no layer left: " + joins.label() + " holds " + max + " rider layers";
				}
				return model.hasDefinition() && model.poolRoom() > 0
					? what + " - no room left: " + joins.label() + " is full of single riders - give it more places"
					: what + " - no room left: a pile draws only " + model.maxObjects() + " objects";
			}
			if (model.hasDefinition() && !model.hasStorageRoom(effect)) {
				return what + " - no layer left: a beam holds " + model.maxCentreLayers() + " centre pieces";
			}
			return what + " - no room left: a pile draws only " + model.maxObjects() + " objects";
		}

		/**
		 * How a lit ONE-SHOT layer repeats, for the tip: " - repeats every 8 s" at the gap the layer is set to,
		 * " - plays once" at Once; "" for a looping effect, which has no gap to speak of, and for no layer.
		 */
		private String repeatOf(@Nullable BeamLayer l) {
			if (l == null || !effect.getRecipe().isOneShot()) {
				return "";
			}
			int s = BeamLayer.nearestRepeatSeconds(l.repeatSeconds);
			return s == 0 ? " - plays once" : " - repeats every " + s + " s";
		}

		/** The tip on the cell, on its picture and on its name, in that order - they are the one line. */
		List<String> tooltips() {
			List<String> out = new ArrayList<>();
			out.add(panel.getToolTipText());
			out.add(icon.getToolTipText());
			out.add(name.getToolTipText());
			return out;
		}

		/** The widest thing in the cell, in px - the picture or the name. */
		int widestRow() {
			return Math.max(icon.getPreferredSize().width, name.getPreferredSize().width);
		}

		/**
		 * The cell's picture, with the ring of dots painted over it (J2). It is the plain label the picture always
		 * was - the still, or the frame that is playing, ticked or dimmed for the cell's state - plus, on top of
		 * whatever is up, one dot per place of {@link GridCell#ringMap} at that place's angle on a circle of
		 * {@value BuilderTab#RING_R} px: a dark halo and then the dot in its state's colour. The dots are painted
		 * rather than baked into the cached pictures, so a map change costs a repaint and not a new image per
		 * frame. The mouse asks it where the dots are ({@link #dotAt}) and what they say ({@link #getToolTipText(MouseEvent)}).
		 */
		final class RingIcon extends JLabel {
			RingIcon() {
				super("", JLabel.CENTER);
			}

			@Override protected void paintComponent(Graphics g) {
				super.paintComponent(g);
				if (ringMap.length == 0) {
					return;
				}
				Graphics2D g2 = (Graphics2D) g.create();
				try {
					g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
					int d = dotDiameter(ringMap.length);
					for (int k = 0; k < ringMap.length; k++) {
						Point c = dotCentre(k, ringMap.length);
						g2.setColor(DOT_HALO);
						g2.fillOval(c.x - d / 2 - 1, c.y - d / 2 - 1, d + 2, d + 2);
						g2.setColor(dotColour(dotState(k)));
						g2.fillOval(c.x - d / 2, c.y - d / 2, d, d);
					}
				} finally {
					g2.dispose();
				}
			}

			/** The dot under the pointer says its own line; anywhere else on the picture, the cell's. */
			@Override public String getToolTipText(MouseEvent e) {
				int k = dotAt(e.getPoint());
				return k >= 0 ? dotTip(k) : super.getToolTipText(e);
			}

			/**
			 * Which dot a point on the picture is on: the one whose centre is within {@value BuilderTab#DOT_HIT} px
			 * across of it (the hit area, wider than the dot itself), or -1 for the picture between and around them.
			 */
			int dotAt(Point p) {
				// The nearest dot inside the hit area: on a crowded ring (up to 60 places) the areas overlap.
				int best = -1;
				double bestGap = (DOT_HIT / 2.0) * (DOT_HIT / 2.0);
				for (int k = 0; k < ringMap.length; k++) {
					Point c = dotCentre(k, ringMap.length);
					double dx = p.x - c.x;
					double dy = p.y - c.y;
					double gap = dx * dx + dy * dy;
					if (gap <= bestGap) {
						best = k;
						bestGap = gap;
					}
				}
				return best;
			}
		}
	}

	/**
	 * Where dot {@code k} of {@code lane}'s ring stands inside the {@value #GRID_THUMB} px picture: on a circle of
	 * {@value #RING_R} px round the picture's centre, at the place's own angle ({@link Lane#slotAngle}) read the
	 * way the world reads it - 0 is due SOUTH, which is the bottom of the picture, 512 west (left), 1024 north
	 * (top), 1536 east (right) - so the dots stand where the copies stand. Pure, so the test can ask where a dot
	 * is and click 5 px off it.
	 */
	static Point dotCentre(int k, int places) {
		double theta = 2 * Math.PI * Lane.slotAngle(k, places) / BeamLayer.FULL_TURN;
		int c = GRID_THUMB / 2;
		return new Point((int) Math.round(c - RING_R * Math.sin(theta)), (int) Math.round(c + RING_R * Math.cos(theta)));
	}

	/**
	 * The dot's diameter on a ring of {@code places}: {@value #DOT_D} px up to 16 places, then smaller so a
	 * crowded ring (up to 60) still reads as dots rather than a blob - never under 3 px.
	 */
	static int dotDiameter(int places) {
		return places <= 16 ? DOT_D : Math.max(3, (int) (2 * Math.PI * RING_R / places) - 1);
	}

	/** The colour a dot is drawn in for its state (J2): grey, orange, yellow. */
	static Color dotColour(DotState state) {
		switch (state) {
			case MINE:
				return DOT_MINE;
			case OTHER:
				return DOT_OTHER;
			default:
				return DOT_EMPTY;
		}
	}

	/** The real dialogs: {@link JOptionPane} with the tab as the parent. */
	private final class SwingPrompts implements Prompts {
		@Override public int choose(String message, String title, Object[] options) {
			return JOptionPane.showOptionDialog(BuilderTab.this, message, title, JOptionPane.YES_NO_CANCEL_OPTION,
				JOptionPane.WARNING_MESSAGE, null, options, options[0]);
		}

		@Override @Nullable public String ask(String message, @Nullable String initial) {
			return JOptionPane.showInputDialog(BuilderTab.this, message, initial);
		}

		@Override public boolean confirm(String message, String title) {
			return JOptionPane.showConfirmDialog(BuilderTab.this, message, title, JOptionPane.OK_CANCEL_OPTION,
				JOptionPane.WARNING_MESSAGE) == JOptionPane.OK_OPTION;
		}

		@Override public boolean form(JComponent form, String title) {
			return JOptionPane.showConfirmDialog(BuilderTab.this, form, title, JOptionPane.OK_CANCEL_OPTION,
				JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION;
		}
	}
}
