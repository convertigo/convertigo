// Every icon and every Convertigo class named by plugin.xml must be shipped: Eclipse tells it only once the menu opens.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '..');
const xml = fs.readFileSync(path.join(root, 'plugin.xml'), 'utf8').replace(/<!--[\s\S]*?-->/g, '');
const values = (pattern) => [...new Set([...xml.matchAll(pattern)].map((match) => match[1]))];
const icons = values(/="(icons\/[^"]+)"/g);
const classes = values(/\sclass="(com\.twinsoft\.convertigo\.eclipse\.[\w.]+)[^"]*"/g);
assert.ok(icons.length > 0 && classes.length > 0);
assert.deepEqual(icons.filter((icon) => !fs.existsSync(path.join(root, icon))), [], 'Missing icons');
assert.deepEqual(classes.filter((name) => !fs.existsSync(path.join(root, 'src', `${name.replaceAll('.', '/')}.java`))), [], 'Missing classes');
console.log(`${icons.length} icons and ${classes.length} classes of plugin.xml checked`);
