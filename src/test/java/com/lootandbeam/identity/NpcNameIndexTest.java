package com.lootandbeam.identity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
// Loot and Beam (fixes 2026-09-17): the cheap path through clean() is an identity, not just an equality.
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import net.runelite.api.Client;
import net.runelite.api.IndexDataBase;
import net.runelite.api.NPCComposition;
import net.runelite.client.callback.ClientThread;
import org.junit.Before;
import org.junit.Test;

/**
 * The NPC name index behind the Drops search box's autofill (contract N5, 2026-09-13).
 *
 * <p>Three things are under test and nothing else: WHICH ids are read (the cache's own NPC archive, so no
 * id that does not exist is ever asked for), WHICH names are kept (the "Lookup Drops" rule - a combat level,
 * or an Attack / Pickpocket option), and WHAT {@code suggest} answers (prefix matches first, then contains,
 * a two-character floor and a cap).
 *
 * <p>The client is a mock and the client thread is a hand-cranked queue: {@link #runBuild()} runs the
 * chunked supplier tick by tick exactly as RuneLite would, which is what lets the chunking test see the
 * index half-built. The ids and levels below are a fixture, not a claim about the live cache.
 */
public class NpcNameIndexTest
{
	/** The config index's NPC archive; the class under test must ask for this one and no other. */
	private static final int NPC_ARCHIVE = 9;

	private final Client client = mock(Client.class);
	private final ClientThread clientThread = mock(ClientThread.class);
	private final IndexDataBase configIndex = mock(IndexDataBase.class);

	/** id -> definition, and the ids the cache index hands out, in cache order. */
	private final Map<Integer, NPCComposition> definitions = new HashMap<>();
	private final List<Integer> cacheIds = new ArrayList<>();

	/** Every id the index actually asked the client for. */
	private final Set<Integer> asked = new HashSet<>();

	/** The chunked build's supplier, queued by ClientThread.invoke and run by the test. */
	private final List<BooleanSupplier> pending = new ArrayList<>();

	private NpcNameIndex index;

	@Before
	public void setUp()
	{
		when(client.getIndexConfig()).thenReturn(configIndex);
		when(configIndex.getFileIds(anyInt())).thenAnswer(inv ->
			inv.<Integer>getArgument(0) == NPC_ARCHIVE ? ids() : new int[0]);
		when(client.getNpcDefinition(anyInt())).thenAnswer(inv ->
		{
			final int id = inv.getArgument(0);
			asked.add(id);
			return definitions.get(id);
		});
		doAnswer(inv ->
		{
			pending.add(inv.getArgument(0));
			return null;
		}).when(clientThread).invoke(any(BooleanSupplier.class));

		index = new NpcNameIndex(client, clientThread);
	}

	// ---------------------------------------------------------------- before it is built

	@Test
	public void nothingIsOfferedBeforeTheIndexIsBuilt()
	{
		npc(1, "Vorkath", 732);

		assertFalse(index.isReady());
		assertTrue(index.names().isEmpty());
		assertEquals(0, index.size());
		assertEquals(Collections.emptyList(), index.suggest("vor", 8));
	}

	@Test
	public void aSecondBuildIsRefusedWhileTheFirstIsStillWalking()
	{
		for (int id = 0; id < 3000; id++)
		{
			npc(id, "Filler " + id, 1);
		}
		index.buildAsync();
		index.buildAsync();

		assertEquals("only one walk may be queued at a time", 1, pending.size());
	}

	// ---------------------------------------------------------------- which ids are read

	@Test
	public void theWalkIsBoundedByTheCachesOwnNpcArchive()
	{
		npc(11, "Vorkath", 732);
		npc(4001, "Zulrah", 725);
		// An id the cache index does not list: it must never be asked for, however plausible it looks.
		definitions.put(99, composition("Ghost of an id", 30, (String[]) null));

		runBuild();

		verify(configIndex).getFileIds(NPC_ARCHIVE);
		assertEquals(new HashSet<>(Arrays.asList(11, 4001)), asked);
		assertEquals(Arrays.asList("Vorkath", "Zulrah"), index.names());
	}

	@Test
	public void withoutACacheIndexNothingIsBuiltAndTheNextBuildStillWorks()
	{
		npc(11, "Vorkath", 732);
		when(client.getIndexConfig()).thenReturn(null);

		runBuild();

		assertFalse("no names, and not ready: the login after this one tries again", index.isReady());
		assertTrue(index.names().isEmpty());
		assertTrue("the id walk never started", asked.isEmpty());

		when(client.getIndexConfig()).thenReturn(configIndex);
		runBuild();

		assertTrue(index.isReady());
		assertEquals(Collections.singletonList("Vorkath"), index.names());
	}

	// ---------------------------------------------------------------- which names are kept

	@Test
	public void aCombatLevelKeepsAName()
	{
		npc(11, "Vorkath", 732);

		runBuild();

		assertEquals(Collections.singletonList("Vorkath"), index.names());
	}

	@Test
	public void aPickpocketOptionKeepsANameWithNoCombatLevel()
	{
		npc(12, "Master Farmer", 0, "Pickpocket", "Talk-to");

		runBuild();

		assertEquals(Collections.singletonList("Master Farmer"), index.names());
	}

	@Test
	public void anAttackOptionKeepsANameWithNoCombatLevel()
	{
		npc(13, "Practice dummy", 0, null, "Attack", null);

		runBuild();

		assertEquals(Collections.singletonList("Practice dummy"), index.names());
	}

	@Test
	public void aTalkToNpcIsNotAMonsterAndIsDropped()
	{
		npc(14, "Shop keeper", 0, "Talk-to", "Trade");
		npc(15, "Banker", -1, "Talk-to", "Bank");
		npc(16, "Vorkath", 732);

		runBuild();

		assertEquals(Collections.singletonList("Vorkath"), index.names());
	}

	@Test
	public void theCachesNullFillerAndEmptyNamesAreDropped()
	{
		npc(17, "null", 1);
		npc(18, "", 1);
		npc(19, "   ", 1);
		definitions.put(20, composition(null, 1));
		cacheIds.add(20);
		npc(21, "Vorkath", 732);

		runBuild();

		assertEquals(Collections.singletonList("Vorkath"), index.names());
	}

	@Test
	public void oneNameSurvivesHoweverManyIdsCarryIt()
	{
		npc(30, "Goblin", 2);
		npc(31, "Goblin", 5);
		npc(32, "Goblin", 2);
		npc(33, "Vorkath", 732);

		runBuild();

		assertEquals(Arrays.asList("Goblin", "Vorkath"), index.names());
	}

	@Test
	public void namesComeOutAlphabeticalAndImmutable()
	{
		npc(40, "Zulrah", 725);
		npc(41, "abyssal demon", 124);
		npc(42, "Vorkath", 732);
		npc(43, "Abyssal Sire", 350);

		runBuild();

		assertEquals(Arrays.asList("abyssal demon", "Abyssal Sire", "Vorkath", "Zulrah"), index.names());
		try
		{
			index.names().add("Bob");
			fail("the published list must be immutable");
		}
		catch (UnsupportedOperationException expected)
		{
			// the whole point: the snapshot cannot be edited by a caller
		}
	}

	@Test
	public void aNameIsCleanedOfNonBreakingSpacesAndPadding()
	{
		npc(50, "  Dagannoth Rex  ", 303);

		runBuild();

		assertEquals(Collections.singletonList("Dagannoth Rex"), index.names());
		assertEquals(Collections.singletonList("Dagannoth Rex"), index.suggest("dagannoth rex", 8));
	}

	/**
	 * OPEN-ITEMS 1.16 (fixes 2026-09-17): cleaning a name that is already clean costs nothing.
	 *
	 * <p>{@code clean} is not a per-name method in name only - {@link SearchIndex} calls it on EVERY name of
	 * BOTH catalogues when it merges them, on the EDT, on the keystroke that is meant to feel instant, and
	 * again on the typed text for every keystroke, every Enter and every budget. It was written as
	 * {@code String.replaceAll}, which compiles its pattern on each call, so the keystroke that builds the
	 * merged catalogue paid for tens of thousands of {@code Pattern.compile} calls. Almost every name is
	 * already clean, and one that is now comes back as the SAME STRING - no matcher, no copy.
	 */
	@Test
	public void aNameThatIsAlreadyCleanIsHandedStraightBack()
	{
		for (String clean : new String[]{"Vorkath", "Dagannoth Rex", "K'ril Tsutsaroth", "Cow calf",
			"Bloodveld (Mutated)", "", "a"})
		{
			assertSame("[" + clean + "] is already clean and must not be rebuilt",
				clean, NpcNameIndex.clean(clean));
		}
	}

	/**
	 * And a name that is NOT clean comes back exactly as the rule it replaced would have written it: the
	 * non-breaking space made ordinary, the padding gone, every run of whitespace one space. The right-hand
	 * side below is that rule, spelled out, so the two cannot drift apart.
	 */
	@Test
	public void cleaningAnswersExactlyWhatTheOldRuleAnswered()
	{
		final String nbsp = String.valueOf((char) 160);
		for (String name : new String[]{"  Dagannoth Rex  ", "Dagannoth" + nbsp + "Rex", "Cow" + nbsp + " calf",
			"Two  spaces", "Three   spaces", "\tTabbed\tname\t", "line\nbreak", "trailing ", " leading",
			nbsp, " ", "   ", "", "Vorkath", "K'ril  Tsutsaroth"})
		{
			assertEquals("[" + name + "]", name.replace((char) 160, ' ').trim().replaceAll("\\s+", " "),
				NpcNameIndex.clean(name));
		}
		assertEquals("null is no name at all", "", NpcNameIndex.clean(null));
	}

	/** The item side's own normalise is the same rule without the non-breaking space, and the same promise. */
	@Test
	public void itemNamesAreNormalisedTheSameWayTheyAlwaysWere()
	{
		for (String name : new String[]{"  Dragon bones  ", "Two  spaces", "\tTabbed\tname\t", "trailing ",
			" ", "", "Dragon bones", "Antidote++(4)"})
		{
			assertEquals("[" + name + "]", name.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT),
				ItemNameIndex.normalize(name));
		}
	}

	// ---------------------------------------------------------------- chunking

	@Test
	public void theWalkIsChunkedAcrossClientTicksAndPublishesOnlyAtTheEnd()
	{
		// More than one chunk (1500), with a real name in the last one so a build that stopped early would
		// be caught by the assertion at the bottom rather than by the tick count alone.
		for (int id = 0; id < 3200; id++)
		{
			npc(id, "null", 1);
		}
		npc(3200, "Vorkath", 732);
		npc(0, "Zulrah", 725);

		index.buildAsync();
		assertTrue(tick());
		assertFalse("nothing is published mid-walk", index.isReady());
		assertTrue(index.names().isEmpty());
		assertEquals("the first tick reads one chunk and no more", 1500, asked.size());

		final int ticks = 1 + drain();

		assertEquals("3201 ids at 1500 a tick", 3, ticks);
		assertTrue(index.isReady());
		assertEquals(Arrays.asList("Vorkath", "Zulrah"), index.names());
	}

	// ---------------------------------------------------------------- suggest

	@Test
	public void prefixMatchesComeBeforeContainsMatches()
	{
		npc(60, "Vorkath", 732);
		npc(61, "Awakened Vorkath", 1000);
		npc(62, "Vorki", 0, "Talk-to");
		npc(63, "Vorkath's head", 0, "Attack");

		runBuild();

		assertEquals(Arrays.asList("Vorkath", "Vorkath's head", "Awakened Vorkath"), index.suggest("vork", 8));
	}

	@Test
	public void suggestIgnoresCaseAndPaddingOnBothSides()
	{
		npc(70, "Vorkath", 732);

		runBuild();

		assertEquals(Collections.singletonList("Vorkath"), index.suggest("  VoR  ", 8));
		assertEquals(Collections.singletonList("Vorkath"), index.suggest("KAT", 8));
	}

	@Test
	public void fewerThanTwoTypedCharactersOfferNothing()
	{
		npc(80, "Vorkath", 732);

		runBuild();

		assertEquals(Collections.emptyList(), index.suggest("v", 8));
		assertEquals("padding is not a character", Collections.emptyList(), index.suggest(" v ", 8));
		assertEquals(Collections.emptyList(), index.suggest("", 8));
		assertEquals(Collections.emptyList(), index.suggest(null, 8));
		assertNotEquals(Collections.emptyList(), index.suggest("vo", 8));
	}

	@Test
	public void suggestNeverAnswersMoreThanMax()
	{
		npc(90, "Cave goblin", 2);
		npc(91, "Goblin", 2);
		npc(92, "Goblin guard", 12);
		npc(93, "Goblin Chief", 12);
		npc(94, "Hobgoblin", 28);

		runBuild();

		assertEquals(Arrays.asList("Goblin", "Goblin Chief"), index.suggest("gob", 2));
		assertEquals("a full house of prefix matches leaves no room for a contains match",
			Arrays.asList("Goblin", "Goblin Chief", "Goblin guard"), index.suggest("gob", 3));
		assertEquals(Arrays.asList("Goblin", "Goblin Chief", "Goblin guard", "Cave goblin", "Hobgoblin"),
			index.suggest("gob", 8));
		assertEquals(Collections.emptyList(), index.suggest("gob", 0));
	}

	@Test
	public void anUnknownNameOffersNothing()
	{
		npc(100, "Vorkath", 732);

		runBuild();

		assertEquals(Collections.emptyList(), index.suggest("zamorak", 8));
	}

	@Test
	public void theAnswerIsImmutable()
	{
		npc(110, "Vorkath", 732);

		runBuild();

		try
		{
			index.suggest("vor", 8).add("Bob");
			fail("the answer must be immutable");
		}
		catch (UnsupportedOperationException expected)
		{
			// as above: a caller cannot edit what it was handed
		}
	}

	@Test
	public void aRebuildAfterTheCacheChangesReplacesTheWholeList()
	{
		npc(120, "Vorkath", 732);
		runBuild();
		assertEquals(Collections.singletonList("Vorkath"), index.names());

		definitions.clear();
		cacheIds.clear();
		npc(121, "Zulrah", 725);
		runBuild();

		assertEquals("the second build publishes a whole new snapshot", Collections.singletonList("Zulrah"),
			index.names());
		verify(configIndex, times(2)).getFileIds(NPC_ARCHIVE);
	}

	// ---------------------------------------------------------------- fixture and client-thread crank

	private void npc(int id, String name, int combatLevel, String... actions)
	{
		definitions.put(id, composition(name, combatLevel, actions));
		if (!cacheIds.contains(id))
		{
			cacheIds.add(id);
		}
	}

	private static NPCComposition composition(String name, int combatLevel, String... actions)
	{
		final NPCComposition c = mock(NPCComposition.class);
		when(c.getName()).thenReturn(name);
		when(c.getCombatLevel()).thenReturn(combatLevel);
		when(c.getActions()).thenReturn(actions);
		return c;
	}

	private int[] ids()
	{
		final int[] ids = new int[cacheIds.size()];
		for (int i = 0; i < ids.length; i++)
		{
			ids[i] = cacheIds.get(i);
		}
		return ids;
	}

	/** Build the index the way the client would: queue the walk, then run a tick at a time until it ends. */
	private void runBuild()
	{
		index.buildAsync();
		drain();
	}

	/** Run the pending supplier once; true while a walk is still queued afterwards. */
	private boolean tick()
	{
		if (pending.isEmpty())
		{
			fail("no chunked walk was queued on the client thread");
		}
		if (pending.get(0).getAsBoolean())
		{
			pending.remove(0);
		}
		return !pending.isEmpty();
	}

	/** Ticks until the walk is done; the number of ticks it took. */
	private int drain()
	{
		int ticks = 0;
		while (!pending.isEmpty())
		{
			tick();
			if (++ticks > 1000)
			{
				fail("the chunked build did not finish within 1000 ticks");
			}
		}
		return ticks;
	}
}
