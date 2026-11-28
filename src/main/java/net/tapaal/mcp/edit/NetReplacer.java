package net.tapaal.mcp.edit;

import dk.aau.cs.io.LoadedModel;
import dk.aau.cs.io.TapnXmlLoader;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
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
import pipe.gui.petrinet.PetriNetTab;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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
        raiseNextUid(root, tab.network().nextUid());
        LoadedModel loaded = load(root.getOwnerDocument());
        TAPNLens lens = loaded.getLens();
        if (!sameLens(lens, tab.lens)) {
            throw new ToolException("The XML is a " + NetSummary.netType(lens) + " but the open net is a " + NetSummary.netType(tab.lens)
                + "; ask the user to open it as a new net.");
        }
        install(tx, loaded, new ArrayList<>(loaded.queries()));

        var network = tab.network();
        tx.changed("Replaced the whole net: " + count(network.allTemplates().size(), "component") + ", "
            + count(network.sharedPlaces().size(), "shared place") + ", " + count(network.sharedTransitions().size(), "shared transition") + ", "
            + count(network.constants().size(), "constant") + ", " + count(sizeOf(tab.queries()), "query") + ".");
        for (String message : loaded.getMessages()) {
            tx.changed("Warning from reading the XML: " + message.strip().replaceAll("\\s*\\n\\s*", " "));
        }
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

        Map<String, Element> outside = new HashMap<>();
        collectUids(full.getDocumentElement(), oldNet, outside);
        List<String> reassigned = new ArrayList<>();
        keepUnclashedUids(imported, outside, reassigned);
        full.getDocumentElement().replaceChild(imported, oldNet);

        LoadedModel loaded = load(full);
        // Queries come back from the loader with their uids; a query it could not read stays as it was.
        Map<String, TAPNQuery> loadedQueries = new HashMap<>();
        for (TAPNQuery q : loaded.queries()) loadedQueries.put(q.getUid(), q);
        List<TAPNQuery> queries = new ArrayList<>();
        for (TAPNQuery q : current.queries()) queries.add(loadedQueries.getOrDefault(q.getUid(), q));
        install(tx, loaded, queries);

        TimedArcPetriNet replaced = tx.tab().network().getTAPNByName(name);
        tx.changed("Replaced component " + componentUid + " " + name + ": " + count(replaced.places().size(), "place") + ", "
            + count(replaced.transitions().size(), "transition") + ", "
            + count(sizeOf(replaced.inputArcs()) + sizeOf(replaced.outputArcs()) + sizeOf(replaced.inhibitorArcs()) + sizeOf(replaced.transportArcs()), "arc") + ".");
        if (!reassigned.isEmpty()) {
            tx.changed("New uids for " + reassigned.size() + (reassigned.size() == 1 ? " element whose uid belongs" : " elements whose uids belong")
                + " to another element: " + String.join(", ", reassigned) + ".");
        }
    }

    private static void install(EditTransaction tx, LoadedModel loaded, List<TAPNQuery> queries) {
        PetriNetTab tab = tx.tab();
        var after = new ReplaceNetCommand.State(loaded.network().content(), new ArrayList<>(loaded.templates()), queries);
        ReplaceNetCommand command = new ReplaceNetCommand(tab, after);
        command.redo();
        tx.record(command);
        tab.network().setNextUid(loaded.network().nextUid());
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
            loaded = new TapnXmlLoader().load(new ByteArrayInputStream(bytes.toByteArray()));
        } catch (Exception e) {
            String message = e.getMessage() == null || e.getMessage().isBlank() ? e.getClass().getSimpleName() : e.getMessage().strip();
            throw new ToolException("TAPAAL could not read the XML: " + message);
        }
        if (loaded == null) throw new ToolException("TAPAAL could not read the XML.");
        return loaded;
    }

    /** Sets the document's uid counter to at least {@code current}, so uids given while loading are not reused. */
    private static void raiseNextUid(Element root, int current) {
        String saved = root.getAttribute("nextUid");
        int value = saved.matches("[0-9]{1,9}") ? Integer.parseInt(saved) : 0;
        root.setAttribute("nextUid", String.valueOf(Math.max(value, current)));
    }

    /** Uid → element holding it, in {@code node}'s subtree except {@code skip}'s. */
    private static void collectUids(Element node, Element skip, Map<String, Element> uids) {
        if (node == skip) return;
        if (!node.getAttribute("uid").isEmpty()) uids.putIfAbsent(node.getAttribute("uid"), node);
        for (Element child : children(node, null)) collectUids(child, skip, uids);
    }

    /**
     * Removes uids in the new component that another element of the document holds (the element then gets a fresh
     * one). A place may carry a shared place's uid only under that shared place's name.
     */
    private static void keepUnclashedUids(Element node, Map<String, Element> outside, List<String> reassigned) throws ToolException {
        for (Element child : children(node, null)) {
            String uid = child.getAttribute("uid");
            Element holder = uid.isEmpty() ? null : outside.get(uid);
            if (holder != null) {
                String name = nameOf(child);
                if ("place".equals(child.getTagName()) && "shared-place".equals(holder.getTagName())) {
                    if (!nameOf(holder).equals(name)) {
                        throw new ToolException("Place `" + name + "` has uid " + uid + ", the uid of shared place `" + nameOf(holder)
                            + "`. A component uses a shared place under the shared place's name; for a new place, leave out its uid.");
                    }
                } else {
                    child.removeAttribute("uid");
                    reassigned.add(uid + (name.isEmpty() ? "" : " (" + name + ")"));
                }
            }
            keepUnclashedUids(child, outside, reassigned);
        }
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
