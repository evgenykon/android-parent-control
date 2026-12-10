import type { WebSocket } from 'ws';

const children = new Map<string, Set<WebSocket>>();
const parents = new Set<WebSocket>();

export const hub = {
  addChild(deviceId: string, ws: WebSocket): void {
    const set = children.get(deviceId) ?? new Set<WebSocket>();
    set.add(ws);
    children.set(deviceId, set);
  },
  removeChild(deviceId: string, ws: WebSocket): void {
    const set = children.get(deviceId);
    if (!set) return;
    set.delete(ws);
    if (set.size === 0) children.delete(deviceId);
  },
  isOnline(deviceId: string): boolean {
    return (children.get(deviceId)?.size ?? 0) > 0;
  },
  sendToChild(deviceId: string, message: unknown): boolean {
    const set = children.get(deviceId);
    if (!set || set.size === 0) return false;
    const data = JSON.stringify(message);
    let sent = false;
    for (const ws of set) {
      if (ws.readyState === ws.OPEN) {
        ws.send(data);
        sent = true;
      }
    }
    return sent;
  },
  addParent(ws: WebSocket): void {
    parents.add(ws);
  },
  removeParent(ws: WebSocket): void {
    parents.delete(ws);
  },
  parentCount(): number {
    return parents.size;
  },
  allSockets(): WebSocket[] {
    const all: WebSocket[] = [...parents];
    for (const set of children.values()) all.push(...set);
    return all;
  },
  broadcastParents(message: unknown): void {
    if (parents.size === 0) return;
    const data = JSON.stringify(message);
    for (const ws of parents) {
      if (ws.readyState === ws.OPEN) ws.send(data);
    }
  },
};
