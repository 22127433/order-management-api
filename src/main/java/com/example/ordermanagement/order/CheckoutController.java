package com.example.ordermanagement.order;

import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@RestController @Tag(name="Checkout and COD",description="Owner-scoped shipping snapshots and ADMIN recording of cash collection; no payment gateway")
public class CheckoutController {
    private final CheckoutService checkout;
    public CheckoutController(CheckoutService checkout){this.checkout=checkout;}
    @GetMapping("/api/shop-config") public CheckoutService.Config config(){return checkout.config();}
    @PostMapping("/api/checkout")
    @Operation(summary="Place the authenticated cart as a COD order",description="Idempotency-Key required. 201 for creation, 200 for original response replay; cart revision conflict and insufficient stock return 409. Stock, cart, order, shipping snapshot, histories and receipt commit together.")
    public ResponseEntity<CheckoutService.Fulfillment> create(@RequestHeader("Idempotency-Key") String key,@Valid @RequestBody CheckoutService.Request request){
        var result=checkout.checkout(key,request);
        return ResponseEntity.status(result.replayed()?HttpStatus.OK:HttpStatus.CREATED).header("Idempotency-Replayed",Boolean.toString(result.replayed())).location(java.net.URI.create("/api/orders/"+result.response().order().id())).body(result.response());
    }
    @GetMapping("/api/orders/{id}/fulfillment") public CheckoutService.Fulfillment get(@PathVariable Long id,@RequestParam(defaultValue="vi") String lang){return checkout.detail(id,lang);}
    @PostMapping("/api/admin/orders/{id}/cod/collect") public CheckoutService.Fulfillment collect(@PathVariable Long id){return checkout.collect(id);}
}
