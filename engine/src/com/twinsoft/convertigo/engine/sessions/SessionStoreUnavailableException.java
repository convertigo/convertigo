/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation; either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY
 * or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public
 * License for more details: <http://www.gnu.org/licenses/>.
 */

package com.twinsoft.convertigo.engine.sessions;

import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.servlets.SessionCookieResponseWrapper;

import jakarta.servlet.http.HttpServletResponse;

/**
 * Raised when a request needs its HTTP session or a stored context and the Redis session store does not answer: neither
 * is taken as absent.
 */
public class SessionStoreUnavailableException extends RuntimeException {
	private static final long serialVersionUID = 1L;

	public SessionStoreUnavailableException(String message) {
		super(message);
	}

	public SessionStoreUnavailableException(String message, Throwable cause) {
		super(message, cause);
	}

	/** Any other failure (a command refused, a value that cannot be read) is left to the caller: Redis answers. */
	static void throwIfRedisDoesNotAnswer(String message, Throwable cause) {
		if (RedisHealth.isNotAnswering(cause)) {
			throw new SessionStoreUnavailableException(message, cause);
		}
	}

	/**
	 * Answers 503 with Retry-After when the throwable comes from an unavailable session store and the response
	 * is not committed yet. The request leaves its session and the session cookie of the client as they were.
	 *
	 * @return true if the response was written
	 */
	public static boolean respond(HttpServletResponse response, Throwable t) {
		if (response == null || !isCause(t) || response.isCommitted()) {
			return false;
		}
		try {
			ConvertigoHttpSessionManager.getInstance().discardBuffers();
			SessionCookieResponseWrapper.discard(response);
			response.reset();
			response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
			response.setHeader("Retry-After", "10");
			response.setContentType("text/plain;charset=UTF-8");
			response.getWriter().write("Session store unavailable, retry later");
			Engine.logRedis.warn("(SessionStoreUnavailableException) Request answered with 503: " + RedisHealth.describe(t));
			return true;
		} catch (Exception e) {
			return false;
		}
	}

	/** True if the throwable or one of its causes is a SessionStoreUnavailableException. */
	public static boolean isCause(Throwable t) {
		for (int depth = 0; t != null && depth < 20; depth++, t = t.getCause() == t ? null : t.getCause()) {
			if (t instanceof SessionStoreUnavailableException) {
				return true;
			}
		}
		return false;
	}
}
