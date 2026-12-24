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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Properties;

import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.ClassRule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.admin.services.ServiceException;

/** The filter of the log lines, a JavaScript condition on the fields of each line. */
public class LogManagerFilterTest {
	@ClassRule
	public static final TemporaryFolder folder = new TemporaryFolder();

	private static String logPath, logName;

	private LogManager logManager;

	@BeforeClass
	public static void initialize() throws Exception {
		for (String name : List.of("properties", "system_properties")) {
			var field = EnginePropertiesManager.class.getDeclaredField(name);
			field.setAccessible(true);
			field.set(null, new Properties());
		}
		logPath = Engine.LOG_PATH;
		logName = Engine.LOG_ENGINE_NAME;
		Engine.LOG_PATH = folder.getRoot().getPath();
		Engine.LOG_ENGINE_NAME = "engine.log";
		Files.writeString(folder.getRoot().toPath().resolve("engine.log"),
				line(1, "cems.Engine", "INFO", "", "starting")
				+ line(2, "cems.Engine", "ERROR", "", "failure\nsecond line")
				+ line(3, "cems.Context", "INFO", "$user=bob | $project=demo | ", "request of bob")
				+ line(4, "cems.Context", "WARN", "$user=alice | ", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa!"));
	}

	private static String line(int second, String category, String level, String extra, String message) {
		return String.format("!%-28s | 2026-01-01 10:00:0%d,000 | %-5s | %-32s | %s%s\n", category, second, level, "main", extra, message);
	}

	@AfterClass
	public static void restore() {
		Engine.LOG_PATH = logPath;
		Engine.LOG_ENGINE_NAME = logName;
	}

	@Before
	public void before() {
		logManager = new LogManager();
		logManager.setTimeout(-1);
	}

	/** the seconds of the lines kept by the filter */
	private String filter(String filter) throws Exception {
		logManager.setFilter(filter);
		var lines = logManager.getLines();
		var seconds = new StringBuilder();
		for (int i = 0; i < lines.length(); i++) {
			seconds.append(lines.getJSONArray(i).getString(1).charAt(18));
		}
		return seconds.toString();
	}

	@Test
	public void conditionsOnTheFieldsKeepTheirResults() throws Exception {
		assertEquals("1234", filter(""));
		assertEquals("2", filter("level == \"ERROR\""));
		assertEquals("13", filter("category.startsWith(\"cems\") and level == \"INFO\""));
		assertEquals("24", filter("level == \"ERROR\" or level == \"WARN\""));
		assertEquals("2", filter("message.contains(\"second\") && message.endsWith(\"line\")"));
		assertEquals("3", filter("user == \"bob\""));
		assertEquals("3", filter("extra.contains(\"project=demo\")"));
		assertEquals("34", filter("/^cems\\.C/.test(category)"));
		assertEquals("34", filter("time >= \"2026-01-01 10:00:03\""));
		assertEquals("1234", filter("thread.toUpperCase().indexOf(\"MAIN\") == 0"));
		assertEquals("12", filter("typeof user == \"undefined\""));
		assertEquals("3", filter("[\"bob\", \"carol\"].includes(user)"));
		assertEquals("34", filter("var d = new Date(2026, 0, 1); d.getFullYear() == 2026 && category.contains(\"Context\")"));
	}

	@Test
	public void rejectsTheSameInvalidFilterOnEverySearch() throws Exception {
		assertEquals("2", filter("level == \"ERROR\""));
		assertThrows(ServiceException.class, () -> filter("("));
		assertThrows(ServiceException.class, () -> filter("("));
		assertEquals("2", filter("level == \"ERROR\""));
	}

	@Test
	public void filterSeesTheFieldsOfTheLine() throws Exception {
		for (String name : List.of("category", "time", "level", "thread", "message")) {
			assertEquals(name, "1234", filter("typeof " + name + " == \"string\""));
		}
		for (String name : List.of("java", "javax", "org", "com", "edu", "net", "Packages", "getClass", "JavaAdapter", "JavaImporter")) {
			assertEquals(name, "1234", filter("typeof " + name + " == \"undefined\""));
		}
	}

	@Test(timeout = 30000)
	public void endlessFilterIsStopped() throws Exception {
		for (String endless : List.of(
				"while (true) {}",
				"(function () { while (true) { try { while (true) {} } catch (e) {} } })()",
				"(function () { try { while (true) {} } finally { while (true) {} } })()",
				"/^(a+)+$/.test(message)",
				"Promise.resolve().then(function () { while (true) {} })")) {
			var error = assertThrows(endless, IOException.class, () -> filter(endless));
			assertTrue(error.getMessage(), error.getMessage().contains("log filter was stopped"));
			assertEquals("the log is still readable", "2", filter("level == \"ERROR\""));
		}
	}
}
