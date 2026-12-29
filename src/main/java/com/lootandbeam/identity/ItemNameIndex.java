package com.lootandbeam.identity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
// Loot and Beam (fixes 2026-09-17): collapse()'s pattern, compiled once - OPEN-ITEMS 1.16.
import java.util.regex.Pattern;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.api.Client;
import net.runelite.api.ItemComposition;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.game.ItemManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import lombok.Getter;

/**
 * Item name → canonical item ids, built from the client's own item definitions so untradeables (pets, clue
 * uniques) resolve too; {@code ItemManager.search} only knows tradeables. Wiki drop rows carry names, not ids,
 * so this is how a clicked row becomes an assignment.
 *
 * Building walks every item definition, which must happen on the client thread; it is chunked across client
 * ticks with the {@code invoke(BooleanSupplier)} idiom so it never stalls a frame. Lookups are lock-free
 * against an immutable snapshot published when the build finishes.
 */
@Singleton public class ItemNameIndex {
	private static final Logger log = LoggerFactory.getLogger(ItemNameIndex.class);
	private static final int CHUNK = 1500;

	/**
	 * Loot and Beam (fixes 2026-09-17), OPEN-ITEMS 1.16: {@link #collapse}'s own pattern, compiled once for
	 * the JVM rather than once per item name - and reached at all only by a name that is not already clean.
	 */
	private static final Pattern WHITESPACE = Pattern.compile("\\s+");

	/**
	 * Alphabetical, case-insensitive, with exact order as the tie-break so two names that differ only in case
	 * cannot swap places between builds - {@link NpcNameIndex}'s own order, so {@link SearchIndex} can put the
	 * two lists side by side without re-sorting either (N6).
	 */
	private static final Comparator<String> NAME_ORDER =
		String.CASE_INSENSITIVE_ORDER.thenComparing(Comparator.naturalOrder());

	private final Client client;
	private final ClientThread clientThread;
	private final ItemManager itemManager;

	private volatile Map<String, int[]> index = Collections.emptyMap();
	private volatile List<String> names = Collections.emptyList();
	private final AtomicBoolean building = new AtomicBoolean();
	@Getter private volatile boolean ready;

	@Inject public ItemNameIndex(Client client, ClientThread clientThread, ItemManager itemManager) {
		this.client = client;
		this.clientThread = clientThread;
		this.itemManager = itemManager;
	}

	/**
	 * Every item name the index holds, as the cache spells it, alphabetical and immutable; empty until a build
	 * finishes. Safe from any thread. One entry per {@link #normalize normalised} name - the first spelling
	 * seen for it - because that is what {@link #idsFor} is keyed by, and noted / placeholder variants are
	 * folded into their canonical item before they ever get here. Added for {@link SearchIndex} (N6), which
	 * ranks these beside the monster names.
	 */
	public List<String> names() {
		return names;
	}

	/** Canonical ids for a (case-insensitive) item name, empty when unknown. Safe from any thread. */
	public int[] idsFor(String name) {
		if (name == null) {
			return new int[0];
		}
		int[] ids = index.get(normalize(name));
		return ids == null ? new int[0] : ids.clone();
	}

	/** Start (or restart) a chunked build on the client thread. No-op while one is running. */
	public void buildAsync() {
		if (!building.compareAndSet(false, true)) {
			return;
		}
		Map<String, List<Integer>> work = new HashMap<>();
		// N6: the cache's own spelling for each normalised key - the first one seen, so the walk's order (which
		// is the id order) decides, exactly as the id list does. Kept apart from the id map so nothing that
		// reads ids has to change shape.
		Map<String, String> spelling = new HashMap<>();
		int[] next = {0};
		clientThread.invoke(() -> {
			try {
				int total = client.getItemCount();
				int end = Math.min(total, next[0] + CHUNK);
				for (int id = next[0]; id < end; id++) {
					if (itemManager.canonicalize(id) != id) {
						continue; // noted / placeholder variant of another id
					}
					ItemComposition c = client.getItemDefinition(id);
					if (c == null) {
						continue;
					}
					String n = c.getName();
					if (n == null || n.isEmpty() || "null".equals(n)) {
						continue;
					}
					String key = normalize(n);
					work.computeIfAbsent(key, k -> new ArrayList<>()).add(id);
					spelling.putIfAbsent(key, collapse(n));
				}
				next[0] = end;
				if (end < total) {
					return false; // re-run next client tick with the next chunk
				}
				Map<String, int[]> built = new HashMap<>(work.size() * 2);
				for (Map.Entry<String, List<Integer>> e : work.entrySet()) {
					int[] ids = new int[e.getValue().size()];
					for (int i = 0; i < ids.length; i++) {
						ids[i] = e.getValue().get(i);
					}
					built.put(e.getKey(), ids);
				}
				// N6: the same names in the same order NpcNameIndex publishes its own in. Written BEFORE the
				// id map, so a reader that sees the ids sees the names too, and before ready, so nothing
				// waiting on the index can find one half of it missing.
				List<String> spelt = new ArrayList<>(spelling.values());
				spelt.sort(NAME_ORDER);
				names = Collections.unmodifiableList(spelt);
				index = Collections.unmodifiableMap(built);
				ready = true;
				log.debug("item name index built: {} names from {} definitions", built.size(), total);
			} catch (RuntimeException e) {
				log.warn("item name index build failed at id {}", next[0], e);
			}
			// Reached only when the walk finished or failed; the chunked 'return false' path above keeps
			// the building flag set so a second buildAsync cannot start a competing walk.
			building.set(false);
			return true;
		});
	}

	static String normalize(String name) {
		return collapse(name).toLowerCase(Locale.ROOT);
	}

	/** {@link #normalize} without the lowercasing: what {@link #names()} shows (N6). */
	private static String collapse(String name) {
		// Loot and Beam (fixes 2026-09-17), OPEN-ITEMS 1.16: the same answer without compiling a pattern per
		// name. This runs once per item definition on the client thread during the build (some tens of
		// thousands, on the ticks after login, while the NPC index is walking its own cache), and again on
		// every name the search box normalises. A name that is already collapsed is handed straight back.
		return needsCollapsing(name) ? WHITESPACE.matcher(name.trim()).replaceAll(" ") : name;
	}

	/**
	 * Would {@link #collapse} change this name? True for padding at either end, for any whitespace that is
	 * not a plain space, and for two whitespace characters in a row - what {@code trim().replaceAll("\\s+",
	 * " ")} rewrites, and nothing else. One pass, no allocation.
	 */
	private static boolean needsCollapsing(String name) {
		int length = name.length();
		if (length == 0) {
			return false;
		}
		// trim() takes off every character at or below U+0020, which is a wider net than \s.
		if (name.charAt(0) <= ' ' || name.charAt(length - 1) <= ' ') {
			return true;
		}
		boolean lastWasSpace = false;
		for (int i = 0; i < length; i++) {
			char c = name.charAt(i);
			// \s as Java's regex reads it: [ \t\n\x0B\f\r].
			boolean space = c == ' ' || c == '\t' || c == '\n' || c == 0x0B || c == '\f' || c == '\r';
			if (space && (lastWasSpace || c != ' ')) {
				return true;
			}
			lastWasSpace = space;
		}
		return false;
	}
}
