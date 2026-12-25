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

package com.twinsoft.convertigo.engine.sessions;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

public interface SessionStore {
	SessionStoreMeta readMeta(String sessionId);

	String readAttribute(String sessionId, String name);

	Set<String> readAttributeNames(String sessionId);

	void writeDelta(String sessionId, Map<String, String> hset, Set<String> hdel, long ttlMillis);

	/**
	 * Replaces an attribute, null when absent, unless another request changed it since it was read: false then, and
	 * nothing is written. True for a session that is over.
	 */
	default boolean replaceAttribute(String sessionId, String name, String read, String value) {
		if (!Objects.equals(readAttribute(sessionId, name), read)) {
			return false;
		}
		writeDelta(sessionId, value == null ? Map.of() : Map.of(name, value), value == null ? Set.of(name) : Set.of(), 0L);
		return true;
	}

	void delete(String sessionId);

	void shutdown();
}
