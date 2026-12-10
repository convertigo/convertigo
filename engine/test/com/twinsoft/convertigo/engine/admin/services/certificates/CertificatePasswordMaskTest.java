/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 */
package com.twinsoft.convertigo.engine.admin.services.certificates;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Comparator;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import com.twinsoft.convertigo.engine.CertificateManager;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EnginePropertiesManager;
import com.twinsoft.convertigo.engine.util.Crypto2;
import com.twinsoft.convertigo.engine.util.PropertiesUtils;

/**
 * The certificate list masks the stored passwords, and the configuration keeps the stored password when the mask is
 * sent back, as the administration console does when another field of the certificate changes.
 */
public class CertificatePasswordMaskTest {
	private static final String STORE = "store.p12";
	private static final String PASSWORD = "store-secret";

	private String previousCertificatesPath;
	private Path certificates;

	@BeforeClass public static void configure() throws Exception {
		Engine.logAdmin = org.apache.log4j.Logger.getLogger("certificate-password-mask-test");
		Engine.logCertificateManager = Engine.logAdmin;
		EnginePropertiesManager.initProperties();
	}

	@Before public void store() throws Exception {
		previousCertificatesPath = Engine.CERTIFICATES_PATH;
		certificates = Files.createTempDirectory("convertigo-certificates-test-");
		Engine.CERTIFICATES_PATH = certificates.toString();
		var keyStore = KeyStore.getInstance("PKCS12");
		keyStore.load(null, null);
		try (var output = Files.newOutputStream(certificates.resolve(STORE))) {
			keyStore.store(output, PASSWORD.toCharArray());
		}
		Files.writeString(certificates.resolve(CertificateManager.STORES_PROPERTIES_FILE_NAME.substring(1)), "");
		configure(PASSWORD);
	}

	@After public void reset() throws Exception {
		Engine.CERTIFICATES_PATH = previousCertificatesPath;
		try (var paths = Files.walk(certificates)) {
			for (var path : paths.sorted(Comparator.reverseOrder()).toList()) {
				Files.deleteIfExists(path);
			}
		}
	}

	@Test public void listMasksTheStoredPassword() throws Exception {
		var certificate = listed();
		assertEquals(CertificateManager.MASKED_PASSWORD, certificate.getAttribute("password"));
		assertEquals("true", certificate.getAttribute("validPass"));
	}

	@Test public void maskSentBackKeepsTheStoredPassword() throws Exception {
		configure(CertificateManager.MASKED_PASSWORD);
		assertEquals(PASSWORD, stored());
		assertEquals("true", listed().getAttribute("validPass"));
	}

	@Test public void newPasswordReplacesTheStoredOne() throws Exception {
		configure("other");
		assertEquals("other", stored());
		assertEquals("false", listed().getAttribute("validPass"));
	}

	@Test public void undecipherablePasswordStaysListedAndMasked() throws Exception {
		// a password ciphered with another passphrase, as after a change of the crypto passphrase
		var properties = PropertiesUtils.load(new File(Engine.CERTIFICATES_PATH + CertificateManager.STORES_PROPERTIES_FILE_NAME));
		var undecipherable = Crypto2.encodeToHexString("previous-passphrase", PASSWORD);
		assertNull(Crypto2.decodeFromHexString(undecipherable));
		properties.setProperty(STORE, undecipherable);
		PropertiesUtils.store(properties, new File(Engine.CERTIFICATES_PATH + CertificateManager.STORES_PROPERTIES_FILE_NAME));

		var certificate = listed();
		assertEquals(STORE, certificate.getAttribute("name"));
		assertEquals(CertificateManager.MASKED_PASSWORD, certificate.getAttribute("password"));
		assertEquals("false", certificate.getAttribute("validPass"));
	}

	private void configure(String password) throws Exception {
		new Configure().getServiceResult(request(Map.of("name_0", STORE, "pwd_0", password, "type_0", "server", "group_0", "")), document());
	}

	private Element listed() throws Exception {
		var document = document();
		new List().getServiceResult(request(Map.of()), document);
		return (Element) document.getElementsByTagName("certificate").item(0);
	}

	private String stored() throws Exception {
		var properties = PropertiesUtils.load(new File(Engine.CERTIFICATES_PATH + CertificateManager.STORES_PROPERTIES_FILE_NAME));
		return Crypto2.decodeFromHexString(properties.getProperty(STORE));
	}

	private static Document document() throws Exception {
		var document = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
		document.appendChild(document.createElement("admin"));
		return document;
	}

	private static HttpServletRequest request(Map<String, String> parameters) {
		return (HttpServletRequest) Proxy.newProxyInstance(CertificatePasswordMaskTest.class.getClassLoader(),
				new Class<?>[] { HttpServletRequest.class }, (proxy, method, args) -> switch (method.getName()) {
					case "getParameter" -> parameters.get(args[0]);
					case "hashCode" -> System.identityHashCode(proxy);
					case "equals" -> proxy == args[0];
					default -> null;
				});
	}
}
