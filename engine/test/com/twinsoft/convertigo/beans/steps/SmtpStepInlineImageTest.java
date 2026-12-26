/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.beans.steps;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import javax.mail.BodyPart;
import javax.mail.Part;
import javax.mail.Session;
import javax.mail.internet.ContentType;
import javax.mail.internet.MimeBodyPart;
import javax.mail.internet.MimeMessage;
import javax.mail.internet.MimeMultipart;

import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.twinsoft.convertigo.engine.Engine;

/** An attachment shown by the HTML text of a mail goes with this text, the others stay attachments. */
public class SmtpStepInlineImageTest {
	private static final String HTML = "text/html; charset=UTF-8";
	private static final byte[] LOGO = { (byte) 0x89, 'P', 'N', 'G', 1, 2, 3 };

	@Rule
	public TemporaryFolder folder = new TemporaryFolder();

	private Logger previousBeansLogger;

	@Before
	public void setUp() {
		previousBeansLogger = Engine.logBeans;
		Engine.logBeans = Logger.getLogger("smtp-step-test");
	}

	@After
	public void tearDown() {
		Engine.logBeans = previousBeansLogger;
	}

	@Test
	public void anImageOfTheTextGoesWithIt() throws Exception {
		var related = send(HTML, "<p>Hé</p><img src=\"cid:logo.png\">", "logo.png");
		assertRelated(related, 2);
		var id = assertInline("logo.png", related.getBodyPart(1));
		assertEquals("<p>Hé</p><img src=\"cid:" + id + "\">", related.getBodyPart(0).getContent());
	}

	@Test
	public void theOtherFilesStayAttachments() throws Exception {
		var mixed = send(HTML, "<img alt='a > b' src = 'CID:logo.png'>", "report.pdf", "logo.png");
		assertType("multipart/mixed", mixed);
		assertEquals(2, mixed.getCount());
		var related = (MimeMultipart) mixed.getBodyPart(0).getContent();
		assertRelated(related, 2);
		var id = assertInline("logo.png", related.getBodyPart(1));
		assertEquals("<img alt='a > b' src = 'CID:" + id + "'>", related.getBodyPart(0).getContent());
		assertAttached("report.pdf", mixed.getBodyPart(1));
	}

	@Test
	public void eachImageHasItsOwnIdentifier() throws Exception {
		var text = "<table background=\"cid:été 1.png\"><img src=\"cid:logo.png\"/><IMG SRC='cid:logo.png'></table>";
		var related = send(HTML, text, "logo.png", "été 1.png");
		assertRelated(related, 3);
		var logo = assertInline("logo.png", related.getBodyPart(1));
		var background = assertInline("été 1.png", related.getBodyPart(2));
		assertNotEquals(logo, background);
		assertEquals("<table background=\"cid:" + background + "\"><img src=\"cid:" + logo + "\"/><IMG SRC='cid:" + logo
				+ "'></table>", related.getBodyPart(0).getContent());
		var other = send(HTML, "<img src=\"cid:logo.png\">", "logo.png");
		assertNotEquals(logo, assertInline("logo.png", other.getBodyPart(1)));
	}

	@Test
	public void aMailThatShowsNoAttachmentDoesNotChange() throws Exception {
		for (var text : List.of("<p>logo.png</p>", "<p>Use cid:logo.png or src=\"cid:logo.png\"</p>",
				"<img src=\"cid:logo.png2\">", "<img src=\"cid:my-logo.png\">", "<img src=\"cid:logo.png/other\">",
				"<img src=\"cid:Logo.png\">", "<img src=\"cid:\">", "<img src=\"logo.png\">",
				"<!-- <img src=\"cid:logo.png\"> -->", "<p><!-- <img src=\"cid:logo.png\"></p>",
				"<img alt='src=\"cid:logo.png\"'>", "<img data-src=\"cid:logo.png\">",
				"<style>/* <img src=\"cid:logo.png\"> */</style>", "<textarea><img src=\"cid:logo.png\"></textarea>")) {
			assertUnchanged(HTML, text, "logo.png");
		}
	}

	@Test
	public void aPlainTextOrAnotherWritingOfTheNameShowsNothing() throws Exception {
		assertUnchanged("text/plain; charset=UTF-8", "<img src=\"cid:logo.png\">", "logo.png");
		assertUnchanged(HTML, "<img src=\"cid:%C3%A9t%C3%A9.png\">", "été.png");
	}

	@Test
	public void aNameUsedTwiceShowsNothing() throws Exception {
		assertUnchanged(HTML, "<img src=\"cid:logo.png\">", "logo.png", "logo.png");
		assertUnchanged(HTML, "<img src=\"cid:logo.png\">", "logo.png", "logo.png", "logo.png");
	}

	@Test
	public void aLongTextIsRead() throws Exception {
		var text = "<p title=\"" + "a > b ".repeat(20000) + "\">" + "a<b <!-- - -->".repeat(5000) + "</p>"
				+ "<div" + " a=1".repeat(20000) + ">";
		var parts = new LinkedList<BodyPart>();
		var part = new MimeBodyPart();
		part.setFileName("logo.png");
		parts.add(part);
		var related = (MimeMultipart) SmtpStep.buildContent(text + "<img src='cid:logo.png'>", HTML, parts);
		assertEquals(text + "<img src='cid:" + part.getContentID().replaceAll("[<>]", "") + "'>", related.getBodyPart(0).getContent());
	}

	private void assertUnchanged(String contentType, String text, String... filenames) throws Exception {
		var mixed = send(contentType, text, filenames);
		assertType("multipart/mixed", mixed);
		assertEquals(text, filenames.length + 1, mixed.getCount());
		assertEquals(text, mixed.getBodyPart(0).getContent());
		for (int i = 0; i < filenames.length; i++) {
			assertAttached(filenames[i], mixed.getBodyPart(i + 1));
		}
	}

	private static void assertType(String type, MimeMultipart multipart) {
		assertTrue(multipart.getContentType(), multipart.getContentType().startsWith(type));
	}

	private static void assertRelated(MimeMultipart multipart, int count) throws Exception {
		assertType("multipart/related", multipart);
		assertEquals("text/html", new ContentType(multipart.getContentType()).getParameter("type"));
		assertEquals(count, multipart.getCount());
	}

	/** Gives the identifier of the image, without its brackets. */
	private static String assertInline(String filename, BodyPart part) throws Exception {
		var id = ((MimeBodyPart) part).getContentID();
		assertTrue(id, id.matches("<[\\w-]+@[\\w-]+>"));
		assertEquals(Part.INLINE, part.getDisposition());
		assertEquals(filename, part.getFileName());
		assertArrayEquals(LOGO, part.getInputStream().readAllBytes());
		return id.substring(1, id.length() - 1);
	}

	private static void assertAttached(String filename, BodyPart part) throws Exception {
		assertNull(((MimeBodyPart) part).getContentID());
		assertEquals(Part.ATTACHMENT, part.getDisposition());
		assertEquals(filename, part.getFileName());
		assertArrayEquals(LOGO, part.getInputStream().readAllBytes());
	}

	/** Sends the mail with the step to a local SMTP server, and reads what this server received. */
	private MimeMultipart send(String contentType, String text, String... filenames) throws Exception {
		var parts = new LinkedList<BodyPart>();
		for (var filename : filenames) {
			var file = new File(folder.getRoot(), filename);
			Files.write(file.toPath(), LOGO);
			var part = new MimeBodyPart();
			part.attachFile(file);
			part.setFileName(filename);
			parts.add(part);
		}
		try (var server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
			server.setSoTimeout(10000);
			var received = CompletableFuture.supplyAsync(() -> receive(server));
			var step = new SmtpStep();
			step.setSmtpServer(server.getInetAddress().getHostAddress());
			step.setSmtpPort(Integer.toString(server.getLocalPort()));
			set(step, "sSender", "sender@example.org");
			set(step, "sRecipients", "recipient@example.org");
			set(step, "sSubject", "Test");
			set(step, "sMessageText", text);
			set(step, "sContentType", contentType);
			set(step, "bodyParts", parts);
			var sendMess = SmtpStep.class.getDeclaredMethod("sendMess");
			sendMess.setAccessible(true);
			sendMess.invoke(step);
			var mail = received.get(20, TimeUnit.SECONDS).getBytes(StandardCharsets.ISO_8859_1);
			var message = new MimeMessage(Session.getInstance(new java.util.Properties()), new ByteArrayInputStream(mail));
			return (MimeMultipart) message.getContent();
		}
	}

	private static void set(SmtpStep step, String name, Object value) throws Exception {
		var field = SmtpStep.class.getDeclaredField(name);
		field.setAccessible(true);
		field.set(step, value);
	}

	private static String receive(ServerSocket server) {
		try (var socket = server.accept()) {
			socket.setSoTimeout(10000);
			var in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.ISO_8859_1));
			var out = socket.getOutputStream();
			out.write("220 test\r\n".getBytes());
			var mail = new StringBuilder();
			for (var line = in.readLine(); line != null; line = in.readLine()) {
				var answer = "250 ok\r\n";
				if (line.equals("DATA")) {
					out.write("354 go\r\n".getBytes());
					for (line = in.readLine(); !line.equals("."); line = in.readLine()) {
						mail.append(line.startsWith("..") ? line.substring(1) : line).append("\r\n");
					}
				} else if (line.equals("QUIT")) {
					out.write("221 bye\r\n".getBytes());
					break;
				}
				out.write(answer.getBytes());
			}
			return mail.toString();
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}
}
