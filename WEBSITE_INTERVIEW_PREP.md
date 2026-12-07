# ?n ph?ng v?n: TechNest v? ph?n m? r?ng website

T?i li?u b?m s?t implementation ng?y 07/12/2026. K?t qu? ch?y th?c t? n?m ? [WEBSITE_IMPLEMENTATION.md](WEBSITE_IMPLEMENTATION.md); t?i li?u API c? v?n h?u ?ch v? n?n t?ng nh?ng kh?ng thay th? schema/contract hi?n t?i.

## 1. V? sao th?m website nh?ng gi? monolith?

Frontend ch? l? m?t ?ng d?ng React ph?c v? giao di?n kh?ch h?ng v? ADMIN. Backend v?n m?t Spring Boot application, m?t PostgreSQL database. Nghi?p v? stock, cart, ??n v? COD c?ng d?ng transaction n?n monolith d? ki?m so?t h?n vi?c ph?n t?n. Nginx ph?c v? static assets v? proxy `/api` c?ng origin. [Compose](compose.website.yaml), [router](frontend/src/main.tsx), [CheckoutService](src/main/java/com/example/ordermanagement/order/CheckoutService.java).

## 2. Product kh?c SKU th? n?o?

Product l? m?u h?ng v? metadata; SKU l? t? h?p nh? m?u tr?ng/switch Brown, s? h?u gi?, t?n kho v? availability. T? h?p v? SKU code c? unique constraints. Product kh?ng c?n c?t stock/price ri?ng ?? tr?nh hai ngu?n d? li?u. [ProductVariant](src/main/java/com/example/ordermanagement/product/ProductVariant.java), [V14](src/main/resources/db/migration/V14__catalog_variants.sql).

## 3. D? li?u c? ???c gi? th? n?o?

V14 t?o m?t SKU m?c ??nh cho m?i Product c?, chuy?n gi?/t?n kho v? n?i order items/movements sang SKU. Kh?ng suy ?o?n ti?n t? c?a ??n c?. ADMIN ph?i x?c nh?n gi? nguy?n VND tr??c khi b?n qua storefront. Migration c? kh?ng b? s?a; rollback image c? kh?ng ?? v? c?t Product ?? ???c di chuy?n. [V14](src/main/resources/db/migration/V14__catalog_variants.sql), [migration tests](src/test/java/com/example/ordermanagement/integration/MigrationCompatibilityIT.java).

## 4. Hai ng??i mua SKU cu?i c?ng th? sao?

Service l?y kh?a Product r?i SKU trong transaction, ki?m tra l?i active/stock sau kh?a. Request sau ch? v? ??c t?n kho ?? c?p nh?t; n?u h?t h?ng tr? 409. C?c SKU c?ng Product c? ? chia s? kh?a cha, ??n gi?n nh?ng gi?m m?c song song. Test PostgreSQL quan s?t request th?t ch? lock; Mockito kh?ng ch?ng minh ?i?u n?y. [OrderService](src/main/java/com/example/ordermanagement/order/OrderService.java), [StoreCheckoutIT](src/test/java/com/example/ordermanagement/integration/StoreCheckoutIT.java).

## 5. V? sao ph?i c? th? t? kh?a?

V?i ??n ?? c?: Order tr??c, Product ID t?ng d?n, r?i SKU ID t?ng d?n. Checkout claim key tr??c, sau ?? Cart v? Product/SKU. Tr?nh hai thao t?c kh?a c?ng t?i nguy?n theo th? t? ng??c g?y v?ng ch?; kh?ng kh?ng ??nh lo?i b? m?i deadlock c? th? c? ? DB. [OrderCancellation](src/main/java/com/example/ordermanagement/order/OrderCancellation.java), [CheckoutService](src/main/java/com/example/ordermanagement/order/CheckoutService.java).

## 6. Checkout atomic bao g?m g??

Claim receipt, ki?m tra cart revision v? ??a ch? thu?c principal, t?o ??n qua OrderService, snapshot ph?/??a ch?, t?o COD, x?a items v? ho?n t?t receipt trong c?ng transaction. L?i SQL/stock/history l?m rollback t?t c?. JDBC v? JPA d?ng c?ng datasource/transaction manager; kh?ng m? transaction ??c l?p cho ghi history. [CheckoutService](src/main/java/com/example/ordermanagement/order/CheckoutService.java), [rollback tests](src/test/java/com/example/ordermanagement/integration/StoreCheckoutIT.java).

## 7. Retry sau khi cart ?? x?a c? t?o ??n l?i kh?ng?

Kh?ng: ??c/claim receipt tr??c khi ki?m tra cart. Unique key c? scope ng??i d?ng v? canonical payload; c?ng key/payload tr? snapshot g?c, 200 thay v? 201. Kh?c payload tr? 409. Receipt rollback khi l?n ??u th?t b?i; key kh?ng b? gi? v?nh vi?n b?i m?t b?n ghi pending ?? commit. Receipt ???c gi? v? th?i h?n; kh?ng h?a exactly-once trong m?i s? c?. [OrderIdempotencyRepository](src/main/java/com/example/ordermanagement/order/OrderIdempotencyRepository.java), [CheckoutService](src/main/java/com/example/ordermanagement/order/CheckoutService.java).

## 8. Gi? h?ng c? gi? gi? v? t?n kho kh?ng?

Kh?ng. Cart l?u SKU/s? l??ng v? revision, kh?ng reserve stock. Backend ki?m tra l?i khi checkout. S?a cart kh?a c?ng row Cart; revision c? tr? 409. Gi? hi?n tr?n browser kh?ng ph?i d? li?u ??ng tin ?? t?nh ??n. [CustomerService](src/main/java/com/example/ordermanagement/customer/CustomerService.java), [checkout UI](frontend/src/pages/Customer.tsx).

## 9. V? sao c?n snapshot ??a ch? v? gi??

S?a ??a ch? t?i kho?n ho?c gi? SKU kh?ng ???c thay ??i ??n c?. OrderItem l?u unitPrice/subtotal; order_shipping_addresses l?u ng??i nh?n ??c l?p. T?n s?n ph?m/SKU hi?n th? hi?n t?i ch?a ph?i snapshot l?ch s?; c?n n?i r? gi?i h?n n?y. [OrderItem](src/main/java/com/example/ordermanagement/order/OrderItem.java), [V16](src/main/resources/db/migration/V16__customer_checkout_cod.sql), [CheckoutService.detail](src/main/java/com/example/ordermanagement/order/CheckoutService.java).

## 10. V? sao BigDecimal ch?a ?? n?u frontend d?ng number?

BigDecimal gi? s? th?p ph?n ch?nh x?c ? Java nh?ng JSON number l?n v?n c? th? m?t ch?nh x?c khi parse JavaScript. T?ng m?i v? ti?n tr?n fulfillment lines ???c serialize th?nh decimal strings; frontend d?ng BigInt cho ph?p c?ng/nh?n VND nguy?n. Contract OrderResponse c? v?n numeric, frontend d?ng c?c tr??ng exact m?i. [Fulfillment DTO](src/main/java/com/example/ordermanagement/order/CheckoutService.java), [money helper](frontend/src/ui.tsx), [component tests](frontend/src/test/store.test.tsx).

## 11. DELIVERED c? ngh?a l? ?? thu ti?n kh?ng?

Kh?ng. COD c? UNCOLLECTED/COLLECTED/VOIDED ri?ng; ADMIN ch? ghi nh?n thu khi DELIVERED. Kh?ng g?i ?? l? giao d?ch payment gateway. Cancel/expiration ch? t? CREATED v? void COD trong c?ng DB transaction th?ng qua trigger. [CheckoutService.collect](src/main/java/com/example/ordermanagement/order/CheckoutService.java), [V16](src/main/resources/db/migration/V16__customer_checkout_cod.sql).

## 12. H?y v? x?c nh?n ch?y ??ng th?i ???c x? l? th? n?o?

C?ng kh?a row Order tr??c khi ki?m tra tr?ng th?i. M?t b?n th?ng; b?n c?n l?i ??c tr?ng th?i m?i v? kh?ng th? ho?n stock l?n hai. Scheduler ki?m tra TTL/tr?ng th?i trong transaction; d?ng Clock trong test, kh?ng sleep ?? l?m th?i gian h?t h?n. [OrderExpirationWorker](src/main/java/com/example/ordermanagement/order/OrderExpirationWorker.java), [expiration tests](src/test/java/com/example/ordermanagement/integration/OrderExpirationIT.java).

## 13. Access v? refresh token kh?c nhau th? n?o?

Access JWT ng?n h?n ? memory, g?i Authorization Bearer. Refresh token l? 256-bit random opaque value trong HttpOnly cookie, DB ch? l?u SHA-256 hash; kh?ng c?n t? vi?t thu?t to?n JWT. Rotation ??nh d?u token ?? d?ng, t?o token m?i c?ng family/expiry; reuse thu h?i family. Logout kh?ng thu h?i t?c th? access JWT c?n h?n. [BrowserSessionService](src/main/java/com/example/ordermanagement/auth/BrowserSessionService.java), [api client](frontend/src/api.ts).

## 14. T?i sao d?ng SHA-256 cho refresh m? BCrypt cho password?

Password do ng??i d?ng ch?n, c? entropy th?p n?n c?n h?m hash ch?m BCrypt. Refresh ???c sinh ng?u nhi?n 256 bit n?n hash m?t chi?u d?ng ?? tra c?u ph? h?p; DB kh?ng c?n l?u token r?. Kh?ng ?p d?ng c?ch hash nhanh n?y cho password. [AuthService](src/main/java/com/example/ordermanagement/auth/AuthService.java), [BrowserSessionService](src/main/java/com/example/ordermanagement/auth/BrowserSessionService.java).

## 15. JWT r?i c? c?n CSRF kh?ng?

Bearer-only API kh?ng t? g?i token theo cookie. Khi th?m refresh cookie, browser t? ??nh k?m n?n c?c endpoint cookie unsafe c?n CSRF. Project d?ng XSRF cookie/header v? origin check, cookie HttpOnly/SameSite Strict, Secure ? production. Kh?ng disable to?n b? CSRF nh? tr??c. [SecurityConfig](src/main/java/com/example/ordermanagement/security/SecurityConfig.java), [BrowserAuthenticationIT](src/test/java/com/example/ordermanagement/integration/BrowserAuthenticationIT.java).

## 16. Rotation concurrent c? deadlock kh?ng?

C?c thao t?c refresh/logout c?ng family l?y PostgreSQL transaction advisory lock tr??c row locks, tr?nh ??i th? t? kh?a family/child. Hai tab c? th? g?y reuse v? ph?i ??ng nh?p l?i; frontend single-flight ch? ph?i h?p trong m?t tab. Kh?ng h?a tr?i nghi?m multi-tab seamless. [BrowserSessionService](src/main/java/com/example/ordermanagement/auth/BrowserSessionService.java).

## 17. Frontend ?n n?t ADMIN ?? ?? ch?a?

Ch?a. Router ch? ph?c v? UX. Backend ki?m tra role v? ownership t? principal; kh?ng nh?n userId ?? quy?t ??nh quy?n. ??c ??n/??a ch? c?a ng??i kh?c tr? 404. ADMIN v?n ???c xem legacy orders kh?ng c? owner. [SecurityConfig](src/main/java/com/example/ordermanagement/security/SecurityConfig.java), [CustomerService](src/main/java/com/example/ordermanagement/customer/CustomerService.java), [OrderService](src/main/java/com/example/ordermanagement/order/OrderService.java).

## 18. DB v? filesystem c? rollback chung kh?ng?

Kh?ng. ImageIO decode/k?ch th??c/gi?i h?n file r?i re-encode PNG, UUID filename. Rollback hook x?a file m?i, after-commit x?a file ?? g?, scheduled cleanup d?n orphan c?. V?n c? failure window n?n backup c? DB l?n volume ?nh v? kh?ng g?i ?? l? distributed atomic transaction. [ProductImageService](src/main/java/com/example/ordermanagement/product/ProductImageService.java), [image rollback tests](src/test/java/com/example/ordermanagement/integration/CatalogVariantIT.java).

## 19. N+1 v? index ???c x? l? th? n?o?

Catalog detail t?i d? li?u theo nh?m b?ng s? query c? ??nh; filter/page/aggregation ch?y SQL. Index theo Product/SKU, order/history v? uniqueness c? m?c ??ch r?. Standalone SKU price index kh?ng gi?p nhi?u cho query MIN gi? c?a nh?m SKU theo Product n?n V18 b? n? sau EXPLAIN; kh?ng th?m index ch? ?? l?m ??p CV. [CatalogService](src/main/java/com/example/ordermanagement/product/CatalogService.java), [V18](src/main/resources/db/migration/V18__remove_unused_variant_price_index.sql), [ProductSearchIT](src/test/java/com/example/ordermanagement/integration/ProductSearchIT.java).

## 20. Em ?? ki?m ch?ng ??n ??u v? c?n thi?u g??

N?i ??ng k?t qu? t?i [WEBSITE_IMPLEMENTATION.md](WEBSITE_IMPLEMENTATION.md), ph?n bi?t unit, MVC, PostgreSQL v? browser tests. Ch?a c? public production deployment/benchmark, online payment, courier, email verification/reset password, guest cart, object storage ho?c SSR. Ba advisory Spring c? v?n l? ?i?u ki?n ph?i ??nh gi? tr??c public deployment. [Security review](SECURITY_REVIEW.md), [CI](.github/workflows/ci.yml).

## Gi?i thi?u project trong kho?ng 60 gi?y

?Em m? r?ng Order Management API th?nh TechNest, website ph? ki?n c?ng ngh? Vi?t/Anh d?ng React v? Spring Boot monolith. Ph?n em t?p trung l? t?nh ??ng ??n: SKU l? ngu?n duy nh?t c?a gi?/t?n kho; checkout kh?a d? li?u v? ghi ??n, stock, cart, COD, history c?ng transaction; idempotency receipt trong PostgreSQL x? l? retry ??ng th?i. Ng??i d?ng ch? xem/h?y ??n thu?c m?nh, ADMIN qu?n l? h?ng v? fulfillment; giao th?nh c?ng v? thu COD l? hai tr?ng th?i ri?ng. Em gi? d? li?u c? b?ng Flyway migration, ki?m ch?ng b?ng PostgreSQL v? browser tests. ??y l? portfolio c? nh?n, ch?a c? thanh to?n online ho?c v?n h?nh production.?
