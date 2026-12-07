package com.example.ordermanagement.product;

import com.example.ordermanagement.common.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import javax.imageio.ImageIO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.*;
import org.springframework.web.multipart.MultipartFile;

@Service
public class ProductImageService {
    private final JdbcTemplate jdbc;
    private final CatalogService catalog;
    private final Path root;
    private final Clock clock;
    public ProductImageService(JdbcTemplate jdbc,CatalogService catalog,Clock clock,
            @Value("${app.images.directory:uploads}") String directory) {
        this.jdbc=jdbc;this.catalog=catalog;this.clock=clock;this.root=Path.of(directory).toAbsolutePath().normalize();
    }
    public static BufferedImage validate(byte[] bytes) {
        if(bytes.length==0 || bytes.length>5*1024*1024) {throw new BadRequestException("Image must be between 1 byte and 5 MB");}
        try(var input=ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers=ImageIO.getImageReaders(input);
            if(!readers.hasNext()) {throw new BadRequestException("Only JPEG, PNG and WebP images are supported");}
            var reader=readers.next();
            try {
                if(!Set.of("jpeg","png","webp").contains(reader.getFormatName().toLowerCase(Locale.ROOT))) {throw new BadRequestException("Unsupported image format");}
                reader.setInput(input,true,true);
                int width=reader.getWidth(0),height=reader.getHeight(0);
                if(width<1 || height<1 || width>4096 || height>4096 || (long)width*height>16_000_000) {throw new BadRequestException("Image dimensions exceed the supported limit");}
                return reader.read(0);
            } finally {reader.dispose();}
        } catch(IOException | IllegalArgumentException e) {throw new BadRequestException("Invalid image content");}
    }
    @Transactional @PreAuthorize("hasRole('ADMIN')")
    public CatalogModels.Image upload(Long productId,Long variantId,MultipartFile file) {
        catalog.lockProduct(productId);
        if(variantId!=null && jdbc.queryForObject("SELECT count(*) FROM product_variants WHERE id=? AND product_id=?",Integer.class,variantId,productId)!=1) {throw new ResourceNotFoundException("Variant",variantId);}
        int count=jdbc.queryForObject("SELECT count(*) FROM product_images WHERE product_id=?",Integer.class,productId);
        if(count>=10) {throw new ConflictException("At most 10 images per product");}
        if(file.getSize()>5*1024*1024) {throw new BadRequestException("Image exceeds 5 MB");}
        try {
            BufferedImage decoded=validate(file.getBytes());
            Files.createDirectories(root);
            String key=UUID.randomUUID()+".png";Path target=root.resolve(key);
            // Re-encode pixels only: client filenames, metadata and appended payloads are not retained.
            try(var output=Files.newOutputStream(target,StandardOpenOption.CREATE_NEW)) {
                if(!ImageIO.write(decoded,"png",output)) {throw new IOException("PNG encoder unavailable");}
            } catch(IOException e) {deleteFile(target);throw e;}
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
                @Override public void afterCompletion(int status){if(status!=STATUS_COMMITTED) {deleteFile(target);}}
            });
            Long id=jdbc.queryForObject("INSERT INTO product_images(product_id,variant_id,storage_key,content_type,position,cover) VALUES (?,?,?,'image/png',?,?) RETURNING id",Long.class,productId,variantId,key,count,count==0);
            return new CatalogModels.Image(id,variantId,"/api/catalog/images/"+id,count,count==0);
        } catch(IOException e) {throw new IllegalStateException("Image storage operation failed");}
    }
    @Transactional @PreAuthorize("hasRole('ADMIN')")
    public void update(Long productId,Long id,CatalogModels.ImageUpdate request) {
        catalog.lockProduct(productId);
        if(request.cover()) {jdbc.update("UPDATE product_images SET cover=false WHERE product_id=?",productId);}
        if(jdbc.update("UPDATE product_images SET position=?,cover=? WHERE id=? AND product_id=?",request.position(),request.cover(),id,productId)!=1) {throw new ResourceNotFoundException("Image",id);}
    }
    @Transactional @PreAuthorize("hasRole('ADMIN')")
    public void delete(Long productId,Long id) {
        catalog.lockProduct(productId);
        var keys=jdbc.queryForList("DELETE FROM product_images WHERE id=? AND product_id=? RETURNING storage_key",String.class,id,productId);
        if(keys.isEmpty()) {throw new ResourceNotFoundException("Image",id);}
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
            @Override public void afterCommit(){deleteFile(root.resolve(keys.getFirst()));}
        });
    }
    @Transactional(readOnly=true)
    public Path file(Long id) {
        var auth=SecurityContextHolder.getContext().getAuthentication();
        boolean admin=auth!=null && auth.getAuthorities().stream().anyMatch(a->a.getAuthority().equals("ROLE_ADMIN"));
        var keys=jdbc.queryForList("""
            SELECT i.storage_key FROM product_images i JOIN products p ON p.id=i.product_id
            LEFT JOIN categories c ON c.id=p.category_id
            WHERE i.id=? AND (? OR (p.active AND (c.id IS NULL OR c.active) AND EXISTS
                (SELECT 1 FROM product_variants v WHERE v.product_id=p.id AND v.active AND v.currency='VND'
                    AND (i.variant_id IS NULL OR v.id=i.variant_id))))
            """,String.class,id,admin);
        if(keys.isEmpty()) {throw new ResourceNotFoundException("Image",id);}
        Path path=root.resolve(keys.getFirst()).normalize();
        if(!path.startsWith(root) || !Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)) {throw new ResourceNotFoundException("Image",id);}
        return path;
    }
    @Scheduled(fixedDelayString="${app.images.cleanup-interval:PT6H}",initialDelayString="PT1H")
    public void cleanOrphans() {
        if(!Files.isDirectory(root)) return;
        try(var files=Files.list(root)) {
            files.filter(p->p.getFileName().toString().matches("[0-9a-f-]{36}\\.png")).forEach(p->{
                try {
                    if(Files.getLastModifiedTime(p).toInstant().isBefore(clock.instant().minus(Duration.ofDays(1)))
                            && jdbc.queryForObject("SELECT count(*) FROM product_images WHERE storage_key=?",Integer.class,p.getFileName().toString())==0) {deleteFile(p);}
                } catch(IOException e) {org.slf4j.LoggerFactory.getLogger(getClass()).warn("event=image_cleanup_failed");}
            });
        } catch(IOException e) {org.slf4j.LoggerFactory.getLogger(getClass()).warn("event=image_cleanup_failed");}
    }
    private void deleteFile(Path path){try{Files.deleteIfExists(path);}catch(IOException e){org.slf4j.LoggerFactory.getLogger(getClass()).warn("event=image_cleanup_failed");}}
}
