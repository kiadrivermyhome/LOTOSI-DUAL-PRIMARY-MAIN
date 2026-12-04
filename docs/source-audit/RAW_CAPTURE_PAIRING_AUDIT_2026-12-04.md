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
| Max 3D | 01166 | 02/12/2026 | EVENING | XSKT + Minh Ngọc | CANDIDATE |
| Max 3D Pro | 00813 | 03/12/2026 | EVENING | Cả 3 nguồn | TRUE |

**5 identity đạt TRUE trên normalized payload; 1 identity Max 3D giữ CANDIDATE.** Không nâng Max 3D thành TRUE vì nhãn nhóm giải XSKT và Minh Ngọc khác nhau; mapping theo thứ tự nhóm hiện mới quan sát được trên một kỳ và phải được xác minh bằng nhiều kỳ trước khi khóa parser contract.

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
- Baseline capture: đúng 15 observations, 6 draw identities; 5 TRUE, 1 CANDIDATE.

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

- Raw HTTP capture và candidate same-draw parser đã có bằng chứng cho snapshot này.
- Max 3D prize-label mapping vẫn CANDIDATE.
- Capture này chưa chứng minh parser ổn định qua nhiều ngày, lịch quay, product variant hoặc historical route.
- `PrimarySourceAdapter` vẫn là interface; chưa có concrete production HTTP adapters.
- Manual Refresh coordinator mới là orchestration boundary; chưa được nối với ba production adapters trong AppContainer.
- Không bật INTERNET ingestion, không ghi canonical result từ dữ liệu mới, không kích hoạt huấn luyện AI.

Bước kế tiếp: mở rộng raw capture qua nhiều ngày quay đại diện và từng sản phẩm/slot; xác minh lại Max 3D group mapping; tạo fixture đã rà soát cùng parser contract tests. Chỉ sau cổng đó mới xem xét concrete production adapters và wiring Manual Refresh. Giữ nguyên quorum 2/3 và nguyên tắc không tự động huấn luyện từ thao tác cập nhật.
