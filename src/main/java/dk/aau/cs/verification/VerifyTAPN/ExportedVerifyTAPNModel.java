package dk.aau.cs.verification.VerifyTAPN;

import dk.aau.cs.util.TempFiles;

public class ExportedVerifyTAPNModel implements AutoCloseable {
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
	@Override
	public void close() {
		TempFiles.delete(modelFile, queryFile);
	}
}
