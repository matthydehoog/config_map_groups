package io.github.matthydehoog.configmapgroups;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds the places in a script or setting that read a configuration map entry.
 *
 * It looks at text only, so it finds a key that is written out in the code. A key that is put
 * together while the script runs can't be resolved; those lookups are returned without a key.
 */
final class ReferenceScanner {

    /** One lookup. The key is null when it is only known when the script runs. */
    static final class Reference {
        final String key;
        final int start;
        final String text;
        /** True if the lookup also reads other maps, such as the channel map, so it can mean a variable with the same name. */
        final boolean otherMaps;

        Reference(String key, int start, String text, boolean otherMaps) {
            this.key = key;
            this.start = start;
            this.text = text;
            this.otherMaps = otherMaps;
        }
    }

    /** A quoted string: '...', "..." or `...` (without ${} in it). Possessive, so long scripts can't make it backtrack. */
    private static final String LITERAL = "(?:'((?:[^'\\\\\\r\\n]|\\\\.)*+)'|\"((?:[^\"\\\\\\r\\n]|\\\\.)*+)\"|`((?:[^`\\\\$]|\\\\.)*+)`)";

    /** The first argument, when it is nothing but a quoted string. */
    private static final String LITERAL_ARGUMENT = "\\(\\s*+" + LITERAL + "\\s*+(?:\\)|(?=,))";

    /** $cfg('key'). */
    private static final Pattern CFG = Pattern.compile("(?<![\\w$.])\\$cfg\\b\\s*+(?:" + LITERAL_ARGUMENT + ")?");

    /** configurationMap.get('key') and other methods, configurationMap['key'] and configurationMap.key. */
    private static final Pattern MAP = Pattern.compile("(?<![\\w$])configurationMap\\b(?:\\s*+\\.\\s*+\\w++\\s*+" + LITERAL_ARGUMENT + "|\\s*+\\[\\s*+" + LITERAL + "\\s*+\\]|\\s*+\\.\\s*+(\\w++)(?!\\s*+\\())?");

    /** $('key') in scripts and maps.get('key') in templates: both look in every map, this one included. */
    private static final Pattern ANY_MAP = Pattern.compile("(?:(?<![\\w$])\\$\\s*+|(?<!\\w)maps\\s*+\\.\\s*+get\\s*+)" + LITERAL_ARGUMENT);

    /** ${key}, $!{key}, ${key.method()} and $key in templates. $name( is a function call, not a variable. */
    private static final Pattern VELOCITY = Pattern.compile("\\$!?+(?:\\{([A-Za-z_][\\w-]*+)|([A-Za-z_][\\w-]*+)(?!\\s*+\\())");

    private ReferenceScanner() {}

    static List<Reference> scan(String text) {
        List<Reference> references = new ArrayList<Reference>();
        if (text == null) {
            return references;
        }
        if (text.indexOf('$') >= 0) {
            add(references, CFG, text, true);
            add(references, ANY_MAP, text, false);
            add(references, VELOCITY, text, false);
        }
        if (text.contains("configurationMap")) {
            add(references, MAP, text, true);
        }
        return references;
    }

    private static void add(List<Reference> references, Pattern pattern, String text, boolean onlyConfigurationMap) {
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            String key = null;
            for (int group = 1; group <= matcher.groupCount() && key == null; group++) {
                key = matcher.group(group);
            }
            if (pattern == VELOCITY) {
                String close = matcher.group(1) == null ? "" : text.startsWith("}", matcher.end()) ? "}" : "...}";
                references.add(new Reference(key, matcher.start(), matcher.group() + close, true));
            } else if (key != null) {
                String match = matcher.group().strip();
                references.add(new Reference(unescape(key), matcher.start(), match.endsWith(")") || match.endsWith("]") || !match.contains("(") ? match : match + ", ...)", !onlyConfigurationMap));
            } else if (onlyConfigurationMap) {
                references.add(new Reference(null, matcher.start(), matcher.group().strip(), false));
            }
        }
    }

    private static String unescape(String literal) {
        return literal.indexOf('\\') < 0 ? literal : literal.replaceAll("\\\\(.)", "$1");
    }
}
