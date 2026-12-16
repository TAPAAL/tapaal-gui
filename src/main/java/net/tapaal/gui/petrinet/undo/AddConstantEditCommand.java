package net.tapaal.gui.petrinet.undo;

import dk.aau.cs.model.tapn.Constant;
import dk.aau.cs.model.tapn.ConstantStore;

public class AddConstantEditCommand implements Command {
	private final Constant constant;
	private final ConstantStore store;

	public AddConstantEditCommand(Constant constant, ConstantStore store) {
		this.constant = constant;
		this.store = store;
	}

	@Override
	public void redo() {
		store.add(constant);
		store.constantEditUndoneOrRedone();
	}

	@Override
	public void undo() {
		store.remove(constant);
		store.constantEditUndoneOrRedone();
	}
}
