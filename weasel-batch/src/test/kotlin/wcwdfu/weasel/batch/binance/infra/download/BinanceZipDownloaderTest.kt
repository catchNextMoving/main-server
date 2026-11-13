package wcwdfu.weasel.batch.binance.infra.download

import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException
import java.time.LocalDate
import java.util.HexFormat
import java.util.concurrent.atomic.AtomicInteger
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionRequest
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType
import wcwdfu.weasel.market.symbol.domain.MarketType

import com.sun.net.httpserver.HttpExchange

class BinanceZipDownloaderTest {
    @TempDir
    lateinit var storageDirectory: java.nio.file.Path

    private var server: HttpServer? = null
    private val zipRequestCount: AtomicInteger = AtomicInteger()

    @AfterEach
    fun stopServer() {
        if (server != null) server!!.stop(0)
    }

    @org.junit.jupiter.api.Test
    @kotlin.Throws(IOException::class)
    fun shouldVerifyChecksumAndSeparateSpotAndUsdMFuturesPaths() {
        val zipBody: ByteArray = "valid-binance-zip".toByteArray(java.nio.charset.StandardCharsets.UTF_8)
        val checksum = sha256(zipBody)
        startServer(zipBody, checksum)
        val downloader = BinanceZipDownloader(storageDirectory.toString())

        val spotFile = downloader.download(
            request(wcwdfu.weasel.market.symbol.domain.MarketType.SPOT),
            sourceUrl("BTCUSDT-5m-2025-01-01.zip")
        )
        val futuresFile = downloader.download(
            request(wcwdfu.weasel.market.symbol.domain.MarketType.USD_M_FUTURES),
            sourceUrl("BTCUSDT-5m-2025-01-01.zip")
        )

        org.assertj.core.api.Assertions.assertThat(spotFile.path).isEqualTo(
            storageDirectory.toAbsolutePath().resolve("spot/daily/BTCUSDT/5m/2025-01-01.zip")
        )
        org.assertj.core.api.Assertions.assertThat(futuresFile.path).isEqualTo(
            storageDirectory.toAbsolutePath().resolve("futures-um/daily/BTCUSDT/5m/2025-01-01.zip")
        )
        org.assertj.core.api.Assertions.assertThat(spotFile.checksum).isEqualTo(checksum)
        org.assertj.core.api.Assertions.assertThat(spotFile.checksumAlgorithm).isEqualTo("SHA-256")
        org.assertj.core.api.Assertions.assertThat(spotFile.fileSizeBytes).isEqualTo(zipBody.size.toLong())
        org.assertj.core.api.Assertions.assertThat(java.nio.file.Files.readAllBytes(spotFile.path)).isEqualTo(zipBody)
        org.assertj.core.api.Assertions.assertThat(zipRequestCount).hasValue(2)
    }

    @org.junit.jupiter.api.Test
    @kotlin.Throws(IOException::class)
    fun shouldReuseExistingFileOnlyWhenItStillMatchesOfficialChecksum() {
        val zipBody: ByteArray = "reusable-binance-zip".toByteArray(java.nio.charset.StandardCharsets.UTF_8)
        startServer(zipBody, sha256(zipBody))
        val downloader = BinanceZipDownloader(storageDirectory.toString())
        val sourceUrl = sourceUrl("BTCUSDT-5m-2025-01-01.zip")

        val first = downloader.download(request(wcwdfu.weasel.market.symbol.domain.MarketType.SPOT), sourceUrl)
        val second = downloader.download(request(wcwdfu.weasel.market.symbol.domain.MarketType.SPOT), sourceUrl)

        org.assertj.core.api.Assertions.assertThat<DownloadedBinanceFile?>(second).isEqualTo(first)
        org.assertj.core.api.Assertions.assertThat(zipRequestCount).hasValue(1)
    }

    @org.junit.jupiter.api.Test
    @kotlin.Throws(IOException::class)
    fun shouldDownloadUnicodeBinanceSymbolIntoContainedPath() {
        val zipBody: ByteArray = "unicode-symbol-binance-zip".toByteArray(java.nio.charset.StandardCharsets.UTF_8)
        startServer(zipBody, sha256(zipBody))
        val downloader = BinanceZipDownloader(storageDirectory.toString())
        val symbol = "币安人生USDT"

        val downloadedFile = downloader.download(
            request(wcwdfu.weasel.market.symbol.domain.MarketType.USD_M_FUTURES, symbol),
            sourceUrl(symbol + "-5m-2025-01-01.zip")
        )

        org.assertj.core.api.Assertions.assertThat(downloadedFile.path).isEqualTo(
            storageDirectory.toAbsolutePath().resolve("futures-um/daily/币安人生USDT/5m/2025-01-01.zip")
        )
        org.assertj.core.api.Assertions.assertThat(downloadedFile.path).startsWith(storageDirectory.toAbsolutePath())
        org.assertj.core.api.Assertions.assertThat(java.nio.file.Files.readAllBytes(downloadedFile.path))
            .isEqualTo(zipBody)
    }

    @org.junit.jupiter.api.Test
    @kotlin.Throws(IOException::class)
    fun shouldStillRejectPathTraversalSegments() {
        val zipBody: ByteArray = "unsafe-symbol-binance-zip".toByteArray(java.nio.charset.StandardCharsets.UTF_8)
        startServer(zipBody, sha256(zipBody))
        val downloader = BinanceZipDownloader(storageDirectory.toString())

        org.assertj.core.api.Assertions.assertThatThrownBy(ThrowingCallable {
            downloader.download(
                request(wcwdfu.weasel.market.symbol.domain.MarketType.SPOT, "../BTCUSDT"),
                sourceUrl("BTCUSDT-5m-2025-01-01.zip")
            )
        })
            .isInstanceOf(java.lang.IllegalArgumentException::class.java)
            .hasMessageContaining("Invalid Binance symbol path segment")
    }

    @org.junit.jupiter.api.Test
    @kotlin.Throws(IOException::class)
    fun shouldDeleteTemporaryFileAndRejectChecksumMismatch() {
        val zipBody: ByteArray = "corrupted-binance-zip".toByteArray(java.nio.charset.StandardCharsets.UTF_8)
        startServer(zipBody, "0".repeat(64))
        val downloader = BinanceZipDownloader(storageDirectory.toString())

        org.assertj.core.api.Assertions.assertThatThrownBy(ThrowingCallable {
            downloader.download(
                request(wcwdfu.weasel.market.symbol.domain.MarketType.SPOT),
                sourceUrl("BTCUSDT-5m-2025-01-01.zip")
            )
        })
            .isInstanceOf(java.lang.IllegalStateException::class.java)
            .hasMessageContaining("checksum mismatch")

        java.nio.file.Files.walk(storageDirectory).use { paths ->
            org.assertj.core.api.Assertions.assertThat<java.nio.file.Path?>(paths.filter { path: java.nio.file.Path? ->
                java.nio.file.Files.isRegularFile(
                    path
                )
            }).isEmpty()
        }
    }

    @org.junit.jupiter.api.Test
    @kotlin.Throws(IOException::class)
    fun shouldDeleteAnImportedZipInsideTheConfiguredStorageDirectory() {
        val zipBody: ByteArray = "delete-after-import".toByteArray(java.nio.charset.StandardCharsets.UTF_8)
        startServer(zipBody, sha256(zipBody))
        val downloader = BinanceZipDownloader(storageDirectory.toString())
        val downloadedFile = downloader.download(
            request(wcwdfu.weasel.market.symbol.domain.MarketType.SPOT),
            sourceUrl("BTCUSDT-5m-2025-01-01.zip")
        )

        downloader.delete(downloadedFile)

        org.assertj.core.api.Assertions.assertThat(downloadedFile.path).doesNotExist()
    }

    @org.junit.jupiter.api.Test
    @kotlin.Throws(IOException::class)
    fun shouldNotDeleteAPathOutsideTheConfiguredStorageDirectory() {
        val downloader = BinanceZipDownloader(storageDirectory.toString())
        val outsidePath = storageDirectory.resolveSibling("outside.zip")
        java.nio.file.Files.writeString(outsidePath, "keep")
        val downloadedFile = DownloadedBinanceFile(
            outsidePath,
            java.nio.file.Files.size(outsidePath),
            "abc123",
            "SHA-256"
        )

        downloader.delete(downloadedFile)

        org.assertj.core.api.Assertions.assertThat(outsidePath).exists()
    }

    private fun request(
        marketType: wcwdfu.weasel.market.symbol.domain.MarketType?,
        symbol: kotlin.String? = "BTCUSDT"
    ): BinanceKlineIngestionRequest {
        return BinanceKlineIngestionRequest(
            marketType,
            symbol,
            "5m",
            wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType.DAILY,
            LocalDate.parse("2025-01-01")
        )
    }

    @kotlin.Throws(IOException::class)
    private fun startServer(zipBody: ByteArray, checksum: kotlin.String?) {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server!!.createContext("/", { exchange -> respond(exchange, zipBody, checksum) })
        server!!.start()
    }

    @kotlin.Throws(IOException::class)
    private fun respond(exchange: HttpExchange, zipBody: ByteArray, checksum: kotlin.String?) {
        val path: kotlin.String = exchange.getRequestURI().getPath()
        val response: ByteArray
        if (path.endsWith(".CHECKSUM")) {
            val fileName: kotlin.String? = java.nio.file.Path.of(path.substring(0, path.length - ".CHECKSUM".length))
                .getFileName()
                .toString()
            response = (checksum + "  " + fileName).toByteArray(java.nio.charset.StandardCharsets.UTF_8)
        } else {
            zipRequestCount.incrementAndGet()
            response = zipBody
        }
        exchange.sendResponseHeaders(200, response.size.toLong())
        exchange.getResponseBody().use { body ->
            body.write(response)
        }
    }

    private fun sourceUrl(fileName: kotlin.String?): kotlin.String {
        return "http://127.0.0.1:" + server!!.getAddress().getPort() + "/" + fileName
    }

    private fun sha256(value: ByteArray?): kotlin.String? {
        try { return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value)) } catch (e: NoSuchAlgorithmException) {
            throw java.lang.IllegalStateException(e)
        }
    }
}
