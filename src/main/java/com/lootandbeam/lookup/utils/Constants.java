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
package com.lootandbeam.lookup.utils;


import net.runelite.client.RuneLite;
import net.runelite.client.ui.ColorScheme;

import java.awt.*;

public class Constants {
    public static final String PLUGIN_NAME = "2h Loot and Beam";
    // Loot and Beam: FROZEN. This string is where every user's settings live in RuneLite's profile; renaming it
    // orphans them all, silently. Pinned as a literal by com.lootandbeam.FrozenNamesTest - read that test before
    // touching this line.
    public static final String CONFIG_GROUP = "lootandbeam";
    public static final int DEFAULT_PRIORITY = 5;
    // Must identify THIS fork, never upstream Loot Lookup: the Plugin Hub disabled a plugin for
    // reusing another plugin's User-Agent, so this string must not contain "loot-lookup".
    public static final String USER_AGENT = RuneLite.USER_AGENT + " (loot-and-beam)";

    public static final Color DEFAULT_COMMON_COLOR = Color.white;
    public static final Color DEFAULT_RARE_COLOR = ColorScheme.BRAND_ORANGE.brighter();
    public static final Color DEFAULT_SUPER_RARE_COLOR = new Color(200, 50, 200);
    // Loot and Beam (N8): the BASE of the gp-value bands - what a row worth less than GpFormat.TIER_WHITE is
    // painted in. 0xFFFF00, the yellow the GAME writes a stack quantity under 100,000 in (verified in
    // injected-client-1.12.37, class op - the ItemComposition one - method bk(int): "<col=ffff00>" below
    // 100000, "<col=ffffff>" below 10000000, "<col=00ff80>" above). From 100k up this panel uses the client's
    // own white and green, so a figure reads here exactly as it reads on a coin stack.
    // It was ColorScheme.GRAND_EXCHANGE_ALCH until N7b and Color.WHITE under N7b's Ground Items bands, neither
    // of which is the language the user reads numbers in. The KEY (priceColor) is frozen; only the default
    // moved - and LootAndBeamPlugin.applyValueColourDefaultOnce (N8b) is what carries it into a profile that
    // still has the old alch colour stored from before N7b.
    public static final Color DEFAULT_PRICE_COLOR = new Color(0xFFFF00);
}
