# ADR-002: Persistence, PII Himoyasi va Idempotency Strategiyasi

- **Status:** Accepted
- **Date:** 2026-12-15

## Context
Webhook update'lari Telegram tomonidan qayta yuborilishi, adminlar bir vaqtda BAN tugmasini bosishi va telefon raqamlari (shaxsiy ma'lumot) bazada saqlanishi kerak. Audit va dalillar o'zgarmas bo'lishi shart.

## Decision
1. **PostgreSQL 16 + Flyway + Spring JDBC (`JdbcTemplate`):** Yagona haqiqat manbai. Barcha persistence adapterlar bevosita `spring-boot-starter-jdbc` (`JdbcTemplate`) bilan yozilgan; ortiqcha JPA/Hibernate qatlami ishlatilmaydi (JAR hajmi, start vaqti va RAM sarfi minimal bo'ladi). Testlarda H2 ishlatilmaydi — faqat Testcontainers PostgreSQL.
2. **Identifikatorlar va Vaqt:** Barcha jadval PK'lari Java ilovasida generatsiya qilinadigan `uuid` (UUIDv7 — vaqt bo'yicha tartiblangan); Telegram ID'lar `bigint`; vaqtlar `timestamptz` (UTC); statuslar `text + CHECK`.
3. **Telefon raqami maxfiyligi (PII):**
   - E.164 formatiga normallashtirilgan raqam `AES-256-GCM` bilan shifrlanib `ad_fingerprints.phone_encrypted` (`bytea`) da saqlanadi.
   - Tezkor qidiruv uchun `HMAC-SHA256` (`phone_hmac`, `bytea`) ustuni va `ix_ad_fingerprints_phone_hmac` indeksi ishlatiladi.
   - `group_messages.masked_text` va `external_messages.masked_text` ustunlarida telefon raqamlari maskalanadi (`+99890***4567`), shuning uchun shaxsiy raqamlar ochiq matnda saqlanmaydi va logga tushmaydi.
4. **Idempotency va Konkurentlik:**
   - `processed_updates` (`update_id` PK), `group_messages` (`(chat_id, message_id)`), `external_messages` (`(source_chat_id, message_id)`), `leak_matches` (`(external_message_id, group_message_id)`) — `INSERT ... ON CONFLICT DO NOTHING`.
   - `moderation_decisions` da faol BAN uchun partial UNIQUE (`WHERE is_active_ban = true`) — ikki admin bir vaqtda bossa ham bitta ban bajariladi.
   - `admin_alerts` da `(member_id, alert_window)` UNIQUE — 24 soatlik rolling oyna (`window_expires_at > now()`) ichida bitta xabar yaratiladi, keyingi dalillar mavjud xabarni tahrirlaydi.
5. **Append-only jadvallar:** `evidence` va `admin_audit_log` uchun ilova DB roliga `UPDATE` va `DELETE` huquqi berilmaydi; `JdbcTemplate` adapterlarida ham faqat `INSERT`/`SELECT` yozilgan.
6. **Crash recovery:** Admin xabari yuborish va tahrirlash `outbox_tasks` jadvali orqali `FOR UPDATE SKIP LOCKED` bilan bajariladi — ilova o'chib yonsa ham xabar yo'qolmaydi.

## Alternatives Considered
- Xabar matnini maskalamasdan saqlash: `AES-GCM` shifrlash ma'nosini yo'qotardi.
- Kalendar kuniga bog'langan `alert_window`: 23:55 va 00:05 da ikkita alohida admin xabariga olib kelardi.

## Consequences
- Har bir DB cheklovi takroriy ishlov va ruxsatsiz/ikki karra ban ehtimolini nolga tushiradi.
- Loglarda va DB matn ustunlarida telefon raqami ochiq saqlanmaydi.
