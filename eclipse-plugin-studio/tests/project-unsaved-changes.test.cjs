// Execute the production keepUnsavedChanges method with doubles (no SWT/OSGi): what a replaced project leaves behind.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { execFileSync } = require('node:child_process');
const source = fs.readFileSync(path.join(__dirname, '../src/com/twinsoft/convertigo/eclipse/views/projectexplorer/model/ProjectTreeObject.java'), 'utf8').replaceAll('\r\n', '\n');
const start = source.indexOf('\tprivate static final Semaphore unsavedCopies');
const end = source.indexOf('\n\t}\n', source.indexOf('\tpublic void keepUnsavedChanges() {', start));
assert.ok(start >= 0 && end > start, 'Production method must exist');
const method = source.slice(start, end + 4);
// Each of these would hold the one who deploys, or write over the project just deployed.
assert.doesNotMatch(method, /MessageBox|CustomDialog|doSave|exportProject\(/);

const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'project-unsaved-test-'));
const javaBin = process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin') : '';
try {
  fs.writeFileSync(path.join(dir, 'ProjectUnsavedTest.java'), `
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;
public class ProjectUnsavedTest {
  static List<String> notes = new ArrayList<>();
  static List<IEditorPart> dirty = new ArrayList<>();
  static File root;
  static boolean broken;
  static Map<String, String> flows = Map.of();
  static class Project { String getName() { return "Demo"; } File getDirFile() { return root; } }
  record IPath(String value) { String segment(int i) { return value.split("/")[1]; } }
  record IFile(String path) {
    IPath getFullPath() { return new IPath(path); }
    String getProjectRelativePath() { return path.split("/", 3)[2]; }
  }
  interface IEditorInput {}
  record FileEditorInput(IFile file) implements IEditorInput { IFile getFile() { return file; } }
  record OtherInput() implements IEditorInput {}
  record IDocument(String text) { String get() { return text; } }
  record Provider(String text) { IDocument getDocument(IEditorInput input) { return new IDocument(text); } }
  interface IEditorPart { IEditorInput getEditorInput(); }
  record ITextEditor(IEditorInput input, String text) implements IEditorPart {
    public IEditorInput getEditorInput() { return input; }
    Provider getDocumentProvider() { return new Provider(text); }
  }
  static class Adapters { static <T> T adapt(Object o, Class<T> c) { return ((ITextEditor) o).text() == null ? null : c.cast(o); } }
  static class IWorkbenchPage { IEditorPart[] getDirtyEditors() { return dirty.toArray(new IEditorPart[0]); } }
  static class IWorkbenchWindow { IWorkbenchPage getActivePage() { return new IWorkbenchPage(); } }
  static class PlatformUI {
    static PlatformUI getWorkbench() { return new PlatformUI(); }
    IWorkbenchWindow getActiveWorkbenchWindow() { return new IWorkbenchWindow(); }
  }
  static class CarUtils { static String exportProjectDocument(Project p) { return "old model"; } }
  static class BeansDefaultValues { static String shrinkProject(String d) { return d; } }
  static class YamlConverter {
    static void writeYaml(String d, File yaml, File sub) throws IOException {
      if (broken) throw new IOException("disk");
      Files.writeString(yaml.toPath(), d);
    }
  }
  static class FlowWorkingCopies {
    static Map<String, String> of(Project p) { return flows; }
    static void write(Map<String, String> copies, File folder) throws IOException {
      for (var copy : copies.entrySet()) {
        Files.createDirectories(folder.toPath());
        Files.writeString(folder.toPath().resolve(copy.getKey()), copy.getValue());
      }
    }
  }
  static class DatabaseObjectsManager { static final String UNSAVED_FOLDER = "_private/unsaved"; }
  static class Engine { static Runnable task; static void execute(Runnable r) { task = r; } }
  static class ConvertigoPlugin {
    static void asyncExec(Runnable r) { r.run(); }
    static void logException(Throwable e, String m, boolean dialog) { if (dialog) throw new AssertionError("dialog"); }
    static void logWarning(Throwable e, String m, boolean dialog) { if (dialog) throw new AssertionError("dialog"); }
  }
  static class Display { static Display getDefault() { return null; } }
  static class NotificationPopup {
    String text;
    static NotificationPopup forDisplay(Display d) { return new NotificationPopup(); }
    NotificationPopup title(String t, boolean close) { return this; }
    NotificationPopup text(String t) { text = t; return this; }
    NotificationPopup delay(long d) { return this; }
    int open() { notes.add(text); return 0; }
  }
  boolean changed;
  boolean hasChanged() { return changed; }
  Project getObject() { return new Project(); }
  ${method}
  static ITextEditor editor(String path, String text) { return new ITextEditor(new FileEditorInput(new IFile(path)), text); }
  static Map<String, String> run(boolean changed, String note) throws Exception {
    root = Files.createTempDirectory(Path.of(System.getProperty("java.io.tmpdir")), "demo").toFile();
    var tree = new ProjectUnsavedTest(); tree.changed = changed; notes.clear();
    Engine.task = null;
    tree.keepUnsavedChanges();
    // The reload goes on at once: nothing is written in the UI thread, and the editors are closed meanwhile.
    if (root.list().length > 0 || !notes.isEmpty()) throw new AssertionError("written in the UI thread");
    tree.changed = false;
    var open = List.copyOf(dirty); dirty.clear();
    // The next deployment and the end of the Studio wait for the copy, and only for it.
    var waiting = new Thread(ProjectUnsavedTest::awaitUnsavedCopies); waiting.start(); waiting.join(300);
    if (waiting.isAlive() != (Engine.task != null)) throw new AssertionError("waiting: " + waiting.isAlive());
    if (Engine.task != null) Engine.task.run();
    waiting.join(5000);
    if (waiting.isAlive()) throw new AssertionError("still waiting for a finished copy");
    dirty.addAll(open);
    var kept = new TreeMap<String, String>();
    try (var files = Files.walk(root.toPath())) {
      for (var file : files.filter(Files::isRegularFile).toList()) {
        kept.put(root.toPath().relativize(file).toString().replace('\\\\', '/').replaceFirst("^_private/unsaved/\\\\d{8}-\\\\d{6}/", ""), Files.readString(file));
      }
    }
    if (note == null ? !notes.isEmpty() : notes.size() != 1 || !notes.get(0).contains(note)) throw new AssertionError(notes);
    return kept;
  }
  static void expect(Object actual, Object expected) { if (!actual.equals(expected)) throw new AssertionError(actual + " != " + expected); }
  public static void main(String[] args) throws Exception {
    dirty.add(editor("/Other/a.js", "other")); dirty.add(new ITextEditor(new OtherInput(), "x"));
    expect(run(false, null), Map.of()); // Nothing unsaved in this project: neither a file nor a notification.
    expect(run(true, "are kept in its folder\\n_private/unsaved/"), Map.of("c8oProject.yaml", "old model"));
    flows = Map.of("engine", "applied, not saved"); // Not in the project itself, even when nothing else changed.
    expect(run(false, "are kept"), Map.of("c8oProject.yaml", "old model", "editors/engine", "applied, not saved"));
    flows = Map.of();
    dirty.add(editor("/Demo/js/a.js", "draft"));
    expect(run(false, "are kept"), Map.of("editors/js/a.js", "draft"));
    expect(run(true, "are kept"), Map.of("c8oProject.yaml", "old model", "editors/js/a.js", "draft"));
    dirty.add(0, new ITextEditor(new FileEditorInput(new IFile("/Demo/image")), null)); // No text to keep.
    dirty.add(editor("/Demo/js/b.js", "second"));
    expect(run(true, "could not all be kept"),
        Map.of("c8oProject.yaml", "old model", "editors/js/a.js", "draft", "editors/js/b.js", "second"));
    broken = true; // Neither the project nor an editor in error prevents the others from being kept.
    expect(run(true, "could not all be kept"), Map.of("editors/js/a.js", "draft", "editors/js/b.js", "second"));
    System.out.println("7 unsaved changes scenarios passed");
  }
}
`);
  execFileSync(path.join(javaBin, 'javac'), ['--release', '21', path.join(dir, 'ProjectUnsavedTest.java')], { stdio: 'inherit' });
  execFileSync(path.join(javaBin, 'java'), [`-Djava.io.tmpdir=${dir}`, '-cp', dir, 'ProjectUnsavedTest'], { stdio: 'inherit' });
} finally {
  // Only this newly created test directory is removed.
  fs.rmSync(dir, { recursive: true, force: true });
}
