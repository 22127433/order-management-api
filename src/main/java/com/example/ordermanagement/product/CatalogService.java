package com.example.ordermanagement.product;

import static com.example.ordermanagement.product.CatalogModels.*;
import com.example.ordermanagement.common.*;
import com.example.ordermanagement.inventory.*;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly=true)
public class CatalogService {
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final ProductRepository products;
    private final ProductVariantRepository variants;
    private final StockMovementRepository movements;
    private final EntityManager entityManager;
    public CatalogService(JdbcTemplate jdbc, ProductRepository products, ProductVariantRepository variants,
                          StockMovementRepository movements, EntityManager entityManager) {
        this.jdbc=jdbc; this.named=new NamedParameterJdbcTemplate(jdbc); this.products=products;
        this.variants=variants; this.movements=movements; this.entityManager=entityManager;
    }
    public static String language(String lang) {
        if (!Set.of("vi","en").contains(lang)) { throw new BadRequestException("lang must be vi or en"); }
        return lang;
    }
    public List<Category> categories(String lang, boolean admin) {
        language(lang);
        return jdbc.query("""
            SELECT c.id,c.slug,coalesce(nullif(t.name,''),v.name) AS name,c.active
            FROM categories c JOIN category_translations v ON v.category_id=c.id AND v.locale='vi'
            LEFT JOIN category_translations t ON t.category_id=c.id AND t.locale=?
            WHERE (? OR c.active) ORDER BY c.id
            """,(r,n)->new Category(r.getLong(1),r.getString(2),r.getString(3),r.getBoolean(4)),lang,admin);
    }
    public PageResponse<Card> search(ProductSearchQuery q, Long category, String lang, boolean admin) {
        language(lang);
        String filters=" WHERE (:admin OR (p.active AND EXISTS(SELECT 1 FROM product_variants a WHERE a.product_id=p.id AND a.active AND a.currency='VND') AND (c.id IS NULL OR c.active)))"
                +" AND (:category IS NULL OR p.category_id=:category) AND (:keyword IS NULL OR lower(coalesce(t.name,p.name)) LIKE :keyword ESCAPE '!')"
                +" AND (:min IS NULL OR s.min_price>=:min) AND (:max IS NULL OR s.min_price<=:max)"
                +" AND (:stock IS NULL OR (:stock AND s.stock>0) OR (NOT :stock AND s.stock=0))";
        String from="""
            FROM products p LEFT JOIN categories c ON c.id=p.category_id
            LEFT JOIN product_translations t ON t.product_id=p.id AND t.locale=:lang
            JOIN LATERAL (SELECT min(price) min_price,max(price) max_price,coalesce(sum(stock_quantity),0) stock
                FROM product_variants WHERE product_id=p.id AND (:admin OR (active AND currency='VND'))) s ON true
            """;
        String key=q.keyword()==null || q.keyword().isBlank()?null:"%"+q.keyword().toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_")+"%";
        var params=new MapSqlParameterSource().addValue("admin",admin).addValue("lang",lang)
                .addValue("category",category,java.sql.Types.BIGINT).addValue("keyword",key,java.sql.Types.VARCHAR)
                .addValue("min",q.minPrice(),java.sql.Types.NUMERIC).addValue("max",q.maxPrice(),java.sql.Types.NUMERIC)
                .addValue("stock",q.inStock(),java.sql.Types.BOOLEAN).addValue("limit",q.size()).addValue("offset",q.page()*q.size());
        String[] order=q.sort().split(",");
        String column=Map.of("id","p.id","name","coalesce(t.name,p.name)","price","s.min_price","stockQuantity","s.stock").get(order[0]);
        String direction=order.length==2 && order[1].equalsIgnoreCase("desc")?" DESC":" ASC";
        Long total=named.queryForObject("SELECT count(*) "+from+filters,params,Long.class);
        List<Card> rows=named.query("""
            SELECT p.id,coalesce(t.name,p.name) name,coalesce(t.description,p.description) description,p.category_id,
                s.min_price,s.max_price,s.stock,p.active,p.metadata_revision,
                (SELECT '/api/catalog/images/'||i.id FROM product_images i WHERE i.product_id=p.id ORDER BY i.cover DESC,i.position,i.id LIMIT 1) image
            """+from+filters+" ORDER BY "+column+direction+",p.id ASC LIMIT :limit OFFSET :offset",params,
                (r,n)->new Card(r.getLong("id"),r.getString("name"),r.getString("description"),r.getObject("category_id",Long.class),
                    r.getBigDecimal("min_price"),r.getBigDecimal("max_price"),r.getLong("stock"),r.getString("image"),r.getBoolean("active"),r.getLong("metadata_revision")));
        return new PageResponse<>(rows,q.page(),q.size(),total,(int)((total+q.size()-1)/q.size()),(long)(q.page()+1)*q.size()>=total);
    }
    public Detail detail(Long id, String lang, boolean admin) {
        language(lang);
        List<Card> cards=jdbc.query("""
            SELECT p.id,coalesce(t.name,p.name),coalesce(t.description,p.description),p.category_id,
                (SELECT min(price) FROM product_variants WHERE product_id=p.id AND (? OR active AND currency='VND')),
                (SELECT max(price) FROM product_variants WHERE product_id=p.id AND (? OR active AND currency='VND')),
                (SELECT coalesce(sum(stock_quantity),0) FROM product_variants WHERE product_id=p.id AND (? OR active AND currency='VND')),
                p.active,p.metadata_revision
            FROM products p LEFT JOIN product_translations t ON t.product_id=p.id AND t.locale=?
            LEFT JOIN categories c ON c.id=p.category_id WHERE p.id=? AND (? OR (p.active AND (c.id IS NULL OR c.active)
                AND EXISTS(SELECT 1 FROM product_variants WHERE product_id=p.id AND active AND currency='VND')))
            """,(r,n)->new Card(r.getLong(1),r.getString(2),r.getString(3),r.getObject(4,Long.class),r.getBigDecimal(5),r.getBigDecimal(6),r.getLong(7),null,r.getBoolean(8),r.getLong(9)),
                admin,admin,admin,lang,id,admin);
        if(cards.isEmpty()) { throw new ResourceNotFoundException("Product",id); }
        var vs=jdbc.query("SELECT id FROM product_variants WHERE product_id=? AND (? OR active AND currency='VND') ORDER BY id",(r,n)->r.getLong(1),id,admin);
        // Bounded per-product detail; catalog pages never load entity/item collections.
        var options=jdbc.query("SELECT id,code,coalesce(nullif(CASE WHEN ?='en' THEN name_en END,''),name_vi) FROM product_options WHERE product_id=? ORDER BY id",
                (r,n)->new Option(r.getLong(1),r.getString(2),r.getString(3),List.of()),lang,id).stream().map(o->new Option(o.id(),o.code(),o.name(),
                    jdbc.query("SELECT id,code,coalesce(nullif(CASE WHEN ?='en' THEN label_en END,''),label_vi) FROM product_option_values WHERE option_id=? ORDER BY id",
                        (r,n)->new Value(r.getLong(1),r.getString(2),r.getString(3)),lang,o.id()))).toList();
        var images=jdbc.query("SELECT id,variant_id,position,cover FROM product_images WHERE product_id=? ORDER BY cover DESC,position,id",
                (r,n)->new Image(r.getLong(1),r.getObject(2,Long.class),"/api/catalog/images/"+r.getLong(1),r.getInt(3),r.getBoolean(4)),id);
        return new Detail(cards.getFirst(),vs.stream().map(this::variant).toList(),options,images);
    }
    public Variant variant(Long id) {
        var rows=jdbc.query("SELECT id,product_id,sku,price,stock_quantity,active,currency FROM product_variants WHERE id=?",(r,n)->new Variant(r.getLong(1),r.getLong(2),r.getString(3),r.getBigDecimal(4),r.getInt(5),r.getBoolean(6),r.getString(7),List.of()),id);
        if(rows.isEmpty()) {throw new ResourceNotFoundException("Variant",id);}
        var v=rows.getFirst();
        return new Variant(v.id(),v.productId(),v.sku(),v.price(),v.stockQuantity(),v.active(),v.currency(),jdbc.queryForList("SELECT value_id FROM variant_option_values WHERE variant_id=? ORDER BY option_id",Long.class,id));
    }
    @Transactional @PreAuthorize("hasRole('ADMIN')")
    public Category saveCategory(Long id, CategoryInput request) {
        if(id==null) {id=jdbc.queryForObject("INSERT INTO categories(slug,active) VALUES (?,?) RETURNING id",Long.class,request.slug(),request.active());}
        else if(jdbc.update("UPDATE categories SET slug=?,active=? WHERE id=?",request.slug(),request.active(),id)!=1) {throw new ResourceNotFoundException("Category",id);}
        translateCategory(id,"vi",request.nameVi()); translateCategory(id,"en",request.nameEn());
        final Long categoryId=id;
        return categories("vi",true).stream().filter(c->c.id().equals(categoryId)).findFirst().orElseThrow();
    }
    private void translateCategory(Long id,String lang,String name) {
        if(name!=null&&!name.isBlank()) {jdbc.update("INSERT INTO category_translations VALUES (?,?,?) ON CONFLICT(category_id,locale) DO UPDATE SET name=excluded.name",id,lang,name.strip());}
        else {jdbc.update("DELETE FROM category_translations WHERE category_id=? AND locale=?",id,lang);}
    }
    public Product lockProduct(Long id) {return products.findByIdForUpdate(id).orElseThrow(()->new ResourceNotFoundException("Product",id));}
    @Transactional @PreAuthorize("hasRole('ADMIN')")
    public void translate(Long id,String lang,Translation request) {
        language(lang); Product p=lockProduct(id); p.ensureMetadataRevision(request.expectedMetadataRevision());
        jdbc.update("INSERT INTO product_translations VALUES (?,?,?,?) ON CONFLICT(product_id,locale) DO UPDATE SET name=excluded.name,description=excluded.description",id,lang,request.name().strip(),request.description());
        p.updateCatalogMetadata(lang.equals("vi")?request.name():p.getName(),lang.equals("vi")?request.description():p.getDescription());
    }
    @Transactional @PreAuthorize("hasRole('ADMIN')")
    public void assign(Long id,Assignment request) {
        var p=lockProduct(id);p.ensureMetadataRevision(request.expectedMetadataRevision());
        jdbc.update("UPDATE products SET category_id=? WHERE id=?",request.categoryId(),id);
        p.updateCatalogMetadata(p.getName(),p.getDescription());
    }
    @Transactional @PreAuthorize("hasRole('ADMIN')")
    public Long addOption(Long productId,OptionInput request) {
        lockProduct(productId);
        return jdbc.queryForObject("INSERT INTO product_options(product_id,code,name_vi,name_en) VALUES (?,?,?,?) RETURNING id",Long.class,productId,request.code(),request.nameVi(),request.nameEn());
    }
    @Transactional @PreAuthorize("hasRole('ADMIN')")
    public Long addValue(Long productId,Long optionId,ValueInput request) {
        lockProduct(productId);
        if(jdbc.queryForObject("SELECT count(*) FROM product_options WHERE id=? AND product_id=?",Integer.class,optionId,productId)!=1) {throw new ResourceNotFoundException("Option",optionId);}
        return jdbc.queryForObject("INSERT INTO product_option_values(option_id,code,label_vi,label_en) VALUES (?,?,?,?) RETURNING id",Long.class,optionId,request.code(),request.labelVi(),request.labelEn());
    }
    @Transactional @PreAuthorize("hasRole('ADMIN')")
    public Variant saveVariant(Long productId,Long variantId,VariantInput request) {
        Product p=lockProduct(productId);
        var ids=new TreeSet<>(request.valueIds());
        if(ids.size()!=request.valueIds().size()) {throw new BadRequestException("Duplicate option value");}
        var values=ids.isEmpty()?List.<Map<String,Object>>of():named.queryForList("SELECT v.id,v.option_id FROM product_option_values v JOIN product_options o ON o.id=v.option_id WHERE o.product_id=:p AND v.id IN (:ids)",Map.of("p",productId,"ids",ids));
        long optionCount=jdbc.queryForObject("SELECT count(*) FROM product_options WHERE product_id=?",Long.class,productId);
        if(values.size()!=ids.size() || values.stream().map(v->v.get("option_id")).distinct().count()!=optionCount || ids.size()!=optionCount) {throw new BadRequestException("Select exactly one value for each product option");}
        String key=String.join(",",ids.stream().map(Object::toString).toList());
        ProductVariant v=variantId==null?new ProductVariant(p,request.price(),0):p.getVariants().stream().filter(a->a.getId().equals(variantId)).findFirst().orElseThrow(()->new ResourceNotFoundException("Variant",variantId));
        v.configure(request.sku(),key,request.price(),request.active());
        if(variantId==null) {p.addVariant(v); variants.saveAndFlush(v); movements.saveAndFlush(StockMovement.forVariant(v,StockMovementType.INITIAL_STOCK,0,0,null,null));}
        entityManager.flush();
        jdbc.update("DELETE FROM variant_option_values WHERE variant_id=?",v.getId());
        for(var value:values) {jdbc.update("INSERT INTO variant_option_values VALUES (?,?,?,?)",v.getId(),productId,value.get("option_id"),value.get("id"));}
        return variant(v.getId());
    }
}
