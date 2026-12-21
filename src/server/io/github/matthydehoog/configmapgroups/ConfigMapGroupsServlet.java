package io.github.matthydehoog.configmapgroups;

import java.util.Map;

import javax.servlet.http.HttpServletRequest;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.SecurityContext;

import com.mirth.connect.client.core.ControllerException;
import com.mirth.connect.client.core.api.MirthApiException;
import com.mirth.connect.server.api.MirthServlet;
import com.mirth.connect.server.controllers.ConfigurationController;
import com.mirth.connect.util.ConfigurationProperty;

/** Server side of {@link ConfigMapGroupsServletInterface}. */
public class ConfigMapGroupsServlet extends MirthServlet implements ConfigMapGroupsServletInterface {

    public ConfigMapGroupsServlet(@Context HttpServletRequest request, @Context SecurityContext sc) {
        super(request, sc, PLUGIN_NAME);
    }

    /** The same map, read the same way, as the engine's GET /server/configurationMap. */
    @Override
    public Map<String, ConfigurationProperty> getConfigurationMap() {
        try {
            return ConfigurationController.getInstance().getConfigurationProperties();
        } catch (ControllerException e) {
            throw new MirthApiException(e);
        }
    }
}
