package net.tapaal.mcp.tools.reading;

import dk.aau.cs.Messenger;
import dk.aau.cs.io.PNMLWriter;
import dk.aau.cs.model.tapn.NetworkMarking;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import net.tapaal.export.TikZExporter;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.model.ElementResolver;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;
import pipe.gui.petrinet.Export;
import pipe.gui.petrinet.dataLayer.DataLayer;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * The exportNet tool: TAPAAL's text exports of File > Export (TikZ, PNML, XML Queries), made by the same exporters, as
 * the tool's answer instead of a file. Nothing is written anywhere. It refuses what the GUI refuses (a net too big to be
 * exported, an empty component for TikZ, a net without queries for XML Queries) and gives the GUI's warnings as text.
 * PNG and PostScript (pictures) and the batch export are not offered; the simulator's trace export is exportTrace.
 */
public final class ExportTool {
    static final String TOO_BIG = "The net is too big and cannot be saved or exported.";
    /** The longest text exportNet answers with; a longer export is refused with its size. */
    public static final int MAX_CHARACTERS = 200_000;
    static final String PNML_WARNING = "In the saved PNML all timing information will be lost and the components in the net will be merged into one big net.";

    private ExportTool() {}

    public static Tool tool(Workspace ws) {
        return new Tool("exportNet", ReadingTools.GROUP,
            "Answers with the selected net exported in one of TAPAAL's text formats of File > Export, made by TAPAAL's own "
                + "exporters: format=tikz the LaTeX TikZ picture of one component (as drawn: positions, tokens, labels; the "
                + "constants, color types and variables in a box), format=pnml the PNML file (as in TAPAAL, only while the component shown on the canvas is not empty; the active components "
                + "merged into one net; timing information is lost for timed nets), format=queriesXml the queries in the "
                + "XML format of the verification engines (File > Export > XML Queries). The text is NOT saved anywhere: "
                + "show it to the user or use it yourself, and the user can save it (or export it from TAPAAL's File > Export "
                + "menu). The first line after the net's name gives the size; warnings TAPAAL shows when exporting follow as "
                + "Note lines, then the exported text. An export longer than " + MAX_CHARACTERS + " characters is refused with "
                + "its size; the user can export it from TAPAAL's File > Export menu.",
            "{\"type\": \"object\", \"properties\": {"
                + "\"format\": {\"type\": \"string\", \"enum\": [\"tikz\", \"pnml\", \"queriesXml\"], \"description\": "
                + "\"tikz: LaTeX TikZ picture of a component. pnml: PNML net. queriesXml: the queries as XML.\"}, "
                + "\"tikzOutput\": {\"type\": \"string\", \"enum\": [\"figure\", \"document\"], \"default\": \"figure\", "
                + "\"description\": \"For tikz, as TAPAAL's TikZ dialog asks: figure (default) only the tikzpicture, "
                + "document a full compilable LaTeX document including the figure.\"}, "
                + "\"component\": {\"type\": \"string\", \"description\": \"For tikz: the component (id like c1, or name); "
                + "default the component shown on the canvas, which TAPAAL's TikZ export uses.\"}}, "
                + "\"required\": [\"format\"], \"additionalProperties\": false}",
            ThreadMark.EDT,
            args -> {
                Workspace.EditorContext ctx = ws.context();
                NetDocument doc = ctx.document();
                return ToolResult.ok(export(doc, ws.ids(doc), ctx.shownComponent(), (String) args.get("format"),
                    (String) args.get("tikzOutput"), (String) args.get("component")));
            });
    }

    /**
     * The export answer.
     *
     * @param shown the component shown on the canvas (TikZ's default), or null
     */
    public static String export(NetDocument doc, IdSource ids, TimedArcPetriNet shown, String format, String tikzOutput,
                                String component) throws ToolException {
        return export(doc, ids, shown, format, tikzOutput, component, MAX_CHARACTERS);
    }

    /** @param maxCharacters the longest text answered with */
    static String export(NetDocument doc, IdSource ids, TimedArcPetriNet shown, String format, String tikzOutput,
                         String component, int maxCharacters) throws ToolException {
        String header = ReadingTools.header(doc);
        if (!"tikz".equals(format) && (tikzOutput != null || component != null)) {
            throw new ToolException(header + "tikzOutput and component are only for format tikz.");
        }
        List<String> notes = new ArrayList<>();
        Messenger messenger = collecting(notes);
        String what;
        String text;
        try {
            switch (format == null ? "" : format) {
                case "tikz" -> {
                    if (!doc.network().paintNet()) throw new ToolException(TOO_BIG);
                    TimedArcPetriNet c = component != null ? new ElementResolver(doc, ids).resolveComponent(component)
                        : shown != null ? shown : doc.components().get(0);
                    DataLayer drawing = drawing(doc, c);
                    if (drawing == null || !drawing.getPetriNetObjects().iterator().hasNext()) {
                        throw new ToolException("Component " + ids.of(c) + " " + c.name() + " is empty; TAPAAL's TikZ export "
                            + "is disabled for an empty component.");
                    }
                    boolean document = "document".equals(tikzOutput);
                    if (tikzOutput != null && !document && !"figure".equals(tikzOutput)) {
                        throw new ToolException("tikzOutput must be figure or document, not `" + tikzOutput + "`.");
                    }
                    TikZExporter.TikZOutputOption option = document ? TikZExporter.TikZOutputOption.FULL_LATEX
                        : TikZExporter.TikZOutputOption.FIGURE_ONLY;
                    text = new TikZExporter(drawing, doc.network(), doc.lens().isTimed(), option).exportToString();
                    what = "TikZ " + (document ? "LaTeX document" : "figure") + " of component " + ids.of(c) + " " + c.name();
                    if (doc.inSimulation()) {
                        notes.add("The net is in simulation mode: the tokens are those of the current simulation marking, as in TAPAAL's export.");
                    }
                }
                case "pnml" -> {
                    if (!doc.network().paintNet()) throw new ToolException(TOO_BIG);
                    TimedArcPetriNet s = shown != null ? shown : doc.components().get(0);
                    DataLayer shownDrawing = drawing(doc, s);
                    if (shownDrawing == null || !shownDrawing.getPetriNetObjects().iterator().hasNext()) {
                        throw new ToolException("The shown component " + ids.of(s) + " " + s.name() + " is empty; TAPAAL's PNML export is "
                            + "disabled then. Ask the user to show a component that is not empty.");
                    }
                    if (doc.network().activeTemplates().stream().allMatch(c -> c.places().isEmpty() && c.transitions().isEmpty())) {
                        throw new ToolException("The active components have no places or transitions, so the PNML net would be empty.");
                    }
                    if (doc.lens().isTimed()) notes.add(PNML_WARNING);
                    text = pnml(doc, messenger);
                    what = "PNML";
                }
                case "queriesXml" -> {
                    if (doc.queries().isEmpty()) {
                        throw new ToolException("The net has no queries; TAPAAL's XML Queries export is disabled then.");
                    }
                    long smc = doc.queries().stream().filter(q -> q.getCategory() == TAPNQuery.QueryCategory.SMC).count();
                    if (smc > 0) {
                        notes.add("TAPAAL's XML Queries export leaves out SMC queries: " + smc + " of the " + doc.queries().size()
                            + " queries are not in it.");
                    }
                    text = Export.queryXML(doc.network(), doc.queries(), doc.lens(), messenger);
                    what = "XML of " + doc.queries().size() + (doc.queries().size() == 1 ? " query" : " queries");
                }
                default -> throw new ToolException("format must be tikz, pnml or queriesXml, not `" + format + "`.");
            }
        } catch (ToolException e) {
            throw new ToolException(header + e.getMessage());
        } catch (Exception e) {
            throw new ToolException(header + "TAPAAL could not export the net: " + e);
        }
        if (text.length() > maxCharacters) {
            throw new ToolException(header + "The " + what + " is " + text.length() + " characters, more than the " + maxCharacters
                + " exportNet answers with. Ask the user to export it from TAPAAL's File > Export menu instead.");
        }
        StringBuilder out = new StringBuilder(header);
        long lines = text.lines().count();
        out.append(what).append(": ").append(text.length()).append(" characters, ").append(lines).append(lines == 1 ? " line" : " lines")
            .append(". Not saved anywhere; the user can save it.\n");
        for (String note : notes) out.append("Note: ").append(note).append('\n');
        out.append('\n').append(text);
        if (!text.endsWith("\n")) out.append('\n');
        return out.toString();
    }

    /** The PNML text, as TAPAAL's export writes it: in simulation mode with the initial marking. */
    static String pnml(NetDocument doc, Messenger messenger) throws Exception {
        HashMap<TimedArcPetriNet, DataLayer> guiModels = new HashMap<>();
        for (Template t : doc.templates()) guiModels.put(t.model(), t.guiModel());
        NetworkMarking current = null;
        if (doc.inSimulation()) {
            current = doc.network().marking();
            doc.network().setMarking(doc.initialMarking());
        }
        try {
            return new PNMLWriter(doc.network(), guiModels, doc.lens(), messenger).savePNML().toString(StandardCharsets.UTF_8);
        } finally {
            if (current != null) doc.network().setMarking(current);
        }
    }

    private static DataLayer drawing(NetDocument doc, TimedArcPetriNet component) {
        for (Template t : doc.templates()) {
            if (t.model() == component) return t.guiModel();
        }
        return null;
    }

    /** A messenger that keeps TAPAAL's messages as notes instead of showing dialogs. */
    public static Messenger collecting(List<String> notes) {
        return new Messenger() {
            @Override public void displayInfoMessage(String message) { add(message); }
            @Override public void displayInfoMessage(String message, String title) { add(message); }
            @Override public void displayErrorMessage(String message) { add(message); }
            @Override public void displayErrorMessage(String message, String title) { add(message); }
            @Override public void displayWrappedErrorMessage(String message, String title) { add(message); }

            private void add(String message) {
                if (!notes.contains(message)) notes.add(message);
            }
        };
    }
}
