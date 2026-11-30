# ADR-015 — Thời hạn refresh token và phiên

- **Status** · Accepted for design.
- **Context** · Phiên cần gia hạn khi người dùng hoạt động và có mốc kết thúc tuyệt đối.
- **Decision** · Refresh token có hạn mặc định 7 ngày. Mỗi rotation dùng hạn nhỏ hơn giữa thời điểm hiện tại cộng 7 ngày và mốc 30 ngày kể từ login. Lưu mốc tuyệt đối cùng token trong family.
- **Alternatives** · Hạn trượt đơn thuần cần ít trạng thái hơn nhưng có thể kéo dài phiên vô hạn. Hạn cố định từ login đơn giản nhưng lần xoay gần cuối kỳ có rất ít thời gian sử dụng.
- **Trade-offs** · Cần thêm một mốc thời gian trong DB. Người dùng hoạt động liên tục đăng nhập lại khi đạt giới hạn tuyệt đối.
- **Consequences** · Cookie `Max-Age` phản ánh thời gian còn lại thực tế. Giữ bản ghi đã xoay ít nhất đến khi hết hạn để nhận diện reuse.
