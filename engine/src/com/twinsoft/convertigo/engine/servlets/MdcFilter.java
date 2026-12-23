/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.engine.servlets;

import java.io.IOException;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.apache.log4j.MDC;
import org.apache.tomcat.util.http.InvalidParameterException;

import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.enums.HeaderName;
import com.twinsoft.convertigo.engine.util.Log4jHelper;

/** Owns the MDC for the whole HTTP dispatch, including the other filters. */
public class MdcFilter implements Filter {
	@Override
	public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
			throws IOException, ServletException {
		if (request != null && request.getDispatcherType() == DispatcherType.FORWARD) {
			// the MDC belongs to the request, but Tomcat logs an exception that leaves a forward, with its message
			try {
				chain.doFilter(request, response);
			} catch (InvalidParameterException e) {
				refuse(request, response, e);
			}
			return;
		}
		Log4jHelper.mdcClear();
		try {
			// Set request flags before aliases can forward past ProjectsDataFilter.
			if (request instanceof HttpServletRequest httpRequest) {
				String query = httpRequest.getQueryString();
				if (HeaderName.XConvertigoNoLog.has(httpRequest)
						|| (query != null && query.matches("(.*&)?__nolog=true(&.*)?"))
						|| httpRequest.getRequestURI().contains("/system/projects/")) {
					MDC.put("nolog", true);
				}
			}
			chain.doFilter(request, response);
		} catch (InvalidParameterException e) {
			refuse(request, response, e);
		} finally {
			Log4jHelper.mdcClear();
		}
	}

	/** Answers the status of the exception, as Tomcat does, but keeps its message out of the logs: it has the value of the parameter. */
	private static void refuse(ServletRequest request, ServletResponse response, InvalidParameterException e) throws IOException {
		// without this line, the logs of the engine know nothing of the request
		if (Engine.logEngine != null && request instanceof HttpServletRequest httpRequest) {
			Engine.logEngine.warn("(MdcFilter) Request refused with the status " + e.getErrorCode() + ": "
					+ httpRequest.getMethod() + " " + getAddress(httpRequest) + ", " + getCause(e));
		}
		if (!(response instanceof HttpServletResponse httpResponse) || httpResponse.isCommitted()) {
			throw e;
		}
		httpResponse.sendError(e.getErrorCode());
	}

	/** Without the path parameters, which can have the id of the session. Not decoded, to stay on one line. */
	private static String getAddress(HttpServletRequest request) {
		var forwarded = request.getAttribute(RequestDispatcher.FORWARD_REQUEST_URI);
		return (forwarded != null ? forwarded.toString() : request.getRequestURI()).replaceAll(";[^/]*", "");
	}

	/** Not the message of the exception: it has the value of the parameter. */
	private static String getCause(InvalidParameterException e) {
		if (e.getErrorCode() == HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE) {
			return "the posted parameters exceed the maxPostSize of the connector";
		}
		if (e.getCause() != null) {
			return "a parameter cannot be decoded, or the body cannot be read (" + e.getCause().getClass().getSimpleName() + ")";
		}
		return "a parameter has no name, or there are more parameters than the maxParameterCount of the connector";
	}
}
