package wcwdfu.weasel.search.api

import org.assertj.core.api.Assertions
import org.assertj.core.groups.Tuple
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.oauth2.core.user.DefaultOAuth2User
import org.springframework.test.util.ReflectionTestUtils
import wcwdfu.weasel.search.api.response.ChartSearchEngineVersionsResponse.EngineVersion
import wcwdfu.weasel.search.infra.SearchEngineRegistryRepository.EngineDefinition
import wcwdfu.weasel.search.service.ChartSearchQueryService
import wcwdfu.weasel.search.service.ChartSearchStreamService
import wcwdfu.weasel.search.service.SearchEngineAvailabilityService
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.domain.UserRole
import wcwdfu.weasel.user.account.service.UserAccountService
import java.time.Instant

class ChartSearchEngineVersionControllerTest {
    private val userAccountService: UserAccountService =
        Mockito.mock<UserAccountService>(UserAccountService::class.java)
    private val availabilityService: SearchEngineAvailabilityService =
        Mockito.mock<SearchEngineAvailabilityService>(SearchEngineAvailabilityService::class.java)
    private val controller = ChartSearchController(
        Mockito.mock<ChartSearchQueryService>(ChartSearchQueryService::class.java),
        Mockito.mock<ChartSearchStreamService>(ChartSearchStreamService::class.java),
        userAccountService,
        availabilityService
    )

    @Test
    fun responseUsesRegistryCatalogWithoutHardCodedExperimentalIds() {
        val admin = user(UserRole.ADMIN)
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("sub")).thenReturn(admin)
        org.mockito.kotlin.whenever(availabilityService.defaultEngineId()).thenReturn("v1")
        org.mockito.kotlin.whenever(availabilityService.selectableEngines(admin)).thenReturn(
            java.util.List.of<EngineDefinition>(
                EngineDefinition("v1", "Search V1", false, 0, 0),
                EngineDefinition("candidate", "Candidate", true, 2, 1)
            )
        )

        val response = controller.engineVersions(principal())

        Assertions.assertThat(response.defaultVersion).isEqualTo("v1")
        Assertions.assertThat<EngineVersion?>(response.versions).extracting("version", "displayName", "selectable")
            .containsExactly(
                Tuple.tuple("v1", "Search V1", true),
                Tuple.tuple("candidate", "Candidate", false)
            )
    }

    private fun principal(): DefaultOAuth2User {
        return DefaultOAuth2User(
            java.util.List.of<SimpleGrantedAuthority>(SimpleGrantedAuthority("ROLE_USER")),
            java.util.Map.of<String, Any?>("sub", "sub"),
            "sub"
        )
    }

    private fun user(role: UserRole?): UserAccount {
        val user = UserAccount(
            "sub", "user@example.com", true, "nickname", "User", null,
            Instant.parse("2026-09-19T00:00:00Z")
        )
        ReflectionTestUtils.setField(user, "role", role)
        return user
    }
}
