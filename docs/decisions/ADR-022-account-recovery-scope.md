# ADR-022 — Phạm vi xác minh email và khôi phục tài khoản

- **Status** · Accepted for design.
- **Context** · Phase 1 cần một luồng Identity hoàn chỉnh để học xác thực và phân quyền. Email delivery và vòng đời token khôi phục cần thêm thiết kế vận hành.
- **Decision** · Hoãn xác minh email và quên mật khẩu. Email ở Phase 1 là định danh đăng nhập. Trạng thái `VERIFIED` của organizer thuộc nghiệp vụ duyệt hồ sơ.
- **Alternatives** · Làm ngay giúp tài khoản tự phục hồi nhưng thêm tích hợp email, token một lần và nhiều tình huống bảo mật. Hoãn giữ trọng tâm ở phiên đăng nhập và RBAC.
- **Trade-offs** · Người dùng chưa thể tự lấy lại quyền truy cập nếu quên mật khẩu. Hệ thống chưa chứng minh họ sở hữu địa chỉ email.
- **Consequences** · Chỉ thêm recovery khi có thiết kế riêng cho delivery, expiry và chống lạm dụng. OpenAPI Phase 1 mô tả phạm vi hiện tại.
