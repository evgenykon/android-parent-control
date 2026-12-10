import { randomInt, randomUUID } from 'node:crypto';
import type { FastifyInstance } from 'fastify';
import { z } from 'zod';
import { config } from './config.js';
import { publish, redis } from './bus.js';
import * as repo from './repo.js';
import * as service from './service.js';

const appRuleInput = z.object({
  package: z.string().min(1).max(200),
  label: z.string().max(200).default(''),
  mode: z.enum(['BLOCK', 'LIMIT', 'FREE']),
  dailyMinutes: z.number().int().min(0).max(1440).default(0),
});

const policyInput = z.object({
  installBlocked: z.boolean().nullish(),
  resetTime: z
    .string()
    .regex(/^([01]\d|2[0-3]):[0-5]\d$/, 'resetTime must be HH:MM')
    .nullish(),
  apps: z.array(appRuleInput).max(500).nullish(),
});

const claimInput = z.object({
  code: z.string().min(4).max(12),
  name: z.string().min(1).max(100),
  model: z.string().max(100).nullable().optional(),
  androidVersion: z.string().max(50).nullable().optional(),
  appVersion: z.string().max(50).nullable().optional(),
});

async function ensureDevice(deviceId: string): Promise<void> {
  const device = await repo.getDeviceById(deviceId);
  if (!device) throw new service.HttpError(404, 'device not found');
}

function parse<S extends z.ZodTypeAny>(schema: S, body: unknown): z.infer<S> {
  const res = schema.safeParse(body);
  if (!res.success) {
    throw new service.HttpError(400, res.error.issues.map((i) => `${i.path.join('.')}: ${i.message}`).join('; '));
  }
  return res.data;
}

export function registerRoutes(app: FastifyInstance): void {
  // Единая авторизация: всё под /api, кроме claim, требует токен родителя.
  app.addHook('preHandler', async (req) => {
    const url = req.url.split('?')[0] ?? '';
    if (!url.startsWith('/api/')) return;
    if (url.startsWith('/api/pair/claim')) return;
    if (req.headers['x-parent-token'] !== config.parentToken) {
      throw new service.HttpError(401, 'unauthorized');
    }
  });

  app.get('/health', async () => ({ ok: true }));

  // ---- Пара устройств -----------------------------------------------------

  app.post('/api/pair/start', async () => {
    const code = String(randomInt(100000, 1000000));
    await redis.set(`pair:${code}`, 'pending', 'EX', config.pairCodeTtlSeconds);
    return { code, expiresInSeconds: config.pairCodeTtlSeconds };
  });

  app.post('/api/pair/claim', async (req) => {
    const body = parse(claimInput, req.body);
    const key = `pair:${body.code}`;
    const value = await redis.get(key);
    if (!value) throw new service.HttpError(404, 'pair code not found or expired');
    await redis.del(key);
    const token = randomUUID().replace(/-/g, '') + randomUUID().replace(/-/g, '');
    const deviceId = await repo.createDevice({
      name: body.name,
      model: body.model ?? null,
      androidVersion: body.androidVersion ?? null,
      appVersion: body.appVersion ?? null,
      token,
    });
    await publish('device.added', deviceId, { name: body.name });
    return { deviceId, token };
  });

  // ---- Устройства для родителя -------------------------------------------

  app.get('/api/devices', async () => service.listViews());

  app.get<{ Params: { id: string } }>('/api/devices/:id', async (req, reply) => {
    const view = await service.getDeviceView(req.params.id);
    if (!view) return reply.code(404).send({ error: 'device not found' });
    return view;
  });

  app.put<{ Params: { id: string } }>('/api/devices/:id/policy', async (req) => {
    const id = req.params.id;
    await ensureDevice(id);
    const body = parse(policyInput, req.body ?? {});
    if (body.installBlocked != null || body.resetTime != null) {
      await repo.setPolicySettings(id, {
        installBlocked: body.installBlocked ?? undefined,
        resetTime: body.resetTime ?? undefined,
      });
    }
    if (body.apps) {
      await repo.replaceAppRules(
        id,
        body.apps.map((a) => ({
          package: a.package,
          label: a.label,
          mode: a.mode,
          dailyMinutes: a.dailyMinutes,
          bonusMinutes: 0,
          bonusDate: null,
        })),
      );
    }
    await publish('policy.updated', id, { hasApps: Boolean(body.apps) });
    const policy = await service.pushPolicy(id);
    return { policy, view: await service.getDeviceView(id) };
  });

  app.post<{ Params: { id: string } }>('/api/devices/:id/approve', async (req) => {
    const id = req.params.id;
    await ensureDevice(id);
    const body = parse(
      z.object({ minutes: z.number().int().min(1).max(240).default(config.defaultInstallWindowMinutes) }),
      req.body ?? {},
    );
    const policy = await service.approveInstallWindow(id, body.minutes);
    return { policy };
  });

  app.post<{ Params: { id: string; requestId: string } }>(
    '/api/devices/:id/requests/:requestId/decide',
    async (req) => {
      const id = req.params.id;
      await ensureDevice(id);
      const body = parse(
        z.object({ approve: z.boolean(), minutes: z.number().int().min(1).max(600).optional() }),
        req.body ?? {},
      );
      const status = await service.decideRequest(id, req.params.requestId, body.approve, body.minutes);
      return { status, device: await service.getDeviceView(id) };
    },
  );

  app.post<{ Params: { id: string } }>('/api/devices/:id/command', async (req) => {
    const id = req.params.id;
    await ensureDevice(id);
    const body = parse(z.object({ cmd: z.enum(['location', 'sync']) }), req.body ?? {});
    return { delivered: await service.sendCommand(id, body.cmd) };
  });

  app.post<{ Params: { id: string; alertId: string } }>('/api/devices/:id/alerts/:alertId/ack', async (req) => {
    const id = req.params.id;
    await ensureDevice(id);
    await repo.ackAlert(id, req.params.alertId);
    await publish('device.updated', id, { reason: 'alert-acked' });
    return { ok: true };
  });

  // ---- Гео и статистика ---------------------------------------------------

  app.get<{ Params: { id: string }; Querystring: { fromMs?: string; toMs?: string; limit?: string } }>(
    '/api/devices/:id/geo',
    async (req) => {
      const id = req.params.id;
      await ensureDevice(id);
      const toMs = Number(req.query.toMs ?? Date.now());
      const fromMs = Number(req.query.fromMs ?? toMs - 24 * 3600 * 1000);
      const limit = Math.min(5000, Number(req.query.limit ?? 1000));
      return repo.geoHistory(id, fromMs, toMs, limit);
    },
  );

  app.get<{ Params: { id: string }; Querystring: { days?: string } }>(
    '/api/devices/:id/geo/days',
    async (req) => {
      const id = req.params.id;
      await ensureDevice(id);
      return repo.geoDays(id, Math.min(120, Number(req.query.days ?? 30)));
    },
  );

  app.get<{ Params: { id: string }; Querystring: { limit?: string } }>('/api/devices/:id/usage/days', async (req) => {
    const id = req.params.id;
    await ensureDevice(id);
    return repo.usageDays(id, Math.min(120, Number(req.query.limit ?? 30)));
  });

  app.get<{ Params: { id: string }; Querystring: { limit?: string } }>('/api/devices/:id/events', async (req) => {
    const id = req.params.id;
    await ensureDevice(id);
    return repo.listEvents(id, Math.min(500, Number(req.query.limit ?? 100)));
  });

  app.get<{ Params: { id: string } }>('/api/devices/:id/requests', async (req) => {
    const id = req.params.id;
    await ensureDevice(id);
    return repo.listRequests(id);
  });

  app.setErrorHandler((err, req, reply) => {
    if (err instanceof service.HttpError) {
      return reply.code(err.status).send({ error: err.message });
    }
    const status = (err as { statusCode?: number }).statusCode;
    if (status && status >= 400 && status < 500) {
      return reply.code(status).send({ error: err.message });
    }
    req.log.error(err);
    return reply.code(500).send({ error: 'internal error' });
  });
}
