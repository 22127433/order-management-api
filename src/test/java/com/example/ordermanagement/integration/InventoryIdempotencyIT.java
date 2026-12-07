package com.example.ordermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.ordermanagement.common.ConflictException;
import com.example.ordermanagement.inventory.AdjustStockRequest;
import com.example.ordermanagement.inventory.IdempotentInventoryService;
import com.example.ordermanagement.inventory.RestockRequest;
import com.example.ordermanagement.product.ProductRequest;
import com.example.ordermanagement.product.ProductService;
import com.example.ordermanagement.support.AuthenticatedIntegrationTest;
import com.example.ordermanagement.support.TestSecurity;
import java.math.BigDecimal;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
class InventoryIdempotencyIT extends AuthenticatedIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired private ProductService products;
    @Autowired private IdempotentInventoryService inventory;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactions;

    @BeforeEach
    void clean() { jdbc.execute("TRUNCATE products,customer_orders RESTART IDENTITY CASCADE"); }

    @Test
    void firstAndRetryReplayOriginalSnapshotEvenAfterLaterInventoryChanges() throws Exception {
        long id = product();
        var first = inventory.restock("receipt", id, new RestockRequest(2, "Delivery"));
        products.restock(id, new RestockRequest(3, "Later delivery"));
        var retry = inventory.restock("receipt", id, new RestockRequest(2, " Delivery "));
        assertThat(first.replayed()).isFalse();
        assertThat(retry.replayed()).isTrue();
        assertThat(retry.response()).isEqualTo(first.response());
        assertThat(retry.response().stockQuantity()).isEqualTo(12);
        assertThat(products.getById(id).stockQuantity()).isEqualTo(15);
        assertThat(count("stock_movements")).isEqualTo(3);
        mvc.perform(post("/api/products/{id}/restock", id).header("Idempotency-Key", "receipt")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":2,\"reason\":\"Delivery\"}"))
                .andExpect(status().isOk()).andExpect(header().string("Idempotency-Replayed", "true"));
    }

    @Test
    void payloadProductAndOperationMismatchReturnConflictWithoutExtraMovements() {
        long id = product();
        long other = product();
        inventory.restock("receipt", id, new RestockRequest(2, "Delivery"));
        assertThatThrownBy(() -> inventory.restock("receipt", id, new RestockRequest(3, "Delivery"))).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> inventory.restock("receipt", id, new RestockRequest(2, "Other"))).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> inventory.restock("receipt", other, new RestockRequest(2, "Delivery"))).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> inventory.adjustStock("receipt", id, new AdjustStockRequest(2, "Delivery"))).isInstanceOf(ConflictException.class);
        assertThat(products.getById(id).stockQuantity()).isEqualTo(12);
        assertThat(count("stock_movements")).isEqualTo(3);
    }

    @Test
    void adjustmentRetriesOnceAndFailedAdjustmentCanRetryAfterRestock() {
        long id = product();
        var request = new AdjustStockRequest(-12, "Damage");
        assertThatThrownBy(() -> inventory.adjustStock("adjust", id, request)).isInstanceOf(ConflictException.class);
        assertThat(count("inventory_idempotency")).isZero();
        products.restock(id, new RestockRequest(2, "Recovery"));
        assertThat(inventory.adjustStock("adjust", id, request).replayed()).isFalse();
        assertThat(inventory.adjustStock("adjust", id, request).replayed()).isTrue();
        assertThat(products.getById(id).stockQuantity()).isZero();
        assertThat(count("stock_movements")).isEqualTo(3);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void concurrentSameKeyWaitsForCommitOrTakesOverAfterRollback(boolean rollbackOwner) throws Exception {
        long id = product();
        var request = new RestockRequest(2, "Delivery");
        var written = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        try (var executor = authenticatedExecutor(2)) {
            var owner = executor.submit(() -> new TransactionTemplate(transactions).execute(status -> {
                var response = inventory.restock("concurrent", id, request);
                written.countDown();
                await(finish);
                if (rollbackOwner) { status.setRollbackOnly(); }
                return response;
            }));
            try {
                assertThat(written.await(10, TimeUnit.SECONDS)).isTrue();
                var contender = executor.submit(() -> inventory.restock("concurrent", id, request));
                try {
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                    boolean blocked = false;
                    do {
                        blocked = jdbc.queryForObject("""
                                SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE datname=current_database()
                                AND wait_event_type='Lock' AND query LIKE '%INSERT INTO inventory_idempotency%')
                                """, Boolean.class);
                        if (blocked) { break; }
                        Thread.sleep(25); // Observe a real lock waiter; not a timing substitute for the latch.
                    } while (System.nanoTime() < deadline);
                    assertThat(blocked).isTrue();
                    assertThat(contender.isDone()).isFalse();
                } finally { finish.countDown(); }
                assertThat(owner.get(10, TimeUnit.SECONDS).replayed()).isFalse();
                assertThat(contender.get(10, TimeUnit.SECONDS).replayed()).isEqualTo(!rollbackOwner);
            } finally { finish.countDown(); }
        }
        assertThat(products.getById(id).stockQuantity()).isEqualTo(12);
        assertThat(count("inventory_idempotency")).isEqualTo(1);
        assertThat(count("stock_movements")).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"product_variants", "stock_movements", "inventory_idempotency"})
    void lateDatabaseFailureRollsBackStockJournalAndReceiptThenRetrySucceeds(String table) {
        long id = product();
        jdbc.execute("CREATE FUNCTION reject_inventory_test() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'Test failure' USING ERRCODE='23514'; END; $$");
        String event = table.equals("stock_movements") ? "INSERT" : "UPDATE";
        jdbc.execute("CREATE TRIGGER reject_inventory_test BEFORE " + event + " ON " + table + " FOR EACH ROW EXECUTE FUNCTION reject_inventory_test()");
        try {
            assertThatThrownBy(() -> inventory.restock("failed", id, new RestockRequest(2, "Delivery")))
                    .isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            jdbc.execute("DROP TRIGGER reject_inventory_test ON " + table);
            jdbc.execute("DROP FUNCTION reject_inventory_test()");
        }
        assertThat(products.getById(id).stockQuantity()).isEqualTo(10);
        assertThat(count("stock_movements")).isEqualTo(1);
        assertThat(count("inventory_idempotency")).isZero();
        assertThat(inventory.restock("failed", id, new RestockRequest(2, "Delivery")).replayed()).isFalse();
    }

    @Test
    void userScopedKeysDoNotExposeAnotherAdminsSnapshotAndCustomerCannotWrite() throws Exception {
        long id = product();
        inventory.restock("shared", id, new RestockRequest(2, "Delivery"));
        long otherAdmin = jdbc.queryForObject("INSERT INTO app_users(email,password_hash,role,created_at) VALUES (?,?, 'ADMIN',now()) RETURNING id",
                Long.class, "other-admin@example.com", TestSecurity.PASSWORD_HASH);
        mvc.perform(post("/api/products/{id}/restock", id).with(user(Long.toString(otherAdmin)).roles("ADMIN"))
                        .header("Idempotency-Key", "shared").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":2,\"reason\":\"Delivery\"}"))
                .andExpect(status().isOk()).andExpect(header().string("Idempotency-Replayed", "false"));
        mvc.perform(post("/api/products/{id}/restock", id).with(user("999").roles("CUSTOMER"))
                        .header("Idempotency-Key", "shared").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":2,\"reason\":\"Delivery\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/products/{id}/adjust-stock", id).with(anonymous())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"delta\":1,\"reason\":\"Delivery\"}"))
                .andExpect(status().isUnauthorized());
        assertThat(count("inventory_idempotency")).isEqualTo(2);
        assertThat(products.getById(id).stockQuantity()).isEqualTo(14);
    }

    @Test
    void missingProductAndInvalidHeaderDoNotConsumeKeyAndIncompleteReceiptCannotCommit() throws Exception {
        mvc.perform(post("/api/products/999/restock").header("Idempotency-Key", "missing")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":2,\"reason\":\"Delivery\"}"))
                .andExpect(status().isNotFound());
        long id = product();
        mvc.perform(post("/api/products/{id}/restock", id).header("Idempotency-Key", "bad key")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":2,\"reason\":\"Delivery\"}"))
                .andExpect(status().isBadRequest());
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(status ->
                jdbc.update("INSERT INTO inventory_idempotency(user_id,idempotency_key,request_payload) VALUES (?,'incomplete','{}')", adminId)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(count("inventory_idempotency")).isZero();
    }

    private long product() { return products.create(new ProductRequest("Product", null, BigDecimal.ONE, 10)).id(); }
    private long count(String table) { return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class); }
    private void await(CountDownLatch latch) {
        try { if (!latch.await(10, TimeUnit.SECONDS)) { throw new IllegalStateException("Transaction latch timeout"); } }
        catch (InterruptedException exception) { Thread.currentThread().interrupt(); throw new IllegalStateException(exception); }
    }
}
