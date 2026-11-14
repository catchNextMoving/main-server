package wcwdfu.weasel.user.identity.service

object KrPhoneNumbers {
    fun normalizeE164(phoneNumber: String): String {
        val digits: String = phoneNumber.replace("[^0-9]".toRegex(), "")
        if (digits.startsWith("82")) return "+" + digits
        if (digits.startsWith("0")) return "+82" + digits.substring(1)
        throw IllegalArgumentException("Unsupported KR phone number format: " + phoneNumber)
    }
}
