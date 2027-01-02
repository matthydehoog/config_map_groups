package io.github.matthydehoog.configmapgroups;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Works out which keys a lookup such as $cfg(name) can read, from the code around it: strings that
 * are joined, a choice between strings, variables, and functions that get the key as a parameter,
 * also when such a function is a code template that other scripts call.
 */
final class KeyResolver {

    /** Stands for a part of the key that isn't known. */
    private static final String UNKNOWN = "\u0000";
    private static final int MAX_DEPTH = 6;
    private static final int MAX_KEYS = 200;

    private static final Pattern NAME = Pattern.compile("[A-Za-z_$][\\w$]*");
    private static final Pattern CONVERSION = Pattern.compile("^(?:String\\s*\\((.*)\\)|(.*)\\.(?:trim|toString)\\s*\\(\\s*\\))$", Pattern.DOTALL);

    /** Text before a name that makes it a part of a longer name, or the definition of the function. */
    private static final Pattern NOT_A_CALL = Pattern.compile("(?:[\\w$]|\\bfunction\\s+)$");

    /** A key, or the known parts of one, and the place to show for it. */
    static final class Match {
        final String key;
        final Script script;
        final int position;
        /** The function the key is given to, or null if the lookup itself is shown. */
        final String through;
        /** Made when it is first asked for: a key with unknown parts is compared with every entry. */
        private Pattern regex;

        private Match(String key, Script script, int position, String through) {
            this.key = key;
            this.script = script;
            this.position = position;
            this.through = through;
        }

        private Match with(String newKey) {
            return new Match(newKey, script, position, through);
        }

        /** True if nothing useful is known about the key. */
        boolean isUnknown() {
            return !isExact() && key.replaceAll("[^\\p{L}\\p{N}]", "").length() < 2;
        }

        boolean isExact() {
            return !key.contains(UNKNOWN);
        }

        boolean matches(String candidate) {
            if (isExact()) {
                return key.equals(candidate);
            }
            if (regex == null) {
                StringBuilder parts = new StringBuilder();
                for (String part : key.split(UNKNOWN, -1)) {
                    parts.append(parts.length() == 0 ? "" : ".*").append(Pattern.quote(part));
                }
                regex = Pattern.compile(parts.toString(), Pattern.DOTALL);
            }
            return regex.matcher(candidate).matches();
        }

        /** The key for display, such as site_*. */
        String pattern() {
            return key.replace(UNKNOWN, "*");
        }
    }

    private final Collection<Script> all;
    private final Map<Script, Boolean> shared = new IdentityHashMap<Script, Boolean>();

    /**
     * @param all    every script, to find calls in
     * @param shared the code templates, whose functions the other scripts can call
     */
    KeyResolver(Collection<Script> all, Collection<Script> shared) {
        this.all = all;
        shared.forEach(script -> this.shared.put(script, true));
    }

    /** The keys a lookup can read. The argument is the position of its opening bracket. */
    List<Match> resolve(Script script, int position, int argument) {
        List<int[]> arguments = argument < 0 ? null : script.arguments(argument);
        Match here = new Match(UNKNOWN, script, position, null);
        return arguments == null ? List.of(here) : expression(script, arguments.get(0)[0], arguments.get(0)[1], here, new HashSet<Object>());
    }

    private List<Match> expression(Script script, int from, int to, Match at, Set<Object> visited) {
        int start = from;
        int end = to;
        while (start < end && Character.isWhitespace(script.code().charAt(start))) {
            start++;
        }
        while (end > start && Character.isWhitespace(script.code().charAt(end - 1))) {
            end--;
        }
        if (start == end || visited.size() > MAX_DEPTH) {
            return List.of(at.with(UNKNOWN));
        }
        if (script.code().charAt(start) == '(') {
            List<int[]> inner = script.arguments(start);
            if (inner != null && inner.size() == 1 && inner.get(0)[1] == end - 1) {
                return expression(script, start + 1, end - 1, at, visited);
            }
        }

        // a ? b : c
        List<Integer> questions = script.find(start, end, "?");
        if (!questions.isEmpty() && !script.code().startsWith("??", questions.get(0)) && !script.code().startsWith("?.", questions.get(0))) {
            int colons = 0;
            for (int colon : script.find(start, end, ":")) {
                colons++;
                // The colon of the first question mark is the first one that leaves none open.
                if (questions.stream().filter(question -> question < colon).count() == colons) {
                    return join(expression(script, questions.get(0) + 1, colon, at, visited), expression(script, colon + 1, end, at, visited));
                }
            }
            return List.of(at.with(UNKNOWN));
        }
        // a || b
        List<Integer> ors = script.find(start, end, "||");
        if (!ors.isEmpty()) {
            return join(expression(script, start, ors.get(0), at, visited), expression(script, ors.get(0) + 2, end, at, visited));
        }
        // a + b
        List<Integer> pluses = script.find(start, end, "+");
        if (!pluses.isEmpty()) {
            List<Match> keys = expression(script, start, pluses.get(0), at, visited);
            for (int i = 0; i < pluses.size(); i++) {
                keys = concat(keys, expression(script, pluses.get(i) + 1, i + 1 < pluses.size() ? pluses.get(i + 1) : end, at, visited), at);
            }
            return keys;
        }

        String text = script.text.substring(start, end);
        char quote = text.charAt(0);
        if ((quote == '\'' || quote == '"' || quote == '`') && text.length() > 1 && script.code().indexOf(quote, start + 1) == end - 1) {
            String value = text.substring(1, text.length() - 1);
            if (quote == '`') {
                value = value.replaceAll("\\$\\{[^}]*\\}", UNKNOWN);
            }
            return List.of(at.with(ReferenceScanner.unescape(value)));
        }
        if (NAME.matcher(text).matches()) {
            return variable(script, text, start, at, visited);
        }
        Matcher conversion = CONVERSION.matcher(text);
        if (conversion.matches()) {
            int group = conversion.group(1) == null ? 2 : 1;
            return expression(script, start + conversion.start(group), start + conversion.end(group), at, visited);
        }
        return List.of(at.with(UNKNOWN));
    }

    private List<Match> variable(Script script, String name, int position, Match at, Set<Object> visited) {
        List<Script.Function> scopes = new ArrayList<Script.Function>(script.around(position));
        scopes.add(null);
        for (Script.Function scope : scopes) {
            List<Object> id = new ArrayList<Object>(List.of(System.identityHashCode(script), name));
            id.add(scope);
            int parameter = scope == null ? -1 : scope.parameters.indexOf(name);
            List<int[]> values = assignments(script, name, scope);
            if (parameter < 0 && values.isEmpty()) {
                continue;
            }
            if (visited.contains(id)) {
                // key = key || 'default': the other values of key are already being followed.
                return List.of();
            }
            Set<Object> inside = new HashSet<Object>(visited);
            inside.add(id);
            List<Match> keys = new ArrayList<Match>();
            if (parameter >= 0) {
                keys.addAll(calls(script, scope, parameter, at, inside));
            }
            for (int[] value : values) {
                keys = join(keys, value == null ? List.of(at.with(UNKNOWN)) : expression(script, value[0], value[1], at, inside));
            }
            return keys;
        }
        return List.of(at.with(UNKNOWN));
    }

    /** The values given to a variable directly in a function, or outside all functions. Null is a value that can't be followed. */
    private static List<int[]> assignments(Script script, String name, Script.Function scope) {
        List<int[]> values = new ArrayList<int[]>();
        Matcher matcher = Pattern.compile("(?<![\\w$.])" + Pattern.quote(name) + "(?:\\s*+(=(?![=>])|\\+=|\\+\\+)|\\s++(?:in|of)\\b)").matcher(script.code());
        while (matcher.find()) {
            List<Script.Function> around = script.around(matcher.start());
            if ((around.isEmpty() ? null : around.get(0)) != scope) {
                continue;
            }
            if (!"=".equals(matcher.group(1))) {
                values.add(null);
                continue;
            }
            int end = matcher.end();
            int depth = 0;
            for (; end < script.code().length(); end++) {
                char c = script.code().charAt(end);
                if (c == '(' || c == '[' || c == '{') {
                    depth++;
                } else if (c == ')' || c == ']' || c == '}') {
                    depth--;
                }
                if (depth < 0 || depth == 0 && (c == ';' || c == ',' || c == '\n' && !continues(script.code(), matcher.end(), end))) {
                    break;
                }
            }
            values.add(new int[] { matcher.end(), end });
        }
        return values;
    }

    /** True if the expression goes on after the line break at the position. */
    private static boolean continues(String code, int start, int position) {
        String before = code.substring(start, position).strip();
        int next = position;
        while (next < code.length() && Character.isWhitespace(code.charAt(next))) {
            next++;
        }
        return before.isEmpty() || "+|?:&".indexOf(before.charAt(before.length() - 1)) >= 0 || next < code.length() && "+|?:&.".indexOf(code.charAt(next)) >= 0;
    }

    /** What the callers of a function pass for a parameter. */
    private List<Match> calls(Script script, Script.Function function, int parameter, Match at, Set<Object> visited) {
        List<Match> keys = new ArrayList<Match>();
        if (function.name != null) {
            Pattern call = Pattern.compile(Pattern.quote(function.name) + "\\s*+\\(");
            for (Script caller : shared.containsKey(script) ? all : List.of(script)) {
                if (!caller.text.contains(function.name) || caller != script && caller.functions().stream().anyMatch(own -> function.name.equals(own.name))) {
                    continue;
                }
                Matcher matcher = call.matcher(caller.code());
                while (matcher.find()) {
                    String before = caller.code().substring(Math.max(0, matcher.start() - 20), matcher.start());
                    if (NOT_A_CALL.matcher(before).find()) {
                        continue;
                    }
                    List<int[]> arguments = caller.arguments(matcher.end() - 1);
                    if (arguments != null && arguments.size() > parameter) {
                        Match there = new Match(UNKNOWN, caller, matcher.start(), function.name);
                        keys = join(keys, expression(caller, arguments.get(parameter)[0], arguments.get(parameter)[1], there, visited));
                    }
                }
            }
        }
        return keys.isEmpty() ? List.of(at.with(UNKNOWN)) : keys;
    }

    private static List<Match> join(List<Match> a, List<Match> b) {
        List<Match> all = new ArrayList<Match>(a);
        all.addAll(b);
        return all;
    }

    private static List<Match> concat(List<Match> left, List<Match> right, Match at) {
        if (left.size() * right.size() > MAX_KEYS) {
            return List.of(at.with(UNKNOWN));
        }
        Set<Match> keys = new LinkedHashSet<Match>();
        for (Match a : left) {
            for (Match b : right) {
                // Show the call that gives a part of the key, rather than the lookup itself.
                keys.add((a.script != at.script || a.position != at.position ? a : b).with(a.key + b.key));
            }
        }
        return new ArrayList<Match>(keys);
    }
}
