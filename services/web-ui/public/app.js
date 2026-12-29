const STAGES = {
  PROSPECTING: "Prospection",
  QUALIFICATION: "Qualification",
  PROPOSAL: "Proposition",
  NEGOTIATION: "Négociation",
  WON: "Gagnée",
  LOST: "Perdue",
};
const EVENTS = {
  "customer.created": "Client créé",
  "customer.updated": "Client modifié",
  "customer.archived": "Client archivé",
  "opportunity.created": "Opportunité ouverte",
  "opportunity.updated": "Opportunité modifiée",
  "opportunity.stage_changed": "Étape franchie",
  "opportunity.won": "Affaire gagnée",
  "opportunity.lost": "Affaire perdue",
};
const SEGMENTS = { SMB: "PME", STARTUP: "Start-up", ENTERPRISE: "Grand compte" };
const MAIL_STATUS = { PENDING: "En file", SENT: "Envoyé", FAILED: "Échec" };
const REFRESH_MS = 3000;
const MAX_DOTS = 40;

const money = new Intl.NumberFormat("fr-FR", { maximumFractionDigits: 0 });
const mad = (value) => `${money.format(value ?? 0)} MAD`;
const percent = (value) => (value == null ? "—" : `${Math.round(value * 100)} %`);
const time = (iso) => new Date(iso).toLocaleTimeString("fr-FR");
const $ = (selector, root = document) => root.querySelector(selector);

/** Crée un élément ; le texte passe toujours par des nœuds texte, jamais par du HTML. */
function el(tag, attributes = {}, ...children) {
  const node = document.createElement(tag);
  for (const [name, value] of Object.entries(attributes)) {
    if (name.startsWith("on")) node.addEventListener(name.slice(2), value);
    else node.setAttribute(name, value);
  }
  node.append(...children.filter((child) => child != null));
  return node;
}

const versions = [];

async function api(path, options = {}) {
  const response = await fetch(`/api/v1${path}`, {
    ...options,
    headers: options.body ? { "Content-Type": "application/json" } : {},
  });
  if (path.startsWith("/opportunities")) {
    const version = response.headers.get("X-Service-Version");
    if (version) versions.push(version);
    versions.splice(0, versions.length - MAX_DOTS);
  }
  const body = response.headers.get("Content-Type")?.includes("json") ? await response.json() : null;
  if (!response.ok) {
    const fields = Object.entries(body?.errors ?? {}).map(([field, message]) => `${field} : ${message}`);
    const detail = typeof body?.detail === "string" ? body.detail : `Erreur ${response.status}`;
    throw new Error([detail, ...fields].join(". "));
  }
  return body;
}

// --- Pipeline ---------------------------------------------------------------------------------

const lastStage = new Map();
let mapDrawn = false;

async function showPipeline() {
  const [summary, opportunities, activity] = await Promise.all([
    api("/analytics/summary"),
    api("/opportunities?size=200"),
    api("/analytics/activity?limit=8"),
  ]);
  drawKpis(summary);
  drawMap(opportunities.items);
  drawActivity(activity);
  drawVersions();
}

function drawKpis(s) {
  const entries = [
    ["Pipeline ouvert", mad(s.openValue)],
    ["Prévision pondérée", mad(s.weightedValue)],
    ["Chiffre gagné", mad(s.wonValue)],
    ["Taux de gain", percent(s.winRate)],
    ["Affaires ouvertes", s.openOpportunities],
    ["Clients actifs", s.customers],
  ];
  $("#kpis").replaceChildren(
    ...entries.map(([label, value]) => el("div", {}, el("dt", {}, label), el("dd", {}, String(value)))),
  );
}

function drawMap(items) {
  const focused = document.activeElement?.dataset?.id;
  const stations = Object.entries(STAGES).map(([stage, label]) => {
    const here = items.filter((item) => item.stage === stage);
    const total = here.reduce((sum, item) => sum + item.amount, 0);
    const trains = here.length
      ? here.map(train)
      : [el("p", { class: "empty" }, "Aucune affaire à cette étape")];
    return el(
      "section",
      { class: `station ${stage}` },
      el("div", { class: "stop", "aria-hidden": "true" }),
      el("h2", {}, label),
      el("p", { class: "total" }, `${here.length} · ${mad(total)}`),
      el("div", { class: "trains" }, ...trains),
    );
  });
  $("#map").replaceChildren(...stations);
  mapDrawn = true;
  if (focused) $(`[data-id="${focused}"]`)?.focus();
}

function train(item) {
  const moved = mapDrawn && lastStage.get(item.id) !== item.stage;
  lastStage.set(item.id, item.stage);
  const closed = item.stage === "WON" || item.stage === "LOST";
  const content = [
    el("strong", {}, item.title),
    el("span", {}, `${item.customerName} · ${item.ownerName}`),
    el("span", { class: "money" }, mad(item.amount)),
    item.forecast && !closed
      ? el("span", { class: "forecast" }, `Prévision ${mad(item.forecast.weightedAmount)} (${item.forecast.probability} %)`)
      : null,
    item.lostReason ? el("span", {}, `Motif : ${item.lostReason}`) : null,
  ];
  const attributes = { class: `train${moved ? " arrived" : ""}`, "data-id": item.id };
  return closed
    ? el("div", attributes, ...content)
    : el("button", { ...attributes, type: "button", onclick: () => openMove(item) }, ...content);
}

function drawActivity(items) {
  const rows = items.map((item) =>
    el(
      "li",
      {},
      el("time", { datetime: item.occurredAt }, time(item.occurredAt)),
      el("span", {}, EVENTS[item.type] ?? item.type),
      el("span", {}, item.label),
    ),
  );
  $("#activity").replaceChildren(
    ...(rows.length ? rows : [el("li", {}, el("time", {}, "--:--"), el("span", {}, "Créez un client pour lancer la ligne"))]),
  );
}

function drawVersions() {
  $("#version-dots").replaceChildren(
    ...versions.map((v) => el("i", { class: v.startsWith("2") ? "v2" : "v1", title: `Version ${v}` })),
  );
  const counts = {};
  for (const v of versions) counts[v] = (counts[v] ?? 0) + 1;
  $("#version-legend").textContent = Object.entries(counts)
    .sort()
    .map(([v, count]) => `v${v} : ${count} réponse${count > 1 ? "s" : ""}`)
    .join(", ");
}

// --- Clients ----------------------------------------------------------------------------------

async function showCustomers() {
  const query = encodeURIComponent($("#customer-search").value);
  const { items } = await api(`/customers?size=60&q=${query}`);
  $("#customers").replaceChildren(
    ...(items.length
      ? items.map((c) =>
          el(
            "li",
            { class: `ticket ${c.status}` },
            el("div", {}, el("strong", {}, c.name), el("span", {}, c.company || "Sans société"), el("span", {}, c.email)),
            el("div", {}, SEGMENTS[c.segment] ?? c.segment, c.status === "ARCHIVED" ? el("span", {}, "Archivé") : null),
          ),
        )
      : [el("li", { class: "empty" }, "Aucun client ne correspond. Créez-en un avec « Nouveau client ».")]),
  );
}

// --- Équipe -----------------------------------------------------------------------------------

async function showTeam() {
  const [owners, sales] = await Promise.all([api("/analytics/owners"), api("/analytics/sales")]);
  const best = Math.max(1, ...owners.map((o) => o.wonValue));
  $("#owners").replaceChildren(
    ...(owners.length
      ? owners.map((o) => {
          const track = el("div", { class: "track" });
          track.style.width = `${(o.wonValue / best) * 100}%`;
          return el(
            "li",
            {},
            el("strong", {}, o.ownerName),
            track,
            el("p", {}, `${mad(o.wonValue)} gagnés, ${mad(o.openValue)} en cours, taux de gain ${percent(o.winRate)}`),
          );
        })
      : [el("li", { class: "empty" }, "Aucune opportunité pour l'instant.")]),
  );
  const top = Math.max(1, ...sales.map((s) => s.wonValue));
  $("#sales").replaceChildren(
    ...(sales.length
      ? sales.map((s) => {
          const bar = el("div", { class: "bar" });
          bar.style.height = `${Math.max(4, (s.wonValue / top) * 150)}px`;
          return el("figure", {}, el("span", {}, mad(s.wonValue)), bar, el("figcaption", {}, s.month));
        })
      : [el("p", { class: "empty" }, "Aucune vente gagnée pour l'instant.")]),
  );
}

// --- Messages ---------------------------------------------------------------------------------

async function showMessages() {
  const { items } = await api("/notifications?limit=50");
  $("#messages").replaceChildren(
    ...(items.length
      ? items.map((n) =>
          el(
            "li",
            {},
            el("time", { datetime: n.createdAt }, time(n.createdAt)),
            el("div", {}, el("strong", {}, n.subject), el("span", {}, `à ${n.recipient}`)),
            el("span", { class: n.status }, MAIL_STATUS[n.status] ?? n.status),
          ),
        )
      : [el("li", { class: "empty" }, "Aucun message envoyé.")]),
  );
}

// --- Navigation et rafraîchissement -------------------------------------------------------------

const VIEWS = { reseau: showPipeline, clients: showCustomers, equipe: showTeam, messages: showMessages };
const TITLES = { reseau: "Pipeline", clients: "Clients", equipe: "Équipe", messages: "Messages" };
const currentView = () => (VIEWS[location.hash.slice(1)] ? location.hash.slice(1) : "reseau");
let timer;

async function refresh() {
  clearTimeout(timer);
  const view = currentView();
  for (const name of Object.keys(VIEWS)) $(`#view-${name}`).hidden = name !== view;
  for (const link of document.querySelectorAll("nav a")) {
    if (link.hash === `#${view}`) link.setAttribute("aria-current", "page");
    else link.removeAttribute("aria-current");
  }
  $("#view-title").textContent = TITLES[view];
  document.title = `${TITLES[view]} · Ligne CRM`;
  const alert = $("#alert");
  try {
    if (!document.hidden) await VIEWS[view]();
    alert.hidden = true;
  } catch (error) {
    alert.textContent = `Données non actualisées. ${error.message}. Nouvel essai dans quelques secondes.`;
    alert.hidden = false;
  }
  clearTimeout(timer);
  timer = setTimeout(refresh, REFRESH_MS);
}

// --- Formulaires ------------------------------------------------------------------------------

let moving = null;

async function openDialog(name) {
  const dialog = $(`#dialog-${name}`);
  $(".form-error", dialog).hidden = true;
  if (name === "opportunity") {
    const { items } = await api("/customers?size=100");
    $("[name=customerId]", dialog).replaceChildren(
      ...items.filter((c) => c.status === "ACTIVE").map((c) => el("option", { value: c.id }, c.name)),
    );
  }
  dialog.showModal();
}

function openMove(item) {
  moving = item;
  $("#move-title").textContent = item.title;
  $("#move-detail").textContent = `${item.customerName}, ${mad(item.amount)}, actuellement en ${STAGES[item.stage].toLowerCase()}`;
  const targets = Object.keys(STAGES).filter(
    (stage) => stage !== item.stage && (stage !== "WON" || item.stage === "NEGOTIATION"),
  );
  const next = Object.keys(STAGES)[Object.keys(STAGES).indexOf(item.stage) + 1];
  $("#move-options").replaceChildren(
    ...targets.map((stage) => {
      const input = el("input", { type: "radio", name: "stage", value: stage, required: "" });
      input.checked = stage === next;
      return el("label", {}, input, STAGES[stage]);
    }),
  );
  openDialog("move");
}

const SUBMIT = {
  customer: (data) => api("/customers", { method: "POST", body: JSON.stringify(data) }),
  opportunity: (data) =>
    api("/opportunities", { method: "POST", body: JSON.stringify({ ...data, amount: Number(data.amount) }) }),
  move: (data) =>
    api(`/opportunities/${moving.id}/stage`, { method: "PATCH", body: JSON.stringify(data) }),
};

for (const form of document.querySelectorAll("form[data-form]")) {
  form.addEventListener("submit", async (event) => {
    event.preventDefault();
    const submit = $("[type=submit]", form);
    const error = $(".form-error", form);
    // Un champ laissé vide est absent de la requête plutôt qu'envoyé comme chaîne vide.
    const data = Object.fromEntries([...new FormData(form)].filter(([, value]) => value !== ""));
    submit.disabled = true;
    try {
      await SUBMIT[form.dataset.form](data);
      form.reset();
      form.closest("dialog").close();
      refresh();
    } catch (e) {
      error.textContent = e.message;
      error.hidden = false;
    } finally {
      submit.disabled = false;
    }
  });
}

document.addEventListener("click", (event) => {
  const open = event.target.closest("[data-open]");
  if (open) {
    openDialog(open.dataset.open).catch((error) => {
      $("#alert").textContent = `Formulaire indisponible. ${error.message}`;
      $("#alert").hidden = false;
    });
  }
  if (event.target.closest("[data-close]")) event.target.closest("dialog").close();
});

let searchTimer;
$("#customer-search").addEventListener("input", () => {
  clearTimeout(searchTimer);
  searchTimer = setTimeout(refresh, 250);
});
window.addEventListener("hashchange", refresh);
document.addEventListener("visibilitychange", () => document.hidden || refresh());
refresh();
