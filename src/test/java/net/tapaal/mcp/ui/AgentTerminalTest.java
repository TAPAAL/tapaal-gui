package net.tapaal.mcp.ui;

import java.io.File;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The commands Open terminal runs, per system; nothing is started. */
class AgentTerminalTest {
    private static final File DIR = new File("/Users/me/My nets/it's here").getAbsoluteFile();

    @Test
    void macOsRunsTheAgentInTerminalAppInTheNetsFolder() {
        List<String> cmd = AgentTerminal.command("Mac OS X", DIR, "claude", p -> false);
        String dir = DIR.getAbsolutePath();
        String shell = "cd " + AgentTerminal.shellQuoted(dir) + " && claude";
        assertEquals(List.of("osascript", "-e", "tell application \"Terminal\" to do script \""
            + shell.replace("\\", "\\\\").replace("\"", "\\\"") + "\"", "-e", "tell application \"Terminal\" to activate"), cmd);
        assertEquals("'a'\\''b'", AgentTerminal.shellQuoted("a'b"), "a quote in the folder name stays a quote");
    }

    @Test
    void withoutATerminalAgentOnlyTheTerminalOpens() {
        String script = AgentTerminal.command("Mac OS X", DIR, null, p -> false).get(2);
        assertFalse(script.contains("&&"), script);
        List<String> windows = AgentTerminal.command("Windows 11", DIR, null, p -> false);
        assertFalse(windows.contains("/k"), windows.toString());
    }

    @Test
    void windowsPrefersWindowsTerminal() {
        String dir = DIR.getAbsolutePath();
        assertEquals(List.of("wt.exe", "-d", dir, "cmd.exe", "/k", "codex"),
            AgentTerminal.command("Windows 11", DIR, "codex", p -> p.equals("wt.exe")));
        assertEquals(List.of("cmd.exe", "/c", "start", "\"TAPAAL\"", "/d", dir, "cmd.exe", "/k", "codex"),
            AgentTerminal.command("Windows 10", DIR, "codex", p -> false));
    }

    @Test
    void linuxUsesTheFirstTerminalFoundAndKeepsTheShellOpen() {
        String dir = DIR.getAbsolutePath();
        String script = "cd " + AgentTerminal.shellQuoted(dir) + " && gemini; exec \"${SHELL:-sh}\"";
        assertEquals(List.of("gnome-terminal", "--working-directory=" + dir, "--", "sh", "-c", script),
            AgentTerminal.command("Linux", DIR, "gemini", Set.of("gnome-terminal", "xterm")::contains));
        assertEquals(List.of("x-terminal-emulator", "-e", "sh", "-c", script),
            AgentTerminal.command("Linux", DIR, "gemini", p -> true));
        assertEquals(List.of("konsole", "--workdir", dir, "-e", "sh", "-c", script),
            AgentTerminal.command("Linux", DIR, "gemini", Set.of("konsole")::contains));
        assertEquals(List.of("xterm", "-e", "sh", "-c", script),
            AgentTerminal.command("Linux", DIR, "gemini", p -> false), "xterm when none is found");
    }

    @Test
    void terminalAgentsAndWhenTheButtonShows() {
        assertEquals("claude", AgentSetup.CLAUDE_CODE.terminalCommand());
        assertEquals("codex", AgentSetup.CODEX.terminalCommand());
        assertEquals("gemini", AgentSetup.GEMINI_CLI.terminalCommand());
        assertNull(AgentSetup.CURSOR.terminalCommand());
        assertNull(AgentSetup.VS_CODE.terminalCommand());
        assertNull(AgentSetup.OTHER.terminalCommand());

        assertTrue(AgentActivityIndicator.showTerminal(true, false, false), "idle or connected");
        assertFalse(AgentActivityIndicator.showTerminal(true, false, true), "working");
        assertFalse(AgentActivityIndicator.showTerminal(true, true, false), "stopped by the user");
        assertFalse(AgentActivityIndicator.showTerminal(false, false, false), "endpoint off");
    }

    @Test
    void withNoNetOpenTheTerminalOpensInTheHomeFolder() {
        assertEquals(new File(System.getProperty("user.home")), AgentTerminal.folder());
    }
}
