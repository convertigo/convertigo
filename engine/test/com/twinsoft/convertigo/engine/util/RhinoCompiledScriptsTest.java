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

package com.twinsoft.convertigo.engine.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mozilla.javascript.Context;
import org.mozilla.javascript.ContextFactory;
import org.mozilla.javascript.GeneratedClassLoader;
import org.mozilla.javascript.JSScript;
import org.mozilla.javascript.Script;
import org.mozilla.javascript.Scriptable;

/**
 * The compiled scripts kept by {@link RhinoUtils}: a file run by include() keeps the script of its current version only,
 * the previous one being freed, and the scripts compiled from a text are bounded.
 */
public class RhinoCompiledScriptsTest {
	static final int MAX = 50;

	static {
		// read when RhinoUtils is initialized, by the first test
		System.setProperty("convertigo.engine.compiled_scripts.max", Integer.toString(MAX));
	}

	@Rule public TemporaryFolder folder = new TemporaryFolder();

	@Test public void aFileIncludedKeepsTheScriptOfItsCurrentVersionOnly() throws Exception {
		File js = folder.newFile("lib.js");
		File other = folder.newFile("other.js");
		write(other, "function other() { return 'other'; }\nother();");
		int before = RhinoUtils.includedScriptCount();
		long textsBefore = RhinoUtils.compiledScriptCount();
		var previous = new ArrayList<WeakReference<Class<?>>>();
		Context cx = ContextFactory.getGlobal().enterContext();
		try {
			cx.setLanguageVersion(Context.VERSION_ES6);
			for (int version = 1; version <= 20; version++) {
				write(js, "function version() { return " + version + "; }\nconst label = 'v' + version();\nlabel;");
				Script compiled = null;
				for (int i = 0; i < 5; i++) {
					Scriptable scope = cx.initStandardObjects();
					assertEquals("v" + version, Context.toString(include(cx, scope, js)));
					Script script = RhinoUtils.includedScript(js);
					if (compiled == null) {
						compiled = script;
					}
					assertSame("the same version is compiled once", compiled, script);
				}
				previous.add(new WeakReference<>(generatedClass(compiled)));
				assertEquals("other", Context.toString(include(cx, cx.initStandardObjects(), other)));
				assertEquals("one script for each file", before + 2, RhinoUtils.includedScriptCount());
			}
		} finally {
			Context.exit();
		}
		assertEquals("include() leaves the scripts of texts alone", textsBefore, RhinoUtils.compiledScriptCount());
		// the classes generated for the 19 previous versions can be freed, the one of the current version is still used
		previous.remove(previous.size() - 1);
		for (int i = 0; i < 40 && alive(previous) > 0; i++) {
			System.gc();
			Thread.sleep(25);
		}
		assertEquals("classes of previous versions kept", 0, alive(previous));
	}

	@Test public void aFileIncludedAgainUnchangedIsNotCompiledAgain() throws Exception {
		File js = folder.newFile("same.js");
		write(js, "var n = (typeof n == 'number' ? n : 0) + 1;\nn;");
		Context cx = ContextFactory.getGlobal().enterContext();
		try {
			Scriptable scope = cx.initStandardObjects();
			assertEquals(1, Context.toNumber(include(cx, scope, js)), 0);
			Script script = RhinoUtils.includedScript(js);
			// same scope semantics as before: the code runs again in the scope it is given
			assertEquals(2, Context.toNumber(include(cx, scope, js)), 0);
			write(js, "var n = (typeof n == 'number' ? n : 0) + 1;\nn;");
			assertEquals(3, Context.toNumber(include(cx, scope, js)), 0);
			assertSame(script, RhinoUtils.includedScript(js));
		} finally {
			Context.exit();
		}
	}

	@Test public void scriptsCompiledFromTextsAreBounded() throws Exception {
		Context cx = ContextFactory.getGlobal().enterContext();
		try {
			for (int i = 0; i < MAX * 4; i++) {
				Scriptable scope = cx.initStandardObjects();
				assertEquals(i, Context.toNumber(RhinoUtils.evalCachedJavascript(cx, scope, "var step = " + i + ";\nstep;", "step", 1, null)), 0);
				assertTrue("at most " + MAX + " scripts", RhinoUtils.compiledScriptCount() <= MAX);
			}
		} finally {
			Context.exit();
		}
	}

	@Test public void aMissingFileHasNoScript() {
		assertNull(RhinoUtils.includedScript(new File(folder.getRoot(), "missing.js")));
	}

	private static Object include(Context cx, Scriptable scope, File js) throws Exception {
		return RhinoUtils.evalIncludedJavascript(cx, scope, js, Files.readString(js.toPath(), StandardCharsets.UTF_8), js.getName());
	}

	/** The class generated by the compilation (a JSScript runs it), in its own class loader. */
	private static Class<?> generatedClass(Script script) {
		Class<?> generated = ((JSScript) script).getDescriptor().getCode().getClass();
		assertTrue(generated.getName(), generated.getClassLoader() instanceof GeneratedClassLoader);
		return generated;
	}

	private static void write(File file, String code) throws Exception {
		Files.writeString(file.toPath(), code, StandardCharsets.UTF_8);
	}

	private static int alive(List<WeakReference<Class<?>>> references) {
		int alive = 0;
		for (var reference : references) {
			if (reference.get() != null) {
				alive++;
			}
		}
		return alive;
	}
}
