package wcwdfu.weasel.search.service

import wcwdfu.weasel.search.infra.SearchEngineSearchResponse
import io.micrometer.observation.ObservationRegistry
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.ArrayList
import java.util.HexFormat
import javax.imageio.ImageIO
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.mock.web.MockMultipartFile
import tools.jackson.databind.json.JsonMapper
import wcwdfu.weasel.chat.storage.ImageStorageOptions
import wcwdfu.weasel.chat.storage.LocalChatAttachmentStorage
import wcwdfu.weasel.chat.storage.StoredChatAttachment
import wcwdfu.weasel.search.config.SearchEngineProperties
import wcwdfu.weasel.search.infra.SearchEngineClient
import wcwdfu.weasel.search.infra.SearchEngineSearchRequest
import wcwdfu.weasel.user.account.domain.AccountTier

import com.sun.net.httpserver.HttpServer

class ChartSearchAnalysisImageDeliveryTest {
    @TempDir
    lateinit var tempDir: java.nio.file.Path

    @ParameterizedTest
    @ValueSource(strings = ["png", "jpg"])
    @kotlin.Throws(java.lang.Exception::class)
    fun originalBytesShouldSurviveStorageReferenceAndMultipartRetries(format: kotlin.String) {
        val image: BufferedImage = BufferedImage(80, 40, BufferedImage.TYPE_INT_RGB)
        image.setRGB(13, 17, 0xEF3210)
        val output = java.io.ByteArrayOutputStream()
        ImageIO.write(image, format, output)

        verifyDelivery("chart." + format, if ("png" == format) "image/png" else "image/jpeg", output.toByteArray())
    }

    @org.junit.jupiter.api.Tag("large")
    @ParameterizedTest
    @ValueSource(strings = ["test1.jpg", "test2.jpg"])
    @kotlin.Throws(java.lang.Exception::class)
    fun localChartFixtureShouldArriveByteForByte(filename: kotlin.String?) {
        val directory = java.lang.System.getProperty("analysisImageFixtureDir")
        org.junit.jupiter.api.Assumptions.assumeTrue(
            directory != null && !directory.isBlank(),
            "Set -PanalysisImageFixtureDir to the local chart directory."
        )
        verifyDelivery(
            filename,
            "image/jpeg",
            java.nio.file.Files.readAllBytes(java.nio.file.Path.of(directory).resolve(filename))
        )
    }

    @kotlin.Throws(java.lang.Exception::class)
    private fun verifyDelivery(filename: kotlin.String?, mimeType: kotlin.String?, original: ByteArray) {
        val storage: LocalChatAttachmentStorage = LocalChatAttachmentStorage(
            tempDir.toString(), 8388608, 16000000, 1920, 86, 512000, 716800,
            512, 76, 102400, 153600, 4096, 95, 8388608
        )
        val stored: StoredChatAttachment = storage.storeImage(
            1L,
            MockMultipartFile("file", filename, mimeType, original), ImageStorageOptions.withHighQualityVariant()
        )
        val reference = ChartSearchAnalysisImageReference.fromJson(
            ChartSearchAnalysisImageReference.jsonFrom(java.util.List.of<StoredChatAttachment>(stored)), filename
        ).orElseThrow()
        org.assertj.core.api.Assertions.assertThat(reference.mimeType).isEqualTo(mimeType)
        org.assertj.core.api.Assertions.assertThat(reference.fileSizeBytes).isEqualTo(original.size.toLong())
        org.assertj.core.api.Assertions.assertThat(reference.load(storage)!!.resource!!.getContentAsByteArray())
            .isEqualTo(original)

        val received: kotlin.collections.MutableList<ByteArray> = java.util.ArrayList<ByteArray>()
        val idempotencyKeys: kotlin.collections.MutableList<kotlin.String> = java.util.ArrayList<kotlin.String>()
        val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/searches/input-pattern", { exchange ->
            try {
                val contentType: kotlin.String = exchange.getRequestHeaders().getFirst("Content-Type")
                val body =
                    String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.ISO_8859_1)
                val boundary: kotlin.String? =
                    contentType.substring(contentType.indexOf("boundary=") + 9).replace("\"", "")
                val imageHeader: Int = body.indexOf("name=\"image\"; filename=\"" + reference.filename + "\"")
                org.assertj.core.api.Assertions.assertThat(imageHeader).isGreaterThanOrEqualTo(0)
                val imageStart: Int = body.indexOf("\r\n\r\n", imageHeader) + 4
                org.assertj.core.api.Assertions.assertThat(body.substring(imageHeader, imageStart))
                    .contains("Content-Type: " + mimeType)
                val imageEnd: Int = body.indexOf("\r\n--" + boundary, imageStart)
                received.add(
                    body.substring(imageStart, imageEnd).toByteArray(java.nio.charset.StandardCharsets.ISO_8859_1)
                )
                idempotencyKeys.add(exchange.getRequestHeaders().getFirst("Idempotency-Key"))
                val retry = received.size < 3
                val response: ByteArray = (if (retry)
                    "{\"status\":\"error\",\"error\":{\"code\":\"IDEMPOTENCY_STORE_UNAVAILABLE\",\"message\":\"retry\"}}"
                else
                    "{\"status\":\"ok\"}").toByteArray(java.nio.charset.StandardCharsets.UTF_8)
                exchange.getResponseHeaders().set("Content-Type", "application/json")
                exchange.getResponseHeaders().set("Retry-After", "0")
                exchange.sendResponseHeaders(if (retry) 503 else 200, response.size.toLong())
                exchange.getResponseBody().write(response)
            } finally {
                exchange.close()
            }
        })
        server.start()
        try {
            val client: SearchEngineClient = SearchEngineClient(
                SearchEngineProperties("http://127.0.0.1:" + server.getAddress().getPort(), 5, 5),
                tools.jackson.databind.json.JsonMapper.builder().build(), ObservationRegistry.NOOP
            )
            val response: SearchEngineSearchResponse = requireNotNull(client.inputPattern(
                SearchEngineSearchRequest(
                    "100",
                    wcwdfu.weasel.user.account.domain.AccountTier.FREE,
                    null,
                    "10",
                    "20",
                    "30",
                    null,
                    null,
                    null,
                    null,
                    null,
                    null
                ),
                reference.filename, reference.load(storage)!!
            ))
            org.assertj.core.api.Assertions.assertThat(response.status).isEqualTo("ok")
            org.assertj.core.api.Assertions.assertThat<ByteArray?>(received).hasSize(3)
                .allSatisfy(org.assertj.core.api.ThrowingConsumer { bytes: ByteArray ->
                    org.assertj.core.api.Assertions.assertThat(bytes).isEqualTo(original)
                })
            org.assertj.core.api.Assertions.assertThat<kotlin.String?>(idempotencyKeys).containsExactly(
                "chart-search:100:input-pattern", "chart-search:100:input-pattern", "chart-search:100:input-pattern"
            )
            val sha256: kotlin.String? =
                HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(original))
            org.assertj.core.api.Assertions.assertThat(stored.highQualityVariant!!.sha256).isEqualTo(sha256)
            java.lang.System.out.printf(
                "%s: %dx%d, %d bytes, SHA-256=%s, all 3 HTTP attempts identical%n",
                filename, stored.highQualityVariant.width, stored.highQualityVariant.height, original.size, sha256
            )
        } finally {
            server.stop(0)
        }
        reference.delete(storage)
        reference.delete(storage)
        org.assertj.core.api.Assertions.assertThat(tempDir.resolve(reference.storageKey)).doesNotExist()
        org.assertj.core.api.Assertions.assertThat(tempDir.resolve(stored.storageKey)).exists()
    }
}
