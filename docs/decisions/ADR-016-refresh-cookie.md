# ADR-016 — Phạm vi refresh cookie và chống CSRF

- **Status** · Accepted for design.
- **Context** · Browser tự đính kèm cookie vào refresh và logout. Hai endpoint có đường dẫn riêng.
- **Decision** · Cookie host-only `refresh_token` dùng `Path=/api/v1/auth`, `HttpOnly`, `Secure` và `SameSite=Strict`. Refresh và logout yêu cầu `Origin` thuộc allowlist và `X-QFlow-CSRF: 1`.
- **Alternatives** · Path chính xác `/api/v1/auth/refresh` bỏ sót logout. Path `/` gửi cookie rộng hơn. Có thể gom hai thao tác vào một URL nhưng làm API khó đọc.
- **Trade-offs** · Cookie cũng được gửi tới login và register trên cùng host. Hai endpoint đó bỏ qua refresh cookie đầu vào. Web và API phải cùng site để dùng `SameSite=Strict`.
- **Consequences** · Khi xoay hoặc xóa cookie, dùng cùng tên, host và Path. Chỉ cấu hình credentials cho origin cụ thể. Gateway cho phép preflight hợp lệ và Identity kiểm điều kiện CSRF kể cả khi gọi trực tiếp.
