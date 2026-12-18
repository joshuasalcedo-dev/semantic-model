package io.joshuasalcedo.semantic.generation;

import io.joshuasalcedo.semantic.model.Diagnostic;
import java.util.List;

/**
 * Generated source, with what was assumed to write it kept outside it.
 *
 * @param dialect the version or dialect it is written for, or null
 */
public record Artifact(String kind, String dialect, String content, List<String> assumptions, List<Diagnostic> problems) {}
