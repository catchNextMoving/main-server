package wcwdfu.weasel.batch.binance.ingestion.parsing

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BinanceKlineZipParserTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun rejectsArchiveWithoutEntriesWithSourcePath() {
        val archive = directory.resolve("empty.zip")
        ZipOutputStream(Files.newOutputStream(archive)).use { it.finish() }

        Assertions.assertThatThrownBy { BinanceKlineZipParser().parse(archive) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessage("Binance ZIP file is empty: " + archive)
    }

    @ParameterizedTest
    @ValueSource(longs = [0L, 123L, 3000000000L])
    @kotlin.Throws(Exception::class)
    fun parsesTradeCountsAsLong(tradeCount: Long) {
        val archive = directory.resolve("candles.zip")
        ZipOutputStream(Files.newOutputStream(archive)).use { zip ->
            zip.putNextEntry(ZipEntry("candles.csv"))
            zip.write(
                (("1735689600000,10,20,5,15,100,1735775999999,1000,"
                        + tradeCount + ",50,500\n")).toByteArray(StandardCharsets.UTF_8)
            )
            zip.closeEntry()
        }
        val candles = BinanceKlineZipParser().parse(archive)

        Assertions.assertThat<ParsedKlineCandle?>(candles).hasSize(1)
        Assertions.assertThat(candles.first().tradeCount).isEqualTo(tradeCount)
    }
}
