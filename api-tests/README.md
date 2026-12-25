# QFlow API Tests (Bruno)

Collection Bruno (định dạng OpenCollection YAML, Bruno CLI 4.4+) kiểm thử HTTP API của Identity Service theo source hiện tại và [hợp đồng Phase 1](../docs/api/openapi-phase1.yaml).

## Cấu trúc

| Thư mục | Nội dung |
| --- | --- |
| `QFlow API Tests/opencollection.yml` | Auth mặc định `Bearer {{accessToken}}` và test contract chung cho mọi response: `X-Correlation-Id` là UUID, lỗi dùng `application/problem+json`, Problem Details có `type`, `title`, `status`, `correlationId` khớp header. |
| `environments/local.yml` | `identityBaseUrl`, `testPassword` (giá trị test) và `accessToken` (secret, truyền qua `--env-var`). |
| `identity/health` | `GET /actuator/health`. |
| `identity/register` | `POST /api/v1/auth/register`: thành công, thất bại và edge case. |
| `identity/errors` | 401 trên đường dẫn không tồn tại khi thiếu token, 404 khi có token hợp lệ và xử lý `X-Correlation-Id`. |
| `identity/jwks` | `GET /.well-known/jwks.json` và hợp đồng khóa công khai RSA. |
| `identity/login` | `POST /api/v1/auth/login`: access token, refresh cookie, sai mật khẩu, email lạ, khóa tạm và validation. |
| `identity/refresh` | `POST /api/v1/auth/refresh`: xoay refresh token, phát hiện reuse, thu hồi cả family và xóa cookie khi 401. |
| `identity/logout` | `POST /api/v1/auth/logout`: thu hồi family, idempotent 204, xóa cookie và chặn refresh sau logout. |
| `identity/users` | `GET /api/v1/users/me`: tài khoản hiện tại với token hợp lệ, 401 khi thiếu token hoặc payload bị sửa. |
| `identity/organizers` | `POST /api/v1/organizers/profile`, `GET /api/v1/organizers/profile/me`: nộp hồ sơ 201, đọc hồ sơ hiện tại 200, nộp trùng 409, chưa có hồ sơ 404, `orgName` rỗng 400 và thiếu token 401. |
| `identity/admin` | `PUT /api/v1/admin/users/{userId}/roles`, `PATCH /api/v1/admin/users/{userId}/status`, `GET /api/v1/admin/organizers`, `POST /api/v1/admin/organizers/{userId}/approve`, `POST /api/v1/admin/organizers/{userId}/reject`: chặn ATTENDEE (403) và thiếu token (401). |

Request cần tài khoản tự tạo email duy nhất (`qa.<timestamp>.<random>@example.com`), nên có thể chạy lặp lại và chạy riêng từng file (riêng `identity/refresh/23-rotated-token-after-reuse.yml` phụ thuộc `21-reused-token.yml` chạy trước trong cùng thư mục để lấy `rotatedToken`; `identity/logout/02-logout-again.yml` và `03-refresh-after-logout.yml` phụ thuộc `01-logout-success.yml` chạy trước trong cùng thư mục để lấy `loggedOutToken`). Test 409 và các test login/refresh/logout cần tài khoản tự đăng ký email trước bằng `bru.sendRequest`. Các request refresh và logout xóa cookie jar của Bruno trong `before-request` và gửi cookie thủ công qua header `Cookie` để kiểm soát chính xác giá trị cookie gửi lên (tránh cookie `Secure` từ request trước trong jar ghi đè hoặc bị bỏ qua qua `http://`).

## Chạy local

1. Chạy PostgreSQL theo [hướng dẫn Compose](../docs/deployment/local-compose.md):

   ```powershell
   docker compose --env-file .env -f infra/compose/compose.yml up -d --wait postgres
   ```

2. Chạy Identity trên host (cổng 8082). Compose không publish cổng của Identity và Gateway chưa có route tới Identity, nên Bruno gọi thẳng service:

   ```powershell
   $env:JWT_SIGNING_KEY_ID = "dev-rsa-1"
   $env:JWT_SIGNING_PRIVATE_KEY = (Resolve-Path .local/keys/jwt-signing.pem).Path
   .\mvnw.cmd -pl services/identity spring-boot:run "-Dspring-boot.run.jvmArguments=-Duser.timezone=UTC"
   ```

   Tạo khóa dev theo hướng dẫn Compose ở trên và nạp `IDENTITY_DB_PASSWORD` cùng các biến DB cần dùng vào môi trường trước khi chạy.

3. Chạy collection từ thư mục `api-tests/QFlow API Tests`:

   ```powershell
   bru run -r identity --env local --exclude-tags planned
   ```

   Request login thành công tự ghi `accessToken` trong phiên chạy Bruno. Các request trong `identity/users`, `identity/organizers`, `identity/admin` và `identity/errors/unknown-path-authenticated.yml` tự đăng ký và đăng nhập trong `before-request` nên chạy độc lập được. Giữ cờ `--exclude-tags planned` cho các endpoint bổ sung ở các task sau.

Thêm `--reporter-junit results.xml` hoặc `--reporter-html results.html` khi cần báo cáo dạng file.

## Chạy trên CI

[Workflow CI](../.github/workflows/ci.yml) chạy collection Identity sau Maven bằng action chính thức của Bruno. Job khởi động PostgreSQL riêng trên runner, chạy JAR của Identity và chờ health check trước khi gọi API. Các request gắn tag `planned` được loại khỏi lần chạy. Khi bước Bruno thất bại, artifact `bruno-reports` lưu báo cáo JUnit và log Identity nếu có.

## Lưu ý

- Mỗi lần chạy tạo khoảng 31 tài khoản test trong `identity_db`, phần lớn có domain `example.com`.
- Test 406 ghi nhận hành vi thực tế; mã này chưa được khai báo trong OpenAPI.
