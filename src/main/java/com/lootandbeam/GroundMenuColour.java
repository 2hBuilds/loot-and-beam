package com.lootandbeam;

import java.awt.Color;
import javax.annotation.Nullable;
import net.runelite.api.MenuAction;
import net.runelite.client.util.ColorUtil;

/**
 * Contract N3 (2026-09-11): the right-click menu and the hover text of a ground item that has a beam are
 * painted in the player's colour, so a marked drop can be picked out of a pile of twenty lines without
 * reading any of them ("text color for items that we have custom beams on").
 *
 * <p>Pure: no client, no store, no config - a {@link MenuAction} test and a string rewrite, which is the whole
 * of the rule and all a test needs. {@code LootAndBeamPlugin.onMenuEntryAdded} is the two game reads around it
 * (is this item assigned, what colour did the player pick).
 *
 * <p><b>Why the string dance.</b> A menu entry's TARGET is the coloured item name the client built, and the
 * colour lives in a {@code <col=rrggbb>} tag inside it rather than in any field one can set. The forms this
 * has to survive are the ones the bundled Ground Items plugin lists in
 * {@code GroundItemsPlugin.onMenuEntryAdded} (1.12.37, lines 503-511):
 * <ul>
 * <li>{@code <col=ff9040>Logs} - the game's own, no closing tag;</li>
 * <li>{@code <col=00ff00>Telekinetic Grab</col><col=ffffff> -> <col=ff9040>Logs} - a spell or an item used on
 *     the ground item ({@code WIDGET_TARGET_ON_GROUND_ITEM}), where only the LAST tag is the item's;</li>
 * <li>either of those with a Ground Items tier colour already in the tag (that plugin runs first - see the
 *     priority note on the handler) and with its own " (12)" quantity suffix appended after the name.</li>
 * </ul>
 * Upstream rewrites the last tag by counting characters back from {@code lastIndexOf('>')}, which throws on a
 * target that carries no tag at all; {@link #recolour} finds the last OPENING tag instead and prepends one when
 * there is none, so a tag-less target is coloured rather than fatal.
 *
 * <p>Everything outside that last tag is kept exactly as it was: the "Take" (or "Use") option, the spell name
 * and arrow of a use-on target, and any suffix another plugin appended to the name.
 */
public final class GroundMenuColour {
	/**
	 * The colour the switch ships with: aqua, deliberately NOT one of the Ground Items value tiers, whose
	 * 1.12.37 defaults are {@code #66B2FF} low, {@code #99FF99} medium, {@code #FF9600} high and {@code #FF66B2}
	 * insane ({@code GroundItemsConfig}). A player running both plugins must never read a beamed item as "this
	 * is worth 10M"; the nearest tier is the pale blue of the low band, against this full-saturation cyan.
	 */
	public static final Color DEFAULT_COLOUR = new Color(0, 255, 255);

	/** The opening of a colour tag; a closing {@code </col>} does not contain it. */
	private static final String OPENING_TAG = "<col=";

	private GroundMenuColour() {
	}

	/**
	 * Whether a menu entry of this type names a GROUND item, i.e. whether {@code MenuEntryAdded.getIdentifier()}
	 * is an item id lying on a tile. The five options a pile can offer (Take, and whatever else the item allows)
	 * plus its Examine and the "use this on that" form - the same set the bundled Ground Items plugin
	 * recolours (1.12.37, {@code GroundItemsPlugin.onMenuEntryAdded}:474-476 and :524).
	 *
	 * <p>Everything else - an NPC, a player, a widget, an inventory item - is none of this plugin's business and
	 * is refused here before anything is read.
	 */
	public static boolean isGroundItemEntry(@Nullable MenuAction type) {
		if (type == null) {
			return false;
		}
		switch (type) {
			case GROUND_ITEM_FIRST_OPTION:
			case GROUND_ITEM_SECOND_OPTION:
			case GROUND_ITEM_THIRD_OPTION:
			case GROUND_ITEM_FOURTH_OPTION:
			case GROUND_ITEM_FIFTH_OPTION:
			case EXAMINE_ITEM_GROUND:
			case WIDGET_TARGET_ON_GROUND_ITEM:
				return true;
			default:
				return false;
		}
	}

	/**
	 * The same menu target with the colour of the ITEM NAME replaced by {@code colour} - the last
	 * {@code <col=rrggbb>} tag in the string, whoever wrote it (the game's {@code ff9040}, a Ground Items tier
	 * colour, or ours a second time). A target with no tag at all gets one in front of it, which is the form the
	 * game itself uses.
	 *
	 * <p>Nothing else in the string is touched: the text before that tag (a spell name and its arrow), the name
	 * itself, a quantity suffix another plugin appended to it, and any closing tag after it all survive.
	 *
	 * @param target the entry's target, as {@code MenuEntry.getTarget()} hands it over; null or empty comes back
	 *               unchanged, because there is no name in it to colour
	 * @param colour the player's {@code menuColour}; null comes back unchanged (a config read can answer null
	 *               when the stored value is unreadable)
	 */
	public static String recolour(@Nullable String target, @Nullable Color colour) {
		if (target == null || target.isEmpty() || colour == null) {
			return target;
		}
		String tag = ColorUtil.colorTag(colour);
		int open = target.lastIndexOf(OPENING_TAG);
		if (open < 0) {
			// No colour at all (a plugin-built target, or a client that stopped colouring names): ours goes in
			// front, exactly as the game's own tag sits in front of "Logs".
			return tag + target;
		}
		int close = target.indexOf('>', open + OPENING_TAG.length());
		if (close < 0) {
			// A "<col=" with no end is not a tag; leave it in the text and colour the whole target.
			return tag + target;
		}
		return target.substring(0, open) + tag + target.substring(close + 1);
	}
}
