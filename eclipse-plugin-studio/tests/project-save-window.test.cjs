// Execute the production save and shutdown methods with doubles (no SWT/OSGi): a project is saved whatever window is active.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { execFileSync } = require('node:child_process');
const root = path.join(__dirname, '../src/com/twinsoft/convertigo/eclipse');
const read = (name) => fs.readFileSync(path.join(root, name), 'utf8').replaceAll('\r\n', '\n');
const extract = (source, signature, last = '\n\t}\n') => {
  const start = source.indexOf(signature);
  const end = source.indexOf(last, start);
  assert.ok(start >= 0 && end > start, `Production code must exist: ${signature}`);
  return source.slice(start, end + last.length);
};
const extractAll = (source, signatures) => signatures.filter((signature) => source.includes(signature)).map((signature) => extract(source, signature)).join('\n');
const plugin = read('ConvertigoPlugin.java');
const project = read('views/projectexplorer/model/ProjectTreeObject.java');
const view = read('views/projectexplorer/ProjectExplorerView.java');
const content = read('views/projectexplorer/ViewContentProvider.java');
// A project closed by a service of the engine is not asked by the user of the Studio either.
if (view.includes('boolean setProjectClosed(')) assert.match(view, /return unloadProjectTreeObject\(project, false\) != null;/);
const pull = plugin.slice(plugin.indexOf('"Git modified project description of "'));

const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'project-save-window-test-'));
const javaBin = process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin') : '';
try {
  fs.writeFileSync(path.join(dir, 'ProjectSaveWindowTest.java'), `
import java.util.ArrayList;
import java.util.List;
public class ProjectSaveWindowTest {
  static List<String> calls = new ArrayList<>();
  static Shell active, main;
  static int answer;
  static class SWT { static final int CURSOR_WAIT = 1, YES = 2, NO = 4, ICON_QUESTION = 8, APPLICATION_MODAL = 16; }
  static class Cursor { Cursor(Display d, int s) {} void dispose() {} }
  static class Shell {
    static List<Shell> own = new ArrayList<>();
    String name; boolean disposed;
    Shell(String name) { this.name = name; }
    Shell(Display d) { name = "own"; own.add(this); }
    void setCursor(Cursor c) { if (disposed) throw new AssertionError("disposed"); }
    boolean isDisposed() { return disposed; }
    void dispose() { disposed = true; }
  }
  static class Display { static Display getDefault() { return new Display(); } Shell getActiveShell() { return active; } }
  static class MessageBox {
    Shell parent;
    MessageBox(Shell s, int o) { if (s == null || s.disposed) throw new IllegalArgumentException("Argument cannot be null"); parent = s; }
    void setMessage(String m) {}
    int open() { calls.add("question on " + parent.name); return answer; }
  }
  record IWorkbenchWindow(Shell shell) { Shell getShell() { return shell; } }
  static class PlatformUI {
    static PlatformUI getWorkbench() { return new PlatformUI(); }
    IWorkbenchWindow getActiveWorkbenchWindow() { return main == null ? null : new IWorkbenchWindow(main); }
  }
  static class IResource { static final int DEPTH_ONE = 1, DEPTH_INFINITE = 2; }
  static class IProject { void refreshLocal(int d, Object m) {} IProject getFolder(String n) { return this; } }
  static class ReadmeBuilder { static void process(Project p, MarkdownType t) {} }
  enum MarkdownType { Project, Readme }
  static class Project { boolean changed; String getName() { return "AnyProject"; } }
  static class Manager {
    void exportProject(Project p) throws java.io.IOException { p.changed = false; calls.add("saved"); }
    void clearCache(Project p) {}
  }
  static class Log { void info(String m) {} }
  static class Engine {
    static boolean isStarted = true;
    static Engine theApp = new Engine(); static Log logStudio = new Log();
    Manager databaseObjectsManager = new Manager();
    static void execute(Runnable r) { r.run(); }
    void removeEngineListener(Object o) {}
    void removeMigrationListener(Object o) {}
  }
  static class ResourcesPlugin {
    static ResourcesPlugin getWorkspace() { return new ResourcesPlugin(); }
    void removeResourceChangeListener(Object o) {}
  }
  static class RequiredProjects { static boolean isRequired(String n) { return false; } }
  static class ProjectManager {
    ProjectExplorerView view;
    boolean hasProjectExplorerView() { return view != null; }
    void setProjectExplorerView(ProjectExplorerView v) { view = v; }
    void setCurrentProject(ProjectTreeObject p) {}
    ProjectExplorerView getProjectExplorerView() { return view; }
    void clear() {}
  }
  static class ConvertigoPlugin {
    static final String PREFERENCE_AUTO_UPDATE_README = "";
    static ProjectManager projectManager = new ProjectManager();
    static Shell mainShell;
    ${extract(plugin, '\tpublic static synchronized Shell getMainShell() {')}
    static ConvertigoPlugin getDefault() { return new ConvertigoPlugin(); }
    static void logInfo(String m) {}
    static void logDebug2(String m) {}
    static void logError(String m, Boolean dialog) { calls.add("error " + m); }
    void closeProjectPluginResource(String n) throws CoreException {}
    static void logException(Exception e, String m) { calls.add("error " + e); }
    static String getProperty(String n) { return "false"; }
    static void asyncExec(Runnable r) { r.run(); }
    void refreshPaletteView() {}
    void setShuttingDown(boolean b) {}
    ProjectExplorerView getProjectExplorerView() { return projectManager.view; }
    void stopEmbeddedTomcat() { calls.add("stopped"); }
  }
  static class CoreException extends Exception {}
  static class TreeObject { TreeParent parent = new TreeParent(); TreeParent getParent() { return parent; } }
  static class TreeParent { void addChild(TreeObject o) {} void removeChild(TreeObject o) {} }
  static class UnloadedProjectTreeObject extends TreeObject { UnloadedProjectTreeObject(Viewer v, String name) {} }
  static class TreeObjectEvent { TreeObjectEvent(Object source) {} }
  static class MigrationManager { static boolean isProjectMigrated(String n) { return true; } }
  static class ProjectLoadingJob {
    ProjectLoadingJob(Viewer v, UnloadedProjectTreeObject o, boolean select, boolean isCopy, String originalName, boolean interactive) {}
    static boolean deferReload(String n, boolean interactive) { return false; }
    void setUser(boolean b) {}
    void schedule() { calls.add("loaded again"); }
  }
  static class ProjectTreeObject extends TreeObject {
    Project project = new Project();
    boolean saveFailed;
    Project getObject() { return project; }
    String getName() { return project.getName(); }
    boolean hasChanged() { return project.changed; }
    void markAsChanged(boolean b) { project.changed = b; }
    void hasBeenModified(boolean b) {}
    IProject getIProject() { return new IProject(); }
    void closeAllEditors() {}
    void clearSourcePickerView() {}
    void clearSavedTreeState(Object o) {}
    ${extractAll(project, ['\tpublic boolean close(boolean interactive) {', '\tpublic boolean saveBeforeClose(boolean interactive) {', '\tpublic void unload() {', '\tpublic boolean save(boolean bDialog) {'])}
  }
  static class Root { List<TreeObject> children = new ArrayList<>(); List<TreeObject> getChildren() { return children; } }
  static class ViewContentProvider {
    ProjectExplorerView projectExplorerView;
    Root root = new Root();
    Root getTreeRoot() { return root; }
    Object[] getChildren(Object o) { return root.children.toArray(); }
    ${extract(content, '\tvoid reloadProject(TreeObject projectTreeObject, boolean interactive) {')}
    ${extract(content, '\tprivate void reloadProject(TreeObject projectTreeObject, boolean isCopy, String originalName, boolean interactive) {')}
  }
  static class Viewer { ViewContentProvider provider = new ViewContentProvider(); Object getContentProvider() { return provider; } void refresh() {} }
  static class ProjectExplorerView {
    Viewer viewer = new Viewer();
    List<TreeObject> addedTreeObjects = new ArrayList<>();
    void clearSelectionChangedListeners() {}
    void fireTreeObjectRemoved(TreeObjectEvent e) {}
    ${extract(view, '\tprotected UnloadedProjectTreeObject unloadProjectTreeObject(ProjectTreeObject projectTreeObject, boolean interactive) {')}
    void reloadProject(ProjectTreeObject p) { calls.add("reloaded"); }
    ${extractAll(view, ['\tpublic void close() {', '\tpublic boolean close(boolean forced) {', '\tprivate void closeAllProjects() {', '\tprivate boolean closeAllProjects(boolean forced) {'])}
  }
  interface IWorkbench {}
  ${extract(read('ConvertigoWorkbenchListener.java'), '\tpublic boolean preShutdown(IWorkbench workbench, boolean forced) {')}
  static void pull(ProjectTreeObject treeProject, int response) {
    var pew = new ProjectExplorerView();
    ${extract(pull, 'switch (response) {', '\n\t\t\t\t\t\t\t}\n')}
  }
  static ProjectTreeObject project(Shell activeWindow, Shell mainWindow, boolean changed) {
    active = activeWindow; main = mainWindow; ConvertigoPlugin.mainShell = null; Shell.own.clear();
    var tree = new ProjectTreeObject(); tree.project.changed = changed;
    return tree;
  }
  static void quit(ProjectTreeObject tree, int answered) {
    answer = answered;
    ConvertigoPlugin.projectManager.view = new ProjectExplorerView();
    ConvertigoPlugin.projectManager.view.viewer.provider.root.children.add(tree);
    new ProjectSaveWindowTest().preShutdown(null, false);
  }
  static void reload(ProjectTreeObject tree, boolean interactive) {
    answer = SWT.YES;
    var view = ConvertigoPlugin.projectManager.view = new ProjectExplorerView();
    view.viewer.provider.projectExplorerView = view;
    view.viewer.provider.reloadProject(tree, interactive);
  }
  static void check(String scenario, ProjectTreeObject tree, boolean changed, String... expected) {
    if (!calls.equals(List.of(expected))) throw new AssertionError(scenario + ": " + calls + " != " + List.of(expected));
    if (tree.hasChanged() != changed) throw new AssertionError(scenario + ": changed " + !changed);
    if (Shell.own.stream().anyMatch(s -> !s.disposed)) throw new AssertionError(scenario + ": window not disposed");
    calls.clear();
  }
  public static void main(String[] args) {
    var scenarios = new java.util.LinkedHashMap<String, Runnable>();
    var studio = new Shell("main");
    scenarios.put("Save after a pull, just after the question", () -> {
      var tree = project(null, studio, true); pull(tree, 1); check("changed", tree, false, "saved");
    });
    scenarios.put("Save after a pull of a project not changed in the Studio", () -> {
      var tree = project(studio, studio, false); pull(tree, 1); check("not changed", tree, false, "saved");
    });
    scenarios.put("Do nothing after a pull", () -> {
      var tree = project(null, studio, false); pull(tree, 2); check("nothing", tree, true);
    });
    scenarios.put("Save without any window", () -> {
      var tree = project(null, null, true); tree.save(false); check("no window", tree, false, "saved");
    });
    scenarios.put("Nothing to save", () -> {
      var tree = project(null, studio, false); tree.save(true); check("not changed", tree, false);
    });
    scenarios.put("Quit behind another application", () -> {
      var tree = project(null, studio, true); quit(tree, SWT.YES); check("yes", tree, false, "question on main", "saved", "stopped");
      tree = project(null, studio, true); quit(tree, SWT.NO); check("no", tree, true, "question on main", "stopped");
    });
    scenarios.put("Quit without any window", () -> {
      var tree = project(null, null, true); quit(tree, SWT.YES); check("yes", tree, false, "question on own", "saved", "stopped");
    });
    scenarios.put("Quit from an active window", () -> {
      var tree = project(new Shell("active"), studio, true); quit(tree, SWT.YES); check("yes", tree, false, "question on active", "saved", "stopped");
    });
    scenarios.put("Reload not asked by the user", () -> {
      var tree = project(null, studio, true); tree.saveFailed = true; // An earlier save failed.
      reload(tree, false); check("behind another application", tree, true, "loaded again");
      tree = project(studio, studio, true); reload(tree, false); check("active window", tree, false, "question on main", "saved", "loaded again");
    });
    scenarios.put("Reload asked by the user", () -> {
      var tree = project(null, studio, true); reload(tree, true); check("yes", tree, false, "question on main", "saved", "loaded again");
    });
    int failed = 0;
    for (var scenario : scenarios.entrySet()) {
      calls.clear();
      try {
        scenario.getValue().run();
      } catch (Throwable t) {
        failed++; System.out.println("FAILED " + scenario.getKey() + ": " + t.getMessage());
      }
    }
    if (failed > 0) throw new AssertionError(failed + " of " + scenarios.size() + " scenarios failed");
    System.out.println(scenarios.size() + " project save scenarios passed");
  }
}
`);
  execFileSync(path.join(javaBin, 'javac'), ['--release', '17', path.join(dir, 'ProjectSaveWindowTest.java')], { stdio: 'inherit' });
  execFileSync(path.join(javaBin, 'java'), ['-cp', dir, 'ProjectSaveWindowTest'], { stdio: 'inherit' });
} finally {
  // Only this newly created test directory is removed.
  fs.rmSync(dir, { recursive: true, force: true });
}
