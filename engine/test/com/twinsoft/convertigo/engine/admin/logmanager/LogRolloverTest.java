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
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeSet;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import javax.xml.parsers.DocumentBuilderFactory;

import org.apache.log4j.Logger;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.RollingFileAppender;
import org.apache.logging.log4j.core.appender.rolling.DefaultRolloverStrategy;
import org.apache.logging.log4j.core.appender.rolling.SizeBasedTriggeringPolicy;
import org.apache.logging.log4j.core.impl.Log4jLogEvent;
import org.apache.logging.log4j.core.layout.PatternLayout;
import org.apache.logging.log4j.message.SimpleMessage;
import org.codehaus.jettison.json.JSONArray;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.admin.logmanager.LogServiceHelper.LogManagerParameter;
import com.twinsoft.convertigo.engine.admin.services.logs.Purge;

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
		try (var logManager = reader(1000)) {
			assertEquals(List.of(0, 1, 2), readAll(logManager));
			var date = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss,SSS");
			logManager.setDateStart(date.parse("2026-01-01 10:00:00,001"));
			assertEquals(List.of(), readAll(logManager));
			logManager.setDateStart(date.parse("2026-01-01 09:00:00,000"));
			logManager.setDateEnd(date.parse("2026-01-01 10:00:00,001"));
			assertEquals(List.of(0, 1, 2), readAll(logManager));
			logManager.setDateEnd(date.parse("2026-01-01 10:00:00,000"));
			assertEquals(List.of(), readAll(logManager));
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

	private static LogManager reader(int maxLines) {
		var logManager = new LogManager();
		logManager.setTimeout(-1);
		logManager.setMaxLines(maxLines);
		return logManager;
	}

	private static List<Integer> numbers(JSONArray lines) throws Exception {
		var numbers = new ArrayList<Integer>();
		for (int i = 0; i < lines.length(); i++) {
			numbers.add(Integer.valueOf(lines.getJSONArray(i).getString(4).replaceFirst("line (\\d+) .*", "$1")));
		}
		return numbers;
	}

	/** the next pages, up to the last one */
	private static List<Integer> readAll(LogManager logManager) throws Exception {
		var numbers = new ArrayList<Integer>();
		do {
			numbers.addAll(numbers(logManager.getLines()));
			logManager.setContinue(true);
		} while (logManager.hasMoreResults());
		return numbers;
	}

	@Test
	public void allTheLinesOfTheFirstMillisecondAreRead() throws Exception {
		var text = new StringBuilder();
		for (int i = 0; i < 60; i++) {
			text.append(String.format("!cems.Engine                  | 2026-01-01 10:00:00,%03d | INFO  | main                             | line %d x\n", i < 10 ? 0 : 2, i));
		}
		Files.writeString(folder.getRoot().toPath().resolve("engine.log"), text);
		var date = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss,SSS").parse("2026-01-01 10:00:00,002");
		try (var logManager = reader(1000)) {
			logManager.setDateStart(date);
			assertEachLineOnce(10, 60, readAll(logManager));
			logManager.setDateStart(new Date(0));
			logManager.setDateEnd(date);
			assertEachLineOnce(0, 10, readAll(logManager));
		}
	}

	@Test
	public void rolloversBetweenTwoPages() throws Exception {
		for (boolean renamed : List.of(false, true)) {
			for (int before : List.of(8, 35)) {
				rollover();
				int from = written;
				Thread.sleep(2);
				var start = new Date();
				write(before);
				try (var logManager = reader(3)) {
					logManager.setDateStart(start);
					var numbers = numbers(logManager.getLines());
					logManager.setContinue(true);
					for (int i = 0; i < 5; i++) {
						write(12);
						if (renamed) {
							renameFiles();
						}
						numbers.addAll(numbers(logManager.getLines()));
					}
					numbers.addAll(readAll(logManager));
					assertEachLineOnce(from, written, numbers);
				}
			}
		}
	}

	@Test
	public void rolloversBetweenTwoPagesOfAFinishedPeriod() throws Exception {
		write(25);
		Thread.sleep(2);
		var end = new Date();
		int to = written;
		Thread.sleep(2);
		write(1);
		try (var logManager = reader(3)) {
			logManager.setDateEnd(end);
			var numbers = numbers(logManager.getLines());
			write(30);
			renameFiles();
			logManager.setContinue(true);
			numbers.addAll(readAll(logManager));
			assertEachLineOnce(0, to, numbers);
		}
	}

	@Test
	public void sameSearchAfterRollovers() throws Exception {
		try (var logManager = reader(1000)) {
			for (int i = 0; i < 4; i++) {
				write(25);
				logManager.setContinue(false);
				assertEachLineOnce(0, written, readAll(logManager));
			}
		}
	}

	@Test
	public void rolloversBetweenTwoLiveReadings() throws Exception {
		try (var logManager = reader(1000)) {
			write(5);
			var numbers = readAll(logManager);
			for (int count : List.of(0, 1, 12, 25, 60, 0, 3)) {
				write(count);
				numbers.addAll(readAll(logManager));
			}
			// the last lines of a file, the roll-over, and an empty new file
			write(1);
			rollover();
			numbers.addAll(readAll(logManager));
			renameFiles();
			numbers.addAll(readAll(logManager));
			rollover();
			rollover();
			write(1);
			numbers.addAll(readAll(logManager));
			assertEachLineOnce(0, written, numbers);
		}
	}

	@Test
	public void removedFilesAreSkipped() throws Exception {
		write(65);
		renameFiles();
		try (var logManager = reader(3)) {
			var numbers = numbers(logManager.getLines());
			logManager.setContinue(true);
			for (var file : files().subList(1, 4)) {
				Files.delete(file);
			}
			write(25);
			numbers.addAll(readAll(logManager));
			assertEquals("no line twice, in order", List.copyOf(new TreeSet<Integer>(numbers)), numbers);
			assertTrue(numbers.containsAll(onDisk()));
		}
	}

	@Test
	public void unfinishedLineIsReadOnceFinished() throws Exception {
		var file = folder.getRoot().toPath().resolve("engine.log");
		write(2);
		try (var logManager = reader(1000)) {
			var numbers = readAll(logManager);
			Files.writeString(file, "!cems.Engine    ", StandardOpenOption.APPEND);
			numbers.addAll(readAll(logManager));
			Files.writeString(file, "              | 2026-01-01 10:00:00,000 | INFO  | main                             | line 2 x\n", StandardOpenOption.APPEND);
			numbers.addAll(readAll(logManager));
			assertEachLineOnce(0, 3, numbers);
		}
	}

	private void assertSearchWaitsForTheRollover(Object monitor) throws Exception {
		var file = folder.getRoot().toPath().resolve("engine.log.1");
		var moved = folder.getRoot().toPath().resolve("moved");
		var search = new FutureTask<List<Integer>>(() -> {
			try (var logManager = reader(1000)) {
				return readAll(logManager);
			}
		});
		synchronized (monitor) {
			Files.move(file, moved);
			new Thread(search).start();
			Thread.sleep(500);
			Files.move(moved, file.resolveSibling("engine.log.2"));
		}
		assertEachLineOnce(0, written, search.get());
	}

	@Test(timeout = 60000)
	public void searchDuringARollover() throws Exception {
		write(5);
		rollover();
		write(5);
		assertSearchWaitsForTheRollover(appender.getManager());
	}

	@Test(timeout = 60000)
	public void searchDuringARolloverOfALog4j1Appender() throws Exception {
		write(5);
		rollover();
		write(5);
		context.getConfiguration().getAppenders().remove(appender.getName());
		var logger = Logger.getLogger("LogRolloverTest.log4j1");
		var log4j1 = new org.apache.log4j.RollingFileAppender(new org.apache.log4j.SimpleLayout(), appender.getFileName(), true);
		log4j1.setName("LogRolloverTest.log4j1");
		logger.addAppender(log4j1);
		try {
			assertSearchWaitsForTheRollover(log4j1);
		} finally {
			logger.removeAppender(log4j1);
			context.getConfiguration().getAppenders().remove(log4j1.getName());
			log4j1.close();
		}
	}

	@Test(timeout = 60000)
	public void severalReadersFollowTheLog() throws Exception {
		var stop = new AtomicBoolean();
		var pool = Executors.newFixedThreadPool(4);
		try {
			var results = new ArrayList<Future<List<Integer>>>();
			for (int i = 0; i < 3; i++) {
				int maxLines = 7 * (i + 1);
				results.add(pool.submit(() -> {
					try (var logManager = reader(maxLines)) {
						var numbers = readAll(logManager);
						while (!stop.get()) {
							numbers.addAll(readAll(logManager));
						}
						numbers.addAll(readAll(logManager));
						return numbers;
					}
				}));
			}
			var renamer = pool.submit(() -> {
				while (!stop.get()) {
					renameFiles();
				}
				return null;
			});
			for (int i = 0; i < 200; i++) {
				write(17);
				Thread.sleep(1);
			}
			stop.set(true);
			renamer.get();
			for (var result : results) {
				assertEachLineOnce(0, written, result.get());
			}
			assertEachLineOnce(0, written, onDisk());
		} finally {
			stop.set(true);
			pool.shutdown();
		}
	}

	private interface Task {
		void run(int thread) throws Exception;
	}

	/** runs the task again and again in several threads */
	private static void inThreads(int count, long millis, Task task) throws Exception {
		var pool = Executors.newFixedThreadPool(count);
		try {
			long end = System.currentTimeMillis() + millis;
			var results = new ArrayList<Future<?>>();
			for (int i = 0; i < count; i++) {
				int thread = i;
				results.add(pool.submit(() -> {
					while (System.currentTimeMillis() < end) {
						task.run(thread);
					}
					return null;
				}));
			}
			for (var result : results) {
				result.get();
			}
		} finally {
			pool.shutdownNow();
		}
	}

	@Test(timeout = 60000)
	public void searchesWhileFilesAreRenamedAndRemoved() throws Exception {
		write(300);
		inThreads(5, 3000, thread -> {
			if (thread == 0) {
				write(10);
				Thread.sleep(2);
			} else if (thread == 1) {
				var files = files().stream().filter(file -> file.getFileName().toString().matches("engine\\.\\w+\\.\\w+\\.log")).toList();
				for (int i = 0; i < files.size() - 15; i++) {
					Files.deleteIfExists(files.get(i));
				}
			} else {
				try (var logManager = reader(100000)) {
					var numbers = numbers(logManager.getLines());
					assertEquals("no line twice, in order", List.copyOf(new TreeSet<Integer>(numbers)), numbers);
				}
			}
		});
	}

	/** a request with these parameters: its class is not the same in every version of the engine */
	private static Object request(Class<?> requestClass, Map<String, String> parameters) {
		return Proxy.newProxyInstance(requestClass.getClassLoader(), new Class<?>[] { requestClass },
				(proxy, method, args) -> method.getName().equals("getParameter") ? parameters.get(args[0]) : null);
	}

	@Test(timeout = 60000)
	public void searchesKeepTheirOwnDates() throws Exception {
		var prepare = Stream.of(LogServiceHelper.class.getMethods()).filter(method -> method.getName().equals("prepareLogManager")).findFirst().get();
		var logManagers = List.of(new LogManager(), new LogManager(), new LogManager(), new LogManager());
		inThreads(logManagers.size(), 1500, thread -> {
			var text = "2026-0" + (thread + 1) + "-1" + thread + " 1" + thread + ":00:00,00" + thread;
			var logManager = logManagers.get(thread);
			logManager.setDateStart(new Date(0));
			prepare.invoke(null, request(prepare.getParameterTypes()[0], Map.of("startDate", text)), logManager,
					new LogManagerParameter[] { LogManagerParameter.startDate });
			assertEquals(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss,SSS").parse(text), logManager.getDateStart());
		});
	}

	@Test(timeout = 60000)
	public void purgeListsTheRightDates() throws Exception {
		var expected = new ArrayList<String>();
		for (int i = 0; i < 40; i++) {
			var date = new SimpleDateFormat(" yyyy-MM-dd HH:mm:ss,SSS ").parse(String.format(" 2026-01-%02d 1%d:00:00,000 ", i % 28 + 1, i / 28));
			var name = Long.toString(date.getTime(), Character.MAX_RADIX);
			Files.writeString(folder.getRoot().toPath().resolve("engine." + name + "." + name + ".log"),
					"!cems.Engine                  |" + new SimpleDateFormat(" yyyy-MM-dd HH:mm:ss,SSS ").format(date) + "| INFO  | main | x\n");
			expected.add(new SimpleDateFormat(" yyyy-MM-dd HH:mm:ss,SSS ").format(date));
		}
		Collections.sort(expected);
		var list = Stream.of(Purge.class.getDeclaredMethods()).filter(method -> method.getName().equals("getServiceResult")).findFirst().get();
		list.setAccessible(true);
		inThreads(4, 1500, thread -> {
			var document = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
			document.appendChild(document.createElement("admin"));
			list.invoke(new Purge(), request(list.getParameterTypes()[0], Map.of("action", "list_files")), document);
			var dates = new ArrayList<String>();
			var nodes = document.getElementsByTagName("date");
			for (int i = 0; i < nodes.getLength(); i++) {
				dates.add(nodes.item(i).getTextContent());
			}
			assertEquals(expected, dates);
		});
	}

	@Test
	public void purgeRefusesAWrongDate() throws Exception {
		assertThrows(ParseException.class, () -> LogManager.newDateFormat().parse(" 2026-13-01 10:00:00,000 "));
	}
}
