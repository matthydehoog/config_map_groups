package io.github.matthydehoog.configmapgroups;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;

/**
 * Collects where configuration map entries are used: give it each channel, script, code template
 * and alert, and it keeps the lookups of the keys it was made for.
 *
 * Channels and alerts are read as XML rather than through the model classes, so the settings of
 * every connector and step are searched, also those of other extensions.
 */
final class UsageFinder {

    static final String CHANNEL = "Channel";
    static final String CODE_TEMPLATE = "Code template";
    static final String GLOBAL_SCRIPT = "Global script";
    static final String ALERT = "Alert";
    static final String SERVER_SETTING = "Server setting";

    private static final int MAX_LINE = 200;

    /** Not used when a message is processed: free text, sample messages and export metadata. */
    private static final Set<String> SKIPPED = Set.of("description", "exportData", "codeTemplateLibraries", "inboundTemplate", "outboundTemplate");

    /** Elements XStream adds around values; the field name is on an element above them. */
    private static final Set<String> UNNAMED = Set.of("entry", "string", "list", "map", "set", "linked-hash-map", "tree-map", "linked-list", "properties", "property", "default", "null");

    private static final Map<String, String> CHANNEL_SCRIPTS = Map.of(
            "preprocessingScript", "Preprocessor script",
            "postprocessingScript", "Postprocessor script",
            "deployScript", "Deploy script",
            "undeployScript", "Undeploy script");

    private final Set<String> keys;
    private final List<Source> sources = new ArrayList<Source>();

    /** One entry per place that uses a key, as it is sent to the client. */
    final List<Map<String, Object>> usages = new ArrayList<Map<String, Object>>();
    /** Lookups whose key could not be worked out. */
    final List<Map<String, Object>> unresolved = new ArrayList<Map<String, Object>>();

    UsageFinder(Set<String> keys) {
        this.keys = keys;
    }

    void channel(String name, boolean enabled, String xml) {
        Element root = parse(xml);
        if (root == null) {
            text(new Place(CHANNEL, name, enabled), "", unescapeXml(xml));
            return;
        }
        Place channel = new Place(CHANNEL, name, enabled);
        for (Element child : children(root)) {
            String tag = child.getTagName();
            if (CHANNEL_SCRIPTS.containsKey(tag)) {
                text(channel.in(CHANNEL_SCRIPTS.get(tag)), tag, child.getTextContent());
            } else if (tag.equals("sourceConnector")) {
                connector(channel.in("Source"), child);
            } else if (tag.equals("destinationConnectors")) {
                for (Element destination : children(child)) {
                    connector(channel.in("Destination \"" + childText(destination, "name") + "\"").enabled(isEnabled(destination)), destination);
                }
            } else if (!tag.equals("name")) {
                settings(channel.in("Channel settings"), child, null);
            }
        }
    }

    private void connector(Place place, Element connector) {
        for (Element child : children(connector)) {
            switch (child.getTagName()) {
                case "name":
                    break;
                case "filter":
                    elements(place.in("Filter"), child, "Rule");
                    break;
                case "transformer":
                    elements(place.in("Transformer"), child, "Step");
                    break;
                case "responseTransformer":
                    elements(place.in("Response transformer"), child, "Step");
                    break;
                default:
                    settings(place.in("Settings"), child, null);
            }
        }
    }

    /** The steps or rules of a transformer, filter or iterator, and its other settings. */
    private void elements(Place place, Element parent, String kind) {
        for (Element child : children(parent)) {
            if (child.getTagName().equals("elements") || child.getTagName().equals("children")) {
                for (Element element : children(child)) {
                    String name = childText(element, "name");
                    Place step = place.in(kind + " " + childText(element, "sequenceNumber") + (name.isBlank() ? "" : ": " + name)).enabled(isEnabled(element));
                    for (Element setting : children(element)) {
                        if (setting.getTagName().equals("properties")) {
                            // An iterator holds its own steps.
                            elements(step, setting, kind);
                        } else if (setting.getTagName().equals("script")) {
                            // The code of a step or rule needs no field name.
                            text(step, "script", setting.getTextContent());
                        } else if (!setting.getTagName().equals("name")) {
                            settings(step, setting, null);
                        }
                    }
                }
            } else {
                settings(place, child, null);
            }
        }
    }

    private void settings(Place place, Element element, String field) {
        String tag = element.getTagName();
        if (SKIPPED.contains(tag)) {
            return;
        }
        // Names with a dot are class names, not field names.
        String name = UNNAMED.contains(tag) || tag.indexOf('.') >= 0 ? field : tag;
        List<Element> children = children(element);
        if (children.isEmpty()) {
            text(name == null ? place : place.in(label(name)), name, element.getTextContent());
            return;
        }
        for (Element child : children) {
            settings(place, child, name);
        }
    }

    void alert(String name, boolean enabled, String xml) {
        Place alert = new Place(ALERT, name, enabled);
        Element root = parse(xml);
        if (root == null) {
            text(alert, "", unescapeXml(xml));
            return;
        }
        for (Element child : children(root)) {
            if (!child.getTagName().equals("name")) {
                settings(alert, child, null);
            }
        }
    }

    void codeTemplate(String library, String name, String code) {
        text(new Place(CODE_TEMPLATE, name, true).in("Library \"" + library + "\""), "code", code);
    }

    void globalScript(String name, String script) {
        text(new Place(GLOBAL_SCRIPT, name, true), "script", script);
    }

    void serverSetting(String name, String value) {
        text(new Place(SERVER_SETTING, name, true), name, value);
    }

    /** A piece of text to search. */
    private static final class Source {
        final Place place;
        final String field;
        final Script script;

        Source(Place place, String field, Script script) {
            this.place = place;
            this.field = field;
            this.script = script;
        }
    }

    private void text(Place place, String field, String text) {
        if (text != null && !text.isBlank()) {
            sources.add(new Source(place, field, new Script(text)));
        }
    }

    /** Searches everything that was added. Call it once, after adding everything: helper functions are followed between scripts. */
    void finish() {
        Map<Script, Integer> order = new IdentityHashMap<Script, Integer>();
        List<Script> scripts = new ArrayList<Script>();
        List<Script> shared = new ArrayList<Script>();
        for (Source source : sources) {
            order.put(source.script, scripts.size());
            scripts.add(source.script);
            if (source.place.type.equals(CODE_TEMPLATE)) {
                shared.add(source.script);
            }
        }
        KeyResolver resolver = new KeyResolver(scripts, shared);

        List<Found> found = new ArrayList<Found>();
        for (int i = 0; i < sources.size(); i++) {
            Script script = sources.get(i).script;
            for (ReferenceScanner.Reference reference : ReferenceScanner.scan(script.text)) {
                if (reference.key != null) {
                    if (keys.contains(reference.key)) {
                        found.add(new Found(i, reference.start, lineStart(script, reference.start), reference.key, null, null, reference));
                    }
                    continue;
                }
                if (script.isComment(reference.start)) {
                    continue;
                }
                for (KeyResolver.Match match : resolver.resolve(script, reference.start, reference.argument)) {
                    int source = order.get(match.script);
                    if (match.isUnknown()) {
                        // $(name) is mostly used for the other maps.
                        if (!reference.otherMaps) {
                            found.add(new Found(source, match.position, lineStart(match.script, match.position), null, null, match.through, reference));
                        }
                        continue;
                    }
                    for (String key : keys) {
                        if (match.matches(key)) {
                            found.add(new Found(source, match.position, lineStart(match.script, match.position), key, match.isExact() ? null : match.pattern(), match.through, reference));
                        }
                    }
                }
            }
        }

        // A certain use before a possible one on the same line, so that the certain one is kept.
        found.sort(Comparator.<Found>comparingInt(f -> f.source).thenComparingInt(f -> f.lineStart).thenComparing(f -> f.pattern != null).thenComparingInt(f -> f.position));
        Set<String> seen = new HashSet<String>();
        for (Found f : found) {
            Source source = sources.get(f.source);
            String text = source.script.text;
            // containsKey('a') followed by get('a') on the same line is one place, not two.
            if (!seen.add(f.source + " " + f.lineStart + " " + (f.key == null ? "" : "=" + f.key))) {
                continue;
            }
            Map<String, Object> usage = new LinkedHashMap<String, Object>();
            if (f.key != null) {
                usage.put("key", f.key);
            }
            usage.put("type", source.place.type);
            usage.put("name", source.place.name);
            usage.put("enabled", source.place.enabled);
            usage.put("location", source.place.location);
            usage.put("reference", f.reference.text);
            usage.put("otherMaps", f.reference.otherMaps);
            if (f.pattern != null) {
                usage.put("pattern", f.pattern);
            }
            if (f.through != null) {
                usage.put("through", f.through);
            }
            usage.put("line", text.strip().indexOf('\n') >= 0 ? lineNumber(text, f.position) : 0);
            // A password setting can hold more than the reference; don't send the rest of it.
            usage.put("text", isSecret(source.field) ? f.reference.text : line(text, f.position));
            (f.key == null ? unresolved : usages).add(usage);
        }
    }

    private static int lineStart(Script script, int position) {
        return script.text.lastIndexOf('\n', position - 1) + 1;
    }

    /** One use of a key, or a lookup that could not be worked out (the key is null). */
    private static final class Found {
        final int source;
        final int position;
        final int lineStart;
        final String key;
        /** Such as site_* when only a part of the key is known, otherwise null. */
        final String pattern;
        final String through;
        final ReferenceScanner.Reference reference;

        Found(int source, int position, int lineStart, String key, String pattern, String through, ReferenceScanner.Reference reference) {
            this.source = source;
            this.position = position;
            this.lineStart = lineStart;
            this.key = key;
            this.pattern = pattern;
            this.through = through;
            this.reference = reference;
        }
    }

    private static boolean isSecret(String field) {
        String name = field == null ? "" : field.toLowerCase(Locale.ROOT);
        return name.contains("password") || name.contains("secret") || name.contains("passphrase") || name.contains("credentials");
    }

    private static int lineNumber(String text, int position) {
        int line = 1;
        for (int i = 0; i < position; i++) {
            if (text.charAt(i) == '\n') {
                line++;
            }
        }
        return line;
    }

    /** The line at the position, or the part of it around the position when it is long. */
    static String line(String text, int position) {
        int start = text.lastIndexOf('\n', position - 1) + 1;
        int end = text.indexOf('\n', position);
        end = end < 0 ? text.length() : end;
        boolean cutStart = false;
        boolean cutEnd = false;
        if (end - start > MAX_LINE) {
            int from = Math.max(start, Math.min(position - MAX_LINE / 4, end - MAX_LINE));
            cutStart = from > start;
            cutEnd = from + MAX_LINE < end;
            start = from;
            end = Math.min(end, from + MAX_LINE);
        }
        return (cutStart ? "..." : "") + text.substring(start, end).strip() + (cutEnd ? "..." : "");
    }

    /** "remoteAddress" becomes "Remote address". */
    static String label(String field) {
        String words = field.replaceAll("(?<=[a-z0-9])(?=[A-Z])", " ").toLowerCase(Locale.ROOT);
        return words.isEmpty() ? words : Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }

    private static boolean isEnabled(Element element) {
        return !"false".equals(childText(element, "enabled"));
    }

    private static String childText(Element parent, String tag) {
        for (Element child : children(parent)) {
            if (child.getTagName().equals(tag)) {
                return child.getTextContent();
            }
        }
        return "";
    }

    private static List<Element> children(Element parent) {
        List<Element> children = new ArrayList<Element>();
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element) {
                children.add((Element) node);
            }
        }
        return children;
    }

    /** Returns null for text that isn't valid XML, such as a script with a control character in it. */
    private static Element parse(String xml) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            javax.xml.parsers.DocumentBuilder builder = factory.newDocumentBuilder();
            builder.setErrorHandler(null);
            return builder.parse(new InputSource(new StringReader(xml))).getDocumentElement();
        } catch (Exception e) {
            return null;
        }
    }

    private static String unescapeXml(String xml) {
        return xml.replace("&apos;", "'").replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">").replace("&#xd;", "").replace("&amp;", "&");
    }

    private static final class Place {
        final String type;
        final String name;
        final boolean enabled;
        final String location;

        Place(String type, String name, boolean enabled) {
            this(type, name, enabled, "");
        }

        private Place(String type, String name, boolean enabled, String location) {
            this.type = type;
            this.name = name;
            this.enabled = enabled;
            this.location = location;
        }

        Place in(String part) {
            return new Place(type, name, enabled, location.isEmpty() ? part : location + " > " + part);
        }

        /** Something in a disabled part is disabled too. */
        Place enabled(boolean partEnabled) {
            return new Place(type, name, enabled && partEnabled, location);
        }
    }
}
