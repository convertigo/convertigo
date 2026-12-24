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

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.LineNumberReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import javax.xml.parsers.DocumentBuilderFactory;

import org.apache.commons.lang3.StringUtils;
import org.w3c.dom.Attr;
import org.w3c.dom.CDATASection;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

public class LegacyYamlConverter {
	private static final String inc = "  ";
	private static final String sep = ": ";
	private static final String fileMark = "🗏 ";
	private static final String READ_OPERATION = "Project YAML read";
	
	private static final String endLine = System.getProperty("line.separator");
	
	private static final String quotedAtLineStart = "-?:,[]{}#&*!|>'\"%@`";
	
	private static final int P_INDENT = 1;
	private static final int P_ARRAY  = 2;
	private static final int P_ATTR   = 3;
	private static final int P_TXT    = 4;
	private static final int P_CHILD  = 5;
	private static final int P_KEY    = 6;
	private static final int P_FILE   = 7;
	private static final int P_VALUE  = 8;
	private final String[] groups = new String[P_VALUE + 1];

	private StringBuilder sb;
	private LineNumberReader br;
	private String source;
	private Document doc;
	private String line = "";
	private String lastLine = null;
	private File subdir = null;
	private long readDepthLimit;
	private StringBuilder errors = new StringBuilder();
	
	private LegacyYamlConverter() {
		
	}
	
	/**
	 * Same as the regex (?:^(?:-|\\?|:|,|\\[|\\]|\\{|\\}|#|&|\\*|\\!|\\||>|'|"|%|@|`|\\\\s))|(?:: ) in MULTILINE mode,
	 * without its cost on long texts: an indicator (or a backslash followed by s) at the start of a line, or ": " anywhere.
	 */
	static boolean needsQuote(String txt) {
		int length = txt.length();
		boolean lineStart = true;
		for (int i = 0; i < length; i++) {
			char c = txt.charAt(i);
			boolean hasNext = i + 1 < length;
			if (lineStart && (quotedAtLineStart.indexOf(c) != -1 || (c == '\\' && hasNext && txt.charAt(i + 1) == 's'))) {
				return true;
			}
			if (c == ':' && hasNext && txt.charAt(i + 1) == ' ') {
				return true;
			}
			lineStart = c == '\n' || c == '\r' || c == '\u0085' || c == '\u2028' || c == '\u2029';
		}
		return false;
	}

	private void writeYamlText(String indent, String txt) {
		txt = txt.replace("\r", "");
		if (txt.isEmpty()) {
			txt = "''";
		} else if (needsQuote(txt) || txt.startsWith("\n") || (txt.startsWith(fileMark) && txt.indexOf('\n') == -1)) {
			// The reader drops the empty lines before a text without quotes, and takes a file mark after a key for a reference.
			txt = '\'' + txt.replace("'", "''") + '\'';
		}
		
		int end = txt.indexOf('\n');
		if (end != -1) {
			int start = 0;
			sb.append("|");
			do {
				sb.append(endLine).append(indent).append(txt, start, end);
				start = end + 1;
			} while ((end = txt.indexOf('\n', start)) != -1);
			sb.append(endLine).append(indent).append(txt, start, txt.length());
		} else {
			sb.append(txt);
		}
	}
	
	private void writeYamlElement(String indent, Element element, boolean inArray, Set<File> existingFiles) throws IOException {
		String nextIndent = indent + inc;
		String txtIndent = nextIndent;
		StringBuilder sbSaved = this.sb;
		
		boolean isBean = (element.hasAttribute("yaml_key") || element.hasAttribute("yaml_attr")) && element.getTagName().equals("bean");
		
		String key = isBean ?
				(element.hasAttribute("yaml_key") ?
				'↓' + element.getAttribute("yaml_key") :
				'↑' + element.getAttribute("yaml_attr")
			):element.getTagName();
		sb.append(indent).append(inArray ? "- " : "").append(key).append(sep);

		String yamlFile = element.getAttribute("yaml_file");
		File subfile = null;
		if (subdir != null && StringUtils.isNotBlank(yamlFile)) {
			subfile = new File(subdir, yamlFile);
			subfile.getParentFile().mkdirs();
			this.sb = new StringBuilder();
			nextIndent = txtIndent = "";
		}
		
		int len = sb.length();
		
		String entryIndent = nextIndent + inc;
		if (inArray) {
			txtIndent = entryIndent;
		}
		
		NamedNodeMap attributes = element.getAttributes();
		int attributesLength = attributes.getLength();
		for (int i = 0; i < attributesLength; i++) {
			Attr attr = (Attr) attributes.item(i);
			String name = attr.getName();
			if (!name.startsWith("yaml_")) {
				sb.append(endLine).append(nextIndent);
				if (!isBean) {
					sb.append("- ");
					inArray = true;
				}
				sb.append('↑').append(name).append(sep);
				writeYamlText(entryIndent, attr.getValue());
			}
		}
		
		Node child = element.getFirstChild();
		boolean asChild = false;
		while (child != null) {
			if (child instanceof Element) {
				Element eChild = (Element) child;
				sb.append(endLine);
				asChild = true;
				writeYamlElement(nextIndent, eChild, !isBean, existingFiles);
			} else if (child instanceof CDATASection) {
				CDATASection cdata = (CDATASection) child;
				String txt = cdata.getData();
				sb.append(endLine).append(nextIndent).append('→').append(sep);
				asChild = true;
				writeYamlText(entryIndent, txt);
			} else if (child.getNodeType() == Node.TEXT_NODE && child.getNextSibling() == null) {
				String txt = child.getNodeValue();
				if (len != sb.length() && inArray) {
					sb.append(endLine).append(nextIndent).append("- ").append("→→").append(sep);
					asChild = true;
					txtIndent = entryIndent;
				}
				writeYamlText(txtIndent, txt);
			}
			child = child.getNextSibling();
		}
		
		if (subfile != null) {
			String content = asChild ? sb.substring(endLine.length()) : sb.toString();
			try {
				FileUtils.writeFile(subfile, content, StandardCharsets.UTF_8);
			} catch (Exception e) {
				errors.append(yamlFile + ": " +  e.getClass().getName() + "\n");
			}
			if (existingFiles != null) {
				existingFiles.remove(subfile);
			}
			sb = sbSaved;
			sb.append(fileMark + yamlFile);
		}
	}
	
	private void readYamlArray(Node parent, String indent, int depth) throws Exception {
		while(checkLine()) {
			if (!parseLine()) {
				throw invalidLine();
			}
			if (groups[P_INDENT].length() == indent.length()) {
				RecursionGuard.checkDepth(READ_OPERATION, readDepthLimit, depth + 1);
				String tagName = groups[P_KEY];
				Element elt = doc.createElement(tagName);
				parent.appendChild(elt);
				String value = groups[P_VALUE]; 
				if (!value.isEmpty()) {
					value = readYalmText(value, indent);
					elt.setTextContent(value);
				} else {
					readYamlArray(elt, indent + inc + inc, depth + 1);
				}
			} else {
				restoreLine();
				return;
			}
		}
	}
	
	private void readYamlElement(Element elt, String indent, boolean isBean, int depth) throws Exception {
		while(checkLine()) {
			if (!parseLine()) {
				throw invalidLine();
			}
			if (groups[P_INDENT].length() != indent.length()) {
				restoreLine();
				return;
			}
			if (groups[P_ATTR] != null) {
				String name = groups[P_KEY];
				String value = groups[P_VALUE];
				value = readYalmText(value, indent);
				elt.setAttribute(name, value);
			} else if (groups[P_TXT] != null) {
				String key = groups[P_KEY];
				String value = groups[P_VALUE];
				value = readYalmText(value, indent, key.equals("→") && !isBean && ((Element) elt.getParentNode()).hasAttribute("yaml_key"));
				if (key.equals("→")) {
					elt.appendChild(doc.createTextNode(value));
				} else {
					elt.appendChild(doc.createCDATASection(value));
				}
			} else if (groups[P_CHILD] != null) {
				if (isBean) {
					RecursionGuard.checkDepth(READ_OPERATION, readDepthLimit, depth + 1);
					Element nElt = doc.createElement("bean");
					elt.appendChild(nElt);
					nElt.setAttribute("yaml_key", groups[P_KEY]);
					if (groups[P_FILE] != null && subdir != null) {
						String value = groups[P_VALUE];
						File subfile = new File(subdir, value);
						LineNumberReader brSaved = br;
						String sourceSaved = source;
						String lineSaved = line;
						try (LineNumberReader brSub = new LineNumberReader(new InputStreamReader(new FileInputStream(subfile), "UTF-8"))) {
							br = brSub;
							source = value;
							readYamlElement(nElt, "", isBean, depth + 1);
						} finally {
							br = brSaved;
							source = sourceSaved;
							line = lineSaved;
						}
					} else {
						readYamlElement(nElt, indent + inc, isBean, depth + 1);
					}
				} else {
					readYamlArray(elt, indent, depth);
				}
			} else {
				RecursionGuard.checkDepth(READ_OPERATION, readDepthLimit, depth + 1);
				String key = groups[P_KEY];
				String value = groups[P_VALUE];
				String textIndent = groups[P_ARRAY] == null ? indent : (indent + inc);
				boolean hasValue = !value.isEmpty();
				value = readYalmText(value, textIndent);
				Element nElt = doc.createElement(key);
				elt.appendChild(nElt);
				if (hasValue) {
					// A quoted empty scalar is a value, even when attributes follow it.
					nElt.appendChild(doc.createTextNode(value));
				}
				readYamlElement(nElt, indent + inc, false, depth + 1);
			}
		}
	}
	
	private String readYalmText(String value, String indent) throws IOException {
		return readYalmText(value, indent, false);
	}

	/**
	 * @param propertyText the text of a property of a bean, after its attributes. Older engines wrote its lines at the
	 * indentation of the entry itself: they are read there once a line can neither belong to the block nor be another entry.
	 */
	private String readYalmText(String value, String indent, boolean propertyText) throws IOException {
		if (value.equals("|")) {
			String blockIndent = indent + inc;
			List<String> lines = new ArrayList<>();
			while (checkLine()) {
				if (!line.startsWith(blockIndent)) {
					if (propertyText && line.startsWith(indent)
							&& (line.startsWith("'", indent.length()) || line.indexOf(sep, indent.length()) == -1)) {
						blockIndent = indent;
					} else {
						restoreLine();
						break;
					}
				}
				lines.add(line);
			}
			int margin = blockIndent.length();
			// the empty lines before a text without quotes are not part of it, except in a block of an older engine
			boolean skipEmpty = margin != indent.length();
			value = lines.stream().dropWhile(text -> skipEmpty && text.length() == margin)
					.map(text -> text.substring(margin)).collect(Collectors.joining(endLine));
		}
		if (value.startsWith("'")) {
			value = value.substring(1, value.length() - 1).replace("''", "'");
		}
		return value;
	}
	
	/** Splits the line into its groups: ( *)(- )?(↑)?(→)?(↓)?(.*?): (🗏 )?(.*) where "." is any character */
	private boolean parseLine() {
		int n = line.length();
		int i = 0;
		while (i < n && line.charAt(i) == ' ') {
			i++;
		}
		groups[P_INDENT] = line.substring(0, i);
		i = optional(i, P_ARRAY, "- ");
		i = optional(i, P_ATTR, "↑");
		i = optional(i, P_TXT, "→");
		i = optional(i, P_CHILD, "↓");
		int keyEnd = line.indexOf(sep, i);
		if (keyEnd == -1) {
			return false;
		}
		groups[P_KEY] = line.substring(i, keyEnd);
		i = optional(keyEnd + sep.length(), P_FILE, fileMark);
		groups[P_VALUE] = line.substring(i);
		return true;
	}

	/** Sets the optional group if the line has its prefix at i, and returns the index after it */
	private int optional(int i, int group, String prefix) {
		groups[group] = line.startsWith(prefix, i) ? prefix : null;
		return groups[group] == null ? i : i + prefix.length();
	}

	/** Tells where, never the text of the line: it may hold the value of a property */
	private Exception invalidLine() {
		return new Exception("Invalid line " + br.getLineNumber() + " in " + source);
	}

	private void restoreLine() {
		lastLine = line;
	}
	
	private boolean checkLine() throws IOException {
		if (lastLine != null) {
			line = lastLine;
			lastLine = null;
			return true;
		}
		return line != null && (line = br.readLine()) != null;
	}
	
	public static Document readYaml(File yaml) throws Exception {
		return readYaml(yaml, false);
	}
	
	public static Document readYaml(File yaml, boolean onlyRoot) throws Exception {
		try (LineNumberReader br = new LineNumberReader(new InputStreamReader(new FileInputStream(yaml), "UTF-8"))) {
			LegacyYamlConverter y = new LegacyYamlConverter();
			y.subdir = onlyRoot ? null : new File(yaml.getParentFile(), "_c8oProject");
			y.doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
			y.doc.appendChild(y.doc.createElement("convertigo"));
			y.br = br;
			y.source = yaml.getName();
			y.readDepthLimit = RecursionGuard.getLimit();
			y.readYamlElement(y.doc.getDocumentElement(), "", true, 0);
			y.br.close();
			return y.doc;
		}
	}
	
	public static void writeYaml(Document document, File yaml) throws IOException {
		writeYaml(document, yaml, null);
	}
	
	public static void writeYaml(Document document, File yaml, File subdir) throws IOException {
		LegacyYamlConverter y = new LegacyYamlConverter();
		y.sb = new StringBuilder();
		y.subdir = subdir;
		var existingFiles = FileUtils.indexExistingFiles(subdir);
		// This writer owns YAML sources only; independent project documents survive an export.
		existingFiles.removeIf(file -> !file.getName().endsWith(".yaml"));
		Node node = document.getDocumentElement().getFirstChild();
		while (node != null) {
			if (node instanceof Element) {
				if (node.getPreviousSibling() != null) {
					y.sb.append(endLine);
				}
				y.writeYamlElement("", (Element) node, false, existingFiles);
			}
			node = node.getNextSibling();
		}
		try {
			FileUtils.writeFile(yaml, y.sb.toString(), StandardCharsets.UTF_8);
		} catch (Exception e) {
			y.errors.append(yaml.getName() + ": " + e.getClass().getName() + "\n");
		}
		if (!y.errors.isEmpty()) {
			throw new IOException("Failed to write some files:\n" + y.errors.toString());
		}
		existingFiles.remove(yaml);
		FileUtils.deleteFiles(existingFiles);
	}
	
	public static String toYaml(Element element, Set<File> existingFiles) throws IOException {
		if (element != null) {
			LegacyYamlConverter y = new LegacyYamlConverter();
			y.sb = new StringBuilder();
			y.writeYamlElement("", element, false, existingFiles);
			return y.sb.toString();
		}
		return null;
	}
	
	public static String toYaml(Element element) throws IOException {
		if (element != null) {
			LegacyYamlConverter y = new LegacyYamlConverter();
			y.sb = new StringBuilder();
			y.writeYamlElement("", element, false, null);
			return y.sb.toString();
		}
		return null;
	}
}