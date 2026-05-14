package wcwdfu.weasel.batch;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(scanBasePackages = "wcwdfu.weasel")
public class WeaselBatchApplication {

	public static void main(String[] args) {
		SpringApplication.run(WeaselBatchApplication.class, args);
	}
}
