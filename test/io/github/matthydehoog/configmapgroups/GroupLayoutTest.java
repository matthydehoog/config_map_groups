package io.github.matthydehoog.configmapgroups;

import java.util.List;
import java.util.Map;
import java.util.Properties;

/**
 * Plain-Java checks for GroupLayout (no test framework needed). Run with:
 *
 * <pre>
 * ./test.sh /opt/oie
 * </pre>
 */
public class GroupLayoutTest {

    public static void main(String[] args) {
        GroupLayout layout = new GroupLayout();
        layout.getGroups().addAll(List.of("Database", "HL7 \"endpoints\""));
        layout.getAssignments().put("db_host", "Database");
        layout.getAssignments().put("gone_key", "Database");
        layout.getAssignments().put("hl7.port", "HL7 \"endpoints\"");

        // Assignments for keys that no longer exist are dropped on save.
        Properties stored = layout.toProperties(List.of("db_host", "hl7.port", "other"));
        GroupLayout read = GroupLayout.fromProperties(stored);
        check(read.getGroups().equals(layout.getGroups()), "group order survives a round trip");
        check(read.getAssignments().equals(Map.of("db_host", "Database", "hl7.port", "HL7 \"endpoints\"")), "assignments survive a round trip: " + read.getAssignments());

        // An assignment to a group that no longer exists falls back to ungrouped.
        Properties orphan = new Properties();
        orphan.setProperty("groups", "[\"A\"]");
        orphan.setProperty("assignments", "{\"k\":\"Missing\",\"j\":\"A\"}");
        check(GroupLayout.fromProperties(orphan).getAssignments().equals(Map.of("j", "A")), "orphaned assignment is dropped");

        check(GroupLayout.fromProperties(new Properties()).getGroups().isEmpty(), "empty properties give an empty layout");
        check(GroupLayout.fromProperties(null).getGroups().isEmpty(), "null properties give an empty layout");

        try {
            Properties broken = new Properties();
            broken.setProperty("groups", "not json");
            GroupLayout.fromProperties(broken);
            check(false, "broken JSON should be rejected");
        } catch (IllegalArgumentException expected) {
            // expected
        }

        check("Data base".equals(GroupExport.groupFromHeader(GroupExport.headerComment("Data base", false))), "header names the exported group");
        check(GroupExport.groupFromHeader(GroupExport.headerComment(null, false)) == null, "ungrouped export names no group");
        check(GroupExport.groupFromHeader(GroupExport.headerComment(null, true)) == null, "whole-map export names no group");
        check(GroupExport.groupFromHeader(null) == null, "no header names no group");

        // Renaming a key: the same cases and wording as the web test.
        List<String> others = List.of("db_host", "", "Port");
        check(KeyRename.problem("db_server", others) == null, "a new key is allowed");
        check("Enter a key.".equals(KeyRename.problem(" ", others)), "a blank key is refused");
        check("An entry with the key \"db_host\" already exists.".equals(KeyRename.problem("db_host", others)), "an existing key is refused");
        check("The key \"Port\" already exists and differs only in upper and lower case.".equals(KeyRename.problem("PORT", others)), "a key that differs in case is refused");
        check(KeyRename.hint("db-host_2") == null, "a template can read this key");
        check(KeyRename.hint("db.host") != null && KeyRename.hint("2nd") != null && KeyRename.hint("db host") != null, "a template can't read these keys");
        check(KeyRename.consequences("a", "a", false).isEmpty() && KeyRename.consequences("a", "a", true).size() == 2, "places are only mentioned when there are any");
        check(KeyRename.consequences("a", "b", false).get(0).contains("still called \"a\""), "a rename that isn't saved yet is mentioned");

        // Group export files: round trip through our reader, and the built-in Import Map refuses them.
        java.util.List<String[]> entries = java.util.List.of(
                new String[] { "db host", "jdbc:x=1;y:2", "line one\nline two" },
                new String[] { "n\u00e4me", "Gr\u00fc\u00dfe\ttab\\back\nnew", "" },
                new String[] { "k=v:w", "#not comment", "\u00fcnicode comment" });
        String text = GroupExport.write(entries, GroupExport.headerComment("Data base", false));
        check(GroupExport.isGroupFile(text), "export is a group file");
        GroupExport.Parsed parsed = GroupExport.read(text);
        check("Data base".equals(GroupExport.groupFromHeader(parsed.header)), "header names the group: " + parsed.header);
        check(parsed.rows.size() == 3, "three entries read back: " + parsed.rows.size());
        for (String[] entry : entries) {
            boolean found = false;
            for (String[] row : parsed.rows) {
                found |= java.util.Arrays.equals(entry, row);
            }
            check(found, "entry survives a round trip: " + java.util.Arrays.toString(entry));
        }
        try {
            java.io.File file = java.io.File.createTempFile("group", ".cmgroup");
            file.deleteOnExit();
            java.nio.file.Files.writeString(file.toPath(), text, java.nio.charset.StandardCharsets.UTF_8);
            com.mirth.connect.client.core.PropertiesConfigurationUtil.create(file);
            check(false, "the built-in Import Map should refuse a group file");
        } catch (org.apache.commons.configuration2.ex.ConfigurationException expected) {
            check(expected.getMessage().contains(GroupExport.MARKER), "the refusal explains why: " + expected.getMessage());
        } catch (java.io.IOException e) {
            throw new RuntimeException(e);
        }
        check(!GroupExport.isGroupFile("include = other.properties\na = 1"), "other includes are not group files");

        // Keys starting with # or !, leading spaces in values, and lone carriage returns in comments.
        java.util.List<String[]> tricky = java.util.List.of(
                new String[] { "!bang", "b", "" },
                new String[] { "#secret", "a", "" },
                new String[] { "ok", "x", "line1\rline2" },
                new String[] { "pad", "  leading", "" });
        GroupExport.Parsed back = GroupExport.read(GroupExport.write(tricky, null));
        check(back.rows.size() == 4, "four tricky entries read back: " + back.rows.size());
        check(java.util.Arrays.equals(back.rows.get(0), new String[] { "!bang", "b", "" }), "! key: " + java.util.Arrays.toString(back.rows.get(0)));
        check(java.util.Arrays.equals(back.rows.get(1), new String[] { "#secret", "a", "" }), "# key: " + java.util.Arrays.toString(back.rows.get(1)));
        check(java.util.Arrays.equals(back.rows.get(2), new String[] { "ok", "x", "line1\nline2" }), "carriage return in comment: " + java.util.Arrays.toString(back.rows.get(2)));
        check(java.util.Arrays.equals(back.rows.get(3), new String[] { "pad", "  leading", "" }), "leading spaces: " + java.util.Arrays.toString(back.rows.get(3)));
        check(parsed.skippedIncludes == 0, "the marker line is not counted as an include");

        // Include lines in a plain .properties file are skipped, not followed.
        GroupExport.Parsed inc = GroupExport.read("# h\n\ninclude = C:/secret.properties\nincludeoptional=/etc/x\na = 1\n");
        check(inc.rows.size() == 1 && java.util.Arrays.equals(inc.rows.get(0), new String[] { "a", "1", "" }), "only the entry is read");
        check(inc.skippedIncludes == 2, "two includes skipped: " + inc.skippedIncludes);
        check("h".equals(inc.header), "header kept: " + inc.header);

        // Files that aren't valid UTF-8 are read as ISO-8859-1.
        check("caf\u00e9".equals(ConfigMapGroupsPanel.decode("caf\u00e9".getBytes(java.nio.charset.StandardCharsets.UTF_8))), "UTF-8 decoded");
        check("caf\u00e9".equals(ConfigMapGroupsPanel.decode("caf\u00e9".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1))), "ISO-8859-1 fallback");

        // Export All Groups file names.
        check("configmap-Data_base.cmgroup".equals(GroupExport.fileName("Data base", false)), "group file name");
        check("configmap-ungrouped.cmgroup".equals(GroupExport.fileName(null, false)), "ungrouped file name");
        check("configuration-map.cmgroup".equals(GroupExport.fileName(null, true)), "all entries file name");
        check(GroupExport.uniqueNames(List.of("a.cmgroup", "A.cmgroup", "a.cmgroup", "b.cmgroup")).equals(List.of("a.cmgroup", "A-2.cmgroup", "a-3.cmgroup", "b.cmgroup")), "unique names: " + GroupExport.uniqueNames(List.of("a.cmgroup", "A.cmgroup", "a.cmgroup", "b.cmgroup")));

        // Layout change detection and the warning before saving over it.
        GroupLayout l1 = GroupLayout.fromProperties(layout.toProperties(List.of("db_host", "hl7.port")));
        GroupLayout l2 = GroupLayout.fromProperties(layout.toProperties(List.of("hl7.port", "db_host")));
        check(l1.sameAs(l2), "same layout regardless of key order");
        l2.getGroups().add("New");
        check(!l1.sameAs(l2), "a new group is a change");
        Properties broken = new Properties();
        broken.setProperty(GroupLayout.PROP_GROUPS, "not json");
        check(GroupLayout.readLenient(broken).getGroups().isEmpty(), "unreadable layout reads as empty");
        check(ConfigMapGroupsPanel.changedElsewhereWarning(false, false) == null, "no warning without changes");
        check(ConfigMapGroupsPanel.changedElsewhereWarning(false, true).startsWith("The configuration map groups were"), "groups warning");
        check(ConfigMapGroupsPanel.changedElsewhereWarning(true, true).startsWith("The configuration map and its groups were"), "both warning");
        if (args.length > 0) {
            // Write the export for a byte-for-byte comparison with the web tab's export.
            try {
                java.nio.file.Files.writeString(java.nio.file.Path.of(args[0]), text, java.nio.charset.StandardCharsets.UTF_8);
            } catch (java.io.IOException e) {
                throw new RuntimeException(e);
            }
        }

        // Import preview: what an import would do to each entry, new and changed ones first.
        java.util.Map<String, ImportPlan.Item> current = new java.util.HashMap<String, ImportPlan.Item>();
        current.put("same", new ImportPlan.Item("same", "1", "c", "A"));
        current.put("moves", new ImportPlan.Item("moves", "1", null, null));
        current.put("value", new ImportPlan.Item("value", "old", "c", "A"));
        current.put("comment", new ImportPlan.Item("comment", "1", "old", "A"));
        current.put("both", new ImportPlan.Item("both", "old", "old", "B"));
        current.put("blank", new ImportPlan.Item("blank", null, " ", "A"));
        java.util.Map<String, String[]> incoming = new java.util.LinkedHashMap<String, String[]>();
        incoming.put("same", new String[] { "1", "c" });
        incoming.put("moves", new String[] { "1", "" });
        incoming.put("value", new String[] { "new", "c" });
        incoming.put("comment", new String[] { "1", "new" });
        incoming.put("both", new String[] { "new", "new" });
        incoming.put("blank", new String[] { "", "" });
        incoming.put("added", new String[] { "1", "" });
        ImportPlan plan = ImportPlan.create(current, incoming, "A");
        StringBuilder lines = new StringBuilder();
        for (ImportPlan.Change change : plan.changes) {
            lines.append(change.incoming.key).append(": ").append(change.description).append('\n');
        }
        check(lines.toString().equals("added: New\nvalue: Value changed\ncomment: Comment changed\nboth: Value and comment changed, moves from B\n"
                + "moves: Moves from (Ungrouped)\nsame: No change\nblank: No change\n"), "import preview: " + lines);
        check(plan.summary().equals("1 new, 3 changed, 1 moved, 2 unchanged"), "import summary: " + plan.summary());
        check(!plan.isEmpty(), "an import with changes is not empty");
        java.util.Map<String, String[]> sameOnly = java.util.Map.of("same", new String[] { "1", "c" });
        check(ImportPlan.create(current, sameOnly, "A").isEmpty(), "an import without changes is empty");
        check(ImportPlan.create(current, sameOnly, null).summary().equals("1 moved"), "importing into another group moves the entry");

        System.out.println("All GroupLayout checks passed.");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
