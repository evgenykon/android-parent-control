import Fastify from 'fastify';
import { config } from './config.js';
import { waitForDatabase } from './db.js';
import { migrate } from './schema.js';
import { startConsumer } from './bus.js';
import { registerRoutes } from './routes.js';
import { attachWebSockets, broadcastDevice } from './ws.js';
import { purgeOldGeo } from './repo.js';

async function main(): Promise<void> {
  await waitForDatabase();
  await migrate();

  const app = Fastify({ logger: true, bodyLimit: 4 * 1024 * 1024 });
  registerRoutes(app);
  attachWebSockets(app.server);

  await startConsumer(async (event) => {
    if (event.kind === 'device.added') {
      return;
    }
    await broadcastDevice(event.deviceId);
  });

  await app.listen({ port: config.port, host: '0.0.0.0' });
  app.log.info(`parent-control api on :${config.port}`);

  const purge = async () => {
    try {
      const removed = await purgeOldGeo(config.geoRetentionDays);
      if (removed > 0) app.log.info(`geo retention: removed ${removed} points`);
    } catch (err) {
      app.log.error({ err }, 'geo retention failed');
    }
  };
  await purge();
  const timer = setInterval(purge, 6 * 60 * 60 * 1000);
  timer.unref();
}

main().catch((err) => {
  console.error('fatal', err);
  process.exit(1);
});
