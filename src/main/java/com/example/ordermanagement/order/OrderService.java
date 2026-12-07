package com.example.ordermanagement.order;

import com.example.ordermanagement.common.ResourceNotFoundException;
import com.example.ordermanagement.common.PageResponse;
import com.example.ordermanagement.inventory.StockMovement;
import com.example.ordermanagement.inventory.StockMovementRepository;
import com.example.ordermanagement.product.Product;
import com.example.ordermanagement.product.ProductRepository;
import com.example.ordermanagement.auth.UserRepository;
import com.example.ordermanagement.security.CurrentUser;
import com.example.ordermanagement.observability.CommittedBusinessLog;
import org.springframework.security.access.prepost.PreAuthorize;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
@PreAuthorize("hasAnyRole('CUSTOMER', 'ADMIN')")
public class OrderService {
    private final OrderRepository orderRepository;
    private final ProductRepository productRepository;
    private final StockMovementRepository stockMovementRepository;
    private final OrderStatusHistoryRepository statusHistoryRepository;
    private final CurrentUser currentUser;
    private final UserRepository users;
    private final OrderCancellation cancellation;

    public OrderService(OrderRepository orderRepository, ProductRepository productRepository,
                        StockMovementRepository stockMovementRepository, CurrentUser currentUser, UserRepository users,
                        OrderStatusHistoryRepository statusHistoryRepository, OrderCancellation cancellation) {
        this.orderRepository = orderRepository;
        this.productRepository = productRepository;
        this.stockMovementRepository = stockMovementRepository;
        this.statusHistoryRepository = statusHistoryRepository;
        this.currentUser = currentUser;
        this.users = users;
        this.cancellation = cancellation;
    }

    @Transactional
    public OrderResponse create(CreateOrderRequest request) {
        Map<Long, Integer> quantities = OrderRequestNormalizer.quantities(request);
        if(request.items().stream().anyMatch(i->i.variantId()!=null)) {return createVariants(request,quantities);}

        // Every inventory operation locks products in ascending id order to avoid
        // opposite lock acquisition when two orders contain the same products.
        Map<Long, Product> products = lockProducts(quantities);
        if(productRepository.hiddenCategories(products.keySet())>0){throw new com.example.ordermanagement.common.ConflictException("Category is unavailable");}
        if(products.values().stream().flatMap(p->p.getVariants().stream()).anyMatch(v->v.getId()!=null)){productRepository.lockVariants(products.keySet());}
        quantities.forEach((id, quantity) -> {
            Product product = products.get(id);
            product.ensureActive();
            if(!product.defaultVariant().isActive()){throw new com.example.ordermanagement.common.ConflictException("Variant is inactive and cannot be ordered");}
            product.ensureStockAvailable(quantity);
        });

        CustomerOrder order = CustomerOrder.create(users.getReferenceById(currentUser.id()));
        Map<Long, Integer> stockBefore = new TreeMap<>();
        quantities.forEach((id, quantity) -> {
            Product product = products.get(id);
            stockBefore.put(id, product.getStockQuantity());
            product.deductStock(quantity);
            order.addItem(product, quantity);
        });
        CustomerOrder saved = orderRepository.save(order);
        statusHistoryRepository.save(OrderStatusHistory.created(saved, saved.getUser()));
        quantities.forEach((id, quantity) -> stockMovementRepository.save(
                StockMovement.deduction(products.get(id), saved, quantity, stockBefore.get(id))));
        CommittedBusinessLog.orderCreated(saved.getId());
        return OrderResponse.from(saved);
    }

    private OrderResponse createVariants(CreateOrderRequest request, Map<Long,Integer> quantities) {
        if(request.items().stream().anyMatch(i->i.variantId()==null)) {throw new com.example.ordermanagement.common.BadRequestException("Do not mix productId and variantId");}
        Map<Long,Long> parents=new TreeMap<>();
        quantities.keySet().forEach(id->parents.put(id,productRepository.findProductIdByVariantId(id)
                .orElseThrow(()->new ResourceNotFoundException("Variant",id))));
        Map<Long,Product> locked=new TreeMap<>();
        new java.util.TreeSet<>(parents.values()).forEach(id->locked.put(id,productRepository.findByIdForUpdate(id)
                .orElseThrow(()->new ResourceNotFoundException("Product",id))));
        productRepository.lockVariants(locked.keySet());
        if(productRepository.hiddenCategories(locked.keySet())>0){throw new com.example.ordermanagement.common.ConflictException("Category is unavailable");}
        Map<Long,com.example.ordermanagement.product.ProductVariant> selected=new TreeMap<>();
        parents.forEach((id,parent)->selected.put(id,locked.get(parent).getVariants().stream().filter(v->id.equals(v.getId())).findFirst().orElseThrow()));
        selected.forEach((id,v)->{v.ensureSellable();v.ensureAvailable(quantities.get(id));});
        CustomerOrder order=CustomerOrder.create(users.getReferenceById(currentUser.id()));
        Map<Long,Integer> before=new TreeMap<>();
        selected.forEach((id,v)->{before.put(id,v.getStockQuantity());v.adjust(-quantities.get(id));order.addVariant(v,quantities.get(id));});
        CustomerOrder saved=orderRepository.save(order);
        statusHistoryRepository.save(OrderStatusHistory.created(saved,saved.getUser()));
        selected.forEach((id,v)->stockMovementRepository.save(StockMovement.forVariant(v,
            com.example.ordermanagement.inventory.StockMovementType.ORDER_DEDUCTION,-quantities.get(id),before.get(id),saved,null)));
        CommittedBusinessLog.orderCreated(saved.getId());
        return OrderResponse.from(saved);
    }

    public PageResponse<OrderSummaryResponse> findAll(OrderListQuery search) {
        Long ownerId = currentUser.isAdmin() ? null : currentUser.id();
        return PageResponse.from(orderRepository.findBy(OrderSpecifications.matching(search, ownerId),
                query -> query.as(OrderSummaryResponse.class).page(search.pageable())));
    }

    public OrderResponse getById(Long id) {
        return OrderResponse.from(findAccessibleOrder(id));
    }

    public PageResponse<OrderStatusHistoryResponse> statusHistory(Long id, OrderStatusHistoryQuery query) {
        findAccessibleOrder(id);
        return PageResponse.from(statusHistoryRepository.findByOrderId(id, query.pageable())
                .map(OrderStatusHistoryResponse::from));
    }

    private CustomerOrder findAccessibleOrder(Long id) {
        return (currentUser.isAdmin() ? orderRepository.findById(id)
                : orderRepository.findByIdAndUserId(id, currentUser.id()))
                .orElseThrow(() -> new ResourceNotFoundException("Order", id));
    }

    @Transactional
    @PreAuthorize("hasRole('ADMIN')")
    public OrderResponse confirm(Long id) {
        return confirm(id, null);
    }

    @Transactional
    @PreAuthorize("hasRole('ADMIN')")
    public OrderResponse confirm(Long id, String reason) {
        reason = new OrderStatusChangeRequest(reason).reason();
        CustomerOrder order = findForUpdate(id);
        OrderStatus previous = order.getStatus();
        order.confirm();
        recordTransition(order, previous, reason);
        return OrderResponse.from(order);
    }

    @Transactional
    @PreAuthorize("hasRole('ADMIN')")
    public OrderResponse ship(Long id) {
        return ship(id, null);
    }

    @Transactional
    @PreAuthorize("hasRole('ADMIN')")
    public OrderResponse ship(Long id, String reason) {
        reason = new OrderStatusChangeRequest(reason).reason();
        CustomerOrder order = findForUpdate(id);
        OrderStatus previous = order.getStatus();
        order.ship();
        recordTransition(order, previous, reason);
        return OrderResponse.from(order);
    }

    @Transactional
    @PreAuthorize("hasRole('ADMIN')")
    public OrderResponse deliver(Long id) {
        return deliver(id, null);
    }

    @Transactional
    @PreAuthorize("hasRole('ADMIN')")
    public OrderResponse deliver(Long id, String reason) {
        reason = new OrderStatusChangeRequest(reason).reason();
        CustomerOrder order = findForUpdate(id);
        OrderStatus previous = order.getStatus();
        order.deliver();
        recordTransition(order, previous, reason);
        return OrderResponse.from(order);
    }

    @Transactional
    @PreAuthorize("hasAnyRole('CUSTOMER','ADMIN')")
    public OrderResponse cancel(Long id) {
        return cancel(id, null);
    }

    @Transactional
    @PreAuthorize("hasAnyRole('CUSTOMER','ADMIN')")
    public OrderResponse cancel(Long id, String reason) {
        reason = new OrderStatusChangeRequest(reason).reason();
        CustomerOrder order = findForUpdate(id);
        if (!currentUser.isAdmin() && (order.getUser()==null || !order.getUser().getId().equals(currentUser.id()))) { throw new ResourceNotFoundException("Order",id); }
        OrderStatus previous = order.getStatus();
        cancellation.restoreStockAndCancel(order);
        recordTransition(order, previous, reason);
        return OrderResponse.from(order);
    }

    private void recordTransition(CustomerOrder order, OrderStatus previous, String reason) {
        statusHistoryRepository.save(OrderStatusHistory.transition(order, previous,
                users.getReferenceById(currentUser.id()), reason));
        CommittedBusinessLog.orderTransition(order.getId(), previous, order.getStatus(), OrderStatusActorType.USER);
    }

    private CustomerOrder findForUpdate(Long id) {
        // All transitions serialize on the order row before inspecting its status.
        return orderRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Order", id));
    }

    private Map<Long, Product> lockProducts(Map<Long, Integer> quantities) {
        Map<Long, Product> products = new TreeMap<>();
        for (Long id : quantities.keySet()) {
            products.put(id, productRepository.findByIdForUpdate(id)
                    .orElseThrow(() -> new ResourceNotFoundException("Product", id)));
        }
        return products;
    }
}
