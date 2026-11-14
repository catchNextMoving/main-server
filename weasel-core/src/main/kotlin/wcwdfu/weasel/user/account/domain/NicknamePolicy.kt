package wcwdfu.weasel.user.account.domain

object NicknamePolicy {
    const val MAX_LENGTH: Int = 15

    fun normalizeAndValidate(value: String?): String {
        val nickname = normalize(value)
        if (nickname.isEmpty()) throw InvalidNicknameException("blank", "Nickname must not be blank.")
        if (codePointLength(nickname) > MAX_LENGTH) {
            throw InvalidNicknameException("too_long", "Nickname must not exceed " + MAX_LENGTH + " characters.")
        }
        return nickname
    }

    fun fromEmail(email: String?): String {
        val atIndex = if (email == null) -1 else email.indexOf('@')
        if (atIndex < 1) {
            throw InvalidNicknameException("invalid_email", "A valid email is required for nickname creation.")
        }
        return normalizeAndValidate(truncate(email!!.substring(0, atIndex), MAX_LENGTH))
    }

    fun withSuffix(baseNickname: String, suffixNumber: Long): String {
        val suffix = "-" + suffixNumber
        val baseLength = MAX_LENGTH - codePointLength(suffix)
        if (baseLength < 1) throw InvalidNicknameException("suffix_too_long", "Nickname suffix is too long.")
        return normalizeAndValidate(truncate(baseNickname, baseLength) + suffix)
    }

    private fun normalize(value: String?): String {
        if (value == null) return ""
        val normalized = StringBuilder(value.length)
        var pendingSpace = false
        var offset = 0
        while (offset < value.length) {
            val codePoint: Int = value.codePointAt(offset)
            offset += Character.charCount(codePoint)
            if (Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint)) {
                pendingSpace = normalized.length > 0
                continue
            }
            if (pendingSpace) normalized.append(' ')
            normalized.appendCodePoint(codePoint)
            pendingSpace = false
        }
        return normalized.toString()
    }

    private fun truncate(value: String, maxLength: Int): String {
        if (codePointLength(value) <= maxLength) return value
        return value.substring(0, value.offsetByCodePoints(0, maxLength))
    }

    private fun codePointLength(value: String): Int { return value.codePointCount(0, value.length) }
}
