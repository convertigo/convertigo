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

package com.twinsoft.convertigo.engine.admin.services.studio.dbo;

import java.io.StringReader;

import jakarta.servlet.http.HttpServletRequest;

import org.codehaus.jettison.json.JSONArray;
import org.codehaus.jettison.json.JSONObject;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import com.twinsoft.convertigo.beans.core.DatabaseObject;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.flow.FlowVirtualObject;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.admin.services.JSonService;
import com.twinsoft.convertigo.engine.admin.services.ServiceException;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition.Type;
import com.twinsoft.convertigo.engine.admin.services.studio.ngxbuilder.BuilderUtils;
import com.twinsoft.convertigo.engine.util.XMLUtils;
import com.twinsoft.convertigo.engine.flow.FlowStudioSupport;

@ServiceDefinition(
		name = "Paste",
		roles = { Role.WEB_ADMIN, Role.PROJECT_DBO_CONFIG },
		parameters = {
				@ServiceParameterDefinition(
						name = "target",
						description = "the id of the target object in the tree",
						required = true
					),
				@ServiceParameterDefinition(
						name = "xml",
						description = "the XML of the objects to paste",
						type = Type.XML,
						required = true
					),
				@ServiceParameterDefinition(
						name = "position",
						description = "where to paste relative to the target, inside by default",
						values = { "inside", "auto", "after" }
					)
		},
		returnValue = "the result of the paste with the ids of the new objects",
		description = "Pastes XML database objects into a target object."
	)
public class Paste extends JSonService {

	@Override
	protected void getServiceResult(HttpServletRequest request, JSONObject response) throws Exception {

		// target: the id of the target bean in tree
		var target = request.getParameter("target");
		if (target == null) {
			throw new ServiceException("missing target parameter");
		}

		// xml : the xml data to be pasted
		var xml = request.getParameter("xml");
		if (xml == null) {
			throw new ServiceException("missing xml parameter");
		}

		// where the objects go: inside the target, as its siblings, or auto, inside the target when it accepts
		// them and else as its siblings, as the Eclipse Studio pastes an object on one of the same type
		var position = request.getParameter("position") == null ? "inside" : request.getParameter("position");
		pasteInto(resolveTarget(target), xml, response, position);
	}

	/**
	 * @return the object that receives a pasted object, the target or its parent
	 */
	private static DatabaseObject receiver(DatabaseObject targetDbo, Node node, DatabaseObject pasted, String position)
			throws Exception {
		var parent = targetDbo.getParent();
		if (parent == null || targetDbo instanceof com.twinsoft.convertigo.beans.core.Project) {
			return targetDbo;
		}
		if ("sibling".equals(position)) {
			return parent;
		}
		if ("auto".equals(position)) {
			var object = pasted != null ? pasted : DboUtils.read(node);
			if (object instanceof DatabaseObject dbo && !DboFactory.acceptDboAsSuch(targetDbo, dbo)
					&& DboFactory.acceptDboAsSuch(parent, dbo)) {
				return parent;
			}
		}
		return targetDbo;
	}

	protected DatabaseObject resolveTarget(String id) throws Exception {
		return DboUtils.findDbo(id);
	}

	protected JSONObject pasteVirtual(DatabaseObject target, String clipboard, String position) throws Exception {
		return FlowStudioSupport.pasteVirtualClipboard(target, clipboard, position);
	}

	void pasteInto(DatabaseObject targetDbo, String xml, JSONObject response) throws Exception {
		pasteInto(targetDbo, xml, response, "inside");
	}

	void pasteInto(DatabaseObject targetDbo, String xml, JSONObject response, String position) throws Exception {
		JSONArray ids = new JSONArray();
		JSONArray results = new JSONArray();
		JSONArray errors = new JSONArray();
		if (targetDbo != null) {
			Document document;
			if (FlowStudioSupport.isVirtualClipboard(xml.strip())) {
				// a Flow object copied by the Eclipse Studio
				document = XMLUtils.getDefaultDocumentBuilder().newDocument();
				var root = document.createElement("convertigo");
				root.setAttribute("clipboard", "copy");
				root.appendChild(document.createElement("flow-virtual-clipboard")).setTextContent(xml.strip());
				document.appendChild(root);
			} else {
				document = XMLUtils.getDefaultDocumentBuilder().parse(new InputSource(new StringReader(xml.strip())));
			}
			Element root = document.getDocumentElement();
			// objects copied by the Eclipse Studio are in a convertigo-clipboard element
			String kind = "convertigo-clipboard".equals(root.getNodeName()) ? "copy" : root.getAttribute("clipboard");
			NodeList nodeList = root.getChildNodes();
			int len = nodeList.getLength();
			Object object;
			Node node;
			var added = new java.util.ArrayList<DatabaseObject>();
			// an object of a Flow that moves changes the ids of the next ones
			if ("cut".equals(kind) && root.getElementsByTagName("*").getLength() > 1) {
				for (int i = 0; i < len; i++) {
					if (nodeList.item(i) instanceof Element element
							&& DboUtils.findDbo(element.getAttribute("id")) instanceof FlowVirtualObject) {
						throw new ServiceException("The objects of a Flow are cut one at a time. Nothing was moved.");
					}
				}
			}
			try (var tagPaste = "copy".equals(kind) ? com.twinsoft.convertigo.engine.tags.TagManager.get().beginPaste() : null) {
				for (int i = 0; i < len; i++) {
					node = (Node) nodeList.item(i);
					if (node.getNodeType() != Node.TEXT_NODE) {
						// case copied tree items
						if ("copy".equals(kind)) {
							if (node instanceof Element element &&
									"com.twinsoft.convertigo.beans.flow.FlowVirtualObject".equals(element.getAttribute("classname"))) {
								throw new ServiceException("Outdated Flow clipboard. Copy the object again.");
							}
							if ("flow-virtual-clipboard".equals(node.getNodeName())) {
								var clipboard = node.getTextContent();
								if (!FlowStudioSupport.isVirtualClipboard(clipboard)) {
									throw new ServiceException("Invalid Flow clipboard. Copy the object again.");
								}
								var result = pasteVirtual(targetDbo, clipboard, position);
								results.put(result);
								if (result.optBoolean("done", false)) {
									DboUtils.copyResult(result, response);
									ids.put(result.getString("id"));
									// next to an object, the next one follows the one just pasted
									if (!"inside".equals(position) && (FlowStudioSupport.positions(targetDbo).length() > 0
											|| targetDbo instanceof FlowVirtualObject target && FlowStudioSupport.isSourceBackedTarget(target))
											&& DboUtils.findDbo(result.getString("id")) instanceof FlowVirtualObject pasted) {
										targetDbo = pasted;
										position = "after";
									}
								} else {
									errors.put(result.opt("error"));
								}
								continue;
							}
							var receiver = receiver(targetDbo, node, null, position);
							response.put("target", receiver.getFullQName());
							object = DboUtils.xmlPaste(node, receiver, true);
							if (object != null && object instanceof DatabaseObject) {
								DatabaseObject dbo = (DatabaseObject)object;
								if (dbo instanceof Project) {
									//TODO
								} else {
									ids.put(dbo.getQName(true));
								
									// notify for app generation
									added.add(dbo);
								}
							}
						}
						// case cut tree items
						else if ("cut".equals(kind)) {
							if (node.getNodeType() == Node.ELEMENT_NODE) {
								Element el = (Element)node;
								String id = el.getAttribute("id");
								DatabaseObject dbo = DboUtils.findDbo(id);
								if (dbo instanceof FlowVirtualObject flowObject) {
									var result = FlowStudioSupport.pasteCut(flowObject, targetDbo, position);
									results.put(result);
									if (result.optBoolean("done", false)) {
										DboUtils.copyResult(result, response);
										ids.put(result.getString("id"));
									}
									// also when it is pasted in another Flow and still in its own one
									if (!result.isNull("error") || !result.optBoolean("done", false)) {
										errors.put(result.opt("error"));
									}
									continue;
								}
								var receiver = dbo == null ? targetDbo : receiver(targetDbo, node, dbo, position);
								response.put("target", receiver.getFullQName());
								if (dbo != null && !dbo.equals(receiver)) {
									if (dbo instanceof Project) {
									
									} else {
										DatabaseObject previousParent = dbo.getParent();
										// a default connector or transaction is not the default one of another parent
										boolean wasDefault = previousParent != receiver && DboUtils.dropDefault(dbo);
										try {
											dbo.delete();
											receiver.add(dbo);
										
											// the id it takes under its new parent, which renames it when its name is taken
											ids.put(dbo.getFullQName());
										
											// notify for app generation
											BuilderUtils.dboMoved(previousParent, receiver, dbo);
										} catch (Exception e) {
											if (dbo.getParent() == null && previousParent != null) {
												DboUtils.restoreDefault(dbo, wasDefault);
												previousParent.add(dbo);
											}
											errors.put(e.getMessage());
										}
									}
								}
							}
						}
					}
				}
				if (tagPaste != null) tagPaste.commit();
				for (DatabaseObject dbo : added) BuilderUtils.dboAdded(dbo);
			}
		}
		boolean done = ids.length() > 0 && errors.length() == 0;
		response.put("done", done);
		response.put("ids", ids);
		if (results.length() > 0) response.put("results", results);
		if (errors.length() > 0) {
			response.put("error", errors.toString());
			response.put("partial", ids.length() > 0);
		}
	}
}
