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
        if (args.length > 0) {
            // Write the export for a byte-for-byte comparison with the web tab's export.
            try {
                java.nio.file.Files.writeString(java.nio.file.Path.of(args[0]), text, java.nio.charset.StandardCharsets.UTF_8);
            } catch (java.io.IOException e) {
                throw new RuntimeException(e);
            }
        }

        System.out.println("All GroupLayout checks passed.");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
