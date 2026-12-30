(function () {
  "use strict";

  const SVG_NS = "http://www.w3.org/2000/svg";

  function svgEl(tag, attrs) {
    const node = document.createElementNS(SVG_NS, tag);
    if (attrs) {
      for (const [k, v] of Object.entries(attrs)) {
        node.setAttribute(k, String(v));
      }
    }
    return node;
  }

  function htmlEl(tag, className, text) {
    const node = document.createElement(tag);
    if (className) {
      node.className = className;
    }
    if (text !== undefined && text !== null) {
      node.textContent = String(text);
    }
    return node;
  }

  function clear(node) {
    while (node && node.firstChild) {
      node.removeChild(node.firstChild);
    }
  }

  /**
   * Renders a responsive SVG donut chart from real risk distribution counts.
   * Zero innerHTML, accessible aria-label, graceful empty state.
   */
  function renderRiskDonut(container, dist, labels, emptyText) {
    if (!container) return;
    clear(container);
    const items = [
      { key: "critical", label: labels.critical, value: Number(dist && dist.critical) || 0, cls: "chart-seg-critical" },
      { key: "high", label: labels.high, value: Number(dist && dist.high) || 0, cls: "chart-seg-high" },
      { key: "medium", label: labels.medium, value: Number(dist && dist.medium) || 0, cls: "chart-seg-medium" },
      { key: "low", label: labels.low, value: Number(dist && dist.low) || 0, cls: "chart-seg-low" },
    ];
    const total = items.reduce((acc, it) => acc + it.value, 0);

    const wrap = htmlEl("div", "chart-donut-wrap");
    const svg = svgEl("svg", {
      viewBox: "0 0 140 140",
      class: "chart-donut-svg",
      role: "img",
      "aria-label": labels.title || "Risk distribution",
    });

    const cx = 70;
    const cy = 70;
    const r = 52;
    const circumference = 2 * Math.PI * r;

    svg.appendChild(
      svgEl("circle", {
        cx,
        cy,
        r,
        class: "chart-donut-track",
      })
    );

    if (total > 0) {
      let offset = 0;
      for (const it of items) {
        if (it.value <= 0) continue;
        const frac = it.value / total;
        const dash = Math.max(2, frac * circumference);
        const seg = svgEl("circle", {
          cx,
          cy,
          r,
          class: "chart-donut-seg " + it.cls,
          "stroke-dasharray": dash.toFixed(2) + " " + circumference.toFixed(2),
          "stroke-dashoffset": (-offset).toFixed(2),
          transform: "rotate(-90 70 70)",
        });
        const title = svgEl("title");
        title.textContent = it.label + ": " + it.value;
        seg.appendChild(title);
        svg.appendChild(seg);
        offset += dash;
      }
    }

    const totalText = svgEl("text", { x: 70, y: 68, class: "chart-donut-total", "text-anchor": "middle" });
    totalText.textContent = String(total);
    svg.appendChild(totalText);

    const subText = svgEl("text", { x: 70, y: 84, class: "chart-donut-sub", "text-anchor": "middle" });
    subText.textContent = labels.totalLabel || "Jami";
    svg.appendChild(subText);

    wrap.appendChild(svg);

    const legend = htmlEl("ul", "chart-legend");
    for (const it of items) {
      const li = htmlEl("li", "chart-legend-item");
      li.appendChild(htmlEl("span", "chart-dot " + it.cls));
      li.appendChild(htmlEl("span", "chart-legend-name", it.label));
      const pct = total > 0 ? Math.round((it.value / total) * 100) : 0;
      li.appendChild(htmlEl("strong", "chart-legend-val tabular-nums", it.value + " (" + pct + "%)"));
      legend.appendChild(li);
    }
    wrap.appendChild(legend);
    container.appendChild(wrap);

    if (total === 0 && emptyText) {
      container.appendChild(htmlEl("p", "muted chart-empty-note", emptyText));
    }
  }

  /**
   * Renders a responsive SVG daily trend bar chart (alerts vs moderation actions).
   */
  function renderDailyTrendBars(container, buckets, labels, emptyText) {
    if (!container) return;
    clear(container);
    if (!Array.isArray(buckets) || buckets.length === 0) {
      container.appendChild(htmlEl("p", "muted chart-empty-note", emptyText || "-"));
      return;
    }
    const maxVal = Math.max(
      1,
      ...buckets.map((b) => Math.max(Number(b.alerts) || 0, (Number(b.bans) || 0) + (Number(b.mutes) || 0) + (Number(b.kicks) || 0)))
    );
    const allZero = buckets.every(
      (b) => (Number(b.alerts) || 0) === 0 && (Number(b.bans) || 0) === 0 && (Number(b.mutes) || 0) === 0 && (Number(b.kicks) || 0) === 0
    );

    const width = 560;
    const height = 180;
    const padLeft = 28;
    const padBottom = 26;
    const padTop = 14;
    const plotW = width - padLeft - 12;
    const plotH = height - padTop - padBottom;

    const svg = svgEl("svg", {
      viewBox: "0 0 " + width + " " + height,
      class: "chart-bars-svg",
      role: "img",
      "aria-label": labels.title || "Daily trend",
    });

    // Horizontal grid lines
    for (let step = 0; step <= 3; step++) {
      const y = padTop + (plotH * step) / 3;
      svg.appendChild(
        svgEl("line", {
          x1: padLeft,
          y1: y.toFixed(1),
          x2: width - 10,
          y2: y.toFixed(1),
          class: "chart-grid-line",
        })
      );
      const axisVal = Math.round(maxVal * (1 - step / 3));
      const lbl = svgEl("text", { x: padLeft - 5, y: (y + 3).toFixed(1), class: "chart-axis-text", "text-anchor": "end" });
      lbl.textContent = String(axisVal);
      svg.appendChild(lbl);
    }

    const slotW = plotW / buckets.length;
    const barW = Math.max(4, Math.min(14, slotW * 0.34));
    const labelStep = buckets.length > 14 ? 5 : buckets.length > 7 ? 2 : 1;

    buckets.forEach((b, idx) => {
      const alerts = Number(b.alerts) || 0;
      const mods = (Number(b.bans) || 0) + (Number(b.mutes) || 0) + (Number(b.kicks) || 0);
      const baseX = padLeft + idx * slotW + slotW * 0.16;

      const alertH = (alerts / maxVal) * plotH;
      const alertRect = svgEl("rect", {
        x: baseX.toFixed(1),
        y: (padTop + plotH - alertH).toFixed(1),
        width: barW.toFixed(1),
        height: Math.max(alerts > 0 ? 3 : 0, alertH).toFixed(1),
        rx: 2,
        class: "chart-bar-alerts",
      });
      const t1 = svgEl("title");
      t1.textContent = b.day + " · " + (labels.alerts || "Alerts") + ": " + alerts;
      alertRect.appendChild(t1);
      svg.appendChild(alertRect);

      const modH = (mods / maxVal) * plotH;
      const modRect = svgEl("rect", {
        x: (baseX + barW + 2).toFixed(1),
        y: (padTop + plotH - modH).toFixed(1),
        width: barW.toFixed(1),
        height: Math.max(mods > 0 ? 3 : 0, modH).toFixed(1),
        rx: 2,
        class: "chart-bar-mods",
      });
      const t2 = svgEl("title");
      t2.textContent = b.day + " · " + (labels.moderations || "Moderation") + ": " + mods;
      modRect.appendChild(t2);
      svg.appendChild(modRect);

      if (idx % labelStep === 0 || idx === buckets.length - 1) {
        const xLbl = svgEl("text", {
          x: (baseX + barW).toFixed(1),
          y: height - 7,
          class: "chart-axis-text",
          "text-anchor": "middle",
        });
        xLbl.textContent = String(b.day || "").slice(5);
        svg.appendChild(xLbl);
      }
    });

    container.appendChild(svg);

    const legendRow = htmlEl("div", "chart-inline-legend");
    const l1 = htmlEl("span", "chart-inline-item");
    l1.appendChild(htmlEl("span", "chart-dot chart-bar-alerts"));
    l1.appendChild(htmlEl("span", "", labels.alerts || "Ogohlantirishlar"));
    const l2 = htmlEl("span", "chart-inline-item");
    l2.appendChild(htmlEl("span", "chart-dot chart-bar-mods"));
    l2.appendChild(htmlEl("span", "", labels.moderations || "Moderatsiya"));
    legendRow.appendChild(l1);
    legendRow.appendChild(l2);
    container.appendChild(legendRow);

    if (allZero && emptyText) {
      container.appendChild(htmlEl("p", "muted chart-empty-note", emptyText));
    }
  }

  /**
   * Renders clean horizontal proportional bars (no inline style attributes — uses SVG rects!).
   */
  function renderHorizontalBars(container, rows, emptyText) {
    if (!container) return;
    clear(container);
    if (!Array.isArray(rows) || rows.length === 0) {
      container.appendChild(htmlEl("p", "muted chart-empty-note", emptyText || "-"));
      return;
    }
    const maxVal = Math.max(1, ...rows.map((r) => Number(r.value) || 0));
    const list = htmlEl("div", "hbar-list");
    for (const r of rows) {
      const val = Number(r.value) || 0;
      const item = htmlEl("div", "hbar-item");
      const top = htmlEl("div", "hbar-top");
      top.appendChild(htmlEl("span", "hbar-label", r.label));
      top.appendChild(htmlEl("strong", "hbar-val tabular-nums", String(val)));
      item.appendChild(top);

      const pct = val > 0 ? Math.max(3, Math.round((val / maxVal) * 100)) : 0;
      const barSvg = svgEl("svg", {
        viewBox: "0 0 100 6",
        preserveAspectRatio: "none",
        class: "hbar-svg",
        "aria-hidden": "true",
      });
      barSvg.appendChild(svgEl("rect", { x: 0, y: 0, width: 100, height: 6, rx: 3, class: "ratio-track" }));
      barSvg.appendChild(svgEl("rect", { x: 0, y: 0, width: pct, height: 6, rx: 3, class: r.barClass || "hbar-fill-gold" }));
      item.appendChild(barSvg);
      list.appendChild(item);
    }
    container.appendChild(list);
  }

  window.PosbonCharts = {
    renderRiskDonut,
    renderDailyTrendBars,
    renderHorizontalBars,
  };
})();
