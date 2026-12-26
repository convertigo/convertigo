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
import java.nio.file.AccessDeniedException;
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
	private final ByteBuffer buffer = ByteBuffer.allocate(8192).limit(0);
	private long buffered = 0;
	private long position = 0;
	private final Identity identity;

	LogFile(File file) throws IOException {
		this.file = file;
		Path path = file.toPath();
		channel = open(path);
		try {
			String head = readHead();
			identity = head == null ? null : new Identity(key(path), head);
		} catch (IOException | RuntimeException e) {
			channel.close();
			throw e;
		}
	}

	/** Not asked on Windows, which has none: the file can be removed since it was opened. */
	private static Object key(Path path) throws IOException {
		return File.separatorChar == '\\' ? null : Files.readAttributes(path, BasicFileAttributes.class).fileKey();
	}

	/** On Windows, a file being removed refuses to open for an instant, then is a missing one. */
	private static SeekableByteChannel open(Path path) throws IOException {
		for (int i = 0;; i++) {
			try {
				return Files.newByteChannel(path);
			} catch (AccessDeniedException e) {
				if (i == 5 || File.separatorChar != '\\') {
					throw e;
				}
				try {
					Thread.sleep(10);
				} catch (InterruptedException interrupted) {
					Thread.currentThread().interrupt();
					throw e;
				}
			}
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
		if (position < buffered || position >= buffered + buffer.limit()) {
			buffered = Math.max(0, position - buffer.capacity() / 2);
			channel.position(buffered);
			buffer.clear();
			while (buffer.position() <= position - buffered && read(buffer) > 0); // a shared file system can give less than asked
			buffer.flip();
			if (position >= buffered + buffer.limit()) {
				return -1;
			}
		}
		return buffer.get((int) (position++ - buffered)) & 0xff;
	}

	int read(byte[] b, int off, int len) throws IOException {
		channel.position(position);
		int n = read(ByteBuffer.wrap(b, off, len));
		position += Math.max(0, n);
		return n;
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

	/** @return the position after the last complete line, or the given one if there is none after it */
	long findLinesEnd(long from) throws IOException {
		long position = getFilePointer();
		try {
			byte[] b = new byte[8192];
			for (long end = length(); end > from;) {
				long start = Math.max(from, end - b.length);
				seek(start);
				for (int i = read(b, 0, (int) (end - start)) - 1; i >= 0; i--) {
					if (b[i] == '\n') {
						return start + i + 1;
					}
				}
				end = start;
			}
			return from;
		} finally {
			seek(position);
		}
	}

	long getFilePointer() throws IOException {
		return position;
	}

	void seek(long position) throws IOException {
		this.position = position;
	}

	long length() throws IOException {
		return channel.size();
	}

	@Override
	public void close() throws IOException {
		channel.close();
	}
}
