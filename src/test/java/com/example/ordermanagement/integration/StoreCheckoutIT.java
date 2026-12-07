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
    @Autowired com.fasterxml.jackson.databind.ObjectMapper mapper;
    @Autowired OrderExpirationWorker expiration;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactions;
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
    @Test void customerProfileAddressesAndCartHaveValidatedHttpContracts() throws Exception {
        mvc.perform(put("/api/me").contentType("application/json").content("{\"displayName\":\"Demo\",\"phone\":\"0900000000\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.displayName").value("Demo"));
        mvc.perform(get("/api/me")).andExpect(status().isOk());
        mvc.perform(put("/api/me").contentType("application/json").content("{\"displayName\":\" \",\"phone\":\"\"}")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/me/addresses")).andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(addressId));
        mvc.perform(post("/api/cart/items").contentType("application/json").content("{\"variantId\":"+variantId+",\"quantity\":1}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].quantity").value(1));
        mvc.perform(put("/api/cart/items/{id}",variantId).contentType("application/json").content("{\"quantity\":2}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].quantity").value(2));
        mvc.perform(put("/api/cart/items/{id}",variantId).contentType("application/json").content("{\"quantity\":0}")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/cart?lang=en")).andExpect(status().isOk());
        mvc.perform(delete("/api/cart/items/{id}",variantId)).andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(delete("/api/me/addresses/{id}",addressId)).andExpect(status().isNoContent());
        mvc.perform(delete("/api/me/addresses/{id}",addressId)).andExpect(status().isNotFound());
    }
    @Test void catalogTranslationsCategoriesAndSkuCombinationsRemainConsistent() throws Exception {
        var category=catalog.saveCategory(null,new CatalogModels.CategoryInput("keyboards","Bàn phím","Keyboards",true));
        catalog.assign(productId,new CatalogModels.Assignment(category.id(),0L));
        catalog.translate(productId,"en",new CatalogModels.Translation("Keyboard","Compact",1L));
        assertThat(catalog.detail(productId,"en",false).product().name()).isEqualTo("Keyboard");
        assertThatThrownBy(()->catalog.translate(productId,"en",new CatalogModels.Translation("Stale",null,0L))).isInstanceOf(ConflictException.class);
        catalog.saveVariant(productId,variantId,new CatalogModels.VariantInput("KB-WHITE",new BigDecimal("500000"),false,List.of()));
        long option=catalog.addOption(productId,new CatalogModels.OptionInput("color","Màu","Color"));
        long white=catalog.addValue(productId,option,new CatalogModels.ValueInput("white","Trắng","White"));
        long black=catalog.addValue(productId,option,new CatalogModels.ValueInput("black","Đen","Black"));
        catalog.saveVariant(productId,variantId,new CatalogModels.VariantInput("KB-WHITE",new BigDecimal("500000"),true,List.of(white)));
        long second=catalog.saveVariant(productId,null,new CatalogModels.VariantInput("KB-BLACK",new BigDecimal("600000"),true,List.of(black))).id();
        inventory.change(second,2,"Opening delivery",null,true);
        customers.changeItem(variantId,1,true);customers.changeItem(second,1,true);
        long order=checkout.checkout("two-skus",request()).response().order().id();
        assertThat(orders.getById(order).items()).hasSize(2);orders.cancel(order);
        assertThat(catalog.variant(second).stockQuantity()).isEqualTo(2);assertThat(catalog.variant(variantId).stockQuantity()).isEqualTo(5);
        assertThatThrownBy(()->catalog.saveVariant(productId,null,new CatalogModels.VariantInput("DUP",BigDecimal.ONE,true,List.of(black)))).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        mvc.perform(get("/api/categories?lang=en")).andExpect(status().isOk()).andExpect(jsonPath("$[0].name").value("Keyboards"));
        mvc.perform(get("/api/catalog/products?lang=en&category="+category.id()+"&inStock=true&sort=price,desc")).andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(get("/api/catalog/products?lang=invalid")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/admin/catalog/products")).andExpect(status().isOk());
        products.changeAvailability(productId,new ProductAvailabilityRequest(false));
        mvc.perform(get("/api/admin/catalog/products?active=false")).andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(get("/api/catalog/products")).andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get("/api/admin/catalog/products/{id}",productId)).andExpect(status().isOk()).andExpect(jsonPath("$.variants.length()").value(2));
    }
    @Test void skuInventoryHttpEndpointsKeepReceiptAndBoundsSemantics() throws Exception {
        String path="/api/admin/variants/"+variantId;
        mvc.perform(get(path)).andExpect(status().isOk());
        mvc.perform(post(path+"/restock").header("Idempotency-Key","sku-http").contentType("application/json").content("{\"quantity\":2,\"reason\":\"Delivery\"}"))
            .andExpect(status().isOk()).andExpect(header().string("Idempotency-Replayed","false"));
        mvc.perform(post(path+"/restock").header("Idempotency-Key","sku-http").contentType("application/json").content("{\"quantity\":2,\"reason\":\"Delivery\"}"))
            .andExpect(status().isOk()).andExpect(header().string("Idempotency-Replayed","true"));
        mvc.perform(post(path+"/adjust-stock").header("Idempotency-Key","sku-http").contentType("application/json").content("{\"delta\":2,\"reason\":\"Delivery\"}")).andExpect(status().isConflict());
        mvc.perform(post(path+"/adjust-stock").contentType("application/json").content("{\"delta\":-2,\"reason\":\"Damaged\"}")).andExpect(status().isOk());
        mvc.perform(get(path+"/stock-movements?size=1")).andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(3));
        mvc.perform(get(path+"/stock-movements?size=1&page=2147483647")).andExpect(status().isOk()).andExpect(jsonPath("$.last").value(true));
        mvc.perform(get(path+"/stock-reconciliation")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CONSISTENT"));
        inventory.change(variantId,Integer.MAX_VALUE-5,"Capacity test",null,true);
        assertThatThrownBy(()->inventory.change(variantId,1,"Overflow","overflow",true)).isInstanceOf(ConflictException.class);
        assertThatThrownBy(()->inventory.change(variantId,0,"Invalid",null,false)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(()->inventory.change(variantId,1,"Invalid","bad key",true)).isInstanceOf(BadRequestException.class);
        assertThat(catalog.variant(variantId).stockQuantity()).isEqualTo(Integer.MAX_VALUE);
    }
    @Test void checkoutHttpStatusOwnershipAndReportCurrencyAreExplicit() throws Exception {
        customers.changeItem(variantId,1,true);var cart=customers.cart("vi");
        String body="{\"cartRevision\":"+cart.revision()+",\"addressId\":"+addressId+",\"paymentMethod\":\"COD\"}";
        mvc.perform(post("/api/checkout").contentType("application/json").content(body)).andExpect(status().isBadRequest());
        mvc.perform(post("/api/checkout").header("Idempotency-Key","http-checkout").contentType("application/json").content(body)).andExpect(status().isCreated());
        mvc.perform(post("/api/checkout").header("Idempotency-Key","http-checkout").contentType("application/json").content(body)).andExpect(status().isOk());
        mvc.perform(get("/api/shop-config").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.shippingFee").value(30000));
        long id=jdbc.queryForObject("SELECT id FROM customer_orders",Long.class);orders.confirm(id);orders.ship(id);orders.deliver(id);
        jdbc.execute("INSERT INTO customer_orders(status,total_amount,created_at) VALUES ('DELIVERED',999999999,now())");
        mvc.perform(get("/api/admin/shop-reports/summary")).andExpect(status().isOk()).andExpect(jsonPath("$.deliveredOrderValue").value("500000.00"));
        mvc.perform(get("/api/admin/shop-reports/low-stock?limit=1&threshold=5")).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
        mvc.perform(post("/api/admin/orders/{id}/cod/collect",id)).andExpect(status().isOk()).andExpect(jsonPath("$.codStatus").value("COLLECTED"));
        mvc.perform(get("/api/admin/shop-reports/summary?from=2026-12-31&to=2026-01-01")).andExpect(status().isBadRequest());
    }
    @Test void adminCatalogAndImageHttpWorkflowUsesActualStorageAndValidation() throws Exception {
        long draft=products.create(new ProductRequest("Draft",null,new BigDecimal("100000"),1)).id();
        long sku=jdbc.queryForObject("SELECT id FROM product_variants WHERE product_id=?",Long.class,draft);
        String categoryBody="{\"slug\":\"admin-demo\",\"nameVi\":\"Phụ kiện\",\"nameEn\":\"Accessories\",\"active\":true}";
        var created=mvc.perform(post("/api/admin/categories").contentType("application/json").content(categoryBody)).andExpect(status().isCreated()).andReturn();
        long category=mapper.readTree(created.getResponse().getContentAsString()).path("id").asLong();
        mvc.perform(put("/api/admin/categories/{id}",category).contentType("application/json").content(categoryBody)).andExpect(status().isOk());
        mvc.perform(get("/api/admin/categories")).andExpect(status().isOk());
        mvc.perform(patch("/api/admin/catalog/products/{id}/category",draft).contentType("application/json").content("{\"categoryId\":"+category+",\"expectedMetadataRevision\":0}")).andExpect(status().isOk());
        mvc.perform(put("/api/admin/catalog/products/{id}/translations/en",draft).contentType("application/json").content("{\"name\":\"Keyboard EN\",\"description\":\"Compact\",\"expectedMetadataRevision\":1}")).andExpect(status().isOk());
        var optionResult=mvc.perform(post("/api/admin/catalog/products/{id}/options",draft).contentType("application/json").content("{\"code\":\"color\",\"nameVi\":\"Màu\",\"nameEn\":\"Color\"}")).andExpect(status().isCreated()).andReturn();
        long option=Long.parseLong(optionResult.getResponse().getContentAsString());
        var valueResult=mvc.perform(post("/api/admin/catalog/products/{id}/options/{optionId}/values",draft,option).contentType("application/json").content("{\"code\":\"white\",\"labelVi\":\"Trắng\",\"labelEn\":\"White\"}")).andExpect(status().isCreated()).andReturn();
        long value=Long.parseLong(valueResult.getResponse().getContentAsString());
        mvc.perform(put("/api/admin/catalog/products/{id}/variants/{variantId}",draft,sku).contentType("application/json").content("{\"sku\":\"ADMIN-SKU\",\"price\":100000,\"active\":true,\"valueIds\":["+value+"]}")).andExpect(status().isOk());
        mvc.perform(post("/api/admin/catalog/products/{id}/variants",draft).contentType("application/json").content("{\"sku\":\"OTHER\",\"price\":100000,\"active\":true,\"valueIds\":["+value+"]}")).andExpect(status().isConflict());
        mvc.perform(get("/api/catalog/products/{id}?lang=en",draft)).andExpect(status().isOk()).andExpect(jsonPath("$.product.name").value("Keyboard EN"));
        var bytes=new java.io.ByteArrayOutputStream();javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(3,2,java.awt.image.BufferedImage.TYPE_INT_RGB),"png",bytes);
        var uploaded=mvc.perform(multipart("/api/admin/catalog/products/{id}/images",draft).file(new org.springframework.mock.web.MockMultipartFile("file","../../untrusted.php","text/html",bytes.toByteArray())))
            .andExpect(status().isCreated()).andReturn();
        long image=mapper.readTree(uploaded.getResponse().getContentAsString()).path("id").asLong();
        try {
            mvc.perform(get("/api/catalog/images/{id}",image)).andExpect(status().isOk()).andExpect(content().contentType("image/png"));
            mvc.perform(patch("/api/admin/catalog/products/{id}/images/{imageId}",draft,image).contentType("application/json").content("{\"position\":1,\"cover\":true}")).andExpect(status().isOk());
            products.changeAvailability(draft,new ProductAvailabilityRequest(false));
            mvc.perform(get("/api/catalog/images/{id}",image).with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous())).andExpect(status().isNotFound());
        } finally {mvc.perform(delete("/api/admin/catalog/products/{id}/images/{imageId}",draft,image)).andExpect(status().isNoContent());}
        mvc.perform(multipart("/api/admin/catalog/products/{id}/images",draft).file(new org.springframework.mock.web.MockMultipartFile("file","bad.png","image/png","not an image".getBytes())))
            .andExpect(status().isBadRequest());
    }
    @Test void expirationVoidsCodAndHistoryOnlyOnceWithoutSleeping(){
        customers.changeItem(variantId,1,true);long id=checkout.checkout("expire",request()).response().order().id();
        java.time.Instant cutoff=java.time.Instant.parse("2026-01-01T00:00:00Z");
        jdbc.update("UPDATE customer_orders SET created_at=? WHERE id=?",cutoff.minusSeconds(1).atOffset(java.time.ZoneOffset.UTC),id);
        assertThat(expiration.expire(id,cutoff)).isTrue();assertThat(expiration.expire(id,cutoff)).isFalse();
        assertThat(checkout.detail(id).codStatus()).isEqualTo("VOIDED");assertThat(catalog.variant(variantId).stockQuantity()).isEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM order_status_history WHERE order_id=? AND actor_type='SYSTEM'",Long.class,id)).isEqualTo(1);
    }
    @Test void largeCheckoutAmountsAreExactDecimalStringsOnTheWire() throws Exception {
        long p=products.create(new ProductRequest("Large amount",null,new BigDecimal("999999999999"),1000000)).id();
        long v=jdbc.queryForObject("SELECT id FROM product_variants WHERE product_id=?",Long.class,p);
        catalog.saveVariant(p,v,new CatalogModels.VariantInput("LARGE",new BigDecimal("999999999999"),true,List.of()));
        customers.changeItem(v,1000000,true);long revision=customers.cart("vi").revision();
        mvc.perform(post("/api/checkout").header("Idempotency-Key","large-money").contentType("application/json")
            .content("{\"cartRevision\":"+revision+",\"addressId\":"+addressId+",\"paymentMethod\":\"COD\"}"))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.merchandiseAmount").value("999999999999000000.00"))
            .andExpect(jsonPath("$.payableAmount").value("999999999999030000.00"))
            .andExpect(jsonPath("$.lines[0].subtotal").value("999999999999000000.00"));
        assertThat(catalog.variant(v).stockQuantity()).isZero();
    }
    @Test void separateSkuOrdersReallyWaitForTheProductLockAndCannotOversell() throws Exception {
        inventory.change(variantId,-4,"Last unit fixture",null,false);
        var held=new CountDownLatch(1);var release=new CountDownLatch(1);var executor=authenticatedExecutor(2);
        var request=new CreateOrderRequest(List.of(new CreateOrderRequest.Item(null,1,variantId)));
        try {
            var first=executor.submit(()->new org.springframework.transaction.support.TransactionTemplate(transactions).execute(tx->{
                orders.create(request);held.countDown();
                try{if(!release.await(15,TimeUnit.SECONDS)){throw new IllegalStateException("Latch timeout");}}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException(e);}
                return true;
            }));
            assertThat(held.await(10,TimeUnit.SECONDS)).isTrue();
            var second=executor.submit(()->{try{orders.create(request);return true;}catch(ConflictException e){return false;}});
            boolean waiting=false;long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(4);
            while(System.nanoTime()<deadline){
                if(jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE datname=current_database() AND wait_event_type='Lock' AND query ILIKE '%products%'",Long.class)>0){waiting=true;break;}
                java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
            }
            assertThat(waiting).as("second SKU order waits for the real PostgreSQL lock").isTrue();
            release.countDown();assertThat(first.get(15,TimeUnit.SECONDS)).isTrue();assertThat(second.get(15,TimeUnit.SECONDS)).isFalse();
            assertThat(catalog.variant(variantId).stockQuantity()).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM customer_orders",Long.class)).isEqualTo(1);
        }finally{release.countDown();executor.shutdownNow();}
    }
}
