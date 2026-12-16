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
    void macOsRunsTheAgentInATerminalInstanceOfItsOwn() {
        File script = new File("/tmp/tapaal-agent-1.command");
        assertEquals(List.of("open", "-n", "-a", "Terminal", script.getAbsolutePath(),
                "--args", "-ApplePersistenceIgnoreState", "YES"),
            AgentTerminal.command("Mac OS X", DIR, "claude", p -> false, script));
        String text = AgentTerminal.macScript(DIR.getAbsolutePath(), "claude");
        assertTrue(text.startsWith("#!/bin/sh\n"), text);
        assertTrue(text.contains("rm -f -- \"$0\"\n"), "deletes itself: " + text);
        assertTrue(text.contains("cd " + AgentTerminal.shellQuoted(DIR.getAbsolutePath()) + " || exec"), text);
        assertTrue(text.contains("\nclaude || exec \"${SHELL:-/bin/zsh}\" -l\n"), "a shell stays when claude fails: " + text);
        assertTrue(text.contains("*/Terminal) kill"), "ends its Terminal instance after a normal end: " + text);
        assertEquals("'a'\\''b'", AgentTerminal.shellQuoted("a'b"), "a quote in the folder name stays a quote");
    }

    @Test
    void withoutATerminalAgentOnlyTheTerminalOpens() {
        String script = AgentTerminal.macScript(DIR.getAbsolutePath(), null);
        assertFalse(script.contains("kill"), script);
        assertTrue(script.endsWith("exec \"${SHELL:-/bin/zsh}\" -l\n"), script);
        String linux = AgentTerminal.command("Linux", DIR, null, p -> false, null).get(4);
        assertTrue(linux.endsWith("; exec \"${SHELL:-sh}\""), linux);
        List<String> windows = AgentTerminal.command("Windows 11", DIR, null, p -> false, null);
        assertFalse(windows.contains("/k"), windows.toString());
    }

    @Test
    void windowsPrefersWindowsTerminal() {
        // the folder is never on the command line (cmd.exe would run what follows a & in its name): the terminal opens
        // in the folder the process is started in
        assertEquals(List.of("wt.exe", "-d", ".", "cmd.exe", "/k", "codex && exit"),
            AgentTerminal.command("Windows 11", DIR, "codex", p -> p.equals("wt.exe"), null));
        assertEquals(List.of("cmd.exe", "/c", "start", "\"TAPAAL\"", "cmd.exe", "/k", "codex && exit"),
            AgentTerminal.command("Windows 10", DIR, "codex", p -> false, null));
        File evil = new File("C:\\nets\\a & calc");
        for (String part : AgentTerminal.command("Windows 11", evil, "codex", p -> p.equals("wt.exe"), null)) {
            assertFalse(part.contains("calc"), part);
        }
        for (String part : AgentTerminal.command("Windows 10", evil, "codex", p -> false, null)) {
            assertFalse(part.contains("calc"), part);
        }
    }

    @Test
    void linuxUsesTheFirstTerminalFoundAndKeepsTheShellOpen() {
        String dir = DIR.getAbsolutePath();
        // closes after gemini ends normally; keeps a shell when it cannot start or fails
        String script = "cd " + AgentTerminal.shellQuoted(dir) + " && gemini || exec \"${SHELL:-sh}\"";
        assertEquals(List.of("gnome-terminal", "--working-directory=" + dir, "--", "sh", "-c", script),
            AgentTerminal.command("Linux", DIR, "gemini", Set.of("gnome-terminal", "xterm")::contains, null));
        assertEquals(List.of("x-terminal-emulator", "-e", "sh", "-c", script),
            AgentTerminal.command("Linux", DIR, "gemini", p -> true, null));
        assertEquals(List.of("konsole", "--workdir", dir, "-e", "sh", "-c", script),
            AgentTerminal.command("Linux", DIR, "gemini", Set.of("konsole")::contains, null));
        assertEquals(List.of("xterm", "-e", "sh", "-c", script),
            AgentTerminal.command("Linux", DIR, "gemini", p -> false, null), "xterm when none is found");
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
