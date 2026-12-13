package ru.khisamutdinov.rack;

import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;

@SpringBootApplication
public class Gateway {
    public static void main(String[] args) {
        SpringApplication.run(Gateway.class, args);
    }

    @Bean
    SecurityWebFilterChain security(ServerHttpSecurity http) {
        return http.csrf(ServerHttpSecurity.CsrfSpec::disable)
                .authorizeExchange(auth -> auth.pathMatchers("/actuator/health", "/oauth2/token").permitAll()
                        .pathMatchers("/api/**").hasAuthority("SCOPE_dispatch").anyExchange().denyAll())
                .oauth2ResourceServer(resource -> resource.jwt(Customizer.withDefaults())).build();
    }

    @Bean
    GlobalFilter correlation() {
        return (exchange, chain) -> {
            var req = exchange.getRequest();
            String value = req.getHeaders().getFirst("X-Request-ID");
            String id = value != null && value.matches("[a-zA-Z0-9._-]{1,64}") ? value : UUID.randomUUID().toString();
            exchange.getResponse().getHeaders().set("X-Request-ID", id);
            LoggerFactory.getLogger(Gateway.class).info("gateway trace={} {} {}", id, req.getMethod(), req.getPath());
            var forwarded = req.mutate().headers(h -> {
                h.set("X-Request-ID", id);
                if (req.getPath().value().startsWith("/api/")) h.remove("Authorization");
            }).build();
            return chain.filter(exchange.mutate().request(forwarded).build());
        };
    }
}
