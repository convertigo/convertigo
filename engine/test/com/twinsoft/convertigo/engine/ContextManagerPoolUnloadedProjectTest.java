package com.twinsoft.convertigo.engine;

import static org.junit.Assert.assertEquals;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.twinsoft.convertigo.beans.connectors.HttpConnector;
import com.twinsoft.convertigo.beans.core.Pool;
import com.twinsoft.convertigo.beans.core.Project;

public class ContextManagerPoolUnloadedProjectTest {
	private Engine previousEngine;
	private boolean previousStarted;
	private Logger previousContextManagerLogger;
	private Logger previousEngineLogger;
	private Logger previousBeansLogger;
	private Logger previousDatabaseObjectManagerLogger;

	@Before
	public void setUp() throws Exception {
		EnginePropertiesManager.initProperties();
		previousEngine = Engine.theApp;
		previousStarted = Engine.isStarted;
		previousContextManagerLogger = Engine.logContextManager;
		previousEngineLogger = Engine.logEngine;
		previousBeansLogger = Engine.logBeans;
		previousDatabaseObjectManagerLogger = Engine.logDatabaseObjectManager;
		Engine.logContextManager = Engine.logEngine = Engine.logBeans = Engine.logDatabaseObjectManager = Logger.getLogger("context-manager-pool-test");
	}

	@After
	public void tearDown() {
		Engine.theApp = previousEngine;
		Engine.isStarted = previousStarted;
		Engine.logContextManager = previousContextManagerLogger;
		Engine.logEngine = previousEngineLogger;
		Engine.logBeans = previousBeansLogger;
		Engine.logDatabaseObjectManager = previousDatabaseObjectManagerLogger;
	}

	@Test
	public void projectThatCannotBeLoadedDoesNotStopThePoolResearchOfTheOtherProjects() throws Exception {
		List<String> requested = new ArrayList<>();
		Engine.theApp = new Engine();
		Engine.theApp.databaseObjectsManager = new DatabaseObjectsManager() {
			@Override
			public List<String> getAllProjectNamesList() {
				return List.of("unloaded", "loaded");
			}

			@Override
			public Project getOriginalProjectByName(String projectName) throws EngineException {
				requested.add(projectName);
				if ("unloaded".equals(projectName)) {
					return null;
				}
				Project project = new Project();
				project.setName(projectName);
				return project;
			}
		};
		Engine.isStarted = true;

		ContextManager contextManager = new ContextManager();
		Method managePoolContexts = ContextManager.class.getDeclaredMethod("managePoolContexts");
		managePoolContexts.setAccessible(true);
		try {
			managePoolContexts.invoke(contextManager);
		} catch (InvocationTargetException e) {
			throw new AssertionError("the pool research failed on a project that cannot be loaded", e.getCause());
		}

		assertEquals(List.of("unloaded", "loaded"), requested);
	}

	@Test
	public void projectUnloadedWhileItsPoolsAreManagedDoesNotStopThePoolResearchOfTheOtherProjects() throws Exception {
		List<String> requested = new ArrayList<>();
		Project pooled = new Project();
		pooled.setName("pooled");
		HttpConnector connector = new HttpConnector();
		connector.setName("connector");
		pooled.add(connector);
		Pool pool = new Pool();
		pool.setName("pool");
		pool.setNumberOfContexts(2);
		connector.add(pool);

		Engine.theApp = new Engine();
		Engine.theApp.usageMonitor = new UsageMonitor() {
			@Override
			void setUsageCounter(String counter, Object value) {
			}
		};
		Engine.theApp.databaseObjectsManager = new DatabaseObjectsManager() {
			@Override
			public List<String> getAllProjectNamesList() {
				return List.of("pooled", "loaded");
			}

			@Override
			public Project getOriginalProjectByName(String projectName) throws EngineException {
				requested.add(projectName);
				if ("pooled".equals(projectName)) {
					// loaded when its pools are listed, unloaded since
					return requested.size() == 1 ? pooled : null;
				}
				Project project = new Project();
				project.setName(projectName);
				return project;
			}
		};
		Engine.isStarted = true;

		ContextManager contextManager = new ContextManager();
		Method managePoolContexts = ContextManager.class.getDeclaredMethod("managePoolContexts");
		managePoolContexts.setAccessible(true);
		try {
			managePoolContexts.invoke(contextManager);
		} catch (InvocationTargetException e) {
			throw new AssertionError("the pool research failed on a project unloaded meanwhile", e.getCause());
		}

		assertEquals(List.of("pooled", "pooled", "loaded"), requested);
	}
}
