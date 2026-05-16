package wcwdfu.weasel.batch.binance.infra;

import java.nio.file.Path;

public record DownloadedBinanceFile(
    Path path,
    long fileSizeBytes
) {
}
