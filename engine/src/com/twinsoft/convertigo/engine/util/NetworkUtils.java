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

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.util.List;
import java.util.Set;

public class NetworkUtils {
	private static final List<InetAddress> LOOPBACK_ADDRESSES = loopbackAddresses();

	/** 127.0.0.1 and ::1, when the machine and the JVM use them. */
	private static List<InetAddress> loopbackAddresses() {
		try (var interfaces = NetworkInterface.networkInterfaces()) {
			return interfaces.flatMap(NetworkInterface::inetAddresses).filter(InetAddress::isLoopbackAddress).toList();
		} catch (IOException e) {
			return List.of(InetAddress.getLoopbackAddress());
		}
	}

	public static boolean available(int port) {
		// macOS lets a wildcard socket use the port of a server that only listens on a loopback address
		for (var address : LOOPBACK_ADDRESSES) {
			try (var loopback = new ServerSocket(port, 1, address)) {
				loopback.getLocalPort();
			} catch (IOException e) {
				return false;
			}
		}
		ServerSocket ss = null;
		DatagramSocket ds = null;
		try {
			ss = new ServerSocket(port);
			ss.setReuseAddress(true);
			ds = new DatagramSocket(port);
			ds.setReuseAddress(true);
			return true;
		} catch (IOException e) {
		} finally {
			if (ds != null) {
				ds.close();
			}

			if (ss != null) {
				try {
					ss.close();
				} catch (IOException e) {
					/* should not be thrown */
				}
			}
		}

		return false;
	}

	public static int nextAvailable(int port, Set<Integer> usedport) {
		while (usedport.contains(port) || !available(port)) {
			port++;
		};
		usedport.add(port);
		return port;
	}

	public static int nextAvailable(int port) {
		while (!available(port)) {
			port++;
		};
		return port;
	}
}
