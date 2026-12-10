import { Redis } from 'ioredis';
import { config } from './config.js';

export const redis = new Redis(config.redisUrl, { maxRetriesPerRequest: null });

const STREAM = 'pc:events';
const GROUP = 'api-notify';

export interface BusEvent {
  kind: string;
  deviceId: string;
  payload: unknown;
}

/** Публикация события в Redis Stream: durable лог, из него же идёт fan-out родителям. */
export async function publish(kind: string, deviceId: string, payload: unknown = {}): Promise<void> {
  await redis.xadd(
    STREAM,
    'MAXLEN',
    '~',
    '5000',
    '*',
    'kind',
    kind,
    'device_id',
    deviceId,
    'payload',
    JSON.stringify(payload ?? {}),
  );
}

export async function startConsumer(handler: (event: BusEvent) => Promise<void>): Promise<void> {
  try {
    await redis.xgroup('CREATE', STREAM, GROUP, '$', 'MKSTREAM');
  } catch (err) {
    if (!String((err as Error)?.message ?? '').includes('BUSYGROUP')) throw err;
  }

  const consumer = `api-${process.pid}`;
  void (async () => {
    for (;;) {
      let batch: unknown;
      try {
        batch = await redis.xreadgroup('GROUP', GROUP, consumer, 'COUNT', 50, 'BLOCK', 2000, 'STREAMS', STREAM, '>');
      } catch (err) {
        console.error('[bus] read failed', err);
        await new Promise((r) => setTimeout(r, 1000));
        continue;
      }
      if (!batch) continue;
      const streams = batch as [string, [string, string[]][]][];
      for (const [, entries] of streams) {
        for (const [id, fields] of entries) {
          const obj: Record<string, string> = {};
          for (let i = 0; i + 1 < fields.length; i += 2) obj[fields[i]] = fields[i + 1];
          try {
            await handler({
              kind: obj.kind ?? 'unknown',
              deviceId: obj.device_id ?? '',
              payload: JSON.parse(obj.payload ?? '{}'),
            });
          } catch (err) {
            console.error('[bus] handler failed', err);
          }
          await redis.xack(STREAM, GROUP, id);
        }
      }
    }
  })();
}
