package io.github.matthydehoog.configmapgroups;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.TreeMap;
import java.util.TreeSet;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mirth.connect.util.ConfigurationProperty;

/**
 * The stored change history of the configuration map.
 *
 * It keeps a copy of the map as it was last seen. {@link #observe} compares that copy with the map
 * as it is now and stores the differences, so a change is found no matter how it was made. The
 * copy is stored too, which is how changes made while the server was off are found.
 *
 * Values can be passwords, so everything but the settings is encrypted with the server's own key.
 * Not thread-safe: {@link HistoryTracker} calls it from one thread.
 */
final class ConfigMapHistory {

    /** How a change was made, as far as the server can tell. */
    enum Source {
        /** Saved through the API: either Administrator, the command line or another program. */
        SAVE,
        /** A server configuration (backup) was restored. */
        RESTORE,
        /** Changed on the running server, but not through the API: a script or another extension. */
        OTHER,
        /** Found when the server started: changed while it, or this plugin, was not running. */
        OFFLINE
    }

    /** Where the rows are stored, and the server's encryption. */
    interface Store {
        Properties load();

        void save(String name, String value);

        void remove(String name);

        String encrypt(String text) throws Exception;

        String decrypt(String text) throws Exception;
    }

    static final int OFF = 0;
    static final int NO_LIMIT = -1;
    static final int DEFAULT_DAYS = 365;
    static final int MAX_DAYS = 36500;

    /** The most changes that are kept, so the history can't fill the database. */
    static final int MAX_CHANGES = 5000;
    /** The same for changes without a user: a script that runs often must not push out the others. */
    static final int MAX_UNKNOWN_CHANGES = 1000;

    static final String SETTINGS = "settings";
    static final String SNAPSHOT = "snapshot";
    private static final String ROW_PREFIX = "change-";
    private static final long DAY = 24L * 60 * 60 * 1000;

    private static final Logger logger = LogManager.getLogger(ConfigMapHistory.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final Store store;
    private int days = DEFAULT_DAYS;
    /** When the history starts. */
    private long since;
    /** Changes up to this time can be missing, because there were too many to keep. 0 if all were kept. */
    private long trimmed;
    /** key -> { value, comment } as last seen, or null when no history is kept. */
    private Map<String, String[]> snapshot;
    private long lastTime;

    ConfigMapHistory(Store store) {
        this.store = store;
    }

    /** Reads what is stored, and records what changed since the server last ran. */
    void start(Map<String, ConfigurationProperty> map, Map<String, String> groups, long now) {
        Properties stored = store.load();
        String settings = stored.getProperty(SETTINGS);
        if (settings != null) {
            try {
                Map<String, Object> values = MAPPER.readValue(settings, new TypeReference<Map<String, Object>>() {});
                days = ((Number) values.get("days")).intValue();
                since = ((Number) values.get("since")).longValue();
                trimmed = ((Number) values.get("trimmed")).longValue();
            } catch (Exception e) {
                logger.warn("The settings of the configuration map history could not be read. The default is used.", e);
            }
        }
        if (days == OFF) {
            return;
        }
        for (String name : stored.stringPropertyNames()) {
            if (name.startsWith(ROW_PREFIX)) {
                lastTime = Math.max(lastTime, Row.parse(name).time);
            }
        }

        String last = stored.getProperty(SNAPSHOT);
        if (last != null) {
            try {
                snapshot = MAPPER.readValue(store.decrypt(last), new TypeReference<LinkedHashMap<String, String[]>>() {});
            } catch (Exception e) {
                // The encryption key was replaced. What changed meanwhile can't be known.
                logger.warn("The last known configuration map could not be decrypted. The change history starts again from the current map.");
            }
        }
        if (snapshot == null) {
            begin(map, now);
        } else {
            observe(map, groups, null, Source.OFFLINE, now);
        }
        prune(now);
    }

    private void begin(Map<String, ConfigurationProperty> map, long now) {
        since = now;
        trimmed = 0;
        snapshot = copy(map);
        saveSnapshot();
        saveSettings();
    }

    /**
     * Stores what changed in the map since the last call.
     *
     * @param groups the group of each key, so that a removed entry can be put back in its group
     * @param user who made the change, or null if that isn't known
     */
    void observe(Map<String, ConfigurationProperty> map, Map<String, String> groups, String user, Source source, long now) {
        if (snapshot == null) {
            return;
        }
        Map<String, String[]> current = copy(map);
        List<Map<String, Object>> changes = diff(snapshot, current, groups);
        if (changes.isEmpty()) {
            return;
        }
        // Rows are sorted by time, so two saves never get the same one.
        lastTime = Math.max(now, lastTime + 1);
        Map<String, Object> record = new LinkedHashMap<String, Object>();
        record.put("user", user);
        record.put("source", source.name());
        record.put("changes", changes);
        try {
            store.save(new Row(lastTime, user != null, changes.size()).name(), store.encrypt(MAPPER.writeValueAsString(record)));
        } catch (Exception e) {
            // Keep the old copy, so that the next try finds these changes again.
            logger.error("Could not store changes of the configuration map in its history", e);
            return;
        }
        snapshot = current;
        saveSnapshot();
        prune(now);
    }

    /** The differences between two maps, sorted by key. */
    static List<Map<String, Object>> diff(Map<String, String[]> before, Map<String, String[]> after, Map<String, String> groups) {
        TreeSet<String> keys = new TreeSet<String>(before.keySet());
        keys.addAll(after.keySet());
        List<Map<String, Object>> changes = new ArrayList<Map<String, Object>>();
        for (String key : keys) {
            String[] old = before.get(key);
            String[] current = after.get(key);
            if (old != null && current != null && old[0].equals(current[0]) && sameComment(old[1], current[1])) {
                continue;
            }
            Map<String, Object> change = new LinkedHashMap<String, Object>();
            change.put("key", key);
            change.put("old", old);
            change.put("new", current);
            if (current == null && groups.get(key) != null) {
                change.put("group", groups.get(key));
            }
            changes.add(change);
        }
        return changes;
    }

    /** The properties file can change line ends and outer spaces of a comment when it is read back. */
    private static boolean sameComment(String a, String b) {
        return Objects.equals(a.replace("\r\n", "\n").strip(), b.replace("\r\n", "\n").strip());
    }

    private static Map<String, String[]> copy(Map<String, ConfigurationProperty> map) {
        Map<String, String[]> copy = new TreeMap<String, String[]>();
        for (Map.Entry<String, ConfigurationProperty> entry : map.entrySet()) {
            ConfigurationProperty property = entry.getValue();
            copy.put(entry.getKey(), new String[] { text(property == null ? null : property.getValue()), text(property == null ? null : property.getComment()) });
        }
        return copy;
    }

    private static String text(String s) {
        return s == null ? "" : s;
    }

    /** Everything the dialog shows, as JSON, with the newest change first. */
    String read(long now) throws Exception {
        List<Map<String, Object>> all = new ArrayList<Map<String, Object>>();
        int unreadable = 0;
        if (snapshot != null) {
            Properties stored = store.load();
            List<Row> rows = rows(stored);
            Collections.reverse(rows);
            for (Row row : rows) {
                try {
                    Map<String, Object> record = MAPPER.readValue(store.decrypt(stored.getProperty(row.name())), new TypeReference<Map<String, Object>>() {});
                    for (Object item : (List<?>) record.get("changes")) {
                        Map<String, Object> change = new LinkedHashMap<String, Object>();
                        change.put("time", row.time);
                        change.put("user", record.get("user"));
                        change.put("source", record.get("source"));
                        ((Map<?, ?>) item).forEach((name, value) -> change.put((String) name, value));
                        all.add(change);
                    }
                } catch (Exception e) {
                    unreadable += row.changes;
                }
            }
        }
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("days", days);
        result.put("since", days > 0 ? Math.max(since, now - days * DAY) : since);
        result.put("trimmed", trimmed);
        result.put("unreadable", unreadable);
        result.put("changes", all);
        return MAPPER.writeValueAsString(result);
    }

    /** Sets how long changes are kept. OFF deletes the history and stops keeping it. */
    void setDays(int newDays, Map<String, ConfigurationProperty> map, long now) {
        days = newDays;
        if (days == OFF) {
            deleteAll();
            snapshot = null;
            saveSettings();
        } else if (snapshot == null) {
            begin(map, now);
        } else {
            saveSettings();
            prune(now);
        }
    }

    /** Deletes the history. New changes are still kept. */
    void clear(Map<String, ConfigurationProperty> map, long now) {
        deleteAll();
        if (days != OFF) {
            begin(map, now);
        }
    }

    private void deleteAll() {
        for (String name : store.load().stringPropertyNames()) {
            if (!SETTINGS.equals(name)) {
                store.remove(name);
            }
        }
    }

    /** Deletes changes that are too old, and the oldest ones when there are too many. */
    void prune(long now) {
        if (snapshot == null) {
            return;
        }
        List<Row> rows = rows(store.load());
        int known = 0;
        int unknown = 0;
        long oldTrimmed = trimmed;
        for (int i = rows.size() - 1; i >= 0; i--) {
            Row row = rows.get(i);
            // The newest one always stays, also when it is a large import.
            boolean full = row.known ? known > 0 && known + row.changes > MAX_CHANGES : unknown > 0 && unknown + row.changes > MAX_UNKNOWN_CHANGES;
            if (row.known) {
                known += row.changes;
            } else {
                unknown += row.changes;
            }
            boolean old = days != NO_LIMIT && row.time < now - days * DAY;
            if (full || old) {
                store.remove(row.name());
            }
            if (full && !old) {
                trimmed = Math.max(trimmed, row.time);
            }
        }
        if (trimmed != oldTrimmed) {
            saveSettings();
        }
    }

    private static List<Row> rows(Properties stored) {
        List<Row> rows = new ArrayList<Row>();
        for (String name : stored.stringPropertyNames()) {
            if (name.startsWith(ROW_PREFIX)) {
                rows.add(Row.parse(name));
            }
        }
        rows.sort((a, b) -> Long.compare(a.time, b.time));
        return rows;
    }

    private void saveSnapshot() {
        try {
            store.save(SNAPSHOT, store.encrypt(MAPPER.writeValueAsString(snapshot)));
        } catch (Exception e) {
            logger.error("Could not store the last known configuration map for its history", e);
        }
    }

    private void saveSettings() {
        Map<String, Object> values = new LinkedHashMap<String, Object>();
        values.put("days", days);
        values.put("since", since);
        values.put("trimmed", trimmed);
        try {
            store.save(SETTINGS, MAPPER.writeValueAsString(values));
        } catch (Exception e) {
            logger.error("Could not store the settings of the configuration map history", e);
        }
    }

    /**
     * One stored row: all changes of one save. Its name holds what is needed to clean up, so that
     * doesn't have to decrypt anything: change-(time)-(u: user known, x: not known)-(number of changes).
     */
    private static final class Row {
        final long time;
        final boolean known;
        final int changes;

        Row(long time, boolean known, int changes) {
            this.time = time;
            this.known = known;
            this.changes = changes;
        }

        String name() {
            return ROW_PREFIX + time + (known ? "-u-" : "-x-") + changes;
        }

        static Row parse(String name) {
            String[] parts = name.split("-");
            return new Row(Long.parseLong(parts[1]), "u".equals(parts[2]), Integer.parseInt(parts[3]));
        }
    }
}
