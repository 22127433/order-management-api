package com.example.ordermanagement.customer;

import static com.example.ordermanagement.customer.CustomerModels.*;
import com.example.ordermanagement.common.*;
import com.example.ordermanagement.product.CatalogService;
import com.example.ordermanagement.security.CurrentUser;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service @PreAuthorize("hasAnyRole('CUSTOMER','ADMIN')") @Transactional(readOnly=true)
public class CustomerService {
    private final JdbcTemplate jdbc; private final CurrentUser user;
    public CustomerService(JdbcTemplate jdbc,CurrentUser user){this.jdbc=jdbc;this.user=user;}
    public Profile profile(){return jdbc.queryForObject("SELECT coalesce(p.display_name,''),coalesce(p.phone,''),u.email,u.role FROM app_users u LEFT JOIN customer_profiles p ON p.user_id=u.id WHERE u.id=?",
            (r,n)->new Profile(r.getString(1),r.getString(2),r.getString(3),r.getString(4)),user.id());}
    @Transactional public Profile updateProfile(ProfileInput body){
        jdbc.update("INSERT INTO customer_profiles VALUES (?,?,?) ON CONFLICT(user_id) DO UPDATE SET display_name=excluded.display_name,phone=excluded.phone",user.id(),body.displayName().strip(),body.phone().strip());return profile();
    }
    public List<Address> addresses(){return jdbc.query("SELECT id,recipient,phone,province,district,ward,line1,default_address FROM user_addresses WHERE user_id=? ORDER BY default_address DESC,id",(r,n)->new Address(r.getLong(1),r.getString(2),r.getString(3),r.getString(4),r.getString(5),r.getString(6),r.getString(7),r.getBoolean(8)),user.id());}
    public Address address(Long id){return addresses().stream().filter(a->a.id().equals(id)).findFirst().orElseThrow(()->new ResourceNotFoundException("Address",id));}
    @Transactional public Address saveAddress(Long id,AddressInput body){
        // Serialize default-address changes on the owning user, including concurrent inserts.
        jdbc.queryForObject("SELECT id FROM app_users WHERE id=? FOR UPDATE",Long.class,user.id());
        if(id!=null){address(id);}
        if(body.defaultAddress()){jdbc.update("UPDATE user_addresses SET default_address=false WHERE user_id=?",user.id());}
        if(id==null){
            if(addresses().size()>=20){throw new ConflictException("At most 20 saved addresses");}
            id=jdbc.queryForObject("INSERT INTO user_addresses(user_id,recipient,phone,province,district,ward,line1,default_address) VALUES (?,?,?,?,?,?,?,?) RETURNING id",Long.class,user.id(),body.recipient().strip(),body.phone().strip(),body.province().strip(),body.district().strip(),body.ward().strip(),body.line1().strip(),body.defaultAddress());
        }else{jdbc.update("UPDATE user_addresses SET recipient=?,phone=?,province=?,district=?,ward=?,line1=?,default_address=? WHERE id=? AND user_id=?",body.recipient().strip(),body.phone().strip(),body.province().strip(),body.district().strip(),body.ward().strip(),body.line1().strip(),body.defaultAddress(),id,user.id());}
        return address(id);
    }
    @Transactional public void deleteAddress(Long id){
        jdbc.queryForObject("SELECT id FROM app_users WHERE id=? FOR UPDATE",Long.class,user.id());
        if(jdbc.update("DELETE FROM user_addresses WHERE id=? AND user_id=?",id,user.id())!=1){throw new ResourceNotFoundException("Address",id);}
    }
    @Transactional public Cart cart(String lang){
        CatalogService.language(lang);
        jdbc.update("INSERT INTO carts(user_id) VALUES (?) ON CONFLICT(user_id) DO NOTHING",user.id());
        var header=jdbc.queryForMap("SELECT id,revision FROM carts WHERE user_id=? FOR SHARE",user.id());
        Long id=((Number)header.get("id")).longValue();
        var items=jdbc.query("""
            SELECT v.id,p.id,coalesce(t.name,p.name),v.sku,v.price,i.quantity,v.stock_quantity,
                p.active AND v.active AND v.currency='VND' AND (c.id IS NULL OR c.active),
                (SELECT '/api/catalog/images/'||m.id FROM product_images m WHERE m.product_id=p.id ORDER BY m.cover DESC,m.position,m.id LIMIT 1)
            FROM cart_items i JOIN product_variants v ON v.id=i.variant_id JOIN products p ON p.id=v.product_id
            LEFT JOIN categories c ON c.id=p.category_id LEFT JOIN product_translations t ON t.product_id=p.id AND t.locale=?
            WHERE i.cart_id=? ORDER BY v.id
            """,(r,n)->new CartItem(r.getLong(1),r.getLong(2),r.getString(3),r.getString(4),r.getBigDecimal(5),r.getInt(6),r.getInt(7),r.getBoolean(8),r.getString(9)),lang,id);
        return new Cart(id,((Number)header.get("revision")).longValue(),items,items.stream().map(i->i.price().multiply(BigDecimal.valueOf(i.quantity()))).reduce(new BigDecimal("0.00"),BigDecimal::add));
    }
    @Transactional public long lockCart(){
        jdbc.update("INSERT INTO carts(user_id) VALUES (?) ON CONFLICT(user_id) DO NOTHING",user.id());
        return jdbc.queryForObject("SELECT id FROM carts WHERE user_id=? FOR UPDATE",Long.class,user.id());
    }
    @Transactional public Cart changeItem(Long variantId,int quantity,boolean add){
        long cartId=lockCart();
        var selection=jdbc.queryForList("SELECT v.stock_quantity FROM product_variants v JOIN products p ON p.id=v.product_id LEFT JOIN categories c ON c.id=p.category_id WHERE v.id=? AND v.active AND p.active AND v.currency='VND' AND (c.id IS NULL OR c.active)",Integer.class,variantId);
        if(quantity<1 || quantity>1_000_000){throw new BadRequestException("Quantity must be between 1 and 1000000");}
        if(selection.isEmpty()){throw new ConflictException("Variant cannot currently be purchased");}
        int previous=jdbc.queryForList("SELECT quantity FROM cart_items WHERE cart_id=? AND variant_id=?",Integer.class,cartId,variantId).stream().findFirst().orElse(0);
        long next=add?(long)previous+quantity:quantity;
        if(next>1_000_000 || next>selection.getFirst()){throw new ConflictException("Insufficient stock for cart quantity");}
        if(previous==0&&jdbc.queryForObject("SELECT count(*) FROM cart_items WHERE cart_id=?",Integer.class,cartId)>=100){throw new ConflictException("At most 100 distinct SKUs in a cart");}
        jdbc.update("INSERT INTO cart_items VALUES (?,?,?) ON CONFLICT(cart_id,variant_id) DO UPDATE SET quantity=excluded.quantity",cartId,variantId,next);
        increment(cartId);return cart("vi");
    }
    @Transactional public Cart removeItem(Long variantId){long id=lockCart();jdbc.update("DELETE FROM cart_items WHERE cart_id=? AND variant_id=?",id,variantId);increment(id);return cart("vi");}
    @Transactional public void clear(long cartId){
        if(jdbc.queryForObject("SELECT count(*) FROM carts WHERE id=? AND user_id=?",Integer.class,cartId,user.id())!=1){throw new ResourceNotFoundException("Cart",cartId);}
        jdbc.update("DELETE FROM cart_items WHERE cart_id=?",cartId);increment(cartId);
    }
    private void increment(long id){if(jdbc.update("UPDATE carts SET revision=revision+1 WHERE id=? AND revision<9223372036854775807",id)!=1){throw new ConflictException("Cart revision limit reached");}}
}
