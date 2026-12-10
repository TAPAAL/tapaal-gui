package dk.aau.cs.verification.observations.expressions;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A copied observation keeps the parentheses the user wrote. */
class ObsOperatorCopyTest {

    @Test
    void aCopyKeepsTheWrittenParentheses() {
        ObsAdd sum = new ObsAdd(new ObsConstant(1), new ObsConstant(2));
        sum.hadParentheses(true);
        assertEquals(sum.toString(), sum.deepCopy().toString());
    }
}
