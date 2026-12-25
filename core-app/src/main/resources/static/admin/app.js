(function () {
  "use strict";

  const TOKEN_KEY = "anti_userbot_jwt";
  const ROLE_KEY = "anti_userbot_role";
  const SUB_KEY = "anti_userbot_sub";

  const dtFormatter = new Intl.DateTimeFormat("uz-UZ", {
    dateStyle: "short",
    timeStyle: "short",
  });

  const el = (id) => document.getElementById(id);

  let settingsEtag = null;

  function getToken() {
    return sessionStorage.getItem(TOKEN_KEY) || "";
  }

  function setSession(token, role, sub) {
    sessionStorage.setItem(TOKEN_KEY, token);
    sessionStorage.setItem(ROLE_KEY, role || "ADMIN");
    sessionStorage.setItem(SUB_KEY, sub || "admin");
  }

  function clearSession() {
    sessionStorage.removeItem(TOKEN_KEY);
    sessionStorage.removeItem(ROLE_KEY);
    sessionStorage.removeItem(SUB_KEY);
  }

  function showBanner(element, message, isError) {
    element.textContent = message;
    element.classList.toggle("is-error", Boolean(isError));
    element.hidden = !message;
  }

  function notify(message, isError) {
    showBanner(el("globalNotice"), message, isError);
  }

  /**
   * Human-readable reason from an error response: RFC 7807 "detail", a decision "message", or
   * the status code. Always rendered with textContent, never as HTML.
   */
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
    return String(reason).slice(0, 300) + " (" + res.status + ")";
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
    const response = await fetch(path, opts);
    if (response.status === 401) {
      clearSession();
      renderAuthState();
      throw new Error("Sessiya tugagan yoki token noto'g'ri (401). Qayta kiring.");
    }
    return response;
  }

  function formatDate(iso) {
    if (!iso) {
      return "-";
    }
    const d = new Date(iso);
    return Number.isNaN(d.getTime()) ? String(iso) : dtFormatter.format(d);
  }

  function tdText(text) {
    const td = document.createElement("td");
    td.textContent = text == null || text === "" ? "-" : String(text);
    return td;
  }

  function makeButton(label, className, onClick) {
    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = "btn btn-sm " + className;
    btn.textContent = label;
    btn.addEventListener("click", onClick);
    return btn;
  }

  function renderAuthState() {
    const loggedIn = Boolean(getToken());
    el("loginView").hidden = loggedIn;
    el("dashboardView").hidden = !loggedIn;
    el("sessionBar").hidden = !loggedIn;
    if (loggedIn) {
      const role = sessionStorage.getItem(ROLE_KEY) || "ADMIN";
      const sub = sessionStorage.getItem(SUB_KEY) || "admin";
      el("principalBadge").textContent = sub + " [" + role + "]";
      loadAll().then(openLinkedMember);
    }
  }

  async function handleCodeLogin(event) {
    event.preventDefault();
    showBanner(el("loginError"), "", false);
    const code = el("loginCodeInput").value.trim();
    try {
      const res = await fetch("/api/v1/auth/token", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ code }),
      });
      if (res.status === 429) {
        const retryAfter = Number(res.headers.get("Retry-After")) || 0;
        const minutes = Math.max(1, Math.ceil(retryAfter / 60));
        showBanner(
          el("loginError"),
          "Juda ko'p noto'g'ri urinish. " + minutes + " daqiqadan keyin qayta urining.",
          true
        );
        return;
      }
      if (!res.ok) {
        showBanner(el("loginError"), "Kod noto'g'ri, ishlatilgan yoki muddati tugagan.", true);
        return;
      }
      const data = await res.json();
      setSession(data.accessToken, data.role, data.subject);
      el("loginCodeInput").value = "";
      renderAuthState();
    } catch (err) {
      showBanner(el("loginError"), err.message || "Tarmoq xatosi", true);
    }
  }

  function handleJwtLogin(event) {
    event.preventDefault();
    showBanner(el("loginError"), "", false);
    const jwt = el("jwtInput").value.trim();
    if (!jwt) {
      return;
    }
    setSession(jwt, "JWT", "bearer");
    el("jwtInput").value = "";
    renderAuthState();
  }

  async function loadStats() {
    const res = await apiFetch("/api/v1/stats/detection");
    if (!res.ok) {
      throw new Error("Statistika yuklanmadi: " + res.status);
    }
    const s = await res.json();
    el("statAlertsTotal").textContent = String(s.alertsTotal);
    el("statHighCritical").textContent = s.highAlerts + " / " + s.criticalAlerts;
    el("statBans").textContent = String(s.bansCount);
    const pct = (Number(s.falsePositiveRate || 0) * 100).toFixed(1);
    el("statFp").textContent = s.falsePositivesCount + " (" + pct + "%)";
  }

  async function loadSuspects() {
    const level = el("levelFilter").value;
    const qs = level ? "?level=" + encodeURIComponent(level) + "&limit=50" : "?limit=50";
    const res = await apiFetch("/api/v1/suspicious-members" + qs);
    if (!res.ok) {
      throw new Error("Shubhali a'zolar yuklanmadi: " + res.status);
    }
    const page = await res.json();
    const tbody = el("suspectsBody");
    tbody.replaceChildren();
    const items = page.items || [];
    if (items.length === 0) {
      const tr = document.createElement("tr");
      const td = document.createElement("td");
      td.colSpan = 7;
      td.textContent = "Hozircha ma'lumot yo'q.";
      tr.appendChild(td);
      tbody.appendChild(tr);
      return;
    }
    for (const m of items) {
      const tr = document.createElement("tr");

      const riskTd = document.createElement("td");
      const pill = document.createElement("span");
      pill.className = "pill pill-" + String(m.riskLevel || "low").toLowerCase();
      pill.textContent = m.riskLevel + " (" + m.riskScore + ")";
      riskTd.appendChild(pill);
      tr.appendChild(riskTd);

      tr.appendChild(tdText(m.telegramUserId));
      const identity = [m.currentUsername ? "@" + m.currentUsername : "", m.firstName || ""]
        .filter(Boolean)
        .join(" / ");
      tr.appendChild(tdText(identity));
      tr.appendChild(tdText(m.membershipStatus));
      tr.appendChild(tdText(m.explanation));
      tr.appendChild(tdText(formatDate(m.assessedAt)));

      const actTd = document.createElement("td");
      const actions = document.createElement("div");
      actions.className = "actions-row";
      actions.appendChild(
        makeButton("Tafsilot", "btn-secondary", () => openMemberDetail(m.telegramUserId))
      );
      actions.appendChild(
        makeButton("BAN", "btn-danger", () => applyDecision(m.telegramUserId, "BAN"))
      );
      actions.appendChild(
        makeButton("Xato", "btn-secondary", () => applyDecision(m.telegramUserId, "FALSE_POSITIVE"))
      );
      actTd.appendChild(actions);
      tr.appendChild(actTd);

      tbody.appendChild(tr);
    }
  }

  async function openMemberDetail(telegramUserId) {
    const res = await apiFetch("/api/v1/suspicious-members/" + encodeURIComponent(telegramUserId));
    if (!res.ok) {
      notify("A'zo tafsiloti yuklanmadi: " + res.status, true);
      return;
    }
    const data = await res.json();
    const acct = data.account;
    el("modalTitle").textContent = "Telegram ID: " + acct.telegramUserId;
    const container = el("modalBody");
    container.replaceChildren();

    const meta = document.createElement("p");
    meta.textContent =
      "Username: " +
      (acct.currentUsername ? "@" + acct.currentUsername : "(yo'q)") +
      " | Holat: " +
      acct.membershipStatus +
      " | Join: " +
      formatDate(acct.joinedAt);
    container.appendChild(meta);

    const btnRow = document.createElement("div");
    btnRow.className = "actions-row";
    for (const action of ["BAN", "WATCH", "FALSE_POSITIVE", "UNBAN"]) {
      btnRow.appendChild(
        makeButton(
          action,
          action === "BAN" ? "btn-danger" : "btn-secondary",
          async () => {
            await applyDecision(acct.telegramUserId, action);
            el("memberDialog").close();
          }
        )
      );
    }
    container.appendChild(btnRow);

    const evTitle = document.createElement("h4");
    evTitle.textContent = "Dalillar (" + (acct.evidences ? acct.evidences.length : 0) + ")";
    container.appendChild(evTitle);

    const list = document.createElement("ul");
    for (const ev of acct.evidences || []) {
      const li = document.createElement("li");
      li.textContent =
        "[" + ev.signalCode + "] " + formatDate(ev.occurredAt) + " — " + ev.summary;
      if (ev.externalLink && ev.externalLink.startsWith("https://")) {
        const a = document.createElement("a");
        a.href = ev.externalLink;
        a.target = "_blank";
        a.rel = "noopener noreferrer";
        a.textContent = " (havola)";
        li.appendChild(a);
      }
      list.appendChild(li);
    }
    container.appendChild(list);

    el("memberDialog").showModal();
  }

  async function applyDecision(telegramUserId, decision) {
    if (
      (decision === "BAN" || decision === "UNBAN") &&
      !window.confirm(
        decision === "BAN"
          ? "Telegram ID " + telegramUserId + " guruhdan chetlatiladi (BAN). Davom etilsinmi?"
          : "Telegram ID " + telegramUserId + " uchun ban bekor qilinadi (UNBAN). Davom etilsinmi?"
      )
    ) {
      return;
    }
    const res = await apiFetch(
      "/api/v1/suspicious-members/" + encodeURIComponent(telegramUserId) + "/decisions",
      {
        method: "POST",
        headers: { "Idempotency-Key": crypto.randomUUID() },
        body: JSON.stringify({ decision, reason: "Web Admin UI" }),
      }
    );
    if (res.status === 502) {
      notify("Telegram qarorni bajarmadi: " + (await errorReason(res)) + ". Bot huquqlarini tekshiring.", true);
      return;
    }
    if (!res.ok) {
      notify("Qaror bajarilmadi: " + (await errorReason(res)), true);
      return;
    }
    const body = await res.json();
    notify("Qaror natijasi [" + decision + "]: " + body.message, false);
    await Promise.all([loadSuspects(), loadStats()]);
  }

  async function loadSources() {
    const res = await apiFetch("/api/v1/external-sources");
    if (!res.ok) {
      throw new Error("Tashqi manbalar yuklanmadi: " + res.status);
    }
    const items = await res.json();
    const tbody = el("sourcesBody");
    tbody.replaceChildren();
    if (items.length === 0) {
      const tr = document.createElement("tr");
      const td = document.createElement("td");
      td.colSpan = 6;
      td.textContent = "Tashqi manbalar hali qo'shilmagan.";
      tr.appendChild(td);
      tbody.appendChild(tr);
      return;
    }
    for (const src of items) {
      const tr = document.createElement("tr");
      tr.appendChild(tdText(src.title));
      tr.appendChild(tdText(src.telegramChatId));
      tr.appendChild(tdText(src.username ? "@" + src.username : "-"));
      tr.appendChild(tdText(src.sourceType));
      tr.appendChild(tdText(src.status));

      const actTd = document.createElement("td");
      const row = document.createElement("div");
      row.className = "actions-row";
      const toggleTo = src.status === "ACTIVE" ? "PAUSED" : "ACTIVE";
      row.appendChild(
        makeButton(
          src.status === "ACTIVE" ? "To'xtatish" : "Yoqish",
          "btn-secondary",
          () => patchSourceStatus(src.id, src.version, toggleTo)
        )
      );
      row.appendChild(
        makeButton("O'chirish", "btn-danger", () => deleteSource(src.id, src.version))
      );
      actTd.appendChild(row);
      tr.appendChild(actTd);

      tbody.appendChild(tr);
    }
  }

  async function addSource(event) {
    event.preventDefault();
    const payload = {
      telegramChatId: Number(el("srcChatId").value),
      username: el("srcUsername").value.trim() || null,
      title: el("srcTitle").value.trim(),
      sourceType: el("srcType").value,
      inviteLink: null,
    };
    const res = await apiFetch("/api/v1/external-sources", {
      method: "POST",
      headers: { "Idempotency-Key": crypto.randomUUID() },
      body: JSON.stringify(payload),
    });
    if (!res.ok) {
      notify("Manba qo'shishda xato: " + (await errorReason(res)), true);
      return;
    }
    el("addSourceForm").reset();
    notify("Tashqi manba saqlandi.", false);
    await loadSources();
  }

  async function patchSourceStatus(id, version, status) {
    const res = await apiFetch("/api/v1/external-sources/" + encodeURIComponent(id), {
      method: "PATCH",
      headers: { "If-Match": '"' + version + '"' },
      body: JSON.stringify({ status }),
    });
    if (!res.ok) {
      notify("Manba holati yangilanmadi: " + (await errorReason(res)), true);
      return;
    }
    await loadSources();
  }

  async function deleteSource(id, version) {
    if (!window.confirm("Manba kuzatuvdan olib tashlanadi. Davom etilsinmi?")) {
      return;
    }
    const res = await apiFetch("/api/v1/external-sources/" + encodeURIComponent(id), {
      method: "DELETE",
      headers: { "If-Match": '"' + version + '"' },
    });
    if (!res.ok) {
      notify("Manba o'chirilmadi: " + (await errorReason(res)), true);
      return;
    }
    await loadSources();
  }

  async function loadSettings() {
    const res = await apiFetch("/api/v1/settings/detection");
    if (!res.ok) {
      throw new Error("Sozlamalar yuklanmadi: " + res.status);
    }
    settingsEtag = res.headers.get("ETag");
    const data = await res.json();
    const s = data.settings;
    el("settingsVersionLabel").textContent = "Versiya: " + data.version;
    el("setSimhash").value = s.simhashMinSimilarity;
    el("setMatchWindow").value = s.matchWindowHours;
    el("setA2Delay").value = s.a2MaxDelaySeconds;
    el("setA2Count").value = s.a2MinCountIn24h;
    el("setB1Window").value = s.b1JoinWindowMinutes;
    el("setB1Size").value = s.b1MinWaveSize;
    el("setC2Hours").value = s.c2RecentJoinHours;
  }

  async function saveSettings(event) {
    event.preventDefault();
    const payload = {
      simhashMinSimilarity: Number(el("setSimhash").value),
      matchWindowHours: Number(el("setMatchWindow").value),
      a2MaxDelaySeconds: Number(el("setA2Delay").value),
      a2MinCountIn24h: Number(el("setA2Count").value),
      b1JoinWindowMinutes: Number(el("setB1Window").value),
      b1MinWaveSize: Number(el("setB1Size").value),
      c2RecentJoinHours: Number(el("setC2Hours").value),
    };
    const headers = settingsEtag ? { "If-Match": settingsEtag } : {};
    const res = await apiFetch("/api/v1/settings/detection", {
      method: "PUT",
      headers,
      body: JSON.stringify(payload),
    });
    if (!res.ok) {
      notify("Sozlamalar saqlanmadi: " + (await errorReason(res)), true);
      return;
    }
    notify("Aniqlash parametrlari saqlandi.", false);
    await loadSettings();
  }

  async function loadAudit() {
    const res = await apiFetch("/api/v1/audit-log?limit=50");
    const tbody = el("auditBody");
    tbody.replaceChildren();
    if (res.status === 403) {
      const tr = document.createElement("tr");
      const td = document.createElement("td");
      td.colSpan = 6;
      td.textContent = "Audit logni faqat OWNER roli ko'rishi mumkin (403).";
      tr.appendChild(td);
      tbody.appendChild(tr);
      return;
    }
    if (!res.ok) {
      throw new Error("Audit log yuklanmadi: " + res.status);
    }
    const items = await res.json();
    for (const item of items) {
      const tr = document.createElement("tr");
      tr.appendChild(tdText(formatDate(item.occurredAt)));
      tr.appendChild(tdText(item.actorUsername || item.actorTelegramId));
      tr.appendChild(tdText(item.actorRole));
      tr.appendChild(tdText(item.action));
      tr.appendChild(tdText(item.targetTelegramUserId));
      tr.appendChild(tdText(compactDetails(item.detailsJson)));
      tbody.appendChild(tr);
    }
  }

  /** Audit details are JSON text from the API; shown as plain text, capped for the table. */
  function compactDetails(detailsJson) {
    if (!detailsJson || detailsJson === "{}") {
      return null;
    }
    let text = detailsJson;
    try {
      text = JSON.stringify(JSON.parse(detailsJson));
    } catch (e) {
      // keep the raw text
    }
    return text.length > 300 ? text.slice(0, 300) + "…" : text;
  }

  // The "Batafsil" button of an alert links to #/members/<telegram id>.
  function openLinkedMember() {
    const linked = /^#\/members\/(\d+)$/.exec(window.location.hash);
    if (linked && getToken()) {
      openMemberDetail(linked[1]).catch((e) => notify(e.message, true));
    }
  }

  async function loadAll() {
    notify("", false);
    try {
      await Promise.all([loadStats(), loadSuspects(), loadSources(), loadSettings(), loadAudit()]);
    } catch (err) {
      notify(err.message || "Yuklashda xato", true);
    }
  }

  function setupTabs() {
    for (const btn of document.querySelectorAll(".tab")) {
      btn.addEventListener("click", () => {
        for (const t of document.querySelectorAll(".tab")) {
          t.classList.remove("is-active");
        }
        btn.classList.add("is-active");
        const target = "tab-" + btn.dataset.tab;
        for (const panel of document.querySelectorAll(".tab-panel")) {
          panel.hidden = panel.id !== target;
        }
        if (btn.dataset.tab === "audit") {
          loadAudit().catch((e) => notify(e.message, true));
        }
      });
    }
  }

  document.addEventListener("DOMContentLoaded", () => {
    setupTabs();
    el("codeLoginForm").addEventListener("submit", handleCodeLogin);
    el("jwtLoginForm").addEventListener("submit", handleJwtLogin);
    el("logoutBtn").addEventListener("click", () => {
      clearSession();
      renderAuthState();
    });
    el("refreshAllBtn").addEventListener("click", loadAll);
    el("loadSuspectsBtn").addEventListener("click", () =>
      loadSuspects().catch((e) => notify(e.message, true))
    );
    el("addSourceForm").addEventListener("submit", (e) =>
      addSource(e).catch((err) => notify(err.message, true))
    );
    el("settingsForm").addEventListener("submit", (e) =>
      saveSettings(e).catch((err) => notify(err.message, true))
    );
    el("loadAuditBtn").addEventListener("click", () =>
      loadAudit().catch((e) => notify(e.message, true))
    );
    el("closeDialogBtn").addEventListener("click", () => el("memberDialog").close());
    window.addEventListener("hashchange", openLinkedMember);
    renderAuthState();
  });
})();
