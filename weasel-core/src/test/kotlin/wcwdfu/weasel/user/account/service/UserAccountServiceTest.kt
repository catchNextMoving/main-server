package wcwdfu.weasel.user.account.service

import java.util.Optional

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.stubbing.Answer
import org.springframework.test.util.ReflectionTestUtils
import wcwdfu.weasel.user.account.domain.DuplicateNicknameException
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.infra.UserAccountRepository
import wcwdfu.weasel.user.credit.domain.UserCreditWallet
import java.time.Instant
import java.util.*

class UserAccountServiceTest {
    private val repository: UserAccountRepository =
        Mockito.mock<UserAccountRepository>(UserAccountRepository::class.java)
    private val service = UserAccountService(repository)

    @Test
    fun createsGoogleUserWithEmailLocalPartAsDefaultNickname() {
        org.mockito.kotlin.whenever(repository.findByGoogleSub("google-sub"))
            .thenReturn(Optional.empty<UserAccount>())
        org.mockito.kotlin.whenever(repository.save<UserAccount>(org.mockito.kotlin.any<UserAccount>()))
            .thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })

        val user = service.upsertGoogleUser(
            "google-sub",
            "chart.trader@example.com",
            true,
            "Google Name",
            null
        )

        Assertions.assertThat(user.getNickname()).isEqualTo("chart.trader")
        Assertions.assertThat(user.name).isEqualTo("Google Name")
        Assertions.assertThat<UserCreditWallet?>(user.creditWallet).isNotNull()
    }

    @Test
    fun preservesServiceNicknameWhenGoogleProfileIsRefreshed() {
        val existing = UserAccount(
            "google-sub",
            "old@example.com",
            true,
            "custom-nickname",
            "Old Name",
            null,
            Instant.parse("2026-08-01T00:00:00Z")
        )
        org.mockito.kotlin.whenever(repository.findByGoogleSub("google-sub"))
            .thenReturn(Optional.of<UserAccount>(existing))

        val user = service.upsertGoogleUser(
            "google-sub",
            "new@example.com",
            true,
            "New Google Name",
            "https://example.com/new.png"
        )

        Assertions.assertThat(user.getNickname()).isEqualTo("custom-nickname")
        Assertions.assertThat(user.email).isEqualTo("new@example.com")
        Assertions.assertThat(user.name).isEqualTo("New Google Name")
    }

    @Test
    fun truncatesLongEmailLocalPartToFifteenCharacters() {
        org.mockito.kotlin.whenever(repository.findByGoogleSub("google-sub"))
            .thenReturn(Optional.empty<UserAccount>())
        org.mockito.kotlin.whenever(repository.save<UserAccount>(org.mockito.kotlin.any<UserAccount>()))
            .thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })

        val user = service.upsertGoogleUser(
            "google-sub",
            "12345678901234567890@example.com",
            true,
            "Google Name",
            null
        )

        Assertions.assertThat(user.getNickname()).isEqualTo("123456789012345")
    }

    @Test
    fun appendsSuffixWithinFifteenCharactersWhenDefaultNicknameAlreadyExists() {
        org.mockito.kotlin.whenever(repository.findByGoogleSub("google-sub"))
            .thenReturn(Optional.empty<UserAccount>())
        org.mockito.kotlin.whenever(repository.existsByNicknameIgnoreCase("123456789012345")).thenReturn(true)
        org.mockito.kotlin.whenever(repository.existsByNicknameIgnoreCase("1234567890123-2")).thenReturn(false)
        org.mockito.kotlin.whenever(repository.save<UserAccount>(org.mockito.kotlin.any<UserAccount>()))
            .thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })

        val user = service.upsertGoogleUser(
            "google-sub",
            "12345678901234567890@example.com",
            true,
            "Google Name",
            null
        )

        Assertions.assertThat(user.getNickname()).isEqualTo("1234567890123-2")
    }

    @Test
    fun rejectsCaseInsensitiveDuplicateNickname() {
        val user = UserAccount(
            "google-sub",
            "user@example.com",
            true,
            "Current",
            "Google Name",
            null,
            Instant.parse("2026-08-01T00:00:00Z")
        )
        ReflectionTestUtils.setField(user, "id", 1L)
        org.mockito.kotlin.whenever(repository.existsByNicknameIgnoreCaseAndIdNot("Chart Master", 1L)).thenReturn(true)

        Assertions.assertThatThrownBy(ThrowingCallable {
            service.changeNickname(
                user,
                "Chart Master",
                Instant.parse("2026-08-26T00:00:00Z")
            )
        }).isInstanceOf(DuplicateNicknameException::class.java)

        Assertions.assertThat(user.getNickname()).isEqualTo("Current")
    }

    @Test
    fun changesAvailableNicknameAndFlushesUniqueConstraint() {
        val user = UserAccount(
            "google-sub",
            "user@example.com",
            true,
            "Current",
            "Google Name",
            null,
            Instant.parse("2026-08-01T00:00:00Z")
        )
        ReflectionTestUtils.setField(user, "id", 1L)

        service.changeNickname(user, "Available", Instant.parse("2026-08-26T00:00:00Z"))

        Assertions.assertThat(user.getNickname()).isEqualTo("Available")
        Mockito.verify<UserAccountRepository>(repository).flush()
    }
}
