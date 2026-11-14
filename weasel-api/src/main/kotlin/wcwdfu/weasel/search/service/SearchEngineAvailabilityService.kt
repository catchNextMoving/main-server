package wcwdfu.weasel.search.service

import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import wcwdfu.weasel.chat.service.ChatApiException
import wcwdfu.weasel.search.infra.SearchEngineRegistryRepository
import wcwdfu.weasel.search.infra.SearchEngineRegistryRepository.EngineDefinition
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.domain.UserRole

@Service
class SearchEngineAvailabilityService(private val registryRepository: SearchEngineRegistryRepository) {
    fun resolve(user: UserAccount, requestedEngineId: String?): String? {
        if (requestedEngineId == null) return defaultEngineId()
        if (user.role != UserRole.ADMIN) {
            throw ChatApiException(
                HttpStatus.FORBIDDEN,
                "CHAT_SEARCH_ENGINE_VERSION_FORBIDDEN",
                "Only administrators can select a search engine version.",
                java.util.Map.of<String, Any?>("searchEngineVersion", requestedEngineId)
            )
        }
        val definition = registryRepository.findEnabled(requestedEngineId)
        if (definition == null || !definition.adminSelectable || !definition.ready()) {
            throw ChatApiException(
                HttpStatus.CONFLICT,
                "CHAT_SEARCH_ENGINE_VERSION_UNAVAILABLE",
                "The selected search engine version is not active.",
                java.util.Map.of<String, Any?>("searchEngineVersion", requestedEngineId)
            )
        }
        return definition.engineId
    }

    fun defaultEngineId(): String {
        val engineId = registryRepository.defaultEngineId()
        val definition = registryRepository.findEnabled(engineId)
        if (definition == null || !definition.ready()) {
            throw ChatApiException(
                HttpStatus.CONFLICT, "CHAT_SEARCH_ENGINE_VERSION_UNAVAILABLE",
                "The default search engine is not active.", java.util.Map.of<String, Any?>("searchEngineVersion", engineId)
            )
        }
        return requireNotNull(engineId)
    }

    fun selectableEngines(user: UserAccount): MutableList<EngineDefinition> {
        val defaultEngineId = defaultEngineId()
        return registryRepository.findSelectable().stream()
            .filter { engine: EngineDefinition ->
                engine.engineId == defaultEngineId
                        || user.role == UserRole.ADMIN && engine.adminSelectable
            }
            .toList()
    }
}
