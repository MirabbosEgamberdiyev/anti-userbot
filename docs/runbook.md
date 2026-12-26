# Operatsion Runbook (`anti-userbot`)

## 1. Bot tokenini almashtirish

1. `@BotFather` orqali `/revoke` buyrug'i bilan yangi token oling.
2. Secret manager / `.env` faylida `TELEGRAM_BOT_TOKEN` ni yangilang (hech qachon repoga commit qilmang).
3. `core-app` ni qayta ishga tushiring:
   ```bash
   cd deploy && docker compose --env-file ../.env up -d --no-deps core-app alertmanager
   ```
   (`alertmanager` alohida `ALERTMANAGER_TELEGRAM_BOT_TOKEN` ishlatmasa, u ham shu tokenni oladi.) Token boshqa botga tegishli bo'lsa, ilova buni bot ID sidan biladi va eski botning polling `offset` ini hamda ko'rilgan update'lar ro'yxatini o'zi tozalaydi. Eski bot yuborgan alertlarni yangi bot tahrirlay olmaydi, kerak bo'lganda ular yangi xabar bo'lib keladi.
4. Webhook ni yangi secret token va majburiy `allowed_updates` bilan ro'yxatdan o'tkazing:
   ```bash
   curl -X POST "https://api.telegram.org/bot${TELEGRAM_BOT_TOKEN}/setWebhook" \
     -H "Content-Type: application/json" \
     -d '{
       "url": "https://<YOUR_DOMAIN>/telegram/webhook",
       "secret_token": "'"${TELEGRAM_WEBHOOK_SECRET_TOKEN}"'",
       "allowed_updates": ["message","edited_message","chat_member","my_chat_member","chat_join_request","message_reaction","callback_query"]
     }'
   ```

## 2. `monitor-worker` akkaunti bloklanganda yoki sessiya uzilganda

Simptom: Admin chatga `"DIQQAT: Tashqi kuzatuv to'xtadi"` xabari keladi, `monitor_worker_up == 0`, `/actuator/health` da `monitorWorker` `UNKNOWN` holatda.
1. `core-app` guruh ichidagi monitoring va moderatsiyani to'xtatmasdan davom ettiradi.
2. `monitor-worker` loglarini tekshiring (`AUTH_REQUIRED` yoki flood/ban).
3. Agar akkaunt bloklangan bo'lsa:
   - Yangi zaxira monitor akkaunt tayyorlang (faqat passiv o'qish uchun, tashqi manbalarga yozmasin).
   - Eski TDLib sessiya volume ni tozalang, `TDLIB_PHONE_NUMBER` ni yangilang va birinchi interaktiv login (OTP + 2FA) dan o'ting.
   - `monitor-worker` ishga tushgach heartbeat avtomatik `UP` ga qaytadi va adminga tiklanish xabari boradi.

## 3. Xato BAN'ni qaytarish

- **24 soat ichida:** Admin chatdagi xabar ostidagi **"Bandan chiqarish"** tugmasini bosing. Bot `unbanChatMember(only_if_banned=true)` chaqiradi va xabarni tahrirlaydi.
- **24 soatdan keyin yoki Admin API orqali:**
  ```bash
  curl -X POST "https://<HOST>/api/v1/suspicious-members/<TELEGRAM_USER_ID>/decisions" \
    -H "Authorization: Bearer <ADMIN_JWT>" \
    -H "Idempotency-Key: $(uuidgen)" \
    -H "Content-Type: application/json" \
    -d '{"decision":"UNBAN","reason":"Admin verified mistake"}'
  ```
- **Telegram'ning o'zida qo'lda unban qilinsa:** bot buni a'zo qaytib qo'shilganda yoki yozganda biladi, qarorlar tarixiga `UNBAN` ("Telegram (qo'lda)") yozadi va keyin qayta ban qilish mumkin bo'ladi.
- Agar a'zo umuman userbot bo'lmasa, qo'shimcha ravishda `FALSE_POSITIVE` qarorini bering — akkaunt `whitelist` ga qo'shiladi.

## 4. Alertlarga javob berish tartibi

- **`HIGH` (1 marta A1):** Tashqi xabar havolasini oching, original e'lon va tashqi xabar vaqt farqini solishtiring. Haqiqiy userbot bo'lsa **BAN**, shubhali lekin noaniq bo'lsa **Kuzatishda qoldirish** (7 kun jim), oddiy yo'lovchi/haydovchi bo'lsa **Xato** bosing.
- **`CRITICAL` (2+ marta A1 yoki A3):** Bir nechta e'lon ko'chirilgan yoki guruh e'loni avtomatik (bir xil matn, juda tez) qayta joylangan — dalillarni ko'rib tezkor **BAN** qarorini qabul qiling.
- **"Xavf darajasi oshdi" / "Yopilgan alert qayta ochildi":** tahrirlangan alertga javob bo'lib keladigan qisqa xabar (Telegram tahrir haqida bildirishnoma bermaydi). Tugmalar asl alertda.
- **"DIQQAT: guruh e'loni tashqi manbaga ko'chirildi":** e'lon kanal nomidan yoki guruhda yo'q akkaunt orqali ko'chirilgan, shuning uchun BAN tugmasi yo'q. Bir manba haqida 24 soatda bitta xabar, tezkor nusxalash (A2) boshlansa yana bitta keladi.
- **"Xato" bosilgandan keyin** faqat shu qarordan keyingi yangi A1/A3 ogohlantiradi; eski dalillar hisobga olinmaydi.
- **Ban paytida core-app yiqilsa:** 2 daqiqadan keyin **BAN** ni qayta bosing, chala qolgan ban yakunlanadi. Undan oldin tugma "Allaqachon bajarilgan" deb javob beradi.
- **Ban Telegram tomonidan rad etilsa** (bot admin emas / huquq yo'q): tugma "Telegram xatosi" deb javob beradi, qaror yozilmaydi va alert ochiq qoladi. Bot huquqlarini tiklab, tugmani qayta bosing.
- **Prometheus alertlari qayerga keladi:** `alertmanager` konteyneri ularni to'g'ridan-to'g'ri Telegram'ga yozadi (core-app o'chiq bo'lsa ham). Manzil `.env` dagi `ALERTMANAGER_TELEGRAM_BOT_TOKEN` va `ALERTMANAGER_TELEGRAM_CHAT_ID`, bo'sh bo'lsa asosiy bot va admin chat. Asosiy bot tokeni bekor qilinsa ham alert kelishi uchun alohida bot tavsiya etiladi (uni admin chatga qo'shing). Sinash: `docker exec anti-userbot-alertmanager amtool alert add Sinov severity=warning --annotation=summary=Sinov --alertmanager.url=http://localhost:9093`, 30 soniya ichida xabar kelishi kerak.
- **`TelegramPollingErrors`:** core-app `api.telegram.org:443` ga chiqa olmayapti. Serverdan `curl -sS https://api.telegram.org` bilan tekshiring. Ilova HTTP(S) proxy ishlatmaydi: Telegram'ni bloklaydigan korporativ tarmoq yoki proxy orqasida bot ishlamaydi, shuning uchun to'g'ridan-to'g'ri chiqishi bor VPS kerak. Ulanish tiklanganda polling oxirgi saqlangan `offset` dan davom etadi (`bot_runtime_state`), yangilanishlar yo'qolmaydi (Telegram ularni 24 soat saqlaydi). Baza uzilganda ham update tashlab yuborilmaydi, baza qaytguncha qayta uriniladi; faqat buzuq update 5 urinishdan keyin tashlanadi.
- **`OutboxBacklogStale` (`outbox_oldest_pending_seconds > 600`):** Telegram'ga xabar ketmayapti (tarmoq, 401 token yoki bot admin chatdan chiqarilgan). `docker logs anti-userbot-core` da `telegram_api_errors_total` kodini ko'ring; ulanish, token yoki chat tuzatilgach outbox o'zi davom etadi: alertlar 401/403/404 da ham, uzoq davom etgan tarmoq/5xx uzilishida ham yo'qolmaydi, har 5 daqiqada qayta uriniladi. O'chirilgan alert xabari yangisi bilan almashtiriladi.
- **`TelegramRateLimitSpike`:** Outbox `retry_after` bo'yicha avtomatik qayta urinadi; agar 429 uzoq davom etsa `.env` dagi `TELEGRAM_MIN_SEND_INTERVAL_MS` ni oshiring (masalan, 1500 ms).

## 5. Pilot davrida `getChatMember` ni amaliy tekshirish

Deploydan so'ng test guruhida bot hech qachon ko'rmagan `user_id` bilan `getChatMember` chaqiruvi `400 user not found` qaytarishini va `telegram_api_errors_total{code="400"}` metrikasi ishlashini tasdiqlang (`ADR-005`).

## 6. Real Telegram & TDLib Pilot Tekshiruv Rejasi (Staging / Test Guruh)

1. **Test muhiti:** Asosiy 104 000+ a'zoli guruhdan oldin kamida 2 ta yopiq/ochiq test supergroup (`TEST_MAIN`, `TEST_EXTERNAL`) va yopiq admin chat (`TEST_ADMIN`) oching.
2. **Bot huquqlari:** Botni `TEST_MAIN` da faqat `can_restrict_members` va `can_delete_messages` (ixtiyoriy) huquqlari bilan admin qiling; admin tayinlash huquqini bermang.
3. **`setWebhook` va `allowed_updates`:** `getWebhookInfo` chaqiruvi orqali `allowed_updates` ichida `chat_member`, `my_chat_member`, `message_reaction`, `callback_query` mavjudligini va HTTPS TLS sertifikatini tasdiqlang.
4. **TDLib monitor-worker auth:** `TDLIB_ENABLED=true` bilan worker konteynerini ko'taring, OTP/2FA loginni bajaring, `monitor_worker_up == 1` va `/internal/v1/external-sources/active` ga `TEST_EXTERNAL` qo'shilgach `OpenChat`/`SearchPublicChat` xabarlarni o'qiyotganini tekshiring.
5. **Jonli E2E pilot sinovi:**
   - Test yo'lovchi `TEST_MAIN` ga `"Odam bor 2 kishi Chustdan Toshkentga"` yuborsin.
   - Boshqa test akkaunt 5 soniyadan keyin `TEST_EXTERNAL` ga nusxa ko'chirsin -> `TEST_ADMIN` chatiga HIGH ogohlantirish va havola kelishini tekshiring.
   - Admin **BAN** tugmasini bossin -> test akkaunt `TEST_MAIN` dan ban qilinishini va xabar tahrirlanishini, keyin **Bandan chiqarish** tugmasi bilan qayta ochilishini tasdiqlang.
   - 2 haftalik pilot davomida: admin `BAN` ulushi >= 90%, xato ban = 0.

## 7. Headless TDLib OTP / 2FA autentifikatsiya (Docker muhitida)

1. `.env` faylida `TDLIB_ENABLED=true`, `TDLIB_API_ID`, `TDLIB_API_HASH`, `TDLIB_PHONE_NUMBER` qiymatlarini kiriting (`MONITOR_WORKER_BASE_URL` compose ichida `http://monitor-worker:8081`; worker porti hostga ochilmaydi).
2. `docker compose --env-file ../.env up -d` bilan konteynerlarni ishga tushiring.
3. Worker Telegram'dan tasdiqlash kodini so'raganda admin chatga `AUTH_REQUIRED (WAIT_CODE)` xabari keladi.
4. Admin chatda `/tdlib_code 12345` yuboring (bot xabarni avtomatik o'chiradi va worker'ga uzatadi). Agar 2FA parol yoqilgan bo'lsa `/tdlib_password <parol>` yuboring. Kod yoki parol xato kiritilsa buyruqni qayta yuboring; `/tdlib_status` sababini ko'rsatadi. Muddati o'tgan kodda worker sessiyani o'zi qayta ochadi va Telegram yangi kod yuboradi.
   - "worker quyidagi tashqi manbalarni ocha olmayapti" xabari kelsa: manba ochilmagan yoki worker akkaunti undan chiqarilgan; yopiq manbaga worker akkauntini Telegram ilovasida qo'lda a'zo qiling (worker o'zi hech qayerga qo'shilmaydi); ochiq manbaning username'i o'zgargan bo'lsa uni `/add_source` bilan qayta qo'shing. Ayniqsa worker akkaunti almashtirilgandan keyin tekshiring.
5. Sessiya `tdlib_session` Docker volume'ida saqlanadi; keyingi restartlarda qayta login so'ramaydi.
6. Sessiya boshqa qurilmadan yopilsa (`AuthorizationStateClosed`) worker klientni avtomatik qayta quradi (15 s dan 10 daqiqagacha backoff) va admin chatga yana `WAIT_CODE` keladi. `FLOOD_WAIT` da worker `DEGRADED` holatga o'tadi va kutish tugagach o'zi `UP` ga qaytadi.
7. Core-app vaqtincha ishlamasa worker xabarlarni xotirada navbatda saqlaydi (10 000 tagacha) va to'xtatilganda `tdlib_session` ichidagi `relay-spool.jsonl` ga yozib, keyingi startda qayta yuboradi. Kuzatiladigan manbalar ro'yxati ham shu yerda (`active-sources.json`) saqlanadi, shuning uchun worker core-app'siz qayta ishga tushsa ham xabarlarni yig'averadi.

## 8. HTTPS Webhook + Reverse Proxy + Web Admin Panel

1. Production VPS'da domen DNS'ni serverga yo'naltiring va `deploy/caddy/Caddyfile` (yoki `deploy/nginx/anti-userbot.conf`) dan foydalaning (`/internal/*` va `/actuator/*` tashqariga yopilgan).
2. `.env` da `TELEGRAM_POLLING_ENABLED=false` va `TELEGRAM_WEBHOOK_PUBLIC_URL=https://<DOMEN>/telegram/webhook` kiriting — ilova ishga tushganda `/setWebhook` avtomatik registratsiya qilinadi.
3. Web Admin Dashboard (`https://<DOMEN>/admin`): Telegram admin chatda `/web_login` (yoki egasi uchun `/web_login owner`) buyrug'ini yuboring, olingan 1 martalik kodni `/admin` sahifasiga kiriting (5 daqiqa amal qiladi, 1 soatlik HS256 JWT beradi). Noto'g'ri kod 15 daqiqada 10 marta kiritilsa IP vaqtincha bloklanadi (HTTP 429).
4. Actuator (`/actuator/health`, `/actuator/prometheus`) alohida `8090` management portida ishlaydi va hostga ochilmaydi; Prometheus uni compose tarmog'i ichida o'qiydi. Grafana: `http://127.0.0.1:${GRAFANA_PORT}` (standart 3000, SSH tunnel orqali), parol `GRAFANA_ADMIN_PASSWORD`.

## 9. Admin audit jurnali

`admin_audit_log` append-only (runtime rolida UPDATE/DELETE/TRUNCATE huquqi yo'q, owner uchun esa trigger qo'yilgan). Unga quyidagilar yoziladi:

- moderatsiya qarorlari va soxta yoki ruxsatsiz tugma bosishlar (`INVALID_CALLBACK_SIGNATURE`, `UNAUTHORIZED_MODERATION_ATTEMPT`), whitelist;
- `SETTINGS_UPDATED`: aniqlash chegaralari, oldingi va yangi qiymatlari bilan;
- `EXTERNAL_SOURCE_ADDED`, `EXTERNAL_SOURCE_STATUS_CHANGED`, `EXTERNAL_SOURCE_REMOVED`;
- `ADMIN_WEB_LOGIN`: panelga muvaffaqiyatli kirish;
- `BOT_COMMAND`: `/add_source`, `/pause_source`, `/resume_source`, `/web_login`, `/tdlib_code`, `/tdlib_password`.

Login kodlari, TDLib OTP/2FA qiymatlari va tokenlar audit jurnaliga **yozilmaydi**. Jurnalni panelning "Audit log" bo'limida faqat `OWNER` roli ko'radi.

## 10. PostgreSQL Backup / Restore va Secret Rotatsiya

- **Zaxira nusxa (cron tavsiya etiladi, har kuni 04:00 UTC):**
  ```bash
  ./deploy/scripts/backup-postgres.sh
  ```
  Skript arxivni `pg_restore --list` bilan tekshiradi; tekshiruvdan o'tmagan nusxa saqlanmaydi. Nusxalarni serverdan tashqariga (shifrlangan holda) ko'chiring.
- **Tiklashni sinash (oyiga bir marta):** nusxani alohida bazaga tiklang va jadval sonlarini solishtiring:
  ```bash
  docker exec anti-userbot-postgres createdb -U anti_userbot_owner restore_check
  ./deploy/scripts/restore-postgres.sh ./deploy/backups/anti_userbot_YYYYMMDDTHHMMSSZ.dump restore_check
  docker exec anti-userbot-postgres dropdb -U anti_userbot_owner restore_check
  ```
- **Qayta tiklash:**
  ```bash
  cd deploy && docker compose --env-file ../.env stop core-app monitor-worker
  ./scripts/restore-postgres.sh ./backups/anti_userbot_YYYYMMDDTHHMMSSZ.dump
  docker compose --env-file ../.env up -d
  ```
- **Production checklist:** `POSTGRES_PASSWORD`, `APP_DB_PASSWORD`, `INTERNAL_API_SECRET`, `PHONE_ENCRYPTION_KEY_BASE64`, `PHONE_HMAC_KEY_BASE64`, `CALLBACK_HMAC_KEY_BASE64`, `JWT_HMAC_SECRET_BASE64`, `GRAFANA_ADMIN_PASSWORD` barchasi `openssl rand -base64 32` bilan generatsiya qilingan; chatda ko'ringan bot token `/revoke` qilingan.



## 11. Ishga tushishdagi nosozliklar

- **core-app ishga tushmaydi, logda `Database role '...' lacks the runtime privileges on [...]`:** Flyway jadval huquqlarini `APP_DB_USER` nomli rolga beradi (berilmagan bo'lsa `SPRING_DATASOURCE_USERNAME` dagi rolga). Ilova boshqa rol bilan ulanganda barcha so'rovlar "permission denied" bo'lardi, shuning uchun `DatabasePrivilegeVerifier` ilovani ishga tushirmaydi. Ikkala o'zgaruvchi bir xil rolni ko'rsatishi kerak. Huquqlarni qo'lda tiklash (owner bilan):
  ```bash
  docker exec -it anti-userbot-postgres psql -U anti_userbot_owner -d anti_userbot -c "GRANT USAGE ON SCHEMA public TO anti_userbot_app; GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO anti_userbot_app; REVOKE UPDATE, DELETE, TRUNCATE ON evidence, admin_audit_log FROM anti_userbot_app; REVOKE ALL ON flyway_schema_history FROM anti_userbot_app; GRANT EXECUTE ON FUNCTION purge_expired_evidence(timestamptz) TO anti_userbot_app;"
  ```
- **`TelegramPollingErrors` doimiy yonib turadi:** server `api.telegram.org` ga chiqa olmayapti (4-bo'limga qarang).
- **Reverse proxy:** `deploy/nginx/anti-userbot.conf` ni yoqishdan oldin `nginx -t` bilan tekshiring. `/internal` va `/actuator` yo'llari proksida 404 qaytaradi; `X-Forwarded-For` faqat proksining o'zi tomonidan qo'yiladi.

## 12. Spring Boot versiyasi

Loyiha Spring Boot `4.1.4` da. 4.1 ning ochiq qo'llovi 2027-07-31 da tugaydi (`https://spring.io/projects/spring-boot#support`), shungacha keyingi versiyaga o'ting. `springdoc` versiyasi Spring Boot'nikiga mos bo'lishi shart (4.1 uchun 3.1.x, 4.2 uchun 3.2 va undan yangi).

- JSON endi Jackson 3 (`tools.jackson`) bilan ishlaydi. `spring.jackson.use-jackson2-defaults: true` API javoblari, bazadagi JSON va worker bilan almashinuv formatini avvalgidek saqlaydi, uni olib tashlamang.
- 3.5 dan boshlab ECS log maydonlari ichma-ich yoziladi: `"log.level":"INFO"` o'rniga `"log":{"level":"INFO"}`. Loglarni yig'uvchi filtrlar bo'lsa, moslang.

## 13. Kuzatiladigan guruhni boshqarish

Bot bir vaqtda **bitta** asosiy guruhni kuzatadi. Uni faqat `TELEGRAM_ADMIN_USER_IDS` dagi adminlar admin chatda boshqaradi, har o'zgarish tugma bilan tasdiqlanadi va audit jurnaliga yoziladi (`MONITORED_GROUP_LINKED`, `MONITORED_GROUP_UNLINKED`).

| Buyruq | Nima qiladi |
|---|---|
| `/group` | Hozirgi guruh va botning undagi huquqi |
| `/set_group <chatId\|@username>` | Guruhni tanlash yoki almashtirish |
| `/unlink_group` | Kuzatuvni to'xtatish |

1. Botni guruhga "Ban users" huquqi bilan Admin qiling. Buni admin qilsa, savol o'zi keladi; boshqa odam qilsa, `/set_group` yuboring. Huquqi yetmasa bot guruhni ulamaydi va sababini yozadi.
2. Guruh almashtirilganda avvalgi guruhning a'zolik ma'lumoti unutiladi, uning e'lonlari yangi guruh nusxasi deb topilmaydi va eski ogohlantirish tugmalari ishlamaydi. Avvalgi guruhdagi "Kuzatish" jimligi va BAN'lar yangi guruhga ta'sir qilmaydi; avvalgi guruhda BAN Telegram'da kuchda qoladi, uni faqat o'sha yerda qo'lda bekor qilish mumkin. Dalillar, oq ro'yxat va audit jurnali saqlanadi.
3. Botda qilingan tanlov `.env` dagi `TELEGRAM_MONITORED_GROUP_ID` dan ustun, `/unlink_group` ham: keyin faqat `/set_group` qayta yoqadi.
4. Bot begona odam uni qo'shgan guruhdan o'zi chiqib ketadi. Istisno: anonim admin qo'shgan bo'lsa qoladi (u sizning adminingiz bo'lishi mumkin), lekin hech narsani kuzatmaydi. Hali ulanmagan oddiy guruhni uning egasi superguruhga aylantirsa, bot uni ham begona deb o'ylab chiqib ketishi mumkin: botni qayta qo'shib, `/set_group` yuboring.
5. Oddiy guruh superguruhga aylansa chat ID o'zgaradi: bot yangisiga o'zi o'tadi va xabar beradi.

## 14. Bot profil rasmi (Avatar) va BotFather sozlamalari

Loyiha ishga tushganda `TelegramBotLifecycleRunner` quyidagilarni Telegram Bot API orqali **avtomatik** sozlaydi (`TELEGRAM_REGISTER_BOT_COMMANDS=true` bo'lganda):
- `setMyCommands` — shaxsiy chatlar uchun ixcham (`/start`, `/help`), admin chat uchun to'liq buyruqlar menyusi;
- `setMyShortDescription` — profil "About" qisqa tavsifi;
- `setMyDescription` — yangi foydalanuvchi `START` bosishidan oldin ko'radigan "What can this bot do?" ekrani.

**Bot profil rasmini yuklash (Bot API avatar yuklashni qo'llab-quvvatlamagani uchun 1 marta `@BotFather` orqali qilinadi):**
1. Tayyor yuqori sifatli avatarlar `docs/assets/` papkasida joylashgan:
   - `docs/assets/posbon-avatar-1024.png` (`1024×1024`, tavsiya etiladi)
   - `docs/assets/posbon-avatar-512.png` (`512×512`)
   - `docs/assets/posbon-avatar.svg` (vektor manba, Web Admin Panelda favicon va brend belgisi sifatida ham ishlatiladi)
2. Telegramda `@BotFather` ga kiring va `/setuserpic` buyrug'ini yuboring.
3. `@PosbonOnlineBot` ni tanlang va `docs/assets/posbon-avatar-1024.png` faylini **rasm (Photo)** sifatida yuboring.
4. Ixtiyoriy ravishda `/setname` orqali ko'rinadigan nomni `PosbonOnlineBot · Anti-Userbot` qilib qo'yish mumkin.
5. Guruhda barcha xabarlarni o'qishi uchun `@BotFather` -> `/setprivacy` -> `@PosbonOnlineBot` -> **Disable** holatida bo'lishi shart.
