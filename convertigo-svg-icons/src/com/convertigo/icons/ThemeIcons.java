package com.convertigo.icons;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Generates the SVG icons of the Studios from glyphs of Material Design Icons
 * (https://pictogrammers.com/library/mdi/, Apache License 2.0), read in the icons.json
 * of the @iconify-json/mdi package of the web Studio.
 * <p>
 * objects.tsv and actions.tsv choose the glyphs and the family of each icon, palette.properties
 * the direction of the drawing and its colors: a change of direction or of colors only touches
 * palette.properties and this generator, the Studios read the generated files.
 * <ul>
 * <li>An object of the engine gets name.svg for the light theme and name_dark.svg for the dark
 * theme, of which MakeIcons makes the 16x16 and 32x32 png, and name_web.svg for the web Studio,
 * colored by the CSS variable --c8o-icon-&lt;family&gt;, or by --c8o-icon-color when it is set
 * (currentColor to follow the text, for a disabled object for instance).</li>
 * <li>An icon of the tree of the Eclipse Studio (studio/icons/tree), drawn by the Studio itself,
 * gets name.svg for the light theme and name_dark.svg for the dark theme, like an object.</li>
 * <li>A Studio copy of an object icon, drawn by Eclipse with the light and the dark themes, gets
 * name.svg in a mid tone readable on both.</li>
 * <li>An action gets name.svg in a mid tone readable on both themes, used where Eclipse draws it,
 * and its dark variant (name_dark.svg, or name_dark_NNxNN.svg for name_NNxNN.svg), brighter, used
 * where the Studio sets the icon itself with the dark theme.</li>
 * <li>The web Studio gets the CSS variables of the families in studioIcons.css.</li>
 * </ul>
 * Arguments: the root of the repository (default ..).
 */
public class ThemeIcons {
	static final Map<String, String> ROOTS = Map.of(
			"beans", "engine/src/com/twinsoft/convertigo/beans",
			"studio", "eclipse-plugin-studio");
	static final String MDI_JSON = "convertigo-studio-web/node_modules/@iconify-json/mdi/icons.json";
	static final Pattern SIZE = Pattern.compile("_(\\d+)x\\1$");
	static final String WEB_CSS = "convertigo-studio-web/src/lib/studio/studioIcons.css";
	static final List<String> FAMILIES = List.of("c8o", "conn", "logic", "data", "ui", "neutral");

	record Row(String target, String outline, String filled, String family, int line) {}

	final Path repo;
	final Path home;
	final Properties palette = new Properties();
	final Map<String, String> glyphs = new HashMap<>();
	Set<Path> targets = new HashSet<>();
	int written = 0;
	int unchanged = 0;

	public static void main(String[] args) throws Exception {
		var repo = Paths.get(args.length > 0 ? args[0] : "..").toAbsolutePath().normalize();
		new ThemeIcons(repo).run();
	}

	ThemeIcons(Path repo) {
		this.repo = repo;
		this.home = repo.resolve("convertigo-svg-icons");
	}

	void run() throws IOException {
		try (Reader reader = Files.newBufferedReader(home.resolve("palette.properties"), StandardCharsets.UTF_8)) {
			palette.load(reader);
		}
		readGlyphs(repo.resolve(MDI_JSON));
		var direction = palette.getProperty("direction", "").trim();
		if (!direction.matches("[ABC]")) {
			throw new IllegalArgumentException("palette.properties: direction must be A, B or C, not '" + direction + "'");
		}
		for (var row: readRows("objects.tsv")) {
			var base = target(row);
			if (row.target.startsWith("beans/")) {
				write(base + ".svg", object(direction, row, "light"));
				write(base + "_dark.svg", object(direction, row, "dark"));
				write(base.replaceFirst("_color$", "") + "_web.svg", web(direction, row));
			} else if (row.target.startsWith("studio/icons/tree/")) {
				write(base + ".svg", object(direction, row, "light"));
				write(dark(base) + ".svg", object(direction, row, "dark"));
			} else {
				// a Studio copy of an object icon is drawn by Eclipse with any theme, like an action
				write(base + ".svg", object(direction, row, "mid"));
			}
		}
		for (var row: readRows("actions.tsv")) {
			write(target(row) + ".svg", action(direction, row, ""));
			write(dark(target(row)) + ".svg", action(direction, row, ".dark"));
		}
		write(repo.resolve(WEB_CSS), webVariables(direction));
		System.out.println("Direction " + direction + ": " + written + " icons written, " + unchanged + " unchanged");
	}

	/** An object, for the light or the dark theme of the Eclipse Studio. */
	String object(String direction, Row row, String theme) {
		return switch (direction) {
		case "A" -> svg(size(row), glyph(row.outline, color("glyph." + theme)));
		case "B" -> {
			var color = color("object." + row.family + "." + theme);
			var duotone = row.filled == null ? "" : "<g opacity=\"" + number("object.duotone." + theme) + "\">" + glyph(row.filled, color) + "</g>";
			yield svg(size(row), duotone + glyph(row.outline, color));
		}
		default -> svg(size(row), glyph(filledOrOutline(row), color("object." + row.family + ".mid")));
		};
	}

	/** An object for the web Studio, which draws it in currentColor, tinted by the CSS variable of its family. */
	String web(String direction, Row row) {
		var family = "color:var(--c8o-icon-color,var(--c8o-icon-" + row.family + ",currentColor))";
		return switch (direction) {
		case "A" -> svg(0, glyph(row.outline, "currentColor"));
		case "B" -> {
			var duotone = row.filled == null ? "" : "<g style=\"opacity:var(--c8o-icon-duotone," + number("object.duotone.web") + ")\">" + glyph(row.filled, "currentColor") + "</g>";
			yield svg(0, "<g style=\"" + family + "\">" + duotone + glyph(row.outline, "currentColor") + "</g>");
		}
		default -> svg(0, "<g style=\"" + family + "\">" + glyph(filledOrOutline(row), "currentColor") + "</g>");
		};
	}

	/** The CSS variables of the families for the web Studio, light and dark. */
	String webVariables(String direction) {
		var css = new StringBuilder("/* Generated by convertigo-svg-icons/ThemeIcons from palette.properties, do not edit:\n"
				+ "   the colors of the families of the object icons (_web.svg) */\n:root {\n");
		for (var family: FAMILIES) {
			css.append("\t--c8o-icon-").append(family).append(": ");
			if ("C".equals(direction)) {
				css.append(color("object." + family + ".mid"));
			} else {
				css.append("light-dark(").append(color("object." + family + ".light")).append(", ").append(color("object." + family + ".dark")).append(")");
			}
			css.append(";\n");
		}
		return css.append("\t--c8o-icon-duotone: ").append(number("object.duotone.web")).append(";\n}\n").toString();
	}

	/** An action, in the mid tone of its family (theme "") or in its tone for the dark theme (".dark"). */
	String action(String direction, Row row, String theme) {
		var glyph = "C".equals(direction) ? filledOrOutline(row) : row.outline;
		return svg(size(row), glyph(glyph, color("action." + row.family + theme)));
	}

	/** The path of the dark variant, as the Studio looks for it: name_dark, or name_dark_NNxNN. */
	static String dark(String base) {
		var matcher = SIZE.matcher(base);
		return matcher.find() ? base.substring(0, matcher.start()) + "_dark" + base.substring(matcher.start()) : base + "_dark";
	}

	static String filledOrOutline(Row row) {
		return row.filled == null ? row.outline : row.filled;
	}

	/** The size of the icon in pixels: the NNxNN of its name, 16 otherwise. */
	static int size(Row row) {
		var matcher = SIZE.matcher(row.target);
		return matcher.find() ? Integer.parseInt(matcher.group(1)) : 16;
	}

	static String svg(int size, String content) {
		var dimension = size == 0 ? "1em" : Integer.toString(size);
		return "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"" + dimension + "\" height=\"" + dimension + "\" viewBox=\"0 0 24 24\">" + content + "</svg>\n";
	}

	String glyph(String name, String color) {
		var body = glyphs.get(name);
		if (body == null) {
			throw new IllegalArgumentException("unknown glyph " + name);
		}
		return body.replace("currentColor", color);
	}

	String color(String key) {
		var value = palette.getProperty(key);
		if (value == null || !value.trim().matches("#[0-9a-fA-F]{6}")) {
			throw new IllegalArgumentException("palette.properties: missing or invalid color " + key);
		}
		return value.trim();
	}

	String number(String key) {
		var value = palette.getProperty(key);
		if (value == null) {
			throw new IllegalArgumentException("palette.properties: missing " + key);
		}
		return Double.toString(Double.parseDouble(value.trim()));
	}

	String target(Row row) {
		var slash = row.target.indexOf('/');
		var root = slash < 0 ? null : ROOTS.get(row.target.substring(0, slash));
		if (root == null) {
			throw new IllegalArgumentException("line " + row.line + ": the target must start with " + ROOTS.keySet() + ": " + row.target);
		}
		return repo.resolve(root).resolve(row.target.substring(slash + 1)).toString();
	}

	void write(String path, String content) throws IOException {
		write(Paths.get(path), content);
	}

	void write(Path path, String content) throws IOException {
		if (!targets.add(path.toAbsolutePath().normalize())) {
			throw new IllegalArgumentException(path + " is listed twice");
		}
		if (Files.isRegularFile(path) && Files.readString(path, StandardCharsets.UTF_8).equals(content)) {
			unchanged++;
			return;
		}
		Files.createDirectories(path.getParent());
		Files.writeString(path, content, StandardCharsets.UTF_8);
		written++;
	}

	/** Reads target, outline glyph, filled glyph or -, family; # starts a comment. */
	List<Row> readRows(String name) throws IOException {
		var rows = new ArrayList<Row>();
		var lines = Files.readAllLines(home.resolve(name), StandardCharsets.UTF_8);
		for (int i = 0; i < lines.size(); i++) {
			var line = lines.get(i).replaceFirst("#.*", "").strip();
			if (line.isEmpty()) {
				continue;
			}
			var cells = line.split("\\s+");
			if (cells.length != 4) {
				throw new IllegalArgumentException(name + " line " + (i + 1) + ": expected target, outline, filled and family");
			}
			var row = new Row(cells[0], cells[1], "-".equals(cells[2]) ? null : cells[2], cells[3], i + 1);
			if (name.startsWith("objects") ? !FAMILIES.contains(row.family) : palette.getProperty("action." + row.family) == null) {
				throw new IllegalArgumentException(name + " line " + (i + 1) + ": unknown family " + row.family);
			}
			for (var glyph: new String[] {row.outline, row.filled}) {
				if (glyph != null && !glyphs.containsKey(glyph)) {
					throw new IllegalArgumentException(name + " line " + (i + 1) + ": unknown glyph " + glyph);
				}
			}
			rows.add(row);
		}
		return rows;
	}

	static final Pattern iconPattern = Pattern.compile("\"([a-z0-9-]+)\":\\s*\\{\\s*\"body\":\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");
	static final Pattern aliasPattern = Pattern.compile("\"([a-z0-9-]+)\":\\s*\\{\\s*\"parent\":\\s*\"([a-z0-9-]+)\"\\s*\\}");

	void readGlyphs(Path json) throws IOException {
		if (!Files.isRegularFile(json)) {
			throw new IOException("missing " + json + ": run the npm install of the web Studio first");
		}
		var text = Files.readString(json, StandardCharsets.UTF_8);
		var icons = iconPattern.matcher(text);
		while (icons.find()) {
			glyphs.put(icons.group(1), icons.group(2).replace("\\\"", "\"").replace("\\\\", "\\"));
		}
		var aliases = aliasPattern.matcher(text);
		while (aliases.find()) {
			var body = glyphs.get(aliases.group(2));
			if (body != null) {
				glyphs.putIfAbsent(aliases.group(1), body);
			}
		}
		if (glyphs.size() < 1000) {
			throw new IOException("only " + glyphs.size() + " glyphs read in " + json);
		}
	}
}
