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

package com.twinsoft.convertigo.engine.admin.services.studio.palette;

import java.beans.BeanDescriptor;
import java.beans.BeanInfo;
import java.beans.PropertyDescriptor;
import java.util.Arrays;
import java.util.List;

import jakarta.servlet.http.HttpServletRequest;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.text.StringEscapeUtils;
import org.codehaus.jettison.json.JSONArray;
import org.codehaus.jettison.json.JSONObject;

import com.twinsoft.convertigo.beans.core.DatabaseObject;
import com.twinsoft.convertigo.beans.core.MySimpleBeanInfo;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.core.Sequence;
import com.twinsoft.convertigo.beans.flow.Flow;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.DatabaseObjectsManager;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.admin.services.JSonService;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition.Type;
import com.twinsoft.convertigo.engine.admin.services.studio.Utils;
import com.twinsoft.convertigo.engine.dbo_explorer.DboBean;
import com.twinsoft.convertigo.engine.dbo_explorer.DboBeans;
import com.twinsoft.convertigo.engine.dbo_explorer.DboCategory;
import com.twinsoft.convertigo.engine.dbo_explorer.DboGroup;
import com.twinsoft.convertigo.engine.flow.FlowStudioSupport;
import com.twinsoft.convertigo.engine.util.DocumentationHelper;
import com.twinsoft.convertigo.engine.util.ExperimentalFeatures;
import com.twinsoft.convertigo.engine.util.RequiredProjects;

@ServiceDefinition(
		name = "Get",
		roles = { Role.WEB_ADMIN, Role.PROJECT_DBO_VIEW },
		parameters = {
				@ServiceParameterDefinition(
						name = "profile",
						description = "true to profile the performance of the palette",
						type = Type.BOOLEAN
					),
				@ServiceParameterDefinition(
						name = "id",
						description = "the id of the object that receives the new objects"
					)
		},
		returnValue = "the categories of the palette",
		description = "Returns the palette of the objects that can be added to a database object."
	)
public class Get extends JSonService {

	@Override
	protected void getServiceResult(HttpServletRequest request, JSONObject response) throws Exception {
		// profile=true: the durations of its phases in _profile, as studio.treeview.Get
		var profileOwner = FlowStudioSupport.startPerformanceProfile(
				Boolean.parseBoolean(request.getParameter("profile")), "studio.palette.Get");
		try {
			var id = request.getParameter("id");
			response.put("id", id);
			response.put("categories", getPalette(id));
			// where a new object goes next to this one, when its provider offers it
			response.put("positions", id.contains("/") ? new JSONArray() : FlowStudioSupport.positions(Utils.getDbo(id)));
			var notice = id.contains("/") ? "" : FlowStudioSupport.paletteNotice(Utils.getDbo(id));
			if (!notice.isEmpty()) {
				response.put("notice", notice);
			}
		} finally {
			FlowStudioSupport.finishPerformanceProfile(profileOwner, response);
		}
	}

	private JSONArray getPalette(String id) throws Exception {
		if (id.contains("/")) {
			return new JSONArray();
		}

		var parentDbo = Utils.getDbo(id);
		var folderType = Utils.getFolderType(id);
		FlowStudioSupport.performanceProfileMark("palette.target");

		JSONArray categories = new JSONArray();
		if (folderType == null && FlowStudioSupport.isFlowPaletteTarget(parentDbo)) {
			return FlowStudioSupport.paletteCategories(parentDbo);
		}

		if (folderType == null && parentDbo instanceof Project project) {
			var frontend = FlowStudioSupport.projectFrontendCategory(project);
			if (frontend != null) {
				categories.put(frontend);
			}
		}

		for (DboGroup g : Engine.theApp.getDboExplorerManager().getGroups()) {
			String groupName = g.getName();
			for (DboCategory c : g.getCategories()) {
				String categoryName = c.getName().isEmpty() ? groupName : c.getName();

				for (DboBeans bs : c.getBeans()) {
					String category = bs.getName().isEmpty() ? categoryName : bs.getName();

					JSONObject jsonCategory = new JSONObject();
					jsonCategory.put("type", "Category");
					jsonCategory.put("name", category);
					jsonCategory.put("items", new JSONArray());
					categories.put(jsonCategory);

					for (DboBean b : bs.getBeans()) {
						String cn = b.getClassName();
						// the steps of the experimental features are offered only while they are shown,
						// the beans of a library project only while it is loaded
						if (ExperimentalFeatures.isHiddenBean(b) || RequiredProjects.isHiddenBean(b)) {
							continue;
						}
						if ((cn.startsWith("com.twinsoft.convertigo.beans.ngx.components.")
								|| cn.startsWith("com.twinsoft.convertigo.beans.mobile.components."))
								&& !cn.endsWith("PageComponent")) {
							continue;
						}

						var isAllowedIn = false;
						try {
							boolean force = false;
							if (parentDbo != null /* isType[0] */) {
								String cls = b.getClassName();
								if (parentDbo instanceof Sequence && !(parentDbo instanceof Flow)) {
									force = cls.startsWith("com.twinsoft.convertigo.beans.steps.")
											|| cls.startsWith("com.twinsoft.convertigo.beans.variables.Step");
								} else if (parentDbo instanceof com.twinsoft.convertigo.beans.ngx.components.ApplicationComponent) {
									force = cls.startsWith("com.twinsoft.convertigo.beans.ngx.");
								} else if (parentDbo instanceof com.twinsoft.convertigo.beans.mobile.components.ApplicationComponent) {
									force = cls.startsWith("com.twinsoft.convertigo.beans.mobile.");
								}
							}
							isAllowedIn = force || DatabaseObjectsManager.checkParent(parentDbo.getClass(), b);
							if (folderType != null && isAllowedIn) {
								isAllowedIn = DatabaseObject
										.getFolderType(Class.forName(b.getClassName())) == folderType;
							}
						} catch (Exception e) {
						}

						if (!isAllowedIn) {
							continue;
						}

						String beanInfoClassName = b.getClassName() + "BeanInfo";
						Class<?> beanInfoClass = Class.forName(beanInfoClassName);
						BeanInfo bi = (BeanInfo) beanInfoClass.getConstructor().newInstance();
						BeanDescriptor bd = bi.getBeanDescriptor();
						String description = b.isDocumented() ? bd.getShortDescription() : "Not yet documented |";
						DocumentationHelper.Documentation documentation = DocumentationHelper.parse(description);

						JSONObject jsonItem = new JSONObject();
						jsonItem.put("type", "Dbo");
						jsonItem.put("id", cn);
						jsonItem.put("name", bd.getDisplayName());
						jsonItem.put("classname", cn);
						jsonItem.put("description", description);
						jsonItem.put("shortDescriptionHtml", documentation.getShortHtml());
						jsonItem.put("shortDescriptionText", documentation.getShortText());
						jsonItem.put("longDescriptionHtml", documentation.getLongHtml());
						jsonItem.put("longDescriptionText", documentation.getLongText());
						jsonItem.put("propertiesDescriptionHtml", getPropertiesDescription(bi));
						jsonItem.put("icon", MySimpleBeanInfo.getIconName(bi, BeanInfo.ICON_COLOR_32x32));
						jsonItem.put("builtin", true);
						jsonItem.put("additional", false);
						jsonCategory.getJSONArray("items").put(jsonItem);
					}
					if (jsonCategory.getJSONArray("items").length() == 0) {
						categories.remove(jsonCategory);
					}
				}
			}
		}

		com.twinsoft.convertigo.beans.ngx.components.dynamic.ComponentManager cm = com.twinsoft.convertigo.beans.ngx.components.dynamic.ComponentManager.of(parentDbo);
		List<String> groups = cm.getGroups();
		List<com.twinsoft.convertigo.beans.ngx.components.dynamic.Component> components = cm.getComponents();

		for (String group : groups) {
			JSONObject jsonCategory = new JSONObject();
			jsonCategory.put("type", "Category");
			jsonCategory.put("name", group);
			jsonCategory.put("items", new JSONArray());
			categories.put(jsonCategory);

			for (com.twinsoft.convertigo.beans.ngx.components.dynamic.Component component : components) {
				if (component.getGroup().equals(group)) {
					String cn = "";
					try {
						cn = cm.createBean(component).getClass().getCanonicalName();
					} catch (Exception e) {
					}

					var isAllowedIn = parentDbo != null ? component.isAllowedIn(parentDbo) : false;
					if (folderType != null && isAllowedIn) {
						isAllowedIn = DatabaseObject.getFolderType(Class.forName(cn)) == folderType;
					}

					if (!isAllowedIn) {
						continue;
					}

					String componentDescription = component.getDescription();
					DocumentationHelper.Documentation componentDoc = DocumentationHelper.parse(componentDescription);

					JSONObject jsonItem = new JSONObject();
					jsonItem.put("type", "Ion");
					jsonItem.put("id", "ngx " + component.getName());
					jsonItem.put("name", component.getLabel());
					jsonItem.put("classname", cn);
					jsonItem.put("description", componentDescription);
					jsonItem.put("shortDescriptionHtml", componentDoc.getShortHtml());
					jsonItem.put("shortDescriptionText", componentDoc.getShortText());
					jsonItem.put("longDescriptionHtml", componentDoc.getLongHtml());
					jsonItem.put("longDescriptionText", componentDoc.getLongText());
					jsonItem.put("propertiesDescriptionHtml", component.getPropertiesDescription());
					jsonItem.put("icon", component.getImagePath());
					jsonItem.put("builtin", component.isBuiltIn());
					jsonItem.put("additional", component.isAdditional());
					jsonCategory.getJSONArray("items").put(jsonItem);
				}
			}
			if (jsonCategory.getJSONArray("items").length() == 0) {
				categories.remove(jsonCategory);
			}
		}

		return categories;
	}

	private String getPropertiesDescription(BeanInfo beanInfo) {
		PropertyDescriptor[] propertyDescriptors = beanInfo.getPropertyDescriptors().clone();
		Arrays.sort(propertyDescriptors, (o1, o2) -> {
			if (o1.isExpert() == o2.isExpert()) {
				return o1.getDisplayName().compareToIgnoreCase(o2.getDisplayName());
			} else if (o1.isExpert()) {
				return 1;
			} else {
				return -1;
			}
		});

		StringBuilder propertiesDescription = new StringBuilder();
		for (PropertyDescriptor dbopd : propertyDescriptors) {
			if (!dbopd.isHidden() && !Boolean.TRUE.equals(dbopd.getValue(MySimpleBeanInfo.DISABLE))
					&& !ExperimentalFeatures.isHiddenProperty(dbopd)) {
				String doc = DocumentationHelper.fullDescription(dbopd.getShortDescription(), true);
				propertiesDescription.append("<li><i>")
						.append(StringEscapeUtils.escapeHtml4(dbopd.getDisplayName()))
						.append("</i>");
				if (StringUtils.isNotBlank(doc)) {
					propertiesDescription.append("<br/>").append(doc);
				}
				propertiesDescription.append("</li>");
			}
		}
		return propertiesDescription.isEmpty() ? "" : "<ul>" + propertiesDescription + "</ul>";
	}

}
