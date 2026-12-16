package net.tapaal.mcp.edit;

import dk.aau.cs.TCTL.visitors.BooleanResult;
import dk.aau.cs.TCTL.visitors.ContainsSharedPlaceVisitor;
import dk.aau.cs.TCTL.visitors.ContainsSharedTransitionVisitor;
import dk.aau.cs.TCTL.visitors.MakePlaceSharedVisitor;
import dk.aau.cs.TCTL.visitors.MakeTransitionSharedVisitor;
import dk.aau.cs.model.CPN.ColoredTimeInterval;
import dk.aau.cs.model.CPN.ColoredTimeInvariant;
import dk.aau.cs.model.CPN.ColorType;
import dk.aau.cs.model.CPN.Expressions.AddExpression;
import dk.aau.cs.model.CPN.Expressions.ArcExpression;
import dk.aau.cs.model.CPN.Expressions.ColorExpression;
import dk.aau.cs.model.CPN.Expressions.DotConstantExpression;
import dk.aau.cs.model.CPN.Expressions.NumberOfExpression;
import dk.aau.cs.model.tapn.Bound;
import dk.aau.cs.model.tapn.ConstantStore;
import dk.aau.cs.model.tapn.ConstantWeight;
import dk.aau.cs.model.tapn.IntWeight;
import dk.aau.cs.model.tapn.LocalTimedPlace;
import dk.aau.cs.model.tapn.SharedPlace;
import dk.aau.cs.model.tapn.SharedTransition;
import dk.aau.cs.model.tapn.TAPNElement;
import dk.aau.cs.model.tapn.TimeInterval;
import dk.aau.cs.model.tapn.TimeInvariant;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.model.tapn.TimedInhibitorArc;
import dk.aau.cs.model.tapn.TimedInputArc;
import dk.aau.cs.model.tapn.TimedOutputArc;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TimedToken;
import dk.aau.cs.model.tapn.TimedTransition;
import dk.aau.cs.model.tapn.TransportArc;
import dk.aau.cs.model.tapn.Weight;
import net.tapaal.gui.petrinet.Context;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.editor.TemplateExplorer;
import net.tapaal.gui.petrinet.model.ModelViolation;
import net.tapaal.gui.petrinet.model.Result;
import net.tapaal.gui.petrinet.undo.AddTemplateCommand;
import net.tapaal.gui.petrinet.undo.ChangedInvariantCommand;
import net.tapaal.gui.petrinet.undo.Colored.ColoredPlaceMarkingEditCommand;
import net.tapaal.gui.petrinet.undo.Command;
import net.tapaal.gui.petrinet.undo.Colored.SetArcExpressionCommand;
import net.tapaal.gui.petrinet.undo.Colored.SetColoredArcIntervalsCommand;
import net.tapaal.gui.petrinet.undo.Colored.SetTransportArcExpressionsCommand;
import net.tapaal.gui.petrinet.undo.UpdateNameLabelOffsetCommand;
import net.tapaal.gui.petrinet.undo.DeleteQueriesCommand;
import net.tapaal.gui.petrinet.undo.DeleteSharedPlaceCommand;
import net.tapaal.gui.petrinet.undo.DeleteSharedTransitionCommand;
import net.tapaal.gui.petrinet.undo.DeleteTimedInhibitorArcCommand;
import net.tapaal.gui.petrinet.undo.DeleteTimedInputArcCommand;
import net.tapaal.gui.petrinet.undo.DeleteTimedOutputArcCommand;
import net.tapaal.gui.petrinet.undo.DeleteTimedPlaceCommand;
import net.tapaal.gui.petrinet.undo.DeleteTimedTransitionCommand;
import net.tapaal.gui.petrinet.undo.DeleteTransportArcCommand;
import net.tapaal.gui.petrinet.undo.MakePlaceNewSharedCommand;
import net.tapaal.gui.petrinet.undo.MakePlaceSharedCommand;
import net.tapaal.gui.petrinet.undo.MakeTransitionNewSharedCommand;
import net.tapaal.gui.petrinet.undo.MakeTransitionSharedCommand;
import net.tapaal.gui.petrinet.undo.MoveElementDownCommand;
import net.tapaal.gui.petrinet.undo.MoveElementUpCommand;
import net.tapaal.gui.petrinet.undo.RemoveTemplateCommand;
import net.tapaal.gui.petrinet.undo.RenameSharedPlaceCommand;
import net.tapaal.gui.petrinet.undo.RenameSharedTransitionCommand;
import net.tapaal.gui.petrinet.undo.RenameTemplateCommand;
import net.tapaal.gui.petrinet.undo.RenameTimedPlaceCommand;
import net.tapaal.gui.petrinet.undo.RenameTimedTransitionCommand;
import net.tapaal.gui.petrinet.undo.TimedPlaceMarkingEditCommand;
import net.tapaal.gui.petrinet.undo.ToggleTemplateActivationCommand;
import net.tapaal.gui.petrinet.undo.UnsharePlaceCommand;
import net.tapaal.gui.petrinet.undo.UnshareTransitionCommand;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.model.ElementResolver;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.NetSummary;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.reading.Workspace;
import dk.aau.cs.util.Tuple;
import dk.aau.cs.verification.observations.Observation;
import dk.aau.cs.verification.observations.expressions.ObsExpression;
import pipe.gui.Constants;
import pipe.gui.canvas.Grid;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.dataLayer.DataLayer;
import pipe.gui.petrinet.graphicElements.AnnotationNote;
import pipe.gui.petrinet.graphicElements.Arc;
import pipe.gui.petrinet.graphicElements.PetriNetObject;
import pipe.gui.petrinet.graphicElements.Place;
import pipe.gui.petrinet.graphicElements.PlaceTransitionObject;
import pipe.gui.petrinet.graphicElements.Transition;
import pipe.gui.petrinet.graphicElements.tapn.TimedInhibitorArcComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedInputArcComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedOutputArcComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedPlaceComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedTransitionComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedTransportArcComponent;
import pipe.gui.petrinet.undo.DeleteAnnotationNoteCommand;

import java.awt.Point;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.Vector;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The editNet tool: a list of operations on the selected net, run in order as one {@link EditTransaction}
 * (all or none, one undo step). Edits go through GuiModelManager and the editors' undo commands, so the canvas,
 * the side panels and the model stay in sync exactly as when the user edits.
 */
public final class EditNet {
    public static final String GROUP = "editing";
    /** Distance between neighbouring elements placed automatically (TAPAAL's example nets use multiples of 15). */
    static final int STEP = 90;
    private static final int MIN_GAP = 60;
    private static final int MARGIN = 30;
    /** The most tokens a place may get from one edit, and the largest coordinate (more would freeze the GUI). */
    static final int MAX_TOKENS = 10_000;
    static final int MAX_COORDINATE = 100_000;
    /** A new note without width gets the width of its longest line, but at most this. */
    static final int MAX_DEFAULT_NOTE_WIDTH = 240;

    private static final Pattern NAME = Pattern.compile("[a-zA-Z_][a-zA-Z0-9_]*");
    private static final Pattern COMPONENT_NAME = Pattern.compile("[a-zA-Z][_a-zA-Z0-9]*");
    private static final Pattern UID = Pattern.compile("[ptsacqn][0-9]+");
    private static final Pattern WORD = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private static final Map<String, List<String>> FIELDS = new LinkedHashMap<>();

    static {
        FIELDS.put("addComponent", List.of("name", "as"));
        FIELDS.put("copyComponent", List.of("target", "name", "as"));
        FIELDS.put("addPlace", List.of("component", "name", "as", "tokens", "invariant", "type", "marking", "colorInvariants", "near", "x", "y"));
        FIELDS.put("addTransition", List.of("component", "name", "as", "urgent", "guard", "distribution", "weight", "firingMode", "controllable", "near", "x", "y"));
        FIELDS.put("addArc", List.of("kind", "from", "to", "via", "interval", "colorIntervals", "weight", "expression", "as"));
        FIELDS.put("addNote", List.of("component", "text", "x", "y", "width", "height", "border", "background", "as"));
        FIELDS.put("update", List.of("target", "name", "tokens", "invariant", "type", "marking", "colorInvariants", "interval", "colorIntervals",
            "weight", "expression", "urgent", "guard", "distribution", "firingMode", "controllable", "active", "text", "width", "height", "border", "x", "y",
            "angle", "showName", "nameOffsetX", "nameOffsetY", "bends", "curvedEnd", "half", "kind", "to", "position", "background"));
        FIELDS.put("delete", List.of("target", "alsoDeleteQueries"));
        FIELDS.put("removeOrphans", List.of("only", "alsoDeleteQueries"));
        FIELDS.put("share", List.of("target", "sharedName"));
        FIELDS.put("unshare", List.of("target", "name"));
        FIELDS.put("addConstant", List.of("name", "value", "real"));
        FIELDS.put("updateConstant", List.of("name", "value", "newName", "position"));
        FIELDS.put("deleteConstant", List.of("name"));
        FIELDS.put("addColorType", List.of("name", "colors", "range", "product"));
        FIELDS.put("updateColorType", List.of("name", "newName", "colors", "range", "product", "position"));
        FIELDS.put("deleteColorType", List.of("name"));
        FIELDS.put("addVariable", List.of("name", "type"));
        FIELDS.put("updateVariable", List.of("name", "newName", "type", "position"));
        FIELDS.put("deleteVariable", List.of("name"));
    }

    static final String DESCRIPTION = "Edits the selected net: runs a list of operations in order, all or none, as ONE undo step "
        + "for the user (Ctrl+Z undoes the whole call). Prefer one call with many operations over many calls. Operations "
        + "(op): addComponent {name}; addPlace {component?, name?, tokens? (a number of tokens of age 0, or in timed nets without "
        + "colors their ages, like [0, 1, 3]; ages are whole numbers), invariant? like \"<= 5\"}; addTransition "
        + "{component?, name?, urgent?}; addArc {kind: input|output|inhibitor|transport, from, to, via? (transport: "
        + "from=place, via=transition, to=place), interval? like \"[2,5]\" (input and transport), weight?}; "
        + "update {target, then the fields to change: name, tokens, invariant (place), urgent (transition), interval, "
        + "weight (arc), active (component), x, y, kind (arc), and the layout fields below}; kind on an arc changes its kind, keeping "
        + "its ends, weight, interval, expression, bends and label where the new kind has them, and its id: input <-> inhibitor (an "
        + "inhibitor arc has no interval), input -> transport with to = the place the tokens move to (an output arc from the "
        + "transition to that place becomes the transport arc's second half; timed nets only), transport -> input splits it into "
        + "an input arc and an output arc (new id, in the answer); output arcs go the other way, so they cannot change kind; "
        + "the other fields of the same update apply to the new arc (to the input arc after a split); addNote {component?, text, x?, y?, width?, height?, border? (default true), background?} "
        + "adds an annotation note (a text box on the canvas; without x and y it goes below the component's drawing; width and height are its "
        + "text area, and the drawn box reaches " + NetSummary.NOTE_FRAME + " further, to (x + width + " + NetSummary.NOTE_FRAME + ", y + height + "
        + NetSummary.NOTE_FRAME + "), shown as \"box to\" in summaries, so place other things past that); update "
        + "a note (n4) with text, x, y, width, height, border, background (\"solid\", the default, or \"transparent\", as the "
        + "note's menu; TAPAAL does not keep it when the net is saved); delete {target, alsoDeleteQueries?} (a place or transition takes its "
        + "arcs with it; deleting an element a query or an observation uses is refused unless alsoDeleteQueries is true); "
        + "removeOrphans {only?: \"places\" | \"transitions\", alsoDeleteQueries?} removes the places and transitions without any arcs in every "
        + "component, as the Remove orphan places/transitions buttons of Tools > Net statistics (getModel format statistics counts them), "
        + "and names what it removed; share {target, "
        + "sharedName?} makes a place or transition shared (joining an existing shared one of that name); unshare {target, "
        + "name?}; addConstant {name, value: an integer; a real number (or real: true) makes a real constant, stochastic "
        + "nets only}, updateConstant {name, value?, newName?, position?}, deleteConstant {name} (refused while used). position (1 = first, "
        + "in the order getModel lists them) moves a component (update), constant, color type or variable (update*) in its list, "
        + "as the up and down buttons of TAPAAL's side panels; copyComponent {target, name?, as?} copies a component with all it "
        + "draws, as the Components panel's Copy (default name: the old name + Copy; TAPAAL has no copy of constants, color "
        + "types or variables; add them again instead). The "
        + "following lens fields go in addPlace/addTransition/addArc and update. Colored nets only: "
        + "addColorType {name, colors: [\"red\", \"blue\"] | range: [1, 5] | product: [\"Type1\", \"Type2\"]}, "
        + "updateColorType {name, newName?, colors|range|product?, position?}, deleteColorType {name}, addVariable {name, type}, "
        + "updateVariable {name, newName?, type?, position?}, deleteVariable {name} (deletes are refused while used); places take type "
        + "(color type) and marking like \"2'red + 1'blue\" (\"1'red@2\" gives an age, a whole number), transitions guard like \"x = red "
        + "and y != blue\" (\"\" removes it), arcs expression like \"1'x + 2'red\" (transport: \"1'x -> 1'x\"); an arc's number of tokens is in its expression, so only "
        + "inhibitor arcs take weight: their expression names one color (\"3'red\", which gives weight 3) or all colors (\"1'Type.all\"), "
        + "and the weight is how many tokens of it inhibit. getGuide topic colors explains colored nets. "
        + "Timed colored nets also take per-color time constraints that override invariant/interval for those colors, each "
        + "call replacing the whole list ([] clears it): places colorInvariants [{color, invariant}], input and transport "
        + "arcs colorIntervals [{color, interval}]; color as getModel shows it, like \"red\" or \"(red, 2)\" for a product type. "
        + "Stochastic nets only: transitions take distribution {type, parameters} (constant {value}, uniform {a, b}, "
        + "exponential {rate}, normal {mean, stddev}, gamma/erlang {shape, scale}, discreteUniform {a, b}, geometric {p}, "
        + "triangular {a, b, c}, lognormal {logMean, logStddev}; a parameter may be a constant's name; custom {name, "
        + "values?: [delays >= 0], randomStart?} samples from the net's value list of that name, which values define or "
        + "replace for every transition using it), weight (number, "
        + "\"inf\" or constant) and firingMode (Random|Oldest|Youngest). Games only: transitions take controllable "
        + "(false = the environment's). Refer to elements by id (p12, t4, s2, a7, c1, notes n4), by unique name, or by Component.Name; new elements can "
        + "take an \"as\" name (not shaped like an id: src, not p0) that later operations in the same call can use. component defaults to the component shown "
        + "on the canvas. Layout fields of update: showName (place, transition: show or hide its name, as the editor's \"Show name\"), "
        + "nameOffsetX/nameOffsetY (where the name label is, relative to the element's (x, y); a new place's or transition's label "
        + "without them goes centred above it, or below when there is more room, a few pixels away; on an arc, "
        + "where its interval/weight label is, relative to the arc's middle: a new arc's label without them stays at 0, 0 where the arc neither runs through nor touches it, else goes a few pixels beside the arc), angle (transition: 0, 45, 90, ..., 315, "
        + "turned as the editor's Rotate does), bends (arc: the whole list of its intermediate points [{x, y, curved?}] "
        + "from source to target, replacing the old ones; [] makes it straight; to add or remove one, give the list getComponent "
        + "shows with it added or left out), curvedEnd (arc: whether its last segment is curved, \"curved end\" in getComponent; "
        + "bends without curvedEnd makes it straight). getComponent with format \"layout\" lists where every element of a component "
        + "is drawn (x, y, angles, bends, label offsets) in these coordinates. Bend points are canvas coordinates like x and y; an element at (x, y) has its "
        + "centre at (x + 15, y + 15). Like the points the user adds, bend points, and the x and y of "
        + "places, transitions and notes (added or moved), go on the grid when the user has it on (the answer shows where they "
        + "went, with \"(on the grid)\" when that moved them), exactly where given when it is off. A transport arc is drawn as two arcs: give half "
        + "\"in\" (place to transition) or \"out\" (transition to place) with bends, curvedEnd and nameOffsetX/Y. For a shared place or transition, name it in one component "
        + "(Component.Name or its id there): positions, names and bends are drawn per component. "
        + "Without x and y, new places and transitions are placed next to what they connect to (or to "
        + "near), else to the right of the component. Constants may be used in invariants, intervals and weights. "
        + "Answer: \"Net: name\", one line per change with ids, \"Added: as-name → id, ...\", then the net's problems "
        + "(\"No problems.\" or one line each; fix them in a following call). On any error nothing is changed and the "
        + "error names the operation. Example: {\"operations\": [{\"op\": \"addPlace\", \"name\": \"Buffer\", \"tokens\": 1}, "
        + "{\"op\": \"addTransition\", \"name\": \"Move\", \"as\": \"m\"}, {\"op\": \"addArc\", \"kind\": \"input\", "
        + "\"from\": \"Buffer\", \"to\": \"m\", \"interval\": \"[1,3]\"}, {\"op\": \"update\", \"target\": \"p3\", "
        + "\"tokens\": 2}, {\"op\": \"delete\", \"target\": \"t7\"}]}";

    static final String SCHEMA = "{\"type\": \"object\", \"properties\": {\"operations\": {\"type\": \"array\", \"minItems\": 1, "
        + "\"description\": \"The operations, run in order.\", \"items\": {\"type\": \"object\", \"properties\": {"
        + "\"op\": {\"type\": \"string\", \"enum\": [\"addComponent\", \"copyComponent\", \"addPlace\", \"addTransition\", \"addArc\", \"addNote\", \"update\", "
        + "\"delete\", \"removeOrphans\", \"share\", \"unshare\", \"addConstant\", \"updateConstant\", \"deleteConstant\", \"addColorType\", "
        + "\"updateColorType\", \"deleteColorType\", \"addVariable\", \"updateVariable\", \"deleteVariable\"]}, "
        + "\"name\": {\"type\": \"string\", \"description\": \"Name of a new element or declaration, the new name in update and "
        + "unshare, or the declaration that update*/delete* change.\"}, "
        + "\"newName\": {\"type\": \"string\", \"description\": \"New name of a constant, color type or variable.\"}, "
        + "\"value\": {\"type\": \"number\", \"description\": \"Constant value.\"}, "
        + "\"real\": {\"type\": \"boolean\", \"description\": \"Make a real constant (stochastic nets).\"}, "
        + "\"colors\": {\"type\": \"array\", \"items\": {\"type\": \"string\"}, \"description\": \"Colors of an enumeration color type.\"}, "
        + "\"range\": {\"type\": \"array\", \"items\": {\"type\": \"integer\"}, \"minItems\": 2, \"maxItems\": 2, "
        + "\"description\": \"[from, to] of an integer range color type.\"}, "
        + "\"product\": {\"type\": \"array\", \"items\": {\"type\": \"string\"}, \"description\": \"Color types of a product color type.\"}, "
        + "\"type\": {\"type\": \"string\", \"description\": \"Color type of a place or variable (colored nets).\"}, "
        + "\"marking\": {\"type\": \"string\", \"description\": \"Colored marking like \\\"2'red + 1'blue\\\" (colored nets).\"}, "
        + "\"guard\": {\"type\": \"string\", \"description\": \"Transition guard like \\\"x = red\\\" (colored nets).\"}, "
        + "\"expression\": {\"type\": \"string\", \"description\": \"Arc expression like \\\"1'x\\\" (colored nets).\"}, "
        + "\"distribution\": {\"type\": \"object\", \"description\": \"Firing delay distribution (stochastic nets).\", \"properties\": {"
        + "\"type\": {\"type\": \"string\", \"description\": \"constant, uniform, exponential, normal, gamma, erlang, "
        + "discreteUniform, geometric, triangular, lognormal or custom.\"}, \"parameters\": {\"type\": \"object\", "
        + "\"description\": \"Numbers or constant names; custom: name (string), values (array of numbers), randomStart (boolean).\", "
        + "\"additionalProperties\": {\"type\": [\"number\", \"string\", \"array\", \"boolean\"], \"items\": {\"type\": \"number\"}}}}, "
        + "\"required\": [\"type\"], \"additionalProperties\": false}, "
        + "\"firingMode\": {\"type\": \"string\", \"enum\": [\"Random\", \"Oldest\", \"Youngest\"], \"description\": \"Stochastic nets.\"}, "
        + "\"controllable\": {\"type\": \"boolean\", \"description\": \"false: the environment fires it (games).\"}, "
        + "\"as\": {\"type\": \"string\", \"description\": \"A name later operations of this call can use for the new element: "
        + "letters, digits and _, and not shaped like an id (so not p0 or t1; use e.g. src or buf).\"}, "
        + "\"component\": {\"type\": \"string\", \"description\": \"Component (id or name) for a new place, transition or note.\"}, "
        + "\"text\": {\"type\": \"string\", \"description\": \"Text of an annotation note (new lines allowed).\"}, "
        + "\"width\": {\"type\": \"integer\", \"minimum\": " + Constants.ANNOTATION_MIN_WIDTH + ", \"maximum\": " + MAX_COORDINATE + ", \"description\": \"Note width; default fits the text.\"}, "
        + "\"height\": {\"type\": \"integer\", \"minimum\": 0, \"maximum\": " + MAX_COORDINATE + ", \"description\": \"Note height; at least what the text needs.\"}, "
        + "\"border\": {\"type\": \"boolean\", \"description\": \"Whether a note has a border.\"}, "
        + "\"background\": {\"type\": \"string\", \"enum\": [\"solid\", \"transparent\"], \"description\": \"A note's background, "
        + "as its Solid Background / Transparent menu item (default solid; TAPAAL does not save it in the file).\"}, "
        + "\"tokens\": {\"oneOf\": [{\"type\": \"integer\", \"minimum\": 0, \"maximum\": " + MAX_TOKENS + ", \"description\": \"Number of tokens (age 0).\"}, "
        + "{\"type\": \"array\", \"maxItems\": " + MAX_TOKENS + ", \"items\": {\"type\": \"integer\", \"minimum\": 0}, "
        + "\"description\": \"Token ages as whole numbers, one per token, e.g. [0, 1, 3] (timed nets without colors); each must keep to the place's invariant.\"}]}, "
        + "\"invariant\": {\"type\": \"string\", \"description\": \"Place invariant like \\\"<= 5\\\", \\\"< 3\\\" or \\\"< inf\\\".\"}, "
        + "\"urgent\": {\"type\": \"boolean\"}, "
        + "\"kind\": {\"type\": \"string\", \"enum\": [\"input\", \"output\", \"inhibitor\", \"transport\"], "
        + "\"description\": \"Kind of a new arc; in update, the new kind of an arc.\"}, "
        + "\"from\": {\"type\": \"string\"}, \"to\": {\"type\": \"string\", \"description\": \"Target of a new arc (a transport "
        + "arc's output place); in update with kind transport, the place the tokens move to.\"}, "
        + "\"via\": {\"type\": \"string\", \"description\": \"The transition of a transport arc.\"}, "
        + "\"interval\": {\"type\": \"string\", \"description\": \"Arc interval like \\\"[2,5]\\\" or \\\"(0,inf)\\\".\"}, "
        + "\"colorInvariants\": {\"type\": \"array\", \"description\": \"Place invariants per color (timed colored nets); replaces the list.\", "
        + "\"items\": {\"type\": \"object\", \"properties\": {\"color\": {\"type\": \"string\"}, \"invariant\": {\"type\": \"string\"}}, "
        + "\"required\": [\"color\", \"invariant\"], \"additionalProperties\": false}}, "
        + "\"colorIntervals\": {\"type\": \"array\", \"description\": \"Arc intervals per color (timed colored nets); replaces the list.\", "
        + "\"items\": {\"type\": \"object\", \"properties\": {\"color\": {\"type\": \"string\"}, \"interval\": {\"type\": \"string\"}}, "
        + "\"required\": [\"color\", \"interval\"], \"additionalProperties\": false}}, "
        + "\"weight\": {\"type\": [\"number\", \"string\"], \"description\": \"Arc weight: an integer >= 1 or a constant name; "
        + "transition weight (stochastic nets): a number > 0, \\\"inf\\\" or a constant name.\"}, "
        + "\"target\": {\"type\": \"string\", \"description\": \"The element to update, delete, share or unshare.\"}, "
        + "\"active\": {\"type\": \"boolean\", \"description\": \"Whether a component is active.\"}, "
        + "\"position\": {\"type\": \"integer\", \"minimum\": 1, \"description\": \"New place (1 = first) of a component (update), "
        + "constant, color type or variable (update*) in its list, in the order getModel lists them.\"}, "
        + "\"alsoDeleteQueries\": {\"type\": \"boolean\"}, "
        + "\"only\": {\"type\": \"string\", \"enum\": [\"places\", \"transitions\"], \"description\": \"removeOrphans: remove only "
        + "orphan places or only orphan transitions (default both).\"}, "
        + "\"sharedName\": {\"type\": \"string\"}, "
        + "\"near\": {\"type\": \"string\", \"description\": \"Place the new element next to this element.\"}, "
        + "\"angle\": {\"type\": \"integer\", \"minimum\": -360, \"maximum\": 360, \"description\": \"Transition angle in degrees, a multiple of 45.\"}, "
        + "\"showName\": {\"type\": \"boolean\", \"description\": \"Whether the name of a place or transition is shown.\"}, "
        + "\"nameOffsetX\": {\"type\": \"integer\", \"minimum\": " + -MAX_COORDINATE + ", \"maximum\": " + MAX_COORDINATE + ", "
        + "\"description\": \"Name label (arc: inscription label) position relative to the element.\"}, "
        + "\"nameOffsetY\": {\"type\": \"integer\", \"minimum\": " + -MAX_COORDINATE + ", \"maximum\": " + MAX_COORDINATE + "}, "
        + "\"bends\": {\"type\": \"array\", \"maxItems\": " + LayoutFields.MAX_BENDS + ", \"description\": \"All intermediate points "
        + "of an arc, source to target; [] makes it straight.\", \"items\": {\"type\": \"object\", \"properties\": {"
        + "\"x\": {\"type\": \"integer\", \"minimum\": 0, \"maximum\": " + MAX_COORDINATE + "}, "
        + "\"y\": {\"type\": \"integer\", \"minimum\": 0, \"maximum\": " + MAX_COORDINATE + "}, "
        + "\"curved\": {\"type\": \"boolean\", \"description\": \"A curved point (default straight).\"}}, "
        + "\"required\": [\"x\", \"y\"], \"additionalProperties\": false}}, "
        + "\"curvedEnd\": {\"type\": \"boolean\", \"description\": \"Whether an arc's last segment is curved.\"}, "
        + "\"half\": {\"type\": \"string\", \"enum\": [\"in\", \"out\"], \"description\": \"Which arc of a transport arc "
        + "bends, curvedEnd and nameOffsetX/Y change: in (place to transition) or out (transition to place).\"}, "
        + "\"x\": {\"type\": \"integer\", \"minimum\": 0, \"maximum\": " + MAX_COORDINATE + "}, "
        + "\"y\": {\"type\": \"integer\", \"minimum\": 0, \"maximum\": " + MAX_COORDINATE + "}}, "
        + "\"required\": [\"op\"], \"additionalProperties\": false}}}, "
        + "\"required\": [\"operations\"], \"additionalProperties\": false}";

    public static Tool tool(Workspace workspace) {
        return new Tool("editNet", GROUP, DESCRIPTION, SCHEMA, ThreadMark.EDT, args -> {
            PetriNetTab tab = workspace.selectedTab();
            List<?> operations = args.get("operations") instanceof List<?> list ? list : List.of();
            return EditTransaction.run(tab, tx -> new EditNet(tx).apply(operations));
        });
    }

    /** A model element and the component it was named in (null for shared elements named without one, and components). */
    private record Node(Object element, TimedArcPetriNet component) {
    }

    /** A new element reported in "Added:"; the element is updated when sharing replaces it. */
    private static final class AddedEntry {
        final String label;
        Object element;

        AddedEntry(String label, Object element) {
            this.label = label;
            this.element = element;
        }
    }

    private final EditTransaction tx;
    private final PetriNetTab tab;
    private final TimedArcPetriNetNetwork network;
    private final Map<String, Node> asNames = new LinkedHashMap<>();
    /** Arcs an update with kind replaced in this call, to the arc that replaced each. */
    private final Map<Object, Object> replacedBy = new IdentityHashMap<>();
    private final List<AddedEntry> added = new ArrayList<>();
    private final List<Supplier<String>> report = new ArrayList<>();
    /** The text of a report line whose element a later operation of this call removed (so it can no longer be described). */
    private final Map<Supplier<String>, String> ifGone = new IdentityHashMap<>();
    /** New places and transitions without x and y, with the element given as near (or null), placed at the end. */
    private final Map<PlaceTransitionObject, PlaceTransitionObject> toPlace = new LinkedHashMap<>();
    private final Map<PlaceTransitionObject, DataLayer> layerOf = new LinkedHashMap<>();
    /** New places and transitions whose name label is placed at the end (no update of this call gave its offset). */
    private final Map<PlaceTransitionObject, Template> newLabels = new LinkedHashMap<>();
    /** New arcs (their model) whose label is placed at the end, with their component; and those an update gave an offset. */
    private final Map<Object, TimedArcPetriNet> newArcLabels = new IdentityHashMap<>();
    private final List<Object> newArcOrder = new ArrayList<>();
    private final Set<Object> keptArcLabels = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
    /** New notes without x and y, placed at the end below the drawing of their component. */
    private final List<AnnotationNote> notesToPlace = new ArrayList<>();

    private final DeclarationOps declarations;
    private final LensFields lensFields;
    private final LayoutFields layoutFields;

    private EditNet(EditTransaction tx) {
        this.tx = tx;
        this.tab = tx.tab();
        this.network = tab.network();
        this.declarations = new DeclarationOps(this, tx, report);
        this.lensFields = new LensFields(this, tx);
        this.layoutFields = new LayoutFields(tx);
    }

    private void apply(List<?> operations) throws ToolException {
        if (operations.isEmpty()) throw new ToolException("operations is empty; give at least one operation.");
        Map<TAPNQuery, List<String>> queriesBefore = new LinkedHashMap<>();
        for (TAPNQuery q : tab.queries()) queriesBefore.put(q, queryText(q));
        for (int i = 0; i < operations.size(); i++) {
            Object raw = operations.get(i);
            String name = raw instanceof Map<?, ?> m ? String.valueOf(m.get("op")) : "?";
            try {
                if (!(raw instanceof Map<?, ?> op)) throw new ToolException("an operation is an object, like {\"op\": \"addPlace\", ...}.");
                checkFields(name, op);
                lensFields.checkLens(name, op);
                switch (name) {
                    case "addComponent" -> addComponent(op);
                    case "copyComponent" -> copyComponent(op);
                    case "addPlace" -> addPlace(op);
                    case "addTransition" -> addTransition(op);
                    case "addArc" -> addArc(op);
                    case "addNote" -> addNote(op);
                    case "update" -> update(op);
                    case "delete" -> delete(op);
                    case "removeOrphans" -> removeOrphans(op);
                    case "share" -> share(op);
                    case "unshare" -> unshare(op);
                    case "addConstant" -> declarations.addConstant(op);
                    case "updateConstant" -> declarations.updateConstant(op);
                    case "deleteConstant" -> declarations.deleteConstant(op);
                    case "addColorType" -> declarations.addColorType(op);
                    case "updateColorType" -> declarations.updateColorType(op);
                    case "deleteColorType" -> declarations.deleteColorType(op);
                    case "addVariable" -> declarations.addVariable(op);
                    case "updateVariable" -> declarations.updateVariable(op);
                    case "deleteVariable" -> declarations.deleteVariable(op);
                    default -> throw new ToolException("unknown op.");
                }
            } catch (ToolException e) {
                throw new ToolException("Operation " + (i + 1) + " (" + name + "): " + lowerFirst(e.getMessage()));
            } catch (RuntimeException e) {
                System.err.println("editNet operation " + (i + 1) + " (" + name + ") failed:");
                e.printStackTrace();
                String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage().lines().findFirst().orElse("");
                throw new ToolException("Operation " + (i + 1) + " (" + name + "): TAPAAL refused the change (" + message + ").");
            }
        }
        placeNewElements();
        placeNewLabels();
        reportRewrittenQueries(queriesBefore);
        IdSource ids = tx.ids();
        for (Supplier<String> line : report) {
            try {
                tx.changed(line.get());
            } catch (RuntimeException gone) {
                tx.changed(ifGone.getOrDefault(line, "(a change that a later operation of this call undid)"));
            }
        }
        for (AddedEntry entry : added) {
            try {
                ids.of(entry.element);
                tx.added(entry.label, entry.element);
            } catch (IllegalArgumentException deletedAgain) {
                // added and deleted again in the same call
            }
        }
    }

    /** The SMC observations of a query, to see whether an operation rewrote them. */
    private static String observationsText(TAPNQuery q) {
        if (q.getSmcSettings() == null) return "";
        StringBuilder text = new StringBuilder();
        for (Observation obs : q.getSmcSettings().getObservations()) text.append(obs).append('\n');
        return text.toString();
    }

    private static List<String> queryText(TAPNQuery q) {
        return List.of(String.valueOf(q.getProperty()), observationsText(q));
    }

    /**
     * TAPAAL rewrites the queries when a place is renamed, shared or unshared (Sender.P becomes P when P is shared);
     * says so, so the agent does not have to look.
     */
    private void reportRewrittenQueries(Map<TAPNQuery, List<String>> before) {
        for (TAPNQuery q : tab.queries()) {
            List<String> old = before.get(q);
            if (old == null) continue;
            List<String> now = queryText(q);
            boolean formula = !old.get(0).equals(now.get(0));
            boolean observations = !old.get(1).equals(now.get(1));
            if (!formula && !observations) continue;
            report.add(() -> "Query " + ids().ofQuery(q) + " \"" + q.getName() + "\" was rewritten to follow the change"
                + (formula ? ": " + q.getProperty() + (observations ? "; its SMC observations too" : "") : ": its SMC observations") + ".");
        }
    }

    private static String lowerFirst(String message) {
        if (message.length() > 1 && Character.isUpperCase(message.charAt(0)) && Character.isLowerCase(message.charAt(1))) {
            return Character.toLowerCase(message.charAt(0)) + message.substring(1);
        }
        return message;
    }

    private void checkFields(String op, Map<?, ?> args) throws ToolException {
        List<String> fields = FIELDS.get(op);
        if (fields == null) throw new ToolException("unknown op; the ops are " + String.join(", ", FIELDS.keySet()) + ".");
        for (Object key : args.keySet()) {
            if (!"op".equals(key) && !fields.contains(key)) {
                throw new ToolException("`" + key + "` is not a field of " + op + "; its fields are " + String.join(", ", lensFields.applicable(op, fields)) + ".");
            }
        }
    }

    // ---------------------------------------------------------------- arguments

    static String string(Map<?, ?> op, String key) {
        Object value = op.get(key);
        return value == null ? null : value.toString().strip();
    }

    static String required(Map<?, ?> op, String key) throws ToolException {
        String value = string(op, key);
        if (value == null || value.isEmpty()) throw new ToolException("`" + key + "` is missing.");
        return value;
    }

    private static Integer integer(Map<?, ?> op, String key) {
        Object value = op.get(key);
        return value instanceof Number n ? n.intValue() : null;
    }

    /** An integer field that must lie in [0, max]. */
    private static Integer bounded(Map<?, ?> op, String key, int max) throws ToolException {
        Object value = op.get(key);
        if (value instanceof Number n && (n.doubleValue() < 0 || n.doubleValue() > max)) {
            throw new ToolException("`" + key + "` must be between 0 and " + max + ".");
        }
        return integer(op, key);
    }

    private static Boolean bool(Map<?, ?> op, String key) {
        Object value = op.get(key);
        return value instanceof Boolean b ? b : null;
    }

    // ---------------------------------------------------------------- resolving

    private IdSource ids() {
        return tx.ids();
    }

    private ElementResolver resolver() {
        return new ElementResolver(tx.document(), ids(), element -> added.stream().anyMatch(entry -> entry.element == element));
    }

    private String uid(Object element) {
        return ids().of(element);
    }

    /** Resolves an element reference: an "as" name of this call (unless it clashes with a real id or name), else ElementResolver. */
    private Node node(String ref, ElementResolver.Kind kind) throws ToolException {
        Node as = asNames.get(ref);
        if (as != null) {
            if (!exists(as.element())) throw new ToolException("`" + ref + "` was deleted by an earlier operation of this call.");
            try {
                ElementResolver.Resolved real = resolver().resolve(ref, ElementResolver.Kind.ELEMENT);
                if (real.element() != as.element()) {
                    throw new ToolException("`" + ref + "` is both the \"as\" name of " + describe(as.element()) + " and the id or name of "
                        + describe(real.element()) + "; use the ids.");
                }
            } catch (ToolException notFound) {
                if (notFound.getMessage().contains("\"as\" name")) throw notFound;
            }
            checkKind(ref, as.element(), kind);
            return as;
        }
        ElementResolver.Resolved resolved = resolver().resolve(ref, kind);
        return new Node(resolved.element(), resolved.component());
    }

    private void checkKind(String ref, Object element, ElementResolver.Kind kind) throws ToolException {
        boolean ok = switch (kind) {
            case PLACE -> element instanceof TimedPlace;
            case TRANSITION -> element instanceof TimedTransition || element instanceof SharedTransition;
            case ARC -> isArc(element);
            default -> !(element instanceof TAPNQuery);
        };
        if (!ok) throw new ToolException("`" + ref + "` is " + describe(element) + ", not a " + kind.name().toLowerCase(java.util.Locale.ROOT) + ".");
    }

    private static boolean isArc(Object element) {
        return element instanceof TimedInputArc || element instanceof TimedOutputArc || element instanceof TransportArc;
    }

    private boolean exists(Object element) {
        try {
            ids().of(element);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private TimedArcPetriNet component(String ref) throws ToolException {
        if (ref != null) {
            Node as = asNames.get(ref);
            if (as != null && as.element() instanceof TimedArcPetriNet c && exists(c)) return c;
            return resolver().resolveComponent(ref);
        }
        List<TimedArcPetriNet> components = tx.document().components();
        if (components.size() == 1) return components.get(0);
        Template shown = tab.currentTemplate();
        if (shown != null && components.contains(shown.model())) return shown.model();
        List<String> names = new ArrayList<>();
        for (TimedArcPetriNet c : components) names.add(uid(c) + " " + c.name());
        throw new ToolException("the net has several components and none is shown; give `component`, one of " + String.join(", ", names) + ".");
    }

    /**
     * Refuses an invariant (any but "< inf") at {@code place} when a transport arc through an urgent transition ends there,
     * as TAPAAL's place editor and color invariant dialog do (isUrgencyOK).
     */
    void checkUrgentTransportInto(TimedPlace place, TimeInvariant invariant, String forColor) throws ToolException {
        if (invariant.upperBound() instanceof Bound.InfBound) return;
        for (TimedArcPetriNet c : network.allTemplates()) {
            for (TransportArc arc : c.transportArcs()) {
                if (arc.destination().equals(place) && arc.transition().isUrgent()) {
                    throw new ToolException(describe(place) + " cannot have the invariant " + invariant.toString(true) + forColor + ": transport arcs going through "
                        + "urgent transitions cannot have an invariant at the destination (transition " + arc.transition().name() + where(c) + ").");
                }
            }
        }
    }

    /** "place p3 Buf", "transition t5 Send in Sender", "arc a7 (P1 -> T1)", "component c2 Medium". */
    String describe(Object element) {
        String uid = uid(element);
        if (element instanceof SharedPlace p) return "shared place " + uid + " " + p.name();
        if (element instanceof TimedPlace p) return "place " + uid + " " + p.name() + where(((LocalTimedPlace) p).model());
        if (element instanceof SharedTransition t) return "shared transition " + uid + " " + t.name();
        if (element instanceof TimedTransition t) return "transition " + uid + " " + t.name() + where(t.model());
        if (element instanceof TimedArcPetriNet c) return "component " + uid + " " + c.name();
        if (element instanceof TransportArc a) return "transport arc " + uid + " (" + a.source().name() + " -> " + a.transition().name() + " -> " + a.destination().name() + ")" + where(a.model());
        if (element instanceof TimedInhibitorArc a) return "inhibitor arc " + uid + " (" + a.source().name() + " -> " + a.destination().name() + ")" + where(a.model());
        if (element instanceof TimedInputArc a) return "input arc " + uid + " (" + a.source().name() + " -> " + a.destination().name() + ")" + where(a.model());
        if (element instanceof TimedOutputArc a) return "output arc " + uid + " (" + a.source().name() + " -> " + a.destination().name() + ")" + where(a.model());
        if (element instanceof AnnotationNote n) return "note " + uid + " \"" + NetSummary.noteText(n.getText()) + "\"" + where(noteComponent(n));
        return uid;
    }

    private String where(TimedArcPetriNet component) {
        return component != null && tx.document().components().size() > 1 ? " in " + component.name() : "";
    }

    private void defineAs(Map<?, ?> op, Object element, TimedArcPetriNet component, String defaultLabel) throws ToolException {
        String as = string(op, "as");
        if (as != null) {
            if (!NAME.matcher(as).matches() || UID.matcher(as).matches()) {
                throw new ToolException("\"as\" name `" + as + "` must be a plain name (letters, digits, _), not an id like p12.");
            }
            if (asNames.containsKey(as)) throw new ToolException("\"as\" name `" + as + "` is already used in this call.");
            try {
                ElementResolver.Resolved real = resolver().resolve(as, ElementResolver.Kind.ELEMENT);
                if (real.element() != element) {
                    throw new ToolException("\"as\" name `" + as + "` is already the name of " + describe(real.element()) + "; choose another.");
                }
            } catch (ToolException e) {
                if (e.getMessage().startsWith("\"as\" name")) throw e;
            }
            asNames.put(as, new Node(element, component));
        }
        if (as != null || defaultLabel != null) added.add(new AddedEntry(as != null ? as : defaultLabel, element));
    }

    /** The arc that now stands for {@code element} after updates with kind in this call (itself if none replaced it). */
    private Object current(Object element) {
        Object now = element;
        for (int i = 0; replacedBy.containsKey(now) && i <= replacedBy.size(); i++) now = replacedBy.get(now);
        return now;
    }

    /** Sharing replaced {@code old} by {@code replacement}: later references to it, and "Added:", follow. */
    private void replaced(Object old, Object replacement) {
        asNames.replaceAll((k, node) -> node.element() == old ? new Node(replacement, node.component()) : node);
        for (AddedEntry entry : added) {
            if (entry.element == old) entry.element = replacement;
        }
    }

    // ---------------------------------------------------------------- GUI objects

    private Template template(TimedArcPetriNet component) {
        for (Template t : tab.allTemplates()) {
            if (t.model() == component) return t;
        }
        throw new IllegalStateException("component " + component.name() + " has no template");
    }

    /** The component whose drawing holds {@code note}, or null if none does. */
    private TimedArcPetriNet noteComponent(AnnotationNote note) {
        for (Template t : tab.allTemplates()) {
            if (t.guiModel() == note.getGuiModel()) return t.model();
        }
        return null;
    }

    TimedPlaceComponent placeObject(TimedPlace place, TimedArcPetriNet component) {
        for (Place p : template(component).guiModel().getPlaces()) {
            if (p instanceof TimedPlaceComponent tp && tp.underlyingPlace() == place) return tp;
        }
        throw new IllegalStateException("place " + place.name() + " is not drawn in " + component.name());
    }

    TimedTransitionComponent transitionObject(TimedTransition transition) {
        for (Transition t : template(transition.model()).guiModel().getTransitions()) {
            if (t instanceof TimedTransitionComponent tt && tt.underlyingTransition() == transition) return tt;
        }
        throw new IllegalStateException("transition " + transition.name() + " is not drawn");
    }

    private TimedOutputArcComponent arcObject(Object arc, TimedArcPetriNet component) {
        for (Arc a : template(component).guiModel().getArcs()) {
            if (underlying(a) == arc) return (TimedOutputArcComponent) a;
        }
        throw new IllegalStateException("arc is not drawn");
    }

    /** The drawn arcs of {@code arc}: one, or two for a transport arc. */
    private List<Arc> arcObjects(Object arc, TimedArcPetriNet component) {
        List<Arc> result = new ArrayList<>();
        for (Arc a : template(component).guiModel().getArcs()) {
            if (underlying(a) == arc) result.add(a);
        }
        if (result.isEmpty()) throw new IllegalStateException("arc is not drawn");
        return result;
    }

    private static Object underlying(Arc a) {
        if (a instanceof TimedTransportArcComponent t) return t.underlyingTransportArc();
        if (a instanceof TimedInhibitorArcComponent i) return i.underlyingTimedInhibitorArc();
        if (a instanceof TimedInputArcComponent i) return i.underlyingTimedInputArc();
        if (a instanceof TimedOutputArcComponent o) return o.underlyingArc();
        return null;
    }

    /** The component the element is in, or null for a shared place or transition named without a component. */
    private static TimedArcPetriNet componentOf(Node node) {
        if (node.element() instanceof LocalTimedPlace p) return p.model();
        if (node.element() instanceof TimedTransition t) return t.model();
        if (node.element() instanceof TAPNElement e) return e.model();
        return node.component();
    }

    List<TimedArcPetriNet> componentsUsing(SharedPlace place) {
        List<TimedArcPetriNet> result = new ArrayList<>();
        for (TimedArcPetriNet c : tx.document().components()) {
            if (c.places().contains(place)) result.add(c);
        }
        return result;
    }

    List<TimedTransition> transitionsSharing(SharedTransition shared) {
        List<TimedTransition> result = new ArrayList<>();
        for (TimedArcPetriNet c : tx.document().components()) {
            for (TimedTransition t : c.transitions()) {
                if (t.sharedTransition() == shared) result.add(t);
            }
        }
        return result;
    }

    private void execute(Command command) {
        tx.execute(command);
    }

    // ---------------------------------------------------------------- values

    private void checkName(String name, String what) throws ToolException {
        if (!NAME.matcher(name).matches()) {
            throw new ToolException("`" + name + "` is not a valid " + what + " name; names are letters, digits and _, not starting with a digit.");
        }
        if (what.equals("place") && (name.equalsIgnoreCase("true") || name.equalsIgnoreCase("false"))) {
            throw new ToolException("a place cannot be named " + name + ".");
        }
    }

    private void checkFreeIn(TimedArcPetriNet component, String name) throws ToolException {
        if (network.isNameUsedForShared(name)) {
            throw new ToolException("`" + name + "` is already the name of a shared place or transition.");
        }
        for (TimedPlace p : component.places()) {
            if (p.name().equals(name)) throw new ToolException("`" + name + "` is already the name of " + describe(p) + ".");
        }
        for (TimedTransition t : component.transitions()) {
            if (t.name().equals(name)) throw new ToolException("`" + name + "` is already the name of " + describe(t) + ".");
        }
    }

    private void requireTimed(String what) throws ToolException {
        if (!tab.lens.isTimed()) throw new ToolException("the net is untimed, so it has no " + what + ".");
    }

    private ConstantStore constants() {
        return network.getConstantStore();
    }

    private void checkConstants(String text, String what) throws ToolException {
        Matcher m = WORD.matcher(text);
        while (m.find()) {
            String word = m.group();
            if (!word.equals("inf") && !constants().containsConstantByName(word)) {
                List<String> names = new ArrayList<>();
                network.constants().forEach(k -> names.add(k.name()));
                throw new ToolException(what + " `" + text + "` uses `" + word + "`, which is not a constant. The constants are "
                    + (names.isEmpty() ? "none" : String.join(", ", names)) + ".");
            }
        }
    }

    TimeInterval interval(String text) throws ToolException {
        requireTimed("arc intervals");
        String compact = text.replace(" ", "");
        checkConstants(compact, "interval");
        try {
            TimeInterval interval = TimeInterval.parse(compact, constants());
            if (interval == null) throw new IllegalArgumentException();
            return interval;
        } catch (RuntimeException e) {
            throw new ToolException("`" + text + "` is not a valid interval; write it like [2,5], (0,inf) or [0,k] with a constant k, "
                + "with lower bound <= upper bound.");
        }
    }

    TimeInvariant invariant(String text) throws ToolException {
        requireTimed("invariants");
        Matcher m = Pattern.compile("(<=|<)\\s*(\\w+)").matcher(text.strip());
        if (!m.matches()) {
            throw new ToolException("`" + text + "` is not a valid invariant; write it like \"<= 5\", \"< 3\", \"< inf\" or \"<= k\" with a constant k.");
        }
        String bound = m.group(2);
        if (!bound.matches("[0-9]+") && !bound.equals("inf") && !constants().containsConstantByName(bound)) {
            checkConstants(text.strip(), "invariant");
        }
        // TimeInvariant.parse gives null for these two, which TAPAAL's place editor never offers and its loader refuses
        if (m.group(1).equals("<") && bound.equals("0")) {
            throw new ToolException("`" + text + "` is not an invariant: no age is below 0. Use `<= c` (c ≥ 0), `< c` (c ≥ 1), "
                + "or `< inf` for none.");
        }
        if (m.group(1).equals("<=") && bound.equals("inf")) {
            throw new ToolException("`" + text + "` is not an invariant: inf is never reached. Use `< inf` for none.");
        }
        try {
            TimeInvariant invariant = TimeInvariant.parse(m.group(1) + " " + bound, constants());
            if (invariant == null) throw new IllegalArgumentException();
            return invariant;
        } catch (RuntimeException e) {
            throw new ToolException("`" + text + "` is not a valid invariant; write it like \"<= 5\", \"< 3\", \"< inf\" or \"<= k\" with a constant k.");
        }
    }

    public static final String COLORED_WEIGHT = "in a colored net an arc's number of tokens is in its expression, like \"2'red\" or \"2'dot\"; "
        + "only inhibitor arcs have a weight, as in TAPAAL's arc editor (the engines would ignore it here).";

    private Weight weight(Map<?, ?> op) throws ToolException {
        Object value = op.get("weight");
        if (value instanceof Number n) {
            if (n.doubleValue() != n.intValue()) throw new ToolException("an arc weight must be an integer.");
            if (n.intValue() < 1) throw new ToolException("weight must be at least 1.");
            return new IntWeight(n.intValue());
        }
        String text = value.toString().strip();
        if (text.matches("[0-9]{1,9}")) {
            if (Integer.parseInt(text) < 1) throw new ToolException("weight must be at least 1.");
            return new IntWeight(Integer.parseInt(text));
        }
        if (!WORD.matcher(text).matches() || !constants().containsConstantByName(text)) {
            List<String> names = new ArrayList<>();
            network.constants().forEach(k -> names.add(k.name()));
            throw new ToolException("weight must be an integer >= 1 or a constant name, not `" + text + "`; the constants are "
                + (names.isEmpty() ? "none" : String.join(", ", names)) + ".");
        }
        return new ConstantWeight(constants().getConstantByName(text));
    }

    private static String violation(Result<?, ModelViolation> result, String from, String to) {
        ModelViolation v = result.getErrors().get(0);
        return switch (v) {
            case MaxOneArcBetweenPlaceAndTransition -> "there is already an arc from " + from + " to " + to + ".";
            case MaxOneArcBetweenTransitionAndPlace -> "there is already an arc from " + from + " to " + to + ".";
            case CantHaveArcBetweenSharedPlaceAndTransition -> "an arc cannot connect a shared place and a shared transition.";
            default -> lowerFirst(v.getErrorMessage().replace("\u221e", "inf"));
        };
    }

    // ---------------------------------------------------------------- positions

    /**
     * The position given by x and y, or null to place the element automatically. Like the points the user adds or drags,
     * given coordinates go on the grid when it is on (as bend points, see LayoutFields) and are exact when it is off.
     */
    private static Point position(Map<?, ?> op, PlaceTransitionObject current) throws ToolException {
        Integer x = bounded(op, "x", MAX_COORDINATE);
        Integer y = bounded(op, "y", MAX_COORDINATE);
        if (x == null && y == null) return null;
        if (current == null && (x == null || y == null)) throw new ToolException("give both x and y, or neither.");
        // only a coordinate that is given goes on the grid; the other stays as it is
        return new Point(x != null ? Grid.align(x, 100) : current.getOriginalX(), y != null ? Grid.align(y, 100) : current.getOriginalY());
    }

    /** ", on the grid" when the grid moved the position given by x and y. */
    private static String gridNote(Map<?, ?> op, Point at) {
        boolean moved = op.get("x") instanceof Number x && x.intValue() != at.x || op.get("y") instanceof Number y && y.intValue() != at.y;
        return moved ? " (on the grid)" : "";
    }

    private void autoPlace(Map<?, ?> op, PlaceTransitionObject object, TimedArcPetriNet component) throws ToolException {
        PlaceTransitionObject near = null;
        String nearRef = string(op, "near");
        if (nearRef != null) {
            Node n = node(nearRef, ElementResolver.Kind.ELEMENT);
            TimedArcPetriNet c = componentOf(n);
            if (n.element() instanceof TimedPlace p && (c == component || c == null && component.places().contains(p))) {
                near = placeObject(p, component);
            } else if (n.element() instanceof TimedTransition t && t.model() == component) {
                near = transitionObject(t);
            } else {
                throw new ToolException("near `" + nearRef + "` must be a place or transition in component " + component.name() + ".");
            }
        }
        toPlace.put(object, near);
        layerOf.put(object, template(component).guiModel());
    }

    private static void moveTo(PetriNetObject object, int x, int y) {
        boolean grid = Grid.isEnabled();
        Grid.disableGrid();
        try {
            object.setOriginalX(x);
            object.setOriginalY(y);
        } finally {
            if (grid) Grid.enableGrid();
        }
        object.updateOnMoveOrZoom();
    }

    /**
     * Puts the labels of the new arcs and the name labels of the new places and transitions (but those an update gave an
     * offset) where improveLayout would: an arc's at TAPAAL's own spot or beside the arc, a name label above or below its
     * element; once all are where they end up.
     */
    private void placeNewLabels() {
        Map<Template, List<Arc>> arcsByTemplate = new LinkedHashMap<>();
        for (Object model : newArcOrder) {
            Object now = current(model);
            if (keptArcLabels.contains(model) || keptArcLabels.contains(now)) continue;
            List<Arc> drawn;
            try {
                drawn = arcObjects(now, newArcLabels.get(model));
            } catch (IllegalStateException deleted) {
                continue;
            }
            arcsByTemplate.computeIfAbsent(template(newArcLabels.get(model)), k -> new ArrayList<>()).addAll(drawn);
        }
        Map<Template, List<PlaceTransitionObject>> byTemplate = new LinkedHashMap<>();
        for (Map.Entry<PlaceTransitionObject, Template> entry : newLabels.entrySet()) {
            byTemplate.computeIfAbsent(entry.getValue(), k -> new ArrayList<>()).add(entry.getKey());
        }
        Set<Template> templates = new java.util.LinkedHashSet<>(arcsByTemplate.keySet());
        templates.addAll(byTemplate.keySet());
        for (Template template : templates) {
            if (template.guiModel() == null) continue;
            LayeredLayout.placeLabels(tx, template, arcsByTemplate.getOrDefault(template, List.of()), byTemplate.getOrDefault(template, List.of()));
        }
    }

    /** Places the new elements without x and y: next to their placed neighbours (or near), else right of the component. */
    private void placeNewElements() {
        Set<PlaceTransitionObject> pending = new LinkedHashSet<>(toPlace.keySet());
        for (Map.Entry<PlaceTransitionObject, PlaceTransitionObject> entry : toPlace.entrySet()) {
            PlaceTransitionObject object = entry.getKey();
            if (object.isDeleted()) {
                pending.remove(object);
                continue;
            }
            List<Point> occupied = new ArrayList<>();
            for (PetriNetObject o : layerOf.get(object).getPlaceTransitionObjects()) {
                if (o != object && !pending.contains(o)) occupied.add(new Point(o.getOriginalX(), o.getOriginalY()));
            }
            Point preferred;
            PlaceTransitionObject near = entry.getValue();
            List<Point> before = new ArrayList<>();
            List<Point> after = new ArrayList<>();
            for (Arc a : object.getPreset()) {
                if (!pending.contains(a.getSource())) before.add(new Point(a.getSource().getOriginalX(), a.getSource().getOriginalY()));
            }
            for (Arc a : object.getPostset()) {
                if (!pending.contains(a.getTarget())) after.add(new Point(a.getTarget().getOriginalX(), a.getTarget().getOriginalY()));
            }
            if (near != null && !near.isDeleted()) {
                preferred = new Point(near.getOriginalX() + STEP, near.getOriginalY());
            } else if (!before.isEmpty()) {
                preferred = new Point(before.stream().mapToInt(p -> p.x).max().getAsInt() + STEP, (int) before.stream().mapToInt(p -> p.y).average().getAsDouble());
            } else if (!after.isEmpty()) {
                preferred = new Point(after.stream().mapToInt(p -> p.x).min().getAsInt() - STEP, (int) after.stream().mapToInt(p -> p.y).average().getAsDouble());
            } else if (!occupied.isEmpty()) {
                preferred = new Point(occupied.stream().mapToInt(p -> p.x).max().getAsInt() + STEP, occupied.stream().mapToInt(p -> p.y).min().getAsInt());
            } else {
                preferred = new Point(STEP, STEP);
            }
            Point spot = freeSpot(snap(preferred), occupied);
            moveTo(object, spot.x, spot.y);
            pending.remove(object);
        }
        Set<AnnotationNote> pendingNotes = new LinkedHashSet<>(notesToPlace);
        for (AnnotationNote note : notesToPlace) {
            pendingNotes.remove(note);
            if (note.isDeleted()) continue;
            Point spot = belowDrawing(note, pendingNotes);
            NoteEditCommand.State now = NoteEditCommand.State.of(note);
            // a new note: placing it directly is undone with the note
            new NoteEditCommand.State(now.text(), spot.x, spot.y, now.width(), now.height(), now.border()).applyTo(note);
        }
    }

    /**
     * Where a new note goes when no position is given: below everything else drawn in its component (places,
     * transitions with their name labels, and notes), at the left edge of the drawing.
     */
    private static Point belowDrawing(AnnotationNote note, Set<AnnotationNote> unplaced) {
        int left = Integer.MAX_VALUE;
        int bottom = Integer.MIN_VALUE;
        for (PetriNetObject o : note.getGuiModel().getPetriNetObjects()) {
            if (o == note || unplaced.contains(o)) continue;
            int end;
            if (o instanceof PlaceTransitionObject) end = o.getOriginalY() + Constants.PLACE_TRANSITION_HEIGHT + MARGIN;
            else if (o instanceof AnnotationNote n) end = n.getOriginalY() + n.getNoteHeight() + 2 * Constants.RESERVED_BORDER;
            else continue;
            left = Math.min(left, o.getOriginalX());
            bottom = Math.max(bottom, end);
        }
        if (left == Integer.MAX_VALUE) return new Point(STEP, STEP);
        return snap(new Point(left, bottom + MARGIN));
    }

    /** The width a new note gets when none is given: its longest line, between the minimum and {@link #MAX_DEFAULT_NOTE_WIDTH}. */
    private static int defaultNoteWidth(String text) {
        AnnotationNote probe = new AnnotationNote(text, 0, 0, MAX_DEFAULT_NOTE_WIDTH, 1, true);
        var metrics = probe.getNote().getFontMetrics(probe.getNote().getFont());
        int longest = 0;
        for (String line : text.split("\n", -1)) longest = Math.max(longest, metrics.stringWidth(line));
        var insets = probe.getNote().getInsets();
        // a little more than the text, as a text area wraps a line that just fits
        int width = longest + insets.left + insets.right + 4;
        return Math.max(Constants.ANNOTATION_MIN_WIDTH, Math.min(MAX_DEFAULT_NOTE_WIDTH, width));
    }

    /** The height {@code text} needs in a note {@code width} wide (lines wrap at word boundaries). */
    private static int fittedNoteHeight(String text, int width) {
        AnnotationNote probe = new AnnotationNote(text, 0, 0, width, 1, true);
        probe.getNote().setSize(width, MAX_COORDINATE);
        return probe.getNote().getPreferredSize().height;
    }

    /** {@code p} on the layout's grid step (15, or 30 when TAPAAL's grid is at 30), at least {@link #MARGIN} from the edges. */
    private static Point snap(Point p) {
        int step = LayeredLayout.step();
        return new Point(Math.max(MARGIN, Math.round((float) p.x / step) * step), Math.max(MARGIN, Math.round((float) p.y / step) * step));
    }

    /** The free grid point nearest to {@code preferred}, trying right and down first on ties. */
    static Point freeSpot(Point preferred, List<Point> occupied) {
        // half a step, rounded up to the grid step so the spots stay on the grid (45, or 60 on a 30 grid)
        int step = LayeredLayout.step();
        int half = (STEP / 2 + step - 1) / step * step;
        for (int ring = 0; ring < 40; ring++) {
            Point best = null;
            double bestDistance = Double.MAX_VALUE;
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dy = -ring; dy <= ring; dy++) {
                    if (Math.max(Math.abs(dx), Math.abs(dy)) != ring) continue;
                    Point candidate = new Point(preferred.x + dx * half, preferred.y + dy * half);
                    if (candidate.x < MARGIN || candidate.y < MARGIN || !isFree(candidate, occupied)) continue;
                    // prefer right over left and down over up when equally far
                    double distance = Math.hypot(dx, dy) + (dx < 0 ? 0.2 : 0) + (dy < 0 ? 0.1 : 0);
                    if (distance < bestDistance) {
                        bestDistance = distance;
                        best = candidate;
                    }
                }
            }
            if (best != null) return best;
        }
        return preferred;
    }

    private static boolean isFree(Point candidate, List<Point> occupied) {
        for (Point p : occupied) {
            if (Math.abs(p.x - candidate.x) < MIN_GAP && Math.abs(p.y - candidate.y) < MIN_GAP) return false;
        }
        return true;
    }

    /** Adds a report line built at the end of the call; {@code gone} is used when its element was removed again. */
    private void report(Supplier<String> line, String gone) {
        report.add(line);
        ifGone.put(line, gone);
    }

    /** Adds a report line built at the end of the call; if a later operation removes its element, the text as of now is used. */
    private void report(Supplier<String> line) {
        report(line, line.get());
    }

    private Supplier<String> at(PlaceTransitionObject object) {
        return () -> " at (" + object.getOriginalX() + ", " + object.getOriginalY() + ")";
    }

    // ---------------------------------------------------------------- operations

    private void addComponent(Map<?, ?> op) throws ToolException {
        String name = required(op, "name");
        if (!COMPONENT_NAME.matcher(name).matches()) {
            throw new ToolException("`" + name + "` is not a valid component name; names are letters, digits and _, starting with a letter.");
        }
        if (network.hasTAPNCalled(name)) throw new ToolException("there is already a component named `" + name + "`.");
        TemplateExplorer explorer = tab.getTemplateExplorer();
        Template template = explorer.createNewTemplate(name);
        int index = tx.document().components().size();
        execute(new AddTemplateCommand(explorer, template, index));
        tab.getNameGenerator().add(template.model());
        tab.getNameGenerator().updateTemplateIndex(name);
        TimedArcPetriNet c = template.model();
        defineAs(op, c, null, name);
        report(() -> "Added component " + uid(c) + " " + c.name() + ".", "Added component " + uid(c) + " " + c.name() + " (deleted again later in this call).");
    }

    /**
     * As the Components panel's Copy: Template.copy, named like it (Name + "Copy", then a number) unless a name is given.
     * The name is checked before copying, as TimedArcPetriNet.copy already adds the copies of shared transitions to their
     * SharedTransition; that sharing is recorded right away, so undo and an aborted edit take it back.
     */
    private void copyComponent(Map<?, ?> op) throws ToolException {
        Node node = node(required(op, "target"), ElementResolver.Kind.ELEMENT);
        if (!(node.element() instanceof TimedArcPetriNet source)) {
            throw new ToolException("copyComponent copies a component, and `" + string(op, "target") + "` is " + describe(node.element()) + ".");
        }
        String name = string(op, "name");
        if (name != null) {
            if (!COMPONENT_NAME.matcher(name).matches()) {
                throw new ToolException("`" + name + "` is not a valid component name; names are letters, digits and _, starting with a letter.");
            }
            if (network.hasTAPNCalled(name)) throw new ToolException("there is already a component named `" + name + "`.");
        } else {
            name = source.name() + "Copy";
            if (network.hasTAPNCalled(name)) {
                int i = 2;
                while (network.hasTAPNCalled(name + i)) i++;
                name = name + i;
            }
        }
        Template template = template(source).copy();
        Map<TimedTransition, SharedTransition> shared = new LinkedHashMap<>();
        for (TimedTransition t : template.model().transitions()) {
            if (t.isShared()) shared.put(t, t.sharedTransition());
        }
        // already done by the copy: recorded so that undo and abort unshare the copies again (and redo shares them again)
        tx.record(new Command() {
            @Override
            public void undo() {
                for (TimedTransition t : shared.keySet()) t.unshare();
            }

            @Override
            public void redo() {
                shared.forEach((t, s) -> s.makeShared(t));
            }
        });
        template.model().setName(name);
        TemplateExplorer explorer = tab.getTemplateExplorer();
        execute(new AddTemplateCommand(explorer, template, tx.document().components().size()));
        tab.getNameGenerator().add(template.model());
        tab.getNameGenerator().updateTemplateIndex(template.model().name());
        TimedArcPetriNet c = template.model();
        String from = describe(source);
        defineAs(op, c, null, c.name());
        report(() -> "Copied " + from + " as component " + uid(c) + " " + c.name() + " (" + c.places().size() + " places, "
                + c.transitions().size() + " transitions).",
            "Copied " + from + " as component " + c.name() + " (deleted again later in this call).");
    }

    private void addPlace(Map<?, ?> op) throws ToolException {
        TimedArcPetriNet c = component(string(op, "component"));
        String name = string(op, "name");
        if (name != null) {
            checkName(name, "place");
            checkFreeIn(c, name);
        }
        Integer tokens = bounded(op, "tokens", MAX_TOKENS);
        lensFields.checkTokens(op, null);
        List<BigDecimal> ages = ages(op);
        TimeInvariant invariant = op.get("invariant") == null ? null : invariant(string(op, "invariant"));
        Point at = position(op, null);

        DataLayer layer = template(c).guiModel();
        tab.getNameGenerator().add(c);
        TimedPlaceComponent object = tab.guiModelManager.addNewTimedPlace(layer, at != null ? at : new Point(MARGIN, MARGIN)).result;
        TimedPlace place = object.underlyingPlace();
        if (name != null) {
            // a new place: setting the name directly is undone with the place
            place.setName(name);
            tab.getNameGenerator().updateIndices(c, name);
        }
        if (tokens != null && tokens > 0) execute(new TimedPlaceMarkingEditCommand(object, tokens));
        if (ages != null && !ages.isEmpty()) setAges(object, ages);
        if (invariant != null && !invariant.equals(place.invariant())) execute(new ChangedInvariantCommand(place, place.invariant(), invariant));
        if (ages != null) checkAges(place);
        List<String> colors = lensFields.placeColors(op, place);
        if (at == null) autoPlace(op, object, c);
        newLabels.put(object, template(c));

        defineAs(op, place, c, place.name());
        String details = (tokens != null && tokens > 0 ? ", " + tokens + (tokens == 1 ? " token" : " tokens") : "")
            + (ages != null && !ages.isEmpty() ? ", tokens " + tokensText(place) : "")
            + (invariant != null && !invariant.equals(TimeInvariant.LESS_THAN_INFINITY) ? ", invariant " + invariant : "")
            + (colors.isEmpty() ? "" : ", " + String.join(", ", colors).replace("type dot -> ", "type ").replace("marking empty -> ", "marking ")
                .replace("color invariants none -> ", "color invariants "));
        Supplier<String> position = at(object);
        String grid = gridNote(op, at);
        report(() -> "Added place " + uid(object.underlyingPlace()) + " " + object.underlyingPlace().name() + where(c) + position.get() + grid + details + ".",
            "Added place " + uid(place) + " " + place.name() + where(c) + details + " (deleted again later in this call).");
    }

    private void addTransition(Map<?, ?> op) throws ToolException {
        TimedArcPetriNet c = component(string(op, "component"));
        String name = string(op, "name");
        if (name != null) {
            checkName(name, "transition");
            checkFreeIn(c, name);
        }
        boolean urgent = Boolean.TRUE.equals(bool(op, "urgent"));
        if (urgent) requireTimed("urgent transitions");
        Point at = position(op, null);

        DataLayer layer = template(c).guiModel();
        tab.getNameGenerator().add(c);
        boolean uncontrollable = LensFields.uncontrollable(op);
        TimedTransitionComponent object = tab.guiModelManager.addNewTimedTransitions(layer, at != null ? at : new Point(MARGIN, MARGIN), urgent, uncontrollable).result;
        TimedTransition transition = object.underlyingTransition();
        if (name != null) {
            transition.setName(name);
            tab.getNameGenerator().updateIndices(c, name);
        }
        List<String> fields = lensFields.transitionFields(op, transition, true);
        if (at == null) autoPlace(op, object, c);
        newLabels.put(object, template(c));

        defineAs(op, transition, c, transition.name());
        Supplier<String> position = at(object);
        String details = (uncontrollable ? ", uncontrollable" : "") + (fields.isEmpty() ? "" : ", " + String.join(", ", fields));
        String grid = gridNote(op, at);
        report(() -> "Added " + (urgent ? "urgent " : "") + "transition " + uid(transition) + " " + transition.name() + where(c) + position.get() + grid + details + ".",
            "Added " + (urgent ? "urgent " : "") + "transition " + uid(transition) + " " + transition.name() + where(c) + details + " (deleted again later in this call).");
    }

    private void addArc(Map<?, ?> op) throws ToolException {
        String kind = required(op, "kind");
        String fromRef = required(op, "from");
        String toRef = required(op, "to");
        String viaRef = string(op, "via");
        boolean transport = kind.equals("transport");
        if (transport && viaRef == null) throw new ToolException("a transport arc needs `via`, the transition it goes through (from=place, via=transition, to=place).");
        if (!transport && viaRef != null) throw new ToolException("`via` is only for transport arcs.");
        if (transport) requireTimed("transport arcs");
        if ((op.get("interval") != null || op.get("colorIntervals") != null) && (kind.equals("output") || kind.equals("inhibitor"))) {
            throw new ToolException("an " + kind + " arc has no interval; intervals are on input and transport arcs.");
        }
        TimeInterval interval = op.get("interval") == null ? null : interval(string(op, "interval"));
        Weight weight = op.get("weight") == null ? null : weight(op);
        boolean coloredInhibitor = tab.lens.isColored() && kind.equals("inhibitor");
        if (tab.lens.isColored() && weight != null && !coloredInhibitor) throw new ToolException(COLORED_WEIGHT);

        Node from = node(fromRef, kind.equals("output") ? ElementResolver.Kind.TRANSITION : ElementResolver.Kind.PLACE);
        Node to = node(transport ? viaRef : toRef, kind.equals("output") ? ElementResolver.Kind.PLACE : ElementResolver.Kind.TRANSITION);
        Node place = kind.equals("output") ? to : from;
        Node transition = kind.equals("output") ? from : to;
        Node destination = transport ? node(toRef, ElementResolver.Kind.PLACE) : null;

        TimedArcPetriNet c = arcComponent(place, transition, destination);
        TimedTransitionComponent t = transitionObject(concreteTransition(transition, c));
        TimedPlaceComponent p = placeObject((TimedPlace) place.element(), c);
        DataLayer layer = template(c).guiModel();
        String sourceName = kind.equals("output") ? t.underlyingTransition().name() : p.underlyingPlace().name();
        String targetName = kind.equals("output") ? p.underlyingPlace().name() : t.underlyingTransition().name();

        TimedOutputArcComponent arc;
        Result<? extends TimedOutputArcComponent, ModelViolation> result = switch (kind) {
            case "input" -> tab.guiModelManager.addTimedInputArc(layer, p, t, null);
            case "output" -> tab.guiModelManager.addTimedOutputArc(layer, t, p, null);
            case "inhibitor" -> tab.guiModelManager.addInhibitorArc(layer, p, t, null);
            default -> tab.guiModelManager.addTimedTransportArc(layer, p, t, placeObject((TimedPlace) destination.element(), c), null, null);
        };
        if (result.hasErrors) {
            String target = transport ? targetName + " (or from " + targetName + " to " + ((TimedPlace) destination.element()).name() + ")" : targetName;
            throw new ToolException(violation(result, sourceName, target));
        }
        arc = result.result;
        if (interval != null || (weight != null && !coloredInhibitor)) {
            TimeInterval newInterval = interval != null ? interval : arc instanceof TimedInputArcComponent in ? in.getGuard() : null;
            tx.record(arc.setGuardAndWeight(newInterval, weight != null && !coloredInhibitor ? weight : arc.getWeight()));
        }
        Object model = underlying(arc);
        newArcLabels.put(model, c);
        newArcOrder.add(model);
        String expression;
        if (coloredInhibitor) {
            expression = lensFields.coloredInhibitor(op, (TimedInhibitorArc) model, arc, weight, false).stream()
                .anyMatch(change -> change.startsWith("expression ")) ? "set" : null;
            weight = arc.getWeight().nameForSaving(true).equals("1") ? null : arc.getWeight();
        } else {
            expression = lensFields.arcExpression(op, model, arc);
        }
        String colorIntervals = lensFields.colorIntervals(op, model, arc);
        defineAs(op, model, c, null);
        String details = (interval != null ? " " + interval : "") + (weight != null ? " weight " + weight.nameForSaving(true) : "")
            + (expression != null ? " expression " + LensFields.expressionText(model) : "")
            + (colorIntervals != null ? " " + colorIntervals.replaceFirst("^color intervals none -> ", "color intervals ") : "");
        boolean given = interval != null, weighted = weight != null, expressed = expression != null, colored = colorIntervals != null;
        report(() -> {
            Object now = current(model);
            // after a kind change in this call, what the arc has now (an inhibitor arc has no interval)
            return "Added " + describe(now) + (now == model ? details : arcDetails(now, given, weighted, expressed, colored)) + ".";
        }, "Added " + describe(model) + details + " (deleted again later in this call).");
    }

    /** The interval, weight, expression and color intervals an arc has now, each only if the add gave it. */
    private static String arcDetails(Object arc, boolean interval, boolean weight, boolean expression, boolean colorIntervals) {
        List<ColoredTimeInterval> ctis = arc instanceof TransportArc t ? t.getColorTimeIntervals()
            : arc instanceof TimedInputArc in && !(arc instanceof TimedInhibitorArc) ? in.getColorTimeIntervals() : null;
        TimeInterval i = arc instanceof TransportArc t ? t.interval() : arc instanceof TimedInputArc in && !(arc instanceof TimedInhibitorArc) ? in.interval() : null;
        Weight w = arc instanceof TransportArc t ? t.getWeight() : arc instanceof TimedInputArc in ? in.getWeight() : ((TimedOutputArc) arc).getWeight();
        return (interval && i != null ? " " + i : "") + (weight ? " weight " + w.nameForSaving(true) : "")
            + (expression ? " expression " + LensFields.expressionText(arc) : "")
            + (colorIntervals && ctis != null && !ctis.isEmpty() ? " color intervals " + LensFields.intervalsText(ctis) : "");
    }

    /** The component an arc between these elements goes in; errors when they are in different components. */
    private TimedArcPetriNet arcComponent(Node place, Node transition, Node destination) throws ToolException {
        List<Node> nodes = new ArrayList<>(List.of(place, transition));
        if (destination != null) nodes.add(destination);
        TimedArcPetriNet c = null;
        Node first = null;
        for (Node n : nodes) {
            TimedArcPetriNet nc = componentOf(n);
            if (nc == null) continue;
            if (c != null && nc != c) {
                throw new ToolException(describe(first.element()) + " is in component " + c.name() + " but " + describe(n.element())
                    + " is in " + nc.name() + "; an arc connects elements of the same component.");
            }
            c = nc;
            first = n;
        }
        if (c == null) {
            throw new ToolException("all ends of the arc are shared; name the component, like Component.Name, for at least one of them.");
        }
        for (Node n : nodes) {
            if (n.element() instanceof SharedPlace p && !c.places().contains(p)) {
                throw new ToolException(describe(p) + " is not used in component " + c.name() + "; add a place there and share it with "
                    + "sharedName " + p.name() + " first.");
            }
        }
        return c;
    }

    private TimedTransition concreteTransition(Node transition, TimedArcPetriNet c) throws ToolException {
        if (transition.element() instanceof TimedTransition t) return t;
        SharedTransition shared = (SharedTransition) transition.element();
        for (TimedTransition t : transitionsSharing(shared)) {
            if (t.model() == c) return t;
        }
        throw new ToolException(describe(shared) + " is not used in component " + c.name() + ".");
    }

    private void addNote(Map<?, ?> op) throws ToolException {
        TimedArcPetriNet c = component(string(op, "component"));
        String text = noteText(op);
        Point at = notePosition(op, null);
        Integer width = noteWidth(op);
        Integer height = bounded(op, "height", MAX_COORDINATE);
        boolean border = !Boolean.FALSE.equals(bool(op, "border"));
        int w = width != null ? width : defaultNoteWidth(text);
        int h = Math.max(height != null ? height : 0, fittedNoteHeight(text, w));

        AnnotationNote note = new AnnotationNote(text, 0, 0, w, h, border);
        Point position = at != null ? at : new Point(MARGIN, MARGIN);
        new NoteEditCommand.State(text, position.x, position.y, w, h, border).applyTo(note);
        tab.guiModelManager.addAnnotationNote(template(c).guiModel(), note);
        if (at == null) notesToPlace.add(note);
        // a new note: setting the background directly is undone with the note
        if (!noteBackground(op, true)) note.changeBackground();

        defineAs(op, note, c, null);
        String shortText = NetSummary.noteText(text);
        report(() -> "Added note " + uid(note) + " \"" + shortText + "\"" + where(c) + " " + NetSummary.noteBox(note) + (note.isFilled() ? "" : ", transparent") + ".",
            "Added note \"" + shortText + "\"" + where(c) + " (deleted again later in this call).");
    }

    /** The note text given as `text`: required, not blank. */
    private static String noteText(Map<?, ?> op) throws ToolException {
        Object value = op.get("text");
        String text = value == null ? "" : value.toString().strip();
        if (text.isEmpty()) throw new ToolException("`text` is missing; a note needs some text.");
        return text;
    }

    /** The note width given as `width`, or null; at least TAPAAL's minimum note width. */
    private static Integer noteWidth(Map<?, ?> op) throws ToolException {
        Integer width = bounded(op, "width", MAX_COORDINATE);
        if (width != null && width < Constants.ANNOTATION_MIN_WIDTH) {
            throw new ToolException("`width` must be at least " + Constants.ANNOTATION_MIN_WIDTH + ".");
        }
        return width;
    }

    /** The position given by x and y (one of them may be left out when the note has a position), or null. */
    private static Point notePosition(Map<?, ?> op, AnnotationNote current) throws ToolException {
        Integer x = bounded(op, "x", MAX_COORDINATE);
        Integer y = bounded(op, "y", MAX_COORDINATE);
        if (x == null && y == null) return null;
        if (current == null && (x == null || y == null)) throw new ToolException("give both x and y, or neither.");
        // only a coordinate that is given goes on the grid; the other stays as it is
        return new Point(x != null ? Grid.align(x, 100) : current.getOriginalX(), y != null ? Grid.align(y, 100) : current.getOriginalY());
    }

    /** The background given as `background` ("solid" or "transparent") as filled or not, or {@code current} when not given. */
    private static boolean noteBackground(Map<?, ?> op, boolean current) throws ToolException {
        Object value = op.get("background");
        if (value == null) return current;
        if ("solid".equals(value)) return true;
        if ("transparent".equals(value)) return false;
        throw new ToolException("`background` must be \"solid\" or \"transparent\", not `" + value + "`.");
    }

    private void updateNote(Map<?, ?> op, AnnotationNote note, List<String> changes) throws ToolException {
        NoteEditCommand.State old = NoteEditCommand.State.of(note);
        String text = op.get("text") != null ? noteText(op) : old.text();
        Point at = notePosition(op, note);
        if (at != null) notesToPlace.remove(note); // a new note moved in the same edit stays where it was moved to
        Integer width = noteWidth(op);
        Integer height = bounded(op, "height", MAX_COORDINATE);
        Boolean border = bool(op, "border");
        int w = width != null ? width : old.width();
        int h;
        if (height != null) h = Math.max(height, fittedNoteHeight(text, w));
        else if (!text.equals(old.text()) || w != old.width()) h = fittedNoteHeight(text, w);
        else h = old.height();
        NoteEditCommand.State next = new NoteEditCommand.State(text, at != null ? at.x : old.x(), at != null ? at.y : old.y(), w, h,
            border != null ? border : old.border());
        boolean filled = noteBackground(op, note.isFilled());
        if (filled != note.isFilled()) {
            changes.add("background " + (note.isFilled() ? "solid" : "transparent") + " -> " + (filled ? "solid" : "transparent"));
            execute(new NoteBackgroundCommand(note, filled));
        }
        if (next.equals(old)) return;
        execute(new NoteEditCommand(note, next));
        if (!next.text().equals(old.text())) changes.add("text -> \"" + NetSummary.noteText(next.text()) + "\"");
        if (next.x() != old.x() || next.y() != old.y()) changes.add("moved to (" + note.getOriginalX() + ", " + note.getOriginalY() + ")" + gridNote(op, at));
        if (next.width() != old.width() || next.height() != old.height()) {
            changes.add("size " + old.width() + "x" + old.height() + " -> " + note.getNoteWidth() + "x" + note.getNoteHeight());
        }
        if (next.border() != old.border()) changes.add(next.border() ? "border on" : "border off");
    }

    private void update(Map<?, ?> op) throws ToolException {
        String ref = required(op, "target");
        Node node = node(ref, ElementResolver.Kind.ELEMENT);
        Object element = node.element();
        List<String> valid;
        if (element instanceof SharedPlace) valid = node.component() != null ? List.of("name", "tokens", "invariant", "type", "marking", "colorInvariants", "x", "y",
            "showName", "nameOffsetX", "nameOffsetY") : List.of("name", "tokens", "invariant", "type", "marking", "colorInvariants");
        else if (element instanceof TimedPlace) valid = List.of("name", "tokens", "invariant", "type", "marking", "colorInvariants", "x", "y", "showName", "nameOffsetX", "nameOffsetY");
        else if (element instanceof TimedTransition) valid = List.of("name", "urgent", "guard", "distribution", "weight", "firingMode", "controllable", "x", "y",
            "angle", "showName", "nameOffsetX", "nameOffsetY");
        else if (element instanceof SharedTransition) valid = List.of("name", "urgent", "guard", "distribution", "weight", "firingMode", "controllable");
        else if (element instanceof TimedArcPetriNet) valid = List.of("name", "active", "position");
        else if (element instanceof AnnotationNote) valid = List.of("text", "x", "y", "width", "height", "border", "background");
        else valid = arcFields(element, string(op, "kind"));
        List<String> given = new ArrayList<>();
        for (String field : FIELDS.get("update")) {
            if (!field.equals("target") && op.get(field) != null) given.add(field);
        }
        for (String field : given) {
            if (!valid.contains(field)) {
                String kind = op.get("kind") != null && valid.contains("kind") ? string(op, "kind") + " arc" : describe(element).replaceFirst(" [ptsacn][0-9]+.*", "");
                throw new ToolException((kind.matches("[aeiou].*") ? "an " : "a ") + kind + " has no field `" + field + "` to update; its fields are " + String.join(", ", lensFields.applicable(element instanceof TimedTransition || element instanceof SharedTransition ? "addTransition" : "update", valid))
                    + (element instanceof SharedPlace && node.component() == null && (field.equals("x") || field.equals("y"))
                    ? " (for a position, name the place in one component, like Component.Name)" : "")
                    + ((element instanceof SharedPlace && node.component() == null || element instanceof SharedTransition)
                        && (field.equals("angle") || LayoutFields.NAME_LABEL.contains(field))
                    ? " (it is drawn in each component; name the " + (element instanceof SharedPlace ? "place" : "transition")
                        + " in one component, like Component.Name)" : "") + ".");
            }
        }
        if (given.isEmpty()) throw new ToolException("nothing to update; give one of " + String.join(", ", valid) + ".");

        String before = describe(element);
        List<String> changes = new ArrayList<>();
        if (element instanceof TimedPlace place) updatePlace(op, node, place, changes);
        else if (element instanceof TimedTransition || element instanceof SharedTransition) updateTransition(op, element, changes);
        else if (element instanceof TimedArcPetriNet c) updateComponent(op, c, changes);
        else if (element instanceof AnnotationNote note) updateNote(op, note, changes);
        else updateArc(op, element, changes);
        if (!changes.isEmpty()) report.add(() -> "Updated " + before + ": " + String.join(", ", changes) + ".");
    }

    private void updatePlace(Map<?, ?> op, Node node, TimedPlace place, List<String> changes) throws ToolException {
        lensFields.checkTokens(op, place);
        String name = string(op, "name");
        if (name != null && !name.equals(place.name())) {
            checkName(name, "place");
            if (place instanceof SharedPlace shared) {
                if (network.isNameUsed(name)) throw new ToolException("`" + name + "` is already the name of a place or transition.");
                execute(new RenameSharedPlaceCommand(shared, tab.getSharedPlacesAndTransitionsPanel().sharedPlacesListModel(), tab, place.name(), name));
                tab.getNameGenerator().updateIndicesForAllModels(name);
            } else {
                TimedArcPetriNet c = ((LocalTimedPlace) place).model();
                checkFreeIn(c, name);
                execute(new RenameTimedPlaceCommand(tab, (LocalTimedPlace) place, place.name(), name));
                tab.getNameGenerator().updateIndices(c, name);
            }
            changes.add("renamed to " + name);
        }
        Integer tokens = bounded(op, "tokens", MAX_TOKENS);
        List<BigDecimal> ages = ages(op);
        // as the place editor: a number of tokens for a place with aged tokens gives it that many tokens of age 0
        if (tokens != null && hasAgedTokens(place)) ages = new ArrayList<>(Collections.nCopies(tokens, BigDecimal.ZERO));
        if (ages != null && !sortedAges(place.tokens()).equals(sorted(ages))) {
            String old = tokensText(place);
            setAges(markingObject(place, node), ages);
            changes.add("tokens " + old + " -> " + tokensText(place));
        } else if (ages == null && tokens != null && tokens != place.numberOfTokens()) {
            TimedPlaceComponent object = markingObject(place, node);
            int old = place.numberOfTokens();
            execute(new TimedPlaceMarkingEditCommand(object, tokens - old));
            changes.add("tokens " + old + " -> " + tokens);
        }
        if (op.get("invariant") != null) {
            TimeInvariant invariant = invariant(string(op, "invariant"));
            checkUrgentTransportInto(place, invariant, "");
            if (!invariant.equals(place.invariant())) {
                changes.add("invariant " + place.invariant() + " -> " + invariant);
                execute(new ChangedInvariantCommand(place, place.invariant(), invariant));
            }
        }
        if (ages != null || op.get("invariant") != null) checkAges(place);
        changes.addAll(lensFields.placeColors(op, place));
        if (op.get("x") != null || op.get("y") != null) {
            TimedArcPetriNet c = place instanceof LocalTimedPlace local ? local.model() : node.component();
            move(op, placeObject(place, c), changes);
        }
        if (LayoutFields.anyGiven(op, LayoutFields.NAME_LABEL)) {
            TimedArcPetriNet c = place instanceof LocalTimedPlace local ? local.model() : node.component();
            PlaceTransitionObject object = placeObject(place, c);
            layoutFields.nameLabel(op, object, changes);
            keepLabel(op, object);
        }
    }

    /** A new element whose label offset an update of this call gives keeps it: its label is not placed at the end. */
    private void keepLabel(Map<?, ?> op, PlaceTransitionObject object) {
        if (op.get("nameOffsetX") != null || op.get("nameOffsetY") != null) newLabels.remove(object);
    }

    private void move(Map<?, ?> op, PlaceTransitionObject object, List<String> changes) throws ToolException {
        // an element added in this edit without x and y is placed where it is moved to now, not automatically after it
        toPlace.remove(object);
        Point to = position(op, object);
        if (to.x != object.getOriginalX() || to.y != object.getOriginalY()) {
            execute(new GridKeepingMove(object, to, tab.drawingSurface()));
            changes.add("moved to (" + object.getOriginalX() + ", " + object.getOriginalY() + ")" + gridNote(op, to));
        }
    }

    private void updateTransition(Map<?, ?> op, Object element, List<String> changes) throws ToolException {
        String name = string(op, "name");
        String oldName = element instanceof SharedTransition s ? s.name() : ((TimedTransition) element).name();
        if (name != null && !name.equals(oldName)) {
            checkName(name, "transition");
            if (element instanceof SharedTransition shared) {
                if (network.isNameUsed(name)) throw new ToolException("`" + name + "` is already the name of a place or transition.");
                execute(new RenameSharedTransitionCommand(shared, tab, oldName, name, tab.getSharedPlacesAndTransitionsPanel().sharedTransitionsListModel()));
                tab.getNameGenerator().updateIndicesForAllModels(name);
            } else {
                TimedTransition t = (TimedTransition) element;
                if (t.isShared()) {
                    throw new ToolException(describe(t) + " is shared as " + uid(t.sharedTransition()) + "; rename " + uid(t.sharedTransition())
                        + " (all components), or unshare it first.");
                }
                checkFreeIn(t.model(), name);
                execute(new RenameTimedTransitionCommand(tab, t, oldName, name));
                tab.getNameGenerator().updateIndices(t.model(), name);
            }
            changes.add("renamed to " + name);
        }
        Boolean urgent = bool(op, "urgent");
        if (urgent != null) {
            if (urgent) requireTimed("urgent transitions");
            List<TimedTransition> transitions = element instanceof SharedTransition s ? transitionsSharing(s) : List.of((TimedTransition) element);
            if (transitions.isEmpty()) throw new ToolException(describe(element) + " is not used in any component.");
            if (transitions.get(0).isUrgent() != urgent) {
                // urgency of a shared transition is set through one of its component transitions
                var result = tab.guiModelManager.toggleUrgentTrans(List.of(transitionObject(transitions.get(0))));
                if (result.hasErrors) {
                    throw new ToolException(describe(element) + " cannot be urgent: its incoming arcs must all have the interval [0,inf).");
                }
                changes.add(urgent ? "now urgent" : "no longer urgent");
            }
        }
        changes.addAll(lensFields.transitionFields(op, element, false));
        if (element instanceof TimedTransition t && (op.get("x") != null || op.get("y") != null)) {
            move(op, transitionObject(t), changes);
        }
        if (element instanceof TimedTransition t) {
            layoutFields.angle(op, transitionObject(t), changes);
            if (LayoutFields.anyGiven(op, LayoutFields.NAME_LABEL)) {
                layoutFields.nameLabel(op, transitionObject(t), changes);
                keepLabel(op, transitionObject(t));
            }
        }
    }

    private void updateComponent(Map<?, ?> op, TimedArcPetriNet c, List<String> changes) throws ToolException {
        String name = string(op, "name");
        if (name != null && !name.equals(c.name())) {
            if (!COMPONENT_NAME.matcher(name).matches()) {
                throw new ToolException("`" + name + "` is not a valid component name; names are letters, digits and _, starting with a letter.");
            }
            if (network.hasTAPNCalled(name)) throw new ToolException("there is already a component named `" + name + "`.");
            execute(new RenameTemplateCommand(tab.getTemplateExplorer(), tab, c, c.name(), name));
            tab.getNameGenerator().updateTemplateIndex(name);
            changes.add("renamed to " + name);
        }
        Object position = op.get("position");
        if (position != null) {
            List<TimedArcPetriNet> components = tx.document().components();
            if (!(position instanceof Number n) || n.doubleValue() != n.intValue() || n.intValue() < 1 || n.intValue() > components.size()) {
                throw new ToolException("`position` must be a whole number from 1 to " + components.size() + ", not " + position + ".");
            }
            int from = components.indexOf(c);
            int to = n.intValue() - 1;
            // the Components panel's up and down buttons, one step each
            for (int i = from; i != to; i += from < to ? 1 : -1) {
                execute(from < to ? new MoveElementDownCommand(tab.getTemplateExplorer(), i, i + 1) : new MoveElementUpCommand(tab.getTemplateExplorer(), i, i - 1));
            }
            if (from != to) {
                List<String> order = new ArrayList<>();
                for (TimedArcPetriNet each : tx.document().components()) order.add(each.name());
                changes.add("moved to position " + n.intValue() + "; the components are now " + String.join(", ", order));
            }
        }
        Boolean active = bool(op, "active");
        if (active != null && active != c.isActive()) {
            execute(new ToggleTemplateActivationCommand(tab.getTemplateExplorer(), template(c), active));
            changes.add(active ? "now active" : "now inactive");
            toggleAffectedQueries(changes);
        }
    }

    /** As TemplateExplorer.toggleAffectedQueries: a query is active unless it names a place of an inactive component. */
    private void toggleAffectedQueries(List<String> changes) {
        List<SetQueriesCommand.State> before = new ArrayList<>();
        List<SetQueriesCommand.State> after = new ArrayList<>();
        List<String> toggled = new ArrayList<>();
        for (TAPNQuery q : tab.queries()) {
            SetQueriesCommand.State state = SetQueriesCommand.State.of(q);
            before.add(state);
            boolean active = NewQuery.derivedActive(q.getProperty(), network);
            after.add(new SetQueriesCommand.State(q, state.name(), state.property(), active, state.options()));
            if (active != q.isActive()) toggled.add("query " + ids().ofQuery(q) + " \"" + q.getName() + "\" now " + (active ? "active" : "inactive"));
        }
        if (toggled.isEmpty()) return;
        execute(new SetQueriesCommand(tab, before, after));
        changes.addAll(toggled);
    }

    private void updateArc(Map<?, ?> op, Object element, List<String> changes) throws ToolException {
        String kind = string(op, "kind");
        Object arc = element;
        if (kind != null && !kind.equals(arcKind(element))) {
            arc = changeKind(op, element, kind, changes);
            // "as" names and "Added:" follow the arc to its new kind
            replaced(element, arc);
            replacedBy.put(element, arc);
        }
        TimeInterval interval = op.get("interval") == null ? null : interval(string(op, "interval"));
        Weight weight = op.get("weight") == null ? null : weight(op);
        boolean coloredInhibitor = tab.lens.isColored() && arc instanceof TimedInhibitorArc;
        if (tab.lens.isColored() && weight != null && !coloredInhibitor) throw new ToolException(COLORED_WEIGHT);
        TimedOutputArcComponent object = arcObject(arc, ((TAPNElement) arc).model());
        if (coloredInhibitor) {
            // an older arc whose expression is not one color can still be moved and relabelled
            if (weight != null || op.get("expression") != null || arc != element) {
                changes.addAll(lensFields.coloredInhibitor(op, (TimedInhibitorArc) arc, object, weight, arc != element));
            }
            weight = null;
        } else {
            String expression = lensFields.arcExpression(op, arc, object);
            if (expression != null) changes.add(expression);
            if (tab.lens.isColored() && arc != element && !object.getWeight().nameForSaving(true).equals("1")) {
                // an inhibitor arc's weight, which a colored net's other arcs do not have
                String old = object.getWeight().nameForSaving(true);
                tx.record(object.setGuardAndWeight(object instanceof TimedInputArcComponent in ? in.getGuard() : null, new IntWeight(1)));
                changes.add("weight " + old + " -> 1 (in a colored net only inhibitor arcs have a weight; this arc counts its tokens by its expression)");
            }
        }
        String colorIntervals = lensFields.colorIntervals(op, arc, object);
        if (colorIntervals != null) changes.add(colorIntervals);
        TimeInterval oldInterval = object instanceof TimedInputArcComponent in ? in.getGuard() : null;
        Weight oldWeight = object.getWeight();
        boolean newInterval = interval != null && !interval.equals(oldInterval);
        boolean newWeight = weight != null && !weight.nameForSaving(true).equals(oldWeight.nameForSaving(true));
        if (newInterval || newWeight) {
            tx.record(object.setGuardAndWeight(newInterval ? interval : oldInterval, newWeight ? weight : oldWeight));
            if (newInterval) changes.add("interval " + oldInterval + " -> " + interval);
            if (newWeight) changes.add("weight " + oldWeight.nameForSaving(true) + " -> " + weight.nameForSaving(true));
        }
        layoutFields.arc(op, arc, arcObjects(arc, ((TAPNElement) arc).model()), changes);
        if (op.get("nameOffsetX") != null || op.get("nameOffsetY") != null) keptArcLabels.add(arc);
    }

    // ---------------------------------------------------------------- arc kinds

    private static String arcKind(Object arc) {
        if (arc instanceof TransportArc) return "transport";
        if (arc instanceof TimedInhibitorArc) return "inhibitor";
        if (arc instanceof TimedInputArc) return "input";
        return "output";
    }

    /** The fields update takes for an arc that is (or, with kind, becomes) an arc of that kind. */
    private static List<String> arcFields(Object arc, String kind) {
        String k = kind != null ? kind : arcKind(arc);
        List<String> fields = new ArrayList<>(List.of("kind"));
        if (k.equals("transport") && !(arc instanceof TransportArc)) fields.add("to");
        if (k.equals("input") || k.equals("transport")) fields.addAll(List.of("interval", "colorIntervals"));
        fields.addAll(List.of("weight", "expression", "bends", "curvedEnd", "nameOffsetX", "nameOffsetY"));
        if (k.equals("transport")) fields.add("half");
        return fields;
    }

    /**
     * Changes the kind of {@code arc} by deleting it and adding the new arc(s) with TAPAAL's commands, keeping its ends, weight,
     * interval, expressions, bends and label where the new kind has them: input and inhibitor turn into each other, an input
     * arc becomes a transport arc with `to` (taking in an output arc from its transition to that place, if there is one),
     * and a transport arc becomes an input arc and an output arc. The arc keeps its uid; returns the new (first) arc.
     */
    private Object changeKind(Map<?, ?> op, Object arc, String kind, List<String> changes) throws ToolException {
        String old = arcKind(arc);
        String what = describe(arc);
        if (!List.of("input", "output", "inhibitor", "transport").contains(kind)) {
            throw new ToolException("`kind` must be input, inhibitor, transport or output, not `" + kind + "`.");
        }
        if (old.equals("output") || kind.equals("output")) {
            throw new ToolException(what + " cannot become " + (kind.equals("output") ? "an output" : "an " + kind) + " arc: an output arc goes from a "
                + "transition to a place, input, inhibitor and transport arcs from a place to a transition"
                + (old.equals("transport") ? " (kind input splits a transport arc into an input arc and an output arc)" : "")
                + "; to turn an arc around, delete it and add a new one.");
        }
        if (kind.equals("transport") && old.equals("inhibitor")) {
            throw new ToolException(what + " cannot become a transport arc directly; make it an input arc first.");
        }
        if (kind.equals("inhibitor") && old.equals("transport")) {
            throw new ToolException(what + " cannot become an inhibitor arc directly; kind input first splits it into an input arc and an output arc.");
        }
        if (kind.equals("transport")) requireTimed("transport arcs");
        TimedArcPetriNet c = ((TAPNElement) arc).model();
        Template template = template(c);
        String uid = uid(arc);
        boolean grid = Grid.isEnabled();
        // the new arcs keep the old points exactly, as when TAPAAL loads them
        Grid.disableGrid();
        try {
            if (old.equals("transport")) return splitTransport((TransportArc) arc, template, uid, changes);
            TimedInputArcComponent object = (TimedInputArcComponent) arcObject(arc, c);
            if (kind.equals("transport")) return toTransport(op, (TimedInputArc) arc, object, template, uid, changes);

            TimedInputArc in = (TimedInputArc) arc;
            TimedPlaceComponent p = (TimedPlaceComponent) object.getSource();
            TimedTransitionComponent t = (TimedTransitionComponent) object.getTarget();
            boolean intervalDropped = !in.interval().equals(TimeInterval.ZERO_INF);
            boolean colorIntervalsDropped = in.getColorTimeIntervals() != null && !in.getColorTimeIntervals().isEmpty();
            deleteObject(object, template);
            Result<? extends TimedInputArcComponent, ModelViolation> result = kind.equals("inhibitor")
                ? tab.guiModelManager.addInhibitorArc(template.guiModel(), p, t, object.getArcPath())
                : tab.guiModelManager.addTimedInputArc(template.guiModel(), p, t, object.getArcPath());
            if (result.hasErrors) throw new ToolException(violation(result, p.underlyingPlace().name(), t.underlyingTransition().name()));
            TimedInputArcComponent made = result.result;
            TimedInputArc model = made instanceof TimedInhibitorArcComponent i ? i.underlyingTimedInhibitorArc() : made.underlyingTimedInputArc();
            model.setUid(uid);
            tx.record(made.setGuardAndWeight(made.getGuard(), object.getWeight()));
            if (tab.lens.isColored() && in.getArcExpression() != null) execute(new SetArcExpressionCommand(made, made.getExpression(), in.getArcExpression().deepCopy()));
            copyLabel(object, made);
            changes.add("kind " + old + " -> " + kind + (intervalDropped ? " (an inhibitor arc has no interval, so " + in.interval() + " is gone)" : "")
                + (colorIntervalsDropped ? " (its color intervals are gone)" : ""));
            return model;
        } finally {
            if (grid) Grid.enableGrid();
        }
    }

    /** An input arc becomes a transport arc to the place `to`; an output arc from its transition to that place becomes its second half. */
    private Object toTransport(Map<?, ?> op, TimedInputArc in, TimedInputArcComponent object, Template template, String uid, List<String> changes)
        throws ToolException {
        String toRef = string(op, "to");
        TimedTransition transition = in.destination();
        if (toRef == null) {
            throw new ToolException("a transport arc moves the tokens it takes to a place: give `to`, the place it puts them in (an output arc from "
                + transition.name() + " to that place, if any, becomes its second half).");
        }
        TimedArcPetriNet c = template.model();
        Node to = node(toRef, ElementResolver.Kind.PLACE);
        TimedPlace destination = (TimedPlace) to.element();
        if (!c.places().contains(destination)) {
            throw new ToolException(describe(destination) + " is not in component " + c.name() + ", where " + describe(in) + " is.");
        }
        TimedOutputArc partner = null;
        for (TimedOutputArc o : c.outputArcs()) {
            if (o.source() == transition && o.destination() == destination) partner = o;
        }
        ArcExpression inExpression = in.getArcExpression();
        ArcExpression outExpression = null;
        if (partner != null && !tab.lens.isColored() && !partner.getWeight().nameForSaving(true).equals(in.getWeight().nameForSaving(true))) {
            throw new ToolException("a transport arc puts as many tokens as it takes, but " + describe(in) + " has weight " + in.getWeight().nameForSaving(true)
                + " and " + describe(partner) + " has weight " + partner.getWeight().nameForSaving(true) + "; give them the same weight first.");
        }
        if (tab.lens.isColored()) {
            if (!(inExpression instanceof NumberOfExpression a)) {
                throw new ToolException("a transport arc takes a number of tokens of one color expression, like 1'x, but " + describe(in)
                    + " has the expression " + inExpression + "; change it first.");
            }
            if (partner != null) {
                outExpression = partner.getExpression();
                if (!(outExpression instanceof NumberOfExpression b) || !a.getNumber().equals(b.getNumber())) {
                    throw new ToolException("a transport arc puts as many tokens as it takes, like 1'x -> 1'x, but " + describe(in) + " has the expression "
                        + inExpression + " and " + describe(partner) + " has " + outExpression + "; change them first.");
                }
            } else if (destination.getColorType().equals(in.source().getColorType())) {
                outExpression = inExpression;
            } else if (op.get("expression") == null) {
                throw new ToolException(in.source().name() + " and " + destination.name() + " have different color types, so give `expression`, "
                    + "like \"1'x -> 1'y\", for the new transport arc.");
            }
        }
        TimedPlaceComponent p = (TimedPlaceComponent) object.getSource();
        TimedTransitionComponent t = (TimedTransitionComponent) object.getTarget();
        TimedPlaceComponent d = placeObject(destination, c);
        TimedOutputArcComponent partnerObject = partner != null ? arcObject(partner, c) : null;
        String partnerText = partner != null ? describe(partner) : null;
        List<ColoredTimeInterval> colorIntervals = object.getCtiList() == null ? List.of() : new ArrayList<>(object.getCtiList());
        deleteObject(object, template);
        if (partnerObject != null) deleteObject(partnerObject, template);
        Result<TimedTransportArcComponent, ModelViolation> result = tab.guiModelManager.addTimedTransportArc(template.guiModel(), p, t, d,
            object.getArcPath(), partnerObject != null ? partnerObject.getArcPath() : null);
        if (result.hasErrors) {
            throw new ToolException(violation(result, p.underlyingPlace().name(), t.underlyingTransition().name() + " (or from " + t.underlyingTransition().name()
                + " to " + destination.name() + ")"));
        }
        TimedTransportArcComponent made = result.result;
        TransportArc model = made.underlyingTransportArc();
        model.setUid(uid);
        tx.record(made.setGuardAndWeight(in.interval(), in.getWeight()));
        if (!colorIntervals.isEmpty()) execute(new SetColoredArcIntervalsCommand(made, made.getCtiList(), colorIntervals));
        if (tab.lens.isColored() && outExpression != null) {
            execute(new SetTransportArcExpressionsCommand(made, model.getInputExpression(), inExpression.deepCopy(), model.getOutputExpression(), outExpression.deepCopy()));
        }
        for (Arc half : arcObjects(model, c)) {
            if (half.getSource() instanceof Place) copyLabel(object, half);
            else if (partnerObject != null) copyLabel(partnerObject, half);
        }
        changes.add("kind input -> transport, to " + destination.name() + (partnerText != null ? ", taking in " + partnerText + " as its second half" : ""));
        return model;
    }

    /** A transport arc becomes an input arc (keeping its uid) and an output arc. */
    private Object splitTransport(TransportArc arc, Template template, String uid, List<String> changes) throws ToolException {
        TimedArcPetriNet c = template.model();
        TimedTransportArcComponent inHalf = null;
        TimedTransportArcComponent outHalf = null;
        for (Arc half : arcObjects(arc, c)) {
            if (half.getSource() instanceof Place) inHalf = (TimedTransportArcComponent) half;
            else outHalf = (TimedTransportArcComponent) half;
        }
        TimedPlaceComponent p = (TimedPlaceComponent) inHalf.getSource();
        TimedTransitionComponent t = (TimedTransitionComponent) inHalf.getTarget();
        TimedPlaceComponent d = (TimedPlaceComponent) outHalf.getTarget();
        List<ColoredTimeInterval> colorIntervals = inHalf.getCtiList() == null ? List.of() : new ArrayList<>(inHalf.getCtiList());
        deleteObject(inHalf, template);
        deleteObject(outHalf, template);
        Result<TimedInputArcComponent, ModelViolation> input = tab.guiModelManager.addTimedInputArc(template.guiModel(), p, t, inHalf.getArcPath());
        if (input.hasErrors) throw new ToolException(violation(input, p.underlyingPlace().name(), t.underlyingTransition().name()));
        Result<TimedOutputArcComponent, ModelViolation> output = tab.guiModelManager.addTimedOutputArc(template.guiModel(), t, d, outHalf.getArcPath());
        if (output.hasErrors) throw new ToolException(violation(output, t.underlyingTransition().name(), d.underlyingPlace().name()));
        TimedInputArcComponent in = input.result;
        TimedOutputArcComponent out = output.result;
        in.underlyingTimedInputArc().setUid(uid);
        // in a colored net only inhibitor arcs have a weight: both halves count their tokens by their expressions
        Weight halves = tab.lens.isColored() ? new IntWeight(1) : arc.getWeight();
        if (!halves.nameForSaving(true).equals(arc.getWeight().nameForSaving(true))) {
            changes.add("weight " + arc.getWeight().nameForSaving(true) + " -> 1 on both arcs (in a colored net only inhibitor arcs have a weight)");
        }
        tx.record(in.setGuardAndWeight(arc.interval(), halves));
        tx.record(out.setGuardAndWeight(null, halves));
        if (!colorIntervals.isEmpty()) execute(new SetColoredArcIntervalsCommand(in, in.getCtiList(), colorIntervals));
        if (tab.lens.isColored()) {
            execute(new SetArcExpressionCommand(in, in.getExpression(), arc.getInputExpression().deepCopy()));
            execute(new SetArcExpressionCommand(out, out.getExpression(), arc.getOutputExpression().deepCopy()));
        }
        copyLabel(inHalf, in);
        copyLabel(outHalf, out);
        changes.add("kind transport -> input, split into " + describe(in.underlyingTimedInputArc()) + " and " + describe(out.underlyingArc()));
        return in.underlyingTimedInputArc();
    }

    /** Gives {@code to} the label position of {@code from}, which it replaces. */
    private void copyLabel(Arc from, Arc to) {
        if (from.getNameOffsetX() != to.getNameOffsetX() || from.getNameOffsetY() != to.getNameOffsetY()) {
            execute(new UpdateNameLabelOffsetCommand(from.getNameOffsetX(), from.getNameOffsetY(), to.getNameOffsetX(), to.getNameOffsetY(), to));
        }
    }

    // ---------------------------------------------------------------- delete

    private void delete(Map<?, ?> op) throws ToolException {
        Node node = node(required(op, "target"), ElementResolver.Kind.ELEMENT);
        boolean alsoQueries = Boolean.TRUE.equals(bool(op, "alsoDeleteQueries"));
        Object element = node.element();
        String what = describe(element);
        List<TAPNQuery> queries = queriesUsing(node);
        if (!queries.isEmpty() && !alsoQueries) {
            List<String> names = new ArrayList<>();
            for (TAPNQuery q : queries) names.add(ids().ofQuery(q) + " \"" + q.getName() + "\"");
            throw new ToolException(what + " is used by " + (queries.size() == 1 ? "query " : "queries ") + String.join(", ", names)
                + "; change the " + (queries.size() == 1 ? "query" : "queries") + " first, or pass alsoDeleteQueries: true.");
        }
        List<String> observations = element instanceof TimedPlace place ? observationsUsing(place, queries) : List.of();
        if (!observations.isEmpty() && !alsoQueries) {
            throw new ToolException(what + " is used by " + (observations.size() == 1 ? "observation " : "observations ") + String.join(", ", observations)
                + "; change " + (observations.size() == 1 ? "it" : "them") + " first, or pass alsoDeleteQueries: true to remove "
                + (observations.size() == 1 ? "it" : "them") + " with the place.");
        }
        List<String> deletedQueries = new ArrayList<>();
        for (TAPNQuery q : queries) deletedQueries.add(ids().ofQuery(q) + " \"" + q.getName() + "\"");

        String line;
        if (element instanceof TimedArcPetriNet c) {
            line = deleteComponent(c, queries);
        } else if (element instanceof AnnotationNote note) {
            execute(new DeleteAnnotationNoteCommand(note, note.getGuiModel()));
            line = "Deleted " + what + ".";
        } else {
            if (!queries.isEmpty()) execute(new DeleteQueriesCommand(tab, queries));
            if (element instanceof SharedPlace shared && node.component() == null) {
                int arcs = 0;
                for (TimedArcPetriNet c : componentsUsing(shared)) arcs += deleteNode(placeObject(shared, c), template(c));
                execute(new DeleteSharedPlaceCommand(shared, tab.getSharedPlacesAndTransitionsPanel().sharedPlacesListModel(), tab::queries));
                line = "Deleted " + what + " from every component" + arcsText(arcs) + ".";
            } else if (element instanceof TimedPlace place) {
                TimedArcPetriNet c = componentOf(node);
                line = "Deleted " + what + (place.isShared() ? " from " + c.name() + " (the shared place stays declared)" : "")
                    + arcsText(deleteNode(placeObject(place, c), template(c))) + ".";
            } else if (element instanceof SharedTransition shared) {
                int arcs = 0;
                for (TimedTransition t : transitionsSharing(shared)) arcs += deleteNode(transitionObject(t), template(t.model()));
                execute(new DeleteSharedTransitionCommand(shared, tab.getSharedPlacesAndTransitionsPanel().sharedTransitionsListModel()));
                line = "Deleted " + what + " from every component" + arcsText(arcs) + ".";
            } else if (element instanceof TimedTransition t) {
                line = "Deleted " + what + arcsText(deleteNode(transitionObject(t), template(t.model()))) + ".";
            } else {
                TimedArcPetriNet c = ((TAPNElement) element).model();
                deleteObject(arcObject(element, c), template(c));
                line = "Deleted " + what + ".";
            }
        }
        if (!deletedQueries.isEmpty()) line += " Also deleted " + (deletedQueries.size() == 1 ? "query " : "queries ") + String.join(", ", deletedQueries) + ".";
        if (!observations.isEmpty()) line += " Also removed " + (observations.size() == 1 ? "observation " : "observations ") + String.join(", ", observations) + ".";
        String text = line;
        report.add(() -> text);
    }

    /**
     * Removes the places and transitions without arcs (TimedArcPetriNet.getOrphanPlaces/getOrphanTransitions) in every
     * component, as the "Remove orphan places/transitions" buttons of the Net statistics dialog do, but refusing to take
     * queries or observations with them unless alsoDeleteQueries, as delete does.
     */
    private void removeOrphans(Map<?, ?> op) throws ToolException {
        String only = string(op, "only");
        if (only != null && !only.equals("places") && !only.equals("transitions")) {
            throw new ToolException("`only` must be \"places\" or \"transitions\", not `" + only + "`.");
        }
        boolean alsoQueries = Boolean.TRUE.equals(bool(op, "alsoDeleteQueries"));
        List<Node> orphans = new ArrayList<>();
        for (Template t : tab.allTemplates()) {
            TimedArcPetriNet c = t.model();
            if (!"places".equals(only)) c.getOrphanTransitions().forEach(tr -> orphans.add(new Node(tr, c)));
            if (!"transitions".equals(only)) c.getOrphanPlaces().forEach(p -> orphans.add(new Node(p, c)));
        }
        String what = only == null ? "places or transitions" : only;
        if (orphans.isEmpty()) {
            report.add(() -> "No orphan " + what + " (without arcs) to remove.");
            return;
        }
        Set<TAPNQuery> queries = new LinkedHashSet<>();
        for (Node n : orphans) queries.addAll(queriesUsing(n));
        // a shared place without arcs is an orphan in each component that uses it: its observations once
        Set<String> observations = new LinkedHashSet<>();
        for (Node n : orphans) {
            if (n.element() instanceof TimedPlace p) observations.addAll(observationsUsing(p, new ArrayList<>(queries)));
        }
        if (!alsoQueries && (!queries.isEmpty() || !observations.isEmpty())) {
            List<String> uses = new ArrayList<>();
            for (TAPNQuery q : queries) uses.add("query " + ids().ofQuery(q) + " \"" + q.getName() + "\"");
            for (String o : observations) uses.add("observation " + o);
            throw new ToolException("some orphan " + what + " are used by " + String.join(", ", uses) + "; change them first, or pass alsoDeleteQueries: true.");
        }
        List<String> removed = new ArrayList<>();
        for (Node n : orphans) removed.add(describe(n.element()) + (n.element() instanceof TimedPlace p && p.isShared() ? " from " + n.component().name() : ""));
        List<String> deletedQueries = new ArrayList<>();
        for (TAPNQuery q : queries) deletedQueries.add(ids().ofQuery(q) + " \"" + q.getName() + "\"");
        if (!queries.isEmpty()) execute(new DeleteQueriesCommand(tab, new ArrayList<>(queries)));
        for (Node n : orphans) {
            Template template = template(n.component());
            if (n.element() instanceof TimedTransition tr) deleteObject(transitionObject(tr), template);
            else deleteObject(placeObject((TimedPlace) n.element(), n.component()), template);
        }
        String line = "Removed " + removed.size() + " orphan " + (removed.size() == 1 ? "element" : "elements") + " (without arcs): "
            + String.join(", ", removed) + "."
            + (deletedQueries.isEmpty() ? "" : " Also deleted " + (deletedQueries.size() == 1 ? "query " : "queries ") + String.join(", ", deletedQueries) + ".")
            + (observations.isEmpty() ? "" : " Also removed " + (observations.size() == 1 ? "observation " : "observations ") + String.join(", ", observations) + ".");
        report.add(() -> line);
    }

    private static String arcsText(int arcs) {
        return arcs == 0 ? "" : " and its " + (arcs == 1 ? "arc" : arcs + " arcs");
    }

    /** The queries that would break if the element went away. */
    private List<TAPNQuery> queriesUsing(Node node) {
        Object element = node.element();
        List<TAPNQuery> result = new ArrayList<>();
        for (TAPNQuery q : tab.queries()) {
            boolean uses = false;
            if (element instanceof SharedPlace p) {
                if (node.component() == null) {
                    BooleanResult found = new BooleanResult(false);
                    q.getProperty().accept(new ContainsSharedPlaceVisitor(p.name()), found);
                    uses = found.result();
                }
            } else if (element instanceof LocalTimedPlace p) {
                uses = q.getProperty().containsAtomicPropositionWithSpecificPlaceInTemplate(p.model().name(), p.name());
            } else if (element instanceof SharedTransition t) {
                BooleanResult found = new BooleanResult(false);
                q.getProperty().accept(new ContainsSharedTransitionVisitor(t.name()), found);
                uses = found.result();
            } else if (element instanceof TimedTransition t) {
                uses = !t.isShared() && q.getProperty().containsAtomicPropositionWithSpecificTransitionInTemplate(t.model().name(), t.name());
            } else if (element instanceof TimedArcPetriNet c) {
                for (TimedPlace p : c.places()) {
                    uses |= q.getProperty().containsAtomicPropositionWithSpecificPlaceInTemplate(c.name(), p.name());
                }
                for (TimedTransition t : c.transitions()) {
                    uses |= q.getProperty().containsAtomicPropositionWithSpecificTransitionInTemplate(c.name(), t.name());
                }
            }
            if (uses) result.add(q);
        }
        return result;
    }

    /** "`Name` of query q2 \"Title\"" for each SMC observation using {@code place}, in queries not about to be deleted. */
    private List<String> observationsUsing(TimedPlace place, List<TAPNQuery> deleted) {
        List<String> result = new ArrayList<>();
        for (TAPNQuery q : tab.queries()) {
            if (q.getSmcSettings() == null || deleted.contains(q)) continue;
            for (Observation obs : q.getSmcSettings().getObservations()) {
                if (obs.getExpression() != null && obs.getExpression().containsPlace(place)) {
                    result.add("`" + obs.getName() + "` of query " + ids().ofQuery(q) + " \"" + q.getName() + "\"");
                }
            }
        }
        return result;
    }

    private String deleteComponent(TimedArcPetriNet c, List<TAPNQuery> queries) throws ToolException {
        List<TimedArcPetriNet> components = tx.document().components();
        if (components.size() == 1) throw new ToolException(describe(c) + " is the only component; a net needs at least one.");
        List<Tuple<TimedTransition, SharedTransition>> unshare = new ArrayList<>();
        for (TimedTransition t : c.transitions()) {
            if (t.isShared()) unshare.add(new Tuple<>(t, t.sharedTransition()));
        }
        String what = describe(c);
        execute(new RemoveTemplateCommand(tab, tab.getTemplateExplorer(), template(c), components.indexOf(c), queries, unshare));
        return "Deleted " + what + " with its " + c.places().size() + " places and " + c.transitions().size() + " transitions.";
    }

    /** Deletes a place or transition and its arcs from its template; returns the number of arcs deleted. */
    private int deleteNode(PlaceTransitionObject object, Template template) {
        List<Arc> arcs = new ArrayList<>();
        object.getPreset().forEach(arcs::add);
        object.getPostset().forEach(arcs::add);
        Set<Object> deleted = new LinkedHashSet<>();
        for (Arc arc : arcs) {
            if (!arc.isDeleted()) {
                deleted.add(underlying(arc));
                deleteObject(arc, template);
            }
        }
        deleteObject(object, template);
        return deleted.size();
    }

    /** Like GuiModelManager.deleteObject, but in the element's own template, which need not be the one shown. */
    private void deleteObject(PetriNetObject object, Template template) {
        if (object.isDeleted()) return;
        TimedArcPetriNet model = template.model();
        DataLayer layer = template.guiModel();
        Command command;
        if (object instanceof TimedPlaceComponent p) command = new DeleteTimedPlaceCommand(p, model, layer, tab.queries());
        else if (object instanceof TimedTransitionComponent t) command = new DeleteTimedTransitionCommand(t, model, layer);
        else if (object instanceof TimedTransportArcComponent a) command = new DeleteTransportArcCommand(a, a.underlyingTransportArc(), model, layer);
        else if (object instanceof TimedInhibitorArcComponent a) command = new DeleteTimedInhibitorArcCommand(a, model, layer);
        else if (object instanceof TimedInputArcComponent a) command = new DeleteTimedInputArcCommand(a, model, layer);
        else command = new DeleteTimedOutputArcCommand((TimedOutputArcComponent) object, model, layer);
        execute(command);
    }

    // ---------------------------------------------------------------- share and unshare

    private void share(Map<?, ?> op) throws ToolException {
        Node node = node(required(op, "target"), ElementResolver.Kind.ELEMENT);
        if (node.element() instanceof TimedPlace place) sharePlace(op, place);
        else if (node.element() instanceof TimedTransition t) shareTransition(op, t);
        else if (node.element() instanceof SharedTransition t) throw new ToolException(describe(t) + " is already shared.");
        else throw new ToolException("only places and transitions can be shared, and `" + string(op, "target") + "` is " + describe(node.element()) + ".");
    }

    private void sharePlace(Map<?, ?> op, TimedPlace target) throws ToolException {
        if (target.isShared()) throw new ToolException(describe(target) + " is already shared.");
        LocalTimedPlace place = (LocalTimedPlace) target;
        TimedArcPetriNet c = place.model();
        String what = describe(place);
        String sharedName = string(op, "sharedName") != null ? string(op, "sharedName") : place.name();
        checkName(sharedName, "place");
        TimedPlaceComponent object = placeObject(place, c);

        if (network.getSharedPlaceByName(sharedName) instanceof SharedPlace existing) {
            if (c.places().contains(existing)) throw new ToolException("component " + c.name() + " already uses " + describe(existing) + ".");
            for (TimedTransition t : c.transitions()) {
                if (t.name().equals(sharedName)) throw new ToolException("`" + sharedName + "` is already the name of " + describe(t) + ".");
            }
            int tokens = place.numberOfTokens();
            String sharedUid = uid(existing);
            execute(new MakePlaceSharedCommand(c, existing, place, object, tab));
            replaced(place, existing);
            report(() -> what + " joined " + describe(existing) + "; its id is now " + sharedUid
                + (tokens > 0 ? " (the shared place's marking applies; its " + tokens + " tokens were dropped)" : "") + ".");
            return;
        }
        if (network.isNameUsedForShared(sharedName)) throw new ToolException("`" + sharedName + "` is already the name of a shared transition.");
        // places with that name in other components join the new shared place, as in the place editor
        List<TimedPlace> others = new ArrayList<>();
        for (TimedArcPetriNet d : tx.document().components()) {
            if (d == c) continue;
            for (TimedTransition t : d.transitions()) {
                if (t.name().equals(sharedName)) throw new ToolException("`" + sharedName + "` is the name of " + describe(t) + "; choose another sharedName.");
            }
            for (TimedPlace p : d.places()) {
                if (p.name().equals(sharedName)) others.add(p);
            }
        }
        if (!sharedName.equals(place.name())) {
            checkFreeIn(c, sharedName);
            execute(new RenameTimedPlaceCommand(tab, place, place.name(), sharedName));
        }
        List<TimedToken> tokens = new ArrayList<>(place.tokens());
        ArcExpression marking = place.getTokensAsExpression();
        List<ColoredTimeInvariant> ctis = new ArrayList<>(place.getCtiList());
        TimeInvariant invariant = place.invariant();
        execute(new MakePlaceNewSharedCommand(c, sharedName, place, object, tab, !others.isEmpty()));
        SharedPlace shared = (SharedPlace) object.underlyingPlace();
        // the shared place starts empty and without invariants; it keeps the place's
        carryOver(object, tokens, marking, ctis, invariant);
        replaced(place, shared);
        List<String> joined = new ArrayList<>();
        for (TimedPlace other : others) {
            LocalTimedPlace local = (LocalTimedPlace) other;
            joined.add(describe(local));
            TimedArcPetriNet d = local.model();
            execute(new MakePlaceSharedCommand(d, shared, local, placeObject(local, d), tab, true));
            replaced(local, shared);
        }
        report(() -> "Made " + what + " shared: " + describe(shared) + (joined.isEmpty() ? "" : "; " + String.join(", ", joined)
            + " (same name) joined it") + ".");
    }

    private void shareTransition(Map<?, ?> op, TimedTransition t) throws ToolException {
        if (t.isShared()) throw new ToolException(describe(t) + " is already shared as " + describe(t.sharedTransition()) + ".");
        TimedArcPetriNet c = t.model();
        String what = describe(t);
        String sharedName = string(op, "sharedName") != null ? string(op, "sharedName") : t.name();
        checkName(sharedName, "transition");

        SharedTransition existing = network.getSharedTransitionByName(sharedName);
        if (existing != null) {
            for (TimedTransition other : transitionsSharing(existing)) {
                if (other.model() == c) throw new ToolException("component " + c.name() + " already uses " + describe(existing) + " (" + describe(other) + ").");
            }
            for (TimedPlace p : c.places()) {
                if (p.name().equals(sharedName)) throw new ToolException("`" + sharedName + "` is already the name of " + describe(p) + ".");
            }
            for (TimedTransition other : c.transitions()) {
                if (other != t && other.name().equals(sharedName)) throw new ToolException("`" + sharedName + "` is already the name of " + describe(other) + ".");
            }
            execute(new MakeTransitionSharedCommand(c, existing, t, tab));
            report(() -> what + " joined " + describe(existing) + ".");
            return;
        }
        if (network.isNameUsedForShared(sharedName)) throw new ToolException("`" + sharedName + "` is already the name of a shared place.");
        List<TimedTransition> others = new ArrayList<>();
        for (TimedArcPetriNet d : tx.document().components()) {
            if (d == c) continue;
            for (TimedPlace p : d.places()) {
                if (p.name().equals(sharedName)) throw new ToolException("`" + sharedName + "` is the name of " + describe(p) + "; choose another sharedName.");
            }
            for (TimedTransition other : d.transitions()) {
                if (other.name().equals(sharedName)) others.add(other);
            }
        }
        if (!sharedName.equals(t.name())) {
            checkFreeIn(c, sharedName);
            execute(new RenameTimedTransitionCommand(tab, t, t.name(), sharedName));
        }
        execute(new MakeTransitionNewSharedCommand(c, sharedName, t, tab, !others.isEmpty()));
        SharedTransition shared = t.sharedTransition();
        List<String> joined = new ArrayList<>();
        for (TimedTransition other : others) {
            joined.add(describe(other));
            execute(new MakeTransitionSharedCommand(other.model(), shared, other, tab));
        }
        report(() -> "Made " + what + " shared: " + describe(shared) + (joined.isEmpty() ? "" : "; " + String.join(", ", joined)
            + " (same name) joined it") + ".");
    }

    private void unshare(Map<?, ?> op) throws ToolException {
        Node node = node(required(op, "target"), ElementResolver.Kind.ELEMENT);
        String name = string(op, "name");
        if (node.element() instanceof SharedPlace shared) {
            unsharePlace(shared, node.component(), name);
        } else if (node.element() instanceof SharedTransition shared) {
            List<TimedTransition> using = transitionsSharing(shared);
            if (using.size() != 1) throw new ToolException(usedIn(describe(shared), using.stream().map(TimedTransition::model).toList(), shared.name()));
            unshareTransition(using.get(0), name);
        } else if (node.element() instanceof TimedTransition t && t.isShared()) {
            unshareTransition(t, name);
        } else {
            throw new ToolException(describe(node.element()) + " is not shared.");
        }
    }

    private String usedIn(String what, List<TimedArcPetriNet> components, String name) {
        if (components.isEmpty()) return what + " is not used in any component.";
        List<String> names = new ArrayList<>();
        for (TimedArcPetriNet c : components) names.add(c.name());
        return what + " is used in components " + String.join(", ", names) + "; say which one, like " + names.get(0) + "." + name + ".";
    }

    private void unsharePlace(SharedPlace shared, TimedArcPetriNet named, String name) throws ToolException {
        List<TimedArcPetriNet> using = componentsUsing(shared);
        TimedArcPetriNet c = named;
        if (c == null) {
            if (using.size() != 1) throw new ToolException(usedIn(describe(shared), using, shared.name()));
            c = using.get(0);
        }
        boolean onlyHere = using.size() == 1;
        String what = describe(shared);
        if (name != null) {
            checkName(name, "place");
            if (!(onlyHere && name.equals(shared.name()))) checkFreeIn(c, name);
        }
        TimedPlaceComponent object = placeObject(shared, c);
        tab.getNameGenerator().add(c);
        String temporary = tab.getNameGenerator().getNewPlaceName(c);
        LocalTimedPlace local = new LocalTimedPlace(temporary, shared.getColorType());
        List<TimedToken> tokens = onlyHere ? new ArrayList<>(shared.tokens()) : List.of();
        ArcExpression marking = shared.getTokensAsExpression();
        execute(new UnsharePlaceCommand(c, shared, local, object, tab::queries));
        if (onlyHere) execute(new DeleteSharedPlaceCommand(shared, tab.getSharedPlacesAndTransitionsPanel().sharedPlacesListModel(), tab::queries));
        // the local place keeps the shared place's invariants, and its tokens if the shared place is gone
        carryOver(object, tokens, marking, shared.getCtiList(), shared.invariant());
        String finalName = name != null ? name : onlyHere ? shared.name() : temporary;
        if (!finalName.equals(temporary) || onlyHere) execute(new NameUnsharedPlace(local, temporary, finalName, onlyHere ? shared : null, c));
        replaced(shared, local);
        TimedArcPetriNet component = c;
        report(() -> "Unshared " + what.replaceFirst("^shared ", "") + " in " + component.name() + ": it is now local " + describe(local)
            + (onlyHere ? " (the shared place was used only there and is gone)" : "; " + what + " stays in the other components") + ".");
    }

    /** The drawn place whose marking an edit of {@code place} changes; for a shared place, one in a component using it. */
    private TimedPlaceComponent markingObject(TimedPlace place, Node node) throws ToolException {
        TimedArcPetriNet c = place instanceof LocalTimedPlace local ? local.model() : node.component();
        if (c == null) {
            List<TimedArcPetriNet> using = componentsUsing((SharedPlace) place);
            if (using.isEmpty()) throw new ToolException(describe(place) + " is not used in any component, so it has no marking to set.");
            c = using.get(0);
        }
        return placeObject(place, c);
    }

    /** `tokens` given as token ages (timed nets without colors), or null when it is a number or not given. */
    private List<BigDecimal> ages(Map<?, ?> op) throws ToolException {
        if (!(op.get("tokens") instanceof List<?> list)) return null;
        requireTimed("token ages; give tokens as a number");
        if (tab.lens.isColored()) {
            throw new ToolException("tokens as a list of ages is for timed nets without colors; in a colored net give the ages in "
                + "marking, like \"1'red@2\".");
        }
        if (list.size() > MAX_TOKENS) throw new ToolException("`tokens` may list at most " + MAX_TOKENS + " ages.");
        List<BigDecimal> ages = new ArrayList<>();
        for (Object value : list) {
            BigDecimal age;
            if (value instanceof Long || value instanceof Integer) age = BigDecimal.valueOf(((Number) value).longValue());
            else if (value instanceof Number n && Double.isFinite(n.doubleValue())) age = new BigDecimal(n.toString());
            else throw new ToolException("`tokens` must list token ages as numbers; " + value + " is not one.");
            if (age.signum() < 0) throw new ToolException("a token age must be 0 or more, not " + age.toPlainString() + ".");
            if (!LensFields.isWhole(age)) throw new ToolException(LensFields.WHOLE_AGES + "; " + age.toPlainString() + " is not one.");
            ages.add(age.signum() == 0 ? BigDecimal.ZERO : age);
        }
        return ages;
    }

    /**
     * Gives the place drawn as {@code object} tokens of the given ages, as the place editor does when non-zero ages are
     * allowed (PlaceEditorPanel.doOkColors): one ColoredPlaceMarkingEditCommand with dot tokens.
     */
    private void setAges(TimedPlaceComponent object, List<BigDecimal> ages) {
        TimedPlace place = object.underlyingPlace();
        ArrayList<TimedToken> tokens = new ArrayList<>();
        for (BigDecimal age : ages) tokens.add(new TimedToken(place, age, ColorType.COLORTYPE_DOT.getFirstColor()));
        ArcExpression expression = null;
        if (!tokens.isEmpty()) {
            Vector<ColorExpression> dot = new Vector<>();
            dot.add(new DotConstantExpression());
            Vector<ArcExpression> terms = new Vector<>();
            terms.add(new NumberOfExpression(tokens.size(), dot));
            expression = new AddExpression(terms);
        }
        execute(new ColoredPlaceMarkingEditCommand(new ArrayList<>(place.tokens()), tokens, place.getTokensAsExpression(), expression,
            new Context(tab), object, new ArrayList<>(place.getCtiList()), place.getColorType(), place.numberOfTokens(), tokens.size()));
    }

    /** Refuses a token of {@code place} whose age breaks its invariant, as the place editor does (colored places: LensFields). */
    private void checkAges(TimedPlace place) throws ToolException {
        if (!tab.lens.isTimed() || tab.lens.isColored()) return;
        TimeInvariant invariant = place.invariant() == null ? TimeInvariant.LESS_THAN_INFINITY : place.invariant();
        for (TimedToken t : place.tokens()) {
            if (!invariant.isSatisfied(t.age())) {
                throw new ToolException("a token of " + describe(place) + " would have age " + t.age().stripTrailingZeros().toPlainString()
                    + ", which breaks its invariant " + invariant.toString(true) + "; give ages that keep to it, or another invariant in the same operation.");
            }
        }
    }

    private static boolean hasAgedTokens(TimedPlace place) {
        return place.tokens().stream().anyMatch(t -> t.age().signum() != 0);
    }

    private static List<BigDecimal> sortedAges(List<TimedToken> tokens) {
        List<BigDecimal> ages = new ArrayList<>();
        for (TimedToken t : tokens) ages.add(t.age());
        return sorted(ages);
    }

    private static List<BigDecimal> sorted(List<BigDecimal> ages) {
        List<BigDecimal> result = new ArrayList<>();
        for (BigDecimal age : ages) result.add(age.signum() == 0 ? BigDecimal.ZERO : age.stripTrailingZeros());
        result.sort(null);
        return result;
    }

    /** "3", or with an aged token "3 (2 age 0, 1 age 1.5)", as getModel shows a place's tokens. */
    private static String tokensText(TimedPlace place) {
        List<TimedToken> tokens = place.tokens();
        if (!hasAgedTokens(place)) return Integer.toString(tokens.size());
        Map<BigDecimal, Integer> byAge = new TreeMap<>();
        for (BigDecimal age : sortedAges(tokens)) byAge.merge(age, 1, Integer::sum);
        List<String> parts = new ArrayList<>();
        byAge.forEach((age, count) -> parts.add(count + " age " + age.toPlainString()));
        return tokens.size() + " (" + String.join(", ", parts) + ")";
    }

    /**
     * Gives the place drawn as {@code object}, which just replaced another place, that place's tokens (with their colors
     * and ages), marking expression, color invariants and invariant, as the place editor does after making a place
     * shared or local (PlaceEditorPanel.doOK).
     */
    private void carryOver(TimedPlaceComponent object, List<TimedToken> tokens, ArcExpression marking, List<ColoredTimeInvariant> ctis, TimeInvariant invariant) {
        TimedPlace place = object.underlyingPlace();
        ArrayList<TimedToken> moved = new ArrayList<>();
        for (TimedToken token : tokens) moved.add(new TimedToken(place, token.age(), token.getColor()));
        if (!moved.isEmpty() || !ctis.equals(place.getCtiList())) {
            execute(new ColoredPlaceMarkingEditCommand(new ArrayList<>(place.tokens()), moved, place.getTokensAsExpression(),
                moved.isEmpty() ? place.getTokensAsExpression() : marking, new Context(tab), object, new ArrayList<>(ctis),
                place.getColorType(), place.numberOfTokens(), moved.size()));
        }
        if (!invariant.equals(place.invariant())) execute(new ChangedInvariantCommand(place, place.invariant(), invariant));
    }

    /**
     * Gives the place that replaced a shared place its final name (it starts with a temporary one, as the shared name is
     * taken until the shared place is removed). When the shared place is gone, queries naming it now name this place.
     */
    private final class NameUnsharedPlace implements Command {
        private final LocalTimedPlace place;
        private final String temporary;
        private final String name;
        private final SharedPlace shared;
        private final TimedArcPetriNet component;
        private final Map<TAPNQuery, TAPNQuery> before = new LinkedHashMap<>();
        /** The SMC observations rewritten, with what they watched before: TAPNQuery.copy() shares the SMC settings. */
        private final Map<Observation, ObsExpression> watched = new IdentityHashMap<>();

        /** {@code shared} is the shared place that is gone, or null when it stays in other components. */
        NameUnsharedPlace(LocalTimedPlace place, String temporary, String name, SharedPlace shared, TimedArcPetriNet component) {
            this.place = place;
            this.temporary = temporary;
            this.name = name;
            this.shared = shared;
            this.component = component;
        }

        @Override
        public void redo() {
            place.setName(name);
            if (shared == null) return;
            before.clear();
            watched.clear();
            // queries and SMC observations naming the shared place, which is gone, now name this place in its component
            MakePlaceSharedVisitor visitor = new MakePlaceSharedVisitor("", shared.name(), component.name(), name);
            for (TAPNQuery query : tab.queries()) {
                TAPNQuery copy = query.copy();
                BooleanResult changed = new BooleanResult(false);
                query.getProperty().accept(visitor, changed);
                if (changed.result()) before.put(query, copy);
                if (query.getSmcSettings() == null) continue;
                for (Observation obs : query.getSmcSettings().getObservations()) {
                    ObsExpression old = obs.getExpression();
                    if (obs.replacePlace(shared, place, component)) watched.putIfAbsent(obs, old);
                }
            }
        }

        @Override
        public void undo() {
            before.forEach(TAPNQuery::set);
            watched.forEach(Observation::setExpression);
            place.setName(temporary);
        }
    }

    private void unshareTransition(TimedTransition t, String name) throws ToolException {
        SharedTransition shared = t.sharedTransition();
        TimedArcPetriNet c = t.model();
        boolean onlyHere = transitionsSharing(shared).size() == 1;
        String what = describe(shared);
        if (name != null) {
            checkName(name, "transition");
            if (!(onlyHere && name.equals(shared.name()))) checkFreeIn(c, name);
        }
        tab.getNameGenerator().add(c);
        String temporary = tab.getNameGenerator().getNewTransitionName(c);
        execute(new UnshareTransitionCommand(shared, t));
        // the transition still has the shared name; rename it first so undoing the deletion can declare the shared transition again
        // (not RenameTimedTransitionCommand: its query rewrite also matches names without a component, so it would rename the shared transition in queries)
        execute(new NameUnsharedTransition(t, t.name(), temporary, null, c));
        if (onlyHere) execute(new DeleteSharedTransitionCommand(shared, tab.getSharedPlacesAndTransitionsPanel().sharedTransitionsListModel()));
        String finalName = name != null ? name : onlyHere ? shared.name() : temporary;
        if (!finalName.equals(temporary) || onlyHere) execute(new NameUnsharedTransition(t, temporary, finalName, onlyHere ? shared.name() : null, c));
        report(() -> "Unshared " + what.replaceFirst("^shared ", "") + " in " + c.name() + ": it is now local " + describe(t)
            + (onlyHere ? " (the shared transition was used only there and is gone)" : "; " + what + " stays in the other components") + ".");
    }
    /**
     * Renames the transition that was just unshared, leaving queries alone; when the shared transition is gone
     * ({@code sharedName} not null), queries naming it now name this transition in its component, as
     * {@link NameUnsharedPlace} does for places.
     */
    private final class NameUnsharedTransition implements Command {
        private final TimedTransition transition;
        private final String oldName;
        private final String name;
        private final String sharedName;
        private final TimedArcPetriNet component;
        private final Map<TAPNQuery, TAPNQuery> before = new LinkedHashMap<>();

        NameUnsharedTransition(TimedTransition transition, String oldName, String name, String sharedName, TimedArcPetriNet component) {
            this.transition = transition;
            this.oldName = oldName;
            this.name = name;
            this.sharedName = sharedName;
            this.component = component;
        }

        @Override
        public void redo() {
            transition.setName(name);
            if (sharedName == null) return;
            before.clear();
            MakeTransitionSharedVisitor visitor = new MakeTransitionSharedVisitor("", sharedName, component.name(), name);
            for (TAPNQuery query : tab.queries()) {
                TAPNQuery copy = query.copy();
                BooleanResult changed = new BooleanResult(false);
                query.getProperty().accept(visitor, changed);
                if (changed.result()) before.put(query, copy);
            }
        }

        @Override
        public void undo() {
            before.forEach(TAPNQuery::set);
            transition.setName(oldName);
        }
    }
}
