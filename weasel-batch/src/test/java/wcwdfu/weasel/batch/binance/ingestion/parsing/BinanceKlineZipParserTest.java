package wcwdfu.weasel.batch.binance.ingestion.parsing;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class BinanceKlineZipParserTest {

    @TempDir
    Path directory;

    @ParameterizedTest
    @ValueSource(longs = {0L, 123L, 3_000_000_000L})
    void parsesTradeCountsAsLong(long tradeCount) throws Exception {
        Path archive = directory.resolve("candles.zip");
        try (var zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            zip.putNextEntry(new ZipEntry("candles.csv"));
            zip.write(("1735689600000,10,20,5,15,100,1735775999999,1000,"
                + tradeCount + ",50,500\n").getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }

        var candles = new BinanceKlineZipParser().parse(archive);

        assertThat(candles).hasSize(1);
        assertThat(candles.getFirst().tradeCount()).isEqualTo(tradeCount);
    }
}
