package com.lootandbeam.ui;

import java.awt.Point;
import javax.annotation.Nullable;
import net.runelite.api.coords.WorldPoint;

/**
 * The row of tiles near the player that the builder stands its live previews on: the "workbench" of the UX
 * proposal (docs/ux-builder-proposal-2026-09-02.md, sections 2.1 / 2.2 "In the world" and 3 E2).
 * <p>
 * Three slots, always named from the player's point of view <b>on screen</b>: {@link Slot#CENTRE} holds the
 * beam as it stands (the whole beam after a toggle, NOW while editing) and is the only slot used when
 * nothing is in progress; {@link Slot#LEFT} and {@link Slot#RIGHT} hold the two comparison previews and
 * are null whenever their tile cannot be used. A slot with no tile is not an error: the panel shows that slot's
 * catalogue composite instead (state F of the proposal).
 * <p>
 * The workbench is <b>pinned</b> (C7, 2026-09-04): the first placement picks the tiles
 * ({@link PreviewMath#pickWorkbench}) and remembers them as an {@link Anchor}; later requests stand on the
 * same tiles ({@link PreviewMath#reuseWorkbench}) while the anchor still fits, so the previews do not wander
 * as the player steps about or the camera turns.
 * <p>
 * Immutable, and free of every client type: the only RuneLite classes here are the plain constants class
 * {@code CollisionDataFlag} and the plain value class {@link WorldPoint}. {@link PreviewMath} builds one from
 * three small functional interfaces ({@link CollisionFlags}, {@link Projector}, {@link BeamedTiles}), so the
 * whole rule is unit-testable off the client thread. The glue that fills those interfaces from the live client
 * ({@code BeamManager.pickWorkbench}) is the only part that touches the game, and it runs on the client thread.
 *
 * @see PreviewMath#pickWorkbench(int, int, int, int, WorkbenchTiles.CollisionFlags, WorkbenchTiles.BeamedTiles, WorkbenchTiles.Projector, boolean, int, int)
 * @see PreviewMath#reuseWorkbench(int, int, int, int, int, int, WorkbenchTiles.CollisionFlags, WorkbenchTiles.BeamedTiles, WorkbenchTiles.Projector, boolean)
 */
public final class WorkbenchTiles {
	/** The three preview positions, named as the player sees them on screen, not by compass direction. */
	public enum Slot {
		LEFT,
		CENTRE,
		RIGHT
	}

	/**
	 * One chosen tile: where it is in the scene, and where its centre landed on the canvas. The canvas point
	 * is kept because the ordering rules are screen rules — the centre is the survivor nearest the middle of
	 * the screen and the flanks are sorted by screen X — so the projection that chose the tile is worth
	 * carrying to whoever spawns and crops it. A pinned centre the camera has turned away from is
	 * {@link #offScreen}: it keeps its scene position and has no canvas point.
	 */
	public static final class Tile {
		/** Scene X of the tile, {@code 0 .. WorldView.getSizeX() - 1}. */
		public final int sceneX;
		/** Scene Y of the tile, {@code 0 .. WorldView.getSizeY() - 1}. */
		public final int sceneY;
		/**
		 * Whether the tile centre projected onto the canvas when the tile was chosen. A fresh pick only ever
		 * chooses tiles that did; a pinned tile ({@link PreviewMath#reuseWorkbench}) stays chosen when the
		 * camera has turned away from it, and then this is false and the canvas fields are meaningless
		 * ({@link Integer#MIN_VALUE}).
		 */
		public final boolean onScreen;
		/** Canvas X of the tile centre's ground point, in canvas pixels (X grows to the right). */
		public final int canvasX;
		/** Canvas Y of the tile centre's ground point, in canvas pixels (Y grows DOWNWARD). */
		public final int canvasY;

		public Tile(int sceneX, int sceneY, int canvasX, int canvasY) {
			this(sceneX, sceneY, canvasX, canvasY, true);
		}

		private Tile(int sceneX, int sceneY, int canvasX, int canvasY, boolean onScreen) {
			this.sceneX = sceneX;
			this.sceneY = sceneY;
			this.canvasX = canvasX;
			this.canvasY = canvasY;
			this.onScreen = onScreen;
		}

		/** A pinned tile the camera has turned away from: its scene position, and no canvas point. */
		public static Tile offScreen(int sceneX, int sceneY) {
			return new Tile(sceneX, sceneY, Integer.MIN_VALUE, Integer.MIN_VALUE, false);
		}

		@Override public boolean equals(Object o) {
			if (this == o) {
				return true;
			}
			if (!(o instanceof Tile)) {
				return false;
			}
			Tile t = (Tile) o;
			return sceneX == t.sceneX && sceneY == t.sceneY && canvasX == t.canvasX && canvasY == t.canvasY
				&& onScreen == t.onScreen;
		}

		@Override public int hashCode() {
			int h = sceneX;
			h = 31 * h + sceneY;
			h = 31 * h + canvasX;
			h = 31 * h + canvasY;
			h = 31 * h + (onScreen ? 1 : 0);
			return h;
		}

		@Override public String toString() {
			return "Tile[scene=" + sceneX + "," + sceneY + " canvas="
				+ (onScreen ? canvasX + "," + canvasY : "off screen") + "]";
		}
	}

	/**
	 * The pin (C7): where the workbench stands, kept from one request to the next. Holds the centre tile in
	 * WORLD coordinates (scene coordinates die with the scene; the plane rides inside the point), the world
	 * view it was chosen in, and the flank axis, so a later request can stand on the same three tiles without
	 * knowing where the player was when they were picked. Whether the pin still fits is decided by the live
	 * glue ({@code BeamManager.pickWorkbench}): same world view and plane, the player within {@link #REACH}
	 * tiles (Chebyshev) of the centre, the centre in the scene and not blocked. The camera moving, or the
	 * centre going off screen, never unpins. Immutable.
	 */
	public static final class Anchor {
		/** How far (Chebyshev tiles) the player may stray from the centre before the workbench is picked afresh. */
		public static final int REACH = 6;

		/** The centre tile, in world coordinates; its plane is the plane the workbench was pinned on. */
		public final WorldPoint centre;
		/** {@code WorldView.getId()} of the view the tiles live in. */
		public final int worldViewId;
		/** The flank axis: {@code (1, 0)} for flanks east and west of the centre, {@code (0, 1)} for north and south. */
		public final int axisX;
		public final int axisY;

		/**
		 * @param axisX the flank axis' X component; only whether it is zero matters
		 * @param axisY the flank axis' Y component: a non-zero value means a north/south axis, else east/west
		 */
		public Anchor(WorldPoint centre, int worldViewId, int axisX, int axisY) {
			if (centre == null) {
				throw new IllegalArgumentException("centre");
			}
			this.centre = centre;
			this.worldViewId = worldViewId;
			this.axisY = axisY != 0 ? 1 : 0;
			this.axisX = axisY != 0 ? 0 : 1;
		}

		/** The plane the workbench was pinned on. */
		public int plane() {
			return centre.getPlane();
		}

		@Override public boolean equals(Object o) {
			if (this == o) {
				return true;
			}
			if (!(o instanceof Anchor)) {
				return false;
			}
			Anchor a = (Anchor) o;
			return centre.equals(a.centre) && worldViewId == a.worldViewId && axisX == a.axisX && axisY == a.axisY;
		}

		@Override public int hashCode() {
			int h = centre.hashCode();
			h = 31 * h + worldViewId;
			h = 31 * h + axisX;
			h = 31 * h + axisY;
			return h;
		}

		@Override public String toString() {
			return "Anchor[centre=" + centre + " worldView=" + worldViewId + " axis=" + axisX + "," + axisY + "]";
		}
	}

	/**
	 * The collision flags of a scene tile. The caller reads them once per pick on the client thread from
	 * {@code WorldView.getCollisionMaps()[plane].getFlags()[x][y]}; that array is {@code @Nullable}
	 * (WorldView.java:81-82), so <b>return 0 when there is no collision map</b> — an unknown tile is treated
	 * as walkable rather than losing the whole workbench. Out-of-range coordinates are never passed in:
	 * {@link PreviewMath} bounds-checks against the world view's size first.
	 */
	public interface CollisionFlags {
		int flagsAt(int sceneX, int sceneY);
	}

	/**
	 * Whether a scene tile already carries a LOOT beam (hardening contract F23, 2026-09-10). A tile that does is
	 * refused for the workbench exactly as a blocked one is: the bench would stand its copy of the beam beside -
	 * or inside - the drop's own, which is what the user saw as "2 beams" on 2026-09-10.
	 * <p>
	 * The caller answers it from the renderer's OWN record of what it has standing
	 * ({@code BeamManager.beamedTiles}, read on the client thread), never from {@code Tile.getGroundItems()}: an
	 * item on the ground has a beam only when it is assigned and the gate let it through, and a beam playing its
	 * exit animation is still in the world after its item has gone. The workbench's own previews are NOT beams
	 * here - a pinned bench must be allowed to stand on the tile it is already standing on.
	 *
	 * @return true when a loot beam is standing (or fading out) on that scene tile of the world view and plane
	 * the pick is for
	 */
	public interface BeamedTiles {
		boolean beamedAt(int sceneX, int sceneY);
	}

	/**
	 * Projects the centre of a scene tile to the canvas. The caller wraps
	 * {@code Perspective.localToCanvas(client, LocalPoint.fromScene(x, y, wv), plane)}, which returns null
	 * when the tile is off screen and handles a boat's sub-view itself (Perspective.java:127-161), and
	 * converts its {@code net.runelite.api.Point} to the {@link Point} used here so this rule stays free of
	 * client types.
	 *
	 * @return the tile centre's ground point in canvas pixels, or null when it is off screen
	 */
	public interface Projector {
		@Nullable Point groundPoint(int sceneX, int sceneY);
	}

	private static final WorkbenchTiles NONE = new WorkbenchTiles(null, null, null);

	/** The comparison preview drawn to the left on screen (BEFORE: the beam without the last click / edit). */
	@Nullable public final Tile left;
	/** The beam as it would be. The only slot used when nothing is in progress. */
	@Nullable public final Tile centre;
	/** The comparison preview drawn to the right on screen (the toggled effect alone / THIS LAYER). */
	@Nullable public final Tile right;
	/**
	 * The flank axis the flanks stand on, as a unit step from the centre: {@code (1, 0)} east/west,
	 * {@code (0, 1)} north/south. Carried so the placement can be pinned ({@link Anchor}).
	 */
	public final int axisX;
	public final int axisY;

	/** A row whose flanks stand east and west of the centre. */
	public WorkbenchTiles(@Nullable Tile left, @Nullable Tile centre, @Nullable Tile right) {
		this(left, centre, right, 1, 0);
	}

	/**
	 * @param axisX the flank axis' X component; only whether it is zero matters
	 * @param axisY the flank axis' Y component: non-zero means a north/south axis, else east/west
	 */
	public WorkbenchTiles(@Nullable Tile left, @Nullable Tile centre, @Nullable Tile right, int axisX, int axisY) {
		this.left = left;
		this.centre = centre;
		this.right = right;
		this.axisY = axisY != 0 ? 1 : 0;
		this.axisX = axisY != 0 ? 0 : 1;
	}

	/** The empty workbench: nothing near the player can be used, so every slot falls back to a picture. */
	public static WorkbenchTiles none() {
		return NONE;
	}

	/** The tile for {@code slot}, or null when that slot has none (a null slot also yields null). */
	@Nullable public Tile get(@Nullable Slot slot) {
		if (slot == null) {
			return null;
		}
		switch (slot) {
			case LEFT:
				return left;
			case CENTRE:
				return centre;
			case RIGHT:
				return right;
			default:
				return null;
		}
	}

	/** Whether the centre tile exists, i.e. whether anything at all can be shown in the world. */
	public boolean hasCentre() {
		return centre != null;
	}

	@Override public String toString() {
		return "WorkbenchTiles[left=" + left + " centre=" + centre + " right=" + right + " axis=" + axisX + "," + axisY + "]";
	}
}
