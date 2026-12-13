package ru.khisamutdinov.rack;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import static ru.khisamutdinov.rack.Signals.*;

@Service
public class Dispatch {
    enum Stage {
        DELIVERY_CREATED, SORTING_HUB, IN_TRANSIT, DELIVERED_SUCCESS;
        boolean allows(Stage next) {
            return next != null && ordinal() + 1 == next.ordinal();
        }
    }
    record Shipment(long orderId, String address, int revision, Stage stage) {}
    private final JdbcTemplate db;
    private final Outbox outbox;

    public Dispatch(JdbcTemplate db, Outbox outbox) {
        this.db = db;
        this.outbox = outbox;
    }

    @Transactional
    public void register(Requested request, String address) {
        db.update("INSERT INTO shipment VALUES (?,?,1,'DELIVERY_CREATED')", request.orderId(),address);
        outbox.add(UPDATES,new Progress(request.orderId(),1,Stage.DELIVERY_CREATED.name(),request.trace()));
    }

    Shipment find(long id) {
        return db.query("SELECT * FROM shipment WHERE order_id=?", (rs,i) ->
                new Shipment(id,rs.getString("address"),rs.getInt("revision"),
                        Stage.valueOf(rs.getString("stage"))),id).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    }

    @Transactional
    public Shipment update(long id, Stage next, String trace) {
        var current = find(id);
        if (next == current.stage()) return current;
        if (!current.stage().allows(next)) throw new ResponseStatusException(CONFLICT);
        int changed = db.update("UPDATE shipment SET revision=revision+1,stage=? WHERE order_id=? AND revision=?",
                next.name(),id,current.revision());
        if (changed != 1) throw new ResponseStatusException(CONFLICT);
        outbox.add(UPDATES,new Progress(id,current.revision()+1,next.name(),trace));
        return find(id);
    }
}
