# SECURITY AUDIT (PRIORITY 6) — POSBONONLINEBOT

**Sana:** 2027-01-01 · **Baseline:** `2e95b9f`

---

## 1. 28-Bandli Xavfsizlik Tekshiruv Matritsasi

| Yo‘nalish | Holat | Real kod / test isboti |
|---|---|---|
| Authentication (JWT HS256 / OIDC) | **PASS** | `SecurityConfig.java`, `AdminAuthService.java`, 5 daqiqalik bir martalik kod, `429 Retry-After` |
| JWT Server-Side Revocation (`logout`) | **PASS** | `POST /api/v1/auth/logout` → `revoked_jwt_tokens` (V22), `EnterprisePlatformV22IT` |
| RBAC (5 rol, `OWNER` vs `ADMIN` ajratish) | **PASS** | `TELEGRAM_OWNER_USER_IDS`, `SecurityConfig`, `AdminApiSecurityIT`, `PremiumAndFeedbackV23IT` |
| Multi-Tenant Isolation (Backend + DB) | **PASS** | `ChatAccessAuthorizationService` real-time PostgreSQL tekshiruvi, `MultiTenantPlatformIT` |
| XSS & CSP | **PASS** | `default-src 'self'; script-src 'self'; style-src 'self'; frame-ancestors 'none'`; 0 `innerHTML`, 0 inline JS/CSS, 0 CDN |
| SQL Injection | **PASS** | 100% parametrlangan `JdbcTemplate` so‘rovlari |
| IDOR | **PASS** | Har bir `chatId`, `memberId`, `requestId`, `subscriptionId` so‘rovi autentifikatsiya qilingan principal bo‘yicha tekshiriladi |
| HMAC Callback Signatures (≤ 64B) | **PASS** | `HmacCallbackTokenServiceTest`, `AntiScraperDefenseIT`, `PremiumAndFeedbackV23IT` |
| Telegram Webhook & Internal Secret | **PASS** | `TelegramWebhookControllerTest`, `InternalSecretAuthFilterTest` |
| PII Protection (AES-GCM + HMAC + Log Redaction) | **PASS** | `PhoneNumberScannerTest`, `LogRedactionTest`, `RedactingLogJsonMembersCustomizer` |
| CSV Formula Injection Protection | **PASS** | `AnalyticsAndReportsService.escapeCsvCell` (`=,+,-,@` + control/whitespace), `EnterprisePlatformV22IT` |
| Least-Privilege & Append-Only DB | **PASS** | `DatabasePrivilegeVerifier`, `AppendOnlyPrivilegeIT`, `RuntimeRolePrivilegesIT` (`evidence`, `admin_audit_log`, `detection_feedback` UPDATE/DELETE rad etiladi) |
| Container Hardening | **PASS** | Non-root `appuser`, `cap_drop: [ALL]`, `no-new-privileges:true`, `mem_limit: 512m`, `pids_limit` |
| Actuator Isolation | **PASS** | `management.server.port: 8090` (tashqi `8080` portdan izolyatsiya qilingan) |

---

## 2. Aniqlangan Kichik / Infratuzilma Topilmalari

| ID | Prioritet | Muammo | Yechim |
|---|---|---|---|
| `SEC-01` | **P1** | Spring Security default `Cache-Control: no-store` barcha `/admin/*.js` va `/admin/*.css` fayllarga ham qo‘llanmoqda (tezlikka salbiy ta’sir); lekin `/api/**` da `no-store` saqlanishi shart | `WebMvcConfig` / `SecurityConfig` da `/admin/**` statik resurslar uchun xavfsiz `Cache-Control: public, max-age=300, must-revalidate` (ETag bilan), barcha `/api/**` javoblarida esa `no-store` saqlash |
| `SEC-02` | **P2** | `PremiumAndFeedbackV23IT.java` da Jackson 3 deprecated `.asText()` chaqiruvlari mavjud | `.asString()` ga o‘tkazib 0 deprecated compiler warning holatiga keltirish |
| `SEC-03` | **P2** | Live VPS `164.68.100.190` da domen ulanmagani uchun HTTPS/TLS va UFW 18080 yopish hali yoqilmagan (`BLOCKED` — domen kerak) | Domen ulanganda `deploy/caddy/Caddyfile` yoki `deploy/nginx/anti-userbot.conf` bilan TLS 1.3 + HSTS + `CORE_APP_BIND_IP=127.0.0.1` yoqiladi |
