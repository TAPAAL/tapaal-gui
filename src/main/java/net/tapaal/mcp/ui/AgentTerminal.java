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
 * Open AI agent in a terminal (Tools &gt; Open AI agent, {@link #shortcut()}, with Run the agent: In a terminal): opens the system's terminal in the open net's folder (else the home folder) and starts
 * the agent chosen in Tools &gt; Connect an AI agent there ({@link AgentSetup#terminalCommand()}), or only the terminal for
 * an agent that does not run in one. The agent must have been connected once with the dialog's setup; no token is put on
 * the command line. On macOS a short launch script is written to the temporary folder; it deletes itself when it runs.
 */
public final class AgentTerminal {
    /** Linux terminals tried in this order, each with how it runs a shell command in a folder. */
    private static final List<String> LINUX_TERMINALS = List.of("x-terminal-emulator", "gnome-terminal", "konsole", "xfce4-terminal", "xterm");

    private AgentTerminal() {}

    /** The shortcut of Open AI agent: Shift with the menu key (⌘ on macOS, Ctrl elsewhere) and T. */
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
                AgentLauncher.TITLE, JOptionPane.INFORMATION_MESSAGE);
            ConnectAgentDialog.showDialog();
            return false;
        }
        if (closing != null) closing.setVisible(false);
        if (TAPAALGUI.getApp() != null) TAPAALGUI.getApp().toFront();
        AgentSetup agent = AgentSetup.chosen();
        File folder = folder();
        String os = System.getProperty("os.name", "");
        Thread starter = new Thread(() -> {
            try {
                File script = os.toLowerCase(Locale.ROOT).contains("mac") ? writeMacScript(folder, agent.terminalCommand()) : null;
                new ProcessBuilder(command(os, folder, agent.terminalCommand(), AgentTerminal::onPath, script)).directory(folder).start();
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
     * The command that opens a terminal in {@code folder} (on Windows: the folder it is started in) running {@code agent} (null: only the terminal), on the system
     * named {@code os} (the os.name property). When the agent ends normally (exit status 0) the terminal closes; when it
     * cannot start or fails, the terminal stays open with its message. Without an agent the terminal stays open.
     *
     * @param onPath    whether a program is on the PATH (to choose a Linux terminal, or Windows Terminal)
     * @param macScript on macOS, the file with {@link #macScript}'s text, which the new Terminal instance runs
     */
    static List<String> command(String os, File folder, String agent, Predicate<String> onPath, File macScript) {
        String name = os.toLowerCase(Locale.ROOT);
        String dir = folder.getAbsolutePath();
        if (name.contains("mac")) {
            // A Terminal instance of its own (open -n), so that only its window comes forward and TAPAAL stays right
            // under it; activating the usual instance brings all its windows forward, above TAPAAL. The instance
            // ignores the saved window state, which it would otherwise share with the usual instance and so reopen
            // copies of the usual instance's windows above TAPAAL.
            return List.of("open", "-n", "-a", "Terminal", macScript.getAbsolutePath(),
                "--args", "-ApplePersistenceIgnoreState", "YES");
        }
        if (name.contains("win")) {
            // The folder is not on the command line, where cmd.exe would run what follows a & or ; in its name: the
            // process starts in it (ProcessBuilder.directory), and the terminal opens where it was started.
            List<String> cmd = new ArrayList<>();
            if (onPath.test("wt.exe") || onPath.test("wt")) {
                cmd.addAll(List.of("wt.exe", "-d", ".", "cmd.exe"));
            } else {
                cmd.addAll(List.of("cmd.exe", "/c", "start", "\"TAPAAL\"", "cmd.exe"));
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

    /**
     * The script a macOS Terminal instance of its own runs: it deletes itself, goes to {@code dir} and starts
     * {@code agent}. When the agent ends normally it ends that Terminal instance too (closing its window and its Dock
     * icon); when the agent cannot start or fails, a shell stays with the message. Without an agent, a shell.
     */
    static String macScript(String dir, String agent) {
        String shell = "exec \"${SHELL:-/bin/zsh}\" -l";
        StringBuilder s = new StringBuilder("#!/bin/sh\n")
            .append("# Started by TAPAAL's Open terminal with AI agent; this file deletes itself.\n")
            .append("rm -f -- \"$0\"\n")
            .append("cd ").append(shellQuoted(dir)).append(" || ").append(shell).append('\n');
        if (agent == null) return s.append(shell).append('\n').toString();
        return s.append(agent).append(" || ").append(shell).append('\n')
            .append("# The agent ended normally: end the Terminal instance started for it.\n")
            .append("p=$$\n")
            .append("while [ \"${p:-1}\" -gt 1 ]; do\n")
            .append("  case \"$(ps -o comm= -p \"$p\")\" in */Terminal) kill \"$p\"; exit 0;; esac\n")
            .append("  p=$(ps -o ppid= -p \"$p\" | tr -d ' ')\n")
            .append("done\n")
            .toString();
    }

    /** Writes {@link #macScript} to an executable temporary .command file (it deletes itself when it runs). */
    private static File writeMacScript(File folder, String agent) throws IOException {
        java.nio.file.Path file = java.nio.file.Files.createTempFile("tapaal-agent-", ".command");
        java.nio.file.Files.writeString(file, macScript(folder.getAbsolutePath(), agent));
        File script = file.toFile();
        script.deleteOnExit();
        if (!script.setExecutable(true, true)) throw new IOException("could not make " + script + " executable");
        return script;
    }

    /** {@code s} in single quotes for sh, with its single quotes kept. */
    static String shellQuoted(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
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
