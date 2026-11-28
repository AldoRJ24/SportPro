-- =====================================================================
-- SportPro · Migración 027: choques de horario y cancelación de partidos de común acuerdo.
--
--   1. CHOQUES DE HORARIO: un equipo no puede tener dos partidos (ni desafíos o propuestas
--      pendientes) que se crucen. Cada partido ocupa sus dos tiempos + 15 min de descanso, y se
--      deja 1 hora de margen entre uno y otro (traslado, calentamiento). Se valida en el
--      servidor al crear o reprogramar un partido y al enviar un desafío o propuesta.
--   2. CANCELAR UN PARTIDO CONFIRMADO:
--      - Si lo deciden dos entrenadores distintos (desafío o propuesta aceptados), uno PIDE la
--        cancelación con motivo y el otro la ACEPTA o la RECHAZA. Solo con los dos de acuerdo
--        el partido pasa a «cancelado».
--      - Si es contra un rival externo, o los dos equipos los dirige la misma persona, quien lo
--        decide lo cancela directo (con motivo).
--      - Antes de confirmarse, una propuesta o desafío se cancela con challenge_cancel (ya existía).
--   Nada se borra: el partido queda «cancelado», con su motivo, y se avisa a los convocados.
--
-- Cómo ejecutarla: Supabase Dashboard → SQL Editor → pegar TODO → Run (transaccional).
-- =====================================================================
begin;

-- ---------------------------------------------------------------------
-- 1. Choques de horario
-- ---------------------------------------------------------------------
-- Minutos que «ocupa» un partido: dos tiempos + descanso
create or replace function public._match_span(p_half int)
returns interval language sql immutable set search_path = public as $fn$
  select make_interval(mins => coalesce(p_half, 25) * 2 + 15)
$fn$;

-- Primer choque de un equipo con el horario dado (texto para el mensaje) o null si está libre.
-- Ignora un partido y/o un desafío concretos (el que se está editando o el que se confirma).
create or replace function public._team_conflict(p_team uuid, p_start timestamptz, p_half int,
                                                  p_skip_match uuid default null, p_skip_challenge uuid default null)
returns text language sql stable security definer set search_path = public as $fn$
  select x.what from (
    select 'ya tiene un partido el ' || to_char(m.scheduled_at at time zone 'America/Lima', 'DD/MM "a las" HH24:MI') as what,
           m.scheduled_at as at
      from public.matches m
     where p_team in (m.home_team_id, m.away_team_id)
       and m.status in ('scheduled', 'live', 'halftime')
       and m.id is distinct from p_skip_match
       -- se cruzan si cada uno empieza antes de que el otro termine (+1 h de margen)
       and m.scheduled_at < p_start + public._match_span(p_half) + interval '1 hour'
       and p_start < m.scheduled_at + public._match_span(m.half_minutes) + interval '1 hour'
    union all
    select 'ya tiene un desafío o propuesta pendiente el ' || to_char(c.scheduled_at at time zone 'America/Lima', 'DD/MM "a las" HH24:MI'),
           c.scheduled_at
      from public.match_challenges c
     where p_team in (c.home_team_id, c.away_team_id)
       and c.status = 'pending' and c.scheduled_at >= now()
       and c.id is distinct from p_skip_challenge
       and c.scheduled_at < p_start + public._match_span(p_half) + interval '1 hour'
       and p_start < c.scheduled_at + public._match_span(c.half_minutes) + interval '1 hour'
  ) x order by x.at limit 1
$fn$;

-- Partidos: al crear o cambiar fecha/duración, ningún equipo puede estar ocupado.
-- Si el partido nace de un desafío aceptado, ese mismo desafío (mismos equipos y hora) no cuenta.
create or replace function public.trg_matches_no_overlap()
returns trigger language plpgsql security definer set search_path = public as $fn$
declare v_conf text; v_skip uuid; v_team uuid;
begin
  if new.status <> 'scheduled' then return new; end if;
  if tg_op = 'UPDATE' and new.scheduled_at = old.scheduled_at and new.half_minutes = old.half_minutes then return new; end if;
  select id into v_skip from public.match_challenges
   where status = 'pending' and home_team_id = new.home_team_id and away_team_id is not distinct from new.away_team_id
     and scheduled_at = new.scheduled_at limit 1;
  foreach v_team in array array[new.home_team_id, new.away_team_id] loop
    continue when v_team is null;
    v_conf := public._team_conflict(v_team, new.scheduled_at, new.half_minutes, new.id, v_skip);
    if v_conf is not null then
      raise exception '% %: elige otro horario', (select name from public.teams where id = v_team), v_conf;
    end if;
  end loop;
  return new;
end $fn$;
drop trigger if exists trg_matches_no_overlap on public.matches;
create trigger trg_matches_no_overlap before insert or update of scheduled_at, half_minutes on public.matches
  for each row execute function public.trg_matches_no_overlap();

-- Desafíos y propuestas: lo mismo al enviarlos
create or replace function public.trg_challenges_no_overlap()
returns trigger language plpgsql security definer set search_path = public as $fn$
declare v_conf text; v_team uuid;
begin
  foreach v_team in array array[new.home_team_id, new.away_team_id] loop
    v_conf := public._team_conflict(v_team, new.scheduled_at, new.half_minutes, null, new.id);
    if v_conf is not null then
      raise exception '% %: elige otro horario', (select name from public.teams where id = v_team), v_conf;
    end if;
  end loop;
  return new;
end $fn$;
drop trigger if exists trg_challenges_no_overlap on public.match_challenges;
create trigger trg_challenges_no_overlap before insert on public.match_challenges
  for each row execute function public.trg_challenges_no_overlap();

-- ---------------------------------------------------------------------
-- 2. Cancelación de común acuerdo
-- ---------------------------------------------------------------------
create table if not exists public.match_cancel_requests (
  id            uuid primary key default gen_random_uuid(),
  match_id      uuid not null references public.matches(id) on delete cascade,
  requested_by  uuid not null references public.profiles(id),
  requester_side text not null check (requester_side in ('home','away')),
  reason        text not null check (char_length(trim(reason)) between 3 and 300),
  status        text not null default 'pending' check (status in ('pending','accepted','rejected','withdrawn')),
  decided_by    uuid references public.profiles(id),
  decided_at    timestamptz,
  created_at    timestamptz not null default now()
);
-- Una sola solicitud pendiente por partido
create unique index if not exists match_cancel_requests_one_pending on public.match_cancel_requests (match_id) where status = 'pending';
alter table public.match_cancel_requests enable row level security;
revoke all on public.match_cancel_requests from anon, authenticated;

-- ¿Hacen falta dos entrenadores para cancelar? Sí, si el rival es un equipo registrado y no
-- decido yo por los dos lados.
create or replace function public._match_needs_agreement(m public.matches)
returns boolean language sql stable security definer set search_path = public as $fn$
  select m.away_team_id is not null
     and not (public.is_side_decider(m.home_team_id) and public.is_side_decider(m.away_team_id))
$fn$;

-- Pasa el partido a «cancelado», guarda el motivo en la auditoría y avisa a staff y convocados
create or replace function public._match_do_cancel(p_match uuid, p_reason text)
returns void language plpgsql security definer set search_path = public as $fn$
declare m public.matches%rowtype; v_title text; r record;
begin
  select * into m from public.matches where id = p_match for update;
  update public.matches set status = 'cancelled' where id = p_match;
  v_title := (select name from public.teams where id = m.home_team_id) || ' vs '
             || coalesce((select name from public.teams where id = m.away_team_id), m.away_external_name, 'rival');
  for r in
    select distinct u from (
      select s.user_id as u from public.team_staff s where s.team_id in (m.home_team_id, m.away_team_id)
      union
      select pl.user_id from public.match_callups c join public.players pl on pl.id = c.player_id
       where c.match_id = p_match and pl.user_id is not null
      union
      select g.guardian_user_id from public.match_callups c
        join public.guardian_player_links g on g.player_id = c.player_id and g.status = 'approved'
       where c.match_id = p_match) x
    where u is distinct from auth.uid()
  loop
    perform public._notify(r.u, 'match_cancelled', 'Partido cancelado',
      v_title || ' del ' || to_char(m.scheduled_at at time zone 'America/Lima', 'DD/MM "a las" HH24:MI') || ' se canceló. Motivo: ' || trim(p_reason),
      jsonb_build_object('match_id', p_match));
  end loop;
  perform public.log_audit('match_cancelled', 'match', p_match, jsonb_build_object('reason', trim(p_reason)));
end $fn$;

-- Pedir (o hacer, si no hace falta acuerdo) la cancelación. Devuelve 'cancelled' o 'requested'.
create or replace function public.match_cancel(p_match uuid, p_reason text)
returns text language plpgsql security definer set search_path = public as $fn$
declare m public.matches%rowtype; v_side text; v_other uuid;
begin
  select * into m from public.matches where id = p_match for update;
  if not found then raise exception 'Partido no encontrado'; end if;
  if m.status <> 'scheduled' then raise exception 'Solo se cancela un partido que aún no empezó'; end if;
  if char_length(trim(coalesce(p_reason, ''))) < 3 then raise exception 'Escribe el motivo'; end if;
  v_side := case when public.is_side_decider(m.home_team_id) then 'home'
                 when m.away_team_id is not null and public.is_side_decider(m.away_team_id) then 'away' end;
  if v_side is null then raise exception 'Solo el entrenador de uno de los equipos puede cancelar el partido'; end if;

  if not public._match_needs_agreement(m) then
    perform public._match_do_cancel(p_match, p_reason);
    return 'cancelled';
  end if;
  if exists (select 1 from public.match_cancel_requests where match_id = p_match and status = 'pending') then
    raise exception 'Ya hay una solicitud de cancelación pendiente para este partido';
  end if;
  insert into public.match_cancel_requests (match_id, requested_by, requester_side, reason)
  values (p_match, auth.uid(), v_side, trim(p_reason));
  v_other := case v_side when 'home' then m.away_team_id else m.home_team_id end;
  perform public._challenge_notify_team(v_other, 'match_cancel_request', 'Piden cancelar un partido',
    public._profile_name(auth.uid()) || ' quiere cancelar '
      || (select name from public.teams where id = m.home_team_id) || ' vs ' || (select name from public.teams where id = m.away_team_id)
      || ' del ' || to_char(m.scheduled_at at time zone 'America/Lima', 'DD/MM "a las" HH24:MI') || '. Motivo: ' || trim(p_reason)
      || '. Acepta o rechaza en el partido.',
    jsonb_build_object('match_id', p_match));
  perform public.log_audit('match_cancel_requested', 'match', p_match, jsonb_build_object('reason', trim(p_reason)));
  return 'requested';
end $fn$;

-- El otro entrenador acepta (se cancela) o rechaza (el partido sigue). Quien la pidió puede retirarla.
create or replace function public.match_cancel_respond(p_match uuid, p_accept boolean)
returns void language plpgsql security definer set search_path = public as $fn$
declare r public.match_cancel_requests%rowtype; m public.matches%rowtype; v_other uuid; v_me_other boolean;
begin
  select * into r from public.match_cancel_requests where match_id = p_match and status = 'pending' for update;
  if not found then raise exception 'No hay una solicitud de cancelación pendiente'; end if;
  select * into m from public.matches where id = p_match for update;
  v_other := case r.requester_side when 'home' then m.away_team_id else m.home_team_id end;
  v_me_other := public.is_side_decider(v_other);
  -- Quien la pidió solo puede retirarla (p_accept = false)
  if r.requested_by = auth.uid() and not v_me_other then
    if p_accept then raise exception 'La tiene que aceptar el otro entrenador'; end if;
    update public.match_cancel_requests set status = 'withdrawn', decided_by = auth.uid(), decided_at = now() where id = r.id;
    return;
  end if;
  if not v_me_other then raise exception 'Solo el entrenador del otro equipo puede responder'; end if;
  if m.status <> 'scheduled' then raise exception 'El partido ya empezó o terminó'; end if;
  update public.match_cancel_requests
     set status = case when p_accept then 'accepted' else 'rejected' end, decided_by = auth.uid(), decided_at = now()
   where id = r.id;
  if p_accept then
    perform public._match_do_cancel(p_match, r.reason);
  else
    perform public._notify(r.requested_by, 'match_cancel_rejected', 'No se canceló el partido',
      public._profile_name(auth.uid()) || ' prefiere jugar el partido: sigue en pie.', jsonb_build_object('match_id', p_match));
    perform public.log_audit('match_cancel_rejected', 'match', p_match, '{}'::jsonb);
  end if;
end $fn$;

-- Lo que la pantalla del partido necesita para mostrar los botones
create or replace function public.match_cancel_state(p_match uuid)
returns jsonb language plpgsql stable security definer set search_path = public as $fn$
declare m public.matches%rowtype; r public.match_cancel_requests%rowtype; v_mine boolean;
begin
  select * into m from public.matches where id = p_match;
  if not found then return null; end if;
  v_mine := public.is_side_decider(m.home_team_id) or (m.away_team_id is not null and public.is_side_decider(m.away_team_id));
  select * into r from public.match_cancel_requests where match_id = p_match and status = 'pending';
  return jsonb_build_object(
    'can_cancel', v_mine and m.status = 'scheduled' and r.id is null,
    'needs_agreement', public._match_needs_agreement(m),
    'pending', r.id is not null,
    'reason', r.reason,
    'requested_by_name', case when r.id is not null then public._profile_name(r.requested_by) end,
    'requested_by_me', r.requested_by = auth.uid(),
    'can_respond', r.id is not null and m.status = 'scheduled' and public.is_side_decider(
        case r.requester_side when 'home' then m.away_team_id else m.home_team_id end));
end $fn$;

revoke execute on function public.trg_matches_no_overlap(), public.trg_challenges_no_overlap() from public, anon, authenticated;
revoke execute on function public._match_span(int), public._team_conflict(uuid, timestamptz, int, uuid, uuid),
  public._match_needs_agreement(public.matches), public._match_do_cancel(uuid, text) from public, anon, authenticated;
revoke execute on function public.match_cancel(uuid, text), public.match_cancel_respond(uuid, boolean),
  public.match_cancel_state(uuid) from public, anon;
grant execute on function public.match_cancel(uuid, text), public.match_cancel_respond(uuid, boolean),
  public.match_cancel_state(uuid) to authenticated;

commit;
