import pg from 'pg';
import { config } from './config.js';

export const pool = new pg.Pool({ connectionString: config.databaseUrl, max: 10 });

export type Row = Record<string, unknown>;

export async function q<T = Row>(sql: string, params: unknown[] = []): Promise<T[]> {
  const res = await pool.query(sql, params as unknown[]);
  return res.rows as T[];
}

export async function one<T = Row>(sql: string, params: unknown[] = []): Promise<T | null> {
  const rows = await q<T>(sql, params);
  return rows.length > 0 ? rows[0] : null;
}

export async function waitForDatabase(attempts = 30): Promise<void> {
  for (let i = 0; i < attempts; i++) {
    try {
      await pool.query('select 1');
      return;
    } catch (err) {
      if (i === attempts - 1) throw err;
      await new Promise((r) => setTimeout(r, 1000));
    }
  }
}
