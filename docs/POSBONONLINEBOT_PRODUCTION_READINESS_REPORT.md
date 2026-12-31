# PosbonOnlineBot (`anti-userbot`) — Production Readiness & Full Security Audit Report

**Audit date:** 2026-12-31  
**Baseline commit:** `3d0b73e` (`main` / `master`)  
**Actual repository path:** `D:\My-project\01-active-products\anti-userbot` *(Note: the prompt mentioned `D:\My-project\PosbonOnlineBot`, which does not exist on disk; all verification was performed on the real repository path above.)*  
**Status legend:** `VERIFIED` · `FIXED` · `NOT VERIFIED` · `BLOCKED` · `NOT APPLICABLE`

---

## 1. Project Baseline

| Component | Verified Value | Status |
|---|---|---|
| Java / JDK | OpenJDK Temurin `21.0.13.1+2-LTS` | `VERIFIED` |
| Framework | Spring Boot `4.1.4`, Spring JDBC (zero JPA/Hibernate) | `VERIFIED` |
| Modules | `core-app` (260 main / 59 test Java), `monitor-worker` (13 main Java), `deploy/`, `docs/` | `VERIFIED` |
| Database / Migrations | PostgreSQL 16, Flyway `V1`–`V22` (22 immutable migrations) | `VERIFIED` |
| Web Admin Panel | 6 local static files (`index.html`, `app.css`, `app.js`, `i18n.js`, `charts.js`, `favicon.svg`), 0 CDN | `VERIFIED` |
| Production deploy of new fixes | Not executed in this audit (explicitly gated by user approval per Section 27) | `BLOCKED` (awaiting deploy approval) |

---

## 2. Repository Audit Results (`VERIFIED`)

- **Git baseline:** Clean working tree on `main` (`3d0b73e`) prior to audit fixes; `master` points to `3d0b73e`. No destructive git commands executed.
- **Discrepancy noted:** Prompt referenced `D:\My-project\PosbonOnlineBot`; real repository resides at `D:\My-project\01-active-products\anti-userbot`.
- **Code formatting:** Spotless (`google-java-format`) clean across `319/319` `core-app` files and all `monitor-worker` files (`spotless:check` PASS).

---

## 3. Architecture Audit (`VERIFIED`)

- **Hexagonal / Clean Architecture:** `core-app` is partitioned into 8 packages (`shared`, `monitoring`, `classification`, `externalsource`, `detection`, `alerting`, `moderation`, `admin`).
- **ArchUnit (`ArchitectureTest`):** Passed inside Surefire (`502/502`). Domain classes remain free of Spring/JPA/Jackson/JDBC framework coupling; module DAG is acyclic.
- **Spring JDBC only:** `AdminAuthAndDashboardIT.runsOnPureSpringJdbcWithoutJpaOrHibernateBeans` confirms zero `entityManagerFactory` or `jpaMappingContext` beans exist.

---

## 4. Telegram Bot Functional Audit (`VERIFIED` + `FIXED`)

- **5 roles verified:** `OWNER`, `ADMIN`, `CLIENT_ADMIN`, `CLIENT_VIEWER`, `PUBLIC`.
- **11 slash commands verified:** `/start`, `/group`, `/sources`, `/suspects`, `/stats`, `/digest`, `/whitelist`, `/tdlib`, `/web_login`, `/status`, `/help` (plus interactive inline button hub with `editMessageText`).
- **HMAC callbacks:** `HmacCallbackTokenService` signs v1 (`46` bytes) and v2 (`<= 64` bytes) tokens using `HmacSHA256` with constant-time `MessageDigest.isEqual` verification and `update_id` deduplication.
- **Critical safety fixes applied:**
  - `FIXED` **(P1):** `ClientBotMenuService` OWNER preview mode (`previewMode == true`) previously executed real moderation (`BAN`/`MUTE`/`KICK`/`WHITELIST`) and real external source mutations (`stog`/`sdelo`/`src:add`/`al`/`nt`). Now strictly read-only simulation in preview mode.
  - `FIXED` **(P1):** `AdminBotCommandService.rejectCommand` previously leaked the raw internal `adminChatId` to private chats. Removed from user-facing error text.
  - `FIXED` **(P1):** `ClientBotMenuService.runClientModeration` previously echoed raw `ex.getMessage()` to Telegram callback alerts. Replaced with safe localized message + sanitized server logging.

---

## 5. Web Admin Panel UI/UX Audit (`VERIFIED` + `FIXED`)

- **Architecture:** 6 local static assets (`index.html`, `app.css`, `app.js`, `i18n.js`, `charts.js`, `favicon.svg`), Navy Blue + Gold + White Light/Dark tokens, collapsible Sidebar (`256px`/`72px`) + Mobile drawer (`320px–1920px`), 4 real SVG charts.
- **Static security scan:** `node --check` exit `0` on `i18n.js`, `charts.js`, `app.js`; `0` XSS sinks (`innerHTML`/`eval`/`document.write`), `0` inline `<script>`, `0` inline `style=`, `0` inline event handlers, `0` external CSS URLs.
- **Deep-link authorization fix:**
  - `FIXED` **(P2):** `app.js` `openLinkedMember()` now validates `#/chats/<chatId>/members/<telegramUserId>` against the authenticated user's accessible `state.chats` and displays a localized unauthorized error + clears the hash if `<chatId>` is outside the user's tenant scope.
- **Live authenticated browser walkthrough:** Pre-login UI (`UZ`/`ЎЗ`/`RU`, Dark/Light, HTTP `200`, `0` console/CSP errors) `VERIFIED` earlier on VPS; authenticated OWNER dashboard live click-through in Telegram Web remains `BLOCKED` on signing into the OWNER account (`5841275815`) in the browser pane.

---

## 6. I18N Audit (`VERIFIED` + `FIXED`)

- **3 languages (`uzl`, `uzc`, `ru`):** Persisted in PostgreSQL `user_preferences` and synced across Telegram Bot (`🌐 Til` HMAC callback `'Y'`) and Web Panel (`GET/PUT /api/v1/preferences/language`).
- **Missing-key unit test:** `EnterprisePhase3To5UnitTest.everyCatalogKeyHasNonBlankTranslationsInAllThreeLanguages` and `UzbekCyrillicTransliterator` preservation tests (`PosbonOnlineBot`, `@handle`, `/cmd`, `https://`, `ID`, `OTP`, `2FA`) `VERIFIED`.
- **Web heading coverage:**
  - `FIXED` **(P2):** Added `data-i18n` attributes and `uzl`/`uzc`/`ru` keys for all main panel titles (`Barcha a’zolar`, `Shubhali a’zolar`, `Tashqi manbalar`, `O‘g‘irlanishga qarshi`, `So‘rovlar va Mijozlar`, `Sozlamalar`, `Audit jurnali`, `Amalni tasdiqlash`) and `deepLinkDenied` in `index.html` and `i18n.js`.

---

## 7. RBAC Matrix (`VERIFIED`)

| Endpoint Group | `OWNER` | `ADMIN` | `CLIENT_ADMIN` | `CLIENT_VIEWER` | `PUBLIC` | Enforcement |
|---|---|---|---|---|---|---|
| `POST /api/v1/auth/token` | Allow | Allow | Allow | Allow | Rate-limited | `SecurityConfig` + `429 Retry-After` |
| `POST /api/v1/auth/logout` | Allow | Allow | Allow | Allow | `401` | Server-side `jti` revocation (`204`) |
| `GET/PUT /api/v1/preferences/language` | Allow | Allow | Allow | Allow | `401` | Authenticated JWT |
| `GET /api/v1/audit-log/**` | Allow | `403` | `403` | `403` | `401` | `hasRole("OWNER")` |
| `GET /api/v1/owner/cross-group-suspects` | Allow | `403` | `403` | `403` | `401` | `hasRole("OWNER")` + controller check |
| `POST /api/v1/chats/{id}/approve\|reject` | Allow | `403` | `403` | `403` | `401` | `requireOwner(jwt)` |
| `GET/PUT /api/v1/settings/detection` | R/W | R/W | `403` | `403` | `401` | `SecurityConfig` + `If-Match` |
| `GET /api/v1/chats/{id}/members/export` | Allow | Allow | Own chat | `403` | `401` | `SecurityConfig` + `requireWriteAccess` |
| `POST /api/v1/chats/{id}/members/*/decisions` | Allow | Allow | Own chat | `403` | `401` | `requireWriteAccess` + `Idempotency-Key` |
| `GET /api/v1/chats/{id}/members` | Allow | Allow | Own chat | Own chat | `401` | `requireReadAccess` |
| `GET/POST/PATCH/DELETE /api/v1/external-sources` | R/W | R/W | Own chat R/W | Read only (`403` W) | `401` | `enforceSourceWriteOwnership` + `If-Match` |

---

## 8. Multi-Tenant Isolation Results (`VERIFIED` + `FIXED`)

- Backend resolves tenant access from the authenticated JWT principal + PostgreSQL `client_chat_roles`, never trusting a raw client-supplied `chatId` without `ChatAccessAuthorizationService.requireReadAccess` / `requireWriteAccess`.
- Cross-tenant read/write/export/analytics/anti-scraper attempts return `403 Forbidden` (verified by `MultiTenantPlatformIT`, `AntiScraperDefenseIT`, `EnterprisePlatformV22IT`).
- `FIXED` **(P1):** `AdminSuspiciousMembersController.applyDecision` now scopes `Idempotency-Key` by `scopedChat` (`?chatId=...`) so keys cannot collide or replay across different monitored chats.

---

## 9. Detection Engine Audit (`VERIFIED`)

- Signals `A1` (`SimHash64` + encrypted phone HMAC), `A2` (24h fast-copy count), `A3` (deterministic `AdCardParser` backlink + fast copy), `B1` (sliding join wave), `B2` (multi-source leak), `C1` (watchlist / bio / external link with Cyrillic-Latin & zero-width normalization), and `C2` (weak/new profile context only — never standalone BAN) are implemented and covered by unit + IT suites (`DetectionFlowIT`, `SourceLeakNoticeIT`, `LateGroupAdIT`, `EditedCopyIT`).
- Human-in-the-Loop invariant verified: detection produces risk assessments, evidence rows, and alerts only; zero automatic `BAN`/`MUTE`/`KICK`/delete/group-post paths exist.

---

## 10. Anti-Scraper Audit (`VERIFIED` + `FIXED`)

- `AdCardParser`, `WatchlistTextMatcher`, `canary_traps` (AES-256-GCM encrypted optional phone), `leak_suspect_correlations` (with explicit non-proof disclaimer), 9 global seed patterns, and OWNER-only cross-group silent intersection verified in `AntiScraperDefenseIT`.
- `FIXED` **(P1):** `AntiScraperController` now clamps `limit` (`1..200`), `minHits` (`1..50`), and caps `crossGroupSuspects` `chatIds` to `2..20` unique valid UUIDs (tested in `EnterprisePlatformV22IT.crossGroupSuspectsRejectsNonOwnerAndOverflowingChatIdLists`).

---

## 11. Moderation Security (`VERIFIED` + `FIXED`)

- All moderation actions (`BAN`, `UNBAN`, `MUTE`, `UNMUTE`, `KICK`, `WATCH`, `FALSE_POSITIVE`) require explicit human confirmation and `Idempotency-Key` on REST endpoints.
- `admin_audit_log` append-only enforcement verified at PostgreSQL role level (`AppendOnlyPrivilegeIT`).
- `FIXED` **(P1):** `ChatMembersController.applyBulkDecision` no longer exposes raw `ex.getMessage()` in per-item error responses; logs sanitized `LogSanitizer.describe(ex)` and returns a safe generic message.

---

## 12. API Audit (`VERIFIED`)

- All 14 controllers audited (`AdminAnalyticsAndReportsController`, `AdminAuthController`, `AdminChatsController`, `AdminDashboardController`, `AdminExternalSourcesController`, `AdminSettingsController`, `AdminStatsAndAuditController`, `AdminSuspiciousMembersController`, `AdminSystemOverviewController`, `AntiScraperController`, `ChatMembersController`, `InternalExternalMessageController`, `TelegramWebhookController`).
- `GlobalExceptionHandler` translates domain/validation/access/unhandled errors into RFC 9457 `ProblemDetail` with `traceId` and zero stack-trace/class-name leakage (`GlobalExceptionHandlerSafeMessageTest`).
- Optimistic locking (`ETag`/`If-Match`), `Idempotency-Key`, and `X-Internal-Secret` / `X-Telegram-Bot-Api-Secret-Token` constant-time checks (`MessageDigest.isEqual`) verified.

---

## 13. Database Audit (`VERIFIED`)

- Flyway `V1`–`V22` immutable and intact; zero history rewrites.
- Least-privilege separation between `anti_userbot_owner` (migrations) and `anti_userbot_app` (runtime DML, append-only `admin_audit_log`, `SECURITY DEFINER` retention purge for expired evidence) verified via PostgreSQL Testcontainers ITs.
- `DataRetentionScheduler` purges expired transient rows, `revoked_jwt_tokens`, and stale `PENDING_APPROVAL` chats (`> 7 days`) while leaving `WAITING_ADMIN` chats and `admin_audit_log` intact.

---

## 14. Performance Results (`VERIFIED` + `FIXED`)

- `FIXED` **(P1):** Replaced the O(N) correlated subquery `(SELECT count(*) FROM group_messages gm WHERE gm.member_id = m.id)` in `AnalyticsPersistenceAdapter` CSV export with `COALESCE(m.message_count, 0)` (single scan using maintained counter) and implemented true JDBC row-by-row streaming (`streamMembersForExport` with `fetchSize = 500` + `16 KB` `BufferedOutputStream`), reducing CSV export heap overhead from O(25,000 rows) to O(1) inside the 512 MB container limit.
- Live VPS production `EXPLAIN (ANALYZE, BUFFERS)` against production tables was not run during this audit to avoid touching live DB without explicit permission (`NOT VERIFIED` on live prod dataset; indexes verified in `V1–V22`).

---

## 15. Security Findings & Remediation Log

| ID | Severity | Status | Issue | Root Cause & Impact | Files Changed | Fix & Test Verification |
|---|---|---|---|---|---|---|
| `AUD-01` | **P1 (High)** | `FIXED` | OWNER preview mode could execute real moderation & source deletion | `ClientBotMenuService` ran `moderationUseCase.execute` / `externalSourcesUseCase.remove` even when `previewMode == true` | `ClientBotMenuService.java`, `AdminBotCommandTest.java` | Blocked all mutating callbacks in `previewMode` with simulation notice; verified by `ownerPreviewModeBlocksRealModerationAndSourceMutations` (PASS) |
| `AUD-02` | **P1 (High)** | `FIXED` | Raw `adminChatId` disclosed in private chat rejection | `AdminBotCommandService.rejectCommand` concatenated `properties.telegram().adminChatId()` into Telegram reply | `AdminBotCommandService.java`, `AdminBotCommandTest.java` | Removed numeric `adminChatId` from user reply; verified by `configuredAdminOutsideAdminChatDoesNotLeakAdminChatId` (PASS) |
| `AUD-03` | **P1 (High)** | `FIXED` | Raw `ex.getMessage()` leaked in bulk moderation API & bot callback | Catch blocks returned `ex.getMessage()` directly to callers, risking internal detail disclosure | `ChatMembersController.java`, `ClientBotMenuService.java` | Logged via `LogSanitizer.describe(ex)` and returned safe Uzbek error message; full IT suite PASS |
| `AUD-04` | **P1 (High)** | `FIXED` | `Idempotency-Key` in suspicious-members decision lacked `chatId` scope | `AdminSuspiciousMembersController` reserved key using path without `scopedChat` | `AdminSuspiciousMembersController.java` | Included `?chatId=<scopedChat>` in idempotency reservation path; `WebPanelDecisionIT` PASS |
| `AUD-05` | **P1 (High)** | `FIXED` | Unbounded `chatIds` list and `limit`/`minHits` in Anti-Scraper API | `AntiScraperController` allowed unbounded UUID lists and query limits | `AntiScraperController.java`, `EnterprisePlatformV22IT.java` | Clamped `limit` (`1..200`), `minHits` (`1..50`), capped `chatIds` at `<= 20`; verified by `crossGroupSuspectsRejectsNonOwnerAndOverflowingChatIdLists` (PASS) |
| `AUD-06` | **P1 (Perf)** | `FIXED` | CSV export buffered 25k rows in heap + ran correlated subquery per member | `loadMembersForExport` materialized a `List` and counted `group_messages` per row | `AnalyticsQueryRepository.java`, `AnalyticsPersistenceAdapter.java`, `AnalyticsAndReportsService.java`, `ChatMembersController.java` | Switched to `COALESCE(m.message_count, 0)` + `fetchSize=500` streaming (`streamMembersForExport`); verified by `EnterprisePlatformV22IT.csvExportProtectsFormulaInjectionEnforcesRbacAndLogsAudit` (PASS) |
| `AUD-07` | **P2 (DR)** | `FIXED` | `backup-postgres.sh` TOC verification omitted V21/V22 tables | Backup check script predated V21–V22 | `deploy/scripts/backup-postgres.sh` | Added `canary_traps`, `scraper_watchlist_patterns`, `user_preferences`, `revoked_jwt_tokens` to TOC integrity check |
| `AUD-08` | **P2 (UX/I18N)** | `FIXED` | Foreign-chat deep-link fell back silently; several Web headings lacked `data-i18n` | `openLinkedMember()` did not reject unauthorized `chatId` hashes; static `<h2>` headers lacked `data-i18n` | `app.js`, `i18n.js`, `index.html` | Added explicit unauthorized check + hash cleanup in `openLinkedMember()` and full `uzl`/`uzc`/`ru` panel title keys; `node --check` + XSS/CSP scan PASS |

---

## 16. Test Execution Results (`VERIFIED`)

All test suites executed cleanly after all fixes:

| Suite | Command | Passed / Total | Failures / Errors | Status |
|---|---|---|---|---|
| `core-app` Spotless | `./mvnw spotless:check` | `319 / 319` files | `0` | `VERIFIED` |
| `core-app` Unit + ArchUnit | `./mvnw -pl core-app test` (Surefire) | **`502 / 502`** | `0 / 0` | `VERIFIED` |
| `core-app` PostgreSQL + WireMock ITs | `./mvnw -pl core-app verify` (Failsafe) | **`178 / 178`** | `0 / 0` | `VERIFIED` |
| `monitor-worker` Spotless + Unit | `./mvnw -pl monitor-worker spotless:check test` | **`25 / 25`** | `0 / 0` | `VERIFIED` |
| **Grand Total Automated Tests** | Multi-module Maven | **`705 / 705`** | **`0 / 0`** | **`VERIFIED`** |
| Frontend JS / XSS / CSP | `node --check` + static grep | `3/3 JS`, `0` XSS, `0` inline | `0` | `VERIFIED` |

### JaCoCo Coverage (`core-app`, 412 classes analyzed)
- **Instruction:** `48,955 / 67,341` (**72.70%**)
- **Line:** `10,475 / 14,682` (**71.35%**)
- **Branch:** `3,436 / 6,580` (**52.22%**)
- **Method:** `1,590 / 1,899` (**83.73%**)
- **Class:** `379 / 412` (**91.99%**)

---

## 17. Fixed Issues Summary

All 8 issues (`AUD-01` through `AUD-08`) identified during Phases 1–5 have been fixed in source code and verified with automated tests (`705 / 705` PASS). No working business logic was removed or weakened.

---

## 18. Remaining Limitations (`NOT VERIFIED` / Architectural Notes)

1. **Telegram Outbox Delivery Semantics:** Delivery to Telegram Bot API is **at-least-once** with idempotency tracking (`outbox_tasks` + `sentParts` + `telegram_message_id`); true `exactly-once` is impossible across external HTTP network boundaries.
2. **Callback Token Expiration (`HmacCallbackTokenService`):** Alert callbacks (`v1`) are bound to `admin_alerts.id` (which has `window_expires_at` and terminal resolution status), while menu navigation callbacks (`v2`) are stateless HMAC-signed tokens without an embedded timestamp. Replay protection relies on `update_id` deduplication plus real-time PostgreSQL authorization checks on every callback.
3. **Branch Coverage (52.22%):** Core security, RBAC, crypto, detection, and moderation flows are well tested, while large Telegram Bot UI formatting branches in `AdminBotMenuService` and `ClientBotMenuService` account for most uncovered branches.

---

## 19. Blocked Items (`BLOCKED` — External User Action or Explicit Approval Required)

1. **Production VPS Deploy of `AUD-01`–`AUD-08`:** Blocked by Section 27 (*no unauthorized production deploy*). Ready to commit, push, and deploy to `164.68.100.190` (`/opt/anti-userbot`) immediately upon explicit user approval.
2. **HTTPS Domain + TLS + Webhook + Firewall (`SEC-01`):** Requires a user-owned domain pointed to `164.68.100.190` to activate `deploy/nginx/anti-userbot.conf` TLS 1.2/1.3, switch `TELEGRAM_POLLING_ENABLED=false`, set `ADMIN_PANEL_BASE_URL=https://<domain>/admin`, bind `CORE_APP_BIND_IP=127.0.0.1`, and restrict UFW to `22/80/443`.
3. **VPS Root Credential Rotation & SSH Key-Only (`SEC-02`):** Requires user SSH public key installation and root password rotation (plus optional BotFather `/revoke`).
4. **Passive TDLib Account Activation (`DET-01`):** Requires dedicated passive Telegram account credentials (`TDLIB_API_ID`, `TDLIB_API_HASH`, `TDLIB_PHONE_NUMBER`) to start `monitor-worker` via `--profile tdlib`.
5. **Live Authenticated Browser Walkthrough (OWNER Dashboard & Bot Hub):** Blocked because Telegram Web in the browser pane is signed into a non-OWNER account (`5400866370` instead of `5841275815`).

---

## 20. Production Readiness Assessment

- **Application Codebase & Security Posture:** **PRODUCTION READY (`VERIFIED` + `FIXED`)** — `705 / 705` automated tests passing across `core-app` and `monitor-worker`, Clean Architecture & ArchUnit clean, strict Human-in-the-Loop & Multi-Tenant isolation enforced at backend + DB layers, O(1) streaming CSV export, zero XSS/CSP violations, and all 8 audit findings (`AUD-01`–`AUD-08`) resolved.
- **Full Production Go-Live Verdict:** **CONDITIONALLY READY** — pending (a) user approval to commit/push and deploy the `AUD-01`–`AUD-08` hardening release to VPS `164.68.100.190`, and (b) completion of the user-owned infrastructure items (`SEC-01` HTTPS domain/UFW, `SEC-02` SSH key-only rotation, and optional `DET-01` passive TDLib credentials).
