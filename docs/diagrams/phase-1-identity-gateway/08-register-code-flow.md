# P1-T03, P1-T04: flow code đăng ký để đọc và debug

Tài liệu mô tả code đang chạy của `POST /api/v1/auth/register`. Flow thiết kế nằm ở [PH1-D5](02-flows.md#ph1-d5--register).

Gateway chưa có route tới Identity (thuộc T11) và chưa có rate limit (T13). Khi debug, gọi thẳng Identity ở cổng 8082.

## 1. Đường chạy chính

Số thứ tự trên hình khớp với bảng breakpoint ở mục 3.

```mermaid
sequenceDiagram
  autonumber
  actor C as Client
  participant F as IdentityCorrelationFilter
  participant M as Spring MVC
  participant A as AuthController
  participant R as RegisterUserUseCase
  participant H as BcryptPasswordHasher
  participant J as JpaUserRepository
  participant DB as identity_db

  C->>F: POST /api/v1/auth/register
  F->>M: Gắn correlation ID vào request, header, MDC
  M->>M: Đọc JSON thành RegisterRequest
  M->>M: Kiểm ValidEmail và ValidPassword
  M->>A: register(request)
  A->>R: register(email, password)
  R->>R: Email.of: trim và lower-case
  R->>H: hash(password), BCrypt cost 12
  H-->>R: passwordHash
  R->>R: User.register: ACTIVE, ATTENDEE, giờ từ Clock
  R->>J: add(user), proxy mở transaction
  J->>DB: flush: INSERT users, INSERT user_roles
  alt Email chưa có
    DB-->>J: Ghi được, proxy commit
    J-->>R: Trở về
    R-->>A: User
    A-->>C: 201 gồm id, email, roles
  else Trùng lower(email)
    DB-->>J: SQLState 23505, ux_users_email_lower
    J-->>M: EmailAlreadyRegisteredException, proxy rollback
    M-->>C: IdentityExceptionHandler trả 409
  end
```

Ba điểm cần để ý khi đọc:

- Hash chạy trước khi mở transaction, nên khoảng 230 ms BCrypt không giữ kết nối DB.
- Code không `SELECT` email trước. Unique index của PostgreSQL quyết định ai thắng khi hai request đến cùng lúc.
- `RegisterRequest` chỉ có `email` và `password`, nên `roles`, `id`, `status` do client gửi bị bỏ qua.

## 2. Request lỗi dừng ở đâu

```mermaid
flowchart TB
  IN["Request"] --> CT{"Content-Type là JSON?"}
  CT -->|"không"| E415["415 unsupported-media-type"]
  CT -->|"có"| JS{"JSON đọc được, email và password là chuỗi?"}
  JS -->|"không"| E400A["400 validation-error, không có errors"]
  JS -->|"có"| VA{"Qua Bean Validation?"}
  VA -->|"không"| E400B["400 validation-error, có errors theo field"]
  VA -->|"có"| UQ{"INSERT qua unique index?"}
  UQ -->|"trùng email"| E409["409 email-already-registered"]
  UQ -->|"lỗi khác"| E500["500 internal-server-error"]
  UQ -->|"có"| OK["201"]
```

`IdentityExceptionHandler` xử lý mọi nhánh lỗi trên. Lỗi 409 đi qua `handleEmailAlreadyRegistered`, các lỗi còn lại đi qua `handleExceptionInternal`. Chỉ lỗi thoát ra ngoài Spring MVC mới tới `IdentityErrorController`.

## 3. Thứ tự đọc và breakpoint

| Bước trên hình | Vị trí | Cần xem |
| --- | --- | --- |
| 2 | [IdentityCorrelationFilter:25](../../../services/identity/src/main/java/com/qflow/identity/infrastructure/observability/IdentityCorrelationFilter.java#L25) | `id` lấy từ header hay sinh mới |
| 3 | [StrictStringDeserializer:17](../../../services/identity/src/main/java/com/qflow/identity/api/validation/StrictStringDeserializer.java#L17) | Số, boolean, object bị từ chối thay vì ép thành chuỗi |
| 4 | [EmailConstraintValidator:12](../../../services/identity/src/main/java/com/qflow/identity/api/validation/EmailConstraintValidator.java#L12), [PasswordPolicy:30](../../../services/identity/src/main/java/com/qflow/identity/domain/user/PasswordPolicy.java#L30) | Email ASCII hợp lệ; mật khẩu từ 15 code point đến 72 byte UTF-8 |
| 5, 6 | [AuthController:46](../../../services/identity/src/main/java/com/qflow/identity/api/auth/AuthController.java#L46) | Controller chỉ chuyển hai field |
| 7 | [Email:16](../../../services/identity/src/main/java/com/qflow/identity/domain/user/Email.java#L16) | `value` trước và sau chuẩn hóa |
| 8, 9 | [BcryptPasswordHasher:18](../../../services/identity/src/main/java/com/qflow/identity/infrastructure/security/BcryptPasswordHasher.java#L18) | Kiểm policy lần hai, hash có tiền tố `$2a$12$` |
| 10 | [User:63](../../../services/identity/src/main/java/com/qflow/identity/domain/user/User.java#L63) | Role, status và hai timestamp do server gán |
| 11, 12 | [JpaUserRepository:31](../../../services/identity/src/main/java/com/qflow/identity/infrastructure/persistence/JpaUserRepository.java#L31) | `persist` chưa chạy SQL, `flush` ở dòng 32 mới chạy |
| 17, 18 | [JpaUserRepository:34](../../../services/identity/src/main/java/com/qflow/identity/infrastructure/persistence/JpaUserRepository.java#L34) | `constraintName` trong exception |
| 19 | [IdentityExceptionHandler:44](../../../services/identity/src/main/java/com/qflow/identity/api/error/IdentityExceptionHandler.java#L44) | Exception của domain thành Problem Details 409 |
| Lỗi 400, 415, 500 | [IdentityExceptionHandler:117](../../../services/identity/src/main/java/com/qflow/identity/api/error/IdentityExceptionHandler.java#L117) | `ex` và `status`; `body` của Spring bị thay bằng body theo chuẩn QFlow |

Schema và index nằm ở [V1__identity_baseline.sql](../../../services/identity/src/main/resources/db/migration/V1__identity_baseline.sql).

## 4. Chạy ở chế độ debug

1. Tạo `.env` theo [README](../../../README.md#chạy-local), rồi bật riêng PostgreSQL:

   ```powershell
   docker compose --env-file .env -f infra/compose/compose.yml up -d --wait postgres
   ```

2. Trong IDE, debug `IdentityApplication` với VM option `-Duser.timezone=UTC` và biến môi trường `IDENTITY_DB_PASSWORD` giống trong `.env`. Ứng dụng không tự đọc file `.env`.
3. Nếu muốn thấy `correlationId` trong log console, thêm biến `LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs`.
4. Gửi request bằng HTTP Client của IDE:

   ```http
   POST http://127.0.0.1:8082/api/v1/auth/register
   Content-Type: application/json
   X-Correlation-Id: e4eaaaf2-d142-44e1-86b4-dc0f58afc8db

   {"email": "Debug.User@Example.com", "password": "debug password 123", "roles": ["ADMIN"]}
   ```

Các request nên thử lần lượt:

| Thay đổi so với request trên | Kết quả | Breakpoint đáng dừng |
| --- | --- | --- |
| Giữ nguyên | 201, email chữ thường, chỉ có `ATTENDEE` | `RegisterUserUseCase:27` |
| Gửi lại với email viết hoa hết | 409 | `JpaUserRepository:34` |
| `password` là `"short"` | 400 có `errors` | `PasswordPolicy:30` |
| `password` là số `123456789012345` | 400 không có `errors` | `StrictStringDeserializer:17` |
| `Content-Type: text/plain` | 415 | `IdentityExceptionHandler:117` |

Lưu ý khi debug:

- Dùng email có tên miền thật như `example.com`. Validator từ chối `.local` và `.test`.
- Để xem hai request tranh nhau, đặt breakpoint ở `JpaUserRepository:33` và `39` theo kiểu *Suspend: Thread*. Request dừng sau `flush` vẫn giữ transaction, nên request trùng email sẽ chờ ở `flush` cho đến khi transaction đầu kết thúc.
- Không dùng mật khẩu thật khi bật log DEBUG cho `org.springframework.web`. Spring in cả giá trị mật khẩu bị từ chối.
