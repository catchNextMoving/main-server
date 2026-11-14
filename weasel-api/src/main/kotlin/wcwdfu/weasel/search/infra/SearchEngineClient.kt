package wcwdfu.weasel.search.infra

import wcwdfu.weasel.common.text.isJavaBlank

import kotlin.math.min
import io.micrometer.observation.ObservationRegistry
import org.springframework.core.io.ByteArrayResource
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.stereotype.Component
import org.springframework.util.LinkedMultiValueMap
import org.springframework.util.MultiValueMap
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import tools.jackson.core.JacksonException
import tools.jackson.databind.ObjectMapper
import wcwdfu.weasel.chat.storage.StoredChatAttachmentContent
import wcwdfu.weasel.search.config.SearchEngineProperties
import wcwdfu.weasel.search.domain.ChartSearchRequest
import java.io.IOException
import java.time.Duration
import java.util.function.Function
import java.util.function.Supplier

@Component
class SearchEngineClient(
    properties: SearchEngineProperties,
    private val objectMapper: ObjectMapper,
    observationRegistry: ObservationRegistry
) {
    private val restClient: RestClient
    private val connectTimeout: Duration

    init {
        this.connectTimeout = properties.connectTimeout()
        this.restClient = RestClient.builder()
            .observationRegistry(observationRegistry)
            .baseUrl(properties.baseUrl()!!)
            .requestFactory(requestFactory(properties))
            .build()
    }

    fun search(
        request: ChartSearchRequest,
        imageContent: StoredChatAttachmentContent
    ): SearchEngineSearchResponse? { return multipartSearch("/api/v1/searches", request, imageContent) }

    fun inputPattern(
        request: SearchEngineSearchRequest,
        imageFilename: String?,
        imageContent: StoredChatAttachmentContent
    ): SearchEngineSearchResponse? {
        val idempotencyKey = idempotencyKey(request.requestId!!, "input-pattern")
        return executeProgressive(Supplier {
            multipartSearch(
                "/api/v1/searches/input-pattern",
                request,
                imageFilename,
                imageContent,
                idempotencyKey
            )!!
        })
    }

    fun results(request: SearchEngineResultsRequest): SearchEngineSearchResponse? {
        return executeProgressive(Supplier { results(restClient, request)!! })
    }

    /** A guest HTTP request has one shared time budget and never automatically repeats an engine call.  */
    fun inputPatternOnce(
        request: SearchEngineSearchRequest, filename: String?, image: StoredChatAttachmentContent, remaining: Duration
    ): SearchEngineSearchResponse? {
        return executeOnce(Supplier {
            multipartSearch(
                clientWithin(remaining), "/api/v1/searches/input-pattern",
                request, filename, image, idempotencyKey(request.requestId!!, "input-pattern")
            )!!
        })
    }

    fun resultsOnce(request: SearchEngineResultsRequest, remaining: Duration): SearchEngineSearchResponse? {
        return executeOnce(Supplier { results(clientWithin(remaining), request)!! })
    }

    private fun results(client: RestClient, request: SearchEngineResultsRequest): SearchEngineSearchResponse? {
        val idempotencyKey = idempotencyKey(request.requestId!!, "results")
        return client.post()
            .uri("/api/v1/searches/results")
            .contentType(MediaType.APPLICATION_JSON)
            .header("Idempotency-Key", idempotencyKey)
            .body(request)
            .retrieve()
            .body<SearchEngineSearchResponse>(SearchEngineSearchResponse::class.java)
    }

    private fun clientWithin(remaining: Duration): RestClient {
        if (remaining.toMillis() < 2) throw SearchEngineRequestException.Companion.timeout(IllegalStateException("Search time budget expired."))
        val connect = Duration.ofMillis(min(connectTimeout.toMillis(), remaining.toMillis() / 2))
        val factory = SimpleClientHttpRequestFactory()
        factory.setConnectTimeout(connect)
        factory.setReadTimeout(remaining.minus(connect))
        return restClient.mutate().requestFactory(factory).build()
    }

    private fun executeOnce(operation: Supplier<SearchEngineSearchResponse>): SearchEngineSearchResponse? {
        try { return operation.get() } catch (exception: RestClientException) {
            throw translate(exception)
        }
    }

    private fun multipartSearch(
        uri: String,
        request: ChartSearchRequest,
        imageContent: StoredChatAttachmentContent
    ): SearchEngineSearchResponse? {
        return multipartSearch(uri, SearchEngineSearchRequest.Companion.from(request), filename(request), imageContent)
    }

    private fun multipartSearch(
        uri: String,
        request: SearchEngineSearchRequest?,
        imageFilename: String?,
        imageContent: StoredChatAttachmentContent
    ): SearchEngineSearchResponse? {
        try { return multipartSearch(uri, request, imageFilename, imageContent, null) } catch (exception: RestClientException) {
            throw translate(exception)
        }
    }

    private fun multipartSearch(
        uri: String,
        request: SearchEngineSearchRequest?,
        imageFilename: String?,
        imageContent: StoredChatAttachmentContent,
        idempotencyKey: String?
    ): SearchEngineSearchResponse? {
        return multipartSearch(restClient, uri, request, imageFilename, imageContent, idempotencyKey)
    }

    private fun multipartSearch(
        client: RestClient, uri: String, request: SearchEngineSearchRequest?, imageFilename: String?,
        imageContent: StoredChatAttachmentContent, idempotencyKey: String?
    ): SearchEngineSearchResponse? {
        val body: MultiValueMap<String, Any> = LinkedMultiValueMap<String, Any>()
        body.add("request", jsonPart(request))
        body.add("image", imagePart(imageFilename, imageContent))

        val requestSpec = client.post()
            .uri(uri)
            .contentType(MediaType.MULTIPART_FORM_DATA)
        if (idempotencyKey != null) requestSpec.header("Idempotency-Key", idempotencyKey)
        return requestSpec
            .body(body)
            .retrieve()
            .body<SearchEngineSearchResponse>(SearchEngineSearchResponse::class.java)
    }

    private fun executeProgressive(
        request: Supplier<SearchEngineSearchResponse>
    ): SearchEngineSearchResponse? {
        for (attempt in 1..MAX_PROGRESSIVE_ATTEMPTS) {
            try { return request.get() } catch (exception: RestClientResponseException) {
                val mapped: SearchEngineRequestException = SearchEngineRequestException.Companion.from(
                    exception,
                    objectMapper
                )
                if (!mapped.retryable() || attempt == MAX_PROGRESSIVE_ATTEMPTS) throw mapped
                waitBeforeRetry(mapped.retryAfterSeconds())
            } catch (exception: RestClientException) {
                val mapped: SearchEngineRequestException =
                    SearchEngineRequestException.Companion.fromTransport(exception)
                        .orElseThrow<RestClientException>(Supplier { exception })
                if (attempt == MAX_PROGRESSIVE_ATTEMPTS) throw mapped
                waitBeforeRetry(DEFAULT_RETRY_DELAY.toSeconds())
            }
        }
        throw IllegalStateException("Progressive search retry loop ended unexpectedly.")
    }

    private fun waitBeforeRetry(retryAfterSeconds: Long) {
        val delay = if (retryAfterSeconds < 0)
            DEFAULT_RETRY_DELAY
        else
            Duration.ofSeconds(retryAfterSeconds)
        try { Thread.sleep(delay.toMillis()) } catch (exception: InterruptedException) {
            Thread.currentThread().interrupt()
            throw SearchEngineRequestException.Companion.timeout(
                IllegalStateException("Progressive search retry was interrupted.", exception)
            )
        }
    }

    private fun idempotencyKey(requestId: String, stage: String?): String {
        require(!(requestId == null || requestId.isJavaBlank())) { "Search request id is required for idempotency." }
        return "chart-search:%s:%s".format(requestId, stage)
    }

    private fun translate(exception: RestClientException?): RuntimeException {
        if (exception is RestClientResponseException) return SearchEngineRequestException.Companion.from(
            exception,
            objectMapper
        )
        return SearchEngineRequestException.Companion.fromTransport(exception)
            .map<RuntimeException>(Function { obj: SearchEngineRequestException ->
                RuntimeException::class.java.cast(
                    obj
                )
            })
            .orElse(exception)
    }

    private fun requestFactory(properties: SearchEngineProperties): SimpleClientHttpRequestFactory {
        val factory = SimpleClientHttpRequestFactory()
        factory.setConnectTimeout(properties.connectTimeout())
        factory.setReadTimeout(properties.readTimeout())
        return factory
    }

    private fun jsonPart(request: SearchEngineSearchRequest?): HttpEntity<String> {
        val headers = HttpHeaders()
        headers.setContentType(MediaType.APPLICATION_JSON)
        headers.setContentDispositionFormData("request", null)
        try { return HttpEntity<String>(objectMapper.writeValueAsString(request), headers) } catch (exception: JacksonException) {
            throw IllegalStateException("Failed to serialize chart search engine request.", exception)
        }
    }

    private fun imagePart(
        filename: String?,
        imageContent: StoredChatAttachmentContent
    ): HttpEntity<ByteArrayResource> {
        val headers = HttpHeaders()
        headers.setContentType(MediaType.parseMediaType(imageContent.mimeType!!))
        headers.setContentDispositionFormData("image", filename)
        val resource: ByteArrayResource = NamedByteArrayResource(
            bytes(imageContent)!!,
            filename
        )
        return HttpEntity<ByteArrayResource>(resource, headers)
    }

    private fun bytes(imageContent: StoredChatAttachmentContent): ByteArray? {
        try {
            imageContent.resource!!.getInputStream().use { input ->
                return input.readAllBytes()
            }
        } catch (exception: IOException) {
            throw IllegalStateException("Failed to read chart search image attachment.", exception)
        }
    }

    private fun filename(request: ChartSearchRequest): String? {
        val originalFilename = request.getImageAttachment().originalFilename
        if (originalFilename != null && !originalFilename.isJavaBlank()) return originalFilename
        return "chart-search-%d.jpg".format(request.id)
    }

    private class NamedByteArrayResource(byteArray: ByteArray, private val filename: String?) :
        ByteArrayResource(byteArray) {
        override fun getFilename(): String? { return filename }
    }

    companion object {
        private const val MAX_PROGRESSIVE_ATTEMPTS = 3
        private val DEFAULT_RETRY_DELAY: Duration = Duration.ofSeconds(1)
    }
}
