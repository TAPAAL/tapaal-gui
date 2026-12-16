package net.tapaal.mcp.edit;

import dk.aau.cs.io.LoadedModel;
import dk.aau.cs.io.TapnXmlLoader;
import dk.aau.cs.model.tapn.HasUid;
import dk.aau.cs.model.tapn.LocalTimedPlace;
import dk.aau.cs.model.tapn.SharedPlace;
import dk.aau.cs.model.tapn.SharedTransition;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.model.tapn.TimedInputArc;
import dk.aau.cs.model.tapn.TimedOutputArc;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TimedTransition;
import dk.aau.cs.model.tapn.TransportArc;
import dk.aau.cs.util.NameTransformer;
import dk.aau.cs.verification.observations.Observation;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.TAPNLens;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.model.ElementResolver;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.model.NetSummary;
import net.tapaal.mcp.tools.ToolException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXParseException;
import pipe.gui.canvas.Zoomer;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.graphicElements.AnnotationNote;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The bodies of replaceModel and replaceComponent: the XML is read with TAPAAL's own loader into a new network, which
 * then replaces the tab's net in place as one {@link ReplaceNetCommand}. A component is replaced by loading the whole
 * current document with that component's {@code <net>} swapped, so shared places and transitions, constants, color
 * types and variables resolve exactly as in a saved file.
 */
public final class NetReplacer {
    private NetReplacer() {}

    public static void replaceModel(EditTransaction tx, String xml) throws ToolException {
        PetriNetTab tab = tx.tab();
        Element root = parse(xml).getDocumentElement();
        if ("net".equals(root.getTagName())) {
            throw new ToolException("The XML is one component's <net> element; replaceModel takes a whole .tapn document "
                + "(<pnml>, as getModel format=xml returns). Use replaceComponent to replace one component.");
        }
        if (!"pnml".equals(root.getTagName())) {
            throw new ToolException("The XML's root element is <" + root.getTagName() + ">; replaceModel takes a .tapn document "
                + "whose root is <pnml>, as getModel format=xml returns.");
        }
        // The counter stays the tab's (never lowered, never raised by the XML), so no uid is reused or used up
        root.setAttribute("nextUid", String.valueOf(tab.network().nextUid()));
        List<String> renamed = new ArrayList<>();
        List<String> stripped = keepOwnUids(root, holders(tx, null), renamed);
        LoadedModel loaded = load(root.getOwnerDocument());
        TAPNLens lens = loaded.getLens();
        if (!sameLens(lens, tab.lens)) {
            throw new ToolException("The XML is a " + NetSummary.netType(lens) + " but the open net is a " + NetSummary.netType(tab.lens)
                + "; create a net of that type with newNet, or open the file with openNet.");
        }
        ReplaceNetCommand command = install(tx, loaded, new ArrayList<>(loaded.queries()));

        var network = tab.network();
        tx.changed("Replaced the whole net: " + count(network.allTemplates().size(), "component") + ", "
            + count(network.sharedPlaces().size(), "shared place") + ", " + count(network.sharedTransitions().size(), "shared transition") + ", "
            + count(network.constants().size(), "constant") + ", " + count(sizeOf(tab.queries()), "query") + ".");
        for (String message : loaded.getMessages()) {
            tx.changed("Warning from reading the XML: " + message.strip().replaceAll("\\s*\\n\\s*", " "));
        }
        reportStripped(tx, stripped, renamed);
        checkAfterLoad(tx, command);
    }

    public static void replaceComponent(EditTransaction tx, String componentRef, String xml) throws ToolException {
        NetDocument current = tx.document();
        IdSource ids = tx.ids();
        TimedArcPetriNet component = new ElementResolver(current, ids).resolveComponent(componentRef);
        String componentUid = ids.of(component);

        Element newNet = parse(xml).getDocumentElement();
        if ("pnml".equals(newNet.getTagName())) {
            throw new ToolException("The XML is a whole .tapn document; replaceComponent takes one component's <net> element, "
                + "as getComponent format=xml returns. Use replaceModel to replace the whole net.");
        }
        if (!"net".equals(newNet.getTagName())) {
            throw new ToolException("The XML's root element is <" + newNet.getTagName() + ">; replaceComponent takes one component's "
                + "<net> element, as getComponent format=xml returns.");
        }

        Document full;
        try {
            full = parse(current.toXml());
        } catch (Exception e) {
            throw new ToolException("TAPAAL could not write the net as XML: " + e.getMessage());
        }
        Element oldNet = null;
        for (Element net : children(full.getDocumentElement(), "net")) {
            if (component.name().equals(net.getAttribute("id"))) oldNet = net;
        }
        if (oldNet == null) throw new ToolException("TAPAAL could not find component `" + component.name() + "` in the saved XML.");

        Element imported = (Element) full.importNode(newNet, true);
        if (imported.getAttribute("id").isEmpty()) imported.setAttribute("id", component.name());
        String name = imported.getAttribute("id");
        for (TimedArcPetriNet other : current.components()) {
            if (other != component && other.name().equals(name)) {
                throw new ToolException("There is already a component `" + name + "` (" + ids.of(other) + "); give the <net> another id.");
            }
        }
        imported.setAttribute("uid", componentUid);

        List<String> renamed = new ArrayList<>();
        List<String> stripped = keepOwnUids(imported, holders(tx, component), renamed);
        full.getDocumentElement().replaceChild(imported, oldNet);
        full.getDocumentElement().setAttribute("nextUid", String.valueOf(tx.tab().network().nextUid()));

        LoadedModel loaded = load(full);
        // Queries come back from the loader with their uids; a query it could not read stays as it was.
        Map<String, TAPNQuery> loadedQueries = new HashMap<>();
        for (TAPNQuery q : loaded.queries()) loadedQueries.put(q.getUid(), q);
        List<TAPNQuery> queries = new ArrayList<>();
        // a query kept as it was is copied, so adjustments by checkAfterLoad do not stay when the user undoes
        for (TAPNQuery q : current.queries()) queries.add(loadedQueries.containsKey(q.getUid()) ? loadedQueries.get(q.getUid()) : copy(q));
        ReplaceNetCommand command = install(tx, loaded, queries);

        TimedArcPetriNet replaced = tx.tab().network().getTAPNByName(name);
        tx.changed("Replaced component " + componentUid + " " + name + ": " + count(replaced.places().size(), "place") + ", "
            + count(replaced.transitions().size(), "transition") + ", "
            + count(sizeOf(replaced.inputArcs()) + sizeOf(replaced.outputArcs()) + sizeOf(replaced.inhibitorArcs()) + sizeOf(replaced.transportArcs()), "arc") + ".");
        reportStripped(tx, stripped, renamed);
        for (TAPNQuery q : queries) {
            if (!loadedQueries.containsKey(q.getUid()) && usesOldPlaces(q, tx.tab().network())) {
                tx.changed("Query " + tx.ids().ofQuery(q) + " \"" + q.getName() + "\" could not be read for the new component and still "
                    + "names places of the old one in its inclusion places or observations; fix or replace the query.");
            }
        }
        checkAfterLoad(tx, command);
    }

    /** A copy of {@code q} with all its fields (TAPNQuery.copy leaves some out and gets the siphon-trap option wrong). */
    private static TAPNQuery copy(TAPNQuery q) {
        TAPNQuery copy = q.copy();
        copy.setUid(q.getUid());
        copy.setUseSiphontrap(q.isSiphontrapEnabled());
        if (q.getOldCapacity() != null) copy.setOldCapacity(q.getOldCapacity());
        copy.setWorkflowMode(q.getWorkflowMode());
        copy.setStrongSoundnessBound(q.getStrongSoundnessBound());
        copy.setAlgorithmOption(q.getAlgorithmOption());
        if (q.getTraceList() != null) copy.setTraceList(new ArrayList<>(q.getTraceList()));
        copy.setUseTarjan(q.isTarjan());
        copy.setRawVerification(q.getRawVerification());
        copy.setRawVerificationPrompt(q.getRawVerificationPrompt());
        copy.setGranularity(q.getGranularity());
        copy.setMaxGranularity(q.isMaxGranularity());
        copy.setVerificationType(q.getVerificationType());
        copy.setNumberOfTraces(q.getNumberOfTraces());
        copy.setSmcTraceType(q.getSmcTraceType());
        return copy;
    }

    /** True if the query's inclusion places or SMC observations name a place that is not in {@code network}. */
    private static boolean usesOldPlaces(TAPNQuery q, TimedArcPetriNetNetwork network) {
        Set<TimedPlace> places = Collections.newSetFromMap(new IdentityHashMap<>());
        network.sharedPlaces().forEach(places::add);
        for (TimedArcPetriNet c : network.allTemplates()) places.addAll(c.places());
        for (TimedPlace p : q.inclusionPlaces().inclusionPlaces()) {
            if (!places.contains(p)) return true;
        }
        if (q.getSmcSettings() == null) return false;
        for (Observation obs : q.getSmcSettings().getObservations()) {
            if (obs.getExpression() == null) continue;
            boolean known = false;
            for (TimedPlace p : places) known |= obs.getExpression().containsPlace(p);
            if (!known && obs.getExpression().toXml().contains("<place>")) return true;
        }
        return false;
    }

    /** The checks TAPAAL makes after opening a file: queries no engine can verify go, options are adjusted. */
    private static void checkAfterLoad(EditTransaction tx, ReplaceNetCommand command) {
        PetriNetTab tab = tx.tab();
        String message = PetriNetTab.checkQueriesQuietly(tab);
        if (!message.isEmpty()) {
            command.captureAfter();
            tx.changed(message.strip().replaceAll("\\s*\\n\\s*", " "));
        }
        if (!tab.network().isNetDrawable() && tab.network().paintNet()) {
            tx.changed("Note: the net is now too big for TAPAAL to draw well; the user may want to save it and open it again.");
        }
    }

    private static ReplaceNetCommand install(EditTransaction tx, LoadedModel loaded, List<TAPNQuery> queries) {
        PetriNetTab tab = tx.tab();
        // Components that stay (same uid) keep their zoom
        Map<String, Template> old = new HashMap<>();
        for (Template t : tab.allTemplates()) old.put(t.model().getUid(), t);
        List<Template> templates = new ArrayList<>();
        for (Template t : loaded.templates()) {
            Template before = t.model().getUid() == null ? null : old.get(t.model().getUid());
            Template kept = before == null ? t : new Template(t.model(), t.guiModel(), new Zoomer(before.zoomer().getPercent()));
            kept.setHasPositionalInfo(t.getHasPositionalInfo());
            templates.add(kept);
        }
        var after = new ReplaceNetCommand.State(loaded.network().content(), templates, queries);
        ReplaceNetCommand command = new ReplaceNetCommand(tab, after);
        tx.execute(command);
        tab.network().setNextUid(loaded.network().nextUid());
        // the uids now in the net count as handed out, so messages about them later say "was deleted"
        tab.network().assignMissingUids(tab.queries());
        for (Template t : tab.allTemplates()) {
            for (AnnotationNote note : t.guiModel().getLabels()) tab.network().uidOf(note, 'n');
        }
        return command;
    }

    /** Parses XML text; external entities and DOCTYPEs are refused. */
    static Document parse(String xml) throws ToolException {
        if (xml == null || xml.isBlank()) throw new ToolException("No XML given.");
        try {
            var factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            var builder = factory.newDocumentBuilder();
            builder.setErrorHandler(null);
            return builder.parse(new InputSource(new StringReader(xml.strip())));
        } catch (SAXParseException e) {
            throw new ToolException("The XML is not well-formed (line " + e.getLineNumber() + ", column " + e.getColumnNumber() + "): " + e.getMessage());
        } catch (Exception e) {
            throw new ToolException("The XML could not be read: " + e.getMessage());
        }
    }

    /** Loads a .tapn document with TAPAAL's loader; its complaints become the error. */
    private static LoadedModel load(Document doc) throws ToolException {
        LoadedModel loaded;
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            TransformerFactory.newInstance().newTransformer().transform(new DOMSource(doc), new StreamResult(bytes));
            // a name TAPAAL transforms is reported in the answer, not in a "Warning" dialog
            List<String> notices = new ArrayList<>();
            loaded = NameTransformer.collectingNotices(notices, () -> new TapnXmlLoader().load(new ByteArrayInputStream(bytes.toByteArray())));
            if (loaded != null && !notices.isEmpty()) {
                List<String> messages = new ArrayList<>(loaded.getMessages());
                messages.addAll(notices);
                loaded = new LoadedModel(loaded.network(), loaded.templates(), loaded.queries(), messages, loaded.getLens());
            }
        } catch (Exception e) {
            String message = e.getMessage() == null || e.getMessage().isBlank() ? e.getClass().getSimpleName() : e.getMessage().strip();
            throw new ToolException("TAPAAL could not read the XML: " + message);
        }
        if (loaded == null) throw new ToolException("TAPAAL could not read the XML.");
        return loaded;
    }

    /**
     * The elements whose uids the XML may keep, by uid: every element, note and query of the document, or for a
     * component only its own component, places, transitions, arcs and notes.
     */
    private static Map<String, Object> holders(EditTransaction tx, TimedArcPetriNet only) {
        Map<String, Object> holders = new HashMap<>();
        TimedArcPetriNetNetwork network = tx.tab().network();
        List<HasUid> elements = new ArrayList<>();
        if (only == null) {
            network.sharedPlaces().forEach(elements::add);
            network.sharedTransitions().forEach(elements::add);
            tx.tab().queries().forEach(elements::add);
        }
        for (TimedArcPetriNet c : network.allTemplates()) {
            if (only != null && c != only) continue;
            elements.add(c);
            for (TimedPlace p : c.places()) {
                if (p instanceof LocalTimedPlace local) elements.add(local);
            }
            c.transitions().forEach(elements::add);
            c.inputArcs().forEach(elements::add);
            c.outputArcs().forEach(elements::add);
            c.inhibitorArcs().forEach(elements::add);
            c.transportArcs().forEach(elements::add);
        }
        for (Template t : tx.tab().allTemplates()) {
            if (only != null && t.model() != only) continue;
            elements.addAll(List.of(t.guiModel().getLabels()));
        }
        for (HasUid e : elements) {
            if (e.getUid() != null) holders.put(e.getUid(), e);
        }
        return holders;
    }

    private static final List<String> UID_TAGS = List.of("net", "place", "shared-place", "transition", "shared-transition", "arc", "query", "labels");

    /**
     * Keeps a uid in the XML (under {@code root}, itself included) only where an element of the same kind holds it now;
     * when several elements of the XML carry it, the one with the holder's name keeps it. Every other uid is removed,
     * so the element gets a fresh one. Returns "uid (name)" of the removed ones; adds to {@code renamed} a line for
     * each kept uid of a place, transition, component or query whose name in the XML is not its holder's name.
     */
    private static List<String> keepOwnUids(Element root, Map<String, Object> holders, List<String> renamed) {
        Set<String> sharedNames = new HashSet<>();
        for (Element shared : children(root.getOwnerDocument().getDocumentElement(), "shared-place")) sharedNames.add(nameOf(shared));
        List<Element> withUid = new ArrayList<>();
        collect(root, withUid);
        Map<String, List<Element>> candidates = new LinkedHashMap<>();
        List<String> stripped = new ArrayList<>();
        for (Element e : withUid) {
            // a component's use of a shared place: the loader takes the shared place, whatever the uid says
            if ("place".equals(e.getTagName()) && sharedNames.contains(nameOf(e))) continue;
            String uid = e.getAttribute("uid");
            Object holder = holders.get(uid);
            if (holder != null && sameKind(e.getTagName(), holder)) {
                candidates.computeIfAbsent(uid, k -> new ArrayList<>()).add(e);
            } else {
                strip(e, stripped);
            }
        }
        for (Map.Entry<String, List<Element>> entry : candidates.entrySet()) {
            List<Element> elements = entry.getValue();
            if (elements.size() == 1) continue;
            Set<String> names = holderNames(holders.get(entry.getKey()));
            // the two halves of a transport arc share its uid
            int halves = holders.get(entry.getKey()) instanceof TransportArc ? 2 : 1;
            List<Element> keepers = elements.stream().filter(e -> names.contains(xmlName(e))).limit(halves).toList();
            if (keepers.isEmpty()) keepers = List.of(elements.get(0));
            if (keepers.size() < halves) keepers = withItsHalf(keepers.get(0), elements);
            entry.setValue(keepers);
            for (Element e : elements) {
                if (!keepers.contains(e)) strip(e, stripped);
            }
        }
        for (Map.Entry<String, List<Element>> entry : candidates.entrySet()) {
            Element kept = entry.getValue().get(0);
            if ("arc".equals(kept.getTagName()) || "labels".equals(kept.getTagName())) continue;
            Set<String> names = holderNames(holders.get(entry.getKey()));
            String name = xmlName(kept);
            if (!names.contains(name)) {
                renamed.add("uid " + entry.getKey() + " now names " + name + " (was " + String.join(", ", names) + ").");
            }
        }
        return stripped;
    }

    /** A half of a transport arc and the other half, which meets it at its transition (when the XML has it). */
    private static List<Element> withItsHalf(Element half, List<Element> elements) {
        for (Element other : elements) {
            if (other != half && (other.getAttribute("source").equals(half.getAttribute("target"))
                || other.getAttribute("target").equals(half.getAttribute("source")))) {
                return List.of(half, other);
            }
        }
        return List.of(half);
    }

    private static void collect(Element node, List<Element> withUid) {
        if (UID_TAGS.contains(node.getTagName()) && !node.getAttribute("uid").isEmpty()) withUid.add(node);
        for (Element child : children(node, null)) collect(child, withUid);
    }

    private static void strip(Element e, List<String> stripped) {
        String name = xmlName(e);
        stripped.add(e.getAttribute("uid") + (name.isEmpty() ? "" : " (" + name + ")"));
        e.removeAttribute("uid");
    }

    private static boolean sameKind(String tag, Object holder) {
        return switch (tag) {
            case "net" -> holder instanceof TimedArcPetriNet;
            case "place" -> holder instanceof LocalTimedPlace;
            case "shared-place" -> holder instanceof SharedPlace;
            case "transition" -> holder instanceof TimedTransition;
            case "shared-transition" -> holder instanceof SharedTransition;
            case "arc" -> holder instanceof TimedInputArc || holder instanceof TimedOutputArc || holder instanceof TransportArc;
            case "query" -> holder instanceof TAPNQuery;
            case "labels" -> holder instanceof AnnotationNote;
            default -> false;
        };
    }

    /** The name of an element of the XML; for an arc "Source -> Target" by the names of its ends. */
    private static String xmlName(Element e) {
        if (!"arc".equals(e.getTagName())) return nameOf(e);
        Map<String, String> names = new HashMap<>();
        if (e.getParentNode() instanceof Element net) {
            for (Element end : children(net, null)) {
                if ("place".equals(end.getTagName()) || "transition".equals(end.getTagName())) names.put(end.getAttribute("id"), nameOf(end));
            }
        }
        return names.getOrDefault(e.getAttribute("source"), e.getAttribute("source")) + " -> "
            + names.getOrDefault(e.getAttribute("target"), e.getAttribute("target"));
    }

    /** The names under which an element of the XML matches {@code holder} (for a transport arc, either half). */
    private static Set<String> holderNames(Object holder) {
        if (holder instanceof TransportArc a) {
            return Set.of(a.source().name() + " -> " + a.transition().name(), a.transition().name() + " -> " + a.destination().name());
        }
        if (holder instanceof TimedInputArc a) return Set.of(a.source().name() + " -> " + a.destination().name());
        if (holder instanceof TimedOutputArc a) return Set.of(a.source().name() + " -> " + a.destination().name());
        if (holder instanceof TimedArcPetriNet c) return Set.of(c.name());
        if (holder instanceof TimedPlace p) return Set.of(p.name());
        if (holder instanceof TimedTransition t) return Set.of(t.name());
        if (holder instanceof SharedTransition t) return Set.of(t.name());
        if (holder instanceof TAPNQuery q) return Set.of(q.getName());
        return Set.of();
    }

    private static void reportStripped(EditTransaction tx, List<String> stripped, List<String> renamed) {
        for (String line : renamed) tx.changed(line);
        if (stripped.isEmpty()) return;
        tx.changed("New uids for " + stripped.size() + (stripped.size() == 1 ? " element" : " elements") + " whose uid was not theirs: "
            + String.join(", ", stripped) + ". Keep the uids getModel and getComponent show; leave uid out on new elements.");
    }

    private static String nameOf(Element element) {
        String name = element.getAttribute("name");
        return name.isEmpty() ? element.getAttribute("id") : name;
    }

    private static List<Element> children(Element parent, String tag) {
        List<Element> result = new ArrayList<>();
        NodeList nodes = parent.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            Node n = nodes.item(i);
            if (n instanceof Element e && (tag == null || tag.equals(e.getTagName()))) result.add(e);
        }
        return result;
    }

    private static boolean sameLens(TAPNLens a, TAPNLens b) {
        return a.isTimed() == b.isTimed() && a.isGame() == b.isGame() && a.isColored() == b.isColored() && a.isStochastic() == b.isStochastic();
    }

    private static int sizeOf(Iterable<?> items) {
        int n = 0;
        for (Object ignored : items) n++;
        return n;
    }

    private static String count(int n, String noun) {
        String plural = noun.endsWith("y") ? noun.substring(0, noun.length() - 1) + "ies" : noun + "s";
        return n + " " + (n == 1 ? noun : plural);
    }
}
