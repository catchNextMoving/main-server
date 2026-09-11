package wcwdfu.weasel.search.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import wcwdfu.weasel.chat.service.ChatApiException;
import wcwdfu.weasel.search.config.ChartSearchStreamConnectionProperties;
import wcwdfu.weasel.search.service.ChartSearchStreamConnectionRegistry.Lease;

class ChartSearchStreamConnectionRegistryTest {

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final ChartSearchStreamConnectionRegistry registry = new ChartSearchStreamConnectionRegistry(
        redis, new ChartSearchStreamConnectionProperties(4, 60000, "test", 15000)
    );

    @Test
    void redisFailureRejectsNewConnectionsAndStopsRenewalWithoutBlockingCleanup() {
        when(redis.execute(any(), anyList(), any(Object[].class)))
            .thenThrow(new DataAccessResourceFailureException("Redis unavailable"));
        Lease lease = new Lease(1L, UUID.randomUUID(), UUID.randomUUID());

        assertThatThrownBy(() -> registry.acquire(1L, null))
            .isInstanceOfSatisfying(ChatApiException.class, exception -> {
                assertThat(exception.getStatus().value()).isEqualTo(503);
                assertThat(exception.getCode()).isEqualTo("SSE_CONNECTION_REGISTRY_UNAVAILABLE");
            });
        assertThat(registry.renew(lease)).isFalse();
        assertThatCode(() -> registry.release(lease)).doesNotThrowAnyException();
    }

    @Test
    void missingRedisResultCannotSilentlyAdmitAnUntrackedConnection() {
        assertThatThrownBy(() -> registry.acquire(1L, null))
            .isInstanceOfSatisfying(ChatApiException.class, exception ->
                assertThat(exception.getStatus().value()).isEqualTo(503));
    }
}
