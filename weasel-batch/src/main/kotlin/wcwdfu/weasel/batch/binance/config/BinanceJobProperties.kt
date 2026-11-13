package wcwdfu.weasel.batch.binance.config

import org.springframework.core.env.Environment
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.util.Locale

object BinanceJobProperties {
    const val ALL_SYMBOLS = "ALL"
    const val TARGET_INTERVALS_TOKEN = "TARGET"
    val TARGET_INTERVALS = mutableListOf("5m", "1h", "1d")

    fun getRequired(environment: Environment, key: String): String {
        val value = get(environment, key)
        require(!(value == null || isJavaBlank(value))) { "Missing required property: $key" }
        return value.trim { it <= ' ' }
    }

    fun get(environment: Environment, key: String): String? =
        environment.getProperty(key) ?: environment.getProperty("binance.ingestion.$key")

    fun get(environment: Environment, key: String, defaultValue: String): String {
        val value = get(environment, key)
        return if (value == null || isJavaBlank(value)) defaultValue else value.trim { it <= ' ' }
    }

    fun getInt(environment: Environment, key: String, defaultValue: Int): Int {
        val value = get(environment, key)
        return if (value == null || isJavaBlank(value)) defaultValue else value.trim { it <= ' ' }.toInt()
    }

    fun getInteger(environment: Environment, key: String): Int? {
        val value = get(environment, key)
        return if (value == null || isJavaBlank(value)) null else value.trim { it <= ' ' }.toInt()
    }

    fun getBoolean(environment: Environment, key: String, defaultValue: Boolean): Boolean {
        val value = get(environment, key)
        return if (value == null || isJavaBlank(value)) defaultValue else value.trim { it <= ' ' }.toBoolean()
    }

    fun <T : Enum<T>> getEnum(environment: Environment, key: String, enumType: Class<T>): T =
        java.lang.Enum.valueOf(enumType, getRequired(environment, key).uppercase(Locale.ROOT).replace('-', '_'))

    fun <T : Enum<T>> getEnumCsv(environment: Environment, pluralKey: String, singularKey: String, enumType: Class<T>): MutableList<T> =
        getCsv(environment, pluralKey, singularKey, true).map { java.lang.Enum.valueOf(enumType, it.replace('-', '_')) }.toMutableList()

    fun getCsv(environment: Environment, pluralKey: String, singularKey: String): MutableList<String> =
        getCsv(environment, pluralKey, singularKey, false)

    fun getCsv(environment: Environment, pluralKey: String, singularKey: String, uppercase: Boolean): MutableList<String> =
        getCsv(environment, pluralKey, singularKey, uppercase, null)

    fun getOptionalCsv(environment: Environment, pluralKey: String, singularKey: String, uppercase: Boolean): MutableList<String> {
        var value = get(environment, pluralKey)
        if (value == null || isJavaBlank(value)) value = get(environment, singularKey)
        return if (value == null || isJavaBlank(value)) mutableListOf() else splitCsv(value, uppercase)
    }

    fun getOptionalMarketTypes(environment: Environment): MutableList<MarketType> =
        getOptionalCsv(environment, "market-types", "market-type", true).map { MarketType.valueOf(it.replace('-', '_')) }.toMutableList()

    fun getOptionalSymbolFilter(environment: Environment): MutableList<String> {
        val symbols = getOptionalCsv(environment, "symbols", "symbol", true)
        if (symbols.size == 1 && symbols[0] == ALL_SYMBOLS) return mutableListOf()
        validateExclusiveToken(symbols, ALL_SYMBOLS, "symbols=ALL cannot be combined with explicit symbols.")
        return symbols
    }

    fun getOptionalIntervals(environment: Environment): MutableList<String> {
        val intervals = getOptionalCsv(environment, "intervals", "interval", false)
        if (intervals.size == 1 && TARGET_INTERVALS_TOKEN.equals(intervals[0], ignoreCase = true)) return mutableListOf(TARGET_INTERVALS_TOKEN)
        validateExclusiveToken(intervals, TARGET_INTERVALS_TOKEN, "intervals=TARGET cannot be combined with explicit intervals.")
        return intervals
    }

    fun validateExclusiveToken(values: List<String>, token: String, message: String) {
        require(!(values.any { token.equals(it, ignoreCase = true) } && values.size > 1)) { message }
    }

    fun getCsv(environment: Environment, pluralKey: String, singularKey: String, uppercase: Boolean, defaultValue: List<String>?): MutableList<String> {
        var value = get(environment, pluralKey)
        if (value == null || isJavaBlank(value)) value = get(environment, singularKey)
        if (value == null || isJavaBlank(value)) return defaultValue?.toMutableList() ?: throw IllegalArgumentException("Missing required property: $pluralKey")
        return splitCsv(value, uppercase)
    }

    private fun isJavaBlank(value: String): Boolean = value.codePoints().allMatch(Character::isWhitespace)

    private fun splitCsv(value: String, uppercase: Boolean): MutableList<String> =
        value.split(',').map { it.trim { character -> character <= ' ' } }.filterNot(::isJavaBlank)
            .map { if (uppercase) it.uppercase(Locale.ROOT) else it }.toMutableList()
}
