/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.engine.util;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** The links of the descriptions are kept in the Markdown of the generated reference. */
public class DocumentationHelperLinkTest {

	@Test
	public void aLinkIsKept() {
		assertShort("See [Control flow](https://example.org/a#b).",
				"See <a href='https://example.org/a#b' target='_blank'>Control flow</a>.");
		assertShort("the [sort syntax](https://example.org/find.html#find-sort) of",
				"the <a target=\"_blank\" href=\"https://example.org/find.html#find-sort\" target=>sort syntax</a> of");
		assertShort("[one](../one/) and [two](https://example.org/two)",
				"<a href=\"../one/\">one</a> and <A HREF=\"https://example.org/two\">two</A>");
	}

	@Test
	public void aLinkIsKeptInEveryBlock() {
		var markdown = DocumentationHelper.longDescriptionMarkdown("Short | <p>See <a href='https://example.org/p'>the page</a>.</p>"
				+ "<ul><li><a href='https://example.org/l'>the <b>list</b></a></li></ul>"
				+ "<p><strong>Note:</strong> read <a href='https://example.org/n'>the note</a></p>");
		assertEquals("See [the page](https://example.org/p).\n\n- [the **list**](https://example.org/l)\n\n"
				+ "**Note:** read [the note](https://example.org/n)", markdown.replace("\r\n", "\n").replaceAll("\n{2,}", "\n\n"));
	}

	@Test
	public void theAddressStaysValid() {
		assertShort("[a](https://example.org/?x=1&y=2)", "<a href='https://example.org/?x=1&amp;y=2'>a</a>");
		assertShort("[a](https://example.org/a_%28b%29%20c)", "<a href='https://example.org/a_(b) c'>a</a>");
		assertShort("[https://example.org/x](https://example.org/x)", "<a href='https://example.org/x'> </a>");
	}

	@Test
	public void theOtherTagsAreStillRemoved() {
		assertShort("an anchor and an abbreviation", "an <a name='x'>anchor</a> and an <abbr title=\"href='y'\">abbreviation</abbr>");
		assertEquals("See the page", DocumentationHelper.shortDescription("See <a href='https://example.org'>the page</a>", false));
		assertEquals("See <a href='https://example.org'>the page</a>",
				DocumentationHelper.shortDescription("See <a href='https://example.org'>the page</a>", true));
	}

	private static void assertShort(String expected, String html) {
		assertEquals(expected, DocumentationHelper.shortDescriptionMarkdown(html));
	}
}
