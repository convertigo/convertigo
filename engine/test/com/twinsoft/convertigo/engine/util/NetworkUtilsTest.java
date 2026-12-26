package com.twinsoft.convertigo.engine.util;

import static org.junit.Assert.assertFalse;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;

import org.junit.Test;

public class NetworkUtilsTest {

	@Test
	public void aPortUsedOnALoopbackAddressIsNotAvailable() throws Exception {
		for (var address : NetworkInterface.networkInterfaces().flatMap(NetworkInterface::inetAddresses)
				.filter(InetAddress::isLoopbackAddress).toList()) {
			// free for the TCP and UDP servers of the other addresses too
			int port = NetworkUtils.nextAvailable(20000);
			try (var server = new ServerSocket(port, 1, address)) {
				assertFalse(address + " is in use", NetworkUtils.available(port));
			}
		}
	}

	@Test
	public void aPortUsedOnEveryAddressIsNotAvailable() throws Exception {
		try (var server = new ServerSocket(0)) {
			assertFalse(NetworkUtils.available(server.getLocalPort()));
		}
	}
}
