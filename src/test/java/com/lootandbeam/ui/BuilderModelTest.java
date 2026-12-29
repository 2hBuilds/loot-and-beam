package com.lootandbeam.ui;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import com.lootandbeam.catalog.StockEffect;
import com.lootandbeam.model.BeamDefinition;
import com.lootandbeam.model.BeamLayer;
import com.lootandbeam.model.EffectDefaults;
import com.lootandbeam.model.EffectKind;
import com.lootandbeam.model.ObjectBudget;
import com.lootandbeam.model.OrbitDefinition;
import com.lootandbeam.model.OrbitDefinition.Direction;
import com.lootandbeam.model.OrbitDefinition.Lane;
import com.lootandbeam.model.OrbitDefinition.Pattern;
import java.awt.Color;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import javax.annotation.Nullable;
import org.junit.Assume;
import org.junit.Test;

/**
 * {@link BuilderModel}: layer add / remove / move / cap, the dirty flags, copy isolation, the render gate
 * ({@link BuilderModel#previewCopy}) that keeps unknown / unverified layers away from the engine, and the rules
 * the Workbench tab is a view over - the effect grid's ON/OFF toggles (I1) with their pair of pictures, the
 * EDITING step and its baseline, the one-layer removal undo, the snapshots that feed the
 * three tiles, the name helpers, the object budget (four of the drop tile's five objects as
 * {@code ObjectBudget} plans them; a toggle MAKES ROOM by cutting copies off the layers on the same tiles and
 * reports the cuts; counts and the eye never trim), the knobs the tab turns (size steps, lift steps, copies) -
 * and, since orbits (2026-09-07): the TWO HALVES of the bench ({@link BuilderModel#beamSnapshot()} /
 * {@link BuilderModel#orbitSnapshot()}, loaded together or one at a time, dirty on their own, bounded per
 * half), the two lanes with their direction, pace and pattern, the riders dealt by {@link Lane#phasesFor}, the
 * seed the model is given together with the store's answer about a stored size (L2), and the legacy ring row as
 * a view onto the current lane.
 *
 * <p>THE DEAL IS WRITTEN WHOLE (wave R1.5): {@link Lane#phasesFor} gives every copy of every shown rider of a
 * lane its place, and {@code BuilderModel.applySlots} writes all of them down - the layer's
 * {@link BeamLayer#orbitPhase} is its first copy's place and {@link BeamLayer#copyPhases} the rest - so
 * {@link BeamLayer#copyPhase}, which is what the renderer and the budget read copy by copy, hands back exactly the
 * dealt layout for every pattern. Two GROUPED quartets stand four together and four together, ALTERNATING
 * interleaves them, SHUFFLED is the hand its seed rolled. A single-copy layer keeps no array: its one place is its
 * phase. The tests below assert against {@link Lane#phasesFor} rather than against literals wherever the deal is
 * the thing under test.
 */
public class BuilderModelTest
{
	private final BuilderModel model = new BuilderModel();

	private BeamDefinition twoLayers()
	{
		final BeamDefinition d = BeamDefinition.newCustom("Two");
		d.layers.add(new BeamLayer("A"));
		d.layers.add(new BeamLayer("B"));
		return d;
	}

	private BeamDefinition threeLayers()
	{
		final BeamDefinition d = twoLayers();
		d.name = "Three";
		d.layers.add(new BeamLayer("C"));
		return d;
	}

	/** A verified catalogue entry: the only kind the grid offers. Index is clamped so a shrunken list still works. */
	private static StockEffect verified(int i)
	{
		final List<StockEffect> v = StockEffect.verifiedOnly();
		return v.get(Math.min(i, v.size() - 1));
	}

	/** Both halves have just been written to the store: what is on the bench is what is on disk. */
	private void markSaved()
	{
		model.markBeamSaved();
		model.markOrbitSaved();
	}

	/** What the pile registers of the working beam: the objects the plan spends of the pool. */
	private int objectCount()
	{
		return model.plan().used;
	}

	/** True while one more plain one-copy CENTRE layer can join, which is what the grid asks of a centre piece. */
	private boolean canAddLayer()
	{
		return model.canAddEffect(ONE);
	}

	/** Puts a layer on the bench the way an imported beam carries one: no room made, nothing trimmed. */
	private BeamLayer append(BeamLayer l)
	{
		model.working().layers.add(l);
		return l;
	}

	/** {@code n} layers naming effects the catalogue does not know: storage taken, nothing drawn. */
	private void appendUnknown(int n)
	{
		for (int i = 0; i < n; i++)
		{
			append(new BeamLayer("E" + i));
		}
	}

	/** {@code n} layers of {@code e} as the catalogue seeds it. */
	private void appendCopies(StockEffect e, int n)
	{
		for (int i = 0; i < n; i++)
		{
			append(e.defaultLayer());
		}
	}

	/** The pace of the model's current ring as the old speed row read it: 0 while parked, else the magnitude. */
	private static int ringSpeed(BuilderModel m)
	{
		return m.direction(m.lane()) == Direction.IDLE ? BuilderModel.RING_SPEED_PARKED : m.speed(m.lane());
	}

	/** The old speed row on the current ring: parked, or a pace that also turns a parked ring clockwise again. */
	private static boolean setRingSpeed(BuilderModel m, int speed)
	{
		if (speed == BuilderModel.RING_SPEED_PARKED)
		{
			return m.setDirection(m.lane(), Direction.IDLE);
		}
		if (!BuilderModel.isLaneSpeed(speed))
		{
			return false;
		}
		boolean changed = false;
		if (m.direction(m.lane()) == Direction.IDLE)
		{
			changed = m.setDirection(m.lane(), Direction.CLOCKWISE);
		}
		return m.setSpeed(m.lane(), speed) | changed;
	}

	@Test
	public void emptyModelRefusesEverything()
	{
		assertFalse(model.hasDefinition());
		assertNull(model.working());
		assertNull(model.snapshot());
		assertFalse(model.canAddEffect(ONE));
		assertFalse(model.removeLayer(0));
		assertEquals(-1, model.moveLayer(0, 1));
		assertFalse(model.setEnabled(0, false));
		assertFalse(model.setName("x"));
		assertFalse(model.editLayer(0, l -> l.scalePct = 50));
		assertNull(model.layer(0));
		assertFalse(model.isDirty());
		assertEquals("the ring cursor still reads its default", 0, model.lane());
		assertFalse(model.setLane(1));
		assertFalse(model.addRing());
		assertFalse(model.removeRing(0));
		assertFalse(model.setRadius(0, 200));
		assertFalse(model.setPlaces(0, 10));
		assertEquals("there is no ring without a beam on the workbench", 0, model.riderCapacity());
		assertEquals(0, model.riderCount());
	}

	@Test
	public void loadCopiesAndClearsDirty()
	{
		final BeamDefinition src = twoLayers();
		model.load(src);
		assertTrue(model.hasDefinition());
		assertFalse(model.isDirty());
		final BeamDefinition w = model.working();
		assertNotNull(w);
		assertNotSame(src, w);
		assertEquals(src.id, w.id);
		assertEquals(2, w.layers.size());
		assertNotSame(src.layers.get(0), w.layers.get(0));
		assertEquals(src.layers.get(0), w.layers.get(0));

		// editing the working copy leaves the source alone
		model.editLayer(0, l -> l.scalePct = 300);
		assertEquals(100, src.layers.get(0).scalePct);
		assertEquals(300, w.layers.get(0).scalePct);
	}

	/**
	 * Names the catalogue does not know are never drawn and cost no object, and they are stored with the centre
	 * pieces, so this is the CENTRE half's storage bound alone ({@link BeamDefinition#MAX_CENTRE_LAYERS}, what a
	 * saved beam holds) - never the flat {@link BeamDefinition#MAX_LAYERS}, which is the three halves together.
	 */
	@Test
	public void theCentreStorageBoundIsTheCentreHalfsAlone()
	{
		model.load(BeamDefinition.newCustom("cap"));
		assertTrue(canAddLayer());
		appendUnknown(BeamDefinition.MAX_CENTRE_LAYERS);
		assertFalse(model.hasStorageRoom(ONE));
		assertEquals(BeamDefinition.MAX_CENTRE_LAYERS, model.layerCount());
		assertEquals(BeamDefinition.MAX_CENTRE_LAYERS, model.centreLayerCount());
		assertEquals(BeamDefinition.MAX_CENTRE_LAYERS, model.maxCentreLayers());
		assertEquals("none of them is drawn", 0, objectCount());
		assertTrue(model.isDirty());
	}

	@Test
	public void removeLayerChecksBounds()
	{
		model.load(twoLayers());
		assertFalse(model.removeLayer(-1));
		assertFalse(model.removeLayer(2));
		assertFalse(model.isDirty());
		assertTrue(model.removeLayer(0));
		assertEquals(1, model.layerCount());
		assertEquals("B", model.layer(0).effect);
		assertTrue(model.isDirty());
	}

	@Test
	public void moveLayerSwapsNeighboursAndStopsAtTheEdges()
	{
		model.load(twoLayers());
		assertEquals(-1, model.moveLayer(0, -1));
		assertEquals(-1, model.moveLayer(1, 1));
		assertEquals(-1, model.moveLayer(0, 0));
		assertEquals(-1, model.moveLayer(5, -1));
		assertFalse(model.isDirty());

		assertEquals(1, model.moveLayer(0, 1));
		assertEquals("B", model.layer(0).effect);
		assertEquals("A", model.layer(1).effect);
		assertTrue(model.isDirty());

		assertEquals(0, model.moveLayer(1, -1));
		assertEquals("A", model.layer(0).effect);
	}

	@Test
	public void enableAndNameOnlyDirtyOnRealChanges()
	{
		model.load(twoLayers());
		assertTrue(model.setEnabled(0, true));
		assertFalse("already enabled", model.isDirty());
		assertTrue(model.setEnabled(0, false));
		assertTrue(model.isDirty());
		assertFalse(model.layer(0).enabled);

		markSaved();
		assertTrue(model.setName("Two"));
		assertFalse("same name", model.isDirty());
		assertTrue(model.setName("  Renamed  "));
		assertEquals("Renamed", model.working().name);
		assertTrue(model.isDirty());
	}

	@Test
	public void editLayerNormalisesAndDirties()
	{
		model.load(twoLayers());
		assertTrue(model.editLayer(1, l ->
		{
			l.scalePct = 5000;
			l.faceOffset = 2048 + 5;
			l.alpha = 999;
			l.startPct = -1;
		}));
		final BeamLayer l = model.layer(1);
		assertEquals(1000, l.scalePct);
		assertEquals(5, l.faceOffset);
		assertEquals(BeamLayer.MAX_ALPHA, l.alpha);
		assertEquals(99, l.startPct);
		assertTrue(model.isDirty());
	}

	@Test
	public void markingBothHalvesSavedClearsTheFlag()
	{
		model.load(twoLayers());
		assertTrue(model.setName("Renamed"));
		assertTrue(model.isDirty());
		markSaved();
		assertFalse(model.isDirty());
	}

	@Test
	public void snapshotIsIndependentOfTheWorkingCopy()
	{
		model.load(twoLayers());
		final BeamDefinition snap = model.snapshot();
		assertNotNull(snap);
		assertNotSame(model.working(), snap);
		assertEquals(model.working().id, snap.id);
		snap.layers.get(0).scalePct = 777;
		snap.layers.remove(1);
		assertEquals(100, model.layer(0).scalePct);
		assertEquals(2, model.layerCount());
		assertFalse("snapshots never dirty the model", model.isDirty());
	}

	@Test
	public void loadNullClearsTheModel()
	{
		model.load(twoLayers());
		assertTrue(model.setName("Renamed"));
		assertTrue(model.isDirty());
		model.load(null);
		assertFalse(model.hasDefinition());
		assertFalse(model.isDirty());
	}

	@Test
	public void loadNormalisesBrokenInput()
	{
		final BeamDefinition d = BeamDefinition.newCustom("");
		final BeamLayer bad = new BeamLayer("A");
		bad.scalePct = 0;
		d.layers.add(bad);
		d.layers.add(null);
		d.layers.add(new BeamLayer(""));
		model.load(d);
		assertEquals(1, model.layerCount());
		assertEquals(5, model.layer(0).scalePct);
		assertEquals("Custom beam", model.working().name);
	}

	// ---------------------------------------------------------------- the render gate

	/** Any catalogue entry whose flag is still false, or null once Phase 3 has verified them all. */
	private static StockEffect anyUnverified()
	{
		for (StockEffect e : StockEffect.values())
		{
			if (!e.isVerified())
			{
				return e;
			}
		}
		return null;
	}

	@Test
	public void isRenderableRequiresAVerifiedCatalogueName()
	{
		assertFalse(BuilderModel.isRenderable(null));
		assertFalse(BuilderModel.isRenderable(new BeamLayer(null)));
		assertFalse(BuilderModel.isRenderable(new BeamLayer("NO_SUCH_EFFECT")));
		assertTrue(BuilderModel.isRenderable(new BeamLayer(StockEffect.verifiedOnly().get(0).name())));
		final StockEffect unverified = anyUnverified();
		Assume.assumeTrue("the catalogue currently ships unverified entries", unverified != null);
		assertFalse(BuilderModel.isRenderable(new BeamLayer(unverified.name())));
	}

	@Test
	public void previewCopySwitchesOffUnknownAndUnverifiedLayersAndLeavesTheSourceAlone()
	{
		final StockEffect unverified = anyUnverified();
		Assume.assumeTrue("the catalogue currently ships unverified entries", unverified != null);
		final BeamDefinition d = BeamDefinition.newCustom("mixed");
		d.layers.add(new BeamLayer(StockEffect.verifiedOnly().get(0).name()));
		d.layers.add(new BeamLayer("NO_SUCH_EFFECT"));
		d.layers.add(new BeamLayer(unverified.name()));

		final BeamDefinition p = BuilderModel.previewCopy(d);
		assertNotSame(d, p);
		assertEquals(d.id, p.id);
		assertEquals("layers are disabled, never dropped", 3, p.layers.size());
		assertTrue(p.layers.get(0).enabled);
		assertFalse(p.layers.get(1).enabled);
		assertFalse(p.layers.get(2).enabled);
		assertFalse("the verified layer still previews", p.isEmpty());
		for (BeamLayer l : d.layers)
		{
			assertTrue("the working definition keeps the layer as the user left it", l.enabled);
		}
	}

	@Test
	public void previewCopyOfOnlyUnverifiedLayersIsEmptySoThePreviewClears()
	{
		final StockEffect unverified = anyUnverified();
		Assume.assumeTrue("the catalogue currently ships unverified entries", unverified != null);
		final BeamDefinition d = BeamDefinition.newCustom("risky");
		d.layers.add(new BeamLayer(unverified.name()));
		d.layers.add(new BeamLayer("NO_SUCH_EFFECT"));
		assertFalse(d.isEmpty());
		assertTrue(BuilderModel.previewCopy(d).isEmpty());
	}

	@Test
	public void previewCopyKeepsAUserDisabledVerifiedLayerOff()
	{
		final BeamDefinition d = BeamDefinition.newCustom("off");
		final BeamLayer l = new BeamLayer(StockEffect.verifiedOnly().get(0).name());
		l.enabled = false;
		d.layers.add(l);
		assertFalse(BuilderModel.previewCopy(d).layers.get(0).enabled);
		assertTrue(BuilderModel.previewCopy(d).isEmpty());
	}

	// ---------------------------------------------------------------- the effect grid's toggles

	@Test
	public void anEmptyModelIsIdleAndRefusesEveryStep()
	{
		assertEquals(BuilderModel.Step.IDLE, model.step());
		assertFalse("no beam open, nothing to edit", model.beginEdit(0));
		assertNull("no beam open, nothing to toggle into", model.toggleEffect(verified(0)));
		assertEquals(-1, model.indexOfEffect(verified(0).name()));
		assertEquals(-1, model.editingIndex());
		assertFalse(model.canRestoreRemoved());
		assertFalse(model.restoreRemoved());
		// the no-op exits must be safe to call from any state
		model.finishEdit();
		model.forgetRemoved();
		assertEquals(BuilderModel.Step.IDLE, model.step());
	}

	@Test
	public void indexOfEffectFindsTheLayerThatCellStandsFor()
	{
		assertEquals("nothing loaded", -1, model.indexOfEffect("A"));
		model.load(twoLayers());
		assertEquals(0, model.indexOfEffect("A"));
		assertEquals(1, model.indexOfEffect("B"));
		assertEquals(-1, model.indexOfEffect("C"));
		assertEquals(-1, model.indexOfEffect(null));

		append(new BeamLayer("A"));
		assertEquals("an imported beam with the same effect twice answers with the first", 0,
			model.indexOfEffect("A"));
	}

	@Test
	public void toggleAddsTheEffect()
	{
		final StockEffect e = verified(0);
		model.load(twoLayers());

		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(e));
		assertEquals(3, model.layerCount());
		assertEquals(e.name(), model.layer(2).effect);
		assertEquals("the catalogue defaults", 100, model.layer(2).scalePct);
		assertTrue(model.isDirty());
		assertEquals(2, model.indexOfEffect(e.name()));

	}

	@Test
	public void togglingTheSameEffectAgainTakesItOutWithTheUsualUndo()
	{
		final StockEffect e = verified(0);
		model.load(twoLayers());
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(e));

		assertEquals(BuilderModel.Toggle.REMOVED, model.toggleEffect(e));
		assertEquals(2, model.layerCount());
		assertEquals("the cell is no longer selected", -1, model.indexOfEffect(e.name()));

		assertTrue("a toggle off is a removal, so the ten-second undo is offered", model.canRestoreRemoved());
		assertTrue(model.restoreRemoved());
		assertEquals(3, model.layerCount());
		assertEquals(e.name(), model.layer(2).effect);
	}

	@Test
	public void togglingOnAFullCentreHalfIsRefusedAndChangesNothing()
	{
		Assume.assumeFalse("the first verified effect must be a centre piece", BuilderModel.isRiderEffect(verified(0)));
		model.load(BeamDefinition.newCustom("full"));
		appendUnknown(BeamDefinition.MAX_CENTRE_LAYERS);
		assertEquals(BuilderModel.Toggle.REFUSED_FULL, model.toggleEffect(verified(0)));
		assertEquals(BeamDefinition.MAX_CENTRE_LAYERS, model.layerCount());

		assertTrue("but a layer already in the beam can still be toggled off", model.removeLayer(0));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(verified(0)));
	}

	/**
	 * I1: turning a cell off and on again is a FRESH layer - nothing remembers the size, colour or lift the last
	 * one was given. The ten-second undo is the way back to the layer as it was, and it is a different door.
	 */
	@Test
	public void reAddingAnEffectStartsFromTheDefaults()
	{
		final StockEffect e = verified(0);
		model.load(twoLayers());
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(e));
		final BeamLayer seeded = model.layer(2).copy();
		assertTrue(model.editLayer(2, l ->
		{
			l.scalePct = 150;
			l.color1 = "ABCDEF";
			l.heightOffset = 128;
		}));
		final BeamLayer asItWas = model.layer(2).copy();

		assertEquals(BuilderModel.Toggle.REMOVED, model.toggleEffect(e));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(e));
		final BeamLayer back = model.layer(2);
		assertEquals("clicking a cell on again seeds it afresh", seeded, back);
		assertNotSame("and it is a new layer, not the one that left", seeded, back);
		assertFalse("the settings it was given are remembered nowhere", asItWas.equals(back));
		assertNull(back.color1);
	}

	/**
	 * The x on a row (and "Remove layer") fills the ten-second undo, which puts the layer back AS IT WAS - and
	 * that is the only memory there is: the cell itself starts from the defaults again (I1).
	 */
	@Test
	public void theXOnARowFillsTheUndoAndNothingElse()
	{
		final StockEffect e = verified(0);
		model.load(BeamDefinition.newCustom("one"));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(e));
		final int seededSpin = model.layer(0).spinSpeed;
		Assume.assumeTrue("the seed is not the spin we are about to set", seededSpin != BuilderModel.SPIN_FAST);
		assertTrue(model.editLayer(0, l -> l.spinSpeed = BuilderModel.SPIN_FAST));

		assertTrue("the x on the layer row, not the grid", model.removeLayer(0));
		assertTrue(model.canRestoreRemoved());
		assertTrue(model.restoreRemoved());
		assertEquals("the undo brings the layer back as the user had it", BuilderModel.SPIN_FAST,
			model.layer(0).spinSpeed);

		assertTrue(model.removeLayer(0));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(e));
		assertEquals("but the cell turned on again is a fresh layer", seededSpin, model.layer(0).spinSpeed);
	}

	/**
	 * A hidden layer turned off and on again comes back VISIBLE, because what comes back is a fresh seeded layer
	 * (I1): a click that added an invisible layer would look like nothing at all - the cell ticks, the caption
	 * says ADDED, and the beam looks exactly as it did. The undo is the one door that brings the hidden layer
	 * itself back, eye and all.
	 */
	@Test
	public void reAddingAHiddenEffectBringsItBackVisible()
	{
		final StockEffect e = verified(0);
		model.load(BeamDefinition.newCustom("one"));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(e));
		final int at = model.indexOfEffect(e.name());
		final int seededScale = model.layer(at).scalePct;
		assertTrue(model.editLayer(at, l ->
		{
			l.scalePct = 150;
			l.color1 = "ABCDEF";
		}));
		assertTrue("the eye on the layer row", model.setEnabled(at, false));

		assertEquals(BuilderModel.Toggle.REMOVED, model.toggleEffect(e));
		assertTrue("the undo has the layer exactly as it was", model.canRestoreRemoved());
		assertTrue(model.restoreRemoved());
		final BeamLayer undone = model.layer(model.indexOfEffect(e.name()));
		assertFalse("eye and all", undone.enabled);
		assertEquals(150, undone.scalePct);

		assertEquals(BuilderModel.Toggle.REMOVED, model.toggleEffect(e));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(e));
		final BeamLayer back = model.layer(model.indexOfEffect(e.name()));
		assertTrue("putting an effect in the beam is asking to see it", back.enabled);
		assertEquals("and its settings are the catalogue's again", seededScale, back.scalePct);
		assertNull(back.color1);
	}

	@Test
	public void theGridIsIdleOnly()
	{
		model.load(twoLayers());
		assertTrue(model.beginEdit(0));
		assertNull("the grid is not on the editing screen", model.toggleEffect(verified(0)));
		assertEquals(2, model.layerCount());
		model.finishEdit();
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(verified(0)));
	}

	// ---------------------------------------------------------------- the editing step

	@Test
	public void beginEditGuardsAndFinishEditReturnsToIdle()
	{
		model.load(twoLayers());
		assertFalse(model.beginEdit(-1));
		assertFalse(model.beginEdit(2));
		assertEquals(BuilderModel.Step.IDLE, model.step());
		assertEquals(-1, model.editingIndex());

		assertTrue(model.beginEdit(1));
		assertEquals(BuilderModel.Step.EDITING, model.step());
		assertEquals(1, model.editingIndex());
		assertFalse("already in a step", model.beginEdit(0));

		model.finishEdit();
		assertEquals(BuilderModel.Step.IDLE, model.step());
		assertEquals(-1, model.editingIndex());
	}

	@Test
	public void removingTheLayerBeingEditedEndsTheStepAndOthersShiftTheIndex()
	{
		model.load(threeLayers());
		assertTrue(model.beginEdit(1));
		assertTrue(model.removeLayer(1));
		assertEquals("the layer being edited is gone", BuilderModel.Step.IDLE, model.step());
		assertEquals(-1, model.editingIndex());
		assertEquals(2, model.layerCount());
		assertTrue("the removal has its own undo", model.canRestoreRemoved());

		model.load(threeLayers());
		assertTrue(model.beginEdit(2));
		assertTrue(model.removeLayer(0));
		assertEquals(BuilderModel.Step.EDITING, model.step());
		assertEquals("the edited layer slid down one", 1, model.editingIndex());
		assertEquals("C", model.layer(model.editingIndex()).effect);
		assertTrue(model.restoreRemoved());
		assertEquals(2, model.editingIndex());
		assertEquals("C", model.layer(model.editingIndex()).effect);
	}

	@Test
	public void loadAbandonsAnyStepInProgress()
	{
		model.load(twoLayers());
		assertTrue(model.beginEdit(1));
		assertTrue(model.editLayer(1, l -> l.scalePct = 150));

		model.load(threeLayers());
		assertEquals(BuilderModel.Step.IDLE, model.step());
		assertEquals(-1, model.editingIndex());
		assertFalse(model.isDirty());
		assertEquals(3, model.layerCount());
		assertEquals("the edit was to the beam that was open", 100, model.layer(1).scalePct);
	}

	// ---------------------------------------------------------------- the three pictures

	@Test
	public void theCentreTileIsNullWithNothingLoadedAndADeepCopyOfTheBeamOtherwise()
	{
		assertNull(model.snapshot());
		model.load(twoLayers());
		final BeamDefinition together = model.snapshot();
		assertNotNull(together);
		assertNotSame(model.working(), together);
		assertEquals(2, together.layers.size());
		assertEquals(model.working().id, together.id);
		assertEquals(model.layer(0), together.layers.get(0));

		together.layers.get(0).scalePct = 777;
		assertEquals("mutating a snapshot never reaches the model", 100, model.layer(0).scalePct);
		together.layers.clear();
		assertEquals(2, model.layerCount());
	}

	@Test
	public void theCentreTileFollowsEveryChangeWhileEditing()
	{
		model.load(twoLayers());
		assertTrue(model.beginEdit(1));
		assertTrue(model.editLayer(1, l -> l.scalePct = 150));

		final BeamDefinition together = model.snapshot();
		assertNotNull(together);
		assertEquals(2, together.layers.size());
		assertEquals("B", together.layers.get(1).effect);
		assertEquals("THIS LAYER follows every change", 150, together.layers.get(1).scalePct);

		together.layers.get(1).scalePct = 777;
		assertEquals(150, model.layer(1).scalePct);
	}

	@Test
	public void theCentreTileNeverHoldsMoreCentrePiecesThanASavedBeamStores()
	{
		Assume.assumeFalse("the first verified effect must be a centre piece", BuilderModel.isRiderEffect(verified(0)));
		model.load(BeamDefinition.newCustom("full"));
		appendUnknown(BeamDefinition.MAX_CENTRE_LAYERS);
		assertEquals(BuilderModel.Toggle.REFUSED_FULL, model.toggleEffect(verified(0)));
		assertEquals("never more centre pieces than the beam library stores", BeamDefinition.MAX_CENTRE_LAYERS,
			model.snapshot().layers.size());
		assertEquals(BeamDefinition.MAX_CENTRE_LAYERS, model.beamSnapshot().layers.size());
	}

	@Test
	public void theGridCutsNothingWhilethePoolHasRoom()
	{
		assumeBudgetEffects();
		final List<StockEffect> ones = oneObjectEffects();
		Assume.assumeTrue("the catalogue must offer three verified one-object effects", ones.size() >= 3);
		model.load(BeamDefinition.newCustom("budget"));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(FOUR));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(ones.get(0)));
		assertEquals("5 of 60 objects", model.budgetLabel());
		assertEquals("no room to make: the pool has 60", BuilderModel.Toggle.ADDED, model.toggleEffect(TWO));
		assertEquals("the four stay whole", StockEffect.CREATURE_COPIES, model.layer(0).count);
		assertEquals("the fire keeps its overlay", 2, costOf(TWO));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(ones.get(1)));
		assertEquals(StockEffect.CREATURE_COPIES, model.layer(0).count);
		assertEquals("4 + 1 + 2 + 1", 8, objectCount());
		assertEquals(4, model.snapshot().layers.size());
		assertTrue("eight of sixty: the next cell is open", model.canAddEffect(ones.get(2)));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(ones.get(2)));
		assertEquals(9, objectCount());
		assertEquals(5, model.snapshot().layers.size());
		assertTrue(model.lastMadeRoom().isEmpty());
	}

	// ---------------------------------------------------------------- removal undo

	@Test
	public void removeThenRestorePutsTheLayerBackAtItsIndex()
	{
		model.load(threeLayers());
		final BeamLayer removed = model.layer(1).copy();
		assertFalse(model.canRestoreRemoved());
		assertTrue(model.removeLayer(1));
		assertEquals(2, model.layerCount());
		assertTrue(model.canRestoreRemoved());

		assertTrue(model.restoreRemoved());
		assertEquals(3, model.layerCount());
		assertEquals("back at its old index", "B", model.layer(1).effect);
		assertEquals(removed, model.layer(1));
		assertEquals("C", model.layer(2).effect);
		assertFalse("the model remembers exactly one removal", model.canRestoreRemoved());
		assertFalse(model.restoreRemoved());
		assertEquals(3, model.layerCount());
	}

	@Test
	public void theNextMutationOrForgetRemovedDropsTheUndo()
	{
		model.load(twoLayers());
		assertTrue(model.removeLayer(0));
		assertTrue(model.setEnabled(0, true));
		assertTrue("a no-op change is not a mutation", model.canRestoreRemoved());
		assertTrue(model.editLayer(0, l -> l.scalePct = 60));
		assertFalse("the beam moved on", model.canRestoreRemoved());
		assertFalse(model.restoreRemoved());
		assertEquals(1, model.layerCount());

		model.load(twoLayers());
		assertTrue(model.removeLayer(1));
		model.forgetRemoved();
		assertFalse("the tab's ten-second timer expired", model.canRestoreRemoved());
		assertFalse(model.restoreRemoved());
	}

	// ---------------------------------------------------------------- the orbit

	/** Puts a layer on a circle the way the tab's Orbit row does. */
	private void orbit(int index, int radius, int speed, int phase)
	{
		assertTrue(model.editLayer(index, l ->
		{
			l.orbitRadius = radius;
			l.orbitSpeed = speed;
			l.orbitPhase = phase;
		}));
	}

	// ---------------------------------------------------------------- the object budget

	/** The one-object effect the budget tests lean on: bundled RuneLite's own beam, verified for good. */
	private static final StockEffect ONE = StockEffect.CLASSIC;
	/** An overlay effect: two objects per copy. */
	private static final StockEffect TWO = StockEffect.FIRE;
	/** A verified creature: four minis by default. */
	private static final StockEffect FOUR = StockEffect.BABY_BLUE_DRAGON;

	private static void assumeBudgetEffects()
	{
		Assume.assumeTrue("CLASSIC must be a verified one-object effect",
			ONE.isVerified() && !ONE.getRecipe().halfCycleOverlay);
		Assume.assumeTrue("FIRE must be a verified overlay effect",
			TWO.isVerified() && TWO.getRecipe().halfCycleOverlay);
		Assume.assumeTrue("BABY_BLUE_DRAGON must be a verified creature",
			FOUR.isVerified() && FOUR.getKind() == EffectKind.CREATURE);
	}

	/** The contract's worked example: four dragons, a one-shot strike and an overlay effect. */
	private static final StockEffect DRAGONS = StockEffect.BABY_GREEN_DRAGON;
	private static final StockEffect LIGHTNING = StockEffect.LIGHTNING_STRIKE;
	private static final StockEffect FIRE = StockEffect.FIRE;
	/** What the notice calls the trimmed dragons. */
	private static final String DRAGONS_NOW_TWO = "Baby green dragon now x2";

	private static void assumeWorkedExampleEffects()
	{
		Assume.assumeTrue("BABY_GREEN_DRAGON must be a verified creature that arrives as four",
			DRAGONS.isVerified() && DRAGONS.defaultLayer().count == StockEffect.CREATURE_COPIES);
		Assume.assumeTrue("LIGHTNING_STRIKE must be a verified one-object effect",
			LIGHTNING.isVerified() && !LIGHTNING.getRecipe().halfCycleOverlay && LIGHTNING.defaultLayer().count == 1);
		Assume.assumeTrue("FIRE must be a verified overlay effect", FIRE.isVerified() && FIRE.getRecipe().halfCycleOverlay);
		Assume.assumeTrue("Baby green dragon".equals(DRAGONS.getDisplayName()));
	}

	/**
	 * Every verified CENTRE PIECE that puts one object on the drop tile: no half-cycle overlay, one copy, and
	 * not something the ring would carry (a rider joins on the beam's ring instead, which is a different sum).
	 */
	private static List<StockEffect> oneObjectEffects()
	{
		final List<StockEffect> out = new ArrayList<>();
		for (StockEffect e : StockEffect.verifiedOnly())
		{
			if (!e.getRecipe().halfCycleOverlay && e.defaultLayer().count == 1 && !isRider(e))
			{
				out.add(e);
			}
		}
		return out;
	}

	/** True for an effect the ring carries: the Orbit half of the grid (creatures, items, scenery). */
	private static boolean isRider(StockEffect e)
	{
		final EffectKind k = e.getKind();
		return (k == EffectKind.CREATURE || k == EffectKind.ITEM || k == EffectKind.SCENERY)
			&& !e.getRecipe().centreOnly;
	}

	/** Verified creatures the ring carries - what the Orbit grid offers, in catalogue order. */
	/** A verified rider creature that is none of {@code except}, or an assumption failure. */
	private static StockEffect otherRider(StockEffect... except)
	{
		for (StockEffect e : riderCreatures())
		{
			if (!Arrays.asList(except).contains(e))
			{
				return e;
			}
		}
		Assume.assumeTrue("one more verified rider creature", false);
		return null;
	}

	private static List<StockEffect> riderCreatures()
	{
		final List<StockEffect> out = new ArrayList<>();
		for (StockEffect e : StockEffect.verifiedOnly())
		{
			if (e.getKind() == EffectKind.CREATURE && !e.getRecipe().centreOnly)
			{
				out.add(e);
			}
		}
		return out;
	}

	/** The copy count of the layer that cell stands for. */
	private int countOf(StockEffect e)
	{
		final int index = model.indexOfEffect(e.name());
		assertTrue(e + " is in the beam", index >= 0);
		return model.layer(index).count;
	}

	/** The objects the plan draws of the layer that cell stands for. */
	private int costOf(StockEffect e)
	{
		return model.objectCost(model.indexOfEffect(e.name()));
	}

	@Test
	public void theBudgetIsSixtyObjectsAndNothingLoadedAsksForNone()
	{
		assertEquals(BeamDefinition.MAX_OBJECTS, model.maxObjects());
		assertEquals(60, model.maxObjects());
		assertEquals(0, objectCount());
		assertEquals(0, model.objectCost(0));
		assertEquals("0 of 60 objects", model.budgetLabel());
		assertFalse(model.canAddEffect(ONE));
		assertFalse(model.canAddEffect(null));
		assertFalse(model.canSetCount(0, 1));
		assertFalse(model.setCount(0, 1));
		assertFalse(model.stepSize(0, 1));
		assertFalse(model.stepLift(0, 1));
		assertFalse(model.isDirty());
	}

	@Test
	public void objectCountIsWhatThePlanDrawsOfTheEnabledLayers()
	{
		assumeBudgetEffects();
		final StockEffect unverified = anyUnverified();
		final BeamDefinition d = BeamDefinition.newCustom("mixed");
		d.layers.add(new BeamLayer(ONE.name()));
		d.layers.add(new BeamLayer(TWO.name()));
		d.layers.add(new BeamLayer("NO_SUCH_EFFECT"));
		final BeamLayer hidden = new BeamLayer(ONE.name());
		hidden.enabled = false;
		d.layers.add(hidden);
		if (unverified != null)
		{
			d.layers.add(new BeamLayer(unverified.name()));
		}
		model.load(d);

		assertEquals("one for the beam, two for the overlay effect, nothing for the rest", 3, objectCount());
		assertEquals("3 of 60 objects", model.budgetLabel());
		assertEquals(1, model.objectCost(0));
		assertEquals("an overlay effect draws two objects while its overlay fits", 2, model.objectCost(1));
		assertEquals("an effect the catalogue does not know is never drawn", 0, model.objectCost(2));
		assertEquals("a hidden layer is not drawn, so it costs nothing until the eye shows it", 0, model.objectCost(3));
		if (unverified != null)
		{
			assertEquals("an unverified effect is never drawn", 0, model.objectCost(4));
		}
		assertEquals(0, model.objectCost(-1));
		assertEquals(0, model.objectCost(99));

		assertTrue(model.setEnabled(3, true));
		assertEquals("showing the hidden layer charges it, and the overlay still fits", 4, objectCount());
		assertEquals(1, model.objectCost(3));
		assertEquals(2, model.objectCost(1));
		assertTrue("three layers draw, so one more can still be made room for", canAddLayer());
		assertTrue(model.editLayer(1, l -> l.count = 2));
		assertEquals("two copies of the overlay effect with their overlays, beside two beams", 6, objectCount());
		assertEquals("6 of 60 objects", model.budgetLabel());
		assertEquals(4, model.objectCost(1));
		assertTrue(model.editLayer(1, l -> l.count = 3));
		assertEquals("three copies and their overlays: the header says exactly what the pool takes", 8, objectCount());
		assertEquals("8 of 60 objects", model.budgetLabel());
		assertEquals(6, model.objectCost(1));
		assertEquals("the beam behind the copies still draws", 1, model.objectCost(3));
		assertTrue(canAddLayer());
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(StockEffect.CLASSIC_TALL));
		assertEquals("nothing is cut for the new layer", 3, model.layer(1).count);
		assertEquals(9, objectCount());
		assertEquals(1, model.objectCost(3));
		assertTrue(model.lastMadeRoom().isEmpty());
	}

	@Test
	public void canAddLayerNeedsAStorageSlotAndAFreeObject()
	{
		assumeBudgetEffects();
		for (int i = 0; i < BeamDefinition.MAX_CENTRE_LAYERS; i++)
		{
			model.load(BeamDefinition.newCustom("budget"));
			appendCopies(ONE, i);
			assertTrue("room for one more: " + i, canAddLayer());
			assertTrue(model.canAddEffect(ONE));
			append(ONE.defaultLayer());
			assertEquals(i + 1, objectCount());
		}
		assertEquals("10 of 60 objects", model.budgetLabel());
		assertFalse("the centre half is full, with objects to spare", canAddLayer());
		assertTrue(model.objectCost(0) > 0 && objectCount() < model.maxObjects());
		assertFalse(model.canAddEffect(ONE));
		assertEquals(BuilderModel.Toggle.REFUSED_FULL, model.toggleEffect(StockEffect.CLASSIC_TALL));
		assertEquals(10, model.layerCount());
		assertTrue("a layer can still leave", model.removeLayer(0));
		assertTrue(canAddLayer());
		assertEquals("9 of 60 objects", model.budgetLabel());
		assertTrue(model.canRestoreRemoved());
		assertTrue(model.restoreRemoved());
		assertEquals("10 of 60 objects", model.budgetLabel());
	}

	@Test
	public void anOverlayEffectKeepsItsOverlayWhileThePoolHasRoom()
	{
		assumeBudgetEffects();
		model.load(BeamDefinition.newCustom("fire"));
		appendCopies(ONE, 3);
		assertTrue(model.canAddEffect(TWO));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(TWO));
		assertEquals(4, model.layerCount());
		assertEquals("the overlay stays: nothing is short", 2, model.objectCost(3));
		assertTrue(model.lastMadeRoom().isEmpty());
		assertEquals("5 of 60 objects", model.budgetLabel());
		assertTrue("a fifth layer is welcome", model.canAddEffect(StockEffect.CLASSIC_TALL));
		assertTrue("hiding a beam changes nothing for the overlay", model.setEnabled(0, false));
		assertEquals(2, model.objectCost(3));
		assertEquals("4 of 60 objects", model.budgetLabel());
	}

	@Test
	public void toggleSeedsACreatureAsFourMinisOnTheRing()
	{
		assumeBudgetEffects();
		model.load(BeamDefinition.newCustom("four"));
		assertTrue(model.canAddEffect(FOUR));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(FOUR));
		final BeamLayer l = model.layer(0);
		assertEquals(FOUR.name(), l.effect);
		assertEquals("four copies", StockEffect.CREATURE_COPIES, l.count);
		assertEquals("at the one rider seed", StockEffect.RIDER_SEED_SCALE, l.scalePct);
		assertEquals("on the current lane", 40, l.orbitRadius);
		assertEquals("at the lane's pace, clockwise", OrbitDefinition.DEFAULT_SPEED, l.orbitSpeed);
		assertTrue(l.onRing());
		assertTrue(l.orbitWalk);
		assertEquals(0, l.orbitPhase);
		assertTrue(l.enabled);
		assertEquals("the catalogue's own layer but for the lane", StockEffect.RIDER_SEED_SCALE,
			FOUR.defaultLayer().scalePct);
		assertEquals(4, model.riderCount());
		assertEquals("nothing on the centre: the pile's four places", 4, model.riderCapacity());
		assertEquals(4, objectCount());
		assertEquals(4, model.objectCost(0));
		assertEquals("4 of 60 objects", model.budgetLabel());
		assertTrue("a beam fits", model.canAddEffect(ONE));
		assertTrue("and an overlay effect", model.canAddEffect(TWO));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(TWO));
		assertEquals("the four stay whole", StockEffect.CREATURE_COPIES, model.layer(0).count);
		assertEquals("the fire keeps its overlay", 2, model.objectCost(1));
		assertEquals(6, objectCount());
		assertTrue("nothing was cut", model.lastMadeRoom().isEmpty());
	}

	@Test
	public void toggleGivesACreatureAllItsCopiesWhateverElseIsOnTheBench()
	{
		assumeBudgetEffects();
		model.load(BeamDefinition.newCustom("pair"));
		appendCopies(ONE, 2);
		assertTrue(model.canAddEffect(FOUR));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(FOUR));
		assertEquals("all four copies fit", StockEffect.CREATURE_COPIES, model.layer(2).count);
		assertEquals("still minis, still on the lane", StockEffect.RIDER_SEED_SCALE, model.layer(2).scalePct);
		assertEquals(40, model.layer(2).orbitRadius);
		assertEquals(OrbitDefinition.DEFAULT_SPEED, model.layer(2).orbitSpeed);
		assertEquals(6, objectCount());
		assertTrue("its own seeded count is not a cut", model.lastMadeRoom().isEmpty());

		// Four beams and a creature: still nothing to cut.
		model.load(BeamDefinition.newCustom("busy"));
		appendCopies(ONE, 4);
		assertTrue(model.canAddEffect(FOUR));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(FOUR));
		assertEquals(StockEffect.CREATURE_COPIES, model.layer(4).count);
		assertEquals("8 of 60 objects", model.budgetLabel());
		assertTrue(model.lastMadeRoom().isEmpty());

		// A second creature leaves the first whole: the pile has four places and the pool is no object.
		assumeWorkedExampleEffects();
		Assume.assumeTrue(FOUR != DRAGONS);
		model.load(BeamDefinition.newCustom("add"));
		appendCopies(ONE, 2);
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(FOUR));
		assertEquals(StockEffect.CREATURE_COPIES, model.layer(2).count);
		assertTrue("one of the four taken off: a place is free", model.setCount(2, 3));
		assertTrue(model.lastMadeRoom().isEmpty());
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(DRAGONS));
		assertEquals("the lane has a free place: the first keeps all three", 3, model.layer(2).count);
		assertEquals(1, model.layer(3).count);
		assertTrue(model.lastMadeRoom().isEmpty());
	}

	@Test
	public void aReAddedCreatureComesBackSeededAndTrimmedToWhatFits()
	{
		assumeBudgetEffects();
		model.load(BeamDefinition.newCustom("memory"));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(FOUR));
		assertTrue(model.editLayer(0, l -> l.color1 = "ABCDEF"));
		assertEquals(BuilderModel.Toggle.REMOVED, model.toggleEffect(FOUR));
		appendCopies(ONE, 2);
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(FOUR));
		final BeamLayer back = model.layer(2);
		assertNull("the colour it was given is remembered nowhere (I1)", back.color1);
		assertEquals("and it joins with all its copies", StockEffect.CREATURE_COPIES, back.count);
		assertEquals(6, objectCount());
	}

	@Test
	public void aBeamEffectStartsPlain()
	{
		assumeBudgetEffects();
		model.load(BeamDefinition.newCustom("plain"));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(ONE));
		final BeamLayer l = model.layer(0);
		assertEquals(new BeamLayer(ONE.name()), l);
		assertEquals(1, l.count);
		assertEquals(0, l.orbitRadius);
		assertEquals(0, l.orbitSpeed);
		assertEquals(100, l.scalePct);
		assertEquals(1, objectCount());
	}

	// ---------------------------------------------------------------- making room

	/** The contract's worked example: four dragons -> lightning -> fire ends whole, x4 / x1 / x1 with the fire's overlay kept. */
	@Test
	public void dragonsThenLightningThenFireAreAllDrawnWhole()
	{
		assumeWorkedExampleEffects();
		model.load(BeamDefinition.newCustom("worked"));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(DRAGONS));
		assertTrue(model.lastMadeRoom().isEmpty());
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(LIGHTNING));
		assertTrue("4 + 1: nothing to cut", model.lastMadeRoom().isEmpty());
		assertEquals("5 of 60 objects", model.budgetLabel());

		assertTrue(model.canAddEffect(FIRE));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(FIRE));
		assertEquals(3, model.layerCount());
		assertEquals("the four keep every copy", StockEffect.CREATURE_COPIES, countOf(DRAGONS));
		assertEquals(1, countOf(LIGHTNING));
		assertEquals(1, countOf(FIRE));
		assertEquals(4, costOf(DRAGONS));
		assertEquals(1, costOf(LIGHTNING));
		assertEquals("one copy of fire and its overlay", 2, costOf(FIRE));
		assertEquals("dragons x4, lightning, fire with its overlay", 7, objectCount());
		assertEquals("7 of 60 objects", model.budgetLabel());
		assertTrue(model.lastMadeRoom().isEmpty());
		assertTrue(model.isDirty());
	}

	/** Whatever order the three are clicked in, the beam ends at the same counts and costs. */
	@Test
	public void theSameThreeEffectsEndAtTheSameCountsInEveryOrder()
	{
		assumeWorkedExampleEffects();
		final StockEffect[][] orders = {
			{DRAGONS, LIGHTNING, FIRE}, {DRAGONS, FIRE, LIGHTNING}, {LIGHTNING, DRAGONS, FIRE},
			{LIGHTNING, FIRE, DRAGONS}, {FIRE, DRAGONS, LIGHTNING}, {FIRE, LIGHTNING, DRAGONS}};
		for (StockEffect[] order : orders)
		{
			final String label = Arrays.toString(order);
			model.load(BeamDefinition.newCustom("order"));
			for (StockEffect e : order)
			{
				assertEquals(label + ": " + e, BuilderModel.Toggle.ADDED, model.toggleEffect(e));
			}
			assertEquals(label + ": dragons", StockEffect.CREATURE_COPIES, countOf(DRAGONS));
			assertEquals(label + ": lightning", 1, countOf(LIGHTNING));
			assertEquals(label + ": fire", 1, countOf(FIRE));
			assertEquals(label + ": the fire keeps its overlay", 2, costOf(FIRE));
			assertEquals(label + ": the four copies draw", 4, costOf(DRAGONS));
			assertEquals(label, 7, objectCount());
			assertTrue(label + ": nothing was cut", model.lastMadeRoom().isEmpty());
		}
	}

	/** Six one-object layers fill the centre half: the next cell is greyed for storage, not objects. */
	@Test
	public void anEleventhEffectIsRefusedOnceTheCentreHalfIsFull()
	{
		final List<StockEffect> ones = oneObjectEffects();
		final int full = BeamDefinition.MAX_CENTRE_LAYERS;
		Assume.assumeTrue("the catalogue must offer eleven verified one-object effects", ones.size() > full);
		model.load(BeamDefinition.newCustom("ten"));
		for (int i = 0; i < full; i++)
		{
			assertTrue(model.canAddEffect(ones.get(i)));
			assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(ones.get(i)));
			assertTrue(model.lastMadeRoom().isEmpty());
		}
		assertEquals("10 of 60 objects", model.budgetLabel());
		assertFalse("the centre half is full", model.canAddEffect(ones.get(full)));
		assertEquals(BuilderModel.Toggle.REFUSED_FULL, model.toggleEffect(ones.get(full)));
		assertEquals(full, model.layerCount());
		assertTrue(model.lastMadeRoom().isEmpty());
		assertEquals(-1, model.indexOfEffect(ones.get(full).name()));

		assertTrue("hide one and a hidden layer still holds its storage slot", model.setEnabled(0, false));
		assertEquals(BuilderModel.Toggle.REFUSED_FULL, model.toggleEffect(ones.get(full)));
		assertTrue("a hidden layer can come back: the pool never says no", model.canEnable(0));
	}

	/** Counts are what the user sees: nothing is cut any more, so removing a layer changes no one else's count. */
	@Test
	public void removingALayerChangesNoOthersCount()
	{
		assumeWorkedExampleEffects();
		model.load(BeamDefinition.newCustom("worked"));
		model.toggleEffect(DRAGONS);
		model.toggleEffect(LIGHTNING);
		model.toggleEffect(FIRE);
		assertEquals(4, countOf(DRAGONS));

		assertEquals(BuilderModel.Toggle.REMOVED, model.toggleEffect(LIGHTNING));
		assertTrue("a toggle off starts the notice clean", model.lastMadeRoom().isEmpty());
		assertEquals(4, countOf(DRAGONS));
		assertEquals("dragons x4, and the fire with its overlay", 6, objectCount());
		assertEquals(2, costOf(FIRE));

		final int dragons = model.indexOfEffect(DRAGONS.name());
		assertFalse("four is the lane's limit with nothing else on it", model.canSetCount(dragons, 5));
		assertTrue(model.setCount(dragons, 2));
		assertEquals(2, countOf(DRAGONS));
		assertTrue(model.setCount(dragons, 4));
		assertEquals(4, countOf(DRAGONS));
		assertEquals(6, objectCount());

		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(LIGHTNING));
		assertEquals(4, countOf(DRAGONS));
		assertTrue(model.lastMadeRoom().isEmpty());
	}

	/**
	 * Room is made from the layer with the most copies, the latest of them when several tie, and every cut is
	 * reported in layer order. Only a lane's four places can run out now, so the cut is a rider's place.
	 */
	@Test
	public void makeRoomCutsTheLargestCountLatestFirstAndReportsEveryCut()
	{
		assumeBudgetEffects();
		assumeWorkedExampleEffects();
		Assume.assumeTrue(FOUR != DRAGONS);
		StockEffect third = null;
		for (StockEffect e : riderCreatures())
		{
			if (e != FOUR && e != DRAGONS)
			{
				third = e;
				break;
			}
		}
		Assume.assumeNotNull(third);
		// An imported beam: three dragons and then four, of which the tile has room for four riders in all.
		final BeamDefinition d = BeamDefinition.newCustom("two creatures");
		final BeamLayer three = FOUR.defaultLayer();
		three.count = 3;
		d.layers.add(three);
		d.layers.add(DRAGONS.defaultLayer());
		model.load(d);
		assertEquals(4, objectCount());
		assertEquals("the first three are whole", 3, model.objectCost(0));
		assertEquals("and the second gets the object that is left", 1, model.objectCost(1));
		assertEquals("the pile holds four places, so the placement itself is what left it one",
			1, model.layer(1).count);
		assertTrue("two layers: room can be made", model.canAddEffect(third));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(third));
		// The largest holder gives up a place: 3/1 -> 2/1, and then one copy of the third creature fits.
		assertEquals(2, model.layer(0).count);
		assertEquals(1, model.layer(1).count);
		assertEquals(1, model.layer(2).count);
		assertEquals("everything draws now", 4, objectCount());
		assertEquals(2, model.objectCost(0));
		assertEquals(1, model.objectCost(1));
		assertEquals("only the first pet lost anything: the second was already a single",
			Collections.singletonList(FOUR.getDisplayName() + " now x2"), model.lastMadeRoom());
	}

	@Test
	public void lastMadeRoomIsAnImmutableSnapshotClearedByEveryToggleAddAndLoad()
	{
		assumeWorkedExampleEffects();
		Assume.assumeTrue(FOUR != DRAGONS);
		final StockEffect third = otherRider(DRAGONS, FOUR);
		model.load(BeamDefinition.newCustom("notice"));
		assertTrue("nothing yet", model.lastMadeRoom().isEmpty());
		model.toggleEffect(DRAGONS);
		model.toggleEffect(FOUR);
		// The pile's four places are all taken (x3 and x1): a third creature takes one off the larger.
		model.toggleEffect(third);
		final List<String> notice = model.lastMadeRoom();
		assertEquals(Collections.singletonList(DRAGONS_NOW_TWO), notice);
		try
		{
			notice.add("nope");
			fail("the notice is immutable");
		}
		catch (UnsupportedOperationException expected)
		{
			// a snapshot, not the model's own list
		}
		assertEquals(BuilderModel.Toggle.REMOVED, model.toggleEffect(third));
		assertTrue("a toggle off starts clean", model.lastMadeRoom().isEmpty());
		assertEquals("the snapshot handed out earlier is untouched", 1, notice.size());
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(FIRE));
		assertTrue("a centre piece never costs a copy: nothing to cut", model.lastMadeRoom().isEmpty());
		model.load(BeamDefinition.newCustom("another"));
		assertTrue("the notice belongs to the beam that was open", model.lastMadeRoom().isEmpty());
	}

	@Test
	public void canSetCountNeverPushesALaterLayerOffThePool()
	{
		assumeWorkedExampleEffects();
		model.load(BeamDefinition.newCustom("worked"));
		model.toggleEffect(DRAGONS);
		model.toggleEffect(LIGHTNING);
		model.toggleEffect(FIRE);
		final int dragons = model.indexOfEffect(DRAGONS.name());
		assertTrue(model.canSetCount(dragons, 2));
		assertTrue(model.setCount(dragons, 1));
		assertEquals("one dragon, the strike, and the fire with its overlay", 4, objectCount());
		assertEquals(2, costOf(FIRE));
		assertTrue(model.setCount(dragons, 3));
		assertEquals("back to three: the fire keeps its overlay, the pool has room", 2, costOf(FIRE));
		assertEquals(6, objectCount());
	}

	@Test
	public void aLayersOwnOverlayStaysWhateverItsCount()
	{
		assumeWorkedExampleEffects();
		model.load(BeamDefinition.newCustom("fire"));
		model.toggleEffect(FIRE);
		model.toggleEffect(LIGHTNING);
		assertEquals("fire with its overlay, and the strike", 3, objectCount());
		assertTrue(model.canSetCount(0, 2));
		assertTrue(model.canSetCount(0, 3));
		assertTrue(model.setCount(0, 3));
		assertEquals(6, model.objectCost(0));
		assertEquals(7, objectCount());
		assertTrue(model.setCount(0, 2));
		assertEquals("two copies and their overlays", 4, model.objectCost(0));
		assertEquals(5, objectCount());
		assertTrue(model.setCount(0, 1));
		assertEquals("one copy and its overlay", 2, model.objectCost(0));
		assertEquals(3, objectCount());
	}

	@Test
	public void canEnableIsPlanBasedAndNeverCutsCopies()
	{
		assumeWorkedExampleEffects();
		model.load(BeamDefinition.newCustom("eye"));
		model.toggleEffect(DRAGONS);
		model.toggleEffect(LIGHTNING);
		model.toggleEffect(FIRE);
		final int fire = model.indexOfEffect(FIRE.name());
		assertTrue(model.setEnabled(fire, false));
		assertEquals("dragons x4 and the strike", 5, objectCount());
		assertTrue("the pool has room: the fire can come back", model.canEnable(fire));
		assertTrue(model.setEnabled(fire, true));
		assertEquals("fire with its overlay again", 7, objectCount());
		assertEquals(2, model.objectCost(fire));

		// A hidden layer EARLIER in the beam comes back without touching a later one.
		model.load(BeamDefinition.newCustom("early"));
		model.toggleEffect(FIRE);
		model.toggleEffect(DRAGONS);
		model.toggleEffect(LIGHTNING);
		assertEquals("fire, dragons x4, lightning", 4, model.layer(1).count);
		assertTrue(model.setEnabled(0, false));
		assertEquals(5, objectCount());
		assertTrue(model.canEnable(0));
		assertTrue("a shown layer can always stay shown", model.canEnable(2));
		assertTrue(model.setEnabled(0, true));
		assertEquals(4, model.layer(1).count);
		assertEquals(7, objectCount());
	}

	@Test
	public void restoringARemovedLayerIsPlanBased()
	{
		assumeWorkedExampleEffects();
		model.load(BeamDefinition.newCustom("undo"));
		model.toggleEffect(DRAGONS);
		model.toggleEffect(LIGHTNING);
		model.toggleEffect(FIRE);
		final int lightning = model.indexOfEffect(LIGHTNING.name());
		assertTrue(model.removeLayer(lightning));
		assertEquals("the fire keeps its overlay", 2, costOf(FIRE));
		assertTrue("the strike fits back where it was", model.canRestoreRemoved());
		assertTrue(model.restoreRemoved());
		assertEquals(LIGHTNING.name(), model.layer(1).effect);
		assertEquals(7, objectCount());
		assertEquals(1, model.objectCost(1));
		assertEquals(2, model.objectCost(2));
	}

	// ---------------------------------------------------------------- the knobs

	@Test
	public void stepSizeWalksTheTableAndLandsOnItFromBetweenSteps()
	{
		model.load(BeamDefinition.newCustom("size"));
		append(new BeamLayer("A"));
		assertTrue(model.editLayer(0, l -> l.scalePct = 12));
		markSaved();
		assertTrue("12 is between 10 and 15: up lands on 15", model.stepSize(0, 1));
		assertEquals(15, model.layer(0).scalePct);
		assertTrue(model.isDirty());
		assertTrue(model.stepSize(0, 1));
		assertEquals(20, model.layer(0).scalePct);
		assertTrue(model.stepSize(0, -1));
		assertEquals(15, model.layer(0).scalePct);
		assertTrue(model.editLayer(0, l -> l.scalePct = 12));
		assertTrue("12 going down lands on 10", model.stepSize(0, -1));
		assertEquals(10, model.layer(0).scalePct);
		markSaved();
		assertFalse("the bottom of the table", model.stepSize(0, -1));
		assertEquals(10, model.layer(0).scalePct);
		assertFalse("nothing changed, nothing dirtied", model.isDirty());

		assertTrue(model.editLayer(0, l -> l.scalePct = 100));
		assertTrue(model.stepSize(0, 1));
		assertEquals(125, model.layer(0).scalePct);
		assertTrue(model.stepSize(0, 1));
		assertEquals(150, model.layer(0).scalePct);
		markSaved();
		assertFalse("the top of the table", model.stepSize(0, 1));
		assertEquals(150, model.layer(0).scalePct);
		assertFalse(model.isDirty());

		assertTrue(model.editLayer(0, l -> l.scalePct = 300));
		assertFalse("above the table there is nothing further up", model.stepSize(0, 1));
		assertEquals(300, model.layer(0).scalePct);
		assertTrue("but down lands on the last entry", model.stepSize(0, -1));
		assertEquals(150, model.layer(0).scalePct);
		assertTrue(model.editLayer(0, l -> l.scalePct = 5));
		assertFalse("below the table there is nothing further down", model.stepSize(0, -1));
		assertTrue(model.stepSize(0, 1));
		assertEquals(10, model.layer(0).scalePct);

		assertFalse(model.stepSize(0, 0));
		assertFalse(model.stepSize(1, 1));
		assertEquals(65, BuilderModel.nextSizeStep(50, 1));
		assertEquals(50, BuilderModel.nextSizeStep(65, -1));
		assertEquals(65, BuilderModel.nextSizeStep(60, 1));
		assertEquals(50, BuilderModel.nextSizeStep(60, -1));
	}

	@Test
	public void stepLiftMovesInLiftStepsAndClampsAtTheBounds()
	{
		model.load(BeamDefinition.newCustom("lift"));
		append(new BeamLayer("A"));
		markSaved();
		assertTrue(model.stepLift(0, 1));
		assertEquals(BuilderModel.LIFT_STEP, model.layer(0).heightOffset);
		assertTrue(model.isDirty());
		assertTrue(model.stepLift(0, 5));
		assertEquals(6 * BuilderModel.LIFT_STEP, model.layer(0).heightOffset);
		assertTrue(model.stepLift(0, -1));
		assertEquals(5 * BuilderModel.LIFT_STEP, model.layer(0).heightOffset);
		assertTrue("below the ground is allowed, as the exact spinner allows it", model.stepLift(0, -6));
		assertEquals(-BuilderModel.LIFT_STEP, model.layer(0).heightOffset);

		assertTrue(model.editLayer(0, l -> l.heightOffset = 4096));
		markSaved();
		assertEquals("a lift out of the measured range is clamped, not kept", BeamLayer.MAX_HEIGHT_OFFSET,
			model.layer(0).heightOffset);
		assertFalse("the top bound", model.stepLift(0, 1));
		assertEquals(BeamLayer.MAX_HEIGHT_OFFSET, model.layer(0).heightOffset);
		assertFalse(model.isDirty());
		assertTrue(model.editLayer(0, l -> l.heightOffset = BeamLayer.MAX_HEIGHT_OFFSET - 1));
		assertTrue("a step that runs into the bound still moves, to the bound", model.stepLift(0, 1));
		assertEquals(BeamLayer.MAX_HEIGHT_OFFSET, model.layer(0).heightOffset);
		assertTrue(model.editLayer(0, l -> l.heightOffset = -2048));
		assertFalse("the bottom bound", model.stepLift(0, -1));
		assertEquals(BeamLayer.MIN_HEIGHT_OFFSET, model.layer(0).heightOffset);
		assertFalse(model.stepLift(0, 0));
		assertFalse(model.stepLift(1, 1));
	}

	@Test
	public void setCountRefusesOverBudgetAndOutOfRange()
	{
		assumeBudgetEffects();
		model.load(BeamDefinition.newCustom("count"));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(FOUR));
		assertTrue("start from three, so a place is free", model.setCount(0, 3));
		append(ONE.defaultLayer());
		assertEquals(4, objectCount());
		markSaved();
		assertTrue(model.canSetCount(0, 3));
		assertFalse("already three: nothing to change", model.setCount(0, 3));
		assertFalse(model.isDirty());
		assertTrue(model.canSetCount(0, 2));
		assertTrue(model.setCount(0, 2));
		assertEquals(2, model.layer(0).count);
		assertEquals(3, objectCount());
		assertTrue(model.isDirty());
		assertTrue("back up to three fits: the layer's own objects do not count against it", model.canSetCount(0, 3));
		assertTrue("and the pile's fourth place is free", model.canSetCount(0, 4));
		assertFalse("but a count past the copies a layer may hold is refused", model.canSetCount(0, BeamLayer.MAX_COUNT + 1));
		assertFalse(model.setCount(0, BeamLayer.MAX_COUNT + 1));
		assertFalse(model.canSetCount(0, 0));
		assertFalse(model.setCount(0, 0));
		assertFalse(model.canSetCount(5, 1));
		assertEquals(2, model.layer(0).count);

		append(ONE.defaultLayer());
		assertEquals(4, objectCount());
		assertTrue("two beams beside it: a third copy is no problem for the pool", model.canSetCount(0, 3));
		assertTrue(model.setCount(0, 3));
		assertEquals(5, objectCount());
		assertTrue(model.setCount(0, 1));
		assertEquals(3, objectCount());

		// An overlay effect: two objects per copy while the overlays fit, one each once they go.
		model.load(BeamDefinition.newCustom("fire"));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(TWO));
		assertTrue(model.canSetCount(0, 2));
		assertTrue(model.canSetCount(0, 3));
		assertTrue(model.setCount(0, 2));
		assertEquals(4, objectCount());
		assertEquals(4, model.objectCost(0));
		assertTrue("another layer fits beside them", canAddLayer());
		assertTrue(model.setCount(0, 1));
		append(ONE.defaultLayer());
		assertTrue("with a beam beside it, a second copy fits with its overlay", model.canSetCount(0, 2));
		appendCopies(ONE, 2);
		assertEquals(5, objectCount());
		assertTrue("with three beams beside it too", model.canSetCount(0, 2));
		assertTrue(model.setCount(0, 2));
		assertEquals(2, model.layer(0).count);
		assertEquals(7, objectCount());

		// A hidden layer is judged as if it were shown; a layer that is never drawn may hold any count.
		model.load(BeamDefinition.newCustom("hidden"));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(FOUR));
		assertTrue("start from three, so a place is free", model.setCount(0, 3));
		append(ONE.defaultLayer());
		assertTrue(model.setEnabled(0, false));
		assertEquals(1, objectCount());
		assertTrue(model.canSetCount(0, 3));
		assertTrue("the pile has a fourth place", model.canSetCount(0, 4));
		assertFalse(model.canSetCount(0, BeamLayer.MAX_COUNT + 1));
		append(new BeamLayer("NO_SUCH_EFFECT"));
		assertTrue(model.canSetCount(2, 3));
		assertTrue(model.setCount(2, 3));
		assertEquals("never drawn, never charged", 1, objectCount());
	}

	/**
	 * A layer with several copies and no radius of its own is a CENTRE PIECE: its copies park on the middle of
	 * the tile, on top of each other. Only the two measured rings put anything on a circle, so there is no
	 * default ring for copies to fall back on any more - radius 0 means the centre.
	 */
	@Test
	public void copiesWithNoRadiusOfTheirOwnParkOnTheCentre()
	{
		model.load(threeLayers());
		assertTrue(model.editLayer(0, l -> l.count = 3));
		assertFalse("three copies, no radius: not a ring", model.layer(0).onRing());
		assertEquals("so the copies park on the middle of the tile", 0, model.layer(0).orbitRadius);
		orbit(0, 128, BeamLayer.DEFAULT_RING_SPEED, 300);
		assertTrue("given a ring of its own, it stands on it", model.layer(0).onRing());
		assertEquals(128, model.layer(0).orbitRadius);
	}

	// ---------------------------------------------------------------- names, presets

	@Test
	public void nextDefaultNameSkipsUsedNumbers()
	{
		assertEquals("Beam 1", BuilderModel.nextDefaultName(null));
		assertEquals("Beam 1", BuilderModel.nextDefaultName(Collections.<String>emptyList()));
		assertEquals("Beam 1", BuilderModel.nextDefaultName(Arrays.asList("Gold dragon", "Beam of light")));
		assertEquals("Beam 2", BuilderModel.nextDefaultName(Arrays.asList("Beam 1")));
		assertEquals("names are matched trimmed and case-insensitively", "Beam 3",
			BuilderModel.nextDefaultName(Arrays.asList("  beam 1 ", "BEAM 2", null)));
		assertEquals("the smallest free number, not the next one up", "Beam 2",
			BuilderModel.nextDefaultName(Arrays.asList("Beam 1", "Beam 3", "Beam 4")));
	}

	@Test
	public void suggestedNameFollowsTheFirstTwoLayers()
	{
		assertNull(BuilderModel.suggestedName(null));
		final BeamDefinition d = BeamDefinition.newCustom("x");
		assertNull("nothing to name it after yet", BuilderModel.suggestedName(d));

		d.layers.add(new BeamLayer(verified(0).name()));
		assertEquals(verified(0).getDisplayName(), BuilderModel.suggestedName(d));

		d.layers.add(new BeamLayer(verified(1).name()));
		final String two = verified(0).getDisplayName() + " with " + verified(1).getDisplayName();
		assertEquals(two, BuilderModel.suggestedName(d));

		d.layers.add(new BeamLayer(verified(2).name()));
		assertEquals("a third layer does not lengthen the name", two, BuilderModel.suggestedName(d));

		final BeamDefinition imported = BeamDefinition.newCustom("y");
		imported.layers.add(new BeamLayer("NO_SUCH_EFFECT"));
		assertEquals("an unknown effect still reads as itself", "NO_SUCH_EFFECT",
			BuilderModel.suggestedName(imported));
	}

	@Test
	public void budgetLabelCountsTheObjectsTheBeamDraws()
	{
		assumeBudgetEffects();
		assertEquals("nothing open", "0 of 60 objects", model.budgetLabel());
		model.load(BeamDefinition.newCustom("budget"));
		assertEquals(BeamDefinition.MAX_OBJECTS, model.maxObjects());
		assertEquals("0 of 60 objects", model.budgetLabel());
		append(ONE.defaultLayer());
		assertEquals("1 of 60 objects", model.budgetLabel());
		append(TWO.defaultLayer());
		assertEquals("an overlay effect is two objects", "3 of 60 objects", model.budgetLabel());
		append(new BeamLayer("NO_SUCH_EFFECT"));
		assertEquals("a layer that is never drawn is not counted", "3 of 60 objects", model.budgetLabel());
		assertTrue(model.setEnabled(1, false));
		assertEquals("nor is a hidden one", "1 of 60 objects", model.budgetLabel());
		assertTrue(model.removeLayer(0));
		assertEquals("0 of 60 objects", model.budgetLabel());
	}

	@Test
	public void newDefinitionStartsAnUnsavedCustomBeamSeededWithTheModernBeam()
	{
		final BeamDefinition d = model.newDefinition("Beam 1");
		assertSame("the live working definition", model.working(), d);
		assertTrue(model.hasDefinition());
		assertEquals("Beam 1", d.name);
		assertTrue(d.custom);
		assertNotNull(d.id);
		assertFalse(d.id.isEmpty());
		assertEquals("the workbench never opens on an empty tile", 1, model.layerCount());
		assertEquals(StockEffect.MODERN.name(), model.layer(0).effect);
		assertEquals("a centre piece, not a rider", 0, model.layer(0).orbitRadius);
		assertEquals("1 of 60 objects", model.budgetLabel());
		assertEquals(0, model.lane());
		assertEquals(OrbitDefinition.DEFAULT_SPEED, model.speed(0));
		assertEquals(0, model.riderCount());
		assertEquals("ring 1 holds four places", 4, model.riderCapacity());
		assertEquals("and ring 2 eight", 8, model.riderCapacity(1));
		assertEquals(0, model.riderCapacity(-1));
		assertEquals(0, model.riderCapacity(7));
		assertEquals("a fresh bench has two rings", 2, model.ringCount());
		assertTrue("it exists nowhere else yet", model.isDirty());
		assertEquals(BuilderModel.Step.IDLE, model.step());
		assertTrue(canAddLayer());

		assertEquals("Custom beam", model.newDefinition("   ").name);
		assertEquals("Custom beam", model.newDefinition(null).name);
	}

	@Test
	public void thePaletteAndThePresetsAreTheDocumentedValues()
	{
		assertEquals(0, BuilderModel.SPIN_NONE);
		assertEquals(4, BuilderModel.SPIN_SLOW);
		assertEquals(12, BuilderModel.SPIN_FAST);
		assertEquals(32, BuilderModel.FLOAT_AMPLITUDE);
		assertEquals(50, BuilderModel.FLOAT_PERIOD);
		assertEquals("a float preset must survive BeamLayer.normalize", BuilderModel.FLOAT_PERIOD,
			new BeamLayer("A").bobPeriodTicks);
		assertEquals(0, BuilderModel.RING_SPEED_PARKED);
		for (int speed : OrbitDefinition.SPEEDS)
		{
			assertTrue(BuilderModel.isLaneSpeed(speed));
		}
		assertFalse(BuilderModel.isLaneSpeed(6));
		assertFalse("parked is a direction, not a pace", BuilderModel.isLaneSpeed(0));
		assertEquals(4, BuilderModel.LIFT_STEP);
		assertArrayEquals(new int[]{10, 15, 20, 25, 30, 40, 50, 65, 80, 100, 125, 150}, BuilderModel.SIZE_STEPS);
		boolean own = false;
		for (int i = 0; i < BuilderModel.SIZE_STEPS.length; i++)
		{
			assertTrue("the table climbs", i == 0 || BuilderModel.SIZE_STEPS[i] > BuilderModel.SIZE_STEPS[i - 1]);
			own |= BuilderModel.SIZE_STEPS[i] == 100;
		}
		assertTrue("the effect's own size is a step", own);
		final List<String> names = new ArrayList<>();
		final List<String> hexes = new ArrayList<>();
		for (BuilderModel.NamedColour c : BuilderModel.PALETTE)
		{
			names.add(c.name);
			hexes.add(c.hex());
			assertEquals(c.name, c.toString());
		}
		assertEquals(Arrays.asList("Gold", "Red", "Green", "Blue", "Purple", "White"), names);
		assertEquals(Arrays.asList("FFD700", "E03030", "30D050", "3080FF", "A040E0", "FFFFFF"), hexes);
		try
		{
			BuilderModel.PALETTE.add(new BuilderModel.NamedColour("Nope", Color.BLACK));
			fail("the palette is fixed");
		}
		catch (UnsupportedOperationException expected)
		{
			// the swatch row is a shipped constant, not something a caller may extend
		}
	}

	/** The pool is no reason to refuse the eye: a hidden layer shows again beside any number of shown ones. */
	@Test
	public void theEyeShowsAHiddenLayerWhileThePoolHasRoom()
	{
		StockEffect one = null;
		for (StockEffect e : StockEffect.verifiedOnly())
		{
			if (!isRider(e) && !e.getRecipe().halfCycleOverlay)
			{
				one = e;
				break;
			}
		}
		Assume.assumeNotNull(one);
		final BeamDefinition d = BeamDefinition.newCustom("Full");
		for (int i = 0; i <= 8; i++)
		{
			d.layers.add(new BeamLayer(one.name()));
		}
		model.load(d);
		final int last = 8;
		assertTrue("hiding is always allowed", model.setEnabled(last, false));
		assertEquals(8, objectCount());
		assertTrue("the pool has room", model.canEnable(last));
		assertTrue(model.setEnabled(last, true));
		assertTrue(model.layer(last).enabled);
		assertEquals(9, objectCount());
		assertTrue("a shown layer can always stay shown", model.canEnable(0));
	}

	// ---------------------------------------------------------------- the ring (beam-level)

	/** The contract's worked example on the pile: a modern beam and four riders fill the drop tile. */
	@Test
	public void aBeamAndFourRidersOnThePileFillTheDropTile()
	{
		assumeBudgetEffects();
		model.newDefinition("pile");
		assertTrue(model.canAddEffect(FOUR));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(FOUR));
		final BeamLayer riders = model.layer(1);
		assertEquals("the four join on the beam's ring", 40, riders.orbitRadius);
		assertEquals(OrbitDefinition.DEFAULT_SPEED, riders.orbitSpeed);
		assertEquals(StockEffect.CREATURE_COPIES, riders.count);
		assertEquals("the beam and its four riders", 5, objectCount());
		assertEquals("5 of 60 objects", model.budgetLabel());
		assertEquals("four riders, all on ring 1", 4, model.plan().riders());
		assertEquals(4, model.riderCount());
		assertEquals("the pile has four places", 4, model.riderCapacity());
		assertTrue("all four fitted, so nothing was cut", model.lastMadeRoom().isEmpty());
		assertFalse("a fifth rider has no place on the pile", model.canSetCount(1, BeamLayer.MAX_COUNT));
	}

	/** The same beam with the four on the second ring: the riders stand on the neighbours and spend the same pool. */
	@Test
	public void ridersAroundThePileSpendTheSamePool()
	{
		assumeBudgetEffects();
		model.newDefinition("around");
		assertTrue(model.setLane(1));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(FOUR));
		assertEquals(128, model.layer(1).orbitRadius);
		assertEquals("the four are not trimmed: they are not on the drop tile", StockEffect.CREATURE_COPIES, model.layer(1).count);
		assertEquals("the beam and four riders, all of the pool's", 5, objectCount());
		assertEquals("5 of 60 objects", model.budgetLabel());
		assertEquals(4, model.riderCount());
		assertEquals(8, model.riderCapacity());
		assertTrue("nothing was cut", model.lastMadeRoom().isEmpty());
		assertTrue(model.canAddEffect(ONE));
		assertEquals("four riders standing round the pile", 4, model.plan().riders());
		assertEquals("the beam and its four riders spend five of the pool", 5, model.plan().used);
	}

	/**
	 * The header counts the RIDERS standing round the pile, never the slots their ring holds. A wide ring that
	 * turns crosses all eight neighbours every lap (measured live 2026-09-07, defect D1), so four riders charge a
	 * slot on each of the eight while four objects draw - "8 around" would be a number the user cannot point at.
	 */
	@Test
	public void theAroundLabelCountsRidersNotTheSlotsTheTurningRingHolds()
	{
		final List<StockEffect> riders = riderCreatures();
		Assume.assumeTrue("a verified creature to ride", riders.size() >= 1);
		Assume.assumeTrue("a layer must be able to ask for four copies", BeamLayer.MAX_COUNT >= 4);
		model.newDefinition("counts");
		assertEquals("the seeded centre piece is one MODERN beam", StockEffect.MODERN.name(), model.layer(0).effect);
		assertTrue(model.setLane(1));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(riders.get(0)));
		assertEquals("it arrives as four", 4, model.layer(1).count);
		assertTrue("the ring turns, so its riders cross every neighbour", model.layer(1).orbitSpeed != 0);

		final ObjectBudget.Plan p = model.plan();
		assertEquals("four riders draw", 4, p.riders());
		assertEquals("5 of 60 objects", model.budgetLabel());
		assertEquals(4, model.riderCount());
		assertEquals("and the open workbench carries eight riders", 8, model.riderCapacity());
		assertEquals(8, model.riderCapacity(1));
	}

	/**
	 * The ring holds eight riders and no more - but a full ring is NOT a refusal (the grid fix of 2026-09-07).
	 * A ninth rider cannot be crowded in, so the ring MAKES ROOM the way the drop tile always has: the rider layer
	 * with the most copies, the later of two that tie, gives one up, and the joining pet takes the place that
	 * frees. Eight riders still circle afterwards, one pet more than before, and the status line says which layer
	 * paid for it. Before this the whole Orbit grid went half-bright and dead the moment two quartets filled the
	 * ring, which is what the user saw in game and could not read.
	 */
	@Test
	public void aFullRingMakesRoomForAJoiningRiderRatherThanRefusingIt()
	{
		final List<StockEffect> riders = riderCreatures();
		Assume.assumeTrue("three verified creatures", riders.size() >= 3);
		model.newDefinition("ring");
		assertTrue(model.setLane(1));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(riders.get(0)));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(riders.get(1)));
		assertEquals("four each, and the tile is untouched", 8, model.riderCount());
		assertEquals(4, model.layer(1).count);
		assertEquals(4, model.layer(2).count);
		assertEquals("eight riders is the whole ring", 8, model.riderCount());
		assertEquals(8, model.riderCapacity());
		assertEquals("9 of 60 objects", model.budgetLabel());

		assertTrue("a full ring still has copies to give, so the cell is not greyed",
			model.canAddEffect(riders.get(2)));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(riders.get(2)));
		assertEquals(4, model.layerCount());
		assertEquals("the first quartet keeps all four", 4, model.layer(1).count);
		assertEquals("the later of the two that tie drops to three", 3, model.layer(2).count);
		assertEquals("and the newcomer joins on the one place that freed", 1, model.layer(3).count);
		assertEquals("eight riders again, one pet more", 8, model.riderCount());
		assertEquals("9 of 60 objects", model.budgetLabel());
		assertEquals("and the notice names the layer that paid",
			Collections.singletonList(riders.get(1).getDisplayName() + " now x3"), model.lastMadeRoom());
		assertTrue("the beam on the tile is untouched by a full ring", model.canAddEffect(ONE));

		assertTrue("and a rider that shrinks frees its places", model.setCount(1, 1));
		assertEquals(5, model.riderCount());
	}

	/**
	 * The only thing that still refuses a rider round the pile: nowhere to STORE it on the OUTER lane (G11). The
	 * wide ring carries {@link BuilderModel#MAX_RIDERS} riders and the lane stores {@link Lane#MAX_OUTER_LAYERS}
	 * layers - the same eight - so every click up to the eighth is made room for (each joining pet is paid for
	 * out of a copy of an earlier one until every rider is a single), and the ninth changes nothing and cuts
	 * nothing: eight single riders is a full ring AND a full lane. The centre half is untouched by it.
	 */
	@Test
	public void aNinthRiderLayerOnTheOuterLaneIsRefusedForWantOfStorage()
	{
		final List<StockEffect> riders = riderCreatures();
		Assume.assumeTrue("nine verified creatures", riders.size() > 8);
		model.newDefinition("storage");
		assertTrue(model.setLane(1));
		for (int i = 0; i < 8; i++)
		{
			assertTrue("rider " + i + " has a storage slot", model.hasStorageRoom(riders.get(i)));
			assertTrue("rider " + i + " can be made room for", model.canAddEffect(riders.get(i)));
			assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(riders.get(i)));
		}
		assertEquals(8, model.riderLayerCount(1));
		assertEquals(1 + 8, model.layerCount());
		assertEquals("the ring is full of riders, not of empty places", 8, model.riderCount());
		for (int i = 1; i <= 8; i++)
		{
			assertEquals("every rider is a single", 1, model.layer(i).count);
		}
		assertEquals("9 of 60 objects", model.budgetLabel());

		final StockEffect ninth = riders.get(8);
		assertFalse("nowhere to store it", model.hasStorageRoom(ninth));
		assertFalse(model.canAddEffect(ninth));
		assertEquals(BuilderModel.Toggle.REFUSED_FULL, model.toggleEffect(ninth));
		assertEquals(1 + 8, model.layerCount());
		assertTrue("a refused click cuts nothing", model.lastMadeRoom().isEmpty());
		assertTrue("the centre half has its own room", model.canAddEffect(ONE));
		assertTrue("a rider that leaves frees its slot", model.removeLayer(1));
		assertTrue("and can come back", model.canRestoreRemoved());
		assertTrue(model.canAddEffect(ninth));
	}

	/**
	 * The INNER lane stores {@link Lane#MAX_INNER_LAYERS} rider layers (G11). With no centre piece the four of them
	 * fill the drop tile too, so one is hidden to free an object: the fifth is refused for STORAGE alone, the
	 * one dim the drawing budget does not explain.
	 */
	@Test
	public void aFifthRiderLayerOnTheInnerLaneIsRefusedForWantOfStorage()
	{
		final List<StockEffect> riders = riderCreatures();
		Assume.assumeTrue("five verified creatures", riders.size() > 4);
		model.load(BeamDefinition.newCustom("inner"));
		assertEquals(0, model.lane());
		for (int i = 0; i < 4; i++)
		{
			assertTrue("rider " + i, model.canAddEffect(riders.get(i)));
			assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(riders.get(i)));
		}
		assertEquals(4, model.riderLayerCount(0));
		assertEquals(0, model.riderLayerCount(1));
		assertEquals("4 of 60 objects", model.budgetLabel());
		assertTrue(model.setEnabled(0, false));
		assertEquals("one rider hidden", "3 of 60 objects", model.budgetLabel());

		final StockEffect fifth = riders.get(4);
		assertFalse("but the lane has no slot to store it in", model.hasStorageRoom(fifth));
		assertFalse(model.canAddEffect(fifth));
		assertEquals(BuilderModel.Toggle.REFUSED_FULL, model.toggleEffect(fifth));
		assertEquals(4, model.layerCount());
		assertTrue("the outer lane is its own half", model.setLane(1));
		assertTrue(model.hasStorageRoom(fifth));
		assertTrue(model.canAddEffect(fifth));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(fifth));
		assertEquals(1, model.laneOf(4));
	}

	/**
	 * The CENTRE half stores {@link BeamDefinition#MAX_CENTRE_LAYERS} pieces (G11): with six layers that are never
	 * drawn - nothing on the tile's budget - a seventh centre piece is refused for storage, while a rider still
	 * joins, since the lanes are their own halves.
	 */
	@Test
	public void aSeventhCentrePieceIsRefusedForWantOfStorage()
	{
		assumeBudgetEffects();
		model.load(BeamDefinition.newCustom("centre"));
		appendUnknown(BeamDefinition.MAX_CENTRE_LAYERS);
		assertEquals("0 of 60 objects", model.budgetLabel());
		assertFalse(model.hasStorageRoom(ONE));
		assertFalse(model.hasStorageRoom(null));
		assertFalse(model.canAddEffect(ONE));
		assertEquals(BuilderModel.Toggle.REFUSED_FULL, model.toggleEffect(ONE));
		assertTrue("a rider is stored on its lane, not with the centre pieces", model.hasStorageRoom(FOUR));
		assertTrue(model.canAddEffect(FOUR));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(FOUR));
		assertEquals(BeamDefinition.MAX_CENTRE_LAYERS + 1, model.layerCount());
		assertEquals(BeamDefinition.MAX_CENTRE_LAYERS, model.centreLayerCount());
	}

	/**
	 * The pile ring makes room on the very same rule, and it is the one ring small enough to fill with singles:
	 * the pile has four places, so four pets take all of them, each cut to a single for the next, and a fifth
	 * really is refused (for storage). The pool of sixty never enters into it.
	 */
	@Test
	public void onThePileAFifthRiderIsRefusedOnlyWhenEveryRiderIsASingle()
	{
		final List<StockEffect> riders = riderCreatures();
		Assume.assumeTrue("five verified creatures", riders.size() >= 5);
		model.newDefinition("pile");
		assertEquals(0, model.lane());
		assertEquals("the seeded beam keeps the middle", StockEffect.MODERN.name(), model.layer(0).effect);
		for (int i = 0; i < 4; i++)
		{
			assertTrue("rider " + i, model.canAddEffect(riders.get(i)));
			assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(riders.get(i)));
		}
		assertEquals("four places, four riders", 4, model.riderCount());
		assertEquals(4, model.riderCapacity());
		assertEquals("5 of 60 objects", model.budgetLabel());
		for (int i = 0; i < 4; i++)
		{
			assertEquals("rider " + i + " was cut to a single", 1, countOf(riders.get(i)));
		}
		assertFalse("every rider is already a single: there is no copy to cut", model.canAddEffect(riders.get(4)));
		assertEquals(BuilderModel.Toggle.REFUSED_FULL, model.toggleEffect(riders.get(4)));
		assertEquals(5, model.layerCount());

		// The other branch: one rider carrying two copies is one copy the ring can pay with.
		assertEquals(BuilderModel.Toggle.REMOVED, model.toggleEffect(riders.get(2)));
		assertTrue(model.setCount(model.indexOfEffect(riders.get(0).name()), 2));
		assertEquals("5 of 60 objects", model.budgetLabel());
		assertTrue("so the fifth pet is offered again", model.canAddEffect(riders.get(4)));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(riders.get(4)));
		assertEquals("the pair paid for the newcomer", 1, countOf(riders.get(0)));
		assertEquals(1, countOf(riders.get(4)));
		assertEquals("5 of 60 objects", model.budgetLabel());
		assertEquals(Collections.singletonList(riders.get(0).getDisplayName() + " now x1"), model.lastMadeRoom());
	}

	/** The speed row is beam-level too, and only ever sets one of the four speeds. */
	@Test
	public void setRingSpeedRunsEveryRiderAtTheSamePace()
	{
		final List<StockEffect> riders = riderCreatures();
		Assume.assumeTrue("two verified creatures", riders.size() >= 2);
		model.newDefinition("speed");
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(riders.get(0)));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(riders.get(1)));
		assertEquals(OrbitDefinition.DEFAULT_SPEED, ringSpeed(model));
		assertEquals(OrbitDefinition.DEFAULT_SPEED, model.layer(1).orbitSpeed);
		assertEquals(OrbitDefinition.DEFAULT_SPEED, model.layer(2).orbitSpeed);
		markSaved();

		assertFalse("the pace it is already running at", setRingSpeed(model, OrbitDefinition.DEFAULT_SPEED));
		assertFalse("a pace no button offers", setRingSpeed(model, 6));
		assertFalse(setRingSpeed(model, -8));
		assertEquals(OrbitDefinition.DEFAULT_SPEED, ringSpeed(model));
		assertFalse(model.isDirty());

		assertTrue(setRingSpeed(model, BuilderModel.RING_SPEED_PARKED));
		assertEquals(0, model.layer(1).orbitSpeed);
		assertEquals(0, model.layer(2).orbitSpeed);
		assertEquals("parked riders still stand on their spokes", 40, model.layer(1).orbitRadius);
		assertTrue(model.isDirty());
		assertTrue(setRingSpeed(model, OrbitDefinition.SPEEDS[2]));
		assertEquals(OrbitDefinition.SPEEDS[2], model.layer(1).orbitSpeed);
		assertEquals(OrbitDefinition.SPEEDS[2], model.layer(2).orbitSpeed);
		assertEquals("the centre piece never circles anything", 0, model.layer(0).orbitSpeed);
	}

	/** The ring row belongs to the beam: re-opening a saved one shows the ring it was saved with. */
	@Test
	public void loadReadsTheRingRowBackOffTheBeam()
	{
		final List<StockEffect> riders = riderCreatures();
		Assume.assumeTrue("a verified creature to ride", riders.size() >= 1);
		model.newDefinition("saved");
		assertTrue(model.setLane(1));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(riders.get(0)));
		assertTrue(setRingSpeed(model, OrbitDefinition.SPEEDS[1]));
		final BeamDefinition saved = model.snapshot();

		final BuilderModel reopened = new BuilderModel();
		assertEquals("nothing loaded, so the defaults", 0, reopened.lane());
		assertEquals(OrbitDefinition.DEFAULT_SPEED, ringSpeed(reopened));
		reopened.load(saved);
		assertEquals(1, reopened.lane());
		assertEquals(OrbitDefinition.SPEEDS[1], ringSpeed(reopened));

		reopened.load(BeamDefinition.newCustom("no riders"));
		assertEquals("a beam with no riders keeps the defaults", 0, reopened.lane());
		assertEquals(OrbitDefinition.DEFAULT_SPEED, ringSpeed(reopened));
	}

	/** The pool of sixty is no reason to grey a cell: a fourth centre piece and the ring round the pile are both open. */
	@Test
	public void aFullishCentreLeavesTheNextCellAndTheRingOpen()
	{
		final List<StockEffect> ones = new ArrayList<>(oneObjectEffects());
		ones.remove(StockEffect.MODERN);
		Assume.assumeTrue("the catalogue must offer four more verified one-object centre pieces", ones.size() >= 4);
		model.newDefinition("full");
		assertEquals(1, objectCount());
		for (int i = 0; i < 3; i++)
		{
			assertTrue(model.canAddEffect(ones.get(i)));
			assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(ones.get(i)));
		}
		assertEquals("the beam and three more objects", 4, objectCount());
		assertEquals("4 of 60 objects", model.budgetLabel());
		assertTrue("a fifth object is no problem", model.canAddEffect(ones.get(3)));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(ones.get(3)));
		assertEquals(5, objectCount());
		assertEquals(8, model.riderCapacity(1));
	}

	// ---------------------------------------------------------------- the places every rider stands in (J1)

	/**
	 * A lane has FIXED PLACES at fixed angles (J1): four on the pile (0, 512, 1024 and 1536 JAU) and eight around
	 * it (k x 256). The lane's SLOT MAP is where its riders stand and the only thing that says so - a layer's
	 * {@link BeamLayer#count} is the places that name it and {@link BeamLayer#copyPhases} their angles in slot
	 * order - so a joining pet takes the FIRST FREE places, a gap stays where it was made, and nothing closes up
	 * behind a rider that leaves. The quick fill ({@link BuilderModel#fill}, J4) is what spreads them evenly.
	 *
	 * <p>A single joining a trio round the pile (four with one taken off) takes the one place left (1536), and the fills then move
	 * the four of them about without ever adding or dropping a copy: ALTERNATING stands the single second (512)
	 * and closes the trio round it. Moved to the wide ring and grown to a second trio, the two hold six of the
	 * eight places.
	 */
	@Test
	public void aJoiningRiderTakesFreePlacesOfItsLane()
	{
		assumeBudgetEffects();
		Assume.assumeTrue(DRAGONS.isVerified() && DRAGONS.getKind() == EffectKind.CREATURE);
		model.load(BeamDefinition.newCustom("places"));
		assertEquals(Pattern.GROUPED, model.pattern(0));
		assertArrayEquals("a fresh lane holds nothing", new String[4], model.slots(0));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(FOUR));
		assertTrue("one of the four taken off: the last place is free", model.setCount(0, 3));
		assertArrayEquals("the trio holds the first three of the pile's four places",
			new String[]{FOUR.name(), FOUR.name(), FOUR.name(), null}, model.slots(0));
		assertEquals("the first rider starts the circle", 0, model.layer(0).orbitPhase);
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(DRAGONS));
		assertEquals("a trio and one more is the whole drop tile", 4, objectCount());
		assertEquals(1, model.layer(1).count);
		assertStandsInItsPlaces(0);
		assertArrayEquals("the trio holds the first three places", new int[]{0, 512, 1024}, copiesOf(0));
		assertEquals(0, model.layer(0).orbitPhase);
		assertEquals("and the single the fourth", 1536, model.layer(1).orbitPhase);
		assertArrayEquals("every rider carries its own places, one copy or three",
			new int[]{1536}, model.layer(1).copyPhases);
		assertEquals("four riders on four places", 4, spokesOn(0));

		assertTrue(model.fill(0, Pattern.ALTERNATING));
		assertStandsInItsPlaces(0);
		assertEquals("alternating fills the single into the second place", 512, model.layer(1).orbitPhase);
		assertArrayEquals("and the trio closes up round it", new int[]{0, 1024, 1536}, copiesOf(0));
		assertEquals(0, model.layer(0).orbitPhase);
		assertEquals(4, spokesOn(0));
		assertFalse("the same fill again moves nobody", model.fill(0, Pattern.ALTERNATING));

		model.load(BeamDefinition.newCustom("places8"));
		assertTrue(model.setLane(1));
		assertTrue(model.setSlot(1, 0, FOUR));
		assertTrue(model.setSlot(1, 1, FOUR));
		assertTrue(model.setSlot(1, 2, FOUR));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(DRAGONS));
		assertTrue(model.setCount(1, 3));
		assertArrayEquals("no even spread is free, so the newcomer takes the first free places of the eight",
			new String[]{FOUR.name(), FOUR.name(), FOUR.name(), DRAGONS.name(), DRAGONS.name(), DRAGONS.name(), null, null},
			model.slots(1));
		assertEquals("on the eight places the second trio is whole", 3, model.layer(1).count);
		assertEquals("the outer lane starts grouped", Pattern.GROUPED, model.pattern(1));
		assertStandsInItsPlaces(1);
		assertArrayEquals("the first trio keeps the places it was given", new int[]{0, 256, 512}, copiesOf(0));
		assertArrayEquals("and the second grows into the free ones after them",
			new int[]{768, 1024, 1280}, copiesOf(1));
		assertTrue(model.fill(1, Pattern.ALTERNATING));
		assertStandsInItsPlaces(1);
		assertArrayEquals("alternating interleaves them over the eight places",
			new int[]{0, 768, 1280}, copiesOf(0));
		assertArrayEquals(new int[]{256, 1024, 1792}, copiesOf(1));
		assertEquals(256, model.layer(1).orbitPhase);
		assertEquals("6 of 60 objects", model.budgetLabel());
		assertEquals("six riders standing round the pile", 6, model.plan().riders());
		assertEquals(6, spokesOn(1));
	}

	/** Four on a ring of eight take every second place, and a second pet the places between. */
	@Test
	public void twoPetsOnRingTwoTakeEverySecondPlaceEach()
	{
		final StockEffect first = rider(StockEffect.OLMLET);
		final StockEffect second = rider(StockEffect.ROCKY);
		model.load(BeamDefinition.newCustom("spread"));
		assertTrue(model.setLane(1));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(first));
		assertArrayEquals(new String[]{first.name(), null, first.name(), null, first.name(), null, first.name(), null},
			model.slots(1));
		assertArrayEquals(new int[]{0, 512, 1024, 1536}, copiesOf(0));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(second));
		assertArrayEquals(new String[]{first.name(), second.name(), first.name(), second.name(), first.name(),
			second.name(), first.name(), second.name()}, model.slots(1));
		assertArrayEquals(new int[]{256, 768, 1280, 1792}, copiesOf(1));
		assertTrue("nothing was trimmed", model.lastMadeRoom().isEmpty());
		assertStandsInItsPlaces(1);
	}

	/**
	 * Two quartets fill the eight places of the wide ring exactly, and the quick fill decides HOW: GROUPED stands
	 * each quartet in an arc of four (the second starting half a lap round, at 1024), ALTERNATING interleaves them
	 * a quarter of a spoke apart (the second at 256). Both reach the screen as filled, because each layer carries
	 * its copies' places, and neither leaves a place empty.
	 */
	@Test
	public void twoQuartetsFillTheEightPlaces()
	{
		assumeBudgetEffects();
		Assume.assumeTrue(DRAGONS.isVerified() && DRAGONS.getKind() == EffectKind.CREATURE);
		final StockEffect third = StockEffect.BABY_RED_DRAGON;
		Assume.assumeTrue(third.isVerified() && third.getKind() == EffectKind.CREATURE);
		model.load(BeamDefinition.newCustom("eight"));
		assertTrue(model.setLane(1));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(FOUR));
		assertEquals(4, model.layer(0).count);
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(DRAGONS));
		assertEquals(4, model.layer(1).count);
		assertTrue("they arrive interleaved, so grouping moves them", model.fill(1, Pattern.GROUPED));
		assertStandsInItsPlaces(1);
		assertArrayEquals("grouped: the first quartet takes four places in a row", new int[]{0, 256, 512, 768},
			copiesOf(0));
		assertArrayEquals("and the second the other four", new int[]{1024, 1280, 1536, 1792}, copiesOf(1));
		assertEquals("the second quartet starts half a lap round", 1024, model.layer(1).orbitPhase);
		assertEquals("eight places, one rider each", 8, spokesOn(1));
		assertTrue(model.fill(1, Pattern.ALTERNATING));
		assertStandsInItsPlaces(1);
		assertArrayEquals("alternating: every other place", new int[]{0, 512, 1024, 1536}, copiesOf(0));
		assertArrayEquals("a quarter of a spoke behind the first, as filled", new int[]{256, 768, 1280, 1792},
			copiesOf(1));
		assertEquals(256, model.layer(1).orbitPhase);
		assertEquals(8, spokesOn(1));
		assertEquals(0, model.layer(0).orbitPhase);
		assertEquals("8 of 60 objects", model.budgetLabel());
		assertEquals("and eight riders is what the user sees and the header says", 8, model.plan().riders());
		assertEquals(8, model.riderCount());
		// The eight places are taken, which is not the same as closed: a third pet is made room for out of the
		// later quartet's last place, and the ring is eight again with one more creature on it.
		assertTrue("a full ring is not a greyed cell", model.canAddEffect(third));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(third));
		assertEquals("the first quartet is untouched", 4, countOf(FOUR));
		assertEquals("the later of the two pays a place", 3, countOf(DRAGONS));
		assertEquals(1, countOf(third));
		assertEquals(8, model.plan().riders());
		assertEquals("8 of 60 objects", model.budgetLabel());
		assertEquals(Collections.singletonList(DRAGONS.getDisplayName() + " now x3"), model.lastMadeRoom());
		assertStandsInItsPlaces(1);
		assertEquals("and the three of them still hold eight different places", 8, spokesOn(1));
	}

	/**
	 * ALTERNATING over layers of DIFFERENT counts fills round-robin and lets the longer layer's leftovers take the
	 * places at the end - the layout no single layer's even fan can express, since a trio and a quartet do not
	 * share a spacing. The uneven hand is a trio, a quartet and a single: eight riders on the eight places, in the
	 * order the round-robin dealt them.
	 */
	@Test
	public void alternatingFillsUnequalCountsRoundRobinWithTheLeftoversLast()
	{
		final StockEffect first = rider(StockEffect.OLMLET);
		final StockEffect second = rider(StockEffect.ROCKY);
		final StockEffect last = rider(StockEffect.BEAVER);
		model.load(BeamDefinition.newCustom("uneven"));
		assertTrue(model.setLane(1));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(first));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(second));
		assertTrue(model.setCount(0, 3));
		assertTrue(model.setCount(1, 3));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(last));
		assertEquals("the ring had two places left for the third pet", 2, model.layer(2).count);
		assertTrue("the last pet drops to a single", model.setCount(2, 1));
		assertTrue("which leaves the second a place to grow into", model.setCount(1, 4));
		assertEquals(3, model.layer(0).count);
		assertEquals(4, model.layer(1).count);
		assertEquals(1, model.layer(2).count);
		assertEquals("3 + 4 + 1 riders fill the ring", 8, model.riderCount());

		assertTrue(model.fill(1, Pattern.ALTERNATING));
		assertStandsInItsPlaces(1);
		assertArrayEquals("the trio takes the first place and then every other one until it runs out",
			new int[]{0, 768, 1280}, copiesOf(0));
		assertArrayEquals("the quartet follows it round, and its leftovers take the last places",
			new int[]{256, 1024, 1536, 1792}, copiesOf(1));
		assertArrayEquals("the single stands where its one turn came", new int[]{512}, copiesOf(2));
		assertEquals("eight riders, eight places", 8, spokesOn(1));
	}

	/**
	 * The commonest orbit of all - one pet, four copies - fills the four places of the pile (0, 512, 1024 and
	 * 1536), and the four are the same four everywhere (the catalogue seeds its stock orbit into the same
	 * places).
	 */
	@Test
	public void aLoneCreaturesFourFillThePile()
	{
		final StockEffect pet = rider(StockEffect.OLMLET);
		model.load(BeamDefinition.newCustom("one pet"));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(pet));
		assertEquals(StockEffect.CREATURE_COPIES, model.layer(0).count);
		assertStandsInItsPlaces(0);
		final BeamLayer l = model.layer(0);
		assertEquals(0, l.orbitPhase);
		assertArrayEquals("all four places", new int[]{0, 512, 1024, 1536}, copiesOf(0));
		assertArrayEquals("written down, because the map is what says so", new int[]{0, 512, 1024, 1536}, l.copyPhases);
		final OrbitDefinition saved = model.orbitSnapshot();
		assertArrayEquals(new int[]{0, 512, 1024, 1536}, saved.ring(0).riders.get(0).copyPhases);
		assertArrayEquals("and the saved orbit carries the map itself",
			new String[]{pet.name(), pet.name(), pet.name(), pet.name()}, saved.ring(0).slots);
	}

	/**
	 * The two lanes are placed on their own maps and never mix: a fill or a count on one lane leaves every rider
	 * of the other exactly where it stood, and both lanes stand in their own places at once.
	 */
	@Test
	public void theTwoLanesArePlacedIndependently()
	{
		final StockEffect inner = rider(StockEffect.OLMLET);
		final StockEffect outerFirst = rider(StockEffect.ROCKY);
		final StockEffect outerSecond = rider(StockEffect.BEAVER);
		model.load(BeamDefinition.newCustom("both lanes"));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(inner));
		assertTrue(model.setLane(1));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(outerFirst));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(outerSecond));
		assertTrue("three each, so the outer lane keeps two places free", model.setCount(1, 3));
		assertTrue(model.setCount(2, 3));
		assertEquals(0, model.laneOf(0));
		assertEquals(1, model.laneOf(1));
		assertEquals(1, model.laneOf(2));
		assertStandsInItsPlaces(0);
		assertStandsInItsPlaces(1);
		final int[] onThePile = copiesOf(0);
		assertArrayEquals("the inner lane is a full four on its own four places",
			new int[]{0, 512, 1024, 1536}, onThePile);
		assertEquals("and the outer lane a six of its own", 6, spokesOn(1));

		assertTrue(model.fill(1, Pattern.ALTERNATING));
		assertEquals("the inner lane keeps its own pattern", Pattern.GROUPED, model.pattern(0));
		assertArrayEquals("and its riders do not move", onThePile, copiesOf(0));
		assertStandsInItsPlaces(1);
		assertTrue(model.setCount(1, 2));
		assertArrayEquals("nor when the outer lane loses a copy", onThePile, copiesOf(0));
		assertStandsInItsPlaces(0);
		assertStandsInItsPlaces(1);
	}

	/**
	 * Taking a rider out EMPTIES its places and leaves them empty - the ring does not close up any more, because
	 * where a pet stands is the map's word and not a share of the circle - and the Undo puts the layer back in the
	 * very places it left. Hiding one is the same: it keeps its places and simply draws nothing.
	 */
	@Test
	public void removingARiderEmptiesItsPlacesAndTheUndoPutsThemBack()
	{
		assumeBudgetEffects();
		Assume.assumeTrue(DRAGONS.isVerified() && DRAGONS.getKind() == EffectKind.CREATURE);
		model.load(BeamDefinition.newCustom("close"));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(FOUR));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(DRAGONS));
		assertEquals("the fourth of four places", 1536, model.layer(1).orbitPhase);

		assertTrue(model.removeLayer(0));
		assertArrayEquals("the trio's three places are empty now",
			new String[]{null, null, null, DRAGONS.name()}, model.slots(0));
		assertEquals("and the one that is left stands where it stood", 1536, model.layer(0).orbitPhase);
		assertTrue(model.restoreRemoved());
		assertEquals(FOUR.name(), model.layer(0).effect);
		assertEquals(0, model.layer(0).orbitPhase);
		assertEquals("back in the fourth place, with the trio round it again", 1536, model.layer(1).orbitPhase);
		assertArrayEquals(new int[]{0, 512, 1024}, copiesOf(0));

		assertTrue("a hidden rider keeps its places", model.setEnabled(0, false));
		assertEquals(1536, model.layer(1).orbitPhase);
		assertEquals(3, model.layer(0).count);
		assertTrue(model.setEnabled(0, true));
		assertEquals(1536, model.layer(1).orbitPhase);
		assertArrayEquals(new int[]{0, 512, 1024}, copiesOf(0));
		assertStandsInItsPlaces(0);
	}

	/**
	 * The one rule that outlives every fill: no two riders of a lane stand in one place. A place holds ONE name,
	 * so three singles, and then a quartet, a pair and a single, cover as many places as they have riders in
	 * GROUPED, ALTERNATING and SHUFFLED alike, and a reroll cannot stack them either.
	 */
	@Test
	public void everyFillGivesEveryRiderItsOwnPlace()
	{
		assumeBudgetEffects();
		Assume.assumeTrue(DRAGONS.isVerified() && DRAGONS.getKind() == EffectKind.CREATURE);
		final StockEffect third = StockEffect.BABY_RED_DRAGON;
		Assume.assumeTrue(third.isVerified() && third.getKind() == EffectKind.CREATURE);
		model.load(BeamDefinition.newCustom("places each"));
		assertTrue(model.setLane(1));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(FOUR));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(DRAGONS));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(third));
		for (int i = 0; i < 3; i++)
		{
			model.setCount(i, 1);
			assertEquals(1, model.layer(i).count);
		}
		for (Pattern p : Pattern.values())
		{
			model.fill(1, p);
			assertStandsInItsPlaces(1);
			assertEquals(p + ": three singles in three places", 3, spokesOn(1));
		}
		assertTrue(model.fill(1, Pattern.GROUPED));
		assertEquals("evenly over the eight, to the nearest place", 0, model.layer(0).orbitPhase);
		assertEquals(768, model.layer(1).orbitPhase);
		assertEquals(1280, model.layer(2).orbitPhase);

		assertTrue(model.setCount(0, 4));
		assertTrue(model.setCount(1, 2));
		assertEquals("4 + 2 + 1 riders", 7, model.riderCount());
		for (Pattern p : Pattern.values())
		{
			model.fill(1, p);
			assertStandsInItsPlaces(1);
			assertEquals(p + ": seven riders in seven places, none shared", 7, spokesOn(1));
		}
		assertTrue(model.reshuffle(1));
		assertStandsInItsPlaces(1);
		assertEquals("a reroll cannot stack them either", 7, spokesOn(1));
	}

	/** How many distinct phases the shown riders of {@code lane} put their copies at - riders on one spoke count once. */
	private int spokesOn(int lane)
	{
		final Set<Integer> spokes = new HashSet<>();
		for (int index = 0; index < model.layerCount(); index++)
		{
			final BeamLayer l = model.layer(index);
			if (model.laneOf(index) != lane || !l.enabled)
			{
				continue;
			}
			for (int k = 0; k < l.count; k++)
			{
				spokes.add(l.copyPhase(k));
			}
		}
		return spokes.size();
	}

	/**
	 * SHUFFLED permutes the grouped order by the lane's seed - the same hand every time for the same seed, so a
	 * saved orbit looks the same on every load - and "Shuffle" rerolls the seed and fills again. The map it paints
	 * is a layout no even fan could hold, and it travels with the orbit, so a save and a load stand every copy of
	 * every rider back where it was.
	 */
	@Test
	public void shuffledFillsTheOuterLaneBySeedAndReshuffleRerollsIt()
	{
		Assume.assumeTrue(BuilderModel.isRiderEffect(StockEffect.OLMLET) && BuilderModel.isRiderEffect(StockEffect.ROCKY)
			&& BuilderModel.isRiderEffect(StockEffect.BEAVER));
		model.newDefinition("shuffle");
		assertTrue(model.setLane(1));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(StockEffect.OLMLET));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(StockEffect.ROCKY));
		assertTrue(model.setCount(1, 3));
		assertTrue(model.setCount(2, 3));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(StockEffect.BEAVER));
		assertEquals("the ring has two places left for the third pet", 2, model.layer(3).count);
		assertEquals(8, model.riderCount());
		assertEquals(0, model.seed(1));
		assertTrue(model.fill(1, Pattern.SHUFFLED));
		assertEquals(Pattern.SHUFFLED, model.pattern(1));
		assertEquals("the inner lane is not touched", Pattern.GROUPED, model.pattern(0));
		assertStandsInItsPlaces(1);
		assertEquals("a shuffled hand still gives every rider its own place", 8, spokesOn(1));

		final int before = model.seed(1);
		assertTrue(model.reshuffle(1));
		assertTrue("a new hand", before != model.seed(1));
		assertEquals("the seed is saved with the orbit", model.seed(1), model.orbitSnapshot().ring(1).seed);
		assertStandsInItsPlaces(1);
		assertEquals(8, spokesOn(1));
		assertFalse(model.reshuffle(-1));
		assertFalse(model.reshuffle(-1));

		// The map travels with the orbit: a reload lands every COPY of every rider where it was.
		final OrbitDefinition saved = model.orbitSnapshot();
		final List<int[]> placed = new ArrayList<>();
		for (int index = 1; index < model.layerCount(); index++)
		{
			placed.add(copiesOf(index));
		}
		model.loadOrbit(saved);
		for (int i = 0; i < placed.size(); i++)
		{
			assertArrayEquals("rider " + i, placed.get(i), copiesOf(1 + i));
		}

		// And the seed is what decides the hand a fill paints: some other roll of it deals a different one.
		final Lane rolled = saved.ring(1).copy();
		boolean anyDifferent = false;
		for (int seed = 1; seed <= 20 && !anyDifferent; seed++)
		{
			rolled.seed = seed;
			anyDifferent = !sameDeal(Lane.phasesFor(saved.ring(1)), Lane.phasesFor(rolled));
		}
		assertTrue("the shuffle really is dealt from the seed", anyDifferent);
	}

	// ---------------------------------------------------------------- the dots (J2, J3, J4)

	/** The map the Orbit grids draw their dots over: one entry per place, a copy the caller may keep. */
	@Test
	public void slotsIsTheLanesOwnMapAndAlwaysItsOwnLength()
	{
		final StockEffect pet = rider(StockEffect.OLMLET);
		assertEquals("nothing loaded: an empty pile of four", 4, model.slots(0).length);
		assertEquals("and a ring of eight", 8, model.slots(1).length);
		assertArrayEquals("a non-lane reads as the inner lane", new String[4], model.slots(-1));
		assertArrayEquals(new String[4], model.slots(-1));
		model.load(BeamDefinition.newCustom("map"));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(pet));
		final String[] map = model.slots(0);
		assertArrayEquals(new String[]{pet.name(), pet.name(), pet.name(), pet.name()}, map);
		map[3] = "MEDDLED";
		assertEquals("what it hands back is a copy", pet.name(), model.slots(0)[3]);
		assertEquals(0, Lane.slotAngle(0, 4));
		assertEquals(512, Lane.slotAngle(1, 4));
		assertEquals(256, Lane.slotAngle(1, 8));
	}

	/**
	 * A dot on an EMPTY place puts that cell's pet there (J3): a pet that is not on the bench is turned on first -
	 * one kept layer, seeded as its cell would seed it, standing in that ONE place - and it ends as the chip in
	 * hand. A pet already on the lane simply gains the place as one more copy.
	 */
	@Test
	public void aDotOnAnEmptyPlacePutsThePetThereAndLeavesItInHand()
	{
		final StockEffect first = rider(StockEffect.OLMLET);
		final StockEffect second = rider(StockEffect.ROCKY);
		model.load(BeamDefinition.newCustom("dots"));
		assertTrue(model.setSlot(0, 2, first));
		assertEquals("one layer, one place", 1, model.layerCount());
		assertEquals(1, model.layer(0).count);
		assertEquals("place 2 of four is 1024 JAU", 1024, model.layer(0).orbitPhase);
		assertArrayEquals(new int[]{1024}, model.layer(0).copyPhases);
		assertEquals("the pet it put down is in hand", 0, model.selectedChip());
		assertEquals(BuilderModel.Thing.ORBIT_1, model.thing());
		assertEquals("seeded exactly as its cell would seed it", StockEffect.RIDER_SEED_SCALE, model.layer(0).scalePct);
		assertEquals(40, model.layer(0).orbitRadius);
		assertEquals(OrbitDefinition.DEFAULT_SPEED, model.layer(0).orbitSpeed);
		assertTrue("a dot is an edit to the orbit half", model.isOrbitDirty());
		assertFalse("and to nothing else", model.isBeamDirty());

		assertTrue("the same pet on another place is one more copy", model.setSlot(0, 0, first));
		assertEquals(1, model.layerCount());
		assertEquals(2, model.layer(0).count);
		assertArrayEquals("in slot order, whichever order the dots were clicked", new int[]{0, 1024}, copiesOf(0));
		assertFalse("a pet already standing there is not put there again", model.setSlot(0, 0, first));

		assertTrue(model.setSlot(0, 3, second));
		assertEquals(2, model.layerCount());
		assertEquals(1, model.selectedChip());
		assertArrayEquals(new String[]{first.name(), null, first.name(), second.name()},
			model.slots(0));
		assertStandsInItsPlaces(0);
		assertEquals("the chips still count the copies",
			first.getDisplayName() + " x2" + BuilderModel.Chip.SEPARATOR + "Orbit 1", model.chips().get(0).label());
	}

	/**
	 * A dot on a place ANOTHER pet holds takes it over - which costs the lane nothing, so it is never refused -
	 * and the pet that loses its LAST place leaves the bench with the ten-second Undo. That undo puts the place
	 * back with the layer: it restores the map the click painted over, so the pet that took the place gives it up
	 * again.
	 */
	@Test
	public void aDotOnAnotherPetsPlaceTakesItOverAndTheLastCopyLeavesWithTheUndo()
	{
		final StockEffect first = rider(StockEffect.OLMLET);
		final StockEffect second = rider(StockEffect.ROCKY);
		model.load(BeamDefinition.newCustom("swap"));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(first));
		assertTrue("one of the four taken off: the last place is free", model.clearSlot(0, 3));
		assertTrue(model.setSlot(0, 1, second));
		assertEquals("the trio paid the place and is still on the bench", 2, model.layer(0).count);
		assertEquals("and the notice says what it cost",
			Collections.singletonList(first.getDisplayName() + " now x2"), model.lastMadeRoom());
		assertArrayEquals(new int[]{0, 1024}, copiesOf(0));
		assertEquals(1, model.layer(1).count);
		assertEquals(512, model.layer(1).orbitPhase);
		assertFalse("nothing left the bench, so there is nothing to undo", model.canRestoreRemoved());

		assertTrue(model.setSlot(0, 0, second));
		assertEquals(1, model.layer(0).count);
		assertTrue(model.setSlot(0, 2, second));
		assertEquals("the pet with no place left is off the bench", 1, model.layerCount());
		assertEquals(second.name(), model.layer(0).effect);
		assertEquals(3, model.layer(0).count);
		assertTrue("and it left with the ten-second undo", model.canRestoreRemoved());
		assertTrue(model.restoreRemoved());
		assertEquals("the undo puts the place back with the layer", 2, model.layerCount());
		assertEquals(first.name(), model.layer(0).effect);
		assertArrayEquals(new String[]{second.name(), second.name(), first.name(), null},
			model.slots(0));
		assertStandsInItsPlaces(0);
	}

	/** A pet stands on ONE lane at a time: a dot on the other lane's ring moves it there, into that one place. */
	@Test
	public void aDotOnTheOtherLanesRingMovesThePetOntoIt()
	{
		final StockEffect pet = rider(StockEffect.OLMLET);
		model.load(BeamDefinition.newCustom("move"));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(pet));
		assertEquals(StockEffect.CREATURE_COPIES, model.layer(0).count);
		assertTrue(model.setSlot(1, 5, pet));
		assertEquals("one pet, one layer, wherever it stands", 1, model.layerCount());
		assertEquals(1, model.laneOf(0));
		assertEquals("in the one place the dot named", 1, model.layer(0).count);
		assertEquals(5 * 256, model.layer(0).orbitPhase);
		assertEquals(128, model.layer(0).orbitRadius);
		assertArrayEquals("and the pile it left holds nothing", new String[4], model.slots(0));
		assertEquals(BuilderModel.Thing.ORBIT_2, model.thing());
		assertStandsInItsPlaces(1);
	}

	/** A dot on a YELLOW place empties it, and the last one takes the layer with it - Undo and all. */
	@Test
	public void aDotOnAYellowPlaceEmptiesItAndTheLastOneRemovesTheLayer()
	{
		final StockEffect pet = rider(StockEffect.OLMLET);
		model.load(BeamDefinition.newCustom("clear"));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(pet));
		assertTrue("first make one place empty", model.clearSlot(0, 3));
		assertFalse("an empty place has nothing to clear", model.clearSlot(0, 3));
		assertFalse("and the pile has no fifth place", model.clearSlot(0, 4));
		assertFalse(model.clearSlot(-1, 0));
		assertTrue(model.clearSlot(0, 1));
		assertEquals("a copy went, the layer stayed", 2, model.layer(0).count);
		assertArrayEquals("and the gap stays where it was made", new int[]{0, 1024}, copiesOf(0));
		assertFalse("a copy is not a removal", model.canRestoreRemoved());
		assertTrue(model.clearSlot(0, 0));
		assertTrue(model.clearSlot(0, 2));
		assertEquals("the last place takes the layer with it", 0, model.layerCount());
		assertTrue(model.canRestoreRemoved());
		assertTrue(model.restoreRemoved());
		assertEquals(1, model.layerCount());
		assertEquals("back in the one place it still had", 1, model.layer(0).count);
		assertEquals(1024, model.layer(0).orbitPhase);
	}

	/** The quick fill moves the copies a lane already has and never adds or drops one (J4). */
	@Test
	public void theQuickFillsMoveTheCopiesWithoutAddingOrTakingAny()
	{
		final StockEffect first = rider(StockEffect.OLMLET);
		final StockEffect second = rider(StockEffect.ROCKY);
		model.load(BeamDefinition.newCustom("fill"));
		assertTrue(model.setLane(1));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(first));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(second));
		assertTrue("a gap in the middle of the lane", model.clearSlot(1, 1));
		assertEquals(7, model.riderCount());

		assertTrue(model.fill(1, Pattern.GROUPED));
		assertEquals("a fill adds no copy and takes none away", 7, model.riderCount());
		assertEquals(Pattern.GROUPED, model.pattern(1));
		assertEquals(4, model.layer(0).count);
		assertEquals(3, model.layer(1).count);
		assertStandsInItsPlaces(1);
		assertFalse("the same fill twice moves nobody", model.fill(1, Pattern.GROUPED));

		assertTrue(model.fill(1, Pattern.ALTERNATING));
		assertEquals(Pattern.ALTERNATING, model.pattern(1));
		assertEquals(7, model.riderCount());
		assertStandsInItsPlaces(1);
		assertEquals("seven riders, seven places", 7, spokesOn(1));
		assertFalse("nothing to fill with nothing loaded",
			new BuilderModel().fill(1, Pattern.GROUPED));
		assertFalse(model.fill(-1, Pattern.GROUPED));
	}

	/** A rider's count IS its places: it grows into the free ones and gives up its last, and never robs a pet. */
	@Test
	public void setCountIsThePlacesSaidAsANumber()
	{
		final StockEffect first = rider(StockEffect.OLMLET);
		final StockEffect second = rider(StockEffect.ROCKY);
		model.load(BeamDefinition.newCustom("counts"));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(first));
		assertTrue(model.setCount(0, 1));
		assertArrayEquals("it keeps the first of the places it held",
			new String[]{first.name(), null, null, null}, model.slots(0));
		assertTrue(model.setSlot(0, 3, second));
		assertTrue("two free places left", model.canSetCount(0, 3));
		assertFalse("but no fourth to grow into", model.canSetCount(0, 4));
		assertTrue(model.setCount(0, 3));
		assertArrayEquals(new String[]{first.name(), first.name(), first.name(), second.name()},
			model.slots(0));
		assertEquals("4 of 60 objects", model.budgetLabel());
		assertFalse("no place is ever taken off another pet for a count", model.canSetCount(0, 4));
		assertStandsInItsPlaces(0);
	}

	/** A dot on an empty place is a copy like any other: the pool has room, so only the lane's own places limit it. */
	@Test
	public void aDotOnAnEmptyPlaceIsNeverRefusedForWantOfObjects()
	{
		assumeBudgetEffects();
		final StockEffect pet = rider(StockEffect.OLMLET);
		model.load(BeamDefinition.newCustom("full"));
		appendCopies(ONE, 4);
		assertEquals("4 of 60 objects", model.budgetLabel());
		assertTrue("four beams on the centre leave the pile's places free", model.setSlot(0, 0, pet));
		assertEquals(5, model.layerCount());
		assertTrue(model.setSlot(1, 0, pet));
		assertEquals("the pet is one layer, with a place on each lane", "5 of 60 objects", model.budgetLabel());
	}

	/** What a dot is not: a centre piece, a place the lane does not have, a lane that is not one, an edit step. */
	@Test
	public void theDotsRefuseWhatIsNotAPlaceOrNotARider()
	{
		final StockEffect pet = rider(StockEffect.OLMLET);
		assertFalse("nothing loaded", model.setSlot(0, 0, pet));
		assertFalse(model.clearSlot(0, 0));
		model.load(BeamDefinition.newCustom("guards"));
		assertFalse("a centre piece has no ring to stand on",
			model.setSlot(0, 0, StockEffect.MODERN));
		assertFalse(model.setSlot(0, 0, null));
		assertFalse(model.setSlot(-1, 0, pet));
		assertFalse(model.setSlot(-1, 0, pet));
		assertFalse("the pile holds four places", model.setSlot(0, 4, pet));
		assertFalse(model.setSlot(0, -1, pet));
		assertEquals("and none of that put anything anywhere", 0, model.layerCount());
		assertTrue(model.setSlot(1, 7, pet));
		assertFalse("the ring holds eight", model.setSlot(1, 8, pet));
		assertTrue(model.beginEdit(0));
		assertFalse("a dot is a click on the grid, which the edit step does not show",
			model.setSlot(1, 0, pet));
		assertFalse(model.clearSlot(1, 7));
		model.finishEdit();
		assertTrue(model.clearSlot(1, 7));
	}

	/** The two maps travel with the orbit half, so a save and a load stand every pet back in its own place. */
	@Test
	public void theSnapshotCarriesTheMapsAndALoadStandsThemBackUp()
	{
		final StockEffect inner = rider(StockEffect.OLMLET);
		final StockEffect outer = rider(StockEffect.ROCKY);
		model.load(BeamDefinition.newCustom("save"));
		assertTrue(model.setSlot(0, 3, inner));
		assertTrue(model.setSlot(1, 6, outer));
		final OrbitDefinition saved = model.orbitSnapshot();
		assertArrayEquals(new String[]{null, null, null, inner.name()}, saved.ring(0).slots);
		assertArrayEquals(new String[]{null, null, null, null, null, null, outer.name(), null}, saved.ring(1).slots);
		assertEquals(1536, saved.ring(0).riders.get(0).orbitPhase);
		assertEquals(6 * 256, saved.ring(1).riders.get(0).orbitPhase);

		model.loadOrbit(saved);
		assertArrayEquals("a load stands them back where they were",
			new String[]{null, null, null, inner.name()}, model.slots(0));
		assertEquals(1536, model.layer(0).orbitPhase);
		assertEquals(6 * 256, model.layer(1).orbitPhase);
		assertFalse("and nothing moved, so nothing is unsaved", model.isOrbitDirty());
	}

	/**
	 * Every rider of {@code lane} on the bench stands in exactly the places its lane's SLOT MAP names it in: its
	 * {@link BeamLayer#count} is that many, its {@link BeamLayer#orbitPhase} the angle of the first and
	 * {@link BeamLayer#copyPhase} - the one thing the renderer and the budget read - every one of them, in slot
	 * order. And no place names a pet that is not on the lane.
	 */
	private void assertStandsInItsPlaces(int lane)
	{
		final String[] map = model.slots(lane);
		final Set<String> onTheLane = new HashSet<>();
		for (int index = 0; index < model.layerCount(); index++)
		{
			if (model.laneOf(index) != lane)
			{
				continue;
			}
			final BeamLayer l = model.layer(index);
			onTheLane.add(l.effect);
			final List<Integer> places = new ArrayList<>();
			for (int k = 0; k < map.length; k++)
			{
				if (l.effect.equals(map[k]))
				{
					places.add(k);
				}
			}
			assertFalse("layer " + index + " stands somewhere", places.isEmpty());
			assertEquals("layer " + index + " count", places.size(), l.count);
			assertEquals("layer " + index + " phase", placeAngle(places.get(0), map.length), l.orbitPhase);
			for (int k = 0; k < places.size(); k++)
			{
				assertEquals("layer " + index + " copy " + k, placeAngle(places.get(k), map.length), l.copyPhase(k));
			}
		}
		for (int k = 0; k < map.length; k++)
		{
			if (map[k] != null)
			{
				assertTrue("place " + k + " names a rider of the lane", onTheLane.contains(map[k]));
			}
		}
	}

	/** Where place {@code k} of a lane of {@code places} places stands, JAU: {@code k * 2048 / places}. */
	private static int placeAngle(int k, int places)
	{
		return k * BeamLayer.FULL_TURN / places;
	}

	/** Where the copies of the layer at {@code index} really stand, as the renderer reads them. */
	private int[] copiesOf(int index)
	{
		final BeamLayer l = model.layer(index);
		final int[] out = new int[Math.max(1, Math.min(BeamLayer.MAX_COUNT, l.count))];
		for (int k = 0; k < out.length; k++)
		{
			out[k] = l.copyPhase(k);
		}
		return out;
	}

	/** True when two deals put every copy of every layer in the same place. */
	private static boolean sameDeal(List<int[]> a, List<int[]> b)
	{
		if (a.size() != b.size())
		{
			return false;
		}
		for (int i = 0; i < a.size(); i++)
		{
			if (!Arrays.equals(a.get(i), b.get(i)))
			{
				return false;
			}
		}
		return true;
	}

	// ---------------------------------------------------------------- the two halves

	/** A verified rider the two-half tests lean on, or an assumption failure. */
	private static StockEffect rider(StockEffect e)
	{
		Assume.assumeTrue(e + " must be a verified rider", BuilderModel.isRiderEffect(e));
		return e;
	}

	/** An orbit with the given riders on its two lanes, as the store would hand it back. */
	private static OrbitDefinition orbitOf(String name, @Nullable BeamLayer inner, @Nullable BeamLayer outer)
	{
		final OrbitDefinition o = OrbitDefinition.newCustom(name);
		if (inner != null)
		{
			o.ring(0).riders.add(inner);
		}
		if (outer != null)
		{
			o.ring(1).riders.add(outer);
		}
		return o;
	}

	/** {@code count} copies of {@code e}'s default layer. */
	private static BeamLayer copies(StockEffect e, int count)
	{
		final BeamLayer l = e.defaultLayer();
		l.count = count;
		return l;
	}

	/**
	 * The bench is one flat list, saved as two things: {@link BuilderModel#beamSnapshot()} holds the centre
	 * pieces under the working id and name, {@link BuilderModel#orbitSnapshot()} the riders dealt into the two
	 * lanes by the ring each stands on, under the orbit's own id - and both lanes at once plan to the G10 line
	 * "8 of 60 objects".
	 */
	@Test
	public void theSnapshotsPartitionTheBenchIntoABeamAndAnOrbitWithTwoLanes()
	{
		final StockEffect olmlet = rider(StockEffect.OLMLET);
		final StockEffect rocky = rider(StockEffect.ROCKY);
		model.newDefinition("Both");
		assertNull("no riders, no orbit", model.orbitSnapshot());
		assertEquals(1, model.beamSnapshot().layers.size());
		assertNotNull("but the bench already has an orbit id for when one joins", model.orbitId());

		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(olmlet));
		assertTrue("three on the pile, four round it", model.setCount(1, 3));
		assertTrue(model.setLane(1));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(rocky));
		assertEquals(4, model.layer(2).count);
		assertTrue(model.setDirection(1, Direction.COUNTERCLOCKWISE));
		assertEquals("8 of 60 objects", model.budgetLabel());
		assertEquals(-1, model.laneOf(0));
		assertEquals(0, model.laneOf(1));
		assertEquals(1, model.laneOf(2));
		assertEquals(-1, model.laneOf(3));

		final BeamDefinition beam = model.beamSnapshot();
		assertEquals(model.working().id, beam.id);
		assertEquals("Both", beam.name);
		assertTrue(beam.custom);
		assertEquals("the centre pieces only", 1, beam.layers.size());
		assertEquals(StockEffect.MODERN.name(), beam.layers.get(0).effect);
		assertNotSame(model.layer(0), beam.layers.get(0));

		final OrbitDefinition orbit = model.orbitSnapshot();
		assertNotNull(orbit);
		assertEquals(model.orbitId(), orbit.id);
		assertTrue(orbit.custom);
		assertEquals(1, orbit.ring(0).riders.size());
		assertEquals(olmlet.name(), orbit.ring(0).riders.get(0).effect);
		assertEquals(3, orbit.ring(0).riders.get(0).count);
		assertEquals(40, orbit.ring(0).riders.get(0).orbitRadius);
		assertEquals(OrbitDefinition.DEFAULT_SPEED, orbit.ring(0).riders.get(0).orbitSpeed);
		assertEquals(Direction.CLOCKWISE, orbit.ring(0).direction);
		assertEquals(1, orbit.ring(1).riders.size());
		assertEquals(rocky.name(), orbit.ring(1).riders.get(0).effect);
		assertEquals(4, orbit.ring(1).riders.get(0).count);
		assertEquals(128, orbit.ring(1).riders.get(0).orbitRadius);
		assertEquals("the outer lane turns the other way", -OrbitDefinition.DEFAULT_SPEED,
			orbit.ring(1).riders.get(0).orbitSpeed);
		assertEquals(Direction.COUNTERCLOCKWISE, orbit.ring(1).direction);
		assertEquals(OrbitDefinition.DEFAULT_SPEED, orbit.ring(1).speed);
		assertNotSame("a copy, not the live layer", model.layer(2), orbit.ring(1).riders.get(0));
		orbit.ring(1).riders.get(0).scalePct = 777;
		beam.layers.get(0).scalePct = 777;
		assertEquals("mutating a snapshot never reaches the model", 100, model.layer(0).scalePct);
		assertEquals("the outer lane's own seed (K7)", StockEffect.OUTER_RIDER_SEED_SCALE, model.layer(2).scalePct);
		assertEquals("the flat snapshot still holds everything", 3, model.snapshot().layers.size());
	}

	/**
	 * {@code load(beam, orbit)} composes centre pieces, then inner riders, then outer riders - the order the
	 * registry composes and the renderer registers - under the beam's identity and the orbit's, with the orbit's
	 * lane settings written onto its riders, both halves clean. A rider inside the beam is ignored: a saved beam
	 * holds centre pieces only.
	 */
	@Test
	public void loadComposesTheCentreThenTheInnerLaneThenTheOuterLaneAndStartsClean()
	{
		final StockEffect olmlet = rider(StockEffect.OLMLET);
		final StockEffect rocky = rider(StockEffect.ROCKY);
		final BeamDefinition beam = BeamDefinition.newCustom("Gold");
		beam.layers.add(StockEffect.MODERN.defaultLayer());
		beam.layers.add(StockEffect.BEAVER.defaultLayer());
		final OrbitDefinition orbit = orbitOf("Trio", copies(olmlet, 3), copies(rocky, 4));
		orbit.ring(1).direction = Direction.COUNTERCLOCKWISE;
		orbit.ring(1).speed = 16;
		orbit.ring(1).pattern = Pattern.ALTERNATING;
		orbit.ring(1).seed = 7;

		model.load(beam, orbit);
		assertEquals(3, model.layerCount());
		assertEquals(StockEffect.MODERN.name(), model.layer(0).effect);
		assertEquals(olmlet.name(), model.layer(1).effect);
		assertEquals(rocky.name(), model.layer(2).effect);
		assertEquals(-1, model.indexOfEffect(StockEffect.BEAVER.name()));
		assertEquals(0, model.layer(0).orbitRadius);
		assertEquals(40, model.layer(1).orbitRadius);
		assertEquals(128, model.layer(2).orbitRadius);
		assertEquals("the inner lane's signed pace", OrbitDefinition.DEFAULT_SPEED, model.layer(1).orbitSpeed);
		assertEquals("the outer lane's: fast, the other way", -OrbitDefinition.SPEEDS[2], model.layer(2).orbitSpeed);
		assertEquals(Direction.COUNTERCLOCKWISE, model.direction(1));
		assertEquals(16, model.speed(1));
		assertEquals(Pattern.ALTERNATING, model.pattern(1));
		assertEquals(7, model.seed(1));
		assertEquals(Direction.CLOCKWISE, model.direction(0));
		assertEquals(OrbitDefinition.DEFAULT_SPEED, model.speed(0));
		assertEquals("the current lane is the first rider's", 0, model.lane());
		assertEquals(beam.id, model.working().id);
		assertEquals("Gold", model.working().name);
		assertEquals(orbit.id, model.orbitId());
		assertEquals("Trio", model.orbitName());
		assertEquals("8 of 60 objects", model.budgetLabel());
		assertFalse(model.isBeamDirty());
		assertFalse(model.isOrbitDirty());
		assertFalse(model.isDirty());
		final OrbitDefinition asSaved = orbit.copy();
		asSaved.normalize();
		assertEquals("what was loaded is what would be saved", asSaved, model.orbitSnapshot());
		assertEquals(beam.id, model.beamSnapshot().id);
		assertEquals(1, model.beamSnapshot().layers.size());

		model.load(null, orbit);
		assertTrue("an orbit alone: an empty custom centre", model.hasDefinition());
		assertEquals(2, model.layerCount());
		assertEquals(0, model.beamSnapshot().layers.size());
		assertEquals("Custom beam", model.working().name);
		assertTrue(model.working().custom);
		assertFalse("nothing to save for the beam yet", model.isBeamDirty());
		assertFalse(model.isOrbitDirty());
		assertEquals("both lanes of the orbit spend the pool", "7 of 60 objects", model.budgetLabel());

		model.load(beam, null);
		assertEquals(1, model.layerCount());
		assertNull(model.orbitSnapshot());
		assertNotNull("a fresh orbit id waits for the first rider", model.orbitId());
		assertTrue(model.orbitId() != null && !model.orbitId().equals(orbit.id));
		assertFalse(model.isDirty());

		model.load(null, null);
		assertFalse("both null is nothing open", model.hasDefinition());
		assertNull(model.orbitId());
	}

	/** {@link BuilderModel#loadOrbit} replaces BOTH lanes and leaves the centre - and the beam's dirty flag - alone. */
	@Test
	public void loadOrbitReplacesBothLanesAndKeepsTheCentre()
	{
		final StockEffect olmlet = rider(StockEffect.OLMLET);
		final StockEffect rocky = rider(StockEffect.ROCKY);
		final StockEffect beaver = rider(StockEffect.BEAVER);
		model.newDefinition("keep");
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(olmlet));
		assertTrue(model.editLayer(0, l -> l.scalePct = 60));
		assertTrue(model.isBeamDirty());
		assertTrue(model.isOrbitDirty());

		final OrbitDefinition orbit = orbitOf("Pair", copies(rocky, 2), copies(beaver, 1));
		model.loadOrbit(orbit);
		assertEquals(3, model.layerCount());
		assertEquals("the centre piece stays, edit and all", StockEffect.MODERN.name(), model.layer(0).effect);
		assertEquals(60, model.layer(0).scalePct);
		assertEquals(rocky.name(), model.layer(1).effect);
		assertEquals(2, model.layer(1).count);
		assertEquals(0, model.laneOf(1));
		assertEquals(beaver.name(), model.layer(2).effect);
		assertEquals(1, model.laneOf(2));
		assertEquals("the olmlets are gone", -1, model.indexOfEffect(olmlet.name()));
		assertEquals(orbit.id, model.orbitId());
		assertEquals("Pair", model.orbitName());
		assertFalse("the orbit is what is on disk", model.isOrbitDirty());
		assertTrue("the beam is still the unsaved new one", model.isBeamDirty());
		assertEquals("4 of 60 objects", model.budgetLabel());
		final OrbitDefinition asSaved = orbit.copy();
		asSaved.normalize();
		assertEquals(asSaved, model.orbitSnapshot());

		model.loadOrbit(null);
		assertEquals("no riders at all", 1, model.layerCount());
		assertNull(model.orbitSnapshot());
		assertFalse(model.isOrbitDirty());
		assertTrue(model.isBeamDirty());
		assertTrue("a fresh orbit again", !orbit.id.equals(model.orbitId()));

		final BuilderModel empty = new BuilderModel();
		empty.loadOrbit(orbit);
		assertTrue("with nothing open, an orbit alone opens a bench", empty.hasDefinition());
		assertEquals(2, empty.layerCount());
		assertEquals(0, empty.beamSnapshot().layers.size());
	}

	/** {@link BuilderModel#loadBeam} replaces the centre pieces and leaves the riders - and the orbit's dirty flag - alone. */
	@Test
	public void loadBeamReplacesTheCentreAndKeepsTheRiders()
	{
		final StockEffect olmlet = rider(StockEffect.OLMLET);
		final BeamDefinition gold = BeamDefinition.newCustom("Gold");
		gold.layers.add(StockEffect.MODERN.defaultLayer());
		model.load(gold, orbitOf("Trio", copies(olmlet, 3), null));
		assertTrue(model.setSpeed(0, OrbitDefinition.SPEEDS[2]));
		assertTrue(model.isOrbitDirty());
		assertFalse(model.isBeamDirty());

		final BeamDefinition fire = BeamDefinition.newCustom("Fire");
		fire.layers.add(StockEffect.FIRE.defaultLayer());
		fire.layers.add(StockEffect.ROCKY.defaultLayer());
		model.loadBeam(fire);
		assertEquals(2, model.layerCount());
		assertEquals("the centre pieces go first", StockEffect.FIRE.name(), model.layer(0).effect);
		assertEquals("the riders stay", olmlet.name(), model.layer(1).effect);
		assertEquals("as they were", OrbitDefinition.SPEEDS[2], model.layer(1).orbitSpeed);
		assertEquals("a rider inside a beam is ignored", -1, model.indexOfEffect(StockEffect.ROCKY.name()));
		assertEquals(fire.id, model.working().id);
		assertEquals("Fire", model.working().name);
		assertFalse("the beam is what is on disk", model.isBeamDirty());
		assertTrue("the orbit is still the edited one", model.isOrbitDirty());
		assertEquals(OrbitDefinition.SPEEDS[2], model.speed(0));

		model.loadBeam(null);
		assertEquals("an empty centre", 1, model.layerCount());
		assertEquals(olmlet.name(), model.layer(0).effect);
		assertEquals(0, model.beamSnapshot().layers.size());
		assertTrue(model.working().custom);
		assertTrue(!fire.id.equals(model.working().id));
		assertFalse(model.isBeamDirty());
		assertTrue(model.isOrbitDirty());

		final BuilderModel empty = new BuilderModel();
		empty.loadBeam(fire);
		assertTrue("with nothing open, a beam alone opens a bench", empty.hasDefinition());
		assertEquals(1, empty.layerCount());
		assertNull(empty.orbitSnapshot());
	}

	/**
	 * A mutation dirties the half its layer belongs to and nothing else; a lane setting dirties the orbit; the
	 * name dirties the beam; each half is marked saved on its own; a half is clean again when its content is back
	 * to what was loaded or saved.
	 */
	@Test
	public void eachHalfIsDirtyOnItsOwn()
	{
		assumeBudgetEffects();
		final StockEffect olmlet = rider(StockEffect.OLMLET);
		final BeamDefinition gold = BeamDefinition.newCustom("Gold");
		gold.layers.add(StockEffect.MODERN.defaultLayer());
		model.load(gold, orbitOf("Trio", copies(olmlet, 3), null));
		assertFalse(model.isBeamDirty());
		assertFalse(model.isOrbitDirty());

		assertTrue(model.stepSize(0, 1));
		assertTrue("a centre piece grew", model.isBeamDirty());
		assertFalse(model.isOrbitDirty());
		assertTrue(model.isDirty());
		model.markBeamSaved();
		assertFalse(model.isBeamDirty());
		assertFalse(model.isDirty());

		assertTrue(model.stepLift(1, 1));
		assertTrue("a rider rose", model.isOrbitDirty());
		assertFalse(model.isBeamDirty());
		model.markOrbitSaved();
		assertFalse(model.isOrbitDirty());

		assertTrue(model.setDirection(0, Direction.IDLE));
		assertTrue("a lane parked", model.isOrbitDirty());
		assertFalse(model.isBeamDirty());
		assertTrue(model.setDirection(0, Direction.CLOCKWISE));
		assertFalse("and turns again: back to what was saved", model.isOrbitDirty());
		assertTrue(model.fill(0, Pattern.SHUFFLED));
		assertTrue(model.isOrbitDirty());
		model.markOrbitSaved();

		assertTrue(model.setName("Golder"));
		assertTrue("the name is the beam's", model.isBeamDirty());
		assertFalse(model.isOrbitDirty());
		markSaved();
		assertFalse(model.isDirty());

		assertTrue(model.setLane(1));
		assertFalse("the current lane is a cursor, not content", model.isDirty());
		assertTrue(model.setOrbitName("Trio renamed"));
		assertFalse("nor is the orbit's name", model.isOrbitDirty());
		assertEquals("Trio renamed", model.orbitSnapshot().name);

		assertEquals(BuilderModel.Toggle.REMOVED, model.toggleEffect(olmlet));
		assertTrue("the last rider left a saved orbit", model.isOrbitDirty());
		assertNull(model.orbitSnapshot());
		assertFalse(model.isBeamDirty());
		assertTrue(model.restoreRemoved());
		assertFalse("back to what was saved", model.isOrbitDirty());

		assertTrue(model.setCount(1, 2));
		assertTrue(model.isOrbitDirty());
		model.markOrbitSaved();
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(ONE));
		assertTrue("a centre piece joined, and the pair still fits beside it", model.isBeamDirty());
		assertTrue(model.lastMadeRoom().isEmpty());
		assertFalse(model.isOrbitDirty());
		model.markBeamSaved();
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(TWO));
		assertEquals("the fire cost the pair nothing", 2, model.layer(1).count);
		assertTrue("so only the beam half moved", model.isBeamDirty());
		assertFalse(model.isOrbitDirty());
	}

	/** A brand-new beam is unsaved whatever it holds; its orbit half is not, until a rider joins. */
	@Test
	public void aNewDefinitionIsABeamThatExistsNowhereYetAndNoOrbit()
	{
		final StockEffect olmlet = rider(StockEffect.OLMLET);
		model.newDefinition("New");
		assertTrue(model.isBeamDirty());
		assertFalse("no riders, nothing unsaved about the orbit", model.isOrbitDirty());
		assertTrue(model.removeLayer(0));
		assertTrue("empty, and still nowhere else", model.isBeamDirty());
		model.markBeamSaved();
		assertFalse(model.isBeamDirty());

		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(olmlet));
		assertTrue("the first rider is an orbit that exists nowhere", model.isOrbitDirty());
		assertFalse(model.isBeamDirty());
		model.markOrbitSaved();
		assertFalse(model.isOrbitDirty());
		assertEquals(BuilderModel.Toggle.REMOVED, model.toggleEffect(olmlet));
		assertTrue("and taking it out again is a change to that saved orbit", model.isOrbitDirty());
	}

	/**
	 * A joining layer comes from the seed the model was given - the registry's, with the player's own default
	 * size and lift laid over the catalogue's - and {@link BuilderModel#defaultEntryFrom} reads a layer back as
	 * such a default. Every click on the cell asks the seed afresh (I1).
	 */
	@Test
	public void theSeededSizeFollowsTheSupplier()
	{
		final StockEffect olmlet = rider(StockEffect.OLMLET);
		final Function<StockEffect, BeamLayer> seed = e ->
		{
			final BeamLayer l = e.defaultLayer();
			if (e == olmlet)
			{
				l.scalePct = 40;
				l.heightOffset = 12;
			}
			return l;
		};
		final BuilderModel seeded = new BuilderModel(seed, e -> false);
		seeded.newDefinition("mine");
		assertEquals("the seed is asked for the centre piece too", 100, seeded.layer(0).scalePct);
		assertEquals(BuilderModel.Toggle.ADDED, seeded.toggleEffect(olmlet));
		final BeamLayer l = seeded.layer(1);
		assertEquals("my default, not the catalogue's 25", 40, l.scalePct);
		assertEquals(12, l.heightOffset);
		assertEquals("the rest is still the catalogue's", StockEffect.CREATURE_COPIES, l.count);
		assertEquals(40, l.orbitRadius);
		assertEquals(OrbitDefinition.DEFAULT_SPEED, l.orbitSpeed);
		assertEquals(olmlet.name(), l.effect);
		assertEquals(new EffectDefaults.Entry(40, 12), seeded.defaultEntryFrom(1));
		assertEquals(new EffectDefaults.Entry(100, 0), seeded.defaultEntryFrom(0));
		assertNull(seeded.defaultEntryFrom(2));
		assertNull(seeded.defaultEntryFrom(-1));

		assertTrue(seeded.stepSize(1, 1));
		assertEquals(50, seeded.layer(1).scalePct);
		assertEquals(BuilderModel.Toggle.REMOVED, seeded.toggleEffect(olmlet));
		assertEquals(BuilderModel.Toggle.ADDED, seeded.toggleEffect(olmlet));
		assertEquals("on again is the seed, not the size it had (I1)", 40, seeded.layer(1).scalePct);

		final BuilderModel fallback = new BuilderModel(e -> null, e -> false);
		fallback.newDefinition("fallback");
		assertEquals(BuilderModel.Toggle.ADDED, fallback.toggleEffect(olmlet));
		assertEquals("a null seed falls back to the catalogue", StockEffect.RIDER_SEED_SCALE, fallback.layer(1).scalePct);
		assertEquals(olmlet.getRecipe().defaultLift, fallback.layer(1).heightOffset);

		final BeamLayer shared = olmlet.defaultLayer();
		final BuilderModel sharing = new BuilderModel(e -> e == olmlet ? shared : e.defaultLayer(), e -> false);
		sharing.newDefinition("shared");
		assertEquals(BuilderModel.Toggle.ADDED, sharing.toggleEffect(olmlet));
		assertNotSame("what the seed hands out is copied, never kept", shared, sharing.layer(1));
	}

	/**
	 * THE OUTER LANE SEEDS BIGGER (K7). A rider standing on the wide ring is a whole tile further from the
	 * camera than one on the pile, so it joins Orbit 2 at {@link StockEffect#OUTER_RIDER_SEED_SCALE} where it
	 * joins Orbit 1 at {@link StockEffect#RIDER_SEED_SCALE}. Every door into a lane seeds the same way, because
	 * they all go through the one place a layer is created for a known lane: a cell of the grid
	 * ({@link BuilderModel#toggleEffect}) on the lane the selector lights, a dot on the ring
	 * ({@link BuilderModel#setSlot}) on the lane the dot belongs to.
	 */
	@Test
	public void aRiderJoiningTheOuterLaneSeedsBiggerThanOneOnThePile()
	{
		final StockEffect pet = rider(StockEffect.OLMLET);
		final StockEffect other = rider(StockEffect.ROCKY);
		assertTrue("the outer seed must be the bigger of the two",
			StockEffect.OUTER_RIDER_SEED_SCALE > StockEffect.RIDER_SEED_SCALE);

		model.newDefinition("Sizes");
		assertEquals("the bench opens on the pile", 0, model.lane());
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(pet));
		final int inner = model.indexOfEffect(pet.name());
		assertEquals(0, model.laneOf(inner));
		assertEquals("Orbit 1 seeds the catalogue's one size", StockEffect.RIDER_SEED_SCALE,
			model.layer(inner).scalePct);

		model.setThing(BuilderModel.Thing.ORBIT_2);
		assertEquals(1, model.lane());
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(other));
		final int outer = model.indexOfEffect(other.name());
		assertEquals(1, model.laneOf(outer));
		assertEquals("Orbit 2 seeds bigger", StockEffect.OUTER_RIDER_SEED_SCALE, model.layer(outer).scalePct);
		assertEquals("and the rider on the pile is untouched", StockEffect.RIDER_SEED_SCALE,
			model.layer(inner).scalePct);
		assertEquals("the rest of the seed is the catalogue's", StockEffect.CREATURE_COPIES, model.layer(outer).count);
		assertEquals(128, model.layer(outer).orbitRadius);

		// Turning a cell off and on again starts from the defaults (I1) - which is now the LANE's default.
		assertTrue(model.stepSize(outer, 1));
		assertTrue("a step off the seed", StockEffect.OUTER_RIDER_SEED_SCALE != model.layer(outer).scalePct);
		assertEquals(BuilderModel.Toggle.REMOVED, model.toggleEffect(other));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(other));
		assertEquals("on again is the lane's seed, not the size it had", StockEffect.OUTER_RIDER_SEED_SCALE,
			model.layer(model.indexOfEffect(other.name())).scalePct);

		// The lane cursor takes the same door: the lane the selector lights is the size it seeds.
		final BuilderModel verbs = new BuilderModel();
		verbs.newDefinition("Verbs");
		assertEquals(BuilderModel.Toggle.ADDED, verbs.toggleEffect(pet));
		assertEquals(StockEffect.RIDER_SEED_SCALE, verbs.layer(1).scalePct);
		assertTrue(verbs.setLane(1));
		assertEquals(BuilderModel.Toggle.ADDED, verbs.toggleEffect(other));
		assertEquals(StockEffect.OUTER_RIDER_SEED_SCALE, verbs.layer(2).scalePct);
	}

	/**
	 * A dot on a lane's ring seeds that lane's size (K7), whichever lane the selector is lighting - and a rider
	 * that MOVES between the lanes keeps the size it has, by a dot or by the legacy {@code ring=} verb: a move is
	 * not a seed, and only a layer created for a lane takes that lane's seed.
	 */
	@Test
	public void aDotSeedsItsOwnLanesSizeAndAMoveKeepsTheSizeItHas()
	{
		final StockEffect pet = rider(StockEffect.OLMLET);
		final StockEffect other = rider(StockEffect.ROCKY);
		model.load(BeamDefinition.newCustom("dots"));

		assertTrue("a dot on the wide ring", model.setSlot(1, 3, pet));
		final int outer = model.indexOfEffect(pet.name());
		assertEquals(1, model.laneOf(outer));
		assertEquals("seeds the outer size", StockEffect.OUTER_RIDER_SEED_SCALE, model.layer(outer).scalePct);
		assertEquals("one place, one copy", 1, model.layer(outer).count);

		assertTrue("a dot on the pile", model.setSlot(0, 0, other));
		final int inner = model.indexOfEffect(other.name());
		assertEquals(0, model.laneOf(inner));
		assertEquals("seeds the catalogue's size", StockEffect.RIDER_SEED_SCALE, model.layer(inner).scalePct);

		// A pet that rides the other lane MOVES to the dot's lane - at the size it has, not at that lane's seed.
		assertTrue(model.setSlot(1, 1, other));
		assertEquals(1, model.laneOf(model.indexOfEffect(other.name())));
		assertEquals("a move is not a seed", StockEffect.RIDER_SEED_SCALE,
			model.layer(model.indexOfEffect(other.name())).scalePct);

		final BuilderModel outward = new BuilderModel();
		outward.newDefinition("outward");
		assertTrue(outward.setLane(1));
		assertEquals(BuilderModel.Toggle.ADDED, outward.toggleEffect(pet));
		assertEquals(StockEffect.OUTER_RIDER_SEED_SCALE, outward.layer(1).scalePct);
		assertTrue(outward.setLane(0));
		assertEquals("pointing the cursor elsewhere moves nobody, and a rider keeps its size",
			StockEffect.OUTER_RIDER_SEED_SCALE, outward.layer(1).scalePct);
	}

	/**
	 * A stored per-effect default is the player's own answer to "how big is an Olmlet for me", so it overlays the
	 * seed on EITHER lane (K7, section C): the lane's size is what a rider takes when nothing else has chosen one.
	 */
	@Test
	public void aStoredDefaultOverridesTheLaneSeedOnBothLanes()
	{
		final StockEffect pet = rider(StockEffect.OLMLET);
		final int mine = 40;
		assertTrue("the default must differ from both seeds, or it proves nothing",
			mine != StockEffect.RIDER_SEED_SCALE && mine != StockEffect.OUTER_RIDER_SEED_SCALE);
		final Function<StockEffect, BeamLayer> seed = e ->
		{
			final BeamLayer l = e.defaultLayer();
			if (e == pet)
			{
				new EffectDefaults.Entry(mine, 12).apply(l);
			}
			return l;
		};

		final BuilderModel seeded = new BuilderModel(seed, e -> e == pet);
		seeded.newDefinition("mine");
		assertEquals(BuilderModel.Toggle.ADDED, seeded.toggleEffect(pet));
		assertEquals("my size on the pile", mine, seeded.layer(1).scalePct);
		assertEquals(12, seeded.layer(1).heightOffset);

		assertEquals(BuilderModel.Toggle.REMOVED, seeded.toggleEffect(pet));
		seeded.setThing(BuilderModel.Thing.ORBIT_2);
		assertEquals(BuilderModel.Toggle.ADDED, seeded.toggleEffect(pet));
		assertEquals(1, seeded.laneOf(1));
		assertEquals("and my size out on the wide ring, not the lane's 35", mine, seeded.layer(1).scalePct);
		assertEquals(12, seeded.layer(1).heightOffset);
		assertEquals("a dot on the wide ring asks the same seed", mine,
			dotted(seed, pet, 1).scalePct);

		// A default that carries only a LIFT chooses no size, so the lane's seed still stands.
		final BuilderModel liftOnly = new BuilderModel(e ->
		{
			final BeamLayer l = e.defaultLayer();
			if (e == pet)
			{
				new EffectDefaults.Entry(null, 12).apply(l);
			}
			return l;
		}, e -> false);
		liftOnly.newDefinition("lift only");
		assertTrue(liftOnly.setLane(1));
		assertEquals(BuilderModel.Toggle.ADDED, liftOnly.toggleEffect(pet));
		assertEquals("no size of mine: the lane's", StockEffect.OUTER_RIDER_SEED_SCALE, liftOnly.layer(1).scalePct);
		assertEquals(12, liftOnly.layer(1).heightOffset);
	}

	/** A pet put down by a dot on {@code lane} of a fresh bench seeded by {@code seed}. */
	private static BeamLayer dotted(Function<StockEffect, BeamLayer> seed, StockEffect pet, int lane)
	{
		final BuilderModel m = new BuilderModel(seed, e -> e == pet);
		m.load(BeamDefinition.newCustom("dot"));
		assertTrue(m.setSlot(lane, 0, pet));
		return m.layer(m.indexOfEffect(pet.name()));
	}

	/**
	 * THE K7 CORNER, CLOSED (L2). A lane seeds a size only while nothing else has chosen one, and "has this
	 * player stored a size for that pet" is a question about the STORE - so the tab hands the answer in
	 * ({@link BuilderModel#BuilderModel(Function, Predicate)}) instead of leaving the model to read it off the
	 * seeded layer. A player whose stored size for an Olmlet is exactly the catalogue's
	 * {@link StockEffect#RIDER_SEED_SCALE} then keeps that 25 out on Orbit 2, where a model with no store
	 * seeds its 35. Orbit 1 asks nothing either way: it seeds no size
	 * of its own, and neither does a centre piece.
	 */
	@Test
	public void theStoresAnswerDecidesWhetherTheOuterLaneSeedsItsOwnSize()
	{
		final StockEffect pet = rider(StockEffect.OLMLET);
		// The player's own default IS the catalogue's size, so the seeded layer looks untouched.
		final Function<StockEffect, BeamLayer> seed = e ->
		{
			final BeamLayer l = e.defaultLayer();
			if (e == pet)
			{
				new EffectDefaults.Entry(StockEffect.RIDER_SEED_SCALE, null).apply(l);
			}
			return l;
		};
		assertEquals("the seed hands back exactly the catalogue's size", StockEffect.RIDER_SEED_SCALE,
			seed.apply(pet).scalePct);

		final BuilderModel told = new BuilderModel(seed, e -> e == pet);
		told.newDefinition("told");
		assertTrue(told.setLane(1));
		assertEquals(BuilderModel.Toggle.ADDED, told.toggleEffect(pet));
		assertEquals("the store says that 25 is the player's, so Orbit 2 leaves it alone",
			StockEffect.RIDER_SEED_SCALE, told.layer(1).scalePct);

		final BuilderModel notTold = new BuilderModel(seed, e -> false);
		notTold.newDefinition("not told");
		assertTrue(notTold.setLane(1));
		assertEquals(BuilderModel.Toggle.ADDED, notTold.toggleEffect(pet));
		assertEquals("no stored size: Orbit 2 seeds its own", StockEffect.OUTER_RIDER_SEED_SCALE,
			notTold.layer(1).scalePct);

		// Orbit 1 seeds no size of its own, so the answer changes nothing on the pile.
		for (boolean answer : new boolean[]{true, false})
		{
			final BuilderModel inner = new BuilderModel(seed, e -> answer);
			inner.newDefinition("inner " + answer);
			assertEquals(BuilderModel.Toggle.ADDED, inner.toggleEffect(pet));
			assertEquals("the pile keeps the seed's size whatever the store says",
				StockEffect.RIDER_SEED_SCALE, inner.layer(1).scalePct);
		}

		// And it is asked ONLY where it matters: once, about the pet the wide ring is seeding.
		final List<StockEffect> asked = new ArrayList<>();
		final Predicate<StockEffect> recording = e ->
		{
			asked.add(e);
			return true;
		};
		final BuilderModel watched = new BuilderModel(seed, recording);
		watched.newDefinition("watched");
		assertEquals(BuilderModel.Toggle.ADDED, watched.toggleEffect(pet));
		assertTrue("a centre piece and a rider on the pile never ask", asked.isEmpty());
		assertEquals(BuilderModel.Toggle.REMOVED, watched.toggleEffect(pet));
		assertTrue(watched.setLane(1));
		assertEquals(BuilderModel.Toggle.ADDED, watched.toggleEffect(pet));
		assertEquals("the wide ring asks about the pet it is seeding", Collections.singletonList(pet), asked);
		assertEquals(StockEffect.RIDER_SEED_SCALE, watched.layer(1).scalePct);

		// Every door into the lane goes through the one seeding place, so a dot asks the same question.
		final BuilderModel dot = new BuilderModel(seed, e -> e == pet);
		dot.load(BeamDefinition.newCustom("dot"));
		assertTrue(dot.setSlot(1, 0, pet));
		assertEquals("a dot on the wide ring keeps the stored 25 too", StockEffect.RIDER_SEED_SCALE,
			dot.layer(dot.indexOfEffect(pet.name())).scalePct);


		// A stored size that is NOT the catalogue's was already safe, and still is: the lane never seeds over a
		// size the player chose.
		final BuilderModel chosen = new BuilderModel(e ->
		{
			final BeamLayer l = e.defaultLayer();
			if (e == pet)
			{
				new EffectDefaults.Entry(40, null).apply(l);
			}
			return l;
		}, e -> true);
		chosen.newDefinition("chosen");
		assertTrue(chosen.setLane(1));
		assertEquals(BuilderModel.Toggle.ADDED, chosen.toggleEffect(pet));
		assertEquals(40, chosen.layer(1).scalePct);
	}

	/**
	 * LOADING NEVER RE-SEEDS (K7): a saved orbit keeps every size it holds, on either lane and whichever way it
	 * reaches the bench - both halves at once, the orbit half on its own, or a legacy flat preset. The lane seeds
	 * only what it CREATES.
	 */
	@Test
	public void loadingASavedOrbitLeavesItsSizesAlone()
	{
		final StockEffect pet = rider(StockEffect.OLMLET);
		final StockEffect other = rider(StockEffect.ROCKY);
		final BeamDefinition gold = BeamDefinition.newCustom("Gold");
		gold.layers.add(StockEffect.MODERN.defaultLayer());
		final BeamLayer inner = copies(pet, 2);
		final BeamLayer outer = copies(other, 2);
		outer.scalePct = 77;
		final OrbitDefinition saved = orbitOf("Saved", inner, outer);

		model.load(gold, saved);
		assertEquals(1, model.laneOf(2));
		assertEquals("the outer rider keeps the size it was saved with", 77, model.layer(2).scalePct);
		assertEquals("and the inner one the catalogue's", StockEffect.RIDER_SEED_SCALE, model.layer(1).scalePct);
		assertFalse("a load is not an edit", model.isOrbitDirty());

		model.loadOrbit(saved);
		assertEquals("the orbit half alone re-seeds nothing either", 77, model.layer(2).scalePct);
		assertEquals(StockEffect.RIDER_SEED_SCALE, model.layer(1).scalePct);

		// A legacy flat preset: its riders are read into lanes, not re-seeded, however small they were saved.
		final BeamDefinition legacy = BeamDefinition.newCustom("Legacy");
		legacy.layers.add(StockEffect.MODERN.defaultLayer());
		final BeamLayer wide = copies(other, 1);
		wide.scalePct = StockEffect.RIDER_SEED_SCALE;
		wide.orbitRadius = 128;
		wide.orbitSpeed = OrbitDefinition.DEFAULT_SPEED;
		legacy.layers.add(wide);
		model.load(legacy);
		assertEquals(1, model.laneOf(1));
		assertEquals("a legacy wide rider keeps its 25", StockEffect.RIDER_SEED_SCALE, model.layer(1).scalePct);
	}

	// ---------------------------------------------------------------- the two lanes

	/** Each lane's direction, pace and pattern drive its own riders and no others; the pile and the ring turn apart. */
	@Test
	public void laneSettingsDriveTheirOwnRidersOnly()
	{
		final StockEffect olmlet = rider(StockEffect.OLMLET);
		final StockEffect rocky = rider(StockEffect.ROCKY);
		final BeamDefinition gold = BeamDefinition.newCustom("Gold");
		gold.layers.add(StockEffect.MODERN.defaultLayer());
		model.load(gold, orbitOf("Both", copies(olmlet, 3), copies(rocky, 4)));
		assertEquals(OrbitDefinition.DEFAULT_SPEED, model.layer(1).orbitSpeed);
		assertEquals(OrbitDefinition.DEFAULT_SPEED, model.layer(2).orbitSpeed);

		assertTrue(model.setDirection(1, Direction.COUNTERCLOCKWISE));
		assertEquals("the outer lane reversed", -OrbitDefinition.DEFAULT_SPEED, model.layer(2).orbitSpeed);
		assertEquals("the inner lane did not", OrbitDefinition.DEFAULT_SPEED, model.layer(1).orbitSpeed);
		assertFalse("already that way", model.setDirection(1, Direction.COUNTERCLOCKWISE));
		assertTrue(model.setSpeed(0, OrbitDefinition.SPEEDS[2]));
		assertEquals(OrbitDefinition.SPEEDS[2], model.layer(1).orbitSpeed);
		assertEquals(-OrbitDefinition.DEFAULT_SPEED, model.layer(2).orbitSpeed);
		assertFalse("already that pace", model.setSpeed(0, OrbitDefinition.SPEEDS[2]));

		assertTrue(model.setDirection(0, Direction.IDLE));
		assertEquals("parked: no pace, the spoke kept", 0, model.layer(1).orbitSpeed);
		assertEquals(40, model.layer(1).orbitRadius);
		assertEquals("the ring row reads the current lane as parked", 0, ringSpeed(model));
		assertTrue("a pace set while parked is remembered", model.setSpeed(0, OrbitDefinition.SPEEDS[0]));
		assertEquals(OrbitDefinition.SPEEDS[0], model.speed(0));
		assertEquals("but the riders stay parked", 0, model.layer(1).orbitSpeed);
		assertTrue(model.setDirection(0, Direction.CLOCKWISE));
		assertEquals("and take it when the lane turns again", OrbitDefinition.SPEEDS[0], model.layer(1).orbitSpeed);

		assertFalse("a pace no button offers", model.setSpeed(1, 6));
		assertFalse("0 is not a pace: park with the direction", model.setSpeed(1, 0));
		assertFalse(model.setSpeed(-1, OrbitDefinition.SPEEDS[0]));
		assertFalse(model.setDirection(-1, Direction.IDLE));
		assertFalse(model.setDirection(-1, Direction.IDLE));
		assertFalse(model.setDirection(1, null));
		assertFalse(model.fill(-1, Pattern.SHUFFLED));
		assertEquals("a non-lane reads as the inner lane", Direction.CLOCKWISE, model.direction(-1));
		assertEquals(OrbitDefinition.SPEEDS[0], model.speed(-1));
		assertTrue(BuilderModel.isLaneSpeed(4) && BuilderModel.isLaneSpeed(8) && BuilderModel.isLaneSpeed(16));
		assertFalse(BuilderModel.isLaneSpeed(0) || BuilderModel.isLaneSpeed(6));

		assertFalse(model.setLane(-1));
		assertFalse(model.setLane(-1));
		assertTrue(model.setLane(1));
		assertFalse(model.setLane(1));
		assertEquals("the ring row is a view onto the current lane", 1, model.lane());
		assertEquals(OrbitDefinition.DEFAULT_SPEED, ringSpeed(model));
		assertEquals("nobody moved", 40, model.layer(1).orbitRadius);
		assertTrue(setRingSpeed(model, BuilderModel.RING_SPEED_PARKED));
		assertEquals("the legacy Parked parks the current lane", Direction.IDLE, model.direction(1));
		assertEquals(0, model.layer(2).orbitSpeed);
		assertEquals("the other lane is untouched", OrbitDefinition.SPEEDS[0], model.layer(1).orbitSpeed);
		assertTrue(setRingSpeed(model, OrbitDefinition.SPEEDS[2]));
		assertEquals("a legacy pace turns a parked lane clockwise", Direction.CLOCKWISE, model.direction(1));
		assertEquals(OrbitDefinition.SPEEDS[2], model.layer(2).orbitSpeed);
		assertFalse(model.setLane(-1));
		assertEquals(1, model.lane());
		assertTrue(model.setLane(0));
		assertTrue(model.setLane(1));
		assertEquals("riders stay on the ring they were added to", 40, model.layer(1).orbitRadius);
		assertEquals(128, model.layer(2).orbitRadius);
		assertEquals(OrbitDefinition.SPEEDS[2], model.layer(2).orbitSpeed);
		assertEquals(0, model.laneOf(1));
		assertEquals(1, model.laneOf(2));

		final BuilderModel empty = new BuilderModel();
		assertFalse(empty.setLane(1));
		assertFalse(empty.setDirection(1, Direction.IDLE));
		assertFalse(empty.setSpeed(1, 4));
		assertFalse(empty.fill(1, Pattern.SHUFFLED));
		assertFalse(empty.reshuffle(1));
		assertEquals(-1, empty.laneOf(0));
		assertNull(empty.orbitId());
		assertNull(empty.orbitName());
		assertFalse(empty.setOrbitName("x"));
	}

	/**
	 * The legacy flat load reads the riders into lanes the way the store's migration does (G5): direction from the
	 * sign of the first rider of each lane, pace snapped onto the ladder, grouped, seed 0 - and writes it back onto
	 * every rider of the lane, so the bench agrees with what the orbit half would save.
	 */
	@Test
	public void loadReadsALegacyPresetsRidersIntoLanesLikeTheMigration()
	{
		final StockEffect olmlet = rider(StockEffect.OLMLET);
		final StockEffect rocky = rider(StockEffect.ROCKY);
		final StockEffect beaver = rider(StockEffect.BEAVER);
		final BeamDefinition legacy = BeamDefinition.newCustom("Legacy");
		legacy.layers.add(StockEffect.MODERN.defaultLayer());
		final BeamLayer first = copies(olmlet, 3);
		first.orbitRadius = 40;
		first.orbitSpeed = -12;
		final BeamLayer second = copies(rocky, 1);
		second.orbitRadius = 40;
		second.orbitSpeed = 4;
		final BeamLayer parked = copies(beaver, 2);
		parked.orbitRadius = 128;
		parked.orbitSpeed = 0;
		legacy.layers.add(first);
		legacy.layers.add(second);
		legacy.layers.add(parked);

		model.load(legacy);
		assertEquals(Direction.COUNTERCLOCKWISE, model.direction(0));
		assertEquals("12 snaps to Normal", OrbitDefinition.SPEEDS[1], model.speed(0));
		assertEquals(Pattern.GROUPED, model.pattern(0));
		assertEquals(0, model.seed(0));
		assertEquals("the first rider decides the lane, and every rider of it takes the same pace", -8, model.layer(1).orbitSpeed);
		assertEquals(-8, model.layer(2).orbitSpeed);
		assertEquals(Direction.IDLE, model.direction(1));
		assertEquals("an idle lane remembers Slow for when it turns", OrbitDefinition.DEFAULT_SPEED, model.speed(1));
		assertEquals(0, model.layer(3).orbitSpeed);
		assertEquals(128, model.layer(3).orbitRadius);
		assertEquals("the ring row shows the first rider's lane", 0, model.lane());
		assertEquals("as Normal - the magnitude", OrbitDefinition.SPEEDS[1], ringSpeed(model));
		assertEquals("Legacy orbit", model.orbitName());
		assertNotNull(model.orbitId());
		assertFalse(model.isDirty());
		final OrbitDefinition split = model.orbitSnapshot();
		assertEquals(2, split.ring(0).riders.size());
		assertEquals(1, split.ring(1).riders.size());
		assertEquals(Direction.COUNTERCLOCKWISE, split.ring(0).direction);
		assertEquals(Direction.IDLE, split.ring(1).direction);
		assertTrue(split.custom);
		assertEquals("the beam half keeps the centre piece alone", 1, model.beamSnapshot().layers.size());
	}

	/** C1: the grid's partition is the catalogue's, and only verified riders are offered. */
	@Test
	public void isRiderEffectIsTheVerifiedHalfOfTheCataloguesPartition()
	{
		assertFalse(BuilderModel.isRiderEffect(null));
		assertFalse("a beam is what the riders circle", BuilderModel.isRiderEffect(StockEffect.MODERN));
		assertFalse("a spell effect too", BuilderModel.isRiderEffect(StockEffect.FIRE));
		assertFalse("centre-only creatures never ride", BuilderModel.isRiderEffect(StockEffect.KITTEN));
		assertTrue(StockEffect.KITTEN.isCentreOnly());
		for (StockEffect e : StockEffect.values())
		{
			assertEquals(e.name(), e.isRiderEffect() && e.isVerified(), BuilderModel.isRiderEffect(e));
		}
		final StockEffect gnome = StockEffect.DANCING_GNOME;
		Assume.assumeTrue("the gnome is still an unverified rider", gnome.isRiderEffect() && !gnome.isVerified());
		assertFalse("the partition says rider, the flag says not offered", BuilderModel.isRiderEffect(gnome));
	}

	/** The speed constants are the orbit's ladder. */
	@Test
	public void theRingSpeedsAliasTheOrbitLadder()
	{
		assertEquals(OrbitDefinition.DEFAULT_SPEED, OrbitDefinition.DEFAULT_SPEED);
		assertEquals(OrbitDefinition.SPEEDS[0], OrbitDefinition.SPEEDS[0]);
		assertEquals(OrbitDefinition.SPEEDS[OrbitDefinition.SPEEDS.length - 1], OrbitDefinition.SPEEDS[2]);
	}

	// ---------------------------------------------------------------- the selector and the chips (H2, I1, I3)

	/** A verified CENTRE piece for the beam half of the toggle tests, or an assumption failure. */
	private static StockEffect centre(StockEffect e)
	{
		Assume.assumeTrue(e + " must be a verified centre piece", e.isVerified() && !e.isRiderEffect());
		return e;
	}

	/**
	 * The room tests want a centre piece that charges the drop tile exactly ONE object, so three riders
	 * beside it fills the tile to the four the workbench sells and the next click has to cut a copy.
	 */
	private static void assumeOneObjectCentre(StockEffect e)
	{
		Assume.assumeTrue(e + " must be a verified one-object centre piece", e.isVerified() && !e.isRiderEffect()
			&& !e.getRecipe().halfCycleOverlay && e.defaultLayer().count == 1);
	}

	/** A saved beam holding one centre piece, as the beam library would hand it back. */
	private static BeamDefinition centrePiece(StockEffect e)
	{
		final BeamDefinition d = BeamDefinition.newCustom("Loaded");
		d.layers.add(e.defaultLayer());
		return d;
	}

	/** What a chip of that effect reads as: the name, "xN" while it draws more than one, then its orbit. */
	private static String chipLabel(StockEffect e, int count, BuilderModel.Thing thing)
	{
		return e.getDisplayName() + (count > 1 ? " x" + count : "")
			+ (thing == BuilderModel.Thing.BEAM ? "" : BuilderModel.Chip.SEPARATOR + thing.label());
	}

	/** H1: the bench opens on the beam, and lighting an orbit is what carries the lane cursor with it. */
	@Test
	public void theSelectorLightsOneThingAndCarriesTheLaneCursorWithIt()
	{
		assertEquals(-1, BuilderModel.Thing.BEAM.ring());
		assertEquals(0, BuilderModel.Thing.ORBIT_1.ring());
		assertEquals(1, BuilderModel.Thing.ORBIT_2.ring());
		assertEquals(5, BuilderModel.Thing.ORBIT_6.ring());
		assertEquals(BuilderModel.Thing.BEAM, BuilderModel.Thing.of(-1));
		assertEquals("a ring past the sixth is a centre piece", BuilderModel.Thing.BEAM, BuilderModel.Thing.of(6));
		for (BuilderModel.Thing t : BuilderModel.Thing.values())
		{
			assertSame(t.name(), t, BuilderModel.Thing.of(t.ring()));
		}
		assertEquals("Beam", BuilderModel.Thing.BEAM.label());
		assertEquals("Orbit 1", BuilderModel.Thing.ORBIT_1.label());
		assertEquals("Orbit 2", BuilderModel.Thing.ORBIT_2.label());
		assertEquals("beam", BuilderModel.Thing.BEAM.key());
		assertEquals("orbit1", BuilderModel.Thing.ORBIT_1.key());
		assertEquals("orbit2", BuilderModel.Thing.ORBIT_2.key());

		assertEquals("the tab opens on the beam", BuilderModel.Thing.BEAM, model.thing());
		model.newDefinition("selector");
		assertEquals(BuilderModel.Thing.BEAM, model.thing());
		assertEquals(0, model.lane());
		model.setThing(BuilderModel.Thing.ORBIT_2);
		assertEquals(BuilderModel.Thing.ORBIT_2, model.thing());
		assertEquals("the next rider joins the lane that is lit", 1, model.lane());
		model.setThing(BuilderModel.Thing.BEAM);
		assertEquals(BuilderModel.Thing.BEAM, model.thing());
		assertEquals("a centre piece stands on no lane, so the cursor is left where it was",
			1, model.lane());
		model.setThing(BuilderModel.Thing.ORBIT_1);
		assertEquals(0, model.lane());
		model.setThing(null);
		assertEquals("null is ignored", BuilderModel.Thing.ORBIT_1, model.thing());
		model.load(twoLayers());
		assertEquals("loading is not the tab's selector: it lights nothing of its own",
			BuilderModel.Thing.ORBIT_1, model.thing());
	}

	/**
	 * I1: a cell turned on is a KEPT layer at once - the picture, the plan, the budget and the chips row all hold
	 * it - and it is the layer IN HAND, the chip the settings panel edits.
	 */
	@Test
	public void togglingACellOnMakesItAKeptLayerAndTheChipInHand()
	{
		final StockEffect olmlet = rider(StockEffect.OLMLET);
		Assume.assumeTrue("a creature seeds as four", olmlet.defaultLayer().count == StockEffect.CREATURE_COPIES);
		model.newDefinition("toggle on");
		markSaved();
		assertFalse(model.isDirty());
		model.setThing(BuilderModel.Thing.ORBIT_1);
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(olmlet));

		final int index = model.layerCount() - 1;
		assertEquals("it is the layer that was just appended", index, model.indexOfEffect(olmlet.name()));
		assertEquals("it joined the lit orbit", 0, model.laneOf(index));
		assertEquals(StockEffect.CREATURE_COPIES, model.layer(index).count);
		assertEquals("the picture holds it like any other layer", 2, model.snapshot().layers.size());
		assertEquals("and the budget line counts it", "5 of 60 objects", model.budgetLabel());
		assertEquals(4, model.riderCount());

		assertEquals("it is in the build at once", 2, model.chips().size());
		assertEquals(StockEffect.MODERN, model.chips().get(0).effect);
		assertEquals(index, model.chips().get(1).index);
		assertEquals("and it is the chip in hand", index, model.selectedChip());
		assertEquals("on the thing it stands on", BuilderModel.Thing.ORBIT_1, model.thing());
		assertNotNull("the orbit half has a rider to save", model.orbitSnapshot());
		assertEquals(1, model.orbitSnapshot().ring(0).riders.size());
		assertEquals("the beam half is the centre piece alone", 1, model.beamSnapshot().layers.size());
		assertTrue("a rider is a change of the orbit half", model.isOrbitDirty());
		assertFalse("and of that half alone", model.isBeamDirty());

		model.markOrbitSaved();
		assertFalse("saving it is the ordinary save", model.isOrbitDirty());
		assertEquals("and it survived the save", 2, model.layerCount());
	}

	/** Two cells on in a row: both are kept, each on the thing that was lit, and the last one is in hand. */
	@Test
	public void aSecondCellOnJoinsBesideTheFirst()
	{
		final StockEffect olmlet = rider(StockEffect.OLMLET);
		final StockEffect rocky = rider(StockEffect.ROCKY);
		model.newDefinition("two on");
		model.setThing(BuilderModel.Thing.ORBIT_1);
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(olmlet));
		model.setThing(BuilderModel.Thing.ORBIT_2);
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(rocky));

		assertEquals("nothing replaced anything", 3, model.layerCount());
		assertEquals(3, model.chips().size());
		assertEquals(1, model.indexOfEffect(olmlet.name()));
		assertEquals(2, model.indexOfEffect(rocky.name()));
		assertEquals(0, model.laneOf(1));
		assertEquals(1, model.laneOf(2));
		assertEquals("the last one clicked is in hand", 2, model.selectedChip());
		assertEquals(BuilderModel.Thing.ORBIT_2, model.thing());
	}

	/**
	 * I1: a cell turned off takes its layer out with the ten-second undo, which is the way back to the layer AS IT
	 * WAS. Its arrival cost the others nothing, since the pool of sixty has room.
	 */
	@Test
	public void togglingACellOffKeepsTheRoomItWasGivenAndOffersTheUndo()
	{
		assumeWorkedExampleEffects();
		model.load(BeamDefinition.newCustom("toggle off"));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(DRAGONS));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(LIGHTNING));
		assertEquals("5 of 60 objects", model.budgetLabel());

		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(FIRE));
		assertEquals("the four keep every copy", StockEffect.CREATURE_COPIES, countOf(DRAGONS));
		assertTrue(model.lastMadeRoom().isEmpty());
		assertEquals("and the budget counts what is standing there", "7 of 60 objects", model.budgetLabel());
		assertEquals("the chip says what the row shows", 4, model.chips().get(0).count);
		assertEquals(chipLabel(DRAGONS, 4, BuilderModel.Thing.ORBIT_1), model.chips().get(0).label());
		final int fire = model.indexOfEffect(FIRE.name());
		assertEquals("the new layer is in hand", fire, model.selectedChip());

		assertEquals(BuilderModel.Toggle.REMOVED, model.toggleEffect(FIRE));
		assertEquals("the fire is gone", -1, model.indexOfEffect(FIRE.name()));
		assertEquals(2, model.chips().size());
		assertEquals("the layer that left is not in hand", -1, model.selectedChip());
		assertTrue("a click off makes room for nothing", model.lastMadeRoom().isEmpty());
		assertEquals("and nothing was cut to begin with", StockEffect.CREATURE_COPIES, countOf(DRAGONS));
		assertEquals(chipLabel(DRAGONS, 4, BuilderModel.Thing.ORBIT_1), model.chips().get(0).label());

		assertTrue("but the ten-second undo has the layer", model.canRestoreRemoved());
		assertTrue(model.restoreRemoved());
		assertEquals(3, model.chips().size());
		assertEquals(FIRE.name(), model.layer(fire).effect);
	}

	/**
	 * A centre piece clicked onto a pile that already carries the loaded trio costs the trio nothing: both halves
	 * stay as they were, only the beam half is unsaved, and a Save writes what is standing there.
	 */
	@Test
	public void aCentrePieceOnALoadedPileCostsTheOrbitNothing()
	{
		final StockEffect olmlet = rider(StockEffect.OLMLET);
		final StockEffect classic = centre(ONE);
		assumeOneObjectCentre(StockEffect.MODERN);
		model.load(centrePiece(StockEffect.MODERN), orbitOf("Trio", copies(olmlet, 3), null));
		assertFalse("both halves start clean", model.isDirty());
		assertEquals("the beam and the trio", "4 of 60 objects", model.budgetLabel());
		final int trio = model.indexOfEffect(olmlet.name());

		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(classic));
		assertEquals("the trio keeps every copy", 3, model.layer(trio).count);
		assertTrue(model.lastMadeRoom().isEmpty());
		assertEquals("5 of 60 objects", model.budgetLabel());
		assertEquals(3, model.chips().get(1).count);
		assertEquals(chipLabel(olmlet, 3, BuilderModel.Thing.ORBIT_1), model.chips().get(1).label());
		assertTrue("the new centre piece is a change of the beam half", model.isBeamDirty());
		assertFalse("and the orbit half is untouched", model.isOrbitDirty());
		assertEquals("the layer it made is in hand", model.indexOfEffect(classic.name()), model.selectedChip());

		markSaved();
		assertFalse("a Save writes what is on the bench, with nothing to drop first", model.isDirty());
		assertEquals(2, model.beamSnapshot().layers.size());
		assertEquals(3, model.orbitSnapshot().ring(0).riders.get(0).count);
	}

	/** The selector is a cursor: lighting another thing takes nothing out and leaves the hand alone. */
	@Test
	public void switchingTheSelectorTouchesNoLayer()
	{
		final StockEffect olmlet = rider(StockEffect.OLMLET);
		model.newDefinition("switch");
		model.setThing(BuilderModel.Thing.ORBIT_1);
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(olmlet));
		final BeamDefinition before = model.snapshot();

		model.setThing(BuilderModel.Thing.ORBIT_1);
		model.setThing(BuilderModel.Thing.BEAM);
		assertEquals(BuilderModel.Thing.BEAM, model.thing());
		assertEquals("the layers are the layers", before.layers, model.snapshot().layers);
		assertEquals(2, model.layerCount());
		assertEquals(olmlet.name(), model.layer(1).effect);
		assertEquals("and the chip is still in hand", 1, model.selectedChip());

		model.setThing(BuilderModel.Thing.ORBIT_2);
		assertEquals("the next rider would join the wide ring", 1, model.lane());
		assertEquals(2, model.layerCount());
	}

	/** Every load rebuilds the layer list, so the chip selection goes; the other half is left where it was. */
	@Test
	public void everyLoadClearsTheHandAndKeepsTheOtherHalf()
	{
		final StockEffect olmlet = rider(StockEffect.OLMLET);
		final StockEffect classic = centre(ONE);
		model.newDefinition("halves");
		model.setThing(BuilderModel.Thing.ORBIT_1);
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(olmlet));
		assertEquals(1, model.selectedChip());

		// loadBeam keeps the riders that are on the bench.
		model.loadBeam(centrePiece(classic));
		assertEquals("the rider stayed", 1, model.indexOfEffect(olmlet.name()));
		assertEquals(2, model.layerCount());
		assertEquals(classic.name(), model.layer(0).effect);
		assertEquals("but nothing is in hand", -1, model.selectedChip());

		// loadOrbit keeps the centre pieces.
		model.loadOrbit(null);
		assertEquals(-1, model.indexOfEffect(olmlet.name()));
		assertEquals(1, model.layerCount());
		assertEquals(-1, model.selectedChip());

		// and the flat load, which replaces the whole bench.
		model.setThing(BuilderModel.Thing.BEAM);
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(StockEffect.MODERN));
		assertEquals(1, model.selectedChip());
		model.load(BeamDefinition.newCustom("other"));
		assertEquals(0, model.layerCount());
		assertTrue(model.chips().isEmpty());
		assertEquals(-1, model.selectedChip());
	}

	/** Save (either half) writes the bench as it stands - there is nothing provisional to drop first (I1). */
	@Test
	public void savingEitherHalfWritesWhatIsOnTheBench()
	{
		final StockEffect olmlet = rider(StockEffect.OLMLET);
		final StockEffect classic = centre(ONE);
		model.newDefinition("save");
		markSaved();
		model.setThing(BuilderModel.Thing.ORBIT_2);
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(olmlet));
		assertTrue(model.isOrbitDirty());
		assertFalse("a rider round the pile is no change of the beam half", model.isBeamDirty());

		model.markOrbitSaved();
		assertEquals("the rider is still there", 2, model.layerCount());
		assertFalse(model.isOrbitDirty());
		assertEquals(1, model.orbitSnapshot().ring(1).riders.size());

		model.setThing(BuilderModel.Thing.BEAM);
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(classic));
		assertTrue(model.isBeamDirty());
		model.markBeamSaved();
		assertFalse(model.isBeamDirty());
		assertEquals("the beam that was saved is the beam that is on the bench",
			2, model.beamSnapshot().layers.size());
		assertFalse(model.isDirty());
	}

	/** A toggle dirties the half its layer belongs to and no other, and the half is clean again when it goes. */
	@Test
	public void aToggleDirtiesItsOwnHalfOnly()
	{
		final StockEffect olmlet = rider(StockEffect.OLMLET);
		final StockEffect rocky = rider(StockEffect.ROCKY);
		final StockEffect classic = centre(ONE);
		model.load(centrePiece(StockEffect.MODERN), orbitOf("Pair", copies(olmlet, 2), null));
		assertFalse(model.isDirty());

		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(classic));
		assertTrue("a centre piece dirties the beam half", model.isBeamDirty());
		assertFalse(model.isOrbitDirty());
		assertEquals(BuilderModel.Toggle.REMOVED, model.toggleEffect(classic));
		assertFalse("and the half is clean again the moment it goes", model.isDirty());

		model.setThing(BuilderModel.Thing.ORBIT_2);
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(rocky));
		assertTrue("a rider dirties the orbit half", model.isOrbitDirty());
		assertFalse(model.isBeamDirty());
		assertEquals(BuilderModel.Toggle.REMOVED, model.toggleEffect(rocky));
		assertFalse(model.isDirty());
		assertEquals(2, model.layerCount());
	}

	/** H2: one chip per layer, in layer order, reading as the row shows it. */
	@Test
	public void theChipsAreEveryLayerInOrderWithTheLabelTheRowShows()
	{
		final StockEffect olmlet = rider(StockEffect.OLMLET);
		final StockEffect rocky = rider(StockEffect.ROCKY);
		Assume.assumeTrue("the worked H2 example: four Olmlets and four Rockies",
			"Olmlet".equals(olmlet.getDisplayName()) && olmlet.defaultLayer().count == StockEffect.CREATURE_COPIES
				&& rocky.defaultLayer().count == StockEffect.CREATURE_COPIES);
		assertTrue("nothing loaded, nothing in the build", model.chips().isEmpty());

		model.newDefinition("chips");
		model.setThing(BuilderModel.Thing.ORBIT_1);
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(olmlet));
		model.setThing(BuilderModel.Thing.ORBIT_2);
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(rocky));
		append(new BeamLayer("MYSTERY"));

		final List<BuilderModel.Chip> chips = model.chips();
		assertEquals(4, chips.size());
		assertEquals(0, chips.get(0).index);
		assertEquals(StockEffect.MODERN, chips.get(0).effect);
		assertEquals(1, chips.get(0).count);
		assertEquals(BuilderModel.Thing.BEAM, chips.get(0).thing);
		assertEquals("a centre piece carries no suffix", "Modern beam", chips.get(0).label());

		assertEquals(1, chips.get(1).index);
		assertEquals(olmlet, chips.get(1).effect);
		assertEquals(countOf(olmlet), chips.get(1).count);
		assertEquals(BuilderModel.Thing.ORBIT_1, chips.get(1).thing);
		assertEquals("Olmlet x4 · Orbit 1", chips.get(1).label());
		assertEquals(chipLabel(olmlet, countOf(olmlet), BuilderModel.Thing.ORBIT_1), chips.get(1).label());

		assertEquals(2, chips.get(2).index);
		assertEquals(BuilderModel.Thing.ORBIT_2, chips.get(2).thing);
		assertEquals(chipLabel(rocky, countOf(rocky), BuilderModel.Thing.ORBIT_2), chips.get(2).label());

		assertNull("a name the catalogue does not know is still a chip", chips.get(3).effect);
		assertEquals(BuilderModel.Thing.BEAM, chips.get(3).thing);
		assertEquals("MYSTERY", chips.get(3).label());
		assertEquals("and the chip says what it stands for", "MYSTERY", chips.get(3).toString());

		model.setThing(BuilderModel.Thing.ORBIT_2);
		final StockEffect beaver = rider(StockEffect.BEAVER);
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(beaver));
		assertEquals("a cell turned on is in the build at once", 5, model.chips().size());
		assertEquals(beaver, model.chips().get(4).effect);
		assertEquals("and it is the chip in hand", 4, model.selectedChip());

		try
		{
			model.chips().add(null);
			fail("the chips are a snapshot of the bench, not the bench");
		}
		catch (UnsupportedOperationException expected)
		{
			// read, never written
		}
	}

	/** H2 / I3: a chip click selects that layer and jumps the selector; a cell turned on selects itself. */
	@Test
	public void selectingAChipLightsItsThing()
	{
		final StockEffect olmlet = rider(StockEffect.OLMLET);
		final StockEffect rocky = rider(StockEffect.ROCKY);
		model.newDefinition("select");
		model.setThing(BuilderModel.Thing.ORBIT_2);
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(rocky));
		final int rockyIndex = model.indexOfEffect(rocky.name());
		assertEquals("a cell turned on is the chip in hand", rockyIndex, model.selectedChip());

		model.selectChip(0);
		assertEquals(0, model.selectedChip());
		assertEquals("the centre chip lights the beam", BuilderModel.Thing.BEAM, model.thing());
		assertEquals("which stands on no lane, so the cursor stays", 1, model.lane());
		model.selectChip(rockyIndex);
		assertEquals(BuilderModel.Thing.ORBIT_2, model.thing());
		assertEquals(1, model.lane());

		model.setThing(BuilderModel.Thing.ORBIT_1);
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(olmlet));
		final int olmletIndex = model.indexOfEffect(olmlet.name());
		assertEquals("the new layer takes the hand", olmletIndex, model.selectedChip());
		assertEquals("on its own thing", BuilderModel.Thing.ORBIT_1, model.thing());
		model.selectChip(rockyIndex);
		assertEquals(rockyIndex, model.selectedChip());
		assertEquals(BuilderModel.Thing.ORBIT_2, model.thing());

		model.selectChip(99);
		assertEquals(-1, model.selectedChip());
		model.selectChip(-1);
		assertEquals(-1, model.selectedChip());
	}

	/** The index this class remembers travels with its layer, and is forgotten with it. */
	@Test
	public void theSelectionFollowsTheLayersThroughEveryMove()
	{
		final StockEffect olmlet = rider(StockEffect.OLMLET);
		model.load(threeLayers());
		model.selectChip(2);
		assertEquals(2, model.selectedChip());
		assertTrue(model.removeLayer(0));
		assertEquals("the selection stepped back with its layer", 1, model.selectedChip());
		assertTrue(model.restoreRemoved());
		assertEquals("and forward again with the restore", 2, model.selectedChip());
		assertEquals(2, model.moveLayer(0, 2));
		assertEquals("a move carries the index with it", 1, model.selectedChip());
		assertTrue(model.removeLayer(1));
		assertEquals("a removed chip is not in hand", -1, model.selectedChip());

		model.newDefinition("moves");
		model.setThing(BuilderModel.Thing.ORBIT_1);
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(olmlet));
		assertEquals(1, model.selectedChip());
		assertEquals(0, model.moveLayer(1, -1));
		assertEquals("the hand went with the layer", 0, model.selectedChip());
		assertEquals("and every layer is a chip", 2, model.chips().size());
		assertEquals(0, model.chips().get(0).index);
		assertTrue(model.removeLayer(0));
		assertEquals(-1, model.selectedChip());
		assertEquals(1, model.layerCount());
	}

	/** I2: what a click cannot join, and the clicks that do nothing at all. */
	@Test
	public void toggleRefusesWhatCannotJoinAndDoesNothingWithNothingToDo()
	{
		final StockEffect olmlet = rider(StockEffect.OLMLET);
		assertNull("nothing open", model.toggleEffect(olmlet));
		assertEquals(-1, model.selectedChip());
		assertTrue(model.chips().isEmpty());

		model.newDefinition("refuse");
		assertNull("no effect", model.toggleEffect(null));
		assertEquals(1, model.layerCount());
		assertEquals("even the seed's own cell is a toggle", BuilderModel.Toggle.REMOVED,
			model.toggleEffect(StockEffect.MODERN));
		assertEquals(0, model.layerCount());
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(StockEffect.MODERN));
		assertEquals(0, model.selectedChip());

		assertTrue(model.beginEdit(0));
		assertNull("the grid is not on the editing screen", model.toggleEffect(olmlet));
		assertEquals(1, model.layerCount());
		model.finishEdit();

		final List<StockEffect> ones = oneObjectEffects();
		Assume.assumeTrue("eleven one-object centre pieces to fill the centre half with", ones.size() > BeamDefinition.MAX_CENTRE_LAYERS);
		model.load(BeamDefinition.newCustom("full"));
		for (int i = 0; i < BeamDefinition.MAX_CENTRE_LAYERS; i++)
		{
			assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(ones.get(i)));
		}
		assertEquals("10 of 60 objects", model.budgetLabel());
		assertFalse(model.canAddEffect(ones.get(10)));
		assertEquals("a full centre half has nowhere to put it", BuilderModel.Toggle.REFUSED_FULL,
			model.toggleEffect(ones.get(10)));
		assertEquals(10, model.layerCount());
		assertEquals(10, model.chips().size());
		assertEquals("a refused click leaves the hand where it was", 9, model.selectedChip());
		assertTrue("a refused click starts the notice clean", model.lastMadeRoom().isEmpty());
	}

	/** I1: {@code toggleEffect} is the ONE door - on for a new effect, off for one that is in the build. */
	@Test
	public void toggleEffectIsTheOneDoorIntoTheBuild()
	{
		assumeBudgetEffects();
		model.load(BeamDefinition.newCustom("toggle"));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(ONE));
		assertEquals(1, model.chips().size());
		assertEquals("the new layer is the chip in hand", 0, model.selectedChip());

		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(TWO));
		assertEquals("both are kept", 2, model.chips().size());
		assertEquals(1, model.selectedChip());

		assertEquals(BuilderModel.Toggle.REMOVED, model.toggleEffect(ONE));
		assertEquals(-1, model.indexOfEffect(ONE.name()));
		assertEquals(1, model.chips().size());
		assertEquals("the hand followed its layer down the list", 0, model.selectedChip());
		assertEquals(TWO.name(), model.layer(model.selectedChip()).effect);
	}

	// ---------------------------------------------------------------- the rings (up to six) and the pool of sixty

	@Test
	public void anOrbitHoldsAtMostSixRingsAndAtLeastTwo()
	{
		model.newDefinition("rings");
		assertEquals("a fresh bench has two rings", 2, model.ringCount());
		assertEquals(6, BuilderModel.maxRings());
		assertFalse("two is the least", model.canRemoveRing(0));
		assertFalse(model.removeRing(0));
		final Set<Integer> radii = new HashSet<>();
		radii.add(model.radius(0));
		radii.add(model.radius(1));
		for (int ring = 2; ring < 6; ring++)
		{
			assertTrue(model.canAddRing());
			assertTrue(model.addRing());
			assertEquals(ring + 1, model.ringCount());
			assertEquals("the new ring is the lit one", BuilderModel.Thing.of(ring), model.thing());
			assertEquals(ring, model.lane());
			assertTrue("every ring has a size of its own", radii.add(model.radius(ring)));
			assertEquals(BuilderModel.Thing.of(ring).label(), "Orbit " + (ring + 1));
		}
		assertEquals(6, model.ringCount());
		assertFalse("six is the most", model.canAddRing());
		assertFalse(model.addRing());
		assertEquals(6, model.ringCount());
		assertTrue("an empty ring is no orbit", model.orbitSnapshot() == null);
		assertTrue(model.removeRing(5));
		assertEquals(5, model.ringCount());
		assertEquals("the lit thing steps back to a ring that exists", BuilderModel.Thing.ORBIT_5, model.thing());
		assertTrue(model.canAddRing());
		model.setThing(BuilderModel.Thing.ORBIT_6);
		assertEquals("a ring that is not there cannot be lit", BuilderModel.Thing.ORBIT_5, model.thing());
	}

	@Test
	public void aRingsRadiusAndPlacesAreClampedAndEachRingKeepsItsOwnSize()
	{
		model.newDefinition("clamps");
		assertTrue(model.setRadius(0, 5));
		assertEquals("the smallest ring", BeamLayer.MIN_ORBIT_RADIUS, model.radius(0));
		assertTrue(model.setRadius(0, 9999));
		assertEquals("the widest ring", BeamLayer.MAX_ORBIT_RADIUS, model.radius(0));
		assertFalse("the same radius again", model.setRadius(0, 512));
		assertFalse("a size another ring uses is refused", model.setRadius(1, 9999));
		assertEquals(128, model.radius(1));
		assertTrue(model.setRadius(1, 300));
		assertEquals(300, model.radius(1));
		assertFalse(model.setRadius(7, 100));
		assertEquals("a step out from the widest stays put", 512, model.nextSize(0, 1));
		assertEquals("a step in goes to the next size nobody uses", 384, model.nextSize(0, -1));

		assertTrue(model.setPlaces(0, 0));
		assertEquals("at least one place", 1, model.places(0));
		assertEquals(1, model.slots(0).length);
		assertTrue(model.setPlaces(0, 999));
		assertEquals("at most sixty", 60, model.places(0));
		assertEquals(60, model.slots(0).length);
		assertFalse(model.setPlaces(0, 60));
		assertEquals(60, model.riderCapacity(0));
		assertTrue(model.setPlaces(1, 12));
		assertEquals(12, model.slots(1).length);
		assertFalse(model.setPlaces(9, 12));
	}

	@Test
	public void aRingsSizeIsWrittenOntoItsRidersAndSavedWithTheOrbit()
	{
		assumeBudgetEffects();
		model.newDefinition("sizes");
		assertTrue(model.setLane(1));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(FOUR));
		assertEquals(128, model.layer(1).orbitRadius);
		assertTrue(model.setRadius(1, 256));
		assertEquals("the riders follow their ring", 256, model.layer(1).orbitRadius);
		assertEquals(1, model.laneOf(1));
		assertTrue(model.addRing());
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(DRAGONS));
		assertEquals("a rider joins the lit ring", 2, model.laneOf(model.indexOfEffect(DRAGONS.name())));
		assertEquals(model.radius(2), model.layer(model.indexOfEffect(DRAGONS.name())).orbitRadius);

		final OrbitDefinition saved = model.orbitSnapshot();
		assertEquals(3, saved.rings.size());
		assertEquals(256, saved.ring(1).radius);
		assertEquals(256, saved.ring(1).riders.get(0).orbitRadius);
		assertEquals(model.radius(2), saved.ring(2).radius);
		assertEquals(DRAGONS.name(), saved.ring(2).riders.get(0).effect);
		assertTrue(saved.ring(0).riders.isEmpty());

		final BuilderModel reopened = new BuilderModel();
		reopened.load(model.beamSnapshot(), saved);
		assertEquals(3, reopened.ringCount());
		assertEquals(256, reopened.radius(1));
		assertEquals(2, reopened.laneOf(reopened.indexOfEffect(DRAGONS.name())));
		assertFalse("nothing changed since it was loaded", reopened.isOrbitDirty());
		assertTrue(model.removeRing(2));
		assertEquals("a ring's riders go with it", -1, model.indexOfEffect(DRAGONS.name()));
		assertEquals(2, model.orbitSnapshot().rings.size());
	}

	@Test
	public void theWholePoolOfSixtyIsSplitAnyWayAndRefusedPastIt()
	{
		assumeBudgetEffects();
		model.newDefinition("pool");
		assertTrue("twenty copies of the beam", model.setCount(0, 20));
		assertTrue(model.setPlaces(0, 60));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(FOUR));
		final int four = model.indexOfEffect(FOUR.name());
		assertTrue("forty riders on the first ring", model.setCount(four, 40));
		assertEquals("60 of 60 objects", model.budgetLabel());
		assertEquals(40, model.riderCount());
		assertEquals(0, model.poolRoom());

		assertFalse("one more rider would be the sixty-first object", model.canSetCount(four, 41));
		assertFalse(model.setCount(four, 41));
		assertEquals(40, model.layer(four).count);
		assertFalse("and one more beam", model.canSetCount(0, 21));
		assertFalse(model.setCount(0, 21));
		assertFalse("a new effect has no object left", model.canAddEffect(ONE));
		assertEquals(BuilderModel.Toggle.REFUSED_FULL, model.toggleEffect(ONE));
		assertFalse(model.canAddEffect(DRAGONS));
		assertEquals(BuilderModel.Toggle.REFUSED_FULL, model.toggleEffect(DRAGONS));
		assertFalse("a dot on an empty place is one more object too", model.setSlot(0, 59, StockEffect.OLMLET));
		assertEquals("nothing was cut to make room", 20, model.layer(0).count);
		assertTrue(model.lastMadeRoom().isEmpty());

		assertTrue("giving one back reopens the pool", model.setCount(four, 39));
		assertTrue(model.canAddEffect(ONE));
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(ONE));
		assertEquals("60 of 60 objects", model.budgetLabel());
		assertEquals("the newcomer took the one object left", 1, model.layer(model.indexOfEffect(ONE.name())).count);
		assertEquals("and nothing else was trimmed", 39, model.layer(four).count);
	}

	@Test
	public void aNewEffectTakesOnlyTheCopiesThePoolStillHas()
	{
		assumeBudgetEffects();
		model.newDefinition("nearly");
		assertTrue(model.setCount(0, 58));
		assertEquals("58 of 60 objects", model.budgetLabel());
		assertEquals(BuilderModel.Toggle.ADDED, model.toggleEffect(FOUR));
		assertEquals("a creature is seeded as four, but only two objects were left", 2, model.layer(1).count);
		assertEquals("60 of 60 objects", model.budgetLabel());
		assertEquals(58, model.layer(0).count);
		assertTrue("nobody else was cut", model.lastMadeRoom().isEmpty());
	}

	@Test
	public void anOldTwoLaneOrbitLoadsOntoTheBenchAsTwoRings()
	{
		final StockEffect olmlet = rider(StockEffect.OLMLET);
		final StockEffect rocky = rider(StockEffect.ROCKY);
		final String json = "{\"id\":\"old\",\"name\":\"Old\",\"custom\":true,"
			+ "\"inner\":{\"mode\":\"ON_PILE\",\"riders\":[{\"effect\":\"" + olmlet.name() + "\",\"count\":3,"
			+ "\"orbitRadius\":40,\"orbitSpeed\":8}],\"direction\":\"CLOCKWISE\",\"speed\":8},"
			+ "\"outer\":{\"mode\":\"AROUND\",\"riders\":[{\"effect\":\"" + rocky.name() + "\",\"count\":2,"
			+ "\"orbitRadius\":128,\"orbitSpeed\":-16}],\"direction\":\"COUNTERCLOCKWISE\",\"speed\":16}}";
		final OrbitDefinition old = new com.google.gson.Gson().fromJson(json, OrbitDefinition.class);
		model.load(BeamDefinition.newCustom("beam"), old);
		assertEquals(2, model.ringCount());
		assertEquals(40, model.radius(0));
		assertEquals(4, model.places(0));
		assertEquals(Direction.CLOCKWISE, model.direction(0));
		assertEquals(128, model.radius(1));
		assertEquals(8, model.places(1));
		assertEquals(Direction.COUNTERCLOCKWISE, model.direction(1));
		assertEquals(16, model.speed(1));
		assertEquals(0, model.laneOf(model.indexOfEffect(olmlet.name())));
		assertEquals(1, model.laneOf(model.indexOfEffect(rocky.name())));
		assertEquals(3, model.layer(model.indexOfEffect(olmlet.name())).count);
		assertFalse("loading is not an edit", model.isOrbitDirty());
		final OrbitDefinition again = model.orbitSnapshot();
		assertEquals(2, again.rings.size());
		assertNull(again.inner);
		assertNull(again.outer);
	}
}
