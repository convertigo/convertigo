/* Copyright (c) 2001-2026 Convertigo SA.
 * Licensed under the GNU Affero General Public License, version 3 or later.
 */
package com.twinsoft.convertigo.engine.util;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;

import org.apache.commons.lang3.StringUtils;
import org.codehaus.jettison.json.JSONArray;
import org.codehaus.jettison.json.JSONException;
import org.codehaus.jettison.json.JSONObject;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;

public final class RecursionGuard {
	private RecursionGuard() {
	}

	/** Read once at the start of a protected operation. Non-positive values disable the guard. */
	public static long getLimit() {
		return EnginePropertiesManager.getPropertyAsLong(PropertyName.STACK_LIMIT_PROTECTION);
	}

	/** Called when the engine properties are loaded or changed: the next JSON read or written has the current limit. */
	public static synchronized void applyLimitToJettison() {
		JSONObject.setGlobalRecursionDepthLimit(jettisonLimit(getLimit()));
	}

	/** Jettison refuses a JSON that is too deep without naming the engine property. */
	public static boolean isJettisonLimit(Exception e) {
		return e instanceof JSONException && StringUtils.startsWith(e.getMessage(), "JSONTokener has reached recursion depth limit");
	}

	/**
	 * Jettison has its own depth limit, global, for the JSON it reads and writes: none when the guard is disabled.
	 * Jettison counts the top level as 0, and the JSON of an XML document adds the document key on top and the attr
	 * object of the deepest element: the JSON of an XML at the limit must still be written.
	 */
	static int jettisonLimit(long limit) {
		return limit <= 0 || limit >= Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) limit + 1;
	}

	public static String limitMessage(String operation, long limit) {
		return operation + " exceeds the maximum depth of " + limit + " (Stack limit protection, engine property "
				+ PropertyName.STACK_LIMIT_PROTECTION.getKey() + ")";
	}

	public static void checkDepth(String operation, long limit, int depth) {
		if (limit > 0 && depth > limit) {
			throw new IllegalArgumentException(limitMessage(operation, limit));
		}
	}

	public static void checkDomDepth(Node root, String operation) {
		long limit = getLimit();
		if (exceedsDomDepth(root, limit)) {
			throw new IllegalArgumentException(limitMessage(operation, limit));
		}
	}

	/** Check without recursion or Xerces' shared child-node list cache. */
	static boolean exceedsDomDepth(Node root, long limit) {
		if (limit <= 0 || root == null) {
			return false;
		}
		Node node = root;
		int depth = root.getNodeType() == Node.DOCUMENT_NODE ? 0 : 1;
		while (true) {
			Node child = node.getFirstChild();
			// Leaf text, comments and processing instructions add no nesting.
			if (depth > limit && (node instanceof Element || child != null)) {
				return true;
			}
			if (child != null) {
				node = child;
				depth++;
			} else {
				while (node != root && node.getNextSibling() == null) {
					node = node.getParentNode();
					depth--;
				}
				if (node == root) {
					return false;
				}
				node = node.getNextSibling();
			}
		}
	}

	/** Count nested JSON containers using one cursor per ancestor. */
	static boolean exceedsJsonDepth(Object root, long limit) {
		if (limit <= 0) {
			return false;
		}
		Iterator<?> children = jsonChildren(root);
		if (children == null) {
			return false;
		}
		Deque<Iterator<?>> path = new ArrayDeque<>();
		path.push(children);
		while (!path.isEmpty()) {
			Iterator<?> current = path.peek();
			if (!current.hasNext()) {
				path.pop();
				continue;
			}
			children = jsonChildren(current.next());
			if (children != null) {
				if (path.size() >= limit) {
					return true;
				}
				path.push(children);
			}
		}
		return false;
	}

	private static Iterator<?> jsonChildren(Object value) {
		if (value instanceof JSONObject object) {
			return object.toMap().values().iterator();
		}
		if (value instanceof JSONArray array) {
			return array.stream().iterator();
		}
		return null;
	}
}
