package wcwdfu.weasel.admin.batch.service

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.oauth2.core.user.DefaultOAuth2User
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.test.util.ReflectionTestUtils
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.domain.UserRole
import wcwdfu.weasel.user.account.service.UserAccountService
import java.time.Instant
import java.util.function.Consumer

class AdminActorResolverTest {
    private val userAccountService: UserAccountService =
        Mockito.mock<UserAccountService>(UserAccountService::class.java)
    private val resolver = AdminActorResolver(userAccountService)

    @Test
    fun requiresDatabaseAdminRoleInsteadOfTrustingSessionAuthorities() {
        val user = user()
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user)

        Assertions.assertThatThrownBy(ThrowingCallable { resolver.requireAdmin(principal("ROLE_ADMIN")) })
            .isInstanceOfSatisfying<AdminBatchApiException?>(
                AdminBatchApiException::class.java,
                Consumer { exception: AdminBatchApiException ->
                    Assertions.assertThat(exception.status.value()).isEqualTo(403)
                    Assertions.assertThat(exception.code).isEqualTo("ADMIN_PERMISSION_REQUIRED")
                })
    }

    @Test
    fun acceptsAdminRoleEvenWhenExistingSessionHasOnlyUserAuthority() {
        val user = user()
        ReflectionTestUtils.setField(user, "role", UserRole.ADMIN)
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user)

        Assertions.assertThat<UserAccount?>(resolver.requireAdmin(principal("ROLE_USER"))).isSameAs(user)
    }

    private fun principal(authority: String): OAuth2User {
        return DefaultOAuth2User(
            java.util.List.of<SimpleGrantedAuthority>(SimpleGrantedAuthority(authority)),
            java.util.Map.of<String, Any?>("sub", "google-sub"),
            "sub"
        )
    }

    private fun user(): UserAccount {
        return UserAccount(
            "google-sub",
            "admin@example.com",
            true,
            "Admin",
            "Admin",
            null,
            Instant.parse("2026-08-15T00:00:00Z")
        )
    }
}
