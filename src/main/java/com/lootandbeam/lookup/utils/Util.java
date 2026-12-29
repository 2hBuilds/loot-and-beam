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

import com.lootandbeam.Pictures;
import lombok.extern.slf4j.Slf4j;

import net.runelite.client.RuneLite;
import okhttp3.*;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.text.DecimalFormat;
import java.text.NumberFormat;
import java.util.function.Consumer;

import static com.lootandbeam.lookup.utils.Icons.noteImg;

@Slf4j public class Util {
    /**
     * Loot and Beam (fixes 2026-09-17): the same download with an arm for the ways it can END WITHOUT AN
     * IMAGE (OPEN-ITEMS 1.9). Upstream has only a success callback, so a request that fails, a 404, or bytes
     * Java cannot decode leave whatever the caller put in the picture cell standing - and what every
     * caller puts there is the animated spinner, which then spins for as long as the panel is open.
     *
     * <p>{@code onFailure} is run on the EDT, exactly as {@code callback} is, and at most one of the two ever
     * runs for one request.
     */
    public static void downloadImage(OkHttpClient okHttpClient, String url, Consumer<BufferedImage> callback,
            Runnable onFailure) {
        // Only advertise formats Java itself can decode. The wiki now
        // content-negotiates on Accept and returns WebP for .png URLs whenever the
        // request advertises image/webp. Java has no WebP reader, so the picture
        // is null, the callback never fires, and the item icon spinner spins
        // forever (which also pins CPU). Omitting image/webp makes the wiki fall
        // back to PNG. See https://github.com/donth77/loot-lookup-plugin/issues/50
        Request request = new Request.Builder()
            .url(url)
            .header("User-Agent", Constants.USER_AGENT)
            .header("Accept", "image/png,image/gif,image/jpeg,*/*;q=0.8")
            .header("Referer", "https://oldschool.runescape.wiki/")
            .build();

        okHttpClient.newCall(request).enqueue(new Callback() {
            @Override public void onFailure(Call call, IOException e) {
                log.error("Failed to download image", e);
                // Loot and Beam (fixes 2026-09-17): and the caller is told, so its spinner can come down.
                failed();
            }

            @Override public void onResponse(Call call, Response response) throws IOException {
                try (ResponseBody responseBody = response.body()) {
                    if (!response.isSuccessful()) {
                        // Loot and Beam (fixes 2026-09-17): a 404 is the ordinary way this ends when the
                        // wiki has no file at the name-convention URL (OPEN-ITEMS 1.9).
                        failed();
                        return;
                    }

                    BufferedImage image = Pictures.decode(responseBody.bytes());
                    if (image != null) {
                        SwingUtilities.invokeLater(() -> callback.accept(image));
                    } else {
                        // Bytes Java cannot read as a picture
                        // (e.g. an unexpected WebP response). Leaving this
                        // unlogged makes the icon spin forever with no clue why.
                        log.warn("Could not decode image (unsupported format?) from {} (content-type {})",
                                url, response.header("Content-Type"));
                        failed();
                    }
                }
            }

            /** Loot and Beam (fixes 2026-09-17): the failure arm, on the EDT like the success one. */
            private void failed() {
                SwingUtilities.invokeLater(onFailure);
            }
        });
    }

    public static BufferedImage resizeImg(BufferedImage img, int newW, int newH) {
        int w = img.getWidth();
        int h = img.getHeight();
        BufferedImage dimg = new BufferedImage(newW, newH, img.getType());
        Graphics2D g = dimg.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(img, 0, 0, newW, newH, 0, 0, w, h, null);
        g.dispose();
        return dimg;
    }

    public static BufferedImage resizeImgPerc(Object img, int percent) {
        BufferedImage buff = (BufferedImage) img;
        return resize(buff, buff.getWidth() * percent / 100, buff.getHeight() * percent / 100);
    }

    public static BufferedImage resize(BufferedImage img, int newW, int newH) {
        Image tmp = img.getScaledInstance(newW, newH, Image.SCALE_SMOOTH);
        BufferedImage dimg = new BufferedImage(newW, newH, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2d = dimg.createGraphics();
        g2d.drawImage(tmp, 0, 0, null);
        g2d.dispose();
        return dimg;
    }

    public static BufferedImage getNotedImg(BufferedImage image) {
        BufferedImage target = new BufferedImage(noteImg.getWidth(), noteImg.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = (Graphics2D) target.getGraphics();
        g.drawImage(noteImg, 0, 0, null);

        int drawX = ((noteImg.getWidth()  - image.getWidth()) / 2) + (image.getWidth() / 7);
        int drawY = ((noteImg.getHeight()  - image.getHeight()) / 2) + (image.getHeight() / 7);

        g.drawImage(Util.resizeImgPerc(image, 70), drawX, drawY, null);
        return target;
    }

    public static void showHandCursorOnHover(Component component) {
        component.addMouseListener(new MouseAdapter() {
            @Override public void mouseEntered(MouseEvent evt) {
                evt.getComponent().setCursor(new Cursor(Cursor.HAND_CURSOR));
            }

            @Override public void mouseExited(MouseEvent evt) {
                evt.getComponent().setCursor(new Cursor(Cursor.DEFAULT_CURSOR));
            }
        });
    }

    public static String colorToHex(Color color) {
        return "#" + Integer.toHexString(color.getRGB()).substring(2);
    }

    public static int getStringWidth(Font font, String text) {
        FontMetrics fm = new JLabel().getFontMetrics(font);
        return fm.stringWidth(text);
    }

    public static String fitText(Font font, String[] candidates, int availableWidth) {
        FontMetrics fm = new JLabel().getFontMetrics(font);
        for (String text : candidates) {
            if (fm.stringWidth(text) <= availableWidth) {
                return text;
            }
        }
        return candidates[candidates.length - 1];
    }

    public static String truncateToFit(Font font, String text, int availableWidth) {
        FontMetrics fm = new JLabel().getFontMetrics(font);
        if (fm.stringWidth(text) <= availableWidth) return text;

        String ellipsis = "\u2026";
        int ellipsisWidth = fm.stringWidth(ellipsis);
        for (int i = text.length() - 1; i > 0; i--) {
            if (fm.stringWidth(text.substring(0, i)) + ellipsisWidth <= availableWidth) {
                return text.substring(0, i) + ellipsis;
            }
        }
        return ellipsis;
    }

    public static String rsFormat(double number) {
        int power;
        String suffix = " KMBT";
        String formattedNumber = "";

        NumberFormat formatter = new DecimalFormat("#,###.#");
        power = (int) StrictMath.log10(number);
        number = number / (Math.pow(10, (power / 3) * 3));
        formattedNumber = formatter.format(number);
        formattedNumber = formattedNumber + suffix.charAt(power / 3);
        return formattedNumber.length() > 4 ? formattedNumber.replaceAll("\\.[0-9]+", "") : formattedNumber;
    }

    /**
     * Scales a GP value into a consistent value-based label for the list view:
     * values under 10,000 show with full comma-separated precision and a
     * "gp" suffix, 10k-999k show as "NK", 1M-999M as "NM", and 1B and above
     * as "NB", matching the in-game stack shorthand. Trailing ".0" is
     * suppressed so round values render as "10K" and "1M" rather than
     * "10.0K" / "1.0M". Values that round up to the next tier at the
     * boundary (e.g. 999,950 would otherwise format as "1000K") get promoted
     * to the next tier so they render as "1M".
     */
    public static String rsScaledPrice(long value) {
        if (value < 0) {
            return "-" + rsScaledPrice(-value);
        }
        if (value < 10_000) {
            return NumberFormat.getNumberInstance().format(value) + "gp";
        }
        long[] divisors = {1_000L, 1_000_000L, 1_000_000_000L};
        String[] suffixes = {"K", "M", "B"};
        int tier;
        if (value >= divisors[2]) {
            tier = 2;
        } else if (value >= divisors[1]) {
            tier = 1;
        } else {
            tier = 0;
        }
        long roundedTenths = Math.round(value * 10.0 / divisors[tier]);
        // If rounding carries to 1000.0 at this tier, promote to the next
        if (roundedTenths >= 10_000 && tier < divisors.length - 1) {
            tier++;
            roundedTenths = Math.round(value * 10.0 / divisors[tier]);
        }
        double scaled = roundedTenths / 10.0;
        DecimalFormat df = new DecimalFormat("#.#");
        return df.format(scaled) + suffixes[tier];
    }

    public static String toPercentage(double n, int digits) {
        return String.format("%." + digits + "f", n * 100) + "%";
    }

    /** A row's tool tip: the whole name when the row cuts it short, then the wiki's footnotes; null for neither. */
    public static String rowTip(String name, String note) {
        return note == null ? name : "<html>" + (name == null ? "" : name + "<br>") + noteHtml(note) + "</html>";
    }

    /** Footnotes for a tool tip: wrapped, and never read as markup. */
    public static String noteHtml(String note) {
        return "<div style='width: 180px'>* " + note.replace("&", "&amp;").replace("<", "&lt;") + "</div>";
    }

    public static String convertDecimalToFraction(double x) {
        if (x < 0) {
            return "-" + convertDecimalToFraction(-x);
        }

        double tolerance = 1.0E-6;
        double h1 = 1;
        double h2 = 0;
        double k1 = 0;
        double k2 = 1;
        double b = x;
        do {
            double a = Math.floor(b);
            double aux = h1;
            h1 = a * h1 + h2;
            h2 = aux;
            aux = k1;
            k1 = a * k1 + k2;
            k2 = aux;
            b = 1 / (b - a);
        } while (Math.abs(x - h1 / k1) > x * tolerance);

        int h1Int = (int) h1;
        int k1Int = (int) k1;

        double denom = k1 / h1;

        int denomInt = k1Int / h1Int;

        String denomStr = String.valueOf(Math.round(denom * 100.0) / 100.0);
        if (Math.floor(denom) == denom) {
            denomStr = String.valueOf(denomInt);
        }

        return 1 + "/" + denomStr;
    }
}