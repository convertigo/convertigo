/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.beans.flow;

import static org.junit.Assert.*;

import org.codehaus.jettison.json.JSONObject;
import org.junit.Test;

import com.twinsoft.convertigo.beans.core.DatabaseObject.ExportOption;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.util.XMLUtils;

public class FlowVirtualPropertyPathTest {
	private FlowVirtualObject object() throws Exception {
		var object = new FlowVirtualObject() {
			@Override public boolean isDefinitionWritable() { return true; }
			@Override protected Object convertEditedValue(String name, String text) {
				// Isolate projection routing from the provider's separately tested codec.
				return name.equals("id") || name.equals("$$$id") ? Integer.valueOf(text) : text;
			}
		};
		object.setVirtualKind("node");
		object.setDefinition("{\"id\":\"node\",\"comment\":\"engine\",\"disabled\":false,"
				+ "\"props\":{\"id\":5,\"disabled\":true,\"comment\":\"business\",\"$$id\":6}}");
		var definitions = new JSONObject();
		for (var key : new String[] { "id", "disabled", "comment" }) {
			definitions.put(key, new JSONObject().put("definitionPath", "props." + key));
			definitions.put("$$" + key, new JSONObject().put("definitionPath", key));
		}
		definitions.put("$$$id", new JSONObject().put("definitionPath", "props.$$id"));
		object.setVirtualInfo(new JSONObject().put("propertyDefinitions", definitions).toString());
		return object;
	}

	@Test public void readsIndependentMetadataAndBusinessValues() throws Exception {
		var object = object();
		assertEquals(5, object.getDefinitionProperty("id"));
		assertEquals("node", object.getDefinitionProperty("$$id"));
		assertEquals(6, object.getDefinitionProperty("$$$id"));
		assertEquals(true, object.getDefinitionProperty("disabled"));
		assertEquals(false, object.getDefinitionProperty("$$disabled"));
		assertEquals("engine", object.getComment());
	}

	@Test public void leavesAnUnsetBusinessValueEmptyWhateverTheInformationSays() throws Exception {
		var object = object();
		var info = object.getVirtualInfoObject();
		info.put("path", "src/page.source").put("line", 12);
		info.getJSONObject("propertyDefinitions").put("path", new JSONObject().put("definitionPath", "props.path"))
			.put("line", new JSONObject().put("readOnly", true));
		object.setVirtualInfo(info.toString());
		assertEquals("", shownValue(object, "path"));
		assertEquals("12", shownValue(object, "line"));
	}

	private static String shownValue(FlowVirtualObject object, String name) throws Exception {
		var properties = object.toXml(XMLUtils.createDom(), ExportOption.bIncludeDisplayName).getElementsByTagName("property");
		for (var i = 0; i < properties.getLength(); i++) {
			var property = (org.w3c.dom.Element) properties.item(i);
			if (name.equals(property.getAttribute("name"))) {
				return ((org.w3c.dom.Element) property.getFirstChild()).getAttribute("value");
			}
		}
		return null;
	}

	@Test public void rejectsUndeclaredAndReadOnlyPropertiesBeforeCallingTheProvider() throws Exception {
		var object = object();
		var before = object.getDefinition();
		assertFalse(object.setDynamicProperty("props", "{}"));
		assertFalse(object.setDynamicProperty("notDeclared", "value"));
		var info = object.getVirtualInfoObject();
		info.getJSONObject("propertyDefinitions").getJSONObject("$$id").put("readOnly", true);
		info.getJSONObject("propertyDefinitions").getJSONObject("$$disabled").put("hidden", true);
		object.setVirtualInfo(info.toString());
		assertThrows(com.twinsoft.convertigo.engine.EngineException.class, () -> object.setDynamicProperty("$$id", "changed"));
		assertThrows(com.twinsoft.convertigo.engine.EngineException.class, () -> object.setDynamicProperty("$$disabled", "true"));
		assertEquals(before, object.getDefinition());
	}

	@Test public void editsBusinessValuesWithoutFlatteningTheCache() throws Exception {
		var object = object();
		var before = object.getDefinitionObject();
		assertTrue(object.setDynamicProperty("#flow_property:id", "7"));
		assertTrue(object.setDynamicProperty("comment", "new business"));
		assertTrue(object.setDynamicProperty("$$$id", "8"));
		assertEquals("node", object.getDefinitionObject().getString("id"));
		assertEquals(7, object.getDefinitionObject().getJSONObject("props").getInt("id"));
		assertEquals(8, object.getDefinitionProperty("$$$id"));
		assertEquals("engine", object.getComment());
		assertEquals("new business", object.getDefinitionProperty("comment"));
		assertEquals(5, before.getJSONObject("props").getInt("id"));
	}

	@Test public void editsMetadataIndependentlyAndPreservesFalse() throws Exception {
		var object = object();
		object.setDefinitionProperty("$$disabled", true);
		object.setDefinitionProperty("disabled", false);
		object.setComment("new engine");
		assertEquals(true, object.getDefinitionObject().getBoolean("disabled"));
		assertEquals(false, object.getDefinitionObject().getJSONObject("props").getBoolean("disabled"));
		assertEquals("new engine", object.getComment());
		assertEquals("business", object.getDefinitionProperty("comment"));
	}

	@Test public void preservesLegacyNestedPropertyOnEdit() throws Exception {
		var object = new FlowVirtualObject();
		object.setDefinition("{\"id\":\"node\",\"props\":{\"value\":5}}");
		object.setDefinitionProperty("value", 6);
		assertFalse(object.getDefinitionObject().has("value"));
		assertEquals(6, object.getDefinitionProperty("value"));
	}

	@Test public void rejectsInvalidPathWithoutChangingCachedValue() throws Exception {
		var object = object();
		object.setVirtualInfo("{\"propertyDefinitions\":{\"id\":{\"definitionPath\":\"props..id\"}}}");
		var before = object.getDefinition();
		assertThrows(IllegalArgumentException.class, () -> object.setDefinitionProperty("id", 9));
		assertEquals(before, object.getDefinition());
	}

	@Test public void propertyEditsNeverInferDisplayFromBusinessKeys() throws Exception {
		var object = object();
		object.setSummary("Provider display, not node identity");
		object.setComment("new comment");
		assertEquals("Provider display, not node identity", object.getSummary());
		object.setDefinitionProperty("label", "Business label");
		assertEquals("Provider display, not node identity", object.getSummary());
	}

	@Test public void anExpressionIsShownAndEditedAsItsText() throws Exception {
		var object = object();
		object.setVirtualInfo("{\"propertyDefinitions\":{\"value\":{\"kind\":\"expression\",\"definitionPath\":\"props.value\"}}}");
		object.setDefinition("{\"props\":{\"value\":{\"mode\":\"expression\",\"expression\":\"page.rows.length\"}}}");
		var shown = XMLUtils.prettyPrintElement(object.toXml(XMLUtils.createDom(), ExportOption.bIncludeDisplayName));
		assertTrue(shown, shown.contains("value=\"page.rows.length\""));
		assertTrue(object.setDynamicProperty("value", " page.rows.filter((r) => r.open).length\n"));
		var value = (JSONObject) object.getDefinitionProperty("value");
		assertEquals("expression", value.getString("mode"));
		assertEquals("page.rows.filter((r) => r.open).length", value.getString("expression"));
	}

	@Test public void anObjectIsShownAsItsAuthorWritesItAndGivenToThePickersInItsStoredForm() throws Exception {
		var object = new FlowVirtualObject() {
			@Override protected Object convertEditedValue(String name, String text) throws EngineException {
				if (text.equals("[1, 2")) {
					throw new EngineException("Enter a valid array value.");
				}
				try {
					return "{ id: input.id }".equals(text) ? new JSONObject("{\"id\":\"${input.id}\"}") : text;
				} catch (Exception e) {
					throw new AssertionError(e);
				}
			}
		};
		object.setDefinition("{\"props\":{\"key\":{\"id\":\"${input.id}\"},\"name\":\"Order\"}}");
		object.setVirtualInfo("{\"propertyTexts\":{\"key\":\"{ id: input.id }\"},\"propertyDefinitions\":{"
				+ "\"key\":{\"kind\":\"expression\",\"definitionPath\":\"props.key\"},"
				+ "\"values\":{\"kind\":\"template\",\"definitionPath\":\"props.values\"},\"name\":{\"kind\":\"template\",\"definitionPath\":\"props.name\"}}}");
		assertEquals("{ id: input.id }", object.getProjectedPropertyValue("key"));
		assertEquals("Order", object.getProjectedPropertyValue("name"));
		assertEquals("{\"id\":\"${input.id}\"}", object.storedText("values", "{ id: input.id }"));
		assertEquals("{ ...input.row }", object.storedText("values", "{ ...input.row }"));
		assertEquals("local.row", object.storedText("values", "local.row"));
		assertEquals("the picker opens on a value being typed", "[1, 2", object.storedText("values", "[1, 2"));
		assertEquals("the picker of an expression edits the code", "{ id: input.id }", object.storedText("key", "{ id: input.id }"));
	}
}
