package dk.aau.cs.model.CPN.Expressions;

import dk.aau.cs.model.CPN.Color;
import dk.aau.cs.model.CPN.ColorType;
import dk.aau.cs.model.CPN.ExpressionSupport.ExprStringPosition;
import dk.aau.cs.model.CPN.ExpressionSupport.ExprValues;
import dk.aau.cs.model.CPN.ProductType;
import dk.aau.cs.model.CPN.Variable;

import java.util.*;

public class TupleExpression extends ColorExpression {
    private Vector<ColorExpression> colors;

    public Vector<ColorExpression> getColors() {
        return colors;
    }

    public TupleExpression(Vector<ColorExpression> colors) {
        this(colors, null);
    }
    // Important to set ColorType if used in ColoredTransitionGuardPanel dialog
    public TupleExpression(Vector<ColorExpression> colors, ColorType colorType) {
        super(colorType);
        this.colors = colors;
        int i = 0;
        for(ColorExpression color : colors){
            color.setParent(this);
            color.setIndex(i);
            i++;
        }
    }

    public List<Color> eval(ExpressionContext context) {
        List<Vector<Color>> tuples = new ArrayList<>();
        tuples.add(new Vector<>());
        Vector<ColorType> colorTypes = new Vector<>();

        for (ColorExpression ce : this.colors) {
            List<Color> componentColors = ce.eval(context);
            if (componentColors.isEmpty()) return Collections.emptyList();
            colorTypes.add(componentColors.get(0).getColorType());
            List<Vector<Color>> expanded = new ArrayList<>();
            for (var tuple : tuples) {
                for (Color color : componentColors) {
                    var next = new Vector<>(tuple);
                    next.add(color);
                    expanded.add(next);
                }
            }

            tuples = expanded;
        }

        var pt = context.findProductColorType(colorTypes, colorType);
        List<Color> result = new ArrayList<>();
        for (var tuple : tuples) {
            result.add(pt.getColor(tuple));
        }

        return result;
    }

    @Override
    public boolean containsColor(Color color) {
        boolean containsColor = false;
        
        for (int i = 0; i < colors.size(); ++i) {
            if (colors.get(i).containsColor(color)) {
                containsColor = true;
                break;
            }
        }

        return containsColor;
    }

    @Override
    public ColorExpression updateColor(Color color, ColorType newColorType) {
        Vector<ColorExpression> newColors = new Vector<>();
        for (ColorExpression expr : colors){
            ColorExpression newExpr = expr.updateColor(color, newColorType);
            if (newExpr != null) {
                newColors.add(newExpr);
            } else {
                return null;
            }
        }

        colors = newColors;
        return this;
    }

    @Override
    public boolean hasVariable(List<Variable> variables) {
        for(ColorExpression expr : colors) {
            if(expr.hasVariable(variables)){
                return true;
            }
        }
        return false;
    }

    public ColorType getColorType(List<ColorType> colorTypes) {
        Vector<ColorType> expressionColorTypes = new Vector<>();

        for (ColorExpression ce : this.colors) {
            expressionColorTypes.add(ce.getColorType());
        }
        for (ColorType ct : colorTypes) {
            if (ct instanceof ProductType) {
                ProductType pt = (ProductType) ct;
                if (pt.containsTypes(expressionColorTypes)) {
                    return pt;
                }
            }
        }

        return  null;
    }

    @Override
    public boolean isComparable(ColorExpression otherExpr){
        otherExpr = otherExpr.getBottomColorExpression();
        if(!(otherExpr instanceof TupleExpression)){
            return false;
        }
        TupleExpression otherTupleExpression = (TupleExpression) otherExpr;

        if(otherTupleExpression.getColors().size() != getColors().size()){
            return false;
        }

        for(int i = 0; i < getColors().size(); i++){
            if(!getColors().get(i).isComparable(otherTupleExpression.getColors().get(i))){
                return false;
            }
        }
        return true;
    }

    @Override
    public boolean isSimpleProperty() {return false;}


    @Override
    public ColorExpression replace(Expression object1, Expression object2,boolean replaceAllInstances) {
        if (object1 == this && object2 instanceof ColorExpression) {
            ColorExpression obj2 = (ColorExpression) object2;
            obj2.setParent(parent);
            return obj2;
        }
        else  {
            for (int i = 0; i < colors.size(); i++) {
                colors.set(i, colors.get(i).replace(object1, object2, replaceAllInstances));
            }
            return this;
        }
    }
    @Override
    public ColorExpression replace(Expression object1, Expression object2){
        return replace(object1,object2,false);
    }

    @Override
    public ColorExpression copy() {
        return (colorType == null) ?
            new TupleExpression(new Vector<>(colors)) :
            new TupleExpression(new Vector<>(colors), colorType.copy());
    }

    @Override
    public TupleExpression deepCopy() {
        Vector<ColorExpression> colorsCopy = new Vector<>();

        for (ColorExpression expr: colors) {
            colorsCopy.add(expr.deepCopy());
        }

        return (colorType == null) ?
            new TupleExpression(colorsCopy) :
            new TupleExpression(colorsCopy, colorType.copy());
    }

    @Override
    public boolean containsPlaceHolder() {
        for (ColorExpression expr : colors) {
            if (expr.containsPlaceHolder()) {
                return true;
            }
        }
        return false;
    }

    @Override
    public ColorExpression findFirstPlaceHolder() {
        for (ColorExpression expr : colors) {
            if (expr.containsPlaceHolder()) {
                return expr.findFirstPlaceHolder();
            }
        }
        return null;
    }

    @Override
    public void getValues(ExprValues exprValues) {
        for (ColorExpression color : colors) {
            color.getValues(exprValues);
        }
    }

    public void getVariables(Set<Variable> variables) {
        for (ColorExpression element : colors) {
            element.getVariables(variables);
        }
    }

    public String toString() {
        StringBuilder res = new StringBuilder("(" + colors.get(0));
        for (int i = 1; i < colors.size(); i++) {
            res.append(", ").append(colors.get(i).toString());
        }
        res.append(")");
        return res.toString();
    }

    @Override
    public ExprStringPosition[] getChildren() {
        ExprStringPosition[] children = new ExprStringPosition[colors.size()];

        int i = 0;
        int endPrev = 0;
        for (ColorExpression p : colors) {

            int start = 1;
            int end = 0;

            if (i == 0) {
                end = start + p.toString().length();
                endPrev = end;

            } else {
                start = endPrev + 2;
                end = start + p.toString().length();
                endPrev = end;
            }

            ExprStringPosition pos = new ExprStringPosition(start, end, p);

            children[i] = pos;
            i++;
        }

        return children;
    }

    @Override
    public ColorExpression getBottomColorExpression(){
        return this;
    }

    @Override
    public Vector<ColorType> getColorTypes() {
        Vector<ColorType> constituentColorTypes = new Vector<>();
        //assumes single level productTypes
        for(ColorExpression uexpr : getColors()){
            constituentColorTypes.addAll(uexpr.getColorTypes());
        }
        return constituentColorTypes;
    }

    public TupleExpression getExprWithNewColorType(ColorType ct) {
        Vector<ColorExpression> colorExpressions = new Vector<>();
        for (ColorExpression colorExpression : colors) {
            if (colorExpression.colorType != null && colorExpression.colorType.getName().equals(ct.getName())) {
                colorExpressions.add(colorExpression.getExprWithNewColorType(ct));
            } else {
                colorExpressions.add(colorExpression);
            }
        }
        // A constituent rename passes the simple type. Keep the product type.
        // Marking tuples are stored without one (see LoadTACPN.cleanColorExpression);
        // filling that gap with the simple type makes the tuple look like ProcessR.
        ColorType tupleType = colorType;
        if (ct instanceof ProductType || (colorType != null && colorType.getName().equals(ct.getName()))) {
            tupleType = ct;
        }
        return new TupleExpression(colorExpressions, tupleType);
    }

    @Override
    public ColorExpression getExprConverted(ColorType oldCt, ColorType newCt) {
        Vector<ColorExpression> converted = new Vector<>();
        for (ColorExpression child : colors) {
            converted.add(child.getExprConverted(oldCt, newCt));
        }
        ColorType tupleType = colorType;
        if (colorType != null && colorType.getName().equals(oldCt.getName()) && newCt instanceof ProductType) {
            tupleType = newCt;
        }
        return new TupleExpression(converted, tupleType);
    }
}
