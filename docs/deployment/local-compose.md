# Docker Compose local

Thực hiện từ thư mục gốc repo. Tạo `.env` theo [README](../../README.md#chạy-local). Dùng JDK 21 để tạo khóa ký dev một lần trước khi chạy Compose.

```bash
java tools/keys/GenerateDevRsaKey.java
```

Lệnh tạo khóa riêng và khóa công khai trong `.local/keys`. Compose mount thư mục này ở chế độ chỉ đọc. Nếu thư mục chưa tồn tại, Docker Engine trên Linux báo lỗi mount. Docker Desktop có thể tự tạo thư mục rỗng, khi đó Identity báo lỗi lúc khởi động. Trong cả hai trường hợp, tạo khóa rồi chạy lại Compose. Nếu dùng `--kid` khác mặc định, đặt cùng giá trị cho `JWT_SIGNING_KEY_ID` trong `.env`.

```bash
docker compose --env-file .env -f infra/compose/compose.yml up -d --build --wait
docker compose --env-file .env -f infra/compose/compose.yml ps
```

| Service | Địa chỉ |
| --- | --- |
| Gateway | `127.0.0.1:8080` trên máy host |
| Hello | `hello:8081` trong mạng Compose |
| Identity | `identity:8082` trong mạng Compose |
| PostgreSQL | `127.0.0.1:15432` trên host và `postgres:5432` trong mạng Compose |
| Redis | `redis:6379` trong mạng Compose |
| Kafka KRaft | `kafka:19092` trong mạng Compose |

## Chạy từng service ngoài container (UTC JVM)

Theo [chuẩn thời gian QFlow](../architecture/date-time-standard.md), luôn cố định timezone UTC cho JVM khi chạy local ngoài Compose:

- **IDE (IntelliJ / VS Code):** thêm VM option `-Duser.timezone=UTC`.
- **Maven Wrapper (`spring-boot:run`):** thêm `"-Dspring-boot.run.jvmArguments=-Duser.timezone=UTC"`, ví dụ:

```powershell
$env:JWT_SIGNING_KEY_ID = "dev-rsa-1"
$env:JWT_SIGNING_PRIVATE_KEY = (Resolve-Path .local/keys/jwt-signing.pem).Path
.\mvnw.cmd -pl services/identity spring-boot:run "-Dspring-boot.run.jvmArguments=-Duser.timezone=UTC"
```

Nạp `IDENTITY_DB_PASSWORD` và các biến DB cần dùng vào môi trường trước khi chạy. Maven chạy Identity từ `services/identity`, nên dùng đường dẫn tuyệt đối tới file PEM.

- **Chạy JAR trực tiếp:**

```bash
java -Duser.timezone=UTC -jar <app.jar>
```

Kiểm tra Gateway và đường gọi tới Hello. Trên Windows, dùng `curl.exe`.

```bash
curl -fsS http://127.0.0.1:8080/actuator/health
curl -i http://127.0.0.1:8080/hello
```

`down` dừng stack và giữ dữ liệu. Xem [xử lý lỗi thường gặp](../troubleshooting/common-issues.md) nếu container chưa healthy.

## Xoay khóa ký JWT

Thêm khóa công khai mới với `kid` mới vào `qflow.jwt.verification-keys` và công bố qua JWKS ít nhất một TTL cache trước khi chuyển khóa ký. Khi chuyển, giữ khóa công khai cũ trong `verification-keys` cho đến khi token cuối ký bằng khóa cũ hết hạn cộng độ lệch đồng hồ cho phép. [ADR-019](../decisions/ADR-019-jwks.md)

Tạo khóa mới trong thư mục riêng với `kid` mới:

```bash
java tools/keys/GenerateDevRsaKey.java --out-dir .local/keys-2 --kid dev-rsa-2
```

Không dùng `--force` để xoay khóa. Tùy chọn này ghi đè cả khóa công khai cũ. Nếu giữ nguyên `kid`, verifier còn cache khóa cũ sẽ từ chối token mới cho đến khi cache hết hạn.

Khi chạy Identity ngoài container, khai báo khóa xác minh bằng biến môi trường, tăng chỉ số `0` cho mỗi khóa tiếp theo. Ví dụ công bố trước khóa mới:

```powershell
$env:QFLOW_JWT_VERIFICATION_KEYS_0_KID = "dev-rsa-2"
$env:QFLOW_JWT_VERIFICATION_KEYS_0_PUBLIC_KEY = (Resolve-Path .local/keys-2/jwt-signing.pub.pem).Path
```

Khi chuyển khóa ký, trỏ `JWT_SIGNING_KEY_ID` và `JWT_SIGNING_PRIVATE_KEY` sang khóa mới, rồi đặt hai biến trên thành `kid` và khóa công khai cũ. Khởi động lại Identity sau mỗi lần đổi. File Compose hiện không truyền các biến `QFLOW_JWT_VERIFICATION_KEYS_*` vào container.
