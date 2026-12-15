package io.github.matthydehoog.configmapgroups;

/** Shared wording for exported group files. */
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
}
