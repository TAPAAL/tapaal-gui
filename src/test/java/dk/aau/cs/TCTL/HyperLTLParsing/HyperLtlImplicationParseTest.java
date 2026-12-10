package dk.aau.cs.TCTL.HyperLTLParsing;

import dk.aau.cs.TCTL.TCTLAbstractPathProperty;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The HyperLTL query text has -> and <-> (as the XML query loaders do: written with or, and and not), and a
 * syntax error inside a quantifier is reported where it is, not at the quantifier.
 */
class HyperLtlImplicationParseTest {

    @Test
    void implicationIsNotLeftOrRight() throws Exception {
        TCTLAbstractPathProperty q = TAPAALHyperLTLQueryParser.parse("A x (A y (G (x.T.P = y.T.P) -> G (x.T.Q = y.T.Q)))");
        assertEquals(
            TAPAALHyperLTLQueryParser.parse("A x (A y (!(G (x.T.P = y.T.P)) or G (x.T.Q = y.T.Q)))").toString(),
            q.toString());
    }

    @Test
    void equivalenceIsBothOrNeither() throws Exception {
        TCTLAbstractPathProperty q = TAPAALHyperLTLQueryParser.parse("A x (E y (F x.T.P = 1 <-> F y.T.P = 1))");
        assertEquals(
            TAPAALHyperLTLQueryParser.parse("A x (E y ((F x.T.P = 1 and F y.T.P = 1) or (!(F x.T.P = 1) and !(F y.T.P = 1))))").toString(),
            q.toString());
    }

    @Test
    void implicationBindsWeakestAndToTheRight() throws Exception {
        assertEquals(
            TAPAALHyperLTLQueryParser.parse("A x (x.T.P = 1 or x.T.Q = 1 -> (x.T.R = 1 -> x.T.S = 1))").toString(),
            TAPAALHyperLTLQueryParser.parse("A x (x.T.P = 1 or x.T.Q = 1 -> x.T.R = 1 -> x.T.S = 1)").toString());
        assertEquals(
            TAPAALHyperLTLQueryParser.parse("A x (!(x.T.P = 1 or x.T.Q = 1) or x.T.R = 1)").toString(),
            TAPAALHyperLTLQueryParser.parse("A x (x.T.P = 1 or x.T.Q = 1 -> x.T.R = 1)").toString());
    }

    @Test
    void parenthesesAndNegativeNumbersStillParse() throws Exception {
        assertDoesNotThrow(() -> TAPAALHyperLTLQueryParser.parse("A x ((x.T.P = 1 -> x.T.Q = 1) and x.T.R <-1)"));
        assertDoesNotThrow(() -> TAPAALHyperLTLQueryParser.parse("A x (E y (x.T.P - y.T.P >= 0))"));
    }

    @Test
    void aSyntaxErrorIsReportedWhereItIs() {
        ParseException e = assertThrows(ParseException.class,
            () -> TAPAALHyperLTLQueryParser.parse("A x (A y (G (x.T.P = y.T.P) => G (x.T.Q = y.T.Q)))"));
        assertNotNull(e.currentToken, e.getMessage());
        // the token after the last good one is the bad one: "=" of "=>", in column 29, not the second A in column 6
        assertEquals(29, e.currentToken.next.beginColumn, e.getMessage());
    }
}
