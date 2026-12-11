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

import org.junit.Test;

public class FlowVirtualProjectorErrorTest {
	@Test public void theLabelSaysWhyAndWhere() {
		assertEquals("Flow tree error at line 4: Unknown block: nope",
				FlowVirtualProjector.errorSummary("Flow tree error", "Unknown block: nope\n\tat stack", 4));
	}

	@Test public void aLineAlreadyInTheReasonIsNotRepeated() {
		var reason = "JavaScript syntax error: missing } after function body (FLOWSCRIPT_V3_UNSUPPORTED at line 6).";
		assertEquals("Flow tree error: " + reason, FlowVirtualProjector.errorSummary("Flow tree error", reason, 6));
	}

	@Test public void aLongReasonIsShortened() {
		var summary = FlowVirtualProjector.errorSummary("Flow tree error", "x".repeat(500), 0);
		assertTrue(summary.length() < 230 && summary.endsWith("…"));
	}

	@Test public void noReasonKeepsTheTitle() {
		assertEquals("Unable to describe flow tree", FlowVirtualProjector.errorSummary("Unable to describe flow tree", null, 0));
	}

	@Test public void anotherLineNumberIsNotTheLine() {
		assertEquals("Flow tree error at line 4: Unexpected token (line 42)",
				FlowVirtualProjector.errorSummary("Flow tree error", "Unexpected token (line 42)", 4));
	}

	@Test public void theLineComesFromTheFirstDiagnostic() throws Exception {
		var error = new org.codehaus.jettison.json.JSONObject("{\"message\":\"refused\",\"details\":{\"diagnostics\":[{\"line\":7},{\"line\":9}]}}");
		assertEquals(7, FlowVirtualProjector.errorLine(error));
		// the form describeTree answers: details is the list of diagnostics
		assertEquals(4, FlowVirtualProjector.errorLine(new org.codehaus.jettison.json.JSONObject(
				"{\"message\":\"refused\",\"details\":[{\"line\":4},{\"line\":8}]}")));
		assertEquals(3, FlowVirtualProjector.errorLine(new org.codehaus.jettison.json.JSONObject("{\"line\":3}")));
		assertEquals(0, FlowVirtualProjector.errorLine(null));
	}
}
