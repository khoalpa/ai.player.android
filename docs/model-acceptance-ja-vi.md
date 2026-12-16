# Nghiệm thu nhận dạng và dịch theo câu

Thực hiện trên Redmi Turbo 4 Pro với APK debug. Ghi mã build trong **Cài đặt → Thông tin ứng dụng**.

## Quản lý model và dịch ngoại tuyến

1. Mở **Cài đặt → Model và giọng đọc → Dịch offline**, nhấn **+** cạnh M2M100 và cài **M2M100 418M INT8**.
2. Sau khi cài đủ model, bật chế độ máy bay. Mở video đủ dài cho mẫu, chọn **⋮ → Nhập phụ đề (SRT/VTT)**, đặt ngôn ngữ nguồn tương ứng và đích là tiếng Việt.
3. Dùng M2M100 để dịch transcript từ Nhật, Hàn, Trung và Anh sang Việt. Xuất SRT và đối chiếu số mục cùng mốc thời gian với SRT nguồn. Với cùng các cặp, thử tạo phụ đề khi phát và dịch bài Telegram đã mở trước khi tắt mạng.
4. Ghi thời gian từ lúc bấm **Dịch** đến khi có kết quả. Đo **TOTAL PSS** trước và trong lúc dịch bằng `adb shell dumpsys meminfo com.aiplayer.android`. Ghi giá trị cao nhất quan sát được và thử lại trên video dài hơn để đánh giá khả năng sử dụng trình phát khi tác vụ đang chạy.
| Nguồn | SRT | Chi tiết cần đối chiếu |
| --- | --- | --- |
| Nhật | [ja-vi-review.srt](../samples/translation/ja-vi-review.srt) | Tên Sato, Tanaka, giá và phí vận chuyển, đổi giờ họp, điều kiện nếu trời mưa |
| Hàn | [ko-vi-context-review.srt](../samples/translation/ko-vi-context-review.srt) | Xưng hô giữa trưởng nhóm và nhân viên, tên Jimin, cụm `발이 넓다`, hai đại lý |
| Anh | [en-vi-context-review.srt](../samples/translation/en-vi-context-review.srt) | Xưng hô giữa giáo viên và học sinh, tên Maya, thành ngữ “break the ice”, thứ Sáu và hai bản in |

Chấm mỗi bản dịch theo ba tiêu chí, mỗi tiêu chí từ 0 đến 2 điểm. Điểm 0 là sai hoặc mất ý, 1 là đúng một phần, 2 là đúng và tự nhiên. Lưu hai SRT để đối chiếu từng đoạn.

| Biến thể | Nguồn | Model | Đúng nghĩa /2 | Xưng hô /2 | Tên và thuật ngữ /2 | Thời gian | PSS trước / cao nhất quan sát được |
| --- | --- | --- | --- | --- | --- | --- | --- |
| | | | | | | | |

## Đối chứng M2M100 Trung → Việt

1. Cài hai gói **418M INT8** và **1.2B INT8** trong **Dịch trực tiếp**. Xác nhận cả hai gói có trong hộp thoại Dịch cho Trung → Việt và Trung → Nhật. Kiểm tra xuất, nhập lại và xóa riêng từng gói trên thiết bị thử nghiệm.
2. Bật chế độ máy bay. Dùng [mẫu Trung → Việt](../samples/translation/zh-vi-review.srt) trên hai bản sao video, mỗi bản dịch bằng một model. Ghi model trong trạng thái tác vụ, xuất SRT và so sánh mốc thời gian, tên riêng, số liệu, phủ định và các câu bị thiếu. Ghi thời gian và TOTAL PSS theo quy trình trên.
3. Hủy một lượt dịch bằng 1.2B sau khi có một số kết quả. Chọn **Dịch tiếp → M2M100 418M INT8**. Xác nhận các câu còn thiếu được dịch và các câu đã dịch vẫn còn.
4. Vẫn ở chế độ máy bay, nhập lại mẫu trên một video thử, chọn Trung → Nhật và dùng 1.2B. Kiểm tra đầu ra là tiếng Nhật. Hủy một lượt đang dịch và chọn **Dịch tiếp** để kiểm tra ngôn ngữ đích và các câu đã dịch được giữ.

## Model nhận dạng trên Redmi

Dùng cùng đoạn video tiếng Việt khoảng 30 giây cho cả hai model.

| Bước | Kết quả mong đợi |
|---|---|
| Tạo transcript bằng Small | Tùy chọn xử lý hiện Vosk Small và đúng tên gói. |
| Nhận dạng lại bằng Large | Chỉ khi tác vụ thành công, transcript hiện tại được gắn tên gói Large. |
| Đóng và mở lại video | Transcript và nhãn Large được khôi phục. |
| Bắt đầu nhận dạng bằng Small rồi hủy | Transcript và nhãn Large trước đó được khôi phục. |
| Nhập SRT trên video thử riêng | Nhãn hiển thị “Phụ đề đã nhập”. |

Nếu tác vụ dừng tiến triển, ghi lại tên model, dòng trạng thái cuối và logcat trước khi dừng ứng dụng.

## Đối chứng ML Kit và M2M100

Dùng [phụ đề kiểm thử](../samples/translation/ja-vi-review.srt) và hai SRT đã xuất từ quy trình trên. Đối chiếu tám mục theo bảng dưới. Nếu nghe bản dịch bằng tính năng Phát âm, dùng cùng một giọng tiếng Việt cho cả hai lượt.

| Đoạn | Ý cần giữ trong bản dịch | ML Kit | M2M100 |
|---|---|---|---|
| 1 | Hỏi Sato đã nhận báo giá hôm qua chưa. | | |
| 2 | Đã nhận, phí vận chuyển chưa được tính. | | |
| 3 | Nhờ Tanaka kiểm tra. | | |
| 4 | Không cần gấp, hạn chót thứ Sáu. | | |
| 5 | Cuộc họp lúc 4 giờ chiều, thay vì 3 giờ. | | |
| 6 | Chỉ in hai bản tài liệu. | | |
| 7 | Nếu trời mưa, người nói sẽ chờ ở lối vào nhà ga. | | |
| 8 | Nếu lạc đường thì gọi, người nói sẽ đến đón. | | |

Ghi điểm 0–2 riêng cho độ đúng nghĩa và độ tự nhiên khi đọc. Đánh dấu lỗi tên riêng, xưng hô, số liệu, phủ định hoặc mất điều kiện. Mở rộng sang clip thực tế và các cặp Hàn → Việt, Anh → Việt nếu kết quả Nhật → Việt cho thấy cải thiện rõ.

## Đo M2M100 Trung → Việt trên thiết bị

Cài APK debug và APK androidTest cùng bản build trên máy thử. Tải cả hai gói INT8. Chạy lần lượt khi không có tác vụ khác đang xử lý.

```powershell
$runner = "com.aiplayer.android.test/com.aiplayer.android.VietnameseModelBenchmark"
adb shell am instrument -w -r -e modelDefaults true $runner
foreach ($model in "m2m100", "m2m100-1.2b") {
    adb shell am instrument -w -r -e translation zh-vi -e model $model $runner
}
```

Kiểm tra đúng mã model trong JSON. Tách thời gian nạp (`loadMs`) khỏi thời gian dịch (`elapsedMs`). So sánh cùng câu, cùng chuẩn hóa và cùng beamWidth. Ghi nhận cả lỗi, đỉnh PSS lấy mẫu và kết quả hủy. Phép đo này tắt bộ nhớ đệm câu và không bao gồm thời gian nhận dạng video.

Khi thử Telegram trong 30–60 phút, phát video có phụ đề tự động, đổi bài và chuyển ứng dụng rồi quay lại. Ghi TOTAL PSS bằng `adb shell dumpsys meminfo com.aiplayer.android` lúc mở, sau khi nhận diện ngôn ngữ, khi dịch và mỗi 5 phút. Kiểm tra độ lệch TTS sau khi tua và khả năng giải phóng RAM khi thoát trình phát.

## Nâng cấp từ 0.2.3

Thử tiếp tục tác vụ cũ của từng model đã gỡ với M2M100 1.2B, chỉ 418M và chỉ ML Kit. Khi không có M2M100, thử cả bật và tắt dự phòng, có và thiếu gói ML Kit. Nếu tắt dự phòng và chọn Tự động, ứng dụng cần hướng dẫn cài model. Nếu chọn ML Kit trực tiếp, giữ lựa chọn đó. Kiểm tra các câu đã dịch trước khi gián đoạn.

1. Mở lại video đã lưu. So sánh lời gốc, bản dịch, các chỉnh sửa đã áp dụng và mốc thời gian.
2. Kiểm tra thanh công cụ transcript, lịch sử tác vụ và danh sách model không còn tác vụ Cải thiện. Thử sửa tay, dịch tiếp và nghe từng câu.
3. Nếu còn TranslateGemma, HY-MT, Qwen3 hoặc Gemma 3 IT, mở Dữ liệu và bộ nhớ → Xóa model cũ. Hủy rồi kiểm tra dung lượng không đổi. Mở lại, xác nhận và kiểm tra dung lượng đã giảm.
4. Mở lại video và kiểm tra dữ liệu như bước 1. Kiểm tra lựa chọn TranslateGemma và HY-MT cũ chuyển về Tự động. Thử dịch bằng M2M100 và kiểm tra ML Kit dự phòng.
