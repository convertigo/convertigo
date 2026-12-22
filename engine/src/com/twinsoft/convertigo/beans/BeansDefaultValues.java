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

package com.twinsoft.convertigo.beans;

import java.io.File;
import java.io.FileFilter;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import org.apache.commons.io.FileUtils;
import org.apache.commons.io.IOUtils;
import org.apache.log4j.Logger;
import org.codehaus.jettison.json.JSONObject;
import org.w3c.dom.CDATASection;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import com.twinsoft.convertigo.beans.core.DatabaseObject;
import com.twinsoft.convertigo.beans.steps.ProcessExecStep;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.ProductVersion;
import com.twinsoft.convertigo.engine.util.GenericUtils;
import com.twinsoft.convertigo.engine.util.JsonUtils;
import com.twinsoft.convertigo.engine.util.TwsCachedXPathAPI;
import com.twinsoft.convertigo.engine.util.VersionUtils;
import com.twinsoft.convertigo.engine.util.XMLUtils;
import com.twinsoft.convertigo.engine.util.YamlConverter;

public class BeansDefaultValues {

	private static final String DBO_XMLPATH = "/com/twinsoft/convertigo/beans/database_objects_default.xml";
	private static final String MOBILE_JSONPATH = "/com/twinsoft/convertigo/beans/mobile/components/dynamic/ion_objects_default.json";
	private static final Pattern patternBeanName = Pattern.compile("(.*) \\[(.*?)(?:-(.*))?\\]");

	private static final String TPL_JSONPATH = "ionicTpl/ion/ion_objects.json";
	
	private static Element nextElement(Node node, boolean checkParameter) {
		if (node == null || (checkParameter && node instanceof Element)) {
			return (Element) node;
		}
		do {
			node = node.getNextSibling();
		} while (node != null && node.getNodeType() != Node.ELEMENT_NODE);
		return (Element) node;
	}

	// DOM equivalents of the XPath queries of ShrinkProject, run for every bean and property of the exported project

	private static List<Element> childElements(Element element) {
		List<Element> children = new ArrayList<Element>();
		for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
			if (child.getNodeType() == Node.ELEMENT_NODE) {
				children.add((Element) child);
			}
		}
		return children;
	}

	private static List<Node> attributes(Element element) {
		NamedNodeMap map = element.getAttributes();
		List<Node> attributes = new ArrayList<Node>(map.getLength());
		for (int i = 0; i < map.getLength(); i++) {
			attributes.add(map.item(i));
		}
		return attributes;
	}

	/** The value attribute of the first child element that has one, in the property named "name" */
	private static Node nameValue(Element bean) {
		for (Element property: childElements(bean)) {
			if (property.getTagName().equals("property") && "name".equals(property.getAttribute("name")) && property.hasAttribute("name")) {
				for (Element value: childElements(property)) {
					if (value.hasAttribute("value")) {
						return value.getAttributeNode("value");
					}
				}
			}
		}
		return null;
	}

	/** The first child element named name, like the XPath step: a prefixed name is not resolved */
	private static Element firstChild(Element element, String name) {
		if (name.indexOf(':') == -1) {
			for (Element child: childElements(element)) {
				if (child.getTagName().equals(name)) {
					return child;
				}
			}
		}
		return null;
	}

	/** The first child element, like the XPath step * */
	private static Element firstElement(Element element) {
		for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
			if (child.getNodeType() == Node.ELEMENT_NODE) {
				return (Element) child;
			}
		}
		return null;
	}

	/** The first property element named name, like the XPath step property[@name='name'] */
	private static Element property(Element bean, String name) {
		for (Element child: childElements(bean)) {
			if (child.getTagName().equals("property") && child.hasAttribute("name") && child.getAttribute("name").equals(name)) {
				return child;
			}
		}
		return null;
	}

	/** The first child element of the properties named "name", like the XPath property[@name='name']/* */
	private static Element nameElement(Element bean) {
		for (Element property: childElements(bean)) {
			if (property.getTagName().equals("property") && property.hasAttribute("name") && property.getAttribute("name").equals("name")) {
				Element value = firstElement(property);
				if (value != null) {
					return value;
				}
			}
		}
		return null;
	}

	private static boolean checkIsSame(Element dElt, Element pElt) {
		if (dElt == null || pElt == null) {
			return false;
		}

		if (!dElt.getTagName().equals(pElt.getTagName())) {
			return false;
		}

		NamedNodeMap dAttr = dElt.getAttributes();
		NamedNodeMap pAttr = pElt.getAttributes();

		if (dAttr.getLength() != pAttr.getLength()) {
			return false;
		}

		for (int i = 0; i < dAttr.getLength(); i++) {
			Node dAt = dAttr.item(i);
			Node pAt = pAttr.getNamedItem(dAt.getNodeName());
			if (pAt == null || !dAt.getNodeValue().equals(pAt.getNodeValue())) {
				return false;
			}
		}

		if (dElt.getFirstChild() instanceof CDATASection) {
			String dData = ((CDATASection) dElt.getFirstChild()).getData().replace('\r', '\n');
			if (pElt.getFirstChild() instanceof CDATASection) {
				String pData = ((CDATASection) pElt.getFirstChild()).getData();
				if (!dData.equals(pData)) {
					return false;
				}
			} else if (pElt.getFirstChild() == null && !dData.isEmpty()) {
				return false;
			}
		} else {
			Element dNextElt = nextElement(dElt.getFirstChild(), true);
			Element pNextElt = nextElement(pElt.getFirstChild(), true);

			if (dNextElt == null && pNextElt == null) {
				if (!dElt.getTextContent().equals(pElt.getTextContent())) {
					return false;
				}
			}

			while (dNextElt != null) {
				if (!checkIsSame(dNextElt, pNextElt)) {
					return false;
				}

				dNextElt = nextElement(dNextElt, false);
				pNextElt = nextElement(pNextElt, false);
			}
			if (pNextElt != null) {
				return false;
			}
		}

		return true;
	}

	private static JSONObject copyTplIonProperty(JSONObject ionObjects, String keyProp, Object propertyDefinition) throws Exception {
		JSONObject property;
		if (propertyDefinition instanceof JSONObject) {
			property = JsonUtils.copy((JSONObject) propertyDefinition);
		} else {
			JSONObject props = ionObjects.getJSONObject("Props");
			property = props.has(keyProp) ? JsonUtils.copy(props.getJSONObject(keyProp)) : new JSONObject();
			property.put("mode", property.has("mode") ? property.get("mode") : "plain");
			property.put("value", propertyDefinition);
		}
		return property;
	}

	static private JSONObject getIonObjectsFromFiles(String templateProjectName) throws Exception {
		// Retrieve template project directory and read from ion_object.json file
		File projectDir = new File(Engine.projectDir(templateProjectName));
		File ion_objects = new File(projectDir, TPL_JSONPATH);
		if (Engine.logEngine != null) {
			if (ion_objects.exists()) {
				Engine.logEngine.info("[BeansDefaultValues] Read ion objects for " + templateProjectName + " in: "+ ion_objects);
			} else if (projectDir.exists()) {
				Engine.logEngine.error("[BeansDefaultValues] Corrupted template " + templateProjectName + ". Missing "+ ion_objects);
			} else {
				Engine.logEngine.error("[BeansDefaultValues] Missing template " + templateProjectName + " ("+ projectDir + ")");
			}
		}
		JSONObject ionObjects = new JSONObject(FileUtils.readFileToString(ion_objects, "UTF-8"));
		JSONObject ionBeans = ionObjects.getJSONObject("Beans");
		
		// Read from other *_object.json files
		File ionDir = ion_objects.getParentFile();
		File[] files = ionDir.listFiles(new FileFilter() {
			@Override
			public boolean accept(File file) {
				return file.isFile() && file.getName().endsWith("_objects.json") && !file.getName().equals("ion_objects.json");
			}});
		Arrays.sort(files);
		
		File file;
        for (int i = 0 ; i < files.length ; i++) {
            file = files[i];
			if (!file.equals(ion_objects)) {
				try {
					String json = FileUtils.readFileToString(file, "UTF-8");
					JSONObject jsonObjects = new JSONObject(json);
					JSONObject jsonBeans = jsonObjects.getJSONObject("Beans");
					
					@SuppressWarnings("unchecked")
					Iterator<String> it = jsonObjects.getJSONObject("Beans").keys();
					while (it.hasNext()) {
						String key = it.next();
						if (!key.isEmpty()) {
							ionBeans.put(key, jsonBeans.getJSONObject(key));
						}
					}
				} catch (Exception e) {
				}
			}
        }
        
        return ionObjects;
	}
	
	static private class ShrinkProject {
		Element beans;
		Map<Element, Map<String, Element>> defaultProperties = new IdentityHashMap<Element, Map<String, Element>>();
		JSONObject mobile_ionObjects;
		String nVersion = VersionUtils.normalizeVersionString(ProductVersion.productVersion);
		String hVersion = VersionUtils.normalizeVersionString("1.0.0");

		String templateProjectName = null;
		JSONObject templateProjectIonObjects = null;
		/** for each ion objects, the shrunk text of each beanData already shrunk with them */
		Map<JSONObject, Map<String, String>> shrunkBeanData = new IdentityHashMap<JSONObject, Map<String, String>>();
		
		ShrinkProject() throws Exception {
			Document beansDoc;
			try (InputStream is = BeansDefaultValues.class.getResourceAsStream(DBO_XMLPATH)) {
				beansDoc = XMLUtils.getDefaultDocumentBuilder().parse(is);
			}
			try (InputStream is = BeansDefaultValues.class.getResourceAsStream(MOBILE_JSONPATH)) {
				mobile_ionObjects = new JSONObject(IOUtils.toString(is, "UTF-8"));
			}
			beans = beansDoc.getDocumentElement();
		}

		JSONObject getIonObjects(boolean isNgx, String templateProjectName) throws Exception {
			if (isNgx) {
				try {
					if (templateProjectIonObjects == null) {
						templateProjectIonObjects = getIonObjectsFromFiles(templateProjectName);
					}
					return templateProjectIonObjects;
				} catch (Exception e) {
					// could not read from *_objects.json files
					throw new EngineException("Unable to read ion objects from files", e);
				}
			}
			return mobile_ionObjects;
		}
		
		/** property[@name='name'] of a default bean, the first one for each name */
		private Element defaultProperty(Element dBean, String name) {
			if (name.indexOf('\'') != -1) {
				return null;
			}
			Map<String, Element> properties = defaultProperties.get(dBean);
			if (properties == null) {
				properties = new HashMap<String, Element>();
				for (Element dProp: childElements(dBean)) {
					if (dProp.getTagName().equals("property") && dProp.hasAttribute("name")) {
						properties.putIfAbsent(dProp.getAttribute("name"), dProp);
					}
				}
				defaultProperties.put(dBean, properties);
			}
			return properties.get(name);
		}

		private void shrinkChildren(Element element, Element copy) throws Exception {
			for (Element pBean: childElements(element)) {
				if (!pBean.hasAttribute("classname")) {
					continue;
				}
				String classname = pBean.getAttribute("classname");
				String cls = classname.substring(30);
				String pName = nameValue(pBean).getNodeValue();
				String pPriority = pBean.getAttribute("priority");

				boolean isNgxApplicationComponent = classname.equals("com.twinsoft.convertigo.beans.ngx.components.ApplicationComponent");
				
				pPriority = "0".equals(pPriority) ? "" : '-' + pPriority;

				Element nCopy = copy.getOwnerDocument().createElement("bean");
				copy.appendChild(nCopy);
				nCopy.setAttribute("yaml_key", pName + " [" + cls + pPriority + ']');

				if (cls.startsWith("connectors.")) {
					nCopy.setAttribute("yaml_file", "connectors/" + pName + ".yaml");
				} else if (cls.startsWith("sequences.") || cls.equals("flow.Flow")) {
					nCopy.setAttribute("yaml_file", "sequences/" + pName + ".yaml");
				} else if (cls.equals("mobile.components.PageComponent") || cls.equals("ngx.components.PageComponent")) {
					nCopy.setAttribute("yaml_file", "mobilePages/" + pName + ".yaml");
				} else if (cls.equals("mobile.components.UIActionStack") || cls.equals("ngx.components.UIActionStack")) {
					nCopy.setAttribute("yaml_file", "mobileSharedActions/" + pName + ".yaml");
				} else if (cls.equals("mobile.components.UISharedComponent") || cls.equals("ngx.components.UISharedRegularComponent")) {
					nCopy.setAttribute("yaml_file", "mobileSharedComponents/" + pName + ".yaml");
				} else if (cls.equals("mobile.components.UIDynamicMenu") || cls.equals("ngx.components.UIDynamicMenu")) {
					nCopy.setAttribute("yaml_file", "mobileMenus/" + pName + ".yaml");
				} else if (cls.equals("mobile.components.ApplicationComponent") || cls.equals("ngx.components.ApplicationComponent")) {
					nCopy.setAttribute("yaml_file", "mobile" + pName + ".yaml");
				} else if (cls.equals("core.UrlMapper")) {
					nCopy.setAttribute("yaml_file", "urlMapper.yaml");
				} else if (cls.equals("flow.FlowEngine")) {
					nCopy.setAttribute("yaml_file", "flowEngine.yaml");
				} else if (cls.equals("rest.PathMapping")) {
					nCopy.setAttribute("yaml_file", "urlMapper/" + pName + ".yaml");
				}

				Element dBean = getBeanForVersion(beans, classname, nVersion);
				String dBeanVersion = dBean.getAttribute("version");
				if (hVersion.compareTo(dBeanVersion) < 0) {
					hVersion = dBeanVersion;
					if (Engine.logEngine != null) {
						Engine.logEngine.debug("hVersion to: " + hVersion + " for " + dBean.getAttribute("classname"));
					}
				}
				for (Node pAttr: attributes(pBean)) {
					String name = pAttr.getNodeName();
					if (!name.equals("classname") &&
							!name.equals("priority") && (
									dBean == null ||
									!dBean.hasAttribute(name) ||
									!pAttr.getNodeValue().equals(dBean.getAttribute(name))
									)) {
						nCopy.setAttribute(name, pAttr.getNodeValue());
					}
				}

				for (Element pProp: childElements(pBean)) {
					if (!pProp.getTagName().equals("property") || !pProp.hasAttribute("name")) {
						continue;
					}
					String name = pProp.getAttribute("name");
					Element dProp = dBean == null ? null : defaultProperty(dBean, name);
					// Log metadata must not materialize a value whose default is null.
					if ("true".equals(pProp.getAttribute("isNull")) && dProp != null
							&& "true".equals(dProp.getAttribute("isNull"))) {
						continue;
					}
					if (!"name".equals(name) &&
							(dProp == null || !checkIsSame(pProp, dProp)
									)) {
						Element nProp = (Element) nCopy.appendChild(nCopy.getOwnerDocument().createElement(name));

						for (Node pAttr: attributes(pProp)) {
							String aName = pAttr.getNodeName();
							if (!aName.equals("name") &&
									!aName.equals("isNull") && (
											dProp == null ||
											!dProp.hasAttribute(aName) ||
											!pAttr.getNodeValue().equals(dProp.getAttribute(aName))
											)) {
								nProp.setAttribute(aName, pAttr.getNodeValue());
							}
						}

						Element content = nextElement(pProp.getFirstChild(), true);

						if (nextElement(content, false) == null && content.getTagName().startsWith("java.lang.")) {
							// Keep an explicit empty scalar distinguishable from attributes alone.
							nProp.appendChild(nProp.getOwnerDocument().createTextNode(content.getAttribute("value")));

							if (isNgxApplicationComponent && name.equals("tplProjectName")) {
								templateProjectName = content.getAttribute("value");
							}
							
							if (name.equals("beanData")) {
								JSONObject ionObjects = getIonObjects(classname.indexOf(".ngx.") != -1, templateProjectName);
								// many components have the same beanData: it gives the same text
								Map<String, String> shrunk = shrunkBeanData.computeIfAbsent(ionObjects, k -> new HashMap<String, String>());
								String shrunkText = shrunk.get(nProp.getTextContent());
								if (shrunkText != null) {
									nProp.setTextContent(shrunkText);
									continue;
								}
								try {
									String beanData = nProp.getTextContent();
									boolean reusable = true;
									JSONObject ion = new JSONObject(beanData);
									String ionName = (String) ion.remove("name");
									ion.put("ionBean", ionName);
									
									JSONObject dIonProps = new JSONObject();
									
									// shrink using TPL ion_objects.json
									if (ionObjects.has("Beans")) {
										JSONObject properties = new JSONObject();
										try {
											dIonProps = ionObjects.getJSONObject("Beans").getJSONObject(ionName).getJSONObject("properties");
											for (Iterator<?> i = dIonProps.keys(); i.hasNext();) {
												String keyProp = (String) i.next();
												JSONObject dIonProp = copyTplIonProperty(ionObjects, keyProp, dIonProps.get(keyProp));
												
												JSONObject property = new JSONObject();
												property.put("name", keyProp);
												property.put("mode", dIonProp.has("mode") ? dIonProp.get("mode") : "plain");
												property.put("value", dIonProp.has("value") ? dIonProp.get("value") : false);
												
												properties.put(keyProp, property);
											}
										} catch (Exception ex) {
											System.out.println("No properties for "+ ionName);
											reusable = false;
										}
										dIonProps = properties;
									}
									// shrink using JAVA ion_objects_default.json
									else {
										dIonProps = ionObjects.getJSONObject(ionName);
										Iterator<?> keys = dIonProps.keys();
										String lVersion = keys.next().toString();
										while (keys.hasNext()) {
											String v = keys.next().toString();
											if (v.compareTo(lVersion) > 0) {
												lVersion = v;
											}
										}
										if (hVersion.compareTo(lVersion) < 0) {
											hVersion = lVersion;
											if (Engine.logEngine != null) {
												Engine.logEngine.debug("hVersion to: " + hVersion + " for " + dBean.getAttribute("classname") + " ("+ionName+")");
											}
										}
										dIonProps = dIonProps.getJSONObject(lVersion).getJSONObject("properties");
									}
									
									JSONObject ionProps = (JSONObject) ion.remove("properties");
									for (Iterator<?> i = ionProps.keys(); i.hasNext();) {
										String keyProp = (String) i.next();
										JSONObject ionProp = ionProps.getJSONObject(keyProp);
										String mode = ionProp.has("mode") ? ionProp.getString("mode") : "plain";
										Object value = ionProp.has("value") ? ionProp.get("value") : Boolean.FALSE;
										if (dIonProps.has(keyProp)) {
											JSONObject dIonProp = dIonProps.getJSONObject(keyProp);
											if (!dIonProp.equals(ionProp)) {
												if (Boolean.FALSE.equals(value)) {
													// <not set> case
													ion.put(keyProp, mode);
												} else {
													ion.put(keyProp, mode + ":" + value);
												}
											}
										} else {
											if (Boolean.FALSE.equals(value)) {
												// <not set> case
												ion.put(keyProp, mode);
											} else {
												ion.put(keyProp, mode + ":" + value);
											}
										}
									}
									
									if (ion.length() > 2) {
										nProp.setTextContent(ion.toString(1));
									} else {
										nProp.setTextContent(ion.toString());
									}
									if (reusable) {
										shrunk.put(beanData, nProp.getTextContent());
									}
								} catch (Exception e) {
									e.printStackTrace();
									if (Engine.logEngine != null) {
										String beanData = nProp.getTextContent();
										Engine.logEngine.warn("[BeansDefaultValues] An error has been detected while serializing data: "+ beanData, e);
									}
								}
							}
						} else {
							nProp.appendChild(nProp.getOwnerDocument().importNode(content, true));
						}
					}
				}

				for (Element pOther: childElements(pBean)) {
					String localName = pOther.getNodeName().substring(pOther.getNodeName().indexOf(':') + 1);
					if (localName.equals("property") || pOther.hasAttribute("classname")) {
						continue;
					}
					String name = pOther.getNodeName();
					Element dOther = dBean == null ? null : firstChild(dBean, name);
					if (!checkIsSame(dOther, pOther)) {
						Element nImport = (Element) nCopy.getOwnerDocument().importNode(pOther, true);
						nCopy.appendChild(nImport);
					}
				}

				shrinkChildren(pBean, nCopy);
				
				if (isNgxApplicationComponent) {
					templateProjectName = null;
				}
			}
		}

		public Document shrinkProject(Document project) throws Exception {
			Element eProject = project.getDocumentElement();

			Document nProjectDoc = XMLUtils.createDom();
			YamlConverter.copyFormat(project, nProjectDoc);
			Element nProject = (Element) nProjectDoc.appendChild(nProjectDoc.createElement("root"));

			Element eAttr = (Element) nProject.appendChild(nProjectDoc.createElement("bean"));
			eAttr.setAttribute("yaml_attr", "convertigo");
			eAttr.setTextContent(eProject.getAttribute("beans"));

			shrinkChildren(project.getDocumentElement(), nProject);

			String mod = eAttr.getTextContent().replaceFirst(".*(\\.m.*)", "$1");
			String minVersion = hVersion.replaceFirst(".*?(\\d+).*?(\\d+).*?(\\d+)", "$1.$2.$3" + mod);
			eAttr.setTextContent(YamlConverter.minimumVersion(minVersion, YamlConverter.getFormat(project)));
			return nProjectDoc;
		}
	}

	public static Document shrinkProject(Document project) throws Exception {
		return new ShrinkProject().shrinkProject(project);
	}

	static private class UnshrinkProject {
		Element beans;
		JSONObject mobile_ionObjects;
		String version;
		String nVersion;
		boolean isMigrating = false;

		String templateProjectName = null;
		JSONObject templateProjectIonObjects = null;

		/** where the beans are read, for the warning of a bean whose class this engine does not know */
		String projectName = null;
		String sequenceName = null;
		Element sequenceBean = null;
		/** the warnings of the beans left out, kept on the unshrunk document as its SKIPPED_BEANS user data */
		List<String> skippedWarnings = new ArrayList<String>();
		/** for each ion objects, the unshrunk text of each beanData already unshrunk with them */
		Map<JSONObject, Map<String, String>> unshrunkBeanData = new IdentityHashMap<JSONObject, Map<String, String>>();
		
		UnshrinkProject() throws Exception {
			Document beansDoc;
			try (InputStream is = BeansDefaultValues.class.getResourceAsStream(DBO_XMLPATH)) {
				beansDoc = XMLUtils.getDefaultDocumentBuilder().parse(is);
			}
			beans = beansDoc.getDocumentElement();
		}

		JSONObject getIonObjects(boolean isNgx, String templateProjectName) throws Exception {
			if (isNgx) {
				try {
					if (templateProjectIonObjects == null) {
						templateProjectIonObjects = getIonObjectsFromFiles(templateProjectName);
					}
					return templateProjectIonObjects;
				} catch (Exception e) {
					// could not read from *_objects.json files
					throw new EngineException("Unable to read ion objects from files", e);
				}
			}
			if (mobile_ionObjects == null) {
				try (InputStream is = BeansDefaultValues.class.getResourceAsStream(MOBILE_JSONPATH)) {
					mobile_ionObjects = new JSONObject(IOUtils.toString(is, "UTF-8"));
				}
			}
			return mobile_ionObjects;
		}
		
		Document unshrinkProject(Document project) throws Exception {
			Document nProjectDoc = XMLUtils.createDom();
			YamlConverter.copyFormat(project, nProjectDoc);
			Element eProject = project.getDocumentElement();

			String beansVersion = eProject.getAttribute(eProject.hasAttribute("beans") ? "beans" : "convertigo");
			version = beansVersion.substring(0, beansVersion.lastIndexOf("."));
			nVersion = VersionUtils.normalizeVersionString(version);

			Element nProject = (Element) nProjectDoc.appendChild(nProjectDoc.importNode(eProject, false));

			unshrinkChildren(eProject, nProject);

			nProject.setAttribute("beans", beansVersion);
			nProject.setAttribute("engine", version);
			nProject.setAttribute("studio", version);
			nProject.setAttribute("version", version);
			nProject.removeAttribute("convertigo");

			if (isMigrating) {
				nProjectDoc.setUserData("isMigrating", "true", null);
			}
			if (!skippedWarnings.isEmpty()) {
				nProjectDoc.setUserData(SKIPPED_BEANS, skippedWarnings, null);
			}

			return nProjectDoc;
		}

		void skipUnknownBean(String classname, String beanName) {
			String where = "project \"" + projectName + "\"" + (sequenceName != null ? ", sequence \"" + sequenceName + "\"" : "");
			String message = "(BeansDefaultValues) The class " + classname + " is unknown to this engine: the bean \"" + beanName
					+ "\" of the " + where + " and its children are ignored"
					+ (sequenceBean != null ? "; the sequence answers an error until the project runs on an engine that knows it" : "")
					+ ". Do not save this project with this engine: the bean would be lost.";
			skippedWarnings.add(message);
			if (Engine.logBeans != null) {
				Engine.logBeans.warn(message);
			} else {
				System.err.println(message);
			}
			if (sequenceBean != null) {
				String skipped = sequenceBean.getAttribute(SKIPPED_BEANS);
				if (!(", " + skipped + ",").contains(", " + classname + ",")) {
					sequenceBean.setAttribute(SKIPPED_BEANS, skipped.isEmpty() ? classname : skipped + ", " + classname);
				}
			}
		}

		void unshrinkChildren(Element element, Element nParent) throws Exception {
			Document document = nParent.getOwnerDocument();
			for (Element pBean: childElements(element)) {
				// bean[@yaml_key]
				if (!pBean.getTagName().equals("bean") || !pBean.hasAttribute("yaml_key")) {
					continue;
				}

				Matcher matcherBeanName = patternBeanName.matcher(pBean.getAttribute("yaml_key"));

				matcherBeanName.matches();

				String pName = matcherBeanName.group(1);
				String classname = "com.twinsoft.convertigo.beans." + matcherBeanName.group(2);
				String pPriority = matcherBeanName.group(3);

				Element dBean = getBeanForVersion(beans, classname, nVersion);
				if (dBean == null) {
					// a class of this engine whose default values are all newer than the project: its first ones
					dBean = getAnyBean(beans, classname);
				}
				if (dBean == null) {
					// a class this engine does not know (a project made with a newer engine): the bean and its
					// children are left out, the rest of the project loads, its sequence answers an error
					skipUnknownBean(classname, pName);
					continue;
				}
				if (!isMigrating && "true".equals(dBean.getUserData("isMigrating"))) {
					isMigrating = true;
				}
				if (classname.equals("com.twinsoft.convertigo.beans.core.Project")) {
					projectName = pName;
				}

				boolean isNgxApplicationComponent = classname.equals("com.twinsoft.convertigo.beans.ngx.components.ApplicationComponent");
				
				Element nBean = null;
				try {
					nBean = (Element) document.importNode(dBean, true);
					nBean.removeAttribute("version");
				} catch (Exception e) {
					nBean = document.createElement("bean");
					nBean.setAttribute("classname", classname);
					nBean.setAttribute("priority", "0");
					Element prop = document.createElement("property");
					prop.setAttribute("name", "name");
					prop.appendChild(document.createElement("java.lang.String"));
					nBean.appendChild(prop);
				}

				nParent.appendChild(nBean);

				for (Node pAttr: attributes(pBean)) {
					String name = pAttr.getNodeName();
					if (!name.startsWith("yaml_")) {
						nBean.setAttribute(name, pAttr.getNodeValue());
					}
				}

				nameElement(nBean).setAttribute("value", pName);
				if (pPriority != null) {
					nBean.setAttribute("priority", pPriority);
				}

				for (Element pPropNode: childElements(pBean)) {
					// *[not(@yaml_key)]
					if (pPropNode.hasAttribute("yaml_key")) {
						continue;
					}
					String propName = pPropNode.getNodeName();
					Element nProp = property(nBean, propName);
					if (nProp == null) {
						Element nOther = firstChild(nBean, propName);
						if (nOther != null) {
							nBean.replaceChild(document.importNode(pPropNode, true), nOther);
							continue;
						} else {
							nProp = (Element) nBean.appendChild(document.createElement("property"));
						}
					}
					nProp.setAttribute("name", propName);

					for (Node pAttr: attributes(pPropNode)) {
						String name = pAttr.getNodeName();
						if (!name.equals("name")) {
							nProp.setAttribute(name, pAttr.getNodeValue());
						}
					}

					if (firstElement(pPropNode) == null) {
						Element nValue = firstElement(nProp);
						if (nValue == null) {
							nValue = (Element) nProp.appendChild(document.createElement("java.lang.String"));
						}
						String value = pPropNode.getTextContent();

						if (isNgxApplicationComponent && propName.equals("tplProjectName")) {
							templateProjectName = value;
						}
						
						if (propName.equals("beanData")) {
							JSONObject ionObjects = getIonObjects(classname.indexOf(".ngx.") != -1, templateProjectName);
							// many components have the same beanData: it gives the same text
							Map<String, String> unshrunk = unshrunkBeanData.computeIfAbsent(ionObjects, k -> new HashMap<String, String>());
							String shrunkValue = value;
							String unshrunkText = unshrunk.get(shrunkValue);
							if (unshrunkText != null) {
								value = unshrunkText;
							} else {
								try {
									boolean reusable = true;
									JSONObject ion = new JSONObject(value);
									String ionName = (String) ion.remove("ionBean");
								
									// unshrink using TPL ion_objects.json
									if (ionObjects.has("Beans")) {
										if (ionObjects.getJSONObject("Beans").getJSONObject(ionName).has("properties")) {
											JSONObject dIonProps = ionObjects.getJSONObject("Beans").getJSONObject(ionName).getJSONObject("properties");
										
											JSONObject ionProps = new JSONObject();
											ion.put("properties", ionProps);

											for (Iterator<?> iProp = dIonProps.keys(); iProp.hasNext();) {
												String keyProp = (String) iProp.next();
												JSONObject jsonObject = copyTplIonProperty(ionObjects, keyProp, dIonProps.get(keyProp));
												jsonObject.put("name", keyProp);
												if (ion.has(keyProp)) {
													String[] smart = ((String) ion.remove(keyProp)).split(":", 2);
													jsonObject.put("mode", smart[0]);
													jsonObject.put("value", smart.length == 1 ? false : smart[1]);
												}
												ionProps.put(keyProp, jsonObject);
											}
										} else {
											System.out.println("No properties for "+ ionName);
											reusable = false;
										}
									}
									// unshrink using JAVA ion_objects_default.json
									else {
										JSONObject dIonProps = ionObjects.getJSONObject(ionName);

										Iterator<?> iProp = dIonProps.keys();
										String dVersion = iProp.next().toString();
										while (iProp.hasNext()) {
											String v = iProp.next().toString();
											if (v.compareTo(nVersion) <= 0 && v.compareTo(dVersion) > 0) {
												dVersion = v;
											}
										}
										dIonProps = dIonProps.getJSONObject(dVersion).getJSONObject("properties");
										JSONObject ionProps = new JSONObject();
										ion.put("properties", ionProps);

										for (iProp = dIonProps.keys(); iProp.hasNext();) {
											String keyProp = (String) iProp.next();
											if (!ion.has(keyProp)) {
												ionProps.put(keyProp, dIonProps.getJSONObject(keyProp));
											} else {
												String[] smart = ((String) ion.remove(keyProp)).split(":", 2);
												JSONObject v = new JSONObject();
												v.put("mode", smart[0]);
												if (smart.length == 1) {
													// <not set> case
													v.put("value", false);
												} else {
													v.put("value", smart[1]);
												}
												ionProps.put(keyProp, v);
											}
											ionProps.getJSONObject(keyProp).put("name", keyProp);
										}
									}

									ion.put("name", ionName);
									value = ion.toString();
									if (reusable) {
										unshrunk.put(shrunkValue, value);
									}
								} catch (Exception e) {
									e.printStackTrace();
									if (Engine.logEngine != null) {
										String beanData = value;
										Engine.logEngine.warn("[BeansDefaultValues] An error has been detected while deserializing data: "+ beanData, e);
									}
								}
							}
						}

						nValue.setAttribute("value", value);
					} else {
						while (nProp.getFirstChild() != null) {
							nProp.removeChild(nProp.getFirstChild());
						}
						Node pNode = pPropNode.getFirstChild();
						while (pNode != null) {
							nProp.appendChild(document.importNode(pNode, true));
							pNode = pNode.getNextSibling();
						}
					}

					if (nProp.hasAttribute("isNull")) {
						// Earlier exports could retain only traceable/ciphered metadata for a null value.
						nProp.setAttribute("isNull", Boolean.toString(pPropNode.hasAttributes() && !pPropNode.hasChildNodes()));
					}
				}

				boolean isSequence = classname.startsWith("com.twinsoft.convertigo.beans.sequences.");
				String outerSequenceName = sequenceName;
				Element outerSequenceBean = sequenceBean;
				if (isSequence) {
					sequenceName = pName;
					sequenceBean = nBean;
				}
				try {
					unshrinkChildren(pBean, nBean);
				} finally {
					sequenceName = outerSequenceName;
					sequenceBean = outerSequenceBean;
				}
				
				if (isNgxApplicationComponent) {
					templateProjectName = null;
				}
			}
		}
	}

	public static Document unshrinkProject(Document project) throws Exception {
		return new UnshrinkProject().unshrinkProject(project);
	}

	/** the attribute of a sequence that lost beans of unknown classes when it was read: their classes, comma separated */
	public static final String SKIPPED_BEANS = "skipped_beans";

	private static Element getAnyBean(Element beans, String classname) {
		for (Element e: childElements(beans)) {
			if (classname.equals(e.getAttribute("classname"))) {
				return e;
			}
		}
		return null;
	}

	private static Element getBeanForVersion(Element beans, String classname, String version) {
		boolean isMigrating = false;
		String key = classname + "@" + version;
		Map<String, Element> cache = GenericUtils.cast(beans.getUserData("cache"));
		if (cache == null) {
			cache = new HashMap<String, Element>();
			beans.setUserData("cache", cache, null);
		} else {
			Element cached = cache.get(key);
			if (cached != null) {
				return cached;
			}
		}

		// *[@classname='...'], which selected nothing for a classname with a quote
		for (Element e: classname.indexOf('\'') == -1 ? childElements(beans) : List.<Element>of()) {
			if (!e.hasAttribute("classname") || !e.getAttribute("classname").equals(classname)) {
				continue;
			}
			String eVersion = e.getAttribute("version");
			if (eVersion.compareTo(version) <= 0) {
				if (isMigrating) {
					e.setUserData("isMigrating", "true", null);
				}
				cache.put(key, e);
				return e;
			} else {
				isMigrating = true;
			}
		}
		return null;
	}

	private static Document updateBeansDefaultValues(Document document) throws Exception {
		try (InputStream dbInputstream = BeansDefaultValues.class.getResourceAsStream(
				"/com/twinsoft/convertigo/beans/database_objects.xml")) {
			Document documentBeansXmlDatabase = XMLUtils.getDefaultDocumentBuilder().parse(dbInputstream);
			TwsCachedXPathAPI xpath = new TwsCachedXPathAPI();
			EnginePropertiesManager.initProperties();

			SortedSet<Node> nodes = new TreeSet<Node>((n1, n2) -> {
				return n1.getNodeValue().compareTo(n2.getNodeValue());
			});
			nodes.addAll(xpath.selectList(documentBeansXmlDatabase, "//bean/@classname"));

			Element beans = document.getDocumentElement();
			if (beans == null) {
				beans = document.createElement("beans");
				document.appendChild(beans);
			} else {
				NodeList nl = beans.getChildNodes();
				int i = nl.getLength() - 1;
				while (i >= 0) {
					Node n = nl.item(i);
					if (n instanceof Element && ((Element) n).hasAttribute("classname")) {
						String cls = ((Element) n).getAttribute("classname");
						try {
							Class.forName(cls);
						} catch (ClassNotFoundException e) {
							System.out.println("removing missing " + cls);
							beans.removeChild(n);
						}
					}
					i--;
				}
			}

			String nVersion = VersionUtils.normalizeVersionString(ProductVersion.productVersion);

			for (Node node: nodes) {
				String classname = node.getNodeValue();
				try {
					DatabaseObject dbo = (DatabaseObject) Class.forName(classname).getConstructor().newInstance();
					if (dbo instanceof ProcessExecStep step) {
						// true for a new step, which writes it: a file without it means false, as before 8.5.0
						step.setStopWithSequence(false);
					}
					Element def = dbo.toXml(document);
					((Element) xpath.selectNode(def, "property[@name='name']/*")).setAttribute("value", "");
					if (def.hasAttribute("priority")) {
						def.setAttribute("priority", "0");
					}
					Element eBean = getBeanForVersion(beans, classname, nVersion);
					if (eBean != null) {
						String eVersion = eBean.getAttribute("version");
						eBean.removeAttribute("version");
						if (!checkIsSame(def, eBean)) {
							if (eVersion.equals(nVersion)) {
								beans.removeChild(eBean);
							}
							def.setAttribute("version", nVersion);
							beans.insertBefore(def, beans.getFirstChild());
						}
						eBean.setAttribute("version", eVersion);
					} else {
						def.setAttribute("version", nVersion);
						beans.insertBefore(def, beans.getFirstChild());
					}
				} catch (ClassNotFoundException e) {
					System.out.println("Skip the missing class " + classname);
				}
			};

			return document;
		}
	}

	private static void updateBeansDefaultValues(File output) throws Exception {
		Document doc;
		try {
			doc = XMLUtils.getDefaultDocumentBuilder().parse(output);
		} catch (Exception e) {
			doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
		}
		FileUtils.write(output, XMLUtils.prettyPrintDOMWithEncoding(updateBeansDefaultValues(doc), "UTF-8"), "UTF-8");
	}

	private static void updateMobileIonBeansDefaultValues(File output) throws Exception {
		String nVersion = VersionUtils.normalizeVersionString(ProductVersion.productVersion);
		JSONObject jObject;
		try {
			jObject = new JSONObject(FileUtils.readFileToString(output, "UTF-8"));
		} catch (Exception e) {
			jObject = new JSONObject();
		}

		for (Entry<String, com.twinsoft.convertigo.beans.mobile.components.dynamic.IonBean> entry : com.twinsoft.convertigo.beans.mobile.components.dynamic.ComponentManager.getIonBeans().entrySet()) {
			String key = entry.getKey();
			JSONObject beans;
			if (jObject.has(key)) {
				beans = jObject.getJSONObject(key);
			} else {
				jObject.put(key, beans = new JSONObject());
			}
			Iterator<?> i = beans.keys();
			String lastKey = null;
			while (i.hasNext()) {
				lastKey = (String) i.next();
			}
			JSONObject dBean = new JSONObject(entry.getValue().toBeanData());
			JSONObject lBean = lastKey != null ? beans.getJSONObject(lastKey) : null;
			if (!dBean.equals(lBean)) {
				beans.put(nVersion, dBean);
			}
		}
		String content = jObject.toString(1);
		if (System.lineSeparator().equals("\r\n")) {
			content = content.replace("\n", "\r\n");
		}
		FileUtils.write(output, content, "UTF-8");
	}

	public static void main(String[] args) throws Exception {
		if (args.length > 0) {
			File output = new File(args[0]);
			if (!output.exists() || !output.isDirectory()) {
				System.err.println("Base dir " + output.getCanonicalPath() + " doesn't exists nor a directory.");
			}

			File xOutput = new File(output, DBO_XMLPATH);
			File m_jOutput = new File(output, MOBILE_JSONPATH);

			Engine.logBeans = Logger.getRootLogger();

			updateBeansDefaultValues(xOutput);
			updateMobileIonBeansDefaultValues(m_jOutput);

			System.out.println("Beans default values updated in: " + output.getCanonicalPath());
			for (int i = 1; i < args.length; i++) {
				File copy = new File(args[1]);
				if (copy.exists() && copy.isDirectory()) {
					File fCopy = new File(copy, DBO_XMLPATH);
					FileUtils.copyFile(xOutput, fCopy);
					System.out.println("Beans default values updated in: " + fCopy.getCanonicalPath());

					fCopy = new File(copy, MOBILE_JSONPATH);
					FileUtils.copyFile(m_jOutput, fCopy);
					System.out.println("Mobile Ion Beans default values updated in: " + fCopy.getCanonicalPath());
				}
			}
		}
	}

}
