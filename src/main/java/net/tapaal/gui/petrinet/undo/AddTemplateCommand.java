package net.tapaal.gui.petrinet.undo;

import dk.aau.cs.model.tapn.SharedTransition;
import dk.aau.cs.model.tapn.TimedTransition;
import dk.aau.cs.util.Tuple;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.editor.TemplateExplorer;

import java.util.ArrayList;
import java.util.List;

public class AddTemplateCommand implements Command {
	protected final Template template;
	protected final TemplateExplorer templateExplorer;
	private final int listIndex;
	/**
	 * The component's transitions that are shared when it is added (a copy's transitions share the shared transitions
	 * of the original): undo takes them out of their shared transitions, as deleting a component does, and redo puts
	 * them back. Before, an undone copy stayed in its shared transitions.
	 */
	private final List<Tuple<TimedTransition, SharedTransition>> sharedTransitions = new ArrayList<>();

	public AddTemplateCommand(TemplateExplorer templateExplorer, Template template, int listIndex) {
		this(templateExplorer, template, listIndex, true);
	}

	/** {@code keepSharing} false: for RemoveTemplateCommand, which unshares and shares the transitions itself. */
	protected AddTemplateCommand(TemplateExplorer templateExplorer, Template template, int listIndex, boolean keepSharing) {
		this.templateExplorer = templateExplorer;
		this.template = template;
		this.listIndex = listIndex;
		if (!keepSharing) return;
		for (TimedTransition transition : template.model().transitions()) {
			if (transition.isShared()) {
				sharedTransitions.add(new Tuple<>(transition, transition.sharedTransition()));
			}
		}
	}

	@Override
	public void redo() {
		for (Tuple<TimedTransition, SharedTransition> shared : sharedTransitions) {
			if (!shared.value1().isShared()) shared.value2().makeShared(shared.value1());
		}
		templateExplorer.addTemplate(listIndex, template);
	}

	@Override
	public void undo() {
		templateExplorer.removeTemplate(listIndex, template);
		for (Tuple<TimedTransition, SharedTransition> shared : sharedTransitions) {
			shared.value1().unshare();
		}
	}
}
