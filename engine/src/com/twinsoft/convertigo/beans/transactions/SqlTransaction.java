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

package com.twinsoft.convertigo.beans.transactions;

import java.io.IOException;
import java.io.Reader;
import java.io.UnsupportedEncodingException;
import java.sql.CallableStatement;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientConnectionException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.commons.lang3.tuple.ImmutablePair;
import org.apache.commons.lang3.tuple.Pair;
import org.mozilla.javascript.Undefined;
import org.mozilla.javascript.UniqueTag;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.w3c.dom.ProcessingInstruction;

import com.twinsoft.convertigo.beans.connectors.SqlConnector;
import com.twinsoft.convertigo.beans.core.DatabaseObject;
import com.twinsoft.convertigo.beans.core.TransactionWithVariables;
import com.twinsoft.convertigo.beans.variables.RequestableVariable;
import com.twinsoft.convertigo.engine.Context;
import com.twinsoft.convertigo.engine.ConvertigoError;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.enums.ErrorType;
import com.twinsoft.convertigo.engine.enums.Visibility;
import com.twinsoft.convertigo.engine.sqlcrud.SqlCrudQuery;
import com.twinsoft.convertigo.engine.util.StringUtils;
import com.twinsoft.convertigo.engine.util.TwsCachedXPathAPI;
import com.twinsoft.convertigo.engine.util.VersionUtils;
import com.twinsoft.convertigo.engine.util.XMLUtils;

public class SqlTransaction extends TransactionWithVariables {

	private static final long serialVersionUID = 5180639998317573920L;

	private static final Pattern SQL_FRAGMENT = Pattern.compile("\\{\\{([a-zA-Z0-9_]+)\\}\\}");
	private static final Pattern SQL_PARAMETER = Pattern.compile("([\"']?)\\{([a-zA-Z0-9_]+)\\}\\1");
	private static final int MAX_SQL_FRAGMENT_EXPANSIONS = 1024;
	/** After spaces, parentheses and comments, but those executed by MariaDB and MySQL. */
	private static final Pattern SQL_READ = Pattern.compile("(?:[\\s(]++|/\\*(?!M?!).*?\\*/)*+(?:SELECT|SHOW|WITH)\\b",
			Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
	private static final Pattern SQL_WRITE_WORD = Pattern.compile("\\b(?:INSERT|UPDATE|DELETE|MERGE|INTO)\\b", Pattern.CASE_INSENSITIVE);
	private static final Pattern CRUD_TOKEN = Pattern.compile(
			"\"(?:[^\"]|\"\")*\"|`(?:[^`]|``)*`|'(?:[^']|'')*'|\\{\\{([a-z_]+)\\}\\}|\\{([a-zA-Z0-9_]+)\\}|[{}]");
	final private static Pattern p_semicolon = Pattern.compile(".*?(?:;|$)", Pattern.DOTALL);

	enum keywords {
		_tagname,
		_level;

		static boolean contains(String key) {
			try {
				keywords.valueOf(key);
			} catch (IllegalArgumentException e) {
				return false;
			}

			return true;
		}

	}

	/** The SqlConnector for transaction. */
	transient private SqlConnector connector = null;

	/** The PreparedStatement to execute queries */
	transient private PreparedStatement preparedStatement = null;

	/** The type of query. */
	transient private SqlKeywords type = SqlKeywords.unknown;

	/** List of SqlQuery with type, the query and parameters **/
	transient private List<SqlQueryInfos> preparedSqlQueries = null;

	/** Holds value of property sqlQuery. */
	private String sqlQuery = "";

	/** Holds value of property maxResult. */
	private String maxResult = "";

	private enum SqlKeywords {
		call, select, update, insert, delete, replace, create_table, drop_table, truncate_table, commit, rollback, doubledash, unknown;
	}

	private enum AutoCommitMode {
		autocommit_off, autocommit_each, autocommit_end;
	}

	/** Holds value of property Auto-commit. */
	public static final int AUTOCOMMIT_OFF = 0;

	public static final int AUTOCOMMIT_EACH = 1;	// jmc 14/05/06

	public static final int AUTOCOMMIT_END = 2;

	private int autoCommit = AutoCommitMode.autocommit_each.ordinal();

	private boolean generateJsonTypes = true;

	/** Holds value of property xmlOutput. */
	private int xmlOutput = XmlMode.flat_element.ordinal();
	private transient XmlMode xmlMode = XmlMode.parse(xmlOutput);

	enum XmlMode {
		raw,						// 0
		auto,						// 1
		element,					// 2
		element_with_attributes,	// 3
		flat_element;				// 4

		static XmlMode parse(int i) {
			return XmlMode.values()[i];
		}

		boolean is(XmlMode mode) {
			return this == mode;
		}

		boolean is(XmlMode... modes) {
			for (XmlMode mode: modes) {
				if (mode == this) {
					return true;
				}
			}
			return false;
		}

		boolean isElement() {
			return is(element, element_with_attributes, flat_element);
		}

		boolean isFlat() {
			return is(raw, flat_element);
		}

		boolean useRowTagName() {
			return is(raw, element_with_attributes, flat_element);
		}

		boolean useColumnName() {
			return is(element, flat_element);
		}
	}

	private transient boolean rollbackDone = false;

	/** Holds value of property xmlGrouping. */
	private boolean xmlGrouping = false;

	private String xmlDefaultRowTagname = "row";

	private String xmlDefaultColumnTagname = "column";

	/** SqlQueryInfos class **/
	public class SqlQueryInfos {

		private String query = "";

		private SqlTransaction sqlTransaction;

		private SqlKeywords type;

		/** Query's ordered parameter names */
		private List<String> orderedParametersList = null;

		/** Just use for the parameterized parameter like {{id}} **/
		private List<String> otherParametersList = null;

		/** Query's parameters map (name and value) */
		private Map<String, Object> parametersMap = new HashMap<>();

		private void findType(){
			if (query.toUpperCase().indexOf("--") == 0)				// == 0 means starts with
				type = SqlKeywords.doubledash;
			else if (query.toUpperCase().indexOf("SELECT") == 0)
				type = SqlKeywords.select;
			else if (query.toUpperCase().indexOf("UPDATE") == 0)
				type = SqlKeywords.update;
			else if (query.toUpperCase().indexOf("INSERT") == 0)
				type = SqlKeywords.insert;
			else if (query.toUpperCase().indexOf("DELETE") == 0)
				type = SqlKeywords.delete;
			else if (query.toUpperCase().indexOf("REPLACE") == 0)
				type = SqlKeywords.replace;
			else if (query.toUpperCase().indexOf("CREATE TABLE") == 0)
				type = SqlKeywords.create_table;
			else if (query.toUpperCase().indexOf("DROP TABLE") == 0)
				type = SqlKeywords.drop_table;
			else if (query.toUpperCase().indexOf("TRUNCATE TABLE") == 0)
				type = SqlKeywords.truncate_table;
			else if (query.toUpperCase().indexOf("COMMIT") == 0)
				type = SqlKeywords.commit;
			else if (query.toUpperCase().indexOf("ROLLBACK") == 0)
				type = SqlKeywords.rollback;
			else if (query.toUpperCase().indexOf("CALL ") != -1)
				type = SqlKeywords.call;
			else
				type = SqlKeywords.unknown;
		}

		public SqlQueryInfos(String thequery, SqlTransaction sqlTransaction, boolean updateDefinitions) throws EngineException {
			this.query = (crudQuery.isEmpty() ? thequery.replace('\n', ' ').replace("\r", "") : thequery).trim();
			this.sqlTransaction = sqlTransaction;
			findType();
			this.query = prepareParameters(updateDefinitions);
		}

		private String prepareParameters(boolean updateDefinitions) throws EngineException {
			orderedParametersList = new ArrayList<>();
			otherParametersList = new ArrayList<>();
			parametersMap.clear();

			if (!crudQuery.isEmpty()) {
				return prepareCrudParameters(SqlCrudQuery.parse(crudQuery), updateDefinitions);
			}
			var expanded = expandSqlFragments(updateDefinitions);
			var parameters = SQL_PARAMETER.matcher(expanded);
			while (parameters.find()) {
				bindParameter(parameters.group(2), updateDefinitions, false);
			}
			return parameters.replaceAll("?");
		}

		private String expandSqlFragments(boolean updateDefinitions) throws EngineException {
			var expanded = query;
			var fragments = SQL_FRAGMENT.matcher(expanded);
			int expansions = 0;
			while (fragments.find()) {
				String name = fragments.group(1);
				String marker = fragments.group();
				if (++expansions > MAX_SQL_FRAGMENT_EXPANSIONS) {
					throw new EngineException("Circular SQL fragment or too many expansions: " + name + ".");
				}
				String value = sqlTransaction.getParameterStringValue(name);
				if (value.contains(marker)) {
					throw new EngineException("Circular SQL fragment or too many expansions: " + name + ".");
				}
				updateVariable(updateDefinitions, name);
				otherParametersList.add(name);
				expanded = expanded.replace(marker, value);
				fragments.reset(expanded);
			}
			return expanded;
		}

		private String prepareCrudParameters(SqlCrudQuery crud, boolean updateDefinitions) throws EngineException {
			var matcher = CRUD_TOKEN.matcher(query);
			var sql = new StringBuilder();
			boolean designTime = sqlTransaction.context == null;
			while (matcher.find()) {
				var marker = matcher.group(1);
				var variable = matcher.group(2);
				String replacement = matcher.group();
				if ("crud_order".equals(marker)) {
					replacement = crud.orderBy(sqlTransaction.getParameterStringValue(SqlCrudQuery.SORT_KEY),
							sqlTransaction.getParameterStringValue(SqlCrudQuery.SORT_DIRECTION));
				} else if ("crud_update".equals(marker) && crud.updateParameter() != null) {
					updateVariable(updateDefinitions, crud.updateParameter());
					var fields = designTime ? crud.columns().keySet() : crud.updateFields(sqlTransaction.getParameterStringValue(crud.updateParameter()));
					var assignments = new ArrayList<String>();
					for (var field : fields) {
						bindParameter(field, updateDefinitions, false);
						assignments.add(crud.columns().get(field));
					}
					replacement = String.join(", ", assignments);
				} else if (variable != null) {
					bindParameter(variable, updateDefinitions, crud.updateParameter() == null
							&& !crud.columns().isEmpty() && (SqlCrudQuery.LIMIT.equals(variable) || SqlCrudQuery.OFFSET.equals(variable)));
					replacement = "?";
				} else if (replacement.startsWith("{") || replacement.equals("}")) {
					throw new EngineException("Unresolved marker in generated CRUD SQL.");
				}
				matcher.appendReplacement(sql, Matcher.quoteReplacement(replacement));
			}
			return matcher.appendTail(sql).toString();
		}

		private void bindParameter(String name, boolean updateDefinitions, boolean pagination) throws EngineException {
			updateVariable(updateDefinitions, name);
			orderedParametersList.add(name);
			if (!parametersMap.containsKey(name)) {
				var value = pagination ? SqlCrudQuery.paginationValue(name, sqlTransaction.getParameterStringValue(name))
						: sqlTransaction.getParameterTypedValue(name);
				parametersMap.put(name, value);
			}
		}

		public String getQuery(){
			return query;
		}

		public SqlKeywords getType(){
			return type;
		}

		public String getProcedure(){
			if (isCallable()) {
				int i = query.toLowerCase().indexOf("call ") + 5;
				if (i >= 5) {
					int j = query.toLowerCase().indexOf("(",i);
					if (j != -1) {
						return query.substring(i, j).trim();
					}
				}
			}
			return "";
		}

		public List<String> getOrderedParametersList(){
			return orderedParametersList;
		}

		public List<String> getOtherParametersList(){
			return otherParametersList;
		}

		public boolean isGeneratedCrud() {
			return !crudQuery.isEmpty();
		}

		public Map<String, Object> getParametersMap(){
			return parametersMap;
		}

		/** One statement: SQL fragments may add others. */
		private boolean isSingle() {
			int end = query.indexOf(';');
			return end == -1 || end == query.length() - 1;
		}

		/** Leaves nothing to commit. What may write or lock is not a read, except in a plain SELECT. */
		public boolean isRead() {
			return type == SqlKeywords.select
					|| (isSingle() && SQL_READ.matcher(query).lookingAt() && !SQL_WRITE_WORD.matcher(query).find());
		}

		public boolean isCallable() {
			if (type == null) findType();
			return SqlKeywords.call.equals(getType());
		}
	}
	/** End of SqlQueryInfos class **/

	public SqlTransaction() {
		super();
	}

	@Override
	public SqlTransaction clone() throws CloneNotSupportedException {
		SqlTransaction clonedObject = (SqlTransaction) super.clone();
		clonedObject.connector = null;
		clonedObject.preparedStatement = null;
		clonedObject.type = type;
		clonedObject.preparedSqlQueries = null;
		clonedObject.rollbackDone = false;
		clonedObject.xsdType = null;
		return clonedObject;
	}

	@Override
	public void setStatisticsOfRequestFromCache() {
		// Nothing to do
	}

	@Override
	public String getRequestString(Context context) {
		return super.getRequestString(context);
	}

	public List<SqlQueryInfos> initializeQueries(boolean updateDefinitions) throws EngineException {
		if (preparedSqlQueries != null ) {
			preparedSqlQueries.clear();
		} else {
			preparedSqlQueries = new ArrayList<SqlQueryInfos>();
		}

		if (!crudQuery.isEmpty()) {
			preparedSqlQueries.add(new SqlQueryInfos(sqlQuery, this, updateDefinitions));
			return preparedSqlQueries;
		}

		// We split the sqlQuery in list array of multiple sqlQuery
		Matcher matcher = p_semicolon.matcher(sqlQuery);
		while (matcher.find()) {
			String query = matcher.group().trim();
			if (!query.replaceAll("Â ", "").isEmpty()) {
				SqlQueryInfos sqlQueryInfos = new SqlQueryInfos(query, this, updateDefinitions);
				// skip sql comments (-- query....)
				if (sqlQueryInfos.getType() != SqlKeywords.doubledash) {
					preparedSqlQueries.add(sqlQueryInfos);
				}
			}
		}

		return preparedSqlQueries;
	}

	@Override
	public Object getParameterValue(String parameterName) throws EngineException {
		Object variableValue = null;

		int variableVisibility = getVariableVisibility(parameterName);

		// Scope parameter
		if (scope != null) {
			variableValue = scope.get(parameterName, scope);
			if (variableValue instanceof Undefined)
				variableValue = null;
			if (variableValue instanceof UniqueTag && ((UniqueTag) variableValue).equals(UniqueTag.NOT_FOUND))
				variableValue = null;
			if (variableValue != null)
				Engine.logBeans.trace("(SqlTransaction) scope value: "+ Visibility.Logs.printValue(parameterName,variableVisibility,variableValue));
		}

		if (variableValue == null) {
			variableValue = super.getParameterValue(parameterName);
		}

		return variableValue = ((variableValue == null)? new String(""):variableValue);
	}

	private String prepareQuery(List<String> logHiddenValues, SqlQueryInfos sqlQueryInfos) throws
	SQLException, ClassNotFoundException, EngineException {

		checkSubLoaded();

		logHiddenValues.clear();
		if (sqlQueryInfos.getOtherParametersList() != null) {
			for (String name : sqlQueryInfos.getOtherParametersList()) {
				if (Visibility.Logs.isMasked(name, getVariableVisibility(name))) {
					logHiddenValues.add(getParameterStringValue(name));
				}
			}
		}

		String preparedSqlQuery = sqlQueryInfos.getQuery();

		// Limit number of result
		if (sqlQueryInfos.getType() == SqlKeywords.select) {
			if (!maxResult.equals("") && preparedSqlQuery.toUpperCase().indexOf("LIMIT") == -1) {
				if (preparedSqlQuery.lastIndexOf(';') == -1)
					preparedSqlQuery += " limit " + maxResult + ";";
				else
					preparedSqlQuery = preparedSqlQuery.substring(0, preparedSqlQuery.lastIndexOf(';')) + " limit " + maxResult + ";";
			}
		}

		if (Engine.logBeans.isDebugEnabled())
			Engine.logBeans.debug("(SqlTransaction) Preparing query '" + Visibility.Logs.replaceValues(logHiddenValues, preparedSqlQuery) + "'.");

		preparedStatement = connector.prepareStatement(preparedSqlQuery, sqlQueryInfos);
		return preparedSqlQuery;
	}

	private void updateVariable(boolean updateDefinitions, String parameterName){
		if (updateDefinitions && (getVariable(parameterName) == null)) {
			try {
				if (!StringUtils.isNormalized(parameterName))
					throw new EngineException("Parameter name is not normalized : \""+parameterName+"\".");

				RequestableVariable variable = new RequestableVariable();
				variable.setName(parameterName);
				variable.setDescription(parameterName);
				variable.setWsdl(Boolean.TRUE);
				variable.setCachedKey(Boolean.TRUE);
				addVariable(variable);

				variable.bNew = true;
				variable.hasChanged = true;
				hasChanged = true;
			} catch(EngineException e) {
				Engine.logBeans.error("Could not add variable '"+parameterName+"' for SqlTransaction '"+ getName() +"'", null);
			}
		}
	}

	private boolean doCommit() {
		boolean inError = false;
		Element sql_output = null;
		try {
			// We set the auto-commit in function of the SqlTransaction parameter: enabled only after the commit, which
			// some databases refuse in this mode
			boolean each = autoCommit == AutoCommitMode.autocommit_each.ordinal();
			if (!each) {
				connector.connection.setAutoCommit(false);
			}

			connector.connection.commit();
			connector.transactionOpen = false;
			connector.commitAtEnd = false;
			if (each) {
				connector.connection.setAutoCommit(true);
			}

			if (Engine.logBeans.isTraceEnabled())
				Engine.logBeans.trace("(SqlTransaction) Explicit commit");

			sql_output = parseResults(0);

		} catch(SQLException excep) {
			inError = true;
			sql_output = parseResults(excep.getMessage(), excep);
		}

		if (sql_output != null) {
			Element outputDocumentRootElement = context.outputDocument.getDocumentElement();
			outputDocumentRootElement.appendChild(sql_output);
			score +=1;
		}

		return inError;
	}

	private boolean doExecute(String query, List<String> logHiddenValues, SqlQueryInfos sqlQueryInfos) throws EngineException, SQLException, ClassNotFoundException {
		Element sql_output = null;
		boolean inError = false;
		try {
			// We set the auto-commit in function of the SqlTransaction parameter
			boolean each = autoCommit == AutoCommitMode.autocommit_each.ordinal();
			connector.connection.setAutoCommit(each);
			if (each && connector.transactionOpen) {
				// setting the auto-commit again has committed what was left open
				connector.transactionOpen = false;
				context.sqlTransactionCommitted();
			}

			// We execute the query
			preparedStatement.execute();
		}
		catch(Exception e) {
			inError = true;
			if (goesOn()) {
				if (Engine.logBeans.isTraceEnabled()) {
					Engine.logBeans.trace("(SqlTransaction) An exception occured :" + e.getMessage());
				}
				boolean inTransaction = autoCommit != AutoCommitMode.autocommit_each.ordinal();
				boolean connectionLost = isConnectionLost(e);
				// without auto-commit yet, what was left open is not committed: the retry would go on without it
				if (!inTransaction && connector.transactionOpen || connectionLost && connector.hasUncommittedChanges()
						&& (e instanceof SQLNonTransientConnectionException || connector.isClosed())) {
					throw connector.lostTransaction(e);
				}
				if (inTransaction && !connectionLost) {
					// The error ends the database transaction: executing the query again on the same transaction cannot
					// succeed (PostgreSQL refuses it with "current transaction is aborted") and would hide this error.
					if (Engine.logBeans.isDebugEnabled()) {
						Engine.logBeans.debug("(SqlTransaction) Query '" + Visibility.Logs.replaceValues(logHiddenValues, query) + "' failed inside a transaction, rolling it back.");
					}
					sql_output = parseResults(e.getMessage(), e);
					inError = doRollback(false);
				} else {
					// Retry once (the connection may have been lost)
					if (Engine.logBeans.isDebugEnabled()) {
						Engine.logBeans.debug("(SqlTransaction) Retry executing query '" + Visibility.Logs.replaceValues(logHiddenValues, query) + "'.");
					}
					if (e instanceof SQLNonTransientConnectionException) {
						Engine.logBeans.debug("(SqlTransaction) SQLNonTransientConnectionException occurs, closing the connector's connection");
						connector.close();
					}
					query = prepareQuery(logHiddenValues, sqlQueryInfos);
					try {
						connector.connection.setAutoCommit(autoCommit == AutoCommitMode.autocommit_each.ordinal());
						// We execute the query
						preparedStatement.execute();

						inError = false;
					} catch(Exception e1) {
						inError = true;
						// The error of the query itself, unless the first attempt only lost the connection
						Exception error = connectionLost ? e1 : e;
						if (error != e1 && Engine.logBeans.isDebugEnabled()) {
							Engine.logBeans.debug("(SqlTransaction) The retry failed too: " + e1.getMessage());
						}
						sql_output = parseResults(error.getMessage(), error);

						// We rollback if error and if in auto commit false mode
						if (inTransaction) {
							inError = doRollback(false);
						}

					}
				}
			}
		}

		if (sql_output != null) {
			Element outputDocumentRootElement = context.outputDocument.getDocumentElement();
			outputDocumentRootElement.appendChild(sql_output);
			score +=1;
		}

		return inError;
	}

	/** Whether the error comes from the connection (lost or closed) rather than from the query. */
	private boolean isConnectionLost(Exception e) {
		if (e instanceof SQLNonTransientConnectionException || e instanceof SQLTransientConnectionException
				|| e instanceof SQLRecoverableException) {
			return true;
		}
		if (e instanceof SQLException sqlException) {
			String sqlState = sqlException.getSQLState();
			if (sqlState != null && sqlState.startsWith("08")) { // SQLSTATE class 08: connection exception
				return true;
			}
		}
		try {
			return connector.connection == null || connector.connection.isClosed();
		} catch (SQLException ex) {
			return true;
		}
	}

	private boolean doRollback(boolean setAutoCommit) {
		Element sql_output = null;
		boolean inError = true;
		try {
			// We set the auto-commit in function of the SqlTransaction parameter: enabled only after the rollback, because
			// enabling it commits the pending changes
			boolean each = autoCommit == AutoCommitMode.autocommit_each.ordinal();
			if (setAutoCommit && !each) {
				connector.connection.setAutoCommit(false);
			}

			connector.connection.rollback();
			connector.transactionOpen = false;
			connector.commitAtEnd = false;
			if (setAutoCommit && each) {
				connector.connection.setAutoCommit(true);
			}

			if (Engine.logBeans.isTraceEnabled()) {
				if (setAutoCommit)
					Engine.logBeans.trace("(SqlTransaction) Explicit rollback");
				else
					Engine.logBeans.trace("(SqlTransaction) Implicit rollback");
			}

			rollbackDone = true;
			sql_output = parseResults(0);
		} catch(SQLException excep) {
			inError = true;
			sql_output = parseResults(excep.getMessage(), excep);
		}

		if (sql_output != null && setAutoCommit) {
			Element outputDocumentRootElement = context.outputDocument.getDocumentElement();
			outputDocumentRootElement.appendChild(sql_output);
		}

		return inError;
	}

	private void getQueryOuts(Element xsd_parent, SqlQueryInfos sqlQueryInfos) throws SQLException {
		if (sqlQueryInfos.isCallable()) {
			Map<String,List<List<Object>>> tables = new LinkedHashMap<String, List<List<Object>>>();
			List<List<Map<String,String>>> rows = new LinkedList<List<Map<String,String>>>();
			List<List<String>> lines = new LinkedList<List<String>>();
			List<String> columnHeaders = new LinkedList<String>();

			// Retrieve column names, class names
			Connection connection = preparedStatement.getConnection();

			int i = 1;
			List<List<Object>> columns = new LinkedList<List<Object>>();
			tables.put("TABLE", columns);
			int numberOfColumns = 0;
			List<Map<String, Object>> parameterList = SqlConnector.getProcedureParameters(connection, sqlQueryInfos);
			for (Map<String, Object> parameterMap : parameterList) {
				Integer columnIndex = i;
				String param_name = (String) parameterMap.get("COLUMN_NAME");
				int param_mode = (Integer) parameterMap.get("COLUMN_TYPE");
				int param_type = (Integer) parameterMap.get("DATA_TYPE");

				String columnName = param_name.isEmpty() ? (getColumnTagname() + i):param_name;
				String columnClassName = SqlConnector.getParameterJavaClass(param_type).getName();

				switch (param_mode) {
				case DatabaseMetaData.procedureColumnInOut :
				case DatabaseMetaData.procedureColumnOut :
				case DatabaseMetaData.procedureColumnReturn :
				case DatabaseMetaData.procedureColumnResult :
				{
					columnHeaders.add(columnName);

					List<Object> column = new ArrayList<Object>(3);
					column.add(columnIndex);
					column.add(columnName);
					column.add(columnClassName);
					columns.add(column);
					numberOfColumns++;
				}
				break;
				case DatabaseMetaData.procedureColumnUnknown :
				case DatabaseMetaData.procedureColumnIn :
				default :
					break;
				}
				i++;
			}

			// Retrieve results
			List<String> line = new ArrayList<String>(Collections.nCopies(numberOfColumns, ""));
			List<Map<String,String>> row = new ArrayList<Map<String,String>>(tables.size());
			int j = 0;
			for(Entry<String,List<List<Object>>> entry : tables.entrySet()) {
				String tableName = entry.getKey();
				Map<String,String> elementTable = new LinkedHashMap<String, String>();
				elementTable.put(keywords._tagname.name(), tableName);
				elementTable.put(keywords._level.name(), (++j) + "0");
				int k = 0;
				for (List<Object> col : entry.getValue()) {
					String columnName = (String) col.get(1);
					int index = (Integer) col.get(0);

					Object ob = null;
					try {
						ob = ((CallableStatement)preparedStatement).getObject(index);
					} catch (Exception e) {
						Engine.logBeans.error("(SqlTransaction) Exception while getting object for column " + index, e);
					}

					String resu = "";
					if (ob != null) {
						if (ob instanceof Clob) {
							Clob clob = (Clob) ob;
							Reader reader = null;
							try {
								reader = clob.getCharacterStream();
								char[] buffer = new char[(int)clob.length()];
								reader.read(buffer);
								resu = new String(buffer);
							} catch (Exception e) {
								Engine.logBeans.error("(SqlTransaction) Exception while getting value for column " + index, e);
							} finally {
								if (reader != null) {
									try {
										reader.close();
									} catch (IOException e) {
										;
									}
								}
							}
						} else if (ob instanceof byte[]) {
							try {
								resu = new String((byte[]) ob, "UTF-8"); // See #3043
							} catch (UnsupportedEncodingException e) {
								Engine.logBeans.error("(SqlTransaction) Exception while getting value for column " + index, e);
							}
						} else {
							resu = ob.toString();
						}
					}
					Engine.logBeans.trace("(SqlTransaction) Retrieved value ("+resu+") for column " + columnName + ", line " + (j-1) + ".");
					line.add(k++, resu);//line.add(line.size()-1, resu);//line.set(index-1, resu);

					int cpt = 1;
					String t = "";
					while (elementTable.containsKey(columnName + t)) {
						t ="_" + String.valueOf(cpt);
						cpt++;
					}

					elementTable.put(columnName + t, resu);
				}
				row.add(elementTable);
			}
			Engine.logBeans.trace("(SqlTransaction) "+ line.toString());
			lines.add(line);
			rows.add(row);

			Engine.logBeans.debug("(SqlTransaction) Query executed successfully (" + numberOfColumns + " result parameters)");

			// Append XSD
			if (xsd_parent != null) {
				Document doc = xsd_parent.getOwnerDocument();
				Element xsd_output = getQueryXsd(doc, tables);
				if (xsd_output != null) {
					Element xsd_appended = (Element) xsd_parent.appendChild(xsd_output);

					/* See if code below is needed */
					//In case of procedure call : remove previous updatecount (not needed for function call)
					Element xsd_previous = (Element) xsd_appended.getPreviousSibling();
					if (xsd_previous != null) {
						//	xsd_parent.removeChild(xsd_previous);
					}
					/**/
				}
			}

			// Show results in connector view
			connector.setData(lines, columnHeaders);

			// Build XML response
			Element sql_output = null;
			if (rows != null) {
				if (xmlMode.isFlat()) {
					sql_output = parseResultsFlat(lines, columnHeaders);
				} else {
					sql_output = parseResultsHierarchical(rows, columnHeaders);
				}
			}

			// Append output results
			if (sql_output != null) {
				generateJsonTypes(tables, sql_output);
				Element outputDocumentRootElement = context.outputDocument.getDocumentElement();
				Element appended = (Element) outputDocumentRootElement.appendChild(sql_output);

				/* See if code below is needed */
				// In case of procedure call : remove previous updatecount (not needed for function call)
				Element previous = (Element) appended.getPreviousSibling();
				if (previous != null) {
					//	outputDocumentRootElement.removeChild(previous);
				}
				/**/
			}
		}
	}

	private void getQueryResults(ResultSet rs, int nb, Element xsd_parent, String query, List<String> logHiddenValues, SqlQueryInfos sqlQueryInfos) throws EngineException, SQLException, UnsupportedEncodingException {
		Map<String,List<List<Object>>> tables = null;
		List<List<Map<String,String>>> rows = null;
		List<String> columnHeaders = null;
		List<List<String>> lines = null;

		int numberOfResults = rs != null ? 0:nb;

		if (rs != null) {
			tables = new LinkedHashMap<String, List<List<Object>>>();
			columnHeaders = new LinkedList<String>();
			lines = new LinkedList<List<String>>();
			rows = new LinkedList<List<Map<String,String>>>();

			// Retrieve column names, class and table names
			String tableNameToUse = "TABLE";
			ResultSetMetaData rsmd = rs.getMetaData();

			if (rsmd == null) throw new EngineException("Invalid query '" + query + "'");

			int numberOfColumns = rsmd.getColumnCount();
			for (int i=1; i <= numberOfColumns; i++) {
				List<List<Object>> columns = null;
				Integer columnIndex = Integer.valueOf(i);
				String columnName = rsmd.getColumnLabel(i);
				columnName = columnName.isEmpty() ? getColumnTagname()+i:columnName;
				String columnClassName = rsmd.getColumnClassName(i);
				String tableName = rsmd.getTableName(i);
				tableNameToUse = (tableName.equals("") ? tableNameToUse:tableName);
				if (tableNameToUse == null) throw new EngineException("Invalid query '" + query + "'");

				if (!tables.containsKey(tableNameToUse)) {
					columns = new LinkedList<List<Object>>();
					tables.put(tableNameToUse, columns);
				}
				else
					columns = tables.get(tableNameToUse);
				columnHeaders.add(columnName);
				List<Object> column = new ArrayList<Object>(3);
				column.add(columnIndex);
				column.add(columnName);
				column.add(columnClassName);
				columns.add(column);
				Engine.logBeans.trace("(SqlTransaction) "+ tableNameToUse+"."+columnName + " (" + columnClassName + ")");
			}

			// Retrieve results
			while (rs.next()) {
				List<String> line = new ArrayList<String>(Collections.nCopies(numberOfColumns, ""));

				List<Map<String,String>> row = new ArrayList<Map<String,String>>(tables.size());
				int j = 0;
				for(Entry<String,List<List<Object>>> entry : tables.entrySet()) {
					String tableName = entry.getKey();
					Map<String,String> elementTable = new LinkedHashMap<String, String>();
					elementTable.put(keywords._tagname.name(), tableName);
					elementTable.put(keywords._level.name(), (++j) + "0");
					for (List<Object> col : entry.getValue()) {
						String columnName = (String) col.get(1);
						int index = (Integer) col.get(0);

						Object ob = null;
						try {
							ob = rs.getObject(index);
						} catch (Exception e) {
							Engine.logBeans.error("(SqlTransaction) Exception while getting object for column " + index, e);
						}

						String resu = "";
						if (ob != null) {
							if (ob instanceof Clob) {
								Clob clob = (Clob) ob;
								Reader reader = null;
								try {
									reader = clob.getCharacterStream();
									char[] buffer = new char[(int)clob.length()];
									reader.read(buffer);
									resu = new String(buffer);
								} catch (Exception e) {
									Engine.logBeans.error("(SqlTransaction) Exception while getting value for column " + index, e);
								} finally {
									if (reader != null) {
										try {
											reader.close();
										} catch (IOException e) {
											;
										}
									}
								}
							} else if (ob instanceof byte[]) {
								try {
									resu = new String((byte[]) ob, "UTF-8"); // See #3043
								} catch (UnsupportedEncodingException e) {
									Engine.logBeans.error("(SqlTransaction) Exception while getting value for column " + index, e);
								}
							} else {
								resu = ob.toString();
							}
						}
						Engine.logBeans.trace("(SqlTransaction) Retrieved value ("+resu+") for column " + columnName + ", line " + (j-1) + ".");
						line.set(index-1, resu);

						int cpt = 1;
						String t = "";
						while (elementTable.containsKey(columnName + t)) {
							t ="_" + String.valueOf(cpt);
							cpt++;
						}

						elementTable.put(columnName + t, resu);
					}
					row.add(elementTable);
				}
				Engine.logBeans.trace("(SqlTransaction) "+ line.toString());
				lines.add(line);
				rows.add(row);
				numberOfResults++;
			}
		}

		if ((rs == null) && (sqlQueryInfos.getType() == SqlKeywords.select)) {
			Engine.logBeans.warn("(SqlTransaction) Could not execute query '" + Visibility.Logs.replaceValues(logHiddenValues, query) + "'");
		} else {
			Engine.logBeans.debug("(SqlTransaction) Query executed successfully (" + numberOfResults + " results)");
		}

		// Append XSD
		if (xsd_parent != null) {
			Document doc = xsd_parent.getOwnerDocument();
			Element xsd_output = getQueryXsd(doc, tables);
			if (xsd_output != null) {
				xsd_parent.appendChild(xsd_output);
			}
		}

		// Show results in connector view
		connector.setData(lines, columnHeaders);

		// Build XML response
		Element sql_output = null;
		if (rows != null) {
			if (xmlMode.isFlat()) {
				sql_output = parseResultsFlat(lines, columnHeaders);
			} else {
				sql_output = parseResultsHierarchical(rows, columnHeaders);
			}
		}
		else if (nb >= 0) {
			sql_output = parseResults(nb);
		}

		if (sql_output != null) {
			generateJsonTypes(tables, sql_output);
			Element outputDocumentRootElement = context.outputDocument.getDocumentElement();
			outputDocumentRootElement.appendChild(sql_output);
		}
	}

	private Element getQueryXsd(Document doc, Map<String,List<List<Object>>> tables) {
		Element xsd_sql_output = null;
		if (Engine.isStudioMode()) {
			xsd_sql_output = doc.createElement("xsd:element");
			xsd_sql_output.setAttribute("name","sql_output");
			xsd_sql_output.setAttribute("minOccurs","0");
			xsd_sql_output.setAttribute("maxOccurs","1");

			if (tables == null) {
				xsd_sql_output.setAttribute("type","xsd:string");
			}
			else {
				Element parentElt = xsd_sql_output, child = null;
				boolean firstLoop = true;
				for(Entry<String,List<List<Object>>> entry : tables.entrySet()) {
					if (firstLoop) {
						parentElt = (Element)parentElt.appendChild(doc.createElement("xsd:complexType"));
						if (generateJsonTypes) {
							Element attr = doc.createElement("xsd:attribute");
							attr.setAttribute("name", "type");
							attr.setAttribute("type", "xsd:string");
							attr.setAttribute("use", "required");
							attr.setAttribute("fixed", "array");
							parentElt.appendChild(attr);
						}
						parentElt = (Element)parentElt.appendChild(doc.createElement("xsd:sequence"));
					} else if (xmlMode.is(XmlMode.auto)) {
						parentElt = (Element)parentElt.appendChild(doc.createElement("xsd:sequence"));
					}

					String tableName = entry.getKey();
					child = doc.createElement("xsd:element");
					child.setAttribute("name", xmlMode.useRowTagName() ? getRowTagname() : tableName);
					child.setAttribute("minOccurs","0");
					child.setAttribute("maxOccurs","unbounded");
					if (!xmlMode.isFlat() || firstLoop) {
						parentElt = (Element)parentElt.appendChild(child);
						parentElt = (Element)parentElt.appendChild(doc.createElement("xsd:complexType"));

						if (xmlMode.is(XmlMode.element_with_attributes)) {
							child = doc.createElement("xsd:attribute");
							child.setAttribute("name", "name");
							child.setAttribute("fixed", tableName);
							parentElt.appendChild(child);
						}

						if (generateJsonTypes && xmlMode.isFlat()) {
							child = doc.createElement("xsd:attribute");
							child.setAttribute("name", "type");
							child.setAttribute("type", "xsd:string");
							child.setAttribute("use", "required");
							child.setAttribute("fixed", "object");
							parentElt.appendChild(child);
						}
					}

					boolean firstLoop_ = true;
					for (List<Object> col : entry.getValue()) {
						if (firstLoop_ && xmlMode.isElement()) {
							child = doc.createElement("xsd:sequence");
							parentElt = (Element) parentElt.appendChild(child);
						}
						String columnName = StringUtils.normalize((String) col.get(1));
						String columnClassName = (String) col.get(2);
						String type = null;

						if (columnClassName.equalsIgnoreCase("java.lang.Integer")) {
							type = "xsd:integer";
						} else if (columnClassName.equalsIgnoreCase("java.lang.Double")) {
							type = "xsd:double";
						} else if (columnClassName.equalsIgnoreCase("java.lang.Long")) {
							type = "xsd:long";
						} else if (columnClassName.equalsIgnoreCase("java.lang.Short")) {
							type = "xsd:short";
						} else if (columnClassName.equalsIgnoreCase("java.sql.Timestamp")) {
							type = "xsd:dateTime";
						} else {
							type = "xsd:string";
						}

						if (xmlMode.useColumnName()) {
							child = doc.createElement("xsd:element");
							child.setAttribute("name", columnName);
							parentElt.appendChild(child);

							if (generateJsonTypes && xmlMode.is(XmlMode.flat_element)) {
								child.appendChild(child = doc.createElement("xsd:complexType"));
								child.appendChild(child = doc.createElement("xsd:simpleContent"));
								child.appendChild(child = doc.createElement("xsd:extension"));
								child.setAttribute("base", type);
								child.appendChild(child = doc.createElement("xsd:attribute"));
								child.setAttribute("name", "type");
								child.setAttribute("type", "xsd:string");
								child.setAttribute("use", "required");
								child.getParentNode().appendChild(child = doc.createElement("xsd:attribute"));
								child.setAttribute("name", "originalKeyName");
								child.setAttribute("type", "xsd:string");
							} else {
								child.setAttribute("type",type);
							}
						} else if (xmlMode.is(XmlMode.element_with_attributes)) {
							Element xsdElement = doc.createElement("xsd:element");
							xsdElement.setAttribute("name",getColumnTagname());
							parentElt.appendChild(xsdElement);

							Element xsdComplexType = doc.createElement("xsd:complexType");
							xsdElement.appendChild(xsdComplexType);

							Element xsdSimpleContent = doc.createElement("xsd:simpleContent");
							xsdComplexType.appendChild(xsdSimpleContent);

							Element xsdExtension = doc.createElement("xsd:extension");
							xsdExtension.setAttribute("base", type);
							xsdSimpleContent.appendChild(xsdExtension);

							Element xsdAttribute = doc.createElement("xsd:attribute");
							xsdAttribute.setAttribute("name", "name");
							xsdAttribute.setAttribute("fixed", columnName);
							xsdAttribute.setAttribute("type", "xsd:string");
							xsdExtension.appendChild(xsdAttribute);
						} else {
							child = doc.createElement("xsd:attribute");
							child.setAttribute("name",columnName);
							child.setAttribute("type",type);
							parentElt.appendChild(child);
						}
						firstLoop_ = false;
					}
					firstLoop = false;
				}
			}
		}
		return xsd_sql_output;
	}

	@Override
	public void runCore() throws EngineException {
		EngineException lost = null;
		try {
			// Create an empty list for hidden variable values
			List<String> logHiddenValues = new ArrayList<String>();

			connector = ((SqlConnector) parent);
			rollbackDone = false;

			if (!goesOn())
				return;

			connector.commitAtEnd = false;

			// We check variables and initialize queries if we have a change
			if (!crudQuery.isEmpty()) {
				preparedSqlQueries = initializeQueries(false);
			} else if (!checkVariables(preparedSqlQueries)) {
				preparedSqlQueries = initializeQueries(true);
			}

			if (preparedSqlQueries.size() > 0) {
				if (!preparedSqlQueries.get(0).getParametersMap().isEmpty()) {
					preparedSqlQueries.get(0).getParametersMap().get(preparedSqlQueries.get(0).getOrderedParametersList().get(0));
				}
			}

			// Start generating the response schema
			Element xsd_parent = getSchemaContainerElement();

			boolean inError = false;
			for (SqlQueryInfos sqlQueryInfos : preparedSqlQueries) {
				// Prepare the query and retrieve its type
				String query = prepareQuery(logHiddenValues, sqlQueryInfos);

				if (!goesOn())
					return;

				// Execute the SELECT query
				SqlKeywords queryType = sqlQueryInfos.getType();
				lost = context.lostSqlTransaction(queryType == SqlKeywords.commit || queryType == SqlKeywords.rollback);
				if (lost != null) {
					throw lost;
				}
				switch(queryType) {
				case commit:
				{
					inError = doCommit();
				}
				break;

				case rollback:
				{
					inError = doRollback(true);
				}
				break;

				case call:
				case select:
				case replace:
				case create_table:
				case drop_table:
				case truncate_table:
				case update:
				case insert:
				case delete:
				case unknown:
				{
					// execute query
					inError = doExecute(query, logHiddenValues, sqlQueryInfos);

					// retrieve and append results/outputs, build inner xsd
					if (!inError) {
						connector.onlyReads = sqlQueryInfos.isRead() && (connector.onlyReads || !connector.hasUncommittedChanges());
						connector.commitAtEnd = autoCommit == AutoCommitMode.autocommit_end.ordinal()
								&& (connector.hasUncommittedChanges() || !sqlQueryInfos.isRead());
						connector.transactionOpen = autoCommit == AutoCommitMode.autocommit_off.ordinal()
								&& (connector.transactionOpen || queryType != SqlKeywords.select);
						try {
							boolean bContinue = true;
							ResultSet rs = null;
							Integer nb = -1;

							// append query results (resulset or update count)
							do {
								if (!goesOn())
									return;

								rs = preparedStatement.getResultSet();
								if (rs == null) {
									nb = preparedStatement.getUpdateCount();
								}

								if (rs != null || nb != -1) {
									getQueryResults(rs, nb, xsd_parent, query, logHiddenValues, sqlQueryInfos);
									if (!preparedStatement.getMoreResults()) {
										bContinue = preparedStatement.getUpdateCount() != -1;
									}
									if (rs != null) {
										try {
											rs.close();
										} catch(Exception e) {}
										rs = null;
									}
									nb = -1;
								}
								else {
									bContinue = false;
								}

							} while (bContinue);

							// append procedure/function outputs (callable statement only)
							getQueryOuts(xsd_parent, sqlQueryInfos);
						}
						catch (SQLException e) {
							inError = true;
							Element sql_output = parseResults(e.getMessage(), e);
							if (sql_output != null) {
								Element outputDocumentRootElement = context.outputDocument.getDocumentElement();
								outputDocumentRootElement.appendChild(sql_output);
							}
						}
					}
				}
				break;
				default:
					break;
				}

				score += 1;

				// Close statement and current resulset if exist
				if (preparedStatement != null)
					preparedStatement.close();

				if (!goesOn())
					return;

				if (inError)
					break;
			}

			// We commit if auto-commit parameter is false
			if (!rollbackDone && (autoCommit == AutoCommitMode.autocommit_end.ordinal())) {
				try {
					connector.connection.commit();
					connector.commitAtEnd = false;
					context.sqlTransactionCommitted();
				} catch(SQLException excep) {
					inError = true;
					Element sql_output = parseResults(excep.getMessage(), excep);
					if (sql_output != null) {
						Element outputDocumentRootElement = context.outputDocument.getDocumentElement();
						outputDocumentRootElement.appendChild(sql_output);
					}
				}
			}

			// Store learned schema
			if (Engine.isStudioMode() && xsd_parent != null) {
				Document doc = xsd_parent.getOwnerDocument();
				if (doc != null) {
					String prettyPrintedText = XMLUtils.prettyPrintDOM(doc);
					prettyPrintedText = prettyPrintedText.substring(prettyPrintedText.indexOf("<xsd:"));
					xsdType = prettyPrintedText;
				}
			}

			// A failed transaction gives its connection back to the pool, which checks it before handing it out again:
			// a connection left inside a failed database transaction (by a BEGIN in the query, for example) no longer
			// makes the next transactions of the context fail.
			if (inError) {
				connector.close();
			}
		}
		catch (Exception e) {
			connector.setData(null,null);
			connector.close();
			throw e == lost ? lost : new EngineException("An unexpected error occured while executing transaction. Could not execute the SQL query.",e);
		}
		finally {
			try {
				if (preparedStatement != null)
					preparedStatement.close();
			}
			catch(SQLException e) {;}
			preparedStatement = null;
		}
	}

	private void generateJsonTypes(Map<String, List<List<Object>>> tables, Element sql_out) {
		try {
			if (generateJsonTypes) {
				TwsCachedXPathAPI xpathApi = context.getXpathApi();
				if (Engine.logBeans.isTraceEnabled()) {
					Engine.logEngine.trace("(SqlTransaction) sql_output before json: " + XMLUtils.prettyPrintDOM(sql_out));
					Engine.logEngine.trace("(SqlTransaction) tables before json: " + tables);
				}
				if (tables != null) {
					sql_out.setAttribute("type", "array");

					if (xmlMode == XmlMode.flat_element) {
						int k = 0;
						Map<Integer, Pair<String, String>> types = new HashMap<Integer, Pair<String, String>>();
						for (List<List<Object>> columns: tables.values()) {
							for (List<Object> col: columns) {
								String cls = ((String) col.get(2)).toLowerCase();
								String type = "string";
								if (cls.startsWith("java.lang.")) {
									type = cls.substring(10);
								}
								if (types.size() == 0 && (Integer) col.get(0) > 1) { // case first column index > 1 (OUT parameter)
									k = (Integer) col.get(0) - 1;
								}
								types.put((Integer) col.get(0) - k, ImmutablePair.of((String) col.get(1), type));
							}
						}
						NodeList rows = xpathApi.selectNodeList(sql_out, "./*");
						for (int i = 0; i < rows.getLength(); i++) {
							Element row = ((Element) rows.item(i));
							row.setAttribute("type", "object");
							if (types != null) {
								NodeList fields = xpathApi.selectNodeList(row, "*");
								for (int j = 0; j < fields.getLength(); j++) {
									Element field = ((Element) fields.item(j));
									Pair<String, String> info = types.get(j + 1);
									if (info != null) {
										String type = info.getRight();
										if (!"string".equals(type) && org.apache.commons.lang3.StringUtils.isBlank(field.getTextContent())) {
											// see #686, useful for JSON requester
											type = "null";
										}
										field.setAttribute("type", type);
										if (!field.getTagName().equals(info.getLeft())) {
											field.setAttribute("originalKeyName", info.getLeft());
										}
									}
								}
							}
						}
					}
				} else {
					sql_out.setAttribute("type", "string");
				}
			}
		} catch (Exception e) {
			Engine.logEngine.error("(SqlTransaction) Unabled to generate output json types for "+ this.getName(), e);
		}
	}

	private Element getSchemaContainerElement() {
		if (Engine.isStudioMode()) {
			Document doc = createDOM(getEncodingCharSet());
			xsdType = "";
			Element element = doc.createElement("xsd:complexType");
			element.setAttribute("name", getXsdTypePrefix() + getName() +"Response");
			doc.appendChild(element);

			Element all = doc.createElement("xsd:all");
			element.appendChild(all);

			Element cnv_error = doc.createElement("xsd:element");
			cnv_error.setAttribute("name","error");
			cnv_error.setAttribute("type", "p_ns:ConvertigoError");
			cnv_error.setAttribute("minOccurs","0");
			cnv_error.setAttribute("maxOccurs","1");
			all.appendChild(cnv_error);

			return all;
		}
		return null;
	}

	private boolean checkVariables(List<SqlQueryInfos> sqlQueries) throws EngineException {

		if (sqlQueries != null) {
			for(SqlQueryInfos sqlQuery : sqlQueries){
				var variables = sqlQuery.getParametersMap();
				if (sqlQuery.orderedParametersList != null && variables != null){
					if (sqlQuery.orderedParametersList.size() != 0 && variables.size() != 0){
						for (String key : sqlQuery.orderedParametersList){
							String valueKey = getParameterStringValue(key);
							var valueVar = variables.get(key);
							if (!valueKey.equals(valueVar)) {
								return false;
							}
						}
					}
				}

				if (sqlQuery.otherParametersList != null && sqlQuery.otherParametersList.size() != 0) {
					for (String key : sqlQuery.otherParametersList){
						String valueKey = getParameterStringValue(key);
						var valueVar = variables.get(key);
						if (!valueKey.equals(valueVar)) {
							return false;
						}
					}
				}
			}
		} else {
			initializeQueries(true);
			return checkVariables(preparedSqlQueries);
		}

		return true;
	}

	public List<SqlQueryInfos> getPreparedSqlQueries(){
		return preparedSqlQueries;
	}


	@Override
	protected void cleanup() {
		if (connector == null)
			connector = ((SqlConnector) parent);
		runningThread.timedOutConnector = connector;
		endWait();
		connector.close();
	}

	@Override
	public void abort() {
		super.abort();
		endWait();
	}

	/** The running thread may already be the one of the next request: the current one knows its own timeout. */
	private boolean goesOn() {
		return runningThread.bContinue && !((SqlConnector) parent).isTimedOut();
	}

	/** The thread holds the connector while it waits for a connection. */
	private void endWait() {
		var manager = Engine.theApp.sqlConnectionManager;
		if (manager != null) {
			manager.endWait((SqlConnector) parent);
		}
	}

	private transient String xsdType = null;

	@Override
	public String generateWsdlType(Document document) throws Exception {
		if (xsdType == null) {
			return super.generateWsdlType(document);
		}
		return xsdType;
	}

	private Element parseResults(String errorMessageSQL, Exception exception) {
		if (Engine.logBeans.isTraceEnabled())
			Engine.logBeans.trace("(SqlTransaction) An exception occured :" + errorMessageSQL, exception);

		Document doc = createDOM(getEncodingCharSet());
		Node document = doc.appendChild(doc.createElement("document"));
		Node sqlOutput  = document.appendChild(doc.createElement("sql_output"));
		sqlOutput.appendChild(doc.createTextNode(errorMessageSQL));

		Document output = context.outputDocument;
		Element elt = (Element) output.importNode(sqlOutput, true);

		Element error = output.createElement("error");
		ConvertigoError err = ConvertigoError.initError(-1, ErrorType.Project, exception);
		try {
			err.appendOutputNodes(error, context, false);
			Node last = error.getLastChild();
			if (last != null && last.getNodeName().equals("stacktrace")) {
				((Element) last).setTextContent("");
			}
			output.getDocumentElement().appendChild(error);
		} catch (Exception e) {
		}
		return elt;
	}

	private Element parseResults(int num) {
		Document doc = createDOM(getEncodingCharSet());
		Node document = doc.appendChild(doc.createElement("document"));
		Node sqlOutput  = document.appendChild(doc.createElement("sql_output"));
		sqlOutput.appendChild(doc.createElement("result").appendChild(doc.createTextNode(num+" row(s) updated")));
		doc.getDocumentElement().appendChild(sqlOutput);

		Document output = context.outputDocument;
		Element elt = (Element)output.importNode(sqlOutput,true);
		return elt;
	}

	private Element parseResultsFlat(List<List<String>> lines, List<String> columnHeaders) {
		Document doc = createDOM(getEncodingCharSet());
		Element document = (Element) doc.appendChild(doc.createElement("document"));
		Element sqlOutput = (Element) document.appendChild(doc.createElement("sql_output"));
		Element element = null;

		if (columnHeaders.size() > 0) {
			for (List<String> line : lines) {
				element = doc.createElement(getRowTagname());

				Iterator<String> lineIterator = line.iterator();
				for (String columnName : columnHeaders) {
					if (columnName.isEmpty()) {
						columnName = getColumnTagname();
					}
					String normalizedColumnName = StringUtils.normalize(columnName);
					String value = lineIterator.next();

					if (xmlMode.is(XmlMode.raw)) {
						int x = 1;
						String t = "";
						while (!element.getAttribute(normalizedColumnName + t).equals("")) {
							t ="_" + String.valueOf(x);
							x++;
						}

						element.setAttribute(normalizedColumnName + t,value);
					} else if (xmlMode.is(XmlMode.flat_element)) {
						Node node = doc.createElement(normalizedColumnName);
						node.setTextContent(value);
						element.appendChild(node);
					}
				}

				sqlOutput.appendChild(element);
			}
		}

		doc.getDocumentElement().appendChild(sqlOutput);

		Document output = context.outputDocument;
		Element elt = (Element) output.importNode(sqlOutput, true);
		return elt;
	}

	private Element parseResultsHierarchical(List<List<Map<String,String>>> rows, List<String> columnHeaders) {
		Document doc = createDOM(getEncodingCharSet());
		Node document = doc.appendChild(doc.createElement("document"));
		Node sqlOutput = document.appendChild(doc.createElement("sql_output"));
		Map<Object, Element> elements = new HashMap<Object, Element>();
		Element element = null;
		int i = -1;

		if (columnHeaders.size() > 0) {
			for (List<Map<String,String>> row : rows) {
				Element parent = (Element)sqlOutput;
				//int parentLevel = 0;
				++i;

				for(Map<String,String> rowElt : row) {
					String tag = "row" + i;
					//int level = Integer.parseInt((String)rowElt.get(keywords._level.name()),10);
					Engine.logBeans.trace("(SqlTransaction) row" + i + " " + rowElt.toString());

					boolean exist = xmlMode.isFlat() ? elements.containsKey(tag) : elements.containsKey(rowElt);

					if (exist) {
						element = (Element)elements.get(rowElt);
						if (xmlGrouping) {
							if (!parent.equals(sqlOutput)) {
								Node topOfElement = element;
								while (!topOfElement.getParentNode().equals(sqlOutput))
									topOfElement = topOfElement.getParentNode();
								Node topOfParent = parent;
								while (!topOfParent.getParentNode().equals(sqlOutput))
									topOfParent = topOfParent.getParentNode();

								if (!topOfParent.equals(topOfElement))
									exist = false;
							}
						} else exist = false;
					}
					if (!exist) {
						String tagName;

						if (xmlMode.is(XmlMode.element_with_attributes)) {
							tagName = getRowTagname();
						}
						else {
							tagName = StringUtils.normalize(rowElt.get(keywords._tagname.name()));
						}

						element = doc.createElement(tagName);

						if (xmlMode.is(XmlMode.element_with_attributes)) {
							element.setAttribute("name", rowElt.get(keywords._tagname.name()));
						}

						for (String columnName : rowElt.keySet()) {
							if (!keywords.contains(columnName)) {

								String value = rowElt.get(columnName);
								if (xmlMode.is(XmlMode.auto)) {
									element.setAttribute(StringUtils.normalize(columnName),value);
								}
								else if (xmlMode.is(XmlMode.element)) {
									Node node = doc.createElement(StringUtils.normalize(columnName));
									node.appendChild(doc.createTextNode(value));
									element.appendChild(node);
								}
								else if (xmlMode.is(XmlMode.element_with_attributes)) {
									Element node = doc.createElement(getColumnTagname());
									node.setAttribute("name", columnName);
									node.appendChild(doc.createTextNode(value));
									element.appendChild(node);
								}
							}
						}

						if (xmlMode.is(XmlMode.element, XmlMode.element_with_attributes, XmlMode.auto)) {
							elements.put(rowElt, element);
						}

						parent.appendChild(element);
						Engine.logBeans.trace("(SqlTransaction) parent.appendChild(" + element.toString() + ")");

					}

					//parentLevel = level;
					parent = element;
				}
			}
		}

		doc.getDocumentElement().appendChild(sqlOutput);

		Document output = context.outputDocument;
		Element elt = (Element)output.importNode(sqlOutput,true);
		return elt;
	}

	static public Document createDOM(String encodingCharSet) {
		Engine.logBeans.debug("(SqlTransaction) XalanServlet: creating DOM");

		Document document = XMLUtils.getDefaultDocumentBuilder().newDocument();

		Engine.logBeans.debug("(SqlTransaction) XML class: " + document.getClass().getName());

		ProcessingInstruction pi = document.createProcessingInstruction("xml", "version=\"1.0\" encoding=\"" + encodingCharSet + "\"");
		document.appendChild(pi);

		return document;
	}

	private String crudQuery = "";

	public String getCrudQuery() {
		return crudQuery;
	}

	public void setCrudQuery(String crudQuery) {
		this.crudQuery = crudQuery;
	}

	/**
	 * Getter for property sqlQuery
	 * @return String
	 */
	public String getSqlQuery() {
		return sqlQuery;
	}

	/**
	 * Setter for property sqlQuery
	 * @param String
	 */
	public void setSqlQuery(String string) {
		sqlQuery = string;
	}

	/**
	 * Getter for property xmlOutput
	 * @return int
	 */
	public int getXmlOutput() {
		return xmlOutput;
	}

	/**
	 * Setter for property xmlOutput
	 * @param String
	 */
	public void setXmlOutput(int type) {
		xmlOutput = type;
		xmlMode = XmlMode.parse(xmlOutput);
	}

	/**
	 * Getter for property xmlGrouping
	 * @return boolean
	 */
	public boolean getXmlGrouping() {
		return xmlGrouping;
	}

	/**
	 * Setter for property xmlGrouping
	 * @param boolean
	 */
	public void setXmlGrouping(boolean group) {
		xmlGrouping = group;
	}
	/**
	 * Getter for MaxResult
	 * @return String
	 */
	public String getMaxResult() {
		return maxResult;
	}
	/**
	 * Setter for MaxResult
	 * @param String
	 */
	public void setMaxResult(String maxResult) {
		this.maxResult = maxResult;
	}

	public int getAutoCommit() {
		return autoCommit;
	}

	public void setAutoCommit(int autoCommit) {
		this.autoCommit = autoCommit;
	}

	public String getXmlDefaultRowTagname() {
		return xmlDefaultRowTagname;
	}

	public void setXmlDefaultRowTagname(String xmlDefaultRowTagname) {
		this.xmlDefaultRowTagname = xmlDefaultRowTagname;
	}

	public String getXmlDefaultColumnTagname() {
		return xmlDefaultColumnTagname;
	}

	public void setXmlDefaultColumnTagname(String xmlDefaultColumnTagname) {
		this.xmlDefaultColumnTagname = xmlDefaultColumnTagname;
	}

	private String getRowTagname() {
		String tagname = getXmlDefaultRowTagname();
		tagname = tagname.equals("") ? "row":tagname;
		return StringUtils.normalize(tagname);
	}

	private String getColumnTagname() {
		String tagname = getXmlDefaultColumnTagname();
		tagname = tagname.equals("") ? "column":tagname;
		return StringUtils.normalize(tagname);
	}

	public boolean isGenerateJsonTypes() {
		return generateJsonTypes;
	}

	public void setGenerateJsonTypes(boolean generateJsonTypes) {
		this.generateJsonTypes = generateJsonTypes;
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

		if (VersionUtils.compare(version, "7.4.7") < 0) {
			generateJsonTypes = false;
			hasChanged = true;
			Engine.logBeans.warn("[WriteFileStep] The object \"" + getName()+ "\" has been updated to 7.4.7 version");
		}
	}

	private transient String pendingSchemaTypes;

	public void setPendingSchemaTypes(String schemaTypes) {
		this.pendingSchemaTypes = schemaTypes;
	}

	public String takePendingSchemaTypes() {
		var schema = pendingSchemaTypes;
		pendingSchemaTypes = null;
		return schema;
	}

	@Override
	public void setParent(DatabaseObject databaseObject) {
		super.setParent(databaseObject);
		if (databaseObject != null && pendingSchemaTypes != null) {
			writeSchemaToFile(takePendingSchemaTypes());
		}
	}
}
