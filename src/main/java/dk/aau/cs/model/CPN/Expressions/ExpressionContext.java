package dk.aau.cs.model.CPN.Expressions;

import dk.aau.cs.model.CPN.Color;
import dk.aau.cs.model.CPN.ColorType;
import dk.aau.cs.model.CPN.ProductType;

import java.util.Map;
import java.util.Vector;

public class ExpressionContext {
    public final Map<String, Color> binding;
    public final Map<String, ColorType> colorTypes;

   public ExpressionContext(Map<String, Color> binding, Map<String, ColorType> colorTypes) {
       this.binding = binding;
       this.colorTypes = colorTypes;
   }

    /** The product type named like {@code own} (a tuple's own type) when its constituents are {@code types};
     *  otherwise the first product type of these constituents. Two product types can have the same constituents
     *  (Pos = A x A and Pair = A x A), and then the first one found need not be the tuple's. */
    public ProductType findProductColorType(Vector<ColorType> types, ColorType own) {
        if (own instanceof ProductType && colorTypes.get(own.getName()) instanceof ProductType pt && hasConstituents(pt, types)) {
            return pt;
        }
        return findProductColorType(types);
    }

    private static boolean hasConstituents(ProductType pt, Vector<ColorType> types) {
        if (pt.getColorTypes().size() != types.size()) return false;
        for (int i = 0; i < types.size(); ++i) {
            if (!pt.getColorTypes().get(i).getName().equals(types.get(i).getName())) return false;
        }
        return true;
    }

    public ProductType findProductColorType(Vector<ColorType> types) {
        for (ColorType ct : colorTypes.values()) {
            if (ct instanceof ProductType) {
                if (((ProductType)ct).getColorTypes().size() != types.size()) {
                    continue;
                }

                ProductType pt = (ProductType) ct;
                boolean allMatch = true;
                for (int i = 0; i < types.size(); ++i) {
                    if (!pt.getColorTypes().get(i).getName().equals(types.get(i).getName())) {
                        allMatch = false;
                        break;
                    }
                }

                if (allMatch) {
                    return pt;
                }
            }
        }

        return null;
    }
}
