package io.github.matthydehoog.configmapgroups;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The names that ${name} and $('name') can find outside the configuration map: variables that OIE
 * sets itself, and variables that a channel or script puts in the channel map, global map and so on.
 * A name that is known here is not reported as a missing configuration map entry.
 */
final class KnownNames {

    /** Set for every message or template, see ValueReplacer, MirthAttachmentHandlerProvider and Constants in the engine. */
    private static final Set<String> ALWAYS = Set.of("date", "DATE", "COUNT", "UUID", "SYSTIME", "XmlUtil", "JsonUtil", "HASH", "maps", "ATTACH", "DICOMMESSAGE", "message", "channelName", "channelId",
            "originalFilename", "destinationSet", "batchId", "batchComplete", "batchSequenceId", "reprocessed", "replaced",
            "sourceChannelId", "sourceChannelIds", "sourceMessageId", "sourceMessageIds");

    /** Set for an alert, see Alert and DefaultAlertWorker in the engine. */
    private static final Set<String> ALERT = Set.of("alertId", "alertName", "serverId", "serverName", "date", "systemTime", "channelId", "channelName", "connectorName", "connectorType", "error",
            "errorMessage", "errorType", "messageId");

    /** What a source connector puts in the source map. */
    private static final Map<String, Set<String>> SOURCE_CONNECTORS = Map.of(
            "HTTP Listener", Set.of("remoteAddress", "remotePort", "localAddress", "localPort", "method", "url", "uri", "protocol", "query", "contextPath", "headers", "parameters"),
            "TCP Listener", Set.of("remoteAddress", "remotePort", "localAddress", "localPort"),
            "File Reader", Set.of("fileDirectory", "fileSize", "fileLastModified", "pollId", "pollSequenceId", "pollComplete"),
            "DICOM Listener", Set.of("localApplicationEntityTitle", "remoteApplicationEntityTitle", "remoteAddress", "remotePort", "localAddress", "localPort", "associateACProtocolVersion",
                    "associateACImplClassUID", "associateACImplVersionName", "associateACApplicationContext", "associateACPresentationContexts", "associateRQProtocolVersion", "associateRQImplClassUID",
                    "associateRQImplVersionName", "associateRQApplicationContext", "associateRQPresentationContexts", "username", "passcode", "userIdentityType"));

    /** d1, d2...: the responses of the destinations. */
    private static final Pattern RESPONSE = Pattern.compile("d\\d+");

    /** map.put(name, value) or $c(name, value); group 1 is the map, or group 2 the function. */
    static final Pattern PUT = Pattern.compile("(?:(?<![\\w$])([\\w$]++)\\s*+\\.\\s*+put|(?<![\\w$.])\\$(co|c|s|gc|g|r|cfg))\\s*+\\(");

    /** #set($name = ...), #foreach($name in ...) and #define($name) in a template. */
    private static final Pattern VELOCITY_SET = Pattern.compile("#\\{?(?:set|foreach|define)\\}?\\s*+\\(\\s*+\\$!?+\\{?+([\\w-]++)");

    /** These maps exist once per channel. Other maps are shared, or it isn't known where they go. */
    private static final Set<String> CHANNEL_MAPS = Set.of("channelMap", "connectorMap", "sourceMap", "responseMap", "globalChannelMap", "c", "co", "s", "r", "gc");

    /** The channel a name was put in; null is every channel. */
    private final Map<String, Set<String>> exact = new HashMap<String, Set<String>>();
    private final Map<String, List<KeyResolver.Match>> partial = new HashMap<String, List<KeyResolver.Match>>();

    void add(String channel, String name) {
        exact.computeIfAbsent(channel, c -> new HashSet<String>()).add(name.strip());
    }

    void addSourceConnector(String channel, String transport) {
        SOURCE_CONNECTORS.getOrDefault(transport, Set.of()).forEach(name -> add(channel, name));
    }

    /** A name that a script puts in a map, or the known part of one. */
    void add(String channel, KeyResolver.Match name) {
        if (name.isExact()) {
            add(channel, name.key);
        } else if (!name.isUnknown()) {
            partial.computeIfAbsent(channel, c -> new ArrayList<KeyResolver.Match>()).add(name);
        }
    }

    /** True if the map that is matched by PUT exists once per channel. */
    static boolean isChannelMap(Matcher put) {
        return CHANNEL_MAPS.contains(put.group(1) == null ? put.group(2) : put.group(1));
    }

    boolean contains(String channel, boolean alert, String name) {
        return ALWAYS.contains(name) || alert && ALERT.contains(name) || RESPONSE.matcher(name).matches() || isPut(channel, name) || channel != null && isPut(null, name);
    }

    private boolean isPut(String channel, String name) {
        return exact.getOrDefault(channel, Set.of()).contains(name) || partial.getOrDefault(channel, List.of()).stream().anyMatch(match -> match.matches(name));
    }

    /** True if the template gives the name a value itself. */
    static boolean isSetIn(String template, String name) {
        Matcher matcher = VELOCITY_SET.matcher(template);
        while (matcher.find()) {
            if (matcher.group(1).equals(name)) {
                return true;
            }
        }
        return false;
    }
}
