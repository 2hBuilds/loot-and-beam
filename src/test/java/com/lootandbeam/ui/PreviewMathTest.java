package com.lootandbeam.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import com.lootandbeam.model.BeamDefinition;
import com.lootandbeam.model.BeamLayer;
import java.awt.Dimension;
import java.awt.Point;
import java.awt.Rectangle;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import javax.annotation.Nullable;
import net.runelite.api.CollisionDataFlag;
import org.junit.Test;

/**
 * {@link PreviewMath}: the crop box (scaling, padding, clamping), the projected height, the choice of the
 * three workbench tiles near the player (C7: tiers two / three / one tile out, nearest the canvas centre;
 * F23: a tile that is already beaming a drop is refused like a blocked one), and standing a pinned workbench on
 * its tiles again.
 */
public class PreviewMathTest
{
	/** A full 104x104 scene, the usual {@code WorldView.getSizeX()/getSizeY()}. */
	private static final int SIZE = 104;
	/**
	 * The middle of the screen for {@link #cameraFacingNorth()}: below the player's row (canvas Y 1500), so
	 * the southern tile two out (Y 1520) is the nearest candidate, east and west (1500, x 480 / 520) tie next.
	 */
	private static final Point NORTH_MID = new Point(500, 1600);
	/** The middle of the screen for {@link #cameraFacingEast()}: the western tile two out is the nearest candidate. */
	private static final Point EAST_MID = new Point(1500, 1600);
	/** The middle of the screen for {@link #fourCandidates()}: on the southern tile, then east, west, north by distance. */
	private static final Point FOUR_MID = new Point(500, 900);

	@Test
	public void boxContainsBothPointsWithPaddingWhenFullyOnScreen()
	{
		// ground at (400, 500), top 200px above it, on a 800x600 canvas captured at the same size
		final Rectangle r = PreviewMath.cropBox(400, 500, 400, 300, 800, 600, 800, 600, null);
		assertNotNull(r);
		assertTrue("left of ground", r.x < 400);
		assertTrue("right of ground", r.x + r.width > 400);
		assertTrue("above top point", r.y < 300);
		assertTrue("below ground point", r.y + r.height > 500);
		// padding: at least MIN_PAD above the top point and 1.5x that below the ground point
		assertTrue(r.y <= 300 - PreviewMath.MIN_PAD);
		assertTrue(r.y + r.height >= 500 + PreviewMath.MIN_PAD);
		// width follows the height (0.55 * 200 = 110 half-width)
		assertEquals(220, r.width);
		assertEquals(400 - 110, r.x);
	}

	@Test
	public void boxHasAMinimumSizeForATinyDistantTile()
	{
		final Rectangle r = PreviewMath.cropBox(400, 300, 400, 296, 800, 600, 800, 600, null);
		assertNotNull(r);
		assertEquals(2 * PreviewMath.MIN_HALF_WIDTH, r.width);
		assertTrue(r.height >= 4 + PreviewMath.MIN_PAD + (int) (PreviewMath.MIN_PAD * 1.5));
	}

	@Test
	public void canvasPointsAreScaledToTheImageSize()
	{
		// HiDPI / stretched: the frame is twice the canvas in both axes
		final Rectangle small = PreviewMath.cropBox(400, 500, 400, 300, 800, 600, 800, 600, null);
		final Rectangle big = PreviewMath.cropBox(400, 500, 400, 300, 800, 600, 1600, 1200, null);
		assertNotNull(small);
		assertNotNull(big);
		assertEquals(small.width * 2, big.width);
		assertEquals(small.height * 2, big.height);
		assertEquals(small.x * 2, big.x);
		assertEquals(small.y * 2, big.y);
	}

	@Test
	public void boxIsClampedToTheImage()
	{
		// tile near the top-left corner: the padded box would go negative
		final Rectangle r = PreviewMath.cropBox(20, 30, 20, 5, 800, 600, 800, 600, null);
		assertNotNull(r);
		assertEquals(0, r.x);
		assertEquals(0, r.y);
		assertTrue(r.x + r.width <= 800);
		assertTrue(r.y + r.height <= 600);

		// and near the bottom-right corner
		final Rectangle br = PreviewMath.cropBox(790, 590, 790, 400, 800, 600, 800, 600, null);
		assertNotNull(br);
		assertTrue(br.x + br.width <= 800);
		assertTrue(br.y + br.height <= 600);
		assertTrue(br.x >= 0 && br.y >= 0);
	}

	@Test
	public void boxIsNullWhenTheTileIsOffTheImageOrSizesAreDegenerate()
	{
		assertNull("entirely left of the image", PreviewMath.cropBox(-500, 300, -500, 100, 800, 600, 800, 600, null));
		assertNull("entirely below the image", PreviewMath.cropBox(400, 5000, 400, 4800, 800, 600, 800, 600, null));
		assertNull("zero canvas", PreviewMath.cropBox(1, 1, 1, 1, 0, 600, 800, 600, null));
		assertNull("zero image", PreviewMath.cropBox(1, 1, 1, 1, 800, 600, 800, 0, null));
	}

	@Test
	public void boxSurvivesAnInvertedTopPoint()
	{
		// Camera looking up from below: the "top" projects lower on screen than the ground point.
		final Rectangle r = PreviewMath.cropBox(400, 300, 400, 500, 800, 600, 800, 600, null);
		assertNotNull(r);
		assertTrue(r.y < 300);
		assertTrue(r.y + r.height > 500);
	}

	// ------------------------------------------------------------------------------------------------
	// cropBox over several tiles (C17): an orbit's outer lane stands its riders on the eight neighbours
	// ------------------------------------------------------------------------------------------------

	/** The ground corners of a 3x3 seen from the south-east: wider than the beam's own box and lower down. */
	private static final Rectangle FOOTPRINT_3x3 = new Rectangle(250, 460, 300, 60);

	/** A footprint of null is the one-tile box, to the pixel: every existing crop keeps its framing. */
	@Test
	public void aBoxWithNoFootprintIsExactlyTheOneTileBox()
	{
		final Rectangle one = PreviewMath.cropBox(400, 500, 400, 300, 800, 600, 800, 600, null);
		assertNotNull("a beam in the middle of the screen has a box", one);
		// A footprint no bigger than the ground point itself asks for nothing either.
		assertEquals(one, PreviewMath.cropBox(400, 500, 400, 300, 800, 600, 800, 600, new Rectangle(400, 500, 0, 0)));
	}

	/**
	 * The 3x3 box holds every ground corner the outer lane circles over - with the pad round it - stays
	 * centred on the beam, and reaches high enough above the far corners for a rider standing there.
	 */
	@Test
	public void aThreeTileBoxHoldsTheNeighbouringTilesAndStaysCentredOnTheBeam()
	{
		final Rectangle one = PreviewMath.cropBox(400, 500, 400, 300, 800, 600, 800, 600, null);
		final Rectangle three = PreviewMath.cropBox(400, 500, 400, 300, 800, 600, 800, 600, FOOTPRINT_3x3);
		assertNotNull(one);
		assertNotNull(three);
		assertTrue("wider than the one-tile box", three.width > one.width);
		assertTrue("and taller", three.height > one.height);
		assertTrue("the western corners are in it", three.x <= FOOTPRINT_3x3.x);
		assertTrue("and the eastern ones", three.x + three.width >= FOOTPRINT_3x3.x + FOOTPRINT_3x3.width);
		assertTrue("the near corners' ground is in it", three.y + three.height >= FOOTPRINT_3x3.y + FOOTPRINT_3x3.height);
		// A rider on the far tiles is as tall as the one on the middle tile (200 px here), so the box rises
		// that far above their ground line as well.
		assertTrue("room above the far corners", three.y <= FOOTPRINT_3x3.y - 200);
		// Still centred where the one-tile box was: the picture does not slide off the beam.
		assertEquals("same centre", one.x + one.width / 2.0, three.x + three.width / 2.0, 1.0);
	}

	/** A footprint the beam's own box already covers changes nothing: the height rule still sets the width. */
	@Test
	public void aFootprintInsideTheOneTileBoxIsNoWider()
	{
		final Rectangle one = PreviewMath.cropBox(400, 500, 400, 300, 800, 600, 800, 600, null);
		final Rectangle three = PreviewMath.cropBox(400, 500, 400, 300, 800, 600, 800, 600,
			new Rectangle(390, 495, 20, 10));
		assertNotNull(one);
		assertEquals(one.width, three.width);
	}

	/** The footprint is in CANVAS pixels like every other point: a frame twice the canvas doubles the box. */
	@Test
	public void theFootprintIsScaledToTheImageToo()
	{
		final Rectangle small = PreviewMath.cropBox(400, 500, 400, 300, 800, 600, 800, 600, FOOTPRINT_3x3);
		final Rectangle big = PreviewMath.cropBox(400, 500, 400, 300, 800, 600, 1600, 1200, FOOTPRINT_3x3);
		assertNotNull(small);
		assertNotNull(big);
		assertEquals(small.width * 2, big.width);
		assertEquals(small.height * 2, big.height);
		assertEquals(small.x * 2, big.x);
		assertEquals(small.y * 2, big.y);
	}

	/** Clamping and the "too small is nothing" rule are the one-tile ones: a 3x3 at the edge is cut, not refused. */
	@Test
	public void aThreeTileBoxIsClampedToTheImageAndStillRefusedWhenItIsAllOffIt()
	{
		final Rectangle r = PreviewMath.cropBox(60, 560, 60, 400, 800, 600, 800, 600,
			new Rectangle(-90, 540, 300, 90));
		assertNotNull(r);
		assertEquals(0, r.x);
		assertTrue(r.x + r.width <= 800);
		assertTrue(r.y + r.height <= 600);
		assertNull("nothing of it was captured", PreviewMath.cropBox(-500, 300, -500, 100, 800, 600, 800, 600,
			new Rectangle(-600, 280, 200, 60)));
	}

	/** The corner offset the caller projects at: half a {@code tilesWide} box, in local units. */
	@Test
	public void footprintHalfIsHalfTheBoxInLocalUnits()
	{
		assertEquals("one tile has no corners to project", 0, PreviewMath.footprintHalf(PreviewMath.TILES_ONE));
		assertEquals(0, PreviewMath.footprintHalf(0));
		assertEquals(0, PreviewMath.footprintHalf(-3));
		assertEquals(3 * 128 / 2, PreviewMath.footprintHalf(PreviewMath.TILES_AROUND));
		assertEquals(128, PreviewMath.footprintHalf(2));
		assertEquals(128, PreviewMath.LOCAL_TILE_SIZE);
	}

	/** Three tiles as soon as one ENABLED layer rides the outer lane; the pile and the centre are one tile. */
	@Test
	public void previewTilesWideIsThreeOnlyForAnEnabledOuterRider()
	{
		assertEquals(PreviewMath.TILES_ONE, PreviewMath.previewTilesWide(null));
		final BeamDefinition d = BeamDefinition.newCustom("x");
		assertEquals(PreviewMath.TILES_ONE, PreviewMath.previewTilesWide(d));

		final BeamLayer centre = new BeamLayer("A");
		d.layers.add(centre);
		assertEquals("a centre piece stands on the tile", PreviewMath.TILES_ONE, PreviewMath.previewTilesWide(d));

		final BeamLayer onPile = new BeamLayer("B");
		onPile.orbitRadius = 40;
		d.layers.add(onPile);
		assertEquals("the inner lane circles on the tile too", PreviewMath.TILES_ONE, PreviewMath.previewTilesWide(d));

		final BeamLayer around = new BeamLayer("C");
		around.orbitRadius = 128;
		around.enabled = false;
		d.layers.add(around);
		assertEquals("switched off, it is not in the picture", PreviewMath.TILES_ONE, PreviewMath.previewTilesWide(d));

		around.enabled = true;
		assertEquals(PreviewMath.TILES_AROUND, PreviewMath.previewTilesWide(d));
		assertEquals(3, PreviewMath.TILES_AROUND);
	}

	@Test
	public void previewHeightUsesEnabledLayersOnlyAndClamps()
	{
		assertEquals(PreviewMath.BASE_HEIGHT, PreviewMath.previewHeight(null));
		final BeamDefinition d = BeamDefinition.newCustom("x");
		assertEquals(PreviewMath.BASE_HEIGHT, PreviewMath.previewHeight(d));

		final BeamLayer tall = new BeamLayer("A");
		tall.scalePct = 200;
		tall.heightOffset = 100;
		tall.bobAmplitude = 50;
		d.layers.add(tall);
		assertEquals(PreviewMath.BASE_HEIGHT * 2 + 100 + 50, PreviewMath.previewHeight(d));

		final BeamLayer disabled = new BeamLayer("B");
		disabled.scalePct = 1000;
		disabled.enabled = false;
		d.layers.add(disabled);
		assertEquals("disabled layers do not count", PreviewMath.BASE_HEIGHT * 2 + 100 + 50, PreviewMath.previewHeight(d));

		final BeamLayer tiny = new BeamLayer("C");
		tiny.scalePct = 5;
		tiny.heightOffset = -2048;
		final BeamDefinition small = BeamDefinition.newCustom("s");
		small.layers.add(tiny);
		assertEquals("never below the base height", PreviewMath.BASE_HEIGHT, PreviewMath.previewHeight(small));

		disabled.enabled = true;
		assertEquals("clamped at the maximum", PreviewMath.MAX_HEIGHT, PreviewMath.previewHeight(d));
	}

	@Test
	public void fitKeepsAspectAndNeverReturnsZero()
	{
		assertEquals(new Dimension(200, 100), PreviewMath.fit(400, 200, 200, 300));
		assertEquals(new Dimension(150, 300), PreviewMath.fit(400, 800, 200, 300));
		assertEquals(new Dimension(200, 300), PreviewMath.fit(0, 0, 200, 300));
		final Dimension d = PreviewMath.fit(1000, 1, 200, 300);
		assertEquals(200, d.width);
		assertEquals(1, d.height);
	}

	// ------------------------------------------------------------------------------------------------
	// pickWorkbench: the fresh pick
	// ------------------------------------------------------------------------------------------------

	@Test
	public void centreIsTheSurvivorNearestTheCanvasCentreNotTheFirstDirection()
	{
		// East is nearest the middle of the screen (400, 300) even though south comes first in the tie-break
		// order and north is lowest on screen (the rule before C7).
		final WorkbenchTiles w = pick(50, 50, open(),
			new MapProjector()
				.at(50, 48, 300, 100)    // south: 100^2 + 200^2 = 50000
				.at(52, 50, 400, 200)    // east: 10000
				.at(48, 50, 200, 300)    // west: 40000
				.at(50, 52, 300, 900),   // north: 360000
			false, 400, 300);

		assertTrue(w.hasCentre());
		assertEquals(52, centreOf(w).sceneX);
		assertEquals(50, centreOf(w).sceneY);
		assertEquals("the projected ground point is carried on the tile", 400, centreOf(w).canvasX);
		assertEquals(200, centreOf(w).canvasY);
		assertTrue(centreOf(w).onScreen);
		assertSame(w.centre, w.get(WorkbenchTiles.Slot.CENTRE));
		// an east centre flanks north/south: (52,48) and (52,52) are not in the projector, so they are off screen
		assertNull(w.left);
		assertNull(w.right);
		assertEquals(0, w.axisX);
		assertEquals(1, w.axisY);
	}

	@Test
	public void twoStepsOutWinsOverThreeAndOneEvenWhenThoseAreNearerTheCentre()
	{
		final WorkbenchTiles w = pick(50, 50, open(),
			new MapProjector()
				.at(50, 48, 300, 500)     // south, two steps out: 400 px from the middle
				.at(50, 47, 300, 900)     // south, three steps out: dead centre, but a later tier
				.at(50, 49, 300, 899),    // south, one step out: nearly dead centre, the last tier
			false, 300, 900);

		assertEquals("later tiers are fallbacks, not candidates", 48, centreOf(w).sceneY);
	}

	@Test
	public void threeStepsOutIsTriedBeforeOneStep()
	{
		// nothing two steps out projects; three out is far from the middle, one out is on it
		final WorkbenchTiles w = pick(50, 50, open(),
			new MapProjector()
				.at(50, 47, 300, 100)     // south, three steps out
				.at(50, 49, 300, 900),    // south, one step out: on the middle, but the last tier
			false, 300, 900);

		assertEquals(50, centreOf(w).sceneX);
		assertEquals("three steps out comes before one", 47, centreOf(w).sceneY);
	}

	@Test
	public void fallsBackToOneStepTilesWhenNothingTwoOrThreeStepsAwaySurvives()
	{
		// every tile two and three out is blocked; the ring one tile out is clear
		final WorkbenchTiles w = pick(50, 50,
			blocking(50, 48, 52, 50, 48, 50, 50, 52, 50, 47, 53, 50, 47, 50, 50, 53), cameraFacingNorth(), false,
			NORTH_MID.x, NORTH_MID.y);

		assertEquals(50, centreOf(w).sceneX);
		assertEquals("south, one step out", 49, centreOf(w).sceneY);
		// the flanks keep their two-tile gap, measured from the centre
		assertNotNull(w.left);
		assertNotNull(w.right);
		assertEquals(48, w.left.sceneX);
		assertEquals(49, w.left.sceneY);
		assertEquals(52, w.right.sceneX);
		assertEquals(49, w.right.sceneY);
	}

	@Test
	public void blockedCandidatesAreSkippedAndTheNextNearestWins()
	{
		// distance from the middle: south nearest, then east, west, north; block them off in turn
		assertEquals(48, centreOf(pick(50, 50, open(), fourCandidates(), false, FOUR_MID.x, FOUR_MID.y)).sceneY);
		assertEquals(52, centreOf(pick(50, 50, blocking(50, 48), fourCandidates(), false, FOUR_MID.x, FOUR_MID.y)).sceneX);
		assertEquals(48, centreOf(pick(50, 50, blocking(50, 48, 52, 50), fourCandidates(), false, FOUR_MID.x, FOUR_MID.y)).sceneX);
		assertEquals(52, centreOf(pick(50, 50, blocking(50, 48, 52, 50, 48, 50), fourCandidates(), false,
			FOUR_MID.x, FOUR_MID.y)).sceneY);
	}

	@Test
	public void onlyTheMovementBlockingFlagsDisqualifyATile()
	{
		// each bit of BLOCK_MOVEMENT_FULL (0x240100) on its own rejects the south tile, leaving east
		for (int bit : new int[]{CollisionDataFlag.BLOCK_MOVEMENT_OBJECT,
			CollisionDataFlag.BLOCK_MOVEMENT_FLOOR_DECORATION, CollisionDataFlag.BLOCK_MOVEMENT_FLOOR})
		{
			final WorkbenchTiles w = pick(50, 50, (x, y) -> x == 50 && y == 48 ? bit : 0, fourCandidates(), false,
				FOUR_MID.x, FOUR_MID.y);
			assertEquals("blocked by 0x" + Integer.toHexString(bit), 52, centreOf(w).sceneX);
		}

		// directional movement and line-of-sight flags are not full blocks: the south tile still wins
		final int soft = CollisionDataFlag.BLOCK_MOVEMENT_NORTH | CollisionDataFlag.BLOCK_MOVEMENT_SOUTH_WEST
			| CollisionDataFlag.BLOCK_LINE_OF_SIGHT_FULL;
		assertEquals(48, centreOf(pick(50, 50, (x, y) -> soft, fourCandidates(), false, FOUR_MID.x, FOUR_MID.y)).sceneY);
	}

	/**
	 * F23 (live 2026-09-10: the bench stood next to a pile that was beaming, and the two beams read as one item
	 * with two beams). A tile that already carries a LOOT beam is refused exactly as a blocked one is, so the
	 * candidates fall through in the same order - and when every one of them is beaming, there is no room, which
	 * is the {@link WorkbenchTiles#none()} the service says "step into the open" for and retries on its tick.
	 */
	@Test
	public void beamedCandidatesAreSkippedAndTheNextNearestWins()
	{
		// distance from the middle: south nearest, then east, west, north; put a drop beam on each in turn
		assertEquals(48, centreOf(pick(50, 50, open(), null, fourCandidates(), FOUR_MID)).sceneY);
		assertEquals(52, centreOf(pick(50, 50, open(), beamed(50, 48), fourCandidates(), FOUR_MID)).sceneX);
		assertEquals(48, centreOf(pick(50, 50, open(), beamed(50, 48, 52, 50), fourCandidates(), FOUR_MID)).sceneX);
		assertEquals(52, centreOf(pick(50, 50, open(), beamed(50, 48, 52, 50, 48, 50), fourCandidates(), FOUR_MID)).sceneY);
		assertSame("every tile the player can see is beaming: no room", WorkbenchTiles.none(),
			pick(50, 50, open(), beamed(50, 48, 52, 50, 48, 50, 50, 52), fourCandidates(), FOUR_MID));

		// A beamed tile is no different from a wall: the two together still leave the last candidate.
		assertEquals(52, centreOf(pick(50, 50, blocking(50, 48), beamed(48, 50, 50, 52), fourCandidates(),
			FOUR_MID)).sceneX);
	}

	/** A beamed tile costs its whole tier, exactly as a blocked one does: the pick falls to the next ring out. */
	@Test
	public void aTierOfBeamedTilesFallsThroughToTheNextJustLikeBlockedOnes()
	{
		final WorkbenchTiles w = PreviewMath.pickWorkbench(50, 50, SIZE, SIZE, open(),
			beamed(50, 48, 52, 50, 48, 50, 50, 52, 50, 47, 53, 50, 47, 50, 50, 53), cameraFacingNorth(), false,
			NORTH_MID.x, NORTH_MID.y);

		assertEquals(50, centreOf(w).sceneX);
		assertEquals("south, one step out - the first ring nothing is beaming on", 49, centreOf(w).sceneY);
	}

	/** A beamed FLANK is dropped like a blocked one; the centre is unaffected. */
	@Test
	public void aBeamedFlankIsDroppedAndTheCentreKept()
	{
		final WorkbenchTiles w = PreviewMath.pickWorkbench(50, 50, SIZE, SIZE, open(), beamed(48, 48),
			cameraFacingNorth(), false, NORTH_MID.x, NORTH_MID.y);

		assertEquals(50, centreOf(w).sceneX);
		assertEquals(48, centreOf(w).sceneY);
		assertNull("the western flank is beaming", w.left);
		assertNotNull(w.right);
		assertEquals(52, w.right.sceneX);
	}

	@Test
	public void offScreenCandidatesAreSkipped()
	{
		// the camera is turned away from the south tile
		assertEquals(52, centreOf(pick(50, 50, open(), hiding(fourCandidates(), 50, 48), false,
			FOUR_MID.x, FOUR_MID.y)).sceneX);
		// and from the east tile as well, leaving west
		assertEquals(48, centreOf(pick(50, 50, open(), hiding(fourCandidates(), 50, 48, 52, 50), false,
			FOUR_MID.x, FOUR_MID.y)).sceneX);
	}

	@Test
	public void candidatesOutsideTheLoadedSceneAreSkipped()
	{
		// player one tile from the scene's south-west corner: south (1,-1) and west (-1,1) do not exist,
		// even though the projector would place them on the middle of the screen
		final WorkbenchTiles corner = PreviewMath.pickWorkbench(1, 1, 8, 8, open(), null,
			new MapProjector()
				.at(1, -1, 500, 9000)
				.at(-1, 1, 500, 9000)
				.at(3, 1, 600, 800)     // east
				.at(1, 3, 500, 700),    // north
			false, 500, 9000);
		assertEquals(3, centreOf(corner).sceneX);
		assertEquals(1, centreOf(corner).sceneY);

		// the upper bound is exclusive: with sizeX 104 the column at x=104 is outside the scene
		final WorkbenchTiles edge = PreviewMath.pickWorkbench(102, 50, SIZE, SIZE, open(), null,
			new MapProjector()
				.at(104, 50, 600, 9000)  // east, one past the last column
				.at(102, 48, 500, 800)   // south
				.at(100, 50, 400, 700)   // west
				.at(102, 52, 500, 600),  // north
			false, 600, 9000);
		assertEquals(102, centreOf(edge).sceneX);
		assertEquals(48, centreOf(edge).sceneY);
	}

	@Test
	public void noWorkbenchWhenNothingSurvives()
	{
		// camera turned right away: nothing projects
		final WorkbenchTiles offScreen = pick(50, 50, open(), (x, y) -> null, false, 400, 300);
		assertSame(WorkbenchTiles.none(), offScreen);
		assertFalse(offScreen.hasCentre());
		assertNull(offScreen.left);
		assertNull(offScreen.centre);
		assertNull(offScreen.right);
		for (WorkbenchTiles.Slot slot : WorkbenchTiles.Slot.values())
		{
			assertNull(slot.name(), offScreen.get(slot));
		}

		// walled in on every side, at all three step distances
		assertSame(WorkbenchTiles.none(), pick(50, 50, (x, y) -> CollisionDataFlag.BLOCK_MOVEMENT_FULL,
			cameraFacingNorth(), false, NORTH_MID.x, NORTH_MID.y));

		// and a scene with no room at all
		assertSame(WorkbenchTiles.none(), PreviewMath.pickWorkbench(0, 0, 1, 1, open(), null, cameraFacingNorth(), false,
			NORTH_MID.x, NORTH_MID.y));
	}

	@Test
	public void flanksArePerpendicularAndOrderedByScreenXWithTheCameraFacingNorth()
	{
		final WorkbenchTiles w = pick(50, 50, open(), cameraFacingNorth(), false, NORTH_MID.x, NORTH_MID.y);

		// south is nearest the middle of the screen, so it takes the centre
		assertEquals(50, centreOf(w).sceneX);
		assertEquals(48, centreOf(w).sceneY);
		// the flanks run east/west, two tiles either side, and west is the one on the left of the screen
		assertNotNull(w.left);
		assertNotNull(w.right);
		assertEquals(48, w.left.sceneX);
		assertEquals(48, w.left.sceneY);
		assertEquals(52, w.right.sceneX);
		assertEquals(48, w.right.sceneY);
		assertTrue(w.left.canvasX < w.centre.canvasX);
		assertTrue(w.centre.canvasX < w.right.canvasX);
		assertSame(w.left, w.get(WorkbenchTiles.Slot.LEFT));
		assertSame(w.right, w.get(WorkbenchTiles.Slot.RIGHT));
		assertEquals("the flank axis is east/west", 1, w.axisX);
		assertEquals(0, w.axisY);
	}

	@Test
	public void flankOrderFollowsTheScreenNotTheAxisWithTheCameraFacingEast()
	{
		final WorkbenchTiles w = pick(50, 50, open(), cameraFacingEast(), false, EAST_MID.x, EAST_MID.y);

		// west is nearest the middle of the screen now, so the flanks run north/south
		assertEquals(48, centreOf(w).sceneX);
		assertEquals(50, centreOf(w).sceneY);
		assertNotNull(w.left);
		assertNotNull(w.right);
		// the tile on the POSITIVE side of the perpendicular axis was RIGHT facing north; facing east the
		// same +2 tile (north) is LEFT, which is only possible if the ordering is by screen X
		assertEquals(48, w.left.sceneX);
		assertEquals(52, w.left.sceneY);
		assertEquals(48, w.right.sceneX);
		assertEquals(48, w.right.sceneY);
		assertTrue(w.left.canvasX < w.right.canvasX);
		assertEquals("the flank axis is north/south", 0, w.axisX);
		assertEquals(1, w.axisY);
	}

	@Test
	public void wideLayersPushTheFlanksToAThreeTileGap()
	{
		// the tiles two out from the centre are blocked, the ones three out are clear
		final WorkbenchTiles.CollisionFlags flags = blocking(48, 48, 52, 48);

		final WorkbenchTiles narrow = pick(50, 50, flags, cameraFacingNorth(), false, NORTH_MID.x, NORTH_MID.y);
		assertEquals(48, centreOf(narrow).sceneY);
		assertNull("a gap of 2 lands on the blocked tiles", narrow.left);
		assertNull(narrow.right);

		final WorkbenchTiles wide = pick(50, 50, flags, cameraFacingNorth(), true, NORTH_MID.x, NORTH_MID.y);
		assertEquals(50, centreOf(wide).sceneX);
		assertEquals(48, centreOf(wide).sceneY);
		assertNotNull(wide.left);
		assertNotNull(wide.right);
		assertEquals(47, wide.left.sceneX);
		assertEquals(48, wide.left.sceneY);
		assertEquals(53, wide.right.sceneX);
		assertEquals(48, wide.right.sceneY);
	}

	@Test
	public void aLoneSurvivingFlankTakesTheSideItsScreenXPutsItOn()
	{
		// only the western tile is free, and it projects left of the centre
		final WorkbenchTiles westOnly = pick(50, 50, blocking(52, 48), cameraFacingNorth(), false, NORTH_MID.x, NORTH_MID.y);
		assertNotNull(westOnly.left);
		assertEquals(48, westOnly.left.sceneX);
		assertTrue(westOnly.left.canvasX < westOnly.centre.canvasX);
		assertNull(westOnly.right);

		// only the eastern tile is free, and it projects right of the centre
		final WorkbenchTiles eastOnly = pick(50, 50, blocking(48, 48), cameraFacingNorth(), false, NORTH_MID.x, NORTH_MID.y);
		assertNull(eastOnly.left);
		assertNotNull(eastOnly.right);
		assertEquals(52, eastOnly.right.sceneX);

		// the same lone north/south pair swaps sides when the camera faces east
		final WorkbenchTiles northOnly = pick(50, 50, blocking(48, 48), cameraFacingEast(), false, EAST_MID.x, EAST_MID.y);
		assertNotNull(northOnly.left);
		assertEquals(48, northOnly.left.sceneX);
		assertEquals(52, northOnly.left.sceneY);
		assertNull(northOnly.right);
	}

	@Test
	public void anExactTieInDistancePrefersSouthThenEastThenWestThenNorth()
	{
		// every tile projects onto the middle of the screen, so only the tie-break order decides
		final WorkbenchTiles.Projector flat = (x, y) -> new Point(500, 500);

		final WorkbenchTiles south = pick(50, 50, open(), flat, false, 500, 500);
		assertEquals(50, centreOf(south).sceneX);
		assertEquals(48, centreOf(south).sceneY);

		final WorkbenchTiles east = pick(50, 50, blocking(50, 48), flat, false, 500, 500);
		assertEquals(52, centreOf(east).sceneX);
		assertEquals(50, centreOf(east).sceneY);

		final WorkbenchTiles west = pick(50, 50, blocking(50, 48, 52, 50), flat, false, 500, 500);
		assertEquals(48, centreOf(west).sceneX);
		assertEquals(50, centreOf(west).sceneY);

		final WorkbenchTiles north = pick(50, 50, blocking(50, 48, 52, 50, 48, 50), flat, false, 500, 500);
		assertEquals(50, centreOf(north).sceneX);
		assertEquals(52, centreOf(north).sceneY);

		// and the same tie-break when east and west tie at a distance (the north-facing camera: 480 / 520)
		final WorkbenchTiles eastByOrder = pick(50, 50, blocking(50, 48), cameraFacingNorth(), false,
			NORTH_MID.x, NORTH_MID.y);
		assertEquals(52, centreOf(eastByOrder).sceneX);
	}

	@Test
	public void flanksThatShareAScreenXAreOrderedDeterministically()
	{
		// a camera looking straight down the flank axis: both flanks project to the same canvas X
		final WorkbenchTiles w = pick(50, 50, open(), (x, y) -> new Point(300, (200 - y) * 10), false, 300, 1600);

		assertEquals(48, centreOf(w).sceneY);
		assertNotNull(w.left);
		assertNotNull(w.right);
		assertEquals("on an exact tie the negative side of the perpendicular axis goes left",
			48, w.left.sceneX);
		assertEquals(52, w.right.sceneX);
	}

	@Test
	public void missingInputsAndSlotAccessorsAreSafe()
	{
		assertSame(WorkbenchTiles.none(), pick(50, 50, null, cameraFacingNorth(), false, NORTH_MID.x, NORTH_MID.y));
		assertSame(WorkbenchTiles.none(), pick(50, 50, open(), null, false, NORTH_MID.x, NORTH_MID.y));

		final WorkbenchTiles none = WorkbenchTiles.none();
		assertFalse(none.hasCentre());
		assertNull(none.get(WorkbenchTiles.Slot.CENTRE));
		assertNull(none.get(null));

		final WorkbenchTiles.Tile tile = new WorkbenchTiles.Tile(3, 4, 100, 200);
		assertEquals(tile, new WorkbenchTiles.Tile(3, 4, 100, 200));
		assertEquals(tile.hashCode(), new WorkbenchTiles.Tile(3, 4, 100, 200).hashCode());
		assertNotEquals(tile, new WorkbenchTiles.Tile(3, 4, 100, 201));
		assertNotEquals(tile, new WorkbenchTiles.Tile(4, 3, 100, 200));
		assertNotEquals("an off-screen tile is not the same tile as an on-screen one", tile,
			WorkbenchTiles.Tile.offScreen(3, 4));
	}

	// ------------------------------------------------------------------------------------------------
	// reuseWorkbench: standing on the pin
	// ------------------------------------------------------------------------------------------------

	@Test
	public void reuseStandsOnThePinnedCentreWithoutAskingWhereThePlayerIs()
	{
		// the pin: (50,48) with east/west flanks; no player position goes in at all
		final WorkbenchTiles w = PreviewMath.reuseWorkbench(50, 48, 1, 0, SIZE, SIZE, open(), null, cameraFacingNorth(), false);

		assertEquals(50, centreOf(w).sceneX);
		assertEquals(48, centreOf(w).sceneY);
		assertTrue(centreOf(w).onScreen);
		assertEquals("the projection is carried, as on a fresh pick", 500, centreOf(w).canvasX);
		assertEquals(1520, centreOf(w).canvasY);
		assertNotNull(w.left);
		assertNotNull(w.right);
		assertEquals(48, w.left.sceneX);
		assertEquals(52, w.right.sceneX);
		assertEquals(1, w.axisX);
		assertEquals(0, w.axisY);

		// a wide layer moves the flanks a tile further out, as on a fresh pick
		final WorkbenchTiles wide = PreviewMath.reuseWorkbench(50, 48, 1, 0, SIZE, SIZE, open(), null, cameraFacingNorth(), true);
		assertEquals(47, wide.left.sceneX);
		assertEquals(53, wide.right.sceneX);
	}

	@Test
	public void reuseKeepsAnOffScreenCentreAndDropsOffScreenFlanks()
	{
		// the camera has turned away from the centre: it stays, without a canvas point
		final WorkbenchTiles w = PreviewMath.reuseWorkbench(50, 48, 1, 0, SIZE, SIZE, open(), null,
			hiding(cameraFacingNorth(), 50, 48), false);
		assertTrue(w.hasCentre());
		assertFalse(centreOf(w).onScreen);
		assertEquals(50, centreOf(w).sceneX);
		assertEquals(48, centreOf(w).sceneY);
		assertEquals(WorkbenchTiles.Tile.offScreen(50, 48), w.centre);
		// the flanks still project, and are still ordered by screen X
		assertNotNull(w.left);
		assertNotNull(w.right);
		assertEquals(48, w.left.sceneX);
		assertEquals(52, w.right.sceneX);

		// nothing projects: the centre stays, the flanks go (as on a fresh pick)
		final WorkbenchTiles dark = PreviewMath.reuseWorkbench(50, 48, 1, 0, SIZE, SIZE, open(), null, (x, y) -> null, false);
		assertTrue(dark.hasCentre());
		assertFalse(dark.centre.onScreen);
		assertNull(dark.left);
		assertNull(dark.right);
	}

	@Test
	public void reuseWithAnOffScreenCentreAndOneFlankPutsTheNegativeSideLeft()
	{
		// no centre on screen to compare against: the negative side of the axis is LEFT ...
		final WorkbenchTiles west = PreviewMath.reuseWorkbench(50, 48, 1, 0, SIZE, SIZE, open(), null,
			hiding(cameraFacingNorth(), 50, 48, 52, 48), false);
		assertNotNull(west.left);
		assertEquals(48, west.left.sceneX);
		assertNull(west.right);

		// ... and the positive side RIGHT
		final WorkbenchTiles east = PreviewMath.reuseWorkbench(50, 48, 1, 0, SIZE, SIZE, open(), null,
			hiding(cameraFacingNorth(), 50, 48, 48, 48), false);
		assertNull(east.left);
		assertNotNull(east.right);
		assertEquals(52, east.right.sceneX);

		// with the centre on screen the screen decides, as on a fresh pick
		final WorkbenchTiles byScreen = PreviewMath.reuseWorkbench(50, 48, 1, 0, SIZE, SIZE, open(), null,
			hiding(cameraFacingNorth(), 48, 48), false);
		assertNull(byScreen.left);
		assertEquals(52, byScreen.right.sceneX);
	}

	@Test
	public void reuseHonoursTheAxisAndNormalisesIt()
	{
		// a north/south axis with the camera facing east: the northern flank is on the left of the screen
		final WorkbenchTiles ns = PreviewMath.reuseWorkbench(48, 50, 0, 1, SIZE, SIZE, open(), null, cameraFacingEast(), false);
		assertEquals(48, centreOf(ns).sceneX);
		assertEquals(50, centreOf(ns).sceneY);
		assertNotNull(ns.left);
		assertNotNull(ns.right);
		assertEquals(52, ns.left.sceneY);
		assertEquals(48, ns.right.sceneY);
		assertEquals(0, ns.axisX);
		assertEquals(1, ns.axisY);

		// any non-zero Y component means north/south; anything else is east/west
		assertEquals(1, PreviewMath.reuseWorkbench(48, 50, 0, -2, SIZE, SIZE, open(), null, cameraFacingEast(), false).axisY);
		final WorkbenchTiles ew = PreviewMath.reuseWorkbench(50, 48, 3, 0, SIZE, SIZE, open(), null, cameraFacingNorth(), false);
		assertEquals(1, ew.axisX);
		assertEquals(0, ew.axisY);
		assertEquals(48, ew.left.sceneX);
		final WorkbenchTiles zero = PreviewMath.reuseWorkbench(50, 48, 0, 0, SIZE, SIZE, open(), null, cameraFacingNorth(), false);
		assertEquals(1, zero.axisX);
		assertEquals(0, zero.axisY);
	}

	/**
	 * F23 on the pin: a drop has started beaming on the tile the bench was pinned to, so the pin is given up and
	 * the caller picks afresh - and a beamed flank is dropped with the centre kept, as a blocked one is.
	 */
	@Test
	public void reuseGivesUpWhenThePinnedTileHasStartedBeaming()
	{
		assertSame("a drop is beaming where the bench was pinned", WorkbenchTiles.none(),
			PreviewMath.reuseWorkbench(50, 48, 1, 0, SIZE, SIZE, open(), beamed(50, 48), cameraFacingNorth(), false));

		final WorkbenchTiles w = PreviewMath.reuseWorkbench(50, 48, 1, 0, SIZE, SIZE, open(), beamed(48, 48),
			cameraFacingNorth(), false);
		assertTrue(w.hasCentre());
		assertNull(w.left);
		assertEquals(52, w.right.sceneX);

		assertEquals("no beams at all is the rule as it was", 50,
			centreOf(PreviewMath.reuseWorkbench(50, 48, 1, 0, SIZE, SIZE, open(), null, cameraFacingNorth(), false)).sceneX);
	}

	@Test
	public void reuseGivesUpWhenTheCentreIsBlockedOrOutsideTheSceneOrInputsAreMissing()
	{
		assertSame("blocked since it was pinned", WorkbenchTiles.none(),
			PreviewMath.reuseWorkbench(50, 48, 1, 0, SIZE, SIZE, blocking(50, 48), null, cameraFacingNorth(), false));
		assertSame("beyond the scene", WorkbenchTiles.none(),
			PreviewMath.reuseWorkbench(SIZE, 48, 1, 0, SIZE, SIZE, open(), null, cameraFacingNorth(), false));
		assertSame(WorkbenchTiles.none(),
			PreviewMath.reuseWorkbench(-1, 48, 1, 0, SIZE, SIZE, open(), null, cameraFacingNorth(), false));
		assertSame(WorkbenchTiles.none(),
			PreviewMath.reuseWorkbench(50, -1, 1, 0, SIZE, SIZE, open(), null, cameraFacingNorth(), false));
		assertSame(WorkbenchTiles.none(),
			PreviewMath.reuseWorkbench(50, 48, 1, 0, SIZE, SIZE, null, null, cameraFacingNorth(), false));
		assertSame(WorkbenchTiles.none(),
			PreviewMath.reuseWorkbench(50, 48, 1, 0, SIZE, SIZE, open(), null, null, false));

		// a blocked flank is dropped, the centre kept
		final WorkbenchTiles w = PreviewMath.reuseWorkbench(50, 48, 1, 0, SIZE, SIZE, blocking(48, 48), null, cameraFacingNorth(), false);
		assertTrue(w.hasCentre());
		assertNull(w.left);
		assertEquals(52, w.right.sceneX);
	}

	// ------------------------------------------------------------------------------------------------
	// fakes for the game facts the rules need
	// ------------------------------------------------------------------------------------------------

	/** A fresh pick in the full scene. */
	private static WorkbenchTiles pick(int playerX, int playerY, WorkbenchTiles.CollisionFlags flags,
		WorkbenchTiles.Projector projector, boolean wide, int canvasCentreX, int canvasCentreY)
	{
		return PreviewMath.pickWorkbench(playerX, playerY, SIZE, SIZE, flags, null, projector, wide, canvasCentreX, canvasCentreY);
	}

	/** A fresh pick with loot beams standing on some of the tiles (F23); never wide. */
	private static WorkbenchTiles pick(int playerX, int playerY, WorkbenchTiles.CollisionFlags flags,
		@Nullable WorkbenchTiles.BeamedTiles beamed, WorkbenchTiles.Projector projector, Point canvasCentre)
	{
		return PreviewMath.pickWorkbench(playerX, playerY, SIZE, SIZE, flags, beamed, projector, false,
			canvasCentre.x, canvasCentre.y);
	}

	/** The centre tile, failing the test when there is none. */
	private static WorkbenchTiles.Tile centreOf(WorkbenchTiles w)
	{
		assertNotNull("expected a centre tile", w.centre);
		return w.centre;
	}

	/** Nothing blocks anything, the case of a world view with no collision map. */
	private static WorkbenchTiles.CollisionFlags open()
	{
		return (x, y) -> 0;
	}

	/** Fully blocks the listed tiles, given as x, y pairs; everything else is walkable. */
	private static WorkbenchTiles.CollisionFlags blocking(int... xy)
	{
		final Set<Integer> blocked = new HashSet<>();
		for (int i = 0; i + 1 < xy.length; i += 2)
		{
			blocked.add(key(xy[i], xy[i + 1]));
		}
		return (x, y) -> blocked.contains(key(x, y)) ? CollisionDataFlag.BLOCK_MOVEMENT_FULL : 0;
	}

	/** A loot beam standing on each of the listed tiles, given as x, y pairs (F23); nothing else is beaming. */
	private static WorkbenchTiles.BeamedTiles beamed(int... xy)
	{
		final Set<Integer> beaming = new HashSet<>();
		for (int i = 0; i + 1 < xy.length; i += 2)
		{
			beaming.add(key(xy[i], xy[i + 1]));
		}
		return (x, y) -> beaming.contains(key(x, y));
	}

	/** {@code base} with the listed tiles (x, y pairs) turned off screen. */
	private static WorkbenchTiles.Projector hiding(WorkbenchTiles.Projector base, int... xy)
	{
		final Set<Integer> hidden = new HashSet<>();
		for (int i = 0; i + 1 < xy.length; i += 2)
		{
			hidden.add(key(xy[i], xy[i + 1]));
		}
		return (x, y) -> hidden.contains(key(x, y)) ? null : base.groundPoint(x, y);
	}

	/**
	 * The camera facing north: screen X grows with scene X (east is to the right) and screen Y grows as scene
	 * Y falls (south is nearer the camera, so lower on screen). The player at (50,50) is at (500, 1500).
	 */
	private static WorkbenchTiles.Projector cameraFacingNorth()
	{
		return (x, y) -> new Point(x * 10, (200 - y) * 10);
	}

	/**
	 * The camera facing east: screen Y grows as scene X falls (west is nearer the camera) and screen X grows
	 * as scene Y falls (north is to the left). The player at (50,50) is at (1500, 1500).
	 */
	private static WorkbenchTiles.Projector cameraFacingEast()
	{
		return (x, y) -> new Point((200 - y) * 10, (200 - x) * 10);
	}

	/** The four candidates around (50,50), two tiles out; with {@link #FOUR_MID} south is nearest, then east, west, north. */
	private static MapProjector fourCandidates()
	{
		return new MapProjector()
			.at(50, 48, 500, 900)    // south: on the middle
			.at(52, 50, 600, 800)    // east: 100^2 + 100^2
			.at(48, 50, 400, 700)    // west: 100^2 + 200^2
			.at(50, 52, 500, 600);   // north: 300^2
	}

	/** A projector with an explicit canvas point per tile; every tile not listed is off screen. */
	private static final class MapProjector implements WorkbenchTiles.Projector
	{
		private final Map<Integer, Point> points = new HashMap<>();

		MapProjector at(int sceneX, int sceneY, int canvasX, int canvasY)
		{
			points.put(key(sceneX, sceneY), new Point(canvasX, canvasY));
			return this;
		}

		@Override
		public Point groundPoint(int sceneX, int sceneY)
		{
			return points.get(key(sceneX, sceneY));
		}
	}

	/** Collision-free tile key; the offset keeps the coordinates just outside the scene distinct. */
	private static int key(int x, int y)
	{
		return (x + 1024) * 4096 + (y + 1024);
	}
}
