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

import com.lootandbeam.lookup.osrswiki.Html.Element;
// Loot and Beam (fixes 2026-09-17): the item name goes into a query string, and a picture's file name comes
// back out of a URL path - see getItemWikiUrl (OPEN-ITEMS 1.11) and imageFileName (1.10).
import java.io.UnsupportedEncodingException;
// Loot and Beam (hub 2026-09-17): export finding F6 reads a scraped src's host - see wikiHostedUrl.
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
import java.text.ParseException;
import java.util.*;

import com.lootandbeam.lookup.utils.Constants;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.gameval.NpcID;

@Slf4j public class WikiScraper {
    private final static String baseUrl = "https://oldschool.runescape.wiki";
    private final static String baseWikiUrl = baseUrl + "/w/";
    private final static String baseWikiLookupUrl = baseWikiUrl + "Special:Lookup";

    /** Loot and Beam (N6c): the tags a section heading can be written as - see {@link #headingTextOf}. */
    private final static Set<String> headingTags =
            new HashSet<>(Arrays.asList("h1", "h2", "h3", "h4", "h5", "h6"));

    // Loot and Beam: the parsed page was a static field, so two lookups running at once (a right-click while
    // an earlier search is still parsing) read each other's document. It is a local now, passed down.

    /**
     * Loot and Beam: the whole page parse, lifted out of the completion callback so it can be run over a
     * fixture in a test and so that nothing it does can leave the caller's future hanging.
     *
     * <p>Never throws: a page shape the parser has not met answers with no sections and a warn in the log,
     * which the panel shows as the search box's error icon - the same outcome as a page with no drop tables.
     */
    public static DropTableSection[] parseDropTables(String responseHTML, String monsterName, int monsterId) {
        try {
            return parseSections(responseHTML, monsterName, monsterId);
        } catch (RuntimeException e) {
            log.warn("Failed to parse the wiki page for monster '{}' (ID: {}); showing no drop tables",
                    monsterName, monsterId, e);
            return new DropTableSection[0];
        }
    }

    // Loot and Beam: upstream's parse, moved out of the completion callback as it stood. The only changes
    // inside it are the local Document and the document handed to getTableItems.
    private static DropTableSection[] parseSections(String responseHTML, String monsterName, int monsterId) {
        List<DropTableSection> dropTableSections = new ArrayList<>();

        Element doc = Html.parse(responseHTML);

        // Wiki structure: Headers are now direct h2/h3/h4 elements (no longer wrapped
        // in span.mw-headline)
        List<Element> tableHeaders = doc.select("h2, h3, h4");

        Boolean parseDropTableSection = false;
        DropTableSection currDropTableSection = new DropTableSection();
        Map<String, WikiItem[]> currDropTable = new LinkedHashMap<>();

        for (Element tableHeader : tableHeaders) {
            String tableHeaderText = tableHeader.text();
            String monsterNameLC = monsterName.toLowerCase();

            // --- Handle edge cases for specific pages ---
            if (monsterNameLC.equals("hespori") && tableHeaderText.equals("Main table"))
                continue;
            if (monsterNameLC.equals("chaos elemental") && tableHeaderText.equals("Major drops"))
                continue;
            if (monsterNameLC.equals("cyclops") && tableHeaderText.equals("Drops"))
                continue;
            if (monsterNameLC.equals("gorak") && tableHeaderText.equals("Drops"))
                continue;
            if (monsterNameLC.equals("undead druid") && tableHeaderText.equals("Seeds")) {
                continue;
            }
            // ---

            String tableHeaderTextLower = tableHeaderText.toLowerCase();
            Boolean isDropsTableHeader = tableHeaderTextLower.contains("drop")
                    || tableHeaderTextLower.contains("levels")
                    || tableHeaderTextLower.contains("reward")
                    || tableHeaderTextLower.contains("pickpocket")
                    || tableHeaderTextLower.contains("hunter info")
                    || isDropsHeaderForEdgeCases(monsterName, tableHeaderText);
            Boolean isPickpocketLootHeader = tableHeaderTextLower.contains("loot");
            // An h3 whose heading is a variant "X drops" label (e.g.
            // "Wilderness Slayer Cave drops" on Jelly) is promoted to a
            // new primary drop table so its h4 children get a fresh map
            // and don't collide with an earlier variant's section keys.
            // Only promote once the current drop table already has
            // entries, so a leading h3 like Chaos Elemental's "Minor
            // drops" stays as a section of the parent h2.
            Boolean isSubDropsSection = tableHeaderTextLower.endsWith(" drops")
                    || tableHeaderTextLower.equals("drops");
            Boolean parseH3Primary = isPickpocketLootHeader
                    || (isSubDropsSection && !currDropTable.isEmpty())
                    || parseH3PrimaryForEdgeCases(monsterName);

            // Since we're selecting h2/h3/h4 directly now, check the element's tag name
            String tagName = tableHeader.tagName().toLowerCase();
            Boolean isParentH2 = tagName.equals("h2");
            Boolean isParentH3 = tagName.equals("h3");
            Boolean isParentH4 = tagName.equals("h4");

            // --- Handle edge cases for specific pages ---
            if (isParentH3 && tableHeaderText.equals("Regular drops")) {
                continue;
            }
            // ---

            if (isParentH2 || (parseH3Primary && isParentH3)) {
                if (!currDropTable.isEmpty()) {
                    // reset section
                    currDropTableSection.setTable(currDropTable);
                    dropTableSections.add(currDropTableSection);

                    currDropTable = new LinkedHashMap<>();
                    currDropTableSection = new DropTableSection();
                }

                if (isDropsTableHeader || isPickpocketLootHeader) {
                    // new section
                    parseDropTableSection = true;
                    currDropTableSection.setHeader(tableHeaderText);

                    // Some pages (e.g. Elf (Thieving)) put a single flat
                    // item-drops table directly under the section heading
                    // with no h4 sub-headings. Look for one here so it
                    // doesn't get silently dropped.
                    Element directTable = findNextDropTable(tableHeader);
                    if (directTable != null) {
                        WikiItem[] directRows = getTableItemsFromElement(directTable);
                        if (directRows.length > 0 && !currDropTable.containsKey(tableHeaderText)) {
                            currDropTable.put(tableHeaderText, directRows);
                        }
                    }
                } else {
                    parseDropTableSection = false;
                }
            } else if (parseDropTableSection && (isParentH3 || isParentH4)) {
                Element foundTable = findNextDropTable(tableHeader);

                WikiItem[] tableRows = new WikiItem[0];
                if (foundTable != null) {
                    tableRows = getTableItemsFromElement(foundTable);
                }

                if (tableRows.length > 0 && !currDropTable.containsKey(tableHeaderText)) {
                    currDropTable.put(tableHeaderText, tableRows);
                }
            }
        }

        if (!currDropTable.isEmpty()) {
            currDropTableSection.setTable(currDropTable);
            dropTableSections.add(currDropTableSection);
        }

        if (dropTableSections.isEmpty()) {
            tableHeaders = doc.select("h2 span.mw-headline");

            if (!tableHeaders.isEmpty()) {
                WikiItem[] tableRows = getTableItems(doc, 0, "h2 ~ table.item-drops");
                if (tableRows.length > 0) {
                    currDropTable = new LinkedHashMap<>();
                    currDropTable.put("Drops", tableRows);
                    dropTableSections.add(new DropTableSection("Drops", currDropTable));
                }
            }
        }

        DropTableSection[] result = dropTableSections.toArray(new DropTableSection[dropTableSections.size()]);

        if (result.length == 0) {
            log.warn(
                    "No drop tables found for monster '{}' (ID: {}). Check if the wiki page exists or has a different format.",
                    monsterName, monsterId);
        } else {
            // Loot and Beam (hub 2026-09-17), export finding F5: debug, not INFO.
            log.debug("Found {} drop table section(s) for monster '{}'", result.length, monsterName);
        }

        return result;
    }

    /**
     * Walks forward up to 5 siblings from a section heading looking for the
     * next {@code table.item-drops}. Stops when it hits another heading wrapper
     * so the search can't wander into a sibling section and mis-attribute
     * that section's table to the current heading.
     */
    private static Element findNextDropTable(Element tableHeader) {
        // Headers are wrapped in <div class="mw-heading mw-headingN">
        // We need to search from the wrapper div's siblings, not the header's siblings
        Element searchStart = tableHeader;
        Element parent = tableHeader.parent();
        if (parent != null && parent.hasClass("mw-heading")) {
            searchStart = parent;
        }

        Element searchElement = searchStart.nextElementSibling();
        int searchDepth = 0;
        while (searchElement != null && searchDepth < 5) {
            if (searchElement.hasClass("mw-heading")) {
                return null;
            }
            String tag = searchElement.tagName().toLowerCase();
            if (tag.equals("h2") || tag.equals("h3") || tag.equals("h4")) {
                return null;
            }

            if (tag.equals("table") && searchElement.hasClass("item-drops")) {
                return searchElement;
            }

            List<Element> tablesInside = searchElement.select("table.item-drops");
            if (!tablesInside.isEmpty()) {
                return tablesInside.get(0);
            }

            searchElement = searchElement.nextElementSibling();
            searchDepth++;
        }
        return null;
    }

    // Loot and Beam: takes the document it is to read (it used to read the static field).
    // Loot and Beam (hub 2026-09-17): the selection, then the one row reader both entry points share.
    private static WikiItem[] getTableItems(Element doc, int tableIndex, String selector) {
        List<Element> dropTables = doc.select(selector);
        return dropTables.size() > tableIndex
                ? getTableItemsFromElement(dropTables.get(tableIndex))
                : new WikiItem[0];
    }

    private static WikiItem[] getTableItemsFromElement(Element table) {
        List<WikiItem> wikiItems = new ArrayList<>();
        List<Element> dropTableRows = table.select("tbody tr");

        for (Element dropTableRow : dropTableRows) {
            String[] lootRow = new String[6];
            List<Element> dropTableCells = dropTableRow.select("td");
            int index = 1;

            for (Element dropTableCell : dropTableCells) {
                String cellContent = dropTableCell.text();
                List<Element> images = dropTableCell.select("img");

                if (images.size() != 0) {
                    String imageSource = images.get(0).attr("src");
                    if (!imageSource.isEmpty()) {
                        lootRow[0] = baseUrl + imageSource;
                    }
                }

                if (cellContent != null && !cellContent.isEmpty() && index < 6) {
                    cellContent = filterTableContent(cellContent);
                    lootRow[index] = cellContent;
                    index++;
                }
            }

            if (lootRow[0] != null) {
                WikiItem wikiItem = parseRow(lootRow);
                wikiItem.setNote(noteOf(dropTableRow, wikiItem.getNote()));
                wikiItems.add(wikiItem);
            }
        }

        WikiItem[] result = new WikiItem[wikiItems.size()];
        return wikiItems.toArray(result);
    }

    public static WikiItem parseRow(String[] row) {
        String imageUrl = "";
        String name = "";

        double rarity = -1;
        String rarityStr = "";

        int quantity = 0;
        String quantityStr = "";
        int exchangePrice = -1;
        String exchangePriceStr = null;
        int alchemyPrice = -1;
        String alchemyPriceStr = null;

        if (row.length > 4) {
            imageUrl = row[0];
            name = row[1];
            if (name.endsWith("(m)")) {
                // (m) indicates members only, remove because it's not part of actual item name
                name = name.substring(0, name.length() - 3);
            }

            NumberFormat nf = NumberFormat.getNumberInstance();

            quantityStr = row[2];
            quantityStr = quantityStr.replaceAll("–", "-").replace('\u00A0', ' ').trim();
            try {
                String[] quantityStrs = quantityStr.replaceAll("\\s+", "").split("[-;]");
                String firstQuantityStr = quantityStrs.length > 0 ? quantityStrs[0] : null;
                quantity = nf.parse(firstQuantityStr).intValue();
            } catch (ParseException e) {
            }

            rarityStr = row[3];
            if (rarityStr.startsWith("~")) {
                rarityStr = rarityStr.substring(1);
            }

            try {
                String[] rarityStrs = rarityStr.replaceAll("\\s+", "").split(";");
                String firstRarityStr = rarityStrs.length > 0 ? rarityStrs[0] : null;

                if (firstRarityStr != null) {
                    // "2 × 1/1,024" is two rolls a kill, 1/512 in all, which is how the wiki sorts it too
                    double rolls = 1;
                    int times = firstRarityStr.indexOf('×');
                    if (times > 0) {
                        rolls = nf.parse(firstRarityStr.substring(0, times)).doubleValue();
                        firstRarityStr = firstRarityStr.substring(times + 1).replace("~", "");
                    }
                    if (firstRarityStr.equals("Always")) {
                        rarity = 1.0;
                    } else {
                        String[] fraction = firstRarityStr.split("/");
                        if (fraction.length > 1) {
                            double numer = nf.parse(fraction[0]).doubleValue();
                            double denom = nf.parse(fraction[1]).doubleValue();
                            rarity = Math.min(1, rolls * numer / denom);
                        }

                    }
                }
            } catch (ParseException ex) {
            }

            // Loot and Beam: both price parses moved INSIDE their null guards. A row with no price cell
            // leaves row[4]/row[5] null, and NumberFormat.parse(null) throws NullPointerException, not
            // the ParseException these catch - so one such row killed the parse of the whole page.
            if (row[4] != null) {
                exchangePriceStr = row[4].replaceAll("–", "-").replace('\u00A0', ' ').trim();
                try {
                    exchangePrice = nf.parse(row[4]).intValue();
                } catch (ParseException ex) {
                }
            }
            if (row[5] != null) {
                alchemyPriceStr = row[5].replaceAll("–", "-").replace('\u00A0', ' ').trim();
                try {
                    alchemyPrice = nf.parse(row[5]).intValue();
                } catch (ParseException ex) {
                }
            }
        }
        WikiItem item = new WikiItem(imageUrl, name, quantity, quantityStr, rarityStr, rarity, exchangePrice, exchangePriceStr, alchemyPrice, alchemyPriceStr);
        if (rarity >= 0 && rarityStr.contains(" × ")) {
            item.setNote("The wiki's rate is " + rarityStr + ": " + rarityStr.split(" ")[0] + " rolls each time.");
        }
        return item;
    }

    public static String filterTableContent(String cellContent) {
        return cellContent.replaceAll("\\[.*\\]", "");
    }

    public static String getWikiUrl(String itemOrMonsterName) {
        String sanitizedName = sanitizeName(itemOrMonsterName);
        return baseWikiUrl + sanitizedName;
    }

    public static String getWikiUrlWithId(String monsterName, int id) {
        String sanitizedName = sanitizeName(monsterName);
        // --- Handle edge cases for specific pages ---
        if (id == NpcID.GARGBOSS_DUSK_PHASE1_DEFENSIVE || id == NpcID.GARGBOSS_DAWN_PHASE1) {
            // Redirect Dusk and Dawn to Grotesque Guardians page
            id = -1;
            sanitizedName = "Grotesque_Guardians";
        }
        // When sanitizeName has rewritten the monster name to a different target page,
        // zero the NPC id so Special:Lookup resolves by the rewritten name rather than
        // the original NPC, matching the Dusk/Dawn pattern above.
        String monsterNameLC = monsterName.toLowerCase();
        if (monsterNameLC.equals("blood moon") || monsterNameLC.equals("blue moon")
                || monsterNameLC.equals("eclipse moon")) {
            id = -1;
        }
        // ---
        return baseWikiLookupUrl + "?type=npc&id=" + String.valueOf(id) + "&name=" + sanitizedName;
    }

    public static String getWikiUrlForDrops(String monsterName, String anchorText, int monsterId) {
        if (monsterId > -1) {
            return getWikiUrlWithId(monsterName, monsterId);
        }
        String anchorStr = "Drops";
        if (anchorText != null) {
            anchorStr = anchorText.replaceAll("\\s+", "_");
        }
        // No NPC id (manual search): resolve through Special:Lookup, which matches
        // the name case-insensitively. A direct /w/ URL only auto-capitalizes the
        // first letter, so multi-word pages like "Eldric the Ice King" 404. The
        // browser carries the #section fragment across the redirect to the page.
        return getWikiUrlWithId(monsterName, monsterId) + "#" + anchorStr;
    }

    public static String sanitizeName(String name) {
        // --- Handle edge cases for specific pages ---
        if (name.equalsIgnoreCase("tzhaar-mej")) {
            name = "tzhaar-mej (monster)";
        }
        if (name.equalsIgnoreCase("dusk") || name.equalsIgnoreCase("dawn")) {
            name = "grotesque guardians";
        }
        // Moons of Peril: individual boss pages have no drop tables; loot lives on Lunar Chest
        if (name.equalsIgnoreCase("blood moon") || name.equalsIgnoreCase("blue moon")
                || name.equalsIgnoreCase("eclipse moon")) {
            name = "lunar chest";
        }
        // DT2: Awakened variants don't have separate wiki pages; they share the base boss page
        if (name.toLowerCase().matches("^awakened\\s+(vardorvis|duke sucellus|(the\\s+)?leviathan|(the\\s+)?whisperer)$")) {
            name = name.replaceAll("(?i)^awakened\\s+", "");
        }
        // ---
        name = name.trim().toLowerCase().replaceAll("\\s+", "_");
        return name.substring(0, 1).toUpperCase() + name.substring(1);
    }

    public static Boolean isDropsHeaderForEdgeCases(String monsterName, String tableHeaderText) {
        String monsterNameLC = monsterName.toLowerCase();
        String tableHeaderTextLower = tableHeaderText.toLowerCase();
        return (monsterNameLC.equals("cyclops") && (tableHeaderTextLower.contains("warriors' guild") ||
                tableHeaderText.equals("Ardougne Zoo")))
                || (monsterNameLC.equals("vampyre juvinate") &&
                        tableHeaderTextLower.equals("returning a juvinate to human"));
    }

    public static Boolean parseH3PrimaryForEdgeCases(String monsterName) {
        String monsterNameLC = monsterName.toLowerCase();
        return monsterNameLC.equals("cyclops");
    }

    // ------------------------------------------------------------------------------------------------
    // Loot and Beam (N6): the other direction. Everything above answers "what does this monster drop";
    // everything below answers "what drops this item", off the item page's own sources table. It is a NEW
    // entry point beside the monster path, which is untouched: the request, the User-Agent and the
    // never-leave-the-future-hanging rule are the same ones, reused.
    // ------------------------------------------------------------------------------------------------

    /**
     * Loot and Beam (N6c): the item page's sources table, as it is served today.
     *
     * <p><b>The live shape</b>, read off oldschool.runescape.wiki on 2026-09-13 (Draconic visage, Bones and
     * Cadava potion, through {@code api.php?action=parse}). The section heading is
     * {@code <div class="mw-heading mw-heading2"><h2 id="Item_sources">Item sources</h2>...</div>} - note
     * "Item sources", NOT the "Drop sources" the contract calls it - and the table under it is
     * <pre>&lt;table class="wikitable sortable filterable item-drops align-center-2 align-center-3 align-center-4 autosort=4,a"&gt;</pre>
     * whose header row is
     * <pre>&lt;th class="drop-disp-btn btn-first"&gt;Source&lt;/th&gt;&lt;th&gt;Level&lt;/th&gt;&lt;th&gt;Quantity&lt;/th&gt;&lt;th class="drops-rarity-header"&gt;Rarity&lt;/th&gt;&lt;th class="leagues-global-flag"&gt;League region&lt;/th&gt;</pre>
     * That last column only exists while a league is running, which is exactly why this parser reads its
     * columns BY HEADER TEXT and finds its table by the headers rather than by the class list or the heading
     * wording: three things the wiki changes without warning (it renamed the section once already), one
     * thing it cannot change without changing what the table means.
     *
     * <p><b>One table, or one per variant</b>: a dosed item (and any other page whose infobox switches
     * between variants) carries one h3 + one table per variant under that single "Item sources" h2, so the
     * table to read is the one headed with the name that was searched for - see
     * {@link #pickItemSourcesTable}.
     *
     * <p><b>A row</b>: {@code <td><a href="/w/Vorkath#Post-quest" title="Vorkath">Vorkath <span
     * class="beast-version">Post-quest</span></a></td>}, then a level cell carrying the number, a combat
     * icon and sometimes several levels ({@code <td data-sort-value="76">76; 81 <span
     * class="drops-combat">...}) or nothing at all, then the quantity, then
     * {@code <td data-sort-value="10000" class="table-bg-red"><span data-drop-fraction="1/10,000"
     * data-drop-percent="0.01">1/10,000</span></td>} or a plain {@code <span>Always</span>}. The quantity
     * and the rarity go through {@link #parseRow}, the fork's own cell parser, so a source row and a drop
     * row read "1/10,000" and "Always" into the same numbers.
     *
     * <p><b>The cap</b>: a long list is capped by the wiki itself, which prints
     * {@code <div class="seealso">For an exhaustive list of all known sources for this item, see
     * <span class="plainlinks"><a class="text" href="...RuneScape:Autolists/full#page=Bones&type=dropsrdt">here</a></span>.</div>}
     * above the table (Bones: 89 rows and this note). The parser takes the rows the page carries and records
     * the note in {@link DropSource.Table#hasMoreNote()}.
     *
     * <p>Never throws, for the reason {@link #parseDropTables} does not: the panel disables its search box
     * until the lookup completes.
     */
    public static DropSource.Table parseItemSources(String responseHTML, String itemName) {
        try {
            return parseSources(responseHTML, itemName);
        } catch (RuntimeException e) {
            log.warn("Failed to parse the wiki page for item '{}'; showing no sources", itemName, e);
            return DropSource.Table.EMPTY;
        }
    }

    private static DropSource.Table parseSources(String responseHTML, String itemName) {
        if (responseHTML == null || responseHTML.isEmpty()) {
            return DropSource.Table.EMPTY;
        }

        Element doc = Html.parse(responseHTML);
        List<Element> tables = findItemSourcesTables(doc);
        Element table = pickItemSourcesTable(tables, itemName);
        if (table == null) {
            // Loot and Beam (fixes 2026-09-17), OPEN-ITEMS 1.18(b): a lookup's own progress is debug. A plain
            // click in the search box re-fires this whole path, and three INFO lines per click is the
            // plugin's log talking over everything else in the client's.
            log.debug("No sources table on the wiki page for item '{}'", itemName);
            // The page can still be a real item page with a picture and simply nothing that drops it (a
            // quest item), so the picture is worth keeping even when there is not a single row.
            return new DropSource.Table(new DropSource[0], null, findInfoboxImageUrl(doc, itemName));
        }

        int[] columns = columnsOf(table);
        if (columns == null) {
            log.warn("The sources table for item '{}' has no Source/Rarity headers this parser knows", itemName);
            return new DropSource.Table(new DropSource[0], null, findInfoboxImageUrl(doc, itemName));
        }

        List<DropSource> sources = new ArrayList<>();
        for (Element row : rowsOf(table)) {
            DropSource source = parseSourceRow(row, columns);
            if (source != null) {
                sources.add(source);
            }
        }

        DropSource.Table result = new DropSource.Table(sources.toArray(new DropSource[0]),
                moreSourcesUrlFor(doc, table, tables.size()), findInfoboxImageUrl(doc, itemName));
        // Loot and Beam (fixes 2026-09-17), OPEN-ITEMS 1.18(b): debug, for the reason above.
        log.debug("Found {} source(s) for item '{}'{}", result.getSources().length, itemName,
                result.hasMoreNote() ? " (the page says its list is not exhaustive)" : "");
        return result;
    }

    /**
     * The page's sources tables, found by what their headers say rather than by the section they sit in:
     * every table whose header row has both a Source and a Rarity column, in document order. (The drop
     * tables of a MONSTER page have an Item column, not a Source column, so nothing here can pick one up by
     * mistake.)
     *
     * <p>An item page does NOT have exactly one, which is what this parser first assumed. A dosed or
     * otherwise variant item - every potion, and pages like Ring of dueling - puts ONE "Item sources" h2 on
     * the page and then one h3 + one table PER VARIANT under it (Prayer potion(4), read live 2026-09-13:
     * four tables, headed Prayer potion(1) to (4)). {@link #pickItemSourcesTable} chooses between them.
     */
    private static List<Element> findItemSourcesTables(Element doc) {
        List<Element> tables = new ArrayList<>();
        for (Element table : doc.select("table.item-drops, table.wikitable")) {
            if (columnsOf(table) != null) {
                tables.add(table);
            }
        }
        return tables;
    }

    /**
     * The one of them the user asked for: the table whose own h3 names the item, so "Prayer potion(4)" shows
     * what drops the 4-dose and not what drops the 1-dose. Null when the page carries none.
     *
     * <p>A page with a single table is that table whatever its heading says - which keeps every ordinary
     * item page reading exactly as it did. Where several tables stand and none is headed with the name that
     * was searched for (Ring of dueling(8): the page carries tables for (1), (3) and (4) only), the first is
     * shown, as it was before this choice existed, and the mismatch is logged.
     */
    private static Element pickItemSourcesTable(List<Element> tables, String itemName) {
        if (tables.isEmpty()) {
            return null;
        }
        if (tables.size() == 1) {
            return tables.get(0);
        }

        String wanted = normalisedHeading(itemName);
        if (!wanted.isEmpty()) {
            for (Element table : tables) {
                String heading = headingAbove(table);
                if (heading != null && normalisedHeading(heading).equals(wanted)) {
                    return table;
                }
            }
        }

        log.warn("The wiki page carries {} sources tables and none is headed '{}'; showing the first, which "
                + "is headed '{}'", tables.size(), itemName, headingAbove(tables.get(0)));
        return tables.get(0);
    }

    /**
     * The heading a table stands under, or null when it stands under none within reach. Walked backwards
     * over the table's own siblings - the heading is a SIBLING of the table, wrapped in
     * {@code <div class="mw-heading mw-headingN">}, the same shape {@link #findNextDropTable} walks forwards
     * over - and stopped after a few steps so it cannot climb out of its own section into the one above.
     */
    private static String headingAbove(Element table) {
        Element sibling = table.previousElementSibling();
        for (int steps = 0; sibling != null && steps < 6; steps++) {
            String heading = headingTextOf(sibling);
            if (heading != null) {
                return heading;
            }
            sibling = sibling.previousElementSibling();
        }
        return null;
    }

    /**
     * The words of a heading element, or null when the element is not one. Both shapes the wiki has served:
     * today's {@code <div class="mw-heading"><h3>Name</h3><span class="mw-editsection">...</span></div>} and
     * the older bare {@code <h3><span class="mw-headline">Name</span>...</h3>}, whose "[edit]" links must
     * not end up part of the name.
     */
    private static String headingTextOf(Element element) {
        Element heading = null;
        if (element.hasClass("mw-heading")) {
            heading = element.selectFirst("h1, h2, h3, h4, h5, h6");
        } else if (headingTags.contains(element.tagName().toLowerCase())) {
            heading = element;
        }
        if (heading == null) {
            return null;
        }
        Element headline = heading.selectFirst("span.mw-headline");
        return (headline != null ? headline.text() : heading.text()).trim();
    }

    /** A name compared the way the wiki writes it: trimmed, its runs of spaces collapsed, case ignored. */
    private static String normalisedHeading(String name) {
        return name == null ? "" : name.trim().toLowerCase().replaceAll("\\s+", " ");
    }

    /**
     * The "there are more of these" note belonging to the table being shown.
     *
     * <p>A page with one sources table has at most one note and it is found wherever it sits, which is how
     * every page this parser has met reads. A page with one table PER VARIANT can only honestly use a note
     * inside the chosen variant's own section: a note above another dose says nothing about this one, and
     * printing it would tell the user this list is capped when it is whole.
     */
    private static String moreSourcesUrlFor(Element doc, Element table, int tableCount) {
        if (tableCount <= 1) {
            return findMoreSourcesUrl(doc);
        }
        Element sibling = table.previousElementSibling();
        for (int steps = 0; sibling != null && steps < 6; steps++) {
            if (headingTextOf(sibling) != null) {
                return null;
            }
            if (sibling.hasClass("seealso")) {
                String url = moreSourcesUrl(sibling);
                if (url != null) {
                    return url;
                }
            }
            sibling = sibling.previousElementSibling();
        }
        return null;
    }

    /**
     * {@code {source, level, quantity, rarity}} column indexes read off the header row, or null when this is
     * not a sources table. Level and quantity may be -1 (a column the page did not print); source and rarity
     * may not - without them there is nothing to show.
     */
    private static int[] columnsOf(Element table) {
        Element headerRow = null;
        for (Element row : rowsOf(table)) {
            if (!row.select("th").isEmpty()) {
                headerRow = row;
                break;
            }
        }
        if (headerRow == null) {
            return null;
        }

        int[] columns = {-1, -1, -1, -1};
        int index = 0;
        for (Element cell : headerRow.children()) {
            String tag = cell.tagName().toLowerCase();
            if (!tag.equals("th") && !tag.equals("td")) {
                continue;
            }
            String text = cell.text().trim().toLowerCase();
            if (text.equals("source") && columns[0] < 0) {
                columns[0] = index;
            } else if (text.equals("level") && columns[1] < 0) {
                columns[1] = index;
            } else if (text.equals("quantity") && columns[2] < 0) {
                columns[2] = index;
            } else if (text.equals("rarity") && columns[3] < 0) {
                columns[3] = index;
            }
            index++;
        }
        return columns[0] >= 0 && columns[3] >= 0 ? columns : null;
    }

    /**
     * The table's own rows. Walked by hand rather than with a {@code tbody tr} selector because the wiki
     * writes the tbody but a page need not, and because a descendant selector would also collect the
     * rows of a table nested inside a cell.
     */
    private static List<Element> rowsOf(Element table) {
        List<Element> rows = new ArrayList<>();
        for (Element child : table.children()) {
            String tag = child.tagName().toLowerCase();
            if (tag.equals("tr")) {
                rows.add(child);
            } else if (tag.equals("tbody") || tag.equals("thead") || tag.equals("tfoot")) {
                for (Element row : child.children()) {
                    if (row.tagName().equalsIgnoreCase("tr")) {
                        rows.add(row);
                    }
                }
            }
        }
        return rows;
    }

    /** One row of the sources table, or null when the row is a header, a spacer or has no source name. */
    private static DropSource parseSourceRow(Element row, int[] columns) {
        List<Element> cells = new ArrayList<>();
        for (Element cell : row.children()) {
            if (cell.tagName().equalsIgnoreCase("td")) {
                cells.add(cell);
            }
        }
        if (cells.size() <= columns[0] || cells.size() <= columns[3]) {
            return null;
        }

        Element sourceCell = cells.get(columns[0]);
        // The version label lives INSIDE the link, so it comes out before the name is read - see
        // DropSource#getSourceVersion for why the two are kept apart. The document is this parse's own.
        String version = "";
        Element versionSpan = sourceCell.selectFirst("span.beast-version");
        if (versionSpan != null) {
            version = cellText(versionSpan.text());
            versionSpan.remove();
        }
        Element link = sourceCell.selectFirst("a");
        String name = cellText(link != null ? link.text() : sourceCell.text());
        if (name.isEmpty()) {
            return null;
        }

        String level = cellAt(cells, columns[1]);
        String quantity = cellAt(cells, columns[2]);
        String rarity = cellAt(cells, columns[3]);

        // The fork's own cell parser, so "1/10,000", "Always" and "1-5" mean here exactly what they mean on
        // a drop row. row[0] is the image column, which a sources table does not have.
        WikiItem parsed = parseRow(new String[]{"", name, quantity, rarity, null, null});
        DropSource source = new DropSource(name, version, level, parsed.getQuantityStr(), parsed.getRarityStr(),
                parsed.getRarity());
        source.setNote(noteOf(row, parsed.getNote()));
        return source;
    }

    /** {@code first}, then what the row's footnotes say; null for neither. Sources of a claim are left out. */
    private static String noteOf(Element row, String first) {
        List<String> notes = new ArrayList<>();
        if (first != null) {
            notes.add(first);
        }
        List<Element> marks = row.select("sup.reference a");
        if (!marks.isEmpty()) {
            Element page = row;
            while (page.parent() != null) {
                page = page.parent();
            }
            Set<String> ids = new HashSet<>();
            for (Element mark : marks) {
                ids.add(mark.attr("href"));
            }
            for (Element entry : page.select("li")) {
                Element words = ids.contains("#" + entry.attr("id")) ? entry.selectFirst("span.reference-text") : null;
                String note = words == null ? "" : words.text().replaceAll("\\[[^\\]]*\\]", "").replace('\u00A0', ' ').trim();
                if (!note.isEmpty() && !note.contains("Archived from the original")) {
                    notes.add(note);
                }
            }
        }
        return notes.isEmpty() ? null : String.join(" ", notes);
    }

    private static String cellAt(List<Element> cells, int index) {
        return index >= 0 && index < cells.size() ? cellText(cells.get(index).text()) : "";
    }

    /** A cell's words: the wiki's footnote markers dropped, its non-breaking spaces made ordinary. */
    private static String cellText(String text) {
        return text == null ? "" : filterTableContent(text).replace(' ', ' ').trim();
    }

    /**
     * The wiki's own "there are more of these" note, or null. It is a {@code div.seealso} above the table
     * pointing at the autolist; the URL is kept so the panel can say where the rest of the list is.
     */
    private static String findMoreSourcesUrl(Element doc) {
        for (Element note : doc.select("div.seealso")) {
            String url = moreSourcesUrl(note);
            if (url != null) {
                return url;
            }
        }
        return null;
    }

    /** One {@code div.seealso}'s link, or null when that note is about something other than more sources. */
    private static String moreSourcesUrl(Element note) {
        String text = note.text().toLowerCase();
        if (!text.contains("exhaustive list") || !text.contains("source")) {
            return null;
        }
        Element link = note.selectFirst("a");
        if (link == null) {
            return baseUrl;
        }
        // Loot and Beam (hub 2026-09-17), export finding F6: an off-host link falls back to the wiki itself,
        // which is where the no-link arm above already points.
        String url = wikiHostedUrl(link.attr("href"));
        return url == null ? baseUrl : url;
    }

    /**
     * The item's own picture, from the page's infobox
     * ({@code <td class="infobox-image inventory-image ..."><span><a><img src="/images/Bones.png?..."></a>}),
     * so the sources view shows the same picture the wiki does rather than one built out of the item's name.
     *
     * <p>Loot and Beam (fixes 2026-09-17), OPEN-ITEMS 1.10: told WHICH item was asked for. The no-name form
     * this used to be kept no caller once every call site could name its item, so it is gone rather than left
     * standing as a shim; a null {@code itemName} is still "take the page's first picture", which is what
     * every ordinary page has.
     *
     * <p>A dosed or otherwise variant item puts every variant's picture in one switch infobox and shows one of
     * them at a time, so "the page's first infobox image" is the FIRST variant's - the 1-dose vial beside the
     * name and the sources of the 4-dose, which is what the register calls the residue of the N6 table fix.
     * Where the infobox carries several pictures, this takes the one whose FILE NAME is the item that was
     * asked for ({@code /images/Prayer_potion%284%29.png} for "Prayer potion(4)") and falls back to the first
     * one when none of them says so - which is every single-picture page, byte for byte as before, so the
     * verified Bones and Draconic visage pictures are untouched.
     *
     * <p>It reads the file name and not the wiki's switch data attributes on purpose: the file name is on the
     * page in a form this parser already understands, while the attributes that map a switch button to its
     * picture are one more piece of wiki markup to go stale.
     *
     * <p>Loot and Beam (hub 2026-09-17), export finding F6: null now means one thing only - the page carries
     * no infobox picture ELEMENT at all. A picture whose {@code src} is empty, or points at some host other
     * than the wiki, falls back to the convention-built URL ({@link #getItemImageUrl}) instead.
     */
    private static String findInfoboxImageUrl(Element doc, String itemName) {
        List<Element> images = doc.select("table.infobox .infobox-image img");
        if (images.isEmpty()) {
            images = doc.select("table.infobox img");
        }
        Element image = pickInfoboxImage(images, itemName);
        if (image == null) {
            return null;
        }
        // Loot and Beam (hub 2026-09-17), export finding F6: an off-host picture falls back to the
        // convention-built URL, which is what a page with no infobox picture at all already shows.
        String url = wikiHostedUrl(image.attr("src"));
        return url == null ? getItemImageUrl(itemName) : url;
    }

    /** The infobox picture belonging to {@code itemName}, or the page's first one. */
    private static Element pickInfoboxImage(List<Element> images, String itemName) {
        if (images.isEmpty()) {
            return null;
        }
        String wanted = itemName == null ? "" : sanitizeItemName(itemName).toLowerCase(Locale.ROOT);
        if (images.size() > 1 && !wanted.isEmpty()) {
            for (Element image : images) {
                if (wanted.equals(imageFileName(image.attr("src")))) {
                    return image;
                }
            }
            log.debug("The infobox carries {} pictures and none is named '{}'; showing the first",
                    images.size(), itemName);
        }
        return images.get(0);
    }

    /**
     * The name of the file a picture URL points at, lowercased and without its extension or cache-buster:
     * {@code /images/Prayer_potion%284%29.png?6a08e} reads as {@code prayer_potion(4)}, which is
     * {@link #sanitizeItemName} of the name that was searched for.
     */
    private static String imageFileName(String src) {
        if (src == null || src.isEmpty()) {
            return "";
        }
        String path = src;
        int query = path.indexOf('?');
        if (query >= 0) {
            path = path.substring(0, query);
        }
        int slash = path.lastIndexOf('/');
        if (slash >= 0) {
            path = path.substring(slash + 1);
        }
        int dot = path.lastIndexOf('.');
        if (dot > 0) {
            path = path.substring(0, dot);
        }
        return decodePercentEscapes(path).toLowerCase(Locale.ROOT);
    }

    /**
     * The per-cent escapes of a URL PATH undone. {@code URLDecoder} is a query-string decoder and reads a
     * plain {@code +} as a space, so every {@code +} is escaped before it is asked - the name of the file for
     * "Antidote++(4)" carries two of them and neither is a space.
     */
    private static String decodePercentEscapes(String text) {
        try {
            return URLDecoder.decode(text.replace("+", "%2B"), StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            return text; // a malformed escape: the raw text is a better answer than none
        }
    }

    /**
     * Loot and Beam (fixes 2026-09-17), OPEN-ITEMS 1.18(c): a {@code src} off the scraped page as an absolute
     * URL. The wiki serves absolute PATHS today ({@code /images/Bones.png}); a protocol-relative
     * {@code //host/...} is a URL already and only wants a scheme, where prefixing the wiki's own host would
     * build {@code https://oldschool.runescape.wiki//host/...} and download nothing.
     *
     * <p>Loot and Beam (hub 2026-09-17), export finding F6: the answer is null unless it is hosted on
     * {@code oldschool.runescape.wiki}, so a {@code src} the scraped page points at some other host can never
     * become a request. Each caller has its own fallback for that null.
     */
    private static String wikiHostedUrl(String src) {
        if (src == null || src.isEmpty()) {
            return null;
        }
        String url = src;
        if (src.startsWith("//")) {
            url = "https:" + src;
        } else if (src.startsWith("/")) {
            url = baseUrl + src;
        }
        try {
            return "oldschool.runescape.wiki".equalsIgnoreCase(new URL(url).getHost()) ? url : null;
        } catch (MalformedURLException e) {
            return null;
        }
    }

    /**
     * Loot and Beam (N6c): an item page, resolved the way a monster page is - through Special:Lookup, which
     * matches the name case-insensitively, so "dragon bones" and "Dragon Bones" both land on Dragon bones
     * where a direct /w/ URL would only capitalise the first letter. There is no item id to give it (the
     * search box has a name and nothing else), and -1 is what the monster path passes for the same reason.
     */
    public static String getItemWikiUrl(String itemName) {
        // Loot and Beam (fixes 2026-09-17), OPEN-ITEMS 1.11: the name is a QUERY VALUE, so it is encoded as
        // one. A raw "+" in a query string is a SPACE by the form-encoding rule every server reads it by, so
        // "Antidote++(4)" - a name the search box offers, because it comes out of the game's own item list -
        // reached the wiki as "Antidote  (4)" and the view came up empty for an item that exists. Nothing
        // else moves: the encoder leaves letters, digits and the underscore sanitizeItemName writes alone,
        // so every name without one of these characters builds exactly the URL it built before.
        return baseWikiLookupUrl + "?type=item&id=-1&name=" + encodeQueryValue(sanitizeItemName(itemName));
    }

    /** One query value, per-cent encoded. UTF-8 because that is what MediaWiki reads its query in. */
    private static String encodeQueryValue(String value) {
        try {
            return URLEncoder.encode(value, StandardCharsets.UTF_8.name());
        } catch (UnsupportedEncodingException e) {
            // UTF-8 is required of every JVM; if it were missing the raw name is still the better answer.
            return value;
        }
    }

    /**
     * Loot and Beam (N6c): the wiki's picture for an item, by its own file-naming convention
     * ({@code /images/Dragon_bones.png}). Only a fallback - {@link DropSource.Table#getImageUrl()} carries
     * the picture the page itself showed, which is right even where the convention is not.
     */
    public static String getItemImageUrl(String itemName) {
        return baseUrl + "/images/" + sanitizeItemName(itemName) + ".png";
    }

    /**
     * Loot and Beam (N6c): {@link #sanitizeName} without the monster edge cases. Those rewrites (Dusk and
     * Dawn to Grotesque Guardians, the moons to Lunar Chest, the Awakened bosses to their base pages) are
     * about NPC pages; an item page must never be redirected by them.
     */
    public static String sanitizeItemName(String itemName) {
        String sanitized = itemName == null ? "" : itemName.trim().toLowerCase().replaceAll("\\s+", "_");
        if (sanitized.isEmpty()) {
            return "";
        }
        return sanitized.substring(0, 1).toUpperCase() + sanitized.substring(1);
    }

}
