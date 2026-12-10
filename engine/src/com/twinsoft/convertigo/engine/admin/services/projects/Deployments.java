/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program  is free software; you  can redistribute it and/or
 * Modify  it  under the  terms of the  GNU  Affero General Public
 * License  as published by  the Free Software Foundation;  either
 * version  3  of  the  License,  or  (at your option)  any  later
 * version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY;  without even the implied warranty of
 * MERCHANTABILITY  or  FITNESS  FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public
 * License along with this program;
 * if not, see <http://www.gnu.org/licenses/>.
 */

package com.twinsoft.convertigo.engine.admin.services.projects;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.Executor;

import jakarta.servlet.http.HttpServletRequest;

import org.apache.commons.fileupload.FileItem;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.SessionKey;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.util.ProjectDeploymentJobs;
import com.twinsoft.convertigo.engine.util.ProjectDeploymentJobs.Conflict;
import com.twinsoft.convertigo.engine.util.ProjectDeploymentJobs.Job;
import com.twinsoft.convertigo.engine.util.ProjectDeploymentJobs.Snapshot;

/** What the project deployment services share: their deployments, run now or after the answer, and their status. */
final class Deployments {
	static final String ASYNC = "async";
	static final String STATUS = "status";
	static final int LISTED = 20;

	/** An archive received for a deployment. */
	record Upload(Path path, String name, long size, String sha256) {}

	/** A deployment received: run, or to run after the answer, which then owns the temporary directory. */
	record Submission(boolean handedOver, Snapshot snapshot) {}

	/** Deploys the archives of a deployment, true if every project was deployed. */
	@FunctionalInterface
	interface Work {
		boolean run(Job job) throws Exception;
	}

	private Deployments() {
	}

	/** Logs an information, or a failure with its message, once the engine logs. */
	static void log(String message, Throwable failure) {
		if (Engine.logAdmin == null) return;
		if (failure == null) Engine.logAdmin.info(message);
		else Engine.logAdmin.warn(message, failure);
	}

	static boolean async(HttpServletRequest request) {
		return Boolean.parseBoolean(request.getParameter(ASYNC));
	}

	static String user(HttpServletRequest request) {
		var session = request.getSession(false);
		var user = session == null ? null : session.getAttribute(SessionKey.ADMIN_USER.toString());
		return user == null ? "" : user.toString();
	}

	/** Copies a received archive, telling the digest of its content. */
	static Upload save(FileItem item, Path target, String name) throws IOException {
		var digest = sha256();
		try (var input = new DigestInputStream(item.getInputStream(), digest)) {
			Files.copy(input, target);
		}
		return new Upload(target, name, Files.size(target), HexFormat.of().formatHex(digest.digest()));
	}

	/** The digest of the content of the archives, whatever their names and order. */
	static String digest(List<Upload> uploads) {
		var digest = sha256();
		for (var sha : uploads.stream().map(Upload::sha256).sorted().toList()) digest.update(HexFormat.of().parseHex(sha));
		return "sha256:" + HexFormat.of().formatHex(digest.digest());
	}

	private static MessageDigest sha256() {
		try {
			return MessageDigest.getInstance("SHA-256");
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	/** The name of a received file, without the client path some browsers send. */
	static String baseName(String name) {
		int separator = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
		return separator < 0 ? name : name.substring(separator + 1);
	}

	/**
	 * Runs the deployment of the received archives: before answering, or after answering with its id. The same
	 * archives being deployed are not deployed again: the answer is that deployment, or an error.
	 */
	static Submission submit(ProjectDeploymentJobs jobs, Executor executor, Document document, String service, String user,
			boolean async, List<Upload> uploads, Path temporary, Work work) throws Exception {
		var digest = digest(uploads);
		var deploying = jobs.deploying(digest);
		if (deploying != null) {
			if (!async) throw new Conflict(deploying, null, true);
			log("The archives received are already being deployed by the deployment " + deploying, null);
			var snapshot = jobs.read(deploying);
			accepted(document, snapshot, true);
			return new Submission(false, snapshot);
		}
		var job = jobs.create(service, user, async, uploads.stream().map(upload ->
				new ProjectDeploymentJobs.FileInfo(upload.name(), upload.size())).toList(), digest);
		if (!async) {
			run(job, work, true);
			return new Submission(false, job.snapshot());
		}
		try {
			executor.execute(() -> {
				try {
					run(job, work, false);
				} catch (Exception unexpected) {
					// already recorded by the deployment
				} finally {
					try {
						org.apache.commons.io.FileUtils.deleteDirectory(temporary.toFile());
					} catch (IOException failure) {
						log("Unable to remove the archives of the deployment " + job.id(), failure);
					}
				}
			});
		} catch (RuntimeException | Error rejected) {
			job.end(ProjectDeploymentJobs.FAILED, "The deployment could not start");
			throw rejected;
		}
		log("The deployment " + job.id() + " of " + uploads.size() + " archive(s) started after its upload", null);
		var snapshot = job.snapshot();
		accepted(document, snapshot, false);
		return new Submission(true, snapshot);
	}

	private static void run(Job job, Work work, boolean rethrow) throws Exception {
		try {
			boolean success = work.run(job);
			job.end(success ? ProjectDeploymentJobs.SUCCEEDED : ProjectDeploymentJobs.FAILED, "");
		} catch (Conflict conflict) {
			job.conflict(conflict);
			if (rethrow) throw conflict;
		} catch (Exception | Error failure) {
			var message = failure.getMessage();
			job.end(ProjectDeploymentJobs.FAILED, message == null || message.isBlank() ? failure.getClass().getSimpleName() : message);
			if (rethrow) throw failure;
			log("The deployment " + job.id() + " failed", failure);
		}
	}

	/** The answer of a deployment started after its upload. */
	private static void accepted(Document document, Snapshot snapshot, boolean attached) {
		if (snapshot == null) throw new IllegalStateException("The deployment is not readable");
		var element = document.createElement("deployment");
		element.setAttribute("id", snapshot.id());
		element.setAttribute("state", snapshot.state());
		element.setAttribute("attached", Boolean.toString(attached));
		document.getDocumentElement().appendChild(element);
	}

	/** A deployment by its id, or the recent ones for an empty id. */
	static void status(ProjectDeploymentJobs jobs, String id, Document document) throws Exception {
		if (id.isBlank()) {
			var list = document.createElement("deployments");
			for (var snapshot : jobs.list(LISTED)) list.appendChild(element(document, snapshot, false));
			document.getDocumentElement().appendChild(list);
			return;
		}
		var snapshot = jobs.read(id.trim());
		if (snapshot == null) throw new IllegalArgumentException("Unknown deployment " + id.trim());
		document.getDocumentElement().appendChild(element(document, snapshot, true));
	}

	static Element element(Document document, Snapshot snapshot, boolean details) {
		var element = document.createElement("deployment");
		element.setAttribute("id", snapshot.id());
		element.setAttribute("state", snapshot.state());
		element.setAttribute("success", Boolean.toString(ProjectDeploymentJobs.SUCCEEDED.equals(snapshot.state())));
		element.setAttribute("service", snapshot.service());
		element.setAttribute("mode", snapshot.mode());
		element.setAttribute("user", snapshot.user());
		element.setAttribute("instance", snapshot.instance());
		element.setAttribute("startedAt", Long.toString(snapshot.startedAt()));
		element.setAttribute("updatedAt", Long.toString(snapshot.updatedAt()));
		if (snapshot.endedAt() > 0) element.setAttribute("endedAt", Long.toString(snapshot.endedAt()));
		// not "error": clients take any error of an answer for the failure of the request
		if (!snapshot.error().isEmpty()) element.setAttribute("reason", snapshot.error());
		if (!snapshot.conflict().isEmpty()) element.setAttribute("conflict", snapshot.conflict());
		if (snapshot.sameContent()) element.setAttribute("sameContent", "true");
		int deployed = 0;
		for (var project : snapshot.projects()) if ("deployed".equals(project.status())) deployed++;
		element.setAttribute("projects", Integer.toString(snapshot.projects().size()));
		element.setAttribute("deployed", Integer.toString(deployed));
		for (var file : snapshot.files()) {
			var child = document.createElement("file");
			child.setAttribute("name", file.name());
			child.setAttribute("size", Long.toString(file.size()));
			element.appendChild(child);
		}
		if (!details) return element;
		for (var warning : snapshot.warnings()) {
			var child = document.createElement("warning");
			child.setTextContent(warning);
			element.appendChild(child);
		}
		for (var message : snapshot.messages()) {
			var child = document.createElement("message");
			child.setTextContent(message);
			element.appendChild(child);
		}
		for (var project : snapshot.projects()) {
			var child = document.createElement("project");
			child.setAttribute("name", project.name());
			child.setAttribute("version", project.version());
			child.setAttribute("status", project.status());
			if (!project.warning().isEmpty()) child.setAttribute("warning", project.warning());
			if (!project.detail().isEmpty()) child.setAttribute("detail", project.detail());
			element.appendChild(child);
		}
		return element;
	}
}
