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
import com.mirth.connect.client.ui.components.MirthButton;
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

    private DefaultListModel<GroupItem> groupListModel;
    private JList<GroupItem> groupList;
    private EntryTableModel tableModel;
    private MirthTable table;
    private JTextField filterField;
    private JCheckBox showValuesCheckbox;
    private JComboBox<String> groupComboBox;
    private boolean updatingGroupList;

    /** Controls that change entries or groups; disabled for users whose role can't save. */
    private final List<JComponent> editControls = new ArrayList<JComponent>();
    private boolean canEdit = true;

    public ConfigMapGroupsPanel(String tabName, String pluginName) {
        super(tabName);
        this.pluginName = pluginName;

        initComponents();

        int first = addTask("doNewGroup", "New Group", "Create a new configuration map group.", "", icon("images/add.png"));
        addTask("doRenameGroup", "Rename Group", "Rename the selected group.", "", icon("images/application_form_edit.png"));
        addTask("doDeleteGroup", "Delete Group", "Delete the selected group. Its entries are kept and become ungrouped.", "", icon("images/delete.png"));
        addTask("doMoveEntries", "Move Entries", "Move the selected entries to another group.", "", icon("images/table_edit.png"));
        addTask("doExportGroup", "Export Group", "Export the entries of the selected group to a .cmgroup file.", "", icon("images/report_go.png"));
        int last = addTask("doImportIntoGroup", "Import into Group", "Add or update entries from a .cmgroup or .properties file in one group. Other entries are not changed.", "", icon("images/report_disk.png"));
        setVisibleTasks(first, last, true);
        applyPermissions();
    }

    /**
     * With a role-based authorization plugin (such as Role-Based Access Control), editing needs
     * "Save Config Map Groups" and the engine's Edit Configuration Map permission. Without one,
     * every check allows. The server enforces the same permissions on save.
     */
    private void applyPermissions() {
        com.mirth.connect.client.ui.AuthorizationController authorization = com.mirth.connect.client.ui.AuthorizationControllerFactory.getAuthorizationController();
        canEdit = authorization.checkTask(getTaskPane().getName(), TaskConstants.SETTINGS_SAVE)
                && authorization.checkTask(TaskConstants.SETTINGS_KEY_PREFIX + "Configuration Map", TaskConstants.SETTINGS_SAVE);
        for (JComponent control : editControls) {
            control.setEnabled(canEdit);
        }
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
                    map = getFrame().mirthClient.getConfigurationMap();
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

        groups.clear();
        groups.addAll(layout.getGroups());

        Map<String, ConfigurationProperty> sorted = new TreeMap<String, ConfigurationProperty>(String.CASE_INSENSITIVE_ORDER);
        sorted.putAll(map);
        rows.clear();
        for (Entry<String, ConfigurationProperty> entry : sorted.entrySet()) {
            ConfigurationProperty property = entry.getValue();
            rows.add(new Row(entry.getKey(), property == null ? "" : property.getValue(), property == null ? "" : property.getComment(), layout.getAssignments().get(entry.getKey())));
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

        final String workingId = getFrame().startWorking("Checking for changes made elsewhere...");

        SwingWorker<Boolean, Void> check = new SwingWorker<Boolean, Void>() {
            @Override
            public Boolean doInBackground() throws Exception {
                Map<String, ConfigurationProperty> current = getFrame().mirthClient.getConfigurationMap();
                return !sameMap(current, loadedMap);
            }

            @Override
            public void done() {
                getFrame().stopWorking(workingId);
                boolean changedElsewhere;
                try {
                    changedElsewhere = get();
                } catch (Exception e) {
                    getFrame().alertThrowable(getFrame(), e);
                    return;
                }
                if (changedElsewhere && !getFrame().alertOption(ConfigMapGroupsPanel.this, "The configuration map was changed on the server since you loaded it,\nfor example in the Configuration Map tab or by another user.\n\nSaving will replace those changes with what is shown here. Save anyway?")) {
                    return;
                }
                save(map, layout);
            }
        };
        check.execute();

        return true;
    }

    private void save(final Map<String, ConfigurationProperty> map, final GroupLayout layout) {
        final String workingId = getFrame().startWorking("Saving " + getTabName() + " settings...");

        SwingWorker<Void, Void> worker = new SwingWorker<Void, Void>() {
            private boolean saved;

            @Override
            public Void doInBackground() {
                try {
                    getFrame().mirthClient.setConfigurationMap(map);
                    getFrame().mirthClient.setPluginProperties(pluginName, layout.toProperties(map.keySet()));
                    saved = true;
                } catch (ClientException e) {
                    getFrame().alertThrowable(getFrame(), e);
                }
                return null;
            }

            @Override
            public void done() {
                if (saved) {
                    loadedMap = copy(map);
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

        String defaultName = item.kind == GroupItem.Kind.ALL ? "configuration-map" : "configmap-" + item.name.replaceAll("[^A-Za-z0-9._-]+", "_");
        java.io.File file = chooseExportFile(defaultName);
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
     * into the group when they already exist. Entries that aren't in the file are not changed.
     * Nothing is stored until Save.
     */
    public void doImportIntoGroup() {
        if (!canEdit) {
            return;
        }
        stopEditing();
        java.io.File file = chooseImportFile();
        if (file == null) {
            return;
        }

        Map<String, String[]> imported = new java.util.LinkedHashMap<String, String[]>();
        String headerGroup;
        try {
            byte[] bytes = java.nio.file.Files.readAllBytes(file.toPath());
            String text = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
            if (GroupExport.isGroupFile(text)) {
                // A group export file (.cmgroup): UTF-8, read with our own reader because
                // Commons Configuration refuses its marker line.
                GroupExport.Parsed parsed = GroupExport.read(text);
                headerGroup = GroupExport.groupFromHeader(parsed.header);
                for (String[] entry : parsed.rows) {
                    if (!entry[0].isBlank()) {
                        imported.put(entry[0], new String[] { entry[1], entry[2] });
                    }
                }
            } else {
                // Any other .properties file, such as one from the built-in Export Map:
                // read it the same way the built-in Import Map does.
                org.apache.commons.configuration2.PropertiesConfiguration properties = com.mirth.connect.client.core.PropertiesConfigurationUtil.create(new java.io.ByteArrayInputStream(bytes));
                headerGroup = GroupExport.groupFromHeader(properties.getLayout().getCanonicalHeaderComment(false));
                java.util.Iterator<String> keys = properties.getKeys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    if (key == null || key.isBlank()) {
                        continue;
                    }
                    String comment = properties.getLayout().getCanonicalComment(key, false);
                    imported.put(key, new String[] { properties.getString(key), comment == null ? "" : comment });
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

        int existing = 0;
        for (Row row : rows) {
            if (imported.containsKey(row.key)) {
                existing++;
            }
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

        String message = "Import " + imported.size() + " entr" + (imported.size() == 1 ? "y" : "ies") + " from " + file.getName() + ".";
        if (existing > 0) {
            message += "\n" + existing + (existing == 1 ? " of these keys already exists. Its" : " of these keys already exist. Their")
                    + " value and comment will be replaced\nand " + (existing == 1 ? "it" : "they") + " will be moved into the chosen group.";
        }
        message += "\nOther entries are not changed. Click Save afterwards to store the import.\n\nImport into:";
        Object choice = JOptionPane.showInputDialog(this, message, "Import into Group", JOptionPane.PLAIN_MESSAGE, null, options.toArray(), initial);
        if (choice == null) {
            return;
        }

        String target;
        if (choice.equals(newGroupOption)) {
            target = headerGroup;
            groups.add(target);
        } else {
            target = UNGROUPED_LABEL.equals(choice) ? null : (String) choice;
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
        if (!canEdit) {
            return;
        }
        stopEditing();
        GroupItem item = selectedItem();
        Row row = new Row("", "", "", item != null && item.kind == GroupItem.Kind.GROUP ? item.name : null);
        rows.add(row);
        filterField.setText("");
        refreshView();
        int modelIndex = visibleRows.indexOf(row);
        if (modelIndex >= 0) {
            int viewIndex = table.convertRowIndexToView(modelIndex);
            table.setRowSelectionInterval(viewIndex, viewIndex);
            table.scrollRowToVisible(viewIndex);
        }
        setSaveEnabled(true);
    }

    private void removeEntries() {
        if (!canEdit) {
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

        MirthButton newGroupButton = new MirthButton("New");
        newGroupButton.addActionListener(e -> doNewGroup());
        MirthButton renameGroupButton = new MirthButton("Rename");
        renameGroupButton.addActionListener(e -> doRenameGroup());
        MirthButton deleteGroupButton = new MirthButton("Delete");
        deleteGroupButton.addActionListener(e -> doDeleteGroup());
        MirthButton upButton = new MirthButton("Up");
        upButton.addActionListener(e -> moveGroup(-1));
        MirthButton downButton = new MirthButton("Down");
        downButton.addActionListener(e -> moveGroup(1));
        MirthButton importButton = new MirthButton("Import...");
        importButton.setToolTipText("Add or update entries from a .cmgroup or .properties file in one group.");
        importButton.addActionListener(e -> doImportIntoGroup());
        MirthButton exportButton = new MirthButton("Export...");
        exportButton.setToolTipText("Export the entries of the selected group to a .cmgroup file.");
        exportButton.addActionListener(e -> doExportGroup());
        editControls.add(newGroupButton);
        editControls.add(renameGroupButton);
        editControls.add(deleteGroupButton);
        editControls.add(upButton);
        editControls.add(downButton);
        editControls.add(importButton);

        JPanel groupPanel = new JPanel(new MigLayout("fill, insets 0", "[grow]", "[grow][][]"));
        groupPanel.setBackground(Color.WHITE);
        groupPanel.setBorder(titledBorder("Groups"));
        // Small preferred heights: the Administrator lays out its content at the preferred
        // size, so a tall table would push the buttons below the bottom of smaller screens.
        // "grow" still fills all the room the window has.
        groupPanel.add(new JScrollPane(groupList), "grow, h 60:120:, wrap");
        groupPanel.add(newGroupButton, "split 3, sgx gb, growx");
        groupPanel.add(renameGroupButton, "sgx gb, growx");
        groupPanel.add(deleteGroupButton, "sgx gb, growx, wrap");
        groupPanel.add(upButton, "split 4, sgx gb2, growx");
        groupPanel.add(downButton, "sgx gb2, growx");
        groupPanel.add(importButton, "sgx gb2, growx");
        groupPanel.add(exportButton, "sgx gb2, growx");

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

        MirthButton addButton = new MirthButton("Add");
        addButton.addActionListener(e -> addEntry());
        MirthButton removeButton = new MirthButton("Remove");
        removeButton.addActionListener(e -> removeEntries());
        MirthButton moveButton = new MirthButton("Move...");
        moveButton.addActionListener(e -> doMoveEntries());
        editControls.add(addButton);
        editControls.add(removeButton);
        editControls.add(moveButton);

        JPanel entryPanel = new JPanel(new MigLayout("fill, insets 0", "[][grow][]", "[][grow]"));
        entryPanel.setBackground(Color.WHITE);
        entryPanel.setBorder(titledBorder("Entries"));
        entryPanel.add(new JLabel("Filter:"));
        entryPanel.add(filterField, "growx");
        entryPanel.add(showValuesCheckbox, "wrap");
        entryPanel.add(new JScrollPane(table), "span 2, grow, h 60:120:");
        entryPanel.add(addButton, "flowy, split 3, growx, aligny top");
        entryPanel.add(removeButton, "growx");
        entryPanel.add(moveButton, "growx");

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
            return canEdit;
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
}
