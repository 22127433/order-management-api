package com.example.ordermanagement.product;

import static org.assertj.core.api.Assertions.*;
import com.example.ordermanagement.common.ConflictException;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class ProductVariantTest {
    @Test void adjustmentChecksLongBoundsBeforeChangingState() {
        var p=new Product("Keyboard",null,new BigDecimal("100000"),Integer.MAX_VALUE);
        var v=p.defaultVariant();
        assertThatThrownBy(()->v.adjust(1)).isInstanceOf(ConflictException.class);
        assertThat(v.getStockQuantity()).isEqualTo(Integer.MAX_VALUE);
        v.adjust(-Integer.MAX_VALUE);
        assertThatThrownBy(()->v.adjust(-1)).isInstanceOf(ConflictException.class);
        assertThat(v.getStockQuantity()).isZero();
    }
    @Test void legacyPriceRequiresExplicitVndConfirmation() {
        var v=new Product("Keyboard",null,new BigDecimal("59.90"),1).defaultVariant();
        assertThatThrownBy(v::ensureSellable).isInstanceOf(ConflictException.class);
        assertThatThrownBy(()->v.configure("KB","",new BigDecimal("59.90"),true)).isInstanceOf(ConflictException.class);
        v.configure("KB","",new BigDecimal("590000"),true);
        assertThatCode(v::ensureSellable).doesNotThrowAnyException();
    }
    @Test void parentAvailabilityAlsoProtectsVariantOrders() {
        var p=new Product("Keyboard",null,new BigDecimal("100000"),1);
        p.defaultVariant().configure("KB","",new BigDecimal("100000"),true);
        p.changeAvailability(false);
        assertThatThrownBy(p.defaultVariant()::ensureSellable).isInstanceOf(ConflictException.class);
    }
    @Test void variantDomainGuardsInvalidAmountsAndInactiveSkus() {
        var p=new Product("Keyboard",null,BigDecimal.ONE,1);
        assertThatThrownBy(()->new ProductVariant(p,BigDecimal.ONE,-1)).isInstanceOf(IllegalArgumentException.class);
        for(var value:java.util.List.of(BigDecimal.ZERO,new BigDecimal("-1"),new BigDecimal("1000000000000"))){
            assertThatThrownBy(()->p.defaultVariant().setPrice(value)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(()->p.defaultVariant().setPrice(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->p.defaultVariant().ensureAvailable(0)).isInstanceOf(IllegalArgumentException.class);
        p.defaultVariant().configure("KB","",BigDecimal.ONE,false);
        assertThatThrownBy(p.defaultVariant()::ensureSellable).isInstanceOf(ConflictException.class);
        assertThatThrownBy(()->p.updateCatalogMetadata(" ",null)).isInstanceOf(IllegalArgumentException.class);
    }
}
