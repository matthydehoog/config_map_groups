package io.github.matthydehoog.configmapgroups;

/** Shared wording for exported group files, and reading it back on import. */
final class GroupExport {

    private GroupExport() {}

    /**
     * Header comment for an exported .properties file. Importing a file with the built-in
     * Import Map replaces the whole configuration map, so the header says so.
     *
     * @param group the group name, or null for ungrouped entries or the whole map
     * @param all   true when the whole map is exported
     */
    static String headerComment(String group, boolean all) {
        String what = all ? "All configuration map entries" : group == null ? "Ungrouped configuration map entries" : "Configuration map group: " + group;
        return what + "\nExported by the Configuration Map Groups plugin.\n"
                + "Note: the built-in Import Map replaces the WHOLE configuration map with this file.";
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
