package wcwdfu.weasel.batch.binance.infra.download;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.YearMonth;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionRequest;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.symbol.domain.MarketType;

@Component
public class BinanceZipDownloader {

    private static final Logger log = LoggerFactory.getLogger(BinanceZipDownloader.class);
    private static final String CHECKSUM_ALGORITHM = "SHA-256";
    private static final Pattern CHECKSUM_PATTERN = Pattern.compile("(?i)^([a-f0-9]{64})\\s+\\*?(.+?)\\s*$");
    private static final Pattern SAFE_PATH_SEGMENT = Pattern.compile("[\\p{L}\\p{N}_-]+");

    private final Path storageDirectory;
    private final HttpClient httpClient;

    public BinanceZipDownloader(@Value("${binance.ingestion.storage-dir}") String storageDirectory) {
        this.storageDirectory = Path.of(storageDirectory).toAbsolutePath().normalize();
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    }

    public DownloadedBinanceFile download(BinanceKlineIngestionRequest request, String sourceUrl) {
        Path targetPath = resolveTargetPath(request);
        Path temporaryPath = null;
        try {
            BinanceChecksum expectedChecksum = fetchChecksum(sourceUrl);
            Files.createDirectories(targetPath.getParent());

            if (Files.isRegularFile(targetPath)
                && expectedChecksum.value().equalsIgnoreCase(calculateChecksum(targetPath))) {
                return downloadedFile(targetPath, expectedChecksum.value());
            }

            temporaryPath = targetPath.resolveSibling(
                "." + targetPath.getFileName() + "." + UUID.randomUUID() + ".part"
            );
            String actualChecksum = downloadToTemporaryFile(sourceUrl, temporaryPath);
            if (!expectedChecksum.value().equalsIgnoreCase(actualChecksum)) {
                throw new IllegalStateException(
                    "Binance data checksum mismatch. expected=" + expectedChecksum.value()
                        + ", actual=" + actualChecksum + ", url=" + sourceUrl
                );
            }

            moveAtomically(temporaryPath, targetPath);
            temporaryPath = null;
            return downloadedFile(targetPath, expectedChecksum.value());
        } catch (IOException e) {
            throw new IllegalStateException("Failed to save Binance data file.", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while downloading Binance data file.", e);
        } finally {
            deleteTemporaryFile(temporaryPath);
        }
    }

    public void delete(DownloadedBinanceFile downloadedFile) {
        Path path = downloadedFile.path().toAbsolutePath().normalize();
        if (!path.startsWith(storageDirectory) || !path.getFileName().toString().endsWith(".zip")) {
            log.warn("Skipped Binance ZIP deletion outside the configured storage scope. path={}", path);
            return;
        }
        try {
            if (Files.deleteIfExists(path)) log.debug("Deleted imported Binance ZIP. path={}", path);
        } catch (IOException exception) {
            log.warn("Failed to delete imported Binance ZIP. path={}, error={}", path, exception.getMessage());
        }
    }

    private BinanceChecksum fetchChecksum(String sourceUrl) throws IOException, InterruptedException {
        String checksumUrl = sourceUrl + ".CHECKSUM";
        HttpRequest request = HttpRequest.newBuilder(URI.create(checksumUrl))
            .timeout(Duration.ofSeconds(30))
            .GET()
            .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        requireSuccessfulResponse(response.statusCode(), checksumUrl);

        Matcher matcher = CHECKSUM_PATTERN.matcher(response.body().trim());
        if (!matcher.matches()) {
            throw new IllegalStateException("Invalid Binance checksum file. url=" + checksumUrl);
        }

        String sourceFileName = sourceFileName(sourceUrl);
        if (!sourceFileName.equals(matcher.group(2))) {
            throw new IllegalStateException(
                "Binance checksum filename mismatch. expected=" + sourceFileName
                    + ", actual=" + matcher.group(2) + ", url=" + checksumUrl
            );
        }
        return new BinanceChecksum(matcher.group(1).toLowerCase(Locale.ROOT));
    }

    private String downloadToTemporaryFile(String sourceUrl, Path temporaryPath)
        throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(sourceUrl))
            .timeout(Duration.ofMinutes(5))
            .GET()
            .build();
        HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            try (InputStream ignored = response.body()) {
                // Close the error response before failing.
            }
            requireSuccessfulResponse(response.statusCode(), sourceUrl);
        }

        MessageDigest digest = sha256();
        try (InputStream body = response.body(); DigestInputStream digestStream = new DigestInputStream(body, digest)) {
            Files.copy(digestStream, temporaryPath, StandardCopyOption.REPLACE_EXISTING);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private String calculateChecksum(Path path) throws IOException {
        MessageDigest digest = sha256();
        try (InputStream input = Files.newInputStream(path);
             DigestInputStream digestStream = new DigestInputStream(input, digest)) {
            digestStream.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private Path resolveTargetPath(BinanceKlineIngestionRequest request) {
        String symbol = requireSafePathSegment(request.symbol(), "symbol");
        String interval = requireSafePathSegment(request.interval(), "interval");
        String periodDirectory = request.periodType() == MarketDataPeriodType.DAILY ? "daily" : "monthly";
        String periodFileName = request.periodType() == MarketDataPeriodType.DAILY
            ? request.periodStart() + ".zip"
            : YearMonth.from(request.periodStart()) + ".zip";

        Path targetPath = storageDirectory
            .resolve(marketDirectory(request.marketType()))
            .resolve(periodDirectory)
            .resolve(symbol)
            .resolve(interval)
            .resolve(periodFileName)
            .normalize();
        if (!targetPath.startsWith(storageDirectory)) {
            throw new IllegalArgumentException("Resolved Binance storage path is outside the configured directory.");
        }
        return targetPath;
    }

    private String marketDirectory(MarketType marketType) {
        return switch (marketType) {
            case SPOT -> "spot";
            case USD_M_FUTURES -> "futures-um";
            case COIN_M_FUTURES -> "futures-cm";
        };
    }

    private String requireSafePathSegment(String value, String fieldName) {
        if (value == null || !SAFE_PATH_SEGMENT.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid Binance " + fieldName + " path segment: " + value);
        }
        return value;
    }

    private String sourceFileName(String sourceUrl) {
        Path sourcePath = Path.of(URI.create(sourceUrl).getPath());
        if (sourcePath.getFileName() == null) {
            throw new IllegalArgumentException("Binance source URL does not contain a filename: " + sourceUrl);
        }
        return sourcePath.getFileName().toString();
    }

    private void requireSuccessfulResponse(int statusCode, String url) {
        if (statusCode < 200 || statusCode >= 300) {
            throw new IllegalStateException(
                "Failed to download Binance data. status=" + statusCode + ", url=" + url
            );
        }
    }

    private MessageDigest sha256() {
        try {
            return MessageDigest.getInstance(CHECKSUM_ALGORITHM);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available.", e);
        }
    }

    private void moveAtomically(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private DownloadedBinanceFile downloadedFile(Path targetPath, String checksum) throws IOException {
        return new DownloadedBinanceFile(
            targetPath,
            Files.size(targetPath),
            checksum,
            CHECKSUM_ALGORITHM
        );
    }

    private void deleteTemporaryFile(Path temporaryPath) {
        if (temporaryPath == null) {
            return;
        }
        try {
            Files.deleteIfExists(temporaryPath);
        } catch (IOException ignored) {
            // The original download error is more useful; stale .part files can be cleaned operationally.
        }
    }

    private record BinanceChecksum(String value) {
    }
}
