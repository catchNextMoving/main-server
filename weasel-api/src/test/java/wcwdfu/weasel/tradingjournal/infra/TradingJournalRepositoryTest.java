package wcwdfu.weasel.tradingjournal.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedFill;

@ExtendWith(OutputCaptureExtension.class)
class TradingJournalRepositoryTest {

    @Test
    void unregisteredSymbolsProduceOneWarningPerSymbolWithoutFillIdentifiers(CapturedOutput output) {
        TradingJournalRepository repository = new TradingJournalRepository(mock(JdbcTemplate.class));

        int imported = repository.saveFills(42L, List.of(
            fill(101L, "MISSINGUSDT"), fill(102L, "MISSINGUSDT"), fill(103L, "BAD\nSYMBOL")
        ));

        assertThat(imported).isZero();
        assertThat(output.getOut())
            .containsOnlyOnce("connectionId=42, symbol=MISSINGUSDT, skippedRows=2")
            .containsOnlyOnce("connectionId=42, symbol=BAD_SYMBOL, skippedRows=1")
            .doesNotContain("BAD\nSYMBOL", "tradeId=101", "tradeId=102", "tradeId=103");
    }

    private ImportedFill fill(long tradeId, String symbol) {
        return new ImportedFill(
            tradeId, tradeId + 100, symbol, "BUY", "BOTH", BigDecimal.ONE, BigDecimal.ONE,
            BigDecimal.ONE, BigDecimal.ZERO, "USDT", BigDecimal.ZERO, 1_700_000_000_000L, false
        );
    }
}
