package com.example.ordermanagement.product;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProductRepository extends JpaRepository<Product, Long>, JpaSpecificationExecutor<Product> {
    Optional<Product> findByIdAndActiveTrue(Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Product p where p.id = :id")
    Optional<Product> findByIdForUpdate(@Param("id") Long id);
    @org.springframework.data.jpa.repository.Query("select v.product.id from ProductVariant v where v.id=:id")
    java.util.Optional<Long> findProductIdByVariantId(@org.springframework.data.repository.query.Param("id") Long id);
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select v from ProductVariant v where v.product.id in :ids order by v.id")
    java.util.List<ProductVariant> lockVariants(@org.springframework.data.repository.query.Param("ids") java.util.Collection<Long> ids);
    @org.springframework.data.jpa.repository.Query(value="select count(*) from products p join categories c on c.id=p.category_id where p.id in (:ids) and not c.active",nativeQuery=true)
    long hiddenCategories(@org.springframework.data.repository.query.Param("ids") java.util.Collection<Long> ids);
}
