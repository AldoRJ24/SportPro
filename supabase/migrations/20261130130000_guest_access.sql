-- =====================================================================
-- SportPro · Migración 037: entrar como invitado y compartir publicaciones.
--
--   Quien no tiene cuenta (rol anon) puede MIRAR lo público de la comunidad; para participar, se registra.
--     · Sí: publicaciones para «Todos», clubes verificados y sus equipos, entrenadores y administradores
--       (adultos), hashtags y partidos públicos.
--     · No: comentarios, historias, jugadores, apoderados, alineaciones, dónde se jugará un partido, ni nada
--       que escriba. Los jugadores son menores: no salen de la app sin cuenta.
--   anon sigue SIN permisos sobre tablas: solo se amplía la lista cerrada de funciones que puede ejecutar.
--   Compartir: la página del enlace usa estas mismas funciones; solo muestra lo que cualquiera puede ver.
--
-- Cómo ejecutarla: Supabase Dashboard → SQL Editor → pegar TODO → Run (transaccional e idempotente).
-- =====================================================================
begin;

-- ---------------------------------------------------------------------
-- 1. Qué publicaciones ve un invitado: solo las de audiencia «Todos» de un club verificado
-- ---------------------------------------------------------------------
create or replace function public._guest_can_view_post(p_post uuid)
returns boolean language sql stable security definer set search_path = public as $fn$
  select exists (
      select 1 from public.posts p
       where p.id = p_post and p.kind <> 'summary' and p.deleted_at is null and p.audience = 'public'
         and public.academy_is_verified(p.academy_id))
    or exists (
      select 1 from public.match_summaries s join public.matches m on m.id = s.match_id
       where s.match_id = p_post and s.status = 'approved' and s.visibility = 'public'
         and public.academy_is_verified(m.academy_id))
$fn$;

-- Con sesión es exactamente la regla de la migración 034; sin sesión, la de invitado
create or replace function public.can_view_post(p_match uuid)
returns boolean language sql stable security definer set search_path = public as $fn$
  select case when auth.uid() is null then public._guest_can_view_post(p_match) else (
    exists (
      select 1 from public.posts p
      where p.id = p_match and p.kind <> 'summary' and p.deleted_at is null and (
        p.author_id = auth.uid()
        or public.is_platform_admin()
        or public.has_academy_role(p.academy_id, 'adm')
        or (not public._blocked_pair(auth.uid(), p.author_id)
            and public._audience_ok(p.audience, p.author_id, p.academy_id, p.team_id))))
    -- Resumen de partido aprobado (igual que en la migración 006)
    or exists (
      select 1 from public.match_summaries s join public.matches m on m.id = s.match_id
      where s.match_id = p_match and s.status = 'approved' and (
        public.is_platform_admin()
        or public.is_match_manager(m.id)
        or s.visibility = 'public'
        or public.is_team_staff(m.home_team_id)
        or exists (select 1 from public.team_players tp
                   where tp.team_id = m.home_team_id and tp.status = 'active'
                     and (public.is_guardian_of(tp.player_id)
                          or exists (select 1 from public.players pl where pl.id = tp.player_id and pl.user_id = auth.uid())))
        or (s.visibility = 'academy' and (
              public.is_academy_member(m.academy_id)
              or (m.away_team_id is not null and public.is_academy_member(public.team_academy(m.away_team_id)))))))) end
$fn$;

-- Archivos: los de una publicación para todos (las historias piden cuenta: can_view_story no cambia)
drop policy if exists post_media_guest_select on storage.objects;
create policy post_media_guest_select on storage.objects for select to anon
  using (bucket_id = 'post-media' and public.can_view_post_file(name));

-- ---------------------------------------------------------------------
-- 2. Perfiles: clubes, equipos y personas con cargo. De nadie más.
-- ---------------------------------------------------------------------
create or replace function public.public_profile(p_kind text, p_id uuid)
returns jsonb language plpgsql stable security definer set search_path = public as $fn$
declare v jsonb; v_mine boolean := false; v_guest boolean := auth.uid() is null;
begin
  if v_guest then
    if p_kind = 'user' and not public._is_club_person(p_id) then raise exception 'Regístrate para ver este perfil'; end if;
    v := public._public_profile(p_kind, p_id);
    -- Lo que depende de quién mira. «Seguir» se muestra: al tocarlo, la app pide registrarse
    return v || jsonb_build_object('is_me', false, 'can_edit', false, 'can_follow', true, 'i_follow', false,
      'i_blocked', false, 'can_block', false, 'player_id', null, 'live_match_id', null,
      'username', case when p_kind = 'user' then (select username from public.profiles where id = p_id) end);
  end if;
  if p_kind = 'user' and p_id is distinct from auth.uid() then
    if exists (select 1 from public.user_blocks where blocker_id = p_id and blocked_id = auth.uid()) and not public.is_platform_admin() then
      raise exception 'Perfil no disponible';
    end if;
    v_mine := exists (select 1 from public.user_blocks where blocker_id = auth.uid() and blocked_id = p_id);
  end if;
  v := public._public_profile(p_kind, p_id);
  if p_kind = 'user' then
    v := v || jsonb_build_object('i_blocked', v_mine, 'can_block', p_id is distinct from auth.uid(),
      'username', (select username from public.profiles where id = p_id));
    if v_mine then v := v || jsonb_build_object('can_follow', false, 'posts', 0); end if;
  end if;
  return v;
end $fn$;

-- _public_profile exigía sesión: ahora eso lo decide public_profile (la interna no es ejecutable desde la app)
do $do$
declare d text := pg_get_functiondef('public._public_profile(text, uuid)'::regprocedure);
begin
  d := replace(d, 'if v_me is null then raise exception ''No autenticado''; end if;', '-- Sin sesión: lo filtra public_profile (migración 037)');
  if d not like '%lo filtra public_profile (migración 037)%' then raise exception 'No se encontró la comprobación de sesión de _public_profile'; end if;
  execute d;
end $do$;

create or replace function public.search_people(p_q text)
returns table (user_id uuid, name text, username text, photo text, detail text)
language sql stable security definer set search_path = public as $fn$
  with q as (select replace(replace(replace(lower(trim(both '@ ' from coalesce(p_q, ''))), '\', ''), '%', ''), '_', '\_') as t)
  select p.id, public._public_profile_name(p.id), p.username, public._visible_photo(p.id),
         (select string_agg(distinct a.name, ', ') from public.academies a
           where exists (select 1 from public.academy_memberships m where m.user_id = p.id and m.academy_id = a.id
                          and m.status = 'active' and m.role in ('adm', 'dt')))
  from public.profiles p, q
  where char_length(q.t) >= 2 and p.id is distinct from auth.uid()
    and p.full_name <> 'Cuenta eliminada'
    -- Sin sesión, solo personas con cargo en un club
    and (public._is_club_person(p.id) or (auth.uid() is not null and public.shares_academy_with_user(p.id)))
    and not public._blocked_pair(auth.uid(), p.id)
    and (p.username like q.t || '%' or lower(public._public_profile_name(p.id)) like '%' || q.t || '%')
  order by (p.username = q.t) desc, 2 limit 20
$fn$;

create or replace function public.resolve_username(p_username text)
returns uuid language sql stable security definer set search_path = public as $fn$
  select p.id from public.profiles p where p.username = lower(trim(both '@ ' from coalesce(p_username, '')))
     and (auth.uid() is not null or public._is_club_person(p.id)) and not public._blocked_pair(auth.uid(), p.id)
$fn$;

-- ---------------------------------------------------------------------
-- 3. Directorio y partidos para invitados (con las columnas justas: sin códigos de equipo ni datos internos)
-- ---------------------------------------------------------------------
create or replace function public.guest_directory()
returns jsonb language sql stable security definer set search_path = public as $fn$
  select jsonb_build_object(
    'academies', coalesce((select jsonb_agg(jsonb_build_object('id', a.id, 'name', a.name, 'city', a.city, 'status', a.status,
                            'crest_path', a.crest_path) order by a.name)
                            from public.academies a where a.status = 'verified'), '[]'::jsonb),
    'teams', coalesce((select jsonb_agg(jsonb_build_object('id', t.id, 'name', t.name, 'category', t.category,
                        'academy_id', t.academy_id, 'crest_path', t.crest_path) order by t.name)
                        from public.teams t join public.academies a on a.id = t.academy_id where a.status = 'verified'), '[]'::jsonb))
$fn$;

-- Partidos públicos: los de ahora, los que vienen (sin la sede) y los de los últimos 60 días
create or replace function public.guest_matches()
returns setof jsonb language sql stable security definer set search_path = public as $fn$
  select jsonb_build_object(
      'id', m.id, 'academy_id', m.academy_id, 'home_team_id', m.home_team_id, 'away_team_id', m.away_team_id,
      'away_external_name', m.away_external_name, 'format_players', m.format_players, 'half_minutes', m.half_minutes,
      'scheduled_at', m.scheduled_at, 'venue', case when m.status = 'finished' then m.venue end,
      'visibility', m.visibility, 'status', m.status, 'period', m.period, 'period_started_at', m.period_started_at,
      'elapsed_before_seconds', m.elapsed_before_seconds, 'clock_running', m.clock_running, 'finished_at', m.finished_at,
      'home_score', m.home_score, 'away_score', m.away_score,
      'home', jsonb_build_object('id', h.id, 'name', h.name, 'category', h.category, 'academy_id', h.academy_id, 'crest_path', h.crest_path),
      'away', case when a.id is not null then
                jsonb_build_object('id', a.id, 'name', a.name, 'category', a.category, 'academy_id', a.academy_id, 'crest_path', a.crest_path) end)
    from public.matches m
    join public.teams h on h.id = m.home_team_id
    left join public.teams a on a.id = m.away_team_id
   where m.visibility = 'public' and public.academy_is_verified(m.academy_id)
     and (not m.lineup_flow or m.lineups_confirmed_at is not null)
     and (m.status in ('live', 'halftime')
          or (m.status = 'scheduled' and m.scheduled_at between now() - interval '3 hours' and now() + interval '30 days')
          or (m.status = 'finished' and m.scheduled_at > now() - interval '60 days'))
   order by m.scheduled_at desc limit 80
$fn$;

-- ---------------------------------------------------------------------
-- 4. Permisos: la lista cerrada de anon
-- ---------------------------------------------------------------------
revoke all on function public._guest_can_view_post(uuid) from public, anon, authenticated;
revoke all on function public._public_profile(text, uuid) from public, anon, authenticated;
revoke all on function public.guest_directory(), public.guest_matches() from public;
revoke all on function public.search_people(text), public.resolve_username(text), public.public_profile(text, uuid), public.can_view_post(uuid) from public;
grant execute on function public.search_people(text), public.resolve_username(text), public.public_profile(text, uuid), public.can_view_post(uuid) to authenticated;
grant execute on function public.guest_directory(), public.guest_matches() to anon, authenticated;
grant execute on function
  public.get_posts(text, uuid, timestamptz, int, text), public.public_profile(text, uuid), public.search_people(text),
  public.search_tags(text), public.resolve_username(text), public.can_view_post(uuid), public.can_view_post_file(text)
  to anon;

commit;
