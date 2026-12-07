package com.example.ordermanagement.inventory;

import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class StockReconciliationRepository {
    // One SQL statement sees product and journal at the same MVCC snapshot, without writer locks.
    public static final String SQL = """
            WITH movement_chain AS (
                SELECT id,movement_type,stock_before,stock_after,quantity_delta,
                    lag(stock_after) OVER (ORDER BY id) AS previous_after,
                    row_number() OVER (ORDER BY id) AS ordinal,
                    row_number() OVER (ORDER BY id DESC) AS reverse_ordinal
                FROM stock_movements WHERE product_id=?
            )
            SELECT p.product_id AS id,p.stock_quantity,count(m.id) AS movement_count,
                coalesce(bool_or(m.ordinal=1 AND m.movement_type='INITIAL_STOCK' AND m.stock_before=0),false) AS has_initial,
                count(*) FILTER (WHERE m.previous_after IS NOT NULL AND m.previous_after<>m.stock_before) AS chain_breaks,
                count(*) FILTER (WHERE m.stock_before::bigint+m.quantity_delta::bigint<>m.stock_after::bigint) AS invalid_balances,
                max(m.stock_after) FILTER (WHERE m.reverse_ordinal=1) AS latest_stock
            FROM product_variants p LEFT JOIN movement_chain m ON true
            WHERE p.product_id=? GROUP BY p.id,p.stock_quantity
            """;
    private final JdbcTemplate jdbc;

    public StockReconciliationRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Optional<Snapshot> find(Long productId) {
        if(jdbc.queryForObject("SELECT count(*) FROM product_variants WHERE product_id=?",Integer.class,productId)>1){
            throw new com.example.ordermanagement.common.ConflictException("Select a SKU for reconciliation");
        }
        return jdbc.query(SQL, (rs, row) -> new Snapshot(rs.getLong("id"), rs.getInt("stock_quantity"),
                rs.getLong("movement_count"), rs.getBoolean("has_initial"), rs.getLong("chain_breaks"),
                rs.getLong("invalid_balances"), rs.getObject("latest_stock", Integer.class)), productId, productId)
                .stream().findFirst();
    }

    public record Snapshot(Long productId, int currentStock, long movementCount, boolean hasInitialStock,
                           long chainBreaks, long invalidBalances, Integer lastRecordedStock) { }
}
