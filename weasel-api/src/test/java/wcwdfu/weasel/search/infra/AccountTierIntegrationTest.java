package wcwdfu.weasel.search.infra;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.auth.service.AuthMeService;
import wcwdfu.weasel.chat.domain.ChatAttachment;
import wcwdfu.weasel.chat.domain.ChatAttachmentType;
import wcwdfu.weasel.chat.domain.ChatMessage;
import wcwdfu.weasel.chat.domain.ChatMessageRole;
import wcwdfu.weasel.chat.domain.ChatThread;
import wcwdfu.weasel.payment.domain.PaymentProduct;
import wcwdfu.weasel.payment.domain.PaymentProductType;
import wcwdfu.weasel.payment.domain.UserSubscription;
import wcwdfu.weasel.payment.service.SubscriptionQueryService;
import wcwdfu.weasel.search.domain.ChartSearchAssetScope;
import wcwdfu.weasel.search.domain.ChartSearchInstrumentTypeScope;
import wcwdfu.weasel.search.domain.ChartSearchMode;
import wcwdfu.weasel.search.domain.ChartSearchRequest;
import wcwdfu.weasel.search.domain.ChartSearchSymbolMode;
import wcwdfu.weasel.search.domain.ChartSearchTimeframeMode;
import wcwdfu.weasel.user.account.domain.AccountTier;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.domain.UserRole;
import wcwdfu.weasel.user.account.service.UserAccountTierService;

@Tag("medium")
@SpringBootTest
@Transactional
class AccountTierIntegrationTest {

    private static final String SCHEMA = "account_tier_it_" + UUID.randomUUID().toString().replace("-", "");

    @DynamicPropertySource
    static void isolateSchema(DynamicPropertyRegistry properties) {
        properties.add("spring.flyway.schemas", () -> SCHEMA);
        properties.add("spring.flyway.default-schema", () -> SCHEMA);
        properties.add("spring.jpa.properties.hibernate.default_schema", () -> SCHEMA);
        properties.add("spring.datasource.hikari.connection-init-sql", () -> "set search_path to " + SCHEMA + ", public");
        properties.add("spring.jpa.properties.hibernate.generate_statistics", () -> "true");
    }

    @AfterAll
    static void cleanSchema(@Autowired Flyway flyway) {
        assertThat(flyway.getConfiguration().getSchemas()).containsExactly(SCHEMA);
        Flyway.configure().configuration(flyway.getConfiguration()).cleanDisabled(false).load().clean();
    }

    @Autowired private EntityManager entityManager;
    @Autowired private UserAccountTierService accountTierService;
    @Autowired private AuthMeService authMeService;
    @Autowired private SubscriptionQueryService subscriptionQueryService;

    @Test
    void preservesPaidSearchSnapshotAfterSubscriptionAccessEndsWithoutChangingAdminRole() {
        UserAccount user = user();
        ReflectionTestUtils.setField(user, "role", UserRole.ADMIN);
        entityManager.persist(user);
        assertThat(authMeService.getMe(user.getGoogleSub()).accountTier()).isEqualTo(AccountTier.FREE);

        PaymentProduct plan = new PaymentProduct(
            "tier-" + UUID.randomUUID(), "Tier test", PaymentProductType.SUBSCRIPTION,
            9900L, "KRW", null, 1650L, 30, 100, true
        );
        entityManager.persist(plan);
        UserSubscription subscription = new UserSubscription(user, plan, null);
        Instant now = Instant.now();
        subscription.activate(now.minusSeconds(60), now.plusSeconds(3600), 7);
        subscription.cancelAtPeriodEnd(now);
        entityManager.persist(subscription);
        // A pending checkout must not hide the currently usable canceled subscription.
        entityManager.persist(new UserSubscription(user, plan, null));
        entityManager.flush();

        assertThat(accountTierService.resolve(user.getId())).isEqualTo(AccountTier.PAID);
        assertThat(accountTierService.resolveAll(List.of(user.getId()), now))
            .containsEntry(user.getId(), AccountTier.PAID);
        assertThat(authMeService.getMe(user.getGoogleSub()).accountTier()).isEqualTo(AccountTier.PAID);
        assertThat(subscriptionQueryService.current(user.getGoogleSub()).accessActive()).isTrue();
        ChartSearchRequest request = search(user, accountTierService.resolve(user.getId()));
        entityManager.persist(request);
        entityManager.flush();
        Long requestId = request.getId();

        subscription.markPastDue();
        entityManager.flush();
        entityManager.clear();

        assertThat(accountTierService.resolve(user.getId())).isEqualTo(AccountTier.FREE);
        assertThat(accountTierService.resolveAll(List.of(user.getId()), now))
            .containsEntry(user.getId(), AccountTier.FREE);
        assertThat(authMeService.getMe(user.getGoogleSub()).accountTier()).isEqualTo(AccountTier.FREE);
        assertThat(authMeService.getMe(user.getGoogleSub()).role()).isEqualTo("admin");
        assertThat(subscriptionQueryService.current(user.getGoogleSub()).accessActive()).isFalse();
        ChartSearchRequest restored = entityManager.find(ChartSearchRequest.class, requestId);
        assertThat(restored.getAccountTier()).isEqualTo(AccountTier.PAID);
        assertThat(SearchEngineSearchRequest.from(restored).accountTier()).isEqualTo(AccountTier.PAID);
        assertThat(SearchEngineResultsRequest.from(restored).accountTier()).isEqualTo(AccountTier.PAID);
        assertThat(search(restored.getUserAccount(), accountTierService.resolve(user.getId())).getAccountTier())
            .isEqualTo(AccountTier.FREE);
    }

    @Test
    void batchUsesOneQueryAndMatchesSingleUserSelectionWithMultipleSubscriptions() {
        UserAccount paidUser = user();
        UserAccount pastDueUser = user();
        entityManager.persist(paidUser);
        entityManager.persist(pastDueUser);
        PaymentProduct plan = new PaymentProduct(
            "bulk-tier-" + UUID.randomUUID(), "Bulk tier test", PaymentProductType.SUBSCRIPTION,
            9900L, "KRW", null, 1650L, 30, 100, true
        );
        entityManager.persist(plan);
        Instant now = Instant.now();
        UserSubscription paid = new UserSubscription(paidUser, plan, null);
        paid.activate(now.minusSeconds(60), now.plusSeconds(3600), 7);
        paid.cancelAtPeriodEnd(now);
        entityManager.persist(paid);
        entityManager.persist(new UserSubscription(paidUser, plan, null));
        UserSubscription oldPaid = new UserSubscription(pastDueUser, plan, null);
        oldPaid.activate(now.minusSeconds(60), now.plusSeconds(3600), 7);
        entityManager.persist(oldPaid);
        UserSubscription pastDue = new UserSubscription(pastDueUser, plan, null);
        pastDue.activate(now.minusSeconds(60), now.plusSeconds(3600), 7);
        pastDue.markPastDue();
        entityManager.persist(pastDue);
        entityManager.flush();
        List<Long> ids = List.of(paidUser.getId(), pastDueUser.getId(), Long.MAX_VALUE);
        entityManager.clear();
        Statistics statistics = entityManager.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        statistics.clear();

        var tiers = accountTierService.resolveAll(ids, now);

        assertThat(statistics.getPrepareStatementCount()).isOne();
        assertThat(tiers).containsEntry(paidUser.getId(), AccountTier.PAID)
            .containsEntry(pastDueUser.getId(), AccountTier.FREE)
            .containsEntry(Long.MAX_VALUE, AccountTier.FREE);
        assertThat(tiers.get(paidUser.getId())).isEqualTo(accountTierService.resolve(paidUser.getId()));
        assertThat(tiers.get(pastDueUser.getId())).isEqualTo(accountTierService.resolve(pastDueUser.getId()));
    }

    private UserAccount user() {
        String suffix = UUID.randomUUID().toString();
        return new UserAccount(
            "tier-" + suffix, suffix + "@example.com", true,
            "tier-" + suffix.substring(0, 8), "Tier Test", null, Instant.now()
        );
    }

    private ChartSearchRequest search(UserAccount user, AccountTier tier) {
        ChatThread thread = new ChatThread(user, "account tier");
        entityManager.persist(thread);
        ChatMessage message = new ChatMessage(thread, user, ChatMessageRole.USER, "", null);
        entityManager.persist(message);
        ChatAttachment attachment = new ChatAttachment(
            message, ChatAttachmentType.IMAGE, "LOCAL", "test/tier.jpg", "tier.png",
            "image/jpeg", 100L, 10, 10, null, null
        );
        entityManager.persist(attachment);
        return new ChartSearchRequest(
            user, tier, thread, message, attachment, ChartSearchMode.IMAGE_ONLY, null,
            ChartSearchAssetScope.ANY_ASSET_CLASS, ChartSearchInstrumentTypeScope.ANY,
            ChartSearchTimeframeMode.ANY_TIMEFRAME, null, ChartSearchSymbolMode.ANY_SYMBOL,
            null, null, 20, 0, null
        );
    }
}
