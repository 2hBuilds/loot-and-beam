package com.lootandbeam;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Random;
import javax.imageio.ImageIO;
import org.junit.Test;

/** The picture helper: what it writes is a real PNG, and it reads it back unchanged. */
public class PicturesTest
{
	private static final int WIDTH = 37;
	private static final int HEIGHT = 23;

	/** Noise with every opacity in it, but no colour under full transparency: nobody sees it, and it may be lost. */
	private static BufferedImage noise()
	{
		final Random random = new Random(3);
		final BufferedImage image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
		for (int y = 0; y < HEIGHT; y++)
		{
			for (int x = 0; x < WIDTH; x++)
			{
				final int argb = random.nextInt();
				image.setRGB(x, y, argb >>> 24 == 0 ? 0 : argb);
			}
		}
		return image;
	}

	private static int[] pixels(BufferedImage image)
	{
		return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
	}

	@Test
	public void whatItWritesIsAPngWithEveryPixelInIt() throws Exception
	{
		final BufferedImage image = noise();
		final BufferedImage read = ImageIO.read(new ByteArrayInputStream(Pictures.png(image)));
		assertNotNull("Java's own reader does not know it", read);
		assertEquals(WIDTH, read.getWidth());
		assertArrayEquals(pixels(image), pixels(read));
	}

	@Test
	public void itReadsItsOwnPictureBack() throws Exception
	{
		final BufferedImage image = noise();
		final BufferedImage read = Pictures.decode(Pictures.png(image));
		assertNotNull(read);
		assertEquals(WIDTH, read.getWidth());
		assertEquals(HEIGHT, read.getHeight());
		assertArrayEquals(pixels(image), pixels(read));
	}

	@Test
	public void bytesThatAreNoPictureGiveNull() throws Exception
	{
		assertNull(Pictures.decode(new byte[0]));
		assertNull(Pictures.decode(new byte[]{1, 2, 3}));
		assertNull(Pictures.decode("<!DOCTYPE html><html><body>Not found</body></html>".getBytes(StandardCharsets.UTF_8)));
		final byte[] png = Pictures.png(noise());
		assertNull("a PNG cut off in its header", Pictures.decode(Arrays.copyOf(png, 30)));
	}
}
