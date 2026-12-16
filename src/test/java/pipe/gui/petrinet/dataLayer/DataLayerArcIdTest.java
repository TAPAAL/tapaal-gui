package pipe.gui.petrinet.dataLayer;

import dk.aau.cs.io.LoadedModel;
import dk.aau.cs.io.TapnXmlLoader;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.graphicElements.Arc;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class DataLayerArcIdTest {

    @Test
    void generatedArcIdIsUnusedByEveryArc() throws Exception {
        LoadedModel model = new TapnXmlLoader().load(new File("src/main/resources/Example nets/intro-example.tapn"));
        DataLayer guiModel = model.templates().iterator().next().guiModel();
        List<Arc> arcs = new ArrayList<>(Arrays.asList(guiModel.getArcs()));
        assertTrue(arcs.size() >= 3);

        // A<n+1> before A<n>, followed by other arcs: the old loop bumped to A<n+1> at the second arc,
        // then accepted it because the later arcs did not match, clashing with the first arc.
        int n = arcs.size();
        arcs.get(0).setId("A" + (n + 1));
        arcs.get(1).setId("A" + n);
        arcs.get(2).setId("X");
        Set<String> used = new HashSet<>();
        for (Arc arc : arcs) used.add(arc.getId());

        String id = DataLayer.nextArcId(arcs);
        assertFalse(used.contains(id), id + " is already used");
        assertEquals("A" + (n + 2), id);
    }

    @Test
    void firstArcIdIsA0() {
        assertEquals("A0", DataLayer.nextArcId(List.of()));
    }
}
