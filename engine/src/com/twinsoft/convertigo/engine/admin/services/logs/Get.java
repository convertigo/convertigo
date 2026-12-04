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

package com.twinsoft.convertigo.engine.admin.services.logs;

import java.util.Date;

import jakarta.servlet.http.HttpServletRequest;

import org.apache.log4j.Appender;
import org.apache.log4j.AppenderSkeleton;
import org.apache.log4j.spi.LoggingEvent;
import org.codehaus.jettison.json.JSONArray;
import org.codehaus.jettison.json.JSONObject;

import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.admin.logmanager.LogServiceHelper;
import com.twinsoft.convertigo.engine.admin.logmanager.LogServiceHelper.LogManagerParameter;
import com.twinsoft.convertigo.engine.admin.logmanager.LogManager;
import com.twinsoft.convertigo.engine.admin.services.JSonService;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition.In;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition.Type;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.admin.util.ServiceUtils;
import com.twinsoft.convertigo.engine.sessions.StatefulSessionAttributes;

@ServiceDefinition(
		name = "Get",
		roles = { Role.WEB_ADMIN, Role.LOGS_CONFIG, Role.LOGS_VIEW },
		parameters = {
				@ServiceParameterDefinition(
						name = "filter",
						description = "a JavaScript condition on the line fields category, time, level, thread and message, where and and or are allowed, for instance level == \"ERROR\""
					),
				@ServiceParameterDefinition(
						name = "nbLines",
						description = "the maximum number of lines to return",
						type = ServiceParameterDefinition.Type.INTEGER
					),
				@ServiceParameterDefinition(
						name = "timeout",
						description = "the time limit of the read, in milliseconds",
						type = ServiceParameterDefinition.Type.INTEGER
					),
				@ServiceParameterDefinition(
						name = "moreResults",
						description = "true to continue the previous read of the session",
						type = ServiceParameterDefinition.Type.BOOLEAN
					),
				@ServiceParameterDefinition(
						name = "startDate",
						description = "the date of the first line",
						type = ServiceParameterDefinition.Type.DATE
					),
				@ServiceParameterDefinition(
						name = "endDate",
						description = "the date of the last line",
						type = ServiceParameterDefinition.Type.DATE
					),
				@ServiceParameterDefinition(
						name = "realtime",
						description = "true to wait for the new lines",
						type = ServiceParameterDefinition.Type.BOOLEAN
					),
				@ServiceParameterDefinition(
						name = "live",
						description = "true to follow the new lines by long polling",
						type = ServiceParameterDefinition.Type.BOOLEAN
					),
				@ServiceParameterDefinition(
						name = "clear",
						description = "with live, true to restart the follow",
						type = ServiceParameterDefinition.Type.BOOLEAN
					),
				@ServiceParameterDefinition(
						name = "Admin-Instance",
						description = "an id of the reader, to keep several reads apart in one session",
						in = ServiceParameterDefinition.In.HEADER
					)
		},
		returnValue = "the log lines and hasMoreResults",
		description = "Reads the engine logs."
	)
public class Get extends JSonService {
	static private final String attr_start = Get.class.getCanonicalName()+".start";
	static private final String attr_appender = Get.class.getCanonicalName()+".appender.";
	static private final long livePollDefaultTimeout = 55000;
	static private final long livePollWaitSlice = 2000;
	static private final long liveLogReadTimeout = 500;

	protected void getServiceResult(HttpServletRequest request, JSONObject response) throws Exception {
		var session = request.getSession();
		var logmanager = LogServiceHelper.getLogManager(request);
		var start = Long.valueOf(System.currentTimeMillis());
		var adminInstance = ServiceUtils.getAdminInstance(request);
		StatefulSessionAttributes.setStatefulAttribute(session, attr_start, start);

		synchronized (logmanager) {
			boolean realtime = false;
			try {
				realtime = Boolean.parseBoolean(request.getParameter("realtime"));
			} catch (Exception e) {}
			
			boolean live = false;
			try {
				live = Boolean.parseBoolean(request.getParameter("live"));
			} catch (Exception e) {}
			
			boolean clear = false;
			try {
				clear = Boolean.parseBoolean(request.getParameter("clear"));
			} catch (Exception e) {}

			if (realtime || live) {
				var timeout = live ? getLiveTimeout(request) : -1;
				if (live) {
					var startingLiveStream = clear || !logmanager.hasStream();
					LogServiceHelper.prepareLogManager(request, logmanager, LogManagerParameter.filter, LogManagerParameter.nbLines);
					if (startingLiveStream) {
						LogServiceHelper.prepareLogManager(request, logmanager, LogManagerParameter.startDate);
						if (clear) {
							logmanager.renewOnNextRead();
						}
					}
					logmanager.setContinue(!clear);
					logmanager.setTimeout(liveLogReadTimeout);
				} else {
					LogServiceHelper.prepareLogManager(request, logmanager, LogManagerParameter.filter, LogManagerParameter.timeout, LogManagerParameter.nbLines);
					logmanager.setContinue(true);
				}

				if (session.getAttribute("isRealtime") == null) {
					// fix #2959 - Removed 10 last minutes added to real time mode
					//logmanager.setDateStart(new Date(System.currentTimeMillis() - 600000));
					if (realtime) {
						logmanager.setDateStart(new Date(System.currentTimeMillis()));
					}
					logmanager.setDateEnd(LogManager.date_last);
					session.setAttribute("isRealtime", true);
				}
				var appenderKey = attr_appender + adminInstance;
				Appender appender = (Appender) StatefulSessionAttributes.getStatefulAttribute(session, appenderKey);
				if (appender == null) {
					appender = new AppenderSkeleton() {

						@Override
						protected void append(LoggingEvent arg0) {
							synchronized (this) {
								this.notifyAll();
							}
						}

						public void close() {
						}

						public boolean requiresLayout() {
							return false;
						}
					};
					StatefulSessionAttributes.setStatefulAttribute(session, appenderKey, appender);
				} else {
					synchronized (appender) {
						appender.notifyAll();
					}
				}
				try {
					Engine.logConvertigo.addAppender(appender);

					boolean interrupted = false;
					JSONArray lines = logmanager.getLines();
					var end = timeout < 0 ? Long.MAX_VALUE : System.currentTimeMillis() + timeout;
					while (lines.length() == 0 && !interrupted
							&& StatefulSessionAttributes.getStatefulAttribute(session, attr_start) == start
							&& System.currentTimeMillis() < end) {
						synchronized (appender) {
							try {
								appender.wait(Math.min(livePollWaitSlice,
										Math.max(1, end - System.currentTimeMillis())));
							} catch (InterruptedException e) {
								interrupted = true;
							}
						}
						lines = logmanager.getLines();
					}
					response.put("lines", lines);
				} finally {
					if (appender != null) {
						Engine.logConvertigo.removeAppender(appender);
					}
				}
			} else {
				LogServiceHelper.prepareLogManager(request, logmanager);
				session.removeAttribute("isRealtime");

				JSONArray lines = logmanager.getLines();
				logmanager.setContinue(true);
				while (lines.length() == 0 && logmanager.hasMoreResults()
						&& StatefulSessionAttributes.getStatefulAttribute(session, attr_start) == start) {
					lines = logmanager.getLines();
				}

				response.put("lines", lines);
				response.put("hasMoreResults", logmanager.hasMoreResults());
			}
		}
	}

	private long getLiveTimeout(HttpServletRequest request) {
		try {
			var timeout = Long.parseLong(request.getParameter(LogManagerParameter.timeout.name()));
			return timeout == 0 ? livePollDefaultTimeout : timeout;
		} catch (Exception e) {
			return livePollDefaultTimeout;
		}
	}
}
