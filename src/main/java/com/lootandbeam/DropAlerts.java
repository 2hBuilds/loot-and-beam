package com.lootandbeam;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.annotation.Nullable;
import net.runelite.api.coords.WorldPoint;

/**
 * Which drops are news, and what the notification for one game tick says. Pure: ticks and piles come in as
 * parameters.
 *
 * <p>A pile that was already there must stay quiet. The client spawns every pile again after a login, hop,
 * teleport or region line (in the tick of LOGGED_IN), on plugin start, and when the server re-sends a zone the
 * player walked away from and came back to (no scene load, any later tick). The first two are windows of time.
 * The last is met by remembering each pile's despawn time: a re-sent pile keeps it, a new drop gets a later one.
 *
 * <p>Client thread only.
 */
final class DropAlerts {
	/** Ticks from plugin start, a login or a hop in which spawns are piles that were already there. */
	private static final int START_QUIET_TICKS = 2;

	private static final class Seen {
		private final int despawn;
		private final int tick;

		private Seen(int despawn, int tick) {
			this.despawn = despawn;
			this.tick = tick;
		}
	}

	/** Every own pile spawned, by tile and canonical item id, until it despawns. */
	private final Map<WorldPoint, Map<Integer, List<Seen>>> seen = new HashMap<>();
	/** This tick's news: item name to quantity, in the order the names arrived. */
	private final Map<String, Long> news = new LinkedHashMap<>();
	private boolean started;
	private int quietUntil;
	private int loginTick = -1;
	/** No world entered since the start, a logout or a hop: nothing is remembered yet. */
	private boolean fresh = true;

	/** The plugin started. Nothing alerts before this. */
	void start(int tick, boolean loggedIn) {
		started = true;
		quietUntil = loggedIn ? tick + START_QUIET_TICKS : 0;
		fresh = !loggedIn;
	}

	void stop() {
		started = false;
		loginTick = -1;
		forget();
	}

	void loggedIn(int tick) {
		loginTick = tick;
		if (fresh) {
			quietUntil = tick + START_QUIET_TICKS;
			fresh = false;
		}
	}

	/** Logout or world hop. */
	void forget() {
		fresh = true;
		seen.clear();
		news.clear();
	}

	/**
	 * A pile of yours spawned.
	 *
	 * @param name     the item's name when its bell is on, else null: the pile is only remembered
	 * @param quantity its stack size; 0 to remember without alerting
	 */
	void spawned(int tick, WorldPoint at, int itemId, int despawn, @Nullable String name, int quantity) {
		List<Seen> piles = seen.computeIfAbsent(at, k -> new HashMap<>())
			.computeIfAbsent(itemId, k -> new ArrayList<>());
		for (Seen s : piles) {
			// A new drop's despawn time differs from an older one's by the ticks between them, so only a
			// re-send can match one recorded more than a tick ago.
			if (tick - s.tick > 1 && Math.abs(despawn - s.despawn) <= 1) {
				return;
			}
		}
		piles.add(new Seen(despawn, tick));
		grew(tick, name, quantity);
	}

	/** {@code quantity} more of an item of yours lies there: news when its bell is on ({@code name} not null). */
	void grew(int tick, @Nullable String name, int quantity) {
		if (name != null && quantity > 0 && started && tick >= quietUntil && tick != loginTick) {
			news.merge(name, (long) quantity, Long::sum);
		}
	}

	/** Ends a tick: its one message, or null when nothing alerted. Forgets piles that have despawned. */
	@Nullable String flush(int tick) {
		seen.values().forEach(items -> {
			items.values().forEach(piles -> piles.removeIf(s -> s.despawn < tick));
			items.values().removeIf(List::isEmpty);
		});
		seen.values().removeIf(Map::isEmpty);
		if (news.isEmpty()) {
			return null;
		}
		Map.Entry<String, Long> first = news.entrySet().iterator().next();
		String message = (first.getValue() > 1 ? first.getValue() + " x " : "") + first.getKey()
			+ (news.size() > 1 ? " and " + (news.size() - 1) + " more" : "") + " dropped";
		news.clear();
		return message;
	}
}
