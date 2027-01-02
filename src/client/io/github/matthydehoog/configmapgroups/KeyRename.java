package io.github.matthydehoog.configmapgroups;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.regex.Pattern;

/** The rules and wording for giving an entry another key. The web tab has the same ones (layout.js). */
final class KeyRename {

    static final String KEPT = "The value, comment and group stay the same. Click Save afterwards to store the new key.";

    /** What ${name} can read: with any other name, OIE leaves the text as it is. */
    private static final Pattern TEMPLATE_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_-]*");

    private KeyRename() {}

    /** Why an entry can't get this key, or null if it can. */
    static String problem(String newKey, Collection<String> otherKeys) {
        if (newKey.isBlank()) {
            return "Enter a key.";
        }
        for (String other : otherKeys) {
            if (other.equals(newKey)) {
                return "An entry with the key \"" + other + "\" already exists.";
            }
            // The Administrator shows only one of two keys that differ in case, and loses the other on save.
            if (other.equalsIgnoreCase(newKey)) {
                return "The key \"" + other + "\" already exists and differs only in upper and lower case.";
            }
        }
        return null;
    }

    /** Something to know about a key that is allowed, or null. */
    static String hint(String newKey) {
        return newKey.isBlank() || TEMPLATE_NAME.matcher(newKey).matches() ? null : "${...} can't read a key like this. Only scripts can, with $cfg('...').";
    }

    /** What the rename means for the places that were found. usedKey is the key they use now. */
    static List<String> consequences(String usedKey, String currentKey, boolean used) {
        List<String> lines = new ArrayList<String>();
        if (!usedKey.equals(currentKey)) {
            lines.add("On the server this entry is still called \"" + usedKey + "\", so these are the places that use that key.");
        }
        if (used) {
            lines.add("The places below are not changed. After you save, they don't find the entry until you change the key there too.");
            lines.add("Missing / Unused shows which places still use the old key.");
        }
        return lines;
    }
}
