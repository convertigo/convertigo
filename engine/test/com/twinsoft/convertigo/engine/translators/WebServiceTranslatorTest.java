/* Copyright (c) 2001-2026 Convertigo SA.
 * Licensed under the GNU Affero General Public License, version 3 or later.
 */
package com.twinsoft.convertigo.engine.translators;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.soap.MessageFactory;
import javax.xml.soap.MimeHeaders;

import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Element;

import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.sequences.GenericSequence;
import com.twinsoft.convertigo.beans.variables.RequestableMultiValuedVariable;
import com.twinsoft.convertigo.engine.Context;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.requesters.WebServiceServletRequester;
import com.twinsoft.convertigo.engine.servlets.WebServiceServlet;

import jakarta.servlet.http.HttpServletRequest;

public class WebServiceTranslatorTest {
	private static class SoapRequester extends WebServiceServletRequester {
		String target(String name) throws Exception {
			initInternalVariables();
			return getTargetParameter(name);
		}
	}

	private Context context;
	private SoapRequester requester;
	private Engine previousEngine;
	private Logger previousEngineLogger;
	private Logger previousBeansLogger;
	private Logger previousContextLogger;

	@Before
	public void setup() throws Exception {
		previousEngine = Engine.theApp;
		previousEngineLogger = Engine.logEngine;
		previousBeansLogger = Engine.logBeans;
		previousContextLogger = Engine.logContext;
		Engine.logEngine = Engine.logBeans = Engine.logContext = Logger.getLogger(getClass());
		EnginePropertiesManager.initProperties();
		Engine.theApp = new Engine();
		context = new Context("soap-text");
		context.inputDocument = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
		context.project = new Project();
		context.project.setName("SoapText");
		context.projectName = context.project.getName();

		var sequence = new GenericSequence();
		sequence.setName("Echo");
		var items = new RequestableMultiValuedVariable();
		items.setName("items");
		items.setSoapArray(true);
		sequence.addVariable(items);
		context.project.add(sequence);

		requester = new SoapRequester();
		requester.context = context;
	}

	@After
	public void restoreEngine() {
		Engine.theApp = previousEngine;
		Engine.logEngine = previousEngineLogger;
		Engine.logBeans = previousBeansLogger;
		Engine.logContext = previousContextLogger;
	}

	private void readRequest(String variables) throws Exception {
		String envelope = """
				<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
				  <s:Body><Echo>%s</Echo></s:Body>
				</s:Envelope>
				""".formatted(variables);
		var headers = new MimeHeaders();
		headers.setHeader("Content-Type", "text/xml; charset=UTF-8");
		var message = MessageFactory.newInstance().createMessage(headers,
				new ByteArrayInputStream(envelope.getBytes(StandardCharsets.UTF_8)));
		requester.inputData = Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { HttpServletRequest.class },
				(proxy, method, args) -> switch (method.getName()) {
				case "getAttribute" -> WebServiceServlet.REQUEST_MESSAGE_ATTRIBUTE.equals(args[0]) ? message : null;
				case "getRequestURI" -> "/convertigo/projects/SoapText/.wsl";
				case "getParameter" -> null;
				case "getCharacterEncoding" -> "UTF-8";
				default -> throw new UnsupportedOperationException(method.getName());
				});
	}

	private void translate(String variables) throws Exception {
		readRequest(variables);
		requester.getTranslator().buildInputDocument(context, requester.inputData);
	}

	private Element variable(int index) {
		return (Element) context.inputDocument.getElementsByTagName("variable").item(index);
	}

	@Test
	public void readsEntitiesCdataCommentsAndNewlinesAsOneScalar() throws Exception {
		translate("<text>a&amp;&lt;&gt;&#233;<![CDATA[&c]]><!-- split -->\nZ</text><empty/>");
		assertEquals("a&<>é&c\nZ", variable(0).getAttribute("value"));
		assertTrue(variable(1).hasAttribute("value"));
		assertEquals("", variable(1).getAttribute("value"));
	}

	@Test
	public void preservesTextAtDifferentParserBufferSizes() throws Exception {
		int[] lengths = { 65, 5 * 1024, 1024 * 1024 };
		var variables = new StringBuilder();
		for (int length : lengths) {
			variables.append("<text>").append("x".repeat(length - 2)).append("&amp;Z</text>");
		}
		translate(variables.toString());
		for (int i = 0; i < lengths.length; i++) {
			String expected = "x".repeat(lengths[i] - 2) + "&Z";
			assertTrue("Incomplete text at length " + lengths[i], expected.equals(variable(i).getAttribute("value")));
		}
	}

	@Test
	public void preservesArrayItemsAndStructuredValuesWithAttributes() throws Exception {
		translate("""
				<items><item>a&amp;Z</item><item>b<![CDATA[<>]]>Q</item></items>
				<structure><!-- before --><outer a="1&amp;2"><child>té<![CDATA[&<>]]>Z</child></outer></structure>
				""");
		assertEquals("a&Z", variable(0).getAttribute("value"));
		assertEquals("b<>Q", variable(1).getAttribute("value"));
		var structure = variable(2);
		assertFalse(structure.hasAttribute("value"));
		var outer = (Element) structure.getElementsByTagName("outer").item(0);
		assertEquals("1&2", outer.getAttribute("a"));
		assertEquals("té&<>Z", outer.getElementsByTagName("child").item(0).getTextContent());
	}

	@Test
	public void readsCompleteSpecialParameterValues() throws Exception {
		translate("<__context>a&amp;Z</__context><__header_Probe>x<![CDATA[<>]]><!-- split -->y</__header_Probe>");
		assertEquals("a&Z", requester.getContextName());
		var header = (Element) context.inputDocument.getElementsByTagName("header").item(0);
		assertEquals("x<>y", header.getAttribute("value"));
		readRequest("<__sequence>Ec<!-- split -->ho</__sequence>");
		assertEquals("Echo", requester.target("__sequence"));
	}
}
