package com.lootandbeam;

import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.MediaTracker;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import java.util.zip.DeflaterOutputStream;
import javax.annotation.Nullable;
import javax.swing.ImageIcon;

/** Picture bytes in and out, without ImageIO: its reader registry is not thread-safe and can take the client down. */
public final class Pictures {
	private static final long PNG_SIGNATURE = 0x89504E470D0A1A0AL;

	private Pictures() {
	}

	/** Any thread: a PNG, GIF (its first frame) or JPEG as an ARGB image, or null for bytes that are none of them. */
	@Nullable public static BufferedImage decode(byte[] bytes) {
		if (bytes.length == 0) {
			return null;
		}
		ImageIcon icon = new ImageIcon(bytes);
		if (icon.getImageLoadStatus() != MediaTracker.COMPLETE || icon.getIconWidth() <= 0 || icon.getIconHeight() <= 0) {
			return null;
		}
		BufferedImage image = new BufferedImage(icon.getIconWidth(), icon.getIconHeight(), BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = image.createGraphics();
		// copied, not blended: blending shifts the colour of a see-through pixel a little each time
		g.setComposite(AlphaComposite.Src);
		g.drawImage(icon.getImage(), 0, 0, null);
		g.dispose();
		icon.getImage().flush();
		return image;
	}

	/** The image as the bytes of a PNG file: 8-bit RGBA, no filter. */
	public static byte[] png(BufferedImage image) throws IOException {
		int width = image.getWidth();
		int height = image.getHeight();
		ByteArrayOutputStream pixels = new ByteArrayOutputStream();
		try (DataOutputStream out = new DataOutputStream(new DeflaterOutputStream(pixels))) {
			int[] row = new int[width];
			for (int y = 0; y < height; y++) {
				image.getRGB(0, y, width, 1, row, 0, width);
				out.writeByte(0);
				for (int argb : row) {
					out.writeInt(Integer.rotateLeft(argb, 8));
				}
			}
		}
		ByteArrayOutputStream header = new ByteArrayOutputStream();
		DataOutputStream size = new DataOutputStream(header);
		size.writeInt(width);
		size.writeInt(height);
		size.write(new byte[]{8, 6, 0, 0, 0});

		ByteArrayOutputStream file = new ByteArrayOutputStream();
		DataOutputStream out = new DataOutputStream(file);
		out.writeLong(PNG_SIGNATURE);
		chunk(out, "IHDR", header.toByteArray());
		chunk(out, "IDAT", pixels.toByteArray());
		chunk(out, "IEND", new byte[0]);
		return file.toByteArray();
	}

	private static void chunk(DataOutputStream out, String name, byte[] data) throws IOException {
		byte[] type = name.getBytes(StandardCharsets.US_ASCII);
		CRC32 crc = new CRC32();
		crc.update(type);
		crc.update(data);
		out.writeInt(data.length);
		out.write(type);
		out.write(data);
		out.writeInt((int) crc.getValue());
	}
}
