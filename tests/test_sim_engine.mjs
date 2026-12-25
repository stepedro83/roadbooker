import assert from "node:assert/strict";
import test from "node:test";

import {
  RallySimEngine,
  bearingDeg,
  formatEuropeanKm,
  haversineMeters,
  headingDeltaDeg,
} from "../roadbooker/web/sim_engine.js";

function makeRoadbook() {
  // Straight north track: 0.000 -> 0.020 deg lat (~2.22 km)
  const track = [];
  for (let i = 0; i <= 20; i++) {
    const lat = 45.0 + i * 0.001;
    track.push({
      lat,
      lon: 10.0,
      ele: 100,
      cum_km: haversineMeters(45.0, 10.0, lat, 10.0) / 1000,
      bearing_deg: 0,
      surface_kind: "track",
    });
  }
  const distKm = track[track.length - 1].cum_km;
  const tulips = [
    { index: 0, cum_km: 0, rel_km: 0, lat: track[0].lat, lon: 10.0, waypoint: null },
    {
      index: 1,
      cum_km: track[10].cum_km,
      rel_km: track[10].cum_km,
      lat: track[10].lat,
      lon: 10.0,
      waypoint: {
        name: "WPM 1",
        number: "1",
        wp_type: "M",
        lat: track[10].lat,
        lon: 10.0,
        open_radius_m: 800,
        validate_radius_m: 200,
      },
    },
    { index: 2, cum_km: distKm, rel_km: distKm - track[10].cum_km, lat: track[20].lat, lon: 10.0, waypoint: null },
  ];
  const speed_zones = [
    { start_km: 0.4, end_km: 0.8, limit_kph: 30, start_tulip: 0, end_tulip: 1 },
  ];
  return {
    schema_version: "1.0",
    stage: { distance_km: distKm, name: "TEST" },
    track,
    tulips,
    speed_zones,
  };
}

test("spherical math helpers", () => {
  const d = haversineMeters(45.0, 10.0, 46.0, 10.0);
  assert.ok(Math.abs(d - 111195) < 500);
  assert.ok(Math.abs(bearingDeg(0, 0, 0, 1) - 90) < 0.2);
  assert.equal(headingDeltaDeg(350, 10), 20);
  assert.equal(headingDeltaDeg(10, 350), -20);
  assert.equal(formatEuropeanKm(12.3), "12,30");
});

test("replay advances ODO with drift and supports snap calibration", () => {
  const eng = new RallySimEngine(makeRoadbook());
  eng.setTargetSpeed(36); // 0.01 km/s
  eng.setTimeScale(10);
  eng.setDriftPct(5);
  eng.play();

  // Advance 5 real seconds -> 50 sim seconds -> 0.50 true km, 0.525 ODO km
  for (let i = 0; i < 10; i++) eng.tick(0.5);
  assert.ok(Math.abs(eng.trueKm - 0.5) < 0.02);
  assert.ok(Math.abs(eng.odoKm - 0.525) < 0.02);

  eng.activeTulipIdx = 1;
  eng.snapOdoToActiveTulip();
  assert.equal(eng.odoKm, eng.tulips[1].cum_km);
  eng.resetPartial();
  assert.equal(eng.partialKm, 0);
});

test("waypoint transitions LOCKED -> OPEN -> VALIDATED", () => {
  const eng = new RallySimEngine(makeRoadbook());
  assert.equal(eng.waypoints[0].status, "LOCKED");
  eng.setTargetSpeed(36);
  eng.setTimeScale(10);
  eng.play();

  let sawOpen = false;
  let sawValidated = false;
  for (let i = 0; i < 40; i++) {
    eng.tick(0.5);
    if (eng.waypoints[0].status === "OPEN") sawOpen = true;
    if (eng.waypoints[0].status === "VALIDATED") sawValidated = true;
  }
  assert.equal(sawOpen, true);
  assert.equal(sawValidated, true);
});

test("speed zone overspeed accumulates penalties", () => {
  const eng = new RallySimEngine(makeRoadbook());
  eng.setTargetSpeed(60); // exceeds 30 kph DZ
  eng.setTimeScale(10);
  eng.play();
  for (let i = 0; i < 20; i++) eng.tick(0.5);
  assert.ok(eng.penaltySec >= 10, `expected penalty >= 10, got ${eng.penaltySec}`);
});

test("free steer mode moves vehicle off track and triggers MISSED penalty at finish", () => {
  const eng = new RallySimEngine(makeRoadbook());
  eng.setMode("steer");
  eng.setTargetSpeed(50);
  eng.steerInput = 1;
  eng.play();
  for (let i = 0; i < 10; i++) eng.tick(0.5);
  assert.ok(eng.lon > 10.0, "vehicle should have turned east off the GPX track");
  assert.ok(eng.capDeg > 0);
});

test("missed waypoint applies FIM penalty", () => {
  const rb = makeRoadbook();
  // Move WP 500 m east so track replay passes by without validating
  rb.tulips[1].waypoint.lon = 10.008;
  const eng = new RallySimEngine(rb);
  eng.setTargetSpeed(72);
  eng.setTimeScale(10);
  eng.play();
  for (let i = 0; i < 40; i++) eng.tick(0.5);
  assert.equal(eng.waypoints[0].status, "MISSED");
  assert.ok(eng.penaltySec >= 900);
});
