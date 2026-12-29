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
package com.lootandbeam.lookup.osrswiki;

import com.lootandbeam.lookup.utils.Util;

import java.text.NumberFormat;
import lombok.Getter;
import lombok.Setter;


public class WikiItem {

    private String imageUrl;
    private String name;
    private int quantity;
    private String quantityStr;
    private String rarityStr;
    private double rarity;
    private int exchangePrice;
    private String exchangePriceStr;
    private int alchemyPrice;
    private String alchemyPriceStr;
    /** What hovering over the row adds: how a multiplied rate is made up, and the wiki's footnotes; or null. */
    @Getter @Setter private String note;

    public WikiItem(String imageUrl, String name, int quantity, String quantityStr, String rarityStr, double rarity, int exchangePrice, String exchangePriceStr, int alchemyPrice, String alchemyPriceStr) {
        this.imageUrl = imageUrl;
        this.name = name;
        this.quantity = quantity;
        this.quantityStr = quantityStr;
        this.rarityStr = rarityStr;
        this.rarity = rarity;
        this.exchangePrice = exchangePrice;
        this.exchangePriceStr = exchangePriceStr;
        this.alchemyPrice = alchemyPrice;
        this.alchemyPriceStr = alchemyPriceStr;
    }

    public String getName() {
        return name;
    }

    public int getQuantity() {
        return quantity;
    }

    public String getQuantityStr() {
        return quantityStr;
    }

    public double getRarity() {
        return rarity;
    }

    public String getRarityStr() {
        return rarityStr;
    }
    public int getExchangePrice() {
        return exchangePrice;
    }
	public int getAlchemyPrice() {
		return alchemyPrice;
	}

    public String getImageUrl() {
        return imageUrl;
    }

    public boolean isNoted() {
        return quantityStr.endsWith(" (noted)");
    }

    public String getQuantityLabelText() {
        if (quantityStr.contains("-") || quantityStr.contains(";") || isNoted()) {
            return "x" + quantityStr;
        }
        return quantity > 0 ? "x" + NumberFormat.getNumberInstance().format(quantity) : quantityStr;
    }

    public String getQuantityLabelTextShort() {
        if (isNoted()) {
            return "x" + quantityStr.replaceAll("\\(.*\\)", "(n)").trim();
        }
        if (quantityStr.contains(";")) {
            return "x" + quantityStr;
        }
        return getQuantityValueText();
    }

    public String getQuantityValueText() {
        return quantity > 0 ? "x" + Util.rsFormat(quantity) : "";
    }

    public String getRarityLabelText(boolean percentMode) {
        return rarityLabel(rarityStr, rarity, percentMode, note);
    }

    /** The wiki's own words where they are words or two rates, else the fraction, or the percentage; a star says there is a note. */
    static String rarityLabel(String words, double rarity, boolean percentMode, String note) {
        String label = rarity < 0 || !percentMode && (words.contains(";") || words.equals("Always"))
                ? words : percentMode ? Util.toPercentage(rarity, rarity <= 0.0001 ? 3 : 2)
                : Util.convertDecimalToFraction(rarity);
        return note == null ? label : label + "*";
    }

	public String getExchangePriceLabelText() {
		String priceLabelStr = exchangePrice > 0 ? NumberFormat.getNumberInstance().format(exchangePrice) + "gp" : "Not sold";
		if (name.equals("Nothing")) {
			priceLabelStr = "";
		}
		return priceLabelStr;
	}

	public String getExchangePriceLabelTextFull() {
		if (!name.equals("Nothing") && exchangePriceStr != null
				&& (exchangePriceStr.contains("-") || exchangePriceStr.contains(";"))) {
			return exchangePriceStr + "gp";
		}
		return getExchangePriceLabelText();
	}

	public String getExchangePriceLabelTextScaled() {
		if (exchangePrice <= 0 || name.equals("Nothing")) {
			return getExchangePriceLabelText();
		}
		return Util.rsScaledPrice(exchangePrice);
	}

	public String getAlchemyPriceLabelText() {
		String priceLabelStr = NumberFormat.getNumberInstance().format(alchemyPrice) + "gp";
		if (name.equals("Nothing") || alchemyPrice < 0) {
			priceLabelStr = "";
		}
		return priceLabelStr;
	}

	public String getAlchemyPriceLabelTextFull() {
		if (!name.equals("Nothing") && alchemyPrice >= 0 && alchemyPriceStr != null
				&& (alchemyPriceStr.contains("-") || alchemyPriceStr.contains(";"))) {
			return alchemyPriceStr + "gp";
		}
		return getAlchemyPriceLabelText();
	}

	public String getAlchemyPriceLabelTextScaled() {
		if (alchemyPrice < 0 || name.equals("Nothing")) {
			return getAlchemyPriceLabelText();
		}
		return Util.rsScaledPrice(alchemyPrice);
	}
}
