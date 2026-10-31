package wcwdfu.weasel.search.service;

import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletRequestWrapper;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.security.web.util.matcher.IpAddressMatcher;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.chat.service.ChatApiException;
import wcwdfu.weasel.search.config.GuestSearchProperties;

@Component
public class GuestSearchIdentity {
    public static final String COOKIE_NAME = "WEASEL_GUEST";
    private final GuestSearchProperties properties;
    private final List<IpAddressMatcher> trustedProxies;

    public GuestSearchIdentity(GuestSearchProperties properties) {
        this.properties = properties;
        this.trustedProxies = properties.trustedProxyCidrs().stream().map(IpAddressMatcher::new).toList();
    }

    public void initialize(HttpServletRequest request, HttpServletResponse response) {
        if (cookieId(request) != null) return;
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(COOKIE_NAME, UUID.randomUUID().toString())
            .httpOnly(true).secure(properties.secureCookie()).sameSite("Lax").path("/")
            .maxAge(86400).build().toString());
    }

    public Identity resolve(HttpServletRequest request) {
        String cookie = cookieId(request);
        if (cookie == null) {
            throw new ChatApiException(HttpStatus.BAD_REQUEST, "GUEST_SEARCH_SESSION_REQUIRED",
                "Initialize the guest search session before searching.", Map.of());
        }
        return new Identity(cookie, hash(clientIp(request)));
    }

    private String cookieId(HttpServletRequest request) {
        if (request.getCookies() == null) return null;
        String id = null;
        for (Cookie cookie : request.getCookies()) {
            if (!COOKIE_NAME.equals(cookie.getName())) continue;
            if (id != null) return null;
            try {
                String value = cookie.getValue();
                if (value == null) return null;
                if (!UUID.fromString(value).toString().equals(value)) return null;
                id = value;
            } catch (IllegalArgumentException exception) {
                return null;
            }
        }
        return id;
    }

    String clientIp(HttpServletRequest request) {
        // Framework forwarded-header wrappers must not hide the actual network peer from this trust check.
        ServletRequest original = request;
        while (original instanceof ServletRequestWrapper wrapper) original = wrapper.getRequest();
        String peer = numericIp(original.getRemoteAddr());
        if (!trusted(peer)) return peer;
        String forwarded = original instanceof HttpServletRequest http ? http.getHeader("X-Forwarded-For") : null;
        if (forwarded == null || forwarded.isBlank()) return peer;
        if (forwarded.length() > 2048) throw invalidIp();
        String[] chain = forwarded.split(",", -1);
        for (int index = chain.length - 1; index >= 0 && trusted(peer); index--) peer = numericIp(chain[index].trim());
        return peer;
    }

    private boolean trusted(String address) { return trustedProxies.stream().anyMatch(proxy -> proxy.matches(address)); }

    private String numericIp(String address) {
        if (address == null || !(address.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")
            || address.contains(":") && address.matches("[0-9a-fA-F:.]+"))) {
            throw invalidIp();
        }
        try {
            return InetAddress.getByName(address).getHostAddress();
        } catch (Exception exception) {
            throw invalidIp();
        }
    }

    private ChatApiException invalidIp() {
        return new ChatApiException(HttpStatus.BAD_REQUEST, "GUEST_SEARCH_INVALID_CLIENT_ADDRESS",
            "Client address is invalid.", Map.of());
    }

    private String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    public record Identity(String cookieId, String ipHash) { }
}
