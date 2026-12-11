# Bản Đồ KML (Android)

App Android mở file **KML / KMZ** (kết quả đo sóng, file trạm của nhà mạng...) và hiển thị lên bản đồ.

**Tải APK:** https://github.com/Minhcell/BANDOKML/releases/download/tai-ve/BANDOKML.apk

## Tính năng
- Mở file bằng nút **+** hoặc bấm vào file `.kml`/`.kmz` trong trình quản lý file, Zalo... (chọn "Bản Đồ KML").
- Hiện **điểm** (trạm, điểm đo), **đường** (đường đo, gx:Track), **vùng** (hình quạt, vùng phủ) đúng màu trong file.
- Vẽ nhanh hàng chục nghìn điểm; nhãn tên hiện khi phóng to.
- Chạm vào đối tượng để xem tên, dữ liệu kèm theo (CGI, LAC, Cell...), mô tả; chép tọa độ, chỉ đường bằng Google Maps.
- **Tìm kiếm** theo tên/CGI/LAC (gõ không dấu cũng được).
- **Lớp hiển thị**: bật/tắt theo file và thư mục trong KML.
- Mở chồng nhiều file (ví dụ: file trạm nhà mạng + kết quả đo sóng).
- Bản đồ nền OSM / địa hình (cần mạng, tự lưu vùng đã xem), hoặc **bản đồ offline** từ file `.mbtiles/.sqlite/.zip/.gemf`.
- Tự nạp lại dữ liệu lần trước khi mở app.

Build tự động bằng GitHub Actions (`.github/workflows/build.yml`).
