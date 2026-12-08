# Rà soát tổ chức repository

## Tên và phạm vi

Giữ tên repository `order-management-api`, Maven artifact và Java package hiện tại để không phá đường dẫn, công cụ và lịch sử. **TechNest** là tên hiển thị của website trong README và giao diện. Dự án vẫn là một Spring Boot monolith và một React application; không cần chia thành nhiều service để phục vụ portfolio Fresher.

## Backend

Giữ các package theo nghiệp vụ: `product`, `order`, `customer`, `auth`, `security`, reporting và các phần dùng chung. Controller nhận DTO có validation, service thực thi quyền và transaction, repository thực hiện truy vấn. JPA và JDBC cùng dùng PostgreSQL và transaction manager hiện tại.

Không đổi tên Product thành SKU: Product là mẫu hàng, `ProductVariant` là SKU sở hữu giá và tồn kho. Đổi hai khái niệm này thành một sẽ làm sai mô hình. Không đổi tên hay sửa các migration đã áp dụng; V14–V18 tiếp nối V1–V13.

## Frontend

- `main.tsx`: khởi tạo React và các provider.
- `App.tsx`: routes, layout chung, layout ADMIN và route guards.
- `pages/`: catalog, chi tiết sản phẩm, authentication và các trang đơn hàng dùng chung theo quyền.
- `pages/customer/`: tài khoản/địa chỉ, giỏ hàng và checkout.
- `pages/admin/`: danh mục, danh sách/chỉnh sửa sản phẩm, inventory và báo cáo.
- `api.ts`, `auth.tsx`, `types.ts`, `ui.tsx`, `i18n.ts`: các phần dùng chung có trách nhiệm rõ ràng.

Tách bốn file gom nhiều trang thành 13 file theo trang, giữ helper chỉ dùng một nơi bên cạnh trang đó. Không thêm tầng service frontend, Redux hay component framework. Đây là thay đổi tổ chức; URL, API, ownership và business rules được giữ nguyên.

## Tài liệu và kiểm thử

README là điểm bắt đầu. `WEBSITE_IMPLEMENTATION.md` ghi bằng chứng kiểm thử; `WEBSITE_INTERVIEW_PREP.md` giải thích implementation hiện tại bằng tiếng Việt. Tài liệu API cũ được đánh dấu lịch sử. Các script triển khai/demo vẫn nằm trong `scripts/`; cấu hình hạ tầng mẫu nằm trong `deploy/`.

Refactor frontend cần qua Prettier, ESLint, Vitest, TypeScript/build và Playwright trên stack PostgreSQL/API/Nginx thật. Kết quả backend chỉ được dùng lại khi không thay đổi Java hoặc migration. Không suy ra khả năng triển khai public từ việc chạy thành công Docker local; các giới hạn bảo mật được ghi riêng trong `SECURITY_REVIEW.md`.
