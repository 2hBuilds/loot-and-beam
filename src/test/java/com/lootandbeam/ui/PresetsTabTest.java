package com.lootandbeam.ui;

import com.google.gson.Gson;
import com.lootandbeam.catalog.StockEffect;
import com.lootandbeam.effects.BeamManager;
import com.lootandbeam.model.BeamDefinition;
import com.lootandbeam.model.BeamLayer;
import com.lootandbeam.model.EffectKind;
import com.lootandbeam.model.OrbitDefinition;
import com.lootandbeam.store.BeamStore;
import java.awt.Component;
import java.awt.Container;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;
import javax.annotation.Nullable;
import javax.swing.AbstractButton;
import javax.swing.SwingUtilities;
import net.runelite.api.Client;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.ui.DrawManager;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * The Saved tab's rules: that the two libraries and the catalogue are stacked in that order, what a card says
 * it is made of (a beam by its layers, an orbit by its two lanes, named Orbit 1 and Orbit 2 as everything else
 * names them), that no card assigns anything any more (F19), which half each card's Edit opens, what the delete
 * dialog asks and what its Undo puts back, that no card can widen the sidebar column, that the moving pictures
 * only move while the tab is on screen, and that something never photographed still shows something.
 *
 * <p>The tab is built off-screen (nothing is ever realised, so no window opens and no frame is captured) on
 * the EDT, which is where it says it lives. {@link BeamStore} is constructed but never opened, so it touches
 * no disk beyond the picture reads {@link PresetPictures} makes - and those are for ids that have just been
 * minted, so nothing is there to read. {@link PreviewService} is real but its client, client thread, engine
 * and draw manager are mocks and nothing registers a {@link PreviewService.Sink} on it, so a request it does
 * receive reaches no client and answers nobody. Nothing here opens a dialog: the delete wording is asserted on
 * the pure {@link PresetsTab#deleteMessage} that the dialog is given, and the delete itself is driven through
 * the {@link PresetsTab#confirmer} seam.
 */
public class PresetsTabTest
{
	private BeamStore store;
	private PreviewService preview;
	private PresetsTab tab;
	private PresetsTabProbe probe;
	/** Stands in for {@code LootAndBeamConfig.animateGrid}; no ConfigManager is wired up in a test. */
	private final boolean[] animateAll = new boolean[1];
	/** Every "Edit", as {@code beamId|orbitId} - the pair the panel is handed, halves and all. */
	private final List<String> edited = new ArrayList<>();
	private final List<StockEffect> built = new ArrayList<>();
	private final int[] newOrbits = new int[1];

	@Before
	public void setUp() throws Exception
	{
		onEdt(() ->
		{
			store = new BeamStore(new Gson(), new EventBus());
			preview = new PreviewService(mock(Client.class), mock(ClientThread.class), mock(BeamManager.class),
				mock(DrawManager.class));
			animateAll[0] = false;
			tab = new PresetsTab(preview, store, new PresetPictures(store), () -> Thumbnails::placeholder,
				built::add, () -> newOrbits[0]++, (beamId, orbitId) -> edited.add(pair(beamId, orbitId)),
				() -> animateAll[0]);
			probe = new PresetsTabProbe(tab);
		});
	}

	@After
	public void tearDown() throws Exception
	{
		onEdt(() -> tab.onHidden());
		preview.stop();
	}

	// ---------------------------------------------------------------- what a beam card says it is

	/** The summary line is the beam in words: every layer that is on, and how many of it when that is more than one. */
	@Test
	public void layerSummaryNamesEveryEnabledLayerAndHowManyOfIt()
	{
		final BeamDefinition d = BeamDefinition.newCustom("Trio");
		d.layers.add(layer(StockEffect.BABY_GREEN_DRAGON, 3, true));
		d.layers.add(layer(StockEffect.LIGHTNING_STRIKE, 1, true));
		d.layers.add(layer(StockEffect.FIRE, 1, true));

		assertEquals("Baby green dragon x3, Lightning strike, Fire", PresetsTab.layerSummary(d));
	}

	/** A hidden layer is not part of the beam, so it is not part of the line either. */
	@Test
	public void layerSummarySkipsHiddenLayers()
	{
		final BeamDefinition d = BeamDefinition.newCustom("Half off");
		d.layers.add(layer(StockEffect.FIRE, 1, false));
		d.layers.add(layer(StockEffect.LIGHTNING_STRIKE, 2, true));
		d.layers.add(layer(StockEffect.CLASSIC, 1, false));

		assertEquals("Lightning strike x2", PresetsTab.layerSummary(d));
	}

	/**
	 * A layer whose effect the catalogue no longer knows keeps its stored name: the beam is still the user's,
	 * and hiding the layer behind "(unknown)" would leave them unable to tell which one to take out.
	 */
	@Test
	public void layerSummaryKeepsAnUnknownEffectsOwnName()
	{
		final BeamDefinition d = BeamDefinition.newCustom("From the future");
		final BeamLayer gone = new BeamLayer("NO_SUCH_EFFECT");
		gone.count = 2;
		d.layers.add(gone);
		d.layers.add(layer(StockEffect.FIRE, 1, true));

		assertEquals("NO_SUCH_EFFECT x2, Fire", PresetsTab.layerSummary(d));
	}

	/** Nothing enabled - a brand-new beam, or one whose every layer is hidden - says so in words. */
	@Test
	public void layerSummaryOfAnEmptyBeam()
	{
		assertEquals(PresetsTab.NO_LAYERS, PresetsTab.layerSummary((BeamDefinition) null));
		assertEquals(PresetsTab.NO_LAYERS, PresetsTab.layerSummary(BeamDefinition.newCustom("Empty")));

		final BeamDefinition off = BeamDefinition.newCustom("All off");
		off.layers.add(layer(StockEffect.FIRE, 1, false));
		assertEquals(PresetsTab.NO_LAYERS, PresetsTab.layerSummary(off));
	}

	// ---------------------------------------------------------------- what an orbit card says it is

	/** Both lanes at once, each named, with what rides it and which way it goes - the G8 line, in that order. */
	@Test
	public void layerSummaryOfAnOrbitNamesBothLanes()
	{
		final StockEffect in = riders().get(0);
		final StockEffect out = riders().get(1);
		final OrbitDefinition orbit = OrbitDefinition.newCustom("Both");
		orbit.ring(0).riders.add(layer(in, 3, true));
		orbit.ring(0).direction = OrbitDefinition.Direction.CLOCKWISE;
		orbit.ring(1).riders.add(layer(out, 4, true));
		orbit.ring(1).direction = OrbitDefinition.Direction.COUNTERCLOCKWISE;

		assertEquals("Orbit 1: " + in.getDisplayName() + " x3 clockwise - Orbit 2: " + out.getDisplayName()
			+ " x4 counter", PresetsTab.layerSummary(orbit));
	}

	/** A lane with nothing on it is left out entirely, so the common one-lane orbit reads as one phrase. */
	@Test
	public void layerSummaryOfAnOrbitLeavesAnEmptyLaneOut()
	{
		final StockEffect e = riders().get(0);

		final OrbitDefinition inner = OrbitDefinition.newCustom("Inner only");
		inner.ring(0).riders.add(layer(e, 1, true));
		assertEquals("Orbit 1: " + e.getDisplayName() + " clockwise", PresetsTab.layerSummary(inner));

		final OrbitDefinition outer = OrbitDefinition.newCustom("Outer only");
		outer.ring(1).riders.add(layer(e, 2, true));
		outer.ring(1).direction = OrbitDefinition.Direction.IDLE;
		assertEquals("Orbit 2: " + e.getDisplayName() + " x2 parked", PresetsTab.layerSummary(outer));
	}

	/** No rider anywhere - a brand-new orbit, or one whose every rider is hidden - says so in words. */
	@Test
	public void layerSummaryOfAnEmptyOrbit()
	{
		assertEquals(PresetsTab.NO_RIDERS, PresetsTab.layerSummary((OrbitDefinition) null));
		assertEquals(PresetsTab.NO_RIDERS, PresetsTab.layerSummary(OrbitDefinition.newCustom("Empty")));

		final OrbitDefinition off = OrbitDefinition.newCustom("All off");
		off.ring(0).riders.add(layer(riders().get(0), 3, false));
		assertEquals(PresetsTab.NO_RIDERS, PresetsTab.layerSummary(off));
	}

	/** Idle is "parked" and not a stop: the riders keep their places, so the word says a placement. */
	@Test
	public void aParkedLaneSaysSoAndACounterLaneIsNotSpeltOut()
	{
		assertEquals("clockwise", PresetsTab.directionWord(OrbitDefinition.Direction.CLOCKWISE));
		assertEquals("parked", PresetsTab.directionWord(OrbitDefinition.Direction.IDLE));
		assertEquals("counter", PresetsTab.directionWord(OrbitDefinition.Direction.COUNTERCLOCKWISE));
		assertEquals("a hand-written file with no direction reads as the model's own default",
			"clockwise", PresetsTab.directionWord(null));
	}

	/** The card of a saved orbit carries that same line, read off the store's own normalized copy. */
	@Test
	public void aSavedOrbitCardShowsItsLanes() throws Exception
	{
		final StockEffect e = riders().get(0);
		final OrbitDefinition orbit = OrbitDefinition.newCustom("Trio");
		orbit.ring(0).riders.add(layer(e, 3, true));
		onEdt(() ->
		{
			store.saveCustomOrbit(orbit);
			tab.refresh();

			assertEquals("Orbit 1: " + e.getDisplayName() + " x3 clockwise", probe.cardSummary(orbit.id));
			assertTrue("a saved orbit is the orbit half of a drop", probe.isOrbitCard(orbit.id));
		});
	}

	// ---------------------------------------------------------------- the three sections

	/** Saved beams, then saved orbits, then the catalogue under one sub-label per kind. */
	@Test
	public void savedBeamsThenSavedOrbitsThenTheCatalogue() throws Exception
	{
		Assume.assumeTrue("the catalogue must have something verified in it", !StockEffect.verifiedOnly().isEmpty());
		final OrbitDefinition orbit = orbit("Whirl", riders().get(0));
		onEdt(() ->
		{
			store.saveCustomBeam(named("Zephyr", StockEffect.FIRE));
			store.saveCustomBeam(named("Amber", StockEffect.CLASSIC));
			store.saveCustomOrbit(orbit);
			tab.refresh();

			final List<String> labels = probe.sectionLabels();
			assertEquals(PresetsTab.SAVED_BEAMS, labels.get(0));
			final int orbits = labels.indexOf(PresetsTab.SAVED_ORBITS);
			final int catalogue = labels.indexOf(PresetsTab.CATALOGUE);
			assertTrue("the orbits come after the beams", orbits > 0);
			assertTrue("and the catalogue after both", catalogue > orbits);

			final List<String> kinds = new ArrayList<>();
			for (EffectKind k : EffectKind.values())
			{
				if (verifiedCount(k) > 0)
				{
					kinds.add(k.getLabel());
				}
			}
			assertEquals("one sub-label per kind that has a verified effect, in catalogue order",
				kinds, labels.subList(catalogue + 1, labels.size()));

			assertEquals("the two libraries lead, each sorted by name",
				Arrays.asList("Amber", "Zephyr", "Whirl"), probe.cardNames().subList(0, 3));
			assertEquals("one card per saved beam, saved orbit and verified effect",
				3 + StockEffect.verifiedOnly().size(), probe.cardNames().size());
		});
	}

	/** With nothing saved both sections still stand, and each says where its own half comes from. */
	@Test
	public void emptyLibrariesSayWhereToGetOne() throws Exception
	{
		onEdt(() ->
		{
			assertEquals(Arrays.asList(PresetsTab.SAVED_BEAMS, PresetsTab.NO_SAVED_BEAMS,
					PresetsTab.SAVED_ORBITS, PresetsTab.NO_SAVED_ORBITS, PresetsTab.CATALOGUE),
				probe.sectionLabels().subList(0, 5));

			final List<String> keys = new ArrayList<>();
			for (EffectKind k : EffectKind.values())
			{
				for (StockEffect e : StockEffect.ofKind(k))
				{
					if (e.isVerified())
					{
						keys.add(e.name());
					}
				}
			}
			assertEquals("with nothing saved, every card is a catalogue entry", keys, probe.cardKeys());
		});
	}

	/**
	 * The catalogue is split down the same line the save files are: an entry that rides is the ORBIT half and
	 * everything else - a beam, a spell effect, a pet too small to shrink - is the BEAM half.
	 */
	@Test
	public void aCatalogueEntryThatRidesIsAnOrbitCard() throws Exception
	{
		final StockEffect rider = riders().get(0);
		final StockEffect centre = firstVerified(false);
		Assume.assumeNotNull(centre);
		onEdt(() ->
		{
			assertTrue(rider.getDisplayName() + " rides", probe.isOrbitCard(rider.name()));
			assertFalse(centre.getDisplayName() + " stands in the middle", probe.isOrbitCard(centre.name()));
			assertTrue("and its card says which half it is",
				probe.cardSummary(rider.name()).endsWith(PresetsTab.ORBIT_HINT));
			assertFalse(probe.cardSummary(centre.name()).endsWith(PresetsTab.ORBIT_HINT));
		});
	}

	// ---------------------------------------------------------------- the width rule

	/** No row of this tab may be wider than the sidebar column, because the panel never scrolls sideways. */
	@Test
	public void everyRowFitsTheSidebarColumn() throws Exception
	{
		// The longest names anything can be given, to prove the truncation and not the test data.
		final OrbitDefinition orbit = orbit("An orbit with a preposterously long name that no column could hold",
			riders().get(0));
		onEdt(() ->
		{
			store.saveCustomBeam(named("A beam with a preposterously long name that no column could hold",
				StockEffect.FIRE));
			store.saveCustomOrbit(orbit);
			tab.refresh();

			assertTrue("a row is wider than the column: " + probe.widestRow(),
				probe.widestRow() <= PreviewService.IMAGE_WIDTH);
			assertEquals("a button cannot draw its own label", "", probe.buttonOverflow());
		});
	}

	// ---------------------------------------------------------------- the moving pictures

	/** One timer for the tab, and it only ever runs while the tab is on screen and something wants frames. */
	@Test
	public void theFrameTimerOnlyRunsWhileTheTabIsOnScreen() throws Exception
	{
		Assume.assumeTrue(!StockEffect.verifiedOnly().isEmpty());
		final String key = StockEffect.verifiedOnly().get(0).name();
		onEdt(() ->
		{
			assertFalse("nothing ticks before the tab is shown", probe.animating());

			tab.onShown();
			assertFalse("a shown tab with no card under the mouse still has nothing to play", probe.animating());

			probe.hover(key);
			assertTrue("the card under the mouse plays", probe.animating());

			tab.onHidden();
			assertFalse("a hidden tab never ticks", probe.animating());

			animateAll[0] = true;
			tab.animateChanged();
			assertFalse("not even with Animate all on", probe.animating());

			tab.onShown();
			assertTrue("Animate all plays every card while the tab is up", probe.animating());

			tab.onHidden();
			assertFalse(probe.animating());
		});
	}

	/**
	 * A store change replaces every saved card, so a hover that belonged to one of them is dropped with it -
	 * otherwise the timer would keep ticking for a card that is no longer on the screen.
	 */
	@Test
	public void aRefreshThatTakesTheHoveredCardAwayStopsTheFrames() throws Exception
	{
		final OrbitDefinition orbit = orbit("Doomed", riders().get(0));
		onEdt(() ->
		{
			store.saveCustomOrbit(orbit);
			tab.refresh();
			tab.onShown();
			probe.hover(orbit.id);
			assertTrue(probe.animating());

			store.deleteCustomOrbit(orbit.id);
			tab.refresh();

			assertFalse("the card the mouse was on is gone", probe.cardKeys().contains(orbit.id));
			assertFalse("so nothing is playing any more", probe.animating());
		});
	}

	/** A frame swap only ever changes the picture on a label pinned to 64 px, so nothing re-lays-out as it plays. */
	@Test
	public void aFrameTickNeverChangesACardsPictureSize() throws Exception
	{
		Assume.assumeTrue(!StockEffect.verifiedOnly().isEmpty());
		final String key = StockEffect.verifiedOnly().get(0).name();
		onEdt(() ->
		{
			tab.onShown();
			probe.hover(key);
			probe.tickFrames();
			probe.tickFrames();

			final BufferedImage picture = probe.cardPicture(key);
			assertNotNull(picture);
			assertEquals(Thumbnails.STRIP_FRAME, picture.getWidth());
			assertEquals(Thumbnails.STRIP_FRAME, picture.getHeight());
		});
	}

	// ---------------------------------------------------------------- pictures

	/**
	 * Something the Build tab never photographed (saved while logged out, or saved before this plugin captured
	 * anything) still shows what it is made of: the composite of its layers' thumbnails. An orbit composites
	 * its riders, which is the same flat list the registry hands the renderer.
	 */
	@Test
	public void aSavedHalfWithNoCapturedPictureFallsBackToTheComposite() throws Exception
	{
		final BeamDefinition beam = named("Never photographed", StockEffect.FIRE);
		final OrbitDefinition orbit = orbit("Never photographed either", riders().get(0));
		onEdt(() ->
		{
			store.saveCustomBeam(beam);
			store.saveCustomOrbit(orbit);
			tab.refresh();

			assertTrue("the beam card is the composite of its own layers", samePixels(
				Thumbnails.composite(beam, Thumbnails::placeholder, Thumbnails.STRIP_FRAME, Thumbnails.STRIP_FRAME),
				probe.cardPicture(beam.id)));
			assertTrue("the orbit card is the composite of its riders", samePixels(
				Thumbnails.composite(PresetsTab.asDefinition(store.getCustomOrbit(orbit.id)), Thumbnails::placeholder,
					Thumbnails.STRIP_FRAME, Thumbnails.STRIP_FRAME),
				probe.cardPicture(orbit.id)));
		});
	}

	/** With nothing to composite the card gets the plain swatch: "No enabled layers" across 64 px says less. */
	@Test
	public void aSavedBeamWithNothingEnabledGetsThePlaceholder() throws Exception
	{
		final BeamDefinition def = BeamDefinition.newCustom("Nothing on");
		def.layers.add(layer(StockEffect.FIRE, 1, false));
		onEdt(() ->
		{
			store.saveCustomBeam(def);
			tab.refresh();

			assertEquals(PresetsTab.NO_LAYERS, probe.cardSummary(def.id));
			assertTrue("the plain swatch, not the composite's error text", samePixels(
				Thumbnails.placeholder(null, Thumbnails.STRIP_FRAME), probe.cardPicture(def.id)));
		});
	}

	// ---------------------------------------------------------------- the actions

	/** The two doors at the top: one opens the Build tab on a new beam, the other on a new orbit. */
	@Test
	public void theTwoNewButtonsOpenTheTwoHalves() throws Exception
	{
		onEdt(() ->
		{
			probe.pressNewBeam();
			assertEquals(PresetsTab.NEW_BEAM + " opens the Build tab on an empty beam", 1, built.size());
			assertNull("with no effect seeded", built.get(0));
			assertEquals("and it is not the orbit door", 0, newOrbits[0]);

			probe.pressNewOrbit();
			assertEquals(PresetsTab.NEW_ORBIT + " opens the Build tab on an empty orbit", 1, newOrbits[0]);
			assertEquals("without seeding a beam", 1, built.size());
		});
	}

	/**
	 * No card assigns anything any more (F19, proposal addendum M3). The typed-item-name "Use for item" door is
	 * gone from every card - saved and catalogue, beam and orbit - and what is left is one button and the
	 * {@code ...} menu: an item is given both halves at once from a bench that is bound to it, where the player
	 * already is when they are thinking about that item.
	 */
	@Test
	public void noCardHasTheTypedNameDoorAnyMore() throws Exception
	{
		final StockEffect rider = riders().get(0);
		final StockEffect centre = firstVerified(false);
		Assume.assumeNotNull(centre);
		final BeamDefinition beam = named("Mine", StockEffect.FIRE);
		final OrbitDefinition orbit = orbit("My orbit", rider);
		onEdt(() ->
		{
			store.saveCustomBeam(beam);
			store.saveCustomOrbit(orbit);
			tab.refresh();

			assertTrue("no card offers \"Use for item\": " + buttonLabels(),
				buttonLabels().stream().noneMatch(l -> l.toLowerCase(Locale.ROOT).contains("use for")));
			for (String key : Arrays.asList(beam.id, orbit.id, centre.name(), rider.name()))
			{
				assertEquals("one action button per card, and the ... menu", Arrays.asList(probe.actionText(key),
					"..."), cardButtons(key));
			}
			assertEquals("a button cannot draw its own label", "", probe.buttonOverflow());
		});
	}

	/**
	 * "Edit" opens the saved half in the Build tab; "Build on this" starts a new one from a catalogue entry.
	 *
	 * <p>Which half each door is about is the pair, or the effect, this tab hands the panel - a beam id, an
	 * orbit id, or the entry itself - and the panel turns that into the thing the Build tab lights (H11): a
	 * rider on Orbit 1, a centre piece on Beam. Both catalogue kinds go through the SAME door, so a centre
	 * piece is never mistaken for a "+ New orbit".
	 */
	@Test
	public void theSecondButtonEditsWhatIsSavedAndBuildsOnWhatIsNot() throws Exception
	{
		final StockEffect rider = riders().get(0);
		final StockEffect centre = firstVerified(false);
		Assume.assumeNotNull(centre);
		final BeamDefinition beam = named("Mine", StockEffect.FIRE);
		final OrbitDefinition orbit = orbit("My orbit", rider);
		onEdt(() ->
		{
			store.saveCustomBeam(beam);
			store.saveCustomOrbit(orbit);
			tab.refresh();

			assertEquals("Edit", probe.actionText(beam.id));
			assertEquals("Edit", probe.actionText(orbit.id));
			assertEquals("Build on this", probe.actionText(rider.name()));
			assertEquals("Build on this", probe.actionText(centre.name()));

			probe.press(beam.id);
			probe.press(orbit.id);
			assertEquals(Arrays.asList(pair(beam.id, null), pair(null, orbit.id)), edited);

			probe.press(rider.name());
			probe.press(centre.name());
			assertEquals("a catalogue entry seeds a new one instead", Arrays.asList(rider, centre), built);
			assertEquals("and never through the empty-orbit door", 0, newOrbits[0]);
		});
	}

	/** Only something saved can be deleted - the catalogue IS the catalogue - and everything can be stood in the world. */
	@Test
	public void onlyASavedHalfOffersDelete() throws Exception
	{
		final StockEffect rider = riders().get(0);
		final BeamDefinition beam = named("Mine", StockEffect.FIRE);
		final OrbitDefinition orbit = orbit("My orbit", rider);
		onEdt(() ->
		{
			store.saveCustomBeam(beam);
			store.saveCustomOrbit(orbit);
			tab.refresh();

			assertEquals(Arrays.asList(PresetsTab.PREVIEW_ITEM), probe.menuItems(rider.name()));
			assertEquals(Arrays.asList(PresetsTab.PREVIEW_ITEM, PresetsTab.DELETE_ITEM), probe.menuItems(beam.id));
			assertEquals(Arrays.asList(PresetsTab.PREVIEW_ITEM, PresetsTab.DELETE_ITEM), probe.menuItems(orbit.id));

			assertEquals(PresetsTab.IDLE_STATUS, probe.statusText());
			probe.pressMenu(orbit.id, PresetsTab.PREVIEW_ITEM);
			assertEquals("Standing My orbit in front of you...", probe.statusText());
		});
	}

	/**
	 * The delete dialog says how many items wear the half and what they keep (F9; the store's own rule:
	 * {@code BeamStore.deleteCustomBeam} / {@code deleteCustomOrbit} keep the OTHER half, and only an item left
	 * with neither loses its effect) - and with nobody wearing it, the question alone. Rewritten from the
	 * two-argument form, which named no count, when the count went into the line.
	 */
	@Test
	public void theDeleteDialogCountsTheItemsAndSaysWhatTheyKeep()
	{
		assertEquals("Delete 'Gold'?", PresetsTab.deleteMessage("Gold", false, 0));
		assertEquals("Delete 'Gold'? 1 item uses it - it keeps its orbit.", PresetsTab.deleteMessage("Gold", false, 1));
		assertEquals("Delete 'Gold'? 4 items use it - they keep their orbit.", PresetsTab.deleteMessage("Gold", false, 4));
		assertEquals("Delete 'Trio'?", PresetsTab.deleteMessage("Trio", true, 0));
		assertEquals("Delete 'Trio'? 1 item uses it - it keeps its beam.", PresetsTab.deleteMessage("Trio", true, 1));
		assertEquals("Delete 'Trio'? 4 items use it - they keep their beam.", PresetsTab.deleteMessage("Trio", true, 4));
		assertEquals("Delete beam", PresetsTab.DELETE_BEAM_TITLE);
		assertEquals("Delete orbit", PresetsTab.DELETE_ORBIT_TITLE);
	}

	/**
	 * Delete asks with the count of the items wearing the half, then offers a ten-second Undo on the status line
	 * (F9): Undo writes the definition back under its own id and gives it back to every item that wore it - each
	 * keeping the other half it has - an item left with neither half included. A No writes nothing.
	 */
	@Test
	public void deleteAsksWithTheCountAndUndoRestoresTheHalfAndItsItems() throws Exception
	{
		final StockEffect rider = riders().get(0);
		final BeamDefinition beam = named("Gold", StockEffect.FIRE);
		final OrbitDefinition orbit = orbit("Trio", rider);
		final List<String> asked = new ArrayList<>();
		final boolean[] yes = {false};
		onEdt(() ->
		{
			store.saveCustomBeam(beam);
			store.saveCustomOrbit(orbit);
			store.assign(536, "Dragon bones", beam.id, orbit.id);
			store.assign(995, "Coins", beam.id, null);
			store.assign(4151, "Abyssal whip", null, orbit.id);
			store.setPriority(536, true);
			store.setPriority(995, true);
			tab.refresh();
			tab.onShown();
			probe.confirmer((message, title) ->
			{
				asked.add(title + ": " + message);
				return yes[0];
			});

			probe.pressMenu(beam.id, PresetsTab.DELETE_ITEM);
			assertEquals(Collections.singletonList(PresetsTab.DELETE_BEAM_TITLE
				+ ": Delete 'Gold'? 2 items use it - they keep their orbit."), asked);
			assertNotNull("No: nothing happened", store.getCustomBeam(beam.id));
			assertFalse(probe.undoOffered());

			yes[0] = true;
			probe.pressMenu(beam.id, PresetsTab.DELETE_ITEM);
			assertNull("Yes: gone", store.getCustomBeam(beam.id));
			assertNull("the bones keep their orbit", store.getAssignment(536).beamId);
			assertEquals(orbit.id, store.getAssignment(536).orbitId);
			assertNull("the coins had nothing else and are no assignment at all", store.getAssignment(995));
			assertTrue("the Undo is offered", probe.undoOffered());
			assertEquals("Deleted beam 'Gold'.", probe.statusText());
			assertTrue("the row keeps the column: " + probe.statusRowWidth(),
				probe.statusRowWidth() <= PreviewService.IMAGE_WIDTH);
			assertTrue(probe.widestRow() <= PreviewService.IMAGE_WIDTH);

			tab.onPreviewStatus("Standing something in front of you...");
			assertEquals("the offer outranks the preview's lines", "Deleted beam 'Gold'.", probe.statusText());

			probe.pressUndo();
			assertFalse(probe.undoOffered());
			assertNotNull("the beam is back under its own id", store.getCustomBeam(beam.id));
			assertEquals("Gold", store.getCustomBeam(beam.id).name);
			assertEquals(beam.id, store.getAssignment(536).beamId);
			assertEquals("and the bones kept their orbit throughout", orbit.id, store.getAssignment(536).orbitId);
			assertNotNull("the coins are an assignment again", store.getAssignment(995));
			assertEquals(beam.id, store.getAssignment(995).beamId);
			assertEquals("Coins", store.getAssignment(995).itemName);
			assertTrue("with its priority mark", store.getAssignment(995).isPriority());
			assertTrue(store.getAssignment(536).isPriority());
			assertEquals("Put back beam 'Gold' and its 2 items.", probe.statusText());

			// The orbit the same way; letting the offer lapse keeps the delete and paints the line behind it.
			probe.pressMenu(orbit.id, PresetsTab.DELETE_ITEM);
			assertEquals(PresetsTab.DELETE_ORBIT_TITLE + ": Delete 'Trio'? 2 items use it - they keep their beam.",
				asked.get(asked.size() - 1));
			assertNull(store.getCustomOrbit(orbit.id));
			assertEquals("the whip keeps nothing: it had only the orbit", null, store.getAssignment(4151));
			assertEquals(beam.id, store.getAssignment(536).beamId);
			assertTrue(probe.undoOffered());
			tab.onPreviewStatus("Standing something in front of you...");
			probe.expireUndoNow();
			assertFalse(probe.undoOffered());
			assertNull("lapsed: the delete stands", store.getCustomOrbit(orbit.id));
			assertEquals("Standing something in front of you...", probe.statusText());
		});
	}

	/** The Undo's tooltip says the one thing that does not come back with it: the pictures, until the next Save. */
	@Test
	public void theUndoTipSaysThePicturesComeBackOnTheNextSave()
	{
		assertTrue(PresetsTab.UNDO_TIP, PresetsTab.UNDO_TIP.contains("pictures come back on the next Save"));
		assertEquals(10_000, PresetsTab.UNDO_MS);
	}

	// ---------------------------------------------------------------- helpers

	/** Every button on the tab, in tree order, by the label it draws. */
	private List<String> buttonLabels()
	{
		final List<String> out = new ArrayList<>();
		collectButtons(tab, out);
		return out;
	}

	private static void collectButtons(Component c, List<String> out)
	{
		if (c instanceof AbstractButton)
		{
			out.add(((AbstractButton) c).getText());
		}
		if (c instanceof Container)
		{
			for (Component child : ((Container) c).getComponents())
			{
				collectButtons(child, out);
			}
		}
	}

	/** The buttons on one card's second line, left to right ({@link PresetsTabProbe#cardButtons}). */
	private List<String> cardButtons(String key)
	{
		return probe.cardButtons(key);
	}

	/** {@code beamId|orbitId}, the pair a card hands the panel, with a null half written out. */
	private static String pair(@Nullable String beamId, @Nullable String orbitId)
	{
		return beamId + "|" + orbitId;
	}

	private static BeamLayer layer(StockEffect effect, int count, boolean enabled)
	{
		final BeamLayer l = new BeamLayer(effect.name());
		l.count = count;
		l.enabled = enabled;
		return l;
	}

	private static BeamDefinition named(String name, StockEffect effect)
	{
		final BeamDefinition d = BeamDefinition.newCustom(name);
		d.layers.add(new BeamLayer(effect.name()));
		return d;
	}

	private static OrbitDefinition orbit(String name, StockEffect rider)
	{
		final OrbitDefinition o = OrbitDefinition.newCustom(name);
		o.ring(0).riders.add(layer(rider, 3, true));
		return o;
	}

	/**
	 * Two verified rider effects, whatever the catalogue holds today - the test names no pet of its own, so a
	 * demotion in the catalogue skips it rather than failing it.
	 */
	private static List<StockEffect> riders()
	{
		final List<StockEffect> out = new ArrayList<>();
		for (StockEffect e : StockEffect.verifiedOnly())
		{
			if (e.isRiderEffect())
			{
				out.add(e);
			}
		}
		Assume.assumeTrue("the catalogue must have two verified riders in it", out.size() >= 2);
		return out;
	}

	/** The first verified effect on the rider side of the partition, or the first on the centre side. */
	@Nullable
	private static StockEffect firstVerified(boolean rider)
	{
		for (StockEffect e : StockEffect.verifiedOnly())
		{
			if (e.isRiderEffect() == rider)
			{
				return e;
			}
		}
		return null;
	}

	private static int verifiedCount(EffectKind kind)
	{
		int n = 0;
		for (StockEffect e : StockEffect.ofKind(kind))
		{
			if (e.isVerified())
			{
				n++;
			}
		}
		return n;
	}

	private static boolean samePixels(BufferedImage expected, BufferedImage actual)
	{
		if (actual == null || expected.getWidth() != actual.getWidth() || expected.getHeight() != actual.getHeight())
		{
			return false;
		}
		for (int y = 0; y < expected.getHeight(); y++)
		{
			for (int x = 0; x < expected.getWidth(); x++)
			{
				if (expected.getRGB(x, y) != actual.getRGB(x, y))
				{
					return false;
				}
			}
		}
		return true;
	}

	/** Runs the body on the EDT (where the tab lives) and re-throws whatever it failed with. */
	private static void onEdt(Runnable body) throws Exception
	{
		final AtomicReference<Throwable> failure = new AtomicReference<>();
		SwingUtilities.invokeAndWait(() ->
		{
			try
			{
				body.run();
			}
			catch (Throwable t)
			{
				failure.set(t);
			}
		});
		final Throwable t = failure.get();
		if (t instanceof Error)
		{
			throw (Error) t;
		}
		if (t instanceof Exception)
		{
			throw (Exception) t;
		}
		if (t != null)
		{
			throw new RuntimeException(t);
		}
	}
}
