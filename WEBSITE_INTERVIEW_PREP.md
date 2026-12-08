# Ôn phỏng vấn: TechNest và phần mở rộng website

Tài liệu bám sát source hiện tại. Bằng chứng chạy ở [WEBSITE_IMPLEMENTATION.md](WEBSITE_IMPLEMENTATION.md). Tài liệu API cũ giải thích nền tảng nhưng không thay thế schema và contract mới.

## 1. Vì sao thêm website nhưng giữ monolith?

React cung cấp giao diện CUSTOMER và ADMIN; Spring Boot quản lý nghiệp vụ trong một PostgreSQL database. Checkout cần ghi stock, đơn, cart và COD cùng transaction nên monolith phù hợp. Nginx phục vụ static files và proxy API cùng origin. [Compose](compose.website.yaml), [routes](frontend/src/App.tsx), [CheckoutService](src/main/java/com/example/ordermanagement/order/CheckoutService.java).

## 2. Product khác SKU thế nào?

Product là mẫu hàng và metadata. SKU là tổ hợp như màu trắng/switch Brown, sở hữu giá, tồn kho và availability. Unique constraints bảo vệ mã SKU và tổ hợp thuộc tính. Product không giữ thêm bản sao giá/stock. [ProductVariant](src/main/java/com/example/ordermanagement/product/ProductVariant.java), [V14](src/main/resources/db/migration/V14__catalog_variants.sql).

## 3. Dữ liệu cũ được giữ thế nào?

V14 tạo SKU mặc định cho mỗi Product cũ, chuyển giá/tồn kho và nối order items/movements sang SKU. Không suy đoán tiền tệ của đơn cũ; ADMIN phải xác nhận giá VND trước khi bán qua storefront. Không thể rollback schema chỉ bằng chạy image cũ. [V14](src/main/resources/db/migration/V14__catalog_variants.sql), [migration tests](src/test/java/com/example/ordermanagement/integration/MigrationCompatibilityIT.java).

## 4. Hai người mua SKU cuối cùng thì sao?

Trong transaction, service khóa Product rồi SKU, kiểm tra active/stock sau khi lấy khóa. Request sau chờ, đọc stock mới và nhận 409 nếu hết hàng. Các SKU cùng Product cùng chịu khóa cha: đơn giản nhưng giảm mức song song. PostgreSQL test quan sát chờ lock thật; Mockito không chứng minh được. [OrderService](src/main/java/com/example/ordermanagement/order/OrderService.java), [StoreCheckoutIT](src/test/java/com/example/ordermanagement/integration/StoreCheckoutIT.java).

## 5. Vì sao cần thứ tự khóa?

Với đơn đã tồn tại: Order trước, Product ID tăng dần, rồi SKU ID tăng dần. Checkout claim receipt trước Cart, sau đó Product/SKU. Thứ tự nhất quán hạn chế vòng chờ; không có nghĩa loại bỏ mọi deadlock. [OrderCancellation](src/main/java/com/example/ordermanagement/order/OrderCancellation.java), [CheckoutService](src/main/java/com/example/ordermanagement/order/CheckoutService.java).

## 6. Checkout atomic bao gồm gì?

Claim receipt, kiểm tra cart revision và địa chỉ thuộc principal, tạo đơn qua OrderService, snapshot địa chỉ/phí, ghi COD, xóa cart items và hoàn tất receipt cùng transaction. Lỗi ghi dữ liệu rollback toàn bộ. JDBC và JPA dùng cùng datasource/transaction manager. [CheckoutService](src/main/java/com/example/ordermanagement/order/CheckoutService.java), [rollback tests](src/test/java/com/example/ordermanagement/integration/StoreCheckoutIT.java).

## 7. Retry sau khi cart đã xóa có tạo đơn lần hai không?

Receipt được đọc/claim trước khi kiểm tra giỏ. Cùng key, người dùng và canonical payload trả snapshot cũ với 200; lần đầu là 201. Payload khác trả 409. Lần đầu thất bại thì claim rollback nên có thể retry. Receipt hiện giữ vô thời hạn; không tuyên bố exactly-once trong mọi sự cố. [OrderIdempotencyRepository](src/main/java/com/example/ordermanagement/order/OrderIdempotencyRepository.java), [CheckoutService](src/main/java/com/example/ordermanagement/order/CheckoutService.java).

## 8. Giỏ hàng có giữ giá và tồn kho không?

Không. Cart lưu SKU, số lượng và revision. Backend kiểm tra lại khi checkout. Mọi mutation khóa cùng row Cart; revision cũ bị từ chối với 409. Giá browser gửi hoặc đang hiển thị không phải nguồn tính tiền. [CustomerService](src/main/java/com/example/ordermanagement/customer/CustomerService.java), [CheckoutPage](frontend/src/pages/customer/CheckoutPage.tsx).

## 9. Vì sao snapshot địa chỉ và giá?

Sửa địa chỉ tài khoản hoặc giá SKU không được đổi đơn cũ. OrderItem lưu unitPrice/subtotal, bảng shipping lưu người nhận độc lập. Tên sản phẩm/SKU đang hiển thị vẫn là metadata hiện tại, chưa có snapshot tên lịch sử. [OrderItem](src/main/java/com/example/ordermanagement/order/OrderItem.java), [V16](src/main/resources/db/migration/V16__customer_checkout_cod.sql), [CheckoutService](src/main/java/com/example/ordermanagement/order/CheckoutService.java).

## 10. Vì sao BigDecimal chưa đủ nếu frontend dùng number?

BigDecimal chính xác trong Java nhưng JSON number lớn có thể mất chính xác khi JavaScript parse. Các tổng tiền mới và fulfillment lines dùng decimal strings; frontend dùng BigInt cho cộng/nhân VND nguyên. OrderResponse cũ vẫn giữ numeric contract. [Fulfillment DTO](src/main/java/com/example/ordermanagement/order/CheckoutService.java), [money helpers](frontend/src/ui.tsx), [tests](frontend/src/test/store.test.tsx).

## 11. DELIVERED có nghĩa là đã thu tiền không?

Không. COD có UNCOLLECTED/COLLECTED/VOIDED riêng. ADMIN chỉ ghi nhận thu khi đơn DELIVERED. Hủy hoặc expiration từ CREATED void COD cùng transaction qua trigger. Đây không phải thanh toán qua cổng. [CheckoutService](src/main/java/com/example/ordermanagement/order/CheckoutService.java), [V16](src/main/resources/db/migration/V16__customer_checkout_cod.sql).

## 12. Hủy và xác nhận đồng thời được xử lý thế nào?

Cả hai khóa row Order trước khi kiểm tra trạng thái. Thao tác sau đọc trạng thái mới và không được hoàn stock lần hai. Scheduler cũng kiểm tra lại TTL/trạng thái trong transaction; Clock giúp kiểm thử thời gian mà không sleep nghiệp vụ. [OrderExpirationWorker](src/main/java/com/example/ordermanagement/order/OrderExpirationWorker.java), [OrderExpirationIT](src/test/java/com/example/ordermanagement/integration/OrderExpirationIT.java).

## 13. Access và refresh token khác nhau thế nào?

Access JWT ở memory và gửi bằng Bearer header. Refresh là token opaque ngẫu nhiên 256 bit trong HttpOnly cookie; database chỉ lưu SHA-256 hash. Rotation đánh dấu token cũ đã dùng, tạo token mới cùng family với hạn tuyệt đối. Reuse thu hồi family; logout không thu hồi tức thì JWT còn hạn. [BrowserSessionService](src/main/java/com/example/ordermanagement/auth/BrowserSessionService.java), [API client](frontend/src/api.ts).

## 14. Vì sao refresh dùng SHA-256 còn password dùng BCrypt?

Password do người dùng chọn thường có entropy thấp nên cần hash chậm BCrypt. Refresh sinh ngẫu nhiên 256 bit; hash một chiều để tra cứu phù hợp và tránh lưu token rõ. Không áp dụng hash nhanh này cho password. [AuthService](src/main/java/com/example/ordermanagement/auth/AuthService.java), [BrowserSessionService](src/main/java/com/example/ordermanagement/auth/BrowserSessionService.java).

## 15. JWT rồi có cần CSRF không?

Browser không tự đính Bearer token nhưng tự gửi cookie. Khi thêm refresh cookie, các thao tác cookie unsafe cần CSRF. Project dùng cookie/header XSRF và Origin check; refresh cookie HttpOnly/SameSite Strict và Secure ở production. Local HTTP có ngoại lệ cấu hình rõ ràng. [SecurityConfig](src/main/java/com/example/ordermanagement/security/SecurityConfig.java), [BrowserAuthenticationIT](src/test/java/com/example/ordermanagement/integration/BrowserAuthenticationIT.java).

## 16. Rotation đồng thời có rủi ro gì?

Refresh/logout cùng family lấy PostgreSQL transaction advisory lock trước row locks để giữ thứ tự. Frontend dùng Web Locks cùng tên trên một origin để tuần tự hóa refresh/login/logout giữa các tab; single-flight vẫn gộp request trong từng tab. Tab sau chỉ gửi request khi tab trước xử lý xong response/cookie, nên không cùng gửi refresh token cũ. Không broadcast token hoặc lưu credentials vào storage; mỗi tab có JWT riêng trong memory. Cách này có thể tạo hai lượt rotation tuần tự, không tuyên bố chỉ có một request cho mọi tab. Cần trình duyệt hỗ trợ và HTTPS/localhost; không có lock thì từ chối thao tác cookie-auth thay vì chạy không an toàn. Mất response sau commit hoặc client không tuân thủ lock vẫn có thể phải đăng nhập lại. [BrowserSessionService](src/main/java/com/example/ordermanagement/auth/BrowserSessionService.java), [session lock](frontend/src/sessionLock.ts), [API client](frontend/src/api.ts), [two-tab browser test](frontend/e2e/session.spec.ts).

## 17. Ẩn nút ADMIN đã đủ chưa?

CUSTOMER phải mua qua `POST /api/checkout`. API tạo đơn trực tiếp `POST /api/orders` dành riêng cho ADMIN, được chặn ở cả SecurityConfig và method của OrderController. `OrderService.create` vẫn là hàm ghi đơn dùng chung trong transaction của checkout; gắn ADMIN vào hàm này sẽ làm hỏng checkout CUSTOMER. Phân biệt API công khai với hàm nghiệp vụ nội bộ. [OrderController](src/main/java/com/example/ordermanagement/order/OrderController.java), [CheckoutService](src/main/java/com/example/ordermanagement/order/CheckoutService.java).

Chưa. Router guard chỉ phục vụ UX. Backend kiểm tra role và ownership từ principal, không dùng userId client gửi để quyết định quyền. Đọc đơn/địa chỉ người khác trả 404; ADMIN vẫn xem được legacy orders không có owner. [SecurityConfig](src/main/java/com/example/ordermanagement/security/SecurityConfig.java), [CustomerService](src/main/java/com/example/ordermanagement/customer/CustomerService.java), [OrderService](src/main/java/com/example/ordermanagement/order/OrderService.java).

## 18. Database và filesystem có rollback chung không?

Không. Upload kiểm tra nội dung/kích thước, decode rồi re-encode PNG và dùng UUID filename. Rollback hook xóa file mới; after-commit và scheduled cleanup dọn file bỏ. Vẫn có failure window nên phải backup cả DB và image volume. [ProductImageService](src/main/java/com/example/ordermanagement/product/ProductImageService.java), [CatalogVariantIT](src/test/java/com/example/ordermanagement/integration/CatalogVariantIT.java).

## 19. N+1 và index được xử lý thế nào?

Bộ lọc giá storefront dùng EXISTS trên SKU active đã xác nhận VND, áp dụng cả hai biên lên cùng một SKU. Với giá 500.000/800.000, khoảng 700.000–900.000 phải khớp, khoảng trống 600.000–700.000 phải bị loại. Min/max hiển thị vẫn lấy toàn bộ SKU hợp lệ; sắp xếp theo giá thấp nhất. COUNT và page dùng chung predicate tại DB, không JOIN làm nhân bản Product. [CatalogPriceFilterIT](src/test/java/com/example/ordermanagement/integration/CatalogPriceFilterIT.java).

Catalog detail tải theo nhóm thay vì một query mỗi SKU. Filtering/pagination/aggregation chạy tại DB. Query MIN giá theo Product không hưởng lợi từ standalone SKU price index như range scan đơn giản, nên V18 bỏ index đó; association indexes vẫn được giữ. EXPLAIN trong test là quan sát fixture, không phải benchmark production. [CatalogService](src/main/java/com/example/ordermanagement/product/CatalogService.java), [V18](src/main/resources/db/migration/V18__remove_unused_variant_price_index.sql), [ProductSearchIT](src/test/java/com/example/ordermanagement/integration/ProductSearchIT.java).

## 20. Em đã kiểm chứng tới đâu và còn thiếu gì?

Đối chiếu kết quả thực tế tại [WEBSITE_IMPLEMENTATION.md](WEBSITE_IMPLEMENTATION.md), phân biệt unit, MVC, PostgreSQL và browser tests. Chưa có public production deployment, benchmark, online payment, courier, email verification/password reset, guest cart hay SSR. Các Spring advisory còn ghi nhận phải được đánh giá trước public deployment. [Security review](SECURITY_REVIEW.md), [CI](.github/workflows/ci.yml).

## Giới thiệu project trong khoảng 60 giây

“Em mở rộng Order Management API thành TechNest, website phụ kiện công nghệ Việt/Anh dùng React và Spring Boot monolith. Em tập trung vào tính đúng đắn: SKU là nguồn duy nhất của giá/tồn kho; checkout khóa dữ liệu và ghi đơn, stock, cart, COD, history cùng transaction; receipt trong PostgreSQL xử lý retry đồng thời. CUSTOMER chỉ xem/hủy đơn của mình; ADMIN quản lý catalog và fulfillment. Giao thành công và thu COD là hai trạng thái riêng. Em giữ dữ liệu cũ bằng Flyway migration và kiểm chứng bằng PostgreSQL cùng browser tests. Đây là portfolio cá nhân, chưa có thanh toán online hoặc kinh nghiệm vận hành production.”
