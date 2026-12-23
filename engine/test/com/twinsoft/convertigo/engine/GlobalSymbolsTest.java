package com.twinsoft.convertigo.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

import java.io.File;
import java.io.FileInputStream;
import java.util.Properties;
import java.util.Set;

import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.twinsoft.convertigo.engine.util.Crypto2;

public class GlobalSymbolsTest {

	@Rule
	public TemporaryFolder folder = new TemporaryFolder();

	private Engine previousApp;
	private String previousProjects;
	private String previousConfiguration;
	private boolean previousCli;
	private Logger previousEngineLog;
	private Logger previousManagerLog;
	private DatabaseObjectsManager manager;

	@Before
	public void setup() throws Exception {
		previousApp = Engine.theApp;
		previousProjects = Engine.PROJECTS_PATH;
		previousConfiguration = Engine.CONFIGURATION_PATH;
		previousCli = Engine.bCliMode;
		previousEngineLog = Engine.logEngine;
		previousManagerLog = Engine.logDatabaseObjectManager;
		Engine.bCliMode = true;
		Engine.logEngine = Engine.logDatabaseObjectManager = Logger.getLogger("global-symbols-test");
		EnginePropertiesManager.initProperties();
		Engine.PROJECTS_PATH = folder.newFolder("projects").getAbsolutePath();
		Engine.CONFIGURATION_PATH = folder.newFolder("configuration").getAbsolutePath();
		Engine.theApp = new Engine();
		Engine.theApp.databaseObjectsManager = manager = new DatabaseObjectsManager();
		manager.init();
		// the CLI has no symbols file
		Engine.bCliMode = false;
		manager.symbolsInit();
		manager.symbolsAdd("city", "Paris");
		manager.symbolsAdd("key.secret", "kept");
	}

	@After
	public void restore() {
		Engine.theApp = previousApp;
		Engine.PROJECTS_PATH = previousProjects;
		Engine.CONFIGURATION_PATH = previousConfiguration;
		Engine.bCliMode = previousCli;
		Engine.logEngine = previousEngineLog;
		Engine.logDatabaseObjectManager = previousManagerLog;
	}

	@Test
	public void editWithoutValueKeepsTheValue() throws Exception {
		manager.symbolsEdit("key.secret", "key.secret", null);
		assertEquals("kept", manager.symbolsGetValue("key.secret"));
		manager.symbolsEdit("key.secret", "renamed.secret", null);
		assertNull(manager.symbolsGetValue("key.secret"));
		assertEquals("kept", manager.symbolsGetValue("renamed.secret"));
		assertEquals("kept", Crypto2.decodeFromHexString(stored().getProperty("renamed.secret")));
	}

	@Test
	public void editWithAValueReplacesIt() {
		manager.symbolsEdit("key.secret", "key.secret", "changed");
		assertEquals("changed", manager.symbolsGetValue("key.secret"));
		manager.symbolsEdit("key.secret", "key.secret", "");
		assertEquals("", manager.symbolsGetValue("key.secret"));
	}

	@Test
	public void editWithoutValueNeedsAValueToKeep() {
		assertThrows(IllegalArgumentException.class, () -> manager.symbolsEdit("key.secret", "key", null));
		assertThrows(IllegalArgumentException.class, () -> manager.symbolsEdit("unknown", "other", null));
		assertEquals(Set.of("city", "key.secret"), manager.symbolsGetNames());
		assertEquals("kept", manager.symbolsGetValue("key.secret"));
	}

	@Test
	public void renameDoesNotReplaceAnotherSymbol() {
		manager.symbolsAdd("town", "Lyon");
		assertThrows(IllegalArgumentException.class, () -> manager.symbolsEdit("city", "town", "Paris"));
		assertEquals("Paris", manager.symbolsGetValue("city"));
		assertEquals("Lyon", manager.symbolsGetValue("town"));
		manager.symbolsEdit("city", "capital", "Paris");
		assertEquals(Set.of("capital", "town", "key.secret"), manager.symbolsGetNames());
	}

	@Test
	public void importKeepsTheSymbolWhoseNewValueCannotBeRead() throws Exception {
		var file = new Properties();
		file.setProperty("key.secret", Crypto2.encodeToHexString("another server", "changed"));
		file.setProperty("other.secret", Crypto2.encodeToHexString("read"));
		file.setProperty("city", "Nice");
		assertEquals(Set.of("key.secret"), manager.symbolsUpdate(file, "priority-import"));
		assertEquals("kept", manager.symbolsGetValue("key.secret"));
		assertEquals("read", manager.symbolsGetValue("other.secret"));
		assertEquals("Nice", manager.symbolsGetValue("city"));
		assertEquals("kept", Crypto2.decodeFromHexString(stored().getProperty("key.secret")));
	}

	@Test
	public void everyImportTellsTheRefusedSymbols() throws Exception {
		var file = new Properties();
		file.setProperty("key.secret", Crypto2.encodeToHexString("another server", "changed"));
		file.setProperty("new.secret", "not a ciphered value");
		file.setProperty("in{valid", "x");
		file.setProperty("city", "Nice");
		manager.symbolsAdd("town", "Lyon");
		assertEquals(Set.of("in{valid", "new.secret"), manager.symbolsUpdate(file, "priority-server"));
		assertEquals("Paris", manager.symbolsGetValue("city"));
		assertEquals(Set.of("in{valid", "key.secret", "new.secret"), manager.symbolsUpdate(file, "priority-import"));
		assertEquals("Lyon", manager.symbolsGetValue("town"));
		assertEquals(Set.of("in{valid", "key.secret", "new.secret"), manager.symbolsUpdate(file, "clear-import"));
		assertEquals(Set.of("city", "key.secret"), manager.symbolsGetNames());
		assertEquals("Nice", manager.symbolsGetValue("city"));
		assertEquals("kept", manager.symbolsGetValue("key.secret"));
		assertEquals(Set.of("city", "key.secret"), stored().keySet());
	}

	@Test
	public void clearImportOfAFileThatCannotBeReadChangesNothing() throws Exception {
		var file = new Properties();
		file.setProperty("key.secret", Crypto2.encodeToHexString("another server", "changed"));
		file.setProperty("new.secret", "not a ciphered value");
		assertEquals(Set.of("key.secret", "new.secret"), manager.symbolsUpdate(file, "clear-import"));
		assertEquals(Set.of("city", "key.secret"), manager.symbolsGetNames());
		assertEquals("Paris", manager.symbolsGetValue("city"));
		assertEquals("kept", manager.symbolsGetValue("key.secret"));
		assertEquals(Set.of("city", "key.secret"), stored().keySet());
	}

	@Test
	public void clearImportReplacesTheSymbols() {
		var file = new Properties();
		file.setProperty("key.secret", Crypto2.encodeToHexString("changed"));
		file.setProperty("town", "Lyon");
		assertEquals(Set.of(), manager.symbolsUpdate(file, "clear-import"));
		assertEquals(Set.of("key.secret", "town"), manager.symbolsGetNames());
		assertEquals("changed", manager.symbolsGetValue("key.secret"));
	}

	private Properties stored() throws Exception {
		var properties = new Properties();
		try (var in = new FileInputStream(new File(manager.symbolsGetFilePath()))) {
			properties.load(in);
		}
		return properties;
	}
}
