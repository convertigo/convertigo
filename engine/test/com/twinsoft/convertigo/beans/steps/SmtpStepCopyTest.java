/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.beans.steps;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;

import java.util.List;

import javax.mail.BodyPart;
import javax.mail.Multipart;
import javax.mail.Session;
import javax.mail.internet.MimeBodyPart;
import javax.mail.internet.MimeMessage;

import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.twinsoft.convertigo.engine.Engine;

/** Each execution of the step works on a copy of it, that has its own attachments. */
public class SmtpStepCopyTest {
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
	public void eachCopyHasItsOwnAttachments() throws Exception {
		var step = new SmtpStep();
		// a sequence is cloned for a request, then its step is copied to be executed
		var first = step.clone().copy();
		var second = step.clone().copy();
		assertNotSame(attachments(first), attachments(second));
		assertNotSame(attachments(first), attachments(first.copy()));

		// the second execution prepares its mail before the first one builds its own
		prepare(first, "first.txt");
		prepare(second, "second.txt");
		assertEquals("first.txt", attachmentOfTheMail(first));
		assertEquals("second.txt", attachmentOfTheMail(second));
	}

	private static void prepare(SmtpStep step, String filename) throws Exception {
		set(step, "sSender", "sender@example.org");
		set(step, "sRecipients", "recipient@example.org");
		set(step, "sSubject", "Test");
		set(step, "sMessageText", "Text");
		set(step, "sContentType", "text/plain; charset=UTF-8");
		var part = new MimeBodyPart();
		part.setText(filename);
		part.setFileName(filename);
		attachments(step).clear();
		attachments(step).add(part);
	}

	private static String attachmentOfTheMail(SmtpStep step) throws Exception {
		var buildMail = SmtpStep.class.getDeclaredMethod("buildMail", MimeMessage.class);
		buildMail.setAccessible(true);
		var mail = (MimeMessage) buildMail.invoke(step, new MimeMessage(Session.getInstance(new java.util.Properties())));
		var content = (Multipart) mail.getContent();
		assertEquals(2, content.getCount());
		return content.getBodyPart(1).getFileName();
	}

	@SuppressWarnings("unchecked")
	private static List<BodyPart> attachments(SmtpStep step) throws Exception {
		var field = SmtpStep.class.getDeclaredField("bodyParts");
		field.setAccessible(true);
		return (List<BodyPart>) field.get(step);
	}

	private static void set(SmtpStep step, String name, Object value) throws Exception {
		var field = SmtpStep.class.getDeclaredField(name);
		field.setAccessible(true);
		field.set(step, value);
	}
}
