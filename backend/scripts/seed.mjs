// npm run seed – inserts any catalog rows that are missing (never overwrites existing rows).
import { createPgDb } from '../src/db.js';
import { buildSeedSql, loadCatalog } from './gen-seed.mjs';

const url = process.env.DATABASE_URL;
if (!url) { console.error('DATABASE_URL is required'); process.exit(1); }
const db = createPgDb(url);
try {
  await db.exec(buildSeedSql(loadCatalog()));
  console.log('catalog seed applied (missing rows inserted)');
} finally {
  await db.close();
}
