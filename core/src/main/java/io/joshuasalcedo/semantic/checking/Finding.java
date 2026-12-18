package io.joshuasalcedo.semantic.checking;

import io.joshuasalcedo.semantic.model.Diagnostic.Severity;
import java.util.List;

/**
 * One thing in the data that needs a look. Never quotes a value.
 *
 * @param code       what kind of thing, for programs
 * @param collection empty when the input has only one
 * @param path       the field, or null when it is about whole records
 * @param count      how many records or values it is about
 * @param places     where the first ones are, when that is known
 */
public record Finding(Severity severity, String code, String collection, String path, String message, long count,
                      List<String> places) {}
