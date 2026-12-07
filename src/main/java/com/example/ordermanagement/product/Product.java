package com.example.ordermanagement.product;

import com.example.ordermanagement.common.ConflictException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.math.RoundingMode;

@Entity
@Table(name = "products")
public class Product {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(length = 2000)
    private String description;

    @org.hibernate.annotations.Formula("(select min(v.price) from product_variants v where v.product_id=id)")
    private BigDecimal price;

    @org.hibernate.annotations.Formula("(select coalesce(sum(v.stock_quantity),0) from product_variants v where v.product_id=id)")
    private long stockQuantity;

    @jakarta.persistence.OneToMany(mappedBy="product", cascade=jakarta.persistence.CascadeType.ALL)
    @jakarta.persistence.OrderBy("id ASC")
    @org.hibernate.annotations.BatchSize(size=100)
    private java.util.List<ProductVariant> variants = new java.util.ArrayList<>();

    @Column(nullable = false)
    private boolean active = true;

    @Column(nullable = false)
    private long metadataRevision;

    protected Product() { }

    public Product(String name, String description, BigDecimal price, int stockQuantity) {
        if (stockQuantity < 0) {
            throw new IllegalArgumentException("Invalid product data");
        }
        applyMetadata(name, description, price);
        variants.add(new ProductVariant(this, price, stockQuantity));
    }

    public void updateMetadata(String name, String description, BigDecimal price) {
        if (metadataRevision == Long.MAX_VALUE) {
            throw new ConflictException("Product metadata revision limit reached");
        }
        applyMetadata(name, description, price);
        defaultVariant().setPrice(price);
        metadataRevision++;
    }

    public void ensureMetadataRevision(Long expected) {
        if (expected != null && expected != metadataRevision) {
            throw new ConflictException("Product metadata changed; reload the product before editing");
        }
    }

    private void applyMetadata(String name, String description, BigDecimal price) {
        if (name == null || name.isBlank() || name.length() > 120
                || (description != null && description.length() > 2000)
                || price == null || price.signum() <= 0 || price.precision() - price.scale() > 12) {
            throw new IllegalArgumentException("Invalid product data");
        }
        BigDecimal normalizedPrice = price.setScale(2, RoundingMode.UNNECESSARY);
        this.name = name.strip();
        this.description = description;
        this.price = normalizedPrice;
    }

    public void updateCatalogMetadata(String name,String description) {
        if(metadataRevision==Long.MAX_VALUE){throw new ConflictException("Metadata revision overflow");}
        if(name==null || name.isBlank() || name.length()>120 || description!=null && description.length()>2000){throw new IllegalArgumentException("Invalid metadata");}
        this.name=name.strip();this.description=description;metadataRevision++;
    }
    public ProductVariant defaultVariant() {
        if (variants.size()!=1) { throw new ConflictException("Select a variant for this product"); }
        return variants.getFirst();
    }
    public java.util.List<ProductVariant> getVariants() { return java.util.Collections.unmodifiableList(variants); }
    public void addVariant(ProductVariant variant) { variants.add(variant); }
    public void ensureStockAvailable(int quantity) { defaultVariant().ensureAvailable(quantity); }
    public void ensureActive() {
        if (!active) { throw new ConflictException("Product " + id + " is inactive and cannot be ordered"); }
    }
    public void changeAvailability(boolean active) { this.active=active; }
    public void deductStock(int quantity) { defaultVariant().ensureAvailable(quantity); defaultVariant().adjust(-quantity); }
    public void ensureStockCanBeRestored(int quantity) {
        if (quantity<=0) { throw new IllegalArgumentException("Quantity must be positive"); }
        if ((long)defaultVariant().getStockQuantity()+quantity>Integer.MAX_VALUE) {
            throw new ConflictException("Restoring stock would exceed the limit for product " + id);
        }
    }
    public void restoreStock(int quantity) { ensureStockCanBeRestored(quantity); defaultVariant().adjust(quantity); }
    public void adjustStock(int delta) {
        if (delta==0) { throw new IllegalArgumentException("Stock adjustment delta must not be zero"); }
        defaultVariant().adjust(delta);
    }

    public Long getId() { return id; }
    public String getName() { return name; }
    public String getDescription() { return description; }
    public BigDecimal getPrice() { return variants.isEmpty() ? price : variants.stream().map(ProductVariant::getPrice).min(BigDecimal::compareTo).orElseThrow(); }
    public int getStockQuantity() { return defaultVariant().getStockQuantity(); }
    public boolean isActive() { return active; }
    public long getMetadataRevision() { return metadataRevision; }
}
