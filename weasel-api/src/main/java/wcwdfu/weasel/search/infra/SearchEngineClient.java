package wcwdfu.weasel.search.infra;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import io.micrometer.observation.ObservationRegistry;
import java.util.function.Supplier;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import wcwdfu.weasel.chat.storage.StoredChatAttachmentContent;
import wcwdfu.weasel.search.config.SearchEngineProperties;
import wcwdfu.weasel.search.domain.ChartSearchRequest;

@Component
public class SearchEngineClient {

    private static final int MAX_PROGRESSIVE_ATTEMPTS = 3;
    private static final Duration DEFAULT_RETRY_DELAY = Duration.ofSeconds(1);

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final Duration connectTimeout;

    public SearchEngineClient(
        SearchEngineProperties properties,
        ObjectMapper objectMapper,
        ObservationRegistry observationRegistry
    ) {
        this.objectMapper = objectMapper;
        this.connectTimeout = properties.connectTimeout();
        this.restClient = RestClient.builder()
            .observationRegistry(observationRegistry)
            .baseUrl(properties.baseUrl())
            .requestFactory(requestFactory(properties))
            .build();
    }

    public SearchEngineSearchResponse search(
        ChartSearchRequest request,
        StoredChatAttachmentContent imageContent
    ) {
        return multipartSearch("/api/v1/searches", request, imageContent);
    }

    public SearchEngineSearchResponse inputPattern(
        SearchEngineSearchRequest request,
        String imageFilename,
        StoredChatAttachmentContent imageContent
    ) {
        String idempotencyKey = idempotencyKey(request.requestId(), "input-pattern");
        return executeProgressive(() -> multipartSearch(
            "/api/v1/searches/input-pattern",
            request,
            imageFilename,
            imageContent,
            idempotencyKey
        ));
    }

    public SearchEngineSearchResponse results(SearchEngineResultsRequest request) {
        return executeProgressive(() -> results(restClient, request));
    }

    /** A guest HTTP request has one shared time budget and never automatically repeats an engine call. */
    public SearchEngineSearchResponse inputPatternOnce(
        SearchEngineSearchRequest request, String filename, StoredChatAttachmentContent image, Duration remaining
    ) {
        return executeOnce(() -> multipartSearch(clientWithin(remaining), "/api/v1/searches/input-pattern",
            request, filename, image, idempotencyKey(request.requestId(), "input-pattern")));
    }

    public SearchEngineSearchResponse resultsOnce(SearchEngineResultsRequest request, Duration remaining) {
        return executeOnce(() -> results(clientWithin(remaining), request));
    }

    private SearchEngineSearchResponse results(RestClient client, SearchEngineResultsRequest request) {
        String idempotencyKey = idempotencyKey(request.requestId(), "results");
        return client.post()
                .uri("/api/v1/searches/results")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key", idempotencyKey)
                .body(request)
                .retrieve()
                .body(SearchEngineSearchResponse.class);
    }

    private RestClient clientWithin(Duration remaining) {
        if (remaining.toMillis() < 2) throw SearchEngineRequestException.timeout(new IllegalStateException("Search time budget expired."));
        Duration connect = Duration.ofMillis(Math.min(connectTimeout.toMillis(), remaining.toMillis() / 2));
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connect);
        factory.setReadTimeout(remaining.minus(connect));
        return restClient.mutate().requestFactory(factory).build();
    }

    private SearchEngineSearchResponse executeOnce(Supplier<SearchEngineSearchResponse> operation) {
        try {
            return operation.get();
        } catch (RestClientException exception) {
            throw translate(exception);
        }
    }

    private SearchEngineSearchResponse multipartSearch(
        String uri,
        ChartSearchRequest request,
        StoredChatAttachmentContent imageContent
    ) {
        return multipartSearch(uri, SearchEngineSearchRequest.from(request), filename(request), imageContent);
    }

    private SearchEngineSearchResponse multipartSearch(
        String uri,
        SearchEngineSearchRequest request,
        String imageFilename,
        StoredChatAttachmentContent imageContent
    ) {
        try {
            return multipartSearch(uri, request, imageFilename, imageContent, null);
        } catch (RestClientException exception) {
            throw translate(exception);
        }
    }

    private SearchEngineSearchResponse multipartSearch(
        String uri,
        SearchEngineSearchRequest request,
        String imageFilename,
        StoredChatAttachmentContent imageContent,
        String idempotencyKey
    ) {
        return multipartSearch(restClient, uri, request, imageFilename, imageContent, idempotencyKey);
    }

    private SearchEngineSearchResponse multipartSearch(
        RestClient client, String uri, SearchEngineSearchRequest request, String imageFilename,
        StoredChatAttachmentContent imageContent, String idempotencyKey
    ) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("request", jsonPart(request));
        body.add("image", imagePart(imageFilename, imageContent));

        RestClient.RequestBodySpec requestSpec = client.post()
            .uri(uri)
            .contentType(MediaType.MULTIPART_FORM_DATA);
        if (idempotencyKey != null) {
            requestSpec.header("Idempotency-Key", idempotencyKey);
        }
        return requestSpec
            .body(body)
            .retrieve()
            .body(SearchEngineSearchResponse.class);
    }

    private SearchEngineSearchResponse executeProgressive(
        Supplier<SearchEngineSearchResponse> request
    ) {
        for (int attempt = 1; attempt <= MAX_PROGRESSIVE_ATTEMPTS; attempt++) {
            try {
                return request.get();
            } catch (RestClientResponseException exception) {
                SearchEngineRequestException mapped = SearchEngineRequestException.from(
                    exception,
                    objectMapper
                );
                if (!mapped.retryable() || attempt == MAX_PROGRESSIVE_ATTEMPTS) throw mapped;
                waitBeforeRetry(mapped.retryAfterSeconds());
            } catch (RestClientException exception) {
                SearchEngineRequestException mapped = SearchEngineRequestException.fromTransport(exception)
                    .orElseThrow(() -> exception);
                if (attempt == MAX_PROGRESSIVE_ATTEMPTS) throw mapped;
                waitBeforeRetry(DEFAULT_RETRY_DELAY.toSeconds());
            }
        }
        throw new IllegalStateException("Progressive search retry loop ended unexpectedly.");
    }

    private void waitBeforeRetry(long retryAfterSeconds) {
        Duration delay = retryAfterSeconds < 0
            ? DEFAULT_RETRY_DELAY
            : Duration.ofSeconds(retryAfterSeconds);
        try {
            Thread.sleep(delay.toMillis());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw SearchEngineRequestException.timeout(
                new IllegalStateException("Progressive search retry was interrupted.", exception)
            );
        }
    }

    private String idempotencyKey(String requestId, String stage) {
        if (requestId == null || requestId.isBlank()) {
            throw new IllegalArgumentException("Search request id is required for idempotency.");
        }
        return "chart-search:%s:%s".formatted(requestId, stage);
    }

    private RuntimeException translate(RestClientException exception) {
        if (exception instanceof RestClientResponseException responseException)
            return SearchEngineRequestException.from(responseException, objectMapper);
        return SearchEngineRequestException.fromTransport(exception)
            .map(RuntimeException.class::cast)
            .orElse(exception);
    }

    private SimpleClientHttpRequestFactory requestFactory(SearchEngineProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.connectTimeout());
        factory.setReadTimeout(properties.readTimeout());
        return factory;
    }

    private HttpEntity<String> jsonPart(SearchEngineSearchRequest request) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setContentDispositionFormData("request", null);
        try {
            return new HttpEntity<>(objectMapper.writeValueAsString(request), headers);
        } catch (JacksonException exception) {
            throw new IllegalStateException("Failed to serialize chart search engine request.", exception);
        }
    }

    private HttpEntity<ByteArrayResource> imagePart(
        String filename,
        StoredChatAttachmentContent imageContent
    ) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(imageContent.mimeType()));
        headers.setContentDispositionFormData("image", filename);
        ByteArrayResource resource = new NamedByteArrayResource(
            bytes(imageContent),
            filename
        );
        return new HttpEntity<>(resource, headers);
    }

    private byte[] bytes(StoredChatAttachmentContent imageContent) {
        try (InputStream input = imageContent.resource().getInputStream()) {
            return input.readAllBytes();
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to read chart search image attachment.", exception);
        }
    }

    private String filename(ChartSearchRequest request) {
        String originalFilename = request.getImageAttachment().getOriginalFilename();
        if (originalFilename != null && !originalFilename.isBlank()) {
            return originalFilename;
        }
        return "chart-search-%d.jpg".formatted(request.getId());
    }

    private static final class NamedByteArrayResource extends ByteArrayResource {

        private final String filename;

        private NamedByteArrayResource(byte[] byteArray, String filename) {
            super(byteArray);
            this.filename = filename;
        }

        @Override
        public String getFilename() {
            return filename;
        }
    }
}
