package com.example.ordermanagement.inventory;

import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SQLErrorCodeSQLExceptionTranslator;
import org.springframework.stereotype.Repository;

@Repository
public class InventoryIdempotencyRepository {
    private final JdbcTemplate jdbc;

    public InventoryIdempotencyRepository(DataSource dataSource) {
        jdbc = new JdbcTemplate(dataSource);
        jdbc.setExceptionTranslator(new SQLErrorCodeSQLExceptionTranslator("PostgreSQL"));
    }

    public boolean claim(Long userId, String key, String payload) {
        return jdbc.update("""
                INSERT INTO inventory_idempotency(user_id,idempotency_key,request_payload)
                VALUES (?,?,?) ON CONFLICT (user_id,idempotency_key) DO NOTHING
                """, userId, key, payload) == 1;
    }

    public StoredResult findCompleted(Long userId, String key) {
        // Fresh READ COMMITTED snapshot after a conflicting INSERT has waited for its owner.
        return jdbc.queryForObject("""
                SELECT request_payload,response_body FROM inventory_idempotency
                WHERE user_id=? AND idempotency_key=? AND product_id IS NOT NULL
                """, (rs, row) -> new StoredResult(rs.getString(1), rs.getString(2)), userId, key);
    }

    public void complete(Long userId, String key, Long productId, String response) {
        if (jdbc.update("""
                UPDATE inventory_idempotency SET product_id=?,response_body=?
                WHERE user_id=? AND idempotency_key=? AND product_id IS NULL
                """, productId, response, userId, key) != 1) {
            throw new IllegalStateException("Inventory idempotency reservation was not completed");
        }
    }

    public record StoredResult(String canonicalPayload, String responseBody) { }
}
