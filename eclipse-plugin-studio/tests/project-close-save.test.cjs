// Execute the production close and save methods with doubles (no SWT/OSGi): a refused save keeps the project open.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { execFileSync } = require('node:child_process');
const root = path.join(__dirname, '../src/com/twinsoft/convertigo/eclipse');
const source = fs.readFileSync(path.join(root, 'views/projectexplorer/model/ProjectTreeObject.java'), 'utf8').replaceAll('\r\n', '\n');
const extract = (signature) => {
  const start = source.indexOf(signature);
  const end = source.indexOf('\n\t}\n', start);
  assert.ok(start >= 0 && end > start, `Production method must exist: ${signature}`);
  return source.slice(start, end + 4);
};
const plugin = fs.readFileSync(path.join(root, 'ConvertigoPlugin.java'), 'utf8').replaceAll('\r\n', '\n');
const git = plugin.slice(plugin.indexOf('(Git Event) onWorkingTreeModified'), plugin.indexOf('Could not add listeners to plugin.'));
assert.match(git, /f\.endsWith\("_c8oProject\/tags\.json"\)/, 'A pull of the tags alone asks what to do');
assert.ok(git.indexOf('keepWorkingCopy(') > git.indexOf('response != 0'));
assert.ok(git.indexOf('keepWorkingCopy(') < git.indexOf('treeProject.save(false)'), 'The tags are kept before the save');

const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'project-close-test-'));
const javaBin = process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin') : '';
try {
  fs.writeFileSync(path.join(dir, 'ProjectCloseTest.java'), `
import java.util.ArrayList;
import java.util.List;
public class ProjectCloseTest {
  static List<String> calls = new ArrayList<>();
  static int answer;
  static boolean refused;
  static class EngineException extends Exception { EngineException(String m) { super(m); } }
  static class Project { String getName() { return "AnyProject"; } boolean changed = true; boolean hasUnsavedChanges() { return changed; } }
  static class SWT { static final int CURSOR_WAIT = 1, YES = 2, NO = 4, ICON_QUESTION = 8, APPLICATION_MODAL = 16; }
  static class Cursor { Cursor(Display d, int s) {} void dispose() {} }
  static class Shell { Shell(Display d) {} void setCursor(Cursor c) {} void dispose() {} }
  static class Display { static Display getDefault() { return new Display(); } Shell getActiveShell() { return new Shell(this); } }
  static class MessageBox {
    MessageBox(Shell s, int o) {}
    void setMessage(String m) {}
    int open() { calls.add("question"); return answer; }
  }
  static class IResource { static final int DEPTH_ONE = 1, DEPTH_INFINITE = 2; }
  static class IProject { void refreshLocal(int d, Object m) {} IProject getFolder(String n) { return this; } }
  static class ReadmeBuilder { static void process(Project p, MarkdownType t) {} }
  enum MarkdownType { Project, Readme }
  static class ConvertigoPlugin {
    static final String PREFERENCE_AUTO_UPDATE_README = "";
    static ConvertigoPlugin getDefault() { return new ConvertigoPlugin(); }
    static Shell getMainShell() { return null; }
    static void logInfo(String m) {}
    static void logException(Exception e, String m) { calls.add("error"); }
    static String getProperty(String n) { return "false"; }
    static void asyncExec(Runnable r) { r.run(); }
    void refreshPaletteView() {}
  }
  static class RequiredProjects { static boolean isRequired(String n) { return false; } }
  static class Manager {
    void exportProject(Project p) throws EngineException {
      if (refused) throw new EngineException("refused");
      p.changed = false; calls.add("saved");
    }
    void clearCache(Project p) { calls.add("unloaded"); }
  }
  static class Log { void info(String m) {} }
  static class Engine {
    static Engine theApp = new Engine(); static Log logStudio = new Log();
    Manager databaseObjectsManager = new Manager();
    static void execute(Runnable r) { r.run(); }
  }
  static class ResourcesPlugin {
    static ResourcesPlugin getWorkspace() { return new ResourcesPlugin(); }
    void removeResourceChangeListener(Object o) {}
  }
  Project project = new Project();
  private boolean saveFailed = false;
  Project getObject() { return project; }
  String getName() { return project.getName(); }
  ${extract('\tpublic boolean hasChanged() {')}
  IProject getIProject() { return new IProject(); }
  void closeAllEditors() {}
  void clearSourcePickerView() {}
  void clearSavedTreeState(Object o) {}
  ${extract('\tpublic boolean close(boolean interactive) {')}
  ${extract('\tpublic boolean saveBeforeClose(boolean interactive) {')}
  ${extract('\tpublic void unload() {')}
  ${extract('\tpublic boolean save(boolean bDialog) {')}
  static void check(ProjectCloseTest tree, boolean closed, String... expected) {
    if (tree.close(true) != closed || !calls.equals(List.of(expected))) throw new AssertionError(calls + " != " + List.of(expected));
    calls.clear();
  }
  public static void main(String[] args) {
    var tree = new ProjectCloseTest();
    answer = SWT.YES; refused = true;
    check(tree, false, "question", "error"); // The save asked is refused: the project stays open.
    if (!tree.hasChanged()) throw new AssertionError("Changes lost");
    answer = SWT.NO;
    check(tree, true, "question", "unloaded"); // Giving up the changes still closes it.
    tree = new ProjectCloseTest(); answer = SWT.YES; refused = false;
    check(tree, true, "question", "saved", "unloaded");
    check(tree, true, "unloaded"); // Nothing to save.
    System.out.println("4 project close scenarios passed");
  }
}
`);
  execFileSync(path.join(javaBin, 'javac'), ['--release', '21', path.join(dir, 'ProjectCloseTest.java')], { stdio: 'inherit' });
  execFileSync(path.join(javaBin, 'java'), ['-cp', dir, 'ProjectCloseTest'], { stdio: 'inherit' });
} finally {
  // Only this newly created test directory is removed.
  fs.rmSync(dir, { recursive: true, force: true });
}
