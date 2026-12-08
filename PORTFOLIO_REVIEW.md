# Portfolio & Interview Readiness Review

> Historical API-only review. For the current SKU/storefront schema, browser sessions and verified results, read [README.md](README.md) and [WEBSITE_IMPLEMENTATION.md](WEBSITE_IMPLEMENTATION.md).

Ngày review: **29/11/2026**. Phạm vi: 84 main Java files, 44 test/support Java files (40 test classes đã chạy), entity/DTO/controller/service/repository, migrations V1–V11, OpenAPI, Docker/Compose, profiles, scripts, README và GitHub Actions. Đây là review implementation và các phép thử được ghi dưới đây; chưa thực hiện pentest, dependency vulnerability scan hoặc benchmark tải thực tế.

## Kết luận

Project có đủ nội dung để trình bày cho vị trí Fresher Java Backend/Software Developer: bài toán tồn kho có cạnh tranh, transaction rollback, retry tạo đơn bền vững, phân quyền theo owner và kiểm thử PostgreSQL thật. Khi phỏng vấn nên tập trung vào các quyết định này và đọc được test chứng minh chúng. Không nhận payment processing, zero downtime, production traffic, exactly-once toàn hệ thống hay coverage phần trăm.

Không phát hiện lỗi Critical/High trong các business/authorization scenario đã review và kiểm thử. Điều này không phải chứng nhận hệ thống an toàn trước mọi tấn công hoặc mọi interleaving. Những khoảng trống trước public hosting và các trade-off cụ thể nằm trong bảng ưu tiên bên dưới.

## Những gì thực sự tồn tại

| Luồng | Implementation và bằng chứng |
| --- | --- |
| Product catalog | Public active-only detail/search; DB filtering/pagination; ADMIN metadata-only PUT, availability, restock/adjust/history. [ProductService](src/main/java/com/example/ordermanagement/product/ProductService.java), [ProductSearchIT](src/test/java/com/example/ordermanagement/integration/ProductSearchIT.java), [ProductAvailabilityIT](src/test/java/com/example/ordermanagement/integration/ProductAvailabilityIT.java). |
| Create/cancel | BigDecimal price snapshots, stock deduction/restoration, journals trong cùng transaction, khóa Product theo ID tăng dần. [OrderService](src/main/java/com/example/ordermanagement/order/OrderService.java), [OrderCancellation](src/main/java/com/example/ordermanagement/order/OrderCancellation.java), [OrderManagementIT](src/test/java/com/example/ordermanagement/integration/OrderManagementIT.java). |
| Lifecycle/history | CREATED→CONFIRMED→SHIPPED→DELIVERED hoặc CREATED→CANCELLED; history USER/SYSTEM read-only qua API. [OrderStatus](src/main/java/com/example/ordermanagement/order/OrderStatus.java), [OrderStatusHistoryIT](src/test/java/com/example/ordermanagement/integration/OrderStatusHistoryIT.java). |
| Expiration | Scalar/keyset batches, Clock cutoff, worker REQUIRES_NEW, kiểm tra lại dưới order lock; scheduler không giả USER. [OrderExpirationService](src/main/java/com/example/ordermanagement/order/OrderExpirationService.java), [OrderExpirationIT](src/test/java/com/example/ordermanagement/integration/OrderExpirationIT.java). |
| Idempotency | Unique (user,key), canonical payload và response snapshot trong PostgreSQL; competing insert chờ commit/rollback, deferred trigger cấm incomplete receipt commit. [OrderIdempotencyRepository](src/main/java/com/example/ordermanagement/order/OrderIdempotencyRepository.java), [OrderIdempotencyIT](src/test/java/com/example/ordermanagement/integration/OrderIdempotencyIT.java). |
| Security/ownership | BCrypt, maintained Nimbus JWT, claim validation, user/role DB recheck, CUSTOMER query theo principal; legacy NULL-owner ADMIN-only. [JwtConfig](src/main/java/com/example/ordermanagement/security/JwtConfig.java), [SecurityConfig](src/main/java/com/example/ordermanagement/security/SecurityConfig.java), [AuthenticationAuthorizationIT](src/test/java/com/example/ordermanagement/integration/AuthenticationAuthorizationIT.java). |
| Reporting | Aggregate tại SQL, delivered-order value theo ngày tạo đơn UTC; không phải doanh thu thanh toán. [AdminReportRepository](src/main/java/com/example/ordermanagement/report/AdminReportRepository.java), [AdminReportingIT](src/test/java/com/example/ordermanagement/integration/AdminReportingIT.java). |
| Observability/deployment | MDC cleanup, logs sau outer commit, sanitized failure logs, safe health và ADMIN metrics; production profiles/Compose/non-superuser DB role. [ObservabilityIT](src/test/java/com/example/ordermanagement/integration/ObservabilityIT.java), [ProductionConfigurationIT](src/test/java/com/example/ordermanagement/integration/ProductionConfigurationIT.java). |

## Kết quả xác minh

`mvnw.cmd clean verify -Pintegration` qua Maven Wrapper, Java 21 và PostgreSQL 17 Testcontainers: **814 cases trên 40 class**, gồm **281 unit + 249 MVC + 284 PostgreSQL integration**; **0 failures/errors/skips**. Chạy ngày 29/11/2026, BUILD SUCCESS. Local dùng repository cache/offline; các tùy chọn đó phục vụ môi trường này, không phải yêu cầu của người clone project.

| Kiểm tra | Kết quả / phạm vi |
| --- | --- |
| Compile/package | Maven clean verify thành công; unit/MVC là mock/domain/security tests, không thay thế kiểm tra DB. |
| Flyway | V1–V11 không sửa; clean DB + mỗi baseline V1–V10 upgrade lên V11, dữ liệu cũ giữ nguyên. ProductionConfigurationIT chạy migrate bằng DB role không phải superuser và chặn Flyway clean. |
| Swagger/OpenAPI | ApiDocumentationIT kiểm tra 25 operations/21 paths, schemas, validation, role/status/correlation headers; prod Swagger disabled được test riêng. |
| Docker image | Build thành công bằng Dockerfile hiện tại; 530 unit/MVC cases pass trong builder. Image kiểm thử local, không publish registry. |
| Production Compose smoke | Pass: UID 10001/read-only root, private DB/loopback API, prod endpoints, fresh/repeated V11 migrations, idle graceful stop, named-volume persistence và pg_dump/pg_restore fixture. |
| Nginx | `nginx -t` thành công trong container network=none, dùng certificate tự ký tạm; chưa xác minh real domain/certificate renewal/firewall. |
| GitHub Actions | Đã review workflow Java 21 → Maven verify → Buildx image → isolated Compose smoke. Chưa xác minh run trên GitHub cho thay đổi local chưa push. |

XML reports ở `target/surefire-reports`/`target/failsafe-reports`; logs/evidence local ở `.cache/portfolio-final-verify.log` và `.cache/portfolio-final-evidence.json`, đều không commit. Test count không phải coverage, concurrency stress test hay throughput benchmark. Các vòng chờ `Thread.sleep(25)` hiện có dùng để quan sát pg_stat_activity/lock waiter có deadline; kiểm thử nghiệp vụ expiration dùng Clock/latch, không đợi TTL bằng sleep.

Docker logs: `.cache/portfolio-docker-build.log`; smoke pass: `.cache/portfolio-production-smoke-final.log`; Nginx syntax: `.cache/production-nginx-check.log`. Image/smoke xác minh deployment code trước thay đổi một ví dụ OpenAPI trong lượt polish; prod Swagger đã disabled. GitHub Actions được review ở mức cấu hình và các lệnh tương đương chạy local, chưa có kết quả remote cho các commit mới.

Sau thay đổi ví dụ OpenAPI, lượt `verify -Pintegration -Dtest=ObservabilityControllerTest -Dit.test=ApiDocumentationIT` đã pass **3 MVC + 20 PostgreSQL OpenAPI cases**, không failure/error/skip; log `.cache/portfolio-openapi-final.log`. Không cộng các case chạy lặp vào tổng814 của full suite.

## Những điểm đã sửa và file thay đổi

- Sửa assertion production smoke: kiểm tra HostConfig.PortBindings thay vì suy luận từ `compose port` có thể in `:0`; chuẩn hóa CRLF của native CLI trên Git Bash; kiểm tra graceful-completion cùng exit0/143; thêm tên bước thất bại để debug mà không dump environment. Image/API/DB đã healthy trước khi assertion cũ báo lỗi.
- README trước đó còn số liệu 804-case của ngày28/11; đã cập nhật kết quả full run814-case ngày29/11 và phân biệt các demo lịch sử.
- Chuyển runbook Linux dài sang DEPLOYMENT.md, thêm bảng engineering problems/evidence và liên kết phỏng vấn/CV ngay đầu README.
- Đổi ví dụ reason “Payment verified” thành “Ready for fulfillment” trong Swagger/README/requests để không gợi ý có chức năng thanh toán. Không đổi lifecycle, transaction, status code hoặc authorization.

| File của phần final review | Thay đổi |
| --- | --- |
| [README.md](README.md) | Recruiter overview, evidence links, navigation, số liệu đã xác minh và deploy summary. |
| [DEPLOYMENT.md](DEPLOYMENT.md) | Giữ toàn bộ runbook Linux/HTTPS/secrets/backup/rollback/checklist đã tách khỏi README. |
| [INTERVIEW_QA.md](INTERVIEW_QA.md) | 25 câu hỏi/đáp tiếng Việt và phần giới thiệu60s bám implementation. |
| [INTERVIEW_PREP.md](INTERVIEW_PREP.md) | Đồng bộ kết quả test, thêm production-profile/test traces và liên kết bản ôn ngắn. |
| [CV_PROJECT.md](CV_PROJECT.md) | Bốn bullet tiếng Anh, ưu tiên consistency/retry/ownership/testing. |
| [PORTFOLIO_REVIEW.md](PORTFOLIO_REVIEW.md) | Phạm vi, bằng chứng, issue priorities, trade-offs và các bước chưa xác minh. |
| [requests.http](requests.http) | Ví dụ reason fulfillment thay cho payment; endpoint contract giữ nguyên. |
| [OrderStatusChangeRequest.java](src/main/java/com/example/ordermanagement/order/OrderStatusChangeRequest.java) | Chỉ đổi @Schema example. |

Commit message đề xuất cho phần review: `docs: finalize portfolio review and interview readiness`.

Phần production còn dang dở từ yêu cầu trước đã được kiểm thử rồi commit riêng `104d747` (`build: prepare production Docker Compose deployment`): [Dockerfile](Dockerfile), [compose.yaml](compose.yaml), [compose.production.yaml](compose.production.yaml), [.env.example](.env.example), [.gitignore](.gitignore), [.dockerignore](.dockerignore), [workflow](.github/workflows/ci.yml), [Nginx config](deploy/nginx/order-management.conf), [DB init](deploy/postgres/init-app-user.sh), [backup](scripts/backup-db.sh), [smoke](scripts/smoke-production.sh), [common config](src/main/resources/application.yml), [dev](src/main/resources/application-dev.yml), [test](src/main/resources/application-test.yml), [prod](src/main/resources/application-prod.yml), [JwtTestProperties](src/test/java/com/example/ordermanagement/support/JwtTestProperties.java), [ProductionConfigurationIT](src/test/java/com/example/ordermanagement/integration/ProductionConfigurationIT.java) và README. Không sửa V1–V11, không commit env thật/backup/build output và không push/deploy public.

## Vấn đề còn lại và thứ tự ưu tiên

| Mức | Vấn đề, nguyên nhân, file | Hướng giải quyết phù hợp |
| --- | --- | --- |
| High trước public hosting | Chưa có rate limiting/login abuse controls, refresh/revoke từng token/password reset. BCrypt cost 12 không thay thế hạn chế request. [SecurityConfig](src/main/java/com/example/ordermanagement/security/SecurityConfig.java), [AuthService](src/main/java/com/example/ordermanagement/auth/AuthService.java). | Xác định threat model, thêm rate limits tại reverse proxy hoặc ứng dụng khi triển khai public; không cần đổi monolith. Đây là khoảng trống vận hành, không phải role/ownership bypass đã quan sát. |
| Medium | App DB role production không phải superuser nhưng sở hữu database/schema để Flyway chạy DDL. Nếu lộ credential, actor có quyền sửa schema/history. [init-app-user.sh](deploy/postgres/init-app-user.sh). | Tách migration owner và runtime role khi cần hardening; thử upgrade/grants trước rollout. Không nhận journal chống sửa bởi DB admin. |
| Medium | Receipt thành công giữ vô hạn; transaction đang sống bị treo không có lease takeover. Lock timeout hạn chế thời gian chờ của contender, không bảo đảm duration của owner. [IdempotentOrderService](src/main/java/com/example/ordermanagement/order/IdempotentOrderService.java), [application.yml](src/main/resources/application.yml). | Định nghĩa retention/retry contract trước cleanup; đo và cấu hình transaction/statement timeouts phù hợp. Không xóa receipt tùy tiện vì có thể cho phép tạo lại đơn. |
| Medium | Restock/adjustment chưa idempotent: retry sau response bị mất có thể ghi delta lần nữa. [ProductService](src/main/java/com/example/ordermanagement/product/ProductService.java). | Client đối soát stock/history khi kết quả không rõ; bổ sung idempotency riêng nếu business thực sự cần. Proxy hiện tắt upstream retry. |
| Medium | Restock tới Integer.MAX_VALUE sau khi tạo đơn có thể khiến cancel/expiration không hoàn stock được; transaction rollback và scheduler retry. [Product.ensureStockCanBeRestored](src/main/java/com/example/ordermanagement/product/Product.java), [OrderExpirationService](src/main/java/com/example/ordermanagement/order/OrderExpirationService.java). | Operator giải phóng capacity bằng adjustment có lý do; nếu cần bảo đảm luôn hủy được, thiết kế lại capacity/reservation contract. Không âm thầm bỏ stock hoặc nới integer constraints. |
| Medium | Product metadata có write lock để giữ stock nhưng chưa có version/ETag; request dùng metadata cũ vẫn có thể ghi đè metadata mới sau khi chờ khóa. [ProductService.update](src/main/java/com/example/ordermanagement/product/ProductService.java). | Thêm optimistic edit/version contract khi cần phát hiện stale user intent. Khóa hiện tại giải quyết stock consistency, không thay user conflict resolution. |
| Medium | OFFSET lớn, substring LIKE và aggregate date range rộng vẫn có thể tốn DB; LIMIT không giới hạn toàn bộ input scan. [ProductSpecifications](src/main/java/com/example/ordermanagement/product/ProductSpecifications.java), [AdminReportRepository](src/main/java/com/example/ordermanagement/report/AdminReportRepository.java). | Dùng representative EXPLAIN và workload đo thật trước khi thêm composite/trigram indexes hoặc keyset API; cân nhắc write cost. Không suy ra production speed từ fixture plans. |
| Medium | Mỗi JWT request đọc DB; ADMIN metrics cũng có thể unavailable khi DB lỗi. Scheduler nhiều instance có thể scan trùng; Compose chỉ một host, chưa có alerting/PITR. [SecurityConfig](src/main/java/com/example/ordermanagement/security/SecurityConfig.java), [compose.production.yaml](compose.production.yaml). | Giữ public liveness độc lập DB, giám sát readiness/backup và diễn tập recovery; chỉ thêm cơ chế điều phối khi nhu cầu triển khai thay đổi. |
| Low | Page size/offset guards lặp ở các query records; metadata constraints lặp giữa create/update DTO; lifecycle overloads giữ compatibility. [ProductSearchQuery](src/main/java/com/example/ordermanagement/product/ProductSearchQuery.java), [OrderListQuery](src/main/java/com/example/ordermanagement/order/OrderListQuery.java). | Đang ít và dễ đọc; chỉ trích helper nhỏ khi nhiều thay đổi cần đồng bộ. Không thêm generic BaseService/strategy hierarchy chỉ để giảm vài dòng. |
| Low | Chưa có dependency vulnerability scan/SBOM signing, base image/action tags chưa pin digest/SHA. [Dockerfile](Dockerfile), [workflow](.github/workflows/ci.yml). | Thực hiện và xử lý kết quả dependency/image scan; pin đã kiểm chứng và đặt lịch cập nhật. Review này không chứng minh không có CVE. |

Không xác nhận được dead code cần xóa hoặc abstraction dư gây lỗi runtime. Các overload/record/projection/helpers đang có caller hoặc giữ compatibility/testability; tránh xóa bằng suy đoán. N+1 cho Order listing được kiểm tra bằng projection/query assertions; DTO history/detail chỉ lấy các FK IDs, không đọc email/tên Product qua lazy proxies. Không có `fetch join` collection với pagination hoặc `FOR UPDATE` outer join gây sai phân trang/khóa.

## Tài liệu và cách trình bày portfolio

README cần ưu tiên người đọc: problem → design decisions → runnable demo → evidence → limitations. Hướng dẫn deploy đầy đủ nên mở riêng để trang giới thiệu ngắn hơn; giữ hướng dẫn có thể tái hiện và chỉ ghi kiểm tra đã chạy. Những kết quả Docker/demo cũ phải được gắn ngày và bản cấu hình lúc đó. Ví dụ lifecycle không nên dùng lý do “Payment verified” khi project chưa có payment processing.

[INTERVIEW_QA.md](INTERVIEW_QA.md) có 25 câu hỏi/đáp ngắn bám source; [INTERVIEW_PREP.md](INTERVIEW_PREP.md) giữ kiến thức nền và trace code. [CV_PROJECT.md](CV_PROJECT.md) có đúng bốn bullet tiếng Anh, tập trung vào consistency, retry, ownership và kiểm thử.

## Giới hạn chưa xác minh ngoài máy local

Chưa deploy lên Linux server thật, chưa cấp/gia hạn TLS thật, chưa kiểm tra firewall/DNS từ internet, chưa chạy GitHub Actions trên commit local mới, chưa benchmark/stress test hoặc đo coverage. Nginx syntax check và Docker Linux containers trên Docker Desktop không chứng minh các bước vận hành trên server thật đã hoàn thành.
