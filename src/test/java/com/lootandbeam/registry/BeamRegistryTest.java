package com.lootandbeam.registry;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import com.lootandbeam.catalog.StockEffect;
import com.lootandbeam.model.BeamDefinition;
import com.lootandbeam.model.BeamLayer;
import com.lootandbeam.model.EffectDefaults;
import com.lootandbeam.model.EffectKind;
import com.lootandbeam.model.OrbitDefinition;
import com.lootandbeam.store.BeamStore;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;

/**
 * {@link BeamRegistry}: the two libraries are looked up separately and COMPOSED into the one flat definition
 * the renderer takes (centre pieces, then inner riders, then outer riders), stock names resolve to fresh
 * catalogue definitions seeded with the player's own defaults, custom ids go to the store, and the
 * hidden-unverified rule holds for every catalogue constant.
 *
 * <p>The catalogue is iterated rather than named wherever it can be, so flipping a verified flag in Phase 3
 * never breaks a test; the two effects the composition cases build on are simply the first verified centre
 * piece and the first verified rider.
 */
public class BeamRegistryTest
{
	private final Map<String, BeamDefinition> beams = new LinkedHashMap<>();
	private final Map<String, OrbitDefinition> orbits = new LinkedHashMap<>();
	private final Map<String, EffectDefaults.Entry> defaults = new HashMap<>();
	private final BeamRegistry registry = new BeamRegistry(beams::get, () -> new ArrayList<>(beams.values()),
		orbits::get, () -> new ArrayList<>(orbits.values()), defaults::get);

	private StockEffect centre;
	private StockEffect rider;

	@Before
	public void pickTwoVerifiedEffects()
	{
		for (StockEffect e : StockEffect.verifiedOnly())
		{
			if (centre == null && !e.isRiderEffect())
			{
				centre = e;
			}
			if (rider == null && e.isRiderEffect())
			{
				rider = e;
			}
		}
		Assume.assumeTrue("the catalogue must ship a verified centre piece", centre != null);
		Assume.assumeTrue("the catalogue must ship a verified rider", rider != null);
	}

	// ---------------------------------------------------------------- fixtures

	private BeamDefinition customBeam(String name, int centreLayers)
	{
		final BeamDefinition d = BeamDefinition.newCustom(name);
		for (int i = 0; i < centreLayers; i++)
		{
			d.layers.add(new BeamLayer(centre.name()));
		}
		d.normalize();
		beams.put(d.id, d);
		return d;
	}

	/**
	 * A saved orbit of {@code innerRiders} layers on the pile and {@code outerRiders} around it. Each layer
	 * names a DIFFERENT effect: a lane's slot map holds names, so one lane carries one layer per effect and a
	 * second of the same one would be merged into the first as it normalized (contract J1). Only the first is
	 * the catalogue's rider - the rest are names this build does not know, which a custom definition may hold
	 * and the registry passes through untouched.
	 */
	private OrbitDefinition customOrbit(String name, int innerRiders, int outerRiders)
	{
		final OrbitDefinition o = OrbitDefinition.newCustom(name);
		for (int i = 0; i < innerRiders; i++)
		{
			o.ring(0).riders.add(new BeamLayer(i == 0 ? rider.name() : rider.name() + "_IN" + i));
		}
		for (int i = 0; i < outerRiders; i++)
		{
			o.ring(1).riders.add(new BeamLayer(i == 0 ? rider.name() : rider.name() + "_OUT" + i));
		}
		o.normalize();
		orbits.put(o.id, o);
		return o;
	}

	private static List<String> effectsOf(BeamDefinition d)
	{
		final List<String> out = new ArrayList<>();
		for (BeamLayer l : d.layers)
		{
			out.add(l.effect);
		}
		return out;
	}

	// ---------------------------------------------------------------- the four compose cases

	@Test
	public void aBeamAndAnOrbitComposeIntoOneFlatDefinition()
	{
		final BeamDefinition beam = customBeam("Gold", 2);
		final OrbitDefinition orbit = customOrbit("Trio", 1, 1);

		final BeamDefinition d = registry.resolve(beam.id, orbit.id);
		assertNotNull(d);
		assertEquals(4, d.layers.size());
		assertEquals(beam.id + BeamRegistry.ID_SEPARATOR + orbit.id, d.id);
		assertEquals("Gold + Trio", d.name);
		assertTrue("a composition of saved halves is the player's own", d.custom);
	}

	@Test
	public void aBeamWithNoOrbitComposesToItsCentrePiecesAlone()
	{
		final BeamDefinition beam = customBeam("Gold", 2);

		final BeamDefinition d = registry.resolve(beam.id, null);
		assertNotNull(d);
		assertEquals(2, d.layers.size());
		assertEquals("Gold", d.name);
		assertEquals(beam.id + BeamRegistry.ID_SEPARATOR, d.id);
		for (BeamLayer l : d.layers)
		{
			assertEquals(centre.name(), l.effect);
		}
		assertEquals("the one-id form is the same call", 2, registry.resolve(beam.id).layers.size());
	}

	@Test
	public void anOrbitWithNoBeamComposesToItsRidersAlone()
	{
		final OrbitDefinition orbit = customOrbit("Trio", 1, 1);

		final BeamDefinition d = registry.resolve(null, orbit.id);
		assertNotNull(d);
		assertEquals(2, d.layers.size());
		assertEquals("Trio", d.name);
		assertEquals(BeamRegistry.ID_SEPARATOR + orbit.id, d.id);
		assertEquals(40, d.layers.get(0).orbitRadius);
		assertEquals(128, d.layers.get(1).orbitRadius);
	}

	@Test
	public void neitherHalfResolvingIsNoEffectAtAll()
	{
		assertNull(registry.resolve(null, null));
		assertNull(registry.resolve("", ""));
		assertNull(registry.resolve("no-such-beam", "no-such-orbit"));
		assertNull(registry.resolve(null));
		assertNull(registry.resolve("no-such-beam"));
		assertNull(registry.displayName("no-such-beam"));
		assertNull(registry.displayName("no-such-beam", "no-such-orbit"));
		assertNull(registry.orbitName("no-such-orbit"));
	}

	/** A half that no longer resolves - deleted, or an unverified stock name - is simply absent from the pairing. */
	@Test
	public void aHalfThatDoesNotResolveLeavesTheOtherHalfDrawing()
	{
		final BeamDefinition beam = customBeam("Gold", 1);
		final OrbitDefinition orbit = customOrbit("Trio", 2, 0);

		final BeamDefinition beamOnly = registry.resolve(beam.id, "deleted-orbit");
		assertNotNull(beamOnly);
		assertEquals(1, beamOnly.layers.size());
		assertEquals("Gold", beamOnly.name);

		final BeamDefinition orbitOnly = registry.resolve("deleted-beam", orbit.id);
		assertNotNull(orbitOnly);
		assertEquals(2, orbitOnly.layers.size());
		assertEquals("Trio", orbitOnly.name);
	}

	// ---------------------------------------------------------------- order, partition, no truncation

	@Test
	public void centrePiecesComeFirstThenInnerRidersThenOuterRiders()
	{
		final BeamDefinition beam = customBeam("Gold", 2);
		final OrbitDefinition orbit = customOrbit("Trio", 2, 3);

		final BeamDefinition d = registry.resolve(beam.id, orbit.id);
		assertNotNull(d);
		assertEquals(7, d.layers.size());
		for (int i = 0; i < 2; i++)
		{
			assertEquals("centre piece " + i, 0, d.layers.get(i).orbitRadius);
		}
		for (int i = 2; i < 4; i++)
		{
			assertEquals("ring 1 rider " + i, 40, d.layers.get(i).orbitRadius);
		}
		for (int i = 4; i < 7; i++)
		{
			assertEquals("ring 2 rider " + i, 128, d.layers.get(i).orbitRadius);
		}
	}

	/**
	 * The beam half contributes only its CENTRE pieces. A legacy flat preset the store has not split yet still
	 * holds riders; the orbit half is the one that draws riders, so the beam's are left out rather than drawn
	 * twice.
	 */
	@Test
	public void aLegacyFlatBeamContributesOnlyItsNonRiderLayers()
	{
		final BeamDefinition legacy = BeamDefinition.newCustom("Ring test");
		legacy.layers.add(new BeamLayer(centre.name()));
		final BeamLayer stray = new BeamLayer(rider.name());
		stray.orbitRadius = 40;
		legacy.layers.add(stray);
		legacy.layers.add(new BeamLayer(centre.name()));
		legacy.normalize();
		beams.put(legacy.id, legacy);
		final OrbitDefinition orbit = customOrbit("Trio", 1, 0);

		final BeamDefinition d = registry.resolve(legacy.id, orbit.id);
		assertNotNull(d);
		assertEquals(3, d.layers.size());
		assertEquals(centre.name(), d.layers.get(0).effect);
		assertEquals(centre.name(), d.layers.get(1).effect);
		assertEquals(rider.name(), d.layers.get(2).effect);
		assertEquals("the orbit's rider, not the beam's", 40, d.layers.get(2).orbitRadius);
		assertEquals("the stored beam is untouched", 3, legacy.layers.size());
	}

	@Test
	public void aFullBeamAndAFullOrbitAreNeverTruncated()
	{
		final BeamDefinition beam = customBeam("Full", BeamDefinition.MAX_CENTRE_LAYERS);
		final OrbitDefinition orbit = customOrbit("Full",
			4, 8);

		final BeamDefinition d = registry.resolve(beam.id, orbit.id);
		assertNotNull(d);
		assertEquals(BeamDefinition.MAX_CENTRE_LAYERS, beam.layers.size());
		assertEquals(4, orbit.ring(0).riders.size());
		assertEquals(8, orbit.ring(1).riders.size());
		assertEquals("10 centre pieces + 4 + 8 rider layers all reach the renderer",
			BeamDefinition.MAX_CENTRE_LAYERS + 4 + 8, d.layers.size());
	}

	// ---------------------------------------------------------------- the compatibility rule

	/**
	 * {@code {beamId: "OLMLET"}} is how a save file written before orbits existed spells "a trio of olmlets
	 * round an empty tile". A rider-kind stock name in the beam half with no orbit half is read as the ORBIT
	 * half, on both the one-id and the two-id call, so an un-migrated assignment draws what it always drew.
	 */
	@Test
	public void aRiderStockNameInTheBeamHalfResolvesAsThatStockOrbit()
	{
		final OrbitDefinition stock = rider.stockOrbit();
		for (BeamDefinition d : new BeamDefinition[]{registry.resolve(rider.name()), registry.resolve(rider.name(), null)})
		{
			assertNotNull(d);
			assertEquals(stock.ring(0).riders.size(), d.layers.size());
			assertEquals(rider.name(), d.layers.get(0).effect);
			assertEquals(rider.getDisplayName(), d.name);
			assertEquals("the beam half is empty: this is an orbit", BeamRegistry.ID_SEPARATOR + rider.name(), d.id);
			assertEquals(stock.ring(0).riders.get(0), d.layers.get(0));
			assertEquals(40, d.layers.get(0).orbitRadius);
			assertEquals(StockEffect.STOCK_ORBIT_SPEED, d.layers.get(0).orbitSpeed);
			if (rider.getKind() == EffectKind.CREATURE)
			{
				assertEquals("a stock creature orbit is a trio", StockEffect.CREATURE_COPIES, d.layers.get(0).count);
			}
		}
		assertEquals(rider.getDisplayName(), registry.displayName(rider.name()));
	}

	/** With an orbit half present there is nothing to disambiguate: the orbit is the riders, and it alone. */
	@Test
	public void aRiderStockNameBesideAnOrbitContributesNothing()
	{
		final OrbitDefinition orbit = customOrbit("Trio", 2, 0);

		final BeamDefinition d = registry.resolve(rider.name(), orbit.id);
		assertNotNull(d);
		assertEquals(2, d.layers.size());
		assertEquals("Trio", d.name);
	}

	@Test
	public void centreStockNamesStillResolveAsTheirCatalogueBeams()
	{
		int checked = 0;
		for (StockEffect e : StockEffect.verifiedOnly())
		{
			if (e.isRiderEffect())
			{
				continue;
			}
			final BeamDefinition d = registry.resolve(e.name());
			assertNotNull(e.name() + " must resolve", d);
			assertEquals(e.name() + BeamRegistry.ID_SEPARATOR, d.id);
			assertEquals(e.getDisplayName(), d.name);
			assertFalse(d.custom);
			assertEquals(1, d.layers.size());
			assertEquals(e.name() + " resolves to its default layer", e.defaultLayer(), d.layers.get(0));
			assertEquals(e.getDisplayName(), registry.displayName(e.name()));
			checked++;
		}
		assertTrue("the catalogue must ship at least one verified centre piece", checked > 0);
	}

	@Test
	public void unverifiedStockNamesNeverResolve()
	{
		int checked = 0;
		for (StockEffect e : StockEffect.values())
		{
			if (e.isVerified())
			{
				continue;
			}
			assertNull(e.name() + " is unverified and must not resolve", registry.resolve(e.name()));
			assertNull(registry.resolveBeam(e.name()));
			assertNull(registry.resolveOrbit(e.name()));
			assertNull(registry.displayName(e.name()));
			assertNull(registry.orbitName(e.name()));
			checked++;
		}
		Assume.assumeTrue("the catalogue currently ships unverified entries", checked > 0);
	}

	/**
	 * The two halves of the catalogue, each a single null check: a stock centre piece has nothing to ride and is
	 * never an orbit, and a stock rider has no centre piece and is never a beam (what the old one-id path makes
	 * of a rider name is {@link BeamRegistry#resolve(String, String)}'s compatibility rule, tested above).
	 */
	@Test
	public void aStockEffectIsEitherABeamOrAnOrbitNeverBoth()
	{
		assertNull(registry.resolveOrbit(centre.name()));
		assertNull(registry.orbitName(centre.name()));
		assertNotNull(registry.resolveBeam(centre.name()));

		assertNull(registry.resolveBeam(rider.name()));
		assertNotNull(registry.resolveOrbit(rider.name()));
		assertEquals(rider.getDisplayName(), registry.orbitName(rider.name()));
	}

	// ---------------------------------------------------------------- the seed and the player's defaults

	@Test
	public void seedIsTheCatalogueLayerUntilTheStoredDefaultOverridesIt()
	{
		assertEquals("no default stored: the catalogue seed", rider.defaultLayer(), registry.seed(rider));
		assertNull(registry.seed(null));

		defaults.put(rider.name(), new EffectDefaults.Entry(40, 9));
		final BeamLayer mine = registry.seed(rider);
		assertEquals(40, mine.scalePct);
		assertEquals(9, mine.heightOffset);
		assertEquals("everything else stays the catalogue's", rider.defaultLayer().count, mine.count);

		defaults.put(rider.name(), new EffectDefaults.Entry(60, null));
		final BeamLayer sizeOnly = registry.seed(rider);
		assertEquals(60, sizeOnly.scalePct);
		assertEquals("a size-only default leaves the lift alone",
			rider.defaultLayer().heightOffset, sizeOnly.heightOffset);
	}

	@Test
	public void theStoredDefaultReachesEveryStockDefinitionTheRegistryBuilds()
	{
		defaults.put(rider.name(), new EffectDefaults.Entry(40, null));

		final OrbitDefinition stock = registry.resolveOrbit(rider.name());
		assertNotNull(stock);
		assertEquals(40, stock.ring(0).riders.get(0).scalePct);
		assertEquals(40, registry.resolve(rider.name()).layers.get(0).scalePct);

		defaults.put(centre.name(), new EffectDefaults.Entry(70, null));
		assertEquals(70, registry.resolve(centre.name()).layers.get(0).scalePct);
	}

	/** A default is a seed, not a rule: an orbit the player has already SAVED keeps its own numbers. */
	@Test
	public void aSavedOrbitKeepsItsOwnSizesWhateverTheDefaultSays()
	{
		final OrbitDefinition saved = customOrbit("Trio", 1, 0);
		saved.ring(0).riders.get(0).scalePct = 25;
		defaults.put(rider.name(), new EffectDefaults.Entry(40, null));

		assertEquals(25, registry.resolve(null, saved.id).layers.get(0).scalePct);
		assertEquals(25, registry.resolveOrbit(saved.id).ring(0).riders.get(0).scalePct);
	}

	@Test
	public void aRegistryWithNoStoreStillAnswersEveryLookup()
	{
		final BeamRegistry bare = new BeamRegistry(id -> null, () -> null);
		assertNull(bare.resolveOrbit("some-custom-id"));
		assertNull(bare.resolve("some-custom-id"));
		assertEquals("no store means no stored defaults", rider.defaultLayer(), bare.seed(rider));

		final BeamRegistry nulls = new BeamRegistry(null, null, null, null, null);
		assertNull(nulls.resolve("some-custom-id"));
		assertEquals(rider.defaultLayer(), nulls.seed(rider));
	}

	// ---------------------------------------------------------------- the store behind it

	@Test
	public void customDefinitionsResolveThroughTheStoreAndAreNeverMutated()
	{
		final BeamDefinition mine = customBeam("Mine", 1);
		final OrbitDefinition myOrbit = customOrbit("My orbit", 1, 0);

		assertSame("the half is the library's own object, for the editing flows", mine, registry.resolveBeam(mine.id));
		assertSame(myOrbit, registry.resolveOrbit(myOrbit.id));
		assertEquals("Mine", registry.displayName(mine.id));
		assertEquals("My orbit", registry.orbitName(myOrbit.id));
		assertEquals("Mine + My orbit", registry.displayName(mine.id, myOrbit.id));

		final BeamDefinition composed = registry.resolve(mine.id, myOrbit.id);
		assertNotSame(composed, registry.resolve(mine.id, myOrbit.id));
		assertNotSame("the renderer never holds a layer the store holds", mine.layers.get(0), composed.layers.get(0));
		composed.layers.get(0).scalePct = 999;
		composed.layers.get(1).scalePct = 999;
		assertNotEquals(999, mine.layers.get(0).scalePct);
		assertNotEquals(999, myOrbit.ring(0).riders.get(0).scalePct);
	}

	/**
	 * The stock-id gate does not reach into a custom definition's layers: the builder must still be able to load
	 * and keep such a layer, so the layer gate lives at the render boundary (BuilderModel.previewCopy for the
	 * panel, the plugin's EffectResolver binding for ItemSpawned), not here. This pins that contract.
	 */
	@Test
	public void customDefinitionsResolveVerbatimEvenWithAnUnverifiedLayer()
	{
		StockEffect unverified = null;
		for (StockEffect e : StockEffect.values())
		{
			if (!e.isVerified() && !e.isRiderEffect())
			{
				unverified = e;
				break;
			}
		}
		Assume.assumeTrue("the catalogue currently ships unverified centre pieces", unverified != null);
		final BeamDefinition risky = BeamDefinition.newCustom("Risky");
		risky.layers.add(new BeamLayer(unverified.name()));
		beams.put(risky.id, risky);

		assertSame(risky, registry.resolveBeam(risky.id));
		assertEquals("Risky", registry.displayName(risky.id));
		assertEquals(unverified.name(), registry.resolve(risky.id).layers.get(0).effect);
		assertTrue("the registry never mutates a stored beam", risky.layers.get(0).enabled);
	}

	@Test
	public void ofWiresEveryLookupToTheStore()
	{
		final BeamStore store = mock(BeamStore.class);
		final BeamDefinition beam = BeamDefinition.newCustom("Gold");
		beam.layers.add(new BeamLayer(centre.name()));
		final OrbitDefinition orbit = OrbitDefinition.newCustom("Trio");
		orbit.ring(0).riders.add(new BeamLayer(rider.name()));
		orbit.normalize();
		when(store.getCustomBeam(beam.id)).thenReturn(beam);
		when(store.getCustomOrbit(orbit.id)).thenReturn(orbit);
		when(store.effectDefault(rider.name())).thenReturn(new EffectDefaults.Entry(40, null));

		final BeamRegistry r = BeamRegistry.of(store);
		assertSame(beam, r.resolveBeam(beam.id));
		assertSame(orbit, r.resolveOrbit(orbit.id));
		assertEquals("the store's defaults seed every stock definition", 40, r.seed(rider).scalePct);
		assertEquals(40, r.resolveOrbit(rider.name()).ring(0).riders.get(0).scalePct);

		final BeamDefinition composed = r.resolve(beam.id, orbit.id);
		assertNotNull(composed);
		assertEquals(2, composed.layers.size());
		assertEquals("Gold + Trio", composed.name);
		assertEquals(Arrays.asList(centre.name(), rider.name()), effectsOf(composed));
	}
}
