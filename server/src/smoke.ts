import { randomUUID } from 'node:crypto';
import WebSocket from 'ws';

const BASE = process.env.SMOKE_URL ?? 'http://127.0.0.1:8080';
const TOKEN = process.env.PARENT_TOKEN ?? 'dev-parent-token';
const WS_BASE = BASE.replace(/^http/, 'ws');

let failures = 0;
function check(name: string, cond: unknown, extra?: unknown): void {
  if (cond) {
    console.log(`PASS ${name}`);
  } else {
    failures += 1;
    console.log(`FAIL ${name}`, extra === undefined ? '' : JSON.stringify(extra));
  }
}

const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

interface ApiResult {
  status: number;
  json: any;
}

async function api(method: string, path: string, body?: unknown): Promise<ApiResult> {
  const res = await fetch(`${BASE}${path}`, {
    method,
    headers: body === undefined ? { 'x-parent-token': TOKEN } : { 'content-type': 'application/json', 'x-parent-token': TOKEN },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await res.text();
  let json: any = null;
  try {
    json = text ? JSON.parse(text) : null;
  } catch {
    json = text;
  }
  return { status: res.status, json };
}

function openWs(path: string): Promise<WebSocket> {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(`${WS_BASE}${path}`);
    ws.once('open', () => resolve(ws));
    ws.once('error', reject);
  });
}

class Inbox {
  readonly messages: any[] = [];

  constructor(ws: WebSocket) {
    ws.on('message', (raw) => {
      try {
        this.messages.push(JSON.parse(String(raw)));
      } catch {
        /* ignore */
      }
    });
  }

  async wait(pred: (m: any) => boolean, timeoutMs = 6000, label = 'message'): Promise<any> {
    const started = Date.now();
    while (Date.now() - started < timeoutMs) {
      const hit = this.messages.find(pred);
      if (hit) return hit;
      await sleep(100);
    }
    throw new Error(
      `${label} timeout; received: ${JSON.stringify(this.messages.map((m) => m.type ?? Object.keys(m)))}`,
    );
  }

  clear(): void {
    this.messages.length = 0;
  }
}

async function main(): Promise<void> {
  const health = await fetch(`${BASE}/health`);
  check('health 200', health.status === 200, health.status);

  const unauth = await fetch(`${BASE}/api/devices`);
  check('devices without token → 401', unauth.status === 401, unauth.status);

  const pair = await api('POST', '/api/pair/start');
  check('pair/start returns code', pair.status === 200 && /^\d{6}$/.test(pair.json?.code ?? ''), pair.json);

  const claim = await api('POST', '/api/pair/claim', {
    code: pair.json.code,
    name: 'Smoke Redmi',
    model: 'Redmi Note',
    androidVersion: '14',
    appVersion: '0.1.0',
  });
  check('pair/claim returns device+token', claim.status === 200 && !!claim.json?.deviceId && !!claim.json?.token, claim.json);

  const deviceId: string = claim.json.deviceId;
  const childToken: string = claim.json.token;
  const pkg = 'com.example.game';

  const reused = await api('POST', '/api/pair/claim', { code: pair.json.code, name: 'dup' });
  check('pair code is single-use', reused.status === 404, reused.status);

  // --- child подключается ---
  const childWs = await openWs(`/ws/child?token=${childToken}`);
  const child = new Inbox(childWs);

  const firstPolicy = await child.wait((m) => m.type === 'policy', 6000, 'initial policy');
  check('child receives policy on connect', typeof firstPolicy.version === 'number', firstPolicy);
  check('install blocked by default', firstPolicy.installBlocked === true, firstPolicy);

  const today = new Date().toISOString().slice(0, 10);
  childWs.send(
    JSON.stringify({
      type: 'hello',
      state: { batteryPct: 77, isDeviceOwner: true, model: 'Redmi Note', androidVersion: '14', appVersion: '0.1.0' },
      apps: [{ package: pkg, label: 'Smoke Game', system: false }],
    }),
  );

  // --- parent подключается ---
  const parentWs = await openWs(`/ws/parent?token=${TOKEN}`);
  const parent = new Inbox(parentWs);
  const snapshot = await parent.wait((m) => m.type === 'snapshot', 6000, 'snapshot');
  const dev = snapshot.devices.find((d: any) => d.id === deviceId);
  check('parent snapshot has device', !!dev, snapshot.devices?.map((d: any) => d.id));
  check('device online after child connect', dev?.online === true, dev?.online);
  check('device state stored', dev?.batteryPct === 77 && dev?.isDeviceOwner === true, dev);
  check('installed apps stored', (dev?.apps ?? []).some((a: any) => a.package === pkg), dev?.apps);

  // --- политика приложения ---
  child.clear();
  const put = await api('PUT', `/api/devices/${deviceId}/policy`, {
    apps: [{ package: pkg, label: 'Smoke Game', mode: 'LIMIT', dailyMinutes: 30 }],
    resetTime: '04:00',
  });
  check('policy update 200', put.status === 200, put.json);
  const policyMsg = await child.wait((m) => m.type === 'policy' && (m.apps ?? []).some((a: any) => a.package === pkg), 6000, 'policy push');
  check('child got LIMIT 30', policyMsg.apps.find((a: any) => a.package === pkg)?.dailyMinutes === 30, policyMsg.apps);
  check('policy version bumped', put.json?.policy?.version > firstPolicy.version, put.json?.policy?.version);

  // --- usage ---
  childWs.send(
    JSON.stringify({ type: 'usage', usage: { date: today, apps: [{ package: pkg, label: 'Smoke Game', usedSeconds: 600 }] } }),
  );
  const usageUpdate = await parent.wait(
    (m) => m.type === 'update' && (m.device.usage?.apps ?? []).some((a: any) => a.usedSeconds === 600),
    6000,
    'usage update',
  );
  check('usage reaches parent', !!usageUpdate, usageUpdate?.device?.usage);

  // Kotlin-клиент (kotlinx.serialization) присылает отсутствующие поля как null — это должно приниматься.
  const withNulls = await api('PUT', `/api/devices/${deviceId}/policy`, {
    installBlocked: true,
    resetTime: null,
    apps: null,
  });
  check('policy patch with nulls accepted', withNulls.status === 200, withNulls.json);

  // --- запрос времени ≤30 мин: авто ---
  child.clear();
  childWs.send(JSON.stringify({ type: 'request', request: { id: randomUUID(), kind: 'TIME', package: pkg, label: 'Smoke Game', minutes: 20, message: null } }));
  const autoMsg = await child.wait((m) => m.type === 'policy' && (m.apps ?? []).some((a: any) => a.bonusMinutes === 20), 6000, 'auto grant');
  check('time request ≤30 auto-granted', !!autoMsg, autoMsg?.apps);

  // --- запрос времени >30 мин: только с аппрувом ---
  const bigReqId = randomUUID();
  childWs.send(JSON.stringify({ type: 'request', request: { id: bigReqId, kind: 'TIME', package: pkg, label: 'Smoke Game', minutes: 60, message: 'хочу ещё час' } }));
  let pendingReq: any = null;
  for (let i = 0; i < 40 && !pendingReq; i++) {
    const pending = await api('GET', `/api/devices/${deviceId}`);
    pendingReq = (pending.json?.requests ?? []).find((r: any) => r.id === bigReqId);
    if (!pendingReq) await sleep(150);
  }
  check('time request >30 is pending', !!pendingReq, pendingReq);
  child.clear();
  const decided = await api('POST', `/api/devices/${deviceId}/requests/${bigReqId}/decide`, { approve: true, minutes: 60 });
  check('decide request 200', decided.status === 200, decided.json);
  const granted = await child.wait((m) => (m.type === 'policy' || m.type === 'requestDecided') && JSON.stringify(m).includes(bigReqId) || m.type === 'policy' && (m.apps ?? []).some((a: any) => a.bonusMinutes === 80), 6000, 'grant push');
  check('approval grants 60 more minutes', !!granted, granted);

  // --- установка: запрос + окно ---
  const installReqId = randomUUID();
  childWs.send(JSON.stringify({ type: 'request', request: { id: installReqId, kind: 'INSTALL', package: 'com.example.new', label: 'New App', minutes: null, message: null } }));
  let installPending: any = null;
  for (let i = 0; i < 40 && !installPending; i++) {
    const withInstall = await api('GET', `/api/devices/${deviceId}`);
    installPending = (withInstall.json?.requests ?? []).find((r: any) => r.id === installReqId);
    if (!installPending) await sleep(150);
  }
  check('install request pending', !!installPending, installPending);
  child.clear();
  const approve = await api('POST', `/api/devices/${deviceId}/requests/${installReqId}/decide`, { approve: true, minutes: 15 });
  check('approve install 200', approve.status === 200, approve.json);
  const windowMsg = await child.wait((m) => m.type === 'policy' && m.installBlocked === false, 6000, 'install window');
  check('install window opens', windowMsg.approveUntilEpochMs > Date.now(), windowMsg);

  // --- гео + дебаунс ---
  const now = Date.now();
  childWs.send(
    JSON.stringify({
      type: 'location',
      location: { lat: 55.751244, lon: 37.618423, accuracyM: 12, provider: 'gps', timestampMs: now, batteryPct: 76 },
    }),
  );
  await sleep(700);
  childWs.send(
    JSON.stringify({
      type: 'location',
      location: { lat: 55.751246, lon: 37.618425, accuracyM: 12, provider: 'gps', timestampMs: now + 30_000, batteryPct: 76 },
    }),
  );
  await sleep(700);
  const geo = await api('GET', `/api/devices/${deviceId}/geo`);
  check('geo point stored', Array.isArray(geo.json) && geo.json.length === 1, geo.json);
  check('nearby duplicate debounced', Array.isArray(geo.json) && geo.json.length === 1, geo.json?.length);

  const geoDays = await api('GET', `/api/devices/${deviceId}/geo/days`);
  check('geo days aggregate', Array.isArray(geoDays.json) && geoDays.json.length === 1 && geoDays.json[0].points === 1, geoDays.json);

  const usageDays = await api('GET', `/api/devices/${deviceId}/usage/days`);
  check('usage days aggregate', Array.isArray(usageDays.json) && usageDays.json.some((d: any) => d.totalSeconds >= 600), usageDays.json);

  // --- тревога ---
  const alertId = randomUUID();
  child.clear();
  childWs.send(JSON.stringify({ type: 'alert', alert: { id: alertId, kind: 'SOS', message: 'мне плохо' } }));
  const alertUpdate = await parent.wait((m) => m.type === 'update' && (m.device.alerts ?? []).some((a: any) => a.id === alertId), 6000, 'alert');
  check('SOS reaches parent', !!alertUpdate, alertUpdate?.device?.alerts);
  const ack = await api('POST', `/api/devices/${deviceId}/alerts/${alertId}/ack`);
  check('alert ack 200', ack.status === 200, ack.json);

  // --- команда от родителя ---
  child.clear();
  const cmd = await api('POST', `/api/devices/${deviceId}/command`, { cmd: 'location' });
  check('command delivered', cmd.json?.delivered === true, cmd.json);
  const cmdMsg = await child.wait((m) => m.type === 'command' && m.cmd === 'location', 6000, 'command');
  check('child receives location command', !!cmdMsg, cmdMsg);

  // --- отключение ---
  childWs.close();
  await sleep(800);
  const after = await api('GET', `/api/devices/${deviceId}`);
  check('device offline after close', after.json?.online === false, after.json?.online);

  const events = await api('GET', `/api/devices/${deviceId}/events`);
  check('events logged', Array.isArray(events.json), events.json);

  parentWs.close();
  console.log(failures === 0 ? '\nSMOKE OK' : `\nSMOKE FAILED (${failures})`);
  process.exit(failures === 0 ? 0 : 1);
}

main().catch((err) => {
  console.error('smoke crashed:', err);
  process.exit(1);
});
