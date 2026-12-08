package com.example.ordermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.ordermanagement.auth.UserRepository;
import com.example.ordermanagement.common.ConflictException;
import com.example.ordermanagement.order.CreateOrderRequest;
import com.example.ordermanagement.order.IdempotentOrderService;
import com.example.ordermanagement.order.OrderService;
import com.example.ordermanagement.order.OrderStatus;
import com.example.ordermanagement.order.OrderStatusHistoryQuery;
import com.example.ordermanagement.order.OrderStatusHistoryResponse;
import com.example.ordermanagement.product.ProductRequest;
import com.example.ordermanagement.product.ProductService;
import com.example.ordermanagement.security.TokenService;
import com.example.ordermanagement.support.AuthenticatedIntegrationTest;
import com.example.ordermanagement.support.TestSecurity;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class OrderStatusHistoryIT extends AuthenticatedIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired private OrderService orders;
    @Autowired private IdempotentOrderService idempotent;
    @Autowired private ProductService products;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private UserRepository users;
    @Autowired private TokenService tokens;
    @Autowired private PlatformTransactionManager transactions;
    private long productId;
    private long aliceId;
    private long bobId;
    private String aliceToken;
    private String bobToken;
    private String adminToken;

    @BeforeEach
    void fixtures() {
        jdbc.execute("TRUNCATE order_idempotency,stock_movements,order_items,customer_orders,products RESTART IDENTITY CASCADE");
        aliceId = customer("history-alice@example.com");
        bobId = customer("history-bob@example.com");
        aliceToken = token(aliceId);
        bobToken = token(bobId);
        adminToken = token(adminId);
        productId = products.create(new ProductRequest("History fixture", null, new BigDecimal("2.50"), 10)).id();
    }

    @Test
    void creationAndFulfillmentRecordSnapshotsWithActualActorsAndReasons() throws Exception {
        long orderId = createThroughHttp(aliceToken);
        assertThat(history(orderId)).hasSize(1);
        assertThat(history(orderId).getFirst().previousStatus()).isNull();
        assertThat(history(orderId).getFirst().newStatus()).isEqualTo(OrderStatus.CREATED);
        assertThat(history(orderId).getFirst().performedById()).isEqualTo(aliceId);
        assertThat(history(orderId).getFirst().changedAt()).isEqualTo(orders.getById(orderId).createdAt());
        for (String action : List.of("confirm", "ship", "deliver")) {
            mvc.perform(post("/api/orders/{id}/{action}", orderId, action).header("Authorization", "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\" " + action + " verified \"}"))
                    .andExpect(status().isOk());
        }
        var history = history(orderId);
        assertThat(history).extracting(OrderStatusHistoryResponse::newStatus)
                .containsExactly(OrderStatus.CREATED, OrderStatus.CONFIRMED, OrderStatus.SHIPPED, OrderStatus.DELIVERED);
        assertThat(history).extracting(OrderStatusHistoryResponse::previousStatus)
                .containsExactly(null, OrderStatus.CREATED, OrderStatus.CONFIRMED, OrderStatus.SHIPPED);
        assertThat(history.subList(1, 4)).allSatisfy(event -> {
            assertThat(event.performedById()).isEqualTo(adminId);
            assertThat(event.changedAt()).isNotNull();
            assertThat(event.reason()).endsWith("verified").doesNotStartWith(" ");
        });
        assertThat(stock()).isEqualTo(8);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_movements WHERE movement_type='ORDER_DEDUCTION'", Long.class)).isEqualTo(1);
    }

    @Test
    void cancellationRecordsOnceAndInvalidOrRepeatedTransitionsAddNothing() throws Exception {
        long orderId = createThroughHttp(aliceToken);
        mvc.perform(post("/api/orders/{id}/cancel", orderId).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Customer requested cancellation\"}"))
                .andExpect(status().isOk());
        var before = databaseState();
        for (String action : List.of("cancel", "confirm", "ship", "deliver")) {
            mvc.perform(post("/api/orders/{id}/{action}", orderId, action)).andExpect(status().isConflict());
        }
        assertThat(databaseState()).isEqualTo(before);
        assertThat(history(orderId)).extracting(OrderStatusHistoryResponse::newStatus)
                .containsExactly(OrderStatus.CREATED, OrderStatus.CANCELLED);
        assertThat(history(orderId).getLast().reason()).isEqualTo("Customer requested cancellation");
        assertThat(stock()).isEqualTo(10);
    }

    @Test
    void idempotentReplaysAndFailedCreationDoNotDuplicateHistory() {
        var created = idempotent.create("history-key", orderRequest());
        orders.confirm(created.response().id());
        var before = databaseState();
        assertThat(idempotent.create("history-key", orderRequest()).replayed()).isTrue();
        assertThatThrownBy(() -> idempotent.create("history-key", new CreateOrderRequest(List.of(
                new CreateOrderRequest.Item(productId, 1))))).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> idempotent.create("insufficient", new CreateOrderRequest(List.of(
                new CreateOrderRequest.Item(productId, 100))))).isInstanceOf(ConflictException.class);
        assertThat(databaseState()).isEqualTo(before);
        assertThat(history(created.response().id())).hasSize(2);
    }

    @Test
    void realJwtOwnershipProtectsHistoryAndLegacyOrdersRemainAdminOnly() throws Exception {
        long aliceOrder = createThroughHttp(aliceToken);
        long bobOrder = createThroughHttp(bobToken);
        mvc.perform(get("/api/orders/{id}/status-history", aliceOrder).header("Authorization", "Bearer " + aliceToken)
                        .param("userId", Long.toString(bobId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content[0].performedById").value(aliceId));
        mvc.perform(get("/api/orders/{id}/status-history", bobOrder).header("Authorization", "Bearer " + aliceToken))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/orders/{id}/status-history", aliceOrder).header("Authorization", "Bearer " + bobToken))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/orders/{id}/status-history", aliceOrder).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());
        mvc.perform(get("/api/orders/{id}/status-history", aliceOrder)
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous()))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/orders/999/status-history")).andExpect(status().isNotFound());

        long legacy = jdbc.queryForObject("INSERT INTO customer_orders(status,total_amount,created_at) VALUES ('CREATED',0,now()) RETURNING id", Long.class);
        mvc.perform(get("/api/orders/{id}/status-history", legacy)).andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty()).andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get("/api/orders/{id}/status-history", legacy).header("Authorization", "Bearer " + aliceToken))
                .andExpect(status().isNotFound());
        orders.confirm(legacy, "Legacy order reviewed");
        assertThat(history(legacy)).hasSize(1);
        assertThat(history(legacy).getFirst().previousStatus()).isEqualTo(OrderStatus.CREATED);
        assertThat(history(legacy).getFirst().performedById()).isEqualTo(adminId);

        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                Long.toString(aliceId), null, List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER"))));
        try {
            assertThatThrownBy(() -> orders.statusHistory(bobOrder, new OrderStatusHistoryQuery(0, 20)))
                    .isInstanceOf(com.example.ordermanagement.common.ResourceNotFoundException.class);
            assertThatThrownBy(() -> orders.confirm(aliceOrder, "Forged transition")).isInstanceOf(AccessDeniedException.class);
        } finally { authenticateAdmin(); }
    }

    @Test
    void historyPaginationUsesEventIdsEvenForEqualTimestampsAndHasNoWriteApi() throws Exception {
        long order = createThroughHttp(aliceToken);
        orders.confirm(order);
        orders.ship(order);
        orders.deliver(order);
        jdbc.update("UPDATE order_status_history SET changed_at='2026-01-01T00:00:00Z' WHERE order_id=?", order);
        mvc.perform(get("/api/orders/{id}/status-history", order).header("Authorization", "Bearer " + aliceToken)
                        .param("page", "1").param("size", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content[0].newStatus").value("SHIPPED"))
                .andExpect(jsonPath("$.content[1].newStatus").value("DELIVERED"))
                .andExpect(jsonPath("$.totalElements").value(4)).andExpect(jsonPath("$.last").value(true));
        mvc.perform(get("/api/orders/{id}/status-history", order).param("page", "9").param("size", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content").isEmpty()).andExpect(jsonPath("$.totalElements").value(4));
        mvc.perform(get("/api/orders/{id}/status-history", order).param("page", "2147483647").param("size", "100"))
                .andExpect(status().isBadRequest());
        var before = databaseState();
        for (String method : List.of("POST", "PUT", "PATCH", "DELETE")) {
            mvc.perform(request(HttpMethod.valueOf(method), "/api/orders/" + order + "/status-history"))
                    .andExpect(status().isMethodNotAllowed());
            mvc.perform(request(HttpMethod.valueOf(method), "/api/orders/" + order + "/status-history")
                            .header("Authorization", "Bearer " + aliceToken)).andExpect(status().isForbidden());
        }
        assertThat(databaseState()).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"create", "confirm", "ship", "deliver", "cancel"})
    void historyInsertFailureRollsBackOrderStockMovementsAndReceiptThenAllowsRetry(String action) {
        long orderId = prepareAction(action);
        var before = databaseState();
        rejectWrites("order_status_history", "INSERT");
        try {
            assertThatThrownBy(() -> perform(action, orderId)).isInstanceOf(DataIntegrityViolationException.class);
        } finally { allowWrites("order_status_history"); }
        assertThat(databaseState()).isEqualTo(before);
        perform(action, orderId);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM order_status_history", Long.class))
                .isEqualTo(before.get("order_status_history").size() + 1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"create", "confirm", "ship", "deliver", "cancel"})
    void lateOrderOrStockUpdateFailureRollsBackEarlierHistoryInsert(String action) {
        long orderId = prepareAction(action);
        var before = databaseState();
        String table = action.equals("create") || action.equals("cancel") ? "product_variants" : "customer_orders";
        rejectWrites(table, "UPDATE");
        try {
            assertThatThrownBy(() -> perform(action, orderId)).isInstanceOf(DataIntegrityViolationException.class);
        } finally { allowWrites(table); }
        assertThat(databaseState()).isEqualTo(before);
        perform(action, orderId);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM order_status_history", Long.class))
                .isEqualTo(before.get("order_status_history").size() + 1);
    }

    @ParameterizedTest
    @CsvSource({"confirm,confirm,false", "cancel,cancel,false", "confirm,cancel,false", "cancel,confirm,false", "confirm,ship,true"})
    void concurrentTransitionsSerializeAndRecordOnlyCommittedSuccessfulEvents(String first, String second, boolean bothSucceed) throws Exception {
        long orderId = orders.create(orderRequest()).id();
        var results = overlap(() -> { perform(first, orderId); return true; }, () -> {
            if (bothSucceed) { perform(second, orderId); return true; }
            assertThatThrownBy(() -> perform(second, orderId)).isInstanceOf(ConflictException.class);
            return false;
        });
        assertThat(results).containsExactly(true, bothSucceed);
        assertThat(history(orderId)).hasSize(bothSucceed ? 3 : 2);
        assertThat(history(orderId)).extracting(OrderStatusHistoryResponse::newStatus).doesNotHaveDuplicates();
        assertThat(orders.getById(orderId).status()).isEqualTo(history(orderId).getLast().newStatus());
        assertThat(stock()).isEqualTo(first.equals("cancel") ? 10 : 8);
    }

    @Test
    void databaseConstraintsRejectInvalidTransitionsActorsAndDuplicates() {
        long orderId = orders.create(orderRequest()).id();
        long before = jdbc.queryForObject("SELECT count(*) FROM order_status_history", Long.class);
        String insert = "INSERT INTO order_status_history(order_id,previous_status,new_status,changed_at,performed_by_id,reason) VALUES (?,?,?,now(),?,?)";
        List<Object[]> invalid = List.of(
                new Object[]{orderId, null, "CONFIRMED", adminId, null},
                new Object[]{orderId, "CREATED", "DELIVERED", adminId, null},
                new Object[]{orderId, "DELIVERED", "CANCELLED", adminId, null},
                new Object[]{orderId, "UNKNOWN", "CONFIRMED", adminId, null},
                new Object[]{orderId, "CREATED", "CONFIRMED", null, null},
                new Object[]{orderId, "CREATED", "CONFIRMED", 999999L, null},
                new Object[]{999999L, null, "CREATED", adminId, null},
                new Object[]{orderId, "CREATED", "CONFIRMED", adminId, " "},
                new Object[]{orderId, "CREATED", "CONFIRMED", adminId, "x".repeat(501)},
                new Object[]{orderId, null, "CREATED", adminId, null});
        for (Object[] values : invalid) {
            assertThatThrownBy(() -> jdbc.update(insert, values)).isInstanceOf(DataIntegrityViolationException.class);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM order_status_history", Long.class)).isEqualTo(before);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM customer_orders WHERE id=?", orderId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private long customer(String email) {
        return jdbc.queryForObject("""
                INSERT INTO app_users(email,password_hash,role,created_at) VALUES (?,?,'CUSTOMER',now())
                ON CONFLICT(email) DO UPDATE SET email=EXCLUDED.email RETURNING id
                """, Long.class, email, TestSecurity.PASSWORD_HASH);
    }

    private String token(long id) { return tokens.issue(users.findById(id).orElseThrow()).accessToken(); }
    private int stock() { return Math.toIntExact(products.getById(productId).stockQuantity()); }
    private CreateOrderRequest orderRequest() { return new CreateOrderRequest(List.of(new CreateOrderRequest.Item(productId, 2))); }
    private List<OrderStatusHistoryResponse> history(long orderId) {
        return orders.statusHistory(orderId, new OrderStatusHistoryQuery(0, 100)).content();
    }

    private long createThroughHttp(String token) throws Exception {
        // Customer-owned history fixtures use the actual storefront checkout, not the ADMIN-only legacy API.
        jdbc.update("UPDATE product_variants SET currency='VND',price=250000 WHERE product_id=?", productId);
        long variant = jdbc.queryForObject("SELECT id FROM product_variants WHERE product_id=?", Long.class, productId);
        var address = Map.of("recipient", "Test Customer", "phone", "0900000000", "province", "Test Province",
                "district", "Test District", "ward", "Test Ward", "line1", "1 Test Street", "defaultAddress", true);
        String savedAddress = mvc.perform(post("/api/me/addresses").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(address)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String cart = mvc.perform(post("/api/cart/items").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("variantId", variant, "quantity", 2))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var request = Map.of("cartRevision", mapper.readTree(cart).path("revision").asLong(),
                "addressId", mapper.readTree(savedAddress).path("id").asLong(), "paymentMethod", "COD");
        String response = mvc.perform(post("/api/checkout").header("Authorization", "Bearer " + token)
                        .header("Idempotency-Key", "history-checkout-" + java.util.UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(request)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return mapper.readTree(response).path("order").path("id").asLong();
    }

    private long prepareAction(String action) {
        if (action.equals("create")) { return -1; }
        long order = orders.create(orderRequest()).id();
        if (List.of("ship", "deliver").contains(action)) { orders.confirm(order); }
        if (action.equals("deliver")) { orders.ship(order); }
        return order;
    }

    private void perform(String action, long orderId) {
        switch (action) {
            case "create" -> idempotent.create("history-rollback", orderRequest());
            case "confirm" -> orders.confirm(orderId);
            case "ship" -> orders.ship(orderId);
            case "deliver" -> orders.deliver(orderId);
            case "cancel" -> orders.cancel(orderId, "Cancellation verified");
            default -> throw new IllegalArgumentException(action);
        }
    }

    private Map<String, List<Map<String, Object>>> databaseState() {
        Map<String, List<Map<String, Object>>> result = new LinkedHashMap<>();
        for (String table : List.of("products", "product_variants", "customer_orders", "order_items", "stock_movements", "order_status_history", "order_idempotency")) {
            result.put(table, jdbc.queryForList("SELECT * FROM " + table + " ORDER BY id"));
        }
        return result;
    }

    private void rejectWrites(String table, String operation) {
        jdbc.execute("""
                CREATE FUNCTION test_reject_history_write() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN RAISE EXCEPTION 'Forced status-history test failure' USING ERRCODE = '23514'; END; $$
                """);
        jdbc.execute("CREATE TRIGGER test_reject_history_write BEFORE " + operation + " ON " + table
                + " FOR EACH ROW EXECUTE FUNCTION test_reject_history_write()");
    }

    private void allowWrites(String table) {
        jdbc.execute("DROP TRIGGER IF EXISTS test_reject_history_write ON " + table);
        jdbc.execute("DROP FUNCTION IF EXISTS test_reject_history_write()");
    }

    private List<Boolean> overlap(Supplier<Boolean> first, Callable<Boolean> second) throws Exception {
        CountDownLatch written = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        try (var executor = authenticatedExecutor(2)) {
            var one = executor.submit(() -> new TransactionTemplate(transactions).execute(status -> {
                boolean result = first.get();
                written.countDown();
                try {
                    if (!finish.await(10, TimeUnit.SECONDS)) { throw new IllegalStateException("Commit barrier timed out"); }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
                return result;
            }));
            try {
                assertThat(written.await(10, TimeUnit.SECONDS)).isTrue();
                var two = executor.submit(second);
                try {
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                    boolean waiting = false;
                    while (!waiting && System.nanoTime() < deadline) {
                        waiting = jdbc.queryForObject("""
                                SELECT count(*) > 0 FROM pg_stat_activity WHERE datname=current_database()
                                AND pid <> pg_backend_pid() AND wait_event_type='Lock' AND query LIKE '%customer_orders%'
                                """, Boolean.class);
                        if (!waiting) { Thread.sleep(25); }
                    }
                    assertThat(waiting).as("second transition actually waits for the PostgreSQL order row lock").isTrue();
                    assertThat(two.isDone()).isFalse();
                } finally { finish.countDown(); }
                return List.of(one.get(10, TimeUnit.SECONDS), two.get(10, TimeUnit.SECONDS));
            } finally { finish.countDown(); }
        }
    }
}
