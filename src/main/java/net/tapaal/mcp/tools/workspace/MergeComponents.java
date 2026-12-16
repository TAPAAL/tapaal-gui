package net.tapaal.mcp.tools.workspace;

import dk.aau.cs.io.NetWriter;
import dk.aau.cs.util.NameTransformer;
import net.tapaal.mcp.edit.EditTransaction;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.model.ProblemCollector;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;
import net.tapaal.mcp.tools.reading.Workspace;
import net.tapaal.mcp.verify.VerificationRunner;
import pipe.gui.petrinet.PetriNetTab;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * mergeComponents: TAPAAL's Tools > Merge net components. As there, the composed net of the active components opens in
 * a new tab and the original stays as it is; the question TAPAAL asks about constants is an argument, and what it would
 * show in dialogs is said in the answer instead.
 */
final class MergeComponents {
    private MergeComponents() {}

    static Tool tool(Workspace ws) {
        return new Tool("mergeComponents", WorkspaceTools.GROUP,
            "Merges the components of the selected net into one, as TAPAAL's Tools > Merge net components does: the composed "
                + "net of all active components (shared places and transitions joined, inactive components left out) opens "
                + "in a new tab named like composed-intro-example.tapn and is selected; the original tab is not changed. As in "
                + "TAPAAL, the composed net has no queries. The new tab is not saved; only the user can save it. Not an undo "
                + "step: to take it back, close the new tab with closeTab, which you may do only while nothing in it has "
                + "changed since mergeComponents made it. In TAPAAL's chat panel the new tab gets a conversation of its own, you keep working on your net, "
                + "and closeTab is not available; give handover, the task its conversation starts on (e.g. adding queries).",
            "{\"type\": \"object\", \"properties\": {"
                + "\"inlineConstants\": {\"type\": \"boolean\", \"default\": true, \"description\": \"Replace the constants by "
                + "their values in the composed net; false keeps the constants. TAPAAL asks this when the net has constants "
                + "(Yes is its default); without constants it does not matter.\"}, "
                + WorkspaceTools.HANDOVER_PROPERTY
                + "}, \"additionalProperties\": false}",
            ThreadMark.EDT,
            args -> ToolResult.ok(WorkspaceTools.handingOver(args, () -> merge(ws, args))));
    }

    static String merge(Workspace ws, Map<String, Object> args) throws ToolException {
        PetriNetTab original = ws.selectedTab();
        String name = original.getTabTitle();
        String header = "Net: " + name + "\n";
        Object inline = args.get("inlineConstants");
        if (inline != null && !(inline instanceof Boolean)) throw new ToolException(header + "inlineConstants must be true or false.");
        // the menu item is disabled in simulation mode
        if (original.isInAnimationMode()) throw new ToolException(header + EditTransaction.inSimulation(original));
        boolean hasConstants = !original.network().constants().isEmpty();
        boolean inlineConstants = hasConstants && (inline == null || (Boolean) inline);
        int active = original.network().activeTemplates().size();
        int inactive = original.network().allTemplates().size() - active;
        int queries = 0;
        for (Object ignored : original.queries()) queries++;

        List<String> notes = new ArrayList<>();
        VerificationRunner.AgentMessenger messenger = new VerificationRunner.AgentMessenger();
        PetriNetTab tab;
        try {
            NetWriter writer = original.composedNetWriter(inlineConstants, hasConstants && !inlineConstants, messenger);
            byte[] saved = writer.savePNML().toByteArray();
            tab = NameTransformer.collectingNotices(notes,
                () -> PetriNetTab.createNewTabQuietly(new ByteArrayInputStream(saved), original.composedNetName(), true, notes));
        } catch (Exception e) {
            String message = e.getMessage() == null ? e.toString() : e.getMessage();
            throw new ToolException(header + "TAPAAL could not merge the components: " + message.strip().replaceAll("\\s*\\n\\s*", " "));
        }
        String said = messenger.drain().strip();
        if (!said.isEmpty()) notes.add(said);
        String checked = PetriNetTab.checkQueriesQuietly(tab);
        if (!checked.isEmpty()) notes.add(checked);
        tab.setNetChanged(true); // a new, unsaved net: closing it asks the user
        AgentTabs.add(tab); // closeTab lets the agent close it while it is untouched
        String ownConversation = WorkspaceTools.open(ws, tab, false); // as Merge net components does

        StringBuilder text = new StringBuilder();
        if (active > 1) text.append("Merged the ").append(active).append(" active components of ").append(name).append(" into one component");
        else if (active == 1) text.append("Composed the only active component of ").append(name).append(" (nothing to merge, so it is a copy)");
        else text.append("Composed ").append(name).append(", which has no active component, into an empty net");
        text.append(" in this new tab and selected it; the tab ").append(name)
            .append(" is unchanged. The new tab is not saved.");
        if (ownConversation != null) text.append(' ').append(ownConversation);
        if (inactive > 0) {
            text.append(' ').append(inactive == 1 ? "The inactive component was" : "The " + inactive + " inactive components were")
                .append(" left out, as TAPAAL merges only the active ones.");
        }
        if (hasConstants) {
            text.append(inlineConstants ? " The constants were replaced by their values." : " The constants were kept.");
        }
        if (queries > 0) {
            text.append(" As in TAPAAL's merge, the composed net has no queries; ").append(queries == 1 ? "the query" : "the " + queries + " queries")
                .append(" of ").append(name).append(queries == 1 ? " stays" : " stay").append(" there.");
        }
        NetDocument doc = NetDocument.fromTab(tab);
        return WorkspaceTools.answer(ws, tab, text.toString(), notes)
            + ProblemCollector.render(ProblemCollector.collect(doc, ws.ids(doc)), doc.components().size() > 1);
    }
}
