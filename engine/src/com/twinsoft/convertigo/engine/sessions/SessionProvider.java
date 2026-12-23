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

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

public interface SessionProvider {
	HttpSession getSession(HttpServletRequest request, boolean create);

	/**
	 * Optional hook for providers that buffer session writes. Default is no-op.
	 */
	default void flushBuffers() {
		// no-op
	}

	/**
	 * Optional hook for providers that buffer session writes: writes now what the session of this request changed so
	 * far, the request going on. Default is no-op.
	 */
	default void flushRequestSession(HttpServletRequest request) {
		// no-op
	}

	/**
	 * Optional hook for providers that buffer session writes: forgets those of the current request. Default is no-op.
	 */
	default void discardBuffers() {
		// no-op
	}

	/**
	 * Optional hook to terminate a session by id (admin tools).
	 */
	default boolean terminateSession(String sessionId) {
		return false;
	}

	/**
	 * Optional hook to terminate all sessions (admin tools).
	 */
	default int terminateAllSessions() {
		return 0;
	}

	default int purgeAllSessions(String sessionIdToKeep) {
		return 0;
	}

	/**
	 * Optional hook for the periodic upkeep of the store, called by the vulture of the engine. Default is no-op.
	 */
	default void maintain() {
		// no-op
	}

	default int estimateCountedSessions() {
		return 0;
	}

	default int countCountedSessions() {
		return 0;
	}

	default Set<String> readCountedSessionIds() {
		return Set.of();
	}

	default boolean upsertCountedSessionBillingSnapshot(HttpSession session) {
		return false;
	}

	default void syncCountedSessionBillingAuthenticatedUser(HttpSession session) {
		// no-op
	}
}
