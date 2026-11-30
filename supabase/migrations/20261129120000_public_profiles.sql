-- =====================================================================
-- SportPro · Migración 032: perfiles públicos, descripción y franja «en vivo» de Inicio.
--
--   1. DESCRIPCIÓN (bio) de personas, clubes y equipos. La edita: la propia persona; el
--      administrador del club; el administrador o el entrenador del equipo.
--   2. public_profile(): perfil que ve cualquiera al tocar a quien publica. En un entrenador muestra
--      su club y quién lo administra. No salen correo, teléfono, fecha de nacimiento ni los hijos
--      de un apoderado. De un menor solo sale «Nombre I.» (foto y descripción, solo para su club).
--   3. toggle_follow(): seguir personas del club, clubes y equipos.
--   4. story_bar(): las burbujas de arriba en Inicio; las que están jugando llevan el partido.
--   5. Contadores del perfil y eliminación de cuenta, al día con la migración 031.
--
-- Cómo ejecutarla: Supabase Dashboard → SQL Editor → pegar TODO → Run (transaccional e idempotente).
-- =====================================================================
begin;

-- ---------------------------------------------------------------------
-- 1. Descripción
-- ---------------------------------------------------------------------
alter table public.profiles  add column if not exists bio text check (bio is null or char_length(bio) <= 160);
alter table public.academies add column if not exists bio text check (bio is null or char_length(bio) <= 160);
alter table public.teams     add column if not exists bio text check (bio is null or char_length(bio) <= 160);

-- ¿Puedo editar la descripción? (kind: user / academy / team)
create or replace function public.can_edit_bio(p_kind text, p_id uuid)
returns boolean language sql stable security definer set search_path = public as $fn$
  select coalesce(case p_kind
    when 'user'    then p_id = auth.uid()
    when 'academy' then public.has_academy_role(p_id, 'adm')
    when 'team'    then public.has_academy_role(public.team_academy(p_id), 'adm') or public.is_team_staff(p_id)
    else false end, false)
$fn$;

create or replace function public.set_bio(p_kind text, p_id uuid, p_bio text)
returns void language plpgsql security definer set search_path = public as $fn$
declare v_bio text := nullif(trim(coalesce(p_bio, '')), '');
begin
  if auth.uid() is null or not public.can_edit_bio(p_kind, p_id) then
    raise exception 'No puedes editar esta descripción';
  end if;
  if char_length(v_bio) > 160 then raise exception 'La descripción es muy larga (máx. 160 caracteres)'; end if;
  if v_bio is not null and public._is_offensive(v_bio) then
    raise exception 'La descripción tiene lenguaje ofensivo. Cámbiala para guardar.';
  end if;
  if p_kind = 'user' then update public.profiles set bio = v_bio where id = p_id;
  elsif p_kind = 'academy' then update public.academies set bio = v_bio where id = p_id;
  else update public.teams set bio = v_bio where id = p_id; end if;
  perform public.log_audit('bio_changed', case p_kind when 'user' then 'profile' else p_kind end, p_id,
                           jsonb_build_object('bio', v_bio));
end $fn$;

-- ---------------------------------------------------------------------
-- 2. Seguir
-- ---------------------------------------------------------------------
-- Se puede seguir a personas con cargo activo en un club (no a apoderados ni a menores)
create or replace function public._is_club_person(p_user uuid)
returns boolean language sql stable security definer set search_path = public as $fn$
  select exists (select 1 from public.profiles p where p.id = p_user
                  and coalesce(public.age_years(p.birth_date), 18) >= 18)
     and (exists (select 1 from public.academy_memberships m
                   where m.user_id = p_user and m.role in ('adm', 'dt') and m.status = 'active')
          or exists (select 1 from public.team_staff s where s.user_id = p_user))
$fn$;

create or replace function public._follower_count(p_kind text, p_id uuid)
returns int language sql stable security definer set search_path = public as $fn$
  select case p_kind
    when 'user' then (select count(*) from public.profile_follows where target_id = p_id)
                   + (select count(*) from public.player_follows f join public.players pl on pl.id = f.player_id where pl.user_id = p_id)
    when 'academy' then (select count(*) from public.follows where academy_id = p_id)
    else (select count(*) from public.follows where team_id = p_id) end::int
$fn$;

create or replace function public.toggle_follow(p_kind text, p_id uuid)
returns jsonb language plpgsql security definer set search_path = public as $fn$
declare v_following boolean := false; v_academy uuid;
begin
  if auth.uid() is null then raise exception 'No autenticado'; end if;
  if p_kind = 'user' then
    if p_id = auth.uid() then raise exception 'No puedes seguirte a ti mismo'; end if;
    delete from public.profile_follows where user_id = auth.uid() and target_id = p_id;
    if not found then
      if not public._is_club_person(p_id) then raise exception 'No se puede seguir a esta persona'; end if;
      insert into public.profile_follows (user_id, target_id) values (auth.uid(), p_id) on conflict do nothing;
      v_following := true;
      perform public._notify(p_id, 'profile_follow', 'Nuevo seguidor',
        public._public_profile_name(auth.uid()) || ' empezó a seguirte.', jsonb_build_object('user_id', auth.uid()));
    end if;
  elsif p_kind in ('academy', 'team') then
    if p_kind = 'academy' then delete from public.follows where user_id = auth.uid() and academy_id = p_id;
    else delete from public.follows where user_id = auth.uid() and team_id = p_id; end if;
    if not found then
      v_academy := case when p_kind = 'academy' then p_id else public.team_academy(p_id) end;
      if v_academy is null or not (public.academy_is_verified(v_academy) or public.is_academy_member(v_academy)) then
        raise exception 'No se puede seguir';
      end if;
      if p_kind = 'academy' then insert into public.follows (user_id, academy_id) values (auth.uid(), p_id);
      else insert into public.follows (user_id, team_id) values (auth.uid(), p_id); end if;
      v_following := true;
    end if;
  else raise exception 'No se puede seguir'; end if;
  return jsonb_build_object('following', v_following, 'followers', public._follower_count(p_kind, p_id));
end $fn$;

-- ---------------------------------------------------------------------
-- 3. Partido en vivo
-- ---------------------------------------------------------------------
-- Partido que se está jugando AHORA con alguno de estos equipos, si puedo verlo
create or replace function public._live_match(p_teams uuid[])
returns uuid language sql stable security definer set search_path = public as $fn$
  select m.id from public.matches m
   where m.status in ('live', 'halftime')
     and (m.home_team_id = any (p_teams) or m.away_team_id = any (p_teams))
     and public.can_view_match(m.id)
   order by m.started_at desc nulls last limit 1
$fn$;

create or replace function public._person_teams(p_user uuid)
returns uuid[] language sql stable security definer set search_path = public as $fn$
  select coalesce(array_agg(team_id), '{}') from public.team_staff where user_id = p_user
$fn$;

-- ---------------------------------------------------------------------
-- 4. Perfil público (kind: user / academy / team)
-- ---------------------------------------------------------------------
create or replace function public.public_profile(p_kind text, p_id uuid)
returns jsonb language plpgsql stable security definer set search_path = public as $fn$
declare
  v_me uuid := auth.uid(); v jsonb; pr public.profiles%rowtype; ac public.academies%rowtype; te public.teams%rowtype;
  v_minor boolean; v_near boolean; v_club boolean; v_player uuid; v_academy uuid; v_teams uuid[];
begin
  if v_me is null then raise exception 'No autenticado'; end if;

  if p_kind = 'user' then
    select * into pr from public.profiles where id = p_id;
    if not found then raise exception 'Perfil no encontrado'; end if;
    v_minor := coalesce(public.age_years(pr.birth_date) < 18, false);
    v_near  := p_id = v_me or public.is_platform_admin() or public.shares_academy_with_user(p_id)
            or exists (select 1 from public.players pl where pl.user_id = p_id and public.is_guardian_of(pl.id));
    v_club  := public._is_club_person(p_id);
    v_player := (select pl.id from public.players pl where pl.user_id = p_id
                  and (public.age_years(pl.birth_date) >= 18 or public.can_view_player(pl.id)));
    v := jsonb_build_object(
      'kind', 'user', 'id', p_id, 'name', public._public_profile_name(p_id),
      'photo', case when not v_minor or v_near then pr.avatar_path end,
      'bio', case when not v_minor or v_near then pr.bio end,
      'is_minor', v_minor, 'is_me', p_id = v_me, 'player_id', v_player,
      'can_edit', public.can_edit_bio('user', p_id),
      'can_follow', v_club and p_id <> v_me,
      'i_follow', exists (select 1 from public.profile_follows f where f.user_id = v_me and f.target_id = p_id),
      'followers', public._follower_count('user', p_id),
      'following', (select count(*) from public.profile_follows where user_id = p_id)
                 + (select count(*) from public.player_follows where user_id = p_id)
                 + (select count(*) from public.follows where user_id = p_id),
      'live_match_id', case when v_club then public._live_match(public._person_teams(p_id)) end,
      -- Cargos en clubes (los vínculos de apoderado o jugador no se publican)
      'roles', coalesce((
        select jsonb_agg(jsonb_build_object('role', x.role, 'academy_id', a.id, 'academy', a.name, 'crest', a.crest_path,
                 'teams', coalesce((select jsonb_agg(jsonb_build_object('id', t.id, 'name', t.name, 'category', t.category,
                                      'crest', t.crest_path) order by t.name)
                                      from public.team_staff ts join public.teams t on t.id = ts.team_id
                                     where ts.user_id = p_id and t.academy_id = a.id and x.role = 'dt'), '[]'::jsonb))
               order by a.name, x.role)
        from (select m.academy_id, m.role::text as role from public.academy_memberships m
               where m.user_id = p_id and m.status = 'active' and m.role in ('adm', 'dt')
              union
              select t.academy_id, 'dt' from public.team_staff ts join public.teams t on t.id = ts.team_id
               where ts.user_id = p_id) x
        join public.academies a on a.id = x.academy_id), '[]'::jsonb),
      -- Quién administra los clubes donde trabaja
      'admins', coalesce((
        select jsonb_agg(jsonb_build_object('user_id', q.user_id, 'name', public._public_profile_name(q.user_id),
                 'photo', q.avatar_path, 'academy', q.academy) order by q.academy, q.full_name)
        from (select distinct m.user_id, p2.avatar_path, p2.full_name, a.name as academy
                from public.academy_memberships m
                join public.profiles p2 on p2.id = m.user_id
                join public.academies a on a.id = m.academy_id
               where m.role = 'adm' and m.status = 'active' and m.user_id <> p_id
                 and (exists (select 1 from public.academy_memberships mine
                               where mine.user_id = p_id and mine.academy_id = m.academy_id
                                 and mine.role = 'dt' and mine.status = 'active')
                      or exists (select 1 from public.team_staff ts join public.teams t on t.id = ts.team_id
                                  where ts.user_id = p_id and t.academy_id = m.academy_id))) q), '[]'::jsonb),
      'posts', (select count(*) from public.posts p where p.author_id = p_id and p.deleted_at is null and public.can_view_post(p.id)),
      'likes', (select count(*) from public.post_likes l join public.posts p on p.id = l.match_id
                 where p.author_id = p_id and p.deleted_at is null));
    return v;

  elsif p_kind = 'academy' then
    select * into ac from public.academies where id = p_id;
    if not found or not (ac.status = 'verified' or public.is_academy_member(p_id) or public.is_platform_admin()
                         or public.is_academy_circle(p_id)) then
      raise exception 'Club no disponible';
    end if;
    v_teams := (select coalesce(array_agg(id), '{}') from public.teams where academy_id = p_id);
    return jsonb_build_object(
      'kind', 'academy', 'id', p_id, 'name', ac.name, 'photo', ac.crest_path, 'bio', ac.bio,
      'city', ac.city, 'verified', ac.status = 'verified',
      'can_edit', public.can_edit_bio('academy', p_id),
      'can_follow', ac.status = 'verified' or public.is_academy_member(p_id),
      'i_follow', exists (select 1 from public.follows f where f.user_id = v_me and f.academy_id = p_id),
      'followers', public._follower_count('academy', p_id),
      'live_match_id', public._live_match(v_teams),
      'teams', coalesce((select jsonb_agg(jsonb_build_object('id', t.id, 'name', t.name, 'category', t.category, 'crest', t.crest_path)
                           order by t.name) from public.teams t where t.academy_id = p_id), '[]'::jsonb),
      'admins', coalesce((select jsonb_agg(jsonb_build_object('user_id', m.user_id, 'name', public._public_profile_name(m.user_id),
                            'photo', p2.avatar_path, 'academy', ac.name) order by p2.full_name)
                            from public.academy_memberships m join public.profiles p2 on p2.id = m.user_id
                           where m.academy_id = p_id and m.role = 'adm' and m.status = 'active'), '[]'::jsonb),
      'coaches', coalesce((select jsonb_agg(jsonb_build_object('user_id', q.user_id, 'name', public._public_profile_name(q.user_id),
                             'photo', q.avatar_path, 'academy', q.teams) order by q.full_name)
                             from (select ts.user_id, p2.avatar_path, p2.full_name, string_agg(t.name, ', ' order by t.name) as teams
                                     from public.team_staff ts join public.teams t on t.id = ts.team_id
                                     join public.profiles p2 on p2.id = ts.user_id
                                    where t.academy_id = p_id group by 1, 2, 3) q), '[]'::jsonb),
      'posts', (select count(*) from public.posts p where p.academy_id = p_id and p.deleted_at is null and public.can_view_post(p.id)),
      'likes', (select count(*) from public.post_likes l join public.posts p on p.id = l.match_id
                 where p.academy_id = p_id and p.deleted_at is null));

  elsif p_kind = 'team' then
    select * into te from public.teams where id = p_id;
    v_academy := te.academy_id;
    if te.id is null or not (public.academy_is_verified(v_academy) or public.is_academy_member(v_academy)
                             or public.is_platform_admin() or public.is_academy_circle(v_academy)) then
      raise exception 'Equipo no disponible';
    end if;
    return (select jsonb_build_object(
      'kind', 'team', 'id', p_id, 'name', te.name, 'photo', te.crest_path, 'bio', te.bio, 'category', te.category,
      'verified', false,
      'can_edit', public.can_edit_bio('team', p_id),
      'can_follow', public.academy_is_verified(v_academy) or public.is_academy_member(v_academy),
      'i_follow', exists (select 1 from public.follows f where f.user_id = v_me and f.team_id = p_id),
      'followers', public._follower_count('team', p_id),
      'live_match_id', public._live_match(array[p_id]),
      'roles', jsonb_build_array(jsonb_build_object('role', 'club', 'academy_id', a.id, 'academy', a.name, 'crest', a.crest_path, 'teams', '[]'::jsonb)),
      'coaches', coalesce((select jsonb_agg(jsonb_build_object('user_id', ts.user_id, 'name', public._public_profile_name(ts.user_id),
                             'photo', p2.avatar_path, 'academy', te.name) order by p2.full_name)
                             from public.team_staff ts join public.profiles p2 on p2.id = ts.user_id
                            where ts.team_id = p_id), '[]'::jsonb),
      'posts', (select count(*) from public.posts p where p.team_id = p_id and p.deleted_at is null and public.can_view_post(p.id)),
      'likes', (select count(*) from public.post_likes l join public.posts p on p.id = l.match_id
                 where p.team_id = p_id and p.deleted_at is null))
      from public.academies a where a.id = v_academy);
  end if;
  raise exception 'Perfil no encontrado';
end $fn$;

-- ---------------------------------------------------------------------
-- 5. Burbujas de Inicio: a quienes sigo y mis equipos. Las que juegan ahora van primero.
--    kind: user / academy / team / player · has_new: publicó en las últimas 24 horas
-- ---------------------------------------------------------------------
create or replace function public.story_bar()
returns table (kind text, id uuid, name text, photo text, live_match_id uuid, has_new boolean)
language sql stable security definer set search_path = public as $fn$
  with mine as (
    -- Equipos que sigo, los que dirijo y los de mi familia
    select f.team_id as id from public.follows f where f.user_id = auth.uid() and f.team_id is not null
    union select ts.team_id from public.team_staff ts where ts.user_id = auth.uid()
    union select tp.team_id from public.team_players tp join public.players pl on pl.id = tp.player_id
           where tp.status = 'active' and (pl.user_id = auth.uid() or public.is_guardian_of(pl.id))
  ), rows as (
    select 'team'::text as kind, t.id, t.name, t.crest_path as photo, public._live_match(array[t.id]) as live_match_id,
           exists (select 1 from public.posts p where p.team_id = t.id and p.deleted_at is null
                     and p.created_at > now() - interval '24 hours' and public.can_view_post(p.id)) as has_new
      from mine join public.teams t on t.id = mine.id
    union all
    select 'academy', a.id, a.name, a.crest_path,
           public._live_match((select coalesce(array_agg(t.id), '{}') from public.teams t where t.academy_id = a.id)),
           exists (select 1 from public.posts p where p.academy_id = a.id and p.deleted_at is null
                     and p.created_at > now() - interval '24 hours' and public.can_view_post(p.id))
      from public.follows f join public.academies a on a.id = f.academy_id
     where f.user_id = auth.uid()
    union all
    select 'user', p.id, public._public_profile_name(p.id), p.avatar_path, public._live_match(public._person_teams(p.id)),
           exists (select 1 from public.posts x where x.author_id = p.id and x.deleted_at is null
                     and x.created_at > now() - interval '24 hours' and public.can_view_post(x.id))
      from public.profile_follows f join public.profiles p on p.id = f.target_id
     where f.user_id = auth.uid()
    union all
    -- Un jugador está «en vivo» si figura en la alineación de un partido que se juega ahora y puedo ver
    select 'player', pl.id, public.player_display_name(pl.id), public._player_photo(pl.id),
           (select m.id from public.match_lineup_players lp join public.matches m on m.id = lp.match_id
             where lp.player_id = pl.id and m.status in ('live', 'halftime') and public.can_view_match(m.id) limit 1),
           false
      from public.player_follows f join public.players pl on pl.id = f.player_id
     where f.user_id = auth.uid()
  )
  select r.kind, r.id, r.name, r.photo, r.live_match_id, r.has_new from rows r
  where auth.uid() is not null
  order by (r.live_match_id is not null) desc, r.has_new desc, r.name
  limit 60
$fn$;

-- ---------------------------------------------------------------------
-- 6. Contadores de mi perfil (antes, migración 028): suman personas seguidas y publicaciones
-- ---------------------------------------------------------------------
create or replace function public.my_profile_counts()
returns jsonb language sql stable security definer set search_path = public as $fn$
  select jsonb_build_object(
    'following', (select count(*) from public.player_follows where user_id = auth.uid())
               + (select count(*) from public.follows where user_id = auth.uid())
               + (select count(*) from public.profile_follows where user_id = auth.uid()),
    'followers', public._follower_count('user', auth.uid()),
    'likes', (select count(*) from public.post_comment_likes l join public.post_comments c on c.id = l.comment_id
               where c.user_id = auth.uid() and c.deleted_at is null)
           + (select count(*) from public.post_likes l join public.posts p on p.id = l.match_id
               where p.author_id = auth.uid() and p.deleted_at is null),
    'posts', (select count(*) from public.posts p where p.author_id = auth.uid() and p.deleted_at is null),
    'bio', (select bio from public.profiles where id = auth.uid()),
    'can_publish', public.can_publish_posts())
$fn$;

-- ---------------------------------------------------------------------
-- 7. Eliminar mi cuenta (antes, migración 029): también publicaciones, guardados y seguidos.
--    Las publicaciones se retiran (no se borran); quedan como registro, igual que los comentarios.
-- ---------------------------------------------------------------------
create or replace function public.delete_my_account()
returns void language plpgsql security definer set search_path = public as $fn$
declare
  v_uid   uuid := auth.uid();
  v_email text;
  v_lonely text;
begin
  if v_uid is null then raise exception 'Inicia sesión para eliminar tu cuenta'; end if;

  -- Una academia no puede quedarse sin administrador
  select a.name into v_lonely
    from public.academy_memberships m join public.academies a on a.id = m.academy_id
   where m.user_id = v_uid and m.role = 'adm' and m.status = 'active'
     and not exists (select 1 from public.academy_memberships o
                      where o.academy_id = m.academy_id and o.role = 'adm' and o.status = 'active' and o.user_id <> v_uid)
   limit 1;
  if v_lonely is not null then
    raise exception 'Eres el único administrador de «%». Primero invita a otro administrador.', v_lonely;
  end if;

  perform public.log_audit('account_deleted', 'profile', v_uid, jsonb_build_object(
    'teams_staff', (select coalesce(jsonb_agg(team_id), '[]'::jsonb) from public.team_staff where user_id = v_uid),
    'children', (select coalesce(jsonb_agg(player_id), '[]'::jsonb) from public.guardian_player_links
                  where guardian_user_id = v_uid and status = 'approved')));

  -- Accesos
  update public.academy_memberships set status = 'revoked' where user_id = v_uid and status <> 'revoked';
  delete from public.team_staff where user_id = v_uid;
  update public.guardian_player_links set status = 'revoked', decided_at = now()
   where guardian_user_id = v_uid and status in ('pending', 'approved');
  delete from public.platform_admins where user_id = v_uid;
  update public.players set user_id = null, updated_at = now() where user_id = v_uid;

  -- Actividad social y avisos
  delete from public.follows where user_id = v_uid;
  delete from public.player_follows where user_id = v_uid;
  delete from public.profile_follows where user_id = v_uid or target_id = v_uid;
  delete from public.post_saves where user_id = v_uid;
  delete from public.post_likes where user_id = v_uid;
  delete from public.post_comment_likes where user_id = v_uid;
  delete from public.match_favorites where user_id = v_uid;
  delete from public.team_favorites where user_id = v_uid;
  delete from public.notifications where user_id = v_uid;
  delete from public.notification_prefs where user_id = v_uid;
  update public.post_comments set deleted_at = now(), deleted_by = v_uid
   where user_id = v_uid and deleted_at is null;

  update public.posts set deleted_at = now(), deleted_by = v_uid, removed_reason = 'account'
   where author_id = v_uid and kind <> 'summary' and deleted_at is null;

  -- Perfil anónimo
  update public.profiles
     set full_name = 'Cuenta eliminada', avatar_path = null, bio = null, birth_date = null, guardian_code = null, updated_at = now()
   where id = v_uid;

  -- Usuario de Auth: correo liberado, sin contraseña, bloqueado y sin sesiones
  v_email := 'eliminada-' || v_uid::text || '@cuenta-eliminada.invalid';
  update auth.users
     set email = v_email, phone = null, encrypted_password = '', banned_until = 'infinity',
         raw_user_meta_data = '{}'::jsonb, email_change = '', email_change_token_new = '', recovery_token = ''
   where id = v_uid;
  update auth.identities set identity_data = jsonb_build_object('sub', v_uid::text, 'email', v_email)
   where user_id = v_uid;
  delete from auth.sessions where user_id = v_uid;
end
$fn$;

-- ---------------------------------------------------------------------
-- 8. Permisos
-- ---------------------------------------------------------------------
revoke execute on function public._is_club_person(uuid), public._follower_count(text, uuid), public._live_match(uuid[]),
  public._person_teams(uuid) from public, anon, authenticated;
revoke execute on function public.can_edit_bio(text, uuid), public.set_bio(text, uuid, text), public.toggle_follow(text, uuid),
  public.public_profile(text, uuid), public.story_bar(), public.my_profile_counts(), public.delete_my_account() from public, anon;
grant execute on function public.can_edit_bio(text, uuid), public.set_bio(text, uuid, text), public.toggle_follow(text, uuid),
  public.public_profile(text, uuid), public.story_bar(), public.my_profile_counts(), public.delete_my_account() to authenticated;

commit;
