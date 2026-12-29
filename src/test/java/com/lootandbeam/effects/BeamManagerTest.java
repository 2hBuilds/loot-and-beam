package com.lootandbeam.effects;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.lootandbeam.model.BeamDefinition;
import com.lootandbeam.model.BeamLayer;
import com.lootandbeam.model.EffectRecipe;
import com.lootandbeam.ui.WorkbenchTiles;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Collections;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import net.runelite.api.CollisionData;
import net.runelite.api.CollisionDataFlag;
import net.runelite.api.IndexDataBase;
import net.runelite.api.ItemComposition;
import net.runelite.api.Player;
import net.runelite.api.RuneLiteObjectController;
import net.runelite.api.Tile;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import org.junit.Test;

/**
 * {@link BeamManager}: (tile, item) keying, the shared pool, replacement, apply, exits, world-view drops, and the three workbench preview
 * slots — including the tile choice fed from a (stubbed) live camera and collision map, so the glue around
 * {@code Perspective.localToCanvas} runs for real.
 */
public class BeamManagerTest
{
	/** Camera pitch in JAU14 ({@code Client.getCameraPitch}): 2048 = an eighth of a turn = 45 degrees down. */
	private static final int PITCH_45 = 2048;
	/** Camera yaw in JAU14: 0 looks north; 8192 (half a turn) looks south. */
	private static final int YAW_NORTH = 0;
	private static final int YAW_SOUTH = 8192;

	private final MockScene scene = new MockScene();
	private final WorldView wv0 = scene.addWorldView(0, -100);
	private final WorldView wv7 = scene.addWorldView(7, 50);
	private final Map<String, EffectRecipe> catalogue = new HashMap<>();
	private final BeamManager manager = new BeamManager(scene.client, scene.clientThread, scene.itemManager, catalogue::get);
	private final BeamDefinition def = BeamDefinition.stock("BEAM", "Beam");
	private final BeamDefinition fade = BeamDefinition.stock("FADE", "Fade");
	private final BeamDefinition flash = BeamDefinition.stock("FLASH", "Flash");
	private final BeamDefinition streaming = BeamDefinition.stock("STREAMING", "Streaming");

	public BeamManagerTest()
	{
		catalogue.put("BEAM", EffectRecipe.model(1).build());
		catalogue.put("ITEM", EffectRecipe.droppedItem().build());
		catalogue.put("FADE", EffectRecipe.model(3).exit(10606).build());
		catalogue.put("FLASH", EffectRecipe.model(5).animation(9260).loop(false).build());
		// Model 6 is deliberately never stubbed: loadModelData(6) returns null for good, so this one never places.
		catalogue.put("STREAMING", EffectRecipe.model(6).build());
		scene.stubModel(1, 1);
		scene.stubModel(3, 3);
		scene.stubModel(4, 4);
	}

	/** A tile whose local location is deliberately off-centre, to prove the beam snaps to the centre. */
	private static Tile tile(int sx, int sy, int worldView)
	{
		final Tile t = mock(Tile.class);
		when(t.getWorldLocation()).thenReturn(new WorldPoint(3000 + sx + worldView * 1000, 3000 + sy, 0));
		when(t.getLocalLocation()).thenReturn(new LocalPoint(sx * 128 + 64 + 7, sy * 128 + 64 - 3, worldView));
		when(t.getPlane()).thenReturn(0);
		return t;
	}

	/** {@link #tile} on another plane; its world point differs, so it is a beam of its own on the tile map. */
	private static Tile tileOnPlane(int sx, int sy, int worldView, int plane)
	{
		final Tile t = mock(Tile.class);
		when(t.getWorldLocation()).thenReturn(new WorldPoint(3000 + sx + worldView * 1000, 3000 + sy, plane));
		when(t.getLocalLocation()).thenReturn(new LocalPoint(sx * 128 + 64, sy * 128 + 64, worldView));
		when(t.getPlane()).thenReturn(plane);
		return t;
	}

	private RuneLiteObjectController only()
	{
		assertEquals(1, scene.registered.size());
		return scene.registered.iterator().next();
	}

	@Test
	public void showPlacesOneBeamAtTheTileCentre()
	{
		final Tile t = tile(10, 20, 0);
		manager.show(t, 995, def);
		assertEquals(1, manager.activeCount());
		assertTrue(manager.hasBeam(t.getWorldLocation(), 995));
		final RuneLiteObjectController c = only();
		assertEquals(10 * 128 + 64, c.getX());
		assertEquals(20 * 128 + 64, c.getY());
		assertEquals(0, c.getWorldView());
		assertEquals(-100, c.getZ());
	}

	@Test
	public void showForTheSameItemReplacesItsBeam()
	{
		final Tile t = tile(10, 20, 0);
		manager.show(t, 995, def);
		final RuneLiteObjectController first = only();
		manager.show(t, 995, def);
		final RuneLiteObjectController second = only();
		assertNotSame(first, second);
		assertEquals(1, manager.activeCount());
	}

	@Test
	public void emptyDefinitionJustRemovesWhatWasThere()
	{
		final Tile t = tile(10, 20, 0);
		manager.show(t, 995, def);
		manager.show(t, 995, new BeamDefinition());
		assertEquals(0, manager.activeCount());
		assertTrue(scene.registered.isEmpty());
		manager.show(t, 995, null);
		assertEquals(0, manager.activeCount());
	}

	@Test
	public void removeByTileAndItem()
	{
		final Tile t = tile(10, 20, 0);
		manager.show(t, 995, def);
		assertTrue(manager.removeWithExit(t.getWorldLocation(), 995));
		assertFalse(manager.removeWithExit(t.getWorldLocation(), 995));
		assertEquals(0, manager.activeCount());
		assertTrue(scene.registered.isEmpty());
	}

	@Test
	public void dropWorldViewDeactivatesThenForgetsOnlyThatView()
	{
		manager.show(tile(1, 1, 0), 995, def);
		manager.show(tile(2, 2, 0), 995, def);
		manager.show(tile(3, 3, 7), 995, def);
		assertEquals(3, scene.registered.size());
		manager.dropWorldView(7);
		assertEquals(2, manager.activeCount());
		assertEquals("the unloaded view's object was unregistered, not just forgotten", 2, scene.registered.size());
		for (RuneLiteObjectController c : scene.registered)
		{
			assertEquals(0, c.getWorldView());
		}
	}

	@Test
	public void showInAnUnknownWorldViewDoesNothing()
	{
		manager.show(tile(1, 1, 42), 995, def);
		assertEquals(0, manager.activeCount());
		assertTrue(scene.registered.isEmpty());
	}

	// ---------------------------------------------------------------- several items on one tile

	/** A definition of {@code objects} single-copy layers. */
	private static BeamDefinition stack(int objects)
	{
		final BeamDefinition d = BeamDefinition.newCustom("stack");
		for (int i = 0; i < objects; i++)
		{
			d.layers.add(new BeamLayer("BEAM"));
		}
		return d;
	}

	@Test
	public void everyItemOfOneTileStandsOnItsCentre()
	{
		final Tile t = tile(10, 20, 0);
		for (int id = 0; id < 11; id++)
		{
			manager.show(t, id, def);
		}
		assertEquals(11, scene.registered.size());
		for (RuneLiteObjectController c : scene.registered)
		{
			assertEquals(10 * 128 + 64, c.getX());
			assertEquals(20 * 128 + 64, c.getY());
		}
		assertEquals(11, manager.activeCount());
		assertEquals(11, manager.objectsOn(t.getWorldLocation()));
	}

	@Test
	public void thePoolOfOneTileIsSharedAndOtherTilesHaveTheirOwn()
	{
		final Tile t = tile(10, 20, 0);
		final WorldPoint wp = t.getWorldLocation();
		manager.show(t, 1, stack(45));
		manager.show(t, 2, stack(45));
		manager.show(t, 3, stack(1));
		assertEquals(60, manager.objectsOn(wp));
		assertEquals(60, scene.registered.size());
		assertFalse("no room left: not placed", manager.hasBeam(wp, 3));
		assertEquals(2, manager.activeCount());

		manager.show(tile(11, 20, 0), 3, stack(45));
		assertEquals(105, scene.registered.size());

		assertTrue(manager.removeWithExit(wp, 1));
		manager.show(t, 3, stack(1));
		assertTrue(manager.hasBeam(wp, 3));
	}

	// ---------------------------------------------------------------- apply

	private static BeamManager.Showing showing(Tile t, int id, BeamDefinition d, int objects, boolean small, boolean quiet)
	{
		return new BeamManager.Showing(t, id, d, new DropLayout.Share(objects, small, quiet));
	}

	private static BeamManager.Showing full(Tile t, int id, BeamDefinition d, int objects)
	{
		return showing(t, id, d, objects, false, false);
	}

	private List<RuneLiteObjectController> objects()
	{
		return new ArrayList<>(scene.registered);
	}

	@Test
	public void wantedIsWhatTheBeamRegistersWithATileToItself()
	{
		assertEquals(5, manager.wantedObjects(stack(5)));
		assertEquals(60, manager.wantedObjects(stack(75)));
		assertEquals(0, manager.wantedObjects(BeamDefinition.stock("NOPE", "Nope")));
	}

	@Test
	public void applyLeavesAnUnchangedBeamAloneAndRebuildsAChangedOne()
	{
		final Tile t = tile(10, 20, 0);
		manager.apply(Arrays.asList(full(t, 1, stack(3), 3), full(t, 2, stack(2), 2)));
		final List<RuneLiteObjectController> first = objects();
		assertEquals(5, first.size());

		manager.apply(Arrays.asList(full(t, 1, stack(3), 3), full(t, 2, stack(2), 2)));
		assertEquals(first, objects());

		manager.apply(Arrays.asList(full(t, 1, stack(3), 3), full(t, 2, stack(2), 1)));
		assertEquals(4, scene.registered.size());
		assertTrue("item 1 is the same objects", scene.registered.containsAll(first.subList(0, 3)));
		assertFalse(scene.registered.contains(first.get(3)));

		final BeamDefinition other = stack(3);
		other.layers.get(0).heightOffset = 10;
		manager.apply(Arrays.asList(full(t, 1, other, 3), full(t, 2, stack(2), 1)));
		assertEquals(4, scene.registered.size());
		assertFalse("changed layers: rebuilt", scene.registered.contains(first.get(0)));
	}

	@Test
	public void applyRemovesWhatIsMissingOrHasNoObjectsAndLeavesThePreview()
	{
		player(50 * 128 + 64, 50 * 128 + 64, wv0);
		manager.showPreview(def);
		final Tile t = tile(10, 20, 0);
		manager.apply(Arrays.asList(full(t, 1, def, 1), full(t, 2, def, 1)));
		assertEquals(3, manager.activeCount());
		manager.apply(Collections.singletonList(full(t, 2, def, 0)));
		assertEquals(1, manager.activeCount());
		assertTrue(manager.hasPreview());
	}

	@Test
	public void aSmallBeamIsOneLayerOnTheCentreAtHalfSizeWhenQuiet()
	{
		final BeamDefinition d = BeamDefinition.newCustom("pets");
		final BeamLayer unknown = new BeamLayer("NOPE");
		final BeamLayer rider = new BeamLayer("BEAM");
		rider.orbitRadius = 128;
		rider.orbitSpeed = 8;
		rider.count = 5;
		d.layers.add(unknown);
		d.layers.add(rider);
		final Tile t = tile(10, 20, 0);
		manager.apply(Collections.singletonList(showing(t, 1, d, 1, true, false)));
		final RuneLiteObjectController c = only();
		assertEquals("no orbit: it stands on the centre", 10 * 128 + 64, c.getX());
		assertEquals(20 * 128 + 64, c.getY());
		manager.apply(Collections.singletonList(showing(t, 1, d, 1, true, true)));
		assertNotSame("quieted: rebuilt at half size", c, only());
		assertEquals("the item's own definition is not touched", 5, rider.count);
	}

	@Test
	public void furtherBeamsOfATileStartTheirOrbitAhead()
	{
		final BeamDefinition d = BeamDefinition.newCustom("ring");
		final BeamLayer rider = new BeamLayer("BEAM");
		rider.orbitRadius = 128;
		rider.orbitSpeed = 8;
		d.layers.add(rider);
		final Tile t = tile(10, 20, 0);
		manager.show(t, 1, d);
		manager.show(t, 2, d);
		manager.show(tile(30, 20, 0), 3, d);
		final List<RuneLiteObjectController> c = objects();
		assertTrue("same ring, same tick, different spots",
			c.get(0).getX() != c.get(1).getX() || c.get(0).getY() != c.get(1).getY());
		assertEquals("the first beam of another tile starts level", c.get(0).getY(), c.get(2).getY());
	}

	@Test
	public void exitsDoNotPileUpWithoutBound()
	{
		scene.stubAnimation(10606, 5);
		for (int i = 0; i < BeamManager.MAX_EXITING + 3; i++)
		{
			final Tile t = tile(i, 0, 0);
			manager.show(t, 995, fade);
			assertTrue(manager.removeWithExit(t.getWorldLocation(), 995));
		}
		assertEquals(BeamManager.MAX_EXITING, manager.activeCount());
		assertEquals(BeamManager.MAX_EXITING, scene.registered.size());
	}

	// ---------------------------------------------------------------- the single-definition preview

	@Test
	public void previewStandsOnTheTileInFrontOfThePlayerNotOnThePlayer()
	{
		// Player at scene (50, 50), off its tile centre. The camera is south of the player looking north, so of
		// the four tiles two steps out the southern one (50, 48) is lowest on screen and becomes the centre.
		player(50 * 128 + 100, 50 * 128 + 20, wv0);
		manager.showPreview(def);
		assertTrue(manager.hasPreview());
		assertEquals(1, manager.activeCount());
		final RuneLiteObjectController c = only();
		assertEquals(50 * 128 + 64, c.getX());
		assertEquals(48 * 128 + 64, c.getY());
		assertEquals(0, c.getWorldView());
		assertEquals(-100, c.getZ());
		assertNotNull(manager.previewBeam(WorkbenchTiles.Slot.CENTRE));
		assertNull("the single-definition form uses the centre alone", manager.previewBeam(WorkbenchTiles.Slot.LEFT));
		assertNull(manager.previewBeam(WorkbenchTiles.Slot.RIGHT));
	}

	@Test
	public void reShowingTheSamePreviewKeepsTheBeamAndAChangedOneReplacesIt()
	{
		player(50 * 128 + 64, 50 * 128 + 64, wv0);
		manager.showPreview(def);
		final ActiveBeam first = manager.previewBeam(WorkbenchTiles.Slot.CENTRE);
		final RuneLiteObjectController c = only();

		// The panel snapshots on every request: an equal definition in a different object must not rebuild.
		manager.showPreview(BeamDefinition.stock("BEAM", "Beam again"));
		assertSame("unchanged layers on the same tile: no rebuild, no flicker", first, manager.previewBeam(WorkbenchTiles.Slot.CENTRE));
		assertSame(c, only());

		manager.showPreview(fade);
		assertNotSame(first, manager.previewBeam(WorkbenchTiles.Slot.CENTRE));
		assertNotSame(c, only());

		manager.clearPreview();
		assertFalse(manager.hasPreview());
		assertEquals(0, manager.activeCount());
		assertTrue(scene.registered.isEmpty());
	}

	@Test
	public void previewWithoutAPlayerDoesNothing()
	{
		when(scene.client.getLocalPlayer()).thenReturn(null);
		manager.showPreview(def);
		assertFalse(manager.hasPreview());
		assertTrue(scene.registered.isEmpty());
		assertSame(WorkbenchTiles.none(), manager.pickWorkbench(def, def, def));
	}

	@Test
	public void previewWithTheCameraTurnedAwayPlacesNothing()
	{
		player(50 * 128 + 64, 50 * 128 + 64, wv0);
		// The camera stays south of the player but looks south: every candidate tile is behind it and
		// Perspective.localToCanvas returns null for all of them.
		when(scene.client.getCameraYaw()).thenReturn(YAW_SOUTH);
		assertSame(WorkbenchTiles.none(), manager.pickWorkbench(null, def, null));
		manager.showPreview(def);
		assertFalse(manager.hasPreview());
		assertTrue(scene.registered.isEmpty());
	}

	@Test
	public void previewUsesThePlaceholderItemForDroppedItemLayers()
	{
		player(64, 64, wv0);
		final ItemComposition ic = mock(ItemComposition.class);
		when(ic.getInventoryModel()).thenReturn(77);
		when(scene.itemManager.canonicalize(BeamManager.PREVIEW_ITEM_ID)).thenReturn(BeamManager.PREVIEW_ITEM_ID);
		when(scene.itemManager.getItemComposition(BeamManager.PREVIEW_ITEM_ID)).thenReturn(ic);
		final IndexDataBase index = mock(IndexDataBase.class);
		when(scene.client.getIndexConfig()).thenReturn(index);
		scene.stubModel(77, 1);

		manager.showPreview(BeamDefinition.stock("ITEM", "Item"));
		assertEquals(1, scene.registered.size());
		verify(scene.itemManager).canonicalize(BeamManager.PREVIEW_ITEM_ID);
	}

	@Test
	public void removeAllClearsBeamsAndPreview()
	{
		player(64, 64, wv0);
		manager.show(tile(1, 1, 0), 995, def);
		manager.show(tile(2, 2, 7), 995, def);
		manager.showPreview(def);
		assertEquals(3, manager.activeCount());
		manager.removeAll();
		assertEquals(0, manager.activeCount());
		assertFalse(manager.hasPreview());
		assertTrue(scene.registered.isEmpty());
	}

	/**
	 * F7 (hardening contract 2026-09-09): the two beam config switches sweep the DROPS and must leave the Build
	 * tab's workbench standing - the bench is not a drop, and since 2026-09-08 the world is that tab's only
	 * output. Beams playing their exit go with the drops.
	 */
	@Test
	public void removeAllDropsLeavesTheWorkbenchPreviewStanding()
	{
		scene.stubAnimation(10606, 5);
		player(50 * 128 + 64, 50 * 128 + 64, wv0);
		manager.show(tile(1, 1, 0), 995, def);
		manager.show(tile(2, 2, 7), 995, def);
		final Tile exiting = tile(3, 3, 0);
		manager.show(exiting, 995, fade);
		assertTrue(manager.removeWithExit(exiting.getWorldLocation(), 995));
		manager.showPreview(def);
		assertEquals(4, manager.activeCount());

		manager.removeAllDrops();

		assertTrue("the bench is still up", manager.hasPreview());
		assertNotNull(manager.previewBeam(WorkbenchTiles.Slot.CENTRE));
		assertEquals("only the preview is left", 1, manager.activeCount());
		assertEquals("and only its object is still registered", 1, scene.registered.size());
		assertFalse(manager.hasBeam(tile(1, 1, 0).getWorldLocation(), 995));
	}

	// ---------------------------------------------------------------- the three workbench slots

	@Test
	public void showWorkbenchPlacesThreeBeamsOnThreeDifferentTiles()
	{
		player(50 * 128 + 64, 50 * 128 + 64, wv0);
		manager.showWorkbench(row(), def, fade, def);
		assertTrue(manager.hasPreview());
		assertEquals(3, manager.activeCount());
		assertEquals(3, scene.registered.size());
		// Registration order is the fill order: left, centre, right.
		final List<RuneLiteObjectController> placed = new ArrayList<>(scene.registered);
		assertEquals(48 * 128 + 64, placed.get(0).getX());
		assertEquals(50 * 128 + 64, placed.get(1).getX());
		assertEquals(52 * 128 + 64, placed.get(2).getX());
		for (RuneLiteObjectController c : placed)
		{
			assertEquals(48 * 128 + 64, c.getY());
			assertEquals(0, c.getWorldView());
			assertEquals(-100, c.getZ());
		}
		final ActiveBeam left = manager.previewBeam(WorkbenchTiles.Slot.LEFT);
		final ActiveBeam centre = manager.previewBeam(WorkbenchTiles.Slot.CENTRE);
		final ActiveBeam right = manager.previewBeam(WorkbenchTiles.Slot.RIGHT);
		assertNotNull(left);
		assertNotNull(centre);
		assertNotNull(right);
		assertNotSame(left, centre);
		assertNotSame(centre, right);
		assertNotSame(left, right);
	}

	@Test
	public void reShowingAnUnchangedCentreDoesNotRebuildIt()
	{
		player(50 * 128 + 64, 50 * 128 + 64, wv0);
		manager.showWorkbench(row(), null, def, null);
		final ActiveBeam centre = manager.previewBeam(WorkbenchTiles.Slot.CENTRE);
		final RuneLiteObjectController c = only();

		// An equal definition in a fresh object, on the same scene tile whose canvas point has moved (the camera
		// turned a little between requests): the beam did not move, so nothing is rebuilt.
		final WorkbenchTiles turned = new WorkbenchTiles(null, new WorkbenchTiles.Tile(50, 48, 380, 250), null);
		manager.showWorkbench(turned, null, BeamDefinition.stock("BEAM", "Beam"), null);
		assertSame(centre, manager.previewBeam(WorkbenchTiles.Slot.CENTRE));
		assertSame("the registered object was never touched", c, only());
		assertEquals(1, manager.activeCount());
	}

	@Test
	public void changingOnlyTheRightDefinitionRebuildsOnlyTheRightSlot()
	{
		player(50 * 128 + 64, 50 * 128 + 64, wv0);
		manager.showWorkbench(row(), def, def, def);
		final ActiveBeam left = manager.previewBeam(WorkbenchTiles.Slot.LEFT);
		final ActiveBeam centre = manager.previewBeam(WorkbenchTiles.Slot.CENTRE);
		final ActiveBeam right = manager.previewBeam(WorkbenchTiles.Slot.RIGHT);
		final List<RuneLiteObjectController> before = new ArrayList<>(scene.registered);

		manager.showWorkbench(row(), def, def, fade);
		assertSame(left, manager.previewBeam(WorkbenchTiles.Slot.LEFT));
		assertSame(centre, manager.previewBeam(WorkbenchTiles.Slot.CENTRE));
		assertNotSame(right, manager.previewBeam(WorkbenchTiles.Slot.RIGHT));
		assertEquals(3, manager.activeCount());
		assertEquals(3, scene.registered.size());
		assertTrue("the left object is still registered", scene.registered.contains(before.get(0)));
		assertTrue("the centre object is still registered", scene.registered.contains(before.get(1)));
		assertFalse("the right object was replaced", scene.registered.contains(before.get(2)));
	}

	@Test
	public void aLayerEditOrAMovedTileRebuildsTheSlot()
	{
		player(50 * 128 + 64, 50 * 128 + 64, wv0);
		manager.showWorkbench(row(), null, def, null);
		final ActiveBeam first = manager.previewBeam(WorkbenchTiles.Slot.CENTRE);

		final BeamDefinition recoloured = BeamDefinition.stock("BEAM", "Beam");
		recoloured.layers.get(0).color1 = "FF0000";
		manager.showWorkbench(row(), null, recoloured, null);
		final ActiveBeam second = manager.previewBeam(WorkbenchTiles.Slot.CENTRE);
		assertNotSame("a colour change is a layer change", first, second);

		// Same layers, but the row moved a tile (the player stepped): rebuilt at the new tile.
		final WorkbenchTiles stepped = new WorkbenchTiles(null, new WorkbenchTiles.Tile(50, 47, 400, 260), null);
		manager.showWorkbench(stepped, null, recoloured, null);
		assertNotSame(second, manager.previewBeam(WorkbenchTiles.Slot.CENTRE));
		assertEquals(47 * 128 + 64, only().getY());
	}

	@Test
	public void aPlayOnceSlotIsRebuiltEvenThoughNothingAboutItChanged()
	{
		scene.stubModel(5, 5);
		scene.stubAnimation(9260, 5);
		player(50 * 128 + 64, 50 * 128 + 64, wv0);
		manager.showWorkbench(row(), null, flash, null);
		final ActiveBeam first = manager.previewBeam(WorkbenchTiles.Slot.CENTRE);
		final RuneLiteObjectController c = only();

		// The one-shot animation plays out and LayerController.finishOneShot switches the layer off: the slot
		// is still held, but the tile is empty.
		c.tick(5);
		scene.tick();
		assertTrue("the play-once layer removed itself", scene.registered.isEmpty());
		assertTrue("the layer switched ITSELF off, which the beam's own state cannot see - hence the guard",
			first.isShowing());

		// Asking for the same play-once definition again means "play it again", so the slot must be rebuilt
		// however unchanged it looks - otherwise the preview (and the frame the builder crops) stays empty.
		manager.showWorkbench(row(), null, BeamDefinition.stock("FLASH", "Flash again"), null);
		assertNotSame(first, manager.previewBeam(WorkbenchTiles.Slot.CENTRE));
		assertEquals("the effect is on the tile again", 1, scene.registered.size());
		assertNotSame(c, only());
		assertEquals(1, manager.activeCount());
	}

	@Test
	public void aSlotWhoseBeamNeverAppearedIsRebuiltByAnIdenticalRequest()
	{
		player(50 * 128 + 64, 50 * 128 + 64, wv0);
		manager.showWorkbench(row(), null, streaming, null);
		final ActiveBeam first = manager.previewBeam(WorkbenchTiles.Slot.CENTRE);
		assertNotNull(first);
		assertFalse("the model never streams in, so nothing stands on the tile", first.isShowing());
		assertTrue(scene.registered.isEmpty());

		// The no-flicker guard must not swallow this one: there is nothing on the tile to flicker.
		manager.showWorkbench(row(), null, BeamDefinition.stock("STREAMING", "Streaming again"), null);
		final ActiveBeam second = manager.previewBeam(WorkbenchTiles.Slot.CENTRE);
		assertNotSame(first, second);
		assertTrue("the abandoned beam's retry chain was cut", first.isRemoved());

		// Once the model does arrive the slot shows it, and an identical request is a no-op again.
		scene.stubModel(6, 6);
		scene.tick();
		assertEquals(1, scene.registered.size());
		assertTrue(second.isShowing());
		manager.showWorkbench(row(), null, BeamDefinition.stock("STREAMING", "Streaming again"), null);
		assertSame("a beam that really is showing is never rebuilt", second,
			manager.previewBeam(WorkbenchTiles.Slot.CENTRE));
	}

	/**
	 * F13 (hardening contract 2026-09-09): a beam whose model never streamed used to register NOTHING; now it
	 * draws the layers it does have, and {@link ActiveBeam#isComplete} is what tells the slot that the thing
	 * standing there has a hole in it. The next identical request is the retry that can fill it - today's
	 * preview-retry rule, extended from "nothing arrived" to "not all of it arrived".
	 */
	@Test
	public void aPreviewPlacedWithHolesIsRebuiltByAnIdenticalRequestAndACompleteOneIsNot()
	{
		player(50 * 128 + 64, 50 * 128 + 64, wv0);
		manager.showWorkbench(row(), null, pair("BEAM", "STREAMING"), null);
		final ActiveBeam first = manager.previewBeam(WorkbenchTiles.Slot.CENTRE);
		assertNotNull(first);
		for (int i = 0; i < ActiveBeam.MAX_BUILD_RETRIES + 1; i++)
		{
			scene.tick();
		}
		assertTrue("the layer whose model did arrive stands on the tile", first.isShowing());
		assertEquals(1, scene.registered.size());
		assertFalse("but one layer never streamed", first.isComplete());

		// The no-flicker guard must not swallow this one: half a beam is worth another try.
		manager.showWorkbench(row(), null, pair("BEAM", "STREAMING"), null);
		final ActiveBeam second = manager.previewBeam(WorkbenchTiles.Slot.CENTRE);
		assertNotSame(first, second);
		assertTrue("the abandoned beam was cut", first.isRemoved());

		// Once the missing model does arrive the slot is complete, and an identical request is a no-op again.
		scene.stubModel(6, 6);
		scene.tick();
		assertTrue(second.isComplete());
		assertEquals(2, scene.registered.size());
		manager.showWorkbench(row(), null, pair("BEAM", "STREAMING"), null);
		assertSame("a beam that really is all there is never rebuilt", second,
			manager.previewBeam(WorkbenchTiles.Slot.CENTRE));
		assertEquals(2, scene.registered.size());
	}

	/** A two-layer definition, so a slot can be half-built: {@code a} streams in, {@code b} may not. */
	private static BeamDefinition pair(String a, String b)
	{
		final BeamDefinition d = new BeamDefinition();
		d.id = a + "+" + b;
		d.name = a + " and " + b;
		d.layers.add(new BeamLayer(a));
		d.layers.add(new BeamLayer(b));
		return d;
	}

	@Test
	public void nullOrEmptyDefinitionsAndMissingTilesClearTheirSlots()
	{
		player(50 * 128 + 64, 50 * 128 + 64, wv0);
		manager.showWorkbench(row(), def, def, def);
		manager.showWorkbench(row(), null, def, new BeamDefinition());
		assertNull(manager.previewBeam(WorkbenchTiles.Slot.LEFT));
		assertNotNull(manager.previewBeam(WorkbenchTiles.Slot.CENTRE));
		assertNull(manager.previewBeam(WorkbenchTiles.Slot.RIGHT));
		assertEquals(1, scene.registered.size());

		// A slot with no tile (the flank could not be placed) is cleared even though it has a definition.
		manager.showWorkbench(new WorkbenchTiles(null, row().centre, null), def, def, def);
		assertNull(manager.previewBeam(WorkbenchTiles.Slot.LEFT));
		assertNotNull(manager.previewBeam(WorkbenchTiles.Slot.CENTRE));
		assertEquals(1, scene.registered.size());

		manager.showWorkbench(WorkbenchTiles.none(), def, def, def);
		assertFalse(manager.hasPreview());
		assertTrue(scene.registered.isEmpty());

		manager.showWorkbench(row(), def, def, def);
		manager.showWorkbench(null, def, def, def);
		assertFalse(manager.hasPreview());
		assertTrue(scene.registered.isEmpty());
	}

	@Test
	public void clearPreviewRemovesAllThreeSlots()
	{
		player(50 * 128 + 64, 50 * 128 + 64, wv0);
		manager.showWorkbench(row(), def, def, def);
		assertEquals(3, scene.registered.size());
		manager.clearPreview();
		assertFalse(manager.hasPreview());
		assertEquals(0, manager.activeCount());
		assertTrue(scene.registered.isEmpty());
	}

	@Test
	public void dropWorldViewRemovesTheSlotsInThatView()
	{
		player(64, 64, wv7);
		manager.showWorkbench(row(), def, def, def);
		manager.show(tile(1, 1, 0), 995, def);
		assertEquals(4, manager.activeCount());

		manager.dropWorldView(7);
		assertFalse(manager.hasPreview());
		assertEquals(1, manager.activeCount());
		assertEquals("the unloaded view's previews were unregistered, not just forgotten", 0, only().getWorldView());

		// Previews in another view survive that view's unload.
		player(64, 64, wv0);
		manager.showWorkbench(row(), def, def, def);
		manager.dropWorldView(7);
		assertTrue(manager.hasPreview());
		assertEquals(4, manager.activeCount());
	}

	// ---------------------------------------------------------------- the tile choice from the live client

	@Test
	public void workbenchIsPickedFromTheLiveCameraAndCollisionMap()
	{
		player(50 * 128 + 64, 50 * 128 + 64, wv0);
		final WorkbenchTiles open = manager.pickWorkbench(null, def, null);
		assertTile(50, 48, open.centre);
		assertTile(48, 48, open.left);
		assertTile(52, 48, open.right);
		// The canvas points are Perspective's: the centre is straight ahead of the camera, the flanks either side.
		assertEquals(400, open.centre.canvasX);
		assertTrue(open.left.canvasX < open.centre.canvasX);
		assertTrue(open.right.canvasX > open.centre.canvasX);
		assertEquals("the flanks share the centre's row", open.centre.canvasY, open.left.canvasY);

		// A wall two tiles south: the collision map on the player's plane rejects it, and of the remaining
		// survivors east and west tie on screen depth, which the rule breaks towards east.
		final CollisionData ground = mock(CollisionData.class);
		final int[][] flags = new int[MockScene.SCENE_SIZE][MockScene.SCENE_SIZE];
		flags[50][48] = CollisionDataFlag.BLOCK_MOVEMENT_OBJECT;
		when(ground.getFlags()).thenReturn(flags);
		when(wv0.getCollisionMaps()).thenReturn(new CollisionData[]{ground, ground, ground, ground});
		final WorkbenchTiles walled = manager.pickWorkbench(null, def, null);
		assertTile(52, 50, walled.centre);
	}

	// ---------------------------------------------------------------- the pin (C7)

	/** The pin a fresh pick at (50,50) makes: centre (50,48) in the top-level view on plane 0, east/west flanks. */
	private static WorkbenchTiles.Anchor pinAt5048()
	{
		return new WorkbenchTiles.Anchor(new WorldPoint(50, 48, 0), 0, 1, 0);
	}

	@Test
	public void aFreshPickAimsAtTheMiddleOfTheViewportAndCarriesTheAxisThePinNeeds()
	{
		player(50 * 128 + 64, 50 * 128 + 64, wv0);
		// Two tiles south projects nearest the middle of the 800x600 viewport (400, 300): (400, 244).
		final WorkbenchTiles fresh = manager.pickWorkbench(null, def, null, null);
		assertTile(50, 48, fresh.centre);
		assertTrue(fresh.centre.onScreen);
		assertEquals(400, fresh.centre.canvasX);
		assertEquals(244, fresh.centre.canvasY);
		assertEquals(1, fresh.axisX);
		assertEquals(0, fresh.axisY);
		assertEquals("the pin-less overload is the same fresh pick", fresh.centre, manager.pickWorkbench(null, def, null).centre);

		// The viewport offsets (resizable mode) move the projected points and the middle together, so the
		// choice is the same; the offsets only keep the two in the same frame.
		when(scene.client.getViewportXOffset()).thenReturn(400);
		when(scene.client.getViewportYOffset()).thenReturn(120);
		final WorkbenchTiles shifted = manager.pickWorkbench(null, def, null);
		assertTile(50, 48, shifted.centre);
		assertEquals(800, shifted.centre.canvasX);
		assertEquals(364, shifted.centre.canvasY);
	}

	@Test
	public void aPinnedWorkbenchIsStoodOnAgainWhileThePlayerStaysWithinReach()
	{
		// Five tiles east of where the pin was made: a fresh pick would move the row along with the player.
		player(55 * 128 + 64, 50 * 128 + 64, wv0);
		assertTile(55, 48, manager.pickWorkbench(null, def, null).centre);
		final WorkbenchTiles kept = manager.pickWorkbench(null, def, null, pinAt5048());
		assertTile(50, 48, kept.centre);
		assertTrue(kept.centre.onScreen);
		assertTrue("the pinned tile is now left of the middle of the screen", kept.centre.canvasX < 400);
		assertTile(48, 48, kept.left);
		assertTile(52, 48, kept.right);
		assertEquals(1, kept.axisX);
		assertEquals(0, kept.axisY);

		// Six tiles is still within reach; seven is not, and the row is picked afresh.
		player(56 * 128 + 64, 50 * 128 + 64, wv0);
		assertTile(50, 48, manager.pickWorkbench(null, def, null, pinAt5048()).centre);
		player(57 * 128 + 64, 50 * 128 + 64, wv0);
		assertTile(57, 48, manager.pickWorkbench(null, def, null, pinAt5048()).centre);
		player(50 * 128 + 64, 57 * 128 + 64, wv0);
		assertTile(50, 55, manager.pickWorkbench(null, def, null, pinAt5048()).centre);
	}

	@Test
	public void aPinnedWorkbenchSurvivesTheCameraTurningAway()
	{
		player(50 * 128 + 64, 50 * 128 + 64, wv0);
		when(scene.client.getCameraYaw()).thenReturn(YAW_SOUTH);
		// Nothing near the player projects: a fresh pick has nowhere to go ...
		assertSame(WorkbenchTiles.none(), manager.pickWorkbench(null, def, null));
		// ... but the pin stands, without a canvas point, and the flanks (which need the screen) do not.
		final WorkbenchTiles kept = manager.pickWorkbench(null, def, null, pinAt5048());
		assertTile(50, 48, kept.centre);
		assertFalse(kept.centre.onScreen);
		assertNull(kept.left);
		assertNull(kept.right);
		manager.showWorkbench(kept, null, def, null);
		assertTrue("the beam is stood on the pinned tile all the same", manager.hasPreview());
	}

	@Test
	public void aPinThatNoLongerFitsIsReplacedByAFreshPick()
	{
		// The player five tiles east of the pin: a pin that fits gives (50,48), a fresh pick (55,48).
		player(55 * 128 + 64, 50 * 128 + 64, wv0);
		assertTile(50, 48, manager.pickWorkbench(null, def, null, pinAt5048()).centre);
		assertTile("another plane", 55, 48, manager.pickWorkbench(null, def, null,
			new WorkbenchTiles.Anchor(new WorldPoint(50, 48, 1), 0, 1, 0)).centre);
		assertTile("another world view", 55, 48, manager.pickWorkbench(null, def, null,
			new WorkbenchTiles.Anchor(new WorldPoint(50, 48, 0), 7, 1, 0)).centre);
		assertTile("a centre outside the scene", 55, 48, manager.pickWorkbench(null, def, null,
			new WorkbenchTiles.Anchor(new WorldPoint(500, 48, 0), 0, 1, 0)).centre);

		// The pinned tile has been blocked since (a wall on the collision map): picked afresh.
		final CollisionData ground = mock(CollisionData.class);
		final int[][] flags = new int[MockScene.SCENE_SIZE][MockScene.SCENE_SIZE];
		flags[50][48] = CollisionDataFlag.BLOCK_MOVEMENT_OBJECT;
		when(ground.getFlags()).thenReturn(flags);
		when(wv0.getCollisionMaps()).thenReturn(new CollisionData[]{ground, ground, ground, ground});
		assertTile("blocked since", 55, 48, manager.pickWorkbench(null, def, null, pinAt5048()).centre);
	}

	// ---------------------------------------------------------------- the bench never stands on a beamed tile (F23)

	/**
	 * F23 (live 2026-09-10): the workbench asks this class what it already has standing, and a tile carrying a
	 * LOOT beam is refused like a blocked one - so the bench's copy of a beam never stands on a drop that is
	 * already beaming. When the drop is picked up the tile is the bench's again.
	 */
	@Test
	public void theWorkbenchSkipsATileThatIsAlreadyBeamingADrop()
	{
		player(50 * 128 + 64, 50 * 128 + 64, wv0);
		assertTile(50, 48, manager.pickWorkbench(null, def, null).centre);

		final Tile pile = tile(50, 48, 0);
		manager.show(pile, 995, def);
		assertTrue(manager.hasBeam(pile.getWorldLocation(), 995));
		assertTile("the bench steps off the pile", 52, 50, manager.pickWorkbench(null, def, null).centre);

		manager.removeWithExit(pile.getWorldLocation(), 995);
		assertTile("picked up: the tile is the bench's again", 50, 48, manager.pickWorkbench(null, def, null).centre);
	}

	/** A beam playing its exit is still in the world, so the tile is still not the bench's. */
	@Test
	public void aBeamPlayingItsExitStillHoldsItsTileAgainstTheBench()
	{
		scene.stubAnimation(10606, 5);
		player(50 * 128 + 64, 50 * 128 + 64, wv0);
		final Tile pile = tile(50, 48, 0);
		manager.show(pile, 995, fade);
		manager.removeWithExit(pile.getWorldLocation(), 995);
		assertFalse("off the tile map ...", manager.hasBeam(pile.getWorldLocation(), 995));
		assertTile("... but still drawn, so still not the bench's", 52, 50,
			manager.pickWorkbench(null, def, null).centre);
	}

	/**
	 * What is NOT in the way: the workbench's own previews (a pinned bench must be allowed to stand where it is
	 * already standing) and beams in another world view or on another plane, which are in another space.
	 */
	@Test
	public void thePreviewsAndBeamsElsewhereDoNotBlockThePick()
	{
		player(50 * 128 + 64, 50 * 128 + 64, wv0);
		manager.showWorkbench(row(), null, def, null);
		assertTrue(manager.hasPreview());
		assertTile("the bench does not push itself off its own tile", 50, 48,
			manager.pickWorkbench(null, def, null).centre);

		manager.show(tile(50, 48, 7), 995, def);
		manager.show(tileOnPlane(50, 48, 0, 1), 995, def);
		assertEquals("both beams really were tracked", 3, manager.activeCount());
		assertTile("another view and another plane are elsewhere", 50, 48,
			manager.pickWorkbench(null, def, null).centre);
	}

	/** Every candidate round the player beaming = no room at all; the service says so and retries it (F21). */
	@Test
	public void aPlayerRingedByBeamsGetsNoWorkbenchAtAll()
	{
		player(50 * 128 + 64, 50 * 128 + 64, wv0);
		for (int step : new int[]{2, 3, 1})
		{
			manager.show(tile(50, 50 - step, 0), 995, def);
			manager.show(tile(50 + step, 50, 0), 995, def);
			manager.show(tile(50 - step, 50, 0), 995, def);
			manager.show(tile(50, 50 + step, 0), 995, def);
		}
		assertSame(WorkbenchTiles.none(), manager.pickWorkbench(null, def, null));
	}

	/** A drop that starts beaming on the PINNED tile gives the pin up: the bench is picked afresh (F23 + C7). */
	@Test
	public void aPinnedTileThatStartsBeamingIsPickedAfresh()
	{
		player(55 * 128 + 64, 50 * 128 + 64, wv0);
		assertTile(50, 48, manager.pickWorkbench(null, def, null, pinAt5048()).centre);

		manager.show(tile(50, 48, 0), 995, def);
		assertTile("a drop beams on the pinned tile: the bench moves", 55, 48,
			manager.pickWorkbench(null, def, null, pinAt5048()).centre);
	}

	@Test
	public void oneShotLayersAreReported()
	{
		assertTrue(manager.hasOneShotLayer(flash));
		assertFalse(manager.hasOneShotLayer(def));
		assertFalse(manager.hasOneShotLayer(null));

		final BeamDefinition mixed = BeamDefinition.newCustom("mixed");
		mixed.layers.add(new BeamLayer("BEAM"));
		mixed.layers.add(new BeamLayer("FLASH"));
		assertTrue("one play-once layer among looping ones is enough", manager.hasOneShotLayer(mixed));

		final BeamDefinition off = BeamDefinition.stock("FLASH", "Flash");
		off.layers.get(0).enabled = false;
		assertFalse("a disabled layer is not drawn, so it does not count", manager.hasOneShotLayer(off));
		assertFalse("an unknown effect resolves to nothing", manager.hasOneShotLayer(BeamDefinition.stock("NOPE", "Nope")));
	}

	// ---------------------------------------------------------------- exits

	@Test
	public void removeWithExitKeepsTheBeamTrackedUntilItsExitEnds()
	{
		scene.stubAnimation(10606, 5);
		final Tile t = tile(10, 20, 0);
		manager.show(t, 995, fade);
		assertTrue(manager.removeWithExit(t.getWorldLocation(), 995));
		assertFalse("the tile is free again", manager.hasBeam(t.getWorldLocation(), 995));
		assertEquals("but the exiting beam still counts", 1, manager.activeCount());
		final RuneLiteObjectController c = only();

		c.tick(5);
		scene.tick();
		assertTrue(scene.registered.isEmpty());
		assertEquals(0, manager.activeCount());
		assertFalse(manager.removeWithExit(t.getWorldLocation(), 995));
	}

	@Test
	public void removeWithExitOnABeamWithoutExitsIsImmediate()
	{
		final Tile t = tile(10, 20, 0);
		manager.show(t, 995, def);
		assertTrue(manager.removeWithExit(t.getWorldLocation(), 995));
		assertEquals(0, manager.activeCount());
		assertTrue(scene.registered.isEmpty());
	}

	@Test
	public void aNewDropOnAnExitingTileGetsItsOwnBeam()
	{
		scene.stubAnimation(10606, 5);
		final Tile t = tile(10, 20, 0);
		manager.show(t, 995, fade);
		manager.removeWithExit(t.getWorldLocation(), 995);
		manager.show(t, 995, def);
		assertTrue(manager.hasBeam(t.getWorldLocation(), 995));
		assertEquals(2, manager.activeCount());
		assertEquals("the exit and the new beam share the tile (C1)", 2, scene.registered.size());
	}

	@Test
	public void dropWorldViewAndRemoveAllCutExitsShort()
	{
		scene.stubAnimation(10606, 5);
		final Tile a = tile(1, 1, 0);
		final Tile b = tile(2, 2, 7);
		manager.show(a, 995, fade);
		manager.show(b, 995, fade);
		manager.removeWithExit(a.getWorldLocation(), 995);
		manager.removeWithExit(b.getWorldLocation(), 995);
		assertEquals(2, manager.activeCount());
		assertEquals(2, scene.registered.size());

		manager.dropWorldView(7);
		assertEquals(1, manager.activeCount());
		assertEquals("the unloaded view's exit was unregistered, not just forgotten", 0, only().getWorldView());

		manager.removeAll();
		assertEquals(0, manager.activeCount());
		assertTrue(scene.registered.isEmpty());
	}

	// ---------------------------------------------------------------- fixtures

	/** A workbench row two tiles south of scene (50, 50): left (48, 48), centre (50, 48), right (52, 48). */
	private static WorkbenchTiles row()
	{
		return new WorkbenchTiles(new WorkbenchTiles.Tile(48, 48, 342, 244), new WorkbenchTiles.Tile(50, 48, 400, 244),
			new WorkbenchTiles.Tile(52, 48, 458, 244));
	}

	private static void assertTile(int sceneX, int sceneY, WorkbenchTiles.Tile tile)
	{
		assertTile("", sceneX, sceneY, tile);
	}

	private static void assertTile(String why, int sceneX, int sceneY, WorkbenchTiles.Tile tile)
	{
		assertNotNull(why, tile);
		assertEquals(why + ": scene X of " + tile, sceneX, tile.sceneX);
		assertEquals(why + ": scene Y of " + tile, sceneY, tile.sceneY);
	}

	/**
	 * Puts the local player at a local point in {@code view}, with the camera 2000 local units south of it and
	 * 1500 above the ground, pitched 45 degrees down and looking north (JAU14, {@code Client.getCameraPitch /
	 * getCameraYaw}), at zoom 512 on an 800x600 viewport. With that camera {@code Perspective.localToCanvas}
	 * (the CPU path: {@code isGpu()} is false on the mock) puts the southern tiles lowest on screen and the
	 * western ones on the left.
	 */
	private void player(int localX, int localY, WorldView view)
	{
		final Player me = mock(Player.class);
		final LocalPoint here = new LocalPoint(localX, localY, view.getId()); // before when(): no mock calls mid-stub
		when(me.getWorldView()).thenReturn(view);
		when(me.getLocalLocation()).thenReturn(here);
		when(scene.client.getLocalPlayer()).thenReturn(me);
		when(scene.client.getCameraX()).thenReturn(localX);
		when(scene.client.getCameraY()).thenReturn(localY - 2000);
		when(scene.client.getCameraZ()).thenReturn(-1500);
		when(scene.client.getCameraPitch()).thenReturn(PITCH_45);
		when(scene.client.getCameraYaw()).thenReturn(YAW_NORTH);
		when(scene.client.getScale()).thenReturn(512);
		when(scene.client.getViewportWidth()).thenReturn(800);
		when(scene.client.getViewportHeight()).thenReturn(600);
	}
}
