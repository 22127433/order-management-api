package com.example.ordermanagement.report;

import com.example.ordermanagement.inventory.StockMovementType;
import com.example.ordermanagement.order.OrderStatus;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** PostgreSQL native scalar projections. Public SQL constants are also used by EXPLAIN integration tests. */
@Repository
public class AdminReportRepository {
    public static final String SUMMARY_SQL = """
            SELECT count(*) AS total_orders,
                   count(*) FILTER (WHERE status='CREATED') AS created_orders,
                   count(*) FILTER (WHERE status='CONFIRMED') AS confirmed_orders,
                   count(*) FILTER (WHERE status='SHIPPED') AS shipped_orders,
                   count(*) FILTER (WHERE status='DELIVERED') AS delivered_orders,
                   count(*) FILTER (WHERE status='CANCELLED') AS cancelled_orders,
                   coalesce(sum(total_amount) FILTER (WHERE status='DELIVERED' AND currency='VND'), 0.00) AS delivered_value,
                   coalesce(round(avg(total_amount) FILTER (WHERE status='DELIVERED' AND currency='VND'), 2), 0.00) AS average_value
            FROM customer_orders WHERE created_at >= :start AND created_at < :until
            """;
    public static final String DAILY_SQL = """
            SELECT (created_at AT TIME ZONE 'UTC')::date AS order_date,
                   count(*) AS delivered_orders, sum(total_amount) AS delivered_value
            FROM customer_orders WHERE status='DELIVERED' AND currency='VND' AND created_at >= :start AND created_at < :until
            GROUP BY order_date ORDER BY order_date ASC LIMIT :limit
            """;
    public static final String TOP_PRODUCTS_SQL = """
            SELECT p.id, p.name, p.active, sum(i.quantity) AS delivered_quantity, sum(i.subtotal) AS delivered_value
            FROM customer_orders o JOIN order_items i ON i.order_id=o.id JOIN products p ON p.id=i.product_id
            WHERE o.status='DELIVERED' AND o.currency='VND' AND o.created_at >= :start AND o.created_at < :until
            GROUP BY p.id,p.name,p.active ORDER BY delivered_quantity DESC,p.id ASC LIMIT :limit
            """;
    public static final String LOW_STOCK_SQL = """
            SELECT p.id,p.name,v.stock_quantity,p.active FROM products p JOIN LATERAL (SELECT coalesce(sum(stock_quantity),0)::integer stock_quantity FROM product_variants WHERE product_id=p.id) v ON true
            WHERE p.active=:active AND stock_quantity <= :threshold
            ORDER BY stock_quantity ASC,p.id ASC LIMIT :limit
            """;
    public static final String ADJUSTMENTS_SQL = """
            WITH totals AS (
                SELECT movement_type, count(*) AS movement_count,
                       sum(CASE WHEN quantity_delta > 0 THEN quantity_delta::bigint ELSE 0 END) AS added_quantity,
                       sum(CASE WHEN quantity_delta < 0 THEN -(quantity_delta::bigint) ELSE 0 END) AS removed_quantity,
                       sum(quantity_delta) AS net_quantity
                FROM stock_movements
                WHERE movement_type IN ('MANUAL_ADJUSTMENT','MANUAL_RESTOCK')
                  AND created_at >= :start AND created_at < :until
                GROUP BY movement_type
            )
            SELECT types.type, coalesce(t.movement_count,0) AS movement_count,
                   coalesce(t.added_quantity,0) AS added_quantity, coalesce(t.removed_quantity,0) AS removed_quantity,
                   coalesce(t.net_quantity,0) AS net_quantity
            FROM (VALUES ('MANUAL_ADJUSTMENT'),('MANUAL_RESTOCK')) AS types(type)
            LEFT JOIN totals t ON t.movement_type=types.type ORDER BY types.type
            """;

    private final NamedParameterJdbcTemplate jdbc;
    public AdminReportRepository(NamedParameterJdbcTemplate jdbc) { this.jdbc = jdbc; }

    public SalesSummaryResponse summary(ReportWindow window) {
        return jdbc.queryForObject(SUMMARY_SQL, parameters(window), (rs, row) -> {
            var counts = new EnumMap<OrderStatus, Long>(OrderStatus.class);
            for (OrderStatus status : OrderStatus.values()) {
                counts.put(status, rs.getLong(status.name().toLowerCase(java.util.Locale.ROOT) + "_orders"));
            }
            return new SalesSummaryResponse(ReportPeriod.from(window, ReportPeriod.DateBasis.ORDER_CREATED_AT),
                    rs.getLong("total_orders"), counts, rs.getLong("delivered_orders"),
                    rs.getBigDecimal("delivered_value"), rs.getBigDecimal("average_value"));
        });
    }

    public List<DailySalesResponse.Day> daily(ReportWindow window, int limit) {
        return jdbc.query(DAILY_SQL, parameters(window).addValue("limit", limit), (rs, row) ->
                new DailySalesResponse.Day(rs.getDate("order_date").toLocalDate(), rs.getLong("delivered_orders"), rs.getBigDecimal("delivered_value")));
    }

    public List<TopProductsResponse.Product> topProducts(ReportWindow window, int limit) {
        return jdbc.query(TOP_PRODUCTS_SQL, parameters(window).addValue("limit", limit), (rs, row) ->
                new TopProductsResponse.Product(rs.getLong("id"), rs.getString("name"), rs.getBoolean("active"),
                        rs.getLong("delivered_quantity"), rs.getBigDecimal("delivered_value")));
    }

    public List<LowStockResponse.Product> lowStock(int threshold, boolean active, int limit) {
        return jdbc.query(LOW_STOCK_SQL, new MapSqlParameterSource().addValue("threshold", threshold)
                .addValue("active", active).addValue("limit", limit), (rs, row) -> new LowStockResponse.Product(
                        rs.getLong("id"), rs.getString("name"), rs.getInt("stock_quantity"), rs.getBoolean("active")));
    }

    public List<StockAdjustmentSummaryResponse.Movement> adjustments(ReportWindow window) {
        return jdbc.query(ADJUSTMENTS_SQL, parameters(window), (rs, row) -> new StockAdjustmentSummaryResponse.Movement(
                StockMovementType.valueOf(rs.getString("type")), rs.getLong("movement_count"), rs.getLong("added_quantity"),
                rs.getLong("removed_quantity"), rs.getLong("net_quantity")));
    }

    public static MapSqlParameterSource parameters(ReportWindow window) {
        return new MapSqlParameterSource().addValue("start", window.startInclusive().atOffset(ZoneOffset.UTC))
                .addValue("until", window.endExclusive().atOffset(ZoneOffset.UTC));
    }
}
