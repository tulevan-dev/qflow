# QFlow

QFlow là nền tảng bán vé sự kiện cộng đồng với phòng chờ ảo để điều tiết lượt mua. Phase 0 dựng nền tảng chạy local gồm Gateway, Hello, PostgreSQL, Redis và Kafka.

## Chạy local

Cài Git, Docker có Compose (`docker compose version`) và JDK 21 để tạo khóa dev và chạy kiểm thử. Repo có sẵn Maven Wrapper.

```bash
git clone --branch develop https://github.com/tulevan-dev/qflow.git
cd qflow
cp .env.example .env
```

Trong PowerShell, dùng `Copy-Item .env.example .env` ở bước cuối. Mở `.env` và đặt mật khẩu local cho `POSTGRES_ADMIN_PASSWORD`, `HELLO_DB_PASSWORD` và `IDENTITY_DB_PASSWORD`.

Từ thư mục gốc, tạo khóa ký dev cho Identity một lần rồi khởi động stack Compose.

```bash
java tools/keys/GenerateDevRsaKey.java
docker compose --env-file .env -f infra/compose/compose.yml up -d --build --wait
```

```bash
docker compose --env-file .env -f infra/compose/compose.yml ps
curl -i http://127.0.0.1:8080/hello
```

Dùng `curl.exe` trên Windows. Gateway trả HTTP 200 với header `X-Correlation-Id` và JSON có `"service": "hello"`.

Mở [Swagger UI](http://127.0.0.1:8080/swagger-ui.html) để xem hợp đồng API và gọi thử endpoint qua Gateway.

## Kiểm thử

```bash
./mvnw -B spotless:check verify
```

Trong PowerShell, chạy `.\mvnw.cmd -B spotless:check verify`.

Lệnh này chạy test, kiểm tra format bằng Spotless và ba công cụ phân tích tĩnh. CI chạy cùng lệnh trên pull request.

| Công cụ | Phạm vi | Kiểm tra | Cấu hình |
| --- | --- | --- | --- |
| Checkstyle | Source chính và test | Quy ước code: tên, import, dấu ngoặc, `System.out` | [checkstyle.xml](tools/quality/checkstyle.xml) |
| PMD | Source chính | Mẫu code dễ sai: `catch` rỗng, so chuỗi bằng `==`, tài nguyên chưa đóng | [pmd-ruleset.xml](tools/quality/pmd-ruleset.xml) |
| SpotBugs | Bytecode chính | Bug: so sánh khác kiểu, bỏ quên giá trị trả về | [spotbugs-exclude.xml](tools/quality/spotbugs-exclude.xml) |

Để chỉ chạy format và phân tích tĩnh, không cần Docker, thêm `-DskipTests` vào lệnh trên. Lỗi format sửa bằng `./mvnw spotless:apply`.

## Dừng hệ thống

```bash
docker compose --env-file .env -f infra/compose/compose.yml down
```

Thêm `-v` chỉ khi muốn xóa dữ liệu local của cả PostgreSQL, Redis và Kafka.

## Cấu trúc repo

| Thư mục | Nội dung |
| --- | --- |
| `services/gateway`, `services/hello` | Hai module Java đang chạy |
| `infra/compose` | Compose stack, Dockerfile và script khởi tạo PostgreSQL |
| `contracts`, `libs`, `tools`, `web` | Khung cho các phase sau |
| `docs` | Tài liệu dự án |
| `.github/workflows` | CI trên GitHub Actions |

## Tài liệu

- Kiến trúc và thuật ngữ [Tổng quan](docs/architecture/overview.md) · [Glossary](docs/glossary.md)
- HTTP [API Phase 0](docs/api/README.md) · [Chuẩn lỗi](docs/api/error-model.md)
- PostgreSQL [Ownership](docs/database/ownership.md) · [Flyway migrations](docs/database/migrations.md)
- Quyết định kỹ thuật [ADR](docs/decisions/README.md)
- Vận hành local [Docker Compose](docs/deployment/local-compose.md) · [Xử lý lỗi thường gặp](docs/troubleshooting/common-issues.md)
- Số đo CI [Performance journal](docs/learning/perf-journal.md)
