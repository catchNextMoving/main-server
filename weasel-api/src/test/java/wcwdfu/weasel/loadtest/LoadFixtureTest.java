package wcwdfu.weasel.loadtest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.redis.serializer.JdkSerializationRedisSerializer;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.session.MapSession;
import org.springframework.session.SessionRepository;

class LoadFixtureTest {
    @Test
    void roundTripsTheSamePrincipalTypeUsedByAuthenticatedControllers() {
        var serializer = new JdkSerializationRedisSerializer();
        var restored = (SecurityContext) serializer.deserialize(serializer.serialize(
            LoadFixture.securityContext("loadtest:fixture-01:1", "test@example.invalid")));
        assertThat(restored.getAuthentication().isAuthenticated()).isTrue();
        var principal = (OAuth2User) restored.getAuthentication().getPrincipal();
        assertThat(principal.<String>getAttribute("sub")).isEqualTo("loadtest:fixture-01:1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "abc", "../production", "REAL_ACCOUNT", "test*all", "test%query"})
    void rejectsUnsafeRunIds(String runId) {
        assertThatThrownBy(() -> LoadFixture.validate(runId, 4)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 65, 10000})
    void boundsAccountCreation(int count) {
        assertThatThrownBy(() -> LoadFixture.validate("fixture-01", count)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void validatesExactRunAndUniqueIdentitiesBeforeRevokingAnything() {
        String sessionId = UUID.randomUUID().toString();
        var account = new LoadFixture.Account(123, "loadtest:fixture-01:1", sessionId, LoadFixture.cookie(sessionId));
        var manifest = new LoadFixture.Manifest("fixture-01", "FREE", List.of(account));
        LoadFixture.validateManifest(manifest, "fixture-01", 1);
        assertThatThrownBy(() -> LoadFixture.validateManifest(manifest, "fixture-02", 1))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> LoadFixture.validateManifest(
            new LoadFixture.Manifest("fixture-01", "FREE", List.of(account, account)), "fixture-01", 2))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void refusesToRevokeAnySessionWhenOneIdentityDoesNotMatch() {
        SessionRepository<MapSession> repository = org.mockito.Mockito.mock(SessionRepository.class);
        MapSession first = new MapSession();
        first.setAttribute("SPRING_SECURITY_CONTEXT", LoadFixture.securityContext("loadtest:fixture-01:1", "a@example.invalid"));
        MapSession unrelated = new MapSession();
        unrelated.setAttribute("SPRING_SECURITY_CONTEXT", LoadFixture.securityContext("unrelated-user", "b@example.invalid"));
        org.mockito.Mockito.when(repository.findById(first.getId())).thenReturn(first);
        org.mockito.Mockito.when(repository.findById(unrelated.getId())).thenReturn(unrelated);
        var manifest = new LoadFixture.Manifest("fixture-01", "FREE", List.of(
            new LoadFixture.Account(1, "loadtest:fixture-01:1", first.getId(), LoadFixture.cookie(first.getId())),
            new LoadFixture.Account(2, "loadtest:fixture-01:2", unrelated.getId(), LoadFixture.cookie(unrelated.getId()))));
        assertThatThrownBy(() -> LoadFixture.revoke(manifest, repository)).isInstanceOf(IllegalArgumentException.class);
        org.mockito.Mockito.verify(repository, org.mockito.Mockito.never()).deleteById(org.mockito.ArgumentMatchers.anyString());
    }
}
