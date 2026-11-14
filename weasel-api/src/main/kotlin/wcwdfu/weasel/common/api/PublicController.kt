package wcwdfu.weasel.common.api

import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/public")
class PublicController {
    @GetMapping("/ping")
    fun ping(): MutableMap<String, String> { return java.util.Map.of<String, String>("status", "ok") }
}
