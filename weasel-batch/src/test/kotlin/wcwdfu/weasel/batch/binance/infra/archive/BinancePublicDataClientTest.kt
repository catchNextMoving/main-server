package wcwdfu.weasel.batch.binance.infra.archive

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test

class BinancePublicDataClientTest {
    private val client = BinancePublicDataClient(
        BinancePublicDataUrlBuilder()
    )

    @Test
    fun availabilityRequiresExactZipAndChecksumKeys() {
        val body: String = """<ListBucketResult>
  <Contents><Key>data/spot/daily/klines/BTCUSDT/5m/BTCUSDT-5m-2026-08-13.zip</Key></Contents>
  <Contents><Key>data/spot/daily/klines/BTCUSDT/5m/BTCUSDT-5m-2026-08-13.zip.CHECKSUM</Key></Contents>
</ListBucketResult>"""

        val result = client.parseAvailability(
            body,
            "BTCUSDT-5m-2026-08-13.zip"
        )

        Assertions.assertThat(result.ready()).isTrue()
    }

    @Test
    fun availabilityDoesNotTreatChecksumAsTheZipObject() {
        val body: String = """<ListBucketResult>
  <Contents><Key>data/spot/daily/klines/BTCUSDT/5m/BTCUSDT-5m-2026-08-13.zip.CHECKSUM</Key></Contents>
</ListBucketResult>"""

        val result = client.parseAvailability(
            body,
            "BTCUSDT-5m-2026-08-13.zip"
        )

        Assertions.assertThat(result.zipAvailable).isFalse()
        Assertions.assertThat(result.checksumAvailable).isTrue()
        Assertions.assertThat(result.ready()).isFalse()
    }
}
