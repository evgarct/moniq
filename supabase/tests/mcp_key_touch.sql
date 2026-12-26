-- Synthetic-only rollback suite: touching an MCP key must not write on every request.
-- Run after migration resets and seed (needs one @example.invalid persona), before promotion.
begin;
do $$
declare
  u uuid; k uuid; other_k uuid; seen timestamptz; recent timestamptz:=now() - interval '10 minutes';
begin
  select id into u from auth.users where email like '%@example.invalid' order by created_at limit 1;
  if u is null then raise exception 'Synthetic persona required'; end if;
  insert into public.mcp_api_keys(user_id,name,key_hash,key_prefix)
    values(u,'Touch test',md5(gen_random_uuid()::text)||md5(gen_random_uuid()::text),'test') returning id into k;
  insert into public.mcp_api_keys(user_id,name,key_hash,key_prefix)
    values(u,'Touch other',md5(gen_random_uuid()::text)||md5(gen_random_uuid()::text),'test') returning id into other_k;

  -- First use is recorded, and only for the key that was used.
  perform public.mcp_touch_api_key(k);
  select last_used_at into seen from public.mcp_api_keys where id=k;
  if seen is distinct from now() then raise exception 'First use must be recorded'; end if;
  select last_used_at into seen from public.mcp_api_keys where id=other_k;
  if seen is not null then raise exception 'Other keys must stay untouched'; end if;

  -- Repeated use within the hour leaves the row alone.
  update public.mcp_api_keys set last_used_at=recent where id=k;
  perform public.mcp_touch_api_key(k);
  select last_used_at into seen from public.mcp_api_keys where id=k;
  if seen is distinct from recent then raise exception 'A recent touch must not write again'; end if;

  -- After an hour the timestamp moves again.
  update public.mcp_api_keys set last_used_at=now() - interval '61 minutes' where id=k;
  perform public.mcp_touch_api_key(k);
  select last_used_at into seen from public.mcp_api_keys where id=k;
  if seen is distinct from now() then raise exception 'A stale key must be touched'; end if;

  if not has_function_privilege('anon','public.mcp_touch_api_key(uuid)','execute') then
    raise exception 'The MCP route must be able to touch keys';
  end if;
end $$;
rollback;
