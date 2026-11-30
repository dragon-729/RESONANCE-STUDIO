import { z } from 'zod';
import { badRequest } from '../errors.js';

export function parse(schema, data) {
  const r = schema.safeParse(data ?? {});
  if (!r.success) {
    const i = r.error.issues[0];
    const where = i.path.length ? `${i.path.join('.')}: ` : '';
    throw badRequest(`${where}${i.message}`);
  }
  return r.data;
}

export const page = (q, def = 25) => {
  const p = Math.max(1, parseInt(q.page, 10) || 1);
  const size = Math.min(100, Math.max(1, parseInt(q.pageSize, 10) || def));
  return { page: p, pageSize: size, offset: (p - 1) * size };
};

export const escapeLike = (s) => String(s).replace(/[\\%_]/g, (m) => '\\' + m);
export { z };
