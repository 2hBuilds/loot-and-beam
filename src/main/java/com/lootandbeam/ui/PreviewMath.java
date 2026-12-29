package com.lootandbeam.ui;

import com.lootandbeam.model.BeamDefinition;
import com.lootandbeam.model.BeamLayer;
import java.awt.Dimension;
import java.awt.Point;
import java.awt.Rectangle;
import javax.annotation.Nullable;
import net.runelite.api.CollisionDataFlag;
import net.runelite.api.Perspective;

/**
 * The pure geometry behind the live preview: which rectangle of the captured frame shows the effect
 * ({@link #cropBox}, over one tile or over the 3x3 an outer-lane orbit stands on — {@link #previewTilesWide}),
 * which three tiles near the player the previews stand on ({@link #pickWorkbench}), and how a pinned workbench
 * is stood on again ({@link #reuseWorkbench}). No client access — every game fact arrives as a number or
 * through the small functional interfaces on {@link WorkbenchTiles} — so all of it is unit-tested directly;
 * {@code BeamManager.pickWorkbench} feeds it the projected points, the collision flags and the tiles that
 * already carry a loot beam ({@link WorkbenchTiles.BeamedTiles}, F23) on the client thread, and
 * {@code PreviewService.cropSlot} feeds it the projected corners of the box.
 */
public final class PreviewMath {
	/** Half the minimum crop width in image pixels, so a distant tile still yields a usable image. */
	public static final int MIN_HALF_WIDTH = 40;
	/** Minimum padding above the top point and below the ground point, in image pixels. */
	public static final int MIN_PAD = 16;
	/** Baseline effect height projected above the tile, in local units (128 = one tile). */
	public static final int BASE_HEIGHT = 384;
	public static final int MIN_HEIGHT = 192;
	public static final int MAX_HEIGHT = 2048;

	/** One tile: a beam, and an orbit whose riders are all on the INNER lane (they stand on the drop tile). */
	public static final int TILES_ONE = 1;
	/**
	 * Three tiles: an orbit with a ring one tile out (radius 128, over the eight neighbours), so the picture is
	 * of the whole 3x3 or the riders are cut off it. Wider rings need more: {@link #previewTilesWide}.
	 */
	public static final int TILES_AROUND = 3;
	/** Local units per tile ({@link Perspective#LOCAL_TILE_SIZE}): the unit {@link #footprintHalf} answers in. */
	public static final int LOCAL_TILE_SIZE = Perspective.LOCAL_TILE_SIZE;

	/** Tiles between the centre of the workbench and each flank. */
	public static final int FLANK_GAP = 2;
	/**
	 * Tiles between the centre and each flank when a layer is wide. An object's {@code radius} decides how
	 * many tiles it occupies (RuneLiteObjectController.java:44-50); a recipe wider than one tile would share
	 * a tile's slots with a flank two tiles away. (The stock catalogue keeps every radius at 60 since
	 * 2026-09-04, so this is the exception, not the rule.)
	 */
	public static final int FLANK_GAP_WIDE = 3;

	/**
	 * Step distances tried for the centre tile, in order: two tiles from the player (keeps the player out of
	 * the crop), then three (still close, still clear of the player), then one — the cramped fallback.
	 */
	private static final int[] CENTRE_STEPS = {2, 3, 1};

	/**
	 * The four candidate directions as {@code {dx, dy}} unit steps in scene coordinates (+x east, +y north),
	 * listed in tie-break order: south, east, west, north. Iterating in this order and replacing only on a
	 * strictly smaller distance from the canvas centre makes an exact tie resolve to the earlier entry.
	 */
	private static final int[][] CENTRE_DIRS = {{0, -1}, {1, 0}, {-1, 0}, {0, 1}};

	private PreviewMath() {
	}

	/**
	 * Chooses the three tiles near the player that the builder's previews stand on (UX proposal section 3,
	 * E2; pinned-workbench rule C7, 2026-09-04; the beamed-tile rule F23, 2026-09-10). Pure: the scene is
	 * described by {@code sizeX}/{@code sizeY} ({@code WorldView.getSizeX()/getSizeY()}, WorldView.java:118,124
	 * — not the deprecated {@code LocalPoint.isInScene}), collisions by {@code flags}, the loot beams already
	 * standing by {@code beamed}, the camera by {@code projector} and the middle of the 3D viewport by
	 * {@code canvasCentreX/Y}.
	 * <p>
	 * The rule, exactly:
	 * <ol>
	 * <li><b>Centre candidates</b> are the four tiles in the compass directions from the player (N:
	 * {@code y+step}, S: {@code y-step}, E: {@code x+step}, W: {@code x-step}), tried by tier: two steps out
	 * first; if none survives, three steps out; if none survives, one step out. A candidate survives when it
	 * is inside the scene ({@code 0 .. sizeX-1} / {@code 0 .. sizeY-1}), walkable
	 * ({@code flagsAt(x, y) & CollisionDataFlag.BLOCK_MOVEMENT_FULL == 0}; that constant is
	 * {@code BLOCK_MOVEMENT_OBJECT | BLOCK_MOVEMENT_FLOOR_DECORATION | BLOCK_MOVEMENT_FLOOR} =
	 * {@code 0x100 | 0x40000 | 0x200000} = {@code 0x240100}, CollisionDataFlag.java:50-53, so walls, scenery
	 * and water are rejected while the purely directional flags are not), <b>free of a loot beam</b>
	 * ({@code beamed.beamedAt(x, y)} false — F23: a tile whose drop is already beaming would show the bench's
	 * copy of the beam on top of the real one, which is the "2 beams" the user saw on 2026-09-10) and on screen
	 * ({@code projector} returns non-null).</li>
	 * <li><b>Centre</b> is, among the first tier with survivors, the survivor whose projected ground point is
	 * nearest the canvas centre (squared Euclidean distance in canvas pixels) — the tile the player is most
	 * likely looking at. Exact ties prefer south, then east, then west, then north, so the choice is
	 * deterministic.</li>
	 * <li><b>Flanks</b> sit {@code gap} tiles either side of the centre along the axis perpendicular to the
	 * player-to-centre direction ({@code gap} = {@link #FLANK_GAP_WIDE} when {@code wide}, else
	 * {@link #FLANK_GAP}), and face the same survival test. The two survivors are ordered by canvas X: the
	 * smaller is LEFT, the larger is RIGHT (an exact tie puts the tile on the negative side of the
	 * perpendicular axis on the left). If only one survives it is LEFT when its canvas X is smaller than the
	 * centre's, otherwise RIGHT. A flank that does not survive is null and the panel shows a picture for that
	 * slot instead.</li>
	 * <li>If no centre survives, {@link WorkbenchTiles#none()} is returned and nothing is placed in the world —
	 * which the preview service says as "No room in front of you - step into the open" and its liveness tick
	 * then asks for again every five seconds (F21), so a bench refused because every tile round the player is
	 * beaming comes back by itself once the drops are picked up or the player steps away.</li>
	 * </ol>
	 * Ordering is by screen, never by axis: with the camera facing north the eastern flank is on the right,
	 * with the camera facing east the northern flank is. The result carries the flank axis
	 * ({@link WorkbenchTiles#axisX}/{@code axisY}) so the placement can be pinned and stood on again with
	 * {@link #reuseWorkbench}.
	 *
	 * @param playerSceneX  the player's scene X
	 * @param playerSceneY  the player's scene Y
	 * @param sizeX         the world view's X size; tiles at {@code sizeX} or beyond are outside the scene
	 * @param sizeY         the world view's Y size
	 * @param flags         collision flags per tile, 0 where the world view has no collision map
	 * @param beamed        which tiles already carry a loot beam (F23), or null when none can
	 * @param projector     the tile centre's canvas point, null off screen
	 * @param wide          whether any layer's effect has a footprint wider than one tile
	 * @param canvasCentreX canvas X of the middle of the 3D viewport
	 * @param canvasCentreY canvas Y of the middle of the 3D viewport
	 * @return the chosen tiles; {@link WorkbenchTiles#none()} when even the centre cannot be placed
	 */
	public static WorkbenchTiles pickWorkbench(int playerSceneX, int playerSceneY, int sizeX, int sizeY,
		WorkbenchTiles.CollisionFlags flags, @Nullable WorkbenchTiles.BeamedTiles beamed,
		WorkbenchTiles.Projector projector, boolean wide, int canvasCentreX, int canvasCentreY) {
		if (flags == null || projector == null) {
			return WorkbenchTiles.none();
		}

		WorkbenchTiles.Tile centre = null;
		int[] dir = null;
		long best = Long.MAX_VALUE;
		for (int step : CENTRE_STEPS) {
			for (int[] d : CENTRE_DIRS) {
				WorkbenchTiles.Tile t = survivor(playerSceneX + d[0] * step, playerSceneY + d[1] * step,
					sizeX, sizeY, flags, beamed, projector);
				if (t == null) {
					continue;
				}
				long dx = (long) t.canvasX - canvasCentreX;
				long dy = (long) t.canvasY - canvasCentreY;
				long distance = dx * dx + dy * dy;
				// Strictly smaller, so a tie keeps the earlier direction: south, east, west, north.
				if (centre == null || distance < best) {
					centre = t;
					dir = d;
					best = distance;
				}
			}
			if (centre != null) {
				break;
			}
		}
		if (centre == null) {
			return WorkbenchTiles.none();
		}

		// Perpendicular unit step: the components of the player-to-centre direction, swapped. North/south
		// centres flank east/west, east/west centres flank north/south.
		return withFlanks(centre, Math.abs(dir[1]), Math.abs(dir[0]), sizeX, sizeY, flags, beamed, projector, wide);
	}

	/**
	 * Stands a pinned workbench on its tiles again (C7). The centre is the anchor's tile, given in scene
	 * coordinates of the current scene; it is kept when it is inside the scene, walkable (the same
	 * {@code BLOCK_MOVEMENT_FULL} test as a fresh pick) and free of a loot beam (F23: a drop has started beaming
	 * on the pinned tile since it was pinned, and the bench must not stand inside it), <b>whether or not it is
	 * on screen</b> — a pinned tile the camera has turned away from is returned as
	 * {@link WorkbenchTiles.Tile#offScreen}, so the beams stay where they are and only the picture is missing.
	 * The flanks are re-derived from the anchor's axis exactly as a fresh pick derives them (in scene, walkable,
	 * unbeamed and on screen; ordered by canvas X). When the centre is off screen and only one flank survives,
	 * there is no screen order to go by and the negative side of the axis is LEFT. The player's position plays no
	 * part: whether the player is still within reach of the pin is the caller's decision, made before this is
	 * called.
	 *
	 * @param beamed which tiles already carry a loot beam (F23), or null when none can
	 * @return the tiles; {@link WorkbenchTiles#none()} when the centre is outside the scene, blocked or beamed,
	 * which tells the caller to pick afresh
	 */
	public static WorkbenchTiles reuseWorkbench(int centreSceneX, int centreSceneY, int axisX, int axisY,
		int sizeX, int sizeY, WorkbenchTiles.CollisionFlags flags, @Nullable WorkbenchTiles.BeamedTiles beamed,
		WorkbenchTiles.Projector projector, boolean wide) {
		if (flags == null || projector == null) {
			return WorkbenchTiles.none();
		}
		if (!inScene(centreSceneX, centreSceneY, sizeX, sizeY) || taken(centreSceneX, centreSceneY, flags, beamed)) {
			return WorkbenchTiles.none();
		}
		Point p = projector.groundPoint(centreSceneX, centreSceneY);
		WorkbenchTiles.Tile centre = p == null
			? WorkbenchTiles.Tile.offScreen(centreSceneX, centreSceneY)
			: new WorkbenchTiles.Tile(centreSceneX, centreSceneY, p.x, p.y);
		int ay = axisY != 0 ? 1 : 0;
		return withFlanks(centre, ay == 0 ? 1 : 0, ay, sizeX, sizeY, flags, beamed, projector, wide);
	}

	/** The flanks {@code gap} tiles either side of {@code centre} along the axis, ordered by screen X. */
	private static WorkbenchTiles withFlanks(WorkbenchTiles.Tile centre, int axisX, int axisY, int sizeX, int sizeY,
		WorkbenchTiles.CollisionFlags flags, @Nullable WorkbenchTiles.BeamedTiles beamed,
		WorkbenchTiles.Projector projector, boolean wide) {
		int gap = wide ? FLANK_GAP_WIDE : FLANK_GAP;
		WorkbenchTiles.Tile negative = survivor(centre.sceneX - axisX * gap, centre.sceneY - axisY * gap,
			sizeX, sizeY, flags, beamed, projector);
		WorkbenchTiles.Tile positive = survivor(centre.sceneX + axisX * gap, centre.sceneY + axisY * gap,
			sizeX, sizeY, flags, beamed, projector);

		WorkbenchTiles.Tile left = null;
		WorkbenchTiles.Tile right = null;
		if (negative != null && positive != null) {
			boolean negativeIsLeft = negative.canvasX <= positive.canvasX;
			left = negativeIsLeft ? negative : positive;
			right = negativeIsLeft ? positive : negative;
		} else if (negative != null || positive != null) {
			WorkbenchTiles.Tile only = negative != null ? negative : positive;
			// Against an off-screen (pinned) centre there is no screen order: the negative side goes left.
			boolean isLeft = centre.onScreen ? only.canvasX < centre.canvasX : only == negative;
			if (isLeft) {
				left = only;
			} else {
				right = only;
			}
		}
		return new WorkbenchTiles(left, centre, right, axisX, axisY);
	}

	/** One candidate tile: null unless it is inside the scene, walkable, free of a loot beam and on screen. */
	@Nullable private static WorkbenchTiles.Tile survivor(int sceneX, int sceneY, int sizeX, int sizeY,
		WorkbenchTiles.CollisionFlags flags, @Nullable WorkbenchTiles.BeamedTiles beamed,
		WorkbenchTiles.Projector projector) {
		if (!inScene(sceneX, sceneY, sizeX, sizeY) || taken(sceneX, sceneY, flags, beamed)) {
			return null;
		}
		Point p = projector.groundPoint(sceneX, sceneY);
		if (p == null) {
			return null;
		}
		return new WorkbenchTiles.Tile(sceneX, sceneY, p.x, p.y);
	}

	private static boolean inScene(int sceneX, int sceneY, int sizeX, int sizeY) {
		return sceneX >= 0 && sceneY >= 0 && sceneX < sizeX && sceneY < sizeY;
	}

	/**
	 * Whether the workbench may not use that tile: the ground refuses it ({@link #blocked}) or a loot beam is
	 * already standing on it (F23). The two are one test because the answer is the same — the tile is somebody
	 * else's, take the next one.
	 */
	private static boolean taken(int sceneX, int sceneY, WorkbenchTiles.CollisionFlags flags,
		@Nullable WorkbenchTiles.BeamedTiles beamed) {
		return blocked(sceneX, sceneY, flags) || (beamed != null && beamed.beamedAt(sceneX, sceneY));
	}

	private static boolean blocked(int sceneX, int sceneY, WorkbenchTiles.CollisionFlags flags) {
		return (flags.flagsAt(sceneX, sceneY) & CollisionDataFlag.BLOCK_MOVEMENT_FULL) != 0;
	}

	/**
	 * The crop box, in IMAGE pixels, around a tile whose centre projected to {@code (groundX, groundY)} and
	 * whose top-of-effect point projected to {@code (topX, topY)} in CANVAS pixels. The captured frame may be a
	 * different size from the canvas (stretched mode, HiDPI scaling), so canvas points are scaled by the
	 * image/canvas ratio first. The box is widened to a beam-ish aspect, padded, then clamped to the image.
	 *
	 * <p>Over a box several tiles across (C17): the one-tile box, then widened and lifted to hold
	 * {@code groundFootprint} as well — the CANVAS bounding box of the ground corners of the
	 * {@code tilesWide} x {@code tilesWide} square centred on the tile, which the caller projects
	 * ({@link #footprintHalf} gives the corner offset). An orbit's outer lane stands its riders
	 * on the eight neighbours, and a picture of the middle tile alone would cut them off (§D, "Orbit
	 * pictures").
	 *
	 * <p>Exactly: the footprint's edges are scaled to image pixels like every other point; the box stays
	 * SYMMETRIC about the one-tile box's centre (so the picture is still centred on the beam) and grows to
	 * {@code max(halfW, furthest footprint edge from that centre + pad)}; its top rises to the footprint's top
	 * edge less the effect's height (a rider on the far tile stands as tall as one on the middle tile) less the
	 * pad, and its bottom drops to the footprint's bottom edge plus the same 1.5x pad the ground point gets.
	 * The clamp to the image and the "too small is nothing" rule are unchanged, so a 3-tile box at the edge of
	 * the screen is cut down to what was captured rather than refused.
	 *
	 * @param groundFootprint the box's ground corners in canvas pixels, or null for one tile
	 * @return the clamped box, or null when it would be empty (tile off screen, degenerate sizes)
	 */
	@Nullable public static Rectangle cropBox(int groundX, int groundY, int topX, int topY, int canvasW, int canvasH,
		int imageW, int imageH, @Nullable Rectangle groundFootprint) {
		if (canvasW <= 0 || canvasH <= 0 || imageW <= 0 || imageH <= 0) {
			return null;
		}
		double sx = imageW / (double) canvasW;
		double sy = imageH / (double) canvasH;
		double gx = groundX * sx;
		double gy = groundY * sy;
		double tx = topX * sx;
		double ty = topY * sy;

		double height = Math.max(1.0, Math.abs(gy - ty));
		double pad = Math.max(MIN_PAD, height / 5.0);
		double halfW = Math.max(MIN_HALF_WIDTH, height * 0.55);
		double cx = (gx + tx) / 2.0;
		double top = Math.min(gy, ty) - pad;
		// A little more room under the ground point: the loot pile and the base of the effect sit there.
		double bottom = Math.max(gy, ty) + pad * 1.5;

		if (groundFootprint != null && groundFootprint.width >= 0 && groundFootprint.height >= 0) {
			double left = groundFootprint.x * sx;
			double right = (groundFootprint.x + groundFootprint.width) * sx;
			double up = groundFootprint.y * sy;
			double down = (groundFootprint.y + groundFootprint.height) * sy;
			halfW = Math.max(halfW, Math.max(cx - left, right - cx) + pad);
			// The riders standing on those tiles are as tall as the one on the middle tile.
			top = Math.min(top, up - height - pad);
			bottom = Math.max(bottom, down + pad * 1.5);
		}

		int boxLeft = (int) Math.floor(cx - halfW);
		int boxRight = (int) Math.ceil(cx + halfW);
		int boxTop = (int) Math.floor(top);
		int boxBottom = (int) Math.ceil(bottom);

		Rectangle box = new Rectangle(boxLeft, boxTop, boxRight - boxLeft, boxBottom - boxTop);
		Rectangle clamped = box.intersection(new Rectangle(0, 0, imageW, imageH));
		if (clamped.isEmpty() || clamped.width < 8 || clamped.height < 8) {
			return null;
		}
		return clamped;
	}

	/**
	 * How far from the tile centre, in LOCAL units (128 = one tile), the ground corners of a
	 * {@code tilesWide}-tile box sit: {@code tilesWide * 128 / 2}, so 192 for the 3x3 of an outer lane. 0 for
	 * one tile or less — there are no corners to project, and {@link #cropBox} takes null for the footprint.
	 */
	public static int footprintHalf(int tilesWide) {
		return tilesWide <= TILES_ONE ? 0 : tilesWide * LOCAL_TILE_SIZE / 2;
	}

	/**
	 * How many tiles across the picture of {@code def} has to be: enough odd count of tiles to hold the widest
	 * enabled ring ({@link #tilesForRadius}: 1 for a centre piece or a ring on the tile, 3 for one tile out,
	 * 5 for two tiles and so on). Disabled layers do not count, exactly as in {@link #previewHeight}. This is the one rule: the
	 * live preview crops each slot by it, and {@code BuilderTab} passes it to
	 * {@link PreviewService#captureCentre(int, int, int, int, java.util.function.Consumer)} for the picture a
	 * saved beam or orbit is shown with.
	 */
	public static int previewTilesWide(@Nullable BeamDefinition def) {
		int tiles = TILES_ONE;
		if (def != null && def.layers != null) {
			for (BeamLayer l : def.layers) {
				if (l != null && l.enabled) {
					tiles = Math.max(tiles, tilesForRadius(l.orbitRadius));
				}
			}
		}
		return tiles;
	}

	/**
	 * Tiles across a picture that holds a rider circling at {@code radius}: the rider's own radius
	 * ({@link BeamLayer#RIDER_RADIUS}) counts, and a rider that stays inside the tile (radius + 20 &lt;= 64) needs
	 * just the one - 1, 3, 5, 7 or 9.
	 */
	public static int tilesForRadius(int radius) {
		if (radius < BeamLayer.MIN_ORBIT_RADIUS) {
			return TILES_ONE;
		}
		int reach = radius + BeamLayer.RIDER_RADIUS - LOCAL_TILE_SIZE / 2;
		return TILES_ONE + 2 * Math.max(0, (reach + LOCAL_TILE_SIZE - 1) / LOCAL_TILE_SIZE);
	}

	/**
	 * How far above the tile (local units) the top of the preview box should be projected: the base effect
	 * height scaled by the tallest enabled layer, lifted by the highest height offset and bob. Disabled layers
	 * do not count. Clamped to {@link #MIN_HEIGHT}..{@link #MAX_HEIGHT}.
	 */
	public static int previewHeight(@Nullable BeamDefinition def) {
		int h = BASE_HEIGHT;
		if (def != null && def.layers != null) {
			for (BeamLayer l : def.layers) {
				if (l == null || !l.enabled) {
					continue;
				}
				int scaled = (int) ((long) BASE_HEIGHT * Math.max(5, l.scalePct) / 100);
				h = Math.max(h, scaled + Math.max(0, l.heightOffset) + Math.max(0, l.bobAmplitude));
			}
		}
		return Math.max(MIN_HEIGHT, Math.min(MAX_HEIGHT, h));
	}

	/** Scales (w, h) to fit within (maxW, maxH) keeping the aspect ratio; never returns a zero dimension. */
	public static Dimension fit(int w, int h, int maxW, int maxH) {
		if (w <= 0 || h <= 0) {
			return new Dimension(Math.max(1, maxW), Math.max(1, maxH));
		}
		double scale = Math.min(maxW / (double) w, maxH / (double) h);
		return new Dimension(Math.max(1, (int) Math.round(w * scale)), Math.max(1, (int) Math.round(h * scale)));
	}
}
