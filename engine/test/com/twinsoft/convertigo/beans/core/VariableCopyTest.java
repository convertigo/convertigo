/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.beans.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import com.twinsoft.convertigo.beans.rest.QueryParameter;
import com.twinsoft.convertigo.beans.variables.RequestableVariable;

/** A value given to the copy of a variable for one request does not change the default value of the others. */
public class VariableCopyTest {

	@Test
	public void aVariableWithoutDefaultValueStaysWithoutDefaultValue() throws Exception {
		var variable = new RequestableVariable();
		var first = (RequestableVariable) variable.clone();
		var second = (RequestableVariable) variable.clone();
		first.setValueOrNull("value");
		assertEquals("value", first.getValueOrNull());
		assertNull(second.getValueOrNull());
		assertNull(variable.getValueOrNull());
		assertNull(variable.clone().getValueOrNull());
	}

	@Test
	public void aRestParameterWithoutDefaultValueStaysWithoutDefaultValue() throws Exception {
		var parameter = new QueryParameter();
		var copy = parameter.clone();
		copy.setValueOrNull("value");
		assertNull(parameter.getValueOrNull());
	}
}
