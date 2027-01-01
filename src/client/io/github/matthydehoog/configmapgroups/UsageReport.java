package io.github.matthydehoog.configmapgroups;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Where configuration map entries are used, as the server found it. See ConfigMapGroupsServletInterface. */
final class UsageReport {

    static final String OTHER_MAPS = "${key} and $('key') also read other maps, such as the channel map. A variable with the same name there is used first.";
    static final String UNRESOLVED = "These lookups work out the key at run time, so they could use any entry:";
    static final String SEARCHED = "Searched: saved channels, code templates, global scripts, alerts and mail settings. Scripts in files outside OIE are not searched.";

    static final class Usage {
        /** Null for a lookup whose key is only known when the script runs. */
        final String key;
        final String type;
        final String name;
        final String location;
        final String text;
        final boolean otherMaps;

        Usage(JsonNode node) {
            key = node.hasNonNull("key") ? node.get("key").asText() : null;
            type = node.path("type").asText();
            name = node.path("name").asText();
            int line = node.path("line").asInt();
            String place = node.path("location").asText();
            if (line > 0) {
                place += (place.isEmpty() ? "Line " : ", line ") + line;
            }
            if (!node.path("enabled").asBoolean(true)) {
                place += place.isEmpty() ? "Disabled" : " (disabled)";
            }
            location = place;
            text = node.path("text").asText();
            otherMaps = node.path("otherMaps").asBoolean();
        }
    }

    final List<String> keys;
    final List<Usage> usages = new ArrayList<Usage>();
    final List<Usage> unresolved = new ArrayList<Usage>();
    final List<String> notRead = new ArrayList<String>();
    final boolean hiddenChannels;

    UsageReport(Collection<String> keys, String json) throws IOException {
        this.keys = new ArrayList<String>(keys);
        JsonNode root = new ObjectMapper().readTree(json);
        List<Usage> found = new ArrayList<Usage>();
        root.path("usages").forEach(node -> found.add(new Usage(node)));
        // In the order of the keys; the server gives them per channel.
        for (String key : this.keys) {
            for (Usage usage : found) {
                if (key.equals(usage.key)) {
                    usages.add(usage);
                }
            }
        }
        root.path("unresolved").forEach(node -> unresolved.add(new Usage(node)));
        root.path("notRead").forEach(node -> notRead.add(node.asText()));
        hiddenChannels = root.path("hiddenChannels").asBoolean();
    }

    /** The keys that weren't found anywhere. */
    List<String> unusedKeys() {
        Set<String> unused = new LinkedHashSet<String>(keys);
        for (Usage usage : usages) {
            unused.remove(usage.key);
        }
        return new ArrayList<String>(unused);
    }

    /** One line that says what was found. */
    String summary() {
        if (keys.size() == 1) {
            return usages.isEmpty() ? "\"" + keys.get(0) + "\" was not found anywhere." : "\"" + keys.get(0) + "\" is used in " + places(usages.size()) + ".";
        }
        int used = keys.size() - unusedKeys().size();
        return used == 0 ? "None of the " + keys.size() + " entries were found." : used + " of " + keys.size() + " entries are used, in " + places(usages.size()) + ".";
    }

    /** True if a place can mean a variable in another map with the same name. */
    boolean readsOtherMaps() {
        return usages.stream().anyMatch(usage -> usage.otherMaps);
    }

    /** What the answer doesn't cover. */
    List<String> warnings() {
        List<String> parts = new ArrayList<String>();
        if (hiddenChannels) {
            parts.add("Your role can't see every channel, so there can be more places.");
        }
        if (!notRead.isEmpty()) {
            parts.add("These channels could not be searched: " + String.join(", ", notRead) + ".");
        }
        return parts;
    }

    private static String places(int count) {
        return count == 1 ? "1 place" : count + " places";
    }
}
