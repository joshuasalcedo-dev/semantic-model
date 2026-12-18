package io.joshuasalcedo.semantic.model;

import java.util.List;

/** A suggestion drawn from a sample. It constrains nothing until a caller accepts it. */
public record Inference(String kind, String entity, List<String> properties, List<String> values, String claim,
                        Confidence confidence, List<Evidence> evidence, List<String> limitations) {}
