package com.example.ordermanagement.support;

import java.math.BigDecimal;
import java.util.*;
import java.util.regex.*;
import org.springframework.jdbc.core.JdbcTemplate;

/** Explicit default-SKU fixtures for old regression scenarios; never used by application code. */
public final class SkuFixtures {
    private SkuFixtures() { }
    public static long product(JdbcTemplate jdbc,String name,BigDecimal price,int stock,boolean active) {
        long id=jdbc.queryForObject("INSERT INTO products(name,active) VALUES (?,?) RETURNING id",Long.class,name,active);
        jdbc.update("INSERT INTO product_variants(product_id,sku,price,stock_quantity) VALUES (?,?,?,?)",id,"FIXTURE-"+id,price,stock);
        return id;
    }
    public static String withVariant(String original) {
        Matcher match=Pattern.compile("(?is)^\\s*INSERT INTO (order_items|stock_movements)\\s*\\(([^)]+)\\)\\s*(.*)$").matcher(original);
        if(!match.matches()){throw new IllegalArgumentException("Unsupported fixture INSERT");}
        String[] columns=match.group(2).split(",");List<String> select=new ArrayList<>();
        for(String raw:columns){String c=raw.trim();
            if(!c.matches("[a-z_]+")){throw new IllegalArgumentException("Unsafe column");}
            String type=switch(c){case "order_id","product_id","reference_order_id"->"bigint";case "created_at"->"timestamptz";
                case "movement_type","reason"->"text";case "unit_price","subtotal"->"numeric";default->"integer";};
            select.add("d."+c+"::"+type);
        }
        return "INSERT INTO "+match.group(1)+"(variant_id,"+match.group(2)+") SELECT coalesce(v.id,0),"+String.join(",",select)
            +" FROM ("+match.group(3)+") AS d("+match.group(2)+") LEFT JOIN product_variants v ON v.product_id=d.product_id::bigint";
    }
}
