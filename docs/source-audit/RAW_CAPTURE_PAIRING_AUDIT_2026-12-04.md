# LOTOSI — RAW CAPTURE PAIRING AUDIT (04/12/2026)

## Mục tiêu và phạm vi

Đây là kiểm định offline cho artifact raw HTTP của ba nguồn chính đã được phê duyệt. Công cụ chỉ đọc các response bytes trong artifact; không gọi mạng, không ghi canonical history, không ghi Feature Store và không kích hoạt AI Training.

- Workflow capture: [47258186563](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47258186563)
- Artifact ID: `15805391902`
- Artifact SHA-256: `897b573b0f5f64b371a8958b9dc61dcf49b6ec159116ccb4fe0bb6217b120a00`
- Raw bodies: 7 response, tất cả HTTP 200; SHA-256/body byte count khớp manifest.
- Phạm vi: một snapshot; không đại diện toàn bộ ngày quay hoặc tính ổn định selector.

## Kết quả audit độc lập

Parser prototype trích xuất 15 observations từ đúng 7 raw responses. Kết quả đối chiếu identity gồm Product ID + Draw ID chuẩn hóa + ngày + slot:

| Sản phẩm | Draw ID | Ngày | Slot | Nguồn khớp | Trạng thái |
|---|---:|---|---|---|---|
| Mega 6/45 | 01596 | 02/12/2026 | EVENING | XSKT + Minh Ngọc | TRUE |
| Power 6/55 | 01432 | 03/12/2026 | EVENING | Cả 3 nguồn | TRUE |
| Lotto 5/35 | 01045 | 03/12/2026 | DAY_13 | XSKT + Minh Chính | TRUE |
| Lotto 5/35 | 01046 | 03/12/2026 | NIGHT_21 | Cả 3 nguồn | TRUE |
| Max 3D | 01166 | 02/12/2026 | EVENING | XSKT + Minh Ngọc | TRUE |
| Max 3D Pro | 00813 | 03/12/2026 | EVENING | Cả 3 nguồn | TRUE |

**6/6 identity đạt TRUE trên normalized payload.** Max 3D #01166 được xác nhận TRUE sau khi mapping nhóm giải XSKT đã được đối chiếu độc lập qua ba kỳ lịch sử (27/11, 30/11 và 02/12/2026) từ cả ba nguồn.

TRUE trong bảng chỉ là source quorum 2/3 trên capture này, không phải Training Admission. Một nguồn thiếu dữ liệu không được thay thế; nguồn bất đồng (nếu có) phải được giữ lại.

## Phát hiện DOM có ý nghĩa

1. Phải gắn bảng kết quả vào container gần nhất có product/draw context. Không quét bảng trên toàn trang vì một response có nhiều sản phẩm/kỳ.
2. XSKT dùng class bảng `max3d` cho Max 3D và Max 3D Pro; phải phân loại thêm theo container, draw ID và heading.
3. Trang Max 3D có các dòng điều kiện giải Max 3D+ đặt cạnh nhóm số quay Max 3D. Những dòng này không phải nhóm kết quả quay của Max 3D và phải loại khỏi payload Max 3D.
4. XSKT Max 3D Pro có dòng giải phụ đảo thứ tự, là điều kiện giải dẫn xuất từ hai số đặc biệt; không được nhầm thành một giải quay độc lập.
5. Mã 3 chữ số như `082` được giữ nguyên dưới dạng chuỗi.
6. Draw ID từ một số trang Minh Chính không có zero-padding; audit chuẩn hóa mã kỳ về độ rộng tối thiểu 5 ký tự để đối chiếu. Quy tắc này chỉ áp dụng draw ID, không áp dụng token kết quả.

## Negative mutation tests

**7/7 PASS** trên temporary copies, không sửa artifact gốc:

- Một nguồn bất đồng nhưng hai nguồn còn lại khớp: vẫn TRUE và giữ dissenting source.
- Không có cặp khớp: CONFLICT, không TRUE.
- Đổi slot Lotto 21:00 thành 13:00: không ghép được quorum sai slot.
- Raw body bị thay đổi mà manifest không cập nhật SHA-256: reject.
- Giữ số 0 đầu trong kết quả 3D.
- Loại các dòng giải Max 3D+ dẫn xuất khỏi Max 3D.
- Baseline capture: đúng 15 observations, 6 draw identities; 6 TRUE, 0 CANDIDATE.

## Công cụ audit

- `tools/source-audit/provider_capture_reconciliation.py`
- `tools/source-audit/test_provider_capture_reconciliation.py`
- `tools/source-audit/requirements.txt`

Chạy trong môi trường Python có cài dependency:

```bash
python -m pip install -r tools/source-audit/requirements.txt
python tools/source-audit/provider_capture_reconciliation.py LOTOSI-Approved-Provider-Raw-Capture.zip
python tools/source-audit/test_provider_capture_reconciliation.py LOTOSI-Approved-Provider-Raw-Capture.zip
```

## Kết luận và cổng còn lại

- Raw HTTP capture và parser audit cho snapshot này đạt 6/6 identity TRUE.
- Max 3D prize-label mapping đã được kiểm chứng nhiều ngày qua historical product quorum audit; không còn trạng thái CANDIDATE trong snapshot.
- Capture bảy response vẫn chỉ là snapshot hẹp; độ ổn định rộng được đánh giá riêng bởi historical capture 47 response, không tự động biến parser nghiên cứu thành production adapter.
- `PrimarySourceAdapter` vẫn là interface; chưa có concrete production HTTP adapters.
- Manual Refresh coordinator mới là orchestration boundary; chưa được nối với ba production adapters trong AppContainer.
- Không bật INTERNET ingestion, không ghi canonical result từ dữ liệu mới, không kích hoạt huấn luyện AI.

Bước kế tiếp: mở rộng raw capture qua nhiều ngày quay đại diện và từng sản phẩm/slot; xác minh lại Max 3D group mapping; tạo fixture đã rà soát cùng parser contract tests. Chỉ sau cổng đó mới xem xét concrete production adapters và wiring Manual Refresh. Giữ nguyên quorum 2/3 và nguyên tắc không tự động huấn luyện từ thao tác cập nhật.


## Bằng chứng lịch sử nhiều ngày — cập nhật 04/12/2026

Historical capture run [47292014971](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47292014971), artifact ID `15820540586`, cung cấp thêm 47 raw HTTP responses cho ngày 27/11–03/12/2026. Tất cả response trả HTTP 200; byte count và SHA-256 được kiểm tra theo manifest. ZIP SHA-256: `42f38224c51e221d338ebd8bea541ad4728abd11877664496849596cbc9d381e`.

Kết quả kiểm định trên artifact này:

- Lotto 5/35: 244/244 historical slot contract checks PASS. Minh Chính + Minh Ngọc khớp 14/14 slot. XSKT khớp 12/14; hai slot ngày 29/11 giữ trạng thái thiếu evidence, không suy diễn.
- Mega/Power/Max 3D/Max 3D Pro: 12/12 product draw identities đạt exact 2/3 TRUE. Có 11 kỳ đủ cả ba nguồn; Mega #01595 ngày 29/11 khớp Minh Chính + Minh Ngọc, XSKT thiếu evidence.
- Max 3D: cả ba kỳ #01164, #01165, #01166 đều khớp payload giữa XSKT, Minh Chính và Minh Ngọc. Đây là bằng chứng nhiều kỳ để khóa mapping nhóm giải XSKT đã dùng cho trạng thái TRUE ở audit snapshot.
- Không quan sát thấy payload dissenting trong 12 identity sản phẩm này; trường hợp nguồn thiếu được ghi rõ riêng, không coi là dissenting.

Bằng chứng lịch sử này vẫn chỉ là research audit. Không có canonical history write, training receipt hoặc AI Training admission nào được thực hiện.
