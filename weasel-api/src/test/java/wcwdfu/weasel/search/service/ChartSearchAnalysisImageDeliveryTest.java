package wcwdfu.weasel.search.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.sun.net.httpserver.HttpServer;
import io.micrometer.observation.ObservationRegistry;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockMultipartFile;
import tools.jackson.databind.json.JsonMapper;
import wcwdfu.weasel.chat.storage.ImageStorageOptions;
import wcwdfu.weasel.chat.storage.LocalChatAttachmentStorage;
import wcwdfu.weasel.chat.storage.StoredChatAttachment;
import wcwdfu.weasel.search.config.SearchEngineProperties;
import wcwdfu.weasel.search.infra.SearchEngineClient;
import wcwdfu.weasel.search.infra.SearchEngineSearchRequest;
import wcwdfu.weasel.user.account.domain.AccountTier;

class ChartSearchAnalysisImageDeliveryTest {

    @TempDir
    Path tempDir;

    @ParameterizedTest
    @ValueSource(strings = {"png", "jpg"})
    void originalBytesShouldSurviveStorageReferenceAndMultipartRetries(String format) throws Exception {
        BufferedImage image = new BufferedImage(80, 40, BufferedImage.TYPE_INT_RGB);
        image.setRGB(13, 17, 0xEF3210);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, format, output);

        verifyDelivery("chart." + format, "png".equals(format) ? "image/png" : "image/jpeg", output.toByteArray());
    }

    @Tag("large")
    @ParameterizedTest
    @ValueSource(strings = {"test1.jpg", "test2.jpg"})
    void localChartFixtureShouldArriveByteForByte(String filename) throws Exception {
        String directory = System.getProperty("analysisImageFixtureDir");
        assumeTrue(directory != null && !directory.isBlank(), "Set -PanalysisImageFixtureDir to the local chart directory.");
        verifyDelivery(filename, "image/jpeg", Files.readAllBytes(Path.of(directory).resolve(filename)));
    }

    private void verifyDelivery(String filename, String mimeType, byte[] original) throws Exception {
        LocalChatAttachmentStorage storage = new LocalChatAttachmentStorage(
            tempDir.toString(), 8388608, 16000000, 1920, 86, 512000, 716800,
            512, 76, 102400, 153600, 4096, 95, 8388608);
        StoredChatAttachment stored = storage.storeImage(1L,
            new MockMultipartFile("file", filename, mimeType, original), ImageStorageOptions.withHighQualityVariant());
        ChartSearchAnalysisImageReference reference = ChartSearchAnalysisImageReference.fromJson(
            ChartSearchAnalysisImageReference.jsonFrom(List.of(stored)), filename).orElseThrow();
        assertThat(reference.mimeType()).isEqualTo(mimeType);
        assertThat(reference.fileSizeBytes()).isEqualTo(original.length);
        assertThat(reference.load(storage).resource().getContentAsByteArray()).isEqualTo(original);

        List<byte[]> received = new ArrayList<>();
        List<String> idempotencyKeys = new ArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/searches/input-pattern", exchange -> {
            try {
                String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1);
                String boundary = contentType.substring(contentType.indexOf("boundary=") + 9).replace("\"", "");
                int imageHeader = body.indexOf("name=\"image\"; filename=\"" + reference.filename() + "\"");
                assertThat(imageHeader).isGreaterThanOrEqualTo(0);
                int imageStart = body.indexOf("\r\n\r\n", imageHeader) + 4;
                assertThat(body.substring(imageHeader, imageStart)).contains("Content-Type: " + mimeType);
                int imageEnd = body.indexOf("\r\n--" + boundary, imageStart);
                received.add(body.substring(imageStart, imageEnd).getBytes(StandardCharsets.ISO_8859_1));
                idempotencyKeys.add(exchange.getRequestHeaders().getFirst("Idempotency-Key"));
                boolean retry = received.size() < 3;
                byte[] response = (retry
                    ? "{\"status\":\"error\",\"error\":{\"code\":\"IDEMPOTENCY_STORE_UNAVAILABLE\",\"message\":\"retry\"}}"
                    : "{\"status\":\"ok\"}").getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.getResponseHeaders().set("Retry-After", "0");
                exchange.sendResponseHeaders(retry ? 503 : 200, response.length);
                exchange.getResponseBody().write(response);
            } finally {
                exchange.close();
            }
        });
        server.start();
        try {
            SearchEngineClient client = new SearchEngineClient(
                new SearchEngineProperties("http://127.0.0.1:" + server.getAddress().getPort(), 5, 5),
                JsonMapper.builder().build(), ObservationRegistry.NOOP);
            var response = client.inputPattern(new SearchEngineSearchRequest(
                "100", AccountTier.FREE, null, "10", "20", "30", null, null, null, null, null, null),
                reference.filename(), reference.load(storage));
            assertThat(response.status()).isEqualTo("ok");
            assertThat(received).hasSize(3).allSatisfy(bytes -> assertThat(bytes).isEqualTo(original));
            assertThat(idempotencyKeys).containsExactly(
                "chart-search:100:input-pattern", "chart-search:100:input-pattern", "chart-search:100:input-pattern");
            String sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(original));
            assertThat(stored.highQualityVariant().sha256()).isEqualTo(sha256);
            System.out.printf("%s: %dx%d, %d bytes, SHA-256=%s, all 3 HTTP attempts identical%n",
                filename, stored.highQualityVariant().width(), stored.highQualityVariant().height(), original.length, sha256);
        } finally {
            server.stop(0);
        }
        reference.delete(storage);
        reference.delete(storage);
        assertThat(tempDir.resolve(reference.storageKey())).doesNotExist();
        assertThat(tempDir.resolve(stored.storageKey())).exists();
    }
}
