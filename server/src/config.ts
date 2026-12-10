export const config = {
  port: Number(process.env.PORT ?? 8080),
  databaseUrl: process.env.DATABASE_URL ?? 'postgres://pc:pc@localhost:5432/pc',
  redisUrl: process.env.REDIS_URL ?? 'redis://localhost:6379',
  parentToken: process.env.PARENT_TOKEN ?? 'dev-parent-token',
  geoRetentionDays: Number(process.env.GEO_RETENTION_DAYS ?? 30),
  pairCodeTtlSeconds: 600,
  defaultInstallWindowMinutes: 15,
  autoGrantMaxMinutes: 30,
};
