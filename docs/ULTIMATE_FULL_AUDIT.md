# POSBONONLINEBOT — ULTIMATE FULL AUDIT & PHASE 2 MASTER IMPROVEMENT PLAN

**Loyiha:** PosbonOnlineBot (`@PosbonOnlineBot`)  
**Repozitoriy:** `D:\My-project\01-active-products\anti-userbot`  
**Baseline commit:** `2e95b9f` (`main` / `master`)  
**Sana:** 2027-01-01  
**Metodologiya:** Real kod, PostgreSQL 16 live read-only `EXPLAIN (ANALYZE, BUFFERS)`, HTTP header tekshiruvi, ArchUnit, JUnit/Testcontainers bazaviy holati asosida (hech qanday taxminiy ma’lumotsiz).

---

## 1. Dastlabki Holat Inventarizatsiyasi (Baseline `2e95b9f`)

| Ko‘rsatkich | Real holat |
|---|---|
| Backend stek | Java 21, Spring Boot `4.1.4`, Spring JDBC (`JdbcTemplate`), Redis ishlatilmaydi (PostgreSQL 16 + in-memory rate-limiters) |
| Modullar | `core-app` (`273` main Java, `61` test Java, 8 ta Clean/Hexagonal paket) + `monitor-worker` (`13` main Java, `6` test Java) |
| Ma’lumotlar bazasi | PostgreSQL `16-alpine`, Flyway `V1`–`V23` (**33 ta jadval**), live VPS’da `16,833` a’zo, `1` faol guruh |
| REST / Internal / Webhook API | `15` controller, `68` endpoint |
| Web Admin Panel | `6` static fayl (`index.html` 65.5KB, `app.js` 166.7KB, `app.css` 49.6KB, `i18n.js` 22.7KB, `charts.js` 9.5KB, `favicon.svg` 4KB) — jami `314 KB` **siqilmagan (no gzip)** |
| Testlar | `711 / 711` PASS (`505` unit + `181` IT + `25` worker), JaCoCo Line `71.43%` |
| VPS konteynerlar (`164.68.100.190`) | `anti-userbot-core`: `CPU 0.71%`, `RAM 282.7MiB / 512MiB` · `anti-userbot-postgres`: `CPU 0.14%`, `RAM 91.41MiB / 512MiB` · Disk `12G / 145G (8%)` |

---

## 2. Phase 2 — Prioritized Master Improvement Plan (P0 → P3)

| ID | Prioritet | Yo‘nalish | Muammo | Yechim | Tekshiruv usuli |
|---|---|---|---|---|---|
| **`PERF-01`** | **P0** | Performance / Network | HTTP Gzip siqish o‘chirilgan; `app.js` `166.7 KB`, jami `314 KB` har safar `no-store` bilan qayta yuklanadi | `server.compression.enabled=true` (HTML/CSS/JS/SVG/JSON/CSV) + `/admin/**` statik resurslar uchun `Cache-Control: public, max-age=300, must-revalidate` (ETag) va `/api/**` uchun `no-store` saqlash | `curl -I -H 'Accept-Encoding: gzip'` + `PerformanceBenchmarkIT` |
| **`PERF-02`** | **P0** | Performance / DB | `computeChatMemberStats` 16,833 a’zo × 15,055 `risk_assessments` ni `Seq Scan + Hash Right Join` qiladi (**`70.5 ms`**, `850` buffer) har `listChatMembers` so‘rovida | `V24__performance_indexes.sql` partial covering indekslar + 3-table hash join o‘rniga 1 ta SQL ichida tezkor indekslangan scalar subqueries | `EXPLAIN ANALYZE` + `PerformanceBenchmarkIT` (oldin/keyin) |
| **`PERF-03`** | **P0** | Performance / DB | `ad_fingerprints` da **`2,979` Seq Scan** (`LateGroupAdScheduler` har 15s da `WHERE external_check_pending` skanerlaydi) | `V24`: partial index `ix_ad_fingerprints_pending_check ON ad_fingerprints (created_at) WHERE external_check_pending = true` | `EXPLAIN ANALYZE` + `QueryPlanVerificationIT` |
| **`PERF-04`** | **P0** | Performance / DB | `DetectionPersistenceAdapter.computeStats` & `computeStatsForChat` bitta KPI uchun **5 ta alohida SQL** (`AdminBotMenuService` hub’da 10 ta SQL!) | `FILTER (WHERE ...)` bilan 5 ta SQL ni **2 ta SQL** ga birlashtirish (`60%` kamroq round-trip) | `PerformanceBenchmarkIT` + barcha mavjud stats IT |
| **`PERF-05`** | **P0** | Performance / DB | `MonitoringPersistenceAdapter.upsertMember` har bir Telegram xabarida `SELECT` → `INSERT/UPDATE` → `SELECT` (3 round-trip) | `INSERT ... ON CONFLICT DO UPDATE ... RETURNING *` orqali post-upsert `SELECT` ni olib tashlash (**33% kamroq round-trip**) | `FullFlowIntegrationIT` + `PerformanceBenchmarkIT` |
| **`PERF-06`** | **P1** | Performance / DB | `listChatMembers` `ORDER BY last_seen_at DESC, id DESC` da `Incremental Sort` qiladi; `admin_alerts`, `moderation_decisions`, `evidence`, `members` composite indekslari yetishmaydi | `V24__performance_indexes.sql` bilan aniq composite/partial indekslar + HikariCP `keepalive-time` va `reWriteBatchedInserts=true` | `EXPLAIN ANALYZE` + `PerformanceBenchmarkIT` |
| **`PERF-07`** | **P1** | Performance / Frontend | `app.js`: (a) `loadMembers` da `AbortController` yo‘q (`if (state.membersLoading) return;` tezkor filtr bosishni tashlab yuboradi); (b) `renderMembersList` / `renderSuspectsList` `DocumentFragment` ishlatmaydi va har safar desktop+mobil ikkalasini birga quradi; (c) `suspectsSearch`/`sourcesSearch`/`auditSearch` debounce qilinmagan | `AbortController` bilan parallel/eski so‘rovlarni bekor qilish, `DocumentFragment` batching, 180ms search debounce, faqat kerakli elementlarni samarali yangilash | `node --check` + CSP/XSS tekshiruvi + manual/automated verify |
| **`UX-01`** | **P1** | UX / UI / I18N | `index.html` va `app.js` da ko‘plab tugmalar, filtr chiplari, jadval sarlavhalari, a’zo amallari (`BAN`/`UNBAN`/`MUTE`/`Tafsilot`), bo‘sh holatlar va xato tiklash matnlari `uzc`/`ru` ga tarjima qilinmagan | `i18n.js` lug‘atini 100% 3 tilga (`uzl`/`uzc`/`ru`) kengaytirish + `index.html`/`app.js` da `data-i18n` va `i18nT(...)` ga o‘tkazish | 3 til kalitlari paritet tekshiruvi (`node` script) |
| **`UX-02`** | **P1** | UX / Usability | A’zolar va shubhalilar jadvalida ustun bo‘yicha saralash (`Sort`) va xatolikdan tez tiklanish yo‘riqnomasi yetishmaydi | Jadval ustunlari bo‘yicha tezkor saralash (risk, xabarlar, oxirgi faollik) + aniq tiklanish (`Qayta urinish`) tugmalari | Frontend tekshiruvi |
| **`DET-01`** | **P1** | Detection Accuracy | `DetectionAccuracyBenchmarkTest` faqat `n=43` namunaga ega; Section 5.3 dagi 10 ta real senariy (jumladan bir xil telefondan foydalanadigan turli foydalanuvchilar, mustaqil bir xil e’lon joylovchilar, parafrazlangan nusxalar, jim foydalanuvchilar, `NEEDS_REVIEW` ishonch darajasi) to‘liq o‘lchanmagan | Benchmarkni **`n >= 120`** kengaytirilgan, barcha 10 ta kohortni qamrab oluvchi datasetga oshirish + `RiskDecisionEngine` da ishonch darajasi (`ConfidenceTier`: `DECISIVE`, `MODERATE`, `NEEDS_REVIEW`, `NONE`) qo‘shish | `DetectionAccuracyBenchmarkTest` + per-cohort confusion matrix |
| **`SEC-01`** | **P1** | Security / Quality | `PremiumAndFeedbackV23IT.java` da Jackson 3 deprecated `.asText()` ogohlantirishi; `SecurityConfig` statik resurslar uchun `Cache-Control` siyosati aniq ajratilmagan | Deprecated `.asText()` → `.asString()` tozalash; `/api/**` uchun qat’iy `no-store`, `/admin/**` statik fayllar uchun xavfsiz `ETag` + CSP saqlash; OWASP/security regression tekshiruvi | `./mvnw spotless:check verify` (0 deprecated warning in new tests) + `AdminApiSecurityIT` |
| **`OPS-01`** | **P2** | DevOps / Docs | VPS `164.68.100.190` da HTTPS domen + Webhook + TDLib worker tashqi rekvizit kutmoqda (`BLOCKED` — domen va passiv Telegram akkaunt foydalanuvchi tomonidan berilishi kerak) | Hujjatlarda aniq `BLOCKED` sifatida belgilash, `deploy/` backup/restore/rollback runbookni tekshirish va tasdiqsiz production deploy qilmaslik | `docs/PRODUCTION_READINESS.md` |

---

## 3. Bog‘langan Audit Hujjatlari
1. [PERFORMANCE_AUDIT.md](file:///D:/My-project/01-active-products/anti-userbot/docs/PERFORMANCE_AUDIT.md)
2. [UX_UI_AUDIT.md](file:///D:/My-project/01-active-products/anti-userbot/docs/UX_UI_AUDIT.md)
3. [USABILITY_AUDIT.md](file:///D:/My-project/01-active-products/anti-userbot/docs/USABILITY_AUDIT.md)
4. [SECURITY_AUDIT.md](file:///D:/My-project/01-active-products/anti-userbot/docs/SECURITY_AUDIT.md)
5. [DETECTION_ACCURACY_AUDIT.md](file:///D:/My-project/01-active-products/anti-userbot/docs/DETECTION_ACCURACY_AUDIT.md)
6. [PRODUCTION_READINESS.md](file:///D:/My-project/01-active-products/anti-userbot/docs/PRODUCTION_READINESS.md)
