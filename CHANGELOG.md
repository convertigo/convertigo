# Changelog

## 8.5.0

#### New Features:

- [#1128](https://github.com/convertigo/convertigo/issues/1128) [Studio] Tigo, the Convertigo AI agent, works from the Assistant view on the project selected in the Studio, whatever its type, with OpenAI Codex, Claude Code or Mistral Vibe
- [#1228](https://github.com/convertigo/convertigo/issues/1228) [Studio] A new **Tigo** perspective arranges the Studio around the Assistant, with the projects and the editors beside it
- [#777](https://github.com/convertigo/convertigo/issues/777) [UrlMapper] URL mappings can return binary responses and Convertigo XML alongside JSON and XML
- [#911](https://github.com/convertigo/convertigo/issues/911) [Studio] Projects, sequences, transactions, NGX pages, shared components and shared actions can be organized with tags, and shown in an optional grouped view
- [#1256](https://github.com/convertigo/convertigo/issues/1256) [Engine] New projects are saved in standard YAML, which any YAML tool can read and edit; existing projects keep their format until they are converted
- [#1261](https://github.com/convertigo/convertigo/issues/1261) [Studio] The new **Backend Debug** view sets JavaScript breakpoints, steps through requests and inspects their values
- [#1319](https://github.com/convertigo/convertigo/issues/1319) [Admin] Retrieve the server's administration API description in OpenAPI 3 as YAML or JSON

#### Improvements:

- [#1032](https://github.com/convertigo/convertigo/issues/1032) [Engine] HTTP responses can use Brotli or Zstandard alongside gzip, according to the encodings accepted by the caller
- [#1039](https://github.com/convertigo/convertigo/issues/1039) [Studio] Update of core components (Eclipse 2026-12, Tomcat 11, Java 25, Node.js 26), with refreshed icons and perspectives in the Eclipse Studio
- [#1041](https://github.com/convertigo/convertigo/issues/1041) [Engine] Cloning referenced projects respects Git URL rewrite rules from the user's Git configuration
- [#1120](https://github.com/convertigo/convertigo/issues/1120) [Studio] The web-based Engine Log viewer opens by default in Eclipse, with the classic viewer still available
- [#1175](https://github.com/convertigo/convertigo/issues/1175) [Admin] Administration requests can target a server instance by an opaque identifier while the instance selector still displays its name
- [#1220](https://github.com/convertigo/convertigo/issues/1220) [Engine] Updated project libraries take effect without restarting the server, projects can use separate JDBC driver versions, project Java sources are compiled and exported with the project, and a server allowed to build can build applications deployed without their build
- [#1221](https://github.com/convertigo/convertigo/issues/1221) [Engine] The new `local_work.directory` property can keep rebuildable project files, such as NGX build files, on fast local storage to speed up builds on shared workspaces
- [#1225](https://github.com/convertigo/convertigo/issues/1225) [Engine] Projects can run sequences without a default connector, and transaction requests can use the only connector or transaction when no default is set
- [#1226](https://github.com/convertigo/convertigo/issues/1226) [Engine] Requests using `__removeSession` without a valid session can run without creating a persistent session
- [#1257](https://github.com/convertigo/convertigo/issues/1257) [Engine] The engine requires Java 25 and interrupts work when a sequence or transaction reaches its response timeout
- [#1280](https://github.com/convertigo/convertigo/issues/1280) [Admin] The legacy administration console and test platform are removed; their links, including project links, open the current console or dashboard
- [#1287](https://github.com/convertigo/convertigo/issues/1287) [Engine] The processes launched by the engine, such as NGX development servers, builds and installations, stop with it, even when it is killed, and Process execute steps can stop their processes at the end of a sequence
- [#1297](https://github.com/convertigo/convertigo/issues/1297) [Engine] Administration views such as global symbols and project export can read requestable settings without running project scripts
- [#1308](https://github.com/convertigo/convertigo/issues/1308) [Engine] Builds keep running the install scripts of npm dependencies with recent npm versions and follow the project's own npm script policies
- [#1309](https://github.com/convertigo/convertigo/issues/1309) [FullSync] On supported platforms, the bundled PouchDB server can start offline without a first-run npm installation
- [#1351](https://github.com/convertigo/convertigo/issues/1351) [Studio] The macOS Studio is delivered as a signed disk image, installs next to other versions and requires macOS 13.5 or later
- [Engine] Requests whose parameters are encrypted with the former RSA option (`__encoded`) are no longer supported and get an HTTP 400 error
- [Engine] The server no longer supplies the old web scripts `scripts/weblib*.js` and jQuery Mobile: a project that still loads them from the server must embed them

#### Bug Fixes:

- [#1211](https://github.com/convertigo/convertigo/issues/1211) [Engine] Fixed, the development servers of the NGX applications stop with the engine
- [#1222](https://github.com/convertigo/convertigo/issues/1222) [Engine] Fixed, NGX builds work on Linux arm64, with the Node.js distribution of this architecture
- [#1421](https://github.com/convertigo/convertigo/issues/1421) [FullSync] Fixed, a database can be reset right after the embedded PouchDB server is activated
- [#1423](https://github.com/convertigo/convertigo/issues/1423) [FullSync] Fixed, requests sent to the embedded PouchDB server while a database is reset always get an answer

## 8.4.9

#### Improvements:

- [#1330](https://github.com/convertigo/convertigo/issues/1330) [Engine] Passwords and authorization values are kept out of the engine log at every log level: database and JDBC connections, certificate stores, Carioca authentication, REST basic authentication and proxy settings, while the log lines keep their context
- [#1334](https://github.com/convertigo/convertigo/issues/1334) [Admin] Project archives are deployed in the background and followed project by project in the Administration console, the Studio and the CLI, so that a long deployment no longer runs into the request timeout of a load balancer or a reverse proxy; deploying the same archives again follows the running deployment
- [#1336](https://github.com/convertigo/convertigo/issues/1336) [Admin] A refresh button in the top bar reloads the data of the current page without clearing it, and pages that follow a state, such as Projects, refresh themselves while they are displayed

#### Bug Fixes:

- [#1328](https://github.com/convertigo/convertigo/issues/1328) [Engine] Fixed, the context pools of the other projects are still managed when a project of the workspace cannot be loaded
- [#1329](https://github.com/convertigo/convertigo/issues/1329) [Admin] Fixed, the certificate list is shown again when a stored certificate password cannot be deciphered, and this certificate is reported so that its password can be set again
- [#1331](https://github.com/convertigo/convertigo/issues/1331) [Docker] Fixed, Helm upgrades apply the changes of `additionalJavaOpts`, `sessionStore.*` and `redis.*` to `JAVA_OPTS`, keep the running credentials that the values leave out, and restart the Convertigo pods only when `JAVA_OPTS` changes
- [#1332](https://github.com/convertigo/convertigo/issues/1332) [Engine] Fixed, with the shared workspace synchronization, the global symbols, users, engine properties and license keys changed in a row on several instances are no longer lost or missed by the other instances
- [#1335](https://github.com/convertigo/convertigo/issues/1335) [Studio] Fixed, a project with undefined global symbols that is deployed, imported or reloaded from outside the Projects view loads without opening the Undefined Global Symbols dialog, as if the creation of the symbols was declined
- [#1337](https://github.com/convertigo/convertigo/issues/1337) [Studio] Fixed, objects dropped before or after a sibling in the Project Explorer or the NGX application viewer are placed and selected at the expected position
- [#1339](https://github.com/convertigo/convertigo/issues/1339) [Engine] Fixed, with the shared workspace synchronization, an instance applies the changes made on another instance even when the shared storage, such as NFS or s3fs, shows them with a delay
- [#1340](https://github.com/convertigo/convertigo/issues/1340) [Admin] Fixed, each sequence started from the dashboard runs in a context of its own, so that two sequences started at the same time no longer wait for each other
- [#1341](https://github.com/convertigo/convertigo/issues/1341) [Engine] Fixed, a build without the Studio stops with the error when the NGX application sources cannot be written, and the Studio writes this error in the engine log
- [#1342](https://github.com/convertigo/convertigo/issues/1342) [Engine] Fixed, right after the engine starts, a request on a project still loading waits for it, one minute at most, instead of failing with "in migration process"
- [#1343](https://github.com/convertigo/convertigo/issues/1343) [Engine] Fixed, the fingerprinted bundles that an application serves from a subfolder, such as the scripts of the PWAs published by No Code Studio, are cached by browsers for a year
- [#1344](https://github.com/convertigo/convertigo/issues/1344) [Engine] Fixed, the engine no longer keeps in memory a compiled copy of every previous version of the js/ files run by include()
- [#1345](https://github.com/convertigo/convertigo/issues/1345) [Studio] Fixed, on macOS, the vertical scroll bar of the Properties view no longer covers the Value column and its editor buttons

## 8.4.8

#### New Features:

- [#1296](https://github.com/convertigo/convertigo/issues/1296) [Admin] Deploy and export several projects together, optionally include declared dependencies in exports, and produce the same project bundles with Gradle
- [#1302](https://github.com/convertigo/convertigo/issues/1302) [Engine] Standard output logs can be written as JSON lines with the log.stdout.format property (LOG_STDOUT_FORMAT in Docker), with the contextual parameters, the stack trace and the request time as fields, either with Convertigo field names (json) or Elastic Common Schema ones (json-ecs), while engine.log keeps its format
- [#1305](https://github.com/convertigo/convertigo/issues/1305) [Studio] The Design tab of the SQL connector can also generate, for each selected table, a COUNT transaction, two NGX shared components over its CRUD sequences, a grid and a form, configurable with variables and events, and a sample page that shows the selected row under the grid; the CRUD transactions it generates now save empty values as NULL

#### Improvements:

- [#1285](https://github.com/convertigo/convertigo/issues/1285) [Studio] Engine preference categories are readable in dark and light themes and can be expanded with the keyboard
- [#1290](https://github.com/convertigo/convertigo/issues/1290) [Docker] Helm installations use installation-specific credentials and create the No Code Studio Baserow administrator with public sign-ups disabled
- [#1292](https://github.com/convertigo/convertigo/issues/1292) [Engine] Log masking now covers transactions called by sequences, including HTTP bodies, headers and URL parameters, without changing the values sent to the target service
- [#1311](https://github.com/convertigo/convertigo/issues/1311) [Engine] Data conversions, document copies and project YAML reads apply the stack limit protection setting (1,000 levels by default, `stack.limit.protection`), with an error naming the operation, the limit and the setting
- [#1312](https://github.com/convertigo/convertigo/issues/1312) [Admin] Masked project properties are edited in password fields that show whether a value is set; the value can be replaced, cleared or set to a global symbol, and saving another property keeps it
- [#1316](https://github.com/convertigo/convertigo/issues/1316) [Docker] The Helm chart ignores line breaks around the password in Redis password files, for standalone Redis, Redis Sentinel and the engine
- [#1317](https://github.com/convertigo/convertigo/issues/1317) [Docker] The Helm chart creates the Baserow bridge key of No Code Studio when it is missing, and can install a C8Oforms archive that is not published on GitHub, checked against its SHA-256 checksum
- [#1326](https://github.com/convertigo/convertigo/issues/1326) [Admin] The certificate list masks the passwords of the certificate stores, like the configuration list, and updating a certificate in the administration console keeps its stored password

#### Bug Fixes:

- [#1282](https://github.com/convertigo/convertigo/issues/1282) [Admin] Fixed, the REST API console sends the response format displayed by default and preserves explicit JSON or XML selections
- [#1283](https://github.com/convertigo/convertigo/issues/1283) [Engine] Fixed, requestables run correctly in projects that bundle their own XML libraries
- [#1284](https://github.com/convertigo/convertigo/issues/1284) [Studio] Fixed, closing an editor or the Studio during an execution no longer freezes the interface, including when execution is paused in debug mode
- [#1286](https://github.com/convertigo/convertigo/issues/1286) [Studio] Fixed, the embedded PouchDB server stops with its Studio, including after a forced shutdown, without affecting other workspaces or restarting in a loop
- [#1289](https://github.com/convertigo/convertigo/issues/1289) [Docker] Fixed, Helm installations complete reliably with several replicas sharing a workspace, resume interrupted setup and keep AWS Marketplace metering disabled unless enabled
- [#1291](https://github.com/convertigo/convertigo/issues/1291) [FullSync] Fixed, loaded projects synchronize their design documents even when their migrated version cannot be saved, and the Admin console reports the save error
- [#1293](https://github.com/convertigo/convertigo/issues/1293) [Admin] Fixed, the instance list refreshes when a selected instance becomes unreachable, and a new login no longer keeps a removed instance selected
- [#1294](https://github.com/convertigo/convertigo/issues/1294) [Engine] Fixed, billing initializes with a custom cryptographic passphrase; these servers now apply the same analytics and server monitoring settings as other servers, while existing passphrases and stored values are preserved
- [#1295](https://github.com/convertigo/convertigo/issues/1295) [Admin] Fixed, cancelling the deployment file chooser keeps the displayed selection consistent, and choosing the same project archive again is accepted
- [#1298](https://github.com/convertigo/convertigo/issues/1298) [Engine] Fixed, PAC proxy lists and DIRECT responses are accepted, and manual or automatic proxy settings apply consistently to HTTP connections and helper processes
- [#1299](https://github.com/convertigo/convertigo/issues/1299) [Studio] Fixed, displaying new lines in the Engine Log view no longer freezes the Studio on Windows; full messages remain available by double-clicking a line
- [#1300](https://github.com/convertigo/convertigo/issues/1300) [Studio] Fixed, the Studio update offers newer builds of the same version again
- [#1301](https://github.com/convertigo/convertigo/issues/1301) [Engine] Fixed, failed SQL transactions report the original query error and return their connection to the pool, allowing subsequent transactions of the same context to run normally
- [#1303](https://github.com/convertigo/convertigo/issues/1303) [Engine] Fixed, the request statistics count the time of nested steps only once: ExecuteSequenceSteps no longer exceeds the request time and (others) is no longer negative
- [#1304](https://github.com/convertigo/convertigo/issues/1304) [Engine] Fixed, the branches of a parallel step convert their JSON source steps reliably, without mixing their rows or looping on the sequence document
- [#1306](https://github.com/convertigo/convertigo/issues/1306) [Studio] Fixed, reloading a project no longer registers it again nor logs that it isn't in the workspace folder, and the Console no longer shows parse errors when a palette describes a dynamic component
- [#1307](https://github.com/convertigo/convertigo/issues/1307) [Studio] Fixed, the JavaScript dialogs of an application in the viewer no longer block the Studio: alerts, confirmations and prompts are shown in a bar of the viewer
- [#1313](https://github.com/convertigo/convertigo/issues/1313) [Admin] Fixed, the legacy project editor shows object icons again
- [#1314](https://github.com/convertigo/convertigo/issues/1314) [Studio] Fixed, the NoCode Databases view imports CRUD sequences from a self-hosted server reached without a port
- [#1315](https://github.com/convertigo/convertigo/issues/1315) [Studio] Fixed, the NoCode Databases view shows tables and views whose name contains a word such as "form" or "gallery"
- [#1322](https://github.com/convertigo/convertigo/issues/1322) [Admin] Fixed, the global symbols list no longer fails when a project of the workspace cannot be loaded
- [#1324](https://github.com/convertigo/convertigo/issues/1324) [Admin] Fixed, an incomplete scheduler request on a workspace without scheduler configuration reports the missing parameter instead of a missing file
- [#1325](https://github.com/convertigo/convertigo/issues/1325) [Admin] Fixed, the Projects page and projects.List show the deployment date of the projects again
- [#1327](https://github.com/convertigo/convertigo/issues/1327) [Admin] Fixed, database_objects.GetIcon answers its icons with the image/png content type

## 8.4.7

#### Improvements:

- [#1033](https://github.com/convertigo/convertigo/issues/1033) [Engine] Production application and Admin static assets now use appropriate browser caching; Admin and Dashboard pages offer a controlled reload when an update removes a required UI file
- [#1229](https://github.com/convertigo/convertigo/issues/1229) [Dashboard] Editing a test case now expands the prefilled variables and collapses the test case list
- [#1230](https://github.com/convertigo/convertigo/issues/1230) [Dashboard] Comments now support Markdown, HTML and multilingual content, with expandable previews for long descriptions
- [#1233](https://github.com/convertigo/convertigo/issues/1233) [Redis] Session stores now support external Redis Sentinel deployments for automatic master discovery and failover
- [#1237](https://github.com/convertigo/convertigo/issues/1237) [Engine] Binary downloads of local-file attachments now stream without loading the entire file into memory, supporting large files and concurrent downloads with bounded memory use
- [#1238](https://github.com/convertigo/convertigo/issues/1238) [Engine] REST operations now forward only their declared parameters, path variables and routing parameters to the engine, multipart fields included, and apply the "secure connection required" property of their target
- [#1240](https://github.com/convertigo/convertigo/issues/1240) [Engine] Stub responses are always read from the project's `stubs` directory and, outside the Studio, follow the authentication rules of the requestable they stand for
- [#1242](https://github.com/convertigo/convertigo/issues/1242) [Engine] The `__content_type` parameter now accepts `text/plain`, `application/json` and `application/octet-stream`, and JSONP callback names must be JavaScript identifiers
- [#1243](https://github.com/convertigo/convertigo/issues/1243) [Engine] HTTP transactions now apply their destination policy to the redirects they follow: redirects to another origin require a Private transaction or `allowedUriOverride=absolute`
- [#1246](https://github.com/convertigo/convertigo/issues/1246) [Redis] Session stores now make fewer Redis round trips and writes per request: an attribute set again unchanged is no longer written, a session is read with one command, its indexes are updated in the same call and counted sessions are checked in batches; `Crypto2` reuses its key and ciphers. An attribute that a request sets again unchanged no longer overwrites a value written meanwhile by another request
- [#1253](https://github.com/convertigo/convertigo/issues/1253) [Engine] Multipart requests no longer start an external process to remove their temporary upload folder, now only created when a file or a large field is written, and REST operations remove it at the end of the request instead of leaving the uploaded files in the temporary directory
- [#1266](https://github.com/convertigo/convertigo/issues/1266) [Docker] Tomcat no longer logs the JVM arguments at startup, as `JAVA_OPTS` can carry passwords
- [#1270](https://github.com/convertigo/convertigo/issues/1270) [Engine] Billing no longer holds a global lock on the requests: each ticket manager has its own writer and a queue bounded by `billing.queue.capacity`, the database manager writes the tickets handed together in one transaction, the HTTP manager posts them by 25 events, and the queued tickets are written when the engine stops. Beyond the capacity, a ticket is dropped and counted instead of the memory growing
- [#1271](https://github.com/convertigo/convertigo/issues/1271) [Studio] Private requestables called over HTTP now need the administrator role in the Studio too, as on a server; the editors and web tools of the Studio are not affected
- [#1272](https://github.com/convertigo/convertigo/issues/1272) [Engine] Eclipse `.project` and `.settings` metadata are now excluded from project archives and hidden from HTTP by default; the Studio restores a missing project description when declaring or opening an existing project

#### Bug Fixes:

- [#1223](https://github.com/convertigo/convertigo/issues/1223) [FullSync] Fixed, new view count functions now combine CouchDB partial results correctly; the Studio exercises custom functions with `rereduce` and offers an explicit repair for old default count functions. Existing view functions are not migrated automatically and should be checked for `rereduce` support
- [#1231](https://github.com/convertigo/convertigo/issues/1231) [Admin] Fixed, forwarding to another instance now bypasses the engine proxy and preserves the selected instance when it is unreachable, showing an explicit error instead of silently switching instances
- [#1234](https://github.com/convertigo/convertigo/issues/1234) [Studio] Fixed, NGX build failures now display an error instead of being reported as successful, and redundant asset copies no longer leave incomplete applications
- [#1235](https://github.com/convertigo/convertigo/issues/1235) [Engine] Fixed, calls to missing projects or requestables now preserve existing application sessions and authentication, and ordinary invalid calls no longer create unnecessary sessions
- [#1236](https://github.com/convertigo/convertigo/issues/1236) [Redis] Fixed, Redis-backed instances now retry by default when Redis is unavailable at startup and recover without a restart; readiness reflects availability and session-dependent requests return HTTP 503 while waiting
- [#1241](https://github.com/convertigo/convertigo/issues/1241) [Engine] Fixed, a clone of a requestable step, sequence or transaction now has its own order of variables and steps: variables added during a run, such as the dynamic `__POST_` and `__GET_` parameters of a call or variables added by a script, no longer pile up in the objects of the project nor make concurrent runs fail with an `IndexOutOfBoundsException`
- [#1244](https://github.com/convertigo/convertigo/issues/1244) [Engine] Fixed, JavaScript strings built by concatenation and shared between concurrent requests no longer give a wrong text or a `ClassCastException`
- [#1245](https://github.com/convertigo/convertigo/issues/1245) [Engine] Fixed, the statistics of concurrent requests no longer corrupt their shared maps (`ClassCastException: HashMap$Node cannot be cast to HashMap$TreeNode`)
- [#1247](https://github.com/convertigo/convertigo/issues/1247) [Redis] Fixed, a session is now written to Redis before the response and before its context is released, so the next requests see it on any instance, and a login no longer gets a new session cookie at the next request
- [#1249](https://github.com/convertigo/convertigo/issues/1249) [Redis] Fixed, the contexts of a request are now saved to Redis before their lock is released, so concurrent requests of the same named context no longer lose updates; a stored context lives as long as the context timeout of its project, within the session timeout
- [#1250](https://github.com/convertigo/convertigo/issues/1250) [Engine] Fixed, deploying a project archive that also contains other project files, such as a sample project, now deploys the outer project
- [#1251](https://github.com/convertigo/convertigo/issues/1251) [Redis] Fixed, stored contexts are now indexed by session and by expiry time, so the index no longer keeps the expired ones, and the contexts of an invalidated session are removed with it, including the context of the request that invalidated it
- [#1252](https://github.com/convertigo/convertigo/issues/1252) [Redis] Fixed, an instance now only drops its own copies of the stored contexts when they expire or when it stops, and no longer deletes from Redis a context that other instances may still use
- [#1254](https://github.com/convertigo/convertigo/issues/1254) [Engine] Fixed, concurrent requests of a session asking for a dynamic context (`__context=*`) now each get their own context instead of sometimes sharing one and waiting for each other, and a request removing its context no longer holds its response until another request of that context ends
- [#1255](https://github.com/convertigo/convertigo/issues/1255) [Engine] Fixed, a compiled script reading one of its top-level `const` no longer keeps in memory the scopes of its first runs, with everything they reach, for the life of the engine: Rhino is updated to 1.9.2, whose default refusal of the Java serialization of its objects does not concern the engine
- [#1260](https://github.com/convertigo/convertigo/issues/1260) [Engine] Fixed, an idle context no longer keeps in memory the values evaluated by the last step of its sequence, such as its JSON or XML data and the JavaScript scopes they reach
- [#1262](https://github.com/convertigo/convertigo/issues/1262) [Studio] Fixed, repeated FullSync synchronization errors no longer stack duplicate modal dialogs; notifications are shown one at a time with their correct severity
- [#1263](https://github.com/convertigo/convertigo/issues/1263) [Engine] Fixed, an instance is no longer reported ready before the projects of its workspace are loaded: `engine.Supervision` reports `convertigo.projects=KO` meanwhile, and the readiness probe of the Helm chart waits for `OK`
- [#1265](https://github.com/convertigo/convertigo/issues/1265) [Engine] Fixed, an internal request created with `__nolog=true` among its parameters is no longer logged, nor what it runs, and its caller logs again once it ends
- [#1267](https://github.com/convertigo/convertigo/issues/1267) [Engine] Fixed, the export of a project without its test cases and the timestamps of mobile builds no longer leave directories open when walking them is interrupted by an error
- [#1273](https://github.com/convertigo/convertigo/issues/1273) [Studio] Fixed, the embedded Log viewer now reconnects by itself when its session is invalidated, instead of staying in error until it is reopened; the failed call is not replayed
- [#1274](https://github.com/convertigo/convertigo/issues/1274) [Engine] Fixed, reloading or redeploying a project now refreshes its cached XSLT stylesheets, including imported and included files; stylesheet changes on disk require a project reload or deployment
- [#1275](https://github.com/convertigo/convertigo/issues/1275) [Redis] Fixed, SiteClipper now restores its context and preserves target site cookies across instances sharing the Redis session store
- [#1276](https://github.com/convertigo/convertigo/issues/1276) [Engine] Fixed, plain-text or empty values in encrypted engine properties no longer prevent startup or configuration reload; saving the configuration stores these values encrypted
- [#1278](https://github.com/convertigo/convertigo/issues/1278) [Dashboard] Fixed, while a requestable is running, its test cases can no longer be executed again and the response area keeps its loading indicator until the response arrives; Enter in a variable field now executes the requestable with the entered values instead of the first test case

## 8.4.6

#### Improvements:

- [#1165](https://github.com/convertigo/convertigo/issues/1165) [Studio] Object searches can now combine filters for broken sources, inactive objects, symbol usage and undefined symbols; PDF steps also flag broken sources in the project tree
- [#1169](https://github.com/convertigo/convertigo/issues/1169) [Engine] Missing JDBC and SAP JCo libraries now report where to install the official jars, and Docker deployments recognize native libraries placed in `/workspace/lib`
- [#1177](https://github.com/convertigo/convertigo/issues/1177) [Engine] REST operations with Terminate session enabled now use independent request-only sessions without a session cookie, preventing concurrent calls from blocking or interrupting each other and avoiding Redis session-store waits
- [#1179](https://github.com/convertigo/convertigo/issues/1179) [Engine] URL imports no longer load the same project twice, and cyclic project references no longer cause unnecessary Git clones
- [#1180](https://github.com/convertigo/convertigo/issues/1180) [Studio] Large NGX projects now use less memory
- [#1194](https://github.com/convertigo/convertigo/issues/1194) [Studio] Changing properties, renaming objects and opening class or custom action editors are now faster in large NGX applications
- [#1197](https://github.com/convertigo/convertigo/issues/1197) [Engine] Large NGX projects now load, reload, save and generate their sources faster, including projects with many shared components
- [#1198](https://github.com/convertigo/convertigo/issues/1198) [Studio] Project refreshes now exclude symbolic links to folders from Eclipse resources, avoiding slowdowns caused by large linked directories
- [#1213](https://github.com/convertigo/convertigo/issues/1213) [Engine] CAR archive deployments now perform fewer filesystem operations, improving deployment times on high-latency storage
- [#1214](https://github.com/convertigo/convertigo/issues/1214) [Engine] The connector connection string override is now reserved to calls made inside the engine
- [#1215](https://github.com/convertigo/convertigo/issues/1215) [FullSync] FullSync connectors can allow bidirectional client replication, allow pull only, or keep their database for server-side use only with the new Replication Access property; the most restrictive settings apply to a shared database, and clients can only update the documents they can read
- [#1224](https://github.com/convertigo/convertigo/issues/1224) [Admin] The labels of the error display properties now say what each one shows, and that hiding all error information overrides them; the console shows the line breaks of multi-line labels, such as the CORS policy, instead of `&#10;`

#### Bug Fixes:

- [#1167](https://github.com/convertigo/convertigo/issues/1167) [Engine] Fixed, optional public-IP discovery no longer blocks server startup when its external service is unreachable
- [#1168](https://github.com/convertigo/convertigo/issues/1168) [Engine] Fixed, the SAP JCo placeholder jar no longer shadows an installed official `sapjco3.jar`
- [#1181](https://github.com/convertigo/convertigo/issues/1181) [Studio] Fixed, closing an NGX application editor no longer stops the development server of a same-named project in another Studio
- [#1182](https://github.com/convertigo/convertigo/issues/1182) [Studio] Fixed, reloading or deleting projects now releases their previous versions, preventing memory accumulation during repeated reloads
- [#1185](https://github.com/convertigo/convertigo/issues/1185) [FullSync] Fixed, PostFind transactions with varying query parameters no longer accumulate compiled scripts in memory
- [#1186](https://github.com/convertigo/convertigo/issues/1186) [Engine] Fixed, `use()` now returns results from the current project version after a reload or redeployment
- [#1187](https://github.com/convertigo/convertigo/issues/1187) [Engine] Fixed, SQL connection pools now use current connector settings after reload or deployment and close when the project is deleted
- [#1188](https://github.com/convertigo/convertigo/issues/1188) [Studio] Fixed, shared actions and components now use the current library version when regenerated after a library reload
- [#1190](https://github.com/convertigo/convertigo/issues/1190) [Engine] Fixed, project schemas are now refreshed after a Studio project reload
- [#1191](https://github.com/convertigo/convertigo/issues/1191) [Studio] Fixed, creating a shared component from page objects now updates the generated page to use that component
- [#1196](https://github.com/convertigo/convertigo/issues/1196) [Studio] Fixed, switching or closing large NGX TypeScript editors no longer freezes the Studio or retains closed documents; the Angular language server is now disabled by default for TypeScript and can be re-enabled in Preferences
- [#1199](https://github.com/convertigo/convertigo/issues/1199) [Studio] Fixed, Git decorations in the projects tree no longer blink while projects load
- [#1200](https://github.com/convertigo/convertigo/issues/1200) [FullSync] Fixed, document access restrictions now also apply to attachments and multipart document responses
- [#1203](https://github.com/convertigo/convertigo/issues/1203) [Studio] Fixed, NGX application previews no longer show an empty page when accessed through the engine development gateway
- [#1204](https://github.com/convertigo/convertigo/issues/1204) [Studio] Fixed, the initial NGX source generation now preserves pages and components edited before the builder initializes
- [#1205](https://github.com/convertigo/convertigo/issues/1205) [Studio] Fixed, concurrent property reads no longer lose property names or categories
- [#1206](https://github.com/convertigo/convertigo/issues/1206) [FullSync] Fixed, CouchDB design documents created or renamed outside Eclipse now sync to their database, and connector changes to the server or credentials take effect in existing sessions
- [#1207](https://github.com/convertigo/convertigo/issues/1207) [Studio] Fixed, Ionic 3 applications can now be converted to NGX with their shared component variables and custom action imports preserved
- [#1208](https://github.com/convertigo/convertigo/issues/1208) [Engine] Fixed, projects imported by archive or repository URL now keep their internal project name unless a valid explicit rename is requested
- [#1210](https://github.com/convertigo/convertigo/issues/1210) [Engine] Fixed, an unreadable XSD reference without a namespace no longer causes project schema generation to fail
- [#1212](https://github.com/convertigo/convertigo/issues/1212) [Engine] Fixed, logs now retain the correct project and request attribution across asynchronous and nested calls
- [#1219](https://github.com/convertigo/convertigo/issues/1219) [Engine] Fixed, after overlapping reloads of an NGX project in the Studio, editing it no longer writes its generated sources again from the previous version

## 8.4.5

#### Bug Fixes:

- [#1201](https://github.com/convertigo/convertigo/issues/1201) [Engine] Fixed, HTML emails generated by the SMTP step from an XSL file keep the attributes of their elements (links, images, inline styles), lost since 8.4.4

## 8.4.4

#### New Features:

- [#1124](https://github.com/convertigo/convertigo/issues/1124) [Engine] Projects can now use a `.httpignore` file with Git-style patterns to prevent selected files and directories from being served over HTTP

#### Improvements:

- [#1118](https://github.com/convertigo/convertigo/issues/1118) [Dashboard] Request results can now be expanded to fill the available screen height
- [#1119](https://github.com/convertigo/convertigo/issues/1119) [Studio] An optional web-based Engine Log viewer is now available as a preview alongside the default SWT viewer
- [#1126](https://github.com/convertigo/convertigo/issues/1126) [Engine] Minor dependency updates
- [#1127](https://github.com/convertigo/convertigo/issues/1127) [Dashboard] Sequence, transaction and test case requests can now be copied as URLs, cURL commands, JavaScript fetch calls or POST bodies
- [#1133](https://github.com/convertigo/convertigo/issues/1133) [Studio] NGX directives now have readable labels in the project tree, including the newer Angular control flow directives
- [#1140](https://github.com/convertigo/convertigo/issues/1140) [NGX] The `@for` directive now supplies a default tracking expression and exposes the configured loop index variable
- [#1143](https://github.com/convertigo/convertigo/issues/1143) [Admin] Scheduler jobs and schedules can now be exported and imported for backup or migration, with merge and replace options
- [#1151](https://github.com/convertigo/convertigo/issues/1151) [Admin] Certificates can now be exported and imported together with their configuration and project mappings
- [#1154](https://github.com/convertigo/convertigo/issues/1154) [Docker] Docker deployments can now trust custom CAs for outbound TLS by mounting them in `/certificates` with `USE_SYSTEM_CA_CERTS` set, through the Eclipse Temurin base image entrypoint
- [#1157](https://github.com/convertigo/convertigo/issues/1157) [Engine] Projects are now loaded only from the YAML format by default, with an option to re-enable the legacy XML format
- [#1158](https://github.com/convertigo/convertigo/issues/1158) [Engine] HTTP transactions now control whether request parameters may override the target URL or add request headers, with conservative defaults, and Download HTTP transactions write files only inside their configured folder
- [#1159](https://github.com/convertigo/convertigo/issues/1159) [Engine] Project archive extraction now keeps extracted files within the project directory
- [#1160](https://github.com/convertigo/convertigo/issues/1160) [Admin] Certificate removal is now restricted to files within the certificate directory
- [#1161](https://github.com/convertigo/convertigo/issues/1161) [Engine] XML parsing now rejects external entities and external DTDs, and the obsolete `__handleComplex` request option has been removed
- [#1164](https://github.com/convertigo/convertigo/issues/1164) [Engine] CAR archives in the workspace projects directory are now removed after successful deployment, and project deletion also removes matching archives with versioned filenames, preventing unintended redeployment on restart

#### Bug Fixes:

- [#1121](https://github.com/convertigo/convertigo/issues/1121) [Engine] Fixed, live log viewers now continue across log file rotation without missing or duplicating lines
- [#1125](https://github.com/convertigo/convertigo/issues/1125) [Admin] Fixed, web log viewers now limit the number of loaded lines to a configurable maximum, preventing unbounded buffer growth during long sessions
- [#1129](https://github.com/convertigo/convertigo/issues/1129) [Studio] Fixed, importing or exporting backend variables and creating test cases now preserve symbol references instead of copying resolved values; frontend variable imports leave those values empty
- [#1132](https://github.com/convertigo/convertigo/issues/1132) [Engine] Fixed, instances sharing a workspace and the same public URL now receive changes made by peer instances without requiring a restart
- [#1134](https://github.com/convertigo/convertigo/issues/1134) [NGX] Fixed, Angular switch directives now generate correctly, with support for default cases and empty-list content in `@for` loops
- [#1135](https://github.com/convertigo/convertigo/issues/1135) [Studio] Fixed, Javelin connection addresses containing colons in connection parameters now display the correct host and port in the editor
- [#1136](https://github.com/convertigo/convertigo/issues/1136) [Admin] Fixed, FullSync view functions can now be edited, and the editor warns when project reloads may overwrite database changes
- [#1137](https://github.com/convertigo/convertigo/issues/1137) [Engine] Fixed, the file cache now removes obsolete response files after cache refreshes and cleans up orphaned files to prevent disk accumulation
- [#1142](https://github.com/convertigo/convertigo/issues/1142) [Engine] Fixed, generated OpenAPI YAML no longer includes unsupported internal schema properties
- [#1144](https://github.com/convertigo/convertigo/issues/1144) [Dashboard] Fixed, binary request responses now use the browser download mechanism instead of displaying file contents in the result editor
- [#1147](https://github.com/convertigo/convertigo/issues/1147) [Admin] Fixed, legacy administration links now redirect to the current login page, and logout works again in the legacy console
- [#1149](https://github.com/convertigo/convertigo/issues/1149) [Engine] Fixed, static project files without a recognized extension now receive a content type detected from their contents, allowing extensionless PDFs to display correctly
- [#1150](https://github.com/convertigo/convertigo/issues/1150) [FullSync] Fixed, replication users can now read design documents, restoring database version checks and local database resets after a server database is recreated
- [#1152](https://github.com/convertigo/convertigo/issues/1152) [Engine] Fixed, project library updates in shared workspaces no longer replace JAR files still used by running requests, avoiding stale file handle errors
- [#1153](https://github.com/convertigo/convertigo/issues/1153) [NGX] Fixed, Show Loading now applies its spinner and appearance options correctly with Mobile Builder template 8.4.0.54
- [#1155](https://github.com/convertigo/convertigo/issues/1155) [Engine] Fixed, Redis-backed sessions now preserve `Properties` and W3C DOM attribute types (`Document`, `Element`, `Node`, `NodeList`) across serialization instead of returning untyped maps or dropping documents
- [#1156](https://github.com/convertigo/convertigo/issues/1156) [Studio] Fixed, an empty shared component reference no longer copies unrelated library components into the consuming project, and deleting it removes its dependency registration without restarting Studio
- [#1163](https://github.com/convertigo/convertigo/issues/1163) [Admin] Fixed, importing a project by URL now requires the projects configuration role instead of the read-only role
- [#1166](https://github.com/convertigo/convertigo/issues/1166) [Admin] Fixed, the Swagger UI console now displays responses of REST operations that declare no status code, and generated OpenAPI 3 specifications include a default `200` response for them

---

## 8.4.3

#### Improvements:

- [#1091](https://github.com/convertigo/convertigo/issues/1091) [Studio] The NGX icon picker now includes a search field for faster icon selection
- [#1093](https://github.com/convertigo/convertigo/issues/1093) [Engine] Docker deployments can now declare explicit public CORS origins, and administration responses include safer default security headers
- [#1094](https://github.com/convertigo/convertigo/issues/1094) [Engine] Hardened deployments can now hide more public engine details from unauthenticated responses and API specifications
- [#1100](https://github.com/convertigo/convertigo/issues/1100) [Studio] Mobile application launch actions now use consistent labels and availability from project and application nodes
- [#1104](https://github.com/convertigo/convertigo/issues/1104) [Studio] Unused external shared component sources are now cleaned immediately after deletion, avoiding rebuild errors before project reload
- [#1106](https://github.com/convertigo/convertigo/issues/1106) [Engine] Large project deploy, reload and startup now use less transient memory and avoid unnecessary project model parsing
- [#1107](https://github.com/convertigo/convertigo/issues/1107) [Studio] The NoCode Database embedded view remains compatible with newer server versions and hides unsupported actions
- [#1115](https://github.com/convertigo/convertigo/issues/1115) [Admin] Monitor charts now open with recent server-side history instead of starting empty after page load
- [#1116](https://github.com/convertigo/convertigo/issues/1116) [Redis] Redis mode can now connect with TLS or mutual TLS, including truststore and client certificate configuration
- [#1117](https://github.com/convertigo/convertigo/issues/1117) [Admin] Engine properties overridden from JVM system properties now show a restart hint in the configuration page

#### Bug Fixes:

- [#1089](https://github.com/convertigo/convertigo/issues/1089) [NGX] Fixed, standalone shared components now keep their required local module imports even when the same modules are already used by page templates
- [#1090](https://github.com/convertigo/convertigo/issues/1090) [NGX] Fixed, Ionic tabs now generate working standalone routes, and obsolete manual tab-selection properties are no longer exposed in Studio
- [#1096](https://github.com/convertigo/convertigo/issues/1096) [Admin] Fixed, the live log viewer now recovers from reverse-proxy long-poll timeouts without showing spurious errors
- [#1097](https://github.com/convertigo/convertigo/issues/1097) [Admin] Fixed, the Notifications configuration now displays the correct SMTP label
- [#1098](https://github.com/convertigo/convertigo/issues/1098) [Engine] Fixed, deployment notification emails now use configurable server information instead of trial-environment defaults
- [#1099](https://github.com/convertigo/convertigo/issues/1099) [Studio] Fixed, Source Picker dialogs now keep their cancel and confirm buttons visible without requiring a window resize
- [#1101](https://github.com/convertigo/convertigo/issues/1101) [NGX] Fixed, standalone applications now build and route correctly when menus use shared components or pages target a specific menu
- [#1102](https://github.com/convertigo/convertigo/issues/1102) [Admin] Fixed, scheduler job groups can be saved without selected jobs, and scheduled requestables now expose their variables and test cases again
- [#1108](https://github.com/convertigo/convertigo/issues/1108) [Admin] Fixed, project edition pages can now be opened directly or refreshed from the browser
- [#1109](https://github.com/convertigo/convertigo/issues/1109) [AuthStarter] Fixed, the AuthStarter template now uses the correct page authorization, sign-out and authenticated user bindings
- [#1110](https://github.com/convertigo/convertigo/issues/1110) [Admin] Fixed, connection access dates now display consistently across server and browser locales
- [#1111](https://github.com/convertigo/convertigo/issues/1111) [Admin] Fixed, log search and filtering now remain stable while live logs are updating
- [#1112](https://github.com/convertigo/convertigo/issues/1112) [Admin] Fixed, the log time picker now keeps server-timezone values stable, and dashboard frontend previews render correctly in Firefox
- [#1113](https://github.com/convertigo/convertigo/issues/1113) [Engine] Fixed, requests sharing the same context can no longer execute concurrently during a local context lock race
- [#1114](https://github.com/convertigo/convertigo/issues/1114) [Admin] Fixed, monitor and log viewer polling now keep returning available data when runtime counters or rotated log files are temporarily unavailable

---

## 8.4.2

#### New Features:

- [#1052](https://github.com/convertigo/convertigo/issues/1052) [Engine] Shared-workspace clustered deployments now apply project, symbol and configuration changes across instances without restart

#### Improvements:

- [#1055](https://github.com/convertigo/convertigo/issues/1055) [Admin] The FullSync databases page now guides you to the FullSync configuration when CouchDB settings are invalid or unreachable
- [#1063](https://github.com/convertigo/convertigo/issues/1063) [Dashboard] Backend requestable pages now expand long comments and localize multilingual descriptions automatically
- [#1069](https://github.com/convertigo/convertigo/issues/1069) [Studio] Database object pickers now share a consistent project order, filtering behavior and requestable selection
- [#1074](https://github.com/convertigo/convertigo/issues/1074) [Dashboard] Public dashboard pages now provide a direct login shortcut to reveal hidden and private objects
- [#1075](https://github.com/convertigo/convertigo/issues/1075) [Dashboard] Backend requestable forms now keep the Execute action readily available and offer a faster way to send all variables
- [#1077](https://github.com/convertigo/convertigo/issues/1077) [Admin] The home page now includes a reset action for Requests Duration statistics
- [#1081](https://github.com/convertigo/convertigo/issues/1081) [Studio] Proxy settings can now be saved directly from the setup wizard even when Studio is already registered
- [#1082](https://github.com/convertigo/convertigo/issues/1082) [Proxy] npm-based frontend builds can now run through NTLM corporate proxies without requiring CNTLM
- [#1085](https://github.com/convertigo/convertigo/issues/1085) [Admin] Dedicated Config roles now control access to the configuration page and related services more precisely
- [#1087](https://github.com/convertigo/convertigo/issues/1087) [Admin] Account role tooltips in the sidebar now wrap correctly and remain readable

#### Bug Fixes:

- [#1051](https://github.com/convertigo/convertigo/issues/1051) [Studio] Fixed, TypeScript expressions containing operators such as `=` are now displayed correctly in shared component variable labels
- [#1057](https://github.com/convertigo/convertigo/issues/1057) [Admin] Fixed, large XML admin responses no longer fail to load because of entity expansion limits in the frontend parser
- [#1058](https://github.com/convertigo/convertigo/issues/1058) [Studio] Fixed, you can now paste text into the treeview comment placeholder
- [#1059](https://github.com/convertigo/convertigo/issues/1059) [FullSync] Fixed, authenticated FullSync users and groups are now restored correctly from Redis-backed HTTP sessions
- [#1060](https://github.com/convertigo/convertigo/issues/1060) [Studio] Fixed, Ctrl+dragging a Sequence onto an NGX event now creates the expected Call Sequence action
- [#1061](https://github.com/convertigo/convertigo/issues/1061) [Admin] Fixed, direct admin and dashboard URLs now work whether or not the trailing slash is present
- [#1062](https://github.com/convertigo/convertigo/issues/1062) [Engine] Fixed, project deletion and forced redeploy are now more reliable on slow shared NFS workspaces
- [#1064](https://github.com/convertigo/convertigo/issues/1064) [Redis] Fixed, Redis-backed sessions now behave consistently for counting, billing, cleanup and clustered administration
- [#1066](https://github.com/convertigo/convertigo/issues/1066) [Dashboard] Fixed, public dashboard deep links now open correctly on first load when anonymous access is enabled
- [#1067](https://github.com/convertigo/convertigo/issues/1067) [FlashUpdate] Fixed, concurrent preparation of the same mobile flash update no longer causes random platform build failures
- [#1071](https://github.com/convertigo/convertigo/issues/1071) [Mobile] Fixed, missing frontend assets now return `404` instead of the application shell while SPA deep links continue to work
- [#1072](https://github.com/convertigo/convertigo/issues/1072) [Studio] Fixed, deployment confirmation links now open the new dashboard/backend instead of the legacy Administration Console
- [#1073](https://github.com/convertigo/convertigo/issues/1073) [FullSync] Fixed, invalid CouchDB settings no longer trigger browser authentication popups through the FullSync proxy
- [#1076](https://github.com/convertigo/convertigo/issues/1076) [Studio] Fixed, closing a requestable editor after execution no longer logs a false context removal warning
- [#1078](https://github.com/convertigo/convertigo/issues/1078) [Admin] Fixed, role-limited users now land on the correct pages and no longer trigger unauthorized console service loops
- [#1079](https://github.com/convertigo/convertigo/issues/1079) [Studio] Fixed, new Log steps now start with the correct default name and expression values
- [#1083](https://github.com/convertigo/convertigo/issues/1083) [Studio] Fixed, NTLM proxy test errors are now fully visible in the proxy configuration dialog
- [#1084](https://github.com/convertigo/convertigo/issues/1084) [Studio] Fixed, reopening the NGX source picker now reselects the correct local model even when names share a common prefix
- [#1086](https://github.com/convertigo/convertigo/issues/1086) [FullSync] Fixed, the public FullSync root now answers like CouchDB for SDK discovery while server-level administration endpoints remain protected
- [#1088](https://github.com/convertigo/convertigo/issues/1088) [Dashboard] Fixed, backend requestable values no longer reset while editing, and secret fields no longer trigger browser credential autofill

---

## 8.4.1

#### Improvements:

- [#873](https://github.com/convertigo/convertigo/issues/873) [NGX] Global and Local variables defined in Shared Actions are now visible in the Source Picker
- [#1040](https://github.com/convertigo/convertigo/issues/1040) [Studio] Starter projects imported from the Marketplace are now automatically initialized with Git
- [#1050](https://github.com/convertigo/convertigo/issues/1050) [Studio] Dropping a Shared Component between projects no longer generates excessive warning logs about missing cached models

#### Bug Fixes:

- [#1034](https://github.com/convertigo/convertigo/issues/1034) [Studio] Fixed, editing text in a cell editor within a dialog on macOS no longer causes UI deadlocks
- [#1035](https://github.com/convertigo/convertigo/issues/1035) [Studio] Fixed, the “after registration” link has been updated
- [#1036](https://github.com/convertigo/convertigo/issues/1036) [Admin] Fixed, external links in the sidebar now open in a new browser tab
- [#1037](https://github.com/convertigo/convertigo/issues/1037) [FullSync] Fixed, DocumentId search autocomplete now suggests results from all pages instead of only the first one
- [#1038](https://github.com/convertigo/convertigo/issues/1038) [Engine] Fixed, `<base href>` is no longer rewritten for projects using templates prior to 8.4.0
- [#1042](https://github.com/convertigo/convertigo/issues/1042) [Studio] Fixed, the “Set response header” Step property label is now properly translated in the Properties panel
- [#1043](https://github.com/convertigo/convertigo/issues/1043) [NGX] Fixed, the CallSequenceAction component now correctly displays its target in parentheses
- [#1046](https://github.com/convertigo/convertigo/issues/1046) [Studio] Fixed, “Set response header” and “Get response header” Steps now use distinct default names to prevent unintended renaming and property conflicts
- [#1047](https://github.com/convertigo/convertigo/issues/1047) [HTTP] Fixed, NTLM HTTP transactions now correctly perform the authentication challenge instead of closing the connection

---

## 8.4.0

#### New Features:

- [#882](https://github.com/convertigo/convertigo/issues/882) [NGX] Support for direct import syntax, simplifying generated imports and improving compatibility with modern Angular patterns
- [#884](https://github.com/convertigo/convertigo/issues/884) [Engine/SDK] New admin servlets are now available directly under the project path, easing integration and automation
- [#914](https://github.com/convertigo/convertigo/issues/914) [Studio/NGX] Shared Components can now be generated and consumed through a dedicated shared Angular module
- [#944](https://github.com/convertigo/convertigo/issues/944) [NGX] Introduction of the **Convertigo Assistant** project to create Shared Components using AI-assisted generation
- [#945](https://github.com/convertigo/convertigo/issues/945) [Studio] A new **Marketplace** view allows easy discovery and import of library projects directly into Studio
- [#959](https://github.com/convertigo/convertigo/issues/959) [Studio] Studio can now generate thumbnails and screenshots of NGX applications
- [#1022](https://github.com/convertigo/convertigo/issues/1022) [Studio] New bean actions are available for Page authorization, language management (Get/SetLanguage) and theme management (Get/SetTheme)
- [#1023](https://github.com/convertigo/convertigo/issues/1023) [NGX] New 8.4 projects now include a default Tailwind theme configuration out of the box

#### Improvements:

- [#791](https://github.com/convertigo/convertigo/issues/791) [Admin] The Administration Console has been fully rewritten using Svelte for improved performance and maintainability
- [#842](https://github.com/convertigo/convertigo/issues/842) Update of core dependencies (Eclipse, Tomcat, JVM, Node.js, etc.)
- [#880](https://github.com/convertigo/convertigo/issues/880) [NGX] Support for Angular standalone application generation
- [#881](https://github.com/convertigo/convertigo/issues/881) [NGX] Generated TypeScript code no longer relies on `eval`
- [#893](https://github.com/convertigo/convertigo/issues/893) [NGX] Unused imports are now avoided in generated pages and components
- [#948](https://github.com/convertigo/convertigo/issues/948) [Studio] New **AssistantView** to guide AI-based Shared Component creation
- [#978](https://github.com/convertigo/convertigo/issues/978) [NGX] Ionic `NavParams` deprecation has been addressed
- [#979](https://github.com/convertigo/convertigo/issues/979) [Engine] Automatic ZIP backup is no longer created during project deployment
- [#980](https://github.com/convertigo/convertigo/issues/980) [Documentation] Bean descriptors and note handling have been harmonized
- [#991](https://github.com/convertigo/convertigo/issues/991) [Engine] Legacy `finalize()` usage has been replaced with cleaner-backed resource cleanup
- [#1002](https://github.com/convertigo/convertigo/issues/1002) [Engine] Static file serving has been consolidated and now supports HTTP Range requests
- [#1013](https://github.com/convertigo/convertigo/issues/1013) [Studio] Studio now displays a dedicated task and improved status line while the Mobile Builder runs, including NGX standalone builds
- [#1015](https://github.com/convertigo/convertigo/issues/1015) [Engine] Requests using `__nocache=true` no longer trigger deletion of previous cached results
- [#1029](https://github.com/convertigo/convertigo/issues/1029) [Swagger] Removed obsolete OpenAPI 2 (OAS2) link from generated YAML definitions

#### Bug Fixes:

- [#857](https://github.com/convertigo/convertigo/issues/857) [Admin] Fixed, CORS Policy configuration now renders correctly in the Advanced Config widget
- [#975](https://github.com/convertigo/convertigo/issues/975) [NGX] Fixed, creating or duplicating a project no longer alters bean priority
- [#976](https://github.com/convertigo/convertigo/issues/976) [Studio] Fixed, enabling or disabling I18n recursively on an NgxApp now correctly triggers a build
- [#983](https://github.com/convertigo/convertigo/issues/983) [NGX] Fixed, auto menu selection no longer causes runtime errors
- [#992](https://github.com/convertigo/convertigo/issues/992) Fixed, `JsonSource` is now always defined in Sequence beans
- [#999](https://github.com/convertigo/convertigo/issues/999) [Engine] Fixed, JavaScript numbers are now output as integers when applicable instead of always using decimals
- [#1014](https://github.com/convertigo/convertigo/issues/1014) [Studio] Fixed, the Source Picker modal height no longer prevents access to the end of long objects
- [#1016](https://github.com/convertigo/convertigo/issues/1016) Fixed, the Deploy wizard now remembers the previously used deployment URL
- [#1019](https://github.com/convertigo/convertigo/issues/1019) [Engine] Fixed, XSRF checks on admin services no longer create sessions during Helm readiness and liveness probes
- [#1021](https://github.com/convertigo/convertigo/issues/1021) [Studio] Fixed, Studio now restarts correctly after workspace switch and binds again to the expected port (18080)
- [#1024](https://github.com/convertigo/convertigo/issues/1024) [Studio] Fixed, drag & drop from local variables in the NGX Source Picker is now correctly accepted
- [#1025](https://github.com/convertigo/convertigo/issues/1025) [Admin] Fixed, the FullSync proxy no longer corrupts Fauxton attachment PUT payloads when using non-multipart requests
- [#1027](https://github.com/convertigo/convertigo/issues/1027) [NGX] Fixed, shared component icons in the Palette are no longer hidden when the component name is long
- [#1028](https://github.com/convertigo/convertigo/issues/1028) [NGX] Fixed, exposed shared actions in the Palette now correctly load project custom icons

---

## 8.3.13

#### Bug Fixes:

- [#1073](https://github.com/convertigo/convertigo/issues/1073) [FullSync] Fixed, FullSync no longer forwards authentication headers to CouchDB
- [#1086](https://github.com/convertigo/convertigo/issues/1086) [FullSync] Fixed, FullSync now preserves replication client compatibility while keeping CouchDB server endpoints protected

---

## 8.3.12

#### Bug Fixes:

- [#1030](https://github.com/convertigo/convertigo/issues/1030) [NGX] Fixed, external shared component sources are no longer copied into local projects that do not actually use them
- [#1031](https://github.com/convertigo/convertigo/issues/1031) [NGX] Fixed, application source code generation now cleans orphan module files to prevent stale modules from being kept between builds

---

## 8.3.11

#### Improvements:

- [#998](https://github.com/convertigo/convertigo/issues/998) [Engine] The usage monitor log now includes the current session count for better runtime visibility
- [#1006](https://github.com/convertigo/convertigo/issues/1006) [Studio] Naming a component now correctly initializes its main property value for all affected Convertigo components

#### Bug Fixes:

- [#898](https://github.com/convertigo/convertigo/issues/898) [Security] Fixed, expression injection vectors have been removed and inputs are now properly sanitized
- [#993](https://github.com/convertigo/convertigo/issues/993) [Security] Fixed, the “Add Symbol” feature is now protected against XSS attacks
- [#994](https://github.com/convertigo/convertigo/issues/994) [Studio] Fixed, adding an HTTP Connector via drag-and-drop from the Palette no longer triggers an unexpected popup message
- [#995](https://github.com/convertigo/convertigo/issues/995) [Studio] Fixed, clearing the Palette search field on macOS now works with a single click
- [#1000](https://github.com/convertigo/convertigo/issues/1000) [Engine] Fixed, deprecated Xalan-XSLTC usage has been removed to prevent warnings and future incompatibilities
- [#1001](https://github.com/convertigo/convertigo/issues/1001) [Engine] Fixed, the HttpConnector now works correctly again when used with XML templates (regression resolved)
- [#1003](https://github.com/convertigo/convertigo/issues/1003) [Studio] Fixed, renaming an empty Sequence_JS step no longer inserts the step name on the first line of code
- [#1004](https://github.com/convertigo/convertigo/issues/1004) [Documentation] Fixed, the documentation for the “SharedAction Variable” Palette component has been corrected
- [#1007](https://github.com/convertigo/convertigo/issues/1007) [NGX] Fixed, the `ion-range` component now correctly accepts a `pinFormatter` function

---

## 8.3.10

#### Improvements:

- [#986](https://github.com/convertigo/convertigo/issues/986) [NGX] A usage hint has been added to the Select container (back-ported to all templates)
- [#987](https://github.com/convertigo/convertigo/issues/987) [Studio] The CRUD SQLTransaction generator now also produces the corresponding SQLTransaction schema

#### Bug Fixes:

- [#984](https://github.com/convertigo/convertigo/issues/984) [Studio] Fixed, the CRUD SQLTransaction generator now properly quotes PostgreSQL column names, avoiding issues with reserved words and casing
- [#988](https://github.com/convertigo/convertigo/issues/988) [Engine] Fixed, the "Namespaces removed:" message now uses the standard truncation helper (even in DEBUG) to prevent oversized log entries
- [#989](https://github.com/convertigo/convertigo/issues/989) [Engine] Fixed, log message truncation is configurable via settings, allowing you to control maximum logged payload size
- [#990](https://github.com/convertigo/convertigo/issues/990) [Studio] Fixed, revealing nodes preserves the Project Explorer expansion state instead of collapsing the tree

---

## 8.3.9

#### Improvements:

- [#968](https://github.com/convertigo/convertigo/issues/968) [MobileBuilder] Logs now trace the full UI Action Stack (including nested actions) so you can follow UI execution step-by-step
- [#969](https://github.com/convertigo/convertigo/issues/969) [NGX] The NgxApp Split Pane `breakpoint` property now accepts TypeScript expressions/bindings (e.g. `[breakpoint]="isAdmin ? 'xl' : 'md'"`)

#### Bug Fixes:

- [#966](https://github.com/convertigo/convertigo/issues/966) [NoCode DB] Fixed, filters built from filter groups now generate the correct `filter` content in the sequenceJS step, producing proper queries
- [#967](https://github.com/convertigo/convertigo/issues/967) [LDAPStep] Fixed, LDAP searches now work even when the LDAP URL includes an explicit port; the port in the URL no longer breaks the search
- [#970](https://github.com/convertigo/convertigo/issues/970) [Studio] Fixed, the Reference view **Used by** section now lists all usages of a component instead of missing some entries
- [#971](https://github.com/convertigo/convertigo/issues/971) [SSL] Fixed, client certificate aliases can now be retrieved from USB tokens, restoring mutual-TLS selection
- [#974](https://github.com/convertigo/convertigo/issues/974) [CI] Fixed, `generateMobileBuilder` no longer throws an NPE when the project has no Mobile App; the task now exits gracefully

---

## 8.3.8

#### Improvements:

- [#963](https://github.com/convertigo/convertigo/issues/963) [Studio] The SQL Connector editor now assists in creating CRUD SQL Transactions and Sequences (compatible with AgGrid_CRUD from lib_ExtendedComponents_ui_ngx)
- [#965](https://github.com/convertigo/convertigo/issues/965) [Studio] The Reference View now handles NGX objects and references (shared actions/components, Call_Sequence, FullSync, etc.)

#### Bug Fixes:

- [#960](https://github.com/convertigo/convertigo/issues/960) [Studio] Fixed, dragging items from the Project tree on macOS no longer raises exceptions
- [#961](https://github.com/convertigo/convertigo/issues/961) [Studio] Fixed, renaming a Sequence with a case-only change now correctly updates the file name on Windows
- [#962](https://github.com/convertigo/convertigo/issues/962) [Studio] Fixed, deployment now succeeds even when the target HTTPS server uses an untrusted certificate

---

## 8.3.7

#### Improvements:

- [#957](https://github.com/convertigo/convertigo/issues/957) [Studio] Mobile preview screencast is no longer shown for the Frontend debug

#### Bug Fixes:

- [#955](https://github.com/convertigo/convertigo/issues/955) [FullSync] Fixed, GetAttachment transaction now correctly downloads application/json content-type files as expected
- [#956](https://github.com/convertigo/convertigo/issues/956) [Studio] Fixed, NGX Frontend debug now displays devtool debugger content instead of a blank content
- [#958](https://github.com/convertigo/convertigo/issues/958) [Studio] Fixed, Palette is now correctly populated even if the Studio starts with the registration wizard

---

## 8.3.6

#### Improvements:

- [#949](https://github.com/convertigo/convertigo/issues/949) [Studio] A new Administration View now embeds the Administration console directly inside Studio, so it no longer opens in an external browser

#### Bug Fixes:

- [#688](https://github.com/convertigo/convertigo/issues/688) [Studio] Fixed, you can now select the target server on small screens—the advertising banner no longer blocks the list
- [#946](https://github.com/convertigo/convertigo/issues/946) [HTTP Connector] Fixed, multipart file names are now correctly encoded in the `Content-Disposition` header
- [#947](https://github.com/convertigo/convertigo/issues/947) [Engine] Fixed, parallel requestables initializing the same HTTP session no longer create ghost sessions, session handling is now thread-safe
- [#950](https://github.com/convertigo/convertigo/issues/950) [Admin] Fixed, the Administration UI now uses local fonts, eliminating slowdowns when the browser has no Internet access
- [#951](https://github.com/convertigo/convertigo/issues/951) [Admin] Fixed, the log viewer now refresh correctly in Microsoft Edge
- [#953](https://github.com/convertigo/convertigo/issues/953) [Admin] Fixed, the Symbols page no longer throws an error when a project fails to load (for example, if it was created with a newer Convertigo version)
- [#954](https://github.com/convertigo/convertigo/issues/954) [NGX] Fixed, using a ‘$’ sign in Smart type “TS” properties and class code no longer breaks the code generator


## 8.3.6

#### Improvements:

- [#949](https://github.com/convertigo/convertigo/issues/949) [Studio] Add an AdminView with integrated admin instead of opening in the external browser

#### Bug Fixes:

- [#688](https://github.com/convertigo/convertigo/issues/688) Deploy: advertisin prevents to select the server in the list on small screens
- [#946](https://github.com/convertigo/convertigo/issues/946) [HTTP Connector] Multipart filename not well encoded in Content-Disposition
- [#947](https://github.com/convertigo/convertigo/issues/947) [Engine] Ghost session can occur if parallel requestables initialize the same HTTP session
- [#950](https://github.com/convertigo/convertigo/issues/950) [Admin] Reference external fonts can slowdown administration loading if browser hasn't Internet access
- [#951](https://github.com/convertigo/convertigo/issues/951) [Admin] Log viewer can fail on Edge
- [#953](https://github.com/convertigo/convertigo/issues/953) [Admin] NPE error on Symbols page if a project cannot load (caused by a superior version for example)

---

## 8.3.5

#### Improvements:

- [#939](https://github.com/convertigo/convertigo/issues/939) [Studio] SQL Transaction queries now open directly in the editor when you double-click the transaction in the treeview

#### Bug Fixes:

- [#859](https://github.com/convertigo/convertigo/issues/859) [NGX] Fixed, binding a Form control value to a Call_Sequence variable now preserves safe operators and generates correct code
- [#933](https://github.com/convertigo/convertigo/issues/933) [Studio] Fixed, exporting a project as a `.car` on macOS now proposes the correct file name (single `.car` extension)
- [#936](https://github.com/convertigo/convertigo/issues/936) [Studio] Fixed, saving code in the MobileBuilder editor now regenerates the code when the parent tree object has changed
- [#937](https://github.com/convertigo/convertigo/issues/937) [Studio] Fixed, drag-and-drop from the Source picker onto beans with multiple JsonField properties works again (regression introduced in 8.3.4)
- [#938](https://github.com/convertigo/convertigo/issues/938) [FullSync] Fixed, fail-safe startup now renews the `fsclient` after a port change, restoring PouchDB connectivity
- [#940](https://github.com/convertigo/convertigo/issues/940) [Admin] Fixed, column sorting is now preserved after data refresh
- [#942](https://github.com/convertigo/convertigo/issues/942) [Studio] Fixed, closing the “Manage Modules” window with the X button no longer triggers an unnecessary rebuild
- [#943](https://github.com/convertigo/convertigo/issues/943) [Studio] Fixed, focusing a design document from search results no longer breaks the treeview

---

## 8.3.4

#### Improvements:

- [#924](https://github.com/convertigo/convertigo/issues/924) [Studio] The Convertigo object search is now integrated with the Eclipse search wizard and view
- [#926](https://github.com/convertigo/convertigo/issues/926) [HTTP Connector] The "no Pool" mode now automatically adds a "Connection: close" header
- [#929](https://github.com/convertigo/convertigo/issues/929) [Studio] Memory usage has been optimized for better performance
- [#931](https://github.com/convertigo/convertigo/issues/931) [Studio] The NGXComponent Source picker now sorts Local and Global variables by name

#### Bug Fixes:

- [#921](https://github.com/convertigo/convertigo/issues/921) [Studio] Fixed, adding a Mobile Application to a Convertigo project no longer triggers errors
- [#922](https://github.com/convertigo/convertigo/issues/922) [Studio] Fixed, Page Hints are now applied when adding a new Page via the Contextual Menu
- [#925](https://github.com/convertigo/convertigo/issues/925) [Admin] Fixed, the Logs page now displays correctly after refreshing the page
- [#928](https://github.com/convertigo/convertigo/issues/928) Fixed, copying elements in the Treeview no longer triggers an application rebuild
- [#930](https://github.com/convertigo/convertigo/issues/930) [Engine] Fixed, the server no longer performs excessive GIT fetch/reset operations on startup
- [#932](https://github.com/convertigo/convertigo/issues/932) Fixed, Convertigo now returns a proper error structure when a file variable exceeds the maximum permitted size

---

## 8.3.3

#### Improvements:

- [#870](https://github.com/convertigo/convertigo/issues/870) [Studio] The Palette documentation pane has been restyled
- [#885](https://github.com/convertigo/convertigo/issues/885) [Studio] FlatLaf swing theme restored for the Rhino JS Backend debugger
- [#886](https://github.com/convertigo/convertigo/issues/886) [Studio] Multiple optimizations have been made to improve responsiveness
- [#888](https://github.com/convertigo/convertigo/issues/888) [Docker] Admin user/password set in `engine.properties` now take priority over environment variables
- [#895](https://github.com/convertigo/convertigo/issues/895) [Studio] NPE no longer occurs when building multiple schemas for a project
- [#901](https://github.com/convertigo/convertigo/issues/901) [Studio] Removed the warning message logs when opening the NoCode Databases view
- [#905](https://github.com/convertigo/convertigo/issues/905) [Studio] Stub from Baserow now generates symbols for tables' IDs
- [#912](https://github.com/convertigo/convertigo/issues/912) [Studio] Importing variables from a target sequence in an NGX Call_Sequence action component now also imports comments
- [#913](https://github.com/convertigo/convertigo/issues/913) [Studio] Stub from Baserow now generates JSON filters from views and supports composed filters

#### Bug Fixes:

- [#871](https://github.com/convertigo/convertigo/issues/871) [HTTP] Fixed, `__header_` variables now properly use `HttpName` to override the real header name
- [#874](https://github.com/convertigo/convertigo/issues/874) [Engine] Fixed, the requestable timeout is no longer doubled on fast machines
- [#875](https://github.com/convertigo/convertigo/issues/875) [SQL] Fixed, retrying a SQL query now respects the autocommit policy
- [#876](https://github.com/convertigo/convertigo/issues/876) [Docker] Fixed, `gosu` setup no longer adds critical CVEs
- [#887](https://github.com/convertigo/convertigo/issues/887) [Engine] Fixed, random deadlock on project migration no longer occurs
- [#889](https://github.com/convertigo/convertigo/issues/889) [Studio] Fixed, the default Dark theme is now automatically adapted for Light Windows environment
- [#890](https://github.com/convertigo/convertigo/issues/890) [Studio] Fixed, no more NPE for scheduled FS sequences when the Connector Editor Part is opened
- [#892](https://github.com/convertigo/convertigo/issues/892) [Baserow lib] Fixed, the filter generator now properly checks for variables that can be null
- [#896](https://github.com/convertigo/convertigo/issues/896) [Studio] Fixed, renaming a project containing “-” no longer leads to unexpected behavior
- [#897](https://github.com/convertigo/convertigo/issues/897) [Studio] Fixed, “Widget is disposed” error no longer occurs when executing sequences
- [#900](https://github.com/convertigo/convertigo/issues/900) [Studio] Fixed, renaming a project now updates the listen Directive Source name
- [#903](https://github.com/convertigo/convertigo/issues/903) [Studio] Fixed, the Baserow CRUD Delete sequence now correctly returns `success : false`
- [#904](https://github.com/convertigo/convertigo/issues/904) [Studio] Fixed, renaming a shared component’s variable no longer updates all inputs sharing the same substring in source mode
- [#906](https://github.com/convertigo/convertigo/issues/906) [Engine] Fixed, the Reference Manager now reports a 404 error for missing resources
- [#908](https://github.com/convertigo/convertigo/issues/908) [Studio] Fixed, a warning is now displayed if the project saving fails
- [#909](https://github.com/convertigo/convertigo/issues/909) [Studio] Fixed, in the NGX Source wizard, the schema is now correct in the Iterator Source for a Sequence using a Read CSV step
- [#916](https://github.com/convertigo/convertigo/issues/916) [Studio] Fixed, the "Convertigo Server Endpoint" wizard now manage starting Studio port

---

## 8.3.2

#### Improvements:

- [#860](https://github.com/convertigo/convertigo/issues/860) [NGX] Handle the Zoneless template
- [#861](https://github.com/convertigo/convertigo/issues/861) [Studio] Add a template for GitLab CI/CD

#### Bug Fixes:

- [#856](https://github.com/convertigo/convertigo/issues/856) [NGX] Fixed, Toast color property works properly
- [#858](https://github.com/convertigo/convertigo/issues/858) [Admin] Fixed, allow to kill sessions with roles
- [#862](https://github.com/convertigo/convertigo/issues/862) [CI] Fixed, "include" parameters handled for the "car" task
- [#864](https://github.com/convertigo/convertigo/issues/864) [CI] Fixed, Gradle can now build projects with ngx tpl < 8.3
- [#865](https://github.com/convertigo/convertigo/issues/865) [Engine] Fixed, restored handling of requests with __nolog
- [#869](https://github.com/convertigo/convertigo/issues/869) [NGX] Fixed, mobile picker can now be used with array data

---

## 8.3.1

#### Improvements:

- [#841](https://github.com/convertigo/convertigo/issues/841) [NGX] Can now use safe operators when generating binding sources on Array

#### Bug Fixes:

- [#840](https://github.com/convertigo/convertigo/issues/840) [Studio] Fixed, The Baserow View now generates stub schema of "lookup" type as an array
- [#844](https://github.com/convertigo/convertigo/issues/844) [NGX] Fixed, Shared components files are now copied to main project when using multiple nested shared components from another project
- [#845](https://github.com/convertigo/convertigo/issues/845) [Admin] Fixed, Prevent broken password properties if a property is set by JAVA_OPTS and changed in the Admin console 
- [#846](https://github.com/convertigo/convertigo/issues/846) [Studio] Fixed, Can now rename a project imported from Git
- [#848](https://github.com/convertigo/convertigo/issues/848) [NGX] Fixed, The "Include in auto menu" Page property now hide entry in AutoMenu
- [#849](https://github.com/convertigo/convertigo/issues/849) [Studio] Fixed, Tutorial now detects success steps
- [#853](https://github.com/convertigo/convertigo/issues/853) [Studio] Fixed, Renaming a project now update the Page property of ion-tab-button
- [#855](https://github.com/convertigo/convertigo/issues/855) [Studio] Fixed, node based subprocess can be terminated on a fresh Windows 11 (MB builder + PouchDB)

---

## 8.3.0

#### New Features:

- [#132](https://github.com/convertigo/convertigo/issues/132) [Studio] Add an 'Update Mobile Builder Templates' menu for Project Reference beans
- [#794](https://github.com/convertigo/convertigo/issues/794) [NGX] Include a HTML style editor inside the Mobile Builder editor
- [#796](https://github.com/convertigo/convertigo/issues/796) [Studio] Add a debugger interface for backend scripts (Sequences / Transactions)
- [#800](https://github.com/convertigo/convertigo/issues/800) [NGX] TPL 8.3.0 with Ionic 7
- [#814](https://github.com/convertigo/convertigo/issues/814) [Studio] Ship Studio with the Eclipse MarketPlace Plugin, ready for Copilot
- [#816](https://github.com/convertigo/convertigo/issues/816) [NGX] Add an Angular virtual scroll bean

#### Improvements:

- [#292](https://github.com/convertigo/convertigo/issues/292) Differentiate App/Page needed imports/modules/providers/packages
- [#749](https://github.com/convertigo/convertigo/issues/749) [Mobile] Application have icon name and color theme properties to change manifest.json
- [#750](https://github.com/convertigo/convertigo/issues/750) Update bases (Eclipse 2023-12 / Tomcat 9.0.89 / JVM 21.0.3 / Node ...)
- [#773](https://github.com/convertigo/convertigo/issues/773) [NGX] SearchBar should be bindable
- [#820](https://github.com/convertigo/convertigo/issues/820) [NGX] Source Picker for Sequence is a collapsable treeview
- [#829](https://github.com/convertigo/convertigo/issues/829) [Documentation] Generate the online documentation for NGX components
- [#830](https://github.com/convertigo/convertigo/issues/830) [Studio] Sort Palette categories by alphanumeric order
- [#831](https://github.com/convertigo/convertigo/issues/831) [Android] Choose for package APK or bundle AAB for Android release build
- [#835](https://github.com/convertigo/convertigo/issues/835) [HTTP Download Transaction] Property to get filename from the Content-Disposition header
- [#836](https://github.com/convertigo/convertigo/issues/836) [NGX] Added hints for Image and LazyImage components
- [#838](https://github.com/convertigo/convertigo/issues/838) [NGX] Added hints for PageComponent

#### Bug Fixes:

- [#808](https://github.com/convertigo/convertigo/issues/808) [Mobile] Fixed, template the endpoint in cordova config.xml
- [#813](https://github.com/convertigo/convertigo/issues/813) [NGX] Fixed, tooltips component can be used in ng-template
- [#815](https://github.com/convertigo/convertigo/issues/815) [NGX] Fixed, segment /:param will not fails if value is 0
- [#817](https://github.com/convertigo/convertigo/issues/817) [Studio] Fixed, DnD Sequence on a Form component keeps 'Control name' property
- [#818](https://github.com/convertigo/convertigo/issues/818) [NGX] Fixed, Ngx source picker gives available options when selecting iterator sources
- [#819](https://github.com/convertigo/convertigo/issues/819) [NGX] Fixed, copying and pasting keeps source picker binds
- [#821](https://github.com/convertigo/convertigo/issues/821) [Studio] Fixed, no more Invalid Thread Access when importing a project from GIT with <project>=<git url>
- [#822](https://github.com/convertigo/convertigo/issues/822) [NGX] Fixed, TreeviewComponent works anymore with Angular 16
- [#824](https://github.com/convertigo/convertigo/issues/824) [Studio] Fixed, generating Schema from connector data success even if documentation of imported REST Swagger contains illegal characters
- [#825](https://github.com/convertigo/convertigo/issues/825) [NGX] Fixed, UseShared class attribute and its Style content are added in the scss file
- [#826](https://github.com/convertigo/convertigo/issues/826) [Engine] Fixed, enable "SSL debug" now print SSL debug in stdout after a JVM reboot
- [#827](https://github.com/convertigo/convertigo/issues/827) [Engine] Fixed, variable __header_ log visibility now respected for the input document log (like other variables)
- [#828](https://github.com/convertigo/convertigo/issues/828) [NGX] Fixed, Agm core components are now deprecated since Angular 16
- [#832](https://github.com/convertigo/convertigo/issues/832) [Download HTTP Transaction] Fixed, Doesn't fail if no lastModified header is returned
- [#833](https://github.com/convertigo/convertigo/issues/833) [Palette] Fixed, SharedComponent with the same name in different projects are all visibles
- [#834](https://github.com/convertigo/convertigo/issues/834) [Studio] Fixed, Adding and use a sharedComponent appears in page even if the Mobile Builder tab is already opened
- [#837](https://github.com/convertigo/convertigo/issues/837) [Studio] Fixed, Baserow view stub generator now generates table_id in quotes
- [#839](https://github.com/convertigo/convertigo/issues/839) [NGX] Fixed, App sources are well updated when Cut/Paste or Dnd/Move between different pages

---

## 8.2.7

#### Improvements:

- [#803](https://github.com/convertigo/convertigo/issues/803) [Analytics] Upgrade Google Analytics to G4
- [#804](https://github.com/convertigo/convertigo/issues/804) [Studio] Option to create sequences with call transaction when importing from Web Services
- [#806](https://github.com/convertigo/convertigo/issues/806) [Studio] Baserow stub wizard handle upload file via url for Create and Update

#### Bug Fixes:

- [#805](https://github.com/convertigo/convertigo/issues/805) [Engine] Fixed, allow blank key of JSON parsed by Convertigo
- [#810](https://github.com/convertigo/convertigo/issues/810) [Studio] Fixed, 'Export variables to main sequence' on a Call_transaction Step keeps the 'Is file upload' value on the variable
- [#812](https://github.com/convertigo/convertigo/issues/812) [OpenApi] Fixed, REST WS reference creation trough a YAML prevents NPE

---

## 8.2.6

#### Bug Fixes:

- [#793](https://github.com/convertigo/convertigo/issues/793) [FlashUpdate] Fixed, flashupdate from Android APK is ok
- [#798](https://github.com/convertigo/convertigo/issues/798) [NGX] Fixed, bypass Close actions error like 'overlay does not exist'
- [#799](https://github.com/convertigo/convertigo/issues/799) [Android] Fixed, auto Android SDK setup handles build-tools > 30 and prevents the 'DX not found' error

---

## 8.2.5

#### Improvements:

- [#787](https://github.com/convertigo/convertigo/issues/787) [Cache] Add MariaDB + PostgreSQL drivers for the Cache Database

#### Bug Fixes:

- [#788](https://github.com/convertigo/convertigo/issues/788) [CI] Fixed, Gradle 8 is supported for the Convertigo plugin
- [#789](https://github.com/convertigo/convertigo/issues/789) [NGX] Fixed, SCSS Isolation (removed duplicated declaration)
- [#790](https://github.com/convertigo/convertigo/issues/790) [Studio] Fixed, gradle installation works for Android local build
- [#792](https://github.com/convertigo/convertigo/issues/792) [MobileBuilder] Fixed, doesn't normalize NGX attribute value if the name is set on drop from the palette

---

## 8.2.4

#### Improvements:

- [#721](https://github.com/convertigo/convertigo/issues/721) [Studio] Ability to have multiple stubs for a single sequence
- [#775](https://github.com/convertigo/convertigo/issues/775) [TestPlatform] Introduction of new JSON and XML formatters, along with color-coded results
- [#785](https://github.com/convertigo/convertigo/issues/785) [Docker] The JDWP debug port is now optional

#### Bug Fixes:

- [#776](https://github.com/convertigo/convertigo/issues/776) [Admin] Fixed, no more random NullPointerExceptions on the connection page under heavy session load
- [#778](https://github.com/convertigo/convertigo/issues/778) [Step] Fixed , the __testcase variable can now be used in CallTransaction or CallSequence
- [#779](https://github.com/convertigo/convertigo/issues/779) [Studio] Fixed, right-clicking in the mobile viewer loader no longer disrupts the highlight component feature
- [#781](https://github.com/convertigo/convertigo/issues/781) [Server] Fixed, the Angular router can now handle paths with dots
- [#783](https://github.com/convertigo/convertigo/issues/783) [Step] Fixed, file-based steps' path properties will no longer accept a blank expression, avoiding runtime errors. Undefined values are now used instead
- [#784](https://github.com/convertigo/convertigo/issues/784) [Step] Fixed, the Rename File Step no longer deletes the file when the source and target are the same

---

## 8.2.3

#### Improvements:

- [#764](https://github.com/convertigo/convertigo/issues/764) [Engine] Allow Docker image to output Convertigo logs into stdout
- [#767](https://github.com/convertigo/convertigo/issues/767) [MobileBuilder] Apple Silicon downloads x64 NodeJS if arm64 doesn't exist
- [#769](https://github.com/convertigo/convertigo/issues/769) [Engine] Update to the latest jGit
- [#770](https://github.com/convertigo/convertigo/issues/770) [Admin] See symbols with default value in the symbols' page

#### Bug Fixes:

- [#765](https://github.com/convertigo/convertigo/issues/765) [Admin] Fixed, import symbols with no change in priority server will not delete the global_symbols.properties file
- [#768](https://github.com/convertigo/convertigo/issues/768) [Studio] Fixed, removed the old animated gif during execution that can cause JVM crash on MacOS

---

## 8.2.2

#### Improvements:

- [#758](https://github.com/convertigo/convertigo/issues/758) [Studio] Add a Menu to set the UIText i18n property recursively
- [#761](https://github.com/convertigo/convertigo/issues/761) [Docker] Add arm/v7 and arm64/v8 images to Docker Hub

#### Bug Fixes:

- [#757](https://github.com/convertigo/convertigo/issues/757) [Engine] Fixed, format of engine.properties with default properties
- [#759](https://github.com/convertigo/convertigo/issues/759) [Mobile Builder] Fixed, select container popover options now displays in latest chrome version
- [#760](https://github.com/convertigo/convertigo/issues/760) [Studio] Fixed, updated files for 'CI > Update Gradle'

---

## 8.2.1

#### Improvements:

- [#751](https://github.com/convertigo/convertigo/issues/751) [Server] Upgrade dependencies to reduces CVE

#### Bug Fixes:

- [#752](https://github.com/convertigo/convertigo/issues/752) [Studio] Fixed, Source picker is now correct when using dynamic XPath syntax
- [#753](https://github.com/convertigo/convertigo/issues/753) [Studio] Fixed, prevents Browser initialization failure on MacOS
- [#754](https://github.com/convertigo/convertigo/issues/754) [FullSync] Fixed, cluster mode now detected for CouchDB 3.2
- [#755](https://github.com/convertigo/convertigo/issues/755) [Studio] Fixed, prevents errors in the console view at first Studio launch

---

## 8.2.0

#### New Features:

- [#681](https://github.com/convertigo/convertigo/issues/681) [Studio] New Palette View for all Convertigo objects
- [#685](https://github.com/convertigo/convertigo/issues/685) [Studio] New Pickers View changing on object selection
- [#698](https://github.com/convertigo/convertigo/issues/698) [Studio] Set the object name on drop from palette
- [#700](https://github.com/convertigo/convertigo/issues/700) [Studio] Synchronize some objects Name property with an other property value
- [#704](https://github.com/convertigo/convertigo/issues/704) [Studio] Release a MacOS Apple Silicon (ARM64) build
- [#711](https://github.com/convertigo/convertigo/issues/711) [Studio] New Interactive Tutorial View
- [#719](https://github.com/convertigo/convertigo/issues/719) [Studio] New NoCode BaseRow Databases View
- [#725](https://github.com/convertigo/convertigo/issues/725) [Mobile Builder] New QRCode toolbar icon to easily open the viewer with a phone with live update
- [#731](https://github.com/convertigo/convertigo/issues/731) [NGX] Add an 'event' entry in picker for Action sources
- [#738](https://github.com/convertigo/convertigo/issues/738) [NGX] Add a navParams picker
- [#741](https://github.com/convertigo/convertigo/issues/741) [Sequence] Step with source (XPath) can use JS expression inside predicate

#### Improvements:

- [#694](https://github.com/convertigo/convertigo/issues/694) [Studio] Use Eclipse base 2022-12
- [#695](https://github.com/convertigo/convertigo/issues/695) [Billing] Insert 'sessionStart' and 'sessionStop' entries
- [#697](https://github.com/convertigo/convertigo/issues/697) [Admin] Fast project edit loading
- [#701](https://github.com/convertigo/convertigo/issues/701) [Write CSV Step] Use originalKeyName attribute to write line titles of CSV file
- [#702](https://github.com/convertigo/convertigo/issues/702) [Studio] New project wizard explicitly propose to create Web / Desktop & Mobile projects
- [#703](https://github.com/convertigo/convertigo/issues/703) [Docker] Allow to start the container with a non-root user
- [#706](https://github.com/convertigo/convertigo/issues/706) [Studio] The modal "Find an Object" have a full width substring field
- [#708](https://github.com/convertigo/convertigo/issues/708) [Studio] Dialog box to warn and ask the application building before deploying a project
- [#714](https://github.com/convertigo/convertigo/issues/714) [NGX] Hint for the Reorder group component
- [#715](https://github.com/convertigo/convertigo/issues/715) [NGX] Add 'color' property for the Icon component
- [#724](https://github.com/convertigo/convertigo/issues/724) [NGX] Improve handling of enable/disable and application sources generation when whole pages are disabled
- [#726](https://github.com/convertigo/convertigo/issues/726) [Studio] Add screenshots in the 'readme.md' generated file to explain how to import the project
- [#728](https://github.com/convertigo/convertigo/issues/728) [Studio] Review the Deployment wizard window size
- [#729](https://github.com/convertigo/convertigo/issues/729) [Studio] NgxComponent Source Picker show which icon is selected
- [#735](https://github.com/convertigo/convertigo/issues/735) [Studio] Add 'enableOnOffLabels' property to the NXG Toggle component
- [#736](https://github.com/convertigo/convertigo/issues/736) [NGX] Hint 'IfAction' for the AlertAction
- [#737](https://github.com/convertigo/convertigo/issues/737) [NGX] Hint for the FabContainer
- [#739](https://github.com/convertigo/convertigo/issues/739) [NGX] Handle ion-input type file
- [#744](https://github.com/convertigo/convertigo/issues/744) [Server] Custom HTTP 404 page
- [#745](https://github.com/convertigo/convertigo/issues/745) [Studio] Some project treeview optimizations

#### Bug Fixes:

- [#634](https://github.com/convertigo/convertigo/issues/634) [Studio] Fixed, can now D&D a Component having the same name as SharedComponent
- [#638](https://github.com/convertigo/convertigo/issues/638) [HTTP] Fixed, POST request with followRedirect set to true on transaction now redirects using GET
- [#667](https://github.com/convertigo/convertigo/issues/667) [NGX] Fixed, builders now don't release while project is being loaded
- [#680](https://github.com/convertigo/convertigo/issues/680) [NGX] Fixed, Cordova plugin dependencies now correctly installed
- [#682](https://github.com/convertigo/convertigo/issues/682) [Studio] Fixed, closing a Sequence or a Connector editor now don't close all editors of the project
- [#683](https://github.com/convertigo/convertigo/issues/683) [Studio] Fixed, we can now source on step ReadCSV if the property "Title line" is set to true
- [#684](https://github.com/convertigo/convertigo/issues/684) [HTTP] Fixed, JSON_HTTP_transaction's Content-Type dynamic property now overrides default HTTP headers defined in properties table
- [#686](https://github.com/convertigo/convertigo/issues/686) [SQL Connector] Fixed, now can parse JSON of NULL integers
- [#687](https://github.com/convertigo/convertigo/issues/687) [NGX] Fixed, shared components are now "synchronized" properly with the project
- [#691](https://github.com/convertigo/convertigo/issues/691) [NGX] Fixed, Angular.json's assets properties are now generated for serve (HMR) configuration
- [#692](https://github.com/convertigo/convertigo/issues/692) [Studio] Fixed, adds blue background for JS properties of some steps like the SMTP step
- [#696](https://github.com/convertigo/convertigo/issues/696) [SQL] Fixed, now generates correct JSON types for stored procedure responses
- [#705](https://github.com/convertigo/convertigo/issues/705) [Studio] Fixed, creating a symbol from a sequence variable using text editor works
- [#707](https://github.com/convertigo/convertigo/issues/707) [NGX] Fixed, a textInput cannot have a property [ngModel]="''" generated when it's property binding is set to "not set"
- [#709](https://github.com/convertigo/convertigo/issues/709) [Studio] Fixed, renaming a variable now doesn't spread to more variables than it's supposed to
- [#712](https://github.com/convertigo/convertigo/issues/712) [NGX] Fixed, Chart Component: Title chart now in default chart options
- [#717](https://github.com/convertigo/convertigo/issues/717) [Studio] Fixed, mobile builder highlight selection works on hi-DPI screen
- [#718](https://github.com/convertigo/convertigo/issues/718) [Studio] Fixed, property "root Path" fixed on some REST WS import
- [#722](https://github.com/convertigo/convertigo/issues/722) [Studio] Fixed, SQL project Wizard now correctly set Database URL property
- [#730](https://github.com/convertigo/convertigo/issues/730) [FullSync] Fixed, source picker now handles correctly key values with space(s)
- [#740](https://github.com/convertigo/convertigo/issues/740) [NGX] Fixed, disabling a FormatLayout component is effective
- [#742](https://github.com/convertigo/convertigo/issues/742) [NGX] Fixed, can now access scope variables from a customAction
- [#743](https://github.com/convertigo/convertigo/issues/743) [NGX] Fixed, repaired the "create a shared component from the selected object" action
- [#746](https://github.com/convertigo/convertigo/issues/746) [Studio] Fixed, recording XSD Schema from response handles duplicated type name
- [#747](https://github.com/convertigo/convertigo/issues/747) [NGX] Fixed, now correctly use the spinner property of Showloading

---

## 8.1.0

#### New Features:

- [#553](https://github.com/convertigo/convertigo/issues/553) [Ngx Builder] Display in Ngx palette shared components/actions provided by projects
- [#610](https://github.com/convertigo/convertigo/issues/610) [Studio] Automatic generation of project MD files
- [#622](https://github.com/convertigo/convertigo/issues/622) [Ngx Builder] New Font and FontStyle component
- [#629](https://github.com/convertigo/convertigo/issues/629) [Ngx Builder] Added an Assets section in Ngx Source picker
- [#630](https://github.com/convertigo/convertigo/issues/630) [Steps] Added in "Change to" feature : From XML Elements to JSON Field and vice-versa
- [#644](https://github.com/convertigo/convertigo/issues/644) [Docker] Easy configuration to enable HTTPS
- [#660](https://github.com/convertigo/convertigo/issues/660) [Ngx Builder] New icon picker with preview for all "Icon" properties

#### Improvements:

- [#493](https://github.com/convertigo/convertigo/issues/493) [Studio] Setup automatic GitRepo creation and Initial Commit on project creation
- [#620](https://github.com/convertigo/convertigo/issues/620) [Studio] Manage conflicts of components with the same name from different libraries and used in the same project
- [#621](https://github.com/convertigo/convertigo/issues/621) [Steps] ReadCSV step: Add some improvements to Step
- [#624](https://github.com/convertigo/convertigo/issues/624) [Studio] Update Eclipse, Tomcat, Browser, Java to latest
- [#628](https://github.com/convertigo/convertigo/issues/628) [Studio] Object selection in Convertigo Project View now reveals corresponding file in Project Explorer View
- [#639](https://github.com/convertigo/convertigo/issues/639) Added multiline support for requestable variable default value (single and multi valued)
- [#640](https://github.com/convertigo/convertigo/issues/640) [Studio] Update the default GitHub Actions file with build cache configuration to speed up builds
- [#643](https://github.com/convertigo/convertigo/issues/643) [Admin] Add server time + timezone in admin console
- [#646](https://github.com/convertigo/convertigo/issues/646) [Mobile] Handle hard reload of PWA
- [#649](https://github.com/convertigo/convertigo/issues/649) [Ngx Builder] Upgrade NGX TPL for the 8.1.0 release (Angular 14.2.3, Ionic 6.2.8)
- [#664](https://github.com/convertigo/convertigo/issues/664) [Admin] Toggle "Go to end" to stop log fetch before the end
- [#669](https://github.com/convertigo/convertigo/issues/669) [Studio] Auto-expand DOM tree for items having only one child
- [#679](https://github.com/convertigo/convertigo/issues/679) [Studio] Remove unwanted Help buttons in new object wizards

#### Bug Fixes:

- [#568](https://github.com/convertigo/convertigo/issues/568) [Ngx Builder] Fixed, shared Components handle correctly page events and subscribe handlers
- [#587](https://github.com/convertigo/convertigo/issues/587) [Ngx Builder] Fixed, when starting a project that contains errors, it is displayed into mobile builder view 
- [#626](https://github.com/convertigo/convertigo/issues/626) [Fullsync] Fixed, GetDocument transaction in JSON output now contains all attachments
- [#627](https://github.com/convertigo/convertigo/issues/627) [FS/CouhDB Connector] Fixed, PutDocumentAttachment on PouchDB handles space with + for docid
- [#633](https://github.com/convertigo/convertigo/issues/633) Fixed, the generation of the transaction schema from the xml fix the occurrences of nodes
- [#636](https://github.com/convertigo/convertigo/issues/636) [FullSync] Fixed, PouchDB mode filter ACL for _changes
- [#637](https://github.com/convertigo/convertigo/issues/637) [NGX] Fixed, changing Chart type now have effect
- [#641](https://github.com/convertigo/convertigo/issues/641) [SQL] Fixed, now add error element in case of failure
- [#642](https://github.com/convertigo/convertigo/issues/642) [NGX] Fixed, NavParams are now updated after a root/push/navigate page
- [#645](https://github.com/convertigo/convertigo/issues/645) [Studio] Fixed, importing .car from same workspace and already present doesn't pop error
- [#650](https://github.com/convertigo/convertigo/issues/650) [NGX] Fixed, added slot=start attribute in menuAutoItems
- [#651](https://github.com/convertigo/convertigo/issues/651) Fixed, Process exec don't lock the Thread
- [#656](https://github.com/convertigo/convertigo/issues/656) Fixed, project schema cache is now cleared on successful project delete / import / deploy / reload
- [#657](https://github.com/convertigo/convertigo/issues/657) [NGX Builder] Fixed, UIComponent reorder now don't fail anymore
- [#658](https://github.com/convertigo/convertigo/issues/658) Fixed, importing Swagger OAS3 API now creates Transactions with the 'Include data type in XML response node' to True
- [#661](https://github.com/convertigo/convertigo/issues/661) [Rest Web Service Reference] Fixed, added labels for URL authentication account wizard
- [#662](https://github.com/convertigo/convertigo/issues/662) [FullSync] Fixed, PouchDB now can start if another Studio is already open
- [#666](https://github.com/convertigo/convertigo/issues/666) Fixed, client-side errors don't contain sensitive information
- [#668](https://github.com/convertigo/convertigo/issues/668) [SequenceStep] Fixed, Source Picker of a SequenceStep don't show "output false" elements
- [#670](https://github.com/convertigo/convertigo/issues/670) [Admin] Fixed, speed up logviewer init
- [#671](https://github.com/convertigo/convertigo/issues/671) [Studio] Fixed, Engine Preferences: speed up mouse wheel scroll and fix the scroll height
- [#672](https://github.com/convertigo/convertigo/issues/672) [Node] Fixed, use the right node bin folder for MacOS and Linux
- [#674](https://github.com/convertigo/convertigo/issues/674) [Studio] Fixed, hightlight elements supported for recursive shared components
- [#675](https://github.com/convertigo/convertigo/issues/675) [Studio] Fixed, project creation invite to perform the registration wizard
- [#676](https://github.com/convertigo/convertigo/issues/676) [Step] Fixed, JsonSource handles a single string element
- [#678](https://github.com/convertigo/convertigo/issues/678) [Mac] Fixed, drag-n-drop from the NGX Palette to the Builder

---

## 8.0.2

#### Bug Fixes:

- [#632](https://github.com/convertigo/convertigo/issues/632) [UrlMapper] Fixed, JSON requests no more abnormally too long
- [#635](https://github.com/convertigo/convertigo/issues/635) [FullSync] Fixed, replication re-use the ACL pre-filter for CouchDB server

---

## 8.0.1

#### Improvements:

- [#612](https://github.com/convertigo/convertigo/issues/612) [Studio] Better on boarding process
- [#616](https://github.com/convertigo/convertigo/issues/616) [Studio] Icons on blank project first Studio start 
- [#618](https://github.com/convertigo/convertigo/issues/618) [Studio] Add a Run project button

#### Bug Fixes:

- [#611](https://github.com/convertigo/convertigo/issues/611) [NGX] Fixed, when using a segment into a single page application routes are now generated correctly 
- [#614](https://github.com/convertigo/convertigo/issues/614) [Studio] Fixed, no more error on MacOS when try to deploy or export an unbuild project
- [#619](https://github.com/convertigo/convertigo/issues/619) [HttpConnector] Fixed, now handle __header_ HTTP variable value and remove prefix

---

## 8.0.0

#### New Features:

- [#143](https://github.com/convertigo/convertigo/issues/143) [Mobile Builder + NGX] New Switch Action component in Action Chains
- [#183](https://github.com/convertigo/convertigo/issues/183) [NGX] News Ionic 6 / Angular 13 based framework for Front end projects
- [#498](https://github.com/convertigo/convertigo/issues/498) [NGX] Builder now generates Standard Angular components for SharedComponents
- [#501](https://github.com/convertigo/convertigo/issues/501) [HttpConnector] Added a DownloadHttpTransaction
- [#520](https://github.com/convertigo/convertigo/issues/520) [Studio] auto configures PouchDB and uses it for FullSync projects
- [#526](https://github.com/convertigo/convertigo/issues/526) [Sequence] Added JSON Steps : Object, Array, Field
- [#527](https://github.com/convertigo/convertigo/issues/527) [Studio] Execute Sequence and Transaction with JSON output toggle button
- [#528](https://github.com/convertigo/convertigo/issues/528) [Sequence] Added a new JsonSourceStep to transform a source to a JS Object
- [#530](https://github.com/convertigo/convertigo/issues/530) [Sequence] Added a JSON to XML Step
- [#531](https://github.com/convertigo/convertigo/issues/531) [Studio] Added a 'Upgrade to Ngx Framework' wizard to Migrate old Ionic3 projects to NGX
- [#537](https://github.com/convertigo/convertigo/issues/537) [Sequence] Added a ReadJSON and a WriteJSON steps
- [#566](https://github.com/convertigo/convertigo/issues/566) [NGX] Create a 'Create shared Component' from existing components Wizard 
- [#567](https://github.com/convertigo/convertigo/issues/567) [CI] Update CLI CI/CD Build for NGX
- [#579](https://github.com/convertigo/convertigo/issues/579) [Studio] Enhanced Drag & Drop in treeview or in app viewer for better previews

#### Improvements:

- [#291](https://github.com/convertigo/convertigo/issues/291) [NGX] Improved event catch/finally feature for actions
- [#424](https://github.com/convertigo/convertigo/issues/424) [NGX] Use faster PNPM instead of NPM for Front End builder?s Package Manager
- [#506](https://github.com/convertigo/convertigo/issues/506) [Studio] Use Eclipse 2021-12 as base, JDK 17.0.2 and Tomcat 9.0.62
- [#510](https://github.com/convertigo/convertigo/issues/510) [Builder + NGX] Added an "Application Init" event
- [#515](https://github.com/convertigo/convertigo/issues/515) [SMTP Step] Added a property to customize the SSL version
- [#529](https://github.com/convertigo/convertigo/issues/529) [Studio] Hide lib_ projects from project with a toggle button in project view header.
- [#533](https://github.com/convertigo/convertigo/issues/533) [NGX] You can now use JSON.stringify()  in TS expressions
- [#535](https://github.com/convertigo/convertigo/issues/535) [Studio] New transactions are now by default Private
- [#539](https://github.com/convertigo/convertigo/issues/539) [Studio] Added an End point Wizard when building locally IPA or APK iOS/Android apps
- [#540](https://github.com/convertigo/convertigo/issues/540) [Studio] Deploying an Ngx Project now checks that a Valid build is present in DisplayObjects
- [#541](https://github.com/convertigo/convertigo/issues/541) [NGX] Set I18N translate to false by default for Ngx Text beans
- [#571](https://github.com/convertigo/convertigo/issues/571) [Studio] Enable 'Hint' components when dragging NGX Components from palette
- [#572](https://github.com/convertigo/convertigo/issues/572) [Sequence] Read file Steps (XML, JSON & CSV) now appends result without the 'step' element
- [#576](https://github.com/convertigo/convertigo/issues/576) [Admin] In admin console List of certificates are now displayed in alphabetical order
- [#577](https://github.com/convertigo/convertigo/issues/577) [NGX] Added new setLocal action in NGX palette
- [#578](https://github.com/convertigo/convertigo/issues/578) [NGX] We Allow now to embed custom Angular settings such as assets or styles when using a CustomAction
- [#588](https://github.com/convertigo/convertigo/issues/588) [Studio] Added New button to highlight grids for App Viewer
- [#590](https://github.com/convertigo/convertigo/issues/590) [NGX] Added new ngOnchanges event for shared components
- [#595](https://github.com/convertigo/convertigo/issues/595) [Studio] Now, warn the user when built application isn't up-to-date on Deploy/Export/Local build
- [#604](https://github.com/convertigo/convertigo/issues/604) [Studio] Take next available port if tomcat list port is already used
- [#605](https://github.com/convertigo/convertigo/issues/605) [Studio] DisplayObjects/mobile/assets changes are now reflected at run time in real time

#### Bug Fixes:

- [#415](https://github.com/convertigo/convertigo/issues/415) [Admin] Fixed, we cannot add anymore an expired key in the key manager
- [#480](https://github.com/convertigo/convertigo/issues/480) [HttpConnector] Fixed, prevents HTTP Transaction to "auto-retry" on failure
- [#554](https://github.com/convertigo/convertigo/issues/554) [Studio] Fixed, typo issues in New HTTP transaction wizard
- [#580](https://github.com/convertigo/convertigo/issues/580) [Engine] Fixed, execution of TestCase with default variable's value set to <null>
- [#593](https://github.com/convertigo/convertigo/issues/593) [Build] Fixed, cordova Android build fails to retrieve the JDK8
- [#594](https://github.com/convertigo/convertigo/issues/594) [Studio] Fixed, test connection of PostgreSQL connector displays wrong DB Type
- [#596](https://github.com/convertigo/convertigo/issues/596) [Studio] Fixed, importing REST WS reference does not set a default transaction preventing the option to Update schema from current connector data
- [#600](https://github.com/convertigo/convertigo/issues/600) [Studio] Fixed, objects name are now  fully displayed in Projects tree view
- [#609](https://github.com/convertigo/convertigo/issues/609) [Engine] Replicate push attachment failed from Android SDK

---

## 7.9.8

#### New Features:

- [#552](https://github.com/convertigo/convertigo/issues/552) [MobileBuilder] Create a 'Convert to shared Component' Wizard on MobileComponent right Click.
- [#557](https://github.com/convertigo/convertigo/issues/557) [Studio] Add the Eclipse UpdateSite support for Studio update

#### Improvements:

- [#551](https://github.com/convertigo/convertigo/issues/551) Update RhinoJS to 1.7.14

#### Bug Fixes:

- [#543](https://github.com/convertigo/convertigo/issues/543) Fixed, NodeJS process are now properly killed when user closes the mobile builder page on Windows 11
- [#545](https://github.com/convertigo/convertigo/issues/545) Fixed, no more error on dynamic variable in HTTP transaction sub path property
- [#546](https://github.com/convertigo/convertigo/issues/546) [MobileBuilder] Fixed, can now edit a fragment object
- [#547](https://github.com/convertigo/convertigo/issues/547) [Studio] Fixed, no more freeze at cross-referenced SharedAction modification
- [#548](https://github.com/convertigo/convertigo/issues/548) [MobileBuilder] Fixed, a project with its own mobile template doesn't create a ProjectReference on itself anymore
- [#549](https://github.com/convertigo/convertigo/issues/549) Fixed, external projects targeted by the mobile components of a project are now taken into account in its dependencies
- [#555](https://github.com/convertigo/convertigo/issues/555) Fixed, renaming a transaction now renames the xsd file associated
- [#556](https://github.com/convertigo/convertigo/issues/556) [CLI] Fixed, no more build failed with NPE if a project dependency doesn't load
- [#558](https://github.com/convertigo/convertigo/issues/558) [Studio] Fixed, disabled 'Index' sub menu in other connectors than CouchDB and FullSync

---

## 7.9.7

#### Improvements:

- [#534](https://github.com/convertigo/convertigo/issues/534) [Server] Add a new product zip file distribution for Windows Server (Convertigo + JDK + Tomcat)
- [#536](https://github.com/convertigo/convertigo/issues/536) Test Cases can use internal variables or parameters
- [#538](https://github.com/convertigo/convertigo/issues/538) Daily check for Activation keys about to expire and write Error in logs as warning

#### Bug Fixes:

- [#525](https://github.com/convertigo/convertigo/issues/525) Fixed, common jar files from <workspace>/libs/ are now in classpath
- [#532](https://github.com/convertigo/convertigo/issues/532) [MobileBuilder] Fixed, switching between pages holding tabs loads the first tab page

---

## 7.9.6

#### Improvements:

- [#519](https://github.com/convertigo/convertigo/issues/519) Workspace relatives paths can resolve sibling projects with ./projects/AnotherProject/

#### Bug Fixes:

- [#517](https://github.com/convertigo/convertigo/issues/517) Fixed, multipart 'text/plain' parts are read as UTF-8 by default
- [#518](https://github.com/convertigo/convertigo/issues/518) Fixed, prevents same named contexts to terminate concurrent execution
- [#522](https://github.com/convertigo/convertigo/issues/522) [Studio] Fixed, MobileBuilder progression message restored
- [#523](https://github.com/convertigo/convertigo/issues/523) [Studio] Fixed, Windows installer use a shorter install path prefix

---

## 7.9.5

#### Improvements:

- [#505](https://github.com/convertigo/convertigo/issues/505) [Studio] Speed up MobileBuilder page generation at SharedComponent modification
- [#508](https://github.com/convertigo/convertigo/issues/508) [MobileBuilder] Speed up project opening by checking translation availability from existing files
- [#513](https://github.com/convertigo/convertigo/issues/513) [Studio] Ship the JVM for MacOS and Linux too
- [#516](https://github.com/convertigo/convertigo/issues/516) [TestPlatform] Add a "Binary" mode next to "XML" and "Json"

#### Bug Fixes:

- [#503](https://github.com/convertigo/convertigo/issues/503) Fixed, proxy domains exceptions now configured for CouchDB/FullSync and NPM
- [#504](https://github.com/convertigo/convertigo/issues/504) [SiteClipper] Fixed, updated certificate using the Certificate Manager used without need to restart
- [#507](https://github.com/convertigo/convertigo/issues/507) Fixed, the evaluation of a SmartType property is isolated from parallel execution
- [#514](https://github.com/convertigo/convertigo/issues/514) Fixed, SMTP Step now force usage of TLSv1.2 to prevent the SSLHandshakeException

---

## 7.9.4

#### Improvements:

- [#491](https://github.com/convertigo/convertigo/issues/491) Update to latest versions of Java, Tomcat 9 and JxBrowser

#### Bug Fixes:

- [#494](https://github.com/convertigo/convertigo/issues/494) [Studio] Fixed, prevents random freeze at Studio startup while opening MobileBuilder projects
- [#495](https://github.com/convertigo/convertigo/issues/495) [FullSync] Fixed, no more update conflict for PostBulk with "update if change" property in case of multiple docs with the same _id
- [#496](https://github.com/convertigo/convertigo/issues/496) [Studio] Fixed, no more Editor conflict for SequenceJS with the same name inside a same project
- [#497](https://github.com/convertigo/convertigo/issues/497) [FullSync] Fixed, prevents the "function_clause error" for the ?Purge database? transaction
- [#499](https://github.com/convertigo/convertigo/issues/499) [Admin] Fixed, confirmation pop-up appears on top of the Log levels
- [#500](https://github.com/convertigo/convertigo/issues/500) Fixed, TestPlaform redirect works for project that ends with "projects"

---

## 7.9.3

#### Bug Fixes:

- [#478](https://github.com/convertigo/convertigo/issues/478) [Studio] Fixed, symbols usage in the JS Steps? Editor (not replaced by values)
- [#482](https://github.com/convertigo/convertigo/issues/482) [Admin] Fixed, no more NPE if deleting projects too quickly
- [#483](https://github.com/convertigo/convertigo/issues/483) [Studio] Fixed, no more "Unknown transaction" with HTTP calls on a reloaded project
- [#484](https://github.com/convertigo/convertigo/issues/484) [Studio] Fixed, Schema & Picker views are empty if a broken source exists in the project
- [#485](https://github.com/convertigo/convertigo/issues/485) [Admin] Fixed, licence links are ok in footer
- [#486](https://github.com/convertigo/convertigo/issues/486) Fixed, Form PDF Step now handles the originalKeyName attribute
- [#489](https://github.com/convertigo/convertigo/issues/489) [MobileBuilder] Fixed, events are correctly unsubscribed on page leave
- [#490](https://github.com/convertigo/convertigo/issues/490) [Studio] Fixed, new object wizards allow to set existing bean name but not to validate it

---

## 7.9.2

#### Bug Fixes:

- [#477](https://github.com/convertigo/convertigo/issues/477) [Studio] Fixed the syntax coloring of JS editors with the default Dark theme
- [#479](https://github.com/convertigo/convertigo/issues/479) [Admin] Fixed the deadlock in case of double import of a project with circular dependencies

#### Improvements:

- [#481](https://github.com/convertigo/convertigo/issues/158) [Studio] Use the latest Browser component

---

## 7.9.1

#### Bug Fixes:

- [#474](https://github.com/convertigo/convertigo/issues/474) Fixed, PWA manifest.json can be now customized at project level
- [#475](https://github.com/convertigo/convertigo/issues/475) [Admin] Fixed the CouchDB sidebar at the DB view (no more ajax error)
- [#476](https://github.com/convertigo/convertigo/issues/476) Can now clone git+ssh project reference (added the ssh library dependency)

---

## 7.9.0

#### New Features:

- [#90](https://github.com/convertigo/convertigo/issues/90) [MB] Add support of Actions in Mobile Picker
- [#93](https://github.com/convertigo/convertigo/issues/93) [MB] Mobile Picker Sources are now more user friendly
- [#113](https://github.com/convertigo/convertigo/issues/113) [MB] Add Support of Project References for MB projects
- [#162](https://github.com/convertigo/convertigo/issues/162) [MB] Add App event to listen result of auto login
- [#326](https://github.com/convertigo/convertigo/issues/326) [MB] Add a ion-card-title component for Ionic v3 Cards
- [#343](https://github.com/convertigo/convertigo/issues/343) [MB] Add support of Shared Components in Mobile Picker
- [#375](https://github.com/convertigo/convertigo/issues/375) [SQL] Retrieve the value of a clob data
- [#382](https://github.com/convertigo/convertigo/issues/382) [Gradle] Build native Android and IOS application locally using gradle
- [#388](https://github.com/convertigo/convertigo/issues/388) [REST API] Add a Full OAS3 API support
- [#392](https://github.com/convertigo/convertigo/issues/392) [MB] Use now standard Angular's service worker for PWA
- [#420](https://github.com/convertigo/convertigo/issues/420) Add an Autostart property to a sequence object
- [#422](https://github.com/convertigo/convertigo/issues/422) New SAML 2 SSO, ExtendedComponents, Geocoding, Vonage, GoogleSheets and Microsoft Excel libraries are available from the New Project wizard
- [#426](https://github.com/convertigo/convertigo/issues/426) [Docker] Images can use sudo and can be disabled at image launch
- [#427](https://github.com/convertigo/convertigo/issues/427) [Studio] Added a menu update gradle files + menu to enable github actions file
- [#428](https://github.com/convertigo/convertigo/issues/428) [Studio] Support http verb PATCH in yaml WS import wizard
- [#437](https://github.com/convertigo/convertigo/issues/437) [MB] Can now edit several Custom Actions at the same time, limit code lines
- [#455](https://github.com/convertigo/convertigo/issues/455) [FS] PostDocument and PostBulkDocument transactions now handles _use_merge policy

#### Improvements:

- [#158](https://github.com/convertigo/convertigo/issues/158) [Studio] Updated Browser component to the latest version (7.13)
- [#230](https://github.com/convertigo/convertigo/issues/230) [Studio] Upgrade to the latest Eclipse and use the Wild Web Developer plugin for JS/TS/YAML ...
- [#295](https://github.com/convertigo/convertigo/issues/295) [Docker] The default tomcat session timeout is now configurable for Docker images
- [#324](https://github.com/convertigo/convertigo/issues/324) [MB] Form components are now displayed by name in project's tree view
- [#359](https://github.com/convertigo/convertigo/issues/359) [MB] Improved documentation for Subscribe and Publish components concerning Event data property
- [#360](https://github.com/convertigo/convertigo/issues/360) [MB] SignaturePad Component : Add onBeginEvent and onEndEvent
- [#364](https://github.com/convertigo/convertigo/issues/364) Bump config.xml cordova-version to 10.0.0 to support latest Cordova Version
- [#368](https://github.com/convertigo/convertigo/issues/368) Get/PutDocumentAttachmentTransaction now have a base64 mode
- [#379](https://github.com/convertigo/convertigo/issues/379) [Studio] For the REST web service import wizard: Add Petstore OpenApi sample urls
- [#384](https://github.com/convertigo/convertigo/issues/384) [SQL] Use a short validation query for Oracle connection pools
- [#389](https://github.com/convertigo/convertigo/issues/389) [FS] FullSyncListener now calls the Sequences with _conflicts data information
- [#390](https://github.com/convertigo/convertigo/issues/390) [HTTP] New HttpTransaction configured to not use HTTP pool by default
- [#391](https://github.com/convertigo/convertigo/issues/391) [FS] New FullSync connector configured to deny anonymous replication
- [#404](https://github.com/convertigo/convertigo/issues/404) [MB] Add a data return property to the CloseModal Action
- [#405](https://github.com/convertigo/convertigo/issues/405) [Studio] Prevents Eclipse to refresh node_modules folders
- [#408](https://github.com/convertigo/convertigo/issues/408) [Admin] Import symbols default radio buttons to Merge + Priority import
- [#411](https://github.com/convertigo/convertigo/issues/411) [Studio] Replace the modal window "What's new" by a "Video starting" editor
- [#412](https://github.com/convertigo/convertigo/issues/412) Make the Swagger OAS3 console the default one
- [#413](https://github.com/convertigo/convertigo/issues/413) Projects' templates retrieved from their github repositories
- [#421](https://github.com/convertigo/convertigo/issues/421) [MB] Page actions now log the name of the page being handled
- [#423](https://github.com/convertigo/convertigo/issues/423) [MB] If, IfElse and CallSequence actions display their current settings in tree view
- [#430](https://github.com/convertigo/convertigo/issues/430) [MB] The Modal/Root/Push/Popover actions display their target page in tree view
- [#433](https://github.com/convertigo/convertigo/issues/433) [Server] Disable the auto GC preference by default and wait 10 min every each GC
- [#439](https://github.com/convertigo/convertigo/issues/439) [Gradle] Added a retry policy for the deploy task
- [#440](https://github.com/convertigo/convertigo/issues/440) Explicit error message when deploying a project not compatible with the server version
- [#441](https://github.com/convertigo/convertigo/issues/441) [Studio] Http Variable displays Http Name in the TreeView if different of the bean name
- [#442](https://github.com/convertigo/convertigo/issues/442) [Studio] Shrink the XML result of editor and add a button to get the full result
- [#447](https://github.com/convertigo/convertigo/issues/447) [Studio] Popup warning if a FullSync View is not compiling and accepted by CouchDB
- [#454](https://github.com/convertigo/convertigo/issues/454) [REST API] "version" added for the OAS2 YAML
- [#459](https://github.com/convertigo/convertigo/issues/459) [MB] Prevents blank lines generated in ts file for pages containing multiple component with identifier
- [#464](https://github.com/convertigo/convertigo/issues/464) Differ SAP initialization to allow real SAP driver installation
- [#466](https://github.com/convertigo/convertigo/issues/466) [HttpConnector] Add a Basic Preemptive authentication mode

#### Bug Fixes:

- [#271](https://github.com/convertigo/convertigo/issues/271) [MB] Source Picker now recognizes the 'type' attribute in XML Steps
- [#347](https://github.com/convertigo/convertigo/issues/347) [MB] Finally Handler are now executed only once
- [#358](https://github.com/convertigo/convertigo/issues/358) [MB] PublishEvent component, Event data property in TS mode is now empty by default
- [#362](https://github.com/convertigo/convertigo/issues/362) Server now restart properly after clicking "Restart engine" button in administration console
- [#365](https://github.com/convertigo/convertigo/issues/365) [MB] No more HTTP 404 on en.json and fr.json on fresh MB project
- [#367](https://github.com/convertigo/convertigo/issues/367) [FS] Fix replication for documents with a c8oGrp containing a dot
- [#369](https://github.com/convertigo/convertigo/issues/369) Connection string of a SQL connector does not override user/pwd properties
- [#370](https://github.com/convertigo/convertigo/issues/370) No more StackOverflow when generating DOM instance for recursive Schema
- [#374](https://github.com/convertigo/convertigo/issues/374) [SQL] No more unexpected exception using the DatabaseCacheManager with an SQL Server
- [#377](https://github.com/convertigo/convertigo/issues/377) [MB] Can now re-select the same element after a "remove highlight"
- [#378](https://github.com/convertigo/convertigo/issues/378) [REST API] Fix import a Swagger RestService through a http (not https)  url
- [#385](https://github.com/convertigo/convertigo/issues/385) [SQL] Connection pool is now reset when modifying connector properties
- [#386](https://github.com/convertigo/convertigo/issues/386) [Rest] Avoid max session exceeded in case new session initiated for authentication
- [#387](https://github.com/convertigo/convertigo/issues/387) [MB] Fixed Camera component on Chrome
- [#398](https://github.com/convertigo/convertigo/issues/398) Fixed SchemaManager stackoverflow when projects reference each others
- [#400](https://github.com/convertigo/convertigo/issues/400) Fixed FullSync listener not always triggered on a CouchDB cluster
- [#403](https://github.com/convertigo/convertigo/issues/403) [Studio] Fixed show in picker a Fullsync transaction for some special cases
- [#406](https://github.com/convertigo/convertigo/issues/406) [Studio] Fixed Convertigo project URL parser wizard can loose property
- [#409](https://github.com/convertigo/convertigo/issues/409) [Admin] Fixed logviewer endless loop
- [#410](https://github.com/convertigo/convertigo/issues/410) Prevent a project to be imported more than once if it has circular references
- [#414](https://github.com/convertigo/convertigo/issues/414) New session key now taken into account
- [#416](https://github.com/convertigo/convertigo/issues/416) Fixed event loop exception in EngineLogView because of widget disposed
- [#417](https://github.com/convertigo/convertigo/issues/417) Fixed IOException when EngineLogView is disposed
- [#429](https://github.com/convertigo/convertigo/issues/429) Copy/Paste of a Shared Component now updates sourced properties (SC mode)
- [#431](https://github.com/convertigo/convertigo/issues/431) [Studio] Prevent too long editor folder name (fails to write files on Windows)
- [#432](https://github.com/convertigo/convertigo/issues/432) Handle end of context(s) in Internal Requester
- [#434](https://github.com/convertigo/convertigo/issues/434) Can now CTRL+mouse drag of a Sequence in a PageEvent component
- [#435](https://github.com/convertigo/convertigo/issues/435) [MB] Fixed issue when setting Marker property of the Call_Sequence component in the Sequence Picker
- [#436](https://github.com/convertigo/convertigo/issues/436) Fixed projects are not displaying in project view when studio starts and there are no projects reopened automatically.
- [#438](https://github.com/convertigo/convertigo/issues/438) Fixed Null pointer exception when importing a swagger YAML with no summary
- [#443](https://github.com/convertigo/convertigo/issues/443) Fixed synchronization issues while using parallel steps in sequencer
- [#445](https://github.com/convertigo/convertigo/issues/445) [FS] Automatically clear contexts from FullSync listeners
- [#446](https://github.com/convertigo/convertigo/issues/446) Can build/serve old Ionic3 project based on custom or old tpl which does not specify nodeJsVersion
- [#448](https://github.com/convertigo/convertigo/issues/448) Prevents shadow context created when requesting a project that does not exist
- [#449](https://github.com/convertigo/convertigo/issues/449) [RESTWS] Avoid exception while importing YAML because of a null security scheme
- [#450](https://github.com/convertigo/convertigo/issues/450) Fixed error Pop-up at startup: "this.row" is null
- [#453](https://github.com/convertigo/convertigo/issues/453) JGit now use proxy settings
- [#457](https://github.com/convertigo/convertigo/issues/457) Fixed subscribe handler is not working in some cases
- [#463](https://github.com/convertigo/convertigo/issues/463) [Admin] Fixed saving a Variable default value using the Project Edit from the admin Console
- [#467](https://github.com/convertigo/convertigo/issues/467) Fixed PDF Step is not handling Base64 image properly 
- [#473](https://github.com/convertigo/convertigo/issues/473) [FlashUpdate] Ignore the res folder and config.xml for the source package

---

## 7.8.0

#### New Features:

- [#304](https://github.com/convertigo/convertigo/issues/304) Gradle can now generate and compile MobileBuilder applications
- [#335](https://github.com/convertigo/convertigo/issues/335) Add a JVM memory Graph to the Administration console Home page
- [#341](https://github.com/convertigo/convertigo/issues/341) Docker add a COOKIE_SAMESITE environment variable to set the policy
- [#350](https://github.com/convertigo/convertigo/issues/350) Added new Engine property "Automatically GC on low usage" to administration console

#### Improvements:

- [#300](https://github.com/convertigo/convertigo/issues/300) Attribute / jAttribute Steps now show value in tree view
- [#307](https://github.com/convertigo/convertigo/issues/307) Project compatibility version set to the highest used bean version
- [#314](https://github.com/convertigo/convertigo/issues/314) Studio: Documentation links now open in default external browser
- [#316](https://github.com/convertigo/convertigo/issues/316) Mobile Builder Calendar component now fires onChange event
- [#317](https://github.com/convertigo/convertigo/issues/317) Mobile Builder Toggle button component now have a 'color' property
- [#320](https://github.com/convertigo/convertigo/issues/320) Mobile Builder Badge component now has a 'item-end' value for the 'Item position' property
- [#322](https://github.com/convertigo/convertigo/issues/322) Add an "Auto Pull" property for Reference Project (git case)
- [#323](https://github.com/convertigo/convertigo/issues/323) Engine "Git Container" property defaults to workspace/git (instead of <user>/git)
- [#330](https://github.com/convertigo/convertigo/issues/330) Enforce administration console security
- [#342](https://github.com/convertigo/convertigo/issues/342) Studio: Speed up project load/save

#### Bug Fixes:

- [#296](https://github.com/convertigo/convertigo/issues/296) Fixed, new sessions that try to sync a non public database shouldn't be referenced in session count
- [#298](https://github.com/convertigo/convertigo/issues/298) Fixed, TreeViewComponent does not build anymore in production mode
- [#299](https://github.com/convertigo/convertigo/issues/299) Fixed, NullPointerException  while importing JSON WS reference
- [#310](https://github.com/convertigo/convertigo/issues/310) Fixed, a copy/paste of a customAction fails to copy complete customs action's code
- [#311](https://github.com/convertigo/convertigo/issues/311) Fixed, log files renamed by the log viewer aren't automatically removed
- [#312](https://github.com/convertigo/convertigo/issues/312) Fixed, wrong labels for Icon 'icon name' property
- [#313](https://github.com/convertigo/convertigo/issues/313) Fixed, HTTP 404 on documentation links for CallSequence Action and Fullsync Actions
- [#315](https://github.com/convertigo/convertigo/issues/315) Fixed, PageEvent of a shared component may not be generated in calling page
- [#321](https://github.com/convertigo/convertigo/issues/321) Fixed, Server: file path properties with .// can now resolve projects outside of the project folder
- [#325](https://github.com/convertigo/convertigo/issues/325) Fixed, Mobile Builder PageEvent of a shared component is correctly generated in calling page
- [#327](https://github.com/convertigo/convertigo/issues/327) Fixed, Mobile Builder Button component 'button form type' property is set to "false" in template
- [#328](https://github.com/convertigo/convertigo/issues/328) Fixed, Mobile Builder properties set with 'not set' value are correctly saved for all components
- [#331](https://github.com/convertigo/convertigo/issues/331) Fixed, no more NullPointerException when importing symbols file
- [#333](https://github.com/convertigo/convertigo/issues/333) Fixed, memory is well freed after a PostFind call (CouchDb/FullSync connector)
- [#334](https://github.com/convertigo/convertigo/issues/334) Fixed, Mobile Builder CallSequence component "Disable auto login" property is correctly saved
- [#337](https://github.com/convertigo/convertigo/issues/337) Fixed, Mobile builder Log component has twice the fatal level in "Level" property
- [#338](https://github.com/convertigo/convertigo/issues/338) Fixed, Studio speed up modifying shared objects' properties
- [#355](https://github.com/convertigo/convertigo/issues/355) Fixed, Mobile builder subscribe handler is properly removed 
- [#356](https://github.com/convertigo/convertigo/issues/356) Fixed, when DB prefix for FullSync is used, databases document count and size columns are now filled properly
- [#357](https://github.com/convertigo/convertigo/issues/357) Fixed, server "Convertigo Server local URL" property default to 28080 port

---

## 7.7.0

#### New Features:

- [#115](https://github.com/convertigo/convertigo/issues/115) Add an 'Export light' wizard for project
- [#117](https://github.com/convertigo/convertigo/issues/117) MobileBuilder, add Pause Action component
- [#147](https://github.com/convertigo/convertigo/issues/147) Add support of PageEvent & SubscribeHandler for SharedComponent
- [#166](https://github.com/convertigo/convertigo/issues/166) Global FullSync database name prefix
- [#168](https://github.com/convertigo/convertigo/issues/168) Add a 'Finally' handler in mobile builder
- [#169](https://github.com/convertigo/convertigo/issues/169) Mobile Builder, add the Ionic Lazy loading feature
- [#184](https://github.com/convertigo/convertigo/issues/184) Import and reference projects by a GIT url
- [#192](https://github.com/convertigo/convertigo/issues/192) Administration Console, integrate Fauxton (CouchDB console)
- [#269](https://github.com/convertigo/convertigo/issues/269) __body and Application/json header should automatically transmit JSON from Xpath Source
- [#290](https://github.com/convertigo/convertigo/issues/290) CouchDB Connector, add a PostFind transaction for Mango Query

#### Improvements:

- [#146](https://github.com/convertigo/convertigo/issues/146) Save shared actions and shared components in separate YAML files.
- [#153](https://github.com/convertigo/convertigo/issues/153) Use Eclipse 2019-06 as Studio base
- [#155](https://github.com/convertigo/convertigo/issues/155) Use Tomcat 9 for Studio and Docker
- [#162](https://github.com/convertigo/convertigo/issues/162) MobileBuilder, add an auto login event
- [#172](https://github.com/convertigo/convertigo/issues/172) MobileBuilder, automatically enable the Angular ProdMode when building in production mode
- [#181](https://github.com/convertigo/convertigo/issues/181) MobileBuilder, add the value 'mini' in the Button size property
- [#191](https://github.com/convertigo/convertigo/issues/191) MobileBuilder, add variables to SharedComponent
- [#201](https://github.com/convertigo/convertigo/issues/201) Set the PWA App title to the MobileApplication's  'Application Name' property 
- [#206](https://github.com/convertigo/convertigo/issues/206) CouchDB Connector, add query parameters for server Databases Transaction
- [#212](https://github.com/convertigo/convertigo/issues/212) Save DesignDocument multi-lines into the YAML project
- [#217](https://github.com/convertigo/convertigo/issues/217) MobileBuilder, add a new i18n property for text components
- [#245](https://github.com/convertigo/convertigo/issues/245) MobileBuilder, add a 'Disable auto login' property to the CallSequence Action
- [#247](https://github.com/convertigo/convertigo/issues/247) MobileBuilder, Signature component generates a PNG with transparent background
- [#248](https://github.com/convertigo/convertigo/issues/248) MobileBuilder, can use 'translate.instant()' in any pages
- [#262](https://github.com/convertigo/convertigo/issues/262) MobileBuilder, modified default debug log for CustomAction component
- [#266](https://github.com/convertigo/convertigo/issues/266) MobileBuilder, add new 'Changes detection strategy'  property for Page bean

#### Bug Fixes:

- [#224](https://github.com/convertigo/convertigo/issues/224) Fixed, error when opening lib_AmazonLEX project.
- [#225](https://github.com/convertigo/convertigo/issues/225) Fixed, bean Camera not working in web browser
- [#237](https://github.com/convertigo/convertigo/issues/237) Fixed, MobileBuilder, 'Post data' component posts extra data
- [#246](https://github.com/convertigo/convertigo/issues/246) Fixed, MobileBuilder, some issues with beans using latest TPL
- [#265](https://github.com/convertigo/convertigo/issues/265) Fixed, MobileBuilder, renaming a Page name breaks Application build

---

## 7.6.6

#### Improvements:

- [#189](https://github.com/convertigo/convertigo/issues/189) Possibility to add a new palette component/action by drag and dropping on its folder
- [#276](https://github.com/convertigo/convertigo/issues/276) Set Cookie 'HttpOnly' and 'Secure' (also via Docker setting)
- [#277](https://github.com/convertigo/convertigo/issues/277) Global symbols: Values with .secret suffix are stored ciphered and hidden
- [#278](https://github.com/convertigo/convertigo/issues/278) Password policy for administration console account (via Reg. Exp.)
- [#280](https://github.com/convertigo/convertigo/issues/280) Test Platform Convertigo header display : width too small


#### Bug Fixes:

- [#268](https://github.com/convertigo/convertigo/issues/268) Fixed, SampleMobileOffChat project does not work as intented since 7.6.4
- [#270](https://github.com/convertigo/convertigo/issues/270) Fixed, prevent random NPE on heavy charge
- [#272](https://github.com/convertigo/convertigo/issues/272) Fixed, global_symbols.properties no more write at startup
- [#273](https://github.com/convertigo/convertigo/issues/273) Fixed, premature end of Sequence if calls done on the same Context at the same time
- [#279](https://github.com/convertigo/convertigo/issues/279) Fixed, Dev Network link is broken in Administration Console and Test Platform

---

## 7.6.5

#### Improvements:

- [#231](https://github.com/convertigo/convertigo/issues/231) Mobile Builder, alert the user for packages reinstallation when changing the template
- [#243](https://github.com/convertigo/convertigo/issues/243) Static resources are now correctly managed by navigator caches
- [#251](https://github.com/convertigo/convertigo/issues/251) Improve the Studio FindObject dialog for full text search
- [#252](https://github.com/convertigo/convertigo/issues/252) Add some missing properties for CouchDB transactions for CouchDB 2.x server
- [#254](https://github.com/convertigo/convertigo/issues/254) TestPlatform now displays immediately, without waiting for revision computation
- [#258](https://github.com/convertigo/convertigo/issues/258) Add a message in log about how to set a JDBC Oracle Driver
- [#259](https://github.com/convertigo/convertigo/issues/259) Add new actionName, actionFunction available as properties in a CustomAction

#### Bug Fixes:

- [#202](https://github.com/convertigo/convertigo/issues/202) Fixed, SmtpStep failed with 'no object DCH for MIME'
- [#203](https://github.com/convertigo/convertigo/issues/203) Fixed, Mobile Builder, default value is now used when a boolean property is not set
- [#208](https://github.com/convertigo/convertigo/issues/208) Fixed, removed unwanted standard output on XMLCopyStep execution
- [#209](https://github.com/convertigo/convertigo/issues/209) Fixed, Studio Git Pull don't fail if there are only files to delete
- [#210](https://github.com/convertigo/convertigo/issues/210) Fixed, Studio Open TestPlatform action directly open the platform without redirect
- [#213](https://github.com/convertigo/convertigo/issues/213) Fixed, background of selected variable with the JS Editor is visible using the Dark Theme
- [#218](https://github.com/convertigo/convertigo/issues/218) Fixed, no more CacheManager backup error at startup
- [#219](https://github.com/convertigo/convertigo/issues/219) Fixed, Studio can now open existing projects without '.project'
- [#220](https://github.com/convertigo/convertigo/issues/220) Fixed, Mobile Application can build with special characters in Application fields (author, name, description ?)
- [#221](https://github.com/convertigo/convertigo/issues/221) Fixed, using twice the same SharedComponent in a Page declares only once its action declarations
- [#222](https://github.com/convertigo/convertigo/issues/222) Fixed, Studio MobileBuilder viewer will not mix application editor if opened at the same time
- [#229](https://github.com/convertigo/convertigo/issues/229) Fixed, FlashUpdate now follows MobileBuilder application changes to trigger an update
- [#232](https://github.com/convertigo/convertigo/issues/232) Fixed, Server session count is now correct when using an overflow session key
- [#233](https://github.com/convertigo/convertigo/issues/233) Fixed, Studio can edit symbols of combo properties by validating the symbol option again
- [#239](https://github.com/convertigo/convertigo/issues/239) Fixed, FullSync transaction can post/bulk over a deleted document with an override policy
- [#244](https://github.com/convertigo/convertigo/issues/244) Fixed, CORS response headers (Access-Control-) also set for error responses
- [#249](https://github.com/convertigo/convertigo/issues/249) Fixed, Mobile Builder Styles within a menu component are not appended into App.scss
- [#250](https://github.com/convertigo/convertigo/issues/250) Fixed, can now DnD a sequence on a CustomAction to create a CallSequence action
- [#253](https://github.com/convertigo/convertigo/issues/253) Fixed, Android localbuild application can reach non https endpoint
- [#256](https://github.com/convertigo/convertigo/issues/256) Fixed, CouchDB Connector Purge transaction doesn?t create useless documents anymore
- [#260](https://github.com/convertigo/convertigo/issues/260) Fixed, can build mobile source package can be downloaded for multiple platforms at the same time

---

## 7.6.4

#### Improvements:

- [#187](https://github.com/convertigo/convertigo/issues/187) MobileBuilder, improved assets files copy at build time
- [#188](https://github.com/convertigo/convertigo/issues/188) UrlMapper, added a parameter 'terminate session' to Operations that can be turned off
- [#193](https://github.com/convertigo/convertigo/issues/193) CouchDB and FullSync connectors, optimized PostBulk merge/override to do less requests
- [#196](https://github.com/convertigo/convertigo/issues/196) MobileBuilder, prevent empty value for properties in TS or SC mode to avoid build failure

#### Bug Fixes:

- [#182](https://github.com/convertigo/convertigo/issues/182) Fixed, file upload variable in Test Platform
- [#185](https://github.com/convertigo/convertigo/issues/185) Fixed, MobileBuilder Shared action use right variables values (not previous ones)
- [#186](https://github.com/convertigo/convertigo/issues/186) Fixed, MobileBuilder shared action can use 'this' keyword in actions variable/property values
- [#194](https://github.com/convertigo/convertigo/issues/194) Fixed, FullSync getDocument transaction is now succeeding for docid containing a +
- [#195](https://github.com/convertigo/convertigo/issues/195) Fixed, MobileBuilder RootPage properties are correctly saved
- [#197](https://github.com/convertigo/convertigo/issues/197) Fixed, re-introduce the fake sapjco3.jar to be replaced by the real sapjco3.jar
- [#199](https://github.com/convertigo/convertigo/issues/199) Fixed, MobileBuilder Alert action 'Enable Backdrop Dismiss' property is now correctly working
- [#200](https://github.com/convertigo/convertigo/issues/200) Fixed, calling /index.jsp correctly returns the index.html content

---

## 7.6.3

#### Improvements:

- [#178](https://github.com/convertigo/convertigo/issues/178) New 'Application' property 'Use click for tap' to differently handle '(tap)' and 'onTap' events
- [#165](https://github.com/convertigo/convertigo/issues/165) Right-clicking a 'SharedComponent' component from another project in Mobile App Viewer now focus element in treeview

#### Bug Fixes:

- [#179](https://github.com/convertigo/convertigo/issues/179) Fixed, UrlMapper is correctly exported with the project from the Server Administration console
- [#180](https://github.com/convertigo/convertigo/issues/180) Fixed, retry FullSync insertion when an IllegalStateException occurs, using a new HttpClient

---

## 7.6.2

#### Improvements:

- [#112](https://github.com/convertigo/convertigo/issues/112) In Studio, GIT actions that modify the project source asks user for refresh project
- [#174](https://github.com/convertigo/convertigo/issues/174) In Studio, Project menu have now 'GitFlow', 'Compare' and 'Replace' entries
- [#175](https://github.com/convertigo/convertigo/issues/175) In Studio, startup time divided by 4
- [#176](https://github.com/convertigo/convertigo/issues/176) MobileBuilder, improve application performances

#### Bug Fixes:
 
- [#164](https://github.com/convertigo/convertigo/issues/164) Fixed, MobileBuilder Sliding Tabs compile and can by used
- [#167](https://github.com/convertigo/convertigo/issues/167) Fixed, prevents deadlocks on calls for interdependent projects
- [#170](https://github.com/convertigo/convertigo/issues/170) Fixed, MobileBuilder RootPage action can now pass data to rooted page
- [#171](https://github.com/convertigo/convertigo/issues/171) Fixed, the javascript 'use' function is now available instead of throwing a 'ClassCastException'
- [#173](https://github.com/convertigo/convertigo/issues/173) Fixed, init admin password with Docker variable supported again

---

## 7.6.1

#### Bug Fixes:

- [#17](https://github.com/convertigo/convertigo/issues/17) Fixed, MobileBuilder Treeview component now compiles
- [#138](https://github.com/convertigo/convertigo/issues/138) Fixed, no more pop-up alert after closing a JS Editor in the Studio
- [#144](https://github.com/convertigo/convertigo/issues/144) Fixed, MobileBuilder can use older MB projects templates without compilation failures
- [#145](https://github.com/convertigo/convertigo/issues/145) Fixed, MobileBuilder Camera action works in the App Viewer
- [#148](https://github.com/convertigo/convertigo/issues/148) Fixed, no more collapsed treeview when adding / removing a component to a project
- [#149](https://github.com/convertigo/convertigo/issues/149) Fixed, no more freeze when using the SourcePicker
- [#152](https://github.com/convertigo/convertigo/issues/152) Fixed, can rename tasks in Scheduler's Administration widget
- [#156](https://github.com/convertigo/convertigo/issues/156) Fixed, prevent infinite loop of Scheduler execution, Jobs Group dependencies cannot be circular 
- [#157](https://github.com/convertigo/convertigo/issues/157) Fixed, Mobile Builder demos now build with their respective templates
- [#159](https://github.com/convertigo/convertigo/issues/159) Fixed, MobileBuilder build can fail if project folder name is different of the projet name
- [#160](https://github.com/convertigo/convertigo/issues/160) Fixed, the onSessionLost event subscription is now correctly generated in app.component.ts
- [#161](https://github.com/convertigo/convertigo/issues/161) Fixed, HttpTransaction using SSL for an untrusted certificate will work over a Squid proxy
- [#163](https://github.com/convertigo/convertigo/issues/163) Fixed, AnimateAction is now working again and can be placed inside a Shared Component

---

## 7.6.0

#### New Features:

- [#3](https://github.com/convertigo/convertigo/issues/3) UrlMapper: use swagger 3 and handle oas2 / oas3
- [#8](https://github.com/convertigo/convertigo/issues/8) Make Convertigo project more VCS friendly, use a shrinked yaml project descriptor split in several files
- [#9](https://github.com/convertigo/convertigo/issues/9) Integrate PDFBox jar file and create a PDF form step
- [#13](https://github.com/convertigo/convertigo/issues/13) Add a Mobile Builder Tooltip component
- [#22](https://github.com/convertigo/convertigo/issues/22) Implement a Database revision number for FullSync that allows to reset clients FS base automatically
- [#42](https://github.com/convertigo/convertigo/issues/42) Make a dark theme for Convertigo Studio
- [#54](https://github.com/convertigo/convertigo/issues/54) Studio: remove unwanted menu and toolbar item for Convertigo perspective
- [#55](https://github.com/convertigo/convertigo/issues/55) Better security for CouchDB to restrict access for the admin user
- [#60](https://github.com/convertigo/convertigo/issues/60) Add a Mobile Builder Ionic Infinite component
- [#72](https://github.com/convertigo/convertigo/issues/72) Add a Mobile Builder ClearDataSource action
- [#73](https://github.com/convertigo/convertigo/issues/73) Authenticated session responses now contains a X-Convertigo-Authenticated header (used by SDK)
- [#74](https://github.com/convertigo/convertigo/issues/74) Add support of Mobile Builder application shared actions
- [#76](https://github.com/convertigo/convertigo/issues/76) Introduce use, context.server.set/get and context.project.set/get to JS scope to cache Java method loading and share memory across sessions
- [#78](https://github.com/convertigo/convertigo/issues/78) Add a server and a project classloader directory for extra libraries
- [#88](https://github.com/convertigo/convertigo/issues/88) Add a CouchDB/FullSync AllDocs and Purge transactions
- [#95](https://github.com/convertigo/convertigo/issues/95) Add support of Mobile Builder App events
- [#101](https://github.com/convertigo/convertigo/issues/101) Add a Mobile Builder IterateAction action
- [#105](https://github.com/convertigo/convertigo/issues/105) Ctrl+DND a Sequence in a Mobile Builder action creates the CallSequence component
- [#106](https://github.com/convertigo/convertigo/issues/106) Ctrl+DND a FullSync View in a Mobile Builder action creates the getView component
- [#111](https://github.com/convertigo/convertigo/issues/111) Add support of Mobile Builder App Shared Components
- [#124](https://github.com/convertigo/convertigo/issues/124) Ctrl+DND a SharedAction on an event or action creates the InvokeAction
- [#125](https://github.com/convertigo/convertigo/issues/125) Ctrl+DND a SharedComponent on a component creates the UseShared component
- [#127](https://github.com/convertigo/convertigo/issues/127) Add a Mobile Builder ClosePopover action
- [#137](https://github.com/convertigo/convertigo/issues/137) Add a new IfElseAction working with a ElseHandler
- [#141](https://github.com/convertigo/convertigo/issues/141) Add the lib_AmazonLEX in the new project wizard

#### Improvements:

- [#1](https://github.com/convertigo/convertigo/issues/1) Studio: Import and use projects from any folder (projects can be imported from a git repository elsewhere on the disk)
- [#19](https://github.com/convertigo/convertigo/issues/19) Update JxBrowser to 6.23.1 and use the 64bit version for Windows
- [#27](https://github.com/convertigo/convertigo/issues/27) Improve Database cache manager for Oracle XMLTYPE/CLOB handling
- [#33](https://github.com/convertigo/convertigo/issues/33) New Engine property to configure the current server Endpoint URL
- [#35](https://github.com/convertigo/convertigo/issues/35) Prevent Swagger console errors to popup in server mode
- [#44](https://github.com/convertigo/convertigo/issues/44) Do not initialize connector for 'void' transaction
- [#46](https://github.com/convertigo/convertigo/issues/46) UrlMapper: Basic authentication is improved by checking is user is already connected
- [#66](https://github.com/convertigo/convertigo/issues/66) Add a Mobile Builder Chooser action that both support iOS and Android
- [#67](https://github.com/convertigo/convertigo/issues/67) Add a Mobile Builder Progress Bar component
- [#71](https://github.com/convertigo/convertigo/issues/71) Mobile Builder SetGlobal actions are now displayed according to 'Property' and 'value' properties
- [#77](https://github.com/convertigo/convertigo/issues/77) JS 'log' object accepts log4j levels methods (fatal, info, warn, trace)
- [#81](https://github.com/convertigo/convertigo/issues/81) Enhance support for wkWebview for iOS for better performances
- [#86](https://github.com/convertigo/convertigo/issues/86) Improve Mobile Builder page generation speed
- [#87](https://github.com/convertigo/convertigo/issues/87) Sort mobile app template projects by descending order
- [#89](https://github.com/convertigo/convertigo/issues/89) Modal Action bean must have a parameter to suspend while displayed
- [#94](https://github.com/convertigo/convertigo/issues/94) HttpConnector: Use the standard SSL stack if there is no specific certificate for a Project
- [#96](https://github.com/convertigo/convertigo/issues/96) Convertigo SDK settings are now customizable
- [#102](https://github.com/convertigo/convertigo/issues/102) Re-use compiled expression for RhinoJS to reduce JVM classes memory space and have better performance
- [#104](https://github.com/convertigo/convertigo/issues/104) Scheduler now handles order and limited number of parallel job
- [#109](https://github.com/convertigo/convertigo/issues/109) Mobile component help in Reference Manual is better rendered
- [#110](https://github.com/convertigo/convertigo/issues/110) Mobile Builder Sequence Calls Actions loading spinner can now be disabled, and 2 new actions has been added to show and close loading spinners
- [#133](https://github.com/convertigo/convertigo/issues/133) Improve MB ForEach bean, now item and index elements be customized so they can be inserted in nested loops.
- [#134](https://github.com/convertigo/convertigo/issues/134) Handle TenantID in OAuth action for Azure
- [#140](https://github.com/convertigo/convertigo/issues/140) Enable GZip compression for text response by default

#### Bug Fixes:

- [#18](https://github.com/convertigo/convertigo/issues/18) Fixed the double save dialog on Studio closing without saving
- [#24](https://github.com/convertigo/convertigo/issues/24) Fixed the Call Step generates invalid call data when a variable sources a self closing tag
- [#26](https://github.com/convertigo/convertigo/issues/26) Fixed Mobile Builder CalendarPickerAction to work as expected
- [#32](https://github.com/convertigo/convertigo/issues/32) Fixed invalid XML generated with some unicode characters
- [#38](https://github.com/convertigo/convertigo/issues/38) Fixed extra blank lines added in saved content of editable mobile components
- [#39](https://github.com/convertigo/convertigo/issues/39) Fixed extra markers added in saved TS content of editable mobile components
- [#41](https://github.com/convertigo/convertigo/issues/41) Fixed the Mobile Palette that does not show all components
- [#43](https://github.com/convertigo/convertigo/issues/43) Fixed JDBC Oracle poor performances
- [#47](https://github.com/convertigo/convertigo/issues/47) Fixed UrlMapper: context/session not always removed
- [#48](https://github.com/convertigo/convertigo/issues/48) Fixed Sequencer: attributes generated through a 'copyOf' step are not appended to DOM
- [#53](https://github.com/convertigo/convertigo/issues/53) Fixed the administration project list displays wrong deployment date after export
- [#57](https://github.com/convertigo/convertigo/issues/57) Fixed Mobile Builder: some projects do not load due to a validator considered as invalid
- [#59](https://github.com/convertigo/convertigo/issues/59) Fixed Mobile Builder component drop that needs to install dependencies is not triggering the reinstall of dependencies
- [#61](https://github.com/convertigo/convertigo/issues/61) Fixed the greyed Next button when you select a new Fullsync Listener
- [#62](https://github.com/convertigo/convertigo/issues/62) Fixed typo of some bean documentation
- [#65](https://github.com/convertigo/convertigo/issues/65) Fixed the random disappearing of files from DisplayObjects/mobile/assets/i18n
- [#68](https://github.com/convertigo/convertigo/issues/68) Fixed barcodescanner plugin build for Android
- [#69](https://github.com/convertigo/convertigo/issues/69) Fixed all Mobile palette documentation links now to ionic3 documentation
- [#75](https://github.com/convertigo/convertigo/issues/75) Fixed 'Null' error when deleting a project
- [#80](https://github.com/convertigo/convertigo/issues/80) Fixed the popup error when no bean found with the search bar
- [#85](https://github.com/convertigo/convertigo/issues/85) Fixed the Invalid Thread Exception when adding a Component that requiring additional packages
- [#103](https://github.com/convertigo/convertigo/issues/103) Fixed Scheduler to count session and clear contexts
- [#114](https://github.com/convertigo/convertigo/issues/114) Fixed Certificate Mappings configuration in administration
- [#116](https://github.com/convertigo/convertigo/issues/116) Fixed NPE in the Studio stdout console when selecting the LogView
- [#126](https://github.com/convertigo/convertigo/issues/126) Fixed 'heap out of memory' for some Mobile Builder builds in production mode
- [#128](https://github.com/convertigo/convertigo/issues/128) Fixed the transpilation failure for empty value in TS mode of Mobile Builder actions
- [#129](https://github.com/convertigo/convertigo/issues/129) Fixed Mobile Builder missing rebuilds 
- [#130](https://github.com/convertigo/convertigo/issues/130) Fixed Http response always in UTF-8 even if the Requestable defines an another Charset

## [pre 7.6.0 versions changelog](CHANGELOG.pre.7-6-0.md)
