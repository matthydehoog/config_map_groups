package io.github.matthydehoog.configmapgroups;

import java.util.Map;

import javax.ws.rs.Consumes;
import javax.ws.rs.GET;
import javax.ws.rs.Path;
import javax.ws.rs.Produces;
import javax.ws.rs.core.MediaType;

import com.mirth.connect.client.core.ClientException;
import com.mirth.connect.client.core.api.BaseServletInterface;
import com.mirth.connect.client.core.api.MirthOperation;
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

    @GET
    @Path("/configurationMap")
    @MirthOperation(name = "getConfigMapGroupsConfigurationMap", display = "Get configuration map entries (Config Map Groups)", permission = PERMISSION_VIEW)
    public Map<String, ConfigurationProperty> getConfigurationMap() throws ClientException;
}
