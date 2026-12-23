package com.twinsoft.convertigo.engine.flow;

import static org.junit.Assert.assertEquals;

import org.codehaus.jettison.json.JSONObject;
import org.junit.Test;

/** The properties of a page that read the result of a renamed requestable, among those that only show a text. */
public class FlowRenamedReferenceTest {
	private static Object renamed(Object value, String key) {
		return FlowStudioSupport.renamedResult(value, key, "Shop.Orders", "Shop.Sales", true);
	}

	@Test public void theReferencesFollowTheNewName() throws Exception {
		assertEquals("@.Sales.items", renamed("@.Orders.items", "source"));
		assertEquals(" @Shop.Sales#main.items", renamed(" @Shop.Orders#main.items", "source"));
		assertEquals("\u00a0@.Sales.items", renamed("\u00a0@.Orders.items", "source"));
		assertEquals("\u202f@.Sales.items", renamed("\u202f@.Orders.items", "source"));
		assertEquals("Shop.Sales", renamed("Shop.Orders", "actionId"));
		assertEquals(".Sales", renamed(".Orders", "actionId"));
		assertEquals("@.OrdersOld.items", renamed("@.OrdersOld.items", "source"));
		assertEquals("@.Sales.x", ((JSONObject) renamed(new JSONObject().put("name", "@.Orders.x"), "")).getString("name"));
	}

	@Test public void aTextIsNotAReference() {
		for (var text : new String[] { "contact@Shop.Orders.example", "Shop.Orders @ 5 pm", "Write to @Shop.Orders", ".Orders @home" }) {
			assertEquals(text, renamed(text, "text"));
		}
	}
}
