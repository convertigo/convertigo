// Execute the production statements of the preference page with doubles (no SWT/OSGi), with and without the library.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { execFileSync } = require('node:child_process');
const source = fs.readFileSync(path.join(__dirname, '../src/com/twinsoft/convertigo/eclipse/preferences/StudioPreferencePage.java'), 'utf8').replaceAll('\r\n', '\n');
const between = (from, to) => {
  const start = source.indexOf(from);
  const end = source.indexOf(to, start);
  assert.ok(start >= 0 && end > start, `Production code must exist: ${from}`);
  return source.slice(start + from.length, end);
};
const create = between('cbAutoUpdateReadme.load();\n', '\t\tcbExperimentalFeatures = new');
const defaults = between('cbAutoUpdateReadme.loadDefault();\n', '\t\tcbBrowserOffscreen.loadDefault();');
const store = between('cbAutoUpdateReadme.store();\n', '\t\tcbAutoCreateProjectGitRepository.store();');

const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'build-preference-test-'));
const javaBin = process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin') : '';
try {
  fs.writeFileSync(path.join(dir, 'BuildPreferenceTest.java'), `
public class BuildPreferenceTest {
  static boolean loaded;
  static int buttons;
  static Boolean saved;
  static class SWT { static final int CHECK = 1; }
  static class Button {
    boolean selection;
    Button(Object parent, int style) { buttons++; }
    void setText(String text) {}
    void setSelection(boolean s) { selection = s; }
    boolean getSelection() { return selection; }
  }
  static class FlowEngineBridge { static final String ENGINE_PROJECT = "library"; }
  static class RequiredProjects { static boolean isLoaded(String name) { return loaded; } }
  static class StudioPreferences {
    static final boolean DEFAULT_AUTO_BUILD_PROD_WHILE_EDITING = true;
    static boolean autoBuildProdWhileEditing() { return false; }
    static void setAutoBuildProdWhileEditing(boolean b) throws Exception { saved = b; }
  }
  static class Log { void warn(String m, Exception e) {} }
  static class Engine { static Log logStudio = new Log(); }
  Object groupGeneral;
  Button cbAutoBuildProdWhileEditing;
  void create() { ${create} }
  void defaults() { ${defaults} }
  boolean store() { ${store} return true; }
  public static void main(String[] args) {
    for (var library : new boolean[] { false, true }) {
      loaded = library; buttons = 0; saved = null;
      var page = new BuildPreferenceTest();
      page.create();
      if (buttons != (library ? 1 : 0)) throw new AssertionError("library " + library + ": " + buttons + " option");
      page.store();
      if (library ? saved != Boolean.FALSE : saved != null) throw new AssertionError("saved " + saved);
      page.defaults(); page.store();
      if (library ? saved != Boolean.TRUE : saved != null) throw new AssertionError("saved " + saved);
    }
    System.out.println("2 build while editing preference scenarios passed");
  }
}
`);
  execFileSync(path.join(javaBin, 'javac'), ['--release', '21', path.join(dir, 'BuildPreferenceTest.java')], { stdio: 'inherit' });
  execFileSync(path.join(javaBin, 'java'), ['-cp', dir, 'BuildPreferenceTest'], { stdio: 'inherit' });
} finally {
  // Only this newly created test directory is removed.
  fs.rmSync(dir, { recursive: true, force: true });
}
