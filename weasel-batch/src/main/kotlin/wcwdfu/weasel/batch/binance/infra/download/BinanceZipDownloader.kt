package wcwdfu.weasel.batch.binance.infra.download

import java.util.HexFormat
import java.util.UUID

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionRequest
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.DigestInputStream
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException
import java.time.Duration
import java.time.YearMonth
import java.util.*
import java.util.regex.Matcher
import java.util.regex.Pattern

@Component
class BinanceZipDownloader(@Value("\${binance.ingestion.storage-dir}") storageDirectory: String?) {
    private val storageDirectory: Path
    private val httpClient: HttpClient

    init {
        this.storageDirectory = Path.of(storageDirectory).toAbsolutePath().normalize()
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build()
    }

    fun download(request: BinanceKlineIngestionRequest, sourceUrl: String?): DownloadedBinanceFile {
        val targetPath = resolveTargetPath(request)
        var temporaryPath: Path? = null
        try {
            val expectedChecksum = fetchChecksum(sourceUrl)
            Files.createDirectories(targetPath.getParent())

            if (Files.isRegularFile(targetPath)
                && expectedChecksum.value!!.equals(calculateChecksum(targetPath), ignoreCase = true)
            ) { return downloadedFile(targetPath, expectedChecksum.value) }

            temporaryPath = targetPath.resolveSibling(
                "." + targetPath.getFileName() + "." + UUID.randomUUID() + ".part"
            )
            val actualChecksum = downloadToTemporaryFile(sourceUrl, temporaryPath)
            check(expectedChecksum.value!!.equals(actualChecksum, ignoreCase = true)) {
                ("Binance data checksum mismatch. expected=" + expectedChecksum.value
                        + ", actual=" + actualChecksum + ", url=" + sourceUrl)
            }

            moveAtomically(temporaryPath, targetPath)
            temporaryPath = null
            return downloadedFile(targetPath, expectedChecksum.value)
        } catch (e: IOException) {
            throw IllegalStateException("Failed to save Binance data file.", e)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IllegalStateException("Interrupted while downloading Binance data file.", e)
        } finally {
            deleteTemporaryFile(temporaryPath)
        }
    }

    fun delete(downloadedFile: DownloadedBinanceFile) {
        val path = downloadedFile.path!!.toAbsolutePath().normalize()
        if (!path.startsWith(storageDirectory) || !path.getFileName().toString().endsWith(".zip")) {
            log.warn("Skipped Binance ZIP deletion outside the configured storage scope. path={}", path)
            return
        }
        try { if (Files.deleteIfExists(path)) log.debug("Deleted imported Binance ZIP. path={}", path) } catch (exception: IOException) {
            log.warn("Failed to delete imported Binance ZIP. path={}, error={}", path, exception.message)
        }
    }

    @kotlin.Throws(IOException::class, InterruptedException::class)
    private fun fetchChecksum(sourceUrl: String?): BinanceChecksum {
        val checksumUrl = sourceUrl + ".CHECKSUM"
        val request = HttpRequest.newBuilder(URI.create(checksumUrl))
            .timeout(Duration.ofSeconds(30))
            .GET()
            .build()
        val response = httpClient.send<String?>(request, HttpResponse.BodyHandlers.ofString())
        requireSuccessfulResponse(response.statusCode(), checksumUrl)

        val matcher: Matcher = CHECKSUM_PATTERN.matcher(response.body().trim { it <= ' ' })
        check(matcher.matches()) { "Invalid Binance checksum file. url=" + checksumUrl }

        val sourceFileName = sourceFileName(sourceUrl)
        check(sourceFileName == matcher.group(2)) {
            ("Binance checksum filename mismatch. expected=" + sourceFileName
                    + ", actual=" + matcher.group(2) + ", url=" + checksumUrl)
        }
        return BinanceChecksum(matcher.group(1).lowercase())
    }

    @kotlin.Throws(IOException::class, InterruptedException::class)
    private fun downloadToTemporaryFile(sourceUrl: String?, temporaryPath: Path): String? {
        val request = HttpRequest.newBuilder(URI.create(sourceUrl))
            .timeout(Duration.ofMinutes(5))
            .GET()
            .build()
        val response = httpClient.send<InputStream?>(request, HttpResponse.BodyHandlers.ofInputStream())
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            response.body().use { ignored -> }
            requireSuccessfulResponse(response.statusCode(), sourceUrl)
        }

        val digest = sha256()
        response.body().use { body ->
            DigestInputStream(body, digest).use { digestStream ->
                Files.copy(digestStream, temporaryPath, StandardCopyOption.REPLACE_EXISTING)
            }
        }
        return HexFormat.of().formatHex(digest.digest())
    }

    @kotlin.Throws(IOException::class)
    private fun calculateChecksum(path: Path): String? {
        val digest = sha256()
        Files.newInputStream(path).use { input ->
            DigestInputStream(input, digest).use { digestStream ->
                digestStream.transferTo(OutputStream.nullOutputStream())
            }
        }
        return HexFormat.of().formatHex(digest.digest())
    }

    private fun resolveTargetPath(request: BinanceKlineIngestionRequest): Path {
        val symbol = requireSafePathSegment(request.symbol!!, "symbol")
        val interval = requireSafePathSegment(request.interval!!, "interval")
        val periodDirectory = if (request.periodType == MarketDataPeriodType.DAILY) "daily" else "monthly"
        val periodFileName = if (request.periodType == MarketDataPeriodType.DAILY)
            request.periodStart.toString() + ".zip"
        else
            YearMonth.from(request.periodStart).toString() + ".zip"

        val targetPath = storageDirectory
            .resolve(marketDirectory(request.marketType!!))
            .resolve(periodDirectory)
            .resolve(symbol)
            .resolve(interval)
            .resolve(periodFileName)
            .normalize()
        require(targetPath.startsWith(storageDirectory)) { "Resolved Binance storage path is outside the configured directory." }
        return targetPath
    }

    private fun marketDirectory(marketType: MarketType): String {
        return when (marketType) {
            MarketType.SPOT -> "spot"
            MarketType.USD_M_FUTURES -> "futures-um"
            MarketType.COIN_M_FUTURES -> "futures-cm"
        }
    }

    private fun requireSafePathSegment(value: String, fieldName: String?): String {
        require(
            !(value == null || !SAFE_PATH_SEGMENT.matcher(value).matches())
        ) { "Invalid Binance " + fieldName + " path segment: " + value }
        return value
    }

    private fun sourceFileName(sourceUrl: String?): String {
        val sourcePath = Path.of(URI.create(sourceUrl).getPath())
        requireNotNull(sourcePath.getFileName()) { "Binance source URL does not contain a filename: " + sourceUrl }
        return sourcePath.getFileName().toString()
    }

    private fun requireSuccessfulResponse(statusCode: Int, url: String?) {
        check(!(statusCode < 200 || statusCode >= 300)) { "Failed to download Binance data. status=" + statusCode + ", url=" + url }
    }

    private fun sha256(): MessageDigest {
        try { return MessageDigest.getInstance(CHECKSUM_ALGORITHM) } catch (e: NoSuchAlgorithmException) {
            throw IllegalStateException("SHA-256 is not available.", e)
        }
    }

    @kotlin.Throws(IOException::class)
    private fun moveAtomically(source: Path, target: Path) {
        try { Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) } catch (e: AtomicMoveNotSupportedException) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    @kotlin.Throws(IOException::class)
    private fun downloadedFile(targetPath: Path, checksum: String?): DownloadedBinanceFile {
        return DownloadedBinanceFile(
            targetPath,
            Files.size(targetPath),
            checksum,
            CHECKSUM_ALGORITHM
        )
    }

    private fun deleteTemporaryFile(temporaryPath: Path?) {
        if (temporaryPath == null) return
        try { Files.deleteIfExists(temporaryPath) } catch (ignored: IOException) {
            // The original download error is more useful; stale .part files can be cleaned operationally.
        }
    }

    @kotlin.jvm.JvmRecord
    private data class BinanceChecksum(val value: String?)
    companion object {
        private val log: Logger = LoggerFactory.getLogger(BinanceZipDownloader::class.java)
        private const val CHECKSUM_ALGORITHM = "SHA-256"
        private val CHECKSUM_PATTERN: Pattern = Pattern.compile("(?i)^([a-f0-9]{64})\\s+\\*?(.+?)\\s*$")
        private val SAFE_PATH_SEGMENT: Pattern = Pattern.compile("[\\p{L}\\p{N}_-]+")
    }
}
