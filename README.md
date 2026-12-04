# Bình Ebike 86 Panel — Android APK

## Cách tải lên GitHub để tự build APK (chỉ mất 20 giây)
1. Giải nén file zip này.
2. Trên kho GitHub → **Add file → Upload files** → **kéo thả nguyên thư mục `app`** vào trình duyệt → bấm **Commit changes**.
3. Tạo tệp `.github/workflows/build-apk.yml` (Add file → Create new file) và dán nội dung từ tệp `.github/workflows/build-apk.yml` trong gói giải nén → bấm **Commit changes**.
4. Vào tab **Actions** chờ 20 giây → tải `luckfox-86-panel-apk` → gỡ app cũ trên điện thoại rồi cài `luckfox-86-panel.apk`.

## Cập nhật V1.1 — đồng bộ với ESP32
- Thêm **trang thứ 6 (chấm cuối)**: *PIN JK BMS · ESP32* — xem pin JK BMS (Bluetooth) mà ESP32 đọc, trạng thái ESP32 (phiên bản, Wi-Fi, RAM). Dữ liệu đi qua cloud `/api/esp/state` nên dùng được cả 4G/5G.
- Bấm *Quét JK BMS* → chọn pin; *Dừng theo dõi* để ngừng. ESP32 gửi dữ liệu pin khoảng 60 giây/lần.
- Dùng cùng mã khóa với web chính (⚙ → Chung). Cần web `binh-ebike-webapp` đã có các đường `/api/esp/*` (PR #1 đã merge).
- Vuốt ngang để chuyển giữa 6 trang.