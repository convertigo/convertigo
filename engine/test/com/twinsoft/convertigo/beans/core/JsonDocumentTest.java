package com.twinsoft.convertigo.beans.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.codehaus.jettison.json.JSONObject;
import org.junit.Test;

import com.twinsoft.convertigo.engine.util.XMLUtils;

public class JsonDocumentTest {

	@Test
	public void escapesOfTheSourceCodeAreKept() throws Exception {
		for (String code : new String[] {"doc.a.split(\"\\t\")[0]", "/\\t+/", "'C:\\\\temp\\\\new'", "'\\\\\\t'", "a\\nb\\\\nc", "\\\\"}) {
			assertEquals(code, save(code));
		}
	}

	@Test
	public void indentationTabsAreStillSavedAsSpaces() throws Exception {
		assertEquals("{\n        a(\"\\t    \");\r\n    \\    }", save("{\n\t\ta(\"\\t\t\");\r\n\t\\\t}"));
	}

	@Test
	public void theCodeIsStillSavedOnSeveralLines() throws Exception {
		assertTrue(docdata("a\n\tb").contains("a\\n\n    b"));
	}

	private String save(String code) throws Exception {
		return new JSONObject(docdata(code).replaceAll("\r?\n", "")).getString("map");
	}

	private String docdata(String code) throws Exception {
		var json = new JsonDocument();
		json.setJSONObject(new JSONObject().put("map", code));
		return json.toXml(XMLUtils.createDom()).getElementsByTagName("docdata").item(0).getTextContent();
	}
}
