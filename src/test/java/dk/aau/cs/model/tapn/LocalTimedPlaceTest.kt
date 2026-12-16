package dk.aau.cs.model.tapn

import dk.aau.cs.model.CPN.Color
import dk.aau.cs.model.CPN.ColorType
import dk.aau.cs.util.RequireException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal

class TimedPlaceTest {

    @Test
    fun `A new Place has default ColorType`() {

        val place = LocalTimedPlace("test")

        assertEquals(ColorType.COLORTYPE_DOT, place.colorType)
        place.colorType


    }

    @Test
    fun `Can add token to Place`() {
        val place = LocalTimedPlace("test")
        with(place) {
            setCurrentMarking(LocalTimedMarking())
            addTokens(5)
            assertEquals(5, tokens().size)
        }
    }

    @Test
    fun `Removing the last dot token leaves no marking expression, as in a new place`() {
        // a marking of 0'dot makes verifypn refuse the net ("Unhandled color type")
        val place = LocalTimedPlace("test")
        with(place) {
            setCurrentMarking(LocalTimedMarking())
            addTokens(2)
            assertEquals("2'dot", tokensAsExpression.toString())
            removeTokens(2)
            assertEquals(null, tokensAsExpression)
            addTokens(1)
            assertEquals("1'dot", tokensAsExpression.toString())
        }
    }

    @Test
    fun `A token added has correct Color Type`() {

        val place = LocalTimedPlace("test")
        with(place) {
            setCurrentMarking(LocalTimedMarking())
            addTokens(1)
            assertEquals(ColorType.COLORTYPE_DOT.firstColor, place.tokens().first().color)
        }

    }

    @Test
    fun `Adding tokens for non-default ColorType using wrong function overload throws exception`() {

        val place = LocalTimedPlace("test")
        with(place) {
            setCurrentMarking(LocalTimedMarking())

            val ct = ColorType("new").apply {
                val c = Color(this, 0, "fisk")
                addColor(c)
            }
            colorType = ct
            assertThrows<RequireException> {addTokens(1)  }
            assertEquals(0, tokens().size)
        }

    }

    @Test
    fun `Adding tokens for non-default ColorType`() {

        val place = LocalTimedPlace("test")
        with(place) {
            setCurrentMarking(LocalTimedMarking())

            val ct = ColorType("new").apply {
                val c = Color(this, 0, "fisk")
                addColor(c)
            }
            colorType = ct
            addToken(TimedToken(this, BigDecimal.ZERO, colorType.firstColor))
            assertEquals(1, tokens().size)

            assertEquals(ct.firstColor, tokens().first().color)
        }

    }

    @Test
    fun `Changing colorType on place with tokens`() {

        val place = LocalTimedPlace("test")
        with(place) {
            setCurrentMarking(LocalTimedMarking())

            addToken(TimedToken(this, BigDecimal.ZERO, colorType.firstColor))

            val ct = ColorType("new").apply {
                val c = Color(this, 0, "fisk")
                addColor(c)
            }
            colorType = ct

            addToken(TimedToken(this, BigDecimal.ZERO, colorType.firstColor))
            assertEquals(1, tokens().size)

            assertEquals(ct.firstColor, tokens().first().color)
        }

    }

}