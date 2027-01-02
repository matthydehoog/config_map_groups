package io.github.matthydehoog.configmapgroups;

import java.awt.Component;
import java.util.List;
import java.util.function.Function;

import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;

import net.miginfocom.swing.MigLayout;

/**
 * The Import into Group dialog: pick a group, and see what the import would do to each entry. The
 * preview follows the chosen group, because that decides which entries move.
 */
class ImportPreviewPanel extends JPanel {

    private static final String[] COLUMNS = { "Key", "Change", "Current value", "New value", "Current comment", "New comment" };
    private static final int[] WIDTHS = { 150, 210, 140, 140, 130, 130 };
    private static final String MASK = "********";
    private static final String BLANK = "(blank)";

    private final Function<String, ImportPlan> planner;
    private final JComboBox<String> groupBox;
    private final JCheckBox showValues = new JCheckBox("Show values");
    private final JLabel summary = new JLabel();
    private final PreviewTableModel model = new PreviewTableModel();
    private ImportPlan plan;

    /**
     * @param intro      what is imported, one label per line
     * @param options    the groups to choose from
     * @param initial    the option chosen first
     * @param showValues whether values are shown rather than masked at first
     * @param planner    gives the plan for a chosen option
     */
    ImportPreviewPanel(List<String> intro, List<String> options, String initial, boolean showValues, Function<String, ImportPlan> planner) {
        super(new MigLayout("insets 0, fill", "[][grow][]", ""));
        this.planner = planner;

        for (String line : intro) {
            add(new JLabel(line), "span, wrap");
        }

        groupBox = new JComboBox<String>(options.toArray(new String[0]));
        groupBox.setSelectedItem(initial);
        groupBox.addActionListener(e -> update());
        this.showValues.setSelected(showValues);
        this.showValues.addActionListener(e -> model.fireTableDataChanged());
        add(new JLabel("Import into:"), "gaptop 8");
        add(groupBox, "growx, wmin 0");
        add(this.showValues, "wrap");
        add(summary, "span, gaptop 4, wrap");

        JTable table = new JTable(model);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_SUBSEQUENT_COLUMNS);
        table.getTableHeader().setReorderingAllowed(false);
        table.setFillsViewportHeight(true);
        table.setDefaultRenderer(Object.class, new PreviewRenderer());
        for (int i = 0; i < WIDTHS.length; i++) {
            table.getColumnModel().getColumn(i).setPreferredWidth(WIDTHS[i]);
        }
        add(new JScrollPane(table), "span, grow, push, w 300:900:, h 100:260:, wrap");
        add(new JLabel("Entries that aren't in the file are not changed. Click Save afterwards to store the import."), "span");
        update();
    }

    private void update() {
        plan = planner.apply(getChoice());
        summary.setText((plan.isEmpty() ? "Nothing would change: " : "This import: ") + plan.summary() + ".");
        model.fireTableDataChanged();
    }

    String getChoice() {
        return (String) groupBox.getSelectedItem();
    }

    ImportPlan getPlan() {
        return plan;
    }

    /** Shows the dialog. Returns true if the user clicked Import. */
    boolean showDialog(Component parent) {
        Object[] buttons = { "Import", "Cancel" };
        JOptionPane pane = new JOptionPane(this, JOptionPane.PLAIN_MESSAGE, JOptionPane.OK_CANCEL_OPTION, null, buttons, buttons[0]);
        JDialog dialog = pane.createDialog(parent, "Import into Group");
        dialog.setResizable(true);
        dialog.setVisible(true);
        dialog.dispose();
        return buttons[0].equals(pane.getValue());
    }

    private String shown(String value) {
        return shown(value, showValues.isSelected());
    }

    /** A value as the dialogs show it: a blank one is visible as such, also when values are masked. */
    static String shown(String value, boolean showValues) {
        return value.isEmpty() ? BLANK : showValues ? value : MASK;
    }

    private class PreviewTableModel extends AbstractTableModel {
        @Override
        public int getRowCount() {
            return plan == null ? 0 : plan.changes.size();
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
            ImportPlan.Change change = plan.changes.get(rowIndex);
            switch (columnIndex) {
                case 0:
                    return change.incoming.key;
                case 1:
                    return change.description;
                case 2:
                    return change.current == null ? "" : shown(change.current.value);
                case 3:
                    return shown(change.incoming.value);
                case 4:
                    return change.current == null ? "" : change.current.comment;
                default:
                    return change.incoming.comment;
            }
        }
    }

    /** Shows text from the file as plain text, never as HTML, with the full text as tooltip. */
    private class PreviewRenderer extends DefaultTableCellRenderer {
        PreviewRenderer() {
            putClientProperty("html.disable", Boolean.TRUE);
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
            JComponent cell = (JComponent) super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            boolean changes = plan.changes.get(row).kind != ImportPlan.Kind.UNCHANGED;
            cell.setEnabled(changes);
            String text = String.valueOf(value);
            // A tooltip that starts with <html> would be rendered as HTML.
            cell.setToolTipText(text.isEmpty() || text.regionMatches(true, 0, "<html", 0, 5) ? null : text);
            return cell;
        }
    }
}
