package com.example.ordermanagement.product;

import jakarta.validation.Valid;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import io.swagger.v3.oas.annotations.tags.Tag;

@RestController @Tag(name="Product images",description="ADMIN upload of verified images, at most 5 MB and 10 images per product")
public class ProductImageController {
    private final ProductImageService images;
    public ProductImageController(ProductImageService images){this.images=images;}
    @PostMapping(value="/api/admin/catalog/products/{id}/images",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public CatalogModels.Image upload(@PathVariable Long id,@RequestParam(required=false) Long variantId,@RequestParam MultipartFile file){return images.upload(id,variantId,file);}
    @PatchMapping("/api/admin/catalog/products/{id}/images/{imageId}")
    public void update(@PathVariable Long id,@PathVariable Long imageId,@Valid @RequestBody CatalogModels.ImageUpdate request){images.update(id,imageId,request);}
    @DeleteMapping("/api/admin/catalog/products/{id}/images/{imageId}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id,@PathVariable Long imageId){images.delete(id,imageId);}
    @GetMapping("/api/catalog/images/{id}")
    public ResponseEntity<FileSystemResource> image(@PathVariable Long id){return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).cacheControl(CacheControl.noStore()).header("X-Content-Type-Options","nosniff").body(new FileSystemResource(images.file(id)));}
}
