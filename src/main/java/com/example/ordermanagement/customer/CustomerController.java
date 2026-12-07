package com.example.ordermanagement.customer;

import static com.example.ordermanagement.customer.CustomerModels.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import io.swagger.v3.oas.annotations.tags.Tag;

@RestController @Tag(name="Customer account and cart",description="Authenticated, server-derived ownership. Cart does not reserve stock.")
public class CustomerController {
    private final CustomerService customers;
    public CustomerController(CustomerService customers){this.customers=customers;}
    @GetMapping("/api/me") public Profile profile(){return customers.profile();}
    @PutMapping("/api/me") public Profile profile(@Valid @RequestBody ProfileInput body){return customers.updateProfile(body);}
    @GetMapping("/api/me/addresses") public java.util.List<Address> addresses(){return customers.addresses();}
    @PostMapping("/api/me/addresses") @ResponseStatus(HttpStatus.CREATED) public Address address(@Valid @RequestBody AddressInput body){return customers.saveAddress(null,body);}
    @PutMapping("/api/me/addresses/{id}") public Address address(@PathVariable Long id,@Valid @RequestBody AddressInput body){return customers.saveAddress(id,body);}
    @DeleteMapping("/api/me/addresses/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) public void delete(@PathVariable Long id){customers.deleteAddress(id);}
    @GetMapping("/api/cart") public Cart cart(@RequestParam(defaultValue="vi") String lang){return customers.cart(lang);}
    @PostMapping("/api/cart/items") public Cart add(@Valid @RequestBody AddItem body){return customers.changeItem(body.variantId(),body.quantity(),true);}
    @PutMapping("/api/cart/items/{variantId}") public Cart change(@PathVariable Long variantId,@Valid @RequestBody Quantity body){return customers.changeItem(variantId,body.quantity(),false);}
    @DeleteMapping("/api/cart/items/{variantId}") public Cart remove(@PathVariable Long variantId){return customers.removeItem(variantId);}
}
