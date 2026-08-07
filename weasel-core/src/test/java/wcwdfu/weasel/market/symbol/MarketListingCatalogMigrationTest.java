package wcwdfu.weasel.market.symbol;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;

class MarketListingCatalogMigrationTest {

    @Test
    void migrationGeneralizesCatalogAndBackfillsExistingBinanceListings() throws IOException {
        String sql;
        try (var input = getClass().getResourceAsStream(
            "/db/migration/V14__generalize_market_listing_catalog.sql"
        )) {
            assertThat(input).isNotNull();
            sql = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }

        assertThat(sql)
            .contains("add column listing_id varchar(160)")
            .contains("add constraint uk_market_symbol_listing_id unique (listing_id)")
            .contains("drop constraint if exists ck_market_symbol_exchange")
            .contains("drop constraint if exists ck_market_symbol_market_type")
            .contains("when 'SPOT' then 'spot_pair'")
            .contains("when 'USD_M_FUTURES' then 'perpetual_future'")
            .contains("when 'COIN_M_FUTURES' then 'futures_contract'")
            .contains("when 'SPOT' then 'cash'")
            .contains("when 'USD_M_FUTURES' then 'derivative'")
            .contains("add column product_form_scope varchar(30) not null default 'ANY'");
    }

    @Test
    void catalogKeepsExchangeSymbolsAsStringsIncludingLeadingZeroes() {
        MarketSymbol listing = new MarketSymbol(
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
        );

        assertThat(listing.getListingId()).isEqualTo("krx-kospi-005930");
        assertThat(listing.getSymbol()).isEqualTo("005930");
        assertThat(listing.getDisplayName()).isEqualTo("삼성전자");
        assertThat(listing.getAssetClass()).isEqualTo("equity");
        assertThat(listing.getProductForm()).isEqualTo("cash");
    }
}
