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

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.text.DateFormat;
import java.text.ParsePosition;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.log4j.FileAppender;
import org.apache.log4j.bridge.AppenderAdapter;
import org.apache.logging.log4j.core.Appender;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractOutputStreamAppender;
import org.apache.logging.log4j.core.appender.rolling.RollingFileManager;

import com.twinsoft.convertigo.engine.Engine;

/**
 * The lines of the log files between two dates, whatever the roll-overs during the reading. The files that log4j can still
 * rename are opened as soon as they are listed, and recognized by their identity after that. At the end of the current log
 * file, the directory is listed again if this file was rolled over: the files that were not there before are read next.
 */
class TemporalInputStream extends InputStream {
	/** A file to read: open if log4j can still rename it. The end is -1 to read all its lines. */
	private record Part(File file, LogFile open, long start, long end) {
	}

	private final static int NO_INDEX = Integer.MAX_VALUE;
	private final static int MAX_ROLLOVERS = 20;
	private final static Pattern rolled_index = Pattern.compile(".*\\.(\\d{1,9})");
	/** engine.log.10, engine.log.2, engine.log.1 */
	private final static Comparator<String> oldest_first = Comparator.comparingInt(TemporalInputStream::getRolloverIndex).reversed()
			.thenComparing(Comparator.naturalOrder());
	private final static Pattern split_dot = Pattern.compile("\\.");
	private ParsePosition date_position = new ParsePosition(0);
	private DateFormat date_format;
	private int date_offset;
	private final Matcher is_ts;
	private final Matcher is_ori;
	private final static int BUF_SIZE = 60;
	private final byte [] b = new byte[BUF_SIZE];
	private String encoding;
	private final File directory;
	private final File basefile;
	private final Date date_start;
	private final Date date_end;
	private final Deque<Part> parts = new ArrayDeque<Part>();
	private LogFile current;
	private long current_end = -1;
	private long lines_end = 0;
	private boolean start_found = false;
	private boolean end_found = false;
	/** the names, if final, or else the identities of the files of the last listing */
	private Set<Object> known;

	TemporalInputStream(File directory, String base_file, DateFormat date_format, int date_offset, Date date_start, Date date_end, String encoding) throws IOException {
		if (date_start.compareTo(date_end) >= 0) {
			throw new IllegalArgumentException("date_start must be less than date_end");
		}

		this.date_format = date_format;
		this.date_offset = date_offset;
		this.date_start = new Date(date_start.getTime());
		this.date_end = new Date(date_end.getTime());

		{
			String[] split = split_dot.split(base_file);
			this.is_ori = Pattern.compile("(" + split[0] + ")(\\." + split[1] + ")\\..*").matcher("");
			this.is_ts = Pattern.compile(split[0] + "\\.([\\w]*)\\.([\\w]*)\\." + split[1]).matcher("");
		}

		this.encoding = encoding;
		this.directory = directory;
		basefile = new File(directory, base_file).getAbsoluteFile();
		try {
			addNewFiles();
		} catch (IOException | RuntimeException e) {
			close();
			throw e;
		}
	}

	@Override
	public int read() throws IOException {
		byte[] b = new byte[1];
		int n = read(b, 0, 1);
		return n == -1 ? -1 : b[0] & 0xff;
	}

	@Override
	public int read(byte[] b, int off, int len) throws IOException {
		if (len <= 0) {
			return 0;
		}
		while (true) {
			int n = current == null ? -1 : readCurrent(b, off, len);
			if (n > 0) {
				return n;
			}
			if (!parts.isEmpty()) {
				openNext();
			} else if (end_found || isCurrentLog() || !addNewFiles()) {
				return -1;
			}
			// the current file can have new lines, written after its last reading and before its roll-over: read it again
		}
	}

	private int readCurrent(byte[] b, int off, int len) throws IOException {
		long position = current.getFilePointer();
		long end = current_end;
		if (end == -1 && parts.isEmpty()) {
			// log4j can still write to this file: leave the line that it did not finish
			if (position >= lines_end) {
				lines_end = current.findLinesEnd(position);
			}
			end = lines_end;
		}
		if (end != -1) {
			len = (int) Math.min(len, end - position);
		}
		if (len <= 0) {
			return -1;
		}
		try {
			return current.read(b, off, len);
		} catch (IOException e1) {
			Engine.logEngine.info("Failed to read log: " + current.getFile().getName() + " position=" + position, e1);
			try {
				return current.read(b, off, len);
			} catch (IOException e2) {
				Engine.logEngine.info("Failed the retry to read log: " + current.getFile().getName() + " position=" + position, e2);
				return -1;
			}
		}
	}

	private void openNext() throws IOException {
		if (current != null) {
			current.close();
			current = null;
		}
		Part part = parts.remove();
		try {
			current = part.open() != null ? part.open() : new LogFile(part.file());
			current.seek(part.start());
			current_end = part.end();
			lines_end = 0;
		} catch (NoSuchFileException e) {
			Engine.logAdmin.debug("Skip missing log file: " + part.file().getName());
		}
	}

	private boolean isCurrentLog() throws IOException {
		try {
			return current != null && current.getIdentity() != null && current.getIdentity().equals(LogFile.identify(basefile));
		} catch (NoSuchFileException e) {
			return false;
		}
	}

	/** adds the files that were not in the previous listing, from the oldest to the newest */
	private boolean addNewFiles() throws IOException {
		int count = parts.size();
		Set<Object> listed = new HashSet<Object>();
		List<LogFile> opened = new ArrayList<LogFile>();
		boolean complete = false;
		try {
			String[] names;
			synchronized (getRolloverLock()) {
				names = directory.list();
				if (names == null) {
					names = new String[0];
				}
				String[] rolled = Arrays.stream(names).filter(name -> is_ori.reset(name).matches()).sorted(oldest_first).toArray(String[]::new);
				for (String name : rolled) {
					open(new File(directory, name), opened);
				}
				open(basefile, opened);
			}
			Arrays.sort(names);
			for (String name : names) {
				if (is_ts.reset(name).matches()) {
					Date first_date = parseName(1);
					Date last_date = parseName(2);
					File file = new File(directory, name);
					boolean isNew = isNew(name, file);
					listed.add(name);
					if (isNew) {
						addFile(file, null, first_date, last_date);
					}
				}
			}
			boolean canRename = true;
			for (LogFile file : List.copyOf(opened)) {
				LogFile.Identity identity = file.getIdentity();
				if (identity == null) {
					continue; // no complete line yet: it is a new file of the next listing
				}
				Date first_date = null;
				Date last_date = null;
				File renamed = null;
				if (!isBase(file)) {
					first_date = findFirstDate(file);
					last_date = first_date == null ? null : findLastDate(file);
					if (canRename && last_date != null) {
						renamed = renameFile(file, first_date, last_date);
						canRename = renamed != null; // never before an older one, to keep the order
					}
				}
				listed.add(renamed == null ? identity : renamed.getName());
				if (known == null || !known.contains(identity)) {
					if (renamed != null) {
						addFile(renamed, null, first_date, last_date);
					} else if (addFile(file.getFile(), file, first_date, last_date)) {
						opened.remove(file);
					}
				}
			}
			complete = true;
		} finally {
			if (!complete && known != null) {
				listed.addAll(known);
			}
			known = listed;
			for (LogFile file : opened) {
				file.close();
			}
		}
		return parts.size() > count;
	}

	private static void open(File file, List<LogFile> opened) throws IOException {
		if (file.isFile()) {
			try {
				opened.add(new LogFile(file));
			} catch (NoSuchFileException e) {
				// removed by another program
			}
		}
	}

	private boolean isNew(String name, File file) throws IOException {
		if (known == null) {
			return true;
		}
		try {
			// a new name can be the one of a file already listed before its renaming
			return !known.contains(name) && !known.contains(LogFile.identify(file));
		} catch (NoSuchFileException e) {
			return false;
		}
	}

	private boolean isBase(LogFile file) {
		return file.getFile().getName().equals(basefile.getName());
	}

	private Date parseName(int group) {
		return new Date(Long.parseLong(is_ts.group(group), Character.MAX_RADIX));
	}

	/** @return false if the file has no line between the dates */
	private boolean addFile(File file, LogFile open, Date first_date, Date last_date) throws IOException {
		boolean isBase = open != null && isBase(open);
		long lines = 0;
		if (isBase) {
			// in this order: a line written meanwhile is after this position, or before the last date
			lines = open.findLinesEnd(0);
			last_date = findLastDate(open);
		} else if (last_date == null) {
			return false;
		}
		if (end_found || first_date != null && date_end.before(first_date)) {
			return false;
		}
		long start = 0;
		if (!start_found) {
			start = last_date == null || date_start.after(last_date) ? -1 : findPosition(file, open, date_start);
			if (start == -1) {
				if (!isBase) {
					return false;
				}
				start = lines;
			}
			start_found = true;
		}
		long end = last_date == null || date_end.after(last_date) ? -1 : findPosition(file, open, date_end);
		end_found = end != -1;
		parts.add(new Part(file, open, start, end));
		return true;
	}

	@Override
	public void close() throws IOException {
		if (current != null) {
			current.close();
		}
		for (Part part : parts) {
			if (part.open() != null) {
				part.open().close();
			}
		}
	}

	/** @return the files still to read, by the date of their last line */
	public SortedMap<Date, File> getTimedFiles() {
		SortedMap<Date, File> map = new TreeMap<Date, File>();
		for (Part part : parts) {
			if (is_ts.reset(part.file().getName()).matches()) {
				map.put(parseName(2), part.file());
			}
		}
		return map;
	}

	/** @return -1 if the file is removed or has no line from this date: the end date of its name can be after its last line */
	private long findPosition(File file, LogFile open, Date date) throws IOException {
		if (open != null) {
			open.seek(0);
			return findPosition(open, date);
		}
		try (LogFile raf = new LogFile(file)) {
			return findPosition(raf, date);
		} catch (NoSuchFileException e) {
			return -1;
		}
	}

	private Date extractDate(LogFile raf) throws IOException {
		Date date = null;
		long pos = raf.getFilePointer();
		String line = readSubLine(raf);

		while (line != null && pos < Long.MAX_VALUE) {
			date = parseDate(line);

			if (date == null) {
				int c = goToNextLine(raf);
				pos = raf.getFilePointer();
				line = c != -1 ? readSubLine(raf) : null;
			} else {
				line = null;
			}
		}

		raf.seek(pos);

		return date;
	}

	private long findPosition(LogFile raf, Date date) throws IOException {
		Date cur_date = extractDate(raf);
		if (cur_date != null) {
			int compare = date.compareTo(cur_date);
			if (compare > 0) {
				long min = raf.getFilePointer();
				long max = raf.length();
				Date last_date = null;
				long last_pos = 0;
				date.setTime(date.getTime() - 1);
				try {
					while (cur_date != null && !cur_date.equals(last_date) && !cur_date.equals(date)) {
						last_date = cur_date;
						last_pos = raf.getFilePointer();
						long cur = min + ((max - min) / 2);
						raf.seek(cur);
						cur_date = extractDate(raf);
						if (cur_date == null || date.compareTo(cur_date) < 0) {
							max = cur;
						} else {
							min = cur;
						}
					}
				} finally {
					date.setTime(date.getTime() + 1);
				}

				if (cur_date != null && date.compareTo(cur_date) <= 0) {
					raf.seek(min);
					cur_date = extractDate(raf);
				}

				// Fix #1788 : 'Out of range Date' exception when start date is 2011-01-25 12:32 for log file of #1787
				// can find next cur_date but last_date is a valid candidate for the end date
				if (cur_date == null && last_date != null) {
					cur_date = last_date;
					raf.seek(last_pos);
				}
				while (cur_date != null && date.compareTo(cur_date) > 0) {
					raf.seek(raf.getFilePointer() + 1);
					cur_date = extractDate(raf);
				}
			}
			if (cur_date != null) {
				return raf.getFilePointer();
			}
		}
		return -1;
	}

	private Date parseDate(String line) throws IllegalArgumentException {
		date_position.setIndex(date_offset);
		return date_format.parse(line, date_position);
	}

	/** @return the renamed file, or null if it is not renamed: the next listing tries again */
	private File renameFile(LogFile file, Date first_date, Date last_date) {
		String name = file.getFile().getName();
		is_ori.reset(name).matches();
		String prefix = is_ori.group(1) + '.' + Long.toString(first_date.getTime(), Character.MAX_RADIX) + '.';
		String extension = is_ori.group(2);
		long end = last_date.getTime();
		int index = getRolloverIndex(name);
		try {
			synchronized (getRolloverLock()) {
				// each roll-over since the listing added 1 to the index
				for (int i = 0; i < MAX_ROLLOVERS; i++) {
					File source = index == NO_INDEX ? file.getFile() : new File(directory, basefile.getName() + '.' + (index + i));
					if (source.exists() && file.getIdentity().equals(LogFile.identify(source))) {
						File target;
						do {
							// two files can have the same dates: the last one ends later, to keep both in order
							target = new File(directory, prefix + Long.toString(end++, Character.MAX_RADIX) + extension);
						} while (target.exists());
						Files.move(source.toPath(), target.toPath());
						return target;
					}
				}
			}
		} catch (NoSuchFileException e) {
			// can happen while cleanup old files
		} catch (IOException e) {
			Engine.logAdmin.error("Rename " + file.getFile().getAbsolutePath() + " rename failed", e);
		}
		return null;
	}

	/** @return 2 for engine.log.2, NO_INDEX for the names without index */
	private static int getRolloverIndex(String name) {
		Matcher matcher = rolled_index.matcher(name);
		return matcher.matches() ? Integer.parseInt(matcher.group(1)) : NO_INDEX;
	}

	/** @return the monitor that log4j holds to write to the log file and to roll it over: keep it for a short time, without logging */
	private Object getRolloverLock() {
		if (org.apache.logging.log4j.LogManager.getContext(false) instanceof LoggerContext context) {
			for (Appender appender : context.getConfiguration().getAppenders().values()) {
				if (appender instanceof AbstractOutputStreamAppender<?> output && output.getManager() instanceof RollingFileManager manager
						&& isBasefile(manager.getFileName())) {
					return manager;
				}
				if (appender instanceof AppenderAdapter.Adapter adapter && adapter.getAppender() instanceof FileAppender file && isBasefile(file.getFile())) {
					return file; // an appender of log4j 1, not converted
				}
			}
		}
		return TemporalInputStream.class;
	}

	private boolean isBasefile(String name) {
		return name != null && basefile.equals(new File(name).getAbsoluteFile());
	}

	private Date findFirstDate(LogFile raf) throws IOException {
		Date date = null;

		while (date == null && raf.getFilePointer() < raf.length()) {
			date = parseDate(raf);

			if (date == null) {
				goToNextLine(raf);
			}
		}

		return date;
	}

	private Date findLastDate(LogFile raf) throws IOException {
		Date date = null;
		long pos = raf.length() - 2;

		while (date == null && pos > 0) {
			do {
				raf.seek(pos);
				--pos;
			} while (raf.read() != 10 && pos > 0); // '\n'
			if (pos <= 0) {
				raf.seek(0);
			}
			date = parseDate(raf);
		}

		return date;
	}

	private int goToNextLine(LogFile raf) throws IOException {
		boolean keepReading = true;
		int c = -1;

		while (keepReading) {
			switch (c = raf.read()) {
			case -1:
			case 10:
				keepReading = false;
				break;
			case 13:
				keepReading = false;
				long cur = raf.getFilePointer();
				if ((raf.read()) != 10) {
					raf.seek(cur);
				}
				break;
			default:
			}
		}

		return c;
	}

	private String readSubLine(LogFile raf) throws IOException {
		long p = raf.getFilePointer();
		int r = raf.read(b, 0, b.length);
		if (r < 0) {
			return null;
		}
		for (int i = 0; i < r; i++) {
			if (b[i] == 10) { /* \n */
				r = i;
				raf.seek(p + r);
			}
		}
		return new String(b, 0, r, encoding);
	}

	private Date parseDate(LogFile raf) throws IOException {
		return parseDate(readSubLine(raf));
	}
}
