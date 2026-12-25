# ResuMate Labeling Guide / Hướng dẫn gán nhãn

**Version:** 1.1 · **Pilot target:** κ ≥ 0.5 (G2: ≥ 0.6)  
**Languages:** Vietnamese + English (same rules; examples in both)

Công cụ gán nhãn là `gold/label.html`, mở bằng trình duyệt; các bước chạy nằm trong [gold/README.md](gold/README.md). Tài liệu này chỉ nói cách chấm.

This guide covers three gold annotation tasks: retrieval **qrels** (0/1/2), **CV–JD fit** (1–5 + evidence spans), and **interview rubric** (1–5 + answer spans).

---

## 1. Retrieval qrels (0 / 1 / 2)

Gán mức liên quan giữa **một CV-truy vấn** và **một job** trong pool. Không nhìn nguồn hệ thống retrieval (blind).

| Score | EN definition | VI định nghĩa |
|------:|---------------|---------------|
| **0** | Not relevant — occupation/domain mismatch or CV clearly cannot meet MUST requirements | Không liên quan — khác nghề/lĩnh vực, hoặc CV rõ ràng không đáp ứng MUST |
| **1** | Partially relevant — same broad area; some overlap but major gaps (level or key skills) | Liên quan một phần — cùng nhóm nghề; có overlap nhưng thiếu kỹ năng/cấp bậc quan trọng |
| **2** | Highly relevant — same track and level band; CV could reasonably apply | Rất liên quan — cùng hướng nghề và khoảng cấp; CV có thể nộp hợp lý |

### Rules for expired / inactive jobs

- Vẫn gán **relevance nội dung** (0/1/2) như job còn hạn.
- Không hạ điểm chỉ vì `is_active=false` / `expires_at` đã qua — Active-P@K đo riêng bằng metadata.

### Examples (3 per level)

**Score 0**
- EN: CV “Junior Frontend React” vs JD “Senior Embedded C Firmware” → 0  
- VI: CV “Kế toán tổng hợp” vs JD “Backend Java Spring” → 0  
- EN: CV “Marketing content” vs JD “ML Engineer (PyTorch)” → 0  

**Score 1**
- EN: CV “Junior Java (1y)” vs JD “Lead Java Architect (8y+)” → 1 (cùng stack, lệch cấp lớn)  
- VI: CV “Data Analyst SQL/Excel” vs JD “ML Engineer (PyTorch, MLOps)” → 1  
- EN: CV “React + CSS” vs JD “Full-stack Java + React” (thiếu backend) → 1  

**Score 2**
- EN: CV “Mid Spring Boot, K8s” vs JD “Senior Spring Boot Engineer” → 2  
- VI: CV “QA Selenium/API” vs JD “QA Automation Engineer” → 2  
- EN: CV “DevOps Docker/K8s/Terraform” vs JD “DevOps Engineer” cùng level → 2  

---

## 2. CV–JD fit (1–5) + evidence spans

### Fit scale

| Score | Meaning (EN) | Ý nghĩa (VI) |
|------:|--------------|--------------|
| **1** | Poor fit — wrong track or missing almost all MUST | Rất kém khớp |
| **2** | Weak — same area but large gaps | Yếu |
| **3** | Partial — meets some MUST, clear gaps | Trung bình / một phần |
| **4** | Good — meets most MUST; minor gaps | Tốt |
| **5** | Excellent — meets MUST; strong evidence for nice-to-haves | Rất tốt |

### Span rules (critical for XAI / grounding)

1. Mỗi span phải là **tối thiểu đủ** (minimal sufficient): thường **một cụm / một dòng**, không bôi cả đoạn.
2. Mỗi span gắn với **một requirement** (hoặc một claim trong summary).
3. Chọn yêu cầu trong danh sách, rồi bôi đoạn trong CV chứng minh yêu cầu đó. Công cụ tự ghi vị trí ký tự.
4. Yêu cầu không có bằng chứng trong CV thì để trống. Không bôi đoạn gần giống cho đủ.
5. Không chọn heading trống, bullet marker đơn lẻ, hoặc whitespace.

### Good vs bad span examples

**Good (EN)**  
- JD req: `Python` · CV line: `Built ETL pipelines in Python and Airflow`  
  - Good span CV: `Python` (or `Python and Airflow` if both are claimed)  
  - Bad span CV: entire “Experience” section (too long)  

**Good (VI)**  
- JD: `Spring Boot` · CV: `Phát triển API REST với Spring Boot và PostgreSQL`  
  - Good: `Spring Boot`  
  - Bad: cả câu dài nếu chỉ cần chứng minh Spring Boot  

**Bad patterns**
- Span chứng minh skill A nhưng gắn requirement B  
- Bôi cả paragraph vì “có chứa”  
- Span trên PII (tên, email) — scrub trước khi gán  

### Hard cases

| Case | Rule |
|------|------|
| Equivalent skills (MySQL ↔ PostgreSQL) | Cho phép **partial credit** trong fit (thường ≤ 4 trừ khi JD nói “any RDBMS”); ghi note “near-equivalent” |
| Inferred experience | Chỉ chấm nếu có **bằng chứng văn bản**; không suy diễn ngoài CV |
| Bilingual CV | Gán trên ngôn ngữ của JD chính; span vẫn phải khớp substring thật trong CV |
| Soft skills only | Không đủ cho MUST kỹ thuật → fit thấp hơn |

---

## 3. Interview rubric (1–5) + answer spans

Chấm **một câu trả lời** theo năng lực (competency) đã ghi trong plan.

| Score | EN | VI |
|------:|----|----|
| **1** | Off-topic / empty / incorrect | Lạc đề / trống / sai |
| **2** | Vague; little substance | Mơ hồ, ít nội dung |
| **3** | Partial; some correct points, missing depth | Đúng một phần, thiếu chiều sâu |
| **4** | Solid; covers expected points with example | Vững; có ví dụ |
| **5** | Excellent; specific, measurable, structured | Xuất sắc; cụ thể, đo được, cấu trúc rõ |

### Span rules for answers

- Chọn span **ngắn** trong transcript chứng minh điểm (số liệu, kỹ thuật, hành động).
- Không span toàn bộ câu trả lời trừ khi câu ≤ ~15 từ.
- Nếu trả lời trống → score 1, `evidence_spans=[]`.

**Good:** highlight `giảm latency 40%` trong câu dài.  
**Bad:** highlight cả đoạn 8 câu vì có một số liệu.

---

## 4. Pilot protocol

1. Hai người độc lập gán **10 mẫu mỗi loại** (`make_tasks.py … --count 10`).  
2. `merge_labels.py` tính weighted κ, Krippendorff α và token-F1 của phần bôi.  
3. Họp thống nhất edge cases → sửa guide → ghi biên bản κ trước/sau.  
4. Không trao đổi với nhau trong lúc gán, và không hỏi AI. Nhãn phải là ý kiến của người.

---

## 5. Do / Don’t (quick)

**Do:** minimal spans; link span ↔ requirement; expired jobs vẫn có relevance; placeholders thay PII.  
**Don’t:** train on gold; invent skills in counterfactual wording; leave PII in spans.
