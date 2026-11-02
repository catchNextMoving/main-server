package wcwdfu.weasel.search.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.chat.service.ChatApiException;
import wcwdfu.weasel.search.infra.SearchEngineRegistryRepository;
import wcwdfu.weasel.search.infra.SearchEngineRegistryRepository.EngineDefinition;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.domain.UserRole;

class SearchEngineAvailabilityServiceTest {

    private final SearchEngineRegistryRepository repository = mock(SearchEngineRegistryRepository.class);
    private final SearchEngineAvailabilityService service = new SearchEngineAvailabilityService(repository);

    @BeforeEach
    void defaultEngineIsReady() {
        when(repository.defaultEngineId()).thenReturn("v1");
        when(repository.findEnabled("v1")).thenReturn(new EngineDefinition("v1", "V1", true, 0, 0));
    }

    @Test
    void inactiveDefaultIsRejectedForMemberAndGuestPaths() {
        when(repository.defaultEngineId()).thenReturn("v2");
        when(repository.findEnabled("v2")).thenReturn(new EngineDefinition("v2", "V2", true, 56, 55));

        assertThatThrownBy(() -> service.resolve(user(UserRole.USER), null))
            .isInstanceOfSatisfying(ChatApiException.class, error ->
                assertThat(error.getCode()).isEqualTo("CHAT_SEARCH_ENGINE_VERSION_UNAVAILABLE"));
        assertThatThrownBy(service::defaultEngineId)
            .isInstanceOfSatisfying(ChatApiException.class, error ->
                assertThat(error.getCode()).isEqualTo("CHAT_SEARCH_ENGINE_VERSION_UNAVAILABLE"));
    }

    @Test
    void omittedVersionResolvesToRegistryDefault() {
        when(repository.defaultEngineId()).thenReturn("v1");
        assertThat(service.resolve(user(UserRole.USER), null)).isEqualTo("v1");
    }

    @Test
    void nonAdminCannotExplicitlySelectAnEngine() {
        when(repository.defaultEngineId()).thenReturn("v1");
        assertThatThrownBy(() -> service.resolve(user(UserRole.USER), "v1"))
            .isInstanceOf(ChatApiException.class)
            .satisfies(exception -> assertThat(((ChatApiException) exception).getCode())
                .isEqualTo("CHAT_SEARCH_ENGINE_VERSION_FORBIDDEN"));
    }

    @Test
    void adminCanSelectOnlyEnabledReadyAdminEngine() {
        UserAccount admin = user(UserRole.ADMIN);
        when(repository.defaultEngineId()).thenReturn("v1");
        when(repository.findEnabled("candidate")).thenReturn(
            new EngineDefinition("candidate", "Candidate", true, 2, 1),
            new EngineDefinition("candidate", "Candidate", true, 2, 2)
        );
        assertThatThrownBy(() -> service.resolve(admin, "candidate"))
            .isInstanceOf(ChatApiException.class)
            .satisfies(exception -> assertThat(((ChatApiException) exception).getCode())
                .isEqualTo("CHAT_SEARCH_ENGINE_VERSION_UNAVAILABLE"));
        assertThat(service.resolve(admin, "candidate")).isEqualTo("candidate");
    }

    private UserAccount user(UserRole role) {
        UserAccount user = new UserAccount(
            "google-sub", "user@example.com", true, "nickname", "User", null,
            Instant.parse("2026-09-19T00:00:00Z")
        );
        ReflectionTestUtils.setField(user, "role", role);
        return user;
    }
}
