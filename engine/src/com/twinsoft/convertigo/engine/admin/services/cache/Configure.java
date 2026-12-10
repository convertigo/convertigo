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

package com.twinsoft.convertigo.engine.admin.services.cache;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.Properties;

import jakarta.servlet.http.HttpServletRequest;

import org.w3c.dom.Document;
import org.w3c.dom.Element;

import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.admin.services.ServiceException;
import com.twinsoft.convertigo.engine.admin.services.XmlService;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition.Type;
import com.twinsoft.convertigo.engine.admin.util.ServiceUtils;
import com.twinsoft.convertigo.engine.cache.CacheManager;
import com.twinsoft.convertigo.engine.cache.DatabaseCacheManager;
import com.twinsoft.convertigo.engine.sync.SharedWorkspaceSyncManager;
import com.twinsoft.convertigo.engine.util.Crypto2;
import com.twinsoft.convertigo.engine.util.PropertiesUtils;
import com.twinsoft.convertigo.engine.util.SqlRequester;

@ServiceDefinition(
		name = "Configure",
		roles = { Role.WEB_ADMIN, Role.CACHE_CONFIG },
		parameters = {
				@ServiceParameterDefinition(
						name = "cacheType",
						description = "the cache type, file by default",
						values = { "file", "database" }
					),
				@ServiceParameterDefinition(
						name = "create",
						description = "any value to create the cache table, for a database cache"
					),
				@ServiceParameterDefinition(
						name = "cacheTableName",
						description = "the name of the cache table"
					),
				@ServiceParameterDefinition(
						name = "databaseDriver",
						description = "the database type",
						values = { "mysql", "mariadb", "oracle", "postgresql", "sqlserver" }
					),
				@ServiceParameterDefinition(
						name = "databaseType",
						description = "alias of databaseDriver",
						values = { "mysql", "mariadb", "oracle", "postgresql", "sqlserver" }
					),
				@ServiceParameterDefinition(
						name = "databaseServerName",
						description = "the host of the database server"
					),
				@ServiceParameterDefinition(
						name = "serverName",
						description = "alias of databaseServerName"
					),
				@ServiceParameterDefinition(
						name = "databaseServerPort",
						description = "the port of the database server",
						type = ServiceParameterDefinition.Type.INTEGER
					),
				@ServiceParameterDefinition(
						name = "port",
						description = "alias of databaseServerPort",
						type = ServiceParameterDefinition.Type.INTEGER
					),
				@ServiceParameterDefinition(
						name = "databaseName",
						description = "the name of the database"
					),
				@ServiceParameterDefinition(
						name = "user",
						description = "the database user"
					),
				@ServiceParameterDefinition(
						name = "userName",
						description = "alias of user"
					),
				@ServiceParameterDefinition(
						name = "password",
						description = "the password of the database user"
					),
				@ServiceParameterDefinition(
						name = "userPassword",
						description = "alias of password"
					)
		},
		returnValue = "the result of the configuration",
		description = "Configures the cache of the responses, in files or in a database."
	)
public class Configure extends XmlService {
	
	Document document;	
	Element root;

	Properties dbCacheProp = new Properties();
	String dbCachePropFileName = null;
	
	String sqlServerDriver = "net.sourceforge.jtds.jdbc.Driver";
	String mySQLDriver = "com.mysql.jdbc.Driver";
	String oracleDriver = "oracle.jdbc.driver.OracleDriver";
	String mariadbDriver = "org.mariadb.jdbc.Driver";
	String postgresqlDriver = "org.postgresql.Driver";
	
	String cacheManagerDatabaseType = "com.twinsoft.convertigo.engine.cache.DatabaseCacheManager";
	String cacheManagerFileType = "com.twinsoft.convertigo.engine.cache.FileCacheManager";
	
	String cacheType;

	protected void getServiceResult(HttpServletRequest request, Document document) throws Exception {
			
		this.document = document;
		root = document.getDocumentElement();		
		boolean propertiesChanged = false;
		
		cacheType = request.getParameter("cacheType");
		if( cacheManagerDatabaseType.equals(cacheType) || "database".equals(cacheType)) {
			cacheType = cacheManagerDatabaseType;
		} else {
			cacheType = cacheManagerFileType;
		}
		
		dbCachePropFileName = Engine.CONFIGURATION_PATH + DatabaseCacheManager.DB_PROP_FILE_NAME;
		PropertiesUtils.load(dbCacheProp, dbCachePropFileName);

		try {
			propertiesChanged = saveProps(request);
		} catch(Exception e) {			
			throw new ServiceException("Unable to save the cache manager properties.",e.getCause());
		}
		
		String create = request.getParameter("create");	
		if (create != null && cacheType.equals(cacheManagerDatabaseType)) {
			boolean dbCreationSupport = true;
			String databaseDriver = dbCacheProp.getProperty("jdbc.driver.class_name");
			String sqlCreateTableFileName = "/create_cache_table_";
			String sqlTest = "select * from CacheTable limit 1";
			String sqlRequest = "";
			
			if (sqlServerDriver.equals(databaseDriver)) {
				sqlCreateTableFileName += "sqlserver.sql";
				sqlTest = "select top 1 * FROM CacheTable";
			} else if (mySQLDriver.equals(databaseDriver) || mariadbDriver.equals(databaseDriver)) {
				sqlCreateTableFileName += "mysql.sql";
				sqlTest = "select * from CacheTable limit 1";
			} else if (oracleDriver.equals(databaseDriver)) {
				sqlCreateTableFileName += "oracle.sql";
				sqlTest = "select * from CacheTable where rownum <= 1";
				dbCreationSupport = false;
			} else if (postgresqlDriver.equals(databaseDriver)) {
				sqlCreateTableFileName += "postgresql.sql";
				sqlTest = "select * from CacheTable limit 1";
			}
			
			if (dbCreationSupport) {
				// Create Cache table into Database
				String fileName = Engine.WEBAPP_PATH + "/WEB-INF/sql" + sqlCreateTableFileName;
				BufferedReader br = new BufferedReader(new FileReader(fileName.toString()));
				
				try {
					SqlRequester sqlRequester = null;
					java.sql.Statement statement = null;
					while ((sqlRequest = br.readLine()) != null) {
						try {
							sqlRequester = new SqlRequester(DatabaseCacheManager.DB_PROP_FILE_NAME);
							sqlRequester.open();

							String cacheTableName = sqlRequester.getProperty(DatabaseCacheManager.PROPERTIES_SQL_CACHE_TABLE_NAME,"CacheTable");
							sqlRequest = sqlRequest.substring(0, sqlRequest.length() - 1);
							sqlRequest = sqlRequest.replaceAll("CacheTable", cacheTableName);						
							
							statement = sqlRequester.connection.createStatement();
							statement.execute(sqlRequest);
							ServiceUtils.addMessage(document, root, "Request: \"" + sqlRequest + "\" executed.", "message");
						} finally {
							if (statement != null) {
								statement.close();
							}
							sqlRequester.close();
						}
					}
					ServiceUtils.addMessage(document, root, "Cache table created.", "message");
				} catch (Exception e) {
					throw new ServiceException("Unable to create the cache table.",e);
				} finally {
					br.close();
				}
			}
			
			// Test if Cache table exist
			SqlRequester sqlRequester = null;
			java.sql.Statement statement = null;
			try {
				sqlRequester = new SqlRequester(DatabaseCacheManager.DB_PROP_FILE_NAME);
				sqlRequester.open();

				String cacheTableName = sqlRequester.getProperty(DatabaseCacheManager.PROPERTIES_SQL_CACHE_TABLE_NAME,"CacheTable");
				sqlRequest = sqlTest.replaceAll("CacheTable", cacheTableName);						
				
				statement = sqlRequester.connection.createStatement();
				statement.execute(sqlRequest);
				ServiceUtils.addMessage(document, root, "Request: \"" + sqlRequest + "\" executed.", "message");
				
				ServiceUtils.addMessage(document, root, "Cache table tested.", "message");
			} catch (Exception e) {
				throw new ServiceException("Unable to test the cache table.",e);
			} finally {
				if (statement != null) {
					statement.close();
				}
				sqlRequester.close();
			}
		}	
		restartCacheManager();
		if (propertiesChanged) {
			SharedWorkspaceSyncManager.markPropertiesChanged();
		}
		SharedWorkspaceSyncManager.markCacheConfigChanged();
	}
				
	
	private void restartCacheManager() throws ServiceException {
	
		try {
			if (Engine.theApp.cacheManager != null) {
				Engine.theApp.cacheManager.destroy();
			}
			Engine.theApp.cacheManager = CacheManager.createConfigured();
			Engine.theApp.cacheManager.init();
		}
		catch(Exception e) {
			String message = "Unable to restart the cache manager.";
			Engine.logAdmin.error(message, e);
			throw new ServiceException(message,e);
		}
		
	}


	private boolean saveProps(HttpServletRequest request) throws Exception {
		boolean propertiesChanged = false;
	
		if (!EnginePropertiesManager.getProperty(PropertyName.CACHE_MANAGER_CLASS).equals(cacheType)) {
			synchronized (EnginePropertiesManager.class) {
				EnginePropertiesManager.syncSharedPropertiesFromFile();
				EnginePropertiesManager.setProperty(PropertyName.CACHE_MANAGER_CLASS, cacheType);
				EnginePropertiesManager.saveProperties();
			}
			propertiesChanged = true;
		}
		
		if (cacheManagerDatabaseType.equals(cacheType)) {
			String cacheTableName = request.getParameter("cacheTableName");
			if (cacheTableName == null || cacheTableName.isEmpty()) {
				cacheTableName = "CacheTable";
			}
			
			dbCacheProp.setProperty("sql.table.name", cacheTableName);
			
			String databaseDriver = request.getParameter("databaseDriver");
			if (databaseDriver == null) {
				databaseDriver = request.getParameter("databaseType");
			}
			if (databaseDriver.equals("mysql")) {
				databaseDriver=mySQLDriver;
			} else if(databaseDriver.equals("sqlserver")) {
				databaseDriver=sqlServerDriver;
			} else if(databaseDriver.equals("oracle")) {
				databaseDriver=oracleDriver;
			} else if(databaseDriver.equals("mariadb")) {
				databaseDriver=mariadbDriver;
			} else if(databaseDriver.equals("postgresql")) {
				databaseDriver=postgresqlDriver;
			}
			
			dbCacheProp.setProperty("jdbc.driver.class_name", databaseDriver);

			String databaseUrl = "jdbc:";
			if (sqlServerDriver.equals(databaseDriver))
				databaseUrl += "jtds:sqlserver://";
			else if (mySQLDriver.equals(databaseDriver))
				databaseUrl += "mysql://";
			else if (mariadbDriver.equals(databaseDriver))
				databaseUrl += "mariadb://";
			else if (oracleDriver.equals(databaseDriver))
				databaseUrl += "oracle:thin:@//";
			else if (postgresqlDriver.equals(databaseDriver))
				databaseUrl += "postgresql://";
			
			String databaseServerName = request.getParameter("databaseServerName");
			if (databaseServerName == null) {
				databaseServerName = request.getParameter("serverName");
			}
			if (!databaseServerName.equals(""))
				databaseUrl += databaseServerName;
			String databaseServerPort = request.getParameter("databaseServerPort");
			if (databaseServerPort == null) {
				databaseServerPort = request.getParameter("port");
			}
			if (!databaseServerPort.equals(""))
				databaseUrl += ":" + databaseServerPort;
			String databaseName = request.getParameter("databaseName");
			if (!databaseName.equals(""))
				databaseUrl += "/"+ databaseName;

			dbCacheProp.setProperty("jdbc.url", databaseUrl);
			var userName = request.getParameter("user");
			if (userName == null) {
				userName = request.getParameter("userName");
			}
			dbCacheProp.setProperty("jdbc.user.name", userName);
			var userPassword = request.getParameter("password");
			if (userPassword == null) {
				userPassword = request.getParameter("userPassword");
			}
			dbCacheProp.setProperty("jdbc.user.password", Crypto2.encodeToHexString(userPassword));
			
			PropertiesUtils.store(dbCacheProp, dbCachePropFileName);
		} 	
		ServiceUtils.addMessage(document,root,"Cache manager properties succesfully saved.","message");
		return propertiesChanged;
	}

}
