package wcwdfu.weasel.search.service

import wcwdfu.weasel.common.text.isJavaBlank

import java.util.HexFormat
import java.util.UUID

import jakarta.servlet.ServletRequest
import jakarta.servlet.ServletRequestWrapper
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseCookie
import org.springframework.security.web.util.matcher.IpAddressMatcher
import org.springframework.stereotype.Component
import wcwdfu.weasel.chat.service.ChatApiException
import wcwdfu.weasel.search.config.GuestSearchProperties
import java.net.InetAddress
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException
import java.util.*

@Component
class GuestSearchIdentity(private val properties: GuestSearchProperties) {
    private val trustedProxies: MutableList<IpAddressMatcher>

    init {
        this.trustedProxies = properties.trustedProxyCidrs().stream()
            .map<IpAddressMatcher> { ipAddress: String -> IpAddressMatcher(ipAddress) }.toList()
    }

    fun initialize(request: HttpServletRequest, response: HttpServletResponse) {
        if (cookieId(request) != null) return
        response.addHeader(
            HttpHeaders.SET_COOKIE, ResponseCookie.from(COOKIE_NAME, UUID.randomUUID().toString())
                .httpOnly(true).secure(properties.secureCookie).sameSite("Lax").path("/")
                .maxAge(86400).build().toString()
        )
    }

    fun resolve(request: HttpServletRequest): Identity {
        val cookie = cookieId(request)
        if (cookie == null) {
            throw ChatApiException(
                HttpStatus.BAD_REQUEST, "GUEST_SEARCH_SESSION_REQUIRED",
                "Initialize the guest search session before searching.", java.util.Map.of<String, Any?>()
            )
        }
        return Identity(cookie, hash(clientIp(request)))
    }

    private fun cookieId(request: HttpServletRequest): String? {
        if (request.getCookies() == null) return null
        var id: String? = null
        for (cookie in request.getCookies()) {
            if (COOKIE_NAME != cookie.getName()) continue
            if (id != null) return null
            try {
                val value = cookie.getValue()
                if (value == null) return null
                if (UUID.fromString(value).toString() != value) return null
                id = value
            } catch (exception: IllegalArgumentException) {
                return null
            }
        }
        return id
    }

    fun clientIp(request: HttpServletRequest): String {
        // Framework forwarded-header wrappers must not hide the actual network peer from this trust check.
        var original: ServletRequest = request
        while (original is ServletRequestWrapper) original = original.getRequest()
        var peer = numericIp(original.getRemoteAddr())
        if (!trusted(peer)) return peer
        val forwarded = if (original is HttpServletRequest) original.getHeader("X-Forwarded-For") else null
        if (forwarded == null || forwarded.isJavaBlank()) return peer
        if (forwarded.length > 2048) throw invalidIp()
        val chain: Array<String?> = forwarded.split(",".toRegex()).toTypedArray()
        var index = chain.size - 1
        while (index >= 0 && trusted(peer)) {
            peer = numericIp(chain[index]!!.trim { it <= ' ' })
            index--
        }
        return peer
    }

    private fun trusted(address: String): Boolean {
        return trustedProxies.stream().anyMatch { proxy: IpAddressMatcher -> proxy.matches(address) }
    }

    private fun numericIp(address: String?): String {
        if (address == null || !(address.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}".toRegex())
                    || address.contains(":") && address.matches("[0-9a-fA-F:.]+".toRegex()))
        ) { throw invalidIp() }
        try { return InetAddress.getByName(address).getHostAddress() } catch (exception: Exception) {
            throw invalidIp()
        }
    }

    private fun invalidIp(): ChatApiException {
        return ChatApiException(
            HttpStatus.BAD_REQUEST, "GUEST_SEARCH_INVALID_CLIENT_ADDRESS",
            "Client address is invalid.", java.util.Map.of<String, Any?>()
        )
    }

    private fun hash(value: String): String? {
        try {
            return HexFormat.of()
                .formatHex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray(StandardCharsets.UTF_8)))
        } catch (exception: NoSuchAlgorithmException) {
            throw IllegalStateException(exception)
        }
    }

    @kotlin.jvm.JvmRecord
    data class Identity(val cookieId: String?, val ipHash: String?)
    companion object { const val COOKIE_NAME: String = "WEASEL_GUEST" }
}
