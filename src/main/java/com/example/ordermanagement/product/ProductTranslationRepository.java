package com.example.ordermanagement.product;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ProductTranslationRepository {
    private final JdbcTemplate jdbc;
    public ProductTranslationRepository(JdbcTemplate jdbc){this.jdbc=jdbc;}
    public void save(Long productId,String locale,String name,String description){
        jdbc.update("INSERT INTO product_translations VALUES (?,?,?,?) ON CONFLICT(product_id,locale) DO UPDATE SET name=excluded.name,description=excluded.description",productId,locale,name,description);
    }
}
