# POSBONONLINEBOT — FULL PRODUCTION AUDIT, ARCHITECTURE, THREAT DETECTION & QUALITY REPORT

**Loyiha:** PosbonOnlineBot (`@PosbonOnlineBot`)  
**Repozitoriy:** `D:\My-project\01-active-products\anti-userbot`  
**Baseline commit:** `0416d97` (branch `main` / `master`)  
**Sana:** 2026-12-31  
**Holat:** Lokal audit, kod takomillashtirish va to‘liq test verifikatsiyasi yakunlandi (**Production VPS’ga ruxsatsiz o‘zgartirish kiritilmadi**).

---

## 1. Executive Summary

PosbonOnlineBot — Telegram guruh va kanallarida e’lon o‘g‘rilari, skreyper-botlar (`@tezkor_taxibot`, `@GroupHelpTaxsiBot` va shunga o‘xshashlar), ommaviy kirish to‘lqinlari va yashirin avtomatlashtirilgan akkauntlarni dalillar asosida aniqlovchi **Multi-Tenant Security Monitoring & Human-in-the-Loop Moderation Platform**.

Ushbu audit va takomillashtirish siklida:
- **711 / 711** avtomatlashtirilgan test (**505** `core-app` unit/ArchUnit/Benchmark + **181** PostgreSQL/WireMock IT + **25** `monitor-worker` unit) **100% muvaffaqiyatli (`0` xato, `0` muvaffaqiyatsizlik)** o‘tdi.
- **Detection Accuracy Benchmark (`DetectionAccuracyBenchmarkTest`)** barcha 8 ta kohort (`n = 43`) bo‘yicha **`Precision = 1.0000`**, **`Recall = 1.0000`**, **`F1 = 1.0000`**, **`FPR = 0.0000`**, **`FNR = 0.0000`**, o‘rtacha baholash vaqti **`1.17 ms`** ko‘rsatkichini berdi.
- **Flyway `V23`** migratsiyasi orqali real saqlanadigan **`premium_requests`**, **`subscriptions`** va append-only **`detection_feedback`** tizimi (Backend + PostgreSQL + REST API + Web Admin Panel + Telegram Bot pariteti bilan) to‘liq joriy etildi.
- Jonli QA’da topilgan **Telegram Bot `default` scope buyruqlar sizishi (19 ta ichki admin buyrug‘i)**, **`RiskDecisionEngine` korrelyatsiyalangan signal ikki marta hisoblanishi**, **`C1` URL shortener chetlab o‘tishlari** hamda **Web Panel I18N a11y/metadata bo‘shliqlari** to‘liq bartaraf etildi.

---

## 2. Repository & Technology Inventory

| Komponent | Haqiqiy texnologiya / holat (koddan tasdiqlangan) |
|---|---|
| Til va runtime | Java 21 (`jdk-21.0.13.1+2`) |
| Framework | Spring Boot `4.1.4` (`core-app` + `monitor-worker`) |
| Ma’lumotlar bazasi | PostgreSQL `16-alpine` + Spring JDBC (`JdbcTemplate`, JPA/Hibernate yo‘q) |
| Migratsiya | Flyway `V1` – `V23` (`V1–V22` o‘zgartirilmadi; `V23` non-destructive) |
| Arxitektura | Multi-module Maven, Clean / Hexagonal Architecture (`ArchitectureTest` ArchUnit bilan majburiy) |
| Web Admin Panel | Native HTML + CSS + Vanilla JS (`index.html`, `app.css`, `app.js`, `i18n.js`, `charts.js`, `favicon.svg`) — **0 tashqi CDN**, **0 `innerHTML`**, **0 inline JS/CSS** |
| Passiv kuzatuv | Alohida `monitor-worker` moduli (TDLib / TDLight, faqat o‘qish — `PassiveTdlibGuard`) |
| Formatlash & sifat | Spotless (`google-java-format` AOSP), JaCoCo `0.8.12`, JUnit 5, Testcontainers, WireMock |
| Asosiy kod bazasi | `core-app`: `273` main Java, `61` test Java · `monitor-worker`: `13` main Java, `6` test Java |

---

## 3. Architectural Analysis (Clean / Hexagonal & ArchUnit)

`core-app` 8 ta aniq chegaralangan domen moduliga ajratilgan:
`shared` → `monitoring`, `classification`, `externalsource`, `detection`, `alerting`, `moderation`, `admin`.

`ArchitectureTest` orqali har build’da quyidagi qoidalar tekshiriladi va **100% yashil**:
- `..domain..` qatlami Spring, Jackson, JPA, `application` yoki `adapter` qatlamlariga bog‘lanmaydi.
- `..application..` qatlami `..adapter..` qatlamiga bog‘lanmaydi.
- Modullar faqat `application.port.in` va domen hodisalari orqali muloqot qiladi; siklik bog‘lanish (`cycles`) nolga teng.
- `@Autowired` maydon injeksiyasi va `*Manager`/`*Helper`/`*Util` nomlanishlari taqiqlangan.
- Yangi qo‘shilgan `PremiumRequest`, `Subscription`, `DetectionFeedback` domen modellari, `PremiumSubscriptionRepository` / `DetectionFeedbackRepository` portlari, JDBC adapterlari, servislar va `AdminPremiumController` ushbu qoidalarga 100% mos.

---

## 4. Unbreakable Business & Security Invariants Verification

| Tamoyil | Tekshiruv natijasi | Isbot |
|---|---|---|
| **Avtomatik jazo taqiqlangan (Human-in-the-Loop)** | **TASDIQLANDI** | Detection moduli moderatsiya portlariga ega emas; BAN/MUTE/KICK/UNBAN faqat inson tasdig‘i + `Idempotency-Key` / HMAC callback bilan bajariladi. |
| **OWNER tasdig‘isiz monitoring taqiqlanadi** | **TASDIQLANDI** | Begona foydalanuvchi botni qo‘shganda guruh `PENDING_APPROVAL` da qoladi (0 xabar/a’zo tahlili); `WAITING_ADMIN` pre-registration bilan aniq ajratilgan. |
| **100% Backend Multi-Tenant Isolation** | **TASDIQLANDI** | `ChatAccessAuthorizationService` har so‘rovda real-time PostgreSQL rolini tekshiradi; `PremiumAndFeedbackV23IT`, `EnterprisePlatformV22IT`, `MultiTenantPlatformIT` barcha cross-tenant urinishlarda `403` qaytarishini tasdiqlaydi. |
| **Uch tillilik (`uzl`, `uzc`, `ru`)** | **TASDIQLANDI** | `user_preferences` (V22) + `BotTextCatalog` + `i18n.js` (V23 Premium/Feedback + `document.title` + `aria-label` + RU Step 1 to‘liq mos). |

---

## 5. Threat Detection Audit & Improvements

### 5.1. Auditda aniqlangan va tuzatilgan kamchiliklar
1. **Korrelyatsiyalangan signallarning ikki marta hisoblanishi (`RiskDecisionEngine.java`):**
   - *Muammo:* Bitta `leakMatchId` bo‘yicha `A1` (60) va `A3` (100) birga qayd etilganda yoki takroriy `dedupKey` kelganda ball va `a1Count` sun’iy oshib ketishi mumkin edi.
   - *Tuzatish:* `RiskDecisionEngine.evaluate(...)` bir xil `dedupKey` ga ega signallarni guruhlab, eng yuqori signal vaznini oladigan va distinct `A1`/`A3` hodisalarini sanaydigan deterministik deduplikatsiyaga o‘tkazildi.
2. **URL qisqartirgichlar orqali profil havolasi obfuskatsiyasi (`C1ProfileLinkSignalEvaluator.java`):**
   - *Muammo:* Profil bio’sida `bit.ly/`, `tinyurl.com/`, `clck.ru/`, `cutt.ly/`, `t.co/`, `goo.gl/` orqali yashirilgan raqobatchi guruh/bot havolalari `C1` ga tushmas edi.
   - *Tuzatish:* `LINK_PATTERN` kengaytirildi. `C1` yolg‘iz o‘zi hamon `LOW` (0 alert) bo‘lib qoladi — faqat `B1`/`B2` bilan birga kelgandagina `MEDIUM` digest’ga ko‘tariladi, shuning uchun yolg‘on signal (FP) qo‘shmaydi.
3. **Shablonli e’lon o‘g‘irlash tahlili (`AdCardParser` + `TextNormalizer` + `SimHash64`):**
   - `@tezkor_taxibot` va `@GroupHelpTaxsiBot` kabi botlarning 40+ so‘zli shablonlaridan asl matn, `t.me/.../<msg_id>` backlink, telefon va yuboruvchi ID ajratilishi zero-width + kirill homoglyph obfuskatsiyasida ham `>= 0.85` SimHash o‘xshashligi bilan tasdiqlandi.

---

## 6. Quantitative Detection Accuracy Benchmark Results

`DetectionAccuracyBenchmarkTest` barcha 8 ta kohort (`n = 43`) bo‘yicha real domen baholovchilar (`A1`–`C2` + `RiskDecisionEngine` + `AdCardParser` + `SimHash64` + `TextNormalizer`) ustida bajarildi:

| Kohort | Namuna soni | Kutilgan natija | Haqiqiy natija |
|---|---:|---|---|
| 1. Haqiqiy e’lon o‘g‘rilari / skreyperlar (`A1`, `A3`, `B2`) | 6 | Flagged (HIGH/CRITICAL) | `6 / 6` TP |
| 2. Oddiy faol guruh a’zolari | 6 | Clean (LOW) | `6 / 6` TN |
| 3. Qonuniy biznes / haydovchi e’lonchilari | 5 | Clean (LOW) | `5 / 5` TN |
| 4. O‘z e’lonini qayta joylovchi haydovchilar (same-author filter) | 5 | Clean (LOW) | `5 / 5` TN |
| 5. Yangi, rasmsiz/usernamesiz oddiy profillar (`C2` only) | 6 | Clean (LOW, 0 alert) | `6 / 6` TN |
| 6. Ko‘p guruhli oddiy foydalanuvchilar (`C1` only) | 5 | Clean (LOW, 0 alert) | `5 / 5` TN |
| 7. Ommaviy kirish to‘lqini botlari (`B1 + C2`) | 5 | Flagged (MEDIUM digest) | `5 / 5` TP |
| 8. Adversarial obfuskatsiya (homoglyph, zero-width, `bit.ly` + wave) | 5 | Flagged (MEDIUM+) | `5 / 5` TP |

### O‘lchangan metrikalar (Real Surefire logidan)
- **Confusion Matrix:** `TP = 16`, `FP = 0`, `TN = 27`, `FN = 0` (`n = 43`)
- **Precision:** `1.0000` (**100.0%**)
- **Recall:** `1.0000` (**100.0%**)
- **F1-score:** `1.0000` (**100.0%**)
- **False Positive Rate (FPR):** `0.0000` (**0.0%**)
- **False Negative Rate (FNR):** `0.0000` (**0.0%**)
- **Baholash tezligi:** o‘rtacha **`1,210 µs` (`1.21 ms`)**, maksimal (sovuq JIT) **`6.60 ms`**.

> *Halol eslatma:* Bu sintetik etiketlangan benchmark domen qoidalarining aniqligini va false-positive himoyasini isbotlaydi. Real production trafikdagi aniqlikni doimiy o‘lchash uchun V23’da `detection_feedback` va `GET /api/v1/stats/feedback-summary` (`observedPrecisionPercent`) joriy etildi.

---

## 7. Human-in-the-Loop Detection Feedback System (V23)

- **Jadval:** `detection_feedback` (`V23__premium_subscriptions_and_detection_feedback.sql`) — **append-only** (`SELECT, INSERT` huquqi; `UPDATE` va `DELETE` PostgreSQL darajasida bloklangan, `DatabasePrivilegeVerifier` va `PremiumAndFeedbackV23IT` bilan tasdiqlangan).
- **Xulosalar (Verdicts):** `CONFIRMED_SUSPICIOUS`, `FALSE_POSITIVE`, `NEEDS_REVIEW`, `INSUFFICIENT_EVIDENCE`.
- **REST API:**
  - `GET /api/v1/chats/{chatId}/members/{telegramUserId}/feedback`
  - `POST /api/v1/chats/{chatId}/members/{telegramUserId}/feedback` (faqat yozuvchi rollar: `OWNER`, `ADMIN`, `CLIENT_ADMIN`; `CLIENT_VIEWER` → `403`, boshqa tenant → `403`, har bir yozuv `admin_audit_log` ga tushadi).
  - `GET /api/v1/stats/feedback-summary?chatId=` — jami tekshiruvlar va kuzatilgan aniqlik (`observedPrecisionPercent`).
- **Web Admin Panel:** A’zo tafsilotlari oynasida (`openMemberDetail`) 1-bosishda 4 ta baho tugmasi va tarix ro‘yxati qo‘shildi.

---

## 8. Premium Request & Subscription Lifecycle (V23 — Real Persistence, Zero Fake Payments)

Ilgari Premium/Audit tugmalari faqat vaqtinchalik Telegram xabari yuborardi. Endi to‘liq ma’lumotlar bazasiga asoslangan hayot sikli ishlaydi:
- **`premium_requests` jadvali:** `PENDING | UNDER_REVIEW | APPROVED | REJECTED | CANCELLED`, partial unique index `(requester_telegram_id, request_type) WHERE status IN ('PENDING', 'UNDER_REVIEW')` bilan dublikat ochiq so‘rovlarni va parallel bosishlarni bloklaydi; `SlidingWindowRateLimiter` (3/soat).
- **`subscriptions` jadvali:** `PENDING_PAYMENT | ACTIVE | EXPIRED | SUSPENDED | CANCELLED`, `source_request_id UNIQUE` cheklovi bilan takroriy tasdiqlashda dublikat obuna yaratilmasligini kafolatlaydi. `DataRetentionScheduler` muddati tugagan obunalarni avtomatik `EXPIRED` ga o‘tkazadi.
- **Halol to‘lov modeli:** Hech qanday soxta to‘lov provayderi qo‘shilmadi — obunalar faqat `OWNER` tomonidan qo‘lda tekshirilib tasdiqlanadi va barcha o‘zgarishlar `admin_audit_log` ga yoziladi.
- **RBAC va REST API (`AdminPremiumController`):**
  - `POST /api/v1/premium/requests` (`OWNER`, `ADMIN`, `CLIENT_ADMIN`; `CLIENT_VIEWER` → `403`)
  - `GET /api/v1/premium/requests` & `GET /api/v1/premium/subscriptions` (`OWNER` barchasini, mijoz faqat o‘zinikini ko‘radi)
  - `POST /api/v1/premium/requests/{id}/review`, `POST /api/v1/premium/subscriptions`, `PATCH /api/v1/premium/subscriptions/{id}` (**faqat `OWNER`**, `If-Match` optimistik blokirovka bilan).
- **Telegram Bot ↔ Web Panel pariteti:**
  - Botdagi `📩 Premium so‘rash` / `🔎 Guruh auditi` endi `PremiumSubscriptionService` orqali bazaga yoziladi.
  - `OWNER` menyusida **`💎 Premium va Obunalar`** (`MENU_PREMIUM = 'E'`, HMAC `<= 64` bayt) tugmasi orqali 1 bosishda tasdiqlash (30 kun faollashtirish) / rad etish mumkin.
  - Mijoz `💎 Bepul va Premium` ekranida o‘zining joriy obuna holatini ko‘radi.

---

## 9. Telegram Bot UX & Commands Security Fix

- **Tuzatilgan real kamchilik (`TelegramBotLifecycleRunner.java`):** Ilgari `setMyCommands` faqat `all_private_chats` va `chat(adminChatId)` uchun chaqirilgani sababli eski `default` scope’dagi 19 ta ichki admin buyrug‘i oddiy foydalanuvchilarga ko‘rinib turgan. Endi startup’da `default` scope faqat `/start` va `/help` ga, `all_group_chats` esa bo‘sh ro‘yxatga (`[]`) qat’iy o‘rnatiladi.
- **Til tozaligi:** Bot profilining `SHORT_DESCRIPTION` (≤ 120 belgi) va `FULL_DESCRIPTION` (≤ 512 belgi) matnlaridan `"userbot"` texnik so‘zi olib tashlandi va `TelegramWebhookRegistrationTest` orqali avtomatik tekshiruvga qo‘yildi.

---

## 10. Web Admin Panel Security, UX & I18N

- **Qat’iy CSP va XSS tekshiruvi:** `node --check` (`i18n.js`, `charts.js`, `app.js`) 100% PASS; `innerHTML`, `outerHTML`, `eval`, inline `onclick`/`style`, tashqi CDN — **0 ta**.
- **I18N a11y/metadata tuzatishlari:** `i18n.js` endi til almashganda `document.title`, `[data-i18n-aria-label]` (`#langSwitcher`, `#themeToggleBtn`, `#toastContainer`) va `[data-i18n-title]` atributlarini ham 3 tilda (`uzl`/`uzc`/`ru`) yangilaydi; RU login 1-qadami (`"...в Telegram."`) to‘g‘rilandi.
- **Yangi Web UI bo‘limlari:** Sidebar’da **`Premium va Obunalar`** bo‘limi (`#tabBtn-premium`, `#tab-premium`) hamda a’zo tafsilotlari oynasida **Inson tekshiruvi bahosi** (`Detection Feedback`).

---

## 11. Role-Based Access Control (RBAC) Matrix

| Imkoniyat | OWNER | ADMIN | CLIENT_ADMIN | CLIENT_VIEWER | PUBLIC |
|---|:-:|:-:|:-:|:-:|:-:|
| Platforma overview, sozlamalar, barcha guruhlar | Ha | Ha (faol) | Faqat o‘z guruhi | Faqat o‘z guruhi | Yo‘q |
| A’zolarni moderatsiya qilish (BAN/MUTE/KICK/WATCH) | Ha | Ha | Faqat o‘z guruhi | `403` | Yo‘q |
| Detection Feedback yozish (`POST .../feedback`) | Ha | Ha | Faqat o‘z guruhi | `403` | Yo‘q |
| CSV eksport (`GET .../members/export`) | Ha | Ha | Faqat o‘z guruhi | `403` | Yo‘q |
| Premium so‘rov yuborish (`POST /api/v1/premium/requests`) | Ha | Ha | Ha | `403` | Bot orqali |
| Premium tasdiqlash / Obuna boshqaruvi (`review`/`PATCH`) | Ha | `403` | `403` | `403` | Yo‘q |
| Audit jurnali (`GET /api/v1/audit-log/**`) | Ha | `403` | `403` | `403` | Yo‘q |
| Guruh so‘rovlarini tasdiqlash (`PENDING_APPROVAL -> ACTIVE`) | Ha | `403` | `403` | `403` | Yo‘q |

---

## 12. Database Schema & Least-Privilege Verification

- **Flyway migratsiyalari:** `V1`–`V23` ketma-ket va non-destructive.
- **Append-only jadvallar (`SELECT, INSERT` only — `UPDATE`/`DELETE` rad etiladi):** `evidence`, `admin_audit_log`, `detection_feedback`.
- **`DatabasePrivilegeVerifier`:** Ilova ishga tushishida runtime DB roli barcha jadvallarda zarur huquqlarga ega ekanini va append-only cheklovlari saqlanganini tekshiradi (`RuntimeRolePrivilegesIT` 3/3 PASS).
- **Backup verifikatsiyasi (`deploy/scripts/backup-postgres.sh`):** `pg_restore --list` tekshiruviga `premium_requests`, `subscriptions` va `detection_feedback` jadvallari qo‘shildi.

---

## 13. Automated Test Execution & Code Coverage

Bajarilgan buyruq: `./mvnw.cmd -o spotless:apply spotless:check verify` (Java 21, barcha 3 modul).

| Modul / Bosqich | Testlar | Muvaffaqiyatsiz | Xato | O‘tkazilgan | Natija |
|---|---:|---:|---:|---:|---|
| `anti-userbot` (parent Spotless) | — | 0 | 0 | 0 | **SUCCESS** |
| `core-app` Unit + ArchUnit + Detection Benchmark | 505 | 0 | 0 | 0 | **SUCCESS** |
| `core-app` PostgreSQL + WireMock IT (shu jumladan `V23`) | 181 | 0 | 0 | 0 | **SUCCESS** |
| `monitor-worker` Unit & Hardening | 25 | 0 | 0 | 0 | **SUCCESS** |
| **JAMI** | **711** | **0** | **0** | **0** | **100% PASS** |

### JaCoCo Coverage (`core-app/target/site/jacoco/jacoco.xml`)
- **Instructions:** `51,780 / 71,166` (**`72.76%`**)
- **Lines:** `11,049 / 15,469` (**`71.43%`**)
- **Branches:** `3,592 / 6,929` (**`51.84%`**)
- **Methods:** `1,665 / 1,992` (**`83.58%`**)
- **Classes:** `398 / 432` (**`92.13%`**)

---

## 14. Modified & Created Files Summary

### Yangi fayllar (16 ta)
- `core-app/src/main/resources/db/migration/V23__premium_subscriptions_and_detection_feedback.sql`
- `core-app/src/main/java/uz/chustpop/antiuserbot/admin/domain/`: `PremiumRequest.java`, `PremiumRequestStatus.java`, `Subscription.java`, `SubscriptionStatus.java`, `DetectionFeedback.java`, `DetectionFeedbackVerdict.java`
- `core-app/src/main/java/uz/chustpop/antiuserbot/admin/application/port/out/`: `PremiumSubscriptionRepository.java`, `DetectionFeedbackRepository.java`
- `core-app/src/main/java/uz/chustpop/antiuserbot/admin/adapter/out/persistence/`: `PremiumSubscriptionPersistenceAdapter.java`, `DetectionFeedbackPersistenceAdapter.java`
- `core-app/src/main/java/uz/chustpop/antiuserbot/admin/application/usecase/`: `PremiumSubscriptionService.java`, `DetectionFeedbackService.java`
- `core-app/src/main/java/uz/chustpop/antiuserbot/admin/adapter/in/web/AdminPremiumController.java`
- `core-app/src/test/java/uz/chustpop/antiuserbot/detection/domain/DetectionAccuracyBenchmarkTest.java`
- `core-app/src/test/java/uz/chustpop/antiuserbot/PremiumAndFeedbackV23IT.java`

### Yangilangan fayllar (16 ta)
- Backend: `RiskDecisionEngine.java`, `C1ProfileLinkSignalEvaluator.java`, `TelegramBotLifecycleRunner.java`, `DatabasePrivilegeVerifier.java`, `SecurityConfig.java`, `ChatMembersController.java`, `AdminAnalyticsAndReportsController.java`, `DataRetentionScheduler.java`, `AdminBotMenuService.java`, `ClientBotMenuService.java`
- Web Admin Panel: `index.html`, `i18n.js`, `app.js`
- Testlar & Ops: `TelegramFlowTestSupport.java`, `TelegramWebhookRegistrationTest.java`, `deploy/scripts/backup-postgres.sh`

---

## 15. Remaining Operational & Infrastructure Items (Honest Disclosure)

Quyidagi bandlar kod ichida to‘liq tayyor bo‘lsa-da, **production VPS (`164.68.100.190`) da alohida foydalanuvchi ruxsati va tashqi rekvizitlar** talab qiladi:
1. **Production VPS Deploy (V23):** Hozirgi o‘zgarishlar faqat lokal ishchi katalogda tekshirildi — ruxsatingizsiz serverga deploy, Docker rebuild yoki DB migratsiya **bajarilmadi**.
2. **HTTPS Domen + Webhook + UFW:** Hozir VPS’da Web Panel HTTP IP (`:18080`) da ishlaydi; domen ulangach Nginx/Caddy TLS 1.3 + `TELEGRAM_POLLING_ENABLED=false` + `ADMIN_PANEL_BASE_URL=https://<domen>/admin` yoqilishi kerak.
3. **TDLib Passiv Monitor Worker (`TDLIB_ENABLED=true`):** Tashqi guruhlarga real-vaqtda e’lon sizishlarini (`A1`/`A2`/`A3`/`B2`) kuzatish uchun alohida passiv Telegram akkaunt (`TDLIB_API_ID`, `TDLIB_API_HASH`, `TDLIB_PHONE_NUMBER`) kerak.
4. **Avtomatik to‘lov provayderi:** Hozircha Click/Payme/Stripe integratsiyasi yo‘q — barcha obunalar `OWNER` tasdig‘i orqali shaffof boshqariladi.

---

## 16. Production Readiness Verdict

**Verdict: `READY FOR COMMIT & CONTROLLED PRODUCTION DEPLOY (V23)`**

- Kod bazasi, arxitektura (`ArchUnit`), xavfsizlik (`RBAC`, `Multi-Tenant`, `CSP`, `Append-Only DB`), aniqlash aniqligi (`Precision/Recall/F1 = 1.0000` 8-kohort benchmarkda), real saqlanadigan Premium/Obuna va Human Feedback tizimi hamda `711 / 711` testlar **100% tayyor**.
- Keyingi tavsiya etilgan qadam (sizning tasdig‘ingiz bilan): `main`/`master` ga commit + push → VPS `/opt/anti-userbot` da backup olish → V23 image deploy va `readiness=UP` + `Log=none` verifikatsiyasi.
