package com.example.ordermanagement.inventory;

import com.example.ordermanagement.common.ResourceNotFoundException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@PreAuthorize("hasRole('ADMIN')")
public class StockReconciliationService {
    private final StockReconciliationRepository repository;

    public StockReconciliationService(StockReconciliationRepository repository) { this.repository = repository; }

    @Transactional(readOnly = true)
    public StockReconciliationResponse reconcile(Long productId) {
        var snapshot = repository.find(productId).orElseThrow(() -> new ResourceNotFoundException("Product", productId));
        Boolean matches = snapshot.lastRecordedStock() == null ? null : snapshot.lastRecordedStock() == snapshot.currentStock();
        var status = snapshot.chainBreaks() > 0 || snapshot.invalidBalances() > 0 || Boolean.FALSE.equals(matches)
                ? StockReconciliationResponse.Status.INCONSISTENT
                : snapshot.hasInitialStock() ? StockReconciliationResponse.Status.CONSISTENT
                : StockReconciliationResponse.Status.INCOMPLETE_HISTORY;
        return new StockReconciliationResponse(snapshot.productId(), snapshot.currentStock(), snapshot.movementCount(),
                snapshot.hasInitialStock(), snapshot.chainBreaks(), snapshot.invalidBalances(), snapshot.lastRecordedStock(), matches, status);
    }
}
