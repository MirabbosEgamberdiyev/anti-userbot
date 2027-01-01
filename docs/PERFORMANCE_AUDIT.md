# PERFORMANCE AUDIT (PRIORITY 1) — POSBONONLINEBOT

**Sana:** 2027-01-01 · **Baseline:** `2e95b9f` · **Live VPS Read-Only Telemetry:** `164.68.100.190`

---

## 1. Real Baseline O‘lchovlari (Read-Only VPS & Kod Auditi)

### 1.1. Konteyner resurslari (`docker stats --no-stream`)
- `anti-userbot-core`: `CPU = 0.71%`, `MEM = 282.7 MiB / 512 MiB` (Java 21 + Virtual Threads + SerialGC)
- `anti-userbot-postgres`: `CPU = 0.14%`, `MEM = 91.41 MiB / 512 MiB`

### 1.2. HTTP Static & API Transfer (Live `curl -sI -H 'Accept-Encoding: gzip'`)
- `GET /admin/app.js`: `Content-Length: 166733`, **`Content-Encoding` YO‘Q** (siqilmagan!), `Cache-Control: no-cache, no-store, max-age=0, must-revalidate`.
- Web Panel umumiy 1-yuklanish hajmi: `index.html` (65.5 KB) + `app.js` (166.7 KB) + `app.css` (49.6 KB) + `i18n.js` (22.7 KB) + `charts.js` (9.5 KB) + `favicon.svg` (4.0 KB) = **`318 KB` siqilmagan** va har sahifa yangilanganda qayta yuklanadi (`no-store`).

### 1.3. PostgreSQL 16 Live `pg_stat_user_tables` va `EXPLAIN (ANALYZE, BUFFERS)`
Live bazada **`16,833`** a’zo va **`15,055`** `risk_assessments` yozuvi mavjud:

| Jadval | Live qatorlar | `seq_scan` | `idx_scan` | Hajm | Tahlil |
|---|---:|---:|---:|---:|---|
| `ad_fingerprints` | 177 | **2,979** | 10,995 | 264 KB | **`LateGroupAdScheduler` har 15s da `WHERE external_check_pending` bo‘yicha Seq Scan qilmoqda!** |
| `members` | 16,833 | 30 | 68,263 | 6.9 MB | `computeChatMemberStats` har sahifada barcha `16,833` qatorni skanerlaydi |
| `risk_assessments` | 15,055 (`is_current`) | 30 | 29,832 | 8.8 MB | `computeChatMemberStats` barcha `15,055` qatorni `Seq Scan + Hash Right Join` qiladi |
| `worker_heartbeats` | 0 | 3,458 | 0 | 24 KB | 0 qatorli kichik jadval (har 60s tekshiruv — zararsiz) |

**Live `EXPLAIN (ANALYZE, BUFFERS)` natijalari (`16,833` a’zo):**
1. `listChatMembers` pagination (`LIMIT 26`): **`1.104 ms`** (Planning `7.3 ms`, Buffers `98`), lekin `ix_members_chat_seen` da `id DESC` yo‘qligi sababli **`Incremental Sort`** bajarilmoqda.
2. `computeChatMemberStats` (har `listChatMembers` ichida chaqiriladi!): **`59.294 ms` execution + `11.161 ms` planning = `70.5 ms`**, **`850` buffers**, `Hash Right Join` (`1,290 kB` hash mem) — paginatsiyadan **54 baravar sekin!**

---

## 2. Aniqlangan Performance Muammolari

| ID | Modul | Muammo va Sabab | Risk | Prioritet | Yechim | Kutilayotgan natija |
|---|---|---|---|---|---|---|
| `PERF-01` | `core-app` (`application.yml`, `SecurityConfig`) | HTTP Gzip siqish o‘chirilgan; statik `/admin/*` fayllarga `no-store` qo‘yilgan | Mobil 3G/4G da sekin yuklanish, ortiqcha trafik | **P0** | `server.compression.enabled=true` + `/admin/**` statik resurslar uchun `ETag`/`Cache-Control: public, max-age=300, must-revalidate` | Transfer hajmi **~75–80% kamayadi** (`166KB → ~38KB`), qayta kirish `304` |
| `PERF-02` | `monitoring` (`MonitoringPersistenceAdapter.computeChatMemberStats`) | 16,833 `members` × 15,055 `risk_assessments` × `whitelist` 3-jadvalli Hash Right Join (`70.5 ms`) har so‘rovda | A’zolar ro‘yxati o‘sishi bilan sekinlashish | **P0** | 3-jadvalli join o‘rniga bitta SQL ichida indekslangan scalar subqueries + `V24` partial indekslar (`risk_assessments` faqat `MEDIUM/HIGH/CRITICAL`, `whitelist` faqat `active=true`) | `computeChatMemberStats` **`59 ms → < 6 ms`** (**~10x tezlashuv**) |
| `PERF-03` | `classification` (`AdFingerprintPersistenceAdapter`) | `findAwaitingExternalCheck` har 15s da `ad_fingerprints` ni `Seq Scan` qiladi (2,979 marta) | E’lonlar soni oshganda CPU/IO yuklamasi | **P0** | `V24`: partial index `ix_ad_fingerprints_pending_check ON ad_fingerprints (created_at) WHERE external_check_pending = true` | `0` Seq Scan, `< 0.2 ms` |
| `PERF-04` | `detection` (`DetectionPersistenceAdapter.computeStats*`) | 1 ta `DetectionStats` uchun **5 ta alohida SQL** (bot hub’da 10 ta SQL!) | Yuqori p95 latency, DB ulanish bandligi | **P0** | `FILTER (WHERE ...)` bilan 5 SQL ni **2 SQL** ga tushirish | **60% kamroq DB round-trip** |
| `PERF-05` | `monitoring` (`MonitoringPersistenceAdapter.upsertMember`) | Har kiruvchi Telegram xabarida `SELECT` + `INSERT/UPDATE` + `SELECT` (3 round-trip) | Yuqori xabar oqimida ortiqcha DB yuklama | **P0** | `INSERT ... ON CONFLICT DO UPDATE ... RETURNING *` | **33% kamroq DB round-trip** eng qaynoq yozish yo‘lida |
| `PERF-06` | `monitoring`/`detection`/`admin` (`V24` + `application.yml`) | `ix_members_chat_seen` da `id DESC` yo‘q (`Incremental Sort`); HikariCP `keepalive-time` va PG `reWriteBatchedInserts` sozlanmagan | Keraksiz sort va TCP uzilishlari | **P1** | `V24__performance_indexes.sql` (`members`, `risk_assessments`, `whitelist`, `admin_alerts`, `moderation_decisions`, `evidence`, `ad_fingerprints`) + HikariCP tuning | `Incremental Sort` yo‘qoladi, barqaror p95 |
| `PERF-07` | Web Panel (`app.js`) | `loadMembers` `AbortController` siz (`membersLoading` tezkor filtrni tashlab yuboradi); `DocumentFragment` ishlatilmaydi; `suspectsSearch`/`sourcesSearch`/`auditSearch` debounce qilinmagan | Tez klik/yozishda UI sekinlashishi va javob tushib qolishi | **P1** | `AbortController` + `DocumentFragment` batching + 180ms search debounce | Nol layout thrashing, 100% responsive filtr |
