/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation; either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY
 * or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public
 * License for more details: <http://www.gnu.org/licenses/>.
 */

package com.twinsoft.convertigo.engine;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import java.net.Authenticator;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.URI;

import org.apache.commons.httpclient.HostConfiguration;
import org.apache.commons.httpclient.HttpState;
import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.twinsoft.convertigo.engine.EnginePropertiesManager.PropertyName;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.ProxyMethod;
import com.twinsoft.convertigo.engine.EnginePropertiesManager.ProxyMode;

/** Hosts reached without the proxy, for the Java connections (git among them) and for the HTTP connector. */
public class ProxyExclusionsTest {
	private Engine previous;
	private ProxySelector previousSelector;
	private Authenticator previousAuthenticator;
	private ProxyManager manager;

	@Before
	public void setUp() throws Exception {
		previous = Engine.theApp;
		previousSelector = ProxySelector.getDefault();
		previousAuthenticator = Authenticator.getDefault();
		Engine.logEngine = Engine.logProxyManager = Logger.getLogger("proxy-exclusions-test");
		EnginePropertiesManager.initProperties();
		Engine.theApp = null;
		manager = new ProxyManager();
		manager.init();
		manager.proxyMode = ProxyMode.manual;
		manager.proxyMethod = ProxyMethod.anonymous;
		manager.setProxyServer("proxy.invalid");
		manager.setProxyPort(3128);
	}

	@After
	public void tearDown() throws Exception {
		ProxySelector.setDefault(previousSelector);
		Authenticator.setDefault(previousAuthenticator);
		Engine.theApp = previous;
		EnginePropertiesManager.unload();
	}

	@Test
	public void emptyEntryExcludesNoHost() throws Exception {
		for (String list : new String[] {"", " ", ",", " , ", "a.invalid,,b.invalid", ",a.invalid", "a.invalid, ,b.invalid"}) {
			manager.setBypassDomains(list);
			assertProxied(true, "service.invalid", list);
		}
	}

	@Test
	public void entryIsReadWithoutItsSpaces() throws Exception {
		manager.setBypassDomains("a.invalid, b.invalid ,,c.invalid");
		assertArrayEquals(new String[] {"a.invalid", "b.invalid", "c.invalid"}, manager.getBypassDomains());
		for (String host : manager.getBypassDomains()) {
			assertProxied(false, host, manager.bypassDomains);
		}
	}

	@Test
	public void defaultListExcludesTheLocalHost() throws Exception {
		manager.setBypassDomains(PropertyName.PROXY_SETTINGS_BY_PASS_DOMAINS.getDefaultValue());
		assertArrayEquals(new String[] {"localhost", "127.0.0.1"}, manager.getBypassDomains());
		assertProxied(false, "localhost", "default");
		assertProxied(false, "127.0.0.1", "default");
		assertProxied(true, "service.invalid", "default");
	}

	private void assertProxied(boolean expected, String host, String list) throws Exception {
		var uri = new URI("https://" + host + "/project.git");
		var proxy = ProxySelector.getDefault().select(uri).get(0);
		assertEquals("Java connection to " + host + " with [" + list + "]", expected, proxy != Proxy.NO_PROXY);
		var configuration = new HostConfiguration();
		manager.setProxy(configuration, new HttpState(), uri.toURL());
		assertEquals("HTTP connector to " + host + " with [" + list + "]", expected, configuration.getProxyHost() != null);
	}
}
