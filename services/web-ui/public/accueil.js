// Accueil : boucle peinte, repérage façon « vision par ordinateur », puis film piloté par le défilement.
const $ = (selector) => document.querySelector(selector);
const $$ = (selector) => [...document.querySelectorAll(selector)];
const clamp = (value, min = 0, max = 1) => Math.min(max, Math.max(min, value));
const mix = (a, b, t) => a + (b - a) * t;
const smooth = (t) => t * t * (3 - 2 * t);
const easeOut = (t) => 1 - (1 - t) ** 3;
const random = (min, max) => min + Math.random() * (max - min);

const calm = matchMedia("(prefers-reduced-motion: reduce)").matches;
const phone = matchMedia("(max-width: 760px)");
const RATIO = 16 / 9;

const track = $(".track");
const view = $(".screen");
const hero = $("#hero");
const stage = $("#stage");
const film = $("#film");
const after = $("#after");
const loops = $$(".loop");

// --- Titres ajustés à la largeur ----------------------------------------------------------------

function fitLines() {
  for (const line of $$(".line")) {
    line.style.fontSize = "";
    if (phone.matches) continue;
    const text = line.querySelector(".fit");
    const style = getComputedStyle(line);
    const available = line.clientWidth - parseFloat(style.paddingLeft) - parseFloat(style.paddingRight);
    const size = (parseFloat(style.fontSize) * available) / text.offsetWidth;
    line.style.fontSize = `${Math.min(size, innerWidth * 0.19, view.clientHeight * 0.34)}px`;
  }
}
document.fonts.ready.then(fitLines);

// --- Boucle : deux copies se relaient, la reprise ne se voit pas -----------------------------------

let playing = 0;
let swapping = false;

function runLoop() {
  const current = loops[playing];
  if (swapping || !current.duration || current.duration - current.currentTime > 0.75) return;
  swapping = true;
  const next = loops[1 - playing];
  next.currentTime = 0;
  next.play().catch(() => {});
  next.style.zIndex = 1;
  current.style.zIndex = 0;
  next.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 600 }).finished.then(() => {
    next.style.opacity = 1;
    current.style.opacity = 0;
    current.pause();
    playing = 1 - playing;
    swapping = false;
  });
}
if (!calm) loops[0].play().catch(() => {}); // Lecture refusée : l'affiche reste en place.

// --- Repérage : des carrés sautent d'un visage à un objet ------------------------------------------

// x et y en part de la scène ; les visages reviennent trois fois plus souvent.
const POINTS = [
  [0.425, 0.34, 3], [0.53, 0.27, 3], [0.605, 0.37, 3],
  [0.325, 0.69, 1], [0.565, 0.57, 1], [0.41, 0.63, 1.5],
  [0.103, 0.5, 1], [0.21, 0.61, 1], [0.895, 0.56, 1], [0.79, 0.77, 1],
  [0.9, 0.8, 1], [0.505, 0.86, 1], [0.12, 0.76, 1],
];
const LINKS = [[0, 3], [1, 6], [2, 7], [4, 8]];
const overlay = $("#tracking");
const pen = overlay.getContext("2d");
const tiny = Object.assign(document.createElement("canvas"), { width: 5, height: 5 });
const tinyPen = tiny.getContext("2d");
const boxes = Array.from({ length: 9 }, () => ({ until: 0, point: -1 }));

function hop(box, now) {
  const taken = new Set(boxes.map((b) => b.point));
  const free = POINTS.map((p, index) => ({ index, weight: p[2] })).filter((p) => !taken.has(p.index));
  let draw = Math.random() * free.reduce((sum, p) => sum + p.weight, 0);
  const chosen = free.find((p) => (draw -= p.weight) <= 0) ?? free[0];
  box.point = chosen.index;
  box.x = POINTS[box.point][0] + random(-0.014, 0.014);
  box.y = POINTS[box.point][1] + random(-0.02, 0.02);
  box.side = random(0.04, 0.05) * random(0.8, 1.25);
  box.label = random(0.3, 2.6).toFixed(4);
  box.until = now + random(350, 1500);
}

function drawTracking(now) {
  const scale = Math.min(devicePixelRatio || 1, 2);
  const width = stage.clientWidth;
  const height = stage.clientHeight;
  if (overlay.width !== Math.round(width * scale)) {
    overlay.width = Math.round(width * scale);
    overlay.height = Math.round(height * scale);
  }
  pen.setTransform(scale, 0, 0, scale, 0, 0);
  pen.clearRect(0, 0, width, height);
  for (const box of boxes) if (now >= box.until) hop(box, now);

  pen.strokeStyle = "rgb(255 255 255 / .7)";
  pen.lineWidth = 1;
  pen.beginPath();
  for (const [a, b] of LINKS) {
    pen.moveTo(boxes[a].x * width, boxes[a].y * height);
    pen.lineTo(boxes[b].x * width, boxes[b].y * height);
  }
  pen.stroke();

  const source = loops[playing];
  pen.textAlign = "center";
  pen.textBaseline = "middle";
  for (const box of boxes) {
    const side = Math.max(34, box.side * width);
    const left = Math.round(box.x * width - side / 2);
    const top = Math.round(box.y * height - side / 2);
    if (source.readyState >= 2) {
      const ratio = source.videoWidth / width;
      tinyPen.drawImage(source, left * ratio, top * ratio, side * ratio, side * ratio, 0, 0, 5, 5);
      pen.imageSmoothingEnabled = false;
      pen.drawImage(tiny, left, top, side, side);
    }
    pen.fillStyle = "rgb(255 255 255 / .1)";
    pen.fillRect(left, top, side, side);
    pen.strokeStyle = "#fff";
    pen.strokeRect(left + 0.5, top + 0.5, side, side);
    pen.fillStyle = "#fff";
    pen.font = `600 ${clamp(side * 0.2, 9, 13)}px Manrope, sans-serif`;
    pen.fillText(box.label, left + side / 2, top + side / 2);
  }
}

// --- Film : lu une fois, caché et accéléré, puis rejoué image par image ------------------------------

const FPS = 15;
const DURATION = 30;
const COUNT = FPS * DURATION;
const frames = new Array(COUNT);
const filmPen = film.getContext("2d");
const buffer = Object.assign(document.createElement("canvas"), { width: 1280, height: 720 });
const bufferPen = buffer.getContext("2d");
let firstDrawn = false;
let shown = -1;
let wanted = 0;
let decoding = false;

function prepareFilm() {
  const clip = document.createElement("video");
  Object.assign(clip, { src: "media/film.mp4", muted: true, playsInline: true, preload: "auto" });
  clip.setAttribute("aria-hidden", "true");
  Object.assign(clip.style, { position: "fixed", bottom: "0", right: "0", width: "2px", height: "2px", opacity: ".01", pointerEvents: "none" });
  document.body.append(clip);

  const store = (seconds) => {
    const index = clamp(Math.round(seconds * FPS), 0, COUNT - 1);
    if (frames[index]) return;
    bufferPen.drawImage(clip, 0, 0, 1280, 720);
    if (!firstDrawn) {
      filmPen.drawImage(buffer, 0, 0);
      firstDrawn = true;
    }
    frames[index] = "en cours";
    buffer.toBlob((blob) => { frames[index] = blob ?? undefined; }, "image/jpeg", 0.84);
  };
  const next = (_, frame) => {
    store(frame ? frame.mediaTime : clip.currentTime);
    if (!clip.ended) schedule();
  };
  const schedule = () =>
    clip.requestVideoFrameCallback ? clip.requestVideoFrameCallback(next) : requestAnimationFrame(next);
  schedule();
  clip.addEventListener("ended", () => { store(DURATION); clip.remove(); });

  const start = () => { clip.playbackRate = 3; return clip.play(); };
  // Certains téléphones n'autorisent la lecture qu'après un premier contact.
  start().catch(() => addEventListener("pointerdown", () => start().catch(() => {}), { once: true }));
}

/** Image la plus proche déjà prête : d'abord en arrière, sinon en avant. */
function nearest(index) {
  for (let i = index; i >= 0; i--) if (frames[i] instanceof Blob) return i;
  for (let i = index + 1; i < COUNT; i++) if (frames[i] instanceof Blob) return i;
  return -1;
}

async function showFrame() {
  if (decoding) return;
  const index = nearest(wanted);
  if (index < 0 || index === shown) return;
  decoding = true;
  try {
    const image = await createImageBitmap(frames[index]);
    filmPen.drawImage(image, 0, 0);
    image.close();
    shown = index;
  } finally {
    decoding = false;
  }
}

// --- Défilement -----------------------------------------------------------------------------------

const captions = $$(".caption").map((node) => ({
  from: Number(node.dataset.from),
  to: Number(node.dataset.to),
  last: "last" in node.dataset,
  text: node.querySelector(".lede"),
  line: node.querySelector(".fit"),
}));
const titleLine = $("#title .fit");
const fading = [$("#lede"), $("#cue")];
const [backCloud, frontCloud] = [$(".cloud.back"), $(".cloud.front")];
let seconds = 0;
let lastTracking = 0;

function place(scrolled, height) {
  // Relais de la scène vers le film, puis sortie du titre.
  const handover = clamp(scrolled / 0.12);
  const leaving = clamp(scrolled / 0.55);
  stage.style.opacity = 1 - handover;
  titleLine.style.transform = `translateY(${leaving * 115}%)`;
  for (const node of fading) node.style.opacity = 1 - leaving;
  hero.style.visibility = leaving < 1 ? "visible" : "hidden";

  // Le film grandit jusqu'à couvrir l'écran tant que le fond est encore rouge.
  const growth = clamp(seconds / 2.4);
  const width = mix(Math.max(innerWidth, 0.66 * height * RATIO), Math.max(innerWidth, height * RATIO), smooth(growth));
  film.style.width = `${width}px`;
  film.style.bottom = `${(-smooth(growth) * Math.max(0, width / RATIO - height)) / 2}px`;
  const edge = 30 * (1 - clamp((growth - 0.4) / 0.6));
  const mask = edge > 0 ? `linear-gradient(transparent, #000 ${edge}%)` : "none";
  film.style.webkitMaskImage = mask;
  film.style.maskImage = mask;

  for (const caption of captions) {
    const progress = (seconds - caption.from) / (caption.to - caption.from);
    const arrival = clamp((progress - 0.06) / 0.16);
    const departure = caption.last ? 0 : clamp((progress - 0.83) / 0.12);
    const visible = easeOut(arrival) * easeOut(1 - departure);
    caption.text.style.opacity = visible;
    caption.line.style.opacity = visible > 0 ? 1 : 0;
    caption.line.style.transform = `translateY(${(1 - visible) * 115}%)`;
  }
}

function tick(now) {
  requestAnimationFrame(tick);
  const height = view.clientHeight;
  const scrolled = scrollY / height;
  const distance = after.getBoundingClientRect().top / height;
  if (distance < 1.6 && distance > -1) {
    const drift = calm ? 0 : distance;
    frontCloud.style.transform = `translate(-50%, calc(-52% + ${drift * 9}vh))`;
    backCloud.style.transform = `translate(-50%, calc(-70% + ${drift * 22}vh)) scaleX(-1)`;
  }
  if (distance < 0) return;

  const target = clamp((scrolled - 0.12) / (track.offsetHeight / height - 1 - 0.12)) * DURATION;
  seconds = calm || Math.abs(target - seconds) < 0.002 ? target : mix(seconds, target, 0.14);
  wanted = clamp(Math.floor(seconds * FPS), 0, COUNT - 1);
  place(scrolled, height);
  showFrame();

  if (scrolled < 0.12 && !calm) {
    runLoop();
    if (now - lastTracking >= 40) {
      lastTracking = now;
      drawTracking(now);
    }
  }
}

if (calm) {
  const once = () => drawTracking(performance.now());
  if (loops[0].readyState >= 2) once();
  else loops[0].addEventListener("loadeddata", once, { once: true });
}
addEventListener("resize", () => {
  fitLines();
  if (calm) drawTracking(performance.now());
});
prepareFilm();
requestAnimationFrame(tick);

// --- Apparitions et chiffres réels ---------------------------------------------------------------

const observer = new IntersectionObserver((entries) => {
  for (const entry of entries) {
    if (!entry.isIntersecting) continue;
    entry.target.classList.add("seen");
    observer.unobserve(entry.target);
  }
}, { threshold: 0.2 });
for (const node of $$(".reveal")) observer.observe(node);

const count = (n, one, many) => `${n.toLocaleString("fr-FR")} ${n > 1 ? many : one}`;
const read = async (path) => {
  const response = await fetch(`/api/v1${path}`);
  if (!response.ok) throw new Error(String(response.status));
  return response.json();
};
// API indisponible : les intitulés par défaut restent affichés.
read("/analytics/summary").then((s) => {
  $("#live-customers").textContent = count(s.customers, "client actif", "clients actifs");
  $("#live-deals").textContent = count(s.wonCount, "affaire gagnée", "affaires gagnées");
}).catch(() => {});
read("/notifications?status=SENT&limit=100").then(({ items }) => {
  const sent = count(items.length, "e-mail envoyé", "e-mails envoyés");
  $("#live-messages").textContent = items.length === 100 ? `Plus de ${sent}` : sent;
}).catch(() => {});
