package com.lootandbeam.identity;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doAnswer;
import com.google.gson.Gson;
import com.lootandbeam.model.Assignment;
import com.lootandbeam.store.BeamStore;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import net.runelite.api.Client;
import net.runelite.api.ItemComposition;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.game.ItemManager;
import org.junit.Before;
import org.junit.Test;

/**
 * The NOTED-variant contract, end to end on the two pieces that are unit-testable off the client thread.
 *
 * <p>A noted item is a second item id whose {@link ItemComposition#getName() name} is identical to the
 * un-noted one; {@code ItemManager.canonicalize} folds it (and a bank placeholder) back onto the un-noted id.
 * Loot and Beam assigns by NAME, so exactly one thing has to be true for a noted drop to beam: the name must
 * resolve to CANONICAL ids only, and the ground item's id must be canonicalized before the store is asked.
 *
 * <ul>
 * <li>Half one lives in {@link ItemNameIndex}: it skips every id whose {@code canonicalize} answer is not
 * itself, so a name never picks up its own noted/placeholder twins. That is what these tests drive.</li>
 * <li>Half two is the fold at the spawn boundary. It is NOT in {@code DropGate}: that class takes an already
 * canonical id in every method ({@code acceptsSpawn}/{@code shown}/{@code despawned}) and documents it. The
 * only places a raw ground-item id is folded are {@code LootAndBeamPlugin.onItemSpawned} /
 * {@code onItemDespawned}, which need a live client and are not unit-testable here. The last two tests
 * therefore reproduce that one line
 * ({@code itemManager.canonicalize(item.getId())}) against a real {@link BeamStore} and pin the behaviour it
 * buys: the noted id resolves to the un-noted item's assignment, and without the fold it resolves to
 * nothing.</li>
 * </ul>
 *
 * <p>The item ids below are a fixture, not a claim about the live cache; only the canonical → noted
 * RELATIONSHIP is under test. The {@link BeamStore} is never {@code open()}ed, so it touches no disk: its
 * save is a no-op while the store is closed and the assignment maps are plain in-memory maps.
 */
public class NotedVariantsTest
{
	private static final String DRAGON_BONES = "Dragon bones";
	private static final int DRAGON_BONES_ID = 536;
	private static final int DRAGON_BONES_NOTED_ID = 537;

	private static final String WHIP = "Abyssal whip";
	private static final int WHIP_ID = 4151;
	private static final int WHIP_NOTED_ID = 4152;
	private static final int WHIP_PLACEHOLDER_ID = 14032;

	/** One display name behind two genuinely different canonical items, each with its own note. */
	private static final String CLUE = "Clue scroll (elite)";
	private static final int CLUE_ID_A = 12073;
	private static final int CLUE_ID_A_NOTED = 12074;
	private static final int CLUE_ID_B = 19835;
	private static final int CLUE_ID_B_NOTED = 19836;

	/** Canonical in the first 1500-id chunk, note in the second: the skip must survive the chunk boundary. */
	private static final String CROSSER = "Chunk crosser";
	private static final int CROSSER_ID = 100;
	private static final int CROSSER_NOTED_ID = 2000;

	private final Client client = mock(Client.class);
	private final ClientThread clientThread = mock(ClientThread.class);
	private final ItemManager itemManager = mock(ItemManager.class);

	/** id → the id canonicalize() answers for it; absent means "canonical, answers itself". */
	private final Map<Integer, Integer> folds = new HashMap<>();
	private final Map<Integer, ItemComposition> compositions = new HashMap<>();

	private int itemCount = 20_000;

	private ItemNameIndex index;

	@Before
	public void setUp()
	{
		// A noted definition carries the SAME name as its un-noted item - that is exactly why the index has
		// to skip it, and why giving the fixture a different name would make these tests prove nothing.
		item(DRAGON_BONES_ID, DRAGON_BONES);
		noteOf(DRAGON_BONES_NOTED_ID, DRAGON_BONES_ID, DRAGON_BONES);
		item(WHIP_ID, WHIP);
		noteOf(WHIP_NOTED_ID, WHIP_ID, WHIP);
		noteOf(WHIP_PLACEHOLDER_ID, WHIP_ID, WHIP);
		item(CLUE_ID_A, CLUE);
		noteOf(CLUE_ID_A_NOTED, CLUE_ID_A, CLUE);
		item(CLUE_ID_B, CLUE);
		noteOf(CLUE_ID_B_NOTED, CLUE_ID_B, CLUE);
		item(CROSSER_ID, CROSSER);
		noteOf(CROSSER_NOTED_ID, CROSSER_ID, CROSSER);

		when(client.getItemCount()).thenAnswer(inv -> itemCount);
		when(client.getItemDefinition(anyInt())).thenAnswer(inv -> compositions.get(inv.<Integer>getArgument(0)));
		when(itemManager.canonicalize(anyInt())).thenAnswer(inv ->
		{
			final int id = inv.getArgument(0);
			return folds.getOrDefault(id, id);
		});
		// The real ClientThread re-runs a supplier that answers false on a later tick; here that is a loop, so
		// buildAsync() has finished its chunked walk by the time buildAsync() returns.
		doAnswer(inv ->
		{
			final BooleanSupplier s = inv.getArgument(0);
			for (int i = 0; i < 1000; i++)
			{
				if (s.getAsBoolean())
				{
					return null;
				}
			}
			throw new AssertionError("chunked build did not finish within 1000 ticks");
		}).when(clientThread).invoke(any(BooleanSupplier.class));

		index = new ItemNameIndex(client, clientThread, itemManager);
	}

	// ---------------------------------------------------------------- the index half

	@Test
	public void indexIsNotReadyBeforeItIsBuilt()
	{
		assertFalse(index.isReady());
		assertArrayEquals(new int[0], index.idsFor(DRAGON_BONES));
	}

	@Test
	public void aNameResolvesToTheCanonicalIdOnlyNeverItsNote()
	{
		index.buildAsync();

		assertTrue(index.isReady());
		assertArrayEquals(new int[]{DRAGON_BONES_ID}, index.idsFor(DRAGON_BONES));
	}

	@Test
	public void notesAndPlaceholdersAreBothSkipped()
	{
		index.buildAsync();

		// One canonical whip, although the fake cache holds three ids that all say "Abyssal whip".
		assertArrayEquals(new int[]{WHIP_ID}, index.idsFor(WHIP));
	}

	@Test
	public void everyCanonicalIdBehindOneNameSurvivesWhileEveryNoteIsDropped()
	{
		index.buildAsync();

		final int[] ids = index.idsFor(CLUE);
		Arrays.sort(ids);
		assertArrayEquals(new int[]{CLUE_ID_A, CLUE_ID_B}, ids);
	}

	@Test
	public void theSkipHoldsWhenTheNoteLandsInALaterChunk()
	{
		// CHUNK is 1500, so id 100 and id 2000 are walked on different "ticks" against one shared work map.
		index.buildAsync();

		assertArrayEquals(new int[]{CROSSER_ID}, index.idsFor(CROSSER));
	}

	@Test
	public void lookupIgnoresCaseAndPaddingSoAWikiRowMatchesTheCache()
	{
		index.buildAsync();

		assertArrayEquals(new int[]{DRAGON_BONES_ID}, index.idsFor("  dragon   BONES "));
	}

	/**
	 * N6 added {@link ItemNameIndex#names()} so {@link SearchIndex} can rank item names beside the monster
	 * names, and the same skip rule has to hold for it: one line per NAME, never a noted twin, never a second
	 * line for a name two canonical ids share. The order is {@code NpcNameIndex}'s own, because the merged
	 * catalogue's "alphabetical inside each kind" rests on both lists arriving that way; the list is an
	 * immutable snapshot for the same reason the id map is (it is read from the EDT on every keystroke while
	 * the build runs on the client thread); and the spelling is the cache's own with its padding collapsed,
	 * which is what the box shows the user.
	 */
	@Test
	public void theNameListIsOneLinePerNameAlphabeticalAndImmutable()
	{
		assertTrue("nothing is published until a build finishes", index.names().isEmpty());

		// A cache name written with padding: what names() shows is the collapsed spelling, and idsFor still
		// answers for it - the two are the same walk, split only by the lowercasing.
		item(300, "  Ancient   wyvern shield ");

		index.buildAsync();

		final List<String> names = index.names();
		assertEquals("alphabetical, one line per name, and not one noted twin among them",
			Arrays.asList("Abyssal whip", "Ancient wyvern shield", "Chunk crosser", "Clue scroll (elite)",
				"Dragon bones"),
			names);
		assertArrayEquals(new int[]{300}, index.idsFor("ancient wyvern shield"));
		try
		{
			names.add("Bob");
			fail("the published list must be immutable");
		}
		catch (UnsupportedOperationException expected)
		{
			// the whole point: the snapshot the search box reads cannot be edited by a caller
		}
	}

	// ---------------------------------------------------------------- the spawn-fold half

	@Test
	public void aNotedDropResolvesToTheUnNotedItemsAssignment()
	{
		index.buildAsync();
		final BeamStore store = closedStore();

		// What AssignFlow.write does with a picked beam: one assignment per id the index gave back.
		for (int id : index.idsFor(DRAGON_BONES))
		{
			store.assign(id, DRAGON_BONES, "MODERN", null);
		}
		assertEquals(1, store.assignments().size());

		// What LootAndBeamPlugin.onItemSpawned does with the ground item: canonicalize, then ask the store.
		final Assignment a = store.getAssignment(itemManager.canonicalize(DRAGON_BONES_NOTED_ID));
		assertNotNull("a noted drop must find the un-noted item's beam", a);
		assertEquals(DRAGON_BONES_ID, a.itemId);
		assertEquals("MODERN", a.beamId);
		assertEquals(DRAGON_BONES, a.itemName);

		// ...and the same for the un-noted drop, which is the same row of the store.
		assertSame(a, store.getAssignment(itemManager.canonicalize(DRAGON_BONES_ID)));
	}

	@Test
	public void withoutTheCanonicalizeFoldTheNotedDropWouldFindNothing()
	{
		index.buildAsync();
		final BeamStore store = closedStore();
		for (int id : index.idsFor(WHIP))
		{
			store.assign(id, WHIP, "GOLD", null);
		}

		// The raw ground-item id: this is the miss the fold in onItemSpawned exists to prevent.
		assertNull(store.getAssignment(WHIP_NOTED_ID));
		assertNull(store.getAssignment(WHIP_PLACEHOLDER_ID));
		assertFalse(store.hasAssignment(WHIP_NOTED_ID));

		assertNotNull(store.getAssignment(itemManager.canonicalize(WHIP_NOTED_ID)));
		assertNotNull(store.getAssignment(itemManager.canonicalize(WHIP_PLACEHOLDER_ID)));
	}

	@Test
	public void removingTheAssignmentTakesTheNotedVariantWithIt()
	{
		index.buildAsync();
		final BeamStore store = closedStore();
		for (int id : index.idsFor(DRAGON_BONES))
		{
			store.assign(id, DRAGON_BONES, "MODERN", null);
		}

		// AssignFlow's removal rule is assignBeam(id, name, null) for every id behind the name, which unassigns an
		// item left with neither half; with no orbit half here that is exactly unassign(id).
		for (int id : index.idsFor(DRAGON_BONES))
		{
			store.unassign(id);
		}

		assertNull(store.getAssignment(itemManager.canonicalize(DRAGON_BONES_NOTED_ID)));
		assertTrue(store.assignments().isEmpty());
	}

	// ---------------------------------------------------------------- fixture helpers

	/** A never-opened store: its maps work, its debounced save is a no-op, and it writes no file. */
	private static BeamStore closedStore()
	{
		return new BeamStore(new Gson(), mock(EventBus.class));
	}

	private void item(int id, String name)
	{
		final ItemComposition c = mock(ItemComposition.class);
		when(c.getName()).thenReturn(name);
		compositions.put(id, c);
	}

	/** A noted (or placeholder) id: same name, and canonicalize() answers the un-noted id. */
	private void noteOf(int id, int canonicalId, String name)
	{
		item(id, name);
		folds.put(id, canonicalId);
	}
}
