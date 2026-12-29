package com.lootandbeam.effects;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import com.lootandbeam.model.BeamLayer;
import net.runelite.api.JagexColor;
import org.junit.Test;

/** Colour parsing, the array recolour helpers and the scale / translate / alpha / orientation / start arithmetic. */
public class LayerBuilderMathTest
{
	// ---------------------------------------------------------------- colour parsing

	@Test
	public void parsesHexWithOrWithoutHashAndWhitespace()
	{
		assertEquals(0xFF8800, LayerBuilder.parseRgb("FF8800"));
		assertEquals(0xFF8800, LayerBuilder.parseRgb("#ff8800"));
		assertEquals(0xFF8800, LayerBuilder.parseRgb("  #FF8800 "));
		assertEquals(0x000000, LayerBuilder.parseRgb("000000"));
	}

	@Test
	public void rejectsBadColours()
	{
		for (String bad : new String[]{null, "", "FFF", "#FFFFFFF", "GG0000", "0x1234"})
		{
			try
			{
				LayerBuilder.parseRgb(bad);
				fail("expected rejection of '" + bad + "'");
			}
			catch (IllegalArgumentException expected)
			{
				// ok
			}
		}
	}

	@Test
	public void hslGoesThroughTheApiQuantiserAtBrightnessOne()
	{
		assertEquals(JagexColor.rgbToHSL(0xFF0000, 1.0d), LayerBuilder.toHsl("FF0000"));
		assertEquals(JagexColor.rgbToHSL(0x3366CC, 1.0d), LayerBuilder.toHsl("#3366cc"));
		final short red = LayerBuilder.toHsl("FF0000");
		assertEquals("pure red sits at hue 0", 0, JagexColor.unpackHue(red));
		assertEquals("pure red is fully saturated", JagexColor.SATURATION_MAX, JagexColor.unpackSaturation(red));
		assertTrue(JagexColor.unpackLuminance(red) > 0);
	}

	// ---------------------------------------------------------------- recolour helpers

	@Test
	public void keepLuminanceRewritesHueAndSaturationOnly()
	{
		final short[] faces = {JagexColor.packHSL(10, 3, 20), JagexColor.packHSL(40, 7, 100), JagexColor.packHSL(0, 0, 60)};
		final short target = JagexColor.packHSL(33, 5, 77);
		assertEquals(3, LayerBuilder.recolorKeepLuminance(faces, null, target));
		for (int i = 0; i < faces.length; i++)
		{
			assertEquals(33, JagexColor.unpackHue(faces[i]));
			assertEquals(5, JagexColor.unpackSaturation(faces[i]));
		}
		assertEquals(20, JagexColor.unpackLuminance(faces[0]));
		assertEquals(100, JagexColor.unpackLuminance(faces[1]));
		assertEquals(60, JagexColor.unpackLuminance(faces[2]));
	}

	@Test
	public void keepLuminanceSkipsTexturedFaces()
	{
		final short[] faces = {JagexColor.packHSL(10, 3, 20), JagexColor.packHSL(10, 3, 20)};
		final short[] textures = {-1, 5};
		final short before1 = faces[1];
		assertEquals(1, LayerBuilder.recolorKeepLuminance(faces, textures, JagexColor.packHSL(33, 5, 77)));
		assertEquals(33, JagexColor.unpackHue(faces[0]));
		assertEquals("a textured face never reads its colour short, so it is left alone", before1, faces[1]);
	}

	@Test
	public void groupRecolourMatchesTheSnapshotNotTheCurrentColours()
	{
		final short a = 8128;
		final short b = 7104;
		final short[] faces = {a, b, a, 5};
		final short[] palette = faces.clone();
		final short primary = 1000;
		final short secondary = 2000;
		assertEquals(2, LayerBuilder.recolorGroups(palette, faces, new short[]{a}, primary));
		// Second group lists the colour the first group just wrote: with snapshot matching it must NOT hit them.
		assertEquals(1, LayerBuilder.recolorGroups(palette, faces, new short[]{b, primary}, secondary));
		assertArrayEquals(new short[]{primary, secondary, primary, 5}, faces);
	}

	@Test
	public void hideGroupsWritesTheHideMarkerOnlyOnMatchingFaces()
	{
		final short[] palette = {1, 2, 3, 2};
		final byte[] alpha = {100, 100, 100, 100};
		assertEquals(2, LayerBuilder.hideGroups(palette, alpha, new short[]{2}));
		assertArrayEquals(new byte[]{100, (byte) 254, 100, (byte) 254}, alpha);
		assertEquals(0, LayerBuilder.hideGroups(palette, alpha, new short[0]));
	}

	// ---------------------------------------------------------------- scale / alpha / radius / orientation

	@Test
	public void scaleAxisMultipliesSourceRecipeAndPercent()
	{
		assertEquals(128, LayerBuilder.scaleAxis(128, 128, 100));
		assertEquals(256, LayerBuilder.scaleAxis(128, 128, 200));
		assertEquals("an NPC widthScale of 256 at 50% is unchanged size", 128, LayerBuilder.scaleAxis(256, 128, 50));
		assertEquals("recipe base scale 64 halves the source", 64, LayerBuilder.scaleAxis(128, 64, 100));
		assertEquals(6, LayerBuilder.scaleAxis(128, 128, 5));
		assertEquals("no int overflow at the clamps", 65536 * 10, LayerBuilder.scaleAxis(65535 + 1, 128, 1000));
	}

	@Test
	public void effectiveAlphaPrefersTheLayerAndClampsToGradedRange()
	{
		assertEquals(-1, LayerBuilder.effectiveAlpha(-1, -1));
		assertEquals(130, LayerBuilder.effectiveAlpha(-1, 130));
		assertEquals(40, LayerBuilder.effectiveAlpha(40, 130));
		assertEquals("253+ are hide markers, never a graded alpha", 252, LayerBuilder.effectiveAlpha(255, -1));
		assertEquals(0, LayerBuilder.effectiveAlpha(0, 130));
	}

	@Test
	public void recipeTranslateScalesWithTheUserPercent()
	{
		assertEquals("100% is the recipe value, as Deluxe applies it", 32, LayerBuilder.scaledTranslate(32, 100));
		assertEquals(64, LayerBuilder.scaledTranslate(32, 200));
		assertEquals(-35, LayerBuilder.scaledTranslate(-70, 50));
		assertEquals(27, LayerBuilder.scaledTranslate(18, 150));
		assertEquals(0, LayerBuilder.scaledTranslate(0, 1000));
		assertEquals("truncates toward zero on either side", -23, LayerBuilder.scaledTranslate(-70, 33));
		assertEquals(23, LayerBuilder.scaledTranslate(70, 33));
		assertEquals("no int overflow at the clamps", 40960, LayerBuilder.scaledTranslate(4096, 1000));
	}

	/**
	 * T4: an animation's vertical translate is absolute, so a shrunken layer sinks into the floor by the part
	 * of the dip its own height no longer covers. 16 units of dip at 10% scale is 16 * (128 - 12) / 128 = 14.
	 */
	@Test
	public void groundLiftCompensatesADippingAnimationOnlyWhereTheLayerIsSmaller()
	{
		assertEquals("the user's 10% dragon", 14, LayerBuilder.groundLift(16, 128, 10));
		assertEquals("full size needs no lift at all", 0, LayerBuilder.groundLift(16, 128, 100));
		assertEquals(8, LayerBuilder.groundLift(16, 128, 50));
		assertEquals("nearly all of it at the smallest scale the model allows", 15, LayerBuilder.groundLift(16, 128, 5));
		assertEquals("a recipe that already halves the mesh is half-sized at 100%", 8,
			LayerBuilder.groundLift(16, 64, 100));
		assertEquals("and full size for it is 200%", 0, LayerBuilder.groundLift(16, 64, 200));
	}

	@Test
	public void groundLiftIsZeroWithoutADipAndNeverPushesALargeLayerDown()
	{
		assertEquals("no measured dip: nothing moves, at any scale", 0, LayerBuilder.groundLift(0, 128, 10));
		assertEquals(0, LayerBuilder.groundLift(0, 128, 1000));
		assertEquals("scaled up, its own height covers the dip", 0, LayerBuilder.groundLift(16, 128, 150));
		assertEquals(0, LayerBuilder.groundLift(16, 128, 1000));
		assertEquals("no int overflow at the clamps", 0, LayerBuilder.groundLift(4096, 128, 1000));
		assertTrue("a big dip on a tiny layer is still bounded by the dip",
			LayerBuilder.groundLift(4096, 128, 5) <= 4096);
	}

	@Test
	public void startPercentAddsRecipeAndLayerAndWraps()
	{
		assertEquals(0, LayerBuilder.startPercent(0, 0));
		assertEquals("recipe alone", 30, LayerBuilder.startPercent(30, 0));
		assertEquals("layer alone", 25, LayerBuilder.startPercent(0, 25));
		assertEquals("they add", 55, LayerBuilder.startPercent(30, 25));
		assertEquals("and wrap", 10, LayerBuilder.startPercent(40, 70));
		assertEquals(0, LayerBuilder.startPercent(99, 1));
		assertEquals("100 minus the recipe value reaches the raw start", 0, LayerBuilder.startPercent(30, 70));
		assertEquals("never negative", 90, LayerBuilder.startPercent(-10, 0));
	}
}
