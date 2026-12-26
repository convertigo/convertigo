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

package com.twinsoft.convertigo.engine.servlets;

import java.io.File;
import java.io.IOException;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.enums.HeaderName;
import com.twinsoft.convertigo.engine.enums.Parameter;
import com.twinsoft.convertigo.engine.enums.RequestAttribute;
import com.twinsoft.convertigo.engine.sessions.InstancePins;
import com.twinsoft.convertigo.engine.sessions.RedisInstanceDiscovery;
import com.twinsoft.convertigo.engine.sessions.SessionStoreUnavailableException;
import com.twinsoft.convertigo.engine.util.HttpUtils;

/**
 * For clustered usage (Redis session store), sends the requests of a session to the instance its pin names
 * ({@link InstancePins}), without relying on load balancer stickiness: a project pins the session when its requests
 * need a state that only one instance has (a running process, a value that does not serialize).
 * <p>
 * Only the projects of the pin are concerned, read from the path of the request (never from its parameters, which
 * would consume its body). The client never chooses the instance: only a pin written by the engine counts. The
 * forward is the one of the administration ({@link AdminInstanceForwardFilter#forward}): body streamed, no HTTP
 * proxy, loops stopped by {@code X-C8O-Forwarded-By}, the session read by the target from Redis with its cookie.
 * <p>
 * A pinned instance gone from the discovery (stopped, crashed, more than 30 s without heartbeat) answers HTTP 502
 * with {@code X-C8O-Instance-Unreachable}, unless the pin says {@code onLost: release}: the pin is then dropped, the
 * request is served where it landed, the response says {@code X-C8O-Instance-Released} and the request carries the
 * gone instance in its attribute {@link #ATTRIBUTE_INSTANCE_RELEASED}.
 */
public class ProjectInstanceForwardFilter implements Filter {
	static final String HEADER_INSTANCE_RELEASED = "X-C8O-Instance-Released";
	static final String HEADER_INSTANCE_PIN = "X-C8O-Instance-Pin";
	/** Request attribute of a request released here: the instance of its pin, gone (for the project to tell it). */
	public static final String ATTRIBUTE_INSTANCE_RELEASED = "convertigo.instance.released";

	/** The instances of the cluster, as the Redis discovery knows them (replaced by the tests). */
	interface Discovery {
		/** This instance, its URL refreshed from the request. */
		String localInstance(HttpServletRequest request);

		/** The base URL of an instance, null when it is gone. */
		String baseUrl(String instance);
	}

	static volatile Discovery discovery = new Discovery() {
		@Override
		public String localInstance(HttpServletRequest request) {
			RedisInstanceDiscovery.updateFromRequest(request);
			return RedisInstanceDiscovery.getLocalInstanceId();
		}

		@Override
		public String baseUrl(String instance) {
			return RedisInstanceDiscovery.resolveBaseUrl(instance);
		}
	};

	@Override
	public void init(FilterConfig filterConfig) throws ServletException {
		// no-op
	}

	@Override
	public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain) throws IOException, ServletException {
		if (!(req instanceof HttpServletRequest request) || !(res instanceof HttpServletResponse response)
				|| !InstancePins.isAvailable()) {
			chain.doFilter(req, res);
			return;
		}
		var project = projectOf(request);
		if (project == null || isStaticPath(request)) {
			chain.doFilter(request, response);
			return;
		}
		var cluster = discovery;
		HttpSession session;
		String localInstance = null;
		InstancePins.Pin pin = null;
		try {
			session = request.getSession(false);
			if (session != null) {
				localInstance = cluster.localInstance(request);
				// only read from the URL: the body of the request is left to the instance that serves it
				pin = InstancePins.elsewhere(session, project, localInstance,
						AdminInstanceForwardFilter.queryParam(request.getQueryString(), Parameter.Context.getName()));
			}
		} catch (SessionStoreUnavailableException e) {
			// the pins are unknown: a file is served here, but another instance may have to run anything else
			if (!isExistingFile(request)) {
				throw e;
			}
			session = null;
		}
		if (session == null || pin == null || localInstance == null || localInstance.isBlank()) {
			chain.doFilter(request, response);
			return;
		}

		var forwardedBy = trimToNull(request.getHeader(AdminInstanceForwardFilter.HEADER_FORWARDED_BY));
		if (forwardedBy != null && AdminInstanceForwardFilter.containsForwardedId(forwardedBy, localInstance)) {
			chain.doFilter(request, response);
			return;
		}

		var baseUrl = cluster.baseUrl(pin.instance);
		if (baseUrl == null || baseUrl.isBlank()) {
			if (pin.releasesWhenLost()) {
				release(request, response, chain, session, pin, localInstance, "is gone");
				return;
			}
			AdminInstanceForwardFilter.respondUnreachable(response, pin.instance, localInstance, baseUrl,
					new IOException("Pinned instance is not registered in Redis (discovery entry expired or unavailable)"),
					HEADER_INSTANCE_PIN, pin.name);
			applyCorsHeaders(request, response);
			return;
		}

		var targetUrl = AdminInstanceForwardFilter.buildTargetUrl(baseUrl, request);
		if (targetUrl == null) {
			AdminInstanceForwardFilter.respondUnreachable(response, pin.instance, localInstance, baseUrl,
					new IOException("Pinned instance has an invalid URL"));
			applyCorsHeaders(request, response);
			return;
		}
		response.setHeader(HEADER_INSTANCE_PIN, pin.name);
		applyCorsHeaders(request, response);
		// a stopped instance stays registered until its discovery entry expires (30 s): a release pin does not wait for it
		if (!AdminInstanceForwardFilter.forward(request, response, targetUrl, baseUrl, pin.instance, pin.instance, localInstance, forwardedBy, -1,
				pin.releasesWhenLost(), true)) {
			release(request, response, chain, session, pin, localInstance, "does not accept connections");
		} else if (!response.containsHeader(HeaderName.AccessControlAllowOrigin.value())) {
			// an error answered here has reset the response
			applyCorsHeaders(request, response);
		}
	}

	/**
	 * The CORS headers of a request that is not served here: HttpURLConnection never sends its Origin, the instance that
	 * answers does not know that they are needed.
	 */
	private static void applyCorsHeaders(HttpServletRequest request, HttpServletResponse response) {
		RequestAttribute.corsOrigin.remove(request);
		HttpUtils.applyCorsHeaders(request, response);
	}

	private static void release(HttpServletRequest request, HttpServletResponse response, FilterChain chain, HttpSession session,
			InstancePins.Pin pin, String localInstance, String why) throws IOException, ServletException {
		InstancePins.release(session, pin.name);
		Engine.logEngine.info("(ProjectInstanceForwardFilter) Instance " + pin.instance + " of the pin '" + pin.name
				+ "' " + why + ": pin released, request served by " + localInstance);
		response.setHeader(HEADER_INSTANCE_RELEASED, pin.instance);
		request.setAttribute(ATTRIBUTE_INSTANCE_RELEASED, pin.instance);
		// the failed forward has reset the response: the CORS headers are set again
		RequestAttribute.corsOrigin.remove(request);
		chain.doFilter(request, response);
	}

	@Override
	public void destroy() {
		// no-op
	}

	/** The project of /projects/&lt;name&gt;/… or /system/projects/&lt;name&gt;/…, from the path only. */
	static String projectOf(HttpServletRequest request) {
		var path = pathOf(request);
		if (path == null) {
			return null;
		}
		String rest;
		if (path.startsWith("/projects/")) {
			rest = path.substring("/projects/".length());
		} else if (path.startsWith("/system/projects/")) {
			rest = path.substring("/system/projects/".length());
		} else {
			return null;
		}
		var end = rest.indexOf('/');
		var name = end >= 0 ? rest.substring(0, end) : rest;
		return name.isEmpty() || name.startsWith(".") ? null : name;
	}

	/** The files of a project's applications (DisplayObjects) are the same on every instance: never forwarded. */
	static boolean isStaticPath(HttpServletRequest request) {
		var path = pathOf(request);
		return path != null && path.contains("/DisplayObjects/");
	}

	/** What ProjectsDataFilter serves by itself, without running anything. */
	private static boolean isExistingFile(HttpServletRequest request) {
		var path = request.getServletPath() + (request.getPathInfo() != null ? request.getPathInfo() : "");
		return new File(path.startsWith("/system/") ? Engine.WEBAPP_PATH + path
				: Engine.resolveProjectPath(Engine.PROJECTS_PATH + path.substring("/projects".length()))).exists();
	}

	private static String pathOf(HttpServletRequest request) {
		var uri = request.getRequestURI();
		if (uri == null) {
			return null;
		}
		var context = request.getContextPath();
		return context != null && !context.isEmpty() && uri.startsWith(context) ? uri.substring(context.length()) : uri;
	}

	private static String trimToNull(String s) {
		if (s == null) {
			return null;
		}
		s = s.trim();
		return s.isEmpty() ? null : s;
	}
}
