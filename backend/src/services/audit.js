export async function audit(db, req, action, targetType = null, targetId = null, details = {}) {
  await db.query(
    `insert into public.audit_logs (actor_id, actor_email, action, target_type, target_id, details, ip)
     values ($1, $2, $3, $4, $5, $6::jsonb, $7)`,
    [req?.user?.id ?? null, req?.user?.email ?? null, action, targetType, targetId == null ? null : String(targetId),
      JSON.stringify(details), req?.ip ?? null],
  );
}
