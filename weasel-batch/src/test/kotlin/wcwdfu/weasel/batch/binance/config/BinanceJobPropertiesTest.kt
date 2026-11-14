package wcwdfu.weasel.batch.binance.config

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import wcwdfu.weasel.market.symbol.domain.MarketType

class BinanceJobPropertiesTest {
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = ["\u00A0", "\u2003"])
    fun unicodePaddingIsPreservedForStringsAndRejectedForTypedValues(padding: String) {
        val environment = MockEnvironment()
            .withProperty("text", "${padding}SPOT${padding}")
            .withProperty("number", "${padding}8${padding}")
            .withProperty("flag", "${padding}true${padding}")

        Assertions.assertThat(BinanceJobProperties.getRequired(environment, "text")).isEqualTo("${padding}SPOT${padding}")
        Assertions.assertThat(BinanceJobProperties.get(environment, "text", "fallback")).isEqualTo("${padding}SPOT${padding}")
        Assertions.assertThatThrownBy { BinanceJobProperties.getInt(environment, "number", 4) }.isInstanceOf(NumberFormatException::class.java)
        Assertions.assertThatThrownBy { BinanceJobProperties.getInteger(environment, "number") }.isInstanceOf(NumberFormatException::class.java)
        Assertions.assertThat(BinanceJobProperties.getBoolean(environment, "flag", true)).isFalse()
        Assertions.assertThatThrownBy { BinanceJobProperties.getEnum(environment, "text", MarketType::class.java) }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun nonBreakingSpaceAloneIsAValueAndDoesNotSelectFallback() {
        val environment = MockEnvironment().withProperty("symbols", "\u00A0").withProperty("symbol", "BTCUSDT")

        Assertions.assertThat(BinanceJobProperties.getRequired(environment, "symbols")).isEqualTo("\u00A0")
        Assertions.assertThat(BinanceJobProperties.get(environment, "symbols", "fallback")).isEqualTo("\u00A0")
        Assertions.assertThat(BinanceJobProperties.getOptionalSymbolFilter(environment)).containsExactly("\u00A0")
        Assertions.assertThat(BinanceJobProperties.getCsv(environment, "symbols", "symbol")).containsExactly("\u00A0")
        Assertions.assertThat(BinanceJobProperties.getBoolean(environment, "symbols", true)).isFalse()
        Assertions.assertThatThrownBy { BinanceJobProperties.getInt(environment, "symbols", 4) }.isInstanceOf(NumberFormatException::class.java)
        Assertions.assertThatThrownBy { BinanceJobProperties.getInteger(environment, "symbols") }.isInstanceOf(NumberFormatException::class.java)
    }

    @Test
    fun csvTrimsAsciiPaddingButPreservesUnicodePaddingAndNonBreakingTokens() {
        val environment = MockEnvironment()
            .withProperty("symbols", " \tbtcusdt ,\u00A0ethusdt\u00A0,\u00A0,\u2003,\u2003solusdt\u2003,")

        Assertions.assertThat(BinanceJobProperties.getOptionalSymbolFilter(environment))
            .containsExactly("BTCUSDT", "\u00A0ETHUSDT\u00A0", "\u00A0", "\u2003SOLUSDT\u2003")
    }

    @Test
    fun asciiPaddingAndJavaBlankFallbackRetainTheirOriginalBehavior() {
        val environment = MockEnvironment()
            .withProperty("number", "\u001F 8\t")
            .withProperty("flag", " true\t")
            .withProperty("text", " SPOT\t")
            .withProperty("symbols", "\u2003")
            .withProperty("symbol", " BTCUSDT ")

        Assertions.assertThat(BinanceJobProperties.getInt(environment, "number", 4)).isEqualTo(8)
        Assertions.assertThat(BinanceJobProperties.getInteger(environment, "number")).isEqualTo(8)
        Assertions.assertThat(BinanceJobProperties.getBoolean(environment, "flag", false)).isTrue()
        Assertions.assertThat(BinanceJobProperties.getEnum(environment, "text", MarketType::class.java)).isEqualTo(MarketType.SPOT)
        Assertions.assertThat(BinanceJobProperties.getOptionalSymbolFilter(environment)).containsExactly("BTCUSDT")
        Assertions.assertThat(BinanceJobProperties.get(environment, "symbols", "fallback")).isEqualTo("fallback")
    }

    @Test
    fun optionalSymbolFilterShouldTreatAllAsNoFilter() {
        val environment = MockEnvironment()
            .withProperty("symbols", "ALL")

        Assertions.assertThat<String?>(BinanceJobProperties.getOptionalSymbolFilter(environment)).isEmpty()
    }

    @Test
    fun optionalSymbolFilterShouldRejectAllCombinedWithExplicitSymbols() {
        val environment = MockEnvironment()
            .withProperty("symbols", "ALL,BTCUSDT")

        Assertions.assertThatThrownBy(ThrowingCallable { BinanceJobProperties.getOptionalSymbolFilter(environment) })
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("symbols=ALL cannot be combined with explicit symbols.")
    }

    @Test
    fun optionalMarketTypesShouldParseHyphenatedValues() {
        val environment = MockEnvironment()
            .withProperty("market-types", "SPOT,usd-m-futures")

        Assertions.assertThat<MarketType?>(BinanceJobProperties.getOptionalMarketTypes(environment))
            .containsExactly(MarketType.SPOT, MarketType.USD_M_FUTURES)
    }

    @Test
    fun optionalIntervalsShouldKeepTargetTokenAsSentinel() {
        val environment = MockEnvironment()
            .withProperty("intervals", "target")

        Assertions.assertThat<String?>(BinanceJobProperties.getOptionalIntervals(environment))
            .containsExactly(BinanceJobProperties.TARGET_INTERVALS_TOKEN)
    }

    @Test
    fun optionalIntervalsShouldRejectTargetCombinedWithExplicitIntervals() {
        val environment = MockEnvironment()
            .withProperty("intervals", "TARGET,1h")

        Assertions.assertThatThrownBy(ThrowingCallable { BinanceJobProperties.getOptionalIntervals(environment) })
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("intervals=TARGET cannot be combined with explicit intervals.")
    }

    @Test
    fun targetIntervalsShouldStayAlignedWithBatchDocumentation() {
        Assertions.assertThat<String?>(BinanceJobProperties.TARGET_INTERVALS)
            .isEqualTo(mutableListOf<String>("5m", "1h", "1d"))
    }
}
