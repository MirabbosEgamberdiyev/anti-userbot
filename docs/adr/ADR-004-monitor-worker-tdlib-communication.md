# ADR-004: Monitor Worker (`tdlight-java`) va Core App Aloqasi

- **Status:** Accepted
- **Date:** 2026-12-15

## Context
Telegram Bot API botga boshqa guruhlardagi xabarlarni o'qishga ruxsat bermaydi. Tashqi public guruh/kanallarni o'qish uchun MTProto/TDLib klienti va oddiy user-akkaunt kerak, lekin worker o'z bazasiga ega bo'lmasligi va biznes qaror qabul qilmasligi lozim.

## Decision
1. **TDLib binding:** `monitor-worker` `it.tdlight:tdlight-java` (MCHV repository) orqali ishlaydi; Docker'da `linux_amd64_gnu_ssl3`, Windows lokal muhitda `windows_amd64` native classifier profili avtomatik tanlanadi.
2. **Qat'iy passivlik:** Worker faqat `UpdateNewMessage` hodisalarini o'qiydi va manbalarni resolve/join qiladi; xabar yuborish, reaksiya bosish yoki spam harakatlari interfeyslari umuman mavjud emas.
3. **Ichki HTTP protokol (`X-Internal-Secret`):**
   - `POST /internal/v1/external-messages`: `(source_chat_id, message_id)` bo'yicha idempotent qabul.
   - `GET /internal/v1/external-sources/active`: kuzatilishi kerak bo'lgan faol manbalar ro'yxati.
   - `POST /internal/v1/monitor-worker/heartbeat`: har 30 soniyada worker holati (`UP`, `AUTH_REQUIRED`, `DEGRADED`) va faol manba sonini yuboradi.
4. **Worker uzilishini aniqlash:** `core-app` da scheduler oxirgi heartbeat konfig qilingan chegaradan (default 10 daqiqa) oshsa `monitor_worker_up` metrikasini `0` ga tushiradi va adminga "tashqi kuzatuv to'xtadi" ogohlantiruvi yuboradi (qayta tiklanganda xabar beradi).
5. **Tashqi manba muallifi cheklovi:** TDLib da public guruhlarda muallif `MessageSenderUser(userId)` bo'ladi (`A1` va `A2` ishlaydi). Public kanallarda `MessageSenderChat` bo'lsa, muallif `user_id` mavjud bo'lmagani uchun `externalAuthorId = null` yuboriladi va faqat manba darajasidagi `A2` signali ishlaydi. Bunday sizish, shuningdek guruhda yo'q akkaunt orqali ko'chirish haqida admin manba bo'yicha xabar oladi (`source_leak_notices`): BAN tugmasisiz, manba boshiga alert oynasida (24 soat) bittadan, `A2` boshlansa yana bitta.
6. **Manbani ochish:** `SearchPublicChat` yoki `OpenChat` xato bersa, manba keyingi ro'yxat yangilanishida qayta ochiladi.
7. **Sirlar:** worker konteyneri faqat o'z o'zgaruvchilarini oladi (`env_file` yo'q); bot tokeni, baza paroli va shifrlash kalitlari unga berilmaydi.

## Alternatives Considered
- Python Telethon/Pyrogram worker: loyihaning yagona Java 21 + Maven stekini buzardi.

## Consequences
- `monitor-worker` o'chsa yoki akkaunt bloklansa ham guruh monitoringi va moderatsiya to'xtamaydi.
- Akkaunt sessiyasi faqat Docker volume (`TDLIB_SESSION_DIR`) da saqlanadi, kod/repoda saqlanmaydi.
