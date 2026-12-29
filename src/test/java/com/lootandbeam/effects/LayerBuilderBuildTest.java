package com.lootandbeam.effects;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyShort;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.lootandbeam.model.BeamLayer;
import com.lootandbeam.model.EffectRecipe;
import net.runelite.api.IndexDataBase;
import net.runelite.api.ItemComposition;
import net.runelite.api.JagexColor;
import net.runelite.api.ModelData;
import net.runelite.api.NPCComposition;
import org.junit.Test;
import org.mockito.InOrder;

/**
 * The build pipeline end to end against a mocked ModelData: clone-before-mutate, the order of the colour
 * steps, hide-after-alpha, scale/translate only when needed (the recipe translate scaled with the layer, the
 * height not), the start-offset sum, the lighting arguments, and each source walk.
 */
public class LayerBuilderBuildTest
{
	private static final short A = 8128;
	private static final short B = 7104;
	private static final short C = 5056;
	private static final short D = 4019;

	private final MockScene scene = new MockScene();

	@Test
	public void modelPipelineAppliesEveryStepInOrder()
	{
		final short[] faces = {A, A, B, C, D};
		final ModelData md = MockScene.modelData(faces);
		when(scene.client.loadModelData(1)).thenReturn(md);

		final EffectRecipe recipe = EffectRecipe.model(1)
			.animation(9260)
			.primaryGroups(A)
			.secondaryGroups(B)
			.hidden(D)
			.light(10, 20)
			.transparency(130)
			.build();
		final BeamLayer layer = new BeamLayer("X");
		layer.color1 = "FF0000";
		layer.color2 = "0000FF";
		layer.scalePct = 200;
		layer.heightOffset = 64;
		layer.faceOffset = 50;

		final BuiltLayer built = LayerBuilder.build(scene.client, scene.itemManager, recipe, layer, -1);
		assertNotNull(built);

		final short red = LayerBuilder.toHsl("FF0000");
		final short blue = LayerBuilder.toHsl("0000FF");
		assertArrayEquals("A->colour1 and B->colour2; C and the hidden D untouched",
			new short[]{red, red, blue, C, D}, faces);
		final byte[] alpha = md.getFaceTransparencies();
		assertArrayEquals("recipe alpha 130 everywhere, hide marker 254 wins on the hidden group",
			new byte[]{(byte) 130, (byte) 130, (byte) 130, (byte) 130, (byte) 254}, alpha);

		verify(md).cloneColors();
		verify(md).cloneTransparencies(true);
		verify(md).cloneVertices();
		verify(md).scale(256, 256, 256);
		verify(md).translate(0, -64, 0);
		verify(md).light(10 + ModelData.DEFAULT_AMBIENT, 20 + ModelData.DEFAULT_CONTRAST,
			ModelData.DEFAULT_X, ModelData.DEFAULT_Y, ModelData.DEFAULT_Z);

		assertEquals(50, built.orientation);
		assertEquals(9260, built.animationId);
	}

	@Test
	public void untouchedLayerClonesOnlyColours()
	{
		final ModelData md = MockScene.modelData(new short[]{A, B});
		when(scene.client.loadModelData(1)).thenReturn(md);
		final BuiltLayer built = LayerBuilder.build(scene.client, scene.itemManager, EffectRecipe.model(1).build(),
			new BeamLayer("X"), -1);
		assertNotNull(built);
		verify(md).cloneColors();
		verify(md, never()).cloneVertices();
		verify(md, never()).cloneTransparencies(anyBoolean());
		verify(md, never()).cloneTextures();
		verify(md, never()).recolor(anyShort(), anyShort());
		verify(md, never()).scale(anyInt(), anyInt(), anyInt());
		verify(md, never()).translate(anyInt(), anyInt(), anyInt());
		verify(md).light(ModelData.DEFAULT_AMBIENT, ModelData.DEFAULT_CONTRAST,
			ModelData.DEFAULT_X, ModelData.DEFAULT_Y, ModelData.DEFAULT_Z);
		assertEquals(0, built.orientation);
		assertEquals(-1, built.animationId);
	}

	@Test
	public void emptyPrimaryGroupsMeansKeepLuminanceOverEveryUntexturedFace()
	{
		final short[] faces = {JagexColor.packHSL(10, 3, 20), JagexColor.packHSL(40, 7, 100)};
		final ModelData md = MockScene.modelData(faces);
		when(scene.client.loadModelData(1)).thenReturn(md);
		final BeamLayer layer = new BeamLayer("X");
		layer.color1 = "00FF00";
		assertNotNull(LayerBuilder.build(scene.client, scene.itemManager, EffectRecipe.model(1).build(), layer, -1));
		final short green = LayerBuilder.toHsl("00FF00");
		for (int i = 0; i < faces.length; i++)
		{
			assertEquals(JagexColor.unpackHue(green), JagexColor.unpackHue(faces[i]));
			assertEquals(JagexColor.unpackSaturation(green), JagexColor.unpackSaturation(faces[i]));
		}
		assertEquals(20, JagexColor.unpackLuminance(faces[0]));
		assertEquals(100, JagexColor.unpackLuminance(faces[1]));
	}

	@Test
	public void secondaryColourNeedsASecondaryGroup()
	{
		final short[] faces = {A, B};
		final ModelData md = MockScene.modelData(faces);
		when(scene.client.loadModelData(1)).thenReturn(md);
		final BeamLayer layer = new BeamLayer("X");
		layer.color2 = "0000FF";
		assertNotNull(LayerBuilder.build(scene.client, scene.itemManager,
			EffectRecipe.model(1).primaryGroups(A).build(), layer, -1));
		assertArrayEquals(new short[]{A, B}, faces);
	}

	@Test
	public void layerAlphaOverridesTheRecipeDefault()
	{
		final ModelData md = MockScene.modelData(new short[]{A, B});
		when(scene.client.loadModelData(1)).thenReturn(md);
		final BeamLayer layer = new BeamLayer("X");
		layer.alpha = 40;
		assertNotNull(LayerBuilder.build(scene.client, scene.itemManager,
			EffectRecipe.model(1).transparency(130).build(), layer, -1));
		assertArrayEquals(new byte[]{40, 40}, md.getFaceTransparencies());
	}

	@Test
	public void streamingModelReturnsNull()
	{
		when(scene.client.loadModelData(1)).thenReturn(null);
		assertNull(LayerBuilder.build(scene.client, scene.itemManager, EffectRecipe.model(1).build(), new BeamLayer("X"), -1));
	}

	@Test
	public void multiModelRecipeMergesOnceEveryPartIsLoaded()
	{
		final ModelData p1 = MockScene.modelData(new short[]{A});
		final ModelData p2 = MockScene.modelData(new short[]{B});
		final ModelData merged = MockScene.modelData(new short[]{A, B});
		when(scene.client.loadModelData(1)).thenReturn(p1);
		when(scene.client.loadModelData(2)).thenReturn(null);
		when(scene.client.mergeModels(any(ModelData[].class), eq(2))).thenReturn(merged);
		final EffectRecipe recipe = EffectRecipe.model(1, 2).build();
		assertNull("one part still streaming", LayerBuilder.build(scene.client, scene.itemManager, recipe, new BeamLayer("X"), -1));
		when(scene.client.loadModelData(2)).thenReturn(p2);
		final BuiltLayer built = LayerBuilder.build(scene.client, scene.itemManager, recipe, new BeamLayer("X"), -1);
		assertNotNull(built);
		verify(merged).cloneColors();
		verify(merged).light(anyInt(), anyInt(), anyInt(), anyInt(), anyInt());
	}

	@Test
	public void npcWalkUsesItsModelsColoursScaleAndFootprint()
	{
		final NPCComposition npc = mock(NPCComposition.class);
		when(npc.getConfigs()).thenReturn(null);
		when(npc.getModels()).thenReturn(new int[]{5, 6});
		when(npc.getColorToReplace()).thenReturn(new short[]{A});
		when(npc.getColorToReplaceWith()).thenReturn(new short[]{C});
		when(npc.getWidthScale()).thenReturn(256);
		when(npc.getHeightScale()).thenReturn(128);
		when(npc.getSize()).thenReturn(3);
		when(scene.client.getNpcDefinition(42)).thenReturn(npc);
		final ModelData p1 = MockScene.modelData(new short[]{A});
		final ModelData p2 = MockScene.modelData(new short[]{B});
		final short[] mergedFaces = {A, B};
		final ModelData merged = MockScene.modelData(mergedFaces);
		when(scene.client.loadModelData(5)).thenReturn(p1);
		when(scene.client.loadModelData(6)).thenReturn(p2);
		when(scene.client.mergeModels(any(ModelData[].class), eq(2))).thenReturn(merged);

		final BuiltLayer built = LayerBuilder.build(scene.client, scene.itemManager,
			EffectRecipe.npc(42).build(), new BeamLayer("X"), -1);
		assertNotNull(built);
		assertArrayEquals("the NPC's own recolours are applied", new short[]{C, B}, mergedFaces);
		verify(merged).scale(256, 128, 256);
		verify(npc, never()).transform();
	}

	@Test
	public void npcWithConfigsIsTransformedFirst()
	{
		final NPCComposition base = mock(NPCComposition.class);
		final NPCComposition real = mock(NPCComposition.class);
		when(base.getConfigs()).thenReturn(new int[]{1, 2});
		when(base.transform()).thenReturn(real);
		when(real.getModels()).thenReturn(new int[]{5});
		when(real.getWidthScale()).thenReturn(128);
		when(real.getHeightScale()).thenReturn(128);
		when(real.getSize()).thenReturn(1);
		when(scene.client.getNpcDefinition(42)).thenReturn(base);
		scene.stubModel(5, A);
		final BuiltLayer built = LayerBuilder.build(scene.client, scene.itemManager,
			EffectRecipe.npc(42).build(), new BeamLayer("X"), -1);
		assertNotNull(built);
		verify(base, never()).getModels();
	}

	@Test
	public void unbuildableSourcesThrowInsteadOfRetryingForever()
	{
		when(scene.client.getNpcDefinition(99)).thenReturn(null);
		expectIllegalArgument(EffectRecipe.npc(99).build(), -1);

		final NPCComposition noModels = mock(NPCComposition.class);
		when(noModels.getModels()).thenReturn(new int[0]);
		when(scene.client.getNpcDefinition(98)).thenReturn(noModels);
		expectIllegalArgument(EffectRecipe.npc(98).build(), -1);

		expectIllegalArgument(EffectRecipe.model().build(), -1);
		expectIllegalArgument(EffectRecipe.droppedItem().build(), -1);
	}

	private void expectIllegalArgument(EffectRecipe recipe, int itemId)
	{
		try
		{
			LayerBuilder.build(scene.client, scene.itemManager, recipe, new BeamLayer("X"), itemId);
			fail("expected IllegalArgumentException for " + recipe.sourceKind);
		}
		catch (IllegalArgumentException expected)
		{
			// ok
		}
	}

	@Test
	public void droppedItemWalkCanonicalizesAndReadsTheResizeFromTheArchive()
	{
		final ItemComposition ic = mock(ItemComposition.class);
		when(ic.getInventoryModel()).thenReturn(77);
		when(ic.getColorToReplace()).thenReturn(new short[]{A});
		when(ic.getColorToReplaceWith()).thenReturn(new short[]{D});
		when(ic.getTextureToReplace()).thenReturn(new short[]{2});
		when(ic.getTextureToReplaceWith()).thenReturn(new short[]{5});
		when(ic.getAmbient()).thenReturn(15);
		when(ic.getContrast()).thenReturn(25);
		when(scene.itemManager.canonicalize(1001)).thenReturn(1000);
		when(scene.itemManager.getItemComposition(1000)).thenReturn(ic);
		final IndexDataBase index = mock(IndexDataBase.class);
		when(scene.client.getIndexConfig()).thenReturn(index);
		when(index.loadData(10, 1000)).thenReturn(new byte[]{110, 0, 0x40, 112, 0, (byte) 0xC0, 0});
		final short[] faces = {A, B};
		final ModelData md = MockScene.modelData(faces);
		when(scene.client.loadModelData(77)).thenReturn(md);

		final BuiltLayer built = LayerBuilder.build(scene.client, scene.itemManager,
			EffectRecipe.droppedItem().build(), new BeamLayer("X"), 1001);
		assertNotNull(built);
		assertArrayEquals(new short[]{D, B}, faces);
		verify(md).cloneTextures();
		verify(md).retexture((short) 2, (short) 5);
		verify(md).scale(64, 128, 192);
		verify(md).light(15 + ModelData.DEFAULT_AMBIENT, 25 + ModelData.DEFAULT_CONTRAST,
			ModelData.DEFAULT_X, ModelData.DEFAULT_Y, ModelData.DEFAULT_Z);
		assertSame(md.light(0, 0, 0, 0, 0), built.model);
	}

	@Test
	public void droppedItemWithoutArchiveBytesKeepsTheDefaultResize()
	{
		final ItemComposition ic = mock(ItemComposition.class);
		when(ic.getInventoryModel()).thenReturn(77);
		when(scene.itemManager.canonicalize(1000)).thenReturn(1000);
		when(scene.itemManager.getItemComposition(1000)).thenReturn(ic);
		final IndexDataBase index = mock(IndexDataBase.class);
		when(scene.client.getIndexConfig()).thenReturn(index);
		when(index.loadData(10, 1000)).thenReturn(null);
		final ModelData md = MockScene.modelData(new short[]{A});
		when(scene.client.loadModelData(77)).thenReturn(md);
		assertNotNull(LayerBuilder.build(scene.client, scene.itemManager,
			EffectRecipe.droppedItem().build(), new BeamLayer("X"), 1000));
		verify(md, never()).cloneVertices();
	}

	@Test
	public void recipeTranslateAndLayerHeightShareOneTranslateCall()
	{
		final ModelData md = MockScene.modelData(new short[]{A});
		when(scene.client.loadModelData(1)).thenReturn(md);
		final BeamLayer layer = new BeamLayer("X");
		layer.heightOffset = 64;
		assertNotNull(LayerBuilder.build(scene.client, scene.itemManager,
			EffectRecipe.model(1).translate(32, 18, -70).build(), layer, -1));
		verify(md).cloneVertices();
		verify(md, never()).scale(anyInt(), anyInt(), anyInt());
		verify(md, times(1)).translate(anyInt(), anyInt(), anyInt());
		verify(md).translate(32, 18 - 64, -70);
	}

	@Test
	public void recipeTranslateAloneStillClonesVertices()
	{
		final ModelData md = MockScene.modelData(new short[]{A});
		when(scene.client.loadModelData(1)).thenReturn(md);
		assertNotNull(LayerBuilder.build(scene.client, scene.itemManager,
			EffectRecipe.model(1).translate(0, 0, -70).build(), new BeamLayer("X"), -1));
		verify(md).cloneVertices();
		verify(md, never()).scale(anyInt(), anyInt(), anyInt());
		verify(md).translate(0, 0, -70);
	}

	@Test
	public void recipeTranslateScalesWithTheLayerAfterTheScaleButTheHeightDoesNot()
	{
		final ModelData md = MockScene.modelData(new short[]{A});
		when(scene.client.loadModelData(1)).thenReturn(md);
		final BeamLayer layer = new BeamLayer("X");
		layer.scalePct = 200;
		layer.heightOffset = 64;
		assertNotNull(LayerBuilder.build(scene.client, scene.itemManager,
			EffectRecipe.model(1).translate(32, 18, -70).build(), layer, -1));
		final InOrder order = inOrder(md);
		order.verify(md).cloneVertices();
		order.verify(md).scale(256, 256, 256);
		order.verify(md).translate(64, 36 - 64, -140);
		order.verify(md).light(anyInt(), anyInt(), anyInt(), anyInt(), anyInt());
	}

	/** T4: the dip compensation rides in the same translate as the height, and only for a shrunken layer. */
	@Test
	public void theGroundDipLiftsAShrunkenLayerInsideTheSameTranslate()
	{
		final ModelData md = MockScene.modelData(new short[]{A});
		when(scene.client.loadModelData(1)).thenReturn(md);
		final BeamLayer layer = new BeamLayer("X");
		layer.scalePct = 10;
		layer.heightOffset = 5;
		assertNotNull(LayerBuilder.build(scene.client, scene.itemManager,
			EffectRecipe.model(1).dip(16).build(), layer, -1));
		verify(md, times(1)).translate(anyInt(), anyInt(), anyInt());
		// Y is negative-up: the layer's own 5 of height plus the 14 the animation would otherwise sink.
		verify(md).translate(0, -(5 + 14), 0);
	}

	@Test
	public void aFullSizeLayerIsNotMovedByItsRecipesGroundDip()
	{
		final ModelData md = MockScene.modelData(new short[]{A});
		when(scene.client.loadModelData(1)).thenReturn(md);
		assertNotNull(LayerBuilder.build(scene.client, scene.itemManager,
			EffectRecipe.model(1).dip(16).build(), new BeamLayer("X"), -1));
		verify(md, never()).cloneVertices();
		verify(md, never()).translate(anyInt(), anyInt(), anyInt());
	}

	@Test
	public void startPercentOfTheBuiltLayerAddsRecipeAndLayer()
	{
		scene.stubModel(1, A);
		final EffectRecipe recipe = EffectRecipe.model(1).animation(9260).startPct(30).build();
		final BeamLayer layer = new BeamLayer("X");
		assertEquals("the recipe's tuned start is the default", 30,
			LayerBuilder.build(scene.client, scene.itemManager, recipe, layer, -1).startPct);
		layer.startPct = 25;
		assertEquals("a layer value offsets it", 55,
			LayerBuilder.build(scene.client, scene.itemManager, recipe, layer, -1).startPct);
		layer.startPct = 80;
		assertEquals("and wraps", 10,
			LayerBuilder.build(scene.client, scene.itemManager, recipe, layer, -1).startPct);
		final BeamLayer plain = new BeamLayer("X");
		plain.startPct = 25;
		assertEquals("no recipe start: the layer value alone", 25,
			LayerBuilder.build(scene.client, scene.itemManager, EffectRecipe.model(1).build(), plain, -1).startPct);
	}

	// ---------------------------------------------------------------- the one-shot repeat (2026-09-08)

	/**
	 * The layer's repeat reaches the renderer as CLIENT TICKS, and only for a recipe that ever ends: a looping
	 * idle is given 0 whatever the layer holds, because a schedule the renderer could never keep would be a lie
	 * on the controller.
	 */
	@Test
	public void theRepeatReachesTheBuiltLayerAsCycles()
	{
		scene.stubModel(1, A);
		final EffectRecipe oneShot = EffectRecipe.model(1).animation(9260).loop(false).build();
		final EffectRecipe looping = EffectRecipe.model(1).animation(9260).build();
		final BeamLayer layer = new BeamLayer("X");

		assertEquals("Once: the old play-once behaviour", 0,
			LayerBuilder.build(scene.client, scene.itemManager, oneShot, layer, -1).repeatCycles);
		layer.repeatSeconds = 4;
		assertEquals("four seconds at 50 client ticks each", 200,
			LayerBuilder.build(scene.client, scene.itemManager, oneShot, layer, -1).repeatCycles);
		assertEquals("a looping idle never ends, so it is never given a gap", 0,
			LayerBuilder.build(scene.client, scene.itemManager, looping, layer, -1).repeatCycles);
		layer.repeatSeconds = 2;
		assertEquals(100, LayerBuilder.build(scene.client, scene.itemManager, oneShot, layer, -1).repeatCycles);
		layer.repeatSeconds = 8;
		assertEquals(400, LayerBuilder.build(scene.client, scene.itemManager, oneShot, layer, -1).repeatCycles);
	}

	@Test
	public void anUnnormalizedRepeatIsSnappedBeforeItBecomesCycles()
	{
		final EffectRecipe oneShot = EffectRecipe.model(1).animation(9260).loop(false).build();
		final EffectRecipe looping = EffectRecipe.model(1).animation(9260).build();
		final BeamLayer layer = new BeamLayer("X");
		layer.repeatSeconds = 5;
		assertEquals("snapped onto the row first, exactly as normalize would", 4 * 50,
			LayerBuilder.repeatCycles(oneShot, layer));
		layer.repeatSeconds = -30;
		assertEquals(0, LayerBuilder.repeatCycles(oneShot, layer));
		layer.repeatSeconds = Integer.MAX_VALUE;
		assertEquals("and can never ask for more than the longest gap", 8 * 50,
			LayerBuilder.repeatCycles(oneShot, layer));
		assertEquals(0, LayerBuilder.repeatCycles(looping, layer));
		assertEquals("a second is 50 client ticks of 20 ms", 50, LayerBuilder.CYCLES_PER_SECOND);
	}
}
