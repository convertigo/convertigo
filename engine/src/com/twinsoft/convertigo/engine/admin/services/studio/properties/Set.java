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

import java.beans.BeanInfo;
import java.beans.Introspector;
import java.beans.PropertyDescriptor;
import java.lang.reflect.Method;
import java.util.Objects;

import javax.xml.namespace.QName;

import jakarta.servlet.http.HttpServletRequest;

import org.apache.commons.lang3.ClassUtils;
import org.codehaus.jettison.json.JSONArray;
import org.codehaus.jettison.json.JSONObject;

import com.twinsoft.convertigo.beans.common.FontSource;
import com.twinsoft.convertigo.beans.common.FormatedContent;
import com.twinsoft.convertigo.beans.common.XMLVector;
import com.twinsoft.convertigo.beans.common.XmlQName;
import com.twinsoft.convertigo.beans.core.DatabaseObject;
import com.twinsoft.convertigo.beans.core.IDynamicPropertyContainer;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.core.Transaction;
import com.twinsoft.convertigo.beans.flow.FlowEngine;
import com.twinsoft.convertigo.beans.flow.FlowVirtualObject;
import com.twinsoft.convertigo.beans.ngx.components.MobileSmartSourceType;
import com.twinsoft.convertigo.beans.ngx.components.UIDynamicElement;
import com.twinsoft.convertigo.beans.ngx.components.MobileSmartSourceType.Mode;
import com.twinsoft.convertigo.beans.ngx.components.dynamic.IonBean;
import com.twinsoft.convertigo.beans.steps.SmartType;
import com.twinsoft.convertigo.beans.variables.RequestableVariable;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.admin.services.JSonService;
import com.twinsoft.convertigo.engine.admin.services.ServiceException;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition.Type;
import com.twinsoft.convertigo.engine.admin.services.studio.Utils;
import com.twinsoft.convertigo.engine.admin.services.studio.ngxbuilder.BuilderUtils;
import com.twinsoft.convertigo.engine.flow.FlowStudioSupport;
import com.twinsoft.convertigo.engine.util.EnumUtils;
import com.twinsoft.convertigo.engine.util.StepSources;

@ServiceDefinition(
		name = "Set",
		roles = { Role.WEB_ADMIN, Role.PROJECT_DBO_CONFIG },
		available_without_web_studio = true,
		parameters = {
				@ServiceParameterDefinition(
						name = "profile",
						description = "true to profile the performance of the change",
						type = Type.BOOLEAN
					),
				@ServiceParameterDefinition(
						name = "id",
						description = "the id of the object in the tree",
						required = true
					),
				@ServiceParameterDefinition(
						name = "save",
						description = "true to save the project after the change",
						type = Type.BOOLEAN
					),
				@ServiceParameterDefinition(
						name = "props",
						description = "the JSON array of the properties to set, as objects with name, value and optional mode; required unless prop is given",
						type = Type.JSON
					),
				@ServiceParameterDefinition(
						name = "prop",
						description = "a single JSON property object to set, used when props is missing",
						type = Type.JSON
					),
				@ServiceParameterDefinition(
						name = "sameAs",
						description = "the id of an object of the same type, the change is skipped if the object is of another type"
					)
		},
		returnValue = "the result of the change",
		description = "Sets properties of a database object."
	)
public class Set extends JSonService {

	@Override
	protected void getServiceResult(HttpServletRequest request, JSONObject response) throws Exception {
		// profile=true: the durations of its phases in _profile, as studio.treeview.Get
		var profileOwner = FlowStudioSupport.startPerformanceProfile(
				Boolean.parseBoolean(request.getParameter("profile")), "studio.properties.Set");
		try {
			setProperties(request, response);
		} finally {
			FlowStudioSupport.finishPerformanceProfile(profileOwner, response);
		}
	}

	private void setProperties(HttpServletRequest request, JSONObject response) throws Exception {
		// id: the id of the target bean in tree
		var id = request.getParameter("id");
		if (id == null) {
			throw new ServiceException("missing id parameter");
		}

		var save = request.getParameter("save");
		var props = request.getParameter("props");
		var prop = request.getParameter("prop");
		if (prop != null && props == null) {
			props = "[" + prop + "]";
		}
		if (props == null) {
			throw new ServiceException("missing prop or props parameter");
		}

		var done = false;
		var dbo = resolveTarget(id);
		var sameAs = request.getParameter("sameAs");
		if (dbo != null && sameAs != null && !sameAs.isBlank()) {
			// the properties set on several selected objects go only to the objects of the same type
			var model = resolveTarget(sameAs);
			if (model == null || !model.getClass().equals(dbo.getClass())) {
				response.put("done", false);
				response.put("skipped", true);
				return;
			}
		}
		if (dbo instanceof FlowVirtualObject virtual) {
			virtual.consumeLastSourceMutationResult();
		}
		if (dbo != null) {
			var jsonArray = new JSONArray(props);
			for (var i = 0; i < jsonArray.length(); i++) {
				// a value is refused, as the editors of the Eclipse Studio refuse it, before any is set
				var checked = jsonArray.getJSONObject(i);
				if (checked.opt("value") instanceof String text) {
					var invalid = PropertyValidators.invalid(dbo, checked.getString("name"), text);
					if (invalid != null) {
						throw new ServiceException(invalid);
					}
				}
			}
			for (var i = 0; i < jsonArray.length(); i++) {
				Object oldValue = null, newValue = null;
				var jsonObject = jsonArray.getJSONObject(i);
				var pname = jsonObject.getString("name");
				Object rawValue = jsonObject.get("value");
				var pvalue = rawValue instanceof JSONArray ? rawValue.toString() : jsonObject.getString("value");
				var mode = jsonObject.has("mode") ? jsonObject.getString("mode") : "plain";
				if (PropertyTables.setNillable(dbo, pname, rawValue, jsonObject.optBoolean("isNull", false))) {
					// the default value of a variable, null or a text, a list for a multi-valued one
					done = true;
					dbo.hasChanged = true;
					refreshRequestableProjection(dbo, pname, response);
					continue;
				}

				var msst = new MobileSmartSourceType(pvalue);
				if ("script".equals(mode)) {
					msst = new MobileSmartSourceType();
					msst.setMode(Mode.SCRIPT);
					msst.setSmartValue(pvalue);
				} else if ("source".equals(mode)) {
					msst = new MobileSmartSourceType();
					msst.setMode(Mode.SOURCE);
					msst.setSmartValue(pvalue);
				}

				if (dbo instanceof Transaction transaction && "handlers".equals(pname)) {
					// the JavaScript handlers of a transaction, which are not a property of its bean
					var changed = !Objects.equals(transaction.getExpression(), pvalue);
					transaction.setExpression(pvalue);
					if (changed) {
						refreshRequestableProjection(dbo, pname, response);
					}
					done = true;
					dbo.hasChanged = true;
					continue;
				}

				if (dbo instanceof IDynamicPropertyContainer dynamicPropertyContainer
						&& dynamicPropertyContainer.setDynamicProperty(pname, pvalue)) {
					done = true;
					dbo.hasChanged = true;
					refreshRequestableProjection(dbo, pname, response);
					BuilderUtils.dboChanged(dbo, pname, jsonObject.has("originalValue") ? jsonObject.opt("originalValue") : "", pvalue);
					continue;
				}

				var beanInfo = Introspector.getBeanInfo(dbo.getClass());
				var propertyDescriptors = beanInfo.getPropertyDescriptors();
				for (var pd : propertyDescriptors) {
					if (pd.getName().equals(pname)) {
						var setter = pd.getWriteMethod();
						var getter = pd.getReadMethod();
						var pdc = pd.getPropertyEditorClass();
						var ptc = pd.getPropertyType();

						oldValue = getter.invoke(dbo);

						// an engine without the Eclipse Studio gives no editor class, the type tells the smart sources
						if (pdc != null && pdc.getSimpleName().equals("NgxSmartSourcePropertyDescriptor")
								|| MobileSmartSourceType.class.equals(ptc)) {
							setter.invoke(dbo, new Object[] { msst });
						} else if (FontSource.class.equals(ptc)) {
							// a font of the NGX fonts, as its JSON definition
							var font = new FontSource();
							font.setString(pvalue == null || pvalue.isBlank() ? "{}" : new JSONObject(pvalue).toString());
							setter.invoke(dbo, new Object[] { font });
						} else if (XmlQName.class.equals(ptc)) {
							// a type or an element of the schemas of the project, as {namespace}name
							setter.invoke(dbo, new Object[] { pvalue == null || pvalue.isBlank() ? new XmlQName()
									: new XmlQName(QName.valueOf(pvalue)) });
						} else if (SmartType.class.equals(ptc)) {
							setter.invoke(dbo, new Object[] { makeSmartType(mode, rawValue, pvalue) });
						} else if (rawValue instanceof JSONArray parts && StepSources.handles(dbo, pname)) {
							// a source of a step: the priority of its step and its xpath
							var source = new XMLVector<String>();
							for (int part = 0; part < parts.length(); part++) {
								source.add(parts.getString(part));
							}
							setter.invoke(dbo, new Object[] { source });
						} else if (rawValue instanceof JSONArray rows && PropertyTables.isTable(getter.getGenericReturnType())) {
							// a table edited by the Studio as rows of cells
							setter.invoke(dbo, new Object[] { PropertyTables.fromJson(rows, oldValue) });
						} else if (pname.equals("actionValue")) {// CustomAction
							var fc = new FormatedContent(pvalue);
							setter.invoke(dbo, new Object[] { fc });
						} else {
							if (dbo.matchesCipheredPropertyValue(pname, pvalue, oldValue)) {
								done = true;
								break;
							}
							// a tag of the Eclipse Studio editors is set as its index
							pvalue = PropertyTags.index(dbo, pname, pvalue);
							var propertyValue = dbo.compileProperty(pname, pvalue).toString();
							var oPropertyValue = createObject(ptc, propertyValue);

							if (oPropertyValue != null) {
								var args = new Object[] { oPropertyValue };
								setter.invoke(dbo, args);
							} else if (!propertyValue.isEmpty()) {
								// as a source of a step given as a text: nothing is set, so nothing is done
								throw new ServiceException("The property " + pname + " cannot take a text value.");
							}
						}

						newValue = getter.invoke(dbo);

						break;
					}
				}

				if (dbo instanceof UIDynamicElement) {
					IonBean ionBean = ((UIDynamicElement) dbo).getIonBean();
					if (ionBean != null && ionBean.getProperty(pname) != null) {
						oldValue = ionBean.getPropertyValue(pname);
						ionBean.setPropertyValue(pname, msst);
						newValue = ionBean.getPropertyValue(pname);
					}
				}

				if (!Objects.equals(oldValue, newValue)) {
					refreshRequestableProjection(dbo, pname, response);
				}
				if (oldValue != null && newValue != null) {
					done = true;
					dbo.hasChanged = true;

					// notify for app generation
					BuilderUtils.dboChanged(dbo, pname, oldValue, newValue);
					if (!oldValue.equals(newValue)) {
						// as the Eclipse Studio applies them to any changed property, not only at a rename
						var unused = com.twinsoft.convertigo.engine.admin.services.studio.dbo.DboUtils.ownPropertyChanged(dbo, pname, oldValue);
						if (!unused.isEmpty()) {
							// the variables the change no longer uses, which the Studio offers to delete
							response.put("unusedVariables", new org.codehaus.jettison.json.JSONArray(unused));
						}
					}
					if (dbo instanceof com.twinsoft.convertigo.beans.ngx.components.ApplicationComponent
							&& "tplProjectName".equals(pname) && !oldValue.equals(newValue)) {
						response.put("notice", BuilderUtils.templateChanged(dbo.getProject()));
					}
				}
			}
			FlowStudioSupport.performanceProfileMark("properties.set");
			if (save != null && save.equals("true")) {
				saveProject(dbo.getProject());
				FlowStudioSupport.performanceProfileMark("properties.saveProject");
			}
		}

		if (done) {
			response.put("done", true);
			response.put("id", dbo.getFullQName());
			// the global symbols the properties use and the engine does not know, which the Eclipse Studio
			// offers to create
			var undefinedSymbols = new java.util.TreeSet<String>();
			var names = new JSONArray(props);
			for (var i = 0; i < names.length(); i++) {
				var errors = dbo.getSymbolsErrors(names.getJSONObject(i).getString("name"));
				if (errors != null) {
					undefinedSymbols.addAll(errors);
				}
			}
			if (!undefinedSymbols.isEmpty()) {
				response.put("undefinedSymbols", new JSONArray(undefinedSymbols));
			}
			if (dbo instanceof FlowVirtualObject virtual) {
				var mutation = virtual.consumeLastSourceMutationResult();
				if (mutation != null) {
					// Forward the provider's authoritative selection and projection, just
					// like tree actions. A property may change the object's identity.
					for (var keys = mutation.keys(); keys.hasNext();) {
						var key = (String) keys.next();
						response.put(key, mutation.get(key));
					}
					response.put("previousId", id);
				}
			}
			response.put("state", "success");
			response.put("message", "Properties have been successfully updated!");
		} else {
			response.put("done", false);
		}
	}

	protected DatabaseObject resolveTarget(String id) throws Exception {
		return Utils.getDbo(id);
	}

	private static void refreshRequestableProjection(DatabaseObject dbo, String name, JSONObject response) throws Exception {
		if ("comment".equals(name) || dbo instanceof RequestableVariable && "value".equals(name)) {
			return;
		}
		var engine = FlowEngine.requestableChanged(dbo, dbo.getParent());
		if (engine != null) {
			response.put("requestableProjectionId", engine.getFullQName());
		}
	}

	protected void saveProject(Project project) throws Exception {
		// the other instances of a shared workspace reload it (DatabaseObjectsManager.exportProject)
		Engine.theApp.databaseObjectsManager.exportProject(project);
	}

	private static SmartType makeSmartType(String mode, Object rawValue, String pvalue) throws Exception {
		var smartType = new SmartType();
		if ("script".equals(mode)) {
			smartType.setMode(SmartType.Mode.JS);
			smartType.setExpression(pvalue);
		} else if ("source".equals(mode)) {
			smartType.setMode(SmartType.Mode.SOURCE);
			var source = new XMLVector<String>();
			if (rawValue instanceof JSONArray array) {
				for (int i = 0; i < array.length(); i++) {
					source.add(array.getString(i));
				}
			} else if (pvalue != null && !pvalue.isBlank()) {
				var value = pvalue.trim();
				if (value.startsWith("[")) {
					var array = new JSONArray(value);
					for (int i = 0; i < array.length(); i++) {
						source.add(array.getString(i));
					}
				} else {
					source.add(value);
				}
			}
			smartType.setSourceDefinition(source);
		} else {
			smartType.setMode(SmartType.Mode.PLAIN);
			smartType.setExpression(pvalue);
		}
		smartType.pack();
		return smartType;
	}

	public static Object createObject(Class<?> propertyClass, String value) throws ServiceException {
		Object oPropertyValue = null;

		propertyClass = ClassUtils.primitiveToWrapper(propertyClass);
		if (Number.class.isAssignableFrom(propertyClass) || String.class.isAssignableFrom(propertyClass)) {
			try {
				oPropertyValue = propertyClass.getConstructor(String.class).newInstance(value);
			} catch (Exception e) {
				throw new ServiceException("Error when create the object:\n" + e.getMessage());
			}
		} else if (Boolean.class.isAssignableFrom(propertyClass)) {
			oPropertyValue = Boolean.parseBoolean(value);
		} else if (Enum.class.isAssignableFrom(propertyClass)) {
			oPropertyValue = EnumUtils.valueOf(propertyClass, value);
		} else if (Object.class.equals(propertyClass)) {
			oPropertyValue = value;
		}

		return oPropertyValue;
	}

}
