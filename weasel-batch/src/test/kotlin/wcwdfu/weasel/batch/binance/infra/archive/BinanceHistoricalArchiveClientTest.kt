package wcwdfu.weasel.batch.binance.infra.archive

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.YearMonth

class BinanceHistoricalArchiveClientTest {
    private val urlBuilder = BinancePublicDataUrlBuilder()
    private val client = BinanceHistoricalArchiveClient(urlBuilder)

    @Test
    fun shouldParseSymbolsAndPaginationMarkerFromS3Listing() {
        val body: String = """<?xml version="1.0" encoding="UTF-8"?>
<ListBucketResult>
    <IsTruncated>true</IsTruncated>
    <NextMarker>data/spot/monthly/klines/ETHUSDT/</NextMarker>
    <CommonPrefixes><Prefix>data/spot/monthly/klines/BTCUSDT/</Prefix></CommonPrefixes>
    <CommonPrefixes><Prefix>data/spot/monthly/klines/ETHUSDT/</Prefix></CommonPrefixes>
</ListBucketResult>"""

        val page = client.parseSymbolPage(
            body,
            urlBuilder.monthlyKlineSymbolPrefix(MarketType.SPOT)
        )

        Assertions.assertThat<String?>(page.symbols).containsExactlyInAnyOrder("BTCUSDT", "ETHUSDT")
        Assertions.assertThat(page.nextMarker).isEqualTo("data/spot/monthly/klines/ETHUSDT/")
    }

    @Test
    fun shouldBuildEncodedNextPageListingUrl() {
        val url = urlBuilder.buildMonthlyKlineSymbolListingUrl(
            MarketType.USD_M_FUTURES,
            "data/futures/um/monthly/klines/BTCUSDT/"
        )

        Assertions.assertThat(url)
            .contains("delimiter=%2F")
            .contains("prefix=data%2Ffutures%2Fum%2Fmonthly%2Fklines%2F")
            .contains("marker=data%2Ffutures%2Fum%2Fmonthly%2Fklines%2FBTCUSDT%2F")
    }

    @Test
    fun shouldBuildMonthlyArchiveZipUrl() {
        Assertions.assertThat(
            urlBuilder.buildMonthlyKlineZipUrl(
                MarketType.SPOT,
                "OLDUSDT",
                "1h",
                YearMonth.parse("2023-07")
            )
        ).isEqualTo(
            "https://data.binance.vision/data/spot/monthly/klines/OLDUSDT/1h/OLDUSDT-1h-2023-07.zip"
        )
    }
}
