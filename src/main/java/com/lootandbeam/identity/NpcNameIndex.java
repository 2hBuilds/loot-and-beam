package com.lootandbeam.identity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
// Loot and Beam (fixes 2026-09-17): clean()'s pattern, compiled once - OPEN-ITEMS 1.16.
import java.util.regex.Pattern;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.api.Client;
import net.runelite.api.IndexDataBase;
import net.runelite.api.NPCComposition;
import net.runelite.client.callback.ClientThread;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import lombok.Getter;

/**
 * Every monster name the game itself knows, alphabetical, for the Drops search box (contract N5,
 * 2026-09-13): type "vor" and "Vorkath" is offered. The wiki is never asked - the names come out of the
 * client's own NPC definitions, so the list is exactly the set of things the plugin's "Lookup Drops" menu
 * entry can be raised on, and it costs no network at all.
 *
 * <p>The shape is {@link ItemNameIndex}'s, for the same reason: reading definitions must happen on the
 * client thread, and there are thousands of them, so the walk is chunked across client ticks with the
 * {@code invoke(BooleanSupplier)} idiom and never stalls a frame. Lookups are lock-free against an immutable
 * list published when the build finishes.
 *
 * <p><b>Bounding the walk.</b> The item index can walk {@code 0 .. client.getItemCount()}; the 1.12.37 API
 * has no {@code getNpcCount}, so this asks the cache instead:
 * {@code client.getIndexConfig().getFileIds(9)} - the config index's NPC archive holds one file per NPC
 * definition and its file ids ARE the NPC ids (archive 9 = {@code net.runelite.cache.ConfigType.NPC}; the
 * client's own VarInspector bounds its varbit walk the same way with archive 14). That hands back the exact
 * id list, so no id that does not exist is ever asked for. If the index is not readable yet the build ends
 * quietly, still not {@link #isReady() ready}, and the next {@link #buildAsync()} - the plugin makes one on
 * every login until the index is ready - tries again.
 *
 * <p><b>The keep rule</b> is the plugin's own: a name survives when it is non-empty, is not the cache's
 * {@code "null"} filler, and its definition either has a combat level or carries an "Attack" or
 * "Pickpocket" option - the two options {@code LootAndBeamPlugin.onMenuOpened} keys "Lookup Drops" on. Names
 * are deduped exactly (one "Goblin", not the fifty ids that share the name).
 */
@Singleton public class NpcNameIndex {
	private static final Logger log = LoggerFactory.getLogger(NpcNameIndex.class);

	/**
	 * The config index's NPC archive ({@code net.runelite.cache.ConfigType.NPC}); its file ids are the NPC
	 * ids. Not a magic number to be re-derived: the same table gives VARBIT 14, which the client's own
	 * VarInspector hard-codes for exactly this purpose.
	 */
	static final int NPC_ARCHIVE_ID = 9;

	/** Definitions read per client tick; the item index's chunk, and there are far fewer NPCs than items. */
	private static final int CHUNK = 1500;

	/** Below this many typed characters {@link #suggest} answers nothing: "v" would offer half the game. */
	static final int MIN_TYPED = 2;

	/** The cache's filler name, on every id that is not a real NPC. */
	private static final String NULL_NAME = "null";

	/**
	 * The non-breaking space (U+00A0) a few cache names carry; as a code point, so no invisible character
	 * has to survive in this source for the cleaner to work.
	 */
	private static final char NBSP = 160;

	private static final String ATTACK = "Attack";
	private static final String PICKPOCKET = "Pickpocket";

	/**
	 * Loot and Beam (fixes 2026-09-17), OPEN-ITEMS 1.16: {@link #clean}'s own pattern, compiled once rather
	 * than once per name - and reached at all only for a name that is not already clean.
	 */
	private static final Pattern WHITESPACE = Pattern.compile("\\s+");

	/**
	 * Alphabetical, case-insensitive, with exact order as the tie-break so two names that differ only in
	 * case cannot swap places between builds.
	 */
	private static final Comparator<String> NAME_ORDER =
		String.CASE_INSENSITIVE_ORDER.thenComparing(Comparator.naturalOrder());

	private final Client client;
	private final ClientThread clientThread;

	private volatile List<String> names = Collections.emptyList();
	private final AtomicBoolean building = new AtomicBoolean();
	/** True once a build has finished and {@link #names()} is the whole cache. */
	@Getter private volatile boolean ready;

	@Inject public NpcNameIndex(Client client, ClientThread clientThread) {
		this.client = client;
		this.clientThread = clientThread;
	}

	/** Every kept name, alphabetical and immutable; empty until a build finishes. Safe from any thread. */
	public List<String> names() {
		return names;
	}

	/** How many names the index holds. */
	public int size() {
		return names.size();
	}

	/** Start (or restart) a chunked build on the client thread. No-op while one is running. */
	public void buildAsync() {
		if (!building.compareAndSet(false, true)) {
			return;
		}
		Set<String> work = new HashSet<>();
		int[][] ids = {null};
		int[] next = {0};
		clientThread.invoke(() -> {
			try {
				if (ids[0] == null) {
					ids[0] = npcIds();
					if (ids[0].length == 0) {
						// No cache index yet (it is read before login, but nothing promises that): stay
						// un-ready and let the next login's buildAsync do it.
						log.debug("npc name index: config index has no NPC archive yet, not built");
						building.set(false);
						return true;
					}
				}
				int[] all = ids[0];
				int end = Math.min(all.length, next[0] + CHUNK);
				for (int i = next[0]; i < end; i++) {
					NPCComposition c = client.getNpcDefinition(all[i]);
					if (c == null) {
						continue;
					}
					String name = clean(c.getName());
					if (name.isEmpty() || NULL_NAME.equals(name) || !isMonster(c)) {
						continue;
					}
					work.add(name); // a set: one "Goblin", whatever the cache holds
				}
				next[0] = end;
				if (end < all.length) {
					return false; // re-run next client tick with the next chunk
				}
				List<String> built = new ArrayList<>(work);
				built.sort(NAME_ORDER);
				names = Collections.unmodifiableList(built);
				ready = true;
				log.debug("npc name index built: {} names from {} definitions", built.size(), all.length);
			} catch (RuntimeException e) {
				log.warn("npc name index build failed at {}", next[0], e);
			}
			// Reached only when the walk finished or failed; the chunked 'return false' path above keeps the
			// building flag set so a second buildAsync cannot start a competing walk.
			building.set(false);
			return true;
		});
	}

	/**
	 * Up to {@code max} names for what the user has typed: every name STARTING with it first, then every
	 * name merely CONTAINING it, alphabetical inside each group and case-insensitive throughout. Empty for
	 * fewer than {@value #MIN_TYPED} typed characters (padding does not count), and empty until the index is
	 * built. Safe from any thread; the panel calls it on the EDT for every keystroke.
	 */
	public List<String> suggest(String typed, int max) {
		if (typed == null || max <= 0) {
			return Collections.emptyList();
		}
		String query = clean(typed);
		if (query.length() < MIN_TYPED) {
			return Collections.emptyList();
		}
		String needle = query.toLowerCase(Locale.ROOT);
		List<String> prefix = new ArrayList<>();
		List<String> contains = new ArrayList<>();
		for (String name : names) {
			String lower = name.toLowerCase(Locale.ROOT);
			if (lower.startsWith(needle)) {
				prefix.add(name);
				if (prefix.size() >= max) {
					// The answer is already full of prefix matches, and nothing beats a prefix match.
					return Collections.unmodifiableList(prefix);
				}
			} else if (contains.size() < max && lower.contains(needle)) {
				contains.add(name);
			}
		}
		// The names are alphabetical, so each group came out alphabetical; prefixes lead.
		for (String name : contains) {
			if (prefix.size() >= max) {
				break;
			}
			prefix.add(name);
		}
		return Collections.unmodifiableList(prefix);
	}

	/** Every NPC id the cache knows, or empty when the config index cannot be read yet. */
	private int[] npcIds() {
		IndexDataBase config = client.getIndexConfig();
		if (config == null) {
			return new int[0];
		}
		int[] ids = config.getFileIds(NPC_ARCHIVE_ID);
		return ids == null ? new int[0] : ids;
	}

	/**
	 * The keep rule, taken from the plugin's own "Lookup Drops" test: {@code ("Attack".equals(option) &&
	 * combatLevel > 0) || "Pickpocket".equals(option)}. Here the definition is read instead of a live menu
	 * entry, so combat level alone is enough - a levelled NPC that is not currently attackable (safe-mode
	 * bosses, quest states) still has a drop table worth looking up.
	 */
	private static boolean isMonster(NPCComposition composition) {
		if (composition.getCombatLevel() > 0) {
			return true;
		}
		String[] actions = composition.getActions();
		if (actions == null) {
			return false;
		}
		for (String action : actions) {
			if (ATTACK.equals(action) || PICKPOCKET.equals(action)) {
				return true;
			}
		}
		return false;
	}

	/** A cache name as it should be shown and matched: no non-breaking spaces, no doubles, no padding. */
	static String clean(String name) {
		if (name == null) {
			return "";
		}
		// Loot and Beam (fixes 2026-09-17), OPEN-ITEMS 1.16: the same answer, without the regex. This is not
		// a per-name method in name only - SearchIndex calls it on EVERY name of BOTH catalogues when it
		// merges them (Catalogue.kept), on the EDT, on the keystroke that is meant to feel instant, and again
		// on the typed text for every keystroke, every Enter and every budget. String.replaceAll compiles its
		// pattern on each call, so that was tens of thousands of Pattern.compile calls in one keystroke.
		// Almost every name is already clean, and a name that is is handed straight back with no matcher and
		// no copy; the rare one that is not goes through the pattern below, compiled once for the JVM.
		return needsCleaning(name) ? WHITESPACE.matcher(name.replace(NBSP, ' ').trim()).replaceAll(" ") : name;
	}

	/**
	 * Would {@link #clean} change this name? True for a non-breaking space, for padding at either end, for
	 * any whitespace that is not a plain space, and for two whitespace characters in a row - which is exactly
	 * what {@code replace(NBSP, ' ').trim().replaceAll("\\s+", " ")} rewrites and nothing else. One pass, no
	 * allocation.
	 */
	private static boolean needsCleaning(String name) {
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
			if (c == NBSP) {
				return true;
			}
			boolean space = isRegexSpace(c);
			if (space && (lastWasSpace || c != ' ')) {
				return true;
			}
			lastWasSpace = space;
		}
		return false;
	}

	/** {@code \s} as Java's regex reads it: {@code [ \t\n\x0B\f\r]}, and no other character. */
	private static boolean isRegexSpace(char c) {
		return c == ' ' || c == '\t' || c == '\n' || c == 0x0B || c == '\f' || c == '\r';
	}
}
