package com.example.ordermanagement.product;

import static com.example.ordermanagement.product.CatalogModels.*;
import com.example.ordermanagement.common.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController @Tag(name="Store catalog",description="Public storefront and ADMIN catalog; VND-confirmed active SKUs only on public reads")
public class CatalogController {
    private final CatalogService catalog;
    public CatalogController(CatalogService catalog){this.catalog=catalog;}
    @GetMapping("/api/categories")
    public List<Category> categories(@RequestParam(defaultValue="vi") String lang){return catalog.categories(lang,false);}
    @GetMapping("/api/catalog/products")
    @Operation(summary="Search storefront products",description="Database pagination and filters; lang=vi/en. Price bounds are inclusive: "
            +"at least one active VND-confirmed SKU must satisfy both bounds on the same SKU. Cards show the full eligible minimum/maximum price range, "
            +"and price sorting uses the minimum eligible price, not only matching SKU prices. inStock remains a product-level filter over eligible SKU stock.")
    public PageResponse<Card> search(@RequestParam(required=false) String keyword,@RequestParam(required=false) BigDecimal minPrice,
            @RequestParam(required=false) BigDecimal maxPrice,@RequestParam(required=false) Boolean inStock,
            @RequestParam(required=false) Long category,@RequestParam(defaultValue="vi") String lang,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,@RequestParam(required=false) String sort){
        return catalog.search(new ProductSearchQuery(keyword,minPrice,maxPrice,inStock,page,size,sort),category,lang,false);
    }
    @GetMapping("/api/admin/catalog/products") @PreAuthorize("hasRole('ADMIN')")
    public PageResponse<Card> adminSearch(@RequestParam(required=false) String keyword,@RequestParam(required=false) Long category,
            @RequestParam(defaultValue="vi") String lang,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,
            @RequestParam(required=false) Boolean active){
        return catalog.search(new ProductSearchQuery(keyword,null,null,null,page,size,"id,desc"),category,lang,true,active);
    }
    @GetMapping("/api/catalog/products/{id}") public Detail detail(@PathVariable Long id,@RequestParam(defaultValue="vi") String lang){return catalog.detail(id,lang,false);}
    @GetMapping("/api/admin/catalog/products/{id}") @PreAuthorize("hasRole('ADMIN')")
    public Detail adminDetail(@PathVariable Long id,@RequestParam(defaultValue="vi") String lang){return catalog.detail(id,lang,true);}
    @GetMapping("/api/admin/categories") @PreAuthorize("hasRole('ADMIN')")
    public List<Category> adminCategories(@RequestParam(defaultValue="vi") String lang){return catalog.categories(lang,true);}
    @PostMapping("/api/admin/categories") @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    public Category createCategory(@Valid @RequestBody CategoryInput body){return catalog.saveCategory(null,body);}
    @PutMapping("/api/admin/categories/{id}") public Category updateCategory(@PathVariable Long id,@Valid @RequestBody CategoryInput body){return catalog.saveCategory(id,body);}
    @PutMapping("/api/admin/catalog/products/{id}/translations/{lang}")
    public void translate(@PathVariable Long id,@PathVariable String lang,@Valid @RequestBody Translation body){catalog.translate(id,lang,body);}
    @PatchMapping("/api/admin/catalog/products/{id}/category")
    public void assign(@PathVariable Long id,@Valid @RequestBody Assignment body){catalog.assign(id,body);}
    @PostMapping("/api/admin/catalog/products/{id}/options") @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    public Long option(@PathVariable Long id,@Valid @RequestBody OptionInput body){return catalog.addOption(id,body);}
    @PostMapping("/api/admin/catalog/products/{id}/options/{optionId}/values") @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    public Long value(@PathVariable Long id,@PathVariable Long optionId,@Valid @RequestBody ValueInput body){return catalog.addValue(id,optionId,body);}
    @PostMapping("/api/admin/catalog/products/{id}/variants") @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    public Variant createVariant(@PathVariable Long id,@Valid @RequestBody VariantInput body){return catalog.saveVariant(id,null,body);}
    @PutMapping("/api/admin/catalog/products/{id}/variants/{variantId}")
    public Variant updateVariant(@PathVariable Long id,@PathVariable Long variantId,@Valid @RequestBody VariantInput body){return catalog.saveVariant(id,variantId,body);}
}
