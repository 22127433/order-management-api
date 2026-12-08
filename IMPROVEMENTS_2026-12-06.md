# Báo cáo hoàn thiện portfolio — 06/12/2026

## Phạm vi và kết quả

Giữ một Spring Boot monolith và một PostgreSQL database, không đổi order lifecycle hay thêm hạ tầng phân tán. Source hiện có 91 file Java chính, 50 file Java test/support; lượt full suite chạy 46 test class.

| Nhóm | Thay đổi và căn cứ |
| --- | --- |
| CI và bằng chứng | [pom.xml](pom.xml) tạo JaCoCo report; full integration profile có gate 90% line/80% branch. [Workflow](.github/workflows/ci.yml) lưu report đã loại properties/logs/exception text trong 14 ngày; dependency review áp dụng cho PR. Hai Python regression tests kiểm tra exporter. |
| Chống auth abuse cơ bản | [Nginx](deploy/nginx/order-management.conf) dùng TCP peer IP, login/register chung bucket, 429 + Retry-After. [Smoke test TLS](scripts/check-auth-rate-limit.py) kiểm tra burst, header giả, phục hồi và các route không bị ảnh hưởng. Không phải account lockout hoặc chống bot hoàn chỉnh. |
| Inventory retry | [IdempotentInventoryService](src/main/java/com/example/ordermanagement/inventory/IdempotentInventoryService.java) và [V12](src/main/resources/db/migration/V12__inventory_idempotency.sql) lưu receipt bền vững; restock/adjustment cùng key space per ADMIN, khác order keys. [InventoryIdempotencyIT](src/test/java/com/example/ordermanagement/integration/InventoryIdempotencyIT.java) quan sát unique-key waiter, commit/rollback, retry và authorization. |
| Metadata concurrency | [V13](src/main/resources/db/migration/V13__product_metadata_revision.sql) khởi tạo revision 0 cho dữ liệu cũ. [ProductService.update](src/main/java/com/example/ordermanagement/product/ProductService.java) so token sau product lock; stock không tăng revision. [ProductMetadataRevisionIT](src/test/java/com/example/ordermanagement/integration/ProductMetadataRevisionIT.java) kiểm tra cạnh tranh, Order race, giá snapshot và rollback. |
| Đối soát chỉ đọc | [StockReconciliationRepository](src/main/java/com/example/ordermanagement/inventory/StockReconciliationRepository.java) dùng window functions/aggregate trong một SQL snapshot. [Integration test](src/test/java/com/example/ordermanagement/integration/StockReconciliationIT.java) kiểm tra legacy, gap, mismatch, commit/rollback đồng thời và EXPLAIN trên 10.001 movement. Không tự sửa hoặc backfill. |
| Demo và trình bày | [demo.ps1](scripts/demo.ps1) xác minh các flow cũ cùng inventory retry, guarded metadata edit và reconciliation. [check-demo.ps1](scripts/check-demo.ps1) tạo stack/credentials riêng, chạy trên DB mới rồi DB có dữ liệu, tắt bootstrap và kiểm tra Swagger. [DEMO_GUIDE.md](DEMO_GUIDE.md) có kịch bản quay; chưa tạo/publish video. |
| Bảo trì dependencies | Cập nhật các bản tương thích sau OSV review ngày 6/12. Ba match của scanner là snapshot lịch sử; [SECURITY_REVIEW.md](SECURITY_REVIEW.md) đã bổ sung advisory chính thức, điều kiện áp dụng và kế hoạch nâng dependency. Không coi con số ba là kiểm toán đầy đủ. |

## Transaction và concurrency

Inventory coordinator claim `(user_id,key)` trong READ COMMITTED trước product lock. `INSERT ON CONFLICT DO NOTHING` cho contender chờ owner; SELECT riêng sau đó thấy receipt vừa commit. ProductService là bean khác, transaction REQUIRED tham gia outer transaction. Receipt, stock và movement commit/rollback cùng nhau; deferred trigger cấm commit receipt dở dang. Owner rollback thì contender có thể claim và thực hiện. Timeout trả 409 để retry cùng key/payload. Cả first success và replay trả 200 vì đây là API cập nhật; replay là snapshot cũ, không phải stock hiện tại. Không có lease takeover, cleanup receipt hoặc cam kết exactly-once toàn hệ thống.

Metadata dùng explicit revision riêng, không thêm JPA @Version cho mọi thay đổi Product. Token tùy chọn giữ tương thích client cũ; vì vậy chỉ guarded updates phát hiện stale intent. Hai guarded requests cùng revision có một winner dưới product lock. Lấy khóa vẫn theo quy tắc hiện có: existing order trước, rồi product ID tăng dần; inventory chỉ khóa một product.

Đối soát không khóa writer. PostgreSQL cung cấp snapshot nhất quán cho một SQL statement, nên stock và movement của transaction đang ghi được thấy cùng trước hoặc cùng sau commit. Không có opening entry thì báo INCOMPLETE_HISTORY nếu chưa thấy mismatch; không giả định legacy stock bắt đầu từ zero. Lịch sử bị DB admin sửa khéo hoặc mất một cặp delta có tổng zero có thể không phát hiện được.

## Kiểm chứng thực tế

Trên Windows, JDK 21 và Docker Desktop Linux containers, ngày 06/12/2026:

| Kiểm tra | Kết quả |
| --- | --- |
| `mvnw.cmd clean verify -Pintegration` | BUILD SUCCESS, **871 cases: 301 unit + 258 MVC + 312 PostgreSQL**; 0 failure/error/skip |
| JaCoCo full clean | **1086/1104 lines = 98,37%; 494/548 branches = 90,15%**, gate pass |
| Migration | Clean V1–V13 và từng baseline V1–V12 lên V13; giữ dữ liệu, receipts và lịch sử |
| OpenAPI | 26 operations / 22 paths; DTO, validation, permissions và response headers |
| Docker build | Thành công; **559 unit/MVC cases** pass trong builder |
| Production Compose | Pass non-root/read-only/private DB, V13, graceful idle stop, persistence và dump/restore |
| Nginx TLS smoke | Pass auth limit, JSON 429/Retry-After, shared allowance, spoof resistance, recovery và route restrictions |
| HTTP demo | Pass DB mới và DB đã có dữ liệu sau API recreation/bootstrap disable; mỗi keyboard cuối stock 22, 7 movements, CONSISTENT |
| Exporter | 2 Python tests pass; 46 sanitized XML reports tạo được |
| OSV | 138 package/version pairs → 26 matches trước vá; 141 pairs → **3 matches còn lại**, audit exit 1; không ghi là pass |

Full logs, XML và source hashes nằm ở `.cache/improvements-evidence.json`, `.cache/portfolio-improvements-full.log`, `target/surefire-reports`, `target/failsafe-reports`; không commit build/cache. Docker/demo evidence nằm ở `.cache/portfolio-improvements-docker.log`, `.cache/portfolio-improvements-production.log`, `.cache/portfolio-demo-check-final.log`, `.cache/auth-rate-limit-final.log`. CI tạo artifact mới cho từng run; kết quả local không tự chứng minh remote run pass.

Các lỗi trong quá trình kiểm chứng đã được sửa: thiếu import trong test mới; assertion OpenAPI còn kỳ vọng DTO ba trường; full-suite coverage gate không phù hợp khi chỉ chạy vài test (đã có override riêng cho focused run); PowerShell POST rỗng dùng form encoding gây 415; fixture Nginx kiểm tra port binding trước khi Docker sẵn sàng. Full clean cuối không dùng coverage override và không có class/coverage mismatch.

## Giới hạn và điểm nên nói rõ khi phỏng vấn

- Lần quét ngày 6/12 còn ba match Spring; đó không phải toàn bộ advisory. Đánh giá chính thức cập nhật và kế hoạch nâng framework nằm trong [SECURITY_REVIEW.md](SECURITY_REVIEW.md); chưa chứng minh mọi đường chạy đều không reachable và chưa cho phép public deploy.
- Guarded metadata là opt-in; client không gửi token vẫn có thể ghi đè metadata cũ. Receipt giữ vô hạn; retry trả snapshot ban đầu.
- Throttle chỉ có ở Nginx theo IP; API loopback trực tiếp không có rate limiter riêng. Chưa có revoke/refresh/password reset.
- Chưa deploy public, benchmark tải, image/OS vulnerability scan hoặc chứng minh zero downtime. Coverage không thay thế kiểm thử nghiệp vụ/concurrency.
- Đối soát không phải audit chống giả mạo hay công cụ sửa kho tự động. Search/large OFFSET và history dài vẫn cần đo theo workload thực tế.

## Câu hỏi ôn tập bổ sung

**Vì sao không dùng @Version chung cho Product?** Stock thay đổi thường xuyên; yêu cầu ở đây là phát hiện metadata edit cũ. Revision riêng kết hợp existing row lock giữ stock đúng mà không làm mọi lần mua hàng vô hiệu hóa token sửa tên/giá. [Product](src/main/java/com/example/ordermanagement/product/Product.java).

**Vì sao không catch unique violation rồi SELECT trong cùng transaction?** PostgreSQL transaction đã lỗi không tiếp tục query bình thường. ON CONFLICT giúp arbitration không làm transaction lỗi; SELECT mới dưới READ COMMITTED lấy snapshot mới sau khi chờ. [Inventory repository](src/main/java/com/example/ordermanagement/inventory/InventoryIdempotencyRepository.java).

**Vì sao thiếu INITIAL_STOCK không kết luận stock sai?** V4 không backfill dữ liệu cũ. Một chuỗi hậu migration có thể khớp current stock nhưng không đủ căn cứ xác minh opening balance, nên báo INCOMPLETE_HISTORY. [V4](src/main/resources/db/migration/V4__create_stock_movements.sql).

**Coverage cao có chứng minh hết race condition không?** Không. Coverage đo code/branch đã chạy; controlled lock tests chứng minh các interleaving cụ thể. Cả hai đều có giới hạn và không phải production benchmark. [Test strategy](README.md#testing).
