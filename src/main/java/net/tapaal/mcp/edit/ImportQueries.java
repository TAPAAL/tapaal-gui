package net.tapaal.mcp.edit;

import dk.aau.cs.TCTL.XMLParsing.QueryWrapper;
import dk.aau.cs.io.LoadedQueries;
import dk.aau.cs.io.queries.XMLQueryLoader;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.tools.ReadFile;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.reading.Workspace;
import org.w3c.dom.Document;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import pipe.gui.petrinet.PetriNetTab;

import javax.xml.parsers.DocumentBuilder;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The importQueries tool: TAPAAL's File > Import > XML queries (MCC queries in XML), made by TAPAAL's own
 * {@link XMLQueryLoader} with the same rules: which queries it can read for the net's type, how names map to places and
 * transitions, and the options an imported query gets. The queries it reads are added as one {@link EditTransaction}
 * through {@link SetQueriesCommand}, like editQueries' add; those it cannot read are skipped with the reason TAPAAL's
 * error dialog gives. TAPAAL's dialogs become refusals or notes: its question how to import queries that can be CTL,
 * LTL or HyperLTL is answered by {@code ambiguousAs}.
 * <p>
 * A tool of its own rather than an editQueries op: it reads a file, and like TAPAAL's import it skips the queries it
 * cannot read instead of refusing the whole call, which editQueries does for any bad operation.
 */
public final class ImportQueries {
    static final String DESCRIPTION = "Imports queries in the MCC XML format into the selected net, as TAPAAL's File > "
        + "Import > XML queries does and with its parser: give the XML as xml, or path (an absolute path of a .xml file; "
        + "it is only read, at most " + ReadFile.MAX_BYTES + " bytes). As TAPAAL's import reads them, places and transitions "
        + "are named Component.Name, or Name alone for one of the first active component. The queries are added at the end of the list with the "
        + "options TAPAAL's import gives them, as ONE undo step; queries TAPAAL cannot import (a formula it does not "
        + "support, an unknown place or transition) are skipped with the reason, and when none can be imported nothing "
        + "changes. In an untimed net a query that can be CTL, LTL or HyperLTL makes TAPAAL ask how to import such queries; "
        + "answer with ambiguousAs. Refused in simulation mode and while a verification runs, like other edits. Answer: one "
        + "line per added query with its id, the skipped ones with their reasons, TAPAAL's messages as Note lines, then "
        + "the net's problems.";

    static final String SCHEMA = "{\"type\": \"object\", \"properties\": {"
        + "\"xml\": {\"type\": \"string\", \"description\": \"The queries file's text: <property-set> with <property> elements.\"}, "
        + "\"path\": {\"type\": \"string\", \"description\": \"Absolute path of an XML queries file to read instead.\"}, "
        + "\"ambiguousAs\": {\"type\": \"string\", \"enum\": [\"CTL\", \"LTL\", \"HyperLTL\"], \"description\": \"Untimed nets: "
        + "how to import queries that can be CTL, LTL or HyperLTL, as TAPAAL's import asks.\"}}, "
        + "\"additionalProperties\": false}";

    private ImportQueries() {}

    public static Tool tool(Workspace workspace) {
        return new Tool("importQueries", EditNet.GROUP, DESCRIPTION, SCHEMA, ThreadMark.EDT, args -> {
            PetriNetTab tab = workspace.selectedTab();
            String xml = args.get("xml") instanceof String s ? s : null;
            String path = args.get("path") instanceof String s ? s : null;
            String ambiguousAs = args.get("ambiguousAs") instanceof String s ? s : null;
            return EditTransaction.run(tab, tx -> importQueries(tx, xml, path, ambiguousAs));
        });
    }

    /** TAPAAL's XML query loader with its dialogs turned into notes and refusals, reading {@code source}. */
    private static final class Loader extends XMLQueryLoader {
        private final byte[] bytes;
        private final String text;
        private final Integer choice;
        final List<String> notes = new ArrayList<>();
        boolean needsChoice;

        Loader(NetDocument doc, byte[] bytes, String text, Integer choice) {
            super(null, doc.network(), null, doc.lens().isColored(), doc.lens());
            this.bytes = bytes;
            this.text = text;
            this.choice = choice;
            showErrorMessage = false; // as TAPAAL's import: its own error list replaces the loader's message
        }

        @Override
        protected Document parse(DocumentBuilder db) throws SAXException, IOException {
            // External entities and DTDs are not fetched: the text is the agent's.
            db.setEntityResolver((publicId, systemId) -> new InputSource(new StringReader("")));
            InputSource source = bytes != null ? new InputSource(new ByteArrayInputStream(bytes)) : new InputSource(new StringReader(text));
            return db.parse(source);
        }

        @Override
        protected int chooseCategory() {
            if (choice == null) {
                needsChoice = true;
                return 3; // cancel
            }
            return choice;
        }

        @Override
        protected void showWrongFormat() {
            add("One or more queries do not have the correct format.");
        }

        @Override
        protected void createDialogBox(String text, String header) {
            add(header + ": " + text);
        }

        private void add(String note) {
            if (!notes.contains(note)) notes.add(note);
        }
    }

    private static void importQueries(EditTransaction tx, String xml, String path, String ambiguousAs) throws ToolException {
        if ((xml == null) == (path == null)) throw new ToolException("Give either xml (the queries file's text) or path (an absolute file path).");
        Integer choice = null;
        if (ambiguousAs != null) {
            choice = switch (ambiguousAs) {
                case "CTL" -> 0;
                case "LTL" -> 1;
                case "HyperLTL" -> 2;
                default -> throw new ToolException("ambiguousAs must be CTL, LTL or HyperLTL, not `" + ambiguousAs + "`.");
            };
        }
        byte[] bytes = path == null ? null : ReadFile.read(path, "XML queries file");
        if (xml != null && xml.length() > ReadFile.MAX_BYTES) {
            throw new ToolException("xml is " + xml.length() + " characters, more than the " + ReadFile.MAX_BYTES + " this tool reads.");
        }
        NetDocument doc = tx.document();
        if (doc.network().activeTemplates().isEmpty()) {
            throw new ToolException("No component of the net is active; TAPAAL imports queries for the active components, so make one active first.");
        }

        Loader loader = new Loader(doc, bytes, xml, choice);
        LoadedQueries loaded;
        try {
            loaded = loader.parseQueries();
        } catch (RuntimeException e) {
            throw new ToolException("TAPAAL could not import the queries (" + EditQueries.message(e) + ")"
                + (loader.notes.isEmpty() ? "." : ": " + String.join(" ", loader.notes)));
        }
        if (loader.needsChoice) {
            throw new ToolException("Some queries can be imported as CTL, LTL or HyperLTL, and TAPAAL asks how to import them; "
                + "give ambiguousAs (CTL, LTL or HyperLTL).");
        }
        String source = path != null ? path.strip() : "the XML text";
        List<TAPNQuery> queries = loaded == null ? List.of() : new ArrayList<>(loaded.getQueries());
        // As TAPAAL's import: the queries it could not read are those whose name no imported query has.
        List<QueryWrapper> skipped = new ArrayList<>(loader.getFaultyQueries());
        for (TAPNQuery q : queries) {
            for (QueryWrapper w : skipped) {
                if (Objects.equals(w.getName(), q.getName())) {
                    skipped.remove(w);
                    break;
                }
            }
        }
        List<String> skippedLines = new ArrayList<>();
        for (QueryWrapper w : skipped) {
            String reason = loader.skipReason(w);
            skippedLines.add("Skipped \"" + w.getName() + "\"" + (reason == null ? "." : ": " + reason + "."));
        }
        List<String> notes = new ArrayList<>(loader.notes);
        if (loaded != null) {
            for (String m : loaded.getMessages()) if (!notes.contains(m)) notes.add(m);
        }
        if (queries.isEmpty()) {
            StringBuilder why = new StringBuilder("TAPAAL imported no query from " + source);
            int properties = loader.getFaultyQueries().size();
            why.append(properties == 0 ? " (it has no <property> TAPAAL could read)." : ".");
            if (!skipped.isEmpty()) why.append(" TAPAAL imports only the XML queries it can parse for this net:");
            for (String line : skippedLines) why.append('\n').append(line);
            for (String note : notes) why.append("\nNote: ").append(note.strip().replaceAll("\\s+", " "));
            throw new ToolException(why.toString());
        }

        List<SetQueriesCommand.State> before = new ArrayList<>();
        for (TAPNQuery q : doc.queries()) before.add(SetQueriesCommand.State.of(q));
        List<SetQueriesCommand.State> after = new ArrayList<>(before);
        for (TAPNQuery q : queries) {
            boolean active = NewQuery.derivedActive(q.getProperty(), doc.network());
            after.add(new SetQueriesCommand.State(q, q.getName(), q.getProperty(), active, SetQueriesCommand.Options.of(q)));
        }
        tx.execute(new SetQueriesCommand(tx.tab(), before, after));

        tx.changed("Imported " + queries.size() + (queries.size() == 1 ? " query" : " queries") + " from " + source
            + (skipped.isEmpty() ? "." : "; skipped " + skipped.size() + "."));
        for (TAPNQuery q : queries) {
            TAPNQuery.QueryCategory c = q.getCategory();
            tx.changed("Added query " + tx.ids().ofQuery(q) + " \"" + q.getName() + "\": " + q.getProperty() + "."
                + (c == TAPNQuery.QueryCategory.LTL || c == TAPNQuery.QueryCategory.HyperLTL ? " (" + c + ")" : "")
                + (q.isActive() ? "" : " (inactive: it names a place of an inactive component)"));
        }
        for (String line : skippedLines) tx.changed(line);
        for (String note : notes) tx.changed("Note: " + note.strip().replaceAll("\\s+", " "));
    }
}
