package com.lootandbeam.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.Test;

/**
 * {@link EffectDefaults}: a player default is an OVERLAY of two optional knobs - the knob it carries is
 * written onto the layer and the knob it does not carry leaves the layer's own value alone - it round-trips
 * through Gson with the absent knob simply missing from the file, and a name this build's catalogue has never
 * heard of is carried through untouched rather than dropped.
 */
public class EffectDefaultsTest
{
	private static final Gson GSON = new Gson();

	private static BeamLayer rider()
	{
		final BeamLayer l = new BeamLayer("OLMLET");
		l.scalePct = 25;
		l.heightOffset = 4;
		l.count = 3;
		l.orbitRadius = 40;
		l.orbitSpeed = 8;
		return l;
	}

	@Test
	public void anEntryWithOnlyASizeLeavesTheLiftAlone()
	{
		final BeamLayer l = rider();

		new EffectDefaults.Entry(40, null).apply(l);

		assertEquals("the size the default carries", 40, l.scalePct);
		assertEquals("the lift it does not carry is the layer's own", 4, l.heightOffset);
	}

	@Test
	public void anEntryWithOnlyALiftLeavesTheSizeAlone()
	{
		final BeamLayer l = rider();

		new EffectDefaults.Entry(null, 20).apply(l);

		assertEquals(25, l.scalePct);
		assertEquals(20, l.heightOffset);
	}

	@Test
	public void anEntryWithBothKnobsWritesBothAndTouchesNothingElse()
	{
		final BeamLayer l = rider();

		final BeamLayer returned = new EffectDefaults.Entry(40, 12).apply(l);

		assertSame("apply overlays in place and hands the layer back", l, returned);
		assertEquals(40, l.scalePct);
		assertEquals(12, l.heightOffset);
		assertEquals("a default is a size and a lift, never the copy count", 3, l.count);
		assertEquals("nor the orbit", 40, l.orbitRadius);
		assertEquals(8, l.orbitSpeed);
		assertEquals("OLMLET", l.effect);
	}

	@Test
	public void anEmptyEntryIsANoOp()
	{
		final EffectDefaults.Entry empty = new EffectDefaults.Entry();
		assertTrue(empty.isEmpty());

		final BeamLayer l = rider();
		empty.apply(l);

		assertEquals(25, l.scalePct);
		assertEquals(4, l.heightOffset);
	}

	@Test
	public void anEntryCarryingEitherKnobIsNotEmpty()
	{
		assertFalse(new EffectDefaults.Entry(40, null).isEmpty());
		assertFalse(new EffectDefaults.Entry(null, 4).isEmpty());
		assertFalse(new EffectDefaults.Entry(40, 4).isEmpty());
	}

	@Test
	public void useAsMyDefaultCapturesTheSizeAndTheLiftOfTheSelectedLayer()
	{
		final BeamLayer l = rider();
		l.scalePct = 40;
		l.heightOffset = 6;

		final EffectDefaults.Entry e = EffectDefaults.Entry.of(l);

		assertEquals(Integer.valueOf(40), e.scalePct);
		assertEquals(Integer.valueOf(6), e.heightOffset);
		assertEquals(e, new EffectDefaults.Entry(40, 6));
		assertEquals(e.hashCode(), new EffectDefaults.Entry(40, 6).hashCode());

		final EffectDefaults.Entry copy = e.copy();
		assertEquals(e, copy);
		assertNotSame(e, copy);
	}

	@Test
	public void aDefaultRoundTripsThroughJsonAndLeavesOutTheKnobItDoesNotCarry()
	{
		final Map<String, EffectDefaults.Entry> map = new LinkedHashMap<>();
		map.put("OLMLET", new EffectDefaults.Entry(40, 4));
		map.put("ROCKY", new EffectDefaults.Entry(35, null));
		map.put("BEAVER", new EffectDefaults.Entry(null, 12));

		final String json = GSON.toJson(map, EffectDefaults.mapType().getType());
		assertFalse("an absent knob is missing from the file, not written as a null: " + json, json.contains("null"));

		final Map<String, EffectDefaults.Entry> back = GSON.fromJson(json, EffectDefaults.mapType().getType());
		assertEquals(map, back);
		assertEquals(Integer.valueOf(35), back.get("ROCKY").scalePct);
		assertNull("a missing key reads back as no default for that knob", back.get("ROCKY").heightOffset);
		assertNull(back.get("BEAVER").scalePct);
		assertEquals(Integer.valueOf(12), back.get("BEAVER").heightOffset);
	}

	@Test
	public void aHandWrittenFileParsesAsABareObjectKeyedByCatalogueName()
	{
		final Map<String, EffectDefaults.Entry> m =
			GSON.fromJson("{\"OLMLET\":{\"scalePct\":40,\"heightOffset\":4},\"ROCKY\":{}}", EffectDefaults.mapType().getType());

		assertEquals(2, m.size());
		assertEquals(new EffectDefaults.Entry(40, 4), m.get("OLMLET"));
		assertTrue("an object with neither knob is an empty entry, not a null one", m.get("ROCKY").isEmpty());
	}

	@Test
	public void aNameThisCatalogueDoesNotKnowIsCarriedThroughUntouched()
	{
		final Map<String, EffectDefaults.Entry> map = new LinkedHashMap<>();
		map.put("PET_FROM_A_NEWER_BUILD", new EffectDefaults.Entry(45, -8));

		final Map<String, EffectDefaults.Entry> back =
			EffectDefaults.normalize(GSON.fromJson(GSON.toJson(map, EffectDefaults.mapType().getType()), EffectDefaults.mapType().getType()));

		assertEquals("names are opaque here: nothing is validated against the catalogue", map, back);

		final BeamLayer l = new BeamLayer("PET_FROM_A_NEWER_BUILD");
		EffectDefaults.apply(back, "PET_FROM_A_NEWER_BUILD", l);
		assertEquals(45, l.scalePct);
		assertEquals(-8, l.heightOffset);
	}

	@Test
	public void applyingByNameIsNullSafeAndLeavesALayerWithNoDefaultAlone()
	{
		final Map<String, EffectDefaults.Entry> map = new LinkedHashMap<>();
		map.put("OLMLET", new EffectDefaults.Entry(40, 12));

		final BeamLayer rocky = new BeamLayer("ROCKY");
		rocky.scalePct = 25;
		assertSame(rocky, EffectDefaults.apply(map, "ROCKY", rocky));
		assertEquals("no entry for that name: the catalogue seed stands", 25, rocky.scalePct);
		assertEquals(0, rocky.heightOffset);

		final BeamLayer olmlet = new BeamLayer("OLMLET");
		olmlet.scalePct = 25;
		EffectDefaults.apply(map, "OLMLET", olmlet);
		assertEquals(40, olmlet.scalePct);
		assertEquals(12, olmlet.heightOffset);

		final BeamLayer untouched = new BeamLayer("OLMLET");
		untouched.scalePct = 25;
		EffectDefaults.apply(null, "OLMLET", untouched);
		EffectDefaults.apply(map, null, untouched);
		EffectDefaults.apply(map, "", untouched);
		assertEquals("no map, no name, no overlay", 25, untouched.scalePct);
	}

	@Test
	public void normalizeDropsWhatCarriesNothingAndKeepsTheRestInOrder()
	{
		final Map<String, EffectDefaults.Entry> raw = new LinkedHashMap<>();
		raw.put("OLMLET", new EffectDefaults.Entry(40, 4));
		raw.put("ROCKY", new EffectDefaults.Entry());
		raw.put("BEAVER", null);
		raw.put("  ", new EffectDefaults.Entry(30, null));
		raw.put(null, new EffectDefaults.Entry(30, null));
		raw.put("TANGLEROOT", new EffectDefaults.Entry(null, 6));

		final Map<String, EffectDefaults.Entry> clean = EffectDefaults.normalize(raw);

		assertEquals(new ArrayList<>(clean.keySet()).toString(), 2, clean.size());
		assertEquals("[OLMLET, TANGLEROOT]", new ArrayList<>(clean.keySet()).toString());
		assertEquals(new EffectDefaults.Entry(40, 4), clean.get("OLMLET"));
		assertEquals(new EffectDefaults.Entry(null, 6), clean.get("TANGLEROOT"));
		assertEquals("the source map is not touched", 6, raw.size());
	}

	@Test
	public void normalizeOfNothingIsAnEmptyMutableMap()
	{
		final Map<String, EffectDefaults.Entry> m = EffectDefaults.normalize(null);

		assertTrue(m.isEmpty());
		m.put("OLMLET", new EffectDefaults.Entry(40, null));
		assertEquals(1, m.size());
	}

	@Test
	public void aValueOutOfRangeOnDiskIsClampedByTheLayersOwnRules()
	{
		final Map<String, EffectDefaults.Entry> raw = new LinkedHashMap<>();
		raw.put("HUGE", new EffectDefaults.Entry(999_999, 9999));
		raw.put("TINY", new EffectDefaults.Entry(0, -9999));
		raw.put("LIFT_ONLY", new EffectDefaults.Entry(null, 9999));

		final Map<String, EffectDefaults.Entry> clean = EffectDefaults.normalize(raw);

		final BeamLayer probe = new BeamLayer("X");
		probe.scalePct = 999_999;
		probe.heightOffset = 9999;
		probe.normalize();
		assertEquals("the same clamp BeamLayer.normalize applies", Integer.valueOf(probe.scalePct), clean.get("HUGE").scalePct);
		assertEquals(Integer.valueOf(BeamLayer.MAX_HEIGHT_OFFSET), clean.get("HUGE").heightOffset);
		assertEquals(Integer.valueOf(BeamLayer.MIN_HEIGHT_OFFSET), clean.get("TINY").heightOffset);
		assertTrue("a size of 0 clamps up rather than through", clean.get("TINY").scalePct > 0);
		assertNull("a knob the entry does not carry stays absent through the clamp", clean.get("LIFT_ONLY").scalePct);
		assertEquals(Integer.valueOf(BeamLayer.MAX_HEIGHT_OFFSET), clean.get("LIFT_ONLY").heightOffset);
	}
}
