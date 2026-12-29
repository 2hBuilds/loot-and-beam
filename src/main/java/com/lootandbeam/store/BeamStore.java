package com.lootandbeam.store;

import com.google.common.util.concurrent.ThreadFactoryBuilder;
import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import com.lootandbeam.Pictures;
import com.lootandbeam.model.Assignment;
import com.lootandbeam.model.BeamDefinition;
import com.lootandbeam.model.EffectDefaults;
import com.lootandbeam.model.OrbitDefinition;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.annotation.Nullable;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ClientShutdown;
import net.runelite.client.util.Filepath;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Persistence for the two libraries and what points at them, as JSON files in the plugin's own directory
 * ({@code Plugin.getPluginDirectory()}, handed in through {@link #useDirectory}): {@code assignments.json} (item &rarr; beam and orbit), {@code custom-beams.json}
 * (saved BEAMS: centre pieces only, at most {@link BeamDefinition#MAX_CENTRE_LAYERS} layers - the store trims the
 * rest), {@code custom-orbits.json} (saved ORBITS: the riders in their two lanes, {@link OrbitDefinition}) and
 * {@code effect-defaults.json} (the player's own size and lift per catalogue effect, {@link EffectDefaults}).
 * Files rather than config: no remote config size cap and trivial export/import. Every byte goes through
 * {@link Filepath}, which cannot name anything outside that directory.
 * All four files share one lifecycle: one dirty flag, one debounced save, one write refusal after a failed
 * load, one atomic replace each, one export bundle.
 *
 * <p><b>Lifecycle.</b> The store is a Guice singleton, and the client's Guice keeps JIT singletons in the root
 * injector: the client reuses the same plugin instance (and so the same store) across every disable/enable,
 * so the store has to survive any number of open/close cycles. Each cycle gets its own single-thread IO
 * executor. Everything that touches the data files on an IO thread holds {@link #ioMutex}, so a final write
 * queued by {@link #close()} can never interleave with the next cycle's work, and every write serialises the
 * maps as they are when it runs, so which of the two goes last makes no difference.
 * <ul>
 * <li>{@link #open()} (plugin {@code startUp}) creates the executor when there is none or the previous one has
 * been shut down. Its first task, on the new IO thread, waits for any read or write the previous cycle has in
 * progress. Then, on the <em>first</em> cycle of the store's life (or after a failed
 * first load), it reads the files into staging maps, normalizes those, and publishes them into the live maps in
 * one last step, keeping any edits made after a failed load (see below); on every later cycle the in-memory maps
 * are authoritative and nothing is read or cleared: close() flushed them, and if its final write failed they
 * are still dirty and newer than the disk, so the reopen just arms a save for them. Either way
 * {@link #isLoaded()} is false from open() until the cycle has published and the listeners have been told.
 * Idempotent while open.</li>
 * <li>{@link #close()} (plugin {@code shutDown}) cancels the debounced save, queues one write-if-dirty task
 * behind whatever the executor is doing, and shuts the executor down without waiting for it (shutDown runs on
 * the EDT).</li>
 * <li>{@link #flush()} writes now if anything is unsaved and returns a future that completes only after that
 * write and any write already in progress; an already-completed future when there is nothing to wait for.
 * It never blocks the caller and never infers anything from a future's cancel() result: a debounced write
 * that is already running keeps running after {@code cancel(false)}, so flush queues a zero-delay task on the
 * single FIFO worker as a barrier and lets that task write only if the store is still dirty.</li>
 * </ul>
 * The store registers itself on the {@link EventBus} once, for the client's lifetime, and answers
 * {@code ClientShutdown} with {@code event.waitFor(flush())}: the client never calls the plugin's
 * {@code shutDown} on exit, and the client unregisters the plugin from the bus <em>before</em> shutDown, so
 * a subscriber on the plugin would miss an exit that follows a disable. After close() flush hands back the
 * queued final write while it is still running, so that exit waits for it too.
 *
 * <p><b>Failed loads.</b> A file that cannot be parsed is moved aside ({@code .corrupt-<millis>}) and the store
 * starts empty; when the rename fails (a lock, a cross-device link) a COPY is kept under that name instead and
 * the corrupt file is left where it is for the next write to replace, and when even the copy fails the whole
 * load is refused (below) so the bytes survive on disk. A file that cannot be <em>read</em> (locked,
 * permissions, a directory in the way) is left
 * exactly where it is: nothing is published, and every write is refused (logged once, the store stays dirty)
 * until a later open() reads the files successfully, because writing would replace the user's data with
 * whatever the maps happen to hold. The panel can still be used meanwhile, and those edits are not thrown away
 * when the files finally load: the maps are snapshotted before the read and put back over the disk contents
 * afterwards (memory wins for those keys, the disk keeps everything else), the store stays dirty and a save is
 * armed, so the union is what gets written. That is safe because a load only ever runs before the first
 * successful load of the store's life: the maps can hold nothing but edits made against an empty store, and
 * the user was never shown a disk entry they could have meant to delete.
 *
 * <p><b>The slot maps.</b> Where a rider stands is the slot map of its lane
 * ({@code OrbitDefinition.Lane.slots}), and a lane that arrives without one is given it by {@code normalize()},
 * which derives it from the lane's riders as it loads: every copy is snapped onto a place and, past the places a
 * lane holds, dropped.
 *
 * <p><b>The one path where memory is not authoritative.</b> Installing, updating or removing the plugin through
 * the Plugin Hub inside one client session loads it through a new {@code PluginHubClassLoader}, so the store
 * class is a new Class object and Guice builds a second singleton that knows nothing of the first one's
 * executor. Its first load reads the disk straight away, while the first instance's final write (queued by the
 * shutDown that preceded the swap) may still be in flight: that is the case only if a mutation landed inside
 * the last debounce window ({@value #SAVE_DEBOUNCE_MS} ms) before the disable, or the disk is slow, and it
 * costs at most that window's edits. The old instance stays subscribed to {@code ClientShutdown}, so an exit
 * still waits for its write; only the new instance's first read can get ahead of it. Accepted as is: rare,
 * bounded, and the developer launcher never takes this path (builtin externals share the client's classloader
 * and are loaded once).
 *
 * <p><b>Threading.</b> The in-memory maps are concurrent and may be read from any thread (the client thread
 * reads assignments on ItemSpawned; Swing reads them for the panel). Mutations are cheap map puts that mark
 * the store dirty and (re)arm a debounced save on the IO thread, so no disk IO ever happens on the client
 * thread or the EDT. A write clears the dirty flag before it serialises, so a mutation landing mid-write
 * re-dirties the store and is picked up by the next write. Mutations after {@link #close()} still update the
 * maps and mark the store dirty but schedule nothing; the next {@link #open()} keeps them and arms a save.
 * Every executor / pending-save transition happens under one lock, so a submit can never race a shutdown.
 * An assignment is never edited in place: a half-write ({@link #assignBeam}, {@link #assignOrbit}, a cascade
 * from a delete) replaces the entry, so a reader sees the old assignment or the new one, never a mix.
 *
 * <p>Listeners fire on the IO thread after every load attempt (published or not) and on the mutating thread
 * after each mutation; hop to the EDT yourself for Swing.
 *
 * <p>Files are replaced atomically (write a temp file named after this store's {@link #writerTag}, then
 * ATOMIC_MOVE it over the target), so an exit mid-write leaves the previous file intact instead of nothing. The
 * tag is a UUID per store instance rather than the writing thread's id, because two clients are two JVMs whose
 * thread ids collide; the first successful load sweeps temp files older than {@value #TEMP_FILE_STALE_MS} ms,
 * which an exit left behind and another client's write in flight (milliseconds old) never is.
 *
 * <p><b>Two clients on one directory.</b> Nothing stops a second client from running the plugin
 * over the same directory, and each one's maps are authoritative for its own session, so
 * a plain write would silently throw the other's presets and assignments away. Instead the store keeps a
 * {@link Stamp} (size + last-modified time, and "no file" is a stamp too) of each of the four data files, taken
 * on the IO thread after every successful read in {@link #load()} and after every successful write.
 * {@link #writeAll()} re-stats each file first: an unchanged stamp means this store is the only writer and the
 * file is replaced as before; a stamp that no longer matches means another client wrote it since, so the file is
 * copied aside as {@code <name>}{@value #CONFLICT_SUFFIX}{@code <millis>} (never swept - it is the user's
 * recovery route), re-read, and every key this store's map does not hold is put UNDER the map - memory wins on a
 * collision, exactly as the {@code kept*} merge of a failed load does - before the union is written and the file
 * re-stamped. One warning per open/close cycle says so. KNOWN LIMITATION: because the merge only ever adds, a
 * beam or assignment DELETED in client A is resurrected by client B's later write. Timestamp granularity is the other limitation: two writes
 * of the same byte count inside one filesystem tick read as one.
 *
 * <p><b>Pictures.</b> A saved beam's or orbit's pictures - a 64-px still and a strip of frames of the same size
 * ({@code Thumbnails.STRIP_FRAME}) - are PNGs under {@link #picturesDir()} ({@code pictures/<base>.png} and
 * {@code pictures/<base>-strip.png}, {@code base} = {@link #pictureBaseName} of the picture KEY). The key of a
 * beam's pictures is its id; the key of an orbit's pictures is {@link #orbitPictureKey}, {@code "orbit:" + id},
 * which lands as {@code pictures/orbit_<id>.png} - the one thing that keeps the two libraries' pictures apart.
 * They are not data: nothing about them touches the dirty flag or the debounced save, and a preset without
 * them just shows a composite of its layers. {@link #savePictures} queues the write on this cycle's IO
 * executor like any other task (so a flush() or close() barrier queued after it waits for it), a closed store
 * drops it, and the directory is created by the first such write and by nothing else; it is not gated by a
 * failed load, because a picture replaces nothing of the user's. A DELETE is - {@link #queuePictureDeletion}
 * keeps the PNGs while {@link #isLoaded()} is false because the JSON that still names the
 * half cannot be rewritten in that state and the next client would find the half back with its pictures gone.
 * The reads ({@link #loadPicture}, {@link #loadPictureStrip}) are synchronous and any-thread: files of a few
 * kilobytes.
 */
@Singleton public class BeamStore {
	private static final Logger log = LoggerFactory.getLogger(BeamStore.class);
	/**
	 * FROZEN: the plugin's {@code internalName} and {@code legacyDataDirectory}, so it names the data directory
	 * and the old {@code ~/.runelite/loot-and-beam} that RuneLite moves there. Renaming it discards every existing
	 * user's beams, orbits, effect defaults and assignments in one silent step: the plugin simply finds an empty
	 * directory. Pinned as a literal by {@code com.lootandbeam.FrozenNamesTest}; read that test before touching
	 * this line. The four file names below are pinned the same way by {@code BeamStoreTest.DATA_FILES}.
	 */
	public static final String DIR_NAME = "loot-and-beam";
	private static final String ASSIGNMENTS_FILE = "assignments.json";
	private static final String CUSTOM_BEAMS_FILE = "custom-beams.json";
	private static final String CUSTOM_ORBITS_FILE = "custom-orbits.json";
	private static final String EFFECT_DEFAULTS_FILE = "effect-defaults.json";
	/** Sub-directory of the store holding the preset pictures; created by the first {@link #savePictures} only. */
	public static final String PICTURES_DIR = "pictures";
	/** Suffix of a preset's strip picture ({@code <base>-strip.png}), beside its still ({@code <base>.png}). */
	public static final String PICTURE_STRIP_SUFFIX = "-strip.png";
	/** What {@link #orbitPictureKey} puts in front of an orbit id: the picture key of an orbit, {@code "orbit:" + id}. */
	public static final String ORBIT_PICTURE_PREFIX = "orbit:";
	private static final String PICTURE_SUFFIX = ".png";
	/** Suffix of the per-writer temp files; one older than {@link #TEMP_FILE_STALE_MS} is a leftover the first load sweeps. */
	private static final String TMP_SUFFIX = ".tmp";
	/**
	 * What goes in front of the {@code <millis>} of the copy kept of another client's file before this one merges
	 * and replaces it (the class comment): {@code assignments.json.conflict-1757000000000}. Never swept.
	 */
	static final String CONFLICT_SUFFIX = ".conflict-";
	/**
	 * How old a temp file must be for the first successful load to sweep it. Another client's write in flight is
	 * milliseconds old; what an exit left behind is not.
	 */
	private static final long TEMP_FILE_STALE_MS = 5 * 60 * 1000L;
	private static final String THREAD_NAME = "loot-and-beam-store";
	private static final long SAVE_DEBOUNCE_MS = 750;
	private static final TypeToken<List<Assignment>> ASSIGNMENT_LIST = new TypeToken<List<Assignment>>() { };
	private static final TypeToken<List<BeamDefinition>> BEAM_LIST = new TypeToken<List<BeamDefinition>>() { };
	private static final TypeToken<List<OrbitDefinition>> ORBIT_LIST = new TypeToken<List<OrbitDefinition>>() { };
	/** Export bundle keys; {@link #importJson} reads a bundle WITHOUT {@link #BUNDLE_ORBITS} as one written before orbits existed. */
	private static final String BUNDLE_BEAMS = "customBeams";
	private static final String BUNDLE_ORBITS = "customOrbits";
	private static final String BUNDLE_DEFAULTS = "effectDefaults";
	private static final String BUNDLE_ASSIGNMENTS = "assignments";

	private final Gson gson;
	/** Where the data directory comes from; null until {@link #useDirectory}, and then nothing is read or written. */
	@Nullable private volatile Directory directory;
	/** Guards {@link #resolvedDirectory}: the first lookup may move the old folder, so only one thread makes it. */
	private final Object directoryLock = new Object();
	/** The directory, remembered after the first successful lookup; a failed one is tried again. */
	@Nullable private Filepath resolvedDirectory;
	/** Held by every task that reads or writes the data files, across the executors of successive cycles. */
	private final Object ioMutex = new Object();
	private final long saveDebounceMs;
	private final Map<Integer, Assignment> assignments = new ConcurrentHashMap<>();
	private final Map<String, BeamDefinition> customBeams = new ConcurrentHashMap<>();
	private final Map<String, OrbitDefinition> customOrbits = new ConcurrentHashMap<>();
	private final Map<String, EffectDefaults.Entry> effectDefaults = new ConcurrentHashMap<>();
	/** This cycle has published: cleared by open(), set once the cycle's first IO task has run. */
	private final AtomicBoolean loaded = new AtomicBoolean();
	/** The files have been read successfully once in this store's life; from then on the maps are authoritative. */
	private final AtomicBoolean everLoaded = new AtomicBoolean();
	/** The last load attempt failed: writes are refused until a later open() reads the files successfully. */
	private final AtomicBoolean loadFailed = new AtomicBoolean();
	/** The write refusal has been logged for the current failure (once, not once per debounced save). */
	private final AtomicBoolean refusalLogged = new AtomicBoolean();
	/** The other-writer warning has been logged for this open/close cycle (once, not once per file per save). */
	private final AtomicBoolean conflictLogged = new AtomicBoolean();
	/** Unsaved changes in the maps: set after every mutation, cleared when a write starts serialising. */
	private final AtomicBoolean dirty = new AtomicBoolean();
	private final AtomicInteger writeCount = new AtomicInteger();
	private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
	/**
	 * This store's share of the temp-file names ({@link #tempPath}): a UUID, so two clients over one directory
	 * never write to the same temp path. The writing THREAD's id would not do - two JVMs hand out the same ids.
	 */
	private final String writerTag = UUID.randomUUID().toString();
	/**
	 * What each data file looked like when this store last read or wrote it, by file name. Written
	 * only on the IO thread, and kept across open/close cycles: a file another client wrote while this one was
	 * disabled is still another client's write.
	 */
	private final Map<String, Stamp> stamps = new ConcurrentHashMap<>();

	/** Guards {@link #io}, {@link #pendingSave} and {@link #lastWrite}; every executor transition happens under it. */
	private final Object lock = new Object();
	/** This cycle's executor: null before the first open(), shut down (but kept) after close(). */
	private ScheduledExecutorService io;
	/** The armed debounced save, or null. Never a cancelled future: cancelling and clearing go together. */
	private ScheduledFuture<?> pendingSave;
	/**
	 * The most recent write-if-dirty task queued by {@link #flush()} or {@link #close()}. Never cancelled, so
	 * unlike {@link #pendingSave} its future is an honest wait handle; the executor is FIFO, so it completes
	 * after every write queued before it.
	 */
	private Future<?> lastWrite;
	/**
	 * The most recent picture write queued by {@link #savePictures}, under {@link #lock}. Never cancelled. It
	 * is what {@link #flush()} hands back when nothing is dirty and no barrier is queued, so an exit right after
	 * a preset was saved waits for its pictures too; a barrier queued after it covers it on its own.
	 */
	private Future<?> lastPictureWrite;

	/** Where the store's files live: {@code Plugin.getPluginDirectory()}, which only the plugin can call. */
	public interface Directory {
		Filepath get() throws IOException;
	}

	@Inject public BeamStore(Gson gson, EventBus eventBus) {
		this.gson = gson;
		this.saveDebounceMs = SAVE_DEBOUNCE_MS;
		// Once, for the client's lifetime (the singleton outlives every plugin enable/disable); never unregistered.
		eventBus.register(this);
	}

	BeamStore(Gson gson, Filepath dir) {
		this(gson, dir, SAVE_DEBOUNCE_MS);
	}

	/** Test seam: a directory that is already known, and the debounce delay. */
	BeamStore(Gson gson, Filepath dir, long saveDebounceMs) {
		this.gson = gson;
		this.saveDebounceMs = saveDebounceMs;
		this.directory = () -> dir;
	}

	/** Call before {@link #open()}. */
	public void useDirectory(Directory directory) {
		this.directory = directory;
	}

	/** The data directory, which may not exist yet: only a write creates it. */
	private Filepath dir() throws IOException {
		synchronized (directoryLock) {
			if (resolvedDirectory == null) {
				Directory source = directory;
				if (source == null) {
					throw new IOException("no data directory was given to the store");
				}
				resolvedDirectory = source.get();
			}
			return resolvedDirectory;
		}
	}

	// ---------------------------------------------------------------- lifecycle

	/**
	 * Start a cycle: create the IO executor unless one is already running, then on it either read the files (first successful load of the store's life) or keep the
	 * in-memory maps (every later cycle), then publish to the listeners. {@link #isLoaded()} is false from
	 * here until that has happened. Call from the plugin's startUp; idempotent while open.
	 */
	public void open() {
		synchronized (lock) {
			if (io != null && !io.isShutdown()) {
				return;
			}
			loaded.set(false);
			conflictLogged.set(false);
			io = Executors.newSingleThreadScheduledExecutor(
				new ThreadFactoryBuilder().setNameFormat(THREAD_NAME).setDaemon(true).build());
			// Cannot be rejected: the executor was created a moment ago under the lock close() needs to shut it down.
			io.execute(this::start);
		}
	}

	public boolean isLoaded() {
		return loaded.get();
	}

	/**
	 * Write now if anything is unsaved. Returns a future that completes after that write and after any write
	 * already in progress, or an already-completed future when there is nothing to wait for. On a closed store
	 * it hands back close()'s final write while that is still running. Never blocks the caller; meant for
	 * {@code ClientShutdown.waitFor(store.flush())}.
	 */
	public Future<?> flush() {
		synchronized (lock) {
			if (io == null || io.isShutdown()) {
				return lastWriteOrDone();
			}
			ScheduledFuture<?> pending = pendingSave;
			pendingSave = null;
			// Read before cancelling: cancel(false) marks even a RUNNING FutureTask cancelled (its state stays NEW
			// for the whole of run()), so after the cancel the future says nothing about whether the write has
			// finished. Done here means it ran to completion, because a cancelled future never stays in the field.
			boolean pendingFinished = pending == null || pending.isDone();
			if (pending != null) {
				pending.cancel(false);
			}
			if (pendingFinished && !dirty.get()) {
				return lastWriteOrDone();
			}
			return queueWriteIfDirty();
		}
	}

	/**
	 * Answers the client's exit: ClientUI posts this, waits (10 s total) for the futures handed to it, then
	 * stops the client and calls System.exit; it never calls the plugin's shutDown. Registered by the injected
	 * constructor, so it also covers an exit that follows a disable (the client unregisters the plugin from
	 * the bus before shutDown, so the plugin itself could not).
	 */
	@Subscribe public void onClientShutdown(ClientShutdown event) {
		event.waitFor(flush());
	}

	/**
	 * End the cycle: cancel the debounced save, queue one final write-if-dirty task and shut the executor down
	 * without waiting for it ({@link #ioMutex} keeps the next cycle off the files while it runs). The task is queued
	 * even when nothing is dirty: it is the barrier behind a debounced write that may be running right now, so
	 * {@link #flush()} on the closed store can hand back something that completes only once every write of this
	 * cycle has landed. Call from the plugin's shutDown; safe to call twice, and before the first open().
	 */
	public void close() {
		synchronized (lock) {
			if (io == null || io.isShutdown()) {
				return;
			}
			cancelPendingSave();
			queueWriteIfDirty();
			io.shutdown();
		}
	}

	/** Listeners run on the IO thread after a load attempt and on the mutating thread after a mutation; hop to the EDT yourself for Swing. */
	public void addListener(Runnable r) {
		listeners.add(r);
	}

	public void removeListener(Runnable r) {
		listeners.remove(r);
	}

	// ---------------------------------------------------------------- assignments

	public Assignment getAssignment(int canonicalItemId) {
		return assignments.get(canonicalItemId);
	}

	/** Whether the item has a beam or an orbit; an item with only its bell on does not count. */
	public boolean hasAssignment(int canonicalItemId) {
		Assignment a = assignments.get(canonicalItemId);
		return a != null && a.hasEffect();
	}

	/**
	 * Point an item at a beam and an orbit, either of which may be null or empty for "none": the WHOLE
	 * assignment is written, so a half not given is removed. Neither half names anything: the item is
	 * unassigned, unless its bell is on. To change one half and keep the other, use {@link #assignBeam} or
	 * {@link #assignOrbit}. An item marked priority stays marked while it has a half; the bell stays.
	 */
	public void assign(int canonicalItemId, String itemName, @Nullable String beamId, @Nullable String orbitId) {
		Assignment a = new Assignment(canonicalItemId, itemName, blankToNull(beamId), blankToNull(orbitId));
		Assignment current = assignments.get(canonicalItemId);
		a.priority = current == null || !a.hasEffect() ? null : current.priority;
		a.alert = current == null ? null : current.alert;
		if (!a.isValid()) {
			unassign(canonicalItemId);
			return;
		}
		assignments.put(canonicalItemId, a);
		scheduleSave();
	}

	public boolean isPriority(int canonicalItemId) {
		Assignment a = assignments.get(canonicalItemId);
		return a != null && a.isPriority();
	}

	/** Marks an item with a beam or orbit priority, or takes the mark away; any other item is left alone. */
	public void setPriority(int canonicalItemId, boolean priority) {
		Assignment current = assignments.get(canonicalItemId);
		if (current == null || !current.hasEffect() || current.isPriority() == priority) {
			return;
		}
		Assignment a = current.withHalves(current.beamId, current.orbitId);
		a.priority = priority ? Boolean.TRUE : null;
		assignments.put(canonicalItemId, a);
		scheduleSave();
	}

	public boolean isAlert(int canonicalItemId) {
		Assignment a = assignments.get(canonicalItemId);
		return a != null && a.isAlert();
	}

	/**
	 * Turns the item's drop alert on or off. On an item with nothing saved, on creates an alert-only entry; off
	 * removes an entry that has no beam or orbit. A null {@code itemName} keeps the stored one.
	 */
	public void setAlert(int canonicalItemId, @Nullable String itemName, boolean alert) {
		Assignment current = assignments.get(canonicalItemId);
		if ((current != null && current.isAlert()) == alert) {
			return;
		}
		Assignment a = current == null ? new Assignment(canonicalItemId, itemName, null)
			: current.withHalves(current.beamId, current.orbitId);
		a.itemName = nameFor(itemName, current);
		a.alert = alert ? Boolean.TRUE : null;
		if (a.isValid()) {
			assignments.put(canonicalItemId, a);
		} else {
			assignments.remove(canonicalItemId);
		}
		scheduleSave();
	}

	/**
	 * Write the BEAM half only: the orbit the item has (if any) is kept, and an item left with neither half is
	 * unassigned - so "No beam" on an orbit-only item removes it, as the picker means. A null {@code itemName}
	 * keeps the stored one.
	 */
	public void assignBeam(int canonicalItemId, @Nullable String itemName, @Nullable String beamId) {
		Assignment current = assignments.get(canonicalItemId);
		assign(canonicalItemId, nameFor(itemName, current), beamId, current == null ? null : current.orbitId);
	}

	/**
	 * Write the ORBIT half only: the beam the item has (if any) is kept, and an item left with neither half is
	 * unassigned. A null {@code itemName} keeps the stored one.
	 */
	public void assignOrbit(int canonicalItemId, @Nullable String itemName, @Nullable String orbitId) {
		Assignment current = assignments.get(canonicalItemId);
		assign(canonicalItemId, nameFor(itemName, current), current == null ? null : current.beamId, orbitId);
	}

	public void unassign(int canonicalItemId) {
		if (assignments.remove(canonicalItemId) != null) {
			scheduleSave();
		}
	}

	/** Every assignment, sorted by item name (snapshot). */
	public List<Assignment> assignments() {
		List<Assignment> list = new ArrayList<>(assignments.values());
		list.sort(Comparator.comparing((Assignment a) -> a.itemName == null ? "" : a.itemName.toLowerCase()).thenComparingInt(a -> a.itemId));
		return list;
	}

	/** Item ids whose BEAM half is the given beam, sorted (what a delete of that beam would touch). */
	public List<Integer> itemsUsing(String beamId) {
		List<Integer> ids = new ArrayList<>();
		for (Assignment a : assignments.values()) {
			if (beamId.equals(a.beamId)) {
				ids.add(a.itemId);
			}
		}
		Collections.sort(ids);
		return ids;
	}

	/** Item ids whose ORBIT half is the given orbit, sorted (what a delete of that orbit would touch). */
	public List<Integer> itemsUsingOrbit(String orbitId) {
		List<Integer> ids = new ArrayList<>();
		for (Assignment a : assignments.values()) {
			if (orbitId.equals(a.orbitId)) {
				ids.add(a.itemId);
			}
		}
		Collections.sort(ids);
		return ids;
	}

	@Nullable private static String blankToNull(@Nullable String id) {
		return id == null || id.isEmpty() ? null : id;
	}

	@Nullable private static String nameFor(@Nullable String itemName, @Nullable Assignment current) {
		return itemName != null || current == null ? itemName : current.itemName;
	}

	// ---------------------------------------------------------------- custom beams

	public BeamDefinition getCustomBeam(String id) {
		return customBeams.get(id);
	}

	/** Custom beams sorted by name (snapshot). */
	public List<BeamDefinition> customBeams() {
		List<BeamDefinition> list = new ArrayList<>(customBeams.values());
		list.sort(Comparator.comparing((BeamDefinition d) -> d.name == null ? "" : d.name.toLowerCase()));
		return list;
	}

	/**
	 * Insert or replace. The definition is normalised, marked custom and cut to the centre half's storage bound
	 * ({@link BeamDefinition#MAX_CENTRE_LAYERS} layers, from the end): a saved beam is centre pieces only, and
	 * the builder hands over that half ({@code beamSnapshot}) - the store does not partition, it bounds.
	 */
	public void saveCustomBeam(BeamDefinition def) {
		if (def == null || def.id == null || def.id.isEmpty()) {
			throw new IllegalArgumentException("custom beam needs an id");
		}
		def.custom = true;
		def.normalize();
		trimToCentreBound(def);
		customBeams.put(def.id, def);
		scheduleSave();
	}

	/**
	 * Remove the beam; every item using it keeps its orbit and loses its beam half, and an item left with
	 * neither half is unassigned. The beam's pictures go too (best effort, on the IO thread - and not at all
	 * while the store has not read its files, {@link #queuePictureDeletion}).
	 */
	public void deleteCustomBeam(String id) {
		if (customBeams.remove(id) != null) {
			assignments.replaceAll((item, a) -> id.equals(a.beamId) ? a.withHalves(null, a.orbitId) : a);
			assignments.values().removeIf(a -> !a.isValid());
			queuePictureDeletion(id);
			scheduleSave();
		}
	}

	/** The store's half of the per-half storage rule: a saved beam holds at most {@link BeamDefinition#MAX_CENTRE_LAYERS} layers. */
	private static void trimToCentreBound(BeamDefinition d) {
		while (d.layers.size() > BeamDefinition.MAX_CENTRE_LAYERS) {
			d.layers.remove(d.layers.size() - 1);
		}
	}

	// ---------------------------------------------------------------- custom orbits

	@Nullable public OrbitDefinition getCustomOrbit(String id) {
		return customOrbits.get(id);
	}

	/** Custom orbits sorted by name (snapshot). */
	public List<OrbitDefinition> customOrbits() {
		List<OrbitDefinition> list = new ArrayList<>(customOrbits.values());
		list.sort(Comparator.comparing((OrbitDefinition o) -> o.name == null ? "" : o.name.toLowerCase()));
		return list;
	}

	/**
	 * Insert or replace. The definition is normalised (which pins its lanes to their rings, writes each lane's
	 * pace and SLOT MAP onto its riders - giving a lane that has no map one derived from them - and holds each
	 * lane to its storage bound) and marked custom.
	 */
	public void saveCustomOrbit(OrbitDefinition def) {
		if (def == null || def.id == null || def.id.isEmpty()) {
			throw new IllegalArgumentException("custom orbit needs an id");
		}
		def.custom = true;
		def.normalize();
		customOrbits.put(def.id, def);
		scheduleSave();
	}

	/**
	 * Remove the orbit; every item using it keeps its beam and loses its orbit half, and an item left with
	 * neither half is unassigned. The orbit's pictures ({@link #orbitPictureKey}) go too (best effort, on the
	 * IO thread - and not at all while the store has not read its files, {@link #queuePictureDeletion}).
	 */
	public void deleteCustomOrbit(String id) {
		if (customOrbits.remove(id) != null) {
			assignments.replaceAll((item, a) -> id.equals(a.orbitId) ? a.withHalves(a.beamId, null) : a);
			assignments.values().removeIf(a -> !a.isValid());
			queuePictureDeletion(orbitPictureKey(id));
			scheduleSave();
		}
	}

	// ---------------------------------------------------------------- effect defaults

	/**
	 * The player's own default for a catalogue effect (a copy; null when there is none). The registry lays it
	 * over the catalogue seed as it seeds a layer; nothing already saved changes.
	 */
	@Nullable public EffectDefaults.Entry effectDefault(@Nullable String effectName) {
		EffectDefaults.Entry e = effectName == null ? null : effectDefaults.get(effectName);
		return e == null ? null : e.copy();
	}

	/** Every stored default by effect name, sorted (a snapshot of copies; what the export bundle holds). */
	public Map<String, EffectDefaults.Entry> effectDefaults() {
		Map<String, EffectDefaults.Entry> out = new TreeMap<>();
		for (Map.Entry<String, EffectDefaults.Entry> e : effectDefaults.entrySet()) {
			out.put(e.getKey(), e.getValue().copy());
		}
		return Collections.unmodifiableMap(out);
	}

	/**
	 * Store (a clamped copy of) the entry as the default for {@code effectName} - "use this size as my
	 * default". A null or {@link EffectDefaults.Entry#isEmpty() empty} entry clears it. Names are opaque here,
	 * so a name this build's catalogue does not know is stored like any other; a blank one is refused.
	 */
	public void setEffectDefault(String effectName, @Nullable EffectDefaults.Entry entry) {
		if (effectName == null || effectName.trim().isEmpty()) {
			throw new IllegalArgumentException("effect default needs an effect name");
		}
		if (entry == null || entry.isEmpty()) {
			clearEffectDefault(effectName);
			return;
		}
		effectDefaults.put(effectName, entry.clamped());
		scheduleSave();
	}

	/** Forget the default for {@code effectName}; not a mutation when there was none. */
	public void clearEffectDefault(@Nullable String effectName) {
		if (effectName != null && effectDefaults.remove(effectName) != null) {
			scheduleSave();
		}
	}

	// ---------------------------------------------------------------- pictures

	/** Where the preset pictures live, whether or not it exists yet: only the first {@link #savePictures} creates it. */
	Filepath picturesDir() throws IOException {
		return dir().joinSegment(PICTURES_DIR);
	}

	/**
	 * The picture key of an orbit, {@code "orbit:" + id} ({@link #ORBIT_PICTURE_PREFIX}): what {@link #savePictures},
	 * {@link #loadPicture}, {@link #loadPictureStrip} and {@link #hasPicture} take for an orbit, landing as
	 * {@code pictures/orbit_<id>.png}. A beam's key is its bare id. Nothing else about pictures knows the two apart.
	 */
	public static String orbitPictureKey(String orbitId) {
		return ORBIT_PICTURE_PREFIX + (orbitId == null ? "" : orbitId);
	}

	/**
	 * The file-name stem of a picture key: the key with every character outside {@code [A-Za-z0-9_-]} replaced
	 * by {@code '_'} (a UUID and a StockEffect name pass unchanged; an orbit key {@code orbit:<id>} becomes
	 * {@code orbit_<id>}); {@code "_"} for a null or empty key.
	 */
	public static String pictureBaseName(String key) {
		if (key == null || key.isEmpty()) {
			return "_";
		}
		StringBuilder sb = new StringBuilder(key.length());
		for (int i = 0; i < key.length(); i++) {
			char c = key.charAt(i);
			boolean safe = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-';
			sb.append(safe ? c : '_');
		}
		return sb.toString();
	}

	/**
	 * Any thread. Queues, on this cycle's IO executor, the write of {@code still} as {@code <base>.png} and
	 * (when given) {@code strip} as {@code <base>-strip.png} under {@link #picturesDir()} - the directory is
	 * created first - each through a temp file and an ATOMIC_MOVE like the data files, then fires the listeners
	 * on the IO thread so the panel re-reads the pictures. {@code key} is a beam id, or {@link #orbitPictureKey}
	 * for an orbit. Not gated by a failed load: the pictures replace nothing of the user's. A closed store drops
	 * the request with a debug line; a null {@code still} is a no-op. Nothing here touches the dirty flag, the
	 * debounced save or the data files. The images are read on the IO thread, so the caller must not draw on
	 * them afterwards.
	 */
	public void savePictures(String key, BufferedImage still, @Nullable BufferedImage strip) {
		if (still == null) {
			return;
		}
		String base = pictureBaseName(key);
		synchronized (lock) {
			if (io == null || io.isShutdown()) {
				log.debug("Loot and Beam store is closed; dropping the pictures for {}", key);
				return;
			}
			try {
				lastPictureWrite = io.submit(() -> writePictures(base, still, strip));
			} catch (RejectedExecutionException e) {
				log.debug("Loot and Beam store is closed; dropping the pictures for {}", key);
			}
		}
	}

	/** Any thread, synchronous: the still of the key (a beam id or {@link #orbitPictureKey}), or null when there is none or it will not decode. */
	@Nullable public BufferedImage loadPicture(String key) {
		return readPng(pictureFile(key, PICTURE_SUFFIX));
	}

	/** Any thread, synchronous: the key's strip sheet (one row of square frames), or null when there is none or it will not decode. */
	@Nullable public BufferedImage loadPictureStrip(String key) {
		return readPng(pictureFile(key, PICTURE_STRIP_SUFFIX));
	}

	/** Whether a still has been written for the key (a file check, any thread). */
	public boolean hasPicture(String key) {
		Filepath still = pictureFile(key, PICTURE_SUFFIX);
		return still != null && still.isFile();
	}

	/** Null when there is no data directory, or the key makes a file name the file system reserves. */
	@Nullable private Filepath pictureFile(String key, String suffix) {
		try {
			return picturesDir().joinSegment(pictureBaseName(key) + suffix);
		} catch (IOException | RuntimeException e) {
			log.debug("no picture file for {}", key, e);
			return null;
		}
	}

	/** IO thread. */
	private void writePictures(String base, BufferedImage still, @Nullable BufferedImage strip) {
		try {
			Filepath pics = picturesDir();
			if (!pics.isDirectory()) {
				pics.createDirectories();
			}
			writePngAtomic(pics.joinSegment(base + PICTURE_SUFFIX), still);
			if (strip != null) {
				writePngAtomic(pics.joinSegment(base + PICTURE_STRIP_SUFFIX), strip);
			}
		} catch (IOException | RuntimeException e) {
			// Only pictures: nothing stays dirty and nothing retries. The preset shows its composite instead.
			log.warn("saving the pictures for {} failed", base, e);
		}
		fireChanged();
	}

	/**
	 * Best effort, on this cycle's IO thread while the store is open AND has read its files: the two PNGs of a
	 * deleted beam or orbit.
	 *
	 * <p><b>Why {@link #isLoaded()} gates it</b>. A save is safe while the load has failed -
	 * it replaces nothing of the user's - but a DELETE is not: in that state the JSON that still names the half
	 * cannot be rewritten ({@link #writeAll()} refuses), so the delete lives in memory only, and the next client
	 * finds the assignment and the half back from disk with their pictures gone for good. The same gate the
	 * sidebar draws its red warning from therefore keeps the PNGs where they are; the worst it costs is two
	 * orphan files, which the deleted id no longer names and nothing reads.
	 */
	private void queuePictureDeletion(String key) {
		if (!loaded.get()) {
			log.debug("Loot and Beam store has not read its files; the pictures of {} stay on disk", key);
			return;
		}
		Filepath still = pictureFile(key, PICTURE_SUFFIX);
		Filepath strip = pictureFile(key, PICTURE_STRIP_SUFFIX);
		if (still == null || strip == null) {
			return;
		}
		synchronized (lock) {
			if (io == null || io.isShutdown()) {
				log.debug("Loot and Beam store is closed; the pictures of {} stay on disk", key);
				return;
			}
			try {
				io.submit(() -> deleteQuietly(still, strip));
			} catch (RejectedExecutionException e) {
				log.debug("Loot and Beam store is closed; the pictures of {} stay on disk", key);
			}
		}
	}

	private static void deleteQuietly(Filepath... files) {
		for (Filepath f : files) {
			try {
				if (f.exists()) {
					f.deleteIfExists();
					log.debug("deleted {}", f);
				}
			} catch (IOException | RuntimeException e) {
				log.debug("could not delete {}", f, e);
			}
		}
	}

	@Nullable private static BufferedImage readPng(@Nullable Filepath f) {
		if (f == null || !f.isFile()) {
			return null;
		}
		try (InputStream in = f.openInputStream()) {
			return Pictures.decode(in.readAllBytes());
		} catch (IOException | RuntimeException e) {
			log.debug("could not read picture {}", f, e);
			return null;
		}
	}

	// ---------------------------------------------------------------- export / import

	/** One bundle of all four halves: {@code customBeams}, {@code customOrbits}, {@code effectDefaults}, {@code assignments}. */
	public String exportJson() {
		Map<String, Object> bundle = new LinkedHashMap<>();
		bundle.put(BUNDLE_BEAMS, customBeams());
		bundle.put(BUNDLE_ORBITS, customOrbits());
		bundle.put(BUNDLE_DEFAULTS, effectDefaults());
		bundle.put(BUNDLE_ASSIGNMENTS, assignments());
		return gson.toJson(bundle);
	}

	/**
	 * Merge a bundle produced by {@link #exportJson()}: custom beams and orbits are added (existing ids
	 * replaced), effect defaults are added (existing names replaced), assignments are added (existing items
	 * replaced). Returns how many landed, as {@code {beams, assignments, orbits, defaults}}. All or nothing: a
	 * bundle that does not parse as an export, in any half, throws {@link IllegalArgumentException} and touches
	 * nothing.
	 */
	public int[] importJson(String json) {
		List<BeamDefinition> beamList;
		List<Assignment> assignList;
		List<OrbitDefinition> orbitList;
		Map<String, EffectDefaults.Entry> defaultsMap;
		try {
			Map<String, Object> raw = gson.fromJson(json, new TypeToken<Map<String, Object>>() { }.getType());
			if (raw == null) {
				throw new IllegalArgumentException("empty import");
			}
			// Every half is converted before any touches the maps: a later one may be the malformed one.
			beamList = parseList(raw.get(BUNDLE_BEAMS), BEAM_LIST);
			assignList = parseList(raw.get(BUNDLE_ASSIGNMENTS), ASSIGNMENT_LIST);
			orbitList = parseList(raw.get(BUNDLE_ORBITS), ORBIT_LIST);
			defaultsMap = EffectDefaults.normalize(parseNode(raw.get(BUNDLE_DEFAULTS), EffectDefaults.mapType()));
		} catch (JsonParseException e) {
			throw new IllegalArgumentException("not a 2h Loot and Beam export: " + e.getMessage());
		}
		// Stage the bundle whole, then merge: a half that turns out to be malformed leaves the maps untouched.
		Map<String, BeamDefinition> beams = new LinkedHashMap<>();
		for (BeamDefinition d : beamList) {
			if (d != null && d.id != null && !d.id.isEmpty()) {
				d.custom = true;
				d.normalize();
				beams.put(d.id, d);
			}
		}
		Map<String, OrbitDefinition> orbits = new LinkedHashMap<>();
		for (OrbitDefinition o : orbitList) {
			if (o != null && o.id != null && !o.id.isEmpty()) {
				o.custom = true;
				o.normalize();
				orbits.put(o.id, o);
			}
		}
		Map<Integer, Assignment> assigns = new LinkedHashMap<>();
		for (Assignment a : assignList) {
			if (a != null && a.isValid()) {
				assigns.put(a.itemId, a);
			}
		}
		for (BeamDefinition d : beams.values()) {
			trimToCentreBound(d);
		}
		customBeams.putAll(beams);
		customOrbits.putAll(orbits);
		effectDefaults.putAll(defaultsMap);
		assignments.putAll(assigns);
		scheduleSave();
		return new int[]{beams.size(), assigns.size(), orbits.size(), defaultsMap.size()};
	}

	/** One list half of an export bundle (already parsed into Gson's generic tree) as a typed list; absent means empty. */
	private <T> List<T> parseList(Object node, TypeToken<List<T>> type) {
		List<T> list = parseNode(node, type);
		return list == null ? Collections.emptyList() : list;
	}

	/** One half of an export bundle (already parsed into Gson's generic tree) as the given type; null when absent. */
	@Nullable private <T> T parseNode(Object node, TypeToken<T> type) {
		return node == null ? null : gson.fromJson(gson.toJson(node), type.getType());
	}

	// ---------------------------------------------------------------- IO

	/**
	 * The first task of every cycle, on that cycle's IO thread: once the previous cycle is off the files, either
	 * read them (first successful load of the store's life) or keep the maps (every later cycle), then publish.
	 * The decision is taken under the mutex, so a load the previous cycle was still running counts.
	 */
	private void start() {
		synchronized (ioMutex) {
			if (everLoaded.get()) {
				reopen();
			} else {
				load();
			}
		}
		fireChanged();
	}

	/**
	 * Read the four files into staging maps, normalize what they hold over THOSE, and
	 * publish the result into the live maps as the last step. On a failure nothing is published, the maps keep
	 * what they hold and writes are refused until a later open() gets through this successfully, so an
	 * unreadable file is never overwritten by an empty store. Edits made after such a failure (the only thing
	 * the maps can hold here: this runs only while nothing has ever loaded) survive the read: they go back over
	 * the staged disk contents, the store stays dirty and a save is armed, so the union is what gets persisted.
	 *
	 * <p>Staging is what keeps a reader on another thread (the client thread on ItemSpawned, Swing on a repaint)
	 * from ever seeing a half-built library: the live maps hold the previous contents until the normalize, the
	 * centre bound and the {@code kept*} merge have all run, and then take the finished shape
	 * in one step. Each file is stamped as it is read, which is what tells another client's later write apart
	 * from this store's own.
	 */
	private void load() {
		// Sampled before the read: whatever is dirty now was made against a store that had failed to load, so the
		// disk does not have it and the user never saw a disk entry a removal could have been aimed at.
		boolean unsaved = dirty.get();
		Map<Integer, Assignment> keptAssignments = unsaved ? new HashMap<>(assignments) : Collections.emptyMap();
		Map<String, BeamDefinition> keptBeams = unsaved ? new HashMap<>(customBeams) : Collections.emptyMap();
		Map<String, OrbitDefinition> keptOrbits = unsaved ? new HashMap<>(customOrbits) : Collections.emptyMap();
		Map<String, EffectDefaults.Entry> keptDefaults = unsaved ? new HashMap<>(effectDefaults) : Collections.emptyMap();
		try {
			Filepath dir = dir();
			List<Assignment> a = readAndStamp(dir.joinSegment(ASSIGNMENTS_FILE), ASSIGNMENT_LIST);
			List<BeamDefinition> b = readAndStamp(dir.joinSegment(CUSTOM_BEAMS_FILE), BEAM_LIST);
			List<OrbitDefinition> o = readAndStamp(dir.joinSegment(CUSTOM_ORBITS_FILE), ORBIT_LIST);
			Filepath defaultsFile = dir.joinSegment(EFFECT_DEFAULTS_FILE);
			Map<String, EffectDefaults.Entry> e = readJson(defaultsFile, EffectDefaults.mapType());
			stamp(defaultsFile);
			// Everything below stages into local maps; the live ones are touched by publish() at the end only.
			Map<Integer, Assignment> newAssignments = new LinkedHashMap<>();
			for (Assignment x : a) {
				if (x != null && x.isValid()) {
					newAssignments.put(x.itemId, x);
				}
			}
			Map<String, BeamDefinition> newBeams = new LinkedHashMap<>();
			for (BeamDefinition d : b) {
				if (d == null || d.id == null || d.id.isEmpty()) {
					continue;
				}
				d.custom = true;
				d.normalize();
				newBeams.put(d.id, d);
			}
			Map<String, OrbitDefinition> newOrbits = new LinkedHashMap<>();
			for (OrbitDefinition d : o) {
				if (d == null || d.id == null || d.id.isEmpty()) {
					continue;
				}
				d.custom = true;
				d.normalize();
				newOrbits.put(d.id, d);
			}
			Map<String, EffectDefaults.Entry> newDefaults = EffectDefaults.normalize(e);
			for (BeamDefinition d : newBeams.values()) {
				trimToCentreBound(d);
			}
			// The edits made while the load had failed: memory wins for their keys, the disk keeps everything else.
			newAssignments.putAll(keptAssignments);
			newBeams.putAll(keptBeams);
			newOrbits.putAll(keptOrbits);
			newDefaults.putAll(keptDefaults);
			// First-open window: from open() until here the maps still hold whatever they held before (nothing,
			// on the store's first cycle), and a mutation that lands in that window after the sample above is
			// replaced by the staged contents below; it may re-dirty the store, but the write it armed persists
			// only what the maps hold after this load. In the plugin the window is empty in practice (the panel
			// that mutates is built after open() returns, and the event handlers only read), and it exists on
			// this path only: once a load has succeeded, every later open() keeps the maps and reads nothing.
			if (!unsaved) {
				dirty.set(false);
			}
			publish(assignments, newAssignments);
			publish(customBeams, newBeams);
			publish(customOrbits, newOrbits);
			publish(effectDefaults, newDefaults);
			loadFailed.set(false);
			everLoaded.set(true);
			deleteLeftoverTempFiles(dir);
			loaded.set(true);
			if (unsaved) {
				// Still dirty, and loadFailed is clear, so this write is not refused: it persists the union.
				armSave();
			}
			log.debug("loaded {} assignments, {} custom beams, {} custom orbits, {} effect defaults from {}{}",
				assignments.size(), customBeams.size(), customOrbits.size(), effectDefaults.size(), dir,
				unsaved ? " (merged with unsaved changes, save armed)" : "");
		} catch (IOException | RuntimeException e) {
			// Unreadable (or corrupt with nowhere to put the bytes - readJson throws only when it could neither
			// rename nor copy the file aside): the file is probably fine and must not be replaced by whatever the
			// maps hold. The executor would otherwise swallow this into a Future nobody reads.
			loadFailed.set(true);
			refusalLogged.set(false);
			log.warn("could not load Loot and Beam data from the {} folder; nothing published and saving is disabled until the plugin is re-enabled with the files readable", DIR_NAME, e);
		}
	}

	/**
	 * The last step of a successful load: the staged map becomes the live one. Not atomic (a reader between the
	 * two calls sees an empty map), which is the shape {@link #importJson} has had all along and is as much as a
	 * plain concurrent map gives; what matters is that no HALF-NORMALIZED shape is ever visible.
	 */
	private static <K, V> void publish(Map<K, V> live, Map<K, V> staged) {
		live.clear();
		live.putAll(staged);
	}

	/** IO thread: one list file of a load, plus the {@link Stamp} that tells another client's later write apart from ours. */
	private <T> List<T> readAndStamp(Filepath f, TypeToken<List<T>> type) throws IOException {
		List<T> list = readList(f, type);
		stamp(f);
		return list;
	}

	/**
	 * IO thread: remember the file as it is right now - AFTER the read, so a corrupt file the read moved aside is
	 * remembered as gone, and after the move of a write, so the file this store just put there is its own.
	 */
	private void stamp(Filepath f) {
		stamps.put(f.getFileName(), stampOf(f));
	}

	/** Whether the file on disk is no longer the one this store last read or wrote: another client has written it. */
	private boolean isForeign(Filepath f) {
		return !stamps.getOrDefault(f.getFileName(), Stamp.MISSING).equals(stampOf(f));
	}

	/** Size and last-modified time of a file, or {@link Stamp#MISSING} when it is not there (or cannot be stat-ed). */
	private static Stamp stampOf(Filepath f) {
		try {
			return f.isFile() ? new Stamp(f.size(), f.getLastModifiedTime().toMillis()) : Stamp.MISSING;
		} catch (IOException | RuntimeException e) {
			return Stamp.MISSING;
		}
	}

	/**
	 * What one data file looked like when this store last read or wrote it: two clients over one
	 * directory are told apart by nothing else. "No file" is a stamp too, so a file that appears where none was
	 * read counts as another client's write.
	 */
	private static final class Stamp {
		/** The file was not there (or could not be stat-ed, which must not read as "unchanged"). */
		static final Stamp MISSING = new Stamp(-1L, -1L);

		private final long size;
		private final long modified;

		Stamp(long size, long modified) {
			this.size = size;
			this.modified = modified;
		}

		@Override public boolean equals(Object o) {
			if (!(o instanceof Stamp)) {
				return false;
			}
			Stamp s = (Stamp) o;
			return s.size == size && s.modified == modified;
		}

		@Override public int hashCode() {
			return Long.hashCode(size) * 31 + Long.hashCode(modified);
		}

		@Override public String toString() {
			return size < 0 ? "Stamp{missing}" : "Stamp{size=" + size + ", modified=" + modified + "}";
		}
	}

	/**
	 * Every cycle after the first successful load: the maps are authoritative (close() flushed them; if its
	 * final write failed they are still dirty and newer than the disk), so nothing is read or cleared. A dirty
	 * store gets its save armed again, since a mutation while closed could only mark it dirty.
	 */
	private void reopen() {
		loaded.set(true);
		boolean unsaved = dirty.get();
		if (unsaved) {
			armSave();
		}
		log.debug("reopened with {} assignments, {} custom beams, {} custom orbits, {} effect defaults in memory{}",
			assignments.size(), customBeams.size(), customOrbits.size(), effectDefaults.size(), unsaved ? " (unsaved changes, save armed)" : "");
	}

	/** Every mutation ends here: mark dirty, (re)arm the debounced save while open, notify listeners. */
	private void scheduleSave() {
		dirty.set(true);
		armSave();
		fireChanged();
	}

	/** (Re)arm the debounced save on this cycle's executor; a no-op while the store is closed. */
	private void armSave() {
		synchronized (lock) {
			if (io == null || io.isShutdown()) {
				log.debug("Loot and Beam store is closed; change kept in memory until the next open() saves it");
			} else {
				cancelPendingSave();
				pendingSave = io.schedule(this::writeAll, saveDebounceMs, TimeUnit.MILLISECONDS);
			}
		}
	}

	/** Under {@link #lock}. A write that is already running is unaffected and finishes on its own. */
	private void cancelPendingSave() {
		if (pendingSave != null) {
			pendingSave.cancel(false);
			pendingSave = null;
		}
	}

	/**
	 * Under {@link #lock}, executor open. Queues a zero-delay task on the single FIFO worker: it runs only after
	 * whatever is executing now (a debounced write that cancel(false) could not stop), so it is a barrier
	 * behind that write, and it writes only if something is still unsaved. The future is remembered as
	 * {@link #lastWrite}.
	 */
	private Future<?> queueWriteIfDirty() {
		lastWrite = io.submit(() -> {
			if (dirty.get()) {
				writeAll();
			}
		});
		return lastWrite;
	}

	/**
	 * Under {@link #lock}. The last queued write while it is still running, else the last picture write while
	 * that is, else an already-completed future. (A barrier is queued after every picture write, so while one
	 * is running it covers the pictures too; the picture future only matters when nothing else is queued.)
	 */
	private Future<?> lastWriteOrDone() {
		Future<?> last = lastWrite;
		if (last != null && !last.isDone()) {
			return last;
		}
		Future<?> pictures = lastPictureWrite;
		return pictures != null && !pictures.isDone() ? pictures : CompletableFuture.completedFuture(null);
	}

	/**
	 * Runs on the IO thread: all four files, each replaced atomically and each merged with another client's write
	 * first when there was one ({@link #writeData}).
	 */
	private void writeAll() {
		synchronized (ioMutex) {
			writeAllLocked();
		}
	}

	private void writeAllLocked() {
		if (loadFailed.get()) {
			// The files could not be read: writing would replace the user's data with whatever the maps hold.
			// Stays dirty, so the first write after a successful load persists the changes made meanwhile.
			if (refusalLogged.compareAndSet(false, true)) {
				log.warn("not saving Loot and Beam data: the files in the {} folder could not be read when the plugin started; re-enable the plugin once they are readable", DIR_NAME);
			}
			return;
		}
		// Clear first: a mutation that lands while we serialise sets it again and gets the next write.
		dirty.set(false);
		try {
			Filepath dir = dir();
			if (!dir.isDirectory()) {
				dir.createDirectories();
			}
			boolean merged = writeData(dir.joinSegment(ASSIGNMENTS_FILE), this::mergeForeignAssignments,
				() -> gson.toJson(new ArrayList<>(assignments.values()), ASSIGNMENT_LIST.getType()));
			merged |= writeData(dir.joinSegment(CUSTOM_BEAMS_FILE), this::mergeForeignBeams,
				() -> gson.toJson(new ArrayList<>(customBeams.values()), BEAM_LIST.getType()));
			merged |= writeData(dir.joinSegment(CUSTOM_ORBITS_FILE), this::mergeForeignOrbits,
				() -> gson.toJson(new ArrayList<>(customOrbits.values()), ORBIT_LIST.getType()));
			merged |= writeData(dir.joinSegment(EFFECT_DEFAULTS_FILE), this::mergeForeignDefaults,
				() -> gson.toJson(new TreeMap<>(effectDefaults), EffectDefaults.mapType().getType()));
			writeCount.incrementAndGet();
			if (merged) {
				// The maps now hold entries another client made: the panel has to re-read them, exactly as after a
				// load. On the IO thread, like the load's own fire and the picture write's.
				fireChanged();
			}
		} catch (IOException | RuntimeException e) {
			// Stays dirty so a later flush()/close() tries again; the executor would otherwise swallow this.
			log.warn("saving Loot and Beam data failed", e);
			dirty.set(true);
		}
	}

	/** Reads one data file another client wrote and puts every key this store's map does not hold under it. */
	private interface ForeignMerge {
		/** @return whether anything was merged in */
		boolean mergeUnder(Filepath f) throws IOException;
	}

	/**
	 * IO thread, one data file of a {@link #writeAll}: when the file on disk is not the one this store last read
	 * or wrote, another client has written it since - keep a {@value #CONFLICT_SUFFIX} copy of it,
	 * put every key this store's map does not hold under the map (memory wins on a collision, as a failed load's
	 * {@code kept*} merge does) and warn once for the cycle. Then replace the file and stamp what was written.
	 *
	 * @return whether the merge brought anything in, so the caller tells the listeners
	 */
	private boolean writeData(Filepath f, ForeignMerge merge, Supplier<String> json) throws IOException {
		boolean merged = false;
		if (isForeign(f)) {
			conflictCopy(f);
			merged = merge.mergeUnder(f);
			warnAboutTheOtherWriter(f);
		}
		writeAtomic(f, json.get());
		stamp(f);
		return merged;
	}

	/**
	 * IO thread, best effort: the other client's file kept as {@code <name>}{@value #CONFLICT_SUFFIX}{@code <millis>}
	 * before this store merges it and replaces it, so anything the merge cannot take (a key both clients hold,
	 * where memory wins) is still on disk. Never swept. A file that has been deleted under us has nothing to copy.
	 */
	private void conflictCopy(Filepath f) {
		if (!f.isFile()) {
			return;
		}
		String name = f.getFileName() + CONFLICT_SUFFIX + System.currentTimeMillis();
		try {
			// No REPLACE_EXISTING: a copy already under that name is another conflict of this millisecond, and it
			// holds the same bytes this one would.
			f.copyTo(f.getParent().joinSegment(name));
		} catch (IOException | RuntimeException e) {
			log.warn("could not keep a copy of {} as {}; merging it in anyway", f, name, e);
		}
	}

	/** One line per open/close cycle, however many files and saves the other client's write touches. */
	private void warnAboutTheOtherWriter(Filepath f) {
		if (conflictLogged.compareAndSet(false, true)) {
			log.warn("{} changed on disk since this client read it - another client is using {} as well. Keeping a"
				+ " *{} copy of it and merging what this client does not hold; where both hold the same entry, this"
				+ " client's wins, and something deleted in the other client can come back.", f, f.getParent(), CONFLICT_SUFFIX);
		}
	}

	/** IO thread: assignments another client made for items this one has no assignment for. */
	private boolean mergeForeignAssignments(Filepath f) throws IOException {
		boolean merged = false;
		for (Assignment x : this.<Assignment>readList(f, ASSIGNMENT_LIST)) {
			if (x != null && x.isValid() && assignments.putIfAbsent(x.itemId, x) == null) {
				merged = true;
			}
		}
		return merged;
	}

	/** IO thread: beams another client saved that this one does not hold. */
	private boolean mergeForeignBeams(Filepath f) throws IOException {
		boolean merged = false;
		for (BeamDefinition d : this.<BeamDefinition>readList(f, BEAM_LIST)) {
			if (d == null || d.id == null || d.id.isEmpty()) {
				continue;
			}
			d.custom = true;
			d.normalize();
			trimToCentreBound(d);
			merged |= customBeams.putIfAbsent(d.id, d) == null;
		}
		return merged;
	}

	/** IO thread: orbits another client saved that this one does not hold. */
	private boolean mergeForeignOrbits(Filepath f) throws IOException {
		boolean merged = false;
		for (OrbitDefinition o : this.<OrbitDefinition>readList(f, ORBIT_LIST)) {
			if (o == null || o.id == null || o.id.isEmpty()) {
				continue;
			}
			o.custom = true;
			o.normalize();
			merged |= customOrbits.putIfAbsent(o.id, o) == null;
		}
		return merged;
	}

	/** IO thread: per-effect defaults another client stored for effects this one has none for. */
	private boolean mergeForeignDefaults(Filepath f) throws IOException {
		boolean merged = false;
		Map<String, EffectDefaults.Entry> disk = readJson(f, EffectDefaults.mapType());
		for (Map.Entry<String, EffectDefaults.Entry> e : EffectDefaults.normalize(disk).entrySet()) {
			merged |= effectDefaults.putIfAbsent(e.getKey(), e.getValue()) == null;
		}
		return merged;
	}

	/** Fills the temp file {@link #writeAtomic} is about to move into place. */
	private interface TempWriter {
		void write(Filepath tmp) throws IOException;
	}

	private void writeAtomic(Filepath target, String json) throws IOException {
		writeAtomic(target, tmp -> {
			try (OutputStream out = tmp.openOutputStream()) {
				out.write(json.getBytes(StandardCharsets.UTF_8));
			}
		});
	}

	private void writePngAtomic(Filepath target, BufferedImage png) throws IOException {
		writeAtomic(target, tmp -> tmp.write(Pictures.png(png)));
	}

	private void writeAtomic(Filepath target, TempWriter body) throws IOException {
		Filepath tmp = tempPath(target);
		try {
			body.write(tmp);
			try {
				// ATOMIC_MOVE replaces the target in one step. Without it Windows deletes the target and then moves,
				// so an exit between the two would leave no file at all and the next load would start empty.
				tmp.moveTo(target, StandardCopyOption.ATOMIC_MOVE);
			} catch (AtomicMoveNotSupportedException e) {
				// tmp and target share a directory, so only an exotic file system gets here; a non-atomic replace
				// still beats losing the write.
				tmp.moveTo(target, StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (IOException | RuntimeException e) {
			// A failed write (disk full, the target locked) leaves its temp file behind; the sweep only runs on the
			// first load of a client, so take it away now, best effort, before rethrowing.
			try {
				tmp.deleteIfExists();
			} catch (IOException | RuntimeException ignored) {
				// The sweep gets it next time.
			}
			throw e;
		}
	}

	/**
	 * The temp file this store fills before moving it over {@code target}: one name per STORE
	 * ({@link #writerTag}) <em>and</em> per writing thread. Two clients are two JVMs whose thread ids collide, so
	 * the tag is what keeps them apart; the thread id keeps the one in-JVM case apart that the tag cannot - a
	 * picture write of the previous cycle running beside one of this cycle, which puts two threads of the SAME
	 * store on the directory at once. One shared temp path would let two writers interleave bytes and
	 * move the mixture into place; with a name each, every temp file holds one whole document and only the moves
	 * race, last one in place wins, as for any two writes.
	 */
	Filepath tempPath(Filepath target) {
		return target.getParent()
			.joinSegment(target.getFileName() + "." + writerTag + "-" + Thread.currentThread().getId() + TMP_SUFFIX);
	}

	/**
	 * First successful load only, best effort: a temp file still in the directory was left by an exit mid-write
	 * (the move never happened) and, now that every writer names its own, nothing would ever replace it. No data
	 * write of this store can be in progress: the caller holds {@link #ioMutex}. ANOTHER CLIENT's writer can be in
	 * the directory, though, so only temp files older than {@value #TEMP_FILE_STALE_MS} ms go: a write in flight
	 * is milliseconds old, and what an exit left behind outlives any client. The pictures directory is swept the
	 * same way when it exists. A {@code .pre-<change>} backup of an older build and the
	 * {@value #CONFLICT_SUFFIX} files are not temp files and are never swept.
	 */
	private static void deleteLeftoverTempFiles(Filepath dir) {
		sweepTempFiles(dir);
		sweepTempFiles(dir.joinSegment(PICTURES_DIR));
	}

	private static void sweepTempFiles(Filepath directory) {
		if (!directory.isDirectory()) {
			return;
		}
		List<Filepath> leftovers;
		try (Stream<Filepath> files = directory.walk(1)) {
			leftovers = files.filter(f -> f.getFileName().endsWith(TMP_SUFFIX)).collect(Collectors.toList());
		} catch (IOException | RuntimeException e) {
			log.debug("could not list {} for leftover temp files", directory, e);
			return;
		}
		long stale = System.currentTimeMillis() - TEMP_FILE_STALE_MS;
		for (Filepath f : leftovers) {
			try {
				if (modifiedOrZero(f) > stale) {
					log.debug("keeping {}: too young to be a leftover, another client may be writing it", f);
				} else {
					f.deleteIfExists();
					log.debug("deleted leftover temp file {}", f);
				}
			} catch (IOException | RuntimeException e) {
				log.debug("could not delete leftover temp file {}", f, e);
			}
		}
	}

	/** Zero when it cannot be told, which reads as stale. */
	private static long modifiedOrZero(Filepath f) {
		try {
			return f.getLastModifiedTime().toMillis();
		} catch (IOException e) {
			return 0;
		}
	}

	/** One list file through {@link #readJson}: missing or corrupt means empty. */
	private <T> List<T> readList(Filepath f, TypeToken<List<T>> type) throws IOException {
		List<T> list = readJson(f, type);
		return list == null ? Collections.emptyList() : list;
	}

	/**
	 * One JSON file as the given type. Missing: null. Unparseable: quarantined as {@code .corrupt-<millis>} and
	 * null, so the store starts fresh for that file and the next write replaces it - by a rename, or, when the
	 * rename fails, by a COPY that leaves the corrupt file itself where it is. Unreadable, or corrupt with
	 * nowhere to put the bytes: the IOException is thrown and the file is left alone; the caller must not publish
	 * (and then refuses every write, so the bytes survive).
	 */
	@Nullable private <T> T readJson(Filepath f, TypeToken<T> type) throws IOException {
		if (!f.exists()) {
			return null;
		}
		// The bytes are read before any parsing so an IO failure cannot masquerade as a parse failure: Gson wraps a
		// reader's IOException in JsonSyntaxException, which would quarantine a file that is merely unreadable
		// (on Linux a directory even opens fine and only fails on read).
		String json;
		try (InputStream in = f.openInputStream()) {
			json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		try {
			return gson.fromJson(json, type.getType());
		} catch (JsonParseException e) {
			log.warn("could not parse {} (keeping a backup, starting empty)", f, e);
			Filepath bak = f.getParent().joinSegment(f.getFileName() + ".corrupt-" + System.currentTimeMillis());
			if (!moveAside(f, bak)) {
				try {
					// The rename failed (the file locked, a mount in the way). A copy keeps the bytes just as well;
					// the corrupt file stays where it is and the next write replaces it.
					copyAside(f, bak);
					log.warn("could not rename {} to {}; kept a copy there instead", f, bak);
				} catch (IOException | RuntimeException ce) {
					// Nothing could be kept. Refusing the load refuses every write too, so the only copy of these
					// bytes - the file itself - is not replaced by whatever the maps hold.
					throw new IOException("could not quarantine " + f, ce);
				}
			}
			return null;
		}
	}

	/**
	 * The quarantine's first try, a rename, as a seam a test can make fail. False sends {@link #readJson} to
	 * {@link #copyAside}.
	 */
	boolean moveAside(Filepath from, Filepath to) {
		try {
			from.moveTo(to);
			return true;
		} catch (IOException | RuntimeException e) {
			return false;
		}
	}

	/**
	 * The quarantine's fallback, as a seam a test can make fail: a copy, for when the corrupt file cannot be
	 * renamed. Throwing means the bytes cannot be kept at all, and {@link #readJson} refuses the load.
	 */
	void copyAside(Filepath from, Filepath to) throws IOException {
		from.copyTo(to);
	}

	private void fireChanged() {
		for (Runnable r : listeners) {
			try {
				r.run();
			} catch (RuntimeException e) {
				log.warn("store listener failed", e);
			}
		}
	}

	// ---------------------------------------------------------------- test seams (package-private)

	/** Completed writes of the four files since construction. */
	int writeCount() {
		return writeCount.get();
	}

	/** This store's share of its temp-file names ({@link #tempPath}): a fresh UUID per store instance. */
	String writerTag() {
		return writerTag;
	}

	boolean isDirty() {
		return dirty.get();
	}

	/** The armed debounced save (it may already have run), or null. */
	ScheduledFuture<?> pendingSave() {
		synchronized (lock) {
			return pendingSave;
		}
	}

	/** Queue a task on this cycle's IO thread, behind whatever is already there. Throws if the store is closed. */
	Future<?> submitIo(Runnable task) {
		synchronized (lock) {
			if (io == null || io.isShutdown()) {
				throw new IllegalStateException("store is closed");
			}
			return io.submit(task);
		}
	}
}
