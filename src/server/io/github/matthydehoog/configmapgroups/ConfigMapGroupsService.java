package io.github.matthydehoog.configmapgroups;

import java.util.Properties;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.mirth.connect.client.core.TaskConstants;
import com.mirth.connect.client.core.api.servlets.ExtensionServletInterface;
import com.mirth.connect.model.ExtensionPermission;
import com.mirth.connect.plugins.ServicePlugin;

/**
 * Server side of the Configuration Map Groups plugin.
 *
 * It starts the change history (see {@link HistoryTracker}). It also exists so that the server
 * knows the plugin, which lets the client store the group layout as this plugin's properties
 * through the standard extension API (GET/PUT /extensions/{name}/properties), and so that the
 * plugin shows up with its permissions. The plugin's own REST calls are in
 * {@link ConfigMapGroupsServlet}.
 */
public class ConfigMapGroupsService implements ServicePlugin {

    private static final Logger logger = LogManager.getLogger(ConfigMapGroupsService.class);

    /** Must equal the name in plugin.xml: plugin properties are stored under this name. */
    public static final String PLUGIN_NAME = ConfigMapGroupsServletInterface.PLUGIN_NAME;

    public static final String PERMISSION_VIEW = ConfigMapGroupsServletInterface.PERMISSION_VIEW;
    public static final String PERMISSION_SAVE = ConfigMapGroupsServletInterface.PERMISSION_SAVE;

    public static final String PERMISSION_USAGE = ConfigMapGroupsServletInterface.PERMISSION_USAGE;

    @Override
    public String getPluginPointName() {
        return PLUGIN_NAME;
    }

    @Override
    public void start() {
        try {
            HistoryTracker.startTracking();
        } catch (Throwable t) {
            // Groups work without the history, and other plugins still have to start.
            logger.error("Could not start the configuration map history", t);
        }
    }

    @Override
    public void stop() {
        HistoryTracker.stopTracking();
    }

    @Override
    public void init(Properties properties) {}

    @Override
    public void update(Properties properties) {}

    @Override
    public Properties getDefaultProperties() {
        return new Properties();
    }

    /** The plugin's own read of the configuration map, see ConfigMapGroupsServletInterface. */
    static final String OPERATION_GET_MAP = "getConfigMapGroupsConfigurationMap";

    /** Where entries are used, see ConfigMapGroupsServletInterface. */
    static final String OPERATION_FIND_USAGES = "findConfigMapGroupsUsages";

    /** Missing and unused entries, see ConfigMapGroupsServletInterface. */
    static final String OPERATION_CHECK_ENTRIES = "checkConfigMapGroupsEntries";

    /** The change history, see ConfigMapGroupsServletInterface. */
    static final String OPERATION_GET_HISTORY = "getConfigMapGroupsHistory";
    static final String OPERATION_SET_HISTORY_DAYS = "setConfigMapGroupsHistoryDays";
    static final String OPERATION_CLEAR_HISTORY = "clearConfigMapGroupsHistory";

    /** Task pane key of the "Config Map Groups" settings tab (settings_ + tab name). */
    static final String TASK_GROUP = TaskConstants.SETTINGS_KEY_PREFIX + "Config Map Groups";

    /**
     * Five permissions, shown as their own "Configuration Map Groups" section in a role-based
     * authorization plugin such as Role-Based Access Control. Their display names are what roles
     * store, so keep them the same across versions.
     *
     * Task names are prefixed with this tab's task group: a bare doRefresh or doSave would claim
     * those buttons on every settings tab that has no mapping of its own.
     */
    @Override
    public ExtensionPermission[] getExtensionPermissions() {
        ExtensionPermission view = new ExtensionPermission(PLUGIN_NAME, PERMISSION_VIEW,
                "Displays the Config Map Groups tab with its entries, and exports groups. Doesn't need View Configuration Map.",
                new String[] { ExtensionServletInterface.OPERATION_PLUGIN_PROPERTIES_GET, OPERATION_GET_MAP },
                tasks(TaskConstants.SETTINGS_REFRESH, "doExportGroup", "doExportAllGroups"));
        ExtensionPermission save = new ExtensionPermission(PLUGIN_NAME, PERMISSION_SAVE,
                "Allows creating, renaming and deleting groups, moving entries between groups, and saving. Adding, editing, renaming, removing or importing entries also needs Edit Configuration Map.",
                new String[] { ExtensionServletInterface.OPERATION_PLUGIN_PROPERTIES_SET },
                tasks(TaskConstants.SETTINGS_SAVE, "doNewGroup", "doRenameGroup", "doDeleteGroup", "doMoveEntries", "doRenameKey", "doImportIntoGroup"));
        ExtensionPermission usage = new ExtensionPermission(PLUGIN_NAME, PERMISSION_USAGE,
                "Shows where configuration map entries are used, and which are missing or unused, with the matching lines from channels, code templates, global scripts, alerts and mail settings.",
                new String[] { OPERATION_FIND_USAGES, OPERATION_CHECK_ENTRIES },
                tasks("doShowUsages", "doCheckEntries"));
        ExtensionPermission history = new ExtensionPermission(PLUGIN_NAME, ConfigMapGroupsServletInterface.PERMISSION_HISTORY,
                "Shows who changed which configuration map entry and when, with the old and new values. Old values can be passwords.",
                new String[] { OPERATION_GET_HISTORY },
                tasks("doShowHistory"));
        ExtensionPermission manageHistory = new ExtensionPermission(PLUGIN_NAME, ConfigMapGroupsServletInterface.PERMISSION_MANAGE_HISTORY,
                "Allows choosing how long the change history of the configuration map is kept, and deleting it.",
                new String[] { OPERATION_SET_HISTORY_DAYS, OPERATION_CLEAR_HISTORY },
                tasks("doManageHistory"));
        return new ExtensionPermission[] { view, save, usage, history, manageHistory };
    }

    private static String[] tasks(String... names) {
        String[] keys = new String[names.length];
        for (int i = 0; i < names.length; i++) {
            keys[i] = TASK_GROUP + "/" + names[i];
        }
        return keys;
    }
}
