package ru.khisamutdinov.rack;

import org.springframework.boot.SpringApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class Identity {
    @Bean
    WebSecurityCustomizer actuatorHealth() {
        return web -> web.ignoring().requestMatchers("/actuator/health");
    }

    public static void main(String[] args) {
        SpringApplication.run(Identity.class, args);
    }
}
