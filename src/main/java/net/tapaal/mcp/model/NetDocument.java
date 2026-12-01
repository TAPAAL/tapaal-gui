package net.tapaal.mcp.model;

import dk.aau.cs.io.LoadedModel;
import dk.aau.cs.io.TimedArcPetriNetNetworkWriter;
import dk.aau.cs.model.tapn.NetworkMarking;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import net.tapaal.gui.petrinet.TAPNLens;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import pipe.gui.petrinet.PetriNetTab;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * What a TAPAAL tab holds, independent of Swing: the network, its components (as templates, active or not),
 * the queries, the lens and the tab name. Build it on the EDT when it comes from a tab.
 */
public final class NetDocument {
    private final String name;
    private final TimedArcPetriNetNetwork network;
    private final List<Template> templates;
    private final List<TAPNQuery> queries;
    private final TAPNLens lens;
    private final NetworkMarking initialMarking;

    /**
     * @param initialMarking the initial marking when the tab is in simulation mode (the network then holds the
     *                       current simulation marking); null in editor mode
     */
    public NetDocument(String name, TimedArcPetriNetNetwork network, List<Template> templates, List<TAPNQuery> queries,
                       TAPNLens lens, NetworkMarking initialMarking) {
        this.name = name;
        this.network = network;
        this.templates = List.copyOf(templates);
        this.queries = List.copyOf(queries);
        this.lens = lens;
        this.initialMarking = initialMarking;
    }

    public static NetDocument fromTab(PetriNetTab tab) {
        List<Template> templates = new ArrayList<>();
        tab.allTemplates().forEach(templates::add);
        List<TAPNQuery> queries = new ArrayList<>();
        tab.queries().forEach(queries::add);
        NetworkMarking initial = tab.isInAnimationMode() && tab.getAnimator() != null ? tab.getAnimator().getInitialMarking() : null;
        return new NetDocument(tab.getTabTitle(), tab.network(), templates, queries, tab.lens, initial);
    }

    public static NetDocument fromLoadedModel(String name, LoadedModel model) {
        return new NetDocument(name, model.network(), new ArrayList<>(model.templates()), new ArrayList<>(model.queries()), model.getLens(), null);
    }

    public String name() { return name; }
    public TimedArcPetriNetNetwork network() { return network; }
    public List<Template> templates() { return templates; }
    public List<TAPNQuery> queries() { return queries; }
    public TAPNLens lens() { return lens; }

    /** True when the tab is in simulation mode, so markings are the current simulation state. */
    public boolean inSimulation() { return initialMarking != null; }

    /** The initial marking in simulation mode (the network then holds the current simulation marking); null in editor mode. */
    public NetworkMarking initialMarking() { return initialMarking; }

    /** All components in the order the user sees them, active or not. */
    public List<TimedArcPetriNet> components() {
        List<TimedArcPetriNet> result = new ArrayList<>();
        for (Template t : templates) result.add(t.model());
        return result;
    }

    /** The document as TAPAAL saves it (.tapn XML, with uids). In simulation mode the initial marking is written, as when saving. */
    public String toXml() throws Exception {
        NetworkMarking current = null;
        if (initialMarking != null) {
            current = network.marking();
            network.setMarking(initialMarking);
        }
        try {
            var writer = new TimedArcPetriNetNetworkWriter(network, templates, queries, network.constants(), lens);
            writer.setWriteUids(true);
            return writer.savePNML().toString(StandardCharsets.UTF_8);
        } finally {
            if (current != null) network.setMarking(current);
        }
    }

    /** The {@code <net>} element of one component, cut from {@link #toXml()}. */
    public String componentXml(TimedArcPetriNet component) throws Exception {
        var factory = DocumentBuilderFactory.newInstance();
        Document xml = factory.newDocumentBuilder().parse(new InputSource(new StringReader(toXml())));
        NodeList nets = xml.getElementsByTagName("net");
        for (int i = 0; i < nets.getLength(); i++) {
            Element net = (Element) nets.item(i);
            if (component.name().equals(net.getAttribute("id"))) {
                var transformer = TransformerFactory.newInstance().newTransformer();
                transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
                transformer.setOutputProperty(OutputKeys.INDENT, "yes");
                transformer.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "2");
                StringWriter out = new StringWriter();
                transformer.transform(new DOMSource(net), new StreamResult(out));
                return out.toString().strip();
            }
        }
        throw new IllegalStateException("component " + component.name() + " is missing in the saved XML");
    }
}
