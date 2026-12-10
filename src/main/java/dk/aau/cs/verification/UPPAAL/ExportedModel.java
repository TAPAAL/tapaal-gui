package dk.aau.cs.verification.UPPAAL;

import java.io.File;

import dk.aau.cs.translations.TranslationNamingScheme;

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
		for (String path : new String[] { modelFile, queryFile }) {
			if (path != null) {
				new File(path).delete();
			}
		}
	}
}
