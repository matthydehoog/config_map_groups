package io.github.matthydehoog.configmapgroups;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The structure of a script that KeyResolver needs: where the strings, comments and functions are.
 * It is not a JavaScript parser. It is made so that code it doesn't understand gives no answer.
 */
final class Script {

    private static final char IN_STRING = '\u0001';

    private static final Pattern FUNCTION = Pattern.compile("function\\b\\s*+([\\w$]*+)\\s*+\\(([^()]*+)\\)\\s*+\\{");
    /** The name before a function that has none of its own: name = function() or name: function(). */
    private static final Pattern NAME_BEFORE = Pattern.compile("([\\w$]++)\\s*+[:=]\\s*+$");
    private static final Pattern ARROW = Pattern.compile("([\\w$]++)\\s*+[:=]\\s*+(?:\\(([^()]*+)\\)|([\\w$]++))\\s*+=>\\s*+");

    static final class Function {
        final String name;
        final List<String> parameters = new ArrayList<String>();
        final int start;
        final int end;

        Function(String name, String parameters, int start, int end) {
            this.name = name;
            for (String parameter : parameters.split(",")) {
                this.parameters.add(parameter.replaceAll("=.*", "").strip());
            }
            this.start = start;
            this.end = end;
        }
    }

    final String text;
    private String code;
    private List<Function> functions;

    Script(String text) {
        this.text = text;
    }

    /** The text, equally long, with comments blanked out and the inside of strings replaced. Quotes are kept. */
    String code() {
        // Made when it is first asked for: most scripts never need it.
        if (code == null) {
            code = mask(text);
        }
        return code;
    }

    List<Function> functions() {
        if (functions == null) {
            functions = findFunctions(code());
        }
        return functions;
    }

    private List<Function> findFunctions(String code) {
        List<Function> functions = new ArrayList<Function>();
        Matcher matcher = FUNCTION.matcher(code);
        while (matcher.find()) {
            int start = matcher.start();
            if (start > 0 && Character.isJavaIdentifierPart(code.charAt(start - 1))) {
                continue;
            }
            String name = matcher.group(1);
            if (name.isEmpty()) {
                Matcher before = NAME_BEFORE.matcher(code.substring(Math.max(0, start - 100), start));
                name = before.find() ? before.group(1) : null;
            }
            functions.add(new Function(name, matcher.group(2), matcher.end(), close(matcher.end() - 1)));
        }
        matcher = ARROW.matcher(code);
        while (code.contains("=>") && matcher.find()) {
            int start = matcher.end();
            int end = start;
            if (start < code.length() && code.charAt(start) == '{') {
                end = close(start);
            } else {
                while (end < code.length() && code.charAt(end) != ';' && code.charAt(end) != '\n') {
                    end++;
                }
            }
            functions.add(new Function(matcher.group(1), matcher.group(2) == null ? matcher.group(3) : matcher.group(2), start, end));
        }
        return functions;
    }

    boolean isComment(int position) {
        return code().charAt(position) == ' ' && text.charAt(position) != ' ';
    }

    /** The functions around a position, the innermost first. */
    List<Function> around(int position) {
        List<Function> around = new ArrayList<Function>();
        for (Function function : functions()) {
            if (function.start <= position && position < function.end) {
                around.add(function);
            }
        }
        around.sort((a, b) -> Integer.compare(b.start, a.start));
        return around;
    }

    /** The start and end of each argument after the bracket at the position, or null if it isn't closed. */
    List<int[]> arguments(int open) {
        int end = open < code().length() && "([".indexOf(code().charAt(open)) >= 0 ? close(open) : code().length();
        if (end >= code().length()) {
            return null;
        }
        List<int[]> arguments = new ArrayList<int[]>();
        int start = open + 1;
        for (int comma : find(start, end, ",")) {
            arguments.add(new int[] { start, comma });
            start = comma + 1;
        }
        arguments.add(new int[] { start, end });
        return arguments;
    }

    /** Where an operator occurs between the positions, not counting those inside brackets or strings. */
    List<Integer> find(int start, int end, String operator) {
        List<Integer> found = new ArrayList<Integer>();
        int depth = 0;
        for (int i = start; i < end; i++) {
            char c = code().charAt(i);
            if (c == '(' || c == '[' || c == '{') {
                depth++;
            } else if (c == ')' || c == ']' || c == '}') {
                depth--;
            } else if (depth == 0 && code().startsWith(operator, i)) {
                found.add(i);
                i += operator.length() - 1;
            }
        }
        return found;
    }

    /** The position of the bracket that closes the one at the position, or the length of the text. */
    private int close(int open) {
        int depth = 0;
        for (int i = open; i < code().length(); i++) {
            char c = code().charAt(i);
            if (c == '(' || c == '[' || c == '{') {
                depth++;
            } else if ((c == ')' || c == ']' || c == '}') && --depth == 0) {
                return i;
            }
        }
        return code().length();
    }

    private static String mask(String text) {
        char[] code = text.toCharArray();
        // The last character that isn't white space, to tell a division from a regular expression.
        char previous = '(';
        for (int i = 0; i < code.length; i++) {
            char c = code[i];
            char next = i + 1 < code.length ? code[i + 1] : 0;
            if (c == '/' && (next == '/' || next == '*')) {
                int end = text.indexOf(next == '/' ? "\n" : "*/", i + 2);
                end = end < 0 ? code.length : next == '/' ? end : end + 2;
                for (; i < end; i++) {
                    code[i] = ' ';
                }
                i--;
            } else if (c == '\'' || c == '"' || c == '`' || c == '/' && "(,=:[!&|?{};+".indexOf(previous) >= 0) {
                boolean inClass = false;
                for (i++; i < code.length; i++) {
                    char s = code[i];
                    if (s == '\n' && c != '`' || s == c && !inClass) {
                        break;
                    }
                    if (c == '/' && (s == '[' || s == ']')) {
                        inClass = s == '[';
                    }
                    code[i] = IN_STRING;
                    if (s == '\\' && i + 1 < code.length && code[i + 1] != '\n') {
                        code[++i] = IN_STRING;
                    }
                }
                previous = c;
            } else if (!Character.isWhitespace(c)) {
                previous = c;
            }
        }
        return new String(code);
    }
}
