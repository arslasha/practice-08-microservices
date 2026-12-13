package ru.khisamutdinov.rack;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.openfeign.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.web.bind.annotation.*;
import static ru.khisamutdinov.rack.Signals.*;

@FeignClient(name="purchases",url="http://orders:8080")
interface Purchases {
    record Label(String address) {}
    @GetMapping("/api/orders/{id}")
    Label fetch(@PathVariable("id") long id, @RequestHeader("X-Request-ID") String trace);
}

@SpringBootApplication
@EnableFeignClients
@RestController
@RequestMapping("/api/deliveries")
public class Delivery {
    public static void main(String[] args) {
        SpringApplication.run(Delivery.class, args);
    }

    private final Dispatch dispatch;
    private final Purchases orders;
    private final ObjectMapper json;

    public Delivery(Dispatch dispatch, Purchases orders, ObjectMapper json) {
        this.dispatch = dispatch;
        this.orders = orders;
        this.json = json;
    }

    @RabbitListener(queues = REQUESTS)
    public void receive(String payload) throws Exception {
        var request = json.readValue(payload, Requested.class);
        long id = request.orderId();
        var log = LoggerFactory.getLogger(Delivery.class);
        log.info("delivery trace={} received {} order={}", request.trace(), REQUESTS, id);
        try {
            var label = orders.fetch(id, request.trace());
            dispatch.register(request, label.address());
        } catch (DuplicateKeyException duplicate) {
            log.info("duplicate ignored order={} trace={}",id,request.trace());
        }
    }

    @GetMapping("/{id}")
    Dispatch.Shipment read(@PathVariable long id) {
        return dispatch.find(id);
    }

    record Update(Dispatch.Stage stage) {}

    @PutMapping("/{id}")
    Dispatch.Shipment advance(@PathVariable long id, @RequestBody Update input,
                              @RequestHeader("X-Request-ID") String trace) {
        return dispatch.update(id,input.stage(),trace);
    }
}
