/**
 * Pure FIM rally simulation engine (zero DOM dependencies).
 * Designed to be unit-tested in Node.js and ported 1:1 to Kotlin/Android Auto.
 */

const EARTH_RADIUS_M = 6371008.8;
const DEG_TO_RAD = Math.PI / 180;
const RAD_TO_DEG = 180 / Math.PI;

export function haversineMeters(lat1, lon1, lat2, lon2) {
  const phi1 = lat1 * DEG_TO_RAD;
  const phi2 = lat2 * DEG_TO_RAD;
  const dPhi = (lat2 - lat1) * DEG_TO_RAD;
  const dLam = (lon2 - lon1) * DEG_TO_RAD;
  const sinPhi = Math.sin(dPhi / 2);
  const sinLam = Math.sin(dLam / 2);
  let a = sinPhi * sinPhi + Math.cos(phi1) * Math.cos(phi2) * sinLam * sinLam;
  a = Math.min(1, Math.max(0, a));
  return 2 * EARTH_RADIUS_M * Math.asin(Math.sqrt(a));
}

export function bearingDeg(lat1, lon1, lat2, lon2) {
  const phi1 = lat1 * DEG_TO_RAD;
  const phi2 = lat2 * DEG_TO_RAD;
  const dLam = (lon2 - lon1) * DEG_TO_RAD;
  const y = Math.sin(dLam) * Math.cos(phi2);
  const x =
    Math.cos(phi1) * Math.sin(phi2) -
    Math.sin(phi1) * Math.cos(phi2) * Math.cos(dLam);
  return (Math.atan2(y, x) * RAD_TO_DEG + 360) % 360;
}

export function headingDeltaDeg(bIn, bOut) {
  let d = ((bOut - bIn + 180) % 360 + 360) % 360 - 180;
  if (d === -180) d = 180;
  return d;
}

export function destinationPoint(lat, lon, brgDeg, distMeters) {
  const ang = distMeters / EARTH_RADIUS_M;
  const theta = brgDeg * DEG_TO_RAD;
  const phi1 = lat * DEG_TO_RAD;
  const lam1 = lon * DEG_TO_RAD;

  const sinPhi2 =
    Math.sin(phi1) * Math.cos(ang) +
    Math.cos(phi1) * Math.sin(ang) * Math.cos(theta);
  const phi2 = Math.asin(Math.min(1, Math.max(-1, sinPhi2)));
  const y = Math.sin(theta) * Math.sin(ang) * Math.cos(phi1);
  const x = Math.cos(ang) - Math.sin(phi1) * Math.sin(phi2);
  const lam2 = lam1 + Math.atan2(y, x);
  return {
    lat: phi2 * RAD_TO_DEG,
    lon: (((lam2 * RAD_TO_DEG + 540) % 360) - 180),
  };
}

export function formatEuropeanKm(km) {
  const val = Number.isFinite(km) ? Math.max(0, km) : 0;
  return val.toFixed(2).replace(".", ",");
}

export function formatTimeMMSS(totalSec) {
  const s = Math.max(0, Math.floor(totalSec));
  const mins = Math.floor(s / 60);
  const secs = s % 60;
  return `${String(mins).padStart(2, "0")}:${String(secs).padStart(2, "0")}`;
}

export class RallySimEngine {
  constructor(roadbook) {
    this.roadbook = roadbook;
    this.track = roadbook?.track ?? [];
    this.tulips = roadbook?.tulips ?? [];
    this.speedZones = roadbook?.speed_zones ?? [];
    this.stageDistanceKm = roadbook?.stage?.distance_km ?? (
      this.track.length ? this.track[this.track.length - 1].cum_km : 0
    );

    this.mode = "replay"; // "replay" | "steer"
    this.autoScroll = true;
    this.timeScale = 1;
    this.driftPct = 0;
    this.targetSpeedKph = 50;
    this.steerInput = 0; // -1..+1
    this.throttleInput = 0; // -1..+1

    this.reset();
  }

  reset() {
    const startPt = this.track[0] ?? {
      lat: 0,
      lon: 0,
      ele: null,
      cum_km: 0,
      bearing_deg: 0,
    };

    this.lat = startPt.lat;
    this.lon = startPt.lon;
    this.ele = startPt.ele ?? null;
    this.trueKm = 0;
    this.odoKm = 0;
    this.odoCalibrationKm = 0;
    this.partialKm = 0;
    this.speedKph = this.targetSpeedKph;
    this.capDeg = Math.round(startPt.bearing_deg ?? 0) % 360;
    this.running = false;
    this.stageState = "READY"; // "READY" | "RUNNING" | "FINISHED"
    this.elapsedSec = 0;
    this.penaltySec = 0;
    this.activeTulipIdx = 0;

    this._overspeedAccumSec = 0;
    this._dzApproached = new Set();
    this._dzEntered = new Set();
    this._fzExited = new Set();

    this.waypoints = this.tulips
      .filter((t) => t.waypoint != null)
      .map((t) => ({
        tulipIndex: t.index,
        cumKm: t.cum_km,
        name: t.waypoint.name,
        number: t.waypoint.number,
        wpType: t.waypoint.wp_type,
        lat: t.waypoint.lat,
        lon: t.waypoint.lon,
        openRadiusM: t.waypoint.open_radius_m ?? 800,
        validateRadiusM: t.waypoint.validate_radius_m ?? 200,
        status: "LOCKED", // "LOCKED" | "OPEN" | "VALIDATED" | "MISSED"
        distM: haversineMeters(this.lat, this.lon, t.waypoint.lat, t.waypoint.lon),
        bearingDeg: 0,
        relArrowDeg: 0,
        minDistM: Infinity,
      }));

    this.activeSpeedZone = null;
    this.events = [];
    this.trail = [[this.lat, this.lon]];
    this._lastTrailKm = 0;
    this._pendingAudio = [];

    this._updateWaypointMetrics();
    this._updateSpeedZoneState(0);
  }

  _emitEvent(kind, message, audio = null) {
    this.events.unshift({
      timeSec: this.elapsedSec,
      kind,
      message,
    });
    if (this.events.length > 16) this.events.length = 16;
    if (audio) this._pendingAudio.push(audio);
  }

  drainAudioEvents() {
    const out = this._pendingAudio;
    this._pendingAudio = [];
    return out;
  }

  play() {
    if (this.stageState === "FINISHED") return;
    this.running = true;
    if (this.stageState === "READY") {
      this.stageState = "RUNNING";
      this._emitEvent("stage", "DSS — Stage started");
    }
  }

  pause() {
    this.running = false;
  }

  setMode(mode) {
    this.mode = mode === "steer" ? "steer" : "replay";
  }

  setTargetSpeed(kph) {
    this.targetSpeedKph = Math.max(0, Math.min(180, Number(kph) || 0));
    if (this.mode === "replay") {
      this.speedKph = this.targetSpeedKph;
    }
  }

  setTimeScale(scale) {
    const s = Number(scale);
    if (Number.isFinite(s) && s > 0) this.timeScale = s;
  }

  setDriftPct(pct) {
    const v = Number(pct);
    if (Number.isFinite(v)) this.driftPct = Math.max(-10, Math.min(10, v));
  }

  setAutoScroll(enabled) {
    this.autoScroll = Boolean(enabled);
  }

  adjustOdo(deltaKm) {
    this.odoCalibrationKm += deltaKm;
    this.odoKm = Math.max(0, this.odoKm + deltaKm);
    this._syncActiveTulip();
  }

  snapOdoToActiveTulip() {
    const t = this.tulips[this.activeTulipIdx];
    if (!t) return;
    const delta = t.cum_km - this.odoKm;
    this.odoCalibrationKm += delta;
    this.odoKm = t.cum_km;
    this._emitEvent("odo", `ODO snapped to ${formatEuropeanKm(t.cum_km)}`);
  }

  resetPartial() {
    this.partialKm = 0;
  }

  scrollTulip(delta) {
    if (!this.tulips.length) return;
    this.activeTulipIdx = Math.max(
      0,
      Math.min(this.tulips.length - 1, this.activeTulipIdx + delta)
    );
  }

  seekKm(km) {
    if (!this.track.length) return;
    const clamped = Math.max(0, Math.min(this.stageDistanceKm, km));
    const sample = this._sampleTrack(clamped);
    this.trueKm = clamped;
    this.lat = sample.lat;
    this.lon = sample.lon;
    this.ele = sample.ele;
    this.capDeg = Math.round(sample.bearingDeg) % 360;
    this.odoKm = Math.max(0, clamped * (1 + this.driftPct / 100) + this.odoCalibrationKm);
    this.partialKm = 0;
    this._syncActiveTulip();
    this._updateWaypointMetrics();
    this._updateSpeedZoneState(0);
  }

  _sampleTrack(km) {
    const pts = this.track;
    if (!pts.length) {
      return { lat: 0, lon: 0, ele: null, bearingDeg: 0 };
    }
    if (km <= pts[0].cum_km) {
      return {
        lat: pts[0].lat,
        lon: pts[0].lon,
        ele: pts[0].ele ?? null,
        bearingDeg: pts[0].bearing_deg ?? 0,
      };
    }
    const last = pts[pts.length - 1];
    if (km >= last.cum_km) {
      return {
        lat: last.lat,
        lon: last.lon,
        ele: last.ele ?? null,
        bearingDeg: last.bearing_deg ?? 0,
      };
    }
    // Binary search for segment [i, i+1] containing km
    let lo = 0;
    let hi = pts.length - 1;
    while (lo + 1 < hi) {
      const mid = (lo + hi) >> 1;
      if (pts[mid].cum_km <= km) lo = mid;
      else hi = mid;
    }
    const a = pts[lo];
    const b = pts[hi];
    const span = b.cum_km - a.cum_km;
    const frac = span > 0 ? (km - a.cum_km) / span : 0;
    const lat = a.lat + (b.lat - a.lat) * frac;
    const lon = a.lon + (b.lon - a.lon) * frac;
    const ele =
      a.ele != null && b.ele != null ? a.ele + (b.ele - a.ele) * frac : a.ele ?? b.ele ?? null;
    const brg = span > 0 ? bearingDeg(a.lat, a.lon, b.lat, b.lon) : (a.bearing_deg ?? 0);
    return { lat, lon, ele, bearingDeg: brg };
  }

  _syncActiveTulip() {
    if (!this.tulips.length) return;
    if (this.stageState === "FINISHED") {
      this.activeTulipIdx = this.tulips.length - 1;
      return;
    }
    const refKm = this.odoKm + 0.015;
    let idx = 0;
    for (let i = 0; i < this.tulips.length; i++) {
      if (this.tulips[i].cum_km <= refKm) idx = i;
      else break;
    }
    this.activeTulipIdx = idx;
  }

  _updateWaypointMetrics() {
    for (const wp of this.waypoints) {
      const dist = haversineMeters(this.lat, this.lon, wp.lat, wp.lon);
      const brg = bearingDeg(this.lat, this.lon, wp.lat, wp.lon);
      wp.distM = dist;
      wp.bearingDeg = Math.round(brg) % 360;
      wp.relArrowDeg = headingDeltaDeg(this.capDeg, brg);
      if (dist < wp.minDistM) wp.minDistM = dist;

      if (wp.status === "LOCKED" || wp.status === "OPEN") {
        if (dist <= wp.validateRadiusM) {
          wp.status = "VALIDATED";
          this._emitEvent("wp_ok", `${wp.name} VALIDATED`, "wp_validated");
          continue;
        }
        if (wp.status === "LOCKED" && dist <= wp.openRadiusM) {
          wp.status = "OPEN";
          this._emitEvent("wp_open", `${wp.name} OPEN (${Math.round(dist)} m)`, "wp_open");
        }
      }

      // Mark missed if progressed well past WP while moving away, or at finish
      const pastKm = this.trueKm - wp.cumKm;
      const movedAway = dist > wp.validateRadiusM && dist > wp.minDistM + 100;
      if (
        (wp.status === "LOCKED" || wp.status === "OPEN") &&
        ((pastKm > 0.35 && movedAway) || this.stageState === "FINISHED")
      ) {
        const pen = wp.wpType === "S" ? 1800 : 900;
        wp.status = "MISSED";
        this.penaltySec += pen;
        this._emitEvent(
          "wp_miss",
          `${wp.name} MISSED (+${formatTimeMMSS(pen)})`,
          "overspeed"
        );
      }
    }
  }

  _updateSpeedZoneState(scaledDtSec) {
    let best = null;
    for (let i = 0; i < this.speedZones.length; i++) {
      const z = this.speedZones[i];
      const distToStartM = (z.start_km - this.trueKm) * 1000;
      const distToEndM = (z.end_km - this.trueKm) * 1000;

      if (this.trueKm >= z.start_km && this.trueKm <= z.end_km) {
        const overspeed = this.speedKph > z.limit_kph + 1;
        if (!this._dzEntered.has(i)) {
          this._dzEntered.add(i);
          this._emitEvent("dz", `DZ ${z.limit_kph} — Speed Zone active`, "wp_open");
        }
        if (overspeed && scaledDtSec > 0) {
          this._overspeedAccumSec += scaledDtSec;
          if (this._overspeedAccumSec >= 2.0) {
            this._overspeedAccumSec -= 2.0;
            this.penaltySec += 10;
            this._emitEvent(
              "overspeed",
              `DZ ${z.limit_kph} OVERSPEED (+00:10)`,
              "overspeed"
            );
          }
        } else if (!overspeed) {
          this._overspeedAccumSec = 0;
        }
        best = {
          limitKph: z.limit_kph,
          approaching: false,
          inZone: true,
          overspeed,
          distToStartM: 0,
          distToEndM: Math.max(0, distToEndM),
        };
        break;
      }

      if (distToEndM < 0 && this._dzEntered.has(i) && !this._fzExited.has(i)) {
        this._fzExited.add(i);
        this._overspeedAccumSec = 0;
        this._emitEvent("fz", "FZ — End of Speed Zone");
      }

      if (distToStartM > 0 && distToStartM <= 150) {
        if (!this._dzApproached.has(i)) {
          this._dzApproached.add(i);
          this._emitEvent("dz_warn", `Approaching DZ ${z.limit_kph} (${Math.round(distToStartM)} m)`);
        }
        best = {
          limitKph: z.limit_kph,
          approaching: true,
          inZone: false,
          overspeed: false,
          distToStartM,
          distToEndM,
        };
        break;
      }
    }
    this.activeSpeedZone = best;
  }

  tick(dtSec) {
    if (!this.running || this.stageState === "FINISHED" || dtSec <= 0) {
      return this.getSnapshot();
    }
    const clampedDt = Math.min(dtSec, 0.5);
    const scaledDt = clampedDt * this.timeScale;
    this.elapsedSec += scaledDt;

    let dsKm = 0;
    if (this.mode === "replay") {
      this.speedKph = this.targetSpeedKph;
      dsKm = (this.speedKph / 3600) * scaledDt;
      this.trueKm = Math.min(this.stageDistanceKm, this.trueKm + dsKm);
      const sample = this._sampleTrack(this.trueKm);
      this.lat = sample.lat;
      this.lon = sample.lon;
      this.ele = sample.ele;
      this.capDeg = Math.round(sample.bearingDeg) % 360;

      if (this.trueKm >= this.stageDistanceKm && this.stageDistanceKm > 0) {
        this.stageState = "FINISHED";
        this.running = false;
        this._emitEvent("stage", "ASS — Stage finished", "wp_validated");
      }
    } else {
      // Free-steer mode
      if (this.throttleInput !== 0) {
        this.speedKph = Math.max(
          0,
          Math.min(160, this.speedKph + this.throttleInput * 28 * clampedDt)
        );
      }
      if (this.steerInput !== 0) {
        const turnRateDegPerSec = 55;
        this.capDeg =
          ((this.capDeg + this.steerInput * turnRateDegPerSec * clampedDt) % 360 + 360) % 360;
      }
      dsKm = (this.speedKph / 3600) * scaledDt;
      const moved = destinationPoint(this.lat, this.lon, this.capDeg, dsKm * 1000);
      this.lat = moved.lat;
      this.lon = moved.lon;
      this.trueKm += dsKm;
    }

    const driftedDs = dsKm * (1 + this.driftPct / 100);
    this.odoKm = Math.max(0, this.odoKm + driftedDs);
    this.partialKm = Math.max(0, this.partialKm + driftedDs);

    if (this.trueKm - this._lastTrailKm >= 0.015) {
      this.trail.push([this.lat, this.lon]);
      if (this.trail.length > 600) this.trail.shift();
      this._lastTrailKm = this.trueKm;
    }

    if (this.autoScroll) this._syncActiveTulip();
    this._updateWaypointMetrics();
    this._updateSpeedZoneState(scaledDt);

    return this.getSnapshot();
  }

  getActiveOpenWaypoint() {
    let best = null;
    for (const wp of this.waypoints) {
      if (wp.status === "OPEN") {
        if (!best || wp.distM < best.distM) best = wp;
      }
    }
    return best;
  }

  getSnapshot() {
    return {
      lat: this.lat,
      lon: this.lon,
      ele: this.ele,
      trueKm: this.trueKm,
      odoKm: this.odoKm,
      partialKm: this.partialKm,
      speedKph: this.speedKph,
      capDeg: Math.round(this.capDeg) % 360,
      mode: this.mode,
      running: this.running,
      stageState: this.stageState,
      elapsedSec: this.elapsedSec,
      penaltySec: this.penaltySec,
      activeTulipIdx: this.activeTulipIdx,
      autoScroll: this.autoScroll,
      activeSpeedZone: this.activeSpeedZone,
      openWaypoint: this.getActiveOpenWaypoint(),
      waypoints: this.waypoints,
      events: this.events,
    };
  }
}
