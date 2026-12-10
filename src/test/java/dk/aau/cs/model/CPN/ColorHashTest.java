package dk.aau.cs.model.CPN;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Vector;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Equal colors hash alike, also when one of them was copied with its color type (as copied expressions are). */
class ColorHashTest {

    private static ColorType type(String name, String... colors) {
        ColorType type = new ColorType(name);
        type.addColors(List.of(colors));
        return type;
    }

    @Test
    void aCopiedColorHashesLikeTheOriginal() {
        Color red = type("Light", "red", "green").getColorByName("red");
        Color copy = red.deepCopy();
        assertEquals(red, copy);
        assertEquals(red.hashCode(), copy.hashCode());
    }

    @Test
    void aCopiedProductColorHashesLikeTheOriginal() {
        ProductType pair = new ProductType("Pair");
        ColorType light = type("Light", "red", "green");
        ColorType id = type("Id", "a", "b");
        pair.addType(light);
        pair.addType(id);
        Color redA = pair.getColor(new Vector<>(List.of(light.getColorByName("red"), id.getColorByName("a"))));

        Color copy = redA.deepCopy();
        assertEquals(redA, copy);
        assertEquals(redA.hashCode(), copy.hashCode());

        // taking the copied color from a multiset holding the original leaves nothing
        ColorMultiset tokens = new ColorMultiset(pair, 1, List.of(redA), new Vector<>());
        tokens.sub(copy, 1);
        assertEquals(0, (int) tokens.get(redA));
    }
}
