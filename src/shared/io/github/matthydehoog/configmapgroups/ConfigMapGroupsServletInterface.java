package io.github.matthydehoog.configmapgroups;

import java.util.Map;
import java.util.Set;

import javax.ws.rs.Consumes;
import javax.ws.rs.GET;
import javax.ws.rs.POST;
import javax.ws.rs.Path;
import javax.ws.rs.Produces;
import javax.ws.rs.core.MediaType;

import com.mirth.connect.client.core.ClientException;
import com.mirth.connect.client.core.api.BaseServletInterface;
import com.mirth.connect.client.core.api.MirthOperation;
import com.mirth.connect.client.core.api.Param;
import com.mirth.connect.util.ConfigurationProperty;

/**
 * REST API of the Configuration Map Groups plugin, under /api/extensions/configmapgroups.
 *
 * The tab reads the configuration map through this call rather than the engine's
 * GET /server/configurationMap. That call needs the engine's View Configuration Map, which also
 * shows the built-in Configuration Map tab. Reading through the plugin needs View Config Map
 * Groups instead, so a role can see the entries here while the built-in tab stays hidden.
 */
@Path("/extensions/configmapgroups")
@Consumes({ MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON })
@Produces({ MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON })
public interface ConfigMapGroupsServletInterface extends BaseServletInterface {

    /** Must equal the name in plugin.xml: plugin properties are stored under this name. */
    public static final String PLUGIN_NAME = "Configuration Map Groups";

    public static final String PERMISSION_VIEW = "View Config Map Groups";
    public static final String PERMISSION_SAVE = "Save Config Map Groups";
    public static final String PERMISSION_USAGE = "View Config Map Usage";

    @GET
    @Path("/configurationMap")
    @MirthOperation(name = "getConfigMapGroupsConfigurationMap", display = "Get configuration map entries (Config Map Groups)", permission = PERMISSION_VIEW)
    public Map<String, ConfigurationProperty> getConfigurationMap() throws ClientException;

    /**
     * Finds where configuration map keys are used: channels, code templates, global scripts,
     * alerts and the server's mail settings. Channels the user may not see are left out.
     *
     * It has its own permission, because the answer shows lines of code from those places. It is a
     * POST so that any number of keys fits. Returns JSON: "usages" and "unresolved" (lookups whose
     * key could not be worked out) as lists of {key, type, name, enabled, location, reference,
     * otherMaps, pattern, through, line, text}; "pattern" (such as site_*) is there when only a part
     * of the key is known, "through" when a function is called with the key, "notRead" (channels that could not be searched) and "hiddenChannels".
     */
    @POST
    @Path("/usages")
    @Produces(MediaType.TEXT_PLAIN)
    @MirthOperation(name = "findConfigMapGroupsUsages", display = "Find where configuration map entries are used", permission = PERMISSION_USAGE)
    public String findUsages(@Param("keys") Set<String> keys) throws ClientException;

    /**
     * Checks the whole configuration map against the same places as findUsages.
     *
     * The keys are all entries that exist. Returns JSON: "missing" (lookups of keys that are not
     * among them, in the form of "usages" above; "otherMaps" is true when the name can also be a
     * variable in another map), "unused" as a list of {key, found, pattern}, where "found" is the
     * most that was found for the key: nowhere, comment, disabled or possible, and "unresolved",
     * "notRead" and "hiddenChannels" as above.
     */
    @POST
    @Path("/check")
    @Produces(MediaType.TEXT_PLAIN)
    @MirthOperation(name = "checkConfigMapGroupsEntries", display = "Find missing and unused configuration map entries", permission = PERMISSION_USAGE)
    public String checkEntries(@Param("keys") Set<String> keys) throws ClientException;
}
