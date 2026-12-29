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

import net.runelite.client.util.ImageUtil;
import javax.swing.*;
import java.awt.image.BufferedImage;

public class Icons {
    // ImageUtil.loadImageResource -> Class.getResourceAsStream: a leading "/" is an absolute classpath
    // path, anything else resolves relative to the class's own package (com.lootandbeam.lookup.utils).
    // The PNGs are namespaced under com/lootandbeam/lookup/ so they cannot collide with another
    // plugin's resources, hence the absolute prefix rather than upstream's classpath-root "/name.png".
    private static final String RES = "/com/lootandbeam/lookup/";

    final static BufferedImage collapseImg = ImageUtil.loadImageResource(Icons.class, RES + "collapsed.png");
    final static BufferedImage expandedImg = ImageUtil.loadImageResource(Icons.class, RES + "expanded.png");
    final static BufferedImage percentImg = ImageUtil.loadImageResource(Icons.class, RES + "percent.png");
    final static BufferedImage externalLinkImg = ImageUtil.loadImageResource(Icons.class, RES + "external_link.png");
    final static BufferedImage externalLinkImgResize = Util.resizeImg(externalLinkImg, 20, 20);
    final static BufferedImage listImg = ImageUtil.loadImageResource(Icons.class, RES + "list.png");
    final static BufferedImage gridImg = ImageUtil.loadImageResource(Icons.class, RES + "grid.png");
    final static BufferedImage filterImg = ImageUtil.loadImageResource(Icons.class, RES + "filter.png");
    // Loot and Beam (N1): the Drops toolbar's sort toggle - a down arrow beside three bars of decreasing
    // width, drawn for this plugin in the same 25x25 white-on-transparent form as its neighbours above.
    final static BufferedImage sortPriceImg = ImageUtil.loadImageResource(Icons.class, RES + "sort_price.png");

    public static final BufferedImage noteImg = ImageUtil.loadImageResource(Icons.class, RES + "Bank_note.png");

    public static final ImageIcon COLLAPSE_ICON = new ImageIcon(collapseImg);
    public static final ImageIcon EXPAND_ICON = new ImageIcon(expandedImg);
    public static final ImageIcon PERCENT_ICON = new ImageIcon(percentImg);
    public static final ImageIcon PERCENT_ICON_FADED =  new ImageIcon(ImageUtil.alphaOffset(percentImg, -175));

    public static final ImageIcon EXTERNAL_LINK_ICON = new ImageIcon(externalLinkImgResize);
    public static final ImageIcon EXTERNAL_LINK_ICON_HOVER = new ImageIcon(ImageUtil.alphaOffset(externalLinkImgResize, -175));

    public static final ImageIcon LIST_ICON = new ImageIcon(listImg);
    public static final ImageIcon LIST_ICON_HOVER = new ImageIcon(ImageUtil.alphaOffset(listImg, -180));
    public static final ImageIcon LIST_ICON_FADED = new ImageIcon(ImageUtil.alphaOffset(listImg, -220));

    public static final ImageIcon GRID_ICON = new ImageIcon(gridImg);
    public static final ImageIcon GRID_ICON_HOVER = new ImageIcon(ImageUtil.alphaOffset(gridImg, -180));
    public static final ImageIcon GRID_ICON_FADED = new ImageIcon(ImageUtil.alphaOffset(gridImg, -220));

    public static final ImageIcon FILTER_ICON = new ImageIcon(filterImg);
    public static final ImageIcon FILTER_ICON_HOVER = new ImageIcon(ImageUtil.alphaOffset(filterImg, -180));
    public static final ImageIcon FILTER_ICON_FADED = new ImageIcon(ImageUtil.alphaOffset(filterImg, -220));

    // Loot and Beam (N1): lit while the tables are sorted by price, faded while they are in wiki order - the
    // two states of the percent button beside it, and the same -175 fade, so the pair reads as one family.
    public static final ImageIcon SORT_PRICE_ICON = new ImageIcon(sortPriceImg);
    public static final ImageIcon SORT_PRICE_ICON_FADED = new ImageIcon(ImageUtil.alphaOffset(sortPriceImg, -175));

}
