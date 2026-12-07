package com.example.ordermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.ordermanagement.inventory.RestockRequest;
import com.example.ordermanagement.inventory.StockReconciliationRepository;
import com.example.ordermanagement.inventory.StockReconciliationResponse;
import com.example.ordermanagement.inventory.StockReconciliationService;
import com.example.ordermanagement.product.ProductAvailabilityRequest;
import com.example.ordermanagement.product.ProductRequest;
import com.example.ordermanagement.product.ProductService;
import com.example.ordermanagement.support.AuthenticatedIntegrationTest;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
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
class StockReconciliationIT extends AuthenticatedIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired private ProductService products;
    @Autowired private StockReconciliationService reconciliation;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactions;

    @BeforeEach
    void clean() { jdbc.execute("TRUNCATE products,customer_orders RESTART IDENTITY CASCADE"); }

    @Test
    void zeroOpeningAndInactiveProductsAreConsistentWithoutChangingData() throws Exception {
        long id = products.create(new ProductRequest("Zero stock", null, BigDecimal.ONE, 0)).id();
        products.changeAvailability(id, new ProductAvailabilityRequest(false));
        assertThat(reconciliation.reconcile(id).status()).isEqualTo(StockReconciliationResponse.Status.CONSISTENT);
        mvc.perform(get("/api/products/{id}/stock-reconciliation", id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.currentStock").value(0)).andExpect(jsonPath("$.hasInitialStock").value(true));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_movements", Long.class)).isEqualTo(1);
    }

    @Test
    void legacyNoHistoryAndPartialHistoryAreIncompleteRatherThanAssumedZero() {
        long id = com.example.ordermanagement.support.SkuFixtures.product(jdbc,"Legacy",java.math.BigDecimal.ONE,7,true);
        var empty = reconciliation.reconcile(id);
        assertThat(empty.status()).isEqualTo(StockReconciliationResponse.Status.INCOMPLETE_HISTORY);
        assertThat(empty.lastRecordedStock()).isNull();
        assertThat(empty.matchesCurrentStock()).isNull();
        products.restock(id, new RestockRequest(2, "Post-migration delivery"));
        var partial = reconciliation.reconcile(id);
        assertThat(partial.status()).isEqualTo(StockReconciliationResponse.Status.INCOMPLETE_HISTORY);
        assertThat(partial.lastRecordedStock()).isEqualTo(9);
        assertThat(partial.matchesCurrentStock()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void detectsChainGapsAndUsesRecordingIdsInsteadOfTimestamps(boolean gap) {
        long id = product();
        int before = gap ? 20 : 10;
        jdbc.update(com.example.ordermanagement.support.SkuFixtures.withVariant("""
                INSERT INTO stock_movements(product_id,movement_type,quantity_delta,stock_before,stock_after,reason,created_at)
                VALUES (?,'MANUAL_ADJUSTMENT',2,?,?, 'Fixture',now()-interval '1 day')
                """), id, before, before + 2);
        jdbc.update("UPDATE product_variants SET stock_quantity=? WHERE product_id=?", before + 2, id);
        var result = reconciliation.reconcile(id);
        assertThat(result.chainBreaks()).isEqualTo(gap ? 1 : 0);
        assertThat(result.matchesCurrentStock()).isTrue();
        assertThat(result.status()).isEqualTo(gap ? StockReconciliationResponse.Status.INCONSISTENT : StockReconciliationResponse.Status.CONSISTENT);
    }

    @Test
    void detectsCurrentStockMismatchButNeverRepairsItAndDatabaseRejectsUnbalancedEntries() {
        long id = product();
        assertThatThrownBy(() -> jdbc.update(com.example.ordermanagement.support.SkuFixtures.withVariant("""
                INSERT INTO stock_movements(product_id,movement_type,quantity_delta,stock_before,stock_after,reason,created_at)
                VALUES (?,'MANUAL_ADJUSTMENT',2,10,13,'Invalid fixture',now())
                """), id)).isInstanceOf(DataIntegrityViolationException.class);
        jdbc.update("UPDATE product_variants SET stock_quantity=99 WHERE product_id=?", id);
        assertThat(reconciliation.reconcile(id).status()).isEqualTo(StockReconciliationResponse.Status.INCONSISTENT);
        assertThat(reconciliation.reconcile(id).matchesCurrentStock()).isFalse();
        assertThat(jdbc.queryForObject("SELECT stock_quantity FROM product_variants WHERE product_id=?", Integer.class, id)).isEqualTo(99);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_movements", Long.class)).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void readerSeesCommittedStockAndHistoryTogetherWhileWriterCommitsOrRollsBack(boolean rollback) throws Exception {
        long id = product();
        var written = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        try (var executor = authenticatedExecutor(1)) {
            var writer = executor.submit(() -> new TransactionTemplate(transactions).execute(status -> {
                products.restock(id, new RestockRequest(2, "Concurrent delivery"));
                written.countDown();
                try { if (!finish.await(10, TimeUnit.SECONDS)) { throw new IllegalStateException("Latch timeout"); } }
                catch (InterruptedException exception) { Thread.currentThread().interrupt(); throw new IllegalStateException(exception); }
                if (rollback) { status.setRollbackOnly(); }
                return true;
            }));
            try {
                assertThat(written.await(10, TimeUnit.SECONDS)).isTrue();
                var beforeCommit = reconciliation.reconcile(id);
                assertThat(beforeCommit.currentStock()).isEqualTo(10);
                assertThat(beforeCommit.movementCount()).isEqualTo(1);
                assertThat(beforeCommit.status()).isEqualTo(StockReconciliationResponse.Status.CONSISTENT);
            } finally { finish.countDown(); }
            writer.get(10, TimeUnit.SECONDS);
        }
        var after = reconciliation.reconcile(id);
        assertThat(after.currentStock()).isEqualTo(rollback ? 10 : 12);
        assertThat(after.movementCount()).isEqualTo(rollback ? 1 : 2);
        assertThat(after.status()).isEqualTo(StockReconciliationResponse.Status.CONSISTENT);
    }

    @Test
    void realDatabaseEndpointEnforcesAdminAndMissingProductResponses() throws Exception {
        long id = product();
        mvc.perform(get("/api/products/{id}/stock-reconciliation", id).with(user("2").roles("CUSTOMER")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/products/{id}/stock-reconciliation", id).with(anonymous()))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/products/999/stock-reconciliation")).andExpect(status().isNotFound());
    }

    @Test
    void databaseAggregatesLargeProductHistoryAndRecordsItsActualExecutionPlan() throws Exception {
        long id = product();
        jdbc.update(com.example.ordermanagement.support.SkuFixtures.withVariant("""
                INSERT INTO stock_movements(product_id,movement_type,quantity_delta,stock_before,stock_after,reason,created_at)
                SELECT ?,'MANUAL_RESTOCK',1,9+g,10+g,'Plan fixture',now() FROM generate_series(1,10000) g
                """), id);
        jdbc.update("UPDATE product_variants SET stock_quantity=10010 WHERE product_id=?", id);
        jdbc.execute("ANALYZE stock_movements");
        assertThat(reconciliation.reconcile(id).movementCount()).isEqualTo(10001);
        assertThat(reconciliation.reconcile(id).status()).isEqualTo(StockReconciliationResponse.Status.CONSISTENT);
        var plan = jdbc.queryForList("EXPLAIN (ANALYZE, BUFFERS) " + StockReconciliationRepository.SQL, String.class, id, id);
        Files.createDirectories(Path.of("target"));
        Files.writeString(Path.of("target/inventory-reconciliation-explain.txt"), String.join(System.lineSeparator(), plan));
        assertThat(String.join("\n", plan)).contains("WindowAgg", "Execution Time");
    }

    private long product() { return products.create(new ProductRequest("Product", null, BigDecimal.ONE, 10)).id(); }
}
