package com.example.ordermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.ordermanagement.common.ConflictException;
import com.example.ordermanagement.inventory.AdjustStockRequest;
import com.example.ordermanagement.inventory.RestockRequest;
import com.example.ordermanagement.order.CreateOrderRequest;
import com.example.ordermanagement.order.OrderService;
import com.example.ordermanagement.product.ProductAvailabilityRequest;
import com.example.ordermanagement.product.ProductRequest;
import com.example.ordermanagement.product.ProductService;
import com.example.ordermanagement.product.UpdateProductRequest;
import com.example.ordermanagement.support.AuthenticatedIntegrationTest;
import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
class ProductMetadataRevisionIT extends AuthenticatedIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired private ProductService products;
    @Autowired private OrderService orders;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactions;

    @BeforeEach
    void clean() { jdbc.execute("TRUNCATE products,customer_orders RESTART IDENTITY CASCADE"); }

    @Test
    void guardedEditRejectsStaleTokenAndLegacyEditRemainsAvailable() throws Exception {
        long id = product();
        assertThat(products.getById(id).metadataRevision()).isZero();
        assertThat(products.update(id, edit("First", 0L)).metadataRevision()).isEqualTo(1);
        mvc.perform(put("/api/products/{id}", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Stale\",\"price\":2,\"expectedMetadataRevision\":0}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.status").value(409));
        assertThat(products.getById(id).name()).isEqualTo("First");
        assertThat(products.update(id, edit("Legacy", null)).metadataRevision()).isEqualTo(2);
        assertThat(products.getById(id).stockQuantity()).isEqualTo(10);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_movements", Long.class)).isEqualTo(1);
    }

    @Test
    void inventoryAndAvailabilityDoNotInvalidateTokenAndOldOrdersKeepPriceSnapshots() {
        long id = product();
        var order = orders.create(new CreateOrderRequest(List.of(new CreateOrderRequest.Item(id, 2))));
        products.restock(id, new RestockRequest(3, "Delivery"));
        products.adjustStock(id, new AdjustStockRequest(-1, "Damage"));
        products.changeAvailability(id, new ProductAvailabilityRequest(false));
        var result = products.update(id, edit("Renamed", 0L));
        assertThat(result.metadataRevision()).isEqualTo(1);
        assertThat(result.stockQuantity()).isEqualTo(10);
        assertThat(result.active()).isFalse();
        assertThat(orders.getById(order.id()).items().getFirst().unitPrice()).isEqualByComparingTo("1.00");
        assertThat(orders.getById(order.id()).totalAmount()).isEqualByComparingTo("2.00");
    }

    @Test
    void concurrentEditsWithSameRevisionHaveExactlyOneWinner() throws Exception {
        long id = product();
        var start = new CyclicBarrier(2);
        try (var executor = authenticatedExecutor(2)) {
            var first = executor.submit(() -> concurrentEdit(id, "First", start));
            var second = executor.submit(() -> concurrentEdit(id, "Second", start));
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("updated", "conflict");
        }
        assertThat(products.getById(id).metadataRevision()).isEqualTo(1);
        assertThat(products.getById(id).stockQuantity()).isEqualTo(10);
    }

    @Test
    void metadataWaitsForOrderCommitWithoutOverwritingStockOrRejectingItsEditToken() throws Exception {
        long id = product();
        var ordered = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        try (var executor = authenticatedExecutor(2)) {
            var owner = executor.submit(() -> new TransactionTemplate(transactions).execute(status -> {
                var response = orders.create(new CreateOrderRequest(List.of(new CreateOrderRequest.Item(id, 2))));
                ordered.countDown();
                try { if (!finish.await(10, TimeUnit.SECONDS)) { throw new IllegalStateException("Latch timeout"); } }
                catch (InterruptedException exception) { Thread.currentThread().interrupt(); throw new IllegalStateException(exception); }
                return response;
            }));
            try {
                assertThat(ordered.await(10, TimeUnit.SECONDS)).isTrue();
                var editor = executor.submit(() -> products.update(id, edit("After order", 0L)));
                try {
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                    boolean blocked;
                    do {
                        blocked = jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE datname=current_database() AND wait_event_type='Lock' AND query ILIKE '%products%')", Boolean.class);
                        if (blocked) { break; }
                        Thread.sleep(25);
                    } while (System.nanoTime() < deadline);
                    assertThat(blocked).isTrue();
                    assertThat(editor.isDone()).isFalse();
                } finally { finish.countDown(); }
                assertThat(owner.get(10, TimeUnit.SECONDS).status().name()).isEqualTo("CREATED");
                assertThat(editor.get(10, TimeUnit.SECONDS).stockQuantity()).isEqualTo(8);
            } finally { finish.countDown(); }
        }
        assertThat(products.getById(id).metadataRevision()).isEqualTo(1);
    }

    @Test
    void failedDatabaseWriteRollsBackMetadataAndRevisionTogether() {
        long id = product();
        jdbc.execute("CREATE FUNCTION reject_metadata_test() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'Test failure' USING ERRCODE='23514'; END; $$");
        jdbc.execute("CREATE TRIGGER reject_metadata_test BEFORE UPDATE ON products FOR EACH ROW EXECUTE FUNCTION reject_metadata_test()");
        try {
            assertThatThrownBy(() -> products.update(id, edit("Rejected", 0L))).isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            jdbc.execute("DROP TRIGGER reject_metadata_test ON products");
            jdbc.execute("DROP FUNCTION reject_metadata_test()");
        }
        assertThat(products.getById(id).metadataRevision()).isZero();
        assertThat(products.getById(id).name()).isEqualTo("Product");
    }

    private String concurrentEdit(long id, String name, CyclicBarrier start) throws Exception {
        start.await(5, TimeUnit.SECONDS);
        try { products.update(id, edit(name, 0L)); return "updated"; }
        catch (ConflictException exception) { return "conflict"; }
    }

    private UpdateProductRequest edit(String name, Long revision) { return new UpdateProductRequest(name, null, BigDecimal.TEN, revision); }
    private long product() { return products.create(new ProductRequest("Product", null, BigDecimal.ONE, 10)).id(); }
}
