# ADR-018 — Khóa tạm theo tài khoản trong PostgreSQL

- **Status** · Accepted for design.
- **Context** · Gateway giới hạn theo IP. Identity cần giới hạn theo tài khoản để bảo vệ nhiều nguồn truy cập cùng một user.
- **Decision** · Lưu `failed_login_count` và `locked_until` trong `users`. Mặc định khóa 15 phút sau 5 lần sai liên tiếp. Login thành công hoặc hết thời gian khóa bắt đầu lại bộ đếm. Request trong lúc khóa không kéo dài khóa. Khóa tạm chỉ áp dụng cho login. Trạng thái `LOCKED` do ADMIN đặt chặn cả login lẫn refresh.
- **Alternatives** · Redis giảm ghi DB nhưng thêm phụ thuộc runtime vào Identity. PostgreSQL giữ trạng thái gần dữ liệu tài khoản và cho phép cập nhật có điều kiện.
- **Trade-offs** · Tài khoản có thể bị khóa tạm do người khác gửi thông tin sai. Rate limit ở Gateway giảm tải và khóa tự hết hạn.
- **Consequences** · Dùng cập nhật nguyên tử hoặc khóa hàng để tránh mất lần đếm. Mật khẩu sai, email lạ, tài khoản bị khóa hoặc đã xóa dùng cùng phản hồi 401. Với nhánh thiếu hash phù hợp, dùng dummy hash cùng cost để giảm khác biệt thời gian.
