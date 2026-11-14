package wcwdfu.weasel.batch.binance.ingestion.parsing

import wcwdfu.weasel.common.text.isJavaBlank

import org.springframework.stereotype.Component
import wcwdfu.weasel.market.candle.domain.SourceTimeUnit
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.math.BigDecimal
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.zip.ZipInputStream

@Component
class BinanceKlineZipParser {
    fun parse(zipPath: Path): MutableList<ParsedKlineCandle> {
        try {
            ZipInputStream(Files.newInputStream(zipPath)).use { zipInputStream ->
                InputStreamReader(zipInputStream, StandardCharsets.UTF_8).use { inputStreamReader ->
                    BufferedReader(inputStreamReader).use { reader ->
                        checkNotNull(zipInputStream.nextEntry) { "Binance ZIP file is empty: " + zipPath }

                        val candles: MutableList<ParsedKlineCandle> = ArrayList<ParsedKlineCandle>()
                        var line: String?
                        while ((reader.readLine().also { line = it }) != null) {
                            if (line!!.isJavaBlank() || !Character.isDigit(line.get(0))) continue
                            candles.add(parseLine(line))
                        }
                        return candles
                    }
                }
            }
        } catch (e: IOException) {
            throw IllegalStateException("Failed to parse Binance ZIP file: " + zipPath, e)
        }
    }

    private fun parseLine(line: String): ParsedKlineCandle {
        val fields: Array<String?> = line.split(",".toRegex()).toTypedArray()
        require(fields.size >= MIN_KLINE_FIELD_COUNT) { "Invalid Binance kline row: " + line }

        val sourceOpenTime: Long = fields[0]!!.toLong()
        val sourceCloseTime: Long = fields[6]!!.toLong()
        val sourceTimeUnit = detectTimeUnit(sourceOpenTime)

        return ParsedKlineCandle(
            toInstant(sourceOpenTime, sourceTimeUnit),
            toInstant(sourceCloseTime, sourceTimeUnit),
            sourceOpenTime,
            sourceCloseTime,
            sourceTimeUnit,
            BigDecimal(fields[1]),
            BigDecimal(fields[2]),
            BigDecimal(fields[3]),
            BigDecimal(fields[4]),
            BigDecimal(fields[5]),
            BigDecimal(fields[7]),
            fields[8]!!.toLong(),
            BigDecimal(fields[9]),
            BigDecimal(fields[10])
        )
    }

    private fun detectTimeUnit(sourceTime: Long): SourceTimeUnit {
        if (sourceTime >= 10000000000000L) return SourceTimeUnit.MICROSECONDS
        return SourceTimeUnit.MILLISECONDS
    }

    private fun toInstant(sourceTime: Long, sourceTimeUnit: SourceTimeUnit?): Instant? {
        if (sourceTimeUnit == SourceTimeUnit.MICROSECONDS) {
            val seconds = sourceTime / 1000000L
            val nanos = (sourceTime % 1000000L) * 1000L
            return Instant.ofEpochSecond(seconds, nanos)
        }
        return Instant.ofEpochMilli(sourceTime)
    }

    companion object { private const val MIN_KLINE_FIELD_COUNT = 11 }
}
