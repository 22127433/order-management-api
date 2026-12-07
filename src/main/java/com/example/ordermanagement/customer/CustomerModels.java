package com.example.ordermanagement.customer;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.util.List;

public final class CustomerModels {
    private CustomerModels() { }
    public record Profile(String displayName,String phone,String email,String role) { }
    public record ProfileInput(@NotBlank @Size(max=120) String displayName,@NotNull @Size(max=20) @Pattern(regexp="[+0-9 ()-]*") String phone) { }
    public record Address(Long id,String recipient,String phone,String province,String district,String ward,String line1,boolean defaultAddress) { }
    public record AddressInput(@NotBlank @Size(max=120) String recipient,
            @NotBlank @Pattern(regexp="[+0-9 ()-]{8,20}") String phone,@NotBlank @Size(max=200) String province,
            @NotBlank @Size(max=200) String district,@NotBlank @Size(max=200) String ward,
            @NotBlank @Size(max=200) String line1,boolean defaultAddress) { }
    public record CartItem(Long variantId,Long productId,String name,String sku,BigDecimal price,int quantity,int availableStock,boolean active,String imageUrl) { }
    public record Cart(Long id,long revision,List<CartItem> items,
            @com.fasterxml.jackson.annotation.JsonFormat(shape=com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING)
            @io.swagger.v3.oas.annotations.media.Schema(type="string",example="1000000.00",description="Exact decimal VND, encoded as string to preserve browser precision") BigDecimal totalAmount) { }
    public record AddItem(@NotNull @Positive Long variantId,@NotNull @Min(1) @Max(1000000) Integer quantity) { }
    public record Quantity(@NotNull @Min(1) @Max(1000000) Integer quantity) { }
}
