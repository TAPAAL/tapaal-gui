package dk.aau.cs.TCTL.SMCParsing;

import dk.aau.cs.TCTL.TCTLAbstractPathProperty;
import dk.aau.cs.TCTL.visitors.HasDeadlockVisitor;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** The SMC query grammar knows deadlock: it was parsed as a transition named deadlock, saved so, and not loaded again. */
class SmcDeadlockParseTest {

    @Test
    void deadlockIsTheDeadlockProposition() throws Exception {
        TCTLAbstractPathProperty property = TAPAALSMCQueryParser.parse("F deadlock");
        assertTrue(new HasDeadlockVisitor().hasDeadLock(property), property.toString());
    }
}
