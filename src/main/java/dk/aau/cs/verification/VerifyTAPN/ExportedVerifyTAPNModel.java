package dk.aau.cs.verification.VerifyTAPN;

import java.io.File;

public class ExportedVerifyTAPNModel {
	private final String queryFile;
	private final String modelFile;

	ExportedVerifyTAPNModel(String modelFile, String queryFile) {
		this.modelFile = modelFile;
		this.queryFile = queryFile;
	}

	public String modelFile() {
		return modelFile;
	}

	public String queryFile() {
		return queryFile;
	}

	/** Deletes the model and query files, once the engine is done with them. */
	public void deleteFiles() {
		for (String path : new String[] { modelFile, queryFile }) {
			if (path != null) {
				new File(path).delete();
			}
		}
	}
}
