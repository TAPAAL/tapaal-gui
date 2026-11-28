package net.tapaal.mcp.ui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Map;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

import net.tapaal.Preferences;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.server.McpServer;
import net.tapaal.mcp.server.McpServerController;
import pipe.gui.TAPAALGUI;

/**
 * Tools &gt; Connect an agent: turns the agent endpoint on or off, sets its port, shows the command that connects Claude
 * Code to it (token masked unless Show is on; Copy copies the real one), makes a new token, and tests the connection.
 * Non-modal.
 */
public final class ConnectAgentDialog extends JDialog {
    public static final String MASK = "••••••••";
    public static final String PORT_ERROR = "The port must be a number from 1 to 65535.";
    private static final String HOW_TO = "<html><b>How to connect</b><br>"
        + "Claude Code: run the command above in a terminal, then start <code>claude</code> and ask it about the net "
        + "open in TAPAAL.<br>"
        + "Other MCP clients: add an HTTP (streamable) MCP server with the URL shown in Status and the header "
        + "<code>Authorization: Bearer &lt;token&gt;</code> (copy the command to get the token).<br>"
        + "The endpoint only accepts connections from this computer.</html>";
    /** Shown once the port or the token changed: TAPAAL cannot change what an agent was set up with. */
    public static final String RECONNECT_NOTICE = "Agents set up for the old port or token can no longer connect. "
        + "Update them with the command below and reconnect (in Claude Code: run claude mcp remove tapaal, then the command "
        + "below, then /mcp).";
    private static ConnectAgentDialog instance;

    private final JCheckBox enableBox = new JCheckBox("Let AI agents connect");
    private final JTextField portField = new JTextField(6);
    private final JLabel statusLabel = new JLabel();
    private final JTextField commandField = new JTextField(60);
    private final JCheckBox showTokenBox = new JCheckBox("Show");
    private final JLabel testLabel = new JLabel(" ");
    private final JLabel reconnectLabel = new JLabel("<html><body style='width: 460px'><b>" + RECONNECT_NOTICE + "</b></body></html>",
        UIManager.getIcon("OptionPane.warningIcon"), SwingConstants.LEFT);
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

    /** The command as the dialog shows it while Show is off: the token replaced by {@link #MASK}. */
    public static String maskedCommand(int port) {
        return claudeCommand(port, MASK);
    }

    /** The port in {@code text}, or -1 when it is not a number from 1 to 65535. */
    public static int parsePort(String text) {
        try {
            int port = Integer.parseInt(text.trim());
            return port >= 1 && port <= 65535 ? port : -1;
        } catch (NumberFormatException | NullPointerException e) {
            return -1;
        }
    }

    /**
     * Calls initialize on the endpoint at 127.0.0.1:{@code port} with {@code token}, as an agent would, and says how it
     * went: "OK: ..." or "Error: ...". This tests TAPAAL's side only, not the agent's setup. Never contains the token. Blocks for up to a few seconds; call off the EDT.
     */
    public static String testConnection(int port, String token) {
        String url = "http://127.0.0.1:" + port + McpServer.PATH;
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\""
            + McpServer.PROTOCOL_VERSIONS.get(0) + "\",\"capabilities\":{},\"clientInfo\":{\"name\":\""
            + McpServer.CONNECTION_TEST_CLIENT + "\",\"version\":\"1\"}}}";
        try {
            HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(5))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 401) {
                return "Error: the endpoint at " + url + " refused the token (401). Turn the endpoint off and on again.";
            }
            if (response.statusCode() != 200) {
                String first = response.body().lines().findFirst().orElse("");
                return "Error: the endpoint at " + url + " answered HTTP " + response.statusCode()
                    + (first.isEmpty() ? "." : ": " + first.replace(token, MASK));
            }
            Object parsed = Json.parse(response.body());
            Object result = parsed instanceof Map ? ((Map<?, ?>) parsed).get("result") : null;
            Object info = result instanceof Map ? ((Map<?, ?>) result).get("serverInfo") : null;
            if (info instanceof Map && "tapaal".equals(((Map<?, ?>) info).get("name"))) {
                return "OK: TAPAAL " + ((Map<?, ?>) info).get("version") + " answers on " + url
                    + ". An agent set up with a different port or token must be updated.";
            }
            return "Error: something other than TAPAAL answered at " + url + ".";
        } catch (ConnectException e) {
            return "Error: nothing answers at " + url + ". Is the endpoint on?";
        } catch (HttpTimeoutException e) {
            return "Error: no answer from " + url + " within 5 seconds. TAPAAL may be busy; try again.";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "Error: the test was interrupted.";
        } catch (IOException | Json.ParseException | IllegalArgumentException e) {
            return "Error: " + e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage()) + ".";
        }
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
        JPanel portRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        JButton applyButton = new JButton("Apply");
        applyButton.setToolTipText("Save the port; a running endpoint restarts on it");
        portRow.add(portField);
        portRow.add(applyButton);
        content.add(portRow, c);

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
        c.fill = GridBagConstraints.HORIZONTAL;
        reconnectLabel.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(new Color(0xD3, 0x54, 0x00), 2), BorderFactory.createEmptyBorder(6, 6, 6, 6)));
        reconnectLabel.setVisible(false);
        content.add(reconnectLabel, c);
        c.fill = GridBagConstraints.NONE;

        c.gridy = 4;
        content.add(new JLabel("To connect Claude Code, run this command in a terminal:"), c);

        c.gridy = 5;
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
        copyButton.setToolTipText("Copy the command with the real token");
        content.add(copyButton, c);

        c.gridx = 0;
        c.gridy = 6;
        c.gridwidth = 3;
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        JButton regenerateButton = new JButton("Regenerate token…");
        regenerateButton.setToolTipText("Make a new token; agents using the old one are refused");
        JButton testButton = new JButton("Test connection");
        testButton.setToolTipText("Check that TAPAAL answers on its port with its token; it does not check the agent's setup");
        actions.add(regenerateButton);
        actions.add(testButton);
        actions.add(testLabel);
        content.add(actions, c);

        c.gridy = 7;
        content.add(new JLabel(HOW_TO), c);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton closeButton = new JButton("Close");
        buttons.add(closeButton);

        getContentPane().setLayout(new BorderLayout());
        getContentPane().add(content, BorderLayout.CENTER);
        getContentPane().add(buttons, BorderLayout.SOUTH);

        enableBox.addActionListener(e -> toggleEndpoint());
        applyButton.addActionListener(e -> applyPort());
        portField.addActionListener(e -> applyPort());
        showTokenBox.addActionListener(e -> refresh());
        copyButton.addActionListener(e -> Toolkit.getDefaultToolkit().getSystemClipboard()
            .setContents(new StringSelection(claudeCommand(currentPort(), Preferences.getInstance().getAgentToken())), null));
        regenerateButton.addActionListener(e -> regenerateToken());
        testButton.addActionListener(e -> testConnection(testButton));
        closeButton.addActionListener(e -> setVisible(false));
        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentHidden(ComponentEvent e) {
                reconnectLabel.setVisible(false);
            }
        });

        portField.setText(String.valueOf(Preferences.getInstance().getAgentPort()));
        pack();
        setLocationRelativeTo(owner);
    }

    private void toggleEndpoint() {
        Preferences prefs = Preferences.getInstance();
        McpServerController controller = McpServerController.getInstance();
        lastError = null;
        if (enableBox.isSelected()) {
            int port = parsePort(portField.getText());
            if (port < 0) {
                lastError = PORT_ERROR;
            } else {
                if (port != prefs.getAgentPort()) showReconnectNotice();
                prefs.setAgentPort(port);
                startFromPreferences();
            }
        } else {
            controller.stop();
            prefs.setAgentEndpointEnabled(false);
        }
        refresh();
    }

    /** Saves the port and restarts a running endpoint on it. */
    private void applyPort() {
        lastError = null;
        int port = parsePort(portField.getText());
        if (port < 0) {
            lastError = PORT_ERROR;
        } else {
            int old = McpServerController.getInstance().isRunning() ? McpServerController.getInstance().port()
                : Preferences.getInstance().getAgentPort();
            Preferences.getInstance().setAgentPort(port);
            if (McpServerController.getInstance().isRunning() && McpServerController.getInstance().port() != port) {
                startFromPreferences();
            }
            if (currentPort() != old) showReconnectNotice();
        }
        refresh();
    }

    private void startFromPreferences() {
        Preferences prefs = Preferences.getInstance();
        try {
            McpServerController.getInstance().startFromPreferences();
            prefs.setAgentEndpointEnabled(true);
        } catch (Exception ex) {
            lastError = ex.getMessage();
            prefs.setAgentEndpointEnabled(false);
        }
    }

    private void regenerateToken() {
        int answer = JOptionPane.showConfirmDialog(this,
            "Make a new token? Agents connected with the current one are refused until they are connected again with the new command, "
                + "and a tool call running now is cancelled.",
            "Regenerate token", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
        if (answer != JOptionPane.OK_OPTION) return;
        lastError = null;
        try {
            McpServerController.getInstance().regenerateToken();
        } catch (IOException ex) {
            lastError = ex.getMessage();
            Preferences.getInstance().setAgentEndpointEnabled(false);
        }
        testLabel.setText(" ");
        showReconnectNotice();
        refresh();
    }

    /** Shows {@link #RECONNECT_NOTICE} until the dialog is closed. */
    private void showReconnectNotice() {
        reconnectLabel.setVisible(true);
    }

    private void testConnection(JButton testButton) {
        McpServerController controller = McpServerController.getInstance();
        if (!controller.isRunning()) {
            testLabel.setText("Error: the endpoint is off; turn on \"Let AI agents connect\" first.");
            pack();
            return;
        }
        int port = controller.port();
        String token = Preferences.getInstance().getAgentToken();
        testButton.setEnabled(false);
        testLabel.setText("Testing…");
        Thread thread = new Thread(() -> {
            String outcome = testConnection(port, token);
            SwingUtilities.invokeLater(() -> {
                testButton.setEnabled(true);
                testLabel.setText(outcome);
                pack();
            });
        }, "tapaal-agent-connection-test");
        thread.setDaemon(true);
        thread.start();
    }

    private void refresh() {
        McpServerController controller = McpServerController.getInstance();
        boolean running = controller.isRunning();
        enableBox.setSelected(running);
        if (running && lastError == null) {
            portField.setText(String.valueOf(controller.port()));
        }
        if (lastError != null) {
            statusLabel.setText("Error: " + lastError + (running ? " (still running at " + controller.url() + ")" : ""));
        } else if (running) {
            statusLabel.setText("Running at " + controller.url());
        } else {
            statusLabel.setText("Stopped");
        }
        int port = currentPort();
        commandField.setText(showTokenBox.isSelected() ? claudeCommand(port, Preferences.getInstance().getAgentToken()) : maskedCommand(port));
        pack();
    }

    private int currentPort() {
        McpServerController controller = McpServerController.getInstance();
        if (controller.isRunning()) {
            return controller.port();
        }
        int port = parsePort(portField.getText());
        return port < 0 ? Preferences.getInstance().getAgentPort() : port;
    }
}
