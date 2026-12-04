package net.tapaal.mcp.ui;

import java.awt.Window;
import java.io.File;
import java.util.List;
import java.util.Locale;

import javax.swing.JOptionPane;

import net.tapaal.Preferences;
import net.tapaal.mcp.server.McpServerController;
import pipe.gui.TAPAALGUI;

/**
 * Open AI agent (Tools &gt; Open AI agent, {@link AgentTerminal#shortcut()}, and buttons in Connect an AI agent and the
 * activity log): runs the agent chosen in Connect an AI agent in a terminal ({@link AgentTerminal}) or in TAPAAL's chat
 * panel ({@link AgentChat}), as set there (Run the agent).
 */
public final class AgentLauncher {
    public static final String TITLE = "Open AI agent";

    private AgentLauncher() {}

    /**
     * Opens the agent as set. While the agent endpoint is off it says so and shows Connect an AI agent instead, as the
     * agent could not reach TAPAAL. Call on the EDT.
     *
     * @param closing the dialog to close once the agent is being opened, or null
     * @return whether it is being opened
     */
    public static boolean open(Window closing) {
        return open(closing, false);
    }

    /**
     * Open AI agent's menu item and shortcut: as {@link #open(Window)}, but when the agent runs in the chat panel and the
     * chat is open, closes it instead, so the shortcut opens and closes the chat. Call on the EDT.
     */
    public static void toggle() {
        open(null, true);
    }

    private static boolean open(Window closing, boolean toggle) {
        if (toggle && Preferences.getInstance().getAgentRunsInChat() && AgentChat.isOpen()) {
            AgentChat.closeIfOpen();
            return false;
        }
        if (!Preferences.getInstance().getAgentRunsInChat()) return AgentTerminal.open(closing);
        if (!McpServerController.getInstance().isRunning()) {
            JOptionPane.showMessageDialog(TAPAALGUI.getApp(), "The agent endpoint is off, so the agent could not reach "
                + "TAPAAL.\nTurn on \"Let AI agents connect\" in Connect an AI agent, then open the AI agent again.",
                TITLE, JOptionPane.INFORMATION_MESSAGE);
            ConnectAgentDialog.showDialog();
            return false;
        }
        if (closing != null) closing.setVisible(false);
        AgentChat.open();
        return true;
    }

    /** What Open AI agent does for {@code agent}, for its hint and tooltip. */
    public static String describe(AgentSetup agent, boolean chat) {
        if (chat) {
            return agent.runsInChat() ? "Opens TAPAAL's chat panel with " + agent
                : agent + " cannot run in TAPAAL's chat panel; set Run the agent to In a terminal";
        }
        return agent.terminalCommand() == null ? "Opens a terminal in the open net's folder (" + agent + " does not run in one)"
            : "Starts " + agent.terminalCommand() + " in a terminal in the open net's folder";
    }

    /** {@link #describe} for the saved settings. */
    public static String describe() {
        return describe(AgentSetup.chosen(), Preferences.getInstance().getAgentRunsInChat());
    }

    /**
     * How to run the ACP {@code command} as the user would type it: through the user's login shell, so that the PATH of
     * their profile is there ({@code shell -lc command}, /bin/sh without one), or cmd.exe /c on Windows.
     *
     * @param os    the os.name property
     * @param shell the SHELL environment variable, or null
     */
    static List<String> shellCommand(String os, String shell, String command) {
        if (os.toLowerCase(Locale.ROOT).contains("win")) return List.of("cmd.exe", "/c", command);
        String sh = shell == null || shell.isBlank() || !shell.startsWith("/") ? "/bin/sh" : shell;
        return List.of(sh, "-lc", command);
    }

    /** {@link #shellCommand} on this computer. */
    static List<String> shellCommand(String command) {
        String shell = System.getenv("SHELL");
        if (shell != null && !new File(shell).canExecute()) shell = null;
        return shellCommand(System.getProperty("os.name", ""), shell, command);
    }
}
