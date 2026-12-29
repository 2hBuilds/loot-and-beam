package com.lootandbeam.lookup.osrswiki;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A small, forgiving HTML reader with just what {@link WikiScraper} asks of a page. It never throws on
 * broken markup.
 */
final class Html
{
	// Deeper tags stay empty, so a hostile page cannot overflow the stack of the recursive walks below.
	private static final int MAX_DEPTH = 256;

	// Lists of tag names, each name fenced by spaces for in().
	private static final String VOID = " area base br col embed hr img input keygen link meta param source track wbr ";
	private static final String RAW = " script style textarea title ";
	private static final String PRE = " pre textarea title plaintext ";
	private static final String BLOCK = " html head body frameset script noscript style meta link title frame "
		+ "noframes section nav aside hgroup header footer p h1 h2 h3 h4 h5 h6 ul ol pre div blockquote hr address "
		+ "figure figcaption form fieldset ins del dl dt dd li table caption thead tfoot tbody colgroup col tr th td "
		+ "video audio canvas details menu plaintext template article main svg math center ";
	// Start tags that end an open paragraph.
	private static final String ENDS_P = " address article aside blockquote center div dl dt dd figure "
		+ "footer h1 h2 h3 h4 h5 h6 header hr li nav ol p pre section table ul ";
	private static final String SECTIONS = " tbody thead tfoot caption colgroup ";

	private final String page;
	private final List<Element> open = new ArrayList<>();
	private int at;

	private Html(String page)
	{
		this.page = page;
		open.add(new Element("#root", ""));
	}

	static Element parse(String page)
	{
		Html reader = new Html(page);
		reader.read();
		return reader.open.get(0);
	}

	private void read()
	{
		int textFrom = 0;
		while ((at = page.indexOf('<', at)) >= 0)
		{
			char next = charAt(at + 1);
			if (!Character.isLetter(next) && next != '/' && next != '!' && next != '?')
			{
				at++;
				continue;
			}
			addText(page.substring(textFrom, at));
			if (page.startsWith("<!--", at))
			{
				skipPast("-->", at + 2);
			}
			else if (next == '/' && Character.isLetter(charAt(at + 2)))
			{
				at += 2;
				String name = readName();
				skipPast(">", at);
				endTag(name);
			}
			else if (Character.isLetter(next))
			{
				at++;
				startTag(readName());
			}
			else
			{
				skipPast(">", at);
			}
			textFrom = at;
		}
		addText(page.substring(textFrom));
	}

	private char charAt(int i)
	{
		return i < page.length() ? page.charAt(i) : 0;
	}

	private static boolean isSpace(char c)
	{
		return c == ' ' || c == '\t' || c == '\n' || c == '\f' || c == '\r';
	}

	private void skipPast(String end, int from)
	{
		int found = page.indexOf(end, from);
		at = found < 0 ? page.length() : found + end.length();
	}

	private void skipSpace()
	{
		while (isSpace(charAt(at)))
		{
			at++;
		}
	}

	/** A tag or attribute name. Takes at least one character, so the caller always moves on. */
	private String readName()
	{
		int from = at++;
		while (at < page.length() && !isSpace(page.charAt(at)) && "/>=".indexOf(page.charAt(at)) < 0)
		{
			at++;
		}
		return page.substring(from, Math.min(at, page.length())).toLowerCase();
	}

	private void startTag(String name)
	{
		Map<String, String> attributes = new HashMap<>();
		boolean selfClosed = false;
		while (true)
		{
			skipSpace();
			if (at >= page.length())
			{
				return; // the page stops inside the tag
			}
			char c = page.charAt(at);
			if (c == '>')
			{
				at++;
				break;
			}
			if (c == '/')
			{
				at++;
				selfClosed = charAt(at) == '>';
				continue;
			}
			String key = readName();
			attributes.putIfAbsent(key, readValue());
		}

		imply(name);
		Element element = new Element(name, "");
		element.attributes = attributes;
		top().add(element);
		if (selfClosed || in(VOID, name))
		{
			return;
		}
		if (in(RAW, name))
		{
			readRaw(element);
		}
		else
		{
			push(element);
		}
	}

	private void push(Element element)
	{
		if (open.size() < MAX_DEPTH)
		{
			open.add(element);
		}
	}

	private String readValue()
	{
		skipSpace();
		if (charAt(at) != '=')
		{
			return "";
		}
		at++;
		skipSpace();
		char quote = charAt(at);
		int from = at;
		if (quote == '"' || quote == '\'')
		{
			int end = page.indexOf(quote, from + 1);
			at = end < 0 ? page.length() : end + 1;
			return decode(page.substring(from + 1, end < 0 ? at : end));
		}
		while (at < page.length() && !isSpace(page.charAt(at)) && page.charAt(at) != '>')
		{
			at++;
		}
		return decode(page.substring(from, at));
	}

	/** Script, style and the like: everything up to their own end tag is one run of characters. */
	private void readRaw(Element element)
	{
		int end = page.indexOf("</", at);
		while (end >= 0 && !page.regionMatches(true, end + 2, element.tag, 0, element.tag.length()))
		{
			end = page.indexOf("</", end + 2);
		}
		int stop = end < 0 ? page.length() : end;
		// Script and style are code, not text.
		if (in(PRE, element.tag))
		{
			element.add(new Element("", decode(page.substring(at, stop))));
		}
		at = stop;
	}

	private Element top()
	{
		return open.get(open.size() - 1);
	}

	/** The end tags and table parts a page may leave out. */
	private void imply(String name)
	{
		if (in(ENDS_P, name))
		{
			close(" p ", " table td th caption button ");
		}
		if (name.equals("li"))
		{
			close(" li ", " ul ol table td th ");
		}
		else if (name.equals("td") || name.equals("th"))
		{
			close(" td th ", " tr table ");
			if (top().tag.equals("table") || in(SECTIONS, top().tag))
			{
				startImplied("tr");
			}
		}
		else if (name.equals("tr"))
		{
			close(" tr ", " table ");
			if (top().tag.equals("table"))
			{
				startImplied("tbody");
			}
		}
		else if (in(SECTIONS, name))
		{
			close(SECTIONS, " table ");
		}
	}

	private static boolean in(String list, String tag)
	{
		return list.contains(" " + tag + " ");
	}

	private void startImplied(String name)
	{
		imply(name);
		Element element = new Element(name, "");
		top().add(element);
		push(element);
	}

	/** Ends the nearest open element named in {@code targets}, unless one in {@code bounds} comes first. */
	private boolean close(String targets, String bounds)
	{
		for (int i = open.size() - 1; i > 0; i--)
		{
			String tag = open.get(i).tag;
			if (in(targets, tag))
			{
				open.subList(i, open.size()).clear();
				return true;
			}
			if (in(bounds, tag))
			{
				break;
			}
		}
		return false;
	}

	private void endTag(String name)
	{
		// A stray end tag inside a table must not close something outside it.
		if (!close(" " + name + " ", " table ") && name.equals("p"))
		{
			top().add(new Element("p", ""));
		}
	}

	private void addText(String raw)
	{
		if (!raw.isEmpty())
		{
			top().add(new Element("", decode(raw)));
		}
	}

	private static String decode(String s)
	{
		int amp = s.indexOf('&');
		if (amp < 0)
		{
			return s;
		}
		StringBuilder out = new StringBuilder(s.length());
		int done = 0;
		for (; amp >= 0; amp = s.indexOf('&', amp + 1))
		{
			int end = amp + 1;
			while (end < s.length() && end - amp < 12 && s.charAt(end) != ';' && s.charAt(end) != '&')
			{
				end++;
			}
			if (end >= s.length() || s.charAt(end) != ';')
			{
				continue;
			}
			int code = codeOf(s.substring(amp + 1, end));
			if (code >= 0)
			{
				out.append(s, done, amp).appendCodePoint(code);
				done = end + 1;
			}
		}
		return out.append(s.substring(done)).toString();
	}

	/** The character an entity stands for, or -1 to leave it as written. */
	private static int codeOf(String entity)
	{
		int named = Arrays.asList("amp", "lt", "gt", "quot", "apos", "nbsp", "ndash", "mdash", "times").indexOf(entity);
		if (named >= 0)
		{
			return "&<>\"'\u00A0\u2013\u2014\u00D7".charAt(named);
		}
		if (!entity.startsWith("#"))
		{
			return -1;
		}
		boolean hex = entity.startsWith("#x") || entity.startsWith("#X");
		try
		{
			int code = Integer.parseInt(entity.substring(hex ? 2 : 1), hex ? 16 : 10);
			return Character.isValidCodePoint(code) ? code : 0xFFFD;
		}
		catch (NumberFormatException e)
		{
			return -1;
		}
	}

	/** One element of the page, or one run of text (then {@code tag} is empty). */
	static final class Element
	{
		private final String tag;
		private final String value;
		private final List<Element> nodes = new ArrayList<>();
		private Map<String, String> attributes;
		private Element parent;
		private int index;

		private Element(String tag, String value)
		{
			this.tag = tag;
			this.value = value;
		}

		private void add(Element child)
		{
			child.parent = this;
			child.index = nodes.size();
			nodes.add(child);
		}

		String tagName()
		{
			return tag;
		}

		Element parent()
		{
			return parent;
		}

		String attr(String name)
		{
			return attributes == null ? "" : attributes.getOrDefault(name, "");
		}

		boolean hasClass(String name)
		{
			return in(" " + attr("class").replace('\n', ' ') + " ", name);
		}

		List<Element> children()
		{
			List<Element> children = new ArrayList<>();
			for (Element node : nodes)
			{
				if (!node.tag.isEmpty())
				{
					children.add(node);
				}
			}
			return children;
		}

		Element nextElementSibling()
		{
			return sibling(1);
		}

		Element previousElementSibling()
		{
			return sibling(-1);
		}

		private Element sibling(int step)
		{
			if (parent == null)
			{
				return null;
			}
			for (int i = index + step; i >= 0 && i < parent.nodes.size(); i += step)
			{
				if (!parent.nodes.get(i).tag.isEmpty())
				{
					return parent.nodes.get(i);
				}
			}
			return null;
		}

		void remove()
		{
			if (parent == null)
			{
				return;
			}
			parent.nodes.remove(index);
			for (int i = index; i < parent.nodes.size(); i++)
			{
				parent.nodes.get(i).index = i;
			}
			parent = null;
		}

		String text()
		{
			StringBuilder out = new StringBuilder();
			appendText(out);
			return out.toString().trim();
		}

		private void appendText(StringBuilder out)
		{
			if (tag.isEmpty())
			{
				appendRun(out);
				return;
			}
			if (out.length() > 0 && (in(BLOCK, tag) || tag.equals("br")))
			{
				appendSpace(out);
			}
			for (int i = 0; i < nodes.size(); i++)
			{
				Element node = nodes.get(i);
				node.appendText(out);
				// "<div>One</div>Two" reads as two words.
				if (in(BLOCK, node.tag) && i + 1 < nodes.size() && nodes.get(i + 1).tag.isEmpty())
				{
					appendSpace(out);
				}
			}
		}

		private static void appendSpace(StringBuilder out)
		{
			if (out.length() == 0 || out.charAt(out.length() - 1) != ' ')
			{
				out.append(' ');
			}
		}

		private void appendRun(StringBuilder out)
		{
			Element e = parent;
			for (int up = 0; e != null && up < 6; up++, e = e.parent)
			{
				if (in(PRE, e.tag))
				{
					out.append(value);
					return;
				}
			}
			for (int i = 0; i < value.length(); i++)
			{
				char c = value.charAt(i);
				if (isSpace(c) || c == 0xA0)
				{
					appendSpace(out);
				}
				else if (c != 0x200B && c != 0xAD)
				{
					out.append(c);
				}
			}
		}

		/** Comma lists of {@code tag}, {@code .class} and {@code tag.class}, joined by a space or {@code ~}. */
		List<Element> select(String css)
		{
			List<String[]> selectors = new ArrayList<>();
			for (String selector : css.split(","))
			{
				selectors.add(selector.trim().split(" "));
			}
			List<Element> found = new ArrayList<>();
			collect(this, selectors, found);
			return found;
		}

		Element selectFirst(String css)
		{
			List<Element> found = select(css);
			return found.isEmpty() ? null : found.get(0);
		}

		private void collect(Element root, List<String[]> selectors, List<Element> found)
		{
			for (String[] parts : selectors)
			{
				if (matches(root, parts, parts.length - 1))
				{
					found.add(this);
					break;
				}
			}
			for (Element node : nodes)
			{
				if (!node.tag.isEmpty())
				{
					node.collect(root, selectors, found);
				}
			}
		}

		/** Right to left, never looking outside {@code root}. */
		private boolean matches(Element root, String[] parts, int last)
		{
			String part = parts[last];
			int dot = part.indexOf('.');
			String name = dot < 0 ? part : part.substring(0, dot);
			if (!name.isEmpty() && !name.equals(tag) || dot >= 0 && !hasClass(part.substring(dot + 1)))
			{
				return false;
			}
			if (last == 0)
			{
				return true;
			}
			if (this == root)
			{
				return false;
			}
			if (parts[last - 1].equals("~"))
			{
				for (Element e = previousElementSibling(); e != null; e = e.previousElementSibling())
				{
					if (e.matches(root, parts, last - 2))
					{
						return true;
					}
				}
				return false;
			}
			for (Element e = parent; e != null; e = e == root ? null : e.parent)
			{
				if (e.matches(root, parts, last - 1))
				{
					return true;
				}
			}
			return false;
		}
	}
}
