# Development environment

How to set up an Eclipse IDE to develop the Convertigo Studio and engine from this
repository. The Eclipse version and the JDK follow the branch: see `ext.eclipseVersion`
in `build.gradle` and the Java toolchain version (Java 25 on `develop`).

Prerequisites: Git, a JDK of the project version with `JAVA_HOME` pointing to it, and
for the web Studio build [nvm](https://github.com/nvm-sh/nvm) on macOS and Linux, or
the Node.js of `ext.studioWebNodeVersion` on the `PATH` on Windows.

## 1. Download Eclipse

From [eclipse.org/downloads/packages](https://www.eclipse.org/downloads/packages/),
take the release of `ext.eclipseVersion`, package **Eclipse IDE for RCP and RAP
Developers** or **Eclipse IDE for Eclipse Committers**, and unpack it.

## 2. Equip the IDE

With the IDE closed, from the clone:

    ./gradlew setupEclipseIde -PeclipseHome=<Eclipse folder, or Eclipse.app on macOS>

The task:

- installs the features the projects need that the package lacks (Java and plug-in
  development tools, Buildship for Gradle, Eclipse Java Web Developer Tools for the
  engine web project), with the p2 director of this Eclipse, from the release
  repository of `ext.eclipseVersion`;
- sets `-vm` in `eclipse.ini` to the JDK of `-PjavaHome=<JDK>`, `JAVA_HOME` by default.
  The IDE runs on it and uses it as its default JRE.

It can be run again, for instance after a change of JDK: installed features are skipped.
On Windows, use `gradlew.bat`.

## 3. Import the projects

Start the IDE on a new workspace, then **File > Import > Gradle > Existing Gradle
Project** and select the root of the clone.

## 4. Prepare the Studio

Run **Run > External Tools > setupStudioDev (macOS, Linux)**, or **setupStudioDev
(Windows)**. These launch configurations are shared in `.settings/` and run the Gradle
task `setupStudioDev` on the JavaSE-25 JRE: Eclipse configuration of the projects,
plug-in manifests and web Studio build. The projects are refreshed at the end.

Run it again after a dependency update.

## 5. Activate the target platform

Open `eclipse-base/base.target`, click **Reload Target Platform** at the top right of the
editor, wait for the resolution, then click **Set as Active Target Platform**. The
projects build once it is active.

## 6. Launch the Studio

**Run > Run Configurations > Eclipse Application > New**:

- Main tab, **Run a product**: `com.twinsoft.convertigo.studio.product.ConvertigoProduct`;
- Main tab, Java Runtime Environment: **JavaSE-25**;
- Arguments tab, VM arguments: add `--enable-native-access=ALL-UNNAMED`.

Run or debug it. The Studio opens its own workspace (`runtime-<configuration name>`
next to the IDE workspace) and serves the engine on port 18080.

Optional: to work on the provider sources instead of their jars, see
`c8o.localProviders` in `gradle.properties`.
