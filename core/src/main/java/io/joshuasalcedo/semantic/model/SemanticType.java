package io.joshuasalcedo.semantic.model;

import java.util.Arrays;
import java.util.Optional;

/** What a value means. A string can be an email address; that says nothing about how it is stored or if it is required. */
public enum SemanticType {
    EMAIL("email", "Email", true),
    PHONE("phone", "PhoneNumber", true),
    MONEY("money", "Money", false),
    CURRENCY("currency", "Currency", false),
    QUANTITY("quantity", "Quantity", false),
    MEASUREMENT_UNIT("measurement-unit", "UnitOfMeasure", false),
    PERCENTAGE("percentage", "Percentage", false),
    ADDRESS("address", "Address", true),
    URL("url", "Link", false),
    UUID("uuid", "UniqueId", false),
    DATE("date", "CalendarDate", false),
    RELATIVE_DATE("relative-date", null, false),
    TIMESTAMP("timestamp", "Timestamp", false),
    TIME("time", "Time", false),
    DURATION("duration", "DurationNano", false),
    IP_ADDRESS("ip-address", "IpAddress", true),
    MAC_ADDRESS("mac-address", "MacAddress", true),
    COORDINATES("coordinates", "Coordinates", true),
    BUSINESS_ID("business-id", null, false),
    TAX_ID("tax-id", "TaxId", true),
    GTIN("gtin", "Gtin", false),
    IBAN("iban", "Iban", true),
    BIC("bic", "Bic", false),
    CARD_NUMBER("card-number", "CardNumber", true),
    SOCIAL_HANDLE("social-handle", null, true),
    DOMAIN("domain", "DomainName", false),
    VERSION("version", "SemanticVersion", false),
    COLOR("color", "Color", false),
    COUNTRY("country", "Country", false),
    LANGUAGE("language", "Language", false),
    GENDER("gender", "Gender", true),
    PAYMENT_TERMS("payment-terms", "PaymentTerms", false),
    FILE_TYPE("file-type", "FileType", false),
    TIME_ZONE("time-zone", "TimeZone", false),
    SECRET("secret", null, true);

    private final String id;
    private final String valueObject;
    private final boolean sensitive;

    SemanticType(String id, String valueObject, boolean sensitive) {
        this.id = id;
        this.valueObject = valueObject;
        this.sensitive = sensitive;
    }

    public String id() {
        return id;
    }

    /** The type in the value-object library that models it, or null. */
    public String valueObject() {
        return valueObject;
    }

    /** Whether previews of it are masked unless the caller asks for values. */
    public boolean sensitive() {
        return sensitive;
    }

    public static Optional<SemanticType> of(String id) {
        return Arrays.stream(values()).filter(t -> t.id.equalsIgnoreCase(id)).findFirst();
    }
}
