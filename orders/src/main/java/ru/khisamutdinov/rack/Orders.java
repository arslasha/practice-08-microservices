package ru.khisamutdinov.rack;

import io.github.resilience4j.circuitbreaker.*;
import java.time.Duration;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.loadbalancer.LoadBalanced;
import org.springframework.context.annotation.Bean;
import org.springframework.web.reactive.function.client.WebClient;

@SpringBootApplication
public class Orders {
    public static void main(String[] args) {
        SpringApplication.run(Orders.class, args);
    }

    @Bean @LoadBalanced
    WebClient.Builder client() { return WebClient.builder(); }

    @Bean
    CircuitBreaker protection() {
        var config = CircuitBreakerConfig.custom().slidingWindowSize(4)
                .minimumNumberOfCalls(2).failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofSeconds(5))
                .permittedNumberOfCallsInHalfOpenState(1).build();
        var cb = CircuitBreaker.of("catalog", config);
        cb.getEventPublisher().onStateTransition(e ->
                LoggerFactory.getLogger(Orders.class).info("catalog breaker {}", e.getStateTransition()));
        return cb;
    }
}
