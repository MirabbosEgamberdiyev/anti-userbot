(function () {
  "use strict";

  const STORAGE_KEY = "posbon_admin_lang";

  const DICT = {
    uzl: {
      pageTitle: "PosbonOnline — Xavfsizlik Monitoring va Moderatsiya Platformasi",
      ariaLangSwitcher: "Interfeys tili",
      ariaThemeToggle: "Temani almashtirish",
      ariaToastRegion: "Bildirishnomalar",
      brandTitle: "PosbonOnline",
      brandSub: "Xavfsizlik monitoring va moderatsiya platformasi",
      skipLink: "Asosiy kontentga o‘tish",
      loginTitle: "Boshqaruv paneliga kirish",
      loginSubtitle: "Vakolatli adminlar va mijozlar uchun himoyalangan kirish",
      loginStep1: "Telegramda @PosbonOnlineBot chatiga /web_login (yoki audit uchun /web_login owner) yuboring.",
      loginStep2: "Olingan 10 belgili bir martalik kodni quyida kiriting (5 daqiqa amal qiladi).",
      loginCodeLabel: "Bir martalik kirish kodi",
      loginCodeHint: "Tireli yoki tiresiz yozishingiz mumkin — avtomatik formatlanadi.",
      loginSubmit: "Kod bilan kirish",
      loginKeyToggle: "Yoki mavjud xavfsiz kirish kaliti bilan kirish",
      loginKeyLabel: "Xavfsiz kirish kaliti",
      loginKeySubmit: "Kalit bilan kirish",
      connected: "Ulangan",
      refresh: "Yangilash",
      autoRefresh: "Avto 30s",
      logout: "Chiqish",
      themeToggle: "Yorug‘ / Qorong‘i tema",
      globalSearchPlaceholder: "A’zo ID, @username yoki ism qidirish (/)...",
      navGroupOverview: "Boshqaruv",
      navGroupMonitoring: "Monitoring",
      navGroupPlatform: "Platforma",
      navOverview: "Dashboard",
      navAnalytics: "Statistika",
      navDigest: "Kunlik hisobot",
      navMembers: "Barcha a’zolar",
      navSuspects: "Shubhali a’zolar",
      navSources: "Tashqi manbalar",
      navAntiScraper: "O‘g‘irlanishga qarshi",
      navTenants: "So‘rovlar va Mijozlar",
      navPremium: "Premium va Obunalar",
      navSettings: "Sozlamalar",
      navAudit: "Audit jurnali",
      collapseSidebar: "Menyuni yig‘ish",
      roleDashOwnerTitle: "Platforma boshqaruv markazi (Executive)",
      roleDashOwnerSub: "Barcha mijozlar, faol guruhlar, xavf tahlili va tizim salomatligi",
      roleDashAdminTitle: "Operatsion monitoring markazi",
      roleDashAdminSub: "Kuzatilayotgan guruhlar, shubhali profillar va moderatsiya nazorati",
      roleDashClientAdminTitle: "Guruh himoya markazi (Boshqaruvchi)",
      roleDashClientAdminSub: "Guruhingiz a’zolari, xavf signallari va tasdiqlangan moderatsiya",
      roleDashClientViewerTitle: "Guruh tahlil markazi (Faqat ko‘rish)",
      roleDashClientViewerSub: "Guruhingiz bo‘yicha real vaqtli statistika, hisobot va nomzodlar",
      ovGroup: "Kuzatilayotgan guruh",
      ovWorker: "Tashqi kuzatuv (TDLib)",
      ovSources: "Faol tashqi manbalar",
      ovOutbox: "Kutilayotgan xabarlar",
      kpiAlerts: "Jami ogohlantirishlar",
      kpiHighCrit: "Juda yuqori / Yuqori xavf",
      kpiBans: "Bloklanganlar (tasdiqli)",
      kpiFp: "Noto‘g‘ri signal (FP)",
      chartRiskDist: "Xavf darajasi taqsimoti",
      chartDailyTrend: "Kunlik ogohlantirish va moderatsiya trendi",
      chartDecisions: "Moderatsiya qarorlari tarkibi",
      chartTopSources: "Tashqi manbalar bo‘yicha sizishlar",
      recentModeration: "So‘nggi moderatsiya amallari",
      noData: "Tanlangan davrda ma’lumot topilmadi.",
      digestTitle: "24 soatlik kunlik hisobot",
      digestSub: "Oxirgi 24 soat ichidagi xavfli holatlar, qarorlar va tashqi mosliklar",
      digestSuspectsTitle: "Oxirgi 24 soatdagi shubhali profillar",
      digestEmpty: "Oxirgi 24 soatda o‘rtacha yoki yuqori xavfli yangi profil qayd etilmadi.",
      exportCsv: "CSV eksport",
      exportSuccess: "CSV fayl yuklab olindi.",
      logoutSuccess: "Sessiya serverda yakunlandi.",
      period24h: "24 soat",
      period7d: "7 kun",
      period14d: "14 kun",
      period30d: "30 kun",
      riskCritical: "Juda yuqori",
      riskHigh: "Yuqori",
      riskMedium: "O‘rtacha",
      riskLow: "Past",
      tdlib_DISABLED: "O‘chirilgan",
      tdlib_DISCONNECTED: "Uzilgan",
      tdlib_CONNECTING: "Ulanmoqda",
      tdlib_AWAITING_OTP: "OTP kutilmoqda",
      tdlib_AWAITING_2FA: "2FA kutilmoqda",
      tdlib_CONNECTED: "Ulangan",
      tdlib_ERROR: "Xatolik",
      humanInLoopBanner: "PosbonOnline hech qachon avtomatik bloklamaydi — barcha choralar faqat aniq dalil va inson tasdig‘i bilan bajariladi.",
      deepLinkDenied: "Sizda ushbu guruh ma’lumotlarini ko‘rish huquqi yo‘q.",
      panelMembersTitle: "Barcha a’zolar",
      panelSuspectsTitle: "Shubhali a’zolar",
      panelSourcesTitle: "Tashqi kuzatiladigan manbalar",
      panelAntiScraperTitle: "O‘g‘irlanishga qarshi himoya markazi",
      panelTenantsTitle: "So‘rovlar, Guruhlar va Mijozlar",
      panelSettingsTitle: "Aniqlash sozlamalari",
      panelAuditTitle: "Admin Audit jurnali",
      panelPremiumTitle: "Premium so‘rovlar va Obunalar",
      panelPremiumSub: "Platforma egasi tomonidan tasdiqlanadigan Premium va Audit obunalari boshqaruvi",
      feedbackSectionTitle: "Aniqlash aniqligi bahosi (Inson tekshiruvi)",
      feedbackConfirmed: "Haqiqiy shubhali",
      feedbackFalsePositive: "Xato signal (FP)",
      feedbackNeedsReview: "Qayta tekshirish",
      feedbackInsufficient: "Dalil yetarli emas",
      feedbackSaved: "Tekshiruv xulosasi saqlandi.",
      filterAll: "Barchasi",
      filterActive: "Faol",
      filterNew24: "Yangi 24 soat",
      filterNew7d: "Yangi 7 kun",
      filterSuspicious: "Shubhalilar",
      filterMuted: "Cheklangan",
      filterBanned: "Bloklangan",
      filterLeft: "Chiqib ketgan",
      filterWhitelisted: "Oq ro‘yxat",
      colMember: "A’zo / Username",
      colStatus: "Holat",
      colRisk: "Xavf",
      colMessages: "Xabarlar",
      colLastSeen: "Oxirgi faollik",
      colActions: "Amallar",
      actDetail: "Tafsilot",
      actBan: "Bloklash",
      actUnban: "Blokdan ochish",
      actMute: "Cheklash",
      actUnmute: "Ruxsat berish",
      actFalsePositive: "Xato",
      emptyMembersFilter: "Ushbu filtrda a’zolar topilmadi",
      emptySuspectsFilter: "Qidiruv shartiga mos a’zolar topilmadi",
      emptySuspectsNone: "Shubhali a’zolar topilmadi",
      clearFilters: "Filtrlarni tozalash",
      bulkMute24: "Cheklash 24 soat",
      bulkWatch: "Kuzatish",
      bulkCancel: "Bekor",
      loadMore: "Yana yuklash",
      confirmDefaultTitle: "Amalni tasdiqlash",
    },
    uzc: {
      pageTitle: "PosbonOnline — Хавфсизлик Мониторинг ва Модерация Платформаси",
      ariaLangSwitcher: "Интерфейс тили",
      ariaThemeToggle: "Темани алмаштириш",
      ariaToastRegion: "Билдиришномалар",
      brandTitle: "PosbonOnline",
      brandSub: "Хавфсизлик мониторинг ва модерация платформаси",
      skipLink: "Асосий контентга ўтиш",
      loginTitle: "Бошқарув панелига кириш",
      loginSubtitle: "Ваколатли админлар ва мижозлар учун ҳимояланган кириш",
      loginStep1: "Телеграмда @PosbonOnlineBot чатига /web_login (ёки аудит учун /web_login owner) юборинг.",
      loginStep2: "Олинган 10 белгили бир марталик кодни қуйида киритинг (5 дақиқа амал қилади).",
      loginCodeLabel: "Бир марталик кириш коди",
      loginCodeHint: "Тирели ёки тиресиз ёзишингиз мумкин — автоматик форматланади.",
      loginSubmit: "Код билан кириш",
      loginKeyToggle: "Ёки мавжуд хавфсиз кириш калити билан кириш",
      loginKeyLabel: "Хавфсиз кириш калити",
      loginKeySubmit: "Калит билан кириш",
      connected: "Уланган",
      refresh: "Янгилаш",
      autoRefresh: "Авто 30с",
      logout: "Чиқиш",
      themeToggle: "Ёруғ / Қоронғи тема",
      globalSearchPlaceholder: "Аъзо ID, @username ёки исм қидириш (/)...",
      navGroupOverview: "Бошқарув",
      navGroupMonitoring: "Мониторинг",
      navGroupPlatform: "Платформа",
      navOverview: "Дашборд",
      navAnalytics: "Статистика",
      navDigest: "Кунлик ҳисобот",
      navMembers: "Барча аъзолар",
      navSuspects: "Шубҳали аъзолар",
      navSources: "Ташқи манбалар",
      navAntiScraper: "Ўғирланишга қарши",
      navTenants: "Сўровлар ва Мижозлар",
      navPremium: "Премиум ва Обуналар",
      navSettings: "Созламалар",
      navAudit: "Аудит журнали",
      collapseSidebar: "Менюни йиғиш",
      roleDashOwnerTitle: "Платформа бошқарув маркази",
      roleDashOwnerSub: "Барча мижозлар, фаол гуруҳлар, хавф таҳлили ва тизим саломатлиги",
      roleDashAdminTitle: "Операцион мониторинг маркази",
      roleDashAdminSub: "Кузатилаётган гуруҳлар, шубҳали профиллар ва модерация назорати",
      roleDashClientAdminTitle: "Гуруҳ ҳимоя маркази (Бошқарувчи)",
      roleDashClientAdminSub: "Гуруҳингиз аъзолари, хавф сигналлари ва тасдиқланган модерация",
      roleDashClientViewerTitle: "Гуруҳ таҳлил маркази (Фақат кўриш)",
      roleDashClientViewerSub: "Гуруҳингиз бўйича реал вақтли статистика, ҳисобот ва номзодлар",
      ovGroup: "Кузатилаётган гуруҳ",
      ovWorker: "Ташқи кузатув (TDLib)",
      ovSources: "Фаол ташқи манбалар",
      ovOutbox: "Кутилаётган хабарлар",
      kpiAlerts: "Жами огоҳлантиришлар",
      kpiHighCrit: "Жуда юқори / Юқори хавф",
      kpiBans: "Блокланганлар (тасдиқли)",
      kpiFp: "Нотўғри сигнал (FP)",
      chartRiskDist: "Хавф даражаси тақсимоти",
      chartDailyTrend: "Кунлик огоҳлантириш ва модерация тренди",
      chartDecisions: "Модерация қарорлари таркиби",
      chartTopSources: "Ташқи манбалар бўйича сизишлар",
      recentModeration: "Сўнгги модерация амаллари",
      noData: "Танланган даврда маълумот топилмади.",
      digestTitle: "24 соатлик кунлик ҳисобот",
      digestSub: "Охирги 24 соат ичидаги хавфли ҳолатлар, қарорлар ва ташқи мосликлар",
      digestSuspectsTitle: "Охирги 24 соатдаги шубҳали профиллар",
      digestEmpty: "Охирги 24 соатда ўртача ёки юқори хавфли янги профил қайд этилмади.",
      exportCsv: "CSV экспорт",
      exportSuccess: "CSV файл юклаб олинди.",
      logoutSuccess: "Сессия серверда якунланди.",
      period24h: "24 соат",
      period7d: "7 кун",
      period14d: "14 кун",
      period30d: "30 кун",
      riskCritical: "Жуда юқори",
      riskHigh: "Юқори",
      riskMedium: "Ўртача",
      riskLow: "Паст",
      tdlib_DISABLED: "Ўчирилган",
      tdlib_DISCONNECTED: "Узилган",
      tdlib_CONNECTING: "Уланмоқда",
      tdlib_AWAITING_OTP: "OTP кутилмоқда",
      tdlib_AWAITING_2FA: "2FA кутилмоқда",
      tdlib_CONNECTED: "Уланган",
      tdlib_ERROR: "Хатолик",
      humanInLoopBanner: "PosbonOnline ҳеч қачон автоматик блокламайди — барча чоралар фақат аниқ далил ва инсон тасдиғи билан бажарилади.",
      deepLinkDenied: "Сизда ушбу гуруҳ маълумотларини кўриш ҳуқуқи йўқ.",
      panelMembersTitle: "Барча аъзолар",
      panelSuspectsTitle: "Шубҳали аъзолар",
      panelSourcesTitle: "Ташқи кузатиладиган манбалар",
      panelAntiScraperTitle: "Ўғирланишга қарши ҳимоя маркази",
      panelTenantsTitle: "Сўровлар, Гуруҳлар ва Мижозлар",
      panelSettingsTitle: "Аниқлаш созламалари",
      panelAuditTitle: "Админ Аудит журнали",
      panelPremiumTitle: "Премиум сўровлар ва Обуналар",
      panelPremiumSub: "Платформа эгаси томонидан тасдиқланадиган Премиум ва Аудит обуналари бошқаруви",
      feedbackSectionTitle: "Аниқлаш аниқлиги баҳоси (Инсон текшируви)",
      feedbackConfirmed: "Ҳақиқий шубҳали",
      feedbackFalsePositive: "Хато сигнал (FP)",
      feedbackNeedsReview: "Қайта текшириш",
      feedbackInsufficient: "Далил етарли эмас",
      feedbackSaved: "Текширув хулосаси сақланди.",
      filterAll: "Барчаси",
      filterActive: "Фаол",
      filterNew24: "Янги 24 соат",
      filterNew7d: "Янги 7 кун",
      filterSuspicious: "Шубҳалилар",
      filterMuted: "Чекланган",
      filterBanned: "Блокланган",
      filterLeft: "Чиқиб кетган",
      filterWhitelisted: "Оқ рўйхат",
      colMember: "Аъзо / Username",
      colStatus: "Ҳолат",
      colRisk: "Хавф",
      colMessages: "Хабарлар",
      colLastSeen: "Охирги фаоллик",
      colActions: "Амаллар",
      actDetail: "Тафсилот",
      actBan: "Блоклаш",
      actUnban: "Блокдан очиш",
      actMute: "Чеклаш",
      actUnmute: "Рухсат бериш",
      actFalsePositive: "Хато",
      emptyMembersFilter: "Ушбу филтрда аъзолар топилмади",
      emptySuspectsFilter: "Қидирув шартига мос аъзолар топилмади",
      emptySuspectsNone: "Шубҳали аъзолар топилмади",
      clearFilters: "Филтрларни тозалаш",
      bulkMute24: "Чеклаш 24 соат",
      bulkWatch: "Кузатиш",
      bulkCancel: "Бекор",
      loadMore: "Яна юклаш",
      confirmDefaultTitle: "Амални тасдиқлаш",
    },
    ru: {
      pageTitle: "PosbonOnline — Платформа мониторинга безопасности и модерации",
      ariaLangSwitcher: "Язык интерфейса",
      ariaThemeToggle: "Переключить тему",
      ariaToastRegion: "Уведомления",
      brandTitle: "PosbonOnline",
      brandSub: "Платформа мониторинга безопасности и модерации",
      skipLink: "Перейти к основному содержимому",
      loginTitle: "Вход в панель управления",
      loginSubtitle: "Защищённый вход для уполномоченных администраторов и клиентов",
      loginStep1: "Отправьте /web_login (или /web_login owner для журнала аудита) в чат @PosbonOnlineBot в Telegram.",
      loginStep2: "Введите полученный 10-значный одноразовый код ниже (действует 5 минут).",
      loginCodeLabel: "Одноразовый код входа",
      loginCodeHint: "Можно вводить с дефисом или без — формат применится автоматически.",
      loginSubmit: "Войти по коду",
      loginKeyToggle: "Или войти по существующему ключу доступа",
      loginKeyLabel: "Ключ доступа",
      loginKeySubmit: "Войти по ключу",
      connected: "Подключено",
      refresh: "Обновить",
      autoRefresh: "Авто 30с",
      logout: "Выход",
      themeToggle: "Светлая / Тёмная тема",
      globalSearchPlaceholder: "Поиск по ID, @username или имени (/)...",
      navGroupOverview: "Управление",
      navGroupMonitoring: "Мониторинг",
      navGroupPlatform: "Платформа",
      navOverview: "Дашборд",
      navAnalytics: "Статистика",
      navDigest: "Ежедневный отчёт",
      navMembers: "Все участники",
      navSuspects: "Подозрительные",
      navSources: "Внешние источники",
      navAntiScraper: "Защита от копирования",
      navTenants: "Заявки и клиенты",
      navPremium: "Премиум и подписки",
      navSettings: "Настройки",
      navAudit: "Журнал аудита",
      collapseSidebar: "Свернуть меню",
      roleDashOwnerTitle: "Центр управления платформой (Executive)",
      roleDashOwnerSub: "Все клиенты, активные группы, аналитика угроз и состояние сервисов",
      roleDashAdminTitle: "Операционный центр мониторинга",
      roleDashAdminSub: "Отслеживаемые группы, подозрительные профили и контроль модерации",
      roleDashClientAdminTitle: "Центр защиты группы (Управляющий)",
      roleDashClientAdminSub: "Участники вашей группы, сигналы риска и подтверждённая модерация",
      roleDashClientViewerTitle: "Аналитика группы (Только просмотр)",
      roleDashClientViewerSub: "Актуальная статистика, отчёты и кандидаты по вашей группе",
      ovGroup: "Отслеживаемая группа",
      ovWorker: "Внешний мониторинг (TDLib)",
      ovSources: "Активные источники",
      ovOutbox: "Очередь сообщений",
      kpiAlerts: "Всего уведомлений",
      kpiHighCrit: "Критический / Высокий риск",
      kpiBans: "Заблокировано (подтверждено)",
      kpiFp: "Ложные срабатывания (FP)",
      chartRiskDist: "Распределение по уровню риска",
      chartDailyTrend: "Дневная динамика угроз и модерации",
      chartDecisions: "Структура решений модерации",
      chartTopSources: "Совпадения по внешним источникам",
      recentModeration: "Последние действия модерации",
      noData: "Нет данных за выбранный период.",
      digestTitle: "Ежедневный отчёт за 24 часа",
      digestSub: "События риска, решения модерации и внешние совпадения за последние 24 часа",
      digestSuspectsTitle: "Подозрительные профили за 24 часа",
      digestEmpty: "За последние 24 часа новых профилей со средним или высоким риском не зафиксировано.",
      exportCsv: "Экспорт CSV",
      exportSuccess: "CSV-файл скачан.",
      logoutSuccess: "Сессия завершена на сервере.",
      period24h: "24 часа",
      period7d: "7 дней",
      period14d: "14 дней",
      period30d: "30 дней",
      riskCritical: "Критический",
      riskHigh: "Высокий",
      riskMedium: "Средний",
      riskLow: "Низкий",
      tdlib_DISABLED: "Отключён",
      tdlib_DISCONNECTED: "Отсоединён",
      tdlib_CONNECTING: "Подключение",
      tdlib_AWAITING_OTP: "Ожидание OTP",
      tdlib_AWAITING_2FA: "Ожидание 2FA",
      tdlib_CONNECTED: "Подключён",
      tdlib_ERROR: "Ошибка",
      humanInLoopBanner: "PosbonOnline никогда не блокирует автоматически — все меры применяются только по доказательствам и после подтверждения человеком.",
      deepLinkDenied: "У вас нет доступа к данным этой группы.",
      panelMembersTitle: "Все участники",
      panelSuspectsTitle: "Подозрительные участники",
      panelSourcesTitle: "Внешние отслеживаемые источники",
      panelAntiScraperTitle: "Центр защиты от копирования",
      panelTenantsTitle: "Заявки, группы и клиенты",
      panelSettingsTitle: "Настройки обнаружения",
      panelAuditTitle: "Журнал аудита администратора",
      panelPremiumTitle: "Заявки Премиум и подписки",
      panelPremiumSub: "Управление заявками и подписками с ручным подтверждением владельца платформы",
      feedbackSectionTitle: "Оценка точности обнаружения (Проверка человеком)",
      feedbackConfirmed: "Подтверждено",
      feedbackFalsePositive: "Ложный сигнал (FP)",
      feedbackNeedsReview: "Нужна проверка",
      feedbackInsufficient: "Мало данных",
      feedbackSaved: "Оценка проверки сохранена.",
      filterAll: "Все",
      filterActive: "Активные",
      filterNew24: "Новые 24ч",
      filterNew7d: "Новые 7д",
      filterSuspicious: "Подозрительные",
      filterMuted: "Ограниченные",
      filterBanned: "Заблокированные",
      filterLeft: "Вышедшие",
      filterWhitelisted: "Белый список",
      colMember: "Участник / Username",
      colStatus: "Статус",
      colRisk: "Риск",
      colMessages: "Сообщения",
      colLastSeen: "Последняя активность",
      colActions: "Действия",
      actDetail: "Подробнее",
      actBan: "Заблокировать",
      actUnban: "Разблокировать",
      actMute: "Ограничить",
      actUnmute: "Снять ограничение",
      actFalsePositive: "Ложный",
      emptyMembersFilter: "Участники по данному фильтру не найдены",
      emptySuspectsFilter: "По запросу участники не найдены",
      emptySuspectsNone: "Подозрительных участников не найдено",
      clearFilters: "Сбросить фильтры",
      bulkMute24: "Ограничить 24ч",
      bulkWatch: "Наблюдать",
      bulkCancel: "Отмена",
      loadMore: "Загрузить ещё",
      confirmDefaultTitle: "Подтверждение действия",
    },
  };

  let currentLang = loadInitialLang();

  function loadInitialLang() {
    try {
      const saved = localStorage.getItem(STORAGE_KEY);
      if (saved && DICT[saved]) {
        return saved;
      }
    } catch (_) {
      // ignore storage errors
    }
    return "uzl";
  }

  function getLang() {
    return currentLang;
  }

  function setLang(lang) {
    if (!DICT[lang]) {
      return currentLang;
    }
    currentLang = lang;
    try {
      localStorage.setItem(STORAGE_KEY, lang);
    } catch (_) {
      // ignore
    }
    document.documentElement.lang = lang === "ru" ? "ru" : "uz";
    applyDomTranslations();
    return currentLang;
  }

  function t(key, fallback) {
    const pack = DICT[currentLang] || DICT.uzl;
    if (Object.prototype.hasOwnProperty.call(pack, key)) {
      return pack[key];
    }
    if (Object.prototype.hasOwnProperty.call(DICT.uzl, key)) {
      return DICT.uzl[key];
    }
    return fallback !== undefined ? fallback : key;
  }

  function tdlibStateLabel(state) {
    const code = String(state || "DISABLED").toUpperCase();
    return t("tdlib_" + code, code);
  }

  function applyDomTranslations() {
    document.title = t("pageTitle", document.title);
    const nodes = document.querySelectorAll("[data-i18n]");
    for (const node of nodes) {
      const key = node.getAttribute("data-i18n");
      if (key) {
        node.textContent = t(key, node.textContent);
      }
    }
    const placeholders = document.querySelectorAll("[data-i18n-placeholder]");
    for (const node of placeholders) {
      const key = node.getAttribute("data-i18n-placeholder");
      if (key) {
        node.setAttribute("placeholder", t(key, node.getAttribute("placeholder") || ""));
      }
    }
    const ariaNodes = document.querySelectorAll("[data-i18n-aria-label]");
    for (const node of ariaNodes) {
      const key = node.getAttribute("data-i18n-aria-label");
      if (key) {
        node.setAttribute("aria-label", t(key, node.getAttribute("aria-label") || ""));
      }
    }
    const titleNodes = document.querySelectorAll("[data-i18n-title]");
    for (const node of titleNodes) {
      const key = node.getAttribute("data-i18n-title");
      if (key) {
        node.setAttribute("title", t(key, node.getAttribute("title") || ""));
      }
    }
    const btns = document.querySelectorAll("[data-lang-choice]");
    for (const btn of btns) {
      const active = btn.getAttribute("data-lang-choice") === currentLang;
      btn.classList.toggle("is-active", active);
      btn.setAttribute("aria-pressed", active ? "true" : "false");
    }
  }

  window.PosbonI18n = {
    getLang,
    setLang,
    t,
    tdlibStateLabel,
    applyDomTranslations,
    languages: ["uzl", "uzc", "ru"],
  };
})();
