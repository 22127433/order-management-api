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
    @Autowired ProductImageService images;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;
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
        catalog.saveVariant(p,v,new CatalogModels.VariantInput("KB-DEFAULT",new BigDecimal("100000"),false,List.of()));
        assertThatThrownBy(()->orders.create(new CreateOrderRequest(List.of(new CreateOrderRequest.Item(p,1))))).isInstanceOf(ConflictException.class);
        assertThat(catalog.variant(v).stockQuantity()).isEqualTo(2);
    }
    @Test void storefrontFiltersAtDatabaseAndFallsBackToVietnamese() {
        long p=products.create(new ProductRequest("Bàn phím",null,new BigDecimal("100000"),2)).id();
        long v=jdbc.queryForObject("SELECT id FROM product_variants WHERE product_id=?",Long.class,p);
        assertThat(catalog.search(new ProductSearchQuery(null,null,null,null,0,20,null),null,"en",false).totalElements()).isZero();
        catalog.saveVariant(p,v,new CatalogModels.VariantInput("KB-DEFAULT",new BigDecimal("100000"),true,List.of()));
        var page=catalog.search(new ProductSearchQuery("Bàn",new BigDecimal("100000"),new BigDecimal("100000"),true,0,1," price , DESC "),null,"en",false);
        assertThat(page.totalElements()).isEqualTo(1);assertThat(page.content().getFirst().name()).isEqualTo("Bàn phím");
        assertThat(catalog.detail(p,"en",false).variants()).hasSize(1);
        assertThat(catalog.search(new ProductSearchQuery(null,null,null,null,2,1,null),null,"vi",false).content()).isEmpty();
        assertThat(catalog.search(new ProductSearchQuery(null,null,null,null,Integer.MAX_VALUE,1,null),null,"vi",false).last()).isTrue();
    }
    @Test void imageMetadataAndFileAreRemovedWhenOuterTransactionRollsBack() throws Exception {
        long p=products.create(new ProductRequest("Keyboard",null,new BigDecimal("100000"),2)).id();
        var out=new java.io.ByteArrayOutputStream();javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(2,2,java.awt.image.BufferedImage.TYPE_INT_RGB),"png",out);
        var tx=new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        long[] imageId={0};String[] storage={null};
        assertThatThrownBy(()->tx.execute(s->{
            imageId[0]=images.upload(p,null,new org.springframework.mock.web.MockMultipartFile("file","unsafe.php","text/html",out.toByteArray())).id();
            storage[0]=jdbc.queryForObject("SELECT storage_key FROM product_images WHERE id=?",String.class,imageId[0]);
            throw new IllegalStateException("Injected rollback");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM product_images WHERE id=?",Long.class,imageId[0])).isZero();
        assertThat(java.nio.file.Files.exists(java.nio.file.Path.of("uploads").resolve(storage[0]))).isFalse();
    }
}
