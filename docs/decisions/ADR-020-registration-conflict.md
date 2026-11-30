# ADR-020 — Phản hồi khi email đã đăng ký

- **Status** · Accepted for design.
- **Context** · Email duy nhất không phân biệt hoa thường, kể cả khi hai request đăng ký đồng thời.
- **Decision** · Identity chuẩn hóa email, để DB cưỡng chế UNIQUE trên `lower(email)` và trả 409 Problem Details `email-already-registered` khi vi phạm. Đăng ký thành công trả 201 và role `ATTENDEE` do server gán.
- **Alternatives** · Phản hồi trung tính giảm dò email nhưng cần một luồng xác minh thông tin liên hệ để tránh báo thành công cho yêu cầu không tạo tài khoản. 409 giải thích trực tiếp lỗi cho người dùng.
- **Trade-offs** · Kết quả đăng ký tiết lộ email đã tồn tại. Gateway giới hạn tốc độ register và login vẫn trả lỗi chung.
- **Consequences** · Ánh xạ đúng lỗi trùng email, giữ transaction tạo user và role, kiểm thử hai đăng ký đồng thời.
