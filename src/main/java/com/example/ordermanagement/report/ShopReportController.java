package com.example.ordermanagement.report;

import com.example.ordermanagement.common.BadRequestException;
import com.example.ordermanagement.product.CatalogModels.Variant;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import io.swagger.v3.oas.annotations.tags.Tag;

@RestController @RequestMapping("/api/admin/shop-reports") @PreAuthorize("hasRole('ADMIN')")
@Tag(name="Store reports",description="VND only, order-created UTC date cohorts; recorded COD collection is separate from delivered order value")
public class ShopReportController {
    public record Summary(
            @com.fasterxml.jackson.annotation.JsonFormat(shape=com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING) BigDecimal deliveredOrderValue,long deliveredOrders,
            @com.fasterxml.jackson.annotation.JsonFormat(shape=com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING) BigDecimal collectedCodAmount,
            @com.fasterxml.jackson.annotation.JsonFormat(shape=com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING) BigDecimal uncollectedCodAmount) { }
    private final JdbcTemplate jdbc;private final Clock clock;
    public ShopReportController(JdbcTemplate jdbc,Clock clock){this.jdbc=jdbc;this.clock=clock;}
    @GetMapping("/summary") public Summary summary(@RequestParam(required=false) LocalDate from,@RequestParam(required=false) LocalDate to){
        LocalDate end=to==null?LocalDate.now(clock):to;LocalDate start=from==null?end.minusDays(29):from;
        if(start.isAfter(end)||java.time.temporal.ChronoUnit.DAYS.between(start,end)>365){throw new BadRequestException("Date range must be ordered and at most 366 days");}
        return jdbc.queryForObject("""
            SELECT coalesce(sum(o.total_amount) FILTER(WHERE o.status='DELIVERED'),0),
                count(*) FILTER(WHERE o.status='DELIVERED'),
                coalesce(sum(c.amount) FILTER(WHERE c.status='COLLECTED'),0),
                coalesce(sum(c.amount) FILTER(WHERE c.status='UNCOLLECTED'),0)
            FROM customer_orders o LEFT JOIN cod_payments c ON c.order_id=o.id
            WHERE o.currency='VND' AND o.created_at>=? AND o.created_at<?
            """,(r,n)->new Summary(r.getBigDecimal(1),r.getLong(2),r.getBigDecimal(3),r.getBigDecimal(4)),start.atStartOfDay().atOffset(ZoneOffset.UTC),end.plusDays(1).atStartOfDay().atOffset(ZoneOffset.UTC));
    }
    @GetMapping("/low-stock") public List<Variant> low(@RequestParam(defaultValue="10") int threshold,@RequestParam(defaultValue="20") int limit){
        if(threshold<0 || limit<1 || limit>100){throw new BadRequestException("Invalid threshold or limit");}
        return jdbc.query("SELECT v.id,v.product_id,v.sku,v.price,v.stock_quantity,v.active,v.currency FROM product_variants v JOIN products p ON p.id=v.product_id WHERE v.active AND p.active AND v.currency='VND' AND v.stock_quantity<=? ORDER BY v.stock_quantity,v.id LIMIT ?",
            (r,n)->new Variant(r.getLong(1),r.getLong(2),r.getString(3),r.getBigDecimal(4),r.getInt(5),r.getBoolean(6),r.getString(7),List.of()),threshold,limit);
    }
}
