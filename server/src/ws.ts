import type { Server } from 'node:http';
import { WebSocket, WebSocketServer } from 'ws';
import { config } from './config.js';
import { hub } from './hub.js';
import { publish } from './bus.js';
import * as repo from './repo.js';
import * as service from './service.js';
import type { AlertMsg, AppInfoMsg, LocationMsg, RequestMsg, UsageMsg } from './types.js';

interface ChildStateMsg {
  batteryPct?: number | null;
  isDeviceOwner?: boolean;
  model?: string | null;
  androidVersion?: string | null;
  appVersion?: string | null;
}

interface Incoming {
  type?: string;
  state?: ChildStateMsg;
  apps?: AppInfoMsg[];
  usage?: UsageMsg;
  location?: LocationMsg;
  request?: RequestMsg;
  alert?: AlertMsg;
}

/** Снимок всего, что видит родитель: отправляется на коннект и на любое событие брокера. */
export async function broadcastDevice(deviceId: string): Promise<void> {
  if (hub.parentCount() === 0) return;
  const view = await service.getDeviceView(deviceId);
  if (!view) return;
  hub.broadcastParents({ type: 'update', device: view });
}

async function onChildMessage(deviceId: string, msg: Incoming): Promise<void> {
  switch (msg.type) {
    case 'hello': {
      if (msg.state) await applyState(deviceId, msg.state);
      if (msg.apps) await repo.replaceInstalledApps(deviceId, msg.apps);
      await repo.touchDevice(deviceId);
      await publish('device.updated', deviceId, { reason: 'hello' });
      return;
    }
    case 'state': {
      if (msg.state) await applyState(deviceId, msg.state);
      await repo.touchDevice(deviceId);
      await publish('device.updated', deviceId, { reason: 'state' });
      return;
    }
    case 'apps': {
      if (msg.apps) await repo.replaceInstalledApps(deviceId, msg.apps);
      await publish('device.updated', deviceId, { reason: 'apps' });
      return;
    }
    case 'usage': {
      if (msg.usage?.apps) {
        await repo.replaceUsage(deviceId, msg.usage.date, msg.usage.apps);
        await publish('usage.updated', deviceId, { date: msg.usage.date });
      }
      return;
    }
    case 'location': {
      if (msg.location) await service.handleLocation(deviceId, msg.location);
      return;
    }
    case 'request': {
      if (msg.request) await service.handleRequest(deviceId, msg.request);
      return;
    }
    case 'alert': {
      if (msg.alert) {
        await repo.insertAlert({ id: msg.alert.id, deviceId, kind: msg.alert.kind, message: msg.alert.message });
        await publish('alert.created', deviceId, { id: msg.alert.id, kind: msg.alert.kind });
      }
      return;
    }
    case 'policyAck': {
      await repo.touchDevice(deviceId);
      return;
    }
    default:
      return;
  }
}

async function applyState(deviceId: string, state: ChildStateMsg): Promise<void> {
  await repo.updateDeviceState(deviceId, {
    batteryPct: state.batteryPct ?? null,
    isDeviceOwner: state.isDeviceOwner ?? false,
    model: state.model ?? null,
    androidVersion: state.androidVersion ?? null,
    appVersion: state.appVersion ?? null,
  });
}

function markAlive(ws: WebSocket): void {
  const socket = ws as WebSocket & { isAlive?: boolean };
  socket.isAlive = true;
  ws.on('pong', () => {
    socket.isAlive = true;
  });
}

function handleChild(ws: WebSocket, deviceId: string): void {
  markAlive(ws);
  hub.addChild(deviceId, ws);

  void (async () => {
    try {
      await repo.touchDevice(deviceId);
      ws.send(JSON.stringify(await service.buildPolicy(deviceId)));
      ws.send(JSON.stringify({ type: 'command', cmd: 'sync' }));
      await publish('device.updated', deviceId, { reason: 'connect' });
    } catch (err) {
      console.error('[ws] child init failed', err);
    }
  })();

  // Сообщения обрабатываются последовательно: простая очередь на сокет.
  let chain: Promise<void> = Promise.resolve();
  ws.on('message', (raw) => {
    chain = chain
      .then(async () => {
        let parsed: Incoming;
        try {
          parsed = JSON.parse(String(raw)) as Incoming;
        } catch {
          return;
        }
        await onChildMessage(deviceId, parsed);
      })
      .catch((err) => console.error('[ws] child message failed', err));
  });

  ws.on('close', () => {
    hub.removeChild(deviceId, ws);
    void publish('device.updated', deviceId, { reason: 'disconnect' });
  });
  ws.on('error', (err) => console.error('[ws] child socket error', err));
}

function handleParent(ws: WebSocket): void {
  markAlive(ws);
  hub.addParent(ws);
  void (async () => {
    try {
      ws.send(JSON.stringify({ type: 'snapshot', devices: await service.listViews() }));
    } catch (err) {
      console.error('[ws] parent snapshot failed', err);
    }
  })();
  ws.on('close', () => hub.removeParent(ws));
  ws.on('error', (err) => console.error('[ws] parent socket error', err));
  ws.on('message', (raw) => {
    // Родитель только слушает; действия идут через REST.
    try {
      const msg = JSON.parse(String(raw)) as { type?: string };
      if (msg.type === 'ping') ws.send(JSON.stringify({ type: 'pong' }));
    } catch {
      /* ignore */
    }
  });
}

export function attachWebSockets(server: Server): void {
  const wss = new WebSocketServer({ noServer: true });

  server.on('upgrade', (req, socket, head) => {
    const url = new URL(req.url ?? '/', 'http://internal');
    const token = url.searchParams.get('token') ?? '';

    const reject = (code: number, text: string) => {
      socket.write(`HTTP/1.1 ${code} ${text}\r\nConnection: close\r\n\r\n`);
      socket.destroy();
    };

    if (url.pathname === '/ws/parent') {
      if (token !== config.parentToken) return reject(401, 'Unauthorized');
      wss.handleUpgrade(req, socket, head, (ws) => handleParent(ws));
      return;
    }

    if (url.pathname === '/ws/child') {
      void (async () => {
        try {
          const deviceId = await repo.getDeviceIdByToken(token);
          if (!deviceId) return reject(401, 'Unauthorized');
          wss.handleUpgrade(req, socket, head, (ws) => handleChild(ws, deviceId));
        } catch (err) {
          console.error('[ws] upgrade failed', err);
          reject(500, 'Internal Error');
        }
      })();
      return;
    }

    reject(404, 'Not Found');
  });

  const heartbeat = setInterval(() => {
    for (const ws of hub.allSockets()) {
      const socket = ws as WebSocket & { isAlive?: boolean };
      if (socket.isAlive === false) {
        socket.terminate();
        continue;
      }
      socket.isAlive = false;
      try {
        socket.ping();
      } catch {
        /* ignore */
      }
    }
  }, 30_000);
  heartbeat.unref();

  server.on('close', () => clearInterval(heartbeat));
}
