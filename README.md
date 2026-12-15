# AI Player for Android

AI Player phát video trên Android, nhận dạng lời thoại bằng Vosk và dịch từng câu bằng M2M100. Bạn có thể xem phụ đề, nghe lời gốc hoặc bản dịch bằng giọng đọc của thiết bị và dùng Qwen3 để rà soát văn bản.

Trong ứng dụng, chạm biểu tượng bánh răng rồi mở **Cài đặt → Hướng dẫn** (**Settings → Help**). Mã nguồn hiện tại dùng phiên bản **0.2.3** (`versionCode = 23`).

[Bắt đầu với transcript](#transcript-bản-dịch-và-phụ-đề) · [Quản lý model](#tải-cài-lại-và-xuất-model) · [Ủng hộ tác giả](#ủng-hộ-tác-giả)

## Giao diện ứng dụng

Ảnh chụp AI Player trên Android với video và phụ đề mẫu.

| Màn hình chính                                                                                               | Trình phát và phụ đề                                                                             | Transcript                                                                                                      |
| ------------------------------------------------------------------------------------------------------------ | ------------------------------------------------------------------------------------------------ | --------------------------------------------------------------------------------------------------------------- |
| <img src="docs/screenshots/home.jpg" width="240" alt="Màn hình chính với video mẫu trong danh sách gần đây"> | <img src="docs/screenshots/player.jpg" width="240" alt="Trình phát video với phụ đề tiếng Việt"> | <img src="docs/screenshots/transcript.jpg" width="240" alt="Transcript với lời gốc, bản dịch và mốc thời gian"> |

Trong trình phát, **Transcript** hiển thị lời gốc và bản dịch theo mốc thời gian của từng câu. Chạm vào câu để tua đến mốc đó.


## Ủng hộ tác giả

Trên bản APK GitHub đã cấu hình VietQR, mở **Cài đặt → Thông tin ứng dụng → Ủng hộ tác giả**. Bạn có thể quét mã hoặc sao chép số tài khoản để chuyển khoản trong ứng dụng ngân hàng và tự chọn số tiền. Mọi tính năng AI Player vẫn miễn phí.

<img src="docs/VietQR.jpg" width="178" alt="Mã VietQR ủng hộ tác giả AI Player qua ngân hàng MB">

<details>
<summary>Cấu hình bản APK phát hành</summary>

Trong `app/src/standalone/assets/author-support/`, sao chép `docs/VietQR.jpg` thành `vietqr.jpg` và tạo tệp `recipient.properties` (UTF-8) có ba dòng `bank=<ngân hàng>`, `name=<tên người nhận>`, `account=<số tài khoản>`. Dùng thông tin trùng với mã QR và kiểm tra người nhận trong ứng dụng ngân hàng trước khi phát hành. Để đóng gói các tệp này, build riêng APK GitHub bằng `./gradlew -PaiplayerIncludeAuthorSupport=true :app:assembleRelease` (trên Windows dùng `.\gradlew.bat`). Khi tạo AAB cho Google Play, dùng cấu hình mặc định để giữ thông tin ủng hộ ngoài gói Play.

</details>

## Cài đặt từ GitHub

Cần thiết bị chạy **Android 8.0 (API 26) trở lên** và hỗ trợ **ARM64 (`arm64-v8a`)**. Yêu cầu này áp dụng cho cả APK Standalone và bản Google Play.

Để kiểm tra ABI qua ADB, chạy `adb shell getprop ro.product.cpu.abilist` và tìm `arm64-v8a` trong kết quả.

### Cập nhật ứng dụng

Trong **Cài đặt → Thông tin ứng dụng**, xem phiên bản đang cài và kênh phát hành, rồi chọn **Kiểm tra cập nhật**. Kết quả hiển thị trạng thái và thời điểm kiểm tra. Bản Standalone hiển thị thêm phiên bản và mã bản dựng trên GitHub khi tìm được bản phát hành, kèm nút **Xem bản phát hành**. Mở **Chi tiết bản dựng** để tra thông tin kỹ thuật và dùng biểu tượng **Sao chép bản dựng** khi cần gửi hỗ trợ.

Khi bật **Tự động kiểm tra cập nhật**, AI Player kiểm tra tối đa một lần mỗi 24 giờ trong lúc ứng dụng đang mở. **Để sau** hoãn thông báo cùng phiên bản trong 7 ngày. Nút kiểm tra thủ công luôn có sẵn.

- **Google Play** tải bản cập nhật nền sau khi người dùng đồng ý. Chọn **Khởi động lại để cập nhật** khi đã hoàn tất phát video và các tác vụ.
- **APK từ GitHub** kiểm tra bản ổn định mới nhất. Chọn **Xem bản phát hành**, tải APK từ trình duyệt rồi cài thủ công. Nếu đang dùng bản debug, dùng APK debug mới hơn cùng chữ ký để cập nhật tại chỗ.

Khi phát hành Standalone, ký APK bằng khóa tương thích với bản đã phân phối và tăng `versionCode`. Sau khi đặt tên tệp là `app-standalone-release.apk`, tạo metadata từ chính APK đã ký:

```powershell
.\scripts\new-standalone-update-manifest.ps1 -ApkPath .\app-standalone-release.apk -BuildToolsPath 'C:\path\to\Android\Sdk\build-tools\36.0.0'
```

Đính kèm APK và `update.json` vào cùng một GitHub Release ổn định trước khi công bố. Giữ tên APK này để trình cập nhật của các bản đã phát hành vẫn tìm thấy tệp. AI Player đọc mã phiên bản từ metadata và mở trang phát hành. Android kiểm tra chữ ký khi cài đè.

### Cài bản standalone release đã ký

1. Mở [GitHub Releases](https://github.com/khoalpa/ai.player.android/releases), chọn bản phát hành và tải `app-standalone-release.apk` trong mục **Assets**. Nếu chưa có APK trên Releases và bạn đã build bản đã ký bằng Android Studio, dùng tệp `app/release/app-release.apk` trong dự án hoặc đường dẫn xuất đã chọn khi build.
2. Nếu tải trên máy tính, chép APK sang điện thoại. Mở tệp APK bằng trình quản lý tệp hoặc từ mục tải xuống của trình duyệt.
3. Khi Android hỏi quyền, bật **Cho phép từ nguồn này** cho ứng dụng đang mở APK. Quay lại màn hình cài đặt, chọn **Cài đặt**, rồi chọn **Mở** để chạy AI Player.

Để cài từ máy tính qua ADB, bật **Gỡ lỗi USB** trên điện thoại, kết nối cáp USB và chấp nhận yêu cầu xác thực. Mở PowerShell tại thư mục chứa APK rồi chạy:

```powershell
adb devices
adb install -r .\app-standalone-release.apk
```

Kiểm tra thiết bị hiện trạng thái `device` và lệnh cài trả về `Success`. Khi cập nhật tại chỗ, APK cần có chữ ký tương thích với bản đang cài và mã phiên bản bằng hoặc cao hơn. Nếu bản đang cài dùng khóa debug, xem cách xử lý lỗi chữ ký bên dưới trước khi gỡ ứng dụng.

### APK debug từ GitHub Actions

Nếu chưa có bản standalone trên Releases hoặc cần thử một commit cụ thể, dùng APK debug từ GitHub Actions.

1. Đăng nhập GitHub và mở workflow [Android build](https://github.com/khoalpa/ai.player.android/actions/workflows/android-build.yml).
2. Chọn lần chạy thành công mới nhất của nhánh `main` hoặc lần chạy ứng với commit bạn muốn thử. Ở cuối trang **Summary**, tải artifact **ai-player-debug-apk** trong mục **Artifacts**. Artifact được giữ 14 ngày. Nếu đã hết hạn, chọn lần chạy thành công còn artifact hoặc tự build theo hướng dẫn bên dưới.
3. Giải nén tệp ZIP và lấy `app-debug.apk` để dùng thử.
4. Chuyển APK sang điện thoại nếu tải trên máy tính. Mở APK trên điện thoại, cấp quyền **Cài đặt ứng dụng không rõ nguồn gốc** cho trình duyệt hoặc trình quản lý tệp đang mở APK khi Android yêu cầu, rồi chọn **Cài đặt**.

Nếu dùng ADB, bật **Gỡ lỗi USB**, kết nối điện thoại và chạy lệnh sau từ thư mục chứa APK.

```powershell
adb devices
adb install -r .\app-debug.apk
```

Nếu gặp `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, APK đang cài và APK mới có chữ ký khác nhau. Dùng APK có cùng chữ ký để cập nhật và giữ dữ liệu. Nếu cần gỡ bản cũ trước khi cài, hãy lưu lại dữ liệu cần giữ vì thao tác gỡ sẽ xóa dữ liệu riêng của ứng dụng.

## Mở và lưu video

- **Mở video → Chọn tệp trên thiết bị** để phát tệp cục bộ. Màn hình khởi động hiển thị tối đa hai video gần đây và cho phép mở lại tại vị trí đã lưu.
- **Mở video → Tải video từ URL**. Dán liên kết HTTPS rồi chọn **Kiểm tra liên kết**. Chọn **Phát** để xem trực tuyến hoặc **Tải video** nếu nguồn có tùy chọn lưu. Với URL trang web, chọn **Tìm video trên trang**. Nếu chưa tìm thấy nguồn phát, chọn **Mở trang để tìm video**, phát video trên trang rồi chọn **Kiểm tra nguồn**.
- Video tải thành công xuất hiện trong **Video đã lưu**. Với luồng HLS hoặc DASH được hỗ trợ, chọn phát trong **Video trực tuyến**. Luồng dò, tải và phát qua URL yêu cầu máy chủ Internet công cộng. Nếu video nằm trong mạng nội bộ, lưu tệp vào thiết bị trước rồi mở bằng **Chọn tệp trên thiết bị**.
- Có thể chia sẻ tệp video từ Telegram sang AI Player bằng menu chia sẻ Android. Với liên kết bài đăng Telegram, ứng dụng có thể thử tải từ bài đăng công khai hoặc dùng tài khoản Telegram qua TDLib. Khả năng tải phụ thuộc vào quyền truy cập và quyền lưu của bài đăng. Xem [luồng nhập Telegram](docs/telegram-import.md) và [tích hợp TDLib](docs/telegram-tdlib-integration.md).
- Có thể mở liên kết `t.me`, `www.t.me` và `telegram.me` qua AI Player khi Android chuyển liên kết cho ứng dụng. Bạn cũng có thể dùng **Chia sẻ → AI Player** hoặc chọn **Mở video → Mở liên kết Telegram** rồi dán liên kết bài đăng hoặc kênh. Quản lý đăng nhập tại **Cài đặt → Tài khoản Telegram**.
- Trong **Mở liên kết Telegram**, nhập `@username` để mở trực tiếp hoặc chọn **Tìm trên Telegram** để tìm theo từ khóa và lọc **Kênh** hoặc **Nhóm** công khai. Tìm kiếm cần kết nối tài khoản Telegram. Nếu yêu cầu hết thời gian chờ, chọn **Thử lại**.

- Với nguồn trực tuyến tương thích có thời lượng cố định, dùng **Xuất video** để lưu cả video hoặc một đoạn dưới dạng MP4. Có thể xuất kèm tệp SRT từ các câu đã có. Khả năng cắt đoạn tùy thuộc nguồn và các mốc khung hình khóa.
- Với tệp cục bộ, chạm tiêu đề video để mở **Thông tin tệp**. Chọn **Mở thư mục chứa tệp** nếu Android hỗ trợ hoặc sao chép đường dẫn thư mục khi có.
- Menu **⋯** cạnh video gần đây cho phép **Xóa bản dịch** hoặc **Xóa transcript và bản dịch**. Để xóa lịch sử video và vị trí phát, lịch sử Telegram hoặc cả hai, mở **Cài đặt → Dữ liệu và bộ nhớ → Xóa lịch sử hoạt động**.

## Transcript, bản dịch và phụ đề

Mở video từ thiết bị, URL hoặc Telegram. Nếu đã có tệp phụ đề, chọn **⋮ → Nhập phụ đề (SRT/VTT)** rồi chuyển đến bước 3.

Vào **Cài đặt → Model và giọng đọc → Nhận dạng → Whisper → +** để tải hoặc nhập **Whisper Base** (`ggml-base.bin`, 148 MB) hoặc **Whisper Tiny** (`ggml-tiny.bin`, 77,7 MB). Chọn bản đa ngôn ngữ. Dùng menu **⋮** của gói đã cài để đặt mặc định, xuất tệp hoặc xóa gói.

Chọn **Tự động phát hiện** trong **Ngôn ngữ lời thoại**. Trong tab **Mặc định → Phát hiện ngôn ngữ**, chế độ **Tự động** ưu tiên Base đã cài, sau đó đến Tiny. Nếu chọn Tiny và kết quả chưa đủ tin cậy, ứng dụng kiểm tra lại bằng Base nếu có. Cả hai chạy trên thiết bị. Whisper chỉ phát hiện ngôn ngữ. Vosk tạo transcript.

Với video trên thiết bị, video URL và video phát trực tiếp trong Telegram, nếu bạn đã chọn ngôn ngữ lời thoại, ứng dụng bỏ qua Whisper. Khi thiếu gói Vosk phù hợp, ứng dụng đề xuất bản Large nếu có và hỏi trước khi tải. Giữ video và rãnh âm thanh hiện tại để ứng dụng tiếp tục tạo transcript sau khi cài xong. Nếu ngôn ngữ chưa có trong danh mục, hãy nhập gói Vosk tương thích trong phần **Nhận dạng**.

Với video trên thiết bị, kết quả được lưu riêng theo video, luồng âm thanh và model đã chọn. Dùng **⋮ → Phát hiện lại ngôn ngữ** để kiểm tra lại hoặc **⋮ → Ngôn ngữ lời thoại** để chọn thủ công.

1. Vào **Cài đặt → Ngôn ngữ và phụ đề**, chọn ngôn ngữ lời thoại và ngôn ngữ đích. Ví dụ, để xem video tiếng Nhật với phụ đề tiếng Việt, chọn **Tiếng Nhật → Tiếng Việt**.
2. Chọn **Tạo transcript**, kiểm tra ngôn ngữ lời thoại và chọn luồng âm thanh nếu có nhiều luồng. Chọn gói **Vosk** đúng với ngôn ngữ lời thoại. Nếu chưa có gói phù hợp, chọn **Tải gói nhận dạng**. Để tạo lại transcript bằng model khác, chọn **Nhận dạng lại**.
3. Chọn **Dịch** để dịch theo câu hoặc **Dịch thủ công** để nhập bản dịch có sẵn. Chạm vào một câu trong **Transcript** để tua đến câu đó.
4. Chạm biểu tượng CC hoặc loa để chuyển qua **Tắt → Gốc → Dịch** cho phụ đề hoặc phát âm. Trong **Cài đặt → Model và giọng đọc → Giọng đọc**, chọn **Ưu tiên giọng đọc** là **Tự động**, **Nam** hoặc **Nữ**. Chọn **Tự chọn theo ưu tiên** trong danh sách giọng của ngôn ngữ cần áp dụng, hoặc chọn một giọng cụ thể. Danh sách phụ thuộc bộ máy đọc văn bản của thiết bị.

### Tự tạo phụ đề và dịch khi phát

Trong **Cài đặt → Ngôn ngữ và phụ đề**, bật **Tự tạo phụ đề và dịch khi phát**. Tùy theo chế độ phụ đề và phát âm, AI Player chuẩn bị lời gốc, bản dịch hoặc giọng đọc ở vị trí đang phát. Với nguồn trực tuyến, tính năng cần đọc được âm thanh và có model phù hợp.

Trong **Đệm trước khi phát**, chọn **0**, **5**, **10**, **20**, **30**, **60 giây** hoặc **Toàn bộ video**. Với mức đệm khác 0, ứng dụng có thể chuẩn bị nội dung cả khi tạm dừng. Nếu chưa biết thời lượng video, chế độ **Toàn bộ video** đệm tối đa 60 giây. Trong lúc chờ, chạm **▶** để phát ngay hoặc **×** để hủy chờ phát và tiếp tục tạm dừng.

### Dịch thủ công

Trong thanh công cụ **Transcript**, mở **Dịch thủ công**.

1. Chọn **Sao chép bản gốc** hoặc **Xuất bản gốc (.txt)** để lấy toàn bộ transcript.
2. Chỉ thay lời thoại bằng bản dịch. Giữ dòng mã `AI-PLAYER`, mã từng câu và mốc thời gian. Nếu dùng tệp, lưu dưới dạng TXT UTF-8.
3. Chọn **Dán bản dịch** hoặc **Nhập bản dịch (.txt)**. Chọn ngôn ngữ bản dịch, bấm **Kiểm tra**, rồi xem trước và áp dụng.

### Dịch và cải thiện transcript ngoại tuyến

Chọn **Dịch**, rồi chọn **Model dịch** và **Ngôn ngữ đích** trong hộp thoại. **M2M100 418M INT8** là model mặc định và dịch trực tiếp trên Android ARM64 và cần khoảng 1,15 GB. Có thể chọn **M2M100 1.2B INT8** (khoảng 1,53 GB) cho từng lượt dịch khi cả nguồn và đích được M2M100 hỗ trợ. Bản 1.2B tải, nhập và xuất riêng. Model 1.2B của Meta dùng giấy phép MIT, với bản ONNX INT8 từ [gói NoBuds tại commit 3efcf0e](https://huggingface.co/burakaydinofficial/AudioProcessing/commit/3efcf0e77392fc4e8c44af0add8f5b6762c96607).

Trong thanh công cụ **Transcript**, chọn **Cải thiện bản gốc** hoặc **Cải thiện bản dịch**. Cả hai tác vụ cần một gói Qwen3 đã cài. Ứng dụng kết hợp quy tắc với Qwen3 để rà soát từng câu hợp lệ, kể cả câu chưa có cảnh báo. Model nhận thêm ngữ cảnh từ tối đa 5 câu trước và 3 câu sau. Có thể lưu quy ước cho từng video và ngôn ngữ theo mẫu `cách viết cũ = cách viết chuẩn`.

Khi Qwen3 đang chạy, chọn **Tạm dừng** để lưu tiến độ. Mở lại tác vụ trên cùng video và chọn **Tiếp tục**. Nếu thiết bị quá nóng, đợi máy nguội trước khi tiếp tục. Nếu đã chỉnh sửa nội dung, hãy bắt đầu lượt rà soát mới. Với các câu còn lỗi sau lần thử lại tự động, chọn **Thử lại câu lỗi**.

Mở **Xem kết quả**, xem trước và chọn các câu cần áp dụng. Ứng dụng giữ mốc tua của từng câu và bỏ qua câu đã sửa tay. Chọn **Hoàn tác** trong màn rà soát ngay sau khi áp dụng nếu cần khôi phục.

Trong màn hình sửa lời gốc, chọn **Tách câu**, chạm vào điểm tách trên lời gốc rồi chọn **Tiếp tục** để chỉnh và nghe thử mốc tách trước khi lưu. Khi sửa văn bản, dùng **Ẩn bàn phím** để thu bàn phím mà vẫn giữ nội dung đang nhập.

Nếu còn câu chưa dịch, dùng **Dịch tiếp** để xem các lựa chọn xử lý.

Vào **Cài đặt → Dữ liệu và bộ nhớ → Transcript và bản dịch**, rồi mở menu **⋯** cạnh video. Dùng **Xuất tệp** hoặc **Chia sẻ** để lưu hay gửi transcript gốc, bản dịch hoặc nội dung song ngữ dưới dạng TXT hoặc SRT.

Có thể đóng gói model nhận dạng Vosk vào APK theo [hướng dẫn model Vosk](app/src/main/assets/README-vosk-models.txt).

## Ngôn ngữ giao diện

Mở **Cài đặt → Ngôn ngữ giao diện** (**Settings → Interface language**). Giao diện mặc định là tiếng Việt. Có thể chuyển sang tiếng Anh, tiếng Nhật, tiếng Hàn, tiếng Trung giản thể hoặc ngôn ngữ đã thêm. AI Player lưu lựa chọn cho lần mở sau. Ngôn ngữ nhận dạng lời thoại, ngôn ngữ dịch và giọng đọc được thiết lập riêng.

| Thao tác | Cách thực hiện                                                                                                                                                                                                      |
| -------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **Thêm** | Chọn **Thêm ngôn ngữ**, nhập mã và tên hiển thị, rồi dịch nhãn từ bộ gốc Tiếng Anh. Có thể tìm nhãn hoặc lọc **Chỉ hiện nhãn chưa dịch**.                                                                           |
| **Nhập** | Chọn **Nhập tệp ngôn ngữ** và mở tệp JSON. Xem trước số nhãn đã dịch. Nếu trùng mã với ngôn ngữ tự thêm, chọn **Thay thế** hoặc **Lưu thành bản sao**. Nếu tệp dùng mã của bộ có sẵn, lưu thành bản sao với mã mới. |
| **Xuất** | Chọn **⋮ → Xuất ngôn ngữ** bên phải ngôn ngữ cần lưu. Có thể nhập lại tệp trên thiết bị khác.                                                                                                                       |
| **Sửa**  | Chọn **⋮ → Sửa** với ngôn ngữ tự thêm. Với **English** hoặc **Tiếng Việt** có sẵn, chọn **Lưu thành bản sao** trước khi chỉnh sửa.                                                                                  |
| **Xóa**  | Chọn **⋮ → Xóa** ở ngôn ngữ tự thêm và xác nhận. Nếu đang dùng ngôn ngữ đó, giao diện chuyển sang **English**.                                                                                                      |

Mỗi ngôn ngữ dùng một tệp JSON UTF-8. Khi chỉnh tệp bên ngoài AI Player, giữ nguyên các khóa trong `labels` và biến chèn như `{count}`. Nhãn chưa dịch trong bộ tùy chỉnh dùng nội dung tiếng Anh. Màn **Hướng dẫn** có nội dung ở cả năm ngôn ngữ có sẵn.

## Dữ liệu và bộ nhớ

Trong **Cài đặt → Dữ liệu và bộ nhớ**, xem dung lượng còn trống, RAM khả dụng và thông tin lượt chạy Qwen gần nhất trong phiên nếu có.

**Cài đặt → Khôi phục cài đặt gốc** đặt lại tùy chọn. Giao diện và ngôn ngữ đích về tiếng Việt, ngôn ngữ lời thoại về tiếng Trung. Ứng dụng dùng chủ đề hệ thống, giao diện nhỏ và phụ đề vàng nhạt 12 sp. Khi phát, ứng dụng tự tạo và dịch phụ đề, đệm trước 20 giây và ưu tiên chất lượng khi phát trực tuyến. Video, lịch sử, phụ đề đã lưu, model đã cài và phiên Telegram được giữ lại.

## Tải, cài lại và xuất model

Mở **Cài đặt → Model và giọng đọc**. Nếu chưa thấy model cần dùng, chạm **+** bên phải tên nhóm để xem các gói có thể thêm.

| Tab | Nhóm model | Cách chọn gói |
| --- | --- | --- |
| **Nhận dạng** | Vosk | Chọn gói đúng với ngôn ngữ lời thoại. |
| **Dịch** | M2M100 | Kiểm tra cặp ngôn ngữ ở đầu tab. Nhấn **+** cạnh M2M100 để tải hoặc nhập model. |
| **Cải thiện** | Qwen3 | Chọn model để rà soát lời gốc hoặc bản dịch. |

Trong tab **Mặc định**, chọn model riêng cho từng tác vụ video, nhận dạng và dịch khi phát, hoặc dịch bài viết Telegram. Nếu chưa có model, chọn **Tải gói dịch offline** và xác nhận tải hoặc nhập tệp model. Sau khi cài, có thể dịch transcript, phụ đề khi phát và bài Telegram đã tải khi tắt mạng. Chọn **Tự động** để ứng dụng tự chọn. Đổi mặc định không làm thay đổi transcript đã lưu.

Trong danh mục, mở **⋮** bên phải model để tải hoặc nhập tệp. Với model đã cài, mở cùng menu để xem các thao tác có sẵn.

| Model      | Cài lần đầu từ tệp                                                                            | Menu **⋮** sau khi đã cài                     |
| ---------- | --------------------------------------------------------------------------------------------- | --------------------------------------------- |
| **Vosk**   | Trong **Nhận dạng**, chọn **⋮ → Nhập tệp model** tại dòng ngôn ngữ tương ứng và chọn gói ZIP. | **Cài lại từ tệp** hoặc **Xuất model** (ZIP). |
| **M2M100** | Trong **Dịch**, chọn **⋮ → Nhập tệp model** và chọn ZIP đã xuất hoặc các tệp rời.     | **Cài lại từ tệp** hoặc **Xuất model** (ZIP). |

Để cài model Vosk ngoài danh sách ban đầu, chọn **Nhận dạng → Vosk → +**. Có thể chọn từ danh mục, nhập URL HTTPS trực tiếp đến gói ZIP hoặc nhập tệp ZIP. Model bổ sung đã cài xuất hiện trong **Model đã thêm**.

Sau khi chọn **Xuất model**, chọn nơi lưu tệp. Dùng tệp đã xuất để cài trên thiết bị khác hoặc cài lại trên thiết bị hiện tại.

Với Vosk, chọn đúng gói ZIP cho ngôn ngữ và dòng **Small** hoặc **Large**. Cần đủ dung lượng cho các tệp sau giải nén. Khi tải hoặc nhập, ứng dụng giới hạn kích thước ZIP, dung lượng giải nén và số mục trong gói. Nếu cài lại thất bại, AI Player giữ model cũ. Nếu gặp lỗi, kiểm tra dung lượng trống và thử tải lại gói tương ứng trong ứng dụng.

Nếu tải năm tệp M2M100 bên dưới trên máy tính rồi chuyển sang điện thoại, có thể nhập các tệp rời qua nhiều lượt khi cài lần đầu. Khi cài lại, chọn đủ năm tệp rời trong một lượt.

- [encoder_model_int8.onnx](https://huggingface.co/Xenova/m2m100_418M/resolve/9c374f0/onnx/encoder_model_int8.onnx)
- [decoder_model_int8.onnx](https://huggingface.co/Xenova/m2m100_418M/resolve/9c374f0/onnx/decoder_model_int8.onnx)
- [sentencepiece.bpe.model](https://huggingface.co/Xenova/m2m100_418M/resolve/9c374f0/sentencepiece.bpe.model)
- [vocab.json](https://huggingface.co/Xenova/m2m100_418M/resolve/9c374f0/vocab.json)
- [tokenizer_config.json](https://huggingface.co/Xenova/m2m100_418M/resolve/9c374f0/tokenizer_config.json)


## Build và kiểm thử

Bản build chuẩn đóng gói bộ tách token M2M100, TDLib và bộ chạy Qwen CPU (`libaiplayer_context.so`). Vulkan là backend tùy chọn, không phải điều kiện để đóng gói Qwen. Cấu hình mặc định hiện là `OFF`; dùng `-PaiplayerVulkan=true` khi đã cài đủ công cụ Vulkan. Workflow Android build kiểm tra sự hiện diện của cả ba thư viện trong APK. Việc có thư viện trong APK không thay thế kiểm thử nạp model và chạy suy luận trên thiết bị.

Kịch bản kiểm tra trên Redmi nằm trong [tài liệu nghiệm thu model và hiệu đính](docs/model-acceptance-ja-vi.md).

Để tự build từ GitHub, tải mã nguồn bằng Git.

```powershell
git clone https://github.com/khoalpa/ai.player.android.git
cd ai.player.android
```

Cần JDK 21, Android SDK Platform 36, Build Tools 36.0.0, NDK 28.2.13676358 và CMake 3.22.1. Lần build native đầu tiên cần kết nối mạng để tải mã nguồn SentencePiece. Workflow Qwen Vulkan tải thêm llama.cpp. Để chạy APK, dùng thiết bị hoặc máy ảo ARM64 chạy Android 8.0 (API 26) trở lên. Trong Android Studio, chọn JDK 21 cho Gradle, mở thư mục gốc dự án, chọn `debug` trong **Build Variants**, rồi chọn thiết bị và bấm **Run**.

Để kiểm tra đăng nhập Telegram qua TDLib trên thiết bị `arm64-v8a`, cần đóng gói thư viện native tương ứng. Trên Linux hoặc WSL2 có Docker, chạy `bash scripts/build-tdlib-jsonjava.sh` trước khi build. Xem [hướng dẫn TDLib](docs/telegram-tdlib-integration.md).

### Kiểm tra Telegram trên thiết bị ARM64

1. Mở liên kết bài công khai từ bên ngoài khi AI Player đang đóng và khi đang chạy. Kiểm tra màn **Nội dung Telegram**, rồi mở ảnh toàn màn hình và thử chuyển sang ảnh trước hoặc sau.
2. Đăng nhập Telegram, mở bài riêng tư có quyền truy cập và thử chuyển video của bài sang trình phát chính. Kiểm tra cả trường hợp thiếu quyền truy cập.
3. Mở bài dài, mở rộng nội dung, bật bản dịch, cuộn xuống rồi cho Android tạo lại Activity. Kiểm tra ứng dụng mở lại bài, hiển thị bản dịch đã lưu và cuộn về vị trí cũ sau khi tải nội dung.

Chạy từ thư mục gốc trên Windows. Trên Linux hoặc macOS, thay `.\gradlew.bat` bằng `./gradlew`.

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

Để nghiệm thu hai tác vụ cải thiện, mở video đã có bản dịch và tắt mạng. Kiểm tra bản xem trước, hủy khi đang rà soát, áp dụng một số câu và hoàn tác. Đối chiếu mốc tua, câu đã sửa tay và bản dịch được đánh dấu cần xem lại sau khi sửa nội dung câu gốc.

APK debug nằm trong `app/build/outputs/apk/debug/`. Trên thiết bị, kiểm tra video có một, nhiều hoặc không có track âm thanh, nhập SRT/VTT, tải model lần đầu, dịch offline sau khi tải model, đổi video khi tác vụ đang chạy và tua/tạm dừng khi giọng đọc đang phát.

### Chuẩn bị bản phát hành

AI Player dùng cấu hình release chung với package `com.aiplayer.android`. AAB và APK được build từ cùng commit. Kiểm tra `versionName` và `versionCode` trong [app/build.gradle](app/build.gradle) để biết phiên bản của checkout đang build. Chạy workflow **Android build** thủ công từ commit đã chốt để tạo cặp AAB và APK chưa ký, hoặc chạy lệnh sau trên cùng checkout:

```powershell
.\gradlew.bat :app:bundleRelease :app:assembleRelease
```

| Kênh            | Gói phát hành                                                                  | Khóa ký                                                                                   |
| ------------------- | ------------------------------------------------------------------------------ | ----------------------------------------------------------------------------------------- |
| Google Play       | `app/build/outputs/bundle/release/app-release.aab`                    | Upload key đăng ký trong Play Console. Google Play ký APK phân phối bằng app signing key. |
| GitHub Releases | `app/build/outputs/apk/release/app-release-unsigned.apk` | Khóa phát hành APK cài trực tiếp. Giữ khóa tương thích với APK đã phân phối.              |

Dùng **Build → Generate Signed Bundle / APK** trong Android Studio để tạo bản đã ký từ cùng commit. Kiểm tra `versionCode` với lịch sử phát hành trước khi tải lên. Chuyển kênh tại chỗ cần chữ ký tương thích và `versionCode` phù hợp. So sánh chứng thư của APK phân phối qua Play với APK cài trực tiếp và thử cập nhật trên thiết bị có dữ liệu trước khi công bố khả năng chuyển kênh.

Workflow **Android build** khi chạy thủ công cũng xuất APK riêng cho thiết bị ARM64. Để tạo gói này cục bộ, lưu bản APK đa kiến trúc sang vị trí khác trước khi chạy lệnh dưới đây vì hai lần build ghi cùng tên tệp. Ký APK ARM64 bằng khóa phát hành Standalone hiện tại. Kiểm tra cập nhật trên thiết bị đang dùng bản trước với `versionCode` thấp hơn, rồi đối chiếu video đã lưu, transcript và model.

```powershell
.\gradlew.bat -PaiplayerArm64Only=true :app:assembleRelease
```

## Mã nguồn

Để báo cáo lỗ hổng qua kênh riêng tư, xem [chính sách bảo mật](SECURITY.md).

| Thành phần                                                           | Trách nhiệm                                                               |
| -------------------------------------------------------------------- | ------------------------------------------------------------------------- |
| `MainActivity`, Media3                                               | Giao diện, điều khiển video và cung cấp vị trí phát                       |
| `VideoSession`                                                       | Track âm thanh, transcript, tác vụ dịch và hủy kết quả cũ                 |
| `OriginalAudioCaptionGenerator`, `VoskModelStore`, `SpokenSentences` | Giải mã âm thanh, nhận dạng lời nói và ghép từ thành câu có mốc thời gian |
| `TranscriptParser`, `TranslationClient`                              | Nhập phụ đề và dịch từng câu                                              |
| `CueTimeline`, `CueSpeech`                                           | Chọn đoạn theo vị trí phát và điều khiển giọng đọc                        |
| `VideoWork`, `VideoWorkService`                                      | Giữ tác vụ ngoài Activity, thông báo nền, hủy và checkpoint bản dịch      |

## Tác vụ nền và khôi phục phiên

Tải video, tải model, tạo transcript và dịch có thể tiếp tục khi chuyển ứng dụng. Theo dõi tiến độ hoặc hủy qua thông báo khi có.

Trên màn hình chính, theo dõi tiến độ tạo transcript, dịch và cải thiện trong **Tác vụ gần đây**. Chạm biểu tượng **Xem trạng thái** để mở chi tiết hoặc biểu tượng **Hủy** để dừng khi có. Khi tác vụ hoàn tất, chạm biểu tượng **Xem kết quả** để mở lại video hoặc xem đề xuất cải thiện.

- Định danh video được tính một lần khi mở rồi dùng lại cho cache trong phiên. Khi chọn/mở lại video, ứng dụng xác minh lại định danh để phát hiện thay đổi nội dung; không hỗ trợ thay nội dung tệp trong lúc tác vụ đang đọc chính tệp đó.
- Truy vấn tên, metadata và hash chạy ở luồng nền. Đổi lựa chọn video hủy yêu cầu trước, gửi tín hiệu hủy tới provider và đóng luồng đọc đang mở. Provider cần hỗ trợ hủy/đóng luồng để ngắt được thao tác I/O đang bị chặn.
- Nhận dạng/dịch tiếp tục khi rời màn hình hoặc Activity bị tạo lại trong cùng tiến trình. Thông báo xử lý có nút **Hủy** và mở lại ứng dụng; Android 13+ hỏi quyền thông báo ở tác vụ đầu tiên. Từ chối quyền không chặn xử lý nhưng thông báo có thể chỉ xuất hiện trong trình quản lý tác vụ hệ thống.
- Dịch theo câu ghi nhận kết quả theo từng câu, checkpoint tối đa khoảng mỗi 2 giây khi có tiến độ, và lưu ngay khi hoàn tất/hủy/rời Activity. Sau khi tiến trình bị đóng, mở lại video rồi dùng tùy chọn dịch các câu thiếu để tiếp tục. Một lần đổi ngôn ngữ chỉ xóa bản dịch cũ khi có kết quả mới đầu tiên, tránh trộn hai ngôn ngữ.
- Transcript/bản dịch được lưu trong tệp JSON riêng bằng `AtomicFile`; preferences chỉ giữ metadata/vị trí. Dữ liệu phiên cũ trong preferences vẫn đọc được và được chuyển sang tệp ở lần lưu tiếp theo.
- Chưa lưu trạng thái nội bộ recognizer Vosk: nếu tiến trình bị đóng/force-stop trong lúc nhận dạng, cần tạo lại transcript từ đầu; transcript hoàn chỉnh trước đó vẫn được giữ. Foreground service giảm nguy cơ gián đoạn nhưng không bảo đảm sống qua force-stop hoặc khởi động lại thiết bị.
- Android 15+ dùng foreground service loại `mediaProcessing`, các phiên bản trước dùng `dataSync`. Có xử lý timeout hệ thống và giới hạn mỗi phiên dịch vụ tối đa 6 giờ; khi hết hạn, ứng dụng dừng tác vụ và giữ bản dịch đã ghi nhận. Khóa CPU được giải phóng khi dịch vụ dừng.

### Kiểm tra trên thiết bị sau thay đổi

1. Mở video lớn từ provider thiếu metadata; bắt đầu tạo transcript và kiểm tra không đọc/hash lại toàn bộ video. Mở lại sau khi thay nội dung cùng URI phải bỏ phiên cũ.
2. Đang hash hoặc nhập phụ đề từ provider chậm: chọn video khác/hủy, xác nhận kết quả cũ không cập nhật phiên mới và yêu cầu mới không phải đợi đọc hết tệp cũ.
3. Đang nhận dạng/dịch: bấm Home, tắt màn hình, quay lại hoặc tạo lại Activity. Tiến độ tiếp tục, video giữ trạng thái tạm dừng; nút Hủy trên giao diện và thông báo đều kết thúc dịch vụ.
4. Dịch một phần, hủy hoặc đóng tiến trình sau khi checkpoint được ghi. Mở lại và dịch tiếp: các đoạn đã dịch còn nguyên; đổi ngôn ngữ rồi hủy giữa chừng không để lẫn bản dịch ngôn ngữ cũ.
5. Nâng cấp từ dữ liệu phiên cũ: kiểm tra vị trí, transcript, ngôn ngữ và bản dịch sau lần lưu/mở lại. Với tệp phiên ghi lỗi, kiểm tra bản ghi nguyên tử trước còn đọc được.
6. Android 13+: thử chấp nhận/từ chối thông báo. Android 15+: kiểm tra timeout dịch vụ, thông báo biến mất và không giữ khóa CPU sau hủy/hoàn tất.

## Kiểm thử hồi quy tải model và PCM

- Video từ provider không cung cấp kích thước/ngày sửa: mở lại phải giữ vị trí, transcript và bản dịch. Trường hợp này ứng dụng đọc toàn bộ tệp ở luồng nền để tính SHA-256; video lớn hoặc trên cloud có thể mất thêm thời gian. Thay nội dung ở cùng URI phải vô hiệu hóa phiên cũ.
- Model có `conf/model.conf` nhưng hỏng dữ liệu: tạo transcript phải thử tải lại một lần. Nếu model mới vẫn không nạp được, báo lỗi và cho phép thử lại; không lặp tải vô hạn. Kiểm tra hủy trong lúc phục hồi.
- Video có track bắt đầu trễ hoặc timestamp gián đoạn: kiểm tra cả phụ đề xem trước và kết quả cuối sau khoảng gián đoạn. Thời gian từ Vosk được ánh xạ theo timestamp PCM decoder.
- Khi một số câu dịch thất bại, kiểm tra danh sách vẫn hiển thị lời gốc của các câu đó và cho phép dịch lại hoặc xử lý từng câu thiếu.
- `AudioTimestampMapTest` kiểm tra offset, khoảng trống, timestamp lùi và sai số tích lũy; `ContentFingerprintTest` kiểm tra thay đổi cuối tệp và ngắt tính hash; `CueTimelineTest` kiểm tra đoạn thiếu bản dịch.

- Khi chưa có model: bắt đầu tạo transcript, hủy trong lúc tải, rồi tạo lại hoặc mở video khác. Kết quả tác vụ cũ không được cập nhật vào phiên mới; tệp giải nén tạm được dọn dẹp.
- Kiểm tra tải model khi mất mạng, tải lại sau khi hủy, và khi máy chủ không cung cấp Content-Length. Phần trăm dựa trên byte ZIP tải về; sau tải chuyển sang trạng thái nạp model.
- Thử video AAC/HE-AAC có sample rate đầu ra decoder khác metadata đầu vào, cùng video mono/stereo. Nhận dạng phải dùng sample rate PCM thực tế. Nếu sample rate thay đổi giữa luồng, tác vụ báo lỗi thay vì trả transcript sai thời gian.
- Kiểm tra tạo transcript không có lời nói và hủy trong lúc nhận dạng; transcript hoàn chỉnh trước đó phải được giữ lại.
- Unit test `ModelArchiveTest` kiểm tra đường dẫn ZIP thoát thư mục và thư mục cùng tiền tố. `ModelDownloadStreamTest` kiểm tra hủy đọc, Content-Length không xác định và đếm byte nén.


### TranslateGemma và HY-MT trong Translation

Tab Translation và các bộ chọn model dùng thứ tự **TranslateGemma → HY-MT → M2M100 → ML Kit**.
Hai gói mới tải riêng ngoài APK: TranslateGemma 4B Q4_K_M (~2,49 GB) và HY-MT1.5-1.8B Q4_K_M (~1,13 GB).
Nhấn **+** trong từng nhóm để tải hoặc nhập GGUF; menu **⋯** cho phép đặt mặc định riêng cho
Dịch transcript, Dịch khi phát và Dịch bài Telegram. Lựa chọn mặc định cũ được giữ nguyên.
Các bộ chọn tác vụ video chỉ liệt kê gói đã cài, ML Kit dùng các gói ngôn ngữ do ML Kit quản lý.

Các gói GGUF chạy CPU ARM64 qua llama.cpp, dùng đúng prompt riêng của từng họ model;
chỉ một gói GGUF dịch được giữ trong bộ nhớ giữa video và Telegram. Dừng tác vụ sẽ hủy suy luận
trước khi giải phóng bộ nhớ. Gói tải/nhập được xác minh SHA-256; nhập lại dùng thư mục tạm để
bảo toàn bản đang cài. Dịch dự phòng ML Kit tiếp tục tuân theo cài đặt hiện có.

Nguồn model và điều khoản:
- TranslateGemma: [Google model card](https://huggingface.co/google/translategemma-4b-it),
  [GGUF cộng đồng](https://huggingface.co/mradermacher/translategemma-4b-it-GGUF),
  [Gemma Terms](https://ai.google.dev/gemma/terms).
- HY-MT: [Tencent model card](https://huggingface.co/tencent/HY-MT1.5-1.8B),
  [GGUF chính thức](https://huggingface.co/tencent/HY-MT1.5-1.8B-GGUF).

Chưa có số đo chất lượng/độ trễ trên điện thoại cho hai gói mới; cần nghiệm thu Trung/Nhật/Anh → Việt
trên thiết bị trước khi thay đổi mặc định phát hành.
