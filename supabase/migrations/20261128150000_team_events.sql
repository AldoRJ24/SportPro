-- =====================================================================
-- SportPro · Migración 025: eventos de equipo para el calendario.
--
--   El DT (o el administrador) publica en el calendario de UN equipo que dirige lo que toca:
--   la próxima sesión de entrenamiento, tiros al arco, técnica, táctica, físico, un amistoso,
--   una reunión… Es un CATÁLOGO cerrado de tipos (cada uno con su color en la app). Les llega a
--   los jugadores del equipo (y a sus apoderados) en su calendario y como notificación.
--
--   Reglas del proyecto: no se borra nada (un evento se CANCELA con motivo), solo se escribe por
--   funciones, y lo ven solo quienes son del equipo (staff, jugadores y sus apoderados).
--
-- Cómo ejecutarla: Supabase Dashboard → SQL Editor → pegar TODO → Run (transaccional).
-- =====================================================================
begin;

create table if not exists public.team_events (
  id            uuid primary key default gen_random_uuid(),
  team_id       uuid not null references public.teams(id) on delete cascade,
  kind          text not null check (kind in ('training','shooting','technique','tactics','physical',
                                              'goalkeepers','friendly','meeting','other')),
  title         text not null check (char_length(trim(title)) between 2 and 80),
  description   text check (description is null or char_length(description) <= 500),
  starts_at     timestamptz not null,
  ends_at       timestamptz,
  location      text check (location is null or char_length(location) <= 120),
  created_by    uuid references public.profiles(id),
  created_at    timestamptz not null default now(),
  cancelled_at  timestamptz,
  cancel_reason text,
  check (ends_at is null or ends_at > starts_at)
);
create index if not exists team_events_team_idx on public.team_events (team_id, starts_at);

alter table public.team_events enable row level security;
revoke all on public.team_events from anon, authenticated;

-- ¿Soy del equipo? (staff/administración, jugador con cuenta o apoderado de un jugador activo)
create or replace function public.is_team_member_or_family(p_team uuid)
returns boolean language sql stable security definer set search_path = public as $fn$
  select public.is_team_manager(p_team)
      or exists (select 1 from public.team_players tp join public.players pl on pl.id = tp.player_id
                  where tp.team_id = p_team and tp.status = 'active'
                    and (pl.user_id = auth.uid() or public.is_guardian_of(pl.id)))
$fn$;

-- Lectura directa (para Realtime); la app usa my_team_events
grant select on public.team_events to authenticated;
drop policy if exists team_events_select on public.team_events;
create policy team_events_select on public.team_events for select to authenticated
  using (public.is_team_member_or_family(team_id));

-- ---------------------------------------------------------------------
-- Publicar un evento (DT del equipo o administración). Avisa a jugadores y apoderados.
-- ---------------------------------------------------------------------
create or replace function public.team_event_create(
  p_team uuid, p_kind text, p_title text, p_description text, p_starts_at timestamptz,
  p_ends_at timestamptz default null, p_location text default null)
returns uuid language plpgsql security definer set search_path = public as $fn$
declare v_id uuid; v_team text; r record;
begin
  if auth.uid() is null then raise exception 'No autenticado'; end if;
  if not public.is_team_manager(p_team) then raise exception 'Solo el DT o la administración del equipo publica eventos'; end if;
  if p_starts_at is null or p_starts_at < now() - interval '1 hour' then raise exception 'El evento debe ser a futuro'; end if;
  if p_ends_at is not null and p_ends_at <= p_starts_at then raise exception 'La hora de fin debe ser después del inicio'; end if;

  insert into public.team_events (team_id, kind, title, description, starts_at, ends_at, location, created_by)
  values (p_team, p_kind, trim(p_title), nullif(trim(coalesce(p_description, '')), ''), p_starts_at, p_ends_at,
          nullif(trim(coalesce(p_location, '')), ''), auth.uid())
  returning id into v_id;

  select name into v_team from public.teams where id = p_team;
  for r in
    select distinct u from (
      select pl.user_id as u from public.team_players tp join public.players pl on pl.id = tp.player_id
       where tp.team_id = p_team and tp.status = 'active' and pl.user_id is not null
      union
      select g.guardian_user_id from public.team_players tp
        join public.guardian_player_links g on g.player_id = tp.player_id and g.status = 'approved'
       where tp.team_id = p_team and tp.status = 'active') x
    where u is distinct from auth.uid()
  loop
    perform public._notify(r.u, 'team_event', v_team || ': ' || trim(p_title),
      to_char(p_starts_at at time zone 'America/Lima', 'DD/MM "a las" HH24:MI')
        || coalesce(' · ' || nullif(trim(coalesce(p_location, '')), ''), '') || '. Revisa tu calendario.',
      jsonb_build_object('event_id', v_id, 'team_id', p_team));
  end loop;
  perform public.log_audit('team_event_created', 'team', p_team, jsonb_build_object('event_id', v_id, 'kind', p_kind));
  return v_id;
end $fn$;

-- Cancelar (no se borra: queda con motivo y se avisa)
create or replace function public.team_event_cancel(p_event uuid, p_reason text)
returns void language plpgsql security definer set search_path = public as $fn$
declare e public.team_events%rowtype; v_team text; r record;
begin
  select * into e from public.team_events where id = p_event for update;
  if not found then raise exception 'Evento no encontrado'; end if;
  if not public.is_team_manager(e.team_id) then raise exception 'Solo el DT o la administración del equipo puede cancelarlo'; end if;
  if e.cancelled_at is not null then raise exception 'Ya estaba cancelado'; end if;
  if char_length(trim(coalesce(p_reason, ''))) < 3 then raise exception 'Escribe el motivo'; end if;
  update public.team_events set cancelled_at = now(), cancel_reason = trim(p_reason) where id = e.id;
  select name into v_team from public.teams where id = e.team_id;
  for r in
    select distinct u from (
      select pl.user_id as u from public.team_players tp join public.players pl on pl.id = tp.player_id
       where tp.team_id = e.team_id and tp.status = 'active' and pl.user_id is not null
      union
      select g.guardian_user_id from public.team_players tp
        join public.guardian_player_links g on g.player_id = tp.player_id and g.status = 'approved'
       where tp.team_id = e.team_id and tp.status = 'active') x
    where u is distinct from auth.uid()
  loop
    perform public._notify(r.u, 'team_event_cancelled', v_team || ': se canceló «' || e.title || '»',
      'Motivo: ' || trim(p_reason), jsonb_build_object('event_id', e.id, 'team_id', e.team_id));
  end loop;
  perform public.log_audit('team_event_cancelled', 'team', e.team_id, jsonb_build_object('event_id', e.id, 'reason', p_reason));
end $fn$;

-- Eventos de mis equipos entre dos fechas (para el calendario)
create or replace function public.my_team_events(p_from timestamptz, p_to timestamptz)
returns table (id uuid, team_id uuid, team_name text, team_category text, kind text, title text, description text,
               starts_at timestamptz, ends_at timestamptz, location text, created_by_name text,
               cancelled boolean, cancel_reason text, can_manage boolean)
language sql stable security definer set search_path = public as $fn$
  select e.id, t.id, t.name, t.category, e.kind, e.title, e.description, e.starts_at, e.ends_at, e.location,
         public._profile_name(e.created_by), e.cancelled_at is not null, e.cancel_reason,
         public.is_team_manager(e.team_id)
  from public.team_events e join public.teams t on t.id = e.team_id
  where e.starts_at >= p_from and e.starts_at < p_to and public.is_team_member_or_family(e.team_id)
  order by e.starts_at
  limit 500
$fn$;

revoke execute on function public.is_team_member_or_family(uuid), public.team_event_create(uuid, text, text, text, timestamptz, timestamptz, text),
  public.team_event_cancel(uuid, text), public.my_team_events(timestamptz, timestamptz) from public, anon;
grant execute on function public.is_team_member_or_family(uuid), public.team_event_create(uuid, text, text, text, timestamptz, timestamptz, text),
  public.team_event_cancel(uuid, text), public.my_team_events(timestamptz, timestamptz) to authenticated;

commit;
