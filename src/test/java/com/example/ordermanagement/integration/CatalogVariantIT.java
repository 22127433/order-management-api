package com.example.ordermanagement.integration;

import static org.assertj.core.api.Assertions.*;
import com.example.ordermanagement.product.*;
import com.example.ordermanagement.order.*;
import com.example.ordermanagement.common.ConflictException;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

@SpringBootTest @AutoConfigureMockMvc @Testcontainers
class CatalogVariantIT extends com.example.ordermanagement.support.AuthenticatedIntegrationTest {
    @Container static final PostgreSQLContainer<?> DB=new PostgreSQLContainer<>("postgres:17-alpine");
    @DynamicPropertySource static void db(DynamicPropertyRegistry r){r.add("spring.datasource.url",DB::getJdbcUrl);r.add("spring.datasource.username",DB::getUsername);r.add("spring.datasource.password",DB::getPassword);}
    @Autowired ProductService products;
    @Autowired CatalogService catalog;
    @Autowired OrderService orders;
    @Autowired JdbcTemplate jdbc;
    @BeforeEach void clean(){jdbc.execute("TRUNCATE products,customer_orders RESTART IDENTITY CASCADE");}
    @Test void variantOrderAndCancellationPreserveSkuJournals() {
        long p=products.create(new ProductRequest("Keyboard",null,new BigDecimal("100000"),2)).id();
        long v=jdbc.queryForObject("SELECT id FROM product_variants WHERE product_id=?",Long.class,p);
        catalog.saveVariant(p,v,new CatalogModels.VariantInput("KB-DEFAULT",new BigDecimal("100000"),true,List.of()));
        var order=orders.create(new CreateOrderRequest(List.of(new CreateOrderRequest.Item(null,1,v))));
        assertThat(catalog.variant(v).stockQuantity()).isEqualTo(1);
        orders.cancel(order.id());
        assertThat(catalog.variant(v).stockQuantity()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_movements WHERE variant_id=?",Long.class,v)).isEqualTo(3);
        assertThatThrownBy(()->orders.cancel(order.id())).isInstanceOf(ConflictException.class);
    }
    @Test void skuFailuresRollbackTheEntireOrder() {
        long p=products.create(new ProductRequest("Keyboard",null,new BigDecimal("100000"),2)).id();
        long v=jdbc.queryForObject("SELECT id FROM product_variants WHERE product_id=?",Long.class,p);
        catalog.saveVariant(p,v,new CatalogModels.VariantInput("KB-DEFAULT",new BigDecimal("100000"),true,List.of()));
        assertThatThrownBy(()->orders.create(new CreateOrderRequest(List.of(new CreateOrderRequest.Item(null,3,v))))).isInstanceOf(ConflictException.class);
        assertThat(catalog.variant(v).stockQuantity()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM customer_orders",Long.class)).isZero();
    }
}
