package io.github.matthydehoog.configmapgroups;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.function.Function;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The change history as the server gives it, and the wording of the History dialog. The web tab
 * has the same rules and wording (layout.js).
 */
final class ChangeHistory {

    static final String UNKNOWN = "Unknown: the change was not saved through OIE's API, so the server can't tell who made it. The time is when it was noticed.";
    static final String OFF = "No history is kept. Choose how long to keep changes to turn it on.";
    static final String RESTORE = "Restore puts the old value and comment back in the tab. Click Save afterwards to store them.";
    static final String NO_OLD_VALUE = "The entry was added by this change, so there is no older value to restore.";

    /** The choices for how long changes are kept, in days. */
    static final int[] DAYS = { 30, 90, 365, -1, 0 };

    static final class Change {
        final long time;
        final String user;
        final String source;
        final String key;
        /** { value, comment }, or null if the entry didn't exist. */
        final String[] before;
        final String[] after;
        /** The group a removed entry was in, or null. */
        final String group;

        Change(JsonNode node) {
            time = node.path("time").asLong();
            user = text(node.path("user"));
            source = node.path("source").asText();
            key = node.path("key").asText();
            before = state(node.path("old"));
            after = state(node.path("new"));
            group = text(node.path("group"));
        }

        private static String text(JsonNode node) {
            return node.isTextual() ? node.asText() : null;
        }

        private static String[] state(JsonNode node) {
            return node.isArray() ? new String[] { node.path(0).asText(), node.path(1).asText() } : null;
        }

        String who() {
            String name = user == null ? "Unknown" : user;
            switch (source) {
                case "RESTORE":
                    return name + " (server restore)";
                case "OTHER":
                    return name + " (script or extension)";
                case "OFFLINE":
                    return name + " (server was off)";
                default:
                    return name;
            }
        }

        String what() {
            if (before == null) {
                return "Added";
            }
            if (after == null) {
                return "Removed";
            }
            boolean value = !before[0].equals(after[0]);
            boolean comment = !before[1].equals(after[1]);
            return value && comment ? "Value and comment changed" : value ? "Value changed" : "Comment changed";
        }

        boolean matches(String filter) {
            String text = filter.strip().toLowerCase();
            return key.toLowerCase().contains(text) || who().toLowerCase().contains(text);
        }
    }

    final int days;
    final long since;
    final long trimmed;
    final int unreadable;
    final List<Change> changes = new ArrayList<Change>();

    ChangeHistory(String json) throws Exception {
        JsonNode root = new ObjectMapper().readTree(json);
        days = root.path("days").asInt();
        since = root.path("since").asLong();
        trimmed = root.path("trimmed").asLong();
        unreadable = root.path("unreadable").asInt();
        for (JsonNode node : root.path("changes")) {
            changes.add(new Change(node));
        }
    }

    List<Change> filtered(String filter) {
        List<Change> matching = new ArrayList<Change>();
        for (Change change : changes) {
            if (change.matches(filter)) {
                matching.add(change);
            }
        }
        return matching;
    }

    String summary(int shown) {
        return days == 0 ? OFF : summary(shown, ChangeHistory::time);
    }

    String summary(int shown, Function<Long, String> time) {
        int all = changes.size();
        String count = all == 0 ? "No changes" : shown < all ? "Showing " + shown + " of " + all + " changes" : all == 1 ? "1 change" : all + " changes";
        return count + " since " + time.apply(since) + ".";
    }

    /** What the user has to know about the changes that are shown, or not shown. */
    List<String> notes(Function<Long, String> time) {
        List<String> notes = new ArrayList<String>();
        if (changes.stream().anyMatch(change -> change.user == null)) {
            notes.add(UNKNOWN);
        }
        if (trimmed > 0) {
            notes.add("There were too many changes to keep all of them, so changes up to " + time.apply(trimmed) + " can be missing.");
        }
        if (unreadable > 0) {
            notes.add((unreadable == 1 ? "1 change" : unreadable + " changes") + " can't be read, because the server's encryption key was replaced.");
        }
        return notes;
    }

    static String time(long time) {
        return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM).format(new Date(time));
    }

    static String daysLabel(int days) {
        return days == 0 ? "Don't keep history" : days < 0 ? "No time limit" : days == 365 ? "1 year" : days + " days";
    }

    /** The question before changes are deleted by keeping them shorter, or null if nothing can get lost. */
    static String shorterWarning(int from, int to) {
        if (to == 0) {
            return "This deletes the whole change history, and new changes are no longer kept. Continue?";
        }
        return to > 0 && (from < 0 || to < from) ? "This deletes all changes older than " + daysLabel(to) + ". Continue?" : null;
    }

    static final String CLEAR_WARNING = "This deletes all changes, with their old values. New changes are still kept. Continue?";
}
