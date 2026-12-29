package com.lootandbeam.identity;

import lombok.EqualsAndHashCode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import javax.annotation.Nullable;
import javax.inject.Inject;
import javax.inject.Singleton;

/**
 * One search box for BOTH catalogues (contract N6a, 2026-09-13): every monster name {@link NpcNameIndex}
 * holds and every item name {@link ItemNameIndex} holds, ranked together for what the user has typed so far,
 * with the monsters always ahead of the items - "I would like the search bar to also allow item names but
 * always have the npc name(s) as the top results".
 *
 * <p>It owns no data of its own. Both lists are built on the client thread by the two indexes and published
 * as immutable snapshots; this class notices a NEW snapshot by identity and re-reads it, so a build that
 * finishes while the user is typing is picked up on the next keystroke and costs nothing on the ones after.
 * Nothing here touches the game, so the panel calls it on the EDT for every keystroke.
 *
 * <p><b>The three tiers.</b> {@link #suggest} answers in bands, and inside every band the NPC lines come
 * first:
 * <ol>
 * <li>the name STARTS with the typed text (case-insensitive, whitespace collapsed);</li>
 * <li>the name CONTAINS it;</li>
 * <li>NEAR MISS - the name is within a few edits of it, so {@code vorcath} finds {@code Vorkath}.</li>
 * </ol>
 * Tiers 1 and 2 are alphabetical inside each kind (the two source lists arrive that way); tier 3 is by
 * distance first, because there the distance IS the ranking, and alphabetical inside equal distances.
 *
 * <p><b>What "within a few edits" means.</b> The Damerau-Levenshtein distance (substitution, insertion,
 * deletion, and the transposition that makes {@code vokrath} one edit from {@code Vorkath}) between the typed
 * text and the CLOSEST PREFIX of the name - the whole name and the prefix of the typed text's own length
 * among them. Measuring against every prefix rather than only those two is what lets {@code kril} find
 * {@code K'ril Tsutsaroth}, the contract's own example: the same-length prefix there is {@code k'ri}, two
 * edits away, while the prefix {@code k'ril} is one. The budget is {@value #BUDGET_SHORT} edit for up to
 * {@value #SHORT_TYPED} typed characters, {@value #BUDGET_MEDIUM} for {@value #MEDIUM_TYPED} and
 * {@value #BUDGET_LONG} beyond - so a longer typo is allowed to be a worse typo, and a short one is not
 * allowed to mean everything.
 *
 * <p><b>Cost.</b> The two catalogues together are some tens of thousands of short names. Tiers 1 and 2 are
 * {@code startsWith} / {@code indexOf} over them, and the edit distance is only measured at all when those
 * two do not fill the answer. When it is, it is measured inside a band {@code |i - j| <= budget} wide and
 * abandoned the moment a whole row of it exceeds the budget (Ukkonen's cutoff), which is a few tens of
 * character comparisons per name rather than a full matrix. {@code SearchIndexTest} pins the whole keystroke
 * at under 50 ms against a synthetic 25 000-name index, where it measures 2 ms.
 *
 * <p>What it keeps to do that is a lowercase copy of each name and a map from it to the name's own spelling -
 * a few megabytes beside the two lists, built once per index build and not per keystroke, which is the trade
 * the whole ranking rests on: no allocation, no {@code toLowerCase}, in the loop the EDT runs.
 */
@Singleton public class SearchIndex {
	/** Which catalogue a name came from. NPC sorts before ITEM everywhere, which is the whole point. */
	public enum Kind {
		NPC,
		ITEM
	}

	/** Below this many typed characters {@link #suggest} answers nothing: "v" would offer half the game. */
	public static final int MIN_TYPED = 2;

	/** The name starts with the typed text. */
	public static final int TIER_STARTS_WITH = 1;

	/** The name holds the typed text somewhere inside it. */
	public static final int TIER_CONTAINS = 2;

	/** The name is a near miss - within the edit budget of the typed text. */
	public static final int TIER_NEAR_MISS = 3;

	/** Up to this many typed characters, one edit is allowed. */
	static final int SHORT_TYPED = 5;

	/** Up to this many, two. */
	static final int MEDIUM_TYPED = 10;

	static final int BUDGET_SHORT = 1;
	static final int BUDGET_MEDIUM = 2;
	static final int BUDGET_LONG = 3;

	/** Further than any answer this class will give; safe to add 1 to without overflowing. */
	private static final int OVER = Integer.MAX_VALUE / 4;

	private static final String[] NO_NAMES = new String[0];

	private final Supplier<List<String>> npcNames;
	private final Supplier<List<String>> itemNames;

	private volatile Catalogue catalogue = Catalogue.EMPTY;

	/**
	 * The plugin's door: the two indexes it already builds. Injected exactly as {@link NpcNameIndex} is, and
	 * it holds them rather than their lists, because both are still empty when the plugin starts up.
	 */
	@Inject public SearchIndex(NpcNameIndex npcs, ItemNameIndex items) {
		this(npcs::names, items::names);
	}

	/**
	 * The same over two plain name sources - what the tests build, and the seam anything that is not the
	 * client can come in through. Both suppliers are asked on every {@link #suggest}, so they must be cheap;
	 * the indexes' own {@code names()} is a volatile field read.
	 */
	public SearchIndex(Supplier<List<String>> npcNames, Supplier<List<String>> itemNames) {
		this.npcNames = Objects.requireNonNull(npcNames, "npcNames");
		this.itemNames = Objects.requireNonNull(itemNames, "itemNames");
	}

	/** A fixed catalogue, for a caller (and a test) that has the two lists already. */
	public static SearchIndex of(List<String> npcNames, List<String> itemNames) {
		List<String> npcs = npcNames == null ? Collections.emptyList() : npcNames;
		List<String> items = itemNames == null ? Collections.emptyList() : itemNames;
		return new SearchIndex(() -> npcs, () -> items);
	}

	/** True once there is anything at all to search; either catalogue having arrived is enough. */
	public boolean isReady() {
		return catalogue().size() > 0;
	}

	/** How many names the two catalogues hold between them, items that are also monsters counted once. */
	public int size() {
		return catalogue().size();
	}

	/**
	 * What the box should offer for the text typed so far: at most {@code max} entries, best first, in the
	 * tiers described on this class. Empty for fewer than {@value #MIN_TYPED} typed characters, empty while
	 * both indexes are still building, never null. Safe from any thread.
	 */
	public List<Entry> suggest(@Nullable String typed, int max) {
		if (typed == null || max <= 0) {
			return Collections.emptyList();
		}
		String query = NpcNameIndex.clean(typed);
		if (query.length() < MIN_TYPED) {
			return Collections.emptyList();
		}
		String needle = query.toLowerCase(Locale.ROOT);
		Catalogue c = catalogue();
		// One set of rolling rows for the whole keystroke, wide enough for the widest measurement below (the
		// tier 2 one, which allows as many edits as the typed text is long).
		int[][] scratch = scratch(needle.length(), needle.length());

		// Tier 1 and tier 2 first, and over BOTH catalogues before any near miss is measured: they cost a
		// startsWith and an indexOf per name, and when they fill the answer the expensive pass never runs.
		List<Entry> starts = new ArrayList<>();
		List<Entry> holds = new ArrayList<>();
		collectExact(c.npcNames, c.npcLower, Kind.NPC, needle, max, scratch, starts, holds);
		if (starts.size() < max) {
			collectExact(c.itemNames, c.itemLower, Kind.ITEM, needle, max, scratch, starts, holds);
		}

		List<Entry> answer = new ArrayList<>(max);
		addUpTo(answer, starts, max);
		addUpTo(answer, holds, max);
		if (answer.size() >= max) {
			return Collections.unmodifiableList(answer);
		}

		// Tier 3: the near misses, NPCs before items, closest first inside each.
		int budget = budgetFor(needle);
		List<Entry> nearNpcs = new ArrayList<>();
		List<Entry> nearItems = new ArrayList<>();
		collectNear(c.npcNames, c.npcLower, Kind.NPC, needle, budget, max, scratch, nearNpcs);
		collectNear(c.itemNames, c.itemLower, Kind.ITEM, needle, budget, max, scratch, nearItems);
		addUpTo(answer, nearNpcs, max);
		addUpTo(answer, nearItems, max);
		return Collections.unmodifiableList(answer);
	}

	/**
	 * {@link #suggest} as plain names, for the autofill popup, which shows names and asks this class
	 * separately (through {@link #kindOf}) which of them are items.
	 */
	public List<String> suggestNames(@Nullable String typed, int max) {
		List<Entry> found = suggest(typed, max);
		List<String> names = new ArrayList<>(found.size());
		for (Entry entry : found) {
			names.add(entry.name());
		}
		return Collections.unmodifiableList(names);
	}

	/**
	 * The catalogue's own entry for a name typed in full (case-insensitive, whitespace collapsed), or null
	 * when neither catalogue holds it. A name that is BOTH a monster and an item - a pet and its item form -
	 * answers {@link Kind#NPC}, which is the same rule the suggestions rank by and the same rule the panel's
	 * Enter follows.
	 *
	 * <p>The entry carries the catalogue's SPELLING of the name, so a box holding "vorkath" can be corrected
	 * to "Vorkath" before anything is looked up.
	 */
	@Nullable public Entry exact(@Nullable String name) {
		if (name == null) {
			return null;
		}
		String query = NpcNameIndex.clean(name);
		if (query.isEmpty()) {
			return null;
		}
		String needle = query.toLowerCase(Locale.ROOT);
		Catalogue c = catalogue();
		String npc = c.npcByLower.get(needle);
		if (npc != null) {
			return new Entry(npc, Kind.NPC, TIER_STARTS_WITH, 0);
		}
		String item = c.itemByLower.get(needle);
		return item == null ? null : new Entry(item, Kind.ITEM, TIER_STARTS_WITH, 0);
	}

	/** Which catalogue holds this exact name, or null when neither does. NPC wins when both do. */
	@Nullable public Kind kindOf(@Nullable String name) {
		Entry entry = exact(name);
		return entry == null ? null : entry.kind();
	}

	/**
	 * How many edits a typo of this length is allowed: {@value #BUDGET_SHORT} up to {@value #SHORT_TYPED}
	 * characters, {@value #BUDGET_MEDIUM} up to {@value #MEDIUM_TYPED}, {@value #BUDGET_LONG} beyond. The
	 * text is measured as it is matched - trimmed, with runs of whitespace collapsed.
	 */
	public static int budgetFor(@Nullable String typed) {
		int length = typed == null ? 0 : NpcNameIndex.clean(typed).length();
		if (length <= SHORT_TYPED) {
			return BUDGET_SHORT;
		}
		return length <= MEDIUM_TYPED ? BUDGET_MEDIUM : BUDGET_LONG;
	}

	// ---------------------------------------------------------------- one answer

	/** One name on offer: what it is called, which catalogue it came from, and why it is here. */
	@EqualsAndHashCode
	public static final class Entry {
		private final String name;
		private final Kind kind;
		private final int tier;
		private final int distance;

		public Entry(String name, Kind kind, int tier, int distance) {
			this.name = name;
			this.kind = kind;
			this.tier = tier;
			this.distance = distance;
		}

		/** The catalogue's own spelling. */
		public String name() {
			return name;
		}

		public Kind kind() {
			return kind;
		}

		/** 1 starts with, 2 contains, 3 near miss - see the class note. */
		public int tier() {
			return tier;
		}

		/**
		 * Edits between the typed text and the closest prefix of this name. Zero for every tier 1 line (the
		 * typed text IS that prefix); the ranking signal in tier 3, and only a measurement in tier 2 - where a
		 * name further away than the typed text is long is not measured past that and reports one more than
		 * that length, so this is always a small readable number and never the scan's own sentinel.
		 */
		public int distance() {
			return distance;
		}

		@Override public String toString() {
			return name + " [" + kind + " tier " + tier + " d" + distance + "]";
		}
	}

	// ---------------------------------------------------------------- the scan

	private static void collectExact(String[] names, String[] lower, Kind kind, String needle, int max,
		int[][] scratch, List<Entry> starts, List<Entry> holds) {
		int far = needle.length() + 1;
		for (int i = 0; i < lower.length; i++) {
			if (starts.size() >= max) {
				return; // the answer is already full of tier 1, and nothing beats tier 1
			}
			String low = lower[i];
			if (low.startsWith(needle)) {
				starts.add(new Entry(names[i], kind, TIER_STARTS_WITH, 0));
			} else if (holds.size() < max && low.contains(needle)) {
				// Measured (a name the text sits INSIDE can still be one edit from a prefix of it, which is
				// what the Enter rules read), but not ranked by: this tier stays alphabetical. Nothing is
				// measured past "further from every prefix than the typed text is long": the scan gives up
				// there and answers its own sentinel, and one-more-than-the-typed-length is reported in its
				// place - a number the Enter rules read exactly as they read the sentinel (over any budget,
				// and two clear of any leader) and the dev bridge can print.
				int measured = prefixDistance(needle, low, needle.length(), scratch);
				holds.add(new Entry(names[i], kind, TIER_CONTAINS, Math.min(measured, far)));
			}
		}
	}

	private static void collectNear(String[] names, String[] lower, Kind kind, String needle, int budget,
		int max, int[][] scratch, List<Entry> near) {
		for (int i = 0; i < lower.length; i++) {
			String low = lower[i];
			if (low.contains(needle)) {
				continue; // tier 1 or tier 2 already; a name is in the best tier it reaches and no other
			}
			int distance = prefixDistance(needle, low, budget, scratch);
			if (distance <= budget) {
				insertByDistance(near, new Entry(names[i], kind, TIER_NEAR_MISS, distance), max);
			}
		}
	}

	/**
	 * Keeps the {@code max} closest entries, ties in the order they were offered - and the scan is
	 * alphabetical, so equal distances come out alphabetical. Insertion into a list of at most eight is
	 * cheaper than sorting every near miss in the game.
	 */
	private static void insertByDistance(List<Entry> sorted, Entry entry, int max) {
		int at = sorted.size();
		while (at > 0 && sorted.get(at - 1).distance() > entry.distance()) {
			at--;
		}
		if (at >= max) {
			return; // further away than the max entries already held
		}
		sorted.add(at, entry);
		if (sorted.size() > max) {
			sorted.remove(sorted.size() - 1);
		}
	}

	private static void addUpTo(List<Entry> answer, List<Entry> more, int max) {
		for (Entry entry : more) {
			if (answer.size() >= max) {
				return;
			}
			answer.add(entry);
		}
	}

	// ---------------------------------------------------------------- the edit distance

	/**
	 * The Damerau-Levenshtein distance between {@code typed} and the closest PREFIX of {@code name}, or
	 * {@code max + 1} and beyond when every prefix is further away than {@code max}.
	 *
	 * <p>Prefixes rather than the whole name because the user is typing the START of something: "vorkathh"
	 * should find Vorkath (the whole name, one insertion) and "kril" should find K'ril Tsutsaroth (the prefix
	 * "k'ril", one insertion) with the same rule. Both of the contract's two measurements - the same-length
	 * prefix and the whole name - are prefixes, so this is the better of them and never the worse.
	 *
	 * <p>The matrix is the standard optimal string alignment one (the transposition looks two rows back), cut
	 * to the diagonal band {@code |i - j| <= max}: a cell outside it needs at least {@code |i - j|} indels, so
	 * no path through it can end inside the budget. A row whose every cell is over budget ends the walk, since
	 * the row minimum can only grow. The three rolling rows are handed in so that a whole catalogue's scan
	 * allocates them once.
	 *
	 * @param scratch three rows of at least {@code typed.length() + max + 2} ints, from {@link #scratch}
	 */
	static int prefixDistance(String typed, String name, int max, int[][] scratch) {
		int t = typed.length();
		if (t == 0) {
			return 0;
		}
		if (name.length() + max < t) {
			return OVER; // too short to reach, whatever is in it
		}
		// No prefix longer than this can be within max of the typed text, so the matrix stops there.
		int n = Math.min(name.length(), t + max);
		int[] twoBack = scratch[0];
		int[] previous = scratch[1];
		int[] row = scratch[2];
		for (int j = 0; j <= n; j++) {
			previous[j] = j; // row 0: the empty typed text is j deletions from the prefix of length j
			twoBack[j] = OVER;
		}
		for (int i = 1; i <= t; i++) {
			int from = Math.max(1, i - max);
			int to = Math.min(n, i + max);
			row[0] = i <= max ? i : OVER;
			for (int j = 1; j < from && j <= n; j++) {
				row[j] = OVER;
			}
			char a = typed.charAt(i - 1);
			int best = OVER;
			for (int j = from; j <= to; j++) {
				char b = name.charAt(j - 1);
				int v = Math.min(previous[j] + 1, row[j - 1] + 1);
				int substitute = previous[j - 1] + (a == b ? 0 : 1);
				if (substitute < v) {
					v = substitute;
				}
				if (i > 1 && j > 1 && a == name.charAt(j - 2) && typed.charAt(i - 2) == b) {
					int transpose = twoBack[j - 2] + 1;
					if (transpose < v) {
						v = transpose;
					}
				}
				if (v > OVER) {
					v = OVER;
				}
				row[j] = v;
				if (v < best) {
					best = v;
				}
			}
			for (int j = to + 1; j <= n; j++) {
				row[j] = OVER;
			}
			if (best > max) {
				return OVER; // every alignment so far is over budget, and rows only get worse
			}
			int[] spare = twoBack;
			twoBack = previous;
			previous = row;
			row = spare;
		}
		// The last row holds the distance to every prefix of the name; the closest of them is the answer.
		int best = OVER;
		for (int j = Math.max(0, t - max); j <= Math.min(n, t + max); j++) {
			if (previous[j] < best) {
				best = previous[j];
			}
		}
		return best;
	}

	/** The same over the whole catalogue's worth of scratch: three rows wide enough for any name. */
	static int prefixDistance(String typed, String name, int max) {
		return prefixDistance(typed, name, max, scratch(typed.length(), max));
	}

	private static int[][] scratch(int typedLength, int max) {
		int width = typedLength + max + 2;
		return new int[][]{new int[width], new int[width], new int[width]};
	}

	// ---------------------------------------------------------------- the two catalogues

	/**
	 * The merged catalogue, rebuilt when either index has published a NEW list. Both publish an immutable
	 * list once their chunked build finishes, so the identity of the list is the identity of the build and
	 * this costs two field reads and two reference comparisons on every keystroke but the first after a build.
	 */
	private Catalogue catalogue() {
		List<String> npcs = orEmpty(npcNames.get());
		List<String> items = orEmpty(itemNames.get());
		Catalogue current = catalogue;
		if (current.npcSource == npcs && current.itemSource == items) {
			return current;
		}
		Catalogue built = Catalogue.of(npcs, items);
		catalogue = built;
		return built;
	}

	private static List<String> orEmpty(@Nullable List<String> names) {
		return names == null ? Collections.emptyList() : names;
	}

	/**
	 * The two name lists as arrays with their lowercase forms beside them - the shape the scan wants, built
	 * once per index build rather than once per keystroke.
	 *
	 * <p>An item name that is ALSO a monster name is dropped from the item side: a pet and its item form are
	 * one line in the box, and it is the monster line, because monsters lead. The lists arrive alphabetical
	 * from both indexes (they share the comparator) and the order is checked rather than trusted, because the
	 * alphabetical half of the ranking rests on it. Names typed in full are answered from a map instead, so
	 * {@link #exact} owes nothing to the order at all.
	 */
	private static final class Catalogue {
		private static final Catalogue EMPTY = new Catalogue(Collections.emptyList(), Collections.emptyList(),
			NO_NAMES, NO_NAMES, NO_NAMES, NO_NAMES, Collections.emptyMap(), Collections.emptyMap());

		private final List<String> npcSource;
		private final List<String> itemSource;
		private final String[] npcNames;
		private final String[] npcLower;
		private final String[] itemNames;
		private final String[] itemLower;
		/** Lowercase name to the catalogue's own spelling of it, for a name typed in full. */
		private final Map<String, String> npcByLower;
		private final Map<String, String> itemByLower;

		private Catalogue(List<String> npcSource, List<String> itemSource, String[] npcNames, String[] npcLower,
			String[] itemNames, String[] itemLower, Map<String, String> npcByLower,
			Map<String, String> itemByLower) {
			this.npcSource = npcSource;
			this.itemSource = itemSource;
			this.npcNames = npcNames;
			this.npcLower = npcLower;
			this.itemNames = itemNames;
			this.itemLower = itemLower;
			this.npcByLower = npcByLower;
			this.itemByLower = itemByLower;
		}

		private static Catalogue of(List<String> npcSource, List<String> itemSource) {
			String[] npcNames = kept(npcSource, null);
			String[] npcLower = lower(npcNames);
			Map<String, String> npcByLower = byLower(npcNames, npcLower);
			String[] itemNames = kept(itemSource, npcByLower.keySet());
			String[] itemLower = lower(itemNames);
			return new Catalogue(npcSource, itemSource, npcNames, npcLower, itemNames, itemLower, npcByLower,
				byLower(itemNames, itemLower));
		}

		private int size() {
			return npcNames.length + itemNames.length;
		}

		/** Every non-blank name the source holds that is not already a monster, alphabetical. */
		private static String[] kept(List<String> source, @Nullable Set<String> skipLower) {
			List<String> kept = new ArrayList<>(source.size());
			for (String name : source) {
				if (name == null) {
					continue;
				}
				String clean = NpcNameIndex.clean(name);
				if (clean.isEmpty() || (skipLower != null && skipLower.contains(clean.toLowerCase(Locale.ROOT)))) {
					continue;
				}
				kept.add(clean);
			}
			String[] names = kept.toArray(NO_NAMES);
			if (!isSorted(names)) {
				// Both indexes publish this order already; a hand-made list (a test, a future caller) might
				// not, and "alphabetical inside each kind" rests on it.
				Arrays.sort(names, String.CASE_INSENSITIVE_ORDER);
			}
			return names;
		}

		private static boolean isSorted(String[] names) {
			for (int i = 1; i < names.length; i++) {
				if (String.CASE_INSENSITIVE_ORDER.compare(names[i - 1], names[i]) > 0) {
					return false;
				}
			}
			return true;
		}

		private static String[] lower(String[] names) {
			String[] lower = new String[names.length];
			for (int i = 0; i < names.length; i++) {
				lower[i] = names[i].toLowerCase(Locale.ROOT);
			}
			return lower;
		}

		private static Map<String, String> byLower(String[] names, String[] lower) {
			Map<String, String> byLower = new HashMap<>(names.length * 2);
			for (int i = 0; i < names.length; i++) {
				byLower.putIfAbsent(lower[i], names[i]); // two spellings of one name: the first alphabetically
			}
			return byLower;
		}
	}
}
