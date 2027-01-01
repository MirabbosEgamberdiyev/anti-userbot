# PRODUCTION READINESS AUDIT (PRIORITY 11) — POSBONONLINEBOT

**Sana:** 2027-01-01 · **VPS:** `164.68.100.190` (`/opt/anti-userbot`) · **Baseline:** `2e95b9f`

---

## 1. Joriy Live Production Holati (Read-Only Tekshiruv)

| Komponent | Holat | Detallar |
|---|---|---|
| `anti-userbot-core` | **UP (healthy)** | `376MB` Alpine JRE image, `CPU 0.71%`, `RAM 282.7MiB / 512MiB`, `Log=none`, `readiness={"status":"UP"}` |
| `anti-userbot-postgres` | **UP (healthy)** | `postgres:16-alpine`, `CPU 0.14%`, `RAM 91.41MiB / 512MiB`, `Log=none`, Flyway `V23` |
| Server Disk | **HEALTHY** | `12G / 145G (8% band)` |
| PostgreSQL Backups | **VERIFIED** | `/opt/anti-userbot/deploy/backups/anti_userbot_20261231T041406Z.dump` (`pg_restore --list` V23 jadvallari bilan tekshirilgan) |
| Restore & Rollback | **READY** | `deploy/scripts/restore-postgres.sh`, Flyway `V1–V24` non-destructive (eski migratsiyalarga tegilmaydi) |

---

## 2. Tashqi Rekvizit Talab Qiluvchi Bandlar (`BLOCKED — External Dependency`)

| Band | Holat | Sabab |
|---|---|---|
| HTTPS Domen + TLS 1.3 + Webhook (`TELEGRAM_POLLING_ENABLED=false`) + UFW | **`BLOCKED` (domen kerak)** | Hozircha domen biriktirilmagan (IP `:18080` da ishlaydi). `deploy/caddy/Caddyfile` va `deploy/nginx/anti-userbot.conf` tayyor. |
| Passiv TDLib Worker (`TDLIB_ENABLED=true`, `--profile tdlib`) | **`BLOCKED` (TDLib API + alohida Telegram akkaunt kerak)** | `TDLIB_API_ID`, `TDLIB_API_HASH`, `TDLIB_PHONE_NUMBER` kiritilishi zarur. |
| Avtomatik to‘lov provayderi (Click/Payme/Stripe) | **`BLOCKED` (merchant shartnomasi kerak)** | Hozirgi V23 tizim halol manual `OWNER` tasdig‘i bilan ishlaydi. |
| Production deploy (V24) | **Tasdiq kutiladi** | Qoidaga ko‘ra (`Rule 16.20`) foydalanuvchi aniq tasdig‘isiz production serverga deploy qilinmaydi. |
