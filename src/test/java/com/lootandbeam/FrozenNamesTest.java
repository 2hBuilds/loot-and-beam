package com.lootandbeam;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import com.lootandbeam.lookup.utils.Constants;
import com.lootandbeam.store.BeamStore;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.plugins.PluginDescriptor;
import org.junit.Test;

/**
 * The two names that are FROZEN at first release because they are WHERE THE USER'S DATA LIVES: the config
 * group {@code lootandbeam} (RuneLite's profile keys - every setting on {@link LootAndBeamConfig}) and the
 * data directory {@code loot-and-beam} (assignments, custom beams, custom orbits, effect
 * defaults, preset pictures).
 *
 * <p><b>Why this class exists.</b> Renaming either one is a one-word edit that compiles, runs, looks right on
 * a fresh account and silently discards everything every existing user ever saved: the plugin reads a config
 * group nobody has written to, or an empty directory, and starts from scratch with no error and no warning.
 * Before this class nothing caught it. {@code LootAndBeamConfigTest.configGroupMatchesConstants} only asserts
 * that the annotation equals {@code Constants.CONFIG_GROUP}, so renaming the constant kept the whole suite
 * green, and {@code BeamStore.DIR_NAME} was asserted by nothing at all. So the literals are spelled out here,
 * by hand, deliberately not read from the constants they guard.
 *
 * <p><b>If a rename is genuinely wanted.</b> Do not just update these strings - that is the failure this test
 * exists to stop. Ship a MIGRATION first: on first load read the OLD location (old config group / old
 * directory), copy what is there into the new one, leave the old copy in place as a backup, and only then let
 * the new name be the one that is read: read the old form, write the new, keep an untouched
 * {@code .pre-<change>} copy beside it. Change
 * these strings in the same commit as the migration and its tests, never before.
 *
 * <p>The neighbouring pins, so nobody adds a third copy of them: the four JSON FILE names are pinned by
 * {@code BeamStoreTest.DATA_FILES} and the assertion that a write lands exactly those; the config ITEM key
 * names are pinned by {@code LootAndBeamConfigTest.declaresExactlyTheExpectedItems}, and they are frozen for
 * exactly the same reason as the group.
 *
 * <p>Hub rule and history: {@code docs/hub-prep-2026-09-07.md} section 5.5.
 */
public class FrozenNamesTest
{
	/** The config group as first released. Hand-written on purpose: see the class comment. */
	private static final String CONFIG_GROUP = "lootandbeam";
	/** The data directory's name, as first released. Hand-written on purpose. */
	private static final String STORE_DIR = "loot-and-beam";

	@Test
	public void configGroupIsFrozen()
	{
		assertEquals(
			"FROZEN: renaming the config group orphans every existing user's settings - read this test's comment",
			CONFIG_GROUP,
			Constants.CONFIG_GROUP);

		// And the annotation itself, in case a rename ever inlines a different string here instead.
		final ConfigGroup group = LootAndBeamConfig.class.getAnnotation(ConfigGroup.class);
		assertNotNull("LootAndBeamConfig is missing @ConfigGroup", group);
		assertEquals(
			"FROZEN: @ConfigGroup on LootAndBeamConfig is where the user's settings are stored",
			CONFIG_GROUP,
			group.value());
	}

	@Test
	public void storeDirectoryIsFrozen()
	{
		// Read straight off the annotation: getPluginDirectory() is never called, so no disk is touched.
		final PluginDescriptor descriptor = LootAndBeamPlugin.class.getAnnotation(PluginDescriptor.class);
		assertEquals(
			"FROZEN: renaming the data directory discards every existing user's beams, orbits, effect defaults"
				+ " and assignments - read this test's comment",
			STORE_DIR,
			descriptor.internalName());
		assertEquals("the old ~/.runelite/" + STORE_DIR + " folder is what RuneLite moves across",
			STORE_DIR,
			descriptor.legacyDataDirectory());
		assertEquals(STORE_DIR, BeamStore.DIR_NAME);
	}
}
