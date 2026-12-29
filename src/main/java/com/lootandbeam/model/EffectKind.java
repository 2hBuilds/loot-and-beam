package com.lootandbeam.model;

import lombok.Getter;

/**
 * Catalogue grouping, and the words a player sees over each group of pictures - in the Build tab's effect
 * grid, in the Presets tab's defaults, and in the beam picker's popup. They are deliberately plain: "Effects"
 * and "NPCs &amp; pets" are what the things in those groups are to somebody who has never read the catalogue,
 * where "Spell effects" and "Creatures" were the names the code called them.
 */
public enum EffectKind {
	BEAM("Beams"),
	SPELL("Effects"),
	CREATURE("NPCs & pets"),
	SCENERY("Scenery"),
	ITEM("Dropped item");

	@Getter private final String label;

	EffectKind(String label) {
		this.label = label;
	}
}
