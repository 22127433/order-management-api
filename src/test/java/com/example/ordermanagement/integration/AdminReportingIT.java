package com.example.ordermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.ordermanagement.auth.UserRepository;
import com.example.ordermanagement.inventory.StockMovementType;
import com.example.ordermanagement.order.OrderStatus;
import com.example.ordermanagement.report.AdminReportRepository;
import com.example.ordermanagement.report.AdminReportService;
import com.example.ordermanagement.report.ReportPeriod;
import com.example.ordermanagement.report.ReportWindow;
import com.example.ordermanagement.security.TokenService;
import com.example.ordermanagement.support.AuthenticatedIntegrationTest;
import com.example.ordermanagement.support.TestSecurity;
import jakarta.persistence.EntityManagerFactory;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@Testcontainers
class AdminReportingIT extends AuthenticatedIntegrationTest {
    private static final LocalDate FROM = LocalDate.of(2026, 11, 1);
    private static final LocalDate TO = LocalDate.of(2026, 11, 2);
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired private AdminReportService reports;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManagerFactory entityManagerFactory;
    @Autowired private PlatformTransactionManager transactions;
    @Autowired private UserRepository users;
    @Autowired private TokenService tokens;
    @MockitoSpyBean private NamedParameterJdbcTemplate namedJdbc;
    private long alpha;
    private long beta;
    private long inactive;
    private record Item(long product, int quantity, String price) { }

    @BeforeEach
    void fixtures() {
        jdbc.execute("TRUNCATE order_idempotency,stock_movements,order_items,customer_orders,products RESTART IDENTITY CASCADE");
        alpha = product("Alpha current name", "999.00", 5, true);
        beta = product("Beta", "0.01", 0, true);
        inactive = product("Inactive", "500.00", 3, false);
        product("Other low stock", "1.00", 2, true);
    }

    @Test
    void summaryCountsAllStatusesButMoneyUsesDeliveredSnapshotsIncludingLegacyWithoutDeliveryHistory() {
        salesFixture();
        var result = reports.summary(FROM, TO);
        assertThat(result.totalOrders()).isEqualTo(7);
        assertThat(result.ordersByStatus()).containsExactlyInAnyOrderEntriesOf(Map.of(
                OrderStatus.CREATED, 1L, OrderStatus.CONFIRMED, 1L, OrderStatus.SHIPPED, 1L,
                OrderStatus.DELIVERED, 3L, OrderStatus.CANCELLED, 1L));
        assertThat(result.deliveredOrders()).isEqualTo(3);
        assertThat(result.deliveredOrderValue()).isEqualByComparingTo("18.20");
        assertThat(result.averageDeliveredOrderValue()).isEqualByComparingTo("6.07");
        assertThat(result.period().timezone()).isEqualTo("UTC");
        assertThat(result.period().dateBasis()).isEqualTo(ReportPeriod.DateBasis.ORDER_CREATED_AT);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM order_status_history", Long.class)).isZero();
    }

    @Test
    void averageUsesDatabaseDecimalRoundingWithoutDoubleOrIntegerDivision() {
        order("DELIVERED", "2026-11-01T00:00:00Z", List.of(new Item(alpha, 1, "0.10")));
        order("DELIVERED", "2026-11-01T01:00:00Z", List.of(new Item(alpha, 1, "0.11")));
        var summary = reports.summary(FROM, TO);
        assertThat(summary.deliveredOrderValue()).isEqualByComparingTo("0.21");
        assertThat(summary.averageDeliveredOrderValue()).isEqualByComparingTo("0.11");
    }

    @ParameterizedTest
    @ValueSource(strings = {"CREATED", "CONFIRMED", "SHIPPED", "CANCELLED"})
    void pendingAndCancelledOrdersNeverContributeSalesValueOrProductQuantity(String status) {
        order(status, "2026-11-01T00:00:00Z", List.of(new Item(alpha, 100, "999.00")));
        var summary = reports.summary(FROM, TO);
        assertThat(summary.totalOrders()).isEqualTo(1);
        assertThat(summary.ordersByStatus().get(OrderStatus.valueOf(status))).isEqualTo(1);
        assertThat(summary.deliveredOrders()).isZero();
        assertThat(summary.deliveredOrderValue()).isEqualByComparingTo("0.00");
        assertThat(summary.averageDeliveredOrderValue()).isEqualByComparingTo("0.00");
        assertThat(reports.daily(FROM, TO, 31).days()).isEmpty();
        assertThat(reports.topProducts(FROM, TO, 10).products()).isEmpty();
    }

    @Test
    void singleDayIncludesFinalMicrosecondButExcludesNextMidnightAndPreviousDay() {
        salesFixture();
        var summary = reports.summary(FROM, FROM);
        assertThat(summary.totalOrders()).isEqualTo(6);
        assertThat(summary.deliveredOrders()).isEqualTo(2);
        assertThat(summary.deliveredOrderValue()).isEqualByComparingTo("3.20");
        assertThat(reports.daily(FROM, FROM, 31).days()).hasSize(1);
    }

    @Test
    void supportedCalendarExtremesBindToPostgresWithoutTimestampOverflow() {
        for (LocalDate date : List.of(LocalDate.of(1, 1, 1), LocalDate.of(9999, 12, 31))) {
            assertThat(reports.summary(date, date).totalOrders()).isZero();
        }
    }

    @Test
    void deliveredProductQuantitiesCanExceedIntegerStorageWhileMoneyRemainsDecimal() {
        jdbc.execute("INSERT INTO customer_orders(status,total_amount,created_at) SELECT 'DELIVERED',1000000,'2026-11-01T00:00:00Z' FROM generate_series(1,3000)");
        jdbc.update("UPDATE customer_orders SET currency='VND',shipping_fee=0,payable_amount=total_amount");
        jdbc.update(com.example.ordermanagement.support.SkuFixtures.withVariant("INSERT INTO order_items(order_id,product_id,quantity,unit_price,subtotal) SELECT id,?,1000000,1,1000000 FROM customer_orders"), alpha);
        var product = reports.topProducts(FROM, TO, 1).products().getFirst();
        assertThat(product.deliveredQuantity()).isEqualTo(3000000000L);
        assertThat(product.deliveredItemValue()).isEqualByComparingTo("3000000000.00");
    }

    @Test
    void dailyUsesUtcCreationDatesEvenWhenSessionTimezoneAndDeliveryHistoryDiffer() {
        var ids = salesFixture();
        jdbc.update("INSERT INTO order_status_history(order_id,previous_status,new_status,changed_at,performed_by_id) "
                + "VALUES (?,'SHIPPED','DELIVERED','2026-12-15T12:00:00Z',?)", ids.getFirst(), adminId);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL TIME ZONE 'America/Los_Angeles'");
            var rows = reports.daily(FROM, TO, 31).days();
            assertThat(rows).extracting(row -> row.date()).containsExactly(FROM, TO);
            assertThat(rows).extracting(row -> row.deliveredOrders()).containsExactly(2L, 1L);
            assertThat(rows.getFirst().deliveredOrderValue()).isEqualByComparingTo("3.20");
            assertThat(rows.getLast().deliveredOrderValue()).isEqualByComparingTo("15.00");
        });
        assertThat(reports.daily(FROM, TO, 1).days()).hasSize(1);
        assertThat(reports.daily(FROM, TO, 1).days().getFirst().date()).isEqualTo(FROM);
    }

    @Test
    void topProductsRankDeliveredQuantitiesWithStableTiesAndOriginalPricesAndInactiveProducts() {
        salesFixture();
        var result = reports.topProducts(FROM, TO, 10);
        assertThat(result.products()).extracting(row -> row.productId()).containsExactly(inactive, alpha, beta);
        assertThat(result.products()).extracting(row -> row.deliveredQuantity()).containsExactly(3L, 2L, 2L);
        assertThat(result.products().getFirst().active()).isFalse();
        assertThat(result.products().getFirst().deliveredItemValue()).isEqualByComparingTo("15.00");
        assertThat(result.products().get(1).deliveredItemValue()).isEqualByComparingTo("0.20");
        assertThat(result.products().get(2).deliveredItemValue()).isEqualByComparingTo("3.00");
        assertThat(reports.topProducts(FROM, TO, 2).products()).extracting(row -> row.productId()).containsExactly(inactive, alpha);
    }

    @Test
    void lowStockIncludesZeroUsesInclusiveThresholdAndExplicitAvailabilityWithoutTouchingState() {
        var before = jdbc.queryForList("SELECT * FROM products ORDER BY id");
        var rows = reports.lowStock(5, true, 100).products();
        assertThat(rows).extracting(row -> row.stockQuantity()).containsExactly(0, 2, 5);
        assertThat(rows).allSatisfy(row -> assertThat(row.active()).isTrue());
        assertThat(reports.lowStock(0, true, 20).products()).extracting(row -> row.productId()).containsExactly(beta);
        assertThat(reports.lowStock(5, false, 20).products()).extracting(row -> row.productId()).containsExactly(inactive);
        assertThat(reports.lowStock(5, true, 1).products()).hasSize(1);
        assertThat(reports.lowStock(0, false, 20).products()).isEmpty();
        assertThat(jdbc.queryForList("SELECT * FROM products ORDER BY id")).isEqualTo(before);
    }

    @Test
    void manualSummaryCountsOnlyManualTypesAndRespectsExactDateBoundariesAcrossAllProducts() {
        movement(alpha, "MANUAL_RESTOCK", 10, "2026-11-01T00:00:00Z", null);
        movement(inactive, "MANUAL_ADJUSTMENT", 5, "2026-11-01T23:59:59.999999Z", null);
        movement(alpha, "MANUAL_ADJUSTMENT", -3, "2026-11-02T00:00:00Z", null);
        movement(beta, "MANUAL_RESTOCK", 4, "2026-11-02T23:59:59.999999Z", null);
        movement(alpha, "MANUAL_RESTOCK", 100, "2026-10-31T23:59:59.999999Z", null);
        movement(alpha, "MANUAL_ADJUSTMENT", -30, "2026-11-03T00:00:00Z", null);
        long order = order("CANCELLED", "2026-11-01T12:00:00Z", List.of(new Item(alpha, 1, "1.00")));
        movement(alpha, "ORDER_DEDUCTION", -1, "2026-11-01T12:00:00Z", order);
        movement(alpha, "ORDER_CANCELLATION", 1, "2026-11-01T12:01:00Z", order);
        jdbc.update(com.example.ordermanagement.support.SkuFixtures.withVariant("INSERT INTO stock_movements(product_id,movement_type,quantity_delta,stock_before,stock_after,created_at) VALUES (?,'INITIAL_STOCK',100,0,100,?)"),
                beta, Timestamp.from(Instant.parse("2026-11-01T12:00:00Z")));
        var result = reports.adjustments(FROM, TO);
        assertThat(result.period().dateBasis()).isEqualTo(ReportPeriod.DateBasis.STOCK_MOVEMENT_CREATED_AT);
        assertThat(result.movements()).hasSize(2);
        var adjustment = result.movements().getFirst();
        assertThat(adjustment.type()).isEqualTo(StockMovementType.MANUAL_ADJUSTMENT);
        assertThat(adjustment.movementCount()).isEqualTo(2);
        assertThat(adjustment.addedQuantity()).isEqualTo(5);
        assertThat(adjustment.removedQuantity()).isEqualTo(3);
        assertThat(adjustment.netQuantity()).isEqualTo(2);
        var restock = result.movements().getLast();
        assertThat(restock.movementCount()).isEqualTo(2);
        assertThat(restock.addedQuantity()).isEqualTo(14);
        assertThat(restock.removedQuantity()).isZero();
        assertThat(restock.netQuantity()).isEqualTo(14);
    }

    @Test
    void largeManualQuantitiesUseLongArithmeticIncludingNegativeDeltaMagnitudes() {
        for (int row = 0; row < 2; row++) {
            jdbc.update(com.example.ordermanagement.support.SkuFixtures.withVariant("INSERT INTO stock_movements(product_id,movement_type,quantity_delta,stock_before,stock_after,reason,created_at) "
                    + "VALUES (?,'MANUAL_ADJUSTMENT',?,0,?,'Large adjustment','2026-11-01T00:00:00Z')"), alpha, Integer.MAX_VALUE, Integer.MAX_VALUE);
            jdbc.update(com.example.ordermanagement.support.SkuFixtures.withVariant("INSERT INTO stock_movements(product_id,movement_type,quantity_delta,stock_before,stock_after,reason,created_at) "
                    + "VALUES (?,'MANUAL_ADJUSTMENT',?,?,0,'Large reduction','2026-11-01T00:00:00Z')"), alpha, -Integer.MAX_VALUE, Integer.MAX_VALUE);
        }
        var result = reports.adjustments(FROM, TO).movements().getFirst();
        assertThat(result.addedQuantity()).isEqualTo(4294967294L);
        assertThat(result.removedQuantity()).isEqualTo(4294967294L);
        assertThat(result.netQuantity()).isZero();
    }

    @Test
    void emptyReportsReturnZeroMoneyAllStatusKeysTwoManualTypesAndEmptyLists() {
        var result = reports.summary(FROM, TO);
        assertThat(result.totalOrders()).isZero();
        assertThat(result.ordersByStatus()).hasSize(5).allSatisfy((key, count) -> assertThat(count).isZero());
        assertThat(result.deliveredOrders()).isZero();
        assertThat(result.deliveredOrderValue()).isEqualByComparingTo("0.00");
        assertThat(result.averageDeliveredOrderValue()).isEqualByComparingTo("0.00");
        assertThat(reports.daily(FROM, TO, 31).days()).isEmpty();
        assertThat(reports.topProducts(FROM, TO, 10).products()).isEmpty();
        assertThat(reports.adjustments(FROM, TO).movements()).hasSize(2).allSatisfy(row -> {
            assertThat(row.movementCount()).isZero();
            assertThat(row.addedQuantity()).isZero();
            assertThat(row.removedQuantity()).isZero();
            assertThat(row.netQuantity()).isZero();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"sales/summary", "sales/daily", "sales/top-products", "inventory/low-stock", "inventory/adjustments"})
    void actualJwtAuthorizationAllowsOnlyAdminAndServiceGuardAlsoRejectsCustomers(String path) throws Exception {
        long customer = jdbc.queryForObject("INSERT INTO app_users(email,password_hash,role,created_at) VALUES (?,?,'CUSTOMER',now()) "
                + "ON CONFLICT(email) DO UPDATE SET email=EXCLUDED.email RETURNING id", Long.class, "report-customer@example.com", TestSecurity.PASSWORD_HASH);
        String customerToken = tokens.issue(users.findById(customer).orElseThrow()).accessToken();
        String adminToken = tokens.issue(users.findById(adminId).orElseThrow()).accessToken();
        mvc.perform(get("/api/admin/reports/" + path).with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous()))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/reports/" + path).header("Authorization", "Bearer " + customerToken)).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/reports/" + path).header("Authorization", "Bearer " + adminToken)
                        .param("from", "2026-11-01").param("to", "2026-11-02"))
                .andExpect(status().isOk());
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                Long.toString(customer), null, List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER"))));
        try { assertThatThrownBy(() -> call(path)).isInstanceOf(AccessDeniedException.class); }
        finally { authenticateAdmin(); }
    }

    @ParameterizedTest
    @CsvSource({"sales/summary,2026-11-03,2026-11-01", "sales/daily,2024-01-01,2025-01-01",
            "sales/top-products,0000-01-01,0001-01-01", "inventory/adjustments,9999-12-31,+10000-01-01"})
    void semanticRangeValidationReturns400BeforeReachingPostgres(String path, String from, String to) throws Exception {
        mvc.perform(get("/api/admin/reports/" + path).param("from", from).param("to", to))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void eachReportUsesOneScalarSqlStatementAndNeverLoadsJpaEntitiesOrCollections() {
        salesFixture();
        var stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.clear();
        clearInvocations(namedJdbc);
        reports.summary(FROM, TO);
        reports.daily(FROM, TO, 31);
        reports.topProducts(FROM, TO, 10);
        reports.lowStock(5, true, 20);
        reports.adjustments(FROM, TO);
        verify(namedJdbc, times(1)).queryForObject(eq(AdminReportRepository.SUMMARY_SQL), any(SqlParameterSource.class), any(RowMapper.class));
        for (String sql : List.of(AdminReportRepository.DAILY_SQL, AdminReportRepository.TOP_PRODUCTS_SQL,
                AdminReportRepository.LOW_STOCK_SQL, AdminReportRepository.ADJUSTMENTS_SQL)) {
            verify(namedJdbc, times(1)).query(eq(sql), any(SqlParameterSource.class), any(RowMapper.class));
        }
        assertThat(stats.getEntityLoadCount()).isZero();
        assertThat(stats.getCollectionLoadCount()).isZero();
    }

    @Test
    void explainActualReportQueriesOnRepresentativeDataWithoutMakingThroughputClaims() throws Exception {
        jdbc.execute("""
                INSERT INTO customer_orders(status,total_amount,created_at)
                SELECT CASE WHEN n%20=0 THEN 'DELIVERED' ELSE 'CONFIRMED' END,1,
                       '2026-01-01T00:00:00Z'::timestamptz+n*interval '1 minute'
                FROM generate_series(1,50000) n
                """);
        jdbc.update("UPDATE customer_orders SET currency='VND',shipping_fee=0,payable_amount=total_amount");
        jdbc.update(com.example.ordermanagement.support.SkuFixtures.withVariant("INSERT INTO order_items(order_id,product_id,quantity,unit_price,subtotal) SELECT id,?,1,1,1 FROM customer_orders"), alpha);
        jdbc.update(com.example.ordermanagement.support.SkuFixtures.withVariant("""
                INSERT INTO stock_movements(product_id,movement_type,quantity_delta,stock_before,stock_after,reference_order_id,reason,created_at)
                SELECT ?,CASE WHEN id%100=0 THEN 'MANUAL_RESTOCK' WHEN id%100=50 THEN 'MANUAL_ADJUSTMENT' ELSE 'ORDER_DEDUCTION' END,
                       CASE WHEN id%100=0 THEN 1 ELSE -1 END,100,CASE WHEN id%100=0 THEN 101 ELSE 99 END,
                       CASE WHEN id%100 IN (0,50) THEN NULL ELSE id END,
                       CASE WHEN id%100 IN (0,50) THEN 'Plan fixture' ELSE NULL END,created_at
                FROM customer_orders
                """), alpha);
        jdbc.execute("""
                INSERT INTO products(name,active)
                SELECT 'Plan product '||n,true FROM generate_series(1,10000) n
                """);
        jdbc.execute("INSERT INTO product_variants(product_id,sku,price,stock_quantity) SELECT id,'PLAN-'||id,1,CASE WHEN id%1000=0 THEN 0 ELSE 100 END FROM products p WHERE NOT EXISTS(SELECT 1 FROM product_variants v WHERE v.product_id=p.id)");
        for (String table : List.of("products", "product_variants", "customer_orders", "order_items", "stock_movements")) { jdbc.execute("ANALYZE " + table); }
        var window = new ReportWindow(LocalDate.of(2026, 1, 15), LocalDate.of(2026, 1, 15));
        var parameters = AdminReportRepository.parameters(window).addValue("limit", 20).addValue("threshold", 5).addValue("active", true);
        Map<String, String> queries = new LinkedHashMap<>();
        queries.put("summary", AdminReportRepository.SUMMARY_SQL);
        queries.put("daily", AdminReportRepository.DAILY_SQL);
        queries.put("top-products", AdminReportRepository.TOP_PRODUCTS_SQL);
        queries.put("low-stock", AdminReportRepository.LOW_STOCK_SQL);
        queries.put("adjustments", AdminReportRepository.ADJUSTMENTS_SQL);
        StringBuilder plans = new StringBuilder();
        String withoutManualIndex = new TransactionTemplate(transactions).execute(status -> {
            jdbc.execute("DROP INDEX idx_stock_movements_manual_time");
            String plan = String.join("\n", namedJdbc.queryForList("EXPLAIN (ANALYZE,BUFFERS) " + AdminReportRepository.ADJUSTMENTS_SQL, parameters, String.class));
            status.setRollbackOnly(); // PostgreSQL transactional DDL restores the index before the after-plan.
            return plan;
        });
        assertThat(withoutManualIndex).doesNotContain("idx_stock_movements_manual_time");
        plans.append("adjustments WITHOUT new index (DDL rolled back)\n").append(withoutManualIndex).append("\n\n");
        for (var query : queries.entrySet()) {
            String plan = String.join("\n", namedJdbc.queryForList("EXPLAIN (ANALYZE,BUFFERS) " + query.getValue(), parameters, String.class));
            assertThat(plan).contains("Execution Time:");
            if (query.getKey().equals("adjustments")) { assertThat(plan).contains("idx_stock_movements_manual_time"); }
            plans.append(query.getKey()).append("\n").append(plan).append("\n\n");
        }
        Files.writeString(Path.of("target/admin-report-explain.txt"), plans.toString());
        assertThat(reports.summary(window.from(), window.to()).totalOrders()).isEqualTo(1440);
        assertThat(reports.summary(window.from(), window.to()).deliveredOrders()).isEqualTo(72);
    }

    private List<Long> salesFixture() {
        var ids = new ArrayList<Long>();
        ids.add(order("DELIVERED", "2026-11-01T00:00:00Z", List.of(new Item(alpha, 2, "0.10"), new Item(beta, 1, "1.00"))));
        ids.add(order("DELIVERED", "2026-11-01T23:59:59.999999Z", List.of(new Item(beta, 1, "2.00"))));
        ids.add(order("DELIVERED", "2026-11-02T00:00:00Z", List.of(new Item(inactive, 3, "5.00"))));
        for (String status : List.of("CREATED", "CONFIRMED", "SHIPPED", "CANCELLED")) {
            order(status, "2026-11-01T12:00:00Z", List.of(new Item(alpha, 100, "100.00")));
        }
        order("DELIVERED", "2026-10-31T23:59:59.999999Z", List.of(new Item(alpha, 100, "100.00")));
        order("DELIVERED", "2026-11-03T00:00:00Z", List.of(new Item(alpha, 100, "100.00")));
        return ids;
    }

    private long product(String name, String price, int stock, boolean active) {
        return com.example.ordermanagement.support.SkuFixtures.product(jdbc,name,new BigDecimal(price),stock,active);
    }

    private long order(String status, String instant, List<Item> items) {
        BigDecimal total = items.stream().map(item -> new BigDecimal(item.price()).multiply(BigDecimal.valueOf(item.quantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        long id = jdbc.queryForObject("INSERT INTO customer_orders(status,total_amount,created_at) VALUES (?,?,?) RETURNING id", Long.class,
                status, total, Timestamp.from(Instant.parse(instant)));
        jdbc.update("UPDATE customer_orders SET currency='VND',shipping_fee=0,payable_amount=total_amount WHERE id=?",id);
        for (Item item : items) {
            BigDecimal price = new BigDecimal(item.price());
            jdbc.update("UPDATE customer_orders SET currency='VND',shipping_fee=0,payable_amount=total_amount");
        jdbc.update(com.example.ordermanagement.support.SkuFixtures.withVariant("INSERT INTO order_items(order_id,product_id,quantity,unit_price,subtotal) VALUES (?,?,?,?,?)"), id, item.product(),
                    item.quantity(), price, price.multiply(BigDecimal.valueOf(item.quantity())));
        }
        return id;
    }

    private void movement(long product, String type, int delta, String instant, Long order) {
        jdbc.update(com.example.ordermanagement.support.SkuFixtures.withVariant("INSERT INTO stock_movements(product_id,movement_type,quantity_delta,stock_before,stock_after,reference_order_id,reason,created_at) VALUES (?,?,?,100,?,?,?,?)"),
                product, type, delta, 100 + delta, order, type.startsWith("MANUAL") ? "Report fixture" : null, Timestamp.from(Instant.parse(instant)));
    }

    private void call(String path) {
        switch (path) {
            case "sales/summary" -> reports.summary(FROM, TO);
            case "sales/daily" -> reports.daily(FROM, TO, 31);
            case "sales/top-products" -> reports.topProducts(FROM, TO, 10);
            case "inventory/low-stock" -> reports.lowStock(5, true, 20);
            case "inventory/adjustments" -> reports.adjustments(FROM, TO);
            default -> throw new IllegalArgumentException(path);
        }
    }
}
