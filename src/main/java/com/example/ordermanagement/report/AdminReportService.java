package com.example.ordermanagement.report;

import com.example.ordermanagement.common.BadRequestException;
import java.time.Clock;
import java.time.LocalDate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
@PreAuthorize("hasRole('ADMIN')")
public class AdminReportService {
    private final AdminReportRepository reports;
    private final Clock clock;

    public AdminReportService(AdminReportRepository reports, Clock clock) { this.reports = reports; this.clock = clock; }

    public SalesSummaryResponse summary(LocalDate from, LocalDate to) {
        return reports.summary(ReportWindow.resolve(from, to, clock));
    }

    public DailySalesResponse daily(LocalDate from, LocalDate to, int limit) {
        ReportWindow window = ReportWindow.resolve(from, to, clock);
        ReportWindow.limit(limit, 366);
        return new DailySalesResponse(ReportPeriod.from(window, ReportPeriod.DateBasis.ORDER_CREATED_AT), limit,
                reports.daily(window, limit));
    }

    public TopProductsResponse topProducts(LocalDate from, LocalDate to, int limit) {
        ReportWindow window = ReportWindow.resolve(from, to, clock);
        ReportWindow.limit(limit, 100);
        return new TopProductsResponse(ReportPeriod.from(window, ReportPeriod.DateBasis.ORDER_CREATED_AT), limit,
                reports.topProducts(window, limit));
    }

    public LowStockResponse lowStock(int threshold, boolean active, int limit) {
        if (threshold < 0) { throw new BadRequestException("threshold must be nonnegative"); }
        ReportWindow.limit(limit, 100);
        return new LowStockResponse(threshold, active, limit, reports.lowStock(threshold, active, limit));
    }

    public StockAdjustmentSummaryResponse adjustments(LocalDate from, LocalDate to) {
        ReportWindow window = ReportWindow.resolve(from, to, clock);
        return new StockAdjustmentSummaryResponse(ReportPeriod.from(window, ReportPeriod.DateBasis.STOCK_MOVEMENT_CREATED_AT),
                reports.adjustments(window));
    }
}
