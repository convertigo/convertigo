/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program  is free software; you  can redistribute it and/or
 * Modify  it  under the  terms of the  GNU  Affero General Public
 * License  as published by  the Free Software Foundation;  either
 * version  3  of  the  License,  or  (at your option)  any  later
 * version.
 *
 * This program is distributed  in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public
 * License along with this program;
 * if not, see <http://www.gnu.org/licenses/>.
 */

package com.twinsoft.convertigo.engine.mobile;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

import org.codehaus.jettison.json.JSONObject;

/**
 * Whether the packages of an NGX application are installed as its package.json asks, so that a build runs npm install
 * only when needed.
 * <p>
 * After an npm install that succeeded, {@link #markInstalled(File)} writes in node_modules the fingerprint of what
 * determines the installation: package.json, package-lock.json, version.json (the Node.js version), the patches
 * folder (patch-package) and the npm options. {@link #reasonsToInstall(File)} then tells what is wrong:
 * <ul>
 * <li>no fingerprint (never installed this way, or an install that was interrupted or failed) or another one;</li>
 * <li>a dependency of package.json without its folder, or at another version than package-lock.json;</li>
 * <li>no hidden lockfile of npm (node_modules/.package-lock.json, written at the end of a complete install).</li>
 * </ul>
 * A build that fails on a missing module {@link #forget(File) forgets} the fingerprint: the next one installs.
 */
public final class NpmInstallState {
	static final String MARKER = ".c8o-installed";
	/** the options of the npm install of the engine, which change what is installed */
	static final String NPM_OPTIONS = "install --legacy-peer-deps";

	private NpmInstallState() {
	}

	/** @return the reasons to run npm install, empty when the packages are installed as asked */
	public static List<String> reasonsToInstall(File ionicDir) {
		var reasons = new ArrayList<String>();
		var nodeModules = new File(ionicDir, "node_modules");
		if (!nodeModules.isDirectory()) {
			reasons.add("no node_modules");
			return reasons;
		}
		try {
			var marker = new File(nodeModules, MARKER);
			if (!marker.exists()) {
				reasons.add("no record of a complete install");
			} else if (!Files.readString(marker.toPath(), StandardCharsets.UTF_8).trim().equals(fingerprint(ionicDir))) {
				reasons.add("package.json, package-lock.json, the Node.js version or the patches changed since the last install");
			}
			if (!new File(nodeModules, ".package-lock.json").exists()) {
				reasons.add("no lockfile of npm in node_modules");
			}
			var packageJson = new File(ionicDir, "package.json");
			if (packageJson.exists()) {
				var pkg = new JSONObject(Files.readString(packageJson.toPath(), StandardCharsets.UTF_8));
				var lock = new File(ionicDir, "package-lock.json");
				var lockPackages = lock.exists()
						? new JSONObject(Files.readString(lock.toPath(), StandardCharsets.UTF_8)).optJSONObject("packages")
						: null;
				for (var section : new String[] {"dependencies", "devDependencies"}) {
					var deps = pkg.optJSONObject(section);
					if (deps == null) {
						continue;
					}
					for (var it = deps.keys(); it.hasNext();) {
						var name = (String) it.next();
						var installed = new File(nodeModules, name + "/package.json");
						if (!installed.exists()) {
							reasons.add("missing package " + name);
							continue;
						}
						var locked = lockPackages == null ? null : lockPackages.optJSONObject("node_modules/" + name);
						var lockedVersion = locked == null ? null : locked.optString("version", null);
						if (lockedVersion != null) {
							var version = new JSONObject(Files.readString(installed.toPath(), StandardCharsets.UTF_8)).optString("version", "");
							if (!lockedVersion.equals(version)) {
								reasons.add("package " + name + " is " + version + " instead of " + lockedVersion);
							}
						}
					}
				}
			}
		} catch (Exception e) {
			reasons.add("the packages could not be checked: " + e.getMessage());
		}
		return reasons;
	}

	/** Records the packages as installed; to call after an npm install that succeeded. */
	public static void markInstalled(File ionicDir) {
		try {
			var nodeModules = new File(ionicDir, "node_modules");
			if (nodeModules.isDirectory()) {
				Files.writeString(new File(nodeModules, MARKER).toPath(), fingerprint(ionicDir) + "\n", StandardCharsets.UTF_8);
			}
		} catch (Exception e) {
			forget(ionicDir);
		}
	}

	/** Forgets the record of the install: the next build installs the packages. */
	public static void forget(File ionicDir) {
		new File(ionicDir, "node_modules/" + MARKER).delete();
	}

	static String fingerprint(File ionicDir) throws Exception {
		var md = MessageDigest.getInstance("SHA-256");
		md.update(NPM_OPTIONS.getBytes(StandardCharsets.UTF_8));
		for (var name : new String[] {"package.json", "package-lock.json", "version.json"}) {
			add(md, new File(ionicDir, name), name);
		}
		var patches = new File(ionicDir, "patches");
		var files = patches.listFiles();
		if (files != null) {
			Arrays.sort(files);
			for (var file : files) {
				if (file.isFile()) {
					add(md, file, "patches/" + file.getName());
				}
			}
		}
		return HexFormat.of().formatHex(md.digest());
	}

	private static void add(MessageDigest md, File file, String name) throws Exception {
		md.update(name.getBytes(StandardCharsets.UTF_8));
		md.update((byte) 0);
		if (file.exists()) {
			md.update(Files.readAllBytes(file.toPath()));
		}
		md.update((byte) 0);
	}
}
