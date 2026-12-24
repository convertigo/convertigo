package com.twinsoft.convertigo.engine.admin.services.studio.dbo;

import static org.junit.Assert.*;
import java.lang.reflect.Proxy;
import java.util.Map;
import org.codehaus.jettison.json.JSONObject;
import org.junit.Test;
import jakarta.servlet.http.HttpServletRequest;
import com.twinsoft.convertigo.beans.core.DatabaseObject;
import com.twinsoft.convertigo.beans.flow.FlowEngine;
import com.twinsoft.convertigo.beans.flow.FlowVirtualObject;
import com.twinsoft.convertigo.beans.variables.RequestableVariable;
import com.twinsoft.convertigo.engine.flow.FlowStudioSupport;
import com.twinsoft.convertigo.engine.util.XMLUtils;

public class FlowClipboardServiceTest {
	private String copied() throws Exception {
		var document = XMLUtils.getDefaultDocumentBuilder().newDocument();
		var root = document.createElement("convertigo");
		root.setAttribute("clipboard", "copy");
		document.appendChild(root);
		var object = new FlowVirtualObject();
		object.setVirtualPath("config.example");
		object.setDefinition("{\"text\":\"<test> & é\"}");
		DboUtils.xmlCopy(document, object);
		assertEquals("flow-virtual-clipboard", root.getFirstChild().getNodeName());
		assertTrue(FlowStudioSupport.isVirtualClipboard(root.getFirstChild().getTextContent()));
		return XMLUtils.prettyPrintDOM(document);
	}

	private JSONObject request(Paste service, String xml) throws Exception {
		var parameters = Map.of("target", "example", "xml", xml);
		var request = (HttpServletRequest) Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class<?>[] {HttpServletRequest.class}, (proxy, method, args) -> {
			if (method.getName().equals("getParameter")) return parameters.get(args[0]);
			throw new AssertionError("Unexpected request access: " + method.getName());
		});
		var result = new JSONObject();
		service.getServiceResult(request, result);
		return result;
	}

	@Test public void webTransportDelegatesToVirtualCommandAndRetainsSelection() throws Exception {
		var calls = new int[1];
		var target = new FlowEngine();
		var result = request(new Paste() {
			@Override protected DatabaseObject resolveTarget(String id) { return target; }
			@Override protected JSONObject pasteVirtual(DatabaseObject destination, String payload, String position) throws Exception {
				calls[0]++;
				assertSame(target, destination);
				assertEquals("<test> & é", new JSONObject(payload).getJSONObject("value").getString("text"));
				return new JSONObject().put("done", true).put("id", "project.config.copy")
						.put("parentId", "project.config").put("selectionVirtualPath", "config.copy")
						.put("projectedRootPath", "config");
			}
		}, copied());
		assertEquals(1, calls[0]);
		assertTrue(result.getBoolean("done"));
		assertEquals("project.config.copy", result.getJSONArray("ids").getString(0));
		assertEquals("config.copy", result.getString("selectionVirtualPath"));
		assertEquals("project.config", result.getString("parentId"));
		assertEquals("config", result.getString("projectedRootPath"));
	}

	@Test public void refusedVirtualPasteDoesNotReportSuccess() throws Exception {
		var result = request(new Paste() {
			@Override protected DatabaseObject resolveTarget(String id) { return new FlowEngine(); }
			@Override protected JSONObject pasteVirtual(DatabaseObject target, String payload, String position) throws Exception {
				return new JSONObject().put("done", false).put("error", "Incompatible slot");
			}
		}, copied());
		assertFalse(result.getBoolean("done"));
		assertFalse(result.getBoolean("partial"));
		assertEquals(0, result.getJSONArray("ids").length());
		assertTrue(result.getString("error").contains("Incompatible slot"));
	}

	@Test public void invalidEnvelopeNeverReachesMutation() throws Exception {
		var service = new Paste() {
			@Override protected JSONObject pasteVirtual(DatabaseObject target, String payload, String position) {
				throw new AssertionError("Malformed input reached mutation");
			}
		};
		assertThrows(Exception.class, () -> service.pasteInto(new FlowEngine(),
				"<convertigo clipboard=\"copy\"><flow-virtual-clipboard>{}</flow-virtual-clipboard></convertigo>", new JSONObject()));
	}

	@Test public void nativeCopyKeepsTheDatabaseObjectXmlProtocol() throws Exception {
		var document = XMLUtils.getDefaultDocumentBuilder().newDocument();
		document.appendChild(document.createElement("convertigo"));
		DboUtils.xmlCopy(document, new RequestableVariable());
		var element = (org.w3c.dom.Element) document.getDocumentElement().getFirstChild();
		assertEquals(RequestableVariable.class.getName(), element.getAttribute("classname"));
		assertNotEquals("flow-virtual-clipboard", element.getNodeName());
	}

	public static class Shop extends com.twinsoft.convertigo.beans.core.Project {
		private static final long serialVersionUID = 1L;
		@Override public java.io.File getDirFile() { return new java.io.File("build/tmp/copied-flow"); }
	}

	@Test public void aCopiedFlowKeepsItsSource() throws Exception {
		var previous = com.twinsoft.convertigo.engine.Engine.theApp;
		com.twinsoft.convertigo.engine.Engine.logEngine = com.twinsoft.convertigo.engine.Engine.logBeans = org.apache.log4j.Logger.getLogger("copy-test");
		com.twinsoft.convertigo.engine.EnginePropertiesManager.initProperties();
		com.twinsoft.convertigo.engine.Engine.theApp = new com.twinsoft.convertigo.engine.Engine();
		com.twinsoft.convertigo.engine.Engine.theApp.databaseObjectsManager = new com.twinsoft.convertigo.engine.DatabaseObjectsManager() {
			@Override public Object getCompiledValue(Object value) { return value; }
		};
		try {
			var project = new Shop();
			project.setName("Shop");
			project.isImporting = true;
			var source = "const _flow = { inputs: { id: { type: \"string\" } } }\nfunction approve({ input }) {\n  return { id: input.id }\n}\n";
			var flow = new com.twinsoft.convertigo.beans.flow.Flow();
			flow.setName("approve");
			flow.setFlowSource(source);
			project.add(flow);
			// what its project saves has no source, its file has it
			assertFalse(XMLUtils.prettyPrintElement(flow.toXml(XMLUtils.getDefaultDocumentBuilder().newDocument())).contains("flowSource"));

			var document = XMLUtils.getDefaultDocumentBuilder().newDocument();
			document.appendChild(document.createElement("convertigo"));
			DboUtils.xmlCopy(document, flow);
			var element = (org.w3c.dom.Element) document.getDocumentElement().getFirstChild();
			var copy = (com.twinsoft.convertigo.beans.flow.Flow) DboUtils.xmlPaste(element, project, true);

			assertEquals("approve1", copy.getName());
			assertEquals(source.replace("function approve(", "function approve1("), copy.getFlowSource());
			assertTrue("Its file is still to be written", copy.isFlowSourceDirty());
			assertEquals(source, flow.getFlowSource());
		} finally {
			com.twinsoft.convertigo.engine.Engine.theApp = previous;
		}
	}
}
