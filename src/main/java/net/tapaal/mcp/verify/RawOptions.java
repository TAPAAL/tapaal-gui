package net.tapaal.mcp.verify;

import java.util.List;

/**
 * The check every engine run an agent starts makes of raw engine options (a batch row's options, a query's own raw
 * verification options, setQueryOptions' rawOptions): options that make an engine write a file are refused, as the
 * agent tools never write files.
 *
 * <p>The options that write a file or take an output path, from the engines' --help: verifypn 4.5.1, verifytapn 1.4.0 and
 * verifydtapn 3.7.1. None has a short alias. The engines parse long options with boost program_options (verifytapn,
 * verifydtapn) or their own parser (verifypn), which may accept an unambiguous prefix or a single dash, so a long option
 * is refused when it is a prefix of one of these names or has one as its prefix, with one or two dashes and with or
 * without "=value". Keep the list in step with new engine versions.
 */
public final class RawOptions {
    static final List<String> WRITING_OPTIONS = List.of(
        "write-simplified", "write-unfolded-queries", "write-reduced", "write-col-reduced", "write-unfolded-net",
        "write-buchi", "strategy-output");

    private RawOptions() {}

    /** The first option in {@code options} that may make an engine write a file, or null. */
    public static String fileWritingOption(String options) {
        if (options == null) return null;
        for (String token : options.strip().split("\\s+")) {
            String t = token.replace("\"", "").replace("'", "");
            if (!t.startsWith("-") || t.length() < 3) continue; // a value, or a short option like -s
            String name = t.startsWith("--") ? t.substring(2) : t.substring(1);
            int eq = name.indexOf('=');
            if (eq >= 0) name = name.substring(0, eq);
            if (name.isEmpty()) continue;
            for (String writing : WRITING_OPTIONS) {
                if (writing.startsWith(name) || name.startsWith(writing)) return token;
            }
        }
        return null;
    }

    /** Why the agent tools refuse these options, or null when they may run. */
    public static String refusal(String options) {
        String option = fileWritingOption(options);
        return option == null ? null : "the raw verification options contain " + option + ", which can make the engine write a "
            + "file; the agent tools never write files";
    }
}
