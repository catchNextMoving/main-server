package wcwdfu.weasel.batch.binance.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class BinanceJobPropertiesTest {

    @Test
    void optionalSymbolFilterShouldTreatAllAsNoFilter() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("symbols", "ALL");

        assertThat(BinanceJobProperties.getOptionalSymbolFilter(environment)).isEmpty();
    }

    @Test
    void optionalSymbolFilterShouldRejectAllCombinedWithExplicitSymbols() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("symbols", "ALL,BTCUSDT");

        assertThatThrownBy(() -> BinanceJobProperties.getOptionalSymbolFilter(environment))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("symbols=ALL cannot be combined with explicit symbols.");
    }

    @Test
    void optionalMarketTypesShouldParseHyphenatedValues() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("market-types", "SPOT,usd-m-futures");

        assertThat(BinanceJobProperties.getOptionalMarketTypes(environment))
            .containsExactly(MarketType.SPOT, MarketType.USD_M_FUTURES);
    }

    @Test
    void optionalIntervalsShouldKeepTargetTokenAsSentinel() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("intervals", "target");

        assertThat(BinanceJobProperties.getOptionalIntervals(environment))
            .containsExactly(BinanceJobProperties.TARGET_INTERVALS_TOKEN);
    }

    @Test
    void optionalIntervalsShouldRejectTargetCombinedWithExplicitIntervals() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("intervals", "TARGET,1h");

        assertThatThrownBy(() -> BinanceJobProperties.getOptionalIntervals(environment))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("intervals=TARGET cannot be combined with explicit intervals.");
    }

    @Test
    void targetIntervalsShouldStayAlignedWithBatchDocumentation() {
        assertThat(BinanceJobProperties.TARGET_INTERVALS)
            .isEqualTo(List.of("5m", "1h", "1d"));
    }
}
