package com.example.ordermanagement.order;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.List;
import java.time.Instant;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface OrderRepository extends JpaRepository<CustomerOrder, Long>, JpaSpecificationExecutor<CustomerOrder> {
    Optional<CustomerOrder> findByIdAndUserId(Long id, Long userId);
    // Lock only the order row. Fetching a collection with an outer join and FOR UPDATE
    // is not supported by PostgreSQL; items are loaded inside the service transaction.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from CustomerOrder o where o.id = :id")
    Optional<CustomerOrder> findByIdForUpdate(@Param("id") Long id);

    @Transactional(readOnly = true)
    @Query("""
            select new com.example.ordermanagement.order.OrderExpirationCandidate(o.id, o.createdAt)
            from CustomerOrder o where o.status = com.example.ordermanagement.order.OrderStatus.CREATED
            and o.createdAt <= :cutoff order by o.createdAt, o.id
            """)
    List<OrderExpirationCandidate> findExpirationCandidates(@Param("cutoff") Instant cutoff, Pageable batch);

    @Transactional(readOnly = true)
    @Query("""
            select new com.example.ordermanagement.order.OrderExpirationCandidate(o.id, o.createdAt)
            from CustomerOrder o where o.status = com.example.ordermanagement.order.OrderStatus.CREATED
            and o.createdAt <= :cutoff
            and (o.createdAt > :afterTime or (o.createdAt = :afterTime and o.id > :afterId))
            order by o.createdAt, o.id
            """)
    List<OrderExpirationCandidate> findExpirationCandidatesAfter(@Param("cutoff") Instant cutoff,
            @Param("afterTime") Instant afterTime, @Param("afterId") Long afterId, Pageable batch);
}
