package wcwdfu.weasel.search.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.search.infra.SearchEngineRegistryRepository.EngineDefinition;
import wcwdfu.weasel.search.service.ChartSearchQueryService;
import wcwdfu.weasel.search.service.ChartSearchStreamService;
import wcwdfu.weasel.search.service.SearchEngineAvailabilityService;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.domain.UserRole;
import wcwdfu.weasel.user.account.service.UserAccountService;

class ChartSearchEngineVersionControllerTest {

    private final UserAccountService userAccountService = mock(UserAccountService.class);
    private final SearchEngineAvailabilityService availabilityService = mock(SearchEngineAvailabilityService.class);
    private final ChartSearchController controller = new ChartSearchController(
        mock(ChartSearchQueryService.class), mock(ChartSearchStreamService.class),
        userAccountService, availabilityService
    );

    @Test
    void responseUsesRegistryCatalogWithoutHardCodedExperimentalIds() {
        UserAccount admin = user(UserRole.ADMIN);
        when(userAccountService.getByGoogleSubOrThrow("sub")).thenReturn(admin);
        when(availabilityService.defaultEngineId()).thenReturn("v1");
        when(availabilityService.selectableEngines(admin)).thenReturn(List.of(
            new EngineDefinition("v1", "Search V1", false, 0, 0),
            new EngineDefinition("candidate", "Candidate", true, 2, 1)
        ));

        var response = controller.engineVersions(principal());

        assertThat(response.defaultVersion()).isEqualTo("v1");
        assertThat(response.versions()).extracting("version", "displayName", "selectable")
            .containsExactly(
                org.assertj.core.groups.Tuple.tuple("v1", "Search V1", true),
                org.assertj.core.groups.Tuple.tuple("candidate", "Candidate", false)
            );
    }

    private DefaultOAuth2User principal() {
        return new DefaultOAuth2User(
            List.of(new SimpleGrantedAuthority("ROLE_USER")), Map.of("sub", "sub"), "sub"
        );
    }

    private UserAccount user(UserRole role) {
        UserAccount user = new UserAccount(
            "sub", "user@example.com", true, "nickname", "User", null,
            Instant.parse("2026-09-19T00:00:00Z")
        );
        ReflectionTestUtils.setField(user, "role", role);
        return user;
    }
}
