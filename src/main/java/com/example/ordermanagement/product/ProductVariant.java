package com.example.ordermanagement.product;

import com.example.ordermanagement.common.ConflictException;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

@Entity
@Table(name = "product_variants")
public class ProductVariant {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "product_id") private Product product;
    @Column(nullable = false, length = 80) private String sku;
    @Column(nullable = false, length = 1000) private String combinationKey = "";
    @Column(nullable = false, precision = 19, scale = 2) private BigDecimal price;
    @Column(nullable = false) private int stockQuantity;
    @Column(nullable = false) private boolean active = true;
    @Column(length = 3) private String currency;

    protected ProductVariant() { }
    public ProductVariant(Product product, BigDecimal price, int stock) {
        this.product = product;
        this.sku = "SKU-" + UUID.randomUUID();
        setPrice(price);
        if (stock < 0) { throw new IllegalArgumentException("Stock cannot be negative"); }
        this.stockQuantity = stock;
    }
    public void setPrice(BigDecimal price) {
        if (price == null || price.signum() <= 0 || price.precision()-price.scale()>12) {
            throw new IllegalArgumentException("Invalid price");
        }
        this.price = price.setScale(2, RoundingMode.UNNECESSARY);
    }
    public void configure(String sku, String combination, BigDecimal price, boolean active) {
        if (price.stripTrailingZeros().scale()>0) { throw new ConflictException("VND price must be an integer"); }
        setPrice(price); this.sku=sku; this.combinationKey=combination; this.active=active; this.currency="VND";
    }
    public void ensureAvailable(int quantity) {
        if (quantity<=0) { throw new IllegalArgumentException("Quantity must be positive"); }
        if (stockQuantity<quantity) { throw new ConflictException("Insufficient stock for variant " + id); }
    }
    public void ensureSellable() {
        product.ensureActive();
        if (!active || !"VND".equals(currency)) { throw new ConflictException("Variant is inactive or its VND price is not confirmed"); }
    }
    public void adjust(int delta) {
        long after=(long)stockQuantity+delta;
        if (after<0 || after>Integer.MAX_VALUE) { throw new ConflictException("Stock adjustment exceeds storage bounds"); }
        stockQuantity=(int)after;
    }
    public Long getId(){return id;}
    public Product getProduct(){return product;}
    public String getSku(){return sku;}
    public BigDecimal getPrice(){return price;}
    public int getStockQuantity(){return stockQuantity;}
    public boolean isActive(){return active;}
    public String getCurrency(){return currency;}
}
