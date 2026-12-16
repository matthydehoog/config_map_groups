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

        System.out.println("All GroupLayout checks passed.");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
