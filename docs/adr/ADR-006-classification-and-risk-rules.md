# ADR-006: Xabar Tasnifi (Lotin + Kirill) va Risk Qoidalari

- **Status:** Accepted
- **Date:** 2026-12-15

## Context
"CHUST TOSHKENT POP" guruhida e'lonlar o'zbek tilining lotin va kirill alifbolarida, qisqartmalar va sheva shakllarida yoziladi. Shu bilan birga oddiy yo'lovchi va haydovchilarga noto'g'ri shubha qo'ymaslik (false positive = 0 ga intilish) asosiy mezon hisoblanadi.

## Decision
1. **Qoidaga asoslangan klassifikator (ML'siz):**
   - Barcha kiruvchi matnlar avval **kirill -> lotin** normalizatsiyasidan (apostrof va sheva shakllarini birlashtirish bilan) o'tkaziladi.
   - E.164 telefon raqami ajratiladi (`+998XXXXXXXXX` va 9-xonali lokal shakllar `90 123 45 67`, `91-123-45-67`).
   - Yo'nalishlar (`CHUST`, `POP`, `TOSHKENT`) morfologik qo'shimchalar bilan (`chustdan`, `popga`, `toshkentga`, `tashkent`, `toshken`) va yo'nalish juftligi (`CHUST->TOSHKENT`, `POP->TOSHKENT` va h.k.) ajratiladi.
   - Toifalar: `PASSENGER_AVAILABLE` ("odam bor", "kishi bor", "yo'lovchi bor", "ketaman", "2 ta odam", "pochta emas" va h.k. — haydovchi/pochta markerlari bo'lmaganda; mashina yoki joy so'rash ham shu yerga kiradi: "bo'sh mashina bormi", "joy bormi", "2 ta joy kerak"), `DRIVER_OFFER` ("mashina bor", "bosh mashina", "joy bor", "gentra", "cobalt", "damas", "ketamiz", yo'lovchi izlash: "1 ta odam kerak", "2 kishi kerak"), `PARCEL` ("pochta bor", "yuk bor", "dori berib yuborish"), `OTHER`.
2. **SimHash (64-bit) barmoq izi:**
   - Telefon raqami va ortiqcha emojilar tozalangan normallashtirilgan so'z/shingle tokenlaridan 64-bit SimHash hisoblanadi; o'xshashlik `1.0 - (hammingDistance / 64.0)`.
   - Tashqi xabar bilan solishtirishda avval oxirgi 24 soat ichidagi `phone_hmac` yoki `(route, ad_day)` nomzodlari indekslangan holda olinadi, so'ng SimHash o'xshashligi hisoblanadi.
   - **Kuchsiz moslik:** forward, umumiy telefon raqami yoki kamida 10 token bo'lmasa (qisqa, umumiy e'lon), moslik faqat nusxa `a2-max-delay-seconds` (30 s) ichida chiqsa hisoblanadi: ikki xil odam bir xil qisqa e'lon yozishi oddiy hol.
3. **Risk darajalari va false-positive himoyasi:**
   - `CRITICAL`: kamida 2 ta mustaqil `A1` dalili (yoki `A3`).
   - `A3` (avtomatik nusxa): guruh e'loni tashqi manbaga matni deyarli o'zgarmagan holda (telefon raqami e'tiborga olinmaydi) va inson uchun imkonsiz darajada tez qayta joylangan; yakka o'zi `CRITICAL` beradi.
   - `HIGH`: 1 ta `A1` dalili.
   - `MEDIUM`: `A1` yo'q, lekin kamida 1 ta `B` signali (`B1`) + kamida 1 ta boshqa mustaqil `B`/`C` signali (faqat `C` signallari `MEDIUM` ga ko'tarilmaydi — doim `LOW` qoladi).
   - `LOW`: faqat `C` signallari yoki yakka `B1`.
   - Oq ro'yxat (`whitelist` / "Xato") va adminlar uchun faqat `A1`/`A3` ogohlantirish chiqaradi; `B`/`C` signallari bostiriladi. "Xato" qarorigacha yig'ilgan dalillar keyingi hisobga kirmaydi: faqat undan keyingi yangi `A1`/`A3` ogohlantiradi.
   - **Qaror a'zo haqida:** u tugmasi bosilgan alertga ham, a'zoning joriy alertiga ham qo'llanadi. BAN, "Xato" va oq ro'yxatga qo'shish avvalgi "Kuzatish" jimligini tugatadi.
   - **Kech kelgan guruh e'loni:** uzilishdan keyin nusxa asl e'londan oldin qayta ishlangan bo'lishi mumkin. Shuning uchun har yangi guruh e'loni saqlangandan 30 soniya o'tgach, avval saqlangan va hali mos kelmagan tashqi xabarlar bilan bir marta solishtiriladi (tashqi xabarning tahrirdan oldingi matni ham hisobga olinadi).
   - **Tahrirlangan xabar (guruhda ham, tashqarida ham):** e'lon matni va telefoni o'zgarmagan bo'lsa vaqt asl joylangan paytdan, matn yoki telefon almashtirilgan bo'lsa tahrir vaqtidan olinadi. Nusxaligi aniqlangan xabarni tahrirlash ikkinchi dalil bo'lmaydi, unga boshqa a'zoning e'loni qo'yilsa bo'ladi. Guruh e'lonining tahrirdan oldingi matni ham saqlanadi (`ad_fingerprints.replaced_at`), shuning uchun uning kech kelgan nusxasi ham topiladi.
   - **Eskirish:** `evidence-relevance-days` (30 kun) dan eski dalil jurnalda qoladi, lekin daraja, ball va manbalar soniga qo'shilmaydi. Istisno: profil signallari (`C1`, `C2`) har a'zoga bir marta yoziladi, shuning uchun hozir yana to'g'ri bo'lsa eski yozuvi hisobga kiradi. Daraja yangi dalil kelganda, bundan tashqari har kecha (04:00 UTC) bildirishnomasiz qayta hisoblanadi.
   - Haydovchi/muallif o'z e'lonini o'zi boshqa guruhga joylasa (`originalAuthorId == externalAuthorId`), `A1` va `leak_matches` umuman yaratilmaydi. E'lonni guruhga birinchi bo'lib o'zi joylagan bo'lsa, keyin boshqalar takrorlagani ham buni o'zgartirmaydi. O'z e'lonini avval tashqarida joylab, guruhga uni boshqa odam olib kelgan bo'lsa ham shunday. Muallif deb e'lonni guruhga boshqa birov olib kelishidan oldin joylagan odam olinadi. Buning uchun guruhdagi takrorlar 48 soat, muallifning o'z postlari (tahrirdan oldingi matni bilan, `external_message_versions`) 72 soat orqagacha izlanadi. Birovning xabarini forward qilish o'z posti hisoblanmaydi, o'zinikini forward qilish hisoblanadi. Istisno faqat aynan o'sha e'lonning takroriga tegishli (telefoni ham, yo'nalishi ham bir xil yoki matni o'xshash; qisqa matnda telefoni ham mos bo'lishi kerak). **Ma'lum chegara:** xuddi shu e'lonni guruhdan oldin boshqa joydan ko'chirib joylagan userbot ham muallifdek ko'rinadi; bunda yolg'on ayblamaslik ustun qo'yilgan.

## Alternatives Considered
- ML/LLM klassifikator: MVP uchun deterministik emas, kechikish va xarajat qo'shadi; qoidaga asoslangan yechim >= 95% aniqlikni testlarda isbotlaydi.

## Consequences
- Klassifikator to'liq deterministik, millisekund ichida ishlaydi va 300+ test misoli bilan aniq tekshiriladi.
