package wcwdfu.weasel.user.account.domain

import wcwdfu.weasel.common.text.isJavaBlank

import com.google.i18n.phonenumbers.NumberParseException
import com.google.i18n.phonenumbers.PhoneNumberUtil
import com.google.i18n.phonenumbers.Phonenumber.PhoneNumber

class InternationalPhoneNumber private constructor(private val value: String?) {
    fun value(): String? { return value }

    override fun toString(): String { return value!! }

    companion object {
        private val PHONE_NUMBER_UTIL: PhoneNumberUtil = PhoneNumberUtil.getInstance()
        private const val KOREA_REGION = "KR"
        private const val UNKNOWN_REGION = "ZZ"

        fun parse(rawValue: String): InternationalPhoneNumber {
            require(!(rawValue == null || rawValue.isJavaBlank())) { "Phone number is required." }
            val input: String = rawValue.trim { Character.isWhitespace(it) }.replaceFirst("^00\\s*".toRegex(), "+")
            val digits: String = input.replace("[^0-9]".toRegex(), "")
            val defaultRegion: String = if (input.startsWith("+"))
                UNKNOWN_REGION
            else
                if (digits.matches("010[0-9]{8}".toRegex())) KOREA_REGION else UNKNOWN_REGION
            require(!(UNKNOWN_REGION == defaultRegion && !input.startsWith("+"))) { "International country code is required." }

            try {
                val parsed: PhoneNumber? = PHONE_NUMBER_UTIL.parse(input, defaultRegion)
                require(PHONE_NUMBER_UTIL.isValidNumber(parsed)) { "Phone number is not valid for its country." }
                return InternationalPhoneNumber(
                    PHONE_NUMBER_UTIL.format(parsed, PhoneNumberUtil.PhoneNumberFormat.E164)
                )
            } catch (exception: NumberParseException) {
                throw IllegalArgumentException("Phone number could not be parsed.", exception)
            }
        }
    }
}
