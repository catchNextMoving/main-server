package wcwdfu.weasel.batch.binance.infra;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class BinanceZipDownloader {

    private final Path storageDirectory;
    private final HttpClient httpClient;

    public BinanceZipDownloader(@Value("${binance.ingestion.storage-dir}") String storageDirectory) {
        this.storageDirectory = Path.of(storageDirectory);
        this.httpClient = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    }

    public DownloadedBinanceFile download(String sourceUrl) {
        try {
            Files.createDirectories(storageDirectory);
            String fileName = sourceUrl.substring(sourceUrl.lastIndexOf('/') + 1);
            Path targetPath = storageDirectory.resolve(fileName);

            HttpRequest request = HttpRequest.newBuilder(URI.create(sourceUrl))
                .GET()
                .build();
            HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("Failed to download Binance data. status=" + response.statusCode());
            }

            try (InputStream body = response.body()) {
                Files.copy(body, targetPath, StandardCopyOption.REPLACE_EXISTING);
            }
            return new DownloadedBinanceFile(targetPath, Files.size(targetPath));
        } catch (IOException e) {
            throw new IllegalStateException("Failed to save Binance data file.", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while downloading Binance data file.", e);
        }
    }
}
