package dk.aau.cs.verification.UPPAAL;

import dk.aau.cs.translations.TranslationNamingScheme;
import dk.aau.cs.util.TempFiles;

public class ExportedModel {

	private final String queryFile;
	private final String modelFile;
	private final TranslationNamingScheme namingScheme;

	ExportedModel(String modelFile, String queryFile,
			TranslationNamingScheme namingScheme) {
		this.modelFile = modelFile;
		this.queryFile = queryFile;
		this.namingScheme = namingScheme;
	}

	public String modelFile() {
		return modelFile;
	}

	public String queryFile() {
		return queryFile;
	}

	public TranslationNamingScheme namingScheme() {
		return namingScheme;
	}

	/** Deletes the model and query files, once the engine is done with them. */
	public void deleteFiles() {
		TempFiles.delete(modelFile, queryFile);
	}
}
