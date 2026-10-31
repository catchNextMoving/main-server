package wcwdfu.weasel.search.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import org.springframework.web.util.WebUtils;
import wcwdfu.weasel.chat.service.ChatApiException;
import wcwdfu.weasel.search.api.response.GuestChartSearchResponse;
import wcwdfu.weasel.search.config.GuestSearchProperties;
import wcwdfu.weasel.search.service.GuestChartSearchService;
import wcwdfu.weasel.search.service.GuestSearchIdentity;

@RestController
@RequestMapping("/api/v1/public/chart-search")
public class GuestChartSearchController {
    private final GuestChartSearchService search;
    private final GuestSearchIdentity identity;
    private final GuestSearchProperties properties;

    public GuestChartSearchController(GuestChartSearchService search, GuestSearchIdentity identity, GuestSearchProperties properties) {
        this.search = search;
        this.identity = identity;
        this.properties = properties;
    }

    @GetMapping("/session")
    public SessionResponse session(HttpServletRequest request, HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        identity.initialize(request, response);
        return new SessionResponse(properties.cookieMaxRequests(), properties.ipMaxRequests(), properties.windowSeconds(),
            properties.timeoutSeconds(), properties.maxImageBytes(), properties.maxPixelCount());
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public GuestChartSearchResponse search(@RequestPart("image") MultipartFile image,
        HttpServletRequest request, HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        var multipart = WebUtils.getNativeRequest(request, MultipartHttpServletRequest.class);
        if (multipart == null || multipart.getMultiFileMap().values().stream().mapToInt(List::size).sum() != 1) {
            throw new ChatApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Upload exactly one image.", Map.of());
        }
        return search.search(identity.resolve(request), image);
    }

    public record SessionResponse(int cookieMaxRequests, int ipMaxRequests, long windowSeconds,
        long timeoutSeconds, long maxImageBytes, long maxPixelCount) { }
}
