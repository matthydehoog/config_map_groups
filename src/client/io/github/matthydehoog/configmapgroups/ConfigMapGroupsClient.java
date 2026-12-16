package io.github.matthydehoog.configmapgroups;

import com.mirth.connect.client.ui.AbstractSettingsPanel;
import com.mirth.connect.plugins.SettingsPanelPlugin;

/**
 * Client side of the Configuration Map Groups plugin: adds the "Config Map Groups" tab to
 * Settings.
 */
public class ConfigMapGroupsClient extends SettingsPanelPlugin {

    /** Must equal the name in plugin.xml: plugin properties are stored under this name. */
    public static final String PLUGIN_NAME = "Configuration Map Groups";
    public static final String TAB_NAME = "Config Map Groups";

    private final AbstractSettingsPanel settingsPanel;

    public ConfigMapGroupsClient(String name) {
        super(name);
        settingsPanel = new ConfigMapGroupsPanel(TAB_NAME, PLUGIN_NAME);
    }

    @Override
    public AbstractSettingsPanel getSettingsPanel() {
        return settingsPanel;
    }

    @Override
    public String getPluginPointName() {
        return PLUGIN_NAME;
    }

    @Override
    public void start() {}

    @Override
    public void stop() {}

    @Override
    public void reset() {}
}
