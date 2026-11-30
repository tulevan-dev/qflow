# ADR-013 — Hash và giới hạn mật khẩu

- **Status** · Accepted for design.
- **Context** · Identity cần hash chậm và giới hạn đầu vào rõ ràng.
- **Decision** · Dùng BCrypt cost 12, tính tối thiểu 15 Unicode code point và tối đa 72 byte UTF-8 cho mật khẩu mới. Login kiểm cùng giới hạn và xác minh mật khẩu nguyên trạng.
- **Alternatives** · Argon2id có thêm chi phí bộ nhớ cho việc dò mật khẩu nhưng cần thêm dependency và đo bộ nhớ. BCrypt có sẵn qua Spring Security và dễ thiết lập.
- **Trade-offs** · Giới hạn 72 byte làm giảm số ký tự tối đa với mật khẩu đa byte. Cost 12 làm tăng CPU khi login và register.
- **Consequences** · T03 đo thời gian hash trên môi trường mục tiêu. Kiểm giới hạn theo byte ở server và test cả đầu vào đa byte. Không cắt hoặc chuẩn hóa mật khẩu.
