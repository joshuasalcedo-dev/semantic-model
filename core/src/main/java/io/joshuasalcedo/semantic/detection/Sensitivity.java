package io.joshuasalcedo.semantic.detection;

import io.joshuasalcedo.semantic.model.SemanticType;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Whether a field probably holds something private, by its name or by what its values are. The name lists come from
 * an earlier discovery tool. A field with an ordinary name and free text in it can still be private: this narrows the
 * risk, it does not remove it.
 */
public final class Sensitivity {

    private static final Pattern SECRET = words("pass(?:word|wd|phrase|hash)?|pwd|secret|token|api_?key|private_?key|"
            + "client_secret|credentials?|salt|otp|mfa|totp|signature|cookie|session(?:_id)?|authorization|bearer|"
            + "access_?key|cvv|cvc");
    private static final Pattern PERSONAL = words("e_?mail|phone|mobile|msisdn|telephone|address|street|city|zip|postal|"
            + "postcode|dob|birth_?(?:day|date)?|ssn|passport|national_?id|tax_?id|license|first_?name|last_?name|"
            + "full_?name|surname|given_?name|family_?name|username|user_?name|customer_?name|contact(?:_name)?|"
            + "ip(?:_address)?|latitude|longitude|geo|device_id|gender");
    private static final Pattern FINANCIAL = words("card(?:_number)?|pan|iban|account_?(?:number|no)|routing|salary|wage");
    private static final Pattern MESSAGE = words("messages?|msg|chat|conversation|body|content|notes?|comments?|reply|transcript");
    /** Alone "name" is a person as often as a product. */
    private static final Pattern NAME = Pattern.compile("(?:^|_)name$");

    private Sensitivity() {}

    private static Pattern words(String alternatives) {
        return Pattern.compile("(?:^|_)(?:" + alternatives + ")(?:$|_)");
    }

    /** {@code secret}, {@code financial}, {@code personal}, {@code message}, or empty. */
    public static Optional<String> of(String path, SemanticType type) {
        String leaf = path.substring(path.lastIndexOf('.') + 1).replace("[]", "");
        String name = leaf.replaceAll("([a-z0-9])([A-Z])", "$1_$2").replaceAll("[^\\p{L}\\p{N}]+", "_")
                .toLowerCase(Locale.ROOT);
        if (type == SemanticType.SECRET || SECRET.matcher(name).find()) {
            return Optional.of("secret");
        }
        if (type == SemanticType.CARD_NUMBER || type == SemanticType.IBAN || FINANCIAL.matcher(name).find()) {
            return Optional.of("financial");
        }
        if (type != null && type.sensitive() || PERSONAL.matcher(name).find() || NAME.matcher(name).find()) {
            return Optional.of("personal");
        }
        return MESSAGE.matcher(name).find() ? Optional.of("message") : Optional.empty();
    }
}
