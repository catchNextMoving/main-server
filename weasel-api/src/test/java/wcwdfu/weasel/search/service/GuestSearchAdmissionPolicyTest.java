package wcwdfu.weasel.search.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import wcwdfu.weasel.chat.service.ChatApiException;
import wcwdfu.weasel.search.config.GuestSearchProperties;

class GuestSearchAdmissionPolicyTest {
    @Test
    void failsClosedWhenRedisIsUnavailable() {
        var redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class)))
            .thenThrow(new DataAccessResourceFailureException("offline"));
        var policy = new GuestSearchAdmissionPolicy(redis, new GuestSearchProperties(10, 10, 3600, 2, 120,
            "test", "", false, 8388608, 16000000));
        assertThatThrownBy(() -> policy.acquire(new GuestSearchIdentity.Identity("cookie", "ip")))
            .isInstanceOfSatisfying(ChatApiException.class, error -> {
                org.assertj.core.api.Assertions.assertThat(error.getCode()).isEqualTo("GUEST_SEARCH_LIMITER_UNAVAILABLE");
                org.assertj.core.api.Assertions.assertThat(error.getStatus().value()).isEqualTo(503);
            });
    }
}
