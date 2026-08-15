package wcwdfu.weasel.batch.binance.infra;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import wcwdfu.weasel.batch.binance.dto.BinanceKlineFileAvailability;

class BinancePublicDataClientTest {

    private final BinancePublicDataClient client = new BinancePublicDataClient(
        new BinancePublicDataUrlBuilder()
    );

    @Test
    void availabilityRequiresExactZipAndChecksumKeys() {
        String body = """
            <ListBucketResult>
              <Contents><Key>data/spot/daily/klines/BTCUSDT/5m/BTCUSDT-5m-2026-08-13.zip</Key></Contents>
              <Contents><Key>data/spot/daily/klines/BTCUSDT/5m/BTCUSDT-5m-2026-08-13.zip.CHECKSUM</Key></Contents>
            </ListBucketResult>
            """;

        BinanceKlineFileAvailability result = client.parseAvailability(
            body,
            "BTCUSDT-5m-2026-08-13.zip"
        );

        assertThat(result.ready()).isTrue();
    }

    @Test
    void availabilityDoesNotTreatChecksumAsTheZipObject() {
        String body = """
            <ListBucketResult>
              <Contents><Key>data/spot/daily/klines/BTCUSDT/5m/BTCUSDT-5m-2026-08-13.zip.CHECKSUM</Key></Contents>
            </ListBucketResult>
            """;

        BinanceKlineFileAvailability result = client.parseAvailability(
            body,
            "BTCUSDT-5m-2026-08-13.zip"
        );

        assertThat(result.zipAvailable()).isFalse();
        assertThat(result.checksumAvailable()).isTrue();
        assertThat(result.ready()).isFalse();
    }
}
