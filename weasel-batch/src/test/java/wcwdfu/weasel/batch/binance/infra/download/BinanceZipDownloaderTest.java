package wcwdfu.weasel.batch.binance.infra.download;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionRequest;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class BinanceZipDownloaderTest {

    @TempDir
    Path storageDirectory;

    private HttpServer server;
    private final AtomicInteger zipRequestCount = new AtomicInteger();

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void shouldVerifyChecksumAndSeparateSpotAndUsdMFuturesPaths() throws IOException {
        byte[] zipBody = "valid-binance-zip".getBytes(StandardCharsets.UTF_8);
        String checksum = sha256(zipBody);
        startServer(zipBody, checksum);
        BinanceZipDownloader downloader = new BinanceZipDownloader(storageDirectory.toString());

        DownloadedBinanceFile spotFile = downloader.download(
            request(MarketType.SPOT),
            sourceUrl("BTCUSDT-5m-2025-01-01.zip")
        );
        DownloadedBinanceFile futuresFile = downloader.download(
            request(MarketType.USD_M_FUTURES),
            sourceUrl("BTCUSDT-5m-2025-01-01.zip")
        );

        assertThat(spotFile.path()).isEqualTo(
            storageDirectory.toAbsolutePath().resolve("spot/daily/BTCUSDT/5m/2025-01-01.zip")
        );
        assertThat(futuresFile.path()).isEqualTo(
            storageDirectory.toAbsolutePath().resolve("futures-um/daily/BTCUSDT/5m/2025-01-01.zip")
        );
        assertThat(spotFile.checksum()).isEqualTo(checksum);
        assertThat(spotFile.checksumAlgorithm()).isEqualTo("SHA-256");
        assertThat(spotFile.fileSizeBytes()).isEqualTo(zipBody.length);
        assertThat(Files.readAllBytes(spotFile.path())).isEqualTo(zipBody);
        assertThat(zipRequestCount).hasValue(2);
    }

    @Test
    void shouldReuseExistingFileOnlyWhenItStillMatchesOfficialChecksum() throws IOException {
        byte[] zipBody = "reusable-binance-zip".getBytes(StandardCharsets.UTF_8);
        startServer(zipBody, sha256(zipBody));
        BinanceZipDownloader downloader = new BinanceZipDownloader(storageDirectory.toString());
        String sourceUrl = sourceUrl("BTCUSDT-5m-2025-01-01.zip");

        DownloadedBinanceFile first = downloader.download(request(MarketType.SPOT), sourceUrl);
        DownloadedBinanceFile second = downloader.download(request(MarketType.SPOT), sourceUrl);

        assertThat(second).isEqualTo(first);
        assertThat(zipRequestCount).hasValue(1);
    }

    @Test
    void shouldDownloadUnicodeBinanceSymbolIntoContainedPath() throws IOException {
        byte[] zipBody = "unicode-symbol-binance-zip".getBytes(StandardCharsets.UTF_8);
        startServer(zipBody, sha256(zipBody));
        BinanceZipDownloader downloader = new BinanceZipDownloader(storageDirectory.toString());
        String symbol = "币安人生USDT";

        DownloadedBinanceFile downloadedFile = downloader.download(
            request(MarketType.USD_M_FUTURES, symbol),
            sourceUrl(symbol + "-5m-2025-01-01.zip")
        );

        assertThat(downloadedFile.path()).isEqualTo(
            storageDirectory.toAbsolutePath().resolve("futures-um/daily/币安人生USDT/5m/2025-01-01.zip")
        );
        assertThat(downloadedFile.path()).startsWith(storageDirectory.toAbsolutePath());
        assertThat(Files.readAllBytes(downloadedFile.path())).isEqualTo(zipBody);
    }

    @Test
    void shouldStillRejectPathTraversalSegments() throws IOException {
        byte[] zipBody = "unsafe-symbol-binance-zip".getBytes(StandardCharsets.UTF_8);
        startServer(zipBody, sha256(zipBody));
        BinanceZipDownloader downloader = new BinanceZipDownloader(storageDirectory.toString());

        assertThatThrownBy(() -> downloader.download(
            request(MarketType.SPOT, "../BTCUSDT"),
            sourceUrl("BTCUSDT-5m-2025-01-01.zip")
        ))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("Invalid Binance symbol path segment");
    }

    @Test
    void shouldDeleteTemporaryFileAndRejectChecksumMismatch() throws IOException {
        byte[] zipBody = "corrupted-binance-zip".getBytes(StandardCharsets.UTF_8);
        startServer(zipBody, "0".repeat(64));
        BinanceZipDownloader downloader = new BinanceZipDownloader(storageDirectory.toString());

        assertThatThrownBy(() -> downloader.download(
            request(MarketType.SPOT),
            sourceUrl("BTCUSDT-5m-2025-01-01.zip")
        ))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("checksum mismatch");

        try (var paths = Files.walk(storageDirectory)) {
            assertThat(paths.filter(Files::isRegularFile)).isEmpty();
        }
    }

    @Test
    void shouldDeleteAnImportedZipInsideTheConfiguredStorageDirectory() throws IOException {
        byte[] zipBody = "delete-after-import".getBytes(StandardCharsets.UTF_8);
        startServer(zipBody, sha256(zipBody));
        BinanceZipDownloader downloader = new BinanceZipDownloader(storageDirectory.toString());
        DownloadedBinanceFile downloadedFile = downloader.download(
            request(MarketType.SPOT),
            sourceUrl("BTCUSDT-5m-2025-01-01.zip")
        );

        downloader.delete(downloadedFile);

        assertThat(downloadedFile.path()).doesNotExist();
    }

    @Test
    void shouldNotDeleteAPathOutsideTheConfiguredStorageDirectory() throws IOException {
        BinanceZipDownloader downloader = new BinanceZipDownloader(storageDirectory.toString());
        Path outsidePath = storageDirectory.resolveSibling("outside.zip");
        Files.writeString(outsidePath, "keep");
        DownloadedBinanceFile downloadedFile = new DownloadedBinanceFile(
            outsidePath,
            Files.size(outsidePath),
            "abc123",
            "SHA-256"
        );

        downloader.delete(downloadedFile);

        assertThat(outsidePath).exists();
    }

    private BinanceKlineIngestionRequest request(MarketType marketType) {
        return request(marketType, "BTCUSDT");
    }

    private BinanceKlineIngestionRequest request(MarketType marketType, String symbol) {
        return new BinanceKlineIngestionRequest(
            marketType,
            symbol,
            "5m",
            MarketDataPeriodType.DAILY,
            LocalDate.parse("2025-01-01")
        );
    }

    private void startServer(byte[] zipBody, String checksum) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> respond(exchange, zipBody, checksum));
        server.start();
    }

    private void respond(HttpExchange exchange, byte[] zipBody, String checksum) throws IOException {
        String path = exchange.getRequestURI().getPath();
        byte[] response;
        if (path.endsWith(".CHECKSUM")) {
            String fileName = Path.of(path.substring(0, path.length() - ".CHECKSUM".length()))
                .getFileName()
                .toString();
            response = (checksum + "  " + fileName).getBytes(StandardCharsets.UTF_8);
        } else {
            zipRequestCount.incrementAndGet();
            response = zipBody;
        }
        exchange.sendResponseHeaders(200, response.length);
        try (var body = exchange.getResponseBody()) {
            body.write(response);
        }
    }

    private String sourceUrl(String fileName) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/" + fileName;
    }

    private String sha256(byte[] value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
