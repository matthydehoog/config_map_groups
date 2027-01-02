package io.github.matthydehoog.configmapgroups;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The group layout of the configuration map: the ordered list of group names and which group
 * each key belongs to. A key that has no group is "ungrouped". This is only presentation data;
 * the configuration map itself stays a flat key/value map.
 *
 * Stored as two plugin properties holding JSON, so that keys of any length and with any
 * characters are safe.
 */
public class GroupLayout {

    static final String PROP_VERSION = "layoutVersion";
    static final String PROP_GROUPS = "groups";
    static final String PROP_ASSIGNMENTS = "assignments";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final List<String> groups = new ArrayList<String>();
    private final Map<String, String> assignments = new LinkedHashMap<String, String>();

    public List<String> getGroups() {
        return groups;
    }

    public Map<String, String> getAssignments() {
        return assignments;
    }

    public static GroupLayout fromProperties(Properties properties) {
        GroupLayout layout = new GroupLayout();
        if (properties == null) {
            return layout;
        }
        try {
            String groupsJson = properties.getProperty(PROP_GROUPS);
            if (groupsJson != null && !groupsJson.isBlank()) {
                List<String> list = MAPPER.readValue(groupsJson, new TypeReference<List<String>>() {});
                for (String group : list) {
                    if (isValidGroupName(group) && !layout.groups.contains(group)) {
                        layout.groups.add(group);
                    }
                }
            }
            String assignmentsJson = properties.getProperty(PROP_ASSIGNMENTS);
            if (assignmentsJson != null && !assignmentsJson.isBlank()) {
                Map<String, String> map = MAPPER.readValue(assignmentsJson, new TypeReference<LinkedHashMap<String, String>>() {});
                for (Map.Entry<String, String> entry : map.entrySet()) {
                    // An assignment to a group that no longer exists falls back to ungrouped.
                    if (entry.getKey() != null && layout.groups.contains(entry.getValue())) {
                        layout.assignments.put(entry.getKey(), entry.getValue());
                    }
                }
            }
        } catch (Exception e) {
            throw new IllegalArgumentException("The stored configuration map groups could not be read: " + e.getMessage(), e);
        }
        return layout;
    }

    /** Like {@link #fromProperties}, but stored data that can't be read gives an empty layout. */
    public static GroupLayout readLenient(Properties properties) {
        try {
            return fromProperties(properties);
        } catch (IllegalArgumentException e) {
            return new GroupLayout();
        }
    }

    /** True if both layouts have the same groups in the same order and the same assignments. */
    public boolean sameAs(GroupLayout other) {
        return other != null && groups.equals(other.groups) && assignments.equals(other.assignments);
    }

    /**
     * Builds the properties to store, keeping only assignments for keys that exist in the map
     * and point to an existing group.
     */
    public Properties toProperties(Collection<String> existingKeys) {
        Map<String, String> kept = new LinkedHashMap<String, String>();
        for (String key : existingKeys) {
            String group = assignments.get(key);
            if (group != null && groups.contains(group)) {
                kept.put(key, group);
            }
        }
        try {
            Properties properties = new Properties();
            properties.setProperty(PROP_VERSION, "1");
            properties.setProperty(PROP_GROUPS, MAPPER.writeValueAsString(groups));
            properties.setProperty(PROP_ASSIGNMENTS, MAPPER.writeValueAsString(kept));
            return properties;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static boolean isValidGroupName(String name) {
        return name != null && !name.isBlank() && name.equals(name.strip()) && name.length() <= 100;
    }
}
