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

import java.util.Set;

import com.twinsoft.convertigo.engine.enums.SessionAttribute;
import com.twinsoft.convertigo.engine.enums.SessionAttribute.KeepMode;

final class SessionAttributeFilter {
	private static final Set<String> TECHNICAL_PREFIXES = Set.of("session:");
	private static final boolean ENABLE_ON_DEMAND = Boolean
			.parseBoolean(System.getProperty("convertigo.engine.session.keep.on_demand", "false"));

	private SessionAttributeFilter() {
	}

	static Object sanitizeValue(RedisHttpSession session, String name, Object value) {
		if (name == null || value == null) {
			return null;
		}
		if (isTechnicalAttribute(name)) {
			return null;
		}
		if (!shouldKeep(name)) {
			return null;
		}
		return value;
	}

	/**
	 * True for an attribute that {@link #sanitizeValue} never lets go to the store, whatever its value: it is neither read
	 * from nor deleted in the store.
	 */
	static boolean isNeverStored(String name) {
		return name != null && (isTechnicalAttribute(name) || !shouldKeep(name));
	}

	static boolean isTechnicalAttribute(String name) {
		if (name == null) {
			return false;
		}
		for (String prefix : TECHNICAL_PREFIXES) {
			if (name.startsWith(prefix)) {
				return true;
			}
		}
		return false;
	}

	private static boolean shouldKeep(String name) {
		var attr = SessionAttribute.fromValue(name);
		if (attr == null) {
			return true;
		}
		KeepMode mode = attr.keepMode();
		return mode == null || mode.shouldKeep(ENABLE_ON_DEMAND);
	}
}
