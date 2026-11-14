package wcwdfu.weasel.community.service

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.springframework.test.util.ReflectionTestUtils
import tools.jackson.databind.json.JsonMapper
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.domain.UserRole
import java.time.Instant

class CommunityActorJsonContractTest {
    @ParameterizedTest
    @EnumSource(value = UserRole::class, names = ["USER", "ADMIN"])
    fun helperSerializationPreservesAdminPropertyName(role: UserRole) {
        val user = UserAccount("subject", "user@example.com", true, "user", "User", null, Instant.now())
        ReflectionTestUtils.setField(user, "role", role)
        for (mapper in listOf(JsonMapper.builder().build(), JsonMapper.builder().findAndAddModules().build())) {
            val json = mapper.readTree(mapper.writeValueAsString(CommunityActor(user)))
            assertThat(json.has("admin")).isTrue()
            assertThat(json.path("admin").asBoolean()).isEqualTo(role == UserRole.ADMIN)
            assertThat(json.has("isAdmin")).isFalse()
        }
    }
}
