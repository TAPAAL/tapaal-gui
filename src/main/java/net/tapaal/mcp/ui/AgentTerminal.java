package net.tapaal.mcp.ui;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

import java.awt.Toolkit;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;

import javax.swing.JOptionPane;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;

import net.tapaal.mcp.server.McpServerController;

import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.reading.GuiWorkspace;
import pipe.gui.TAPAALGUI;
import pipe.gui.petrinet.PetriNetTab;

/**
 * Open terminal (Tools &gt; Open agent terminal, {@link #shortcut()}, and a button in Connect an AI agent): opens the system's terminal in the open net's folder (else the home folder) and starts
 * the agent chosen in Tools &gt; Connect an AI agent there ({@link AgentSetup#terminalCommand()}), or only the terminal for
 * an agent that does not run in one. The agent must have been connected once with the dialog's setup; no token is put on
 * the command line. Nothing is written to disk.
 */
public final class AgentTerminal {
    /** Linux terminals tried in this order, each with how it runs a shell command in a folder. */
    private static final List<String> LINUX_TERMINALS = List.of("x-terminal-emulator", "gnome-terminal", "konsole", "xfce4-terminal", "xterm");

    private AgentTerminal() {}

    /** The shortcut of Open agent terminal: Shift with the menu key (⌘ on macOS, Ctrl elsewhere) and T. */
    public static KeyStroke shortcut() {
        int menuKey;
        try {
            menuKey = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        } catch (UnsupportedOperationException headless) { // HeadlessException is one
            menuKey = InputEvent.CTRL_DOWN_MASK;
        }
        return KeyStroke.getKeyStroke(KeyEvent.VK_T, menuKey | InputEvent.SHIFT_DOWN_MASK);
    }

    /** The shortcut as the system's menus write it: "⇧⌘T" on macOS, "Ctrl+Shift+T" elsewhere. */
    public static String shortcutText(String os) {
        return os.toLowerCase(Locale.ROOT).contains("mac") ? "⇧⌘T" : "Ctrl+Shift+T";
    }

    /**
     * Opens the terminal for the chosen agent; while the agent endpoint is off it says so and shows Connect an AI agent
     * instead, as the agent could not connect. Call on the EDT; the start itself runs on another thread.
     *
     * @param closing the dialog to close once the terminal is being opened, or null. It is hidden, and TAPAAL's window
     *                brought to the front, before the terminal starts, so the terminal comes up right above TAPAAL's
     *                window (hiding the dialog after the terminal took the focus sent TAPAAL's window behind all others)
     * @return whether the terminal is being opened (false while the endpoint is off)
     */
    public static boolean open(java.awt.Window closing) {
        if (!McpServerController.getInstance().isRunning()) {
            JOptionPane.showMessageDialog(TAPAALGUI.getApp(), "The agent endpoint is off, so an agent started now could not "
                + "connect to TAPAAL.\nTurn on \"Let AI agents connect\" in Connect an AI agent, then open the terminal again.",
                "Open agent terminal", JOptionPane.INFORMATION_MESSAGE);
            ConnectAgentDialog.showDialog();
            return false;
        }
        if (closing != null) closing.setVisible(false);
        if (TAPAALGUI.getApp() != null) TAPAALGUI.getApp().toFront();
        AgentSetup agent = AgentSetup.chosen();
        File folder = folder();
        List<String> command = command(System.getProperty("os.name", ""), folder, agent.terminalCommand(), AgentTerminal::onPath);
        Thread starter = new Thread(() -> {
            try {
                new ProcessBuilder(command).directory(folder).start();
            } catch (IOException | RuntimeException e) {
                SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(TAPAALGUI.getApp(),
                    "TAPAAL could not open a terminal (" + e.getMessage() + ").\nOpen one yourself and run "
                        + (agent.terminalCommand() == null ? "your agent" : agent.terminalCommand()) + " in it.",
                    "Open terminal", JOptionPane.WARNING_MESSAGE));
            }
        }, "tapaal-open-terminal");
        starter.setDaemon(true);
        starter.start();
        return true;
    }

    /** The selected net's folder, or the home folder for a net that was never saved. */
    static File folder() {
        File home = new File(System.getProperty("user.home"));
        PetriNetTab tab;
        try {
            tab = new GuiWorkspace().selectedTab();
        } catch (ToolException noNetOpen) {
            return home;
        }
        File file = tab.getFile();
        File parent = file == null ? null : file.getAbsoluteFile().getParentFile();
        return parent != null && parent.isDirectory() ? parent : home;
    }

    /**
     * The command that opens a terminal in {@code folder} running {@code agent} (null: only the terminal), on the system
     * named {@code os} (the os.name property). When the agent ends normally (exit status 0) the terminal closes; when it
     * cannot start or fails, the terminal stays open with its message. Without an agent the terminal stays open.
     *
     * @param onPath whether a program is on the PATH (to choose a Linux terminal, or Windows Terminal)
     */
    static List<String> command(String os, File folder, String agent, Predicate<String> onPath) {
        String name = os.toLowerCase(Locale.ROOT);
        String dir = folder.getAbsolutePath();
        if (name.contains("mac")) {
            // exit ends the shell; Terminal.app then closes the window unless its profile keeps windows of ended shells
            String shell = "cd " + shellQuoted(dir) + (agent == null ? "" : " && " + agent + " && exit");
            // activate would bring every Terminal window forward, above TAPAAL; making Terminal frontmost through System
            // Events brings only its front window, the new one, so TAPAAL stays right under it. Without the permission
            // to control System Events, activate is the fallback.
            return List.of("osascript",
                "-e", "tell application \"Terminal\" to do script \"" + appleScriptEscaped(shell) + "\"",
                "-e", "try",
                "-e", "tell application \"System Events\" to set frontmost of process \"Terminal\" to true",
                "-e", "on error",
                "-e", "tell application \"Terminal\" to activate",
                "-e", "end try");
        }
        if (name.contains("win")) {
            List<String> cmd = new ArrayList<>();
            if (onPath.test("wt.exe") || onPath.test("wt")) {
                cmd.addAll(List.of("wt.exe", "-d", dir, "cmd.exe"));
            } else {
                cmd.addAll(List.of("cmd.exe", "/c", "start", "\"TAPAAL\"", "/d", dir, "cmd.exe"));
            }
            if (agent != null) cmd.addAll(List.of("/k", agent + " && exit"));
            return cmd;
        }
        // Linux and other Unix systems: a shell in the folder that runs the agent, then stays.
        String script = "cd " + shellQuoted(dir) + (agent == null ? "; exec \"${SHELL:-sh}\""
            : " && " + agent + " || exec \"${SHELL:-sh}\"");
        for (String terminal : LINUX_TERMINALS) {
            if (!onPath.test(terminal)) continue;
            return switch (terminal) {
                case "gnome-terminal" -> List.of(terminal, "--working-directory=" + dir, "--", "sh", "-c", script);
                case "konsole" -> List.of(terminal, "--workdir", dir, "-e", "sh", "-c", script);
                case "xfce4-terminal" -> List.of(terminal, "--working-directory=" + dir, "-x", "sh", "-c", script);
                default -> List.of(terminal, "-e", "sh", "-c", script);
            };
        }
        return List.of("xterm", "-e", "sh", "-c", script);
    }

    /** {@code s} in single quotes for sh, with its single quotes kept. */
    static String shellQuoted(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    private static String appleScriptEscaped(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static boolean onPath(String program) {
        String path = System.getenv("PATH");
        if (path == null) return false;
        for (String dir : path.split(File.pathSeparator)) {
            if (!dir.isEmpty() && new File(dir, program).canExecute()) return true;
        }
        return false;
    }
}
