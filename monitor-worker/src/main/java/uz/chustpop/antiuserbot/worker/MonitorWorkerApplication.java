package uz.chustpop.antiuserbot.worker;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class MonitorWorkerApplication {

    public static void main(String[] args) {
        SpringApplication.run(MonitorWorkerApplication.class, args);
    }
}
