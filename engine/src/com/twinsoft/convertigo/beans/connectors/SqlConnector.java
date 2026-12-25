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

package com.twinsoft.convertigo.beans.connectors;

import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.net.MalformedURLException;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import javax.naming.NamingException;
import javax.sql.DataSource;

import org.w3c.dom.Document;
import org.w3c.dom.Element;

import com.twinsoft.api.Session;
import com.twinsoft.convertigo.beans.core.Connector;
import com.twinsoft.convertigo.beans.core.ConnectorEvent;
import com.twinsoft.convertigo.beans.core.RequestableObject.RequestableThread;
import com.twinsoft.convertigo.beans.core.Transaction;
import com.twinsoft.convertigo.beans.transactions.SqlTransaction;
import com.twinsoft.convertigo.beans.transactions.SqlTransaction.SqlQueryInfos;
import com.twinsoft.convertigo.beans.variables.RequestableVariable;
import com.twinsoft.convertigo.engine.Context;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.KeyExpiredException;
import com.twinsoft.convertigo.engine.MaxCvsExceededException;
import com.twinsoft.convertigo.engine.enums.Parameter;
import com.twinsoft.convertigo.engine.enums.Visibility;
import com.twinsoft.convertigo.engine.servlets.EngineServlet;
import com.twinsoft.convertigo.engine.sqlcrud.CrudSqlValue;
import com.twinsoft.convertigo.engine.sqlcrud.SqlColumnInfo;
import com.twinsoft.convertigo.engine.sqlcrud.SqlCrudQuery;
import com.twinsoft.convertigo.engine.sqlcrud.SqlTableIdentity;
import com.twinsoft.convertigo.engine.sqlcrud.SqlTableInfo;
import com.twinsoft.convertigo.engine.util.GenericUtils;
import com.twinsoft.convertigo.engine.util.PropertiesUtils;
import com.twinsoft.convertigo.engine.util.StringUtils;
import com.twinsoft.convertigo.engine.util.VersionUtils;
import com.twinsoft.convertigo.engine.util.XMLUtils;
import com.twinsoft.tas.KeyManager;
import com.twinsoft.util.StringEx;

public class SqlConnector extends Connector {

	private static final long serialVersionUID = -8541954462382010491L;

	/** The database connection. */
	transient public Connection connection = null;
	transient private java.lang.ref.Cleaner.Cleanable connectionCleanable;

	/** The transactions that run on this connector: one may go on after its timeout. */
	transient public AtomicInteger runningTransactions = new AtomicInteger();

	/** Changes made without auto-commit wait for a COMMIT or a ROLLBACK on this connection. */
	transient public volatile boolean transactionOpen = false;

	/** The running transaction has changes that wait for the commit of its end. */
	transient public volatile boolean commitAtEnd = false;

	/** What waits for its commit has only read: another connection loses nothing. */
	transient public volatile boolean onlyReads = false;

	transient private boolean needReset = false;

	transient private String realJdbcURL = null;

	transient private String overJdbcUrl = null;

	/** The last connection string given by a call. */
	transient private String callJdbcUrl = null;

	/** Holds keys/values of driver/url. */
	transient private Map<String, String> jdbc = new HashMap<String, String>();

	/** Holds value of property jdbcDriverClassName. */
	private String jdbcDriverClassName = "";

	/** Holds value of property jdbcURL. */
	private String jdbcURL = "";

	/** Holds value of property jdbcUserName. */
	private String jdbcUserName = "";

	/** Holds value of property jdbcUserPassword. */
	private String jdbcUserPassword = "";

	private String systemTablesQuery = "";

	/** Holds value of property maxConnection. */
	private int jdbcMaxConnection = 10;

	private boolean keepConnectionAliveAfterTransaction = true;

	private long idleConnectionTestTime = 60;

	private boolean testOnBorrow = false;

	private boolean connectionPool = true;

	public SqlConnector() {
		super();
	}

	@Override
	public SqlConnector clone() throws CloneNotSupportedException {
		SqlConnector clonedObject = (SqlConnector) super.clone();
		clonedObject.jdbc = new HashMap<String, String>();
		clonedObject.connection = null;
		clonedObject.runningTransactions = new AtomicInteger();
		clonedObject.transactionOpen = false;
		clonedObject.commitAtEnd = false;
		clonedObject.realJdbcURL = null;
		clonedObject.overJdbcUrl = null;
		clonedObject.callJdbcUrl = null;
		clonedObject.needReset = false;
		return clonedObject;
	}

	public Connection getJNDIConnection() throws NamingException, SQLException {
		Connection conn = null;
		if (jdbcDriverClassName.equals("JNDI")) {
			String path = jdbcURL;
			if (!path.startsWith("java:")) {
				path = "java:comp/env/" + path;
			}
			DataSource ds = EngineServlet.getDataSource(path);
			if (ds == null) {
				throw new NamingException(path + " not found in context");
			}

			conn = ds.getConnection();
		}
		return conn;
	}

	@Override
	public void configure(Element element) throws Exception {
		super.configure(element);

		String version = element.getAttribute("version");

		if (version == null) {
			String s = XMLUtils.prettyPrintDOM(element);
			EngineException ee = new EngineException(
					"Unable to find version number for the database object \"" + getName() + "\".\n" +
							"XML data: " + s
					);
			throw ee;
		}

		if (VersionUtils.compare(version, "4.6.0") < 0) {
			if ((jdbcURL.startsWith("jdbc:hsqldb:file:")) && (jdbcURL.indexOf("/WEB-INF/minime/") != -1)) {
				StringEx sx = new StringEx(jdbcURL);
				sx.replace("/WEB-INF/minime/", "/WEB-INF/databases/");
				jdbcURL = sx.toString();
				hasChanged = true;
				Engine.logBeans.warn("[SqlConnector] Successfully updated connection string for \""+ getName() +"\" (v 4.6.0)");
			}
		}

	}

	/* (non-Javadoc)
	 * @see com.twinsoft.convertigo.beans.core.Connector#addTransaction(com.twinsoft.convertigo.beans.core.Transaction)
	 */
	@Override
	protected void addTransaction(Transaction transaction) throws EngineException {
		if (!(transaction instanceof SqlTransaction))
			throw new EngineException("You cannot add to an SQL connector a database object of type " + transaction.getClass().getName());
		super.addTransaction(transaction);
	}

	public String[] getDriverNames() {
		int i=0;
		List<Driver> drivers = getDrivers();
		String[] driverNames = new String[drivers.size()];
		for (Driver driver : drivers)
			driverNames[i++] = driver.getClass().getName();
		return driverNames;
	}

	public List<Driver> getDrivers() {
		List<Driver> drivers = Collections.list(DriverManager.getDrivers());
		Collections.sort(drivers, new Comparator<Driver>(){
			public int compare(Driver o1, Driver o2) {
				return o1.getClass().toString().compareTo(o2.getClass().toString());
			}
		});
		return drivers;
	}

	/** The timeout of the current thread has closed the connection of this connector: its query must not be sent again. */
	public boolean isTimedOut() {
		return Thread.currentThread() instanceof RequestableThread thread && thread.timedOutConnector == this;
	}

	/**
	 * A transaction may go on after its timeout, which closed its connection. The one found here then belongs to the next
	 * transaction of the context, unless the late one opened it.
	 */
	private synchronized boolean isOfNextTransaction() {
		return connection != null && isTimedOut() && ((RequestableThread) Thread.currentThread()).openedConnection != connection;
	}

	private void checkNotOfNextTransaction() throws EngineException {
		if (isOfNextTransaction()) {
			throw new EngineException("The transaction is over: its connector is used by the next one");
		}
	}

	/**
	 * Opens or reopens the connection to database.
	 * 
	 * @exception ClassNotFoundException if unable to load the JDBC driver.
	 * @exception SQLException if unable to create the connection to the database.
	 * @throws EngineException if unable to retrieve a valid connection.
	 */
	public synchronized void open() throws ClassNotFoundException, SQLException, EngineException {
		checkNotOfNextTransaction();
		String text = "";

		if (connection != null) {
			try {
				connection.close();
			} catch (SQLException e) {}
			text = "Reconnected to the database";
		} else text = "Connected to the database";

		String currentJdbcURL = getConnectionJdbcURL();

		realJdbcURL = currentJdbcURL;

		if (currentJdbcURL.startsWith("jdbc:hsqldb:file:")){ // make relativ path for hsqldb driver
			String fileURL = currentJdbcURL.substring("jdbc:hsqldb:file:".length());
			fileURL = Engine.theApp.filePropertyManager.getFilepathFromProperty(fileURL, getProject().getName());
			realJdbcURL = "jdbc:hsqldb:file:"+fileURL;
		} else if (currentJdbcURL.startsWith("jdbc:mysql:") && "org.mariadb.jdbc.Driver".equals(getJdbcDriverClassName())) {
			// MariaDB Java 3.x migration
			realJdbcURL = "jdbc:mariadb:" + currentJdbcURL.substring(11);
		} else if ("org.postgresql.Driver".equals(getJdbcDriverClassName()) && !currentJdbcURL.contains("stringtype")) {
			realJdbcURL = currentJdbcURL + (currentJdbcURL.contains("?") ? "&" : "?") + "stringtype=unspecified"; 
		}

		// Now attempt to create a database connection
		Engine.logBeans.debug("(SqlConnector)  JDBC URL: " + logUrl(context, realJdbcURL));//jdbc:hsqldb:file:C:\projets\Convertigo4\tomcat\webapps\convertigo\minime\crawlingDatabase
		Engine.logBeans.debug("(SqlConnector)  User name: " + getRealJdbcUserName());
		Engine.logBeans.debug("(SqlConnector)  User password: ******");

		Exception ex = null; 
		try {
			Engine.logBeans.debug("[SqlConnector] Connecting...");
			connection = Engine.theApp.sqlConnectionManager.getConnection(this);// manager handles retry
		} catch (SQLException e) {
			throw new EngineException("Unable to retrieve a valid connection from pool", ex = e);
		} catch (NamingException e) {
			throw new EngineException("Unable to find the JNDI resource", ex = e);
		} catch (Exception e) {
			throw new EngineException("Unable to get a connection", ex = e);
		} finally {
			if (Engine.isStudioMode() && ex != null) {
				setOverJdbcURL(null); // reset overJdbcURL for use in Studio only
			}
		}

		registerConnectionCleanup(connection);
		if (Thread.currentThread() instanceof RequestableThread thread) {
			thread.openedConnection = connection;
		}

		Engine.logBeans.debug("[SqlConnector] Open connection ("+connection.hashCode()+") on database " + logUrl(context, realJdbcURL));

		needReset = false;

		Engine.logBeans.debug("(SqlConnector) " + text);
	}

	/**
	 * Determines if the connection is opened.
	 * 
	 * @return true if connection is opened, false otherwise.
	 * 
	 */
	public synchronized boolean isClosed() {
		boolean isClosed = true;
		if (connection != null) {
			try {
				isClosed = connection.isClosed();
			} catch (SQLException e) {}
		}
		return isClosed;	
	}

	public synchronized void close() {
		if (isOfNextTransaction()) {
			return;
		}
		try {
			if (connection != null) {
				// A pooled HSQLDB file database stays open between transactions: shutting it down here closed it under
				// the other requests of the pool, and a request arriving while it closed failed. Its pool shuts it down
				// when it is removed (JdbcConnectionManager).
				if (realJdbcURL.startsWith("jdbc:hsqldb:file:") && !getConnectionPool()) {
					Statement statement = connection.createStatement();
					statement.executeQuery("SHUTDOWN");
					statement.close();
				}
				Engine.logBeans.debug("[SqlConnector] Close connection ("+connection.hashCode()+") on database " + logUrl(context, realJdbcURL));
				if(!connection.isClosed())
					connection.close();

				if (!keepConnectionAliveAfterTransaction) {
					removeDatabasePool();
				}

				Engine.logBeans.debug("(SqlConnector) Database connection closed");
			}
		}
		catch (Exception e) {
			Engine.logBeans.warn("(SqlConnector) Unable to close the connection on database, it may have been already closed.", e);
		}
		finally {
			if (connectionCleanable != null) {
				connectionCleanable.clean();
				connectionCleanable = null;
			}
			connection = null;
			transactionOpen = false;
			commitAtEnd = false;
			// the string of a call is kept: the context may go on with another connection, to the same database
			if (overJdbcUrl != null && !overJdbcUrl.equals(callJdbcUrl)) {
				overJdbcUrl = null;
			}
			needReset = false;
		}
	}

	/**
	 * Takes the connection out of this connector, which opens another one at its next use. Its pool and its database stay
	 * as they are for the others.
	 *
	 * @return closes the connection, or gives it back to its pool; null without connection, or if a transaction still runs
	 * or is left open
	 */
	public java.lang.ref.Cleaner.Cleanable detachConnection() {
		// checked without the lock, that a late transaction holds while it waits for its connection
		if (runningTransactions.get() > 0 || transactionOpen) {
			return null;
		}
		synchronized (this) {
			var closer = connectionCleanable;
			connectionCleanable = null;
			connection = null;
			overJdbcUrl = null;
			needReset = false;
			return closer;
		}
	}

	public PreparedStatement prepareStatement(String sqlQuery, SqlQueryInfos sqlQueryInfos) throws SQLException, ClassNotFoundException, EngineException {
		PreparedStatement preparedStatement = null;
		checkNotOfNextTransaction();
		if (hasUncommittedChanges()) {
			if (needReset && !onlyReads) {
				throw lostTransaction(new EngineException("The connection string or another setting of the connection has changed"));
			}
			if (isClosed()) {
				throw lostTransaction(null);
			}
		}
		if (isClosed() || needReset)
			open();

		// In the case when we want to escape the bracket "\{id\}"
		if (!sqlQueryInfos.isGeneratedCrud()) {
			sqlQuery = sqlQuery.replace("\\{", "{").replace("\\}", "}");
		}

		boolean isCallableStmt = sqlQueryInfos.isCallable();

		try {
			Engine.logBeans.debug("[SqlConnector] Preparing statement...");
			preparedStatement = isCallableStmt ? connection.prepareCall(sqlQuery) : connection.prepareStatement(sqlQuery);
		}
		catch (SQLException e) {
			if (hasUncommittedChanges()) {
				throw lostTransaction(e);
			}
			//Retry once (the connector's connection may have been closed)
			if (context.requestedObject.runningThread.bContinue && !isTimedOut()) {
				Engine.logBeans.trace("[SqlConnector] An exception occured :" + e.getMessage());
				Engine.logBeans.debug("[SqlConnector] Failure! Try again to prepare statement...");
				try {
					open();
					preparedStatement = isCallableStmt ? connection.prepareCall(sqlQuery) : connection.prepareStatement(sqlQuery);
				}
				catch (Exception e1) {
					throw new EngineException("Unable to retrieve a prepared statement for the query on connection",e1);
				}
			}
		}

		// Call the method prepareParameters with the preparedStatement and the ArrayList 
		prepareParameters(preparedStatement, sqlQueryInfos); 

		return preparedStatement;
	}

	/** Changes that a COMMIT, or the end of the running transaction, has still to commit. */
	public boolean hasUncommittedChanges() {
		return transactionOpen || commitAtEnd;
	}

	/** The next queries of a transaction must not go on with another connection, that does not have its changes. */
	public EngineException lostTransaction(Exception cause) {
		var leftOpen = transactionOpen;
		close();
		return new EngineException("The SQL transaction " + (leftOpen ? "left open " : "") + "is over: its changes are rolled back", cause);
	}

	private void prepareParameters(PreparedStatement preparedStatement, SqlQueryInfos sqlQueryInfos) throws SQLException{ 
		var values = sqlQueryInfos.getParametersMap();
		List<Map<String, Object>> parameterList = getProcedureParameters(connection, sqlQueryInfos);
		int i = 1;
		for (Map<String, Object> parameterMap : parameterList) {
			boolean isIn = false, isOut = false;
			String param_name = (String) parameterMap.get("COLUMN_NAME");
			int param_mode = (Integer) parameterMap.get("COLUMN_TYPE");
			int param_type = (Integer) parameterMap.get("DATA_TYPE");
			switch (param_mode) {
			case DatabaseMetaData.procedureColumnIn :
				isIn = true;
				break; 
			case DatabaseMetaData.procedureColumnInOut :
				isIn = true; isOut = true;
				break; 
			case DatabaseMetaData.procedureColumnOut :
			case DatabaseMetaData.procedureColumnReturn :
			case DatabaseMetaData.procedureColumnResult :
				isOut = true;
				break; 
			case DatabaseMetaData.procedureColumnUnknown : 
			default :
				break;  
			}

			if (isOut) {
				Engine.logBeans.trace("[SqlConnector] Registering OUT parameter at index "+i);
				((CallableStatement)preparedStatement).registerOutParameter(i, param_type);
			}

			if (isIn) {
				Engine.logBeans.trace("[SqlConnector] Setting IN parameter at index "+i);
				Object java_value = null;
				try {
					String param_in = StringUtils.normalize(param_name);
					java_value = getParameterJavaValue(param_type, values.get(param_in));
					if (java_value == null) {// param name differs from variable name
						List<String> params = sqlQueryInfos.getOrderedParametersList();
						int j = parameterList.size() - values.size();
						java_value = getParameterJavaValue(param_type, values.get(params.get(i-j-1)));
					}
					preparedStatement.setObject(i , java_value);
				} catch (Exception e) {
					Engine.logBeans.warn("[SqlConnector] Error generating value for parameter at index "+i, e);
					preparedStatement.setNull(i, Types.OTHER);
				}
			}
			i++;
		}

		Engine.logBeans.trace("[SqlConnector] Preparing statement done");
	}

	public void prepareForTransaction(Context context) throws EngineException {
		SqlTransaction sqlTransaction = null;
		try {
			sqlTransaction = (SqlTransaction) context.requestedObject;
		} catch (ClassCastException e) {
			throw new EngineException("Requested object is not a SQL transaction", e);
		}

		if (Engine.isEngineMode() && KeyManager.getCV(Session.EmulIDSQL) < 1) {
			String msg;
			if (KeyManager.has(Session.EmulIDSQL) && KeyManager.hasExpired(Session.EmulIDSQL)) {
				Engine.logEngine.error(msg = "Key expired for the SQL connector.");
				throw new KeyExpiredException(msg);
			}
			Engine.logEngine.error(msg = "No key for the SQL connector.");
			throw new MaxCvsExceededException(msg);
		}

		// Overwrites JDBC url, user and password if needed (#369)
		setCallJdbcURL(sqlTransaction.getParameterStringValue(Parameter.ConnectorConnectionString.getName()));

		Engine.logBeans.debug("(SqlConnector) JDBC URL: " + logUrl(context, getConnectionJdbcURL()));
	}

	/** The connection string of a call. The next calls of its context go on with it, until one gives another string. */
	public void setCallJdbcURL(String url) {
		if (url == null || url.isEmpty()) {
			return;
		}
		var over = url.equals(getJdbcURL()) ? null : url;
		if (!Objects.equals(over, overJdbcUrl)) {
			setOverJdbcURL(over);
			Engine.logBeans.debug("(SqlConnector) Connection string " + (over == null ? "of the connector" : "overriden!"));
		}
		callJdbcUrl = url;
	}

	public void setData(List<List<String>> data, List<String> columnHeaders) {
		fireDataChanged(new ConnectorEvent(this, new SqlData(data, columnHeaders)));
	}

	/**
	 * Getter for property jdbcDriverClassName
	 * @return
	 */
	public String getJdbcDriverClassName() {
		return jdbcDriverClassName;
	}

	/**
	 * Setter for property jdbcDriverClassName
	 * @param string
	 */
	public void setJdbcDriverClassName(String string) {
		if (connection != null) needReset = true;

		String url = "";
		if (jdbc.containsKey(jdbcDriverClassName = string))
			url = jdbc.get(jdbcDriverClassName);
		if (url.equals("")) {
			try (InputStream stream = getClass().getResourceAsStream("/jdbc_drivers.properties")) {
				Properties properties = PropertiesUtils.load(stream);

				// Enumeration of the properties
				for(Map.Entry<String, String> prop : GenericUtils.<Set<Map.Entry<String,String>>>cast(properties.entrySet())){
					String propertyValue = prop.getValue()!=null?prop.getValue():"";
					if (propertyValue.indexOf(string) != -1) {
						String[]propertyValues = propertyValue.split(",");
						if (propertyValues.length>1)
							url = propertyValues[1];
						break;
					}
				}
			} catch (IOException e) {;}
		}
		setJdbcURL(url);
	}

	/**
	 * Getter for property jdbcURL
	 * @return
	 */
	public String getJdbcURL() {
		return jdbcURL;
	}

	/**
	 * Setter for property jdbcURL
	 * @param string
	 */
	public void setJdbcURL(String string) {
		jdbc.put(jdbcDriverClassName, jdbcURL=string);
		if (connection != null) needReset = true;
		removeDatabasePool();
	}

	public String getOverJdbcURL() {
		return overJdbcUrl;
	}

	public void setOverJdbcURL(String overJdbcURL) {
		this.overJdbcUrl = overJdbcURL;
		// each database and user has its own pool: those of the other calls stay open
		if (connection != null) needReset = true;
	}

	public String getConnectionJdbcURL() {
		if (overJdbcUrl != null && !overJdbcUrl.isBlank()) {
			int index = overJdbcUrl.indexOf('?');
			if (index != -1) {
				return overJdbcUrl.substring(0, index);
			} else {
				return overJdbcUrl;
			}
		}
		return getJdbcURL();
	}

	public String getRealJdbcUserName() {
		if (overJdbcUrl != null && !overJdbcUrl.isBlank()) {
			int index = overJdbcUrl.indexOf('?');
			if (index != -1) {
				String query = overJdbcUrl.substring(index + 1);
				String[] params = query.split("&");
				for (String param: params) {
					if (param.startsWith("user=")) {
						return param.substring("user=".length());
					}
				}
			}
		}
		return getJdbcUserName();
	}

	public String getRealJdbcUserPassword() {
		if (overJdbcUrl != null && !overJdbcUrl.isBlank()) {
			int index = overJdbcUrl.indexOf('?');
			if (index != -1) {
				String query = overJdbcUrl.substring(index + 1);
				String[] params = query.split("&");
				for (String param: params) {
					if (param.startsWith("password=")) {
						return param.substring("password=".length());
					}
				}
			}
		}
		return getJdbcUserPassword();
	}

	/**
	 * Getter for property jdbcUserName
	 * @return
	 */
	public String getJdbcUserName() {
		return jdbcUserName;
	}

	/**
	 * Setter for property jdbcUserName
	 * @param string
	 */
	public void setJdbcUserName(String string) {
		jdbcUserName = string;
		if (connection != null) needReset = true;
		removeDatabasePool();	
	}

	/**
	 * Getter for property jdbcUserPassword
	 * @return
	 */
	public String getJdbcUserPassword() {
		return jdbcUserPassword;
	}

	/**
	 * Setter for property jdbcUserPassword
	 * @param string
	 */
	public void setJdbcUserPassword(String string) {
		jdbcUserPassword = string;
		if (connection != null) needReset = true;
		removeDatabasePool();
	}

	private void removeDatabasePool() {
		if (Engine.theApp != null && Engine.theApp.sqlConnectionManager != null) {
			Engine.theApp.sqlConnectionManager.removeDatabasePool(this);
		}
	}

	private void registerConnectionCleanup(Connection connection) {
		if (connection == null) {
			return;
		}
		if (connectionCleanable != null) {
			connectionCleanable.clean();
		}
		connectionCleanable = Engine.RESOURCE_CLEANER.register(this, new SqlConnectionCleanup(connection));
	}

	@Override
	public void release(){
		close();
	}

	public int getJdbcMaxConnection() {
		return jdbcMaxConnection;
	}

	public void setJdbcMaxConnection(int maxConnection) {
		this.jdbcMaxConnection = maxConnection;
		if (connection != null) needReset = true;
		removeDatabasePool();
	}

	public String getRealJdbcURL() {
		return realJdbcURL;
	}

	public void setSystemTablesQuery(String systemTablesQuery) {
		this.systemTablesQuery = systemTablesQuery;
		if (connection != null) needReset = true;
		removeDatabasePool();
	}

	public String getSystemTablesQuery() {
		return systemTablesQuery;
	}

	public boolean isKeepConnectionAliveAfterTransaction() {
		return keepConnectionAliveAfterTransaction;
	}

	public void setKeepConnectionAliveAfterTransaction(boolean keepConnectionAliveAfterTransaction) {
		this.keepConnectionAliveAfterTransaction = keepConnectionAliveAfterTransaction;
	}

	@Override
	public String[] getTagsForProperty(String propertyName) {
		if(propertyName.equals("jdbcDriverClassName")){
			String[] sDriverNames = new String[0];

			try {
				Properties properties = PropertiesUtils.load(getClass().getResourceAsStream("/jdbc_drivers.properties"));

				sDriverNames = properties.values().toArray(new String[properties.size()]);
				for(int i=0;i<sDriverNames.length;i++)
					sDriverNames[i] = sDriverNames[i]!=null?sDriverNames[i].split(",")[0]:"";
			}
			catch (IOException e) { }
			return sDriverNames;
		}
		return super.getTagsForProperty(propertyName);
	}

	@Override
	public SqlTransaction newTransaction() {
		return new SqlTransaction();
	}

	@Override
	public boolean isMaskedProperty(Visibility target, String propertyName) {
		if ("jdbcUserPassword".equals(propertyName)) {
			return true;
		}
		return super.isMaskedProperty(target, propertyName);
	}

	@Override
	public boolean isCipheredProperty(String propertyName) {
		if ("jdbcUserPassword".equals(propertyName)) {
			return true;
		}
		return super.isCipheredProperty(propertyName);
	}

	@Override
	public SqlTransaction getDefaultTransaction() throws EngineException {
		return (SqlTransaction) super.getDefaultTransaction();
	}

	public long getIdleConnectionTestTime() {
		return idleConnectionTestTime;
	}

	public void setIdleConnectionTestTime(long idleConnectionTestTime) {
		this.idleConnectionTestTime = idleConnectionTestTime;
		if (connection != null) needReset = true;
		removeDatabasePool();
	}

	public boolean getConnectionPool() {
		return connectionPool;
	}

	public void setConnectionPool(boolean connectionPool) {
		this.connectionPool = connectionPool;
	}

	public boolean getTestOnBorrow() {
		return testOnBorrow;
	}

	public void setTestOnBorrow(boolean testOnBorrow) {
		this.testOnBorrow = testOnBorrow;
		if (connection != null) needReset = true;
		removeDatabasePool();
	}

	static public Object getParameterJavaValue(int param_type, Object object) throws UnsupportedEncodingException, MalformedURLException, SQLException {
		if (object != null && object instanceof String value) {
			switch (param_type) {
			case Types.ARRAY: 
				return value.split(",");
			case Types.BIGINT: 
				return Long.valueOf(value);
			case Types.BINARY: 
				return String.valueOf(value).getBytes("UTF-8");
			case Types.BIT: 
				return Boolean.valueOf(value);
			case Types.BLOB:
				return value;//connection.createBlob();//
			case Types.BOOLEAN:
				return Boolean.valueOf(value);
			case Types.CHAR: 
				return String.valueOf(value);
			case Types.CLOB: 
				return value;//connection.createClob();//
			case Types.DATALINK: 
				try {
					return new java.net.URI(value).toURL();
				} catch (Exception e) {
					Engine.logBeans.trace("[SqlConnector] Unable to convert value to URL: " + logUrl(null, value)
							+ " (" + e.getClass().getSimpleName() + ")");
				}
			case Types.DATE: 
				return java.sql.Date.valueOf(value); 
			case Types.DECIMAL: 
				return java.math.BigDecimal.valueOf(Double.valueOf(value)); 
			case Types.DISTINCT: 
				return value;//Object.class; 
			case Types.DOUBLE: 
				return Double.valueOf(value); 
			case Types.FLOAT: 
				return Double.valueOf(value); 
			case Types.INTEGER: 
				return Integer.valueOf(value, 10); 
			case Types.JAVA_OBJECT: 
				return value;//Object.class; 
			case Types.LONGVARBINARY: 
				return String.valueOf(value).getBytes("UTF-8"); 
			case Types.LONGVARCHAR: 
				return String.valueOf(value);
			case Types.NCLOB: 
				return value;//connection.createNClob();//
			case Types.NULL: 
				return null;//Object.class; 
			case Types.NUMERIC: 
				return java.math.BigDecimal.valueOf(Double.parseDouble(value));  
			case Types.NCHAR: 
			case Types.NVARCHAR: 
			case Types.LONGNVARCHAR: 
				return String.valueOf(value);
			case Types.OTHER: 
				return value;//Object.class; 
			case Types.REAL: 
				return Float.parseFloat(value); 
			case Types.REF: 
				return value;//java.sql.Ref.class;
			case Types.ROWID: 
				return value;//java.sql.RowId.class; 
			case Types.SMALLINT: 
				return Short.valueOf(value); 
			case Types.STRUCT: 
				return value;//connection.createStruct(typeName, attributes);//
			case Types.SQLXML: 
				return value;//connection.createSQLXML();//
			case Types.TIME: 
				return java.sql.Time.valueOf(value); 
			case Types.TIMESTAMP: 
				return java.sql.Timestamp.valueOf(value); 
			case Types.TINYINT: 
				return Byte.valueOf(value); 
			case Types.VARBINARY: 
				return String.valueOf(value).getBytes("UTF-8");
			case Types.VARCHAR: 
				return String.valueOf(value);
			default: 
				return value;
			}
		}
		return object;
	}

	static public Class<?> getParameterJavaClass(int param_type) {
		switch (param_type) {
		case Types.ARRAY: 
			return Object[].class; 
		case Types.BIGINT: 
			return Long.class; 
		case Types.BINARY: 
			return byte[].class; 
		case Types.BIT: 
			return Boolean.class; 
		case Types.BLOB: 
			return java.sql.Blob.class; 
		case Types.BOOLEAN:
			return Boolean.class; 
		case Types.CHAR: 
			return String.class; 
		case Types.CLOB: 
			return java.sql.Clob.class; 
		case Types.DATALINK: 
			return java.net.URL.class; 
		case Types.DATE: 
			return java.sql.Date.class; 
		case Types.DECIMAL: 
			return java.math.BigDecimal.class; 
		case Types.DISTINCT: 
			return Object.class; 
		case Types.DOUBLE: 
			return Double.class; 
		case Types.FLOAT: 
			return Double.class; 
		case Types.INTEGER: 
			return Integer.class; 
		case Types.JAVA_OBJECT: 
			return Object.class; 
		case Types.LONGVARBINARY: 
			return byte[].class; 
		case Types.LONGVARCHAR: 
			return String.class; 
		case Types.NCLOB: 
			return java.sql.NClob.class; 
		case Types.NULL: 
			return Object.class; 
		case Types.NUMERIC: 
			return java.math.BigDecimal.class; 
		case Types.NCHAR: 
		case Types.NVARCHAR: 
		case Types.LONGNVARCHAR: 
			return String.class; 
		case Types.OTHER: 
			return Object.class; 
		case Types.REAL: 
			return Float.class; 
		case Types.REF: 
			return java.sql.Ref.class; 
		case Types.ROWID: 
			return java.sql.RowId.class; 
		case Types.SMALLINT: 
			return Short.class; 
		case Types.STRUCT: 
			return java.sql.Struct.class; 
		case Types.SQLXML: 
			return java.sql.SQLXML.class; 
		case Types.TIME: 
			return java.sql.Time.class; 
		case Types.TIMESTAMP: 
			return java.sql.Timestamp.class; 
		case Types.TINYINT: 
			return Byte.class; 
		case Types.VARBINARY: 
			return byte[].class; 
		case Types.VARCHAR: 
			return String.class; 
		default: 
			return Object.class;
		}
	}

	static public Document executeSearch(SqlConnector sqlConnector, String pattern, List<String> types) throws EngineException, ClassNotFoundException, SQLException {
		Document doc = SqlTransaction.createDOM("UTF-8");
		if (sqlConnector != null) {
			sqlConnector.open();

			ResultSet rs = null;
			try {

				Connection connection = sqlConnector.connection;
				DatabaseMetaData dmd = connection.getMetaData();
				String catalog = connection.getCatalog();

				Element item, child;
				Element root = (Element) doc.appendChild(doc.createElement("items"));

				if (types.contains("PROCEDURE")) {
					// Retrieve all stored procedures
					rs = dmd.getProcedures(catalog, null, pattern);
					if (rs != null) {
						while (rs.next()) {
							item = (Element) root.appendChild(doc.createElement("item"));

							String callableName = rs.getString("PROCEDURE_NAME");

							int index = callableName.indexOf(";");
							if (index != -1) {// seen for ms sql server
								callableName = callableName.substring(0, index);
							}

							child = (Element) item.appendChild(doc.createElement("NAME"));
							child.appendChild(doc.createTextNode(callableName));
							try {
								child.setAttribute("specific_name", rs.getString("SPECIFIC_NAME"));
							} catch(Exception e) {}

							String callableDesc = rs.getString("REMARKS");
							child = (Element) item.appendChild(doc.createElement("REMARKS"));
							child.appendChild(doc.createTextNode(callableDesc));

							child = (Element) item.appendChild(doc.createElement("TYPE"));
							child.appendChild(doc.createTextNode(index == -1 ? "PROCEDURE":"FUNCTION"));
						}
						try {
							rs.close();
						} catch (Exception e) {}
						rs = null;
					}
				}

				if (types.contains("FUNCTION")) {
					// Retrieve all stored functions
					rs = dmd.getFunctions(catalog, null, pattern);
					if (rs != null) {
						while (rs.next()) {
							item = (Element) root.appendChild(doc.createElement("item"));

							String callableName = rs.getString(3);//"FUNCTION_NAME");
							child = (Element) item.appendChild(doc.createElement("NAME"));
							child.appendChild(doc.createTextNode(callableName));
							try {
								child.setAttribute("specific_name", rs.getString("SPECIFIC_NAME"));
							}
							catch (Exception e) {}

							String callableDesc = rs.getString("REMARKS");
							child = (Element) item.appendChild(doc.createElement("REMARKS"));
							child.appendChild(doc.createTextNode(callableDesc));

							child = (Element) item.appendChild(doc.createElement("TYPE"));
							child.appendChild(doc.createTextNode("FUNCTION"));
						}
						try {
							rs.close();
						} catch (Exception e) {}
						rs = null;
					}
				}

				if (types.contains("TABLE")) {
					// Retrieve all tables
					rs = dmd.getTables(catalog, null, pattern, null);
					if (rs != null) {
						while (rs.next()) {
							item = (Element) root.appendChild(doc.createElement("item"));
							var table = SqlTableIdentity.from(rs);
							child = (Element) item.appendChild(doc.createElement("NAME"));
							child.appendChild(doc.createTextNode(table.name()));
							if (table.catalog() != null) {
								child.setAttribute("catalog", table.catalog());
							}
							if (table.schema() != null) {
								child.setAttribute("schema", table.schema());
							}
							var columns = new LinkedList<String>();
							try (var rsc = dmd.getColumns(table.catalog(), SqlTableIdentity.literalPattern(dmd, table.schema()),
									SqlTableIdentity.literalPattern(dmd, table.name()), "%")) {
								while (rsc.next()) {
									if (table.equals(SqlTableIdentity.from(rsc))) {
										columns.add(rsc.getString("COLUMN_NAME"));
									}
								}
							}
							child = (Element) item.appendChild(doc.createElement("REMARKS"));
							child.appendChild(doc.createTextNode(columns.stream().collect(Collectors.joining(", "))));

							child = (Element) item.appendChild(doc.createElement("TYPE"));
							child.appendChild(doc.createTextNode("TABLE"));
						}
						try {
							rs.close();
						} catch (Exception e) {}
						rs = null;
					}
				}
			}
			catch (Throwable t) {
				t.printStackTrace();
			}
			finally {
				if (rs != null) {
					try {
						rs.close();
					} catch (Exception e) {}
				}
				rs = null;
			}

			sqlConnector.close();

			//System.out.println(XMLUtils.prettyPrintDOM(doc));
		}
		return doc;
	}

	public static List<Map<String, Object>> getProcedureParameters(Connection connection, SqlQueryInfos sqlQueryInfos) {
		if (sqlQueryInfos.isCallable()) {
			return getProcedureParameters(connection, sqlQueryInfos.getProcedure());
		}
		else {
			List<Map<String, Object>> parameterList = new ArrayList<Map<String, Object>>();
			for (String param : sqlQueryInfos.getOrderedParametersList()) {
				Map<String, Object> parameterMap = new HashMap<String, Object>();
				parameterMap.put("COLUMN_NAME", param);
				parameterMap.put("COLUMN_TYPE", DatabaseMetaData.procedureColumnIn);
				parameterMap.put("DATA_TYPE", Types.VARCHAR);
				parameterList.add(parameterMap);
			}
			return parameterList;
		}
	}

	public static List<Map<String, Object>> getProcedureParameters(Connection connection, String procedure) {
		List<Map<String, Object>> parameterList = new ArrayList<Map<String, Object>>();
		if (connection != null && procedure != null && !procedure.isEmpty()) {
			ResultSet rs = null;
			try {
				int i=1;
				DatabaseMetaData dmd = connection.getMetaData();
				rs = dmd.getProcedureColumns(connection.getCatalog(), null, procedure,"%");
				if (rs != null) {
					while (rs.next()) {
						Map<String, Object> parameterMap = new HashMap<String, Object>();
						try {
							parameterMap.put("SPECIFIC_NAME", rs.getString("SPECIFIC_NAME"));
						} catch (SQLException e) {
							Engine.logBeans.trace("Unable to retrieve specific name for procedure '"+procedure+"'", e);
							parameterMap.put("SPECIFIC_NAME", procedure);
						}
						try {
							parameterMap.put("PROCEDURE_NAME", rs.getString("PROCEDURE_NAME"));
						} catch (SQLException e) {
							Engine.logBeans.warn("Unable to retrieve specific name for procedure '"+procedure+"'", e);
							parameterMap.put("PROCEDURE_NAME", procedure);
						}
						try {
							parameterMap.put("COLUMN_NAME", rs.getString("COLUMN_NAME"));
						} catch (SQLException e) {
							Engine.logBeans.warn("Unable to retrieve parameter name for procedure '"+procedure+"'", e);
							parameterMap.put("COLUMN_NAME", "column"+i);
						}
						try {
							parameterMap.put("COLUMN_TYPE", rs.getInt("COLUMN_TYPE"));
						} catch (SQLException e) {
							Engine.logBeans.warn("Unable to retrieve parameter type for procedure '"+procedure+"'", e);
							parameterMap.put("COLUMN_TYPE", 0);
						}
						try {
							parameterMap.put("DATA_TYPE", rs.getInt("DATA_TYPE"));
						} catch (SQLException e) {
							Engine.logBeans.warn("Unable to retrieve parameter data type for procedure '"+procedure+"'", e);
							parameterMap.put("DATA_TYPE", 0);
						}
						parameterList.add(parameterMap);
						i++;
					}
				}
			}
			catch (SQLException e) {
				Engine.logBeans.error("Unable to retrieve parameters for procedure '"+procedure+"'", e);
			}
			finally {
				if (rs != null) {
					try {
						rs.close();
					} catch (Exception e) {}
				}
				rs = null;
			}
		}
		return parameterList;
	}

	public static SqlTransaction createSqlTransaction(SqlConnector sqlConnector, String callableName, String specific_name) throws EngineException, ClassNotFoundException, SQLException {
		SqlTransaction sqlTransaction = null;
		if (sqlConnector != null && !callableName.isEmpty()) {
			// get a connection
			sqlConnector.open();

			// Create transaction
			sqlTransaction = sqlConnector.newTransaction();
			sqlTransaction.setName("Call_"+StringUtils.normalize(callableName));
			sqlTransaction.hasChanged = true;
			sqlTransaction.bNew = true;

			// Build sqlQuery and retrieve parameters
			boolean isFunction = false;
			String sqlQuery = "CALL "+ callableName +"(";
			Connection connection = sqlConnector.connection;
			List<Map<String, Object>> parameterList = getProcedureParameters(connection, callableName);
			for (Map<String, Object> parameterMap : parameterList) {
				String proc_specific_name = (String) parameterMap.get("SPECIFIC_NAME");
				if (specific_name.equals(proc_specific_name)) {
					String param_name = (String) parameterMap.get("COLUMN_NAME");
					int param_mode = (Integer) parameterMap.get("COLUMN_TYPE");
					//int param_type = (Integer) parameterMap.get("DATA_TYPE");
					switch(param_mode) {
					case DatabaseMetaData.procedureColumnReturn :
					case DatabaseMetaData.procedureColumnResult :
						isFunction = true;
						break;
					case DatabaseMetaData.procedureColumnIn :
					case DatabaseMetaData.procedureColumnInOut :
						// update query and create input variable
						if (param_name != null && !param_name.isEmpty()) {
							RequestableVariable variable = new RequestableVariable();
							variable.setName(StringUtils.normalize(param_name));
							variable.hasChanged = true;
							variable.bNew = true;

							sqlQuery += sqlQuery.endsWith("(") ? "":",";
							sqlQuery += "{"+ variable.getName()+"}";

							sqlTransaction.addVariable(variable);
						}
						else {
							sqlQuery += sqlQuery.endsWith("(") ? "?":",?";
						}
						break;
					case DatabaseMetaData.procedureColumnOut :
						sqlQuery += sqlQuery.endsWith("(") ? "?":",?";
						break;
					case DatabaseMetaData.procedureColumnUnknown : 
					default :
						break;  
					}
				}
			}
			sqlQuery += ")";
			if (isFunction) {
				sqlQuery = "? = "+ sqlQuery;
			}
			sqlQuery = "{"+sqlQuery+"}";
			sqlTransaction.setSqlQuery(sqlQuery);

			// close connection
			sqlConnector.close();
		}
		return sqlTransaction;
	}

	public static List<SqlTransaction> createSqlTransaction(SqlConnector connector, String tableName, List<String> cruds)
			throws EngineException, ClassNotFoundException, SQLException {
		return createSqlTransactions(connector, SqlTableInfo.read(connector, tableName), cruds);
	}

	public static List<SqlTransaction> createSqlTransactions(SqlConnector connector, SqlTableInfo table, List<String> cruds)
			throws EngineException {
		if (table.getColumns().isEmpty()) {
			throw new EngineException("No columns found for table " + table.getIdentity().displayName());
		}
		var transactions = new ArrayList<SqlTransaction>();
		var columns = table.getColumns().stream().map(SqlColumnInfo::getName).toList();
		var columnTypes = new LinkedHashMap<String, Integer>();
		table.getColumns().forEach(c -> columnTypes.put(c.getName(), c.getJdbcType()));
		var keys = table.getPrimaryKeys().stream().map(SqlColumnInfo::getName).toList();
		var quotedColumns = columns.stream().map(table::quoteColumn).collect(Collectors.joining(", "));
		var where = table.getPrimaryKeys().stream().allMatch(SqlColumnInfo::isVariableName) && !keys.isEmpty()
				? "\nWHERE " + keys.stream().map(key -> table.quoteColumn(key) + " = {" + key + "}").collect(Collectors.joining("\nAND "))
				: "";
		var driver = table.getDriverClassName();
		var qualified = table.getQualifiedName();
		var select = "SELECT " + quotedColumns + "\nFROM " + qualified;

		for (var verb : cruds) {
			if (!table.allows(verb)) {
				continue;
			}
			var transaction = connector.newTransaction();
			transaction.setName(StringUtils.normalize(table.getTableName()) + "_" + verb);
			transaction.hasChanged = true;
			transaction.bNew = true;

			var fragments = new LinkedHashMap<String, String>();
			String updateParameter = null;
			String query;
			switch (verb) {
			case "INSERT" -> {
				var insertable = table.getColumns().stream()
						.filter(c -> !c.isAutoIncrement() && !c.isGenerated() && !c.isReadOnlyType()).toList();
				var names = insertable.stream().map(c -> table.quoteColumn(c.getName())).collect(Collectors.joining(", "));
				var values = insertable.stream()
						.map(c -> CrudSqlValue.expression(driver, c.getName(), c.getJdbcType(), c.getTypeName(), !c.isNotNull()))
						.collect(Collectors.joining(", "));
				var emptyInsert = driver.contains("mysql") || driver.contains("mariadb") ? " () VALUES ()" : " DEFAULT VALUES";
				query = "INSERT INTO " + qualified + (insertable.isEmpty() ? emptyInsert : " (" + names + ")\nVALUES (" + values + ")");
			}
			case "SELECT" -> query = select + where;
			case "LIST" -> {
				table.getDisplayedColumns().forEach(c -> fragments.put(c.getName(), table.quoteColumn(c.getName())));
				keys.forEach(key -> fragments.put(key, table.quoteColumn(key)));
				query = select + "\n{{crud_order}}";
				addCrudParameter(transaction, SqlCrudQuery.SORT_KEY, "");
				addCrudParameter(transaction, SqlCrudQuery.SORT_DIRECTION, "asc");
				if (table.hasListPagination()) {
					query += listPaginationClause(driver);
					addCrudParameter(transaction, SqlCrudQuery.LIMIT, Integer.toString(SqlCrudQuery.DEFAULT_LIMIT));
					addCrudParameter(transaction, SqlCrudQuery.OFFSET, "0");
				}
			}
			case "COUNT" -> query = "SELECT COUNT(*) AS total\nFROM " + qualified;
			case "UPDATE" -> {
				for (var column : table.getUpdateColumns()) {
					fragments.put(column.getName(), table.quoteColumn(column.getName()) + " = " + CrudSqlValue.boundExpression(driver, column));
				}
				updateParameter = table.getUpdateParameter();
				query = "UPDATE " + qualified + "\nSET {{crud_update}}" + where;
			}
			case "DELETE" -> query = "DELETE FROM " + qualified + where;
			default -> {
				continue;
			}
			}
			transaction.setCrudQuery(new SqlCrudQuery(table.getIdentity(), fragments, keys, updateParameter).serialize());
			transaction.setSqlQuery(query);
			transaction.initializeQueries(true);
			if ("COUNT".equals(verb)) {
				prepareCrudTransaction(connector, transaction, verb, List.of("total"), Map.of("total", Types.BIGINT));
			} else {
				prepareCrudTransaction(connector, transaction, verb, columns, columnTypes);
			}
			transactions.add(transaction);
		}
		return transactions;
	}

	private static void addCrudParameter(SqlTransaction transaction, String name, String defaultValue) throws EngineException {
		var variable = new RequestableVariable();
		variable.setName(name);
		variable.setDescription(name);
		variable.setValueOrNull(defaultValue);
		transaction.addVariable(variable);
	}

	private static String listPaginationClause(String driver) {
		if (driver.contains("postgresql") || driver.contains("mysql") || driver.contains("mariadb") || driver.contains("hsqldb")) {
			return "\nLIMIT {limit} OFFSET {offset}";
		}
		if (driver.contains("sqlserver") || driver.contains("oracle")) {
			return "\nOFFSET {offset} ROWS FETCH NEXT {limit} ROWS ONLY";
		}
		return "";
	}

	/** True when the generated _LIST transaction of this driver pages with its limit and offset variables. */
	public static boolean hasListPagination(String driverClassName) {
		return driverClassName != null && !listPaginationClause(driverClassName).isEmpty();
	}

	private static void prepareCrudTransaction(SqlConnector connector, SqlTransaction transaction, String verb,
			List<String> columns, Map<String, Integer> columnSqlTypes) {
		transaction.setParent(connector);

		try {
			var sampleDocument = createSampleDocument(transaction, verb, columns, columnSqlTypes);
			var xsdTypes = transaction.generateXsdTypes(sampleDocument, true);
			transaction.setPendingSchemaTypes(xsdTypes);
		} catch (Exception e) {
			Engine.logBeans.warn("Unable to generate schema for SQL transaction '" + transaction.getName() + "'", e);
		} finally {
			transaction.setParent(null);
		}
	}

	private static Document createSampleDocument(SqlTransaction transaction, String verb, List<String> columns,
			Map<String, Integer> columnSqlTypes) throws Exception {
		var doc = XMLUtils.getDefaultDocumentBuilder().newDocument();
		var root = doc.createElement("document");
		doc.appendChild(root);
		if ("SELECT".equals(verb) || "LIST".equals(verb) || "COUNT".equals(verb)) {
			var sqlOutput = doc.createElement("sql_output");
			sqlOutput.setAttribute("type", "array");
			root.appendChild(sqlOutput);
			var rowTag = StringUtils.normalize(transaction.getXmlDefaultRowTagname());
			var rowCount = "LIST".equals(verb) ? 2 : 1;
			for (int i = 0; i < rowCount; i++) {
				var row = doc.createElement(rowTag.isEmpty() ? "row" : rowTag);
				row.setAttribute("type", "object");
				sqlOutput.appendChild(row);
				for (var column : columns) {
					var columnName = StringUtils.normalize(column);
					if (columnName.isEmpty()) {
						columnName = "column";
					}
					var columnElement = doc.createElement(columnName);
					var jsonType = sqlTypeToJsonType(columnSqlTypes.getOrDefault(column, Types.VARCHAR));
					columnElement.setAttribute("type", jsonType);
					columnElement.setTextContent(sampleValueForJsonType(jsonType, i));
					row.appendChild(columnElement);
				}
			}
		} else {
			var sqlOutput = doc.createElement("sql_output");
			sqlOutput.setAttribute("type", "string");
			sqlOutput.setTextContent("1");
			root.appendChild(sqlOutput);
		}
		return doc;
	}

	private static String sqlTypeToJsonType(int sqlType) {
		return switch (sqlType) {
		case Types.INTEGER, Types.SMALLINT, Types.TINYINT, Types.BIGINT -> "integer";
		case Types.FLOAT, Types.REAL, Types.DOUBLE, Types.NUMERIC, Types.DECIMAL -> "number";
		case Types.BIT, Types.BOOLEAN -> "boolean";
		default -> "string";
		};
	}

	private static String sampleValueForJsonType(String jsonType, int index) {
		return switch (jsonType) {
		case "integer" -> String.valueOf(index);
		case "number" -> index == 0 ? "0.0" : "1.0";
		case "boolean" -> index == 0 ? "false" : "true";
		default -> index == 0 ? "sample" : "sample2";
		};
	}

	private static final class SqlConnectionCleanup implements Runnable {
		private final Connection connection;

		SqlConnectionCleanup(Connection connection) {
			this.connection = connection;
		}

		@Override
		public void run() {
			if (connection != null) {
				try {
					if (!connection.isClosed()) {
						connection.close();
					}
				} catch (SQLException e) {
					Engine.logBeans.warn("(SqlConnector) Unable to close connection from cleaner", e);
				}
			}
		}
	}
}
