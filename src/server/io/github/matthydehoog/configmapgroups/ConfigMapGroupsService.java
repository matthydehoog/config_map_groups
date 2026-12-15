package io.github.matthydehoog.configmapgroups;

import java.util.Properties;

import com.mirth.connect.client.core.TaskConstants;
import com.mirth.connect.client.core.api.servlets.ExtensionServletInterface;
import com.mirth.connect.model.ExtensionPermission;
import com.mirth.connect.plugins.ServicePlugin;

/**
 * Server side of the Configuration Map Groups plugin.
 *
 * It does no work at runtime. It exists so that the server knows the plugin, which lets the
 * client store the group layout as this plugin's properties through the standard extension API
 * (GET/PUT /extensions/{name}/properties), and so that the plugin shows up with view and save
 * permissions.
 */
public class ConfigMapGroupsService implements ServicePlugin {

    /** Must equal the name in plugin.xml: plugin properties are stored under this name. */
    public static final String PLUGIN_NAME = "Configuration Map Groups";

    public static final String PERMISSION_VIEW = "View Config Map Groups";
    public static final String PERMISSION_SAVE = "Save Config Map Groups";

    @Override
    public String getPluginPointName() {
        return PLUGIN_NAME;
    }

    @Override
    public void start() {}

    @Override
    public void stop() {}

    @Override
    public void init(Properties properties) {}

    @Override
    public void update(Properties properties) {}

    @Override
    public Properties getDefaultProperties() {
        return new Properties();
    }

    @Override
    public ExtensionPermission[] getExtensionPermissions() {
        ExtensionPermission view = new ExtensionPermission(PLUGIN_NAME, PERMISSION_VIEW, "Displays the grouped configuration map tab.", new String[] {
                ExtensionServletInterface.OPERATION_PLUGIN_PROPERTIES_GET }, new String[] {
                        TaskConstants.SETTINGS_REFRESH });
        ExtensionPermission save = new ExtensionPermission(PLUGIN_NAME, PERMISSION_SAVE, "Allows changing configuration map groups.", new String[] {
                ExtensionServletInterface.OPERATION_PLUGIN_PROPERTIES_SET }, new String[] {
                        TaskConstants.SETTINGS_SAVE });
        return new ExtensionPermission[] { view, save };
    }
}
