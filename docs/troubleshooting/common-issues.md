# Xử lý lỗi thường gặp

Xem trạng thái container và log khi lệnh khởi động báo lỗi.

```bash
docker compose --env-file .env -f infra/compose/compose.yml ps -a
docker compose --env-file .env -f infra/compose/compose.yml logs --tail=100 gateway hello identity postgres kafka
```

| Triệu chứng | Cách kiểm tra |
| --- | --- |
| Compose báo biến môi trường bắt buộc | Tạo `.env` ở gốc repo và đặt ba mật khẩu theo [README](../../README.md#chạy-local). |
| Port 8080 hoặc 15432 đã được dùng | Kiểm tra tiến trình đang giữ cổng. Nếu chủ động đổi host port trong Compose, dùng cổng mới trong lệnh gọi từ máy host. |
| Hello lỗi xác thực sau khi đổi mật khẩu | PostgreSQL tạo role khi khởi tạo volume lần đầu. Dùng mật khẩu khớp với volume hiện có hoặc cập nhật role từ tài khoản quản trị. |
| Flyway báo checksum mismatch | Kiểm tra lịch sử đã áp dụng theo [Flyway migrations](../database/migrations.md) và khôi phục SQL đã chạy. Đưa thay đổi schema vào migration mới. |
| Compose báo `bind source path does not exist` cho thư mục khóa | Tạo khóa dev bằng `java tools/keys/GenerateDevRsaKey.java` từ gốc repo và kiểm tra `IDENTITY_JWT_KEYS_DIR` trong `.env`. |
| Identity báo `Failed to load RSA key for kid=...` | Không đọc được nguồn khóa. Kiểm tra file tồn tại, tiến trình có quyền đọc và `JWT_SIGNING_PRIVATE_KEY` là đường dẫn tuyệt đối khi chạy bằng Maven. Với khóa xác minh, kiểm tra đường dẫn khóa công khai của `kid` đó. Log không in đường dẫn để tránh lộ nội dung khóa. |
| Script tạo khóa báo `Could not generate development RSA keys` trên Linux | Kiểm tra chủ sở hữu bằng `ls -ld .local .local/keys`. Nếu Docker từng tạo thư mục với chủ sở hữu `root`, chạy `sudo chown -R "$(id -u):$(id -g)" .local` rồi tạo lại khóa. |
| Gateway chạy nhưng `/hello` lỗi | Kiểm tra trạng thái `hello`, `postgres` và đối chiếu `X-Correlation-Id` giữa log Gateway và Hello. |
| Kafka mất nhiều thời gian để healthy | Xem log Kafka và chờ broker KRaft sẵn sàng. Healthcheck có thời gian khởi động riêng. |

Khi cần tạo lại toàn bộ dữ liệu local, `docker compose --env-file .env -f infra/compose/compose.yml down -v` xóa cả ba volume dữ liệu của stack.
