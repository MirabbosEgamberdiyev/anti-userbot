# DETECTION ACCURACY AUDIT (PRIORITY 4) — POSBONONLINEBOT

**Sana:** 2027-01-01 · **Baseline:** `2e95b9f`

---

## 1. Mavjud 7 ta Signal va Qaror Mexanizmi Auditi

| Signal | Ball | Trigger | False Positive himoyasi | Audit xulosasi |
|---|---:|---|---|---|
| `A1` | 60 | Tashqi manbada boshqa muallif e’lonini ko‘chirish (`SimHash >= 0.85` / telefon / yo‘nalish) | Same-author (`originalSender == externalSender`) ingestion’da filtrlanadi | Kuchli; lekin bir xil telefondan foydalanuvchi 2 haydovchi yoki mustaqil bir xil qisqa matn holatini benchmarkda alohida tekshirish zarur |
| `A2` | 25 | Bitta tashqi manbada 24s da `>= 3` tezkor nusxa (`<= 30s`) | Faqat tasdiqlangan `A1` bilan birga ishlaydi | Yaxshi |
| `A3` | 100 | `<= 10s` ichida so‘zma-so‘z/forward nusxa yoki `AdCardParser` aniq `t.me/.../<msg_id>` mosligi | Deterministik vaqt/backlink isboti; `RiskDecisionEngine` `A1+A3` ni bir `dedupKey` da ikki marta hisoblamaydi | Juda kuchli |
| `B1` | 20 | `5` daqiqada `>= 5` a’zo kirish to‘lqinida qo‘shilish (`joinEvent=true`) | Yolg‘iz `B1` (`LOW`, 0 alert) — faqat `B2`/`C1`/`C2` bilan `MEDIUM` digest bo‘ladi | Xavfsiz |
| `B2` | 30 | `>= 2` mustaqil tashqi manbaga sizish | Faqat tasdiqlangan tashqi mosliklardan kelib chiqadi | Kuchli |
| `C1` | 15 | Bio/ism/username’da Telegram havola (homoglyph/zero-width bilan) yoki URL shortener (`bit.ly` va b.) | Yolg‘iz `C1` hamisha `LOW` (0 alert) — oddiy biznes/bloger foydalanuvchini bloklamaydi | Xavfsiz |
| `C2` | 5 | Yangi (`< 72h`), rasmsiz/usernamesiz profil | Yolg‘iz `C2` hamisha `LOW` (0 alert) — yangi oddiy foydalanuvchini hech qachon ayblamaydi | Xavfsiz |

---

## 2. Aniqlangan Kamchiliklar (`DET-01`, `DET-02`)

| ID | Prioritet | Muammo | Yechim |
|---|---|---|---|
| `DET-01` | **P1** | Hozirgi `DetectionAccuracyBenchmarkTest` faqat `n=43` namunadan iborat — Section 5.3 dagi barcha 10 ta real senariy (jumladan: jim foydalanuvchi, forward orqali nusxa, matnni o‘zgartirib/parafrazlab ko‘chiruvchi, bir xil telefondan foydalanadigan turli foydalanuvchilar, mustaqil bir xil e’lon joylashtirgan foydalanuvchilar, ko‘p manbali akkauntlar) alohida o‘lchanmagan | **`n >= 120`** kengaytirilgan benchmark yaratish: barcha 10 ta senariy bo‘yicha alohida confusion matrix, `Precision`, `Recall`, `F1`, `FPR`, `FNR` va baholash latency’sini hisoblash |
| `DET-02` | **P1** | `RiskDecisionEngine.RiskEvaluationOutcome` faqat `RiskLevel` (`LOW`/`MEDIUM`/`HIGH`/`CRITICAL`) qaytaradi — ehtimollik/ishonch darajasi yetarli bo‘lmagan (`MEDIUM` yoki past dalilli) holatlarni aniq **`NEEDS_REVIEW`** sifatida belgilaydigan `ConfidenceTier` / `reviewRecommendation` yetishmaydi | `RiskEvaluationOutcome` ga `ReviewRecommendation` (`NONE`, `NEEDS_REVIEW`, `RECOMMEND_ACTION`) qo‘shish: `LOW` → `NONE`, `MEDIUM` → `NEEDS_REVIEW` (hech qachon tezkor jazo tavsiyasi emas), `HIGH`/`CRITICAL` → `RECOMMEND_ACTION` (inson tasdig‘i bilan) |
