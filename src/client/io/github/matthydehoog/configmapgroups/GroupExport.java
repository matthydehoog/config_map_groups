package io.github.matthydehoog.configmapgroups;

/** Shared wording for exported group files, and reading it back on import. */
final class GroupExport {

    private GroupExport() {}

    /** File extension of group export files. */
    static final String EXTENSION = "cmgroup";

    /**
     * Group export files carry this as an include line. Commons Configuration, which the built-in
     * Import Map uses, can't resolve it and refuses the file with this text in its error, so a group
     * file can't replace the whole configuration map by accident. Import into Group skips the line.
     */
    static final String MARKER = "Configuration Map Groups export. Import it with Import into Group in the Config Map Groups tab. Import Map would replace the whole configuration map.";

    /**
     * Header comment for an exported group file.
     *
     * @param group the group name, or null for ungrouped entries or the whole map
     * @param all   true when the whole map is exported
     */
    static String headerComment(String group, boolean all) {
        String what = all ? "All configuration map entries" : group == null ? "Ungrouped configuration map entries" : "Configuration map group: " + group;
        return what + "\nExported by the Configuration Map Groups plugin.\n"
                + "Import this file with Import into Group in the Config Map Groups tab. The built-in Import Map refuses it.";
    }

    /**
     * File name for a group export: configuration-map.cmgroup for all entries,
     * configmap-ungrouped.cmgroup for the ungrouped ones, else configmap-&lt;group&gt;.cmgroup with
     * characters other than letters, digits, . _ and - replaced by _. Same as the web tab.
     */
    static String fileName(String group, boolean all) {
        String base = all ? "configuration-map" : "configmap-" + (group == null ? "ungrouped" : group.replaceAll("[^A-Za-z0-9._-]+", "_"));
        return base + "." + EXTENSION;
    }

    /**
     * Makes file names unique, ignoring case (Windows and macOS folders do), by adding -2, -3, ...
     * before the extension: groups "a b" and "a_b" would otherwise share a file.
     */
    static java.util.List<String> uniqueNames(java.util.List<String> names) {
        java.util.Set<String> taken = new java.util.HashSet<String>();
        java.util.List<String> out = new java.util.ArrayList<String>();
        for (String name : names) {
            int dot = name.lastIndexOf('.');
            String base = dot > 0 ? name.substring(0, dot) : name;
            String ext = dot > 0 ? name.substring(dot) : "";
            String candidate = name;
            for (int n = 2; taken.contains(candidate.toLowerCase(java.util.Locale.ROOT)); n++) {
                candidate = base + "-" + n + ext;
            }
            taken.add(candidate.toLowerCase(java.util.Locale.ROOT));
            out.add(candidate);
        }
        return out;
    }

    /**
     * A parsed file: its header comment (or null), its entries as key, value, comment, and how
     * many include lines were skipped.
     */
    static final class Parsed {
        final String header;
        final java.util.List<String[]> rows;
        final int skippedIncludes;

        Parsed(String header, java.util.List<String[]> rows, int skippedIncludes) {
            this.header = header;
            this.rows = rows;
            this.skippedIncludes = skippedIncludes;
        }
    }

    /** Keys that Commons Configuration treats as "load this other file" instead of an entry. */
    private static final java.util.Set<String> INCLUDE_KEYS = java.util.Set.of("include", "includeoptional");

    /** True if the text is a group export file (it has the marker include line). */
    static boolean isGroupFile(String text) {
        for (String line : text.split("\\r\\n|\\r|\\n")) {
            if (isMarkerLine(line)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isMarkerLine(String line) {
        return line.matches("\\s*include\\s*[=:]\\s*.*") && line.replaceFirst("^\\s*include\\s*[=:]\\s*", "").strip().equals(MARKER);
    }

    /**
     * The text of a group export file: the header as # lines, a blank line, the marker include line,
     * a blank line, then the entries sorted by key with their comments as # lines above them. Keys
     * and values are escaped like Apache Commons Configuration writes them (non-ASCII as \\uXXXX).
     * The same as the web administrator's export, byte for byte. Save it as UTF-8.
     */
    static String write(java.util.List<String[]> rows, String header) {
        java.util.List<String[]> sorted = new java.util.ArrayList<String[]>();
        for (String[] row : rows) {
            if (row[0] != null && !row[0].isBlank()) {
                sorted.add(row);
            }
        }
        sorted.sort((a, b) -> a[0].toLowerCase(java.util.Locale.ROOT).compareTo(b[0].toLowerCase(java.util.Locale.ROOT)));
        StringBuilder out = new StringBuilder();
        if (header != null) {
            out.append(comment(header)).append('\n').append('\n');
        }
        out.append("include = ").append(MARKER).append('\n').append('\n');
        for (String[] row : sorted) {
            if (row[2] != null && !row[2].isBlank()) {
                out.append(comment(row[2])).append('\n');
            }
            out.append(escape(row[0], true)).append(" = ").append(escape(row[1] == null ? "" : row[1], false)).append('\n');
        }
        return out.toString();
    }

    private static String comment(String text) {
        StringBuilder out = new StringBuilder();
        for (String line : text.split("\\r\\n|\\r|\\n", -1)) {
            if (out.length() > 0) {
                out.append('\n');
            }
            out.append("# ").append(line);
        }
        return out.toString();
    }

    private static String escape(String s, boolean key) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') {
                out.append("\\\\");
            } else if (c == '\n') {
                out.append("\\n");
            } else if (c == '\r') {
                out.append("\\r");
            } else if (c == '\t') {
                out.append("\\t");
            } else if (c == '\f') {
                out.append("\\f");
            } else if (key && (c == ' ' || c == '=' || c == ':')) {
                out.append('\\').append(c);
            } else if (i == 0 && (key ? c == '#' || c == '!' : c == ' ')) {
                // A key starting with # or ! would be read back as a comment, and a value's
                // leading space would be skipped as separator whitespace.
                out.append('\\').append(c);
            } else if (c < ' ' || c > '~') {
                out.append(String.format("\\u%04X", (int) c));
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    /**
     * Reads a group export file (or any .properties text): # and ! comments, line continuations,
     * =, : or whitespace separators, \\uXXXX and \\n style escapes. Comment lines right above an
     * entry are its comment; comment lines at the start followed by a blank line are the header.
     * The marker include line is skipped. A key that occurs twice keeps its last value.
     * Other include and includeoptional lines are never followed (they could pull in files from
     * this computer): they are skipped and counted. The same rules as the web administrator's reader.
     */
    static Parsed read(String text) {
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        String[] physical = text.split("\\r\\n|\\r|\\n", -1);
        String header = null;
        java.util.List<String> pending = new java.util.ArrayList<String>(); // null = blank line
        boolean seenEntry = false;
        int skippedIncludes = 0;
        java.util.LinkedHashMap<String, String[]> byKey = new java.util.LinkedHashMap<String, String[]>();
        for (int i = 0; i < physical.length; i++) {
            String line = physical[i];
            if (line.isBlank()) {
                pending.add(null);
                continue;
            }
            if (line.matches("\\s*[#!].*")) {
                pending.add(line.replaceFirst("^\\s*[#!]\\s*", ""));
                continue;
            }
            if (isMarkerLine(line)) {
                pending.add(null);
                continue;
            }
            line = line.replaceFirst("^\\s+", "");
            while (endsWithContinuation(line) && i + 1 < physical.length) {
                line = line.substring(0, line.length() - 1) + physical[++i].replaceFirst("^\\s+", "");
            }
            int k = 0;
            while (k < line.length() && "=: \t\f".indexOf(line.charAt(k)) < 0) {
                k += line.charAt(k) == '\\' ? 2 : 1;
            }
            k = Math.min(k, line.length());
            String rawKey = line.substring(0, k);
            int v = k;
            while (v < line.length() && " \t\f".indexOf(line.charAt(v)) >= 0) {
                v++;
            }
            if (v < line.length() && (line.charAt(v) == '=' || line.charAt(v) == ':')) {
                v++;
            }
            while (v < line.length() && " \t\f".indexOf(line.charAt(v)) >= 0) {
                v++;
            }
            if (!seenEntry) {
                int lastBlank = pending.lastIndexOf(null);
                if (lastBlank >= 0) {
                    String head = joinComments(pending.subList(0, lastBlank));
                    if (!head.isEmpty()) {
                        header = head;
                    }
                    pending = new java.util.ArrayList<String>(pending.subList(lastBlank + 1, pending.size()));
                }
            }
            String key = unescape(rawKey);
            String comment = joinComments(pending);
            pending = new java.util.ArrayList<String>();
            seenEntry = true;
            if (INCLUDE_KEYS.contains(key)) {
                skippedIncludes++;
                continue;
            }
            byKey.remove(key);
            byKey.put(key, new String[] { key, unescape(line.substring(v)), comment });
        }
        if (!seenEntry) {
            String head = joinComments(pending);
            if (!head.isEmpty()) {
                header = head;
            }
        }
        return new Parsed(header, new java.util.ArrayList<String[]>(byKey.values()), skippedIncludes);
    }

    private static String joinComments(java.util.List<String> lines) {
        StringBuilder out = new StringBuilder();
        for (String line : lines) {
            if (line != null) {
                if (out.length() > 0) {
                    out.append('\n');
                }
                out.append(line);
            }
        }
        return out.toString();
    }

    private static boolean endsWithContinuation(String line) {
        int n = 0;
        for (int i = line.length() - 1; i >= 0 && line.charAt(i) == '\\'; i--) {
            n++;
        }
        return n % 2 == 1;
    }

    private static String unescape(String s) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\\' || i == s.length() - 1) {
                out.append(c);
                continue;
            }
            char n = s.charAt(++i);
            if (n == 't') {
                out.append('\t');
            } else if (n == 'n') {
                out.append('\n');
            } else if (n == 'r') {
                out.append('\r');
            } else if (n == 'f') {
                out.append('\f');
            } else if (n == 'u' && i + 4 < s.length() && s.substring(i + 1, i + 5).matches("[0-9A-Fa-f]{4}")) {
                out.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16));
                i += 4;
            } else {
                out.append(n);
            }
        }
        return out.toString();
    }

    private static final String GROUP_PREFIX = "Configuration map group: ";

    /**
     * The group named in an exported file's header comment, or null if the header doesn't name one
     * (for example a file from the built-in Export Map).
     */
    static String groupFromHeader(String header) {
        if (header == null) {
            return null;
        }
        for (String line : header.split("\\r?\\n")) {
            String text = line.replaceFirst("^\\s*[#!]?\\s*", "").strip();
            if (text.startsWith(GROUP_PREFIX)) {
                String name = text.substring(GROUP_PREFIX.length()).strip();
                return GroupLayout.isValidGroupName(name) ? name : null;
            }
        }
        return null;
    }
}
