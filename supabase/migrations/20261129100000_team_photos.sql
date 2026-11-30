-- =====================================================================
-- SportPro · Migración 030: foto propia de cada equipo y permisos de la foto del club.
--   CLUB (academia): solo SUS administradores ponen, cambian o quitan la foto. El superadmin ya no.
--   EQUIPO: solo los administradores de su academia y los DT asignados a ESE equipo.
--   - teams.photo_path = foto propia (o vacío). teams.crest_path sigue siendo lo que se muestra:
--     la foto propia si hay, si no la de la academia. Así todas las pantallas la ven sin cambios.
--   - Los archivos van al bucket «academy-logos», carpeta teams/{id del equipo}/...
--   - Cada cambio queda en audit_log con la ruta anterior; los archivos del equipo no se borran.
-- Cómo ejecutarla: Supabase Dashboard → SQL Editor → pegar TODO → Run (transaccional).
-- =====================================================================
begin;

alter table public.teams add column if not exists photo_path text;

-- 1) Permisos ------------------------------------------------------------

-- Foto del club: solo un administrador activo de esa academia (antes también el superadmin)
create or replace function public.can_manage_academy_folder(p_folder text)
returns boolean language plpgsql stable security definer set search_path = public as $fn$
declare v_academy uuid;
begin
  begin
    v_academy := p_folder::uuid;
  exception when others then
    return false;
  end;
  return public.has_academy_role(v_academy, 'adm');
end $fn$;
revoke execute on function public.can_manage_academy_folder(text) from public, anon;
grant execute on function public.can_manage_academy_folder(text) to authenticated;

-- Foto del equipo: administrador de su academia, o DT asignado a ese mismo equipo
create or replace function public.can_edit_team_photo(p_team uuid)
returns boolean language sql stable security definer set search_path = public as $fn$
  select exists (
    select 1 from public.teams t
     where t.id = p_team
       and (public.has_academy_role(t.academy_id, 'adm')
            or exists (select 1 from public.team_staff s
                        where s.team_id = t.id and s.user_id = auth.uid() and s.staff_role = 'dt')))
$fn$;
revoke execute on function public.can_edit_team_photo(uuid) from public, anon;
grant execute on function public.can_edit_team_photo(uuid) to authenticated;

-- Lo mismo a partir de la ruta del archivo: teams/{id}/archivo (falso si la ruta no tiene esa forma)
create or replace function public.can_edit_team_photo_file(p_name text)
returns boolean language plpgsql stable security definer set search_path = public as $fn$
begin
  if p_name is null
     or p_name !~ '^teams/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/[A-Za-z0-9._-]+$' then
    return false;
  end if;
  return public.can_edit_team_photo(split_part(p_name, '/', 2)::uuid);
end $fn$;
revoke execute on function public.can_edit_team_photo_file(text) from public, anon;
grant execute on function public.can_edit_team_photo_file(text) to authenticated;

-- 2) Archivos ------------------------------------------------------------
-- Subir (y leer la fila recién subida). Sin UPDATE ni DELETE: cada foto es un archivo nuevo.
drop policy if exists team_photos_select on storage.objects;
create policy team_photos_select on storage.objects for select to authenticated
  using (bucket_id = 'academy-logos' and public.can_edit_team_photo_file(name));

drop policy if exists team_photos_insert on storage.objects;
create policy team_photos_insert on storage.objects for insert to authenticated
  with check (bucket_id = 'academy-logos' and public.can_edit_team_photo_file(name));

-- 3) Foto del club -------------------------------------------------------
-- La política academies_update deja al superadmin editar la academia (nombre, estado…);
-- este trigger le impide tocar la FOTO. auth.uid() vacío = SQL Editor, no es la app.
create or replace function public.trg_academies_crest_check()
returns trigger language plpgsql security definer set search_path = public as $fn$
begin
  if tg_op = 'INSERT' then
    -- Una academia nace sin foto: todavía no tiene administrador que la ponga
    if auth.uid() is not null then new.crest_path := null; end if;
    return new;
  end if;
  if new.crest_path is distinct from old.crest_path then
    if auth.uid() is not null and not public.has_academy_role(new.id, 'adm') then
      raise exception 'Solo el administrador del club puede cambiar su foto';
    end if;
    if new.crest_path is not null and split_part(new.crest_path, '/', 1) <> new.id::text then
      raise exception 'La foto debe estar en la carpeta de la academia';
    end if;
    perform public.log_audit('academy_photo_changed', 'academy', new.id,
                             jsonb_build_object('old', old.crest_path, 'new', new.crest_path));
  end if;
  return new;
end $fn$;
revoke execute on function public.trg_academies_crest_check() from public, anon, authenticated;
drop trigger if exists trg_academies_crest_check on public.academies;
create trigger trg_academies_crest_check before insert or update of crest_path on public.academies
  for each row execute function public.trg_academies_crest_check();

-- 4) Foto del equipo -----------------------------------------------------
-- Valida la foto propia (venga de la función o de un UPDATE directo del admin) y calcula crest_path
create or replace function public.trg_teams_crest_sync()
returns trigger language plpgsql security definer set search_path = public as $fn$
begin
  if tg_op = 'INSERT' then
    new.photo_path := null;  -- la foto se pone después, cuando el equipo ya existe
  elsif new.photo_path is distinct from old.photo_path then
    if auth.uid() is not null and not public.can_edit_team_photo(old.id) then
      raise exception 'Solo el administrador del club o el DT del equipo pueden cambiar su foto';
    end if;
    if new.photo_path is not null
       and (new.photo_path !~ '^teams/[^/]+/[A-Za-z0-9._-]+$' or split_part(new.photo_path, '/', 2) <> new.id::text) then
      raise exception 'La foto debe estar en la carpeta del equipo';
    end if;
    perform public.log_audit('team_photo_changed', 'team', new.id,
                             jsonb_build_object('old', old.photo_path, 'new', new.photo_path));
  end if;
  -- Lo que se muestra: la foto propia o, si no tiene, la de su academia
  new.crest_path := coalesce(new.photo_path, (select a.crest_path from public.academies a where a.id = new.academy_id));
  return new;
end $fn$;
revoke execute on function public.trg_teams_crest_sync() from public, anon, authenticated;

-- Al cambiar la foto de la academia, se copia solo a los equipos SIN foto propia
create or replace function public.trg_academies_crest_propagate()
returns trigger language plpgsql security definer set search_path = public as $fn$
begin
  update public.teams set crest_path = new.crest_path
   where academy_id = new.id and photo_path is null and crest_path is distinct from new.crest_path;
  return null;
end $fn$;
revoke execute on function public.trg_academies_crest_propagate() from public, anon, authenticated;

-- El DT no puede editar la tabla teams: solo cambia la foto con esta función. p_path vacío = quitarla.
create or replace function public.team_set_photo(p_team uuid, p_path text)
returns void language plpgsql security definer set search_path = public as $fn$
begin
  if auth.uid() is null or not public.can_edit_team_photo(p_team) then
    raise exception 'Solo el administrador del club o el DT del equipo pueden cambiar su foto';
  end if;
  update public.teams set photo_path = nullif(trim(p_path), '') where id = p_team;
end $fn$;
revoke execute on function public.team_set_photo(uuid, text) from public, anon;
grant execute on function public.team_set_photo(uuid, text) to authenticated;

-- 5) Perfil del jugador: igual que en la 026, pero con la foto del EQUIPO (antes, la de la academia)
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
                          'jersey', tp.jersey_number, 'academy', a.name, 'crest', t.crest_path) order by t.name)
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
revoke execute on function public.player_profile(uuid) from public, anon;
grant execute on function public.player_profile(uuid) to authenticated;

commit;
