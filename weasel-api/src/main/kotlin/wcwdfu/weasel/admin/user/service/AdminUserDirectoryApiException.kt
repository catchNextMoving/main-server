package wcwdfu.weasel.admin.user.service

import org.springframework.http.HttpStatus

class AdminUserDirectoryApiException(val status: HttpStatus, val code: String?, message: String?) :
    RuntimeException(message) {
    val details: MutableMap<String, Any?>

    init { this.details = java.util.Map.of<String, Any?>() }
}
