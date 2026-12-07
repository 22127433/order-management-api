# Câu hỏi phỏng vấn bám sát Order Management API

> B?i c?nh l?ch s?: ph?n API b?n d??i ???c vi?t tr??c ??t m? r?ng website ng?y 07/12/2026. C?c m? t? ?ch?a c? profile/refresh token/frontend?, s? b?ng, s? test v? quy?n h?y ??n trong ph?n c? kh?ng ??i di?n phi?n b?n m?i. ??c [WEBSITE_INTERVIEW_PREP.md](WEBSITE_INTERVIEW_PREP.md), [README](README.md) v? [b?ng ch?ng m?i](WEBSITE_IMPLEMENTATION.md) tr??c khi d?ng ?? ph?ng v?n.

Tài liệu trả lời ngắn dựa trên implementation hiện tại. Xem [INTERVIEW_PREP.md](INTERVIEW_PREP.md) để học nền tảng, [README](README.md) để chạy demo và [kiểm chứng 06/12/2026](IMPROVEMENTS_2026-12-06.md) để xem bằng chứng mới và [review tháng 11](PORTFOLIO_REVIEW.md) để xem lịch sử. Không nhận đã vận hành production, có payment hoặc đạt một mức throughput/coverage chưa đo.

## Kiến trúc và thiết kế

**1. Project giải quyết vấn đề gì?**

Project quản lý catalog, đơn hàng và tồn kho. Điểm chính là giữ order, stock và lịch sử nhất quán khi có lỗi hoặc request đồng thời; bổ sung xác thực, quyền sở hữu đơn và retry tạo đơn an toàn. [OrderService](src/main/java/com/example/ordermanagement/order/OrderService.java), [ProductService](src/main/java/com/example/ordermanagement/product/ProductService.java).

**2. Vì sao chọn monolith?**

Các nghiệp vụ cùng dùng một PostgreSQL transaction nên một ứng dụng giúp kiểm soát tính đúng đắn và debug dễ hơn. Project chưa có nhu cầu triển khai độc lập từng dịch vụ. [Application](src/main/java/com/example/ordermanagement/OrderManagementApplication.java), [pom.xml](pom.xml).

**3. DTO khác Entity thế nào trong project?**

Entity ánh xạ dữ liệu và giữ invariant; DTO xác định contract HTTP. Ví dụ PUT dùng UpdateProductRequest chỉ sửa name/description/price, còn tồn kho có endpoint và lịch sử riêng; API không trả AppUser/password hash hoặc managed entity. [UpdateProductRequest](src/main/java/com/example/ordermanagement/product/UpdateProductRequest.java), [Product](src/main/java/com/example/ordermanagement/product/Product.java).

**4. Vì sao dùng Constructor Injection?**

Constructor thể hiện dependency bắt buộc và cho phép tạo service với repository mock khi unit test. Dependency được lưu bằng final fields; không dùng field injection hay Lombok. [OrderService](src/main/java/com/example/ordermanagement/order/OrderService.java), [OrderServiceTest](src/test/java/com/example/ordermanagement/order/OrderServiceTest.java).

## Transaction và concurrency

**5. Hai người cùng mua sản phẩm cuối cùng thì sao?**

Create khóa Product bằng PESSIMISTIC_WRITE rồi kiểm tra active/stock trong transaction. Request còn lại phải chờ; sau khi khóa được row nó thấy stock mới và bị 409 nếu hết hàng, hoặc có thể gặp lock timeout. [ProductRepository](src/main/java/com/example/ordermanagement/product/ProductRepository.java), [OrderManagementIT](src/test/java/com/example/ordermanagement/integration/OrderManagementIT.java).

**6. Nếu sản phẩm thứ hai thiếu hàng sau khi đã xử lý sản phẩm thứ nhất?**

Service khóa và kiểm tra tất cả sản phẩm trước khi deduct. Nếu lỗi ở bước ghi sau đó, cùng transaction rollback order/items/stock/movements/status history; key idempotency cũng rollback khi dùng coordinator. [OrderService.create](src/main/java/com/example/ordermanagement/order/OrderService.java), [OrderIdempotencyIT](src/test/java/com/example/ordermanagement/integration/OrderIdempotencyIT.java).

**7. Vì sao lấy khóa theo ID tăng dần?**

Hai đơn có cùng sản phẩm nhưng request sắp xếp ngược có thể chờ khóa lẫn nhau. TreeMap chuẩn hóa thứ tự product ID; thao tác với order hiện hữu khóa order trước rồi product ID tăng dần. Cách này giảm một nhóm deadlock, không chứng minh mọi interleaving đều an toàn. [OrderRequestNormalizer](src/main/java/com/example/ordermanagement/order/OrderRequestNormalizer.java), [OrderCancellation](src/main/java/com/example/ordermanagement/order/OrderCancellation.java).

**8. PUT metadata có ghi đè stock khi order chạy đồng thời không?**

PUT lấy cùng product write lock, đọc state mới nhất rồi chỉ gọi updateMetadata. Khóa vẫn cần vì Hibernate có thể UPDATE nhiều cột; DTO không nhận stock chưa đủ để tự bảo đảm concurrency. V13 kiểm tra expectedMetadataRevision sau khóa nếu client gửi token; stock không tăng revision. Không gửi token vẫn là unconditional edit. [ProductService.update](src/main/java/com/example/ordermanagement/product/ProductService.java), [ProductMetadataRevisionIT](src/test/java/com/example/ordermanagement/integration/ProductMetadataRevisionIT.java).

**9. Vì sao không dùng double cho giá?**

Giá và tổng dùng BigDecimal, DB dùng NUMERIC. Unit price được snapshot khi tạo OrderItem; subtotal là price nhân quantity và total là tổng subtotal, nên giá catalog thay đổi không sửa tiền của đơn cũ. [OrderItem](src/main/java/com/example/ordermanagement/order/OrderItem.java), [CustomerOrder](src/main/java/com/example/ordermanagement/order/CustomerOrder.java).

**10. Hủy hai lần có hoàn kho hai lần không?**

Cancel khóa order rồi kiểm tra lifecycle: chỉ CREATED được hủy. Lần đầu đổi CANCELLED và hoàn kho/journal cùng transaction; lần sau thấy CANCELLED và bị 409. Unique movement/status-history constraints còn bảo vệ dữ liệu khỏi ghi trùng. [OrderCancellation](src/main/java/com/example/ordermanagement/order/OrderCancellation.java), [V4](src/main/resources/db/migration/V4__create_stock_movements.sql), [V9](src/main/resources/db/migration/V9__order_status_history.sql).

**11. Lifecycle hiện tại là gì?**

CREATED → CONFIRMED → SHIPPED → DELIVERED; nhánh hủy chỉ CREATED → CANCELLED. Confirm/ship/deliver không deduct thêm stock. CUSTOMER không có API đổi trạng thái; ADMIN thực hiện các action HTTP. [OrderStatus](src/main/java/com/example/ordermanagement/order/OrderStatus.java), [SecurityConfig](src/main/java/com/example/ordermanagement/security/SecurityConfig.java).

**12. Expiration cạnh tranh với confirm thế nào?**

Scheduler tìm candidate theo cutoff rồi worker mở transaction riêng và khóa order, kiểm tra lại CREATED và createdAt. Confirm hoặc expire lấy khóa trước sẽ quyết định; bên sau kiểm tra state mới, nên không vừa confirm vừa hoàn kho. Đây là soft deadline, không phải payment timeout. [OrderExpirationWorker](src/main/java/com/example/ordermanagement/order/OrderExpirationWorker.java), [OrderExpirationIT](src/test/java/com/example/ordermanagement/integration/OrderExpirationIT.java).

**13. Self-invocation có làm mất transaction không?**

Spring proxy không intercept lời gọi nội bộ. Các overload lifecycle vẫn có transaction từ method public ngoài đã được proxy; expiration cần REQUIRES_NEW thật nên sweep gọi một bean worker riêng. Không dựa vào lời gọi this.method để mở transaction mới. [OrderService](src/main/java/com/example/ordermanagement/order/OrderService.java), [OrderExpirationService](src/main/java/com/example/ordermanagement/order/OrderExpirationService.java).

**14. Manual adjustment kiểm tra overflow thế nào?**

Delta là int khác 0 nhưng phép cộng được nâng lên long trước khi kiểm tra [0, Integer.MAX_VALUE]. Product và StockMovement cùng transaction dưới product lock; lỗi ghi history thì cả hai rollback. [Product.adjustStock](src/main/java/com/example/ordermanagement/product/Product.java), [InventoryManagementIT](src/test/java/com/example/ordermanagement/integration/InventoryManagementIT.java).

## Idempotency và bảo mật

**15. Vì sao retry cùng key không tạo đơn mới?**

Coordinator claim unique (user_id, key) trong PostgreSQL, lưu canonical payload và response snapshot cùng transaction tạo đơn. Cùng key/payload đã commit trả snapshot với 200; payload khác trả 409, create mới trả 201. Không gửi key thì giữ semantics tạo mới mỗi lần. [IdempotentOrderService](src/main/java/com/example/ordermanagement/order/IdempotentOrderService.java).

**16. Hai request đồng thời cùng key được xử lý ra sao?**

INSERT ON CONFLICT cho request sau chờ unique-check của transaction trước. Sau khi chờ, một SELECT riêng trong READ COMMITTED đọc receipt vừa commit; nếu transaction đầu rollback, request chờ có thể claim key và tạo đơn. Không catch unique violation rồi query trong transaction đã lỗi. [OrderIdempotencyRepository](src/main/java/com/example/ordermanagement/order/OrderIdempotencyRepository.java), [OrderIdempotencyIT](src/test/java/com/example/ordermanagement/integration/OrderIdempotencyIT.java).

**17. Key thất bại/đang xử lý có bị giữ vĩnh viễn không?**

Lỗi rollback luôn claim; deferred constraint trigger cấm commit receipt chưa hoàn tất. Request đang chờ có thể timeout sau lock_timeout và retry lại; một transaction sống nhưng bị treo vẫn cần timeout/operator xử lý. Receipt thành công hiện chưa có cleanup và không có cam kết exactly-once cho mọi hệ thống. [V5](src/main/resources/db/migration/V5__order_creation_idempotency.sql), [V6](src/main/resources/db/migration/V6__users_order_ownership_and_scoped_idempotency.sql).

**18. CUSTOMER có thể gửi userId của người khác không?**

Owner của đơn mới lấy từ principal; DTO không nhận userId. Get/list/history giới hạn theo user hiện tại trong service/repository; ADMIN được xem legacy order có owner NULL. Đơn của người khác trả 404 cho CUSTOMER. [CurrentUser](src/main/java/com/example/ordermanagement/security/CurrentUser.java), [OrderSpecifications](src/main/java/com/example/ordermanagement/order/OrderSpecifications.java), [AuthenticationAuthorizationIT](src/test/java/com/example/ordermanagement/integration/AuthenticationAuthorizationIT.java).

**19. JWT và password được bảo vệ thế nào?**

BCrypt cost 12; kiểm tra password tối đa 72 UTF-8 bytes. Nimbus xác minh HS256, issuer/audience/timestamps/subject/role; signing key lấy từ môi trường. Mỗi authenticated HTTP request kiểm tra lại user/role trong DB, đổi lại API phụ thuộc DB availability. Không có refresh token hay revoke từng token. [JwtConfig](src/main/java/com/example/ordermanagement/security/JwtConfig.java), [AuthService](src/main/java/com/example/ordermanagement/auth/AuthService.java).

**20. Khi nào trả 401, 403 và 409?**

401 khi thiếu/không hợp lệ authentication; 403 khi đã xác thực nhưng role không đủ; 409 cho tồn kho/lifecycle/idempotency hoặc locking conflict. Lỗi bất ngờ trả 500 chung và log an toàn, không gửi stack trace cho client. [SecurityErrorHandler](src/main/java/com/example/ordermanagement/security/SecurityErrorHandler.java), [GlobalExceptionHandler](src/main/java/com/example/ordermanagement/common/GlobalExceptionHandler.java).

## Database, testing và vận hành

**21. Vì sao listing không gặp N+1 OrderItem?**

Order listing dùng Specification và projection OrderSummaryResponse, filter/limit/offset/order tại DB; không fetch collection rồi phân trang trong Java. Detail DTO chỉ cần product ID và snapshot fields. Page size tối đa 100 vẫn không làm large OFFSET rẻ. [OrderService.findAll](src/main/java/com/example/ordermanagement/order/OrderService.java), [OrderListingIT](src/test/java/com/example/ordermanagement/integration/OrderListingIT.java).

**22. Reporting có phải doanh thu thực tế không?**

Không. SQL aggregate các đơn hiện DELIVERED theo khoảng ngày tạo đơn UTC, dùng tiền snapshot; CANCELLED không góp vào delivered value. Project chưa có payment, delivery timestamp reporting hoặc accounting. EXPLAIN trên fixture chỉ kiểm tra plan cho dữ liệu test. [AdminReportRepository](src/main/java/com/example/ordermanagement/report/AdminReportRepository.java), [AdminReportingIT](src/test/java/com/example/ordermanagement/integration/AdminReportingIT.java).

**23. Test nào chứng minh rollback và concurrency thật?**

Mockito unit test chỉ kiểm tra nhánh nghiệp vụ/tương tác. PostgreSQL integration tests gọi qua Spring proxy, gây lỗi SQL/outer rollback và dùng latch cùng pg_stat_activity để xác nhận request thực sự chờ khóa trước khi thả transaction. Chúng chứng minh các scenario cụ thể, không phải mọi interleaving hay coverage phần trăm. [OrderManagementIT](src/test/java/com/example/ordermanagement/integration/OrderManagementIT.java), [OrderIdempotencyIT](src/test/java/com/example/ordermanagement/integration/OrderIdempotencyIT.java), [InventoryManagementIT](src/test/java/com/example/ordermanagement/integration/InventoryManagementIT.java).

**24. Logs, health và readiness giúp debug gì?**

UUID correlation gắn request với business/error logs và được cleanup trong finally. Success log chờ outer commit; DB history vẫn là audit bền vững. Liveness độc lập DB, readiness kiểm tra DB, metrics chỉ ADMIN và không expose env/heapdump. Metrics ở RAM reset khi restart. [RequestCorrelationFilter](src/main/java/com/example/ordermanagement/observability/RequestCorrelationFilter.java), [CommittedBusinessLog](src/main/java/com/example/ordermanagement/observability/CommittedBusinessLog.java), [ObservabilityIT](src/test/java/com/example/ordermanagement/integration/ObservabilityIT.java).

**25. Deploy và rollback cần lưu ý gì?**

Image multi-stage chạy non-root; prod tắt Swagger, DB dùng volume và không publish port. Flyway validate/migrate, JPA chỉ validate và Flyway clean bị chặn. Rollback image chỉ được nếu schema tương thích; database recovery cần backup đã restore thử và chấp nhận mất thay đổi sau snapshot. Production flow là cấu hình/hướng dẫn đã kiểm thử cục bộ ở mức được ghi trong review, chưa phải kinh nghiệm vận hành public. [Dockerfile](Dockerfile), [ProductionConfigurationIT](src/test/java/com/example/ordermanagement/integration/ProductionConfigurationIT.java), [deployment runbook](DEPLOYMENT.md).

## Giới thiệu trong 60 giây

Các câu hỏi bổ sung về inventory retry, revision riêng, đối soát legacy và ý nghĩa coverage nằm trong [báo cáo nâng cấp](IMPROVEMENTS_2026-12-06.md#câu-hỏi-ôn-tập-bổ-sung). Restock/adjustment có key tùy chọn qua [IdempotentInventoryService](src/main/java/com/example/ordermanagement/inventory/IdempotentInventoryService.java); first/replay đều 200, khác create Order 201/200.

“Em xây Order Management API để luyện backend qua bài toán đơn hàng và tồn kho. Em dùng transaction và PostgreSQL row lock để kiểm tra/trừ kho nhất quán khi có nhiều request, lấy khóa theo ID tăng dần để giảm deadlock. Em thêm idempotency key lưu trong DB để retry tạo đơn không tạo thêm order hay trừ kho hai lần. Spring Security JWT phân CUSTOMER/ADMIN, còn quyền xem order kiểm tra owner từ principal. Em tách unit test khỏi PostgreSQL integration test để kiểm tra rollback, khóa và ownership thật. Project có lifecycle, expiration và lịch sử; em cũng ghi rõ các giới hạn như chưa có payment, chưa cleanup receipt và chưa vận hành production thực tế.”
