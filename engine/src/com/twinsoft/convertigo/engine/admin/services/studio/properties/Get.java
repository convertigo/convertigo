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

package com.twinsoft.convertigo.engine.admin.services.studio.properties;

import java.io.File;
import java.util.Arrays;

import jakarta.servlet.http.HttpServletRequest;

import org.codehaus.jettison.json.JSONArray;
import org.codehaus.jettison.json.JSONObject;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

import com.twinsoft.convertigo.beans.common.FontSource;
import com.twinsoft.convertigo.beans.common.XMLVector;
import com.twinsoft.convertigo.beans.common.XmlQName;
import com.twinsoft.convertigo.beans.core.DatabaseObject;
import com.twinsoft.convertigo.beans.flow.FlowVirtualObject;
import com.twinsoft.convertigo.beans.core.DatabaseObject.ExportOption;
import com.twinsoft.convertigo.beans.core.IStepSourceContainer;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.core.ScreenClass;
import com.twinsoft.convertigo.beans.core.Step;
import com.twinsoft.convertigo.beans.core.StepSource;
import com.twinsoft.convertigo.beans.core.Transaction;
import com.twinsoft.convertigo.beans.ngx.components.ApplicationComponent;
import com.twinsoft.convertigo.beans.ngx.components.UIDynamicElement;
import com.twinsoft.convertigo.beans.ngx.components.dynamic.IonBean;
import com.twinsoft.convertigo.beans.references.ProjectSchemaReference;
import com.twinsoft.convertigo.beans.steps.SmartType;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.admin.services.JSonService;
import com.twinsoft.convertigo.engine.admin.services.ServiceException;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.services.studio.Utils;
import com.twinsoft.convertigo.engine.enums.FolderType;
import com.twinsoft.convertigo.engine.util.CachedIntrospector;
import com.twinsoft.convertigo.engine.util.StepSources;
import com.twinsoft.convertigo.engine.util.ExperimentalFeatures;
import com.twinsoft.convertigo.engine.util.JsonUtils;
import com.twinsoft.convertigo.engine.util.XMLUtils;

@ServiceDefinition(
		name = "Get",
		roles = { Role.WEB_ADMIN, Role.PROJECT_DBO_VIEW },
		available_without_web_studio = true,
		parameters = {
				@ServiceParameterDefinition(
						name = "id",
						description = "the id of the object in the tree",
						required = true
					)
		},
		returnValue = "the properties of the object",
		description = "Returns the properties of a database object, a folder or a project file."
	)
public class Get extends JSonService {

	protected void getServiceResult(HttpServletRequest request, JSONObject response) throws Exception {
		var id = request.getParameter("id");

		if (id == null) {
			throw new ServiceException("missing id parameter");
		}
		var props = new JSONObject();
		if (id.contains("/")) {
			addFileProperties(props, id);
		} else {
			var reg = Utils.parseQName.matcher(id);
			reg.matches();
			var ft = FolderType.parse(reg.group(2));
			if (ft != null) {
				addFolderTypeProperties(props, ft.displayName());
			} else {
				var dbo = Engine.theApp.databaseObjectsManager.getDatabaseObjectByQName(id);
				if (dbo != null) {
					var document = XMLUtils.getDefaultDocumentBuilder().newDocument();
					var elt = dbo.toXml(document, ExportOption.bIncludeBlackListedElements,
							ExportOption.bIncludeCompiledValue, ExportOption.bIncludeDisplayName,
							ExportOption.bIncludeEditorClass, ExportOption.bIncludeShortDescription,
							ExportOption.bHidePassword);
//					document.appendChild(elt);
//					System.out.println(XMLUtils.prettyPrintDOM(document));
					var node = elt.getFirstChild();
					while (node != null) {
						if (node instanceof Element e && e.getNodeName().equals("property")) {
							addDboProperties(dbo, props, e);
						}
						node = node.getNextSibling();
					}
					if (dbo instanceof Transaction transaction) {
						addHandlersProperty(transaction, props);
					}
					addInfosProperties(dbo, props);
					// the block of a Flow item, which its properties do not show: the Studio names it and
					// finds it in the palette
					if (dbo instanceof FlowVirtualObject virtual && !virtual.getVirtualType().isBlank()) {
						response.put("flowType", virtual.getVirtualType());
					}
					// what the source of the object has to fix, which the Studio says above its properties
					if (dbo instanceof FlowVirtualObject virtual && virtual.getDiagnostics() != null) {
						response.put("diagnostics", virtual.getDiagnostics());
					}
				}
			}
		}
		response.put("properties", props);
		response.put("id", id);
	}

	/**
	 * The JavaScript handlers of a transaction, which the Eclipse Studio edits in its own editor.
	 */
	private void addHandlersProperty(Transaction transaction, JSONObject props) throws Exception {
		props.put("Handlers", new JSONObject()
				.put("name", "handlers")
				.put("displayName", "Handlers")
				.put("shortDescription", "The JavaScript functions handling the events of the transaction.")
				.put("description", "JavaScript handlers")
				.put("value", transaction.handlers == null ? "" : transaction.handlers)
				.put("isMultiline", true)
				.put("isExpert", false)
				.put("isHidden", false)
				.put("isDisabled", false)
				.put("isMasked", false)
				.put("editorClass", "")
				.put("class", "java.lang.String")
				.put("kind", "dbo"));
	}

	protected void addInfosProperties(DatabaseObject dbo, JSONObject props) {
		try {
			JSONObject info = new JSONObject().put("category", "Information").put("isDisabled", true);
			var tags = com.twinsoft.convertigo.engine.tags.TagManager.get();
			if (com.twinsoft.convertigo.engine.tags.TagPolicy.supports(com.twinsoft.convertigo.engine.tags.TagManager.Scope.projectObjects, dbo))
				putInfoProperty(dbo, props, "Object tags", makeInfoProperty(info, "P_ObjectTags", tags.labels(com.twinsoft.convertigo.engine.tags.TagManager.Scope.projectObjects, dbo)));
			if (dbo instanceof com.twinsoft.convertigo.beans.core.Project)
				putInfoProperty(dbo, props, "Project tags", makeInfoProperty(info, "P_ProjectTags", tags.labels(com.twinsoft.convertigo.engine.tags.TagManager.Scope.workspaceProjects, dbo)));

			String depth = Integer.toString(dbo instanceof ScreenClass ? ((ScreenClass) dbo).getDepth()
					: org.apache.commons.lang3.StringUtils.countMatches(dbo.getQName(), '.'));
			putInfoProperty(dbo, props, "Depth", makeInfoProperty(info, "P_Depth", depth));

			String exported = dbo.getProject().getInfoForProperty("exported");
			putInfoProperty(dbo, props, "Exported", makeInfoProperty(info, "P_Exported", exported));

			String javaClass = dbo.getClass().getName();
			putInfoProperty(dbo, props, "Java class", makeInfoProperty(info, "P_JavaClass", javaClass));

			String minVersion = (String) dbo.getProject().getMinVersion();
			putInfoProperty(dbo, props, "Min version", makeInfoProperty(info, "P_MinVersion", minVersion));

			String name = dbo.getName();
			putInfoProperty(dbo, props, "Name", makeInfoProperty(info, "P_Name", name));

			String priority = Long.toString(dbo.priority);
			putInfoProperty(dbo, props, "Priority", makeInfoProperty(info, "P_Priority", priority));

			String qname = dbo.getQName();
			putInfoProperty(dbo, props, "QName", makeInfoProperty(info, "P_QName", qname));

			if (dbo instanceof ApplicationComponent) {
				String tplVersion = ((ApplicationComponent) dbo).getTplProjectVersion();
				putInfoProperty(dbo, props, "Template version", makeInfoProperty(info, "P_TemplateVersion", tplVersion));
			}

			String type = null;
			if (dbo instanceof UIDynamicElement) {
				IonBean ionBean = ((UIDynamicElement) dbo).getIonBean();
				if (ionBean != null) {
					type = ionBean.getName();
				}
			}
			try {
				type = type == null
						? CachedIntrospector.getBeanInfo(dbo.getClass()).getBeanDescriptor().getDisplayName()
						: type;
			} catch (Exception e) {
				type = "n/a";
			}
			putInfoProperty(dbo, props, "Type", makeInfoProperty(info, "P_Type", type));

			if (dbo instanceof com.twinsoft.convertigo.beans.flow.Flow) {
				// what the data pickers of the pages know of its result, and how it gets known
				putInfoProperty(dbo, props, "Output schema", outputSchemaProperty(info, dbo.getName(),
						com.twinsoft.convertigo.engine.flow.FlowStudioSupport.outputSchema(dbo)));
			}
		} catch (Exception e) {
		}
	}

	/**
	 * The schema of the result of a script-based requestable, as the data pickers of the pages that call it read it:
	 * declared by its header, learned from its runs in the Studio, or read from its code. Shown read-only, with what
	 * to do to learn it or to complete it: run the requestable in the Execution tab.
	 *
	 * @param info the base of an information property
	 * @param name the name of the requestable, which names the file of its learned schema
	 * @param response the effective output schema, with its sources, as the engine library answers it
	 */
	static JSONObject outputSchemaProperty(JSONObject info, String name, JSONObject response) throws Exception {
		var schema = response == null ? null : response.optJSONObject("schema");
		var type = schema == null ? "" : schema.optString("type", "");
		var properties = schema == null ? null : schema.optJSONObject("properties");
		// an object known as a map (keys that are data) has no field to list, and is known
		var known = schema != null && !"unknown".equals(type) && !"null".equals(type) && (!type.isEmpty() && !"object".equals(type)
				|| properties != null && properties.length() > 0 || schema.optJSONObject("additionalProperties") != null);
		// a run already learned a result, which may tell nothing (an empty or null result) or less than the code
		var ran = response != null && response.optBoolean("learned", false);
		String description;
		if (response != null && response.optBoolean("declared", false)) {
			description = "The schema of its result, declared by the outputs of its header.";
		} else if (ran && known && "learned".equals(response.optString("source"))) {
			// the learned schema is the one shown: one that tells less than the code (a script changed since its last
			// run) or nothing is not, and the row then says to run it with data
			description = "The schema of its result, learned from its runs in the Studio: the data pickers of the pages that call it"
					+ " list its paths. Run it again in the Execution tab to complete it: a later run adds what it sees and removes"
					+ " nothing, so the fields of an older version stay until the file _flow/schemas/" + name
					+ "/result.out.schema.json is removed. An object whose keys are data is shown as a map, without its keys.";
		} else if (known) {
			description = "The schema of its result, read from its code only: run it " + (ran ? "again, with data," : "once")
					+ " in the Execution tab to learn the schema of its real result, which the data pickers of the pages that call it list.";
		} else if (ran) {
			description = "Its runs in the Studio returned no field to list (an empty or null result): run it in the Execution tab"
					+ " with data, and the data pickers of the pages that call it list the paths of its result.";
		} else {
			description = "Run it once in the Execution tab: the schema of its result is learned, and the data pickers of the pages"
					+ " that call it list its paths.";
		}
		return JsonUtils.copy(info).put("name", "P_OutputSchema")
				.put("value", known ? schema.toString(2)
						: ran ? "Not known yet: run it in the Execution tab with data." : "Not known yet: run it once in the Execution tab.")
				.put("isMultiline", known)
				.put("shortDescription", description);
	}

	private void putInfoProperty(DatabaseObject dbo, JSONObject props, String label, JSONObject property) throws Exception {
		if (!(dbo instanceof FlowVirtualObject virtual) || !virtual.hasProjectedInformationProperty(label)) {
			if (props.has(label)) {
				// a property of the object has this label, as the type of a JSON field
				props.put(property.getString("name"), property.put("displayName", label));
			} else {
				props.put(label, property);
			}
		}
	}

	/**
	 * The value of the global symbols a property uses, as the properties of the Eclipse Studio show it after
	 * its text, or that a symbol is undefined; a masked property keeps its secret.
	 */
	private static void addCompiledValue(JSONObject property, String value) throws Exception {
		if (value == null || !value.contains("${") || property.optBoolean("isMasked", false)) {
			return;
		}
		try {
			var compiled = Engine.theApp.databaseObjectsManager.getCompiledValue(value);
			if (!value.equals(compiled)) {
				property.put("compiledValue", compiled);
			}
		} catch (com.twinsoft.convertigo.engine.UndefinedSymbolsException e) {
			property.put("undefinedSymbols", true);
		}
	}

	private JSONObject makeInfoProperty(JSONObject info, String name, Object value) throws Exception {
		return JsonUtils.copy(info).put("name", name).put("value", value);
	}

	protected void addFolderTypeProperties(JSONObject props, String name) throws Exception {
		props.put("Name", new JSONObject().put("name", "Name").put("value", name).put("category", "Information")
				.put("isDisabled", true));
	}

	protected void addFileProperties(JSONObject props, String id) throws Exception {
		var split = id.split("/", 2);
		var qname = split[0];
		var path = split[1];

		var project = (Project) Engine.theApp.databaseObjectsManager.getDatabaseObjectByQName(qname);
		var root = project.getDirFile();
		var file = new File(root, path);
		var name = file.getName().equals(project.getName()) && path.isBlank() ? "Files" : file.getName();
		var length = file.length();

		props.put("Name", new JSONObject().put("name", "Name").put("value", name).put("category", "Information")
				.put("isDisabled", true));
		props.put("Path", new JSONObject().put("name", "Path").put("value", path).put("category", "Information")
				.put("isDisabled", true));
		props.put("Size", new JSONObject().put("name", "Size").put("value", length).put("category", "Information")
				.put("isDisabled", true));
	}

	/** The values of a possibleValues element: an empty value (no text) is a value of the list too, not its end. */
	static JSONArray possibleValues(Element possibleValues) throws org.codehaus.jettison.json.JSONException {
		var values = new JSONArray();
		for (Node v = possibleValues.getFirstChild(); v != null; v = v.getNextSibling()) {
			if (v instanceof Element value && value.getTagName().equals("value")) {
				var label = value.getAttribute("label");
				// a proposed value that says what it is (the type and the default of an input): shown with it
				values.put(label.isEmpty() ? value.getTextContent()
						: new JSONObject().put("value", value.getTextContent()).put("text", label));
			}
		}
		return values;
	}

	protected void addDboProperties(DatabaseObject dbo, JSONObject props, Element elt) throws Exception {
		JSONObject property = new JSONObject();

		NamedNodeMap map = elt.getAttributes();
		for (int i = 0; i < map.getLength(); i++) {
			Node node = map.item(i);
			var nodeName = node.getNodeName();
			var nodeValue = node.getNodeValue();
			nodeValue = "null".equals(nodeValue) ? "" : nodeValue;
			Boolean.valueOf(nodeValue);
			if ("true".equals(nodeValue) || "false".equals(nodeValue)) {
				property.put(nodeName, Boolean.valueOf(nodeValue));
			} else {
				property.put(nodeName, nodeValue);
			}
		}

		var displayName = elt.getAttribute("displayName");
		Node fc = elt.getFirstChild();
		var nodeName = fc.getNodeName();
		if (property.optBoolean("isMasked") && "java.lang.String".equals(nodeName) && fc instanceof Element c) {
			var value = c.getAttribute("value");
			var ciphered = property.optBoolean("ciphered");
			property.put("hasMaskedValue", !value.isEmpty()
					&& (!ciphered || !value.equals(DatabaseObject.encryptPropertyValue(""))));
			property.remove("ciphered");
		} else if (fc instanceof Element c && c.hasAttribute("value")) {
			if ("beanData".equals(displayName)) {
				addIonProperties(dbo, props, c.getAttribute("value"));
			} else {
				property.put("value", c.getAttribute("value"));
				// a value of a Flow node writes its expressions as ${expression}, not global symbols
				if (dbo.compilesGlobalSymbols()) {
					addCompiledValue(property, c.getAttribute("value"));
				}
			}

			Node next = fc.getNextSibling();
			if (next != null && next instanceof Element n && n.getTagName().equals("possibleValues")) {
				property.put("values", possibleValues(n));
			}
		} else if ("xmlizable".equals(nodeName) && fc instanceof Element c && c.hasAttribute("classname")) {
			var classname = c.getAttribute("classname");
			if ("com.twinsoft.convertigo.beans.ngx.components.MobileSmartSourceType".equals(classname)) {
				String mss = c.getFirstChild().getTextContent();
				int index = mss.indexOf(":");
				String mode = "plain";
				Object value = "";
				if (index != -1) {
					mode = mss.substring(0, index);
					try {
						value = mode.equals("source") ? new JSONObject(mss.substring(index + 1))
								: mss.substring(index + 1);
					} catch (Exception e) {
						value = mode.equals("source") ? new JSONObject() : "";
					}
				}
				property.put("mode", mode);
				property.put("originalMode", mode);
				property.put("value", value);
				if (property.optString("editorClass").isBlank()) {
					// the editor the Eclipse Studio gives it, which an engine without Studio does not know
					property.put("editorClass", "NgxSmartSourcePropertyDescriptor");
				}
			} else if ("com.twinsoft.convertigo.beans.steps.SmartType".equals(classname)) {
				var smartType = new SmartType();
				Node smartNode = c.getFirstChild();
				while (smartNode != null && !(smartNode instanceof Element)) {
					smartNode = smartNode.getNextSibling();
				}
				if (smartNode != null) {
					smartType.readXml(smartNode);
				}
				var mode = switch (smartType.getMode()) {
				case JS -> "script";
				case SOURCE -> "source";
				default -> "plain";
				};
				Object value = smartType.getExpression();
				if (smartType.isUseSource()) {
					var source = new JSONArray();
					for (String part : smartType.getSourceDefinition()) {
						source.put(part);
					}
					value = source;
				}
				property.put("smartType", true);
				property.put("mode", mode);
				property.put("originalMode", mode);
				property.put("value", value);
			} else if (FontSource.class.getName().equals(classname)) {
				// a font of the NGX fonts, as its JSON definition
				var font = new FontSource();
				Node fontNode = c.getFirstChild();
				while (fontNode != null && !(fontNode instanceof Element)) {
					fontNode = fontNode.getNextSibling();
				}
				if (fontNode != null) {
					font.readXml(fontNode);
				}
				property.put("value", font.getString());
				property.put("font", true);
			} else if (XmlQName.class.getName().equals(classname)) {
				// a type or an element of the schemas of the project, as {namespace}name
				var qname = new XmlQName();
				Node qnameNode = c.getFirstChild();
				while (qnameNode != null && !(qnameNode instanceof Element)) {
					qnameNode = qnameNode.getNextSibling();
				}
				if (qnameNode != null) {
					qname.readXml(qnameNode);
				}
				property.put("value", qname.isEmpty() ? "" : qname.getQName().toString());
				property.put("qname", QNames.kind(elt.getAttribute("name")));
			} else if (XMLVector.class.getName().equals(classname)) {
				// a table the Studio edits as rows of cells
				var rows = PropertyTables.rows(dbo, elt.getAttribute("name"));
				if (StepSources.handles(dbo, elt.getAttribute("name"))) {
					// a source of a step, which the source picker shows: the priority of its step and its xpath
					var definition = stepSource(dbo, elt.getAttribute("name"));
					property.put("value", new JSONArray(definition));
					property.put("sourceLabel", sourceLabel(dbo, definition));
				} else if (rows != null) {
					property.put("value", rows);
					property.put("table", true);
					var editor = PropertyTables.editor(dbo, elt.getAttribute("name"));
					if (editor != null && property.optString("editorClass").isBlank()) {
						property.put("editorClass", editor);
					}
					var labels = sourceLabels(dbo, rows);
					if (labels.length() > 0) {
						// the step sources of the cells, as the source picker names them
						property.put("sourceLabels", labels);
					}
				} else {
					property.put("value", "n/a");
				}
			} else {
				property.put("value", "n/a");
			}
		} else {
			property.put("value", "n/a");
		}
		var nillable = PropertyTables.nillableValue(dbo, elt.getAttribute("name"));
		if (nillable != null) {
			// a value that can be null, as the default value of a variable, and a list for a multi-valued one
			property.put("nillable", true);
			property.put("isNull", Boolean.TRUE.equals(((com.twinsoft.convertigo.beans.core.INillableProperty) dbo)
					.isNullProperty(elt.getAttribute("name"))));
			if (nillable instanceof XMLVector<?> list) {
				var rows = new JSONArray();
				for (var item : list) {
					rows.put(new JSONArray().put(item == null ? "" : String.valueOf(item)));
				}
				property.put("value", rows);
				property.put("table", true);
				property.put("editorClass", "ArrayOrNullEditor");
			}
		}
		var tags = PropertyTags.tags(dbo, elt.getAttribute("name"));
		if (tags != null && property.has("value")) {
			// an index of the tags of an Eclipse Studio editor, shown as its tag
			var value = property.getString("value");
			if (value.matches("\\d+") && Integer.parseInt(value) < tags.length) {
				property.put("value", tags[Integer.parseInt(value)]);
			}
			property.put("values", new JSONArray(Arrays.asList(tags)));
		}
		var models = PropertyTags.models(dbo, elt.getAttribute("name"));
		if (models != null) {
			// the models the property can reference, proposed as the model editor of the Eclipse Studio lists them
			property.put("values", models);
			property.put("freeText", true);
		}
		if (PropertyTags.freeText(dbo, elt.getAttribute("name"))) {
			// the choices are proposed, a typed text is taken as well
			property.put("freeText", true);
		}
		var flags = PropertyTags.flags(dbo, elt.getAttribute("name"));
		if (flags != null) {
			property.put("flags", flags);
		}
		if (dbo instanceof com.twinsoft.convertigo.beans.core.MobileApplication
				&& "endpoint".equals(elt.getAttribute("name"))) {
			// the URL the mobile application reaches the server with, which the Studio chooses among the known ones
			property.put("endpoint", true);
		}
		if (dbo instanceof ProjectSchemaReference && "projectName".equals(elt.getAttribute("name"))) {
			// a project of the workspace or of a remote repository, which the Studio edits by its parts
			property.put("projectReference", true);
		}
		if (NamedSources.handles(dbo, elt.getAttribute("name"))) {
			// another object, which the Studio chooses among the ones it can name
			property.put("namedSource", true);
		}
		property.put("class", nodeName);
		property.put("kind", "dbo");

		boolean shouldAdd = !property.has("isHidden") || "false".equals(property.getString("isHidden"));
		// a property of the experimental features that is off, while they are not shown (an existing native one stays)
		if (shouldAdd && ExperimentalFeatures.isHiddenProperty(dbo, elt.getAttribute("name"))) {
			shouldAdd = false;
		}
		if (shouldAdd) {
			props.put(displayName, property);
		}
	}

	/**
	 * @return the labels of the step sources of the cells, by their priority and xpath separated by a space
	 */
	private static JSONObject sourceLabels(DatabaseObject dbo, JSONArray rows) throws Exception {
		var labels = new JSONObject();
		for (int r = 0; r < rows.length(); r++) {
			var row = rows.getJSONArray(r);
			for (int c = 0; c < row.length(); c++) {
				if (row.get(c) instanceof JSONArray source && source.length() > 1) {
					var definition = new XMLVector<String>();
					for (int i = 0; i < source.length(); i++) {
						definition.add(source.optString(i));
					}
					labels.put(source.optString(0) + " " + source.optString(1), sourceLabel(dbo, definition));
				}
			}
		}
		return labels;
	}

	@SuppressWarnings("unchecked")
	private static XMLVector<String> stepSource(DatabaseObject dbo, String name) throws Exception {
		if (dbo instanceof IStepSourceContainer container && "sourceDefinition".equals(name)) {
			return container.getSourceDefinition();
		}
		for (var pd : java.beans.Introspector.getBeanInfo(dbo.getClass()).getPropertyDescriptors()) {
			if (pd.getName().equals(name) && pd.getReadMethod() != null
					&& pd.getReadMethod().invoke(dbo) instanceof XMLVector<?> source) {
				return (XMLVector<String>) source;
			}
		}
		return new XMLVector<>();
	}

	private static String sourceLabel(DatabaseObject dbo, XMLVector<String> definition) {
		var owner = dbo instanceof Step step ? step : dbo.getParent() instanceof Step step ? step : null;
		if (owner == null || definition.isEmpty()) {
			return "";
		}
		try {
			return new StepSource(owner, definition).getLabel();
		} catch (Exception e) {
			return "";
		}
	}

	protected void addIonProperties(DatabaseObject dbo, JSONObject props, String beanData) throws Exception {
		com.twinsoft.convertigo.beans.ngx.components.dynamic.IonBean ionBean = com.twinsoft.convertigo.beans.ngx.components.dynamic.ComponentManager.of(dbo)
				.loadBean(beanData);
		for (com.twinsoft.convertigo.beans.ngx.components.dynamic.IonProperty ionProperty : ionBean.getProperties()
				.values()) {
			String pLabel = ionProperty.getLabel();
			JSONObject property = ionProperty.getJSONObject();
			boolean shouldAdd = !property.getBoolean("hidden");
			if (shouldAdd) {
				property.remove("hidden");
				property.remove("attr");
				property.remove("composite");
				property.put("kind", "ion");
				if (NamedSources.handles(dbo, ionProperty.getName())) {
					property.put("namedSource", true);
				}
				props.put(pLabel, property);
			}
		}
	}
}
