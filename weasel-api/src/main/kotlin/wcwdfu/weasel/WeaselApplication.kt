package wcwdfu.weasel

import org.springframework.boot.SpringApplication
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.persistence.autoconfigure.EntityScan
import org.springframework.data.jpa.repository.config.EnableJpaRepositories

@SpringBootApplication
@EntityScan(basePackages = ["wcwdfu.weasel"])
@EnableJpaRepositories(basePackages = ["wcwdfu.weasel"])
class WeaselApplication {
    companion object {
        @JvmStatic
        fun main(args: Array<String>) { SpringApplication.run(WeaselApplication::class.java, *args) }
    }
}
