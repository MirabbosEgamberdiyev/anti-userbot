# PosbonOnline — Phase 1 & Phase 2 Complete Audit & Redesign Blueprint

**Baseline Commit:** `b8364e3` (`main` / `master` / `fix/audit-findings`)  
**Scope:** Complete Product Redesign of Telegram Bot (`@PosbonOnlineBot`), Enterprise Web Admin Panel, Multilingual Engine (`uzl` / `uzc` / `ru`), Real-Data Analytics Backend, and Security Hardening.  
**Rule Check:** This Phase 1–2 document was produced strictly read-only before any production code changes.

---

## 1. Repository & Stack Inventory (Verified against `b8364e3`)

| Layer | Verified Implementation |
|---|---|
| **Backend** | Java 21, Spring Boot 4.1.4, **Spring JDBC (`JdbcTemplate`) only** (zero JPA/Hibernate), 8 modular Clean Architecture slices (`admin`: 56, `alerting`: 20, `classification`: 20, `detection`: 23, `externalsource`: 29, `moderation`: 26, `monitoring`: 52, `shared`: 21 = **247 Java files**), `ArchitectureTest` (7 ArchUnit rules) |
| **Passive Worker** | `monitor-worker` (13 Java files, `PassiveTdlibGuard` allowlist of 6 read-only TDLib calls; currently `TDLIB_ENABLED=false` on VPS) |
| **Database** | PostgreSQL 16 + Flyway **V1–V21** (`21` migrations), least-privilege `anti_userbot_app`, append-only `evidence` & `admin_audit_log`, `DatabasePrivilegeVerifier` |
| **Web Admin Panel** | Vanilla static SPA served from `core-app/src/main/resources/static/admin/` (`index.html` 49 KB, `app.css` 38.7 KB, `app.js` 141 KB, `favicon.svg` 4 KB) under strict CSP (`script-src 'self'; style-src 'self'; img-src 'self' data:`), **0 `innerHTML`**, **0 external CDN** |
| **Security** | HS256 JWT (`sessionStorage`), 10-char 5-min one-time login codes, brute-force `429 + Retry-After`, HMAC-signed callbacks (≤ 64 bytes), `Idempotency-Key`, `If-Match`/`ETag`, AES-256-GCM + HMAC-SHA256 phones, `Permissions-Policy`, `Referrer-Policy: no-referrer` |
| **Schedulers (5)** | `AlertOutboxScheduler` (1s poll + 20:00 Tashkent daily digest), `DataRetentionScheduler` (03:30 UTC), `RiskReassessmentScheduler` (04:00 UTC), `LateGroupAdScheduler` (15s), `WorkerHeartbeatCheckScheduler` (60s) |
| **REST API** | **12 controllers, 38 endpoints** across `/api/v1/{auth,chats,external-sources,settings,stats,audit-log,suspicious-members,system,owner}`, `/internal/v1/**`, `/telegram/webhook` |
| **Test Suite** | 57 test classes (`core-app`), **667+ passing tests** (Unit + ArchUnit + WireMock + PostgreSQL Testcontainers IT) |

---

## 2. 10-Point Functional Audit Matrix (Honest Reality Check)

Legend: ✅ Implemented & verified · ⚠️ Partial / gap · ❌ Missing

| Module / Feature | Exists | Backend | Bot / Web UI | API OK | RBAC | Tenant Scoped | Error Handling | Idempotent | Audit Log | Tested | Real Gap Identified |
|---|:---:|:---:|:---:|:---:|:---:|:---:|:---:|:---:|:---:|:---:|---|
| 1. Auth & 1-time code (`429 + Retry-After`) | ✅ | ✅ | ✅ / ✅ | ✅ | ✅ | N/A | ✅ | ✅ | ✅ | ✅ | Missing server-side `POST /api/v1/auth/logout` `jti` revocation for `OWNER`/`ADMIN` |
| 2. Role-specific Dashboards + Real Charts | ❌ | ⚠️ | ❌ / ❌ | ⚠️ | ⚠️ | ⚠️ | ⚠️ | N/A | N/A | ❌ | No Executive/Ops/Client dashboards, no SVG charts, no `/api/v1/stats/analytics` time-series API |
| 3. Enterprise Collapsible Sidebar + Header (`320–1920px`) | ❌ | N/A | N/A / ⚠️ | N/A | ⚠️ | N/A | ✅ | N/A | N/A | ❌ | Currently uses horizontal tab strip; no collapsible sidebar, global search, or mobile drawer nav |
| 4. Multilingual (`uzl` / `uzc` / `ru`) | ❌ | ❌ | ❌ / ❌ | ❌ | N/A | N/A | ⚠️ | N/A | N/A | ❌ | Hardcoded Uzbek Latin (`uzl`) only; 0 Cyrillic (`uzc`) / Russian (`ru`) support |
| 5. All Members Directory + Drawer + Bulk (≤ 50) | ✅ | ✅ | ✅ / ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | Missing authorized CSV export endpoint (`GET /api/v1/chats/{chatId}/members/export`) |
| 6. Suspicious Members & Signals (`A1–C2`) | ✅ | ✅ | ✅ / ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | `C2` stays `LOW`/no-alert (`SignalAndRiskRulesTest`); needs clearer FP vs confirmed visual badge in Web UI |
| 7. External Sources (`If-Match`/`ETag`) | ✅ | ✅ | ✅ / ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | Add search + status filter + last-activity column in Web UI |
| 8. Anti-Scraper Center (`AdCardParser`, Canary, Watchlist, Correlation, Cross-Group) | ✅ | ✅ | ✅ / ✅ | ✅ | ✅ | ✅ | ✅ | ⚠️ | ✅ | ✅ | Add `Idempotency-Key` support on `POST /canaries` & full Threat Intelligence card layout |
| 9. Daily Digest & Reports in Web Panel | ⚠️ | ✅ | ✅ / ❌ | ❌ | ⚠️ | ⚠️ | ⚠️ | N/A | N/A | ⚠️ | Exists in Telegram Bot only; missing `GET /api/v1/reports/digest` + dedicated Web view |
| 10. Pending Requests & Clients (`OWNER`) | ✅ | ✅ | ✅ / ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | Already real-time revoked (`ChatAccessAuthorizationService`); add subscription expiry badge/quick +30d in Web UI |
| 11. Settings (`If-Match`) & Audit Log (`OWNER`) | ✅ | ✅ | ✅ / ✅ | ✅ | ✅ | N/A | ✅ | ✅ | ✅ | ✅ | Append-only DB enforced (`AppendOnlyPrivilegeIT`); add clean diff/detail modal in Web UI |
| 12. TDLib 7-State Status Transparency | ⚠️ | ⚠️ | ⚠️ / ⚠️ | ⚠️ | ✅ | N/A | ✅ | N/A | ✅ | ✅ | `AdminSystemOverviewController` returns `"UNKNOWN"` when disabled instead of explicit 7-state (`DISABLED`/`DISCONNECTED`/`CONNECTING`/`AWAITING_OTP`/`AWAITING_2FA`/`CONNECTED`/`ERROR`) |

---

## 3. Phase 2 — Target Architecture & Design Decisions

### 3.1. Strict Invariants (Never Violated)
1. **Human-in-the-Loop:** Zero automatic `BAN`, `MUTE`, `KICK`, group posting, or message deleting.
2. **Clean Architecture & ArchUnit:** Domain pure Java; no `*Manager`/`*Helper`/`*Util`; zero module cycles; cross-module calls via `port.in` & domain events only.
3. **Strict Web Security:** Existing CSP unchanged (`script-src 'self'; style-src 'self'; img-src 'self' data:`), **0 `innerHTML`**, **0 inline JS/CSS**, **0 external CDNs** (charts rendered with pure crisp local inline SVG via `document.createElementNS`).
4. **Database Continuity:** Append-only Flyway **`V22__i18n_and_session_revocation.sql`** — zero destructive changes to `V1–V21` or live production data (`15,332+` members, `29,943+` evidence).

### 3.2. New Backend Capabilities (Phase 6)
1. **Migration `V22__i18n_and_session_revocation.sql`:**
   - `user_preferences (telegram_user_id BIGINT PRIMARY KEY, language_code TEXT CHECK IN ('uzl','uzc','ru'), updated_at TIMESTAMPTZ)`
   - `revoked_jwt_tokens (jti TEXT PRIMARY KEY, revoked_by_subject TEXT, expires_at TIMESTAMPTZ NOT NULL, revoked_at TIMESTAMPTZ NOT NULL DEFAULT now())` — cleaned up by `DataRetentionScheduler`.
   - Least-privilege grants to `${app_db_user}` and `anti_userbot_app`.
2. **Real-Data Analytics & Digest Endpoints (Zero Mock Data):**
   - `GET /api/v1/stats/analytics?chatId=&days=7|14|30` — real SQL aggregations:
     - Risk distribution (`CRITICAL`, `HIGH`, `MEDIUM`, `LOW`)
     - Daily time-series buckets (`day`, `alerts`, `bans`, `mutes`, `falsePositives`)
     - Moderation decision breakdown
     - Top external sources by `leak_matches` count
     - Recent moderation activity feed (last 10 real decisions)
   - `GET /api/v1/reports/digest?chatId=` — real 24h `MEDIUM`-risk digest + group summary (tenant-scoped).
   - `GET /api/v1/chats/{chatId}/members/export` — CSV export with formula-injection protection (`=`, `+`, `-`, `@` prefixed), strictly `OWNER`/`ADMIN`/`CLIENT_ADMIN` (`403` for `CLIENT_VIEWER`), recorded in `admin_audit_log`.
   - `POST /api/v1/auth/logout` — revokes current JWT `jti` immediately server-side (verified in custom JWT validator!) and writes `ADMIN_WEB_LOGOUT` to audit log.
3. **Explicit TDLib 7-State Status (`AdminSystemOverviewController`):**
   - Computes canonical `workerState`: `DISABLED` (when `monitorWorkerBaseUrl` is blank and no worker configured), `CONNECTED`, `AWAITING_OTP`, `AWAITING_2FA`, `CONNECTING`, `DISCONNECTED`, `ERROR`.

### 3.3. Web Admin Panel Redesign (Phases 3 & 4 — Modular Static Architecture)
Split the monolithic `141 KB` `app.js` cleanly into **local static modules** (all `'self'`, zero bundler/CDN required):
- `static/admin/i18n.js` — Full **`uzl` / `uzc` / `ru`** dictionary + `t(key, params)` + `applyDomTranslations()` + `setLang()` (`localStorage` persisted, synced with `<html lang>`).
- `static/admin/charts.js` — Pure DOM SVG chart builders (`renderDonutChart`, `renderBarTrendChart`, `renderHorizontalBars`) using `createElementNS` (zero `innerHTML`, responsive `viewBox`, Dark & Light Navy/Gold semantic colors, graceful empty states when counts are 0).
- `static/admin/app.css` — Enterprise **Navy Blue (`#071120`/`#0f2a52`) + Gold (`#d4af37`) + White** design system:
  - Collapsible left Sidebar (`256px` expanded / `72px` collapsed) + sticky Header + mobile slide-over Drawer (`320px–1920px`, zero horizontal overflow).
  - Role-aware sidebar sections:
    - **Overview:** `Dashboard` (Executive for `OWNER`, Operations for `ADMIN`, Group Command for `CLIENT_*`), `Statistika`, `Kunlik hisobot`
    - **Monitoring:** `Barcha a'zolar`, `Shubhali a'zolar`, `Tashqi manbalar`, `O‘g‘irlanishga qarshi`
    - **Platforma (`OWNER` / `ADMIN`):** `So'rovlar va Mijozlar` (`OWNER`), `Sozlamalar`, `Audit log` (`OWNER`)
  - Header controls: Brand logo, Tenant switcher, Global quick search (`/`), TDLib status pill, Theme toggle (`Dark/Light`), Language switcher (`UZ | ЎЗ | RU`), Session countdown + Logout button (calling `POST /api/v1/auth/logout`).
- `static/admin/app.js` — Cleanly wired to all new endpoints (`/stats/analytics`, `/reports/digest`, `/members/export`, `/auth/logout`), role-aware dashboards, live i18n re-rendering, and full state handling (`loading`, `empty`, `error`, `retry`, `conflict`, `expired`, `forbidden`).

### 3.4. Telegram Bot Multilingual & UX Upgrade (Phase 5)
- **`BotI18n` (`shared.domain.BotLanguage` + `admin.domain.BotTextCatalog`):**
  - Supports `uzl` (O‘zbek lotin — default), `uzc` (Ўзбек кирилл — deterministic Uzbek Latin→Cyrillic transliterator + curated overrides so 100% of bot menus, alerts, FAQs, and buttons render cleanly in `uzc` without missing keys!), and `ru` (professional Russian translations for all menus, buttons, FAQs, statuses, confirmations, and error messages!).
  - **`🌐 Til`** button available in all 5 roles (`PUBLIC`, `CLIENT_VIEWER`, `CLIENT_ADMIN`, `ADMIN`, `OWNER`), persisted per `telegram_user_id` in PostgreSQL (`user_preferences`).
  - Clear breadcrumb headers, explicit 7-state `TDLib` indicator, and preserved HMAC `<= 64`-byte callbacks.

---

## 4. Phased Execution Plan & Acceptance Criteria

| Phase | Deliverables | Verification Gate |
|---|---|---|
| **Phase 1–2** | Full repo audit + 10-point matrix + architecture blueprint (`this document`) | ✅ Complete (zero production code edited yet) |
| **Phase 3–6A** | `V22` migration (`user_preferences`, `revoked_jwt_tokens`), JWT `jti` revocation + `POST /api/v1/auth/logout`, `/api/v1/stats/analytics`, `/api/v1/reports/digest`, `/api/v1/chats/{chatId}/members/export`, explicit 7-state TDLib status | ArchUnit + new PostgreSQL/Security ITs pass |
| **Phase 4** | Web Panel Enterprise Redesign: collapsible Sidebar + Header + Mobile Drawer, Role-specific Dashboards, real SVG charts (`charts.js`), full `uzl`/`uzc`/`ru` (`i18n.js`), CSV export, Statistics & Digest pages | `node --check`, 0 `innerHTML`, 0 CDN, CSP clean |
| **Phase 5** | Telegram Bot `uzl`/`uzc`/`ru` language switcher persisted in PostgreSQL + breadcrumb UX + 7-state TDLib status across all 5 roles | Bot unit + IT tests across all 5 roles & 3 languages |
| **Phase 7** | Full `spotless:apply verify` (0 fail), Git push (`main`/`master`/`fix/audit-findings`), VPS deploy with `V22` backup→restore test, live browser responsive QA (`320px`, `390px`, `768px`, `1280px`, `1440px`) + Dark/Light + 3 languages + all 5 bot roles | 0 console/JS/CSP errors, 100% DoD met |
