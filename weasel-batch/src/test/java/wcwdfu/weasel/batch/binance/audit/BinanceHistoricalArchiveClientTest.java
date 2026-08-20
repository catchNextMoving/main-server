package wcwdfu.weasel.batch.binance.audit;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import java.time.YearMonth;
import wcwdfu.weasel.batch.binance.infra.BinancePublicDataUrlBuilder;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class BinanceHistoricalArchiveClientTest {

    private final BinancePublicDataUrlBuilder urlBuilder = new BinancePublicDataUrlBuilder();
    private final BinanceHistoricalArchiveClient client = new BinanceHistoricalArchiveClient(urlBuilder);

    @Test
    void shouldParseSymbolsAndPaginationMarkerFromS3Listing() {
        String body = """
            <?xml version="1.0" encoding="UTF-8"?>
            <ListBucketResult>
                <IsTruncated>true</IsTruncated>
                <NextMarker>data/spot/monthly/klines/ETHUSDT/</NextMarker>
                <CommonPrefixes><Prefix>data/spot/monthly/klines/BTCUSDT/</Prefix></CommonPrefixes>
                <CommonPrefixes><Prefix>data/spot/monthly/klines/ETHUSDT/</Prefix></CommonPrefixes>
            </ListBucketResult>
            """;

        BinanceHistoricalArchiveClient.ArchiveSymbolPage page = client.parseSymbolPage(
            body,
            urlBuilder.monthlyKlineSymbolPrefix(MarketType.SPOT)
        );

        assertThat(page.symbols()).containsExactlyInAnyOrder("BTCUSDT", "ETHUSDT");
        assertThat(page.nextMarker()).isEqualTo("data/spot/monthly/klines/ETHUSDT/");
    }

    @Test
    void shouldBuildEncodedNextPageListingUrl() {
        String url = urlBuilder.buildMonthlyKlineSymbolListingUrl(
            MarketType.USD_M_FUTURES,
            "data/futures/um/monthly/klines/BTCUSDT/"
        );

        assertThat(url)
            .contains("delimiter=%2F")
            .contains("prefix=data%2Ffutures%2Fum%2Fmonthly%2Fklines%2F")
            .contains("marker=data%2Ffutures%2Fum%2Fmonthly%2Fklines%2FBTCUSDT%2F");
    }

    @Test
    void shouldBuildMonthlyArchiveZipUrl() {
        assertThat(urlBuilder.buildMonthlyKlineZipUrl(
            MarketType.SPOT,
            "OLDUSDT",
            "1h",
            YearMonth.parse("2023-07")
        )).isEqualTo(
            "https://data.binance.vision/data/spot/monthly/klines/OLDUSDT/1h/OLDUSDT-1h-2023-07.zip"
        );
    }
}
