package com.lootandbeam.lookup.osrswiki;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.lootandbeam.lookup.osrswiki.Html.Element;
import java.util.List;
import org.junit.Test;

public class HtmlTest
{
	private static String text(String html)
	{
		return Html.parse(html).text();
	}

	private static String texts(List<Element> found)
	{
		StringBuilder out = new StringBuilder();
		for (Element e : found)
		{
			out.append(e.text()).append('|');
		}
		return out.toString();
	}

	@Test
	public void textCollapsesSpaceAndSplitsAtBlocks()
	{
		assertEquals("a b c", text(" a \n\t b&nbsp;&#160; c "));
		assertEquals("abcd", text("ab\u200Bc\u00ADd"));
		assertEquals("One Two Three Four", text("<div>One</div>Two<br>Three<p>Four</p>"));
		assertEquals("bold", text("<span>bo</span><b>ld</b>"));
	}

	@Test
	public void scriptStyleAndCommentsAreNotText()
	{
		assertEquals("a b", text("<!DOCTYPE html>a<script>if (x < '</div>') {}</SCRIPT><style>p{}</style><!-- <p> -->b"));
		assertEquals("A <b> title", text("<title>A <b> title</title>"));
	}

	@Test
	public void entitiesAreDecodedOnceAndUnknownOnesKept()
	{
		assertEquals("& < > \" ' _ [ \u2022 &lt;", text("&amp; &lt; &gt; &quot; &#39; &#95; &#x5B; &#8226; &amp;lt;"));
		assertEquals("&nope; & &#; a&b", text("&nope; & &#; a&b"));
		assertEquals("\uFFFD", text("&#99999999;"));
	}

	@Test
	public void attributesInEveryQuoting()
	{
		Element a = Html.parse("<A HREF='/x?a=1&amp;b=2' title=\"t > u\" data-n=5 hidden>go</a>").selectFirst("a");
		assertEquals("a", a.tagName());
		assertEquals("/x?a=1&b=2", a.attr("href"));
		assertEquals("t > u", a.attr("title"));
		assertEquals("5", a.attr("data-n"));
		assertEquals("", a.attr("hidden"));
		assertEquals("", a.attr("missing"));
	}

	@Test
	public void selectorsAnswerInDocumentOrderWithoutDuplicates()
	{
		Element doc = Html.parse("<h2><span class='head x'>A</span></h2><table class=item-drops><tr><td>B</td></tr></table>"
			+ "<div><table class='wikitable item-drops'><tr><td>C</td></tr></table></div>");
		assertEquals("A|", texts(doc.select("h2 span.head")));
		assertEquals("B|", texts(doc.select("h2 ~ table.item-drops")));
		assertEquals("A|B|C|", texts(doc.select(".item-drops, table.wikitable, h2")));
		Element table = doc.selectFirst("table.item-drops");
		assertEquals(table, table.selectFirst("table.item-drops"));
		assertNull(table.selectFirst("div table"));
	}

	@Test
	public void leftOutEndTagsAndTableBodyAreImplied()
	{
		Element doc = Html.parse("<table><tr><th>h<tr><td>1<td>2</table><ul><li>a<li>b</ul><p>c<p>d");
		assertEquals("h|1 2|", texts(doc.select("tbody tr")));
		assertEquals("h|1|2|", texts(doc.select("tr th, tr td")));
		assertEquals("a|b|", texts(doc.select("li")));
		assertEquals("c|d|", texts(doc.select("p")));
	}

	@Test
	public void siblingsParentAndRemove()
	{
		Element doc = Html.parse("<div><i>1</i> x <b>2</b> <u>3</u></div>");
		Element b = doc.selectFirst("b");
		assertEquals("i", b.previousElementSibling().tagName());
		assertEquals("u", b.nextElementSibling().tagName());
		assertEquals("div", b.parent().tagName());
		b.remove();
		assertEquals("1 x 3", doc.text());
		assertEquals(2, doc.selectFirst("div").children().size());
	}

	@Test
	public void brokenMarkupIsReadAndNeverThrows()
	{
		// a page cut off at any point is still read
		String whole = "<p class=\"a\" id='b'>x &amp; y<!-- c --><img src=z></p><script>s</script>";
		for (int cut = 0; cut <= whole.length(); cut++)
		{
			Html.parse(whole.substring(0, cut)).text();
		}
		assertEquals("a b", text("</div><div>a</span></p><p>b"));
		assertEquals("1 < 2", text("1 < 2"));
		for (String bad : new String[]{"", "<", "</", "<a", "<a href=", "<a href='x", "<!--", "<script>", "&", "<a ="})
		{
			Html.parse(bad).text();
		}
	}

	@Test(timeout = 10000)
	public void hostilePagesFinishQuickly()
	{
		for (String piece : new String[]{"<div>", "</div>", "<a b c ", "&#", "<", "<table><tr><td>"})
		{
			StringBuilder page = new StringBuilder();
			while (page.length() < 1_000_000)
			{
				page.append(piece);
			}
			Element doc = Html.parse(page.toString());
			doc.text();
			assertTrue(doc.select("h2 ~ table.item-drops").isEmpty());
		}
	}
}
