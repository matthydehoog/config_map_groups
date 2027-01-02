package io.github.matthydehoog.configmapgroups;

import java.util.ArrayList;
import java.util.List;

import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;

import net.miginfocom.swing.MigLayout;

/** The Missing and Unused dialog: a check of the whole configuration map. */
class CheckPanel extends JPanel {

    static final String TITLE = "Missing and Unused";

    private static final String[] PLACE_COLUMNS = { "Key", "Type", "Name", "Location", "Line" };
    private static final int[] PLACE_WIDTHS = { 130, 100, 160, 270, 290 };

    CheckPanel(CheckReport report) {
        super(new MigLayout("insets 0, fill", "[grow]", ""));
        add(UsagePanel.label(report.summary()), "wmin 0, wrap");
        for (String warning : report.warnings) {
            add(UsagePanel.label(warning), "wmin 0, wrap");
        }

        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("Missing (" + CheckReport.keys(report.missing) + ")", places(report.missing, CheckReport.MISSING, report.hasPart ? CheckReport.PART : null));
        tabs.addTab("Possibly missing (" + CheckReport.keys(report.maybeMissing) + ")", places(report.maybeMissing, CheckReport.MAYBE_MISSING, null));
        tabs.addTab("Possibly unused (" + report.unused.size() + ")",
                tab(new ArrayList<Object[]>(report.unused), new String[] { "Key", "Group", "Found" }, new int[] { 350, 250, 350 }, CheckReport.UNUSED, null));
        List<Object[]> lookups = new ArrayList<Object[]>();
        for (UsageReport.Usage usage : report.unresolved) {
            lookups.add(UsagePanel.row(false, null, usage));
        }
        tabs.addTab("Check yourself (" + lookups.size() + ")", tab(lookups, new String[] { "Type", "Name", "Location", "Line" }, new int[] { 100, 180, 320, 350 }, UsageReport.UNRESOLVED, null));
        // Open on the first tab that has something in it.
        for (int i = 0; i < tabs.getTabCount(); i++) {
            if (!tabs.getTitleAt(i).endsWith("(0)")) {
                tabs.setSelectedIndex(i);
                break;
            }
        }
        add(tabs, "grow, push, gaptop 4, wrap");
        add(UsagePanel.label(UsageReport.SEARCHED), "wmin 0, gaptop 8");
    }

    private static JComponent places(List<UsageReport.Usage> usages, String text, String note) {
        List<Object[]> rows = new ArrayList<Object[]>();
        for (UsageReport.Usage usage : usages) {
            rows.add(UsagePanel.row(true, usage.key, usage));
        }
        return tab(rows, PLACE_COLUMNS, PLACE_WIDTHS, text, note);
    }

    private static JComponent tab(List<Object[]> rows, String[] columns, int[] widths, String text, String note) {
        JPanel panel = new JPanel(new MigLayout("insets 8, fill", "[grow]", ""));
        panel.add(UsagePanel.label(rows.isEmpty() ? "Nothing found." : text), "wmin 0, wrap");
        if (note != null) {
            panel.add(UsagePanel.label(note), "wmin 0, wrap");
        }
        panel.add(UsagePanel.table(columns, widths, rows), "grow, push, w 300:950:, h 80:300:");
        return panel;
    }
}
