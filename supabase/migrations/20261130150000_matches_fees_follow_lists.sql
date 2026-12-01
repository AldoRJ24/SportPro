-- =====================================================================
-- SportPro · Migración 039: partidos de las personas que sigo, avisos de mensualidad y listas de seguidores.
--
--   1. «Mis partidos» incluye los de las PERSONAS que sigo (entrenadores, administradores y jugadores), no solo
--      los de equipos y clubes. Qué partidos puedo ver no cambia (can_view_match).
--   2. Mensualidades: la del mes se crea sola para los jugadores que el DT marcó como pagadores, y avisa a quien
--      paga: el apoderado o, si es mayor de edad, el jugador. Nadie recibe dos veces el mismo aviso, y quien se
--      vincula después también se entera. Se revisa cada día y cada vez que la persona abre la app.
--   3. Seguidores y seguidos: solo los MÍOS. De otra persona no se listan (revelaría a qué equipos van sus hijos).
--
-- Cómo ejecutarla: Supabase Dashboard → SQL Editor → pegar TODO → Run (transaccional e idempotente).
-- =====================================================================
begin;

-- ---------------------------------------------------------------------
-- 1. Mis partidos
-- ---------------------------------------------------------------------
create or replace function public.my_matches()
returns table (match_id uuid, is_favorite boolean, by_follow boolean, by_child boolean, by_staff boolean, by_player boolean)
language sql stable security definer set search_path = public as $fn$
  with followed as (
    -- Equipos por los que me llegan partidos por «seguir»
    select f.team_id as id from public.follows f where f.user_id = auth.uid() and f.team_id is not null
    union select t.id from public.follows f join public.teams t on t.academy_id = f.academy_id where f.user_id = auth.uid()
    union select ts.team_id from public.profile_follows pf join public.team_staff ts on ts.user_id = pf.target_id where pf.user_id = auth.uid()
    union select t.id from public.profile_follows pf
            join public.academy_memberships am on am.user_id = pf.target_id and am.role = 'adm' and am.status = 'active'
            join public.teams t on t.academy_id = am.academy_id
           where pf.user_id = auth.uid()
    union select tp.team_id from public.player_follows f join public.team_players tp on tp.player_id = f.player_id and tp.status = 'active'
           where f.user_id = auth.uid()
  ), scoped as (
    select m.id, m.scheduled_at, m.created_at,
      (not m.lineup_flow or m.lineups_confirmed_at is not null) as published,
      exists (select 1 from public.match_favorites mf
              where mf.user_id = auth.uid() and mf.match_id = m.id) as is_favorite,
      exists (select 1 from followed x where x.id in (m.home_team_id, m.away_team_id)) as by_follow,
      exists (select 1 from public.team_players tp
              join public.guardian_player_links g on g.player_id = tp.player_id
              where tp.status = 'active' and tp.team_id in (m.home_team_id, m.away_team_id)
                and g.guardian_user_id = auth.uid() and g.status = 'approved') as by_child,
      (exists (select 1 from public.team_staff ts
               where ts.user_id = auth.uid() and ts.team_id in (m.home_team_id, m.away_team_id))
       or exists (select 1 from public.academy_memberships am
                  where am.user_id = auth.uid() and am.role = 'adm' and am.status = 'active'
                    and am.academy_id in (m.academy_id, public.team_academy(m.away_team_id)))
       or exists (select 1 from public.match_operators mo
                  where mo.match_id = m.id and mo.user_id = auth.uid() and mo.active)) as by_staff,
      exists (select 1 from public.team_players tp
              join public.players pl on pl.id = tp.player_id
              where tp.status = 'active' and tp.team_id in (m.home_team_id, m.away_team_id)
                and pl.user_id = auth.uid()) as by_player
    from public.matches m
  )
  select s.id, s.is_favorite, s.by_follow, s.by_child, s.by_staff, s.by_player
  from scoped s
  where (s.by_staff or (s.published and (s.is_favorite or s.by_follow or s.by_child or s.by_player)))
    and public.can_view_match(s.id)
  order by s.scheduled_at desc nulls last, s.created_at desc
  limit 100
$fn$;

-- ---------------------------------------------------------------------
-- 2. Mensualidades
-- ---------------------------------------------------------------------
-- Avisa de un cobro a quien lo paga y todavía no lo sabe. [p_only] = solo a esa persona.
create or replace function public._fee_notify_charge(p_charge uuid, p_only uuid default null)
returns void language plpgsql security definer set search_path = public as $fn$
declare c public.fee_charges%rowtype; pl public.players%rowtype; r record;
begin
  select * into c from public.fee_charges where id = p_charge;
  if not found or c.status <> 'pending' then return; end if;
  select * into pl from public.players where id = c.player_id;
  for r in
    select s.u, s.mine from (
      select g.guardian_user_id as u, false as mine from public.guardian_player_links g
       where g.player_id = c.player_id and g.status = 'approved'
      union
      select pl.user_id, true where pl.user_id is not null and public.age_years(pl.birth_date) >= 18) s
    where (p_only is null or s.u = p_only)
      and not exists (select 1 from public.notifications n
                       where n.user_id = s.u and n.kind = 'fee_charge' and n.data->>'charge_id' = c.id::text)
  loop
    perform public._notify(r.u, 'fee_charge',
      case when r.mine then 'Tu mensualidad está disponible' else 'Mensualidad disponible' end,
      'Ya puedes pagar ' || public._fee_period_label(c.period)
        || case when r.mine then '' else ' de ' || trim(pl.first_name || ' ' || pl.last_name) end
        || ': ' || public._fee_money(c.amount) || '. Vence el ' || to_char(c.due_date, 'DD/MM/YYYY') || '.',
      jsonb_build_object('charge_id', c.id, 'team_id', c.team_id, 'player_id', c.player_id));
  end loop;
end $fn$;

-- Crea la mensualidad del mes si el equipo tiene monto y el DT marcó a ese jugador. [p_player] null = todos.
create or replace function public._fee_create_due(p_player uuid default null)
returns int language plpgsql security definer set search_path = public as $fn$
declare v_today date := public._today_pe(); v_period date := date_trunc('month', public._today_pe())::date; v_n int := 0; r record;
begin
  for r in
    insert into public.fee_charges (team_id, player_id, period, amount, due_date)
    select fp.team_id, fp.player_id, v_period, p.amount, greatest(v_period + (p.due_day - 1), v_today)
      from public.fee_players fp
      join public.fee_plans p on p.team_id = fp.team_id
      join public.team_players tp on tp.team_id = fp.team_id and tp.player_id = fp.player_id and tp.status = 'active'
     where fp.active and (p_player is null or fp.player_id = p_player)
    on conflict (team_id, player_id, period) do nothing
    returning id
  loop
    v_n := v_n + 1;
    perform public._fee_notify_charge(r.id);
  end loop;
  return v_n;
end $fn$;

-- Tarea diaria
create or replace function public._fee_daily()
returns int language plpgsql security definer set search_path = public as $fn$
declare v_n int; r record;
begin
  v_n := public._fee_create_due();
  -- Pendientes recientes de los que alguien aún no se enteró (p. ej. el vínculo se aprobó después)
  for r in select id from public.fee_charges where status = 'pending' and created_at > now() - interval '60 days' loop
    perform public._fee_notify_charge(r.id);
  end loop;
  return v_n;
end $fn$;

-- Lo mismo, solo para mí: la llama la app al abrirse
create or replace function public.fee_sync_mine()
returns void language plpgsql security definer set search_path = public as $fn$
declare r record;
begin
  if auth.uid() is null then return; end if;
  for r in
    select pl.id from public.players pl
     where public.is_guardian_of(pl.id) or (pl.user_id = auth.uid() and public.age_years(pl.birth_date) >= 18)
  loop
    perform public._fee_create_due(r.id);
  end loop;
  for r in
    select c.id from public.fee_charges c
     where c.status = 'pending' and c.created_at > now() - interval '60 days' and public.fee_can_pay(c.player_id)
  loop
    perform public._fee_notify_charge(r.id, auth.uid());
  end loop;
end $fn$;

-- Al marcar a un jugador como pagador, su mensualidad de este mes queda disponible en ese momento
create or replace function public.fee_set_player(p_team uuid, p_player uuid, p_enabled boolean)
returns void language plpgsql security definer set search_path = public as $fn$
begin
  if not public.is_team_manager(p_team) then
    raise exception 'Solo el DT o el administrador del equipo elige quién paga mensualidad';
  end if;
  if not exists (select 1 from public.team_players
                 where team_id = p_team and player_id = p_player and status = 'active') then
    raise exception 'El jugador no pertenece al plantel activo de este equipo';
  end if;
  insert into public.fee_players (team_id, player_id, active, updated_by)
  values (p_team, p_player, coalesce(p_enabled, false), auth.uid())
  on conflict (team_id, player_id) do update
    set active = excluded.active, updated_by = auth.uid(), updated_at = now();
  perform public.log_audit('fee_player_' || case when coalesce(p_enabled, false) then 'enabled' else 'disabled' end,
    'team', p_team, jsonb_build_object('player_id', p_player));
  -- Solo si el equipo ya cobró este mes: si no, el DT todavía lo está preparando (la tarea diaria lo hará)
  if coalesce(p_enabled, false) and exists (
       select 1 from public.fee_charges c where c.team_id = p_team and c.period = date_trunc('month', public._today_pe())::date) then
    perform public._fee_create_due(p_player);
  end if;
end $fn$;

do $do$
begin
  -- En Supabase se activa solo; en una base local sin pg_cron se omite (la app igual avisa al abrirse)
  if exists (select 1 from pg_available_extensions where name = 'pg_cron') then
    begin
      create extension if not exists pg_cron;
      perform cron.unschedule(jobid) from cron.job where jobname = 'sportpro-fees-daily';
      perform cron.schedule('sportpro-fees-daily', '0 13 * * *', 'select public._fee_daily()');   -- 8:00 a. m. en Lima
    exception when others then
      raise notice 'Sin tarea diaria de mensualidades: %', sqlerrm;
    end;
  end if;
end $do$;

-- ---------------------------------------------------------------------
-- 3. Mis seguidores y a quién sigo
-- ---------------------------------------------------------------------
create or replace function public.my_follow_list(p_list text, p_q text default '')
returns table (kind text, id uuid, name text, username text, photo text, detail text, i_follow boolean, can_follow boolean)
language sql stable security definer set search_path = public as $fn$
  with rows as (
    -- Quién me sigue (a mi cuenta o a mi ficha de jugador)
    select 'user'::text as kind, p.id, public._public_profile_name(p.id) as name, p.username, public._visible_photo(p.id) as photo,
           null::text as detail, exists (select 1 from public.profile_follows x where x.user_id = auth.uid() and x.target_id = p.id) as i_follow,
           public._is_club_person(p.id) as can_follow, s.at
      from (select u, max(created_at) as at from (
              select f.user_id as u, f.created_at from public.profile_follows f where f.target_id = auth.uid()
              union all
              select f.user_id, f.created_at from public.player_follows f join public.players pl on pl.id = f.player_id where pl.user_id = auth.uid()) q
             group by u) s
      join public.profiles p on p.id = s.u
     where p_list = 'followers'
    union all
    -- A quién sigo: personas, jugadores, clubes y equipos
    select 'user', p.id, public._public_profile_name(p.id), p.username, public._visible_photo(p.id), null, true, true, f.created_at
      from public.profile_follows f join public.profiles p on p.id = f.target_id
     where p_list = 'following' and f.user_id = auth.uid()
    union all
    select 'player', pl.id, public.player_display_name(pl.id), null, public._player_photo(pl.id), 'Jugador', true, true, f.created_at
      from public.player_follows f join public.players pl on pl.id = f.player_id
     where p_list = 'following' and f.user_id = auth.uid()
    union all
    select 'academy', a.id, a.name, null, a.crest_path, coalesce('Club · ' || nullif(a.city, ''), 'Club'), true, true, f.created_at
      from public.follows f join public.academies a on a.id = f.academy_id
     where p_list = 'following' and f.user_id = auth.uid()
    union all
    select 'team', t.id, t.name, null, t.crest_path, 'Equipo · ' || t.category, true, true, f.created_at
      from public.follows f join public.teams t on t.id = f.team_id
     where p_list = 'following' and f.user_id = auth.uid()
  )
  select r.kind, r.id, r.name, r.username, r.photo,
         coalesce(r.detail, (select string_agg(distinct a.name, ', ') from public.academy_memberships m join public.academies a on a.id = m.academy_id
                              where r.kind = 'user' and m.user_id = r.id and m.status = 'active' and m.role in ('adm', 'dt'))),
         r.i_follow, r.can_follow
    from rows r
   where auth.uid() is not null
     and r.name <> 'Cuenta eliminada'
     and not (r.kind = 'user' and public._blocked_pair(auth.uid(), r.id))
     and (trim(coalesce(p_q, '')) = '' or position(lower(trim(both '@ ' from p_q)) in lower(r.name || ' ' || coalesce(r.username, ''))) > 0)
   order by r.at desc limit 300
$fn$;

-- ---------------------------------------------------------------------
-- Permisos
-- ---------------------------------------------------------------------
revoke all on function public._fee_notify_charge(uuid, uuid), public._fee_create_due(uuid), public._fee_daily() from public, anon, authenticated;
revoke all on function public.my_matches(), public.fee_sync_mine(), public.fee_set_player(uuid, uuid, boolean), public.my_follow_list(text, text) from public, anon;
grant execute on function public.my_matches(), public.fee_sync_mine(), public.fee_set_player(uuid, uuid, boolean), public.my_follow_list(text, text) to authenticated;

commit;
