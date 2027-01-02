package io.github.matthydehoog.configmapgroups;

import java.awt.Component;
import java.util.ArrayList;
import java.util.List;

import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingWorker;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;

import net.miginfocom.swing.MigLayout;

/** The History dialog: who changed which entry and when, with the old value and a way to restore it. */
class HistoryPanel extends JPanel {

    static final String TITLE = "History";

    private static final String[] COLUMNS = { "Time", "User", "Key", "Change", "Old value", "New value", "Old comment", "New comment" };
    private static final int[] WIDTHS = { 150, 130, 150, 130, 120, 120, 110, 110 };

    /** The server calls of the dialog. They are not made on the event thread. */
    interface Server {
        ChangeHistory load() throws Exception;

        void setDays(int days) throws Exception;

        void clear() throws Exception;
    }

    private interface Call {
        void run() throws Exception;
    }

    private final Server server;
    private final boolean canRestore;
    private final boolean canManage;
    private ChangeHistory history;
    private List<ChangeHistory.Change> shown = new ArrayList<ChangeHistory.Change>();

    private final JLabel summary = UsagePanel.label(" ");
    private final JTextField filter;
    private final JCheckBox showValues = new JCheckBox("Show values");
    private final HistoryTableModel model = new HistoryTableModel();
    private final JTable table = new JTable(model);
    private final JPanel notes = new JPanel(new MigLayout("insets 0, fillx, hidemode 3", "[grow]", ""));
    private final JLabel hint = UsagePanel.label(" ");
    private final JComboBox<Integer> daysBox = new JComboBox<Integer>();
    private final JButton clearButton = new JButton("Delete history...");
    private final JButton restoreButton = new JButton("Restore old value");
    private boolean updating;

    HistoryPanel(ChangeHistory history, String filterText, boolean valuesShown, boolean canRestore, boolean canManage, Server server) {
        super(new MigLayout("insets 0, fill, hidemode 3", "[][grow][]", ""));
        this.server = server;
        this.canRestore = canRestore;
        this.canManage = canManage;

        filter = new JTextField(filterText, 30);
        filter.setToolTipText("Show only changes whose key or user contains this text.");
        showValues.setSelected(valuesShown);
        add(new JLabel("Filter:"));
        add(filter, "growx");
        add(showValues, "wrap");
        add(summary, "span, wmin 0, wrap");

        table.getTableHeader().setReorderingAllowed(false);
        table.setFillsViewportHeight(true);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setDefaultRenderer(Object.class, new UsagePanel.PlainTextRenderer());
        for (int i = 0; i < WIDTHS.length; i++) {
            table.getColumnModel().getColumn(i).setPreferredWidth(WIDTHS[i]);
        }
        add(new JScrollPane(table), "span, grow, push, w 300:1020:, h 80:300:, wrap");
        add(notes, "span, growx, wmin 0, wrap");
        add(hint, "span, wmin 0, wrap");

        daysBox.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                return super.getListCellRendererComponent(list, value == null ? "" : ChangeHistory.daysLabel((Integer) value), index, isSelected, cellHasFocus);
            }
        });
        add(new JLabel("Keep changes for:"), "span, split 3, gaptop 8");
        add(daysBox);
        add(clearButton);

        filter.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) {
                refresh();
            }

            public void removeUpdate(DocumentEvent e) {
                refresh();
            }

            public void changedUpdate(DocumentEvent e) {
                refresh();
            }
        });
        showValues.addActionListener(e -> table.repaint());
        table.getSelectionModel().addListSelectionListener(e -> updateRestore());
        daysBox.addActionListener(e -> daysChosen());
        clearButton.addActionListener(e -> {
            if (confirm(ChangeHistory.CLEAR_WARNING)) {
                change(server::clear);
            }
        });
        show(history);
    }

    private void show(ChangeHistory newHistory) {
        history = newHistory;
        updating = true;
        daysBox.removeAllItems();
        boolean listed = false;
        for (int days : ChangeHistory.DAYS) {
            daysBox.addItem(days);
            listed |= days == history.days;
        }
        if (!listed) {
            // Set through the API.
            daysBox.insertItemAt(history.days, 0);
        }
        daysBox.setSelectedItem(history.days);
        updating = false;

        notes.removeAll();
        for (String note : history.notes(ChangeHistory::time)) {
            notes.add(UsagePanel.label(note), "wmin 0, wrap");
        }
        notes.revalidate();
        setBusy(false);
        refresh();
    }

    private void refresh() {
        shown = history.filtered(filter.getText());
        model.fireTableDataChanged();
        summary.setText(history.summary(shown.size()));
        updateRestore();
    }

    private ChangeHistory.Change selected() {
        int row = table.getSelectedRow();
        return row < 0 || row >= shown.size() ? null : shown.get(row);
    }

    private void updateRestore() {
        ChangeHistory.Change change = selected();
        restoreButton.setEnabled(canRestore && change != null && change.before != null);
        hint.setText(!canRestore ? " " : change != null && change.before == null ? ChangeHistory.NO_OLD_VALUE : ChangeHistory.RESTORE);
    }

    private void daysChosen() {
        Integer days = (Integer) daysBox.getSelectedItem();
        if (updating || days == null || days == history.days) {
            return;
        }
        String warning = ChangeHistory.shorterWarning(history.days, days);
        if (warning != null && !confirm(warning)) {
            daysBox.setSelectedItem(history.days);
            return;
        }
        change(() -> server.setDays(days));
    }

    private boolean confirm(String question) {
        return JOptionPane.showConfirmDialog(this, question, TITLE, JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE) == JOptionPane.OK_OPTION;
    }

    private void setBusy(boolean busy) {
        daysBox.setEnabled(canManage && !busy);
        clearButton.setEnabled(canManage && !busy && history.days != 0);
    }

    /** Makes a change on the server, and shows the history as it is after that. */
    private void change(Call call) {
        setBusy(true);
        new SwingWorker<ChangeHistory, Void>() {
            @Override
            protected ChangeHistory doInBackground() throws Exception {
                call.run();
                return server.load();
            }

            @Override
            protected void done() {
                try {
                    show(get());
                } catch (Exception e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    show(history);
                    JOptionPane.showMessageDialog(HistoryPanel.this, "The change history could not be changed: " + cause.getMessage(), TITLE, JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    /** Shows the dialog. Returns the change whose old value the user wants back, or null. */
    ChangeHistory.Change showDialog(Component parent) {
        JButton closeButton = new JButton("Close");
        JOptionPane pane = new JOptionPane(this, JOptionPane.PLAIN_MESSAGE, JOptionPane.DEFAULT_OPTION, null, new Object[] { restoreButton, closeButton }, closeButton);
        restoreButton.addActionListener(e -> pane.setValue(restoreButton));
        closeButton.addActionListener(e -> pane.setValue(closeButton));
        JDialog dialog = pane.createDialog(parent, TITLE);
        dialog.setResizable(true);
        dialog.setVisible(true);
        dialog.dispose();
        return pane.getValue() == restoreButton ? selected() : null;
    }

    private class HistoryTableModel extends AbstractTableModel {
        @Override
        public int getRowCount() {
            return shown.size();
        }

        @Override
        public int getColumnCount() {
            return COLUMNS.length;
        }

        @Override
        public String getColumnName(int column) {
            return COLUMNS[column];
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            ChangeHistory.Change change = shown.get(rowIndex);
            switch (columnIndex) {
                case 0:
                    return ChangeHistory.time(change.time);
                case 1:
                    return change.who();
                case 2:
                    return change.key;
                case 3:
                    return change.what();
                case 4:
                    return value(change.before);
                case 5:
                    return value(change.after);
                case 6:
                    return change.before == null ? "" : change.before[1];
                default:
                    return change.after == null ? "" : change.after[1];
            }
        }

        private String value(String[] state) {
            return state == null ? "" : ImportPreviewPanel.shown(state[0], showValues.isSelected());
        }
    }
}
