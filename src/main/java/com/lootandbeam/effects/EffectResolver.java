package com.lootandbeam.effects;

import com.lootandbeam.model.EffectRecipe;
import javax.annotation.Nullable;

/**
 * Maps a catalogue effect name (what a {@link com.lootandbeam.model.BeamLayer#effect} stores) to its curated
 * {@link EffectRecipe}. The catalogue package implements this; the engine never sees a cache id that did not
 * come out of a recipe constant (Plugin Hub rule: no user-typed ids).
 */
public interface EffectResolver {
	/**
	 * @return the recipe for the named effect, or null if the name is unknown (a stale custom beam, a
	 * renamed catalogue entry). The engine skips unknown layers.
	 */
	@Nullable EffectRecipe resolve(String effectName);
}
