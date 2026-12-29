package com.lootandbeam.catalog;

import com.lootandbeam.effects.EffectResolver;
import com.lootandbeam.model.EffectRecipe;
import javax.annotation.Nullable;
import javax.inject.Singleton;

/**
 * The engine's view of the catalogue. Only VERIFIED stock effects resolve: an unverified pairing can be
 * referenced by a saved custom beam (older file, import paste) but must never reach a RuneLiteObject on a
 * real drop until Phase 3 flips its flag. Names that are not in the catalogue resolve to null as well.
 */
@Singleton public class CatalogResolver implements EffectResolver {
	@Nullable @Override public EffectRecipe resolve(String effectName) {
		StockEffect e = StockEffect.byName(effectName);
		return e != null && e.isVerified() ? e.getRecipe() : null;
	}
}
