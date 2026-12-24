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
 * MERCHANTABILITY  or  FITNESS  FOR  A  PARTICULAR  PURPOSE.  See
 * the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program;
 * if not, see <http://www.gnu.org/licenses/>.
 */

package com.twinsoft.convertigo.beans.transactions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.twinsoft.convertigo.beans.connectors.SqlConnector;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.core.RequestableObject.RequestableThread;
import com.twinsoft.convertigo.engine.Context;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.JdbcConnectionManager;
import com.twinsoft.convertigo.engine.util.XMLUtils;

/**
 * A SQL transaction that waits for a free connection of its pool ends at its timeout, and every connection goes back to
 * the pool once, whatever the moment of the timeout.
 */
public class SqlTransactionPoolTimeoutTest {
	private static final int POOL_SIZE = 8;

	private Engine previousEngine;
	private ClassLoader previousLoader;
	private Project project;
	private SqlConnector original;
	private JdbcConnectionManager manager;
	private final List<SqlConnector> connectors = new ArrayList<>();

	@Before
	public void setUp() throws Exception {
		EnginePropertiesManager.initProperties();
		Engine.logEngine = Engine.logBeans = Engine.logContext = Engine.logDatabaseObjectManager = Engine.logStatistics =
				org.apache.log4j.Logger.getLogger("sql-pool-timeout-test");
		previousEngine = Engine.theApp;
		Engine.theApp = new Engine();
		Engine.theApp.sqlConnectionManager = manager = new JdbcConnectionManager();
		manager.init();
		project = new Project();
		project.setName("SqlPoolTimeout");
		original = new SqlConnector();
		original.setName("db");
		original.setJdbcDriverClassName("org.hsqldb.jdbcDriver");
		original.setJdbcURL("jdbc:hsqldb:mem:pooltimeout" + System.nanoTime());
		original.setJdbcUserName("SA");
		original.setJdbcMaxConnection(POOL_SIZE);
		project.add(original);
		// the pool and its driver, as in the thread of a transaction
		var first = newConnector();
		first.open();
		first.close();
		manager.removeDatabasePool(original);
		previousLoader = Thread.currentThread().getContextClassLoader();
		Thread.currentThread().setContextClassLoader(project.getProjectClassLoader());
		first.open();
		first.close();
	}

	@After
	public void tearDown() throws Exception {
		Engine.theApp.sqlConnectionManager = manager;
		manager.destroy();
		for (var connector : connectors) {
			connector.close();
		}
		Engine.theApp = previousEngine;
		Thread.currentThread().setContextClassLoader(previousLoader);
	}

	@Test(timeout = 10000)
	public void aTransactionThatWaitsForAConnectionEndsAtItsTimeout() throws Exception {
		var holders = fillPool();
		var connector = newConnector();
		var run = new Run(connector);
		run.start();
		awaitWaiting(run.thread);
		var start = System.nanoTime();
		run.expire();
		var millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
		assertTrue("the timeout waited for a connection: " + millis + " ms", millis < 2000);
		run.thread.join(2000);
		assertFalse("the expired transaction still waits", run.thread.isAlive());
		assertNull(connector.connection);
		assertFalse("the interruption goes no further than the wait", run.interrupted);

		// nothing is left behind it: a connection given back goes to the next transaction, on the same context
		var next = new Run(connector);
		next.start();
		awaitWaiting(next.thread);
		var given = holders.get(0).connection;
		holders.get(0).close();
		next.thread.join(5000);
		assertFalse(next.thread.isAlive());
		assertNull(next.failure);
		assertNotSame(given, connector.connection);
		assertFalse(connector.isClosed());
		assertEquals(POOL_SIZE, active());
	}

	/** An expired transaction that ends late does not close the connection of the next one. */
	@Test(timeout = 10000)
	public void anExpiredTransactionLeavesTheConnectorToTheNextOne() throws Exception {
		var holders = fillPool();
		var connector = newConnector();
		var run = new Run(connector);
		run.endHeld = true;
		run.start();
		awaitWaiting(run.thread);
		run.expire();
		holders.get(0).close();
		connector.open();
		var connection = connector.connection;
		run.endHeld = false;
		run.thread.join(5000);
		assertTrue(run.closed);
		assertEquals(connection, connector.connection);
		assertFalse(connection.isClosed());
		assertEquals(POOL_SIZE, active());
	}

	/** Its timeout expires just before it opens its connection: it takes a free one, but does not wait for one. */
	@Test(timeout = 10000)
	public void anExpiredTransactionDoesNotStartToWait() throws Exception {
		for (boolean full : new boolean[] {true, false}) {
			var holders = fillPool();
			if (!full) {
				holders.get(0).close();
			}
			var connector = newConnector();
			var run = new Run(connector);
			run.held = true;
			run.start();
			run.expire();
			run.held = false;
			run.thread.join(5000);
			assertFalse(run.thread.isAlive());
			assertEquals(full, run.failure != null);
			assertEquals(full, connector.connection == null);
			assertEquals(POOL_SIZE, active());
			connector.close();
			for (var holder : holders) {
				holder.close();
			}
			assertEquals(0, active());
		}
	}

	/** The connection of an expired transaction is closed: the one of the next transaction is not for it. */
	@Test(timeout = 10000)
	public void anExpiredTransactionDoesNotUseTheConnectionOfTheNextOne() throws Exception {
		var connector = newConnector();
		var run = new Run(connector);
		run.reopens = run.endHeld = true;
		run.start();
		while (!run.opened) {
			Thread.sleep(1);
		}
		run.expire();
		connector.open();
		var connection = connector.connection;
		run.reopens = false;
		run.endHeld = false;
		run.thread.join(5000);
		assertTrue(run.closed);
		assertTrue(String.valueOf(run.failure), run.failure instanceof EngineException);
		assertEquals(connection, connector.connection);
		assertFalse(connection.isClosed());
		assertEquals(1, active());
	}

	/** Its query, ended by the timeout that closes its connection, is not sent again on another one. */
	@Test(timeout = 10000)
	public void theQueryOfAnExpiredTransactionIsNotSentAgain() throws Exception {
		var sent = new AtomicInteger();
		var connector = new SqlConnector() {
			@Override
			public PreparedStatement prepareStatement(String query, SqlTransaction.SqlQueryInfos infos)
					throws java.sql.SQLException, ClassNotFoundException, EngineException {
				var statement = super.prepareStatement(query, infos);
				var used = connection;
				return (PreparedStatement) Proxy.newProxyInstance(getClass().getClassLoader(),
						new Class<?>[] {PreparedStatement.class}, (proxy, method, args) -> {
							if (method.getName().equals("execute")) {
								sent.incrementAndGet();
								while (!used.isClosed()) {
									Thread.sleep(1);
								}
								throw new java.sql.SQLException("The connection is closed", "08003");
							}
							return method.invoke(statement, args);
						});
			}
		};
		connector.setName("db");
		connector.setJdbcDriverClassName(original.getJdbcDriverClassName());
		connector.setJdbcURL(original.getJdbcURL());
		connector.setJdbcUserName("SA");
		connector.setJdbcMaxConnection(POOL_SIZE);
		connector.setParent(project);
		connectors.add(connector);
		var run = new Run(connector);
		run.transaction.setSqlQuery("VALUES (1)");
		run.transaction.setAutoCommit(SqlTransaction.AUTOCOMMIT_EACH);
		run.transaction.context.setConnector(connector);
		run.transaction.context.requestedObject = run.transaction;
		run.transaction.context.outputDocument.appendChild(run.transaction.context.outputDocument.createElement("document"));
		run.core = true;
		run.start();
		while (sent.get() == 0) {
			Thread.sleep(1);
		}
		// the thread sees the closed connection before it is asked to stop
		run.transaction.cleanup();
		run.thread.join(5000);
		assertFalse(run.thread.isAlive());
		assertEquals(1, sent.get());
		assertNull(connector.connection);
		assertEquals(0, active());
	}

	/** An aborted transaction has no timeout any more: it must not wait. */
	@Test(timeout = 10000)
	public void anAbortedTransactionNoLongerWaits() throws Exception {
		fillPool();
		var run = new Run(newConnector());
		run.start();
		awaitWaiting(run.thread);
		run.transaction.abort();
		run.thread.join(2000);
		assertFalse(run.thread.isAlive());
		assertEquals(POOL_SIZE, active());
	}

	@Test(timeout = 10000)
	public void aPoolClosedDuringTheWaitEndsTheTransaction() throws Exception {
		fillPool();
		var run = new Run(newConnector());
		run.start();
		awaitWaiting(run.thread);
		manager.removeDatabasePool(original);
		run.expire();
		run.thread.join(5000);
		assertFalse(run.thread.isAlive());
	}

	/** Timeouts at any moment of the wait, of the arrival of the connection and of the query, on a pool that stays full. */
	@Test(timeout = 30000)
	public void everyConnectionGoesBackOnceUnderLoad() throws Exception {
		assertEquals(Map.of(), load(false));
		assertEquals("every connection is back", 0, active());
		// all of them can be borrowed again, each by one context
		assertEquals(POOL_SIZE, fillPool().stream().map(c -> physical(c.connection)).distinct().count());
	}

	/** The pool is closed again and again under the same load, as when its project is loaded again or its engine stops. */
	@Test(timeout = 30000)
	public void noConnectionStaysOpenWhenThePoolIsClosedUnderLoad() throws Exception {
		var errors = load(true);
		for (var error : errors.keySet()) {
			assertTrue(error, error.startsWith("failure: "));
		}
		manager.removeDatabasePool(original);
		try (var connection = java.sql.DriverManager.getConnection(original.getJdbcURL(), "SA", "");
				var rows = connection.createStatement().executeQuery("SELECT COUNT(*) FROM INFORMATION_SCHEMA.SYSTEM_SESSIONS")) {
			rows.next();
			assertEquals("connections left open in the database", 1, rows.getInt(1));
		}
	}

	/** The transaction still waits although the pool is not full: its last connections were lost and the database is down. */
	@Test(timeout = 10000)
	public void aTransactionEndsWhenTheDatabaseGoesDownDuringItsWait() throws Exception {
		original.setSystemTablesQuery("SELECT 1 FROM INFORMATION_SCHEMA.SYSTEM_USERS");
		var holders = fillPool();
		var run = new Run(newConnector());
		run.start();
		awaitWaiting(run.thread);
		try (var admin = java.sql.DriverManager.getConnection(original.getJdbcURL(), "SA", "")) {
			admin.createStatement().execute("ALTER USER SA SET PASSWORD 'changed'");
			for (var holder : holders) {
				physical(holder.connection).close();
				holder.close();
			}
			assertEquals(0, active());
			assertTrue(run.thread.isAlive());
			run.expire();
			run.thread.join(2000);
			assertFalse(run.thread.isAlive());
		}
	}

	private Map<String, Integer> load(boolean closePool) throws Exception {
		var expired = new AtomicInteger();
		var served = new AtomicInteger();
		var errors = new ConcurrentHashMap<String, Integer>();
		Map<Object, SqlConnector> owners = new ConcurrentHashMap<>();
		var clients = Executors.newFixedThreadPool(POOL_SIZE * 5);
		var end = System.nanoTime() + TimeUnit.SECONDS.toNanos(Integer.getInteger("convertigo.test.load.seconds", 5));
		for (int i = 0; i < POOL_SIZE * 5; i++) {
			var connector = newConnector();
			clients.submit(() -> {
				var random = ThreadLocalRandom.current();
				try {
					while (System.nanoTime() < end) {
						var run = new Run(connector);
						run.owners = owners;
						run.holdMicros = random.nextInt(4000);
						run.start();
						run.thread.join(0, 1 + random.nextInt(999_999));
						if (random.nextBoolean()) {
							run.thread.join(random.nextInt(1, 30));
						}
						if (run.thread.isAlive()) {
							run.expire();
							expired.incrementAndGet();
						} else if (run.failure != null || run.used == null) {
							errors.merge("failure: " + run.failure, 1, Integer::sum);
						} else {
							served.incrementAndGet();
						}
						run.thread.join(10000);
						if (run.thread.isAlive()) {
							errors.merge("a transaction still runs", 1, Integer::sum);
						}
						if (random.nextInt(3) > 0) {
							connector.close();
						}
						if (run.shared) {
							errors.merge("a connection given to two contexts", 1, Integer::sum);
						}
					}
				} catch (Throwable e) {
					errors.merge("client: " + e, 1, Integer::sum);
				}
			});
		}
		clients.shutdown();
		while (closePool && System.nanoTime() < end) {
			Thread.sleep(50);
			synchronized (manager) {
				manager.removeDatabasePool(original);
			}
		}
		assertTrue(clients.awaitTermination(25, TimeUnit.SECONDS));
		System.out.println("expired=" + expired + " served=" + served + " errors=" + errors);
		assertTrue(expired.get() > 0 && served.get() > 0);
		for (var connector : connectors) {
			connector.close();
		}
		return errors;
	}

	private List<SqlConnector> fillPool() throws Exception {
		var holders = new ArrayList<SqlConnector>();
		for (int i = 0; i < POOL_SIZE; i++) {
			var holder = newConnector();
			holder.open();
			holders.add(holder);
		}
		assertEquals(POOL_SIZE, active());
		return holders;
	}

	private synchronized SqlConnector newConnector() throws Exception {
		var connector = original.clone();
		connector.setParent(project);
		connectors.add(connector);
		return connector;
	}

	private int active() throws Exception {
		var field = JdbcConnectionManager.class.getDeclaredField("databasePools");
		field.setAccessible(true);
		var pool = ((Map<?, ?>) field.get(manager)).values().iterator().next();
		return (Integer) pool.getClass().getMethod("getNumActive").invoke(pool);
	}

	private static Connection physical(Connection connection) {
		try {
			return connection.unwrap(org.hsqldb.jdbc.JDBCConnection.class);
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	private static boolean holds(SqlConnector connector, Object physical) {
		var connection = connector.connection;
		try {
			return connection != null && !connection.isClosed() && physical(connection) == physical;
		} catch (Exception e) {
			return false;
		}
	}

	private static void awaitWaiting(Thread thread) throws Exception {
		for (int i = 0; i < 250; i++) {
			if (thread.getState() == Thread.State.WAITING) {
				return;
			}
			Thread.sleep(20);
		}
		fail("The transaction does not wait: " + thread.getState());
	}

	/** A transaction of a context: it opens its connection, uses it, and expires as {@code RequestableObject.run} does. */
	private class Run {
		final SqlConnector connector;
		final SqlTransaction transaction = new SqlTransaction();
		final RequestableThread thread;
		volatile boolean held;
		volatile boolean endHeld;
		volatile boolean core;
		volatile boolean reopens;
		volatile boolean opened;
		volatile Throwable failure;
		volatile boolean interrupted;
		volatile boolean closed;
		volatile boolean shared;
		volatile Connection used;
		Map<Object, SqlConnector> owners;
		int holdMicros;

		Run(SqlConnector connector) throws Exception {
			this.connector = connector;
			var context = new Context("sql-pool-timeout-test");
			context.project = project;
			context.outputDocument = XMLUtils.getDefaultDocumentBuilder().newDocument();
			transaction.setName("transaction");
			transaction.setParent(connector);
			transaction.context = context;
			thread = transaction.new RequestableThread() {
				@Override
				public void run() {
					try {
						while (held) {
							Thread.sleep(1);
						}
						if (core) {
							transaction.runCore();
							return;
						}
						if (connector.isClosed()) {
							connector.open();
						}
						used = connector.connection;
						opened = true;
						if (reopens) {
							while (reopens) {
								Thread.sleep(1);
							}
							connector.prepareStatement("VALUES (1)", transaction.new SqlQueryInfos("VALUES (1)", transaction, false));
						}
						use();
					} catch (Throwable e) {
						failure = e;
						interrupted = Thread.interrupted();
						while (endHeld) {
							Thread.onSpinWait();
						}
						connector.close();
						closed = true;
					}
				}
			};
			transaction.runningThread = thread;
		}

		private void use() throws Exception {
			var connection = connector.connection;
			if (owners == null || connection == null) {
				return;
			}
			var key = physical(connection);
			var other = owners.put(key, connector);
			if (other != null && other != connector && holds(other, key)) {
				// its connector may be giving it back right now
				Thread.sleep(200);
				shared = connector.connection == connection && holds(other, key);
			}
			try (var statement = connection.createStatement();
					var rows = statement.executeQuery("VALUES (SESSION_ID())")) {
				rows.next();
			}
			TimeUnit.MICROSECONDS.sleep(holdMicros);
		}

		void start() {
			thread.start();
		}

		void expire() {
			transaction.cleanup();
			thread.bContinue = false;
		}
	}
}
