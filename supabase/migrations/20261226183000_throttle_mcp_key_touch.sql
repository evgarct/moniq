-- MCP clients that keep a connection alive authenticate around the clock (about 3,200 requests a day).
-- Every request rewrote last_used_at, and any write makes Postgres close and archive a full 16 MB WAL
-- segment once per archive_timeout (2 minutes), which drained the Disk IO budget.
-- last_used_at is only shown in Settings, so hourly precision is enough. A skipped touch writes nothing.
create or replace function public.mcp_touch_api_key(p_key_id uuid)
returns void
language sql
security definer
set search_path to 'public'
as $function$
  update mcp_api_keys
  set last_used_at = now()
  where id = p_key_id
    and (last_used_at is null or last_used_at < now() - interval '1 hour');
$function$;
