package com.lootandbeam.ui;

import com.google.common.util.concurrent.ThreadFactoryBuilder;
import com.lootandbeam.catalog.StockEffect;
import com.lootandbeam.effects.BeamManager;
import com.lootandbeam.model.BeamDefinition;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import javax.annotation.Nullable;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Perspective;
import net.runelite.api.Player;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.DrawManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The live preview behind the builder (design doc, "Live preview in the panel"; UX proposal 2026-09-02,
 * section 3 E3). A request names up to three definitions, one per workbench slot ({@link Workbench},
 * {@link WorkbenchTiles.Slot}); the single-definition overloads are the centre slot alone. A request is
 * debounced ({@value #DEBOUNCE_MS} ms), then:
 * <ol>
 * <li>client thread: {@link BeamManager#pickWorkbench} chooses the tiles in front of the player and
 *     {@link BeamManager#showWorkbench} stands the beams on them; the chosen tile centres and plane are
 *     remembered so the crops follow the beams, not the player;</li>
 * <li>worker thread, after {@link #CAPTURE_DELAYS_MS} (models stream in, animations advance):
 *     {@link DrawManager#requestNextFrameListener} — ONE listener per capture serves every slot, because the
 *     draw manager hands all queued listeners the same frame;</li>
 * <li>client thread, at draw-complete: for each placed slot project its tile centre at ground level and at
 *     {@link PreviewMath#previewHeight} with {@link Perspective#localToCanvas}, and copy that box out of the
 *     frame ({@link PreviewMath#cropBox} clamps it to the image, which may be stretched / HiDPI-scaled) — up
 *     to three small copies, nothing else, inside the frame callback. A slot whose beam has riders on the
 *     OUTER lane is cropped over the 3x3 those riders circle on, not over its own tile
 *     ({@link PreviewMath#previewTilesWide}, C17);</li>
 * <li>worker thread: scale each crop to its slot's width — {@link #IMAGE_WIDTH} for the centre,
 *     {@link #FLANK_IMAGE_WIDTH} for the flanks, two of which sit side by side under the centre's width;</li>
 * <li>EDT: hand each image to the {@link Sink} with its slot.</li>
 * </ol>
 * A slot that plays once — any enabled layer whose recipe has {@code loop == false}
 * ({@link BeamManager#hasOneShotLayer}) — keeps only the first capture: the layer switches itself off when
 * its animation ends ({@code LayerController.finishOneShot}), so the {@value #CAPTURE_DELAYS_MS}[1] ms frame
 * may show an empty tile and must not replace the earlier picture.
 *
 * <p>When the client is not logged in, or a slot's tile cannot be placed (nothing walkable and on screen in
 * front of the player), that slot's sink gets a composite of the layers' thumbnails tinted with their colour 1
 * instead ({@link Thumbnails#composite}) and the status line says which case it is (proposal state F).
 *
 * <p>Threading guarantees: the EDT never blocks (every hop is a queue); the client is touched only on the
 * client thread ({@code clientThread.invoke} and the draw-complete callback); nothing allocates a model on
 * the EDT (the engine does that on the client thread); image scaling runs on a private daemon thread. Every
 * stage carries the request's sequence number and drops out silently when a newer request, {@link #clear()}
 * or {@link #stop()} has superseded it, so a slow capture can never overwrite a newer preview.
 *
 * <p><b>Removal, and who owns the preview (hardening contract F4, 2026-09-09).</b> The tabs clear the preview
 * when they are hidden (tab switch, sidebar closed, dialog closed). The {@value #PREVIEW_TTL_MS} ms safety
 * timeout armed by every placement is OWNER-AWARE: {@link #setKeepAlive} is asked on the EDT when it fires, and
 * while the answer is true - the Build tab is the open tab and has something on its bench, so the preview IS
 * the bench the user is looking at - the timeout does nothing (only the tab's {@code onHidden()} / the plugin's
 * {@code stop()} take the bench down; the old rule removed it after 90 s of looking, which was H-1). While the
 * answer is false (the picker's hover preview, the Presets tab's "Preview in-world", no tab at all) the timeout
 * clears the preview as before and says {@value #PREVIEW_EXPIRED}. The expiry is judged on the EDT against the
 * sequence number and the debounce queue, so it can never cancel a request that arrived after it was armed.
 *
 * <p><b>Scene loads.</b> {@link #onGameState} on LOGIN_SCREEN / HOPPING / LOADING is a TEARDOWN: the objects are
 * gone ({@code BeamManager.removeAll} ran for the same state), so the pin goes, {@link #centreLive} is nulled and
 * the sequence moves on - every capture, burst and expiry in flight is void - but {@link #last} is KEPT. On the
 * LOGGED_IN that follows, if the owner still wants it, the last request is fired again on the EDT with
 * {@value #SCENE_RELOADED} on the status line; the pin being gone, {@code pickWorkbench} chooses fresh tiles.
 *
 * <p><b>Stepping aside (F22, 2026-09-10).</b> {@link #stepAside()} is "clear the world, keep the request": the
 * objects come down, the pin, {@link #last} and the owner's claim stay, and nothing puts the preview back until
 * the owner asks for it again ({@link #request}, {@link #showNow}, {@link #repin()}). It is what the Build tab's
 * bound Save presses - the beam has just been SET on an item, so the next thing to look at is the item's own drop,
 * not a second copy standing beside it. So the two rules that put a preview back on their own leave a preview that
 * stepped aside alone: the liveness check ({@link #checkLiveness}) and the scene-load return
 * ({@link #returnAfterSceneLoad}) both do nothing while {@link #steppedAside} is set, and it stays set - across a
 * scene load included - until one of those three doors asks ({@link #endStepAside}) or a {@link #clear()} /
 * {@link #stop()} wipes the slate. The objects go as soon as any picture
 * burst riding on them has had its frames ({@link #finishStepAside}), so a Save still gets its pictures of the
 * bench before the bench goes.
 *
 * <p><b>Liveness (the user's H-1 rule).</b> A {@value #LIVENESS_MS} ms Swing timer runs while a request stands;
 * on each tick, while the owner wants the preview, {@link #last} is set and the last placement stood a centre
 * ({@link #centreLive} non-null), it asks the client thread whether {@code BeamManager.hasPreview()} still holds
 * anything. Nothing standing means something outside this class emptied the slots (a world view unloading, a
 * clear behind the service): the last request is fired again with {@value #PREVIEW_RESTORED}. It never re-fires
 * while something is standing (a re-spawn re-phases riders and replays one-shots).
 *
 * <p><b>The placement retry (F21, 2026-09-09).</b> The same tick is also the retry for a placement that stood
 * NOTHING because of where the player happened to be - {@value #NO_ROOM}, or no player position yet
 * ({@link #placementFailed}). That is a state the world gets out of on its own: the player steps away from the
 * wall the teleport dropped them against, or turns the camera. So while the owner still wants the preview, each
 * tick asks for the same workbench again, without a line of its own - the placement's own status is the news,
 * and the ordinary "Previewing in front of you..." it sends when it finally lands is what CLEARS the problem
 * line the Build tab has been showing. One attempt every {@value #LIVENESS_MS} ms and never more: the retry
 * rides the timer that is already ticking, and a placement that succeeds ends it.
 *
 * <p>Gate: every definition first passes through {@link BuilderModel#previewCopy}, which switches off layers
 * naming an unknown or unverified {@link StockEffect}. The pickers never offer those, but a custom beam from
 * custom-beams.json or an Import paste can still carry one, and this is the last stop before
 * {@link BeamManager#showWorkbench}; the builder's working definition keeps the layer as the user left it.
 *
 * <p><b>Preset pictures.</b> {@link #captureCentre} is the second reader of the frame hook: a burst of small
 * crops of the CENTRE slot as it stands in the world right now, over one tile or over the 3x3 an outer lane
 * circles on (its {@code tilesWide}), squared to a picture size on the worker and handed back as a list, for
 * the still and the strip a saved beam or orbit shows in the Presets tab. It rides on the
 * preview that is already standing (the centre {@link SlotCapture} that {@link #spawn} placed is kept in
 * {@link #centreLive} until the preview is cleared, replaced or expired) and never bumps the sequence, clears
 * or re-requests anything: it is a passenger on the preview, and a newer request, {@link #clear()} or the
 * expiry simply ends the burst early with what has arrived.
 *
 * <p><b>Pinned workbench (C7, 2026-09-04).</b> The tiles are chosen once and kept: the first successful
 * placement after a (re)pin stores an {@link WorkbenchTiles.Anchor} (the centre tile as a world point, the
 * world view, the plane, the flank axis), and every later request hands it to
 * {@link BeamManager#pickWorkbench(BeamDefinition, BeamDefinition, BeamDefinition, WorkbenchTiles.Anchor)},
 * which stands on the same tiles while the pin fits (same world view and plane, the player within
 * {@link WorkbenchTiles.Anchor#REACH} tiles, the centre in the scene and walkable) and picks afresh
 * otherwise — after which the fresh placement is the pin. The camera moving or the tile leaving the screen
 * never re-picks: the beams stay put and the status line says {@value #OFF_SCREEN}. The pin is dropped by
 * {@link #repin()} (the "Re-place preview" button: drop it and re-request the current beam so it is picked
 * afresh), by {@link #onGameState} on LOGIN_SCREEN / HOPPING / LOADING (the scene is going away with it, and
 * so are the objects - see the scene-load paragraph above), and by {@link #stop()}. {@link #clear()} keeps it,
 * so a tab switch brings the preview back where it was.
 *
 * <p>Lifecycle: the panel owns one instance; the plugin's {@code shutDown} must reach {@link #stop()} (via
 * {@code LootAndBeamPanel.stop()}), which also queues {@code clearPreview} on the client thread, and its
 * {@code GameStateChanged} handler must reach {@link #onGameState}.
 */
public final class PreviewService {
	private static final Logger log = LoggerFactory.getLogger(PreviewService.class);

	static final int DEBOUNCE_MS = 300;
	/** Two captures per request: an early one, and a later one once streamed models and entrance anims settle. */
	static final int[] CAPTURE_DELAYS_MS = {450, 1500};
	/** Frames in a preset-picture burst ({@link #captureCentre}): eight at {@value #CAPTURE_INTERVAL_MS} ms = 1.2 s of the effect. */
	public static final int CAPTURE_FRAMES = 8;
	/** Spacing of a burst's frames, ms; also the pace the Presets tab plays the strip back at. */
	public static final int CAPTURE_INTERVAL_MS = 150;
	/** When a burst delivers whatever arrived: two seconds of grace beyond its nominal length. */
	public static final int CAPTURE_TIMEOUT_MS = 2_000 + CAPTURE_FRAMES * CAPTURE_INTERVAL_MS;
	/** Width the centre preview image is scaled to: the tab's content width minus its margins. */
	public static final int IMAGE_WIDTH = Ui.CONTENT_WIDTH - 12;
	/** Width of each flank image: two of them and a 9 px gutter make up {@link #IMAGE_WIDTH} (proposal 2.2, state B). */
	public static final int FLANK_IMAGE_WIDTH = (IMAGE_WIDTH - 9) / 2;
	public static final int IMAGE_MAX_HEIGHT = 240;
	static final int FALLBACK_HEIGHT = 130;
	static final int FLANK_FALLBACK_HEIGHT = 80;
	/**
	 * Safety timeout: a spawned preview that nothing replaced or cleared is removed after this long - unless its
	 * owner still wants it ({@link #setKeepAlive}), in which case the timeout does nothing.
	 */
	static final int PREVIEW_TTL_MS = 90_000;
	/** How often the liveness check asks whether the preview the owner wants is still standing. */
	static final int LIVENESS_MS = 5_000;
	/** What the safety timeout says when it does remove a preview nobody owns. */
	static final String PREVIEW_EXPIRED = "Preview removed after " + (PREVIEW_TTL_MS / 1000) + " s.";
	/** The status line of the return after a scene load (LOADING then LOGGED_IN with an owner waiting). */
	static final String SCENE_RELOADED = "Scene reloaded - putting the preview back.";
	/** The status line of the liveness check when it found nothing standing and fired the last request again. */
	static final String PREVIEW_RESTORED = "Preview was gone - putting it back.";
	static final String NOTHING_VERIFIED = "Nothing to preview: none of the enabled layers is a verified effect.";
	static final String NO_ROOM = "No room in front of you - step into the open. Showing catalogue pictures.";
	/** The pinned centre is not on screen: the beams stand, the picture cannot be taken, and the pin stays. */
	static final String OFF_SCREEN = "Preview tile is off screen - turn the camera or press Re-place";

	/**
	 * Receives results; every method is called on the EDT. The slot forms are what the service calls. A sink
	 * that shows one picture (today's tabs and dialog) implements the plain forms only: the default slot
	 * forms route the {@link WorkbenchTiles.Slot#CENTRE} slot to them and drop the flanks. A sink that shows
	 * three pictures overrides the slot forms and may leave the plain image form alone.
	 */
	public interface Sink {
		/** The centre slot's picture, for one-picture sinks. Overridden by them; a no-op otherwise. */
		default void onPreviewImage(BufferedImage image) {
		}

		/** A status line that is not about one slot (logged out, previewing, timeout) — or the centre's, by default. */
		void onPreviewStatus(String status);

		/** The picture for one slot. Default: the centre goes to {@link #onPreviewImage(BufferedImage)}, the rest are dropped. */
		default void onPreviewImage(WorkbenchTiles.Slot slot, BufferedImage image) {
			if (slot == WorkbenchTiles.Slot.CENTRE) {
				onPreviewImage(image);
			}
		}

		/** A status line about one slot. Default: the centre goes to {@link #onPreviewStatus(String)}, the rest are dropped. */
		default void onPreviewStatus(WorkbenchTiles.Slot slot, String status) {
			if (slot == WorkbenchTiles.Slot.CENTRE) {
				onPreviewStatus(status);
			}
		}
	}

	/**
	 * What to preview: up to three definitions, one per workbench slot, null where the slot is to stay empty.
	 * Immutable; the definitions themselves are copied by the verified-only gate before anything reads them
	 * off the EDT.
	 */
	public static final class Workbench {
		@Nullable public final BeamDefinition left;
		@Nullable public final BeamDefinition centre;
		@Nullable public final BeamDefinition right;

		public Workbench(@Nullable BeamDefinition left, @Nullable BeamDefinition centre, @Nullable BeamDefinition right) {
			this.left = left;
			this.centre = centre;
			this.right = right;
		}

		/** The single-definition form: {@code centre} alone, the flanks empty. */
		public static Workbench centreOnly(@Nullable BeamDefinition centre) {
			return new Workbench(null, centre, null);
		}

		@Nullable public BeamDefinition get(WorkbenchTiles.Slot slot) {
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

		/** True when every slot is null. */
		public boolean isEmpty() {
			return left == null && centre == null && right == null;
		}
	}

	/** One placed slot, as the capture stages see it: where to project, and whether the second capture is wanted. */
	private static final class SlotCapture {
		final WorkbenchTiles.Slot slot;
		final LocalPoint centre;
		final int plane;
		final int height;
		/** How many tiles across this slot's picture is ({@link PreviewMath#previewTilesWide} of its definition). */
		final int tilesWide;
		final boolean oneShot;

		SlotCapture(WorkbenchTiles.Slot slot, LocalPoint centre, int plane, int height, int tilesWide, boolean oneShot) {
			this.slot = slot;
			this.centre = centre;
			this.plane = plane;
			this.height = height;
			this.tilesWide = tilesWide;
			this.oneShot = oneShot;
		}
	}

	/** One slot's crop, copied out of the frame on the client thread and scaled on the worker. */
	private static final class SlotCrop {
		final WorkbenchTiles.Slot slot;
		final BufferedImage crop;

		SlotCrop(WorkbenchTiles.Slot slot, BufferedImage crop) {
			this.slot = slot;
			this.crop = crop;
		}
	}

	/** What {@link #cropSlot} cut for one slot: the crop, or the status line saying why there is none. */
	private static final class Cut {
		@Nullable final BufferedImage crop;
		@Nullable final String problem;

		private Cut(@Nullable BufferedImage crop, @Nullable String problem) {
			this.crop = crop;
			this.problem = problem;
		}

		static Cut of(BufferedImage crop) {
			return new Cut(crop, null);
		}

		static Cut problem(String problem) {
			return new Cut(null, problem);
		}
	}

	private final Client client;
	private final ClientThread clientThread;
	private final BeamManager beamManager;
	private final DrawManager drawManager;
	private final ScheduledExecutorService worker;
	private final Timer debounce;
	/** The liveness check ({@link #checkLiveness}), ticking every {@value #LIVENESS_MS} ms while a request stands. */
	private final Timer liveness;
	final AtomicLong seq = new AtomicLong();
	private volatile boolean stopped;
	@Nullable private volatile Sink sink;
	private volatile Function<StockEffect, BufferedImage> thumbnails = Thumbnails::placeholder;
	/**
	 * Whether the preview standing now is OWNED - the Build tab is open with something on its bench - so the
	 * safety timeout must leave it alone and the scene-load return and the liveness check must put it back.
	 * Read on the EDT only; false until {@link #setKeepAlive} says otherwise, which is the pre-F4 behaviour.
	 */
	private volatile BooleanSupplier keepAlive = () -> false;
	/** EDT only: the (gated) workbench waiting for the debounce timer. */
	@Nullable private Workbench pending;
	/**
	 * EDT only: the (gated) workbench most recently asked for and not since cleared — what {@link #repin()}
	 * re-requests. Null after {@link #clear()}, {@link #stop()} and a request with nothing to show.
	 */
	@Nullable private Workbench last;
	/**
	 * The pin (C7): where the workbench stands, or null when the next placement picks afresh. Written on the
	 * client thread by {@link #spawn} after every successful placement (a reuse writes the same value back) and
	 * nulled there when nothing could be placed; nulled from any thread by {@link #repin()},
	 * {@link #onGameState} and {@link #stop()}; read on the client thread by the next {@link #spawn}. A clear
	 * racing a spawn in progress can be overwritten by that spawn's placement, which is the placement the
	 * clear's caller then sees standing: nothing stale survives it.
	 */
	@Nullable private volatile WorkbenchTiles.Anchor anchor;
	/**
	 * The centre slot as {@link #spawn} last stood it in the world, for {@link #captureCentre}; null whenever
	 * no centre preview is standing (before the first spawn, after {@link #clear()} / {@link #stop()}, while a
	 * spawn is in progress, when the centre got no tile). Written on the client thread, read on the EDT: the
	 * writer stores {@link #centreSeq} first and this second, and the reader ({@link #captureCentre}) reads the
	 * sequence, then this, then the sequence again - a pair read across a spawn in progress (the capture that
	 * stood before, under the request that replaced it) cannot pass that, and a stale pair fails the sequence
	 * check at every stage of the burst anyway.
	 */
	@Nullable private volatile SlotCapture centreLive;
	/** The request {@link #centreLive} belongs to. */
	private volatile long centreSeq;
	/**
	 * F21: the last placement stood nothing, and the reason was the ground in front of the player rather than
	 * the request - no room ({@value #NO_ROOM}) or no player position yet - so the liveness tick asks for it
	 * again until it lands. Written on the client thread by {@link #spawn} (true on those two branches, false on
	 * every placement that stood a centre and while logged out, where the LOGGED_IN return is what re-fires),
	 * cleared by {@link #clear()}, {@link #stop()} and {@link #onGameState}'s teardown; read on the EDT by
	 * {@link #checkLiveness}.
	 */
	private volatile boolean placementFailed;
	/**
	 * F22: the preview was taken down on purpose while its request was kept, so nothing may put it back until the
	 * owner asks again. Set by {@link #stepAside()}, cleared by the three doors that ask ({@link #endStepAside},
	 * from {@link #request} / {@link #showNow} / {@link #repin()}, and again in {@link #fireNow}) and by
	 * {@link #clear()} / {@link #stop()} - and by nothing else, so it survives a scene load, which is the point:
	 * the bench that stepped aside for an item's own drop must not come back on the teleport that follows.
	 * Read on the EDT by {@link #checkLiveness} and {@link #returnAfterSceneLoad}.
	 */
	private volatile boolean steppedAside;
	/**
	 * F22: a {@link #stepAside()} whose objects are still standing because a picture burst is riding on them; the
	 * last burst to deliver takes them down ({@link #finishStepAside}). Written on the EDT by {@link #stepAside()}
	 * and cleared there or on the worker by the burst that finishes the job (and by {@link #fireNow} /
	 * {@link #clear()} / {@link #stop()}, whose own placement or clearing supersedes it).
	 */
	private volatile boolean clearWhenBurstsEnd;
	/** The sequence {@link #stepAside()} was asked at: a later request voids the deferred takedown. */
	private volatile long stepAsideSeq;
	/** The picture bursts in flight, so {@link #stop()} can deliver what they have once the worker is gone. */
	private final Set<Burst> bursts = ConcurrentHashMap.newKeySet();

	public PreviewService(Client client, ClientThread clientThread, BeamManager beamManager, DrawManager drawManager) {
		this.client = client;
		this.clientThread = clientThread;
		this.beamManager = beamManager;
		this.drawManager = drawManager;
		this.worker = Executors.newSingleThreadScheduledExecutor(
			new ThreadFactoryBuilder().setNameFormat("loot-and-beam-preview").setDaemon(true).build());
		this.debounce = new Timer(DEBOUNCE_MS, e -> fireNow());
		this.debounce.setRepeats(false);
		this.liveness = new Timer(LIVENESS_MS, e -> checkLiveness());
		this.liveness.setRepeats(true);
	}

	public void setSink(@Nullable Sink sink) {
		this.sink = sink;
	}

	/**
	 * Who owns the preview: asked on the EDT by the safety timeout, the scene-load return and the liveness check.
	 * The panel answers "the Build tab is the open tab and its bench has something on it". Null means nobody
	 * ever does (the timeout removes every preview, nothing is put back), which is what a service built without
	 * a panel gets.
	 */
	public void setKeepAlive(@Nullable BooleanSupplier keepAlive) {
		this.keepAlive = keepAlive == null ? () -> false : keepAlive;
	}

	/** Swap in real thumbnails (Phase 3) for the logged-out composite. Any thread. */
	public void setThumbnails(Function<StockEffect, BufferedImage> thumbnails) {
		this.thumbnails = thumbnails == null ? Thumbnails::placeholder : thumbnails;
	}

	/**
	 * EDT. Debounced: the preview re-runs {@value #DEBOUNCE_MS} ms after the last call. Null, empty, or nothing
	 * left after the verified-layer gate clears instead (the last case also says so in the status line).
	 */
	public void request(@Nullable BeamDefinition def) {
		request(Workbench.centreOnly(def));
	}

	/** EDT. The three-slot form of {@link #request(BeamDefinition)}; each slot passes the gate on its own. */
	public void request(@Nullable Workbench workbench) {
		Workbench p = gate(workbench);
		if (p != null) {
			endStepAside();
			pending = p;
			last = p;
			debounce.restart();
			liveness.restart();
		}
	}

	/** EDT. Like {@link #request(BeamDefinition)} without the debounce (the Preview buttons). */
	public void showNow(@Nullable BeamDefinition def) {
		showNow(Workbench.centreOnly(def));
	}

	/** EDT. Like {@link #request(Workbench)} without the debounce. */
	public void showNow(@Nullable Workbench workbench) {
		debounce.stop();
		Workbench p = gate(workbench);
		if (p != null) {
			endStepAside();
			pending = p;
			last = p;
			fireNow();
			liveness.restart();
		}
	}

	/**
	 * EDT. "Re-place preview": drops the pin and re-requests the current beam at once (no debounce), so the
	 * next placement picks its tiles afresh near where the player stands now and becomes the new pin. With
	 * nothing requested since the last clear there is nothing to re-place and only the pin goes.
	 *
	 * <p>This is one of the three ways a preview that STEPPED ASIDE comes back (F22): the request was kept, so
	 * the press stands it up again - on fresh tiles, which is what the button is for.
	 */
	public void repin() {
		anchor = null;
		Workbench wb = last;
		if (wb != null && !stopped) {
			endStepAside();
			debounce.stop();
			pending = wb;
			fireNow();
			liveness.restart();
		}
	}

	/**
	 * EDT. The owner has asked for the preview, so a step-aside (F22) is over from this moment - before the
	 * placement itself, so that nothing between the ask and the spawn (a liveness tick, a scene load) still reads
	 * the preview as deliberately absent, and so that a deferred takedown cannot remove what is about to stand.
	 */
	private void endStepAside() {
		steppedAside = false;
		clearWhenBurstsEnd = false;
	}

	/**
	 * Any thread (the plugin's {@code GameStateChanged} handler, on the client thread, is the caller). On
	 * LOGIN_SCREEN, HOPPING and LOADING the scene the pin was made in is going away, and the beams with it
	 * ({@code BeamManager.removeAll}, wired to the same states): the pin goes, the centre capture goes, and the
	 * sequence moves on so that every capture, burst and expiry in flight drops out - but the last request is
	 * kept, because on the LOGGED_IN that follows it is put back for an owner that still wants it
	 * ({@link #setKeepAlive}), on the EDT, with {@value #SCENE_RELOADED} on the status line. Every other state is
	 * ignored.
	 */
	public void onGameState(@Nullable GameState state) {
		if (state == GameState.LOGIN_SCREEN || state == GameState.HOPPING || state == GameState.LOADING) {
			anchor = null;
			centreLive = null;
			placementFailed = false;
			// A deferred takedown (F22) has nothing left to take down - the scene took the objects with it - and
			// the sequence below voids it anyway. The step-aside itself SURVIVES: only the owner ends it.
			clearWhenBurstsEnd = false;
			seq.incrementAndGet();
		} else if (state == GameState.LOGGED_IN && !stopped) {
			SwingUtilities.invokeLater(this::returnAfterSceneLoad);
		}
	}

	/**
	 * EDT, from {@link #onGameState} on LOGGED_IN: the scene is back. With a request kept from before the load
	 * and an owner that still wants it, fire it again - the pin is gone, so the placement picks fresh tiles - and
	 * say so. With nothing standing and nobody wanting it back (the Presets tab's one-shot, the picker's hover),
	 * the kept request is let go: its objects went with the scene and its safety timeout went with the sequence.
	 */
	private void returnAfterSceneLoad() {
		Workbench wb = last;
		if (stopped || wb == null || centreLive != null) {
			return;
		}
		if (steppedAside) {
			// F22: the bench stepped aside after a bound Save and stays aside - a teleport is not the user asking
			// for it back. The request is kept all the same, so Re-place, an edit or a return to the tab still has
			// something to stand.
			return;
		}
		if (!keepAlive.getAsBoolean()) {
			last = null;
			liveness.stop();
			return;
		}
		debounce.stop();
		pending = wb;
		fireNow();
		liveness.restart();
		statusNow(SCENE_RELOADED);
	}

	/**
	 * EDT, every {@value #LIVENESS_MS} ms while a request stands (and from the tests): while the owner wants the
	 * preview and a request is kept, put back what should be standing and is not.
	 *
	 * <p>Two cases. The last placement stood a centre ({@link #centreLive}): ask the client thread whether
	 * anything is still registered, and if nothing is - the slots were emptied behind this service - fire the
	 * request again, on the EDT under the same guards as every other re-fire, with {@value #PREVIEW_RESTORED}.
	 * A request that arrives in between makes the answer stale and it is dropped: that request spawns itself.
	 * Or the last placement stood NOTHING because of where the player was ({@link #placementFailed}, F21): fire
	 * it again straight away and let its own status say how it went.
	 */
	void checkLiveness() {
		if (stopped || last == null || !keepAlive.getAsBoolean()) {
			return;
		}
		if (steppedAside) {
			// F22: nothing is standing because this service took it down on purpose. Putting it back is the
			// owner's to ask for (an edit, Re-place, a return to the tab), never this tick's.
			return;
		}
		if (centreLive == null) {
			// F21: nothing to check on - but a placement that found no room is worth trying again, because what
			// stopped it (a wall the teleport dropped the player against, a doorway) is a place the player walks
			// out of. Anything else that stood nothing - logged out, a request with nothing in it - is left to
			// the event that ends it (the LOGGED_IN return, the next edit).
			if (placementFailed) {
				retryPlacement();
			}
			return;
		}
		long s = seq.get();
		clientThread.invoke(() -> {
			if (stopped || s != seq.get() || beamManager.hasPreview()) {
				return;
			}
			SwingUtilities.invokeLater(() -> {
				Workbench wb = last;
				if (stopped || s != seq.get() || pending != null || wb == null || !keepAlive.getAsBoolean()) {
					return;
				}
				pending = wb;
				fireNow();
				statusNow(PREVIEW_RESTORED);
			});
		});
	}

	/**
	 * EDT, from {@link #checkLiveness} (F21). Asks for the workbench that could not be placed once more, with no
	 * status of its own: the placement says {@value #NO_ROOM} again if the ground is still no better, and the
	 * ordinary "Previewing in front of you..." if it lands - which is what takes the problem line off the Build
	 * tab's status. A request already waiting for the debounce is left to run instead.
	 */
	private void retryPlacement() {
		Workbench wb = last;
		if (stopped || wb == null || pending != null) {
			return;
		}
		debounce.stop();
		pending = wb;
		fireNow();
	}

	/** The pin, or null when the next placement picks afresh. Any thread; for the tests and the dev commands. */
	@Nullable WorkbenchTiles.Anchor anchor() {
		return anchor;
	}

	/** EDT. What the owner answers right now; for the tests and the dev commands. */
	boolean keepAlive() {
		return keepAlive.getAsBoolean();
	}

	/** True while the liveness timer is ticking (a request stands); for the tests and the dev commands. */
	boolean livenessRunning() {
		return liveness.isRunning();
	}

	/**
	 * True while the preview has STEPPED ASIDE (F22): its request is kept but nothing stands, and nothing will
	 * until the owner asks. For the tests; the live signature in {@code DevCommands.state()} is
	 * {@code previewRequested} true with {@code previewLiveness} false.
	 */
	boolean steppedAside() {
		return steppedAside;
	}

	/**
	 * EDT. The request most recently asked for and not since cleared - what a scene load or the liveness check
	 * would put back; null after {@link #clear()} / {@link #stop()}. For the tests.
	 */
	@Nullable Workbench lastRequested() {
		return last;
	}

	/**
	 * EDT. The render-safe copy of each slot ({@link BuilderModel#previewCopy}; a slot with nothing enabled
	 * after the gate becomes null), or null after clearing the preview when no slot has anything to show. A
	 * workbench whose enabled layers were all gated out also gets a status line, since the builder still lists
	 * them as layers.
	 */
	@Nullable private Workbench gate(@Nullable Workbench workbench) {
		BeamDefinition left = gateSlot(workbench == null ? null : workbench.left);
		BeamDefinition centre = gateSlot(workbench == null ? null : workbench.centre);
		BeamDefinition right = gateSlot(workbench == null ? null : workbench.right);
		if (left != null || centre != null || right != null) {
			return new Workbench(left, centre, right);
		}
		pending = null;
		last = null;
		debounce.stop();
		clear();
		if (workbench != null && (hasEnabled(workbench.left) || hasEnabled(workbench.centre) || hasEnabled(workbench.right))) {
			statusNow(NOTHING_VERIFIED);
		}
		return null;
	}

	@Nullable private static BeamDefinition gateSlot(@Nullable BeamDefinition def) {
		BeamDefinition p = def == null ? null : BuilderModel.previewCopy(def);
		return p == null || p.isEmpty() ? null : p;
	}

	private static boolean hasEnabled(@Nullable BeamDefinition def) {
		return def != null && !def.isEmpty();
	}

	/** Any thread. Cancels pending work and removes the preview objects from the world; the pin stays. */
	public void clear() {
		centreLive = null;
		placementFailed = false;
		steppedAside = false;
		clearWhenBurstsEnd = false;
		seq.incrementAndGet();
		liveness.stop();
		onEdt(() -> {
			debounce.stop();
			pending = null;
			last = null;
		});
		if (!stopped) {
			clientThread.invoke(beamManager::clearPreview);
		}
	}

	/**
	 * EDT (F22). The preview STEPS ASIDE: the objects come down, but the request that stood them is KEPT and so
	 * is the pin, and nothing will put them back until the owner asks - {@link #request}, {@link #showNow} or
	 * {@link #repin()} ("Re-place"). That is the difference from {@link #clear()}, which forgets the request
	 * as well: after a clear the world is empty because nobody wants anything; after a step-aside it is empty
	 * because what the user is meant to look at now is somewhere else. The Build tab presses it when a bound Save
	 * has just set the bench on an item: the item's own drop is the thing to watch, and the bench standing beside
	 * it read as "2 beams" (live 2026-09-10).
	 *
	 * <p>The two rules that put a preview back by themselves are switched off with it, and stay off across a
	 * scene load: {@link #checkLiveness} finds nothing standing and would re-fire, and
	 * {@link #returnAfterSceneLoad} would put an owned bench back after a teleport. Both check
	 * {@link #steppedAside}. The liveness timer is stopped too, so nothing even ticks.
	 *
	 * <p>The objects go as soon as any picture burst riding on them has had its frames: a Save takes the pictures
	 * of the two halves from the standing bench ({@link #captureCentre}) and calls this straight afterwards, so
	 * taking the bench down at once would photograph bare ground (F5 drops such frames, leaving the halves without
	 * a picture). With no burst in flight the takedown is immediate; otherwise the last burst to deliver does it
	 * ({@link #finishStepAside}), and a request that arrives in the meantime voids it - that request's own
	 * placement is what stands then.
	 */
	void stepAside() {
		if (stopped) {
			return;
		}
		steppedAside = true;
		placementFailed = false;
		debounce.stop();
		pending = null;
		liveness.stop();
		stepAsideSeq = seq.get();
		// The flag first, the emptiness after: a burst delivering between the two then finds the flag set and does
		// the takedown itself, and one that delivered just before it leaves the set empty for the line below. Both
		// at once is harmless - the second {@code finishStepAside} finds the sequence already moved on.
		clearWhenBurstsEnd = true;
		if (bursts.isEmpty()) {
			finishStepAside(stepAsideSeq);
		}
	}

	/**
	 * Any thread. Takes down the objects a {@link #stepAside()} left standing for a picture burst, unless a newer
	 * request has taken the sequence on - in which case that request's placement is what is standing and this
	 * takedown is void. Moving the sequence on here is what ends the captures and the safety timeout of the
	 * placement that has just been removed.
	 */
	private void finishStepAside(long s) {
		clearWhenBurstsEnd = false;
		if (stopped || s != seq.get()) {
			return;
		}
		centreLive = null;
		seq.incrementAndGet();
		clientThread.invoke(beamManager::clearPreview);
	}

	/** Any thread, from the plugin's shutDown. Idempotent. */
	public void stop() {
		stopped = true;
		centreLive = null;
		placementFailed = false;
		steppedAside = false;
		clearWhenBurstsEnd = false;
		anchor = null;
		seq.incrementAndGet();
		liveness.stop();
		onEdt(() -> {
			debounce.stop();
			pending = null;
			last = null;
		});
		worker.shutdownNow();
		// The worker is gone, and with it every queued burst task: each burst still open delivers what it has,
		// here, so its consumer hears from it exactly once whatever the timing.
		for (Burst b : bursts) {
			b.close();
			b.deliver();
		}
		clientThread.invokeLater(beamManager::clearPreview);
	}

	// ---------------------------------------------------------------- preset pictures

	/**
	 * EDT. Grabs up to {@code frames} crops of the CENTRE slot as it stands in the world now, {@code intervalMs}
	 * apart, each squared to {@code size} px ({@link Thumbnails#square} on
	 * {@code ColorScheme.DARKER_GRAY_COLOR}). Never bumps the sequence, never clears or re-requests: the burst
	 * is a passenger on the preview that is standing. {@code onDone} runs on the preview WORKER thread exactly
	 * once with an immutable list: the frames that succeeded (partial when a later frame failed, the tile went
	 * off screen, or a newer request, {@link #clear()} or the expiry superseded the burst), or EMPTY when
	 * nothing could be captured (not logged in at draw time, no centre slot placed, the sequence already moved
	 * on, stopped, or the timeout with no frame). The only time it runs elsewhere is when the worker is
	 * already gone: a call on a stopped service answers EMPTY on the calling thread, and {@link #stop()}
	 * delivers a burst it cuts short on its own thread.
	 *
	 * <p>Frame {@code i} is asked for at {@code i * intervalMs} on the worker through
	 * {@link DrawManager#requestNextFrameListener}; the listener runs on the client thread at draw-complete,
	 * checks the sequence and {@link GameState#LOGGED_IN}, cuts the one small crop ({@link #cropSlot}) and
	 * hands it to the worker to square. A frame can silently vanish - the draw manager clears its whole
	 * listener queue when the screenshot supplier yields null - so a final worker task at
	 * {@value #CAPTURE_TIMEOUT_MS} ms delivers what arrived, and a burst that got every frame delivers as soon
	 * as the last one is squared.
	 *
	 * <p>The box is {@code tilesWide} tiles across (C17): {@link PreviewMath#TILES_ONE} (1) for a beam or an
	 * orbit that is all inner lane, {@link PreviewMath#TILES_AROUND} (3) for one whose riders circle over the
	 * neighbouring tiles, so the picture the Presets tab shows has them in it.
	 * {@link PreviewMath#previewTilesWide} is the rule the live preview crops each slot by; pass its answer
	 * here and the saved picture frames exactly what the panel framed.
	 */
	public void captureCentre(int frames, int intervalMs, int size, int tilesWide, Consumer<List<BufferedImage>> onDone) {
		captureCentre(frames, intervalMs, size, tilesWide, CAPTURE_TIMEOUT_MS, onDone);
	}

	/** {@link #captureCentre(int, int, int, int, Consumer)} with the delivery timeout as a knob (tests). */
	void captureCentre(int frames, int intervalMs, int size, int tilesWide, int timeoutMs,
		Consumer<List<BufferedImage>> onDone) {
		// Sequence, capture, sequence again: spawn() writes them the other way round (sequence, then capture), so
		// the two are a pair only when the sequence did not move between the reads - otherwise the capture could be
		// the one that stood BEFORE the spawn, read a moment before it was nulled, under the request that replaced it.
		long s = centreSeq;
		SlotCapture centre = centreLive;
		if (stopped || centre == null || s != centreSeq || s != seq.get() || frames <= 0) {
			deliverEmpty(onDone);
			return;
		}
		Burst b = new Burst(s, centre, frames, size, tilesWide, onDone);
		bursts.add(b);
		for (int i = 0; i < frames; i++) {
			if (!tryWorker(b::request, i * Math.max(0, intervalMs))) {
				b.finish();
				return;
			}
		}
		if (!tryWorker(b::finish, Math.max(0, timeoutMs))) {
			b.finish();
		}
	}

	/** EMPTY to the consumer: on the worker while there is one, else right here. */
	private void deliverEmpty(Consumer<List<BufferedImage>> onDone) {
		Runnable r = () -> {
			try {
				onDone.accept(Collections.emptyList());
			} catch (RuntimeException e) {
				log.warn("preset picture consumer failed", e);
			}
		};
		if (!tryWorker(r, 0)) {
			r.run();
		}
	}

	/**
	 * One {@link #captureCentre} burst. Frames are requested and squared on the worker, cut on the client
	 * thread, and delivered once: {@link #closed} says no more frames are taken, {@link #delivered} that the
	 * consumer has been called; both flip once, whichever thread gets there first.
	 */
	private final class Burst {
		final long s;
		final SlotCapture capture;
		final int frames;
		final int size;
		/** The box this burst crops, in tiles: what the caller asked for, not what the preview crops by. */
		final int tilesWide;
		final Consumer<List<BufferedImage>> onDone;
		/** Guarded by itself: appended on the worker, copied out by whichever thread delivers. */
		final List<BufferedImage> got = new ArrayList<>();
		final AtomicBoolean closed = new AtomicBoolean();
		final AtomicBoolean delivered = new AtomicBoolean();

		Burst(long s, SlotCapture capture, int frames, int size, int tilesWide, Consumer<List<BufferedImage>> onDone) {
			this.s = s;
			this.capture = capture;
			this.frames = frames;
			this.size = Math.max(1, size);
			this.tilesWide = Math.max(PreviewMath.TILES_ONE, tilesWide);
			this.onDone = onDone;
		}

		/** Worker. Asks for the next frame, or ends the burst early when the preview it rides on is gone. */
		void request() {
			if (closed.get()) {
				return;
			}
			if (stopped || s != seq.get()) {
				finish();
				return;
			}
			drawManager.requestNextFrameListener(this::onFrame);
		}

		/** Client thread, at draw-complete: one small crop, handed to the worker to square. */
		void onFrame(Image img) {
			if (closed.get() || stopped) {
				return;
			}
			if (s != seq.get()) {
				finish();
				return;
			}
			if (img == null || client.getGameState() != GameState.LOGGED_IN || !beamManager.hasPreview()) {
				// This frame is lost - not drawn, not logged in, or the preview this burst rides on is no longer
				// registered (a world view unloaded, the slots emptied behind the service; F5): a picture of
				// bare ground is no picture of the beam. A later frame may still land, and the timeout delivers
				// what did - EMPTY if nothing, which leaves the half with its composite.
				return;
			}
			BufferedImage crop = cropSlot(img, capture, tilesWide).crop;
			if (crop != null) {
				tryWorker(() -> add(crop), 0);
			}
		}

		/** Worker. */
		void add(BufferedImage crop) {
			if (closed.get()) {
				return;
			}
			BufferedImage frame = Thumbnails.square(crop, size, ColorScheme.DARKER_GRAY_COLOR);
			int n;
			synchronized (got) {
				got.add(frame);
				n = got.size();
			}
			if (n >= frames) {
				finish();
			}
		}

		/** No more frames are taken. */
		void close() {
			closed.set(true);
		}

		/** Any thread. Closes the burst; the first caller queues the delivery on the worker (or delivers here when it is gone). */
		void finish() {
			if (!closed.compareAndSet(false, true)) {
				return;
			}
			if (!tryWorker(this::deliver, 0)) {
				deliver();
			}
		}

		/** Worker, or {@link #stop()}'s thread once the worker is gone. Runs the consumer at most once. */
		void deliver() {
			if (!delivered.compareAndSet(false, true)) {
				return;
			}
			bursts.remove(this);
			if (clearWhenBurstsEnd && bursts.isEmpty()) {
				// F22: this burst was the last thing the stepped-aside preview was standing for.
				finishStepAside(stepAsideSeq);
			}
			List<BufferedImage> out;
			synchronized (got) {
				out = got.isEmpty() ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(got));
			}
			try {
				onDone.accept(out);
			} catch (RuntimeException e) {
				log.warn("preset picture consumer failed", e);
			}
		}
	}

	// ---------------------------------------------------------------- pipeline

	/** EDT. */
	private void fireNow() {
		Workbench wb = pending;
		pending = null;
		if (wb == null || stopped) {
			return;
		}
		// Belt and braces with the three doors that ask (request / showNow / repin): whatever brought a workbench
		// this far, the placement below is what stands from now on, and a deferred takedown must not remove it.
		endStepAside();
		long s = seq.incrementAndGet();
		clientThread.invoke(() -> spawn(s, wb));
	}

	/**
	 * Client thread. Chooses the tiles (the engine's shared rule, standing on the pin while it fits), stands
	 * the beams, pins the placement, and remembers each placed slot's tile centre, plane and crop height for
	 * the captures. Slots that got no tile fall back to their catalogue composite right away; a pinned centre
	 * the camera has turned away from keeps its beam and gets {@value #OFF_SCREEN} instead of a picture.
	 */
	private void spawn(long s, Workbench wb) {
		if (stopped || s != seq.get()) {
			return;
		}
		// Whatever stood before is being replaced: no picture burst may start on it from here on.
		centreLive = null;
		if (client.getGameState() != GameState.LOGGED_IN) {
			// Not a placement the liveness tick can retry (F21): what ends this state is logging in, and the
			// LOGGED_IN that follows puts an owned preview back by itself.
			placementFailed = false;
			beamManager.clearPreview();
			status(s, "Log in to see the live preview; showing the layer thumbnails.");
			schedule(() -> fallback(s, wb, WorkbenchTiles.Slot.values()), 0);
			return;
		}
		Player me = client.getLocalPlayer();
		WorldView wv = me == null ? null : me.getWorldView();
		LocalPoint here = me == null ? null : me.getLocalLocation();
		if (wv == null || here == null) {
			// A moment of the login sequence: the tick retries it (F21) rather than leaving the bench off.
			placementFailed = true;
			status(s, "No player position yet - try again in a moment.");
			return;
		}
		WorkbenchTiles tiles = beamManager.pickWorkbench(wb.left, wb.centre, wb.right, anchor);
		beamManager.showWorkbench(tiles, wb.left, wb.centre, wb.right);
		if (!tiles.hasCentre()) {
			// Nothing walkable and on screen near the player (a pin that still fitted would have been stood
			// on): no pin, and every slot shows its picture instead. The player walks out of such a spot, so
			// the liveness tick asks again every LIVENESS_MS until one lands (F21).
			placementFailed = true;
			anchor = null;
			status(s, NO_ROOM);
			schedule(() -> fallback(s, wb, WorkbenchTiles.Slot.values()), 0);
			return;
		}
		placementFailed = false;

		int plane = wv.getPlane();
		// The placement is the pin from here on: a reuse writes the same anchor back, a fresh pick a new one.
		anchor = new WorkbenchTiles.Anchor(WorldPoint.fromScene(wv, tiles.centre.sceneX, tiles.centre.sceneY, plane),
			wv.getId(), tiles.axisX, tiles.axisY);
		List<SlotCapture> live = new ArrayList<>(3);
		List<WorkbenchTiles.Slot> unplaced = new ArrayList<>(2);
		for (WorkbenchTiles.Slot slot : WorkbenchTiles.Slot.values()) {
			BeamDefinition def = wb.get(slot);
			if (def == null) {
				continue;
			}
			WorkbenchTiles.Tile tile = tiles.get(slot);
			if (tile == null) {
				unplaced.add(slot);
				status(s, slot, "No room for the " + side(slot) + " preview - showing its catalogue picture.");
				continue;
			}
			// The same tile centre the engine stands the beam on, so the crop is centred on the beam; the crop
			// is one tile wide, or the 3x3 when this slot has riders on the outer lane (C17).
			live.add(new SlotCapture(slot, LocalPoint.fromScene(tile.sceneX, tile.sceneY, wv), plane,
				PreviewMath.previewHeight(def), PreviewMath.previewTilesWide(def), beamManager.hasOneShotLayer(def)));
		}
		if (!unplaced.isEmpty()) {
			WorkbenchTiles.Slot[] slots = unplaced.toArray(new WorkbenchTiles.Slot[0]);
			schedule(() -> fallback(s, wb, slots), 0);
		}
		if (live.isEmpty()) {
			return;
		}
		for (SlotCapture c : live) {
			if (c.slot == WorkbenchTiles.Slot.CENTRE) {
				// Sequence first, capture second: a reader that sees the capture sees the request it belongs to.
				centreSeq = s;
				centreLive = c;
			}
		}
		status(s, tiles.centre.onScreen ? "Previewing in front of you..." : OFF_SCREEN);
		for (int i = 0; i < CAPTURE_DELAYS_MS.length; i++) {
			// A play-once slot keeps its first picture: by the later capture its layer may already have
			// switched itself off (LayerController.finishOneShot), leaving an empty tile.
			List<SlotCapture> batch = i == 0 ? live : loopingOnly(live);
			if (!batch.isEmpty()) {
				schedule(() -> requestFrame(s, batch), CAPTURE_DELAYS_MS[i]);
			}
		}
		schedule(() -> expire(s), PREVIEW_TTL_MS);
	}

	private static List<SlotCapture> loopingOnly(List<SlotCapture> all) {
		List<SlotCapture> out = new ArrayList<>(all.size());
		for (SlotCapture c : all) {
			if (!c.oneShot) {
				out.add(c);
			}
		}
		return out;
	}

	/**
	 * Worker thread, then EDT: the safety timeout for request {@code s}. Judged on the EDT so it is ordered
	 * with {@link #request} and {@link #fireNow}: a newer request has either moved {@code seq} on or is still
	 * waiting in {@code pending}, and either way this expiry is void. An OWNED preview ({@link #setKeepAlive}
	 * true: the Build tab is showing its bench) is left alone - the bench is the world, and only the tab's
	 * {@code onHidden()} or {@link #stop()} remove it; anything else is cleared with {@value #PREVIEW_EXPIRED}.
	 */
	void expire(long s) {
		SwingUtilities.invokeLater(() -> {
			if (stopped || s != seq.get() || pending != null) {
				return;
			}
			if (keepAlive.getAsBoolean()) {
				return;
			}
			clear();
			statusNow(PREVIEW_EXPIRED);
		});
	}

	/** Worker thread. One frame listener serves every slot in the batch. */
	private void requestFrame(long s, List<SlotCapture> batch) {
		if (stopped || s != seq.get()) {
			return;
		}
		drawManager.requestNextFrameListener(img -> onFrame(s, img, batch));
	}

	/** Client thread, at draw-complete: up to three small copies out of the one frame, nothing more. */
	private void onFrame(long s, Image img, List<SlotCapture> batch) {
		if (stopped || s != seq.get() || img == null) {
			return;
		}
		if (client.getGameState() != GameState.LOGGED_IN) {
			return;
		}
		List<SlotCrop> crops = new ArrayList<>(batch.size());
		for (SlotCapture c : batch) {
			Cut cut = cropSlot(img, c, c.tilesWide);
			if (cut.crop == null) {
				status(s, c.slot, cut.problem);
				continue;
			}
			crops.add(new SlotCrop(c.slot, cut.crop));
		}
		if (!crops.isEmpty()) {
			schedule(() -> publishScaled(s, crops), 0);
		}
	}

	/**
	 * Client thread, inside the frame callback. Projects the slot's tile centre at ground level and at its crop
	 * height, takes the box {@link PreviewMath#cropBox} puts round them (clamped to the frame, which may be
	 * stretched or HiDPI-scaled against the canvas), and copies that box out of the frame - a few kilobytes of
	 * pixels and nothing more, because the client is waiting on this. Shared by the preview captures
	 * ({@link #onFrame}) and the picture bursts ({@link Burst#onFrame}); everything heavier (scaling, squaring)
	 * happens on the worker afterwards.
	 *
	 * <p>{@code tilesWide} is how many tiles across the picture has to be - 1 for a beam, 3 for an orbit whose
	 * outer lane circles over the eight neighbours (C17). Above 1 the ground corners of that box are projected
	 * as well ({@link #footprint}) and the crop grows to hold them.
	 */
	private Cut cropSlot(Image img, SlotCapture c, int tilesWide) {
		int iw = img.getWidth(null);
		int ih = img.getHeight(null);
		int cw = client.getCanvasWidth();
		int ch = client.getCanvasHeight();
		net.runelite.api.Point ground = Perspective.localToCanvas(client, c.centre, c.plane, 0);
		net.runelite.api.Point top = Perspective.localToCanvas(client, c.centre, c.plane, c.height);
		if (ground == null || top == null) {
			// The pinned centre stays where it is (C7): the line names the way out. A flank just says so.
			return Cut.problem(c.slot == WorkbenchTiles.Slot.CENTRE
				? OFF_SCREEN
				: capitalise(where(c.slot)) + " is off screen - turn the camera towards it.");
		}
		Rectangle box = PreviewMath.cropBox(ground.getX(), ground.getY(), top.getX(), top.getY(), cw, ch,
			iw, ih, footprint(c, tilesWide));
		if (box == null) {
			return Cut.problem(capitalise(where(c.slot)) + " is at the edge of the screen - centre the camera on it.");
		}
		BufferedImage crop = new BufferedImage(box.width, box.height, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = crop.createGraphics();
		try {
			g.drawImage(img, 0, 0, box.width, box.height, box.x, box.y, box.x + box.width, box.y + box.height, null);
		} finally {
			g.dispose();
		}
		return Cut.of(crop);
	}

	/**
	 * Client thread, inside the frame callback. The CANVAS bounding box of the ground corners of the
	 * {@code tilesWide} x {@code tilesWide} square centred on the slot's tile - the box
	 * {@link PreviewMath#cropBox} has to hold so an outer lane's riders, standing a tile out on the eight
	 * neighbours, are in the picture. Four projections and nothing else; the corners bound the whole square
	 * because the projection maps straight lines to straight lines.
	 *
	 * @return null for one tile (there is nothing to widen to) and when no corner projects - behind the camera
	 * or off the extended scene - which leaves the one-tile box rather than no picture at all
	 */
	@Nullable private Rectangle footprint(SlotCapture c, int tilesWide) {
		int half = PreviewMath.footprintHalf(tilesWide);
		if (half <= 0) {
			return null;
		}
		int[][] corners = {{-half, -half}, {-half, half}, {half, -half}, {half, half}};
		int minX = Integer.MAX_VALUE;
		int minY = Integer.MAX_VALUE;
		int maxX = Integer.MIN_VALUE;
		int maxY = Integer.MIN_VALUE;
		for (int[] d : corners) {
			LocalPoint at = new LocalPoint(c.centre.getX() + d[0], c.centre.getY() + d[1], c.centre.getWorldView());
			net.runelite.api.Point p = Perspective.localToCanvas(client, at, c.plane, 0);
			if (p == null) {
				continue;
			}
			minX = Math.min(minX, p.getX());
			minY = Math.min(minY, p.getY());
			maxX = Math.max(maxX, p.getX());
			maxY = Math.max(maxY, p.getY());
		}
		return maxX < minX ? null : new Rectangle(minX, minY, maxX - minX, maxY - minY);
	}

	/** Worker thread. */
	private void publishScaled(long s, List<SlotCrop> crops) {
		if (stopped || s != seq.get()) {
			return;
		}
		for (SlotCrop c : crops) {
			Dimension d = PreviewMath.fit(c.crop.getWidth(), c.crop.getHeight(), imageWidth(c.slot), IMAGE_MAX_HEIGHT);
			BufferedImage scaled = new BufferedImage(d.width, d.height, BufferedImage.TYPE_INT_RGB);
			Graphics2D g = scaled.createGraphics();
			try {
				g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
				g.drawImage(c.crop, 0, 0, d.width, d.height, null);
			} finally {
				g.dispose();
			}
			image(s, c.slot, scaled);
			status(s, c.slot, "Live preview from " + where(c.slot) + ".");
		}
	}

	/** Worker thread: the catalogue composite for each of {@code slots} that has a definition. */
	private void fallback(long s, Workbench wb, WorkbenchTiles.Slot[] slots) {
		if (stopped || s != seq.get()) {
			return;
		}
		for (WorkbenchTiles.Slot slot : slots) {
			BeamDefinition def = wb.get(slot);
			if (def == null) {
				continue;
			}
			try {
				image(s, slot, Thumbnails.composite(def, thumbnails, imageWidth(slot), fallbackHeight(slot)));
			} catch (RuntimeException e) {
				log.debug("preview composite failed", e);
			}
		}
	}

	// ---------------------------------------------------------------- plumbing

	/** The width a slot's picture is scaled to. */
	public static int imageWidth(WorkbenchTiles.Slot slot) {
		return slot == WorkbenchTiles.Slot.CENTRE ? IMAGE_WIDTH : FLANK_IMAGE_WIDTH;
	}

	private static int fallbackHeight(WorkbenchTiles.Slot slot) {
		return slot == WorkbenchTiles.Slot.CENTRE ? FALLBACK_HEIGHT : FLANK_FALLBACK_HEIGHT;
	}

	/** The slot's tile, as the status lines name it. */
	private static String where(WorkbenchTiles.Slot slot) {
		switch (slot) {
			case LEFT:
				return "the left tile";
			case RIGHT:
				return "the right tile";
			case CENTRE:
			default:
				return "the tile in front of you";
		}
	}

	private static String side(WorkbenchTiles.Slot slot) {
		switch (slot) {
			case LEFT:
				return "left";
			case RIGHT:
				return "right";
			case CENTRE:
			default:
				return "centre";
		}
	}

	private static String capitalise(String s) {
		return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
	}

	private void schedule(Runnable r, int delayMs) {
		tryWorker(r, delayMs);
	}

	/** Queues {@code r} on the worker after {@code delayMs}; false when the service is stopped and the worker gone. */
	private boolean tryWorker(Runnable r, int delayMs) {
		if (stopped) {
			return false;
		}
		try {
			worker.schedule(() -> {
				try {
					r.run();
				} catch (RuntimeException e) {
					log.warn("preview stage failed", e);
				}
			}, delayMs, TimeUnit.MILLISECONDS);
			return true;
		} catch (RejectedExecutionException e) {
			// stop() raced us; nothing to do.
			return false;
		}
	}

	/** A status about the request as a whole (any thread; delivered on the EDT if still current). */
	private void status(long s, String text) {
		if (s != seq.get()) {
			return;
		}
		SwingUtilities.invokeLater(() -> {
			Sink k = sink;
			if (k != null && s == seq.get()) {
				k.onPreviewStatus(text);
			}
		});
	}

	/** A status about one slot (any thread; delivered on the EDT if still current). */
	private void status(long s, WorkbenchTiles.Slot slot, String text) {
		if (s != seq.get()) {
			return;
		}
		SwingUtilities.invokeLater(() -> {
			Sink k = sink;
			if (k != null && s == seq.get()) {
				k.onPreviewStatus(slot, text);
			}
		});
	}

	/** EDT. A status not tied to a request (the safety timeout, a gated definition): no sequence check. */
	private void statusNow(String text) {
		Sink k = sink;
		if (k != null) {
			k.onPreviewStatus(text);
		}
	}

	private void image(long s, WorkbenchTiles.Slot slot, BufferedImage image) {
		if (s != seq.get()) {
			return;
		}
		SwingUtilities.invokeLater(() -> {
			Sink k = sink;
			if (k != null && s == seq.get()) {
				k.onPreviewImage(slot, image);
			}
		});
	}

	private static void onEdt(Runnable r) {
		if (SwingUtilities.isEventDispatchThread()) {
			r.run();
		} else {
			SwingUtilities.invokeLater(r);
		}
	}
}
