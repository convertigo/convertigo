// Execute the production shutdown methods with doubles (no SWT/OSGi): a refused save keeps the Studio open and usable.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { execFileSync } = require('node:child_process');
const root = path.join(__dirname, '../src/com/twinsoft/convertigo/eclipse');
const read = (name) => fs.readFileSync(path.join(root, name), 'utf8').replaceAll('\r\n', '\n');
const extract = (source, signature) => {
  const start = source.indexOf(signature);
  const end = source.indexOf('\n\t}\n', start);
  assert.ok(start >= 0 && end > start, `Production method must exist: ${signature}`);
  return source.slice(start, end + 4);
};
const view = read('views/projectexplorer/ProjectExplorerView.java');
const listener = read('ConvertigoWorkbenchListener.java');
// The view is already gone when its part is closed: nothing can refuse it any more.
assert.match(read('ConvertigoPartListener.java'), /\(\(ProjectExplorerView\)part\)\.close\(true\)/);

const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'studio-quit-test-'));
const javaBin = process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin') : '';
try {
  fs.writeFileSync(path.join(dir, 'StudioQuitTest.java'), `
import java.util.ArrayList;
import java.util.List;
public class StudioQuitTest {
  static List<String> calls = new ArrayList<>();
  static class TreeObject {}
  static class ProjectTreeObject extends TreeObject {
    String name; boolean refused;
    ProjectTreeObject(String name) { this.name = name; }
    boolean saveBeforeClose(boolean interactive) { calls.add("save " + name); return !refused; }
    void unload() { calls.add("unload " + name); }
  }
  static class Root { List<TreeObject> children = new ArrayList<>(); List<TreeObject> getChildren() { return children; } }
  static class ViewContentProvider { Root root = new Root(); Root getTreeRoot() { return root; } }
  static class Viewer { ViewContentProvider provider = new ViewContentProvider(); Object getContentProvider() { return provider; } }
  static class ProjectManager {
    ProjectExplorerView view;
    boolean hasProjectExplorerView() { return view != null; }
    void setProjectExplorerView(ProjectExplorerView v) { view = v; }
    void setCurrentProject(ProjectTreeObject p) {}
  }
  static class App { void removeEngineListener(Object o) { calls.add("released"); } void removeMigrationListener(Object o) {} }
  static class Engine { static App theApp = new App(); }
  static class ConvertigoPlugin {
    static ConvertigoPlugin plugin = new ConvertigoPlugin();
    static ProjectManager projectManager = new ProjectManager();
    boolean shuttingDown;
    static ConvertigoPlugin getDefault() { return plugin; }
    static void logDebug2(String m) {}
    void setShuttingDown(boolean b) { shuttingDown = b; }
    ProjectExplorerView getProjectExplorerView() { return projectManager.view; }
    void stopEmbeddedTomcat() { calls.add("stop"); }
  }
  static class ProjectExplorerView {
    Viewer viewer = new Viewer();
    List<TreeObject> addedTreeObjects = new ArrayList<>();
    void clearSelectionChangedListeners() {}
    ${extract(view, '\tpublic boolean close(boolean forced) {')}
    ${extract(view, '\tprivate boolean closeAllProjects(boolean forced) {')}
  }
  interface IWorkbench {}
  ${extract(listener, '\tpublic boolean preShutdown(IWorkbench workbench, boolean forced) {')}
  static void quit(boolean forced, boolean accepted, String... expected) {
    calls.clear();
    var closed = new StudioQuitTest().preShutdown(null, forced);
    if (closed != accepted || !calls.equals(List.of(expected))) throw new AssertionError(closed + " " + calls + " != " + List.of(expected));
    if (ConvertigoPlugin.plugin.shuttingDown != accepted) throw new AssertionError("shuttingDown " + !accepted);
    if (ConvertigoPlugin.projectManager.hasProjectExplorerView() == accepted) throw new AssertionError("view");
  }
  static ProjectTreeObject open() {
    var view = new ProjectExplorerView(); var second = new ProjectTreeObject("B");
    view.viewer.provider.root.children.addAll(List.of(new ProjectTreeObject("A"), new TreeObject(), second, new ProjectTreeObject("C")));
    ConvertigoPlugin.projectManager.view = view;
    return second;
  }
  public static void main(String[] args) {
    var project = open(); project.refused = true;
    quit(false, false, "save A", "save B"); // No project is unloaded: the Studio goes on with all of them.
    project.refused = false; // Saved, or its changes given up.
    quit(false, true, "save A", "save B", "save C", "unload A", "unload B", "unload C", "released", "stop");
    open().refused = true;
    quit(true, true, "save A", "save B", "save C", "unload A", "unload B", "unload C", "released", "stop");
    quit(false, true, "stop"); // Without the Projects view.
    System.out.println("4 Studio quit scenarios passed");
  }
}
`);
  execFileSync(path.join(javaBin, 'javac'), ['--release', '21', path.join(dir, 'StudioQuitTest.java')], { stdio: 'inherit' });
  execFileSync(path.join(javaBin, 'java'), ['-cp', dir, 'StudioQuitTest'], { stdio: 'inherit' });
} finally {
  // Only this newly created test directory is removed.
  fs.rmSync(dir, { recursive: true, force: true });
}
