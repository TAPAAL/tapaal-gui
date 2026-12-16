package dk.aau.cs.TCTL.visitors;

import dk.aau.cs.TCTL.TCTLTransitionNode;

/**
 * Renames a local transition of one component in a query: it changes the nodes naming that component's transition, and nodes
 * naming the transition without a component, but not a transition of the same name in another component.
 */
public class RenameTransitionTCTLVisitor extends VisitorBase{

	private final String templateName;
	private final String oldTransitionName;
	private final String newTransitionName;

	public RenameTransitionTCTLVisitor(String templateName, String oldName, String newName) {
		this.templateName = templateName;
		oldTransitionName = oldName;
		newTransitionName = newName;
	}

	public void visit(TCTLTransitionNode transitionNode,
			Object context) {
		boolean inTemplate = transitionNode.getTemplate().isEmpty() || transitionNode.getTemplate().equals(templateName);
		if (inTemplate && transitionNode.getTransition().equals(oldTransitionName)) {
			transitionNode.setTransition(newTransitionName);
		}
	}
}
