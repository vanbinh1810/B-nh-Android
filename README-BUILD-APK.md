# Hướng dẫn tạo file cài đặt `.apk` cho Android

Dự án này đóng gói toàn bộ giao diện **Luckfox 86 Panel** (đã tích hợp sẵn **Home Assistant WebSocket** cho mạng LAN) thành ứng dụng Android toàn màn hình, giữ sáng màn hình, chạy trực tiếp trên điện thoại hoặc máy tính bảng Android.

## Cách 1: Build APK miễn phí trên GitHub (không cần cài Android Studio)
1. Tạo một kho (repository) mới trên GitHub.
2. Giải nén tệp zip này và tải toàn bộ thư mục bên trong (bao gồm cả thư mục `.github`) lên kho GitHub đó.
3. Vào tab **Actions** trên GitHub → chọn workflow **Build Android APK** → bấm **Run workflow** (hoặc chờ tự chạy sau khi push).
4. Sau khoảng 1–2 phút, tải tệp **`luckfox-86-panel-apk`** ở mục **Artifacts**, giải nén lấy file **`app-debug.apk`** và cài lên điện thoại Android.

## Cách 2: Build bằng Android Studio trên máy tính
1. Giải nén tệp zip này.
2. Mở **Android Studio** → **Open** → chọn thư mục vừa giải nén.
3. Vào menu **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
4. Lấy tệp `.apk` tại `app/build/outputs/apk/debug/app-debug.apk` và chép sang điện thoại cài đặt.

## Kết nối Home Assistant trên điện thoại
1. Mở ứng dụng trên điện thoại Android (cùng mạng Wi-Fi với Home Assistant).
2. Chạm biểu tượng **⚙** góc trên bên phải → tab **Chung**.
3. Nhập địa chỉ Home Assistant (ví dụ `http://192.168.1.10:8123`) và **Long-Lived Access Token** → bấm **Kết nối Home Assistant**.
