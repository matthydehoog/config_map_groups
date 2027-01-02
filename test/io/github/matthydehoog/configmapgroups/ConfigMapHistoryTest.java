package io.github.matthydehoog.configmapgroups;

import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.function.Function;

import com.mirth.connect.util.ConfigurationProperty;

/** Plain-Java checks for the change history, see {@link GroupLayoutTest} for how to run them. */
public class ConfigMapHistoryTest {

    private static final long DAY = 24L * 60 * 60 * 1000;
    private static final Function<Long, String> TIME = time -> "T" + time;

    /** Rows in memory. "Encrypts" by adding the key and turning the text around. */
    private static class MemoryStore implements ConfigMapHistory.Store {
        final Map<String, String> rows = new TreeMap<String, String>();
        String key = "k1:";

        public Properties load() {
            Properties properties = new Properties();
            properties.putAll(rows);
            return properties;
        }

        public void save(String name, String value) {
            rows.put(name, value);
        }

        public void remove(String name) {
            rows.remove(name);
        }

        public String encrypt(String text) {
            return key + new StringBuilder(text).reverse();
        }

        public String decrypt(String text) {
            if (!text.startsWith(key)) {
                throw new IllegalArgumentException("wrong key");
            }
            return new StringBuilder(text.substring(key.length())).reverse().toString();
        }
    }

    public static void main(String[] args) throws Exception {
        MemoryStore store = new MemoryStore();
        ConfigMapHistory history = new ConfigMapHistory(store);
        history.start(map("host", "a", "", "password", "secret1", "db"), Map.of(), 1000);
        ChangeHistory read = new ChangeHistory(history.read(1000));
        check(read.changes.isEmpty() && read.days == 365 && read.since == 1000, "the first start stores no changes");
        check(read.summary(0, TIME).equals("No changes since T1000."), read.summary(0, TIME));

        // Changed value, changed comment, added and removed, in one save.
        history.observe(map("host", "b", "", "new", "1", ""), Map.of("password", "Database"), "admin", ConfigMapHistory.Source.SAVE, 2000);
        check(list(history, 2000).equals("2000 admin host: Value changed [a|] -> [b|]\n2000 admin new: Added null -> [1|]\n2000 admin password: Removed [secret1|db] -> null (Database)\n"), list(history, 2000));
        check(store.rows.values().stream().noneMatch(row -> row.contains("secret1") || row.contains("password")), "keys and values are encrypted");

        // Nothing changed, or only how the properties file writes a comment and a blank.
        history.observe(map("host", "b", null, "new", "1", " "), Map.of(), "admin", ConfigMapHistory.Source.SAVE, 2500);
        check(new ChangeHistory(history.read(2500)).changes.size() == 3, "the same map is no change");

        // Two saves in the same millisecond keep their order; newest first.
        history.observe(map("host", "c", "", "new", "1", ""), Map.of(), "jane", ConfigMapHistory.Source.RESTORE, 3000);
        history.observe(map("host", "c", "x", "new", "1", ""), Map.of(), null, ConfigMapHistory.Source.OTHER, 3000);
        check(list(history, 3000).startsWith("3001 Unknown (script or extension) host: Comment changed [c|] -> [c|x]\n3000 jane (server restore) host: Value changed [b|] -> [c|]\n"), list(history, 3000));

        // After a restart: what changed while the server was off.
        history = new ConfigMapHistory(store);
        history.start(map("host", "d", "y", "new", "1", ""), Map.of(), 4000);
        read = new ChangeHistory(history.read(4000));
        check(list(history, 4000).startsWith("4000 Unknown (server was off) host: Value and comment changed [c|x] -> [d|y]\n"), list(history, 4000));
        check(read.notes(TIME).equals(List.of(ChangeHistory.UNKNOWN)), "unknown users are explained: " + read.notes(TIME));
        check(read.filtered("HOST").size() == 4 && read.filtered("jane").size() == 1, "filter on key and user");
        check(read.summary(1, TIME).equals("Showing 1 of 6 changes since T1000."), read.summary(1, TIME));

        // A replaced encryption key: old changes can't be read, and the history goes on.
        store.key = "k2:";
        history = new ConfigMapHistory(store);
        history.start(map("host", "e", ""), Map.of(), 5000);
        history.observe(map("host", "f", ""), Map.of(), "admin", ConfigMapHistory.Source.SAVE, 5001);
        read = new ChangeHistory(history.read(5001));
        check(read.changes.size() == 1 && read.unreadable == 6, "unreadable changes are counted: " + read.unreadable);
        check(read.notes(TIME).get(0).startsWith("6 changes can't be read"), "and reported");

        // Retention.
        history.setDays(30, map("host", "f", ""), 5001 + 31 * DAY);
        read = new ChangeHistory(history.read(5001 + 31 * DAY));
        check(read.changes.isEmpty() && read.since == 5001 + DAY, "old changes are deleted: " + read.since);
        check(store.rows.keySet().equals(java.util.Set.of("settings", "snapshot")), "rows left: " + store.rows.keySet());

        // Clear keeps the history on, off deletes everything and stores nothing more.
        long now = 50 * DAY;
        history.observe(map("host", "g", ""), Map.of(), "admin", ConfigMapHistory.Source.SAVE, now);
        history.clear(map("host", "g", ""), now + 1);
        check(new ChangeHistory(history.read(now + 1)).changes.isEmpty(), "cleared");
        history.observe(map("host", "h", ""), Map.of(), "admin", ConfigMapHistory.Source.SAVE, now + 2);
        check(new ChangeHistory(history.read(now + 2)).changes.size() == 1, "still on after clear");
        history.setDays(0, map("host", "h", ""), now + 3);
        history.observe(map("host", "i", ""), Map.of(), "admin", ConfigMapHistory.Source.SAVE, now + 4);
        history = new ConfigMapHistory(store);
        history.start(map("host", "j", ""), Map.of(), now + 5);
        read = new ChangeHistory(history.read(now + 5));
        check(store.rows.keySet().equals(java.util.Set.of("settings")) && read.changes.isEmpty(), "off keeps nothing: " + store.rows.keySet());
        check(read.summary(0).equals(ChangeHistory.OFF), read.summary(0));
        history.setDays(-1, map("host", "j", ""), now + 6);
        history.observe(map("host", "k", ""), Map.of(), "admin", ConfigMapHistory.Source.SAVE, now + 7);
        check(list(history, now + 1000 * DAY).endsWith("host: Value changed [j|] -> [k|]\n"), "on again, without a limit");

        // A script that changes an entry all the time doesn't push out what users changed.
        for (int i = 0; i <= ConfigMapHistory.MAX_UNKNOWN_CHANGES; i++) {
            history.observe(map("host", "s" + i, ""), Map.of(), null, ConfigMapHistory.Source.OTHER, now + 10 + i);
        }
        read = new ChangeHistory(history.read(now + 5000));
        check(read.changes.size() == ConfigMapHistory.MAX_UNKNOWN_CHANGES + 1, "changes are limited: " + read.changes.size());
        check("admin".equals(read.changes.get(read.changes.size() - 1).user), "the user's change is still there");
        check(read.trimmed == now + 10 && read.notes(TIME).get(1).contains("up to T" + (now + 10)), "the gap is reported");

        check(ChangeHistory.shorterWarning(30, 90) == null && ChangeHistory.shorterWarning(90, -1) == null, "keeping longer needs no question");
        check(ChangeHistory.shorterWarning(-1, 365).contains("older than 1 year") && ChangeHistory.shorterWarning(90, 0) != null, "keeping shorter does");

        check(HistoryFilter.source("PUT", "/server/configurationMap") == ConfigMapHistory.Source.SAVE, "map call");
        check(HistoryFilter.source("PUT", "server/configurationMap/some.key") == ConfigMapHistory.Source.SAVE, "call for one entry");
        check(HistoryFilter.source("PUT", "server/configuration") == ConfigMapHistory.Source.RESTORE, "restore call");
        check(HistoryFilter.source("GET", "server/configurationMap") == null && HistoryFilter.source("PUT", "server/settings") == null, "other calls");

        System.out.println("All ConfigMapHistory checks passed.");
    }

    private static String list(ConfigMapHistory history, long now) throws Exception {
        StringBuilder lines = new StringBuilder();
        for (ChangeHistory.Change change : new ChangeHistory(history.read(now)).changes) {
            lines.append(change.time + " " + change.who() + " " + change.key + ": " + change.what() + " " + state(change.before) + " -> " + state(change.after) + (change.group == null ? "" : " (" + change.group + ")") + "\n");
        }
        return lines.toString();
    }

    private static String state(String[] state) {
        return state == null ? "null" : "[" + String.join("|", state) + "]";
    }

    /** key, value, comment, key, value, comment, ... */
    private static Map<String, ConfigurationProperty> map(String... parts) {
        Map<String, ConfigurationProperty> map = new TreeMap<String, ConfigurationProperty>();
        for (int i = 0; i < parts.length; i += 3) {
            map.put(parts[i], new ConfigurationProperty(parts[i + 1], parts[i + 2]));
        }
        return map;
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
