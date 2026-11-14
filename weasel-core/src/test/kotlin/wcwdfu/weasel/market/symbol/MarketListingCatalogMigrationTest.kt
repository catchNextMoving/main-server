package wcwdfu.weasel.market.symbol

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus
import java.io.IOException
import java.nio.charset.StandardCharsets

class MarketListingCatalogMigrationTest {
    @Test
    @kotlin.Throws(IOException::class)
    fun migrationGeneralizesCatalogAndBackfillsExistingBinanceListings() {
        val sql: String?
        javaClass.getResourceAsStream(
            "/db/migration/V14__generalize_market_listing_catalog.sql"
        ).use { input ->
            Assertions.assertThat(input).isNotNull()
            sql = String(input.readAllBytes(), StandardCharsets.UTF_8)
        }
        Assertions.assertThat(sql)
            .contains("add column listing_id varchar(160)")
            .contains("add constraint uk_market_symbol_listing_id unique (listing_id)")
            .contains("drop constraint if exists ck_market_symbol_exchange")
            .contains("drop constraint if exists ck_market_symbol_market_type")
            .contains("when 'SPOT' then 'spot_pair'")
            .contains("when 'USD_M_FUTURES' then 'perpetual_future'")
            .contains("when 'COIN_M_FUTURES' then 'futures_contract'")
            .contains("when 'SPOT' then 'cash'")
            .contains("when 'USD_M_FUTURES' then 'derivative'")
            .contains("add column product_form_scope varchar(30) not null default 'ANY'")
    }

    @Test
    fun catalogKeepsExchangeSymbolsAsStringsIncludingLeadingZeroes() {
        val listing = MarketSymbol(
            "krx-kospi-005930",
            "005930",
            "삼성전자",
            "stock",
            "KRX",
            "KOSPI",
            "common_stock",
            "cash",
            null,
            "KRW",
            null,
            null,
            MarketSymbolStatus.TRADING
        )

        Assertions.assertThat(listing.listingId).isEqualTo("krx-kospi-005930")
        Assertions.assertThat(listing.symbol).isEqualTo("005930")
        Assertions.assertThat(listing.displayName).isEqualTo("삼성전자")
        Assertions.assertThat(listing.assetClass).isEqualTo("equity")
        Assertions.assertThat(listing.productForm).isEqualTo("cash")
    }
}
