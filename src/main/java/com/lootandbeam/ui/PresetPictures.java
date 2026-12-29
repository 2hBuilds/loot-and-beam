package com.lootandbeam.ui;

import com.lootandbeam.store.BeamStore;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import javax.annotation.Nullable;

/**
 * The saved beams' and orbits' pictures as the Presets tab and the beam picker draw them: the still
 * ({@code <base>.png}) and the frames of the strip ({@code <base>-strip.png}) that {@link BeamStore} keeps
 * under its pictures directory, read once per (key, size) and kept until the store changes. The panel calls
 * {@link #invalidate(String) invalidate(null)} in {@code onStoreChanged} before the tabs refresh, and the store
 * fires its listeners after every {@code savePictures}, so a freshly captured picture is on the next refresh.
 * Misses are cached as well: a preset saved before its capture ran, or whose capture found nothing, has no
 * picture, and a tab that rebuilds its cards on every store change must not go to the disk for it each time.
 *
 * <p>The KEY is the store's (C9, addendum G1): a beam's is its bare id, an orbit's is
 * {@link BeamStore#orbitPictureKey}, {@code "orbit:" + id}. The two libraries may hand out the same id and
 * their pictures still never collide. {@link #orbitKey} takes an orbit ID and puts the prefix on;
 * {@link #still}, {@link #strip} and {@link #invalidate} take a key, so a caller holding one already
 * (a picker row, a card) passes it straight through. The write side is
 * here too — {@link #save} and {@link #saveOrbit}, the one place a picture burst is turned into the two files
 * — because that is where the key is decided.
 *
 * <p>The reads are EDT only, and so unlocked: synchronous {@code ImageIO} on files of a few kilobytes
 * ({@link BeamStore#loadPicture}, {@link BeamStore#loadPictureStrip}), and the resizes are
 * {@link Thumbnails#resize}, which hands back the same image when it is already the size asked for. The two
 * static writers touch no cache and are any-thread: they are called from the preview worker, where
 * {@code PreviewService.captureCentre} delivers a burst.
 */
final class PresetPictures {
	/** One key at one size. */
	private static final class Key {
		final String key;
		final int size;

		Key(String key, int size) {
			this.key = key;
			this.size = size;
		}

		@Override public boolean equals(Object o) {
			if (!(o instanceof Key)) {
				return false;
			}
			Key k = (Key) o;
			return size == k.size && key.equals(k.key);
		}

		@Override public int hashCode() {
			return Objects.hash(key, size);
		}
	}

	private final BeamStore store;
	/** Value null = looked, nothing there. */
	private final Map<Key, BufferedImage> stills = new HashMap<>();
	/** Value EMPTY = looked, nothing there. */
	private final Map<Key, List<BufferedImage>> strips = new HashMap<>();

	PresetPictures(BeamStore store) {
		this.store = store;
	}

	/** EDT. The still under this picture key at {@code size} px, or null when there is none (cached either way). */
	@Nullable BufferedImage still(@Nullable String key, int size) {
		if (key == null) {
			return null;
		}
		Key k = new Key(key, size);
		if (stills.containsKey(k)) {
			return stills.get(k);
		}
		BufferedImage raw = store.loadPicture(key);
		BufferedImage out = raw == null ? null : Thumbnails.resize(raw, size);
		stills.put(k, out);
		return out;
	}

	/**
	 * EDT. The frames of the strip under this picture key at {@code size} px, in order (immutable), or EMPTY
	 * when there is none or the sheet is not a row of squares ({@link Thumbnails#slice}). Cached either way.
	 */
	List<BufferedImage> strip(@Nullable String key, int size) {
		if (key == null) {
			return Collections.emptyList();
		}
		Key k = new Key(key, size);
		List<BufferedImage> hit = strips.get(k);
		if (hit != null) {
			return hit;
		}
		List<BufferedImage> src = Thumbnails.slice(store.loadPictureStrip(key));
		List<BufferedImage> out;
		if (src.isEmpty()) {
			out = Collections.emptyList();
		} else {
			List<BufferedImage> scaled = new ArrayList<>(src.size());
			for (BufferedImage f : src) {
				scaled.add(Thumbnails.resize(f, size));
			}
			out = Collections.unmodifiableList(scaled);
		}
		strips.put(k, out);
		return out;
	}

	/** EDT. Forgets one key's pictures at every size, or everything when {@code key} is null. */
	void invalidate(@Nullable String key) {
		if (key == null) {
			stills.clear();
			strips.clear();
			return;
		}
		stills.keySet().removeIf(k -> k.key.equals(key));
		strips.keySet().removeIf(k -> k.key.equals(key));
	}

	// ---------------------------------------------------------------- orbits (the "orbit:" key)

	/** The store's picture key of an orbit, or null when there is no id to make one from. */
	@Nullable static String orbitKey(@Nullable String orbitId) {
		return orbitId == null || orbitId.isEmpty() ? null : BeamStore.orbitPictureKey(orbitId);
	}

	// ---------------------------------------------------------------- the write side

	/**
	 * Any thread. Writes the pictures of a capture burst under {@code key}: the LAST frame as the still (the
	 * effect has had the whole burst to get going by then) and every frame as the strip
	 * ({@link Thumbnails#sheet}). The store queues both on its own IO thread and fires its listeners after, so
	 * the panel invalidates this cache and the new picture is on the next refresh. An empty burst - logged
	 * out, off screen, superseded - writes nothing at all, and the beam or orbit keeps showing a composite of
	 * its layers.
	 *
	 * @param key the picture key: a beam's id, or {@link BeamStore#orbitPictureKey} of an orbit
	 */
	static void save(BeamStore store, @Nullable String key, @Nullable List<BufferedImage> frames) {
		if (store == null || key == null || key.isEmpty() || frames == null || frames.isEmpty()) {
			return;
		}
		store.savePictures(key, frames.get(frames.size() - 1), Thumbnails.sheet(frames));
	}

	/** Any thread. {@link #save} under an ORBIT id's key. */
	static void saveOrbit(BeamStore store, @Nullable String orbitId, @Nullable List<BufferedImage> frames) {
		save(store, orbitKey(orbitId), frames);
	}
}
