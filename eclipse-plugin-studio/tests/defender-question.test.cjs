// Exercise the production startup without starting SWT/OSGi: the question of Eclipse about Microsoft Defender waits for a valid PSC.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { execFileSync } = require('node:child_process');
const source = fs.readFileSync(path.join(__dirname, '../src/com/twinsoft/convertigo/eclipse/ConvertigoPlugin.java'), 'utf8');
const start = source.indexOf('\t\ttry {\n\t\t\tdecodePsc();');
const end = source.indexOf('\n\t\t}\n', start);
assert.ok(start >= 0 && end > start, 'startup on the PSC');
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'defender-question-test-'));
const javaBin = process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin') : '';
try {
  fs.writeFileSync(path.join(dir, 'ConvertigoPlugin.java'), `
import java.util.*;
public class ConvertigoPlugin {
  static class PscException extends Exception { PscException(String message) { super(message); } }
  static class Engine { static boolean isStartFailed; }
  static class PlatformUI { static final String PLUGIN_ID = "org.eclipse.ui"; }
  static class Node {
    String name;
    Node(String name) { this.name = name; }
    void putBoolean(String key, boolean value) { defaults.put(name + "/" + key, value); }
  }
  static class DefaultScope {
    static final DefaultScope INSTANCE = new DefaultScope();
    Node getNode(String name) { return new Node(name); }
  }
  static class Log { void message(String message) {} }
  static Map<String, Boolean> defaults = new HashMap<>();
  static Log studioLog = new Log();
  static boolean valid;
  static int engines, wizards;
  static void decodePsc() throws PscException { if (!valid) throw new PscException("no PSC"); }
  static void asyncExec(Runnable task) { task.run(); }
  static void runSetup() { wizards++; }
  static void start(Exception failure) throws Exception {
    defaults.clear();
    engines = wizards = 0;
    final Exception afterPscException[] = { failure };
    final Runnable afterPscOk = () -> engines++;
${source.slice(start, end + 4)}
  }
  static boolean asked() { return !defaults.getOrDefault("org.eclipse.ui/windows.defender.startup.check.skip", false); }
  static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
  public static void main(String[] args) throws Exception {
    start(null);
    check(!asked() && wizards == 1 && engines == 0, "The registration wizard must open alone");
    valid = true;
    start(null);
    check(asked() && wizards == 0 && engines == 1, "Eclipse must ask once the PSC is valid");
    try {
      start(new Exception("engine"));
      check(false, "The failure of the engine must be reported");
    } catch (Exception e) {
      check(asked() && wizards == 0, "Only a missing PSC holds the question back");
    }
    System.out.println("3 startup scenarios passed");
  }
}
`);
  execFileSync(path.join(javaBin, 'javac'), ['--release', '21', path.join(dir, 'ConvertigoPlugin.java')], { stdio: 'inherit' });
  execFileSync(path.join(javaBin, 'java'), ['-cp', dir, 'ConvertigoPlugin'], { stdio: 'inherit' });
} finally {
  fs.rmSync(dir, { recursive: true, force: true });
}
