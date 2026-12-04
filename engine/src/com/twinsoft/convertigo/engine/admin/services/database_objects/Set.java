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

package com.twinsoft.convertigo.engine.admin.services.database_objects;

import java.beans.BeanInfo;
import java.beans.PropertyDescriptor;
import java.lang.reflect.Method;

import jakarta.servlet.http.HttpServletRequest;
import javax.xml.transform.TransformerException;

import org.apache.commons.lang3.ClassUtils;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import com.twinsoft.convertigo.beans.core.DatabaseObject;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.admin.services.ServiceException;
import com.twinsoft.convertigo.engine.admin.services.XmlService;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition.In;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition.Type;
import com.twinsoft.convertigo.engine.util.CachedIntrospector;
import com.twinsoft.convertigo.engine.util.EnumUtils;
import com.twinsoft.convertigo.engine.util.TwsCachedXPathAPI;
import com.twinsoft.convertigo.engine.util.XMLUtils;

@ServiceDefinition(
		name = "Set",
		roles = { Role.WEB_ADMIN, Role.PROJECT_DBO_CONFIG },
		parameters = {
				@ServiceParameterDefinition(
						name = "object",
						description = "the object, with its qname attribute and the properties to set",
						type = ServiceParameterDefinition.Type.XML,
						in = ServiceParameterDefinition.In.BODY,
						required = true
					)
		},
		returnValue = "the save status",
		description = "Sets properties of a project object."
	)
public class Set extends XmlService {
	private TwsCachedXPathAPI xpath;
	private Node postElt;
	
	private String getPropertyValue(DatabaseObject object, String propertyName)
			throws TransformerException {
		Node nodetmp = xpath.selectSingleNode(postElt, "./property[@name=\"" + propertyName
				+ "\"]/*[1]");
				
		if (nodetmp == null)
			throw new IllegalArgumentException("Property '" + propertyName
					+ "' not found for object '" + object.getQName() + "'");
		
		Node nodeValue = xpath.selectSingleNode(nodetmp, "./@value");
		if (nodeValue == null)
			throw new IllegalArgumentException("Property '" + propertyName
					+ "' not found for object '" + object.getQName() + "'");

		return nodeValue.getNodeValue();
	}

	protected void getServiceResult(HttpServletRequest request, Document document) throws Exception {
		Element root = document.getDocumentElement();
		Document post = null;
		Element response = document.createElement("response");
		
		try {
			
			
			xpath = new TwsCachedXPathAPI();
			post = XMLUtils.parseDOM(request.getInputStream());
			postElt = document.importNode(post.getFirstChild(), true);

			String objectQName = xpath.selectSingleNode(postElt, "./@qname").getNodeValue();
			DatabaseObject object = Engine.theApp.databaseObjectsManager.getDatabaseObjectByQName(objectQName);

//			String comment = getPropertyValue(object, "comment").toString();
//			object.setComment(comment);

			if (object instanceof Project) {
				Project project = (Project) object;
				
				String objectNewName = object.compileProperty("name", getPropertyValue(object, "name")).toString();
				
				Engine.theApp.databaseObjectsManager.renameProject(project, objectNewName);
			}

			BeanInfo bi = CachedIntrospector.getBeanInfo(object.getClass());

			PropertyDescriptor[] propertyDescriptors = bi.getPropertyDescriptors();

			for (PropertyDescriptor propertyDescriptor : propertyDescriptors) {
				String propertyName = propertyDescriptor.getName();
				
				Method setter = propertyDescriptor.getWriteMethod();
				

				Class<?> propertyTypeClass = propertyDescriptor.getReadMethod().getReturnType();
				if (propertyTypeClass.isPrimitive()) {
					propertyTypeClass = ClassUtils.primitiveToWrapper(propertyTypeClass);
				}
				
				try {
					String submittedValue = getPropertyValue(object, propertyName);
					if (object.isCipheredProperty(propertyName)) {
						Object initialValue = propertyDescriptor.getReadMethod().invoke(object);
						if (object.matchesCipheredPropertyValue(propertyName, submittedValue, initialValue)) {
							continue;
						}
						object.hasChanged = true;
					}
					String propertyValue = object.compileProperty(propertyName, submittedValue).toString();
					Object oPropertyValue = createObject(propertyTypeClass, propertyValue);

					if (oPropertyValue != null) {
						Object args[] = { oPropertyValue };
						setter.invoke(object, args);
					}
					
				} catch(IllegalArgumentException e){}
			}
			
			// the other instances of a shared workspace reload it (DatabaseObjectsManager.exportProject)
			Engine.theApp.databaseObjectsManager.exportProject(object.getProject());
			response.setAttribute("state", "success");
			response.setAttribute("message", "Project have been successfully updated!");
		} catch(Exception e){
			Engine.logAdmin.error("Error during saving the properties!\n"+e.getMessage());
			response.setAttribute("state", "error");
			response.setAttribute("message", "Error during saving the properties!");
			Element stackTrace = document.createElement("stackTrace");
			stackTrace.setTextContent(e.getMessage());
			root.appendChild(stackTrace);
		} finally {
			xpath.resetCache();
		}

		root.appendChild(response);
	}
	
	public static Object createObject(Class<?> propertyClass, String value) throws ServiceException {
		Object oPropertyValue = null;

		if (Number.class.isAssignableFrom(propertyClass) ||
				Boolean.class.isAssignableFrom(propertyClass) ||
				String.class.isAssignableFrom(propertyClass)) {
			try {
				oPropertyValue = propertyClass.getConstructor(String.class).newInstance(value);	
			} catch (Exception e) {
				throw new ServiceException("Error when create the object:\n"+e.getMessage());
			}
		} else if (Enum.class.isAssignableFrom(propertyClass)) {
			oPropertyValue = EnumUtils.valueOf(propertyClass, value);
		} else if (Object.class.equals(propertyClass)) {
			oPropertyValue = value;
		}
		
		return oPropertyValue;
	}
}
