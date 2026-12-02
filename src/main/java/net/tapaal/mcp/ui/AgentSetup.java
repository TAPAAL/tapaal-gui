package net.tapaal.mcp.ui;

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
        "Run these commands in a terminal. Codex reads the token from TAPAAL_TOKEN, so set it in the shell you start "
            + "codex from (for example in your shell profile):") {
        @Override
        public String snippet(int port, String token) {
            return "export TAPAAL_TOKEN=\"" + token + "\"\n"
                + "codex mcp add tapaal --url " + url(port) + " --bearer-token-env-var TAPAAL_TOKEN";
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
