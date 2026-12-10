import { randomUUID } from 'node:crypto';
import { config } from './config.js';
import { hub } from './hub.js';
import { publish } from './bus.js';
import * as repo from './repo.js';
import type { DeviceView, LocationMsg, PolicyMsg, RequestMsg, RequestStatus } from './types.js';

export class HttpError extends Error {
  constructor(
    readonly status: number,
    message: string,
  ) {
    super(message);
  }
}

export async function buildPolicy(deviceId: string): Promise<PolicyMsg> {
  const [policy, rules] = await Promise.all([repo.getPolicyRow(deviceId), repo.getAppRules(deviceId)]);
  const approveUntil = policy?.approve_until_ms ?? 0;
  const blocked = (policy?.install_blocked ?? true) && !(approveUntil > Date.now());
  return {
    type: 'policy',
    version: policy?.version ?? 1,
    installBlocked: blocked,
    approveUntilEpochMs: approveUntil,
    resetTime: policy?.reset_time ?? '04:00',
    apps: rules.map((r) => ({
      package: r.package,
      label: r.label,
      mode: r.mode,
      dailyMinutes: r.daily_minutes,
      bonusMinutes: r.bonus_minutes,
      bonusDate: r.bonus_date,
    })),
  };
}

export async function pushPolicy(deviceId: string): Promise<PolicyMsg> {
  const policy = await buildPolicy(deviceId);
  hub.sendToChild(deviceId, policy);
  await publish('device.updated', deviceId, { reason: 'policy' });
  return policy;
}

export async function sendCommand(deviceId: string, cmd: string): Promise<boolean> {
  return hub.sendToChild(deviceId, { type: 'command', cmd });
}

export async function currentDay(deviceId: string): Promise<string> {
  const latest = await repo.latestUsageDate(deviceId);
  return latest ?? new Date().toISOString().slice(0, 10);
}

export async function getDeviceView(deviceId: string): Promise<DeviceView | null> {
  const device = await repo.getDeviceById(deviceId);
  if (!device) return null;
  const [policy, usageDate, usage, location, apps, requests, alerts] = await Promise.all([
    buildPolicy(deviceId),
    currentDay(deviceId),
    repo.getUsage(deviceId, await currentDay(deviceId)),
    repo.lastGeoPoint(deviceId),
    repo.listInstalledApps(deviceId),
    repo.listRequests(deviceId, 'PENDING'),
    repo.listAlerts(deviceId, 20),
  ]);
  return {
    id: device.id,
    name: device.name,
    online: hub.isOnline(deviceId),
    lastSeenMs: device.last_seen_ms,
    batteryPct: device.battery_pct,
    isDeviceOwner: device.is_device_owner,
    model: device.model,
    androidVersion: device.android_version,
    appVersion: device.app_version,
    policy,
    usage: { date: usageDate, apps: usage },
    location: location
      ? {
          lat: location.lat,
          lon: location.lon,
          accuracyM: null,
          provider: null,
          timestampMs: location.tsMs,
          batteryPct: null,
        }
      : null,
    apps,
    requests: requests.map((r) => ({
      id: r.id,
      kind: r.kind,
      package: r.package,
      label: r.label,
      minutes: r.minutes,
      message: r.message,
    })),
    alerts: alerts
      .filter((a) => !a.acked)
      .map((a) => ({ id: a.id, kind: a.kind, message: a.message })),
  };
}

export async function listViews(): Promise<DeviceView[]> {
  const devices = await repo.listDevices();
  const views: DeviceView[] = [];
  for (const d of devices) {
    const view = await getDeviceView(d.id);
    if (view) views.push(view);
  }
  return views;
}

function distanceMeters(a: { lat: number; lon: number }, b: { lat: number; lon: number }): number {
  const R = 6371000;
  const dLat = ((b.lat - a.lat) * Math.PI) / 180;
  const dLon = ((b.lon - a.lon) * Math.PI) / 180;
  const lat1 = (a.lat * Math.PI) / 180;
  const lat2 = (b.lat * Math.PI) / 180;
  const h = Math.sin(dLat / 2) ** 2 + Math.cos(lat1) * Math.cos(lat2) * Math.sin(dLon / 2) ** 2;
  return 2 * R * Math.asin(Math.min(1, Math.sqrt(h)));
}

/**
 * Дебаунс на сервере — вторая линия после child: игнорируем точку, если она ближе 20 м
 * и моложе 5 минут (и не является корректировкой GPS-дрейфа).
 */
export async function handleLocation(deviceId: string, loc: LocationMsg): Promise<boolean> {
  if (!Number.isFinite(loc.lat) || !Number.isFinite(loc.lon)) return false;
  const last = await repo.lastGeoPoint(deviceId);
  if (last) {
    if (loc.timestampMs < last.tsMs - 60_000) return false;
    const dt = loc.timestampMs - last.tsMs;
    const dist = distanceMeters(last, loc);
    if (dt < 5 * 60 * 1000 && dist < 20) return false;
  }
  await repo.insertGeoPoint(deviceId, loc);
  await publish('location.updated', deviceId, { lat: loc.lat, lon: loc.lon });
  return true;
}

export async function handleRequest(deviceId: string, req: RequestMsg): Promise<void> {
  const now = Date.now();
  const id = req.id || randomUUID();
  const message = req.message ?? null;

  if (req.kind === 'TIME') {
    if (!req.package) throw new HttpError(400, 'TIME request requires package');
    const minutes = Math.max(1, Math.min(600, Math.round(req.minutes ?? 30)));
    const auto = minutes <= config.autoGrantMaxMinutes;
    await repo.insertRequest({
      id,
      deviceId,
      kind: 'TIME',
      package: req.package,
      label: req.label,
      minutes,
      message,
      status: auto ? 'AUTO' : 'PENDING',
    });
    if (auto) {
      await repo.addBonus(deviceId, req.package, minutes, await currentDay(deviceId));
      await pushPolicy(deviceId);
      await publish('request.granted', deviceId, { id, package: req.package, minutes, auto: true, at: now });
    } else {
      await publish('request.created', deviceId, { id, kind: 'TIME', package: req.package, minutes });
    }
    return;
  }

  await repo.insertRequest({
    id,
    deviceId,
    kind: 'INSTALL',
    package: req.package,
    label: req.label,
    minutes: null,
    message,
    status: 'PENDING',
  });
  await publish('request.created', deviceId, { id, kind: 'INSTALL', package: req.package, label: req.label });
}

export async function decideRequest(
  deviceId: string,
  requestId: string,
  approve: boolean,
  minutes?: number,
): Promise<RequestStatus> {
  const req = await repo.getRequest(requestId);
  if (!req || req.device_id !== deviceId) throw new HttpError(404, 'request not found');
  if (req.status !== 'PENDING') throw new HttpError(409, `request already ${req.status}`);

  if (!approve) {
    await repo.decideRequest(requestId, 'REJECTED');
    hub.sendToChild(deviceId, { type: 'requestDecided', id: requestId, status: 'REJECTED' });
    await publish('request.decided', deviceId, { id: requestId, status: 'REJECTED' });
    return 'REJECTED';
  }

  if (req.kind === 'INSTALL') {
    const until = Date.now() + (minutes ?? config.defaultInstallWindowMinutes) * 60_000;
    await repo.setApproveUntil(deviceId, until);
    await repo.decideRequest(requestId, 'APPROVED');
    await pushPolicy(deviceId);
    hub.sendToChild(deviceId, { type: 'requestDecided', id: requestId, status: 'APPROVED', approveUntilEpochMs: until });
    await publish('request.decided', deviceId, { id: requestId, status: 'APPROVED', approveUntilEpochMs: until });
    return 'APPROVED';
  }

  if (!req.package) throw new HttpError(400, 'TIME request without package');
  await repo.addBonus(deviceId, req.package, req.minutes ?? 30, await currentDay(deviceId));
  await repo.decideRequest(requestId, 'APPROVED');
  await pushPolicy(deviceId);
  hub.sendToChild(deviceId, { type: 'requestDecided', id: requestId, status: 'APPROVED' });
  await publish('request.decided', deviceId, { id: requestId, status: 'APPROVED' });
  return 'APPROVED';
}

export async function approveInstallWindow(deviceId: string, minutes: number): Promise<PolicyMsg> {
  const until = Date.now() + Math.max(1, Math.min(240, minutes)) * 60_000;
  await repo.setApproveUntil(deviceId, until);
  return pushPolicy(deviceId);
}
