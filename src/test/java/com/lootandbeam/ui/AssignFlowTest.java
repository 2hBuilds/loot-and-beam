package com.lootandbeam.ui;

import com.lootandbeam.identity.ItemNameIndex;
import com.lootandbeam.store.BeamStore;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.swing.SwingUtilities;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The whole of "give this item that beam and that orbit" without a window: a name becomes every canonical id
 * behind it, each half is written on its own so choosing one never disturbs the other, a choice made before
 * the game's item list exists waits for it, and nothing is ever written into a store the plugin has already
 * let go of.
 *
 * <p>The index is a mock, so "the item list is not built yet" is one line rather than a login; the store is a
 * mock, so the assertions are about what was written - and WHICH write was used, since the half-writes are the
 * whole point. Everything runs on the EDT, which is where the flow says it lives.
 */
public class AssignFlowTest
{
	private static final String NAME = "Dragon bones";
	private static final String BEAM = "CLASSIC";
	private static final String ORBIT = "OLMLET";
	private static final int[] TWO_IDS = {536, 537};

	private BeamStore store;
	private ItemNameIndex index;
	private AssignFlow flow;
	private final boolean[] alive = {true};
	private final int[] pendingChanged = {0};

	@Before
	public void setUp() throws Exception
	{
		store = mock(BeamStore.class);
		index = mock(ItemNameIndex.class);
		onEdt(() -> flow = new AssignFlow(store, index, () -> alive[0], () -> pendingChanged[0]++));
	}

	@After
	public void tearDown() throws Exception
	{
		onEdt(() -> flow.stop());
	}

	// ---------------------------------------------------------------- the index is ready

	@Test
	public void everyItemIdWithTheNameGetsTheBeamAndKeepsItsOrbit() throws Exception
	{
		ready(NAME, TWO_IDS);
		onEdt(() ->
		{
			assertEquals(AssignFlow.Outcome.ASSIGNED, flow.applyBeam(NAME, BEAM));
			assertEquals("nothing is left waiting", 0, flow.pending.size());
			assertFalse(flow.retry.isRunning());
		});
		verify(store).assignBeam(536, NAME, BEAM);
		verify(store).assignBeam(537, NAME, BEAM);
		verify(store, never()).assign(anyInt(), anyString(), any(), any());
	}

	@Test
	public void everyItemIdWithTheNameGetsTheOrbitAndKeepsItsBeam() throws Exception
	{
		ready(NAME, TWO_IDS);
		onEdt(() -> assertEquals(AssignFlow.Outcome.ASSIGNED, flow.applyOrbit(NAME, ORBIT)));
		verify(store).assignOrbit(536, NAME, ORBIT);
		verify(store).assignOrbit(537, NAME, ORBIT);
		verify(store, never()).assignBeam(anyInt(), anyString(), any());
	}

	@Test
	public void theTwoArgumentApplyIsStillTheBeamHalf() throws Exception
	{
		ready(NAME, TWO_IDS);
		onEdt(() -> assertEquals(AssignFlow.Outcome.ASSIGNED, flow.apply(NAME, BEAM)));
		verify(store).assignBeam(536, NAME, BEAM);
		verify(store, never()).assignOrbit(anyInt(), anyString(), any());
	}

	@Test
	public void aNullHalfTakesThatHalfOffEveryIdAndLeavesTheOtherWhereItWas() throws Exception
	{
		ready(NAME, TWO_IDS);
		onEdt(() ->
		{
			assertEquals(AssignFlow.Outcome.REMOVED, flow.applyBeam(NAME, null));
			assertEquals(AssignFlow.Outcome.REMOVED, flow.applyOrbit(NAME, null));
		});
		verify(store).assignBeam(536, NAME, null);
		verify(store).assignBeam(537, NAME, null);
		verify(store).assignOrbit(536, NAME, null);
		verify(store).assignOrbit(537, NAME, null);
		verify(store, never()).unassign(anyInt());
	}

	@Test
	public void bothHalvesAtOnceAreOneWholeWrite() throws Exception
	{
		ready(NAME, TWO_IDS);
		onEdt(() -> assertEquals(AssignFlow.Outcome.ASSIGNED, flow.applyBoth(NAME, BEAM, ORBIT)));
		verify(store).assign(536, NAME, BEAM, ORBIT);
		verify(store).assign(537, NAME, BEAM, ORBIT);
		verify(store, never()).assignBeam(anyInt(), anyString(), any());
		verify(store, never()).assignOrbit(anyInt(), anyString(), any());
	}

	@Test
	public void bothHalvesEmptyIsARemovalOfTheWholeAssignment() throws Exception
	{
		ready(NAME, TWO_IDS);
		onEdt(() -> assertEquals(AssignFlow.Outcome.REMOVED, flow.applyBoth(NAME, null, null)));
		// The store's own whole write unassigns an item left with neither half.
		verify(store).assign(536, NAME, null, null);
		verify(store).assign(537, NAME, null, null);
	}

	@Test
	public void oneHalfNamedAndOneEmptyIsStillAnAssignment() throws Exception
	{
		ready(NAME, new int[]{536});
		onEdt(() -> assertEquals("the bench has a beam and no orbit: the item gets exactly that",
			AssignFlow.Outcome.ASSIGNED, flow.applyBoth(NAME, BEAM, null)));
		verify(store).assign(536, NAME, BEAM, null);
	}

	@Test
	public void aNameTheGameDoesNotKnowIsRefusedAndWritesNothing() throws Exception
	{
		ready("Bag of gold", new int[0]);
		onEdt(() ->
		{
			assertEquals(AssignFlow.Outcome.UNKNOWN_NAME, flow.applyBeam("Bag of gold", BEAM));
			assertEquals(AssignFlow.Outcome.UNKNOWN_NAME, flow.applyOrbit("Bag of gold", ORBIT));
			assertEquals("and it is not remembered either", 0, flow.pending.size());
		});
		verifyNoInteractions(store);
	}

	// ---------------------------------------------------------------- the index is still building

	@Test
	public void aChoiceMadeBeforeTheItemListExistsWaitsForItAndThenLands() throws Exception
	{
		when(index.isReady()).thenReturn(false);
		onEdt(() ->
		{
			assertEquals(AssignFlow.Outcome.PENDING, flow.applyBeam(NAME, BEAM));
			assertEquals("the row can say which beam is waiting", BEAM, flow.pendingBeamId(NAME));
			assertTrue("and the poll is running", flow.retry.isRunning());
		});
		verifyNoInteractions(store);

		ready(NAME, TWO_IDS);
		onEdt(() -> flow.pollNow());

		verify(store).assignBeam(536, NAME, BEAM);
		verify(store).assignBeam(537, NAME, BEAM);
		onEdt(() ->
		{
			assertNull("nothing is waiting any more", flow.pendingBeamId(NAME));
			assertEquals(0, flow.pending.size());
			assertFalse("and the poll stopped", flow.retry.isRunning());
			assertEquals("the panel was told once, so the badges are re-read", 1, pendingChanged[0]);
		});
	}

	@Test
	public void bothHalvesCanBeWaitingForTheSameNameAtOnce() throws Exception
	{
		when(index.isReady()).thenReturn(false);
		onEdt(() ->
		{
			assertEquals(AssignFlow.Outcome.PENDING, flow.applyBeam(NAME, BEAM));
			assertEquals(AssignFlow.Outcome.PENDING, flow.applyOrbit(NAME, ORBIT));
			assertEquals("one entry per name, holding both halves", 1, flow.pending.size());
			assertEquals(BEAM, flow.pendingBeamId(NAME));
			assertEquals(ORBIT, flow.pendingOrbitId(NAME));
		});

		ready(NAME, TWO_IDS);
		onEdt(() -> flow.pollNow());

		verify(store).assign(536, NAME, BEAM, ORBIT);
		verify(store).assign(537, NAME, BEAM, ORBIT);
		onEdt(() ->
		{
			assertNull(flow.pendingBeamId(NAME));
			assertNull(flow.pendingOrbitId(NAME));
			assertFalse(flow.isPending(NAME));
		});
	}

	@Test
	public void aHalfNobodyTouchedIsNotWrittenWhenTheWaitingOneLands() throws Exception
	{
		when(index.isReady()).thenReturn(false);
		onEdt(() -> flow.applyOrbit(NAME, ORBIT));

		ready(NAME, new int[]{536});
		onEdt(() -> flow.pollNow());

		verify(store).assignOrbit(536, NAME, ORBIT);
		verify(store, never()).assignBeam(anyInt(), anyString(), any());
		verify(store, never()).assign(anyInt(), anyString(), any(), any());
	}

	@Test
	public void aWaitingRemovalIsNotShownAsABeamButIsStillWaiting() throws Exception
	{
		when(index.isReady()).thenReturn(false);
		onEdt(() ->
		{
			flow.applyBeam(NAME, null);

			assertNull("the row goes on showing what the item still has", flow.pendingBeamId(NAME));
			assertTrue("but something IS waiting for that name", flow.isPending(NAME));
			assertEquals(1, flow.pending.size());
		});

		ready(NAME, new int[]{536});
		onEdt(() -> flow.pollNow());
		verify(store).assignBeam(536, NAME, null);
	}

	@Test
	public void thePollDropsANameTheItemListNeverHeardOf() throws Exception
	{
		when(index.isReady()).thenReturn(false);
		onEdt(() -> flow.applyBeam("Bag of gold", BEAM));
		ready("Bag of gold", new int[0]);
		onEdt(() -> flow.pollNow());

		verifyNoInteractions(store);
		onEdt(() ->
		{
			assertEquals(0, flow.pending.size());
			assertFalse(flow.retry.isRunning());
			assertEquals("the badges are still re-read: the '(pending)' has to come off", 1, pendingChanged[0]);
		});
	}

	@Test
	public void thePollKeepsWaitingWhileTheItemListIsStillBuilding() throws Exception
	{
		when(index.isReady()).thenReturn(false);
		onEdt(() ->
		{
			flow.applyBeam(NAME, BEAM);
			flow.pollNow();

			assertEquals("still remembered", BEAM, flow.pendingBeamId(NAME));
			assertTrue(flow.retry.isRunning());
			assertEquals("and nobody was told anything happened", 0, pendingChanged[0]);
		});
		verifyNoInteractions(store);
	}

	@Test
	public void theLastChoiceForAHalfIsTheOneThatLands() throws Exception
	{
		when(index.isReady()).thenReturn(false);
		onEdt(() ->
		{
			flow.applyBeam(NAME, BEAM);
			flow.applyBeam(" Dragon bones ", "MODERN");
			assertEquals("one entry, not two - the name is the key", 1, flow.pending.size());
			assertEquals("and the key ignores case and spacing", "MODERN", flow.pendingBeamId("dragon  BONES"));
		});
		ready(NAME, TWO_IDS);
		onEdt(() -> flow.pollNow());

		verify(store).assignBeam(536, NAME, "MODERN");
		verify(store, never()).assignBeam(anyInt(), anyString(), eq(BEAM));
	}

	@Test
	public void aChoiceMadeOnceTheListIsBuiltSupersedesTheSameHalfStillWaiting() throws Exception
	{
		when(index.isReady()).thenReturn(false);
		onEdt(() -> flow.applyBeam(NAME, BEAM));

		ready(NAME, TWO_IDS);
		onEdt(() ->
		{
			assertEquals(AssignFlow.Outcome.ASSIGNED, flow.applyBeam(NAME, "MODERN"));
			assertEquals("the older choice was dropped, not queued behind it", 0, flow.pending.size());
			flow.pollNow();
		});

		verify(store, times(1)).assignBeam(536, NAME, "MODERN");
		verify(store, never()).assignBeam(anyInt(), anyString(), eq(BEAM));
	}

	@Test
	public void writingOneHalfLeavesTheOtherHalfWaiting() throws Exception
	{
		when(index.isReady()).thenReturn(false);
		onEdt(() -> flow.applyOrbit(NAME, ORBIT));

		ready(NAME, new int[]{536});
		onEdt(() ->
		{
			assertEquals(AssignFlow.Outcome.ASSIGNED, flow.applyBeam(NAME, BEAM));
			assertEquals("the orbit chosen while the list was building is still coming", 1, flow.pending.size());
			assertEquals(ORBIT, flow.pendingOrbitId(NAME));
			flow.pollNow();
		});

		verify(store).assignBeam(536, NAME, BEAM);
		verify(store).assignOrbit(536, NAME, ORBIT);
	}

	/** The one test that lets the real {@value AssignFlow#RETRY_MS} ms timer (here 10 ms) do the polling. */
	@Test
	public void theTimerAppliesTheWaitingChoiceByItself() throws Exception
	{
		final CountDownLatch applied = new CountDownLatch(1);
		onEdt(() -> flow = new AssignFlow(store, index, () -> alive[0], applied::countDown, 10));
		when(index.isReady()).thenReturn(false);
		onEdt(() -> assertEquals(AssignFlow.Outcome.PENDING, flow.applyBeam(NAME, BEAM)));

		ready(NAME, TWO_IDS);
		assertTrue("the poll never came round", applied.await(5, TimeUnit.SECONDS));

		verify(store).assignBeam(536, NAME, BEAM);
		onEdt(() -> assertFalse(flow.retry.isRunning()));
	}

	// ---------------------------------------------------------------- the panel is gone

	@Test
	public void nothingIsWrittenOrRememberedOnceThePanelHasStopped() throws Exception
	{
		alive[0] = false;
		ready(NAME, TWO_IDS);
		onEdt(() ->
		{
			flow.applyBeam(NAME, BEAM);
			flow.applyOrbit(NAME, ORBIT);
			flow.applyBoth(NAME, BEAM, ORBIT);
		});
		verifyNoInteractions(store);

		when(index.isReady()).thenReturn(false);
		onEdt(() ->
		{
			assertEquals(AssignFlow.Outcome.PENDING, flow.applyBeam(NAME, BEAM));
			assertEquals("nothing is queued up for a store nobody owns", 0, flow.pending.size());
			assertFalse(flow.retry.isRunning());
		});
		verifyNoInteractions(store);
	}

	@Test
	public void stopDropsWhatWasWaitingUnwritten() throws Exception
	{
		when(index.isReady()).thenReturn(false);
		onEdt(() ->
		{
			flow.applyBeam(NAME, BEAM);
			flow.applyOrbit(NAME, ORBIT);
			flow.stop();

			assertEquals(0, flow.pending.size());
			assertFalse(flow.retry.isRunning());
			assertNull(flow.pendingBeamId(NAME));
			assertNull(flow.pendingOrbitId(NAME));
		});
		ready(NAME, TWO_IDS);
		onEdt(() -> flow.pollNow());
		verifyNoInteractions(store);
	}

	// ---------------------------------------------------------------- helpers

	/** The index answers {@code ids} for {@code name} (and nothing for anything else) from now on. */
	private void ready(String name, int[] ids)
	{
		when(index.isReady()).thenReturn(true);
		when(index.idsFor(anyString())).thenReturn(new int[0]);
		when(index.idsFor(name)).thenReturn(ids);
		when(index.idsFor(name.trim())).thenReturn(ids);
	}

	private static void onEdt(Runnable r) throws Exception
	{
		SwingUtilities.invokeAndWait(r);
	}
}
