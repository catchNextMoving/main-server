package wcwdfu.weasel.user.account.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.payment.domain.SubscriptionStatus;
import wcwdfu.weasel.payment.domain.UserSubscription;
import wcwdfu.weasel.payment.infra.UserSubscriptionRepository;
import wcwdfu.weasel.user.account.domain.AccountTier;

@ExtendWith(MockitoExtension.class)
class UserAccountTierServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-07T00:00:00Z");

    @Mock private UserSubscriptionRepository subscriptionRepository;

    @Test
    void resolvesFreeWithoutASubscription() {
        when(subscriptionRepository.findCurrentByUserId(1L)).thenReturn(Optional.empty());

        assertThat(service().resolve(1L)).isEqualTo(AccountTier.FREE);
    }

    @ParameterizedTest
    @CsvSource({
        "ACTIVE, 1, PAID",
        "CANCELED, 1, PAID",
        "ACTIVE, 0, FREE",
        "CANCELED, 0, FREE",
        "ACTIVE, -1, FREE",
        "CANCELED, -1, FREE",
        "PAST_DUE, 1, FREE",
        "PENDING, 1, FREE",
        "EXPIRED, 1, FREE"
    })
    void resolvesTierFromAccessStatusAndPeriodEnd(
        SubscriptionStatus status, long secondsUntilEnd, AccountTier expected
    ) {
        UserSubscription subscription = new UserSubscription(null, null, null);
        ReflectionTestUtils.setField(subscription, "status", status);
        ReflectionTestUtils.setField(subscription, "currentPeriodEnd", NOW.plusSeconds(secondsUntilEnd));
        when(subscriptionRepository.findCurrentByUserId(1L)).thenReturn(Optional.of(subscription));

        assertThat(service().resolve(1L)).isEqualTo(expected);
    }

    @Test
    void doesNotGrantPaidAccessWhenPeriodEndIsMissing() {
        UserSubscription subscription = new UserSubscription(null, null, null);
        ReflectionTestUtils.setField(subscription, "status", SubscriptionStatus.ACTIVE);
        when(subscriptionRepository.findCurrentByUserId(1L)).thenReturn(Optional.of(subscription));

        assertThat(service().resolve(1L)).isEqualTo(AccountTier.FREE);
    }

    private UserAccountTierService service() {
        return new UserAccountTierService(subscriptionRepository, Clock.fixed(NOW, ZoneOffset.UTC));
    }
}
