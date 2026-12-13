package ru.khisamutdinov.rack;

import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.NOT_FOUND;

@SpringBootApplication
@RestController
public class Supplier {
    public static void main(String[] args) {
        SpringApplication.run(Supplier.class, args);
    }

    record Quote(String sku, String vendor, String title, int units, int price, String replica) {}
    private final JdbcTemplate db;
    public Supplier(JdbcTemplate db) { this.db = db; }

    @GetMapping("/api/suppliers/{sku}")
    Quote lookup(@PathVariable String sku, @RequestHeader("X-Request-ID") String id) {
        String replica = System.getenv("HOSTNAME");
        LoggerFactory.getLogger(Supplier.class).info("catalog trace={} sku={} node={}", id, sku, replica);
        return db.query("SELECT * FROM equipment WHERE sku=?", (rs, i) -> new Quote(
                sku, rs.getString("vendor"), rs.getString("title"), rs.getInt("units"),
                rs.getInt("price"), replica), sku).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    }
}
