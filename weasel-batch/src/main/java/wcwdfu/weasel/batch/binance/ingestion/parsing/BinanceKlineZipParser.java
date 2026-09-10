package wcwdfu.weasel.batch.binance.ingestion.parsing;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.market.candle.domain.SourceTimeUnit;

@Component
public class BinanceKlineZipParser {

    private static final int MIN_KLINE_FIELD_COUNT = 11;

    public List<ParsedKlineCandle> parse(Path zipPath) {
        try (
            ZipInputStream zipInputStream = new ZipInputStream(Files.newInputStream(zipPath));
            InputStreamReader inputStreamReader = new InputStreamReader(zipInputStream, StandardCharsets.UTF_8);
            BufferedReader reader = new BufferedReader(inputStreamReader)
        ) {
            ZipEntry entry = zipInputStream.getNextEntry();
            if (entry == null) {
                throw new IllegalStateException("Binance ZIP file is empty: " + zipPath);
            }

            List<ParsedKlineCandle> candles = new ArrayList<>();
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank() || !Character.isDigit(line.charAt(0))) {
                    continue;
                }
                candles.add(parseLine(line));
            }
            return candles;
        } catch (IOException e) {
            throw new IllegalStateException("Failed to parse Binance ZIP file: " + zipPath, e);
        }
    }

    private ParsedKlineCandle parseLine(String line) {
        String[] fields = line.split(",", -1);
        if (fields.length < MIN_KLINE_FIELD_COUNT) {
            throw new IllegalArgumentException("Invalid Binance kline row: " + line);
        }

        long sourceOpenTime = Long.parseLong(fields[0]);
        long sourceCloseTime = Long.parseLong(fields[6]);
        SourceTimeUnit sourceTimeUnit = detectTimeUnit(sourceOpenTime);

        return new ParsedKlineCandle(
            toInstant(sourceOpenTime, sourceTimeUnit),
            toInstant(sourceCloseTime, sourceTimeUnit),
            sourceOpenTime,
            sourceCloseTime,
            sourceTimeUnit,
            new BigDecimal(fields[1]),
            new BigDecimal(fields[2]),
            new BigDecimal(fields[3]),
            new BigDecimal(fields[4]),
            new BigDecimal(fields[5]),
            new BigDecimal(fields[7]),
            Long.valueOf(fields[8]),
            new BigDecimal(fields[9]),
            new BigDecimal(fields[10])
        );
    }

    private SourceTimeUnit detectTimeUnit(long sourceTime) {
        if (sourceTime >= 10_000_000_000_000L) {
            return SourceTimeUnit.MICROSECONDS;
        }
        return SourceTimeUnit.MILLISECONDS;
    }

    private Instant toInstant(long sourceTime, SourceTimeUnit sourceTimeUnit) {
        if (sourceTimeUnit == SourceTimeUnit.MICROSECONDS) {
            long seconds = sourceTime / 1_000_000L;
            long nanos = (sourceTime % 1_000_000L) * 1_000L;
            return Instant.ofEpochSecond(seconds, nanos);
        }
        return Instant.ofEpochMilli(sourceTime);
    }
}
