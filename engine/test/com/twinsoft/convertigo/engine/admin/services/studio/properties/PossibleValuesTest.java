/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */

package com.twinsoft.convertigo.engine.admin.services.studio.properties;

import static org.junit.Assert.assertEquals;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.Test;

public class PossibleValuesTest {
	@Test public void anEmptyValueIsAValueOfTheList() throws Exception {
		var document = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
		var possibleValues = document.createElement("possibleValues");
		for (var text : new String[] { "", "Customers", "Orders" }) {
			var value = document.createElement("value");
			value.setTextContent(text);
			possibleValues.appendChild(value);
		}
		assertEquals("[\"\",\"Customers\",\"Orders\"]", Get.possibleValues(possibleValues).toString());
	}
}
