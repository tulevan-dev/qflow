# ADR-017 — Cấp role ORGANIZER khi duyệt hồ sơ

- **Status** · Accepted for design.
- **Context** · Organizer cần được ADMIN xác minh trước khi nhận quyền organizer.
- **Decision** · Chỉ action approve mới cấp `ORGANIZER`, trong cùng transaction ghi `VERIFIED`. Route đổi role giữ nguyên trạng thái role `ORGANIZER` và trả 409 nếu yêu cầu thay đổi nó. Hồ sơ bị từ chối có thể nộp lại. ADMIN không được duyệt hồ sơ của mình.
- **Alternatives** · Cấp role lúc nộp hồ sơ buộc các service kiểm thêm trạng thái hồ sơ. Cấp lúc approve giữ một mốc rõ ràng.
- **Trade-offs** · Quyền mới xuất hiện trên access token tiếp theo. Thay đổi quy trình thu hồi quyền organizer sau này cần workflow riêng.
- **Consequences** · Kiểm cả transaction rollback khi một trong hai thao tác lỗi, và chặn đường gọi admin roles cấp `ORGANIZER`.
