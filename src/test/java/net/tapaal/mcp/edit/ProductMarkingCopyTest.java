package net.tapaal.mcp.edit;

import dk.aau.cs.model.CPN.ColorMultiset;
import dk.aau.cs.model.CPN.Expressions.ArcExpression;
import dk.aau.cs.model.tapn.LocalTimedPlace;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.verification.TAPNComposer;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolResult;
import org.junit.jupiter.api.Test;
import pipe.gui.MessengerImpl;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.dataLayer.DataLayer;
import pipe.gui.petrinet.graphicElements.tapn.TimedPlaceComponent;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Copying a component of a stochastic colored net whose place is marked with {@code 1'S.all} of a product type S,
 * and verifying (composing) the net afterwards. Headless.
 */
class ProductMarkingCopyTest {

    private static final String NET = """
        <?xml version="1.0" encoding="UTF-8" standalone="no"?>
        <pnml xmlns="http://www.informatik.hu-berlin.de/top/pnml/ptNetb">
          <declaration><structure><declarations>
            <namedsort id="dot" name="dot"><dot/></namedsort>
            <namedsort id="A" name="A"><finiteintrange end="3" start="1"/></namedsort>
            <namedsort id="B" name="B"><cyclicenumeration><feconstant id="L" name="B"/><feconstant id="R" name="B"/></cyclicenumeration></namedsort>
            <namedsort id="S" name="S"><productsort><usersort declaration="A"/><usersort declaration="B"/></productsort></namedsort>
            <variabledecl id="a" name="a"><usersort declaration="A"/></variabledecl>
            <variabledecl id="b" name="b"><usersort declaration="B"/></variabledecl>
          </declarations></structure></declaration>
          <net active="true" id="C" type="P/T net">
            <place displayName="true" id="P" initialMarking="0" invariant="&lt; inf" name="P" nameOffsetX="0" nameOffsetY="0" positionX="90" positionY="90">
              <type><text>S</text><structure><usersort declaration="S"/></structure></type>
              <hlinitialMarking><text>1'S.all</text><structure><add><subterm><numberof>
                <subterm><numberconstant value="1"><positive/></numberconstant></subterm>
                <subterm><all><usersort declaration="S"/></all></subterm>
              </numberof></subterm></add></structure></hlinitialMarking>
            </place>
            <transition angle="0" displayName="true" distribution="constant" firingMode="Random" id="T" infiniteServer="false" name="T" nameOffsetX="0" nameOffsetY="0" player="0" positionX="270" positionY="90" priority="0" urgent="false" value="1.0" weight="1.0"/>
            <arc id="A0" inscription="[0,inf)" nameOffsetX="0" nameOffsetY="0" source="P" target="T" type="timed" weight="1">
              <hlinscription><text>1'(a, b)</text><structure><numberof>
                <subterm><numberconstant value="1"><positive/></numberconstant></subterm>
                <subterm><tuple><subterm><variable refvariable="a"/></subterm><subterm><variable refvariable="b"/></subterm></tuple></subterm>
              </numberof></structure></hlinscription>
            </arc>
          </net>
          <feature isColored="true" isGame="false" isStochastic="true" isTimed="true"/>
        </pnml>
        """;

    private static PetriNetTab load() throws Exception {
        return TestTabs.onEdt(() -> PetriNetTab.createNewTabFromInputStream(
            new ByteArrayInputStream(NET.getBytes(StandardCharsets.UTF_8)), "product.tapn", false));
    }

    @SuppressWarnings("unchecked")
    private static ToolResult call(PetriNetTab tab, String tool, String json) throws Exception {
        return ToolCatalog.build(TestTabs.workspace(tab)).get(tool).handler().call((Map<String, Object>) Json.parse(json));
    }

    private static ToolResult edit(PetriNetTab tab, String operations) throws Exception {
        return call(tab, "editNet", "{\"operations\": " + operations + "}");
    }

    /** The marking of P, evaluated as verification does, as sorted "color=count" entries. */
    private static java.util.List<String> marking(PetriNetTab tab, TimedArcPetriNet component) {
        ColorMultiset multiset = component.getPlaceByName("P").getTokensAsExpression().eval(tab.network().getContext());
        return multiset.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).sorted().toList();
    }

    /** What verification does first (RunVerificationBase, Animator): every component is in the network, and the composer copies them. */
    private static void composes(PetriNetTab tab) {
        for (TimedArcPetriNet net : tab.getGuiModels().keySet()) {
            assertSame(tab.network(), net.parentNetwork(), net.name());
            for (TimedPlace place : net.places()) {
                if (place instanceof LocalTimedPlace local) assertSame(net, local.model(), place.name());
            }
        }
        TAPNComposer composer = new TAPNComposer(new MessengerImpl(), tab.getGuiModels(), tab.getLens(), false, true);
        assertNotNull(composer.transformModel(tab.network()).value1());
    }

    @Test
    void aCopiedComponentKeepsTheProductAllMarking() throws Exception {
        PetriNetTab tab = load();
        TestTabs.runOnEdt(() -> {
            Template original = tab.allTemplates().iterator().next();
            var before = marking(tab, original.model());
            assertEquals(6, before.size(), before.toString());

            Template copy = original.copy();
            assertEquals(before, marking(tab, copy.model()));
        });
    }

    @Test
    void copyComponentWorksAndTheNetStillComposes() throws Exception {
        PetriNetTab tab = load();
        TestTabs.runOnEdt(() -> {
            var before = marking(tab, tab.network().getTAPNByName("C"));
            ToolResult result = edit(tab, "[{\"op\": \"copyComponent\", \"target\": \"C\", \"name\": \"D\"}]");
            assertFalse(result.isError(), result.text());
            assertEquals(before, marking(tab, tab.network().getTAPNByName("D")));
            composes(tab);

            // a call that fails after the copy is aborted: the copy is taken back, and the net still composes
            ToolResult failed = edit(tab, "[{\"op\": \"copyComponent\", \"target\": \"C\", \"name\": \"E\"}, {\"op\": \"delete\", \"target\": \"Nothing\"}]");
            assertTrue(failed.isError(), failed.text());
            assertNull(tab.network().getTAPNByName("E"));
            composes(tab);

            tab.getUndoManager().undo();
            assertNull(tab.network().getTAPNByName("D"));
            composes(tab);
            tab.getUndoManager().redo();
            assertNotNull(tab.network().getTAPNByName("D"));
            composes(tab);

            assertFalse(edit(tab, "[{\"op\": \"delete\", \"target\": \"D\"}]").isError());
            composes(tab);
            tab.getUndoManager().undo();
            composes(tab);
        });
    }

    @Test
    void theTokenDisplayFallsBackToTheMarkingWithoutAges() throws Exception {
        PetriNetTab tab = load();
        TestTabs.runOnEdt(() -> {
            TimedArcPetriNet component = tab.network().getTAPNByName("C");
            DataLayer guiModel = tab.getGuiModels().get(component);
            TimedPlaceComponent shown = (TimedPlaceComponent) guiModel.getPlaces()[0];

            // a component that is not in a network, as while it is copied: no context to evaluate the marking in
            TimedArcPetriNet detached = component.copy();
            assertNull(detached.parentNetwork());
            TimedPlaceComponent copy = assertDoesNotThrow(() -> shown.copy(detached));
            assertTrue(copy.getNameLabel().getText().contains("1'S.all"), copy.getNameLabel().getText());

            // a marking that cannot be evaluated is shown as its text
            ArcExpression broken = new ArcExpression() {
                final ArcExpression text = component.getPlaceByName("P").getTokensAsExpression();
                @Override public ColorMultiset eval(dk.aau.cs.model.CPN.Expressions.ExpressionContext context) { throw new IllegalStateException("cannot evaluate"); }
                @Override public ArcExpression replace(dk.aau.cs.model.CPN.Expressions.Expression a, dk.aau.cs.model.CPN.Expressions.Expression b, boolean all) { return this; }
                @Override public ArcExpression replace(dk.aau.cs.model.CPN.Expressions.Expression a, dk.aau.cs.model.CPN.Expressions.Expression b) { return this; }
                @Override public ArcExpression copy() { return this; }
                @Override public ArcExpression deepCopy() { return this; }
                @Override public boolean containsPlaceHolder() { return false; }
                @Override public dk.aau.cs.model.CPN.Expressions.Expression findFirstPlaceHolder() { return null; }
                @Override public void getValues(dk.aau.cs.model.CPN.ExpressionSupport.ExprValues values) {}
                @Override public void getVariables(java.util.Set<dk.aau.cs.model.CPN.Variable> variables) {}
                @Override public Integer weight() { return 1; }
                @Override public boolean containsColor(dk.aau.cs.model.CPN.Color color) { return false; }
                @Override public ArcExpression getExprWithNewColorType(dk.aau.cs.model.CPN.ColorType ct) { return this; }
                @Override public ArcExpression getExprConverted(dk.aau.cs.model.CPN.ColorType a, dk.aau.cs.model.CPN.ColorType b) { return this; }
                @Override public String toString() { return "Broken(" + text + ")"; }
            };
            shown.underlyingPlace().setTokenExpression(broken);
            assertDoesNotThrow(() -> shown.update(true));
            assertTrue(shown.getNameLabel().getText().contains("Broken(1'S.all)"), shown.getNameLabel().getText());
        });
    }
}
