# ADR-019 — JWKS, xác minh JWT và xoay khóa

- **Status** · Accepted for design.
- **Context** · Identity ký JWT và Gateway cùng resource server cần xác minh độc lập.
- **Decision** · Identity công bố public keys tại `/.well-known/jwks.json`. Ký RS256 bằng một private key hiện hành. Mỗi public key có `kid` riêng. Verifier ép RS256 và kiểm `iss`, `aud`, `sub`, `exp`, chọn khóa theo `kid`. Cache JWKS mặc định 5 phút và giới hạn refetch do `kid` lạ.
- **Alternatives** · Đóng gói một public key cố định giảm phụ thuộc mạng nhưng cần deploy đồng thời khi xoay. JWKS hỗ trợ publish nhiều khóa trong giai đoạn chuyển tiếp.
- **Trade-offs** · Lần lấy JWKS đầu tiên và cache miss cần Identity hoạt động. Nếu không có khóa phù hợp để xác minh, request không được qua.
- **Consequences** · Nạp private key từ secret hoặc file ngoài Git. Khi xoay, publish khóa mới trước ít nhất một TTL cache. Tiếp tục publish khóa cũ đến khi token cuối ký bằng khóa đó hết hạn cộng clock skew. Dùng URI JWKS nội bộ cấu hình được ở verifier.
