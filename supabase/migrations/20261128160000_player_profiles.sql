-- =====================================================================
-- SportPro · Migración 026: perfil del jugador, seguidores y «me gusta» en comentarios.
--
--   1. PERFIL: player_profile(jugador) devuelve en una sola llamada lo público del jugador
--      (nombre, posición, equipos con dorsal, estadísticas, % de victorias, seguidores,
--      seguidos y «me gusta» recibidos) y, solo a quien corresponde, sus datos físicos.
--      Privacidad de menores (regla del proyecto): para quien no es su apoderado ni su staff,
--      un menor aparece como «Nombre I.», sin foto y SIN datos físicos.
--   2. DATOS FÍSICOS: talla, peso, sexo y pie hábil. Los edita el apoderado o el staff del
--      equipo; el propio jugador solo si es mayor de edad.
--   3. SEGUIR JUGADORES: cualquiera que tenga cuenta puede seguir a un jugador (como a un
--      equipo). El jugador ve cuántos lo siguen y a cuántos sigue (si tiene cuenta).
--   4. «ME GUSTA» EN COMENTARIOS: los «me gusta» que reciben los comentarios de un jugador
--      suman en su perfil.
--
-- Cómo ejecutarla: Supabase Dashboard → SQL Editor → pegar TODO → Run (transaccional).
-- =====================================================================
begin;

-- ---------------------------------------------------------------------
-- 1. Datos físicos (tabla privada que ya existía: se agregan sexo y pie hábil)
-- ---------------------------------------------------------------------
alter table public.player_private_data add column if not exists sex text
  check (sex is null or sex in ('M','F','X'));
alter table public.player_private_data add column if not exists dominant_foot text
  check (dominant_foot is null or dominant_foot in ('right','left','both'));

-- ¿Puedo editar los datos físicos? apoderado, staff/administración del equipo, o el jugador adulto
create or replace function public.can_edit_player_body(p_player uuid)
returns boolean language sql stable security definer set search_path = public as $fn$
  select public.is_platform_admin()
      or public.is_guardian_of(p_player)
      or exists (select 1 from public.team_players tp where tp.player_id = p_player and tp.status = 'active'
                   and public.is_team_manager(tp.team_id))
      or exists (select 1 from public.players pl where pl.id = p_player and pl.user_id = auth.uid()
                   and public.age_years(pl.birth_date) >= 18)
$fn$;

create or replace function public.player_body_update(p_player uuid, p_height_cm numeric, p_weight_kg numeric,
                                                      p_sex text, p_foot text)
returns void language plpgsql security definer set search_path = public as $fn$
begin
  if not public.can_edit_player_body(p_player) then
    raise exception 'Solo el apoderado, el entrenador o el propio jugador (si es mayor de edad) pueden editar estos datos';
  end if;
  if p_height_cm is not null and p_height_cm not between 80 and 230 then raise exception 'La talla debe estar entre 80 y 230 cm'; end if;
  if p_weight_kg is not null and p_weight_kg not between 15 and 200 then raise exception 'El peso debe estar entre 15 y 200 kg'; end if;
  insert into public.player_private_data (player_id, height_cm, weight_kg, sex, dominant_foot, updated_at)
  values (p_player, p_height_cm, p_weight_kg, p_sex, p_foot, now())
  on conflict (player_id) do update
     set height_cm = excluded.height_cm, weight_kg = excluded.weight_kg, sex = excluded.sex,
         dominant_foot = excluded.dominant_foot, updated_at = now();
  perform public.log_audit('player_body_updated', 'player', p_player, '{}'::jsonb);
end $fn$;

-- ---------------------------------------------------------------------
-- 2. Seguir jugadores
-- ---------------------------------------------------------------------
create table if not exists public.player_follows (
  user_id    uuid not null references public.profiles(id) on delete cascade,
  player_id  uuid not null references public.players(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (user_id, player_id)
);
create index if not exists player_follows_player_idx on public.player_follows (player_id);
alter table public.player_follows enable row level security;
revoke all on public.player_follows from anon, authenticated;

create or replace function public.toggle_player_follow(p_player uuid)
returns jsonb language plpgsql security definer set search_path = public as $fn$
declare v_following boolean; v_owner uuid;
begin
  if auth.uid() is null then raise exception 'No autenticado'; end if;
  select user_id into v_owner from public.players where id = p_player;
  if not found then raise exception 'Jugador no encontrado'; end if;
  if v_owner = auth.uid() then raise exception 'No puedes seguirte a ti mismo'; end if;
  delete from public.player_follows where user_id = auth.uid() and player_id = p_player;
  if found then
    v_following := false;
  else
    insert into public.player_follows (user_id, player_id) values (auth.uid(), p_player);
    v_following := true;
    if v_owner is not null then
      perform public._notify(v_owner, 'player_follow', 'Nuevo seguidor',
        public._public_profile_name(auth.uid()) || ' empezó a seguirte.', jsonb_build_object('player_id', p_player));
    end if;
  end if;
  return jsonb_build_object('following', v_following,
    'followers', (select count(*) from public.player_follows where player_id = p_player));
end $fn$;

-- ---------------------------------------------------------------------
-- 3. «Me gusta» en comentarios
-- ---------------------------------------------------------------------
create table if not exists public.post_comment_likes (
  comment_id uuid not null references public.post_comments(id) on delete cascade,
  user_id    uuid not null references public.profiles(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (comment_id, user_id)
);
alter table public.post_comment_likes enable row level security;
revoke all on public.post_comment_likes from anon, authenticated;

create or replace function public.toggle_comment_like(p_comment uuid)
returns jsonb language plpgsql security definer set search_path = public as $fn$
declare c public.post_comments%rowtype; v_liked boolean;
begin
  if auth.uid() is null then raise exception 'No autenticado'; end if;
  select * into c from public.post_comments where id = p_comment;
  if not found or c.deleted_at is not null then raise exception 'Ese comentario ya no está disponible'; end if;
  if not public.can_view_post(c.match_id) then raise exception 'Publicación no disponible'; end if;
  delete from public.post_comment_likes where comment_id = p_comment and user_id = auth.uid();
  if found then v_liked := false;
  else
    insert into public.post_comment_likes (comment_id, user_id) values (p_comment, auth.uid());
    v_liked := true;
  end if;
  return jsonb_build_object('liked', v_liked, 'likes', (select count(*) from public.post_comment_likes where comment_id = p_comment));
end $fn$;

-- Comentarios: ahora con sus «me gusta» (versión vigente; antes estaba en la 022)
drop function if exists public.get_post_comments(uuid);
create function public.get_post_comments(p_match uuid)
returns table (id uuid, user_id uuid, author_name text, author_avatar text, body text,
               created_at timestamptz, is_mine boolean, can_delete boolean,
               can_report boolean, reported_by_me boolean, likes int, liked boolean)
language sql stable security definer set search_path = public as $fn$
  select c.id, c.user_id, public._public_profile_name(c.user_id), p.avatar_path, c.body, c.created_at,
         c.user_id = auth.uid(),
         c.user_id = auth.uid() or public.can_moderate_post(c.match_id),
         c.user_id <> auth.uid(),
         exists (select 1 from public.comment_reports r where r.comment_id = c.id and r.reporter_id = auth.uid()),
         (select count(*) from public.post_comment_likes l where l.comment_id = c.id)::int,
         exists (select 1 from public.post_comment_likes l where l.comment_id = c.id and l.user_id = auth.uid())
  from public.post_comments c
  left join public.profiles p on p.id = c.user_id
  where c.match_id = p_match and c.deleted_at is null and public.can_view_post(p_match)
  order by c.created_at asc
  limit 300
$fn$;

-- ---------------------------------------------------------------------
-- 4. Perfil del jugador (todo en una llamada)
-- ---------------------------------------------------------------------
create or replace function public.player_profile(p_player uuid)
returns jsonb language plpgsql stable security definer set search_path = public as $fn$
declare
  pl public.players%rowtype; v_private boolean; v_adult boolean; v_body jsonb; v_stats jsonb; v_rec jsonb;
begin
  select * into pl from public.players where id = p_player;
  if not found then raise exception 'Jugador no encontrado'; end if;
  v_private := public.can_view_player_private(p_player);
  v_adult := public.age_years(pl.birth_date) >= 18;

  -- Estadísticas de partidos finalizados (eventos activos)
  with ev as (
    select e.*, t.code, coalesce(e.payload->>'own_goal', 'false') = 'true' as own
    from public.match_events e join public.event_types t on t.id = e.event_type_id
    join public.matches m on m.id = e.match_id
    where m.status = 'finished' and e.status = 'active')
  select jsonb_build_object(
    'goals', (select count(*) from ev where ev.player_id = p_player and not ev.own
               and (ev.code = 'goal' or (ev.code = 'penalty' and ev.payload->>'result' = 'converted'))),
    'assists', (select count(*) from ev where ev.code = 'goal' and not ev.own and ev.payload->>'assist_player_id' = p_player::text),
    'yellow_cards', (select count(*) from ev where ev.player_id = p_player and ev.code = 'yellow_card'),
    'red_cards', (select count(*) from ev where ev.player_id = p_player and ev.code = 'red_card'),
    'saves', (select count(*) from ev where ev.player_id = p_player and ev.code = 'save'))
  into v_stats;

  -- Récord: partidos finalizados en los que estuvo en la alineación, desde el lado de su equipo
  select jsonb_build_object(
    'played', count(*),
    'wins', count(*) filter (where (l.team_side = 'home' and m.home_score > m.away_score) or (l.team_side = 'away' and m.away_score > m.home_score)),
    'draws', count(*) filter (where m.home_score = m.away_score),
    'losses', count(*) filter (where (l.team_side = 'home' and m.home_score < m.away_score) or (l.team_side = 'away' and m.away_score < m.home_score)))
  into v_rec
  from (select distinct match_id, team_side from public.match_lineup_players where player_id = p_player) l
  join public.matches m on m.id = l.match_id
  where m.status = 'finished';

  -- Datos físicos: adultos (públicos) o quien puede ver lo privado del menor
  if v_adult or v_private then
    select jsonb_build_object('height_cm', d.height_cm, 'weight_kg', d.weight_kg, 'sex', d.sex, 'foot', d.dominant_foot)
      into v_body from public.player_private_data d where d.player_id = p_player;
  end if;

  return jsonb_build_object(
    'id', pl.id,
    'name', public.player_display_name(p_player),
    'photo', public._player_photo(p_player),
    'position', pl.position,
    'age', case when v_adult or v_private then public.age_years(pl.birth_date) end,
    'is_minor', not v_adult,
    'has_account', pl.user_id is not null,
    'is_me', pl.user_id = auth.uid(),
    'teams', coalesce((select jsonb_agg(jsonb_build_object('team_id', t.id, 'name', t.name, 'category', t.category,
                          'jersey', tp.jersey_number, 'academy', a.name, 'crest', a.crest_path) order by t.name)
                        from public.team_players tp join public.teams t on t.id = tp.team_id
                        join public.academies a on a.id = t.academy_id
                        where tp.player_id = p_player and tp.status = 'active'), '[]'::jsonb),
    'stats', v_stats,
    'record', v_rec,
    'win_rate', case when (v_rec->>'played')::int > 0
                     then round(100.0 * (v_rec->>'wins')::int / (v_rec->>'played')::int) end,
    'followers', (select count(*) from public.player_follows f where f.player_id = p_player),
    'following', case when pl.user_id is null then null else
                   (select count(*) from public.player_follows f where f.user_id = pl.user_id)
                   + (select count(*) from public.follows f where f.user_id = pl.user_id) end,
    'likes', case when pl.user_id is null then 0 else
               (select count(*) from public.post_comment_likes l join public.post_comments c on c.id = l.comment_id
                 where c.user_id = pl.user_id and c.deleted_at is null) end,
    'i_follow', exists (select 1 from public.player_follows f where f.player_id = p_player and f.user_id = auth.uid()),
    'can_edit', public.can_edit_player_body(p_player),
    'body', v_body);
end $fn$;

-- ---------------------------------------------------------------------
-- 5. Permisos
-- ---------------------------------------------------------------------
revoke execute on function public.can_edit_player_body(uuid), public.player_body_update(uuid, numeric, numeric, text, text),
  public.toggle_player_follow(uuid), public.toggle_comment_like(uuid), public.get_post_comments(uuid),
  public.player_profile(uuid) from public, anon;
grant execute on function public.can_edit_player_body(uuid), public.player_body_update(uuid, numeric, numeric, text, text),
  public.toggle_player_follow(uuid), public.toggle_comment_like(uuid), public.get_post_comments(uuid),
  public.player_profile(uuid) to authenticated;

commit;
