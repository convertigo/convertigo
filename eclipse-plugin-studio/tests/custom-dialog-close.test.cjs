// Execute the production CustomDialog with a JFace double (no SWT/OSGi): what closing its window answers.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { execFileSync } = require('node:child_process');
const root = path.join(__dirname, '../src/com/twinsoft/convertigo/eclipse');
const source = fs.readFileSync(path.join(root, 'dialogs/CustomDialog.java'), 'utf8').replaceAll('\r\n', '\n');
const extract = (signature) => {
  const start = source.indexOf(signature);
  const end = source.indexOf('\n\t}\n', start);
  assert.ok(start >= 0 && end > start, `Production method must exist: ${signature}`);
  return source.slice(start, end + 4);
};
// Closing answers as the last button: in every use of the dialog, it must be the one that does nothing.
const harmless = ['"Do nothing"', '"Do not replace anywhere"', 'IDialogConstants.CANCEL_LABEL', '"Never"'];
let uses = 0;
for (const name of fs.readdirSync(root, { recursive: true }).filter((file) => file.endsWith('.java'))) {
  const text = fs.readFileSync(path.join(root, name), 'utf8');
  for (const [, call] of text.matchAll(/new CustomDialog\(([\s\S]*?)\)\s*;/g)) {
    const last = [...call.matchAll(/new ButtonSpec\(([^,]+),/g)].at(-1)[1].trim();
    assert.ok(harmless.includes(last), `${name}: closing the window would answer ${last}`);
    uses++;
  }
}
assert.ok(uses > 0);

const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'custom-dialog-test-'));
const javaBin = process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin') : '';
try {
  fs.writeFileSync(path.join(dir, 'CustomDialogTest.java'), `
import java.util.List;
public class CustomDialogTest {
  // org.eclipse.jface.window.Window: closing answers CANCEL, 1
  static class Window {
    int code;
    void setReturnCode(int c) { code = c; }
    boolean close() { return true; }
    protected void handleShellCloseEvent() { setReturnCode(1); close(); }
    protected void buttonPressed(int id) {}
  }
  static class CustomDialog extends Window {
    List<String> buttonSpecs;
    CustomDialog(String... specs) { buttonSpecs = List.of(specs); }
    ${extract('\tprotected void buttonPressed(int buttonId) {')}
    ${source.includes('handleShellCloseEvent') ? extract('\tprotected void handleShellCloseEvent() {') : ''}
  }
  static void expect(int actual, int expected) { if (actual != expected) throw new AssertionError(actual + " != " + expected); }
  public static void main(String[] args) {
    var dialog = new CustomDialog("Reload", "Save", "Do nothing");
    dialog.handleShellCloseEvent(); expect(dialog.code, 2);
    for (int i = 0; i < 3; i++) { dialog.buttonPressed(i); expect(dialog.code, i); }
    dialog = new CustomDialog("Always", "Never");
    dialog.handleShellCloseEvent(); expect(dialog.code, 1);
    System.out.println("Closed dialog checked, ${uses} uses");
  }
}
`);
  execFileSync(path.join(javaBin, 'javac'), ['--release', '17', path.join(dir, 'CustomDialogTest.java')], { stdio: 'inherit' });
  execFileSync(path.join(javaBin, 'java'), ['-cp', dir, 'CustomDialogTest'], { stdio: 'inherit' });
} finally {
  // Only this newly created test directory is removed.
  fs.rmSync(dir, { recursive: true, force: true });
}
