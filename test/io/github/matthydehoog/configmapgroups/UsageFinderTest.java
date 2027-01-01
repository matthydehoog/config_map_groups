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
        scan("$c('a') + $gc('b') + $(name) + my$cfg('c') + myconfigurationMap.get('d') + channelMap.get('e')");
        scan("costs $5 and 'configuration'");
        scan(null);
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
        equal(finder.usages.size(), 1);

        finder = new UsageFinder(Set.of("a"));
        finder.codeTemplate("Lib", "fn", "return $cfg('a');");
        finder.globalScript("Deploy", "$cfg('a')");
        finder.alert("Down", false, "<alertModel><name>Down</name><enabled>false</enabled><actionGroups><alertActionGroup><subject>${a}</subject></alertActionGroup></actionGroups></alertModel>");
        finder.serverSetting("SMTP password", "x${a}");
        finder.serverSetting("SMTP host", null);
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
            equal(new UsageReport(List.of("b"), "{}").summary(), "\"b\" was not found anywhere.");
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }

        String longLine = "a".repeat(300) + "$cfg('k')" + "b".repeat(300);
        String shown = UsageFinder.line(longLine, 300);
        equal(shown.contains("$cfg('k')") && shown.startsWith("...") && shown.endsWith("...") && shown.length() <= 206, true);

        System.out.println("All usage checks passed.");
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
