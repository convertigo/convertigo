// The Tomcat of the Studio has no JSP engine: its default web.xml must not ask for one at each start.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const xml = fs.readFileSync(path.join(__dirname, '../tomcat/conf/web.xml'), 'utf8').replace(/<!--[\s\S]*?-->/g, '');
assert.match(xml, /<servlet-name>default<\/servlet-name>/);
assert.doesNotMatch(xml, /JspServlet|<servlet-name>jsp<\/servlet-name>/);
console.log('Tomcat web.xml without a JSP servlet checked');
