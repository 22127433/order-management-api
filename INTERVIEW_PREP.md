# Ôn phỏng vấn Fresher Java Backend — Order Management API

> B?i c?nh l?ch s?: ph?n API b?n d??i ???c vi?t tr??c ??t m? r?ng website ng?y 07/12/2026. C?c m? t? ?ch?a c? profile/refresh token/frontend?, s? b?ng, s? test v? quy?n h?y ??n trong ph?n c? kh?ng ??i di?n phi?n b?n m?i. ??c [WEBSITE_INTERVIEW_PREP.md](WEBSITE_INTERVIEW_PREP.md), [README](README.md) v? [b?ng ch?ng m?i](WEBSITE_IMPLEMENTATION.md) tr??c khi d?ng ?? ph?ng v?n.

Tài liệu được cập nhật theo source ngày **06/12/2026**, bao gồm Product Search, Order Lifecycle và Inventory Movement History. Mỗi chủ đề đi từ khái niệm, ví dụ đơn giản, đến câu trả lời ngắn khi phỏng vấn. Các liên kết trỏ tới file thật; tên method giúp tìm đúng vị trí. Phân biệt kiến thức chung với tính năng đã triển khai.

Project có CRUD/tìm kiếm/lọc/phân trang Product và vòng đời Order: CREATED → CONFIRMED → SHIPPED → DELIVERED hoặc CREATED → CANCELLED. Stock trừ khi tạo, chỉ hoàn khi hủy từ CREATED. POST tạo Order hỗ trợ Idempotency-Key lưu PostgreSQL; restock và adjustment cũng có key tùy chọn, scope riêng cho ADMIN qua V12. Đã có đăng ký/đăng nhập JWT, CUSTOMER/ADMIN và ownership của Order qua AppUser; chưa có thanh toán hoặc hồ sơ khách hàng riêng. Căn cứ bảo mật: [AuthService][authservice], [SecurityConfig][securityconfig], [V6][securityschema]. Căn cứ tính năng retry: [IdempotentOrderService][idemservice], [V5][idemschema]. CustomerOrder không phải entity Customer. Căn cứ: [ProductController][pc], [OrderController][oc], [OrderService][os], [OrderStatus][status], [pom.xml][pom].

Kiểm chứng full clean ngày **06/12/2026** có **871 lượt pass**: 301 unit, 258 MVC slice, 312 PostgreSQL integration; không failure/error/skip, trên 46 class. Coverage đo bằng JaCoCo là 98,37% line và 90,15% branch; số test không tự chứng minh coverage. Các phần nền tảng/test cũ bên dưới được bổ sung bởi [bản nâng cấp mới](IMPROVEMENTS_2026-12-06.md) và [đánh giá dependency](SECURITY_REVIEW.md). Bản ôn nhanh 25 câu nằm ở [INTERVIEW_QA.md](INTERVIEW_QA.md); bằng chứng/giới hạn ở [PORTFOLIO_REVIEW.md](PORTFOLIO_REVIEW.md). Mốc 593 lượt ngày21/11 là lịch sử. Xem [README — Testing](README.md#testing) và XML Surefire/Failsafe local. Mốc 339 lượt ngày 17/11 và 67 lượt trong [REVIEW.md][review] là lịch sử, không dùng thay kết quả mới. Không suy diễn số test thành coverage hay hiệu năng.

## Mục lục

1. [Kiến trúc](#phan-1)
2. [Database và JPA](#phan-2)
3. [Transaction và cạnh tranh tồn kho](#phan-3)
4. [REST API](#phan-4)
5. [Testing và giải thích từng test](#phan-5)
6. [Java Core từ code thật](#phan-6)
7. [Luyện phỏng vấn](#phan-7)
8. [Trace code](#phan-8)

<a id="phan-1"></a>

## Phần 1. Kiến trúc

### 1.1. Spring Boot hoạt động thế nào?

**Nền tảng:** Spring cung cấp hạ tầng quản lý đối tượng, web và truy cập dữ liệu. Spring Boot giúp khởi tạo ứng dụng Spring với cấu hình mặc định có điều kiện. Nó xem dependency trên classpath, cấu hình và bean đã khai báo để chọn auto-configuration; không phải thấy annotation là tự sinh toàn bộ nghiệp vụ. [Tài liệu auto-configuration](https://docs.spring.io/spring-boot/3.5/reference/using/auto-configuration.html).

**Trong project:** `main()` gọi `SpringApplication.run(...)`. `@SpringBootApplication` kết hợp vai trò cấu hình, component scanning và bật auto-configuration. Class chính ở package gốc nên các controller/service trong package con được phát hiện. Starter web cung cấp hạ tầng MVC/server nhúng; starter JPA và datasource PostgreSQL cung cấp hạ tầng persistence. Flyway chạy migration, còn Hibernate được cấu hình kiểm tra schema. Căn cứ: [OrderManagementApplication][app], [pom.xml][pom], [application.yml][config], [migration V1][schema].

**Ví dụ dễ nhớ:** Boot giống bộ khung căn bếp đã lắp điện, nước và bếp. Bạn vẫn phải viết công thức nấu ăn — ở đây là `OrderService.create()` và `cancel()`. Căn cứ: [OrderService][os].

**Trả lời ngắn:** “Spring Boot khởi tạo Spring ApplicationContext, phát hiện các bean và cấu hình hạ tầng dựa trên dependency cùng properties. Trong project, em dùng starter web, JPA và validation; nghiệp vụ đặt hàng vẫn do service của em xử lý.” [Code khởi động][app], [dependencies][pom].

### 1.2. IoC Container, Bean và Dependency Injection

**Nền tảng:** IoC là chuyển quyền điều phối việc tạo và nối các đối tượng cho framework. Container, thường tiếp cận qua `ApplicationContext`, quản lý các đối tượng gọi là bean. DI là cách container cấp những dependency mà một đối tượng cần. [Tài liệu IoC và bean](https://docs.spring.io/spring-framework/reference/6.2/core/beans/introduction.html).

**Ví dụ:** Controller cần service; service cần repository. Thay vì controller tự tạo một chuỗi `new ...`, Spring cung cấp đúng đối tượng đã được cấu hình. Trong project, `OrderController` nhận `OrderService`, còn `OrderService` nhận bốn repository (Order, Product, StockMovement, User) và CurrentUser; StockMovementRepository ghi journal cùng transaction, UserRepository/CurrentUser xác định owner. Repository implementation được Spring Data cung cấp qua proxy. Căn cứ: [OrderController — constructor][oc], [OrderService — constructor][os], [OrderRepository][or].

**Điểm dễ nhầm:** `Product` có `@Entity` nhưng không vì vậy trở thành Spring Bean. Các instance sản phẩm do nghiệp vụ/JPA tạo và có thể được persistence context quản lý. Singleton bean của Spring cũng không đồng nghĩa mọi request dùng chung một transaction; service hiện tại không lưu dữ liệu riêng của request vào field. Căn cứ: [Product][product], [ProductService][ps], [OrderService][os].

**Trả lời ngắn:** “IoC Container quản lý bean; DI là việc cung cấp dependency cho bean. Em để Spring tạo controller và service, sau đó inject repository qua constructor. Entity được JPA quản lý theo cơ chế khác, không phải cứ có annotation là Spring Bean.” [Controller][oc], [service][os], [entity][product].

### 1.3. `@RestController`, `@Service`, `@Repository`

| Thành phần | Ý nghĩa | Ví dụ thật |
| --- | --- | --- |
| `@RestController` | Controller web có giá trị trả về được ghi ra HTTP body qua message converter; thường là JSON trong project | [ProductController][pc], [OrderController][oc] |
| `@Service` | Bean biểu diễn tầng nghiệp vụ; annotation này tự nó không mở transaction | [ProductService][ps], [OrderService][os] |
| `@Repository` | Stereotype cho tầng persistence; tham gia cơ chế dịch exception persistence khi được cấu hình | Các interface repository trong project **không ghi annotation này trực tiếp**; chúng mở rộng `JpaRepository` và được Spring Data đăng ký: [ProductRepository][pr], [OrderRepository][or] |

**Ví dụ:** Controller nhận “mua 2 sản phẩm”, service quyết định có đủ hàng không, repository truy cập bản ghi cần khóa. Không đặt toàn bộ logic tồn kho vào controller. Căn cứ: [OrderController.create][oc], [OrderService.create][os], [ProductRepository.findByIdForUpdate][pr].

**Trả lời ngắn:** “Controller chịu trách nhiệm HTTP, service chịu trách nhiệm nghiệp vụ, repository chịu trách nhiệm persistence. Repository của em là interface Spring Data nên không cần tự viết implementation hay gắn `@Repository` vào từng interface.” [Controller][oc], [service][os], [repository][pr].

### 1.4. Constructor Injection

**Nền tảng và ví dụ:** Một máy pha cà phê cần bộ phận cấp nước ngay khi được tạo. Constructor diễn đạt dependency bắt buộc đó. `OrderService(OrderRepository, ProductRepository, StockMovementRepository)` gán ba dependency vào field `final`; class không tự tạo repository. Với một constructor, Spring không yêu cầu thêm `@Autowired` trên constructor. Căn cứ: [OrderService][os], [ProductService][ps].

**Lợi ích trong code:** Nhìn constructor biết class cần gì; có thể đưa mock vào khi unit test; các dependency không bị thay đổi tùy tiện sau khởi tạo. `final` ở đây cố định tham chiếu, không tự làm mọi đối tượng trở thành thread-safe. Căn cứ: [OrderService][os], [OrderServiceTest — @InjectMocks][ost].

**Trả lời ngắn:** “Em dùng constructor injection vì dependency được khai báo rõ và dễ test. Controller/service chỉ giữ tham chiếu final đến cộng tác viên, không tự new repository. Khi unit test, Mockito có thể cấp repository mock vào constructor.” [Service][os], [unit test][ost].

### 1.5. Một HTTP request đi qua những tầng nào?

```mermaid
sequenceDiagram
    participant C as Client
    participant M as Spring MVC
    participant CT as OrderController
    participant TX as Service proxy / Transaction
    participant S as OrderService
    participant R as Repository / Hibernate
    participant D as PostgreSQL
    C->>M: POST /api/orders + JSON
    M->>M: Deserialize DTO và validation
    M->>CT: create(request)
    CT->>TX: create(request)
    TX->>D: Bắt đầu transaction khi cần connection
    TX->>S: Gọi nghiệp vụ
    S->>R: Đọc và khóa Product
    R->>D: SELECT có row lock
    S->>R: Lưu Order và items
    R->>D: INSERT / UPDATE khi flush
    S-->>TX: OrderResponse
    TX->>D: Flush / commit hoặc rollback nếu lỗi
    TX-->>CT: Trả DTO sau khi hoàn tất transaction
    CT-->>M: 201 + Location + DTO
    M-->>C: JSON response
```

**Giải thích:** Server nhúng nhận HTTP; Spring MVC/DispatcherServlet tìm handler, message converter đọc JSON thành DTO, validation chạy trước nghiệp vụ. Controller gọi service bean qua proxy transaction. Repository/Hibernate làm việc với DB; DTO được serialize về JSON. Nếu lỗi, exception có thể được advice chuyển thành response. Các đối tượng MVC/proxy là hạ tầng framework, không phải các class tự viết trong repository. Căn cứ: [pom.xml — web/JPA][pom], [OrderController.create][oc], [OrderService.create][os], [repositories][pr], [GlobalExceptionHandler][advice].

**Chú ý:** Service target tạo được DTO chưa có nghĩa DB đã commit. Proxy còn phải flush/commit trước khi trả quyền điều khiển cho controller; commit thất bại thì controller không tiếp tục trả `201`. Đây là điều test rollback ở DB cần kiểm chứng. Căn cứ: [OrderController.create][oc], [OrderService.create][os], [OrderManagementIT.persistenceFailureRollsBackInventoryDeduction][it].

**Trả lời ngắn:** “Request đi qua Spring MVC để bind và validate DTO, vào controller, rồi service qua proxy transaction, repository và PostgreSQL. Sau khi transaction thành công, controller trả response DTO. Exception được advice chuyển sang mã HTTP phù hợp.” [Controller][oc], [service][os], [advice][advice].

### 1.6. Vì sao tách DTO và Entity?

**Nền tảng:** Entity mô hình hóa dữ liệu được persist; DTO mô hình hóa dữ liệu đi qua API. Hai mục đích không giống nhau. Ví dụ khách mua hàng chỉ gửi productId và quantity, không được tự gửi totalAmount để server tin theo. Căn cứ: [CreateOrderRequest][oreq], [CustomerOrder][order], [OrderService.create][os].

**Trong project:** `ProductRequest` chứa validation; `ProductResponse` chỉ chứa trường công khai. `OrderResponse.from()` chuyển danh sách entity item thành danh sách DTO. Điều này cũng tránh serialize trực tiếp quan hệ JPA, proxy LAZY hoặc vòng tham chiếu order–items. `open-in-view=false` giúp việc truy cập entity nằm trong service transaction. DTO không tự bảo đảm authorization. Căn cứ: [ProductRequest][preq], [ProductResponse][presp], [OrderResponse][oresp], [application.yml][config].

**Trả lời ngắn:** “DTO giúp API có contract riêng với persistence model. Request đơn hàng chỉ nhận ID và số lượng; giá và tổng tiền do server tính. Em trả DTO để kiểm soát dữ liệu công khai và tránh serialize trực tiếp quan hệ JPA.” [Request][oreq], [response mapping][oresp], [service][os].

<a id="phan-2"></a>

## Phần 2. Database và JPA

### 2.1. Entity, Table, Primary Key, Foreign Key

**Nền tảng:** Table là cấu trúc lưu dữ liệu trong DB; mỗi row là một bản ghi. Entity là đối tượng Java được ánh xạ tới dữ liệu đó. Primary key định danh duy nhất một row. Foreign key yêu cầu giá trị tham chiếu phải trỏ đến row hợp lệ ở bảng khác. Căn cứ minh họa: [Product][product], [OrderItem][item], [schema][schema].

**Ví dụ thật:** `Product` ánh xạ `products`; `CustomerOrder` ánh xạ `customer_orders`; `OrderItem` ánh xạ `order_items`. `id` dùng `@Id` và `GenerationType.IDENTITY`, khớp cột identity trong migration. `order_items.order_id` tham chiếu đơn; `product_id` tham chiếu sản phẩm. `id` dùng `Long` nên entity mới có thể có ID null trước khi được persist. Căn cứ: [Product][product], [CustomerOrder][order], [OrderItem][item], [migration V1][schema].

**Trả lời ngắn:** “Entity là mô hình Java được JPA ánh xạ vào table. ID là khóa chính; order_id và product_id là khóa ngoại của item. Em dùng identity do PostgreSQL sinh và foreign key để tránh item tham chiếu dữ liệu không tồn tại.” [Entities][item], [schema][schema].

### 2.2. `OneToMany` và `ManyToOne`

**Ví dụ:** Một hóa đơn có nhiều dòng; mỗi dòng thuộc đúng một hóa đơn. `CustomerOrder.items` là `@OneToMany`; `OrderItem.order` là `@ManyToOne`. Nhiều item ở các đơn khác nhau cũng có thể cùng trỏ về một Product. Căn cứ: [CustomerOrder.items][order], [OrderItem.order/product][item].

**Điểm cần nói chính xác:** Product hiện không khai báo collection các order item, nên quan hệ item → product là một chiều trong mô hình Java. Order ↔ items là hai chiều. Quan hệ “có nhiều” là association, không phải class Order kế thừa class Item. Căn cứ: [Product][product], [CustomerOrder][order], [OrderItem][item].

**Trả lời ngắn:** “Order và item là một-nhiều/hai chiều; item giữ tham chiếu về order. Item với Product là nhiều-một và hiện em chỉ ánh xạ chiều item sang Product. Em không cần ManyToMany vì bảng trung gian còn có quantity và giá snapshot.” [Mapping][order], [OrderItem][item].

### 2.3. `@JoinColumn`, `mappedBy`, cascade và orphan removal

| Khái niệm | Giải thích đơn giản | Trong project |
| --- | --- | --- |
| `@JoinColumn` | Cột FK dùng để lưu liên kết | `OrderItem.order` dùng `order_id`, `product` dùng `product_id`: [OrderItem][item] |
| Owning side | Phía mapping quyết định cập nhật FK | `OrderItem.order` sở hữu quan hệ order–item vì giữ JoinColumn: [OrderItem][item] |
| `mappedBy="order"` | Phía collection nói rằng thuộc tính Java `order` ở item quản lý liên kết; đây không phải tên bảng/cột SQL | [CustomerOrder.items][order] |
| `CascadeType.ALL` | Lan truyền các thao tác lifecycle như persist/remove từ order sang item; không phải cascade mọi field update theo suy đoán | [CustomerOrder.items][order] |
| `orphanRemoval=true` | Item bị loại khỏi quan hệ với parent có thể được xóa khi flush; API hiện không có thao tác sửa/xóa item riêng | [CustomerOrder][order], [OrderController][oc] |

`CustomerOrder.addItem()` vừa thêm item vào collection, vừa truyền `this` vào constructor `OrderItem`, vì vậy cả hai phía được thiết lập. Không có cascade từ item sang Product; hủy đơn chỉ đổi trạng thái và hoàn kho, không xóa item/product. DB `ON DELETE CASCADE` của order_id là cơ chế DB riêng với JPA cascade; `ON DELETE RESTRICT` của product_id bảo vệ lịch sử. Căn cứ: [CustomerOrder.addItem][order], [OrderItem constructor][item], [OrderService.cancel][os], [schema][schema].

**Trả lời ngắn:** “JoinColumn xác định FK; mappedBy trỏ tới tên field ở owning side. Em cascade từ Order xuống items để lưu aggregate cùng nhau, nhưng không cascade sang Product. Hủy đơn không phải xóa entity nên không kích hoạt xóa cascade.” [Mapping order][order], [mapping item][item], [cancel][os].

### 2.4. JPA, Hibernate và Spring Data JPA khác nhau thế nào?

**Nền tảng:** JPA/Jakarta Persistence là đặc tả API và quy tắc ORM; Hibernate là provider thực hiện đặc tả; Spring Data JPA cung cấp abstraction repository để giảm code persistence lặp lại. Ví dụ: JPA giống hợp đồng, Hibernate là bên thực hiện, Spring Data là lớp tiện ích sử dụng hợp đồng đó. [Tài liệu Hibernate](https://docs.hibernate.org/orm/6.6/userguide/html_single/#architecture), [Spring Data query methods](https://docs.spring.io/spring-data/jpa/reference/3.5/jpa/query-methods.html).

**Code thật:** Annotation entity được import từ `jakarta.persistence`; repository mở rộng `JpaRepository`; starter JPA mang hạ tầng Hibernate vào ứng dụng. Không có một class tự viết tên `ProductRepositoryImpl` trong source. Căn cứ: [Product][product], [ProductRepository][pr], [pom.xml][pom].

**Trả lời ngắn:** “JPA là specification, Hibernate là implementation ORM, còn Spring Data JPA tạo repository abstraction ở trên JPA. Trong project em viết entity bằng annotation Jakarta và interface JpaRepository; framework cung cấp implementation để chạy persistence.” [Entity][product], [repository][pr], [dependencies][pom].

### 2.5. Persistence Context, Dirty Checking và Flush

**Nền tảng:** Persistence context giống một vùng theo dõi entity đang được quản lý. Trong một context, cùng identity thường được biểu diễn bởi cùng managed instance. Entity đọc ra trong service transaction được theo dõi; entity vừa `new` ban đầu chưa được quản lý. Đây không phải cache dùng chung toàn hệ thống. Minh họa trong code: [ProductService.update][ps], [OrderService.create/cancel][os].

**Dirty checking:** Sau khi load Product, gọi `deductStock()` làm thay đổi state. Hibernate phát hiện thay đổi của managed entity và có thể sinh UPDATE khi flush; vì vậy create/cancel không cần gọi `productRepository.save()` cho từng sản phẩm đã load. Tương tự `order.cancel()` thay đổi managed order mà không cần gọi save lại. Căn cứ: [Product.deductStock/restoreStock][product], [OrderService][os], [CustomerOrder.cancel][order].

**Flush:** Là đồng bộ các thay đổi đang chờ thành SQL trong transaction, không phải commit. Flush có thể xảy ra trước commit hoặc trước một số query. Với IDENTITY, INSERT để lấy ID có thể xảy ra ngay trong persist/save, trước các UPDATE chờ flush. Vì vậy câu “SQL chỉ chạy ở cuối method” là sai. Căn cứ áp dụng: [entity IDENTITY][order], [OrderService.create][os], [test gây lỗi khi UPDATE stock sau INSERT][it]. Tham khảo ngắn: [Hibernate flushing](https://docs.hibernate.org/orm/6.6/userguide/html_single/#flushing).

**Ví dụ:** Đổi stock 10 → 8 trong Java là sửa managed state. Flush gửi UPDATE stock=8; commit mới chốt transaction. Nếu một SQL sau đó thất bại và transaction rollback, DB không giữ kết quả stock=8. Không nên tiếp tục dùng object đang giữ ngoài transaction để kết luận DB đã đổi; đọc lại DB mới xác nhận được. Căn cứ: [rollback integration tests][it].

**Trả lời ngắn:** “Persistence context theo dõi entity; dirty checking phát hiện state thay đổi để flush thành SQL. Flush chưa phải commit. Em dựa vào cơ chế này khi trừ/hoàn kho và dùng integration test đọc lại PostgreSQL để xác nhận commit hoặc rollback.” [OrderService][os], [integration test][it].

### 2.6. Repository thực hiện query thế nào?

Project có bốn kiểu dùng repository:

1. Method có sẵn từ `JpaRepository`: `findById`, `save`, `delete`. Spring Data điều phối tới JPA; không phải mọi method đều phân tích tên để tự tạo query. Căn cứ: [ProductService][ps], [ProductRepository][pr].
2. Derived query: `existsByProductId(id)` được phân tích theo property `product.id` của OrderItem để kiểm tra tham chiếu. Đây không phải SQL viết tay và không tải toàn bộ lịch sử chỉ để đếm ở Java. Căn cứ: [OrderItemRepository][oir], [ProductService.delete][ps].
3. JPQL khai báo bằng `@Query`: `select p from Product p where p.id = :id`. `Product` là tên entity, không phải tên table `products`. `@Param` bind dữ liệu; `@Lock` bổ sung yêu cầu khóa. `findByIdForUpdate` ở đây có query tường minh, không tự thêm khóa chỉ nhờ chữ `ForUpdate` trong tên. Căn cứ: [ProductRepository][pr], [OrderRepository][or].

4. Specification: ProductRepository mở rộng JpaSpecificationExecutor. ProductSpecifications tạo điều kiện tên/giá/stock bằng Criteria API, service gọi findAll(specification, pageable) để database lọc rồi phân trang. Không lọc toàn bộ danh sách trong Java. Căn cứ: [ProductRepository][pr], [ProductSpecifications][specifications], [ProductService.findAll][ps].

**Trả lời ngắn:** “Em dùng CRUD method có sẵn, derived query existsByProductId và JPQL cho query khóa. Hibernate chuyển query về SQL phù hợp PostgreSQL. Lock đến từ annotation @Lock, không đến từ cách em đặt tên method.” [Repositories][pr], [exists query][oir].

### 2.7. Pagination hoạt động ra sao?

**Nền tảng và ví dụ:** Thay vì lấy 10.000 sản phẩm rồi cắt List, client yêu cầu một trang. `page=2,size=10` nghĩa là trang thứ ba, offset khái niệm là `2 × 10 = 20`, lấy tối đa 10 row. Đây là offset pagination, không phải cursor pagination. Căn cứ: [ProductController.findAll][pc], [ProductService.findAll][ps].

ProductSearchQuery kiểm tra filter, page/size và whitelist sort rồi tạo PageRequest; mặc định id tăng dần, sort trường khác có id làm tiêu chí phụ. Service truyền Specification và Pageable vào repository, map trang trả về sang DTO và PageResponse. Count query đếm kết quả đã lọc khi cần; không khẳng định mọi request luôn có hai SQL. Size 1–100; offset phải nằm trong giới hạn int của JPA. Căn cứ: [ProductSearchQuery][searchquery], [ProductService.findAll][ps], [PageResponse][page], [ProductSearchIT][searchit].

**Trả lời ngắn:** “Em phân trang tại database bằng Pageable, page bắt đầu từ 0 và size tối đa 100. Kết quả Page được map sang DTO cùng metadata. Sort theo ID giúp thứ tự ổn định, nhưng khi dữ liệu thay đổi giữa các request thì offset pagination vẫn có giới hạn.” [Service][ps], [DTO phân trang][page].

### 2.8. LAZY, transaction và dữ liệu snapshot

**Ví dụ:** Mở danh sách đơn chưa chắc cần tải mọi item. LAZY trì hoãn việc tải quan hệ đến khi cần; nó không có nghĩa quan hệ không tồn tại. OrderItem dùng LAZY cho cả order/product; OneToMany items mặc định LAZY. `OrderResponse.from()` chạy trong service transaction nên có thể đọc items an toàn. Không cần load tên Product để trả productId; truy cập ID của proxy thường không cần initialize toàn bộ entity. Căn cứ: [OrderItem][item], [CustomerOrder][order], [OrderService.getById][os], [OrderResponse.from][oresp].

**Trả lời ngắn:** “Em dùng LAZY và tắt open-in-view. Service đọc entity và map sang DTO khi persistence context còn hoạt động. Cách này kiểm soát ranh giới dữ liệu; nếu sau này thêm danh sách nhiều đơn thì em sẽ kiểm tra N+1 thay vì mặc định chuyển mọi quan hệ sang EAGER.” [Mapping][item], [config][config], [mapping DTO][oresp].

<a id="phan-3"></a>

## Phần 3. Transaction và cạnh tranh tồn kho

### 3.1. `@Transactional` là gì?

**Nền tảng:** Transaction gom các thao tác DB thành một đơn vị công việc. Có thể nhớ ACID: atomicity là cùng thành công/thất bại; consistency bảo toàn ràng buộc; isolation điều khiển tương tác giữa transaction; durability giữ dữ liệu đã commit. Transaction không có nghĩa “mọi request tự chạy lần lượt”. Ví dụ liên quan: [OrderService.create][os], [ràng buộc DB][schema].

**Trong code:** `@Transactional` là annotation của Spring. Cơ chế mặc định dùng proxy quanh bean; interceptor mở hoặc tham gia transaction, gọi target, rồi commit/rollback. Propagation mặc định REQUIRED: có transaction phù hợp thì tham gia, chưa có thì tạo. Method create/cancel ghi đè mặc định `readOnly=true` đặt trên class. `readOnly` là gợi ý tối ưu, không phải cơ chế authorization hoặc lời bảo đảm DB tuyệt đối cấm mọi write. Căn cứ: [OrderService][os], [ProductService][ps]. Tham khảo: [Spring transaction annotations](https://docs.spring.io/spring-framework/reference/6.2/data-access/transaction/declarative/annotations.html).

**Bẫy self-invocation:** `this.create(...)` từ bên trong cùng object thường không đi qua proxy, nên annotation trên method được gọi không tạo một interception mới. Project gọi service từ controller; `lockProducts()` là private helper nằm trong transaction đã mở, không cần một transaction riêng. Căn cứ: [OrderController][oc], [OrderService.lockProducts][os].

**Trả lời ngắn:** “@Transactional khai báo ranh giới giao dịch do Spring quản lý qua proxy. Em đặt tại service vì một nghiệp vụ gọi nhiều repository. create và cancel dùng transaction ghi, còn các method đọc thừa hưởng readOnly ở class.” [Service][os], [controller gọi bean][oc].

### 3.2. Vì sao tạo Order cần transaction?

**Ví dụ:** Mua hai món A và B, nếu trừ kho A thành công nhưng lưu đơn thất bại thì mất tồn kho mà không có đơn. Ngược lại, lưu đơn mà không trừ kho cũng sai. Order, các item và thay đổi stock phải được chốt cùng nhau. Căn cứ: [OrderService.create][os], [CustomerOrder.addItem][order], [Product.deductStock][product].

**Trong code:** Sau khi kiểm tra input, service khóa sản phẩm, kiểm tra toàn bộ số lượng, tạo order, trừ kho và thêm item, rồi lưu order theo cascade. Những entity Product đã load được dirty checking; không có commit riêng cho từng sản phẩm. Căn cứ: [OrderService.create][os], [CustomerOrder.items cascade][order].

**Trả lời ngắn:** “Tạo Order là một nghiệp vụ gồm nhiều write: đơn, item và tồn kho. Transaction bảo đảm lỗi ở bất kỳ write nào cũng không để lại đơn hoặc stock dở dang. Em có test PostgreSQL chủ động gây lỗi UPDATE tồn kho để kiểm tra điều đó.” [Service][os], [rollback test][it].

### 3.3. Lỗi được rollback như thế nào?

**Nền tảng:** Trong cấu hình mặc định Spring đang dùng, exception không bị nuốt và đi qua transaction interceptor sẽ được xét rule rollback. `RuntimeException` và `Error` mặc định gây rollback; checked exception không mặc định giống vậy, có thể cấu hình `rollbackFor` khi cần. Project chưa thêm rule rollback tùy chỉnh. [Tài liệu rollback Spring](https://docs.spring.io/spring-framework/reference/6.2/data-access/transaction/declarative/rolling-back.html), [annotation hiện tại][os].

`ConflictException`, `BadRequestException`, `ResourceNotFoundException` đều là runtime exception. Lỗi SQL được Spring dịch, chẳng hạn thành `DataIntegrityViolationException`, cũng có thể làm transaction thất bại tại flush/commit. Advice chạy ở tầng HTTP để đổi exception thành response; nó không tự thực hiện rollback và không nằm giữa các bước để tự bù stock. Căn cứ: [ConflictException][conflict], [BadRequestException][bad], [ResourceNotFoundException][notfound], [GlobalExceptionHandler][advice], [integration test][it].

**Phân biệt hai tình huống:** Thiếu hàng ở sản phẩm thứ hai được phát hiện trước vòng trừ kho nên không có thay đổi stock để “hoàn tác” trong code hiện tại. Test trigger SQL mới kiểm tra rollback sau khi INSERT đơn/items đã xảy ra. Rollback DB cũng không đặt lại sequence ID như chưa từng cấp và không tự hoàn tác email/API ngoài DB; project không có gửi email/thanh toán. Căn cứ: [OrderService.create — hai vòng kiểm tra/mutate][os], [IDENTITY trong schema][schema], [test persistenceFailureRollsBackInventoryDeduction][it].

**Trả lời ngắn:** “Runtime exception thoát ra qua Spring proxy làm transaction rollback theo rule mặc định. Em không catch rồi bỏ qua lỗi trong service. Thiếu hàng được chặn trước khi mutate; ngoài ra test SQL failure chứng minh các write đã thực hiện cũng bị rollback.” [Service][os], [exception][conflict], [test DB][it].

### 3.4. Lost Update có thể xảy ra không?

**Nền tảng:** Lost update là một lần ghi đè mất kết quả của lần ghi khác. Ví dụ stock=10, A và B cùng đọc 10 rồi cùng ghi 9 sau khi mua 1; thực tế bán 2 nhưng stock còn 9. Chỉ thêm transaction chưa chắc loại bỏ lỗi đọc–sửa–ghi này. Đây là ví dụ giả định khi bỏ khóa, không phải kết quả đã quan sát thấy ở API hiện tại. Điểm bảo vệ thực tế: [ProductRepository.findByIdForUpdate][pr], [OrderService.create][os].

**Trong project:** Create/cancel/restock và metadata PUT cùng lấy product write lock. UpdateProductRequest không có stockQuantity; entity updateMetadata chỉ sửa name/description/price và giữ stock/active. Client gửi stock bị400 thay vì guard so sánh stock409 trước đây. Lock vẫn cần để đọc state mới nhất trước Hibernate flush; V13 có expectedMetadataRevision tùy chọn, kiểm tra sau lock; không gửi token vẫn là unconditional edit. Đây là revision riêng cho metadata, không phải @Version/If-Match của toàn bộ Product. Căn cứ: [ProductService.update][ps], [UpdateProductRequest][updaterequest], [Product.updateMetadata][product], [OrderManagementIT][it].

**Trả lời ngắn:** “Transaction không tự ngăn lost update. Em khóa product trước khi mua, hủy hoặc restock; ghi movement cùng transaction. PUT dùng UpdateProductRequest chỉ có metadata, không nhận stock; service vẫn lấy product lock trước khi sửa. Em dùng expectedMetadataRevision để phát hiện stale edit khi client gửi token; stock không tăng token này. Client cũ không gửi vẫn có thể ghi đè metadata.” [ProductService][ps], [OrderService][os], [StockMovement][movement].

### 3.5. `PESSIMISTIC_WRITE` hoạt động thế nào?

**Nền tảng và ví dụ:** Giống lấy quyền sửa một dòng sổ kho trước khi kiểm tra và cập nhật. DB giữ khóa xung đột đến khi transaction kết thúc. Transaction khác muốn lấy write lock xung đột trên cùng row sẽ đợi hoặc gặp timeout. SELECT thông thường theo MVCC không nhất thiết bị chặn; không nên nói khóa này chặn tất cả mọi người đọc. [PostgreSQL row locking](https://www.postgresql.org/docs/17/explicit-locking.html#LOCKING-ROWS).

**Trong project:** `@Lock(LockModeType.PESSIMISTIC_WRITE)` đi cùng JPQL của ProductRepository và OrderRepository. Hibernate chọn SQL theo dialect; có thể thấy dạng `FOR NO KEY UPDATE` trên PostgreSQL, không nên học thuộc rằng chuỗi SQL luôn đúng là `FOR UPDATE`. Connection init đặt `lock_timeout='5s'`; advice xử lý lock conflict thành 409. Căn cứ: [ProductRepository][pr], [OrderRepository][or], [application.yml][config], [GlobalExceptionHandler.handleLockConflict][advice].

**Trả lời ngắn:** “Em dùng pessimistic write lock tại DB để khóa bản ghi trước khi kiểm tra stock. Khóa giữ đến khi transaction kết thúc; request ghi xung đột phải chờ. Đây là khóa database, không phải synchronized trong một JVM.” [Repository][pr], [transaction service][os].

### 3.6. Nếu hai người cùng mua sản phẩm cuối cùng?

| Bước | Request A | Request B |
| --- | --- | --- |
| 1 | Lấy write lock khi stock=1 | Muốn cùng khóa nên phải chờ |
| 2 | Kiểm tra đủ hàng, trừ về 0, lưu đơn | Chưa được đi tiếp qua query khóa |
| 3 | Commit, giải phóng khóa | Lấy khóa, đọc stock đã commit là 0 |
| 4 | Nhận thành công | `ensureStockAvailable(1)` ném ConflictException → 409 |

Đây là kịch bản A commit và B chưa vượt lock timeout; nếu A rollback thì B có thể mua thành công, nếu B timeout thì nhận lock conflict. Test hiện tại giữ transaction A, quan sát B thực sự chờ khóa rồi cho A commit, sau đó kiểm tra chỉ một đơn và stock=0. Căn cứ: [OrderService.create][os], [Product.ensureStockAvailable][product], [OrderManagementIT.concurrentOrdersCannotOversellLastUnit][it].

**Trả lời ngắn:** “Người lấy khóa trước kiểm tra stock và giữ khóa đến commit. Người sau phải đọc lại state sau khi được cấp khóa; nếu hàng đã hết thì nhận 409. Em có integration test dùng PostgreSQL và quan sát trạng thái chờ khóa, thay vì chỉ mock repository.” [Lock query][pr], [test concurrency][it].

### 3.7. Vì sao khóa theo thứ tự nhất quán?

**Ví dụ:** A giữ sản phẩm 1, chờ 2; B giữ 2, chờ 1 — tạo vòng chờ deadlock. Nếu cả hai đều khóa 1 rồi 2 thì tránh được kiểu vòng chờ này. Điều đó giảm nguy cơ deadlock cho các luồng hiện tại, không chứng minh mọi kiểu deadlock trong hệ thống đều bất khả thi. Căn cứ: [OrderService.lockProducts][os], [PostgreSQL deadlocks](https://www.postgresql.org/docs/17/explicit-locking.html#LOCKING-DEADLOCKS).

`TreeMap<Long,Integer>` sắp key tăng dần, `lockProducts()` duyệt theo thứ tự đó. `cancel()` khóa order trước rồi khóa product theo cùng quy tắc. Helper `lockProducts(Map<...>)` không tự sort mọi Map bất kỳ; tính đúng hiện tại dựa vào các caller đều truyền TreeMap. Căn cứ: [OrderService.create/cancel/lockProducts][os].

**Trả lời ngắn:** “Em sắp ID tăng dần bằng TreeMap trước khi lấy lock. Hai đơn gửi sản phẩm theo thứ tự trái ngược vẫn lấy khóa theo cùng một thứ tự, giảm deadlock do vòng chờ. Test reversed-items kiểm tra một tình huống cụ thể, không phải bằng chứng toán học không còn deadlock.” [Service][os], [concurrentOrdersWithReversedItemsFinishWithoutDeadlock][it].

### 3.8. State machine và transaction đổi trạng thái

**Nền tảng:** State là tình trạng hiện tại; transition là thao tác được phép đưa sang trạng thái khác. Ví dụ kiện hàng chưa bàn giao không thể báo giao thành công. Enum liệt kê giá trị hợp lệ; rule transition còn cần kiểm tra cặp trạng thái, không chỉ kiểm tra enum có tồn tại. Căn cứ: [OrderStatus.canTransitionTo][status], [CustomerOrder.ensureTransitionAllowed][order].

| Trước | Thao tác | Sau | Stock |
| --- | --- | --- | --- |
| CREATED | confirm | CONFIRMED | Giữ nguyên lượng đã trừ khi create |
| CONFIRMED | ship | SHIPPED | Giữ nguyên |
| SHIPPED | deliver | DELIVERED | Giữ nguyên |
| CREATED | cancel | CANCELLED | Hoàn quantity một lần |

CANCELLED và DELIVERED kết thúc luồng; mọi cặp khác, kể cả lặp cùng trạng thái hoặc SHIPPED → CREATED, đều không hợp lệ. API không có setter trạng thái tùy ý. Rule nằm ở OrderStatus và được CustomerOrder gọi trước khi sửa state. Căn cứ: [enum][status], [CustomerOrder.confirm/ship/deliver/cancel][order], [controller][oc], [ma trận 25 cặp][statustest].

**Transaction:** confirm, ship, deliver, cancel là public method có @Transactional ghi. Controller gọi service bean nên Spring proxy mở transaction; helper private findForUpdate không tự mở giao dịch mà chạy bên trong giao dịch đó. Helper lấy PESSIMISTIC_WRITE trên order rồi domain kiểm tra trạng thái. Dirty checking/flush ghi status; lỗi runtime/persistence làm rollback. Ba hành động fulfillment không gọi productRepository. Cancel khóa order, kiểm tra CREATED, rồi khóa products theo ID tăng dần; create khóa products theo ID rồi INSERT order mới, không quay lại khóa một order đã có. Căn cứ: [OrderService][os], [OrderRepository.findByIdForUpdate][or], [unit verifyNoInteractions][ost], [failedLifecycleWriteRollsBackAndCanBeRetried][it].

**Ví dụ cạnh tranh:** Confirm giữ lock trước và commit thì cancel sau đọc CONFIRMED và nhận 409, stock vẫn đã trừ. Cancel commit trước thì confirm đọc CANCELLED và nhận 409, stock đã hoàn đúng một lần. Hai confirm trùng nhau chỉ một thành công. Confirm trước rồi ship chờ có thể cùng thành công vì sau khi lấy được lock, ship thấy CONFIRMED. Nếu ship chạy trước lúc CREATED thì nhận 409. Không suy ra hai request đồng thời luôn có đúng một success: phải xét chúng là cùng thao tác, hai nhánh cạnh tranh hay hai bước liên tiếp. Căn cứ: [concurrentConfirmAndCancelRespectTheCommittedWinner][it], [concurrentDuplicateLifecycleActionsHaveOneSuccessAndOneConflict][it], [concurrentAdjacentActionsCanBothSucceedInValidSerialOrder][it]; nền tảng [READ COMMITTED PostgreSQL](https://www.postgresql.org/docs/17/transaction-iso.html).

**Schema:** V3 thay CHECK constraint để nhận năm tên trạng thái, giữ nguyên VARCHAR và EnumType.STRING, không sửa V1/V2 hoặc đổi stock cũ. CHECK chỉ kiểm tra tập giá trị, không ngăn trực tiếp một UPDATE SQL từ DELIVERED về CREATED; ứng dụng bảo vệ transition qua domain/service. Căn cứ: [V3][schemalifecycle], [CustomerOrder][order], [lifecycleMigrationUpgradesV2WithoutChangingExistingOrdersOrInventory][it].

**Trả lời ngắn:** “Em định nghĩa bốn cạnh chuyển trạng thái trong enum, entity bảo vệ rule và service xử lý transaction/locking. Mỗi action khóa order trước khi đọc state. Confirm/ship/deliver không trừ thêm stock; cancel chỉ hoàn từ CREATED. PostgreSQL IT quan sát request chờ lock để kiểm tra duplicate, confirm–cancel và hai bước liền nhau; không dùng Mockito để kết luận khóa DB.” [OrderStatus][status], [OrderService][os], [OrderManagementIT][it].

### 3.9. Tồn kho và journal phải cùng transaction

**Nền tảng:** Stock là số hiện tại; movement là sự kiện giải thích số đó thay đổi thế nào. Ví dụ tồn 10, nhập 5 → 15, bán 3 → 12, hủy 3 → 15. Mỗi movement giữ delta, before/after riêng, không đọc lại stock hiện tại để giả làm snapshot cũ. Căn cứ: [StockMovement][movement], [commitsAllFourMovementTypesWithStockAndReferences][inventoryit].

ProductService.create ghi INITIAL_STOCK với before=0, delta=stock ban đầu, kể cả 0. OrderService.create khóa products theo ID, kiểm tra đủ tất cả, nhớ before, trừ stock/tạo item, persist order để có ID rồi INSERT ORDER_DEDUCTION cho mỗi product. Cancel khóa order, kiểm tra CREATED, khóa products theo ID, kiểm tra overflow cho tất cả rồi hoàn từng stock và INSERT ORDER_CANCELLATION. Restock khóa một product, đọc before, cộng quantity dương an toàn và INSERT MANUAL_RESTOCK có reason. Tất cả dùng cùng transaction/datasource; không REQUIRES_NEW, không writer bất đồng bộ. Căn cứ: [ProductService][ps], [OrderService][os], [StockMovementRepository][movementrepo].

**Vì sao không ghi journal sau commit?** Nếu stock đã commit mà INSERT journal thất bại, lịch sử bị mất. Nếu journal dùng transaction riêng và commit trước, rollback order có thể để lại sự kiện chưa xảy ra. Ở đây lỗi INSERT movement hoặc UPDATE stock đều thoát public transactional service, khiến cả giao dịch rollback. Test đa product còn làm movement thứ hai lỗi sau khi movement đầu đã INSERT để chứng minh không có lịch sử một phần. Căn cứ: [movementInsertFailureRollsBackStockProductAndOrder][inventoryit], [stockUpdateFailureRollsBackMovementInserts][inventoryit], [secondProductMovementFailureRollsBackEveryProductAndEarlierMovement][inventoryit].

**Thiết kế database:** product_id luôn có; reference_order_id chỉ có cho deduction/cancellation. FK ON DELETE RESTRICT giữ tham chiếu, không cascade xóa lịch sử. CHECK yêu cầu before/after không âm, before + delta = after bằng BIGINT để tránh overflow khi kiểm tra; sign/order/reason khớp type. Partial unique indexes giới hạn một INITIAL_STOCK/product và một deduction/cancellation/order/product/type. Index (product_id, created_at DESC, id DESC) phục vụ lịch sử theo product, tie ID và hai hướng thời gian. Đây là journal trong một DB, không Kafka hoặc microservices. Căn cứ: [V4][inventoryschema], [StockMovement][movement], [databaseRejectsUnbalancedWrongSignMissingReferenceAndDuplicateMovements][inventoryit].

**Contract hiện tại:** PUT nhận name/description/price và expectedMetadataRevision tùy chọn; gửi stockQuantity là unknown field và trả400, kể cả bằng stock hiện tại; dùng POST /api/products/{id}/restock với quantity và reason để nhập thêm. Từ V8, POST /api/products/{id}/adjust-stock cho ADMIN điều chỉnh delta âm/dương khác0, bắt buộc reason. DELETE bị từ chối khi có movement, kể cả opening stock0. Product legacy chưa có order/movement vẫn xóa được. Restock và adjustment thành công lặp lại sẽ thay đổi stock thêm lần nữa vì chưa hỗ trợ idempotency key; hỗ trợ này chỉ áp dụng cho tạo Order. Căn cứ: [ProductService.update/delete/restock/adjustStock][ps], [RestockRequest][restockrequest], [AdjustStockRequest][adjustrequest], [ProductController][pc], [V8][adjustschema].

**Không backfill:** V4 không tái dựng giao dịch cũ. Product legacy có thể bắt đầu lịch sử bằng cancellation hoặc deduction; before là số thực lúc thao tác. Không được lấy tổng delta làm stock tuyệt đối nếu thiếu opening entry. createdAt là thời gian tạo movement sau khi lấy stock lock, không phải commit timestamp. Entity @Immutable, không setter/API sửa/xóa; đây không phải ledger chống sửa bằng quyền SQL quản trị. Căn cứ: [StockMovement][movement], [V4][inventoryschema], [legacyOrdersCanCancelWithoutInventingPastMovements][inventoryit], [migrationAddsEmptyJournalWithoutBackfillingV3Data][inventoryit].

**Trả lời ngắn:** “Em coi stock và movement là hai phần của cùng một giao dịch. Service khóa product trước khi chụp before, thay đổi stock và ghi delta/snapshot; create/cancel còn cùng giao dịch với order. PostgreSQL IT gây lỗi ở hai phía và ở sản phẩm thứ hai để kiểm tra rollback. Journal chỉ bắt đầu từ V4, không giả lịch sử cũ; PUT/xóa product được siết để không bypass hoặc mất audit.” [ProductService][ps], [OrderService][os], [InventoryManagementIT][inventoryit].

<a id="phan-4"></a>

## Phần 4. REST API

### 4.1. GET, POST, PUT và DELETE

| Method | Nền tảng và ví dụ | Trong project |
| --- | --- | --- |
| GET | Đọc resource, không chủ đích thay đổi nghiệp vụ | `GET /api/products`, `/api/orders/{id}`: [controllers][pc], [order controller][oc] |
| POST | Tạo resource hoặc thực hiện một action; không mặc định idempotent | Create product/order và `POST /api/orders/{id}/cancel`: [controllers][oc], [products][pc] |
| PUT | Gửi state thay thế cho các trường editable theo contract resource | `PUT /api/products/{id}` nhận name/price, description tùy chọn; không nhận stock: [controller][pc], [UpdateProductRequest][updaterequest] |
| DELETE | Xóa resource nếu được phép; idempotent xét tác động, không bắt buộc các lần trả cùng status | Xóa sản phẩm chưa có lịch sử đơn; lần sau có thể 404: [ProductService.delete][ps] |

**Trả lời ngắn:** “Em dùng GET để đọc, POST để tạo đơn và thực hiện confirm/ship/deliver/cancel, PUT để thay các trường product, DELETE để xóa product chưa có tham chiếu. Các action đổi trạng thái trả DTO 200; sai trạng thái trả 409. Hủy không xóa order.” [ProductController][pc], [OrderController][oc], [OrderService][os].

### 4.2. HTTP status code

| Mã | Khi nào trong code? | Nguồn |
| --- | --- | --- |
| 201 | Tạo Product/Order thành công, có Location | [ProductController.create][pc], [OrderController.create][oc] |
| 200 | Đọc/cập nhật product, đọc order và action lifecycle hợp lệ | [Controllers][pc], [OrderController][oc] |
| 204 | Xóa Product thành công, không có body | [ProductController.delete][pc] |
| 400 | Input, JSON, quantity, ID, pagination hoặc duplicate product sai | [DTO][oreq], [OrderService.create][os], [advice][advice] |
| 404 | Không tìm thấy resource được yêu cầu | [ResourceNotFoundException][notfound], [advice][advice] |
| 409 | Chuyển trạng thái sai/lặp, thiếu hàng, xóa product có lịch sử, lock/DB conflict, overflow hoàn stock | [Product][product], [CustomerOrder][order], [ProductService][ps], [advice][advice] |
| 500 | Lỗi không dự kiến; message chung, log nội bộ giữ exception | [GlobalExceptionHandler.handleUnexpected][advice] |

**Trả lời ngắn:** “Em phân biệt lỗi request 400, resource không tồn tại 404 và xung đột với state hiện tại như thiếu stock là 409. Thành công tạo mới trả 201 và Location, còn xóa thành công trả 204. Lỗi bất ngờ trả 500 nhưng không đưa stack trace ra client.” [Controllers][pc], [advice][advice].

### 4.3. `@RequestBody`, `@PathVariable`, `@RequestParam`

**Nền tảng và ví dụ:** Body là nội dung thư, path định danh resource, query parameter là tùy chọn khi hỏi. Trong `POST /api/orders`, `@RequestBody` bind JSON vào CreateOrderRequest. Trong `/api/products/7`, `@PathVariable Long id` nhận 7. Trong `?page=0&size=20`, `@RequestParam` nhận tham số phân trang và giá trị mặc định. Căn cứ: [OrderController.create][oc], [ProductController.getById/findAll][pc].

**Trả lời ngắn:** “RequestBody dùng cho JSON payload, PathVariable lấy ID trong URL, RequestParam lấy query parameter như page/size. Spring chuyển kiểu; nếu client gửi ID không chuyển được sang Long thì request bị từ chối, không nên để xuống repository.” [ProductController][pc], [ApiControllerTest.invalidPaginationOrIdReturns400][webtest].

### 4.4. `@Valid` và Bean Validation

**Nền tảng:** Constraint như NotNull/Positive/Digits mô tả điều kiện hợp lệ; validation là bước kiểm tra các điều kiện đó. `@Valid` cho phép validate object và quan hệ lồng nhau ở điểm tích hợp MVC; tự thêm annotation vào DTO không có nghĩa mọi lệnh `new DTO(...)` trong Java đều được kiểm tra. Căn cứ: [ProductRequest][preq], [CreateOrderRequest][oreq], [controllers][oc].

**Trong code:** Order có `@NotEmpty`, `@Size(max=100)`, phần tử `@NotNull @Valid`, productId dương, quantity dương và tối đa một triệu. Product price dùng DecimalMin/Digits. Controller có `@Validated` cho constraint method parameter; advice xử lý ConstraintViolationException. Service create còn kiểm tra thủ công để bảo vệ cả caller ngoài MVC. JSON unknown field/fractional integer bị từ chối bởi Jackson config, không phải do `@Positive` tự làm việc đó. Căn cứ: [CreateOrderRequest][oreq], [ProductRequest][preq], [ProductController][pc], [OrderService.create][os], [config][config], [advice][advice].

**Trả lời ngắn:** “Em dùng Bean Validation ở DTO và @Valid tại controller, có @Valid cho item lồng nhau. Validation chặn quantity sai trước nghiệp vụ; tồn kho phải kiểm tra bằng dữ liệu DB trong transaction. Service vẫn kiểm tra input khi được gọi trực tiếp.” [DTO][oreq], [service][os], [tests][ost].

### 4.5. `@RestControllerAdvice`

**Nền tảng và ví dụ:** Thay vì mỗi controller tự viết cùng một try/catch, advice tập trung chuyển exception thành response. Trong project, ResourceNotFoundException → 404; ConflictException → 409; lỗi validation → 400; lỗi bất ngờ → 500. `ApiError` có timestamp, status, error, message, path và fieldErrors. Căn cứ: [GlobalExceptionHandler][advice], [ApiError][apierror].

Handler còn kế thừa ResponseEntityExceptionHandler và override xử lý lỗi MVC. Không phải mọi IllegalArgumentException đều được map thành 400; exception không thuộc handler cụ thể có thể đi vào nhánh 500. Giữ nguyên exception trong service là điều quan trọng để proxy còn xử lý rollback. Căn cứ: [GlobalExceptionHandler][advice], [Product.updateMetadata][product], [OrderService][os].

**Trả lời ngắn:** “Em dùng RestControllerAdvice để contract lỗi nhất quán và controller gọn. Advice chỉ ánh xạ lỗi HTTP; transaction rollback thuộc Spring transaction interceptor. Response 500 dùng thông báo chung, còn chi tiết lỗi được log phía server.” [Advice][advice], [service][os].

### 4.6. Authentication và Authorization — đã triển khai

**Nền tảng:** Authentication xác minh “bạn là ai”, chẳng hạn đăng nhập bằng tài khoản. Authorization quyết định “bạn được làm gì”, chẳng hạn chỉ chủ đơn được xem đơn hoặc admin được sửa catalog. JWT là một lựa chọn biểu diễn token, không đồng nghĩa với toàn bộ hai cơ chế này.

**Trong source hiện tại:** Resource Server xác minh JWT bằng Nimbus và kiểm tra user/role còn khớp PostgreSQL. SecurityFilterChain kiểm tra quyền HTTP; @PreAuthorize bảo vệ service. CUSTOMER đọc qua findByIdAndUserId, ADMIN được xem mọi đơn. Client không tự chọn ADMIN hoặc owner. Căn cứ: [SecurityConfig][securityconfig], [JwtConfig][jwtconfig], [OrderService][os], [OrderRepository][or].

**Trả lời ngắn:** “Authentication xác minh ai đang gọi bằng access token; authorization kiểm tra role và quyền trên resource. Em dùng BCrypt cho password, JWT qua thư viện Spring/Nimbus, và query theo cả order ID lẫn user ID để khách chỉ đọc đơn mình. Token hợp lệ không tự cho phép xem mọi đơn.” [AuthService][authservice], [SecurityConfig][securityconfig], [OrderService][os].

<a id="phan-5"></a>

## Phần 5. Testing và giải thích từng test

### 5.1. JUnit 5, Mockito và cách đọc một test

**JUnit 5** cung cấp hạ tầng để khai báo và chạy test: `@Test`, `@BeforeEach`, `@ParameterizedTest`, extension. **Mockito** tạo đối tượng thay thế dependency, quy định chúng trả gì/ném gì và kiểm tra tương tác. Những lệnh `assertThat(...)` trong project thuộc **AssertJ**, không phải Mockito và cũng không phải assertion API của JUnit. Căn cứ: [imports và annotations trong OrderServiceTest][ost], [dependencies test][pom].

**Ví dụ dễ hiểu:** Để kiểm tra thu ngân tính tiền, bạn có thể thay kho thật bằng một kho giả luôn báo “còn 10”. Test đó kiểm tra quyết định của thu ngân, chưa kiểm tra khóa cửa kho thật. `when(repository.findByIdForUpdate(...)).thenReturn(Optional.of(product))` chính là thiết lập dependency giả; từ `ForUpdate` trong mock không tạo bất kỳ khóa DB nào. Căn cứ: [OrderServiceTest.createsMultipleItemsUsingExactMoneyAndOrderedLocks][ost].

Một test thường có ba bước: **Arrange** tạo dữ liệu và stub dependency; **Act** gọi method; **Assert** kiểm tra kết quả/state/exception và các tương tác quan trọng. Với trường hợp đủ hàng, test có giá `0.10`, quantity 3 và giá `19.99`, quantity 2; gọi service; assert tổng `40.28`, stock còn 7/3 và thứ tự gọi khóa ID 1 rồi 2. Căn cứ: [test tạo đơn thành công][ost].

**Trả lời ngắn:** “JUnit tổ chức và chạy test, Mockito thay dependency để cô lập nghiệp vụ, AssertJ giúp viết assertion dễ đọc. Em dùng Arrange–Act–Assert và phân biệt việc kiểm tra tương tác với mock với việc kiểm chứng dữ liệu thật trong PostgreSQL.” [OrderServiceTest][ost], [OrderManagementIT][it].

### 5.2. `@Mock`, `@InjectMocks`, `@MockitoBean`

| Annotation/cơ chế | Ý nghĩa trong project | Điều không được suy ra |
| --- | --- | --- |
| `@Mock` | Tạo OrderRepository/ProductRepository mock | Không có PostgreSQL hoặc Hibernate query chạy: [OrderServiceTest][ost] |
| `@InjectMocks` | Tạo subject cần test và đưa mock vào; constructor hiện tại phù hợp để inject | Không mở Spring context, không tạo transaction proxy: [OrderServiceTest][ost] |
| `MockitoExtension` | Quản lý Mockito cho JUnit Jupiter | Không tương đương `@SpringBootTest`: [unit test][ost] |
| `@MockitoBean` | Thay service bean bằng mock trong Spring test context của MVC slice | HTTP test không đi vào service nghiệp vụ/DB thật: [ApiControllerTest][webtest] |
| `@Autowired` ở integration test | Lấy service/repository thực từ Spring context | Chỉ khi đọc cấu hình test mới biết dependency nào là thật; class IT này không khai báo repository mock: [OrderManagementIT][it] |

**Trả lời ngắn:** “@Mock tạo dependency giả; @InjectMocks tạo service cần kiểm thử và inject các mock. Đây là cơ chế Mockito, không phải Spring DI. Trong MVC test em thay service bằng @MockitoBean; trong integration test em inject service thật và kết nối PostgreSQL.” [Unit][ost], [MVC slice][webtest], [integration][it].

### 5.3. Unit Test và Integration Test

| Nhóm | Có Spring? | Có DB thật? | Chứng minh gì? |
| --- | --- | --- | --- |
| Service unit test | Không cần | Không | Logic nghiệp vụ, giá trị trả về, state của object Java, thứ tự tương tác mock: [OrderServiceTest][ost], [ProductServiceTest][pst] |
| Controller slice test | Có phần MVC | Không | Bind/serialize, validation, status/header, advice; service bị mock: [ApiControllerTest][webtest] |
| Integration test | Full context | PostgreSQL Testcontainers | Mapping/schema, SQL, transaction, locking, và HTTP pipeline qua MockMvc với backend thật: [OrderManagementIT][it] |

MockMvc không gửi HTTP qua một socket như trình duyệt/curl; nó gọi hạ tầng MVC trong test. Nhóm IT dùng MockMvc kiểm tra tích hợp controller/service/repository/DB nhưng không kiểm tra port, reverse proxy hoặc mạng triển khai. Riêng [AuthenticationAuthorizationIT][authit] và [ApiDocumentationIT][apidocit] khởi động embedded server ở random port và dùng TestRestTemplate qua HTTP thật để kiểm tra Swagger/OpenAPI/health; vẫn không kiểm tra reverse proxy production. Các test không dùng H2 để suy ra hành vi khóa PostgreSQL. Căn cứ: [annotations và container trong OrderManagementIT][it].

**Trả lời ngắn:** “Unit test nhanh và cô lập bằng mock, integration test kiểm tra các thành phần thật phối hợp. MockMvc slice của em có service mock; MockMvc trong IT dùng toàn bộ backend và PostgreSQL thật. Chỉ nhóm IT mới hỗ trợ kết luận về transaction và row lock.” [MVC test][webtest], [IT][it].

### 5.4. Đọc toàn bộ `OrderServiceTest`

Class dùng MockitoExtension, năm repository và CurrentUser mock, service được InjectMocks. Có **20 test method / 43 lượt**: quantity chạy 5 case, fulfillment hợp lệ 3 case, transition sai 15 case. Assert kiểm tra object/mocks, không query DB và không chứng minh transaction thật. Căn cứ: [OrderServiceTest][ost].

| Method | Dữ liệu → hành động → kiểm tra |
| --- | --- |
| [createsMultipleItemsUsingExactMoneyAndOrderedLocks][ost] | Product 1 giá 0.10/stock 10, Product 2 giá 19.99/stock 5; gửi ID 2 trước ID 1. Mock save gán orderId=10. Assert tổng 40.28, subtotal 0.30, state CREATED, createdAt tồn tại, stock 7/3 và repository được gọi khóa 1 rồi 2. **Chỉ chứng minh thứ tự call mock**, không chứng minh lock DB. |
| [insufficientStockDoesNotChangeOtherProducts][ost] | Món đầu đủ, món sau stock 1 nhưng mua 2. Assert ConflictException, cả hai stock không đổi và không save order. Đây là bằng chứng kiểm tra trước mutate trong Java, chưa là rollback DB. |
| [missingProductDoesNotChangeStock][ost] | Repository trả Product 1 nhưng Optional.empty cho Product 2. Assert ResourceNotFoundException, stock đầu giữ nguyên và không gọi orderRepository. |
| [rejectsDuplicateProductsBeforeAccessingDatabase][ost] | Cùng productId xuất hiện hai lần. Assert BadRequestException chứa Duplicate productId và không tương tác các repository liên quan. |
| [rejectsInvalidQuantityBeforeAccessingDatabase][ost] | 5 case: null, -1, 0, 1,000,001 và Integer.MAX_VALUE. Assert BadRequestException chứa quantity; không truy cập repository. Đây là test service guard, khác validation MVC. |
| [rejectsEmptyOrderBeforeAccessingDatabase][ost] | List items rỗng. Assert BadRequestException và không gọi repository, tránh tạo đơn không có item. |
| [cancelsAndRestoresEveryProductOnceInOrder][ost] | Order có hai item; stub order và product bị khóa. Cancel chuyển state CANCELLED, giữ tổng 31.00, stock về 10/10, gọi khóa order rồi product 1/2. Gọi cancel lần nữa phải ném conflict và stock vẫn 10/10. Chưa mô phỏng hai transaction thật. |
| [alreadyCancelledOrderDoesNotLockOrRestoreProducts][ost] | Order đã CANCELLED trước act. Assert conflict và không gọi productRepository, tức dừng trước hoàn kho. |
| [cancelRejectsStockOverflowBeforeRestoringAnyProduct][ost] | Một product có stock=Integer.MAX_VALUE cần hoàn thêm 1. Assert conflict, mọi stock còn nguyên và order vẫn CREATED. Xác nhận kiểm tra overflow trước vòng restore. |
| [missingOrderReturnsNotFoundForReadAndCancel][ost] | Cả query đọc thường và query khóa trả empty. Assert getById/cancel/confirm/ship/deliver đều ném ResourceNotFoundException. |
| [orderRetainsPriceSnapshotAfterProductPriceChanges][ost] | Thêm 3 item giá 9.99 vào order rồi đổi giá Product thành 100.00. Read DTO vẫn có unitPrice 9.99 và total 29.97. Không phải test round-trip PostgreSQL. |

Hai test ownership mới vẫn dùng mock: `customerReadUsesOwnershipQueryAndCannotFallBackToUnrestrictedLookup` kiểm tra findByIdAndUserId trả empty thì 404 và tuyệt đối không gọi findById; `customerCanReadItsOwnOrder` kiểm tra DTO owner đúng khi query khớp. Chúng không chứng minh SQL isolation; phần đó ở [AuthenticationAuthorizationIT][authit].

Các test lifecycle mới trong cùng class:

| Method | Dữ liệu → hành động → kiểm tra |
| --- | --- |
| [advancesLockedOrderWithoutChangingStockOrFinancialSnapshot][ost] | 3 cạnh fulfillment hợp lệ; assert status mới, stock và snapshot tiền/createdAt giữ nguyên, khóa order và không tương tác productRepository. |
| [invalidTransitionLeavesStatusAndStockUnchanged][ost] | 15 cạnh sai qua service; assert ConflictException, state/stock cũ, không gọi productRepository. Hủy CANCELLED đã có test riêng ở trên. |

Helper `product()` dùng `ReflectionTestUtils` gán ID vì không có DB sinh ID; helper `item()` và `request()` tạo DTO. Mock `save(...).thenAnswer(...)` mô phỏng ID cho order. Reflection này chỉ ở test, không phải cách production cấp primary key. Căn cứ: [helpers trong OrderServiceTest][ost], [Product IDENTITY][product].

### 5.5. Đọc toàn bộ `ProductServiceTest`

Có **19 test method / 21 lượt**, repository đều mock. Các test journal trong class chỉ kiểm tra object và lời gọi mock, không chứng minh SQL rollback. Căn cứ: [ProductServiceTest][pst].

| Method | Dữ liệu → hành động → kiểm tra |
| --- | --- |
| [createsProductAndReturnsDto][pst] | Request tên có khoảng trắng; mock save gán ID 1. Assert DTO có ID, tên đã strip thành Keyboard và giá 29.99. |
| [returnsStablePaginationMetadata][pst] | Stub PageImpl cho page 0/size 2/sort id với một product. Assert content, page, size, totalElements, last. Không kiểm tra SQL limit/count thật. |
| [updatesLockedProduct][pst] | Query khóa trả product cũ; update bằng request mới. Assert metadata mới, stock vẫn 1 và verify khóa; không ghi movement khi chỉ đổi metadata. Không chứng minh row lock được DB cấp. |
| [deletesUnusedProduct][pst] | Fixture legacy không có order hoặc movement. Delete gọi repository.delete(product); sản phẩm mới có opening movement sẽ bị từ chối xóa. Không thực sự xóa row DB. |
| [refusesDeletionOfProductWithOrderHistory][pst] | Stub có lịch sử đơn. Assert ConflictException và không gọi delete. |
| [missingProductFailsReadUpdateAndDelete][pst] | Query thường/khóa trả Optional.empty. Cả ba thao tác đọc, sửa, xóa đều ném ResourceNotFoundException. |

Test tìm kiếm bổ sung:

| Method | Dữ liệu → hành động → kiểm tra |
| --- | --- |
| [delegatesSearchAndSortedPaginationToRepository][pst] | Stub trang 1, size 2, price DESC rồi id ASC; verify gọi findAll(Specification, Pageable), metadata và DTO. Không chứng minh SQL filter đúng; phần đó được PostgreSQL IT kiểm tra. |

Helper `request()` cố ý dùng tên ` Keyboard ` để kiểm tra normalize; helper `product()` tạo dữ liệu cũ có ID. Căn cứ: [ProductServiceTest helpers][pst].

### 5.6. Đọc toàn bộ `ApiControllerTest`

Class @WebMvcTest giới hạn vào hai controller, dùng MockMvc và @MockitoBean cho service. Có **23 test method / 72 lượt**; service bị mock nên chỉ kết luận HTTP contract/binding/validation/advice. Căn cứ: [ApiControllerTest][webtest].

| Method | Request và điều được xác nhận |
| --- | --- |
| [createProductReturns201AndLocation][webtest] | POST product hợp lệ; stub DTO trả về. Assert 201, Location=/api/products/1, id và price. |
| [readUpdateAndListReturn200WithDto][webtest] | GET một product, PUT product, GET list; assert 200 và các trường DTO/metadata theo service stub. |
| [deleteReturns204WithoutBody][webtest] | Mock service delete không làm gì; assert status 204. Method này chỉ assert status; IT mới có thêm assert body rỗng. |
| [createOrderReturns201AndLocation][webtest] | POST hai đơn vị một product; assert 201, Location=/api/orders/10 và total 59.98 từ DTO mock. Không chứng minh công thức tính tiền vì service đã bị thay. |
| [readAndCancelOrderReturn200][webtest] | GET order và POST cancel; assert 200 cùng state CREATED/CANCELLED từ stub. |
| [invalidProductsReturn400][webtest] | 9 case: thiếu field, tên trắng, giá âm, quá số lẻ, quá chữ số nguyên, stock âm, stock phân số, unknown field, JSON hỏng. Assert 400/status/path và service không được gọi. |
| [invalidNestedOrderItemsReturn400][webtest] | 8 case: thiếu items, items rỗng, item null, quantity 0, quantity quá max, ID 0, quantity thiếu, quantity phân số. Assert 400 và không gọi orderService. |
| [beanValidationProvidesFieldErrors][webtest] | POST product `{}`; assert 400 và fieldErrors không rỗng. |
| [invalidPaginationOrIdReturns400][webtest] | 6 URL: page âm, size 0, size 101, product ID 0, order ID âm, product ID abc. Assert 400 và không gọi service. |
| [missingProductReturns404][webtest] | Service mock ném ResourceNotFoundException; assert 404, status trong body và timestamp. |
| [businessConflictReturns409][webtest] | Cancel service mock ném conflict đã hủy; assert 409 và message cụ thể. |
| [lockTimeoutReturns409][webtest] | Mock ném CannotAcquireLockException; assert 409 và message chung. **Không chứng minh PostgreSQL thực chờ đủ 5 giây**. |
| [foreignKeyConflictReturns409WithoutSqlDetails][webtest] | PUT service mock ném DataIntegrityViolationException; assert 409 và message chung, không trả message SQL của exception. Không tạo FK violation thật. |
| [unexpectedFailureReturns500WithoutInternalDetails][webtest] | Mock ném IllegalStateException chứa thông tin nội bộ. Assert 500, message chung và không có stackTrace trong JSON. Log ERROR trong test là lỗi cố ý. |

Các test tìm kiếm và lifecycle bổ sung trong cùng class:

| Method | Request và điều được xác nhận |
| --- | --- |
| [bindsSearchFiltersAndReturnsExistingPageShape][webtest] | Bind keyword/giá/stock/page/size/sort, verify query DTO và shape trang không đổi. |
| [bindsOutOfStockFilter][webtest] | Bind inStock=false, trả trang rỗng từ stub. |
| [invalidSearchQueriesReturn400BeforeServiceIsCalled][webtest] | 14 case kiểu dữ liệu, giá, sort và offset sai: 400, không gọi service. |
| [overlongKeywordReturns400][webtest] | Keyword 121 ký tự: 400 trước service. |
| [lifecycleActionsReturn200WithOrderDto][webtest] | 3 endpoint confirm/ship/deliver: trả status tương ứng trong OrderResponse 200. |
| [missingOrderForLifecycleActionReturns404][webtest] | 3 action có service ném not-found: HTTP 404. |
| [invalidLifecycleTransitionReturns409][webtest] | 3 action có business conflict: HTTP 409 và message. |
| [lifecycleLockConflictReturns409WithoutSqlDetails][webtest] | 3 action có mock lock failure: HTTP 409 chung, không phải test DB timeout thật. |
| [invalidLifecycleIdReturns400BeforeService][webtest] | 9 case ID 0/-1/abc trên ba endpoint: 400, không gọi service. |

Hai helper `product()` và `order()` tạo DTO response cố định. Test đang kiểm tra contract của tầng HTTP trước những outcome đã quy định, không chạy service implementation. Căn cứ: [ApiControllerTest helpers][webtest].

### 5.7. Đọc toàn bộ `OrderManagementIT`

Class dùng `@SpringBootTest`, `@AutoConfigureMockMvc`, `@Testcontainers`, không dùng repository mock. Container chạy `postgres:17-alpine`; `@DynamicPropertySource` cấp JDBC URL/user/password của container. `cleanDatabase()` chạy trước mỗi test, TRUNCATE các bảng **trong DB test cô lập**, không phải database Compose. Test không có annotation transaction bao cả test nên có thể kiểm tra commit/rollback của service sau khi method đã kết thúc. Có **19 test method / 40 lượt**. Căn cứ: [OrderManagementIT annotations, databaseProperties, cleanDatabase][it].

| Method | Chuẩn bị và thao tác | Chứng minh trong phạm vi nào? |
| --- | --- | --- |
| [concurrentOrdersCannotOversellLastUnit][it] | Stock=1. Giữ transaction mua đầu chưa commit; chạy request mua thứ hai; quan sát SQL đang chờ Lock trong pg_stat_activity; cho transaction đầu commit. | Một success, một conflict thiếu hàng, stock=0, đúng 1 order. Kiểm chứng tranh khóa DB cho tình huống này. |
| [concurrentCancellationRestoresStockOnlyOnce][it] | Stock ban đầu 10, order mua 3; giữ lần cancel đầu chưa commit, lần cancel sau chờ khóa customer_orders. | Một cancel thành công, một đã-cancel conflict; stock=10, status=CANCELLED. Kiểm chứng chống hoàn kho hai lần khi cạnh tranh. |
| [persistenceFailureRollsBackInventoryDeduction][it] | Tạo product stock 10; cài trigger từ chối UPDATE stock; gọi create mua 3; tháo trigger trong finally. | Runtime persistence exception; đọc lại stock=10, order/item count=0. INSERT order/items trước lỗi UPDATE không tồn tại sau rollback. |
| [failedCancellationRollsBackOrderStatusAndEveryStockChange][it] | Tạo order hai product, stock còn 8/7; cài trigger từ chối stock update rồi cancel. | Sau lỗi, order vẫn CREATED và stock 8/7; tháo trigger, cancel lại thành công và stock 10/10. Không khẳng định mọi UPDATE đã chạy trước khi trigger ném lỗi. |
| [insufficientStockOnSecondProductLeavesNoPartialOrder][it] | Product đầu đủ, product sau thiếu; gọi create nhiều món. | Conflict, stock 10/1 nguyên vẹn và không có order. Vì kiểm tra toàn bộ trước mutate, test này **không riêng mình chứng minh undo SQL đã thực thi**. |
| [preservesPricesAndProtectsOrderHistoryAfterCancellation][it] | Đặt 3 món giá 0.10; sửa giá hiện tại thành 99.99, đọc đơn, cancel và thử delete product. | Đọc từ DB vẫn có snapshot 0.10/tổng 0.30 và item ID; hoàn stock; FK/history được bảo vệ bằng logic delete conflict. |
| [duplicateProductsAndInsufficientStockHaveCorrectHttpStatuses][it] | Gửi HTTP duplicate IDs rồi quantity vượt stock đến backend thật. | 400/409, stock không đổi và không có order được tạo. |
| [concurrentOrdersWithReversedItemsFinishWithoutDeadlock][it] | Hai product stock 10; hai worker mua theo input ID ngược nhau qua latch khởi động. | Cả hai thành công, stock còn 8/8 trong lần chạy. Đây là regression scenario; không quan sát Lock như hai test overlap và không chứng minh mọi interleaving đều không deadlock. |
| [productCrudAndPaginationWorkThroughHttpAndPostgresql][it] | POST, GET, list, PUT rồi DELETE product qua MockMvc cùng DB thật. | 201/200/204, dữ liệu cập nhật tồn tại khi đọc lại, body delete rỗng, sau xóa các thao tác nhận 404. |
| [completeOrderLifecycleWorksThroughHttpAndPostgresql][it] | Tạo đơn hai món qua HTTP; đọc; thử xóa product có tham chiếu; hủy; hủy lần nữa. | Tổng 40.28, stock trừ/hoàn đúng, snapshot/subtotal, status và HTTP contract; xóa referenced product vẫn 409 sau cancel. |
| [missingResourcesAndInvalidQuantitiesHaveCorrectHttpStatuses][it] | Đọc/hủy order không tồn tại, đặt product thiếu, gửi quantity -1/0/1,000,001. | 404/400 cùng fieldErrors; order count=0 và stock=5. Validation tích hợp không làm thay đổi DB. |
| [largeMonetaryValuesRoundTripExactlyWithoutOverflow][it] | Giá 999999999999.99 mua 1,000,000 và giá 0.10 mua 3; đọc lại DTO và SQL tổng. | Giá trị 999999999999990000.30 giữ chính xác trong BigDecimal/NUMERIC; kiểm tra biên lớn đã chọn, không phải mọi miền giá trị có thể. |

Các scenario lifecycle bổ sung trong cùng class:

| Method | Chuẩn bị và thao tác | Chứng minh trong phạm vi nào? |
| --- | --- | --- |
| [fulfillmentLifecyclePersistsWithoutFurtherStockOrMoneyChanges][it] | Confirm → ship → deliver qua HTTP và DB thật. | State persist từng bước; stock không trừ thêm, snapshot tiền/items/createdAt không đổi. So với snapshot đã persist để tôn trọng độ chính xác microsecond PostgreSQL. |
| [invalidLifecycleActionReturns409AndLeavesDatabaseUnchanged][it] | 16 action sai, kể cả cancel trùng/terminal. | HTTP 409, đọc lại order và stock không đổi. |
| [concurrentDuplicateLifecycleActionsHaveOneSuccessAndOneConflict][it] | 3 case confirm/ship/deliver lặp đồng thời, quan sát chờ order lock. | Một success, một conflict, stock giữ nguyên. |
| [concurrentConfirmAndCancelRespectTheCommittedWinner][it] | 2 case chủ động cho confirm hoặc cancel giữ lock/commit trước. | Request còn lại chờ lock rồi 409; stock lần lượt 7 hoặc 10. |
| [concurrentAdjacentActionsCanBothSucceedInValidSerialOrder][it] | Confirm trước ship, hoặc ship trước deliver. | Request sau chờ lock rồi cùng success theo rule; không trừ thêm kho. |
| [failedLifecycleWriteRollsBackAndCanBeRetried][it] | 3 case trigger test từ chối UPDATE status, dọn trong finally. | Service proxy phát lỗi ở flush/commit; state trước giữ nguyên và retry thành công sau khi tháo trigger. |
| [lifecycleMigrationUpgradesV2WithoutChangingExistingOrdersOrInventory][it] | Schema test riêng migrate tới V2, seed CREATED/CANCELLED, rồi migrate V3. | Order/item/stock cũ giữ nguyên, chấp nhận CONFIRMED và vẫn từ chối giá trị PAID. Không dùng schema production. |

**Các helper cần hiểu để trả lời sâu:**

- `product()`/`request()` tạo fixture bằng service thật và DTO. `databaseProperties()` cung cấp connection tới container. Căn cứ: [OrderManagementIT][it].
- `rejectStockUpdates()` tạo function/trigger PostgreSQL ném SQLState 23514 khi cập nhật stock; `allowStockUpdates()` dọn trigger/function. Trigger này chỉ phục vụ test, **không có trong migration production**. Căn cứ: [IT helpers][it], [migration thật][schema].
- `overlapTransactions()` dùng TransactionTemplate ở worker đầu để giữ transaction lâu hơn thời gian service target thực thi, đợi latch rồi mới commit. Worker thứ hai gọi service qua bean thật. Không thể nhìn worker đầu một mình để kết luận annotation service đã tự mở transaction vì nó đã tham gia transaction ngoài. Căn cứ: [IT.overlapTransactions][it], [OrderService annotation][os].
- `waitForBlockedStatement()` poll `pg_stat_activity`, cần wait_event_type=Lock và query chứa tên bảng; không chỉ dựa vào “thread ngủ lâu”. `two.isDone()==false` xác nhận worker còn chờ trước khi mở latch. Căn cứ: [IT.waitForBlockedStatement][it].
- `raceTasks()`/`gated()` dùng CountDownLatch cho hai worker bắt đầu gần nhau trong test reversed-items. `await()` giới hạn chờ; khi bị interrupt thì khôi phục interrupt flag trước khi ném lỗi. Căn cứ: [IT helper methods][it].

### 5.8. Test nào thật sự chứng minh rollback/concurrency?

**Rollback SQL:** persistenceFailureRollsBackInventoryDeduction và failedCancellationRollsBackOrderStatusAndEveryStockChange kiểm tra nguyên tử của order/stock. failedLifecycleWriteRollsBackAndCanBeRetried gây lỗi UPDATE status cho cả ba action và đọc lại state sau rollback. Căn cứ: [OrderManagementIT][it].

**Chờ khóa thật:** Hai test overlap cũ kiểm tra overselling và cancel trùng; ba test lifecycle concurrency mới kiểm tra duplicate action, hai chiều confirm–cancel và adjacent actions. Tất cả dùng pg_stat_activity để xác nhận wait trước commit. Reversed-items chỉ là regression scenario; unit inOrder chỉ kiểm tra mock. Căn cứ: [OrderManagementIT][it], [OrderServiceTest][ost].

**Không suy diễn:** 871 lượt gồm 301 unit, 258 MVC slice và 312 PostgreSQL IT; không phải tất cả đều chứng minh database. Không có kết luận mọi interleaving đều không deadlock, 100% coverage hay throughput production. Căn cứ: [README Testing](README.md#testing), [OrderManagementIT][it], [AuthenticationAuthorizationIT][authit], [pom.xml][pom].

**Trả lời ngắn:** “Em có unit test cho quyết định nghiệp vụ, nhưng em không dùng mock để kết luận transaction đúng. Hai SQL-failure test kiểm tra rollback với PostgreSQL, và hai overlap test quan sát request thực sự chờ row lock. Đây là bằng chứng cho các kịch bản được test, không phải benchmark hay lời bảo đảm mọi tình huống.” [Integration test][it].

Lệnh chạy lại: `mvnw.cmd test` cho service/MVC test, `mvnw.cmd verify -Pintegration` cho cả PostgreSQL IT khi Docker hoạt động. Surefire chạy `*Test`, Failsafe profile integration chạy `*IT`; CI được cấu hình chạy cùng profile; kết quả local không thay cho việc xem kết quả GitHub Actions. Căn cứ: [pom.xml][pom], [workflow][ci].

### 5.9. Các test domain và tìm kiếm đã bổ sung

OrderStatusTest có một method acceptsOnlyTheFourBusinessTransitions với 25 cặp source/target: chỉ bốn cạnh được chấp nhận, bao gồm từ chối SHIPPED → CREATED và mọi cạnh ra khỏi hai state kết thúc. Đây là unit test thuần Java, không Spring/DB. Căn cứ: [OrderStatusTest.transitionMatrix][statustest].

ProductSearchQueryTest có 7 method/23 lượt: preservesDefaultsAndNormalizesKeyword (mặc định/trim/giá 0), supportsWhitelistedSortFieldsWithUniqueTieBreaker (4 field), omittedDirectionMeansAscending, rejectsUnsupportedOrMalformedSort (9 case), rejectsInvalidPageBounds (4 case, gồm offset vượt int), rejectsNegativeOrReversedPriceBounds (3 case), rejectsOverlongKeyword. Chúng kiểm tra input và Pageable, không chứng minh SQL. Căn cứ: [ProductSearchQueryTest][searchquerytest].

ProductSearchIT có 10 method/17 lượt, dùng PostgreSQL thật:

| Method | Điều kiểm tra |
| --- | --- |
| searchesNameCaseInsensitivelyAndCombinesEveryFilter | Tên không phân biệt hoa thường, AND mọi filter; không tìm description. |
| appliesEachPriceBoundIndependentlyAndIncludesExactDecimalBoundaries | Min/max riêng, hai biên bao gồm, scale BigDecimal không làm sai so sánh. |
| distinguishesAvailableUnavailableAndOmittedStockFilter | true > 0, false = 0, omitted lấy cả hai. |
| missingAndBlankFiltersPreserveOldDefaults | GET cũ giữ size/order/shape, keyword trắng không lọc. |
| keywordIsLiteralIncludingLikeMetacharactersAndSqlSyntax | 5 case %, _, !, backslash và text trông như SQL được tìm như ký tự thường. |
| filtersBeforePagingAndCountsOnlyMatchingRowsWithStableTies | Trang đã lọc, tie ID ổn định, SQL có WHERE/order/offset/fetch và count đã lọc. |
| unmatchedAndOutOfRangePagesAreEmptyButKeepCorrectTotals | Không khớp hoặc page quá cuối: rỗng, tổng đúng. |
| everyAllowedSortExecutesAgainstPostgresqlInBothDirections | 4 field chạy cả ASC/DESC trên DB. |
| invalidFiltersReturn400WithRealServiceAndDatabase | Query sai bị từ chối bởi HTTP pipeline thật. |
| selectivePriceQueryUsesMigratedIndexAndDatabaseLimitOnRepresentativeData | 20.000 fixture, ANALYZE, EXPLAIN SQL JPA thật; index price/id được chọn, ghi plan ở target. Không phải benchmark throughput. |

Căn cứ cho toàn bộ bảng: [ProductSearchIT][searchit], [ProductSpecifications][specifications], [ProductSearchQuery][searchquery].

### 5.10. Kiểm thử inventory: ranh giới mock và PostgreSQL

Các test inventory/metadata trong ProductServiceTest: metadataUpdatePreservesStockChangedByOrderAndInactiveFlag (cập nhật metadata nhưng giữ stock/active), restocksLockedProductAndWritesMatchingMovement (before/delta/after/reason), rejectsInvalidRestockQuantityBeforeLock (3 case), rejectsInvalidRestockReasonAndNullRequest, refusesRestockOverflowWithoutWritingHistory, returnsHistoryAsPagedDtoAndChecksProductExists, refusesDeletionOfProductWithMovementHistory. createsProductAndReturnsDto còn capture opening movement; updatesLockedProduct xác nhận metadata update không ghi movement. Test adjustment được giải thích riêng ở mục8.14. OrderServiceTest capture deduction/cancellation từng product và xác nhận fulfillment không gọi movement repository. Đây là mock test, không chứng minh transaction. Căn cứ: [ProductServiceTest][pst], [OrderServiceTest][ost].

StockMovementTest có 6 method/14 lượt: initialMovementIncludesZeroAndMaximumStock (2 case), snapshotsDoNotFollowLaterProductChanges, refusesInconsistentBalancesOrMissingOrderAndReason, chronologicalSortingHasDeterministicIdTieBreaker, refusesInvalidHistoryPagination (4 case), refusesUnsupportedHistorySort (5 case). Chúng kiểm tra factory snapshot, balance và Pageable trong Java. Căn cứ: [StockMovementTest][movementtest].

Phần restock/history của InventoryControllerTest có 8 method/24 lượt: restockReturnsUpdatedProductWith200; invalidRestockBodyReturns400BeforeService (9 case); overlongReasonReturns400; missingProductAndOverflowHaveExistingErrorShapes; historyBindsPaginationAndReturnsMovementDtos; historyDefaultsToLatestFirstAndMissingProductIs404; invalidHistoryQueryReturns400 (7 case); invalidRestockIdReturns400 (3 case). Test adjustment bổ sung ở mục8.14. Service bị mock, nên chỉ chứng minh HTTP/validation. Căn cứ: [InventoryControllerTest][inventorywebtest].

InventoryManagementIT có 11 method/19 lượt, dùng PostgreSQL thật và không bọc toàn test bằng transaction rollback tự động:

| Method | Bằng chứng |
| --- | --- |
| commitsAllFourMovementTypesWithStockAndReferences | Create/restock/order/cancel commit đúng delta và snapshots, giữ reason/order reference; cancel lại không thêm movement. |
| movementInsertFailureRollsBackStockProductAndOrder | 4 type: trigger từ chối INSERT movement, stock/product/order/history quay về trước thao tác. |
| stockUpdateFailureRollsBackMovementInserts | 3 type thay stock hiện có: lỗi UPDATE stock rollback cả movement đã INSERT. |
| concurrentRestockAndInventoryOperationKeepOneConsistentHistory | 3 case restock cạnh tranh restock/order/cancel: quan sát PostgreSQL wait_event_type=Lock, kết quả stock và chuỗi before/after liên tục. |
| concurrentRestocksAtIntegerLimitHaveOneSuccessAndNoOverflowMovement | Hai nhập 1 khi stock gần MAX: một thành công, một conflict; không có movement cho lỗi. |
| historyPaginationUsesChronologicalIdTieBreakerAndProductFilter | Fixture cùng timestamp, kiểm tra ID ASC/DESC, page/count và lọc đúng product; không có product trả 404. |
| putRejectsStockFieldsAndForeignKeysPreserveHistory | HTTP PUT có stockQuantity trả400, stock/history không đổi; DELETE/FK vẫn bảo vệ Product và Order đã có tham chiếu. [InventoryManagementIT][inventoryit]. |
| legacyOrdersCanCancelWithoutInventingPastMovements | Legacy order không có deduction cũ vẫn hủy được, chỉ ghi cancellation mới với before/after thực. |
| migrationAddsEmptyJournalWithoutBackfillingV3Data | Schema riêng migrate V3 → V4, stock/order giữ nguyên, journal rỗng. |
| secondProductMovementFailureRollsBackEveryProductAndEarlierMovement | 2 case create/cancel đa product: movement thứ hai lỗi, stock hai product, order và movement đầu đều rollback. |
| databaseRejectsUnbalancedWrongSignMissingReferenceAndDuplicateMovements | CHECK, unique và FK từ chối các row sai, gồm phép cộng vượt miền int nếu không cast BIGINT. |

Căn cứ bảng: [InventoryManagementIT][inventoryit]. Overlap helper dùng TransactionTemplate chỉ để giữ giao dịch worker đầu; worker sau gọi Spring service thật. Test lỗi SQL độc lập mới kiểm tra commit/rollback tại public service boundary. Số test pass không chứng minh mọi interleaving an toàn hoặc throughput production. [ProductService][ps], [OrderService][os], [pom.xml][pom].

<a id="phan-6"></a>

## Phần 6. Java Core từ code thật

### 6.1. Bốn tính chất OOP

| Tính chất | Nền tảng, ví dụ dễ nhớ | Ví dụ thật và điều cần nói chính xác |
| --- | --- | --- |
| Đóng gói | Giấu trạng thái và kiểm soát thao tác, như không cho sửa số dư tài khoản tùy ý | Product có private stockQuantity và method deductStock/restoreStock kiểm tra điều kiện. CustomerOrder không cho caller sửa trực tiếp List qua getItems. Đây là kiểm soát qua API object, không phải cơ chế chống reflection: [Product][product], [CustomerOrder][order]. |
| Trừu tượng | Dùng contract và bỏ qua chi tiết triển khai không cần biết, như gọi findById mà không tự quản ResultSet | Service phụ thuộc ProductRepository interface, thao tác JpaRepository mà không viết JDBC trong production: [ProductRepository][pr], [ProductService][ps]. |
| Kế thừa | Một loại mở rộng loại đã có; không nhầm với quan hệ “có một” | GlobalExceptionHandler extends ResponseEntityExceptionHandler; ConflictException extends RuntimeException. Product **không** extends Order: [advice][advice], [exception][conflict]. |
| Đa hình | Cùng contract, hành vi implementation được lựa chọn lúc chạy | Spring gọi override handleMethodArgumentNotValid trong advice. Service gọi interface repository, runtime có implementation/proxy; unit test có thể đưa mock cùng interface vào. Không cần tự dựng hierarchy Animal để nói project có đa hình: [advice override][advice], [repo interface][pr], [test mock][ost]. |

**Trả lời ngắn:** “Đóng gói thể hiện ở các field private và method bảo vệ stock. Trừu tượng là repository interface; kế thừa/đa hình thấy rõ ở advice kế thừa handler của Spring và override cách xử lý lỗi. Quan hệ Order có items là composition/association, không phải inheritance.” [Product][product], [Order][order], [advice][advice].

### 6.2. Interface và Abstract Class

**Nền tảng:** Interface mô tả contract mà nhiều loại có thể thực hiện; Java còn cho phép default/static method trong interface. Abstract class có thể chứa state, constructor, method đã cài đặt và abstract method; không được khởi tạo trực tiếp. Class chỉ extends một superclass nhưng có thể implements nhiều interface.

**Code thật:** ProductRepository/OrderRepository là interface extends JpaRepository. Project không tự khai báo abstract business class; ví dụ sử dụng abstract superclass của framework là `ResponseEntityExceptionHandler`, được GlobalExceptionHandler kế thừa và override. Không nói rằng service có interface riêng vì source đang dùng concrete service class. Căn cứ: [ProductRepository][pr], [OrderRepository][or], [GlobalExceptionHandler][advice], [OrderService][os].

**Trả lời ngắn:** “Em dùng interface cho contract repository và dựa vào abstract class của Spring khi tùy biến exception handling. Em chưa tạo interface cho mọi service vì hiện chỉ có một implementation; tách interface khi có nhu cầu thay implementation hoặc contract rõ ràng hơn.” [Repo][pr], [advice][advice], [service hiện tại][os].

### 6.3. Collections

| Collection/API | Tại sao dùng? | Nguồn thật |
| --- | --- | --- |
| `ArrayList<OrderItem>` | Lưu collection item có thể append lúc tạo aggregate | [CustomerOrder.items/addItem][order] |
| `List<CreateOrderRequest.Item>` | Giữ các dòng client gửi; DTO validation giới hạn số dòng | [CreateOrderRequest][oreq] |
| `Map<Long,Integer>` | Ánh xạ productId → quantity, thuận tiện kiểm tra trùng | [OrderService.create][os] |
| `TreeMap` | Key được duyệt tăng dần; dùng cho thứ tự lấy lock. putIfAbsent hỗ trợ phát hiện ID trùng sau khi quantity đã được kiểm tra khác null | [OrderService.create/cancel][os] |
| `Collections.unmodifiableList(items)` | Trả view không sửa cấu trúc được từ caller, không phải deep immutable snapshot; entity item bên trong vẫn là object | [CustomerOrder.getItems][order] |
| `List.copyOf` | Copy content vào list không sửa được cho page DTO; phần tử không tự được deep clone | [PageResponse.from][page] |
| `Stream.toList()` | Tạo list DTO cho response; không dùng parallel stream | [OrderResponse.from][oresp] |

**Ví dụ dễ nhớ:** Cần giữ danh sách món thì dùng List; cần tìm quantity theo ID thì dùng Map; cần cả thứ tự ID thì dùng TreeMap thay vì HashMap không bảo đảm thứ tự. Đây là nhu cầu đúng đắn của lock, không phải tuyên bố TreeMap luôn nhanh hơn. Căn cứ: [OrderService.lockProducts][os].

**Trả lời ngắn:** “Em dùng List cho các dòng đơn và TreeMap cho productId–quantity để vừa loại trùng vừa duyệt ID theo thứ tự khóa. Các response list được hạn chế sửa cấu trúc, nhưng em phân biệt unmodifiable collection với deep immutability của cả object graph.” [OrderService][os], [Order/DTO][order], [PageResponse][page].

### 6.4. Generics và record

**Nền tảng:** Generics là tham số hóa kiểu, giúp compiler kiểm tra thay vì truyền Object rồi cast. `JpaRepository<Product,Long>` xác định entity và kiểu ID. `PageResponse<T>` tái sử dụng cấu trúc phân trang; method static `<T> PageResponse<T> from(Page<T>)` có type parameter riêng để suy luận kiểu. Ví dụ một “hộp T” có thể chứa ProductResponse nhưng không lẫn OrderResponse mà không báo compile. Căn cứ: [ProductRepository][pr], [PageResponse][page], [ProductService.findAll][ps].

Các request/response dùng Java record nên có constructor/accessor/equals/hashCode theo component. Không cần Lombok để sinh những method đó. Record cố định tham chiếu component, không tự copy sâu collection; với CreateOrderRequest, không nên nói List bên trong chắc chắn bất biến chỉ vì lớp là record. Căn cứ: [ProductRequest][preq], [CreateOrderRequest][oreq], [OrderResponse][oresp], [pom.xml không Lombok][pom].

**Trả lời ngắn:** “Generics giữ type safety cho repository, Page và DTO phân trang. Record giúp biểu diễn dữ liệu gọn và không có setter, nhưng tính bất biến là nông nếu component chứa collection mutable. Em vẫn cần kiểm soát cách xây dựng và công khai collection.” [PageResponse][page], [request record][oreq].

### 6.5. Exceptions

**Nền tảng:** Exception báo luồng xử lý không hoàn tất bình thường. Checked exception thường phải catch hoặc khai báo throws; unchecked exception kế thừa RuntimeException không bắt buộc khai báo. Trong nghiệp vụ, thiếu hàng là conflict dự kiến, còn lỗi lập trình không được biến hết thành “dữ liệu sai”. Căn cứ minh họa: [ConflictException][conflict], [BadRequestException][bad], [GlobalExceptionHandler][advice].

**Code thật:** Service dùng `orElseThrow` tạo ResourceNotFoundException; Product.ensureStockAvailable ném ConflictException; service guard ném BadRequestException. IT có `throws Exception` cho thao tác concurrent/future và helper await bắt InterruptedException, khôi phục interrupt flag. `finally` dọn trigger hoặc mở latch để test lỗi không làm worker bị kẹt. Căn cứ: [OrderService][os], [Product][product], [OrderManagementIT][it].

**Trả lời ngắn:** “Em dùng runtime exception có ý nghĩa nghiệp vụ và để advice ánh xạ HTTP. Em không nuốt exception trong transactional service. Trong concurrency test, em dùng finally để giải phóng latch/trigger và khôi phục interrupt flag khi bị ngắt.” [Service][os], [advice][advice], [IT helpers][it].

### 6.6. BigDecimal

**Nền tảng:** BigDecimal biểu diễn số thập phân với precision/scale và là immutable. Đừng tạo số tiền từ `new BigDecimal(0.1)` rồi nghĩ đó luôn là đúng giá trị thập phân 0.1; literal double đã có biểu diễn nhị phân. Ví dụ test dùng `new BigDecimal("0.10")`, còn quantity nguyên chuyển bằng `BigDecimal.valueOf(quantity)`. Căn cứ áp dụng: [OrderServiceTest fixture][ost], [OrderItem constructor][item].

`unitPrice.multiply(BigDecimal.valueOf(quantity))` tính subtotal. `totalAmount = totalAmount.add(...)` phải gán lại vì add không sửa instance cũ. Product chuẩn hóa scale 2 với `RoundingMode.UNNECESSARY`: không âm thầm làm tròn giá có phần lẻ thừa. Validation DTO còn chặn fraction > 2 trước khi gọi domain. Căn cứ: [OrderItem][item], [CustomerOrder.addItem][order], [Product.updateMetadata][product], [ProductRequest][preq].

**Ví dụ so sánh:** `new BigDecimal("1.0").equals(new BigDecimal("1.00"))` là false vì khác scale, còn compareTo trả 0. Khi test tiền, source dùng AssertJ isEqualByComparingTo để so sánh giá trị số. Giá trị DB dùng NUMERIC, không phải float/double. Căn cứ: [OrderServiceTest assertions][ost], [schema][schema]. Tham khảo: [Java 21 BigDecimal](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/math/BigDecimal.html).

**Trả lời ngắn:** “Em dùng BigDecimal và NUMERIC để tính/lưu tiền thập phân chính xác, giữ scale 2 và không làm tròn ngầm. Tổng tiền dùng add rồi gán lại; subtotal nhân quantity nguyên. Em biết equals xét cả scale nên test tiền dùng so sánh theo giá trị.” [Tính subtotal][item], [tổng][order], [test][ost].

### 6.7. Enum

**Nền tảng và ví dụ:** Enum mô tả tập giá trị hữu hạn: CREATED, CONFIRMED, SHIPPED, DELIVERED, CANCELLED. EnumType.STRING lưu tên, không lưu ordinal; đổi tên vẫn cần xem dữ liệu/migration. Enum hiện còn có canTransitionTo dùng switch để định nghĩa bốn cạnh hợp lệ. V3 mở rộng CHECK, còn entity gọi rule trước khi mutate. Căn cứ: [OrderStatus][status], [CustomerOrder][order], [V3][schemalifecycle].

**Trả lời ngắn:** “Em dùng năm enum value cho lifecycle, lưu dạng STRING và định nghĩa canTransitionTo trong enum. Entity bảo vệ rule; service khóa row order trước khi gọi entity. Chỉ CREATED được hủy; giao hàng không trừ kho thêm. Đây là fulfillment state, chưa có thanh toán hay carrier API.” [Enum][status], [domain][order], [service][os], [controller][oc].

### 6.8. Optional

**Nền tảng và ví dụ:** Optional biểu diễn kết quả có thể không có, thay vì bắt caller đoán null. `findByIdForUpdate(id)` trả Optional<Product>; `orElseThrow(() -> new ResourceNotFoundException(...))` nói rõ khi thiếu thì dừng bằng lỗi domain. Căn cứ: [ProductRepository][pr], [OrderService.lockProducts][os].

Optional không khóa dữ liệu, không làm query bất đồng bộ và không tự kiểm tra ID hợp lệ. Trong project, đó là kiểu trả về của lookup, không phải kiểu field của entity. Không gọi `.get()` vô điều kiện rồi để NoSuchElementException vô nghĩa thành 500. Căn cứ: [ProductRepository][pr], [Product fields][product], [ProductService.getById][ps].

**Trả lời ngắn:** “Em dùng Optional ở kết quả lookup repository và chuyển trường hợp empty thành ResourceNotFoundException có thông điệp rõ. Validation ID là việc khác; Optional chỉ diễn đạt có hay không có kết quả.” [Repository][pr], [service][ps], [advice 404][advice].

### 6.9. Lambda, Stream và functional interface

**Nền tảng và ví dụ:** Lambda là cách truyền hành vi ngắn gọn; Stream là pipeline biến đổi tập dữ liệu. `orElseThrow(() -> new ...)` trì hoãn tạo exception; `items.stream().map(...).toList()` chuyển item entity thành item DTO. Stream ở đây chạy trên collection Java, không phải mỗi map tự trở thành query DB. Căn cứ: [OrderService.lockProducts][os], [OrderResponse.from][oresp].

`quantities.forEach((id,quantity) -> ...)` duyệt map để kiểm tra/trừ/hoàn stock; một vòng kiểm tra tách khỏi vòng mutate giúp không sửa món đầu rồi mới phát hiện món sau thiếu. Test concurrency dùng Callable, Supplier, executor và lambda để điều khiển worker; đó là hạ tầng test, không phải API xử lý song song bên trong một transaction. Không nên tùy tiện đổi nghiệp vụ JPA sang parallelStream vì transaction/persistence context không được chia sẻ an toàn theo cách đó. Căn cứ: [OrderService.create/cancel][os], [OrderManagementIT.overlapTransactions][it].

**Trả lời ngắn:** “Em dùng lambda cho callback và Stream để map DTO, không dùng để che nghiệp vụ phức tạp. Các vòng trừ stock vẫn chạy tuần tự theo ID. Thread song song nằm trong integration test để mô phỏng request cạnh tranh, không phải cùng chia sẻ EntityManager giữa các worker.” [Service][os], [response mapper][oresp], [IT][it].

<a id="phan-7"></a>

## Phần 7. Luyện phỏng vấn

### 7.1. Ba mươi câu hỏi và câu trả lời mẫu 30–60 giây

Thời lượng là mục tiêu luyện nói, phụ thuộc tốc độ của bạn. Không cần đọc nguyên văn: giữ cấu trúc **khái niệm → quyết định trong project → ví dụ/bằng chứng → giới hạn**. Các câu dưới đây là mẫu diễn đạt về code đã có, không phải lời xác nhận kinh nghiệm production.

#### Q01. Em hãy mô tả kiến trúc project

“Project của em là một ứng dụng Spring Boot kết nối PostgreSQL, chia thành controller, service và repository. Controller xử lý HTTP và DTO; service giữ nghiệp vụ cùng ranh giới transaction; repository phụ trách persistence. Em tổ chức package theo product, order và common thay vì chia thành nhiều dịch vụ. Ví dụ khi tạo đơn, controller chỉ nhận request rồi gọi service. Service mới kiểm tra input, khóa product, kiểm tra tồn kho, tính tiền và lưu order/items. Các entity không được trả trực tiếp ra API. Em chọn cấu trúc này để trách nhiệm rõ, dễ viết unit test nghiệp vụ và integration test với database thật.” Căn cứ: [ProductController][pc], [OrderController][oc], [OrderService][os], [repositories][pr], [OrderResponse][oresp].

#### Q02. Spring Boot khác Spring Framework ở điểm nào?

“Spring Framework cung cấp IoC, DI, MVC và transaction. Spring Boot xây trên Spring để giảm công cấu hình và khởi động ứng dụng. Trong project, main gọi SpringApplication.run; các starter đưa vào dependency web, JPA, validation và test. Boot chọn cấu hình phù hợp dựa trên classpath, properties và bean hiện có, chứ không tự viết logic đặt hàng. Em vẫn phải khai báo datasource, thiết kế entity và viết service. Flyway quản lý schema còn Hibernate validate mapping. Em hiểu Boot giúp chuẩn bị hạ tầng chạy ứng dụng; việc đúng hay sai của tồn kho vẫn nằm trong nghiệp vụ và transaction mà em thiết kế.” Căn cứ: [Application][app], [pom.xml][pom], [application.yml][config], [OrderService][os].

#### Q03. IoC, Bean và DI liên hệ với nhau thế nào?

“IoC là việc chuyển quyền tạo và nối các đối tượng cho container. Những đối tượng do Spring quản lý gọi là bean; DI là cách container cung cấp dependency mà bean cần. Ví dụ OrderController nhận OrderService, còn OrderService nhận OrderRepository và ProductRepository qua constructor. Vì vậy service không phải biết cách tạo connection hoặc implementation repository. Em cũng phân biệt entity với bean: Product được JPA quản lý khi persist/load, không tự thành singleton Spring Bean vì có @Entity. Cách tách này giúp em đưa mock repository vào unit test, trong khi chạy ứng dụng thì nhận repository thực từ Spring Data.” Căn cứ: [Controller][oc], [service constructor][os], [Product][product], [unit test][ost].

#### Q04. Tại sao em dùng constructor injection?

“Constructor injection diễn đạt dependency bắt buộc và gán field final. ProductService nhận ProductRepository, OrderItemRepository và StockMovementRepository để xử lý catalog, bảo vệ tham chiếu và journal. OrderService cũng nhận movement repository để ghi stock/order/history cùng transaction. Unit test inject ba mock, không mở Spring transaction. Cơ chế này làm dependency rõ, không tự bảo đảm thread safety.” Căn cứ: [ProductService][ps], [OrderService][os], [ProductServiceTest][pst], [OrderServiceTest][ost].

#### Q05. Hãy mô tả request tạo Order từ HTTP đến DB

“Client POST JSON chứa items, mỗi item có productId và quantity. Spring MVC deserialize vào CreateOrderRequest rồi validate. Controller gọi OrderService qua bean được Spring quản lý; transaction interceptor bao quanh method. Service kiểm tra input và trùng ID, lấy write lock theo thứ tự ID, kiểm tra toàn bộ stock rồi mới trừ kho, thêm item và tính tổng. Repository lưu order, cascade các item; Hibernate flush stock thay đổi. Chỉ khi transaction hoàn tất thành công thì controller tiếp tục tạo response 201 cùng Location. Nếu flush hoặc commit thất bại, proxy ném lỗi ra ngoài và advice xử lý, nên có DTO tạm trong service không có nghĩa client sẽ nhận thành công.” Căn cứ: [Request][oreq], [controller][oc], [service][os], [mapping cascade][order], [advice][advice].

#### Q06. Tại sao không trả Entity trực tiếp?

“Entity phục vụ mapping DB, còn DTO là contract HTTP. Nếu trả entity trực tiếp, API có thể phụ thuộc vào quan hệ JPA, proxy LAZY và các field persistence mà em không định công khai. Trong project, CreateOrderRequest chỉ nhận ID và quantity, không nhận giá hoặc tổng do client tính. OrderResponse được map bên trong transaction, chỉ trả các trường cần thiết và item DTO. Đây cũng là cách tránh serialize vòng quan hệ order–items. Tuy nhiên em không coi DTO là cơ chế phân quyền; project kiểm tra quyền qua SecurityConfig/@PreAuthorize và ownership qua query service. DTO kiểm soát cấu trúc; authorization là lớp kiểm tra riêng. Căn cứ: [SecurityConfig][securityconfig], [OrderService][os].” Căn cứ: [Request][oreq], [response mapper][oresp], [mapping item][item], [config][config], [dependencies][pom].

#### Q07. JPA, Hibernate và Spring Data JPA khác nhau thế nào?

“JPA là đặc tả về persistence và ORM, Hibernate là một provider thực hiện đặc tả đó, còn Spring Data JPA cung cấp repository abstraction để giảm code lặp. Trong source, entity dùng annotation jakarta.persistence như Entity, Id và ManyToOne. Repository của em extends JpaRepository với kiểu entity và ID; em không tự viết ProductRepositoryImpl. Spring Data điều phối các method repository, còn Hibernate quản lý entity và chuyển truy cập dữ liệu thành SQL cho PostgreSQL. Vì vậy em không dùng ba tên này thay thế cho nhau. Khi gặp vấn đề như flush hoặc LAZY, em cần hiểu cơ chế của JPA/provider chứ không chỉ biết gọi save.” Căn cứ: [Product][product], [OrderItem][item], [ProductRepository][pr], [pom.xml][pom].

#### Q08. Owning side và mappedBy trong Order–OrderItem là gì?

“Mỗi OrderItem có FK order_id nên phía item giữ owning side của liên kết. CustomerOrder có collection items với mappedBy bằng order; giá trị đó là tên thuộc tính Java bên OrderItem, không phải tên bảng SQL. Khi thêm item, CustomerOrder.addItem vừa thêm vào collection vừa tạo item với tham chiếu this về order. Việc thiết lập cả hai phía giúp object graph nhất quán và FK được persist đúng. Quan hệ với Product hiện là ManyToOne một chiều từ item; Product không chứa collection ngược. Em dùng entity item riêng vì quan hệ đơn–sản phẩm có thêm quantity, unitPrice và subtotal, nên không mô hình hóa đơn giản bằng ManyToMany.” Căn cứ: [CustomerOrder.addItem/items][order], [OrderItem mapping][item], [Product][product], [schema][schema].

#### Q09. Cascade và ON DELETE CASCADE có giống nhau không?

“Hai cơ chế nằm ở hai tầng khác nhau. JPA cascade lan truyền thao tác lifecycle giữa các entity, còn ON DELETE CASCADE là rule foreign key tại database. Trong project, Order cascade ALL xuống items để khi persist order thì các item mới được persist cùng. Migration cũng có ON DELETE CASCADE từ order xuống item, nhưng API hiện không có xóa order. Cancel chỉ đổi status và hoàn kho, không xóa đơn hay item. Em không cascade từ item sang Product vì một product có thể được nhiều đơn tham chiếu. Với product_id, DB dùng RESTRICT và service chủ động trả conflict khi có lịch sử đơn.” Căn cứ: [CustomerOrder mapping][order], [OrderItem][item], [migration][schema], [OrderService.cancel][os], [ProductService.delete][ps].

#### Q10. Dirty checking có vai trò gì trong project?

“Dirty checking là cơ chế Hibernate theo dõi thay đổi của managed entity trong persistence context. Trong create order, em load Product bằng query khóa rồi gọi deductStock. Những product đó đang được quản lý trong transaction, nên Hibernate có thể sinh UPDATE khi flush mà không cần em gọi save từng product. Cancel cũng tương tự: order được load, status đổi thành CANCELLED và stock được hoàn; các thay đổi được flush cùng transaction. Điều này không áp dụng tùy tiện cho object detached hoặc object chỉ new mà chưa persist. Em dùng integration test đọc lại PostgreSQL sau service call để kiểm tra dữ liệu thực, thay vì chỉ nhìn field Java rồi kết luận DB đã commit.” Căn cứ: [OrderService.create/cancel][os], [Product][product], [CustomerOrder.cancel][order], [IT][it].

#### Q11. save, flush và commit khác nhau thế nào?

“Save là thao tác repository yêu cầu persist hoặc merge theo trạng thái entity; nó không đồng nghĩa transaction đã commit. Flush là đồng bộ thay đổi đang quản lý thành SQL trong transaction. Commit mới chốt giao dịch. Với IDENTITY trong project, INSERT đơn hoặc item có thể chạy sớm để lấy ID, còn UPDATE stock chờ flush. Vì vậy lỗi ghi stock vẫn có thể xảy ra sau khi DB đã nhận INSERT, nhưng rollback phải hủy toàn bộ transaction. Test persistence failure của em cố ý khai thác điểm này: trigger chặn UPDATE stock rồi xác nhận order/items không còn và stock không đổi sau khi lỗi đã thoát khỏi service.” Căn cứ: [IDENTITY][order], [create][os], [persistenceFailureRollsBackInventoryDeduction][it].

#### Q12. @Transactional áp dụng khi nào và rollback khi nào?

“Trong cấu hình proxy của Spring, caller cần gọi vào service bean qua proxy để transaction interceptor xử lý. Method có thể mở transaction mới hoặc tham gia transaction hiện có theo propagation mặc định REQUIRED. Trong project, create và cancel khai báo transaction ghi, ghi đè readOnly ở class. Runtime exception hoặc Error mặc định làm rollback khi được interceptor xét; checked exception cần xem rule cấu hình, không nên nói mọi exception đều như nhau. Em không nuốt lỗi trong service. Nếu dùng this gọi method cùng object thì thường không có interception mới; private lockProducts của em chỉ là helper trong transaction đã được public method mở.” Căn cứ: [OrderController gọi service][oc], [OrderService annotations/helper][os], [exception domain][conflict].

#### Q13. Nếu bỏ transaction khỏi tạo đơn thì điều gì có thể sai?

“Tạo đơn gồm kiểm tra rồi thay đổi stock, lưu parent và các item. Nếu không có ranh giới transaction chung, các bước có thể thành công riêng lẻ hoặc query khóa không có transaction hợp lệ để giữ khóa. Ví dụ order đã được lưu nhưng stock update thất bại, hoặc tồn kho thay đổi mà không có đơn tương ứng. Trong code của em, tất cả được bao trong OrderService.create; các repository tham gia transaction đó. Em cũng kiểm tra đủ hàng cho toàn bộ product trước khi mutate, nhưng bước đó chưa thay thế được rollback vì lỗi SQL vẫn có thể xảy ra sau khi bắt đầu ghi. Hai lớp bảo vệ xử lý hai loại thất bại khác nhau.” Căn cứ: [OrderService.create][os], [locked repository][pr], [SQL rollback test][it].

#### Q14. Transaction có tự ngăn Lost Update không?

“Transaction gom các thay đổi nhưng không tự ngăn mọi lost update. Hai request đọc stock cũ rồi ghi có thể ghi đè nhau. Em lấy PESSIMISTIC_WRITE trước khi đọc để mua, hủy hoặc restock và ghi journal cùng transaction. PUT không nhận stockQuantity, tránh bypass journal; metadata vẫn chưa có @Version/If-Match, nên không bảo đảm phát hiện mọi ý định sửa từ dữ liệu cũ.” Căn cứ: [ProductService][ps], [OrderService][os], [ProductRepository][pr], [StockMovement][movement].

#### Q15. Hai người cùng mua món cuối cùng được xử lý ra sao?

“Giả sử stock=1 và cả hai muốn mua 1. Người lấy row lock trước kiểm tra đủ hàng, trừ về 0 rồi giữ lock tới khi transaction kết thúc. Người thứ hai chờ tại query khóa. Nếu người đầu commit, người sau lấy khóa và kiểm tra stock mới là 0 nên nhận conflict. Nếu người đầu rollback thì người sau có thể mua được; nếu chờ vượt timeout thì là lock conflict. Em kiểm tra thực tế bằng PostgreSQL: test giữ transaction đầu, quan sát request sau đang chờ Lock trong pg_stat_activity rồi mới cho commit. Kết quả phải là một đơn và stock cuối 0 trong kịch bản commit đó.” Căn cứ: [ProductRepository][pr], [Product.ensureStockAvailable][product], [concurrency integration test][it].

#### Q16. Vì sao phải lock các sản phẩm theo thứ tự ID?

“Nếu request A khóa product 1 rồi chờ 2, còn B khóa 2 rồi chờ 1 thì có thể tạo deadlock. Em chuyển các dòng request sang TreeMap theo productId và duyệt key tăng dần khi lấy lock. Do đó thứ tự dòng client gửi không quyết định thứ tự khóa. Cancel cũng dùng TreeMap, sau khi khóa order. Em có test gửi hai đơn chứa cùng product nhưng thứ tự ngược nhau; cả hai phải hoàn thành và tồn kho đúng. Tuy nhiên em chỉ nói cách này giảm deadlock của các luồng đã thiết kế, không nói hệ thống không thể có bất kỳ deadlock nào khi có thêm luồng ghi khác.” Căn cứ: [OrderService.create/cancel/lockProducts][os], [test reversed items][it].

#### Q17. Làm sao ngăn cancel hai lần hoàn stock hai lần?

“Nếu chỉ kiểm tra status mà không khóa, hai transaction có thể đều đọc CREATED rồi cùng hoàn kho. Em lấy write lock trên row order trước, kiểm tra ensureCancellable, sau đó khóa product theo ID, kiểm tra khả năng hoàn stock và mới thay đổi dữ liệu. Lần hủy đầu đổi status thành CANCELLED trong cùng transaction với stock. Request sau phải chờ lock order; sau commit nó đọc status mới và nhận 409 trước khi restore. Em còn kiểm tra overflow nếu stock hiện tại cộng quantity vượt giới hạn int. Unit test kiểm tra rule; PostgreSQL integration test mới chứng minh hai lần hủy cạnh tranh chỉ hoàn kho một lần.” Căn cứ: [OrderRepository][or], [OrderService.cancel][os], [Product.restoreStock][product], [IT cancel concurrency][it].

#### Q18. Em tính tiền và giữ lịch sử giá thế nào?

“Em dùng BigDecimal trong Java và NUMERIC ở PostgreSQL, không dùng double cho giá. Khi thêm item, constructor lấy Product.price lúc đặt hàng làm unitPrice, nhân quantity nguyên để ra subtotal. Order cộng subtotal vào totalAmount bằng add và gán lại vì BigDecimal immutable. Product được chuẩn hóa scale 2 với UNNECESSARY; API validation không cho gửi giá cần làm tròn. Snapshot nằm ở OrderItem nên sau khi giá catalog thay đổi thì đơn cũ vẫn giữ unitPrice và tổng ban đầu. Các test kiểm tra 0.10 nhân 3 bằng 0.30, tổng nhiều dòng và giá trị lớn đọc qua DB để phát hiện sai số hoặc giới hạn cột không phù hợp.” Căn cứ: [OrderItem][item], [CustomerOrder.addItem][order], [Product.updateMetadata][product], [IT monetary tests][it].

#### Q19. Validation ở controller và service có trùng nhau không?

“Hai tầng phục vụ hai ranh giới gọi khác nhau. DTO có annotation để MVC trả lỗi request sớm và chỉ rõ field sai. Ví dụ quantity phải dương và không quá một triệu; list item phải có từ 1 đến 100 dòng. Service create cũng kiểm tra input thủ công vì caller Java ngoài MVC không tự chạy @Valid chỉ bằng cách new DTO. Ngoài ra đủ stock là rule dựa vào dữ liệu DB đang khóa, không thể chỉ giải quyết bằng annotation trên quantity. Em không coi tất cả kiểm tra đều là trùng lặp vô ích: format/input thuộc API, còn invariant cần được bảo vệ khi gọi nghiệp vụ và khi dữ liệu thay đổi cạnh tranh.” Căn cứ: [CreateOrderRequest][oreq], [OrderController][oc], [OrderService.create][os], [invalid quantity unit test][ost].

#### Q20. Em thiết kế error handling thế nào?

“Em dùng một RestControllerAdvice để chuyển exception thành ApiError nhất quán. Lỗi input là 400, lookup không thấy là 404, thiếu stock hoặc hủy đơn đã hủy là 409. Các lỗi persistence/lock có handler trả thông điệp chung thay vì lộ SQL. Lỗi không dự kiến được log server-side và trả 500 với message chung, không đưa stack trace cho client. Advice không tự rollback transaction; khi exception đi ra service proxy, transaction manager xử lý trước rồi MVC mới ánh xạ lỗi. Em có test bằng mock cho contract lỗi và IT cho các nhánh nghiệp vụ với DB thật, nên phân biệt được status đúng với persistence behavior đúng.” Căn cứ: [GlobalExceptionHandler][advice], [ApiError][apierror], [MVC tests][webtest], [IT][it].

#### Q21. PUT và DELETE có idempotent không? POST tạo đơn thì sao?

“Idempotent xét tác động dự kiến của lặp request. PUT chỉ nhận metadata và không điều chỉnh stock; field stockQuantity bị400 theo unknown-field rule; DELETE chỉ cho product không có order/history, lần sau có thể trả 404. POST tạo đơn nhận Idempotency-Key tùy chọn: cùng key/payload trả snapshot cũ với 200, khác payload hợp lệ trả 409. Unique key trong PostgreSQL phân xử request đồng thời, cùng transaction với Order/stock/journal. Không gửi key hoặc dùng key mới vẫn tạo đơn mới. Restock chưa hỗ trợ key nên retry có thể nhập kho thêm lần nữa. Căn cứ: [IdempotentOrderService][idemservice], [repository][idemrepo], [V5][idemschema]. Cancel chặn hoàn stock trùng bằng khóa/state và unique movement, nhưng không có nghĩa mọi POST được deduplicate.” Căn cứ: [ProductService][ps], [OrderService][os], [V4][inventoryschema], [controllers][pc].

#### Q22. Repository của em có những loại query nào?

“Em sử dụng method CRUD có sẵn như findById, save và findAll(Pageable) từ JpaRepository. Em có derived query existsByProductId để biết một product đã được order item tham chiếu hay chưa. Với thao tác cần khóa, em khai báo JPQL bằng @Query và @Lock. Trong JPQL, Product là tên entity và id là property Java; Hibernate mới chuyển sang bảng/cột SQL. Tên findByIdForUpdate giúp đọc code nhưng bản thân chữ ForUpdate không tạo row lock; annotation mới khai báo lock mode. Em dùng tham số bind thay vì ghép input người dùng vào query. Cách này giữ query rõ và vẫn tận dụng repository abstraction.” Căn cứ: [ProductRepository][pr], [OrderRepository][or], [OrderItemRepository][oir], [ProductService][ps].

#### Q23. Phân trang của em được thực hiện ở đâu?

“Em truyền Specification và Pageable cho database lọc rồi phân trang. ProductSearchQuery kiểm tra keyword/giá/stock, page, size và sort; mặc định id tăng dần, sort khác thêm ID để xử lý tie. Service map trang sang DTO, metadata đếm kết quả đã lọc. Framework có thể bỏ count khi suy ra total từ trang thiếu. PostgreSQL IT kiểm tra SQL và kết quả, còn unit chỉ kiểm tra input và lời gọi repository. Offset pagination vẫn có hạn chế khi dữ liệu thay đổi giữa các request.” Căn cứ: [ProductSearchQuery][searchquery], [ProductSpecifications][specifications], [ProductService][ps], [ProductSearchIT][searchit].

#### Q24. Unit Test và Integration Test của em khác nhau thế nào?

“Unit test cô lập rule và service; Mockito repository không mở transaction hoặc khóa DB. MVC slice mock service để kiểm tra HTTP/validation. PostgreSQL Testcontainers chạy Spring backend thật để kiểm tra SQL, commit/rollback và concurrency. Kết quả mới nhất xem [README Testing](README.md#testing); các nhóm được đếm riêng từ XML Surefire/Failsafe. Các IT dùng MockMvc vẫn không đi qua socket; riêng AuthenticationAuthorizationIT và ApiDocumentationIT dùng TestRestTemplate qua HTTP socket thật; số lượt test không phải coverage hay số request/giây.” Căn cứ: [OrderServiceTest][ost], [OrderStatusTest][statustest], [ProductServiceTest][pst], [ProductSearchQueryTest][searchquerytest], [ApiControllerTest][webtest], [OrderManagementIT][it], [ProductSearchIT][searchit].

#### Q25. @Mock và @InjectMocks có tạo transaction cho test không?

“Không. @Mock tạo dependency giả và @InjectMocks tạo object cần test rồi inject các mock phù hợp. Với OrderServiceTest, Mockito có thể dùng constructor nhận bốn repository và CurrentUser, nhưng đó không phải bean đi qua Spring transaction proxy. Vì vậy dù method service có @Transactional trong source, gọi nó từ unit test này không tự mở transaction PostgreSQL. @MockitoBean ở WebMvcTest lại là thay service trong Spring test context để cô lập web layer. Muốn kiểm tra transaction thật, em dùng SpringBootTest và inject service thật, đồng thời kết nối DB thật. Đây là lý do kiểm tra exception và field stock trong unit test không đủ để kết luận SQL rollback.” Căn cứ: [Mockito setup][ost], [MVC setup][webtest], [IT setup][it], [OrderService annotations][os].

#### Q26. Test nào chứng minh rollback thực tế?

“Test persistenceFailureRollsBackInventoryDeduction cài trigger trong PostgreSQL test để UPDATE stock ném lỗi. Với IDENTITY, order và items được INSERT trước bước stock flush, nên sau khi service thất bại test đọc lại phải thấy stock nguyên vẹn và count order/item bằng 0. Đây là bằng chứng rollback với SQL đã thực thi. Em còn có test cancel bị lỗi stock write: sau lỗi order vẫn CREATED và stock không được hoàn một phần; bỏ trigger thì cancel lại được. Ngược lại, test món thứ hai thiếu hàng chủ yếu chứng minh precheck toàn bộ trước mutate, vì code chưa trừ kho ở thời điểm ném conflict. Em không dùng test đó một mình để tuyên bố đã chứng minh undo SQL.” Căn cứ: [hai rollback IT và test thiếu stock][it], [OrderService.create/cancel][os].

#### Q27. Làm sao biết hai request trong test thật sự tranh khóa?

“Nếu chỉ start hai thread gần nhau thì scheduler vẫn có thể cho chúng chạy lần lượt, khiến test pass mà chưa chứng minh overlap. Hai test chính của em giữ transaction đầu bằng latch trước commit, sau đó cho worker thứ hai gọi service. Test query pg_stat_activity để thấy statement trên bảng liên quan có wait_event_type bằng Lock và kiểm tra future thứ hai chưa hoàn thành. Khi đó mới mở latch để transaction đầu commit rồi assert kết quả. Worker đầu dùng TransactionTemplate để điều khiển thời điểm commit; worker sau gọi service bình thường. Cách này kiểm tra một kịch bản cạnh tranh có kiểm soát, không thay thế load test hay chứng minh mọi interleaving.” Căn cứ: [overlapTransactions/waitForBlockedStatement và hai test chính][it].

#### Q28. Tìm bốn tính chất OOP trong project, đừng dùng ví dụ ngoài

“Đóng gói thể hiện ở Product: stock private và thao tác trừ/hoàn đi qua method kiểm tra điều kiện. Trừu tượng là service làm việc với repository interface thay vì tự viết SQL và quản connection. Kế thừa có ví dụ rõ là GlobalExceptionHandler extends ResponseEntityExceptionHandler và exception nghiệp vụ extends RuntimeException. Đa hình thể hiện khi Spring gọi các override handler, hoặc service làm việc qua repository interface mà runtime là proxy thực hay mock trong unit test. Em không gọi quan hệ Order chứa nhiều Item là kế thừa; đó là quan hệ có-thành-phần. Project chưa tự viết abstract business class, nên em không cố dựng một ví dụ không tồn tại để trả lời.” Căn cứ: [Product][product], [repository][pr], [advice][advice], [exception][conflict], [Order][order], [test][ost].

#### Q29. Tại sao em dùng TreeMap thay vì HashMap hoặc chỉ List?

“Em cần vừa ánh xạ productId sang quantity để kiểm tra trùng, vừa duyệt product theo một thứ tự nhất quán khi khóa. List giữ dòng request nhưng không tự cho lookup theo ID hay đảm bảo thứ tự khóa. HashMap làm được lookup nhưng không bảo đảm thứ tự key, nên em chọn TreeMap cho luồng hiện tại. putIfAbsent phát hiện trùng ID sau khi input quantity đã được kiểm tra khác null. Quan trọng là lockProducts nhận Map nhưng không tự sort lại; các caller hiện tại truyền TreeMap nên quy tắc dựa vào contract đó. Em không chọn TreeMap vì cho rằng nó luôn nhanh hơn HashMap, mà vì cần tính chất thứ tự phục vụ concurrency.” Căn cứ: [OrderService.create/cancel/lockProducts][os].

#### Q30. Authentication và Authorization là gì? Project đã có chưa?

“Authentication xác minh danh tính; authorization quyết định quyền thao tác. Project dùng đăng ký CUSTOMER, đăng nhập qua DaoAuthenticationProvider/BCrypt rồi phát JWT 15 phút bằng Nimbus. Resource Server kiểm tra chữ ký HS256, issuer, audience, expiry, subject và role; mỗi request còn kiểm tra user trong DB. CUSTOMER tạo và đọc đơn mình; ADMIN quản catalog/kho và lifecycle. Ownership lấy từ principal và query tại DB, không tin userId từ client. 401 dành cho chưa xác thực, 403 cho thiếu quyền role; đọc đơn người khác trả 404. Đây vẫn là monolith, không có refresh token hay quản lý user/role.” Căn cứ: [AuthService][authservice], [JwtConfig][jwtconfig], [SecurityConfig][securityconfig], [OrderService][os].

### 7.2. Mười câu hỏi đào sâu vào source code

#### D01. Vì sao `ProductService.update()` và `OrderService.cancel()` không gọi save?

Chúng load entity trong transaction rồi sửa managed state. Dirty checking/flush ghi UPDATE khi transaction hoàn tất; không cần gọi save chỉ để thông báo rằng field đã đổi. Điều kiện ở đây là entity còn managed và transaction thực sự áp dụng. Không được mang kết luận này sang object detached ngoài transaction. Căn cứ: [ProductService.update][ps], [OrderService.cancel][os], [IT kiểm tra dữ liệu sau cập nhật/hủy][it].

#### D02. Vì sao `OrderRepository.findByIdForUpdate()` không fetch join toàn bộ items?

Code cố ý khóa row order trước, sau đó đọc items trong transaction. Fetch join collection có thể tạo outer join, trong khi PostgreSQL có hạn chế khóa phía nullable của outer join; còn nhân số row/order cũng làm query khóa phức tạp hơn. Không suy ra mọi fetch join đều sai; đây là quyết định cho query cụ thể. Căn cứ: [comment và query OrderRepository][or], [OrderService.cancel][os].

#### D03. Chỉ cần method `lockProducts(Map<...>)` là đã bảo đảm sort chưa?

Chưa. Helper chỉ duyệt `quantities.keySet()`, không tự tạo SortedMap. Tính đúng của thứ tự khóa hiện tại đến từ create/cancel đều tạo TreeMap trước khi gọi. Nếu caller mới truyền HashMap, invariant có thể mất. Đây là chỗ có thể làm contract rõ hơn hoặc sort tại helper trong một cải tiến sau này. Căn cứ: [OrderService.create/cancel/lockProducts][os].

#### D04. Vì sao hoàn kho cần ép sang long để kiểm tra trước?

Stock và quantity đều là int. Nếu cộng bằng int ngay, tổng có thể overflow thành số âm trước khi so sánh. Code dùng `(long) stockQuantity + quantity > Integer.MAX_VALUE`, rồi mới cho phép cộng int. Ví dụ stock hiện tại đã bằng Integer.MAX_VALUE thì hủy đơn cần hoàn thêm 1 phải nhận conflict, không làm stock âm. Căn cứ: [Product.ensureStockCanBeRestored/restoreStock][product], [unit test overflow][ost].

#### D05. Vì sao response có ID trước commit? Rollback có trả lại ID đã dùng không?

IDENTITY yêu cầu DB cấp ID, nên INSERT có thể diễn ra trước khi transaction commit và service có thể tạo DTO chứa ID đó. Nếu commit thất bại thì proxy không trả thành công cho controller. Rollback không có nghĩa sequence/identity liên tục không có khoảng trống; không dùng số ID để suy ra số đơn thành công. Căn cứ: [CustomerOrder IDENTITY][order], [schema identity][schema], [OrderService.create][os], [rollback IT][it].

#### D06. Advice xử lý `OptimisticLockingFailureException` có chứng minh đã dùng optimistic locking không?

Không. Đó chỉ là nhánh dự phòng xử lý exception. Các entity hiện không có field @Version; query ghi đang dùng PESSIMISTIC_WRITE. Nếu phỏng vấn, nói đúng cơ chế được entity/repository kích hoạt, không suy ra từ tên exception trong handler. Căn cứ: [GlobalExceptionHandler.handleLockConflict][advice], [Product fields][product], [CustomerOrder fields][order], [ProductRepository lock][pr].

#### D07. `CustomerOrder.addItem()` kiểm tra `id != null` để làm gì?

Aggregate chỉ cho thêm item khi order còn là đối tượng mới và state CREATED. Sau khi đã persist và có ID, method từ chối thay đổi nội dung đơn, phù hợp API hiện không có sửa item sau đặt hàng. Nó không thay thế service guard giới hạn số dòng, chống duplicate hoặc DB unique constraint. Căn cứ: [CustomerOrder.addItem][order], [OrderService.create][os], [constraint order/product][schema], [OrderController không có API sửa item][oc].

#### D08. `getItems()` trả unmodifiable list thì Order hoàn toàn immutable phải không?

Không. Đây là view không cho caller thêm/xóa phần tử qua list đó, không phải deep copy. CustomerOrder vẫn có method cancel làm đổi state và nội bộ addItem có thể đổi collection khi còn mới. Item/Product bên trong cũng là các object, nên không thể gọi cả graph là immutable. Căn cứ: [CustomerOrder.getItems/addItem/cancel][order], [OrderItem.product][item], [Product business methods][product].

#### D09. Giá Product đổi sau khi đặt hàng thì DTO Order đọc từ đâu? Có cần tải tên Product không?

OrderResponse dùng unitPrice/subtotal đã lưu trong OrderItem và totalAmount của CustomerOrder, không tính lại từ Product.price. Response chỉ có productId, không có productName. Truy cập ID của JPA proxy thường không cần tải toàn bộ product; không nên khẳng định mỗi item chắc chắn có thêm SELECT product nếu chưa quan sát SQL. Căn cứ: [OrderItem constructor][item], [OrderResponse.from][oresp], [IT price snapshot][it].

#### D10. Vì sao số lượt test lớn hơn số method Java?

Một method parameterized chạy nhiều invocation. Ví dụ OrderStatusTest chỉ có một method nhưng kiểm tra 25 cặp trạng thái; OrderServiceTest có 20 method và 43 lượt do quantity/valid/invalid transition chạy nhiều dữ liệu. Báo cáo hiện có 871 lượt trên 46 class; đọc XML Surefire/Failsafe để biết kết quả chạy, không đếm method rồi suy ra tất cả pass. Căn cứ: [OrderStatusTest][statustest], [OrderServiceTest][ost], [README Testing](README.md#testing), [pom.xml][pom].

### 7.3. Năm điểm có thể cải thiện — chưa triển khai

Đây là các hướng trả lời khi được hỏi “nếu có thêm thời gian”, không phải tính năng đã có hay những thay đổi được thực hiện trong lần viết tài liệu này.

1. **Kiểm soát stale metadata của Product PUT.** DTO metadata không còn nhận stock nên tránh ghi đè tồn kho, nhưng tên/giá vẫn chưa có version/If-Match để phát hiện payload cũ. Có thể cân nhắc precondition khi có yêu cầu; thêm @Version mà không truyền ý định/version từ client không giải quyết mọi stale payload. Căn cứ: [ProductService.update][ps], [Product][product], [ProductRequest][preq].
2. **Chính sách lưu key.** V6 đã scope key theo user; receipt vẫn giữ vô hạn. Cần xác định retention contract trước cleanup vì xóa receipt có thể cho phép tạo lại đơn. Không nhận exactly-once trong mọi điều kiện. Căn cứ: [IdempotentOrderService][idemservice], [V6][securityschema].
3. **Vòng đời credential và chống lạm dụng.** Authentication/ownership đã có; chưa có refresh/logout/revocation từng token, đổi mật khẩu, reset password, khóa tài khoản hoặc rate limiting theo account; Nginx có throttle auth theo IP. Nếu thêm, cần thiết kế riêng và test, không nhận là chức năng hiện tại. Căn cứ phạm vi: [AuthController][authcontroller], [SecurityConfig][securityconfig], [README](README.md#design-decisions).
4. **Bổ sung scenario tích hợp ở các biên còn thiếu.** Cạnh tranh đặt hàng với update/delete, timeout riêng của product row lock và nhiều interleaving hơn. OrderIdempotencyIT đã kiểm tra unique-key lock timeout PostgreSQL thật; ApiControllerTest chỉ mock lock exception. Reversed-items là kịch bản có kiểm soát, không phải stress test. Căn cứ: [OrderIdempotencyIT.inProgressKeyTimesOutWith409ThenCanReplayAfterOwnerCommits][idemit], [ApiControllerTest.lockTimeoutReturns409][webtest], [OrderManagementIT][it], [config][config].
5. **Quan sát vận hành và timeout.** Compose đã kiểm tra HTTP health của API qua Actuator; response chỉ có status, không công khai chi tiết môi trường/database. Đã có correlation ID/MDC, log sau commit, liveness/readiness và metrics chỉ ADMIN; có thể bổ sung đo trực tiếp lock contention và alerting sau khi xác định nhu cầu. Chưa có benchmark hoặc số liệu SLA. Căn cứ health/config: [application.yml][config], [ApiDocumentationIT][apidocit]. Không được nhận đã có số liệu p95 hoặc SLA. Căn cứ hiện trạng: [compose.yaml][compose], [Dockerfile][docker], [pom.xml][pom].

### 7.4. Giới thiệu project trong khoảng 60 giây

“Em xây dựng Order Management API bằng Java 21, Spring Boot và PostgreSQL. Project có CRUD/tìm kiếm sản phẩm, phân trang, tạo đơn nhiều sản phẩm và confirm/ship/deliver; chỉ hủy từ CREATED mới hoàn kho. Em chia code thành controller, service và repository; API nhận/trả DTO, có validation và xử lý lỗi tập trung.

Điểm em tập trung là tính nhất quán tồn kho. Khi tạo đơn, service lấy pessimistic write lock trên product theo ID tăng dần, kiểm tra toàn bộ stock rồi mới trừ kho và lưu đơn trong một transaction. Khi hủy, em khóa order để tránh hoàn kho hai lần. Tiền được tính bằng BigDecimal và giá lúc đặt hàng được giữ trong item.

Về kiểm thử, em có unit test Mockito và integration test PostgreSQL/Testcontainers. Lần chạy local mới ghi nhận 871 lượt pass, gồm SQL rollback, chờ row lock và hai chiều confirm–cancel. Project có BCrypt, JWT và ownership theo CUSTOMER/ADMIN; chưa có thanh toán, refresh token hoặc số liệu hiệu năng production; em có thể trình bày rõ giới hạn đó.”

Căn cứ cho nội dung giới thiệu: [controllers][pc], [OrderController][oc], [OrderService][os], [OrderItem][item], [test PostgreSQL][it], [dependencies][pom], [review][review]. Thời gian cần luyện đọc thực tế, không coi số giây là kết quả đã đo.

### 7.5. Giới thiệu project trong khoảng 3 phút

“Em chọn project quản lý đơn hàng vì nó có bài toán CRUD dễ hiểu nhưng cũng có vấn đề backend đáng học là giữ tồn kho nhất quán khi nhiều request cùng đặt hàng. Project dùng Java 21, Spring Boot, Spring Data JPA, PostgreSQL và Maven Wrapper. Em dùng Docker Compose để chuẩn bị PostgreSQL local; migration do Flyway quản lý và Hibernate kiểm tra schema khi ứng dụng khởi động. Căn cứ: [pom.xml][pom], [compose][compose], [config][config], [migration][schema].

Về mô hình, em có Product, CustomerOrder và OrderItem. Một đơn gồm nhiều item; mỗi item giữ product, quantity, unitPrice và subtotal. Em không dùng ManyToMany trực tiếp vì quan hệ đơn–sản phẩm còn mang dữ liệu nghiệp vụ. Giá item là snapshot, nên đổi giá catalog sau này không sửa lịch sử đơn. Căn cứ: [CustomerOrder][order], [OrderItem][item], [test snapshot][it].

Về kiến trúc, controller tiếp nhận HTTP, bind và validate request DTO. Service xử lý nghiệp vụ và transaction; repository làm việc với JPA. Response cũng là DTO, không trả entity trực tiếp. Ví dụ request tạo đơn chỉ gửi ID cùng số lượng, còn giá và tổng do server quyết định. Em dùng constructor injection để dependency rõ và dễ thay bằng mock khi unit test. Căn cứ: [OrderController][oc], [CreateOrderRequest][oreq], [OrderService][os], [OrderResponse][oresp].

Phần em chú trọng nhất là concurrency. Nếu chỉ đọc stock rồi trừ trong hai transaction riêng, cả hai có thể đọc cùng số cũ. Em lấy PESSIMISTIC_WRITE trước khi kiểm tra tồn kho, và khóa nhiều product theo ID tăng dần để giảm deadlock do thứ tự ngược. Sau khi kiểm tra đủ toàn bộ món, service mới trừ stock, tạo item, cộng BigDecimal và lưu đơn. Các bước cùng một transaction. Em hiểu flush và commit là khác nhau: SQL có thể chạy trước lúc method trả về, nhưng lỗi ở bước sau vẫn phải rollback cả giao dịch. Căn cứ: [OrderService.create/lockProducts][os], [ProductRepository][pr], [OrderItem][item], [rollback IT][it].

Khi hủy đơn, em khóa order trước để hai request không cùng thấy CREATED rồi hoàn kho hai lần. Sau đó service kiểm tra trạng thái, khóa product, kiểm tra overflow, hoàn kho và chuyển CANCELLED. Lần hủy sau trả 409. Xóa product đã có lịch sử đơn cũng bị từ chối để giữ tham chiếu. Căn cứ: [OrderRepository][or], [OrderService.cancel][os], [Product.restoreStock][product], [ProductService.delete][ps].

Lifecycle còn có CREATED → CONFIRMED → SHIPPED → DELIVERED. Mỗi action khóa order trước khi kiểm tra, không trừ stock thêm. Confirm và cancel cạnh tranh thì chỉ nhánh hợp lệ theo trạng thái đã commit được tiếp tục; hai action liền nhau có thể cùng thành công nếu đúng thứ tự. Căn cứ: [OrderStatus][status], [OrderService][os], [test lifecycle concurrency][it].

Về test, Mockito giúp em kiểm tra rule nghiệp vụ nhanh nhưng không chứng minh transaction. Em dùng PostgreSQL Testcontainers để gây lỗi stock UPDATE sau khi đã INSERT đơn và kiểm tra DB rollback. Với concurrency, test giữ transaction đầu, nhìn pg_stat_activity để xác nhận request thứ hai thật sự chờ lock, rồi mới cho commit. Lần chạy local hiện có 814 lượt test pass; em không coi đó là coverage hay benchmark. Căn cứ: [unit tests][ost], [integration tests][it], [review][review].

Project có authentication JWT, authorization CUSTOMER/ADMIN và ownership tại DB; chưa có payment, refresh token, logout/revocation từng token hoặc rate limiting theo account; Nginx có throttle auth theo IP. Idempotency scope theo user và giữ receipt vô hạn; restock/adjustment có key tùy chọn từ V12. Em ưu tiên retention, vòng đời credential và chống lạm dụng khi mở rộng. Em có thể trace code và phân biệt unit mock với kiểm chứng HTTP/PostgreSQL thật. Căn cứ: [AuthService][authservice], [SecurityConfig][securityconfig], [OrderService][os], [V6][securityschema].

<a id="phan-8"></a>

## Phần 8. Trace code theo luồng cụ thể

### 8.1. Create Product

Ví dụ gửi name=Keyboard, price=29.99, stockQuantity=10 đến `POST /api/products`. Luồng không tạo order hay item. Căn cứ: [ProductController.create][pc], [ProductService.create][ps].

| Bước | File / class / method | Điều xảy ra |
| --- | --- | --- |
| 1 | [ProductController.java][pc] — `ProductController.create()`; [ProductRequest.java][preq] | MVC deserialize JSON; @Valid kiểm tra name/price/stock. Payload sai kết thúc 400 trước khi vào service. |
| 2 | [ProductService.java][ps] — `ProductService.create()` | Lời gọi qua Spring proxy bắt đầu/tham gia transaction ghi. Method này ghi đè readOnly ở class. |
| 3 | [Product.java][product] — constructor → `update()` | Tạo entity; kiểm tra dữ liệu domain, strip name, chuẩn hóa price scale 2, đặt stock. |
| 4 | [ProductRepository.java][pr] — inherited `save()` | Persist entity mới; PostgreSQL cấp identity ID. Chi tiết SQL do JPA/provider điều phối. |
| 4.1 | [ProductService.java][ps] — `create()`; [StockMovement][movement] | Ghi INITIAL_STOCK cùng transaction, trước=0, sau=stock ban đầu. |
| 5 | [ProductResponse.java][presp] — `from()` | Tạo DTO id/name/description/price/stockQuantity. |
| 6 | [ProductService.java][ps] — ranh giới proxy | Flush/commit phải thành công; nếu có lỗi, proxy ném exception thay vì trả thành công cho controller. |
| 7 | [ProductController.java][pc] — `create()` | Tạo ResponseEntity.created với Location=/api/products/{id}; MVC serialize JSON, status 201. |

Test đối chiếu: unit `createsProductAndReturnsDto`, MVC `createProductReturns201AndLocation`, DB integration `productCrudAndPaginationWorkThroughHttpAndPostgresql`. Ba test có ranh giới bằng chứng khác nhau. Căn cứ: [ProductServiceTest][pst], [ApiControllerTest][webtest], [OrderManagementIT][it].

**Trả lời ngắn khi trace:** “Controller validate DTO, service transaction tạo entity, repository persist lấy ID, mapper tạo response. Proxy commit xong thì controller mới trả 201 và Location.” [Controller][pc], [service][ps], [mapper][presp].

### 8.2. Create Order

Ví dụ minh họa giống dữ liệu unit test: Product 1 giá 0.10/stock 10, Product 2 giá 19.99/stock 5. Client gửi Product 2 quantity 2 trước, Product 1 quantity 3 sau. Kỳ vọng tổng 40.28, stock 7/3; đây là fixture minh họa, ID thực phụ thuộc DB. Căn cứ: [createsMultipleItemsUsingExactMoneyAndOrderedLocks][ost].

| Bước | File / class / method | Điều xảy ra |
| --- | --- | --- |
| 1 | [OrderController.java][oc] — `create(@Valid @RequestBody ...)`; [CreateOrderRequest][oreq] | Bind/validate list item và từng productId/quantity. |
| 2 | [OrderService.java][os] — `create()` qua proxy | Bắt đầu/tham gia transaction ghi; gọi [OrderRequestNormalizer.quantities][idemnormalizer] kiểm tra request null/rỗng, số dòng, item/ID/quantity. |
| 3 | [OrderService.java][os] — vòng build `quantities` | putIfAbsent kiểm tra trùng; TreeMap tạo thứ tự ID 1 rồi 2, không theo thứ tự client gửi. |
| 4 | [OrderService.java][os] — `lockProducts()`; [ProductRepository][pr] — `findByIdForUpdate()` | Load từng product bằng query PESSIMISTIC_WRITE; thiếu product thì ném 404-domain exception. Khóa còn giữ trong transaction. |
| 5 | [Product.java][product] — `ensureStockAvailable()` | Kiểm tra đủ cả Product 1 và 2 trước bất kỳ deductStock nào. |
| 6 | [CustomerOrder.java][order] — `create()` | State CREATED, total 0.00, createdAt=Instant.now(), collection item mới. |
| 7 | [OrderService.java][os] — vòng mutate; [Product][product] — `deductStock()` | Stock Product 1 về 7 và Product 2 về 3 trên managed entity. |
| 8 | [CustomerOrder.java][order] — `addItem()`; [OrderItem.java][item] — constructor | Gắn quan hệ hai chiều; snapshot giá; subtotal 0.30 và 39.98; cộng total thành 40.28. |
| 9 | [OrderRepository.java][or] — inherited `save()`; [CustomerOrder mapping][order] | Persist order và cascade items, cấp identity ID; UPDATE Product được dirty checking/flush ghi trong cùng transaction. |
| 10 | [OrderResponse.java][oresp] — `from()`; [OrderService][os] — transaction boundary | Map DTO; proxy hoàn tất flush/commit. Khóa được giải phóng khi transaction kết thúc. |
| 11 | [OrderController.java][oc] — `create()` | Trả 201, Location=/api/orders/{id} và DTO. |

Không có vòng “trừ kho từ frontend”, không tin giá do client gửi và không có gọi payment service. Các input không khai báo còn bị Jackson từ chối theo cấu hình. Căn cứ: [request DTO][oreq], [OrderService][os], [application.yml][config].

Test DB đối chiếu: `completeOrderLifecycleWorksThroughHttpAndPostgresql`, `largeMonetaryValuesRoundTripExactlyWithoutOverflow`. Căn cứ: [OrderManagementIT][it].

**Trả lời ngắn khi trace:** “Em xác thực input, khóa product theo ID, kiểm tra tất cả stock trước khi sửa, tạo item với giá snapshot và tổng BigDecimal, rồi lưu aggregate trong cùng transaction.” [OrderService.create][os], [OrderItem][item], [CustomerOrder][order].

### 8.3. Transaction rollback sau lỗi SQL

Đây là trace **test-only** `persistenceFailureRollsBackInventoryDeduction`, không phải một API cố ý làm hỏng DB production. Container test có Product stock=10; request mua 3. Căn cứ: [OrderManagementIT][it].

| Bước | File / class / method | State và bằng chứng |
| --- | --- | --- |
| 1 | [OrderManagementIT.java][it] — `rejectStockUpdates()` | Cài function/trigger ở DB test, ném SQLState 23514 khi UPDATE stock_quantity. Migration production không có trigger này: [schema][schema]. |
| 2 | [OrderService.java][os] — `create()` | Transaction thật load/lock product, kiểm tra đủ hàng, đổi managed stock 10 → 7, tạo order/items. |
| 3 | [OrderRepository.java][or] — `save()`; [entity identity/cascade][order] | INSERT order và items để persist/cấp ID. Chúng thuộc transaction đang mở, chưa được chốt độc lập. |
| 4 | [OrderService.java][os] — transaction flush/commit; [Product][product] | Hibernate cố UPDATE stock; trigger ném SQL error. Spring/JPA dịch lỗi; test nhận DataIntegrityViolationException. |
| 5 | Spring transaction infrastructure quanh [OrderService.create][os] | Transaction thất bại, DB rollback cả INSERT và UPDATE thuộc giao dịch; method không trả outcome thành công. |
| 6 | [OrderManagementIT.java][it] — `finally` → `allowStockUpdates()` | Dọn trigger/function kể cả khi assertion lỗi, không để các test sau chịu ảnh hưởng. |
| 7 | [OrderManagementIT.java][it] — các assertion sau lỗi | Đọc lại Product qua service thấy stock=10; orderRepository.count()=0; JdbcTemplate đếm order_items=0. Đây là đọc DB sau transaction lỗi, không phải nhìn object cũ trong Java. |

Rollback không phải một method ứng dụng tự cộng lại stock để bù trừ và cũng không bảo đảm ID liên tục không có khoảng trống. Trường hợp thiếu hàng trước mutate có trace khác ở 8.5. Căn cứ: [OrderService không có catch/bù kho trong create][os], [IDENTITY][schema], [test SQL failure][it].

**Trả lời ngắn khi trace:** “Test làm UPDATE stock thất bại sau INSERT đơn/items. Exception làm transaction rollback; sau đó em query lại thấy không có đơn/item và stock cũ vẫn còn. Như vậy em kiểm tra được tính nguyên tử với PostgreSQL thật.” [Rollback IT][it].

### 8.4. Cancel Order

Giả sử Product có stock 10, order mua 3 đã commit nên stock hiện tại 7. Request `POST /api/orders/{id}/cancel`. Căn cứ fixture: [concurrentCancellationRestoresStockOnlyOnce][it].

| Bước | File / class / method | Điều xảy ra |
| --- | --- | --- |
| 1 | [OrderController.java][oc] — `cancel()` | Nhận ID dương từ path; gọi service bean. |
| 2 | [OrderService.java][os] — `cancel()`; [OrderRepository][or] — `findByIdForUpdate()` | Transaction ghi khóa row order trước. Không có order → ResourceNotFoundException. |
| 3 | [CustomerOrder.java][order] — `ensureCancellable()` | Chỉ tiếp tục nếu CREATED; CONFIRMED/SHIPPED/DELIVERED hoặc đã CANCELLED đều nhận ConflictException trước khi khóa/hoàn product. |
| 4 | [OrderService.java][os] — đọc `order.getItems()`, build TreeMap | Lấy productId và quantity đã lưu ở item, tạo thứ tự product tăng dần. |
| 5 | [OrderService.java][os] — `lockProducts()`; [ProductRepository][pr] | Load và khóa các product cần hoàn stock trong cùng transaction. |
| 6 | [Product.java][product] — `ensureStockCanBeRestored()` | Kiểm tra mọi product có thể cộng lại mà không vượt Integer.MAX_VALUE; dùng phép cộng long để tránh overflow khi kiểm tra. |
| 7 | [Product.java][product] — `restoreStock()`; [CustomerOrder][order] — `cancel()` | Stock 7 → 10, trạng thái thành CANCELLED; không xóa order/items hay thay snapshot tài chính. |
| 8 | [OrderResponse.java][oresp] — `from()`; [OrderService][os] — boundary | Map DTO, dirty checking/flush và commit; không cần save lại managed entities một cách thủ công. |
| 9 | [OrderController.java][oc] — `cancel()` | Trả DTO 200, state CANCELLED; nếu lỗi thì advice ánh xạ tương ứng. |

Nếu một request khác hủy cùng lúc, nó chờ lock ở bước 2; sau commit của request đầu nó bị chặn ở bước 3, không chạy bước 7 lần nữa. Nếu ghi stock bị lỗi, rollback phải giữ order CREATED cùng stock trước cancel. Căn cứ: [OrderRepository][or], [OrderService.cancel][os], [hai IT concurrency/rollback cancel][it].

**Trả lời ngắn khi trace:** “Em khóa đơn trước khi đọc state, sau đó khóa sản phẩm theo ID, kiểm tra overflow rồi hoàn kho và đổi status trong cùng transaction. Lần hủy sau không vượt qua kiểm tra trạng thái.” [Cancel][os], [state guard][order].

### 8.5. Insufficient Stock Error

Giả sử productId=1 có stock=1; client đặt quantity=2. Quantity vẫn hợp lệ về format/range, nhưng không đủ so với dữ liệu DB. Căn cứ rule: [CreateOrderRequest][oreq], [Product.ensureStockAvailable][product].

| Bước | File / class / method | Điều xảy ra |
| --- | --- | --- |
| 1 | [OrderController.java][oc] — `create()` | JSON/quantity vượt qua validation vì 2 là số dương và nằm trong giới hạn. |
| 2 | [OrderService.java][os] — `create()`/`lockProducts()` | Input/duplicate hợp lệ; product được load bằng write lock trong transaction. |
| 3 | [Product.java][product] — `ensureStockAvailable(2)` | Phát hiện stockQuantity 1 < 2, ném ConflictException có requested/available. |
| 4 | [OrderService.java][os] — exception thoát method/proxy | Chưa vào vòng deductStock, chưa tạo/lưu đơn. Transaction kết thúc theo rule rollback và giải phóng lock; không có bước tự restore vì chưa trừ. |
| 5 | [GlobalExceptionHandler.java][advice] — `handleConflict()` → `error()`/`body()` | Tạo ApiError status 409, path /api/orders, message nghiệp vụ và fieldErrors rỗng. |
| 6 | [ApiError.java][apierror] / Spring MVC | Serialize response; client nhận 409 và stock vẫn 1. |

Ví dụ response có timestamp minh họa, đúng cấu trúc do advice tạo:

```json
{
  "timestamp": "2026-11-12T05:00:00Z",
  "status": 409,
  "error": "Conflict",
  "message": "Insufficient stock for product 1: requested 2, available 1",
  "path": "/api/orders",
  "fieldErrors": []
}
```

Căn cứ nội dung response: [Product message][product], [handler][advice], [ApiError][apierror]. Test đối chiếu: unit `insufficientStockDoesNotChangeOtherProducts`, IT `insufficientStockOnSecondProductLeavesNoPartialOrder`, HTTP tích hợp `duplicateProductsAndInsufficientStockHaveCorrectHttpStatuses`. Căn cứ: [OrderServiceTest][ost], [OrderManagementIT][it].

**Trả lời ngắn khi trace:** “Quantity=2 hợp lệ về đầu vào nhưng có thể vượt stock trong DB. Sau khi khóa product, service kiểm tra và ném conflict trước khi mutate. Proxy kết thúc transaction, advice trả 409; không có đơn hoặc tồn kho dở dang.” [Request][oreq], [service][os], [product guard][product], [advice][advice].

### 8.6. Trace Confirm → Ship → Deliver và cuộc đua với Cancel

Ví dụ order mua 3 từ stock 10 đã commit ở CREATED, stock còn 7. HTTP client gọi POST /api/orders/{id}/confirm, sau đó /ship, /deliver; không có body hoặc total do client gửi. Căn cứ: [OrderController][oc], [requests.http][requests].

| Bước | File, class, method | Hành vi |
| --- | --- | --- |
| 1 | OrderController.confirm/ship/deliver | Validate ID dương rồi gọi service bean tương ứng. |
| 2 | OrderService.confirm/ship/deliver | Spring proxy mở transaction ghi, gọi private findForUpdate. |
| 3 | OrderRepository.findByIdForUpdate | PESSIMISTIC_WRITE trên row order; thiếu order → 404; cạnh tranh → chờ lock. |
| 4 | CustomerOrder.confirm/ship/deliver → transitionTo → ensureTransitionAllowed | OrderStatus.canTransitionTo kiểm tra đúng cạnh; sai → ConflictException/409 trước mutate. |
| 5 | CustomerOrder.status; OrderResponse.from | Đổi enum, map DTO trong transaction; không gọi deductStock/restoreStock. |
| 6 | Transaction interceptor / Hibernate | Dirty checking flush UPDATE status, commit rồi mới giải phóng lock; lỗi SQL → rollback. |
| 7 | Controller / GlobalExceptionHandler | Thành công 200, lỗi state 409, not-found 404; response giữ items/total/createdAt. |

Căn cứ các bước: [OrderController][oc], [OrderService][os], [OrderRepository][or], [CustomerOrder][order], [OrderStatus][status], [OrderResponse][oresp], [advice][advice]; kết quả persist/rollback được kiểm tra bởi fulfillmentLifecyclePersistsWithoutFurtherStockOrMoneyChanges và failedLifecycleWriteRollsBackAndCanBeRetried trong [OrderManagementIT][it].

Nếu confirm commit trước, cancel đang chờ khóa order sẽ đọc CONFIRMED và dừng trước productRepository, stock vẫn 7. Nếu cancel commit trước, confirm đọc CANCELLED và dừng, stock về 10 đúng một lần. Hai IT case giữ transaction đầu bằng latch, quan sát pg_stat_activity.wait_event_type=Lock, rồi cho commit và kiểm tra DB. Không dùng sleep một mình làm bằng chứng. Căn cứ: [concurrentConfirmAndCancelRespectTheCommittedWinner / overlapTransactions][it].

**Trả lời ngắn khi trace:** “Request qua controller vào public transactional service, lấy khóa order rồi mới kiểm tra enum transition. Chỉ cập nhật status và map DTO; flush/commit ghi DB. Các request sau quyết định theo state đã commit, còn stock chỉ thay ở create hoặc cancel hợp lệ.” [OrderService][os], [CustomerOrder][order], [test DB thật][it].

### 8.7. Trace Restock và lịch sử tồn kho

Request POST /api/products/{id}/restock với quantity=5, reason=Supplier delivery đi vào ProductController.restock; @Valid kiểm tra số dương/reason. ProductService.restock qua Spring proxy mở transaction, kiểm tra input khi gọi trực tiếp, findForUpdate lấy PESSIMISTIC_WRITE trên product. Với stock 10, code nhớ before=10, restoreStock kiểm tra (long)10+5 không vượt MAX rồi đặt 15. StockMovement.restock chụp delta=5/before=10/after=15/reason, repository INSERT trong giao dịch đó. Hibernate flush UPDATE stock, commit cả hai hoặc rollback cả hai nếu có lỗi. Response là ProductResponse 200, không trả entity. Căn cứ: [ProductController][pc], [ProductService][ps], [Product][product], [StockMovement][movement], [InventoryManagementIT][inventoryit].

GET /api/products/{id}/stock-movements kiểm tra ID, page/size/sort, service kiểm tra product tồn tại, repository findByProductId với Pageable lọc/phân trang tại DB. DTO chỉ map trang trả về; default createdAt DESC, id DESC. Legacy chưa có lịch sử trả trang rỗng; không tồn tại trả 404. Căn cứ: [StockMovementQuery][movementquery], [StockMovementRepository][movementrepo], [StockMovementResponse][movementresponse], [ProductService.stockMovements][ps], [historyPaginationUsesChronologicalIdTieBreakerAndProductFilter][inventoryit].

### 8.8. Trace tạo đơn có Idempotency-Key và các test mới

**Nền tảng:** Pessimistic product lock ngăn mua quá tồn kho, nhưng hai request hợp lệ vẫn có thể tạo hai đơn liên tiếp. Idempotency key cho biết chúng là retry của cùng một ý định tạo đơn. Ví dụ stock=10, mua 2: cùng key gửi hai lần thì chỉ còn 8, không phải 6. Key khác là ý định mới. Căn cứ: [OrderController.create][oc], [IdempotentOrderService.create][idemservice], [OrderService.create][os].

| Bước | File/class/method | Hành vi |
| --- | --- | --- |
| 1 | [OrderController.create][oc] | @Valid kiểm tra body. Không có header thì dùng OrderService như trước. Có header thì gọi IdempotentOrderService qua proxy. |
| 2 | [IdempotentOrderService.create][idemservice] | Mở transaction READ_COMMITTED; CurrentUser xác định scope user_id; kiểm tra key 1–128 ký tự ASCII cho phép, không trim hoặc đổi hoa thường. |
| 3 | [OrderRequestNormalizer.canonicalPayload/quantities][idemnormalizer] | Kiểm tra item/quantity/duplicate, TreeMap sắp ID; tạo chuỗi v1|1:2;9:3;. Lưu toàn chuỗi thay vì hash nên không có vấn đề collision của hash. Đổi thứ tự item vẫn cùng payload. |
| 4 | [OrderIdempotencyRepository.claim][idemrepo] | INSERT ... ON CONFLICT DO NOTHING trên unique partial index (user_id, idempotency_key) từ V6; xảy ra trước mọi product lock. Unique index của PostgreSQL chờ transaction đang dùng cùng user/key. |
| 5a | [IdempotentOrderService.create][idemservice], [OrderService.create][os] | Claim thành công: gọi bean OrderService qua proxy; REQUIRED tham gia cùng transaction. Khóa Product theo ID, tính tiền, ghi Order/items/journal như trước. |
| 6a | [OrderIdempotencyRepository.complete][idemrepo] | Ghi order_id và JSON snapshot của OrderResponse. JdbcTemplate và Hibernate dùng cùng datasource connection/transaction; lỗi ở bất kỳ write/flush/commit nào rollback cả key lẫn nghiệp vụ. |
| 7a | [Migration V5][idemschema], [V6][securityschema] | Deferred constraint trigger kiểm tra trạng thái row cuối transaction; không cho commit claim thiếu order/response. Proxy commit xong controller mới trả 201, Location, Idempotency-Replayed=false. |
| 5b | [OrderIdempotencyRepository.findCompleted][idemrepo] | Claim không insert vì key đã commit: chạy SELECT ở statement mới, lấy snapshot READ COMMITTED mới. Không dùng snapshot cũ của INSERT, không catch unique exception rồi query trong transaction đã abort. |
| 6b | [IdempotentOrderService.create][idemservice], [OrderController][oc] | Payload khác hợp lệ → 409; giống → deserialize snapshot, trả 200/Location/Idempotency-Replayed=true. Không gọi OrderService nên không đổi stock hoặc trạng thái. |

Nếu transaction trước rollback, request đang chờ có thể INSERT thành công rồi tự tạo Order. Nếu trước commit nhưng response bị mất trên mạng, retry đọc receipt đã commit. Nếu Order bị hủy sau đó, retry vẫn trả snapshot CREATED gốc, không hồi sinh Order; GET Order mới phản ánh CANCELLED. Căn cứ: [repository][idemrepo], [service][idemservice], [OrderIdempotencyIT][idemit].

**Key đang xử lý hoặc thất bại:** Không commit trạng thái PROCESSING, không lưu lỗi để cache. Claim thất bại rollback; key có thể dùng lại. Wait lock quá 5 giây trả 409 để retry theo cấu hình hiện tại. Disconnect/crash rollback giải phóng claim chưa commit. Một session vẫn sống nhưng treo cần timeout database/biện pháp vận hành; không có lease tự cướp giao dịch đang sống. Key đã commit giữ vô hạn, chưa có cleanup; từ V6 namespace là user_id lấy từ principal, không phải payload. Căn cứ: [V6][securityschema], [CurrentUser][currentuser]. Không hứa exactly-once cho mọi tình huống. Căn cứ: [application.yml][config], [V5][idemschema], [README](README.md#idempotent-order-creation).

**Trả lời phỏng vấn ngắn:** “Em dùng unique key trong PostgreSQL, claim bằng ON CONFLICT trước khi khóa Product. Request thắng tạo đơn trong cùng transaction với stock, journal và response snapshot. Request trùng chờ DB rồi đọc kết quả đã commit bằng SELECT mới, không trừ kho thêm. Nếu giao dịch đầu rollback, request chờ có thể tiếp quản. Lần đầu trả 201, retry cùng nội dung trả 200, khác nội dung trả 409. Key không thay thế authentication và chỉ deduplicate khi receipt còn được giữ.” Căn cứ: [IdempotentOrderService][idemservice], [repository][idemrepo], [integration test][idemit].

#### Test mới: unit test với mock repository

[IdempotentOrderServiceTest][idemunit] dùng ObjectMapper thật và mock repository/OrderService; không chứng minh SQL transaction hay lock.

| Method | Điều được kiểm tra |
| --- | --- |
| claimsThenCreatesAndStoresOriginalResponse | inOrder kiểm tra claim trước create rồi complete; snapshot được serialize. |
| replaysStoredSnapshotWithoutCreatingOrReadingCurrentOrder | Trả snapshot, không tương tác OrderService, không ghi complete. |
| differentPayloadConflictsWithoutCallingOrderService | Canonical payload khác gây conflict, không tạo đơn. |
| itemOrderDoesNotChangeCanonicalPayload | Gửi 9 trước 1 nhưng chuỗi khóa/payload theo 1 rồi 9. |
| rejectsInvalidKeyBeforeDatabaseAccess | Null/rỗng/space/comma/slash/Unicode/tab bị chặn trước repository. |
| rejectsKeyLongerThan128Characters | Chặn 129 ký tự trước DB. |
| accepts128CharacterKeyWithSupportedPunctuation | Chấp nhận đúng biên và dấu cho phép. |
| rejectsDuplicateItemsBeforeClaimingKey | Duplicate vẫn 400, không claim. |
| propagatesOrderFailureWithoutCompletingReservation | Exception thoát, không complete; mock không chứng minh rollback thực. |
| serializationFailureBecomesRuntimeFailureForRollback | Lỗi Jackson được bọc RuntimeException để transaction rollback; bằng chứng rollback DB nằm ở IT. |

#### Test mới: MVC slice

[OrderIdempotencyControllerTest][idemweb] dùng controller và IdempotentOrderService thật, nhưng mock OrderService và JDBC repository. Khác ApiControllerTest mock cả service; cả hai vẫn không có DB/transaction thật.

| Method | Điều được kiểm tra |
| --- | --- |
| firstKeyedRequestReturns201AndReplayFlag | 201, Location và replay=false. |
| retryReturns200LocationAndStoredResponse | 200, Location, replay=true và snapshot. |
| changedPayloadReturns409WithStandardError | 409 và cấu trúc error chung. |
| invalidHeaderReturns400 | Header rỗng/space/comma/slash không hợp lệ. |
| multipleKeyHeadersAreRejected | Hai giá trị header không được chọn tùy tiện. |
| beanValidationStillRunsBeforeClaimingKey | Quantity 0 trả field error trước claim. |
| lockTimeoutReturnsRetryable409 | Mock lock exception được advice trả 409. |
| missingHeaderKeepsExisting201Behavior | Luồng cũ 201, không đụng idempotency repository. |

#### Test mới: PostgreSQL integration

[OrderIdempotencyIT][idemit] dùng Spring context, MockMvc, proxy transaction và PostgreSQL Testcontainers thật; không đặt @Transactional ở test class. Các assert hậu lỗi đọc lại dữ liệu đã persist.

| Method | Bằng chứng |
| --- | --- |
| firstHttpRequestCommitsKeyOrderStockAndMovement | HTTP 201 và receipt/order/items/stock/deduction thực trong DB. |
| retryHttpRequestReturnsOriginalSnapshotEvenAfterCancellationAndPriceChange | Hủy đơn, đổi giá rồi retry vẫn trả snapshot cũ; không thêm deduction/order. |
| changedPayloadReturns409AndLeavesOriginalResultIntact | HTTP 409, receipt gốc vẫn replay được. |
| reorderedItemsWhitespaceAndJsonPropertyOrderReplaySameOrder | Hai sản phẩm, đảo item/property và whitespace vẫn 200, một order/receipt. |
| simultaneousSameKeyWaitsForCommitThenReplaysWithoutExtraDeduction | Worker đầu giữ transaction; pg_stat_activity xác nhận worker sau chờ unique-key lock; commit rồi một create/một replay. |
| simultaneousDifferentPayloadWaitsThenConflicts | Payload khác cũng chờ unique-key trước; sau commit trả conflict, không ghi kho thêm. |
| waitingRequestTakesOverWhenFirstTransactionRollsBack | Rollback owner sau khi đã tạo Order/journal; worker chờ tạo Order mới, chỉ một kết quả persist. ID sequence có thể có gap do rollback. |
| inProgressKeyTimesOutWith409ThenCanReplayAfterOwnerCommits | Giữ owner thật; HTTP request thứ hai timeout khóa PostgreSQL và nhận 409; owner commit rồi retry thành công. Repository dùng SQLErrorCodeSQLExceptionTranslator cho PostgreSQL để SQLSTATE 55P03 thành CannotAcquireLockException; translator JDBC mặc định đã trả UncategorizedSQLException/500 trước khi được sửa. |
| insufficientStockRollsBackKeyAndSamePayloadCanRetryAfterRestock | Sau lỗi thiếu kho không còn key/order/items/deduction; nhập kho rồi retry cùng key/payload tạo được. |
| lateSqlFailureRollsBackKeyOrderStockAndJournalThenAllowsRetry | Trigger làm UPDATE receipt hoặc UPDATE stock thất bại; mọi dữ liệu mới rollback, bỏ trigger rồi retry được. |
| databaseRefusesToCommitIncompleteReservation | Cố commit claim thiếu response/order bị deferred trigger từ chối; key dùng lại được. |
| keyIsCaseSensitiveAndNoHeaderStillCreatesDistinctOrders | Key và key khác nhau; hai request không header vẫn tạo thêm hai Order. |
| migrationPreservesLegacyOrdersAndDoesNotInventKeys | Migrate V4→V5 giữ Order cũ, không backfill key; trigger vẫn đúng trong schema riêng. |

Overlap helper dùng TransactionTemplate bên ngoài chỉ để trì hoãn commit/rollback worker đầu và quan sát worker sau chờ DB. Test lỗi SQL độc lập kiểm tra transaction boundary thực của public service. Đây là kịch bản concurrency có kiểm soát, không phải stress test, restart test hay chứng minh mọi interleaving. Căn cứ: [OrderIdempotencyIT.overlap][idemit].

### 8.9. OpenAPI, Swagger UI và demo

[pom.xml][pom] dùng Boot 3.5.16 và springdoc-openapi 2.10.0 (dải tương thích Boot 3.5 theo tài liệu springdoc). [OpenApiConfig][openapiconfig] khai báo metadata và response lỗi tái sử dụng; [ProductController][pc]/[OrderController][oc] mô tả operation, query/header/status; các DTO dùng @Schema cùng Jakarta Validation. Tên CreateOrderItem khác OrderItemResponse để hai nested record Item không đè schema nhau. Annotation tài liệu không thay thế validation hoặc transaction. Căn cứ: [CreateOrderRequest][oreq], [OrderResponse][oresp], [cấu hình][config].

Swagger UI ở /swagger-ui/index.html dùng /v3/api-docs; có thể tắt cả hai bằng API_DOCS_ENABLED=false. Chỉ expose Actuator health, hide details/components, không expose env/configprops/metrics/beans hoặc JMX endpoint. Health UP chỉ là trạng thái kỹ thuật, không chứng minh stock logic đúng. Compose app profile đã có API healthcheck; default vẫn chỉ chạy PostgreSQL. Căn cứ: [config][config], [compose][compose].

[scripts/demo.ps1][demoscript] chỉ chạy khi người dùng gọi, chỉ chấp nhận URL loopback và tạo dữ liệu qua HTTP API. Script prompt credential ADMIN, đăng ký CUSTOMER mới; mỗi lần thêm một CUSTOMER, hai Product tên riêng/hai Order. Đơn đầu có key đi qua retry→confirm→ship→deliver; sau đó minh họa listing/search, deactivate/ẩn public, adjustment âm/dương và restock khi inactive, reactivate, retry key đã rollback và cancel đơn thứ hai. Stock cuối22 và7 movement cho keyboard; kiểm tra đủ chuỗi +20,-2,-3,+5,+2,-1,+1. Không có startup seed hoặc backfill production. Script in ID thực tế, không in password/token; sample ID trong Swagger không phải dữ liệu đã tồn tại.

[ApiDocumentationIT][apidocit] dùng PostgreSQL Testcontainers và TestRestTemplate qua server random port, không mock service/repository:

| Method | Điều được kiểm tra |
| --- | --- |
| specificationDocumentsAllBusinessOperationsAndResolvesEveryLocalReference | Có đủ 18 operation/14 path, summary/tag/error, và mọi $ref nội bộ resolve được. |
| creationDocumentsOptionalKeyReplayHeadersAndDistinctRequestResponseItems | Key tùy chọn/giới hạn 128 ký tự, 200/201/409 và headers; schema item request/response không trùng. |
| documentationIncludesValidationPaginationLifecycleAndSharedErrorSchemas | Giá/name/item/reason/page size, query parameters, lifecycle conflict, ApiError và DELETE 204 không có body. |
| swaggerUiHtmlAssetsAndConfigurationAreServedOverHttp | HTML, bundle JavaScript và swagger-config được serve qua HTTP; UI trỏ spec của project. |
| healthExposesStatusAndPublicProbeNamesWithoutDetailsOrDemoData | Health chỉ có status UP; DB mới không tự có demo Product. |
| otherActuatorEndpointsAreNotExposed | env/configprops/beans/metrics/info/heapdump/loggers không expose; anonymous nhận 401 bởi security trước khi routing. |

JUnit kiểm tra HTTP/spec/resource, không render browser. Smoke check ngày 18/11/2026 chạy Compose API/PostgreSQL, bootstrap ADMIN do operator cấp, demo CUSTOMER/ADMIN và Chrome headless render 15 operation cùng Authorize. Sau khi bỏ bootstrap password và recreate API, admin login và token trước restart vẫn hoạt động. Các smoke check không được cộng vào JUnit; không phải benchmark. Căn cứ quy trình: [demo script][demoscript], [Compose][compose], [README Testing](README.md#testing).

### 8.10. Spring Security, BCrypt, JWT và ownership

**Từ nền tảng:** Đăng nhập giống xuất trình giấy tờ để nhận thẻ ra vào ngắn hạn. BCrypt lưu dấu kiểm tra một chiều có salt, không lưu password gốc và không giải mã để đăng nhập. JWT là thẻ có chữ ký, không phải dữ liệu mã hóa: ai giữ token đều có thể sử dụng cho đến khi hết hạn. Thư viện Spring/Nimbus ký và xác minh; code không tự viết thuật toán. Căn cứ: [JwtConfig][jwtconfig], [TokenService][tokenservice], [AuthService][authservice].

**Lựa chọn cho monolith:** Boot 3.5.16 quản lý Security 6.5.11; starter Resource Server kéo JOSE/Nimbus tương thích. HS256 dùng một secret tối thiểu 32 byte random trong môi trường, không có default. Issuer/audience cố định, sub là ID dương, role enum, iat/exp bắt buộc; TTL mặc định 15 phút (config cho phép 1 phút–1 giờ), clock skew 30 giây. JWT không chứa password, hash hay email. Mỗi bearer request kiểm tra user tồn tại và role khớp DB: stateless nghĩa là không có HTTP session, không có nghĩa không query DB. Căn cứ: [pom.xml][pom], [JwtProperties][jwtproperties], [JwtConfig][jwtconfig], [SecurityConfig][securityconfig].

**Trace đăng ký:** POST /api/auth/register → AuthController nhận RegisterRequest @Valid → AuthService kiểm tra lại validation/UTF-8 byte → kiểm tra email → PasswordEncoder.encode → AppUser.customer → saveAndFlush trong transaction → UserResponse 201, không password/hash. Email strip/lowercase; password giữ nguyên khoảng trắng, 12–72 ký tự và <=72 byte UTF-8. Unique email ở DB chặn race, advice trả 409. Body không có role; Jackson chặn field ADMIN lạ. Căn cứ: [RegisterRequest][registerrequest], [AuthController][authcontroller], [AuthService][authservice], [AppUser][appuser], [V6][securityschema], [advice][advice].

**Trace đăng nhập:** LoginRequest → AuthService.login read-only transaction → AuthenticationManager/DaoAuthenticationProvider → UserDetailsService đọc email đã normalize → BCrypt matches → TokenService.issue → 200 Bearer token, expiresIn=900, user DTO, Cache-Control:no-store. Email không tồn tại/sai password cùng thông báo 401; lỗi hạ tầng authentication trả 500 chung. Không cookie/session, không refresh/logout. Căn cứ: [LoginRequest][loginrequest], [AuthService][authservice], [JwtConfig][jwtconfig], [TokenService][tokenservice], [SecurityErrorHandler][securityerrors], [advice][advice].

**Trace request bảo vệ:** BearerTokenAuthenticationFilter của framework → JwtDecoder kiểm tra chữ ký/algorithm/claims → converter kiểm tra user/role DB → SecurityContext → route role → controller → proxy @PreAuthorize → service. GET order dùng findByIdAndUserId cho CUSTOMER, không fetch mọi order rồi lọc. Owner khi create lấy từ CurrentUser, không request. ADMIN được đọc mọi order và thực hiện confirm/ship/deliver/cancel/restock; CUSTOMER chỉ tạo/đọc đơn mình. Catalog GET public. Căn cứ: [SecurityConfig][securityconfig], [CurrentUser][currentuser], [OrderService][os], [OrderRepository][or], [ProductService][ps].

**401/403/404:** Không có token, token sai/hết hạn hoặc user/role không còn hợp lệ →401 có WWW-Authenticate Bearer. Đã xác thực nhưng thiếu role →403. CUSTOMER hỏi đơn người khác hoặc legacy owner null →404 như đơn không tồn tại. Security error handler dùng cùng ApiError vì lỗi filter xảy ra trước MVC advice. Database authentication outage →500 chung, không tiết lộ nội dung SQL/token. Căn cứ: [SecurityErrorHandler][securityerrors], [advice][advice], [SecurityConfig][securityconfig], [OrderService][os].

**Dữ liệu cũ và concurrency:** V6 chỉ thêm schema, không sửa migration cũ, không invent user/owner. Owner nullable cho legacy; order mới luôn gắn principal. Receipt cũ user null giữ nguyên, không cho CUSTOMER nhận lại. Key mới unique theo (user_id,key); claim trước khóa product, các thứ tự khóa/state/stock/journal trước đây vẫn giữ. Không khóa user row mỗi request. Căn cứ: [V6][securityschema], [OrderIdempotencyRepository][idemrepo], [IdempotentOrderService][idemservice], [OrderService][os].

**Khởi tạo ADMIN:** Mặc định không tạo tài khoản. Operator tự bật bootstrap và cấp email/password môi trường; component dùng BCrypt trong transaction, từ chối promote CUSTOMER, không reset ADMIN sẵn có. Sau lần đầu tắt flag/xóa bootstrap password. init-local chỉ sinh signing secret local chưa có, không xoay key ngầm hoặc in secret. Căn cứ: [AdminBootstrap][adminbootstrap], [init-local.ps1][initlocal], [.env.example][env].

**CSRF và giới hạn:** CSRF disable vì API chỉ nhận Authorization Bearer do caller thêm rõ ràng, không dựa cookie tự gửi; nếu thêm cookie auth cần đánh giá lại. Không bật CORS permissive. Public docs/catalog vẫn có thể trả 401 nếu caller cố gửi token sai. Chưa có rate limiting, refresh/logout, revoke từng token, rotate key nhiều khóa, đổi/reset password hoặc role administration. Không dùng HTTP local làm khuyến nghị production; deployment thật cần HTTPS và quản lý secret phù hợp. Căn cứ hiện trạng: [SecurityConfig][securityconfig], [AuthController][authcontroller], [config][config].

**Câu trả lời 30–60 giây:** “Em giữ ứng dụng monolith và dùng Resource Server chuẩn của Spring thay vì tự viết JWT filter. Password dùng BCrypt cost 12, key random từ môi trường, token 15 phút có kiểm tra issuer/audience/expiry. CUSTOMER được tạo và xem đơn mình; ADMIN quản catalog, kho và trạng thái. Owner lấy từ principal và lọc tại database, nên token hợp lệ không đủ xem đơn người khác. V6 giữ order cũ owner null cho admin xử lý và scope idempotency theo user. Test HTTP thật với PostgreSQL kiểm tra cả role lẫn ownership; mock không chứng minh được điều đó.” [JwtConfig][jwtconfig], [SecurityConfig][securityconfig], [V6][securityschema], [AuthenticationAuthorizationIT][authit].

#### Đọc từng security test

Unit test không mở transaction PostgreSQL. JwtConfigTest dùng Nimbus thật nhưng không có HTTP/DB. MVC slice dùng security filter thật với service/repository/decoder mock. AuthenticationAuthorizationIT gọi HTTP socket thật, Spring bean thật và PostgreSQL Testcontainers. Bốn business IT cũ dùng AuthenticatedIntegrationTest thiết lập identity test rõ ràng và truyền SecurityContext cho worker; chúng không thay thế kiểm tra chữ ký JWT qua HTTP. Căn cứ: [AuthServiceTest][authunit], [JwtConfigTest][jwttest], [SecurityControllerTest][securityweb], [AuthenticationAuthorizationIT][authit], [AuthenticatedIntegrationTest][authenticatedbase], [JwtTestProperties][jwtfixture], [TestSecurity][testsecurity].

**[AuthServiceTest][authunit]**

| Method | Điều kiểm tra / giới hạn bằng chứng |
| --- | --- |
| `registrationNormalizesEmailAssignsCustomerAndDelegatesHashing` | Email normalize, luôn CUSTOMER; encoder mock được gọi, entity giữ hash và response an toàn. |
| `duplicateEmailDoesNotHashOrCreateAccount` | Email có sẵn gây conflict trước encoder hoặc save. |
| `rejectsInvalidRegistrationPasswordBeforePersistence` | 4 password rỗng/ngắn/trắng không đến repository. |
| `rejectsUtf8PasswordOver72BytesDespiteValidCharacterLength` | Unicode chưa quá giới hạn ký tự nhưng quá 72 byte bị chặn trước hash. |
| `preservesPasswordWhitespaceInsteadOfSilentlyNormalizingIt` | Encoder nhận nguyên password có khoảng trắng. |
| `successfulLoginUsesAuthenticationManagerAndIssuesTokenForAuthenticatedId` | Manager nhận email chuẩn hóa; token phát cho ID xác thực, không email nhập từ client. |
| `failedLoginDoesNotIssueToken` | Manager ném BadCredentials, không tìm user hoặc phát token. |
| `credentialsAndTokenDtoToStringDoNotLeakSecrets` | toString request/token không đưa credential/token vào log. |

**[AdminBootstrapTest][bootstraptest]**

| Method | Điều kiểm tra / giới hạn bằng chứng |
| --- | --- |
| `explicitBootstrapCreatesAdminWithEncodedPassword` | Bootstrap được gọi chủ động tạo ADMIN và delegate BCrypt encoding. |
| `refusesToPromoteCustomer` | Email trùng CUSTOMER bị từ chối, không nâng role. |
| `existingAdminPasswordIsNeverResetByStartup` | ADMIN có sẵn không encode/save password mới. |
| `invalidConfigurationFailsWithoutLeakingPassword` | Config bootstrap sai bị chặn, exception không chứa password. |

**[JwtConfigTest][jwttest]**

| Method | Điều kiểm tra / giới hạn bằng chứng |
| --- | --- |
| `issuesHs256TokenWithStableUserIdRoleIssuerAudienceAndExpiry` | Encoder/decoder Nimbus thật xác nhận HS256, ID/role/issuer/audience/expiry và không chứa password/email. |
| `rejectsInvalidAccessTokenClaims` | 8 trường hợp exp/issuer/audience/sub/role/thiếu claim/iat tương lai bị decoder từ chối. |
| `rejectsTamperedSignature` | Sửa chữ ký token thật làm decode thất bại. |
| `decoderRejectsOtherAlgorithmsEvenUsingTheSameKeyMaterial` | HS384 cùng key vẫn bị từ chối vì decoder chỉ HS256. |
| `rejectsMissingOrMalformedSigningSecret` | Thiếu key hoặc Base64 sai làm cấu hình thất bại. |
| `rejectsWeakSigningKeyWithoutIncludingItsValueInError` | Key dưới 32 byte bị từ chối, không lộ giá trị. |

**[SecurityControllerTest][securityweb]**

| Method | Điều kiểm tra / giới hạn bằng chứng |
| --- | --- |
| `unauthenticatedProtectedRequestsReturn401BeforeBusinessLogic` | 9 route bảo vệ trả 401 trước service. |
| `customerCannotPerformAdministrativeOperations` | 9 action ADMIN trả 403 với identity CUSTOMER. |
| `authenticationDatabaseFailureIs500RatherThanMisleading401` | DB converter ném lỗi, filter trả generic 500 thay 401. |
| `loginBackendFailureIs500AndDoesNotRevealDetails` | Manager backend failure trả 500, không tiết lộ lỗi nội bộ. |
| `catalogReadRemainsPublic` | GET catalog không token vẫn 200. |
| `invalidBearerTokenReturnsGeneric401WithoutLeakingToken` | Decoder mock báo token sai, error JSON 401 không echo token. |
| `registrationRejectsClientSelectedAdminRoleBeforeService` | Unknown role ADMIN trong JSON bị 400 trước AuthService. |
| `loginFailuresHaveSameGenericMessageAnd401Status` | BadCredentials có response 401 chung. |
| `malformedRegistrationIsValidatedWithoutAuthentication` | Register public vẫn @Valid và 400. |

**[AuthenticationAuthorizationIT][authit]**

| Method | Điều kiểm tra / giới hạn bằng chứng |
| --- | --- |
| `registrationStoresSaltedBcryptAndReturnsOnlySafeCustomerFields` | HTTP register 201; PostgreSQL chứa BCrypt cost12, matches thật, salt khác hash account khác, DTO không hash. |
| `duplicateNormalizedEmailAndClientSelectedAdminAreRejected` | Email normalize trùng 409; chọn ADMIN 400 và không thêm admin. |
| `concurrentRegistrationHasOneSuccessAndOneConflict` | Hai HTTP đăng ký cùng email: 201/409, DB chỉ một account; không chứng minh mọi interleaving. |
| `utf8PasswordLimitAndDtoValidationReturn400WithoutPersistingUser` | Password ngắn/dài/quá byte 400; không insert account. |
| `loginIsStatelessAndInvalidCredentialsUseSameGeneric401` | Login thật 200/no-store/không Set-Cookie, JWT sub đúng; sai password/email lạ chung 401 và request không token không được coi đã login. |
| `customerOwnsCreatedOrderAndOtherCustomerCannotReadIt` | Owner trong DB/response đúng; owner và ADMIN GET200, CUSTOMER khác GET404. |
| `requestCannotAssignAnotherOwner` | Client userId gây 400; order/stock không thay đổi. |
| `customerIsForbiddenFromAdminOperationsEvenWithValidJwt` | JWT CUSTOMER thật bị403 ở9 action catalog/inventory/lifecycle. |
| `adminCanRestockAndAdvanceOrCancelCustomerOrdersWithoutChangingBusinessRules` | ADMIN hủy customer order một lần, lặp409, fulfillment không trừ thêm, restock đúng stock. |
| `serviceMethodAuthorizationCannotBeBypassedByCallingBeansDirectly` | Gọi Spring service proxy trực tiếp bằng CUSTOMER vẫn không restock/cancel được. |
| `sameIdempotencyKeyIsIsolatedPerUserAndStillReplaysWithoutExtraStockWrite` | Một user replay200, đổi payload409; user khác cùng key tạo order riêng201, stock/receipt đúng. |
| `concurrentSameUserAndKeyProducesOneOrderWithOneReplay` | Hai HTTP cùng user/key trả201/200 cùng order, stock chỉ trừ một lần; kiểm tra wait lock có kiểm soát vẫn ở OrderIdempotencyIT. |
| `unauthorizedAttemptDoesNotConsumeIdempotencyKeyOrChangeStock` | 401 không claim key/đổi stock; login retry cùng key tạo được. |
| `legacyUnownedOrdersAreAdminOnlyAndCanStillBeCancelled` | Legacy owner null ẩn với CUSTOMER, ADMIN đọc/hủy được. |
| `invalidJwtOrStaleIdentityReturns401` | 7 kịch bản token expired/saiissuer/audience/chữký/thiếuexp hoặc user bị xóa/roleđổi đều401 và không echo token. |
| `migrationPreservesV5OrdersReceiptsAndInventoryWithoutInventingUsersOrOwners` | Schema riêng V5→V6 giữ order/receipt/stock, owner null, không sinh user. |

**ApiDocumentationIT bổ sung:** `openApiDocumentsBearerSecurityAndExplicitPublicOperationsWithoutPasswordResponses` kiểm tra bearerAuth, global security, register/login/catalog có security[] rỗng, password writeOnly và response schema không hash. Đây là test spec HTTP, không tự chứng minh authorization runtime; Auth IT mới làm phần đó. [ApiDocumentationIT][apidocit].

**Rollback/concurrency thực vẫn ở đâu?** OrderManagementIT gây lỗi SQL sau write và quan sát pg_stat_activity Lock khi tranh stock/state; InventoryManagementIT chứng minh journal/stock rollback cùng nhau; OrderIdempotencyIT giữ transaction để kiểm tra wait/commit/rollback/timeout của unique claim. Security unit/MVC không được dùng thay bằng chứng này. Auth IT bổ sung role/ownership qua JWT thật và per-user scope. [OrderManagementIT][it], [InventoryManagementIT][inventoryit], [OrderIdempotencyIT][idemit], [AuthenticationAuthorizationIT][authit].

### 8.11. Order listing: ownership, lọc và phân trang tại database

**Ví dụ nền tảng:** Một khách có bốn đơn, khách khác có hai đơn. Khi khách đầu yêu cầu size=2, database phải lọc theo owner trước, rồi mới chọn hai đơn. Nếu chỉ phân trang toàn bộ sau đó mới bỏ đơn của người khác trong Java, trang và tổng sẽ sai, đồng thời có nguy cơ lộ dữ liệu. Căn cứ implementation: [OrderService.findAll][os], [OrderSpecifications][listspec], [OrderRepository][or].

**Trace GET /api/orders:** SecurityConfig yêu cầu CUSTOMER/ADMIN → OrderController bind status/from/to/page/size → OrderListQuery kiểm tra range, page/size và offset → OrderService lấy owner ID từ CurrentUser (ADMIN không có điều kiện owner) → Specification kết hợp các predicate AND → Spring Data fluent query `as(OrderSummaryResponse.class).page(...)` → PostgreSQL SELECT bốn cột kèm ORDER BY/OFFSET/FETCH và count có cùng predicate → PageResponse. Không có userId trong query DTO; query parameter userId lạ bị bỏ qua và không thay đổi scope. Căn cứ: [SecurityConfig][securityconfig], [OrderController][oc], [OrderListQuery][listquery], [OrderService][os], [OrderSpecifications][listspec], [OrderSummaryResponse][listsummary].

**Tại sao DTO riêng?** Danh sách chỉ cần id/status/totalAmount/createdAt. Constructor projection đọc đúng bốn thuộc tính này, không gọi mapper OrderResponse.from và không truy cập items/user. Nhờ đó không cần tải toàn bộ OrderItem hoặc entity User. GET /api/orders/{id} vẫn trả OrderResponse chi tiết. Căn cứ: [OrderSummaryResponse][listsummary], [OrderService.findAll/getById][os], [OrderResponse][oresp].

**Bộ lọc:** status enum phân biệt hoa thường; from/to là Instant có timezone, inclusive và from<=to. Page mặc định0, size20, giới hạn1–100; `(long) page * size` phải fit int theo JPA setFirstResult. Thứ tự cố định createdAt DESC, id DESC; ID phá hòa timestamp. ADMIN không join/filter user nên vẫn thấy legacy owner NULL; CUSTOMER predicate user_id=principal ID loại mọi owner khác/NULL. Không có schema/migration mới; chưa tuyên bố index hay benchmark mới. Căn cứ: [OrderListQuery][listquery], [OrderSpecifications][listspec], [OrderRepository][or], [V6][securityschema].

**Câu trả lời phỏng vấn:** “Em thêm GET collection nhưng giữ DTO chi tiết và nghiệp vụ ghi cũ. Ownership được đưa vào SQL cùng filter, trước pagination và count. Spring Data chọn trực tiếp bốn cột sang summary record, nên không duyệt items và tránh N+1. Em dùng timestamp DESC cùng ID DESC để thứ tự rõ khi timestamp trùng; invalid range/offset/status trả400 và thiếu token trả401. PostgreSQL integration test kiểm tra cả kết quả lẫn SQL thực.” [OrderService][os], [OrderListingIT][listingit], [OrderListingControllerTest][listingweb].

**Unit — [OrderListQueryTest][listingunit]** (không có DB/transaction):

| Method | Ý nghĩa |
| --- | --- |
| usesStableNewestFirstOrderAndExistingPaginationDefaults | Xác nhận page0/size20 và thứ tự timestamp DESC, ID DESC. |
| rejectsInvalidPageSizeOrJpaOffset | Sáu biên page âm, size không hợp lệ, offset vượt int bị chặn. |
| acceptsMaximumJpaOffsetWithoutIntegerOverflow | Kiểm tra offset int tối đa và size100 được phép; không suy ra query DB đã chạy. |
| rejectsReversedTimeRange | from>to gây BadRequestException. |
| acceptsEqualAndOneSidedTimeBounds | Bằng nhau hoặc chỉ một mốc vẫn hợp lệ. |

**MVC — [OrderListingControllerTest][listingweb]** (filter/MVC thật, service mock):

| Method | Ý nghĩa |
| --- | --- |
| bothRolesCanListWithDefaultsAndSummaryDto | CUSTOMER và ADMIN được GET, đúng DTO summary/PageResponse. |
| bindsStatusOffsetTimestampsAndPageParameters | ISO offset+07 được quy về cùng Instant; bind status/page/size đúng. |
| malformedFiltersReturn400BeforeCallingService | Enum/date/local time/page/size sai trả400 trước service. |
| reversedRangeAndOverflowOffsetReturn400 | Kiểm tra cross-field range và offset overflow ở HTTP. |
| anonymousListingReturns401BeforeValidationOrService | Chưa xác thực nhận401 dù filter sai; không vào nghiệp vụ. |
| listingPermissionDoesNotOpenAdministrativeOrderActions | CUSTOMER vẫn403 cho mọi action lifecycle/cancel; role lạ không được list. |
| clientOwnerAndSortParametersDoNotBecomeQueryInputs | userId/sort lạ không được bind thành scope hoặc tùy chọn sort. |

**PostgreSQL — [OrderListingIT][listingit]** (MockMvc với JWT thật, JPA/service/PostgreSQL thật, không mock repository):

| Method | Bằng chứng |
| --- | --- |
| customersOnlySeeTheirOwnOrdersAndCannotChooseAnotherOwner | Hai khách thấy tập đơn riêng, query userId không thể xem owner khác; total riêng. |
| adminSeesEveryOwnerAndLegacyWithoutAnInnerUserJoin | ADMIN thấy tất cả và lọc SHIPPED vẫn trả legacy owner NULL. |
| statusAndInclusiveTimeBoundsCombineWithOwnershipBeforePaging | AND status/range/owner trước page, count chỉ hàng khớp. |
| oneSidedAndEqualTimeBoundsAreInclusiveAndNormalizeOffsets | Kiểm tra lower/upper bound riêng, equal bound, timezone offset. |
| databasePagesUseDescendingIdToBreakEqualTimestampTies | Timestamp trùng vẫn ID DESC qua hai trang; sort lạ không ghi đè. |
| emptyCustomerNoMatchesAndOutOfRangePageRetainCorrectTotals | Không có đơn, filter không khớp hoặc page vượt cuối đều trả200 đúng totals. |
| summarySelectAndCountUseDatabasePaginationWithoutLoadingItems | SQL chỉ SELECT bốn cột + count, có predicate owner/OFFSET/FETCH; không query items, không lock hoặc join user. Hibernate có thể dùng ORDER BY vị trí cột; kết quả test xác nhận thứ tự thực. |
| filteringPredicatesAppearInBothSqlSelectAndCount | SQL SELECT/count đều có user/status/from/to predicate. |
| listingDoesNotChangeDetailResponseOrAnyBusinessData | Detail vẫn có items/userId; stock, movements, receipt và số đơn không đổi. |
| unauthenticatedRequestIs401AndInvalidFiltersAre400WithRealBackend | Kiểm tra status HTTP bằng filter và backend thật. |

**OpenAPI:** `orderListingDocumentsFiltersSummaryPaginationAndInheritedBearerSecurity` trong [ApiDocumentationIT][apidocit] kiểm tra5 query params, schema summary4 field, pagination/status/error và bearer requirement kế thừa. Sau reporting, spec có25 operations/21paths; các mốc smoke cũ là lịch sử. Các test listing không thay cho bằng chứng rollback/concurrency của OrderManagementIT/OrderIdempotencyIT; toàn bộ regression vẫn được giữ. [OrderManagementIT][it], [OrderIdempotencyIT][idemit].

### 8.12. Product active/inactive: ngừng bán nhưng giữ lịch sử

**Nền tảng:** “Còn hàng” và “đang bán” là hai điều khác nhau. Kho có thể còn10 chiếc nhưng cửa hàng muốn ngừng bán. Xóa vật lý sẽ làm mất hoặc phá tham chiếu lịch sử; active=false chỉ ngăn giao dịch mua mới. Product.active là boolean khác stockQuantity và OrderStatus. Căn cứ: [Product][product], [migration V7][availabilityschema], [ProductService][ps].

**Trace PATCH /api/products/{id}/availability:** Filter ADMIN → ProductController nhận ProductAvailabilityRequest @Valid, active bắt buộc → ProductService.changeAvailability @PreAuthorize ADMIN và @Transactional → findByIdForUpdate khóa cùng product row như create Order → entity gán boolean → dirty checking commit → ProductResponse có active. Không sửa stock, không thêm movement; gửi false hai lần không nhân đôi thao tác kho. Căn cứ: [ProductController][pc], [ProductAvailabilityRequest][availabilityrequest], [ProductService][ps], [ProductRepository][pr], [ProductResponse][presp].

**Public/admin:** Public list luôn Specification active=true trước page/count; GET detail dùng findByIdAndActiveTrue và404 cho inactive, ngay cả caller ADMIN. Query active=false trên public không thay được predicate bắt buộc. ADMIN tìm bằng GET /api/admin/products, filter active tùy chọn (true/false/omitted=cả hai), giữ các filter/page/sort cũ. SecurityConfig chặn CUSTOMER và service cũng @PreAuthorize để không bypass qua gọi bean trực tiếp. Không cần admin detail endpoint riêng vì ADMIN catalog đã trả đầy đủ ProductResponse. Căn cứ: [AdminProductController][adminproducts], [SecurityConfig][securityconfig], [ProductService][ps], [ProductSpecifications][specifications].

**Sau khi inactive:** OrderService.create lấy đủ khóa theo ID tăng dần, rồi ensureActive và ensureStockAvailable trước vòng mutate. Inactive trả409; mọi key/order/stock/journal mới trong transaction rollback. Order cũ vẫn đọc được và chỉ CREATED mới được hủy/hoàn kho, không tự bật active lại. Restock/PUT metadata của ADMIN cũng không bật active. DELETE vẫn từ chối bất kỳ order/movement reference nào. Căn cứ: [OrderService][os], [ProductService][ps], [IdempotentOrderService][idemservice]. Retry receipt đã commit vẫn trả snapshot cũ dù product inactive, vì không tạo purchase mới. [ProductAvailabilityIT][availabilityit].

**Concurrency:** Deactivate và tạo đơn cùng PESSIMISTIC_WRITE trên product row. Nếu deactivate commit trước, SELECT FOR UPDATE đang chờ đọc trạng thái inactive mới nhất và create lỗi409. Nếu create giữ khóa trước, order được commit hợp lệ rồi deactivate mới hoàn thành. Nếu deactivate rollback, waiter vẫn mua được khi đủ stock. Deactivate chỉ khóa một product, không thêm bước khóa order; cancel vẫn order trước/products tăng dần. Căn cứ code: [ProductService.changeAvailability][ps], [OrderService.create/cancel][os]. Bằng chứng ba interleaving có kiểm soát: [ProductAvailabilityIT][availabilityit], không phải stress test mọi lịch chạy.

**Migration:** V7 chỉ ALTER ADD COLUMN active BOOLEAN NOT NULL DEFAULT TRUE, giữ V1–V6. Java constructor cũng mặc định true. Test migrate schema riêng từ V6, giữ price/stock/order/item/movement và kiểm tra insert SQL bỏ active vẫn true. Không thêm boolean-only index khi chưa có số liệu query plan. [V7][availabilityschema], [Product][product], [ProductAvailabilityIT][availabilityit].

**Trả lời phỏng vấn:** “Em dùng active thay vì nới DELETE để giữ các foreign key và inventory history. Public lọc active ở database; admin dùng catalog bảo vệ riêng. Điểm quan trọng là create Order kiểm tra active sau khi khóa, cùng khóa với deactivate; chỉ check ở controller có thể gặp race. Transaction thắng trước quyết định hành vi, và đơn đã mua không bị vô hiệu hóa về sau. Em kiểm tra cả hai chiều cùng trường hợp rollback bằng PostgreSQL lock wait, thay vì chỉ test mock.” [ProductService][ps], [OrderService][os], [ProductAvailabilityIT][availabilityit].

Các test mới (phân biệt mock với PostgreSQL thật):

| Class/method | Ý nghĩa và giới hạn |
| --- | --- |
| [ProductServiceTest][pst] — availabilityChangesLockProductWithoutChangingStockOrWritingMovements | Mock lock và entity thật; false/false/true/true giữ stock, không journal. Không chứng minh khóa DB. |
| [ProductServiceTest][pst] — availabilityRequiresValueBeforeAcquiringLock | Request null/active null bị chặn trước repository. |
| [ProductServiceTest][pst] — availabilityMissingProductReturnsNotFoundWithoutHistoryWrite | Thiếu product trả not found, không ghi journal. |
| [ProductServiceTest][pst] — publicReadCannotFallBackToInactiveProductLookup | Không fallback sang findById không lọc active. |
| [ProductServiceTest][pst] — adminCatalogReusesDatabasePaginationAndIncludesAvailabilityInDto | Mock Page, kiểm tra DTO active=false và không gọi findAll không page. |
| [OrderServiceTest][ost] — inactiveProductIsRejectedAfterLocksBeforeAnyStockOrOrderWrite | Hai product, một inactive; khóa ID đúng thứ tự rồi409, không mutate stock/save order/movement. |
| [ProductAvailabilityControllerTest][availabilityweb] — adminCanSetAvailabilityAndReceivesUnchangedStock | PATCH ADMIN200, DTO active/stock đúng. |
| [ProductAvailabilityControllerTest][availabilityweb] — invalidAvailabilityBodiesReturn400BeforeService | Sáu body sai/null/unknown field trả400, không service. |
| [ProductAvailabilityControllerTest][availabilityweb] — missingProductAndInvalidIdKeepStandardErrors | 404 product thiếu,400 ID không dương. |
| [ProductAvailabilityControllerTest][availabilityweb] — nonAdminsCannotChangeAvailabilityOrAccessAdminCatalog | CUSTOMER/AUDITOR403 cho PATCH và ADMIN catalog. |
| [ProductAvailabilityControllerTest][availabilityweb] — anonymousAdminEndpointsReturn401 | Cả hai route không token401. |
| [ProductAvailabilityControllerTest][availabilityweb] — adminCatalogBindsActiveAndReusesSearchValidationAndPagination | Bind active=false cùng search/page/sort tới service mock. |
| [ProductAvailabilityControllerTest][availabilityweb] — adminCatalogOmittedActiveIncludesBothAndPublicCannotChooseInactive | ADMIN active=null, public không nhận active làm scope input. |
| [ProductAvailabilityControllerTest][availabilityweb] — adminCatalogRejectsInvalidSearchBeforeService | Active sai, size, range, sort hoặc offset sai400. |
| [ProductAvailabilityIT][availabilityit] — newProductDefaultsActiveAndRepeatedAvailabilityPatchOnlyChangesFlag | DB/JPA/filter thật; toggle lặp không đổi stock/history. |
| [ProductAvailabilityIT][availabilityit] — publicReadsNeverExposeInactiveEvenWithClientFilterOrAdminIdentity | Anonymous/CUSTOMER/ADMIN public reads không lộ inactive. |
| [ProductAvailabilityIT][availabilityit] — adminCatalogFiltersAvailabilityAndCountsBeforePagination | ADMIN true/false/omitted; AND search trước page/count, public chỉ active. |
| [ProductAvailabilityIT][availabilityit] — inactiveOrderFailsWithoutStockJournalOrIdempotencyWriteThenReactivationAllowsRetry | JWT CUSTOMER thật;409 rollback key, bật lại201, tắt lại replay200 không trừ thêm. |
| [ProductAvailabilityIT][availabilityit] — existingOrdersRemainReadableAndCancellableWhileProductIsInactive | Owner đọc giá snapshot, ADMIN hủy/hoàn kho, product vẫn inactive và DELETE vẫn409. |
| [ProductAvailabilityIT][availabilityit] — adminsCanUpdateRestockAndReadHistoryWithoutReactivatingProduct | PUT/restock/history hoạt động với inactive, không tự bật bán. |
| [ProductAvailabilityIT][availabilityit] — customerAndAnonymousCannotUseAdminAvailabilityAndServiceChecksCannotBeBypassed | HTTP401/403 và gọi service proxy CUSTOMER vẫn bị từ chối. |
| [ProductAvailabilityIT][availabilityit] — deactivationWinsLockAndWaitingOrderIsRejectedWithoutStockWrite | pg_stat_activity xác nhận create chờ lock; commit inactive rồi waiter lỗi, stock/order/history nguyên. |
| [ProductAvailabilityIT][availabilityit] — orderWinsLockAndDeactivationWaitsWithoutUndoingCommittedOrder | Deactivate chờ create commit; order còn đọc được, deduction đúng một lần. |
| [ProductAvailabilityIT][availabilityit] — rolledBackDeactivationLetsWaitingOrderProceed | Rollback transaction deactivate đang giữ lock; waiter mua được và journal/stock commit đúng. |
| [ProductAvailabilityIT][availabilityit] — v7MigrationPreservesLegacyProductsOrdersAndMovementsAndDefaultsNewRowsActive | Schema riêng V6→V7, dữ liệu cũ giữ nguyên, mọi product active và default SQL true. |
| [ApiDocumentationIT][apidocit] — availabilityAndAdminCatalogDocumentValidationSecurityAndPublicVisibility | Spec schema boolean/required, bearer requirement, status, admin active filter, public visibility. Không thay thế authorization runtime test. |

### 8.13. Refactor PUT metadata, tách khỏi initial stock

**Vấn đề:** Trước đây PUT dùng chung ProductRequest với POST nên phải gửi stock hiện tại. Stock có thể đổi do đơn hàng trong lúc người quản trị đang sửa mô tả; việc gửi stock không phục vụ mục tiêu chỉnh metadata. Contract mới tách rõ: ProductRequest cho tạo mới gồm initial stock; UpdateProductRequest chỉ có name/description/price. Căn cứ: [ProductRequest][preq], [UpdateProductRequest][updaterequest], [ProductController.update][pc].

**Trace:** PUT nhận DTO mới @Valid → ProductService.update giữ @PreAuthorize ADMIN và @Transactional → findForUpdate lấy PESSIMISTIC_WRITE như cũ → Product.updateMetadata → DTO response. Không còn so sánh hoặc nhận stock từ request. Response vẫn có stock/active hiện tại; mô tả bỏ qua/null sẽ được xóa. Gửi stockQuantity/active trả400 theo Jackson fail-on-unknown-properties, kể cả stock bằng hiện tại. Đây là thay đổi contract có chủ đích, không giữ overload service chấp nhận DTO cũ. [ProductService][ps], [Product][product], [application.yml][config].

**Validation và constructor:** Constructor kiểm tra stock ban đầu không âm, gọi updateMetadata để dùng chung validation metadata, rồi gán initial stock. Domain kiểm tra name/description/price như trước; price được normalize scale2 trước khi gán các field để lỗi precision không để object thay đổi một phần. Bean Validation của DTO mới giữ các giới hạn cũ. Không cần migration hay dependency mới. [Product][product], [UpdateProductRequest][updaterequest], [ProductMetadataTest][metadatatest].

**Concurrency:** Không có client stock không có nghĩa bỏ được khóa. Hibernate có thể UPDATE nhiều cột của managed entity; service vẫn khóa/read Product state hiện tại trước sửa. Nếu Order commit trước, PUT chờ rồi giữ stock đã trừ; nếu PUT commit trước, Order chờ rồi mua theo giá mới. Restock commit trước cũng được giữ nguyên stock/journal khi PUT tiếp tục. Giá order đã mua nằm trong OrderItem và không đổi theo catalog. Ba test quan sát pg_stat_activity Lock trước khi giải phóng transaction đầu; không chỉ bắt đầu hai thread gần nhau rồi suy ra overlap. [OrderManagementIT][it], [ProductService][ps], [OrderItem][item].

**Trả lời phỏng vấn:** “Em tách DTO vì tạo Product cần stock ban đầu, còn sửa metadata không cần biết stock. Entity có updateMetadata dùng chung kiểm tra với constructor; update không còn đường gán stock. Em giữ transaction và row lock để không ghi đè state mới khi có Order/restock đồng thời. Unknown field stock trong PUT trả400 và tài liệu/demo được đổi theo contract. Integration test kiểm tra cả hai thứ tự lấy khóa, stock cuối, movement và price snapshot cũ.” [UpdateProductRequest][updaterequest], [ProductService][ps], [OrderManagementIT][it].

Các test mới/cập nhật quan trọng:

| Class/method | Bằng chứng / giới hạn |
| --- | --- |
| [ProductMetadataTest][metadatatest] — constructorUsesMetadataNormalizationAndKeepsInitialStock | Constructor trim name/normalize price, giữ initial stock/active mặc định. Unit object Java. |
| [ProductMetadataTest][metadatatest] — constructorStillRejectsNegativeInitialStock | Không phá guard initial stock khi tách domain method. |
| [ProductMetadataTest][metadatatest] — metadataChangesPreserveStockAfterInventoryOperationsAndInactiveFlag | Deduct/restore trước rồi sửa metadata; stock/active không đổi. |
| [ProductMetadataTest][metadatatest] — invalidPriceLeavesMetadataAndStockUnchanged | Null/âm/zero/quá integer digits bị chặn và giữ state cũ. |
| [ProductMetadataTest][metadatatest] — invalidFractionalPrecisionDoesNotPartiallyReplaceMetadata | ArithmeticException do scale không làm đổi name/description trước khi lỗi. |
| [ApiControllerTest][webtest] — metadataPutDoesNotRequireStockAndBindsDedicatedDto | PUT không có stock200; service mock nhận UpdateProductRequest, description omitted=null. |
| [ApiControllerTest][webtest] — putStockFieldIsUnknownEvenWhenItMatchesCurrentStock | Stock khác/bằng hiện tại đều400 trước service; không còn contract409 guard stock. |
| [ApiControllerTest][webtest] — invalidMetadataPutReturns400BeforeService | Required/name/price/digits và unknown active giữ400. |
| [ApiControllerTest][webtest] — metadataPutRetainsNameAndDescriptionLengthLimits | Name121/description2001 ký tự400. |
| [OrderManagementIT][it] — orderCommitsBeforeWaitingMetadataPutWithoutStockOverwriteOrSnapshotChange | Order lấy lock trước; PUT thật sự chờ; stock7, catalog99.99 nhưng order vẫn0.30/unit0.10, chỉ initial+deduction movement. |
| [OrderManagementIT][it] — metadataPutCommitsBeforeWaitingOrderAndNewPriceIsUsedWithoutStockOverwrite | PUT lấy lock trước; order chờ và dùng giá2.50 mới, stock7/movement đúng. |
| [OrderManagementIT][it] — restockCommitsBeforeWaitingMetadataUpdateWithoutJournalOverwrite | Restock giữ lock trước; PUT chờ rồi giữ stock15, MANUAL_RESTOCK before10/after15, không thêm movement. |
| [ApiDocumentationIT][apidocit] — metadataPutHasDedicatedSchemaWithoutStockAndCreationStillRequiresInitialStock | Spec POST→ProductRequest có stock bắt buộc; PUT→UpdateProductRequest đúng ba field/validation và giải thích400. |

InventoryManagementIT cập nhật payload stock bị400 và giữ FK/history assertions. ProductAvailabilityIT, OrderIdempotencyIT và test snapshot dùng DTO mới; OrderServiceTest gọi updateMetadata thay method nhận stock cũ. Demo script gửi metadata-only PUT cả trước/sau order và assert stock18 không bị reset. Mock unit/MVC không chứng minh các row-lock outcome; phần đó nằm ở PostgreSQL IT. [InventoryManagementIT][inventoryit], [ProductAvailabilityIT][availabilityit], [OrderIdempotencyIT][idemit], [demo.ps1][demoscript].

### 8.14. Manual Inventory Adjustment: delta có dấu và journal nguyên tử

**Nền tảng:** Restock chỉ nhập thêm; adjustment dùng khi kiểm kê hoặc hàng hỏng. Tồn10, phát hiện3 sản phẩm hỏng thì delta=-3 và stockAfter=7. Không xóa/sửa movement cũ để giả vờ hàng chưa từng tồn tại. API ADMIN nhận delta INTEGER khác0 và reason đã trim, nonblank, tối đa500; không nhận order reference. Product inactive cũng được điều chỉnh và vẫn inactive. Căn cứ: [AdjustStockRequest][adjustrequest], [ProductController.adjustStock][pc], [StockMovement.adjustment][movement].

**Trace:** SecurityConfig yêu cầu ADMIN → controller deserialize DTO, constructor từ chối delta0, @Valid kiểm tra null/reason → proxy ProductService.adjustStock kiểm tra quyền và mở write transaction → kiểm tra input khi gọi trực tiếp → findForUpdate lấy PESSIMISTIC_WRITE → lưu before → Product.adjustStock tính `(long) stockQuantity + delta` → nếu kết quả <0 hoặc >Integer.MAX_VALUE thì409 trước khi đổi state → gán stock → factory tạo MANUAL_ADJUSTMENT chứa delta/before/after/reason, referenceOrder=null → repository INSERT → dirty checking flush UPDATE → commit cùng nhau. Lỗi SQL rollback toàn giao dịch. Null/zero/decimal/delta ngoài INTEGER là400; delta hợp lệ nhưng kết quả ngoài giới hạn là409. Căn cứ: [ProductService][ps], [Product][product], [ProductRepository][pr], [GlobalExceptionHandler][advice].

**Vì sao long?** Với int, MAX_VALUE+1 có thể thành số âm. Cast stock sang long trước phép cộng để kiểm tra đúng cả delta MIN_VALUE, không dùng Math.abs/đổi dấu delta có thể overflow. Chỉ cast về int sau khi xác nhận0..MAX_VALUE. Domain guard không thay thế khóa DB: nếu Order lấy khóa trước, adjustment phải chờ rồi tính lại từ stock đã commit; thứ tự ngược cũng vậy. Adjustment chỉ khóa một product, không khóa order; ordering nhiều product vẫn tăng dần ID, cancel vẫn order trước rồi product tăng dần. Căn cứ: [Product.adjustStock][product], [OrderService.lockProducts][os], [ProductStockAdjustmentTest][adjustdomaintest], [InventoryManagementIT][inventoryit].

**Database:** V8 thay CHECK type, giữ nguyên4 nhánh cũ và thêm MANUAL_ADJUSTMENT với delta<>0, reason nonblank, order NULL. CHECK balance BIGINT, stock>=0, INTEGER, FK và index hiện có vẫn áp dụng; không thêm bảng/subsystem/index mới, không backfill hay viết lại lịch sử. Test migrate schema riêng V7→V8 so sánh nguyên các dòng cũ. Căn cứ: [V4][inventoryschema], [V8][adjustschema], [StockMovement][movement], [StockMovementRepository][movementrepo].

**Giới hạn retry:** Adjustment chưa hỗ trợ Idempotency-Key. Lặp thành công tạo thêm movement và thay stock lần nữa. Response bị mất thì kiểm tra lịch sử/đối soát trước khi retry; không nhận exactly-once cho thao tác này. Restock giữ nguyên contract và type MANUAL_RESTOCK. Căn cứ: [ProductController][pc], [ProductService][ps], [README](README.md#stock-adjustment-and-inventory-history).

**Trả lời phỏng vấn 30–60 giây:** “Em thêm adjustment vào ProductService hiện có để tăng hoặc giảm stock, lưu lý do và snapshot vào StockMovement. Em khóa product bằng PESSIMISTIC_WRITE giống Order, tính kết quả bằng long và chặn âm/overflow trước khi thay state. Stock và journal cùng transaction; PostgreSQL integration test gây lỗi movement INSERT và stock UPDATE để kiểm tra rollback hai chiều. Test concurrency xác nhận request thật sự chờ row lock ở cả hai thứ tự rồi kiểm tra stock và chuỗi journal. Migration V8 chỉ mở rộng CHECK, giữ các dòng cũ. API yêu cầu ADMIN ở HTTP và service, chưa deduplicate retry.” Căn cứ: [ProductService][ps], [V8][adjustschema], [InventoryManagementIT][inventoryit].

| Class/method | Bằng chứng / giới hạn |
| --- | --- |
| [ProductStockAdjustmentTest][adjustdomaintest] — appliesSignedDeltaIncludingExactStorageBounds | Delta âm/dương, kết quả đúng0/MAX; không đổi metadata/active. Unit Java. |
| [ProductStockAdjustmentTest][adjustdomaintest] — rejectsOutOfRangeResultBeforeMutatingState | Stock âm, overflow cộng và MIN_VALUE bị từ chối trước mutation. |
| [ProductStockAdjustmentTest][adjustdomaintest] — rejectsZeroWithoutMutatingStock | Domain không nhận delta0. |
| [StockMovementTest][movementtest] — adjustmentKeepsSignedSnapshotAndReasonWithoutOrderReference | Delta hai dấu, reason trim, null order, snapshot không đi theo stock hiện tại. |
| [StockMovementTest][movementtest] — adjustmentFactoryRejectsZeroInvalidReasonAndInconsistentBalances | Guard factory: zero, reason, balance, null product và trường hợp MIN_VALUE. |
| [ProductServiceTest][pst] — adjustsLockedProductAndWritesSignedMovement | Repository mock: gọi write-lock query, DTO stock đúng, save movement có dấu/snapshot/reason. Không chứng minh SQL/transaction. |
| [ProductServiceTest][pst] — invalidAdjustmentBalanceDoesNotChangeStockOrWriteMovement | Negative/overflow result409, không gọi save journal. |
| [ProductServiceTest][pst] — invalidAdjustmentRequestIsRejectedBeforeLock | Null request/delta, zero constructor, reason lỗi bị từ chối trước repository. |
| [ProductServiceTest][pst] — missingAdjustmentProductDoesNotWriteMovement | Product không tồn tại404, không ghi journal. |
| [InventoryControllerTest][inventorywebtest] — adjustmentReturnsUpdatedProductWith200 | MVC bind delta âm/dương, trim reason, trả ProductResponse. Service mock. |
| [InventoryControllerTest][inventorywebtest] — invalidAdjustmentBodyReturns400BeforeService | Required/zero/decimal/out-of-INTEGER/unknown field400 trước service. |
| [InventoryControllerTest][inventorywebtest] — adjustmentRejectsOverlongReasonAndAcceptsMaximumLength | Reason501 bị400;500 được chấp nhận. |
| [InventoryControllerTest][inventorywebtest] — invalidAdjustmentIdReturns400BeforeService | ID0/âm/không phải số400. |
| [InventoryControllerTest][inventorywebtest] — adjustmentNotFoundAndStockConflictsUseStandardErrors | HTTP404/409 giữ ApiError. |
| [InventoryControllerTest][inventorywebtest] — adjustmentRequiresAdminAndAnonymousReceives401 | CUSTOMER403, anonymous401, không gọi service mock. |
| [InventoryManagementIT][inventoryit] — signedAdjustmentsCommitWithHistoryAndKeepRestockCompatible | PostgreSQL commit cả stock/journal, hai dấu, pagination history DTO và restock cũ. |
| [InventoryManagementIT][inventoryit] — outOfRangeAdjustmentReturns409WithoutStockOrHistoryChanges | HTTP409 thật, query DB/history không đổi sau lỗi. |
| [InventoryManagementIT][inventoryit] — adjustmentCanReachZeroAndMaximumAndDoesNotReactivateProduct | Persist các biên và giữ inactive. |
| [InventoryManagementIT][inventoryit] — customerAndAnonymousCannotAdjustStockAndMethodSecurityIsEnforced | CUSTOMER JWT thật403, anonymous401 và service proxy chặn gọi trực tiếp; stock/journal không đổi. |
| [InventoryManagementIT][inventoryit] — adjustmentAndOrderSerializeInEitherLockOrderWithoutLostStock | Hai thứ tự khóa, pg_stat_activity thấy chờ, cả hai commit và stock10-3-4=3; journal liên tục. |
| [InventoryManagementIT][inventoryit] — competingAdjustmentAndOrderRevalidateStockAfterWaitingForLock | Hai thứ tự tranh stock: thao tác đầu dùng8, waiter cần3 bị409; chỉ một write thành công. |
| [InventoryManagementIT][inventoryit] — v8MigrationPreservesAllExistingMovementTypesAndAcceptsBothAdjustmentSigns | V7→V8 giữ nguyên4 loại entry cũ và stock, cho phép delta âm/dương mới. |
| [ApiDocumentationIT][apidocit] — stockAdjustmentDocumentsSignedDeltaBoundsReasonErrorsAndBearerSecurity | Spec endpoint, DTO, signed INTEGER bounds, zero rule, reason max500, bearer/errors và đủ5 enum type. |

Hai test rollback parameterized hiện có cũng chạy MANUAL_ADJUSTMENT: movementInsertFailureRollsBackStockProductAndOrder gây lỗi INSERT journal, stockUpdateFailureRollsBackMovementInserts gây lỗi UPDATE stock sau journal INSERT. Cả hai kiểm tra state DB sau transaction thất bại; unit mock không thay thế bằng chứng này. databaseRejectsUnbalancedWrongSignMissingReferenceAndDuplicateMovements còn kiểm tra CHECK mới từ SQL trực tiếp: delta0/order reference/reason sai/stock âm/overflow/type lạ bị từ chối. Các concurrency test kiểm tra interleaving có điều khiển, không phải stress test exhaustive. Căn cứ: [InventoryManagementIT][inventoryit].

### 8.15. Final review: hợp đồng API, nâng cấp schema và demo

**Đối chiếu hợp đồng:** [ApiDocumentationIT][apidocit].everyEndpointDocumentsItsPermissionSuccessStatusAndActualRequestResponseDtos đọc spec thật qua HTTP, sau reporting kiểm tra25 operations: public có security=[]; endpoint bảo vệ kế thừa bearerAuth, mô tả đúng role và401/403; DTO request/response/page đúng class; DELETE204 không body. Test không thay thế authorization runtime: phần đó nằm ở security MVC, AuthenticationAuthorizationIT, OrderListingIT và InventoryManagementIT. Description reason gồm restock/adjustment, shared409 không gợi ý rằng mọi endpoint đều deduplicate retry; status-history và reason tùy chọn có kiểm tra riêng. Căn cứ: [StockMovementResponse][movementresponse], [OpenAPI config][openapiconfig], [ApiDocumentationIT][apidocit].

**Migration sạch:** [MigrationCompatibilityIT][compatit].cleanDatabaseAppliesAllMigrationsWithoutCreatingDemoAccountsOrBusinessData khởi tạo schema PostgreSQL riêng, áp dụng11 migration, validate Flyway, xác nhận bảy bảng nghiệp vụ không có seed, SQL active mặc định true và migrate lần nữa không có thay đổi. Đây là kiểm tra DDL thật, không dùng H2 hoặc repository mock. Căn cứ: [migrations V1][schema], [V9][statushistoryschema], [MigrationCompatibilityIT][compatit].

**Migration dữ liệu cũ:** [MigrationCompatibilityIT][compatit].upgradesEveryV1ThroughV10BaselineWithoutRewritingExistingBusinessData chạy10 case. Mỗi case migrate tới đúng V1/V2/.../V10, thêm Product/Order/Item hợp lệ; thêm journal nếu đã có V4, receipt nếu đã có V5, user/ownership từ V6; chụp các field rồi migrate V11 và so sánh lại; baseline V9 còn giữ nguyên status event USER đã có. Không bịa lịch sử hoặc owner cho baseline cũ; receipt/owner đã có giữ nguyên, product cũ active; baseline trước V9 có order_status_history rỗng vì không backfill, baseline V9 giữ event cũ và thêm actor_type USER. Migrate/validate lại không thay đổi. Đây là fixture đại diện, không phải cam kết mọi schema đã bị chỉnh tay đều nâng cấp được; Flyway checksum/schema drift vẫn có thể chặn startup. Căn cứ: [MigrationCompatibilityIT][compatit], [V6][securityschema], [V7][availabilityschema], [V9][statushistoryschema].

**Câu trả lời phỏng vấn:** “Em review theo hợp đồng, quyền và transaction thay vì chỉ chạy unit mock. OpenAPI hiện có25 operations và được kiểm tra DTO, role description, status qua HTTP. Migration test dùng PostgreSQL thật, kiểm tra cài mới và từng mốc V1–V10 lên V11 với dữ liệu đã tồn tại. Demo PowerShell chạy chính đơn có key qua retry rồi đến DELIVERED, sau đó kiểm tra listing, inactive và adjustment; không có password/token hardcode. Em vẫn phân biệt test local với GitHub Actions và không nhận mọi race đã được kiểm thử.” Căn cứ: [ApiDocumentationIT][apidocit], [MigrationCompatibilityIT][compatit], [demo][demoscript], [workflow][ci].

### 8.16. Order Status History: actor, transaction và ownership

**Nền tảng:** trạng thái hiện tại trả lời “đơn đang ở đâu”, lịch sử trả lời “đã đi qua những bước nào, ai làm và lúc nào”. Ví dụ CUSTOMER tạo đơn ghi null→CREATED; ADMIN xác nhận ghi CREATED→CONFIRMED với reason tùy chọn. Đây là dữ liệu khác StockMovement: xác nhận không trừ kho, nhưng vẫn có status event. Căn cứ: [OrderStatusHistory][statushistory], [OrderService][os], [StockMovement][movement].

**Database:** V9 tạo order_status_history gồm FK order_id, previous_status nullable, new_status, changed_at, FK performed_by_id bắt buộc trong V9 và reason nullable tối đa500; V10 mở rộng SYSTEM actor như phần8.17. Hai FK RESTRICT giữ tham chiếu. CHECK chỉ chấp nhận null→CREATED và bốn transition hiện có; nhánh previous_status IS NOT NULL tránh việc SQL CHECK nhận UNKNOWN cho event null→CONFIRMED. Unique(order_id,new_status) phù hợp lifecycle không có vòng lặp; index(order_id,id) hỗ trợ phân trang theo recording order, index actor phục vụ FK. Không backfill lịch sử cũ vì không biết đúng actor/time. [V9][statushistoryschema], [OrderStatus][status].

**Trace ghi:** create giữ khóa products tăng dần, tạo Order với owner từ principal, save Order rồi save event CREATED; stock movements và receipt nếu có vẫn cùng transaction. Transition khóa Order trước, giữ previousStatus, gọi domain method kiểm tra rule rồi save history với actor CurrentUser; cancel vẫn hoàn stock/journal trước khi lưu event trong cùng transaction. Không dùng REQUIRES_NEW, async hoặc listener sau commit: event thất bại phải rollback cả thao tác chính. Overload service có/không reason đều có write @Transactional và ADMIN authorization; self-call từ overload cũ chạy trong transaction đã được proxy mở ở method ngoài. [OrderService][os], [IdempotentOrderService][idemservice].

**HTTP/ownership:** GET /api/orders/{id}/status-history kiểm tra cùng findAccessibleOrder như chi tiết đơn, rồi query event tại database. CUSTOMER chỉ xem của mình; đơn khác/legacy NULL trả404; ADMIN xem mọi đơn; anonymous401. Page0/size20, tối đa100, offset fit int; sort cố định id ASC để thứ tự ghi không phụ thuộc clock. DTO chỉ có IDs, hai trạng thái, timestamp và reason; không load items hay expose email/hash. SecurityConfig chỉ mở GET này cho CUSTOMER, không mở lifecycle. [OrderController][oc], [OrderStatusHistoryQuery][statushistoryquery], [OrderStatusHistoryResponse][statushistoryresponse], [SecurityConfig][securityconfig].

**Reason/immutability:** confirm/ship/deliver/cancel nhận optional OrderStatusChangeRequest. Không body, {} hoặc reason=null vẫn hợp lệ; reason có giá trị thì strip, nonblank, tối đa500. Client không chọn actor/target status; unknown JSON field trả400. Creation không đổi payload/canonical key và reason=null. Replay idempotent không tạo event. Không có API ghi/sửa/xóa history; @Immutable/updatable=false bảo vệ JPA, không chống privileged SQL administrator. [OrderStatusChangeRequest][statuschangerequest], [OrderStatusHistory][statushistory], [README](README.md#order-status-history-and-optional-transition-reasons).

**Câu trả lời 30–60 giây:** “Em thêm bảng status history riêng, dùng enum và lifecycle hiện có. Mỗi lần tạo hoặc đổi trạng thái thành công, service lưu event chứa old/new status, actor từ principal và reason tùy chọn trong chính transaction của Order. Nếu history INSERT lỗi hoặc status/stock UPDATE lỗi thì cả hai rollback. Khóa Order serialize confirm/cancel, nên request thua không thêm event. CUSTOMER đọc history qua cùng ownership predicate của chi tiết đơn; ADMIN đọc được legacy. Em không backfill actor hoặc thời gian không biết và không nhận đây là audit chống sửa SQL.” [OrderService][os], [OrderStatusHistoryIT][statushistoryit], [V9][statushistoryschema].

#### Các test mới cho status history

Unit/Mockito kiểm tra nhánh và snapshot, không chứng minh commit/rollback. MVC kiểm tra binding/validation/filter với service mock. PostgreSQL IT gọi Spring proxy/repository thật, dùng JWT cho ownership, trigger lỗi SQL và quan sát Lock wait cho concurrency. [OrderStatusHistoryTest][statushistoryunit], [OrderStatusHistoryControllerTest][statushistoryweb], [OrderStatusHistoryIT][statushistoryit].

| Test method | Điều được kiểm tra |
| --- | --- |
| OrderStatusHistoryTest.creationHistorySnapshotsStatusActorAndOriginalTimestamp | Event giữ CREATED/actor/timestamp dù order đổi trạng thái sau đó. |
| OrderStatusHistoryTest.snapshotsOnlyAllowedTransitions | Cả bốn transition dùng enum hiện có; reason được trim. |
| OrderStatusHistoryTest.rejectsInvalidFactoriesAndReasons | Không tạo event với thiếu order/actor, previous không hợp lệ hoặc reason sai. |
| OrderStatusHistoryTest.querySortsByRecordingOrderAndSupportsMaximumJpaOffset | Fixed id ASC và offset int hợp lệ lớn nhất. |
| OrderStatusHistoryTest.rejectsInvalidHistoryPage | Chặn page/size/overflow. |
| OrderStatusHistoryTest.optionalReasonIsNormalized | Null được giữ, reason có giá trị được strip. |
| OrderStatusHistoryTest.reasonRejectsBlankOrOverlongButAcceptsMaximumLength | Blank/501 ký tự bị từ chối;500 được nhận. |
| OrderServiceTest.cancellationHistoryUsesActorAndTrimmedReason | Cancel ghi CREATED→CANCELLED, actor từ CurrentUser và reason. |
| OrderServiceTest.invalidTransitionReasonIsRejectedBeforeLocks | Cả bốn action từ chối reason sai trước repository. |
| OrderServiceTest.customerHistoryChecksOwnershipBeforeQueryingEvents | Không tìm thấy ownership thì không query events/fallback admin lookup. |
| OrderServiceTest.accessibleHistoryReturnsPagedDtos | ADMIN/CUSTOMER được phép nhận page DTO. |
| OrderStatusHistoryControllerTest.bothRolesCanRequestHistoryWithExistingPageShape | GET được mở cho hai role và trả đúng field/page. |
| OrderStatusHistoryControllerTest.paginationIsBoundAndClientUserIdCannotBecomeOwnershipInput | Chỉ page/size đi vào service; userId/sort không thay scope/order. |
| OrderStatusHistoryControllerTest.anonymousIs401AndNotOwnedOrAbsentOrderIs404 | Anonymous401, role không hỗ trợ403, not-owned/missing404. |
| OrderStatusHistoryControllerTest.invalidIdOrPageReturns400BeforeService | ID/page/size/offset sai không gọi service. |
| OrderStatusHistoryControllerTest.noAdministrativeHistoryMutationEndpointExists | ADMIN POST/PUT/PATCH/DELETE collection history nhận405. |
| OrderStatusHistoryControllerTest.lifecycleAcceptsTrimmedReasonWithoutChangingItsTarget | Bốn action nhận reason, target vẫn do endpoint quyết định. |
| OrderStatusHistoryControllerTest.customerStillCannotPerformLifecycleActionsWithReason | Thêm body không mở quyền chuyển trạng thái. |
| OrderStatusHistoryControllerTest.malformedReasonOrSpoofedActorTargetReturns400 | Reason/JSON lỗi, actor/target lạ trả400. |
| OrderStatusHistoryControllerTest.reasonMayBeOmittedOrNullAndMaximumLengthIsAccepted | Body cũ không có vẫn hoạt động;{} và null/500 hợp lệ;501 sai. |
| OrderStatusHistoryIT.creationAndFulfillmentRecordSnapshotsWithActualActorsAndReasons | JWT CUSTOMER tạo, ADMIN confirm/ship/deliver; bốn event/snapshot và stock chỉ trừ một lần. |
| OrderStatusHistoryIT.cancellationRecordsOnceAndInvalidOrRepeatedTransitionsAddNothing | Cancel hoàn kho/ghi event một lần; các action sai giữ toàn DB. |
| OrderStatusHistoryIT.idempotentReplaysAndFailedCreationDoNotDuplicateHistory | Replay/mismatch/thiếu stock không sinh history thừa. |
| OrderStatusHistoryIT.realJwtOwnershipProtectsHistoryAndLegacyOrdersRemainAdminOnly | JWT thật A/B/ADMIN/anonymous, method ownership/authorization và future event cho legacy. |
| OrderStatusHistoryIT.historyPaginationUsesEventIdsEvenForEqualTimestampsAndHasNoWriteApi | Page/total/empty/timestamp tie và không có history mutation route. |
| OrderStatusHistoryIT.historyInsertFailureRollsBackOrderStockMovementsAndReceiptThenAllowsRetry | Trigger chặn INSERT cho create/four actions; snapshot DB rollback và retry thành công. |
| OrderStatusHistoryIT.lateOrderOrStockUpdateFailureRollsBackEarlierHistoryInsert | UPDATE thất bại sau event INSERT; history/order/stock/journal/receipt cùng rollback. |
| OrderStatusHistoryIT.concurrentTransitionsSerializeAndRecordOnlyCommittedSuccessfulEvents | Chờ Lock thật: lặp/confirm–cancel chỉ một event mới; confirm–ship có thể thành công đúng thứ tự. |
| OrderStatusHistoryIT.databaseConstraintsRejectInvalidTransitionsActorsAndDuplicates | CHECK null/sign transition, FK/NOT NULL, reason/unique và bảo vệ Order reference. |
| ApiDocumentationIT.statusHistoryDocumentsReadOnlyOwnershipActorsAndOptionalTransitionReason | GET read-only, page/schema/security/error và optional reason body được document. |

Các assertions trong OrderIdempotencyIT.assertCommitted/assertRolledBack cũng kiểm tra history sau concurrent claim/rollback/retry; chúng dùng PostgreSQL thật. MigrationCompatibilityIT kiểm tra cả V8/V9→V10 không sinh event giả và giữ nguyên event USER cũ. [OrderIdempotencyIT][idemit], [MigrationCompatibilityIT][compatit].

### 8.17. Automatic Order Expiration: Clock, scheduler và transaction độc lập

**Nền tảng:** khi tạo đơn, project trừ stock ngay ở CREATED. Ví dụ kho có 10 chiếc, đặt 2 còn 8; nếu chưa được xác nhận sau thời hạn cấu hình thì hủy đơn và hoàn 2 chiếc. Vì CREATED vốn đã có nhánh CANCELLED nên dùng lại lifecycle này, không thêm trạng thái EXPIRED và không tự hủy CONFIRMED/SHIPPED/DELIVERED. [OrderService][os], [OrderStatus][status], [OrderExpirationWorker][expirationworker].

**Luồng cụ thể:** Spring gọi `OrderExpirationScheduler.run()` theo fixed delay; `OrderExpirationService.expireOrders()` lấy một `Clock.instant() - ttl` cố định cho lượt quét. Repository chỉ SELECT id/createdAt của CREATED trước hoặc đúng cutoff, sort createdAt ASC/id ASC và giới hạn mỗi batch. Batch sau dùng keyset theo cặp cuối, không dùng offset trên tập đang bị xóa khỏi kết quả do đổi trạng thái. Vì vậy đơn lỗi vẫn được thử ở lượt sau nhưng không chặn các đơn sau nó trong lượt này. Bộ nhớ giữ tối đa một batch, không phải toàn bộ Order/OrderItem. [scheduler][expirationscheduler], [sweep][expirationservice], [repository][or], [projection][expirationcandidate].

**Transaction:** sweep có `NEVER` để không giữ transaction/khóa suốt cả lượt. Mỗi lần gọi sang bean worker qua Spring proxy dùng `REQUIRES_NEW`, mở transaction riêng. Worker lấy PESSIMISTIC_WRITE trên Order, đọc lại status và createdAt bên trong transaction; không còn đủ điều kiện thì trả false và không ghi gì. Worker và ADMIN cancel cùng dùng `OrderCancellation.restoreStockAndCancel()`, yêu cầu `MANDATORY`: Order đã được caller khóa, Product được khóa ID tăng dần, kiểm tra toàn bộ overflow, hoàn kho và ghi ORDER_CANCELLATION rồi đổi trạng thái. Worker ghi status history trước khi transaction commit. Lỗi INSERT/UPDATE nào cũng rollback cả stock, state và hai history; exception đi qua worker proxy rồi sweep mới catch/log/tiếp tục. Không có self-invocation để giả tạo transaction mới. [worker][expirationworker], [shared cancellation][ordercancellation], [OrderService][os], [OrderExpirationIT][expirationit].

**Race condition và idempotency:** nếu confirm giữ khóa trước rồi commit thì expiration đọc CONFIRMED và bỏ qua; nếu expiration commit trước thì confirm trả409 vì CANCELLED không thể CONFIRMED. Cancel thủ công và hai scheduler cũng serialize trên cùng Order: chỉ bên đầu được hoàn kho; bên sau kiểm tra thấy CANCELLED và không ghi movement/event lần hai. Khóa Order rồi Product tăng dần giữ cùng thứ tự với cancellation cũ. Không giả định JVM mutex bảo vệ nhiều instance; đây là khóa PostgreSQL. Retry POST có key vẫn trả receipt CREATED ban đầu, dù GET hiện là CANCELLED, không tạo đơn hoặc giữ stock mới. Đây không phải cam kết exactly-once trong mọi sự cố. [worker][expirationworker], [OrderService][os], [OrderIdempotencyIT][idemit], [OrderExpirationIT][expirationit].

**Tác nhân hệ thống:** scheduler không có JWT/principal người dùng và không giả mạo ADMIN. V10 thêm `actor_type` USER/SYSTEM, giữ các event cũ là USER, cho phép performed_by_id null chỉ với SYSTEM CREATED→CANCELLED có reason. Factory `OrderStatusHistory.expired()` ghi reason cố định và timestamp từ Clock. Response thêm actorType, performedById nullable cho SYSTEM; USER vẫn bắt buộc user FK và lấy từ principal như trước. API đọc history vẫn kiểm tra ownership/role cũ, không mở endpoint mutation mới. Không seed system account/password và không backfill actor/time không biết. [V10][expirationschema], [OrderStatusHistory][statushistory], [response][statushistoryresponse], [SecurityConfig][securityconfig].

**Thời gian và cấu hình:** Clock.systemUTC là bean thật, test thay Clock cố định để kiểm tra trước/đúng/sau mốc 30 phút. TTL mặc định30m, batch100, poll/initial delay60s; cấu hình giới hạn TTL1s..365d, batch1..500, poll1s..1d, initial delay0..1d. Có thể tắt scheduler khi nâng cấp để review các đơn CREATED cũ; bật lên sẽ áp dụng TTL cả legacy orders. Đây là soft deadline: confirm vẫn có thể thắng trước khi task khóa Order, dù thời hạn đã qua. Downtime/backlog/clock lệch ảnh hưởng thời điểm xử lý thực tế; không có SLA cứng hoặc distributed task leader. [properties][expirationproperties], [configuration][expirationconfig], [README](README.md#automatic-expiration-of-unconfirmed-orders).

**Giới hạn và lỗi cần nói rõ:** tăng kho tới Integer.MAX_VALUE sau lúc đặt có thể làm hoàn kho overflow. Task rollback đơn đó, log và retry lượt sau; cần operator sửa kho, không được bỏ stock hoặc đánh dấu đã hủy khi chưa hoàn. Mỗi lượt quét toàn bộ tập đủ điều kiện qua các page hữu hạn, nên backlog lớn/các lock timeout có thể làm lượt quét lâu. V10 thêm partial index `(created_at,id) WHERE status='CREATED'`; integration test dùng projection thật và EXPLAIN trên20.000 rows, không suy diễn thành throughput production. [Product][product], [sweep][expirationservice], [V10][expirationschema], [OrderExpirationIT][expirationit].

**Câu trả lời 30–60 giây:** “Đơn CREATED của em đã giữ kho bằng cách trừ stock, nên em dùng lại nhánh cancellation để tự hủy sau30 phút. Scheduler đọc candidate theo batch và keyset; mỗi đơn đi qua bean transaction riêng, khóa Order rồi kiểm tra lại trạng thái. Nếu confirm đã thắng thì task bỏ qua; nếu task thắng thì confirm bị409. Stock, movement và SYSTEM status history cùng commit hoặc rollback, nên chạy lặp không hoàn kho hai lần. Em dùng Clock cố định và PostgreSQL integration tests để kiểm tra deadline, SQL rollback và chờ row lock thực; em không gọi đây là hard deadline hay exactly-once cho mọi tình huống.” [worker][expirationworker], [OrderExpirationIT][expirationit].

#### Các test cho automatic expiration

| Method | Điều thực sự kiểm tra |
| --- | --- |
| `lockedStateAndExactCutoffDecideEligibility` | Unit mock: status và trước/đúng/sau cutoff; SYSTEM actor/time; không chứng minh SQL transaction. |
| `missingCandidateIsSafelySkipped` | Unit: candidate không tồn tại không ghi gì. |
| `sweepUsesFixedCutoffAndAdvancesKeysetPastFailureWithoutOffsetSkipping` | Unit: cùng cutoff, batch size2, qua đơn lỗi và đơn đã đổi state; không dùng offset tăng dần. |
| `schedulingCanBeDisabledAndDefaultsBindWithoutExternalInfrastructure` | Spring context nhẹ: bind default30m, đăng ký đúng một @Scheduled task khi bật/không có khi tắt, gọi đúng sweep bean. |
| `rejectsUnsafeExpirationConfiguration` | Unit: TTL/batch/interval/delay vượt giới hạn bị chặn. |
| `systemFactoryCannotDescribeAnotherLifecycleEventOrOmitItsTime` | Unit: factory SYSTEM chỉ dùng cho cancellation, bắt buộc timestamp và map nullable actor. |
| `exactDeadlineExpiresButNewerAndConfirmedOrdersDoNotAndBackgroundNeedsNoPrincipal` | PostgreSQL: deadline đúng microsecond, skip CONFIRMED, commit thực, HTTP history trả SYSTEM/null user; task chạy khi SecurityContext rỗng. |
| `repeatedSweepsAndIdempotentReplayNeverRestoreStockOrCreateEventsTwice` | PostgreSQL: nhiều lượt và worker retry không thêm ghi; replay receipt vẫn snapshot ban đầu; stock/history giữ nguyên. |
| `keysetProcessesEveryBatchAndContinuesPastOverflowThenRetriesItAfterStockIsCorrected` | PostgreSQL: qua nhiều batch có cùng createdAt, một đơn overflow không cản năm đơn khác; chỉnh kho rồi retry thành công. |
| `legacyUnownedAndInactiveMultiProductOrderCanStillExpire` | PostgreSQL: đơn legacy NULL owner và Product inactive vẫn hoàn đầy đủ nhiều sản phẩm; giữ availability. |
| `failureAtEachWriteRollsBackStockStatusAndBothHistoriesAndAllowsRetry` | PostgreSQL: trigger gây lỗi journal INSERT/history INSERT/product UPDATE/order UPDATE; so sánh DB sau rollback, bỏ trigger và retry. Đây mới là bằng chứng transaction. |
| `concurrentConfirmationCancellationAndSchedulersSerializeOnTheOrderLock` | PostgreSQL: bảy lịch cạnh tranh confirm/expire/manual cancel/hai worker/hai sweep; quan sát pg_stat_activity chờ Lock, rồi mở latch cho bên đầu commit; kiểm tra chỉ một cancellation/movement và actor đúng. Không dùng Thread.sleep để làm hết hạn đơn. |
| `candidateQueryUsesScalarProjectionAndPartialIndexOnRepresentativeData` | PostgreSQL/JPA: hai SELECT batch, zero entity/collection loads, EXPLAIN index trên dữ liệu mẫu20.000 rows; lưu plan local trong target. |
| `databaseRestrictsSystemAttributionToCancellationWithoutAUser` | PostgreSQL CHECK: chặn SYSTEM có user, USER thiếu user, SYSTEM confirm/creation/thiếu reason và actor_type lạ. |

Căn cứ: [OrderExpirationTest][expirationtest], [OrderExpirationIT][expirationit]. Test unit mock không chứng minh rollback/concurrency; test cạnh tranh dùng latch chỉ để giữ/mở transaction, Clock quyết định thời gian nghiệp vụ. MigrationCompatibilityIT kiểm tra baseline V1–V10 lên V11, giữ nguyên event USER đã có và không seed account. [MigrationCompatibilityIT][compatit].

### 8.18. ADMIN reporting: SQL aggregation, DTO và ý nghĩa số liệu

**Nền tảng:** báo cáo đọc nhiều dòng để tạo số liệu tổng hợp, nhưng không nên tải mọi Entity rồi Stream/sum trong Java. Project dùng native PostgreSQL qua Spring JDBC đã có sẵn: mỗi service report thực hiện một aggregate SELECT rồi RowMapper tạo record DTO. HTTP JWT vẫn có lần đọc user/role cố định như trước; không query thêm theo từng dòng kết quả. SUM/AVG/COUNT/FILTER/GROUP BY/LIMIT chạy trong DB, không mở collection OrderItem ở từng Entity. Đây là scalar DTO projection, không phải Spring Data interface projection; không thêm framework hoặc subsystem ghi dữ liệu mới. [repository][reportrepo], [service][reportservice], [controller][reportcontroller].

**Định nghĩa nghiệp vụ:** chưa có thanh toán nên không gọi số tiền là payment revenue. Chỉ current status DELIVERED đóng góp giá trị và số lượng; CREATED/CONFIRMED/SHIPPED/CANCELLED chỉ được tính trong summary status counts. Sales lọc ngày tạo đơn theo UTC, không đo ngày giao/thu tiền. Đơn tạo1/11 nhưng giao tháng12 sẽ đóng góp vào cohort1/11 khi đã DELIVERED; số quá khứ có thể thay đổi theo fulfillment. Cách này giữ được legacy delivered orders thiếu history, không bịa delivery timestamp. Response ghi rõ ORDER_CREATED_AT/UTC. Không có as-of status, refund hay multi-currency accounting. [SalesSummaryResponse][reportsummary], [ReportPeriod][reportperiod], [OrderStatus][status], [AdminReportingIT][reportit].

**Ngày và validation:** từ ngày from lúc00:00UTC tới trước00:00UTC của ngày sau to. Dùng khoảng nửa mở tránh mất dữ liệu ở23:59:59.999999 và giữ WHERE trên cột timestamp gốc để dùng date index. Chỉ GROUP BY đổi `(created_at AT TIME ZONE 'UTC')::date`. Các param ISO date có năm1..9999, from<=to và tối đa366 ngày inclusive; default là30 ngày UTC với shared Clock. Daily limit1..366; top/low-stock limit1..100. Query thấp kho không phải historical snapshot: threshold không âm, chọn active true/false và stock hiện tại. [ReportWindow][reportwindow], [repository][reportrepo], [controller][reportcontroller].

**Năm truy vấn:** summary COUNT toàn bộ và COUNT FILTER từng status; SUM/AVG FILTER DELIVERED, COALESCE0 và ROUND AVG2 chữ số. Daily chỉ đọc customer_orders, GROUP BY UTC creation date và SUM total_amount. Hai query này không join item để tránh nhân đôi order total khi một đơn có nhiều item. Top products mới join OrderItem/Product, SUM quantity và subtotal snapshot, sort quantity DESC/id ASC; current Product.name/active là metadata, không dùng giá hiện tại. Low-stock SELECT scalar WHERE stock<=threshold/active rồi sort/limit ở DB. Manual summary aggregate riêng MANUAL_RESTOCK/MANUAL_ADJUSTMENT, sau đó LEFT JOIN hai type cố định để trả cả zero rows khi rỗng; filter thời gian nằm trong CTE totals. [SQL và RowMapper][reportrepo], [DTO top][reporttop], [DTO stock][reportlow], [DTO manual][reportmanual].

**Tiền, số lượng và transaction:** tiền là PostgreSQL NUMERIC -> JDBC getBigDecimal -> Java BigDecimal; không qua double. AVG tính trên tổng của từng order, không phải average-of-daily-averages; ROUND numeric cho giá trị không âm tương ứng half up. Quantity totals dùng long; SQL cast trước khi lấy độ lớn delta âm và cộng được vượt Integer.MAX_VALUE. Service readOnly và ADMIN method guard, HTTP đã có `/api/admin/**` ADMIN-only. Mỗi SELECT có snapshot statement riêng, nhưng nhiều HTTP call không phải một dashboard snapshot chung. Báo cáo không lấy write lock hoặc cập nhật tồn kho/lifecycle. [service][reportservice], [repository][reportrepo], [SecurityConfig][securityconfig], [AdminReportingIT][reportit].

**Index có căn cứ:** integration test EXPLAIN ANALYZE/BUFFERS chính SQL repository trên50.000 orders/items/movements và10.004 products. Các sales query dùng date index cũ và item join index. Trước V11, manual query phải scan50.000 rows để lấy28 dòng trong kỳ; product-first history index không seek tốt global time range. V11 thêm partial index created_at chỉ cho hai loại manual. Index thêm storage/write maintenance ở manual movements; order deduction/cancellation không thêm index tuple. Không thêm stock index vì nó phải được cập nhật ở mọi lần order/restock/adjustment; scan/sort catalog mẫu còn nhỏ. Kết quả là bằng chứng query-plan theo fixture, không phải benchmark production. Test tạm DROP INDEX trong transaction rồi rollback để so sánh before/after, không sửa migration cũ. [V11][reportschema], [plan test][reportit], [README](README.md#admin-sales-and-inventory-reporting).

**Câu trả lời 30–60 giây:** “Em làm báo cáo đọc bằng SQL aggregate ở PostgreSQL và map trực tiếp sang DTO. Em định nghĩa rõ sales là giá trị đơn DELIVERED thuộc cohort ngày tạo UTC, không phải doanh thu thanh toán. Summary/daily đọc đơn trực tiếp để không nhân đôi tổng tiền; top products cộng quantity/subtotal snapshot từ item. Quyền ADMIN được kiểm tra cả HTTP và service. Em test PostgreSQL cho empty/date boundaries/legacy/authorization và EXPLAIN query thật; chỉ thêm partial index cho manual movements sau khi thấy global date scan, tránh thêm stock index gây write cost không cần thiết.” [repository][reportrepo], [AdminReportingIT][reportit], [V11][reportschema].

#### Các test reporting và điều chúng chứng minh

| Method | Bằng chứng |
| --- | --- |
| `defaultsAreThirtyUtcDatesAndSqlUsesExclusiveNextMidnight` | Unit Clock cố định ở timezone khác UTC, vẫn ra đúng30 ngày và exclusive upper bound. |
| `leapYearAndLastSupportedDateRemainRepresentableInPostgres` | Unit giới hạn366 ngày leap year và phép tính ngày sau31/12/9999. |
| `invalidRangesFailBeforeSql` | Unit reversed/year/range quá rộng bị chặn. |
| `extremeDefaultEndCannotOverflowWhileComputingDefaultStart` | Unit LocalDate cực trị và null không thành lỗi arithmetic500. |
| `directServiceCallStillRejectsInvalidLimitWithoutQuerying` | Unit bảo vệ limit kể cả khi không qua MVC, repository không được gọi. |
| `negativeThresholdDoesNotReachDatabase` | Unit threshold âm không query. |
| `everyReportRequiresAdmin` | MVC cả5 route từ chối anonymous401/CUSTOMER403. |
| `adminRequestsBindDefaultsWithoutAClientOwner` | MVC bind defaults của5 endpoint, không nhận owner để phân quyền. |
| `bindsInclusiveCalendarDatesAndExplicitLimitsAndAvailability` | MVC date-only/limit/threshold/active đúng type. |
| `rejectsMalformedBindingAndNumericLimits` | MVC ngày sai/Instant thay date/limit/stock overflow/boolean sai trả400. |
| `summaryCountsAllStatusesButMoneyUsesDeliveredSnapshotsIncludingLegacyWithoutDeliveryHistory` | PostgreSQL status counts, sum/avg, multi-item tránh overcount, legacy không history vẫn được tính. |
| `averageUsesDatabaseDecimalRoundingWithoutDoubleOrIntegerDivision` | PostgreSQL0.10+0.11 và average0.105 ->0.11. |
| `pendingAndCancelledOrdersNeverContributeSalesValueOrProductQuantity` | PostgreSQL từng status không DELIVERED không đóng góp tiền/quantity. |
| `singleDayIncludesFinalMicrosecondButExcludesNextMidnightAndPreviousDay` | PostgreSQL ngày đầu/cuối/microsecond/exclusive upper bound đúng. |
| `supportedCalendarExtremesBindToPostgresWithoutTimestampOverflow` | PostgreSQL thật với năm1 và9999, không chỉ unit kiểm tra Instant. |
| `deliveredProductQuantitiesCanExceedIntegerStorageWhileMoneyRemainsDecimal` | PostgreSQL tổng quantity3 tỷ và tiền BigDecimal. |
| `dailyUsesUtcCreationDatesEvenWhenSessionTimezoneAndDeliveryHistoryDiffer` | PostgreSQL session Los Angeles và delivery event tháng12 không đổi cohort UTC tháng11. |
| `topProductsRankDeliveredQuantitiesWithStableTiesAndOriginalPricesAndInactiveProducts` | PostgreSQL qty/tie/limit đúng, current price không thay item value, inactive được tính. |
| `lowStockIncludesZeroUsesInclusiveThresholdAndExplicitAvailabilityWithoutTouchingState` | PostgreSQL current stock/availability/limit và không thay dữ liệu. |
| `manualSummaryCountsOnlyManualTypesAndRespectsExactDateBoundariesAcrossAllProducts` | PostgreSQL hai loại manual/delta +/-/date boundaries, không cộng initial/order movements. |
| `largeManualQuantitiesUseLongArithmeticIncludingNegativeDeltaMagnitudes` | PostgreSQL tổng cộng/trừ vượt int, net signed đúng. |
| `emptyReportsReturnZeroMoneyAllStatusKeysTwoManualTypesAndEmptyLists` | PostgreSQL empty contract rõ ràng cho cả tiền/count/list/type rows. |
| `actualJwtAuthorizationAllowsOnlyAdminAndServiceGuardAlsoRejectsCustomers` | PostgreSQL JWT thật cho5 route, service proxy vẫn chặn CUSTOMER khi gọi trực tiếp. |
| `semanticRangeValidationReturns400BeforeReachingPostgres` | PostgreSQL application context trả ApiError400 cho semantic range errors. |
| `eachReportUsesOneScalarSqlStatementAndNeverLoadsJpaEntitiesOrCollections` | JDBC spy xác nhận đúng một SQL/report và Hibernate statistics zero entity/collection loads. |
| `explainActualReportQueriesOnRepresentativeDataWithoutMakingThroughputClaims` | PostgreSQL query plans actual SQL, before/after partial index và aggregation trên dữ liệu mẫu lớn. |
| `adminReportsDocumentCohortUtcLimitsAndNonPaymentValues` | OpenAPI HTTP thật mô tả basis/UTC/limits/DTO money và các giới hạn inventory. |

Căn cứ: [ReportWindowTest][reportwindowtest], [AdminReportControllerTest][reportmvctest], [AdminReportingIT][reportit], [ApiDocumentationIT][apidocit]. Unit/MVC dùng mock không thay PostgreSQL aggregation test. Các báo cáo này không thay cho test transaction/concurrency của Order/Inventory đã có.

### 8.19. Logging và observability cơ bản

**Nền tảng:** log là từng sự kiện, metrics là số đo tổng hợp, health là tín hiệu trạng thái hiện tại. Ví dụ một request tạo đơn trả 409: dùng `X-Correlation-ID` để tìm log có cùng `correlationId`, xem nhóm lỗi và route template; đối chiếu HTTP timing và connection pool nếu lỗi lặp lại. Các số đo này giúp khoanh vùng, không tự chứng minh nguyên nhân deadlock hoặc hiệu năng production. Stack hiện có là SLF4J (API) → Logback (implementation mặc định của Boot); không thêm hệ thống tracing hay server metrics. Căn cứ: [pom.xml](pom.xml), [application.yml](src/main/resources/application.yml).

**Trace request:** [RequestCorrelationFilter](src/main/java/com/example/ordermanagement/observability/RequestCorrelationFilter.java) chạy trước Security, nhận đúng một UUID hoặc tạo mới, đặt response header và MDC. Do đó lỗi 401/403 vẫn có ID. `finally` xóa key riêng ngay cả khi exception thoát filter; không khôi phục ID cũ trên thread được reuse, không xóa key MDC không liên quan. DEBUG chỉ ghi route template, status, duration. Không ghi query/raw URI, headers/body, password, bearer token hay idempotency key. Chức năng hiện tại là servlet đồng bộ; không tự truyền MDC vào executor hoặc scheduler. ID này không phải JWT, quyền truy cập hoặc cơ chế chống tạo trùng đơn.

**Transaction:** [CommittedBusinessLog](src/main/java/com/example/ordermanagement/observability/CommittedBusinessLog.java) capture scalar IDs/enums/stock counts và correlation ID lúc đăng ký `TransactionSynchronization.afterCommit`. [OrderService](src/main/java/com/example/ordermanagement/order/OrderService.java) và [ProductService](src/main/java/com/example/ordermanagement/product/ProductService.java) chỉ đăng ký log sau các bước nghiệp vụ hợp lệ; không đổi transaction/lock ordering. Với [IdempotentOrderService](src/main/java/com/example/ordermanagement/order/IdempotentOrderService.java), callback chờ outer transaction commit; replay không gọi create lần nữa nên không có creation log mới. Cancel/expiration ghi transition CANCELLED một lần, không thêm log thành công per-item trùng với thao tác order. [OrderExpirationWorker](src/main/java/com/example/ordermanagement/order/OrderExpirationWorker.java) ghi actorType=SYSTEM; không giả lập user/request.

**Mức log:** INFO cho nghiệp vụ đã commit; DEBUG cho completion chẩn đoán; WARN cho nhóm business/lock/data conflict hoặc expiration cần retry; ERROR cho lỗi bất ngờ/backend authentication. [GlobalExceptionHandler](src/main/java/com/example/ordermanagement/common/GlobalExceptionHandler.java), [SecurityErrorHandler](src/main/java/com/example/ordermanagement/security/SecurityErrorHandler.java) và [OrderExpirationService](src/main/java/com/example/ordermanagement/order/OrderExpirationService.java) không log message/cause/throwable đầy đủ. [SafeFailureLog](src/main/java/com/example/ordermanagement/observability/SafeFailureLog.java) chỉ lấy application stack location. Lý do: exception SQL có thể chứa giá trị cá nhân hoặc secret. Đổi lại cần tái hiện với dữ liệu đã làm sạch để chẩn đoán sâu hơn. Không ghi reason tự do, email/user ID, giá tiền hay request body vào business logs.

**Health/metrics:** [application.yml](src/main/resources/application.yml) bật probes. Liveness chỉ chứa livenessState, không phụ thuộc DB; readiness chứa readinessState + db. Root health trả status và tên nhóm probes; từng probe trả status; cả ADMIN cũng không thấy details/components. [SecurityConfig](src/main/java/com/example/ordermanagement/security/SecurityConfig.java) chỉ mở GET/HEAD các health URLs cụ thể; GET metrics chỉ ADMIN, anonymous401/CUSTOMER403, các endpoint env/configprops/heapdump/loggers vẫn deny. JWT converter kiểm tra user trong DB nên khi DB lỗi, ADMIN metrics có thể không truy cập được; public liveness vẫn độc lập. [compose.yaml](compose.yaml) kiểm tra readiness. Đây là tín hiệu trạng thái, không tự chặn traffic hoặc cấu hình load balancer. Hướng dẫn nền tảng: [Spring Boot 3.5 Actuator](https://docs.spring.io/spring-boot/3.5/reference/actuator/endpoints.html).

**Giới hạn:** log sau commit là best effort, không phải durable outbox/audit; crash giữa commit và emit có thể mất log. StockMovement và OrderStatusHistory trong PostgreSQL vẫn là dữ liệu lịch sử. Metrics JVM/process/http/Hikari ở RAM reset khi restart; không có external retention/alerting/tracing, SLA hoặc percentile được cấu hình. Không dùng correlation/user/product/order ID làm metric tags vì cardinality cao. Căn cứ: [CommittedBusinessLog](src/main/java/com/example/ordermanagement/observability/CommittedBusinessLog.java), [README logs](README.md#logs-and-basic-monitoring).

**Câu trả lời phỏng vấn 30–60 giây:** “Em dùng SLF4J/Logback có sẵn, gắn UUID correlation vào MDC trước Security và dọn trong finally. Em không log body, token hoặc reason chứa dữ liệu tự do. Log nghiệp vụ chỉ chạy sau outer transaction commit, nên rollback không tạo thông báo thành công; retry idempotency cũng không tạo log order mới. Em dùng Actuator để xem JVM, HTTP và connection pool, chỉ ADMIN đọc metrics. Liveness không phụ thuộc DB còn readiness có kiểm tra DB. Đây là observability cơ bản của monolith, chưa có hệ thống tracing hay bảo đảm log bền vững.”

#### Các test observability và điều chúng chứng minh

| Source / test method | Ý nghĩa |
| --- | --- |
| [RequestCorrelationFilterTest](src/test/java/com/example/ordermanagement/observability/RequestCorrelationFilterTest.java) — generatesIdForEveryRequestAndDoesNotLeakIntoNextRequest | UUID được tạo, hiện diện trong chain, không rò sang request kế tiếp trên cùng thread. |
| RequestCorrelationFilterTest — retainsValidUuidAndUnrelatedMdcButRemovesStaleRequestId | Giữ UUID hợp lệ, không phá context khác, xóa stale request ID. |
| RequestCorrelationFilterTest — replacesInvalidOrUnsafeInputWithoutLoggingIt | Nhiều input trống/sai/CRLF/JWT-like/dài đều được thay, không echo/log giá trị thô. |
| RequestCorrelationFilterTest — replacesAmbiguousMultipleHeaders | Hai header values không được chọn tùy tiện. |
| RequestCorrelationFilterTest — cleansContextWhenDownstreamThrowsAndLogsOnlyRouteTemplate | Exception vẫn cleanup; completion chỉ có template/status/duration và MDC đã capture. |
| [CommittedBusinessLogTest](src/test/java/com/example/ordermanagement/observability/CommittedBusinessLogTest.java) — waitsForCommitAndRestoresCapturedCorrelationContext | Callback chờ commit, dùng đúng ID lúc đăng ký, khôi phục context của callback. Đây là unit simulation, không chứng minh DB commit. |
| CommittedBusinessLogTest — rollbackDoesNotEmitSuccess | afterCompletion rollback không emit success. |
| CommittedBusinessLogTest — refusesToClaimSuccessOutsideRealTransaction | Không giả thành công khi gọi service/helper trực tiếp ngoài transaction. |
| CommittedBusinessLogTest — recordsOnlyTechnicalTransitionAndStockFieldsWithoutRequestContext | Đúng scalar/enum fields, SYSTEM không giả request ID. |
| [ObservabilityControllerTest](src/test/java/com/example/ordermanagement/web/ObservabilityControllerTest.java) — unexpectedFailureLogsSafeTypeAndLocationWithoutMessageCauseOrRawUrl | MVC 500 có một ERROR an toàn/correlation, không chứa sentinel message/cause/query. |
| ObservabilityControllerTest — businessConflictProducesOneSafeWarningAndDebugCompletion | Conflict chỉ một WARN category và một DEBUG completion; không log message cá nhân. |
| ObservabilityControllerTest — unauthenticatedRequestHasCorrelationIdEvenWhenControllerIsNeverReached | 401 có response ID và MDC được dọn dù không gọi controller. |
| [ObservabilityIT](src/test/java/com/example/ordermanagement/integration/ObservabilityIT.java) — successfulCreationAndReplayEmitExactlyOneCommittedCreationEvent | PostgreSQL keyed create/replay: một order, một deduction, một creation log sau commit. |
| ObservabilityIT — outerTransactionRollbackSuppressesOrderLogAndRollsBackStockHistoryAndReceipt | Outer rollback sau inner create trả về vẫn không log success; order/stock/history/key rollback, retry tạo mới được. |
| ObservabilityIT — requestIdFlowsFromHttpFilterThroughCommittedOrderLogWithoutBearerOrPayload | HTTP thật qua Security/service/PostgreSQL/commit dùng cùng correlation ID; log không chứa JWT, key hoặc payload. |
| ObservabilityIT — cancellationIsLoggedOnceAfterCommitWithoutReasonOrPersonalData | Cancel commit có một event, cancel lần hai bị chặn, không log reason. |
| ObservabilityIT — lifecycleLogsEachCommittedTransitionWithoutAdditionalStockChanges | Confirm/ship/deliver có đúng ba events, stock giữ nguyên sau deduction. |
| ObservabilityIT — cancellationRollbackDoesNotLogOrRestoreStockAndLaterRetryLogsOnce | Rollback cancel không hoàn kho/log success, retry commit hoàn kho một lần. |
| ObservabilityIT — expirationLogsSystemCancellationOnceWithoutInventingRequestContext | SYSTEM expiration chỉ emit khi thực sự cancel thành công; chạy lại bỏ qua. |
| ObservabilityIT — committedRestockAndAdjustmentLogTechnicalFieldsOnlyAndRollbackIsSilent | Restock/adjust commit có before/delta/after; outer rollback giữ stock/journal/log nhất quán. |
| ObservabilityIT — publicHealthEndpointsHideDetailsAndReturnCorrelationHeader | HTTP thật: root/probes public, không details/components, response có UUID. |
| ObservabilityIT — readinessReflectsTrafficStateAndIncludesDatabaseButLivenessIsIndependent | Readiness503 khi REFUSING_TRAFFIC, liveness200; xác minh DB nằm trong readiness, ngoài liveness. |
| ObservabilityIT — simulatedDatabaseFailureMakesReadinessUnavailableWithoutLeakingDetailsOrFailingLiveness | Thay DB health contributor bằng trạng thái DOWN có detail sentinel: readiness503, liveness200, cả ADMIN không thấy details. Đây là mô phỏng health signal, không phải ngắt mạng PostgreSQL thật. |
| ObservabilityIT — onlyAdminCanReadJvmAndHttpMetricsUsingRealBearerTokens | JWT thật kiểm tra401/403/200; JVM/HTTP/Hikari/process metrics hiện diện. |
| ObservabilityIT — adminStillCannotAccessUnexposedOrNonAllowlistedManagementEndpoints | Nhiều endpoint nhạy cảm/component-specific bị deny kể cả ADMIN. |
| [ApiDocumentationIT](src/test/java/com/example/ordermanagement/integration/ApiDocumentationIT.java) — everyBusinessOperationDocumentsSafeOptionalCorrelationHeaderAndResponseHeader | Mọi operation mô tả optional UUID request header và response header, kể cả shared error refs. |

Unit callback simulation và MVC mock không chứng minh transaction PostgreSQL; các scenario trong ObservabilityIT mới chạy qua Spring proxy và DB thật. Không suy ra coverage phần trăm, throughput hoặc mọi tình huống production từ số test.

### 8.20. Production profiles và final portfolio review

Profile dev mặc định giữ local Swagger; shared integration fixture bật test; ProductionConfigurationIT chọn prod với inheritProfiles=false. Prod lấy DB credentials/JWT từ môi trường, tắt Swagger ngay cả khi biến dev API_DOCS_ENABLED=true, dùng JPA validate/Flyway validate, clean/baseline/out-of-order disabled. Xem [profiles](src/main/resources/application-prod.yml), [fixture](src/test/java/com/example/ordermanagement/support/JwtTestProperties.java), [test production](src/test/java/com/example/ordermanagement/integration/ProductionConfigurationIT.java).

Compose production độc lập với Compose local để không vô tình publish DB port. Init script tạo application DB role không phải superuser; role vẫn sở hữu schema cho Flyway nên chưa phải runtime least privilege hoàn toàn. Image multi-stage chạy UID10001; root read-only và tmpfs ở Compose. Stop grace75s chứa HTTP phase30s và scheduler wait20s; idle graceful stop đã kiểm chứng, active-request draining dưới tải chưa đo. Xem [Dockerfile](Dockerfile), [Compose](compose.production.yaml), [init role](deploy/postgres/init-app-user.sh), [runbook](DEPLOYMENT.md).

Production smoke đã phát hiện assertion port quá phụ thuộc output Compose: một exposed port chưa publish có thể được in thành :0. Script chuyển sang kiểm tra HostConfig.PortBindings, chuẩn hóa CRLF của CLI khi chạy Git Bash và chỉ chấp nhận exit0/143 khi có log graceful-completion. Xác minh backup/restore chạy ở DB tạm, không restore đè production. Xem [smoke](scripts/smoke-production.sh), [backup](scripts/backup-db.sh), [review](PORTFOLIO_REVIEW.md).

| ProductionConfigurationIT method | Điều được chứng minh |
| --- | --- |
| productionMigratesWithNonSuperuserAndNeverEnablesSchemaRecreationOrFlywayClean | Migrate V13 bằng app role không có quyền superuser/createDB/createRole/replication; Flyway clean bị chặn và không seed dữ liệu. |
| productionDisablesSwaggerEvenWithDevelopmentDocsVariableEnabled | Các URL spec/UI trả404 trong prod dù biến dev bật docs. |
| productionHealthOmitsDatabaseAndConfigurationDetails | Root/liveness/readiness HTTP thật UP nhưng không details/components hay secret. |
| productionKeepsMetricsAdminOnlyAndSensitiveManagementEndpointsDenied | JWT thật: anonymous401, CUSTOMER403, ADMIN200 cho metrics; env/configprops/heapdump/loggers/health component vẫn deny. |
| productionConfiguresGracefulShutdownAndDoesNotTrustArbitraryForwardedHeaders | Prod có grace/await đúng cấu hình và không tin forwarded headers tùy ý; không tự suy ra đã kiểm chứng draining dưới tải. |

Các test production có 10 invocation do parameterized cases. CI được cấu hình Maven verify, Buildx build/load và isolated smoke; chưa chạy workflow trên GitHub cho các commit local mới. Không dùng số test làm coverage%, không nhận production experience. Bản CV bốn bullet ở [CV_PROJECT.md](CV_PROJECT.md), tập trung consistency/retry/ownership/testing.

### 8.21. Inventory retry, metadata revision và đối soát

Nền tảng/flow/SQL/giới hạn được trình bày tại [báo cáo nâng cấp](IMPROVEMENTS_2026-12-06.md). V12 thêm inventory receipts; V13 chỉ thêm revision metadata. Không sửa V1–V11. Nginx auth throttle là per-IP ở proxy, không phải account lockout; xem [runbook](DEPLOYMENT.md#authentication-rate-limiting). Coverage đã đo thật nhưng không chứng minh mọi race condition. Ba match OSV là snapshot scanner, không phải toàn bộ advisory. [SECURITY_REVIEW.md](SECURITY_REVIEW.md) đã đối chiếu thêm nguồn Spring chính thức và giữ public deployment ở trạng thái chưa được phê duyệt; không thấy điều kiện áp dụng trong source không có nghĩa là đã chứng minh an toàn.

Các method mới trong file test có sẵn: ProductMetadataTest kiểm tra revision chỉ tăng khi metadata hợp lệ và không overflow; ApiControllerTest kiểm tra token âm bị400/token hợp lệ truyền tới service; InventoryControllerTest kiểm tra keyed response header; ApiDocumentationIT kiểm tra key/replay headers và token optional trong schema. Căn cứ: [domain test](src/test/java/com/example/ordermanagement/product/ProductMetadataTest.java), [MVC API](src/test/java/com/example/ordermanagement/web/ApiControllerTest.java), [MVC inventory](src/test/java/com/example/ordermanagement/web/InventoryControllerTest.java), [OpenAPI](src/test/java/com/example/ordermanagement/integration/ApiDocumentationIT.java).

| [IdempotentInventoryServiceTest](src/test/java/com/example/ordermanagement/inventory/IdempotentInventoryServiceTest.java) method | Điều được kiểm tra bằng mock |
| --- | --- |
| claimsThenCompletesNewRestockAndReplaysWithoutCallingProductService | Lưu response rồi replay, không gọi restock lần hai; reason được trim. |
| createsSignedAdjustment | Chuyển đúng signed delta sang ProductService. |
| rejectsDifferentPayloadWithoutChangingStock | Conflict trước khi gọi mutation. |
| corruptReceiptIsRuntimeFailure | Receipt JSON hỏng gây runtime exception; unit không tự chứng minh rollback. |
| rejectsInvalidKeyBeforeRepositoryWork | null/rỗng/ký tự không hợp lệ bị từ chối trước repository. |

| [InventoryIdempotencyIT](src/test/java/com/example/ordermanagement/integration/InventoryIdempotencyIT.java) method | Điều PostgreSQL thật chứng minh |
| --- | --- |
| firstAndRetryReplayOriginalSnapshotEvenAfterLaterInventoryChanges | Retry trả snapshot cũ, stock hiện tại không bị áp dụng lại. |
| payloadProductAndOperationMismatchReturnConflictWithoutExtraMovements | Khác quantity/reason/product/type đều conflict cùng key. |
| adjustmentRetriesOnceAndFailedAdjustmentCanRetryAfterRestock | Lỗi thiếu stock không giữ key; retry sau restock chỉ trừ một lần. |
| concurrentSameKeyWaitsForCommitOrTakesOverAfterRollback | Quan sát unique-key waiter, xác minh cả owner commit và rollback. |
| lateDatabaseFailureRollsBackStockJournalAndReceiptThenRetrySucceeds | Gây lỗi ở Product, movement hoặc receipt; tất cả rollback rồi retry được. |
| userScopedKeysDoNotExposeAnotherAdminsSnapshotAndCustomerCannotWrite | ADMIN có scope riêng; CUSTOMER403, anonymous401. |
| missingProductAndInvalidHeaderDoNotConsumeKeyAndIncompleteReceiptCannotCommit | Product thiếu404/key sai400; deferred trigger cấm receipt dở dang. |

| [ProductMetadataRevisionIT](src/test/java/com/example/ordermanagement/integration/ProductMetadataRevisionIT.java) method | Điều được chứng minh |
| --- | --- |
| guardedEditRejectsStaleTokenAndLegacyEditRemainsAvailable | Token cũ409, không gửi token vẫn sửa được theo compatibility contract. |
| inventoryAndAvailabilityDoNotInvalidateTokenAndOldOrdersKeepPriceSnapshots | Stock/active không tăng token; giá đơn cũ không đổi. |
| concurrentEditsWithSameRevisionHaveExactlyOneWinner | Hai edit độc lập cùng token có một winner. |
| metadataWaitsForOrderCommitWithoutOverwritingStockOrRejectingItsEditToken | Editor thực sự chờ product lock, giữ stock mới sau Order commit. |
| failedDatabaseWriteRollsBackMetadataAndRevisionTogether | Trigger gây lỗi, metadata và revision không được commit một phần. |

| Test đối soát | Điều được kiểm tra |
| --- | --- |
| [StockReconciliationServiceTest](src/test/java/com/example/ordermanagement/inventory/StockReconciliationServiceTest.java): distinguishesMissingOpeningHistoryFromDetectedInconsistency | Bảy snapshot mock phân biệt opening thiếu, chain gap, invalid balance và current mismatch. |
| Cùng file: missingProductUsesExisting404Exception | Dùng exception404 hiện có. |
| [StockReconciliationControllerTest](src/test/java/com/example/ordermanagement/web/StockReconciliationControllerTest.java): adminGetsDiagnostic200ForIncompleteHistory | DTO diagnostic200 dù chưa đủ lịch sử. |
| Cùng file: invalidProductIdsReturn400; missingProductReturnsStandard404 | Binding/validation và error shape. |
| Cùng file: customerAndAnonymousCannotInspectInventory; noRepairEndpointExists | CUSTOMER403/anonymous401, POST không có mapping405. |
| [StockReconciliationIT](src/test/java/com/example/ordermanagement/integration/StockReconciliationIT.java): zeroOpeningAndInactiveProductsAreConsistentWithoutChangingData | INITIAL_STOCK0 hợp lệ; inactive vẫn ADMIN đọc được, không ghi thêm. |
| Cùng file: legacyNoHistoryAndPartialHistoryAreIncompleteRatherThanAssumedZero | Không có opening thì không tự giả định zero hoặc backfill. |
| Cùng file: detectsChainGapsAndUsesRecordingIdsInsteadOfTimestamps | ID ghi nhận đúng cả khi timestamp đi lùi; gap bị phát hiện. |
| Cùng file: detectsCurrentStockMismatchButNeverRepairsItAndDatabaseRejectsUnbalancedEntries | CHECK chặn balance sai, diagnostic phát hiện current mismatch nhưng không sửa. |
| Cùng file: readerSeesCommittedStockAndHistoryTogetherWhileWriterCommitsOrRollsBack | Một SQL snapshot thấy stock/history cũ hoặc cùng commit, không thấy nửa transaction. |
| Cùng file: realDatabaseEndpointEnforcesAdminAndMissingProductResponses | Authorization và404 trong application context thật. |
| Cùng file: databaseAggregatesLargeProductHistoryAndRecordsItsActualExecutionPlan | 10.001 movement aggregate tại DB, có EXPLAIN ANALYZE/BUFFERS; không phải benchmark production. |

## Bản đồ source để mở nhanh khi luyện nói

| Muốn chứng minh điều gì? | Mở file/method |
| --- | --- |
| Khởi động, dependency và cấu hình | [Application][app], [pom.xml][pom], [application.yml][config] |
| HTTP/DTO và validation | [ProductController][pc], [OrderController][oc], [ProductRequest][preq], [CreateOrderRequest][oreq] |
| Nghiệp vụ và transaction | [OrderService.create/cancel/lockProducts][os], [ProductService][ps] |
| Row lock/JPQL/derived query | [ProductRepository][pr], [OrderRepository][or], [OrderItemRepository][oir] |
| Entity, giá, trạng thái, quantity, tiền | [Product][product], [CustomerOrder][order], [OrderItem][item], [OrderStatus][status] |
| Mapping response, generics | [ProductResponse][presp], [OrderResponse][oresp], [PageResponse][page] |
| Exception và JSON lỗi | [GlobalExceptionHandler][advice], [ApiError][apierror], [BadRequestException][bad], [ConflictException][conflict], [ResourceNotFoundException][notfound] |
| Quan hệ/ràng buộc DB | [Migration V1][schema], [Migration V3 lifecycle][schemalifecycle] |
| Bằng chứng test | [OrderServiceTest][ost], [ProductServiceTest][pst], [ApiControllerTest][webtest], [OrderManagementIT][it] |
| Cách chạy, không hardcode password | [Compose][compose], [Dockerfile][docker], [.env.example][env], [load-env.ps1][loadenv], [run-local.ps1][runlocal] |
| Demo request và CI | [requests.http][requests], [workflow][ci] |

[app]: src/main/java/com/example/ordermanagement/OrderManagementApplication.java
[pom]: pom.xml
[config]: src/main/resources/application.yml
[schema]: src/main/resources/db/migration/V1__create_order_management_tables.sql
[product]: src/main/java/com/example/ordermanagement/product/Product.java
[pc]: src/main/java/com/example/ordermanagement/product/ProductController.java
[ps]: src/main/java/com/example/ordermanagement/product/ProductService.java
[pr]: src/main/java/com/example/ordermanagement/product/ProductRepository.java
[preq]: src/main/java/com/example/ordermanagement/product/ProductRequest.java
[presp]: src/main/java/com/example/ordermanagement/product/ProductResponse.java
[order]: src/main/java/com/example/ordermanagement/order/CustomerOrder.java
[item]: src/main/java/com/example/ordermanagement/order/OrderItem.java
[oc]: src/main/java/com/example/ordermanagement/order/OrderController.java
[os]: src/main/java/com/example/ordermanagement/order/OrderService.java
[or]: src/main/java/com/example/ordermanagement/order/OrderRepository.java
[oir]: src/main/java/com/example/ordermanagement/order/OrderItemRepository.java
[oreq]: src/main/java/com/example/ordermanagement/order/CreateOrderRequest.java
[oresp]: src/main/java/com/example/ordermanagement/order/OrderResponse.java
[status]: src/main/java/com/example/ordermanagement/order/OrderStatus.java
[advice]: src/main/java/com/example/ordermanagement/common/GlobalExceptionHandler.java
[apierror]: src/main/java/com/example/ordermanagement/common/ApiError.java
[page]: src/main/java/com/example/ordermanagement/common/PageResponse.java
[bad]: src/main/java/com/example/ordermanagement/common/BadRequestException.java
[conflict]: src/main/java/com/example/ordermanagement/common/ConflictException.java
[notfound]: src/main/java/com/example/ordermanagement/common/ResourceNotFoundException.java
[ost]: src/test/java/com/example/ordermanagement/order/OrderServiceTest.java
[pst]: src/test/java/com/example/ordermanagement/product/ProductServiceTest.java
[webtest]: src/test/java/com/example/ordermanagement/web/ApiControllerTest.java
[it]: src/test/java/com/example/ordermanagement/integration/OrderManagementIT.java
[compose]: compose.yaml
[docker]: Dockerfile
[env]: .env.example
[loadenv]: scripts/load-env.ps1
[runlocal]: scripts/run-local.ps1
[requests]: requests.http
[ci]: .github/workflows/ci.yml
[review]: REVIEW.md

[schemalifecycle]: src/main/resources/db/migration/V3__extend_order_lifecycle_statuses.sql
[statustest]: src/test/java/com/example/ordermanagement/order/OrderStatusTest.java
[searchquerytest]: src/test/java/com/example/ordermanagement/product/ProductSearchQueryTest.java
[searchit]: src/test/java/com/example/ordermanagement/integration/ProductSearchIT.java
[searchquery]: src/main/java/com/example/ordermanagement/product/ProductSearchQuery.java
[specifications]: src/main/java/com/example/ordermanagement/product/ProductSpecifications.java

[movement]: src/main/java/com/example/ordermanagement/inventory/StockMovement.java
[movementrepo]: src/main/java/com/example/ordermanagement/inventory/StockMovementRepository.java
[movementresponse]: src/main/java/com/example/ordermanagement/inventory/StockMovementResponse.java
[movementquery]: src/main/java/com/example/ordermanagement/inventory/StockMovementQuery.java
[restockrequest]: src/main/java/com/example/ordermanagement/inventory/RestockRequest.java
[inventoryschema]: src/main/resources/db/migration/V4__create_stock_movements.sql
[movementtest]: src/test/java/com/example/ordermanagement/inventory/StockMovementTest.java
[inventorywebtest]: src/test/java/com/example/ordermanagement/web/InventoryControllerTest.java
[inventoryit]: src/test/java/com/example/ordermanagement/integration/InventoryManagementIT.java

[idemservice]: src/main/java/com/example/ordermanagement/order/IdempotentOrderService.java
[idemrepo]: src/main/java/com/example/ordermanagement/order/OrderIdempotencyRepository.java
[idemnormalizer]: src/main/java/com/example/ordermanagement/order/OrderRequestNormalizer.java
[idemschema]: src/main/resources/db/migration/V5__order_creation_idempotency.sql
[idemunit]: src/test/java/com/example/ordermanagement/order/IdempotentOrderServiceTest.java
[idemweb]: src/test/java/com/example/ordermanagement/web/OrderIdempotencyControllerTest.java
[idemit]: src/test/java/com/example/ordermanagement/integration/OrderIdempotencyIT.java

[openapiconfig]: src/main/java/com/example/ordermanagement/config/OpenApiConfig.java
[apidocit]: src/test/java/com/example/ordermanagement/integration/ApiDocumentationIT.java
[demoscript]: scripts/demo.ps1
[authservice]: src/main/java/com/example/ordermanagement/auth/AuthService.java
[authcontroller]: src/main/java/com/example/ordermanagement/auth/AuthController.java
[appuser]: src/main/java/com/example/ordermanagement/auth/AppUser.java
[registerrequest]: src/main/java/com/example/ordermanagement/auth/RegisterRequest.java
[loginrequest]: src/main/java/com/example/ordermanagement/auth/LoginRequest.java
[adminbootstrap]: src/main/java/com/example/ordermanagement/auth/AdminBootstrap.java
[jwtconfig]: src/main/java/com/example/ordermanagement/security/JwtConfig.java
[jwtproperties]: src/main/java/com/example/ordermanagement/security/JwtProperties.java
[securityconfig]: src/main/java/com/example/ordermanagement/security/SecurityConfig.java
[tokenservice]: src/main/java/com/example/ordermanagement/security/TokenService.java
[currentuser]: src/main/java/com/example/ordermanagement/security/CurrentUser.java
[securityerrors]: src/main/java/com/example/ordermanagement/security/SecurityErrorHandler.java
[authunit]: src/test/java/com/example/ordermanagement/auth/AuthServiceTest.java
[bootstraptest]: src/test/java/com/example/ordermanagement/auth/AdminBootstrapTest.java
[jwttest]: src/test/java/com/example/ordermanagement/security/JwtConfigTest.java
[securityweb]: src/test/java/com/example/ordermanagement/web/SecurityControllerTest.java
[authit]: src/test/java/com/example/ordermanagement/integration/AuthenticationAuthorizationIT.java
[securityschema]: src/main/resources/db/migration/V6__users_order_ownership_and_scoped_idempotency.sql
[initlocal]: scripts/init-local.ps1
[listquery]: src/main/java/com/example/ordermanagement/order/OrderListQuery.java
[listspec]: src/main/java/com/example/ordermanagement/order/OrderSpecifications.java
[listsummary]: src/main/java/com/example/ordermanagement/order/OrderSummaryResponse.java
[listingunit]: src/test/java/com/example/ordermanagement/order/OrderListQueryTest.java
[listingweb]: src/test/java/com/example/ordermanagement/web/OrderListingControllerTest.java
[listingit]: src/test/java/com/example/ordermanagement/integration/OrderListingIT.java
[availabilityschema]: src/main/resources/db/migration/V7__product_availability.sql
[availabilityrequest]: src/main/java/com/example/ordermanagement/product/ProductAvailabilityRequest.java
[adminproducts]: src/main/java/com/example/ordermanagement/product/AdminProductController.java
[availabilityweb]: src/test/java/com/example/ordermanagement/web/ProductAvailabilityControllerTest.java
[availabilityit]: src/test/java/com/example/ordermanagement/integration/ProductAvailabilityIT.java
[authenticatedbase]: src/test/java/com/example/ordermanagement/support/AuthenticatedIntegrationTest.java
[jwtfixture]: src/test/java/com/example/ordermanagement/support/JwtTestProperties.java
[testsecurity]: src/test/java/com/example/ordermanagement/support/TestSecurity.java
[updaterequest]: src/main/java/com/example/ordermanagement/product/UpdateProductRequest.java
[metadatatest]: src/test/java/com/example/ordermanagement/product/ProductMetadataTest.java
[adjustrequest]: src/main/java/com/example/ordermanagement/inventory/AdjustStockRequest.java
[adjustschema]: src/main/resources/db/migration/V8__manual_stock_adjustments.sql
[statushistory]: src/main/java/com/example/ordermanagement/order/OrderStatusHistory.java
[statushistoryquery]: src/main/java/com/example/ordermanagement/order/OrderStatusHistoryQuery.java
[statushistoryresponse]: src/main/java/com/example/ordermanagement/order/OrderStatusHistoryResponse.java
[statuschangerequest]: src/main/java/com/example/ordermanagement/order/OrderStatusChangeRequest.java
[statushistoryschema]: src/main/resources/db/migration/V9__order_status_history.sql
[expirationworker]: src/main/java/com/example/ordermanagement/order/OrderExpirationWorker.java
[expirationservice]: src/main/java/com/example/ordermanagement/order/OrderExpirationService.java
[expirationscheduler]: src/main/java/com/example/ordermanagement/order/OrderExpirationScheduler.java
[expirationcandidate]: src/main/java/com/example/ordermanagement/order/OrderExpirationCandidate.java
[expirationproperties]: src/main/java/com/example/ordermanagement/order/OrderExpirationProperties.java
[expirationconfig]: src/main/java/com/example/ordermanagement/order/OrderExpirationConfiguration.java
[ordercancellation]: src/main/java/com/example/ordermanagement/order/OrderCancellation.java
[expirationschema]: src/main/resources/db/migration/V10__automatic_order_expiration.sql
[expirationtest]: src/test/java/com/example/ordermanagement/order/OrderExpirationTest.java
[expirationit]: src/test/java/com/example/ordermanagement/integration/OrderExpirationIT.java
[reportrepo]: src/main/java/com/example/ordermanagement/report/AdminReportRepository.java
[reportservice]: src/main/java/com/example/ordermanagement/report/AdminReportService.java
[reportcontroller]: src/main/java/com/example/ordermanagement/report/AdminReportController.java
[reportwindow]: src/main/java/com/example/ordermanagement/report/ReportWindow.java
[reportperiod]: src/main/java/com/example/ordermanagement/report/ReportPeriod.java
[reportsummary]: src/main/java/com/example/ordermanagement/report/SalesSummaryResponse.java
[reporttop]: src/main/java/com/example/ordermanagement/report/TopProductsResponse.java
[reportlow]: src/main/java/com/example/ordermanagement/report/LowStockResponse.java
[reportmanual]: src/main/java/com/example/ordermanagement/report/StockAdjustmentSummaryResponse.java
[reportschema]: src/main/resources/db/migration/V11__index_manual_movement_reporting.sql
[reportwindowtest]: src/test/java/com/example/ordermanagement/report/ReportWindowTest.java
[reportmvctest]: src/test/java/com/example/ordermanagement/web/AdminReportControllerTest.java
[reportit]: src/test/java/com/example/ordermanagement/integration/AdminReportingIT.java
[statushistoryunit]: src/test/java/com/example/ordermanagement/order/OrderStatusHistoryTest.java
[statushistoryweb]: src/test/java/com/example/ordermanagement/web/OrderStatusHistoryControllerTest.java
[statushistoryit]: src/test/java/com/example/ordermanagement/integration/OrderStatusHistoryIT.java
[adjustdomaintest]: src/test/java/com/example/ordermanagement/product/ProductStockAdjustmentTest.java
[compatit]: src/test/java/com/example/ordermanagement/integration/MigrationCompatibilityIT.java
