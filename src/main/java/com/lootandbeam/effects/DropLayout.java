package com.lootandbeam.effects;

import com.lootandbeam.model.ObjectBudget;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.runelite.api.coords.WorldPoint;

/**
 * Who gets how many objects, over every beamed drop on the ground. Pure.
 *
 * <p>Drops RANK priority first, then by value, then newest. A drop is BIG when it is priority, or the big drop
 * value is above 0 and it is worth at least that; on a tile holding a big drop every other drop is QUIET. The
 * screen budget holds over all drops and {@link ObjectBudget#POOL} over each tile. In rank order every drop
 * first gets one object, then every drop that is not quiet is raised towards what it wants.
 */
public final class DropLayout {
	/** One item on one tile. */
	public static final class Drop {
		public final WorldPoint tile;
		public final int itemId;
		public final boolean priority;
		/** gp of everything of that item on the tile. */
		public final long value;
		/** Higher is newer. */
		public final long recency;
		/** Objects its beam registers with a whole pool to itself. */
		public final int wanted;

		public Drop(WorldPoint tile, int itemId, boolean priority, long value, long recency, int wanted) {
			this.tile = tile;
			this.itemId = itemId;
			this.priority = priority;
			this.value = value;
			this.recency = recency;
			this.wanted = wanted;
		}
	}

	/** What one drop is shown with. */
	public static final class Share {
		/** 0 = not shown. */
		public final int objects;
		/** Shown as one of the item's own effects instead of the whole beam. */
		public final boolean small;
		/** Small because a big drop shares the tile: drawn at half size too. */
		public final boolean quiet;

		public Share(int objects, boolean small, boolean quiet) {
			this.objects = objects;
			this.small = small;
			this.quiet = quiet;
		}
	}

	private static final Comparator<Drop> RANK = Comparator.<Drop, Boolean>comparing(d -> !d.priority)
		.thenComparing(d -> d.value, Comparator.reverseOrder())
		.thenComparing(d -> d.recency, Comparator.reverseOrder());

	private DropLayout() {
	}

	/** @return one share per drop, in the order the drops were given */
	public static List<Share> layout(List<Drop> drops, int screenBudget, long bigDropValue) {
		int n = drops.size();
		Integer[] order = new Integer[n];
		Set<WorldPoint> bigTiles = new HashSet<>();
		boolean[] big = new boolean[n];
		for (int i = 0; i < n; i++) {
			order[i] = i;
			Drop d = drops.get(i);
			big[i] = d.priority || (bigDropValue > 0 && d.value >= bigDropValue);
			if (big[i]) {
				bigTiles.add(d.tile);
			}
		}
		Arrays.sort(order, (a, b) -> RANK.compare(drops.get(a), drops.get(b)));

		int[] objects = new int[n];
		int left = Math.max(0, screenBudget);
		Map<WorldPoint, Integer> used = new HashMap<>();
		for (int i : order) {
			Drop d = drops.get(i);
			if (left > 0 && d.wanted > 0 && used.getOrDefault(d.tile, 0) < ObjectBudget.POOL) {
				objects[i] = 1;
				left--;
				used.merge(d.tile, 1, Integer::sum);
			}
		}
		for (int i : order) {
			Drop d = drops.get(i);
			if (objects[i] == 0 || (!big[i] && bigTiles.contains(d.tile))) {
				continue;
			}
			int more = Math.max(0, Math.min(d.wanted - 1, Math.min(left, ObjectBudget.POOL - used.get(d.tile))));
			objects[i] += more;
			left -= more;
			used.merge(d.tile, more, Integer::sum);
		}

		List<Share> shares = new ArrayList<>(n);
		for (int i = 0; i < n; i++) {
			Drop d = drops.get(i);
			boolean quiet = !big[i] && bigTiles.contains(d.tile);
			boolean small = objects[i] > 0 && (quiet || (objects[i] == 1 && d.wanted > 1));
			shares.add(new Share(objects[i], small, quiet));
		}
		return shares;
	}
}
