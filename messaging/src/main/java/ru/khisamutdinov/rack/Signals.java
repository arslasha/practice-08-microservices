package ru.khisamutdinov.rack;

import org.springframework.amqp.core.*;
import org.springframework.context.annotation.*;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
public class Signals {
    public static final String REQUESTS = "rack.requested";
    public static final String UPDATES = "rack.progress";

    public record Requested(long orderId, String trace) {}
    public record Progress(long orderId, int revision, String stage, String trace) {}

    @Bean
    Declarables queues() {
        return new Declarables(queue(REQUESTS), queue(UPDATES), new Queue("rack.failed", true));
    }

    private Queue queue(String name) {
        return QueueBuilder.durable(name).deadLetterExchange("")
                .deadLetterRoutingKey("rack.failed").build();
    }
}
