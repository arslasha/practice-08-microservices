package ru.khisamutdinov.rack;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class ShipmentStorageTest {
    private Dispatch dispatch;
    private JdbcTemplate db;
    private TransactionTemplate tx;
    private final Signals.Requested request = new Signals.Requested(501,"test");

    @BeforeEach
    void init() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1");
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(ds);
        db = new JdbcTemplate(ds);
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        dispatch = new Dispatch(db, new Outbox(db, null, new ObjectMapper()));
    }

    @Test
    void duplicateDoesNotEnqueueSecondEvent() {
        tx.executeWithoutResult(s -> dispatch.register(request,"Москва"));
        assertThrows(DuplicateKeyException.class, () ->
                tx.executeWithoutResult(s -> dispatch.register(request,"Другой адрес")));
        assertEquals("Москва",dispatch.find(501).address());
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM outbox", Integer.class));
    }

    @Test
    void rollbackWhenJournalFails() {
        db.execute("ALTER TABLE outbox ADD CONSTRAINT empty_payload CHECK (payload='')");
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                () -> tx.executeWithoutResult(s -> dispatch.register(request,"Москва")));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM shipment", Integer.class));
    }

    @Test
    void repeatedPutAndSkippedStep() {
        tx.executeWithoutResult(s -> dispatch.register(request,"Москва"));
        assertThrows(ResponseStatusException.class, () -> dispatch.update(501,Dispatch.Stage.IN_TRANSIT,"t"));
        tx.executeWithoutResult(s -> dispatch.update(501,Dispatch.Stage.SORTING_HUB,"t"));
        tx.executeWithoutResult(s -> dispatch.update(501,Dispatch.Stage.SORTING_HUB,"t"));
        assertEquals(2,dispatch.find(501).revision());
        assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM outbox", Integer.class));
    }
}
