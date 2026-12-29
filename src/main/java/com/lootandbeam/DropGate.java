package com.lootandbeam;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.runelite.api.Tile;
import net.runelite.api.TileItem;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;

/**
 * The ground-item bookkeeping behind Loot and Beam's drop effects, with no client, config or injection:
 * every input is a parameter, so the decisions are unit-testable off the client thread.
 *
 * It answers one question and remembers one thing: is this spawn worth looking at ({@link #acceptsSpawn}),
 * and WHAT LIES ON EACH TILE: one {@link Stack} per tile and canonical item id - how many beamed TileItems of
 * it lie there, their total quantity and how recently one arrived. That is what the layout pass reads; which
 * beams are standing is {@code BeamManager}'s record, not this one's.
 *
 * <p>Since F3 (D1, 2026-09-09) the record is also filled by the plugin's {@code rescan()} - the deliberate
 * walk of the tiles already loaded that beams the piles lying there when the store publishes, when an
 * assignment is written or when a config switch widens what may beam. A rescan passes {@link #RESCAN_TICK},
 * so the plugin-start suppression window never touches it.
 *
 * Not thread-safe: the plugin only touches it from the client thread - event handlers are on it already, and
 * startUp, shutDown, the rescan and the config sweep (none of which is) hop with {@code clientThread}.
 */
final class DropGate {
	/**
	 * Ticks after PLUGIN START during which replayed ItemSpawned events are ignored. The client replays
	 * ItemSpawned for every item already on the ground when a plugin starts, and it does so before the store
	 * has necessarily finished loading, so those replays could not be answered anyway; the piles that carry an
	 * assignment are beamed a moment later by the plugin's own rescan, which the store's load fires (F3).
	 *
	 * <p>LOGIN no longer arms this window (F3, user decision D1): the client posts GameStateChanged(LOGGED_IN)
	 * and then replays one ItemSpawned per pile in the SAME call at the same tick, so a window armed there
	 * discarded the whole replay and every pile already lying there lost its beam on every teleport, region
	 * line, world hop and relog. That replay is now the very thing that puts those beams back.
	 */
	private static final int START_SUPPRESS_TICKS = 2;

	/**
	 * A tick that is past every suppression window, for the plugin's deliberate {@code rescan()} of the tiles
	 * already loaded (F3). A rescan is not a replayed event - it is what beams the piles lying around the
	 * player when the store publishes, when an assignment is written and when a config switch widens what may
	 * beam - so it is never suppressed; nothing else may use it.
	 */
	static final int RESCAN_TICK = Integer.MAX_VALUE;

	/** Everything of one item on one tile. */
	static final class Stack {
		final Tile tile;
		final WorldPoint point;
		final int itemId;
		final int worldViewId;
		/** TileItems of the item there. */
		int count;
		/** Their quantities added up, never below 0. */
		long quantity;
		/** Higher is newer. */
		long recency;

		private Stack(Tile tile, int itemId) {
			this.tile = tile;
			this.point = tile.getWorldLocation();
			this.itemId = itemId;
			LocalPoint local = tile.getLocalLocation();
			// -1 is the top-level world view
			this.worldViewId = local == null ? -1 : local.getWorldView();
		}
	}

	/** A tile with nothing left on it is dropped from the map entirely. */
	private final Map<WorldPoint, Map<Integer, Stack>> tiles = new LinkedHashMap<>();

	private long arrivals;

	/** Spawns are ignored while the tick count is below this; 0 (the initial value) suppresses nothing. */
	private int suppressUntilTick;

	/**
	 * Starts (or restarts) the plugin-start suppression window: spawns are ignored while the tick count is below
	 * {@code currentTick + START_SUPPRESS_TICKS}; that tick itself is accepted (DropGateTest pins the boundary).
	 *
	 * <p>The plugin arms it from {@code startUp} and nowhere else - see {@link #START_SUPPRESS_TICKS}.
	 *
	 * @param currentTick the client tick count the window starts from
	 */
	void suppressFrom(int currentTick) {
		suppressUntilTick = currentTick + START_SUPPRESS_TICKS;
	}

	/**
	 * The cheap half of the spawn decision, meant to run before the caller pays for canonicalisation.
	 *
	 * @param currentTick  the client tick count of the spawn, or {@link #RESCAN_TICK} for a rescan
	 * @param beamsEnabled the enableBeams config value
	 * @param ownDropsOnly the ownDropsOnly config value
	 * @param ownership    the spawned item's {@code TileItem.OWNERSHIP_*} value
	 * @return false when beams are off, when the suppression window is still open, or when only our own
	 *         drops count and this item is neither ours nor our group's; true otherwise
	 */
	boolean acceptsSpawn(int currentTick, boolean beamsEnabled, boolean ownDropsOnly, int ownership) {
		if (!beamsEnabled) {
			return false;
		}
		if (currentTick < suppressUntilTick) {
			return false;
		}
		return !ownDropsOnly
			|| ownership == TileItem.OWNERSHIP_SELF
			|| ownership == TileItem.OWNERSHIP_GROUP;
	}

	/**
	 * Records one more beamed TileItem of an item on a tile and makes that item the newest there.
	 *
	 * @param canonicalItemId canonical id of the item that spawned there
	 * @param quantity        its stack size
	 */
	void shown(Tile tile, int canonicalItemId, long quantity) {
		Stack s = stack(tile, canonicalItemId);
		s.count++;
		s.quantity += Math.max(0, quantity);
		s.recency = ++arrivals;
	}

	/** Sets what lies on a tile to what a walk of it found; an item already recorded keeps its recency. */
	void restock(Tile tile, int canonicalItemId, int count, long quantity) {
		Stack s = stack(tile, canonicalItemId);
		s.count = count;
		s.quantity = Math.max(0, quantity);
		if (s.recency == 0) {
			s.recency = ++arrivals;
		}
	}

	private Stack stack(Tile tile, int canonicalItemId) {
		return tiles.computeIfAbsent(tile.getWorldLocation(), k -> new LinkedHashMap<>())
			.computeIfAbsent(canonicalItemId, k -> new Stack(tile, canonicalItemId));
	}

	/** A recorded stack grew or shrank by {@code delta}; an item not recorded on the tile changes nothing. */
	void changed(WorldPoint tile, int canonicalItemId, long delta) {
		Stack s = get(tile, canonicalItemId);
		if (s != null) {
			s.quantity = Math.max(0, s.quantity + delta);
		}
	}

	private Stack get(WorldPoint tile, int canonicalItemId) {
		Map<Integer, Stack> items = tiles.get(tile);
		return items == null ? null : items.get(canonicalItemId);
	}

	/**
	 * Whether anything is recorded on a tile, whatever the item.
	 *
	 * @param tile world location to test
	 * @return true when {@link #shown} recorded an item here that has not despawned or been cleared since
	 */
	boolean hasShown(WorldPoint tile) {
		return tiles.containsKey(tile);
	}

	/**
	 * Whether a particular item is recorded on a tile.
	 *
	 * @param tile            world location to test
	 * @param canonicalItemId canonical id of the item
	 * @return true when at least one beamed TileItem of that item is recorded there
	 */
	boolean isShown(WorldPoint tile, int canonicalItemId) {
		return countOn(tile, canonicalItemId) > 0;
	}

	/**
	 * One beamed TileItem of an item has left a tile: its count drops by one, and when that was the last of
	 * them the item stops being recorded there. The gate's own record is what answers, never
	 * {@code Tile.getGroundItems()}, which can still list the TileItem that is despawning. An item that is not
	 * recorded on the tile changes nothing.
	 */
	void despawned(WorldPoint tile, int canonicalItemId, long quantity) {
		Stack s = get(tile, canonicalItemId);
		if (s == null) {
			return;
		}
		s.count--;
		s.quantity = Math.max(0, s.quantity - Math.max(0, quantity));
		if (s.count <= 0) {
			Map<Integer, Stack> items = tiles.get(tile);
			items.remove(canonicalItemId);
			if (items.isEmpty()) {
				tiles.remove(tile);
			}
		}
	}

	/** Every recorded stack. */
	List<Stack> stacks() {
		List<Stack> out = new ArrayList<>();
		for (Map<Integer, Stack> items : tiles.values()) {
			out.addAll(items.values());
		}
		return out;
	}

	/** Forgets what lay in an unloaded world view. */
	void dropWorldView(int worldViewId) {
		for (Map<Integer, Stack> items : tiles.values()) {
			items.values().removeIf(s -> s.worldViewId == worldViewId);
		}
		tiles.values().removeIf(Map::isEmpty);
	}

	/**
	 * Forgets every beamed tile, for scene loads, logout, world hops, the config sweep and shutdown.
	 * Deliberately leaves the suppression window in force: it is keyed on the tick count, not the scene.
	 */
	void clear() {
		tiles.clear();
	}

	/**
	 * Test seam.
	 *
	 * @return how many tiles carry at least one recorded item
	 */
	int shownCount() {
		return tiles.size();
	}

	/**
	 * Test seam.
	 *
	 * @return how many beamed TileItems of that item are recorded on the tile
	 */
	int countOn(WorldPoint tile, int canonicalItemId) {
		Stack s = get(tile, canonicalItemId);
		return s == null ? 0 : s.count;
	}
}
