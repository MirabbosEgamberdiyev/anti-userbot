# Anti-Userbot Monitoring Bot (`CHUST TOSHKENT POP`)

Public Telegram supergroupda ("CHUST TOSHKENT POP", 104 000+ a'zo) **"odam bor"** taxi e'lonlarini boshqa guruh/kanallarga soniyalar ichida ko'chirib olayotgan avtomatlashtirilgan akkauntlarni (userbotlarni) yuqori aniqlikda aniqlovchi va adminga dalillar bilan xabar beruvchi **production-ready** monitoring tizimi.

> **Asosiy tamoyil:** Bot guruhga yozmaydi, xabar o'chirmaydi, oddiy foydalanuvchilarga xalaqit bermaydi va **hech qachon avtomatik ban qilmaydi** — ban faqat vakolatli admin **BAN** tugmasini bosgandan keyin idempotent tarzda bajariladi.

## Arxitektura

- **Maven multi-module (`Java 21` + `Spring Boot 4.1.x`):**
  - `core-app`: Modulli monolit (`monitoring`, `classification`, `externalsource`, `detection`, `alerting`, `moderation`, `admin`, `shared`). Har bir modul ichida qat'iy Clean Architecture (`domain` → `application` → `adapter.{in,out}`), ArchUnit testlari bilan tekshiriladi.
  - `monitor-worker`: `it.tdlight:tdlight-java` (TDLib) orqali tashqi public manbalarni faqat passiv o'qiydigan alohida jarayon.
- **PostgreSQL 16 + Flyway:** Yagona haqiqat manbai, UUIDv7 PK'lar, PII (telefon raqami) `AES-256-GCM` + `HMAC-SHA256` va matnda maskalash, append-only `evidence` va `admin_audit_log`, `FOR UPDATE SKIP LOCKED` transactional outbox.
- **Prometheus alertlari:** Alertmanager ularni core-app dan mustaqil ravishda Telegram admin chatiga yuboradi (runbook 4-bo'lim).
- **Observability:** `/actuator/health` (liveness, readiness, `monitorWorker`), `/actuator/prometheus`, Grafana dashboard (`deploy/grafana/dashboards/anti-userbot-overview.json`), JSON structured logs (`traceId`).

## Lokal ishga tushirish

1. `.env.example` dan `.env` yarating va barcha sirlarni to'ldiring (`TELEGRAM_BOT_TOKEN`, `TELEGRAM_WEBHOOK_SECRET_TOKEN`, kalitlar, `TDLIB_API_ID`, `TDLIB_API_HASH`).
2. Konteynerlarni ko'taring (`.env` repo ildizida, compose esa `deploy/` da, shuning uchun `--env-file` shart):
   ```bash
   cd deploy
   docker compose --env-file ../.env up -d --build
   docker compose --env-file ../.env ps   # hammasi (healthy) bo'lishi kerak
   ```
3. Manzillar (hammasi faqat `127.0.0.1` ga ochiladi; serverda SSH tunnel yoki reverse proxy orqali):
   - Admin panel, webhook va API: `http://127.0.0.1:${CORE_APP_PORT}/admin/`
   - Health / metrics: konteyner ichidagi `8090` management porti (hostga ochilmaydi): `docker exec anti-userbot-core curl -s localhost:8090/actuator/health/readiness`
   - OpenAPI / Swagger UI: standart o'chiq; faqat lokal ishlab chiqishda `OPENAPI_ENABLED=true`
   - Prometheus: `http://127.0.0.1:${PROMETHEUS_PORT}`, Alertmanager: `http://127.0.0.1:${ALERTMANAGER_PORT}`, Grafana: `http://127.0.0.1:${GRAFANA_PORT}` (parol `GRAFANA_ADMIN_PASSWORD`)
4. Ommaviy HTTPS uchun `deploy/nginx/anti-userbot.conf` yoki `deploy/caddy/Caddyfile` (runbook 8-bo'lim).

## Testlar va Sifat Tekshiruvi

```bash
./mvnw spotless:check
./mvnw verify   # unit (surefire) + *IT / *E2ETest (failsafe, Docker/Testcontainers kerak)
```

Test qatlamlari:
- **Unit & Parameterized:** `ClassificationDomainTest`, `MessageClassifierParameterizedTest` (330+ lotin/kirill misol, >= 95% aniqlik), `SignalAndRiskRulesTest`, `HmacCallbackTokenServiceTest`.
- **Architecture:** `ArchitectureTest` (qatlamlash, modul chegaralari, siklsiz DAG, nomlash qoidalari).
- **Contract:** `MemberRepositoryContractTest` (InMemory fake vs Testcontainers PostgreSQL).
- **Adapter (WireMock):** `TelegramAdaptersWireMockTest`, `CoreAppHttpClientWireMockTest`.
- **E2E Acceptance & Load:** `AcceptanceScenariosE2ETest` (1–13 ssenariylar), `AdminApiSecurityIT` (JWT rollari, Idempotency-Key, `If-Match`, ProblemDetail, audit jurnali), `AcceptanceLoadIT` (14-ssenariy: 5 000 xabar + 10 tashqi manba), `FullFlowIntegrationIT`, `ProductionHardeningIT`.
- **Xatti-harakat regressiyalari (PostgreSQL + WireMock):** `SourceLeakNoticeIT`, `GenericAdMatchIT`, `FalsePositiveDecisionIT`, `ManualUnbanIT`, `BanOutsideTransactionIT`, `AlertDeliveryIT`, `EvidenceAgingIT`, `ProfilePhotoSignalIT`, `BotTokenChangeIT`; worker tomonda `SourceChatOpenerTest`.
- **Deploy konfiguratsiyasi:** `DeployConfigTest` (alertlar yo'li, worker konteyneri oladigan o'zgaruvchilar).
- **PostgreSQL:** `QueryPlanVerificationIT` (120k+ qatorda `EXPLAIN ANALYZE`: katta jadvallarda Seq Scan yo'q), `AppendOnlyPrivilegeIT`, `RuntimeRolePrivilegesIT` (ilova owner emas, alohida runtime rol bilan ishlaganda huquqlar).
- **Observability va xavfsizlik:** `MetricsContractIT` (alerts.yml va Grafana dashboard ifodalaridagi har bir metrika eksport qilinadi; outbox gauge'lari haqiqiy qiymat beradi), `LogRedactionTest` (token/telefon/JWT logga chiqmaydi), `TelegramTextLimitsTest` (4096 belgi chegarasi).

## Hujjatlar

- Arxitektura qarorlari: [`docs/adr/`](docs/adr/)
- Operatsion qo'llanma: [`docs/runbook.md`](docs/runbook.md)
