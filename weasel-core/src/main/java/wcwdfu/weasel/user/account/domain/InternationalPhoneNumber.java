package wcwdfu.weasel.user.account.domain;

import com.google.i18n.phonenumbers.NumberParseException;
import com.google.i18n.phonenumbers.PhoneNumberUtil;
import com.google.i18n.phonenumbers.Phonenumber.PhoneNumber;

public final class InternationalPhoneNumber {

    private static final PhoneNumberUtil PHONE_NUMBER_UTIL = PhoneNumberUtil.getInstance();
    private static final String KOREA_REGION = "KR";
    private static final String UNKNOWN_REGION = "ZZ";

    private final String value;

    private InternationalPhoneNumber(String value) {
        this.value = value;
    }

    public static InternationalPhoneNumber parse(String rawValue) {
        if (rawValue == null || rawValue.isBlank()) {
            throw new IllegalArgumentException("Phone number is required.");
        }
        String input = rawValue.strip().replaceFirst("^00\\s*", "+");
        String digits = input.replaceAll("[^0-9]", "");
        String defaultRegion = input.startsWith("+")
            ? UNKNOWN_REGION
            : digits.matches("010[0-9]{8}") ? KOREA_REGION : UNKNOWN_REGION;
        if (UNKNOWN_REGION.equals(defaultRegion) && !input.startsWith("+")) {
            throw new IllegalArgumentException("International country code is required.");
        }

        try {
            PhoneNumber parsed = PHONE_NUMBER_UTIL.parse(input, defaultRegion);
            if (!PHONE_NUMBER_UTIL.isValidNumber(parsed)) {
                throw new IllegalArgumentException("Phone number is not valid for its country.");
            }
            return new InternationalPhoneNumber(
                PHONE_NUMBER_UTIL.format(parsed, PhoneNumberUtil.PhoneNumberFormat.E164)
            );
        } catch (NumberParseException exception) {
            throw new IllegalArgumentException("Phone number could not be parsed.", exception);
        }
    }

    public String value() {
        return value;
    }

    @Override
    public String toString() {
        return value;
    }
}
