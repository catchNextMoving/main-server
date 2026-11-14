package wcwdfu.weasel.tradingjournal.infra

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mockito
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.jdbc.core.JdbcTemplate
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedFill
import java.math.BigDecimal

@ExtendWith(OutputCaptureExtension::class)
class TradingJournalRepositoryTest {
    @Test
    fun unregisteredSymbolsProduceOneWarningPerSymbolWithoutFillIdentifiers(output: CapturedOutput) {
        val repository = TradingJournalRepository(Mockito.mock<JdbcTemplate>(JdbcTemplate::class.java))

        val imported = repository.saveFills(
            42L, java.util.List.of<ImportedFill>(
                fill(101L, "MISSINGUSDT"), fill(102L, "MISSINGUSDT"), fill(103L, "BAD\nSYMBOL")
            )
        )

        Assertions.assertThat(imported).isZero()
        Assertions.assertThat(output.getOut())
            .containsOnlyOnce("connectionId=42, symbol=MISSINGUSDT, skippedRows=2")
            .containsOnlyOnce("connectionId=42, symbol=BAD_SYMBOL, skippedRows=1")
            .doesNotContain("BAD\nSYMBOL", "tradeId=101", "tradeId=102", "tradeId=103")
    }

    private fun fill(tradeId: Long, symbol: String?): ImportedFill {
        return ImportedFill(
            tradeId, tradeId + 100, symbol, "BUY", "BOTH", BigDecimal.ONE, BigDecimal.ONE,
            BigDecimal.ONE, BigDecimal.ZERO, "USDT", BigDecimal.ZERO, 1700000000000L, false
        )
    }
}
