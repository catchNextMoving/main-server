package wcwdfu.weasel.search.infra;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.RestClient;
import wcwdfu.weasel.chat.storage.StoredChatAttachmentContent;
import wcwdfu.weasel.search.config.SearchEngineProperties;
import wcwdfu.weasel.search.domain.ChartSearchRequest;

@Component
public class SearchEngineClient {

    private final RestClient restClient;
    private final SearchEngineProperties properties;
    private final ObjectMapper objectMapper;

    public SearchEngineClient(SearchEngineProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.restClient = RestClient.builder()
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
        return multipartSearch("/api/v1/searches/input-pattern", request, imageFilename, imageContent);
    }

    public SearchEngineSearchResponse results(SearchEngineResultsRequest request) {
        try {
            return restClient.post()
                .uri("/api/v1/searches/results")
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .body(SearchEngineSearchResponse.class);
        } catch (RestClientResponseException exception) {
            throw SearchEngineRequestException.from(exception);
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
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("request", jsonPart(request));
        body.add("image", imagePart(imageFilename, imageContent));

        try {
            return restClient.post()
                .uri(uri)
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(body)
                .retrieve()
                .body(SearchEngineSearchResponse.class);
        } catch (RestClientResponseException exception) {
            throw SearchEngineRequestException.from(exception);
        }
    }

    private SimpleClientHttpRequestFactory requestFactory(SearchEngineProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setReadTimeout((int) properties.timeout().toMillis());
        return factory;
    }

    private HttpEntity<String> jsonPart(SearchEngineSearchRequest request) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setContentDispositionFormData("request", null);
        try {
            return new HttpEntity<>(objectMapper.writeValueAsString(request), headers);
        } catch (JsonProcessingException exception) {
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
        try {
            return imageContent.resource().getInputStream().readAllBytes();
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
