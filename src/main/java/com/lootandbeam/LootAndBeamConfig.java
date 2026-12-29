/*
 * Copyright (c) 2022, Tom Donohue
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * 1. Redistributions of source code must retain the above copyright notice, this
 *    list of conditions and the following disclaimer.
 *
 * 2. Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
 * DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE
 * FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL
 * DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR
 * SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER
 * CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY,
 * OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE
 * OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 *
 * Forked from the Loot Lookup plugin (https://github.com/donth77/loot-lookup-plugin)
 * as the "lookup" module of Loot and Beam. Full upstream licence text is in
 * LICENSE-loot-lookup.txt alongside this package.
 */
package com.lootandbeam;

import com.lootandbeam.lookup.utils.Constants;
import com.lootandbeam.lookup.views.GpFormat;
import com.lootandbeam.lookup.views.GridRowOption;
import com.lootandbeam.lookup.views.PriceType;
import com.lootandbeam.lookup.views.SortOption;
import com.lootandbeam.lookup.views.ViewOption;
import java.awt.Color;
import net.runelite.client.config.Config;
import net.runelite.client.config.RequestFocusType;
import net.runelite.client.config.NotificationSound;
import net.runelite.client.config.Notification;
import net.runelite.client.config.FlashNotification;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;
import net.runelite.client.config.Range;

import static com.lootandbeam.lookup.utils.Constants.*;

/**
 * The plugin's single config: every forked Loot Lookup option (positions 0-13, same keys, so the
 * forked views keep working unchanged), the drop-panel items this fork added beside them (the two other
 * value-band colours at 14-15 and the sort order at 16) and then the beam options.
 * <p>
 * Every item is declared on THIS interface and this interface extends {@link Config} directly. It
 * must not inherit items from another config interface: {@code ConfigManager.setDefaultConfiguration}
 * only walks the methods the proxy's first interface declares itself, so inherited items never get
 * their defaults stored, while {@code ConfigManager.getConfigDescriptor} builds the panel from
 * {@code getMethods()} and therefore still shows them. An inherited enum item then reaches
 * {@code ConfigPanel.createComboBox}, which calls {@code Enum.valueOf(type, null)} and throws an
 * NPE it does not catch, so the whole config panel fails to open.
 */
@ConfigGroup(Constants.CONFIG_GROUP) public interface LootAndBeamConfig extends Config {
	enum RightClickMenuOption {
		HOLD_SHIFT("Hold shift"),
		ALWAYS_SHOW("Always"),
		DISABLE("Never");

		private final String words;

		RightClickMenuOption(String words) {
			this.words = words;
		}

		@Override public String toString() {
			return words;
		}
	}

	enum AlertBell {
		WITH_A_DROP("With a drop"),
		ALWAYS("Always"),
		NEVER("Never");

		private final String words;

		AlertBell(String words) {
			this.words = words;
		}

		@Override public String toString() {
			return words;
		}
	}

	@ConfigItem(
		position = 0,
		keyName = "defaultViewOption",
		name = "Default view option",
		description = "Select default view option"
	)
	default ViewOption viewOption() {
		return ViewOption.LIST;
	}

	@ConfigItem(
		position = 1,
		keyName = "showRarity",
		name = "Rarity",
		description = "Show/hide rarity for item"
	)
	default boolean showRarity() {
		return true;
	}

	@ConfigItem(
		position = 2,
		keyName = "showQuantity",
		name = "Quantity",
		description = "Show/hide quantity for item"
	)
	default boolean showQuantity() {
		return true;
	}

	/**
	 * The frozen key of the {@link #showPrice()} switch below, spelled once more for the code that has to name
	 * it as a RAW key rather than call the method - {@code LootAndBeamPlugin.applyGpValueDefaultOnce} (N7a).
	 * {@code LootAndBeamConfigTest} pins this against the annotation, so the two can never drift apart.
	 */
	String SHOW_PRICE_KEY = "showPrice";

	/**
	 * Contract N7a (2026-09-13): the one-shot marker that says this profile has had the "Show gp value" default
	 * applied to it. Written once, by {@code LootAndBeamPlugin.applyGpValueDefaultOnce} at start-up, and read
	 * by nothing else.
	 *
	 * <p><b>Why a raw key and not a {@code @ConfigItem}.</b> It is bookkeeping, not a setting: it must never
	 * appear in RuneLite's config panel, and it must not join the 23 keys
	 * {@code LootAndBeamConfigTest.declaresExactlyTheExpectedItems} counts. A plain string written through
	 * {@code ConfigManager.setConfiguration} is stored in the same profile group as every item on this
	 * interface but is invisible to {@code getConfigDescriptor}, which only builds the panel from
	 * {@code @ConfigItem} methods (and from {@code @ConfigSection} String fields - which is why this one
	 * carries no annotation at all).
	 *
	 * <p><b>It lives in the frozen group</b> {@code lootandbeam} (see {@link Constants#CONFIG_GROUP} and
	 * {@code FrozenNamesTest}), so it is frozen with it: renaming the key would re-apply the default over the
	 * choice of every user who has since turned the value off, which is exactly the thing the marker exists to
	 * prevent.
	 */
	String GP_VALUE_DEFAULT_APPLIED = "gpValueDefaultApplied";

	/**
	 * The frozen key of the {@link #priceColor()} colour below, spelled once more for the code that has to name
	 * it as a RAW key rather than call the method - {@code LootAndBeamPlugin.applyValueColourDefaultOnce} (N8b).
	 * {@code LootAndBeamConfigTest} pins this against the annotation, exactly as it pins
	 * {@link #SHOW_PRICE_KEY}.
	 */
	String PRICE_COLOR_KEY = "priceColor";

	/**
	 * Contract N8b (2026-09-14): the SECOND one-shot marker, beside {@link #GP_VALUE_DEFAULT_APPLIED} above and
	 * everything in that note applies here too - a raw key in the frozen group, never a {@code @ConfigItem}, so
	 * it neither shows in RuneLite's config panel nor joins the 23 keys
	 * {@code LootAndBeamConfigTest.declaresExactlyTheExpectedItems} counts.
	 *
	 * <p><b>Why a second marker and not the first.</b> The two one-shots are answers to two different questions
	 * asked on two different days, and every profile that ran N7 already carries
	 * {@link #GP_VALUE_DEFAULT_APPLIED} - reusing it would mean the colour default never reached the very
	 * profiles it exists for (this user's among them). A marker is spent once; a new default needs a new one.
	 *
	 * <p>What it guards: the value colour's new default (the game's yellow) replacing the OLD pre-N7b default
	 * still stored in profiles that never chose a colour. See
	 * {@code LootAndBeamPlugin.applyValueColourDefaultOnce}.
	 */
	String VALUE_COLOUR_DEFAULT_APPLIED = "valueColourDefaultApplied";

	/**
	 * Contract N4 (2026-09-13, the user's "have a way to toggle 'display gp value' or not for all by
	 * default"): the second line of every drop row is what that drop is WORTH - RuneLite's own guide price
	 * for one, times the quantity the row drops - in the compact seven-character format.
	 *
	 * <p><b>On by default.</b> The user asked for it "by default" in as many words, and the figure is the
	 * first thing anyone reads a drop table for. It costs one guide-price read per row of a lookup, on the
	 * client thread, once - nothing at all while the Drops tab is not being used.
	 *
	 * <p>The KEY stays {@code showPrice} (frozen names): it is the same switch as before, over a richer
	 * label. The high-alch column is unchanged by N4 - with "Price Type" set to high alch the row shows the
	 * wiki's alch value exactly as it always did.
	 *
	 * <p><b>Contract N7a (2026-09-13): "on by default" reaches EXISTING profiles too.</b> A default only
	 * applies where nothing is stored, and a profile that ran this plugin before N4 has the old switch's value
	 * written into it - so "true" here would have changed nothing for anybody who had already used the panel.
	 * {@code LootAndBeamPlugin.applyGpValueDefaultOnce} therefore unsets this key ONCE per profile, the first
	 * time the plugin starts after N7, and records that it has done so under {@link #GP_VALUE_DEFAULT_APPLIED}.
	 * Once is the whole of it: someone who then turns the value off stays off, forever.
	 */
	@ConfigItem(
		position = 3,
		keyName = "showPrice",
		name = "Show gp value",
		description = "Each drop's value at RuneLite's guide price, in the row's second line"
	)
	default boolean showPrice() {
		return true;
	}

	@ConfigItem(
		position = 4,
		keyName = "priceType",
		name = "Price Type",
		description = "Select price type for item"
	)
	default PriceType priceType() {
		return PriceType.GE;
	}

	@ConfigItem(
		position = 5,
		keyName = "rightClickMenuOption",
		name = "Right click menu",
		description = "When to show \"Lookup Drops\" as you right-click a monster: only while you hold shift, always, or never"
	)
	default RightClickMenuOption rightClickMenuOption() {
		return RightClickMenuOption.HOLD_SHIFT;
	}

	@ConfigItem(
		position = 6,
		keyName = "excludedMonsters",
		name = "Excluded monsters",
		description = "Comma-separated list of NPC names to hide the right-click menu option for. Names are matched case insensitive and must be singular (e.g. \"Dust devil\", not \"Dust devils\")."
	)
	default String excludedMonsters() {
		return "";
	}

	@ConfigItem(
		position = 7,
		keyName = "pinnedSubTables",
		name = "Pinned sections",
		description = "Comma-separated keywords to pin matching sections to the top of the drops panel (e.g. \"Tertiary\" pins Tertiary, Catacombs tertiary, etc.). Matched case-insensitively as substrings. Clear to keep sections in wiki order."
	)
	default String pinnedSubTables() {
		return "Unique, Tertiary";
	}

	@ConfigItem(
		position = 8,
		keyName = "disableItemLinks",
		name = "Disable Item links (List only)",
		description = "Disable links to OSRS Wiki page for item"
	)
	default boolean disableItemsLinks() {
		return false;
	}

	@ConfigItem(
		position = 9,
		keyName = "gridRowOption",
		name = "Items per row (Grid only)",
		description = "Number of items displayed in a grid row"
	)
	default GridRowOption gridRowOption() {
		return GridRowOption.FOUR;
	}

	@ConfigItem(
		position = 10,
		keyName = "commonColor",
		name = "Common Color",
		description = "Color to highlight the rarity of items with a value greater than 1/100"
	)
	default Color commonColor() {
		return DEFAULT_COMMON_COLOR;
	}

	@ConfigItem(
		position = 11,
		keyName = "rareColor",
		name = "Rare Color",
		description = "Color to highlight the rarity of items with a value of 1/100 - 1/1000"
	)
	default Color rareColor() {
		return DEFAULT_RARE_COLOR;
	}

	@ConfigItem(
		position = 12,
		keyName = "superRareColor",
		name = "Super Rare Color",
		description = "Color to highlight the rarity of items with a value of 1/1000 or less"
	)
	default Color superRareColor() {
		return DEFAULT_SUPER_RARE_COLOR;
	}

	/**
	 * Contract N8a (2026-09-14, the user in the live session: "i dont really like the current coin value text
	 * colors, in the actual game once your cash stack gets above 10M it becomes a green color we should have the
	 * same look for ours"): the gp value on a drop row is coloured by WHAT IT IS WORTH, in the three bands the
	 * GAME itself draws a stack quantity in - this colour under
	 * {@link com.lootandbeam.lookup.views.GpFormat#TIER_WHITE}, then white from 100k and green from 10m.
	 * (N7b had five bands taken from the bundled Ground Items plugin; N8a replaced them.)
	 *
	 * <p><b>Contract N9a (2026-09-14, the user in the same session: "have a way in the plugin settings to change
	 * these colors using a color wheel or other easy method"): all THREE bands are the user's now.</b> This item
	 * is the first of three - {@link #valueColourMid()} and {@link #valueColourHigh()} follow it at positions 14
	 * and 15 - and each is a {@link Color}, which is the whole of the colour wheel that was asked for: RuneLite's
	 * config panel draws its own picker for that type, so there is no hex box to mistype
	 * ({@link com.lootandbeam.lookup.views.GpFormat#tierColour(long, Color, Color, Color) tierColour} is handed
	 * all three on every paint). The THRESHOLDS are still the game's own and still have no config items: 100k and
	 * 10m are where a coin stack changes colour, and the bands are the thing being matched.
	 *
	 * <p>The KEY is frozen ({@code priceColor}) - it is the same colour over a narrower job, and renaming it
	 * would quietly reset the choice of everyone who has picked one. The DEFAULT is the game's own yellow
	 * ({@link Constants#DEFAULT_PRICE_COLOR}).
	 *
	 * <p>The DESCRIPTION speaks for this band alone (OPEN-ITEMS 1.19). N8a wrote it as "Values from 100k are
	 * white and from 10m green, like a coin stack in the game", which stated the two bands above as FIXED; N9a
	 * gave each of them a picker of its own the same day and left the line untouched, so it has been describing
	 * somebody else's setting - and the wrong value for it - ever since. It now reads like its two neighbours:
	 * one band, one colour, the label carrying the range.
	 *
	 * <p><b>And the default reaches existing profiles</b> (contract N8b): RuneLite writes a default into a
	 * profile the first time a plugin starts, so every profile from before N7b has the old
	 * {@code ColorScheme.GRAND_EXCHANGE_ALCH} gold stored under this key and would never see a new default.
	 * {@code LootAndBeamPlugin.applyValueColourDefaultOnce} unsets the key ONCE, and only where what is stored is
	 * that old default to the digit, under the marker {@link #VALUE_COLOUR_DEFAULT_APPLIED}. Any other colour is
	 * somebody's own choice and is left exactly as it is.
	 */
	@ConfigItem(
		position = 13,
		keyName = "priceColor",
		name = "Value colour (under 100k)",
		description = "Like a coin stack in the game: yellow"
	)
	default Color priceColor() {
		return DEFAULT_PRICE_COLOR;
	}

	/**
	 * Contract N9a (2026-09-14): the MIDDLE band - what a value from 100,000 to 9,999,999 gp is painted in.
	 *
	 * <p>It ships as the client's own {@code <col=ffffff>} ({@link GpFormat#WHITE_COLOUR}), which is the
	 * colour the game writes a stack quantity in over 100k, so a panel nobody touches reads exactly
	 * like the inventory does. The default is spelled as that constant rather than as a fresh
	 * {@code new Color(0xFFFFFF)} so the shipped scale and the game's own colours can never drift apart in a
	 * later edit.
	 *
	 * <p><b>Additive, so nothing is frozen away.</b> This key has never existed before, so no profile carries a
	 * value for it and the default reaches every user on the next start - which is why this band needs none of
	 * the one-shot machinery {@link #VALUE_COLOUR_DEFAULT_APPLIED} exists for. From here on it is frozen like
	 * every other key: renaming it would discard the colour of everyone who had picked one.
	 */
	@ConfigItem(
		position = 14,
		keyName = "valueColourMid",
		name = "Value colour (100k to 10m)",
		description = "Like a coin stack in the game: white"
	)
	default Color valueColourMid() {
		return GpFormat.WHITE_COLOUR;
	}

	/**
	 * Contract N9a (2026-09-14): the TOP band - what a value of 10,000,000 gp and up is painted in. The user's
	 * own words for why the scale exists at all: "in the actual game once your cash stack gets above 10M it
	 * becomes a green color we should have the same look for ours".
	 *
	 * <p>It ships as the client's own {@code <col=00ff80>} ({@link GpFormat#GREEN_COLOUR}), the 10M green
	 * itself, spelled as that constant for the same reason as the band above it. Additive key, so the default
	 * reaches every existing profile untouched.
	 */
	@ConfigItem(
		position = 15,
		keyName = "valueColourHigh",
		name = "Value colour (10m and up)",
		description = "Like a coin stack in the game: green"
	)
	default Color valueColourHigh() {
		return GpFormat.GREEN_COLOUR;
	}

	/**
	 * Contract N1 (2026-09-11): the order the Drops tab OPENS with, the way {@code defaultViewOption} is the
	 * view it opens with. The toolbar's sort toggle switches the tables that are on screen; this is what the
	 * next lookup starts from.
	 *
	 * <p>It sits at the end of the forked Loot Lookup block, which is where it belongs: it is a drop-panel
	 * setting, not a beam one. (It was position 14 until N9a put the two new value-colour pickers at 14 and 15
	 * so the three bands stand together under the value they colour; the KEY is untouched, so nobody's stored
	 * order moved with it.)
	 *
	 * <p>Contract N4 (2026-09-13) added the third order, {@link SortOption#VALUE} - every visible drop of the
	 * section in ONE table, dearest first. The KEY is frozen and a stored {@code PRICE} still parses.
	 */
	@ConfigItem(
		position = 16,
		keyName = "dropSort",
		name = "Sort drops",
		description = "Wiki order, dearest first inside each section, or every drop in one list by value"
	)
	default SortOption dropSort() {
		return SortOption.DEFAULT;
	}

	@ConfigSection(
		name = "Loot beams",
		description = "Effects played on the tile when an item you have assigned a beam to drops",
		position = 50
	)
	String beamsSection = "beamsSection";

	@ConfigItem(
		keyName = "enableBeams",
		name = "Show loot beams",
		description = "Render the assigned effect when an item drops",
		position = 51,
		section = beamsSection
	)
	default boolean enableBeams() {
		return true;
	}

	@ConfigItem(
		keyName = "ownDropsOnly",
		name = "Own drops only",
		description = "Only react to ground items the game marks as yours or your group's",
		position = 52,
		section = beamsSection
	)
	default boolean ownDropsOnly() {
		return true;
	}

	@Range(min = 10, max = 500)
	@ConfigItem(
		keyName = "screenBudget",
		name = "Effects on screen",
		description = "Most effect objects drawn at once. Lower it if your frame rate drops; 200+ is for fast computers",
		position = 53,
		section = beamsSection
	)
	default int screenBudget() {
		return 75;
	}

	@Range(min = 0)
	@ConfigItem(
		keyName = "bigDropValue",
		name = "Big drop value",
		description = "A drop worth this much (gp) quiets everything else on its tile."
			+ " 0 turns this off. Priority items always do",
		position = 54,
		section = beamsSection
	)
	default int bigDropValue() {
		return 1_000_000;
	}

	@ConfigItem(
		keyName = "alertSound",
		name = "Alert sound",
		description = "The sound played when an item with its bell on drops. Picking one plays it once",
		position = 55,
		section = beamsSection
	)
	default AlertSound alertSound() {
		return AlertSound.SOFT_PIANO;
	}

	@Range(min = 0, max = 100)
	@ConfigItem(
		keyName = "alertVolume",
		name = "Alert volume",
		description = "How loud the alert sound is, from 0 to 100",
		position = 56,
		section = beamsSection
	)
	default int alertVolume() {
		return 50;
	}

	/**
	 * RuneLite's notification for the same drop, a chat line unless the player asks for more. Our sound plays only
	 * while it is enabled. Every field is set: RuneLite reads a notification's own fields only when it is both
	 * "override" and "initialized", stays silent in a focused window without "send when focused", and draws no
	 * flash without a flash colour. The key is not the old "dropAlert", whose loud default profiles had stored.
	 */
	@ConfigItem(
		keyName = "alertNotification",
		name = "Drop alert",
		description = "Chat line, tray, flash and RuneLite's sound. Turn it off to silence drop alerts",
		position = 57,
		section = beamsSection
	)
	default Notification alertNotification() {
		return Notification.ON
			.withInitialized(true)
			.withOverride(true)
			.withSendWhenFocused(true)
			.withTray(false)
			.withRequestFocus(RequestFocusType.OFF)
			.withSound(NotificationSound.OFF)
			.withVolume(50)
			.withGameMessage(true)
			.withFlash(FlashNotification.DISABLED)
			.withFlashColor(new Color(255, 0, 0, 70));
	}

	@ConfigItem(
		keyName = "alertBell",
		name = "Bell on screen",
		description = "A gold bell while an item with its bell on lies on the ground. Pick Always to place it: hold Alt and drag",
		position = 58,
		section = beamsSection
	)
	default AlertBell alertBell() {
		return AlertBell.WITH_A_DROP;
	}

	@ConfigItem(
		keyName = "animateGrid",
		name = "Animate effect pictures",
		description = "Play the effect and preset pictures all the time instead of only under the mouse",
		position = 59,
		section = beamsSection
	)
	default boolean animateGrid() {
		return false;
	}

	/**
	 * The tick box on the Items tab writes this same item, so the two always agree; the plugin reads it on
	 * every {@code MenuOpened} to decide whether the "Set beam" entry is offered at all (and only then does it
	 * read the shift key).
	 *
	 * <p><b>On by default</b> (hardening contract F17, user decision D2, 2026-09-09). It is the first-time
	 * loop - mark an item you are carrying, drop it, watch it beam - and the entry costs nothing while it is
	 * unused: it appears only on SHIFT + right-click, only on the real inventory, and only as the bottom entry
	 * of the menu. The live session itself tripped over it being off.
	 *
	 * <p>It has no say over the beams themselves: an item with a beam assigned shows it whenever it lies on
	 * the ground, your own drops included (user decision 2026-09-07).
	 */
	@ConfigItem(
		keyName = "markFromInventory",
		name = "Mark items from inventory",
		description = "Shift + right-click an item you are carrying to give it a beam and orbit,"
			+ " then drop it to see the effect",
		position = 60,
		section = beamsSection
	)
	default boolean markFromInventory() {
		return true;
	}

	/**
	 * Contract N3 (2026-09-11, the user's words: "text color for items that we have custom beams on"). The beam
	 * is the loud half of the answer; this is the quiet one - in a pile of twenty lines, the item you marked is
	 * the coloured line, before you have read any of them.
	 *
	 * <p><b>On by default</b>, like the beams themselves: it costs a canonicalize and a map read per ground-item
	 * menu entry and nothing at all for an item with no beam, and a player who has gone to the trouble of
	 * assigning one wants to find it. Off is one tick box, and off means the client's own colours, untouched.
	 */
	@ConfigItem(
		keyName = "menuHighlight",
		name = "Colour marked items in menus",
		description = "Right-click menu and hover text of an item that has a beam use the colour below,"
			+ " so it stands out in a big pile",
		position = 61,
		section = beamsSection
	)
	default boolean menuHighlight() {
		return true;
	}

	/**
	 * The colour {@code menuHighlight} paints with. RuneLite draws its own colour wheel for a
	 * {@link Color} item, so there is no hex box to mistype.
	 *
	 * <p>The default is {@link GroundMenuColour#DEFAULT_COLOUR}, aqua - which is none of the Ground Items value
	 * tiers, so a marked item never reads as a price band to someone running both plugins.
	 */
	@ConfigItem(
		keyName = "menuColour",
		name = "Marked item colour",
		description = "The colour a marked item's menu lines and hover text are painted in",
		position = 62,
		section = beamsSection
	)
	default Color menuColour() {
		return GroundMenuColour.DEFAULT_COLOUR;
	}

	/** The sidebar icon's key, frozen at first release. */
	String SIDEBAR_ICON = "sidebarIcon";

	/** The sidebar button's picture: with the 2h coin (the default) or the chest alone. The last item. */
	@ConfigItem(
		keyName = SIDEBAR_ICON,
		name = "Sidebar icon",
		description = "The picture on the sidebar button.",
		position = 99
	)
	default SidebarIcon sidebarIcon() {
		return SidebarIcon.WITH_COIN;
	}

	/** The sidebar icon's choices. RuneLite stores the enum names, so they are frozen at first release. */
	enum SidebarIcon {
		WITH_COIN("Chest with 2h coin", true),
		NO_COIN("Chest only", false);

		private final String words;
		private final boolean coin;

		SidebarIcon(String words, boolean coin) {
			this.words = words;
			this.coin = coin;
		}

		/** Whether the 2h coin is laid on top of the picture. */
		boolean coin() {
			return coin;
		}

		@Override public String toString() {
			return words;
		}
	}
}
