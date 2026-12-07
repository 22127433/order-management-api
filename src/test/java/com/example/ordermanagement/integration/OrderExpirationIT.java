package com.example.ordermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.ordermanagement.common.ConflictException;
import com.example.ordermanagement.inventory.RestockRequest;
import com.example.ordermanagement.order.CreateOrderRequest;
import com.example.ordermanagement.order.IdempotentOrderService;
import com.example.ordermanagement.order.OrderCancellation;
import com.example.ordermanagement.order.OrderExpirationProperties;
import com.example.ordermanagement.order.OrderExpirationScheduler;
import com.example.ordermanagement.order.OrderExpirationService;
import com.example.ordermanagement.order.OrderExpirationWorker;
import com.example.ordermanagement.order.OrderRepository;
import com.example.ordermanagement.order.OrderService;
import com.example.ordermanagement.order.OrderStatus;
import com.example.ordermanagement.order.OrderStatusActorType;
import com.example.ordermanagement.order.OrderStatusHistoryQuery;
import com.example.ordermanagement.product.ProductRequest;
import com.example.ordermanagement.product.ProductService;
import com.example.ordermanagement.support.AuthenticatedIntegrationTest;
import jakarta.persistence.EntityManagerFactory;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(properties = {"app.order-expiration.batch-size=2", "spring.jpa.properties.hibernate.generate_statistics=true"})
@Testcontainers
class OrderExpirationIT extends AuthenticatedIntegrationTest {
    private static final Instant NOW = Instant.parse("2026-11-28T12:00:00Z");
    private static final Instant CUTOFF = NOW.minusSeconds(1800);
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired private OrderService orders;
    @Autowired private OrderRepository repository;
    @Autowired private OrderExpirationService expiration;
    @Autowired private OrderExpirationWorker worker;
    @Autowired private OrderExpirationProperties properties;
    @Autowired private IdempotentOrderService idempotent;
    @Autowired private ProductService products;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactions;
    @Autowired private EntityManagerFactory entityManagerFactory;
    @MockitoBean private Clock clock;
    @MockitoSpyBean private OrderCancellation cancellation;
    private long productId;

    @BeforeEach
    void fixtures() {
        jdbc.execute("TRUNCATE order_idempotency,stock_movements,order_items,customer_orders,products RESTART IDENTITY CASCADE");
        when(clock.instant()).thenReturn(NOW);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        productId = products.create(new ProductRequest("Expiration fixture", null, new BigDecimal("2.50"), 100)).id();
    }

    @Test
    void exactDeadlineExpiresButNewerAndConfirmedOrdersDoNotAndBackgroundNeedsNoPrincipal() throws Exception {
        long old = createAt(CUTOFF.minusSeconds(1));
        long boundary = createAt(CUTOFF);
        long recent = createAt(CUTOFF.plusNanos(1000)); // PostgreSQL stores microseconds.
        long confirmed = createAt(CUTOFF.minusSeconds(10));
        orders.confirm(confirmed);
        assertThat(properties.ttl()).isEqualTo(java.time.Duration.ofMinutes(30));
        assertThat(sweep()).isEqualTo(new OrderExpirationService.SweepResult(2, 0, 0));
        assertThat(state(old)).isEqualTo("CANCELLED");
        assertThat(state(boundary)).isEqualTo("CANCELLED");
        assertThat(state(recent)).isEqualTo("CREATED");
        assertThat(state(confirmed)).isEqualTo("CONFIRMED");
        assertThat(stock(productId)).isEqualTo(96);
        var event = orders.statusHistory(boundary, new OrderStatusHistoryQuery(0, 20)).content().getLast();
        assertThat(event.previousStatus()).isEqualTo(OrderStatus.CREATED);
        assertThat(event.newStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(event.actorType()).isEqualTo(OrderStatusActorType.SYSTEM);
        assertThat(event.performedById()).isNull();
        assertThat(event.changedAt()).isEqualTo(NOW);
        assertThat(event.reason()).isEqualTo("Unconfirmed order expired");
        mvc.perform(get("/api/orders/{id}/status-history", boundary)).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[1].actorType").value("SYSTEM"))
                .andExpect(jsonPath("$.content[1].performedById").isEmpty());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_movements WHERE movement_type='ORDER_CANCELLATION'", Long.class)).isEqualTo(2);
    }

    @Test
    void repeatedSweepsAndIdempotentReplayNeverRestoreStockOrCreateEventsTwice() {
        var created = idempotent.create("expiry-retry", request(productId));
        long id = created.response().id();
        jdbc.update("UPDATE customer_orders SET created_at=? WHERE id=?", Timestamp.from(CUTOFF), id);
        assertThat(sweep().cancelled()).isEqualTo(1);
        var after = snapshot();
        var scheduler = new OrderExpirationScheduler(expiration);
        for (int run = 0; run < 3; run++) {
            scheduler.run(); // Real scheduler entry point; no wall-clock wait or background timer in this test.
            assertThat(sweep()).isEqualTo(new OrderExpirationService.SweepResult(0, 0, 0));
            assertThat(worker.expire(id, CUTOFF)).isFalse();
        }
        var replay = idempotent.create("expiry-retry", request(productId));
        assertThat(replay.replayed()).isTrue();
        assertThat(replay.response()).isEqualTo(created.response());
        assertThat(replay.response().status()).isEqualTo(OrderStatus.CREATED); // Original creation receipt, deliberately immutable.
        assertThat(orders.getById(id).status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(stock(productId)).isEqualTo(100);
        assertThat(snapshot()).isEqualTo(after);
    }

    @Test
    void keysetProcessesEveryBatchAndContinuesPastOverflowThenRetriesItAfterStockIsCorrected() {
        long poisoned = createAt(CUTOFF);
        products.restock(productId, new RestockRequest(Integer.MAX_VALUE - 98, "Overflow fixture"));
        long other = products.create(new ProductRequest("Other", null, BigDecimal.ONE, 20)).id();
        var ids = new java.util.ArrayList<Long>();
        for (int count = 0; count < 5; count++) {
            long id = orders.create(request(other)).id();
            jdbc.update("UPDATE customer_orders SET created_at=? WHERE id=?", Timestamp.from(CUTOFF), id);
            ids.add(id);
        }
        assertThat(sweep()).isEqualTo(new OrderExpirationService.SweepResult(5, 0, 1));
        assertThat(state(poisoned)).isEqualTo("CREATED");
        assertThat(stock(productId)).isEqualTo(Integer.MAX_VALUE);
        assertThat(stock(other)).isEqualTo(20);
        assertThat(ids).allSatisfy(id -> assertThat(state(id)).isEqualTo("CANCELLED"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM order_status_history WHERE order_id=?", Long.class, poisoned)).isEqualTo(1);
        products.adjustStock(productId, new com.example.ordermanagement.inventory.AdjustStockRequest(-2, "Correct overflow fixture"));
        assertThat(sweep()).isEqualTo(new OrderExpirationService.SweepResult(1, 0, 0));
        assertThat(stock(productId)).isEqualTo(Integer.MAX_VALUE);
    }

    @Test
    void legacyUnownedAndInactiveMultiProductOrderCanStillExpire() {
        long second = products.create(new ProductRequest("Second", null, BigDecimal.ONE, 5)).id();
        long order = orders.create(new CreateOrderRequest(List.of(new CreateOrderRequest.Item(second, 3),
                new CreateOrderRequest.Item(productId, 2)))).id();
        jdbc.update("UPDATE customer_orders SET created_at=?,user_id=NULL WHERE id=?", Timestamp.from(CUTOFF), order);
        products.changeAvailability(productId, new com.example.ordermanagement.product.ProductAvailabilityRequest(false));
        assertThat(sweep().cancelled()).isEqualTo(1);
        assertThat(stock(productId)).isEqualTo(100);
        assertThat(stock(second)).isEqualTo(5);
        assertThat(state(order)).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_movements WHERE reference_order_id=? AND movement_type='ORDER_CANCELLATION'", Long.class, order)).isEqualTo(2);
    }

    @ParameterizedTest
    @CsvSource({"stock_movements,INSERT", "order_status_history,INSERT", "product_variants,UPDATE", "customer_orders,UPDATE"})
    void failureAtEachWriteRollsBackStockStatusAndBothHistoriesAndAllowsRetry(String table, String operation) {
        long id = createAt(CUTOFF);
        var before = snapshot();
        jdbc.execute("""
                CREATE FUNCTION test_reject_expiration() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN RAISE EXCEPTION 'Forced expiration failure' USING ERRCODE='23514'; END; $$
                """);
        jdbc.execute("CREATE TRIGGER test_reject_expiration BEFORE " + operation + " ON " + table
                + " FOR EACH ROW EXECUTE FUNCTION test_reject_expiration()");
        try {
            assertThatThrownBy(() -> worker.expire(id, CUTOFF)).isInstanceOf(DataIntegrityViolationException.class);
            assertThat(snapshot()).isEqualTo(before);
            assertThat(sweep()).isEqualTo(new OrderExpirationService.SweepResult(0, 0, 1));
            assertThat(snapshot()).isEqualTo(before);
        } finally {
            jdbc.execute("DROP TRIGGER test_reject_expiration ON " + table);
            jdbc.execute("DROP FUNCTION test_reject_expiration()");
        }
        assertThat(sweep().cancelled()).isEqualTo(1);
        assertThat(stock(productId)).isEqualTo(100);
        assertThat(state(id)).isEqualTo("CANCELLED");
    }

    @ParameterizedTest
    @CsvSource({"confirm,expire", "expire,confirm", "cancel,expire", "expire,cancel", "expire,expire", "expire,sweep", "sweep,sweep"})
    void concurrentConfirmationCancellationAndSchedulersSerializeOnTheOrderLock(String first, String second) throws Exception {
        long id = createAt(CUTOFF);
        CountDownLatch holdingLock = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean gate = new AtomicBoolean();
        if (!first.equals("confirm")) {
            doAnswer(invocation -> {
                Object result = invocation.callRealMethod();
                if (gate.compareAndSet(false, true)) {
                    holdingLock.countDown();
                    await(release);
                }
                return result;
            // Stub the spy target, not its MANDATORY transaction interceptor during test setup.
            }).when(AopTestUtils.<OrderCancellation>getUltimateTargetObject(cancellation)).restoreStockAndCancel(any());
        }
        try (var executor = authenticatedExecutor(2)) {
            var one = executor.submit(() -> {
                if (!first.equals("confirm")) { return perform(first, id); }
                return new TransactionTemplate(transactions).execute(status -> {
                    boolean result = perform(first, id);
                    holdingLock.countDown();
                    await(release);
                    return result;
                });
            });
            try {
                assertThat(holdingLock.await(10, TimeUnit.SECONDS)).isTrue();
                var two = executor.submit((Callable<Boolean>) () -> perform(second, id));
                try {
                    assertThat(awaitOrderLockWait()).as("losing request really waits for PostgreSQL's row lock").isTrue();
                    assertThat(two.isDone()).isFalse();
                } finally { release.countDown(); }
                assertThat(one.get(10, TimeUnit.SECONDS)).isTrue();
                assertThat(two.get(10, TimeUnit.SECONDS)).isFalse();
            } finally { release.countDown(); }
        }
        boolean confirmed = first.equals("confirm");
        assertThat(state(id)).isEqualTo(confirmed ? "CONFIRMED" : "CANCELLED");
        assertThat(stock(productId)).isEqualTo(confirmed ? 98 : 100);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_movements WHERE reference_order_id=? AND movement_type='ORDER_CANCELLATION'", Long.class, id))
                .isEqualTo(confirmed ? 0 : 1);
        var history = orders.statusHistory(id, new OrderStatusHistoryQuery(0, 20)).content();
        assertThat(history).hasSize(2);
        assertThat(history.getLast().actorType()).isEqualTo(List.of("expire", "sweep").contains(first)
                ? OrderStatusActorType.SYSTEM : OrderStatusActorType.USER);
    }

    @Test
    void candidateQueryUsesScalarProjectionAndPartialIndexOnRepresentativeData() throws Exception {
        jdbc.execute("""
                INSERT INTO customer_orders(status,total_amount,created_at)
                SELECT CASE WHEN n > 19980 THEN 'CREATED' ELSE 'CONFIRMED' END, 0,
                '2026-11-01T00:00:00Z'::timestamptz + n * interval '1 second'
                FROM generate_series(1,20000) n
                """);
        jdbc.execute("ANALYZE customer_orders");
        var statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
        var first = repository.findExpirationCandidates(CUTOFF, PageRequest.of(0, 2));
        var next = repository.findExpirationCandidatesAfter(CUTOFF, first.getLast().createdAt(), first.getLast().id(), PageRequest.of(0, 2));
        assertThat(first).hasSize(2);
        assertThat(next).hasSize(2).doesNotContainAnyElementsOf(first);
        assertThat(statistics.getEntityLoadCount()).isZero();
        assertThat(statistics.getCollectionLoadCount()).isZero();
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(2);
        String plan = String.join("\n", jdbc.queryForList("""
                EXPLAIN (ANALYZE, BUFFERS) SELECT id,created_at FROM customer_orders
                WHERE status='CREATED' AND created_at <= '2026-11-28T11:30:00Z'
                ORDER BY created_at,id LIMIT 2
                """, String.class));
        Files.writeString(Path.of("target/order-expiration-explain.txt"), plan);
        assertThat(plan).contains("idx_orders_expiration");
    }

    @Test
    void databaseRestrictsSystemAttributionToCancellationWithoutAUser() {
        long id = createAt(CUTOFF);
        String sql = "INSERT INTO order_status_history(order_id,previous_status,new_status,changed_at,performed_by_id,actor_type,reason) VALUES (?,?,?,now(),?,?,?)";
        for (Object[] invalid : List.of(
                new Object[]{id, "CREATED", "CANCELLED", adminId, "SYSTEM", "Expired"},
                new Object[]{id, "CREATED", "CANCELLED", null, "USER", "Cancelled"},
                new Object[]{id, "CREATED", "CONFIRMED", null, "SYSTEM", "Expired"},
                new Object[]{id, null, "CREATED", null, "SYSTEM", "Expired"},
                new Object[]{id, "CREATED", "CANCELLED", null, "SYSTEM", null},
                new Object[]{id, "CREATED", "CANCELLED", null, "UNKNOWN", "Expired"})) {
            assertThatThrownBy(() -> jdbc.update(sql, invalid)).isInstanceOf(DataIntegrityViolationException.class);
        }
        assertThat(sweep().cancelled()).isEqualTo(1);
    }

    private OrderExpirationService.SweepResult sweep() {
        SecurityContextHolder.clearContext();
        try { return expiration.expireOrders(); } finally { authenticateAdmin(); }
    }

    private boolean perform(String action, long id) {
        try {
            return switch (action) {
                case "expire" -> {
                    SecurityContextHolder.clearContext();
                    yield worker.expire(id, CUTOFF);
                }
                case "sweep" -> sweep().cancelled() > 0;
                case "confirm" -> { orders.confirm(id); yield true; }
                case "cancel" -> { orders.cancel(id); yield true; }
                default -> throw new IllegalArgumentException(action);
            };
        } catch (ConflictException exception) { return false; }
    }

    private long createAt(Instant createdAt) {
        long id = orders.create(request(productId)).id();
        jdbc.update("UPDATE customer_orders SET created_at=? WHERE id=?", Timestamp.from(createdAt), id);
        return id;
    }

    private CreateOrderRequest request(long id) { return new CreateOrderRequest(List.of(new CreateOrderRequest.Item(id, 2))); }
    private String state(long id) { return jdbc.queryForObject("SELECT status FROM customer_orders WHERE id=?", String.class, id); }
    private int stock(long id) { return jdbc.queryForObject("SELECT stock_quantity FROM product_variants WHERE product_id=?", Integer.class, id); }

    private Map<String, List<Map<String, Object>>> snapshot() {
        Map<String, List<Map<String, Object>>> result = new LinkedHashMap<>();
        for (String table : List.of("products", "customer_orders", "order_items", "stock_movements", "order_status_history", "order_idempotency")) {
            result.put(table, jdbc.queryForList("SELECT * FROM " + table + " ORDER BY id"));
        }
        return result;
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) { throw new IllegalStateException("Transaction barrier timed out"); }
        } catch (InterruptedException exception) { Thread.currentThread().interrupt(); throw new IllegalStateException(exception); }
    }

    private boolean awaitOrderLockWait() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        var pause = new CountDownLatch(1);
        do {
            if (Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT count(*)>0 FROM pg_stat_activity WHERE datname=current_database()
                    AND pid<>pg_backend_pid() AND wait_event_type='Lock' AND query LIKE '%customer_orders%'
                    """, Boolean.class))) { return true; }
            // Only poll DB lock observability; expiration time itself comes exclusively from the fixed Clock.
            pause.await(25, TimeUnit.MILLISECONDS);
        } while (System.nanoTime() < deadline);
        return false;
    }
}
