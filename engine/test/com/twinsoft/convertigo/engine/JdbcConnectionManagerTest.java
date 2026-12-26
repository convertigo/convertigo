/* Copyright (c) 2001-2026 Convertigo SA.
 * Licensed under the GNU Affero General Public License, version 3 or later.
 */
package com.twinsoft.convertigo.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.twinsoft.convertigo.beans.connectors.SqlConnector;
import com.twinsoft.convertigo.beans.core.Project;

public class JdbcConnectionManagerTest {
	private Engine previousEngine;
	private Logger previousEngineLogger;
	private Logger previousBeansLogger;
	private Logger previousDatabaseLogger;
	private SqlConnector connector;
	private JdbcConnectionManager manager;

	@Before
	public void setUp() throws Exception {
		previousEngine = Engine.theApp;
		previousEngineLogger = Engine.logEngine;
		previousBeansLogger = Engine.logBeans;
		previousDatabaseLogger = Engine.logDatabaseObjectManager;
		EnginePropertiesManager.initProperties();
		Engine.logEngine = Engine.logBeans = Engine.logDatabaseObjectManager = Logger.getLogger(getClass());
		Engine.theApp = new Engine();
		Engine.theApp.sqlConnectionManager = manager = new JdbcConnectionManager();
		manager.init();
		var project = new Project();
		project.setName("HsqlPoolLimit");
		connector = new SqlConnector();
		connector.setName("db");
		connector.setJdbcDriverClassName("org.hsqldb.jdbcDriver");
		connector.setJdbcURL("jdbc:hsqldb:mem:poolLimit;shutdown=true");
		connector.setJdbcUserName("sa");
		project.add(connector);
	}

	@After
	public void tearDown() throws Exception {
		try {
			if (manager != null) {
				manager.destroy();
			}
		} finally {
			Engine.theApp = previousEngine;
			Engine.logEngine = previousEngineLogger;
			Engine.logBeans = previousBeansLogger;
			Engine.logDatabaseObjectManager = previousDatabaseLogger;
		}
	}

	@Test
	public void allowsAndReusesTwentyConcurrentConnections() throws Exception {
		connector.setJdbcMaxConnection(20);
		var firstBurst = borrowSessions(20, true);
		assertEquals(20, firstBurst.size());
		assertEquals(firstBurst, borrowSessions(20, false));
	}

	@Test
	public void valuesBelowEightPreserveTheHistoricalCapacity() throws Exception {
		for (int limit : new int[] {1, 0, -5}) {
			connector.setJdbcMaxConnection(limit);
			assertEquals(8, borrowSessions(8, true).size());
		}
	}

	/** A call takes its connection after another one has changed the connection string: each has its own database. */
	@Test
	public void eachCallHasTheDatabaseOfItsConnectionString() throws Exception {
		var urls = new String[] {null, "jdbc:hsqldb:mem:poolFirst", "jdbc:hsqldb:mem:poolSecond", null};
		for (int round = 0; round < 3; round++) {
			var borrowers = new ArrayList<SqlConnector>();
			for (var url : urls) {
				borrowers.add(newBorrower(url));
			}
			for (int i = urls.length - 1; i >= 0; i--) {
				borrowers.get(i).open();
			}
			for (int i = 0; i < urls.length; i++) {
				var expected = urls[i] == null ? connector.getJdbcURL() : urls[i];
				assertEquals(expected.toLowerCase(), borrowers.get(i).connection.getMetaData().getURL().toLowerCase());
				borrowers.get(i).close();
			}
		}
		assertEquals("a pool for each database", 3, pools().size());
		var copy = newBorrower(null);
		copy.setJdbcMaxConnection(12);
		assertEquals("a changed property closes them all", 0, pools().size());
	}

	@Test
	public void eachCallHasItsUserAndItsPassword() throws Exception {
		var url = "jdbc:hsqldb:mem:poolUsers";
		var admin = newBorrower(url);
		admin.open();
		execute(admin, "CREATE USER \"one\" PASSWORD 'secretOne'");
		execute(admin, "CREATE USER \"two\" PASSWORD 'secretTwo'");
		var one = newBorrower(url + "?user=one&password=secretOne");
		var two = newBorrower(url + "?user=two&password=secretTwo");
		two.open();
		one.open();
		assertEquals("one", user(one));
		assertEquals("two", user(two));
		one.close();
		two.close();
		// the connections of a user are not given to a call that does not know its password
		var wrong = newBorrower(url + "?user=one&password=wrong");
		assertThrows(EngineException.class, wrong::open);
		one = newBorrower(url + "?user=one&password=secretOne");
		one.open();
		assertEquals("one", user(one));
		one.close();
		execute(admin, "ALTER USER \"one\" SET PASSWORD 'secretNew'");
		one = newBorrower(url + "?user=one&password=secretNew");
		one.open();
		assertEquals("one", user(one));
		one.close();
		admin.close();
		assertFalse(pools().keySet().toString(), pools().keySet().toString().contains("secret"));
	}

	@Test
	public void theUnusedPoolsOfAConnectorAreFewAndThoseInUseStayOpen() throws Exception {
		connector.setJdbcMaxConnection(8);
		var kept = newBorrower("jdbc:hsqldb:mem:poolKept");
		kept.open();
		execute(kept, "CREATE TABLE T (N INTEGER)");
		kept.connection.setAutoCommit(false);
		execute(kept, "INSERT INTO T VALUES (1)");
		var other = new SqlConnector();
		other.setName("other");
		other.setJdbcDriverClassName("org.hsqldb.jdbcDriver");
		other.setJdbcURL("jdbc:hsqldb:mem:poolOther");
		other.setJdbcUserName("sa");
		connector.getProject().add(other);
		other.open();
		other.close();
		for (int i = 0; i < 40; i++) {
			var borrower = newBorrower("jdbc:hsqldb:mem:poolMany" + i % 20);
			borrower.open();
			borrower.close();
			assertTrue(pools().size() + " pools", pools().size() <= 11);
		}
		// 8 unused ones, the last added one, the one in use and that of the other connector
		assertEquals(11, pools().size());
		kept.connection.commit();
		assertEquals(1, rows(kept));
		var last = newBorrower("jdbc:hsqldb:mem:poolMany19");
		var before = Map.copyOf(pools());
		last.open();
		last.close();
		assertEquals("the last ones are used again", before, pools());
		kept.close();
		manager.removeDatabasePools(connector.getProject());
		assertEquals("all of them are closed with their project", 0, pools().size());
	}

	@Test
	public void theUnusedPoolsOfABurstAreClosedByTheNextCall() throws Exception {
		connector.setJdbcMaxConnection(8);
		var burst = new ArrayList<SqlConnector>();
		for (int i = 0; i < 16; i++) {
			var borrower = newBorrower("jdbc:hsqldb:mem:poolBurst" + i);
			borrower.open();
			burst.add(borrower);
		}
		assertEquals("all of them are in use", 16, pools().size());
		burst.forEach(SqlConnector::close);
		var next = newBorrower("jdbc:hsqldb:mem:poolBurst15");
		next.open();
		assertEquals("8 unused ones and the one in use", 9, pools().size());
		next.close();
	}

	@Test
	public void aConnectorWithOneDatabaseKeepsItsPool() throws Exception {
		borrowSessions(8, false);
		var pool = pools().values().iterator().next();
		for (int i = 0; i < 20; i++) {
			assertEquals(8, borrowSessions(8, false).size());
			assertEquals(1, pools().size());
			assertSame(pool, pools().values().iterator().next());
		}
	}

	/** Its first connection waits, as that of a server that does not answer. */
	public static final class SilentDriver extends org.hsqldb.jdbc.JDBCDriver {
		static final CountDownLatch reached = new CountDownLatch(1);
		static final CountDownLatch answered = new CountDownLatch(1);

		@Override public java.sql.Connection connect(String url, java.util.Properties info) throws SQLException {
			reached.countDown();
			try {
				answered.await();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			return super.connect(url, info);
		}
	}

	@Test(timeout = 20000)
	public void aServerThatDoesNotAnswerHoldsNoOtherConnector() throws Exception {
		var silent = new SqlConnector();
		silent.setName("silent");
		silent.setJdbcDriverClassName(SilentDriver.class.getName());
		silent.setJdbcURL("jdbc:hsqldb:mem:poolSilent");
		silent.setJdbcUserName("sa");
		connector.getProject().add(silent);
		var executor = Executors.newFixedThreadPool(3);
		try {
			var first = executor.submit(() -> {
				silent.open();
				silent.close();
				return null;
			});
			SilentDriver.reached.await();
			// more databases than the kept pools, then the removal of the pools of the project
			executor.submit(() -> {
				for (int i = 0; i < 12; i++) {
					var borrower = newBorrower("jdbc:hsqldb:mem:poolBeside" + i);
					borrower.open();
					borrower.close();
				}
				return null;
			}).get(5, TimeUnit.SECONDS);
			executor.submit(() -> manager.removeDatabasePool(silent));
			Thread.sleep(200);
			executor.submit(() -> {
				var borrower = newBorrower("jdbc:hsqldb:mem:poolBeside");
				borrower.open();
				borrower.close();
				return null;
			}).get(5, TimeUnit.SECONDS);
			assertFalse(first.isDone());
		} finally {
			SilentDriver.answered.countDown();
			executor.shutdown();
			assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
		}
	}

	private Map<?, ?> pools() throws Exception {
		var field = JdbcConnectionManager.class.getDeclaredField("databasePools");
		field.setAccessible(true);
		return (Map<?, ?>) field.get(manager);
	}

	private static void execute(SqlConnector borrower, String sql) throws SQLException {
		try (var statement = borrower.connection.createStatement()) {
			statement.execute(sql);
		}
	}

	private static String user(SqlConnector borrower) throws SQLException {
		try (var statement = borrower.connection.createStatement(); var result = statement.executeQuery("VALUES (CURRENT_USER)")) {
			result.next();
			return result.getString(1);
		}
	}

	private static int rows(SqlConnector borrower) throws SQLException {
		try (var statement = borrower.connection.createStatement(); var result = statement.executeQuery("SELECT COUNT(*) FROM T")) {
			result.next();
			return result.getInt(1);
		}
	}

	/** The copy of a context, for a call with this connection string. */
	private SqlConnector newBorrower(String url) throws CloneNotSupportedException {
		var borrower = newBorrower();
		if (url != null) {
			borrower.setOverJdbcURL(url);
		}
		return borrower;
	}

	private Set<Long> borrowSessions(int count, boolean checkLimit) throws Exception {
		var executor = Executors.newFixedThreadPool(2);
		try {
			var result = executor.submit(() -> {
				var borrowers = new ArrayList<SqlConnector>();
				try {
					Set<Long> sessions = new HashSet<>();
					for (int i = 0; i < count; i++) {
						var borrower = newBorrower();
						borrowers.add(borrower);
						borrower.open();
						try (var statement = borrower.connection.createStatement();
								var rows = statement.executeQuery("VALUES (SESSION_ID())")) {
							assertTrue(rows.next());
							sessions.add(rows.getLong(1));
						}
					}
					if (checkLimit) {
						var started = new CountDownLatch(1);
						var waiting = executor.submit(() -> {
							var borrower = newBorrower();
							started.countDown();
							try {
								borrower.open();
							} finally {
								borrower.close();
							}
							return null;
						});
						assertTrue("Extra borrower did not start", started.await(2, TimeUnit.SECONDS));
						try {
							waiting.get(250, TimeUnit.MILLISECONDS);
							fail("Borrowed a connection beyond the pool limit of " + count);
						} catch (TimeoutException expected) {
							borrowers.get(0).close();
						}
						waiting.get(2, TimeUnit.SECONDS);
					}
					return sessions;
				} finally {
					for (var borrower : borrowers) {
						borrower.close();
					}
				}
			});
			try {
				return result.get(5, TimeUnit.SECONDS);
			} catch (TimeoutException e) {
				throw new AssertionError("Could not borrow " + count + " connections without returning any", e);
			}
		} finally {
			executor.shutdownNow();
			assertTrue("Connection borrowing thread did not stop", executor.awaitTermination(5, TimeUnit.SECONDS));
		}
	}

	private SqlConnector newBorrower() throws CloneNotSupportedException {
		var borrower = connector.clone();
		borrower.setParent(connector.getProject());
		return borrower;
	}
}
