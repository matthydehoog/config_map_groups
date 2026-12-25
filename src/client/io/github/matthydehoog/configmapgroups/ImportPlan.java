package io.github.matthydehoog.configmapgroups;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * What Import into Group would do to each entry in a file, so it can be shown before it is applied.
 * The web tab's importPlan in layout.js follows the same rules and uses the same wording.
 */
final class ImportPlan {

    /** In the order the preview lists them. */
    enum Kind {
        NEW, CHANGED, MOVED, UNCHANGED
    }

    /** An entry as it is in the tab, or as it is in the file. A null group means ungrouped. */
    static final class Item {
        final String key;
        final String value;
        final String comment;
        final String group;

        Item(String key, String value, String comment, String group) {
            this.key = key;
            this.value = value == null ? "" : value;
            this.comment = comment == null ? "" : comment;
            this.group = group;
        }
    }

    /** One line of the preview. The current item is null when the key is new. */
    static final class Change {
        final Item current;
        final Item incoming;
        final Kind kind;
        final String description;

        private Change(Item current, Item incoming) {
            this.current = current;
            this.incoming = incoming;
            if (current == null) {
                kind = Kind.NEW;
                description = "New";
                return;
            }
            boolean value = !norm(current.value).equals(norm(incoming.value));
            boolean comment = !norm(current.comment).equals(norm(incoming.comment));
            boolean moved = !Objects.equals(current.group, incoming.group);
            String from = current.group == null ? ConfigMapGroupsPanel.UNGROUPED_LABEL : current.group;
            if (value || comment) {
                kind = Kind.CHANGED;
                description = (value && comment ? "Value and comment changed" : value ? "Value changed" : "Comment changed") + (moved ? ", moves from " + from : "");
            } else {
                kind = moved ? Kind.MOVED : Kind.UNCHANGED;
                description = moved ? "Moves from " + from : "No change";
            }
        }
    }

    final List<Change> changes;

    private ImportPlan(List<Change> changes) {
        this.changes = changes;
    }

    /**
     * Compares the file with the tab.
     *
     * @param current  the entries in the tab by key
     * @param incoming the entries in the file, as key to value and comment
     * @param target   the group to import into, or null for ungrouped
     */
    static ImportPlan create(Map<String, Item> current, Map<String, String[]> incoming, String target) {
        List<Change> changes = new ArrayList<Change>();
        for (Map.Entry<String, String[]> entry : incoming.entrySet()) {
            changes.add(new Change(current.get(entry.getKey()), new Item(entry.getKey(), entry.getValue()[0], entry.getValue()[1], target)));
        }
        changes.sort((a, b) -> a.kind.compareTo(b.kind));
        return new ImportPlan(changes);
    }

    int count(Kind kind) {
        int count = 0;
        for (Change change : changes) {
            if (change.kind == kind) {
                count++;
            }
        }
        return count;
    }

    /** True if importing would leave every entry as it is. */
    boolean isEmpty() {
        return count(Kind.UNCHANGED) == changes.size();
    }

    /** For example "2 new, 1 changed, 3 unchanged". */
    String summary() {
        List<String> parts = new ArrayList<String>();
        for (Kind kind : Kind.values()) {
            if (count(kind) > 0) {
                parts.add(count(kind) + " " + kind.name().toLowerCase(java.util.Locale.ROOT));
            }
        }
        return String.join(", ", parts);
    }

    /** Blank and missing are the same, as when the tab checks whether there is something to save. */
    private static String norm(String s) {
        return s.isBlank() ? "" : s;
    }
}
