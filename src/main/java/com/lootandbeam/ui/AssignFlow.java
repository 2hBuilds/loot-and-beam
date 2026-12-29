package com.lootandbeam.ui;

import com.lootandbeam.identity.ItemNameIndex;
import com.lootandbeam.model.Assignment;
import com.lootandbeam.store.BeamStore;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import javax.annotation.Nullable;
import javax.swing.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * "Give this item that beam and that orbit" - the whole of it, without a window. What used to be the assign
 * dialog's resolve / OK / Clear: turn an item NAME into the canonical item ids behind it and write (or remove)
 * an assignment for every one of them.
 *
 * <p><b>Two halves.</b> An assignment is a beam and an orbit, either of which may be absent. {@link #applyBeam}
 * and {@link #applyOrbit} each write ONE half through the store's own half-writes, leaving the other exactly as
 * it was, while {@link #applyBoth} writes both at once - which is what every door in the sidebar now does, the
 * bound bench's "Save for &lt;item&gt;", where the bench is what you see (proposal addendum M2).
 * {@link #apply(String, String)} is the beam half under its old name, so a caller written before orbits existed
 * still means what it always did.
 *
 * <p>Wiki drop rows and the inventory carry names; the store keeps ids. {@link ItemNameIndex} is built on the
 * client thread after login, so before that a name cannot be resolved at all. Rather than refuse the click, a
 * choice made too early is REMEMBERED (one entry per name, holding both halves - the last choice for a half
 * wins and a half nobody has touched stays untouched) and applied by itself as soon as the index is ready; the
 * row's badge shows what is waiting with "(pending)" after it until then. The poll is a {@value #RETRY_MS} ms
 * Swing timer that only runs while something is waiting.
 *
 * <p>The identity rule, inherited from the dialog: a name that maps to several ids (a clue scroll, a broken
 * item) assigns to every one of them, and removing takes them all away again.
 *
 * <p>EDT only - the store's maps are concurrent and the index's lookup is lock-free, but the pending map, the
 * timer and {@code onPendingChanged} are not. {@code alive} is the panel's "not stopped" flag: nothing is
 * written into a store the plugin has already let go of.
 */
final class AssignFlow {
	private static final Logger log = LoggerFactory.getLogger(AssignFlow.class);

	static final int RETRY_MS = 500;

	/** What an apply did with the choice. */
	enum Outcome {
		/** Every id behind the name now carries what was chosen. */
		ASSIGNED,
		/** Every id behind the name lost the half (or halves) the call named. */
		REMOVED,
		/** The index knows the name is not an item: nothing was written and nothing is waiting. */
		UNKNOWN_NAME,
		/** The index is not built yet; the choice is remembered and applied when it is. */
		PENDING
	}

	private final BeamStore store;
	private final ItemNameIndex index;
	private final BooleanSupplier alive;
	private final Runnable onPendingChanged;
	/** Normalised item name → the choice waiting for the index; insertion-ordered so it applies as it came. */
	final Map<String, Choice> pending = new LinkedHashMap<>();
	final Timer retry;

	AssignFlow(BeamStore store, ItemNameIndex index, BooleanSupplier alive, Runnable onPendingChanged) {
		this(store, index, alive, onPendingChanged, RETRY_MS);
	}

	/** {@link #AssignFlow(BeamStore, ItemNameIndex, BooleanSupplier, Runnable)} with the poll interval as a knob (tests). */
	AssignFlow(BeamStore store, ItemNameIndex index, BooleanSupplier alive, Runnable onPendingChanged, int retryMs) {
		this.store = store;
		this.index = index;
		this.alive = alive;
		this.onPendingChanged = onPendingChanged;
		this.retry = new Timer(Math.max(1, retryMs), e -> pollNow());
	}

	/**
	 * EDT. The BEAM half under the name it had before orbits existed: exactly {@link #applyBeam}, so every
	 * caller written for one half keeps writing the half it always wrote.
	 */
	Outcome apply(String itemName, @Nullable String beamId) {
		return applyBeam(itemName, beamId);
	}

	/**
	 * EDT. Gives every item id called {@code itemName} the BEAM {@code beamId}, or takes their beam away when
	 * it is null. The orbit those ids have is left alone; an item left with neither half is unassigned.
	 *
	 * @return {@link Outcome#ASSIGNED} / {@link Outcome#REMOVED} once the store has been written,
	 * {@link Outcome#UNKNOWN_NAME} when the index is built and does not know the name (nothing is written),
	 * {@link Outcome#PENDING} when the index is not built yet (the choice is remembered). The answer describes
	 * the CHOICE: once {@code alive} is false nothing is written or remembered whatever comes back, because
	 * the panel that would have shown the result is gone.
	 */
	Outcome applyBeam(String itemName, @Nullable String beamId) {
		return apply(Choice.beam(clean(itemName), beamId));
	}

	/**
	 * EDT. Gives every item id called {@code itemName} the ORBIT {@code orbitId}, or takes their orbit away
	 * when it is null. The beam those ids have is left alone; an item left with neither half is unassigned.
	 * The answers are {@link #applyBeam}'s.
	 */
	Outcome applyOrbit(String itemName, @Nullable String orbitId) {
		return apply(Choice.orbit(clean(itemName), orbitId));
	}

	/**
	 * EDT. Writes BOTH halves of every item id called {@code itemName} - the bound bench's "Save for
	 * &lt;item&gt;", where an empty half means the item loses that half: what stands on the bench is what the
	 * item gets. Neither half named unassigns them. The answers are {@link #applyBeam}'s.
	 */
	Outcome applyBoth(String itemName, @Nullable String beamId, @Nullable String orbitId) {
		return apply(Choice.both(clean(itemName), beamId, orbitId));
	}

	/**
	 * EDT. Turns the drop alert of every item id called {@code itemName} on or off: the rows the store already
	 * holds under the name, and the ids the item list knows it by. An item with nothing saved gets an alert-only
	 * entry. The answers are {@link #applyBeam}'s.
	 */
	Outcome applyAlert(String itemName, boolean on) {
		String name = clean(itemName);
		boolean rows = alive.getAsBoolean() && setAlertOnRows(store, name, on);
		if (rows && !index.isReady()) {
			// The rows are every id the name was saved under; what was waiting to be alerted is superseded.
			Choice waiting = pending.get(normalize(name));
			if (waiting != null && waiting.forget(Choice.alert(name, on))) {
				pending.remove(normalize(name));
			}
			return Outcome.ASSIGNED;
		}
		Outcome outcome = apply(Choice.alert(name, on));
		return rows && outcome == Outcome.UNKNOWN_NAME ? Outcome.ASSIGNED : outcome;
	}

	/** Sets the bell of every stored row with that name; false when there is none. */
	static boolean setAlertOnRows(BeamStore store, String itemName, boolean on) {
		String key = normalize(itemName);
		boolean found = false;
		for (Assignment a : store.assignments()) {
			if (a.itemName != null && key.equals(normalize(a.itemName))) {
				store.setAlert(a.itemId, a.itemName, on);
				found = true;
			}
		}
		return found;
	}

	/** EDT. The alert a name is WAITING to be given, or null when none is. */
	@Nullable Boolean pendingAlert(String itemName) {
		Choice c = pending.get(normalize(clean(itemName)));
		return c == null ? null : c.alert;
	}

	/**
	 * EDT. The beam a name is WAITING to be given, for the row badge ("&lt;beam name&gt; (pending)").
	 *
	 * @return null when no beam is waiting for that name, and also for a waiting REMOVAL - the row goes on
	 * showing the assignment it still has until the removal actually lands
	 */
	@Nullable String pendingBeamId(String itemName) {
		Choice c = pending.get(normalize(clean(itemName)));
		return c == null ? null : c.beamId;
	}

	/** EDT. The orbit a name is WAITING to be given; {@link #pendingBeamId}'s rule for the other half. */
	@Nullable String pendingOrbitId(String itemName) {
		Choice c = pending.get(normalize(clean(itemName)));
		return c == null ? null : c.orbitId;
	}

	/**
	 * EDT. True while anything at all is waiting for that name - including a waiting REMOVAL, which neither
	 * {@link #pendingBeamId} nor {@link #pendingOrbitId} can show.
	 */
	boolean isPending(String itemName) {
		return pending.containsKey(normalize(clean(itemName)));
	}

	/** EDT. From the panel's {@code stop()}: the poll stops and anything still waiting is dropped unwritten. */
	void stop() {
		retry.stop();
		pending.clear();
	}

	/**
	 * EDT. One poll of the index, which is also the timer's own action: while it is still building, keep
	 * waiting; once it is built, apply everything that was remembered (a name it does not know is dropped),
	 * stop polling and tell the panel to re-read its badges.
	 */
	void pollNow() {
		if (!index.isReady()) {
			return;
		}
		retry.stop();
		List<Choice> todo = new ArrayList<>(pending.values());
		pending.clear();
		if (alive.getAsBoolean()) {
			for (Choice c : todo) {
				int[] ids = index.idsFor(c.name);
				if (ids.length == 0) {
					log.debug("Loot and Beam: '{}' is not in the item list; its choice was not assigned", c.name);
					continue;
				}
				write(c, ids);
			}
		}
		onPendingChanged.run();
	}

	/** The one road every apply takes: write it now, or remember it until the item list exists. */
	private Outcome apply(Choice choice) {
		if (choice.name.isEmpty()) {
			return Outcome.UNKNOWN_NAME;
		}
		String key = normalize(choice.name);
		if (!index.isReady()) {
			if (!alive.getAsBoolean()) {
				// The panel is gone: remembering it would only write into a store nobody owns any more.
				return Outcome.PENDING;
			}
			Choice waiting = pending.get(key);
			if (waiting == null) {
				pending.put(key, choice);
			} else {
				// One entry per name holding both halves: this choice replaces the halves it names and leaves
				// a half it says nothing about waiting exactly as it was.
				waiting.merge(choice);
			}
			retry.start();
			return Outcome.PENDING;
		}
		// This choice supersedes the SAME HALVES still waiting for the name, so the poll cannot undo it later;
		// a half it does not name goes on waiting for its own poll.
		Choice waiting = pending.get(key);
		if (waiting != null && waiting.forget(choice)) {
			pending.remove(key);
		}
		int[] ids = index.idsFor(choice.name);
		if (ids.length == 0) {
			return Outcome.UNKNOWN_NAME;
		}
		write(choice, ids);
		return choice.isRemoval() ? Outcome.REMOVED : Outcome.ASSIGNED;
	}

	/**
	 * The store write, one call per item id: both halves together go through the store's whole-assignment
	 * write, one half alone through the half-write that keeps the other.
	 */
	private void write(Choice choice, int[] ids) {
		if (!alive.getAsBoolean()) {
			return;
		}
		for (int id : ids) {
			// The bell first, so halves written as "none" leave an alert-only entry.
			if (choice.alert != null) {
				store.setAlert(id, choice.name, choice.alert);
			}
			if (choice.beamSet && choice.orbitSet) {
				store.assign(id, choice.name, choice.beamId, choice.orbitId);
			} else if (choice.beamSet) {
				store.assignBeam(id, choice.name, choice.beamId);
			} else if (choice.orbitSet) {
				store.assignOrbit(id, choice.name, choice.orbitId);
			}
		}
	}

	private static String clean(@Nullable String itemName) {
		return itemName == null ? "" : itemName.trim();
	}

	/** The panel's own key rule, so a badge, an assignment and a pending choice all agree on one name. */
	private static String normalize(String name) {
		return name.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
	}

	/**
	 * One remembered decision: the name as the user gave it (it is stored with the assignment) and, per half,
	 * whether this decision is ABOUT that half at all and what it says. A half that was never named is not the
	 * same as one named "none" - the first leaves the item's own half alone, the second takes it away.
	 */
	private static final class Choice {
		private String name;
		private boolean beamSet;
		@Nullable private String beamId;
		private boolean orbitSet;
		@Nullable private String orbitId;
		/** The bell, or null when this choice says nothing about it. */
		@Nullable private Boolean alert;

		private Choice(String name) {
			this.name = name;
		}

		static Choice beam(String name, @Nullable String beamId) {
			Choice c = new Choice(name);
			c.beamSet = true;
			c.beamId = beamId;
			return c;
		}

		static Choice orbit(String name, @Nullable String orbitId) {
			Choice c = new Choice(name);
			c.orbitSet = true;
			c.orbitId = orbitId;
			return c;
		}

		static Choice alert(String name, boolean on) {
			Choice c = new Choice(name);
			c.alert = on;
			return c;
		}

		static Choice both(String name, @Nullable String beamId, @Nullable String orbitId) {
			Choice c = beam(name, beamId);
			c.orbitSet = true;
			c.orbitId = orbitId;
			return c;
		}

		/** Takes {@code other}'s halves over this one's, and its spelling of the name: the last word wins. */
		void merge(Choice other) {
			name = other.name;
			if (other.beamSet) {
				beamSet = true;
				beamId = other.beamId;
			}
			if (other.orbitSet) {
				orbitSet = true;
				orbitId = other.orbitId;
			}
			if (other.alert != null) {
				alert = other.alert;
			}
		}

		/**
		 * Drops the halves {@code other} has just written for itself.
		 *
		 * @return true when nothing is left to wait for, so the whole entry goes
		 */
		boolean forget(Choice other) {
			if (other.beamSet) {
				beamSet = false;
				beamId = null;
			}
			if (other.orbitSet) {
				orbitSet = false;
				orbitId = null;
			}
			if (other.alert != null) {
				alert = null;
			}
			return !beamSet && !orbitSet && alert == null;
		}

		/** True when every half this choice names is "none": the item is losing something, not gaining it. */
		boolean isRemoval() {
			return alert != null ? !alert : (!beamSet || beamId == null) && (!orbitSet || orbitId == null);
		}
	}
}
