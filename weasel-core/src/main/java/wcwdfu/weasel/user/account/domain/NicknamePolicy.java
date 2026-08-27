package wcwdfu.weasel.user.account.domain;

public final class NicknamePolicy {

    public static final int MAX_LENGTH = 15;

    private NicknamePolicy() {
    }

    public static String normalizeAndValidate(String value) {
        String nickname = normalize(value);
        if (nickname.isEmpty()) {
            throw new InvalidNicknameException("blank", "Nickname must not be blank.");
        }
        if (codePointLength(nickname) > MAX_LENGTH) {
            throw new InvalidNicknameException("too_long", "Nickname must not exceed " + MAX_LENGTH + " characters.");
        }
        return nickname;
    }

    public static String fromEmail(String email) {
        int atIndex = email == null ? -1 : email.indexOf('@');
        if (atIndex < 1) {
            throw new InvalidNicknameException("invalid_email", "A valid email is required for nickname creation.");
        }
        return normalizeAndValidate(truncate(email.substring(0, atIndex), MAX_LENGTH));
    }

    public static String withSuffix(String baseNickname, long suffixNumber) {
        String suffix = "-" + suffixNumber;
        int baseLength = MAX_LENGTH - codePointLength(suffix);
        if (baseLength < 1) {
            throw new InvalidNicknameException("suffix_too_long", "Nickname suffix is too long.");
        }
        return normalizeAndValidate(truncate(baseNickname, baseLength) + suffix);
    }

    private static String normalize(String value) {
        if (value == null) return "";
        StringBuilder normalized = new StringBuilder(value.length());
        boolean pendingSpace = false;
        for (int offset = 0; offset < value.length();) {
            int codePoint = value.codePointAt(offset);
            offset += Character.charCount(codePoint);
            if (Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint)) {
                pendingSpace = normalized.length() > 0;
                continue;
            }
            if (pendingSpace) normalized.append(' ');
            normalized.appendCodePoint(codePoint);
            pendingSpace = false;
        }
        return normalized.toString();
    }

    private static String truncate(String value, int maxLength) {
        if (codePointLength(value) <= maxLength) return value;
        return value.substring(0, value.offsetByCodePoints(0, maxLength));
    }

    private static int codePointLength(String value) {
        return value.codePointCount(0, value.length());
    }
}
