package com.lootandbeam.model;

import lombok.EqualsAndHashCode;
import com.google.gson.reflect.TypeToken;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.annotation.Nullable;

/**
 * The player's own default size and lift for a catalogue effect - "Olmlets are 40% for me" - persisted as
 * {@code effect-defaults.json}, a bare JSON object keyed by {@code StockEffect.name()}:
 * {@code {"OLMLET": {"scalePct": 40, "heightOffset": 4}}}. Both fields of an entry are optional, so a default
 * may be a size, a lift, or both.
 *
 * <p>Precedence belongs to the builder and the registry, not to this class: the settings remembered while a
 * beam is open win, then the entry stored here, then the catalogue seed
 * ({@code StockEffect.RIDER_SEED_SCALE}); the lab's measured per-pet size is a hint shown in a tooltip and
 * never applied by itself. All this class does is overlay - {@link Entry#apply} writes the fields the entry
 * HAS onto a layer and leaves everything else, including the knob the entry does not carry, as it found it.
 * A default is a seed, not a rule: orbits already saved keep their own numbers.
 *
 * <p>Names are opaque here. An entry for a name this build's catalogue does not know is kept, round-trips and
 * comes back unchanged ({@link #normalize}), so a file written by a newer version - or by a build that still
 * had an effect this one has dropped - loses nothing.
 *
 * <p>Plain data and static helpers, no Swing, no client access: safe from any thread as long as one map is
 * not mutated and read at the same time.
 */
public final class EffectDefaults {
	private static final TypeToken<Map<String, Entry>> MAP_TYPE = new TypeToken<Map<String, Entry>>() { };

	private EffectDefaults() {
	}

	/**
	 * The Gson type of the whole file, {@code Map<String, Entry>} keyed by catalogue name: what
	 * {@code BeamStore} reads {@code effect-defaults.json} as and writes it back with.
	 */
	public static TypeToken<Map<String, Entry>> mapType() {
		return MAP_TYPE;
	}

	/**
	 * Overlay the entry stored for {@code effectName}, if there is one, onto {@code layer}. Null-safe on
	 * everything but the layer: no map, no name or no entry under that name leaves the layer untouched.
	 *
	 * @return the same layer, for chaining
	 */
	public static BeamLayer apply(@Nullable Map<String, Entry> defaults, @Nullable String effectName, BeamLayer layer) {
		if (defaults == null || effectName == null || effectName.isEmpty()) {
			return layer;
		}
		Entry e = defaults.get(effectName);
		return e == null ? layer : e.apply(layer);
	}

	/**
	 * A clean copy of a map read from disk (or from an import bundle): null and blank names go, null and
	 * {@link Entry#isEmpty() empty} entries go - an entry that carries nothing means the same as no entry -
	 * and every value left is {@link Entry#clamped() clamped} into the ranges {@link BeamLayer#normalize()}
	 * enforces. Every other name survives, whether this build's catalogue knows it or not. Insertion order is
	 * kept, and the returned map is a fresh mutable one.
	 */
	public static Map<String, Entry> normalize(@Nullable Map<String, Entry> raw) {
		Map<String, Entry> out = new LinkedHashMap<>();
		if (raw == null) {
			return out;
		}
		for (Map.Entry<String, Entry> e : raw.entrySet()) {
			String name = e.getKey();
			Entry value = e.getValue();
			if (name == null || name.trim().isEmpty() || value == null || value.isEmpty()) {
				continue;
			}
			out.put(name, value.clamped());
		}
		return out;
	}

	/**
	 * One player default: a size and a lift, each optional. Null means "no default for that knob" - which is
	 * what a missing key in the JSON reads as, and what Gson leaves out again when it writes.
	 */
	@EqualsAndHashCode
	public static final class Entry {
		/** Percent, as {@link BeamLayer#scalePct}; null = no size default. */
		@Nullable public Integer scalePct;
		/** Local units, as {@link BeamLayer#heightOffset}; null = no lift default. */
		@Nullable public Integer heightOffset;

		public Entry() {
		}

		public Entry(@Nullable Integer scalePct, @Nullable Integer heightOffset) {
			this.scalePct = scalePct;
			this.heightOffset = heightOffset;
		}

		/**
		 * The two knobs of a layer captured as a default - what "use this size as my default for Olmlet"
		 * stores: the size AND the lift, the pair the cell strip edits.
		 */
		public static Entry of(BeamLayer layer) {
			return new Entry(layer.scalePct, layer.heightOffset);
		}

		/**
		 * Write the fields this entry HAS onto the layer; a null field leaves the layer's own value alone.
		 * Nothing is clamped here - {@link BeamLayer#normalize()} is the one clamp, and {@link #clamped()} is
		 * what a value read from disk goes through.
		 *
		 * @return the same layer, for chaining
		 */
		public BeamLayer apply(BeamLayer layer) {
			if (scalePct != null) {
				layer.scalePct = scalePct;
			}
			if (heightOffset != null) {
				layer.heightOffset = heightOffset;
			}
			return layer;
		}

		/** Whether the entry carries nothing, so applying it is a no-op and storing it is pointless. */
		public boolean isEmpty() {
			return scalePct == null && heightOffset == null;
		}

		public Entry copy() {
			return new Entry(scalePct, heightOffset);
		}

		/**
		 * A copy whose present fields sit inside the ranges {@link BeamLayer#normalize()} enforces - computed
		 * BY that method on a scratch layer, so the bounds stay in one place. A knob this entry does not
		 * carry stays absent.
		 */
		public Entry clamped() {
			BeamLayer probe = new BeamLayer();
			if (scalePct != null) {
				probe.scalePct = scalePct;
			}
			if (heightOffset != null) {
				probe.heightOffset = heightOffset;
			}
			probe.normalize();
			return new Entry(scalePct == null ? null : probe.scalePct,
				heightOffset == null ? null : probe.heightOffset);
		}

		@Override public String toString() {
			return "EffectDefaults.Entry{scalePct=" + scalePct + ", heightOffset=" + heightOffset + "}";
		}
	}
}
