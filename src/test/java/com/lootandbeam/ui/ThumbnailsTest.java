package com.lootandbeam.ui;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import com.lootandbeam.catalog.StockEffect;
import com.lootandbeam.model.BeamDefinition;
import com.lootandbeam.model.BeamLayer;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.util.ImageUtil;
import org.junit.Test;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.junit.Assume.assumeTrue;
import org.slf4j.LoggerFactory;

/**
 * {@link Thumbnails#bundled} and its neighbours (UX proposal E6). The point of these cases is the FALLBACK:
 * {@code ImageUtil.loadImageResource} throws when the PNG is not on the classpath, and none of the catalogue
 * PNGs have been captured yet, so every lookup in the shipped build takes the catch branch. A regression there
 * would take the whole Presets tab and the builder's effect grid down with it.
 */
public class ThumbnailsTest
{
	/** No effect may throw, whether or not its picture has been captured. */
	@Test
	public void bundledNeverThrowsAndNeverReturnsNull()
	{
		for (StockEffect e : StockEffect.values())
		{
			final BufferedImage img = Thumbnails.bundled(e);
			assertNotNull(e.name(), img);
			assertTrue(e.name(), img.getWidth() > 0 && img.getHeight() > 0);
		}
	}

	/** While no PNG is bundled, every effect falls back to the generated swatch at {@link Thumbnails#SIZE}. */
	@Test
	public void missingResourceFallsBackToThePlaceholder() throws IOException
	{
		for (StockEffect e : StockEffect.values())
		{
			if (hasBundledPng(e))
			{
				continue;
			}
			final BufferedImage img = Thumbnails.bundled(e);
			assertEquals(e.name(), Thumbnails.SIZE, img.getWidth());
			assertEquals(e.name(), Thumbnails.SIZE, img.getHeight());
		}
	}

	/**
	 * A PNG that is not on the classpath is answered by the classpath check, never by
	 * {@code ImageUtil.loadImageResource} - which hands the missing stream to {@code ImageIO.read}, LOGS THE
	 * FAILURE AT WARN and rethrows. Until the lab session captures the pictures that was one warning per
	 * effect on every client start.
	 *
	 * <p>The first half of the test drives {@code loadImageResource} at the very same path to show that the
	 * appender does see that warning; the second half shows {@link Thumbnails#load} produces none.
	 */
	@Test
	public void aMissingPngIsAnsweredWithoutReachingImageUtil() throws IOException
	{
		StockEffect missing = null;
		for (StockEffect e : StockEffect.values())
		{
			if (!hasBundledPng(e))
			{
				missing = e;
				break;
			}
		}
		assumeTrue("every effect ships a PNG now - nothing to fall back from", missing != null);
		final org.slf4j.Logger slf4j = LoggerFactory.getLogger(ImageUtil.class);
		assumeTrue("logback is not the binding here, so its warnings cannot be captured",
			slf4j instanceof ch.qos.logback.classic.Logger);

		final ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger) slf4j;
		final List<ILoggingEvent> events = new ArrayList<>();
		final AppenderBase<ILoggingEvent> capture = new AppenderBase<ILoggingEvent>()
		{
			@Override
			protected void append(ILoggingEvent event)
			{
				events.add(event);
			}
		};
		capture.setName("thumbnails-test");
		capture.start();
		final Level before = logger.getLevel();
		logger.setLevel(Level.ALL);
		logger.addAppender(capture);
		try
		{
			final String path = Thumbnails.RESOURCE_DIR + missing.name() + ".png";
			try
			{
				ImageUtil.loadImageResource(StockEffect.class, path);
				fail("loadImageResource is supposed to reject a resource that is not there");
			}
			catch (IllegalArgumentException expected)
			{
				// The point of the guard: this call logged before it threw.
			}
			assertEquals("the appender must see ImageUtil's own warning, or the check below proves nothing",
				1, events.size());
			events.clear();

			final BufferedImage img = Thumbnails.load(missing);
			assertEquals(Thumbnails.SIZE, img.getWidth());
			assertEquals(Thumbnails.SIZE, img.getHeight());
			assertTrue("a missing PNG must not reach ImageUtil, and so must log nothing: " + events,
				events.isEmpty());
		}
		finally
		{
			logger.detachAppender(capture);
			capture.stop();
			logger.setLevel(before);
		}
	}

	// ---------------------------------------------------------------- the animation strips

	/**
	 * A strip is one PNG holding a row of square frames, and {@link Thumbnails#strip} hands them back in order:
	 * as many as the sheet is wide, each as big as it is tall. The builder's grid plays them under the mouse, so
	 * a frame of the wrong size would be drawn stretched over the cell's picture.
	 */
	@Test
	public void aBundledStripIsSlicedIntoItsFrames() throws IOException
	{
		StockEffect striped = null;
		for (StockEffect e : StockEffect.values())
		{
			if (hasBundledStrip(e))
			{
				striped = e;
				break;
			}
		}
		assumeTrue("no strip is bundled yet - nothing to slice", striped != null);

		final BufferedImage sheet = ImageUtil.loadImageResource(StockEffect.class,
			Thumbnails.RESOURCE_DIR + striped.name() + Thumbnails.STRIP_SUFFIX);
		final List<BufferedImage> frames = Thumbnails.strip(striped);
		assertEquals(striped.name() + ": one frame per square of the sheet",
			sheet.getWidth() / Thumbnails.STRIP_FRAME, frames.size());
		assertTrue(striped.name() + ": a strip with no frames is not a strip", frames.size() > 1);
		for (BufferedImage frame : frames)
		{
			assertEquals(Thumbnails.STRIP_FRAME, frame.getWidth());
			assertEquals(Thumbnails.STRIP_FRAME, frame.getHeight());
		}
	}

	/** Every strip that ships is the shape the grid expects; a broken one would be caught here, not in game. */
	@Test
	public void everyBundledStripIsAFullRowOfSquareFrames() throws IOException
	{
		for (StockEffect e : StockEffect.values())
		{
			if (!hasBundledStrip(e))
			{
				continue;
			}
			final List<BufferedImage> frames = Thumbnails.strip(e);
			assertFalse(e.name() + " ships a strip that produced no frames", frames.isEmpty());
			assertEquals(e.name() + ": frames are " + Thumbnails.STRIP_FRAME + " px square",
				Thumbnails.STRIP_FRAME, frames.get(0).getWidth());
			assertEquals(e.name(), Thumbnails.STRIP_FRAME, frames.get(0).getHeight());
		}
	}

	/** An effect with no strip keeps its still picture: an empty list, never null and never a throw. */
	@Test
	public void anEffectWithoutAStripAnswersWithNothing() throws IOException
	{
		for (StockEffect e : StockEffect.values())
		{
			final List<BufferedImage> frames = Thumbnails.strip(e);
			assertNotNull(e.name(), frames);
			if (!hasBundledStrip(e))
			{
				assertTrue(e.name() + " ships no strip, so it must have no frames", frames.isEmpty());
			}
		}
		assertTrue("and no effect at all is no frames either", Thumbnails.strip(null).isEmpty());
	}

	/** The frames are cut once and kept: the grid asks for them on every timer tick. */
	@Test
	public void stripsAreCachedPerEffect()
	{
		assertSame(Thumbnails.strip(StockEffect.CLASSIC), Thumbnails.strip(StockEffect.CLASSIC));
	}

	@Test
	public void bundledIsCachedPerEffect()
	{
		final BufferedImage first = Thumbnails.bundled(StockEffect.CLASSIC);
		assertSame(first, Thumbnails.bundled(StockEffect.CLASSIC));
	}

	@Test
	public void nullEffectStillGivesAPicture()
	{
		assertNotNull(Thumbnails.bundled(null));
		assertNotNull(Thumbnails.small(null));
	}

	@Test
	public void smallIsTheLayerRowSizeAndCached()
	{
		final BufferedImage small = Thumbnails.small(StockEffect.MODERN);
		assertEquals(Thumbnails.SIZE, small.getWidth());
		assertEquals(Thumbnails.SIZE, small.getHeight());
		assertSame(small, Thumbnails.small(StockEffect.MODERN));
	}

	@Test
	public void placeholderIsDrawnAtTheRequestedSize()
	{
		final BufferedImage grid = Thumbnails.placeholder(StockEffect.CLASSIC, 64);
		assertEquals(64, grid.getWidth());
		assertEquals(64, grid.getHeight());
		assertEquals(Thumbnails.SIZE, Thumbnails.placeholder(StockEffect.CLASSIC).getWidth());
	}

	@Test
	public void resizeKeepsAnImageThatIsAlreadyTheRightSize()
	{
		final BufferedImage src = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
		assertSame(src, Thumbnails.resize(src, 32));
		assertEquals(64, Thumbnails.resize(src, 64).getWidth());
	}

	/** The composite is what the workbench draws when the world cannot show a slot; it must never be blank. */
	@Test
	public void compositeRendersAtTheRequestedBox()
	{
		final BeamDefinition def = BeamDefinition.newCustom("test");
		def.layers.add(new BeamLayer(StockEffect.CLASSIC.name()));
		final BufferedImage img = Thumbnails.composite(def, Thumbnails::bundled, 102, 80);
		assertEquals(102, img.getWidth());
		assertEquals(80, img.getHeight());
	}

	/** {@code Ui.dim} marks a catalogue picture as an approximation; it must darken, not blank. */
	@Test
	public void dimDarkensWithoutErasing()
	{
		final BufferedImage src = new BufferedImage(4, 4, BufferedImage.TYPE_INT_ARGB);
		for (int y = 0; y < 4; y++)
		{
			for (int x = 0; x < 4; x++)
			{
				src.setRGB(x, y, 0xFF808080);
			}
		}
		final Color dimmed = new Color(Ui.dim(src, 0.35f).getRGB(1, 1), true);
		assertTrue(dimmed.getRed() < 0x80);
		assertTrue(dimmed.getRed() > 0);
		assertEquals(255, dimmed.getAlpha());
	}

	// ---------------------------------------------------------------- the preset pictures: slice / sheet / square

	private static final int RED = 0xFFFF0000;
	private static final int GREEN = 0xFF00FF00;
	private static final int BLUE = 0xFF0000FF;

	private static BufferedImage solid(int w, int h, int argb)
	{
		final BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
		for (int y = 0; y < h; y++)
		{
			for (int x = 0; x < w; x++)
			{
				img.setRGB(x, y, argb);
			}
		}
		return img;
	}

	/** A row of {@code size}-px squares in the given colours, plus {@code extra} columns of a fourth colour on the right. */
	private static BufferedImage row(int size, int extra, int... colours)
	{
		final BufferedImage sheet = new BufferedImage(size * colours.length + extra, size, BufferedImage.TYPE_INT_ARGB);
		for (int y = 0; y < size; y++)
		{
			for (int x = 0; x < sheet.getWidth(); x++)
			{
				final int i = x / size;
				sheet.setRGB(x, y, i < colours.length ? colours[i] : 0xFFFFFFFF);
			}
		}
		return sheet;
	}

	private static int[] pixels(BufferedImage img)
	{
		return img.getRGB(0, 0, img.getWidth(), img.getHeight(), null, 0, img.getWidth());
	}

	/**
	 * A strip is a row of squares as big as it is tall, and {@link Thumbnails#slice} cuts exactly those: three
	 * whole frames here, and the 20 columns left over on the right are not a fourth frame.
	 */
	@Test
	public void sliceCutsARowOfSquaresAndDropsATrailingPartialFrame()
	{
		final List<BufferedImage> frames = Thumbnails.slice(row(64, 20, RED, GREEN, BLUE));
		assertEquals(3, frames.size());
		final int[] want = {RED, GREEN, BLUE};
		for (int i = 0; i < 3; i++)
		{
			final BufferedImage f = frames.get(i);
			assertEquals(64, f.getWidth());
			assertEquals(64, f.getHeight());
			assertEquals("frame " + i + " is its own square of the sheet", want[i], f.getRGB(32, 32));
			assertEquals("...to its last column", want[i], f.getRGB(63, 0));
			assertEquals(BufferedImage.TYPE_INT_ARGB, f.getType());
		}
		try
		{
			frames.add(null);
			fail("the frames are immutable");
		}
		catch (UnsupportedOperationException expected)
		{
			// expected
		}
	}

	/** Anything that is not a row - nothing, or a picture taller than it is wide - has no frames, and does not throw. */
	@Test
	public void sliceOfSomethingThatIsNotARowIsEmpty()
	{
		assertTrue(Thumbnails.slice(null).isEmpty());
		assertTrue("narrower than it is tall: not even one frame", Thumbnails.slice(solid(32, 64, RED)).isEmpty());
		assertEquals("exactly one square is one frame", 1, Thumbnails.slice(solid(64, 64, RED)).size());
	}

	/**
	 * {@link Thumbnails#sheet} is the inverse of {@link Thumbnails#slice}: one row, every frame at the first
	 * frame's size (the small green one is scaled up to it), so slicing the sheet gives the frames back.
	 */
	@Test
	public void sheetIsOneRowAtTheFirstFramesSizeAndSliceCutsItBack()
	{
		final BufferedImage sheet = Thumbnails.sheet(Arrays.asList(solid(64, 64, RED), solid(32, 32, GREEN), solid(64, 64, BLUE)));
		assertEquals(192, sheet.getWidth());
		assertEquals(64, sheet.getHeight());
		assertEquals(BufferedImage.TYPE_INT_ARGB, sheet.getType());
		final List<BufferedImage> back = Thumbnails.slice(sheet);
		assertEquals(3, back.size());
		assertEquals(RED, back.get(0).getRGB(32, 32));
		assertEquals("the 32-px frame was drawn at 64", GREEN, back.get(1).getRGB(2, 61));
		assertEquals(GREEN, back.get(1).getRGB(61, 2));
		assertEquals(BLUE, back.get(2).getRGB(32, 32));
	}

	@Test
	public void sheetOfNothingIsRefused()
	{
		try
		{
			Thumbnails.sheet(Collections.emptyList());
			fail("a strip with no frames is not a strip");
		}
		catch (IllegalArgumentException expected)
		{
			// expected
		}
		try
		{
			Thumbnails.sheet(null);
			fail("nor is no list at all");
		}
		catch (IllegalArgumentException expected)
		{
			// expected
		}
	}

	/**
	 * A tall picture (a crop of a beam) fits the square by its height, minus the margin under it, and sits in
	 * the middle: rows 62 and 63 are the margin, row 0 is picture, and the columns either side are background.
	 * 30 x 90 into 64: 62 tall, 21 wide (30 x 62 / 90 = 20.7), so columns 21 .. 41.
	 */
	@Test
	public void squareFitsATallPictureByItsHeightCentredAndStandingOnTheMargin()
	{
		final BufferedImage sq = Thumbnails.square(solid(30, 90, RED), 64, Color.BLACK);
		assertEquals(64, sq.getWidth());
		assertEquals(64, sq.getHeight());
		final int black = Color.BLACK.getRGB();
		assertEquals("the margin under the picture", black, sq.getRGB(32, 63));
		assertEquals(black, sq.getRGB(32, 62));
		assertTrue("the picture stands on the margin", red(sq.getRGB(32, 61)) > 0);
		assertEquals(RED, sq.getRGB(32, 60));
		assertTrue("and reaches the top: nothing is clipped to make the margin", red(sq.getRGB(32, 0)) > 0);
		assertEquals(RED, sq.getRGB(32, 1));
		assertEquals("centred: background to the left", black, sq.getRGB(20, 30));
		assertTrue(red(sq.getRGB(21, 30)) > 0);
		assertEquals(RED, sq.getRGB(22, 30));
		assertEquals(RED, sq.getRGB(40, 30));
		assertTrue(red(sq.getRGB(41, 30)) > 0);
		assertEquals("...and to the right", black, sq.getRGB(42, 30));
	}

	/** A wide picture fits by its width instead, still standing on the margin: 120 x 30 into 64 is 64 x 16 at rows 46 .. 61. */
	@Test
	public void squareFitsAWidePictureByItsWidth()
	{
		final BufferedImage sq = Thumbnails.square(solid(120, 30, RED), 64, Color.BLACK);
		final int black = Color.BLACK.getRGB();
		assertTrue(red(sq.getRGB(0, 50)) > 0);
		assertEquals(RED, sq.getRGB(1, 50));
		assertEquals(RED, sq.getRGB(62, 50));
		assertTrue(red(sq.getRGB(63, 50)) > 0);
		assertTrue(red(sq.getRGB(32, 46)) > 0);
		assertEquals(RED, sq.getRGB(32, 47));
		assertEquals(RED, sq.getRGB(32, 60));
		assertTrue(red(sq.getRGB(32, 61)) > 0);
		assertEquals(black, sq.getRGB(32, 45));
		assertEquals(black, sq.getRGB(32, 62));
		assertEquals(black, sq.getRGB(32, 0));
	}

	private static int red(int argb)
	{
		return (argb >> 16) & 0xff;
	}

	/** No background given means the sidebar's dark grey, the colour the preset cards sit on. */
	@Test
	public void squareDefaultsToTheSidebarBackground()
	{
		final BufferedImage sq = Thumbnails.square(solid(10, 10, RED), 32, null);
		assertEquals(ColorScheme.DARKER_GRAY_COLOR.getRGB(), sq.getRGB(0, 31));
		assertEquals(32, sq.getWidth());
	}

	/** What the store keeps: squared frames, one sheet, and the frames back out of it pixel for pixel. */
	@Test
	public void squaredFramesSurviveTheSheetAndBack()
	{
		final List<BufferedImage> frames = Arrays.asList(
			Thumbnails.square(solid(30, 90, RED), Thumbnails.STRIP_FRAME, Color.BLACK),
			Thumbnails.square(solid(120, 30, GREEN), Thumbnails.STRIP_FRAME, Color.BLACK));
		final List<BufferedImage> back = Thumbnails.slice(Thumbnails.sheet(frames));
		assertEquals(2, back.size());
		for (int i = 0; i < 2; i++)
		{
			assertEquals(Thumbnails.STRIP_FRAME, back.get(i).getWidth());
			assertEquals(Thumbnails.STRIP_FRAME, back.get(i).getHeight());
			assertArrayEquals("frame " + i, pixels(frames.get(i)), pixels(back.get(i)));
		}
	}

	private static boolean hasBundledPng(StockEffect e) throws IOException
	{
		try (InputStream in = StockEffect.class.getResourceAsStream(Thumbnails.RESOURCE_DIR + e.name() + ".png"))
		{
			return in != null;
		}
	}

	private static boolean hasBundledStrip(StockEffect e) throws IOException
	{
		try (InputStream in = StockEffect.class.getResourceAsStream(
			Thumbnails.RESOURCE_DIR + e.name() + Thumbnails.STRIP_SUFFIX))
		{
			return in != null;
		}
	}
}
