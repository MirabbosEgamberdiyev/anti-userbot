package uz.chustpop.antiuserbot.admin.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import uz.chustpop.antiuserbot.shared.domain.BotLanguage;
import uz.chustpop.antiuserbot.shared.domain.TdlibConnectionState;
import uz.chustpop.antiuserbot.shared.domain.UzbekCyrillicTransliterator;

/**
 * Pure domain localization catalog for PosbonOnlineBot across Uzbek Latin ({@code uzl}), Uzbek
 * Cyrillic ({@code uzc}), and Russian ({@code ru}). Zero framework dependencies.
 */
public final class BotTextCatalog {

    private static final Map<String, Map<BotLanguage, String>> KEYS;
    private static final List<Map.Entry<String, String>> RU_PHRASES;

    static {
        Map<String, Map<BotLanguage, String>> k = new LinkedHashMap<>();
        put(k, "lang.button", "🌐 Til: O‘zbek", "🌐 Тил: Ўзбек", "🌐 Язык: Русский");
        put(
                k,
                "lang.menu.title",
                "🌐 Interfeys tilini tanlang\n\nTanlangan til Telegram bot va Web boshqaruv panelida saqlanadi.",
                "🌐 Интерфейс тилини танланг\n\nТанланган тил Telegram бот ва Web бошқарув панелида сақланади.",
                "🌐 Выберите язык интерфейса\n\nВыбранный язык сохраняется для Telegram-бота и Web-панели.");
        put(
                k,
                "lang.btn.uzl",
                "🇺🇿 O‘zbekcha (Lotin)",
                "🇺🇿 O‘zbekcha (Lotin)",
                "🇺🇿 O‘zbekcha (Латиница)");
        put(
                k,
                "lang.btn.uzc",
                "🇺🇿 Ўзбекча (Кирилл)",
                "🇺🇿 Ўзбекча (Кирилл)",
                "🇺🇿 Ўзбекча (Кириллица)");
        put(k, "lang.btn.ru", "🇷🇺 Русский", "🇷🇺 Русский", "🇷🇺 Русский");
        put(
                k,
                "lang.saved",
                "Til saqlandi: O‘zbek (Lotin)",
                "Тил сақланди: Ўзбек (Кирилл)",
                "Язык сохранён: Русский");
        put(
                k,
                "lang.back",
                "⬅️ Bosh menyuga qaytish",
                "⬅️ Бош менюга қайтиш",
                "⬅️ Вернуться в меню");

        // Canonical 7-state TDLib labels
        put(k, "tdlib.DISABLED", "O‘chirilgan", "Ўчирилган", "Отключён");
        put(k, "tdlib.DISCONNECTED", "Uzilgan", "Узилган", "Отсоединён");
        put(k, "tdlib.CONNECTING", "Ulanmoqda", "Уланмоқда", "Подключение");
        put(
                k,
                "tdlib.AWAITING_OTP",
                "OTP kod kutilmoqda",
                "OTP код кутилмоқда",
                "Ожидание кода OTP");
        put(
                k,
                "tdlib.AWAITING_2FA",
                "2FA parol kutilmoqda",
                "2FA парол кутилмоқда",
                "Ожидание пароля 2FA");
        put(k, "tdlib.CONNECTED", "Ulangan", "Уланган", "Подключён");
        put(k, "tdlib.ERROR", "Xatolik", "Хатолик", "Ошибка");

        // Public welcome, FAQ, Pricing, Demo in Russian (full fidelity)
        put(
                k,
                "public.demo",
                "👁 Namuna ogohlantirish (mijozga shunday keladi)\n\n"
                        + "🔴 Xavf darajasi: Juda xavfli (85/100)\n"
                        + "👤 Akkaunt: @namuna_user (ID: 123456789)\n"
                        + "📅 Qo'shilgan: 18 daqiqa oldin · Profil rasmi: Yo'q\n\n"
                        + "🔎 Aniq dalillar:\n"
                        + "• Guruhingizdagi e'lon 7 soniya ichida boshqa guruhga ko'chirildi\n"
                        + "• Matn o'xshashligi: 96% (telefon raqam mos)\n"
                        + "• Oxirgi 24 soatda shunga o'xshash 2-holat\n\n"
                        + "⚖️ Qarorni o'zingiz qabul qilasiz:\n"
                        + "[🚫 Bloklash]  [👁 Kuzatish]  [✅ Oq ro'yxat]",
                "👁 Намуна огоҳлантириш (мижозга шундай келади)\n\n"
                        + "🔴 Хавф даражаси: Жуда хавфли (85/100)\n"
                        + "👤 Аккаунт: @namuna_user (ID: 123456789)\n"
                        + "📅 Қўшилган: 18 дақиқа олдин · Профил расми: Йўқ\n\n"
                        + "🔎 Аниқ далиллар:\n"
                        + "• Гуруҳингиздаги эълон 7 сония ичида бошқа гуруҳга кўчирилди\n"
                        + "• Матн ўхшашлиги: 96% (телефон рақам мос)\n"
                        + "• Охирги 24 соатда шунга ўхшаш 2-ҳолат\n\n"
                        + "⚖️ Қарорни ўзингиз қабул қиласиз:\n"
                        + "[🚫 Блоклаш]  [👁 Кузатиш]  [✅ Оқ рўйхат]",
                "👁 Пример уведомления (так его получает клиент)\n\n"
                        + "🔴 Уровень риска: Критический (85/100)\n"
                        + "👤 Аккаунт: @namuna_user (ID: 123456789)\n"
                        + "📅 Вступил: 18 минут назад · Фото профиля: Нет\n\n"
                        + "🔎 Подтверждённые факты:\n"
                        + "• Объявление из вашей группы скопировано в другую группу за 7 секунд\n"
                        + "• Совпадение текста: 96% (совпадает номер телефона)\n"
                        + "• Подобное совпадение зафиксировано 2-й раз за 24 часа\n\n"
                        + "⚖️ Решение принимаете только вы:\n"
                        + "[🚫 Заблокировать]  [👁 Наблюдать]  [✅ Белый список]");

        put(
                k,
                "public.faq",
                "❓ Ko'p so'raladigan savollar (FAQ)\n\n"
                        + "1️⃣ Bot shubhali akkauntlarni qanday aniqlaydi?\n"
                        + "E'lonni boshqa guruhga soniyalar ichida ko'chirish, qisqa vaqtda ommaviy kirish to'lqini, profilda boshqa taksi guruh/bot havolasi va bo'sh yangi akkauntlarni birga tahlil qiladi.\n\n"
                        + "2️⃣ Oddiy haydovchi yoki yo'lovchini adashib bloklab qo'ymaydimi?\n"
                        + "Yo'q. Bot guruhga yozmaydi, xabar o'chirmaydi va hech qachon avtomatik bloklamaydi — faqat dalil bilan sizga xabar beradi, qarorni o'zingiz qabul qilasiz.\n\n"
                        + "3️⃣ Guruhda \"Nusxa olishni taqiqlash\" bor-ku, bot nega kerak?\n"
                        + "Telegram himoyasi oddiy tugmalarni yopadi, lekin maxsus dasturli akkaunt baribir xabarni o'qishi mumkin. PosbonOnlineBot aynan shunday yashirin akkauntlarni aniqlashga yordam beradi.\n\n"
                        + "4️⃣ Guruhimiz ma'lumotlari xavfsizmi?\n"
                        + "Ha. Har bir guruh ma'lumoti alohida saqlanadi — boshqa mijoz sizning a'zolaringiz yoki statistikangizni umuman ko'rolmaydi. Telefon raqamlari shifrlanadi.\n\n"
                        + "5️⃣ Ulash tartibi va narxi qanday?\n"
                        + "Asosiy himoya va xavfsizlik tekshiruvi — bepul. 24/7 e'lon o'g'irlashni tutish va to'liq audit — Premium xizmat (narx guruh hajmiga qarab kelishiladi).",
                "❓ Кўп сўраладиган саволлар (FAQ)\n\n"
                        + "1️⃣ Бот шубҳали аккаунтларни қандай аниқлайди?\n"
                        + "Эълонни бошқа гуруҳга сониялар ичида кўчириш, қисқа вақтда оммавий кириш тўлқини, профилда бошқа такси гуруҳ/бот ҳаволаси ва бўш янги аккаунтларни бирга таҳлил қилади.\n\n"
                        + "2️⃣ Оддий ҳайдовчи ёки йўловчини адашиб блоклаб қўймайдими?\n"
                        + "Йўқ. Бот гуруҳга ёзмайди, хабар ўчирмайди ва ҳеч қачон автоматик блокламайди — фақат далил билан сизга хабар беради, қарорни ўзингиз қабул қиласиз.\n\n"
                        + "3️⃣ Гуруҳда \"Нусха олишни тақиқлаш\" бор-ку, бот нега керак?\n"
                        + "Telegram ҳимояси оддий тугмаларни ёпади, лекин махсус дастурли аккаунт барибир хабарни ўқиши мумкин. PosbonOnlineBot айнан шундай яширин аккаунтларни аниқлашга ёрдам беради.\n\n"
                        + "4️⃣ Гуруҳимиз маълумотлари хавфсизми?\n"
                        + "Ҳа. Ҳар бир гуруҳ маълумоти алоҳида сақланади — бошқа мижоз сизнинг аъзоларингиз ёки статистикангизни умуман кўролмайди. Телефон рақамлари шифрланади.\n\n"
                        + "5️⃣ Улаш тартиби ва нархи қандай?\n"
                        + "Асосий ҳимоя ва хавфсизлик текшируви — бепул. 24/7 эълон ўғирлашни тутиш ва тўлиқ аудит — Премиум хизмат (нарх гуруҳ ҳажмига қараб келишилади).",
                "❓ Часто задаваемые вопросы (FAQ)\n\n"
                        + "1️⃣ Как бот выявляет подозрительные аккаунты?\n"
                        + "Анализирует совокупность сигналов: копирование объявлений в другие группы за секунды, массовые волны вступлений, ссылки на сторонние группы/боты в профиле и пустые новые аккаунты.\n\n"
                        + "2️⃣ Не заблокирует ли бот обычного водителя или пассажира?\n"
                        + "Нет. Бот не пишет в группу, не удаляет сообщения и никогда не блокирует автоматически — он лишь присылает доказательства, а решение всегда принимаете вы.\n\n"
                        + "3️⃣ В Telegram есть запрет копирования, зачем нужен бот?\n"
                        + "Защита Telegram скрывает стандартные кнопки, но автоматизированные аккаунты всё равно могут читать сообщения. PosbonOnlineBot помогает выявлять такие скрытые аккаунты.\n\n"
                        + "4️⃣ Безопасны ли данные нашей группы?\n"
                        + "Да. Данные каждой группы полностью изолированы — другие клиенты не видят ваших участников и статистику. Номера телефонов шифруются.\n\n"
                        + "5️⃣ Как подключить и сколько стоит?\n"
                        + "Базовая защита и проверка — бесплатно. Круглосуточный перехват утечек и полный аудит — тариф Premium (стоимость зависит от размера группы).");

        put(
                k,
                "public.pricing",
                "💎 Bepul va Premium xizmatlar\n\n"
                        + "🆓 Bepul (sinash va asosiy himoya):\n"
                        + "• 1 ta guruh ulash\n"
                        + "• Kirish/chiqish va ommaviy to'lqin nazorati\n"
                        + "• Shubhali profil va havola belgilari\n"
                        + "• Asosiy guruh xavfsizligi tekshiruvi\n\n"
                        + "⭐ Premium (to'liq himoya):\n"
                        + "• Bir nechta guruh va kanal\n"
                        + "• Raqobatchi guruhlarga e'lon o'g'irlashni 24/7 dalillar bilan tutish\n"
                        + "• To'liq Web Boshqaruv Paneli va ommaviy amallar\n"
                        + "• Yordamchi boshqaruvchilar va kuzatuvchilar\n"
                        + "• Kunlik va haftalik hisobotlar\n\n"
                        + "🔎 Buyurtma asosida audit:\n"
                        + "O'zimiz guruhingizni tekshirib, shubhali akkauntlarni aniqlab beramiz.\n\n"
                        + "ℹ️ Narx guruh hajmiga qarab kelishiladi.",
                "💎 Бепул ва Премиум хизматлар\n\n"
                        + "🆓 Бепул (синаш ва асосий ҳимоя):\n"
                        + "• 1 та гуруҳ улаш\n"
                        + "• Кириш/чиқиш ва оммавий тўлқин назорати\n"
                        + "• Шубҳали профил ва ҳавола белгилари\n"
                        + "• Асосий гуруҳ хавфсизлиги текшируви\n\n"
                        + "⭐ Премиум (тўлиқ ҳимоя):\n"
                        + "• Бир нечта гуруҳ ва канал\n"
                        + "• Рақобатчи гуруҳларга эълон ўғирлашни 24/7 далиллар билан тутиш\n"
                        + "• Тўлиқ Web Бошқарув Панели ва оммавий амаллар\n"
                        + "• Ёрдамчи бошқарувчилар ва кузатувчилар\n"
                        + "• Кунлик ва ҳафталик ҳисоботлар\n\n"
                        + "🔎 Буюртма асосида аудит:\n"
                        + "Ўзимиз гуруҳингизни текшириб, шубҳали аккаунтларни аниқлаб берамиз.\n\n"
                        + "ℹ️ Нарх гуруҳ ҳажмига қараб келишилади.",
                "💎 Бесплатный и Premium тарифы\n\n"
                        + "🆓 Бесплатно (тест и базовая защита):\n"
                        + "• Подключение 1 группы\n"
                        + "• Контроль вступлений, выходов и массовых волн\n"
                        + "• Сигналы подозрительных профилей и ссылок\n"
                        + "• Базовая проверка безопасности группы\n\n"
                        + "⭐ Premium (полная защита):\n"
                        + "• Несколько групп и каналов\n"
                        + "• 24/7 выявление кражи объявлений с доказательствами\n"
                        + "• Полная Web-панель управления и массовые действия\n"
                        + "• Помощники-управляющие и наблюдатели\n"
                        + "• Ежедневные и еженедельные отчёты\n\n"
                        + "🔎 Аудит под заказ:\n"
                        + "Мы проверим вашу группу и выявим подозрительные аккаунты.\n\n"
                        + "ℹ️ Стоимость согласуется в зависимости от размера группы.");

        KEYS = Collections.unmodifiableMap(k);

        // Ordered longest-first Russian replacements for dynamic Bot views & buttons
        List<Map.Entry<String, String>> ru =
                List.of(
                        Map.entry(
                                "PosbonOnlineBot — Boshqaruv Markazi",
                                "PosbonOnlineBot — Центр управления"),
                        Map.entry(
                                "PosbonOnlineBot — Guruh Boshqaruv Markazi",
                                "PosbonOnlineBot — Панель управления группой"),
                        Map.entry(
                                "PosbonOnlineBot — Guruh va Kanallar Himoyachisi",
                                "PosbonOnlineBot — Защита групп и каналов"),
                        Map.entry(
                                "Guruh va kanalingizni e'lon o'g'rilari va yashirin akkauntlardan 24/7 himoya qilamiz.",
                                "Защищаем ваши группы и каналы от кражи объявлений и скрытых аккаунтов 24/7."),
                        Map.entry(
                                "• Guruhga yozmaydi va xabar o'chirmaydi",
                                "• Не пишет в группу и не удаляет сообщения"),
                        Map.entry(
                                "• Hech qachon avtomatik bloklamaydi — qarorni doim siz qabul qilasiz",
                                "• Никогда не блокирует автоматически — решение всегда за вами"),
                        Map.entry(
                                "• Har bir shubhali holatda aniq dalil ko'rsatadi",
                                "• Показывает конкретные доказательства по каждому случаю"),
                        Map.entry("3 oddiy qadam:", "3 простых шага:"),
                        Map.entry(
                                "1) Botni guruhingizga Bloklash huquqi bilan admin qiling",
                                "1) Добавьте бота админом с правом блокировки"),
                        Map.entry("2) Biz kuzatuvni yoqamiz", "2) Мы включаем мониторинг"),
                        Map.entry(
                                "3) Aniq dalilli ogohlantirish olasiz",
                                "3) Вы получаете уведомления с доказательствами"),
                        Map.entry(
                                "Ko‘rish rejimi: Oddiy foydalanuvchi",
                                "Режим просмотра: Обычный пользователь"),
                        Map.entry("Ko'rish rejimi:", "Режим просмотра:"),
                        Map.entry("Ko‘rish rejimi:", "Режим просмотра:"),
                        Map.entry("Rolni almashtirish (Faqat OWNER)", "Смена роли (Только OWNER)"),
                        Map.entry("Joriy ko'rinish:", "Текущий режим:"),
                        Map.entry(
                                "Botni qaysi rol sifatida tekshirmoqchisiz?",
                                "В какой роли вы хотите проверить бота?"),
                        Map.entry(
                                "(Haqiqiy OWNER ruxsatingiz saqlanadi — istalgan payt qaytishingiz mumkin.)",
                                "(Ваши реальные права OWNER сохраняются — вернуться можно в любой момент.)"),
                        Map.entry("Hozirgi menyuga qaytish", "Вернуться в текущее меню"),
                        Map.entry(
                                "Tashqi manbalarni kuzatish xizmati",
                                "Служба внешнего мониторинга (TDLib)"),
                        Map.entry(
                                "Tashqi manbalarni kuzatish xizmati hozircha o‘chirilgan.",
                                "Служба внешнего мониторинга сейчас отключена."),
                        Map.entry("Kuzatuv xizmati:", "Служба мониторинга:"),
                        Map.entry("Guruhlar va Mijozlar", "Группы и клиенты"),
                        Map.entry("Kuzatilayotgan guruh", "Отслеживаемая группа"),
                        Map.entry("Tashqi manbalar", "Внешние источники"),
                        Map.entry("Shubhali a'zolar", "Подозрительные"),
                        Map.entry("Shubhali a’zolar", "Подозрительные"),
                        Map.entry("Barcha a'zolar", "Все участники"),
                        Map.entry("Barcha a’zolar", "Все участники"),
                        Map.entry("E’lonni tekshirish", "Проверить объявление"),
                        Map.entry("O‘g‘irlanishga qarshi", "Защита от копирования"),
                        Map.entry("Tuzoq e’lonlar", "Объявления-ловушки"),
                        Map.entry("Bot qora ro‘yxati", "Чёрный список ботов"),
                        Map.entry("Kunlik hisobot", "Ежедневный отчёт"),
                        Map.entry("Web boshqaruv paneli", "Web-панель управления"),
                        Map.entry("Web Panelga kirish", "Войти в Web-панель"),
                        Map.entry("Web Panelni ochish", "Открыть Web-панель"),
                        Map.entry("Web Panelda ochish", "Открыть в Web-панели"),
                        Map.entry("Kuzatuv xizmati", "Служба мониторинга"),
                        Map.entry("Oq ro‘yxat", "Белый список"),
                        Map.entry("Oq ro'yxat", "Белый список"),
                        Map.entry("Sozlamalar", "Настройки"),
                        Map.entry("Yo'riqnoma", "Инструкция"),
                        Map.entry("Statistika", "Статистика"),
                        Map.entry("So'rovlar", "Заявки"),
                        Map.entry("Yangilash", "Обновить"),
                        Map.entry("Bosh menyu", "Главное меню"),
                        Map.entry("Bosh sahifa", "Главная"),
                        Map.entry("Orqaga", "Назад"),
                        Map.entry("Bekor qilish", "Отмена"),
                        Map.entry("Oldingi", "Назад"),
                        Map.entry("Keyingi", "Далее"),
                        Map.entry("Guruhga qo'shish", "Добавить в группу"),
                        Map.entry("Kanalga qo'shish", "Добавить в канал"),
                        Map.entry("Qanday ishlaydi?", "Как это работает?"),
                        Map.entry("Savol-javob (FAQ)", "Вопросы и ответы (FAQ)"),
                        Map.entry("Savol-javob", "Вопросы и ответы"),
                        Map.entry("Namuna ogohlantirish", "Пример уведомления"),
                        Map.entry("Bepul va Premium", "Бесплатно и Premium"),
                        Map.entry("Buyurtma / Audit", "Заказать / Аудит"),
                        Map.entry("Premium so'rash", "Запросить Premium"),
                        Map.entry("Guruh auditi", "Аудит группы"),
                        Map.entry("Xabar chati", "Чат уведомлений"),
                        Map.entry("Guruhni tanlash", "Выбрать группу"),
                        Map.entry("Sizning rolingiz:", "Ваша роль:"),
                        Map.entry("Bot huquqi:", "Права бота:"),
                        Map.entry("Bo‘limni tanlang:", "Выберите раздел:"),
                        Map.entry("Bo'limni tanlang:", "Выберите раздел:"),
                        Map.entry("Boshqaruvchi (CLIENT_ADMIN)", "Управляющий (CLIENT_ADMIN)"),
                        Map.entry("Kuzatuvchi (CLIENT_VIEWER)", "Наблюдатель (CLIENT_VIEWER)"),
                        Map.entry("Oddiy foydalanuvchi (PUBLIC)", "Обычный пользователь (PUBLIC)"),
                        Map.entry("Boshqaruvchi", "Управляющий"),
                        Map.entry("Kuzatuvchi", "Наблюдатель"),
                        Map.entry("Blokdan ochish", "Разблокировать"),
                        Map.entry("Bloklash", "Заблокировать"),
                        Map.entry("Kuzatish 7 kun", "Наблюдать 7 дн."),
                        Map.entry("Noto‘g‘ri", "Ложное"),
                        Map.entry("Cheklangan", "Ограничено"),
                        Map.entry("Bloklangan", "Заблокировано"),
                        Map.entry("Jami ogohlantirishlar:", "Всего уведомлений:"),
                        Map.entry("Faol tashqi manbalar:", "Активные источники:"),
                        Map.entry("Yuborilishi kutilayotgan xabarlar:", "Очередь сообщений:"),
                        Map.entry("Boshqaruvchi ID:", "ID управляющего:"),
                        Map.entry("Ulanish: Doimiy tekshiruv", "Режим: Опрос (Polling)"),
                        Map.entry("Ulanish: Tezkor ulanish", "Режим: Webhook"),
                        Map.entry("Admin (bloklash huquqi bor)", "Админ (есть право блокировки)"),
                        Map.entry("Bloklash huquqi yo'q", "Нет права блокировки"),
                        Map.entry("Admin emas", "Не администратор"),
                        Map.entry("(to'liq boshqaruv)", "(полное управление)"),
                        Map.entry("(faqat ko'rish)", "(только просмотр)"),
                        Map.entry("Rol:", "Роль:"),
                        Map.entry("24 soat", "24 часа"),
                        Map.entry("7 kun", "7 дней"),
                        Map.entry("30 kun", "30 дней"),
                        Map.entry("kutilmoqda", "в очереди"),
                        Map.entry("jarayonda", "в обработке"),
                        Map.entry("xato", "ошибок"),
                        Map.entry("ogohlantirish", "уведомл."),
                        Map.entry("bloklash", "блокировок"),
                        Map.entry("faol", "акт."),
                        Map.entry("jami", "всего"));
        RU_PHRASES = List.copyOf(ru);
    }

    private BotTextCatalog() {}

    private static void put(
            Map<String, Map<BotLanguage, String>> map,
            String key,
            String uzl,
            String uzc,
            String ru) {
        map.put(key, Map.of(BotLanguage.UZL, uzl, BotLanguage.UZC, uzc, BotLanguage.RU, ru));
    }

    public static Set<String> allKeys() {
        return KEYS.keySet();
    }

    public static String t(String key, BotLanguage language) {
        BotLanguage lang = language != null ? language : BotLanguage.UZL;
        Map<BotLanguage, String> variants = KEYS.get(key);
        if (variants == null) {
            return key;
        }
        return variants.getOrDefault(lang, variants.get(BotLanguage.UZL));
    }

    public static String tdlibLabel(TdlibConnectionState state, BotLanguage language) {
        TdlibConnectionState resolved = state != null ? state : TdlibConnectionState.DISABLED;
        return t("tdlib." + resolved.name(), language);
    }

    public static String localizeText(String uzlText, BotLanguage language) {
        if (uzlText == null
                || uzlText.isEmpty()
                || language == null
                || language == BotLanguage.UZL) {
            return uzlText;
        }
        if (language == BotLanguage.UZC) {
            return UzbekCyrillicTransliterator.toCyrillic(uzlText);
        }
        // Check exact full-text matches (FAQ, Pricing, Demo) first
        for (Map<BotLanguage, String> pack : KEYS.values()) {
            if (uzlText.equals(pack.get(BotLanguage.UZL))) {
                return pack.get(BotLanguage.RU);
            }
        }
        String out = uzlText;
        for (Map.Entry<String, String> entry : RU_PHRASES) {
            if (out.contains(entry.getKey())) {
                out = out.replace(entry.getKey(), entry.getValue());
            }
        }
        return out;
    }

    public static String localizeButton(String uzlLabel, BotLanguage language) {
        if (uzlLabel == null
                || uzlLabel.isEmpty()
                || language == null
                || language == BotLanguage.UZL) {
            return uzlLabel;
        }
        if (language == BotLanguage.UZC) {
            return UzbekCyrillicTransliterator.toCyrillic(uzlLabel);
        }
        String out = uzlLabel;
        for (Map.Entry<String, String> entry : RU_PHRASES) {
            if (out.contains(entry.getKey())) {
                out = out.replace(entry.getKey(), entry.getValue());
            }
        }
        return out;
    }
}
