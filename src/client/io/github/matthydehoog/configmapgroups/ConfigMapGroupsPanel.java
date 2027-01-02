package io.github.matthydehoog.configmapgroups;

import java.awt.Color;
import java.awt.Component;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.prefs.Preferences;

import javax.swing.DefaultCellEditor;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.DropMode;
import javax.swing.JButton;
import javax.swing.ImageIcon;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.TransferHandler;
import javax.swing.UIManager;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;

import net.miginfocom.swing.MigLayout;

import org.jdesktop.swingx.decorator.HighlighterFactory;

import com.mirth.connect.client.core.ClientException;
import com.mirth.connect.client.ui.AbstractSettingsPanel;
import com.mirth.connect.client.ui.Frame;
import com.mirth.connect.client.ui.Mirth;
import com.mirth.connect.client.ui.PlatformUI;
import com.mirth.connect.client.ui.TextFieldCellEditor;
import com.mirth.connect.client.ui.UIConstants;
import com.mirth.connect.client.core.TaskConstants;
import com.mirth.connect.client.ui.components.MirthDialogTableCellEditor;
import com.mirth.connect.client.ui.components.MirthPasswordTableCellRenderer;
import com.mirth.connect.client.ui.components.MirthTable;
import com.mirth.connect.util.ConfigurationProperty;

/**
 * Settings tab that shows the configuration map in groups, like channel groups. Groups are only
 * a way of organizing the keys in the Administrator: the map the server uses stays flat.
 */
public class ConfigMapGroupsPanel extends AbstractSettingsPanel {

    static final String UNGROUPED_LABEL = "(Ungrouped)";

    private static final String SHOW_VALUES_KEY = "configMapGroupsShowValues";
    private static final String COL_KEY = "Key";
    private static final String COL_VALUE = "Value";
    private static final String COL_COMMENT = "Comment";
    private static final String COL_GROUP = "Group";

    private final String pluginName;
    private final Preferences userPreferences = Preferences.userNodeForPackage(Mirth.class);

    /** All entries, in display order. */
    private final List<Row> rows = new ArrayList<Row>();
    /** Group names, in display order. */
    private final List<String> groups = new ArrayList<String>();
    /** The entries shown in the table for the selected group and filter. */
    private final List<Row> visibleRows = new ArrayList<Row>();
    /** The map as last loaded from or saved to the server, to detect changes made elsewhere. */
    private Map<String, ConfigurationProperty> loadedMap = new LinkedHashMap<String, ConfigurationProperty>();
    /** The group layout as last loaded from or saved to the server, for the same reason. */
    private GroupLayout loadedLayout = new GroupLayout();

    private DefaultListModel<GroupItem> groupListModel;
    private JList<GroupItem> groupList;
    private EntryTableModel tableModel;
    private MirthTable table;
    private JTextField filterField;
    private JCheckBox showValuesCheckbox;
    private JComboBox<String> groupComboBox;
    private JButton usagesButton;
    private JButton checkButton;
    private JButton historyButton;
    private boolean updatingGroupList;

    /** Controls that change groups or move entries between them; need Save Config Map Groups. */
    private final List<JComponent> editControls = new ArrayList<JComponent>();
    /** Controls that change entries themselves; also need Edit Configuration Map. */
    private final List<JComponent> entryEditControls = new ArrayList<JComponent>();
    /** True if the user may change groups and group assignments. */
    private boolean canEdit = true;
    /** True if the user may also add, remove, edit and import entries. */
    private boolean canEditEntries = true;
    /** True if the user may choose how long the change history is kept, and delete it. */
    private boolean canManageHistory = true;

    public ConfigMapGroupsPanel(String tabName, String pluginName) {
        super(tabName);
        this.pluginName = pluginName;

        initComponents();

        int first = addTask("doNewGroup", "New Group", "Create a new configuration map group.", "", icon("images/add.png"));
        addTask("doRenameGroup", "Rename Group", "Rename the selected group.", "", icon("images/application_form_edit.png"));
        addTask("doDeleteGroup", "Delete Group", "Delete the selected group. Its entries are kept and become ungrouped.", "", icon("images/delete.png"));
        addTask("doMoveEntries", "Move Entries", "Move the selected entries to another group.", "", icon("images/table_edit.png"));
        addTask("doRenameKey", RenamePanel.TITLE, "Give the selected entry another key, and show the places that use the old one.", "", icon("images/application_form_edit.png"));
        addTask("doShowUsages", UsagePanel.TITLE, "Show the channels, scripts, code templates and alerts that use the selected entries.", "", icon("images/folder_explore.png"));
        addTask("doCheckEntries", "Missing / Unused", "Show keys that are used but don't exist, and entries that nothing seems to use.", "", icon("images/error.png"));
        addTask("doShowHistory", HistoryPanel.TITLE, "Show who changed which entry and when, and restore an old value.", "", icon("images/table.png"));
        addTask("doExportGroup", "Export Group", "Export the entries of the selected group to a .cmgroup file.", "", icon("images/report_go.png"));
        addTask("doExportAllGroups", "Export All Groups", "Export every group to its own .cmgroup file in a folder, plus one for the ungrouped entries.", "", icon("images/report_go.png"));
        int last = addTask("doImportIntoGroup", "Import into Group", "Add or update entries from a .cmgroup or .properties file in one group. Other entries are not changed.", "", icon("images/report_disk.png"));
        setVisibleTasks(first, last, true);
        applyPermissions();
    }

    /**
     * With a role-based authorization plugin (such as Role-Based Access Control), changing groups
     * needs "Save Config Map Groups"; changing the entries themselves also needs the engine's Edit
     * Configuration Map permission. A save that only changes groups doesn't send the map, so it
     * works without Edit Configuration Map. Without such a plugin, every check allows. The server
     * enforces the same permissions on save.
     */
    private void applyPermissions() {
        com.mirth.connect.client.ui.AuthorizationController authorization = com.mirth.connect.client.ui.AuthorizationControllerFactory.getAuthorizationController();
        canEdit = authorization.checkTask(getTaskPane().getName(), TaskConstants.SETTINGS_SAVE);
        canEditEntries = canEdit && authorization.checkTask(TaskConstants.SETTINGS_KEY_PREFIX + "Configuration Map", TaskConstants.SETTINGS_SAVE);
        for (JComponent control : editControls) {
            control.setEnabled(canEdit);
        }
        for (JComponent control : entryEditControls) {
            control.setEnabled(canEditEntries);
        }
        usagesButton.setEnabled(authorization.checkTask(getTaskPane().getName(), "doShowUsages"));
        checkButton.setEnabled(authorization.checkTask(getTaskPane().getName(), "doCheckEntries"));
        historyButton.setEnabled(authorization.checkTask(getTaskPane().getName(), "doShowHistory"));
        canManageHistory = authorization.checkTask(getTaskPane().getName(), "doManageHistory");
        table.setDragEnabled(canEdit);
    }

    private static ImageIcon icon(String path) {
        java.net.URL url = Frame.class.getResource(path);
        return url == null ? null : new ImageIcon(url);
    }

    // ------------------------------------------------------------------ load and save

    @Override
    public void doRefresh() {
        if (PlatformUI.MIRTH_FRAME.alertRefresh()) {
            return;
        }
        applyPermissions();
        stopEditing();
        showValuesCheckbox.setSelected(userPreferences.getBoolean(SHOW_VALUES_KEY, false));

        final String workingId = getFrame().startWorking("Loading " + getTabName() + " settings...");

        SwingWorker<Void, Void> worker = new SwingWorker<Void, Void>() {
            private Map<String, ConfigurationProperty> map;
            private Properties properties;

            @Override
            public Void doInBackground() {
                try {
                    map = readConfigurationMap();
                    properties = getFrame().mirthClient.getPluginProperties(pluginName);
                } catch (ClientException e) {
                    map = null;
                    getFrame().alertThrowable(getFrame(), e);
                }
                return null;
            }

            @Override
            public void done() {
                try {
                    if (map != null) {
                        GroupLayout layout;
                        try {
                            layout = GroupLayout.fromProperties(properties);
                        } catch (IllegalArgumentException e) {
                            getFrame().alertWarning(ConfigMapGroupsPanel.this, e.getMessage() + "\nAll entries are shown as ungrouped.");
                            layout = new GroupLayout();
                        }
                        load(map, layout);
                        setSaveEnabled(false);
                    }
                } finally {
                    getFrame().stopWorking(workingId);
                }
            }
        };
        worker.execute();
    }

    private void load(Map<String, ConfigurationProperty> map, GroupLayout layout) {
        loadedMap = copy(map);
        loadedLayout = layout;

        groups.clear();
        groups.addAll(layout.getGroups());

        Map<String, ConfigurationProperty> sorted = new TreeMap<String, ConfigurationProperty>(String.CASE_INSENSITIVE_ORDER);
        sorted.putAll(map);
        rows.clear();
        for (Entry<String, ConfigurationProperty> entry : sorted.entrySet()) {
            ConfigurationProperty property = entry.getValue();
            rows.add(new Row(entry.getKey(), property == null ? "" : property.getValue(), property == null ? "" : property.getComment(), layout.getAssignments().get(entry.getKey())));
            rows.get(rows.size() - 1).savedKey = entry.getKey();
        }

        rebuildGroupList(selectedItem());
        updateValueRenderer();
        refreshView();
    }

    @Override
    public boolean doSave() {
        stopEditing();

        final Map<String, ConfigurationProperty> map = buildMap();
        if (map == null) {
            return false;
        }

        final GroupLayout layout = new GroupLayout();
        layout.getGroups().addAll(groups);
        for (Row row : rows) {
            if (row.group != null && !row.key.isBlank()) {
                layout.getAssignments().put(row.key, row.group);
            }
        }

        // Only send the map when entries changed: a save that only changes groups then needs
        // no Edit Configuration Map permission and can't overwrite entries changed elsewhere.
        final boolean mapChanged = !sameMap(map, loadedMap);
        if (mapChanged && !canEditEntries) {
            getFrame().alertWarning(this, "You can change groups, but your role can't change the configuration map entries.\nRefresh to undo the entry changes, then save again.");
            return false;
        }

        final String workingId = getFrame().startWorking("Checking for changes made elsewhere...");

        SwingWorker<Void, Void> check = new SwingWorker<Void, Void>() {
            private Map<String, ConfigurationProperty> current;
            private boolean mapChangedElsewhere;
            private boolean layoutChangedElsewhere;

            @Override
            public Void doInBackground() throws Exception {
                current = readConfigurationMap();
                mapChangedElsewhere = mapChanged && !sameMap(current, loadedMap);
                layoutChangedElsewhere = !GroupLayout.readLenient(getFrame().mirthClient.getPluginProperties(pluginName)).sameAs(loadedLayout);
                return null;
            }

            @Override
            public void done() {
                getFrame().stopWorking(workingId);
                try {
                    get();
                } catch (Exception e) {
                    getFrame().alertThrowable(getFrame(), e);
                    return;
                }
                String warning = changedElsewhereWarning(mapChangedElsewhere, layoutChangedElsewhere);
                if (warning != null && !getFrame().alertOption(ConfigMapGroupsPanel.this, warning)) {
                    return;
                }
                // When the map isn't sent, keep the assignments of the keys the server has now.
                save(mapChanged ? map : null, layout, mapChanged ? map.keySet() : current.keySet());
            }
        };
        check.execute();

        return true;
    }

    /** The warning to show before saving over changes made elsewhere, or null if there are none. */
    static String changedElsewhereWarning(boolean map, boolean layout) {
        if (!map && !layout) {
            return null;
        }
        String what = map && layout ? "The configuration map and its groups were" : map ? "The configuration map was" : "The configuration map groups were";
        return what + " changed on the server since you loaded them,\nfor example in " + (map ? "the Configuration Map tab or " : "") + "this tab by another user.\n\n"
                + "Saving will replace those changes with what is shown here. Save anyway?";
    }

    /**
     * Saves the layout, and the map first when it is given (null when only groups changed).
     * Assignments are kept for the given keys only.
     */
    private void save(final Map<String, ConfigurationProperty> map, final GroupLayout layout, final java.util.Collection<String> keys) {
        final String workingId = getFrame().startWorking("Saving " + getTabName() + " settings...");
        final Properties properties = layout.toProperties(keys);
        final Map<Row, String> sentKeys = new java.util.IdentityHashMap<Row, String>();
        if (map != null) {
            rows.forEach(row -> sentKeys.put(row, row.key));
        }

        SwingWorker<Void, Void> worker = new SwingWorker<Void, Void>() {
            private boolean mapSaved;
            private boolean saved;

            @Override
            public Void doInBackground() {
                try {
                    if (map != null) {
                        getFrame().mirthClient.setConfigurationMap(map);
                        mapSaved = true;
                    }
                    getFrame().mirthClient.setPluginProperties(pluginName, properties);
                    saved = true;
                } catch (ClientException e) {
                    getFrame().alertThrowable(getFrame(), e, mapSaved ? "The configuration map was saved, but its groups were not. Click Save again to store the groups." : null);
                }
                return null;
            }

            @Override
            public void done() {
                if (mapSaved) {
                    loadedMap = copy(map);
                    sentKeys.forEach((row, key) -> row.savedKey = key);
                }
                if (saved) {
                    loadedLayout = GroupLayout.readLenient(properties);
                    setSaveEnabled(false);
                }
                getFrame().stopWorking(workingId);
            }
        };
        worker.execute();
    }

    /** Returns the map to save, or null after telling the user why it can't be saved. */
    private Map<String, ConfigurationProperty> buildMap() {
        Map<String, ConfigurationProperty> map = new LinkedHashMap<String, ConfigurationProperty>();
        Set<String> duplicates = new HashSet<String>();
        for (Row row : rows) {
            if (row.key.isBlank()) {
                if (!row.value.isBlank() || !row.comment.isBlank()) {
                    getFrame().alertWarning(this, "Blank keys are not allowed.");
                    return null;
                }
                continue;
            }
            if (map.containsKey(row.key)) {
                duplicates.add(row.key);
            }
            map.put(row.key, new ConfigurationProperty(row.value, row.comment));
        }
        if (!duplicates.isEmpty()) {
            getFrame().alertWarning(this, "These keys are used more than once: " + String.join(", ", duplicates) + "\nGive each entry a unique key before saving.");
            return null;
        }
        return map;
    }

    private static Map<String, ConfigurationProperty> copy(Map<String, ConfigurationProperty> map) {
        Map<String, ConfigurationProperty> copy = new LinkedHashMap<String, ConfigurationProperty>();
        for (Entry<String, ConfigurationProperty> entry : map.entrySet()) {
            ConfigurationProperty property = entry.getValue();
            copy.put(entry.getKey(), new ConfigurationProperty(property == null ? null : property.getValue(), property == null ? null : property.getComment()));
        }
        return copy;
    }

    static boolean sameMap(Map<String, ConfigurationProperty> a, Map<String, ConfigurationProperty> b) {
        if (a.size() != b.size() || !a.keySet().equals(b.keySet())) {
            return false;
        }
        for (Entry<String, ConfigurationProperty> entry : a.entrySet()) {
            ConfigurationProperty x = entry.getValue();
            ConfigurationProperty y = b.get(entry.getKey());
            if (!Objects.equals(norm(x == null ? null : x.getValue()), norm(y == null ? null : y.getValue())) || !Objects.equals(norm(x == null ? null : x.getComment()), norm(y == null ? null : y.getComment()))) {
                return false;
            }
        }
        return true;
    }

    private static String norm(String s) {
        return s == null || s.isBlank() ? "" : s;
    }

    // ------------------------------------------------------------------ group tasks

    public void doNewGroup() {
        if (!canEdit) {
            return;
        }
        stopEditing();
        String name = askGroupName("New group name:", "");
        if (name == null) {
            return;
        }
        groups.add(name);
        rebuildGroupList(GroupItem.group(name));
        setSaveEnabled(true);
    }

    public void doRenameGroup() {
        if (!canEdit) {
            return;
        }
        stopEditing();
        GroupItem item = selectedItem();
        if (item == null || item.kind != GroupItem.Kind.GROUP) {
            getFrame().alertInformation(this, "Select a group to rename.");
            return;
        }
        String name = askGroupName("Rename group \"" + item.name + "\" to:", item.name);
        if (name == null || name.equals(item.name)) {
            return;
        }
        groups.set(groups.indexOf(item.name), name);
        for (Row row : rows) {
            if (item.name.equals(row.group)) {
                row.group = name;
            }
        }
        rebuildGroupList(GroupItem.group(name));
        setSaveEnabled(true);
    }

    public void doDeleteGroup() {
        if (!canEdit) {
            return;
        }
        stopEditing();
        GroupItem item = selectedItem();
        if (item == null || item.kind != GroupItem.Kind.GROUP) {
            getFrame().alertInformation(this, "Select a group to delete.");
            return;
        }
        int count = countIn(item);
        String message = "Delete group \"" + item.name + "\"?" + (count > 0 ? "\nIts " + count + " entr" + (count == 1 ? "y is" : "ies are") + " kept and become ungrouped." : "");
        if (!getFrame().alertOption(this, message)) {
            return;
        }
        groups.remove(item.name);
        for (Row row : rows) {
            if (item.name.equals(row.group)) {
                row.group = null;
            }
        }
        rebuildGroupList(GroupItem.UNGROUPED);
        setSaveEnabled(true);
    }

    public void doMoveEntries() {
        if (!canEdit) {
            return;
        }
        stopEditing();
        List<Row> selected = selectedRows();
        if (selected.isEmpty()) {
            getFrame().alertInformation(this, "Select one or more entries to move.");
            return;
        }
        List<String> options = new ArrayList<String>();
        options.add(UNGROUPED_LABEL);
        options.addAll(groups);
        Object choice = JOptionPane.showInputDialog(this, "Move " + selected.size() + " entr" + (selected.size() == 1 ? "y" : "ies") + " to:", "Move Entries", JOptionPane.PLAIN_MESSAGE, null, options.toArray(), options.get(0));
        if (choice == null) {
            return;
        }
        moveRows(selected, UNGROUPED_LABEL.equals(choice) ? null : (String) choice);
    }

    /**
     * Gives the selected entry another key. The dialog also shows the places that use the old key;
     * those are not changed. Like every other change, the rename is stored on Save.
     */
    public void doRenameKey() {
        if (!canEditEntries) {
            return;
        }
        stopEditing();
        List<Row> selected = selectedRows();
        if (selected.size() != 1 || selected.get(0).key.isBlank()) {
            getFrame().alertInformation(this, "Select one entry to rename.");
            return;
        }
        final Row row = selected.get(0);
        // Channels use the key that is on the server, also when the entry was already renamed here.
        final String usedKey = row.savedKey == null || row.savedKey.isBlank() ? row.key : row.savedKey;
        if (!usagesButton.isEnabled()) {
            renameKey(row, usedKey, null, "Your role can't see where entries are used. Places that use the old key are not changed.");
            return;
        }

        final String workingId = getFrame().startWorking("Searching where the entry is used...");
        SwingWorker<UsageReport, Void> worker = new SwingWorker<UsageReport, Void>() {
            @Override
            public UsageReport doInBackground() throws Exception {
                Set<String> keys = Collections.singleton(usedKey);
                return new UsageReport(keys, getFrame().mirthClient.getServlet(ConfigMapGroupsServletInterface.class).findUsages(keys));
            }

            @Override
            public void done() {
                getFrame().stopWorking(workingId);
                UsageReport report = null;
                try {
                    report = get();
                } catch (Exception e) {
                    getFrame().alertThrowable(getFrame(), e.getCause() == null ? e : e.getCause());
                }
                renameKey(row, usedKey, report, "Could not search where \"" + usedKey + "\" is used. Places that use it are not changed.");
            }
        };
        worker.execute();
    }

    private void renameKey(Row row, String usedKey, UsageReport report, String notSearched) {
        List<String> otherKeys = new ArrayList<String>();
        for (Row other : rows) {
            if (other != row) {
                otherKeys.add(other.key);
            }
        }
        String key = new RenamePanel(row.key, usedKey, otherKeys, report, notSearched).showDialog(getFrame());
        // The tab can have been refreshed while the search was running.
        if (key == null || !rows.contains(row)) {
            return;
        }
        row.key = key;
        setSaveEnabled(true);
        refreshView();
        if (!visibleRows.contains(row)) {
            // The filter was on the old key.
            filterField.setText("");
        }
        selectRow(row);
    }

    /** Shows where the selected entries are used. The server does the search, in what is saved there. */
    public void doShowUsages() {
        stopEditing();
        final Set<String> keys = new java.util.LinkedHashSet<String>();
        for (Row row : selectedRows()) {
            if (!row.key.isBlank()) {
                keys.add(row.key);
            }
        }
        if (keys.isEmpty()) {
            getFrame().alertInformation(this, "Select one or more entries to see where they are used.");
            return;
        }

        final String workingId = getFrame().startWorking("Searching where entries are used...");
        SwingWorker<UsageReport, Void> worker = new SwingWorker<UsageReport, Void>() {
            @Override
            public UsageReport doInBackground() throws Exception {
                return new UsageReport(keys, getFrame().mirthClient.getServlet(ConfigMapGroupsServletInterface.class).findUsages(keys));
            }

            @Override
            public void done() {
                getFrame().stopWorking(workingId);
                try {
                    new UsagePanel(get()).showDialog(getFrame());
                } catch (Exception e) {
                    getFrame().alertThrowable(getFrame(), e.getCause() == null ? e : e.getCause());
                }
            }
        };
        worker.execute();
    }

    /**
     * Checks all entries the tab shows, also those not saved yet, against what is saved on the
     * server: which keys are used but don't exist, and which entries nothing seems to use.
     */
    public void doCheckEntries() {
        stopEditing();
        final Map<String, String> groupByKey = new java.util.LinkedHashMap<String, String>();
        for (Row row : rows) {
            if (!row.key.isBlank()) {
                groupByKey.put(row.key, row.group == null ? UNGROUPED_LABEL : row.group);
            }
        }

        final String workingId = getFrame().startWorking("Checking for missing and unused entries...");
        SwingWorker<CheckReport, Void> worker = new SwingWorker<CheckReport, Void>() {
            @Override
            public CheckReport doInBackground() throws Exception {
                Set<String> keys = new java.util.LinkedHashSet<String>(groupByKey.keySet());
                return new CheckReport(groupByKey, getFrame().mirthClient.getServlet(ConfigMapGroupsServletInterface.class).checkEntries(keys));
            }

            @Override
            public void done() {
                getFrame().stopWorking(workingId);
                try {
                    UsagePanel.showDialog(getFrame(), new CheckPanel(get()), CheckPanel.TITLE);
                } catch (Exception e) {
                    getFrame().alertThrowable(getFrame(), e.getCause() == null ? e : e.getCause());
                }
            }
        };
        worker.execute();
    }

    /**
     * Shows who changed which entry and when. With one entry selected, the dialog starts with the
     * changes of that entry.
     */
    public void doShowHistory() {
        stopEditing();
        List<Row> selected = selectedRows();
        // The history has the key that is on the server, also when the entry was renamed here.
        final String filter = selected.size() != 1 ? "" : selected.get(0).savedKey == null ? selected.get(0).key : selected.get(0).savedKey;
        final HistoryPanel.Server server = new HistoryPanel.Server() {
            private ConfigMapGroupsServletInterface servlet() {
                return getFrame().mirthClient.getServlet(ConfigMapGroupsServletInterface.class);
            }

            @Override
            public ChangeHistory load() throws Exception {
                return new ChangeHistory(servlet().getHistory());
            }

            @Override
            public void setDays(int days) throws Exception {
                servlet().setHistoryDays(days);
            }

            @Override
            public void clear() throws Exception {
                servlet().clearHistory();
            }
        };

        final String workingId = getFrame().startWorking("Loading the change history...");
        SwingWorker<ChangeHistory, Void> worker = new SwingWorker<ChangeHistory, Void>() {
            @Override
            public ChangeHistory doInBackground() throws Exception {
                return server.load();
            }

            @Override
            public void done() {
                getFrame().stopWorking(workingId);
                try {
                    ChangeHistory.Change change = new HistoryPanel(get(), filter, showValuesCheckbox.isSelected(), canEditEntries, canManageHistory, server).showDialog(getFrame());
                    if (change != null) {
                        restore(change);
                    }
                } catch (Exception e) {
                    getFrame().alertThrowable(getFrame(), e.getCause() == null ? e : e.getCause());
                }
            }
        };
        worker.execute();
    }

    /**
     * Puts the value and comment from before the change back in the tab. An entry that is gone is
     * added again, in the group it was in. Like every other change, it is stored on Save.
     */
    private void restore(ChangeHistory.Change change) {
        Row row = null;
        List<String> otherKeys = new ArrayList<String>();
        for (Row other : rows) {
            if (other.key.equals(change.key)) {
                row = other;
            } else {
                otherKeys.add(other.key);
            }
        }
        if (row == null) {
            String problem = KeyRename.problem(change.key, otherKeys);
            if (problem != null) {
                getFrame().alertWarning(this, "\"" + change.key + "\" can't be restored. " + problem);
                return;
            }
            row = new Row(change.key, change.before[0], change.before[1], groups.contains(change.group) ? change.group : null);
            rows.add(row);
        } else if (row.value.equals(change.before[0]) && row.comment.equals(change.before[1])) {
            getFrame().alertInformation(this, "\"" + change.key + "\" already has this value and comment.");
            return;
        } else {
            row.value = change.before[0];
            row.comment = change.before[1];
        }
        setSaveEnabled(true);
        refreshView();
        if (!visibleRows.contains(row)) {
            filterField.setText("");
            rebuildGroupList(GroupItem.ALL);
        }
        selectRow(row);
    }

    /**
     * Exports the entries of the selected group (or All entries / Ungrouped) as a .properties file,
     * in the same format as the built-in Export Map. It exports what the tab shows, including
     * changes that are not saved yet.
     */
    public void doExportGroup() {
        stopEditing();
        GroupItem item = selectedItem();
        if (item == null) {
            getFrame().alertInformation(this, "Select a group to export.");
            return;
        }
        List<Row> selected = new ArrayList<Row>();
        for (Row row : rows) {
            if (item.matches(row) && !row.key.isBlank()) {
                selected.add(row);
            }
        }
        if (selected.isEmpty()) {
            getFrame().alertInformation(this, "\"" + item.name + "\" has no entries to export.");
            return;
        }

        String defaultName = GroupExport.fileName(item.kind == GroupItem.Kind.GROUP ? item.name : null, item.kind == GroupItem.Kind.ALL);
        java.io.File file = chooseExportFile(defaultName.substring(0, defaultName.length() - GroupExport.EXTENSION.length() - 1));
        if (file == null) {
            return;
        }
        try {
            List<String[]> entries = new ArrayList<String[]>();
            for (Row row : selected) {
                entries.add(new String[] { row.key, row.value, row.comment });
            }
            String text = GroupExport.write(entries, GroupExport.headerComment(item.kind == GroupItem.Kind.GROUP ? item.name : null, item.kind == GroupItem.Kind.ALL));
            java.nio.file.Files.writeString(file.toPath(), text, java.nio.charset.StandardCharsets.UTF_8);
            getFrame().alertInformation(this, "Exported " + selected.size() + " entr" + (selected.size() == 1 ? "y" : "ies") + " to " + file.getName() + ".");
        } catch (Exception e) {
            getFrame().alertThrowable(getFrame(), e, "Error exporting configuration map group");
        }
    }

    /**
     * Exports every group that has entries to its own .cmgroup file in a folder the user picks,
     * plus one file for the ungrouped entries. It exports what the tab shows, including changes
     * that are not saved yet. Each file names its group, so Import into Group offers that group.
     */
    public void doExportAllGroups() {
        stopEditing();
        List<String> fileGroups = new ArrayList<String>();
        List<List<String[]>> fileEntries = new ArrayList<List<String[]>>();
        List<String> names = new ArrayList<String>();
        List<String> parts = new ArrayList<String>(groups);
        parts.add(null);
        for (String group : parts) {
            List<String[]> entries = new ArrayList<String[]>();
            for (Row row : rows) {
                boolean inPart = group == null ? row.group == null || !groups.contains(row.group) : group.equals(row.group);
                if (inPart && !row.key.isBlank()) {
                    entries.add(new String[] { row.key, row.value, row.comment });
                }
            }
            if (!entries.isEmpty()) {
                fileGroups.add(group);
                fileEntries.add(entries);
                names.add(GroupExport.fileName(group, false));
            }
        }
        if (fileGroups.isEmpty()) {
            getFrame().alertInformation(this, "There are no entries to export.");
            return;
        }
        names = GroupExport.uniqueNames(names);

        javax.swing.JFileChooser chooser = fileChooser();
        chooser.setFileSelectionMode(javax.swing.JFileChooser.DIRECTORIES_ONLY);
        chooser.setAcceptAllFileFilterUsed(false);
        chooser.setDialogTitle("Export All Groups: choose a folder");
        if (chooser.showDialog(getFrame(), "Export") != javax.swing.JFileChooser.APPROVE_OPTION) {
            return;
        }
        java.io.File dir = chooser.getSelectedFile();
        if (dir == null) {
            return;
        }
        userPreferences.put(DIRECTORY_KEY, dir.getPath());
        if (!dir.isDirectory()) {
            getFrame().alertWarning(this, dir.getPath() + " is not a folder.");
            return;
        }

        List<String> existing = new ArrayList<String>();
        for (String name : names) {
            if (new java.io.File(dir, name).exists()) {
                existing.add(name);
            }
        }
        if (!existing.isEmpty() && !getFrame().alertOption(this, existing.size() + " of the " + names.size() + " files already exist in this folder and will be overwritten:\n" + String.join("\n", existing) + "\n\nContinue?")) {
            return;
        }

        int entryCount = 0;
        try {
            for (int i = 0; i < names.size(); i++) {
                String text = GroupExport.write(fileEntries.get(i), GroupExport.headerComment(fileGroups.get(i), false));
                java.nio.file.Files.writeString(new java.io.File(dir, names.get(i)).toPath(), text, java.nio.charset.StandardCharsets.UTF_8);
                entryCount += fileEntries.get(i).size();
            }
        } catch (Exception e) {
            getFrame().alertThrowable(getFrame(), e, "Error exporting configuration map groups");
            return;
        }
        getFrame().alertInformation(this, "Exported " + names.size() + " file" + (names.size() == 1 ? "" : "s") + " (" + entryCount + " entr" + (entryCount == 1 ? "y" : "ies") + ") to " + dir.getPath() + ".");
    }

    private static final String DIRECTORY_KEY = "currentDirectory";

    private javax.swing.JFileChooser fileChooser() {
        javax.swing.JFileChooser chooser = new javax.swing.JFileChooser();
        java.io.File dir = new java.io.File(userPreferences.get(DIRECTORY_KEY, ""));
        if (dir.exists()) {
            chooser.setCurrentDirectory(dir);
        }
        return chooser;
    }

    /** Save dialog for a group export file (.cmgroup). */
    private java.io.File chooseExportFile(String defaultName) {
        javax.swing.JFileChooser chooser = fileChooser();
        chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Config map group files (*." + GroupExport.EXTENSION + ")", GroupExport.EXTENSION));
        chooser.setSelectedFile(new java.io.File(defaultName + "." + GroupExport.EXTENSION));
        if (chooser.showSaveDialog(getFrame()) != javax.swing.JFileChooser.APPROVE_OPTION) {
            return null;
        }
        userPreferences.put(DIRECTORY_KEY, chooser.getCurrentDirectory().getPath());
        java.io.File file = chooser.getSelectedFile();
        if (!file.getName().toLowerCase(java.util.Locale.ROOT).endsWith("." + GroupExport.EXTENSION)) {
            file = new java.io.File(file.getAbsolutePath() + "." + GroupExport.EXTENSION);
        }
        if (file.exists() && !getFrame().alertOption(this, "This file already exists. Would you like to overwrite it?")) {
            return null;
        }
        return file;
    }

    /** Open dialog for Import into Group: group files, or any .properties file. */
    private java.io.File chooseImportFile() {
        javax.swing.JFileChooser chooser = fileChooser();
        chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Config map group and properties files (*." + GroupExport.EXTENSION + ", *.properties)", GroupExport.EXTENSION, "properties"));
        if (chooser.showOpenDialog(getFrame()) != javax.swing.JFileChooser.APPROVE_OPTION) {
            return null;
        }
        userPreferences.put(DIRECTORY_KEY, chooser.getCurrentDirectory().getPath());
        return chooser.getSelectedFile();
    }

    /**
     * Merges a group file (.cmgroup) or a .properties file into one group: keys from the file are added, or updated and moved
     * into the group when they already exist. Entries that aren't in the file are not changed. A
     * dialog shows what would happen to each entry before anything is changed.
     * Nothing is stored until Save.
     */
    public void doImportIntoGroup() {
        if (!canEditEntries) {
            return;
        }
        stopEditing();
        java.io.File file = chooseImportFile();
        if (file == null) {
            return;
        }

        Map<String, String[]> imported = new java.util.LinkedHashMap<String, String[]>();
        String headerGroup;
        int skippedIncludes;
        try {
            // Group files (.cmgroup) and plain .properties files, such as one from the built-in
            // Export Map, are both read with our own reader. It never follows include lines,
            // which Commons Configuration would resolve to files on this computer.
            GroupExport.Parsed parsed = GroupExport.read(decode(java.nio.file.Files.readAllBytes(file.toPath())));
            headerGroup = GroupExport.groupFromHeader(parsed.header);
            skippedIncludes = parsed.skippedIncludes;
            for (String[] entry : parsed.rows) {
                if (!entry[0].isBlank()) {
                    imported.put(entry[0], new String[] { entry[1], entry[2] });
                }
            }
        } catch (Exception e) {
            getFrame().alertThrowable(getFrame(), e, "Error reading " + file.getName());
            return;
        }
        if (imported.isEmpty()) {
            getFrame().alertInformation(this, file.getName() + " has no entries to import.");
            return;
        }

        // Offer: the group named in the file (new if needed), then (Ungrouped) and every group.
        List<String> options = new ArrayList<String>();
        String newGroupOption = null;
        if (headerGroup != null) {
            for (String group : groups) {
                if (group.equalsIgnoreCase(headerGroup)) {
                    headerGroup = group;
                    break;
                }
            }
        }
        if (headerGroup != null && !groups.contains(headerGroup)) {
            newGroupOption = "New group: " + headerGroup;
            options.add(newGroupOption);
        }
        options.add(UNGROUPED_LABEL);
        options.addAll(groups);
        GroupItem item = selectedItem();
        String initial = newGroupOption != null ? newGroupOption
                : headerGroup != null ? headerGroup
                : item != null && item.kind == GroupItem.Kind.GROUP ? item.name : UNGROUPED_LABEL;

        Map<String, ImportPlan.Item> current = new java.util.HashMap<String, ImportPlan.Item>();
        for (Row row : rows) {
            current.putIfAbsent(row.key, new ImportPlan.Item(row.key, row.value, row.comment, row.group));
        }
        final String newOption = newGroupOption;
        final String newGroup = headerGroup;
        java.util.function.Function<String, String> targetOf = option -> option.equals(newOption) ? newGroup : UNGROUPED_LABEL.equals(option) ? null : option;

        List<String> intro = new ArrayList<String>();
        intro.add("Import " + imported.size() + " entr" + (imported.size() == 1 ? "y" : "ies") + " from " + file.getName() + ".");
        if (skippedIncludes > 0) {
            intro.add(skippedIncludes + " include line" + (skippedIncludes == 1 ? " was" : "s were") + " ignored: Import into Group doesn't load other files.");
        }
        ImportPreviewPanel preview = new ImportPreviewPanel(intro, options, initial, showValuesCheckbox.isSelected(), option -> ImportPlan.create(current, imported, targetOf.apply(option)));
        if (!preview.showDialog(getFrame())) {
            return;
        }

        String target = targetOf.apply(preview.getChoice());
        if (preview.getPlan().isEmpty()) {
            getFrame().alertInformation(this, "Every entry in " + file.getName() + " is already the same here, so nothing was changed.");
            return;
        }
        if (preview.getChoice().equals(newOption)) {
            groups.add(target);
        }

        Map<String, Row> byKey = new java.util.HashMap<String, Row>();
        for (Row row : rows) {
            byKey.putIfAbsent(row.key, row);
        }
        for (Map.Entry<String, String[]> entry : imported.entrySet()) {
            Row row = byKey.get(entry.getKey());
            if (row == null) {
                row = new Row(entry.getKey(), entry.getValue()[0] == null ? "" : entry.getValue()[0], entry.getValue()[1], target);
                rows.add(row);
            } else {
                row.value = entry.getValue()[0] == null ? "" : entry.getValue()[0];
                row.comment = entry.getValue()[1];
                row.group = target;
            }
        }

        filterField.setText("");
        rebuildGroupList(target == null ? GroupItem.UNGROUPED : GroupItem.group(target));
        setSaveEnabled(true);
    }

    /**
     * Group files are UTF-8. A .properties file from elsewhere may be ISO-8859-1 (the
     * .properties default), so bytes that aren't valid UTF-8 are read as ISO-8859-1.
     */
    static String decode(byte[] bytes) {
        try {
            return java.nio.charset.StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        } catch (java.nio.charset.CharacterCodingException e) {
            return new String(bytes, java.nio.charset.StandardCharsets.ISO_8859_1);
        }
    }

    private void moveRows(List<Row> selected, String group) {
        for (Row row : selected) {
            row.group = group;
        }
        setSaveEnabled(true);
        refreshView();
    }

    private void moveGroup(int delta) {
        if (!canEdit) {
            return;
        }
        GroupItem item = selectedItem();
        if (item == null || item.kind != GroupItem.Kind.GROUP) {
            return;
        }
        int index = groups.indexOf(item.name);
        int target = index + delta;
        if (target < 0 || target >= groups.size()) {
            return;
        }
        Collections.swap(groups, index, target);
        rebuildGroupList(item);
        setSaveEnabled(true);
    }

    private String askGroupName(String prompt, String initial) {
        String name = (String) JOptionPane.showInputDialog(this, prompt, getTabName(), JOptionPane.PLAIN_MESSAGE, null, null, initial);
        while (name != null) {
            name = name.strip();
            String problem = null;
            if (!GroupLayout.isValidGroupName(name) || UNGROUPED_LABEL.equalsIgnoreCase(name)) {
                problem = "Enter a name of 1 to 100 characters, other than " + UNGROUPED_LABEL + ".";
            } else if (!name.equals(initial) && containsIgnoreCase(groups, name)) {
                problem = "A group named \"" + name + "\" already exists.";
            }
            if (problem == null) {
                return name;
            }
            getFrame().alertWarning(this, problem);
            name = (String) JOptionPane.showInputDialog(this, prompt, getTabName(), JOptionPane.PLAIN_MESSAGE, null, null, name);
        }
        return null;
    }

    private static boolean containsIgnoreCase(List<String> list, String value) {
        for (String s : list) {
            if (s.equalsIgnoreCase(value)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ entry actions

    private void addEntry() {
        if (!canEditEntries) {
            return;
        }
        stopEditing();
        GroupItem item = selectedItem();
        Row row = new Row("", "", "", item != null && item.kind == GroupItem.Kind.GROUP ? item.name : null);
        rows.add(row);
        filterField.setText("");
        refreshView();
        selectRow(row);
        setSaveEnabled(true);
    }

    private void selectRow(Row row) {
        int modelIndex = visibleRows.indexOf(row);
        if (modelIndex >= 0) {
            int viewIndex = table.convertRowIndexToView(modelIndex);
            table.setRowSelectionInterval(viewIndex, viewIndex);
            table.scrollRowToVisible(viewIndex);
        }
    }

    private void removeEntries() {
        if (!canEditEntries) {
            return;
        }
        stopEditing();
        List<Row> selected = selectedRows();
        if (selected.isEmpty()) {
            return;
        }
        rows.removeAll(selected);
        setSaveEnabled(true);
        refreshView();
    }

    private List<Row> selectedRows() {
        List<Row> selected = new ArrayList<Row>();
        for (int viewIndex : table.getSelectedRows()) {
            int modelIndex = table.convertRowIndexToModel(viewIndex);
            if (modelIndex >= 0 && modelIndex < visibleRows.size()) {
                selected.add(visibleRows.get(modelIndex));
            }
        }
        return selected;
    }

    private void stopEditing() {
        if (table != null && table.getCellEditor() != null) {
            table.getCellEditor().stopCellEditing();
        }
    }

    // ------------------------------------------------------------------ view

    private GroupItem selectedItem() {
        return groupList == null ? null : groupList.getSelectedValue();
    }

    private int countIn(GroupItem item) {
        int count = 0;
        for (Row row : rows) {
            if (item.matches(row)) {
                count++;
            }
        }
        return count;
    }

    private void rebuildGroupList(GroupItem select) {
        updatingGroupList = true;
        try {
            groupListModel.clear();
            groupListModel.addElement(GroupItem.ALL);
            groupListModel.addElement(GroupItem.UNGROUPED);
            for (String group : groups) {
                groupListModel.addElement(GroupItem.group(group));
            }
            int index = select == null ? -1 : groupListModel.indexOf(select);
            groupList.setSelectedIndex(index >= 0 ? index : 0);
        } finally {
            updatingGroupList = false;
        }

        groupComboBox.removeAllItems();
        groupComboBox.addItem(UNGROUPED_LABEL);
        for (String group : groups) {
            groupComboBox.addItem(group);
        }
        refreshView();
    }

    private void refreshView() {
        GroupItem item = selectedItem();
        String filter = filterField.getText().strip().toLowerCase();

        visibleRows.clear();
        for (Row row : rows) {
            boolean inGroup = item == null || item.matches(row);
            boolean matchesFilter = filter.isEmpty() || row.key.toLowerCase().contains(filter) || row.comment.toLowerCase().contains(filter);
            if (inGroup && matchesFilter) {
                visibleRows.add(row);
            }
        }
        tableModel.fireTableDataChanged();
        groupList.repaint();
    }

    private void updateValueRenderer() {
        if (showValuesCheckbox.isSelected()) {
            table.getColumnExt(COL_VALUE).setCellRenderer(new DefaultTableCellRenderer());
        } else {
            table.getColumnExt(COL_VALUE).setCellRenderer(new MirthPasswordTableCellRenderer());
        }
        table.repaint();
    }

    private void initComponents() {
        setBackground(Color.WHITE);
        JPanel content = new JPanel(new MigLayout("insets 12, fill"));
        content.setBackground(Color.WHITE);
        setLayout(new VisibleAreaLayout(content));
        add(content);

        // Groups
        groupListModel = new DefaultListModel<GroupItem>();
        groupList = new JList<GroupItem>(groupListModel);
        groupList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        groupList.setCellRenderer(new GroupRenderer());
        groupList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting() && !updatingGroupList) {
                stopEditing();
                refreshView();
            }
        });
        groupList.setDropMode(DropMode.ON);
        groupList.setTransferHandler(new GroupDropHandler());

        JButton newGroupButton = new JButton("New");
        newGroupButton.addActionListener(e -> doNewGroup());
        JButton renameGroupButton = new JButton("Rename");
        renameGroupButton.addActionListener(e -> doRenameGroup());
        JButton deleteGroupButton = new JButton("Delete");
        deleteGroupButton.addActionListener(e -> doDeleteGroup());
        JButton upButton = new JButton("Up");
        upButton.addActionListener(e -> moveGroup(-1));
        JButton downButton = new JButton("Down");
        downButton.addActionListener(e -> moveGroup(1));
        JButton importButton = new JButton("Import...");
        importButton.setToolTipText("Add or update entries from a .cmgroup or .properties file in one group.");
        importButton.addActionListener(e -> doImportIntoGroup());
        JButton exportButton = new JButton("Export...");
        exportButton.setToolTipText("Export the entries of the selected group to a .cmgroup file.");
        exportButton.addActionListener(e -> doExportGroup());
        JButton exportAllButton = new JButton("Export All...");
        exportAllButton.setToolTipText("Export every group to its own .cmgroup file in a folder.");
        exportAllButton.addActionListener(e -> doExportAllGroups());
        editControls.add(newGroupButton);
        editControls.add(renameGroupButton);
        editControls.add(deleteGroupButton);
        editControls.add(upButton);
        editControls.add(downButton);
        entryEditControls.add(importButton);

        JPanel groupPanel = new JPanel(new MigLayout("fill, insets 0", "[grow]", "[grow][][][]"));
        groupPanel.setBackground(Color.WHITE);
        groupPanel.setBorder(titledBorder("Groups"));
        // Small preferred heights: the Administrator lays out its content at the preferred
        // size, so a tall table would push the buttons below the bottom of smaller screens.
        // "grow" still fills all the room the window has.
        groupPanel.add(new JScrollPane(groupList), "grow, h 60:120:, wrap");
        groupPanel.add(newGroupButton, "split 3, sgx gb, growx");
        groupPanel.add(renameGroupButton, "sgx gb, growx");
        groupPanel.add(deleteGroupButton, "sgx gb, growx, wrap");
        groupPanel.add(upButton, "split 2, sgx gb2, growx");
        groupPanel.add(downButton, "sgx gb2, growx, wrap");
        groupPanel.add(importButton, "split 3, sgx gb3, growx");
        groupPanel.add(exportButton, "sgx gb3, growx");
        groupPanel.add(exportAllButton, "sgx gb3, growx");

        // Entries
        tableModel = new EntryTableModel();
        table = new MirthTable();
        table.setModel(tableModel);
        table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        table.getTableHeader().setReorderingAllowed(false);
        table.setSortable(true);
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        table.setDragEnabled(true);
        table.setTransferHandler(new RowDragHandler());

        TextFieldCellEditor textEditor = new TextFieldCellEditor() {
            @Override
            protected boolean valueChanged(String value) {
                setSaveEnabled(true);
                return true;
            }
        };
        table.getColumnExt(COL_KEY).setCellEditor(textEditor);
        table.getColumnExt(COL_COMMENT).setCellEditor(textEditor);
        table.getColumnExt(COL_VALUE).setCellEditor(new MirthDialogTableCellEditor(table));
        groupComboBox = new JComboBox<String>();
        table.getColumnExt(COL_GROUP).setCellEditor(new DefaultCellEditor(groupComboBox));

        if (Preferences.userNodeForPackage(Mirth.class).getBoolean("highlightRows", true)) {
            table.setHighlighters(HighlighterFactory.createAlternateStriping(UIConstants.HIGHLIGHTER_COLOR, UIConstants.BACKGROUND_COLOR));
        }

        filterField = new JTextField();
        filterField.setToolTipText("Show only entries whose key or comment contains this text.");
        filterField.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) {
                refreshView();
            }

            public void removeUpdate(DocumentEvent e) {
                refreshView();
            }

            public void changedUpdate(DocumentEvent e) {
                refreshView();
            }
        });

        showValuesCheckbox = new JCheckBox("Show values");
        showValuesCheckbox.setBackground(Color.WHITE);
        showValuesCheckbox.setToolTipText("If enabled, values in the table will be shown.");
        showValuesCheckbox.addActionListener(e -> {
            userPreferences.putBoolean(SHOW_VALUES_KEY, showValuesCheckbox.isSelected());
            updateValueRenderer();
        });

        JButton addButton = new JButton("Add");
        addButton.addActionListener(e -> addEntry());
        JButton removeButton = new JButton("Remove");
        removeButton.addActionListener(e -> removeEntries());
        JButton moveButton = new JButton("Move...");
        moveButton.addActionListener(e -> doMoveEntries());
        JButton renameKeyButton = new JButton("Rename key...");
        renameKeyButton.setToolTipText("Give the selected entry another key, and show the places that use the old one.");
        renameKeyButton.addActionListener(e -> doRenameKey());
        usagesButton = new JButton("Where used...");
        usagesButton.setToolTipText("Show the channels, scripts, code templates and alerts that use the selected entries.");
        usagesButton.addActionListener(e -> doShowUsages());
        checkButton = new JButton("Missing / unused...");
        checkButton.setToolTipText("Check all entries: show keys that are used but don't exist, and entries that nothing seems to use.");
        checkButton.addActionListener(e -> doCheckEntries());
        historyButton = new JButton("History...");
        historyButton.setToolTipText("Show who changed which entry and when, and restore an old value. With one entry selected, its changes are shown first.");
        historyButton.addActionListener(e -> doShowHistory());
        entryEditControls.add(addButton);
        entryEditControls.add(removeButton);
        editControls.add(moveButton);
        entryEditControls.add(renameKeyButton);

        JPanel entryPanel = new JPanel(new MigLayout("fill, insets 0", "[][grow][]", "[][grow]"));
        entryPanel.setBackground(Color.WHITE);
        entryPanel.setBorder(titledBorder("Entries"));
        entryPanel.add(new JLabel("Filter:"));
        entryPanel.add(filterField, "growx");
        entryPanel.add(showValuesCheckbox, "wrap");
        entryPanel.add(new JScrollPane(table), "span 2, grow, h 60:120:");
        entryPanel.add(addButton, "flowy, split 7, growx, aligny top");
        entryPanel.add(removeButton, "growx");
        entryPanel.add(moveButton, "growx");
        entryPanel.add(renameKeyButton, "growx");
        entryPanel.add(usagesButton, "growx");
        entryPanel.add(checkButton, "growx");
        entryPanel.add(historyButton, "growx");

        JSplitPane splitPane = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, groupPanel, entryPanel);
        splitPane.setBorder(null);
        splitPane.setBackground(Color.WHITE);
        splitPane.setDividerLocation(280);
        splitPane.setResizeWeight(0);

        content.add(splitPane, "grow, height 100px:100%:100%");

        rebuildGroupList(GroupItem.ALL);
    }

    private static javax.swing.border.Border titledBorder(String title) {
        return javax.swing.BorderFactory.createTitledBorder(javax.swing.BorderFactory.createMatteBorder(1, 0, 0, 0, new Color(204, 204, 204)), title, javax.swing.border.TitledBorder.DEFAULT_JUSTIFICATION, javax.swing.border.TitledBorder.DEFAULT_POSITION, new java.awt.Font("Tahoma", 1, 11));
    }

    // ------------------------------------------------------------------ model classes

    static class Row {
        String key;
        String value;
        String comment;
        String group;
        /** The key this entry has on the server, or null if it isn't there yet. */
        String savedKey;

        Row(String key, String value, String comment, String group) {
            this.key = key == null ? "" : key;
            this.value = value == null ? "" : value;
            this.comment = comment == null ? "" : comment;
            this.group = group;
        }
    }

    static class GroupItem {
        enum Kind {
            ALL, UNGROUPED, GROUP
        }

        static final GroupItem ALL = new GroupItem(Kind.ALL, "All entries");
        static final GroupItem UNGROUPED = new GroupItem(Kind.UNGROUPED, UNGROUPED_LABEL);

        final Kind kind;
        final String name;

        private GroupItem(Kind kind, String name) {
            this.kind = kind;
            this.name = name;
        }

        static GroupItem group(String name) {
            return new GroupItem(Kind.GROUP, name);
        }

        boolean matches(Row row) {
            switch (kind) {
                case ALL:
                    return true;
                case UNGROUPED:
                    return row.group == null;
                default:
                    return name.equals(row.group);
            }
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof GroupItem && ((GroupItem) o).kind == kind && ((GroupItem) o).name.equals(name);
        }

        @Override
        public int hashCode() {
            return Objects.hash(kind, name);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    private class EntryTableModel extends AbstractTableModel {
        private final String[] columns = { COL_KEY, COL_VALUE, COL_COMMENT, COL_GROUP };

        @Override
        public int getRowCount() {
            return visibleRows.size();
        }

        @Override
        public int getColumnCount() {
            return columns.length;
        }

        @Override
        public String getColumnName(int column) {
            return columns[column];
        }

        @Override
        public boolean isCellEditable(int rowIndex, int columnIndex) {
            // Moving an entry to another group only changes the layout; the rest changes the map.
            return COL_GROUP.equals(columns[columnIndex]) ? canEdit : canEditEntries;
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            Row row = visibleRows.get(rowIndex);
            switch (columnIndex) {
                case 0:
                    return row.key;
                case 1:
                    return row.value;
                case 2:
                    return row.comment;
                default:
                    return row.group == null ? UNGROUPED_LABEL : row.group;
            }
        }

        @Override
        public void setValueAt(Object value, int rowIndex, int columnIndex) {
            if (rowIndex < 0 || rowIndex >= visibleRows.size()) {
                return;
            }
            Row row = visibleRows.get(rowIndex);
            String text = value == null ? "" : value.toString();
            switch (columnIndex) {
                case 0:
                    row.key = text;
                    break;
                case 1:
                    row.value = text;
                    break;
                case 2:
                    row.comment = text;
                    break;
                default:
                    String group = UNGROUPED_LABEL.equals(text) || text.isEmpty() ? null : text;
                    if (!Objects.equals(group, row.group)) {
                        row.group = group;
                        setSaveEnabled(true);
                        // The row may no longer belong to the selected group.
                        SwingUtilities.invokeLater(ConfigMapGroupsPanel.this::refreshView);
                    }
                    return;
            }
            fireTableRowsUpdated(rowIndex, rowIndex);
        }
    }

    private class GroupRenderer extends DefaultListCellRenderer {
        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
            GroupItem item = (GroupItem) value;
            JLabel label = (JLabel) super.getListCellRendererComponent(list, item.name + "  (" + countIn(item) + ")", index, isSelected, cellHasFocus);
            if (item.kind == GroupItem.Kind.GROUP) {
                label.setIcon(UIManager.getIcon("Tree.closedIcon"));
            } else {
                label.setIcon(null);
                label.setFont(label.getFont().deriveFont(java.awt.Font.ITALIC));
            }
            return label;
        }
    }

    // ------------------------------------------------------------------ drag entries onto a group

    private static final DataFlavor ROWS_FLAVOR = createRowsFlavor();

    private static DataFlavor createRowsFlavor() {
        try {
            return new DataFlavor(DataFlavor.javaJVMLocalObjectMimeType + ";class=java.util.List", "Configuration map entries", ConfigMapGroupsPanel.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    private class RowDragHandler extends TransferHandler {
        @Override
        public int getSourceActions(JComponent c) {
            return MOVE;
        }

        @Override
        protected Transferable createTransferable(JComponent c) {
            final List<Row> selected = selectedRows();
            if (selected.isEmpty()) {
                return null;
            }
            return new Transferable() {
                public DataFlavor[] getTransferDataFlavors() {
                    return new DataFlavor[] { ROWS_FLAVOR };
                }

                public boolean isDataFlavorSupported(DataFlavor flavor) {
                    return ROWS_FLAVOR.equals(flavor);
                }

                public Object getTransferData(DataFlavor flavor) throws UnsupportedFlavorException {
                    if (!isDataFlavorSupported(flavor)) {
                        throw new UnsupportedFlavorException(flavor);
                    }
                    return selected;
                }
            };
        }
    }

    private class GroupDropHandler extends TransferHandler {
        @Override
        public boolean canImport(TransferSupport support) {
            if (!canEdit || !support.isDrop() || !support.isDataFlavorSupported(ROWS_FLAVOR)) {
                return false;
            }
            int index = ((JList.DropLocation) support.getDropLocation()).getIndex();
            return index >= 0 && index < groupListModel.size() && groupListModel.get(index).kind != GroupItem.Kind.ALL;
        }

        @Override
        @SuppressWarnings("unchecked")
        public boolean importData(TransferSupport support) {
            if (!canImport(support)) {
                return false;
            }
            GroupItem target = groupListModel.get(((JList.DropLocation) support.getDropLocation()).getIndex());
            try {
                List<Row> dropped = (List<Row>) support.getTransferable().getTransferData(ROWS_FLAVOR);
                stopEditing();
                moveRows(dropped, target.kind == GroupItem.Kind.GROUP ? target.name : null);
                return true;
            } catch (Exception e) {
                return false;
            }
        }
    }

    /**
     * The Administrator's Settings tabs all get the height of the tallest tab's minimum size, which
     * can be more than the window shows (no scroll bar appears). This lays the tab out in the part
     * that is actually visible, so the buttons at the bottom stay on screen on smaller displays.
     */
    private static final class VisibleAreaLayout implements java.awt.LayoutManager {
        private final java.awt.Component content;

        VisibleAreaLayout(java.awt.Component content) {
            this.content = content;
        }

        @Override
        public void layoutContainer(java.awt.Container parent) {
            int height = parent.getHeight();
            if (parent instanceof javax.swing.JComponent) {
                java.awt.Rectangle visible = ((javax.swing.JComponent) parent).getVisibleRect();
                if (visible.height > 0) {
                    height = Math.min(height, visible.y + visible.height);
                }
            }
            height = Math.max(height, content.getMinimumSize().height);
            content.setBounds(0, 0, parent.getWidth(), height);
        }

        @Override
        public java.awt.Dimension preferredLayoutSize(java.awt.Container parent) {
            return content.getPreferredSize();
        }

        @Override
        public java.awt.Dimension minimumLayoutSize(java.awt.Container parent) {
            return content.getMinimumSize();
        }

        @Override
        public void addLayoutComponent(String name, java.awt.Component comp) {}

        @Override
        public void removeLayoutComponent(java.awt.Component comp) {}
    }

    private java.awt.Component watchedViewport;
    private final java.awt.event.ComponentListener viewportListener = new java.awt.event.ComponentAdapter() {
        @Override
        public void componentResized(java.awt.event.ComponentEvent e) {
            revalidate();
            repaint();
        }
    };

    @Override
    public void addNotify() {
        super.addNotify();
        // The visible part changes when the window is resized, even if this tab's size doesn't.
        java.awt.Component viewport = SwingUtilities.getAncestorOfClass(javax.swing.JViewport.class, this);
        if (viewport != null && viewport != watchedViewport) {
            if (watchedViewport != null) {
                watchedViewport.removeComponentListener(viewportListener);
            }
            viewport.addComponentListener(viewportListener);
            watchedViewport = viewport;
        }
    }

    @Override
    public void removeNotify() {
        if (watchedViewport != null) {
            watchedViewport.removeComponentListener(viewportListener);
            watchedViewport = null;
        }
        super.removeNotify();
    }

    /**
     * Reads the configuration map through this plugin's own REST call, which needs View Config
     * Map Groups rather than the engine's View Configuration Map. A role can then use this tab
     * while the built-in Configuration Map tab is hidden.
     */
    private Map<String, ConfigurationProperty> readConfigurationMap() throws ClientException {
        return getFrame().mirthClient.getServlet(ConfigMapGroupsServletInterface.class).getConfigurationMap();
    }

}
