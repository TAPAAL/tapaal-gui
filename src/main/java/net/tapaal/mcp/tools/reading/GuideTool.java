package net.tapaal.mcp.tools.reading;

import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * getGuide: TAPAAL's guides for agents, as markdown, from the resources in {@code net/tapaal/mcp/guides/} (one file per
 * topic, edited without touching Java). Reads no net, so it works also while none is open.
 */
public final class GuideTool {
    private GuideTool() {}

    /** Where the guides are, on the class path. */
    static final String FOLDER = "net/tapaal/mcp/guides/";

    /** The topics, in order, with what each is about. */
    static final Map<String, String> TOPICS;

    static {
        Map<String, String> topics = new LinkedHashMap<>();
        topics.put("layout", "how to draw a net in TAPAAL: the grid, spacing, common shapes, arcs, labels, and when to split it into components");
        topics.put("time", "how time works in timed-arc Petri nets: ages, intervals, invariants, transport and inhibitor arcs, "
            + "urgent transitions, timing patterns, and which engine verifies what");
        topics.put("queries", "how to write and verify queries: query kinds per net type, syntax, typical properties, "
            + "which engine and query kind to choose, which give traces, extra tokens, and reading results and traces");
        topics.put("colors", "how to build colored nets: color types, variables, markings, arc expressions, inhibitor arcs, guards, "
            + "bindings, patterns and common mistakes");
        topics.put("modelling", "how to turn a description into a net: what places, transitions and tokens stand for, which kind of net, "
            + "building blocks (locks, resource pools, buffers, channels, synchronisation, tests, counters, monitors), the environment, "
            + "and components with shared places and transitions");
        topics.put("workflows", "how to build and analyse workflow nets: what TAPAAL accepts as one, soundness, strong soundness, "
            + "minimum and maximum duration, why nets fail them, resources, and reading analyzeWorkflow's answer");
        topics.put("stochastic", "how stochastic nets run and are verified: delay distributions, races, weights, firing modes, "
            + "SMC queries and their bounds, estimates, hypothesis tests and simulations, and reading and reporting probabilities");
        topics.put("games", "how games are played and verified: controllable and uncontrollable transitions, who moves when, "
            + "limiting the environment, AG and AF queries, and reading and explaining who wins");
        topics.put("debugging", "how to find why a net or a result is not what the user expects (unreachable goals, transitions that "
            + "never fire, deadlocks and time-locks, unbounded nets), and how to explain nets, results and traces to the user");
        TOPICS = java.util.Collections.unmodifiableMap(topics);
    }

    /** When to read which guide: in the server instructions and at the end of every getContext answer. */
    public static final String WHEN_TO_READ = "Read TAPAAL's guides with getGuide: topic=debugging first, before any other "
        + "tool, when the user asks why something happens or does not happen in the net, what is wrong with it, or what a "
        + "net, a result or a trace means; topic=modelling before you turn a description into a net or add behavior to one; topic=layout before you build a net or change its layout; topic=time before you "
        + "model timing (ages, intervals, invariants, urgency); topic=queries before you write or verify queries; "
        + "topic=colors before you build or change a colored net; topic=workflows before you build or analyse a workflow net; topic=stochastic before you build or verify a stochastic net; topic=games before you build or verify a game.";

    public static Tool tool() {
        String topics = TOPICS.keySet().stream().map(t -> "\"" + t + "\"").collect(Collectors.joining(", "));
        return new Tool("getGuide", ReadingTools.GROUP,
            "Gives one of TAPAAL's guides for agents, as markdown: how TAPAAL users build and draw nets. Without topic, lists the "
                + "topics. Read topic layout before you build a net or change its layout, topic time before you model timing, topic queries before you write or verify queries, topic colors before you build or change a colored net, topic modelling before you turn a description into a net, topic workflows before you build or analyse a workflow net, topic stochastic before you build or verify a stochastic net, topic games before you build or verify a game, and topic debugging first whenever the user asks why something happens or does not happen, what is wrong, or what a net, a result or a trace means. Needs no open net.",
            "{\"type\": \"object\", \"properties\": {\"topic\": {\"type\": \"string\", \"enum\": [" + topics + "], "
                + "\"description\": \"The guide to read; leave out to list the topics.\"}}, \"additionalProperties\": false}",
            ThreadMark.ENGINE,
            args -> ToolResult.ok(guide((String) args.get("topic"))));
    }

    /** The guide of {@code topic}, or the list of topics for null. */
    static String guide(String topic) throws ToolException {
        if (topic == null) {
            StringBuilder out = new StringBuilder("TAPAAL's guides (getGuide topic=<topic>):\n");
            TOPICS.forEach((name, about) -> out.append("- ").append(name).append(": ").append(about).append('\n'));
            return out.toString();
        }
        if (!TOPICS.containsKey(topic)) {
            throw new ToolException("There is no guide \"" + topic + "\". The topics are: " + String.join(", ", TOPICS.keySet()) + ".");
        }
        try (InputStream in = GuideTool.class.getClassLoader().getResourceAsStream(FOLDER + topic + ".md")) {
            if (in == null) throw new ToolException("TAPAAL could not find its guide \"" + topic + "\". This is a bug in TAPAAL.");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new ToolException("TAPAAL could not read its guide \"" + topic + "\": " + e.getMessage());
        }
    }
}
