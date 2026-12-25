import {
  RallySimEngine,
  formatEuropeanKm,
  formatTimeMMSS,
} from "./sim_engine.js";

const $ = (id) => document.getElementById(id);

let engine = null;
let lastFrameMs = 0;
let lastRenderedTulipIdx = -1;
let audioCtx = null;
let muted = false;
let uploadedGpxXml = null;
let isScrubbing = false;

// Leaflet state
let map = null;
let baseLayers = {};
let activeLayerName = "terrain";
let trackLayerGroup = null;
let landmarkLayerGroup = null;
let progressPolyline = null;
let tulipMarkers = [];
let activeTulipMarker = null;
let useLightweightMarkers = false;
let vehicleMarker = null;
let lastFollowMs = 0;
let lastProgressKm = -1;
let currentStageIndex = 1;

function playChime(kind) {
  if (muted) return;
  try {
    if (!audioCtx) {
      const Ctx = window.AudioContext || window.webkitAudioContext;
      if (!Ctx) return;
      audioCtx = new Ctx();
    }
    const now = audioCtx.currentTime;
    const osc = audioCtx.createOscillator();
    const gain = audioCtx.createGain();
    osc.connect(gain);
    gain.connect(audioCtx.destination);
    gain.gain.setValueAtTime(0.06, now);

    if (kind === "wp_validated") {
      osc.type = "triangle";
      osc.frequency.setValueAtTime(660, now);
      osc.frequency.setValueAtTime(880, now + 0.08);
      gain.gain.exponentialRampToValueAtTime(0.001, now + 0.28);
      osc.start(now);
      osc.stop(now + 0.29);
    } else if (kind === "wp_open") {
      osc.type = "sine";
      osc.frequency.setValueAtTime(520, now);
      gain.gain.exponentialRampToValueAtTime(0.001, now + 0.18);
      osc.start(now);
      osc.stop(now + 0.19);
    } else if (kind === "overspeed") {
      osc.type = "square";
      osc.frequency.setValueAtTime(240, now);
      gain.gain.exponentialRampToValueAtTime(0.001, now + 0.22);
      osc.start(now);
      osc.stop(now + 0.23);
    }
  } catch {
    // AudioContext blocked until user gesture
  }
}

function showBanner(msg) {
  const el = $("status-banner");
  if (!msg) {
    el.classList.add("hidden");
    el.textContent = "";
    return;
  }
  el.textContent = msg;
  el.classList.remove("hidden");
}

function escapeHtml(text) {
  return String(text ?? "")
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;")
    .replaceAll("'", "&#39;");
}

function surfaceStyle(surfaceKind) {
  if (surfaceKind === "road") {
    return { color: "#0055cc", weight: 5, opacity: 0.9, dashArray: null };
  }
  if (surfaceKind === "track") {
    return { color: "#e65100", weight: 5, opacity: 0.9, dashArray: null };
  }
  return { color: "#7b1fa2", weight: 4.5, opacity: 0.9, dashArray: "8,6" };
}

function initMap() {
  if (typeof window.L === "undefined") {
    $("map-offline-notice").classList.remove("hidden");
    return false;
  }
  const L = window.L;
  map = L.map("map", { zoomControl: true }).setView([45.567, 10.235], 15);

  baseLayers = {
    terrain: L.tileLayer("https://{s}.tile.opentopomap.org/{z}/{x}/{y}.png", {
      maxZoom: 17,
      attribution: "Map data: © OpenStreetMap contributors, SRTM | Style: © OpenTopoMap",
    }),
    satellite: L.tileLayer(
      "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}",
      {
        maxZoom: 19,
        attribution: "Tiles © Esri — World Imagery",
      }
    ),
    osm: L.tileLayer("https://tile.openstreetmap.org/{z}/{x}/{y}.png", {
      maxZoom: 19,
      attribution: "© OpenStreetMap contributors",
    }),
  };

  baseLayers[activeLayerName].addTo(map);
  trackLayerGroup = L.layerGroup().addTo(map);
  landmarkLayerGroup = L.layerGroup().addTo(map);
  return true;
}

const LANDMARK_META = {
  FORD: { glyph: "〰", label: "FORD", cls: "lm-water" },
  WATER: { glyph: "≈", label: "STREAM", cls: "lm-water" },
  SPRING: { glyph: "●", label: "SPRING", cls: "lm-water" },
  BRIDGE: { glyph: "≍", label: "BRIDGE", cls: "lm-hazard" },
  GATE: { glyph: "╬", label: "GATE", cls: "lm-hazard" },
  GRID: { glyph: "▤", label: "GRID", cls: "lm-hazard" },
  RAILWAY: { glyph: "╫", label: "RAILWAY", cls: "lm-hazard" },
  FENCE: { glyph: "│", label: "FENCE", cls: "lm-hazard" },
  FUEL: { glyph: "⛽", label: "FUEL", cls: "lm-hazard" },
  FOREST: { glyph: "🌲", label: "FOREST", cls: "lm-nature" },
  TREE: { glyph: "▲", label: "TREE", cls: "lm-nature" },
  PEAK: { glyph: "⛰", label: "PEAK", cls: "lm-nature" },
  CLIFF: { glyph: "▟", label: "CLIFF", cls: "lm-nature" },
  QUARRY: { glyph: "⛏", label: "QUARRY", cls: "lm-built" },
  BUILDING: { glyph: "⌂", label: "HOUSE", cls: "lm-built" },
  VILLAGE: { glyph: "🏘", label: "VILLAGE", cls: "lm-built" },
  RUINS: { glyph: "🏚", label: "RUINS", cls: "lm-built" },
  CHURCH: { glyph: "✝", label: "CHURCH", cls: "lm-built" },
  MONUMENT: { glyph: "◆", label: "MONUMENT", cls: "lm-built" },
  CEMETERY: { glyph: "┼", label: "CEMETERY", cls: "lm-built" },
  CAMP: { glyph: "⛺", label: "CAMP", cls: "lm-nature" },
  HUT: { glyph: "⌂", label: "HUT", cls: "lm-built" },
  POWERLINE: { glyph: "⚡", label: "POWER LINE", cls: "lm-hazard" },
  TOWER: { glyph: "🗼", label: "TOWER", cls: "lm-built" },
};

function renderStageLandmarks(roadbook) {
  if (!map || !landmarkLayerGroup) return;
  landmarkLayerGroup.clearLayers();
  if (!$("opt-landmarks")?.checked) return;
  const L = window.L;
  for (const lm of roadbook.stage_landmarks || []) {
    if (lm.lat == null || lm.lon == null) continue;
    const meta = LANDMARK_META[lm.kind] || { glyph: "•", label: lm.kind, cls: "lm-built" };
    const icon = L.divIcon({
      className: "",
      html: `<div class="lm-map-dot" title="${escapeHtml(meta.label)}">${meta.glyph}</div>`,
      iconSize: [20, 20],
      iconAnchor: [10, 10],
    });
    const popup =
      `<strong>${escapeHtml(meta.label)}</strong>` +
      (lm.name ? `<br>${escapeHtml(lm.name)}` : "");
    L.marker([lm.lat, lm.lon], { icon }).bindPopup(popup).addTo(landmarkLayerGroup);
  }
}

function switchBasemap(layerName) {
  if (!map || !baseLayers[layerName] || layerName === activeLayerName) return;
  map.removeLayer(baseLayers[activeLayerName]);
  activeLayerName = layerName;
  baseLayers[activeLayerName].addTo(map);
  document.querySelectorAll(".btn-layer[data-layer]").forEach((btn) => {
    btn.classList.toggle("active", btn.dataset.layer === layerName);
  });
}

function buildTulipIcon(tulip, isActive) {
  const cls = ["tulip-marker"];
  if (tulip.kind === "start") cls.push("start");
  else if (tulip.kind === "finish") cls.push("finish");
  else if (tulip.kind === "speed_zone" || tulip.speed_limit_kph != null) cls.push("dz");
  if (isActive) cls.push("active");

  return window.L.divIcon({
    className: "",
    html: `<div class="${cls.join(" ")}">${escapeHtml(tulip.marginal)}</div>`,
    iconSize: [24, 24],
    iconAnchor: [12, 12],
  });
}

function buildVehicleIcon(capDeg) {
  const svg =
    `<svg width="32" height="32" viewBox="0 0 32 32" xmlns="http://www.w3.org/2000/svg">` +
    `<g transform="rotate(${capDeg} 16 16)">` +
    `<polygon points="16,3 26,27 16,21 6,27" fill="#ff1744" stroke="#ffffff" stroke-width="2.2" stroke-linejoin="round"/>` +
    `</g></svg>`;
  return window.L.divIcon({
    className: "vehicle-marker",
    html: svg,
    iconSize: [32, 32],
    iconAnchor: [16, 16],
  });
}

function renderMapOverlay(roadbook) {
  if (!map || !trackLayerGroup) return;
  const L = window.L;
  trackLayerGroup.clearLayers();
  tulipMarkers = [];
  activeTulipMarker = null;
  progressPolyline = null;
  vehicleMarker = null;
  lastProgressKm = -1;

  const track = roadbook.track || [];
  if (!track.length) return;

  // Segment track polyline by surface_kind
  let segCoords = [[track[0].lat, track[0].lon]];
  let segKind = track[0].surface_kind;
  for (let i = 1; i < track.length; i++) {
    const pt = track[i];
    segCoords.push([pt.lat, pt.lon]);
    if (pt.surface_kind !== segKind || i === track.length - 1) {
      L.polyline(segCoords, surfaceStyle(segKind)).addTo(trackLayerGroup);
      segKind = pt.surface_kind;
      segCoords = [[pt.lat, pt.lon]];
    }
  }

  // Highlight real speed zones (DZ -> FZ)
  for (const z of roadbook.speed_zones || []) {
    const zPts = track
      .filter((p) => p.cum_km >= z.start_km && p.cum_km <= z.end_km)
      .map((p) => [p.lat, p.lon]);
    if (zPts.length >= 2) {
      L.polyline(zPts, {
        color: "#f57c00",
        weight: 10,
        opacity: 0.45,
      })
        .bindTooltip(`Speed Zone: ${z.limit_kph} km/h`)
        .addTo(trackLayerGroup);
    }
  }

  // Ridden progress polyline
  progressPolyline = L.polyline([[track[0].lat, track[0].lon]], {
    color: "#00e5ff",
    weight: 4,
    opacity: 0.95,
  }).addTo(trackLayerGroup);

  // Real waypoint circles (only when present in GPX)
  for (const t of roadbook.tulips) {
    if (!t.waypoint) continue;
    const wp = t.waypoint;
    L.circle([wp.lat, wp.lon], {
      radius: wp.open_radius_m,
      color: "#00bcd4",
      weight: 1.5,
      dashArray: "6,5",
      fillOpacity: 0.04,
    }).addTo(trackLayerGroup);
    L.circle([wp.lat, wp.lon], {
      radius: wp.validate_radius_m,
      color: "#2e7d32",
      weight: 2,
      fillOpacity: 0.12,
    })
      .bindTooltip(`${wp.name} (val ${wp.validate_radius_m} m)`)
      .addTo(trackLayerGroup);
  }

  // Tulip markers: lightweight circleMarkers for large stages (>120 tulips)
  useLightweightMarkers = roadbook.tulips.length > 120;
  for (const t of roadbook.tulips) {
    let marker;
    if (useLightweightMarkers) {
      let fill = "#1a2433";
      if (t.kind === "start") fill = "#2e7d32";
      else if (t.kind === "finish") fill = "#d40000";
      else if (t.kind === "speed_zone" || t.speed_limit_kph != null) fill = "#f57c00";
      marker = L.circleMarker([t.lat, t.lon], {
        radius: t.kind === "start" || t.kind === "finish" ? 6 : 4,
        color: "#ffffff",
        weight: 1.2,
        fillColor: fill,
        fillOpacity: 0.9,
      }).addTo(trackLayerGroup);
    } else {
      marker = L.marker([t.lat, t.lon], {
        icon: buildTulipIcon(t, t.index === 0),
      }).addTo(trackLayerGroup);
    }

    const osmParts = [];
    if (t.osm_name) osmParts.push(escapeHtml(t.osm_name));
    if (t.osm_highway) osmParts.push(escapeHtml(t.osm_highway));
    if (t.osm_surface) osmParts.push(escapeHtml(t.osm_surface));
    if (t.osm_tracktype) osmParts.push(escapeHtml(t.osm_tracktype));
    if (t.ele != null) osmParts.push(`${t.ele} m`);

    const popupHtml =
      `<strong>#${escapeHtml(t.marginal)} · ${escapeHtml(t.cum_km_display)} km</strong>` +
      (t.bearing_deg != null ? ` · CAP ${escapeHtml(t.bearing_deg)}` : "") +
      `<br>${escapeHtml((t.annotations || []).join(" · "))}` +
      (osmParts.length ? `<br><small>${osmParts.join(" · ")}</small>` : "");
    marker.bindPopup(popupHtml);

    marker.on("click", () => {
      if (!engine) return;
      engine.seekKm(t.cum_km);
      engine.activeTulipIdx = t.index;
      lastProgressKm = -1;
      updateUI(engine.getSnapshot());
    });
    tulipMarkers.push(marker);
  }

  if (useLightweightMarkers && roadbook.tulips.length) {
    const t0 = roadbook.tulips[0];
    activeTulipMarker = L.marker([t0.lat, t0.lon], {
      icon: buildTulipIcon(t0, true),
      zIndexOffset: 900,
    }).addTo(trackLayerGroup);
  }

  // Vehicle marker
  vehicleMarker = L.marker([track[0].lat, track[0].lon], {
    icon: buildVehicleIcon(Math.round(track[0].bearing_deg || 0) % 360),
    zIndexOffset: 1200,
  }).addTo(trackLayerGroup);

  renderStageLandmarks(roadbook);
  fitTrackBounds(roadbook);
}

function fitTrackBounds(roadbook) {
  if (!map || !roadbook?.stage?.bounds) return;
  const b = roadbook.stage.bounds;
  map.invalidateSize();
  map.fitBounds(
    [
      [b.min_lat, b.min_lon],
      [b.max_lat, b.max_lon],
    ],
    { padding: [28, 28] }
  );
}

function drawElevationProfile(snap) {
  const canvas = $("elev-chart");
  const ctx = canvas.getContext("2d");
  const rect = canvas.getBoundingClientRect();
  if (rect.width > 0 && rect.height > 0) {
    const dpr = window.devicePixelRatio || 1;
    const targetW = Math.round(rect.width * dpr);
    const targetH = Math.round(rect.height * dpr);
    if (canvas.width !== targetW || canvas.height !== targetH) {
      canvas.width = targetW;
      canvas.height = targetH;
    }
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  }

  const w = rect.width || canvas.width;
  const h = rect.height || canvas.height;
  ctx.clearRect(0, 0, w, h);

  if (!engine || !engine.track.length) return;
  const pts = engine.track.filter((p) => p.ele != null);
  if (pts.length < 2) {
    $("elev-meta").textContent = "No elevation data in GPX";
    return;
  }

  const totalKm = Math.max(0.001, engine.stageDistanceKm);
  let minEle = Infinity;
  let maxEle = -Infinity;
  for (const p of pts) {
    if (p.ele < minEle) minEle = p.ele;
    if (p.ele > maxEle) maxEle = p.ele;
  }
  const eleSpan = Math.max(5, maxEle - minEle);
  const padL = 38;
  const padR = 10;
  const padT = 8;
  const padB = 16;
  const plotW = w - padL - padR;
  const plotH = h - padT - padB;

  const toX = (km) => padL + (km / totalKm) * plotW;
  const toY = (ele) => padT + plotH - ((ele - minEle) / eleSpan) * plotH;

  // Area fill
  const isNight = document.documentElement.getAttribute("data-theme") === "night";
  ctx.beginPath();
  ctx.moveTo(toX(pts[0].cum_km), padT + plotH);
  for (const p of pts) ctx.lineTo(toX(p.cum_km), toY(p.ele));
  ctx.lineTo(toX(pts[pts.length - 1].cum_km), padT + plotH);
  ctx.closePath();
  ctx.fillStyle = isNight ? "rgba(79, 163, 255, 0.25)" : "rgba(0, 85, 204, 0.16)";
  ctx.fill();

  // Elevation line
  ctx.beginPath();
  pts.forEach((p, idx) => {
    const x = toX(p.cum_km);
    const y = toY(p.ele);
    if (idx === 0) ctx.moveTo(x, y);
    else ctx.lineTo(x, y);
  });
  ctx.strokeStyle = "#0055cc";
  ctx.lineWidth = 2;
  ctx.stroke();

  // Tulip ticks
  for (const t of engine.tulips) {
    const tx = toX(t.cum_km);
    ctx.strokeStyle =
      t.index === snap.activeTulipIdx ? "#ffb300" : "rgba(120, 130, 145, 0.4)";
    ctx.lineWidth = t.index === snap.activeTulipIdx ? 2 : 1;
    ctx.beginPath();
    ctx.moveTo(tx, padT);
    ctx.lineTo(tx, padT + plotH);
    ctx.stroke();
  }

  // Axis labels
  ctx.fillStyle = isNight ? "#98a4b3" : "#5a6573";
  ctx.font = "10px -apple-system, sans-serif";
  ctx.fillText(`${Math.round(maxEle)}m`, 4, padT + 8);
  ctx.fillText(`${Math.round(minEle)}m`, 4, padT + plotH);
  ctx.fillText("0", padL, h - 4);
  ctx.fillText(`${formatEuropeanKm(totalKm)} km`, w - padR - 46, h - 4);

  // Live vehicle cursor
  const cx = toX(Math.min(totalKm, Math.max(0, snap.trueKm)));
  ctx.strokeStyle = "#ff1744";
  ctx.lineWidth = 2;
  ctx.beginPath();
  ctx.moveTo(cx, padT);
  ctx.lineTo(cx, padT + plotH);
  ctx.stroke();

  if (snap.ele != null) {
    const cy = toY(snap.ele);
    ctx.fillStyle = "#ff1744";
    ctx.beginPath();
    ctx.arc(cx, cy, 4, 0, Math.PI * 2);
    ctx.fill();
    $("elev-meta").textContent =
      `Now ${Math.round(snap.ele)} m · Range ${Math.round(minEle)}–${Math.round(maxEle)} m`;
  } else {
    $("elev-meta").textContent = `Range ${Math.round(minEle)}–${Math.round(maxEle)} m`;
  }
}

function renderRoadbookRows(roadbook) {
  const container = $("rb-rows");
  container.replaceChildren();
  $("rb-stage-name").textContent = roadbook.stage.name;
  const badge = $("rb-osm-badge");
  if (roadbook.stage.osm_available) {
    badge.textContent = "OSM LIVE";
    badge.className = "osm-badge live";
  } else {
    badge.textContent = "GPX ONLY";
    badge.className = "osm-badge gpx-only";
  }
  const jCount = roadbook.tulips.filter((t) => (t.tulip_branches || []).length > 0).length;
  $("rb-stage-meta").textContent =
    `${roadbook.stage.distance_display} km · ${roadbook.tulips.length} tulips · ${jCount} OSM junctions`;

  for (const t of roadbook.tulips) {
    const row = document.createElement("div");
    row.className = "tulip-row";
    row.dataset.index = String(t.index);
    if (t.danger === 3) row.classList.add("danger-3");
    if (t.kind === "speed_zone" || t.speed_limit_kph != null) row.classList.add("speed-zone");

    // Distance box
    const dist = document.createElement("div");
    dist.className = "cell-dist";
    if (t.short_prev_highlight) dist.classList.add("short-prev");

    const top = document.createElement("div");
    top.className = "cell-dist-top";
    const marg = document.createElement("span");
    marg.className = "marginal-badge";
    marg.textContent = String(t.marginal);
    top.appendChild(marg);

    if (t.waypoint) {
      const wp = document.createElement("span");
      wp.className = `wp-badge wp-${t.waypoint.wp_type}`;
      wp.textContent = t.waypoint.wp_type;
      wp.title = `${t.waypoint.name} (open ${t.waypoint.open_radius_m}m / val ${t.waypoint.validate_radius_m}m)`;
      top.appendChild(wp);
    }
    dist.appendChild(top);

    const cum = document.createElement("div");
    cum.className = "cum-band";
    cum.textContent = t.cum_km_display;
    dist.appendChild(cum);

    const rel = document.createElement("div");
    rel.className = "rel-row";
    rel.textContent = t.rel_km_display;
    if (t.short_next_arrow) {
      const arr = document.createElement("span");
      arr.className = "short-arrow";
      arr.textContent = "↓";
      rel.appendChild(arr);
    }
    dist.appendChild(rel);

    // Diagram box (trusted backend-generated SVG)
    const diag = document.createElement("div");
    diag.className = "cell-diag";
    diag.innerHTML = t.svg;

    // Description box (XSS-safe textContent)
    const desc = document.createElement("div");
    desc.className = "cell-desc";
    const main = document.createElement("div");
    main.className = "desc-main";
    if (t.bearing_deg != null) {
      const cap = document.createElement("div");
      cap.className = "desc-cap";
      cap.textContent = String(t.bearing_deg);
      main.appendChild(cap);
    }
    for (const note of t.annotations) {
      const n = document.createElement("div");
      n.className = "desc-note";
      n.textContent = note;
      main.appendChild(n);
    }
    if (t.speed_limit_kph != null) {
      const spd = document.createElement("div");
      spd.className = "desc-speed";
      spd.textContent = `${t.speed_limit_kph} km/h`;
      main.appendChild(spd);
    }
    desc.appendChild(main);

    // Landmark directional hint chips (XSS-safe textContent)
    if ((t.landmarks || []).length > 0) {
      const lmWrap = document.createElement("div");
      lmWrap.className = "desc-landmarks";
      for (const lm of t.landmarks) {
        const meta = LANDMARK_META[lm.kind] || { glyph: "•", label: lm.kind, cls: "lm-built" };
        const chip = document.createElement("span");
        chip.className = `lm-chip ${meta.cls}`;
        const sideTxt = lm.side === "ON" ? "" : ` ${lm.side}`;
        const distTxt = lm.dist_m > 0 ? ` · ${Math.round(lm.dist_m)}m` : "";
        const nameTxt = lm.name ? ` (${lm.name})` : "";
        chip.textContent = `${meta.glyph} ${meta.label}${sideTxt}${distTxt}${nameTxt}`;
        lmWrap.appendChild(chip);
      }
      desc.appendChild(lmWrap);
    }

    // Real OSM / terrain audit footer line
    const auditParts = [];
    if (t.osm_name) auditParts.push(t.osm_name);
    if (t.osm_highway) auditParts.push(t.osm_highway);
    if (t.osm_surface) auditParts.push(t.osm_surface);
    if (t.osm_tracktype) auditParts.push(t.osm_tracktype);
    if ((t.tulip_branches || []).length > 0) {
      auditParts.push(`${t.tulip_branches.length}-way jct`);
    }
    if (t.ele != null) auditParts.push(`${t.ele} m`);
    if (auditParts.length) {
      const audit = document.createElement("div");
      audit.className = "desc-audit";
      audit.textContent = auditParts.join(" · ");
      desc.appendChild(audit);
    }

    row.appendChild(dist);
    row.appendChild(diag);
    row.appendChild(desc);
    row.addEventListener("click", () => {
      if (!engine) return;
      engine.seekKm(t.cum_km);
      engine.activeTulipIdx = t.index;
      if (map) {
        map.panTo([t.lat, t.lon], { animate: true });
        const m = tulipMarkers[t.index];
        if (m) m.openPopup();
      }
      updateUI(engine.getSnapshot());
    });
    container.appendChild(row);
  }
  lastRenderedTulipIdx = -1;
}

function updateAutoScrollButton() {
  const btn = $("btn-auto-scroll");
  if (!engine) return;
  btn.textContent = `AUTO-SCROLL: ${engine.autoScroll ? "ON" : "OFF"}`;
  btn.classList.toggle("active", engine.autoScroll);
}

function updateUI(snap) {
  // Compass
  $("cap-value").textContent = String(snap.capDeg).padStart(3, "0");
  $("compass-ring").setAttribute("transform", `rotate(${-snap.capDeg} 60 60)`);

  // Open WP repeater
  const wpGroup = $("wp-arrow-group");
  const wpRep = $("wp-repeater");
  if (snap.openWaypoint) {
    wpGroup.classList.remove("hidden");
    wpGroup.setAttribute(
      "transform",
      `rotate(${snap.openWaypoint.relArrowDeg.toFixed(1)} 60 60)`
    );
    wpRep.classList.remove("hidden");
    $("wp-rep-name").textContent = snap.openWaypoint.name;
    $("wp-rep-dist").textContent = `${Math.round(snap.openWaypoint.distM)} m`;
  } else {
    wpGroup.classList.add("hidden");
    wpRep.classList.add("hidden");
  }

  // Tripmeter
  $("odo-value").textContent = formatEuropeanKm(snap.odoKm);
  $("partial-value").textContent = formatEuropeanKm(snap.partialKm);

  // Speed, DZ radar, elevation & timers
  $("speed-value").textContent = String(Math.round(snap.speedKph));
  $("ele-value").textContent = snap.ele != null ? `${Math.round(snap.ele)} m` : "—";

  const dzSign = $("dz-sign");
  if (snap.activeSpeedZone) {
    dzSign.classList.remove("hidden");
    $("dz-limit").textContent = String(snap.activeSpeedZone.limitKph);
    dzSign.classList.toggle("approaching", snap.activeSpeedZone.approaching);
    dzSign.classList.toggle("overspeed", snap.activeSpeedZone.overspeed);
  } else {
    dzSign.classList.add("hidden");
    dzSign.classList.remove("approaching", "overspeed");
  }

  $("stage-time").textContent = formatTimeMMSS(snap.elapsedSec);
  $("penalty-time").textContent = `+${formatTimeMMSS(snap.penaltySec)}`;

  // Play button state
  const playBtn = $("btn-play");
  playBtn.textContent = snap.running ? "❚❚ Pause" : "▶ Play";
  playBtn.classList.toggle("running", snap.running);

  // Scrubber
  if (engine && !isScrubbing) {
    const total = Math.max(0.0001, engine.stageDistanceKm);
    const pct = Math.min(1000, Math.max(0, Math.round((snap.trueKm / total) * 1000)));
    $("ctrl-scrub").value = String(pct);
  }
  if (engine) {
    $("lbl-scrub").textContent =
      `${formatEuropeanKm(snap.trueKm)} / ${formatEuropeanKm(engine.stageDistanceKm)} km`;
  }

  // Map live vehicle & progress line (throttled for 2000+ pt tracks)
  if (map && vehicleMarker) {
    vehicleMarker.setLatLng([snap.lat, snap.lon]);
    vehicleMarker.setIcon(buildVehicleIcon(snap.capDeg));
    if (progressPolyline && engine && Math.abs(snap.trueKm - lastProgressKm) >= 0.03) {
      const ridden = engine.track
        .filter((p) => p.cum_km <= snap.trueKm)
        .map((p) => [p.lat, p.lon]);
      ridden.push([snap.lat, snap.lon]);
      progressPolyline.setLatLngs(ridden);
      lastProgressKm = snap.trueKm;
    }
    const now = performance.now();
    if ($("opt-follow").checked && now - lastFollowMs > 250) {
      map.panTo([snap.lat, snap.lon], { animate: true, duration: 0.25 });
      lastFollowMs = now;
    }
  }

  // Active tulip highlight & auto-scroll
  if (snap.activeTulipIdx !== lastRenderedTulipIdx) {
    const prev = document.querySelector(".tulip-row.active");
    if (prev) prev.classList.remove("active");
    const curr = document.querySelector(`.tulip-row[data-index="${snap.activeTulipIdx}"]`);
    if (curr) {
      curr.classList.add("active");
      curr.scrollIntoView({ behavior: "smooth", block: "center" });
    }
    if (engine && tulipMarkers.length) {
      const newT = engine.tulips[snap.activeTulipIdx];
      if (useLightweightMarkers && activeTulipMarker && newT) {
        activeTulipMarker.setLatLng([newT.lat, newT.lon]);
        activeTulipMarker.setIcon(buildTulipIcon(newT, true));
      } else {
        if (lastRenderedTulipIdx >= 0 && tulipMarkers[lastRenderedTulipIdx]) {
          const oldT = engine.tulips[lastRenderedTulipIdx];
          if (oldT) tulipMarkers[lastRenderedTulipIdx].setIcon(buildTulipIcon(oldT, false));
        }
        if (newT && tulipMarkers[snap.activeTulipIdx]) {
          tulipMarkers[snap.activeTulipIdx].setIcon(buildTulipIcon(newT, true));
        }
      }
    }
    lastRenderedTulipIdx = snap.activeTulipIdx;
  }

  drawElevationProfile(snap);
}

function populateStageSelector(data) {
  const sel = $("ctrl-stage");
  const stages = data.available_stages || [];
  sel.replaceChildren();
  if (stages.length <= 1) {
    sel.classList.add("hidden");
    return;
  }
  for (const s of stages) {
    const opt = document.createElement("option");
    opt.value = String(s.index);
    opt.textContent = `${s.name} (${formatEuropeanKm(s.distance_km)} km)`;
    if (s.index === data.stage.index) opt.selected = true;
    sel.appendChild(opt);
  }
  sel.classList.remove("hidden");
}

function loadRoadbookData(data) {
  currentStageIndex = data.stage.index || 1;
  populateStageSelector(data);
  engine = new RallySimEngine(data);
  engine.setTargetSpeed($("ctrl-speed").value);
  engine.setTimeScale($("ctrl-scale").value);
  engine.setMode($("ctrl-mode").value);
  engine.setDriftPct($("ctrl-drift").value);
  renderRoadbookRows(data);
  renderMapOverlay(data);
  updateAutoScrollButton();
  // Automatically start the simulated ride so roadbook & map progress together
  engine.play();
  updateUI(engine.getSnapshot());
}

async function fetchRoadbook() {
  const useOsm = $("opt-osm").checked ? "1" : "0";
  const stageParam = `stage=${currentStageIndex}`;
  showBanner("Loading real GPX & OSM terrain features…");
  try {
    let resp;
    if (uploadedGpxXml) {
      resp = await fetch(`/api/generate?use_osm=${useOsm}&auto_zones=0&${stageParam}`, {
        method: "POST",
        headers: { "Content-Type": "application/gpx+xml" },
        body: uploadedGpxXml,
      });
    } else {
      resp = await fetch(`/api/roadbook?use_osm=${useOsm}&auto_zones=0&${stageParam}`);
    }
    const payload = await resp.json();
    if (!resp.ok) {
      showBanner(payload.error || `Request failed (${resp.status})`);
      return;
    }
    showBanner("");
    loadRoadbookData(payload);
  } catch (err) {
    showBanner(`Failed to load roadbook: ${err.message}`);
  }
}

function bindHoldButton(id, onDown, onUp) {
  const btn = $(id);
  btn.addEventListener("pointerdown", () => onDown());
  btn.addEventListener("pointerup", () => onUp());
  btn.addEventListener("pointerleave", () => onUp());
  btn.addEventListener("pointercancel", () => onUp());
}

function wireControls() {
  $("btn-reload").addEventListener("click", fetchRoadbook);
  $("opt-osm").addEventListener("change", fetchRoadbook);
  $("ctrl-stage").addEventListener("change", (e) => {
    currentStageIndex = Number(e.target.value) || 1;
    fetchRoadbook();
  });

  $("gpx-upload").addEventListener("change", async (e) => {
    const file = e.target.files?.[0];
    if (!file) return;
    currentStageIndex = 1;
    uploadedGpxXml = await file.text();
    await fetchRoadbook();
  });

  $("btn-play").addEventListener("click", () => {
    if (!engine) return;
    if (engine.running) engine.pause();
    else {
      if (engine.stageState === "FINISHED") engine.reset();
      engine.play();
    }
    updateUI(engine.getSnapshot());
  });

  $("btn-reset").addEventListener("click", () => {
    if (!engine) return;
    lastProgressKm = -1;
    engine.reset();
    updateUI(engine.getSnapshot());
  });

  const scrub = $("ctrl-scrub");
  scrub.addEventListener("pointerdown", () => { isScrubbing = true; });
  scrub.addEventListener("pointerup", () => { isScrubbing = false; });
  scrub.addEventListener("input", (e) => {
    if (!engine) return;
    const km = (Number(e.target.value) / 1000) * engine.stageDistanceKm;
    lastProgressKm = -1;
    engine.seekKm(km);
    updateUI(engine.getSnapshot());
  });

  $("elev-chart").addEventListener("click", (e) => {
    if (!engine) return;
    const rect = e.target.getBoundingClientRect();
    const padL = 38;
    const padR = 10;
    const plotW = Math.max(1, rect.width - padL - padR);
    const frac = Math.min(1, Math.max(0, (e.clientX - rect.left - padL) / plotW));
    engine.seekKm(frac * engine.stageDistanceKm);
    updateUI(engine.getSnapshot());
  });

  $("ctrl-speed").addEventListener("input", (e) => {
    $("lbl-speed").textContent = e.target.value;
    if (engine) engine.setTargetSpeed(e.target.value);
  });

  $("ctrl-scale").addEventListener("change", (e) => {
    if (engine) engine.setTimeScale(e.target.value);
  });

  $("ctrl-mode").addEventListener("change", (e) => {
    if (!engine) return;
    engine.setMode(e.target.value);
    $("steer-pad").classList.toggle("hidden", e.target.value !== "steer");
  });

  $("ctrl-drift").addEventListener("input", (e) => {
    $("lbl-drift").textContent = `${e.target.value}%`;
    if (engine) engine.setDriftPct(e.target.value);
  });

  $("btn-odo-minus").addEventListener("click", () => {
    if (!engine) return;
    engine.adjustOdo(-0.01);
    updateUI(engine.getSnapshot());
  });
  $("btn-odo-plus").addEventListener("click", () => {
    if (!engine) return;
    engine.adjustOdo(0.01);
    updateUI(engine.getSnapshot());
  });
  $("btn-odo-snap").addEventListener("click", () => {
    if (!engine) return;
    engine.snapOdoToActiveTulip();
    updateUI(engine.getSnapshot());
  });
  $("btn-partial-reset").addEventListener("click", () => {
    if (!engine) return;
    engine.resetPartial();
    updateUI(engine.getSnapshot());
  });

  $("btn-tulip-prev").addEventListener("click", () => {
    if (!engine) return;
    engine.setAutoScroll(false);
    engine.scrollTulip(-1);
    updateAutoScrollButton();
    updateUI(engine.getSnapshot());
  });
  $("btn-tulip-next").addEventListener("click", () => {
    if (!engine) return;
    engine.setAutoScroll(false);
    engine.scrollTulip(1);
    updateAutoScrollButton();
    updateUI(engine.getSnapshot());
  });
  $("btn-auto-scroll").addEventListener("click", () => {
    if (!engine) return;
    engine.setAutoScroll(!engine.autoScroll);
    updateAutoScrollButton();
  });

  document.querySelectorAll(".btn-layer[data-layer]").forEach((btn) => {
    btn.addEventListener("click", () => switchBasemap(btn.dataset.layer));
  });
  $("btn-fit").addEventListener("click", () => {
    if (engine) fitTrackBounds(engine.roadbook);
  });
  $("opt-landmarks").addEventListener("change", () => {
    if (engine) renderStageLandmarks(engine.roadbook);
  });

  $("btn-theme").addEventListener("click", (e) => {
    const html = document.documentElement;
    const next = html.getAttribute("data-theme") === "night" ? "day" : "night";
    html.setAttribute("data-theme", next);
    e.target.textContent = next === "night" ? "Day" : "Night";
    if (engine) drawElevationProfile(engine.getSnapshot());
  });

  $("btn-mute").addEventListener("click", (e) => {
    muted = !muted;
    e.target.textContent = muted ? "🔇" : "🔊";
  });

  bindHoldButton(
    "btn-steer-left",
    () => { if (engine) engine.steerInput = -1; },
    () => { if (engine) engine.steerInput = 0; }
  );
  bindHoldButton(
    "btn-steer-right",
    () => { if (engine) engine.steerInput = 1; },
    () => { if (engine) engine.steerInput = 0; }
  );
  bindHoldButton(
    "btn-throttle-up",
    () => { if (engine) engine.throttleInput = 1; },
    () => { if (engine) engine.throttleInput = 0; }
  );
  bindHoldButton(
    "btn-throttle-down",
    () => { if (engine) engine.throttleInput = -1; },
    () => { if (engine) engine.throttleInput = 0; }
  );

  window.addEventListener("resize", () => {
    if (map) map.invalidateSize();
    if (engine) drawElevationProfile(engine.getSnapshot());
  });

  window.addEventListener("keydown", (e) => {
    if (!engine || e.target.tagName === "INPUT" || e.target.tagName === "SELECT") return;
    if (e.code === "Space") {
      e.preventDefault();
      if (engine.running) engine.pause();
      else engine.play();
      updateUI(engine.getSnapshot());
    } else if (e.key === "ArrowUp" || e.key.toLowerCase() === "k") {
      engine.setAutoScroll(false);
      engine.scrollTulip(-1);
      updateAutoScrollButton();
      updateUI(engine.getSnapshot());
    } else if (e.key === "ArrowDown" || e.key.toLowerCase() === "j") {
      engine.setAutoScroll(false);
      engine.scrollTulip(1);
      updateAutoScrollButton();
      updateUI(engine.getSnapshot());
    } else if (e.key === "[") {
      engine.adjustOdo(-0.01);
      updateUI(engine.getSnapshot());
    } else if (e.key === "]") {
      engine.adjustOdo(0.01);
      updateUI(engine.getSnapshot());
    } else if (e.key.toLowerCase() === "r") {
      engine.resetPartial();
      updateUI(engine.getSnapshot());
    } else if (engine.mode === "steer") {
      if (e.key.toLowerCase() === "a") engine.steerInput = -1;
      if (e.key.toLowerCase() === "d") engine.steerInput = 1;
      if (e.key.toLowerCase() === "w") engine.throttleInput = 1;
      if (e.key.toLowerCase() === "s") engine.throttleInput = -1;
    }
  });
  window.addEventListener("keyup", (e) => {
    if (!engine) return;
    const k = e.key.toLowerCase();
    if (k === "a" || k === "d") engine.steerInput = 0;
    if (k === "w" || k === "s") engine.throttleInput = 0;
  });
}

function loop(nowMs) {
  if (!lastFrameMs) lastFrameMs = nowMs;
  const dtSec = (nowMs - lastFrameMs) / 1000;
  lastFrameMs = nowMs;

  if (engine && engine.running) {
    const snap = engine.tick(dtSec);
    for (const a of engine.drainAudioEvents()) playChime(a);
    updateUI(snap);
  }
  requestAnimationFrame(loop);
}

initMap();
wireControls();
fetchRoadbook();
requestAnimationFrame(loop);
