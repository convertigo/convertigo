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

package com.twinsoft.convertigo.engine.util;

import static org.junit.Assert.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.codehaus.jettison.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.twinsoft.convertigo.engine.util.ProjectDeploymentJobs.Conflict;
import com.twinsoft.convertigo.engine.util.ProjectDeploymentJobs.FileInfo;
import com.twinsoft.convertigo.engine.util.ProjectDeploymentJobs.ProjectState;

public class ProjectDeploymentJobsTest {
	@Rule public TemporaryFolder folder = new TemporaryFolder();

	private static final List<FileInfo> FILES = List.of(new FileInfo("bundle.zip", 42));

	@Test public void recordsTheProgressOfADeploymentForEveryInstanceOfTheWorkspace() throws Exception {
		var root = folder.newFolder().toPath();
		var owner = new ProjectDeploymentJobs(root, "pod-a", 60_000, 60_000);
		var other = new ProjectDeploymentJobs(root, "pod-b", 60_000, 60_000);
		var job = owner.create("DeployBundle", "admin", true, FILES, "sha256:1");
		job.projects(List.of(new ProjectState("A", "1", "pending", "", ""), new ProjectState("B", "2", "pending", "", "")));
		job.warnings(List.of("Dependency group: A, B"));
		job.running();
		job.project("A", "deployed", "migration warning", "");
		var seen = other.read(job.id());
		assertEquals(ProjectDeploymentJobs.RUNNING, seen.state());
		assertEquals("pod-a", seen.instance());
		assertEquals("admin", seen.user());
		assertEquals("async", seen.mode());
		assertEquals(FILES, seen.files());
		assertEquals(List.of("Dependency group: A, B"), seen.warnings());
		assertEquals("deployed", seen.projects().get(0).status());
		assertEquals("migration warning", seen.projects().get(0).warning());
		assertEquals("pending", seen.projects().get(1).status());
		assertEquals(job.id(), other.deploying("sha256:1"));
		assertNull(other.deploying("sha256:2"));
		job.project("B", "failed", null, "broken");
		job.end(ProjectDeploymentJobs.FAILED, "");
		seen = other.read(job.id());
		assertEquals(ProjectDeploymentJobs.FAILED, seen.state());
		assertTrue(seen.endedAt() >= seen.startedAt());
		assertEquals("broken", seen.projects().get(1).detail());
		assertNull(other.deploying("sha256:1"));
	}

	@Test public void refusesUnknownOrInvalidIds() throws Exception {
		var jobs = new ProjectDeploymentJobs(folder.newFolder().toPath(), "pod-a", 60_000, 60_000);
		assertNull(jobs.read("../../configuration/engine"));
		assertNull(jobs.read("00000000-0000-0000-0000-000000000000"));
		assertNull(jobs.read(""));
		assertTrue(jobs.list(10).isEmpty());
	}

	@Test public void holdsEachProjectForOneDeploymentAtATimeUntilItsEnd() throws Exception {
		var root = folder.newFolder().toPath();
		var podA = new ProjectDeploymentJobs(root, "pod-a", 60_000, 60_000);
		var podB = new ProjectDeploymentJobs(root, "pod-b", 60_000, 60_000);
		var first = podA.create("DeployBundle", "admin", true, FILES, "sha256:1");
		first.lock(List.of("B", "A"));
		var same = podB.create("DeployBundle", "admin", true, FILES, "sha256:1");
		same.projects(List.of(new ProjectState("A", "1", "pending", "", "")));
		var conflict = assertThrows(Conflict.class, () -> same.lock(List.of("A")));
		assertEquals(first.id(), conflict.job());
		assertTrue(conflict.sameContent());
		same.conflict(conflict);
		var refused = podB.read(same.id());
		assertEquals(ProjectDeploymentJobs.FAILED, refused.state());
		assertEquals(first.id(), refused.conflict());
		assertTrue(refused.sameContent());
		assertEquals("not_attempted", refused.projects().get(0).status());
		var overlapping = podB.create("Deploy", "studio", false, FILES, "sha256:2");
		var other = assertThrows(Conflict.class, () -> overlapping.lock(List.of("C", "B")));
		assertEquals("B", other.project());
		assertFalse(other.sameContent());
		// all or none: C was released
		var disjoint = podB.create("Deploy", "studio", false, FILES, "sha256:3");
		disjoint.lock(List.of("C"));
		disjoint.end(ProjectDeploymentJobs.SUCCEEDED, "");
		first.end(ProjectDeploymentJobs.SUCCEEDED, "");
		var next = podB.create("DeployBundle", "admin", true, FILES, "sha256:1");
		next.lock(List.of("A", "B", "C"));
		next.end(ProjectDeploymentJobs.SUCCEEDED, "");
		try (var locks = Files.list(root.resolve("locks"))) {
			assertEquals(0, locks.count());
		}
	}

	@Test public void releasesTheProjectsOfADeploymentWhoseInstanceStoppedUpdatingIt() throws Exception {
		var root = folder.newFolder().toPath();
		var podA = new ProjectDeploymentJobs(root, "pod-a", 60_000, 60_000);
		var podB = new ProjectDeploymentJobs(root, "pod-b", 60_000, 60_000);
		var stopped = podA.create("DeployBundle", "admin", true, FILES, "sha256:1");
		stopped.running();
		stopped.lock(List.of("A"));
		// pod-a died: its record is no longer updated
		var record = root.resolve(stopped.id() + ".json");
		var json = new JSONObject(Files.readString(record, StandardCharsets.UTF_8));
		json.put("updatedAt", System.currentTimeMillis() - 120_000);
		Files.writeString(record, json.toString(), StandardCharsets.UTF_8);
		var seen = podB.read(stopped.id());
		assertEquals(ProjectDeploymentJobs.INTERRUPTED, seen.state());
		assertTrue(seen.error().contains("pod-a"));
		assertNull(podB.deploying("sha256:1"));
		var next = podB.create("DeployBundle", "admin", true, FILES, "sha256:1");
		next.lock(List.of("A"));
		assertEquals(next.id(), Files.readString(root.resolve("locks/A.lock"), StandardCharsets.UTF_8));
		next.end(ProjectDeploymentJobs.SUCCEEDED, "");
	}

	@Test public void tellsTheUnfinishedDeploymentsOfARestartedInstanceInterrupted() throws Exception {
		var root = folder.newFolder().toPath();
		var before = new ProjectDeploymentJobs(root, "pod-a", 60_000, 60_000);
		var job = before.create("DeployBundle", "admin", true, FILES, "sha256:1");
		job.projects(List.of(new ProjectState("A", "1", "deployed", "", ""), new ProjectState("B", "1", "installing", "", ""),
				new ProjectState("C", "1", "pending", "", "")));
		job.running();
		job.lock(List.of("A"));
		// the same instance, restarted: this process does not run the deployment
		var after = new ProjectDeploymentJobs(root, "pod-a", 60_000, 60_000);
		var interrupted = after.read(job.id());
		assertEquals(ProjectDeploymentJobs.INTERRUPTED, interrupted.state());
		assertEquals(List.of("deployed", "interrupted", "not_attempted"), interrupted.projects().stream().map(ProjectState::status).toList());
		var next = after.create("DeployBundle", "admin", true, FILES, "sha256:1");
		next.lock(List.of("A"));
		next.end(ProjectDeploymentJobs.SUCCEEDED, "");
	}

	@Test public void keepsTheProjectOfALockWhoseDeploymentIsNotReadableYet() throws Exception {
		var root = folder.newFolder().toPath();
		var jobs = new ProjectDeploymentJobs(root, "pod-a", 60_000, 60_000);
		Files.createDirectories(root.resolve("locks"));
		Files.writeString(root.resolve("locks/A.lock"), "", StandardCharsets.UTF_8);
		var job = jobs.create("Deploy", "admin", false, FILES, "sha256:1");
		assertThrows(Conflict.class, () -> job.lock(List.of("A")));
		Files.setLastModifiedTime(root.resolve("locks/A.lock"), java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() - 120_000));
		job.lock(List.of("A"));
		job.end(ProjectDeploymentJobs.SUCCEEDED, "");
		assertFalse(Files.exists(root.resolve("locks/A.lock")));
	}

	@Test public void listsTheUnfinishedFirstAndKeepsTheMostRecentEndedOnes() throws Exception {
		var root = folder.newFolder().toPath();
		var jobs = new ProjectDeploymentJobs(root, "pod-a", 60_000, 60_000);
		String first = null;
		for (int i = 0; i < ProjectDeploymentJobs.RETAINED + 5; i++) {
			var job = jobs.create("Deploy", "admin", false, FILES, "sha256:" + i);
			if (first == null) first = job.id();
			job.end(ProjectDeploymentJobs.SUCCEEDED, "");
			Thread.sleep(2);
		}
		var running = jobs.create("Deploy", "admin", true, FILES, "sha256:running");
		var list = jobs.list(10);
		assertEquals(10, list.size());
		assertEquals(running.id(), list.get(0).id());
		assertTrue(list.get(1).startedAt() >= list.get(2).startedAt());
		assertNull(jobs.read(first));
		try (var records = Files.list(root)) {
			assertEquals(ProjectDeploymentJobs.RETAINED + 1, records.filter(path -> path.toString().endsWith(".json")).count());
		}
		running.end(ProjectDeploymentJobs.SUCCEEDED, "");
	}

	@Test public void keepsTheRecordOfARunningDeploymentAliveWhileItRuns() throws Exception {
		var root = folder.newFolder().toPath();
		var owner = new ProjectDeploymentJobs(root, "pod-a", 50, 300);
		var other = new ProjectDeploymentJobs(root, "pod-b", 50, 300);
		var job = owner.create("DeployBundle", "admin", true, FILES, "sha256:1");
		job.running();
		Thread.sleep(800);
		assertEquals(ProjectDeploymentJobs.RUNNING, other.read(job.id()).state());
		job.end(ProjectDeploymentJobs.SUCCEEDED, "");
		long ended = other.read(job.id()).updatedAt();
		Thread.sleep(200);
		assertEquals(ended, other.read(job.id()).updatedAt());
		assertEquals(ProjectDeploymentJobs.SUCCEEDED, other.read(job.id()).state());
	}

	@Test public void leavesTheRecordOfAnEndedDeploymentToAHeartbeatThatWaitedForItsEnd() throws Exception {
		var jobs = new ProjectDeploymentJobs(folder.newFolder().toPath(), "pod-a", 60_000, 60_000);
		var job = jobs.create("DeployBundle", "admin", true, FILES, "sha256:1");
		job.running();
		job.end(ProjectDeploymentJobs.SUCCEEDED, "");
		long ended = jobs.read(job.id()).updatedAt();
		Thread.sleep(5);
		job.beat();
		assertEquals(ended, jobs.read(job.id()).updatedAt());
	}

	@Test public void neverListsATemporaryOrForeignFile() throws Exception {
		Path root = folder.newFolder().toPath();
		var jobs = new ProjectDeploymentJobs(root, "pod-a", 60_000, 60_000);
		Files.writeString(root.resolve("notes.json"), "{}");
		Files.writeString(root.resolve("12345678-1234-1234-1234-123456789abc.json.tmp-x"), "{");
		assertTrue(jobs.list(10).isEmpty());
	}
}
