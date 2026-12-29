package com.lootandbeam.lookup;

import com.lootandbeam.lookup.osrswiki.DropSource;
import com.lootandbeam.lookup.osrswiki.DropTableSection;
import com.lootandbeam.lookup.osrswiki.WikiItem;
import com.lootandbeam.lookup.osrswiki.WikiScraper;
import com.lootandbeam.lookup.osrswiki.WikiTables;
import com.lootandbeam.lookup.utils.Constants;
import com.lootandbeam.lookup.utils.Util;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import okhttp3.Call;
import okhttp3.Callback;
// Loot and Beam (fixes 2026-09-17): the URL read back the way the wiki reads it - OPEN-ITEMS 1.11.
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import okio.Okio;
import okio.Source;
import okio.Timeout;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/**
 * The forked wiki scraper's two promises after the hardening wave (contract F10 a/b): the lookup ALWAYS
 * completes - a body that fails to read, a page shape the parser has never met - and a drop row missing its
 * price cells is a row like any other rather than the end of the whole table.
 *
 * <p>Both were the same bug wearing two coats. {@code NumberFormat.parse(null)} throws NullPointerException,
 * not the ParseException the two price parses catch, so one priceless row threw out of the completion
 * callback; nothing caught it, the returned future was never completed, and {@link
 * com.lootandbeam.lookup.views.LookupPanel} - which disables its search box until the future completes - span
 * forever. The same applies to a throw from the OkHttp callback: OkHttp 3.14.9 marks the call as signalled
 * before it calls {@code onResponse}, so a throw from there never reaches {@code onFailure}.
 *
 * <p>No network and no screen: the page is a hand-written fixture in the structure the wiki serves today
 * (a {@code div.mw-heading} wrapper round each heading, then a sibling {@code table.item-drops}), and the two
 * asynchronous tests hand the scraper a client whose call answers straight from memory.
 */
public class WikiScraperTest
{
	/** The shape the wiki serves today: heading wrappers, then the table as their SIBLING, not their child. */
	private static final String COW_PAGE = String.join("\n",
		"<html><body>",
		"<div class=\"mw-heading mw-heading2\"><h2 id=\"Drops\">Drops</h2></div>",
		"<div class=\"mw-heading mw-heading3\"><h3 id=\"100_drops\">100% drops</h3></div>",
		"<table class=\"item-drops\">",
		"<tbody>",
		"<tr>",
		"<td class=\"inventory-image\"><img src=\"/images/Bones.png\"></td>",
		"<td><a href=\"/w/Bones\">Bones</a></td>",
		"<td>1</td>",
		"<td>Always</td>",
		"<td>92</td>",
		"<td>1</td>",
		"</tr>",
		// The row this item exists for: four cells, so row[4] and row[5] are never filled in.
		"<tr>",
		"<td class=\"inventory-image\"><img src=\"/images/Cowhide.png\"></td>",
		"<td><a href=\"/w/Cowhide\">Cowhide</a></td>",
		"<td>1</td>",
		"<td>Always</td>",
		"</tr>",
		"</tbody>",
		"</table>",
		"</body></html>");

	/** A row with an image and a name and NOTHING else: row[2] is null, so the parser throws on it. */
	private static final String MALFORMED_PAGE = String.join("\n",
		"<html><body>",
		"<div class=\"mw-heading mw-heading2\"><h2 id=\"Drops\">Drops</h2></div>",
		"<div class=\"mw-heading mw-heading3\"><h3 id=\"100_drops\">100% drops</h3></div>",
		"<table class=\"item-drops\">",
		"<tbody>",
		"<tr><td><img src=\"/images/Mystery.png\"></td><td>Mystery item</td></tr>",
		"</tbody>",
		"</table>",
		"</body></html>");

	// ---------------------------------------------------------------- the item side (N6c): the fixtures
	//
	// Recorded from the LIVE wiki on 2026-09-13 through api.php?action=parse (Draconic visage section 2,
	// Bones section 6, Cadava potion). Every part the parser reads is verbatim: the heading, the table's
	// class list, the header row, the seealso note, the infobox picture cell and all four data cells of every
	// row. The two blobs that repeat identically on every row - the combat-level icon after the level and the
	// league-region cell, which only exists at all while a league is running - are constants below rather
	// than 89 copies. Nothing else is edited.

	private static final String COMBAT_ICON = "<span class=\"drops-combat\" style=\"margin-left:0.3em;\">"
		+ "<span typeof=\"mw:File/Frameless\"><a href=\"/w/Combat_level\" title=\"Combat level\">"
		+ "<img src=\"/images/Multicombat.png?94b13\" decoding=\"async\" loading=\"lazy\" width=\"20\""
		+ " height=\"19\" class=\"mw-file-element\" data-file-width=\"20\" data-file-height=\"19\" /></a>"
		+ "</span></span>";

	private static final String LEAGUE_CELL = "<td class=\"leagues-global-flag\" style=\"max-width:200px\">"
		+ "<span class=\"league-badge\" data-league-area=\"kandarin\">"
		+ "<span class=\"mw-default-size\" typeof=\"mw:File\">"
		+ "<a href=\"/w/Demonic_Pacts_League/Areas/Kandarin\" title=\"Kandarin\">"
		+ "<img alt=\"Kandarin\" src=\"/images/Kandarin_Area_Badge.png?f8338\" decoding=\"async\""
		+ " loading=\"lazy\" width=\"20\" height=\"30\" class=\"mw-file-element\" data-file-width=\"20\""
		+ " data-file-height=\"30\" /></a></span></span></td>";

	/** The section heading. Note the wording: "Item sources", not the "Drop sources" of older wiki pages. */
	private static final String SOURCES_HEADING = "<div class=\"mw-heading mw-heading2\">"
		+ "<h2 id=\"Item_sources\">Item sources</h2><span class=\"mw-editsection\">"
		+ "<span class=\"mw-editsection-bracket\">[</span>"
		+ "<a href=\"/w/Bones?section=1&amp;veaction=edit\" title=\"Edit section: Item sources\""
		+ " class=\"mw-editsection-visualeditor\"><span>edit</span></a>"
		+ "<span class=\"mw-editsection-divider\"> | </span>"
		+ "<a href=\"/w/Bones?action=edit&amp;section=1\""
		+ " title=\"Edit section&#039;s source code: Item sources\"><span>edit source</span></a>"
		+ "<span class=\"mw-editsection-bracket\">]</span></span></div>";

	private static final String SOURCES_TABLE_OPEN = "<table class=\"wikitable sortable filterable item-drops"
		+ " align-center-2 align-center-3 align-center-4 autosort=4,a\"><tbody>";

	private static final String SOURCES_HEADER_ROW = "<tr><th class=\"drop-disp-btn btn-first\">Source</th>"
		+ "<th>Level</th><th>Quantity</th><th class=\"drops-rarity-header\">Rarity</th>"
		+ "<th class=\"leagues-global-flag\">"
		+ "<a href=\"/w/Demonic_Pacts_League\" title=\"Demonic Pacts League\">League</a> region</th></tr>";

	/** What the wiki prints above a table it has capped itself - the whole of the "more" note. */
	private static final String MORE_SOURCES_NOTE = "<div class=\"seealso\">For an exhaustive list of all known"
		+ " sources for this item, see <span class=\"plainlinks\"><a class=\"text\""
		+ " href=\"https://oldschool.runescape.wiki/w/RuneScape:Autolists/full#page=Bones&amp;type=dropsrdt\">"
		+ "here</a></span>.</div>";

	private static final String MORE_SOURCES_URL =
		"https://oldschool.runescape.wiki/w/RuneScape:Autolists/full#page=Bones&type=dropsrdt";

	/** A boss drop with a short table and no cap note: 4 of the 16 rows the live page carries. */
	private static final String DRACONIC_VISAGE_PAGE = String.join("\n",
		"<html><body>",
		infobox("Draconic_visage"),
		SOURCES_HEADING,
		SOURCES_TABLE_OPEN,
		SOURCES_HEADER_ROW,
		"<tr>",
		"<td><a href=\"/w/Mithril_dragon\" title=\"Mithril dragon\">Mithril dragon</a></td>",
		"<td class=\"\" data-sort-value=\"304\">304 " + COMBAT_ICON + "</td>",
		"<td data-sort-value=\"1\">1</td>",
		"<td data-sort-value=\"10000\" class=\"table-bg-red\"><span data-drop-fraction=\"1/10,000\""
			+ " data-drop-percent=\"0.01\" title=\"0.01%\" data-drop-oneover=\"1/10,000\">1/10,000</span></td>",
		LEAGUE_CELL,
		"</tr>",
		"<tr>",
		"<td><a href=\"/w/King_Black_Dragon\" title=\"King Black Dragon\">King Black Dragon</a></td>",
		"<td class=\"\" data-sort-value=\"276\">276 " + COMBAT_ICON + "</td>",
		"<td data-sort-value=\"1\">1</td>",
		"<td data-sort-value=\"5000\" class=\"table-bg-red\"><span data-drop-fraction=\"1/5,000\""
			+ " data-drop-percent=\"0.02\" title=\"0.02%\" data-drop-oneover=\"1/5,000\">1/5,000</span></td>",
		LEAGUE_CELL,
		"</tr>",
		"<tr>",
		"<td><a href=\"/w/Adamant_dragon\" title=\"Adamant dragon\">Adamant dragon</a></td>",
		"<td class=\"\" data-sort-value=\"338\">338 " + COMBAT_ICON + "</td>",
		"<td data-sort-value=\"1\">1</td>",
		"<td data-sort-value=\"9000\" class=\"table-bg-red\"><span data-drop-fraction=\"1/9,000\""
			+ " data-drop-percent=\"0.0111\" title=\"0.0111%\" data-drop-oneover=\"1/9,000\">1/9,000</span></td>",
		LEAGUE_CELL,
		"</tr>",
		"<tr>",
		"<td><a href=\"/w/Vorkath#Post-quest\" title=\"Vorkath\">Vorkath"
			+ " <span class=\"beast-version\">Post-quest</span></a></td>",
		"<td class=\"\" data-sort-value=\"732\">732 " + COMBAT_ICON + "</td>",
		"<td data-sort-value=\"1\">1</td>",
		"<td data-sort-value=\"5000\" class=\"table-bg-red\"><span data-drop-fraction=\"1/5,000\""
			+ " data-drop-percent=\"0.02\" title=\"0.02%\" data-drop-oneover=\"1/5,000\">1/5,000</span></td>",
		LEAGUE_CELL,
		"</tr>",
		"</tbody></table>",
		"</body></html>");

	/**
	 * The common drop: hundreds of sources, so the wiki caps the table itself and prints the note above it.
	 * 5 of the 89 rows the live page carries - the four shapes that only appear on a table this long (a
	 * blank level, several levels at once, two page variants) and one ordinary row.
	 */
	private static final String BONES_PAGE = String.join("\n",
		"<html><body>",
		infobox("Bones"),
		SOURCES_HEADING,
		MORE_SOURCES_NOTE,
		SOURCES_TABLE_OPEN,
		SOURCES_HEADER_ROW,
		"<tr>",
		"<td><a href=\"/w/Thug\" title=\"Thug\">Thug</a></td>",
		"<td class=\"\" data-sort-value=\"10\">10 " + COMBAT_ICON + "</td>",
		"<td data-sort-value=\"1\">1</td>",
		"<td data-sort-value=\"0\" class=\"table-bg-blue\"><span>Always</span></td>",
		LEAGUE_CELL,
		"</tr>",
		"<tr>",
		"<td><a href=\"/w/Khazard_warlord\" title=\"Khazard warlord\">Khazard warlord</a></td>",
		"<td class=\"\" data-sort-value=\"112\">112 " + COMBAT_ICON + "</td>",
		"<td data-sort-value=\"1\">1</td>",
		"<td data-sort-value=\"0\" class=\"table-bg-blue\"><span>Always</span></td>",
		LEAGUE_CELL,
		"</tr>",
		"<tr>",
		"<td><a href=\"/w/Farmer#Members\" title=\"Farmer\">Farmer"
			+ " <span class=\"beast-version\">Members</span></a></td>",
		"<td class=\"\" data-sort-value=\"0\"> " + COMBAT_ICON + "</td>",
		"<td data-sort-value=\"1\">1</td>",
		"<td data-sort-value=\"0\" class=\"table-bg-blue\"><span>Always</span></td>",
		LEAGUE_CELL,
		"</tr>",
		"<tr>",
		"<td><a href=\"/w/Goblin#Drop_table_2\" title=\"Goblin\">Goblin"
			+ " <span class=\"beast-version\">Drop table 2</span></a></td>",
		"<td class=\"\" data-sort-value=\"2\">2; 5; 13 " + COMBAT_ICON + "</td>",
		"<td data-sort-value=\"1\">1</td>",
		"<td data-sort-value=\"0\" class=\"table-bg-blue\"><span>Always</span></td>",
		LEAGUE_CELL,
		"</tr>",
		"<tr>",
		"<td><a href=\"/w/Bloodveld\" title=\"Bloodveld\">Bloodveld</a></td>",
		"<td class=\"\" data-sort-value=\"76\">76; 81 " + COMBAT_ICON + "</td>",
		"<td data-sort-value=\"1\">1</td>",
		"<td data-sort-value=\"12.8\" class=\"table-bg-green\"><span data-drop-fraction=\"10/128\""
			+ " data-drop-percent=\"7.81\" title=\"7.81%\" data-drop-oneover=\"1/12.8\">10/128</span></td>",
		LEAGUE_CELL,
		"</tr>",
		"</tbody></table>",
		"</body></html>");

	/**
	 * The third page the contract asks for: a quest item nothing drops. Verified live on 2026-09-13 - Cadava
	 * potion has no heading containing "sources" and no table with the {@code item-drops} class; its sections
	 * are Creation, Transcript, Changes and Gallery. The creation table stands in for "a wikitable that is
	 * not a sources table", which is the thing the parser has to walk past.
	 */
	private static final String QUEST_ITEM_PAGE = String.join("\n",
		"<html><body>",
		infobox("Cadava_potion"),
		"<div class=\"mw-heading mw-heading2\"><h2 id=\"Creation\">Creation</h2></div>",
		"<table class=\"wikitable\"><tbody>",
		"<tr><th>Item</th><th>Quantity</th><th>Price</th></tr>",
		"<tr><td><a href=\"/w/Cadava_berries\" title=\"Cadava berries\">Cadava berries</a></td>"
			+ "<td>1</td><td>N/A</td></tr>",
		"</tbody></table>",
		"</body></html>");

	/**
	 * The fourth page shape, and the one that broke the "an item page has exactly one sources table"
	 * assumption: a DOSED item. Read live on 2026-09-13 through the plugin's own URL
	 * ({@code Special:Lookup?type=item&id=-1&name=Prayer_potion(4)}, 200, 266 KB, resolving to
	 * {@code /w/Prayer_potion(4)}) - one "Item sources" h2, then FOUR h3 + table pairs, headed
	 * "Prayer potion(1)" to "Prayer potion(4)", whose first rows are Barrel (Shaman Caves), Dagannoth Rex,
	 * Ninja impling and Kalphite Queen. Super restore(4) is the same with four, Saradomin brew(4) with three
	 * ((2), (3), (4)) and Stamina potion(4) with two ((2) and (4)).
	 *
	 * <p>One row per variant here: which table was read is the whole question, and the row parse itself is
	 * covered by the pages above.
	 */
	private static final String DOSED_POTION_PAGE = String.join("\n",
		"<html><body>",
		infobox("Prayer_potion(1)"),
		SOURCES_HEADING,
		variantSection("Prayer potion(1)", "Barrel (Shaman Caves)", "8"),
		variantSection("Prayer potion(2)", "Dagannoth Rex", "303"),
		variantSection("Prayer potion(3)", "Ninja impling", "74"),
		variantSection("Prayer potion(4)", "Kalphite Queen", "333"),
		"</body></html>");

	/**
	 * The same page with the FIRST variant capped: the wiki prints its "not exhaustive" note inside that
	 * variant's own section, above that variant's own table.
	 */
	private static final String DOSED_POTION_PAGE_FIRST_DOSE_CAPPED = String.join("\n",
		"<html><body>",
		infobox("Prayer_potion(1)"),
		SOURCES_HEADING,
		variantSection("Prayer potion(1)", MORE_SOURCES_NOTE, "Barrel (Shaman Caves)", "8"),
		variantSection("Prayer potion(4)", "", "Kalphite Queen", "333"),
		"</body></html>");

	/** A variant's heading, in the shape the live page writes it: an h3 and its edit links, inside the wrapper. */
	private static String variantHeading(String name)
	{
		final String anchor = name.replace(' ', '_');
		return "<div class=\"mw-heading mw-heading3\"><h3 id=\"" + anchor + "\">" + name + "</h3>"
			+ "<span class=\"mw-editsection\"><span class=\"mw-editsection-bracket\">[</span>"
			+ "<a href=\"/w/Prayer_potion?section=7&amp;veaction=edit\" title=\"Edit section: " + name + "\""
			+ " class=\"mw-editsection-visualeditor\"><span>edit</span></a>"
			+ "<span class=\"mw-editsection-divider\"> | </span>"
			+ "<a href=\"/w/Prayer_potion?action=edit&amp;section=7\""
			+ " title=\"Edit section&#039;s source code: " + name + "\"><span>edit source</span></a>"
			+ "<span class=\"mw-editsection-bracket\">]</span></span></div>";
	}

	private static String variantSection(String heading, String source, String level)
	{
		return variantSection(heading, "", source, level);
	}

	/** One variant's section: its h3, anything the wiki prints between, then its table as their SIBLING. */
	private static String variantSection(String heading, String note, String source, String level)
	{
		return String.join("\n",
			variantHeading(heading),
			note,
			SOURCES_TABLE_OPEN,
			SOURCES_HEADER_ROW,
			"<tr>",
			"<td><a href=\"/w/" + source.replace(' ', '_') + "\" title=\"" + source + "\">" + source + "</a></td>",
			"<td class=\"\" data-sort-value=\"" + level + "\">" + level + " " + COMBAT_ICON + "</td>",
			"<td data-sort-value=\"1\">1</td>",
			"<td data-sort-value=\"5000\" class=\"table-bg-red\"><span data-drop-fraction=\"1/5,000\""
				+ " data-drop-percent=\"0.02\" title=\"0.02%\" data-drop-oneover=\"1/5,000\">1/5,000</span></td>",
			LEAGUE_CELL,
			"</tr>",
			"</tbody></table>");
	}

	/**
	 * The same dosed page with the infobox a variant item really carries (fixes 2026-09-17, OPEN-ITEMS 1.10):
	 * a SWITCH infobox, whose picture cell holds one picture per variant - and shows one of them at a time,
	 * which is why "the page's first infobox image" was the 1-dose vial whatever dose was asked for. The file
	 * names are per-cent encoded here because that is how the wiki writes them
	 * ({@code /images/Prayer_potion%281%29.png}).
	 */
	private static final String SWITCH_INFOBOX_POTION_PAGE = String.join("\n",
		"<html><body>",
		switchInfobox("Prayer_potion(1)", "Prayer_potion(2)", "Prayer_potion(3)", "Prayer_potion(4)"),
		SOURCES_HEADING,
		variantSection("Prayer potion(1)", "Barrel (Shaman Caves)", "8"),
		variantSection("Prayer potion(2)", "Dagannoth Rex", "303"),
		variantSection("Prayer potion(3)", "Ninja impling", "74"),
		variantSection("Prayer potion(4)", "Kalphite Queen", "333"),
		"</body></html>");

	/** One variant infobox holding a picture per variant, in the order the page lists them. */
	private static String switchInfobox(String... files)
	{
		final StringBuilder page = new StringBuilder(
			"<table class=\"infobox infobox-switch no-parenthesis-style infobox-item\"><tbody><tr>"
				+ "<td colspan=\"20\" class=\"infobox-image inventory-image infobox-full-width-content\">"
				+ "<span class=\"switch-infobox\">");
		for (int i = 0; i < files.length; i++)
		{
			final String encoded = files[i].replace("(", "%28").replace(")", "%29");
			page.append("<span class=\"switch-infobox-item\" data-item-index=\"").append(i + 1).append("\">")
				.append("<a href=\"/w/File:").append(files[i]).append(".png\" class=\"mw-file-description\">")
				.append("<img src=\"/images/").append(encoded).append(".png?cb9aa\" decoding=\"async\"")
				.append(" width=\"24\" height=\"31\" class=\"mw-file-element\" /></a></span>");
		}
		return page.append("</span></td></tr></tbody></table>").toString();
	}

	/** A one-picture item page whose infobox picture is served from wherever {@code src} says. */
	private static String pageWithPicture(String src)
	{
		return String.join("\n",
			"<html><body>",
			"<table class=\"infobox no-parenthesis-style infobox-item\"><tbody><tr>"
				+ "<td colspan=\"20\" class=\"infobox-image inventory-image\">"
				+ "<img src=\"" + src + "\" width=\"24\" height=\"31\" /></td></tr></tbody></table>",
			"</body></html>");
	}

	/** The infobox cell the item's picture lives in, as recorded on both live item pages. */
	private static String infobox(String file)
	{
		return "<table class=\"infobox no-parenthesis-style infobox-item\"><tbody><tr>"
			+ "<td colspan=\"20\" class=\"infobox-image inventory-image infobox-full-width-content\">"
			+ "<span class=\"mw-default-size\" typeof=\"mw:File\"><a href=\"/w/File:" + file + ".png\""
			+ " class=\"mw-file-description\"><img src=\"/images/" + file + ".png?cb9aa\" decoding=\"async\""
			+ " loading=\"lazy\" width=\"24\" height=\"31\" class=\"mw-file-element\" data-file-width=\"24\""
			+ " data-file-height=\"31\" /></a></span></td></tr></tbody></table>";
	}

	// ---------------------------------------------------------------- the page parse

	@Test
	public void aModernWikiPageParsesIntoOneSectionHoldingItsTable()
	{
		final DropTableSection[] sections = WikiScraper.parseDropTables(COW_PAGE, "Cow", -1);

		assertEquals(1, sections.length);
		assertEquals("Drops", sections[0].getHeader());

		final Map<String, WikiItem[]> table = sections[0].getTable();
		assertEquals("the h3 under the section names the table", 1, table.size());
		assertNotNull(table.get("100% drops"));
		assertEquals(2, table.get("100% drops").length);

		final WikiItem bones = table.get("100% drops")[0];
		assertEquals("Bones", bones.getName());
		assertEquals(1, bones.getQuantity());
		assertEquals("Always is rarity 1", 1.0, bones.getRarity(), 0.0);
		assertEquals(92, bones.getExchangePrice());
		assertEquals(1, bones.getAlchemyPrice());
		assertTrue("the image cell fills row[0] and does not eat a text column",
			bones.getImageUrl().endsWith("/images/Bones.png"));
	}

	@Test
	public void aRowWithNoPriceCellsIsStillARow()
	{
		final WikiItem[] rows = WikiScraper.parseDropTables(COW_PAGE, "Cow", -1)[0].getTable().get("100% drops");

		assertEquals("the priceless row is read, and it did not take the row above it down with it",
			2, rows.length);
		final WikiItem cowhide = rows[1];
		assertEquals("Cowhide", cowhide.getName());
		assertEquals(1, cowhide.getQuantity());
		assertEquals("no price cell means no price, not a broken page", -1, cowhide.getExchangePrice());
		assertEquals(-1, cowhide.getAlchemyPrice());
	}

	/**
	 * The same rule one level down, where it was broken: the two price parses live INSIDE their null guards
	 * now. Before that, this call threw NullPointerException.
	 */
	@Test
	public void parseRowReadsAPricelessRowWithoutThrowing()
	{
		final WikiItem item = WikiScraper.parseRow(
			new String[]{"https://oldschool.runescape.wiki/images/Cowhide.png", "Cowhide", "1", "Always", null, null});

		assertEquals("Cowhide", item.getName());
		assertEquals(1, item.getQuantity());
		assertEquals(1.0, item.getRarity(), 0.0);
		assertEquals(-1, item.getExchangePrice());
		assertEquals(-1, item.getAlchemyPrice());
	}

	/** And a row that DOES carry prices still reads them - the guard did not switch the parse off. */
	@Test
	public void parseRowStillReadsThePricesThatAreThere()
	{
		final WikiItem item = WikiScraper.parseRow(
			new String[]{"https://oldschool.runescape.wiki/images/Bones.png", "Bones", "1", "Always", "1,234", "56"});

		assertEquals(1234, item.getExchangePrice());
		assertEquals(56, item.getAlchemyPrice());
	}

	private static WikiItem rate(String rarity)
	{
		return WikiScraper.parseRow(new String[]{"", "Tanzanite fang", "1", rarity, null, null});
	}

	/** Two rolls a kill are worth twice one roll; the star and the note say how the rate is made up. */
	@Test
	public void aRateWithAMultiplierIsWorthAllItsRolls()
	{
		assertEquals("1/512*", rate("2 \u00d7 1/1,024").getRarityLabelText(false));
		assertEquals("The wiki's rate is 2 \u00d7 1/1,024: 2 rolls each time.", rate("2 \u00d7 1/1,024").getNote());
		assertNull(rate("1/1,024").getNote());
		assertEquals(1.0 / 512, rate("2 \u00d7 1/1,024").getRarity(), 1e-9);
		assertEquals("0.20%*", rate("2 \u00d7 1/1,024").getRarityLabelText(true));
		assertEquals(3.0 / 128, rate("3 \u00d7 ~1/128").getRarity(), 1e-9);
		assertEquals("a chance is never above 1", 1.0, rate("3 \u00d7 1/2").getRarity(), 0.0);
		assertEquals(1.0, rate("2 \u00d7 Always").getRarity(), 0.0);
		final WikiItem varies = rate("2 \u00d7 Varies");
		assertEquals("2 \u00d7 Varies", varies.getRarityLabelText(false));
		assertEquals("no number, so the words stand in percent mode too", "2 \u00d7 Varies", varies.getRarityLabelText(true));
	}

	@Test
	public void aFootnoteIsReadIntoTheRowsNoteAndStarsItsRate()
	{
		final String mark = "<sup class=\"reference\"><a href=\"#cite_note-%s\">[d 1]</a></sup>";
		final String row = "<tr><td><img src=\"/images/K.png\"></td><td>%s</td><td>1</td><td>1/128%s</td></tr>";
		final String page = "<h2>Drops</h2><h3>Tertiary</h3><table class=\"item-drops\"><tbody>"
			+ String.format(row, "Brimstone key", String.format(mark, "a")) + String.format(row, "Bones", "")
			+ String.format(row, "Hammer", String.format(mark, "b")) + "</tbody></table><ol>"
			+ "<li id=\"cite&#95;note-a\"><a href=\"#up\">\u2191</a> <span class=\"reference-text\">Only on a <i>Slayer</i> task &lt; Konar[2]</span></li>"
			+ "<li id=\"cite_note-b\"><span class=\"reference-text\">Jagex. 2019. Archived from the original on 1 May.</span></li></ol>";

		final WikiItem[] rows = WikiScraper.parseDropTables(page, "Hydra", -1)[0].getTable().values().iterator().next();

		assertEquals("Only on a Slayer task < Konar", rows[0].getNote());
		assertEquals("1/128*", rows[0].getRarityLabelText(false));
		assertNull(rows[1].getNote());
		assertEquals("1/128", rows[1].getRarityLabelText(false));
		assertNull("where a claim comes from is not a note for the player", rows[2].getNote());
		assertTrue(Util.rowTip(null, rows[0].getNote()).contains("* Only on a Slayer task &lt; Konar"));
		assertEquals("Bones", Util.rowTip("Bones", null));
		assertNull(Util.rowTip(null, null));
	}

	@Test
	public void aRowTheParserCannotReadGivesNoSectionsInsteadOfKillingTheLookup()
	{
		// The throw is real (row[2] is null and parseRow dereferences it); what changed is that it is caught
		// here, where the answer can still be "this page has no drop tables I can read".
		assertEquals(0, WikiScraper.parseDropTables(MALFORMED_PAGE, "Mystery", -1).length);
	}

	@Test
	public void aPageWithNothingOnItIsSimplyNoSections()
	{
		assertEquals(0, WikiScraper.parseDropTables("", "Cow", -1).length);
	}

	// ---------------------------------------------------------------- the future always completes

	@Test
	public void aPageThatAnswersCompletesWithItsSections() throws Exception
	{
		final DropTableSection[] sections = new WikiTables(clientAnswering(response(200, ResponseBody.create(HTML, COW_PAGE))), null, null)
			.drops("Cow", -1)
			.get(5, TimeUnit.SECONDS);

		assertEquals(1, sections.length);
		assertEquals("Drops", sections[0].getHeader());
	}

	/**
	 * The spinning search box (contract F10 a): the body throws part-way through the read, which OkHttp only
	 * logs. Without the catch inside {@code onResponse} this test times out - which is exactly what the user
	 * saw, with no way back but the clear (x).
	 */
	@Test
	public void aBodyThatFailsToReadStillCompletesTheLookup() throws Exception
	{
		assertUnreachable(new WikiTables(clientAnswering(response(200, bodyThatFailsToRead())), null, null)
			.drops("Cow", -1));
	}

	@Test
	public void anUnsuccessfulResponseCompletesWithNoSections() throws Exception
	{
		final DropTableSection[] sections = new WikiTables(clientAnswering(response(404, ResponseBody.create(HTML, "not found"))), null, null)
			.drops("Cow", -1)
			.get(5, TimeUnit.SECONDS);

		assertEquals(0, sections.length);
	}

	// ---------------------------------------------------------------- the item side (N6c): the parse

	/**
	 * The other direction of the lookup: an item page's own table of everything that drops it. Four rows off
	 * the live Draconic visage page, read the way the panel will read them.
	 */
	@Test
	public void anItemPageParsesIntoOneRecordPerSource()
	{
		final DropSource[] sources = WikiScraper.parseItemSources(DRACONIC_VISAGE_PAGE, "Draconic visage")
			.getSources();

		assertEquals(4, sources.length);

		final DropSource first = sources[0];
		assertEquals("Mithril dragon", first.getSourceName());
		assertEquals("304", first.getSourceLevel());
		assertEquals(304, first.getCombatLevel());
		assertEquals("1", first.getQuantityStr());
		assertEquals("x1", first.getQuantityLabelText());
		assertEquals("1/10,000", first.getRarityStr());
		assertEquals(1.0 / 10000, first.getRarity(), 1.0E-12);

		final DropSource last = sources[3];
		assertEquals("the name the wiki links to, not the label beside it", "Vorkath", last.getSourceName());
		assertEquals("Post-quest", last.getSourceVersion());
		assertEquals("Vorkath (Post-quest)", last.getDisplayName());
		assertEquals(732, last.getCombatLevel());
		assertEquals(1.0 / 5000, last.getRarity(), 1.0E-12);
	}

	/**
	 * The league-region column exists only while a league is running, and the wiki has already renamed this
	 * section once ("Drop sources" -> "Item sources"). So the parser finds its table and its columns by what
	 * the headers SAY: an extra column changes nothing, and neither does the order of the ones it wants.
	 */
	@Test
	public void theColumnsAreFoundByTheirHeadersNotByTheirPosition()
	{
		final String shuffled = String.join("\n",
			"<html><body><table class=\"wikitable sortable\"><tbody>",
			"<tr><th>League region</th><th>Rarity</th><th>Source</th><th>Quantity</th><th>Level</th></tr>",
			"<tr><td>Kandarin</td><td>1/128</td>",
			"<td><a href=\"/w/Rock_crab\" title=\"Rock crab\">Rock crab</a></td><td>3</td><td>13</td></tr>",
			"</tbody></table></body></html>");

		final DropSource[] sources = WikiScraper.parseItemSources(shuffled, "Whatever").getSources();

		assertEquals(1, sources.length);
		assertEquals("Rock crab", sources[0].getSourceName());
		assertEquals("13", sources[0].getSourceLevel());
		assertEquals("3", sources[0].getQuantityStr());
		assertEquals(1.0 / 128, sources[0].getRarity(), 1.0E-12);
	}

	/**
	 * A long table carries level cells a short one never does: blank (a source with no combat level) and
	 * several levels at once. Both are kept as the page wrote them, and the int the monster lookup is given
	 * is the first of them - 0 where there is none, which is what the search box passes when nobody said one.
	 */
	@Test
	public void aBlankLevelAndSeveralLevelsAreBothKeptAsThePageWroteThem()
	{
		final DropSource[] sources = WikiScraper.parseItemSources(BONES_PAGE, "Bones").getSources();

		assertEquals(5, sources.length);

		final DropSource farmer = sources[2];
		assertEquals("Farmer", farmer.getSourceName());
		assertEquals("Members", farmer.getSourceVersion());
		assertEquals("a source with no combat level", "", farmer.getSourceLevel());
		assertEquals("and so no hint for the lookup", 0, farmer.getCombatLevel());

		final DropSource goblin = sources[3];
		assertEquals("Goblin", goblin.getSourceName());
		assertEquals("Goblin (Drop table 2)", goblin.getDisplayName());
		assertEquals("2; 5; 13", goblin.getSourceLevel());
		assertEquals("the first level is the hint", 2, goblin.getCombatLevel());

		final DropSource bloodveld = sources[4];
		assertEquals("76; 81", bloodveld.getSourceLevel());
		assertEquals(76, bloodveld.getCombatLevel());
	}

	/** "Always" and a fraction mean here exactly what they mean on a drop row - it is the same cell parser. */
	@Test
	public void alwaysAndAFractionReadTheWayADropRowReadsThem()
	{
		final DropSource[] sources = WikiScraper.parseItemSources(BONES_PAGE, "Bones").getSources();

		final DropSource thug = sources[0];
		assertEquals("Thug", thug.getSourceName());
		assertEquals("Always", thug.getRarityStr());
		assertEquals(1.0, thug.getRarity(), 0.0);
		assertEquals("Always", thug.getRarityLabelText(false));

		final DropSource bloodveld = sources[4];
		assertEquals("10/128", bloodveld.getRarityStr());
		assertEquals(10.0 / 128, bloodveld.getRarity(), 1.0E-12);
		assertEquals("the fraction the row prints is the one-over form", "1/12.8",
			bloodveld.getRarityLabelText(false));
		assertEquals("7.81%", bloodveld.getRarityLabelText(true));
	}

	/**
	 * The wiki caps a long table itself and says so above it. "89 sources" on a page like Bones is 89 of
	 * more than 89, and the view cannot say that honestly unless the parse carries the note.
	 */
	@Test
	public void theWikisOwnMoreSourcesNoteIsRecordedWithItsLink()
	{
		final DropSource.Table bones = WikiScraper.parseItemSources(BONES_PAGE, "Bones");
		assertTrue("the page said its list is not exhaustive", bones.hasMoreNote());
		assertEquals(MORE_SOURCES_URL, bones.getMoreUrl());

		final DropSource.Table visage = WikiScraper.parseItemSources(DRACONIC_VISAGE_PAGE, "Draconic visage");
		assertFalse("a short table carries no note, and none is invented", visage.hasMoreNote());
		assertNull(visage.getMoreUrl());
	}

	/** The page's own picture, so the header shows what the wiki shows rather than a guess from the name. */
	@Test
	public void theItemsPictureComesOffTheInfobox()
	{
		assertEquals("https://oldschool.runescape.wiki/images/Bones.png?cb9aa",
			WikiScraper.parseItemSources(BONES_PAGE, "Bones").getImageUrl());
		assertEquals("https://oldschool.runescape.wiki/images/Draconic_visage.png?cb9aa",
			WikiScraper.parseItemSources(DRACONIC_VISAGE_PAGE, "Draconic visage").getImageUrl());
	}

	/**
	 * OPEN-ITEMS 1.10 (fixes 2026-09-17): a variant item's header shows the variant that was ASKED for.
	 *
	 * <p>N6 fixed the table - every source row is the dose the user searched for - and left the picture: a
	 * switch infobox holds one picture per variant and the parser took the page's first, so "Prayer potion(4)"
	 * stood over the 4-dose sources with the 1-dose vial beside it. The picture is chosen the way the table
	 * is, by the name that was asked for; the wiki's own file naming ({@code /images/Prayer_potion%284%29.png})
	 * is what says which picture is which, so nothing rests on the switch markup's data attributes.
	 */
	@Test
	public void aVariantItemsPictureIsTheVariantThatWasAskedFor()
	{
		assertEquals("https://oldschool.runescape.wiki/images/Prayer_potion%284%29.png?cb9aa",
			WikiScraper.parseItemSources(SWITCH_INFOBOX_POTION_PAGE, "Prayer potion(4)").getImageUrl());
		assertEquals("https://oldschool.runescape.wiki/images/Prayer_potion%281%29.png?cb9aa",
			WikiScraper.parseItemSources(SWITCH_INFOBOX_POTION_PAGE, "Prayer potion(1)").getImageUrl());
		assertEquals("the name is matched as the wiki writes it, not as it was typed",
			"https://oldschool.runescape.wiki/images/Prayer_potion%283%29.png?cb9aa",
			WikiScraper.parseItemSources(SWITCH_INFOBOX_POTION_PAGE, "  prayer   POTION(3) ").getImageUrl());
	}

	/**
	 * And a variant the infobox has no picture for shows the page's first, exactly as every page did before
	 * there was a choice to make - which is also what keeps every ORDINARY item page (one picture, whatever it
	 * is called) reading byte for byte as it did.
	 */
	@Test
	public void aVariantTheInfoboxHasNoPictureForFallsBackToTheFirstOne()
	{
		assertEquals("https://oldschool.runescape.wiki/images/Prayer_potion%281%29.png?cb9aa",
			WikiScraper.parseItemSources(SWITCH_INFOBOX_POTION_PAGE, "Prayer potion(6)").getImageUrl());
		assertEquals("a page whose one picture is named after something else is still that picture",
			"https://oldschool.runescape.wiki/images/Bones.png?cb9aa",
			WikiScraper.parseItemSources(BONES_PAGE, "Big bones").getImageUrl());
	}

	/**
	 * OPEN-ITEMS 1.18(c) (fixes 2026-09-17), then export finding F6 (hub 2026-09-17): a scraped {@code src} is
	 * resolved the way the wiki serves pictures - an absolute PATH hangs off the wiki's own host, and a
	 * protocol-relative {@code //host/...} is a URL already that only wants a scheme - and then the answer
	 * must BE on the wiki. A src pointing anywhere else is never downloaded: the header falls back to the
	 * picture the item's own name builds, which is what a page with no infobox picture already shows.
	 */
	@Test
	public void aPictureIsTakenOnlyFromTheWikisOwnHost()
	{
		assertEquals("a path hangs off the wiki", "https://oldschool.runescape.wiki/images/Bones.png",
			WikiScraper.parseItemSources(pageWithPicture("/images/Bones.png"), "Bones").getImageUrl());
		assertEquals("a protocol-relative wiki URL only wants a scheme",
			"https://oldschool.runescape.wiki/images/Bones.png?cb9aa",
			WikiScraper.parseItemSources(pageWithPicture("//oldschool.runescape.wiki/images/Bones.png?cb9aa"),
				"Bones").getImageUrl());
		assertEquals("and an off-host picture is not asked for at all",
			"https://oldschool.runescape.wiki/images/Big_bones.png",
			WikiScraper.parseItemSources(pageWithPicture("https://elsewhere.example/Bones.png"), "Big bones")
				.getImageUrl());
	}

	/**
	 * A quest item: a real page, a real picture, and nothing in the game drops it. Not an error, and not a
	 * page the parser mistakes for one - it walks past the creation wikitable, which has no Source column.
	 */
	@Test
	public void aQuestItemNothingDropsIsNoSourcesRatherThanAFailure()
	{
		final DropSource.Table table = WikiScraper.parseItemSources(QUEST_ITEM_PAGE, "Cadava potion");

		assertEquals(0, table.getSources().length);
		assertFalse(table.hasMoreNote());
		assertEquals("https://oldschool.runescape.wiki/images/Cadava_potion.png?cb9aa", table.getImageUrl());
	}

	/**
	 * A dosed item is FOUR sources tables on one page, and the one to read is the one headed with the dose
	 * that was asked for. Taking the first instead showed "Prayer potion(4)" over the 1-dose list - every
	 * monster, level and rarity on screen belonging to another item, with nothing downstream able to notice.
	 */
	@Test
	public void aDosedItemShowsTheDoseThatWasAskedForRatherThanTheFirstOnThePage()
	{
		final DropSource[] fourDose = WikiScraper.parseItemSources(DOSED_POTION_PAGE, "Prayer potion(4)")
			.getSources();
		assertEquals(1, fourDose.length);
		assertEquals("Kalphite Queen", fourDose[0].getSourceName());
		assertEquals("333", fourDose[0].getSourceLevel());

		final DropSource[] oneDose = WikiScraper.parseItemSources(DOSED_POTION_PAGE, "Prayer potion(1)")
			.getSources();
		assertEquals("Barrel (Shaman Caves)", oneDose[0].getSourceName());

		final DropSource[] threeDose = WikiScraper.parseItemSources(DOSED_POTION_PAGE, "Prayer potion(3)")
			.getSources();
		assertEquals("Ninja impling", threeDose[0].getSourceName());
	}

	/** The heading is matched the way the wiki writes names, not the way a search box was typed into. */
	@Test
	public void theDoseIsMatchedWithoutCaringAboutCaseOrSpacing()
	{
		assertEquals("Kalphite Queen",
			WikiScraper.parseItemSources(DOSED_POTION_PAGE, "  prayer   POTION(4) ").getSources()[0]
				.getSourceName());
	}

	/**
	 * A page that has no table for the variant asked for - Ring of dueling(8) carries (1), (3) and (4) only,
	 * and Stamina potion(1) carries (2) and (4) - shows the first, as it did before there was a choice to
	 * make. Not an error, and never an empty view over a page that plainly has sources on it.
	 */
	@Test
	public void aVariantThePageHasNoTableForFallsBackToTheFirstOne()
	{
		final String staminaPage = String.join("\n",
			"<html><body>",
			infobox("Stamina_potion(1)"),
			SOURCES_HEADING,
			variantSection("Stamina potion(2)", "Lost mahogany crate", "0"),
			variantSection("Stamina potion(4)", "Jekyll and Hyde", "0"),
			"</body></html>");

		final DropSource[] sources = WikiScraper.parseItemSources(staminaPage, "Stamina potion(1)").getSources();

		assertEquals(1, sources.length);
		assertEquals("Lost mahogany crate", sources[0].getSourceName());
	}

	/**
	 * The cap note belongs to the table under it. A page where the 1-dose list is capped and the 4-dose list
	 * is whole must not tell a user looking at the 4-dose list that there are more sources than it shows -
	 * and must still say so to a user looking at the 1-dose one.
	 */
	@Test
	public void aVariantOnlyCarriesTheCapNoteInsideItsOwnSection()
	{
		final DropSource.Table fourDose =
			WikiScraper.parseItemSources(DOSED_POTION_PAGE_FIRST_DOSE_CAPPED, "Prayer potion(4)");
		assertEquals("Kalphite Queen", fourDose.getSources()[0].getSourceName());
		assertFalse("the 1-dose list being capped says nothing about the 4-dose one", fourDose.hasMoreNote());
		assertNull(fourDose.getMoreUrl());

		final DropSource.Table oneDose =
			WikiScraper.parseItemSources(DOSED_POTION_PAGE_FIRST_DOSE_CAPPED, "Prayer potion(1)");
		assertEquals("Barrel (Shaman Caves)", oneDose.getSources()[0].getSourceName());
		assertTrue("and the note is still read for the list it stands over", oneDose.hasMoreNote());
		assertEquals(MORE_SOURCES_URL, oneDose.getMoreUrl());
	}

	/**
	 * The two parsers cannot read each other's pages: a monster's drop table has an Item column, not a
	 * Source column, so the item parse finds nothing to read on one.
	 */
	@Test
	public void aMonsterPageHasNoItemSources()
	{
		assertEquals(0, WikiScraper.parseItemSources(COW_PAGE, "Cow").getSources().length);
	}

	/** Same promise as the monster parse: a page shape it has never met is no sources, never a throw. */
	@Test
	public void aPageTheItemParserCannotReadIsSimplyNoSources()
	{
		assertEquals(0, WikiScraper.parseItemSources("", "Bones").getSources().length);
		assertEquals(0, WikiScraper.parseItemSources(null, "Bones").getSources().length);
		assertEquals(0, WikiScraper.parseItemSources("<html><body>nothing here</body></html>", "Bones")
			.getSources().length);

		// A sources table whose rows are short of cells: the rows are skipped, the page is not.
		final String ragged = "<html><body><table class=\"wikitable\"><tbody>"
			+ "<tr><th>Source</th><th>Level</th><th>Quantity</th><th>Rarity</th></tr>"
			+ "<tr><td>Only one cell</td></tr>"
			+ "<tr><td><a href=\"/w/Cow\">Cow</a></td><td>2</td><td>1</td><td>Always</td></tr>"
			+ "</tbody></table></body></html>";
		final DropSource[] sources = WikiScraper.parseItemSources(ragged, "Bones").getSources();
		assertEquals(1, sources.length);
		assertEquals("Cow", sources[0].getSourceName());
	}

	// ---------------------------------------------------------------- the item side (N6c): the request

	/** Special:Lookup, so the capitalisation the user typed does not matter - the same door monsters use. */
	@Test
	public void theItemUrlGoesThroughSpecialLookup()
	{
		assertEquals("https://oldschool.runescape.wiki/w/Special:Lookup?type=item&id=-1&name=Dragon_bones",
			WikiScraper.getItemWikiUrl("dragon bones"));
		assertEquals("https://oldschool.runescape.wiki/w/Special:Lookup?type=item&id=-1&name=Dragon_bones",
			WikiScraper.getItemWikiUrl("  DRAGON   BONES  "));
		assertEquals("https://oldschool.runescape.wiki/images/Dragon_bones.png",
			WikiScraper.getItemImageUrl("dragon bones"));
	}

	/**
	 * OPEN-ITEMS 1.11 (fixes 2026-09-17): a name carrying a "+" reaches the wiki as that name.
	 *
	 * <p>The name is a QUERY VALUE, and a raw "+" in a query string is a SPACE by the form-encoding rule every
	 * server reads a query by - so "Antidote++(4)", a name the search box offers because it comes out of the
	 * game's own item list, arrived as "Antidote  (4)" and the view came up empty for an item that exists. The
	 * decode at the bottom of this test is the wiki's own reading of the URL, done here by OkHttp's parser:
	 * that, not the spelling of the string, is what says the fix works.
	 */
	@Test
	public void anItemNameWithAPlusInItSurvivesTheQueryString()
	{
		assertEquals("https://oldschool.runescape.wiki/w/Special:Lookup?type=item&id=-1&name=Antidote%2B%2B%284%29",
			WikiScraper.getItemWikiUrl("Antidote++(4)"));

		assertEquals("read back, the wiki is asked for the item that was clicked", "Antidote++(4)",
			HttpUrl.parse(WikiScraper.getItemWikiUrl("Antidote++(4)")).queryParameter("name"));
		assertEquals("Prayer_potion(4)",
			HttpUrl.parse(WikiScraper.getItemWikiUrl("Prayer potion(4)")).queryParameter("name"));
		assertEquals("Dragon_bones",
			HttpUrl.parse(WikiScraper.getItemWikiUrl("dragon bones")).queryParameter("name"));

		// The defect itself, spelled out: the unencoded name is read by the same parser as two spaces.
		assertEquals("Antidote  (4)", HttpUrl
			.parse("https://oldschool.runescape.wiki/w/Special:Lookup?type=item&id=-1&name=Antidote++(4)")
			.queryParameter("name"));

		// And the sanitiser itself is untouched - it is what the picture URL's file name is built from too.
		assertEquals("Antidote++(4)", WikiScraper.sanitizeItemName("antidote++(4)"));
	}

	/**
	 * The rest of the punctuation family, because encoding the query value moved far more names than the
	 * "+" one (checker, fixes 2026-09-17). {@code URLEncoder} keeps only letters, digits and
	 * {@code . - * _}, so an APOSTROPHE - which a large share of real item names carry - is now written
	 * {@code %27} where it used to stand as itself. That is a different URL, so it is worth saying out loud
	 * what it must still be: the same name when the wiki reads it back. The "&" line is the one other name
	 * shape that was broken before and is not any more - a raw one would have ended the parameter.
	 */
	@Test
	public void punctuatedItemNamesAreTheSameNameOnceTheWikiReadsThemBack()
	{
		final String[][] names = {
			{"Ahrim's robetop", "Ahrim's_robetop"},
			{"Verac's flail", "Verac's_flail"},
			{"Ring of the gods", "Ring_of_the_gods"},
			{"Saradomin brew(4)", "Saradomin_brew(4)"},
			{"Bow of faerdhinen (c)", "Bow_of_faerdhinen_(c)"},
			{"Salt & pepper", "Salt_&_pepper"},
			{"Half a pie", "Half_a_pie"},
		};
		for (String[] name : names)
		{
			final String url = WikiScraper.getItemWikiUrl(name[0]);
			assertEquals("[" + name[0] + "] " + url, name[1],
				HttpUrl.parse(url).queryParameter("name"));
			assertEquals("[" + name[0] + "] and the sanitiser it is built from is untouched", name[1],
				WikiScraper.sanitizeItemName(name[0]));
		}

		// Spelled out for the one that moved: the apostrophe is escaped, and the URL is still one URL.
		assertEquals("https://oldschool.runescape.wiki/w/Special:Lookup?type=item&id=-1&name=Ahrim%27s_robetop",
			WikiScraper.getItemWikiUrl("Ahrim's robetop"));
		assertEquals("and the item query is still the only query there is", "item",
			HttpUrl.parse(WikiScraper.getItemWikiUrl("Salt & pepper")).queryParameter("type"));
	}

	/**
	 * The monster path's rewrites are about NPC pages (Dusk and Dawn to Grotesque Guardians, the moons to
	 * Lunar Chest). An item page must never be redirected by one.
	 */
	@Test
	public void theItemNameIsNotPutThroughTheMonsterRewrites()
	{
		assertEquals("Dusk", WikiScraper.sanitizeItemName("dusk"));
		assertEquals("Blood_moon", WikiScraper.sanitizeItemName("Blood moon"));
		assertEquals("the monster path does rewrite it, which is right there and wrong here",
			"Grotesque_guardians", WikiScraper.sanitizeName("dusk"));
	}

	/** The whole fetch: the plugin's own User-Agent, the item URL, and the page parsed into its sources. */
	@Test
	public void theItemFetchAsksTheWikiWithThePluginsOwnUserAgent() throws Exception
	{
		final List<Request> asked = new ArrayList<>();
		final DropSource[] sources = new WikiTables(recordingClient(asked, response(200, ResponseBody.create(HTML, BONES_PAGE))), null, null)
			.sources("dragon bones")
			.get(5, TimeUnit.SECONDS).getSources();

		assertEquals(1, asked.size());
		assertEquals("https://oldschool.runescape.wiki/w/Special:Lookup?type=item&id=-1&name=Dragon_bones",
			asked.get(0).url().toString());
		assertEquals(Constants.USER_AGENT, asked.get(0).header("User-Agent"));
		assertEquals(5, sources.length);
	}

	/** Every ending completes the future, for the reason the monster path does: the search box waits on it. */
	@Test
	public void anItemLookupAlwaysCompletes() throws Exception
	{
		assertEquals("a 404 is no sources", 0, new WikiTables(clientAnswering(response(404, ResponseBody.create(HTML, "not found"))), null, null)
			.sources("Bones")
			.get(5, TimeUnit.SECONDS).getSources().length);

		assertUnreachable(new WikiTables(clientAnswering(response(200, bodyThatFailsToRead())), null, null)
			.sources("Bones"));
	}

	// ---------------------------------------------------------------- helpers

	private static void assertUnreachable(CompletableFuture<?> answer) throws Exception
	{
		try
		{
			answer.get(5, TimeUnit.SECONDS);
			fail("the lookup should have failed");
		}
		catch (ExecutionException expected)
		{
			assertTrue(expected.getCause() instanceof IOException);
		}
	}

	private static final MediaType HTML = MediaType.parse("text/html; charset=utf-8");

	/**
	 * A client whose call hands the given response straight to the callback, on the calling thread. Only
	 * {@code newCall} is overridden, so nothing here opens a socket or starts a dispatcher thread.
	 */
	private static OkHttpClient clientAnswering(Response response)
	{
		return new OkHttpClient()
		{
			@Override
			public Call newCall(Request request)
			{
				final Call call = mock(Call.class);
				doAnswer(invocation ->
				{
					((Callback) invocation.getArgument(0)).onResponse(call, response);
					return null;
				}).when(call).enqueue(any());
				return call;
			}
		};
	}

	/**
	 * The same client, keeping every request it was handed - so a test can say what URL was asked for and
	 * with which User-Agent, which is the one thing about the new item request that the Plugin Hub cares
	 * about (a plugin was disabled once for wearing another plugin's User-Agent).
	 */
	private static OkHttpClient recordingClient(List<Request> asked, Response response)
	{
		return new OkHttpClient()
		{
			@Override
			public Call newCall(Request request)
			{
				asked.add(request);
				final Call call = mock(Call.class);
				doAnswer(invocation ->
				{
					((Callback) invocation.getArgument(0)).onResponse(call, response);
					return null;
				}).when(call).enqueue(any());
				return call;
			}
		};
	}

	private static Response response(int code, ResponseBody body)
	{
		return new Response.Builder()
			.request(new Request.Builder().url("https://oldschool.runescape.wiki/w/Cow").build())
			.protocol(Protocol.HTTP_1_1)
			.code(code)
			.message(code == 200 ? "OK" : "Not Found")
			.body(body)
			.build();
	}

	/** A body whose bytes never arrive: {@code string()} throws IOException half-way through. */
	private static ResponseBody bodyThatFailsToRead()
	{
		final Source failing = new Source()
		{
			@Override
			public long read(Buffer sink, long byteCount) throws IOException
			{
				throw new IOException("connection reset by peer");
			}

			@Override
			public Timeout timeout()
			{
				return Timeout.NONE;
			}

			@Override
			public void close()
			{
			}
		};
		return ResponseBody.create(HTML, 64, Okio.buffer(failing));
	}
}
