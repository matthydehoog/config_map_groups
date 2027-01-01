package io.github.matthydehoog.configmapgroups;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds the places in a script or setting that read a configuration map entry.
 *
 * It finds keys that are written out in the lookup. Other lookups are returned without a key;
 * KeyResolver works out which keys they can read.
 */
final class ReferenceScanner {

    /** One lookup. The key is null when it isn't written out in the lookup. */
    static final class Reference {
        final String key;
        final int start;
        final String text;
        /** True if the lookup also reads other maps, such as the channel map, so it can mean a variable with the same name. */
        final boolean otherMaps;
        /** For a lookup without a key: where the bracket before its key is, or -1 if it uses the whole map. */
        final int argument;

        Reference(String key, int start, String text, boolean otherMaps, int argument) {
            this.key = key;
            this.start = start;
            this.text = text;
            this.otherMaps = otherMaps;
            this.argument = argument;
        }
    }

    /** A quoted string: '...', "..." or `...` (without ${} in it). Possessive, so long scripts can't make it backtrack. */
    private static final String LITERAL = "(?:'((?:[^'\\\\\\r\\n]|\\\\.)*+)'|\"((?:[^\"\\\\\\r\\n]|\\\\.)*+)\"|`((?:[^`\\\\$]|\\\\.)*+)`)";

    /** The first argument, when it is nothing but a quoted string. */
    private static final String LITERAL_ARGUMENT = "\\(\\s*+" + LITERAL + "\\s*+(?:\\)|(?=,))";

    /** $cfg('key'). */
    private static final Pattern CFG = Pattern.compile("\\$cfg\\b(?<![\\w$.]\\$cfg)\\s*+(?:" + LITERAL_ARGUMENT + ")?");

    /** configurationMap.get('key') and other methods, configurationMap['key'] and configurationMap.key. */
    private static final Pattern MAP = Pattern.compile("configurationMap\\b(?<![\\w$]configurationMap)(?:\\s*+\\.\\s*+\\w++\\s*+" + LITERAL_ARGUMENT + "|\\s*+\\[\\s*+" + LITERAL + "\\s*+\\]|\\s*+\\.\\s*+(\\w++)(?!\\s*+\\())?");

    /** $('key') in scripts and maps.get('key') in templates: both look in every map, this one included. */
    private static final Pattern ANY_MAP = Pattern.compile("(?:(?<![\\w$])\\$\\s*+|(?<!\\w)maps\\s*+\\.\\s*+get\\s*+)" + LITERAL_ARGUMENT);

    /** $(name): a lookup in every map, with something other than a single string as the key. */
    private static final Pattern ANY_KEY = Pattern.compile("(?<![\\w$])\\$\\s*+\\((?!\\s*+" + LITERAL + "\\s*+[,)])");

    /** ${key}, $!{key}, ${key.method()} and $key in templates. $name( is a function call, not a variable. */
    private static final Pattern VELOCITY = Pattern.compile("\\$!?+(?:\\{([A-Za-z_][\\w-]*+)|([A-Za-z_][\\w-]*+)(?!\\s*+\\())");

    /** The same lookups, with something other than a single string as the key. */
    private static final Pattern WITH_ARGUMENT = Pattern.compile("(?:(?<![\\w$.])\\$cfg\\s*+|(?<![\\w$])configurationMap\\s*+(?:\\.\\s*+(?:get|getOrDefault|containsKey)\\s*+(?=\\()|(?=\\[)))[(\\[]");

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
            Matcher matcher = ANY_KEY.matcher(text);
            while (matcher.find()) {
                references.add(new Reference(null, matcher.start(), "$(...)", true, matcher.end() - 1));
            }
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
                references.add(new Reference(key, matcher.start(), matcher.group() + close, true, -1));
            } else if (key != null) {
                String match = matcher.group().strip();
                references.add(new Reference(unescape(key), matcher.start(), match.endsWith(")") || match.endsWith("]") || !match.contains("(") ? match : match + ", ...)", !onlyConfigurationMap, -1));
            } else if (onlyConfigurationMap) {
                Matcher argument = WITH_ARGUMENT.matcher(text);
                boolean found = argument.find(matcher.start()) && argument.start() == matcher.start();
                references.add(new Reference(null, matcher.start(), matcher.group().strip(), false, found ? argument.end() - 1 : -1));
            }
        }
    }

    static String unescape(String literal) {
        return literal.indexOf('\\') < 0 ? literal : literal.replaceAll("\\\\(.)", "$1");
    }
}
