package wcwdfu.weasel.search.config

import java.util.UUID

import org.springframework.stereotype.Component
import java.util.*

@Component
class ChartSearchExecutionIdentity {
    private val ownerId: String? = UUID.randomUUID().toString()

    fun ownerId(): String? { return ownerId }
}
