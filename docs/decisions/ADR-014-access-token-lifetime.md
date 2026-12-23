# ADR-014 — Thời hạn access token

- **Status** · Accepted for design.
- **Context** · Gateway và Identity xác minh JWT tại chỗ. Quyền có thể đổi trong lúc JWT còn hạn.
- **Decision** · Access token sống 10 phút theo mặc định, cấu hình ở Identity. Verifier cho phép clock skew tối đa 30 giây.
- **Alternatives** · 15 phút giảm tần suất refresh nhưng kéo dài thời gian quyền cũ còn hiệu lực. 10 phút rút ngắn khoảng đó.
- **Trade-offs** · Client refresh thường xuyên hơn. Token đã phát có thể vẫn được chấp nhận đến `exp` cộng clock skew sau logout hoặc đổi quyền.
- **Consequences** · Login và refresh trả `expiresIn` theo giây. Refresh đọc lại trạng thái và quyền từ DB. Dùng `Clock` điều khiển được trong test. Logout chỉ chặn refresh, không thu hồi access token đã phát. Phase 1 không dùng denylist jti; nếu sau này cần chặn ngay, cân nhắc denylist trong Redis.
