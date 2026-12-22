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

package com.twinsoft.convertigo.engine.admin.logmanager;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.NoSuchFileException;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.SortedMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.log4j.Appender;
import org.apache.log4j.AppenderSkeleton;
import org.apache.log4j.spi.LoggingEvent;
import org.codehaus.jettison.json.JSONArray;
import org.codehaus.jettison.json.JSONException;
import org.mozilla.javascript.Context;
import org.mozilla.javascript.ContextFactory;
import org.mozilla.javascript.EvaluatorException;
import org.mozilla.javascript.Script;
import org.mozilla.javascript.Scriptable;

import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.admin.services.ServiceException;


public class LogManager implements Closeable {
	private static final Date date_first = new Date(0);
	public static final Date date_last = new Date(Long.MAX_VALUE);
	public static final DateFormat date_format = new SimpleDateFormat(" yyyy-MM-dd HH:mm:ss,SSS ");
	private static final int date_format_offset = 31;
	private static final long filter_timeout = 1000;
	
	/** An Error, as the filter can catch the exceptions */
	private static class FilterTimeoutError extends Error {
		private static final long serialVersionUID = 1L;
	}
	
	private final Matcher delim = Pattern.compile("[! ]([^\\|]*[^|\\s])\\|?").matcher("");
	private final Matcher delim_extra = Pattern.compile("([^=]*)=(.*)").matcher("");
	private final Matcher js_and = Pattern.compile(" and ").matcher("");
	private final Matcher js_or = Pattern.compile(" or ").matcher("");
	

	private boolean bContinue = false;
	private Date date_start = date_first;
	private Date date_end = date_last;
	private String filter = "";
	private int max_lines = 100;
	private long timeout = 1000;

	private BufferedReader br = null;
	private TemporalInputStream is = null;
	private long js_deadline = 0;
	private final ContextFactory js_factory = new ContextFactory() {
		
		@Override
		protected Context makeContext() {
			Context js_context = super.makeContext();
			js_context.setLanguageVersion(Context.VERSION_ES6);
			js_context.setClassShutter(className -> false);
			js_context.setInstructionObserverThreshold(10000);
			return js_context;
		}
		
		@Override
		protected void observeInstructionCount(Context js_context, int instructionCount) {
			if (System.nanoTime() - js_deadline > 0) {
				throw new FilterTimeoutError();
			}
		}
	};
	private Script js_filter = null;
	private Scriptable js_utils = null;
	private boolean has_more_results = true;
	private boolean need_renew = true;

	private JSONArray candidate = null;
	private String line = null;
	
	private Appender waitAppender = new AppenderSkeleton() {
		
		@Override
		public boolean requiresLayout() {
			return false;
		}
		
		@Override
		public void close() {
		}
		
		@Override
		protected void append(LoggingEvent event) {
			synchronized (this) {
				this.notifyAll();
			}
		}
	};
	
	public LogManager() {
		Context js_context = js_factory.enterContext();
		try {
			js_utils = js_context.initSafeStandardObjects();
			startFilterTimeout();
			js_context.compileString(
				"String.prototype.startsWith = function(str) {return this.indexOf(str)==0};"
					+ "String.prototype.endsWith = function(str) {return this.lastIndexOf(str)+str.length==this.length};"
					+ "String.prototype.contains = function(str) {return this.indexOf(str)!=-1};"
				, "utils", 0, null).exec(js_context, js_utils, js_utils);
		} finally {
			Context.exit();
		}
	}
	
	public JSONArray waitForLines(long timeoutMillis) throws IOException {
		JSONArray lines;
		try {
			Engine.logConvertigo.addAppender(waitAppender);
			synchronized (waitAppender) {
				lines = getLines();
				if (lines.length() == 0) {
					try {
						waitAppender.wait(timeoutMillis);
						lines = getLines();
					} catch (InterruptedException e) {
					}
				}
			}
		} finally {
			Engine.logConvertigo.removeAppender(waitAppender);
		}
		return lines;
	}
	
	public JSONArray getLines() throws IOException {
		long end_time = System.currentTimeMillis() + timeout;
		JSONArray json_array = new JSONArray();
		Context js_context = null;
		if (js_filter != null) {
			js_context = js_factory.enterContext();
		}
		try {
			if (need_renew) {
				renew();
			} else if (!bContinue) {
				reset();
			}
			
			StringBuffer sb = candidate != null ? ((StringBuffer) candidate.get(4)) : null;
			if (line == null) {
				line = br.readLine();
			}
			while (line != null && json_array.length() < max_lines && (timeout == -1  || System.currentTimeMillis() < end_time)) {
				boolean find = false;
				if (line.startsWith("!")) {
					try {
						addCandidate(js_context, json_array);
						delim.reset(line);
						candidate = new JSONArray(Arrays.asList(nextToken(), nextToken(), nextToken(), nextToken())); // category, time, level, thread
						candidate.put(sb = new StringBuffer()); // message
						String next  = nextToken();
						while (next.startsWith("$")) {
							candidate.put(next.substring(1));
							next = nextToken();
						}
						sb.append(endToken());
						find = true;
					} catch (Exception e){
						// probably not a valid line
					};
				}
				if (!find && sb != null && !line.startsWith("!")) {
					sb.append('\n').append(line);
				}
				line = br.readLine();
			}
			has_more_results = (line != null);
			if (!has_more_results) {
				addCandidate(js_context, json_array);
			}
		} catch (JSONException e) {
			throw new IOException("unlikely JSONException : " + e.getMessage());
		} catch (FilterTimeoutError e) {
			throw new IOException("The log filter was stopped: it ran more than " + filter_timeout + " ms on a log line");
		} finally {
			if (js_context != null) {
				Context.exit();
			}
		}
		return json_array;
	}
	
	public boolean hasMoreResults() {
		return has_more_results || need_renew || !bContinue;
	}

	public boolean hasStream() {
		return is != null;
	}

	public void renewOnNextRead() {
		need_renew = true;
	}
	
	public void setContinue(boolean bContinue) {
		this.bContinue = bContinue;
	}
	
	public void setDateEnd(Date date_end) {
		if (!this.date_end.equals(date_end)) {
			this.date_end = date_end;
			need_renew = true;
		}
	}
	
	public void setDateStart(Date date_start) {
		if (!this.date_start.equals(date_start)) {
			this.date_start = date_start;
			need_renew = true;
		}
	}
	
	public Date getDateStart() {
		return date_start;
	}
	
	public Date getDateEnd() {
		return date_end;
	}
	
	public String getCurrentFilter() {
		return filter;
	}
	
	public void setFilter(String filter) throws ServiceException {
		if (filter == null) {
			filter = "";
		}
		if (!this.filter.equals(filter)) {
			this.filter = filter;
			if (filter.length() != 0) {
				Context js_context = js_factory.enterContext();
				try {
					js_and.reset(filter);
					js_or.reset(js_and.replaceAll(" && "));
					filter = js_or.replaceAll(" || ");
					js_filter = js_context.compileString(filter, "filter", 0, null);
				} catch (EvaluatorException e) {
					throw new ServiceException("Failed to compile JS filter : " + e.getMessage(), e);
				} finally {
					Context.exit();
				}
			} else {
				js_filter = null;
			}
			bContinue = false;
		}
	}
	
	public void setMaxLines(int max_lines) {
		this.max_lines = max_lines;
	}
	
	public void setTimeout(long timeout) {
		this.timeout = timeout;
	}
	
	public void close() throws IOException {
		if (br != null) {
			br.close();
		}
	}
	
	public SortedMap<Date, File> getTimedFiles() throws IOException {
		if (is == null) {
			renew();
		}
		return is.getTimedFiles();
	}
	
	private void startFilterTimeout() {
		js_deadline = System.nanoTime() + filter_timeout * 1000000;
	}
	
	private void addCandidate(Context js_context, JSONArray result) {
		if (candidate != null) {
			if (js_filter != null) {
				try {
					Scriptable scope = js_context.initSafeStandardObjects(null, true);
					scope.put("category", scope, candidate.getString(0));
					scope.put("time", scope, candidate.getString(1));
					scope.put("level", scope, candidate.getString(2));
					scope.put("thread", scope, candidate.getString(3));
					scope.put("message", scope, candidate.getString(4));
					StringBuffer extra = new StringBuffer();
					for (int i = 5; i < candidate.length(); i++) {
						String sub_extra = candidate.getString(i);
						extra.append(sub_extra).append(' ');
						delim_extra.reset(sub_extra);
						if (delim_extra.matches() && delim_extra.groupCount() == 2) {
							scope.put(delim_extra.group(1), scope, delim_extra.group(2));
						}
					}
					if (extra.length() > 0) {
						scope.put("extra", scope, extra.substring(0, extra.length() - 1));
					}
					scope.setParentScope(js_utils);
					startFilterTimeout();
					if (Context.toBoolean(js_filter.exec(js_context, scope, scope))) {
						result.put(candidate);
					}
				} catch (Exception e) {
					// TODO: handle exception
				}
			} else {
				result.put(candidate);
			}
			candidate = null;
		}
	}
	
	private String nextToken() {
		delim.find();
		return delim.group(1);
	}
	
	private String endToken() {
		return line.substring(delim.start(1));
	}
	
	private void renew() throws IOException {
		if (br != null) {
			br.close();
		}
		if (is != null) {
			is.close();
		}
		need_renew = false;
		is = new TemporalInputStream(new File(Engine.LOG_PATH), Engine.LOG_ENGINE_NAME, date_format, date_format_offset, date_start, date_end, EnginePropertiesManager.getProperty(PropertyName.LOG4J_APPENDER_CEMSAPPENDER_ENCODING));
		br = new BufferedReader(new InputStreamReader(is, EnginePropertiesManager.getProperty(PropertyName.LOG4J_APPENDER_CEMSAPPENDER_ENCODING)));
		has_more_results = true;
		candidate = null;
		line = null;
	}
	
	private void reset() throws IOException {
		if (br != null) {
			br.close();
		}
		try {
			is.reset();
		} catch (NoSuchFileException e) {
			renew();
			return;
		}
		br = new BufferedReader(new InputStreamReader(is, EnginePropertiesManager.getProperty(PropertyName.LOG4J_APPENDER_CEMSAPPENDER_ENCODING)));
		has_more_results = true;
		candidate = null;
		line = null;
	}
}
