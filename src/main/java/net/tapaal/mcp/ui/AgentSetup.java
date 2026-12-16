package net.tapaal.mcp.ui;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * How to connect each kind of MCP client to TAPAAL's agent endpoint, as shown in the Connect an AI agent dialog: what to
 * do and the command or configuration snippet, for the endpoint's port and token. The endpoint is any MCP client's: an
 * HTTP (streamable) MCP server at http://127.0.0.1:port/mcp with the header Authorization: Bearer token.
 */
public enum AgentSetup {
    CLAUDE_CODE("Claude Code", "claude",
        "Run this command once in a terminal; it connects Claude Code in every folder (--scope user). Then start claude and "
            + "ask it about the open net:") {
        @Override
        public String snippet(int port, String token) {
            return "claude mcp add --scope user --transport http tapaal " + url(port) + " --header \"Authorization: Bearer " + token + "\"";
        }
    },
    CODEX("Codex CLI", "codex",
        "Add this server to ~/.codex/config.toml, replacing any [mcp_servers.tapaal] entry there (or first run: codex mcp "
            + "remove tapaal), then start codex; /mcp shows whether it connected:") {
        @Override
        public String snippet(int port, String token) {
            // The token is in the header itself, not in an environment variable (--bearer-token-env-var), which the
            // shell TAPAAL opens a terminal in and the agent in TAPAAL's chat panel would not have.
            return "[mcp_servers.tapaal]\n"
                + "url = \"" + url(port) + "\"\n"
                + "http_headers = { Authorization = \"Bearer " + token + "\" }";
        }
    },
    GEMINI_CLI("Gemini CLI", "gemini",
        "Add this server to mcpServers in ~/.gemini/settings.json (or .gemini/settings.json in a project), then start "
            + "gemini; /mcp shows whether it connected:") {
        @Override
        public String snippet(int port, String token) {
            return "{\n"
                + "  \"mcpServers\": {\n"
                + "    \"tapaal\": {\n"
                + "      \"httpUrl\": \"" + url(port) + "\",\n"
                + "      \"headers\": { \"Authorization\": \"Bearer " + token + "\" }\n"
                + "    }\n"
                + "  }\n"
                + "}";
        }
    },
    CURSOR("Cursor", null,
        "Add this server to mcpServers in ~/.cursor/mcp.json (or .cursor/mcp.json in a project), then restart Cursor:") {
        @Override
        public String snippet(int port, String token) {
            return "{\n"
                + "  \"mcpServers\": {\n"
                + "    \"tapaal\": {\n"
                + "      \"url\": \"" + url(port) + "\",\n"
                + "      \"headers\": { \"Authorization\": \"Bearer " + token + "\" }\n"
                + "    }\n"
                + "  }\n"
                + "}";
        }
    },
    VS_CODE("VS Code", null,
        "Add this server to .vscode/mcp.json in your workspace (or run MCP: Open User Configuration for all workspaces), "
            + "then start it from the file or the MCP servers view:") {
        @Override
        public String snippet(int port, String token) {
            return "{\n"
                + "  \"servers\": {\n"
                + "    \"tapaal\": {\n"
                + "      \"type\": \"http\",\n"
                + "      \"url\": \"" + url(port) + "\",\n"
                + "      \"headers\": { \"Authorization\": \"Bearer " + token + "\" }\n"
                + "    }\n"
                + "  }\n"
                + "}";
        }
    },
    OTHER("Other MCP client", null,
        "Add an HTTP (streamable) MCP server named tapaal with this URL and header:") {
        @Override
        public String snippet(int port, String token) {
            return "URL:    " + url(port) + "\n"
                + "Header: Authorization: Bearer " + token;
        }
    };

    /** Replaces the token in what the dialog shows while Show token is off. */
    public static final String MASK = "••••••••";

    private final String label;
    private final String command;
    private final String instructions;

    AgentSetup(String label, String command, String instructions) {
        this.label = label;
        this.command = command;
        this.instructions = instructions;
    }

    /** The command that starts this agent in a terminal ("claude"), or null for one that does not run in a terminal. */
    public String terminalCommand() {
        return command;
    }

    /** Whether this agent can run in TAPAAL's chat panel (as an Agent Client Protocol agent); Cursor and VS Code cannot. */
    public boolean runsInChat() {
        return this != CURSOR && this != VS_CODE;
    }

    /**
     * The ACP adapters npx runs when none is installed, pinned to the versions TAPAAL was tested with, so that a new
     * release cannot change the chat panel unseen. Update them deliberately, after trying the new versions in the chat panel.
     */
    static final String CLAUDE_AGENT_ACP = "@agentclientprotocol/claude-agent-acp@0.114.0";
    static final String CODEX_ACP = "@agentclientprotocol/codex-acp@2.13.0";

    /**
     * The command that starts this agent as an Agent Client Protocol agent, by default: the ACP adapter when it is
     * installed, else the pinned adapter through npx. Null for an agent with no default (Cursor, VS Code, Other MCP client).
     *
     * @param installed whether a program is installed (on the PATH)
     */
    public String defaultAcpCommand(Predicate<String> installed) {
        return switch (this) {
            case CLAUDE_CODE -> installed.test("claude-agent-acp") ? "claude-agent-acp" : "npx -y " + CLAUDE_AGENT_ACP;
            case CODEX -> installed.test("codex-acp") ? "codex-acp" : "npx -y " + CODEX_ACP;
            case GEMINI_CLI -> "gemini --acp";
            default -> null;
        };
    }

    /** {@link #defaultAcpCommand(Predicate)} for the programs installed on this computer. */
    public String defaultAcpCommand() {
        return defaultAcpCommand(AgentSetup::installed);
    }

    /** The ACP command the chat panel starts this agent with: the user's, else the default; "" when there is none. */
    public String acpCommand() {
        String saved = net.tapaal.Preferences.getInstance().getAgentAcpCommand(name());
        if (!saved.isBlank()) return saved;
        String def = defaultAcpCommand();
        return def == null ? "" : def;
    }

    /** Common folders of installed command line programs, which TAPAAL's own PATH may lack (started from the Dock). */
    private static final List<String> USUAL_BIN = List.of("/opt/homebrew/bin", "/usr/local/bin", "~/.local/bin",
        "~/.npm-global/bin", "~/.volta/bin", "~/.bun/bin");

    /** Whether {@code program} is on the PATH or in one of the usual folders of installed programs. */
    static boolean installed(String program) {
        List<String> dirs = new ArrayList<>();
        String path = System.getenv("PATH");
        if (path != null) dirs.addAll(List.of(path.split(File.pathSeparator)));
        String home = System.getProperty("user.home", "");
        for (String dir : USUAL_BIN) dirs.add(dir.replace("~", home));
        for (String dir : dirs) {
            if (dir.isEmpty()) continue;
            for (String suffix : List.of("", ".cmd", ".exe")) {
                if (new File(dir, program + suffix).canExecute()) return true;
            }
        }
        return false;
    }

    /** The agent chosen in the dialog (saved in the preferences); Claude Code until one is chosen. */
    public static AgentSetup chosen() {
        try {
            return valueOf(net.tapaal.Preferences.getInstance().getAgentClient());
        } catch (IllegalArgumentException | NullPointerException none) {
            return CLAUDE_CODE;
        }
    }

    /** The endpoint's URL on {@code port}. */
    public static String url(int port) {
        return "http://127.0.0.1:" + port + "/mcp";
    }

    /** The command or configuration that connects this client, with the real token. */
    public abstract String snippet(int port, String token);

    /** The snippet as shown while Show token is off. */
    public String masked(int port) {
        return snippet(port, MASK);
    }

    /** What to do with the snippet. */
    public String instructions() {
        return instructions;
    }

    @Override
    public String toString() {
        return label;
    }
}
