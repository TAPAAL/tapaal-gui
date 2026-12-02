package net.tapaal.mcp.ui;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;

import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.reading.GuiWorkspace;
import pipe.gui.TAPAALGUI;
import pipe.gui.petrinet.PetriNetTab;

/**
 * The status bar's Open terminal: opens the system's terminal in the open net's folder (else the home folder) and starts
 * the agent chosen in Tools &gt; Connect an AI agent there ({@link AgentSetup#terminalCommand()}), or only the terminal for
 * an agent that does not run in one. The agent must have been connected once with the dialog's setup; no token is put on
 * the command line. Nothing is written to disk.
 */
public final class AgentTerminal {
    /** Linux terminals tried in this order, each with how it runs a shell command in a folder. */
    private static final List<String> LINUX_TERMINALS = List.of("x-terminal-emulator", "gnome-terminal", "konsole", "xfce4-terminal", "xterm");

    private AgentTerminal() {}

    /** Opens the terminal for the chosen agent. Call on the EDT; the start itself runs on another thread. */
    public static void open() {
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
    }

    /** The tooltip of the button: what it starts. */
    public static String tooltip() {
        AgentSetup agent = AgentSetup.chosen();
        return agent.terminalCommand() == null
            ? "Open a terminal in the net's folder (" + agent + " does not run in a terminal)"
            : "Open a terminal in the net's folder and start " + agent + " (" + agent.terminalCommand()
                + "); connect it once with Tools > Connect an AI agent";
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
     * named {@code os} (the os.name property). After the agent ends, the terminal's shell stays open.
     *
     * @param onPath whether a program is on the PATH (to choose a Linux terminal, or Windows Terminal)
     */
    static List<String> command(String os, File folder, String agent, Predicate<String> onPath) {
        String name = os.toLowerCase(Locale.ROOT);
        String dir = folder.getAbsolutePath();
        if (name.contains("mac")) {
            String shell = "cd " + shellQuoted(dir) + (agent == null ? "" : " && " + agent);
            return List.of("osascript",
                "-e", "tell application \"Terminal\" to do script \"" + appleScriptEscaped(shell) + "\"",
                "-e", "tell application \"Terminal\" to activate");
        }
        if (name.contains("win")) {
            List<String> cmd = new ArrayList<>();
            if (onPath.test("wt.exe") || onPath.test("wt")) {
                cmd.addAll(List.of("wt.exe", "-d", dir, "cmd.exe"));
            } else {
                cmd.addAll(List.of("cmd.exe", "/c", "start", "\"TAPAAL\"", "/d", dir, "cmd.exe"));
            }
            if (agent != null) cmd.addAll(List.of("/k", agent));
            return cmd;
        }
        // Linux and other Unix systems: a shell in the folder that runs the agent, then stays.
        String script = "cd " + shellQuoted(dir) + (agent == null ? "" : " && " + agent) + "; exec \"${SHELL:-sh}\"";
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
