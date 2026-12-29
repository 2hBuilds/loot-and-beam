package com.lootandbeam.effects;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyShort;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import net.runelite.api.Animation;
import net.runelite.api.Client;
import net.runelite.api.Model;
import net.runelite.api.ModelData;
import net.runelite.api.RuneLiteObjectController;
import net.runelite.api.WorldView;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.game.ItemManager;
import org.mockito.Mockito;

/**
 * A Mockito stand-in for the parts of the client the engine touches: the RuneLiteObject registry (an
 * identity set), world views with flat tile heights, and a ClientThread whose {@code invoke} runs inline and
 * re-queues suppliers that return false, exactly like the real one does on the client thread. {@link #tick()}
 * drains that queue once, standing in for one client tick.
 */
final class MockScene
{
	static final int SCENE_SIZE = 104;

	final Client client = mock(Client.class);
	final ClientThread clientThread = mock(ClientThread.class);
	final ItemManager itemManager = mock(ItemManager.class);
	final Set<RuneLiteObjectController> registered = new LinkedHashSet<>();
	final List<BooleanSupplier> queued = new ArrayList<>();

	MockScene()
	{
		doAnswer(inv ->
		{
			registered.add(inv.getArgument(0));
			return null;
		}).when(client).registerRuneLiteObject(any());
		doAnswer(inv ->
		{
			registered.remove(inv.getArgument(0));
			return null;
		}).when(client).removeRuneLiteObject(any());
		when(client.isRuneLiteObjectRegistered(any())).thenAnswer(inv -> registered.contains(inv.getArgument(0)));

		doAnswer(inv ->
		{
			final BooleanSupplier s = inv.getArgument(0);
			if (!s.getAsBoolean())
			{
				queued.add(s);
			}
			return null;
		}).when(clientThread).invoke(any(BooleanSupplier.class));
		doAnswer(inv ->
		{
			final Runnable r = inv.getArgument(0);
			queued.add(() ->
			{
				r.run();
				return true;
			});
			return null;
		}).when(clientThread).invokeLater(any(Runnable.class));
		doAnswer(inv ->
		{
			final Runnable r = inv.getArgument(0);
			r.run();
			return null;
		}).when(clientThread).invoke(any(Runnable.class));
	}

	/** Adds a world view whose every tile sits at {@code height}. */
	WorldView addWorldView(int id, int height)
	{
		final WorldView wv = mock(WorldView.class);
		when(wv.getId()).thenReturn(id);
		when(wv.getSizeX()).thenReturn(SCENE_SIZE);
		when(wv.getSizeY()).thenReturn(SCENE_SIZE);
		when(wv.getPlane()).thenReturn(0);
		when(wv.getTileSettings()).thenReturn(new byte[4][SCENE_SIZE + 1][SCENE_SIZE + 1]);
		final int[][][] heights = new int[4][SCENE_SIZE + 1][SCENE_SIZE + 1];
		for (int[][] plane : heights)
		{
			for (int[] column : plane)
			{
				java.util.Arrays.fill(column, height);
			}
		}
		when(wv.getTileHeights()).thenReturn(heights);
		when(client.getWorldView(id)).thenReturn(wv);
		return wv;
	}

	/** Runs everything queued for the next client tick once; suppliers that return false stay queued. */
	int tick()
	{
		final List<BooleanSupplier> run = new ArrayList<>(queued);
		queued.clear();
		for (BooleanSupplier s : run)
		{
			if (!s.getAsBoolean())
			{
				queued.add(s);
			}
		}
		return run.size();
	}

	/**
	 * Creates a ModelData and stubs {@code client.loadModelData(id)} to return it — in that order, because
	 * creating a mock inside a {@code thenReturn(...)} argument trips Mockito's unfinished-stubbing check.
	 */
	ModelData stubModel(int id, int... faceColors)
	{
		final short[] colors = new short[faceColors.length];
		for (int i = 0; i < colors.length; i++)
		{
			colors[i] = (short) faceColors[i];
		}
		final ModelData md = modelData(colors);
		when(client.loadModelData(id)).thenReturn(md);
		return md;
	}

	/** Stubs {@code client.loadAnimation(id)} with a maya animation lasting {@code durationTicks} client ticks. */
	Animation stubAnimation(int id, int durationTicks)
	{
		final Animation a = mock(Animation.class);
		when(a.getId()).thenReturn(id);
		when(a.isMayaAnim()).thenReturn(true);
		when(a.getDuration()).thenReturn(durationTicks);
		when(a.getNumFrames()).thenReturn(durationTicks);
		when(client.loadAnimation(id)).thenReturn(a);
		return a;
	}

	/**
	 * A ModelData whose every mutator returns itself, whose recolor() really rewrites the colour array (so
	 * the palette-snapshot logic is exercised) and whose light() returns a Model mock.
	 */
	static ModelData modelData(short[] faceColors)
	{
		final ModelData md = mock(ModelData.class, Mockito.RETURNS_SELF);
		when(md.getFaceColors()).thenReturn(faceColors);
		when(md.getFaceTextures()).thenReturn(null);
		when(md.getFaceTransparencies()).thenReturn(new byte[faceColors.length]);
		when(md.light(anyInt(), anyInt(), anyInt(), anyInt(), anyInt())).thenReturn(mock(Model.class));
		doAnswer(inv ->
		{
			final short find = inv.getArgument(0);
			final short replace = inv.getArgument(1);
			for (int i = 0; i < faceColors.length; i++)
			{
				if (faceColors[i] == find)
				{
					faceColors[i] = replace;
				}
			}
			return md;
		}).when(md).recolor(anyShort(), anyShort());
		return md;
	}
}
