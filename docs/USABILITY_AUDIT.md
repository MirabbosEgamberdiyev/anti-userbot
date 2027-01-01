# USABILITY & USER JOURNEY AUDIT (PRIORITY 3) — POSBONONLINEBOT

**Sana:** 2027-01-01 · **Baseline:** `2e95b9f`

---

## 1. 18 ta Asosiy Foydalanuvchi Yo‘li (End-to-End Audit)

| # | Jarayon | Holat | Izoh / Yaxshilash |
|---|---|---|---|
| 1–3 | Botga kirish → `/start` → Til tanlash (`uzl`/`uzc`/`ru`) | **PASS** | `user_preferences` bazada saqlanadi va Web Panel bilan sinxronlanadi |
| 4 | Bot imkoniyatlarini tushunish (Onboarding + FAQ + Namuna) | **PASS** | Texnik jargonlarsiz 3 qadam + 5 FAQ + namuna ogohlantirish |
| 5–6 | Guruh / Kanalga qo‘shish | **PASS** | `WAITING_ADMIN` pre-registration (admin oldindan qo‘sha oladi) + `my_chat_member` avto-faollashish |
| 7 | OWNER tasdig‘i (`PENDING_APPROVAL` → `ACTIVE` / `REJECTED`) | **PASS** | 1-bosishda tasdiqlash/rad etish, 24s anti-spam cooldown |
| 8–9 | Admin boshqaruvi & Mijoz biriktirish (`@username` yoki ID) | **PASS** | `V20` orqali `@username` bilan oldindan biriktirish ishlaydi |
| 10 | Web Panelga kirish (`/web_login`, 10-belgili kod, `429 Retry-After`) | **PASS** | Avto-formatlash, countdown taymer, deep-link saqlanishi |
| 11 | A’zolarni ko‘rish (filter, qidiruv, pagination, CSV) | **NEEDS POLISH** | `PERF-07` (`AbortController` yo‘qligi) va `UX-01` (3 til filtr/tugma matnlari) tuzatiladi |
| 12–14 | Shubhalilarni tekshirish → Dalillar → Moderatsiya qarori | **PASS** | Custom tasdiqlash oynasi, sabab, muddat, `Idempotency-Key`, Human Feedback (`V23`) |
| 15 | Natijani tekshirish & Moderatsiya tarixi | **PASS** | Darhol UI va `moderation_decisions` tarixida aks etadi |
| 16–17 | Kunlik hisobot (`Digest`) & Sozlamalar (`ETag`/`If-Match`) | **PASS** | Real PostgreSQL ma’lumotlari, optimistik blokirovka konflikt oynasi |
| 18 | Premium so‘rovi & Obuna faollashtirish | **PASS** | `V23` bazaga saqlanadi, dublikat so‘rov bloklanadi, OWNER Bot/Web dan tasdiqlaydi |

---

## 2. Xatoliklardan Tiklanish (Error Recovery) Auditi

| Holat | Joriy xatti-harakat | Yaxshilash |
|---|---|---|
| Sessiya muddati tugashi (`401`) | Toast + login oynasiga qaytish | 3 tilda aniq ko‘rsatma (`errorSessionExpired`) |
| Ruxsat yetarli emas (`403`) | RFC 9457 xavfsiz xabar, stack trace yo‘q | 3 tilda aniq rol talabi izohi |
| Tarmoq / Server uzilishi (`5xx`/offline) | `showBoxError` + `Qayta urinish` tugmasi | Barcha bo‘limlarda 3 tilli `Qayta urinish` tugmasi |
| Optimistik konflikt (`412` / `409`) | Conflict banner + qayta yuklash tugmasi | Saqlab qolinadi |
| Rate-limit (`429 Retry-After`) | Login’da jonli taymer, botda aniq xabar | Saqlab qolinadi |
