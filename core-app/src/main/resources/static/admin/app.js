(function () {
  "use strict";

  const TOKEN_KEY = "anti_userbot_jwt";
  const ROLE_KEY = "anti_userbot_role";
  const SUB_KEY = "anti_userbot_sub";
  const EXP_KEY = "anti_userbot_exp";
  const THEME_KEY = "anti_userbot_theme";
  const SIDEBAR_KEY = "posbon_sidebar_collapsed";
  const AUTO_REFRESH_MS = 30_000;
  const SUSPECTS_PAGE_SIZE = 30;
  const SVG_NS = "http://www.w3.org/2000/svg";

  const SIGNAL_META = {
    A1: { label: "E'lon nusxalangan", group: "a" },
    A2: { label: "Manbada tezkor nusxalash", group: "a" },
    A3: { label: "Avtomatik tezkor nusxa", group: "a" },
    B1: { label: "Ommaviy kirish to'lqini", group: "b" },
    B2: { label: "Ko'p manbali sizish", group: "b" },
    C1: { label: "Profilda tashqi havola", group: "c" },
    C2: { label: "Yangi / kuchsiz profil", group: "c" },
  };

  const DECISION_META = {
    BAN: {
      title: "A'zoni bloklash",
      button: "Ha, bloklash",
      buttonClass: "btn-danger",
      iconClass: "is-danger",
      showDuration: true,
      warning: "A'zo kuzatilayotgan guruhdan chiqariladi. Doimiy yoki muddatli bloklashni tanlashingiz mumkin.",
      defaultReason: "Web panel orqali bloklash",
    },
    UNBAN: {
      title: "Blokdan chiqarish",
      button: "Ha, blokdan chiqarish",
      buttonClass: "btn-ok",
      iconClass: "is-warn",
      showDuration: false,
      warning: "A'zoning guruhga qaytish cheklovi olib tashlanadi.",
      defaultReason: "Web panel orqali blokdan chiqarish",
    },
    MUTE: {
      title: "Yozishni cheklash",
      button: "Ha, cheklash",
      buttonClass: "btn-danger",
      iconClass: "is-warn",
      showDuration: true,
      warning: "A'zo tanlangan muddat davomida guruhga xabar va media yubora olmaydi.",
      defaultReason: "Web panel orqali yozishni cheklash",
    },
    UNMUTE: {
      title: "Yozishga ruxsat berish",
      button: "Ha, ruxsat berish",
      buttonClass: "btn-ok",
      iconClass: "",
      showDuration: false,
      warning: "A'zoning guruhda xabar yuborish huquqi to'liq tiklanadi.",
      defaultReason: "Web panel orqali ruxsat berish",
    },
    KICK: {
      title: "Guruhdan chiqarib yuborish",
      button: "Ha, chiqarib yuborish",
      buttonClass: "btn-danger",
      iconClass: "is-danger",
      showDuration: false,
      warning: "A'zo guruhdan chiqariladi, lekin keyinchalik taklif havolasi bilan qayta kirishi mumkin.",
      defaultReason: "Web panel orqali chiqarib yuborish",
    },
    WATCH: {
      title: "Jim kuzatish (7 kun)",
      button: "Kuzatishda qoldirish",
      buttonClass: "btn-primary",
      iconClass: "",
      showDuration: false,
      warning: "",
      defaultReason: "Web panel — 7 kunlik jim kuzatuv",
    },
    FALSE_POSITIVE: {
      title: "Xato signal — Oq ro'yxatga qo'shish",
      button: "Oq ro'yxatga qo'shish",
      buttonClass: "btn-primary",
      iconClass: "",
      showDuration: false,
      warning: "A'zo oq ro'yxatga qo'shiladi; kuchsiz shubha belgilari bostiriladi, faqat aniq nusxa ko'chirish dalili chiqsa ogohlantiriladi.",
      defaultReason: "Web panel — oq ro'yxat",
    },
  };

  const STATUS_LABELS = {
    MEMBER: "Faol",
    KICKED: "Bloklangan",
    LEFT: "Chiqib ketgan",
    RESTRICTED: "Cheklangan",
    ADMINISTRATOR: "Admin",
    CREATOR: "Guruh egasi",
    UNKNOWN: "Noma'lum",
    ACTIVE: "Faol",
    WAITING_ADMIN: "Admin huquqi kutilmoqda",
    PENDING_APPROVAL: "Tasdiq kutilmoqda",
    PAUSED: "To'xtatilgan",
    REJECTED: "Rad etilgan",
    UNLINKED: "Uzilgan",
    REMOVED: "O'chirilgan",
  };

  const RISK_LABELS = {
    CRITICAL: "Juda xavfli",
    HIGH: "Xavfli",
    MEDIUM: "O'rtacha",
    LOW: "Xavfsiz",
  };

  const ROLE_LABELS = {
    OWNER: "Loyiha egasi",
    ADMIN: "Bosh admin",
    VIEWER: "Kuzatuvchi",
    CLIENT_ADMIN: "Boshqaruvchi",
    CLIENT_VIEWER: "Kuzatuvchi",
  };

  function riskText(level) {
    return RISK_LABELS[level] || level || "Xavfsiz";
  }

  function roleText(role) {
    return ROLE_LABELS[role] || role || "";
  }

  const timeOnlyFormatter = new Intl.DateTimeFormat("uz-UZ", {
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
  });

  const el = (id) => document.getElementById(id);

  function i18nT(key, fallback) {
    return window.PosbonI18n ? window.PosbonI18n.t(key, fallback) : (fallback || key);
  }

  const state = {
    activeTab: "overview",
    analyticsDays: 7,
    analyticsData: null,
    digestData: null,
    chats: [],
    activeChatId: null,
    activeChatRole: null,
    tenantStatusFilter: "ALL",
    memberFilter: "ALL",
    membersItems: [],
    membersNextCursor: null,
    membersLoading: false,
    selectedMemberIds: new Set(),
    clientsChatId: null,
    clientsItems: [],
    statsDays: 7,
    suspectsLevel: "",
    suspectsItems: [],
    suspectsNextCursor: null,
    suspectsLoading: false,
    sourcesItems: [],
    settingsEtag: null,
    settingsVersion: null,
    settingsSnapshot: null,
    auditItems: [],
    currentMemberId: null,
    autoRefreshEnabled: false,
    autoRefreshTimer: null,
    sessionTimer: null,
    sessionExpiryWarned: false,
    retryCountdownTimer: null,
    pendingConfirmHandler: null,
    confirmBusy: false,
  };

  // =========================================================================
  // Theme & Helpers
  // =========================================================================

  function initTheme() {
    const saved = safeLocalGet(THEME_KEY);
    if (saved === "dark" || saved === "light") {
      document.documentElement.dataset.theme = saved;
    }
  }

  function effectiveTheme() {
    const explicit = document.documentElement.dataset.theme;
    if (explicit === "dark" || explicit === "light") {
      return explicit;
    }
    return window.matchMedia && window.matchMedia("(prefers-color-scheme: light)").matches
      ? "light"
      : "dark";
  }

  function toggleTheme() {
    const next = effectiveTheme() === "dark" ? "light" : "dark";
    document.documentElement.dataset.theme = next;
    safeLocalSet(THEME_KEY, next);
  }

  function safeLocalGet(key) {
    try {
      return localStorage.getItem(key);
    } catch (ignored) {
      return null;
    }
  }

  function safeLocalSet(key, value) {
    try {
      localStorage.setItem(key, value);
    } catch (ignored) {
      // ignore storage quota / private mode errors
    }
  }

  function newIdempotencyKey() {
    if (typeof crypto !== "undefined" && typeof crypto.randomUUID === "function") {
      return crypto.randomUUID();
    }
    return "web-" + Date.now().toString(36) + "-" + Math.random().toString(36).slice(2, 12);
  }

  function isSafeHttpsUrl(value) {
    if (typeof value !== "string" || !value.startsWith("https://")) {
      return false;
    }
    try {
      const parsed = new URL(value);
      return parsed.protocol === "https:";
    } catch (ignored) {
      return false;
    }
  }

  function isSafeTelegramUsername(value) {
    return typeof value === "string" && /^[A-Za-z0-9_]{3,64}$/.test(value);
  }

  function createSvgIcon(kind) {
    const svg = document.createElementNS(SVG_NS, "svg");
    svg.setAttribute("viewBox", "0 0 24 24");
    svg.setAttribute("width", "14");
    svg.setAttribute("height", "14");
    svg.setAttribute("fill", "none");
    svg.setAttribute("stroke", "currentColor");
    svg.setAttribute("stroke-width", "2");
    svg.setAttribute("stroke-linecap", "round");
    svg.setAttribute("stroke-linejoin", "round");
    svg.setAttribute("aria-hidden", "true");

    const add = (tag, attrs) => {
      const node = document.createElementNS(SVG_NS, tag);
      for (const [k, v] of Object.entries(attrs)) {
        node.setAttribute(k, String(v));
      }
      svg.appendChild(node);
    };

    if (kind === "copy") {
      add("rect", { x: 9, y: 9, width: 13, height: 13, rx: 2, ry: 2 });
      add("path", { d: "M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1" });
    } else if (kind === "check") {
      add("polyline", { points: "20 6 9 17 4 12" });
    } else if (kind === "external") {
      add("path", { d: "M18 13v6a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h6" });
      add("polyline", { points: "15 3 21 3 21 9" });
      add("line", { x1: 10, y1: 14, x2: 21, y2: 3 });
    } else if (kind === "alert") {
      svg.setAttribute("width", "20");
      svg.setAttribute("height", "20");
      add("path", {
        d: "M10.29 3.86L1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z",
      });
      add("line", { x1: 12, y1: 9, x2: 12, y2: 13 });
      add("line", { x1: 12, y1: 17, x2: 12.01, y2: 17 });
    } else if (kind === "shield") {
      svg.setAttribute("width", "20");
      svg.setAttribute("height", "20");
      add("path", { d: "M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z" });
    }
    return svg;
  }

  function pad2(n) {
    return String(n).padStart(2, "0");
  }

  function formatExactDate(iso) {
    if (!iso) {
      return "-";
    }
    const d = new Date(iso);
    if (Number.isNaN(d.getTime())) {
      return String(iso);
    }
    return (
      pad2(d.getDate()) +
      "." +
      pad2(d.getMonth() + 1) +
      " " +
      pad2(d.getHours()) +
      ":" +
      pad2(d.getMinutes())
    );
  }

  function formatFullDate(iso) {
    if (!iso) {
      return "-";
    }
    const d = new Date(iso);
    if (Number.isNaN(d.getTime())) {
      return String(iso);
    }
    return (
      pad2(d.getDate()) +
      "." +
      pad2(d.getMonth() + 1) +
      "." +
      d.getFullYear() +
      " " +
      pad2(d.getHours()) +
      ":" +
      pad2(d.getMinutes()) +
      ":" +
      pad2(d.getSeconds())
    );
  }

  function formatRelativeTime(iso) {
    if (!iso) {
      return "";
    }
    const d = new Date(iso);
    if (Number.isNaN(d.getTime())) {
      return "";
    }
    const diffSec = Math.floor((Date.now() - d.getTime()) / 1000);
    if (diffSec < 0) {
      return "hozirgina";
    }
    if (diffSec < 45) {
      return "hozirgina";
    }
    if (diffSec < 3600) {
      return Math.floor(diffSec / 60) + " daqiqa oldin";
    }
    if (diffSec < 86400) {
      return Math.floor(diffSec / 3600) + " soat oldin";
    }
    const days = Math.floor(diffSec / 86400);
    if (days < 30) {
      return days + " kun oldin";
    }
    return Math.floor(days / 30) + " oy oldin";
  }

  function formatRelativeWithExact(iso) {
    if (!iso) {
      return "-";
    }
    const rel = formatRelativeTime(iso);
    const exact = formatExactDate(iso);
    return rel ? rel + " · " + exact : exact;
  }

  function makePill(text, variant) {
    const span = document.createElement("span");
    span.className = "pill" + (variant ? " pill-" + variant.toLowerCase() : "");
    span.textContent = text;
    return span;
  }

  function makeButton(label, className, onClick, disabled) {
    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = "btn " + className;
    btn.textContent = label;
    if (disabled) {
      btn.disabled = true;
    }
    if (onClick) {
      btn.addEventListener("click", onClick);
    }
    return btn;
  }

  function setButtonBusy(btn, busy, busyLabel) {
    if (!btn) {
      return;
    }
    if (busy) {
      if (!btn.dataset.origLabel) {
        btn.dataset.origLabel = btn.textContent;
      }
      btn.disabled = true;
      btn.classList.add("is-busy");
      if (busyLabel) {
        btn.textContent = busyLabel;
      }
    } else {
      btn.disabled = false;
      btn.classList.remove("is-busy");
      if (btn.dataset.origLabel) {
        btn.textContent = btn.dataset.origLabel;
        delete btn.dataset.origLabel;
      }
    }
  }

  async function copyToClipboard(text, label) {
    const value = String(text);
    try {
      if (navigator.clipboard && navigator.clipboard.writeText) {
        await navigator.clipboard.writeText(value);
      } else {
        const ta = document.createElement("textarea");
        ta.value = value;
        ta.className = "sr-only";
        document.body.appendChild(ta);
        ta.select();
        document.execCommand("copy");
        ta.remove();
      }
      showToast((label || "Matn") + " nusxalandi: " + value, "success");
    } catch (ignored) {
      showToast("Nusxalab bo'lmadi", "error");
    }
  }

  function makeCopyButton(value, label) {
    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = "btn-copy";
    btn.title = (label || "Nusxalash") + " — nusxalash";
    btn.setAttribute("aria-label", (label || "Qiymat") + "ni nusxalash");
    btn.appendChild(createSvgIcon("copy"));
    btn.addEventListener("click", (e) => {
      e.stopPropagation();
      copyToClipboard(value, label);
    });
    return btn;
  }

  function makeIdInline(value, label, isMono) {
    const wrap = document.createElement("span");
    wrap.className = "id-inline" + (isMono ? " mono tabular-nums" : "");
    const span = document.createElement("span");
    span.textContent = String(value);
    wrap.appendChild(span);
    wrap.appendChild(makeCopyButton(value, label));
    return wrap;
  }

  function showToast(message, type) {
    if (!message) {
      return;
    }
    const container = el("toastContainer");
    // Mount inside the topmost open modal <dialog> so toasts always paint above its backdrop.
    const topHost =
      el("confirmDialog") && el("confirmDialog").open
        ? el("confirmDialog")
        : el("memberDialog") && el("memberDialog").open
          ? el("memberDialog")
          : document.body;
    if (container.parentElement !== topHost) {
      topHost.appendChild(container);
    }
    const toast = document.createElement("div");
    const kind = type || "info";
    toast.className = "toast toast-" + kind;
    toast.setAttribute("role", kind === "error" ? "alert" : "status");

    const text = document.createElement("span");
    text.textContent = message;

    const closeBtn = document.createElement("button");
    closeBtn.type = "button";
    closeBtn.className = "toast-close";
    closeBtn.setAttribute("aria-label", "Yopish");
    closeBtn.textContent = "×";
    closeBtn.addEventListener("click", () => toast.remove());

    toast.appendChild(text);
    toast.appendChild(closeBtn);
    container.appendChild(toast);

    while (container.children.length > 5) {
      container.firstElementChild.remove();
    }

    if (kind !== "error") {
      window.setTimeout(() => {
        if (toast.isConnected) {
          toast.remove();
        }
      }, 4500);
    }
  }

  // =========================================================================
  // Session & JWT Helpers
  // =========================================================================

  function parseJwtPayload(token) {
    if (typeof token !== "string") {
      return null;
    }
    const parts = token.trim().split(".");
    if (parts.length !== 3) {
      return null;
    }
    try {
      const base64 = parts[1].replace(/-/g, "+").replace(/_/g, "/");
      const padded = base64 + "=".repeat((4 - (base64.length % 4)) % 4);
      const binary = atob(padded);
      const bytes = new Uint8Array(binary.length);
      for (let i = 0; i < binary.length; i++) {
        bytes[i] = binary.charCodeAt(i);
      }
      const jsonStr = new TextDecoder("utf-8").decode(bytes);
      const payload = JSON.parse(jsonStr);
      if (!payload || typeof payload !== "object") {
        return null;
      }
      const rawRoles = [];
      if (Array.isArray(payload.roles)) {
        for (const r of payload.roles) {
          rawRoles.push(String(r));
        }
      }
      if (typeof payload.role === "string" && payload.role.trim()) {
        rawRoles.push(payload.role.trim());
      }
      const normalized = rawRoles.map((r) => r.replace(/^ROLE_/i, "").toUpperCase());
      let role = "VIEWER";
      if (normalized.includes("OWNER")) {
        role = "OWNER";
      } else if (normalized.includes("ADMIN")) {
        role = "ADMIN";
      } else if (normalized.includes("CLIENT_ADMIN")) {
        role = "CLIENT_ADMIN";
      } else if (normalized.includes("CLIENT_VIEWER")) {
        role = "CLIENT_VIEWER";
      } else if (normalized.includes("VIEWER")) {
        role = "VIEWER";
      } else if (normalized.length > 0) {
        role = normalized[0];
      }
      return {
        sub: typeof payload.sub === "string" ? payload.sub : "admin",
        role,
        roles: normalized,
        exp: typeof payload.exp === "number" ? payload.exp : null,
        iss: typeof payload.iss === "string" ? payload.iss : null,
      };
    } catch (ignored) {
      return null;
    }
  }

  function getToken() {
    return sessionStorage.getItem(TOKEN_KEY) || "";
  }

  function getRole() {
    return (sessionStorage.getItem(ROLE_KEY) || "VIEWER").toUpperCase();
  }

  function effectiveRole() {
    return (state.activeChatRole || getRole() || "VIEWER").toUpperCase();
  }

  function canWrite() {
    const r = effectiveRole();
    return r === "OWNER" || r === "ADMIN" || r === "CLIENT_ADMIN";
  }

  function isGlobalAdmin() {
    const r = getRole();
    return r === "OWNER" || r === "ADMIN";
  }

  function isOwner() {
    return getRole() === "OWNER";
  }

  function setSession(token, role, sub, expiresAtIso) {
    const parsed = parseJwtPayload(token);
    const effectiveRole = (role || (parsed && parsed.role) || "ADMIN").toUpperCase();
    const effectiveSub = sub || (parsed && parsed.sub) || "admin";
    let expEpochSec = parsed && parsed.exp ? parsed.exp : null;
    if (!expEpochSec && expiresAtIso) {
      const ms = Date.parse(expiresAtIso);
      if (!Number.isNaN(ms)) {
        expEpochSec = Math.floor(ms / 1000);
      }
    }
    sessionStorage.setItem(TOKEN_KEY, token);
    sessionStorage.setItem(ROLE_KEY, effectiveRole);
    sessionStorage.setItem(SUB_KEY, effectiveSub);
    if (expEpochSec) {
      sessionStorage.setItem(EXP_KEY, String(expEpochSec));
    } else {
      sessionStorage.removeItem(EXP_KEY);
    }
    state.sessionExpiryWarned = false;
  }

  function clearSession() {
    sessionStorage.removeItem(TOKEN_KEY);
    sessionStorage.removeItem(ROLE_KEY);
    sessionStorage.removeItem(SUB_KEY);
    sessionStorage.removeItem(EXP_KEY);
    stopAutoRefresh();
    stopSessionTimer();
    state.suspectsItems = [];
    state.suspectsNextCursor = null;
    state.sourcesItems = [];
    state.auditItems = [];
    state.settingsEtag = null;
    state.settingsSnapshot = null;
  }

  function stopSessionTimer() {
    if (state.sessionTimer) {
      clearInterval(state.sessionTimer);
      state.sessionTimer = null;
    }
  }

  function startSessionTimer() {
    stopSessionTimer();
    const rawExp = Number(sessionStorage.getItem(EXP_KEY));
    const chip = el("sessionTimerChip");
    if (!rawExp || Number.isNaN(rawExp)) {
      chip.hidden = true;
      return;
    }
    chip.hidden = false;

    const tick = () => {
      const remaining = Math.floor(rawExp - Date.now() / 1000);
      if (remaining <= 0) {
        el("sessionTimerValue").textContent = "00:00";
        chip.classList.remove("is-warn");
        chip.classList.add("is-danger");
        stopSessionTimer();
        clearSession();
        renderAuthState();
        showToast("Sessiya muddati tugadi. Qayta kiring.", "error");
        return;
      }
      const hrs = Math.floor(remaining / 3600);
      const mins = Math.floor((remaining % 3600) / 60);
      const secs = remaining % 60;
      const pad = (n) => String(n).padStart(2, "0");
      el("sessionTimerValue").textContent =
        hrs > 0 ? hrs + ":" + pad(mins) + ":" + pad(secs) : pad(mins) + ":" + pad(secs);

      if (remaining <= 300) {
        chip.classList.add("is-warn");
        chip.classList.remove("is-danger");
        if (!state.sessionExpiryWarned) {
          state.sessionExpiryWarned = true;
          showToast("Sessiya 5 daqiqadan kam vaqt ichida tugaydi.", "warn");
        }
      } else {
        chip.classList.remove("is-warn", "is-danger");
      }
    };

    tick();
    state.sessionTimer = window.setInterval(tick, 1000);
  }

  function setConnectionStatus(status) {
    const chip = el("connectionChip");
    const label = el("connectionLabel");
    chip.classList.remove("is-offline", "is-loading");
    if (status === "offline") {
      chip.classList.add("is-offline");
      label.textContent = "Aloqa uzildi";
    } else if (status === "loading") {
      chip.classList.add("is-loading");
      label.textContent = "Yangilanmoqda";
    } else {
      label.textContent = "Ulangan";
    }
  }

  function markLastUpdated() {
    el("lastUpdatedChip").hidden = false;
    el("lastUpdatedValue").textContent = timeOnlyFormatter.format(new Date());
  }

  // =========================================================================
  // API Fetch Wrapper
  // =========================================================================

  async function errorReason(res) {
    let reason = "";
    try {
      const body = await res.clone().json();
      reason = (body && (body.detail || body.message || body.title)) || "";
    } catch (ignored) {
      reason = "";
    }
    if (res.status === 409 && !reason) {
      reason = "Ma'lumot boshqa admin tomonidan o'zgartirilgan, sahifani yangilang";
    }
    if (res.status === 412 || res.status === 428) {
      reason = reason || "Versiya mos kelmadi, sahifani yangilang";
    }
    if (res.status === 403 && !reason) {
      reason = "Ushbu amal uchun ruxsat yetarli emas";
    }
    const clean = String(reason || "Kutilmagan javob").slice(0, 300);
    return clean + " (" + res.status + ")";
  }

  async function apiFetch(path, options) {
    const opts = options ? { ...options } : {};
    const headers = new Headers(opts.headers || {});
    const token = getToken();
    if (token) {
      headers.set("Authorization", "Bearer " + token);
    }
    if (opts.body && !headers.has("Content-Type")) {
      headers.set("Content-Type", "application/json");
    }
    opts.headers = headers;

    let response;
    try {
      response = await fetch(path, opts);
    } catch (networkErr) {
      setConnectionStatus("offline");
      throw new Error("Server bilan aloqa uzildi. Internet yoki server holatini tekshiring.");
    }

    setConnectionStatus("online");
    if (response.status === 401) {
      clearSession();
      renderAuthState();
      showToast("Sessiya tugagan yoki token noto'g'ri (401). Qayta kiring.", "error");
      throw new Error("Sessiya tugagan (401)");
    }
    return response;
  }

  // =========================================================================
  // Login UX
  // =========================================================================

  function formatLoginCodeInput() {
    const input = el("loginCodeInput");
    const raw = input.value.replace(/[^A-Za-z0-9]/g, "").toUpperCase().slice(0, 10);
    input.value = raw.length > 5 ? raw.slice(0, 5) + "-" + raw.slice(5) : raw;
  }

  function showLoginError(message) {
    const box = el("loginError");
    box.textContent = message || "";
    box.hidden = !message;
  }

  function startLoginRetryCountdown(seconds) {
    if (state.retryCountdownTimer) {
      clearInterval(state.retryCountdownTimer);
    }
    const submitBtn = el("codeLoginSubmitBtn");
    let left = Math.max(1, Math.ceil(seconds));
    submitBtn.disabled = true;

    const update = () => {
      if (left <= 0) {
        clearInterval(state.retryCountdownTimer);
        state.retryCountdownTimer = null;
        submitBtn.disabled = false;
        showLoginError("");
        return;
      }
      const m = Math.floor(left / 60);
      const s = left % 60;
      const formatted = String(m).padStart(2, "0") + ":" + String(s).padStart(2, "0");
      showLoginError(
        "Juda ko'p noto'g'ri urinish. Qayta urinishgacha: " + formatted
      );
      left -= 1;
    };

    update();
    state.retryCountdownTimer = window.setInterval(update, 1000);
  }

  async function handleCodeLogin(event) {
    event.preventDefault();
    showLoginError("");
    const code = el("loginCodeInput").value.trim();
    if (!code) {
      showLoginError("Kirish kodini kiriting.");
      return;
    }
    const btn = el("codeLoginSubmitBtn");
    setButtonBusy(btn, true, "Tekshirilmoqda...");
    try {
      const res = await fetch("/api/v1/auth/token", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ code }),
      });
      if (res.status === 429) {
        const retryAfter = Number(res.headers.get("Retry-After")) || 60;
        setButtonBusy(btn, false);
        startLoginRetryCountdown(retryAfter);
        return;
      }
      if (!res.ok) {
        showLoginError("Kod noto'g'ri, avval ishlatilgan yoki muddati tugagan.");
        return;
      }
      const data = await res.json();
      setSession(data.accessToken, data.role, data.subject, data.expiresAt);
      el("loginCodeInput").value = "";
      showToast("Tizimga muvaffaqiyatli kirdingiz (" + getRole() + ").", "success");
      renderAuthState();
    } catch (err) {
      showLoginError(err.message || "Tarmoq xatosi yuz berdi.");
    } finally {
      if (!state.retryCountdownTimer) {
        setButtonBusy(btn, false);
      }
    }
  }

  function updateJwtPreview() {
    const raw = el("jwtInput").value.trim();
    const box = el("jwtPreview");
    const submitBtn = el("jwtLoginSubmitBtn");
    if (!raw) {
      box.hidden = true;
      submitBtn.disabled = false;
      return;
    }
    const parsed = parseJwtPayload(raw);
    box.hidden = false;
    if (!parsed) {
      box.className = "jwt-preview is-invalid";
      box.textContent = "Token formati noto'g'ri (3 qismli JWT bo'lishi kerak).";
      submitBtn.disabled = true;
      return;
    }
    const nowSec = Math.floor(Date.now() / 1000);
    if (parsed.exp && parsed.exp <= nowSec) {
      box.className = "jwt-preview is-invalid";
      box.textContent =
        "Token muddati tugagan (" +
        formatFullDate(new Date(parsed.exp * 1000).toISOString()) +
        "). Yangi token oling.";
      submitBtn.disabled = true;
      return;
    }
    box.className = "jwt-preview";
    const expText = parsed.exp
      ? " · Muddati: " + formatExactDate(new Date(parsed.exp * 1000).toISOString())
      : "";
    box.textContent = "Foydalanuvchi: " + parsed.sub + " · Rol: " + parsed.role + expText;
    submitBtn.disabled = false;
  }

  function handleJwtLogin(event) {
    event.preventDefault();
    showLoginError("");
    const jwt = el("jwtInput").value.trim();
    const parsed = parseJwtPayload(jwt);
    if (!parsed) {
      showLoginError("Kirish kaliti formati noto‘g‘ri.");
      return;
    }
    if (parsed.exp && parsed.exp <= Math.floor(Date.now() / 1000)) {
      showLoginError("Ushbu kirish kalitining muddati tugagan.");
      return;
    }
    setSession(jwt, parsed.role, parsed.sub, null);
    el("jwtInput").value = "";
    el("jwtPreview").hidden = true;
    showToast("Kirish kaliti qo‘llandi (" + (ROLE_LABELS[parsed.role] || parsed.role) + ").", "success");
    renderAuthState();
  }

  // =========================================================================
  // Auth & Role Adaptation
  // =========================================================================

  function parseDeepLink() {
    const chatMember = /^#\/chats\/([0-9a-fA-F-]+)\/members\/(\d+)$/.exec(window.location.hash);
    if (chatMember) {
      return { chatId: chatMember[1], memberId: chatMember[2] };
    }
    const legacy = /^#\/members\/(\d+)$/.exec(window.location.hash);
    return legacy ? { chatId: null, memberId: legacy[1] } : null;
  }

  function parseDeepLinkMemberId() {
    const link = parseDeepLink();
    return link ? link.memberId : null;
  }

  function applyRolePermissions() {
    const writable = canWrite();
    const globalAdmin = isGlobalAdmin();
    const owner = isOwner();

    el("viewerModeBanner").hidden = writable;
    el("addSourceForm").hidden = !writable;
    el("tabBtn-tenants").hidden = !owner;
    el("tabBtn-settings").hidden = !globalAdmin;
    el("tabBtn-audit").hidden = !globalAdmin;
    if (el("premiumRequestForm")) {
      el("premiumRequestForm").hidden = !writable;
    }
    if (el("navPlatformGroup")) {
      el("navPlatformGroup").hidden = false;
    }
    if (el("exportMembersCsvBtn")) {
      el("exportMembersCsvBtn").hidden = !writable;
    }
    el("auditLockBadge").hidden = owner;
    el("auditLockedBox").hidden = owner;
    el("auditContentWrap").hidden = !owner;
    el("auditHeaderControls").hidden = !owner;
    if (el("membersSelectAllHead")) {
      el("membersSelectAllHead").hidden = !writable;
    }

    const settingInputs = el("settingsForm").querySelectorAll("input");
    for (const input of settingInputs) {
      input.disabled = !globalAdmin;
    }
    if (!globalAdmin) {
      el("saveSettingsBtn").disabled = true;
      el("resetSettingsBtn").disabled = true;
    }
    if (!writable) {
      state.selectedMemberIds.clear();
      updateBulkBar();
    }
    updateRoleDashboardHero();
  }

  function updateRoleDashboardHero() {
    const titleEl = el("roleDashTitle");
    const subEl = el("roleDashSub");
    const badgeEl = el("roleDashBadge");
    if (!titleEl || !subEl || !badgeEl) {
      return;
    }
    const role = effectiveRole();
    const map = {
      OWNER: ["roleDashOwnerTitle", "roleDashOwnerSub"],
      ADMIN: ["roleDashAdminTitle", "roleDashAdminSub"],
      CLIENT_ADMIN: ["roleDashClientAdminTitle", "roleDashClientAdminSub"],
      CLIENT_VIEWER: ["roleDashClientViewerTitle", "roleDashClientViewerSub"],
      VIEWER: ["roleDashClientViewerTitle", "roleDashClientViewerSub"],
    };
    const keys = map[role] || map.CLIENT_VIEWER;
    titleEl.textContent = i18nT(keys[0]);
    subEl.textContent = i18nT(keys[1]);
    badgeEl.textContent = roleText(role) || role;
  }

  function renderAuthState() {
    const loggedIn = Boolean(getToken());
    el("loginView").hidden = loggedIn;
    el("dashboardView").hidden = !loggedIn;
    el("sessionBar").hidden = !loggedIn;
    if (el("mobileSidebarBtn")) {
      el("mobileSidebarBtn").hidden = !loggedIn;
    }
    if (el("headerTdlibChip")) {
      el("headerTdlibChip").hidden = !loggedIn;
    }

    const deepLinkId = parseDeepLinkMemberId();
    const notice = el("deepLinkNotice");
    if (!loggedIn && deepLinkId) {
      notice.textContent =
        "Kirgandan so'ng Telegram ID " + deepLinkId + " tafsilotlari avtomatik ochiladi.";
      notice.hidden = false;
    } else {
      notice.hidden = true;
    }

    if (loggedIn) {
      const role = getRole();
      const sub = sessionStorage.getItem(SUB_KEY) || "admin";
      el("principalBadge").textContent = sub + " · " + roleText(role);
      applyRolePermissions();
      startSessionTimer();
      syncLanguageFromServer();
      loadAll().then(() => openLinkedMember());
    } else {
      closeMobileSidebar();
      stopSessionTimer();
      stopAutoRefresh();
      if (el("memberDialog").open) {
        el("memberDialog").close();
      }
      if (el("confirmDialog").open) {
        el("confirmDialog").close();
      }
    }
  }

  async function syncLanguageFromServer() {
    if (!window.PosbonI18n || !getToken()) {
      return;
    }
    try {
      const res = await apiFetch("/api/v1/preferences/language");
      if (res.ok) {
        const data = await res.json();
        if (data && data.languageCode) {
          window.PosbonI18n.setLang(data.languageCode);
          updateRoleDashboardHero();
        }
      }
    } catch (ignored) {
      // keep local language
    }
  }

  async function handleLanguageSelect(lang) {
    if (!window.PosbonI18n) {
      return;
    }
    window.PosbonI18n.setLang(lang);
    updateRoleDashboardHero();
    if (state.analyticsData) {
      renderAnalyticsViews(state.analyticsData);
    }
    if (getToken()) {
      try {
        await apiFetch("/api/v1/preferences/language", {
          method: "PUT",
          body: JSON.stringify({ languageCode: lang }),
        });
      } catch (ignored) {
        // local preference already applied
      }
      loadOverview();
    }
  }

  async function handleLogout() {
    const token = getToken();
    if (token) {
      try {
        await fetch("/api/v1/auth/logout", {
          method: "POST",
          headers: { Authorization: "Bearer " + token },
        });
      } catch (ignored) {
        // clear local session regardless of network failure
      }
    }
    clearSession();
    renderAuthState();
    showToast(i18nT("logoutSuccess", "Sessiya serverda yakunlandi."), "info");
  }

  // =========================================================================
  // System Overview & Stats
  // =========================================================================

  async function loadChats() {
    try {
      const res = await apiFetch("/api/v1/chats");
      if (!res.ok) {
        state.chats = [];
        el("chatSwitcherWrap").hidden = true;
        return;
      }
      state.chats = await res.json();
      const activeChats = state.chats.filter((c) => c.status === "ACTIVE");
      const pendingChats = state.chats.filter((c) => c.status === "PENDING_APPROVAL");

      const pendBadge = el("pendingChatsBadge");
      pendBadge.textContent = String(pendingChats.length);
      pendBadge.hidden = pendingChats.length === 0;

      const deep = parseDeepLink();
      if (deep && deep.chatId && state.chats.some((c) => c.id === deep.chatId)) {
        state.activeChatId = deep.chatId;
      } else if (!state.activeChatId || !state.chats.some((c) => c.id === state.activeChatId)) {
        state.activeChatId =
          activeChats.length > 0
            ? activeChats[0].id
            : state.chats.length > 0
              ? state.chats[0].id
              : null;
      }

      const selected = state.chats.find((c) => c.id === state.activeChatId) || null;
      state.activeChatRole = selected ? selected.effectiveRole : null;

      const select = el("chatSwitcherSelect");
      select.replaceChildren();
      const selectable = activeChats.length > 0 ? activeChats : state.chats;
      for (const c of selectable) {
        const opt = document.createElement("option");
        opt.value = c.id;
        opt.textContent = c.title + " [" + c.effectiveRole + "]";
        if (c.id === state.activeChatId) {
          opt.selected = true;
        }
        select.appendChild(opt);
      }
      el("chatSwitcherWrap").hidden = selectable.length === 0;
      const role = effectiveRole();
      const sub = sessionStorage.getItem(SUB_KEY) || "admin";
      el("principalBadge").textContent = sub + " · " + role;
      applyRolePermissions();

      if (isOwner()) {
        renderTenantsSection();
      }
    } catch (ignored) {
      el("chatSwitcherWrap").hidden = true;
    }
  }

  async function loadOverview() {
    try {
      const qs = state.activeChatId ? "?chatId=" + encodeURIComponent(state.activeChatId) : "";
      const res = await apiFetch("/api/v1/system/overview" + qs);
      if (!res.ok) {
        el("systemOverviewSection").hidden = true;
        return;
      }
      el("systemOverviewSection").hidden = false;
      const data = await res.json();

      // Group tile
      const ovGroup = el("ovGroup");
      ovGroup.classList.remove("is-ok", "is-warn", "is-danger");
      if (data.monitoredGroup && data.monitoredGroup.linked) {
        ovGroup.classList.add("is-ok");
        el("ovGroupTitle").textContent =
          data.monitoredGroup.title || "ID " + data.monitoredGroup.chatId;
        el("ovGroupMeta").textContent =
          "ID " +
          data.monitoredGroup.chatId +
          " · " +
          (data.mode === "POLLING" ? "Doimiy tekshiruv" : "Tezkor ulanish");
      } else {
        ovGroup.classList.add("is-warn");
        el("ovGroupTitle").textContent = "Guruh ulanmagan";
        el("ovGroupMeta").textContent = "/set_group buyrug'i bilan ulang";
      }

      // Worker tile (Canonical 7-state TDLib status)
      const ovWorker = el("ovWorker");
      ovWorker.classList.remove("is-ok", "is-warn", "is-danger");
      const w = data.worker || {};
      const wStatus = String(w.status || "DISABLED").toUpperCase();
      const wLabel = window.PosbonI18n ? window.PosbonI18n.tdlibStateLabel(wStatus) : wStatus;
      el("ovWorkerStatus").textContent = wLabel;
      let workerTone = "is-danger";
      if (wStatus === "CONNECTED" || (w.healthy && wStatus === "UP")) {
        workerTone = "is-ok";
      } else if (wStatus === "CONNECTING" || wStatus === "AWAITING_OTP" || wStatus === "AWAITING_2FA") {
        workerTone = "is-warn";
      } else if (wStatus === "DISABLED") {
        workerTone = "is-muted";
      }
      if (workerTone !== "is-muted") {
        ovWorker.classList.add(workerTone);
      }
      const headerChip = el("headerTdlibChip");
      if (headerChip) {
        headerChip.classList.remove("is-ok", "is-warn", "is-danger", "is-muted");
        headerChip.classList.add(workerTone);
        el("headerTdlibValue").textContent = "TDLib: " + wLabel;
      }
      el("ovWorkerMeta").textContent = w.lastHeartbeatAt
        ? "So‘nggi signal: " + formatRelativeTime(w.lastHeartbeatAt) + (w.detail ? " · " + w.detail : "")
        : w.detail || (wStatus === "DISABLED" ? "Passiv tashqi kuzatuv yoqilmagan" : "Aloqa signali kutilmoqda");

      // Active sources tile
      const ovSources = el("ovSources");
      ovSources.classList.remove("is-ok", "is-warn", "is-danger");
      const srcCount = Number(data.activeSourcesCount || 0);
      ovSources.classList.add(srcCount > 0 ? "is-ok" : "is-warn");
      el("ovSourcesCount").textContent = srcCount + " ta";
      el("ovSourcesMeta").textContent =
        srcCount > 0 ? "Passiv kuzatuv faol" : "Tashqi manba qo'shilmagan";

      // Outbox tile
      const ovOutbox = el("ovOutbox");
      ovOutbox.classList.remove("is-ok", "is-warn", "is-danger");
      const ob = data.outbox || {};
      const pending = Number(ob.pending || 0);
      const failed = Number(ob.failedLast24h || 0);
      if (failed > 0 || Number(ob.oldestPendingSeconds || 0) > 600) {
        ovOutbox.classList.add("is-danger");
      } else if (pending > 10) {
        ovOutbox.classList.add("is-warn");
      } else {
        ovOutbox.classList.add("is-ok");
      }
      el("ovOutboxPending").textContent = pending + " kutilmoqda";
      el("ovOutboxMeta").textContent =
        "Jarayonda: " + Number(ob.processing || 0) + " · Xato (24s): " + failed;
    } catch (ignored) {
      el("systemOverviewSection").hidden = true;
    }
  }

  async function loadStats() {
    const days = state.statsDays;
    const to = new Date();
    const from = new Date(to.getTime() - days * 24 * 60 * 60 * 1000);
    const labelMap = { 1: "Oxirgi 24 soat", 7: "Oxirgi 7 kun", 30: "Oxirgi 30 kun" };
    el("statsRangeLabel").textContent = labelMap[days] || "Oxirgi " + days + " kun";

    const qs =
      "?from=" +
      encodeURIComponent(from.toISOString()) +
      "&to=" +
      encodeURIComponent(to.toISOString()) +
      (state.activeChatId ? "&chatId=" + encodeURIComponent(state.activeChatId) : "");
    const res = await apiFetch("/api/v1/stats/detection" + qs);
    if (!res.ok) {
      throw new Error("Statistika yuklanmadi: " + (await errorReason(res)));
    }
    const s = await res.json();
    const total = Number(s.alertsTotal || 0);
    const critical = Number(s.criticalAlerts || 0);
    const high = Number(s.highAlerts || 0);
    const bans = Number(s.bansCount || 0);
    const fps = Number(s.falsePositivesCount || 0);
    const fpPct = Math.max(0, Math.min(100, Number(s.falsePositiveRate || 0) * 100));

    el("statAlertsTotal").textContent = String(total);
    el("statHighCritical").textContent = critical + " / " + high;
    el("statBans").textContent = String(bans);
    el("statFp").textContent = fps + " (" + fpPct.toFixed(1) + "%)";
    el("fpProgress").value = Math.round(fpPct);

    const sevSum = critical + high;
    const critWidth = sevSum > 0 ? Math.round((critical / sevSum) * 100) : 0;
    const highWidth = sevSum > 0 ? 100 - critWidth : 0;
    const critBar = el("ratioCriticalBar");
    const highBar = el("ratioHighBar");
    critBar.setAttribute("x", "0");
    critBar.setAttribute("width", String(critWidth));
    highBar.setAttribute("x", String(critWidth));
    highBar.setAttribute("width", String(highWidth));
    el("statSeverityFoot").textContent =
      sevSum > 0
        ? "CRITICAL: " + critical + " · HIGH: " + high
        : "Tanlangan davrda yuqori xavfli alert yo'q";
  }

  // =========================================================================
  // Suspicious Members (Table + Mobile Cards + Cursor Pagination)
  // =========================================================================

  function renderTableSkeleton(tbody, colCount, rows) {
    tbody.replaceChildren();
    for (let r = 0; r < rows; r++) {
      const tr = document.createElement("tr");
      for (let c = 0; c < colCount; c++) {
        const td = document.createElement("td");
        const bar = document.createElement("span");
        bar.className = "skeleton-bar" + (c === colCount - 1 ? " skeleton-short" : "");
        td.appendChild(bar);
        tr.appendChild(td);
      }
      tbody.appendChild(tr);
    }
  }

  function renderCardsSkeleton(container, count) {
    container.replaceChildren();
    for (let i = 0; i < count; i++) {
      const card = document.createElement("div");
      card.className = "mobile-card";
      for (let line = 0; line < 3; line++) {
        const bar = document.createElement("span");
        bar.className = "skeleton-bar" + (line === 2 ? " skeleton-short" : "");
        card.appendChild(bar);
      }
      container.appendChild(card);
    }
  }

  function showBoxError(boxId, message, retryFn) {
    const box = el(boxId);
    box.replaceChildren();
    if (!message) {
      box.hidden = true;
      return;
    }
    const title = document.createElement("p");
    title.className = "state-title";
    title.textContent = "Yuklashda xatolik yuz berdi";
    const desc = document.createElement("p");
    desc.className = "muted";
    desc.textContent = message;
    box.appendChild(title);
    box.appendChild(desc);
    if (retryFn) {
      box.appendChild(makeButton("Qayta urinish", "btn-secondary btn-sm", retryFn));
    }
    box.hidden = false;
  }

  async function loadSuspects(append) {
    if (state.suspectsLoading) {
      return;
    }
    state.suspectsLoading = true;
    showBoxError("suspectsErrorBox", "");

    const moreBtn = el("loadMoreSuspectsBtn");
    if (append) {
      setButtonBusy(moreBtn, true, "Yuklanmoqda...");
    } else {
      state.suspectsNextCursor = null;
      renderTableSkeleton(el("suspectsBody"), 7, 5);
      renderCardsSkeleton(el("suspectsCards"), 3);
      el("suspectsPagination").hidden = true;
    }

    try {
      const params = new URLSearchParams();
      params.set("limit", String(SUSPECTS_PAGE_SIZE));
      if (state.activeChatId) {
        params.set("chatId", state.activeChatId);
      }
      if (state.suspectsLevel) {
        params.set("level", state.suspectsLevel);
      }
      if (append && state.suspectsNextCursor) {
        params.set("cursor", state.suspectsNextCursor);
      }
      const res = await apiFetch("/api/v1/suspicious-members?" + params.toString());
      if (!res.ok) {
        throw new Error(await errorReason(res));
      }
      const page = await res.json();
      const incoming = page.items || [];
      state.suspectsItems = append ? state.suspectsItems.concat(incoming) : incoming;
      state.suspectsNextCursor = page.nextCursor || null;

      const badge = el("suspectsCountBadge");
      badge.textContent = state.suspectsNextCursor
        ? state.suspectsItems.length + "+"
        : String(state.suspectsItems.length);
      badge.hidden = state.suspectsItems.length === 0;

      renderSuspectsList();
    } catch (err) {
      if (!append) {
        el("suspectsBody").replaceChildren();
        el("suspectsCards").replaceChildren();
      }
      showBoxError("suspectsErrorBox", err.message || "Ma'lumot yuklanmadi", () =>
        loadSuspects(append)
      );
    } finally {
      state.suspectsLoading = false;
      setButtonBusy(moreBtn, false);
    }
  }

  function filteredSuspects() {
    const query = el("suspectsSearch").value.trim().toLowerCase();
    const statusFilter = el("statusFilter").value;
    return state.suspectsItems.filter((m) => {
      if (statusFilter && m.membershipStatus !== statusFilter) {
        return false;
      }
      if (!query) {
        return true;
      }
      const hay = [
        String(m.telegramUserId || ""),
        m.currentUsername ? "@" + m.currentUsername : "",
        m.firstName || "",
        m.explanation || "",
        m.riskLevel || "",
      ]
        .join(" ")
        .toLowerCase();
      return hay.includes(query);
    });
  }

  function renderSuspectsList() {
    const items = filteredSuspects();
    const totalLoaded = state.suspectsItems.length;
    const isFiltered =
      Boolean(el("suspectsSearch").value.trim()) || Boolean(el("statusFilter").value);

    el("suspectsSummaryLine").textContent = isFiltered
      ? totalLoaded + " ta yuklangan a'zodan " + items.length + " tasi mos keldi"
      : totalLoaded + " ta a'zo yuklandi" + (state.suspectsNextCursor ? " (yana mavjud)" : "");

    const tbody = el("suspectsBody");
    const cards = el("suspectsCards");
    tbody.replaceChildren();
    cards.replaceChildren();

    if (items.length === 0) {
      const tr = document.createElement("tr");
      const td = document.createElement("td");
      td.colSpan = 7;
      td.appendChild(buildEmptySuspectsState(isFiltered));
      tr.appendChild(td);
      tbody.appendChild(tr);
      cards.appendChild(buildEmptySuspectsState(isFiltered));
    } else {
      const rowFrag = document.createDocumentFragment();
      const cardFrag = document.createDocumentFragment();
      for (const m of items) {
        rowFrag.appendChild(buildSuspectRow(m));
        cardFrag.appendChild(buildSuspectCard(m));
      }
      tbody.appendChild(rowFrag);
      cards.appendChild(cardFrag);
    }

    const pagination = el("suspectsPagination");
    if (totalLoaded > 0 && (state.suspectsNextCursor || totalLoaded >= SUSPECTS_PAGE_SIZE)) {
      pagination.hidden = false;
      el("suspectsLoadedInfo").textContent = state.suspectsNextCursor
        ? totalLoaded + " ta yuklandi · Keyingi sahifa mavjud"
        : "Barcha " + totalLoaded + " ta yozuv yuklandi";
      el("loadMoreSuspectsBtn").hidden = !state.suspectsNextCursor;
    } else {
      pagination.hidden = true;
    }
  }

  function buildEmptySuspectsState(isFiltered) {
    const box = document.createElement("div");
    box.className = "state-box";
    const title = document.createElement("p");
    title.className = "state-title";
    title.textContent = isFiltered
      ? i18nT("emptySuspectsFilter", "Qidiruv shartiga mos a'zolar topilmadi")
      : i18nT("emptySuspectsNone", "Shubhali a'zolar topilmadi");
    const sub = document.createElement("p");
    sub.className = "muted";
    sub.textContent = isFiltered
      ? "Qidiruv matni yoki holat filtrini o'zgartirib ko'ring."
      : "Tanlangan risk darajasida hozircha qayd etilgan profil yo'q.";
    box.appendChild(title);
    box.appendChild(sub);
    if (isFiltered) {
      box.appendChild(
        makeButton(i18nT("clearFilters", "Filtrlarni tozalash"), "btn-secondary btn-sm", () => {
          el("suspectsSearch").value = "";
          el("statusFilter").value = "";
          renderSuspectsList();
        })
      );
    }
    return box;
  }

  function buildSuspectActions(m) {
    const row = document.createElement("div");
    row.className = "actions-row";
    row.appendChild(
      makeButton(i18nT("actDetail", "Tafsilot"), "btn-secondary btn-sm", () =>
        openMemberDetail(m.telegramUserId)
      )
    );
    if (canWrite()) {
      if (m.membershipStatus === "KICKED") {
        row.appendChild(
          makeButton(i18nT("actUnban", "Blokdan ochish"), "btn-ok btn-sm", () =>
            promptModerationDecision(m.telegramUserId, m.currentUsername || m.firstName, "UNBAN")
          )
        );
      } else {
        row.appendChild(
          makeButton(i18nT("actBan", "Bloklash"), "btn-danger btn-sm", () =>
            promptModerationDecision(m.telegramUserId, m.currentUsername || m.firstName, "BAN")
          )
        );
        row.appendChild(
          makeButton(i18nT("actFalsePositive", "Xato"), "btn-secondary btn-sm", () =>
            promptModerationDecision(
              m.telegramUserId,
              m.currentUsername || m.firstName,
              "FALSE_POSITIVE"
            )
          )
        );
      }
    }
    return row;
  }

  function buildSuspectRow(m) {
    const tr = document.createElement("tr");

    const riskTd = document.createElement("td");
    const riskPill = makePill(riskText(m.riskLevel) + " · " + m.riskScore, m.riskLevel);
    riskPill.classList.add("tabular-nums");
    riskTd.appendChild(riskPill);
    tr.appendChild(riskTd);

    const idTd = document.createElement("td");
    idTd.appendChild(makeIdInline(m.telegramUserId, "Telegram ID", true));
    tr.appendChild(idTd);

    const identityTd = document.createElement("td");
    if (m.currentUsername) {
      identityTd.appendChild(makeIdInline("@" + m.currentUsername, "Username", false));
    }
    const nameSpan = document.createElement("span");
    nameSpan.className = m.currentUsername ? "cell-sub" : "cell-main";
    nameSpan.textContent = m.firstName || (m.currentUsername ? "" : "Ismsiz foydalanuvchi");
    if (nameSpan.textContent) {
      identityTd.appendChild(nameSpan);
    }
    tr.appendChild(identityTd);

    const statusTd = document.createElement("td");
    statusTd.appendChild(
      makePill(STATUS_LABELS[m.membershipStatus] || m.membershipStatus || "-", m.membershipStatus)
    );
    tr.appendChild(statusTd);

    const reasonTd = document.createElement("td");
    reasonTd.className = "reason-cell";
    reasonTd.textContent = m.explanation || "-";
    tr.appendChild(reasonTd);

    const timeTd = document.createElement("td");
    timeTd.className = "tabular-nums";
    const rel = document.createElement("span");
    rel.className = "cell-main";
    rel.textContent = formatRelativeTime(m.assessedAt) || "-";
    const exact = document.createElement("span");
    exact.className = "cell-sub";
    exact.textContent = formatExactDate(m.assessedAt);
    timeTd.appendChild(rel);
    timeTd.appendChild(exact);
    tr.appendChild(timeTd);

    const actTd = document.createElement("td");
    actTd.appendChild(buildSuspectActions(m));
    tr.appendChild(actTd);

    return tr;
  }

  function buildSuspectCard(m) {
    const card = document.createElement("article");
    card.className = "mobile-card";

    const head = document.createElement("div");
    head.className = "mobile-card-head";

    const left = document.createElement("div");
    left.appendChild(makePill(riskText(m.riskLevel) + " · " + m.riskScore, m.riskLevel));
    head.appendChild(left);
    head.appendChild(
      makePill(STATUS_LABELS[m.membershipStatus] || m.membershipStatus || "-", m.membershipStatus)
    );
    card.appendChild(head);

    const idRow = document.createElement("div");
    idRow.className = "mobile-card-meta";
    idRow.appendChild(makeIdInline(m.telegramUserId, "Telegram ID", true));
    if (m.currentUsername) {
      idRow.appendChild(makeIdInline("@" + m.currentUsername, "Username", false));
    }
    if (m.firstName) {
      const fn = document.createElement("span");
      fn.className = "cell-main";
      fn.textContent = m.firstName;
      idRow.appendChild(fn);
    }
    card.appendChild(idRow);

    const reason = document.createElement("p");
    reason.className = "timeline-text";
    reason.textContent = m.explanation || "-";
    card.appendChild(reason);

    const timeLine = document.createElement("span");
    timeLine.className = "cell-sub tabular-nums";
    timeLine.textContent = formatRelativeWithExact(m.assessedAt);
    card.appendChild(timeLine);

    const actions = buildSuspectActions(m);
    actions.className = "mobile-card-actions";
    card.appendChild(actions);

    return card;
  }

  // =========================================================================
  // Member Detail Drawer
  // =========================================================================

  function setMemberHash(telegramUserId) {
    const nextHash = telegramUserId
      ? state.activeChatId
        ? "#/chats/" + state.activeChatId + "/members/" + telegramUserId
        : "#/members/" + telegramUserId
      : "";
    if (window.location.hash !== nextHash) {
      try {
        history.replaceState(null, "", nextHash || window.location.pathname + window.location.search);
      } catch (ignored) {
        // fallback ignored
      }
    }
  }

  async function openMemberDetail(telegramUserId) {
    const dialog = el("memberDialog");
    const container = el("modalBody");
    state.currentMemberId = String(telegramUserId);
    setMemberHash(telegramUserId);

    el("modalTitle").textContent = "A'zo tafsilotlari";
    el("modalSubtitle").textContent = "Telegram ID: " + telegramUserId;
    container.replaceChildren();
    renderCardsSkeleton(container, 3);

    if (!dialog.open) {
      dialog.showModal();
    }

    try {
      const endpoint = state.activeChatId
        ? "/api/v1/chats/" +
          encodeURIComponent(state.activeChatId) +
          "/members/" +
          encodeURIComponent(telegramUserId)
        : "/api/v1/suspicious-members/" + encodeURIComponent(telegramUserId);
      const res = await apiFetch(endpoint);
      if (res.status === 404) {
        container.replaceChildren();
        const box = document.createElement("div");
        box.className = "state-box";
        const p = document.createElement("p");
        p.className = "state-title";
        p.textContent = "A'zo topilmadi (ID: " + telegramUserId + ")";
        box.appendChild(p);
        container.appendChild(box);
        return;
      }
      if (!res.ok) {
        throw new Error(await errorReason(res));
      }
      const data = await res.json();
      renderMemberDetailContent(data);
    } catch (err) {
      container.replaceChildren();
      const box = document.createElement("div");
      box.className = "state-box state-error";
      const p = document.createElement("p");
      p.className = "state-title";
      p.textContent = "Tafsilotlar yuklanmadi";
      const detail = document.createElement("p");
      detail.className = "muted";
      detail.textContent = err.message || "Tarmoq xatosi";
      box.appendChild(p);
      box.appendChild(detail);
      box.appendChild(
        makeButton("Qayta urinish", "btn-secondary btn-sm", () => openMemberDetail(telegramUserId))
      );
      container.appendChild(box);
    }
  }

  function renderMemberDetailContent(data) {
    const member = data.member || null;
    const acct = data.account || (member
      ? {
          memberId: member.memberId,
          telegramUserId: member.telegramUserId,
          currentUsername: member.currentUsername,
          firstName: member.firstName,
          lastName: member.lastName,
          bio: member.bio,
          hasProfilePhoto: member.hasProfilePhoto,
          joinedAt: member.joinedAt,
          membershipStatus: member.membershipStatus,
          currentRisk: member.riskLevel
            ? {
                riskLevel: member.riskLevel,
                riskScore: member.riskScore || 0,
                explanation: member.riskExplanation || "",
              }
            : null,
          previousUsernames: [],
          riskHistory: [],
          evidences: [],
        }
      : null);
    const decisions = data.decisions || [];
    const notes = data.notes || [];
    const container = el("modalBody");
    container.replaceChildren();
    if (!acct) {
      return;
    }

    const fullName = [acct.firstName, acct.lastName].filter(Boolean).join(" ").trim();
    el("modalTitle").textContent = fullName || (acct.currentUsername ? "@" + acct.currentUsername : "Telegram ID: " + acct.telegramUserId);
    el("modalSubtitle").textContent = "Telegram ID: " + acct.telegramUserId;

    // 1. Profile Summary Card
    const profileCard = document.createElement("section");
    profileCard.className = "profile-card";

    const profileTop = document.createElement("div");
    profileTop.className = "profile-top";

    const badgesLeft = document.createElement("div");
    badgesLeft.className = "actions-row";
    if (acct.currentRisk) {
      const rp = makePill(
        acct.currentRisk.riskLevel + " · " + acct.currentRisk.riskScore + " ball",
        acct.currentRisk.riskLevel
      );
      rp.classList.add("tabular-nums");
      badgesLeft.appendChild(rp);
    }
    badgesLeft.appendChild(
      makePill(
        STATUS_LABELS[acct.membershipStatus] || acct.membershipStatus || "-",
        acct.membershipStatus
      )
    );
    profileTop.appendChild(badgesLeft);
    profileTop.appendChild(makeIdInline(acct.telegramUserId, "Telegram ID", true));
    profileCard.appendChild(profileTop);

    if (acct.currentRisk && acct.currentRisk.explanation) {
      const expl = document.createElement("p");
      expl.className = "timeline-text";
      expl.textContent = acct.currentRisk.explanation;
      profileCard.appendChild(expl);
    }

    const metaGrid = document.createElement("div");
    metaGrid.className = "profile-meta-grid";

    // Username with copy + Telegram link
    const userPair = document.createElement("div");
    const userLbl = document.createElement("span");
    userLbl.className = "meta-pair-label";
    userLbl.textContent = "Username";
    const userVal = document.createElement("div");
    userVal.className = "meta-pair-value";
    if (acct.currentUsername) {
      userVal.appendChild(makeIdInline("@" + acct.currentUsername, "Username", false));
      if (isSafeTelegramUsername(acct.currentUsername)) {
        const tgLink = document.createElement("a");
        tgLink.href = "https://t.me/" + acct.currentUsername;
        tgLink.target = "_blank";
        tgLink.rel = "noopener noreferrer";
        tgLink.className = "timeline-link";
        tgLink.textContent = "Telegram profil";
        tgLink.appendChild(createSvgIcon("external"));
        const br = document.createElement("br");
        userVal.appendChild(br);
        userVal.appendChild(tgLink);
      }
    } else {
      userVal.textContent = "O'rnatilmagan";
    }
    userPair.appendChild(userLbl);
    userPair.appendChild(userVal);
    metaGrid.appendChild(userPair);

    const addPair = (label, valueText) => {
      const pair = document.createElement("div");
      const lbl = document.createElement("span");
      lbl.className = "meta-pair-label";
      lbl.textContent = label;
      const val = document.createElement("span");
      val.className = "meta-pair-value";
      val.textContent = valueText;
      pair.appendChild(lbl);
      pair.appendChild(val);
      metaGrid.appendChild(pair);
    };

    const photoLabel =
      acct.hasProfilePhoto === true
        ? "Bor"
        : acct.hasProfilePhoto === false
          ? "Yo'q"
          : "Noma'lum";
    addPair("Profil rasmi", photoLabel);
    addPair("Guruhga qo'shilgan", acct.joinedAt ? formatRelativeWithExact(acct.joinedAt) : "Noma'lum");
    if (member) {
      addPair("Xabarlar soni", String(member.messageCount || 0));
      addPair("Oxirgi faollik", member.lastSeenAt ? formatRelativeWithExact(member.lastSeenAt) : "-");
      if (member.mutedUntil) {
        addPair("Mute tugashi", formatExactDate(member.mutedUntil));
      }
      addPair("Oq ro'yxat", member.whitelisted ? "Ha (Oq ro'yxatda)" : "Yo'q");
    }
    addPair("Bio", acct.bio && acct.bio.trim() ? acct.bio : "Kiritilmagan");

    if (Array.isArray(acct.previousUsernames) && acct.previousUsernames.length > 0) {
      addPair(
        "Avvalgi username'lar",
        acct.previousUsernames.map((u) => "@" + u).join(", ")
      );
    }

    profileCard.appendChild(metaGrid);
    container.appendChild(profileCard);

    // 2. Moderation Actions Bar
    const activeBan =
      decisions.some((d) => d.activeBan) || acct.membershipStatus === "KICKED";
    const isMuted = acct.membershipStatus === "RESTRICTED";

    if (canWrite()) {
      const actionBar = document.createElement("section");
      actionBar.className = "decision-bar";
      actionBar.setAttribute("aria-label", "Moderatsiya qarorlari");

      const targetLabel = fullName || (acct.currentUsername ? "@" + acct.currentUsername : "ID " + acct.telegramUserId);
      if (activeBan) {
        actionBar.appendChild(
          makeButton("Bandan chiqarish (UNBAN)", "btn-ok", () =>
            promptModerationDecision(acct.telegramUserId, targetLabel, "UNBAN")
          )
        );
      } else {
        actionBar.appendChild(
          makeButton("BAN qilish", "btn-danger", () =>
            promptModerationDecision(acct.telegramUserId, targetLabel, "BAN")
          )
        );
        if (isMuted) {
          actionBar.appendChild(
            makeButton("UNMUTE", "btn-ok", () =>
              promptModerationDecision(acct.telegramUserId, targetLabel, "UNMUTE")
            )
          );
        } else {
          actionBar.appendChild(
            makeButton("MUTE", "btn-secondary", () =>
              promptModerationDecision(acct.telegramUserId, targetLabel, "MUTE")
            )
          );
        }
        actionBar.appendChild(
          makeButton("KICK", "btn-danger-outline", () =>
            promptModerationDecision(acct.telegramUserId, targetLabel, "KICK")
          )
        );
        actionBar.appendChild(
          makeButton("Kuzatish (7k)", "btn-secondary", () =>
            promptModerationDecision(acct.telegramUserId, targetLabel, "WATCH")
          )
        );
        if (member && member.whitelisted && state.activeChatId) {
          actionBar.appendChild(
            makeButton("Oq ro'yxatdan chiqarish", "btn-secondary", () =>
              toggleChatWhitelist(acct.telegramUserId, false)
            )
          );
        } else {
          actionBar.appendChild(
            makeButton("Oq ro'yxat / Xato", "btn-secondary", () =>
              promptModerationDecision(acct.telegramUserId, targetLabel, "FALSE_POSITIVE")
            )
          );
        }
      }
      container.appendChild(actionBar);
    } else {
      const roNote = document.createElement("div");
      roNote.className = "alert-box alert-info";
      roNote.textContent = effectiveRole() + " rolida qaror qabul qilish o'chirilgan.";
      container.appendChild(roNote);
    }

    // 3. Evidences Timeline
    const evSection = document.createElement("section");
    const evTitle = document.createElement("h4");
    evTitle.className = "drawer-section-title";
    const evs = acct.evidences || [];
    evTitle.textContent = "Dalillar (" + evs.length + ")";
    evSection.appendChild(evTitle);

    if (evs.length === 0) {
      const empty = document.createElement("p");
      empty.className = "muted";
      empty.textContent = "Qayd etilgan dalillar yo'q.";
      evSection.appendChild(empty);
    } else {
      const timeline = document.createElement("ol");
      timeline.className = "timeline";
      for (const ev of evs) {
        const li = document.createElement("li");
        li.className = "timeline-item";

        const head = document.createElement("div");
        head.className = "timeline-head";

        const meta = SIGNAL_META[ev.signalCode] || { label: ev.signalCode, group: "c" };
        const sigTag = document.createElement("span");
        sigTag.className = "signal-tag signal-" + meta.group;
        sigTag.textContent = ev.signalCode + " · " + meta.label;
        head.appendChild(sigTag);

        const time = document.createElement("span");
        time.className = "cell-sub tabular-nums";
        time.textContent = formatRelativeWithExact(ev.occurredAt);
        head.appendChild(time);
        li.appendChild(head);

        const summary = document.createElement("p");
        summary.className = "timeline-text";
        summary.textContent = ev.summary || "-";
        li.appendChild(summary);

        if (isSafeHttpsUrl(ev.externalLink)) {
          const link = document.createElement("a");
          link.href = ev.externalLink;
          link.target = "_blank";
          link.rel = "noopener noreferrer";
          link.className = "timeline-link";
          link.textContent = "Tashqi xabarni ochish";
          link.appendChild(createSvgIcon("external"));
          li.appendChild(link);
        }

        timeline.appendChild(li);
      }
      evSection.appendChild(timeline);
    }
    container.appendChild(evSection);

    // 4. Moderation Decisions History
    const decSection = document.createElement("section");
    const decTitle = document.createElement("h4");
    decTitle.className = "drawer-section-title";
    decTitle.textContent = "Moderatsiya tarixi (" + decisions.length + ")";
    decSection.appendChild(decTitle);

    if (decisions.length === 0) {
      const empty = document.createElement("p");
      empty.className = "muted";
      empty.textContent = "Bu a'zo bo'yicha hali moderatsiya qarori qabul qilinmagan.";
      decSection.appendChild(empty);
    } else {
      const list = document.createElement("div");
      list.className = "history-list";
      for (const d of decisions) {
        const item = document.createElement("div");
        item.className = "history-item";

        const top = document.createElement("div");
        top.className = "history-top";

        const left = document.createElement("div");
        left.className = "actions-row";
        left.appendChild(makePill(d.decisionType, d.decisionType));
        if (d.activeBan) {
          left.appendChild(makePill("Faol ban", "critical"));
        }
        top.appendChild(left);

        const dt = document.createElement("span");
        dt.className = "cell-sub tabular-nums";
        dt.textContent = formatRelativeWithExact(d.decidedAt);
        top.appendChild(dt);
        item.appendChild(top);

        const actorLine = document.createElement("span");
        actorLine.className = "muted";
        actorLine.textContent =
          "Admin: " +
          (d.decidedByActor || (d.decidedByTelegramId ? "ID " + d.decidedByTelegramId : "Noma'lum"));
        item.appendChild(actorLine);

        if (d.reason) {
          const reasonLine = document.createElement("span");
          reasonLine.textContent = "Sabab: " + d.reason;
          item.appendChild(reasonLine);
        }

        list.appendChild(item);
      }
      decSection.appendChild(list);
    }
    container.appendChild(decSection);

    // 4B. Admin Notes Section (tenant-scoped)
    if (state.activeChatId) {
      const notesSec = document.createElement("section");
      const nTitle = document.createElement("h4");
      nTitle.className = "drawer-section-title";
      nTitle.textContent = "Admin izohlari (" + notes.length + ")";
      notesSec.appendChild(nTitle);

      if (notes.length === 0) {
        const empty = document.createElement("p");
        empty.className = "muted";
        empty.textContent = "Hozircha izoh qoldirilmagan.";
        notesSec.appendChild(empty);
      } else {
        const nList = document.createElement("div");
        nList.className = "history-list";
        for (const n of notes) {
          const item = document.createElement("div");
          item.className = "history-item";
          const top = document.createElement("div");
          top.className = "history-top";
          const auth = document.createElement("strong");
          auth.textContent = n.authorDisplayName || "Admin";
          const dt = document.createElement("span");
          dt.className = "cell-sub tabular-nums";
          dt.textContent = formatRelativeWithExact(n.createdAt);
          top.appendChild(auth);
          top.appendChild(dt);
          const body = document.createElement("p");
          body.className = "timeline-text";
          body.textContent = n.noteText;
          item.appendChild(top);
          item.appendChild(body);
          nList.appendChild(item);
        }
        notesSec.appendChild(nList);
      }

      if (canWrite()) {
        const nForm = document.createElement("form");
        nForm.className = "note-form";
        const nInput = document.createElement("input");
        nInput.type = "text";
        nInput.maxLength = 500;
        nInput.placeholder = "Yangi admin izohi yozing...";
        const nBtn = makeButton("Qo'shish", "btn-secondary btn-sm", null);
        nBtn.type = "submit";
        nForm.appendChild(nInput);
        nForm.appendChild(nBtn);
        nForm.addEventListener("submit", async (e) => {
          e.preventDefault();
          const txt = nInput.value.trim();
          if (!txt) {
            return;
          }
          setButtonBusy(nBtn, true);
          try {
            const r = await apiFetch(
              "/api/v1/chats/" +
                encodeURIComponent(state.activeChatId) +
                "/members/" +
                encodeURIComponent(acct.telegramUserId) +
                "/notes",
              { method: "POST", body: JSON.stringify({ noteText: txt }) }
            );
            if (!r.ok) {
              showToast("Izoh saqlanmadi: " + (await errorReason(r)), "error");
              return;
            }
            showToast("Izoh saqlandi.", "success");
            await openMemberDetail(acct.telegramUserId);
          } finally {
            setButtonBusy(nBtn, false);
          }
        });
        notesSec.appendChild(nForm);
      }
      container.appendChild(notesSec);
    }

    // 4C. Human Detection Accuracy Feedback (append-only, tenant-scoped)
    if (state.activeChatId) {
      const fbList = Array.isArray(data.feedback) ? data.feedback : [];
      const fbSec = document.createElement("section");
      const fbTitle = document.createElement("h4");
      fbTitle.className = "drawer-section-title";
      fbTitle.textContent = i18nT("feedbackSectionTitle") + " (" + fbList.length + ")";
      fbSec.appendChild(fbTitle);

      if (canWrite()) {
        const fbBar = document.createElement("div");
        fbBar.className = "actions-row";
        const verdicts = [
          { code: "CONFIRMED_SUSPICIOUS", label: i18nT("feedbackConfirmed"), cls: "btn-danger-outline btn-sm" },
          { code: "FALSE_POSITIVE", label: i18nT("feedbackFalsePositive"), cls: "btn-ok btn-sm" },
          { code: "NEEDS_REVIEW", label: i18nT("feedbackNeedsReview"), cls: "btn-secondary btn-sm" },
          { code: "INSUFFICIENT_EVIDENCE", label: i18nT("feedbackInsufficient"), cls: "btn-ghost btn-sm" },
        ];
        for (const v of verdicts) {
          fbBar.appendChild(
            makeButton(v.label, v.cls, async () => {
              try {
                const res = await apiFetch(
                  "/api/v1/chats/" +
                    encodeURIComponent(state.activeChatId) +
                    "/members/" +
                    encodeURIComponent(acct.telegramUserId) +
                    "/feedback",
                  {
                    method: "POST",
                    body: JSON.stringify({ verdict: v.code, note: null }),
                  }
                );
                if (!res.ok) {
                  showToast(await errorReason(res), "error");
                  return;
                }
                showToast(i18nT("feedbackSaved"), "success");
                await openMemberDetail(acct.telegramUserId);
              } catch (err) {
                showToast(err.message || "Xatolik", "error");
              }
            })
          );
        }
        fbSec.appendChild(fbBar);
      }

      if (fbList.length > 0) {
        const hist = document.createElement("div");
        hist.className = "history-list";
        for (const fb of fbList) {
          const item = document.createElement("div");
          item.className = "history-item";
          const top = document.createElement("div");
          top.className = "history-top";
          top.appendChild(makePill(fb.verdict, fb.verdict === "CONFIRMED_SUSPICIOUS" ? "high" : fb.verdict === "FALSE_POSITIVE" ? "ok" : "medium"));
          const dt = document.createElement("span");
          dt.className = "cell-sub tabular-nums";
          dt.textContent = formatRelativeWithExact(fb.createdAt);
          top.appendChild(dt);
          item.appendChild(top);
          const meta = document.createElement("span");
          meta.className = "muted";
          meta.textContent =
            (fb.reviewerName || "Admin") +
            " (" +
            fb.reviewerRole +
            ") · " +
            fb.riskLevelAtReview +
            " (" +
            fb.riskScoreAtReview +
            ")";
          item.appendChild(meta);
          hist.appendChild(item);
        }
        fbSec.appendChild(hist);
      }
      container.appendChild(fbSec);
    }

    // 5. Risk History (collapsible if multiple)
    const history = acct.riskHistory || [];
    if (history.length > 1) {
      const details = document.createElement("details");
      details.className = "json-details";
      const summary = document.createElement("summary");
      summary.textContent = "Risk baholash tarixi (" + history.length + ")";
      details.appendChild(summary);

      const hList = document.createElement("div");
      hList.className = "history-list";
      for (const r of history) {
        const row = document.createElement("div");
        row.className = "history-item";
        const top = document.createElement("div");
        top.className = "history-top";
        top.appendChild(
          makePill(
            r.riskLevel + " · " + r.riskScore + (r.current ? " (joriy)" : ""),
            r.riskLevel
          )
        );
        const ts = document.createElement("span");
        ts.className = "cell-sub tabular-nums";
        ts.textContent = formatExactDate(r.assessedAt);
        top.appendChild(ts);
        row.appendChild(top);
        if (r.explanation) {
          const ex = document.createElement("span");
          ex.className = "muted";
          ex.textContent = r.explanation;
          row.appendChild(ex);
        }
        hList.appendChild(row);
      }
      details.appendChild(hList);
      container.appendChild(details);
    }
  }

  // =========================================================================
  // Custom Confirmation Dialog (replaces window.confirm)
  // =========================================================================

  function openConfirmModal(options) {
    const dialog = el("confirmDialog");
    const iconEl = el("confirmIcon");
    iconEl.replaceChildren();
    iconEl.className = "confirm-icon" + (options.iconClass ? " " + options.iconClass : "");
    iconEl.appendChild(createSvgIcon(options.iconClass ? "alert" : "shield"));

    el("confirmTitle").textContent = options.title || "Amalni tasdiqlash";
    el("confirmTarget").textContent = options.target || "";
    el("confirmMessage").textContent = options.message || "";

    const warnBox = el("confirmWarning");
    warnBox.textContent = options.warning || "";
    warnBox.hidden = !options.warning;

    const durWrap = el("confirmDurationWrap");
    const durSel = el("confirmDurationSelect");
    durWrap.hidden = !options.showDuration;
    durSel.value = options.defaultDuration ? String(options.defaultDuration) : "";

    const reasonWrap = el("confirmReasonWrap");
    const reasonInput = el("confirmReasonInput");
    reasonWrap.hidden = !options.showReason;
    reasonInput.value = "";
    reasonInput.placeholder = options.reasonPlaceholder || "Ixtiyoriy izoh...";

    const proceedBtn = el("confirmProceedBtn");
    proceedBtn.className = "btn " + (options.buttonClass || "btn-primary");
    proceedBtn.textContent = options.buttonText || "Tasdiqlash";
    proceedBtn.disabled = false;
    proceedBtn.classList.remove("is-busy");
    delete proceedBtn.dataset.origLabel;

    state.pendingConfirmHandler = options.onConfirm;
    state.confirmBusy = false;
    dialog.showModal();
  }

  async function handleConfirmSubmit(event) {
    event.preventDefault();
    if (state.confirmBusy || !state.pendingConfirmHandler) {
      return;
    }
    const handler = state.pendingConfirmHandler;
    const proceedBtn = el("confirmProceedBtn");
    const cancelBtn = el("confirmCancelBtn");
    const reason = el("confirmReasonInput").value.trim();
    const rawDur = el("confirmDurationWrap").hidden ? "" : el("confirmDurationSelect").value;
    const durationHours = rawDur ? Number(rawDur) : null;

    state.confirmBusy = true;
    cancelBtn.disabled = true;
    setButtonBusy(proceedBtn, true, "Bajarilmoqda...");

    try {
      await handler(reason, durationHours);
      el("confirmDialog").close();
    } finally {
      state.confirmBusy = false;
      cancelBtn.disabled = false;
      setButtonBusy(proceedBtn, false);
    }
  }

  function promptModerationDecision(telegramUserId, displayLabel, decision) {
    const meta = DECISION_META[decision];
    if (!meta) {
      return;
    }
    openConfirmModal({
      title: meta.title,
      target:
        (displayLabel ? displayLabel + " · " : "") + "Telegram ID: " + telegramUserId,
      message: "Ushbu moderatsiya qarorini qo'llashni tasdiqlaysizmi?",
      warning: meta.warning,
      showDuration: Boolean(meta.showDuration),
      defaultDuration: decision === "MUTE" ? 24 : "",
      showReason: true,
      reasonPlaceholder: meta.defaultReason,
      buttonText: meta.button,
      buttonClass: meta.buttonClass,
      iconClass: meta.iconClass,
      onConfirm: async (customReason, durationHours) => {
        await executeModerationDecision(
          telegramUserId,
          decision,
          customReason || meta.defaultReason,
          durationHours
        );
      },
    });
  }

  async function executeModerationDecision(telegramUserId, decision, reason, durationHours) {
    const endpoint = state.activeChatId
      ? "/api/v1/chats/" +
        encodeURIComponent(state.activeChatId) +
        "/members/" +
        encodeURIComponent(telegramUserId) +
        "/decisions"
      : "/api/v1/suspicious-members/" + encodeURIComponent(telegramUserId) + "/decisions";
    const bodyPayload = { decision, reason };
    if (durationHours) {
      bodyPayload.durationHours = durationHours;
    }
    const res = await apiFetch(endpoint, {
      method: "POST",
      headers: { "Idempotency-Key": newIdempotencyKey() },
      body: JSON.stringify(bodyPayload),
    });
    if (res.status === 502) {
      showToast(
        "Telegram qarorni bajarmadi: " + (await errorReason(res)) + ". Bot huquqlarini tekshiring.",
        "error"
      );
      return;
    }
    if (!res.ok) {
      showToast("Qaror bajarilmadi: " + (await errorReason(res)), "error");
      return;
    }
    const body = await res.json();
    showToast("Qaror bajarildi (" + decision + "): " + body.message, "success");
    await Promise.all([loadMembers(false), loadSuspects(false), loadStats(), loadOverview()]);
    if (el("memberDialog").open && state.currentMemberId === String(telegramUserId)) {
      await openMemberDetail(telegramUserId);
    }
  }

  async function toggleChatWhitelist(telegramUserId, add) {
    if (!state.activeChatId) {
      return;
    }
    const res = await apiFetch(
      "/api/v1/chats/" +
        encodeURIComponent(state.activeChatId) +
        "/members/" +
        encodeURIComponent(telegramUserId) +
        "/whitelist",
      { method: add ? "POST" : "DELETE", body: add ? JSON.stringify({ reason: "Web UI" }) : undefined }
    );
    if (!res.ok) {
      showToast("Oq ro'yxat yangilanmadi: " + (await errorReason(res)), "error");
      return;
    }
    showToast(add ? "Oq ro'yxatga qo'shildi." : "Oq ro'yxatdan chiqarildi.", "success");
    await loadMembers(false);
    if (el("memberDialog").open) {
      await openMemberDetail(telegramUserId);
    }
  }

  // =========================================================================
  // All Members Directory + Bulk Actions
  // =========================================================================

  async function loadMembers(append) {
    if (append && state.membersLoading) {
      return;
    }
    if (!append && state.membersAbortCtrl) {
      state.membersAbortCtrl.abort();
      state.membersAbortCtrl = null;
    }
    if (!state.activeChatId) {
      el("membersBody").replaceChildren();
      el("membersCards").replaceChildren();
      el("membersSummaryLine").textContent = "Kuzatilayotgan faol guruh tanlanmagan";
      return;
    }
    const ctrl = typeof AbortController !== "undefined" ? new AbortController() : null;
    state.membersAbortCtrl = ctrl;
    state.membersLoading = true;
    showBoxError("membersErrorBox", "");
    const moreBtn = el("loadMoreMembersBtn");
    if (append) {
      setButtonBusy(moreBtn, true, "Yuklanmoqda...");
    } else {
      state.membersNextCursor = null;
      state.selectedMemberIds.clear();
      updateBulkBar();
      renderTableSkeleton(el("membersBody"), 8, 5);
      renderCardsSkeleton(el("membersCards"), 3);
      el("membersPagination").hidden = true;
    }

    try {
      const params = new URLSearchParams();
      params.set("limit", "25");
      const f = state.memberFilter;
      if (f === "ACTIVE" || f === "RESTRICTED" || f === "KICKED" || f === "LEFT") {
        params.set("status", f);
      } else if (f === "NEW24") {
        params.set("joinedWithinHours", "24");
      } else if (f === "NEW168") {
        params.set("joinedWithinHours", "168");
      } else if (f === "SUSPICIOUS") {
        params.set("riskLevel", "SUSPICIOUS");
      } else if (f === "WHITELISTED") {
        params.set("whitelisted", "true");
      }
      const q = el("membersSearch").value.trim();
      if (q) {
        params.set("q", q);
      }
      if (append && state.membersNextCursor) {
        params.set("cursor", state.membersNextCursor);
      }

      const fetchOpts = ctrl ? { signal: ctrl.signal } : {};
      const res = await apiFetch(
        "/api/v1/chats/" + encodeURIComponent(state.activeChatId) + "/members?" + params.toString(),
        fetchOpts
      );
      if (!res.ok) {
        throw new Error(await errorReason(res));
      }
      const page = await res.json();
      if (state.membersAbortCtrl !== ctrl) {
        return;
      }
      const incoming = page.items || [];
      state.membersItems = append ? state.membersItems.concat(incoming) : incoming;
      state.membersNextCursor = page.nextCursor || null;

      if (page.stats) {
        el("mkTotal").textContent = String(page.stats.totalMembers || 0);
        el("mkActive").textContent = String(page.stats.activeMembers || 0);
        el("mkNew24").textContent = String(page.stats.joinedLast24h || 0);
        el("mkMuted").textContent = String(page.stats.mutedMembers || 0);
        el("mkBanned").textContent = String(page.stats.bannedMembers || 0);
        el("mkSuspicious").textContent = String(page.stats.suspiciousMembers || 0);
        const mb = el("membersCountBadge");
        mb.textContent = String(page.stats.totalMembers || 0);
        mb.hidden = (page.stats.totalMembers || 0) === 0;
      }
      renderMembersList();
    } catch (err) {
      if (err && err.name === "AbortError") {
        return;
      }
      if (!append) {
        el("membersBody").replaceChildren();
        el("membersCards").replaceChildren();
      }
      showBoxError("membersErrorBox", err.message || "A'zolar yuklanmadi", () => loadMembers(append));
    } finally {
      if (state.membersAbortCtrl === ctrl) {
        state.membersLoading = false;
        state.membersAbortCtrl = null;
        setButtonBusy(moreBtn, false);
      }
    }
  }

  function updateBulkBar() {
    const count = state.selectedMemberIds.size;
    const bar = el("bulkActionBar");
    if (!bar) {
      return;
    }
    bar.hidden = count === 0 || !canWrite();
    el("bulkSelectedCount").textContent = count + " ta a'zo tanlandi";
    const selectAll = el("selectAllMembersCb");
    if (selectAll) {
      selectAll.checked =
        state.membersItems.length > 0 && count === state.membersItems.length;
    }
  }

  function sortedMembers(list) {
    if (!state.memberSortKey) {
      return list;
    }
    const dir = state.memberSortDir === "asc" ? 1 : -1;
    const copy = list.slice();
    copy.sort((a, b) => {
      if (state.memberSortKey === "risk") {
        return ((a.riskScore || 0) - (b.riskScore || 0)) * dir;
      }
      if (state.memberSortKey === "messages") {
        return ((a.messageCount || 0) - (b.messageCount || 0)) * dir;
      }
      const ta = a.lastSeenAt ? Date.parse(a.lastSeenAt) : 0;
      const tb = b.lastSeenAt ? Date.parse(b.lastSeenAt) : 0;
      return (ta - tb) * dir;
    });
    return copy;
  }

  function renderMembersList() {
    const items = sortedMembers(state.membersItems);
    const writable = canWrite();
    el("membersSummaryLine").textContent =
      items.length + " ta a'zo yuklandi" + (state.membersNextCursor ? " (yana mavjud)" : "");

    const tbody = el("membersBody");
    const cards = el("membersCards");
    tbody.replaceChildren();
    cards.replaceChildren();

    if (items.length === 0) {
      const box = document.createElement("div");
      box.className = "state-box";
      const p = document.createElement("p");
      p.className = "state-title";
      p.textContent = i18nT("emptyMembersFilter", "Ushbu filtrda a'zolar topilmadi");
      box.appendChild(p);

      const tr = document.createElement("tr");
      const td = document.createElement("td");
      td.colSpan = 8;
      td.appendChild(box.cloneNode(true));
      tr.appendChild(td);
      tbody.appendChild(tr);
      cards.appendChild(box);
    } else {
      const rowFrag = document.createDocumentFragment();
      const cardFrag = document.createDocumentFragment();
      for (const m of items) {
        rowFrag.appendChild(buildMemberRow(m, writable));
        cardFrag.appendChild(buildMemberCard(m, writable));
      }
      tbody.appendChild(rowFrag);
      cards.appendChild(cardFrag);
    }

    const pagination = el("membersPagination");
    if (items.length > 0 && state.membersNextCursor) {
      pagination.hidden = false;
      el("membersLoadedInfo").textContent = items.length + " ta yuklandi · Keyingi sahifa mavjud";
      el("loadMoreMembersBtn").hidden = false;
    } else {
      pagination.hidden = true;
    }
    updateBulkBar();
  }

  function buildMemberActions(m, writable) {
    const row = document.createElement("div");
    row.className = "actions-row";
    row.appendChild(
      makeButton(i18nT("actDetail", "Tafsilot"), "btn-secondary btn-sm", () =>
        openMemberDetail(m.telegramUserId)
      )
    );
    if (writable) {
      const lbl = m.currentUsername ? "@" + m.currentUsername : m.firstName || "ID " + m.telegramUserId;
      if (m.membershipStatus === "KICKED") {
        row.appendChild(
          makeButton(i18nT("actUnban", "Blokdan ochish"), "btn-ok btn-sm", () =>
            promptModerationDecision(m.telegramUserId, lbl, "UNBAN")
          )
        );
      } else {
        row.appendChild(
          makeButton(i18nT("actBan", "Bloklash"), "btn-danger btn-sm", () =>
            promptModerationDecision(m.telegramUserId, lbl, "BAN")
          )
        );
        if (m.membershipStatus === "RESTRICTED") {
          row.appendChild(
            makeButton(i18nT("actUnmute", "Ruxsat berish"), "btn-ok btn-sm", () =>
              promptModerationDecision(m.telegramUserId, lbl, "UNMUTE")
            )
          );
        } else {
          row.appendChild(
            makeButton("MUTE", "btn-secondary btn-sm", () =>
              promptModerationDecision(m.telegramUserId, lbl, "MUTE")
            )
          );
        }
      }
    }
    return row;
  }

  function buildMemberRow(m, writable) {
    const tr = document.createElement("tr");

    if (writable) {
      const cbTd = document.createElement("td");
      cbTd.className = "checkbox-col";
      const cb = document.createElement("input");
      cb.type = "checkbox";
      cb.checked = state.selectedMemberIds.has(m.telegramUserId);
      cb.setAttribute("aria-label", "Tanlash " + m.telegramUserId);
      cb.addEventListener("change", () => {
        if (cb.checked) {
          state.selectedMemberIds.add(m.telegramUserId);
        } else {
          state.selectedMemberIds.delete(m.telegramUserId);
        }
        updateBulkBar();
      });
      cbTd.appendChild(cb);
      tr.appendChild(cbTd);
    }

    const idTd = document.createElement("td");
    idTd.appendChild(makeIdInline(m.telegramUserId, "Telegram ID", true));
    tr.appendChild(idTd);

    const whoTd = document.createElement("td");
    if (m.currentUsername) {
      whoTd.appendChild(makeIdInline("@" + m.currentUsername, "Username", false));
    }
    const name = [m.firstName, m.lastName].filter(Boolean).join(" ").trim();
    const nmSpan = document.createElement("span");
    nmSpan.className = m.currentUsername ? "cell-sub" : "cell-main";
    nmSpan.textContent = name || (m.currentUsername ? "" : "Ismsiz");
    if (nmSpan.textContent) {
      whoTd.appendChild(nmSpan);
    }
    tr.appendChild(whoTd);

    const stTd = document.createElement("td");
    stTd.appendChild(
      makePill(STATUS_LABELS[m.membershipStatus] || m.membershipStatus, m.membershipStatus)
    );
    if (m.whitelisted) {
      stTd.appendChild(document.createTextNode(" "));
      stTd.appendChild(makePill("Oq ro'yxat", "active"));
    }
    tr.appendChild(stTd);

    const riskTd = document.createElement("td");
    if (m.riskLevel) {
      riskTd.appendChild(makePill(riskText(m.riskLevel) + " · " + (m.riskScore || 0), m.riskLevel));
    } else {
      riskTd.textContent = "-";
    }
    tr.appendChild(riskTd);

    const msgTd = document.createElement("td");
    msgTd.className = "tabular-nums";
    msgTd.textContent = String(m.messageCount || 0);
    tr.appendChild(msgTd);

    const seenTd = document.createElement("td");
    seenTd.className = "tabular-nums";
    seenTd.textContent = formatRelativeWithExact(m.lastSeenAt);
    tr.appendChild(seenTd);

    const actTd = document.createElement("td");
    actTd.appendChild(buildMemberActions(m, writable));
    tr.appendChild(actTd);

    return tr;
  }

  function buildMemberCard(m, writable) {
    const card = document.createElement("article");
    card.className = "mobile-card";
    const head = document.createElement("div");
    head.className = "mobile-card-head";

    const left = document.createElement("div");
    left.className = "actions-row";
    if (writable) {
      const cb = document.createElement("input");
      cb.type = "checkbox";
      cb.checked = state.selectedMemberIds.has(m.telegramUserId);
      cb.addEventListener("change", () => {
        if (cb.checked) {
          state.selectedMemberIds.add(m.telegramUserId);
        } else {
          state.selectedMemberIds.delete(m.telegramUserId);
        }
        updateBulkBar();
      });
      left.appendChild(cb);
    }
    left.appendChild(makeIdInline(m.telegramUserId, "Telegram ID", true));
    head.appendChild(left);
    head.appendChild(
      makePill(STATUS_LABELS[m.membershipStatus] || m.membershipStatus, m.membershipStatus)
    );
    card.appendChild(head);

    const meta = document.createElement("div");
    meta.className = "mobile-card-meta";
    if (m.currentUsername) {
      meta.appendChild(makeIdInline("@" + m.currentUsername, "Username", false));
    }
    if (m.riskLevel) {
      meta.appendChild(makePill(riskText(m.riskLevel) + " · " + (m.riskScore || 0), m.riskLevel));
    }
    const msgs = document.createElement("span");
    msgs.className = "cell-sub tabular-nums";
    msgs.textContent = (m.messageCount || 0) + " xabar · " + formatRelativeWithExact(m.lastSeenAt);
    meta.appendChild(msgs);
    card.appendChild(meta);

    const acts = buildMemberActions(m, writable);
    acts.className = "mobile-card-actions";
    card.appendChild(acts);
    return card;
  }

  function promptBulkAction(decision, defaultDuration) {
    const ids = Array.from(state.selectedMemberIds);
    if (ids.length === 0 || !state.activeChatId) {
      return;
    }
    const meta = DECISION_META[decision];
    openConfirmModal({
      title: "Ommaviy amal: " + decision + " (" + ids.length + " ta a'zo)",
      target: ids.length + " ta tanlangan foydalanuvchi",
      message: "Tanlangan barcha a'zolarga " + decision + " qarori ketma-ket qo'llanadi.",
      warning: meta ? meta.warning : "",
      showDuration: Boolean(meta && meta.showDuration),
      defaultDuration: defaultDuration || "",
      showReason: true,
      reasonPlaceholder: "Ommaviy moderatsiya sababi",
      buttonText: "Bajarish (" + ids.length + ")",
      buttonClass: meta ? meta.buttonClass : "btn-primary",
      iconClass: meta ? meta.iconClass : "",
      onConfirm: async (reason, durationHours) => {
        const payload = {
          telegramUserIds: ids,
          decision,
          reason: reason || "Web Panel ommaviy " + decision,
        };
        if (durationHours) {
          payload.durationHours = durationHours;
        }
        const res = await apiFetch(
          "/api/v1/chats/" + encodeURIComponent(state.activeChatId) + "/members/bulk-decisions",
          {
            method: "POST",
            headers: { "Idempotency-Key": newIdempotencyKey() },
            body: JSON.stringify(payload),
          }
        );
        if (!res.ok) {
          showToast("Ommaviy amal bajarilmadi: " + (await errorReason(res)), "error");
          return;
        }
        const body = await res.json();
        state.selectedMemberIds.clear();
        updateBulkBar();
        showToast(
          "Bajarildi: " + body.succeeded + " / " + body.total + (body.failed ? " (xato: " + body.failed + ")" : ""),
          body.failed > 0 ? "info" : "success"
        );
        await Promise.all([loadMembers(false), loadSuspects(false), loadStats()]);
      },
    });
  }

  // =========================================================================
  // OWNER Approvals & Client Roles
  // =========================================================================

  function renderTenantsSection() {
    const pendingBox = el("pendingChatsList");
    const managedBox = el("managedChatsList");
    const chatSel = el("clientChatSelect");
    pendingBox.replaceChildren();
    managedBox.replaceChildren();
    chatSel.replaceChildren();

    const pending = state.chats.filter((c) => c.status === "PENDING_APPROVAL");
    const allManaged = state.chats.filter((c) => c.status !== "PENDING_APPROVAL");
    const filter = state.tenantStatusFilter || "ALL";
    const managed =
      filter === "ALL" ? allManaged : allManaged.filter((c) => c.status === filter);

    if (pending.length === 0) {
      const p = document.createElement("p");
      p.className = "muted";
      p.textContent = "Kutilayotgan ulanish so'rovlari yo'q.";
      pendingBox.appendChild(p);
    } else {
      for (const c of pending) {
        const card = document.createElement("article");
        card.className = "mobile-card";
        const head = document.createElement("div");
        head.className = "mobile-card-head";
        const t = document.createElement("strong");
        t.textContent = c.title + " (" + c.chatType + ")";
        head.appendChild(t);
        head.appendChild(makePill("Tasdiq kutilmoqda", "warn"));
        card.appendChild(head);

        const meta = document.createElement("p");
        meta.className = "muted tabular-nums";
        meta.textContent =
          "Chat ID: " +
          c.telegramChatId +
          " · Qo'shgan: " +
          (c.requestedByUsername ? "@" + c.requestedByUsername : c.requestedByTelegramId || "-") +
          " · Ban huquqi: " +
          (c.botCanBan ? "Bor" : "Yo'q");
        card.appendChild(meta);

        const acts = document.createElement("div");
        acts.className = "actions-row";
        acts.appendChild(
          makeButton("Tasdiqlash + CLIENT_ADMIN", "btn-ok btn-sm", () =>
            approveChat(c, "CLIENT_ADMIN")
          )
        );
        acts.appendChild(
          makeButton("Tasdiqlash + VIEWER", "btn-secondary btn-sm", () =>
            approveChat(c, "CLIENT_VIEWER")
          )
        );
        acts.appendChild(
          makeButton("Faqat OWNER", "btn-secondary btn-sm", () => approveChat(c, null))
        );
        acts.appendChild(
          makeButton("Rad etish", "btn-danger btn-sm", () => rejectChat(c))
        );
        card.appendChild(acts);
        pendingBox.appendChild(card);
      }
    }

    for (const c of allManaged) {
      const opt = document.createElement("option");
      opt.value = c.id;
      opt.textContent = c.title + " (" + c.status + ")";
      chatSel.appendChild(opt);
    }

    if (managed.length === 0) {
      const p = document.createElement("p");
      p.className = "muted";
      p.textContent = "Bu filtrda guruh/kanal topilmadi.";
      managedBox.appendChild(p);
    }

    for (const c of managed) {
      const card = document.createElement("article");
      card.className = "mobile-card";
      const head = document.createElement("div");
      head.className = "mobile-card-head";
      const t = document.createElement("strong");
      t.textContent = c.title + " [" + c.chatType + "]";
      head.appendChild(t);
      head.appendChild(
        makePill(STATUS_LABELS[c.status] || c.status, c.status)
      );
      card.appendChild(head);

      const meta = document.createElement("p");
      meta.className = "muted tabular-nums";
      const st = c.memberStats || {};
      meta.textContent =
        "Chat ID: " +
        c.telegramChatId +
        " · Holat: " +
        c.status +
        " · A'zolar: " +
        (st.totalMembers || 0) +
        " · Banned: " +
        (st.bannedMembers || 0);
      card.appendChild(meta);

      const acts = document.createElement("div");
      acts.className = "actions-row";
      const nextSt = c.status === "ACTIVE" ? "PAUSED" : "ACTIVE";
      acts.appendChild(
        makeButton(c.status === "ACTIVE" ? "To'xtatish" : "Yoqish", "btn-secondary btn-sm", () =>
          toggleManagedChat(c, nextSt)
        )
      );
      acts.appendChild(
        makeButton("Mijozlarni ko'rish", "btn-secondary btn-sm", () => {
          chatSel.value = c.id;
          state.clientsChatId = c.id;
          loadChatClients(c.id);
        })
      );
      card.appendChild(acts);
      managedBox.appendChild(card);
    }

    if (allManaged.length > 0) {
      if (!state.clientsChatId || !allManaged.some((c) => c.id === state.clientsChatId)) {
        state.clientsChatId = allManaged[0].id;
      }
      chatSel.value = state.clientsChatId;
      loadChatClients(state.clientsChatId);
    }
  }

  async function approveChat(chat, requesterRole) {
    const res = await apiFetch("/api/v1/chats/" + encodeURIComponent(chat.id) + "/approve", {
      method: "POST",
      headers: { "If-Match": '"' + chat.version + '"' },
      body: JSON.stringify({ requesterRole }),
    });
    if (!res.ok) {
      showToast("Tasdiqlash bajarilmadi: " + (await errorReason(res)), "error");
      return;
    }
    showToast("Chat tasdiqlandi: " + chat.title, "success");
    await loadAll(false);
  }

  async function rejectChat(chat) {
    const res = await apiFetch("/api/v1/chats/" + encodeURIComponent(chat.id) + "/reject", {
      method: "POST",
      headers: { "If-Match": '"' + chat.version + '"' },
    });
    if (!res.ok) {
      showToast("Rad etish bajarilmadi: " + (await errorReason(res)), "error");
      return;
    }
    showToast("So'rov rad etildi va bot chiqib ketdi.", "info");
    await loadAll(false);
  }

  async function toggleManagedChat(chat, nextStatus) {
    const res = await apiFetch("/api/v1/chats/" + encodeURIComponent(chat.id), {
      method: "PATCH",
      headers: { "If-Match": '"' + chat.version + '"' },
      body: JSON.stringify({ status: nextStatus }),
    });
    if (!res.ok) {
      showToast("Holat o'zgarmadi: " + (await errorReason(res)), "error");
      return;
    }
    showToast(chat.title + " -> " + nextStatus, "success");
    await loadChats();
  }

  async function loadChatClients(chatId) {
    if (!chatId) {
      return;
    }
    const box = el("clientsList");
    box.replaceChildren();
    try {
      const res = await apiFetch("/api/v1/chats/" + encodeURIComponent(chatId) + "/clients");
      if (!res.ok) {
        return;
      }
      state.clientsItems = await res.json();
      if (state.clientsItems.length === 0) {
        const p = document.createElement("p");
        p.className = "muted";
        p.textContent = "Bu guruhga hali mijoz biriktirilmagan.";
        box.appendChild(p);
        return;
      }
      for (const r of state.clientsItems) {
        const card = document.createElement("article");
        card.className = "mobile-card";
        const head = document.createElement("div");
        head.className = "mobile-card-head";
        const who = document.createElement("strong");
        who.textContent =
          (r.displayName || "") +
          (r.telegramUsername ? " @" + r.telegramUsername : "") +
          (r.telegramUserId ? " (ID: " + r.telegramUserId + ")" : " (kutilmoqda)");
        head.appendChild(who);
        const pillVariant =
          r.status !== "ACTIVE" ? "kicked" : r.telegramUserId ? "active" : "warn";
        const pillLabel =
          r.status === "ACTIVE" && !r.telegramUserId
            ? roleText(r.role) + " · Kutilmoqda"
            : roleText(r.role) + " · " + (STATUS_LABELS[r.status] || r.status);
        head.appendChild(makePill(pillLabel, pillVariant));
        card.appendChild(head);

        if (r.status === "ACTIVE") {
          const acts = document.createElement("div");
          acts.className = "actions-row";
          const altRole = r.role === "CLIENT_ADMIN" ? "CLIENT_VIEWER" : "CLIENT_ADMIN";
          acts.appendChild(
            makeButton("Rol: " + roleText(altRole), "btn-secondary btn-sm", async () => {
              const ur = await apiFetch(
                "/api/v1/chats/" + encodeURIComponent(chatId) + "/clients/" + encodeURIComponent(r.id),
                {
                  method: "PATCH",
                  headers: { "If-Match": '"' + r.version + '"' },
                  body: JSON.stringify({ role: altRole }),
                }
              );
              if (!ur.ok) {
                showToast("Rol o'zgarmadi: " + (await errorReason(ur)), "error");
                return;
              }
              showToast("Rol yangilandi: " + altRole, "success");
              await loadChatClients(chatId);
            })
          );
          if (r.telegramUserId) {
            acts.appendChild(
              makeButton("Kirish kodi", "btn-secondary btn-sm", async () => {
                const cr = await apiFetch(
                  "/api/v1/chats/" +
                    encodeURIComponent(chatId) +
                    "/clients/" +
                    encodeURIComponent(r.id) +
                    "/login-code",
                  { method: "POST" }
                );
                if (!cr.ok) {
                  showToast("Kod yaratilmadi: " + (await errorReason(cr)), "error");
                  return;
                }
                const issued = await cr.json();
                copyText(issued.code, "Kirish kodi (" + issued.role + "): " + issued.code);
              })
            );
          }
          acts.appendChild(
            makeButton("REVOKE", "btn-danger btn-sm", async () => {
              const dr = await apiFetch(
                "/api/v1/chats/" + encodeURIComponent(chatId) + "/clients/" + encodeURIComponent(r.id),
                { method: "DELETE", headers: { "If-Match": '"' + r.version + '"' } }
              );
              if (!dr.ok) {
                showToast("Bekor qilinmadi: " + (await errorReason(dr)), "error");
                return;
              }
              showToast("Mijoz huquqi darhol bekor qilindi (REVOKE).", "info");
              await loadChatClients(chatId);
            })
          );
          card.appendChild(acts);
        }
        box.appendChild(card);
      }
    } catch (ignored) {
      // ignore
    }
  }

  async function handleAssignClientSubmit(event) {
    event.preventDefault();
    const chatId = el("clientChatSelect").value;
    const rawId = el("clientTgId").value.trim();
    const username = el("clientUsername").value.trim().replace(/^@+/, "");
    const tgId = rawId ? Number(rawId) : null;
    if (!chatId || (!username && (!tgId || !Number.isSafeInteger(tgId) || tgId <= 0))) {
      showToast("Guruh va @username yoki musbat Telegram ID kiriting.", "error");
      return;
    }
    const res = await apiFetch("/api/v1/chats/" + encodeURIComponent(chatId) + "/clients", {
      method: "POST",
      body: JSON.stringify({
        telegramUserId: tgId,
        telegramUsername: username || null,
        displayName: el("clientDisplayName").value.trim() || null,
        role: el("clientRoleSelect").value,
      }),
    });
    if (!res.ok) {
      showToast("Mijoz biriktirilmadi: " + (await errorReason(res)), "error");
      return;
    }
    el("assignClientForm").reset();
    el("clientChatSelect").value = chatId;
    showToast("Mijoz muvaffaqiyatli biriktirildi.", "success");
    await loadChatClients(chatId);
  }

  // =========================================================================
  // External Sources
  // =========================================================================

  async function loadSources() {
    showBoxError("sourcesErrorBox", "");
    el("sourcesConflictBanner").hidden = true;
    renderTableSkeleton(el("sourcesBody"), 6, 3);
    renderCardsSkeleton(el("sourcesCards"), 2);

    try {
      const qs = state.activeChatId ? "?chatId=" + encodeURIComponent(state.activeChatId) : "";
      const res = await apiFetch("/api/v1/external-sources" + qs);
      if (!res.ok) {
        throw new Error(await errorReason(res));
      }
      state.sourcesItems = await res.json();
      const badge = el("sourcesCountBadge");
      badge.textContent = String(state.sourcesItems.length);
      badge.hidden = state.sourcesItems.length === 0;
      renderSourcesList();
    } catch (err) {
      el("sourcesBody").replaceChildren();
      el("sourcesCards").replaceChildren();
      showBoxError("sourcesErrorBox", err.message || "Manbalar yuklanmadi", loadSources);
    }
  }

  function renderSourcesList() {
    const query = el("sourcesSearch").value.trim().toLowerCase();
    const items = state.sourcesItems.filter((src) => {
      if (!query) {
        return true;
      }
      const hay = [
        src.title || "",
        String(src.telegramChatId || ""),
        src.username ? "@" + src.username : "",
        src.sourceType || "",
        src.status || "",
      ]
        .join(" ")
        .toLowerCase();
      return hay.includes(query);
    });

    const tbody = el("sourcesBody");
    const cards = el("sourcesCards");
    tbody.replaceChildren();
    cards.replaceChildren();

    if (items.length === 0) {
      const emptyBox = document.createElement("div");
      emptyBox.className = "state-box";
      const p = document.createElement("p");
      p.className = "state-title";
      p.textContent = query ? "Mos manbalar topilmadi" : "Tashqi manbalar hali qo'shilmagan";
      emptyBox.appendChild(p);

      const tr = document.createElement("tr");
      const td = document.createElement("td");
      td.colSpan = 6;
      td.appendChild(emptyBox.cloneNode(true));
      tr.appendChild(td);
      tbody.appendChild(tr);
      cards.appendChild(emptyBox);
      return;
    }

    for (const src of items) {
      tbody.appendChild(buildSourceRow(src));
      cards.appendChild(buildSourceCard(src));
    }
  }

  function buildSourceLinkNode(src) {
    const wrap = document.createElement("div");
    if (src.username && isSafeTelegramUsername(src.username)) {
      const a = document.createElement("a");
      a.href = "https://t.me/" + src.username;
      a.target = "_blank";
      a.rel = "noopener noreferrer";
      a.textContent = "@" + src.username;
      wrap.appendChild(a);
    } else if (src.username) {
      const span = document.createElement("span");
      span.textContent = "@" + src.username;
      wrap.appendChild(span);
    }
    if (isSafeHttpsUrl(src.inviteLink)) {
      if (wrap.childNodes.length > 0) {
        wrap.appendChild(document.createTextNode(" · "));
      }
      const inv = document.createElement("a");
      inv.href = src.inviteLink;
      inv.target = "_blank";
      inv.rel = "noopener noreferrer";
      inv.textContent = "Taklif havolasi";
      wrap.appendChild(inv);
    }
    if (wrap.childNodes.length === 0) {
      wrap.textContent = "-";
    }
    return wrap;
  }

  function buildSourceActions(src) {
    const row = document.createElement("div");
    row.className = "actions-row";
    if (!canWrite()) {
      const ro = document.createElement("span");
      ro.className = "muted";
      ro.textContent = "Faqat ko'rish";
      row.appendChild(ro);
      return row;
    }
    const nextStatus = src.status === "ACTIVE" ? "PAUSED" : "ACTIVE";
    const toggleBtn = makeButton(
      src.status === "ACTIVE" ? "To'xtatish" : "Yoqish",
      "btn-secondary btn-sm",
      async () => {
        setButtonBusy(toggleBtn, true);
        try {
          await patchSourceStatus(src, nextStatus);
        } finally {
          setButtonBusy(toggleBtn, false);
        }
      }
    );
    row.appendChild(toggleBtn);

    row.appendChild(
      makeButton("O'chirish", "btn-danger btn-sm", () => promptDeleteSource(src))
    );
    return row;
  }

  function buildSourceRow(src) {
    const tr = document.createElement("tr");
    const titleTd = document.createElement("td");
    const t = document.createElement("span");
    t.className = "cell-main";
    t.textContent = src.title;
    titleTd.appendChild(t);
    tr.appendChild(titleTd);

    const idTd = document.createElement("td");
    idTd.appendChild(makeIdInline(src.telegramChatId, "Chat ID", true));
    tr.appendChild(idTd);

    const linkTd = document.createElement("td");
    linkTd.appendChild(buildSourceLinkNode(src));
    tr.appendChild(linkTd);

    const typeTd = document.createElement("td");
    typeTd.appendChild(makePill(src.sourceType, "low"));
    tr.appendChild(typeTd);

    const statusTd = document.createElement("td");
    statusTd.appendChild(
      makePill(STATUS_LABELS[src.status] || src.status, src.status)
    );
    tr.appendChild(statusTd);

    const actTd = document.createElement("td");
    actTd.appendChild(buildSourceActions(src));
    tr.appendChild(actTd);

    return tr;
  }

  function buildSourceCard(src) {
    const card = document.createElement("article");
    card.className = "mobile-card";

    const head = document.createElement("div");
    head.className = "mobile-card-head";
    const title = document.createElement("strong");
    title.className = "cell-main";
    title.textContent = src.title;
    head.appendChild(title);
    head.appendChild(makePill(STATUS_LABELS[src.status] || src.status, src.status));
    card.appendChild(head);

    const meta = document.createElement("div");
    meta.className = "mobile-card-meta";
    meta.appendChild(makeIdInline(src.telegramChatId, "Chat ID", true));
    meta.appendChild(makePill(src.sourceType, "low"));
    card.appendChild(meta);

    card.appendChild(buildSourceLinkNode(src));

    const actions = buildSourceActions(src);
    actions.className = "mobile-card-actions";
    card.appendChild(actions);
    return card;
  }

  function showSourceFormError(message) {
    const box = el("sourceFormError");
    box.textContent = message || "";
    box.hidden = !message;
  }

  async function addSource(event) {
    event.preventDefault();
    showSourceFormError("");
    if (!canWrite()) {
      return;
    }

    const rawChatId = el("srcChatId").value.trim();
    const chatId = Number(rawChatId);
    if (!rawChatId || !Number.isSafeInteger(chatId) || chatId >= 0) {
      showSourceFormError(
        "Chat ID manfiy butun son bo'lishi kerak (masalan: -1001234567890). Foydalanuvchi ID manba bo'la olmaydi."
      );
      el("srcChatId").focus();
      return;
    }

    const title = el("srcTitle").value.trim();
    if (!title) {
      showSourceFormError("Manba nomini kiriting.");
      el("srcTitle").focus();
      return;
    }

    const cleanedUsername = el("srcUsername").value.trim().replace(/^@+/, "") || null;
    const inviteLink = el("srcInviteLink").value.trim() || null;
    if (inviteLink && !isSafeHttpsUrl(inviteLink)) {
      showSourceFormError("Taklif havolasi https:// bilan boshlanishi shart.");
      el("srcInviteLink").focus();
      return;
    }

    const btn = el("addSourceBtn");
    setButtonBusy(btn, true, "Qo'shilmoqda...");
    try {
      const payload = {
        telegramChatId: chatId,
        username: cleanedUsername,
        title,
        sourceType: el("srcType").value,
        inviteLink,
        monitoredChatId: !isGlobalAdmin() ? state.activeChatId : null,
      };
      const res = await apiFetch("/api/v1/external-sources", {
        method: "POST",
        headers: { "Idempotency-Key": newIdempotencyKey() },
        body: JSON.stringify(payload),
      });
      if (!res.ok) {
        showSourceFormError("Manba qo'shilmadi: " + (await errorReason(res)));
        return;
      }
      el("addSourceForm").reset();
      showToast("Tashqi manba muvaffaqiyatli qo'shildi.", "success");
      await Promise.all([loadSources(), loadOverview()]);
    } finally {
      setButtonBusy(btn, false);
    }
  }

  async function patchSourceStatus(src, nextStatus) {
    const res = await apiFetch("/api/v1/external-sources/" + encodeURIComponent(src.id), {
      method: "PATCH",
      headers: { "If-Match": '"' + src.version + '"' },
      body: JSON.stringify({ status: nextStatus }),
    });
    if (res.status === 409 || res.status === 412) {
      el("sourcesConflictText").textContent =
        "Manba boshqa admin tomonidan o'zgartirilgan (versiya mos kelmadi). Yangilab qayta urining.";
      el("sourcesConflictBanner").hidden = false;
      return;
    }
    if (!res.ok) {
      showToast("Manba holati yangilanmadi: " + (await errorReason(res)), "error");
      return;
    }
    showToast(
      src.title + " → " + (STATUS_LABELS[nextStatus] || nextStatus),
      "success"
    );
    await Promise.all([loadSources(), loadOverview()]);
  }

  function promptDeleteSource(src) {
    openConfirmModal({
      title: "Tashqi manbani o'chirish",
      target: src.title + " (Chat ID: " + src.telegramChatId + ")",
      message: "Ushbu guruh yoki kanal kuzatuv ro'yxatidan olib tashlanadi.",
      warning: "Worker ushbu manbadagi yangi xabarlarni kuzatishni to'xtatadi.",
      showReason: false,
      buttonText: "Ha, o'chirish",
      buttonClass: "btn-danger",
      iconClass: "is-danger",
      onConfirm: async () => {
        const res = await apiFetch("/api/v1/external-sources/" + encodeURIComponent(src.id), {
          method: "DELETE",
          headers: { "If-Match": '"' + src.version + '"' },
        });
        if (res.status === 409 || res.status === 412) {
          el("sourcesConflictText").textContent =
            "Manba versiyasi eskirgan. Ro'yxatni yangilab qayta urining.";
          el("sourcesConflictBanner").hidden = false;
          return;
        }
        if (!res.ok) {
          showToast("Manba o'chirilmadi: " + (await errorReason(res)), "error");
          return;
        }
        showToast("Tashqi manba o'chirildi: " + src.title, "success");
        await Promise.all([loadSources(), loadOverview()]);
      },
    });
  }

  // =========================================================================
  // Detection Settings
  // =========================================================================

  function readSettingsFormValues() {
    return {
      simhashMinSimilarity: Number(el("setSimhash").value),
      matchWindowHours: Number(el("setMatchWindow").value),
      a2MaxDelaySeconds: Number(el("setA2Delay").value),
      a2MinCountIn24h: Number(el("setA2Count").value),
      b1JoinWindowMinutes: Number(el("setB1Window").value),
      b1MinWaveSize: Number(el("setB1Size").value),
      c2RecentJoinHours: Number(el("setC2Hours").value),
    };
  }

  function writeSettingsFormValues(s) {
    el("setSimhash").value = s.simhashMinSimilarity;
    el("setMatchWindow").value = s.matchWindowHours;
    el("setA2Delay").value = s.a2MaxDelaySeconds;
    el("setA2Count").value = s.a2MinCountIn24h;
    el("setB1Window").value = s.b1JoinWindowMinutes;
    el("setB1Size").value = s.b1MinWaveSize;
    el("setC2Hours").value = s.c2RecentJoinHours;
  }

  function isSettingsDirty() {
    if (!state.settingsSnapshot) {
      return false;
    }
    const cur = readSettingsFormValues();
    const orig = state.settingsSnapshot;
    return Object.keys(orig).some((k) => Number(cur[k]) !== Number(orig[k]));
  }

  function syncSettingsDirtyUi() {
    const dirty = isSettingsDirty();
    const writable = canWrite();
    el("settingsUnsavedBadge").hidden = !dirty;
    el("settingsDirtyDot").hidden = !dirty;
    el("resetSettingsBtn").disabled = !dirty || !writable;
    el("saveSettingsBtn").disabled = !dirty || !writable;
  }

  async function loadSettings(forceOverwrite) {
    if (!forceOverwrite && isSettingsDirty()) {
      return;
    }
    showBoxError("settingsErrorBox", "");
    el("settingsConflictBanner").hidden = true;
    try {
      const res = await apiFetch("/api/v1/settings/detection");
      if (!res.ok) {
        throw new Error(await errorReason(res));
      }
      state.settingsEtag = res.headers.get("ETag");
      const data = await res.json();
      state.settingsVersion = data.version;
      state.settingsSnapshot = { ...data.settings };
      el("settingsVersionLabel").textContent = "Versiya: v" + data.version;
      writeSettingsFormValues(data.settings);
      syncSettingsDirtyUi();
    } catch (err) {
      showBoxError("settingsErrorBox", err.message || "Sozlamalar yuklanmadi", () =>
        loadSettings(true)
      );
    }
  }

  async function saveSettings(event) {
    event.preventDefault();
    if (!canWrite() || !isSettingsDirty()) {
      return;
    }
    const form = el("settingsForm");
    if (!form.reportValidity()) {
      return;
    }
    const btn = el("saveSettingsBtn");
    setButtonBusy(btn, true, "Saqlanmoqda...");
    try {
      const payload = readSettingsFormValues();
      const headers = state.settingsEtag ? { "If-Match": state.settingsEtag } : {};
      const res = await apiFetch("/api/v1/settings/detection", {
        method: "PUT",
        headers,
        body: JSON.stringify(payload),
      });
      if (res.status === 409 || res.status === 412) {
        el("settingsConflictText").textContent =
          "Sozlamalar boshqa admin tomonidan yangilangan. Avval yangi versiyani yuklang.";
        el("settingsConflictBanner").hidden = false;
        return;
      }
      if (!res.ok) {
        showToast("Sozlamalar saqlanmadi: " + (await errorReason(res)), "error");
        return;
      }
      showToast("Aniqlash sozlamalari saqlandi.", "success");
      await loadSettings(true);
    } finally {
      setButtonBusy(btn, false);
      syncSettingsDirtyUi();
    }
  }

  // =========================================================================
  // Audit Log (OWNER only)
  // =========================================================================

  async function loadAudit() {
    if (!isOwner()) {
      return;
    }
    showBoxError("auditErrorBox", "");
    renderTableSkeleton(el("auditBody"), 6, 4);
    renderCardsSkeleton(el("auditCards"), 2);

    const limit = Number(el("auditLimitSelect").value) || 50;
    try {
      const res = await apiFetch("/api/v1/audit-log?limit=" + encodeURIComponent(limit));
      if (res.status === 403) {
        el("auditLockedBox").hidden = false;
        el("auditContentWrap").hidden = true;
        return;
      }
      if (!res.ok) {
        throw new Error(await errorReason(res));
      }
      state.auditItems = await res.json();
      renderAuditList();
    } catch (err) {
      el("auditBody").replaceChildren();
      el("auditCards").replaceChildren();
      showBoxError("auditErrorBox", err.message || "Audit log yuklanmadi", loadAudit);
    }
  }

  function renderAuditList() {
    const query = el("auditSearch").value.trim().toLowerCase();
    const actionFilter = el("auditActionFilter").value;

    const items = state.auditItems.filter((item) => {
      if (actionFilter && item.action !== actionFilter) {
        return false;
      }
      if (!query) {
        return true;
      }
      const hay = [
        item.actorUsername || "",
        String(item.actorTelegramId || ""),
        item.actorRole || "",
        item.action || "",
        String(item.targetTelegramUserId || ""),
        item.detailsJson || "",
        item.traceId || "",
      ]
        .join(" ")
        .toLowerCase();
      return hay.includes(query);
    });

    const tbody = el("auditBody");
    const cards = el("auditCards");
    tbody.replaceChildren();
    cards.replaceChildren();

    if (items.length === 0) {
      const box = document.createElement("div");
      box.className = "state-box";
      const p = document.createElement("p");
      p.className = "state-title";
      p.textContent = "Mos audit yozuvlari topilmadi";
      box.appendChild(p);

      const tr = document.createElement("tr");
      const td = document.createElement("td");
      td.colSpan = 6;
      td.appendChild(box.cloneNode(true));
      tr.appendChild(td);
      tbody.appendChild(tr);
      cards.appendChild(box);
      return;
    }

    for (const item of items) {
      tbody.appendChild(buildAuditRow(item));
      cards.appendChild(buildAuditCard(item));
    }
  }

  function buildAuditDetailsNode(detailsJson) {
    const wrap = document.createElement("div");
    if (!detailsJson || detailsJson === "{}") {
      const dash = document.createElement("span");
      dash.className = "muted";
      dash.textContent = "-";
      wrap.appendChild(dash);
      return wrap;
    }

    let parsed = null;
    try {
      parsed = JSON.parse(detailsJson);
    } catch (ignored) {
      parsed = null;
    }

    if (parsed && typeof parsed === "object" && !Array.isArray(parsed)) {
      const entries = Object.entries(parsed);
      if (entries.length > 0) {
        const tags = document.createElement("div");
        tags.className = "kv-tags";
        for (const [key, val] of entries.slice(0, 4)) {
          const tag = document.createElement("span");
          tag.className = "kv-tag";
          const kSpan = document.createElement("span");
          kSpan.className = "kv-key";
          kSpan.textContent = key + ":";
          const vText =
            val !== null && typeof val === "object" ? JSON.stringify(val) : String(val);
          tag.appendChild(kSpan);
          tag.appendChild(document.createTextNode(vText));
          tag.title = key + ": " + vText;
          tags.appendChild(tag);
        }
        wrap.appendChild(tags);
      }
    }

    const details = document.createElement("details");
    details.className = "json-details";
    const summary = document.createElement("summary");
    summary.textContent = "JSON ko'rish";
    const pre = document.createElement("pre");
    pre.className = "json-pre";
    pre.textContent = parsed ? JSON.stringify(parsed, null, 2) : String(detailsJson);
    details.appendChild(summary);
    details.appendChild(pre);
    wrap.appendChild(details);
    return wrap;
  }

  function buildAuditRow(item) {
    const tr = document.createElement("tr");

    const timeTd = document.createElement("td");
    timeTd.className = "tabular-nums";
    const rel = document.createElement("span");
    rel.className = "cell-main";
    rel.textContent = formatRelativeTime(item.occurredAt) || "-";
    const exact = document.createElement("span");
    exact.className = "cell-sub";
    exact.textContent = formatExactDate(item.occurredAt);
    timeTd.appendChild(rel);
    timeTd.appendChild(exact);
    tr.appendChild(timeTd);

    const actorTd = document.createElement("td");
    actorTd.textContent =
      item.actorUsername || (item.actorTelegramId ? "ID " + item.actorTelegramId : "-");
    tr.appendChild(actorTd);

    const roleTd = document.createElement("td");
    roleTd.appendChild(makePill(item.actorRole || "-", "low"));
    tr.appendChild(roleTd);

    const actTd = document.createElement("td");
    actTd.appendChild(makePill(item.action, item.action));
    tr.appendChild(actTd);

    const targetTd = document.createElement("td");
    if (item.targetTelegramUserId) {
      targetTd.appendChild(makeIdInline(item.targetTelegramUserId, "Nishon ID", true));
    } else {
      targetTd.textContent = "-";
    }
    tr.appendChild(targetTd);

    const detTd = document.createElement("td");
    detTd.appendChild(buildAuditDetailsNode(item.detailsJson));
    tr.appendChild(detTd);

    return tr;
  }

  function buildAuditCard(item) {
    const card = document.createElement("article");
    card.className = "mobile-card";

    const head = document.createElement("div");
    head.className = "mobile-card-head";
    head.appendChild(makePill(item.action, item.action));
    head.appendChild(makePill(item.actorRole || "-", "low"));
    card.appendChild(head);

    const meta = document.createElement("div");
    meta.className = "mobile-card-meta tabular-nums";
    const actor = document.createElement("span");
    actor.textContent =
      "Admin: " +
      (item.actorUsername || (item.actorTelegramId ? "ID " + item.actorTelegramId : "-"));
    meta.appendChild(actor);
    if (item.targetTelegramUserId) {
      meta.appendChild(makeIdInline(item.targetTelegramUserId, "Nishon ID", true));
    }
    card.appendChild(meta);

    const dt = document.createElement("span");
    dt.className = "cell-sub tabular-nums";
    dt.textContent = formatRelativeWithExact(item.occurredAt);
    card.appendChild(dt);

    card.appendChild(buildAuditDetailsNode(item.detailsJson));
    return card;
  }

  // =========================================================================
  // Refresh, Auto-Refresh, Tabs, Deep-Links, Keyboard Shortcuts
  // =========================================================================

  async function loadAll(silent) {
    if (!getToken()) {
      return;
    }
    if (!silent) {
      setConnectionStatus("loading");
    }
    const refreshBtn = el("refreshAllBtn");
    if (!silent) {
      setButtonBusy(refreshBtn, true);
    }
    try {
      await loadChats();
      const jobs = [
        loadOverview(),
        loadStats(),
        loadAnalytics(state.analyticsDays),
        loadDigest(),
        loadMembers(false),
        loadSuspects(false),
        loadSources(),
      ];
      if (isGlobalAdmin()) {
        jobs.push(loadSettings(false));
      }
      if (isOwner()) {
        jobs.push(loadAudit());
      }
      await Promise.allSettled(jobs);
      markLastUpdated();
      setConnectionStatus("online");
    } finally {
      if (!silent) {
        setButtonBusy(refreshBtn, false);
      }
    }
  }

  function stopAutoRefresh() {
    state.autoRefreshEnabled = false;
    if (state.autoRefreshTimer) {
      clearInterval(state.autoRefreshTimer);
      state.autoRefreshTimer = null;
    }
    const btn = el("autoRefreshBtn");
    if (btn) {
      btn.setAttribute("aria-pressed", "false");
    }
  }

  function toggleAutoRefresh() {
    if (state.autoRefreshEnabled) {
      stopAutoRefresh();
      showToast("Avto-yangilash o'chirildi.", "info");
      return;
    }
    state.autoRefreshEnabled = true;
    el("autoRefreshBtn").setAttribute("aria-pressed", "true");
    state.autoRefreshTimer = window.setInterval(() => {
      if (
        !getToken() ||
        document.hidden ||
        el("memberDialog").open ||
        el("confirmDialog").open
      ) {
        return;
      }
      loadAll(true);
    }, AUTO_REFRESH_MS);
    showToast("Avto-yangilash yoqildi (har 30 soniyada).", "info");
  }

  function openLinkedMember() {
    const link = parseDeepLink();
    if (!link || !link.memberId || !getToken()) {
      return;
    }
    if (link.chatId && state.chats.length > 0 && !state.chats.some((c) => c.id === link.chatId)) {
      setMemberHash(null);
      showToast(
        i18nT("deepLinkDenied", "Sizda ushbu guruh ma’lumotlarini ko‘rish huquqi yo‘q."),
        "error"
      );
      return;
    }
    openMemberDetail(link.memberId);
  }

  function switchTab(tabName) {
    state.activeTab = tabName;
    closeMobileSidebar();
    const tabs = Array.from(document.querySelectorAll("#mainTablist .tab"));
    for (const btn of tabs) {
      const active = btn.dataset.tab === tabName;
      btn.classList.toggle("is-active", active);
      btn.setAttribute("aria-selected", active ? "true" : "false");
      btn.tabIndex = active ? 0 : -1;
    }
    for (const panel of document.querySelectorAll(".tab-panel")) {
      panel.hidden = panel.id !== "tab-" + tabName;
    }
    if (tabName === "audit" && isOwner() && state.auditItems.length === 0) {
      loadAudit();
    }
    if (tabName === "antiscraper") {
      loadAntiScraper();
    }
    if (tabName === "analytics" && !state.analyticsData) {
      loadAnalytics(state.analyticsDays);
    }
    if (tabName === "digest" && !state.digestData) {
      loadDigest();
    }
    if (tabName === "premium") {
      loadPremiumPanel().catch((err) => showToast(err.message, "error"));
    }
  }

  async function loadPremiumPanel() {
    const reqList = el("premiumRequestsList");
    const subList = el("premiumSubscriptionsList");
    if (!reqList || !subList) {
      return;
    }
    clearChildren(reqList);
    clearChildren(subList);
    const [reqs, subs] = await Promise.all([
      apiJson("/api/v1/premium/requests?limit=50"),
      apiJson("/api/v1/premium/subscriptions?limit=50"),
    ]);

    const pendingCount = (reqs || []).filter((r) => r.status === "PENDING").length;
    const badge = el("premiumPendingBadge");
    if (badge) {
      badge.textContent = String(pendingCount);
      badge.hidden = !isOwner() || pendingCount === 0;
    }

    if (!reqs || reqs.length === 0) {
      const empty = document.createElement("p");
      empty.className = "muted";
      empty.textContent = "Hozircha Premium yoki Audit so‘rovlari yo‘q.";
      reqList.appendChild(empty);
    } else {
      for (const req of reqs) {
        const card = document.createElement("div");
        card.className = "history-item";
        const top = document.createElement("div");
        top.className = "history-top";

        const left = document.createElement("div");
        left.className = "actions-row";
        const who = document.createElement("strong");
        who.textContent = req.requesterUsername
          ? "@" + req.requesterUsername
          : req.requesterDisplayName || "ID " + req.requesterTelegramId;
        left.appendChild(who);
        left.appendChild(makePill(req.requestType, "medium"));
        left.appendChild(
          makePill(
            req.status,
            req.status === "APPROVED"
              ? "ok"
              : req.status === "REJECTED"
                ? "critical"
                : "high"
          )
        );
        top.appendChild(left);

        const dt = document.createElement("span");
        dt.className = "cell-sub tabular-nums";
        dt.textContent = formatRelativeWithExact(req.createdAt);
        top.appendChild(dt);
        card.appendChild(top);

        const meta = document.createElement("span");
        meta.className = "muted tabular-nums";
        meta.textContent =
          "ID: " +
          req.requesterTelegramId +
          " · Tarif: " +
          req.planCode +
          (req.notes ? " · " + req.notes : "");
        card.appendChild(meta);

        if (isOwner() && (req.status === "PENDING" || req.status === "UNDER_REVIEW")) {
          const actions = document.createElement("div");
          actions.className = "actions-row";
          actions.appendChild(
            makeButton("Tasdiqlash + 30 kun", "btn-ok btn-sm", () =>
              reviewPremiumRequest(req.id, req.version, "APPROVED", true)
            )
          );
          actions.appendChild(
            makeButton("Rad etish", "btn-danger-outline btn-sm", () =>
              reviewPremiumRequest(req.id, req.version, "REJECTED", false)
            )
          );
          card.appendChild(actions);
        }
        reqList.appendChild(card);
      }
    }

    if (!subs || subs.length === 0) {
      const empty = document.createElement("p");
      empty.className = "muted";
      empty.textContent = "Faol yoki arxiv obunalar topilmadi (Bepul rejim).";
      subList.appendChild(empty);
    } else {
      for (const sub of subs) {
        const card = document.createElement("div");
        card.className = "history-item";
        const top = document.createElement("div");
        top.className = "history-top";

        const left = document.createElement("div");
        left.className = "actions-row";
        const who = document.createElement("strong");
        who.textContent = sub.ownerUsername
          ? "@" + sub.ownerUsername
          : "ID " + sub.ownerTelegramId;
        left.appendChild(who);
        left.appendChild(makePill(sub.planCode, "medium"));
        left.appendChild(
          makePill(
            sub.status,
            sub.status === "ACTIVE"
              ? "ok"
              : sub.status === "SUSPENDED" || sub.status === "CANCELLED"
                ? "critical"
                : "high"
          )
        );
        top.appendChild(left);

        const until = document.createElement("span");
        until.className = "cell-sub tabular-nums";
        until.textContent = sub.endsAt ? "Muddat: " + formatDateTime(sub.endsAt) : "Muddatsiz";
        top.appendChild(until);
        card.appendChild(top);

        if (isOwner()) {
          const actions = document.createElement("div");
          actions.className = "actions-row";
          actions.appendChild(
            makeButton("+30 kun uzaytirish", "btn-secondary btn-sm", () =>
              updateSubscriptionAction(sub.id, sub.version, "ACTIVE", 30)
            )
          );
          if (sub.status === "ACTIVE") {
            actions.appendChild(
              makeButton("To‘xtatish", "btn-danger-outline btn-sm", () =>
                updateSubscriptionAction(sub.id, sub.version, "SUSPENDED", null)
              )
            );
          } else {
            actions.appendChild(
              makeButton("Faollashtirish", "btn-ok btn-sm", () =>
                updateSubscriptionAction(sub.id, sub.version, "ACTIVE", 30)
              )
            );
          }
          card.appendChild(actions);
        }
        subList.appendChild(card);
      }
    }
  }

  async function submitPremiumRequestFromPanel(e) {
    e.preventDefault();
    const btn = el("premSubmitBtn");
    setButtonBusy(btn, true);
    try {
      const res = await apiFetch("/api/v1/premium/requests", {
        method: "POST",
        body: JSON.stringify({
          monitoredChatId: state.activeChatId || null,
          requestType: el("premReqType").value,
          planCode: el("premPlanCode").value,
          notes: el("premNotes").value.trim() || null,
        }),
      });
      if (!res.ok) {
        showToast(await errorReason(res), "error");
        return;
      }
      const data = await res.json();
      el("premNotes").value = "";
      showToast(
        data.alreadyOpen
          ? "Avvalgi so‘rovingiz allaqachon ko‘rib chiqilmoqda."
          : "So‘rovingiz saqlandi va platforma egasiga yuborildi.",
        "success"
      );
      await loadPremiumPanel();
    } finally {
      setButtonBusy(btn, false);
    }
  }

  async function reviewPremiumRequest(id, version, status, activate) {
    const res = await apiFetch("/api/v1/premium/requests/" + encodeURIComponent(id) + "/review", {
      method: "POST",
      headers: { "If-Match": '"' + version + '"' },
      body: JSON.stringify({
        status,
        reviewNote: status === "APPROVED" ? "Web Panel orqali tasdiqlandi" : "Web Panel orqali rad etildi",
        activateSubscription: activate,
        durationDays: 30,
        markActiveImmediately: true,
      }),
    });
    if (!res.ok) {
      showToast(await errorReason(res), "error");
      return;
    }
    showToast(status === "APPROVED" ? "So‘rov tasdiqlandi va obuna faollashtirildi." : "So‘rov rad etildi.", "success");
    await loadPremiumPanel();
  }

  async function updateSubscriptionAction(id, version, status, extendDays) {
    const res = await apiFetch("/api/v1/premium/subscriptions/" + encodeURIComponent(id), {
      method: "PATCH",
      headers: { "If-Match": '"' + version + '"' },
      body: JSON.stringify({ status, extendDays }),
    });
    if (!res.ok) {
      showToast(await errorReason(res), "error");
      return;
    }
    showToast("Obuna holati yangilandi.", "success");
    await loadPremiumPanel();
  }

  function initSidebarState() {
    const shell = el("dashboardView");
    if (shell && safeLocalGet(SIDEBAR_KEY) === "1") {
      shell.classList.add("sidebar-collapsed");
    }
  }

  function toggleSidebarCollapse() {
    const shell = el("dashboardView");
    if (!shell) return;
    const collapsed = shell.classList.toggle("sidebar-collapsed");
    safeLocalSet(SIDEBAR_KEY, collapsed ? "1" : "0");
  }

  function openMobileSidebar() {
    const sb = el("appSidebar");
    const bd = el("sidebarBackdrop");
    const btn = el("mobileSidebarBtn");
    if (sb) sb.classList.add("is-mobile-open");
    if (bd) bd.hidden = false;
    if (btn) btn.setAttribute("aria-expanded", "true");
  }

  function closeMobileSidebar() {
    const sb = el("appSidebar");
    const bd = el("sidebarBackdrop");
    const btn = el("mobileSidebarBtn");
    if (sb) sb.classList.remove("is-mobile-open");
    if (bd) bd.hidden = true;
    if (btn) btn.setAttribute("aria-expanded", "false");
  }

  async function apiJson(path, options) {
    const res = await apiFetch(path, options);
    if (!res.ok) {
      throw new Error(await errorReason(res));
    }
    if (res.status === 204) {
      return null;
    }
    return res.json();
  }

  async function loadAnalytics(days) {
    const d = Number(days) || 7;
    state.analyticsDays = d;
    try {
      const qs =
        "?days=" +
        encodeURIComponent(String(d)) +
        (state.activeChatId ? "&chatId=" + encodeURIComponent(state.activeChatId) : "");
      const data = await apiJson("/api/v1/stats/analytics" + qs);
      state.analyticsData = data;
      renderAnalyticsViews(data);
    } catch (err) {
      // non-fatal on background load
    }
  }

  function renderAnalyticsViews(data) {
    if (!data || !window.PosbonCharts) {
      return;
    }
    const emptyText = i18nT("noData", "Tanlangan davrda ma’lumot topilmadi.");
    const riskLabels = {
      title: i18nT("chartRiskDist"),
      critical: i18nT("riskCritical"),
      high: i18nT("riskHigh"),
      medium: i18nT("riskMedium"),
      low: i18nT("riskLow"),
      totalLabel: "Jami",
    };
    const trendLabels = {
      title: i18nT("chartDailyTrend"),
      alerts: i18nT("kpiAlerts"),
      moderations: i18nT("recentModeration"),
    };

    window.PosbonCharts.renderRiskDonut(el("overviewRiskChart"), data.riskDistribution, riskLabels, emptyText);
    window.PosbonCharts.renderDailyTrendBars(el("overviewTrendChart"), data.dailyTrends, trendLabels, emptyText);
    window.PosbonCharts.renderRiskDonut(el("analyticsRiskChart"), data.riskDistribution, riskLabels, emptyText);
    window.PosbonCharts.renderDailyTrendBars(el("analyticsTrendChart"), data.dailyTrends, trendLabels, emptyText);

    const mb = data.decisionBreakdown || {};
    const decisionRows = [
      { label: "Bloklash (BAN)", value: Number(mb.BAN) || 0, barClass: "hbar-fill-danger" },
      { label: "Yozishni cheklash (MUTE)", value: Number(mb.MUTE) || 0, barClass: "hbar-fill-gold" },
      { label: "Chiqarib yuborish (KICK)", value: Number(mb.KICK) || 0, barClass: "hbar-fill-danger" },
      { label: "Jim kuzatish (WATCH)", value: Number(mb.WATCH) || 0, barClass: "hbar-fill-info" },
      { label: "Oq ro‘yxat (FP)", value: Number(mb.FALSE_POSITIVE) || 0, barClass: "hbar-fill-ok" },
      { label: "Tiklash (UNBAN / UNMUTE)", value: (Number(mb.UNBAN) || 0) + (Number(mb.UNMUTE) || 0), barClass: "hbar-fill-ok" },
    ];
    window.PosbonCharts.renderHorizontalBars(el("analyticsDecisionsChart"), decisionRows, emptyText);

    const srcRows = (data.topExternalSources || []).map((s) => ({
      label: s.title || (s.username ? "@" + s.username : "Manba"),
      value: Number(s.leakMatches) || 0,
      barClass: "hbar-fill-gold",
    }));
    window.PosbonCharts.renderHorizontalBars(el("analyticsTopSourcesChart"), srcRows, emptyText);

    renderRecentModerationFeed(el("overviewRecentModeration"), (data.recentModeration || []).slice(0, 6), emptyText);
    renderRecentModerationFeed(el("analyticsRecentList"), data.recentModeration || [], emptyText);
  }

  function renderRecentModerationFeed(container, items, emptyText) {
    if (!container) return;
    asClear(container);
    if (!Array.isArray(items) || items.length === 0) {
      container.appendChild(asNode("p", "muted", emptyText));
      return;
    }
    for (const item of items) {
      const row = asNode("div", "activity-row");
      const main = asNode("div", "activity-main");
      main.appendChild(makePill(item.decisionType, item.decisionType));
      const who = item.username ? "@" + item.username : (item.displayName || "ID " + item.telegramUserId);
      main.appendChild(asNode("strong", "tabular-nums", who));
      if (item.reason) {
        main.appendChild(asNode("span", "muted", "— " + item.reason));
      }
      row.appendChild(main);
      const right = asNode(
        "span",
        "activity-meta tabular-nums",
        (item.actor || "Admin") + " · " + formatRelativeTime(item.decidedAt)
      );
      row.appendChild(right);
      container.appendChild(row);
    }
  }

  async function loadDigest() {
    try {
      const qs = state.activeChatId ? "?chatId=" + encodeURIComponent(state.activeChatId) : "";
      const data = await apiJson("/api/v1/reports/digest" + qs);
      state.digestData = data;
      renderDigestView(data);
    } catch (err) {
      // non-fatal
    }
  }

  function renderDigestView(data) {
    if (!data) return;
    const setTxt = (id, val) => {
      const node = el(id);
      if (node) node.textContent = String(val);
    };
    const s24 = data.stats24h || {};
    const rd = data.riskDistribution || {};
    const dec = data.decisions24h || {};
    const ms = data.memberStats || {};
    setTxt("dgAlerts", Number(s24.alertsTotal || 0));
    setTxt("dgHighCrit", Number(s24.criticalAlerts || 0) + " / " + Number(s24.highAlerts || 0));
    setTxt("dgMedLow", Number(rd.medium || 0) + " / " + Number(rd.low || 0));
    const totalDec = Object.values(dec).reduce((acc, v) => acc + (Number(v) || 0), 0);
    setTxt("dgDecisions", totalDec);
    setTxt("dgMatches", Number(data.leakMatches24h || 0));
    setTxt("dgNewMembers", ms && ms.joinedLast24h !== undefined ? Number(ms.joinedLast24h) : "-");

    const list = el("digestSuspectsList");
    if (!list) return;
    asClear(list);
    const suspects = Array.isArray(data.recentSuspects) ? data.recentSuspects : [];
    if (suspects.length === 0) {
      list.appendChild(asNode("p", "muted", i18nT("digestEmpty")));
      return;
    }
    for (const s of suspects) {
      const row = asNode("div", "activity-row");
      const main = asNode("div", "activity-main");
      main.appendChild(makePill(riskText(s.riskLevel), s.riskLevel));
      const label = s.username ? "@" + s.username : (s.displayName || "ID " + s.telegramUserId);
      main.appendChild(asNode("strong", "tabular-nums", label + " (" + s.riskScore + ")"));
      if (s.explanation) {
        main.appendChild(asNode("span", "muted", s.explanation));
      }
      row.appendChild(main);
      const openBtn = makeButton("Tafsilot", "btn-secondary btn-sm", () => openMemberDetail(s.telegramUserId));
      row.appendChild(openBtn);
      list.appendChild(row);
    }
  }

  async function exportMembersCsv() {
    if (!state.activeChatId) {
      showToast("Avval guruh yoki kanalni tanlang.", "warn");
      return;
    }
    const btn = el("exportMembersCsvBtn");
    setButtonBusy(btn, true, "Yuklanmoqda...");
    try {
      const res = await apiFetch(
        "/api/v1/chats/" + encodeURIComponent(state.activeChatId) + "/members/export"
      );
      if (!res.ok) {
        throw new Error(await errorReason(res));
      }
      const blob = await res.blob();
      const url = URL.createObjectURL(blob);
      const link = document.createElement("a");
      link.href = url;
      link.download = "posbon-members-" + state.activeChatId.slice(0, 8) + ".csv";
      document.body.appendChild(link);
      link.click();
      link.remove();
      URL.revokeObjectURL(url);
      showToast(i18nT("exportSuccess", "CSV fayl yuklab olindi."), "success");
    } catch (err) {
      showToast(err.message || "Eksport amalga oshmadi.", "error");
    } finally {
      setButtonBusy(btn, false);
    }
  }

  function asNode(tag, className, text) {
    const node = document.createElement(tag);
    if (className) {
      node.className = className;
    }
    if (text !== undefined && text !== null) {
      node.textContent = String(text);
    }
    return node;
  }

  function asClear(node) {
    while (node && node.firstChild) {
      node.removeChild(node.firstChild);
    }
  }

  async function loadAntiScraper() {
    const chatId = state.activeChatId;
    if (!chatId) {
      return;
    }
    const writeAllowed = canWrite();
    const inspectCard = el("asInspectCard");
    if (inspectCard) {
      el("asInspectBtn").disabled = !writeAllowed;
      el("asCanaryBtn").disabled = !writeAllowed;
      el("asWlAddBtn").disabled = !writeAllowed;
    }
    const crossCard = el("asCrossGroupCard");
    if (crossCard) {
      crossCard.hidden = !isOwner();
    }
    try {
      const [canaries, suspects, watchlist] = await Promise.all([
        apiJson("/api/v1/chats/" + encodeURIComponent(chatId) + "/anti-scraper/canaries"),
        apiJson("/api/v1/chats/" + encodeURIComponent(chatId) + "/anti-scraper/suspects?minHits=1&limit=30"),
        apiJson("/api/v1/chats/" + encodeURIComponent(chatId) + "/anti-scraper/watchlist"),
      ]);
      renderCanaryList(Array.isArray(canaries) ? canaries : []);
      renderLeakSuspectsList(suspects && Array.isArray(suspects.items) ? suspects.items : [], suspects && suspects.disclaimer);
      renderWatchlistList(Array.isArray(watchlist) ? watchlist : []);
    } catch (err) {
      showToast(err.message, "error");
    }
  }

  function renderCanaryList(items) {
    const box = el("asCanaryList");
    if (!box) return;
    asClear(box);
    if (items.length === 0) {
      box.appendChild(asNode("p", "muted", "Hozircha tuzoq e’lon yaratilmagan."));
      return;
    }
    for (const t of items) {
      const row = asNode("div", "as-item");
      const top = asNode("div", "as-item-top");
      const statusText = t.status === "TRIGGERED" ? "Ushlangan" : (t.status === "EXPIRED" ? "Tugagan" : "Faol");
      top.appendChild(asNode("strong", "tabular-nums", "#" + t.canaryCode));
      top.appendChild(asNode("span", "pill " + (t.status === "TRIGGERED" ? "pill-high" : (t.status === "ACTIVE" ? "pill-ok" : "pill-muted")), statusText));
      row.appendChild(top);
      row.appendChild(asNode("p", "as-item-body", t.messageText || ""));
      if (t.leakDelaySeconds !== null && t.leakDelaySeconds !== undefined) {
        row.appendChild(asNode("p", "muted tabular-nums", "O‘g‘irlanish vaqti: " + t.leakDelaySeconds + " soniya"));
      }
      if (t.status === "ACTIVE" && canWrite()) {
        const expBtn = asNode("button", "btn btn-secondary btn-sm", "Muddatini tugatish");
        expBtn.type = "button";
        expBtn.addEventListener("click", async () => {
          try {
            await apiJson("/api/v1/chats/" + encodeURIComponent(state.activeChatId) + "/anti-scraper/canaries/" + encodeURIComponent(t.id) + "/expire", { method: "POST" });
            showToast("Tuzoq e’lon tugatildi.", "success");
            loadAntiScraper();
          } catch (err) {
            showToast(err.message, "error");
          }
        });
        row.appendChild(expBtn);
      }
      box.appendChild(row);
    }
  }

  function renderLeakSuspectsList(items, disclaimer) {
    const disc = el("asSuspectsDisclaimer");
    if (disc && disclaimer) {
      disc.textContent = disclaimer;
    }
    const box = el("asSuspectsList");
    if (!box) return;
    asClear(box);
    if (items.length === 0) {
      box.appendChild(asNode("p", "muted", "Hozircha tasdiqlangan sizish oynasiga tushgan nomzod yo‘q."));
      return;
    }
    for (const s of items) {
      const row = asNode("div", "as-item");
      const top = asNode("div", "as-item-top");
      const name = s.username ? "@" + s.username : (s.firstName || "Nomsiz");
      top.appendChild(asNode("strong", "", name));
      top.appendChild(asNode("span", "pill pill-medium tabular-nums", s.leakWindowHits + " ta sizish · " + s.messageCount + " xabar"));
      row.appendChild(top);
      row.appendChild(asNode("p", "muted tabular-nums", "Telegram ID: " + s.telegramUserId));
      if (s.latestNote) {
        row.appendChild(asNode("p", "as-item-body", s.latestNote));
      }
      box.appendChild(row);
    }
  }

  function renderWatchlistList(items) {
    const box = el("asWatchlistList");
    if (!box) return;
    asClear(box);
    if (items.length === 0) {
      box.appendChild(asNode("p", "muted", "Qoida topilmadi."));
      return;
    }
    for (const w of items) {
      const row = asNode("div", "as-item");
      const top = asNode("div", "as-item-top");
      top.appendChild(asNode("strong", "", w.patternValue));
      top.appendChild(asNode("span", "pill " + (w.active ? "pill-ok" : "pill-muted"), w.active ? "Faol" : "To‘xtatilgan"));
      row.appendChild(top);
      row.appendChild(asNode("p", "as-item-body", w.label || ""));
      const canModify = isOwner() || (canWrite() && w.monitoredChatId);
      if (canModify) {
        const actions = asNode("div", "as-actions");
        const toggleBtn = asNode("button", "btn btn-secondary btn-sm", w.active ? "To‘xtatish" : "Yoqish");
        toggleBtn.type = "button";
        toggleBtn.addEventListener("click", async () => {
          try {
            await apiJson("/api/v1/chats/" + encodeURIComponent(state.activeChatId) + "/anti-scraper/watchlist/" + encodeURIComponent(w.id), {
              method: "PATCH",
              body: JSON.stringify({ active: !w.active }),
            });
            loadAntiScraper();
          } catch (err) {
            showToast(err.message, "error");
          }
        });
        const delBtn = asNode("button", "btn btn-danger btn-sm", "O‘chirish");
        delBtn.type = "button";
        delBtn.addEventListener("click", async () => {
          try {
            await apiJson("/api/v1/chats/" + encodeURIComponent(state.activeChatId) + "/anti-scraper/watchlist/" + encodeURIComponent(w.id), { method: "DELETE" });
            showToast("Qoida o‘chirildi.", "success");
            loadAntiScraper();
          } catch (err) {
            showToast(err.message, "error");
          }
        });
        actions.appendChild(toggleBtn);
        actions.appendChild(delBtn);
        row.appendChild(actions);
      }
      box.appendChild(row);
    }
  }

  async function submitInspectAd(e) {
    e.preventDefault();
    const text = el("asInspectText").value.trim();
    if (!text) {
      showToast("Tekshirish uchun matn kiriting.", "error");
      return;
    }
    const btn = el("asInspectBtn");
    btn.disabled = true;
    try {
      const res = await apiJson("/api/v1/chats/" + encodeURIComponent(state.activeChatId) + "/anti-scraper/inspect", {
        method: "POST",
        body: JSON.stringify({ text }),
      });
      const out = el("asInspectResult");
      asClear(out);
      out.hidden = false;
      out.appendChild(asNode("strong", "", res.summaryUz || ""));
      if (res.matched) {
        out.appendChild(asNode("p", "muted tabular-nums", "Farq: " + res.delaySeconds + " soniya · O‘xshashlik: " + res.similarityPercent + "%"));
      }
      if (Array.isArray(res.silentJoinersAtLeak) && res.silentJoinersAtLeak.length > 0) {
        out.appendChild(asNode("p", "muted", "Shu paytda yaqinda kirgan jim akkauntlar: " + res.silentJoinersAtLeak.length + " ta"));
      }
      loadAntiScraper();
    } catch (err) {
      showToast(err.message, "error");
    } finally {
      btn.disabled = false;
    }
  }

  async function submitCreateCanary(e) {
    e.preventDefault();
    const messageText = el("asCanaryBody").value.trim();
    const phoneNumber = el("asCanaryPhone").value.trim();
    try {
      const created = await apiJson("/api/v1/chats/" + encodeURIComponent(state.activeChatId) + "/anti-scraper/canaries", {
        method: "POST",
        body: JSON.stringify({ messageText: messageText || null, phoneNumber: phoneNumber || null }),
      });
      el("asCanaryBody").value = "";
      el("asCanaryPhone").value = "";
      showToast("Tuzoq e’lon yaratildi: #" + created.canaryCode, "success");
      loadAntiScraper();
    } catch (err) {
      showToast(err.message, "error");
    }
  }

  async function submitAddWatchlist(e) {
    e.preventDefault();
    const patternType = el("asWlType").value;
    const severity = el("asWlSeverity").value;
    const patternValue = el("asWlValue").value.trim();
    const label = el("asWlLabel").value.trim();
    if (patternValue.length < 3) {
      showToast("Kamida 3 ta belgi kiriting.", "error");
      return;
    }
    try {
      await apiJson("/api/v1/chats/" + encodeURIComponent(state.activeChatId) + "/anti-scraper/watchlist", {
        method: "POST",
        body: JSON.stringify({ patternType, patternValue, label: label || null, severity, global: isOwner() }),
      });
      el("asWlValue").value = "";
      el("asWlLabel").value = "";
      showToast("Qoida qo‘shildi.", "success");
      loadAntiScraper();
    } catch (err) {
      showToast(err.message, "error");
    }
  }

  async function loadCrossGroupSuspects() {
    const activeChats = (state.chats || []).filter((c) => c.status === "ACTIVE").map((c) => c.id);
    const box = el("asCrossGroupList");
    asClear(box);
    if (activeChats.length < 2) {
      box.appendChild(asNode("p", "muted", "Kesishma tahlili uchun kamida 2 ta faol guruh/kanal kerak."));
      return;
    }
    try {
      const res = await apiJson("/api/v1/owner/cross-group-suspects?chatIds=" + encodeURIComponent(activeChats.join(",")));
      const items = res && Array.isArray(res.items) ? res.items : [];
      if (items.length === 0) {
        box.appendChild(asNode("p", "muted", "Bir nechta faol guruhda bir vaqtda jim o‘tirgan akkaunt topilmadi."));
        return;
      }
      for (const s of items) {
        const row = asNode("div", "as-item");
        const top = asNode("div", "as-item-top");
        top.appendChild(asNode("strong", "", s.username ? "@" + s.username : (s.firstName || "Nomsiz")));
        top.appendChild(asNode("span", "pill pill-high tabular-nums", s.sharedChatCount + " ta guruh · 0 xabar"));
        row.appendChild(top);
        row.appendChild(asNode("p", "muted tabular-nums", "Telegram ID: " + s.telegramUserId));
        box.appendChild(row);
      }
    } catch (err) {
      showToast(err.message, "error");
    }
  }

  function setupTabs() {
    const tabs = Array.from(document.querySelectorAll("#mainTablist .tab"));
    for (let i = 0; i < tabs.length; i++) {
      const btn = tabs[i];
      btn.addEventListener("click", () => switchTab(btn.dataset.tab));
      btn.addEventListener("keydown", (e) => {
        if (e.key === "ArrowRight" || e.key === "ArrowLeft") {
          e.preventDefault();
          const dir = e.key === "ArrowRight" ? 1 : -1;
          const next = tabs[(i + dir + tabs.length) % tabs.length];
          next.focus();
          switchTab(next.dataset.tab);
        }
      });
    }
  }

  function setupDialogBackdropClose(dialog, onClose) {
    dialog.addEventListener("click", (e) => {
      if (e.target === dialog) {
        dialog.close();
      }
    });
    if (onClose) {
      dialog.addEventListener("close", onClose);
    }
  }

  function setupKeyboardShortcuts() {
    document.addEventListener("keydown", (e) => {
      if (!getToken()) {
        return;
      }
      const tag = document.activeElement ? document.activeElement.tagName : "";
      const typing = tag === "INPUT" || tag === "TEXTAREA" || tag === "SELECT";
      const modalOpen = el("memberDialog").open || el("confirmDialog").open;

      if (typing || modalOpen || e.ctrlKey || e.metaKey || e.altKey) {
        return;
      }

      if (e.key === "/") {
        e.preventDefault();
        const searchMap = {
          members: "membersSearch",
          suspects: "suspectsSearch",
          sources: "sourcesSearch",
          audit: "auditSearch",
        };
        const targetId = searchMap[state.activeTab];
        if (targetId && el(targetId)) {
          el(targetId).focus();
        }
      } else if (e.key === "r" || e.key === "R") {
        e.preventDefault();
        loadAll(false);
      }
    });
  }

  // =========================================================================
  // Initialization
  // =========================================================================

  document.addEventListener("DOMContentLoaded", () => {
    initTheme();
    initSidebarState();
    if (window.PosbonI18n) {
      window.PosbonI18n.applyDomTranslations();
    }
    setupTabs();
    setupKeyboardShortcuts();

    if (el("sidebarCollapseBtn")) {
      el("sidebarCollapseBtn").addEventListener("click", toggleSidebarCollapse);
    }
    if (el("mobileSidebarBtn")) {
      el("mobileSidebarBtn").addEventListener("click", () => {
        const sb = el("appSidebar");
        if (sb && sb.classList.contains("is-mobile-open")) {
          closeMobileSidebar();
        } else {
          openMobileSidebar();
        }
      });
    }
    if (el("sidebarBackdrop")) {
      el("sidebarBackdrop").addEventListener("click", closeMobileSidebar);
    }
    for (const lbtn of document.querySelectorAll("[data-lang-choice]")) {
      lbtn.addEventListener("click", () => handleLanguageSelect(lbtn.getAttribute("data-lang-choice")));
    }
    if (el("globalQuickSearch")) {
      el("globalQuickSearch").addEventListener("keydown", (e) => {
        if (e.key === "Enter") {
          const q = el("globalQuickSearch").value.trim();
          if (q) {
            switchTab("members");
            el("membersSearch").value = q;
            loadMembers(false);
          }
        }
      });
    }
    for (const btn of document.querySelectorAll("#analyticsPeriodGroup .seg-btn")) {
      btn.addEventListener("click", () => {
        for (const b of document.querySelectorAll("#analyticsPeriodGroup .seg-btn")) {
          b.classList.remove("is-active");
        }
        btn.classList.add("is-active");
        loadAnalytics(Number(btn.dataset.adims) || 7);
      });
    }
    if (el("refreshDigestBtn")) {
      el("refreshDigestBtn").addEventListener("click", loadDigest);
    }
    if (el("exportMembersCsvBtn")) {
      el("exportMembersCsvBtn").addEventListener("click", exportMembersCsv);
    }

    el("themeToggleBtn").addEventListener("click", toggleTheme);
    el("loginCodeInput").addEventListener("input", formatLoginCodeInput);
    el("codeLoginForm").addEventListener("submit", handleCodeLogin);
    el("jwtInput").addEventListener("input", updateJwtPreview);
    el("jwtLoginForm").addEventListener("submit", handleJwtLogin);

    el("logoutBtn").addEventListener("click", handleLogout);

    el("refreshAllBtn").addEventListener("click", () => loadAll(false));
    el("autoRefreshBtn").addEventListener("click", toggleAutoRefresh);

    // Multi-tenant chat switcher
    el("chatSwitcherSelect").addEventListener("change", () => {
      state.activeChatId = el("chatSwitcherSelect").value || null;
      const found = state.chats.find((c) => c.id === state.activeChatId);
      state.activeChatRole = found ? found.effectiveRole : null;
      const sub = sessionStorage.getItem(SUB_KEY) || "admin";
      el("principalBadge").textContent = sub + " · " + roleText(effectiveRole());
      applyRolePermissions();
      Promise.allSettled([
        loadOverview(),
        loadStats(),
        loadAnalytics(state.analyticsDays),
        loadDigest(),
        loadMembers(false),
        loadSuspects(false),
        loadSources(),
      ]);
    });

    // Members directory filters, search, bulk actions
    for (const chip of document.querySelectorAll("#memberFilterChips .filter-chip")) {
      chip.addEventListener("click", () => {
        for (const c of document.querySelectorAll("#memberFilterChips .filter-chip")) {
          c.classList.remove("is-active");
        }
        chip.classList.add("is-active");
        state.memberFilter = chip.dataset.mfilter || "ALL";
        loadMembers(false);
      });
    }
    let memberSearchDebounce = null;
    el("membersSearch").addEventListener("input", () => {
      if (memberSearchDebounce) {
        clearTimeout(memberSearchDebounce);
      }
      memberSearchDebounce = setTimeout(() => loadMembers(false), 260);
    });
    el("loadMoreMembersBtn").addEventListener("click", () => loadMembers(true));
    for (const sortBtn of document.querySelectorAll("[data-msort]")) {
      sortBtn.addEventListener("click", () => {
        const key = sortBtn.dataset.msort;
        if (state.memberSortKey === key) {
          state.memberSortDir = state.memberSortDir === "desc" ? "asc" : "desc";
        } else {
          state.memberSortKey = key;
          state.memberSortDir = "desc";
        }
        renderMembersList();
      });
    }
    el("selectAllMembersCb").addEventListener("change", () => {
      if (el("selectAllMembersCb").checked) {
        for (const m of state.membersItems) {
          state.selectedMemberIds.add(m.telegramUserId);
        }
      } else {
        state.selectedMemberIds.clear();
      }
      renderMembersList();
    });
    el("bulkBanBtn").addEventListener("click", () => promptBulkAction("BAN", ""));
    el("bulkMuteBtn").addEventListener("click", () => promptBulkAction("MUTE", 24));
    el("bulkWatchBtn").addEventListener("click", () => promptBulkAction("WATCH", ""));
    el("bulkWhitelistBtn").addEventListener("click", () => promptBulkAction("FALSE_POSITIVE", ""));
    el("bulkClearBtn").addEventListener("click", () => {
      state.selectedMemberIds.clear();
      renderMembersList();
    });

    // OWNER approvals & client roles
    el("reloadTenantsBtn").addEventListener("click", loadChats);
    for (const chip of document.querySelectorAll("#tenantStatusFilters .chip")) {
      chip.addEventListener("click", () => {
        for (const c of document.querySelectorAll("#tenantStatusFilters .chip")) {
          c.classList.remove("active");
        }
        chip.classList.add("active");
        state.tenantStatusFilter = chip.dataset.tenantStatus || "ALL";
        renderTenantsSection();
      });
    }
    el("clientChatSelect").addEventListener("change", () => {
      state.clientsChatId = el("clientChatSelect").value;
      loadChatClients(state.clientsChatId);
    });
    el("assignClientForm").addEventListener("submit", (e) =>
      handleAssignClientSubmit(e).catch((err) => showToast(err.message, "error"))
    );

    // Stats period segmented control
    for (const btn of document.querySelectorAll("#statsPeriodGroup .seg-btn")) {
      btn.addEventListener("click", () => {
        for (const b of document.querySelectorAll("#statsPeriodGroup .seg-btn")) {
          b.classList.remove("is-active");
        }
        btn.classList.add("is-active");
        state.statsDays = Number(btn.dataset.days) || 7;
        loadStats().catch((err) => showToast(err.message, "error"));
      });
    }

    // Risk filter chips
    for (const chip of document.querySelectorAll("#riskFilterChips .filter-chip")) {
      chip.addEventListener("click", () => {
        for (const c of document.querySelectorAll("#riskFilterChips .filter-chip")) {
          c.classList.remove("is-active");
        }
        chip.classList.add("is-active");
        state.suspectsLevel = chip.dataset.level || "";
        loadSuspects(false);
      });
    }

    let suspectsSearchTimer = null;
    el("suspectsSearch").addEventListener("input", () => {
      if (suspectsSearchTimer) {
        clearTimeout(suspectsSearchTimer);
      }
      suspectsSearchTimer = setTimeout(renderSuspectsList, 180);
    });
    el("statusFilter").addEventListener("change", renderSuspectsList);
    el("loadMoreSuspectsBtn").addEventListener("click", () => loadSuspects(true));

    // Sources
    el("srcUsername").addEventListener("blur", () => {
      el("srcUsername").value = el("srcUsername").value.trim().replace(/^@+/, "");
    });
    el("addSourceForm").addEventListener("submit", (e) =>
      addSource(e).catch((err) => showToast(err.message, "error"))
    );
    let sourcesSearchTimer = null;
    el("sourcesSearch").addEventListener("input", () => {
      if (sourcesSearchTimer) {
        clearTimeout(sourcesSearchTimer);
      }
      sourcesSearchTimer = setTimeout(renderSourcesList, 180);
    });
    el("reloadSourcesConflictBtn").addEventListener("click", loadSources);

    // Settings
    el("settingsForm").addEventListener("input", syncSettingsDirtyUi);
    el("settingsForm").addEventListener("submit", (e) =>
      saveSettings(e).catch((err) => showToast(err.message, "error"))
    );
    el("resetSettingsBtn").addEventListener("click", () => {
      if (state.settingsSnapshot) {
        writeSettingsFormValues(state.settingsSnapshot);
        syncSettingsDirtyUi();
        showToast("O'zgarishlar bekor qilindi.", "info");
      }
    });
    el("reloadSettingsConflictBtn").addEventListener("click", () => loadSettings(true));

    // Audit
    el("loadAuditBtn").addEventListener("click", loadAudit);

    // Premium & Subscriptions
    if (el("reloadPremiumBtn")) {
      el("reloadPremiumBtn").addEventListener("click", () =>
        loadPremiumPanel().catch((err) => showToast(err.message, "error"))
      );
    }
    if (el("premiumRequestForm")) {
      el("premiumRequestForm").addEventListener("submit", (e) =>
        submitPremiumRequestFromPanel(e).catch((err) => showToast(err.message, "error"))
      );
    }
    el("auditLimitSelect").addEventListener("change", loadAudit);
    el("auditSearch").addEventListener("input", renderAuditList);
    el("auditActionFilter").addEventListener("change", renderAuditList);

    // Anti-Scraper Center
    if (el("refreshAntiScraperBtn")) {
      el("refreshAntiScraperBtn").addEventListener("click", loadAntiScraper);
      el("asInspectForm").addEventListener("submit", submitInspectAd);
      el("asCanaryForm").addEventListener("submit", submitCreateCanary);
      el("asWatchlistForm").addEventListener("submit", submitAddWatchlist);
      el("asLoadCrossBtn").addEventListener("click", loadCrossGroupSuspects);
    }

    // Dialogs
    const returnToastHost = () => {
      const container = el("toastContainer");
      const nextHost =
        el("confirmDialog").open
          ? el("confirmDialog")
          : el("memberDialog").open
            ? el("memberDialog")
            : document.body;
      if (container && container.parentElement !== nextHost) {
        nextHost.appendChild(container);
      }
    };
    el("closeDialogBtn").addEventListener("click", () => el("memberDialog").close());
    setupDialogBackdropClose(el("memberDialog"), () => {
      state.currentMemberId = null;
      returnToastHost();
      if (parseDeepLinkMemberId()) {
        setMemberHash(null);
      }
    });

    el("confirmCancelBtn").addEventListener("click", () => {
      if (!state.confirmBusy) {
        el("confirmDialog").close();
      }
    });
    el("confirmForm").addEventListener("submit", handleConfirmSubmit);
    setupDialogBackdropClose(el("confirmDialog"), () => {
      state.pendingConfirmHandler = null;
      returnToastHost();
    });

    window.addEventListener("hashchange", openLinkedMember);
    renderAuthState();
  });
})();
