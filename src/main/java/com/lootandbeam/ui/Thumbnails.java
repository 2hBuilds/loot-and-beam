package com.lootandbeam.ui;

import com.lootandbeam.catalog.StockEffect;
import com.lootandbeam.model.BeamDefinition;
import com.lootandbeam.model.BeamLayer;
import com.lootandbeam.model.EffectKind;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import javax.annotation.Nullable;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.util.ImageUtil;

/**
 * Catalogue thumbnails. {@link #bundled} is the shipped picture for an effect - a PNG captured in the Effect
 * Lab and bundled as a resource ({@value #RESOURCE_DIR}{@code <EFFECT_NAME>.png}, resolved beside
 * {@link StockEffect}); until the lab session runs, none of those files exist and every lookup falls back to
 * {@link #placeholder}, a generated swatch (kind colour, initial letter). Every tab takes the provider as a
 * {@code Function<StockEffect, BufferedImage>}, which {@code LootAndBeamPanel} installs as
 * {@code Thumbnails::bundled} in its constructor. {@link #composite} is the picture the panel shows when the world
 * cannot: the layers' thumbnails tinted with their colour 1 and stacked the way the layers are.
 *
 * <p>{@link #strip} is the moving picture: the same capture as a ROW of frames
 * ({@value #RESOURCE_DIR}{@code <EFFECT_NAME>-strip.png}, {@value #STRIP_FRAME} px square each), which the
 * builder's effect grid plays under the mouse. An effect that ships no strip answers with an empty list and
 * keeps its still.
 *
 * <p>{@link #slice}, {@link #sheet} and {@link #square} are the pure strip and picture operations the saved
 * presets share with the catalogue: {@code PreviewService.captureCentre} squares the frames of a burst, the
 * store keeps them as one {@code sheet}, and {@code PresetPictures} slices it back. The per-effect caches
 * above are for the catalogue only; a preset's pictures live under {@code BeamStore.picturesDir()}.
 *
 * <p>Pure image code, safe on any thread; the caches are {@link ConcurrentHashMap}s and every entry is
 * built by a pure function of the effect, so a race only ever computes the same image twice.
 */
public final class Thumbnails {
	public static final int SIZE = 32;
	/**
	 * One frame of an animation strip, px: the strips are a row of squares this wide and this tall. Also the
	 * size of a saved preset's pictures (its still and the frames of its strip).
	 */
	public static final int STRIP_FRAME = 64;
	/** Where the bundled PNGs live, relative to {@link StockEffect}'s package. */
	static final String RESOURCE_DIR = "thumbs/";
	/** Suffix of a strip resource: {@code <EFFECT_NAME>-strip.png} beside {@code <EFFECT_NAME>.png}. */
	static final String STRIP_SUFFIX = "-strip.png";

	/** Bundled PNG (or the placeholder standing in for a missing one) per effect. */
	private static final Map<StockEffect, BufferedImage> BUNDLED = new ConcurrentHashMap<>();
	/** {@link #SIZE}-px variants of the above, for the layer rows. */
	private static final Map<StockEffect, BufferedImage> SMALL = new ConcurrentHashMap<>();
	/** Frames of each effect's animation strip; an EMPTY list for an effect that ships none. */
	private static final Map<StockEffect, List<BufferedImage>> STRIPS = new ConcurrentHashMap<>();

	private Thumbnails() {
	}

	/**
	 * The shipped picture for an effect: {@value #RESOURCE_DIR}{@code <NAME>.png} from the classpath, cached
	 * per effect, or {@link #placeholder} when the file is not there. A missing PNG is the normal case until
	 * the lab session runs, so {@link #read} asks the classpath itself and answers null for a file that is
	 * not there, rather than letting {@code ImageUtil.loadImageResource} answer with a WARN line and an
	 * exception.
	 */
	public static BufferedImage bundled(@Nullable StockEffect effect) {
		if (effect == null) {
			return placeholder(null);
		}
		return BUNDLED.computeIfAbsent(effect, Thumbnails::load);
	}

	/** {@link #bundled} scaled to {@link #SIZE} for the builder's layer rows. Cached per effect. */
	public static BufferedImage small(@Nullable StockEffect effect) {
		if (effect == null) {
			return placeholder(null);
		}
		return SMALL.computeIfAbsent(effect, e -> resize(bundled(e), SIZE));
	}

	/**
	 * One bundled PNG, or null when it is not there or will not decode. The classpath is asked first because
	 * {@code ImageUtil.loadImageResource} logs a WARN for a missing file, and a missing picture is not an error.
	 */
	@Nullable private static BufferedImage read(String path) {
		try (InputStream in = StockEffect.class.getResourceAsStream(path)) {
			return in == null ? null : ImageUtil.loadImageResource(StockEffect.class, path);
		} catch (IOException | RuntimeException e) {
			return null;
		}
	}

	/**
	 * One effect's PNG, or the swatch. Package-private so {@code ThumbnailsTest} can exercise the miss without
	 * the {@link #BUNDLED} cache answering first.
	 */
	static BufferedImage load(StockEffect effect) {
		BufferedImage img = read(RESOURCE_DIR + effect.name() + ".png");
		return img == null ? placeholder(effect) : img;
	}

	/**
	 * The frames of an effect's animation strip, in order, cached per effect. The resource is one PNG holding a
	 * row of squares ({@value #RESOURCE_DIR}{@code <NAME>-strip.png}, height = one frame, width = frames x that),
	 * captured in the Effect Lab; the builder's grid plays them under the mouse.
	 *
	 * @return an immutable list of square frames, EMPTY when the effect ships no strip (which is the normal case
	 * for everything the lab has not captured yet) or when the file is there but will not decode
	 */
	public static List<BufferedImage> strip(@Nullable StockEffect effect) {
		if (effect == null) {
			return Collections.emptyList();
		}
		return STRIPS.computeIfAbsent(effect, Thumbnails::loadStrip);
	}

	/**
	 * One effect's strip, sliced into frames. Package-private so {@code ThumbnailsTest} can exercise a miss
	 * without the {@link #STRIPS} cache answering first; a missing sheet, and one that is there but will not
	 * decode (a truncated capture), both slice to nothing and the cell keeps its still.
	 */
	static List<BufferedImage> loadStrip(StockEffect effect) {
		return slice(read(RESOURCE_DIR + effect.name() + STRIP_SUFFIX));
	}

	/**
	 * The frames of a strip sheet, in order: a strip is one ROW of squares, each as wide as the sheet is tall,
	 * so the frame size is the height and the count is the width divided by it; a trailing partial frame is
	 * dropped. Pure and thread-safe. A sheet that is not a row - null, no height, narrower than it is tall -
	 * gives an EMPTY list, which is what every caller shows a still for.
	 *
	 * @return an immutable list of ARGB copies, each {@code height x height}; empty when the sheet is not a row
	 */
	public static List<BufferedImage> slice(@Nullable BufferedImage sheet) {
		if (sheet == null || sheet.getHeight() <= 0 || sheet.getWidth() < sheet.getHeight()) {
			return Collections.emptyList();
		}
		// The frame is as tall as the sheet and as wide as it is tall; a trailing partial frame is dropped.
		int size = sheet.getHeight();
		int count = sheet.getWidth() / size;
		List<BufferedImage> frames = new ArrayList<>(count);
		for (int i = 0; i < count; i++) {
			// Copied rather than getSubimage'd: every consumer decorates the frame (tick badge, dim), and a copy
			// in a known colour model keeps that independent of whatever the PNG decoded to.
			BufferedImage frame = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
			Graphics2D g = frame.createGraphics();
			try {
				g.drawImage(sheet, -i * size, 0, null);
			} finally {
				g.dispose();
			}
			frames.add(frame);
		}
		return Collections.unmodifiableList(frames);
	}

	/**
	 * The inverse of {@link #slice}: one row holding every frame, each drawn at the FIRST frame's size (a frame
	 * of another size is scaled to it, bilinear), ARGB. Pure. This is the {@code <base>-strip.png} the store
	 * keeps for a saved preset ({@code BeamStore.savePictures}); pass squares - {@link #square} makes them -
	 * or {@link #slice} will not cut the row back into the same frames.
	 *
	 * @throws IllegalArgumentException when there is no frame at all: a strip with nothing in it is not a strip
	 */
	public static BufferedImage sheet(List<BufferedImage> frames) {
		if (frames == null || frames.isEmpty()) {
			throw new IllegalArgumentException("a strip needs at least one frame");
		}
		BufferedImage first = frames.get(0);
		int w = Math.max(1, first.getWidth());
		int h = Math.max(1, first.getHeight());
		BufferedImage out = new BufferedImage(w * frames.size(), h, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = out.createGraphics();
		try {
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			for (int i = 0; i < frames.size(); i++) {
				BufferedImage f = frames.get(i);
				if (f != null) {
					g.drawImage(f, i * w, 0, w, h, null);
				}
			}
		} finally {
			g.dispose();
		}
		return out;
	}

	/** Pixels between the bottom of a {@link #square}d picture and the bottom edge of its square. */
	public static final int SQUARE_MARGIN = 2;

	/**
	 * {@code src} as a {@code size x size} picture: scaled to fit (bilinear, aspect kept), centred horizontally
	 * and standing on the bottom edge with {@link #SQUARE_MARGIN} px under it, on {@code background}. Pure.
	 * The preset pictures are made of these: a crop of the world is taller than it is wide and the effect stands
	 * on its tile at the bottom of it, so bottom alignment puts the tile on the same line in every frame and
	 * the strip plays without a bounce. The height it fits is {@code size - SQUARE_MARGIN}, so nothing is ever
	 * clipped off the top to make the margin.
	 */
	public static BufferedImage square(BufferedImage src, int size, @Nullable Color background) {
		int s = Math.max(1, size);
		java.awt.Dimension d = PreviewMath.fit(src.getWidth(), src.getHeight(), s, Math.max(1, s - SQUARE_MARGIN));
		BufferedImage out = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = out.createGraphics();
		try {
			g.setColor(background == null ? ColorScheme.DARKER_GRAY_COLOR : background);
			g.fillRect(0, 0, s, s);
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			int x = (s - d.width) / 2;
			int y = Math.max(0, s - SQUARE_MARGIN - d.height);
			g.drawImage(src, x, y, d.width, d.height, null);
		} finally {
			g.dispose();
		}
		return out;
	}

	/** A square copy at {@code size} px, or the same image when it is already that size. */
	public static BufferedImage resize(BufferedImage src, int size) {
		if (src.getWidth() == size && src.getHeight() == size) {
			return src;
		}
		return ImageUtil.resizeImage(src, size, size);
	}

	/** The default provider: a generated swatch at {@link #SIZE}, never null. */
	public static BufferedImage placeholder(@Nullable StockEffect effect) {
		return placeholder(effect, SIZE);
	}

	/** {@link #placeholder} at any size, so the builder's 64-px grid cells are drawn, not upscaled. */
	public static BufferedImage placeholder(@Nullable StockEffect effect, int size) {
		int s = Math.max(8, size);
		BufferedImage img = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		try {
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
			Color base = kindColor(effect == null ? null : effect.getKind());
			g.setPaint(new GradientPaint(0, 0, base.brighter(), 0, s, base.darker()));
			g.fillRoundRect(0, 0, s, s, 6, 6);
			g.setColor(ColorScheme.BORDER_COLOR);
			g.drawRoundRect(0, 0, s - 1, s - 1, 6, 6);

			String initial = effect == null || effect.getDisplayName().isEmpty()
				? "?" : effect.getDisplayName().substring(0, 1).toUpperCase();
			g.setFont(FontManager.getRunescapeBoldFont().deriveFont(Font.BOLD, Math.max(10f, s / 2f)));
			FontMetrics fm = g.getFontMetrics();
			int x = (s - fm.stringWidth(initial)) / 2;
			int y = (s - fm.getHeight()) / 2 + fm.getAscent();
			g.setColor(new Color(0, 0, 0, 120));
			g.drawString(initial, x + 1, y + 1);
			g.setColor(Color.WHITE);
			g.drawString(initial, x, y);
		} finally {
			g.dispose();
		}
		return img;
	}

	public static Color kindColor(@Nullable EffectKind kind) {
		if (kind == null) {
			return ColorScheme.MEDIUM_GRAY_COLOR;
		}
		switch (kind) {
			case BEAM:
				return new Color(70, 140, 220);
			case SPELL:
				return new Color(150, 80, 200);
			case CREATURE:
				return new Color(90, 160, 80);
			case SCENERY:
				return new Color(170, 120, 60);
			case ITEM:
			default:
				return new Color(200, 160, 40);
		}
	}

	/** Multiplies every pixel's RGB by the colour, keeping alpha - a cheap "tint with colour 1". */
	public static BufferedImage tint(BufferedImage src, @Nullable Color colour) {
		if (colour == null) {
			return src;
		}
		int w = src.getWidth();
		int h = src.getHeight();
		BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
		float r = colour.getRed() / 255f;
		float gr = colour.getGreen() / 255f;
		float b = colour.getBlue() / 255f;
		for (int y = 0; y < h; y++) {
			for (int x = 0; x < w; x++) {
				int argb = src.getRGB(x, y);
				int a = (argb >>> 24) & 0xff;
				// Lift the source towards grey first so a dark swatch still shows the chosen hue.
				int sr = 96 + ((argb >> 16) & 0xff) * 160 / 255;
				int sg = 96 + ((argb >> 8) & 0xff) * 160 / 255;
				int sb = 96 + (argb & 0xff) * 160 / 255;
				int nr = Math.min(255, Math.round(sr * r));
				int ng = Math.min(255, Math.round(sg * gr));
				int nb = Math.min(255, Math.round(sb * b));
				out.setRGB(x, y, (a << 24) | (nr << 16) | (ng << 8) | nb);
			}
		}
		return out;
	}

	/**
	 * The logged-out preview: each enabled layer's thumbnail, tinted with its colour 1, scaled by its scale
	 * percent and lifted by its height offset, drawn bottom layer first on a dark background.
	 */
	public static BufferedImage composite(@Nullable BeamDefinition def, Function<StockEffect, BufferedImage> thumbs,
		int width, int height) {
		BufferedImage out = new BufferedImage(Math.max(1, width), Math.max(1, height), BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = out.createGraphics();
		try {
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
			g.setColor(ColorScheme.DARKER_GRAY_COLOR);
			g.fillRect(0, 0, width, height);
			// A ground line so the height offsets read as "above the tile".
			int ground = height - 14;
			g.setColor(ColorScheme.MEDIUM_GRAY_COLOR);
			g.drawLine(width / 4, ground, width * 3 / 4, ground);

			int drawn = 0;
			if (def != null && def.layers != null) {
				for (BeamLayer l : def.layers) {
					if (l == null || !l.enabled) {
						continue;
					}
					StockEffect e = StockEffect.byName(l.effect);
					if (e == null) {
						continue;
					}
					BufferedImage t = thumbs.apply(e);
					if (t == null) {
						t = placeholder(e);
					}
					t = tint(t, Ui.parseHex(l.color1));
					double scale = Math.max(25, Math.min(300, l.scalePct)) / 100.0;
					int size = (int) Math.round(Math.min(width, height) * 0.5 * scale);
					int lift = Math.max(-height / 4, Math.min(height, l.heightOffset / 6));
					int x = (width - size) / 2 + (drawn % 2 == 0 ? -drawn : drawn) * 3;
					int y = ground - size - lift;
					g.drawImage(t, x, y, size, size, null);
					drawn++;
				}
			}
			if (drawn == 0) {
				g.setFont(FontManager.getRunescapeSmallFont());
				g.setColor(ColorScheme.LIGHT_GRAY_COLOR);
				String msg = "No enabled layers";
				FontMetrics fm = g.getFontMetrics();
				g.drawString(msg, (width - fm.stringWidth(msg)) / 2, height / 2);
			}
		} finally {
			g.dispose();
		}
		return out;
	}
}
