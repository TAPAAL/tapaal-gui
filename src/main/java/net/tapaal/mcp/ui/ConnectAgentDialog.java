package net.tapaal.mcp.ui;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;

import net.tapaal.Preferences;
import net.tapaal.mcp.server.McpServerController;
import pipe.gui.TAPAALGUI;

/**
 * Tools &gt; Connect an agent: turns the agent endpoint on or off and shows the command that connects Claude Code to it.
 */
public final class ConnectAgentDialog extends JDialog {
    private static final String MASK = "••••••••";
    private static ConnectAgentDialog instance;

    private final JCheckBox enableBox = new JCheckBox("Let AI agents connect");
    private final JTextField portField = new JTextField(6);
    private final JLabel statusLabel = new JLabel();
    private final JTextField commandField = new JTextField(60);
    private final JCheckBox showTokenBox = new JCheckBox("Show");
    private String lastError;

    /** Shows the dialog, creating it on first use. Call on the EDT. */
    public static void showDialog() {
        if (instance == null) {
            instance = new ConnectAgentDialog(TAPAALGUI.getApp());
        }
        instance.refresh();
        instance.setVisible(true);
        instance.toFront();
    }

    /** Updates the dialog (if it was ever shown) to the endpoint's state and the saved settings. Call on the EDT. */
    public static void refreshFromPreferences() {
        if (instance != null) {
            instance.lastError = null;
            instance.portField.setText(String.valueOf(Preferences.getInstance().getAgentPort()));
            instance.refresh();
        }
    }

    /** The command that registers this TAPAAL with Claude Code. */
    public static String claudeCommand(int port, String token) {
        return "claude mcp add --transport http tapaal http://127.0.0.1:" + port + "/mcp --header \"Authorization: Bearer " + token + "\"";
    }

    private ConnectAgentDialog(JFrame owner) {
        super(owner, "Connect an agent", false);
        setDefaultCloseOperation(HIDE_ON_CLOSE);

        JPanel content = new JPanel(new GridBagLayout());
        content.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 4, 4, 4);
        c.anchor = GridBagConstraints.WEST;

        c.gridx = 0;
        c.gridy = 0;
        c.gridwidth = 3;
        content.add(enableBox, c);

        c.gridy = 1;
        c.gridwidth = 1;
        content.add(new JLabel("Port:"), c);
        c.gridx = 1;
        c.gridwidth = 2;
        content.add(portField, c);

        c.gridx = 0;
        c.gridy = 2;
        c.gridwidth = 1;
        content.add(new JLabel("Status:"), c);
        c.gridx = 1;
        c.gridwidth = 2;
        content.add(statusLabel, c);

        c.gridx = 0;
        c.gridy = 3;
        c.gridwidth = 3;
        content.add(new JLabel("To connect Claude Code, run this command in a terminal:"), c);

        c.gridy = 4;
        c.gridwidth = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        commandField.setEditable(false);
        content.add(commandField, c);
        c.gridx = 1;
        c.fill = GridBagConstraints.NONE;
        c.weightx = 0;
        content.add(showTokenBox, c);
        c.gridx = 2;
        JButton copyButton = new JButton("Copy");
        content.add(copyButton, c);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton closeButton = new JButton("Close");
        buttons.add(closeButton);

        getContentPane().setLayout(new BorderLayout());
        getContentPane().add(content, BorderLayout.CENTER);
        getContentPane().add(buttons, BorderLayout.SOUTH);

        enableBox.addActionListener(e -> toggleEndpoint());
        showTokenBox.addActionListener(e -> refresh());
        copyButton.addActionListener(e -> Toolkit.getDefaultToolkit().getSystemClipboard()
            .setContents(new StringSelection(claudeCommand(currentPort(), Preferences.getInstance().getAgentToken())), null));
        closeButton.addActionListener(e -> setVisible(false));

        portField.setText(String.valueOf(Preferences.getInstance().getAgentPort()));
        pack();
        setLocationRelativeTo(owner);
    }

    private void toggleEndpoint() {
        Preferences prefs = Preferences.getInstance();
        McpServerController controller = McpServerController.getInstance();
        lastError = null;
        if (enableBox.isSelected()) {
            int port = parsePort();
            if (port < 0) {
                lastError = "The port must be a number from 1 to 65535.";
            } else {
                prefs.setAgentPort(port);
                try {
                    controller.startFromPreferences();
                    prefs.setAgentEndpointEnabled(true);
                } catch (Exception ex) {
                    lastError = ex.getMessage();
                    prefs.setAgentEndpointEnabled(false);
                }
            }
        } else {
            controller.stop();
            prefs.setAgentEndpointEnabled(false);
        }
        refresh();
    }

    private void refresh() {
        McpServerController controller = McpServerController.getInstance();
        boolean running = controller.isRunning();
        enableBox.setSelected(running);
        portField.setEnabled(!running);
        if (running) {
            portField.setText(String.valueOf(controller.port()));
            statusLabel.setText("Running at " + controller.url());
        } else if (lastError != null) {
            statusLabel.setText("Error: " + lastError);
        } else {
            statusLabel.setText("Stopped");
        }
        String token = showTokenBox.isSelected() ? Preferences.getInstance().getAgentToken() : MASK;
        commandField.setText(claudeCommand(currentPort(), token));
        pack();
    }

    private int currentPort() {
        McpServerController controller = McpServerController.getInstance();
        if (controller.isRunning()) {
            return controller.port();
        }
        int port = parsePort();
        return port < 0 ? Preferences.getInstance().getAgentPort() : port;
    }

    /** The port typed in the field, or -1 when it is not a valid port. */
    private int parsePort() {
        try {
            int port = Integer.parseInt(portField.getText().trim());
            return port >= 1 && port <= 65535 ? port : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
