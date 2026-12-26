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

package com.twinsoft.convertigo.engine;

import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Predicate;
import java.util.logging.Logger;

import javax.naming.NamingException;

import org.apache.commons.codec.digest.DigestUtils;

import com.twinsoft.convertigo.beans.connectors.SqlConnector;
import com.twinsoft.convertigo.beans.core.Connector;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.core.RequestableObject.RequestableThread;

public class JdbcConnectionManager implements AbstractManager {

	private static final String POOL_PACKAGE = "org.apache.tomcat.dbcp.";

	private static Class<?> dataSourceCls = null;
	private static Method dataSourceClose = null;
	private static Method dataSourceSetDriverClassLoader = null;
	private static Method dataSourceSetDriverClassName = null;
	private static Method dataSourceSetUrl = null;
	private static Method dataSourceSetUsername = null;
	private static Method dataSourceSetPassword = null;
	private static Method dataSourceSetMaxActive = null;
	private static Method dataSourceSetMaxIdle = null;
	private static Method dataSourceSetValidationQuery = null;
	private static Method dataSourceSetTestOnBorrow = null;
	private static Method dataSourceSetTestOnReturn = null;
	private static Method dataSourceSetTestWhileIdle = null;
	private static Method dataSourceSetTimeBetweenEvictionRunsMillis = null;
	private static Method dataSourceSetNumTestsPerEvictionRun = null;
	private static Method dataSourceGetConnection = null;
	private static Method dataSourceGetNumActive = null;
	private static Method dataSourceGetMaxActive = null;
	private static Method dataSourceGetNumIdle = null;
	private static Method dataSourceGetMaxIdle = null;
	private static Method dataSourceGetUsername = null;
	private static Method dataSourceGetPassword = null;
	/** A connector has a pool for each database and user of its calls. The settings are a digest, that tells no password. */
	private record PoolKey(String connector, String settings) {}

	private static class PoolUse {
		private int borrowers = 0;
		private long last = 0;
	}

	private Map<PoolKey, Object> databasePools;
	private final Map<PoolKey, PoolUse> poolUses = new HashMap<>();
	private long useCount = 0;
	/** The database of the pools on HSQLDB files: the pool itself tells its URL only once its first connection is over. */
	private final Map<Object, String> hsqldbFiles = new WeakHashMap<>();
	private final String digestSalt = UUID.randomUUID().toString();
	private Set<String> driversLoaded;
	
	/** By connector, that takes one connection at a time. */
	private final Map<SqlConnector, Borrowing> borrowings = Collections.synchronizedMap(new IdentityHashMap<>());

	public JdbcConnectionManager() {
	}

	public void init() throws EngineException {
		databasePools = new HashMap<>(2048);
		driversLoaded = new HashSet<>();
		try {
			try {
				dataSourceCls = Class.forName("org.apache.tomcat.dbcp.dbcp2.BasicDataSource");
				dataSourceSetMaxActive = dataSourceCls.getMethod("setMaxTotal", int.class);
				dataSourceGetMaxActive = dataSourceCls.getMethod("getMaxTotal");
			} catch (ClassNotFoundException e) {
				dataSourceCls = Class.forName("org.apache.tomcat.dbcp.dbcp.BasicDataSource");
				dataSourceSetMaxActive = dataSourceCls.getMethod("setMaxActive", int.class);
				dataSourceGetMaxActive = dataSourceCls.getMethod("getMaxActive");
			}
			dataSourceClose = dataSourceCls.getMethod("close");
			dataSourceSetDriverClassLoader = dataSourceCls.getMethod("setDriverClassLoader", ClassLoader.class);
			dataSourceSetMaxIdle = dataSourceCls.getMethod("setMaxIdle", int.class);
			dataSourceSetDriverClassName = dataSourceCls.getMethod("setDriverClassName", String.class);
			dataSourceSetUrl = dataSourceCls.getMethod("setUrl", String.class);
			dataSourceSetUsername = dataSourceCls.getMethod("setUsername", String.class);
			dataSourceSetPassword = dataSourceCls.getMethod("setPassword", String.class);
			dataSourceSetValidationQuery = dataSourceCls.getMethod("setValidationQuery", String.class);
			dataSourceSetTestOnBorrow = dataSourceCls.getMethod("setTestOnBorrow", boolean.class);
			dataSourceSetTestOnReturn = dataSourceCls.getMethod("setTestOnReturn", boolean.class);
			dataSourceSetTestWhileIdle = dataSourceCls.getMethod("setTestWhileIdle", boolean.class);
			dataSourceSetTimeBetweenEvictionRunsMillis = dataSourceCls.getMethod("setTimeBetweenEvictionRunsMillis", long.class);
			dataSourceSetNumTestsPerEvictionRun = dataSourceCls.getMethod("setNumTestsPerEvictionRun", int.class);
			
			dataSourceGetConnection = dataSourceCls.getMethod("getConnection");
			dataSourceGetNumActive = dataSourceCls.getMethod("getNumActive");
			dataSourceGetNumIdle = dataSourceCls.getMethod("getNumIdle");
			dataSourceGetMaxIdle = dataSourceCls.getMethod("getMaxIdle");
			dataSourceGetUsername = dataSourceCls.getMethod("getUsername");
			dataSourceGetPassword = dataSourceCls.getMethod("getPassword");
			Engine.logEngine.info("(JdbcConnectionManager) Init done"); 
		} catch (Exception e) {
			Engine.logEngine.error("(JdbcConnectionManager) Init failed", e); 
		}
	}
	
	public void destroy() throws EngineException {
		Map<PoolKey, Object> pools;
		synchronized (this) {
			pools = takePools(key -> true);
			closeHsqldbFiles(pools);
			databasePools = null;
		}
		pools.forEach(this::closePool);
	}

	/** Closes the pools of a connector, for all its databases and users. The connections in use are closed at their return. */
	public void removeDatabasePool(SqlConnector connector) {
		var name = connector.getQName();
		Map<PoolKey, Object> pools;
		synchronized (this) {
			pools = takePools(key -> key.connector().equals(name));
			closeHsqldbFiles(pools);
		}
		pools.forEach(this::closePool);
	}

	/** Called with the lock of this manager. */
	private Map<PoolKey, Object> takePools(Predicate<PoolKey> filter) {
		var pools = new HashMap<PoolKey, Object>();
		if (databasePools != null) {
			databasePools.forEach((key, pool) -> {
				if (filter.test(key)) {
					pools.put(key, pool);
				}
			});
			databasePools.keySet().removeAll(pools.keySet());
			poolUses.entrySet().removeIf(entry -> pools.containsKey(entry.getKey()) && entry.getValue().borrowers == 0);
		}
		return pools;
	}

	private void closePool(PoolKey key, Object pool) {
		Engine.logEngine.debug("[SqlConnectionManager] Closing datasource '" + key.connector() + "'...");
		try {
			dataSourceClose.invoke(pool);
			Engine.logEngine.debug("[SqlConnectionManager] Datasource '" + key.connector() + "' closed.");
		} catch (Exception e) {
			Engine.logEngine.debug("[SqlConnectionManager] Datasource '" + key.connector() + "' close failure ! ");
		}
	}

	/**
	 * Closes the pools on HSQLDB files, and removes them from these ones. Called with the lock of this manager: no other
	 * pool opens the files until they are released.
	 */
	private void closeHsqldbFiles(Map<PoolKey, Object> pools) {
		var shutDown = new HashSet<String>();
		pools.entrySet().removeIf(entry -> {
			var url = hsqldbFiles.get(entry.getValue());
			if (url == null) {
				return false;
			}
			// once: it would open the database again, and not every user may shut it down
			if (!shutDown.contains(url) && shutdownHsqldbFile(entry.getKey().connector(), url, entry.getValue())) {
				shutDown.add(url);
			}
			closePool(entry.getKey(), entry.getValue());
			return true;
		});
	}

	/**
	 * Shuts down the HSQLDB file database of a pool being closed: SqlConnector leaves a pooled one open between
	 * transactions, and its files must be released before a new version of the project replaces them.
	 * ifexists: a database whose files are already gone is not created again.
	 */
	private boolean shutdownHsqldbFile(String poolKey, String jdbcURL, Object pool) {
		try {
			String user = (String) dataSourceGetUsername.invoke(pool);
			String url = jdbcURL + ";ifexists=true";
			try (Connection connection = user == null || user.isEmpty() ? DriverManager.getConnection(url)
					: DriverManager.getConnection(url, user, (String) dataSourceGetPassword.invoke(pool));
					Statement statement = connection.createStatement()) {
				statement.execute("SHUTDOWN");
			}
			Engine.logEngine.debug("[SqlConnectionManager] HSQLDB database of '" + poolKey + "' shut down.");
			return true;
		} catch (Exception e) {
			Engine.logEngine.debug("[SqlConnectionManager] HSQLDB database of '" + poolKey + "' not shut down: " + e.getMessage());
			return false;
		}
	}

	/**
	 * Closes the pools of the SQL connectors of an unloaded version of a project: the next
	 * version reuses the same keys and would otherwise keep the previous connection settings.
	 */
	public void removeDatabasePools(Project project) {
		if (databasePools == null) {
			return;
		}
		for (Connector connector : project.getConnectorsList()) {
			if (connector instanceof SqlConnector sqlConnector) {
				removeDatabasePool(sqlConnector);
			}
		}
	}

	private Object addDatabasePool(SqlConnector connector, PoolKey key) throws Exception {
		Engine.logEngine.debug("(JdbcConnectionManager) Creating a new pool");
		
		Object pool = dataSourceCls.getConstructor().newInstance();
		
		ClassLoader cl = Thread.currentThread().getContextClassLoader();
		dataSourceSetDriverClassLoader.invoke(pool, cl);
		dataSourceSetDriverClassName.invoke(pool, connector.getJdbcDriverClassName());
		
		String jdbcURL = connector.getRealJdbcURL(); // logged by the connector
		dataSourceSetUrl.invoke(pool, jdbcURL);

		String user = connector.getRealJdbcUserName();
		Engine.logEngine.debug("(JdbcConnectionManager) User: " + user);
		dataSourceSetUsername.invoke(pool, user);

		String password = connector.getRealJdbcUserPassword();
		dataSourceSetPassword.invoke(pool, password);

		// A live context can keep its connection, so preserve the historical capacity of eight.
		int maxConnections = getMaxConnections(connector);
		Engine.logEngine.debug("(JdbcConnectionManager) maxConnections: " + maxConnections);
		dataSourceSetMaxActive.invoke(pool, maxConnections);
		dataSourceSetMaxIdle.invoke(pool, maxConnections);

		/* Database query to list tables
			*JDBC Drivers
			SQLSERVER	:	SELECT * FROM INFORMATION_SCHEMA.TABLES
			MYSQL		:	SELECT * FROM INFORMATION_SCHEMA.TABLES | SHOW TABLES
			DB2			:	SELECT * FROM SYSCAT.TABLES
			ORACLE		: 	SELECT * FROM ALL_TABLES
			POSTGRES	:	SELECT * FROM pg_tables
			HSQLDB		:	SELECT * FROM INFORMATION_SCHEMA.SYSTEM_TABLES
			
			*JDBC-ODBC Bridge
			DHARMA SDK	: 	SELECT * FROM DHARMA.SYSTABLES | SELECT * FROM SYSTABLES
		 */
	
		String query = connector.getSystemTablesQuery();
		if (query.equals("")) {
			String jdbcDriverClassName = connector.getJdbcDriverClassName();
			/* SQLSERVER (limit to 1 row)*/
			if ("net.sourceforge.jtds.jdbc.Driver".equals(jdbcDriverClassName))
				query = "SELECT TOP 1 * FROM INFORMATION_SCHEMA.TABLES";
			/* MYSQL or MariaDB (limit to 1 row)*/
			else if ("com.mysql.jdbc.Driver".equals(jdbcDriverClassName) ||
					"com.mysql.cj.jdbc.Driver".equals(jdbcDriverClassName) ||
					"org.mariadb.jdbc.Driver".equals(jdbcDriverClassName))
				query = "SELECT * FROM INFORMATION_SCHEMA.TABLES LIMIT 1";
			/* HSQLDB (limit to 1 row)*/
			else if ("org.hsqldb.jdbcDriver".equals(jdbcDriverClassName))
				query = "SELECT TOP 1 * FROM INFORMATION_SCHEMA.SYSTEM_TABLES";
			/* DB2 (limit to 1 row)*/
			else if ("com.ibm.db2.jcc.DB2Driver".equals(jdbcDriverClassName))
				query = "SELECT * FROM SYSCAT.TABLES FETCH FIRST 1 ROWS";
			/* AS400 (limit to 1 row)*/
			else if ("com.ibm.as400.access.AS400JDBCDriver".equals(jdbcDriverClassName))
				query = "SELECT * FROM SYSIBM.SQLSCHEMAS FETCH FIRST 1 ROWS ONLY";
			/* ORACLE (limit 1 row) */
			else if ("oracle.jdbc.driver.OracleDriver".equals(jdbcDriverClassName))
				query = "SELECT 1 FROM DUAL";//"SELECT * FROM ALL_TABLES WHERE ROWNUM <= 1";
			/* Initialize the query by default with no limitation on returned resultset */
			else {
				query = "SELECT 1 AS dbcp_connection_test";
//				query = "SELECT * FROM INFORMATION_SCHEMA.TABLES";
			}
		}
		Engine.logEngine.debug("(JdbcConnectionManager) SQL validation query: " + query);
		dataSourceSetValidationQuery.invoke(pool, query);

		boolean testOnBorrow = connector.getTestOnBorrow();
		Engine.logEngine.debug("(JdbcConnectionManager) testOnBorrow=" + testOnBorrow);
		dataSourceSetTestOnBorrow.invoke(pool, testOnBorrow);
		
		dataSourceSetTestOnReturn.invoke(pool, true);
		dataSourceSetTestWhileIdle.invoke(pool, true);
		
		long timeBetweenEvictionRunsMillis = connector.getIdleConnectionTestTime() * 1000;
		Engine.logEngine.debug("(JdbcConnectionManager) Time between eviction runs millis: " + timeBetweenEvictionRunsMillis);
		dataSourceSetTimeBetweenEvictionRunsMillis.invoke(pool, timeBetweenEvictionRunsMillis);
		
		dataSourceSetNumTestsPerEvictionRun.invoke(pool, 3);
		
		if (jdbcURL.startsWith("jdbc:hsqldb:file:")) {
			hsqldbFiles.put(pool, jdbcURL);
		}
		databasePools.put(key, pool);
		Engine.logEngine.debug("(JdbcConnectionManager) Pool added");

		return pool;
	}

	private static int getMaxConnections(SqlConnector connector) {
		return Math.max(8, connector.getJdbcMaxConnection());
	}

	/** The pool of the database and of the user of this connector, in use until releasePool. */
	private Object usePool(SqlConnector connector, PoolKey key) throws Exception {
		Object pool;
		Map<PoolKey, Object> unused;
		synchronized (this) {
			pool = databasePools.get(key);
			var isNew = pool == null;
			Engine.logEngine.debug("(JdbcConnectionManager) returning " + (isNew ? "new" : "existing") + " pool");
			if (isNew) {
				pool = addDatabasePool(connector, key);
			}
			var use = poolUses.computeIfAbsent(key, k -> new PoolUse());
			use.borrowers++;
			use.last = ++useCount;
			// also for an existing pool: those of a burst were in use when the last one was added
			unused = takeUnusedPools(key.connector(), getMaxConnections(connector));
		}
		unused.forEach(this::closePool);
		return pool;
	}

	private synchronized void releasePool(PoolKey key) {
		var use = poolUses.get(key);
		use.borrowers--;
		if (use.borrowers == 0 && (databasePools == null || !databasePools.containsKey(key))) {
			poolUses.remove(key);
		}
	}

	/**
	 * A connector whose calls use many databases keeps as many unused pools as a pool has connections, the last used
	 * ones. A pool with a connection in use, or that is about to give one, stays open.
	 */
	private Map<PoolKey, Object> takeUnusedPools(String connector, int max) {
		var keys = new ArrayList<PoolKey>();
		databasePools.forEach((key, pool) -> {
			if (key.connector().equals(connector) && poolUses.get(key).borrowers == 0 && !hasConnectionInUse(pool)) {
				keys.add(key);
			}
		});
		if (keys.size() <= max) {
			return Map.of();
		}
		keys.sort(Comparator.comparingLong(key -> poolUses.get(key).last));
		var unused = new HashMap<PoolKey, Object>();
		for (var key : keys.subList(0, keys.size() - max)) {
			unused.put(key, databasePools.remove(key));
			poolUses.remove(key);
		}
		// the files that another pool still uses stay open
		var used = new HashSet<String>();
		for (var pool : databasePools.values()) {
			used.add(hsqldbFiles.get(pool));
		}
		var files = new HashMap<>(unused);
		files.values().removeIf(pool -> hsqldbFiles.get(pool) == null || used.contains(hsqldbFiles.get(pool)));
		unused.keySet().removeAll(files.keySet());
		closeHsqldbFiles(files);
		return unused;
	}

	private static boolean hasConnectionInUse(Object pool) {
		try {
			return (Integer) dataSourceGetNumActive.invoke(pool) > 0;
		} catch (Exception e) {
			return true;
		}
	}

	private PoolKey getKey(SqlConnector connector) {
		return new PoolKey(connector.getQName(), DigestUtils.sha256Hex(String.join("\n", digestSalt, connector.getRealJdbcURL(),
				String.valueOf(connector.getRealJdbcUserName()), String.valueOf(connector.getRealJdbcUserPassword()))));
	}
	
	/** A thread that takes a connection from a pool, and waits for it when all of them are in use. */
	private static class Borrowing {
		private final Thread thread = Thread.currentThread();
		private boolean interrupted = false;
		private boolean over = false;

		/** The pool itself waits, not a driver: an interrupted driver could close its connection or its database. */
		private boolean isWaiting() {
			if (thread.getState() != Thread.State.WAITING) {
				return false;
			}
			for (var frame : thread.getStackTrace()) {
				var name = frame.getClassName();
				if (!name.startsWith("java.") && !name.startsWith("jdk.")) {
					return name.startsWith(POOL_PACKAGE);
				}
			}
			return false;
		}

		/** Ends the wait of the thread, now or if it is about to start. */
		private synchronized void endWait() {
			try {
				while (!over) {
					if (isWaiting()) {
						interrupted = true;
						thread.interrupt();
					}
					wait(20);
				}
			} catch (InterruptedException e) {
				// nobody interrupts this thread
			}
		}

		void startEndWait() {
			var ender = new Thread(this::endWait, "End of the wait of " + thread.getName());
			ender.setDaemon(true);
			ender.start();
		}

		/** The interruption goes no further than the wait. */
		synchronized void end() {
			over = true;
			notifyAll();
			if (interrupted) {
				Thread.interrupted();
			}
		}
	}

	/** A transaction that is over does not wait for a connection. It can still take a free one, for its late handlers. */
	private Connection borrowConnection(SqlConnector connector, Object pool) throws Exception {
		var borrowing = new Borrowing();
		// known before the check: the end of the transaction either finds it, or is seen here
		borrowings.put(connector, borrowing);
		try {
			if (Thread.currentThread() instanceof RequestableThread thread
					&& (thread.timedOutConnector == connector || !thread.bContinue)) {
				borrowing.startEndWait();
			}
			return (Connection) dataSourceGetConnection.invoke(pool);
		} finally {
			borrowings.remove(connector);
			borrowing.end();
		}
	}

	/** Ends the wait of a connector for a free connection of its pool. */
	public void endWait(SqlConnector connector) {
		var borrowing = borrowings.get(connector);
		if (borrowing != null) {
			borrowing.startEndWait();
		}
	}

	public Connection getConnection(SqlConnector connector) throws Exception {
		Connection connection;
		Engine.logEngine.debug("(JdbcConnectionManager) Trying to get a SQL connection...");
		
		if ((connection = connector.getJNDIConnection()) != null) {
			Engine.logEngine.debug("(JdbcConnectionManager) getJNDIConnection for "
					+ connector.getProject().getName() + "." + connector.getName());
		} else {
			// Attempt to load the database driver
			String jdbcDriverClassName = connector.getJdbcDriverClassName();
			Engine.logEngine.debug("(JdbcConnectionManager) JDBC driver: " + jdbcDriverClassName);
			try {
				checkDriverLoaded(jdbcDriverClassName);
			} catch (ClassNotFoundException e) {
				throw e;
			} catch (SQLException e) {
				throw e;
			} catch (NamingException e) {
				throw e;
			}catch (Exception e) {
				throw new ClassNotFoundException("Failed to load the JDBC driver: " + jdbcDriverClassName, e);
			}

			Engine.logEngine.debug("(JdbcConnectionManager) JDBC driver loaded");
			if (connector.getConnectionPool()) {
				Engine.logEngine.debug("(JdbcConnectionManager) getConnection for "
						+ connector.getProject().getName() + "." + connector.getName());

				var key = getKey(connector);
				Object pool = usePool(connector, key);
				try {
					Engine.logEngine.debug("(JdbcConnectionManager) pool = " + pool);
					Engine.logEngine.debug("(JdbcConnectionManager)    active connection(s): " + dataSourceGetNumActive.invoke(pool) + "/" + dataSourceGetMaxActive.invoke(pool));
					Engine.logEngine.debug("(JdbcConnectionManager)    idle connection(s):   " + dataSourceGetNumIdle.invoke(pool) + "/" + dataSourceGetMaxIdle.invoke(pool));

					connection = borrowConnection(connector, pool);
					Engine.logEngine.debug("(JdbcConnectionManager) pooled connection = " + connection);
					Engine.logEngine.debug("(JdbcConnectionManager)    active connection(s): " + dataSourceGetNumActive.invoke(pool) + "/" + dataSourceGetMaxActive.invoke(pool));
					Engine.logEngine.debug("(JdbcConnectionManager)    idle connection(s):   " + dataSourceGetNumIdle.invoke(pool) + "/" + dataSourceGetMaxIdle.invoke(pool));
				} finally {
					releasePool(key);
				}
			} else {

				String jdbcURL = connector.getRealJdbcURL(); // logged by the connector
				String user = connector.getRealJdbcUserName();
				Engine.logEngine.debug("(JdbcConnectionManager) User: " + user);
				String password = connector.getRealJdbcUserPassword();

				if ("".equals(user)) {
					Engine.logEngine.debug("(JdbcConnectionManager) Anonymous connection requested");
					connection = DriverManager.getConnection(jdbcURL);
				}
				else {
					Engine.logEngine.debug("(JdbcConnectionManager) Non anonymous connection requested");
					connection = DriverManager.getConnection(
							jdbcURL,
							user,
							password);
				}

				Engine.logEngine.debug("(JdbcConnectionManager) non pooled connection = " + connection);
			}
		}
		return connection;
	}
	
	private void checkDriverLoaded(String jdbcDriverClassName) throws Exception {
		synchronized (driversLoaded) {
			if (!driversLoaded.contains(jdbcDriverClassName)) {
				ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
				Driver d = (Driver) classLoader.loadClass(jdbcDriverClassName).getDeclaredConstructor().newInstance();
				DriverManager.registerDriver(new DriverShim(d));
				driversLoaded.add(jdbcDriverClassName);
			}
		}
	}
	
	private class DriverShim implements Driver {
		private Driver driver;
		DriverShim(Driver d) {
			this.driver = d;
		}
		public boolean acceptsURL(String u) throws SQLException {
			return this.driver.acceptsURL(u);
		}
		public Connection connect(String u, Properties p) throws SQLException {
			return this.driver.connect(u, p);
		}
		public int getMajorVersion() {
			return this.driver.getMajorVersion();
		}
		public int getMinorVersion() {
			return this.driver.getMinorVersion();
		}
		public DriverPropertyInfo[] getPropertyInfo(String u, Properties p) throws SQLException {
			return this.driver.getPropertyInfo(u, p);
		}
		public boolean jdbcCompliant() {
			return this.driver.jdbcCompliant();
		}
		@Override
		public Logger getParentLogger() throws SQLFeatureNotSupportedException {
			return this.driver.getParentLogger();
		}
	}
}
