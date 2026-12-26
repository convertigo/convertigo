/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.beans.steps;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.regex.Pattern;

import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mozilla.javascript.Scriptable;
import org.w3c.dom.NodeList;

import com.twinsoft.convertigo.beans.common.XMLVector;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.core.Step;
import com.twinsoft.convertigo.beans.core.StepSource;
import com.twinsoft.convertigo.beans.sequences.GenericSequence;
import com.twinsoft.convertigo.engine.Context;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.FilePropertyManager;
import com.twinsoft.convertigo.engine.util.XMLUtils;

/** The timestamp of a written file is its date: year, month, day, hours, minutes, seconds and milliseconds. */
public class WriteFileStepTimestampTest {
	private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");

	@Rule
	public TemporaryFolder folder = new TemporaryFolder();

	private Engine previousApp;
	private Logger previousEngineLogger;
	private Logger previousBeansLogger;
	private String previousProjectsPath;

	@Before
	public void setUp() throws Exception {
		previousApp = Engine.theApp;
		previousEngineLogger = Engine.logEngine;
		previousBeansLogger = Engine.logBeans;
		previousProjectsPath = Engine.PROJECTS_PATH;
		Engine.PROJECTS_PATH = "/projects-of-the-test";
		Engine.logEngine = Engine.logBeans = Logger.getLogger("write-file-step-test");
		EnginePropertiesManager.initProperties();
		Engine.theApp = new Engine();
		Engine.theApp.filePropertyManager = new FilePropertyManager();
	}

	@After
	public void tearDown() {
		Engine.theApp = previousApp;
		Engine.logEngine = previousEngineLogger;
		Engine.logBeans = previousBeansLogger;
		Engine.PROJECTS_PATH = previousProjectsPath;
	}

	@Test
	public void theTimestampIsTheDateOfTheFile() throws Exception {
		assertDated("/data/out.xml", "out\\.(\\d{17})\\.xml");
		assertDated("/data/out", "out\\.(\\d{17})");
	}

	@Test
	public void aDotInAFolderIsNotAnExtension() throws Exception {
		assertDated("/data.d/out", "out\\.(\\d{17})");
		assertDated("/data.d/out.xml", "out\\.(\\d{17})\\.xml");
	}

	@Test
	public void withoutTimestampTheNameDoesNotChange() throws Exception {
		assertEquals("/data/out.xml", step(false).getAbsoluteFilePath("/data/out.xml"));
	}

	/** The clock moves between the writing and the end of the step. */
	@Test
	public void theStepGivesTheNameOfTheWrittenFile() throws Exception {
		var sequence = new GenericSequence() {
			private static final long serialVersionUID = 1L;

			@Override
			public boolean isRunning() {
				return true;
			}

			@Override
			public void addCopy(String executeTimeID, Step step) {
			}
		};
		sequence.context = new Context("write-file-step-test");
		sequence.context.nativeExecution = true; // no output document
		var written = new ArrayList<String>();
		var step = new TestStep() {
			private static final long serialVersionUID = 1L;
			{
				executedSteps = new HashMap<>();
			}

			@Override
			protected void writeFile(String filePath, NodeList nodeList) throws EngineException {
				try {
					var file = new File(getAbsoluteFilePath(filePath));
					written.add(file.getPath());
					assertTrue(file.createNewFile());
					Thread.sleep(20);
				} catch (Exception e) {
					throw new EngineException("Not written", e);
				}
			}

			@Override
			protected StepSource getSource() {
				return new StepSource(this, new XMLVector<>()) {
					@Override
					public NodeList getContextOutputNodes() {
						return null;
					}
				};
			}

			@Override
			protected String evaluateToString(org.mozilla.javascript.Context javascriptContext, Scriptable scope,
					String source, String sourceName, boolean bDialog) {
				return source;
			}
		};
		step.setSequence(sequence);
		step.setDataFile(folder.getRoot().getPath() + "/out.xml");
		step.setAppendTimestamp(true);
		for (int i = 0; i < 2; i++) {
			assertTrue(step.stepExecute(null, null));
			var document = XMLUtils.getDefaultDocumentBuilder().newDocument();
			var element = document.createElement("fileInfo");
			step.createStepNodeValue(document, element);
			assertEquals(i + 1, written.size());
			assertEquals(written.get(i).replace('\\', '/'), element.getAttribute("absolute-path"));
		}
		assertNotEquals(written.get(0), written.get(1));
	}

	private static void assertDated(String path, String expected) throws Exception {
		var before = LocalDateTime.now().truncatedTo(ChronoUnit.MILLIS);
		var file = new File(step(true).getAbsoluteFilePath(path));
		var after = LocalDateTime.now();
		assertEquals(new File(path).getParentFile(), file.getParentFile());
		var matcher = Pattern.compile(expected).matcher(file.getName());
		assertTrue(file.getName(), matcher.matches());
		assertFalse(file.getName() + " is before " + before, matcher.group(1).compareTo(before.format(TIMESTAMP)) < 0);
		assertFalse(file.getName() + " is after " + after, matcher.group(1).compareTo(after.format(TIMESTAMP)) > 0);
	}

	private static WriteFileStep step(boolean appendTimestamp) throws EngineException {
		var step = new TestStep();
		step.setAppendTimestamp(appendTimestamp);
		return step;
	}

	private static class TestStep extends WriteFileStep {
		private static final long serialVersionUID = 1L;

		private final transient Project project = new Project();

		@Override
		protected void writeFile(String filePath, NodeList nodeList) throws EngineException {
		}

		@Override
		public Project getProject() {
			return project;
		}
	}
}
