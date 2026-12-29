package com.lootandbeam.catalog;

import com.lootandbeam.model.BeamDefinition;
import com.lootandbeam.model.BeamLayer;
import com.lootandbeam.model.EffectKind;
import com.lootandbeam.model.EffectRecipe;
import com.lootandbeam.model.OrbitDefinition;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import javax.annotation.Nullable;
import net.runelite.api.gameval.AnimationID;
import net.runelite.api.gameval.NpcID;
import lombok.Getter;

/**
 * The shipped catalogue of effects. THIS ENUM IS THE CURATED LIST: the Plugin Hub bans new ID-based
 * plugins, so every effect a player can pick must be a constant we ship and review. There is no
 * model / NPC / animation / spotanim id field anywhere in the UI, the config, or the save files, and
 * nothing outside this package may construct an {@link EffectRecipe}. A "custom beam" is a
 * composition of these constants plus colours and numbers, never a new id.
 *
 * <p>Each constant records whether its (model, animation) pairing is PROVEN. {@code verified == true}
 * means one of exactly two things: the pairing ships in bundled RuneLite's {@code grounditems.Lootbeam}
 * or in Loot Beams Deluxe at the hub-pinned commit d06fd6d, OR it has been RENDERED AND LOOKED AT in the
 * Effect Lab and the note below says when. Nothing else may set it - not a research recipe, not "there
 * are no ids to get wrong". THE EYE THAT LOOKS MAY BE THE USER'S: on 2026-09-07 the user judged both
 * creature rows on screen and overturned two of the campaign's demotions (the bear cub and the dark core),
 * which the notes record as a "user eye verdict"; a demotion made from screenshots is not final against a
 * verdict made in game. {@code verified == false} means the ids are individually real
 * (gameval constants, or a community cache dump) but the pairing is inferred by name or by family and
 * has never been looked at in game - the classic failure being a skeleton mismatch that renders
 * garbage or nothing at all (see research N5, the CHICKEN_READY trap). It also covers the one entry
 * that bakes no ids at all: {@code DROPPED_ITEM_SPIN} builds its model from the item's own
 * {@code ItemComposition}, a render path neither source ships, so it stays false until the lab draws
 * one.
 *
 * <p>UNVERIFIED ENTRIES ARE HIDDEN FROM USERS. The Presets tab and the beam picker must filter with {@link #verifiedOnly()}
 * until Phase 3 confirms each pairing in the Effect Lab and flips its flag; shipping an unchecked
 * pairing to the hub is how a plugin gets a "renders a black blob" review.
 *
 * <p>THE 2026-09-04 BRUTE-FORCE CAMPAIGN (307 lab scenarios, {@code docs/handoff/lab/brute/REPORT-20260904-014527.md})
 * rewrote three catalogue-wide rules; every constant below obeys them and {@code StockEffectTest} pins them:
 * <ul>
 * <li>NO RECIPE SETS A DRAW RADIUS OR DRAWS FRONT TILES FIRST: the renderer gives every centre piece
 * {@code BeamLayer.CENTRE_RADIUS} and every ring rider {@code BeamLayer.RIDER_RADIUS}, and the client paints
 * the objects of a tile in registration order. The pile's pool ({@code ObjectBudget}) is the only limit.</li>
 * <li>A CREATURE'S {@code mini} IS PER CREATURE - BUT AS A HINT, NOT AS THE SEED (changed 2026-09-07). The
 * campaign measured one size per mesh because one number for all of them was 3-4x wrong either way
 * (npc-10/12/13), and every verified creature below still carries the size it was measured at. What SEEDS a
 * rider is no longer that number: the user's decision of 2026-09-07 (proposal section C) is ONE seed for every
 * rider effect, {@link #RIDER_SEED_SCALE} = 25, with the measured size kept as a tooltip hint and a stored
 * per-effect default (outside this class) overriding both. A mesh under about two thirds of a tile at full size
 * is still marked {@link EffectRecipe#centreOnly} instead of being offered as a rider that shrinks to a smudge
 * (ORBIT 5), and a centre-only creature still stands at its own measured size.</li>
 * </ul>
 * A constant the campaign broke keeps its ids (a save file may still name it) but is verified=false with a
 * "broken in the lab 2026-09-04" line in its note, so nobody re-adopts it by accident - unless a later look in
 * game overturns that, as the user's did for CALLISTO_PET and DARK_CORE_PET on 2026-09-07. Eight entries are
 * still demoted; {@code StockEffectTest} lists them and the two that came back.
 *
 * <p>Units follow {@link EffectRecipe}: scale in 1/128ths, vertex translate in the same 1/128ths of a
 * tile (RS Y is negative-up), rotation in JAU (0..2047), lighting as offsets added to the
 * {@code ModelData} defaults. Deluxe's {@code translateX/Y/Z}, {@code startPercent} and
 * {@code halfCycleOverlay} map one-for-one onto {@code translate(x,y,z)}, {@code startPct(p)} and
 * {@code halfCycleOverlay(b)}, and are copied verbatim below. The units and the pipeline position
 * agree: {@code DeluxeBeam.buildModel} calls {@code cloneVertices().scale(...)} then
 * {@code translate(...)} then {@code light(...)} on raw {@code ModelData} units, which is the order
 * {@code LayerBuilder} already uses, and no Deluxe style sets scale AND translate at once (ELECTRIC
 * scales, FIRE and MOKHAIOTL translate), so the scale-then-translate ordering is never even
 * exercised there. Only FIRE, ELECTRIC, CLOUD, SMOKE, MIASMA and MOKHAIOTL set any of the three;
 * {@code BeamStyle.LIGHT}, {@code BeamStyle.MODERN} and every {@code FanfareStyle} leave all three at
 * their defaults, so the entries derived from those carry none.
 *
 * <p>ONE Deluxe recipe field still has no home here: the picker saturation bump
 * ({@code primarySaturationAdd} / {@code secondarySaturationAdd}, used by FIRE and MODERN). It stays
 * a renderer concern, and those two notes say so.
 */
public enum StockEffect {
	// ------------------------------------------------------------------------------------------
	// BEAMS
	// ------------------------------------------------------------------------------------------

	/**
	 * One solid-colour shaft rising off the tile. Source (a) grounditems/Lootbeam.java Style.LIGHT: model 5809,
	 * its single recolourable HSL group 6371, anim ENAKH_LIGHT_STREAMING (3101); Deluxe BeamStyle.LIGHT is the
	 * same recipe. Bundled RuneLite sets no radius, so this keeps the controller default 60. Single-tone by
	 * construction - the model has exactly one group.
	 */
	CLASSIC("Classic beam", EffectKind.BEAM,
		EffectRecipe.model(5809)
			.animation(AnimationID.ENAKH_LIGHT_STREAMING)
			.primaryGroups(6371)
			.build(),
		true),

	/**
	 * CLASSIC stretched to 1.5x height. Verified under the pairing rule - model 5809 + ENAKH_LIGHT_STREAMING is
	 * source (a) - and the scale(128,192,128) stretch was rendered in the 2026-09-04 campaign: the shaft does
	 * not tear (research B9's worry about absolute type-1 translate keyframes did not bite). One caution from bm-16: a tall CLASSIC can be absent from a still
	 * taken seconds after spawn - capture thumbnails a beat late, not at spawn.
	 */
	CLASSIC_TALL("Classic beam (tall)", EffectKind.BEAM,
		EffectRecipe.model(5809)
			.animation(AnimationID.ENAKH_LIGHT_STREAMING)
			.primaryGroups(6371)
			.scale(128, 192, 128)
			.build(),
		true),

	/**
	 * Bright core inside a lattice halo - the modern lootbeam. Source (a) Lootbeam.java Style.MODERN: model
	 * 43330, core HSL 26432, halo HSL 26584, anim FX_BEAM_IDLE (9260), light(+75, +1875). Deluxe
	 * BeamStyle.MODERN is the same recipe plus secondarySaturationAdd(2) to stop the lattice washing out -
	 * EffectRecipe has no saturation-add field, so the renderer applies that itself. THE DEFAULT CENTRE PIECE
	 * since 2026-09-04: it is lit every frame, so it never blacks out the way FIRE does (defect 5), and the
	 * campaign's hero shot is three olmlets on the 40 ring round it (npc-24, five objects, zero flicker over
	 * nine frames). The builder seeds a new beam with it.
	 */
	MODERN("Modern beam", EffectKind.BEAM,
		EffectRecipe.model(43330)
			.animation(AnimationID.FX_BEAM_IDLE)
			.primaryGroups(26432)
			.secondaryGroups(26584)
			.light(75, 1875)
			.build(),
		true),

	/**
	 * MODERN with a one-shot grow-in before the idle loop. UNVERIFIED: FX_BEAM_SPAWN (10604) is only inferred
	 * to drive model 43330, from the shared FX_BEAM_ prefix and from FX_BEAM_IDLE being the one anim source (a)
	 * pairs with that model (research B3 and the open-questions list). Check in game that the spawn frames
	 * actually move the mesh instead of freezing it, and that the entrance -> idle handoff runs through
	 * clientThread.invokeLater.
	 */
	MODERN_SPAWNING("Modern beam (spawn in)", EffectKind.BEAM,
		EffectRecipe.model(43330)
			.animation(AnimationID.FX_BEAM_IDLE)
			.entrance(AnimationID.FX_BEAM_SPAWN)
			.primaryGroups(26432)
			.secondaryGroups(26584)
			.light(75, 1875)
			.build(),
		false),

	/**
	 * MODERN that plays a shrink-away on pickup instead of vanishing. BROKEN IN THE LAB 2026-09-04:
	 * FX_BEAM_DESPAWN (10606) on model 43330 holds a frozen pose instead of animating (bm-19, with BURST and
	 * STRIKE; MODERN CHARGE_UP 12451 is a dead id in this cache). Kept only so a save file naming it still
	 * resolves - do not re-adopt it without a fresh burst in the lab.
	 */
	MODERN_FADING("Modern beam (fade out)", EffectKind.BEAM,
		EffectRecipe.model(43330)
			.animation(AnimationID.FX_BEAM_IDLE)
			.exit(AnimationID.FX_BEAM_DESPAWN)
			.primaryGroups(26432)
			.secondaryGroups(26584)
			.light(75, 1875)
			.build(),
		false),

	/**
	 * MODERN with both the grow-in and the shrink-away: spawn -> idle -> despawn, the full state machine from
	 * research B3. UNVERIFIED: both 10604 and 10606 are inferred pairings for model 43330. This is the entry to
	 * test first once the lab is running - it proves or kills the other four.
	 */
	MODERN_CYCLE("Modern beam (full cycle)", EffectKind.BEAM,
		EffectRecipe.model(43330)
			.animation(AnimationID.FX_BEAM_IDLE)
			.entrance(AnimationID.FX_BEAM_SPAWN)
			.exit(AnimationID.FX_BEAM_DESPAWN)
			.primaryGroups(26432)
			.secondaryGroups(26584)
			.light(75, 1875)
			.build(),
		false),

	/**
	 * MODERN opening with a one-shot punch, intended for the rarest drops. BROKEN IN THE LAB 2026-09-04:
	 * FX_BEAM_BURST (9367) on model 43330 is a frozen pose, not a punch (bm-19). Kept only so a save file
	 * naming it still resolves.
	 */
	MODERN_BURST("Modern beam (burst)", EffectKind.BEAM,
		EffectRecipe.model(43330)
			.animation(AnimationID.FX_BEAM_IDLE)
			.entrance(AnimationID.FX_BEAM_BURST)
			.primaryGroups(26432)
			.secondaryGroups(26584)
			.light(75, 1875)
			.build(),
		false),

	/**
	 * MODERN opening with the sibling of BURST. BROKEN IN THE LAB 2026-09-04: FX_BEAM_STRIKE (9368) on model
	 * 43330 is a frozen pose (bm-19), like BURST and FADING. Kept only so a save file naming it still resolves.
	 */
	MODERN_STRIKE("Modern beam (strike)", EffectKind.BEAM,
		EffectRecipe.model(43330)
			.animation(AnimationID.FX_BEAM_IDLE)
			.entrance(AnimationID.FX_BEAM_STRIKE)
			.primaryGroups(26432)
			.secondaryGroups(26584)
			.light(75, 1875)
			.build(),
		false),

	/**
	 * Doom of Mokhaiotl unique-drop plume: a soft glow column with a bright tip, the dirt and hole geometry
	 * hidden so only the light is left. Source (b) BeamStyle.MOKHAIOTL, loc 50940 model 57324 + anim 2755 =
	 * VFX_DOOM_HOLE_IDLE_UNIQUE. translate(0, 18, -70) is (b)'s translateY 18 + translateZ -70 verbatim
	 * (translateX is 0 there): the loc mesh sits well off its origin, so this drops it 18/128 of a tile and
	 * pulls it 70/128 back over the tile centre - without it the glow stands beside the pile, not on it.
	 * startPct(30) is (b)'s startPercent 30, opening the loop part-way in. (b) sets no halfCycleOverlay for
	 * this style.
	 */
	MOKHAIOTL_GLOW("Burrow glow", EffectKind.BEAM,
		EffectRecipe.model(57324)
			.animation(AnimationID.VFX_DOOM_HOLE_IDLE_UNIQUE)
			.primaryGroups(8134, 8123, 8101)
			.secondaryGroups(8152, 8148)
			.hidden(9098, 8846, 8722, 898, 7700, 7952, 7289, 22470, 16960)
			.light(64, 0)
			.translate(0, 18, -70)
			.startPct(30)
			.build(),
		true),

	// ------------------------------------------------------------------------------------------
	// SPELL EFFECTS (from Deluxe's spell graphics: a graphic id buys neither model nor animation at runtime,
	// so the dumped model+anim pair is what ships)
	// ------------------------------------------------------------------------------------------

	/**
	 * Wine of Zamorak flame burst (spotanim 78) looping as a column of fire, half-transparent so it glows
	 * rather than blocks. Source (b) BeamStyle.FIRE: model 2267 + FLAMEWALL (901). translate(32, 0, 0) is (b)'s
	 * translateX 32 verbatim (translateY/Z are 0 there) - the mesh sits a quarter tile (32/128) west of its
	 * origin, so this shifts it back over the tile centre. halfCycleOverlay(true) is (b)'s halfCycleOverlay: a
	 * second copy seeked half a cycle behind, which covers the dip as the burst's loop restarts. (b) leaves
	 * startPercent at 0, so no startPct here. STILL NOT REPRESENTABLE: primarySaturationAdd 2 and
	 * secondarySaturationAdd 2 - the one Deluxe recipe field EffectRecipe has no home for. The renderer must
	 * add +2 saturation to both picked colours or the fire reads washed out. THE OVERLAY IS AN INTENSITY
	 * OPTION, NOT THE BLACKOUT FIX (campaign defect 5, 2026-09-04): FIRE is dark for whole stretches of its
	 * loop (mix-20 5 of 9 frames, mix-10 4 of 8, bm-01 4 of 6) and the half-cycle copy spends a second object
	 * without closing the gap - spl-08 caught BOTH copies dark at once. What actually covers it is three copies
	 * spread round the phase (BeamLayer.count 3, which copyPhase already spaces), and MODERN - lit every frame
	 * - is the default centre piece instead. Keep halfCycleOverlay for the look, not the cover.
	 */
	FIRE("Fire", EffectKind.SPELL,
		EffectRecipe.model(2267)
			.animation(AnimationID.FLAMEWALL)
			.primaryGroups(8128, 7104)
			.secondaryGroups(5056, 4019, 2987)
			.light(75, 75)
			.transparency(130)
			.translate(32, 0, 0)
			.halfCycleOverlay(true)
			.build(),
		true),

	/**
	 * Grotesque Guardians dusk lightning (spotanim 1416): a broad flash with bolts arcing through it. Source
	 * (b) BeamStyle.ELECTRIC: model 34180 + GG_PROJECTILE_LIGHTNING_01 (7755). DELUXE'S OWN scale(64,128,64)
	 * AND startPct(40) WERE REMOVED 2026-09-04: at those values the effect is unusable - a half-width smear
	 * opening on a dead frame (bm-01) - while at the recipe's default scale and phase it renders clean and
	 * reads as lightning (spl-01, spl-02). This is the one place the catalogue departs from a source-(b) recipe
	 * on lab evidence. (b) sets no translate and no halfCycleOverlay here.
	 */
	ELECTRIC("Electric", EffectKind.SPELL,
		EffectRecipe.model(34180)
			.animation(AnimationID.GG_PROJECTILE_LIGHTNING_01)
			.primaryGroups(3005, 6077, 8128)
			.secondaryGroups(960)
			.build(),
		true),

	/**
	 * A slow, long-looping translucent mist that pools on the tile; the cache model already carries face
	 * transparency, so it needs no alpha of ours. Source (b) BeamStyle.CLOUD: spotanim 2541's model 4086 + anim
	 * 10407 = MISTY_LONG. startPct(30) is (b)'s startPercent 30, so the mist opens part-way into its long loop
	 * rather than from nothing. (b) sets no translate and no halfCycleOverlay here.
	 */
	CLOUD("Mist", EffectKind.SPELL,
		EffectRecipe.model(4086)
			.animation(AnimationID.MISTY_LONG)
			.primaryGroups(10543)
			.light(30, 30)
			.startPct(30)
			.build(),
		true),

	/**
	 * Smoke devil plume (spotanim 642): a slow rolling grey body with brighter wisps riding on top. Source (b)
	 * BeamStyle.SMOKE: model 28443 + anim 3857 = LORE_DUST_DEVIL_NPC_CLOUD_SPOTANIM. halfCycleOverlay(true) is
	 * (b)'s halfCycleOverlay: a second copy seeked half a cycle behind, filling the dip where the loop
	 * restarts. (b) sets no translate and leaves startPercent at 0.
	 */
	SMOKE("Smoke", EffectKind.SPELL,
		EffectRecipe.model(28443)
			.animation(AnimationID.LORE_DUST_DEVIL_NPC_CLOUD_SPOTANIM)
			.primaryGroups(9562)
			.secondaryGroups(11491)
			.light(30, 30)
			.halfCycleOverlay(true)
			.build(),
		true),

	/**
	 * Abyssal Sire miasma (spotanim 1275): a 3.6 s two-tone swirl, dark body on the primary colour and the
	 * bright accent on the secondary, which is what keeps the depth. Source (b) BeamStyle.MIASMA: model 29475 +
	 * anim 7115 = ABYSSAL_MIASMA_SPOTANIM. startPct(10) and halfCycleOverlay(true) are (b)'s startPercent 10
	 * and halfCycleOverlay verbatim - the overlay copy fills the dip where the long loop restarts. (b) sets no
	 * translate here. Note the negative HSL group values are correct - they are signed shorts.
	 */
	MIASMA("Miasma", EffectKind.SPELL,
		EffectRecipe.model(29475)
			.animation(AnimationID.ABYSSAL_MIASMA_SPOTANIM)
			.primaryGroups(-5354, -5224, -6623, -6739)
			.secondaryGroups(15254, 15134, 15143, 19404)
			.light(30, 30)
			.startPct(10)
			.halfCycleOverlay(true)
			.build(),
		true),

	/**
	 * One-shot bolt slamming into the tile. Source (b) FanfareStyle.LIGHTNING / lightningRecipe(): ToA Wardens
	 * spotanim 2197's model 40177 + anim 8680 = HALLOWED_STATUE_LIGHTNING_END_STRIKE (ToA reuses the Hallowed
	 * Sepulchre end strike). Deluxe plays this recipe TWICE - a lightened warning flash tinted with the
	 * secondary colour, then the strike - which is a layer stack here, not a recipe field. The one-shot must
	 * hand off to the idle layer via clientThread.invokeLater (B3).
	 */
	LIGHTNING_STRIKE("Lightning strike", EffectKind.SPELL,
		EffectRecipe.model(40177)
			.animation(AnimationID.HALLOWED_STATUE_LIGHTNING_END_STRIKE)
			.loop(false)
			.primaryGroups(-32663, -32649, -32533, -32543, -32572, -32560)
			.light(60, 60)
			.build(),
		true),

	/**
	 * A circular column that rises out of the ground and sinks back; single-colour model, so the whole column
	 * takes the primary. Source (b) FanfareStyle.RISING_COLUMN: ToA Path of Crondis spotanim 2129's model 46216
	 * + anim 9559 = CRONDIS_POISON_SPOTANIM.
	 */
	RISING_COLUMN("Rising column", EffectKind.SPELL,
		EffectRecipe.model(46216)
			.animation(AnimationID.CRONDIS_POISON_SPOTANIM)
			.loop(false)
			.primaryGroups(20405)
			.light(50, 50)
			.build(),
		true),

	/**
	 * RISING_COLUMN turned into rise -> hold -> lower so the column stays up while the loot is on the floor.
	 * BROKEN IN THE LAB 2026-09-04: 9560 never holds - the column sinks away again instead of staying up
	 * (spl-03), so the whole point of the entry is missing. 9559 alone (RISING_COLUMN) is the shipping entry.
	 * Kept only so a save file naming it still resolves.
	 */
	RISING_COLUMN_HOLD("Rising column (held)", EffectKind.SPELL,
		EffectRecipe.model(46216)
			.animation(AnimationID.CRONDIS_POISON_SPOTANIM_2)
			.entrance(AnimationID.CRONDIS_POISON_SPOTANIM)
			.exit(AnimationID.CRONDIS_POISON_SPOTANIM_3)
			.primaryGroups(20405)
			.light(50, 50)
			.build(),
		false),

	/**
	 * Celebratory light column with spinning laurels; primary drives the column, secondary the ribbon accents,
	 * and the small gold/green laurel details stay native. Source (b) FanfareStyle.TROPHY_TELEPORT: Combat
	 * Achievements tier-reward spotanim 1950's model 42720 + anim 9135 =
	 * COMBAT_ACHIEVEMENTS_TELEPORT_REAPPEAR_SPOTANIM.
	 */
	TROPHY_TELEPORT("Trophy teleport", EffectKind.SPELL,
		EffectRecipe.model(42720)
			.animation(AnimationID.COMBAT_ACHIEVEMENTS_TELEPORT_REAPPEAR_SPOTANIM)
			.loop(false)
			.primaryGroups(-31817, -31813, -31808, -31796, -31784)
			.secondaryGroups(912, 926)
			.light(30, 12)
			.build(),
		true),

	/**
	 * A short fiery burst: flame body on the primary colour, bright tips on the secondary, grey ash left
	 * native. Source (b) FanfareStyle.DRAKAN_INCINERATE: Sins of the Father spotanim 1813's model 39815 + anim
	 * 8746 = DRAKAN_INCINERATE_DEATH_SPOTANIM.
	 */
	DRAKAN_INCINERATE("Incinerate", EffectKind.SPELL,
		EffectRecipe.model(39815)
			.animation(AnimationID.DRAKAN_INCINERATE_DEATH_SPOTANIM)
			.loop(false)
			.primaryGroups(937, 1984, 1977, 945)
			.secondaryGroups(3014)
			.light(40, 40)
			.build(),
		true),

	/**
	 * A forked bolt called down onto the tile; single-colour model, so the whole bolt takes the primary. Source
	 * (b) FanfareStyle.REVENANT_HEAL: the revenant self-heal spotanim 1221 (which Jagex reuses from the God
	 * Wars Saradomin light attack), model 28163 + anim 7075 = GODWARS_SARADOMIN_LIGHT_ATTK_SPOT.
	 */
	REVENANT_HEAL("Forked bolt", EffectKind.SPELL,
		EffectRecipe.model(28163)
			.animation(AnimationID.GODWARS_SARADOMIN_LIGHT_ATTK_SPOT)
			.loop(false)
			.primaryGroups(-31784)
			.light(20, 20)
			.build(),
		true),

	// ------------------------------------------------------------------------------------------
	// CREATURES - neither source (a) nor (b) uses NPC meshes at all, so no pairing here has any
	// shipping precedent; gameval only guarantees the two ids exist. Research N5 is the standing
	// warning: AnimationID names are cache debugNames and say nothing about which NPC uses them, and a
	// skeleton mismatch renders garbage or nothing. THE 2026-09-04 CAMPAIGN LOOKED AT EVERY PAIRING IN
	// THIS SECTION on a burst of frames, not a single still (a still misses a mesh that blinks), and
	// that is what the verified flags below now record: ten new constants whose (npc, idle, walk) triples
	// came out clean, the older entries flipped to true where they held together, and four left
	// verified=false with a "broken in the lab" line. Report:
	// docs/handoff/lab/brute/REPORT-20260904-014527.md; scenario ids in each note.
	// FOUR BY DEFAULT: a creature joins a beam as four copies walking round the ring (defaultLayer()), all
	// four at RIDER_SEED_SCALE (25) - ONE seed for every rider since the user's decision of 2026-09-07,
	// not the per-mesh mini() below. A mesh too small to survive that shrink is centreOnly() instead
	// (kitten, hellpuppy), and joins as ONE centre copy at its own measured size.
	// Each mini(pct) here stays as the lab's reading of that particular mesh - the size the campaign found
	// it legible at - which the UI shows as a hint beside the seed and a per-effect default can adopt. The
	// readings run from 10 (the size-4 green dragon, still a quarter tile) and 16 (the Baron, a dense mesh
	// already two thirds of a tile at 35) up to 60 (the chicken), with 20 the floor below which most
	// creatures are a colour dot (dno-27/28) - which is exactly what the per-effect default exists to fix
	// for the meshes the 25 seed comes out wrong on.
	// ------------------------------------------------------------------------------------------

	/**
	 * The Olm's pet, the campaign's best rider: highest contrast of any mesh tried, legible at a quarter tile,
	 * and five of them held one tile with zero flicker. NpcID.RAIDS_OLM_PET (7520) + OLM_PET_IDLE (7396), walk
	 * OLM_PET_WALK (7395). VERIFIED BY EYE 2026-09-04 (npc-24 - three olmlets on the 40 ring round a MODERN
	 * beam is the campaign's hero shot - npc-11, dno-52). Mini 25 and lift 4 are that shot's values. NEVER
	 * SPAWN 7520 WITHOUT ITS IDLE: the unanimated rest pose is a T-posed winged humanoid two tiles wide
	 * (dno-31, dno-36).
	 */
	OLMLET("Olmlet", EffectKind.CREATURE,
		EffectRecipe.npc(NpcID.RAIDS_OLM_PET)
			.animation(AnimationID.OLM_PET_IDLE)
			.walk(AnimationID.OLM_PET_WALK)
			.mini(25)
			.lift(4)
			.build(),
		true),

	/**
	 * A self-lit rift guardian bobbing round the pile - its red core keeps the shape identifiable down to 12%,
	 * which is why it survives shrinking better than most. NpcID.SKILLPET_RUNECRAFTING_FIRE (7354) +
	 * RIFT_GUARDIAN_IDLE (7307), walk RIFT_GUARDIAN_WALK (7306). VERIFIED BY EYE 2026-09-04 (npc-12 adopted it,
	 * npc-05, npc-09, riders in npc-19/20/22). Mini 30 = a quarter tile (full size is 0.8 of one); lift 0, it
	 * sits on the ground. The other rift-guardian colours (7367, 7362, 7365) are the same mesh in a definition
	 * recolour (dno-12), so the colour picker collapses them - if they are ever added, hide the picker on them.
	 */
	RIFT_GUARDIAN("Rift guardian", EffectKind.CREATURE,
		EffectRecipe.npc(NpcID.SKILLPET_RUNECRAFTING_FIRE)
			.animation(AnimationID.RIFT_GUARDIAN_IDLE)
			.walk(AnimationID.RIFT_GUARDIAN_WALK)
			.mini(30)
			.build(),
		true),

	/**
	 * The farming pet trundling round the pile. NpcID.SKILLPET_FARMING (7352) + TANGLEROOT_IDLE (7312), walk
	 * TANGLEROOT_WALK (7313). VERIFIED BY EYE 2026-09-04: legible down to 20 (npc-05, npc-09, npc-19). Mini 25
	 * is the middle of the 20-35 the campaign read as clean.
	 */
	TANGLEROOT("Tangleroot", EffectKind.CREATURE,
		EffectRecipe.npc(NpcID.SKILLPET_FARMING)
			.animation(AnimationID.TANGLEROOT_IDLE)
			.walk(AnimationID.TANGLEROOT_WALK)
			.mini(25)
			.build(),
		true),

	/**
	 * The mining pet stomping round the pile; orange-brown, so it reads against most ground.
	 * NpcID.SKILLPET_MINING_DEFAULT (7451) + ROCK_GOLEM_IDLE (7180), walk ROCK_GOLEM_WALK (7181). VERIFIED BY
	 * EYE 2026-09-04 (npc-05, npc-10; the scale ladder dno-32 puts its identity knee at 25). Mini 22 - it
	 * OVERHANGS THE TILE at 100, so it is a rider, not a centre piece. The gold (7644), elemental (7740) and
	 * runite (7648) golems are the same mesh recoloured (dno-50).
	 */
	ROCK_GOLEM("Rock golem", EffectKind.CREATURE,
		EffectRecipe.npc(NpcID.SKILLPET_MINING_DEFAULT)
			.animation(AnimationID.ROCK_GOLEM_IDLE)
			.walk(AnimationID.ROCK_GOLEM_WALK)
			.mini(22)
			.build(),
		true),

	/**
	 * The agility pet hopping round the pile. NpcID.SKILLPET_AGILITY (7351) + SQUIRREL_IDLE (7309), walk
	 * SQUIRREL_HOP (7310). VERIFIED BY EYE 2026-09-04 (npc-09, npc-17): the hop STAYS ON THE RING at 12 and at
	 * 20 - it is a bounce, not a translation that carries the mesh off its tile, which is what disqualified
	 * every fly cycle. Mini 25 (the campaign read 25-30 as clean).
	 */
	GIANT_SQUIRREL("Giant squirrel", EffectKind.CREATURE,
		EffectRecipe.npc(NpcID.SKILLPET_AGILITY)
			.animation(AnimationID.SQUIRREL_IDLE)
			.walk(AnimationID.SQUIRREL_HOP)
			.mini(25)
			.build(),
		true),

	/**
	 * The thieving pet, a raccoon, padding round the pile. NpcID.SKILLPET_THIEVING (7353) + RACCOON_IDLE
	 * (7315), walk RACCOON_WALK (7316). VERIFIED BY EYE 2026-09-04 (npc-05, npc-09). Mini 35, the largest rider
	 * size in the catalogue, because it is DARK ON DARK: below that it disappears into the ground. Tint it if
	 * it still gets lost.
	 */
	ROCKY("Rocky", EffectKind.CREATURE,
		EffectRecipe.npc(NpcID.SKILLPET_THIEVING)
			.animation(AnimationID.RACCOON_IDLE)
			.walk(AnimationID.RACCOON_WALK)
			.mini(35)
			.build(),
		true),

	/**
	 * The woodcutting pet fidgeting on the ring. NpcID.SKILLPETWC (12181) + LORE_BEAVER_READY (7177), walk
	 * LORE_BEAVER_WALK (7178). VERIFIED BY EYE 2026-09-08 (live log, 19:18): a 7177 beaver spawned beside a
	 * still one draws in every frame of an eight-frame burst and moves (pixel change over it 16 / 25 against 7
	 * / 11 over the still one). This corrects the 2026-09-04 campaign note (npc-05) that 12181 + 7177 drew
	 * nothing - most likely the sequence had not loaded when that sheet was shot (7177 is a 90-frame, 7.2 s
	 * loop). Mini 30 is its identity knee (dno-29, dno-45, the eight-beaver ring of dno-55). Its bundled
	 * thumbnail strip predates the animation and shows it still until recaptured.
	 */
	BEAVER("Beaver", EffectKind.CREATURE,
		EffectRecipe.npc(NpcID.SKILLPETWC)
			.animation(AnimationID.LORE_BEAVER_READY)
			.walk(AnimationID.LORE_BEAVER_WALK)
			.mini(30)
			.build(),
		true),

	/**
	 * The clue-scroll hound circling the pile. NpcID.BLOODHOUNDPET (7232) + LORE_DOG_READY (7269) - the
	 * campaign's words were "good, lock it in" - walk BLOODHOUND_WALK (7280). VERIFIED BY EYE 2026-09-04
	 * (npc-08); the legacy DOG_READY (77) is NOT needed and must not be used. Mini 25 is the size-1 pet
	 * default, not an individual measurement - the campaign never ran a scale ladder on this mesh, so check it
	 * beside an olmlet before trusting the number.
	 */
	BLOODHOUND("Bloodhound", EffectKind.CREATURE,
		EffectRecipe.npc(NpcID.BLOODHOUNDPET)
			.animation(AnimationID.LORE_DOG_READY)
			.walk(AnimationID.BLOODHOUND_WALK)
			.mini(25)
			.build(),
		true),

	/**
	 * A compact purple toad hopping round the pile. NpcID.DUKE_SUCELLUS_PET (12159) +
	 * DUKE_SUCELLUS_PET_01_IDLE_01 (10217), walk DUKE_SUCELLUS_PET_01_WALK_01 (10218). VERIFIED BY EYE
	 * 2026-09-04 (npc-06, dno-52). Mini 16 - the smallest rider in the catalogue - because the mesh is dense
	 * and wide: 35 is already two thirds of a tile.
	 */
	BARON("Baron", EffectKind.CREATURE,
		EffectRecipe.npc(NpcID.DUKE_SUCELLUS_PET)
			.animation(AnimationID.DUKE_SUCELLUS_PET_01_IDLE_01)
			.walk(AnimationID.DUKE_SUCELLUS_PET_01_WALK_01)
			.mini(16)
			.build(),
		true),

	/**
	 * The Inferno pet - a nibbler - riding the ring. NpcID.INFERNO_PET (7675) + JALNIB_READY (7573), walk
	 * JALNIB_WALK (7572). VERIFIED BY EYE 2026-09-04 (npc-11). It is DARK AND DOES NOT GLOW despite being a
	 * lava creature, so it carries the same ambient +60 bump as JAD_PET. Mini 35 is the dark-mesh size (as
	 * ROCKY), not an individual measurement - no scale ladder was run on it.
	 */
	JAL_NIB_REK("Jal-Nib-Rek", EffectKind.CREATURE,
		EffectRecipe.npc(NpcID.INFERNO_PET)
			.animation(AnimationID.JALNIB_READY)
			.walk(AnimationID.JALNIB_WALK)
			.light(60, 0)
			.mini(35)
			.build(),
		true),

	/**
	 * An adult dragon crouched on the tile, breathing - the one full-size boss mesh that works as a mini.
	 * NpcID.GREEN_DRAGON (260) + DRAGON_READY (90). VERIFIED BY EYE 2026-09-04 (npc-04): clean at 40 and at 10.
	 * THE RECIPE'S OWN scale(48,48,48) WAS REMOVED that day: a
	 * mini is a percentage of the natural mesh (LayerBuilder multiplies the recipe's base scale by the
	 * layer's), so with the old 48 baked in, mini 10 would have meant 4% and a speck. At mini 10 this is a
	 * 0.24-tile dragon; at 40 it is a 1.6-tile heap - a centre piece at best. It is the only creature allowed
	 * below the mini-20 rider floor, because 10% of a size-4 mesh is still a quarter tile.
	 */
	GREEN_DRAGON_IDLE("Green dragon", EffectKind.CREATURE,
		EffectRecipe.npc(NpcID.GREEN_DRAGON)
			.animation(AnimationID.DRAGON_READY)
			.mini(10)
			.build(),
		true),

	/**
	 * The same dragon looping its fire-breath attack. BROKEN IN THE LAB 2026-09-04: NpcID.GREEN_DRAGON (260) +
	 * DRAGON_FIREBREATH_ATTACK (86) EXPLODES - the mesh comes apart into wing wedges, needle tails and floating
	 * claws, at 12, at 38 and at 100 alike (npc-04, npc-17). It is a wrong pairing, not a tuning problem: the
	 * idle (GREEN_DRAGON_IDLE) on the same mesh is clean. Kept only so a save file naming it still resolves. If
	 * a breathing dragon is ever wanted, stack a FIRE layer under the idle instead - the flame is a separate
	 * spotanim the game attaches at runtime, so even an intact sequence would mime the breath with no fire.
	 */
	GREEN_DRAGON_FIREBREATH("Green dragon (fire breath)", EffectKind.CREATURE,
		EffectRecipe.npc(NpcID.GREEN_DRAGON)
			.animation(AnimationID.DRAGON_FIREBREATH_ATTACK)
			.mini(10)
			.build(),
		false),

	/**
	 * A baby dragon walking the ring. NpcID.BABYBLUEDRAGON (241) + BDRAG_READY (27), both gameval-verified in
	 * (c). VERIFIED BY EYE 2026-09-03: idle 27 renders clean on this mesh and scale 10-150% is clean too - the
	 * first creature pairing to pass, and the reason the pairing rule now also accepts a recorded in-game
	 * check. Baby dragons do NOT breathe fire (research N2: BDRAG_ATTACK is a bite). MINI RAISED 12 -> 25 on
	 * 2026-09-04: at 12 it is a 44-pixel speck from three tiles away (str-13, and the specks in orb-17/24,
	 * mix-20, npc-18, bm-20). Lift 10 is the campaign's 8-12 for this mesh. ONE OPEN ITEM: walk(BDRAG_WALK, 21)
	 * FRAGMENTS AT 100% (npc-17, head plus detached wing and claw pieces) though it is clean over the 12-25 a
	 * rider uses - do not trust this walk on a full-size centre piece until it has been re-shot at 100.
	 */
	BABY_BLUE_DRAGON("Baby blue dragon", EffectKind.CREATURE,
		EffectRecipe.npc(NpcID.BABYBLUEDRAGON)
			.animation(AnimationID.BDRAG_READY)
			.walk(AnimationID.BDRAG_WALK)
			// Ground dip of BDRAG_WALK / BDRAG_READY - measured in the lab: <pending>
			.dip(0)
			// Rider size and lift: Effect Lab, 2026-09-04 campaign.
			.mini(25)
			.lift(10)
			.build(),
		true),

	/**
	 * BABY_BLUE_DRAGON's red sibling; recolour is native to the NPC def, not ours. NpcID.BABYREDDRAGON (244) +
	 * BDRAG_READY (27) from (c). VERIFIED BY EYE 2026-09-03 alongside the blue: the native recolour comes out
	 * right and the idle is clean. Mini 25 and lift 10 as the blue, and the same caution about BDRAG_WALK at
	 * 100%.
	 */
	BABY_RED_DRAGON("Baby red dragon", EffectKind.CREATURE,
		EffectRecipe.npc(NpcID.BABYREDDRAGON)
			.animation(AnimationID.BDRAG_READY)
			.walk(AnimationID.BDRAG_WALK)
			// Ground dip of BDRAG_WALK / BDRAG_READY - measured in the lab: <pending>
			.dip(0)
			// Rider size and lift: Effect Lab, 2026-09-04 campaign.
			.mini(25)
			.lift(10)
			.build(),
		true),

	/**
	 * BABY_BLUE_DRAGON's green sibling - OLIVE rather than green on screen (orb-17, orb-18), so do not promise
	 * a green dragon with it. NpcID.BABYGREENDRAGON1 (5194) + BDRAG_READY (27) from (c). VERIFIED BY EYE
	 * 2026-09-03 alongside the blue and the red. Mini 25 and lift 10 as the blue.
	 */
	BABY_GREEN_DRAGON("Baby green dragon", EffectKind.CREATURE,
		EffectRecipe.npc(NpcID.BABYGREENDRAGON1)
			.animation(AnimationID.BDRAG_READY)
			.walk(AnimationID.BDRAG_WALK)
			// Ground dip of BDRAG_WALK / BDRAG_READY - measured in the lab: <pending>
			.dip(0)
			// Rider size and lift: Effect Lab, 2026-09-04 campaign.
			.mini(25)
			.lift(10)
			.build(),
		true),

	/**
	 * TzRek-Jad glowering up from the tile. NpcID.JADPET (5893) + LORDMAGMUS_READY (2650), Jad's own idle, both
	 * from (c). VERIFIED BY EYE 2026-09-04 (npc-03, mix-12): bright and properly grounded, and the ambient +60
	 * below is confirmed - it does NOT render as the dark blob research N3 feared. SCALE STAYS 128 ON PURPOSE:
	 * the pet def already carries Jagex's own 20/128 shrink of full Jad's model 9319, so shrinking again in the
	 * recipe would leave a speck. Mini 45 (the campaign read 35-50: 20 is half a dragon, 70 too big). Its walk
	 * 5805 barely moves the mesh (dno-42), which is why this entry has none - it loops the idle while it rides.
	 */
	JAD_PET("Jad pet", EffectKind.CREATURE,
		EffectRecipe.npc(NpcID.JADPET)
			.animation(AnimationID.LORDMAGMUS_READY)
			.scale(128, 128, 128)
			.light(60, 0)
			// Rider size: Effect Lab, 2026-09-04 campaign.
			.mini(45)
			.build(),
		true),

	/**
	 * A purpose-built one-tile serpent riding the ring. NpcID.SNAKE_PET_GREEN (2130) + SNAKEBOSS_PET_IDLE
	 * (1721) from (c). VERIFIED BY EYE 2026-09-04 (npc-02, npc-23): it reads at 20, and the colour variants
	 * 2131/2132 are the same mesh in a definition recolour. THE NEGATIVE LIFT IS THE POINT: this idle bakes in
	 * about 20 units of hover, so without lift(-20) the snakeling floats visibly off the ground. Its rest pose
	 * is an extended two-tile snake at 100 (dno-14) and a hairline at 25 (dno-24), so it must always keep its
	 * idle. Keep the display name 'Snakeling', never the boss's name - research N4 notes an in-game Zulrah
	 * helper was previously removed and hub reviewers pattern-match the word.
	 */
	SNAKELING("Snakeling", EffectKind.CREATURE,
		EffectRecipe.npc(NpcID.SNAKE_PET_GREEN)
			.animation(AnimationID.SNAKEBOSS_PET_IDLE)
			// Rider size and lift: Effect Lab, 2026-09-04 campaign.
			.mini(20)
			.lift(-20)
			.build(),
		true),

	/**
	 * The comedy slot: chickens strutting round your loot. NpcID.CHICKEN (1173) + LORE_CHICKEN_READY (5386)
	 * from (c). VERIFIED BY EYE 2026-09-04 (npc-01): upright and legible, clean at 20. Mini 60 because a
	 * chicken is a small mesh and the joke only lands when you can tell it is a chicken; it is the largest
	 * rider here, so expect it to crowd a busy ring. Deliberately NOT the legacy CHICKEN_READY (54): npc 1173
	 * does not use it and playing it on model 23905 is a skeleton mismatch that renders garbage - research N5's
	 * named trap.
	 */
	CHICKEN("Chicken", EffectKind.CREATURE,
		EffectRecipe.npc(NpcID.CHICKEN)
			.animation(AnimationID.LORE_CHICKEN_READY)
			// Rider size: Effect Lab, 2026-09-04 campaign.
			.mini(60)
			.build(),
		true),

	/**
	 * A kitten sitting on the pile. NpcID.KITTENPET1 (5591) + KITTEN_IDLE_ANIM (2664) from (c). VERIFIED BY EYE
	 * 2026-09-04 (npc-13): it renders and animates - but A CENTRE PIECE ONLY. The whole mesh is 23-65 pixels at
	 * 100% (0.19-0.55 of a tile), a smudge at 35 and a speck below 25, so there is no rider size that reads
	 * (dno-30). centreOnly() keeps it out of the Orbit grid. 1619 GROWNCAT is this family's rider if one is
	 * ever wanted. Siblings 5592-5597 are the other coat colours (one mesh, definition recolours: dno-13).
	 */
	KITTEN("Kitten", EffectKind.CREATURE,
		EffectRecipe.npc(NpcID.KITTENPET1)
			.animation(AnimationID.KITTEN_IDLE_ANIM)
			// Centre piece at full size: Effect Lab, 2026-09-04 campaign.
			.mini(100)
			.centreOnly()
			.build(),
		true),

	/**
	 * A gnome child doing the player dance emote over your drop. BROKEN IN THE LAB 2026-09-04:
	 * NpcID.GNOMECHILDGREEN (6077) + EMOTE_DANCE (866) stretches every limb into a pole, on all three copies
	 * (npc-02) - exactly the cross-rig failure research N7/N9 predicted, since the gnome's own standing anim is
	 * 2331, not the human rig's. The 3-model mesh itself assembles fine unanimated (dno-18), so a gnome could
	 * come back with a gnome animation. Kept only so a save file naming it still resolves.
	 */
	DANCING_GNOME("Dancing gnome", EffectKind.CREATURE,
		EffectRecipe.npc(NpcID.GNOMECHILDGREEN)
			.animation(AnimationID.EMOTE_DANCE)
			.build(),
		false),

	/**
	 * Callisto's pet sitting on the tile. THE LAB CALLED IT BROKEN 2026-09-04 AND THE USER OVERTURNED THAT
	 * 2026-09-07: NpcID.CALLISTOPET (5558) + CALLISTO_IDLE (10019) renders a clean, compact cub that never
	 * moves - frozen (npc-23; npc-03 called the same frames 'clean', which is how a still misses a dead
	 * animation) - and the campaign demoted it for the dead animation alone. Every alternative is still worse:
	 * 10011 explodes (npc-23), 10010 walk explodes (dno-54), 11986+10019 draws nothing, 11987+9965 is frozen
	 * too, so this ships as a DELIBERATELY STATIC cub that loops nothing while it rides. user eye verdict
	 * 2026-09-07: good (docs/handoff/lab/live-2026-09-07.md section 11, verdict-rows2-20260907-204030-23.png).
	 */
	CALLISTO_PET("Bear cub", EffectKind.CREATURE,
		EffectRecipe.npc(NpcID.CALLISTOPET)
			.animation(AnimationID.CALLISTO_IDLE)
			.build(),
		true),

	/**
	 * A floating, twitching chaos elemental. NpcID.CHAOS_ELEMENTAL_PET (2055) + CHAOSELEMENTAL_READY (3144),
	 * both from (c). VERIFIED BY EYE 2026-09-04 (npc-03): the mesh HOLDS TOGETHER on the boss's idle, which is
	 * more than most of the boss-idle-on-pet-mesh pairings managed. It is a dark blob at 20, hence mini 60 -
	 * the largest size in the section with the chicken. STILL WANTED: a 100% burst to judge it properly, and
	 * never spawn it unanimated (its parts render two tiles up and spill west: dno-01).
	 */
	CHAOS_ELEMENTAL_PET("Chaos elemental pet", EffectKind.CREATURE,
		EffectRecipe.npc(NpcID.CHAOS_ELEMENTAL_PET)
			.animation(AnimationID.CHAOSELEMENTAL_READY)
			// Rider size: Effect Lab, 2026-09-04 campaign.
			.mini(60)
			.build(),
		true),

	/**
	 * A dark core hovering over the loot. THE LAB CALLED IT BROKEN 2026-09-04 - never conclusively - AND THE
	 * USER OVERTURNED THAT 2026-09-07: what the campaign shot was 318 + DARKCORE_WALK (2417), which renders
	 * flat purple sheets (npc-03); the idle DARKCORE_IDLE_PET (7980) named here was never reached until the
	 * 2026-09-07 verdict rows, where it renders and reads. user eye verdict 2026-09-07: good
	 * (docs/handoff/lab/live-2026-09-07.md section 11, verdict-rows2-20260907-204030-23.png). IT SHIPS
	 * centreOnly(), LIKE THE KITTEN AND THE HELLPUPPY: the mesh is under two thirds of a tile, which is exactly
	 * what ORBIT 5 demotes a creature for, so shrinking it to the quarter tile a rider takes would leave the
	 * dot its own note warned about. It stands in the middle at full size instead, which is the size the
	 * verdict was taken at. No walk is needed and none exists: 2417 is the broken one.
	 */
	DARK_CORE_PET("Dark core", EffectKind.CREATURE,
		EffectRecipe.npc(NpcID.CORE_PET)
			.animation(AnimationID.DARKCORE_IDLE_PET)
			// Centre piece at full size: the mesh is under two thirds of a tile (ORBIT 5), so it is one of the
			// kitten's and the hellpuppy's kind rather than a rider.
			.centreOnly()
			.build(),
		true),

	/**
	 * A hellpuppy standing guard on the pile. NpcID.HELLPET (3099) + CERBERUS_HELLHOUND_PET_NEUTRAL (4479) from
	 * (c). VERIFIED BY EYE 2026-09-04 (npc-02): good, and it even reads at 20 - but the mesh is under two
	 * thirds of a tile at full size, which is ORBIT 5's line for what may be a rider, so it ships centreOnly()
	 * at 100. CERBERUS_HELLHOUND_PET_HAPPY (3411) / _ANGRY (3412) are the alternates if the neutral pose reads
	 * too static.
	 */
	HELLPUPPY("Hellpuppy", EffectKind.CREATURE,
		EffectRecipe.npc(NpcID.HELLPET)
			.animation(AnimationID.CERBERUS_HELLHOUND_PET_NEUTRAL)
			// Centre piece at full size: Effect Lab, 2026-09-04 campaign.
			.mini(100)
			.centreOnly()
			.build(),
		true),

	// ------------------------------------------------------------------------------------------
	// SCENERY - every model id below comes from the community loc dump via research O4/O7 (source d)
	// and is UNVERIFIED against the 1.12.37 cache; only the AnimationID constants are version-matched.
	// ObjectComposition exposes no models, no animation and no ambient/contrast (research O1), so
	// none of this can be cross-checked from the API - it must be confirmed by eye or by a live
	// DynamicObject read before any of it ships. Loc models also sit off their origin, so expect each
	// of these to need a recipe translate(x, y, z) to centre it - the same recentring BeamStyle.MOKHAIOTL
	// needs at translate(0, 18, -70). Measure the offset in the lab; none is guessed in here.
	// ------------------------------------------------------------------------------------------

	/**
	 * A raid reward chest sitting closed on the tile, no animation. Model 32756 for ObjectID.RAIDS_REWARD_CHEST
	 * (30028): the LOC id is gameval-verified in (c), the MODEL id is community-dump only (d, research O4).
	 * Check the id still resolves and whether the chest needs recentring over the tile.
	 */
	COX_REWARD_CHEST("Ancient chest", EffectKind.SCENERY,
		EffectRecipe.model(32756)
			.build(),
		false),

	/**
	 * A chest that materialises on the tile once, then holds. Model 52415 + CHEST_COLOSSEUM01_REWARD01_SPAWN_01
	 * (10825): the anim is gameval-verified in (c), the model id and the pairing are community-dump only (d,
	 * research O4). Check what pose the mesh settles into when the one-shot ends - if it snaps back to frame 0
	 * it needs an idle to hand off to.
	 */
	COLOSSEUM_CHEST("Colosseum chest", EffectKind.SCENERY,
		EffectRecipe.model(52415)
			.animation(AnimationID.CHEST_COLOSSEUM01_REWARD01_SPAWN_01)
			.loop(false)
			.build(),
		false),

	/**
	 * The player-owned-house magic chest, gently animating. Model 11123 + TREASURE_MAGIC_CHEST (3117); anim
	 * gameval-verified in (c), model and pairing community-dump only (d, research O4).
	 */
	MAGIC_CHEST("Magic chest", EffectKind.SCENERY,
		EffectRecipe.model(11123)
			.animation(AnimationID.TREASURE_MAGIC_CHEST)
			.build(),
		false),

	/**
	 * A giant clam idling open and shut on the tile. Model 33828 + FOSSIL_LOC_CLAM_IDLE (7671); anim
	 * gameval-verified in (c), model and pairing community-dump only (d, research O4).
	 */
	CLAM_CHEST("Clam chest", EffectKind.SCENERY,
		EffectRecipe.model(33828)
			.animation(AnimationID.FOSSIL_LOC_CLAM_IDLE)
			.build(),
		false),

	/**
	 * A supply chest that drops in and then idles - the only scenery entry with a real spawn-to-idle chain in
	 * the dump. BROKEN IN THE LAB 2026-09-04: model 34264 + DMM_SUPPLY_CHEST_IDLE (7824) is frozen (scn-06), so
	 * the chest arrives and then stops dead. The model id itself resolves. Kept only so a save file naming it
	 * still resolves; COX_REWARD_CHEST is the working chest.
	 */
	SUPPLY_CHEST("Supply chest", EffectKind.SCENERY,
		EffectRecipe.model(34264)
			.animation(AnimationID.DMM_SUPPLY_CHEST_IDLE)
			.entrance(AnimationID.DMM_SUPPLY_CHEST_SPAWN)
			.build(),
		false),

	/**
	 * A heaped pile of gold on the tile, static. Model 37133 (the mimic's coin hoard) from the community loc
	 * dump only (d, research O4) - no gameval id backs this one at all, so it is the least trustworthy entry in
	 * the catalogue. Check the id resolves before anything else.
	 */
	COIN_HOARD("Coin hoard", EffectKind.SCENERY,
		EffectRecipe.model(37133)
			.build(),
		false),

	/**
	 * A tidy stack of coins, smaller and cleaner than COIN_HOARD, static. Model 26003, community loc dump only
	 * (d, research O4), no gameval backing.
	 */
	COIN_PILE("Coin pile", EffectKind.SCENERY,
		EffectRecipe.model(26003)
			.build(),
		false),

	/**
	 * Coins scattered flat across the tile - a ground decoration, so it should sit nearly flush and read well
	 * under a beam. Model 40633, community loc dump only (d, research O4), no gameval backing.
	 */
	COIN_SPILL("Coin spill", EffectKind.SCENERY,
		EffectRecipe.model(40633)
			.build(),
		false),

	/**
	 * A ray of light picking the tile out, like a stage spotlight. Model 13552 + _100GUIDE_SPOTLIGHT (3445);
	 * anim gameval-verified in (c), model and pairing community-dump only (d, research O4). The lab's note on this mesh (scn-09) is that it needs a
	 * scale CEILING, not a floor - it is huge - so give it a base scale before flipping it verified.
	 */
	SPOTLIGHT("Spotlight", EffectKind.SCENERY,
		EffectRecipe.model(13552)
			.animation(AnimationID._100GUIDE_SPOTLIGHT)
			.build(),
		false),

	/**
	 * A one-tile pillar of fire (the fx_fire_tall02 asset). Model 26584 + DRAGON_SLAYER_QIP_FIRE1X1 (6646);
	 * anim gameval-verified in (c), model and pairing community-dump only (d, research O7). The 26584 here is a
	 * MODEL id and is unrelated to MODERN's halo HSL group 26584 - different namespaces, same number, do not
	 * confuse them. Research O7 uses this asset on the eight neighbouring tiles for a ring of fire, which is a
	 * multi-layer composition, not a recipe.
	 */
	TALL_FLAME("Tall flame", EffectKind.SCENERY,
		EffectRecipe.model(26584)
			.animation(AnimationID.DRAGON_SLAYER_QIP_FIRE1X1)
			.build(),
		false),

	/**
	 * Drifting spore-lights hovering over the tile (the fx_spore asset). BROKEN IN THE LAB 2026-09-04: model
	 * 39789 renders NOTHING at all - invisible in every frame it was tried in, and the neighbouring dump id
	 * 44750 (warp) draws nothing either. Kept only so a save file naming it still resolves. Note the NPC wisp
	 * is a different thing and a good one: npc 12157 spawned IDLE-LESS is the best small mesh of the discovery
	 * sheets (dno-04, dno-26) - its own idle 10230 explodes (npc-07).
	 */
	WISP("Wisp", EffectKind.SCENERY,
		EffectRecipe.model(39789)
			.animation(AnimationID.WILLOWTHEWISP)
			.build(),
		false),

	/**
	 * A shimmering pool of light lying flat on the tile (the Guardians of the Rift pool). Model 44073 +
	 * DS2_MEMORY_POOL_IDLE (2686); anim gameval-verified in (c), model and pairing community-dump only (d, IDS
	 * table: fire/flame/glow scenery bullet - community loc dump). A flat effect, so it stacks well underneath
	 * a beam.
	 */
	MEMORY_POOL("Memory pool", EffectKind.SCENERY,
		EffectRecipe.model(44073)
			.animation(AnimationID.DS2_MEMORY_POOL_IDLE)
			.build(),
		false),

	// ------------------------------------------------------------------------------------------
	// THE ITEM ITSELF
	// ------------------------------------------------------------------------------------------

	/**
	 * The dropped item's own 3D model, enlarged 1.5x to hover and spin above the pile. UNVERIFIED - not for a
	 * mis-paired id (there are no baked ids at all) but because the RENDER PATH itself has no shipping
	 * precedent: neither source ever draws an ItemComposition model. (a) Lootbeam.java loads only models 5809
	 * and 43330, and (b) Deluxe has exactly one model path, client.loadModelData(recipe.getModelId()) at
	 * DeluxeBeam.java:214. The recipe is (d, research O3) and has never been run in game: the renderer resolves
	 * the inventory model, recolours, retextures and takes ambient/contrast from the canonicalised
	 * ItemComposition at spawn time, which should cover all ~34k items. Lab check for Phase 3: a recoloured
	 * item, a stackable, a noted item and a placeholder (hollow model) - then flip this flag. SPIN AND HEIGHT
	 * ARE LAYER PARAMETERS, not recipe fields: BeamLayer.spinSpeed drives setOrientation per tick and
	 * BeamLayer.heightOffset the lift, for which research O3's reference translate is (0, -420, 0).
	 * Canonicalize first or noted items resolve to the note template.
	 */
	DROPPED_ITEM_SPIN("The item itself", EffectKind.ITEM,
		EffectRecipe.droppedItem()
			.scale(192, 192, 192)
			.build(),
		false);

	/**
	 * Copies a creature starts with in a beam ({@link #defaultLayer()}): four riders evenly round the ring (the
	 * user, 2026-12-21: "4 pets because that is more symmetrical"; three until then).
	 */
	public static final int CREATURE_COPIES = 4;
	/**
	 * The size EVERY rider is seeded at, percent of the recipe's own scale ({@link #defaultLayer()}): the user's
	 * decision of 2026-09-07 (proposal section C), one number for every pet, dropped item and piece of scenery
	 * that can ride an orbit, in place of the per-mesh {@link EffectRecipe#miniScalePct} the campaign measured.
	 * That measurement is not gone - it stays on the recipe as the hint the UI shows beside the size - and a
	 * stored per-effect default overrides this seed for the meshes it comes out wrong on (the chicken and the
	 * chaos elemental read as dots at 25; the green dragon is a crowd).
	 */
	public static final int RIDER_SEED_SCALE = 25;
	/**
	 * The size a rider is seeded at when it joins a ring wider than the pile ring (radius over 84, the tiles AROUND
	 * the drop and further out) - percent of the recipe's own scale: the user's decision of 2026-09-08
	 * (proposal addendum K7). A rider out there stands a whole tile further from the camera than one on the pile,
	 * so the {@link #RIDER_SEED_SCALE} that reads well on the drop tile reads as a dot around it; 35 is the same
	 * pet at about the same apparent size.
	 *
	 * <p>The catalogue itself knows nothing of lanes - {@link #defaultLayer()} and {@link #stockOrbit()} still
	 * seed {@link #RIDER_SEED_SCALE}, which is the inner lane's size and the size every saved orbit was written
	 * with. This constant is applied by the BUILDER, at the one place a rider layer is seeded for a known lane
	 * ({@code BuilderModel.seedLayerOn}), and only when nothing else has chosen a size: a stored per-effect
	 * default ({@code EffectDefaults}) overrides it on either lane, exactly as it overrides the 25. Loading a
	 * saved orbit never re-seeds anything, so an orbit built before this decision keeps the sizes it holds.
	 */
	public static final int OUTER_RIDER_SEED_SCALE = 35;
	/**
	 * The gap a ONE-SHOT effect starts repeating on ({@link BeamLayer#repeatSeconds}), seconds: four, the middle
	 * of {@link BeamLayer#REPEAT_SECONDS}. The user's decision of 2026-09-08 — a strike or a column that played
	 * once and then left the pile dark for the whole life of the drop read as a bug, not as an effect — so a
	 * fresh layer of a {@link EffectRecipe#isOneShot()} recipe strikes again every four seconds and the Build
	 * tab's row (Once | 2 s | 4 s | 8 s) moves it. A LOOPING recipe seeds 0: its idle never stops, so there is
	 * nothing to repeat.
	 */
	public static final int ONE_SHOT_REPEAT_SECONDS = 4;
	/**
	 * The pace a stock orbit turns at ({@link #stockOrbit()}), JAU per client tick: the bench's "Slow", which is
	 * {@link OrbitDefinition#DEFAULT_SPEED}. Nothing on disk stores it, so a change of pace here reaches every
	 * item that points straight at a stock orbit.
	 */
	public static final int STOCK_ORBIT_SPEED = OrbitDefinition.DEFAULT_SPEED;

	/** Human-readable label for the catalogue grid and the layer editor. */
	@Getter private final String displayName;
	/** Catalogue section this effect belongs to. */
	@Getter private final EffectKind kind;
	/** The curated cache recipe. Immutable; never built from user input. */
	@Getter private final EffectRecipe recipe;
	/**
	 * True only when this constant's (model, animation) pairing is proven: either by a shipping plugin
	 * - bundled RuneLite's grounditems.Lootbeam, or Loot Beams Deluxe at commit d06fd6d - or by having
	 * been rendered and looked at in the Effect Lab, with the date in its own javadoc. False means it
	 * has never been rendered: either the ids are real but paired by inference, or - for the id-free
	 * item recipe - the render path itself has no shipping precedent. False entries stay out of the
	 * user-facing catalogue until Phase 3 confirms them in the lab.
	 */
	@Getter private final boolean verified;

	StockEffect(String displayName, EffectKind kind, EffectRecipe recipe, boolean verified) {
		this.displayName = displayName;
		this.kind = kind;
		this.recipe = recipe;
		this.verified = verified;
	}

	/**
	 * True when this effect may only stand in the centre of a beam, never ride the ring
	 * ({@link EffectRecipe#centreOnly}): its mesh is too small to survive being shrunk to a rider. The
	 * builder's Orbit grid filters on this.
	 */
	public boolean isCentreOnly() {
		return recipe.centreOnly;
	}

	/**
	 * THE PARTITION between the two halves of a drop's effect: true when this effect rides an ORBIT (a creature,
	 * a dropped item or a piece of scenery the catalogue has not marked {@link EffectRecipe#centreOnly}), false
	 * when it is a CENTRE PIECE (a beam, a spell effect, or a creature too small to shrink - a kitten or a
	 * hellpuppy is illegible at rider size). A saved beam holds only the centre pieces and a saved orbit only the
	 * riders, so every splitter, composer and picker asks this one question.
	 *
	 * <p>IT IGNORES {@link #isVerified()} on purpose: whether the pairing has been looked at decides whether a
	 * user is offered the effect, not which half of a beam it belongs to - a save file naming an unverified
	 * rider must still split into the orbit rather than into the beam. A caller that is choosing what to SHOW
	 * asks for both ({@code e.isRiderEffect() && e.isVerified()}).
	 */
	public boolean isRiderEffect() {
		return (kind == EffectKind.CREATURE || kind == EffectKind.ITEM || kind == EffectKind.SCENERY)
			&& !recipe.centreOnly;
	}

	/**
	 * {@link #isRiderEffect()} for a stored layer, by the catalogue name it carries. False for a null layer and
	 * for a name this build does not know (a save file from a newer version, or an entry that was retired):
	 * nothing that cannot be resolved is treated as a rider, so an unreadable layer stays with the centre pieces
	 * where the beam already keeps it.
	 */
	public static boolean isRiderLayer(@Nullable BeamLayer layer) {
		StockEffect e = layer == null ? null : byName(layer.effect);
		return e != null && e.isRiderEffect();
	}

	/**
	 * A fresh layer of this effect with the catalogue's starting settings - what the builder seeds when the
	 * effect joins a beam ({@code BuilderModel.seedLayer}) and what {@link #stockOrbit()} puts in its inner lane.
	 *
	 * <p>A RIDER ({@link #isRiderEffect()}) starts at {@link #RIDER_SEED_SCALE}, the ONE seed size every rider
	 * takes since the user's decision of 2026-09-07; the recipe's own {@link EffectRecipe#miniScalePct} is a hint
	 * from here on, and a stored per-effect default (applied outside this class, as the registry seeds) overrides
	 * the seed. A CREATURE rider additionally starts as {@link #CREATURE_COPIES} copies walking slowly
	 * round the default ring ({@link BeamLayer#DEFAULT_RING_RADIUS}, {@link BeamLayer#DEFAULT_RING_SPEED},
	 * {@code orbitWalk} on, phase 0, from which the copies space themselves) - and a lane re-points every rider
	 * at its own ring and pace when the orbit is composed.
	 *
	 * <p>A {@link EffectRecipe#centreOnly} creature is not a rider at all: its mesh cannot survive the shrink, so
	 * it starts as ONE centre copy at its own measured {@link EffectRecipe#miniScalePct}, like a beam or a spell
	 * effect. Every kind starts at the recipe's {@link EffectRecipe#defaultLift}, which is 0 unless the mesh's
	 * idle bakes in a hover. Never shared - each call is a new object, already normalized.
	 *
	 * <p>A ONE-SHOT recipe ({@link EffectRecipe#isOneShot()}) additionally starts REPEATING, at
	 * {@link #ONE_SHOT_REPEAT_SECONDS} - it is the only kind of recipe that ever ends, and one that ends and
	 * stays dark is not what a drop effect is for. A looping one starts at 0, which is the field's own default.
	 */
	public BeamLayer defaultLayer() {
		BeamLayer l = new BeamLayer(name());
		l.heightOffset = recipe.defaultLift;
		if (recipe.isOneShot()) {
			l.repeatSeconds = ONE_SHOT_REPEAT_SECONDS;
		}
		if (isRiderEffect()) {
			l.scalePct = RIDER_SEED_SCALE;
			if (kind == EffectKind.CREATURE) {
				l.count = CREATURE_COPIES;
				l.orbitRadius = BeamLayer.DEFAULT_RING_RADIUS;
				l.orbitSpeed = BeamLayer.DEFAULT_RING_SPEED;
				l.orbitWalk = true;
				l.orbitPhase = 0;
			}
		} else if (kind == EffectKind.CREATURE) {
			// Centre-only: it stands on the tile at the size the lab measured the whole mesh at, not at a seed.
			l.scalePct = recipe.miniScalePct;
		}
		l.normalize();
		return l;
	}

	/**
	 * The catalogue's ORBIT for this effect - what a stock rider resolves to, what the Presets tab offers as a
	 * card and what "Build on this" seeds: one inner lane (on the pile) holding {@link #defaultLayer()}, turning
	 * {@link OrbitDefinition.Direction#CLOCKWISE} at {@link #STOCK_ORBIT_SPEED} in
	 * {@link OrbitDefinition.Pattern#GROUPED} order from seed 0, and an EMPTY outer lane. So a stock pet is the
	 * same four everywhere - an item assigned straight to the stock name, the catalogue's Preview, the builder -
	 * rather than one thing there and another here.
	 *
	 * <p>THE COPIES ARE SPREAD EVENLY over the inner lane ({@code OrbitDefinition.Lane.putEvenly}): a creature's
	 * four fill its four places, exactly as clicking that pet's picture on an empty Orbit 1 grid seeds it. The id
	 * is this constant's name, the stable key a save file holds.
	 *
	 * <p>Only a {@link #isRiderEffect()} has one. A centre piece - a beam, a spell effect, a kitten - answers
	 * with an EMPTY orbit (no rider on any ring, {@code isEmpty()}), never null: there is nothing for it to ride.
	 * Never shared - each call is a new definition.
	 */
	public OrbitDefinition stockOrbit() {
		OrbitDefinition o = new OrbitDefinition();
		o.id = name();
		o.name = displayName;
		o.custom = false;
		if (isRiderEffect()) {
			BeamLayer seed = defaultLayer();
			OrbitDefinition.Lane ring = o.ring(0);
			o.ring(1);
			ring.riders.add(seed);
			ring.direction = OrbitDefinition.Direction.CLOCKWISE;
			ring.speed = STOCK_ORBIT_SPEED;
			ring.pattern = OrbitDefinition.Pattern.GROUPED;
			ring.seed = 0;
			// The map, not the riders, says where they stand: an empty ring, then the seed's copies into its
			// first places (normalize reads that back onto the layer as its count and its copy phases).
			ring.clearSlots();
			ring.putEvenly(name(), seed.count);
		}
		o.normalize();
		return o;
	}

	/**
	 * The catalogue's beam for this effect - what a stock id resolves to on the LEGACY one-id path
	 * ({@code BeamRegistry.resolve(beamId)}) and what the Presets tab previews for a centre piece: one layer,
	 * {@link #defaultLayer()}.
	 *
	 * <p>A RIDER has no centre piece to make a beam of, so it answers with a beam of ONLY its riders - the inner
	 * lane of {@link #stockOrbit()}, on its ring and at its pace. That is the shape a save file written before
	 * orbits existed holds ({@code {beamId: "OLMLET"}} = a ring of olmlets round an empty tile), and keeping it
	 * is what lets the old one-id call still draw the right thing while the migration re-points those
	 * assignments at the orbit half. Never shared - each call is a new definition.
	 */
	public BeamDefinition stockBeam() {
		BeamDefinition d = BeamDefinition.stock(name(), displayName);
		d.layers.clear();
		if (isRiderEffect()) {
			for (BeamLayer rider : stockOrbit().ring(0).riders) {
				d.layers.add(rider.copy());
			}
		} else {
			d.layers.add(defaultLayer());
		}
		return d;
	}

	@Override public String toString() {
		return displayName;
	}

	/**
	 * Looks up a constant by its enum name - the stable key persisted in assignments.json and
	 * custom-beams.json. Returns null for an unknown or null name, so a save file written by a newer
	 * version (or one whose entry was retired) degrades to "no effect" instead of throwing.
	 */
	public static StockEffect byName(String name) {
		if (name == null) {
			return null;
		}

		for (StockEffect effect : values()) {
			if (effect.name().equals(name)) {
				return effect;
			}
		}

		return null;
	}

	/** Every effect in one catalogue section, in declaration order. Never null; empty for a null kind. */
	public static List<StockEffect> ofKind(EffectKind kind) {
		List<StockEffect> out = new ArrayList<>();

		for (StockEffect effect : values()) {
			if (effect.kind == kind) {
				out.add(effect);
			}
		}

		return Collections.unmodifiableList(out);
	}

	/**
	 * Every effect whose pairing is proven. This is the list the user-facing catalogue must render:
	 * unverified entries exist for the lab to work through and must not reach the Presets tab or the beam picker until their
	 * flag is flipped.
	 */
	public static List<StockEffect> verifiedOnly() {
		List<StockEffect> out = new ArrayList<>();

		for (StockEffect effect : values()) {
			if (effect.verified) {
				out.add(effect);
			}
		}

		return Collections.unmodifiableList(out);
	}
}
