package wcwdfu.weasel.search.infra

import java.util.UUID
import wcwdfu.weasel.chat.domain.ChatAttachment
import wcwdfu.weasel.chat.domain.ChatAttachmentType
import wcwdfu.weasel.chat.domain.ChatMessage
import wcwdfu.weasel.chat.domain.ChatMessageRole
import wcwdfu.weasel.chat.domain.ChatThread
import wcwdfu.weasel.search.domain.ChartSearchAssetScope
import wcwdfu.weasel.search.domain.ChartSearchInstrumentTypeScope
import wcwdfu.weasel.search.domain.ChartSearchMode
import wcwdfu.weasel.search.domain.ChartSearchRequest
import wcwdfu.weasel.search.domain.ChartSearchSymbolMode
import wcwdfu.weasel.search.domain.ChartSearchTimeframeMode

import jakarta.persistence.EntityManager
import org.assertj.core.api.Assertions
import org.flywaydb.core.Flyway
import org.hibernate.SessionFactory
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.util.ReflectionTestUtils
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.auth.service.AuthMeService
import wcwdfu.weasel.chat.domain.*
import wcwdfu.weasel.payment.domain.PaymentProduct
import wcwdfu.weasel.payment.domain.PaymentProductType
import wcwdfu.weasel.payment.domain.UserSubscription
import wcwdfu.weasel.payment.service.SubscriptionQueryService
import wcwdfu.weasel.search.domain.*
import wcwdfu.weasel.user.account.domain.AccountTier
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.domain.UserRole
import wcwdfu.weasel.user.account.service.UserAccountTierService
import java.time.Instant
import java.util.*
import java.util.function.Supplier

@Tag("medium")
@SpringBootTest
@Transactional
class AccountTierIntegrationTest {
    @Autowired
    private lateinit var entityManager: EntityManager

    @Autowired
    private lateinit var accountTierService: UserAccountTierService

    @Autowired
    private lateinit var authMeService: AuthMeService

    @Autowired
    private lateinit var subscriptionQueryService: SubscriptionQueryService

    @Test
    fun preservesPaidSearchSnapshotAfterSubscriptionAccessEndsWithoutChangingAdminRole() {
        val user = user()
        ReflectionTestUtils.setField(user, "role", UserRole.ADMIN)
        entityManager.persist(user)
        Assertions.assertThat<AccountTier?>(authMeService.getMe(user.googleSub).accountTier).isEqualTo(
            AccountTier.FREE
        )

        val plan = PaymentProduct(
            "tier-" + UUID.randomUUID(), "Tier test", PaymentProductType.SUBSCRIPTION,
            9900L, "KRW", null, 1650L, 30, 100, true
        )
        entityManager.persist(plan)
        val subscription = UserSubscription(user, plan, null)
        val now = Instant.now()
        subscription.activate(now.minusSeconds(60), now.plusSeconds(3600), 7)
        subscription.cancelAtPeriodEnd(now)
        entityManager.persist(subscription)
        // A pending checkout must not hide the currently usable canceled subscription.
        entityManager.persist(UserSubscription(user, plan, null))
        entityManager.flush()

        Assertions.assertThat<AccountTier?>(accountTierService.resolve(user.id)).isEqualTo(AccountTier.PAID)
        Assertions.assertThat<Long?, AccountTier?>(accountTierService.resolveAll(java.util.List.of<Long>(user.id), now))
            .containsEntry(user.id, AccountTier.PAID)
        Assertions.assertThat<AccountTier?>(authMeService.getMe(user.googleSub).accountTier).isEqualTo(
            AccountTier.PAID
        )
        Assertions.assertThat(subscriptionQueryService.current(user.googleSub).accessActive).isTrue()
        val request = search(user, accountTierService.resolve(user.id))
        entityManager.persist(request)
        entityManager.flush()
        val requestId = request.id

        subscription.markPastDue()
        entityManager.flush()
        entityManager.clear()

        Assertions.assertThat<AccountTier?>(accountTierService.resolve(user.id)).isEqualTo(AccountTier.FREE)
        Assertions.assertThat<Long?, AccountTier?>(accountTierService.resolveAll(java.util.List.of<Long>(user.id), now))
            .containsEntry(user.id, AccountTier.FREE)
        Assertions.assertThat<AccountTier?>(authMeService.getMe(user.googleSub).accountTier).isEqualTo(
            AccountTier.FREE
        )
        Assertions.assertThat(authMeService.getMe(user.googleSub).role).isEqualTo("admin")
        Assertions.assertThat(subscriptionQueryService.current(user.googleSub).accessActive).isFalse()
        val restored: ChartSearchRequest =
            entityManager.find<ChartSearchRequest?>(ChartSearchRequest::class.java, requestId)
        Assertions.assertThat<AccountTier?>(restored.accountTier).isEqualTo(AccountTier.PAID)
        Assertions.assertThat<AccountTier?>(SearchEngineSearchRequest.from(restored).accountTier)
            .isEqualTo(AccountTier.PAID)
        Assertions.assertThat<AccountTier?>(SearchEngineResultsRequest.from(restored).accountTier)
            .isEqualTo(AccountTier.PAID)
        Assertions.assertThat<AccountTier?>(
            search(
                restored.userAccount,
                accountTierService.resolve(user.id)
            ).accountTier
        )
            .isEqualTo(AccountTier.FREE)
    }

    @Test
    fun batchUsesOneQueryAndMatchesSingleUserSelectionWithMultipleSubscriptions() {
        val paidUser = user()
        val pastDueUser = user()
        entityManager.persist(paidUser)
        entityManager.persist(pastDueUser)
        val plan = PaymentProduct(
            "bulk-tier-" + UUID.randomUUID(), "Bulk tier test", PaymentProductType.SUBSCRIPTION,
            9900L, "KRW", null, 1650L, 30, 100, true
        )
        entityManager.persist(plan)
        val now = Instant.now()
        val paid = UserSubscription(paidUser, plan, null)
        paid.activate(now.minusSeconds(60), now.plusSeconds(3600), 7)
        paid.cancelAtPeriodEnd(now)
        entityManager.persist(paid)
        entityManager.persist(UserSubscription(paidUser, plan, null))
        val oldPaid = UserSubscription(pastDueUser, plan, null)
        oldPaid.activate(now.minusSeconds(60), now.plusSeconds(3600), 7)
        entityManager.persist(oldPaid)
        val pastDue = UserSubscription(pastDueUser, plan, null)
        pastDue.activate(now.minusSeconds(60), now.plusSeconds(3600), 7)
        pastDue.markPastDue()
        entityManager.persist(pastDue)
        entityManager.flush()
        val ids = java.util.List.of<Long>(paidUser.id, pastDueUser.id, Long.MAX_VALUE)
        entityManager.clear()
        val statistics = entityManager.getEntityManagerFactory().unwrap<SessionFactory?>(SessionFactory::class.java)
            .getStatistics()
        statistics.clear()

        val tiers = accountTierService.resolveAll(ids, now)

        Assertions.assertThat(statistics.getPrepareStatementCount()).isOne()
        Assertions.assertThat<Long?, AccountTier?>(tiers).containsEntry(paidUser.id, AccountTier.PAID)
            .containsEntry(pastDueUser.id, AccountTier.FREE)
            .containsEntry(Long.MAX_VALUE, AccountTier.FREE)
        Assertions.assertThat<AccountTier?>(tiers.get(paidUser.id))
            .isEqualTo(accountTierService.resolve(paidUser.id))
        Assertions.assertThat<AccountTier?>(tiers.get(pastDueUser.id))
            .isEqualTo(accountTierService.resolve(pastDueUser.id))
    }

    private fun user(): UserAccount {
        val suffix = UUID.randomUUID().toString()
        return UserAccount(
            "tier-" + suffix, suffix + "@example.com", true,
            "tier-" + suffix.substring(0, 8), "Tier Test", null, Instant.now()
        )
    }

    private fun search(user: UserAccount?, tier: AccountTier?): ChartSearchRequest {
        val thread = ChatThread(user, "account tier")
        entityManager.persist(thread)
        val message = ChatMessage(thread, user, ChatMessageRole.USER, "", null)
        entityManager.persist(message)
        val attachment = ChatAttachment(
            message, ChatAttachmentType.IMAGE, "LOCAL", "test/tier.jpg", "tier.png",
            "image/jpeg", 100L, 10, 10, null, null
        )
        entityManager.persist(attachment)
        return ChartSearchRequest(
            user, tier!!, thread, message, attachment, ChartSearchMode.IMAGE_ONLY, null,
            ChartSearchAssetScope.ANY_ASSET_CLASS, ChartSearchInstrumentTypeScope.ANY,
            ChartSearchTimeframeMode.ANY_TIMEFRAME, null, ChartSearchSymbolMode.ANY_SYMBOL,
            null, null, 20, 0, null
        )
    }

    companion object {
        private val SCHEMA = "account_tier_it_" + UUID.randomUUID().toString().replace("-", "")

        @DynamicPropertySource
        @JvmStatic
        fun isolateSchema(properties: DynamicPropertyRegistry) {
            properties.add("spring.flyway.schemas", Supplier { SCHEMA })
            properties.add("spring.flyway.default-schema", Supplier { SCHEMA })
            properties.add("spring.jpa.properties.hibernate.default_schema", Supplier { SCHEMA })
            properties.add(
                "spring.datasource.hikari.connection-init-sql",
                Supplier { "set search_path to " + SCHEMA + ", public" })
            properties.add("spring.jpa.properties.hibernate.generate_statistics", Supplier { "true" })
        }

        @AfterAll
        @JvmStatic
        fun cleanSchema(@Autowired flyway: Flyway) {
            Assertions.assertThat<String?>(flyway.getConfiguration().getSchemas()).containsExactly(SCHEMA)
            Flyway.configure().configuration(flyway.getConfiguration()).cleanDisabled(false).load().clean()
        }
    }
}
