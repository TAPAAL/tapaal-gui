package net.tapaal.mcp.model;

import dk.aau.cs.TCTL.Parsing.TAPAALQueryParser;
import dk.aau.cs.io.TapnXmlLoader;
import dk.aau.cs.model.CPN.ArcExpressionParser.ArcExpressionParser;
import dk.aau.cs.model.CPN.ColorType;
import dk.aau.cs.model.CPN.GuardExpressionParser.GuardExpressionParser;
import dk.aau.cs.model.CPN.Variable;
import dk.aau.cs.model.tapn.ConstantStore;
import dk.aau.cs.model.tapn.IntBound;
import dk.aau.cs.model.tapn.IntWeight;
import dk.aau.cs.model.tapn.LocalTimedPlace;
import dk.aau.cs.model.tapn.SharedPlace;
import dk.aau.cs.model.tapn.SharedTransition;
import dk.aau.cs.model.tapn.TimeInterval;
import dk.aau.cs.model.tapn.TimeInvariant;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.model.tapn.TimedInputArc;
import dk.aau.cs.model.tapn.TimedOutputArc;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TimedToken;
import dk.aau.cs.model.tapn.TimedTransition;
import dk.aau.cs.model.tapn.TransportArc;
import dk.aau.cs.translations.ReductionOption;
import net.tapaal.gui.petrinet.TAPNLens;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.verification.TAPNQuery;

import java.io.File;
import java.math.BigDecimal;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Test nets: the shipped examples, and nets built from the model classes alone. Elements get predictable ids from
 * {@link SequentialIds}, so tests do not depend on {@link Ids}.
 */
public final class TestNets {
    private TestNets() {}

    public static NetDocument load(String exampleFile) throws Exception {
        File file = new File("src/main/resources/Example nets/" + exampleFile);
        return NetDocument.fromLoadedModel(exampleFile.replace(".tapn", ""), new TapnXmlLoader().load(file));
    }

    /** A copy of intro-example.tapn built from the model classes, so it needs no GUI. */
    public static NetDocument introExample() throws Exception {
        var network = new TimedArcPetriNetNetwork();
        var net = new TimedArcPetriNet("IntroExample");
        network.add(net);
        Map<String, TimedPlace> p = new LinkedHashMap<>();
        for (String name : List.of("Start", "P1", "P2", "P3", "P4", "P5", "P6", "Target")) {
            TimeInvariant inv = name.equals("P2") ? new TimeInvariant(true, new IntBound(5)) : TimeInvariant.LESS_THAN_INFINITY;
            var place = new LocalTimedPlace(name, inv, ColorType.COLORTYPE_DOT);
            net.add(place);
            p.put(name, place);
        }
        p.get("Start").addToken(new TimedToken(p.get("Start"), ColorType.COLORTYPE_DOT.getFirstColor()));
        Map<String, TimedTransition> t = new LinkedHashMap<>();
        for (String name : List.of("T0", "T1", "T2", "T3", "T4")) {
            var transition = new TimedTransition(name);
            net.add(transition);
            t.put(name, transition);
        }
        t.get("T4").setUrgent(true);
        net.add(new TimedInputArc(p.get("Start"), t.get("T0"), interval(2, 4)));
        net.add(new TimedInputArc(p.get("P2"), t.get("T1"), interval(2, 6)));
        net.add(new TimedInputArc(p.get("P3"), t.get("T2"), interval(2, 5)));
        net.add(new TimedInputArc(p.get("P4"), t.get("T2"), interval(1, 3)));
        net.add(new TimedInputArc(p.get("P5"), t.get("T4"), TimeInterval.ZERO_INF, new IntWeight(2), null));
        net.add(new TimedInputArc(p.get("P6"), t.get("T4"), TimeInterval.ZERO_INF));
        net.add(new TimedOutputArc(t.get("T0"), p.get("P1")));
        net.add(new TimedOutputArc(t.get("T0"), p.get("P2")));
        net.add(new TimedOutputArc(t.get("T1"), p.get("P3")));
        net.add(new TimedOutputArc(t.get("T1"), p.get("P4")));
        net.add(new TimedOutputArc(t.get("T2"), p.get("P5"), new IntWeight(3), null));
        net.add(new TimedOutputArc(t.get("T4"), p.get("Target")));
        net.add(new TransportArc(p.get("P1"), t.get("T3"), p.get("P6"), interval(4, 7)));
        var query = new TAPNQuery("Target Reachable", 3, TAPAALQueryParser.parse("EF IntroExample.Target = 1"),
            TAPNQuery.TraceOption.SOME, TAPNQuery.SearchOption.BFS, ReductionOption.VerifyDTAPN, true, true, false, true,
            TAPNQuery.HashTableSize.MB_16, TAPNQuery.ExtrapolationOption.AUTOMATIC, false);
        return new NetDocument("intro-example", network, List.of(new Template(net, null, null)), List.of(query),
            new TAPNLens(true, false, false, false), null);
    }

    /**
     * Two components Sender and Receiver, each with a local place Buf, sharing the place Medium and the transition
     * Send; Sender also has Ready (2 tokens of age 0 and 1 of age 1.5) and T1.
     */
    public static NetDocument sharedExample() {
        var network = new TimedArcPetriNetNetwork();
        var sender = new TimedArcPetriNet("Sender");
        var receiver = new TimedArcPetriNet("Receiver");
        network.add(sender);
        network.add(receiver);
        var medium = new SharedPlace("Medium", new TimeInvariant(false, new IntBound(3)));
        network.add(medium);
        var send = new SharedTransition("Send");
        network.add(send);
        for (TimedArcPetriNet c : List.of(sender, receiver)) {
            var buf = new LocalTimedPlace("Buf");
            c.add(buf);
            c.add(medium);
            var t = new TimedTransition("Send_" + c.name());
            c.add(t);
            send.makeShared(t);
            if (c == sender) c.add(new TimedOutputArc(t, buf));
            else c.add(new TimedInputArc(buf, t, TimeInterval.ZERO_INF));
        }
        var ready = new LocalTimedPlace("Ready");
        sender.add(ready);
        ready.addToken(new TimedToken(ready, ColorType.COLORTYPE_DOT.getFirstColor()));
        ready.addToken(new TimedToken(ready, ColorType.COLORTYPE_DOT.getFirstColor()));
        ready.addToken(new TimedToken(ready, new BigDecimal("1.50"), ColorType.COLORTYPE_DOT.getFirstColor()));
        var t1 = new TimedTransition("T1");
        sender.add(t1);
        sender.add(new TimedInputArc(ready, t1, interval(0, 2)));
        sender.add(new TimedOutputArc(t1, medium));
        return new NetDocument("shared", network, List.of(new Template(sender, null, null), new Template(receiver, null, null)),
            List.of(), new TAPNLens(true, false, false, false), null);
    }

    /**
     * An untimed colored net: color type Packet = {a, b}, variable x in Packet, place In with 2'a + 1'b,
     * place Out, transition Move with guard x = a, arcs In -> Move (1'x) and Move -> Out (1'x).
     */
    public static NetDocument coloredExample() throws Exception {
        var packet = new ColorType("Packet");
        packet.addColor("a");
        packet.addColor("b");
        var network = new TimedArcPetriNetNetwork(new ConstantStore(), List.of(ColorType.COLORTYPE_DOT, packet));
        network.add(new Variable("x", "x", packet));
        var net = new TimedArcPetriNet("Router");
        network.add(net);
        var in = new LocalTimedPlace("In", packet);
        var out = new LocalTimedPlace("Out", packet);
        net.add(in);
        net.add(out);
        in.addToken(new TimedToken(in, packet.getColorByName("a")));
        in.addToken(new TimedToken(in, packet.getColorByName("a")));
        in.addToken(new TimedToken(in, packet.getColorByName("b")));
        var move = new TimedTransition("Move", GuardExpressionParser.parse("x = a", network));
        net.add(move);
        net.add(new TimedInputArc(in, move, TimeInterval.ZERO_INF, ArcExpressionParser.parse("1'x", packet, network)));
        net.add(new TimedOutputArc(move, out, ArcExpressionParser.parse("1'x", packet, network)));
        return new NetDocument("colored", network, List.of(new Template(net, null, null)), List.of(),
            new TAPNLens(false, false, true, false), null);
    }

    static TimeInterval interval(int lower, int upper) {
        return new TimeInterval(true, new IntBound(lower), new IntBound(upper), true);
    }

    /**
     * Ids from one counter in document order: components, then per component its places, transitions and arcs
     * (input, output, inhibitor, transport), then shared places and transitions, then queries. Unknown elements
     * get the next number on first use.
     */
    public static final class SequentialIds implements IdSource {
        private final Map<Object, String> ids = new IdentityHashMap<>();
        private int next = 1;

        public SequentialIds(NetDocument doc) {
            for (TimedArcPetriNet c : doc.components()) of(c);
            for (TimedArcPetriNet c : doc.components()) {
                c.places().forEach(this::of);
                c.transitions().forEach(this::of);
                c.inputArcs().forEach(this::of);
                c.outputArcs().forEach(this::of);
                c.inhibitorArcs().forEach(this::of);
                c.transportArcs().forEach(this::of);
            }
            doc.network().sharedPlaces().forEach(this::of);
            doc.network().sharedTransitions().forEach(this::of);
            doc.queries().forEach(this::ofQuery);
        }

        @Override
        public String of(Object element) {
            return ids.computeIfAbsent(element, e -> prefix(e) + next++);
        }

        @Override
        public String ofQuery(TAPNQuery query) {
            return ids.computeIfAbsent(query, e -> "q" + next++);
        }

        private static String prefix(Object e) {
            if (e instanceof TimedPlace) return "p";
            if (e instanceof SharedTransition) return "s";
            if (e instanceof TimedTransition) return "t";
            if (e instanceof TimedArcPetriNet) return "c";
            if (e instanceof pipe.gui.petrinet.graphicElements.AnnotationNote) return "n";
            return "a";
        }
    }
}
