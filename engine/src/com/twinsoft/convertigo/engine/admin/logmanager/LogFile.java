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

package com.twinsoft.convertigo.engine.admin.logmanager;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;

/** An open log file. Unlike RandomAccessFile, it lets the file be renamed on Windows while it is open. */
class LogFile implements Closeable {
	private static final int HEAD_SIZE = 512;

	/**
	 * What stays the same when the file is renamed: its key, null on Windows, and its first line, as a key can be used again
	 * after a removal.
	 */
	record Identity(Object key, String head) {
	}

	private final File file;
	private final SeekableByteChannel channel;
	private final ByteBuffer single = ByteBuffer.allocate(1);
	private final Identity identity;

	LogFile(File file) throws IOException {
		this.file = file;
		Path path = file.toPath();
		channel = Files.newByteChannel(path);
		try {
			String head = readHead();
			identity = head == null ? null : new Identity(Files.readAttributes(path, BasicFileAttributes.class).fileKey(), head);
		} catch (IOException | RuntimeException e) {
			channel.close();
			throw e;
		}
	}

	/** @return the file as it was named when it was opened */
	File getFile() {
		return file;
	}

	/** @return null as long as the file has no complete first line */
	Identity getIdentity() {
		return identity;
	}

	static Identity identify(File file) throws IOException {
		try (LogFile logFile = new LogFile(file)) {
			return logFile.identity;
		}
	}

	private String readHead() throws IOException {
		byte[] head = new byte[HEAD_SIZE];
		int length = 0;
		for (int n; length < HEAD_SIZE && (n = read(head, length, HEAD_SIZE - length)) > 0;) {
			length += n;
		}
		seek(0);
		for (int i = 0; i < length; i++) {
			if (head[i] == '\n') {
				return new String(head, 0, i, StandardCharsets.ISO_8859_1);
			}
		}
		return length < HEAD_SIZE ? null : new String(head, StandardCharsets.ISO_8859_1);
	}

	int read() throws IOException {
		single.clear();
		return read(single) < 1 ? -1 : single.get(0) & 0xff;
	}

	int read(byte[] b, int off, int len) throws IOException {
		return read(ByteBuffer.wrap(b, off, len));
	}

	private int read(ByteBuffer buffer) throws IOException {
		// an interrupted thread closes the channel, but the file can not be found by its name any more
		boolean interrupted = Thread.interrupted();
		try {
			return channel.read(buffer);
		} finally {
			if (interrupted) {
				Thread.currentThread().interrupt();
			}
		}
	}

	long getFilePointer() throws IOException {
		return channel.position();
	}

	void seek(long position) throws IOException {
		channel.position(position);
	}

	long length() throws IOException {
		return channel.size();
	}

	@Override
	public void close() throws IOException {
		channel.close();
	}
}
