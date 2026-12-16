package dk.aau.cs.TCTL.visitors;

import dk.aau.cs.TCTL.TCTLPlaceNode;

/**
 * Renames a local place of one component in a query: it changes the nodes naming that component's place, and nodes
 * naming the place without a component, but not a place of the same name in another component.
 */
public class RenamePlaceTCTLVisitor extends VisitorBase{

	private final String templateName;
	private final String oldPlaceName;
	private final String newPlaceName;

	public RenamePlaceTCTLVisitor(String templateName, String oldName, String newName) {
		this.templateName = templateName;
		oldPlaceName = oldName;
		newPlaceName = newName;
	}

	public void visit(TCTLPlaceNode placeNode,
			Object context) {
		boolean inTemplate = placeNode.getTemplate().isEmpty() || placeNode.getTemplate().equals(templateName);
		if (inTemplate && placeNode.getPlace().equals(oldPlaceName)) {
			placeNode.setPlace(newPlaceName);
		}
	}
}
