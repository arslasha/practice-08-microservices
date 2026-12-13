package ru.khisamutdinov.rack;

import io.github.resilience4j.circuitbreaker.*;
import io.github.resilience4j.reactor.circuitbreaker.operator.CircuitBreakerOperator;
import java.time.Duration;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.reactive.function.client.*;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.*;
import reactor.core.scheduler.Schedulers;
import reactor.util.retry.Retry;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/orders")
class OrderApi {
    record Draft(String sku, int quantity, String address) {
        boolean valid() {
            return sku != null && sku.matches("[A-Z0-9-]{1,32}") && quantity > 0
                    && address != null && !address.isBlank() && address.length() <= 180;
        }
    }
    record Quote(int units, int price) {}
    private final Journal journal;
    private final WebClient client;
    private final CircuitBreaker circuit;

    OrderApi(Journal journal, WebClient.Builder builder, CircuitBreaker circuit) {
        this.journal = journal;
        client = builder.build();
        this.circuit = circuit;
    }

    private <T> Mono<T> jdbc(Supplier<T> work) {
        return Mono.fromCallable(work::get).subscribeOn(Schedulers.boundedElastic());
    }

    static boolean transientError(Throwable e) {
        return e instanceof TimeoutException || e instanceof WebClientRequestException
                || e instanceof WebClientResponseException r && r.getStatusCode().is5xxServerError();
    }

    @PostMapping
    @ResponseStatus(CREATED)
    Mono<Journal.Purchase> place(@RequestBody Draft draft, @RequestHeader("X-Request-ID") String trace) {
        if (!draft.valid()) return Mono.error(new ResponseStatusException(BAD_REQUEST));
        return client.get().uri("http://catalog/api/suppliers/{sku}", draft.sku())
                .header("X-Request-ID", trace)
                .exchangeToMono(res -> {
                    if (res.statusCode().value() == 404) return Mono.<Quote>empty();
                    if (res.statusCode().isError()) return res.createError();
                    return res.bodyToMono(Quote.class);
                })
                .timeout(Duration.ofMillis(1200))
                .retryWhen(Retry.fixedDelay(1, Duration.ofMillis(150)).filter(OrderApi::transientError)
                        .doBeforeRetry(r -> LoggerFactory.getLogger(OrderApi.class).warn("retry trace={}",trace))
                        .onRetryExhaustedThrow((spec, signal) -> signal.failure()))
                .transformDeferred(CircuitBreakerOperator.of(circuit))
                .onErrorMap(e -> transientError(e) || e instanceof CallNotPermittedException,
                        e -> new ResponseStatusException(SERVICE_UNAVAILABLE, "catalog " + circuit.getState(), e))
                .switchIfEmpty(Mono.error(new ResponseStatusException(NOT_FOUND)))
                .flatMap(q -> draft.quantity() > q.units()
                        ? Mono.error(new ResponseStatusException(CONFLICT))
                        : jdbc(() -> journal.create(draft, q.price(), trace)));
    }

    @GetMapping("/{id}")
    Mono<Journal.Purchase> get(@PathVariable long id) {
        return jdbc(() -> journal.find(id));
    }

    @GetMapping(value="/{id}/events", produces=MediaType.TEXT_EVENT_STREAM_VALUE)
    Flux<ServerSentEvent<Journal.Step>> events(@PathVariable long id,
            @RequestHeader(value="Last-Event-ID", defaultValue="-1") int last) {
        return get(id).flatMapMany(order -> {
            if (last >= 4) return Flux.empty();
            if (last < -1) return Flux.error(new ResponseStatusException(BAD_REQUEST));
            var cursor = new AtomicInteger(last);
            return Flux.defer(() -> jdbc(() -> journal.after(id, cursor.get())).flatMapMany(Flux::fromIterable))
                    .filter(step -> step.revision() == cursor.get() + 1)
                    .doOnNext(step -> cursor.set(step.revision()))
                    .repeatWhen(done -> done.delayElements(Duration.ofMillis(200)))
                    .takeUntil(step -> step.stage().equals("DELIVERED_SUCCESS"))
                    .map(step -> ServerSentEvent.builder(step).id(""+step.revision()).event("tracking").build());
        });
    }
}
