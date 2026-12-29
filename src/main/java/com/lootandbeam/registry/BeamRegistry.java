package com.lootandbeam.registry;

import com.lootandbeam.catalog.StockEffect;
import com.lootandbeam.model.BeamDefinition;
import com.lootandbeam.model.BeamLayer;
import com.lootandbeam.model.EffectDefaults;
import com.lootandbeam.model.OrbitDefinition;
import com.lootandbeam.store.BeamStore;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;
import javax.annotation.Nullable;

/**
 * The one place the two halves of a drop's effect are looked up and put together. An item points at a BEAM (the
 * centre pieces) and at an ORBIT (the riders that circle them), each id naming either a {@link StockEffect}
 * constant or a saved custom definition, and each changeable without the other. What the renderer takes is one
 * FLAT {@link BeamDefinition}, so {@link #resolve(String, String)} composes: the beam's centre pieces, then the
 * orbit's inner riders (on the pile), then its outer ones (around it) — the registration order
 * {@code ObjectBudget.plan} and {@code ActiveBeam} already walk, so neither of them knows the halves apart.
 *
 * <p>THREE RULES LIVE HERE.
 *
 * <p><b>1. The unverified gate, on stock ids only.</b> A stock name resolves to a fresh definition built from the
 * catalogue; anything else is looked up in the store. UNVERIFIED stock effects are invisible to users: they never
 * resolve, so an assignment or an import that names one degrades to "no beam" / "no orbit" instead of rendering
 * an unproven (model, animation) pairing — the catalogue's own rule, applied at the one choke point every picker
 * and the spawn path go through. That gate does NOT reach into a custom definition's layers: a custom beam or
 * orbit is returned exactly as stored, even when one of its layers names an unverified or unknown effect (a file
 * written by a newer version, an Import paste), because the builder must be able to show and keep such a layer.
 * The layer-level gate sits at the render boundary instead — {@code BuilderModel.previewCopy} (through
 * {@code PreviewService}) for the panel's live preview, and the plugin's {@code EffectResolver} binding for
 * ItemSpawned, which must answer null for an effect that is not {@link StockEffect#isVerified()} so the engine
 * skips that layer.
 *
 * <p><b>2. The partition.</b> A beam contributes only its NON-rider layers ({@link StockEffect#isRiderLayer}) and
 * an orbit only its riders, so a flat preset saved before orbits existed — which the store loads exactly as it
 * stands — never draws its riders twice when an orbit is assigned beside it.
 *
 * <p><b>3. The seed.</b> Everything built FROM THE CATALOGUE goes through {@link #seed(StockEffect)}: the
 * effect's {@link StockEffect#defaultLayer()} with the player's own stored default for that effect
 * ({@link EffectDefaults}) laid over it. So "Olmlets are 40% for me" reaches the next one clicked onto the bench
 * ({@code BuilderModel.seedLayer} takes {@code seed} as its supplier), the stock cards in the pickers, and the
 * drop itself when an item is assigned a stock orbit. A default is a SEED, not a rule: a beam or orbit the
 * player has already SAVED keeps its own numbers and is never touched here.
 *
 * <p>Plain Java, no Swing, safe from any thread: the store's maps are concurrent and the catalogue is immutable.
 * Built with {@link #of(BeamStore)} in the plugin; the lookup-function constructors exist so the rules can be
 * unit-tested without a store on disk.
 */
public final class BeamRegistry {
	/**
	 * What joins the two halves in a composed definition's {@link BeamDefinition#id} — {@code "MODERN+OLMLET"},
	 * with an empty side for a half that is absent ({@code "MODERN+"}, {@code "+OLMLET"}). It is a debugging
	 * key, not a lookup key: nothing resolves a composed id back, and {@code BeamManager} compares definitions
	 * by their layers.
	 */
	public static final String ID_SEPARATOR = "+";
	/** What joins the two halves in a composed definition's name — "Modern beam + Olmlet trio". */
	public static final String NAME_SEPARATOR = " + ";

	private final Function<String, BeamDefinition> customById;
	private final Supplier<List<BeamDefinition>> customList;
	private final Function<String, OrbitDefinition> customOrbitById;
	private final Supplier<List<OrbitDefinition>> customOrbitList;
	private final Function<String, EffectDefaults.Entry> effectDefaults;

	/**
	 * A registry with beams only — no orbit library and no stored defaults. Kept for callers that predate
	 * orbits (and for tests that only exercise the beam half); everything an orbit id is asked for answers
	 * "nothing", and {@link #seed(StockEffect)} is the bare catalogue seed.
	 */
	public BeamRegistry(Function<String, BeamDefinition> customById, Supplier<List<BeamDefinition>> customList) {
		this(customById, customList, null, null, null);
	}

	/**
	 * @param customById      a saved beam by its id, or null for an unknown one
	 * @param customList      every saved beam, in the order the pickers show them (the store sorts by name)
	 * @param customOrbitById a saved orbit by its id, or null for an unknown one
	 * @param customOrbitList every saved orbit, in picker order
	 * @param effectDefaults  the player's stored default for a catalogue name, or null when there is none
	 */
	public BeamRegistry(Function<String, BeamDefinition> customById, Supplier<List<BeamDefinition>> customList,
		@Nullable Function<String, OrbitDefinition> customOrbitById,
		@Nullable Supplier<List<OrbitDefinition>> customOrbitList,
		@Nullable Function<String, EffectDefaults.Entry> effectDefaults) {
		this.customById = customById == null ? id -> null : customById;
		this.customList = customList == null ? ArrayList::new : customList;
		this.customOrbitById = customOrbitById == null ? id -> null : customOrbitById;
		this.customOrbitList = customOrbitList == null ? ArrayList::new : customOrbitList;
		this.effectDefaults = effectDefaults == null ? name -> null : effectDefaults;
	}

	/** The registry the plugin runs on: both libraries and the player's defaults, read live from the store. */
	public static BeamRegistry of(BeamStore store) {
		return new BeamRegistry(store::getCustomBeam, store::customBeams,
			store::getCustomOrbit, store::customOrbits, store::effectDefault);
	}

	// ---------------------------------------------------------------- resolving

	/**
	 * What an item assigned {@code beamId} and {@code orbitId} draws: ONE flat definition holding the beam's
	 * centre pieces, then the orbit's inner riders, then its outer ones — copies throughout, so the renderer
	 * never holds a layer the store also holds. Nothing is truncated: a full beam and a full orbit compose to
	 * {@link BeamDefinition#MAX_LAYERS} layers and it is {@code ObjectBudget.plan} that decides which of them
	 * the tile actually draws.
	 *
	 * <p>Each half is resolved on its own ({@link #resolveBeam}, {@link #resolveOrbit}) and a half that does not
	 * resolve — null, empty, unknown, deleted, or an unverified stock name — is simply absent; the other half is
	 * still drawn. Only when NEITHER half resolves is the answer null ("this item has no effect").
	 *
	 * <p>ONE COMPATIBILITY RULE. A RIDER-KIND STOCK NAME IS NEVER A CENTRE BEAM. An assignment written before
	 * orbits existed spells a stock pet as {@code {beamId: "OLMLET"}}, so such a name in the BEAM half with no
	 * orbit half is read as the ORBIT half — the ring of pets the player has always seen. Nothing re-points such an
	 * assignment as it loads, so this rule is the ONLY thing that reads a rider-kind stock name in the beam half,
	 * whether it was written by an older version or pasted in from an old export. With an orbit half present
	 * there is nothing to disambiguate: the assigned orbit is the riders, and the stock pet in the beam half
	 * contributes nothing at all.
	 *
	 * @return the composed definition, or null when neither half resolves
	 */
	@Nullable public BeamDefinition resolve(@Nullable String beamId, @Nullable String orbitId) {
		String beamHalf = beamId;
		String orbitHalf = orbitId;
		if (isBlank(orbitHalf) && isRiderStock(beamHalf)) {
			orbitHalf = beamHalf;
			beamHalf = null;
		}
		BeamDefinition beam = resolveBeam(beamHalf);
		OrbitDefinition orbit = resolveOrbit(orbitHalf);
		if (beam == null && orbit == null) {
			return null;
		}

		BeamDefinition out = new BeamDefinition();
		out.id = (beam == null ? "" : nullToEmpty(beam.id)) + ID_SEPARATOR
			+ (orbit == null ? "" : nullToEmpty(orbit.id));
		out.name = composedName(beam, orbit);
		out.custom = (beam != null && beam.custom) || (orbit != null && orbit.custom);
		if (beam != null && beam.layers != null) {
			for (BeamLayer l : beam.layers) {
				// Riders belong to the orbit half. A preset written before orbits existed holds both, and
				// nothing splits it any more: it is stored as it was saved, so this is the one place its
				// riders are kept out of the centre half - and then the assigned orbit is the one that
				// draws riders, never the beam beside it.
				if (l != null && !StockEffect.isRiderLayer(l)) {
					out.layers.add(l.copy());
				}
			}
		}
		if (orbit != null) {
			for (BeamLayer r : orbit.allRiders()) {
				if (r != null) {
					out.layers.add(r.copy());
				}
			}
		}
		return out;
	}

	/**
	 * The one-id form: {@code resolve(beamId, null)}. A rider-kind stock name here is that effect's stock ORBIT
	 * (the compatibility rule in {@link #resolve(String, String)}), so the pre-orbit spelling of "a trio of
	 * olmlets round an empty tile" still draws exactly that.
	 *
	 * @return a composed definition, or null for null / empty / unknown ids and for unverified stock names
	 */
	@Nullable public BeamDefinition resolve(@Nullable String beamId) {
		return resolve(beamId, null);
	}

	/**
	 * The BEAM half on its own, as its library holds it: a fresh catalogue beam for a verified stock name
	 * (seeded with the player's defaults, {@link #seed}), or the SAVED object itself for a custom id — the
	 * store is the one truth for editing flows, and {@link #resolve(String, String)} copies before the renderer
	 * ever sees a layer.
	 *
	 * <p>No composition and no compatibility rule here: a RIDER-kind stock name has no centre piece to be a beam
	 * of and answers null, so "does this id name a beam?" is one null check. What the old one-id path makes of
	 * such a name is {@link #resolve(String, String)}'s business.
	 *
	 * @return the beam, or null for null / empty / unknown ids, for unverified stock names and for stock riders
	 */
	@Nullable public BeamDefinition resolveBeam(@Nullable String beamId) {
		if (isBlank(beamId)) {
			return null;
		}
		StockEffect stock = StockEffect.byName(beamId);
		if (stock != null) {
			return stock.isVerified() && !stock.isRiderEffect() ? stockBeamSeeded(stock) : null;
		}
		return customById.apply(beamId);
	}

	/**
	 * The ORBIT half on its own, as its library holds it: a fresh {@link StockEffect#stockOrbit()} for a
	 * verified RIDER stock name (seeded with the player's defaults, {@link #seed}), or the SAVED object itself
	 * for a custom id.
	 *
	 * <p>A stock name that is not a rider — a beam, a spell effect, a centre-only pet — has nothing to ride and
	 * answers null rather than an empty orbit, so "does this id name an orbit?" is one null check.
	 *
	 * @return the orbit, or null for null / empty / unknown ids, for unverified stock names and for stock
	 *         centre pieces
	 */
	@Nullable public OrbitDefinition resolveOrbit(@Nullable String orbitId) {
		if (isBlank(orbitId)) {
			return null;
		}
		StockEffect stock = StockEffect.byName(orbitId);
		if (stock != null) {
			return stock.isVerified() && stock.isRiderEffect() ? stockOrbitSeeded(stock) : null;
		}
		return customOrbitById.apply(orbitId);
	}

	/**
	 * The layer a catalogue effect JOINS A BEAM AS: {@link StockEffect#defaultLayer()} with the player's stored
	 * default for that effect laid over it ({@link EffectDefaults.Entry#apply}) and clamped again. This is the
	 * whole of "your own default size and lift" — {@code BuilderModel} seeds every new layer through it (as an
	 * injected {@code Function<StockEffect, BeamLayer>}), and every stock beam and orbit this registry builds is
	 * seeded the same way, so the bench, the picker cards and the drop agree.
	 *
	 * @return a new layer, already normalized; null only for a null effect
	 */
	@Nullable public BeamLayer seed(@Nullable StockEffect effect) {
		return effect == null ? null : applyDefaults(effect.defaultLayer());
	}

	/** The display name of what {@link #resolve(String)} answers, or null when it does not resolve. */
	@Nullable public String displayName(@Nullable String beamId) {
		BeamDefinition d = resolve(beamId);
		return d == null ? null : d.name;
	}

	/**
	 * The display name of the pairing — "Modern beam + Olmlet trio", or the ONE name when the other half is
	 * absent. What a drop-row badge and an Assignments row read.
	 *
	 * @return the name, or null when neither half resolves
	 */
	@Nullable public String displayName(@Nullable String beamId, @Nullable String orbitId) {
		BeamDefinition d = resolve(beamId, orbitId);
		return d == null ? null : d.name;
	}

	/** The display name of an orbit half on its own, or null when it does not resolve. */
	@Nullable public String orbitName(@Nullable String orbitId) {
		OrbitDefinition o = resolveOrbit(orbitId);
		return o == null ? null : o.name;
	}

	// ---------------------------------------------------------------- internals

	/** The catalogue's beam for an effect, with the player's defaults laid over every layer of it. */
	private BeamDefinition stockBeamSeeded(StockEffect effect) {
		BeamDefinition d = effect.stockBeam();
		for (BeamLayer l : d.layers) {
			applyDefaults(l);
		}
		return d;
	}

	/** The catalogue's orbit for an effect, with the player's defaults laid over every rider of it. */
	private OrbitDefinition stockOrbitSeeded(StockEffect effect) {
		OrbitDefinition o = effect.stockOrbit();
		for (BeamLayer r : o.allRiders()) {
			applyDefaults(r);
		}
		return o;
	}

	/**
	 * Lay the player's stored default for this layer's effect over it, then clamp. Only ever called on a layer
	 * this registry has just built from the catalogue — a saved definition keeps its own numbers.
	 */
	private BeamLayer applyDefaults(BeamLayer layer) {
		if (layer == null || isBlank(layer.effect)) {
			return layer;
		}
		EffectDefaults.Entry entry = effectDefaults.apply(layer.effect);
		if (entry != null) {
			entry.apply(layer);
			layer.normalize();
		}
		return layer;
	}

	/** True when the id names a catalogue constant that RIDES an orbit — verified or not (the partition). */
	private static boolean isRiderStock(@Nullable String id) {
		StockEffect e = StockEffect.byName(id);
		return e != null && e.isRiderEffect();
	}

	private static String composedName(@Nullable BeamDefinition beam, @Nullable OrbitDefinition orbit) {
		String b = beam == null ? null : label(beam.name, beam.id);
		String o = orbit == null ? null : label(orbit.name, orbit.id);
		if (b == null) {
			return o;
		}
		return o == null ? b : b + NAME_SEPARATOR + o;
	}

	private static String label(@Nullable String name, @Nullable String id) {
		return isBlank(name) ? nullToEmpty(id) : name;
	}

	private static String nullToEmpty(@Nullable String s) {
		return s == null ? "" : s;
	}

	private static boolean isBlank(@Nullable String s) {
		return s == null || s.isEmpty();
	}
}
