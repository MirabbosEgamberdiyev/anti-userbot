# ADR-001: Modulli Monolit + Alohida Monitor Worker va Clean Architecture

- **Status:** Accepted
- **Date:** 2026-12-15

## Context
Tizim kuniga ~5 000 guruh xabari va 10+ tashqi manbani kuzatadi. Yuklama kichik bo'lgani uchun mikroservislar, Redis yoki RabbitMQ ortiqcha operatsion murakkablik qo'shadi. Biroq tashqi manbalarni o'qish uchun native TDLib kutubxonasi (`tdlight-java`) va oddiy user-akkaunt sessiyasi talab qilinadi — uni asosiy Bot API ilovasidan ajratish zarur.

## Decision
1. **Ikki jarayonli Maven multi-module tuzilma:**
   - `core-app` — Spring Boot 4.x modulli monolit (`monitoring`, `classification`, `externalsource`, `detection`, `alerting`, `moderation`, `admin`, `shared`).
   - `monitor-worker` — TDLib orqali faqat passiv o'qish uchun alohida jarayon.
2. **Har modul ichida Clean Architecture qatlamlari:**
   - `domain`: sof Java 21 (`record`, `sealed interface`, domain entity/VO/service/event); Spring, JPA, Jackson annotatsiyalari taqiqlangan.
   - `application`: bitta biznes amalga mos use case'lar (`port.in`, `port.out`, `usecase`); tranzaksiya chegarasi shu yerda.
   - `adapter.in`: webhook, callback, REST controller, schedulerlar.
   - `adapter.out`: persistence (JPA/SQL), Telegram RestClient, shifrlash, `Clock`.
3. **Bog'liqlik qoidalari:** `adapter -> application -> domain`; modullararo bog'liqlik faqat `application.port.in` yoki domain event orqali. Barcha qoidalar ArchUnit testlari bilan CI'da majburiy tekshiriladi.
4. **Java 21 Virtual Threads:** I/O bloklanishlarini (`RestClient`, PostgreSQL) yengil boshqarish uchun `spring.threads.virtual.enabled=true` yoqiladi; reaktiv stek talab qilinmaydi.

## Alternatives Considered
- Mikroservislar + Kafka/RabbitMQ: MVP yuklamasi uchun haddan tashqari murakkab.
- TDLib'ni `core-app` ichida ishlatish: native segfault yoki sessiya bloklanishi asosiy bot webhook va ban oqimiga xavf tug'diradi.

## Consequences
- `core-app` da yagona PostgreSQL tranzaksiyalari bilan atomarlik ta'minlanadi.
- `monitor-worker` uzilsa ham `core-app` ishlashda davom etadi va adminni ogohlantiradi.
