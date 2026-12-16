package net.tapaal.mcp.ui;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import net.tapaal.Preferences;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Open AI agent's choice of terminal or chat panel, the ACP commands and their settings; nothing is started. */
class AgentLauncherTest {
    @Test
    void theAcpCommandRunsThroughTheLoginShellOrCmd() {
        assertEquals(List.of("/bin/zsh", "-lc", "npx -y @agentclientprotocol/claude-agent-acp"),
            AgentLauncher.shellCommand("Mac OS X", "/bin/zsh", "npx -y @agentclientprotocol/claude-agent-acp"));
        assertEquals(List.of("/usr/bin/fish", "-lc", "gemini --acp"), AgentLauncher.shellCommand("Linux", "/usr/bin/fish", "gemini --acp"));
        assertEquals(List.of("/bin/sh", "-lc", "gemini --acp"), AgentLauncher.shellCommand("Linux", null, "gemini --acp"));
        assertEquals(List.of("/bin/sh", "-lc", "gemini --acp"), AgentLauncher.shellCommand("Linux", "", "gemini --acp"));
        assertEquals(List.of("/bin/sh", "-lc", "x"), AgentLauncher.shellCommand("Linux", "zsh", "x"), "only an absolute shell");
        assertEquals(List.of("cmd.exe", "/c", "codex-acp"), AgentLauncher.shellCommand("Windows 11", "/bin/bash", "codex-acp"));
    }

    @Test
    void defaultAcpCommandsPreferTheInstalledAdapter() {
        Set<String> installed = Set.of("claude-agent-acp", "codex-acp");
        assertEquals("claude-agent-acp", AgentSetup.CLAUDE_CODE.defaultAcpCommand(installed::contains));
        assertEquals("npx -y @agentclientprotocol/claude-agent-acp@0.114.0", AgentSetup.CLAUDE_CODE.defaultAcpCommand(p -> false));
        assertEquals("codex-acp", AgentSetup.CODEX.defaultAcpCommand(installed::contains));
        assertEquals("npx -y @agentclientprotocol/codex-acp@2.13.0", AgentSetup.CODEX.defaultAcpCommand(p -> false));
        assertEquals("gemini --acp", AgentSetup.GEMINI_CLI.defaultAcpCommand(p -> false));
        assertNull(AgentSetup.CURSOR.defaultAcpCommand(p -> true));
        assertNull(AgentSetup.VS_CODE.defaultAcpCommand(p -> true));
        assertNull(AgentSetup.OTHER.defaultAcpCommand(p -> true));
        assertFalse(AgentSetup.CURSOR.runsInChat());
        assertFalse(AgentSetup.VS_CODE.runsInChat());
        assertTrue(AgentSetup.OTHER.runsInChat(), "with a command the user types");
        for (AgentSetup agent : AgentSetup.values()) {
            String command = agent.defaultAcpCommand(p -> false);
            if (command != null) assertFalse(command.contains("Bearer") || command.contains("token"), "no token on a command line");
        }
    }

    @Test
    void whatOpenAiAgentDoesIsSaid() {
        assertEquals("Starts claude in a terminal in the open net's folder", AgentLauncher.describe(AgentSetup.CLAUDE_CODE, false));
        assertEquals("Opens a terminal in the open net's folder (Cursor does not run in one)", AgentLauncher.describe(AgentSetup.CURSOR, false));
        assertEquals("Opens TAPAAL's chat panel with Codex CLI", AgentLauncher.describe(AgentSetup.CODEX, true));
        assertTrue(AgentLauncher.describe(AgentSetup.VS_CODE, true).contains("cannot run in TAPAAL's chat panel"));
    }

    @Test
    void runModeAcpCommandsAndTheRefusalAreSaved() {
        Preferences prefs = Preferences.getInstance();
        boolean chat = prefs.getAgentRunsInChat();
        boolean refuse = prefs.getAgentRefusesChanges();
        String codex = prefs.getAgentAcpCommand("CODEX");
        String gemini = prefs.getAgentAcpCommand("GEMINI_CLI");
        try {
            prefs.setAgentRunsInChat(true);
            assertTrue(prefs.getAgentRunsInChat());
            prefs.setAgentRunsInChat(false);
            assertFalse(prefs.getAgentRunsInChat());

            prefs.setAgentAcpCommand("CODEX", "  /opt/codex-acp --flag  ");
            prefs.setAgentAcpCommand("GEMINI_CLI", "");
            assertEquals("/opt/codex-acp --flag", prefs.getAgentAcpCommand("CODEX"));
            assertEquals("/opt/codex-acp --flag", AgentSetup.CODEX.acpCommand(), "the user's command, per agent");
            assertEquals("", prefs.getAgentAcpCommand("GEMINI_CLI"));
            assertEquals("gemini --acp", AgentSetup.GEMINI_CLI.acpCommand(), "else the default");
            prefs.setAgentAcpCommand("CODEX", null);
            assertEquals("", prefs.getAgentAcpCommand("CODEX"), "back to the default");
            assertEquals("", AgentSetup.CURSOR.acpCommand());

            prefs.setAgentRefusesChanges(false);
            assertFalse(prefs.getAgentRefusesChanges());
            prefs.setAgentRefusesChanges(true);
            assertTrue(prefs.getAgentRefusesChanges());
        } finally {
            prefs.setAgentRunsInChat(chat);
            prefs.setAgentRefusesChanges(refuse);
            prefs.setAgentAcpCommand("CODEX", codex);
            prefs.setAgentAcpCommand("GEMINI_CLI", gemini);
        }
    }
}
