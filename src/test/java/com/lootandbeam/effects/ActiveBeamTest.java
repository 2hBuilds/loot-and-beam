package com.lootandbeam.effects;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import com.lootandbeam.model.BeamDefinition;
import com.lootandbeam.model.BeamLayer;
import com.lootandbeam.model.EffectRecipe;
import com.lootandbeam.model.ObjectBudget;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import net.runelite.api.Animation;
import net.runelite.api.GameObject;
import net.runelite.api.ModelData;
import net.runelite.api.NPCComposition;
import net.runelite.api.Player;
import net.runelite.api.RuneLiteObjectController;
import net.runelite.api.Scene;
import net.runelite.api.Tile;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import org.junit.Test;
import org.slf4j.LoggerFactory;

/**
 * {@link ActiveBeam}: the streaming retry, the removed flag, what {@link ActiveBeam#isShowing} reports in
 * each of those states, the object budget (what registers is exactly the {@link ObjectBudget} plan of the
 * layers against the tile's OCCUPANCY - five slots on a bare tile, one fewer at the player's feet, fewer again
 * beside scenery, read from {@code Tile.getGameObjects()} and the local player), per-layer failure
 * isolation, the half-cycle overlay pair, the count copies spaced round the ring, the registration order
 * (centre pieces, then riders, then overlays), the fixed draw radii (riders 20, centre pieces at most 60,
 * never front), the one epoch every copy shares, and the exit path after a one-shot layer has already
 * removed itself.
 */
public class ActiveBeamTest
{
	private final MockScene scene = new MockScene();
	private final WorldView wv = scene.addWorldView(0, -100);
	private final LocalPoint tile = LocalPoint.fromScene(50, 50, wv);
	private final Map<String, EffectRecipe> catalogue = new HashMap<>();
	private final EffectResolver resolver = catalogue::get;
	/** The client's game cycle: the beam takes its epoch from it and every controller reads it as its orbit clock. */
	private int cycle;
	/** The scene's tile array, made on first use: only the tiles a test furnishes exist, the rest read as bare. */
	private Tile[][][] tiles;

	public ActiveBeamTest()
	{
		catalogue.put("BEAM", EffectRecipe.model(1).build());
		catalogue.put("ORB", EffectRecipe.model(2).build());
		catalogue.put("BAD", EffectRecipe.npc(99).build());
		catalogue.put("FADE", EffectRecipe.model(3).exit(10606).build());
		catalogue.put("FLAME", EffectRecipe.model(5).animation(9260).startPct(10).halfCycleOverlay(true).build());
		catalogue.put("FLAME_FADE", EffectRecipe.model(5).animation(9260).halfCycleOverlay(true).exit(10606).build());
		catalogue.put("ONE_SHOT_FADE", EffectRecipe.model(6).animation(9260).loop(false).exit(10606).build());
		catalogue.put("PET", EffectRecipe.model(7).animation(9260).walk(800).build());
		catalogue.put("BIG", EffectRecipe.model(8).build());
		// A size-2 NPC: the actor formula used to floor its radius at 124.
		catalogue.put("OGRE", EffectRecipe.npc(77).build());
		when(scene.client.getNpcDefinition(99)).thenReturn(null);
		final NPCComposition ogre = mock(NPCComposition.class);
		when(ogre.getConfigs()).thenReturn(null);
		when(ogre.getModels()).thenReturn(new int[]{9});
		when(ogre.getSize()).thenReturn(2);
		when(ogre.getWidthScale()).thenReturn(128);
		when(ogre.getHeightScale()).thenReturn(128);
		when(scene.client.getNpcDefinition(77)).thenReturn(ogre);
		when(scene.client.getGameCycle()).thenAnswer(inv -> cycle);
	}

	private ActiveBeam beam(BeamDefinition def)
	{
		return new ActiveBeam(scene.client, scene.clientThread, scene.itemManager, resolver, def, tile, 0, -1, ObjectBudget.POOL, 0);
	}

	/** One client tick for the orbit clock AND the given controllers - what the client does every frame. */
	private void advance(int ticks, LayerController... controllers)
	{
		cycle += ticks;
		for (LayerController c : controllers)
		{
			c.tick(ticks);
		}
	}

	private Tile tileAt(int sx, int sy)
	{
		if (tiles == null)
		{
			tiles = new Tile[4][MockScene.SCENE_SIZE][MockScene.SCENE_SIZE];
			final Scene sc = mock(Scene.class);
			when(sc.getTiles()).thenReturn(tiles);
			when(wv.getScene()).thenReturn(sc);
		}
		Tile t = tiles[0][sx][sy];
		if (t == null)
		{
			t = mock(Tile.class);
			when(t.getGameObjects()).thenReturn(new GameObject[5]);
			tiles[0][sx][sy] = t;
		}
		return t;
	}

	/** Puts {@code n} scenery game objects on a tile: the client's five-slot array with n of them filled. */
	private void scenery(int sx, int sy, int n)
	{
		final GameObject[] objects = new GameObject[5];
		for (int i = 0; i < n; i++)
		{
			objects[i] = mock(GameObject.class);
		}
		when(tileAt(sx, sy).getGameObjects()).thenReturn(objects);
	}

	/** Stands the local player on a tile of the beam's world view. */
	private void playerOn(int sx, int sy)
	{
		// The point first, then the stubbing: fromScene reads the world-view mock, which Mockito would take for
		// an unfinished stubbing if it ran inside thenReturn's argument.
		final LocalPoint at = LocalPoint.fromScene(sx, sy, wv);
		final Player me = mock(Player.class);
		when(me.getWorldView()).thenReturn(wv);
		when(me.getLocalLocation()).thenReturn(at);
		when(scene.client.getLocalPlayer()).thenReturn(me);
	}

	private static BeamDefinition definition(String... effects)
	{
		final BeamDefinition d = BeamDefinition.newCustom("test");
		for (String e : effects)
		{
			d.layers.add(new BeamLayer(e));
		}
		return d;
	}

	@Test
	public void placesEveryLayerAtTheTileWhenModelsAreCached()
	{
		scene.stubModel(1, 1);
		scene.stubModel(2, 2);
		final ActiveBeam b = beam(definition("BEAM", "ORB"));
		b.start();
		assertTrue(b.isPlaced());
		assertEquals(2, b.layerCount());
		assertEquals(2, scene.registered.size());
		for (RuneLiteObjectController c : scene.registered)
		{
			assertEquals(tile.getX(), c.getX());
			assertEquals(tile.getY(), c.getY());
			assertEquals(0, c.getWorldView());
			assertEquals(-100, c.getZ());
		}
		assertEquals(0, b.worldViewId());
		assertTrue("nothing left to retry", scene.queued.isEmpty());
	}

	@Test
	public void retriesOnLaterTicksWhileAModelStreams()
	{
		scene.stubModel(1, 1);
		final ModelData orb = MockScene.modelData(new short[]{2});
		final int[] calls = {0};
		when(scene.client.loadModelData(2)).thenAnswer(inv -> ++calls[0] < 4 ? null : orb);

		final ActiveBeam b = beam(definition("BEAM", "ORB"));
		b.start();
		assertFalse(b.isPlaced());
		assertEquals(1, scene.queued.size());
		scene.tick();
		scene.tick();
		assertFalse(b.isPlaced());
		scene.tick();
		assertTrue(b.isPlaced());
		assertEquals(2, scene.registered.size());
		assertTrue(scene.queued.isEmpty());
		verify(scene.client, times(4)).loadModelData(2);
		verify(scene.client, times(1)).loadModelData(1);
	}

	@Test
	public void removedWhileStreamingNeverAppears()
	{
		final ModelData md = MockScene.modelData(new short[]{1});
		final int[] calls = {0};
		when(scene.client.loadModelData(1)).thenAnswer(inv -> ++calls[0] < 2 ? null : md);
		final ActiveBeam b = beam(definition("BEAM"));
		b.start();
		b.remove();
		assertTrue(b.isRemoved());
		scene.tick();
		assertTrue(scene.registered.isEmpty());
		assertFalse(b.isPlaced());
		assertTrue("the retry chain ended", scene.queued.isEmpty());
		verify(scene.client, times(1)).loadModelData(1);
	}

	/**
	 * The retry cap stops the chain. Since F6/F13 (hardening contract 2026-09-09) the give-up branch places
	 * whatever DID build instead of returning empty-handed, so the build counts as finished ({@code isPlaced})
	 * - here there was nothing to place, so the tile stays empty and {@code isShowing} is false either way.
	 */
	@Test
	public void givesUpAfterTheRetryCapWithNothingToPlace()
	{
		when(scene.client.loadModelData(1)).thenReturn(null);
		final ActiveBeam b = beam(definition("BEAM"));
		b.start();
		for (int i = 0; i < ActiveBeam.MAX_BUILD_RETRIES + 5; i++)
		{
			scene.tick();
		}
		assertTrue(scene.queued.isEmpty());
		assertTrue(scene.registered.isEmpty());
		assertTrue("the build itself finished", b.isPlaced());
		assertFalse("but nothing is on the tile", b.isShowing());
		assertFalse("and it is not complete: the model never arrived", b.isComplete());
		verify(scene.client, times(ActiveBeam.MAX_BUILD_RETRIES)).loadModelData(1);
	}

	/**
	 * F13: one layer whose model never streams used to make the WHOLE beam register nothing. Now the give-up
	 * branch marks that layer failed, names it in a {@code log.warn} - the only place a stale catalogue id
	 * becomes visible - and places the rest.
	 */
	@Test
	public void aLayerThatNeverStreamsDoesNotStopTheRestFromDrawing()
	{
		scene.stubModel(1, 1);
		when(scene.client.loadModelData(2)).thenReturn(null);

		final List<ILoggingEvent> events = new ArrayList<>();
		final Runnable stop = captureLogs(events);
		final ActiveBeam b;
		try
		{
			b = beam(definition("BEAM", "ORB"));
			b.start();
			for (int i = 0; i < ActiveBeam.MAX_BUILD_RETRIES + 1; i++)
			{
				scene.tick();
			}
		}
		finally
		{
			stop.run();
		}

		assertTrue(scene.queued.isEmpty());
		assertTrue("the build finished", b.isPlaced());
		assertTrue("and the layer that did build is on the tile", b.isShowing());
		assertEquals(1, b.layerCount());
		assertEquals(1, scene.registered.size());
		assertFalse("a beam with a hole in it is never complete", b.isComplete());

		if (!events.isEmpty())
		{
			final StringBuilder warned = new StringBuilder();
			for (ILoggingEvent e : events)
			{
				if (e.getLevel() == Level.WARN)
				{
					warned.append(e.getFormattedMessage()).append('\n');
				}
			}
			assertTrue("the warning must name the effect that never streamed: " + warned,
				warned.indexOf("ORB") >= 0);
		}
	}

	/** The other side of {@link ActiveBeam#isComplete}: a build where every layer arrived. */
	@Test
	public void aBeamWhoseLayersAllBuiltIsComplete()
	{
		scene.stubModel(1, 1);
		scene.stubModel(2, 2);
		final ActiveBeam b = beam(definition("BEAM", "ORB"));
		assertFalse("nothing built yet", b.isComplete());
		b.start();
		assertTrue(b.isComplete());

		// A layer thrown out by an exception is accounted for too - the beam is what it is going to be.
		final ActiveBeam failing = beam(definition("BAD", "BEAM"));
		failing.start();
		assertTrue(failing.isComplete());
		assertEquals(1, failing.layerCount());
	}

	/**
	 * Attaches a logback appender to {@link ActiveBeam}'s logger, if logback is the binding here.
	 *
	 * @return the undo, to be run in a finally block
	 */
	private static Runnable captureLogs(List<ILoggingEvent> into)
	{
		final org.slf4j.Logger slf4j = LoggerFactory.getLogger(ActiveBeam.class);
		if (!(slf4j instanceof ch.qos.logback.classic.Logger))
		{
			return () ->
			{
			};
		}
		final ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger) slf4j;
		final AppenderBase<ILoggingEvent> capture = new AppenderBase<ILoggingEvent>()
		{
			@Override
			protected void append(ILoggingEvent event)
			{
				into.add(event);
			}
		};
		capture.setName("active-beam-test");
		capture.start();
		final Level before = logger.getLevel();
		logger.setLevel(Level.ALL);
		logger.addAppender(capture);
		return () ->
		{
			logger.detachAppender(capture);
			logger.setLevel(before);
			capture.stop();
		};
	}

	@Test
	public void unknownAndFailingLayersAreSkippedWithoutBlockingTheRest()
	{
		scene.stubModel(1, 1);
		final ActiveBeam b = beam(definition("NOPE", "BAD", "BEAM"));
		b.start();
		assertTrue(b.isPlaced());
		assertEquals(1, b.layerCount());
		assertEquals(1, scene.registered.size());
	}

	/**
	 * The budget is the pile's pool, not layers in the file: a disabled layer never builds, every other one draws,
	 * and the player standing at the drop costs nothing (RuneLite 1.13 has no per-tile limit).
	 */
	@Test
	public void disabledLayersAreIgnoredAndThePlayerAtTheFeetCostsNothing()
	{
		scene.stubModel(1, 1);
		final BeamDefinition d = definition("BEAM", "BEAM", "BEAM", "BEAM", "BEAM", "BEAM", "BEAM", "BEAM", "BEAM");
		d.layers.get(0).enabled = false;
		final ActiveBeam b = beam(d);
		b.start();
		assertEquals(8, b.layerCount());
		assertEquals(8, scene.registered.size());
		verify(scene.client, times(8)).loadModelData(1);

		scene.registered.clear();
		playerOn(50, 50);
		final ActiveBeam feet = beam(d);
		feet.start();
		assertEquals("at the player's feet: the same eight", 8, feet.layerCount());
		assertEquals(8, scene.registered.size());
	}

	/** A beam that asks for more than the pool registers exactly {@link ObjectBudget#POOL}, the leading copies. */
	@Test
	public void aBeamPastThePoolRegistersExactlySixtyObjects()
	{
		scene.stubModel(1, 1);
		final String[] names = new String[9];
		Arrays.fill(names, "BEAM");
		final BeamDefinition d = definition(names);
		for (BeamLayer l : d.layers)
		{
			l.count = BeamLayer.MAX_COUNT;
		}
		final ActiveBeam b = beam(d);
		b.start();
		assertEquals("seven whole layers and half of the eighth", ObjectBudget.POOL, scene.registered.size());
		assertEquals(ObjectBudget.POOL, b.layerCount());
		assertEquals(ObjectBudget.POOL, BeamDefinition.MAX_OBJECTS);
	}

	@Test
	public void removeDeactivatesEveryLayer()
	{
		scene.stubModel(1, 1);
		scene.stubModel(2, 2);
		final ActiveBeam b = beam(definition("BEAM", "ORB"));
		b.start();
		b.remove();
		assertTrue(scene.registered.isEmpty());
		assertEquals(0, b.layerCount());
		assertFalse(b.isPlaced());
		verify(scene.client, times(2)).removeRuneLiteObject(any());
	}

	@Test
	public void isShowingIsTrueOnlyBetweenPlacementAndRemoval()
	{
		scene.stubModel(1, 1);
		final ActiveBeam b = beam(definition("BEAM"));
		assertFalse("nothing built yet", b.isShowing());
		b.start();
		assertTrue(b.isShowing());
		b.remove();
		assertFalse("a removed beam shows nothing", b.isShowing());
	}

	@Test
	public void isShowingIsFalseWhileStreamingAndStaysFalseOnceTheBuildGivesUp()
	{
		when(scene.client.loadModelData(1)).thenReturn(null);
		final ActiveBeam b = beam(definition("BEAM"));
		b.start();
		assertFalse("still streaming: nothing on the tile yet", b.isShowing());
		for (int i = 0; i < ActiveBeam.MAX_BUILD_RETRIES + 5; i++)
		{
			scene.tick();
		}
		assertFalse("gave up: nothing on the tile, and no retry left to change that", b.isShowing());
		assertTrue("and it is not on its way out either - it simply never arrived", scene.registered.isEmpty());
	}

	@Test
	public void isShowingIsFalseWhenEveryLayerFailedToBuild()
	{
		final ActiveBeam b = beam(definition("BAD"));
		b.start();
		assertTrue("the build itself finished", b.isPlaced());
		assertEquals(0, b.layerCount());
		assertFalse("placed, but with no surviving layer there is nothing to show", b.isShowing());
	}

	@Test
	public void definitionWithNoBuildableLayersNeverTouchesTheClientThread()
	{
		final ActiveBeam b = beam(definition("NOPE"));
		b.start();
		verify(scene.clientThread, never()).invoke(any(BooleanSupplier.class));
		assertFalse(b.isPlaced());
	}

	@Test
	public void startIsIdempotent()
	{
		scene.stubModel(1, 1);
		final ActiveBeam b = beam(definition("BEAM"));
		b.start();
		b.start();
		assertEquals(1, scene.registered.size());
		verify(scene.clientThread, times(1)).invoke(any(BooleanSupplier.class));
	}

	@Test
	public void layerValuesAreClampedBeforeTheyReachTheRenderer()
	{
		final ModelData md = MockScene.modelData(new short[]{1, 1});
		when(scene.client.loadModelData(1)).thenReturn(md);
		final BeamDefinition d = definition("BEAM");
		d.layers.get(0).alpha = 999;
		d.layers.get(0).faceOffset = 5000;
		d.layers.get(0).spinSpeed = 8;
		beam(d).start();
		assertEquals("alpha is clamped to 180: 200 and above blink (report ORBIT 7)", (byte) BeamLayer.MAX_ALPHA, md.getFaceTransparencies()[0]);
		assertEquals((byte) 180, md.getFaceTransparencies()[0]);
		final RuneLiteObjectController c = scene.registered.iterator().next();
		assertEquals(5000 & 2047, c.getOrientation());
		c.tick(1);
		assertEquals((5000 & 2047) + 8, c.getOrientation());
	}

	@Test
	public void removeWithExitPlaysExitsAndDeactivatesTheRestAtOnce()
	{
		scene.stubModel(1, 1);
		scene.stubModel(3, 3);
		scene.stubAnimation(10606, 5);
		final ActiveBeam b = beam(definition("BEAM", "FADE"));
		b.start();
		final int[] done = {0};
		assertTrue(b.removeWithExit(() -> done[0]++));
		assertTrue(b.isRemoved());
		assertTrue(b.isExiting());
		assertFalse(b.isPlaced());
		assertEquals("the layer without an exit is gone, the other is still playing", 1, scene.registered.size());
		assertEquals(1, b.layerCount());

		scene.registered.iterator().next().tick(5); // the exit finishes
		assertEquals(0, done[0]);
		scene.tick();
		assertTrue(scene.registered.isEmpty());
		assertEquals(0, b.layerCount());
		assertFalse(b.isExiting());
		assertEquals(1, done[0]);
	}

	@Test
	public void removeWithExitWithoutExitLayersIsImmediate()
	{
		scene.stubModel(1, 1);
		final ActiveBeam b = beam(definition("BEAM"));
		b.start();
		final int[] done = {0};
		assertFalse(b.removeWithExit(() -> done[0]++));
		assertTrue(scene.registered.isEmpty());
		assertFalse(b.isExiting());
		assertEquals(0, done[0]);
		assertFalse("a second removal is a no-op", b.removeWithExit(() -> done[0]++));
	}

	@Test
	public void removeWithExitWhileStreamingNeverAppears()
	{
		scene.stubAnimation(10606, 5);
		final ModelData md = MockScene.modelData(new short[]{3});
		final int[] calls = {0};
		when(scene.client.loadModelData(3)).thenAnswer(inv -> ++calls[0] < 2 ? null : md);
		final ActiveBeam b = beam(definition("FADE"));
		b.start();
		assertFalse(b.removeWithExit(() ->
		{
		}));
		scene.tick();
		assertTrue(scene.registered.isEmpty());
		assertTrue(scene.queued.isEmpty());
		assertFalse(b.isPlaced());
	}

	@Test
	public void removeCutsAnExitShortAndSwallowsItsCallback()
	{
		scene.stubModel(3, 3);
		scene.stubAnimation(10606, 5);
		final ActiveBeam b = beam(definition("FADE"));
		b.start();
		final int[] done = {0};
		assertTrue(b.removeWithExit(() -> done[0]++));
		final RuneLiteObjectController c = scene.registered.iterator().next();
		b.remove();
		assertTrue(scene.registered.isEmpty());
		assertEquals(0, b.layerCount());
		assertFalse(b.isExiting());

		c.tick(5); // the exit "finishes" on the already-unregistered layer
		scene.tick();
		assertEquals("no callback for a beam that was cut short", 0, done[0]);
		assertTrue(scene.registered.isEmpty());
		verify(scene.client, times(1)).removeRuneLiteObject(c);
	}

	@Test
	public void halfCycleOverlayIsASecondControllerHalfALoopAhead()
	{
		scene.stubModel(5, 1);
		scene.stubAnimation(9260, 20);
		final BeamDefinition d = definition("FLAME");
		d.layers.get(0).startPct = 25;
		d.layers.get(0).faceOffset = 300;
		d.layers.get(0).spinSpeed = 4;
		final ActiveBeam b = beam(d);
		b.start();
		assertTrue(b.isPlaced());
		assertEquals("one layer, two objects", 2, b.layerCount());
		assertEquals(2, scene.registered.size());
		verify(scene.client, times(1)).loadModelData(5); // built and lit once, drawn twice

		final LayerController[] pair = scene.registered.toArray(new LayerController[0]);
		final LayerController main = pair[0];
		final LayerController overlay = pair[1];
		assertEquals("recipe 10 + layer 25 = 35% of 20 frames", 7, main.getAnimationController().getFrame());
		assertEquals("+50% for the overlay", 17, overlay.getAnimationController().getFrame());
		assertSame(main.getAnimationController().getAnimation(), overlay.getAnimationController().getAnimation());
		assertEquals(main.getX(), overlay.getX());
		assertEquals(main.getY(), overlay.getY());
		assertEquals(main.getZ(), overlay.getZ());
		assertEquals(main.getWorldView(), overlay.getWorldView());
		assertEquals(300, main.getOrientation());
		assertEquals(300, overlay.getOrientation());
		assertEquals(main.getRadius(), overlay.getRadius());
		main.tick(1);
		overlay.tick(1);
		assertEquals("same spin", main.getOrientation(), overlay.getOrientation());
		assertEquals(304, overlay.getOrientation());
	}

	@Test
	public void overlayGoesWithItsLayerOnRemove()
	{
		scene.stubModel(5, 1);
		scene.stubAnimation(9260, 20);
		final ActiveBeam b = beam(definition("FLAME"));
		b.start();
		assertEquals(2, scene.registered.size());
		b.remove();
		assertTrue(scene.registered.isEmpty());
		assertEquals(0, b.layerCount());
		verify(scene.client, times(2)).removeRuneLiteObject(any());
	}

	@Test
	public void overlayDeactivatesAtOnceWhileItsLayerPlaysTheExit()
	{
		scene.stubModel(5, 1);
		scene.stubAnimation(9260, 20);
		final Animation exitAnim = scene.stubAnimation(10606, 5);
		final ActiveBeam b = beam(definition("FLAME_FADE"));
		b.start();
		final LayerController main = (LayerController) scene.registered.iterator().next();
		final int[] done = {0};
		assertTrue(b.removeWithExit(() -> done[0]++));
		assertEquals("the overlay is gone, the layer itself is still playing its exit", 1, scene.registered.size());
		assertSame(main, scene.registered.iterator().next());
		assertEquals(1, b.layerCount());
		assertSame(exitAnim, main.getAnimationController().getAnimation());
		assertTrue(b.isExiting());

		main.tick(5);
		scene.tick();
		assertTrue(scene.registered.isEmpty());
		assertEquals(0, b.layerCount());
		assertFalse(b.isExiting());
		assertEquals(1, done[0]);
	}

	/** The frame an overlay copy starts on for FLAME (recipe 10% + 50% of 20 frames); a base copy starts on 2. */
	private static final int FLAME_OVERLAY_FRAME = 12;
	private static final int FLAME_BASE_FRAME = 2;

	private static boolean isOverlayCopy(LayerController c)
	{
		return c.getAnimationController() != null && c.getAnimationController().getFrame() == FLAME_OVERLAY_FRAME;
	}

	/**
	 * Base copies first, overlays after - and overlays REGISTER last: two flames and a beam are three base
	 * copies, then both flames' overlays. The beam is registered before either overlay: if the pool ever
	 * runs short, an overlay is the first thing to go.
	 */
	@Test
	public void overlaysAreGrantedAfterEveryBaseCopyAndRegisteredLast()
	{
		scene.stubModel(1, 1);
		scene.stubModel(5, 1);
		scene.stubAnimation(9260, 20);
		final ActiveBeam b = beam(definition("FLAME", "FLAME", "BEAM"));
		b.start();
		assertEquals(5, b.layerCount());
		assertEquals(5, scene.registered.size());
		verify(scene.client, times(2)).loadModelData(5);
		verify(scene.client, times(1)).loadModelData(1);
		final LayerController[] five = scene.registered.toArray(new LayerController[0]);
		assertEquals("the first flame's base copy", FLAME_BASE_FRAME, five[0].getAnimationController().getFrame());
		assertEquals("the second flame's base copy", FLAME_BASE_FRAME, five[1].getAnimationController().getFrame());
		assertEquals("the beam, which has no animation at all", null, five[2].getAnimationController());
		assertEquals("then, last, the first flame's overlay", FLAME_OVERLAY_FRAME, five[3].getAnimationController().getFrame());
		assertEquals("and the second's", FLAME_OVERLAY_FRAME, five[4].getAnimationController().getFrame());
		assertTrue(isOverlayCopy(five[3]));
		assertTrue(isOverlayCopy(five[4]));
		assertFalse(isOverlayCopy(five[1]));
	}

	/** An overlay effect that finds the pool spent keeps its copies and loses the overlay (OVERLAY DROP). */
	@Test
	public void anOverlayLayerThatFitsOnlyWithoutItsOverlayLosesTheOverlayNotTheLayer()
	{
		scene.stubModel(1, 1);
		scene.stubModel(5, 1);
		scene.stubAnimation(9260, 20);
		final String[] names = new String[8];
		Arrays.fill(names, "BEAM");
		names[7] = "FLAME";
		final BeamDefinition d = definition(names);
		for (int i = 0; i < 7; i++)
		{
			d.layers.get(i).count = 8;
		}
		d.layers.get(7).count = 4; // 56 + 4 = 60: every copy draws, no overlay fits
		final ActiveBeam b = beam(d);
		b.start();
		assertEquals(ObjectBudget.POOL, b.layerCount());
		assertEquals(ObjectBudget.POOL, scene.registered.size());
		verify(scene.client, times(1)).loadModelData(5);
		final LayerController[] all = scene.registered.toArray(new LayerController[0]);
		assertEquals("the flame's last copy is the sixtieth object", FLAME_BASE_FRAME,
			all[ObjectBudget.POOL - 1].getAnimationController().getFrame());
		for (LayerController c : all)
		{
			assertFalse("no overlay copy anywhere", isOverlayCopy(c));
		}
	}

	/**
	 * A trio on the pile ring and an overlay effect: the flame's base copy registers FIRST whichever layer it is,
	 * then the three riders, and the overlay copy last.
	 */
	@Test
	public void aTrioAndAnOverlayEffectRegisterCentreFirstThenTheTrioThenTheOverlayCopy()
	{
		scene.stubModel(7, 1);
		scene.stubModel(5, 1);
		scene.stubAnimation(9260, 20);
		final BeamDefinition d = definition("PET", "FLAME");
		d.layers.get(0).count = 3;
		d.layers.get(0).orbitRadius = BeamLayer.DEFAULT_RING_RADIUS;
		final ActiveBeam b = beam(d);
		b.start();
		assertEquals(5, b.layerCount());
		assertEquals(5, scene.registered.size());
		verify(scene.client, times(1)).loadModelData(7);
		verify(scene.client, times(1)).loadModelData(5);
		final LayerController[] five = scene.registered.toArray(new LayerController[0]);
		assertEquals("the flame's base copy first, on the centre, though it is the second layer", 0, five[0].getOrbitRadius());
		assertEquals(FLAME_BASE_FRAME, five[0].getAnimationController().getFrame());
		assertFalse(isOverlayCopy(five[0]));
		for (int k = 1; k < 4; k++)
		{
			assertEquals("then the trio, in order", TRIO_PHASES[k - 1], five[k].getOrbitPhase());
			assertEquals(BeamLayer.DEFAULT_RING_RADIUS, five[k].getOrbitRadius());
			assertEquals("riders carry the rider radius", BeamLayer.RIDER_RADIUS, five[k].getRadius());
		}
		assertTrue("and the overlay copy last", isOverlayCopy(five[4]));

		// The other way round: the same registration order.
		scene.registered.clear();
		final BeamDefinition flipped = definition("FLAME", "PET");
		flipped.layers.get(1).count = 3;
		flipped.layers.get(1).orbitRadius = BeamLayer.DEFAULT_RING_RADIUS;
		final ActiveBeam f = beam(flipped);
		f.start();
		assertEquals(5, f.layerCount());
		final LayerController[] again = scene.registered.toArray(new LayerController[0]);
		assertEquals("the flame's base copy first", FLAME_BASE_FRAME, again[0].getAnimationController().getFrame());
		assertEquals(0, again[0].getOrbitRadius());
		for (int k = 1; k < 4; k++)
		{
			assertEquals("then the whole trio", TRIO_PHASES[k - 1], again[k].getOrbitPhase());
			assertFalse(isOverlayCopy(again[k]));
		}
		assertTrue("and the overlay copy last", isOverlayCopy(again[4]));
	}

	@Test
	public void removeWithExitAfterAOneShotLayerRemovedItselfIsImmediate()
	{
		scene.stubModel(6, 1);
		scene.stubAnimation(9260, 5);
		scene.stubAnimation(10606, 5);
		final ActiveBeam b = beam(definition("ONE_SHOT_FADE"));
		b.start();
		final RuneLiteObjectController c = scene.registered.iterator().next();
		c.tick(5); // the one-shot idle finishes...
		scene.tick(); // ...and its deferred deactivate runs
		assertTrue(scene.registered.isEmpty());

		final int[] done = {0};
		assertFalse(b.removeWithExit(() -> done[0]++));
		assertEquals(0, b.layerCount());
		assertFalse(b.isExiting());
		assertTrue(b.isRemoved());
		assertTrue(scene.queued.isEmpty());
		assertEquals(0, done[0]);
		verify(scene.client, never()).loadAnimation(10606);
		verify(scene.client, times(1)).removeRuneLiteObject(c);
	}

	@Test
	public void orbitAndWalkReachTheLayerController()
	{
		scene.stubModel(7, 1);
		scene.stubAnimation(9260, 20);
		final Animation walk = scene.stubAnimation(800, 10);
		final BeamDefinition d = definition("PET");
		d.layers.get(0).orbitRadius = 999; // from disk: normalize clamps it to the widest ring
		d.layers.get(0).orbitSpeed = 8;
		d.layers.get(0).faceOffset = 100;
		final ActiveBeam b = beam(d);
		b.start();
		assertTrue(b.isShowing());
		final LayerController c = (LayerController) scene.registered.iterator().next();
		assertEquals(LayerController.MAX_ORBIT_RADIUS, c.getOrbitRadius());
		assertEquals(8, c.getOrbitSpeed());
		assertEquals(0, c.getOrbitPhase());
		assertEquals("starts south of the tile centre", tile.getX(), c.getX());
		assertEquals(tile.getY() - LayerController.MAX_ORBIT_RADIUS, c.getY());
		assertEquals(-100, c.getZ());
		assertEquals("heading west plus the faceOffset", 612, c.getOrientation());
		assertSame("the walk stands in for the idle", walk, c.getAnimationController().getAnimation());
		assertTrue(c.isWalking());
		assertEquals("a rider's draw radius, whatever the recipe says", BeamLayer.RIDER_RADIUS, c.getRadius());
		assertEquals(512, c.getOrbitRadius());
		advance(64, c);
		assertEquals(tile.getX() - LayerController.MAX_ORBIT_RADIUS, c.getX());
		assertEquals(tile.getY(), c.getY());
		assertEquals(1024 + 100, c.getOrientation());
	}

	/** The saved layer's clamp and the renderer's must be the same number, or one of them is a lie. */
	@Test
	public void theSavedOrbitBoundAndTheRenderersAreTheSame()
	{
		assertEquals(BeamLayer.MAX_ORBIT_RADIUS, LayerController.MAX_ORBIT_RADIUS);
	}

	@Test
	public void theOrbitPhaseReachesTheLayerControllerAndSpacesLayersOut()
	{
		scene.stubModel(7, 1);
		scene.stubAnimation(9260, 20);
		scene.stubAnimation(800, 10);
		final BeamDefinition d = definition("PET", "PET");
		for (BeamLayer l : d.layers)
		{
			l.orbitRadius = 40;
			l.orbitSpeed = 8;
		}
		d.layers.get(1).orbitPhase = 1024; // the far side of the same circle
		beam(d).start();
		final LayerController[] pair = scene.registered.toArray(new LayerController[0]);
		assertEquals(2, pair.length);
		assertEquals(0, pair[0].getOrbitPhase());
		assertEquals(1024, pair[1].getOrbitPhase());
		assertEquals(tile.getY() - 40, pair[0].getY());
		assertEquals("half a lap round: the opposite side of the tile", tile.getY() + 40, pair[1].getY());
		advance(64, pair[0], pair[1]);
		assertEquals(tile.getX() - 40, pair[0].getX());
		assertEquals(tile.getX() + 40, pair[1].getX());
	}

	@Test
	public void orbitWalkOffKeepsTheIdleOnTheOrbit()
	{
		scene.stubModel(7, 1);
		final Animation idle = scene.stubAnimation(9260, 20);
		scene.stubAnimation(800, 10);
		final BeamDefinition d = definition("PET");
		d.layers.get(0).orbitRadius = 40;
		d.layers.get(0).orbitSpeed = -8;
		d.layers.get(0).orbitWalk = false;
		beam(d).start();
		final LayerController c = (LayerController) scene.registered.iterator().next();
		assertSame(idle, c.getAnimationController().getAnimation());
		assertFalse(c.isWalking());
		assertEquals(tile.getY() - 40, c.getY());
		verify(scene.client, never()).loadAnimation(800);
	}

	@Test
	public void layerWithoutAnOrbitStaysOnTheCentreAsBefore()
	{
		scene.stubModel(7, 1);
		final Animation idle = scene.stubAnimation(9260, 20);
		scene.stubAnimation(800, 10);
		beam(definition("PET")).start();
		final LayerController c = (LayerController) scene.registered.iterator().next();
		assertEquals(0, c.getOrbitRadius());
		assertSame("no orbit: the idle, even though the recipe has a walk", idle, c.getAnimationController().getAnimation());
		c.tick(64);
		assertEquals(tile.getX(), c.getX());
		assertEquals(tile.getY(), c.getY());
	}

	// ---------------------------------------------------------------- count copies

	/** The copies' phases: {@code (orbitPhase + k * 2048 / count) & 2047} - for three, 0, 682 and 1365. */
	private static final int[] TRIO_PHASES = {0, 682, 1365};
	/**
	 * Four copies of one rider, a spoke apart on the wide ring - the ring size the D1 footprint windows were
	 * measured with (live 2026-09-07). Not {@link BeamLayer#MAX_COUNT}, which is the outer lane's eight places
	 * since the slot rings (J1).
	 */
	private static final int QUARTET = 4;

	/** The three parked copies of one layer on the pile ring: one model, three objects, a third of the ring apart. */
	@Test
	public void aCountThreeLayerRegistersThreeCopiesParkedRoundTheDefaultRing()
	{
		scene.stubModel(7, 1);
		final Animation idle = scene.stubAnimation(9260, 20);
		scene.stubAnimation(800, 10);
		final BeamDefinition d = definition("PET");
		d.layers.get(0).count = 3;
		d.layers.get(0).orbitRadius = BeamLayer.DEFAULT_RING_RADIUS;
		final ActiveBeam b = beam(d);
		b.start();
		assertTrue(b.isShowing());
		assertEquals("one layer, three objects", 3, b.layerCount());
		assertEquals(3, scene.registered.size());
		verify(scene.client, times(1)).loadModelData(7); // built and lit once, drawn three times

		final LayerController[] copies = scene.registered.toArray(new LayerController[0]);
		for (int k = 0; k < 3; k++)
		{
			final LayerController c = copies[k];
			assertEquals("copy " + k + ": (0 + " + k + " * 2048 / 3) & 2047", TRIO_PHASES[k], c.getOrbitPhase());
			assertEquals("copy " + k + " stands on the default ring", BeamLayer.DEFAULT_RING_RADIUS, c.getOrbitRadius());
			assertEquals("parked: no speed", 0, c.getOrbitSpeed());
			assertEquals(tile.getX() + LayerController.orbitOffsetX(BeamLayer.DEFAULT_RING_RADIUS, TRIO_PHASES[k]), c.getX());
			assertEquals(tile.getY() + LayerController.orbitOffsetY(BeamLayer.DEFAULT_RING_RADIUS, TRIO_PHASES[k]), c.getY());
			assertEquals(-100, c.getZ());
			assertSame("parked copies idle, they do not walk", idle, c.getAnimationController().getAnimation());
			assertFalse(c.isWalking());
		}
		assertEquals("the first copy is due south of the centre", tile.getY() - BeamLayer.DEFAULT_RING_RADIUS, copies[0].getY());
		assertTrue("copies never stack on one point", copies[0].getX() != copies[1].getX() || copies[0].getY() != copies[1].getY());
		assertTrue(copies[1].getX() != copies[2].getX() || copies[1].getY() != copies[2].getY());
		assertTrue(copies[0].getX() != copies[2].getX() || copies[0].getY() != copies[2].getY());
		verify(scene.client, never()).loadAnimation(800);
	}

	/** With a speed the copies chase each other round the ring, still spaced, all walking, on the one clock. */
	@Test
	public void copiesOrbitSpacedWhenTheLayerHasASpeed()
	{
		scene.stubModel(7, 1);
		scene.stubAnimation(9260, 20);
		final Animation walk = scene.stubAnimation(800, 10);
		final BeamDefinition d = definition("PET");
		d.layers.get(0).count = 3;
		d.layers.get(0).orbitRadius = BeamLayer.DEFAULT_RING_RADIUS;
		d.layers.get(0).orbitSpeed = 8;
		d.layers.get(0).orbitPhase = 100;
		beam(d).start();
		final LayerController[] copies = scene.registered.toArray(new LayerController[0]);
		assertEquals(3, copies.length);
		for (int k = 0; k < 3; k++)
		{
			final LayerController c = copies[k];
			assertEquals("the layer's phase plus the copy's share of the turn", 100 + TRIO_PHASES[k], c.getOrbitPhase());
			assertEquals(BeamLayer.DEFAULT_RING_RADIUS, c.getOrbitRadius());
			assertEquals(8, c.getOrbitSpeed());
			assertSame("moving copies walk", walk, c.getAnimationController().getAnimation());
			assertTrue(c.isWalking());
		}
		advance(64, copies);
		for (int k = 0; k < 3; k++)
		{
			assertEquals("a quarter lap on, facing the tangent", (100 + TRIO_PHASES[k] + 512 + 512) & 2047, copies[k].getOrientation());
		}
		assertTrue(copies[0].getOrientation() != copies[1].getOrientation());
		assertTrue(copies[1].getOrientation() != copies[2].getOrientation());
	}

	/** A layer's radius is the ring every copy stands on: any radius from 20 to 512, as it was saved. */
	@Test
	public void aLayersRadiusIsTheRingForEveryCopy()
	{
		scene.stubModel(7, 1);
		scene.stubAnimation(9260, 20);
		scene.stubAnimation(800, 10);
		final BeamDefinition d = definition("PET");
		d.layers.get(0).count = 2;
		d.layers.get(0).orbitRadius = 56;
		beam(d).start();
		final LayerController[] copies = scene.registered.toArray(new LayerController[0]);
		assertEquals(2, copies.length);
		assertEquals(56, copies[0].getOrbitRadius());
		assertEquals(56, copies[1].getOrbitRadius());
		assertEquals(0, copies[0].getOrbitPhase());
		assertEquals("two copies: opposite sides", 1024, copies[1].getOrbitPhase());
		assertEquals(tile.getY() - 56, copies[0].getY());
		assertEquals(tile.getY() + 56, copies[1].getY());

		scene.registered.clear();
		final BeamDefinition wide = definition("PET");
		wide.layers.get(0).count = 2;
		wide.layers.get(0).orbitRadius = 100;
		beam(wide).start();
		final LayerController[] around = scene.registered.toArray(new LayerController[0]);
		assertEquals(2, around.length);
		assertEquals(100, around[0].getOrbitRadius());
		assertEquals(100, around[1].getOrbitRadius());
		assertEquals("south of the centre", tile.getY() - 100, around[0].getY());
		assertEquals(tile.getY() + 100, around[1].getY());
		assertEquals("the ground height of the neighbour it stands on", -100, around[0].getZ());
	}

	/** Riders of different rings stand at their own ring's radius: 40, 96, 256 and 512 all reach the renderer as saved. */
	@Test
	public void ridersOfSeveralRingsStandAtTheirOwnRingsRadius()
	{
		scene.stubModel(7, 1);
		scene.stubModel(2, 2);
		scene.stubAnimation(9260, 20);
		scene.stubAnimation(800, 10);
		final BeamDefinition d = definition("PET", "PET", "PET", "PET");
		final int[] radii = {40, 96, 256, 512};
		for (int i = 0; i < radii.length; i++)
		{
			d.layers.get(i).orbitRadius = radii[i];
			d.layers.get(i).orbitSpeed = 8;
			d.layers.get(i).count = i + 1;
		}
		beam(d).start();
		final LayerController[] all = scene.registered.toArray(new LayerController[0]);
		assertEquals(1 + 2 + 3 + 4, all.length);
		int k = 0;
		for (int i = 0; i < radii.length; i++)
		{
			for (int c = 0; c <= i; c++)
			{
				assertEquals("ring " + (i + 1) + " copy " + c, radii[i], all[k].getOrbitRadius());
				assertEquals("a rider's draw radius, whatever the ring", BeamLayer.RIDER_RADIUS, all[k].getRadius());
				k++;
			}
		}
		assertEquals("the widest ring's first copy starts due south of the tile", tile.getY() - 512,
			all[all.length - 4].getY());
	}

	/** count 2 with a half-cycle overlay, alone on the pile ring: two copies then their two overlays. */
	@Test
	public void aCountTwoOverlayLayerAloneCostsFourObjectsBaseCopiesBeforeOverlays()
	{
		scene.stubModel(5, 1);
		scene.stubAnimation(9260, 20);
		final BeamDefinition d = definition("FLAME");
		d.layers.get(0).count = 2;
		d.layers.get(0).orbitRadius = BeamLayer.DEFAULT_RING_RADIUS;
		final ActiveBeam b = beam(d);
		b.start();
		assertEquals("two copies, each with its overlay", 4, b.layerCount());
		assertEquals(4, scene.registered.size());
		verify(scene.client, times(1)).loadModelData(5); // built and lit once, drawn four times

		final LayerController[] four = scene.registered.toArray(new LayerController[0]);
		// Every base copy first, then the overlay of each: an overlay shares its base copy's point of the ring.
		assertEquals(0, four[0].getOrbitPhase());
		assertEquals(1024, four[1].getOrbitPhase());
		assertEquals(0, four[2].getOrbitPhase());
		assertEquals(1024, four[3].getOrbitPhase());
		for (LayerController c : four)
		{
			assertEquals(BeamLayer.DEFAULT_RING_RADIUS, c.getOrbitRadius());
		}
		assertEquals("recipe 10 + layer 0 = 10% of 20 frames", FLAME_BASE_FRAME, four[0].getAnimationController().getFrame());
		assertEquals(FLAME_BASE_FRAME, four[1].getAnimationController().getFrame());
		assertEquals("+50% for the overlays", FLAME_OVERLAY_FRAME, four[2].getAnimationController().getFrame());
		assertEquals(FLAME_OVERLAY_FRAME, four[3].getAnimationController().getFrame());
		assertEquals(four[0].getX(), four[2].getX());
		assertEquals(four[0].getY(), four[2].getY());
		assertEquals(four[1].getX(), four[3].getX());
		assertEquals(four[1].getY(), four[3].getY());
		assertTrue("the second copy stands elsewhere on the ring", four[0].getY() != four[1].getY());
	}

	/** count 2 with a half-cycle overlay beside a beam, on a tile full of scenery: both copies AND both overlays draw. */
	@Test
	public void aCountTwoOverlayLayerBesideAnotherLayerKeepsItsCopiesAndItsOverlays()
	{
		scene.stubModel(5, 1);
		scene.stubModel(1, 1);
		scene.stubAnimation(9260, 20);
		scenery(50, 50, 5);
		final BeamDefinition d = definition("FLAME", "BEAM");
		d.layers.get(0).count = 2;
		final ActiveBeam b = beam(d);
		b.start();
		assertEquals("two flame copies, the beam and the two overlays", 5, b.layerCount());
		assertEquals(5, scene.registered.size());
		verify(scene.client, times(1)).loadModelData(5);
		verify(scene.client, times(1)).loadModelData(1);
		final LayerController[] five = scene.registered.toArray(new LayerController[0]);
		assertEquals(0, five[0].getOrbitPhase());
		assertEquals(1024, five[1].getOrbitPhase());
		assertEquals(FLAME_BASE_FRAME, five[0].getAnimationController().getFrame());
		assertEquals(FLAME_BASE_FRAME, five[1].getAnimationController().getFrame());
		assertEquals("the beam, on the centre", 0, five[2].getOrbitRadius());
		assertEquals(null, five[2].getAnimationController());
		assertTrue(isOverlayCopy(five[3]));
		assertTrue(isOverlayCopy(five[4]));
	}

	/**
	 * Three centre pieces and a trio on the pile ring all draw, and a centre piece after the trio still
	 * registers BEFORE the riders (centre pieces first, whatever the layer order).
	 */
	@Test
	public void centrePiecesRegisterBeforeRidersWhateverTheLayerOrder()
	{
		scene.stubModel(2, 2);
		scene.stubModel(7, 1);
		scene.stubModel(1, 1);
		scene.stubAnimation(9260, 20);
		scene.stubAnimation(800, 10);
		final BeamDefinition d = definition("ORB", "PET", "BEAM", "ORB");
		d.layers.get(1).count = 3;
		d.layers.get(1).orbitRadius = BeamLayer.DEFAULT_RING_RADIUS;
		final ActiveBeam b = beam(d);
		b.start();
		assertEquals(6, b.layerCount());
		verify(scene.client, times(2)).loadModelData(2);
		verify(scene.client, times(1)).loadModelData(7);
		verify(scene.client, times(1)).loadModelData(1);
		final LayerController[] five = scene.registered.toArray(new LayerController[0]);
		for (int i = 0; i < 3; i++)
		{
			assertEquals("the three centre pieces first, in layer order", 0, five[i].getOrbitRadius());
			assertEquals(tile.getX(), five[i].getX());
			assertEquals(tile.getY(), five[i].getY());
		}
		assertEquals(null, five[0].getAnimationController()); // ORB
		assertEquals(null, five[1].getAnimationController()); // BEAM
		assertEquals(null, five[2].getAnimationController()); // ORB
		for (int k = 3; k < 6; k++)
		{
			assertEquals("then the PET copies, on their own spokes", BeamLayer.DEFAULT_RING_RADIUS, five[k].getOrbitRadius());
			assertEquals(TRIO_PHASES[k - 3], five[k].getOrbitPhase());
		}
	}

	/** A copy the pool has no room for is refused on its own: the layers after it that fit still draw. */
	@Test
	public void aCopyWithNoRoomInThePoolIsRefusedOnItsOwnAndTheRestDraw()
	{
		scene.stubModel(1, 1);
		scene.stubModel(7, 1);
		scene.stubModel(2, 2);
		scene.stubAnimation(9260, 20);
		final BeamDefinition d = definition("BEAM", "BEAM", "BEAM", "BEAM", "BEAM", "BEAM", "BEAM", "PET", "ORB");
		for (int i = 0; i < 7; i++)
		{
			d.layers.get(i).count = 8;
		}
		d.layers.get(7).count = 3;
		d.layers.get(7).orbitRadius = BeamLayer.DEFAULT_RING_RADIUS;
		d.layers.get(8).count = 3;
		final ActiveBeam b = beam(d);
		b.start();
		assertEquals("59 centre copies and the first of the 3 riders: the other two have no room", ObjectBudget.POOL,
			b.layerCount());
		verify(scene.client, times(7)).loadModelData(1);
		verify(scene.client, times(1)).loadModelData(7);
		verify(scene.client, times(1)).loadModelData(2);
		final LayerController[] all = scene.registered.toArray(new LayerController[0]);
		assertEquals("ORB, a centre piece after the trio, registers before it", 0, all[58].getOrbitRadius());
		assertEquals(null, all[58].getAnimationController());
		assertEquals("the one rider that fits keeps the first spoke of a trio", TRIO_PHASES[0], all[59].getOrbitPhase());
		assertEquals(BeamLayer.DEFAULT_RING_RADIUS, all[59].getOrbitRadius());
	}

	@Test
	public void aCountFromDiskIsClampedBeforeItIsCharged()
	{
		scene.stubModel(7, 1);
		scene.stubAnimation(9260, 20);
		final BeamDefinition d = definition("PET");
		d.layers.get(0).count = 99;
		final ActiveBeam b = beam(d);
		b.start();
		// 99 is clamped to MAX_COUNT (8, the outer lane's places), which the pool takes whole.
		assertEquals("99 copies is MAX_COUNT copies", BeamLayer.MAX_COUNT, b.layerCount());
		assertEquals(BeamLayer.MAX_COUNT, scene.registered.size());

		scene.registered.clear();
		final BeamDefinition none = definition("PET");
		none.layers.get(0).count = 0;
		beam(none).start();
		assertEquals("0 copies is one copy, on the centre", 1, scene.registered.size());
		assertEquals(0, ((LayerController) scene.registered.iterator().next()).getOrbitRadius());
	}

	@Test
	public void everyCopyPlaysTheExitAndTheOverlaysGoAtOnce()
	{
		scene.stubModel(5, 1);
		scene.stubAnimation(9260, 20);
		final Animation exitAnim = scene.stubAnimation(10606, 5);
		final BeamDefinition d = definition("FLAME_FADE");
		d.layers.get(0).count = 2;
		final ActiveBeam b = beam(d);
		b.start();
		assertEquals(4, scene.registered.size());
		final LayerController[] four = scene.registered.toArray(new LayerController[0]);
		final int[] done = {0};
		assertTrue(b.removeWithExit(() -> done[0]++));
		assertEquals("both main copies play the exit, both overlays are gone", 2, scene.registered.size());
		assertEquals(2, b.layerCount());
		assertTrue("the base copies registered first", scene.registered.contains(four[0]));
		assertTrue(scene.registered.contains(four[1]));
		assertSame(exitAnim, four[0].getAnimationController().getAnimation());
		assertSame(exitAnim, four[1].getAnimationController().getAnimation());
		assertTrue(b.isExiting());

		four[0].tick(5);
		four[1].tick(5);
		scene.tick();
		assertTrue(scene.registered.isEmpty());
		assertEquals(0, b.layerCount());
		assertFalse(b.isExiting());
		assertEquals("one callback once the last copy has gone", 1, done[0]);
	}

	// ---------------------------------------------------------------- registration order, draw radii, occupancy, the epoch

	/** Centre pieces first (layer order), then riders (layer order), then every overlay copy - whatever the layer order. */
	@Test
	public void registrationOrderIsCentrePiecesThenRidersThenOverlays()
	{
		scene.stubModel(5, 1);
		scene.stubModel(7, 1);
		scene.stubModel(1, 1);
		scene.stubAnimation(9260, 20);
		final BeamDefinition d = definition("PET", "FLAME", "BEAM");
		d.layers.get(0).count = 2;
		d.layers.get(0).orbitRadius = BeamLayer.DEFAULT_RING_RADIUS;
		final ActiveBeam b = beam(d);
		b.start();
		assertEquals("2 riders + flame + beam + the flame's overlay", 5, b.layerCount());
		final LayerController[] five = scene.registered.toArray(new LayerController[0]);
		assertEquals("the flame's base copy: a centre piece, first", FLAME_BASE_FRAME, five[0].getAnimationController().getFrame());
		assertEquals(0, five[0].getOrbitRadius());
		assertEquals("the beam: the second centre piece", null, five[1].getAnimationController());
		assertEquals(0, five[1].getOrbitRadius());
		assertEquals("then the riders, on their spokes", BeamLayer.DEFAULT_RING_RADIUS, five[2].getOrbitRadius());
		assertEquals(0, five[2].getOrbitPhase());
		assertEquals(BeamLayer.DEFAULT_RING_RADIUS, five[3].getOrbitRadius());
		assertEquals(1024, five[3].getOrbitPhase());
		assertEquals("and the overlay last", FLAME_OVERLAY_FRAME, five[4].getAnimationController().getFrame());
		assertTrue(isOverlayCopy(five[4]));
	}

	/**
	 * Draw radii are not the recipe's, the NPC's or the scale's to grow: a rider registers with 20 on either
	 * ring, a centre piece with its recipe radius capped at 60, and nothing ever draws its front tiles first.
	 */
	@Test
	public void ridersRegisterWithTheRiderRadiusAndCentrePiecesAtMostSixtyNeverFront()
	{
		scene.stubModel(8, 1);
		scene.stubModel(9, 1);
		scene.stubModel(1, 1);
		final BeamDefinition d = definition("BIG", "OGRE", "BEAM", "BIG", "OGRE");
		d.layers.get(0).scalePct = 300;
		d.layers.get(3).orbitRadius = 128;
		d.layers.get(3).scalePct = 300;
		d.layers.get(4).orbitRadius = 40;
		d.layers.get(4).count = 2;
		final ActiveBeam b = beam(d);
		b.start();
		assertEquals(6, b.layerCount());
		final LayerController[] six = scene.registered.toArray(new LayerController[0]);
		assertEquals("BIG on the centre: 60, scale 300% ignored", BeamLayer.CENTRE_RADIUS, six[0].getRadius());
		assertEquals("a size-2 NPC on the centre: 60, not the actor formula's 124", 60, six[1].getRadius());
		assertEquals("the plain beam: 60", 60, six[2].getRadius());
		assertEquals("BIG on the wide ring: a rider", BeamLayer.RIDER_RADIUS, six[3].getRadius());
		assertEquals("the NPC on the pile ring: a rider", 20, six[4].getRadius());
		assertEquals(20, six[5].getRadius());
		for (LayerController c : six)
		{
			assertFalse("front tiles first costs the faced tile and buys nothing", c.isDrawFrontTilesFirst());
		}
	}

	/**
	 * Occupancy no longer matters: scenery on every tile, a full tile, the player at the drop and a drop at the
	 * scene's corner all register the whole beam, because the client has no per-tile limit since 1.13.
	 */
	@Test
	public void sceneryActorsAndTheSceneEdgeCostNothing()
	{
		scene.stubModel(1, 1);
		scene.stubModel(2, 2);
		scenery(50, 50, 5);
		scenery(50, 51, 5);
		scenery(49, 50, 5);
		scenery(51, 50, 5);
		playerOn(50, 50);
		final ActiveBeam b = beam(definition("BEAM", "ORB", "BEAM", "ORB", "BEAM", "ORB"));
		b.start();
		assertEquals(6, b.layerCount());
		verify(scene.client, times(3)).loadModelData(1);
		verify(scene.client, times(3)).loadModelData(2);

		final LocalPoint corner = LocalPoint.fromScene(0, 0, wv);
		final ActiveBeam edge = new ActiveBeam(scene.client, scene.clientThread, scene.itemManager, resolver,
			definition("BEAM", "ORB", "BEAM", "ORB", "BEAM", "ORB"), corner, 0, -1, ObjectBudget.POOL, 0);
		edge.start();
		assertEquals("a drop at the scene's corner draws the same", 6, edge.layerCount());
	}

	/** A parked quartet on the wide ring keeps every spoke whatever stands on the neighbours. */
	@Test
	public void aParkedAroundRiderKeepsEverySpokeWhateverStandsOnItsNeighbour()
	{
		scene.stubModel(7, 1);
		scene.stubAnimation(9260, 20);
		scenery(49, 50, 5);
		final BeamDefinition d = definition("PET");
		d.layers.get(0).count = 4;
		d.layers.get(0).orbitRadius = 128;
		final ActiveBeam b = beam(d);
		b.start();
		assertEquals(4, b.layerCount());
		final LayerController[] four = scene.registered.toArray(new LayerController[0]);
		assertEquals("south", 0, four[0].getOrbitPhase());
		assertEquals("west, over the full tile", 512, four[1].getOrbitPhase());
		assertEquals("north", 1024, four[2].getOrbitPhase());
		assertEquals("east", 1536, four[3].getOrbitPhase());
		assertEquals("the south copy stands on the south neighbour", tile.getY() - 128, four[0].getY());
		assertEquals("the east copy stands on the east neighbour", tile.getX() + 128, four[3].getX());
	}

	/** Two turning quartets on the wide ring both draw whole: no neighbour can run out of anything. */
	@Test
	public void aTurningWideRingDrawsEveryRiderOverFullNeighbours()
	{
		scene.stubModel(7, 1);
		scene.stubAnimation(9260, 20);
		scene.stubAnimation(800, 10);
		scenery(49, 50, 5);
		final BeamDefinition d = definition("PET", "PET");
		for (BeamLayer l : d.layers)
		{
			l.count = QUARTET;
			l.orbitRadius = 128;
			l.orbitSpeed = BeamLayer.DEFAULT_RING_SPEED;
		}
		d.layers.get(1).orbitPhase = 256;
		final ActiveBeam b = beam(d);
		b.start();
		assertEquals(8, b.layerCount());
	}

	/**
	 * One epoch per beam, taken at spawn: copies placed after three ticks of streaming are three ticks round
	 * their spokes, not at their phases, and every controller was handed that one cycle.
	 */
	@Test
	public void theBeamTakesOneEpochAtSpawnAndHandsItToEveryCopy()
	{
		cycle = 1000;
		final ModelData pet = MockScene.modelData(new short[]{1});
		final int[] calls = {0};
		when(scene.client.loadModelData(7)).thenAnswer(inv -> ++calls[0] < 4 ? null : pet);
		scene.stubAnimation(9260, 20);
		scene.stubAnimation(800, 10);
		final BeamDefinition d = definition("PET");
		d.layers.get(0).count = 2;
		d.layers.get(0).orbitRadius = BeamLayer.DEFAULT_RING_RADIUS;
		d.layers.get(0).orbitSpeed = 8;
		final ActiveBeam b = beam(d);
		assertEquals(1000L, b.epoch());
		b.start();
		assertFalse(b.isPlaced());
		advance(1);
		scene.tick();
		advance(1);
		scene.tick();
		advance(1);
		scene.tick();
		assertTrue(b.isPlaced());
		final LayerController[] pair = scene.registered.toArray(new LayerController[0]);
		assertEquals(2, pair.length);
		for (LayerController c : pair)
		{
			assertEquals("the spawn cycle, not the placement cycle", 1000L, c.getEpoch());
		}
		assertEquals(0, pair[0].getOrbitPhase());
		assertEquals(1024, pair[1].getOrbitPhase());
		// Three ticks after the epoch: 24 JAU round from the phase, for both, on the one clock.
		assertEquals(tile.getX() + LayerController.orbitOffsetX(40, 24), pair[0].getX());
		assertEquals(tile.getY() + LayerController.orbitOffsetY(40, 24), pair[0].getY());
		assertEquals(tile.getX() + LayerController.orbitOffsetX(40, 1024 + 24), pair[1].getX());
		assertEquals(tile.getY() + LayerController.orbitOffsetY(40, 1024 + 24), pair[1].getY());
		assertEquals((pair[0].getOrientation() + 1024) & 2047, pair[1].getOrientation());

		// A beam spawned later is on its own epoch: at ITS spawn its copies are at their phases.
		scene.registered.clear();
		advance(500);
		scene.stubModel(7, 1);
		final ActiveBeam later = beam(d);
		later.start();
		assertEquals(1503L, later.epoch());
		final LayerController[] fresh = scene.registered.toArray(new LayerController[0]);
		assertEquals(tile.getY() - 40, fresh[0].getY());
		assertEquals(tile.getY() + 40, fresh[1].getY());
	}
}
