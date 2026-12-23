/*
 * Copyright (c) 2001-2026 Convertigo SA.
 * 
 * This program  is free software; you  can redistribute it and/or
 * Modify  it  under the  terms of the  GNU  Affero General Public
 * License  as published by  the Free Software Foundation;  either
 * version  3  of  the  License,  or  (at your option)  any  later
 * version.
 * 
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY;  without even the implied warranty of
 * MERCHANTABILITY  or  FITNESS  FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public
 * License along with this program;
 * if not, see <http://www.gnu.org/licenses/>.
 */

package com.twinsoft.convertigo.engine.util;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.Writer;
import java.lang.ref.WeakReference;
import java.lang.reflect.Array;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;
import javax.xml.XMLConstants;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Result;
import javax.xml.transform.Source;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerConfigurationException;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import org.apache.log4j.Logger;
import org.apache.xml.resolver.Catalog;
import org.apache.xml.resolver.tools.CatalogResolver;
import org.codehaus.jettison.json.JSONArray;
import org.codehaus.jettison.json.JSONException;
import org.codehaus.jettison.json.JSONObject;
import org.w3c.dom.Attr;
import org.w3c.dom.CDATASection;
import org.w3c.dom.DOMException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.w3c.dom.Text;
import org.xml.sax.EntityResolver;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

import com.twinsoft.convertigo.beans.common.XMLizable;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.enums.JsonOutput.JsonRoot;
import com.twinsoft.util.StringEx;

public class XMLUtils {
	static {
		pinXmlImplementations();
	}

	/**
	 * Each request runs in a new thread, so the per thread factories and document builders are created
	 * again for every request, and each creation looks its implementation up in the META-INF/services of
	 * every jar of the server and of the projects. The JAXP implementations are looked up once here and the
	 * factories are then created by class name (no system property: the other web applications of the
	 * server cannot load these classes). Xerces reads its parser configuration from a system property first:
	 * it is set to the one its lookup resolves, unless an administrator already set it.
	 * Not the Xalan DTMManager: once pinned, the documents of the XPath contexts are kept alive.
	 */
	private static String documentBuilderFactoryClassName;
	private static String saxParserFactoryClassName;
	private static String transformerFactoryClassName;

	private static void pinXmlImplementations() {
		try {
			documentBuilderFactoryClassName = DocumentBuilderFactory.newInstance().getClass().getName();
			saxParserFactoryClassName = SAXParserFactory.newInstance().getClass().getName();
			transformerFactoryClassName = TransformerFactory.newInstance().getClass().getName();
			pinXmlImplementation("org.apache.xerces.xni.parser.XMLParserConfiguration", serviceProvider(
					"org.apache.xerces.xni.parser.XMLParserConfiguration", "org.apache.xerces.parsers.XIncludeAwareParserConfiguration"));
		} catch (Throwable t) {
			// the lookups keep working as before
		}
	}

	private static void pinXmlImplementation(String name, String className) {
		if (System.getProperty(name) == null) {
			System.setProperty(name, className);
		}
	}

	/**
	 * The two implementations of each factory. PINNED: the one looked up at startup, created by class name with the
	 * class loader of the engine. JDK: the one inside the JDK (newDefaultInstance), which loads nothing with the
	 * context class loader. A requestable runs with the class loader of its project as context class loader, which
	 * looks in the jars of the project first (DirClassLoader), and Xerces and Xalan load their parts (parser
	 * configuration, serializer...) with the context class loader: when the project ships its own Xerces or Xalan,
	 * the pinned factory would get some of its classes (ClassCastException). Such a thread uses the implementation
	 * inside the JDK. The choice is made again at each use, as a thread can serve several projects and the engine.
	 */
	private static final int PINNED = 0;
	private static final int JDK = 1;

	private static final int DOCUMENT_BUILDER_FACTORY = 0;
	private static final int SAX_PARSER_FACTORY = 1;
	private static final int TRANSFORMER_FACTORY = 2;

	/** by context class loader (weak: a reloaded project gets a new one), the factories it has its own implementation of */
	private static final Map<ClassLoader, Map<Integer, Boolean>> ownImplementations = new WeakHashMap<ClassLoader, Map<Integer, Boolean>>();

	/** the choices of a thread for its current context class loader, held weakly */
	private static final class Choices {
		private WeakReference<ClassLoader> loader = new WeakReference<ClassLoader>(null);
		private int known;
		private int own;
	}

	private static final ThreadLocal<Choices> choices = ThreadLocal.withInitial(Choices::new);

	/** PINNED, or JDK when the context class loader of the thread has its own implementation of the factory */
	private static int variant(int factory) {
		ClassLoader context = Thread.currentThread().getContextClassLoader();
		if (context == null || context == XMLUtils.class.getClassLoader()) {
			return PINNED;
		}
		Choices choice = choices.get();
		if (choice.loader.get() != context) {
			choice.loader = new WeakReference<ClassLoader>(context);
			choice.known = 0;
			choice.own = 0;
		}
		int bit = 1 << factory;
		if ((choice.known & bit) == 0) {
			if (hasOwnImplementation(context, factory)) {
				choice.own |= bit;
			}
			choice.known |= bit;
		}
		return (choice.own & bit) == 0 ? PINNED : JDK;
	}

	/**
	 * True when the class loader has its own implementation of the factory: another provider in its
	 * META-INF/services, or its own copy of the pinned class.
	 */
	private static boolean hasOwnImplementation(ClassLoader context, int factory) {
		synchronized (ownImplementations) {
			Map<Integer, Boolean> known = ownImplementations.get(context);
			Boolean own = known == null ? null : known.get(factory);
			if (own != null) {
				return own;
			}
		}
		ClassLoader engine = XMLUtils.class.getClassLoader();
		String className = factory == DOCUMENT_BUILDER_FACTORY ? documentBuilderFactoryClassName
				: factory == SAX_PARSER_FACTORY ? saxParserFactoryClassName : transformerFactoryClassName;
		Class<?> type = factory == DOCUMENT_BUILDER_FACTORY ? DocumentBuilderFactory.class
				: factory == SAX_PARSER_FACTORY ? SAXParserFactory.class : TransformerFactory.class;
		boolean own = false;
		try {
			String service = "META-INF/services/" + type.getName();
			URL provider = context.getResource(service);
			URL engineProvider = engine == null ? null : engine.getResource(service);
			own = provider != null && (engineProvider == null || !provider.toExternalForm().equals(engineProvider.toExternalForm()));
			if (!own && className != null) {
				own = Class.forName(className, false, context) != Class.forName(className, false, engine);
			}
		} catch (Throwable t) {
			// not visible from the context class loader: the implementation finds its parts in its own
		}
		synchronized (ownImplementations) {
			ownImplementations.computeIfAbsent(context, loader -> new ConcurrentHashMap<Integer, Boolean>()).put(factory, own);
		}
		return own;
	}

	/**
	 * By default, the XML parsers of the JDK, which read the SOAP requests, refuse more than 100 levels of elements
	 * and more than 200 attributes in an element. At the start of the server, the depth takes the stack limit
	 * protection and the attributes the usual limit of the other StAX parsers. A limit set by the administrator, by
	 * a system property or in the XML configuration file of the JDK, is kept.
	 */
	public static void applyJdkXmlLimits() {
		long depth = RecursionGuard.getLimit();
		// 0: no limit
		applyJdkXmlLimit("jdk.xml.maxElementDepth", "100", depth <= 0 || depth > Integer.MAX_VALUE ? 0 : depth);
		applyJdkXmlLimit("jdk.xml.elementAttributeLimit", "200", 1000);
	}

	private static void applyJdkXmlLimit(String name, String jdkDefault, long limit) {
		if (System.getProperty(name) == null
				&& jdkDefault.equals(String.valueOf(DocumentBuilderFactory.newDefaultInstance().getAttribute(name)))) {
			System.setProperty(name, Long.toString(limit));
		}
	}

	private static DocumentBuilderFactory newDocumentBuilderFactory(int variant) {
		XmlUseCounter.factory();
		if (variant == JDK) {
			return DocumentBuilderFactory.newDefaultInstance();
		}
		if (documentBuilderFactoryClassName != null) {
			try {
				return DocumentBuilderFactory.newInstance(documentBuilderFactoryClassName, XMLUtils.class.getClassLoader());
			} catch (Throwable t) {
				// looked up as before
			}
		}
		return DocumentBuilderFactory.newInstance();
	}

	private static SAXParserFactory newSAXParserFactory(int variant) {
		if (variant == JDK) {
			return SAXParserFactory.newDefaultInstance();
		}
		if (saxParserFactoryClassName != null) {
			try {
				return SAXParserFactory.newInstance(saxParserFactoryClassName, XMLUtils.class.getClassLoader());
			} catch (Throwable t) {
				// looked up as before
			}
		}
		return SAXParserFactory.newInstance();
	}

	private static TransformerFactory newTransformerFactory(int variant) {
		if (variant == JDK) {
			return TransformerFactory.newDefaultInstance();
		}
		if (transformerFactoryClassName != null) {
			try {
				return TransformerFactory.newInstance(transformerFactoryClassName, XMLUtils.class.getClassLoader());
			} catch (Throwable t) {
				// looked up as before
			}
		}
		return TransformerFactory.newInstance();
	}

	private interface Setting {
		void apply() throws Exception;
	}

	/**
	 * Applies one setting of a factory, on its own: a refused setting is logged with its name, and an essential one
	 * is added to refused (the factory is then not used).
	 */
	private static void set(Object factory, String setting, boolean essential, List<String> refused, Setting apply) {
		try {
			apply.apply();
		} catch (Exception | LinkageError e) {
			if (essential) {
				refused.add(setting);
			}
			if (Engine.logEngine != null) {
				String message = "The XML factory " + factory.getClass().getName() + " refuses the setting " + setting
						+ (essential ? ", it is not used: " : ": ") + e;
				if (essential) {
					Engine.logEngine.error(message);
				} else {
					Engine.logEngine.warn(message);
				}
			}
		}
	}

	static final String SECURE_PROCESSING = XMLConstants.FEATURE_SECURE_PROCESSING;
	static final String EXTERNAL_GENERAL_ENTITIES = "http://xml.org/sax/features/external-general-entities";
	static final String EXTERNAL_PARAMETER_ENTITIES = "http://xml.org/sax/features/external-parameter-entities";
	static final String LOAD_EXTERNAL_DTD = "http://apache.org/xml/features/nonvalidating/load-external-dtd";
	static final String DISALLOW_DOCTYPE = "http://apache.org/xml/features/disallow-doctype-decl";

	/**
	 * Disables external entity resolution and external DTD access, setting by setting; with forbidDoctype, no
	 * DOCTYPE at all. Internal DTD subsets (used by some shipped XSL) keep working otherwise.
	 * @return the essential settings refused (empty: the factory can be used)
	 */
	static List<String> harden(DocumentBuilderFactory factory, boolean forbidDoctype) {
		List<String> refused = new ArrayList<String>(0);
		if (forbidDoctype) {
			set(factory, DISALLOW_DOCTYPE, true, refused, () -> factory.setFeature(DISALLOW_DOCTYPE, true));
		}
		// essential except for the secure builder, which accepts no DOCTYPE: its limits bound the expansion of entities
		set(factory, SECURE_PROCESSING, !forbidDoctype, refused, () -> factory.setFeature(SECURE_PROCESSING, true));
		if (!forbidDoctype) {
			set(factory, EXTERNAL_GENERAL_ENTITIES, true, refused, () -> factory.setFeature(EXTERNAL_GENERAL_ENTITIES, false));
			set(factory, EXTERNAL_PARAMETER_ENTITIES, true, refused, () -> factory.setFeature(EXTERNAL_PARAMETER_ENTITIES, false));
			set(factory, LOAD_EXTERNAL_DTD, true, refused, () -> factory.setFeature(LOAD_EXTERNAL_DTD, false));
		}
		set(factory, "XIncludeAware", false, refused, () -> factory.setXIncludeAware(false));
		set(factory, "ExpandEntityReferences", false, refused, () -> factory.setExpandEntityReferences(false));
		// Optional JAXP hardening, not supported by every XML implementation.
		try {
			factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
			factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
		} catch (Exception e) {
			// ACCESS_EXTERNAL_* is not supported by every XML implementation; ignore.
		}
		return refused;
	}

	/** as harden(DocumentBuilderFactory, false), for a SAX parser factory */
	static List<String> harden(SAXParserFactory factory) {
		List<String> refused = new ArrayList<String>(0);
		set(factory, SECURE_PROCESSING, true, refused, () -> factory.setFeature(SECURE_PROCESSING, true));
		set(factory, EXTERNAL_GENERAL_ENTITIES, true, refused, () -> factory.setFeature(EXTERNAL_GENERAL_ENTITIES, false));
		set(factory, EXTERNAL_PARAMETER_ENTITIES, true, refused, () -> factory.setFeature(EXTERNAL_PARAMETER_ENTITIES, false));
		set(factory, LOAD_EXTERNAL_DTD, true, refused, () -> factory.setFeature(LOAD_EXTERNAL_DTD, false));
		set(factory, "XIncludeAware", false, refused, () -> factory.setXIncludeAware(false));
		return refused;
	}

	/** a hardened document builder factory of the variant, or of the JDK if this one refuses an essential setting */
	private static DocumentBuilderFactory newHardenedDocumentBuilderFactory(int variant, boolean forbidDoctype) {
		DocumentBuilderFactory factory = newDocumentBuilderFactory(variant);
		if (!harden(factory, forbidDoctype).isEmpty()) {
			if (variant == JDK) {
				throw new IllegalStateException("The XML document builder factory of the JDK cannot be hardened");
			}
			return newHardenedDocumentBuilderFactory(JDK, forbidDoctype);
		}
		return factory;
	}

	/** a hardened SAX parser factory of the variant, or of the JDK if this one refuses an essential setting */
	private static SAXParserFactory newHardenedSAXParserFactory(int variant) {
		SAXParserFactory factory = newSAXParserFactory(variant);
		if (!harden(factory).isEmpty()) {
			if (variant == JDK) {
				throw new IllegalStateException("The SAX parser factory of the JDK cannot be hardened");
			}
			return newHardenedSAXParserFactory(JDK);
		}
		return factory;
	}

	private static String serviceProvider(String name, String defaultClassName) {
		try (InputStream is = XMLUtils.class.getClassLoader().getResourceAsStream("META-INF/services/" + name)) {
			if (is != null) {
				BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
				for (String line; (line = reader.readLine()) != null;) {
					line = line.replaceFirst("#.*", "").trim();
					if (!line.isEmpty()) {
						return line;
					}
				}
			}
		} catch (Exception e) {
			// the default implementation of the library
		}
		return defaultClassName;
	}

	/** by thread, the document builder factory, the document builder, the transformer factory and the SAX parser of each variant */
	private static final ThreadLocal<DocumentBuilderFactory[]> defaultDocumentBuilderFactories = ThreadLocal.withInitial(() -> new DocumentBuilderFactory[2]);
	private static final ThreadLocal<DocumentBuilder[]> defaultDocumentBuilders = ThreadLocal.withInitial(() -> new DocumentBuilder[2]);
	private static final ThreadLocal<TransformerFactory[]> defaultTransformerFactories = ThreadLocal.withInitial(() -> new TransformerFactory[2]);
	private static final ThreadLocal<SAXParser[]> defaultSAXParsers = ThreadLocal.withInitial(() -> new SAXParser[2]);

	private static DocumentBuilderFactory defaultDocumentBuilderFactory(int variant) {
		DocumentBuilderFactory[] factories = defaultDocumentBuilderFactories.get();
		if (factories[variant] == null) {
			DocumentBuilderFactory documentBuilderFactory = newHardenedDocumentBuilderFactory(variant, false);
			try {
				String s = EnginePropertiesManager.getProperty(PropertyName.DOCUMENT_NAMESPACE_AWARE);
				if (s.equalsIgnoreCase("true"))
					documentBuilderFactory.setNamespaceAware(true);
			}
			catch (IllegalStateException e) {
				documentBuilderFactory.setNamespaceAware(true);
			}
			factories[variant] = documentBuilderFactory;
		}
		return factories[variant];
	}

	public static DocumentBuilder getDefaultDocumentBuilder() {
		int variant = variant(DOCUMENT_BUILDER_FACTORY);
		DocumentBuilder[] builders = defaultDocumentBuilders.get();
		if (builders[variant] == null) {
			try {
				XmlUseCounter.builder();
				builders[variant] = XmlUseCounter.counting(defaultDocumentBuilderFactory(variant).newDocumentBuilder());
			} catch (ParserConfigurationException e) {
				e.printStackTrace();
				return null;
			}
		}
		return builders[variant];
	}
	
	private static TransformerFactory defaultTransformerFactory() {
		int variant = variant(TRANSFORMER_FACTORY);
		TransformerFactory[] factories = defaultTransformerFactories.get();
		if (factories[variant] == null) {
			TransformerFactory transformerFactory = newTransformerFactory(variant);
			// No FEATURE_SECURE_PROCESSING here: Xalan then rejects every attribute of the
			// literal result elements of a stylesheet (the SmtpStep XSL loses its href, src, style...).
			// The transformed documents are DOM trees already parsed by the hardened builder.
			// Optional JAXP hardening, not supported by every XML implementation.
			try {
				transformerFactory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
				transformerFactory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
			} catch (Exception e) {
				// ACCESS_EXTERNAL_* is not supported by every XML implementation; ignore.
			}
			factories[variant] = transformerFactory;
		}
		return factories[variant];
	}

	public static Transformer getNewTransformer() throws TransformerConfigurationException {
		return defaultTransformerFactory().newTransformer();
	}
	
	public static Transformer getNewTransformer(Source source) throws TransformerConfigurationException {
		return defaultTransformerFactory().newTransformer(source);
	}
	
	private static SAXParser defaultSAXParser() {
		int variant = variant(SAX_PARSER_FACTORY);
		SAXParser[] parsers = defaultSAXParsers.get();
		if (parsers[variant] == null) {
			try {
				parsers[variant] = newHardenedSAXParserFactory(variant).newSAXParser();
			} catch (Exception e) {
				e.printStackTrace();
				return null;
			}
		}
		return parsers[variant];
	}
	
	public static void saxParse(File file, DefaultHandler defaultHandler) throws SAXException, IOException {
		defaultSAXParser().parse(file, defaultHandler);
	}
	
	public static void saxParse(InputStream inputStream, DefaultHandler defaultHandler) throws SAXException, IOException {
		defaultSAXParser().parse(inputStream, defaultHandler);
	}
	
	public static String simplePrettyPrintDOM(String sDocument) {
		StringEx sxDocument = new StringEx(sDocument);
		sxDocument.replaceAll(">", ">\n");
		return sxDocument.toString();
	}

	public static String prettyPrintDOM(String sDocument) throws ParserConfigurationException, SAXException,
			IOException {
		Document document = getDefaultDocumentBuilder().parse(new InputSource(new StringReader(sDocument)));
		return XMLUtils.prettyPrintDOM(document);
	}

	public static String prettyPrintDOM(String sDocument, String relativeUriResolver)
			throws ParserConfigurationException, SAXException, IOException {
		InputSource inputSource = new InputSource(new StringReader(sDocument));
		inputSource.setSystemId(relativeUriResolver);
		Document document = getDefaultDocumentBuilder().parse(inputSource);
		return XMLUtils.prettyPrintDOM(document);
	}

	public static String prettyPrintDOM(Node node) {
		return XMLUtils.prettyPrintDOM(node.getOwnerDocument());
	}

	public static String prettyPrintDOMWithEncoding(Document doc) {
		String xmlEncoding = doc.getXmlEncoding();
		return prettyPrintDOMWithEncoding(doc, xmlEncoding == null ? "ISO-8859-1" : xmlEncoding);
	}

	public static String prettyPrintDOMWithEncoding(Document doc, String defaultEncoding) {
		StringWriter writer = new StringWriter();
		prettyPrintDOMWithEncoding(doc, defaultEncoding, writer);
		return writer.getBuffer().toString();
	}

	public static String prettyPrintDOMWithEncoding(String sDocument, String encoding)
			throws ParserConfigurationException, SAXException, IOException {
		Document document = getDefaultDocumentBuilder().parse(new InputSource(new StringReader(sDocument)));
		return XMLUtils.prettyPrintDOMWithEncoding(document, encoding);
	}

	public static void prettyPrintDOM(Document doc, Writer writer) {
		prettyPrintDOMWithEncoding(doc, "UTF-8", writer);
	}

	public static void prettyPrintDOM(Document doc, String defaultEncoding, Writer writer) {
		prettyPrintDOMWithEncoding(doc, defaultEncoding, writer);
	}
	
	public static void prettyPrintDOMWithEncoding(Document doc, String defaultEncoding, Writer writer) {
		prettyPrintDOMWithEncoding(doc, defaultEncoding, new StreamResult(writer));
	}
	
	public static void prettyPrintDOMWithEncoding(Document doc, String defaultEncoding, OutputStream outputStream) {
		prettyPrintDOMWithEncoding(doc, defaultEncoding, new StreamResult(outputStream));
	}
	
	public static void prettyPrintDOMWithEncoding(Document doc, String defaultEncoding, Result result) {
		prettyPrintDOMWithEncoding(doc, defaultEncoding, result, 4);
	}

	/** Pretty prints doc into result, each level being indented by indentAmount spaces */
	public static void prettyPrintDOMWithEncoding(Document doc, String defaultEncoding, Result result, int indentAmount) {
		Node firstChild = doc.getFirstChild();
		boolean omitXMLDeclaration = false;
		String encoding = defaultEncoding; // default Encoding char set if non
											// is found in the PI

		if ((firstChild.getNodeType() == Document.PROCESSING_INSTRUCTION_NODE)
				&& (firstChild.getNodeName().equals("xml"))) {
			omitXMLDeclaration = true;
			String piValue = firstChild.getNodeValue();
			// extract from PI the encoding Char Set
			int encodingOffset = piValue.indexOf("encoding=\"");
			if (encodingOffset != -1) {
				encoding = piValue.substring(encodingOffset + 10);
				// remove the last "
				encoding = encoding.substring(0, encoding.length() - 1);
			}
		}

		try {
			Transformer t = getNewTransformer();
			t.setOutputProperty(OutputKeys.ENCODING, encoding);
			t.setOutputProperty(OutputKeys.INDENT, "yes");
			t.setOutputProperty(OutputKeys.METHOD, "xml"); // xml, html, text
			t.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", Integer.toString(indentAmount));
			t.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, omitXMLDeclaration ? "yes" : "no");
			t.transform(new DOMSource(doc), result);
		} catch (Exception e) {
			if (!HeadWriter.isFull(result)) {
				Engine.logEngine.error("Unexpected exception while pretty print DOM", e);
			}
		}
	}

	public static String prettyPrintDOM(Document doc) {
		XmlUseCounter.serialized();
		return prettyPrintDOMWithEncoding(doc, "ISO-8859-1");
	}

	/** The first maxLength characters of prettyPrintDOM(doc), without printing the rest of the document */
	public static String prettyPrintDOMHead(Document doc, int maxLength) {
		HeadWriter writer = new HeadWriter(maxLength);
		prettyPrintDOMWithEncoding(doc, "ISO-8859-1", new StreamResult(writer));
		return writer.toString();
	}

	/** Keeps the first characters written and stops the writing once it has them */
	private static class HeadWriter extends Writer {
		private static class HeadReached extends IOException {
			private static final long serialVersionUID = 1L;

			@Override
			public synchronized Throwable fillInStackTrace() {
				return this;
			}
		}

		private final StringBuilder head = new StringBuilder();
		private final int maxLength;

		private HeadWriter(int maxLength) {
			this.maxLength = maxLength;
		}

		@Override
		public void write(char[] cbuf, int off, int len) throws IOException {
			int n = Math.min(len, maxLength - head.length());
			head.append(cbuf, off, n);
			if (head.length() >= maxLength) {
				throw new HeadReached();
			}
		}

		@Override
		public void flush() {
		}

		@Override
		public void close() {
		}

		@Override
		public String toString() {
			return head.toString();
		}

		/** true when the printing into result was stopped on purpose by a HeadWriter */
		private static boolean isFull(Result result) {
			if (result instanceof StreamResult && ((StreamResult) result).getWriter() instanceof HeadWriter) {
				HeadWriter writer = (HeadWriter) ((StreamResult) result).getWriter();
				return writer.head.length() >= writer.maxLength;
			}
			return false;
		}
	}

	/** Same as prettyPrintDOM(doc), each level being indented by indentAmount spaces */
	public static String prettyPrintDOM(Document doc, int indentAmount) {
		XmlUseCounter.serialized();
		StringWriter writer = new StringWriter();
		prettyPrintDOMWithEncoding(doc, "ISO-8859-1", new StreamResult(writer), indentAmount);
		return writer.getBuffer().toString();
	}
	
	public static String prettyPrintElement(Element elt) {
		return prettyPrintElement(elt, true, true);
	}
	
	public static String prettyPrintElement(Element elt, boolean omitXMLDeclaration, boolean bIndent) {
		Node firstChild = elt;
		String encoding = "ISO-8859-1"; // default Encoding char set if non is
										// found in the PI

		if (omitXMLDeclaration && (firstChild.getNodeType() == Document.PROCESSING_INSTRUCTION_NODE)
				&& (firstChild.getNodeName().equals("xml"))) {
			String piValue = firstChild.getNodeValue();
			// extract from PI the encoding Char Set
			int encodingOffset = piValue.indexOf("encoding=\"");
			if (encodingOffset != -1) {
				encoding = piValue.substring(encodingOffset + 10);
				// remove the last "
				encoding = encoding.substring(0, encoding.length() - 1);
			}
		}
		StringWriter strWtr = new StringWriter();
		try {
			Transformer t = getNewTransformer();
			t.setOutputProperty(OutputKeys.ENCODING, encoding);
			t.setOutputProperty(OutputKeys.INDENT, bIndent ? "yes" : "no");
			t.setOutputProperty(OutputKeys.METHOD, "xml"); // xml, html, text
			t.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "4");
			t.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, omitXMLDeclaration ? "yes" : "no");
			t.transform(new DOMSource(elt), new StreamResult(strWtr));
			return strWtr.getBuffer().toString();
		} catch (Exception e) {
			System.err.println("XML.toString(Document): " + e);
			Engine.logEngine.error("Unexpected exception", e);
			return e.getMessage();
		}
	}

	/*
	 * public static String prettyPrintElement(Element elt) { Node firstChild =
	 * elt; boolean omitXMLDeclaration = false; if ( (firstChild.getNodeType()
	 * == Document.PROCESSING_INSTRUCTION_NODE) &&
	 * (firstChild.getNodeName().equals("xml"))) omitXMLDeclaration = true;
	 * 
	 * OutputFormat format = new OutputFormat("XML", "ISO-8859-1", true);
	 * format.setLineWidth(0); format.setIndent(4);
	 * 
	 * format.setNonEscapingElements(new String[] {"SCRIPT", "script"});
	 * 
	 * format.setOmitDocumentType(true);
	 * format.setOmitXMLDeclaration(omitXMLDeclaration); StringWriter sw = new
	 * StringWriter(); XMLSerializer serializer = new XMLSerializer(sw, format);
	 * 
	 * try { serializer.serialize(elt); return sw.toString(); }
	 * catch(IOException e) { Engine.logEngine.error("Unexpected exception", e);
	 * return e.getMessage(); } }
	 * 
	 * public static String prettyPrintElement(Element elt, boolean
	 * omitXMLDeclaration, int indent) { OutputFormat format = new
	 * OutputFormat("XML", "ISO-8859-1", true); format.setLineWidth(0);
	 * format.setIndent(indent);
	 * 
	 * format.setNonEscapingElements(new String[] {"SCRIPT", "script"});
	 * 
	 * format.setOmitDocumentType(true);
	 * format.setOmitXMLDeclaration(omitXMLDeclaration); StringWriter sw = new
	 * StringWriter(); XMLSerializer serializer = new XMLSerializer(sw, format);
	 * 
	 * try { serializer.serialize(elt); return sw.toString(); }
	 * catch(IOException e) { Engine.logEngine.error("Unexpected exception", e);
	 * return e.getMessage(); } }
	 */
	public static Node writeObjectToXml(Document document, Object object) throws Exception {
		return writeObjectToXml(document, object, null);
	}

	public static Node writeObjectToXml(Document document, Object object, Object compiledValue)
			throws Exception {
		if (object == null)
			return null;
		
		if (object instanceof Enum) {
			object = ((Enum<?>) object).name();
		}
		
		// Simple objects
		if ((object instanceof Boolean) || (object instanceof Integer) || (object instanceof Double)
				|| (object instanceof Float) || (object instanceof Character) || (object instanceof Long)
				|| (object instanceof Short) || (object instanceof Byte)) {
			Element element = document.createElement(object.getClass().getName());
			element.setAttribute("value", object.toString());
			if (compiledValue != null)
				element.setAttribute("compiledValue", compiledValue.toString());
			return element;
		}
		// Strings
		else if (object instanceof String) {
			Element element = document.createElement(object.getClass().getName());
			element.setAttribute("value", object.toString());
			if (compiledValue != null) {
				element.setAttribute("compiledValueClass", compiledValue.getClass().getCanonicalName());
				element.setAttribute("compiledValue", compiledValue.toString());
			}
			return element;
		}
		// Arrays
		else if (object.getClass().getName().startsWith("[")) {
			String arrayClassName = object.getClass().getName();
			int i = arrayClassName.lastIndexOf('[');

			String itemClassName = arrayClassName.substring(i + 1);
			char c = itemClassName.charAt(itemClassName.length() - 1);
			switch (c) {
			case ';':
				itemClassName = itemClassName.substring(1, itemClassName.length() - 1);
				break;
			case 'B':
				itemClassName = "byte";
				break;
			case 'C':
				itemClassName = "char";
				break;
			case 'D':
				itemClassName = "double";
				break;
			case 'F':
				itemClassName = "float";
				break;
			case 'I':
				itemClassName = "int";
				break;
			case 'J':
				itemClassName = "long";
				break;
			case 'S':
				itemClassName = "short";
				break;
			case 'Z':
				itemClassName = "boolean";
				break;
			}

			Element element = document.createElement("array");
			element.setAttribute("classname", itemClassName);

			int len = Array.getLength(object);
			element.setAttribute("length", Integer.toString(len));

			Node subNode;
			for (int k = 0; k < len; k++) {
				subNode = writeObjectToXml(document, Array.get(object, k));
				if (subNode != null) {
					element.appendChild(subNode);
				}
			}

			return element;
		}
		// XMLization
		else if (object instanceof XMLizable) {
			Element element = document.createElement("xmlizable");
			element.setAttribute("classname", object.getClass().getName());
			element.appendChild(((XMLizable) object).writeXml(document));
			return element;
		}
		// Default serialization
		else {
			Element element = document.createElement("serializable");
			element.setAttribute("classname", object.getClass().getName());

			String objectBytesEncoded = null;
			byte[] objectBytes = null;

			// We write the object to a bytes array
			ByteArrayOutputStream outputStream = new ByteArrayOutputStream(1024);
			ObjectOutputStream objectOutputStream = new ObjectOutputStream(outputStream);
			objectOutputStream.writeObject(object);
			objectOutputStream.flush();
			outputStream.close();

			// Now, we retrieve the object bytes
			objectBytes = outputStream.toByteArray();
			objectBytesEncoded = org.apache.commons.codec.binary.Base64.encodeBase64String(objectBytes);

			CDATASection cDATASection = document.createCDATASection(new String(objectBytesEncoded));
			element.appendChild(cDATASection);

			return element;
		}
	}

	/**
	 * Package prefixes allowed when native Java deserialization is used as a
	 * fallback to read a &lt;serializable&gt; property value.
	 *
	 * Only simple value types and Convertigo's own classes are expected here;
	 * any other class is rejected as a hardening measure against unsafe object
	 * deserialization.
	 */
	private static final Set<String> SERIALIZABLE_ALLOWED_PREFIXES = Set.of(
		"java.lang.",
		"java.util.",
		"java.time.",
		"java.math.",
		"com.twinsoft.",
		"com.fasterxml.jackson."
	);

	/**
	 * Strict allow-list {@link ObjectInputFilter} guarding the
	 * &lt;serializable&gt; deserialization sink. Classes outside
	 * {@link #SERIALIZABLE_ALLOWED_PREFIXES} are rejected before instantiation.
	 * Also caps stream depth and reference counts as defense in depth.
	 */
	private static final ObjectInputFilter SERIALIZABLE_FILTER = info -> {
		Class<?> clazz = info.serialClass();
		if (clazz == null) {
			// Resource-limit check (no class involved): enforce sane bounds.
			if (info.depth() > 20 || info.references() > 1000 || info.arrayLength() > 10000) {
				return ObjectInputFilter.Status.REJECTED;
			}
			return ObjectInputFilter.Status.UNDECIDED;
		}
		while (clazz.isArray()) {
			clazz = clazz.getComponentType();
		}
		if (clazz.isPrimitive()) {
			return ObjectInputFilter.Status.ALLOWED;
		}
		String className = clazz.getName();
		for (String prefix : SERIALIZABLE_ALLOWED_PREFIXES) {
			if (className.startsWith(prefix)) {
				return ObjectInputFilter.Status.ALLOWED;
			}
		}
		Engine.logEngine.warn("Rejected deserialization of disallowed class in project XML: " + className);
		return ObjectInputFilter.Status.REJECTED;
	};

	public static Object readObjectFromXml(Element node) throws Exception {
		String nodeName = node.getNodeName();
		String nodeValue = ((Element) node).getAttribute("value");

		try {
			if (nodeName.equals("java.lang.Boolean")) {
				if (nodeValue.equalsIgnoreCase("true") || nodeValue.equalsIgnoreCase("false")) {
					return Boolean.valueOf(nodeValue);
				} else {
					return nodeValue;
				}
			} else if (nodeName.equals("java.lang.Byte")) {
				return Byte.valueOf(nodeValue);
			} else if (nodeName.equals("java.lang.Character")) {
				return Character.valueOf(nodeValue.charAt(0));
			} else if (nodeName.equals("java.lang.Integer")) {
				return Integer.valueOf(nodeValue);
			} else if (nodeName.equals("java.lang.Double")) {
				return Double.valueOf(nodeValue);
			} else if (nodeName.equals("java.lang.Float")) {
				return Float.valueOf(nodeValue);
			} else if (nodeName.equals("java.lang.Long")) {
				return Long.valueOf(nodeValue);
			} else if (nodeName.equals("java.lang.Short")) {
				return Short.valueOf(nodeValue);
			} else if (nodeName.equals("java.lang.String")) {
				return nodeValue;
			} else if (nodeName.equals("array")) {
				String className = node.getAttribute("classname");
				String length = node.getAttribute("length");
				int len = (Integer.valueOf(length)).intValue();
	
				Object array;
				if (className.equals("byte")) {
					array = new byte[len];
				} else if (className.equals("boolean")) {
					array = new boolean[len];
				} else if (className.equals("char")) {
					array = new char[len];
				} else if (className.equals("double")) {
					array = new double[len];
				} else if (className.equals("float")) {
					array = new float[len];
				} else if (className.equals("int")) {
					array = new int[len];
				} else if (className.equals("long")) {
					array = new long[len];
				} else if (className.equals("short")) {
					array = new short[len];
				} else {
					array = Array.newInstance(Class.forName(className), len);
				}
	
				Node xmlNode = null;
				NodeList nl = node.getChildNodes();
				int len_nl = nl.getLength();
				int i = 0;
				for (int j = 0; j < len_nl; j++) {
					xmlNode = nl.item(j);
					if (xmlNode.getNodeType() == Node.ELEMENT_NODE) {
						Object o = XMLUtils.readObjectFromXml((Element) xmlNode);
						Array.set(array, i, o);
						i++;
					}
				}
	
				return array;
			}
			// XMLization
			else if (nodeName.equals("xmlizable")) {
				String className = node.getAttribute("classname");
	
				Node xmlNode = findChildNode(node, Node.ELEMENT_NODE);
				Object xmlizable = Class.forName(className).getConstructor().newInstance();
				((XMLizable) xmlizable).readXml(xmlNode);
	
				return xmlizable;
			}
			// Serialization
			else if (nodeName.equals("serializable")) {
				Node cdata = findChildNode(node, Node.CDATA_SECTION_NODE);
				String objectSerializationData = cdata.getNodeValue();
				Engine.logEngine.debug("Object serialization data:\n" + objectSerializationData);
				byte[] objectBytes = org.apache.commons.codec.binary.Base64.decodeBase64(objectSerializationData);
	
				// We read the object to a bytes array
				ByteArrayInputStream inputStream = new ByteArrayInputStream(objectBytes);
				ObjectInputStream objectInputStream = new ObjectInputStream(inputStream);
				objectInputStream.setObjectInputFilter(SERIALIZABLE_FILTER);
				Object object = objectInputStream.readObject();
				inputStream.close();
	
				return object;
			}
		} catch (NumberFormatException e) {
			return nodeValue;
		}

		return null;
	}

	public static int countOccurrences(Element element) {
		int cpt = 0;
		try {
			Node node = ((Element) element.getParentNode()).getFirstChild();
			while (node != null) {
				if (node.getNodeType() == Node.ELEMENT_NODE) {
					if (element.getNodeName().equals(node.getNodeName())) {
						cpt++;
					}
				}
				node = node.getNextSibling();
			}
		} catch (Exception e) {}
		return cpt;
	}
	
	public static Node findChildNode(Node parentNode, int type) {
		Node foundNode = null;
		NodeList nl = parentNode.getChildNodes();
		int len_nl = nl.getLength();
		for (int j = 0; j < len_nl; j++) {
			foundNode = nl.item(j);
			if (foundNode.getNodeType() == type)
				return foundNode;
		}

		return null;
	}

	public static Element findNodeByAttributeValue(NodeList nodeList, String attributeName, String attributeValue) {
		// item() is null after the last node: the length of a getElementsByTagName list is not counted first
		String tmp;
		Element property;
		for (int i = 0; (property = (Element) nodeList.item(i)) != null; i++) {
			tmp = property.getAttribute(attributeName);
			if (attributeValue.equals(tmp)) {
				return property;
			}
		}
		return null;
	}

	public static Object findPropertyValue(Element databaseObjectNode, String propertyName) throws Exception {
		NodeList properties = databaseObjectNode.getElementsByTagName("property");

		Element projectNameElement = XMLUtils.findNodeByAttributeValue(properties, "name", propertyName);

		Node xmlNode = null;
		NodeList nl = projectNameElement.getChildNodes();
		int len_nl = nl.getLength();
		for (int j = 0; j < len_nl; j++) {
			xmlNode = nl.item(j);
			if (xmlNode.getNodeType() == Node.ELEMENT_NODE) {
				return XMLUtils.readObjectFromXml((Element) xmlNode);
			}
		}

		throw new EngineException("No such property ('" + propertyName + "')");
	}

	public static String findXslHref(Node node) {
		int type = node.getNodeType();

		if (type == Node.PROCESSING_INSTRUCTION_NODE) {
			String nodeName = node.getNodeName();
			if (nodeName.equalsIgnoreCase("xml-stylesheet")) {
				String nodeValue = node.getNodeValue();
				try {
					int i = nodeValue.indexOf("href=\"");
					int j = nodeValue.indexOf("\"", i + 6);
					String result = nodeValue.substring(i + 6, j);
					return result;
				} catch (StringIndexOutOfBoundsException e) {
					return null;
				}
			}
			return null;
		} else {
			NodeList children = node.getChildNodes();
			int len = children.getLength();
			for (int i = 0; i < len; i++) {
				String result = findXslHref(children.item(i));
				if (result != null)
					return result;
			}
		}
		return null;
	}

	public static void copyDocument(Document from, Document to) {
		Element root = from.getDocumentElement();
		RecursionGuard.checkDomDepth(root, "DOM document copy");
		Node node = to.importNode(root, true);
		to.getDocumentElement().appendChild(node);
	}

	public static Element findSingleElement(Element parent, String fullXPath) {
		Element elt = null;
		if (parent != null) {
			if (parent.hasChildNodes()) {
				if (fullXPath.startsWith("/"))
					fullXPath = fullXPath.substring(1);
				int index = fullXPath.indexOf("/");
				String childName = ((index != -1) ? fullXPath.substring(0, index) : fullXPath);

				NodeList list = parent.getChildNodes();
				for (int i = 0; i < list.getLength(); i++) {
					Node child = list.item(i);
					if (child.getNodeType() == Node.ELEMENT_NODE) {
						if (child.getNodeName().equalsIgnoreCase(childName)) {
							if (index == -1) {
								elt = (Element) child;
								break;
							} else {
								fullXPath = fullXPath.substring(index + 1);
								elt = findSingleElement((Element) child, fullXPath);
							}
						}
					}
				}
			}
		}
		return elt;
	}

	public static NodeList findElements(Element parent, String fullXPath) {
		NodeList list = null;
		Element elt = findSingleElement(parent, fullXPath);
		if (elt != null)
			list = ((Element) elt.getParentNode()).getElementsByTagName(elt.getNodeName());
		return list;
	}

	public static String getXPath(Element elt) {
		String xpath = "";
		if (elt != null) {
			Document doc = elt.getOwnerDocument();
			Element root = doc.getDocumentElement();
			Element parent = elt;
			while (parent != root) {
				xpath = "/" + parent.getNodeName() + xpath;
				parent = (Element) parent.getParentNode();
			}
		}
		return xpath;
	}

	public static String calcXpath(Node node) {
		return calcXpath(node, null);
	}

	/**
	 * Compute the xpath of a node relative to an anchor.
	 * 
	 * @param node
	 *            node to find the xpath from.
	 * @param anchor
	 *            the relative point to fid from.
	 * @return the computed xpath.
	 */
	public static String calcXpath(Node node, Node anchor) {
		String xpath = "";
		Node current = null;

		if (node == null || node.equals(anchor))
			return "";

		// add attribute to xpath
		if (node instanceof Attr) {
			Attr attr = (Attr) node;
			node = attr.getOwnerElement();
			xpath = '@' + attr.getName() + '/';
		}

		while ((current = node.getParentNode()) != anchor) {
			Engine.logEngine.trace("Calc Xpath : current node : " + current.getNodeName());
			NodeList childs = current.getChildNodes();
			int index = 0;
			for (int i = 0; i < childs.getLength(); i++) {
				if (childs.item(i).getNodeType() != Node.ELEMENT_NODE
						&& !childs.item(i).getNodeName().equalsIgnoreCase("#text"))
					continue;

				Engine.logEngine.trace("Calc Xpath : ==== > Child node : " + childs.item(i).getNodeName());

				// Bump the index if we have the same tag names..
				if (childs.item(i).getNodeName().equalsIgnoreCase(node.getNodeName())) {
					// tag names are equal ==> bump the index.
					index++;
					// is our node the one that is listed ?
					if (childs.item(i).equals(node))
						// We found our node in the parent node list
						break;
				}
			}
			// count the number of elements having the same tag
			int nbElements = 0;
			for (int i = 0; i < childs.getLength(); i++) {
				if (childs.item(i).getNodeName().equalsIgnoreCase(node.getNodeName())) {
					nbElements++;
				}
			}

			String name = node.getNodeName();
			if (name.equalsIgnoreCase("#text"))
				name = "text()";
			name = xpathEscapeColon(name);

			if (nbElements > 1) {
				xpath = name + "[" + index + "]/" + xpath;
			} else {
				// only one element had the same tag ==> do not compute the [xx]
				// syntax..
				xpath = name + "/" + xpath;
			}
			node = current;
		}
		if (xpath.length() > 0)
			// remove the trailing '/'
			xpath = xpath.substring(0, xpath.length() - 1);

		return xpath;
	}

	public static String xpathEscapeColon(String nameToEscape) {
		if (nameToEscape.contains(":"))
			return "*[name()=\"" + nameToEscape + "\"]";
		return nameToEscape;
	}
	
	public static String xpathGenerateConcat(String queryString) {
		String returnString = "";
		String searchString = queryString;
	    
	    int quotePosition = (searchString.indexOf("'") != -1)?searchString.indexOf("'"):searchString.indexOf("\"");
	    if (quotePosition == -1) {
	    	returnString = "'" + searchString + "'";
	    } else {
	        returnString = "concat(";
	        while (quotePosition != -1)
	        {
	            String subString = searchString.substring(0, quotePosition);
	            returnString += "'" + subString + "', ";
	            if (("'").equals(searchString.substring(quotePosition, quotePosition + 1)))
	            {
	                returnString += "\"'\", ";
	            }
	            else
	            {
	                //must be a double quote
	                returnString += "'\"', ";
	            }
	            searchString = searchString.substring(quotePosition + 1,searchString.length());
	            quotePosition = (searchString.indexOf("'") != -1)?searchString.indexOf("'"):searchString.indexOf("\"");
	        }
	        returnString += "'" + searchString + "')";
	    }
	    return returnString;
	}

	public static Document loadXml(File file) throws ParserConfigurationException, SAXException, IOException {
		Document document = getDefaultDocumentBuilder().parse(file);
		return document;
	}
	
	public static Document loadXml(String filePath) throws ParserConfigurationException, SAXException, IOException {
		return loadXml(new File(filePath));
	}

	public static Document createDom() throws ParserConfigurationException {
		Document document = getDefaultDocumentBuilder().newDocument();
		return document;
	}

	public static Document createDom(String xmlEngine) throws ParserConfigurationException {
		return createDom();
	}

	public static Document parseDOM(String xmlEngine, String xml) throws ParserConfigurationException,
			SAXException, IOException {
		Document document = getDefaultDocumentBuilder().parse(new InputSource(new StringReader(xml)));
		return document;
	}

	public static void saveXml(Document dom, String filePath) throws IOException {
		saveXml(dom, filePath, false);
	}
	
	public static void saveXml(Document dom, String filePath, boolean omitXmlDeclaration) throws IOException {
		saveXml(dom, new File(filePath), omitXmlDeclaration);
	}

	public static void saveXml(Document dom, File file) throws IOException {
		saveXml(dom, file, false);
	}
	
	public static void saveXml(Document dom, File file, boolean omitXmlDeclaration) throws IOException {
		try {
			Transformer transformer = getNewTransformer();
			transformer.setOutputProperty(OutputKeys.INDENT, "yes");
			transformer.setOutputProperty(OutputKeys.METHOD, "xml");
			transformer.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "4");
			transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, omitXmlDeclaration ? "yes" : "no");
			transformer.transform(new DOMSource(dom.getDocumentElement()), new StreamResult(file.toURI().getPath()));
		} catch (Exception e) {
			throw new IOException("saveXml failed because : " + e.getMessage());
		}
	}

	public static String getNormalizedText(Node node) {
		return getNormalizedText(node, RecursionGuard.getLimit(), node instanceof Document ? 0 : 1);
	}

	private static String getNormalizedText(Node node, long limit, int depth) {
		String res = "";
		boolean hasChildren = node.hasChildNodes();
		if (node instanceof Element || hasChildren) {
			RecursionGuard.checkDepth("DOM text extraction", limit, depth);
		}
		if (hasChildren) {
			NodeList nl = node.getChildNodes();
			for (int i = 0; i < nl.getLength(); i++) {
				if (nl.item(i).getNodeType() == Node.TEXT_NODE) {
					res += nl.item(i).getNodeValue();
				} else {
					// ignore <SCRIPT> nodes ...
					if (!nl.item(i).getNodeName().equalsIgnoreCase("script"))
						res += getNormalizedText(nl.item(i), limit, depth + 1);
				}
			}
		}
		return res;
	}

	public static void removeChilds(Node node) {
		NodeList nl = node.getChildNodes();
		for (int i = 0; i < nl.getLength(); i++)
			node.removeChild(nl.item(i));
	}

	public static void removeNode(Node node) {
		node.getParentNode().removeChild(node);
	}

	public static void removeNodeListContent(NodeList nodeList) {
		while (nodeList.getLength() > 0) {
			removeNode(nodeList.item(0));
		}
	}

	static public Document parseDOM(InputStream is) throws SAXException, IOException, EngineException {
		Document doc = getDefaultDocumentBuilder().parse(is);
		doc.normalizeDocument();
		return doc;

	}

	static public Document parseDOM(File file) throws SAXException, IOException, EngineException {
		InputStream is = null;
		try {
			return parseDOM(is = new FileInputStream(file));
		} finally {
			try {
				is.close();
			} catch (Exception e) {}
		}
	}

	static public Document parseDOM(String filename) throws SAXException, IOException, EngineException {
		return parseDOM(new File(filename));
	}

	// Builder used to parse XML coming from untrusted string input (e.g. request
	// parameters). It forbids DOCTYPE declarations entirely, so no entity can be
	// defined or referenced.
	private static final ThreadLocal<DocumentBuilder[]> secureDocumentBuilders = ThreadLocal.withInitial(() -> new DocumentBuilder[2]);

	private static DocumentBuilder secureDocumentBuilder() {
		int variant = variant(DOCUMENT_BUILDER_FACTORY);
		DocumentBuilder[] builders = secureDocumentBuilders.get();
		if (builders[variant] == null) {
			try {
				DocumentBuilderFactory factory = newHardenedDocumentBuilderFactory(variant, true);
				factory.setNamespaceAware(true);
				XmlUseCounter.builder();
				builders[variant] = XmlUseCounter.counting(factory.newDocumentBuilder());
			} catch (ParserConfigurationException e) {
				if (Engine.logEngine != null) Engine.logEngine.error("Unable to create the secure XML document builder", e);
				throw new IllegalStateException("Unable to create the secure XML document builder", e);
			}
		}
		return builders[variant];
	}

	static public Document parseDOMFromString(String sDom) throws SAXException, IOException {
		Document dom = secureDocumentBuilder().parse(new InputSource(new StringReader(sDom)));
		return dom;
	}

	static public Document parseDOMFromInputSource(InputSource inputSource) throws SAXException, IOException {
		return secureDocumentBuilder().parse(inputSource);
	}

	public static EntityResolver getEntityResolver() {
		return new EntityResolver() {
			@SuppressWarnings("resource")
			public InputSource resolveEntity(String publicId, String systemId) throws SAXException, IOException {
				if ("-//W3C//ENTITIES Latin 1 for XHTML//EN".equals(publicId))
					return new InputSource(new FileInputStream(Engine.DTD_PATH + "/xhtml-lat1.ent"));
				if ("-//W3C//ENTITIES Special for XHTML//EN".equals(publicId))
					return new InputSource(new FileInputStream(Engine.DTD_PATH + "/xhtml-special.ent"));
				if ("-//W3C//ENTITIES Symbols for XHTML//EN".equals(publicId))
					return new InputSource(new FileInputStream(Engine.DTD_PATH + "/xhtml-symbol.ent"));
				if ("-//W3C//DTD XHTML 1.0 Strict//EN".equals(publicId))
					return new InputSource(new FileInputStream(Engine.DTD_PATH + "/xhtml1-strict.dtd"));
				if ("-//W3C//DTD XHTML 1.0 Transitional//EN".equals(publicId))
					return new InputSource(new FileInputStream(Engine.DTD_PATH + "/xhtml1-transitional.dtd"));
				return new InputSource(new FileInputStream(systemId));
			}
		};
	}
	
	public static CatalogResolver getCatalogResolver() {
		return new CatalogResolver() {

			@Override
			public Catalog getCatalog() {
				return super.getCatalog();
			}

			@Override
			public String getResolvedEntity(String publicId, String systemId) {
				return super.getResolvedEntity(publicId, systemId);
			}

			@Override
			public Source resolve(String href, String base) throws TransformerException {
				return super.resolve(href, base);
			}

			@SuppressWarnings("resource")
			@Override
			public InputSource resolveEntity(String publicId, String systemId) {
				try {
					if ("-//W3C//ENTITIES Latin 1 for XHTML//EN".equals(publicId))
						return new InputSource(new FileInputStream(Engine.DTD_PATH + "/xhtml-lat1.ent"));
					if ("-//W3C//ENTITIES Special for XHTML//EN".equals(publicId))
						return new InputSource(new FileInputStream(Engine.DTD_PATH + "/xhtml-special.ent"));
					if ("-//W3C//ENTITIES Symbols for XHTML//EN".equals(publicId))
						return new InputSource(new FileInputStream(Engine.DTD_PATH + "/xhtml-symbol.ent"));
					if ("-//W3C//DTD XHTML 1.0 Strict//EN".equals(publicId))
						return new InputSource(new FileInputStream(Engine.DTD_PATH + "/xhtml1-strict.dtd"));
					if ("-//W3C//DTD XHTML 1.0 Transitional//EN".equals(publicId))
						return new InputSource(new FileInputStream(Engine.DTD_PATH + "/xhtml1-transitional.dtd"));
				}
				catch (FileNotFoundException e) {}
				return super.resolveEntity(publicId, systemId);
			}
        };
	}
	
	public static String getCDataText(String s) {
		String cdataText = "";
		try {
			if (!s.equals("")) {
				Document dom = createDom("java");
				Element root = dom.createElement("root");
				CDATASection cDATASection = dom.createCDATASection(s);
				root.appendChild(cDATASection);
				dom.appendChild(root);

				cdataText = prettyPrintElement(root, true, true);
				cdataText = cdataText.replaceAll("<root>", "");
				cdataText = cdataText.replaceAll("</root>", "");

				String cdataStart = "<![CDATA[";
				if (cdataText.startsWith(cdataStart)) {
					int i = cdataText.substring(cdataStart.length()).indexOf(cdataStart);
					if (i < 0) {
						cdataText = cdataText.replaceAll("<!\\[CDATA\\[", "");
						cdataText = cdataText.replaceAll("\\]\\]>", "");
					}
				}
			}
		} catch (ParserConfigurationException e) {
		}
		return cdataText;
	}

	public static String getCDataXml(String s) {
		return getCDataText(s);//return StringEscapeUtils.escapeXml(getCDataText(s));
	}

	public static String readXmlText(Node node) {
		String text = "";
		try {
	        if (node != null && node.hasChildNodes()) {
	            NodeList childNodes = node.getChildNodes();
	            int len = childNodes.getLength();
	            
	            for (int i = 0 ; i < len ; i++) {
	            	Node item = childNodes.item(i);
					switch (item.getNodeType()) {
						case Node.CDATA_SECTION_NODE:
						case Node.TEXT_NODE:
							String nodevalue = item.getNodeValue();
							nodevalue = (nodevalue == null) ? "":nodevalue;
							text += nodevalue;
							break;
						default:
							break;
					}
	            }
	        }
		}
		catch (Exception e) {}
		return text;
	}
	
	public static int MAX_XML_SIZE_FOR_LOG_INFO = 5;
	public static int MAX_XML_SIZE_FOR_LOG_DEBUG = 100;

	public static void logXml(Document document, Logger log, String message) {
		if (document != null && log.isInfoEnabled()) {
			XmlUseCounter.serialized();
			// only the head of a big document is logged below TRACE: the document is printed up to that size,
			// plus one character to know it is longer
			String xml = log.isTraceEnabled() ? prettyPrintDOM(document) : prettyPrintDOMHead(document,
					(log.isDebugEnabled() ? MAX_XML_SIZE_FOR_LOG_DEBUG : MAX_XML_SIZE_FOR_LOG_INFO) * 1000 + 1);

			if (xml.length() > MAX_XML_SIZE_FOR_LOG_INFO * 1000) {
				if (!log.isDebugEnabled()) {
					log.info(message
							+ "\n[XML size is > " + MAX_XML_SIZE_FOR_LOG_INFO
							+ "KB, enable DEBUG log level for this logger to see " + MAX_XML_SIZE_FOR_LOG_DEBUG
							+ " or TRACE for all!]\n"
							+ "[Extract limited to the first " + MAX_XML_SIZE_FOR_LOG_INFO + "KB]\n"
							+ xml.substring(0, MAX_XML_SIZE_FOR_LOG_INFO * 1000)
							+ "... (see the more message in DEBUG log level or TRACE for all)");
				} else if (xml.length() > MAX_XML_SIZE_FOR_LOG_DEBUG * 1000) {
					if (!log.isTraceEnabled()) {
						log.debug(message
								+ "\n[XML size is > " + MAX_XML_SIZE_FOR_LOG_DEBUG
								+ "KB, enable TRACE log level for this logger to see it completly!]\n"
								+ "[Extract limited to the first " + MAX_XML_SIZE_FOR_LOG_DEBUG + "KB]\n"
								+ xml.substring(0, MAX_XML_SIZE_FOR_LOG_DEBUG * 1000)
								+ "... (see the complete message in TRACE log level)");
					} else {
						log.trace(message + ":\n" + xml);
					}
				} else {
					log.debug(message + ":\n" + xml);
				}
			} else {
				log.info(message + ":\n" + xml);
			}
		}
	}
	
	public static Node[] toNodeArray(NodeList nl) {
		Node[] res = new Node[nl.getLength()];
		for (int i = 0 ; i < res.length ; i++) {
			res[i] = nl.item(i);
		}
		return res;
	}
	
	public static List<Node> toArrayList(NodeList nl) {
		List<Node> res = new ArrayList<Node>();
		for (int i = 0 ; i < nl.getLength() ; i++) {
			res.add(nl.item(i));
		}
		return res;
	}
	
	public static List<Node> toArrayList(NodeList nl, boolean clone, boolean deep) {
		if (clone) {
			List<Node> res = new ArrayList<Node>();
			for (int i = 0 ; i < nl.getLength() ; i++) {
				res.add(nl.item(i).cloneNode(deep));
			}
			return res;
		}
		return toArrayList(nl);
	}
	
	public static NodeList toNodeList(List<Node> nl) {	
		Document doc = getDefaultDocumentBuilder().newDocument();
		Element root = doc.createElement("root");
		for (Node n : nl) {
			root.appendChild(doc.adoptNode(n));
		}
		return root.getChildNodes();
	}
	
	public static void spreadNamespaces(Node node, String tns, boolean overwrite) {
		Document doc = node instanceof Document ? (Document) node : node.getOwnerDocument();
		boolean isParent = false;
		while (node != null) {
			Node next = null;
			if (!isParent && node.getNodeType() == Node.ELEMENT_NODE) {
				if (node.getNamespaceURI() == null) {
					node = doc.renameNode(node, tns, node.getNodeName());
				} else {
					if (overwrite) {
						tns = node.getNamespaceURI();
					}
				}
				NamedNodeMap nodeMap = node.getAttributes();
				int nodeMapLengthl = nodeMap.getLength();
				for (int i = 0; i < nodeMapLengthl; i++) {
					Node attr = nodeMap.item(i);
					if (attr.getNamespaceURI() == null) {
						doc.renameNode(attr, tns, attr.getNodeName());
					}
				}
			}
			isParent = (isParent || (next = node.getFirstChild()) == null) && (next = node.getNextSibling()) == null;
			node = isParent ? node.getParentNode() : next;
			if (isParent && node != null) {
				if (overwrite) {
					tns = node.getNamespaceURI();
				}
			}
		}
	}
	
	@SuppressWarnings("unchecked")
	public static <N extends Node> N setNamespace(N node, String tns) {
		return (N) node.getOwnerDocument().renameNode(node, tns, node.getNodeName());
	}
	
	public static NodeList asNodeList(String...strings) {
		Document doc = getDefaultDocumentBuilder().newDocument();
		Element root = doc.createElement("root");
		for (String string : strings) {
			root.appendChild(doc.createTextNode(string));
		}
		return root.getChildNodes();
	}

	/**
	 * Check if a name is XML-compliant.
	 * @param xmlName the XML name
	 * @return true if the provided name is XML compliant or false otherwise
	 */
	public static boolean checkName(String xmlName) {
		try {
			createDom("java").createElement(xmlName);
			return true;
		} catch (DOMException e) {
			return false;
		} catch (ParserConfigurationException e) {
			// Should never occur
			return false;
		}
	}

	public static Document copyDocumentWithoutNamespace(Document document) throws ParserConfigurationException {
		RecursionGuard.checkDomDepth(document, "DOM document copy without namespaces");
		Document newDocument = XMLUtils.createDom("java");
		copyNodeWithoutNamespace(newDocument, newDocument, document);
		return newDocument;
	}
	
	private static void copyNodeWithoutNamespace(Document document, Node parentNode, Node sourceNode) {
		Node destinationNode;
		if (sourceNode instanceof Document) {
			destinationNode = parentNode;
		} else {
			if (sourceNode instanceof Element) {
				String localName = XMLUtils.getLocalName(sourceNode);
				destinationNode = document.createElement(localName);
				
				// Copy attributes
				NamedNodeMap attributes = sourceNode.getAttributes();
				for (int i = 0; i < attributes.getLength(); i++) {
					Node sourceAttribute = attributes.item(i);
					
					String prefix = XMLUtils.getPrefix(sourceAttribute);
					
					if (!prefix.equalsIgnoreCase("xmlns")) {
						((Element) destinationNode).setAttribute(XMLUtils.getLocalName(sourceAttribute),
								sourceAttribute.getNodeValue());
					}
				}
			} else {
				destinationNode = document.importNode(sourceNode, false);
			}
			
			parentNode.appendChild(destinationNode);
		}
		
		NodeList childNodes = sourceNode.getChildNodes();
		int len = childNodes.getLength();
		for (int i = 0; i < len; i++) {
			XMLUtils.copyNodeWithoutNamespace(document, destinationNode, childNodes.item(i));
		}
	}
	
	public static String getPrefix(Node node) {
		String prefix = node.getPrefix();
		if (prefix == null) {
			prefix = node.getNodeName();
							
			// If the document is not namespace aware, we must split the attribute name
			// with ':' character.
			int i = prefix.indexOf(':');
			if (i != -1) {
				prefix = prefix.substring(0, i);
			}
		}
		
		return prefix;
	}
	
	public static String getLocalName(Node node) {
		String localName = node.getLocalName();
		if (localName == null) {
			localName = node.getNodeName();
							
			// If the document is not namespace aware, we must split the tag name
			// with ':' character.
			int i = localName.indexOf(':');
			if (i != -1) {
				localName = localName.substring(i+1);
			}
		}
		
		return localName;
	}
	
	public static final class XmlToJsonDepthException extends JSONException {
		private static final long serialVersionUID = 1L;

		private XmlToJsonDepthException(long maxDepth) {
			super(RecursionGuard.limitMessage("XML to JSON conversion", maxDepth));
		}
	}

	// Check before conversion, including nested elements read through getTextContent().
	private static void checkXmlToJsonDepth(Element root) throws XmlToJsonDepthException {
		long limit = RecursionGuard.getLimit();
		if (RecursionGuard.exceedsDomDepth(root, limit)) {
			throw new XmlToJsonDepthException(limit);
		}
	}

	/*
	 * Walk the children with getFirstChild and getNextSibling, never with getChildNodes:
	 * the Xerces node lists share a per document cache that is not thread-safe, even for reading. The branches of a
	 * ParallelStep convert their own parts of the same sequence document at the same time: through that cache, a
	 * branch read the children of another element (wrong JSON) or an element as its own child (endless recursion).
	 */
	private static Object getValue(Element elt, boolean ignoreStepIds, boolean useType) throws JSONException {
		Object value = null;
		try {
			if (elt.hasAttribute("type")) {
				String type = elt.getAttribute("type");

				if (type.equals("object")) {
					JSONObject jsonObject = new JSONObject();

					for (Node node = elt.getFirstChild(); node != null; node = node.getNextSibling()) {
						if (node instanceof Element) {
							Element child = (Element) node;
							String childName = child.hasAttribute("originalKeyName") ? child.getAttribute("originalKeyName") : child.getTagName();
							Object childValue = getValue(child, ignoreStepIds, useType);
							
							if (childValue != null) {
								jsonObject.put(childName, childValue);
							} else {
								convertElement(child, jsonObject, ignoreStepIds, useType);
							}
						}
					}
					value = jsonObject;
				} else if (type.equals("array")) {
					JSONArray array = new JSONArray();

					for (Node node = elt.getFirstChild(); node != null; node = node.getNextSibling()) {
						if (node instanceof Element) {
							Element child = (Element) node;
							Object childValue = getValue(child, ignoreStepIds, useType);
							
							if (childValue != null) {
								array.put(childValue);
							} else {
								JSONObject obj = new JSONObject();
								array.put(obj);
								convertElement(child, obj, ignoreStepIds, useType);
							}
						}
					}

					value = array;
				} else if (type.equals("string")) {
					value = elt.getTextContent();
				} else if (type.equals("boolean")) {
					value = Boolean.parseBoolean(elt.getTextContent());
				} else if (type.equals("null")) {
					value = JSONObject.NULL;
				} else if (type.equals("number")) {
					try {
						value = Long.parseLong(elt.getTextContent());
					} catch (Exception e) {
						value = Double.parseDouble(elt.getTextContent());
					}
				} else if (type.equals("integer")) {
					value = Integer.parseInt(elt.getTextContent());
				} else if (type.equals("long")) {
					value = Long.parseLong(elt.getTextContent());
				} else if (type.equals("double")) {
					value = Double.parseDouble(elt.getTextContent());
				} else if (type.equals("float")) {
					value = Float.parseFloat(elt.getTextContent());
				}
			}
		} catch (Exception e) {
			// not an Error: a StackOverflowError caught here was retried by handleElement at each level, for hours
			Engine.logEngine.debug("failed to convert the element " + elt.getTagName(), e);
		}
		
		return value;
	}
	
	public static void handleElement(Element elt, JSONObject obj, boolean ignoreStepIds, boolean useType) throws JSONException {
		checkXmlToJsonDepth(elt);
		convertElement(elt, obj, ignoreStepIds, useType);
	}

	private static void convertElement(Element elt, JSONObject obj, boolean ignoreStepIds, boolean useType) throws JSONException {
		String key = elt.getTagName();
		JSONObject value = new JSONObject();
		
		for (Node node = elt.getFirstChild(); node != null; node = node.getNextSibling()) {
			if (node instanceof Element) {
				Element child = (Element) node;
				Object childValue = useType ? getValue(child, ignoreStepIds, useType) : null;
				
				if (childValue != null) {
					String childName = child.hasAttribute("originalKeyName") ? child.getAttribute("originalKeyName") : child.getTagName();
					value.accumulate(childName, childValue);
				} else {
					convertElement(child, value, ignoreStepIds, useType);
				}
			}
		}

		JSONObject c8o = new JSONObject();
		JSONObject attr = new JSONObject();
		NamedNodeMap nnm = elt.getAttributes();
		
		for (int i = 0; i < nnm.getLength(); i++) {
			Node node = nnm.item(i);
			if (ignoreStepIds && (!node.getNodeName().equals("step_id"))) {
				if (node.getNodeName().startsWith("c8o_")) {
					c8o.accumulate(node.getNodeName(), node.getNodeValue());
				} else {
					attr.accumulate(node.getNodeName(), node.getNodeValue());
				}
			}
		}

		// using 'type' attribute only
		if (c8o.length() == 0) {
			if (value.length() == 0) {
				String content = elt.getTextContent();
				if (attr.length() == 0) {
					obj.accumulate(key, content);
				} else {
					value.accumulate("text", content);
				}
			}

			if (attr.length() != 0) {
				value.accumulate("attr", attr);
			}

			if (value.length() != 0) {
				obj.accumulate(key, value);
			}
		}
		// using 'type' attribute and/or 'c8o_xxxx' attributes (for REST compliance)
		else {
			if (value.length() == 0) {
				if (c8o.has("c8o_emptyObject")) {
					value = new JSONObject();
					if (attr.length() == 0 && !c8o.has("c8o_needAttr")) {
						if (c8o.has("c8o_arrayOfSingle")) {
							obj.accumulate(key, new JSONArray().put(value));
						} else {
							obj.accumulate(key, value);
						}
					}
				} else {
					Object content = c8o.has("c8o_nullObject") ? JSONObject.NULL : elt.getTextContent();
					if (attr.length() == 0 && !c8o.has("c8o_needAttr")) {
						if (c8o.has("c8o_arrayOfSingle")) {
							obj.accumulate(key, new JSONArray().put(content));
						} else {
							obj.accumulate(key, content);
						}
					} else {
						value.accumulate("text", content);
					}
				}
			}

			if (attr.length() != 0 || c8o.has("c8o_needAttr")) {
				value.accumulate("attr", attr);
			}

			if (value.length() != 0) {
				if (c8o.has("c8o_arrayOfSingle")) {
					obj.accumulate(key, new JSONArray().put(value));
				} else {
					obj.accumulate(key, value);
				}
			}
		}
	}
	
	public static String XmlToJson(Element elt, boolean ignoreStepIds) throws JSONException {
		return(XmlToJson(elt, ignoreStepIds, false));
	}

	public static String XmlToJson(Element elt, boolean ignoreStepIds, boolean useType) throws JSONException {
		return (XmlToJson(elt, ignoreStepIds, useType, JsonRoot.docNode));
	}
	
	public static String XmlToJson(Element elt, boolean ignoreStepIds, boolean useType, JsonRoot jsonRoot) throws JSONException {
		checkXmlToJsonDepth(elt);
		JSONObject json = null;
		Object value = null;
		if (useType && elt.hasAttribute("type") && jsonRoot == null) {
			value = getValue(elt, ignoreStepIds, useType);
			if (value instanceof JSONObject) {
				json = (JSONObject) value;
			} else if (value instanceof String) {
				value = JSONObject.quote((String) value, false);
			}
		}
		
		if (value == null) {
			json = new JSONObject();
			convertElement(elt, json, ignoreStepIds, useType);
		}
		
		if (json != null && jsonRoot != null && !jsonRoot.equals(JsonRoot.docNode)) {
			json = json.getJSONObject(elt.getTagName());
			if (jsonRoot.equals(JsonRoot.docChildNodes)) {
				json.remove("attr");
			}
		}
		if (json != null) {
			setEscapeForwardSlashAlways(json, false);
		}
		String jsonString = json != null ? json.toString(1) : value.toString();
		return jsonString;
	}

	/**
	 * XmlToJson(elt, ignoreStepIds, true, JsonRoot.docChildNodes) with the JSON kept as text by Sequence.jsonNativeOutput
	 * added as is under their keys, or null when one of these keys is also in the XML.
	 */
	public static String XmlToJson(Element elt, boolean ignoreStepIds, Collection<JsonNativeOutput> nativeOutputs) throws JSONException {
		Object json = XmlToJsonResponse(elt, ignoreStepIds, nativeOutputs, "UTF-8");
		return json instanceof com.twinsoft.convertigo.engine.json.JsonStreamedResponse ? json.toString() : (String) json;
	}

	/**
	 * XmlToJson(elt, ignoreStepIds, nativeOutputs), or the response the servlet writes in stream when one of the
	 * outputs is read and written in stream (JsonStreamOutput); null when a key is in both.
	 */
	public static Object XmlToJsonResponse(Element elt, boolean ignoreStepIds, Collection<JsonNativeOutput> nativeOutputs, String charset) throws JSONException {
		JSONObject children = null;
		if (elt != null) {
			JSONObject json = new JSONObject();
			handleElement(elt, json, ignoreStepIds, true);
			children = json.optJSONObject(elt.getTagName());
		}
		if (children == null) {
			children = new JSONObject();
		}
		children.remove("attr");
		boolean hasChildElement = false;
		for (Node child = elt == null ? null : elt.getFirstChild(); child != null && !hasChildElement; child = child.getNextSibling()) {
			hasChildElement = child.getNodeType() == Node.ELEMENT_NODE;
		}
		if (!hasChildElement) {
			// the text handleElement gives a document holding only attributes, which a document with children has not
			children.remove("text");
		}
		// the outputs of a native sequence that were XML: in the XML part, in their order (a native sequence has no XML)
		List<JsonNativeOutput> appended = new ArrayList<JsonNativeOutput>(nativeOutputs.size());
		for (JsonNativeOutput nativeOutput : nativeOutputs) {
			if (nativeOutput.isLegacy()) {
				children.accumulate(nativeOutput.getKey(), legacyValue(nativeOutput.toJSONString()));
			} else {
				appended.add(nativeOutput);
			}
		}
		nativeOutputs = appended;
		for (JsonNativeOutput nativeOutput : nativeOutputs) {
			if (children.has(nativeOutput.getKey())) {
				return null;
			}
		}
		setEscapeForwardSlashAlways(children, false);
		// the kept JSON is written as is after what the XML gives, without being copied through a JSONObject: the
		// answer is written in stream by the servlet, each output from its data, by chunks (its text is not held)
		String xmlPart = children.toString(1);
		boolean empty = children.length() == 0;
		return new com.twinsoft.convertigo.engine.json.JsonStreamedResponse(xmlPart.substring(0, xmlPart.length() - (empty ? 1 : 2)),
				empty, nativeOutputs, charset);
	}

	/** the value the XML of a JSON to XML step gives back in the JSON answer */
	private static Object legacyValue(String json) {
		try {
			return new org.codehaus.jettison.json.JSONTokener(json.trim()).nextValue();
		} catch (JSONException e) {
			return json;
		}
	}

	public static void jsonToXml(Object object, Element element) throws JSONException {
		jsonToXml(object, null, element, true, true, false, "item");
	}
	
	public static void jsonToXml(Object object, String objectKey, Element parentElement, boolean includeDataType, boolean compactArray, String arrayChildrenTag) throws JSONException {
		jsonToXml(object, objectKey, parentElement, false, includeDataType, compactArray, arrayChildrenTag);
	}
	
	public static void jsonToXml(Object object, String objectKey, Element parentElement, boolean modifyElement, boolean includeDataType, boolean compactArray, String arrayChildrenTag) throws JSONException {
		long limit = RecursionGuard.getLimit();
		if (RecursionGuard.exceedsJsonDepth(object, limit)) {
			throw new JSONException(RecursionGuard.limitMessage("JSON to XML conversion", limit));
		}
		Engine.logBeans.trace("Converting JSON to XML with key: " + objectKey);
		convertJsonToXml(object, objectKey, parentElement, modifyElement, includeDataType, compactArray, arrayChildrenTag);
	}

	private static void convertJsonToXml(Object object, String objectKey, Element parentElement, boolean modifyElement, boolean includeDataType, boolean compactArray, String arrayChildrenTag) throws JSONException {
		Document doc = parentElement.getOwnerDocument();

		if ("_attachments".equals(parentElement.getNodeName()) && "item".equals(arrayChildrenTag) && object instanceof JSONObject) {
			// special case when retrieving attachments with Couch : attachment name is the object key
			((JSONObject) object).put("name", objectKey);
			objectKey = "attachment";
			parentElement.setAttribute("type", "array");
		}
		
		// Normalize object key
		String originalObjectKey = objectKey;
		if (objectKey != null) {
			if (objectKey.length() == 0) {
				objectKey = "_";
			} else if (objectKey.matches("^\\s+$")) {
				objectKey = objectKey.replaceAll("\\s", "_");
			} else {
				objectKey = StringUtils.normalize(objectKey);
			}
		}

		// JSON object value case
		if (object instanceof JSONObject) {
			JSONObject json = (JSONObject) object;

			Element element = doc.createElement(objectKey == null ? "object" : objectKey);
			if (objectKey != null && !objectKey.equals(originalObjectKey)) {
				element.setAttribute("originalKeyName", originalObjectKey);
			}

			if (compactArray || modifyElement) {
				if (objectKey == null) {
					element = parentElement;
				} else {
					parentElement.appendChild(element);
				}
			} else {
				parentElement.appendChild(element);
			}

			if (includeDataType) {
				element.setAttribute("type", "object");
			}

			String[] keys = new String[json.length()];
			
			int index = 0;
			for (Iterator<String> i = GenericUtils.cast(json.keys()); i.hasNext();) {
				keys[index++] = i.next();
			}
			
			for (String key: keys) {
				convertJsonToXml(json.get(key), key, element, false, includeDataType, compactArray, arrayChildrenTag);
			}
		}
		// Array value case
		else if (object instanceof JSONArray) {
			JSONArray array = (JSONArray) object;
			int len = array.length();

			Element arrayElement = parentElement;
			String arrayItemObjectKey = arrayChildrenTag;
			if (!(compactArray || modifyElement)) {
				arrayElement = doc.createElement(objectKey == null ? "array" : objectKey);
				if (objectKey != null && !objectKey.equals(originalObjectKey)) {
					arrayElement.setAttribute("originalKeyName", originalObjectKey);
				}
				parentElement.appendChild(arrayElement);

				if (includeDataType) {
					arrayElement.setAttribute("type", "array");
					arrayElement.setAttribute("length", "" + len);
				}
			} else if (objectKey != null) {
				arrayItemObjectKey = objectKey;
			}

			for (int i = 0; i < len; i++) {
				Object itemArray = array.get(i);
				convertJsonToXml(itemArray, arrayItemObjectKey, arrayElement, false, includeDataType, compactArray, arrayChildrenTag);
			}
		}
		else {
			Element element = doc.createElement(objectKey == null ? "value" : objectKey);
			if (objectKey != null && !objectKey.equals(originalObjectKey)) {
				element.setAttribute("originalKeyName", originalObjectKey);
			}

			parentElement.appendChild(element);

			if (JSONObject.NULL.equals(object) || JSONObject.EXPLICIT_NULL.equals(object)) {
				object = null;
			}
			
			if (object != null) {
				Text text = doc.createTextNode(object.toString());
				element.appendChild(text);
			}
			
			if (includeDataType) {
				String objectType = object == null ? "null" : object.getClass().getCanonicalName();
				if (objectType.startsWith("java.lang.")) {
					objectType = objectType.substring(10);
				}
				element.setAttribute("type", objectType.toLowerCase());
			}
		}
		
	}
	
	public static Charset getEncoding(File file) {
		return getEncoding(file, null);
	}
	
	public static Charset getEncoding(File file, Charset charset) {
		InputStream is = null;
		try {
			byte[] buffer = new byte[128];
			int nb = (is = new FileInputStream(file)).read(buffer);
			String encoding = new String(buffer, 0, nb, "ASCII").replaceFirst("[\\d\\D]*encoding=\"(.*?)\"[\\d\\D]*", "$1");
			charset = Charset.forName(encoding);
		} catch (Exception e) {
			Engine.logEngine.debug("failed to detect xml encoding", e);
		} finally {
			if (is != null) {
				try {
					is.close();
				} catch (IOException e) {}
			}
		}
		
		return charset == null ? Charset.defaultCharset() : charset;
	}
	
	public static Charset getEncoding(byte[] bytes, Charset charset) {
		try {
			String encoding = new String(bytes, 0, Math.min(bytes.length, 128), "ASCII").replaceFirst("[\\d\\D]*encoding=\"(.*?)\"[\\d\\D]*", "$1");
			charset = Charset.forName(encoding);
		} catch (Exception e) { }
		
		return charset == null ? Charset.defaultCharset() : charset;
	}
	
	public static String stripNonValidXMLCharacters(String text) {
		if (text == null || ("".equals(text))) {
			return "";
		}

		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < text.length(); i++) {
			int codePoint = text.codePointAt(i);
			if (codePoint > 0xFFFF) {
				i++;
			}
			if ((codePoint == 0x9) || (codePoint == 0xA) || (codePoint == 0xD)
					|| ((codePoint >= 0x20) && (codePoint <= 0xD7FF))
					|| ((codePoint >= 0xE000) && (codePoint <= 0xFFFD))
					|| ((codePoint >= 0x10000) && (codePoint <= 0x10FFFF))) {
				sb.appendCodePoint(codePoint);
			}
		}
		return sb.toString();
	}
	
	public static void setEscapeForwardSlashAlways(JSONObject json, boolean escapeForwardSlashAlways) throws JSONException {
		json.setEscapeForwardSlashAlways(escapeForwardSlashAlways);
		for (Iterator<?> i = json.keys(); i.hasNext();) {
			String key = (String) i.next();
			Object o = json.get(key);
			if (o != null) {
				if (o instanceof JSONObject) {
					setEscapeForwardSlashAlways((JSONObject) o, escapeForwardSlashAlways);
				} else if (o instanceof JSONArray) {
					setEscapeForwardSlashAlways((JSONArray) o, escapeForwardSlashAlways);
				}
			}
		}
	}
	
	public static void setEscapeForwardSlashAlways(JSONArray json, boolean escapeForwardSlashAlways) throws JSONException {
		json.setEscapeForwardSlashAlways(escapeForwardSlashAlways);
		for (int i = 0; i < json.length(); i++) {
			Object o = json.get(i);
			if (o != null) {
				if (o instanceof JSONObject) {
					setEscapeForwardSlashAlways((JSONObject) o, escapeForwardSlashAlways);
				} else if (o instanceof JSONArray) {
					setEscapeForwardSlashAlways((JSONArray) o, escapeForwardSlashAlways);
				}
			}
		}
	}
	
	private static Pattern removeQuotes = Pattern.compile("([\\\"']).*?\\1");
	private static Pattern removeBrackets = Pattern.compile("\\[.*?\\]");
	public static String xpathRemovePredicates(String xpath) {
		xpath = xpath.replace("\\\\", "");
		xpath = xpath.replace("\\\"", "");
		xpath = xpath.replace("\\'", "");
		xpath = removeQuotes.matcher(xpath).replaceAll("");
		xpath = removeBrackets.matcher(xpath).replaceAll("");
		return xpath;
	}
}
