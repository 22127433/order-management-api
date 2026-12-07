package com.example.ordermanagement.inventory;

import com.example.ordermanagement.common.*;
import com.example.ordermanagement.product.*;
import com.example.ordermanagement.security.CurrentUser;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service @PreAuthorize("hasRole('ADMIN')")
public class VariantInventoryService {
    private final CatalogService catalog;
    private final JdbcTemplate jdbc;
    private final StockMovementRepository movements;
    private final InventoryIdempotencyRepository receipts;
    private final ObjectMapper mapper;
    private final CurrentUser user;
    private final EntityManager em;
    public VariantInventoryService(CatalogService catalog,JdbcTemplate jdbc,StockMovementRepository movements,
            InventoryIdempotencyRepository receipts,ObjectMapper mapper,CurrentUser user,EntityManager em){
        this.catalog=catalog;this.jdbc=jdbc;this.movements=movements;this.receipts=receipts;this.mapper=mapper;this.user=user;this.em=em;
    }
    public record Result(CatalogModels.Variant variant,boolean replayed) { }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Result change(Long id,int delta,String reason,String key,boolean restock) {
        if(delta==0 || (restock&&delta<0) || reason==null || reason.isBlank() || reason.strip().length()>500){throw new BadRequestException("Nonzero signed quantity and a reason of 1-500 characters are required");}
        reason=reason.strip();String payload;
        try{payload=mapper.writeValueAsString(List.of("sku-v1",id,delta,reason,restock));}catch(Exception e){throw new IllegalStateException("Cannot encode inventory request");}
        if(key!=null){
            if(!key.matches("[A-Za-z0-9._:-]{1,128}")){throw new BadRequestException("Invalid Idempotency-Key");}
            if(!receipts.claim(user.id(),key,payload)){
                var saved=receipts.findCompleted(user.id(),key);
                if(!payload.equals(saved.canonicalPayload())){throw new ConflictException("Idempotency-Key has a different payload");}
                try{return new Result(mapper.readValue(saved.responseBody(),CatalogModels.Variant.class),true);}catch(Exception e){throw new IllegalStateException("Cannot decode inventory receipt");}
            }
        }
        Long parent=jdbc.queryForList("SELECT product_id FROM product_variants WHERE id=?",Long.class,id).stream().findFirst().orElseThrow(()->new ResourceNotFoundException("Variant",id));
        Product p=catalog.lockProduct(parent);
        ProductVariant v=p.getVariants().stream().filter(a->id.equals(a.getId())).findFirst().orElseThrow();
        int before=v.getStockQuantity();v.adjust(delta);
        movements.save(StockMovement.forVariant(v,restock?StockMovementType.MANUAL_RESTOCK:StockMovementType.MANUAL_ADJUSTMENT,delta,before,null,reason));em.flush();
        var response=catalog.variant(id);
        if(key!=null){try{receipts.complete(user.id(),key,parent,mapper.writeValueAsString(response));}catch(Exception e){throw new IllegalStateException("Cannot encode inventory receipt");}}
        com.example.ordermanagement.observability.CommittedBusinessLog.stockChanged(parent,restock?StockMovementType.MANUAL_RESTOCK:StockMovementType.MANUAL_ADJUSTMENT,delta,before,v.getStockQuantity());
        return new Result(response,false);
    }
    @Transactional(readOnly=true)
    public PageResponse<StockMovementResponse> history(Long id,int page,int size){
        new ProductSearchQuery(null,null,null,null,page,size,null);catalog.variant(id);
        var rows=jdbc.query("SELECT id,movement_type,quantity_delta,stock_before,stock_after,reference_order_id,reason,created_at,product_id FROM stock_movements WHERE variant_id=? ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?",
                (r,n)->new StockMovementResponse(r.getLong(1),r.getLong(9),StockMovementType.valueOf(r.getString(2)),r.getInt(3),r.getInt(4),r.getInt(5),r.getObject(6,Long.class),r.getString(7),r.getTimestamp(8).toInstant()),id,size,page*size);
        long total=jdbc.queryForObject("SELECT count(*) FROM stock_movements WHERE variant_id=?",Long.class,id);
        return new PageResponse<>(rows,page,size,total,(int)Math.min(Integer.MAX_VALUE,(total+size-1)/size),((long)page+1)*size>=total);
    }
    @Transactional(readOnly=true)
    public StockReconciliationResponse reconcile(Long id){
        // Product and journal are read by one statement at one MVCC snapshot.
        String sql=StockReconciliationRepository.SQL.replace("WHERE product_id=?","WHERE variant_id=?").replace("WHERE p.product_id=?","WHERE p.id=?");
        return jdbc.query(sql,(r,n)->{
            int stock=r.getInt("stock_quantity");Integer last=r.getObject("latest_stock",Integer.class);
            long gaps=r.getLong("chain_breaks"),invalid=r.getLong("invalid_balances");boolean initial=r.getBoolean("has_initial");
            boolean mismatch=last!=null&&last!=stock;
            var status=gaps>0||invalid>0||mismatch?StockReconciliationResponse.Status.INCONSISTENT:initial?StockReconciliationResponse.Status.CONSISTENT:StockReconciliationResponse.Status.INCOMPLETE_HISTORY;
            return new StockReconciliationResponse(id,stock,r.getLong("movement_count"),initial,gaps,invalid,last,last==null?null:last==stock,status);
        },id,id).stream().findFirst().orElseThrow(()->new ResourceNotFoundException("Variant",id));
    }
}
