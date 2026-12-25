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

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;

import org.apache.log4j.Logger;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.RollingFileAppender;
import org.apache.logging.log4j.core.appender.rolling.DefaultRolloverStrategy;
import org.apache.logging.log4j.core.appender.rolling.SizeBasedTriggeringPolicy;
import org.apache.logging.log4j.core.impl.Log4jLogEvent;
import org.apache.logging.log4j.core.layout.PatternLayout;
import org.apache.logging.log4j.message.SimpleMessage;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;

/** The log files read, renamed and rolled over at the same time. */
public class LogRolloverTest {
	@Rule
	public final TemporaryFolder folder = new TemporaryFolder();

	private final LoggerContext context = (LoggerContext) org.apache.logging.log4j.LogManager.getContext(false);
	private String logPath, logName;
	private RollingFileAppender appender;
	private int written = 0;

	@Before
	public void before() throws Exception {
		for (String name : List.of("properties", "system_properties")) {
			var field = EnginePropertiesManager.class.getDeclaredField(name);
			field.setAccessible(true);
			field.set(null, new Properties());
		}
		logPath = Engine.LOG_PATH;
		logName = Engine.LOG_ENGINE_NAME;
		Engine.LOG_PATH = folder.getRoot().getPath();
		Engine.LOG_ENGINE_NAME = "engine.log";
		Engine.logAdmin = Engine.logEngine = Logger.getLogger(LogRolloverTest.class);
		var file = new File(folder.getRoot(), "engine.log").getPath();
		appender = RollingFileAppender.newBuilder().setName("LogRolloverTest").setConfiguration(context.getConfiguration())
				.setLayout(PatternLayout.newBuilder().withPattern("!%-28c | %d{yyyy-MM-dd HH:mm:ss,SSS} | %-5p | %-32t | %m%n").build())
				.setFileName(file).setFilePattern(file + ".%i")
				.setPolicy(SizeBasedTriggeringPolicy.createPolicy("2KB"))
				.setStrategy(DefaultRolloverStrategy.newBuilder().setConfig(context.getConfiguration()).setMax("1000").setFileIndex("min").build())
				.build();
		appender.start();
		context.getConfiguration().addAppender(appender);
	}

	@After
	public void after() {
		context.getConfiguration().getAppenders().remove(appender.getName());
		appender.stop();
		Engine.LOG_PATH = logPath;
		Engine.LOG_ENGINE_NAME = logName;
	}

	/** writes the next lines, about ten by file */
	private void write(int count) {
		for (int i = 0; i < count; i++) {
			appender.append(Log4jLogEvent.newBuilder().setLoggerName("cems.Engine").setLevel(Level.INFO).setThreadName("main")
					.setMessage(new SimpleMessage(String.format("line %06d %s", written++, "x".repeat(100)))).build());
		}
	}

	private void rollover() {
		appender.getManager().rollover();
	}

	private static void renameFiles() throws Exception {
		try (var logManager = new LogManager()) {
			logManager.getTimedFiles();
		}
	}

	private List<Path> files() throws Exception {
		try (var files = Files.list(folder.getRoot().toPath())) {
			return files.sorted().toList();
		}
	}

	private List<Integer> onDisk() throws Exception {
		var numbers = new ArrayList<Integer>();
		for (var file : files()) {
			for (var line : Files.readAllLines(file)) {
				numbers.add(Integer.valueOf(line.replaceFirst(".*line (\\d+) .*", "$1")));
			}
		}
		Collections.sort(numbers);
		return numbers;
	}

	private static void assertEachLineOnce(int from, int to, List<Integer> numbers) {
		var expected = new ArrayList<Integer>();
		for (int i = from; i < to; i++) {
			expected.add(i);
		}
		if (!expected.equals(numbers)) {
			var missing = new TreeSet<Integer>(expected);
			missing.removeAll(numbers);
			int i = 0;
			while (i < numbers.size() && i < expected.size() && expected.get(i).equals(numbers.get(i))) {
				i++;
			}
			fail(numbers.size() + " lines instead of " + expected.size() + ", missing " + missing + ", first difference at " + i + ": "
					+ numbers.subList(i, Math.min(i + 20, numbers.size())));
		}
	}

	@Test
	public void filesWithTheSameDatesAreAllKept() throws Exception {
		var line = "!cems.Engine                  | 2026-01-01 10:00:00,000 | INFO  | main                             | line %d x\n";
		for (int i = 0; i < 3; i++) {
			Files.writeString(folder.getRoot().toPath().resolve("engine.log." + (3 - i)), String.format(line, i));
		}
		renameFiles();
		var renamed = files().stream().filter(file -> file.getFileName().toString().matches("engine\\.\\w+\\.\\w+\\.log")).toList();
		assertEquals(files().toString(), 3, renamed.size());
		for (int i = 0; i < 3; i++) {
			assertEquals("the names keep the order", String.format(line, i), Files.readString(renamed.get(i)));
		}
	}

	@Test(timeout = 60000)
	public void noFileIsLostWhenTheLogRollsOverDuringTheRenaming() throws Exception {
		var stop = new AtomicBoolean();
		var failures = Collections.synchronizedList(new ArrayList<Throwable>());
		var renamers = new ArrayList<Thread>();
		for (int i = 0; i < 2; i++) {
			var renamer = new Thread(() -> {
				while (!stop.get()) {
					try {
						renameFiles();
					} catch (Throwable e) {
						failures.add(e);
					}
				}
			});
			renamer.start();
			renamers.add(renamer);
		}
		for (int i = 0; i < 400; i++) {
			write(10);
			Thread.sleep(1);
		}
		stop.set(true);
		for (var renamer : renamers) {
			renamer.join();
		}
		assertArrayEquals(new Object[0], failures.toArray());
		assertEachLineOnce(0, written, onDisk());
	}
}
