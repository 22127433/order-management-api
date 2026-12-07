package com.example.ordermanagement.product;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.util.List;

public final class CatalogModels {
    private CatalogModels() { }
    public record Translation(@NotBlank @Size(max=120) String name, @Size(max=2000) String description,
                              @PositiveOrZero Long expectedMetadataRevision) { }
    public record CategoryInput(@NotBlank @Pattern(regexp="[a-z0-9]+(?:-[a-z0-9]+)*") @Size(max=100) String slug,
                                @NotBlank @Size(max=120) String nameVi, @Size(max=120) String nameEn, boolean active) { }
    public record Category(Long id, String slug, String name, boolean active) { }
    public record OptionInput(@NotBlank @Pattern(regexp="[a-z0-9-]{1,50}") String code,
                              @NotBlank @Size(max=100) String nameVi, @Size(max=100) String nameEn) { }
    public record ValueInput(@NotBlank @Pattern(regexp="[a-z0-9-]{1,50}") String code,
                             @NotBlank @Size(max=100) String labelVi, @Size(max=100) String labelEn) { }
    public record Option(Long id, String code, String name, List<Value> values) { }
    public record Value(Long id, String code, String label) { }
    public record VariantInput(@NotBlank @Size(max=80) @Pattern(regexp="[A-Za-z0-9._-]+") String sku,
                               @NotNull @DecimalMin("1") @Digits(integer=12,fraction=0) BigDecimal price,
                               @NotNull Boolean active, @NotNull @Size(max=10) List<@NotNull @Positive Long> valueIds) { }
    public record Variant(Long id, Long productId, String sku, BigDecimal price, int stockQuantity,
                          boolean active, String currency, List<Long> valueIds) { }
    public record Card(Long id, String name, String description, Long categoryId, BigDecimal minPrice,
                       BigDecimal maxPrice, long stockQuantity, String imageUrl, boolean active, long metadataRevision) { }
    public record Detail(Card product, List<Variant> variants, List<Option> options, List<Image> images) { }
    public record Image(Long id, Long variantId, String url, int position, boolean cover) { }
    public record ImageUpdate(@Min(0) @Max(9) int position, boolean cover) { }
    public record Assignment(@Positive Long categoryId, @PositiveOrZero Long expectedMetadataRevision) { }
}
