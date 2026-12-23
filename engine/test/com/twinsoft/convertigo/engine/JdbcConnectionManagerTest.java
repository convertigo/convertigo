/* Copyright (c) 2001-2026 Convertigo SA.
 * Licensed under the GNU Affero General Public License, version 3 or later.
 */
package com.twinsoft.convertigo.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.ArrayList;
import java.util.HashSet;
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
