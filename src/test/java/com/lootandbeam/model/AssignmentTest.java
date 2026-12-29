package com.lootandbeam.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import com.google.gson.Gson;
import org.junit.Test;

/**
 * {@link Assignment}: an item points at TWO halves that change independently - a centre beam and an orbit -
 * and either may be missing. The three-argument constructor still means "beam only", an assignment is valid
 * while EITHER half names something (so an orbit-only item, which is what a pet assigned straight from the
 * catalogue becomes, survives the store's load), and the persisted shape of a beam-only assignment is exactly
 * what it was before orbits existed.
 */
public class AssignmentTest
{
	private static final Gson GSON = new Gson();
	private static final int DRAGON_BONES = 536;

	@Test
	public void theThreeArgumentConstructorIsABeamOnlyAssignment()
	{
		final Assignment a = new Assignment(DRAGON_BONES, "Dragon bones", "MODERN");

		assertEquals(DRAGON_BONES, a.itemId);
		assertEquals("Dragon bones", a.itemName);
		assertEquals("MODERN", a.beamId);
		assertNull("no orbit until one is picked", a.orbitId);
		assertTrue(a.hasBeam());
		assertFalse(a.hasOrbit());
		assertTrue(a.isValid());
	}

	@Test
	public void theFourArgumentConstructorHoldsBothHalves()
	{
		final Assignment a = new Assignment(DRAGON_BONES, "Dragon bones", "MODERN", "OLMLET");

		assertEquals("MODERN", a.beamId);
		assertEquals("OLMLET", a.orbitId);
		assertTrue(a.hasBeam());
		assertTrue(a.hasOrbit());
		assertTrue(a.isValid());
	}

	@Test
	public void anOrbitWithNoBeamIsAValidAssignment()
	{
		final Assignment a = new Assignment(DRAGON_BONES, "Dragon bones", null, "OLMLET");

		assertFalse(a.hasBeam());
		assertTrue(a.hasOrbit());
		assertTrue("riders round an empty tile is an effect like any other", a.isValid());
	}

	@Test
	public void anAssignmentWithNeitherHalfIsNotAnAssignment()
	{
		assertFalse(new Assignment(DRAGON_BONES, "Dragon bones", null, null).isValid());
		assertFalse("the empty string means the same as null", new Assignment(DRAGON_BONES, "Dragon bones", "", "").isValid());
		assertFalse(new Assignment().isValid());

		final Assignment beamOnlyEmpty = new Assignment(DRAGON_BONES, "Dragon bones", "");
		assertFalse(beamOnlyEmpty.hasBeam());
		assertFalse(beamOnlyEmpty.isValid());
	}

	@Test
	public void anEmptyIdOnOneHalfDoesNotHideTheOther()
	{
		assertTrue(new Assignment(DRAGON_BONES, "Dragon bones", "", "OLMLET").isValid());
		assertTrue(new Assignment(DRAGON_BONES, "Dragon bones", "MODERN", "").isValid());
	}

	@Test
	public void bothHalvesRoundTripThroughJson()
	{
		final Assignment a = new Assignment(DRAGON_BONES, "Dragon bones", "MODERN", "9f1c-orbit");

		final Assignment back = GSON.fromJson(GSON.toJson(a), Assignment.class);

		assertEquals(DRAGON_BONES, back.itemId);
		assertEquals("Dragon bones", back.itemName);
		assertEquals("MODERN", back.beamId);
		assertEquals("9f1c-orbit", back.orbitId);
		assertTrue(back.isValid());
	}

	@Test
	public void aBeamOnlyAssignmentIsWrittenInTheShapeItAlwaysHad()
	{
		final String json = GSON.toJson(new Assignment(DRAGON_BONES, "Dragon bones", "MODERN"));

		assertFalse("the new half is optional, not an explicit null: " + json, json.contains("orbitId"));

		final Assignment back = GSON.fromJson(json, Assignment.class);
		assertEquals("MODERN", back.beamId);
		assertNull(back.orbitId);
	}

	@Test
	public void aFileWrittenBeforeOrbitsExistedLoadsAsABeamOnlyAssignment()
	{
		final Assignment a = GSON.fromJson("{\"itemId\":536,\"itemName\":\"Dragon bones\",\"beamId\":\"MODERN\"}", Assignment.class);

		assertEquals(DRAGON_BONES, a.itemId);
		assertEquals("MODERN", a.beamId);
		assertNull(a.orbitId);
		assertTrue(a.isValid());
	}

	@Test
	public void anOrbitOnlyLineLoadsWithNoBeam()
	{
		final Assignment a = GSON.fromJson("{\"itemId\":536,\"itemName\":\"Dragon bones\",\"orbitId\":\"OLMLET\"}", Assignment.class);

		assertNull("what {beamId: OLMLET} migrates to", a.beamId);
		assertEquals("OLMLET", a.orbitId);
		assertTrue(a.isValid());
	}
}
