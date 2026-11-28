package ma.emsi.cardioview.iot;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class IotSimulatorApplication {
    public static void main(String[] args) {
        SpringApplication.run(IotSimulatorApplication.class, args);
    }
}
