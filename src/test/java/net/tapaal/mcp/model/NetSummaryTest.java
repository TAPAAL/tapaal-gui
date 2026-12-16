package net.tapaal.mcp.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Headless: the nets are built from the model classes (see {@link TestNets}). */
class NetSummaryTest {

    static final String INTRO_EXAMPLE = """
        Type: timed-arc Petri net
        Components (1):
          c1 IntroExample  8 places, 5 transitions, 13 arcs
        Queries (1):
          q28 "Target Reachable"  EF IntroExample.Target = 1  (verifydtapn)

        Component c1 IntroExample
        Places (8):
          p2 Start   tokens 1
          p3 P1
          p4 P2      inv <= 5
          p5 P3
          p6 P4
          p7 P5
          p8 P6
          p9 Target
        Transitions (5):
          t10 T0
          t11 T1
          t12 T2
          t13 T3
          t14 T4  urgent
        Arcs (13):
          a15 input      Start -> T0  [2,4]
          a16 input      P2 -> T1  [2,6]
          a17 input      P3 -> T2  [2,5]
          a18 input      P4 -> T2  [1,3]
          a19 input      P5 -> T4  weight 2
          a20 input      P6 -> T4
          a21 output     T0 -> P1
          a22 output     T0 -> P2
          a23 output     T1 -> P3
          a24 output     T1 -> P4
          a25 output     T2 -> P5  weight 3
          a26 output     T4 -> Target
          a27 transport  P1 -> T3 -> P6  [4,7]
        """;

    @Test
    void introExampleModel() throws Exception {
        NetDocument doc = TestNets.introExample();
        assertEquals(INTRO_EXAMPLE, NetSummary.model(doc, new TestNets.SequentialIds(doc)));
    }

    @Test
    void sharedPlacesAndTransitionsAndTokenAges() {
        NetDocument doc = TestNets.sharedExample();
        assertEquals("""
            Type: timed-arc Petri net
            Components (2):
              c1 Sender    3 places, 2 transitions, 3 arcs
              c2 Receiver  2 places, 1 transition, 1 arc
            Shared places (1):
              p4 Medium  inv < 3  used in Sender, Receiver
            Shared transitions (1):
              s14 Send  used in Sender (t6), Receiver (t12)

            Component c1 Sender
            Places (3):
              p3 Buf
              p4 Medium  shared  inv < 3
              p5 Ready   tokens 3 (2 age 0, 1 age 1.5)
            Transitions (2):
              t6 Send  shared s14
              t7 T1
            Arcs (3):
              a8  input   Ready -> T1  [0,2]
              a9  output  Send -> Buf
              a10 output  T1 -> Medium

            Component c2 Receiver
            Places (2):
              p11 Buf
              p4  Medium  shared  inv < 3
            Transitions (1):
              t12 Send  shared s14
            Arcs (1):
              a13 input  Buf -> Send
            """, NetSummary.model(doc, new TestNets.SequentialIds(doc)));
    }

    @Test
    void coloredNet() throws Exception {
        NetDocument doc = TestNets.coloredExample();
        assertEquals("""
            Type: colored Petri net
            Components (1):
              c1 Router  2 places, 1 transition, 2 arcs
            Color types (1):
              Packet = {a, b}
            Variables: x in Packet

            Component c1 Router
            Places (2):
              p2 In   type Packet  tokens 2'a + 1'b
              p3 Out  type Packet
            Transitions (1):
              t4 Move  guard x = a
            Arcs (2):
              a5 input   In -> Move  expr 1'x
              a6 output  Move -> Out  expr 1'x
            """, NetSummary.model(doc, new TestNets.SequentialIds(doc)));
    }

    @Test
    void bigNetsListOnlyTheDocumentLevel() throws Exception {
        NetDocument doc = TestNets.introExample();
        var net = doc.components().get(0);
        for (int i = 0; i < NetSummary.DETAIL_LIMIT; i++) {
            net.add(new dk.aau.cs.model.tapn.LocalTimedPlace("Extra" + i));
        }
        String text = NetSummary.model(doc, new TestNets.SequentialIds(doc));
        assertFalse(text.contains("Places ("), text);
        assertTrue(text.endsWith("\nThe net has 176 places, transitions and arcs; call getComponent for the elements of a component.\n"), text);
    }

    @Test
    void simulationModeIsStated() throws Exception {
        NetDocument built = TestNets.introExample();
        NetDocument doc = new NetDocument(built.name(), built.network(), built.templates(), built.queries(), built.lens(),
            built.network().marking());
        assertTrue(NetSummary.document(doc, new TestNets.SequentialIds(doc))
            .startsWith("Type: timed-arc Petri net\nSimulation mode: markings are the current simulation state.\n"));
    }
}
