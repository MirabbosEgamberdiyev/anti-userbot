# PosbonOnlineBot — To‘liq Ishlab Chiqarish Auditi va Mukammallashtirish Rejasi

**Loyiha:** PosbonOnlineBot (`@PosbonOnlineBot`)  
**Tahlil qilingan versiya:** `e594c06` (`main` / `master` / `fix/audit-findings`)  
**Tahlil sanasi:** 2026-12-30  
**Holat:** **Faqat audit va reja (kodga o‘zgartirish kiritilmadi)**  
**Asosiy manzil:** `D:\My-project\01-active-products\anti-userbot`  

---

## 1. Mavjud arxitektura tahlili

Loyiha **2 ta Maven moduli**dan iborat **Modular Monolith + Clean Architecture** asosida qurilgan:

- **`core-app`** (Java 21 · Spring Boot 4 · Spring JDBC / `JdbcTemplate`, JPA/Hibernate yo‘q · Virtual Threads · Flyway `V1..V20` · PostgreSQL 16).
  - `234` ta asosiy Java fayli, `55` ta test fayli (`490` birlik/arxitektura + `168` integratsion test = `658/658`).
  - Qatlamlar: `adapter/in` → `application` → `domain` ← `adapter/out`. ArchUnit qoidalari mavjud.
- **`monitor-worker`** (Java 21 · TDLight / TDLib passiv kuzatuv xizmati).
  - `13` ta asosiy Java fayli, `6` ta test fayli.
  - Faqat o‘qish amallariga ruxsat beruvchi `PassiveTdlibGuard` (6 ta ruxsat etilgan TDLib funksiyasi: `LoadChats`, `SearchPublicChat`, `OpenChat`, `GetChat`, `GetMessage`, `GetUser`).
- **Web Admin Panel** (`core-app/src/main/resources/static/admin/`):
  - `index.html` (`43.5 KB`), `app.js` (`129.9 KB`), `app.css` (`36.7 KB`), `favicon.svg` (`4.0 KB`).
  - Tashqi CDN yo‘q, inline `<script>` / `style=` / `onclick=` yo‘q, `innerHTML` / `eval` / `document.write` yo‘q.
- **Infratuzilma (`deploy/`):**
  - Production serverda `deploy/docker-compose.prod-lite.yml` (`postgres:16-alpine` + `anti-userbot-core-app:prod`, `logging: driver: "none"`).
  - Zaxira nusxa (`backup-postgres.sh`, `restore-postgres.sh`), `nginx/anti-userbot.conf`, `caddy/Caddyfile`, Prometheus/Grafana/Alertmanager shablonlari (lite stackda o‘chirilgan).

---

## 2. Modullar inventarizatsiyasi

| Modul | Fayllar | Mas’uliyati | Haqiqiy holati |
| :--- | :---: | :--- | :--- |
| `admin` | 48 | REST API (9 kontroller), Xavfsizlik (`SecurityConfig`, `InternalSecretAuthFilter`), JWT, Bot menyulari (`AdminBotMenuService`, `ClientBotMenuService`, `AdminBotCommandService`), Onboarding, Multi-Tenant ruxsatlar, Idempotency | Ishlaydi, lekin ko‘plab matn/jargon va ayrim API himoya kamchiliklari bor |
| `monitoring` | 48 | Telegram Webhook/Polling qabul, `members`, `monitored_chats`, `member_notes`, `group_messages`, profil rasmi, keyset pagination, qidiruv | Barqaror, V18–V20 bilan to‘liq tenant ajratilgan |
| `externalsource` | 29 | Tashqi guruh/kanallar CRUD, `external_messages`, `worker_heartbeats`, heartbeat monitoring | Ishlaydi, ammo jonli VPS da `0` faol manba |
| `moderation` | 26 | `BAN`, `UNBAN`, `MUTE`, `UNMUTE`, `KICK`, `WATCH`, `FALSE_POSITIVE`, `whitelist`, `admin_audit_log` | Barqaror, avtomatik bloklash yo‘q |
| `detection` | 23 | `A1`, `A2`, `A3`, `B1`, `B2`, `C1`, `C2` baholovchilar va `RiskDecisionEngine` | Faqat ichki `B1/C1/C2` faol; `A1/A2/A3/B2` TDLib siz ishlamaydi |
| `shared` | 21 | `AntiUserbotProperties`, `HmacCallbackTokenService`, `DatabasePrivilegeVerifier`, `GlobalExceptionHandler`, PII redaksiya, `SlidingWindowRateLimiter` | Yaxshi himoyalangan; `GlobalExceptionHandler` xatolari inglizcha |
| `alerting` | 20 | `Outbox`, retry, `AdminAlertFormatter`, `AlertEscalationFormatter`, `SourceLeakNoticeFormatter`, `TelegramMessagingRestAdapter` | Ishlaydi, lekin formatterlarda `[CRITICAL]`, `[HIGH]`, `BAN` kabi inglizcha teglar bor |
| `classification` | 18 | E‘lon turi, shahar/yo‘nalish va matn normalizatsiyasi | Barqaror |
| `monitor-worker` | 13 | Passiv TDLib kuzatuv, auth relay (OTP/2FA), `FLOOD_WAIT` boshqaruvi | Kodda tayyor, jonli VPS da **`TDLIB_ENABLED=false`** |

---

## 3. Mavjud funksiyalar va ularning haqiqiy holati

| Yo‘nalish | Kodda bormi | Testlanganmi | Jonli VPS holati |
| :--- | :---: | :---: | :--- |
| 5 ta rol (`OWNER`, `ADMIN`, `CLIENT_ADMIN`, `CLIENT_VIEWER`, `PUBLIC`) | Ha | Ha | Jonli tasdiqlangan (34/36 ekran) |
| `OWNER`-only rol almashtirgich (`🎭 Rol: ... ▾`) | Ha | Ha | Jonli tasdiqlangan |
| Pre-registration (`WAITING_ADMIN` → auto-`ACTIVE`) | Ha | Ha | `@Toshkent_Pop_Chust_Olmos` da tasdiqlangan |
| `@username` orqali mijoz biriktirish (`V20`) | Ha | Ha | `@Shuhrat_373` → `895797447` ga bog‘langan |
| `CLIENT_ADMIN` to‘liq boshqaruv (qidiruv, `limit=100`, pagination, oq ro‘yxat, tashqi manba CRUD, `MUTE/KICK/BAN/UNBAN/IZOH`) | Ha | Ha | Qidiruv/pagination/detail tasdiqlangan |
| `CLIENT_VIEWER` read-only himoya (UI + Backend) | Ha | Ha | UI va IT testlarda tasdiqlangan |
| `PUBLIC` 3-qadamli onboarding + 5 FAQ + Namuna ogohlantirish + Bepul/Premium + Lead so‘rov | Ha | Ha | Jonli tasdiqlangan (`PREMIUM_CONTACT_USERNAME` bo‘sh) |
| Tashqi guruh sizishlarini aniqlash (`A1/A2/A3/B2`) | Ha | Ha | **O‘chiq** (`TDLIB_ENABLED=false`, `active_sources=0`) |
| HTTPS domen + Webhook + HSTS + UFW firewall | Shablon bor | Qisman | **Yoqilmagan** (`http://164.68.100.190:18080/admin`, `UFW inactive`) |
| Kunlik PostgreSQL backup (`cron`) | Ha | Qisman | Faol (`04:00 UTC`, 7 kun); restore sinovi qilinmagan |
| 100% o‘zbek tili (texnik so‘zlarsiz) | **Qisman** | **Qisman** | **Kamchilik bor** (`OWNER`, Web Panel, alert formatterlar, API xatolari) |
| Navy Blue + Gold + White Web dizayn | **Yo‘q** | Yo‘q | Hozir Dark Navy + Bright Blue (`#2596ff`), Gold aksent yo‘q |

---

## 4. Aniqlangan barcha muammolar (ustuvorlik bo‘yicha)

### CRITICAL — zudlik bilan bartaraf etilishi kerak

| ID | Muammo | Dalil / Joylashuv | Ta’siri |
| :--- | :--- | :--- | :--- |
| **SEC-01** | **HTTPS yo‘q, `18080` port ochiq va `UFW inactive`** | VPS `.env`: `CORE_APP_BIND_IP=0.0.0.0`, `ADMIN_PANEL_BASE_URL=http://164.68.100.190:18080/admin`, `ufw status = inactive` | Kirish kodlari va JWT tokenlar tarmoqda ochiq HTTP orqali uzatiladi; Telegram ichidagi HTTPS tugmalari/Mini App ishlamaydi. |
| **SEC-02** | **Avvalgi Telegram Bot Token skrinshotda ochilib qolgan** | Oldingi BotFather tasvirida token ko‘ringan | Tokenni `@BotFather` `/revoke` orqali almashtirib, VPS `.env` da yangilash shart (token qiymati hujjatga yozilmaydi). |
| **DET-01** | **Asosiy himoya (`A1/A2/A3/B2`) jonli muhitda ishlamayapti** | VPS `.env`: `TDLIB_ENABLED=false`; DB: `active_sources = 0`, `155` xabardan `alerts = 0` (`6` ta `LOW`) | Mijozlar uchun eng muhim qiymat — e’lon o‘g‘irlashni real vaqtda tutish — hali yoqilmagan. |

### HIGH — muhim kamchiliklar

| ID | Muammo | Dalil / Joylashuv | Ta’siri |
| :--- | :--- | :--- | :--- |
| **SEC-03** | **Controllerlarda fail-open rol fallback (`"ADMIN"`)** | `AdminExternalSourcesController.java:87,201`, `AdminSettingsController.java:69`, `AdminSuspiciousMembersController.java:119` (`highestRole(jwt, "ADMIN")`) | Himoya chuqurligi buziladi; barcha controllerlarda fail-closed `"VIEWER"` bo‘lishi shart. |
| **SEC-04** | **Oddiy `ADMIN` global tashqi manba yarata oladi** | `AdminExternalSourcesController.java:88-100` (`monitoredChatId=null` → barcha mijozlarga ta’sir qiluvchi global manba) | Global manba yaratish/o‘chirish faqat `OWNER` ga cheklanishi kerak. |
| **I18N-01** | **`GlobalExceptionHandler` API xatolari ingliz tilida** | `GlobalExceptionHandler.java:53,83,99,125,143` (`"Request validation failed"`, `"Access denied"`, `"Internal server error"`) | Web Panelda foydalanuvchiga inglizcha/texnik xatolar chiqishi mumkin. |
| **I18N-02** | **Telegram botning `OWNER`, `ADMIN`, Onboarding va Alert matnlarida ko‘plab ingliz/texnik so‘zlar** | `AdminBotMenuService.java:681,685,711,715,722,907,1136-1151,1221-1248,1400-1480,1597-1609`; `AdminAlertFormatter.java:20`; `SourceLeakNoticeFormatter.java:34`; `MonitoredChatOnboardingService.java:444,487,540,586,604,634`; `MonitoredGroupControlService.java:143,153,396,582,595` | `POLLING`, `WEBHOOK`, `TDLib`, `Outbox`, `CRIT`, `HIGH`, `MED`, `LOW`, `BAN`, `UNBAN`, `FP`, `Digest`, `PENDING_APPROVAL`, `WAITING_ADMIN`, `CLIENT_ADMIN`, `Ban users`, `SimHash` atamalari uchraydi. |
| **I18N-03** | **Web Admin Panelda texnik atamalar va `userbot` so‘zi qolgan** | `index.html:22,153,156,166,182,192,234,251,488,645,816`; `app.js:880,886,1055` | `Anti-Userbot`, `TDLib Worker`, `Telegram Outbox`, `CRITICAL / HIGH`, `SimHash`, `Bearer JWT token`, `WEBHOOK/POLLING`, `"Tasdiqlangan userbot"` foydalanuvchiga ko‘rinadi. |
| **OPS-01** | **VPS `.env` da `MONITOR_WORKER_BASE_URL` bo‘sh emas → `TDLib` holati chalg‘ituvchi** | Jonli screenshot `01`, `11`: `TDLib worker: signal hali kelmagan` (`application.yml:124` default bo‘sh, compose default bo‘sh → `.env` dan kelmoqda) | `TDLIB_ENABLED=false` bo‘lsa ham bot worker signal kutayotgandek ko‘rsatadi. |
| **OPS-02** | **Backup tekshiruvida V18 jadvallari yo‘q va restore sinovi qilinmagan** | `backup-postgres.sh:39` faqat `members, admin_alerts, evidence, admin_audit_log, flyway_schema_history` ni tekshiradi (`monitored_chats`, `client_chat_roles`, `member_notes` yo‘q) | Buzilgan dump ehtimoli to‘liq yopilmagan. |
| **OPS-03** | **Alertlar hozircha faqat `OWNER` ga ketmoqda** | VPS DB: `TOSHKENT POP CHUST OLMOS` `alert_chat_id = 5841275815` (`@Shuhrat_373` = `895797447` emas) | Mijoz o‘z guruhi ogohlantirishlarini to‘g‘ridan-to‘g‘ri ololmayapti. |

### MEDIUM — rejalashtirilgan yaxshilashlar

| ID | Muammo | Dalil / Joylashuv | Ta’siri |
| :--- | :--- | :--- | :--- |
| **API-01** | **`AdminChatsController` mutatsiyalarida `Idempotency-Key` va `@Valid` yetishmaydi** | `AdminChatsController.java:100-175` (`PATCH /{chatId}`, `POST /approve`, `POST /reject`) | Qayta bosilganda takroriy so‘rov / audit dublikati xavfi; `title` da `@Size` yo‘q. |
| **API-02** | **Ko‘p guruhli mijozda `GET /api/v1/external-sources` (`chatId` siz) faqat 1-guruhni qaytaradi** | `AdminExternalSourcesController.java:74-80` | 2+ guruhli mijoz barcha manbalarini birdaniga ko‘ra olmaydi. |
| **API-03** | **CI `docker-compose.prod-lite.yml` ni tekshirmaydi** | `.github/workflows/ci.yml:40-54` faqat `docker-compose.yml` ni `config --quiet` qiladi | Lite compose sintaksis xatosi CI dan o‘tib ketishi mumkin. |
| **UI-01** | **Web Panel palitrasi `Navy Blue + Gold + White` emas** | `app.css:12-24,69-81,122-134` (`#0b111b` + `#2596ff` ko‘k aksent) | Talab qilingan premium brend palitrasiga moslashtirish kerak. |
| **UX-01** | **`ClientBotMenuService` da `Yordamchi kuzatuvchi (CLIENT_VIEWER)` qo‘shish tugmasi yo‘q** | Web API `POST /api/v1/chats/{chatId}/clients` bor, bot menyusida yo‘q | Mijoz bot ichidan turib o‘z yordamchisini qo‘sha olmaydi. |
| **UX-02** | **Obuna muddati tugashidan oldin avtomatik eslatma va `PAUSED`/read-only o‘tish yo‘q** | `client_chat_roles.expires_at` bor, lekin scheduler eslatmasi (`3 kun / 1 kun`) yo‘q | SaaS obunasini uzaytirish jarayoni qo‘lda qolmoqda. |
| **UX-03** | **`OWNER` `Sozlamalar` bo‘limi bot ichida faqat o‘qish uchun** | `AdminBotMenuService.java` (`buildSettingsView`) | Tezkor parametr sozlash uchun Web Panelga o‘tish shart. |
| **UX-04** | **`CLIENT_ADMIN` `Barcha a'zolar` da 100 dan oshganda keyset pagination tugmasi yo‘q** | `ClientBotMenuService.java` (`limit=100`, qolganlar uchun `Qidirish` ga yo‘naltiradi) | Katta guruhlarda 101-a'zoga tugma bilan o‘tib bo‘lmaydi (qidirish ishlaydi). |
| **OPS-04** | **`PREMIUM_CONTACT_USERNAME` VPS `.env` da o‘rnatilmagan** | VPS `.env` audit | `Bepul va Premium` oynasida to‘g‘ridan-to‘g‘ri **`Bog'lanish`** havola tugmasi ko‘rinmayapti. |
| **SEC-05** | **`Permissions-Policy` HTTP sarlavhasi qo‘shilmagan** | `SecurityConfig.java:50-65` | Qo‘shimcha brauzer xavfsizlik qatlami yetishmaydi. |

### LOW — qo‘shimcha takomillashtirishlar

| ID | Muammo | Tavsiya |
| :--- | :--- | :--- |
| **LOW-01** | `OWNER` `Guruhlar va Mijozlar` va `Mijozlar` ro‘yxatida ba’zi limitlar (`.limit(6)`) va qidiruv yo‘q | To‘liq sahifalash va mijoz qidiruvini qo‘shish |
| **LOW-02** | `ClientBotMenuService.java:1736` bannerda inglizcha `(` + `role.name()` + `)` (`CLIENT_ADMIN`/`CLIENT_VIEWER`) ko‘rinadi | Sinov bannerida ham sof o‘zbekcha yorliq ishlatish |
| **LOW-03** | `HikariCP` `connection-timeout` va `leak-detection-threshold` aniq sozlanmagan | `application.yml` da aniq chegaralarni belgilash |
| **LOW-04** | Haftalik avtomatik hisobot (PDF/CSV eksport) va guruh xavfsizligi umumiy bahosi yo‘q | Foydalanuvchi qiymatini oshirish uchun keyingi bosqichda qo‘shish |
| **LOW-05** | `README.md` / `docs/runbook.md` ni `e594c06` + `V20` + `prod-lite` holatiga to‘liq moslash | Hujjat va haqiqiy kod o‘rtasida tafovut qolmasin |

---

## 5. Xavfsizlik va Multi-Tenant izolyatsiyasi tahlili

### Kuchli tomonlar (tasdiqlangan)
- **Stateless JWT + HS256 + `iss = anti-userbot` tekshiruvi** (`SecurityConfig.java:132-139`).
- **Percent-encoding ga chidamli `InternalSecretAuthFilter`** (`MessageDigest.isEqual` constant-time, `UrlPathHelper` normalized path).
- **Least-privilege DB roli** (`anti_userbot_app`): `evidence` va `admin_audit_log` jadvallari append-only (`SELECT, INSERT` only), `DatabasePrivilegeVerifier` startda tekshiradi.
- **V18–V20 Multi-Tenant sxema:** `monitored_chat_id` FK, `ux_members_chat_telegram_user`, `ux_external_sources_tenant_chat`, `ux_client_chat_roles_chat_user`, `ux_client_chat_roles_chat_username`.
- **Real-time revocation:** `ChatAccessAuthorizationService` har bir API va Bot so‘rovida DB dan `ACTIVE` va `expires_at` ni tekshiradi (JWT muddati tugamagan bo‘lsa ham darhol `403`).
- **HMAC-imzoli Telegram callbacklar** (`<= 64` bayt, `MessageDigest.isEqual`).
- **Strict CSP & Zero `innerHTML`:** `script-src 'self'; style-src 'self'; img-src 'self' data:; frame-ancestors 'none'`.
- **PII redaksiya:** `RedactingLogJsonMembersCustomizer` va `PhoneNumberScanner` / AES-GCM + HMAC.
- **Telegram `LoginAttemptGuard` + `SlidingWindowRateLimiter`:** bruteforce va onboarding/lead spamga qarshi.

### Yopilishi kerak bo‘lgan nuqtalar
- `SEC-01` (HTTPS + UFW + `127.0.0.1:18080`), `SEC-02` (Bot Token rotation), `SEC-03` (`highestRole` fail-closed `"VIEWER"`), `SEC-04` (`global` external source faqat `OWNER`), `SEC-05` (`Permissions-Policy`), `API-01` (`Idempotency-Key` + `@Valid`), `API-02` (ko‘p guruhli `external-sources`), `OPS-02` (`backup` tekshiruv jadvallari + restore testi).

---

## 6. 100% O‘zbek tili — to‘liq almashtirish jadvali

Texnik so‘zlar **kod, DB, ichki log va texnik hujjatlarda** qolishi mumkin, lekin **barcha foydalanuvchi ko‘radigan UI matnlarida** quyidagicha almashtiriladi:

| Texnik / Inglizcha atama | Foydalanuvchiga ko‘rsatiladigan sof o‘zbekcha matn |
| :--- | :--- |
| `Userbot` / `Anti-Userbot` | Avtomatik boshqariladigan akkaunt / Himoya tizimi |
| `Multi-Tenant` | Bir nechta guruhni alohida boshqarish |
| `TDLib` / `TDLib Worker` | Tashqi manbalarni kuzatish xizmati |
| `Outbox` / `Telegram Outbox` | Yuborilishi kutilayotgan xabarlar |
| `SimHash` | Matn o‘xshashligi darajasi |
| `Rate Limit` | So‘rovlar soni cheklovi |
| `Webhook` / `POLLING` | Tezkor ulanish / Doimiy tekshiruv |
| `API` | Tizim aloqasi |
| `Session` / `JWT` / `Bearer JWT` | Kirish holati / Xavfsiz kirish kaliti |
| `Authentication` / `Authorization` | Kirishni tasdiqlash / Ruxsatni tekshirish |
| `Read-only` | Faqat ko‘rish |
| `Pending Approval` / `PENDING_APPROVAL` | Tasdiqlash kutilmoqda |
| `WAITING_ADMIN` | Admin huquqi kutilmoqda |
| `Active` / `ACTIVE` | Faol |
| `Paused` / `PAUSED` | Vaqtincha to‘xtatilgan |
| `Rejected` / `REJECTED` | Rad etilgan |
| `Critical` / `CRITICAL` / `CRIT` | Juda yuqori xavf |
| `High` / `HIGH` | Yuqori xavf |
| `Medium` / `MEDIUM` / `MED` | O‘rtacha xavf |
| `Low` / `LOW` | Past xavf |
| `BAN` / `UNBAN` | Bloklash / Blokdan ochish |
| `MUTE` / `UNMUTE` / `RESTRICTED` | Vaqtincha cheklash / Ruxsat berish / Cheklangan |
| `KICK` / `KICKED` | Guruhdan chiqarish / Chiqarib yuborilgan |
| `FP` / `FALSE_POSITIVE` | Noto‘g‘ri ogohlantirish |
| `Digest` | Kunlik hisobot |
| `REVOKE` | Ruxsatni bekor qilish |
| `OWNER` / `ADMIN` / `VIEWER` | Platforma egasi / Yordamchi boshqaruvchi / Kuzatuvchi |
| `CLIENT_ADMIN` / `CLIENT_VIEWER` | Guruh boshqaruvchisi / Guruh kuzatuvchisi |
| `Ban users` | A’zolarni bloklash huquqi |
| `Permission denied` | Sizda bu amalni bajarish uchun ruxsat yo‘q. Guruh boshqaruvchisiga murojaat qiling. |
| `Something went wrong` | Kechirasiz, so‘rovingizni bajarishda muammo yuz berdi. Birozdan keyin qayta urinib ko‘ring. |

> **Qoida:** Hamma joyda to‘g‘ri o‘zbek lotin harflari (`o‘`, `g‘`, `sh`, `ch`, tutuq belgisi `’`) izchil ishlatiladi.

---

## 7. Aniqlash mexanizmlari va Telegram API cheklovlari

| Signal | Aniqligi | False-positive xavfi | Tezligi | Telegram cheklovi |
| :--- | :---: | :---: | :---: | :--- |
| `A1` (tashqi sizish) | Juda yuqori | Juda past | Soniyalar | TDLib passiv akkaunt + manbaga kirish shart |
| `A2` (tezkor nusxa) | Juda yuqori | Juda past | Soniyalar | TDLib shart |
| `A3` (avtomatik nusxa) | Juda yuqori | Minimal | < 10 soniya | TDLib shart |
| `B1` (ommaviy kirish) | O‘rtacha | Past (`C` bilan) | Daqiqalar | Bot `chat_member` + admin huquqi shart |
| `B2` (ko‘p manbali) | Yuqori | Past | Daqiqalar | TDLib shart |
| `C1` (bio havola) | O‘rtacha | O‘rtacha (yakka `LOW`) | Darhol | Yopiq bio ko‘rinmasligi mumkin |
| `C2` (kuchsiz profil) | Past | Yuqori (yakka `LOW`) | Darhol | Profil rasmi yashirilgan bo‘lishi mumkin |

- **Ochiq cheklov:** Telegram Bot API guruhdagi xabarni kim *shaxsiy chatga* forward qilganini hech bir botga bermaydi. Tashqi tarqatishni faqat TDLib kuzatadigan ochiq/ulangan manbalarda ishonchli aniqlash mumkin.
- **Anti-false-positive kafolati:** `C1` yoki `C2` yakka o‘zi (yoki birgalikda `B` siz) **`LOW`** bo‘lib qoladi va hech qachon bloklashga asos bo‘lmaydi (`SignalAndRiskRulesTest.pureCSignalsNeverAlertAndStayLow`).

---

## 8. Test strategiyasi va qamrov bo‘shliqlari

- **Mavjud bazaviy ko‘rsatkich:** `core-app`: `490` unit/ArchUnit + `168` PostgreSQL/WireMock IT = **`658/658`** (`spotless:check` `289/289`); `monitor-worker`: `6` test fayli.
- **Qo‘shilishi kerak bo‘lgan yangi testlar:**
  1. **I18N regressiya testi:** barcha foydalanuvchi ko‘radigan Bot va Web Panel matnlarida taqiqlangan texnik/inglizcha so‘zlar (`userbot`, `TDLib`, `Outbox`, `SimHash`, `CRITICAL`, `PENDING_APPROVAL`, `Permission denied` va h.k.) yo‘qligini avtomatik tekshirish.
  2. **Fail-closed RBAC testlari:** bo‘sh/noma’lum `roles` claim kelganda barcha kontrollerlar `403` qaytarishi; oddiy `ADMIN` global manba yarata olmasligi.
  3. **Idempotency testlari:** `approve`, `reject`, `PATCH /chats/{chatId}` dublikat so‘rovlari xavfsiz ishlashi.
  4. **Ko‘p guruhli `CLIENT_ADMIN` testi:** 2+ guruhli mijozning `external-sources` va `dashboard` ma’lumotlari to‘g‘ri guruh bo‘yicha ajralishi.
  5. **Web Panel E2E (Playwright / brauzer):** desktop (`1440px`), planshet (`768px`), mobil (`390×844`), Dark/Light tema, Navy+Gold+White kontrasti, `0` CSP / `0` JS xato, `CLIENT_VIEWER` read-only va barcha bo‘sh/yuklanish/xato holatlari.
  6. **Backup & Restore sinovi:** alohida vaqtinchalik bazaga `restore-postgres.sh` bilan qayta tiklab, barcha 3 ta V18 jadval ham to‘liq tiklanishini tasdiqlash.

---

## 9. Resurslar va ishlash tezligi tahlili (VPS)

- `anti-userbot-core`: `246.2 MiB / 512 MiB` RAM (JPA/Hibernate olib tashlangani uchun `40.1 MB` slim JAR, `~16–20s` start).
- `anti-userbot-postgres`: `36.06 MiB / 512 MiB` RAM.
- Disk: `10G / 145G (7%)`, Docker `logging: driver: "none"`.
- `HikariCP`: `max=20, min-idle=5` (small VPS uchun yetarli; `connection-timeout` va `leak-detection-threshold` qo‘shiladi).
- **Optimallashtirish:** 100+ a’zoli guruhlar uchun `ClientBotMenuService.buildMembersView` ga haqiqiy keyset `nextCursor` tugmalari qo‘shilishi mumkin; `DataRetentionScheduler` tunlik tozalashni saqlaydi.

---

## 10. Infratuzilma va joylashtirish rejasi

1. **Token rotatsiyasi (`SEC-02`):** foydalanuvchi roziligi bilan `@BotFather` `/revoke` → VPS `.env` yangilash → `core-app` qayta ishga tushirish.
2. **HTTPS domen + Reverse Proxy + Webhook (`SEC-01`):**
   - DNS `A` yozuv → `164.68.100.190`.
   - `deploy/nginx/anti-userbot.conf` (yoki `Caddyfile`) bilan TLS 1.2/1.3 + HSTS + `/internal` va `/actuator` `404`.
   - `CORE_APP_BIND_IP=127.0.0.1`, `UFW` (`22`, `80`, `443` ochiq; `18080` tashqaridan yopiq).
   - `TELEGRAM_POLLING_ENABLED=false`, `TELEGRAM_WEBHOOK_PUBLIC_URL=https://<DOMEN>/telegram/webhook`, `ADMIN_PANEL_BASE_URL=https://<DOMEN>/admin`.
3. **TDLib Passiv Monitor (`DET-01` + `OPS-01`):**
   - Alohida passiv Telegram akkaunt bilan `TDLIB_API_ID`, `TDLIB_API_HASH`, `TDLIB_PHONE_NUMBER` sozlash va `docker-compose.prod-lite.yml --profile tdlib` ni yoqish.
   - Haqiqiy raqobatchi manbalarni ulab `A1/A2/A3/B2` ni jonli tekshirish.
4. **Contact & Alert routing (`OPS-03`, `OPS-04`):**
   - `.env` ga `PREMIUM_CONTACT_USERNAME=<username>` qo‘shish.
   - `TOSHKENT POP CHUST OLMOS` `alert_chat_id` ni kelishgan holda mijoz chatiga/umumiy admin guruhga yo‘naltirish.
5. **Backup & Restore (`OPS-02`):** `backup-postgres.sh` ga V18 jadvallarini qo‘shish va vaqtinchalik bazaga tiklab sinash.
6. **SSH Hardening:** SSH kalit tasdiqlangach parolli kirishni o‘chirish.

---

## 11. 12 bosqichli amalga oshirish rejasi va qabul qilish mezonlari

| Bosqich | Nima qilinadi | Ustuvorlik | Qabul qilish mezoni |
| :---: | :--- | :---: | :--- |
| **1** | To‘liq audit (bajarildi) | — | Barcha modullar, API, UI, DB, VPS tekshirilgan |
| **2** | Arxitektura va reja (`PRODUCTION_PERFECTION_MASTER_PLAN.md`) | — | Ushbu hujjat tasdiqlangan |
| **3** | Xavfsizlik (`SEC-03`, `SEC-04`, `SEC-05`, `API-01`) | CRITICAL/HIGH | Fail-closed `"VIEWER"`, global manba faqat `OWNER`, `Idempotency-Key` + `@Valid`, `Permissions-Policy`, security testlar yashil |
| **4** | Multi-Tenant yakuniy mustahkamlash (`API-02`) | HIGH | 2+ guruhli mijoz manba/statistika/members izolyatsiyasi IT test bilan isbotlangan |
| **5** | Backend sifat (`GlobalExceptionHandler` o‘zbekcha, `HikariCP`, `OPS-01`, `backup` V18) | HIGH/MEDIUM | Barcha API xatolari o‘zbekcha; `backup-postgres.sh` barcha V18 jadvallarini tekshiradi |
| **6** | Telegram Bot barcha 5 rol UX (`UX-01`, `UX-02`, `UX-04`, `LOW-01`, `LOW-02`) | HIGH/MEDIUM | `CLIENT_VIEWER` qo‘shish, obuna muddati eslatmasi, 100+ pagination, `OWNER` mijoz qidiruv |
| **7** | **100% O‘zbek tili** (`I18N-01`, `I18N-02`, `I18N-03`) | HIGH | Barcha bot menyulari, alert formatterlar va Web Panelda 0 texnik/inglizcha so‘z (avto-test yashil) |
| **8** | **Web Admin Panel UI/UX** (`UI-01`, Navy Blue + Gold + White, Light/Dark, mobil) | MEDIUM | `0` `innerHTML`, `0` CDN, `0` CSP/JS xato, 390px/768px/1440px tekshirilgan |
| **9** | TDLib & tashqi manbalar (`DET-01`, `OPS-01`) | CRITICAL | `TDLIB_ENABLED=false` aniq ko‘rsatiladi; credentials berilganda `--profile tdlib` jonli ishlaydi |
| **10** | To‘liq testlash (Unit + IT + Security + I18N + E2E) | HIGH | `spotless:check` + `verify` + Web UI tekshiruv 100% yashil |
| **11** | Infratuzilma (`SEC-01`, `SEC-02`, `OPS-02`, `OPS-03`, `OPS-04`, `API-03`) | CRITICAL | CI lite compose tekshiradi; restore testi o‘tgan; HTTPS + UFW + Webhook tayyor |
| **12** | Yakuniy qabul va hujjatlar (`LOW-05`) | LOW | Barcha mezonlar dalillar bilan tasdiqlangan, `README`/`runbook` yangilangan |

---

## 12. Kelajak uchun ixtiyoriy qo‘shimchalar (baholash)

| Taklif | Qiymati | Qaror |
| :--- | :---: | :--- |
| Mijoz uchun obuna muddati eslatmalari (3 kun / 1 kun) | Juda yuqori | Bosqich 6 ga kiritildi |
| Guruh xavfsizligi umumiy bahosi (`0–100`) | Yuqori | Tavsiya etiladi (keyingi to‘lqin) |
| Oylik/haftalik hisobotni CSV/PDF yuklab olish | Yuqori | Keyingi to‘lqin (talab bo‘yicha) |
| Bir nechta guruhni yagona oynada jamlash | O‘rtacha | Hozirgi guruh almashtirgich yetarli |
| Alohida yordamchi rol matritsasi (nozik ruxsatlar) | Past | Hozircha `Boshqaruvchi` + `Kuzatuvchi` yetarli |

---

## 13. Keyingi qadam (ruxsat kutish)

**Ushbu bosqichda hech qanday dastur kodi, konfiguratsiya yoki server o‘zgartirilmadi.**

Amalga oshirishni boshlash uchun tasdiqlang:
1. Rejadagi **3–8-bosqichlar** (kod, xavfsizlik, 100% o‘zbek tili, bot UX, Navy+Gold+White Web Panel, testlar) ni darhol bajarishga ruxsat berasizmi?
2. Infratuzilma bosqichi uchun sizdan quyidagi 3 ta ma’lumot kerak bo‘ladi (xohlasangiz keyinroq berishingiz mumkin):
   - **Domen** (HTTPS + Webhook + `18080` portni yopish uchun);
   - **`PREMIUM_CONTACT_USERNAME`** (`Bog‘lanish` tugmasi uchun);
   - **Passiv TDLib akkaunt** (`TDLIB_API_ID`, `TDLIB_API_HASH`, `TDLIB_PHONE_NUMBER` — `A1/A2/A3/B2` ni yoqish uchun).
