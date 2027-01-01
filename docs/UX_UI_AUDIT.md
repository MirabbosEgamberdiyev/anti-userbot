# UX / UI AUDIT (PRIORITY 2) — POSBONONLINEBOT

**Sana:** 2027-01-01 · **Baseline:** `2e95b9f`

---

## 1. Web Admin Panel Audit (`index.html`, `app.css`, `app.js`, `i18n.js`, `charts.js`)

### Kuchli jihatlar
- Navy Blue + Gold + Dark/Light tema tizimi va mobil karta ko‘rinishi mavjud.
- Qat’iy CSP (`0` CDN, `0` `innerHTML`, `0` inline JS/CSS).
- 11 ta to‘liq ishlaydigan bo‘lim (`overview`, `analytics`, `digest`, `members`, `suspects`, `sources`, `antiscraper`, `tenants`, `premium`, `settings`, `audit`) va Custom Confirmation Dialog.

### Aniqlangan UX/UI kamchiliklari

| ID | Modul | Muammo | Prioritet | Yechim |
|---|---|---|---|---|
| `UX-01` | `i18n.js`, `index.html`, `app.js` | Ko‘plab ikkilamchi UI yorliqlari (filtr chiplari: `Barchasi/Faol/Yangi 24 soat/Shubhalilar/...`, jadval ustunlari, qator tugmalari: `Tafsilot/BAN/UNBAN/MUTE/UNMUTE`, bo‘sh holatlar, bulk bar matnlari, Premium bo‘lim matnlari) faqat `uzl` da hardcoded qolgan — `uzc` va `ru` ga o‘tganda aralash til ko‘rinadi | **P1** | Barcha ko‘rinadigan UI matnlari, tugmalar, filtrlar, jadval sarlavhalari va bo‘sh/xato holatlar uchun `i18n.js` da to‘liq 3-tilli (`uzl`/`uzc`/`ru`) kalitlar qo‘shib `data-i18n` va `i18nT(...)` ga ulash |
| `UX-02` | `app.js`, `index.html`, `app.css` | A’zolar va shubhalilar jadvallarida ustun bo‘yicha saralash (`Sort`: oxirgi faollik, xabarlar soni, xavf balli) yo‘q | **P1** | A’zolar jadvali ustunlariga kirish mumkin bo‘lgan (keyboard + `aria-sort`) tezkor saralash tugmalarini qo‘shish |
| `UX-03` | `app.js` | Filtr chiplarini tez ketma-ket bosganda `if (state.membersLoading) return;` sababli oxirgi tanlangan filtr yuklanmay qolishi mumkin | **P1** | `AbortController` bilan avvalgi so‘rovni bekor qilib, har doim oxirgi tanlangan filtrni yuklash |
| `UX-04` | `AdminBotMenuService.java`, `ClientBotMenuService.java` | Katta fayllar (`3,861` va `2,324` qator) — kelajakda kengaytirish qiyin; barcha 5 rol menyulari va 22 callback ishlaydi | **P2** | Texnik qarz sifatida qayd etish; hozirgi ishlaydigan callback shartnomasini buzmasdan yangi o‘zgarishlarni izchil saqlash |

---

## 2. Telegram Bot 5-Rol UX Audit
- **OWNER:** Barcha bo‘limlar + 5 rol o‘rtasida 1-bosishda almashish (`ROLE_SWITCH`) + 3 til (`LANG_SWITCH`) + `💎 Premium va Obunalar` (1-bosishda tasdiqlash/rad etish) — to‘liq ishlaydi.
- **ADMIN:** OWNER funksiyalari (audit, mijozlar, tasdiqlash, guruhlararo kesishma) to‘g‘ri yopilgan.
- **CLIENT_ADMIN / CLIENT_VIEWER:** O‘z guruhlari hub’i, a’zolar, moderatsiya (viewer’da yopiq), obuna holati, FAQ va 3 til ishlaydi.
- **PUBLIC:** 3 qadamli onboarding, 5 ta FAQ, namuna ogohlantirish, Bepul/Premium va saqlanadigan so‘rov yuborish ishlaydi; `default` scope buyruqlari `/start` va `/help` bilan cheklangan.
