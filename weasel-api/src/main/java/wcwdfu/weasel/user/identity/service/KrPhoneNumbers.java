package wcwdfu.weasel.user.identity.service;

public final class KrPhoneNumbers {

    private KrPhoneNumbers() {
    }

    public static String normalizeE164(String phoneNumber) {
        String digits = phoneNumber.replaceAll("[^0-9]", "");
        if (digits.startsWith("82")) {
            return "+" + digits;
        }
        if (digits.startsWith("0")) {
            return "+82" + digits.substring(1);
        }
        throw new IllegalArgumentException("Unsupported KR phone number format: " + phoneNumber);
    }
}
