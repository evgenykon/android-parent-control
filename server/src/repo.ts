import { q, one } from './db.js';
import type { AppInfoMsg, AppMode, AppRuleMsg, LocationMsg, RequestKind, RequestMsg, RequestStatus, UsageAppMsg } from './types.js';

export interface DeviceRow {
  id: string;
  name: string;
  model: string | null;
  android_version: string | null;
  app_version: string | null;
  battery_pct: number | null;
  is_device_owner: boolean;
  last_seen_ms: number | null;
}

export interface PolicyRow {
  device_id: string;
  version: number;
  install_blocked: boolean;
  approve_until_ms: number | null;
  reset_time: string;
}

export interface AppRuleRow {
  package: string;
  label: string;
  mode: AppMode;
  daily_minutes: number;
  bonus_minutes: number;
  bonus_date: string | null;
}

export interface RequestRow extends RequestMsg {
  status: RequestStatus;
  created_at_ms: number;
}

export interface AlertRow {
  id: string;
  kind: string;
  message: string | null;
  created_at_ms: number;
  acked: boolean;
}

const MS = (col: string) => `(extract(epoch from ${col}) * 1000)::double precision as ${col.replace(/\./g, '_')}_ms`;

export async function createDevice(input: {
  name: string;
  model: string | null;
  androidVersion: string | null;
  appVersion: string | null;
  token: string;
}): Promise<string> {
  const row = await one<{ id: string }>(
    `insert into devices (name, model, android_version, app_version, token)
     values ($1, $2, $3, $4, $5) returning id`,
    [input.name, input.model, input.androidVersion, input.appVersion, input.token],
  );
  if (!row) throw new Error('device insert failed');
  await q('insert into policies (device_id) values ($1) on conflict do nothing', [row.id]);
  return row.id;
}

export async function getDeviceById(id: string): Promise<DeviceRow | null> {
  return one<DeviceRow>(
    `select id, name, model, android_version, app_version, battery_pct, is_device_owner, ${MS('last_seen_at')}
     from devices where id = $1`,
    [id],
  );
}

export async function getDeviceIdByToken(token: string): Promise<string | null> {
  const row = await one<{ id: string }>('select id from devices where token = $1', [token]);
  return row ? row.id : null;
}

export async function listDevices(): Promise<DeviceRow[]> {
  return q<DeviceRow>(
    `select id, name, model, android_version, app_version, battery_pct, is_device_owner, ${MS('last_seen_at')}
     from devices order by created_at`,
  );
}

export async function updateDeviceState(
  id: string,
  state: {
    batteryPct: number | null;
    isDeviceOwner: boolean;
    model: string | null;
    androidVersion: string | null;
    appVersion: string | null;
  },
): Promise<void> {
  await q(
    `update devices set battery_pct = coalesce($2, battery_pct), is_device_owner = $3,
       model = coalesce($4, model), android_version = coalesce($5, android_version),
       app_version = coalesce($6, app_version) where id = $1`,
    [id, state.batteryPct, state.isDeviceOwner, state.model, state.androidVersion, state.appVersion],
  );
}

export async function touchDevice(id: string): Promise<void> {
  await q('update devices set last_seen_at = now() where id = $1', [id]);
}

export async function getPolicyRow(deviceId: string): Promise<PolicyRow | null> {
  return one<PolicyRow>(
    `select device_id, version, install_blocked, ${MS('approve_until')}, reset_time from policies where device_id = $1`,
    [deviceId],
  );
}

export async function bumpPolicyVersion(deviceId: string): Promise<void> {
  await q('update policies set version = version + 1, updated_at = now() where device_id = $1', [deviceId]);
}

export async function setPolicySettings(
  deviceId: string,
  patch: { installBlocked?: boolean; resetTime?: string },
): Promise<void> {
  await q(
    `update policies set install_blocked = coalesce($2, install_blocked),
       reset_time = coalesce($3, reset_time), version = version + 1, updated_at = now()
     where device_id = $1`,
    [deviceId, patch.installBlocked ?? null, patch.resetTime ?? null],
  );
}

export async function setApproveUntil(deviceId: string, untilMs: number): Promise<void> {
  await q(
    `update policies set approve_until = to_timestamp($2 / 1000.0), version = version + 1, updated_at = now()
     where device_id = $1`,
    [deviceId, untilMs],
  );
}

export async function getAppRules(deviceId: string): Promise<AppRuleRow[]> {
  return q<AppRuleRow>(
    `select package, label, mode, daily_minutes, bonus_minutes, to_char(bonus_date, 'YYYY-MM-DD') as bonus_date
     from app_rules where device_id = $1 order by label, package`,
    [deviceId],
  );
}

export async function replaceAppRules(deviceId: string, rules: AppRuleMsg[]): Promise<void> {
  const keep = rules.map((r) => r.package);
  await q('delete from app_rules where device_id = $1 and not (package = any($2::text[]))', [deviceId, keep]);
  for (const r of rules) {
    await q(
      `insert into app_rules (device_id, package, label, mode, daily_minutes)
       values ($1, $2, $3, $4, $5)
       on conflict (device_id, package) do update
         set label = excluded.label, mode = excluded.mode, daily_minutes = excluded.daily_minutes`,
      [deviceId, r.package, r.label ?? '', r.mode, r.dailyMinutes],
    );
  }
  await bumpPolicyVersion(deviceId);
}

export async function addBonus(deviceId: string, pkg: string, minutes: number, date: string): Promise<void> {
  await q(
    `insert into app_rules (device_id, package, mode, daily_minutes, bonus_minutes, bonus_date)
     values ($1, $2, 'LIMIT', 0, $3, $4::date)
     on conflict (device_id, package) do update
       set bonus_minutes = case when app_rules.bonus_date = $4::date then app_rules.bonus_minutes + $3 else $3 end,
           bonus_date = $4::date`,
    [deviceId, pkg, minutes, date],
  );
  await bumpPolicyVersion(deviceId);
}

export async function replaceInstalledApps(deviceId: string, apps: AppInfoMsg[]): Promise<void> {
  const keep = apps.map((a) => a.package);
  await q('delete from installed_apps where device_id = $1 and not (package = any($2::text[]))', [deviceId, keep]);
  for (const a of apps) {
    await q(
      `insert into installed_apps (device_id, package, label, is_system, updated_at)
       values ($1, $2, $3, $4, now())
       on conflict (device_id, package) do update set label = excluded.label, is_system = excluded.is_system, updated_at = now()`,
      [deviceId, a.package, a.label, a.system],
    );
  }
}

export async function listInstalledApps(deviceId: string): Promise<AppInfoMsg[]> {
  const rows = await q<{ package: string; label: string; is_system: boolean }>(
    'select package, label, is_system from installed_apps where device_id = $1 order by label, package',
    [deviceId],
  );
  return rows.map((r) => ({ package: r.package, label: r.label, system: r.is_system }));
}

export async function replaceUsage(deviceId: string, date: string, apps: UsageAppMsg[]): Promise<void> {
  for (const a of apps) {
    await q(
      `insert into app_usage (device_id, date, package, label, used_seconds, updated_at)
       values ($1, $2::date, $3, $4, $5, now())
       on conflict (device_id, date, package) do update
         set used_seconds = excluded.used_seconds, label = excluded.label, updated_at = now()`,
      [deviceId, date, a.package, a.label ?? '', Math.max(0, Math.round(a.usedSeconds))],
    );
  }
}

export async function getUsage(deviceId: string, date: string): Promise<UsageAppMsg[]> {
  const rows = await q<{ package: string; label: string; used_seconds: number }>(
    'select package, label, used_seconds from app_usage where device_id = $1 and date = $2::date order by used_seconds desc',
    [deviceId, date],
  );
  return rows.map((r) => ({ package: r.package, label: r.label, usedSeconds: r.used_seconds }));
}

/** Дата последнего отчёта usage — она и считается "сегодня" у ребёнка (сутки от reset_time). */
export async function latestUsageDate(deviceId: string): Promise<string | null> {
  const row = await one<{ date: string }>(
    `select to_char(max(date), 'YYYY-MM-DD') as date from app_usage where device_id = $1`,
    [deviceId],
  );
  return row?.date ?? null;
}

export async function usageDays(deviceId: string, limit = 30): Promise<{ date: string; totalSeconds: number }[]> {
  return q<{ date: string; totalSeconds: number }>(
    `select to_char(date, 'YYYY-MM-DD') as date, sum(used_seconds)::int as "totalSeconds"
     from app_usage where device_id = $1 group by date order by date desc limit $2`,
    [deviceId, limit],
  );
}

export async function insertGeoPoint(deviceId: string, loc: LocationMsg): Promise<void> {
  await q(
    `insert into geo_points (device_id, ts, lat, lon, accuracy, provider, battery_pct)
     values ($1, to_timestamp($2 / 1000.0), $3, $4, $5, $6, $7)`,
    [deviceId, loc.timestampMs, loc.lat, loc.lon, loc.accuracyM, loc.provider, loc.batteryPct],
  );
}

export async function lastGeoPoint(deviceId: string): Promise<{ lat: number; lon: number; tsMs: number } | null> {
  return one<{ lat: number; lon: number; tsMs: number }>(
    `select lat, lon, (extract(epoch from ts) * 1000)::double precision as "tsMs"
     from geo_points where device_id = $1 order by ts desc limit 1`,
    [deviceId],
  );
}

export async function geoHistory(
  deviceId: string,
  fromMs: number,
  toMs: number,
  limit = 1000,
): Promise<LocationMsg[]> {
  return q<LocationMsg>(
    `select lat, lon, accuracy as "accuracyM", provider,
            (extract(epoch from ts) * 1000)::double precision as "timestampMs", battery_pct as "batteryPct"
     from geo_points where device_id = $1 and ts >= to_timestamp($2 / 1000.0) and ts <= to_timestamp($3 / 1000.0)
     order by ts limit $4`,
    [deviceId, fromMs, toMs, limit],
  );
}

export async function geoDays(deviceId: string, days = 30): Promise<
  { date: string; points: number; firstMs: number; lastMs: number }[]
> {
  return q<{ date: string; points: number; firstMs: number; lastMs: number }>(
    `select to_char(date_trunc('day', ts), 'YYYY-MM-DD') as date, count(*)::int as points,
            (extract(epoch from min(ts)) * 1000)::double precision as "firstMs",
            (extract(epoch from max(ts)) * 1000)::double precision as "lastMs"
     from geo_points where device_id = $1 and ts > now() - ($2 || ' days')::interval
     group by 1 order by 1 desc`,
    [deviceId, String(days)],
  );
}

export async function purgeOldGeo(days: number): Promise<number> {
  const rows = await q<{ id: number }>(
    `delete from geo_points where ts < now() - ($1 || ' days')::interval returning id`,
    [String(days)],
  );
  return rows.length;
}

export async function insertRequest(input: {
  id: string;
  deviceId: string;
  kind: RequestKind;
  package: string | null;
  label: string | null;
  minutes: number | null;
  message: string | null;
  status: RequestStatus;
}): Promise<void> {
  await q(
    `insert into requests (id, device_id, kind, package, label, minutes, message, status)
     values ($1, $2, $3, $4, $5, $6, $7, $8) on conflict (id) do nothing`,
    [input.id, input.deviceId, input.kind, input.package, input.label, input.minutes, input.message, input.status],
  );
}

export async function getRequest(id: string): Promise<(RequestRow & { device_id: string }) | null> {
  return one<RequestRow & { device_id: string }>(
    `select id, device_id, kind, package, label, minutes, message, status, ${MS('created_at')}
     from requests where id = $1`,
    [id],
  );
}

export async function listRequests(deviceId: string, status?: RequestStatus): Promise<RequestRow[]> {
  if (status) {
    return q<RequestRow>(
      `select id, kind, package, label, minutes, message, status, ${MS('created_at')}
       from requests where device_id = $1 and status = $2 order by created_at desc limit 100`,
      [deviceId, status],
    );
  }
  return q<RequestRow>(
    `select id, kind, package, label, minutes, message, status, ${MS('created_at')}
     from requests where device_id = $1 order by created_at desc limit 100`,
    [deviceId],
  );
}

export async function decideRequest(id: string, status: RequestStatus): Promise<void> {
  await q('update requests set status = $2, decided_at = now() where id = $1 and status = $3', [
    id,
    status,
    'PENDING',
  ]);
}

export async function insertAlert(input: { id: string; deviceId: string; kind: string; message: string | null }): Promise<void> {
  await q('insert into alerts (id, device_id, kind, message) values ($1, $2, $3, $4) on conflict (id) do nothing', [
    input.id,
    input.deviceId,
    input.kind,
    input.message,
  ]);
}

export async function listAlerts(deviceId: string, limit = 50): Promise<AlertRow[]> {
  return q<AlertRow>(
    `select id, kind, message, ${MS('created_at')}, acked_at is not null as acked
     from alerts where device_id = $1 order by created_at desc limit $2`,
    [deviceId, limit],
  );
}

export async function ackAlert(deviceId: string, id: string): Promise<void> {
  await q('update alerts set acked_at = now() where device_id = $1 and id = $2', [deviceId, id]);
}

export async function insertEvent(deviceId: string, kind: string, payload: unknown): Promise<void> {
  await q('insert into events (device_id, kind, payload) values ($1, $2, $3::jsonb)', [
    deviceId,
    kind,
    JSON.stringify(payload ?? {}),
  ]);
}

export async function listEvents(deviceId: string, limit = 100): Promise<
  { id: number; kind: string; payload: unknown; createdAtMs: number }[]
> {
  return q(
    `select id, kind, payload, (extract(epoch from created_at) * 1000)::double precision as "createdAtMs"
     from events where device_id = $1 order by id desc limit $2`,
    [deviceId, limit],
  );
}