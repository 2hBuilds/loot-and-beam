package com.lootandbeam.ui;

import com.lootandbeam.store.BeamStore;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link PresetPictures}: one disk read per (preset, size) - hits and misses alike - until the store changes,
 * because the Presets tab rebuilds its cards on every store change and the store is asked on the EDT.
 */
public class PresetPicturesTest
{
	private final BeamStore store = mock(BeamStore.class);
	private final PresetPictures pictures = new PresetPictures(store);

	private static BufferedImage img(int w, int h)
	{
		return new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
	}

	@Test
	public void aStillIsReadOnceAndResizedToTheSizeAsked()
	{
		when(store.loadPicture("a")).thenReturn(img(64, 64));
		final BufferedImage at64 = pictures.still("a", 64);
		assertNotNull(at64);
		assertEquals(64, at64.getWidth());
		assertSame("cached: the same picture again, not another read", at64, pictures.still("a", 64));
		verify(store, times(1)).loadPicture("a");

		final BufferedImage at16 = pictures.still("a", 16);
		assertNotNull(at16);
		assertEquals("another size is another entry", 16, at16.getWidth());
		assertEquals(16, at16.getHeight());
		assertSame(at16, pictures.still("a", 16));
		verify(store, times(2)).loadPicture("a");
	}

	@Test
	public void aMissIsCachedToo()
	{
		when(store.loadPicture("none")).thenReturn(null);
		assertNull(pictures.still("none", 64));
		assertNull(pictures.still("none", 64));
		verify(store, times(1)).loadPicture("none");
		assertTrue(pictures.strip("none", 64).isEmpty());
		assertTrue(pictures.strip("none", 64).isEmpty());
		verify(store, times(1)).loadPictureStrip("none");
	}

	@Test
	public void aStripIsSlicedResizedAndCached()
	{
		when(store.loadPictureStrip("s")).thenReturn(img(192, 64)); // three 64-px frames
		final List<BufferedImage> frames = pictures.strip("s", 32);
		assertEquals(3, frames.size());
		for (BufferedImage f : frames)
		{
			assertEquals(32, f.getWidth());
			assertEquals(32, f.getHeight());
		}
		assertSame("cached: the same list again", frames, pictures.strip("s", 32));
		verify(store, times(1)).loadPictureStrip("s");
		try
		{
			frames.add(null);
			throw new AssertionError("the frames are immutable");
		}
		catch (UnsupportedOperationException expected)
		{
			// expected
		}
	}

	/** A sheet that is not a row of squares is nothing to play: EMPTY, and cached as such. */
	@Test
	public void aStripThatIsNotARowIsEmpty()
	{
		when(store.loadPictureStrip("tall")).thenReturn(img(64, 128));
		assertTrue(pictures.strip("tall", 64).isEmpty());
		assertTrue(pictures.strip("tall", 64).isEmpty());
		verify(store, times(1)).loadPictureStrip("tall");
	}

	@Test
	public void invalidateForgetsOnePresetOrEverything()
	{
		when(store.loadPicture("a")).thenReturn(img(64, 64));
		when(store.loadPicture("b")).thenReturn(img(64, 64));
		when(store.loadPictureStrip("a")).thenReturn(img(128, 64));
		pictures.still("a", 64);
		pictures.still("a", 32);
		pictures.strip("a", 64);
		pictures.still("b", 64);

		verify(store, times(2)).loadPicture("a"); // one read per size
		verify(store, times(1)).loadPictureStrip("a");
		verify(store, times(1)).loadPicture("b");

		pictures.invalidate("a");
		pictures.still("a", 64);
		pictures.still("a", 32);
		pictures.strip("a", 64);
		pictures.still("b", 64);
		verify(store, times(4)).loadPicture("a"); // both sizes read again
		verify(store, times(2)).loadPictureStrip("a");
		verify(store, times(1)).loadPicture("b"); // untouched

		pictures.invalidate(null);
		pictures.still("a", 64);
		pictures.still("b", 64);
		verify(store, times(5)).loadPicture("a");
		verify(store, times(2)).loadPicture("b");
	}

	@Test
	public void noIdIsNoPicture()
	{
		assertNull(pictures.still(null, 64));
		assertTrue(pictures.strip(null, 64).isEmpty());
		verify(store, never()).loadPicture(null);
		verify(store, never()).loadPictureStrip(null);
	}

	// ---------------------------------------------------------------- orbits: the "orbit:" key (C9, G1)

	/**
	 * An orbit's pictures are read under the store's own key, {@code "orbit:" + id} - so a beam and an orbit
	 * that happen to share an id keep their own pictures - and are cached and forgotten by that key alone.
	 */
	@Test
	public void anOrbitIsReadUnderItsOwnKeyAndNeverTheBeamsWithTheSameId()
	{
		final String id = "shared-id";
		final String key = BeamStore.orbitPictureKey(id);
		assertEquals("orbit:shared-id", key);
		when(store.loadPicture(id)).thenReturn(img(64, 64));
		when(store.loadPicture(key)).thenReturn(img(32, 32));
		when(store.loadPictureStrip(key)).thenReturn(img(128, 64));

		final BufferedImage orbit = pictures.still(PresetPictures.orbitKey(id), 48);
		assertNotNull(orbit);
		assertEquals(48, orbit.getWidth());
		assertSame("cached like any other key", orbit, pictures.still(PresetPictures.orbitKey(id), 48));
		verify(store, times(1)).loadPicture(key);
		verify(store, never()).loadPicture(id);

		assertEquals(2, pictures.strip(PresetPictures.orbitKey(id), 32).size());
		verify(store, times(1)).loadPictureStrip(key);
		assertNull("no id, no key, no read", pictures.still(PresetPictures.orbitKey(null), 48));
		assertTrue(pictures.strip(PresetPictures.orbitKey(""), 48).isEmpty());
		verify(store, never()).loadPicture(null);
		verify(store, never()).loadPicture("orbit:");

		// The beam of the same id is a separate entry, read separately.
		assertNotNull(pictures.still(id, 48));
		verify(store, times(1)).loadPicture(id);
	}

	/** Forgetting one orbit leaves every other picture cached. */
	@Test
	public void invalidatingAnOrbitKeyForgetsThatOrbitOnly()
	{
		when(store.loadPicture(BeamStore.orbitPictureKey("a"))).thenReturn(img(64, 64));
		when(store.loadPicture("a")).thenReturn(img(64, 64));
		pictures.still(PresetPictures.orbitKey("a"), 64);
		pictures.still("a", 64);

		pictures.still(PresetPictures.orbitKey("a"), 64);
		pictures.still("a", 64);
		verify(store, times(1)).loadPicture(BeamStore.orbitPictureKey("a"));
		verify(store, times(1)).loadPicture("a");

		pictures.invalidate(PresetPictures.orbitKey("a"));
		pictures.still(PresetPictures.orbitKey("a"), 64);
		pictures.still("a", 64);
		verify(store, times(2)).loadPicture(BeamStore.orbitPictureKey("a"));
		verify(store, times(1)).loadPicture("a"); // the beam's picture was not touched
	}

	/**
	 * The write side: the LAST frame of a burst is the still, the whole burst is the strip, and an orbit's go
	 * under the orbit key. Nothing at all is written for a burst that came back empty.
	 */
	@Test
	public void aBurstIsWrittenAsTheLastFrameAndTheSheetUnderTheRightKey()
	{
		final BufferedImage first = img(64, 64);
		final BufferedImage last = img(64, 64);
		final List<BufferedImage> frames = Arrays.asList(first, last);

		PresetPictures.save(store, "beam-1", frames);
		final ArgumentCaptor<BufferedImage> strip = ArgumentCaptor.forClass(BufferedImage.class);
		verify(store).savePictures(eq("beam-1"), same(last), strip.capture());
		assertEquals("every frame in a row", 128, strip.getValue().getWidth());
		assertEquals(64, strip.getValue().getHeight());

		PresetPictures.saveOrbit(store, "orb-1", frames);
		verify(store).savePictures(eq(BeamStore.orbitPictureKey("orb-1")), same(last), any(BufferedImage.class));

		PresetPictures.save(store, "beam-1", Collections.emptyList());
		PresetPictures.save(store, "beam-1", null);
		PresetPictures.save(store, null, frames);
		PresetPictures.saveOrbit(store, null, frames);
		PresetPictures.saveOrbit(store, "orb-2", Collections.emptyList());
		verify(store, times(2)).savePictures(any(), any(), any());
	}
}
