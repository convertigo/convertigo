package com.twinsoft.convertigo.engine.util;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;

import org.junit.Test;

public class NetworkUtilsTest {

	@Test
	public void aPortUsedOnALoopbackAddressIsNotAvailable() throws Exception {
		for (var address : NetworkInterface.networkInterfaces().flatMap(NetworkInterface::inetAddresses)
				.filter(InetAddress::isLoopbackAddress).toList()) {
			int port;
			try (var server = new ServerSocket(0, 1, address)) {
				port = server.getLocalPort();
				assertFalse(address + " is in use", NetworkUtils.available(port));
			}
			assertTrue(address + " is free", NetworkUtils.available(port));
		}
	}

	@Test
	public void aPortUsedOnEveryAddressIsNotAvailable() throws Exception {
		try (var server = new ServerSocket(0)) {
			assertFalse(NetworkUtils.available(server.getLocalPort()));
		}
	}
}
