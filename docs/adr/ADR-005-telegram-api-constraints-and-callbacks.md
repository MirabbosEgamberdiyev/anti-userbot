# ADR-005: Telegram Bot API Cheklovlari, `getChatMember` va Imzolangan `callback_data`

- **Status:** Accepted
- **Date:** 2026-12-15

## Context
Telegram Bot API da bir qator qat'iy cheklovlar mavjud: `chat_member` va `message_reaction` sukut bo'yicha yuborilmaydi, `callback_data` 64 bayt bilan cheklangan, `getChatMember` esa bot avval ko'rmagan user ID uchun xato qaytarishi mumkin.

## Decision
1. **`allowed_updates`:** `setWebhook` da `message`, `edited_message`, `chat_member`, `my_chat_member`, `chat_join_request`, `message_reaction`, `callback_query` aniq ko'rsatiladi va `X-Telegram-Bot-Api-Secret-Token` majburiy tekshiriladi.
2. **`getChatMember` noma'lum `user_id` bilan xulqi:**
   - Telegram Bot API hujjatlariga ko'ra, bot avval ko'rmagan yoki chatga hech qachon kirmagan `user_id` uchun `getChatMember` `400 Bad Request` (`user not found` yoki `PARTICIPANT_ID_INVALID`) qaytaradi.
   - `TelegramMembershipClient.findMemberStatus(chatId, userId)` `400` (`user not found` / `PARTICIPANT_ID_INVALID`) javobini tizim xatosi emas, balki `Optional.empty()` (`UNKNOWN_OR_NOT_MEMBER`) deb qaytaradi.
   - `externalsource` da tashqi muallif bizning guruh a'zosimi ekanini tekshirish avval lokal `members` jadvalidan (aktiv statusda bo'lsa tezkor tasdiq), topilmasa `getChatMember` orqali tekshiriladi. *(Pilot/deploy oldidan real test guruhida test bot tokeni bilan amaliy tekshiruv runbook'da qayd etiladi.)*
3. **Imzolangan `callback_data` (46 bayt <= 64 bayt):**
   - `alertId` (UUID, 16 bayt) va 16 baytga kesilgan `HMAC-SHA256` Base64URL (padding'siz, har biri 22 belgi) formatida kodlanadi:
   - `"1"` (versiya, 1 bayt) + `<actionCode>` (`B`=BAN, `U`=UNBAN, `W`=WATCH, `F`=FALSE_POSITIVE, 1 bayt) + `<alertIdBase64Url>` (22 bayt) + `<sigBase64Url>` (22 bayt) = jami **46 ASCII bayt** (Telegram 64-bayt limitidan ancha kichik).
   - Tekshirish doimiy vaqtda (`MessageDigest.isEqual`) amalga oshiriladi; noto'g'ri imzo rad etiladi va audit/logga yoziladi.
4. **Rate limiting:** Bitta chatga >= 1000 ms interval (konfiguratsiyada) bilan outbound navbat va `429 retry_after` hurmat qilinadi.
5. **Telegram chaqiruvi DB tranzaksiyasidan tashqarida:** ban avval qisqa tranzaksiyada band qilinadi (`moderation_decisions.pending_until`, 2 daqiqa), so'ng `banChatMember` chaqiriladi va ikkinchi tranzaksiyada tasdiqlanadi. Rad etilsa band bekor qilinadi, jarayon yiqilsa muddat o'tgach, Telegram javobi kelmasa (tarmoq, 5xx) darhol keyingi bosish uni yakunlaydi. `getChatMember` 401/429/5xx yoki tarmoq xatosida "a'zo emas" deb hisoblanmaydi: tashqi xabar rad etiladi va worker uni qayta yuboradi. Tugma bosgan admin tekshirilayotganda ham shunday: "qayta bosing" javobi beriladi, ruxsatsiz urinish deb yozilmaydi.
6. **Alert yo'qolmasligi:** `message to edit not found` da alert yangi xabar qilib yuboriladi; `401/403/404` va `chat not found` da, shuningdek uzoq tarmoq/5xx uzilishida alert va ogohlantirishlar (worker to'xtashi, bot guruhdan chiqarilishi) urinishlar hisobisiz kutadi. Tahrir bildirishnoma bermagani uchun daraja oshganda yoki alert qayta ochilganda javob xabari yuboriladi.
7. **Bot almashishi:** update ID lari har bir botda alohida sanaladi, shuning uchun polling `offset` va `processed_updates` bot ID siga bog'langan.
8. **Profil rasmi:** update'larda kelmaydi, `username`i yo'q yangi a'zo uchun `getUserProfilePhotos` bilan so'raladi. Javob bo'lmasa qiymat `NULL` (noma'lum) va `C2` berilmaydi.

## Alternatives Considered
- `UUID.toString()` + hex HMAC: 36 + 64 = 100+ bayt, Telegram `400 BUTTON_DATA_INVALID` qaytaradi.

## Consequences
- Soxta yoki o'zgartirilgan callback'lar bazaga yetmasdan rad etiladi.
- `getChatMember` 400 javoblari retry storm yoki alert yo'qotishiga olib kelmaydi.
