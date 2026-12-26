package dk.aau.cs.model.CPN;

import dk.aau.cs.model.CPN.Expressions.ColorExpression;
import dk.aau.cs.model.CPN.Expressions.TupleExpression;

import java.util.HashMap;
import java.util.Vector;

public class ProductType extends ColorType {

    private Vector<ColorType> constituents = new Vector<>();
    private final String name;
    private final HashMap<Vector<Color>, Color> colorCache = new HashMap<>();

    @Override
    public Integer size() {
        return constituents.size();
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof ProductType))
            return false;
        ProductType object = (ProductType) o;

        if (!object.name.equals(this.name))
            return false;

        if(!object.size().equals(size())){
            return false;
        }
        for(int i = 0; i < constituents.size(); i++){
            if(!constituents.get(i).equals(object.constituents.get(i))){
                return false;
            }
        }
        return true;
    }

    public ProductType(String name) {
        super(name);
        this.name = name;
    }

    public boolean contains(ColorType colorType){
        for (ColorType ct : constituents){
            if(ct.equals(colorType)){
                return true;
            }
        }
        return false;
    }
    public Vector<ColorType> getColorTypes() { return constituents; }

    public void addType(ColorType colortype) {
        constituents.add(colortype);
    }

    //Adding colors to product-types no longer makes sense.
    public void addColor(String colorName) {
        assert(false);
    }

    public String toString() {
        StringBuilder out = new StringBuilder("<html>" + name + "<b> is </b> &lt;");
        for (ColorType element : constituents) {
            out.append(element.getName()).append(", ");
        }
        out = new StringBuilder(out.substring(0, out.length() - 2));
        out.append("&gt; </html>");
        return out.toString();
    }

    private int getConstituentCombinationSize(){
        int result = 1;
        for (ColorType ct : constituents) {
            result *= ct.size();
        }
        return result;
    }

    @Override
    public boolean contains(Color color){
        Vector<Color> tupleColors = color.getTuple();
        if(tupleColors != null) {
            if(constituents.size() == tupleColors.size()) {
                //Are the colors in a tuple color ordered correctly?
                //maybe do more coarse check
                for(int i = 0; i < constituents.size(); i++) {
                    if(!constituents.elementAt(i).contains(tupleColors.elementAt(i))){
                        return false;
                    }
                }
                return true;
            }
        } else {
            for(ColorType ct : constituents) {
                if (ct.contains(color)) {
                    return true;
                }
            }
        }
        return false;
    }


    @Override
    public Vector<Color> getColors(){

        if (getConstituentCombinationSize() != colorCache.size()) {
            Vector<Vector<Color>> tupleColors = new Vector<>();
            for (ColorType ct : constituents) {
                if (tupleColors.isEmpty()) {
                    for (Color color : ct.getColors()) {
                        Vector<Color> tupleColor = new Vector<>();
                        tupleColor.add(color);
                        tupleColors.add(tupleColor);
                    }
                } else {
                    Vector<Vector<Color>> newTupleColors = new Vector<>();
                    for (Color color : ct.getColors()) {
                        for (Vector<Color> tupleColor : tupleColors) {
                            Vector<Color> newTupleColor = new Vector<>(tupleColor);
                            newTupleColor.add(color);
                            newTupleColors.add(newTupleColor);
                        }
                    }
                    tupleColors = newTupleColors;
                }

            }

            for (Vector<Color> tupleColor : tupleColors) {
                colorCache.putIfAbsent(tupleColor, new Color(this, 0, tupleColor));
            }
        }

        return new Vector<>(colorCache.values());
    }

    public boolean containsTypes(Vector<ColorType> colorTypes) {
        if (constituents.equals(colorTypes)) return true;

        for (ColorType constituent : constituents) {
            boolean containsType = false;
            for (ColorType ct : colorTypes) {
                if (constituent.getName().equals(ct.getName())) {
                    containsType = true;
                    break;
                }
            }
            if (!containsType) return false;
        }
        return true;
    }

    @Override
    public ProductType copy() {
        ProductType copy = new ProductType(name);
        constituents.forEach(copy::addType);
        return copy;
    }

    /** Whether both types consist of types with the same names in the same order. */
    public boolean hasSameConstituentNames(ProductType other) {
        if (constituents.size() != other.constituents.size()) return false;

        for (int i = 0; i < constituents.size(); ++i) {
            if (!constituents.get(i).getName().equals(other.constituents.get(i).getName())) return false;
        }
        return true;
    }

    public Color getColor(Vector<Color> colors) {
        Color result = colorCache.get(colors);
        if (result == null) {
            result = new Color(this, 0, colors);
            colorCache.put(colors, result);
        }
        return result;
    }

    @Override
    public Color getFirstColor() {
        Vector<Color> colors = new Vector<>();
        for (ColorType ct : constituents) {
            colors.add(ct.getFirstColor());
        }
        return getColor(colors);
    }

    public Vector<ColorType> getConstituents(){
        return constituents;
    }
    public void setConstituents(Vector<ColorType> constituents) {
        this.constituents = constituents;
    }

    public void replaceColorType(ColorType newColorType, ColorType oldColorType){
        boolean changed = false;
        for (ColorType ct : constituents){
            if (ct.equals(oldColorType)) {
                int index = constituents.indexOf(ct);
                constituents.set(index, newColorType);
                changed = true;
            }
        }
        
        if (changed) {
            colorCache.clear();
        }
    }

    @Override
    public ColorExpression createColorExpressionForFirstColor() {
        Vector<ColorExpression> tempVec = new Vector<>();
        for(ColorType colorType : getColorTypes()){
            tempVec.add(colorType.createColorExpressionForFirstColor());
        }
        return new TupleExpression(tempVec, this);
    }
}
