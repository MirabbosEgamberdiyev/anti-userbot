# ADR-003: Xato Modeli va Telegram API Xatolarini Tasniflash

- **Status:** Accepted
- **Date:** 2026-12-15

## Context
Domen qatlamida ham kutilmagan invariant buzilishlari (ruxsatsiz admin, soxta callback), ham kutilgan idempotent holatlar (allaqachon ban qilingan a'zo) uchraydi. Tashqi Telegram API esa 429, 400, 403 va 5xx xatolarni qaytaradi.

## Decision
1. **Domain Exception vs `sealed interface`:**
   - **Checked/Unchecked Domain Exceptions** (`DomainException` bazasi ostida): ruxsat, validatsiya va topilmaslik xatolari uchun — `MemberNotFoundException`, `NotAuthorizedAdminException`, `InvalidCallbackSignatureException`, `ExternalSourceNotFoundException`, `OptimisticConcurrencyException`.
   - **`sealed interface` natija turlari:** normal biznes oqimining kutilgan tarmoqlari va idempotent javoblar uchun — masalan, `ModerationOutcome` (`Applied`, `AlreadyBanned`, `NotBanned`, `RejectedNotAuthorized`).
2. **REST Chegara:** Bitta `@RestControllerAdvice` barcha exception'larni RFC 9457 `ProblemDetail` (`application/problem+json`) ko'rinishida qaytaradi; ichki stacktrace yoki PII tashqariga chiqarilmaydi.
3. **Telegram API Xato Tasnifi:**
   - `429 Too Many Requests`: `parameters.retry_after` o'qiladi va vazifa `now + retry_after` ga qayta rejalashtiriladi (hech qachon yutib yuborilmaydi).
   - `400 Bad Request`: mantiqiy xato (masalan, `message is not modified` yoki noma'lum user ID); qayta urinilmaydi, aniq natija yoki metrika qayd etiladi.
   - `403 Forbidden`: bot admin huquqini yo'qotgan yoki chatga kira olmaydi; qayta urinilmaydi, kritik log va metrika yoziladi.
   - `5xx` va tarmoq uzilishlari: eksponensial backoff bilan outbox darajasida qayta uriniladi.
4. **Exception yutmaslik:** `catch (Exception e)` faqat tashqi chegaralarda (webhook controller, outbox scheduler) log + metrika bilan ruxsat etiladi; qayta otilganda `cause` saqlanadi.

## Alternatives Considered
- Har holat uchun faqat exception otish: idempotent ikki marta bosishni boshqarish qiyinlashadi.

## Consequences
- Telegram 429 paytida xabar yo'qolmaydi; mantiqiy 400 xatolar cheksiz retry loop yaratmaydi.
