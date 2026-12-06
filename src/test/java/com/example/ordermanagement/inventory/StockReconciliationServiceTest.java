package com.example.ordermanagement.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.example.ordermanagement.common.ResourceNotFoundException;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class StockReconciliationServiceTest {
    @Mock private StockReconciliationRepository repository;
    @InjectMocks private StockReconciliationService service;

    @ParameterizedTest
    @MethodSource("snapshots")
    void distinguishesMissingOpeningHistoryFromDetectedInconsistency(StockReconciliationRepository.Snapshot snapshot,
                                                                      StockReconciliationResponse.Status expected) {
        when(repository.find(1L)).thenReturn(Optional.of(snapshot));
        var result = service.reconcile(1L);
        assertThat(result.status()).isEqualTo(expected);
        assertThat(result.lastRecordedStock()).isEqualTo(snapshot.lastRecordedStock());
        assertThat(result.matchesCurrentStock()).isEqualTo(snapshot.lastRecordedStock() == null ? null : snapshot.lastRecordedStock() == 10);
    }

    @Test
    void missingProductUsesExisting404Exception() {
        when(repository.find(1L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.reconcile(1L)).isInstanceOf(ResourceNotFoundException.class);
    }

    static Stream<Arguments> snapshots() {
        return Stream.of(
                Arguments.of(new StockReconciliationRepository.Snapshot(1L, 10, 0, false, 0, 0, null), StockReconciliationResponse.Status.INCOMPLETE_HISTORY),
                Arguments.of(new StockReconciliationRepository.Snapshot(1L, 10, 1, false, 0, 0, 10), StockReconciliationResponse.Status.INCOMPLETE_HISTORY),
                Arguments.of(new StockReconciliationRepository.Snapshot(1L, 10, 1, true, 0, 0, 10), StockReconciliationResponse.Status.CONSISTENT),
                Arguments.of(new StockReconciliationRepository.Snapshot(1L, 10, 2, true, 1, 0, 10), StockReconciliationResponse.Status.INCONSISTENT),
                Arguments.of(new StockReconciliationRepository.Snapshot(1L, 10, 1, true, 0, 1, 10), StockReconciliationResponse.Status.INCONSISTENT),
                Arguments.of(new StockReconciliationRepository.Snapshot(1L, 10, 1, true, 0, 0, 11), StockReconciliationResponse.Status.INCONSISTENT),
                Arguments.of(new StockReconciliationRepository.Snapshot(1L, 10, 1, false, 0, 0, 11), StockReconciliationResponse.Status.INCONSISTENT));
    }
}
