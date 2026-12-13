package ru.khisamutdinov.rack;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static ru.khisamutdinov.rack.Signals.*;

@Service
public class Journal {
    record Purchase(long id, String sku, int quantity, int total, String address) {}
    record Step(int revision, String stage) {}
    private final JdbcTemplate db;
    private final Outbox outbox;
    private final ObjectMapper json;

    public Journal(JdbcTemplate db, Outbox outbox, ObjectMapper json) {
        this.db = db;
        this.outbox = outbox;
        this.json = json;
    }

    @Transactional
    public Purchase create(OrderApi.Draft draft, int price, String trace) {
        var key = new GeneratedKeyHolder();
        db.update(con -> {
            var st = con.prepareStatement("INSERT INTO purchase(sku,quantity,total,address) VALUES (?,?,?,?)",
                    new String[]{"ID"});
            st.setString(1, draft.sku());
            st.setInt(2, draft.quantity());
            st.setInt(3, Math.multiplyExact(price, draft.quantity()));
            st.setString(4, draft.address());
            return st;
        }, key);
        long id = key.getKey().longValue();
        db.update("INSERT INTO history VALUES (?,0,'CREATED')", id);
        outbox.add(REQUESTS, new Requested(id, trace));
        LoggerFactory.getLogger(Journal.class).info("orders trace={} created order={}", trace, id);
        return find(id);
    }

    Purchase find(long id) {
        return db.query("SELECT * FROM purchase WHERE id=?", (rs,i) ->
                new Purchase(id,rs.getString("sku"),rs.getInt("quantity"),rs.getInt("total"),
                        rs.getString("address")),id).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    }

    List<Step> after(long id, int cursor) {
        return db.query("SELECT revision,stage FROM history WHERE order_id=? AND revision>? ORDER BY revision",
                (rs,i) -> new Step(rs.getInt(1),rs.getString(2)),id,cursor);
    }

    @RabbitListener(queues = UPDATES)
    public void receive(String payload) throws Exception {
        var event = json.readValue(payload, Progress.class);
        db.update("MERGE INTO history KEY(order_id,revision) VALUES (?,?,?)",
                event.orderId(), event.revision(), event.stage());
        LoggerFactory.getLogger(Journal.class).info("orders trace={} order={} stage={}",
                event.trace(),event.orderId(),event.stage());
    }
}
