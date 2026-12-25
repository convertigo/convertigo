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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedList;
import java.util.List;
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

class TemporalInputStream extends InputStream {
	private final static int NO_INDEX = Integer.MAX_VALUE;
	private final static int MAX_ROLLOVERS = 20;
	private final static Pattern rolled_index = Pattern.compile(".*\\.(\\d{1,9})");
	/** engine.log.10, engine.log.2, engine.log.1 */
	private final static Comparator<String> oldest_first = Comparator.comparingInt(TemporalInputStream::getRolloverIndex).reversed()
			.thenComparing(Comparator.naturalOrder());
	private final static Pattern split_dot = Pattern.compile("\\.");
	private ParsePosition date_position = new ParsePosition(0);
	private long position_start = -1;
	private long position_end = 0;
	private UnifiedInputStream is;
	private DateFormat date_format;
	private int date_offset;
	private final Matcher is_ts;
	private final Matcher is_ori;
	private final List<File> files;
	private final List<Long> fileLengths;
	private final static int BUF_SIZE = 60;
	private final byte [] b = new byte[BUF_SIZE];
	private String encoding;
	private final File directory;
	private final File basefile;

	TemporalInputStream(File directory, String base_file, DateFormat date_format, int date_offset, Date date_start, Date date_end, String encoding) throws IOException {
		if (date_start.compareTo(date_end) >= 0) {
			throw new IllegalArgumentException("date_start must be less than date_end");
		}

		this.date_format = date_format;
		if (date_format.isLenient()) {
			this.date_format.setLenient(false); // see #1567, date_format need to be strict
		}

		this.date_offset = date_offset;
		files = new LinkedList<File>();
		fileLengths = new LinkedList<Long>();
		boolean end_finded = false;

		{
			String[] split = split_dot.split(base_file);
			this.is_ori = Pattern.compile("(" + split[0] + ")(\\." + split[1] + ")\\..*").matcher("");
			this.is_ts = Pattern.compile(split[0] + "\\.([\\w]*)\\.([\\w]*)\\." + split[1]).matcher("");
		}

		this.encoding = encoding;
		this.directory = directory;
		basefile = new File(directory, base_file).getAbsoluteFile();
		renameFiles();

		String [] filenames = directory.list();
		Arrays.sort(filenames);

		for (String filename : filenames) {
			is_ts.reset(filename);
			if (is_ts.matches() && is_ts.groupCount() == 2) {
				Date file_date_end = new Date(Long.parseLong(is_ts.group(2), Character.MAX_RADIX));
				File file = new File(directory, filename);
				long fileLength = file.length();
				if (position_start == -1) {
					if (date_start.compareTo(file_date_end) <= 0) {
						position_start = findPosition(file, date_start);
					}
				}
				if (position_start != -1) {
					Date file_date_start = new Date(Long.parseLong(is_ts.group(1), Character.MAX_RADIX));
					if (date_end.compareTo(file_date_start) >= 0) {
						files.add(file);
						fileLengths.add(fileLength);
						if (date_end.compareTo(file_date_end) <= 0) {
							position_end += findPosition(file, date_end);
							end_finded = true;
							break;
						} else {
							position_end += fileLength;
						}
					}
				}
			}
		}

		if (position_start == -1) {
			try {
				position_start = findPosition(basefile, date_start);
			} catch (Exception e) {
				position_start = basefile.length();
			}
		}
		if (!end_finded) {
			files.add(basefile);
			fileLengths.add(basefile.length());
			try {
				position_end += findPosition(basefile, date_end);
			} catch(Exception e) {
				position_end = -1;
			}
		}

		is = new UnifiedInputStream(files, fileLengths, basefile);
		is.skip(position_start);
	}

	@Override
	public int read() throws IOException {
		byte[] b = new byte[1];
		int n = read(b, 0, 1);
		return n == -1 ? -1 : b[0] & 0xff;
	}

	@Override
	public int available() throws IOException {
		if (position_end != -1) {
			return (int) (position_end - is.getPointer());
		} else {
			return is.available();
		}
	}

	@Override
	public void close() throws IOException {
		is.close();
	}

	@Override
	public boolean markSupported() {
		return false;
	}

	@Override
	public int read(byte[] b, int off, int len) throws IOException {
		long available = position_end == -1 ? available() : position_end - is.getPointer();
		if (len > available) {
			len = (int) Math.min(Integer.MAX_VALUE, available);
		}
		if (len <= 0) {
			return -1;
		} else {
			return is.read(b, off, len, position_end);
		}
	}

	@Override
	public long skip(long n) throws IOException {
		return is.skip(n);
	}

	@Override
	public synchronized void reset() throws IOException {
		is.reset();
		long toSkip = position_start - is.getPointer();
		if (toSkip > 0) {
			is.skip(toSkip);
		}
	}

	public SortedMap<Date, File> getTimedFiles() {
		SortedMap<Date, File> map = new TreeMap<Date, File>();
		for (File file : files) {
			is_ts.reset(file.getName());
			if (is_ts.matches() && is_ts.groupCount() == 2) {
				Date file_date_end = new Date(Long.parseLong(is_ts.group(2), Character.MAX_RADIX));
				map.put(file_date_end, file);
			}
		}
		return map;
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

	private long findPosition(File file, Date date) throws IOException {
		LogFile raf = new LogFile(file);

		try {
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

					if (cur_date != null && date.compareTo(cur_date) < 0) {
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
			throw new IOException("Out of range Date");
		} finally {
			raf.close();
		}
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

	private void renameFiles() throws IOException {
		List<LogFile> opened = new ArrayList<LogFile>();
		try {
			synchronized (getRolloverLock()) {
				String[] names = directory.list((dir, name) -> is_ori.reset(name).matches());
				if (names == null) {
					return;
				}
				Arrays.sort(names, oldest_first);
				for (String name : names) {
					open(new File(directory, name), opened);
				}
			}
			for (LogFile file : opened) {
				Date first_date = findFirstDate(file);
				Date last_date = first_date == null ? null : findLastDate(file);
				if (file.getIdentity() != null && last_date != null && renameFile(file, first_date, last_date) == null) {
					break; // never before an older one, to keep the order
				}
			}
		} finally {
			for (LogFile file : opened) {
				file.close();
			}
		}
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
}
