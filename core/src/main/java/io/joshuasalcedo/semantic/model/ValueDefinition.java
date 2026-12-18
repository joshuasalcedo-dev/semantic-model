package io.joshuasalcedo.semantic.model;

/** A kind of value found in text that has no record structure: what it is and how often, never the value. */
public record ValueDefinition(SemanticType type, long occurrences, Confidence confidence) {}
