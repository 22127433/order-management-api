package com.example.ordermanagement.integration;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import com.example.ordermanagement.product.*;
import com.example.ordermanagement.customer.*;
import com.example.ordermanagement.order.*;
import com.example.ordermanagement.inventory.*;
import com.example.ordermanagement.common.*;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

@SpringBootTest @AutoConfigureMockMvc @Testcontainers
class StoreCheckoutIT extends com.example.ordermanagement.support.AuthenticatedIntegrationTest {
    @Container static final PostgreSQLContainer<?> DB=new PostgreSQLContainer<>("postgres:17-alpine");
    @DynamicPropertySource static void db(DynamicPropertyRegistry r){r.add("spring.datasource.url",DB::getJdbcUrl);r.add("spring.datasource.username",DB::getUsername);r.add("spring.datasource.password",DB::getPassword);}
    @Autowired ProductService products;@Autowired CatalogService catalog;@Autowired CustomerService customers;
    @Autowired CheckoutService checkout;@Autowired OrderService orders;@Autowired VariantInventoryService inventory;@Autowired JdbcTemplate jdbc;
    long productId,variantId,addressId;
    @BeforeEach void fixture(){
        jdbc.execute("TRUNCATE products,customer_orders,user_addresses,carts RESTART IDENTITY CASCADE");
        productId=products.create(new ProductRequest("Bàn phím",null,new BigDecimal("500000"),5)).id();
        variantId=jdbc.queryForObject("SELECT id FROM product_variants WHERE product_id=?",Long.class,productId);
        catalog.saveVariant(productId,variantId,new CatalogModels.VariantInput("KB-WHITE",new BigDecimal("500000"),true,List.of()));
        addressId=customers.saveAddress(null,new CustomerModels.AddressInput("Customer","0900000000","Hồ Chí Minh","Quận 1","Bến Nghé","1 Demo",true)).id();
    }
    CheckoutService.Request request(){return new CheckoutService.Request(customers.cart("vi").revision(),addressId,"Call before delivery","COD");}
    @Test void checkoutRetryAndCollectionPreserveSnapshots(){
        customers.changeItem(variantId,2,true);var req=request();var first=checkout.checkout("checkout-one",req);
        assertThat(first.response().payableAmount()).isEqualByComparingTo("1030000");assertThat(customers.cart("vi").items()).isEmpty();
        assertThat(checkout.checkout("checkout-one",req).replayed()).isTrue();assertThat(catalog.variant(variantId).stockQuantity()).isEqualTo(3);
        assertThatThrownBy(()->checkout.checkout("checkout-one",new CheckoutService.Request(req.cartRevision(),addressId,"different","COD"))).isInstanceOf(ConflictException.class);
        customers.saveAddress(addressId,new CustomerModels.AddressInput("Changed","0900000000","Hanoi","A","B","New street",true));
        assertThat(checkout.detail(first.response().order().id()).address().recipient()).isEqualTo("Customer");
        long id=first.response().order().id();orders.confirm(id);orders.ship(id);orders.deliver(id);
        assertThat(checkout.detail(id).codStatus()).isEqualTo("UNCOLLECTED");checkout.collect(id);checkout.collect(id);
        assertThat(checkout.detail(id).codStatus()).isEqualTo("COLLECTED");
    }
    @Test void failedCodInsertRollsBackCartStockHistoryAndReceipt(){
        customers.changeItem(variantId,1,true);var req=request();
        jdbc.execute("CREATE FUNCTION fail_cod() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'test failure' USING ERRCODE='23514'; END; $$");
        jdbc.execute("CREATE TRIGGER fail_cod BEFORE INSERT ON cod_payments FOR EACH ROW EXECUTE FUNCTION fail_cod()");
        try{assertThatThrownBy(()->checkout.checkout("retry-after-failure",req)).isInstanceOf(RuntimeException.class);}finally{jdbc.execute("DROP TRIGGER fail_cod ON cod_payments");jdbc.execute("DROP FUNCTION fail_cod()");}
        assertThat(catalog.variant(variantId).stockQuantity()).isEqualTo(5);assertThat(customers.cart("vi").items()).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM customer_orders",Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM order_idempotency",Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_movements",Long.class)).isEqualTo(1);
        assertThat(checkout.checkout("retry-after-failure",req).replayed()).isFalse();
    }
    @Test void cancellationVoidsCodAndRestoresOnlyOnce(){
        customers.changeItem(variantId,1,true);long id=checkout.checkout("cancel",request()).response().order().id();
        orders.cancel(id);assertThat(checkout.detail(id).codStatus()).isEqualTo("VOIDED");
        assertThat(catalog.variant(variantId).stockQuantity()).isEqualTo(5);
        assertThatThrownBy(()->orders.cancel(id)).isInstanceOf(ConflictException.class);
    }
    @Test void concurrentCheckoutWithSameKeyCreatesOnlyOneOrder() throws Exception {
        customers.changeItem(variantId,1,true);var req=request();var start=new CountDownLatch(1);var executor=authenticatedExecutor(2);
        try{
            Callable<CheckoutService.Result> task=()->{start.await(5,TimeUnit.SECONDS);return checkout.checkout("parallel",req);};
            var a=executor.submit(task);var b=executor.submit(task);start.countDown();var first=a.get(20,TimeUnit.SECONDS);var second=b.get(20,TimeUnit.SECONDS);
            assertThat(first.response().order().id()).isEqualTo(second.response().order().id());assertThat(first.replayed()).isNotEqualTo(second.replayed());
            assertThat(catalog.variant(variantId).stockQuantity()).isEqualTo(4);assertThat(jdbc.queryForObject("SELECT count(*) FROM customer_orders",Long.class)).isEqualTo(1);
        }finally{executor.shutdownNow();}
    }
    @Test void staleCartAndForeignAddressesCannotCreateOrders(){
        customers.changeItem(variantId,1,true);var req=request();customers.changeItem(variantId,1,true);
        assertThatThrownBy(()->checkout.checkout("stale",req)).isInstanceOf(ConflictException.class);
        assertThatThrownBy(()->checkout.checkout("foreign",new CheckoutService.Request(customers.cart("vi").revision(),99999L,"","COD"))).isInstanceOf(ResourceNotFoundException.class);
        assertThat(catalog.variant(variantId).stockQuantity()).isEqualTo(5);
    }
    @Test void skuAdjustmentIdempotencyAndRollbackAreReal(){
        var first=inventory.change(variantId,-2,"Damaged","inventory-key",false);assertThat(first.variant().stockQuantity()).isEqualTo(3);
        assertThat(inventory.change(variantId,-2,"Damaged","inventory-key",false).replayed()).isTrue();
        assertThatThrownBy(()->inventory.change(variantId,-4,"Damaged",null,false)).isInstanceOf(ConflictException.class);
        assertThat(inventory.reconcile(variantId).status()).isEqualTo(StockReconciliationResponse.Status.CONSISTENT);
    }
    @Test void authenticationAndCustomerAdminBoundariesAreEnforced() throws Exception {
        customers.changeItem(variantId,1,true);long id=checkout.checkout("owned",request()).response().order().id();
        mvc.perform(get("/api/orders/{id}/fulfillment",id).with(user("99999").roles("CUSTOMER"))).andExpect(status().isNotFound());
        mvc.perform(post("/api/orders/{id}/cancel",id).with(user("99999").roles("CUSTOMER"))).andExpect(status().isNotFound());
        mvc.perform(post("/api/admin/orders/{id}/cod/collect",id).with(user(Long.toString(adminId)).roles("CUSTOMER"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/cart").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous())).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/orders/{id}/cancel",id).with(user(Long.toString(adminId)).roles("CUSTOMER"))).andExpect(status().isOk());
    }
}
