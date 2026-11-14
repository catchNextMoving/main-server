package wcwdfu.weasel.search.service

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.test.util.ReflectionTestUtils
import wcwdfu.weasel.chat.service.ChatApiException
import wcwdfu.weasel.search.infra.SearchEngineRegistryRepository
import wcwdfu.weasel.search.infra.SearchEngineRegistryRepository.EngineDefinition
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.domain.UserRole
import java.time.Instant
import java.util.function.Consumer

class SearchEngineAvailabilityServiceTest {
    private val repository: SearchEngineRegistryRepository =
        Mockito.mock<SearchEngineRegistryRepository>(SearchEngineRegistryRepository::class.java)
    private val service = SearchEngineAvailabilityService(repository)

    @BeforeEach
    fun defaultEngineIsReady() {
        org.mockito.kotlin.whenever(repository.defaultEngineId()).thenReturn("v1")
        org.mockito.kotlin.whenever(repository.findEnabled("v1"))
            .thenReturn(EngineDefinition("v1", "V1", true, 0, 0))
    }

    @Test
    fun inactiveDefaultIsRejectedForMemberAndGuestPaths() {
        org.mockito.kotlin.whenever(repository.defaultEngineId()).thenReturn("v2")
        org.mockito.kotlin.whenever(repository.findEnabled("v2"))
            .thenReturn(EngineDefinition("v2", "V2", true, 56, 55))

        Assertions.assertThatThrownBy(ThrowingCallable { service.resolve(user(UserRole.USER), null) })
            .isInstanceOfSatisfying<ChatApiException?>(
                ChatApiException::class.java,
                Consumer { error: ChatApiException ->
                    Assertions.assertThat(error.code).isEqualTo("CHAT_SEARCH_ENGINE_VERSION_UNAVAILABLE")
                })
        Assertions.assertThatThrownBy(ThrowingCallable { service.defaultEngineId() })
            .isInstanceOfSatisfying<ChatApiException?>(
                ChatApiException::class.java,
                Consumer { error: ChatApiException ->
                    Assertions.assertThat(error.code).isEqualTo("CHAT_SEARCH_ENGINE_VERSION_UNAVAILABLE")
                })
    }

    @Test
    fun omittedVersionResolvesToRegistryDefault() {
        org.mockito.kotlin.whenever(repository.defaultEngineId()).thenReturn("v1")
        Assertions.assertThat(service.resolve(user(UserRole.USER), null)).isEqualTo("v1")
    }

    @Test
    fun nonAdminCannotExplicitlySelectAnEngine() {
        org.mockito.kotlin.whenever(repository.defaultEngineId()).thenReturn("v1")
        Assertions.assertThatThrownBy(ThrowingCallable { service.resolve(user(UserRole.USER), "v1") })
            .isInstanceOf(ChatApiException::class.java)
            .satisfies({ exception: Throwable ->
                Assertions.assertThat((exception as ChatApiException).code)
                    .isEqualTo("CHAT_SEARCH_ENGINE_VERSION_FORBIDDEN")
            })
    }

    @Test
    fun adminCanSelectOnlyEnabledReadyAdminEngine() {
        val admin = user(UserRole.ADMIN)
        org.mockito.kotlin.whenever(repository.defaultEngineId()).thenReturn("v1")
        org.mockito.kotlin.whenever(repository.findEnabled("candidate")).thenReturn(
            EngineDefinition("candidate", "Candidate", true, 2, 1),
            EngineDefinition("candidate", "Candidate", true, 2, 2)
        )
        Assertions.assertThatThrownBy(ThrowingCallable { service.resolve(admin, "candidate") })
            .isInstanceOf(ChatApiException::class.java)
            .satisfies({ exception: Throwable ->
                Assertions.assertThat((exception as ChatApiException).code)
                    .isEqualTo("CHAT_SEARCH_ENGINE_VERSION_UNAVAILABLE")
            })
        Assertions.assertThat(service.resolve(admin, "candidate")).isEqualTo("candidate")
    }

    private fun user(role: UserRole?): UserAccount {
        val user = UserAccount(
            "google-sub", "user@example.com", true, "nickname", "User", null,
            Instant.parse("2026-09-19T00:00:00Z")
        )
        ReflectionTestUtils.setField(user, "role", role)
        return user
    }
}
