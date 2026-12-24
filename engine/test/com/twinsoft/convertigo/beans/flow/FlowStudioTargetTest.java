/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */

package com.twinsoft.convertigo.beans.flow;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.codehaus.jettison.json.JSONException;
import org.junit.Test;

import com.twinsoft.convertigo.beans.core.Connector;
import com.twinsoft.convertigo.beans.core.DatabaseObject;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.core.Sequence;
import com.twinsoft.convertigo.beans.core.Transaction;
import com.twinsoft.convertigo.beans.transactions.HttpTransaction;
import com.twinsoft.convertigo.beans.connectors.HttpConnector;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.flow.FlowStudioSupport;

public class FlowStudioTargetTest {
	// a project holding a Flow Customers and a connector Orders with a transaction List: a sequence and a connector
	// of the same name are read by their kind
	private static final Sequence CUSTOMERS = new Flow() {
		@Override
		public String getFullQName() {
			return "Shop.sq:Customers";
		}
	};
	private static final Transaction LIST = new HttpTransaction() {
		@Override
		public String getFullQName() {
			return "Shop.cn:Orders.tr:List";
		}
	};
	private static final Connector ORDERS = new HttpConnector() {
		@Override
		public Transaction getTransactionByName(String name) {
			return "List".equals(name) ? LIST : null;
		}
	};

	private static FlowVirtualObject node(String definition) {
		var project = new Project() {
			@Override
			public String getName() {
				return "Shop";
			}

			@Override
			public Sequence getSequenceByName(String name) throws EngineException {
				if ("Customers".equals(name)) {
					return CUSTOMERS;
				}
				throw new EngineException("There is no sequence named " + name);
			}

			@Override
			public Connector getConnectorByName(String name) throws EngineException {
				if ("Orders".equals(name)) {
					return ORDERS;
				}
				throw new EngineException("There is no connector named " + name);
			}
		};
		return new FlowVirtualObject(project, "node", "node", "flow.call", "nodes[0]", "", definition) {
			@Override
			public Project getProject() {
				return project;
			}
		};
	}

	@Test public void aRequestableOfTheProjectIsQualified() {
		assertEquals("Shop.Orders", FlowStudioSupport.targetName(node("{\"block\":\"sequence.call\",\"props\":{\"requestable\":\".Orders\"}}")));
		assertEquals("Shop.Orders.List", FlowStudioSupport.targetName(node("{\"props\":{\"requestable\":\".Orders.List\"}}")));
	}

	@Test public void aRequestableOfAnotherProjectIsKept() {
		assertEquals("lib_Auth.Login", FlowStudioSupport.targetName(node("{\"props\":{\"requestable\":\"lib_Auth.Login\"}}")));
	}

	@Test public void aCalledFlowIsAFlowOfTheProject() {
		assertEquals("Shop.Customers", FlowStudioSupport.targetName(node("{\"block\":\"flow.call\",\"props\":{\"flow\":\"Customers\"}}")));
	}

	@Test public void aComponentGoesToTheFlowItCallsByItself() {
		var component = node("{\"props\":{\"entity\":\"Order\"}}");
		assertEquals("", FlowStudioSupport.targetName(component));
		component.setVirtualInfo("{\"calls\":\".Customers\"}");
		assertEquals("Shop.Customers", FlowStudioSupport.targetName(component));
		var other = node("{\"props\":{\"targetProject\":\"Stock\"}}");
		other.setVirtualInfo("{\"calls\":\".Customers\"}");
		assertEquals("Stock.Customers", FlowStudioSupport.targetName(other));
		var computed = node("{\"props\":{\"targetProject\":{\"mode\":\"source\"}}}");
		computed.setVirtualInfo("{\"calls\":\".Customers\"}");
		assertEquals("", FlowStudioSupport.targetName(computed));
	}

	private static FlowVirtualObject virtual(String path, DatabaseObject... children) {
		return new FlowVirtualObject(null, "object", "entity", "entity", path, "", "{}") {
			@Override
			public List<DatabaseObject> getDatabaseObjectChildren() {
				return List.of(children);
			}
		};
	}

	@Test public void aComponentGoesToTheEntityItNamesUnlessItNamesItsRequestable() throws Exception {
		var field = virtual("entities.Order.fields.date");
		var order = virtual("entities.Order", field);
		var engine = new FlowEngine() {
			@Override
			public List<DatabaseObject> getDatabaseObjectChildren() {
				return List.of(virtual("frontends"), virtual("entities", virtual("entities.Orders"), order));
			}
		};
		assertSame(field, FlowStudioSupport.virtualObject(engine, "entities.Order.fields.date"));
		assertNull(FlowStudioSupport.virtualObject(engine, "entities.Removed"));
		var project = new Project() {
			@Override
			public String getName() {
				return "Shop";
			}

			@Override
			public FlowEngine getFlowEngine() {
				return engine;
			}

			@Override
			public Sequence getSequenceByName(String name) {
				return CUSTOMERS;
			}
		};
		var info = "{\"calls\":\".Customers\",\"targetPath\":\"entities.Order\"}";
		assertSame(order, FlowStudioSupport.targetObject(inProject(project, "{\"props\":{\"entity\":\"Order\"}}", info)));
		assertSame(CUSTOMERS, FlowStudioSupport.targetObject(
				inProject(project, "{\"props\":{\"entity\":\"Order\",\"requestable\":\".Customers\"}}", info)));
		assertSame("an entity that does not exist: the Flow the component calls", CUSTOMERS, FlowStudioSupport.targetObject(
				inProject(project, "{\"props\":{\"entity\":\"Removed\"}}", info.replace("Order", "Removed"))));
	}

	private static FlowVirtualObject inProject(Project project, String definition, String info) throws Exception {
		var node = new FlowVirtualObject(project, "node", "node", "EntityTable", "nodes[0]", "", definition) {
			@Override
			public Project getProject() {
				return project;
			}
		};
		node.setVirtualInfo(info);
		return node;
	}

	@Test public void aComputedOrMissingNameLeadsNowhere() {
		assertEquals("", FlowStudioSupport.targetName(node("{\"block\":\"flow.call\",\"props\":{\"flow\":\"${input.name}\"}}")));
		assertEquals("", FlowStudioSupport.targetName(node("{\"block\":\"set\",\"props\":{\"flow\":\"Customers\"}}")));
		assertEquals("", FlowStudioSupport.targetName(node("{\"props\":{\"requestable\":{\"mode\":\"source\"}}}")));
		assertEquals("", FlowStudioSupport.targetName(node("")));
	}

	@Test public void theTargetIsReadByItsKindAndNamedByTheIdOfTheTree() {
		var flow = node("{\"block\":\"flow.call\",\"props\":{\"flow\":\"Customers\"}}");
		assertSame(CUSTOMERS, FlowStudioSupport.targetObject(flow));
		assertEquals("Shop.sq:Customers", FlowStudioSupport.targetObjectId(flow));
		var transaction = node("{\"props\":{\"requestable\":\".Orders.List\"}}");
		assertSame(LIST, FlowStudioSupport.targetObject(transaction));
		assertEquals("Shop.cn:Orders.tr:List", FlowStudioSupport.targetObjectId(transaction));
	}

	@Test public void aTargetThatDoesNotExistOffersNothing() {
		// the connector Orders is not a sequence: .Orders names no sequence of the project
		assertNull(FlowStudioSupport.targetObject(node("{\"props\":{\"requestable\":\".Orders\"}}")));
		assertEquals("", FlowStudioSupport.targetObjectId(node("{\"block\":\"flow.call\",\"props\":{\"flow\":\"Removed\"}}")));
		// a project that is not loaded is not loaded for a menu
		assertEquals("", FlowStudioSupport.targetObjectId(node("{\"props\":{\"requestable\":\"lib_Auth.Login\"}}")));
	}

	/** A writable node, which keeps what is written in its definition, and its nodes. */
	private static FlowVirtualObject writable(String type, String definition, DatabaseObject... children) {
		var project = new Project() {
			@Override
			public String getName() {
				return "Shop";
			}
		};
		return new FlowVirtualObject(project, "node", "node", type, "nodes[0]", "", definition) {
			@Override
			public Project getProject() {
				return project;
			}

			@Override
			public boolean isDefinitionWritable() {
				return true;
			}

			@Override
			public void setDefinitionProperty(String key, Object value) throws EngineException {
				try {
					var definition = getDefinitionObject();
					definition.getJSONObject("props").put(key, value);
					setDefinition(definition.toString());
				} catch (JSONException e) {
					throw new EngineException("test", e);
				}
			}

			@Override
			public List<DatabaseObject> getDatabaseObjectChildren() {
				return List.of(children);
			}
		};
	}

	@Test public void theNodesThatNameARenamedRequestableFollowIt() throws Exception {
		var local = writable("flow.call", "{\"props\":{\"requestable\":\".Orders\"}}");
		var qualified = writable("flow.call", "{\"props\":{\"requestable\":\"Shop.Orders\"}}");
		var called = writable("flow.call", "{\"block\":\"flow.call\",\"props\":{\"flow\":\"Orders\"}}");
		var other = writable("flow.call", "{\"props\":{\"requestable\":\".Orders2\"}}");
		var transaction = writable("flow.call", "{\"props\":{\"requestable\":\".Orders.List\"}}");
		var bare = writable("flow.call", "{\"props\":{\"requestable\":\"Orders\"}}");
		var synonym = writable("CallSequence", "{\"props\":{\"sequence\":\"Orders\"}}");
		var root = writable("flow", "{}", local, qualified, called, other, transaction, bare, synonym);
		assertTrue(FlowStudioSupport.renameTarget(root, "Shop.Orders", "Shop.Sales"));
		assertEquals(".Sales", local.getDefinitionProperty("requestable"));
		assertEquals("Shop.Sales", qualified.getDefinitionProperty("requestable"));
		assertEquals("Sales", called.getDefinitionProperty("flow"));
		assertEquals("Sales", bare.getDefinitionProperty("requestable"));
		assertEquals("Sales", synonym.getDefinitionProperty("sequence"));
		assertEquals(".Orders2", other.getDefinitionProperty("requestable"));
		// the connector of the same name is another object
		assertEquals(".Orders.List", transaction.getDefinitionProperty("requestable"));
		assertTrue(FlowStudioSupport.renameTarget(root, "Shop.Orders.", "Shop.Erp."));
		assertEquals(".Erp.List", transaction.getDefinitionProperty("requestable"));
		assertFalse(FlowStudioSupport.renameTarget(root, "Shop.Orders", "Shop.Sales"));
	}

	@Test public void thePropertiesThatReadTheResultOfARenamedRequestableFollowIt() throws Exception {
		var call = writable("CallSequence", "{\"props\":{\"requestable\":\".Orders\"}}");
		var text = writable("Text", "{\"props\":{\"text\":{\"mode\":\"source\",\"source\":{\"category\":\"requestable\","
				+ "\"actionId\":\".Orders#main\"},\"path\":[{\"kind\":\"property\",\"name\":\"Orders\"}]},"
				+ "\"hint\":\"@.Orders.rows\",\"empty\":null,\"title\":\"See .Orders\",\"other\":\"@.Orders2.rows\"}}");
		var root = writable("page", "{}", call, text);
		assertTrue(FlowStudioSupport.renameTarget(root, "Shop.Orders", "Shop.Sales"));
		var value = text.getDefinitionObject().getJSONObject("props");
		assertEquals(".Sales#main", value.getJSONObject("text").getJSONObject("source").getString("actionId"));
		assertEquals("Orders", value.getJSONObject("text").getJSONArray("path").getJSONObject(0).getString("name"));
		assertEquals("@.Sales.rows", value.getString("hint"));
		assertEquals("See .Orders", value.getString("title"));
		assertEquals("@.Orders2.rows", value.getString("other"));
	}

	@Test public void aReaderOfTheRequestableOfItsOwnProjectKeepsIt() throws Exception {
		var call = writable("CallSequence", "{\"props\":{\"requestable\":\"Depot.Orders\"}}");
		var text = writable("Text", "{\"props\":{\"own\":\"@.Orders.rows\",\"theirs\":\"@Depot.Orders.rows\"}}");
		assertTrue(FlowStudioSupport.renameTarget(writable("page", "{}", call, text), "Depot.Orders", "Depot.Sales"));
		assertEquals("@.Orders.rows", text.getDefinitionProperty("own"));
		assertEquals("@Depot.Sales.rows", text.getDefinitionProperty("theirs"));
	}

	@Test public void theCallsOfARequestableSendARenamedInput() throws Exception {
		var sent = writable("flow.call", "{\"props\":{\"requestable\":\".Orders\",\"input\":{\"id\":1,\"day\":2}}}");
		var variable = writable("Variable", "{\"props\":{\"name\":\"id\",\"value\":\"3\"}}");
		var page = writable("CallSequence", "{\"props\":{\"requestable\":\".Orders\"}}", writable("slot", "[]", variable));
		var elsewhere = writable("flow.call", "{\"props\":{\"requestable\":\".Other\",\"input\":{\"id\":1}}}");
		var root = writable("flow", "{}", sent, page, elsewhere);
		assertTrue(FlowStudioSupport.renameSentInput(root, "Shop.Orders", "id", "orderId"));
		assertEquals("{\"orderId\":1,\"day\":2}", sent.getDefinitionProperty("input").toString());
		assertEquals("orderId", variable.getDefinitionProperty("name"));
		assertEquals("{\"id\":1}", elsewhere.getDefinitionProperty("input").toString());
		assertFalse(FlowStudioSupport.renameSentInput(root, "Shop.Orders", "id", "orderId"));
	}
}
