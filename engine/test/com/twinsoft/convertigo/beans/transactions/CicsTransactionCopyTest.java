/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.beans.transactions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;

import java.util.List;

import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Element;

import com.twinsoft.convertigo.beans.common.XMLVector;
import com.twinsoft.convertigo.engine.Engine;

/** Each execution of the transaction fills its own description of the exchanged data. */
public class CicsTransactionCopyTest {
	private Logger previousBeansLogger;

	@Before
	public void setUp() {
		previousBeansLogger = Engine.logBeans;
		Engine.logBeans = Logger.getLogger("cics-transaction-test");
	}

	@After
	public void tearDown() {
		Engine.logBeans = previousBeansLogger;
	}

	@Test
	public void eachCopyHasItsOwnInputAndOutput() throws Exception {
		var transaction = new CicsTransaction();
		transaction.setInputMap(map("CUSTOMER"));
		transaction.setOutputMap(map("BALANCE"));
		var first = transaction.clone();
		var second = transaction.clone();
		for (var name : List.of("Input", "Output")) {
			var element = prepared(first, name);
			assertNotSame(element, prepared(second, name));
			assertNotSame(element, prepared(transaction, name));
			assertSame(element, prepared(first, name));
			assertEquals("Input".equals(name) ? "CUSTOMER" : "BALANCE", element.getFirstChild().getNodeName());
		}
	}

	private static XMLVector<XMLVector<Object>> map(String field) {
		var row = new XMLVector<Object>();
		row.addAll(List.of("1", field, "", Integer.valueOf(10), "", "X(10)", ""));
		var map = new XMLVector<XMLVector<Object>>();
		map.add(row);
		return map;
	}

	/** As an execution does: the description is built when the transaction has none yet. */
	private static Element prepared(CicsTransaction transaction, String name) throws Exception {
		var field = CicsTransaction.class.getDeclaredField("cics" + name);
		field.setAccessible(true);
		if (field.get(transaction) == null) {
			var build = CicsTransaction.class.getDeclaredMethod("setCics" + name + "Element");
			build.setAccessible(true);
			build.invoke(transaction);
		}
		assertNotNull(field.get(transaction));
		return (Element) field.get(transaction);
	}
}
