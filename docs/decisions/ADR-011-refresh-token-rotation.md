# ADR-011 — Refresh token rotation và phát hiện reuse

- **Status** · Accepted for design.
- **Context** · Một phiên đăng nhập có nhiều thế hệ refresh token và có thể nhận request đồng thời.
- **Decision** · Dùng refresh token opaque ngẫu nhiên 256 bit, chỉ lưu hash SHA-256. Mỗi lần xoay giữ `family_id`, thu hồi token cũ và nối `replaced_by` đến token mới trong cùng transaction. Nếu token đã xoay xuất hiện lại khi còn hạn, thu hồi cả family. Hai request dùng cùng token được xử lý theo quy tắc reuse nghiêm ngặt.
- **Alternatives** · Token dùng lại đến khi hết hạn đơn giản hơn nhưng không nhận diện reuse. Grace window giảm đăng xuất do request trùng nhưng mở thêm thời gian chấp nhận token cũ.
- **Trade-offs** · Request refresh đồng thời có thể khiến cả phiên bị thu hồi ngay sau khi một request thành công. Client cần single-flight và tránh retry refresh tự động.
- **Consequences** · Giữ token đã thu hồi để nhận diện reuse. Serialize thay đổi phiên theo user trong PostgreSQL để rotation, reuse và logout không bỏ sót token kế tiếp. Commit thu hồi trước khi trả 401. Logout chặn refresh của family tương ứng. Access token đã phát hết hiệu lực theo TTL.
