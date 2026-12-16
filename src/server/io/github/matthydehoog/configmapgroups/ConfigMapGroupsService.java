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

    /** Task pane key of the "Config Map Groups" settings tab (settings_ + tab name). */
    static final String TASK_GROUP = TaskConstants.SETTINGS_KEY_PREFIX + "Config Map Groups";

    /**
     * Two permissions, shown as their own "Configuration Map Groups" section in a role-based
     * authorization plugin such as Role-Based Access Control. Their display names are what roles
     * store, so keep them the same across versions.
     *
     * Task names are prefixed with this tab's task group: a bare doRefresh or doSave would claim
     * those buttons on every settings tab that has no mapping of its own.
     */
    @Override
    public ExtensionPermission[] getExtensionPermissions() {
        ExtensionPermission view = new ExtensionPermission(PLUGIN_NAME, PERMISSION_VIEW,
                "Displays the Config Map Groups tab and exports groups. Reading the entries also needs View Configuration Map.",
                new String[] { ExtensionServletInterface.OPERATION_PLUGIN_PROPERTIES_GET },
                tasks(TaskConstants.SETTINGS_REFRESH, "doExportGroup", "doExportAllGroups"));
        ExtensionPermission save = new ExtensionPermission(PLUGIN_NAME, PERMISSION_SAVE,
                "Allows creating, renaming and deleting groups, moving entries between groups, and saving. Adding, editing, removing or importing entries also needs Edit Configuration Map.",
                new String[] { ExtensionServletInterface.OPERATION_PLUGIN_PROPERTIES_SET },
                tasks(TaskConstants.SETTINGS_SAVE, "doNewGroup", "doRenameGroup", "doDeleteGroup", "doMoveEntries", "doImportIntoGroup"));
        return new ExtensionPermission[] { view, save };
    }

    private static String[] tasks(String... names) {
        String[] keys = new String[names.length];
        for (int i = 0; i < names.length; i++) {
            keys[i] = TASK_GROUP + "/" + names[i];
        }
        return keys;
    }
}
