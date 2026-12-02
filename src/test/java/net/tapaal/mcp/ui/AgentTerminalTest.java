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
        String shell = "cd " + AgentTerminal.shellQuoted(dir) + " && claude && exit";
        assertEquals(List.of("osascript", "-e", "tell application \"Terminal\" to do script \""
            + shell.replace("\\", "\\\\").replace("\"", "\\\"") + "\"",
            "-e", "try",
            "-e", "tell application \"System Events\" to set frontmost of process \"Terminal\" to true",
            "-e", "on error",
            "-e", "tell application \"Terminal\" to activate",
            "-e", "end try"), cmd);
        assertEquals("'a'\\''b'", AgentTerminal.shellQuoted("a'b"), "a quote in the folder name stays a quote");
    }

    @Test
    void withoutATerminalAgentOnlyTheTerminalOpens() {
        String script = AgentTerminal.command("Mac OS X", DIR, null, p -> false).get(2);
        assertFalse(script.contains("&&") || script.contains("exit"), script);
        String linux = AgentTerminal.command("Linux", DIR, null, p -> false).get(4);
        assertTrue(linux.endsWith("; exec \"${SHELL:-sh}\""), linux);
        List<String> windows = AgentTerminal.command("Windows 11", DIR, null, p -> false);
        assertFalse(windows.contains("/k"), windows.toString());
    }

    @Test
    void windowsPrefersWindowsTerminal() {
        String dir = DIR.getAbsolutePath();
        assertEquals(List.of("wt.exe", "-d", dir, "cmd.exe", "/k", "codex && exit"),
            AgentTerminal.command("Windows 11", DIR, "codex", p -> p.equals("wt.exe")));
        assertEquals(List.of("cmd.exe", "/c", "start", "\"TAPAAL\"", "/d", dir, "cmd.exe", "/k", "codex && exit"),
            AgentTerminal.command("Windows 10", DIR, "codex", p -> false));
    }

    @Test
    void linuxUsesTheFirstTerminalFoundAndKeepsTheShellOpen() {
        String dir = DIR.getAbsolutePath();
        // closes after gemini ends normally; keeps a shell when it cannot start or fails
        String script = "cd " + AgentTerminal.shellQuoted(dir) + " && gemini || exec \"${SHELL:-sh}\"";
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
    void terminalAgentsAndTheShortcut() {
        assertEquals("claude", AgentSetup.CLAUDE_CODE.terminalCommand());
        assertEquals("codex", AgentSetup.CODEX.terminalCommand());
        assertEquals("gemini", AgentSetup.GEMINI_CLI.terminalCommand());
        assertNull(AgentSetup.CURSOR.terminalCommand());
        assertNull(AgentSetup.VS_CODE.terminalCommand());
        assertNull(AgentSetup.OTHER.terminalCommand());

        javax.swing.KeyStroke shortcut = AgentTerminal.shortcut();
        assertEquals(java.awt.event.KeyEvent.VK_T, shortcut.getKeyCode());
        assertTrue((shortcut.getModifiers() & java.awt.event.InputEvent.SHIFT_DOWN_MASK) != 0, shortcut.toString());
        assertEquals("⇧⌘T", AgentTerminal.shortcutText("Mac OS X"));
        assertEquals("Ctrl+Shift+T", AgentTerminal.shortcutText("Windows 11"));
        assertEquals("Ctrl+Shift+T", AgentTerminal.shortcutText("Linux"));
    }

    @Test
    void withNoNetOpenTheTerminalOpensInTheHomeFolder() {
        assertEquals(new File(System.getProperty("user.home")), AgentTerminal.folder());
    }
}
