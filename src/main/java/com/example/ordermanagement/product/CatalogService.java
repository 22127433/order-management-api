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
    private final com.example.ordermanagement.security.CurrentUser currentUser;
    public CatalogService(JdbcTemplate jdbc, ProductRepository products, ProductVariantRepository variants,
                          StockMovementRepository movements, EntityManager entityManager,com.example.ordermanagement.security.CurrentUser currentUser) {
        this.jdbc=jdbc; this.named=new NamedParameterJdbcTemplate(jdbc); this.products=products;
        this.variants=variants; this.movements=movements; this.entityManager=entityManager;
        this.currentUser=currentUser;
    }
    private void requireAdmin(boolean admin){if(admin&&!currentUser.isAdmin()){throw new org.springframework.security.access.AccessDeniedException("ADMIN is required");}}
    public static String language(String lang) {
        if (!Set.of("vi","en").contains(lang)) { throw new BadRequestException("lang must be vi or en"); }
        return lang;
    }
    public List<Category> categories(String lang, boolean admin) {
        requireAdmin(admin);
        language(lang);
        return jdbc.query("""
            SELECT c.id,c.slug,coalesce(nullif(t.name,''),v.name) AS name,c.active
            FROM categories c JOIN category_translations v ON v.category_id=c.id AND v.locale='vi'
            LEFT JOIN category_translations t ON t.category_id=c.id AND t.locale=?
            WHERE (? OR c.active) ORDER BY c.id
            """,(r,n)->new Category(r.getLong(1),r.getString(2),r.getString(3),r.getBoolean(4)),lang,admin);
    }
    public PageResponse<Card> search(ProductSearchQuery q, Long category, String lang, boolean admin) {
        return search(q,category,lang,admin,null);
    }
    public PageResponse<Card> search(ProductSearchQuery q, Long category, String lang, boolean admin,Boolean active) {
        requireAdmin(admin);
        language(lang);
        String filters=" WHERE (:admin OR (p.active AND EXISTS(SELECT 1 FROM product_variants a WHERE a.product_id=p.id AND a.active AND a.currency='VND') AND (c.id IS NULL OR c.active)))"
                +" AND (:active IS NULL OR p.active=:active) AND (:category IS NULL OR p.category_id=:category) AND (:keyword IS NULL OR lower(coalesce(t.name,p.name)) LIKE :keyword ESCAPE '!')"
                // Match both bounds on one eligible SKU; keep the aggregate range for display/sorting.
                +" AND ((:min IS NULL AND :max IS NULL) OR EXISTS (SELECT 1 FROM product_variants price_sku"
                +" WHERE price_sku.product_id=p.id AND price_sku.currency='VND' AND (:admin OR price_sku.active)"
                +" AND (:min IS NULL OR price_sku.price>=:min) AND (:max IS NULL OR price_sku.price<=:max)))"
                +" AND (:stock IS NULL OR (:stock AND s.stock>0) OR (NOT :stock AND s.stock=0))";
        String from="""
            FROM products p LEFT JOIN categories c ON c.id=p.category_id
            LEFT JOIN product_translations t ON t.product_id=p.id AND t.locale=:lang
            JOIN LATERAL (SELECT min(price) FILTER(WHERE currency='VND') min_price,max(price) FILTER(WHERE currency='VND') max_price,coalesce(sum(stock_quantity),0) stock
                FROM product_variants WHERE product_id=p.id AND (:admin OR (active AND currency='VND'))) s ON true
            """;
        String key=q.keyword()==null || q.keyword().isBlank()?null:"%"+q.keyword().toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_")+"%";
        var params=new MapSqlParameterSource().addValue("admin",admin).addValue("lang",lang)
                .addValue("active",active,java.sql.Types.BOOLEAN)
                .addValue("category",category,java.sql.Types.BIGINT).addValue("keyword",key,java.sql.Types.VARCHAR)
                .addValue("min",q.minPrice(),java.sql.Types.NUMERIC).addValue("max",q.maxPrice(),java.sql.Types.NUMERIC)
                .addValue("stock",q.inStock(),java.sql.Types.BOOLEAN).addValue("limit",q.size()).addValue("offset",q.page()*q.size());
        String[] order=q.sort().split(",");
        String column=Map.of("id","p.id","name","coalesce(t.name,p.name)","price","s.min_price","stockQuantity","s.stock").get(order[0].strip());
        String direction=order.length==2 && order[1].strip().equalsIgnoreCase("desc")?" DESC":" ASC";
        Long total=named.queryForObject("SELECT count(*) "+from+filters,params,Long.class);
        List<Card> rows=named.query("""
            SELECT p.id,coalesce(t.name,p.name) name,coalesce(t.description,p.description) description,p.category_id,
                s.min_price,s.max_price,s.stock,p.active,p.metadata_revision,
                (SELECT '/api/catalog/images/'||i.id FROM product_images i WHERE i.product_id=p.id ORDER BY i.cover DESC,i.position,i.id LIMIT 1) image
            """+from+filters+" ORDER BY "+column+direction+",p.id ASC LIMIT :limit OFFSET :offset",params,
                (r,n)->new Card(r.getLong("id"),r.getString("name"),r.getString("description"),r.getObject("category_id",Long.class),
                    r.getBigDecimal("min_price"),r.getBigDecimal("max_price"),r.getLong("stock"),r.getString("image"),r.getBoolean("active"),r.getLong("metadata_revision")));
        return new PageResponse<>(rows,q.page(),q.size(),total,(int)Math.min(Integer.MAX_VALUE,(total+q.size()-1)/q.size()),((long)q.page()+1)*q.size()>=total);
    }
    public Detail detail(Long id, String lang, boolean admin) {
        requireAdmin(admin);
        language(lang);
        List<Card> cards=jdbc.query("""
            SELECT p.id,coalesce(t.name,p.name),coalesce(t.description,p.description),p.category_id,
                (SELECT min(price) FROM product_variants WHERE product_id=p.id AND currency='VND' AND (? OR active)),
                (SELECT max(price) FROM product_variants WHERE product_id=p.id AND currency='VND' AND (? OR active)),
                (SELECT coalesce(sum(stock_quantity),0) FROM product_variants WHERE product_id=p.id AND (? OR active AND currency='VND')),
                p.active,p.metadata_revision
            FROM products p LEFT JOIN product_translations t ON t.product_id=p.id AND t.locale=?
            LEFT JOIN categories c ON c.id=p.category_id WHERE p.id=? AND (? OR (p.active AND (c.id IS NULL OR c.active)
                AND EXISTS(SELECT 1 FROM product_variants WHERE product_id=p.id AND active AND currency='VND')))
            """,(r,n)->new Card(r.getLong(1),r.getString(2),r.getString(3),r.getObject(4,Long.class),r.getBigDecimal(5),r.getBigDecimal(6),r.getLong(7),null,r.getBoolean(8),r.getLong(9)),
                admin,admin,admin,lang,id,admin);
        if(cards.isEmpty()) { throw new ResourceNotFoundException("Product",id); }
        Map<Long,List<Long>> selectedValues=new HashMap<>();
        jdbc.query("SELECT variant_id,value_id FROM variant_option_values WHERE product_id=? ORDER BY variant_id,option_id",
                (org.springframework.jdbc.core.RowCallbackHandler) r->selectedValues.computeIfAbsent(r.getLong(1),ignored->new ArrayList<>()).add(r.getLong(2)),id);
        var skus=jdbc.query("SELECT id,product_id,sku,price,stock_quantity,active,currency FROM product_variants WHERE product_id=? AND (? OR active AND currency='VND') ORDER BY id",
                (r,n)->new Variant(r.getLong(1),r.getLong(2),r.getString(3),r.getBigDecimal(4),r.getInt(5),r.getBoolean(6),r.getString(7),List.copyOf(selectedValues.getOrDefault(r.getLong(1),List.of()))),id,admin);
        Map<Long,Option> optionMap=new LinkedHashMap<>();
        jdbc.query("""
            SELECT o.id,o.code,coalesce(nullif(CASE WHEN ?='en' THEN o.name_en END,''),o.name_vi),
                v.id,v.code,coalesce(nullif(CASE WHEN ?='en' THEN v.label_en END,''),v.label_vi)
            FROM product_options o LEFT JOIN product_option_values v ON v.option_id=o.id
            WHERE o.product_id=? ORDER BY o.id,v.id
            """,(org.springframework.jdbc.core.RowCallbackHandler) r->{
                long optionId=r.getLong(1);
                if(!optionMap.containsKey(optionId)){optionMap.put(optionId,new Option(optionId,r.getString(2),r.getString(3),new ArrayList<>()));}
                Long value=r.getObject(4,Long.class);
                if(value!=null){optionMap.get(optionId).values().add(new Value(value,r.getString(5),r.getString(6)));}
            },lang,lang,id);
        var options=optionMap.values().stream().map(o->new Option(o.id(),o.code(),o.name(),List.copyOf(o.values()))).toList();
        var images=jdbc.query("""
            SELECT i.id,i.variant_id,i.position,i.cover FROM product_images i WHERE i.product_id=?
            AND (? OR i.variant_id IS NULL OR EXISTS(SELECT 1 FROM product_variants v WHERE v.id=i.variant_id AND v.active AND v.currency='VND'))
            ORDER BY i.cover DESC,i.position,i.id
            """,(r,n)->new Image(r.getLong(1),r.getObject(2,Long.class),"/api/catalog/images/"+r.getLong(1),r.getInt(3),r.getBoolean(4)),id,admin);
        return new Detail(cards.getFirst(),skus,options,images);
    }
    @PreAuthorize("hasRole('ADMIN')")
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
    @Transactional @PreAuthorize("hasRole('ADMIN')")
    public Product lockProduct(Long id) {
        Product p=products.findByIdForUpdate(id).orElseThrow(()->new ResourceNotFoundException("Product",id));
        products.lockVariants(List.of(id));return p;
    }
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
        Product product=lockProduct(productId);
        if(product.getVariants().stream().anyMatch(v->v.isActive() && "VND".equals(v.getCurrency()))) {throw new ConflictException("Deactivate SKUs before changing the option structure");}
        if(jdbc.queryForObject("SELECT count(*) FROM product_options WHERE product_id=?",Integer.class,productId)>=10){throw new ConflictException("At most 10 product options");}
        return jdbc.queryForObject("INSERT INTO product_options(product_id,code,name_vi,name_en) VALUES (?,?,?,?) RETURNING id",Long.class,productId,request.code(),request.nameVi(),request.nameEn());
    }
    @Transactional @PreAuthorize("hasRole('ADMIN')")
    public Long addValue(Long productId,Long optionId,ValueInput request) {
        lockProduct(productId);
        if(jdbc.queryForObject("SELECT count(*) FROM product_options WHERE id=? AND product_id=?",Integer.class,optionId,productId)!=1) {throw new ResourceNotFoundException("Option",optionId);}
        if(jdbc.queryForObject("SELECT count(*) FROM product_option_values WHERE option_id=?",Integer.class,optionId)>=50){throw new ConflictException("At most 50 values per option");}
        return jdbc.queryForObject("INSERT INTO product_option_values(option_id,code,label_vi,label_en) VALUES (?,?,?,?) RETURNING id",Long.class,optionId,request.code(),request.labelVi(),request.labelEn());
    }
    @Transactional @PreAuthorize("hasRole('ADMIN')")
    public Variant saveVariant(Long productId,Long variantId,VariantInput request) {
        Product p=lockProduct(productId);
        if(variantId==null && p.getVariants().size()>=100){throw new ConflictException("At most 100 SKUs per product");}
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
