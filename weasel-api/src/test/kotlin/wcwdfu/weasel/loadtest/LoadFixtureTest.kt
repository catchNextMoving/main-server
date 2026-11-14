package wcwdfu.weasel.loadtest

import java.util.UUID

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.springframework.data.redis.serializer.JdkSerializationRedisSerializer
import org.springframework.security.core.context.SecurityContext
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.session.MapSession
import org.springframework.session.SessionRepository
import java.util.*

class LoadFixtureTest {
    @Test
    fun roundTripsTheSamePrincipalTypeUsedByAuthenticatedControllers() {
        val serializer = JdkSerializationRedisSerializer()
        val restored = serializer.deserialize(
            serializer.serialize(
                LoadFixture.securityContext("loadtest:fixture-01:1", "test@example.invalid")
            )
        ) as SecurityContext?
        Assertions.assertThat(restored!!.getAuthentication()!!.isAuthenticated()).isTrue()
        val principal = restored.getAuthentication()!!.getPrincipal() as OAuth2User?
        Assertions.assertThat(principal!!.getAttribute<String>("sub")).isEqualTo("loadtest:fixture-01:1")
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "abc", "../production", "REAL_ACCOUNT", "test*all", "test%query"])
    fun rejectsUnsafeRunIds(runId: String) {
        Assertions.assertThatThrownBy(ThrowingCallable { LoadFixture.validate(runId, 4) })
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @ParameterizedTest
    @ValueSource(ints = [-1, 0, 65, 10000])
    fun boundsAccountCreation(count: Int) {
        Assertions.assertThatThrownBy(ThrowingCallable { LoadFixture.validate("fixture-01", count) })
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun validatesExactRunAndUniqueIdentitiesBeforeRevokingAnything() {
        val sessionId = UUID.randomUUID().toString()
        val account = LoadFixture.Account(123, "loadtest:fixture-01:1", sessionId, LoadFixture.cookie(sessionId))
        val manifest = LoadFixture.Manifest("fixture-01", "FREE", java.util.List.of<LoadFixture.Account>(account))
        LoadFixture.validateManifest(manifest, "fixture-01", 1)
        Assertions.assertThatThrownBy(ThrowingCallable { LoadFixture.validateManifest(manifest, "fixture-02", 1) })
            .isInstanceOf(IllegalArgumentException::class.java)
        Assertions.assertThatThrownBy(ThrowingCallable {
            LoadFixture.validateManifest(
                LoadFixture.Manifest("fixture-01", "FREE", java.util.List.of<LoadFixture.Account>(account, account)),
                "fixture-01",
                2
            )
        })
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun refusesToRevokeAnySessionWhenOneIdentityDoesNotMatch() {
        val repository: SessionRepository<MapSession> =
            org.mockito.kotlin.mock<SessionRepository<MapSession>>()
        val first = MapSession()
        first.setAttribute(
            "SPRING_SECURITY_CONTEXT",
            LoadFixture.securityContext("loadtest:fixture-01:1", "a@example.invalid")
        )
        val unrelated = MapSession()
        unrelated.setAttribute(
            "SPRING_SECURITY_CONTEXT",
            LoadFixture.securityContext("unrelated-user", "b@example.invalid")
        )
        org.mockito.kotlin.whenever(repository.findById(first.getId())).thenReturn(first)
        org.mockito.kotlin.whenever(repository.findById(unrelated.getId())).thenReturn(unrelated)
        val manifest = LoadFixture.Manifest(
            "fixture-01", "FREE", java.util.List.of<LoadFixture.Account>(
                LoadFixture.Account(1, "loadtest:fixture-01:1", first.getId(), LoadFixture.cookie(first.getId())),
                LoadFixture.Account(
                    2,
                    "loadtest:fixture-01:2",
                    unrelated.getId(),
                    LoadFixture.cookie(unrelated.getId())
                )
            )
        )
        Assertions.assertThatThrownBy(ThrowingCallable { LoadFixture.revoke<MapSession>(manifest, repository) })
            .isInstanceOf(IllegalArgumentException::class.java)
        Mockito.verify<SessionRepository<MapSession>?>(repository, Mockito.never())
            .deleteById(ArgumentMatchers.anyString())
    }
}
