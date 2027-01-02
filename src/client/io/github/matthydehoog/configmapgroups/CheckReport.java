package io.github.matthydehoog.configmapgroups;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Missing and unused configuration map entries, as the server found them. See ConfigMapGroupsServletInterface. */
final class CheckReport {

    static final String MISSING = "These are looked up in the configuration map, but there is no such entry.";
    static final String MAYBE_MISSING = "${key} and $('key') also read other maps, such as the channel map. These names are not an entry, and nothing was found that puts them in another map.";
    static final String PART = "A key such as site_* is for a lookup like $cfg('site_' + name), when no entry fits it.";
    static final String UNUSED = "Check before you remove one of these: scripts in files outside OIE, settings of other extensions and other programs can still use it.";

    final int checked;
    /** Lookups in the configuration map only. */
    final List<UsageReport.Usage> missing = new ArrayList<UsageReport.Usage>();
    /** Lookups that also read other maps. */
    final List<UsageReport.Usage> maybeMissing = new ArrayList<UsageReport.Usage>();
    /** Each has the key, its group and what was found. */
    final List<String[]> unused = new ArrayList<String[]>();
    final List<UsageReport.Usage> unresolved = new ArrayList<UsageReport.Usage>();
    /** True if only a part of a missing key is known. */
    final boolean hasPart;
    final List<String> warnings;

    /** @param groups the group to show for every key that was checked */
    CheckReport(Map<String, String> groups, String json) throws IOException {
        checked = groups.size();
        JsonNode root = new ObjectMapper().readTree(json);
        boolean part = false;
        for (JsonNode node : root.path("missing")) {
            // The key itself already shows that only a part is known.
            part |= ((ObjectNode) node).remove("pattern") != null;
            UsageReport.Usage usage = new UsageReport.Usage(node);
            (usage.otherMaps ? maybeMissing : missing).add(usage);
        }
        hasPart = part;
        for (JsonNode node : root.path("unused")) {
            String key = node.path("key").asText();
            unused.add(new String[] { key, groups.getOrDefault(key, ""), found(node) });
        }
        root.path("unresolved").forEach(node -> unresolved.add(new UsageReport.Usage(node)));
        warnings = UsageReport.warnings(root);
    }

    private static String found(JsonNode node) {
        switch (node.path("found").asText()) {
            case "comment":
                return "Only in a comment";
            case "disabled":
                return "Only in disabled parts";
            case "possible":
                return "Only possibly used: " + node.path("pattern").asText();
            default:
                return "Not found";
        }
    }

    /** One line that says what was found. */
    String summary() {
        String entries = "Checked " + checked + (checked == 1 ? " entry: " : " entries: ");
        if (missing.isEmpty() && maybeMissing.isEmpty() && unused.isEmpty()) {
            return entries + "nothing is missing, and every entry is used.";
        }
        return entries + keys(missing) + " missing, " + keys(maybeMissing) + " possibly missing and " + unused.size() + " possibly unused.";
    }

    /** The number of different keys. */
    static long keys(List<UsageReport.Usage> usages) {
        return usages.stream().map(usage -> usage.key).distinct().count();
    }
}
