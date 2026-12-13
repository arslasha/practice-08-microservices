package ru.khisamutdinov.rack;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.concurrent.TimeUnit;
import org.slf4j.*;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class Outbox {
    private static final Logger log = LoggerFactory.getLogger(Outbox.class);
    private final JdbcTemplate db;
    private final RabbitTemplate rabbit;
    private final ObjectMapper json;

    public Outbox(JdbcTemplate db, RabbitTemplate rabbit, ObjectMapper json) {
        this.db = db;
        this.rabbit = rabbit;
        this.json = json;
    }

    // Вызывается внутри транзакции бизнес-сервиса.
    public void add(String queue, Object event) {
        try {
            db.update("INSERT INTO outbox(destination,payload) VALUES (?,?)",
                    queue, json.writeValueAsString(event));
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(e);
        }
    }

    private record Row(long id, String destination, String payload) {}

    @Scheduled(fixedDelay = 350)
    public void publish() {
        var batch = db.query("SELECT * FROM outbox ORDER BY id LIMIT 20",
                (rs,i) -> new Row(rs.getLong("id"), rs.getString("destination"), rs.getString("payload")));
        for (Row row : batch) {
            try {
                var confirm = new CorrelationData();
                rabbit.convertAndSend("", row.destination(), row.payload(), confirm);
                if (!confirm.getFuture().get(3, TimeUnit.SECONDS).isAck() || confirm.getReturned() != null) {
                    log.warn("unconfirmed outbox={}", row.id());
                    return;
                }
                log.info("ACK queue={} {}", row.destination(), row.payload());
                db.update("DELETE FROM outbox WHERE id=?", row.id());
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception ex) {
                log.warn("retry outbox={} reason={}", row.id(), ex.getMessage());
                return;
            }
        }
    }
}
