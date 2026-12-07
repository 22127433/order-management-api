package com.example.ordermanagement.order;

import com.example.ordermanagement.common.*;
import com.example.ordermanagement.customer.CustomerService;
import com.example.ordermanagement.customer.CustomerModels.Address;
import com.example.ordermanagement.security.CurrentUser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service @PreAuthorize("hasAnyRole('CUSTOMER','ADMIN')")
public class CheckoutService {
    public record Request(@NotNull @Min(0) Long cartRevision,@NotNull @Positive Long addressId,@Size(max=500) String note,
                          @NotNull @Pattern(regexp="COD") String paymentMethod) {
        public Request {note=note==null?"":note.strip();}
    }
    public record Fulfillment(OrderResponse order,
            @com.fasterxml.jackson.annotation.JsonFormat(shape=com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING) BigDecimal shippingFee,
            @com.fasterxml.jackson.annotation.JsonFormat(shape=com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING) BigDecimal payableAmount,
            String currency,Address address,String codStatus,
            @com.fasterxml.jackson.annotation.JsonFormat(shape=com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING) BigDecimal merchandiseAmount,
            List<Line> lines) { }
    public record Line(Long id,Long productId,Long variantId,String name,String sku,int quantity,String unitPrice,String subtotal) { }
    public record Result(Fulfillment response,boolean replayed) { }
    public record Config(BigDecimal shippingFee,String currency,String paymentMethod) { }
    private final CustomerService customers;private final OrderService orders;private final OrderIdempotencyRepository receipts;
    private final JdbcTemplate jdbc;private final CurrentUser user;private final ObjectMapper mapper;private final EntityManager em;
    private final BigDecimal shippingFee;private final Clock clock;
    public CheckoutService(CustomerService customers,OrderService orders,OrderIdempotencyRepository receipts,JdbcTemplate jdbc,
            CurrentUser user,ObjectMapper mapper,EntityManager em,Clock clock,@Value("${app.checkout.shipping-fee:30000}") BigDecimal shippingFee){
        this.customers=customers;this.orders=orders;this.receipts=receipts;this.jdbc=jdbc;this.user=user;this.mapper=mapper;this.em=em;this.clock=clock;
        if(shippingFee.signum()<0 || shippingFee.stripTrailingZeros().scale()>0 || shippingFee.compareTo(new BigDecimal("1000000000"))>0){throw new IllegalArgumentException("Invalid VND shipping fee");}this.shippingFee=shippingFee;
    }
    @PreAuthorize("permitAll()")
    public Config config(){return new Config(shippingFee,"VND","COD");}
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Result checkout(String key,Request request){
        if(key==null || !key.matches("[A-Za-z0-9._:-]{1,128}")){throw new BadRequestException("A valid Idempotency-Key is required for checkout");}
        if(request==null || request.cartRevision()==null || request.cartRevision()<0 || request.addressId()==null || request.addressId()<1 || !"COD".equals(request.paymentMethod()) || request.note().length()>500){throw new BadRequestException("Invalid checkout request");}
        try{
            String payload="checkout-v1|"+mapper.writeValueAsString(request);
            if(!receipts.claim(user.id(),key,payload)){
                var saved=receipts.findCompleted(user.id(),key);
                if(!saved.canonicalPayload().equals(payload)){throw new ConflictException("Idempotency-Key was used for a different checkout");}
                return new Result(mapper.readValue(saved.responseBody(),Fulfillment.class),true);
            }
            long cartId=customers.lockCart();
            var cart=customers.cart("vi");
            if(cart.revision()!=request.cartRevision()){throw new ConflictException("Cart changed; reload before checkout");}
            if(cart.items().isEmpty()){throw new ConflictException("Cart is empty");}
            Address address=customers.address(request.addressId());
            var items=cart.items().stream().map(i->new CreateOrderRequest.Item(null,i.quantity(),i.variantId())).toList();
            OrderResponse order=orders.create(new CreateOrderRequest(items));em.flush();
            // All writes use the same datasource and transaction as order/stock/history.
            jdbc.update("INSERT INTO order_shipping_addresses VALUES (?,?,?,?,?,?,?,?)",order.id(),address.recipient(),address.phone(),address.province(),address.district(),address.ward(),address.line1(),request.note());
            BigDecimal payable=order.totalAmount().add(shippingFee);
            jdbc.update("UPDATE customer_orders SET currency='VND',shipping_fee=?,payable_amount=? WHERE id=?",shippingFee,payable,order.id());
            jdbc.update("INSERT INTO cod_payments(order_id,amount) VALUES (?,?)",order.id(),payable);
            customers.clear(cartId);
            Address snapshot=new Address(null,address.recipient(),address.phone(),address.province(),address.district(),address.ward(),address.line1(),false);
            Fulfillment response=new Fulfillment(order,shippingFee,payable,"VND",snapshot,"UNCOLLECTED",order.totalAmount(),lines(order.id(),"vi"));
            receipts.complete(user.id(),key,order.id(),mapper.writeValueAsString(response));
            return new Result(response,false);
        }catch(JsonProcessingException e){throw new IllegalStateException("Cannot encode checkout receipt");}
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Fulfillment detail(Long id){return detail(id,"vi");}
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Fulfillment detail(Long id,String lang){
        com.example.ordermanagement.product.CatalogService.language(lang);
        OrderResponse order=orders.getById(id); // Ownership is checked before any address/payment lookup.
        var money=jdbc.queryForMap("SELECT shipping_fee,payable_amount,currency FROM customer_orders WHERE id=?",id);
        Address address=jdbc.query("SELECT recipient,phone,province,district,ward,line1 FROM order_shipping_addresses WHERE order_id=?",
            (r,n)->new Address(null,r.getString(1),r.getString(2),r.getString(3),r.getString(4),r.getString(5),r.getString(6),false),id).stream().findFirst().orElse(null);
        String cod=jdbc.queryForList("SELECT status FROM cod_payments WHERE order_id=?",String.class,id).stream().findFirst().orElse(null);
        return new Fulfillment(order,(BigDecimal)money.get("shipping_fee"),(BigDecimal)money.get("payable_amount"),(String)money.get("currency"),address,cod,order.totalAmount(),lines(id,lang));
    }
    private List<Line> lines(Long id,String lang){
        // One projection query, including inactive products. Money is the original item snapshot;
        // names/SKU codes are current metadata, not invented historical name snapshots.
        return jdbc.query("""
            SELECT i.id,i.product_id,i.variant_id,coalesce(t.name,p.name),v.sku,i.quantity,i.unit_price,i.subtotal
            FROM order_items i JOIN products p ON p.id=i.product_id JOIN product_variants v ON v.id=i.variant_id
            LEFT JOIN product_translations t ON t.product_id=p.id AND t.locale=? WHERE i.order_id=? ORDER BY i.id
            """,(r,n)->new Line(r.getLong(1),r.getLong(2),r.getLong(3),r.getString(4),r.getString(5),r.getInt(6),r.getBigDecimal(7).toPlainString(),r.getBigDecimal(8).toPlainString()),lang,id);
    }
    @Transactional @PreAuthorize("hasRole('ADMIN')")
    public Fulfillment collect(Long id){
        var statuses=jdbc.queryForList("SELECT status FROM customer_orders WHERE id=? FOR UPDATE",String.class,id);
        if(statuses.isEmpty()){throw new ResourceNotFoundException("Order",id);}
        if(!"DELIVERED".equals(statuses.getFirst())){throw new ConflictException("COD can only be collected for DELIVERED orders");}
        var payments=jdbc.queryForList("SELECT status FROM cod_payments WHERE order_id=? FOR UPDATE",String.class,id);
        if(payments.isEmpty()){throw new ConflictException("This order has no COD payment record");}
        if("VOIDED".equals(payments.getFirst())){throw new ConflictException("COD is voided");}
        if("UNCOLLECTED".equals(payments.getFirst())){jdbc.update("UPDATE cod_payments SET status='COLLECTED',collected_at=?,collected_by=? WHERE order_id=?",clock.instant().atOffset(java.time.ZoneOffset.UTC),user.id(),id);}
        return detail(id);
    }
}
