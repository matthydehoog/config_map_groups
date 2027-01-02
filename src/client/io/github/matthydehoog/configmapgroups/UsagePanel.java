package io.github.matthydehoog.configmapgroups;

import java.awt.Component;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;

import net.miginfocom.swing.MigLayout;

/** The Where Used dialog: every place that uses the chosen configuration map entries. */
class UsagePanel extends JPanel {

    static final String TITLE = "Where Used";

    UsagePanel(UsageReport report) {
        super(new MigLayout("insets 0, fill, hidemode 3", "[grow]", ""));
        add(label(report.summary()), "wmin 0, wrap");
        for (String warning : report.warnings) {
            add(label(warning), "wmin 0, wrap");
        }

        boolean showKey = report.keys.size() > 1;
        List<Object[]> rows = new ArrayList<Object[]>();
        for (UsageReport.Usage usage : report.usages) {
            rows.add(row(showKey, usage.key, usage));
        }
        for (String key : showKey ? report.unusedKeys() : List.<String>of()) {
            rows.add(new Object[] { key, "Not found", "", "", "" });
        }
        if (!rows.isEmpty()) {
            add(table(showKey, rows), "grow, push, w 300:950:, h 80:260:, gaptop 4, wrap");
        }
        if (report.hasPossible()) {
            add(label(UsageReport.POSSIBLE), "wmin 0, wrap");
        }
        if (report.readsOtherMaps()) {
            add(label(UsageReport.OTHER_MAPS), "wmin 0, wrap");
        }

        if (!report.unresolved.isEmpty()) {
            List<Object[]> lookups = new ArrayList<Object[]>();
            for (UsageReport.Usage usage : report.unresolved) {
                lookups.add(row(false, null, usage));
            }
            add(label(UsageReport.UNRESOLVED), "wmin 0, gaptop 12, wrap");
            add(table(false, lookups), "grow, w 300:950:, h 60:110:, wrap");
        }
        add(label(UsageReport.SEARCHED), "wmin 0, gaptop 8");
    }

    /** Shows the dialog until the user closes it. */
    void showDialog(Component parent) {
        showDialog(parent, this, TITLE);
    }

    static void showDialog(Component parent, JPanel content, String title) {
        JOptionPane pane = new JOptionPane(content, JOptionPane.PLAIN_MESSAGE, JOptionPane.DEFAULT_OPTION, null, new Object[] { "Close" }, "Close");
        JDialog dialog = pane.createDialog(parent, title);
        dialog.setResizable(true);
        dialog.setVisible(true);
        dialog.dispose();
    }

    static Object[] row(boolean showKey, String key, UsageReport.Usage usage) {
        return showKey ? new Object[] { key, usage.type, usage.name, usage.location, usage.text } : new Object[] { usage.type, usage.name, usage.location, usage.text };
    }

    static JLabel label(String text) {
        JLabel label = new JLabel();
        // Keys and channel names are shown as plain text, never as HTML.
        label.putClientProperty("html.disable", Boolean.TRUE);
        label.setText(text);
        label.setToolTipText(tooltip(text));
        return label;
    }

    private static JScrollPane table(boolean showKey, List<Object[]> rows) {
        String[] columns = showKey ? new String[] { "Key", "Type", "Name", "Location", "Line" } : new String[] { "Type", "Name", "Location", "Line" };
        int[] widths = showKey ? new int[] { 130, 100, 160, 270, 290 } : new int[] { 100, 180, 320, 350 };
        return table(columns, widths, rows);
    }

    static JScrollPane table(String[] columns, int[] widths, List<Object[]> rows) {
        JTable table = new JTable(new DefaultTableModel(rows.toArray(new Object[0][]), columns) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        });
        table.setAutoCreateRowSorter(true);
        table.getTableHeader().setReorderingAllowed(false);
        table.setFillsViewportHeight(true);
        table.setDefaultRenderer(Object.class, new PlainTextRenderer());
        for (int i = 0; i < widths.length; i++) {
            table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        }
        return new JScrollPane(table);
    }

    /** A tooltip that starts with &lt;html> would be rendered as HTML. */
    private static String tooltip(String text) {
        return text.isEmpty() || text.regionMatches(true, 0, "<html", 0, 5) ? null : text;
    }

    private static class PlainTextRenderer extends DefaultTableCellRenderer {
        PlainTextRenderer() {
            putClientProperty("html.disable", Boolean.TRUE);
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
            JComponent cell = (JComponent) super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            cell.setToolTipText(tooltip(String.valueOf(value)));
            return cell;
        }
    }
}
