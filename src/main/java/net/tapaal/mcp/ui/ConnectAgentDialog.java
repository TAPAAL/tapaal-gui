package net.tapaal.mcp.ui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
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
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JTextArea;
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
 * Tools &gt; Connect an AI agent: turns the agent endpoint on or off, sets its port, shows how to connect the chosen MCP
 * client ({@link AgentSetup}: Claude Code, Codex CLI, Gemini CLI, Cursor, VS Code or any other; token masked unless Show
 * is on; Copy copies the real one), makes a new token, and tests the connection. Run the agent: in a terminal or in
 * TAPAAL's chat panel (with the agent's ACP command and whether to refuse file changes and commands), and Open AI agent.
 * Non-modal.
 */
public final class ConnectAgentDialog extends JDialog {
    public static final String MASK = AgentSetup.MASK;
    public static final String PORT_ERROR = "The port must be a number from 1 to 65535.";
    private static final Color RUNNING_COLOR = new Color(0x1B, 0x7A, 0x2E);
    private static final Color ERROR_COLOR = new Color(0xC6, 0x28, 0x28);
    /** Width, in pixels, that the wrapped texts of the dialog are laid out to. */
    private static final int TEXT_WIDTH = 520;
    private static final String HOW_TO = "<html><body style='width: " + TEXT_WIDTH + "px'>"
        + "Any agent that speaks MCP can connect; choose Other MCP client for one not listed. "
        + "The endpoint only accepts connections from this computer.</body></html>";
    /** Shown once the port or the token changed: TAPAAL cannot change what an agent was set up with. */
    public static final String RECONNECT_NOTICE = "Agents set up for the old port or token can no longer connect. "
        + "Update them with the setup below and reconnect (in Claude Code: run claude mcp remove --scope user tapaal, then the command "
        + "below, then /mcp).";
    private static ConnectAgentDialog instance;
    /** The client chosen last (saved, so Open terminal starts it too). */
    private static AgentSetup chosen = AgentSetup.chosen();

    private final JCheckBox enableBox = new JCheckBox("Let AI agents connect");
    private final JTextField portField = new JTextField(6);
    private final JLabel statusLabel = new JLabel();
    private final JComboBox<AgentSetup> agentBox = new JComboBox<>(AgentSetup.values());
    private final JLabel instructionsLabel = new JLabel();
    /** What Open AI agent does, and its shortcut. */
    private final JLabel terminalHint = new JLabel();
    private final JRadioButton terminalMode = new JRadioButton("In a terminal");
    private final JRadioButton chatMode = new JRadioButton("In TAPAAL's chat panel");
    /** The chat panel's settings, shown while Run the agent is In TAPAAL's chat panel. */
    private final JPanel chatSettings = new JPanel(new GridBagLayout());
    private final JTextField acpField = new JTextField(34);
    private final JLabel acpHint = new JLabel();
    private final JCheckBox refuseBox = new JCheckBox("Refuse the agent's requests to change files or run commands");
    private final JTextArea commandField = new JTextArea(2, 60);
    private final JCheckBox showTokenBox = new JCheckBox("Show token");
    private final JLabel testLabel = new JLabel(" ");
    private final JLabel reconnectLabel = new JLabel("<html><body style='width: " + (TEXT_WIDTH - 60) + "px'><b>" + RECONNECT_NOTICE + "</b></body></html>",
        UIManager.getIcon("OptionPane.warningIcon"), SwingConstants.LEFT);
    private String lastError;

    /** Shows the dialog, creating it on first use. Call on the EDT. */
    public static void showDialog() {
        if (instance == null) {
            instance = new ConnectAgentDialog(TAPAALGUI.getApp());
        }
        if (!instance.isVisible()) instance.showTokenBox.setSelected(false);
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
        return AgentSetup.CLAUDE_CODE.snippet(port, token);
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
        super(owner, "Connect an AI agent", false);
        setDefaultCloseOperation(HIDE_ON_CLOSE);

        // Endpoint: on/off, port and status, with the labels in one narrow column and the values next to them.
        JPanel endpoint = section("Endpoint");
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(3, 4, 3, 4);
        c.anchor = GridBagConstraints.WEST;
        c.gridx = 0;
        c.gridy = 0;
        c.gridwidth = 2;
        endpoint.add(enableBox, c);

        c.gridy = 1;
        c.gridwidth = 1;
        endpoint.add(new JLabel("Port:"), c);
        c.gridx = 1;
        c.weightx = 1;
        JPanel portRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        JButton applyButton = new JButton("Apply");
        applyButton.setToolTipText("Save the port; a running endpoint restarts on it");
        portRow.add(portField);
        portRow.add(applyButton);
        endpoint.add(portRow, c);

        c.gridx = 0;
        c.gridy = 2;
        c.weightx = 0;
        endpoint.add(new JLabel("Status:"), c);
        c.gridx = 1;
        c.weightx = 1;
        endpoint.add(statusLabel, c);

        // The agent: which client, what to do, its whole command or configuration (wrapped), and the token actions.
        JPanel claude = section("Connect your agent");
        c = new GridBagConstraints();
        c.insets = new Insets(3, 4, 3, 4);
        c.anchor = GridBagConstraints.WEST;
        c.gridx = 0;
        c.gridy = 0;
        c.weightx = 1;
        JPanel agentRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        agentRow.add(new JLabel("Agent:"));
        agentBox.setSelectedItem(chosen);
        agentRow.add(agentBox);
        claude.add(agentRow, c);

        c.gridy = 1;
        claude.add(instructionsLabel, c);

        c.gridy = 2;
        c.fill = GridBagConstraints.HORIZONTAL;
        commandField.setEditable(false);
        commandField.setLineWrap(true);
        commandField.setFont(new Font(Font.MONOSPACED, Font.PLAIN, UIManager.getFont("Label.font").getSize()));
        commandField.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(Color.GRAY), BorderFactory.createEmptyBorder(4, 6, 4, 6)));
        claude.add(commandField, c);

        c.gridy = 3;
        c.fill = GridBagConstraints.NONE;
        JPanel commandActions = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        JButton copyButton = new JButton("Copy");
        copyButton.setToolTipText("Copy it with the real token");
        JButton regenerateButton = new JButton("Regenerate token…");
        regenerateButton.setToolTipText("Make a new token; agents using the old one are refused");
        JButton testButton = new JButton("Test connection");
        testButton.setToolTipText("Check that TAPAAL answers on its port with its token; it does not check the agent's setup");
        commandActions.add(copyButton);
        commandActions.add(showTokenBox);
        commandActions.add(regenerateButton);
        commandActions.add(testButton);
        claude.add(commandActions, c);

        c.gridy = 4;
        c.fill = GridBagConstraints.HORIZONTAL;
        claude.add(testLabel, c);

        c.gridy = 5;
        c.fill = GridBagConstraints.NONE;
        c.insets = new Insets(8, 4, 3, 4);
        JPanel modeRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        modeRow.add(new JLabel("Run the agent:"));
        ButtonGroup modes = new ButtonGroup();
        modes.add(terminalMode);
        modes.add(chatMode);
        terminalMode.setToolTipText("Open AI agent opens a terminal and starts the agent there");
        chatMode.setToolTipText("Open AI agent opens a chat window in TAPAAL and runs the agent there (Agent Client Protocol)");
        modeRow.add(terminalMode);
        modeRow.add(chatMode);
        claude.add(modeRow, c);

        c.gridy = 6;
        c.insets = new Insets(0, 4, 3, 4);
        c.fill = GridBagConstraints.HORIZONTAL;
        GridBagConstraints cc = new GridBagConstraints();
        cc.insets = new Insets(2, 22, 2, 4);
        cc.anchor = GridBagConstraints.WEST;
        cc.weightx = 1;
        cc.gridy = 0;
        JPanel acpRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        acpRow.add(new JLabel("ACP command:"));
        acpField.setFont(new Font(Font.MONOSPACED, Font.PLAIN, UIManager.getFont("Label.font").getSize()));
        acpField.setToolTipText("The command that starts the agent as an Agent Client Protocol agent, run through your login shell");
        acpRow.add(acpField);
        JButton defaultButton = new JButton("Default");
        defaultButton.setToolTipText("Use the agent's default ACP command");
        acpRow.add(defaultButton);
        chatSettings.add(acpRow, cc);
        cc.gridy = 1;
        chatSettings.add(acpHint, cc);
        cc.gridy = 2;
        refuseBox.setToolTipText("<html>When the agent asks to edit, delete or move a file or to run a command, TAPAAL answers no "
            + "at once.<br>TAPAAL's own tools (undoable edits of the open net) are not affected.<br>Only what the agent asks about "
            + "is covered: an agent whose own settings skip asking<br>(e.g. a bypass or accept-edits mode, or an allowlist) "
            + "acts without asking, and TAPAAL cannot refuse that.</html>");
        chatSettings.add(refuseBox, cc);
        claude.add(chatSettings, c);

        c.gridy = 7;
        c.fill = GridBagConstraints.NONE;
        c.insets = new Insets(6, 4, 3, 4);
        JPanel terminalRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        JButton terminalButton = new JButton(AgentLauncher.TITLE);
        terminalButton.addActionListener(e -> {
            saveAcpCommand();
            AgentLauncher.open(this); // the setup is done; the agent runs in the terminal or the chat panel
        });
        terminalRow.add(terminalButton);
        terminalRow.add(terminalHint);
        claude.add(terminalRow, c);

        reconnectLabel.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(new Color(0xD3, 0x54, 0x00), 2), BorderFactory.createEmptyBorder(6, 6, 6, 6)));
        reconnectLabel.setVisible(false);

        JPanel content = new JPanel(new GridBagLayout());
        content.setBorder(BorderFactory.createEmptyBorder(10, 12, 4, 12));
        c = new GridBagConstraints();
        c.gridx = 0;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.anchor = GridBagConstraints.NORTHWEST;
        c.insets = new Insets(0, 0, 8, 0);
        c.gridy = 0;
        content.add(endpoint, c);
        c.gridy = 1;
        content.add(reconnectLabel, c);
        c.gridy = 2;
        content.add(claude, c);
        c.gridy = 3;
        c.insets = new Insets(2, 4, 0, 4);
        content.add(new JLabel(HOW_TO), c);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 12, 8));
        JButton closeButton = new JButton("Close");
        buttons.add(closeButton);
        getRootPane().setDefaultButton(closeButton);

        getContentPane().setLayout(new BorderLayout());
        getContentPane().add(content, BorderLayout.CENTER);
        getContentPane().add(buttons, BorderLayout.SOUTH);

        enableBox.addActionListener(e -> toggleEndpoint());
        applyButton.addActionListener(e -> applyPort());
        portField.addActionListener(e -> applyPort());
        showTokenBox.addActionListener(e -> refresh());
        agentBox.addActionListener(e -> {
            chosen = (AgentSetup) agentBox.getSelectedItem();
            Preferences.getInstance().setAgentClient(chosen.name());
            refresh();
            AgentChat.settingsChanged();
        });
        terminalMode.addActionListener(e -> setRunsInChat(false));
        chatMode.addActionListener(e -> setRunsInChat(true));
        acpField.addActionListener(e -> saveAcpCommand());
        acpField.addFocusListener(new FocusAdapter() {
            @Override
            public void focusLost(FocusEvent e) {
                saveAcpCommand();
            }
        });
        defaultButton.addActionListener(e -> {
            Preferences.getInstance().setAgentAcpCommand(chosen.name(), "");
            refresh();
            AgentChat.settingsChanged();
        });
        refuseBox.addActionListener(e -> {
            Preferences.getInstance().setAgentRefusesChanges(refuseBox.isSelected());
            AgentChat.settingsChanged();
        });
        copyButton.addActionListener(e -> Toolkit.getDefaultToolkit().getSystemClipboard()
            .setContents(new StringSelection(chosen.snippet(currentPort(), Preferences.getInstance().getAgentToken())), null));
        regenerateButton.addActionListener(e -> regenerateToken());
        testButton.addActionListener(e -> testConnection(testButton));
        closeButton.addActionListener(e -> setVisible(false));
        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentHidden(ComponentEvent e) {
                reconnectLabel.setVisible(false);
                // the token is shown only until the dialog closes
                showTokenBox.setSelected(false);
            }
        });

        portField.setText(String.valueOf(Preferences.getInstance().getAgentPort()));
        pack();
        setLocationRelativeTo(owner);
    }

    private void setRunsInChat(boolean chat) {
        Preferences.getInstance().setAgentRunsInChat(chat);
        refresh();
    }

    /** Saves the ACP command field for the chosen agent; the default (or nothing) is saved as "use the default". */
    private void saveAcpCommand() {
        if (!chosen.runsInChat()) return;
        String typed = acpField.getText().strip();
        String saved = Preferences.getInstance().getAgentAcpCommand(chosen.name());
        String def = chosen.defaultAcpCommand();
        String value = typed.equals(def) ? "" : typed;
        if (value.equals(saved)) return;
        Preferences.getInstance().setAgentAcpCommand(chosen.name(), value);
        AgentChat.settingsChanged();
    }

    /** {@code text} as HTML wrapped to the dialog's text width, so a long message does not widen the dialog. */
    private static String wrapped(String text) {
        String html = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        return "<html><body style='width: " + (TEXT_WIDTH - 60) + "px'>" + html + "</body></html>";
    }

    /** A titled group of the dialog, laid out with a GridBagLayout. */
    private static JPanel section(String title) {
        JPanel panel = new JPanel(new GridBagLayout());
        panel.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createTitledBorder(title), BorderFactory.createEmptyBorder(2, 4, 4, 4)));
        return panel;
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
        AgentChat.settingsChanged();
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
        AgentChat.settingsChanged();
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
        AgentChat.settingsChanged();
    }

    /** Shows {@link #RECONNECT_NOTICE} until the dialog is closed. */
    private void showReconnectNotice() {
        reconnectLabel.setVisible(true);
    }

    private void testConnection(JButton testButton) {
        McpServerController controller = McpServerController.getInstance();
        if (!controller.isRunning()) {
            testLabel.setText(wrapped("Error: the endpoint is off; turn on \"Let AI agents connect\" first."));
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
                testLabel.setText(wrapped(outcome));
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
            statusLabel.setText(wrapped("Error: " + lastError + (running ? " (still running at " + controller.url() + ")" : "")));
            statusLabel.setForeground(ERROR_COLOR);
        } else if (running) {
            statusLabel.setText("Running at " + controller.url());
            statusLabel.setForeground(RUNNING_COLOR);
        } else {
            statusLabel.setText("Stopped");
            statusLabel.setForeground(UIManager.getColor("Label.foreground"));
        }
        int port = currentPort();
        String snippet = showTokenBox.isSelected() ? chosen.snippet(port, Preferences.getInstance().getAgentToken()) : chosen.masked(port);
        instructionsLabel.setText(wrapped(chosen.instructions()));
        String shortcut = AgentTerminal.shortcutText(System.getProperty("os.name", ""));
        boolean chat = Preferences.getInstance().getAgentRunsInChat();
        terminalMode.setSelected(!chat);
        chatMode.setSelected(chat);
        chatSettings.setVisible(chat);
        if (!acpField.isFocusOwner()) acpField.setText(chosen.acpCommand());
        acpField.setEnabled(chosen.runsInChat());
        String def = chosen.defaultAcpCommand();
        acpHint.setText(wrapped(!chosen.runsInChat()
            ? chosen + " is not an Agent Client Protocol agent, so it cannot run in the chat panel; it works In a terminal."
            : def == null ? "Type the command that starts your agent as an Agent Client Protocol agent."
            : "Run through your login shell, in your home folder while file changes and commands are refused (else in the "
                + "open net's folder); the agent gets TAPAAL's endpoint from the chat panel. "
                + "Default: " + def));
        refuseBox.setSelected(Preferences.getInstance().getAgentRefusesChanges());
        String what = AgentLauncher.describe(chosen, chat);
        if (!chat && chosen.terminalCommand() != null) what += ", once it is connected as above";
        terminalHint.setText(wrapped(what + ". Also Tools > " + AgentLauncher.TITLE + ", " + shortcut + "."));
        commandField.setText(snippet);
        commandField.setRows(Math.max(2, (int) snippet.lines().count()));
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
