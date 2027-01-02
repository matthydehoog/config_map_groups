package io.github.matthydehoog.configmapgroups;

import java.awt.Color;
import java.awt.Component;
import java.util.Collection;

import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

import net.miginfocom.swing.MigLayout;

/** The Rename Key dialog: asks for the new key, and shows the places that use the old one. */
class RenamePanel extends JPanel {

    static final String TITLE = "Rename Key";

    private final String currentKey;
    private final Collection<String> otherKeys;
    private final JTextField field;
    private final JLabel message = UsagePanel.label(" ");
    private final JButton renameButton = new JButton("Rename");

    /**
     * @param usedKey the key that was searched: the one the entry has on the server
     * @param report where that key is used, or null if that isn't known
     * @param notSearched why the report is missing
     */
    RenamePanel(String currentKey, String usedKey, Collection<String> otherKeys, UsageReport report, String notSearched) {
        super(new MigLayout("insets 0, fill, hidemode 3", "[][grow]", ""));
        this.currentKey = currentKey;
        this.otherKeys = otherKeys;
        field = new JTextField(currentKey, 30);

        add(UsagePanel.label("Rename \"" + currentKey + "\" to:"));
        add(field, "growx, wrap");
        message.setForeground(new Color(176, 32, 32));
        add(message, "skip 1, wmin 0, wrap");
        add(UsagePanel.label(KeyRename.KEPT), "span 2, wmin 0, wrap");
        for (String line : KeyRename.consequences(usedKey, currentKey, report != null && !report.usages.isEmpty())) {
            add(UsagePanel.label(line), "span 2, wmin 0, wrap");
        }
        if (report == null) {
            add(UsagePanel.label(notSearched), "span 2, wmin 0, gaptop 8");
        } else {
            add(new UsagePanel(report), "span 2, grow, push, gaptop 8");
        }

        field.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) {
                check();
            }

            public void removeUpdate(DocumentEvent e) {
                check();
            }

            public void changedUpdate(DocumentEvent e) {
                check();
            }
        });
        check();
    }

    private String newKey() {
        return field.getText().strip();
    }

    private void check() {
        String key = newKey();
        String problem = KeyRename.problem(key, otherKeys);
        String text = problem != null ? problem : KeyRename.hint(key);
        // A blank rather than no text, so the dialog doesn't move while typing.
        message.setText(text == null ? " " : text);
        renameButton.setEnabled(problem == null && !key.equals(currentKey));
    }

    /** Shows the dialog. Returns the new key, or null when the user cancels. */
    String showDialog(Component parent) {
        JButton cancelButton = new JButton("Cancel");
        JOptionPane pane = new JOptionPane(this, JOptionPane.PLAIN_MESSAGE, JOptionPane.DEFAULT_OPTION, null, new Object[] { renameButton, cancelButton }, renameButton);
        renameButton.addActionListener(e -> pane.setValue(renameButton));
        cancelButton.addActionListener(e -> pane.setValue(cancelButton));
        JDialog dialog = pane.createDialog(parent, TITLE);
        dialog.getRootPane().setDefaultButton(renameButton);
        dialog.setResizable(true);
        dialog.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowOpened(java.awt.event.WindowEvent e) {
                field.requestFocusInWindow();
                field.selectAll();
            }
        });
        dialog.setVisible(true);
        dialog.dispose();
        return pane.getValue() == renameButton ? newKey() : null;
    }
}
