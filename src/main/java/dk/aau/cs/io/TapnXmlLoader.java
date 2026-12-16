package dk.aau.cs.io;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import dk.aau.cs.model.CPN.*;
import dk.aau.cs.model.CPN.Expressions.*;
import dk.aau.cs.model.tapn.*;
import dk.aau.cs.model.tapn.simulation.FiringMode;
import dk.aau.cs.model.tapn.simulation.OldestFiringMode;
import dk.aau.cs.model.tapn.simulation.RandomFiringMode;
import dk.aau.cs.model.tapn.simulation.YoungestFiringMode;
import kotlin.Pair;
import net.tapaal.gui.petrinet.TAPNLens;
import org.w3c.dom.*;
import org.xml.sax.SAXException;

import pipe.gui.petrinet.dataLayer.DataLayer;
import net.tapaal.gui.petrinet.Template;
import pipe.gui.canvas.Zoomer;
import pipe.gui.petrinet.graphicElements.AnnotationNote;
import pipe.gui.petrinet.graphicElements.Arc;
import pipe.gui.petrinet.graphicElements.Place;
import pipe.gui.petrinet.graphicElements.PlaceTransitionObject;
import pipe.gui.petrinet.graphicElements.tapn.TimedInhibitorArcComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedInputArcComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedOutputArcComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedPlaceComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedTransitionComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedTransportArcComponent;
import net.tapaal.gui.petrinet.NameGenerator;
import dk.aau.cs.io.queries.TAPNQueryLoader;
import dk.aau.cs.util.FormatException;
import dk.aau.cs.util.Require;
import dk.aau.cs.util.RequireException;

public class TapnXmlLoader {
	private static final String PLACENAME_ERROR_MESSAGE = "The keywords \"true\" and \"false\" are reserved and can not be used as place names.\nPlaces with these names will be renamed to \"_true\" and \"_false\" respectively.\n\n Note that any queries using these places may not be parsed correctly.";

	private final HashMap<TimedTransitionComponent, TimedTransportArcComponent> presetArcs = new HashMap<TimedTransitionComponent, TimedTransportArcComponent>();
	private final HashMap<TimedTransitionComponent, TimedTransportArcComponent> postsetArcs = new HashMap<TimedTransitionComponent, TimedTransportArcComponent>();
	private final HashMap<TimedTransportArcComponent, TimeInterval> transportArcsTimeIntervals = new HashMap<TimedTransportArcComponent, TimeInterval>();
    private final HashMap<TimedTransportArcComponent, List<ColoredTimeInterval>> coloredTransportArcsTimeIntervals = new HashMap<TimedTransportArcComponent, List<ColoredTimeInterval>>();
    private ArcExpression transportExpr;

    private final NameGenerator nameGenerator = new NameGenerator();
	private boolean firstInhibitorIntervalWarning = true;
	private boolean firstPlaceRenameWarning = true;
	private final IdResolver idResolver = new IdResolver();
	private static final Pattern UID_PATTERN = Pattern.compile("[ptsacqn][1-9][0-9]{0,8}");
	/** Uid numbers from this one up are dropped, so the counter (at most this number) still fits the 9 digits accepted. */
	private static final int MAX_UID_NUMBER = TimedArcPetriNetNetwork.MAX_UID_NUMBER;
	private final Map<Arc, String> arcUids = new LinkedHashMap<>();
    private final Collection<String> messages = new ArrayList<>(10);
    int groupPlaceHolder = 1;
    private final LoadTACPN loadTACPN = new LoadTACPN();
    boolean hasFeatureTag = false;
    private TAPNLens lens = TAPNLens.Default;

	public TapnXmlLoader() {

	}

    public TAPNLens loadLens(InputStream file) throws FormatException {
        Require.that(file != null, "file must be non-null and exist");

        Document doc = loadDocument(file);
        if(doc == null) return null;

        idResolver.clear();
        parseFeature(doc);

        if (hasFeatureTag) {
            return lens;
        }
        return null;
    }

	public LoadedModel load(InputStream file) throws Exception {
		Require.that(file != null, "file must be non-null and exist");

		Document doc = loadDocument(file);
		if(doc == null) return null;
		try {
            return parse(doc);
        } catch (FormatException | RequireException | NullPointerException e) {
            throw e;
        } catch (Exception e) {
            throw new Exception("One or more necessary attributes were not found\n  - One or more attribute values have an incorrect type", e);
        }
	}
	
	public LoadedModel load(File file) throws Exception {
		Require.that(file != null && file.exists(), "file must be non-null and exist");

		Document doc = loadDocument(file);
		if(doc == null) return null;
        try {
            return parse(doc);
        } catch (FormatException | NullPointerException e) {
            throw e;
        } catch (Exception e) {
            throw new Exception("One or more necessary attributes were not found\n  - One or more attribute values have an incorrect type", e);
        }
	}
	
	
	private Document loadDocument(InputStream file) {
		try {
			DocumentBuilder builder = XmlUtil.safeDocumentBuilderFactory().newDocumentBuilder();
			return builder.parse(file);
		} catch (ParserConfigurationException | IOException | SAXException e) {
			return null;
		}
	}

	private Document loadDocument(File file) {
		try {
			DocumentBuilder builder = XmlUtil.safeDocumentBuilderFactory().newDocumentBuilder();
			return builder.parse(file);
		} catch (ParserConfigurationException | IOException | SAXException e) {
			return null;
		}
	}

	private LoadedModel parse(Document doc) throws FormatException {
		idResolver.clear();

		ConstantStore constants = new ConstantStore(parseConstants(doc), parseRealConstants(doc));
		TimedArcPetriNetNetwork network = new TimedArcPetriNetNetwork(constants, new ArrayList<>());
        NodeList declarations = doc.getElementsByTagName("declaration");

        if (declarations.getLength() > 0) {
            //throw new FormatException("File did not contain any declarations components.");

            for (int i = 0; i < declarations.getLength(); i++) {
                Node node = declarations.item(i);
                if (node.getNodeName().equals("declaration")) {
                    loadTACPN.parseDeclarations(node, network);
                }
            }
            for(String message : loadTACPN.getMessages()){
                messages.add(message);
            }
        } else{
            network.add(ColorType.COLORTYPE_DOT);
        }

        parseCustomDistributions(doc, network);
		parseSharedPlaces(doc, network, constants);
		parseSharedTransitions(doc, network, constants);
        parseFeature(doc, network);

        Collection<Template> templates = parseTemplates(doc, network, constants);
		LoadedQueries loadedQueries = new TAPNQueryLoader(doc, network, lens != null ? lens.isColored() : network.isColored()).parseQueries();

		if (loadedQueries != null) {
            for (String message : loadedQueries.getMessages()) {
                messages.add(message);
            }
        }
		repairUids(network, loadedQueries != null ? loadedQueries.getQueries() : List.of(), templates, doc);
		// The AI agent chat's conversation saved with the net: ignored unless both are plain names
		String agentConversation = doc.getDocumentElement().getAttribute("agentConversation");
		String agentClient = doc.getDocumentElement().getAttribute("agentClient");
		if (TimedArcPetriNetNetwork.AgentConversation.valid(agentClient, agentConversation)) {
			network.setAgentConversation(new TimedArcPetriNetNetwork.AgentConversation(agentClient, agentConversation));
		}
		network.buildConstraints();
        network.setDefaultBound(3); // Ignores k-bounds in .tapn files

        if (hasFeatureTag) {
            return new LoadedModel(network, templates, loadedQueries.getQueries(), messages, lens);
        } else {
            return new LoadedModel(network, templates, loadedQueries.getQueries(), messages, null);
        }
	}

    private void parseFeature(Document doc, TimedArcPetriNetNetwork network) {
        if (doc.getElementsByTagName("feature").getLength() > 0) {
	        NodeList nodeList = doc.getElementsByTagName("feature");

	        hasFeatureTag = true;

            var isTimedElement = nodeList.item(0).getAttributes().getNamedItem("isTimed");
            boolean isTimed = isTimedElement == null ? network.isTimed() : Boolean.parseBoolean(isTimedElement.getNodeValue());

            var isGameElement = nodeList.item(0).getAttributes().getNamedItem("isGame");
            boolean isGame = isGameElement == null ? network.hasUncontrollableTransitions() : Boolean.parseBoolean(isGameElement.getNodeValue());

            var isColoredElement = nodeList.item(0).getAttributes().getNamedItem("isColored");
            boolean isColored = isColoredElement == null ? network.isColored() : Boolean.parseBoolean(isColoredElement.getNodeValue());

            var isStochasticElement = nodeList.item(0).getAttributes().getNamedItem("isStochastic");
            boolean isStochastic = isStochasticElement == null ? network.isStochastic() : Boolean.parseBoolean(isStochasticElement.getNodeValue());

            lens = new TAPNLens(isTimed, isGame, isColored, isStochastic);
        }
    }

    private void parseFeature(Document doc) {
        if (doc.getElementsByTagName("feature").getLength() > 0) {
            NodeList nodeList = doc.getElementsByTagName("feature");

            hasFeatureTag = true;

            var isTimed = Boolean.parseBoolean(nodeList.item(0).getAttributes().getNamedItem("isTimed").getNodeValue());
            var isGame = Boolean.parseBoolean(nodeList.item(0).getAttributes().getNamedItem("isGame").getNodeValue());
            var isColored = Boolean.parseBoolean(nodeList.item(0).getAttributes().getNamedItem("isColored").getNodeValue());

            var stochasticElement = nodeList.item(0).getAttributes().getNamedItem("isStochastic");
            var isStochastic = stochasticElement != null && Boolean.parseBoolean(stochasticElement.getNodeValue());

            lens = new TAPNLens(isTimed, isGame, isColored, isStochastic);
        }
    }

	private void parseCustomDistributions(Document doc, TimedArcPetriNetNetwork network) {
        NodeList customDistNodes = doc.getElementsByTagName("custom_distribution");
        for (int i = 0; i < customDistNodes.getLength(); ++i) {
            Node node = customDistNodes.item(i);
            if (node instanceof Element) {
                SMCUserDefinedDistribution cd = parseCustomDistribution((Element)node);
                network.add(cd);
            }
        }
    }

    private SMCUserDefinedDistribution parseCustomDistribution(Element element) {
        String name = element.getAttribute("name");
        boolean randomStart = false;
        if (element.hasAttribute("randomStart")) {
            randomStart = Boolean.parseBoolean(element.getAttribute("randomStart"));
        }
        List<Double> values = new ArrayList<>();
        NodeList valueNodes = element.getElementsByTagName("value");
        for (int i = 0; i < valueNodes.getLength(); ++i) {
            Node node = valueNodes.item(i);
            if (node instanceof Element) {
                values.add(Double.parseDouble(node.getTextContent()));
            }
        }

        SMCUserDefinedDistribution dist = new SMCUserDefinedDistribution(name, values);
        dist.setRandomStart(randomStart);
        return dist;
    }
    
	private void parseSharedPlaces(Document doc, TimedArcPetriNetNetwork network, ConstantStore constants) throws FormatException {
		NodeList sharedPlaceNodes = doc.getElementsByTagName("shared-place");

		for(int i = 0; i < sharedPlaceNodes.getLength(); i++){
			Node node = sharedPlaceNodes.item(i);

			if(node instanceof Element){
				SharedPlace place = parseSharedPlace((Element)node, network, constants);
				network.add(place);
			}
		}
	}

	private SharedPlace parseSharedPlace(Element element, TimedArcPetriNetNetwork network, ConstantStore constants) throws FormatException {
		String name = element.getAttribute("name");
		TimeInvariant invariant = TimeInvariant.parse(element.getAttribute("invariant"), constants);
		//int numberOfTokens = Integer.parseInt(element.getAttribute("initialMarking"));

		if(name.equalsIgnoreCase("true") || name.equalsIgnoreCase("false")) {
			name = "_" + name;
			if(firstPlaceRenameWarning) {
				messages.add(PLACENAME_ERROR_MESSAGE);
				firstPlaceRenameWarning = false;
			}
		}
		SharedPlace place = new SharedPlace(name, invariant);
		place.setUid(uidAttribute(element));
        place.setCurrentMarking(network.marking());
        place.setColorType(parsePlaceColorType(element));
		//place.addTokens(numbesrOfTokens);
        addColoredDependencies(place,element, network, constants);


        return place;
	}

	private void parseSharedTransitions(Document doc, TimedArcPetriNetNetwork network, ConstantStore constants) {
		NodeList sharedTransitionNodes = doc.getElementsByTagName("shared-transition");

		for(int i = 0; i < sharedTransitionNodes.getLength(); i++){
			Node node = sharedTransitionNodes.item(i);

			if(node instanceof Element){
				SharedTransition transition = parseSharedTransition((Element)node, constants);
				network.add(transition);
			}
		}
	}

	private SharedTransition parseSharedTransition(Element element, ConstantStore constants) {
		String name = element.getAttribute("name");
		boolean urgent = Boolean.parseBoolean(element.getAttribute("urgent"));
        boolean isUncontrollable = element.getAttribute("player").equals("1");
        String distrib = element.getAttribute("distribution");
        String weightStr = element.getAttribute("weight");
		String firingModeStr = element.getAttribute("firingMode");
        SMCDistribution distribution = SMCDistribution.defaultDistribution();
        Probability weight = new DoubleProbability(1.0);
		FiringMode firingMode = new RandomFiringMode();
        if(!distrib.isEmpty()){
            distribution = SMCDistribution.parseXml(element, constants);
        }
        if(!weightStr.isEmpty()) {
            weight = Probability.parseProbability(weightStr, constants);
        }
		if (!firingModeStr.isEmpty()) {
			firingMode = getFiringMode(firingModeStr);
		}

		SharedTransition st = new SharedTransition(name);
		st.setUid(uidAttribute(element));
		st.setUrgent(urgent);
		st.setUncontrollable(isUncontrollable);
        st.setDistribution(distribution);
        st.setWeight(weight);
		st.setFiringMode(firingMode);
		return st;
	}

	private FiringMode getFiringMode(String firingModeStr) {
		switch (firingModeStr) {
			case "Oldest":
				return new OldestFiringMode();
			case "Youngest":
				return new YoungestFiringMode();
			case "Random":
				return new RandomFiringMode();
			default:
				return null;
		}
	}

	private Collection<Template> parseTemplates(Document doc, TimedArcPetriNetNetwork network, ConstantStore constants) throws FormatException {
		Collection<Template> templates = new ArrayList<Template>();
		NodeList nets = doc.getElementsByTagName("net");
		
		if(nets.getLength() <= 0)
			throw new FormatException("File did not contain any TAPN components.");
		
		for (int i = 0; i < nets.getLength(); i++) {
			Template template = parseTimedArcPetriNet(nets.item(i), network, constants);
            template.setHasPositionalInfo(hasPositionalInfo(nets.item(i)));
			templates.add(template);
		}
		return templates;
	}

    private boolean hasPositionalInfo(Node netNode) {
        if (netNode instanceof Element) {
            NodeList children = netNode.getChildNodes();
            for (int i = 0; i < children.getLength(); ++i) {
                Node child = children.item(i);
                if (child instanceof Element) {
                    Element element = (Element) child;
                    if (element.getNodeName().equals("place") || element.getNodeName().equals("transition")) {
                        if (element.hasAttribute("positionX")) {
                            return true;
                        }
                    }
                }
            }
        }

        return false;
    }

	private List<Constant> parseConstants(Document doc) {
		List<Constant> constants = new ArrayList<Constant>();
		NodeList constantNodes = doc.getElementsByTagName("constant");
		for (int i = 0; i < constantNodes.getLength(); i++) {
			Node c = constantNodes.item(i);
            if (XmlUtil.isDescendantOfTag(c, "watch")) {
                continue;
            }

			if (c instanceof Element && !isRealConstant((Element) c)) {
				Constant constant = parseConstant((Element) c);
				constants.add(constant);
			}
		}
		return constants;
	}

	private List<RealConstant> parseRealConstants(Document doc) {
		List<RealConstant> constants = new ArrayList<RealConstant>();
		NodeList constantNodes = doc.getElementsByTagName("constant");
		for (int i = 0; i < constantNodes.getLength(); ++i) {
			Node c = constantNodes.item(i);
			if (XmlUtil.isDescendantOfTag(c, "watch")) {
				continue;
			}

			if (c instanceof Element && isRealConstant((Element) c)) {
				constants.add(parseRealConstant((Element) c));
			}
		}
		return constants;
	}

	private boolean isRealConstant(Element constantElement) {
		return "real".equals(constantElement.getAttribute("type"));
	}

	private RealConstant parseRealConstant(Element constantElement) {
		String name = constantElement.getAttribute("name");
		String valueAttr = constantElement.getAttribute("value");
		if (valueAttr.contains(",")) {
			LinkedHashSet<Double> setVals = new LinkedHashSet<>();
			for (String val : valueAttr.split(",")) {
				setVals.add(Double.parseDouble(val.trim()));
			}

			return new RealConstant(name, setVals);
		}

		return new RealConstant(name, Double.parseDouble(valueAttr));
	}

	private Template parseTimedArcPetriNet(Node tapnNode, TimedArcPetriNetNetwork network, ConstantStore constants) throws FormatException {
        String name = getTAPNName(tapnNode);

		boolean active = getActiveStatus(tapnNode);

		TimedArcPetriNet tapn = new TimedArcPetriNet(name);
		tapn.setUid(uidAttribute((Element) tapnNode));
		tapn.setActive(active);
		network.add(tapn);
		nameGenerator.add(tapn);
		
		DataLayer guiModel = new DataLayer();
		Template template = new Template(tapn, guiModel, new Zoomer());

		NodeList nodeList = tapnNode.getChildNodes();
		for (int i = 0; i < nodeList.getLength(); i++) {
			Node node = nodeList.item(i);
			if(node instanceof Element){
				parseElement((Element)node, template, network, constants);
			}
		}
		// Transport arcs get their model arc only once both halves are parsed, so arc uids are set last
		for (Map.Entry<Arc, String> entry : arcUids.entrySet()) {
			HasUid arc = TimedArcPetriNetNetworkWriter.underlyingArc(entry.getKey());
			if (arc != null && arc.getUid() == null) {
				arc.setUid(entry.getValue());
			}
		}
		arcUids.clear();

		return template;
	}

	private boolean getActiveStatus(Node tapnNode) {
        if (tapnNode instanceof Element) {
            Element element = (Element)tapnNode;
            String activeString = element.getAttribute("active");

            if (activeString == null || activeString.equals(""))
                return true;
            else
                return activeString.equals("true");
        } else {
            return true;
        }
    }

	private void parseElement(Element element, Template template, TimedArcPetriNetNetwork network, ConstantStore constants) throws FormatException {
		if ("labels".equals(element.getNodeName())) {
			AnnotationNote note = parseAnnotation(element);
			template.guiModel().addPetriNetObject(note);
		} else if ("place".equals(element.getNodeName())) {
			TimedPlaceComponent place;
			try {
				place = parsePlace(element, network, template.model(), constants);
			} catch (FormatException e) {
				throw new FormatException("Error in place " + element.getAttribute("id") + " of component " + template.model().name() + ": " + e.getMessage(), e);
			}
			template.guiModel().addPetriNetObject(place);
		} else if ("transition".equals(element.getNodeName())) {
			TimedTransitionComponent transition = parseTransition(element, network, template.model(), constants);
			template.guiModel().addPetriNetObject(transition);
		} else if (element.getNodeName().matches("arc|outputArc|inputArc|inhibitorArc|transportArc")) {
            try {
                parseAndAddArc(element, template, constants, network);
            } catch (FormatException e) {
                throw new FormatException("Error in arc " + element.getAttribute("id") + " of component " + template.model().name() + ": " + e.getMessage(), e);
            }
        }
	}

	private boolean isNameAllowed(String name) {
		Require.that(name != null, "name was null");

		return !name.isEmpty() && java.util.regex.Pattern.matches("[a-zA-Z]([_a-zA-Z0-9])*", name);
	}


	private String getTAPNName(Node tapnNode) {
		if (tapnNode instanceof Element) {
			Element element = (Element)tapnNode;
			String name = element.getAttribute("name");

			if (name == null || name.equals(""))
				name = element.getAttribute("id");

			if(!isNameAllowed(name)){
				name = nameGenerator.getNewTemplateName();
			}
			nameGenerator.updateTemplateIndex(name);
			return name;
		} else {
			return nameGenerator.getNewTemplateName();
		}
	}

	private AnnotationNote parseAnnotation(Element annotation) {
		int positionXInput = 0;
		int positionYInput = 0;
		int widthInput = 0;
		int heightInput = 0;
		boolean borderInput = true;

		String positionXTempStorage = annotation.getAttribute("positionX");
		String positionYTempStorage = annotation.getAttribute("positionY");
		String widthTemp = annotation.getAttribute("width");
		String heightTemp = annotation.getAttribute("height");
		String borderTemp = annotation.getAttribute("border");

		String text = annotation.getTextContent();

		if (positionXTempStorage.length() > 0) {
			positionXInput = Integer.parseInt(positionXTempStorage) + 1;
		}

		if (positionYTempStorage.length() > 0) {
			positionYInput = Integer.parseInt(positionYTempStorage) + 1;
		}

		if (widthTemp.length() > 0) {
			widthInput = Integer.parseInt(widthTemp) + 1;
		}

		if (heightTemp.length() > 0) {
			heightInput = Integer.parseInt(heightTemp) + 1;
		}

		if (borderTemp.length() > 0) {
			borderInput = Boolean.parseBoolean(borderTemp);
		} else {
			borderInput = true;
		}
        AnnotationNote note = new AnnotationNote(text, positionXInput, positionYInput, widthInput, heightInput, borderInput);
        note.setUid(uidAttribute(annotation));
        return note;
	}

	private TimedTransitionComponent parseTransition(Element transition, TimedArcPetriNetNetwork network, TimedArcPetriNet tapn, ConstantStore constants) {
		String posX = transition.getAttribute("positionX");
		String posY = transition.getAttribute("positionY");
		String nameOffsetX = transition.getAttribute("nameOffsetX");
		String nameOffsetY = transition.getAttribute("nameOffsetY");
		String angleStr = transition.getAttribute("angle");
        String distrib = transition.getAttribute("distribution");
        String weightStr = transition.getAttribute("weight");
		String firingModeStr = transition.getAttribute("firingMode");
	    int positionXInput = 0;
		int positionYInput = 0;
		int nameOffsetXInput = 0;
		int nameOffsetYInput = 0;
		int angle = 0;
        SMCDistribution distribution = SMCDistribution.defaultDistribution();
        Probability weight = new DoubleProbability(1.0);
		FiringMode firingMode = new RandomFiringMode();

		if(!posX.isEmpty()){
		    positionXInput = (int)Double.parseDouble(posX);
        }
		if(!posY.isEmpty()){
		    positionYInput = (int)Double.parseDouble(posY);
        }
		if(!nameOffsetX.isEmpty()){
		    nameOffsetXInput = (int)Double.parseDouble(nameOffsetX);
        }
		if(!nameOffsetY.isEmpty()){
		    nameOffsetYInput = (int)Double.parseDouble(nameOffsetY);
        }
		if(!angleStr.isEmpty()){
		    angle = Integer.parseInt(angleStr);
        }
        if(!distrib.isEmpty()){
            distribution = SMCDistribution.parseXml(transition, constants);
        }
        if(!weightStr.isEmpty()) {
            weight = Probability.parseProbability(weightStr, constants);
        }
		if (!firingModeStr.isEmpty()) {
			firingMode = getFiringMode(firingModeStr);
		}
		String idInput = transition.getAttribute("id");
		String nameInput = transition.getAttribute("name");
		boolean isUrgent = Boolean.parseBoolean(transition.getAttribute("urgent"));

		String player = transition.getAttribute("player");
		idResolver.add(tapn.name(), idInput, nameInput);

		boolean infiniteServer = transition.getAttribute("infiniteServer").equals("true");

		boolean displayName = transition.getAttribute("displayName").equals("false") ? false : true;


		if (idInput.length() == 0 && nameInput.length() > 0) {
			idInput = nameInput;
		}

		if (nameInput.length() == 0 && idInput.length() > 0) {
			nameInput = idInput;
		}
        GuardExpression guardExpr = null;

        Node conditionNode = getFirstDirectChild(transition, "condition");
        if (conditionNode != null) {
            guardExpr = loadTACPN.parseGuardExpression(getFirstDirectChild(conditionNode, "structure"));
        }
		
		TimedTransition t = new TimedTransition(nameInput, guardExpr);
		t.setUid(uidAttribute(transition));
		t.setUrgent(isUrgent);
		t.setUncontrollable(player.equals("1"));
        t.setDistribution(distribution);
        t.setWeight(weight);
		t.setFiringMode(firingMode);
		if(network.isNameUsedForShared(nameInput)){
			t.setName(nameGenerator.getNewTransitionName(tapn)); // introduce temporary name to avoid exceptions
			tapn.add(t);
			network.getSharedTransitionByName(nameInput).makeShared(t);
		}else{
			tapn.add(t);
		}
		nameGenerator.updateIndicesForAllModels(nameInput);
		TimedTransitionComponent transitionComponent = new TimedTransitionComponent(
				positionXInput, positionYInput, idInput,
				nameOffsetXInput, nameOffsetYInput,
            angle, lens);
		transitionComponent.setUnderlyingTransition(t);
		
		if (!displayName){
			transitionComponent.setAttributesVisible(false);
		}
		return transitionComponent;
	}

	private TimedPlaceComponent parsePlace(Element place, TimedArcPetriNetNetwork network, TimedArcPetriNet tapn, ConstantStore constants) throws FormatException {
        String placePosX = place.getAttribute("positionX");
        String placePosY = place.getAttribute("positionY");
        String nameOffsetX = place.getAttribute("nameOffsetX");
        String nameOffsetY = place.getAttribute("nameOffsetY");
        int positionXInput = 0;
        int positionYInput = 0;
	    if(!placePosX.isEmpty()){
	        positionXInput = (int)Double.parseDouble(placePosX);
        }
	    if(!placePosY.isEmpty()){
            positionYInput = (int)Double.parseDouble(placePosY);
        }
		String idInput = place.getAttribute("id");
		String nameInput = place.getAttribute("name");

		int nameOffsetXInput = 0;
        int nameOffsetYInput = 0;
		if(!nameOffsetX.isEmpty()){
		    nameOffsetXInput = (int)Double.parseDouble(nameOffsetX);
        }
		if(!nameOffsetY.isEmpty()){
		    nameOffsetYInput = (int)Double.parseDouble(nameOffsetY);
        }

		String invariant = place.getAttribute("invariant");
		boolean displayName = place.getAttribute("displayName").equals("false") ? false : true;

		if (idInput.length() == 0 && nameInput.length() > 0) {
			idInput = nameInput;
		}

		if (nameInput.length() == 0 && idInput.length() > 0) {
			nameInput = idInput;
		}

		if(nameInput.equalsIgnoreCase("true") || nameInput.equalsIgnoreCase("false")) {
			nameInput = "_" + nameInput;
			if(firstPlaceRenameWarning) {
                messages.add(PLACENAME_ERROR_MESSAGE);
				firstPlaceRenameWarning = false;
			}
		}

		idResolver.add(tapn.name(), idInput, nameInput);

		TimedPlace p;
		if(network.isNameUsedForShared(nameInput)){
			p = network.getSharedPlaceByName(nameInput);
            tapn.add(p);
		}else{
		    p = new LocalTimedPlace(nameInput, TimeInvariant.parse(invariant, constants), parsePlaceColorType(place));
		    p.setUid(uidAttribute(place));
		    tapn.add(p);
            addColoredDependencies(p, place, network, constants);
		}
		nameGenerator.updateIndicesForAllModels(nameInput);
		TimedPlaceComponent placeComponent = new TimedPlaceComponent(positionXInput, positionYInput, idInput, nameOffsetXInput, nameOffsetYInput, lens);
		placeComponent.setUnderlyingPlace(p);

		if (!displayName){
			placeComponent.setAttributesVisible(false);
		}

        return placeComponent;
	}

	private ColorType parsePlaceColorType(Element element){
        ColorType ct = ColorType.COLORTYPE_DOT;
        Node typeNode = element.getElementsByTagName("type").item(0);
        if (typeNode != null) {
            try {
                ct = loadTACPN.parseUserSort(typeNode);
            } catch (FormatException e) {
                e.printStackTrace();
            }
        }
        return ct;
    }

	private void addColoredDependencies(TimedPlace p, Element place, TimedArcPetriNetNetwork network, ConstantStore constants) throws FormatException {
        List<ColoredTimeInvariant> ctiList = new ArrayList<>();
        int initialMarkingInput = Integer.parseInt(place.getAttribute("initialMarking"));

        ArcExpression colorMarking = null;
        NodeList nodes = place.getElementsByTagName("colorinvariant");
        if (nodes != null) {
            for (int i = 0; i < nodes.getLength(); ++i) {
                Pair<String, Vector<Color>> pair = parseColorInvariant((Element)nodes.item(i), network);
                ColoredTimeInvariant cti = ColoredTimeInvariant.parse(pair.getFirst(), constants, pair.getSecond());
                ctiList.add(cti);
            }
        }
        if (place.getAttribute("inscription").length() > 0) {
            ctiList.add(ColoredTimeInvariant.parse(place.getAttribute("inscription"), constants, new Vector<Color>() {{
                add(Color.STAR_COLOR);
            }}));
        }
        Node hlInitialMarkingNode = place.getElementsByTagName("hlinitialMarking").item(0);

        if (hlInitialMarkingNode instanceof Element) {
            try {
                colorMarking = loadTACPN.parseArcExpression(((Element)hlInitialMarkingNode).getElementsByTagName("structure").item(0), p.getColorType());
            } catch (FormatException e) {
                e.printStackTrace();
            }
        }

	    p.setCtiList(ctiList);
        ExpressionContext context = new ExpressionContext(new HashMap<String, Color>(), loadTACPN.getColortypes());
        List<TimedToken> tokens;
        if (colorMarking != null) {
            p.setTokenExpression(colorMarking, loadTACPN.constructCleanAddExpression(colorMarking));
            tokens = evaluateInitialMarking(colorMarking, p, context);
            p.setNumberOfTokens(tokens.size());
        } else {
            tokens = new ArrayList<>(initialMarkingInput);
            for (int i = 0; i < initialMarkingInput; ++i) {
                //Regular tokens will just be dotconstant
                tokens.add(new TimedToken(p, ColorType.COLORTYPE_DOT.getFirstColor()));
            }
            if (initialMarkingInput > 1) {
                Vector<ColorExpression> v = new Vector<>();
                v.add(new DotConstantExpression());
                Vector<ArcExpression> numbOfExpression = new Vector<>();
                numbOfExpression.add(new NumberOfExpression(initialMarkingInput, v));
                p.setTokenExpression(new AddExpression(numbOfExpression));
            }
        }
        applyInitialMarkingAges(place, tokens);
        tokens.forEach(network.marking()::add);
    }

    private List<TimedToken> evaluateInitialMarking(ArcExpression expression, TimedPlace place, ExpressionContext context) {
        List<TimedToken> tokens = new ArrayList<>();
        Collection<ArcExpression> expressions = expression instanceof AddExpression
            ? ((AddExpression)expression).getAddExpression()
            : Collections.singleton(expression);

        for (ArcExpression child : expressions) {
            for (Map.Entry<Color, Integer> entry : child.eval(context).entrySet()) {
                for (int i = 0; i < entry.getValue(); ++i) {
                    tokens.add(new TimedToken(place, entry.getKey()));
                }
            }
        }
        return tokens;
    }

    private void applyInitialMarkingAges(Element place, List<TimedToken> tokens) throws FormatException {
        Node markingAge = getFirstDirectChild(place, "initialMarkingAge");
        if (markingAge != null) {
            List<Element> tokenElements = new ArrayList<>();
            NodeList children = markingAge.getChildNodes();
            for (int i = 0; i < children.getLength(); ++i) {
                if (children.item(i) instanceof Element && children.item(i).getNodeName().equals("token")) {
                    tokenElements.add((Element)children.item(i));
                }
            }

            if (tokenElements.size() > tokens.size()) {
                throw new FormatException("The number of initial token ages does not match the initial marking of place " + place.getAttribute("name") + ".");
            }

            List<TimedToken> remainingTokens = new ArrayList<>(tokens);
            for (Element tokenElement : tokenElements) {
                String color = tokenElement.getAttribute("color");
                TimedToken matchingToken = color.isEmpty() && !remainingTokens.isEmpty() ? remainingTokens.get(0) : null;
                if (matchingToken == null) {
                    for (TimedToken token : remainingTokens) {
                        if (token.color().toString().equals(color)) {
                            matchingToken = token;
                            break;
                        }
                    }
                }

                if (matchingToken == null) {
                    throw new FormatException("Initial token color " + color + " does not match the initial marking of place " + place.getAttribute("name") + ".");
                }

                matchingToken.setAge(parseInitialMarkingAge(tokenElement.getAttribute("age"), place));
                remainingTokens.remove(matchingToken);
            }

            return;
        }
    }

    private BigDecimal parseInitialMarkingAge(String value, Element place) throws FormatException {
        try {
            BigDecimal age = new BigDecimal(value);
            if (age.signum() < 0) {
                throw new FormatException("Initial token ages must be nonnegative.");
            }
            
            return age;
        } catch (NumberFormatException e) {
            throw new FormatException("Invalid initial token age in place " + place.getAttribute("name") + ".", e);
        }
    }

	private void parseAndAddArc(Element arc, Template template, ConstantStore constants, TimedArcPetriNetNetwork network) throws FormatException {
		String idInput = arc.getAttribute("id");
		String sourceInput = arc.getAttribute("source");
		String targetInput = arc.getAttribute("target");
		boolean taggedArc = arc.getAttribute("tagged").equals("true") ? true : false;
		String inscriptionTempStorage = arc.getAttribute("inscription");
		String type = arc.getAttribute("type");
		if(type.isEmpty()){
            switch (arc.getNodeName()) {
                case "transportArc":
                    type = "transport";
                    break;
                case "inhibitorArc":
                    type = "inhibitor";
                    break;
                case "inputArc":
                    type = "timed";
                    break;
                default:
                    type = "";
                    break;
            }
        }
		int nameOffsetXInput;
		int nameOffsetYInput;
		
		//This check is done, as arcs in nets saved before this change do not have a nameOffset
		if(!arc.getAttribute("nameOffsetX").equals("") && !arc.getAttribute("nameOffsetY").equals("")) {
			nameOffsetXInput = (int) Double.parseDouble(arc.getAttribute("nameOffsetX"));
			nameOffsetYInput = (int) Double.parseDouble(arc.getAttribute("nameOffsetY"));
		} else {
			nameOffsetXInput = 0;
			nameOffsetYInput = 0;
		}
		
		sourceInput = idResolver.get(template.model().name(), sourceInput);
		targetInput = idResolver.get(template.model().name(), targetInput);
		
		PlaceTransitionObject sourceIn = template.guiModel().getPlaceTransitionObject(sourceInput);
		PlaceTransitionObject targetIn = template.guiModel().getPlaceTransitionObject(targetInput);
		
		// add the insets and offset
		int _startx = sourceIn.getX() + sourceIn.centreOffsetLeft();
		int _starty = sourceIn.getY() + sourceIn.centreOffsetTop();

		int _endx = targetIn.getX() + targetIn.centreOffsetLeft();
		int _endy = targetIn.getY() + targetIn.centreOffsetTop();

		//Get weight if any
		Weight weight = new IntWeight(1);
		if(arc.hasAttribute("weight")){
			weight = Weight.parseWeight(arc.getAttribute("weight"), constants);
		}
        ArcExpression arcExpr = null;
        List<ColoredTimeInterval> ctiList = new ArrayList<ColoredTimeInterval>();
        Node hlInscription = getFirstDirectChild(arc, "hlinscription");
        if (hlInscription != null) {
            hlInscription = getFirstDirectChild(hlInscription, "structure");
        }
        
        if (hlInscription != null) {
            var place = sourceIn instanceof TimedPlaceComponent
                ? ((TimedPlaceComponent)sourceIn).underlyingPlace()
                : ((TimedPlaceComponent)targetIn).underlyingPlace();
            arcExpr = loadTACPN.parseArcExpression(hlInscription, place.getColorType());
        }

        NodeList intervalNodes = arc.getElementsByTagName("colorinterval");
        if (intervalNodes != null) {
            for (int i = 0; i < intervalNodes.getLength(); i++) {
                if (intervalNodes.item(i) instanceof  Element) {
                    Element interval = (Element) intervalNodes.item(i);
                    Pair<String, Vector<Color>> pair =  parseColorInvariant(interval, network);
                    ColoredTimeInterval coloredinterval = ColoredTimeInterval.parse(pair.getFirst(), constants, pair.getSecond());
                    ctiList.add(coloredinterval);
                }
            }
        }

		Arc tempArc;
        Arc tempArc2 = null;

		if (type.equals("tapnInhibitor") || type.equals("inhibitor")) {

			tempArc = parseAndAddTimedInhibitorArc(idInput, taggedArc,
					inscriptionTempStorage, sourceIn, targetIn,
                _endx, _endy,template, constants, weight, arcExpr);

		} else {
			if (type.equals("timed")) {
				tempArc = parseAndAddTimedInputArc(idInput, taggedArc,
						inscriptionTempStorage, sourceIn, targetIn,
                    _endx, _endy, template, constants, weight, ctiList, arcExpr);

			} else if (type.equals("transport")) {
                String transition = arc.getAttribute("transition");
                if(transition.isEmpty()){
                    tempArc = parseAndAddTransportArc(idInput, taggedArc,
                        inscriptionTempStorage, sourceIn, targetIn,
                        _endx, _endy, template, constants, weight, ctiList, arcExpr);
                } else {
                    transition = idResolver.get(template.model().name(), transition);
                    PlaceTransitionObject transitionIn = template.guiModel().getPlaceTransitionObject(transition);

                    tempArc = parseAndAddTransportArc(idInput, taggedArc,
                        inscriptionTempStorage, sourceIn, transitionIn,
                        _endx, _endy, template, constants, weight, ctiList, arcExpr);

                    tempArc2 = parseAndAddTransportArc(idInput, taggedArc,
                        inscriptionTempStorage, transitionIn, targetIn,
                        _endx, _endy, template, constants, weight, ctiList, arcExpr);
                }
			} else {
				tempArc = parseAndAddTimedOutputArc(idInput, taggedArc,
						inscriptionTempStorage, sourceIn, targetIn,
                    _endx, _endy, template, weight, arcExpr);
			}

		}
		tempArc.setNameOffsetX(nameOffsetXInput);
		tempArc.setNameOffsetY(nameOffsetYInput);
		String uid = uidAttribute(arc);
		if (uid != null) {
			arcUids.put(tempArc, uid);
			if (tempArc2 != null) arcUids.put(tempArc2, uid);
		}

		parseArcPath(arc, tempArc);
		if(tempArc2 != null){
            tempArc2.setNameOffsetX(nameOffsetXInput);
            tempArc2.setNameOffsetY(nameOffsetYInput);

            parseArcPath(arc, tempArc2);
        }
	}

	private TimedOutputArcComponent parseAndAddTimedOutputArc(String idInput, boolean taggedArc,
                                                              String inscriptionTempStorage, PlaceTransitionObject sourceIn,
                                                              PlaceTransitionObject targetIn,
                                                              int _endx, int _endy, Template template, Weight weight,ArcExpression expr) throws FormatException {

		TimedOutputArcComponent tempArc = new TimedOutputArcComponent(sourceIn, targetIn,	(!inscriptionTempStorage.equals("") ? Integer.parseInt(inscriptionTempStorage) : 1), idInput);

		TimedPlace place = template.model().getPlaceByName(targetIn.getName());
		TimedTransition transition = template.model().getTransitionByName(sourceIn.getName());

		TimedOutputArc outputArc = new TimedOutputArc(transition, place, weight, expr);
		tempArc.setUnderlyingArc(outputArc);

		if(template.model().hasArcFromTransitionToPlace(outputArc.source(),outputArc.destination())) {
			throw new FormatException("Multiple arcs between a place and a transition is not allowed");
		}

		template.guiModel().addPetriNetObject(tempArc);
		template.model().add(outputArc);

		return tempArc;
	}

	private TimedTransportArcComponent parseAndAddTransportArc(String idInput, boolean taggedArc,
                                                               String inscriptionTempStorage, PlaceTransitionObject sourceIn,
                                                               PlaceTransitionObject targetIn,
                                                               int _endx, int _endy, Template template, ConstantStore constants, Weight weight, List<ColoredTimeInterval> ctiList, ArcExpression expr) {

		
		String[] inscriptionSplit = {};
		if (inscriptionTempStorage.contains(":")) {
			inscriptionSplit = inscriptionTempStorage.split(":");
		} else{
		    inscriptionSplit = new String[]{inscriptionTempStorage};
        }
		boolean isInPreSet = false;
		if (sourceIn instanceof Place) {
			isInPreSet = true;
		}

		TimedTransportArcComponent tempArc = new TimedTransportArcComponent(new TimedInputArcComponent(new TimedOutputArcComponent(sourceIn, targetIn, 1, idInput)), -1, isInPreSet);


		if (isInPreSet) {
			if (postsetArcs.containsKey(targetIn)) {
				TimedTransportArcComponent postsetTransportArc = postsetArcs.get(targetIn);
				TimedPlace sourcePlace = template.model().getPlaceByName(sourceIn.getName());
				TimedTransition trans = template.model().getTransitionByName(targetIn.getName());
				TimedPlace destPlace = template.model().getPlaceByName(postsetTransportArc.getTarget().getName());

                TimeInterval timeInterval = TimeInterval.parse(inscriptionSplit[0],	constants);

				assert (sourcePlace != null);
				assert (trans != null);
				assert (destPlace != null);
				int groupNr = 1;
                if(inscriptionSplit.length < 2){
                    for (Object pt : tempArc.getTarget().getPostset()) {
                        if (pt instanceof TimedTransportArcComponent) {
                            if (((TimedTransportArcComponent) pt).getGroupNr() > groupNr) {
                                groupNr = ((TimedTransportArcComponent) pt).getGroupNr();
                            }
                        }
                    }
                } else {
                    groupNr = Integer.parseInt(inscriptionSplit[1]);
                }
                tempArc.setGroupNr(groupNr);
                postsetTransportArc.setGroupNr(groupNr);

				TransportArc transArc = new TransportArc(sourcePlace, trans, destPlace, timeInterval, weight,expr,transportExpr);
				transArc.setColorTimeIntervals(ctiList);

				tempArc.setUnderlyingArc(transArc);
				postsetTransportArc.setUnderlyingArc(transArc);
				template.guiModel().addPetriNetObject(tempArc);
				template.guiModel().addPetriNetObject(postsetTransportArc);
				template.model().add(transArc);

				postsetArcs.remove(targetIn);
			} else {
                transportExpr = expr;
                presetArcs.put((TimedTransitionComponent) targetIn,	tempArc);
				transportArcsTimeIntervals.put(tempArc, TimeInterval.parse(inscriptionSplit[0], constants));
                coloredTransportArcsTimeIntervals.put(tempArc, ctiList);

            }
		} else {
			if (presetArcs.containsKey(sourceIn)) {
				TimedTransportArcComponent presetTransportArc = presetArcs.get(sourceIn);
				TimedPlace sourcePlace = template.model().getPlaceByName(presetTransportArc.getSource().getName());
				TimedTransition trans = template.model().getTransitionByName(sourceIn.getName());
				TimedPlace destPlace = template.model().getPlaceByName(targetIn.getName());
				TimeInterval interval = transportArcsTimeIntervals.get(presetTransportArc);
                List<ColoredTimeInterval> timeIntervals = coloredTransportArcsTimeIntervals.get(presetTransportArc);

                assert (sourcePlace != null);
				assert (trans != null);
				assert (destPlace != null);
                int groupNr = 1;
                if(inscriptionSplit.length < 2){
                    for (Object pt : tempArc.getSource().getPostset()) {
                        if (pt instanceof TimedTransportArcComponent) {
                            if (((TimedTransportArcComponent) pt).getGroupNr() > groupNr) {
                                groupNr = ((TimedTransportArcComponent) pt).getGroupNr();
                            }
                        }
                    }
                } else {
                    groupNr = Integer.parseInt(inscriptionSplit[1]);
                }
                tempArc.setGroupNr(groupNr);
                presetTransportArc.setGroupNr(groupNr);

				TransportArc transArc = new TransportArc(sourcePlace, trans, destPlace, interval, weight,transportExpr,expr);
				transArc.setColorTimeIntervals(timeIntervals);
                transportExpr = null;

				tempArc.setUnderlyingArc(transArc);
				presetTransportArc.setUnderlyingArc(transArc);
				template.guiModel().addPetriNetObject(presetTransportArc);
				template.guiModel().addPetriNetObject(tempArc);
				template.model().add(transArc);

				presetArcs.remove(sourceIn);
				transportArcsTimeIntervals.remove(presetTransportArc);
			} else {
				postsetArcs.put((TimedTransitionComponent) sourceIn, tempArc);
				transportExpr = expr;
			}
		}
		return tempArc;
	}

	private Arc parseAndAddTimedInputArc(String idInput, boolean taggedArc,
                                         String inscriptionTempStorage, PlaceTransitionObject sourceIn,
                                         PlaceTransitionObject targetIn,
                                         int _endx, int _endy, Template template, ConstantStore constants, Weight weight,List<ColoredTimeInterval> ctiList, ArcExpression expr ) throws FormatException {
        TimedInputArcComponent tempArc = new TimedInputArcComponent(new TimedOutputArcComponent(sourceIn, targetIn, 1, idInput), lens);

		TimedPlace place = template.model().getPlaceByName(sourceIn.getName());
		TimedTransition transition = template.model().getTransitionByName(targetIn.getName());

		TimeInterval timeInterval = TimeInterval.parse(inscriptionTempStorage, constants);
        //ctiList.add(ColoredTimeInterval.parse(inscriptionTempStorage, constants, new Vector<Color>(){{add(Color.STAR_COLOR);}}));

        TimedInputArc inputArc = new TimedInputArc(place, transition, timeInterval, weight, expr);
        inputArc.setColorTimeIntervals(ctiList);
		tempArc.setUnderlyingArc(inputArc);

		if(template.model().hasArcFromPlaceToTransition(inputArc.source(), inputArc.destination())) {
			throw new FormatException("Multiple arcs between a place and a transition is not allowed");
		}

		template.guiModel().addPetriNetObject(tempArc);
		template.model().add(inputArc);

		return tempArc;
	}

	private Arc parseAndAddTimedInhibitorArc(String idInput, boolean taggedArc,
                                             String inscriptionTempStorage, PlaceTransitionObject sourceIn,
                                             PlaceTransitionObject targetIn,
                                             int _endx, int _endy, Template template, ConstantStore constants, Weight weight, ArcExpression arcExpr) {
		TimedPlace place = template.model().getPlaceByName(sourceIn.getName());
		TimedTransition transition = template.model().getTransitionByName(targetIn.getName());
		TimeInterval interval = TimeInterval.parse(inscriptionTempStorage, constants);
		
		if(!interval.equals(TimeInterval.ZERO_INF) && firstInhibitorIntervalWarning) {
            messages.add("The chosen model contained inhibitor arcs with unsupported intervals.\n\nTAPAAL only supports inhibitor arcs with intervals [0,inf).\n\nAny other interval on inhibitor arcs will be replaced with [0,inf).");
			firstInhibitorIntervalWarning = false;
		}

		TimedInhibitorArc inhibArc = new TimedInhibitorArc(place, transition, interval, weight, arcExpr);
        TimedInhibitorArcComponent tempArc = new TimedInhibitorArcComponent((TimedPlaceComponent)sourceIn, (TimedTransitionComponent)targetIn, inhibArc);
		tempArc.setUnderlyingArc(inhibArc);
		template.guiModel().addPetriNetObject(tempArc);
		template.model().add(inhibArc);

		return tempArc;
	}

	private static String uidAttribute(Element element) {
		String uid = element.getAttribute("uid");
		return uid.isEmpty() ? null : uid;
	}

	/**
	 * Drops malformed uids and duplicates (the first holder in document order keeps the uid), moves the uid counter
	 * past every uid in use and past the saved counter, and then gives every element without a uid a fresh one in a
	 * fixed order, so loading an unsaved net again gives the same uids. Annotation notes of {@code templates} come last.
	 */
	static void repairUids(TimedArcPetriNetNetwork network, Iterable<? extends HasUid> queries, Iterable<Template> templates, Document doc) {
		UidRepair repair = new UidRepair();
		for (SharedPlace place : network.sharedPlaces()) repair.keep(place, 'p');
		for (SharedTransition transition : network.sharedTransitions()) repair.keep(transition, 's');
		for (TimedArcPetriNet tapn : network.allTemplates()) {
			repair.keep(tapn, 'c');
			for (TimedPlace place : tapn.places()) repair.keep(place, 'p');
			for (TimedTransition transition : tapn.transitions()) repair.keep(transition, 't');
			for (TimedInputArc arc : tapn.inputArcs()) repair.keep(arc, 'a');
			for (TimedOutputArc arc : tapn.outputArcs()) repair.keep(arc, 'a');
			for (TimedInhibitorArc arc : tapn.inhibitorArcs()) repair.keep(arc, 'a');
			for (TransportArc arc : tapn.transportArcs()) repair.keep(arc, 'a');
		}
		for (HasUid query : queries) repair.keep(query, 'q');
		for (Template template : templates) {
			for (AnnotationNote note : template.guiModel().getLabels()) repair.keep(note, 'n');
		}

		int savedNextUid = 0;
		String nextUid = doc.getDocumentElement().getAttribute("nextUid");
		if (nextUid.matches("[0-9]{1,9}")) {
			savedNextUid = Integer.parseInt(nextUid);
		}
		network.setNextUid(Math.max(savedNextUid, repair.maxNumber + 1));
		network.assignMissingUids(queries);
		for (Template template : templates) {
			for (AnnotationNote note : template.guiModel().getLabels()) network.uidOf(note, 'n');
		}
	}

	private static class UidRepair {
		private final Map<String, HasUid> holders = new HashMap<>();
		private int maxNumber = 0;

		void keep(HasUid element, char kind) {
			String uid = element.getUid();
			if (uid == null) return;
			if (uid.charAt(0) != kind || !UID_PATTERN.matcher(uid).matches()) {
				element.setUid(null);
				return;
			}
			int number = Integer.parseInt(uid.substring(1));
			if (number >= MAX_UID_NUMBER) {
				element.setUid(null);
				return;
			}
			HasUid holder = holders.putIfAbsent(uid, element);
			if (holder != null && holder != element) {
				element.setUid(null);
				return;
			}
			maxNumber = Math.max(maxNumber, number);
		}
	}

	private void parseArcPath(Element arc, Arc tempArc) {
		NodeList nodelist = arc.getElementsByTagName("arcpath");
		if (nodelist.getLength() > 0) {
			tempArc.getArcPath().purgePathPoints();
			for (int i = 0; i < nodelist.getLength(); i++) {
				Node node = nodelist.item(i);
				if (node instanceof Element) {
					Element element = (Element) node;
					if ("arcpath".equals(element.getNodeName())) {
						String arcTempX = element.getAttribute("xCoord");
						String arcTempY = element.getAttribute("yCoord");

						// Wierd naming convention in pipe: this represents if
						// the arc point is a curve point or not
						String arcTempType = element.getAttribute("arcPointType");
						double arcPointX = Double.parseDouble(arcTempX);
						double arcPointY = Double.parseDouble(arcTempY);
						//arcPointX += Constants.ARC_CONTROL_POINT_CONSTANT + 1;
						//arcPointY += Constants.ARC_CONTROL_POINT_CONSTANT + 1;
						boolean arcPointType = Boolean.parseBoolean(arcTempType);
						tempArc.getArcPath().addPoint(arcPointX, arcPointY,	arcPointType);
					}
				}
			}
		}
	}

	private Constant parseConstant(Element constantElement) {
		String name = constantElement.getAttribute("name");
		String valueAttr = constantElement.getAttribute("value");
		if (valueAttr.contains(",")) {
			LinkedHashSet<Integer> setVals = new LinkedHashSet<>();
			for (String val : valueAttr.split(",")) {
				setVals.add(Integer.parseInt(val.trim()));
			}

			return new Constant(name, setVals);
		}

        int value = Integer.parseInt(valueAttr);
        return new Constant(name, value);
	}

    private Pair<String, Vector<Color>> parseColorInvariant(Element colorinvariant, TimedArcPetriNetNetwork network) throws FormatException {
        String inscription, colorTypeName;
        Vector<Color> colors = new Vector<>();
        Element colorTypeELe = (Element) colorinvariant.getElementsByTagName("colortype").item(0);
        inscription = colorinvariant.getElementsByTagName("inscription").item(0).getAttributes().getNamedItem("inscription").getNodeValue();
        colorTypeName = colorTypeELe.getAttributes().getNamedItem("name").getNodeValue();
        if (network.isNameUsedForColorType(colorTypeName)) {
            NodeList colorNodeList = colorTypeELe.getElementsByTagName("color");
            String colorName;
            ColorType ct = network.getColorTypeByName(colorTypeName);
            for (int i = 0; i < colorNodeList.getLength(); i++) {
                colorName = colorNodeList.item(i).getAttributes().getNamedItem("value").getNodeValue();
                colors.add(new Color(ct, 0, colorName));
            }
        } else {
            throw new FormatException("The color type used for an invariant does not exist");
        }

        Pair<String, Vector<Color>> pair = new Pair<String, Vector<Color>>(inscription, colors);
        return pair;
    }

    Node getFirstDirectChild(Node parent, String tagName){
        NodeList children = parent.getChildNodes();
        for(int i = 0; i < children.getLength(); i++){
            if(children.item(i).getNodeName().equals(tagName)){
                return children.item(i);
            }
        }
        return null;
    }

}
