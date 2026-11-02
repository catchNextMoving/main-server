package wcwdfu.weasel.search.service;

import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import wcwdfu.weasel.chat.service.ChatApiException;
import wcwdfu.weasel.search.infra.SearchEngineRegistryRepository;
import wcwdfu.weasel.search.infra.SearchEngineRegistryRepository.EngineDefinition;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.domain.UserRole;

@Service
public class SearchEngineAvailabilityService {

    private final SearchEngineRegistryRepository registryRepository;

    public SearchEngineAvailabilityService(SearchEngineRegistryRepository registryRepository) {
        this.registryRepository = registryRepository;
    }

    public String resolve(UserAccount user, String requestedEngineId) {
        if (requestedEngineId == null) return defaultEngineId();
        if (user.getRole() != UserRole.ADMIN) {
            throw new ChatApiException(
                HttpStatus.FORBIDDEN,
                "CHAT_SEARCH_ENGINE_VERSION_FORBIDDEN",
                "Only administrators can select a search engine version.",
                Map.of("searchEngineVersion", requestedEngineId)
            );
        }
        EngineDefinition definition = registryRepository.findEnabled(requestedEngineId);
        if (definition == null || !definition.adminSelectable() || !definition.ready()) {
            throw new ChatApiException(
                HttpStatus.CONFLICT,
                "CHAT_SEARCH_ENGINE_VERSION_UNAVAILABLE",
                "The selected search engine version is not active.",
                Map.of("searchEngineVersion", requestedEngineId)
            );
        }
        return definition.engineId();
    }

    public String defaultEngineId() {
        String engineId = registryRepository.defaultEngineId();
        EngineDefinition definition = registryRepository.findEnabled(engineId);
        if (definition == null || !definition.ready()) {
            throw new ChatApiException(HttpStatus.CONFLICT, "CHAT_SEARCH_ENGINE_VERSION_UNAVAILABLE",
                "The default search engine is not active.", Map.of("searchEngineVersion", engineId));
        }
        return engineId;
    }

    public List<EngineDefinition> selectableEngines(UserAccount user) {
        String defaultEngineId = defaultEngineId();
        return registryRepository.findSelectable().stream()
            .filter(engine -> engine.engineId().equals(defaultEngineId)
                || user.getRole() == UserRole.ADMIN && engine.adminSelectable())
            .toList();
    }
}
