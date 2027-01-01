package io.github.matthydehoog.configmapgroups;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Plain-Java checks for the search behind Where Used. Run with ./test.sh, like GroupLayoutTest. */
public class UsageFinderTest {

    public static void main(String[] args) {
        // Every way to read an entry, and the key it reads. "?" is a key only known at run time.
        scan("var a = $cfg('db_url');", "db_url");
        scan("$cfg( \"db_url\" )", "db_url");
        scan("$cfg(`db_url`)", "db_url");
        scan("$cfg('it\\'s')", "it's");
        scan("$cfg('a', 'b')", "a");
        scan("configurationMap.get('db.url')", "db.url");
        scan("configurationMap\n  .containsKey(\"a b\")", "a b");
        scan("configurationMap['a']", "a");
        scan("configurationMap.a + 1", "a");
        scan("$('a') + $(\"b\")", "a", "b");
        scan("jdbc:sqlserver://${host}:${port};x=$!{opt}", "host", "port", "opt");
        scan("$host/${name.trim()}/${my-key}", "host", "name", "my-key");
        scan("#if($flag)${maps.get('db.url')}#end", "db.url", "flag", "maps");
        scan("$cfg('site_' + code)", "?");
        scan("$cfg(name)", "?");
        scan("configurationMap.get(name)", "?");
        scan("for (k in configurationMap.keySet()) {}", "?");
        // Other maps, other names and function calls aren't lookups in the configuration map.
        scan("$c('a') + $gc('b') + $(name) + my$cfg('c') + myconfigurationMap.get('d') + channelMap.get('e')", "?");
        scan("costs $5 and 'configuration'");
        scan(null);
        keys();

        // An unfinished string or a very long one must not hang or overflow.
        scan("$cfg('" + "x".repeat(200000), "?");
        scan("$cfg('" + "x".repeat(200000) + "')", "x".repeat(200000));

        String channel = "<channel version=\"4.6.0\"><id>1</id><name>ADT ${a}</name><description>uses $cfg('a')</description>"
                + "<sourceConnector version=\"4.6.0\"><name>sourceConnector</name>"
                + "<properties class=\"com.mirth.TcpReceiverProperties\"><listenerConnectorProperties><port>${a}</port></listenerConnectorProperties>"
                + "<headers class=\"linked-hash-map\"><entry><string>X-Key</string><list><string>${a}</string></list></entry></headers></properties>"
                + "<transformer><elements><com.mirth.JavaScriptStep version=\"4.6.0\"><name>Build</name><sequenceNumber>0</sequenceNumber><enabled>true</enabled>"
                + "<script>// first\nif (configurationMap.containsKey(&apos;a&apos;)) x = $cfg(&apos;a&apos;);\nvar y = $cfg(name);</script></com.mirth.JavaScriptStep>"
                + "<com.mirth.IteratorStep><name>Loop</name><sequenceNumber>1</sequenceNumber><enabled>false</enabled><properties><target>msg</target><children>"
                + "<com.mirth.MapperStep><name>m</name><sequenceNumber>1-0</sequenceNumber><enabled>true</enabled><mapping>$(&apos;a&apos;)</mapping></com.mirth.MapperStep>"
                + "</children></properties></com.mirth.IteratorStep></elements><inboundTemplate encoding=\"base64\">${a}</inboundTemplate></transformer>"
                + "<filter><elements/></filter><enabled>true</enabled></sourceConnector>"
                + "<destinationConnectors><connector><name>To DB</name><properties><password>top-${a}</password><script>$cfg(&quot;a&quot;)</script></properties><enabled>false</enabled></connector></destinationConnectors>"
                + "<deployScript>$cfg(&apos;other&apos;)</deployScript><properties><attachmentProperties><properties><entry><string>javascript.script</string><string>$cfg(&apos;a&apos;)</string></entry></properties></attachmentProperties></properties></channel>";
        UsageFinder finder = new UsageFinder(Set.of("a"));
        finder.channel("ADT", true, channel);
        finder.finish();
        List<String> found = new ArrayList<String>();
        for (Map<String, Object> usage : finder.usages) {
            found.add(usage.get("location") + " | " + usage.get("enabled") + " | " + usage.get("line") + " | " + usage.get("text"));
        }
        equal(found, List.of(
                "Source > Settings > Port | true | 0 | ${a}",
                "Source > Settings > Headers | true | 0 | ${a}",
                "Source > Transformer > Step 0: Build | true | 2 | if (configurationMap.containsKey('a')) x = $cfg('a');",
                "Source > Transformer > Step 1: Loop > Step 1-0: m > Mapping | false | 0 | $('a')",
                "Destination \"To DB\" > Settings > Password | false | 0 | ${a}",
                "Destination \"To DB\" > Settings > Script | false | 0 | $cfg(\"a\")",
                "Channel settings > Attachment properties | true | 0 | $cfg('a')"));
        equal(finder.unresolved.size(), 1);
        equal(finder.unresolved.get(0).get("text"), "var y = $cfg(name);");

        // A channel that isn't valid XML (a control character in a script) is still searched.
        finder = new UsageFinder(Set.of("a"));
        finder.channel("Odd", true, "<channel><deployScript>\u0001 $cfg(&apos;a&apos;)</deployScript></channel>");
        finder.finish();
        equal(finder.usages.size(), 1);

        finder = new UsageFinder(Set.of("a"));
        finder.codeTemplate("Lib", "fn", "return $cfg('a');");
        finder.globalScript("Deploy", "$cfg('a')");
        finder.alert("Down", false, "<alertModel><name>Down</name><enabled>false</enabled><actionGroups><alertActionGroup><subject>${a}</subject></alertActionGroup></actionGroups></alertModel>");
        finder.serverSetting("SMTP password", "x${a}");
        finder.serverSetting("SMTP host", null);
        finder.finish();
        List<String> others = new ArrayList<String>();
        for (Map<String, Object> usage : finder.usages) {
            others.add(usage.get("type") + " | " + usage.get("name") + " | " + usage.get("location") + " | " + usage.get("text"));
        }
        equal(others, List.of(
                "Code template | fn | Library \"Lib\" | return $cfg('a');",
                "Global script | Deploy |  | $cfg('a')",
                "Alert | Down | Subject | ${a}",
                "Server setting | SMTP password |  | ${a}"));

        String json;
        try {
            json = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(Map.of("usages", finder.usages, "hiddenChannels", true));
            UsageReport report = new UsageReport(List.of("b", "a"), json);
            equal(report.summary(), "1 of 2 entries are used, in 4 places.");
            equal(report.unusedKeys(), List.of("b"));
            equal(report.readsOtherMaps(), true);
            equal(report.warnings().size(), 1);
            equal(report.usages.get(2).location, "Subject (disabled)");
            report = new UsageReport(List.of("a"), "{\"usages\":[{\"key\":\"a\",\"location\":\"Source\",\"line\":4,\"through\":\"isOn\"},{\"key\":\"a\",\"location\":\"\",\"pattern\":\"a*\"}]}");
            equal(report.summary(), "\"a\" is used in 1 place, and possibly in 1 more.");
            equal(report.usages.get(0).location + "; " + report.usages.get(1).location, "Source, line 4, through isOn(); Possible: a*");
            equal(new UsageReport(List.of("b"), "{}").summary(), "\"b\" was not found anywhere.");
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }

        String longLine = "a".repeat(300) + "$cfg('k')" + "b".repeat(300);
        String shown = UsageFinder.line(longLine, 300);
        equal(shown.contains("$cfg('k')") && shown.startsWith("...") && shown.endsWith("...") && shown.length() <= 206, true);

        System.out.println("All usage checks passed.");
    }

    /** Lookups whose key isn't written out: each line is key@line, with * for a possible match and > for a call. */
    private static void keys() {
        // The key is given to a helper function.
        find("function isOn(key, dflt) {\n  var v = String($cfg(key) || '');\n}\nisOn('a', true);\nisOn(\"b\", false); // isOn('c')", "a@4>isOn", "b@5>isOn");
        find("var get = function (k) { return configurationMap.containsKey(k) ? configurationMap.get(k) : ''; };\nget('a')", "a@2>get");
        find("const get = k => $cfg(k);\nget('a')", "a@2>get");
        find("function x(k) { return $cfg(k); }\nfunction y(n, k) { return x('site_' + k); }\ny(1, 'one');\ny(2, z);", "site_one@3>y", "site_one@4>y*", "site_two@4>y*");
        find("function f(k) { k = k || 'a'; return $cfg(k); }\nf('b'); f(other);", "a@1", "b@2>f", "?@2>f");
        find("function f(k) { return f(k) + $cfg(k); }", "?@1");
        // Variables, joined strings and choices.
        find("var k = 'a';\n$cfg(k)", "a@2");
        find("var k = 'site_'\n  + 'one';\n$cfg(k)", "site_one@3");
        find("var k = test ? 'a' : (other ? 'b' : 'c');\n$cfg(k)", "a@2", "b@2", "c@2");
        find("$cfg(x ? y ? 'a' : 'b' : 'c')", "a@1", "b@1", "c@1");
        find("$cfg('site_' + name)", "site_one@1*", "site_two@1*");
        find("$cfg(`site_${name}`)", "site_one@1*", "site_two@1*");
        find("$(x + '_one')", "site_one@1*");
        find("$(name) + $(msg['PID'])");
        find("var k = 'a'; k += x;\n$cfg(k)", "?@2", "a@2");
        find("for (var k in list) { $cfg(k); }", "?@1");
        find("configurationMap.keySet()", "?@1");
        find("$cfg(x + '_' + y)", "?@1");
        find("$cfg(msg['PID']['PID.3'].toString())", "?@1");
        find("// $cfg(name)\n/* configurationMap */");
        // A variable with the same name in another function is another variable.
        find("function p() { var k = 'a'; }\nfunction q(k) { return $cfg(k); }\nq('b')", "b@3>q");
        // Quotes and brackets in regular expressions and comments don't confuse it.
        find("var r = s.replace(/['\"{]/g, ''); // it's {\nfunction f(k) { return $cfg(k); }\nf('a')", "a@3>f");

        // A code template's function, called from a channel; not one that the script defines itself.
        UsageFinder finder = new UsageFinder(Set.of("a", "b", "c"));
        finder.globalScript("Deploy", "cfgOr('a', 1)");
        finder.globalScript("Undeploy", "function cfgOr(x) {}\ncfgOr('b')");
        finder.codeTemplate("Lib", "cfgOr", "function cfgOr(key, other) { return $cfg(key) || other; }");
        finder.finish();
        equal(finder.usages.size(), 1);
        equal(finder.usages.get(0).get("name") + " " + finder.usages.get(0).get("through") + " " + finder.usages.get(0).get("text"), "Deploy cfgOr cfgOr('a', 1)");
        equal(finder.unresolved.size(), 0);
    }

    private static void find(String script, String... expected) {
        UsageFinder finder = new UsageFinder(new java.util.TreeSet<String>(List.of("a", "b", "c", "site_one", "site_two")));
        finder.globalScript("Deploy", script);
        finder.finish();
        List<String> found = new ArrayList<String>();
        for (List<Map<String, Object>> list : List.of(finder.unresolved, finder.usages)) {
            for (Map<String, Object> usage : list) {
                found.add(usage.getOrDefault("key", "?") + "@" + Math.max(1, (Integer) usage.get("line")) + (usage.containsKey("through") ? ">" + usage.get("through") : "") + (usage.containsKey("pattern") ? "*" : ""));
            }
        }
        java.util.Collections.sort(found);
        List<String> sorted = new ArrayList<String>(List.of(expected));
        java.util.Collections.sort(sorted);
        if (!sorted.equals(found)) {
            throw new AssertionError(script + "\nexpected " + sorted + "\n but was " + found);
        }
    }

    private static void scan(String text, String... keys) {
        List<String> found = new ArrayList<String>();
        for (ReferenceScanner.Reference reference : ReferenceScanner.scan(text)) {
            found.add(reference.key == null ? "?" : reference.key);
        }
        equal(found, List.of(keys));
    }

    private static void equal(Object actual, Object expected) {
        if (!expected.equals(actual)) {
            throw new AssertionError("expected " + expected + "\n but was " + actual);
        }
    }
}
