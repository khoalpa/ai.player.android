# Nghiệm thu nhận dạng, dịch theo câu và hiệu đính

Thực hiện trên Redmi Turbo 4 Pro cho cả Standalone Debug và Play Debug. Ghi mã build trong **Cài đặt → Thông tin ứng dụng**.

## Quản lý model và dịch ngoại tuyến

1. Mở **Cài đặt → Model và giọng đọc → Dịch offline**. Trong **Dịch đa ngôn ngữ**, mở **ML Kit** để kiểm tra các gói ngôn ngữ. Cài **M2M100 418M INT8** trong **Dịch trực tiếp**. Nếu thiết bị còn tệp Qwen từ bản cũ, kiểm tra mục **Model từ phiên bản trước** hiển thị tên, dung lượng và thao tác xóa. Khi kiểm thử xóa, dùng thiết bị thử nghiệm và xác nhận mục này biến mất sau khi xóa hết model cũ.
2. Sau khi cài đủ model, bật chế độ máy bay. Mở video đủ dài cho mẫu, chọn **⋮ → Nhập phụ đề (SRT/VTT)**, đặt ngôn ngữ nguồn tương ứng và đích là tiếng Việt.
3. Mở **Dịch transcript**, chọn **ML Kit** và xuất bản dịch SRT. Lặp lại với **M2M100** trên một bản sao video thử có cùng SRT nguồn và chưa có bản dịch. So sánh số mục, thời điểm bắt đầu và kết thúc của từng mục với SRT nguồn.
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

Dùng cùng đoạn video tiếng Việt khoảng 30 giây cho cả hai model. Lặp lại trên Play Debug và Standalone Debug.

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

## Cải thiện bản gốc và bản dịch

1. Trong thanh công cụ transcript, mở **⋮ → Cải thiện bản gốc**. Dùng video thử có từ nhận dạng sai hoặc từ lặp. Thêm quy ước cho video nếu cần, chạy rà soát và áp dụng một đề xuất. Kiểm tra các câu khác, câu đã sửa tay và mốc tua vẫn giữ đúng. Dùng **Hoàn tác cải thiện** rồi kiểm tra văn bản đã trở về trạng thái trước khi áp dụng.
2. Sau khi dịch, mở **⋮ → Cải thiện bản dịch**. Dùng mẫu có tên riêng, số liệu và đơn vị. Kiểm tra các mục được gắn cờ. Với M2M100 đã cài, chọn câu cần xử lý, bấm **Tạo đề xuất**, xác nhận ngôn ngữ nguồn và kiểm tra tiến độ. Chọn một đề xuất để áp dụng và kiểm tra câu đó trong danh sách song ngữ.
3. Hủy một lượt tạo đề xuất đang chạy rồi mở lại màn hình rà soát. Kiểm tra các đề xuất đã hoàn tất và khả năng tiếp tục các câu đang chờ. Xuất lại SRT và đối chiếu mốc thời gian với bản trước khi hiệu đính.
