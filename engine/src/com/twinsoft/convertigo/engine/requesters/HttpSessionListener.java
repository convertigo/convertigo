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

package com.twinsoft.convertigo.engine.requesters;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpSessionBindingEvent;
import jakarta.servlet.http.HttpSessionBindingListener;

import org.apache.commons.io.FileUtils;
import org.apache.commons.lang3.StringUtils;
import org.codehaus.jettison.json.JSONObject;

import com.twinsoft.api.Session;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.enums.HeaderName;
import com.twinsoft.convertigo.engine.enums.Parameter;
import com.twinsoft.convertigo.engine.enums.SessionAttribute;
import com.twinsoft.convertigo.engine.servlets.DelegateServlet;
import com.twinsoft.convertigo.engine.util.GenericUtils;
import com.twinsoft.convertigo.engine.util.HttpUtils;
import com.twinsoft.convertigo.engine.util.LockRegistry;
import com.twinsoft.convertigo.engine.sessions.ConvertigoHttpSessionManager;
import com.twinsoft.convertigo.engine.sessions.RequestScopedHttpSession;
import com.twinsoft.tas.KeyManager;
import com.twinsoft.tas.TASException;

/**
 * This class is a workaround class, allowing to detect HTTP session
 * start and end, because of lack of specification from the Servlet
 * 2.2 API.
 */
public class HttpSessionListener implements HttpSessionBindingListener {
	private static final Map<String, HttpSession> httpSessions = new ConcurrentHashMap<>();
	private static final Set<String> devices = Collections.synchronizedSet(new HashSet<>());

	String httpSessionID;
	String clientIP;
	String userAgent;
	String uuid;
	String authenticatedUser = "";
	long creationTime;
	
	public void valueBound(HttpSessionBindingEvent event) {
		try {
			Engine.logEngine.debug("HTTP session starting...");
			HttpSession httpSession = event.getSession();
			
			httpSessionID = httpSession.getId();
			creationTime = httpSession.getCreationTime();
			clientIP = SessionAttribute.clientIP.get(httpSession, "");
			userAgent = SessionAttribute.userAgent.get(httpSession, "");
			uuid = SessionAttribute.deviceUUID.get(httpSession, "");
			
			httpSessions.put(httpSessionID, httpSession);
			Engine.theApp.billingManager.insertBilling(this, "start");
			
			Engine.logEngine.debug("HTTP session started [" + httpSessionID + "]");
			if (Engine.isEngineMode() && !isLauncherStudio() && !devices.contains(httpSessionID)) {
				int maxCV = KeyManager.getMaxCV(Session.EmulIDSE);
				int currentCV = countSessions();
				TASException exception = checkSessionLicense(currentCV, maxCV);
				if (exception != null) {
					SessionAttribute.exception.set(event.getSession(), exception);
					HttpUtils.terminateSession(event.getSession());
				}
			}
		} catch(Exception e) {
			Engine.logEngine.error("Exception during binding HTTP session listener", e);
		}
	}

	@Override
	public void valueUnbound(HttpSessionBindingEvent event) {
		com.twinsoft.convertigo.engine.debug.JavascriptDebugger.stop(event.getSession().getId());
		try {
			Engine.logContext.debug("HTTP session stopping...");
			HttpSession httpSession = event.getSession();
			// the sessions expire after the engine when its Tomcat stops: nothing left to bill
			if (Engine.theApp != null && Engine.theApp.billingManager != null) {
				Engine.theApp.billingManager.insertBilling(this, "stop");
			}
			String httpSessionID = httpSession.getId();

			if (Engine.theApp != null) Engine.theApp.contextManager.removeAll(httpSession);
			removeSession(httpSessionID);
			
			Engine.logContext.debug("HTTP session stopped [" + httpSessionID + "]");
		} catch(Exception e) {
			Engine.logContext.error("Exception during unbinding HTTP session listener", e);
		}
	}
	
	

	public String getSessionID() {
		return httpSessionID;
	}

	public String getClientIP() {
		return clientIP;
	}

	public String getUserAgent() {
		return userAgent;
	}

	public String getUuid() {
		return uuid;
	}

	public String getAuthenticatedUser() {
		return authenticatedUser;
	}

	public long getCreationTime() {
		return creationTime;
	}

	static public void terminateSession(String httpSessionID) {
		if (ConvertigoHttpSessionManager.isRedisMode()) {
			try {
				ConvertigoHttpSessionManager.getInstance().tryTerminateSession(httpSessionID, 0L);
			} catch (Exception ignore) {
				// ignore
			}
			return;
		}
		HttpSession session = httpSessions.get(httpSessionID);
		if (session != null) {
			HttpUtils.terminateSession(session, true);
		}
	}

	static public void removeSession(String httpSessionID) {
		HttpSession httpSession = httpSessions.remove(httpSessionID);
		if (httpSession != null) {
			try {
				Set<File> files = GenericUtils.cast(httpSession.getAttribute("fileToDeleteAtEndOfContext"));
				if (files != null) {
					for (File file: files) {
						if (file.exists()) {
							Engine.logEngine.debug("Delete file at end of Session: " + file);
						}
						FileUtils.deleteQuietly(file);
					}
				}
			} catch (Exception e) {
			}
		}
	}

	static public HttpSession getHttpSession(String sessionID) {
		return httpSessions.get(sessionID);
	}

	static public void removeAllSession() {
		for (Entry<String, HttpSession> entry: httpSessions.entrySet()) {
			HttpUtils.terminateSession(entry.getValue());
		}
	}

	static public void checkSession(HttpServletRequest request) throws TASException {
		HttpSession httpSession = request.getSession(true);
		boolean requestScoped = httpSession instanceof RequestScopedHttpSession;

		var lock = LockRegistry.lock(httpSession.getId());
		try {
			lock.lock();
			int redisStartScore = 0;
			SessionAttribute.clientIP.set(httpSession, request.getRemoteAddr());
			SessionAttribute.userAgent.set(httpSession, HeaderName.UserAgent.getHeader(request));
			String uuid = request.getParameter(Parameter.DeviceUUID.getName());
			if (StringUtils.isNotBlank(uuid)) {
				SessionAttribute.deviceUUID.set(httpSession, uuid);
				if (Engine.isCloudMode() && !uuid.startsWith("web-")) {
					devices.add(httpSession.getId());
				}
			}
			if (ConvertigoHttpSessionManager.isRedisMode() && requestScoped) {
				checkRedisRequestScopedSession(httpSession);
			} else if (ConvertigoHttpSessionManager.isRedisMode()) {
				redisStartScore = checkRedisCountedSession(httpSession);
			}
			if (!SessionAttribute.sessionListener.has(httpSession)) {
				Engine.logContext.trace("Inserting HTTP session listener into the HTTP session");
				SessionAttribute.sessionListener.set(httpSession, new HttpSessionListener());
				Object t;
				if ((t = SessionAttribute.exception.get(httpSession)) != null) {
					if (t instanceof Throwable) {
						((Throwable) t).setStackTrace(new StackTraceElement[0]);
						if (t instanceof TASException) {
							throw (TASException) t;
						}
						throw new RuntimeException((Throwable) t);
					}
				}
			} else {
				HttpSessionListener listener = SessionAttribute.sessionListener.get(httpSession);
				listener.authenticatedUser = SessionAttribute.authenticatedUser.get(httpSession, "");
			}
			boolean redisBillingEnabled = ConvertigoHttpSessionManager.isRedisMode() && Engine.theApp != null
					&& Engine.theApp.billingManager != null && Engine.theApp.billingManager.hasActiveManagers();
			if (redisBillingEnabled && !requestScoped && SessionAttribute.isCounted(httpSession)) {
				boolean billingStartOwner = false;
				if (redisStartScore > 0) {
					billingStartOwner = ConvertigoHttpSessionManager.getInstance()
							.upsertCountedSessionBillingSnapshot(httpSession);
				} else {
					ConvertigoHttpSessionManager.getInstance().syncCountedSessionBillingAuthenticatedUser(httpSession);
				}
				if (billingStartOwner && Engine.theApp != null && Engine.theApp.billingManager != null) {
					try {
						Engine.theApp.billingManager.insertBillingSession("start", httpSession.getCreationTime(),
								httpSession.getId(), SessionAttribute.clientIP.get(httpSession, ""),
								SessionAttribute.userAgent.get(httpSession, ""),
								SessionAttribute.authenticatedUser.get(httpSession, ""),
								SessionAttribute.deviceUUID.get(httpSession, ""), redisStartScore);
					} catch (Exception e) {
						Engine.logEngine.warn("Unable to insert Redis session start billing ticket", e);
					}
				}
			}
		} finally {
			lock.release();
		}
	}

	static public Collection<HttpSession> getSessions() {
		return new ArrayList<>(httpSessions.values());
	}

	static public int countSessions() {
		return httpSessions.size() - devices.size();
	}

	private static int checkRedisCountedSession(HttpSession httpSession) throws TASException {
		if (SessionAttribute.isCounted(httpSession)) {
			SessionAttribute.markCounted(httpSession);
			return 0;
		}

		int maxCV = KeyManager.getMaxCV(Session.EmulIDSE);
		int currentCV = ConvertigoHttpSessionManager.getInstance().estimateCountedSessions() + 1;
		if (Engine.isEngineMode() && currentCV >= maxCV) {
			currentCV = ConvertigoHttpSessionManager.getInstance().countCountedSessions() + 1;
		}

		if (Engine.isEngineMode()) {
			TASException exception = checkSessionLicense(currentCV, maxCV);
			if (exception != null) {
				SessionAttribute.exception.set(httpSession, exception);
				try {
					httpSession.invalidate();
				} catch (Exception e) {
					terminateSession(httpSession.getId());
				}
				throw exception;
			}
		}
		SessionAttribute.markCounted(httpSession);
		return currentCV;
	}

	private static void checkRedisRequestScopedSession(HttpSession httpSession) throws TASException {
		if (SessionAttribute.isCounted(httpSession)) {
			return;
		}

		int maxCV = KeyManager.getMaxCV(Session.EmulIDSE);
		// stateless requests must not wait for the session store: use its last known count
		int currentCV = ConvertigoHttpSessionManager.getInstance().cachedCountedSessions()
				+ countRequestScopedSessions() + 1;
		if (Engine.isEngineMode()) {
			TASException exception = checkSessionLicense(currentCV, maxCV);
			if (exception != null) {
				SessionAttribute.exception.set(httpSession, exception);
				throw exception;
			}
		}
		SessionAttribute.markCounted(httpSession);
	}

	private static int countRequestScopedSessions() {
		int count = 0;
		for (var session : httpSessions.values()) {
			if (session instanceof RequestScopedHttpSession) {
				count++;
			}
		}
		return count;
	}

	/**
	 * @return whether the engine is the one of the Electron Studio, which counts no session as the Eclipse Studio:
	 *         a desktop Studio started by its launcher, with the token that opens it to its one user, which the JVM
	 *         property of a desktop Studio alone does not make
	 */
	private static boolean isLauncherStudio() {
		var token = System.getenv("CONVERTIGO_STUDIO_AUTH_TOKEN");
		return Engine.isDesktopStudio() && token != null && token.length() >= 32;
	}

	static String exceededSessionsLine(Date date, int maxCV, int currentCV) {
		return new SimpleDateFormat("dd/MM/yyyy-HH:mm:ss.SSS").format(date) + "\t" + maxCV + "\t" + currentCV + "\n";
	}

	private static TASException checkSessionLicense(int currentCV, int maxCV) {
		if (currentCV <= maxCV) {
			return null;
		}
		if (KeyManager.hasExpired(Session.EmulIDSE)) {
			Engine.logEngine.warn("The Standard Edition key is expired");
		} else if (KeyManager.isOverflow(Session.EmulIDSE)) {
			String line = exceededSessionsLine(new Date(), maxCV, currentCV);
			try {
				FileUtils.write(new File(Engine.LOG_PATH + "/Session License exceeded.log"), line, "UTF-8", true);
			} catch (IOException e) {
				Engine.logEngine.error("Failed to write the 'Session License exceeded.log' file", e);
			}
			return null;
		}
		Engine.logEngine.error("No more HTTP session available for this Standard Edition.");
		if (DelegateServlet.canDelegate()) {
			try {
				JSONObject json = new JSONObject();
				json.put("action", "maxSessionExceeded");
				json.put("currentCV", currentCV);
				json.put("maxCV", maxCV);
				DelegateServlet.delegate(json);
			} catch (Exception e) {
				Engine.logEngine.debug("Failed to delegate maxSessionExceeded", e);
			}
		}
		return new TASException("Max number of sessions exceeded for " + KeyManager.getEmulatorName(Session.EmulIDSE), false,
				currentCV, maxCV);
	}
}
