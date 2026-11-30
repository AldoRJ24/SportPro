-- =====================================================================
-- SportPro · Migración 035: historias de 24 horas y notificaciones push.
--
--   1. HISTORIAS: foto o video que se ve 24 horas. Publican los mismos que publican en el feed, con las
--      mismas audiencias. Solo el autor ve quién la vio. Al vencer, su archivo se puede borrar del
--      Storage (es lo único que se borra, para no agotar el espacio); la fila queda como registro.
--   2. FRANJA de Inicio: ahora dice si hay historias y si ya las vi.
--   3. PUSH: cada celular registra su token. Al crearse un aviso, la base llama a la Edge Function
--      «send-push» con SOLO el id del aviso; la función lo marca como enviado y manda a Firebase un
--      mensaje sin contenido. El celular pide el texto con su propia sesión: Google nunca lo ve.
--
-- Cómo ejecutarla: Supabase Dashboard → SQL Editor → pegar TODO → Run (transaccional e idempotente).
-- =====================================================================
begin;

-- ---------------------------------------------------------------------
-- 1. Historias
-- ---------------------------------------------------------------------
create table if not exists public.stories (
  id             uuid primary key default gen_random_uuid(),
  author_id      uuid not null references public.profiles(id) on delete cascade,
  academy_id     uuid not null references public.academies(id) on delete cascade,
  team_id        uuid references public.teams(id) on delete set null,
  audience       text not null check (audience in ('public', 'followers', 'academy', 'team')),
  kind           text not null check (kind in ('image', 'video')),
  path           text not null unique,
  thumb_path     text,
  width          int check (width between 1 and 10000),
  height         int check (height between 1 and 10000),
  duration_ms    int check (duration_ms between 0 and 3600000),
  caption        text not null default '' check (char_length(caption) <= 200),
  media_consent  boolean not null default false,
  created_at     timestamptz not null default now(),
  expires_at     timestamptz not null default now() + interval '24 hours',
  deleted_at     timestamptz,
  removed_reason text check (removed_reason is null or removed_reason in ('author', 'moderator', 'reports', 'account')),
  purged_at      timestamptz
);
create index if not exists stories_author_idx  on public.stories (author_id, expires_at desc);
create index if not exists stories_academy_idx on public.stories (academy_id, expires_at desc);
create index if not exists stories_team_idx    on public.stories (team_id, expires_at desc);
create index if not exists stories_thumb_idx   on public.stories (thumb_path);

create table if not exists public.story_views (
  story_id  uuid not null references public.stories(id) on delete cascade,
  user_id   uuid not null references public.profiles(id) on delete cascade,
  viewed_at timestamptz not null default now(),
  liked     boolean not null default false,
  reported  boolean not null default false,
  primary key (story_id, user_id)
);
create index if not exists story_views_user_idx on public.story_views (user_id);

alter table public.stories     enable row level security;
alter table public.story_views enable row level security;
revoke all on public.stories, public.story_views from anon, authenticated;

create or replace function public.can_view_story(p_story uuid)
returns boolean language sql stable security definer set search_path = public as $fn$
  select auth.uid() is not null and exists (
    select 1 from public.stories s
     where s.id = p_story and s.deleted_at is null and s.expires_at > now() and (
       s.author_id = auth.uid()
       or public.is_platform_admin()
       or public.has_academy_role(s.academy_id, 'adm')
       or (not public._blocked_pair(auth.uid(), s.author_id)
           and public._audience_ok(s.audience, s.author_id, s.academy_id, s.team_id))))
$fn$;

-- Archivos: también los de historias. Uno de historia vencida o eliminada ya no está «en uso».
create or replace function public.can_view_post_file(p_name text)
returns boolean language sql stable security definer set search_path = public as $fn$
  select exists (select 1 from public.post_media pm
                  where (pm.path = p_name or pm.thumb_path = p_name) and public.can_view_post(pm.post_id))
      or exists (select 1 from public.stories s
                  where (s.path = p_name or s.thumb_path = p_name) and public.can_view_story(s.id))
$fn$;
create or replace function public.post_file_in_use(p_name text)
returns boolean language sql stable security definer set search_path = public as $fn$
  select exists (select 1 from public.post_media pm where pm.path = p_name or pm.thumb_path = p_name)
      or exists (select 1 from public.stories s
                  where (s.path = p_name or s.thumb_path = p_name) and s.deleted_at is null and s.expires_at > now())
$fn$;

create or replace function public.story_create(
  p_id uuid, p_academy uuid, p_team uuid, p_audience text, p_caption text, p_kind text, p_path text, p_thumb text,
  p_width int, p_height int, p_duration int, p_consent boolean)
returns uuid language plpgsql security definer set search_path = public as $fn$
declare v_uid uuid := auth.uid(); v_caption text := trim(coalesce(p_caption, '')); v_prefix text;
begin
  if v_uid is null then raise exception 'No autenticado'; end if;
  if not public.can_publish_as(p_academy) then raise exception 'Solo entrenadores y administradores del club pueden publicar'; end if;
  if p_audience is null or p_audience not in ('public', 'followers', 'academy', 'team') then raise exception 'Elige quién puede ver la historia'; end if;
  if p_audience = 'team' and p_team is null then raise exception 'Elige el equipo que verá la historia'; end if;
  if p_team is not null and (public.team_academy(p_team) is distinct from p_academy
      or not (public.has_academy_role(p_academy, 'adm') or public.is_team_staff(p_team))) then
    raise exception 'Solo puedes publicar para tus equipos';
  end if;
  if not coalesce(p_consent, false) then raise exception 'Confirma que tienes autorización de las personas que aparecen'; end if;
  if char_length(v_caption) > 200 then raise exception 'El texto es muy largo (máx. 200 caracteres)'; end if;
  if public._is_offensive(v_caption) then raise exception 'El texto tiene lenguaje ofensivo. Cámbialo para publicar.'; end if;
  if (select count(*) from public.stories where author_id = v_uid and created_at > now() - interval '1 day') >= 30 then
    raise exception 'Llegaste al máximo de historias por hoy';
  end if;
  v_prefix := '^' || v_uid::text || '/' || p_id::text || '/[A-Za-z0-9._-]+$';
  if coalesce(p_path, '') !~ v_prefix or (p_thumb is not null and p_thumb !~ v_prefix) then raise exception 'Archivo inválido'; end if;
  if not exists (select 1 from storage.objects o where o.bucket_id = 'post-media' and o.name = p_path) then
    raise exception 'El archivo no terminó de subirse. Inténtalo de nuevo.';
  end if;
  insert into public.stories (id, author_id, academy_id, team_id, audience, kind, path, thumb_path, width, height, duration_ms, caption, media_consent)
  values (p_id, v_uid, p_academy, p_team, p_audience, p_kind, p_path, p_thumb, p_width, p_height, p_duration, v_caption, true);
  perform public.log_audit('story_created', 'story', p_id, jsonb_build_object('audience', p_audience, 'academy_id', p_academy, 'team_id', p_team));
  return p_id;
end $fn$;

-- Historias vigentes de una burbuja (kind: user / academy / team), de la más antigua a la más nueva
create or replace function public.get_stories(p_kind text, p_id uuid)
returns table (id uuid, author_id uuid, author_name text, author_photo text, academy_name text, kind text, path text, thumb text,
               duration_ms int, caption text, created_at timestamptz, seen boolean, liked boolean, is_mine boolean,
               can_delete boolean, can_report boolean, views int, likes int)
language sql stable security definer set search_path = public as $fn$
  select s.id, s.author_id, public._public_profile_name(s.author_id), p.avatar_path, a.name, s.kind, s.path, s.thumb_path,
         s.duration_ms, s.caption, s.created_at, v.user_id is not null, coalesce(v.liked, false), s.author_id = auth.uid(),
         s.author_id = auth.uid() or public.has_academy_role(s.academy_id, 'adm') or public.is_platform_admin(),
         s.author_id <> auth.uid() and not coalesce(v.reported, false),
         case when s.author_id = auth.uid() then (select count(*) from public.story_views x where x.story_id = s.id and x.user_id <> s.author_id)::int end,
         case when s.author_id = auth.uid() then (select count(*) from public.story_views x where x.story_id = s.id and x.liked)::int end
  from public.stories s
  join public.profiles p on p.id = s.author_id
  join public.academies a on a.id = s.academy_id
  left join public.story_views v on v.story_id = s.id and v.user_id = auth.uid()
  where s.expires_at > now() and s.deleted_at is null
    and case p_kind when 'user' then s.author_id = p_id when 'academy' then s.academy_id = p_id
                    when 'team' then s.team_id = p_id else false end
    and public.can_view_story(s.id)
  order by s.created_at
$fn$;

-- Marcar como vista; p_liked no nulo también pone o quita el me gusta
create or replace function public.story_seen(p_story uuid, p_liked boolean default null)
returns void language plpgsql security definer set search_path = public as $fn$
begin
  if not public.can_view_story(p_story) then raise exception 'Historia no disponible'; end if;
  insert into public.story_views (story_id, user_id, liked) values (p_story, auth.uid(), coalesce(p_liked, false))
  on conflict (story_id, user_id) do update set liked = coalesce(p_liked, story_views.liked);
end $fn$;

-- Quién la vio: solo para su autor
create or replace function public.story_viewers(p_story uuid)
returns table (user_id uuid, name text, photo text, liked boolean, viewed_at timestamptz)
language sql stable security definer set search_path = public as $fn$
  select v.user_id, public._public_profile_name(v.user_id), public._visible_photo(v.user_id), v.liked, v.viewed_at
  from public.story_views v join public.stories s on s.id = v.story_id
  where s.id = p_story and s.author_id = auth.uid() and v.user_id <> s.author_id
  order by v.liked desc, v.viewed_at desc limit 300
$fn$;

create or replace function public.story_delete(p_story uuid)
returns void language plpgsql security definer set search_path = public as $fn$
declare s public.stories%rowtype;
begin
  select * into s from public.stories where id = p_story for update;
  if not found or s.deleted_at is not null or not (s.author_id = auth.uid() or public.has_academy_role(s.academy_id, 'adm') or public.is_platform_admin()) then
    raise exception 'No puedes eliminar esta historia';
  end if;
  update public.stories set deleted_at = now(), removed_reason = case when s.author_id = auth.uid() then 'author' else 'moderator' end where id = s.id;
  perform public.log_audit('story_deleted', 'story', s.id, jsonb_build_object('author', s.author_id));
  if s.author_id <> auth.uid() then
    perform public._notify(s.author_id, 'moderation_post_removed', 'Historia eliminada',
      'La administración eliminó una de tus historias.', jsonb_build_object('story_id', s.id));
  end if;
end $fn$;

-- Reportar: con 3 personas distintas se retira
create or replace function public.report_story(p_story uuid, p_reason text)
returns jsonb language plpgsql security definer set search_path = public as $fn$
declare v_author uuid; v_n int;
begin
  if not public.can_view_story(p_story) then raise exception 'Historia no disponible'; end if;
  select author_id into v_author from public.stories where id = p_story for update;
  if v_author = auth.uid() then raise exception 'No puedes reportar tu propia historia'; end if;
  if p_reason is null or p_reason not in ('offensive','harassment','hate','spam','inappropriate','other') then raise exception 'Elige el motivo del reporte'; end if;
  insert into public.story_views (story_id, user_id, reported) values (p_story, auth.uid(), true)
  on conflict (story_id, user_id) do update set reported = true;
  select count(*) into v_n from public.story_views where story_id = p_story and reported;
  perform public.log_audit('story_reported', 'story', p_story, jsonb_build_object('reason', p_reason, 'reports', v_n));
  if v_n >= 3 then
    update public.stories set deleted_at = now(), removed_reason = 'reports' where id = p_story;
    perform public._notify(v_author, 'moderation_post_removed', 'Tu historia fue retirada',
      'Una de tus historias fue retirada por reportes de la comunidad.', jsonb_build_object('story_id', p_story));
  end if;
  return jsonb_build_object('reports', v_n, 'removed', v_n >= 3);
end $fn$;

-- Archivos de mis historias ya vencidas: la app los borra del Storage
create or replace function public.purge_my_stories()
returns setof text language sql security definer set search_path = public as $fn$
  with old as (
    update public.stories set purged_at = now()
     where author_id = auth.uid() and purged_at is null and (expires_at < now() or deleted_at is not null)
       -- Lo que retiró la moderación se conserva como prueba
       and coalesce(removed_reason, 'author') = 'author'
    returning path, thumb_path)
  select path from old union all select thumb_path from old where thumb_path is not null
$fn$;

-- ---------------------------------------------------------------------
-- 2. Franja de Inicio con historias. kind = me: la mía.
-- ---------------------------------------------------------------------
create or replace function public._story_state(p_kind text, p_id uuid)
returns jsonb language sql stable security definer set search_path = public as $fn$
  select jsonb_build_object('has', count(*) > 0, 'seen', coalesce(bool_and(seen), false), 'last', max(created_at))
    from public.get_stories(p_kind, p_id)
$fn$;

drop function if exists public.story_bar();
create function public.story_bar()
returns table (kind text, id uuid, name text, photo text, live_match_id uuid, has_new boolean, has_story boolean, story_seen boolean)
language sql stable security definer set search_path = public as $fn$
  with mine as (
    select f.team_id as id from public.follows f where f.user_id = auth.uid() and f.team_id is not null
    union select ts.team_id from public.team_staff ts where ts.user_id = auth.uid()
    union select tp.team_id from public.team_players tp join public.players pl on pl.id = tp.player_id
           where tp.status = 'active' and (pl.user_id = auth.uid() or public.is_guardian_of(pl.id))
  ), rows as (
    select 'me'::text as kind, p.id, public._public_profile_name(p.id) as name, p.avatar_path as photo,
           null::uuid as live_match_id, false as has_new, public._story_state('user', p.id) as st
      from public.profiles p where p.id = auth.uid()
    union all
    select 'team', t.id, t.name, t.crest_path, public._live_match(array[t.id]),
           exists (select 1 from public.posts p where p.team_id = t.id and p.deleted_at is null
                     and p.created_at > now() - interval '24 hours' and public.can_view_post(p.id)),
           public._story_state('team', t.id)
      from mine join public.teams t on t.id = mine.id
    union all
    select 'academy', a.id, a.name, a.crest_path,
           public._live_match((select coalesce(array_agg(t.id), '{}') from public.teams t where t.academy_id = a.id)),
           exists (select 1 from public.posts p where p.academy_id = a.id and p.deleted_at is null
                     and p.created_at > now() - interval '24 hours' and public.can_view_post(p.id)),
           public._story_state('academy', a.id)
      from public.follows f join public.academies a on a.id = f.academy_id
     where f.user_id = auth.uid()
    union all
    select 'user', p.id, public._public_profile_name(p.id), p.avatar_path, public._live_match(public._person_teams(p.id)),
           exists (select 1 from public.posts x where x.author_id = p.id and x.deleted_at is null
                     and x.created_at > now() - interval '24 hours' and public.can_view_post(x.id)),
           public._story_state('user', p.id)
      from public.profile_follows f join public.profiles p on p.id = f.target_id
     where f.user_id = auth.uid() and not public._blocked_pair(auth.uid(), p.id)
    union all
    select 'player', pl.id, public.player_display_name(pl.id), public._player_photo(pl.id),
           (select m.id from public.match_lineup_players lp join public.matches m on m.id = lp.match_id
             where lp.player_id = pl.id and m.status in ('live', 'halftime') and public.can_view_match(m.id) limit 1),
           false, '{"has": false, "seen": false}'::jsonb
      from public.player_follows f join public.players pl on pl.id = f.player_id
     where f.user_id = auth.uid()
  )
  select r.kind, r.id, r.name, r.photo, r.live_match_id, r.has_new, (r.st->>'has')::boolean, (r.st->>'seen')::boolean
  from rows r
  where auth.uid() is not null
  order by (r.kind = 'me') desc, (r.live_match_id is not null) desc,
           ((r.st->>'has')::boolean and not (r.st->>'seen')::boolean) desc, (r.st->>'has')::boolean desc,
           (r.st->>'last') desc nulls last, r.has_new desc, r.name
  limit 60
$fn$;

-- ---------------------------------------------------------------------
-- 3. Push
-- ---------------------------------------------------------------------
create table if not exists public.device_tokens (
  token      text primary key check (char_length(token) between 20 and 4096),
  user_id    uuid not null references public.profiles(id) on delete cascade,
  updated_at timestamptz not null default now()
);
create index if not exists device_tokens_user_idx on public.device_tokens (user_id);
alter table public.device_tokens enable row level security;
revoke all on public.device_tokens from anon, authenticated;

-- Dirección de la Edge Function (no es secreta). Se puede cambiar con un UPDATE si cambia el proyecto.
create table if not exists public.push_config (
  id  boolean primary key default true check (id),
  url text not null
);
insert into public.push_config (url) values ('https://mfrdvmodjziuknlptjhf.supabase.co/functions/v1/send-push') on conflict do nothing;
alter table public.push_config enable row level security;
revoke all on public.push_config from anon, authenticated;

alter table public.notifications add column if not exists pushed_at timestamptz;

-- El celular se registra para la cuenta actual (si antes era de otra cuenta, deja de serlo)
create or replace function public.register_push_token(p_token text)
returns void language plpgsql security definer set search_path = public as $fn$
begin
  if auth.uid() is null then raise exception 'No autenticado'; end if;
  insert into public.device_tokens (token, user_id) values (p_token, auth.uid())
  on conflict (token) do update set user_id = auth.uid(), updated_at = now();
  -- Máximo 5 celulares por cuenta
  delete from public.device_tokens where user_id = auth.uid() and token not in
    (select token from public.device_tokens where user_id = auth.uid() order by updated_at desc limit 5);
end $fn$;

create or replace function public.unregister_push_token(p_token text)
returns void language sql security definer set search_path = public as $fn$
  delete from public.device_tokens where token = p_token and user_id = auth.uid()
$fn$;

-- La usa solo la Edge Function (service_role): toma el aviso UNA vez y devuelve los celulares.
-- Como cada aviso se entrega una sola vez y solo si es reciente, llamar a la función desde afuera no sirve de nada.
create or replace function public.push_claim(p_notification uuid)
returns table (token text, kind text)
language plpgsql security definer set search_path = public as $fn$
declare v_user uuid; v_kind text;
begin
  update public.notifications n set pushed_at = now()
   where n.id = p_notification and n.pushed_at is null and n.read_at is null and n.created_at > now() - interval '10 minutes'
  returning n.user_id, n.kind into v_user, v_kind;
  if v_user is null then return; end if;
  return query select d.token, v_kind from public.device_tokens d where d.user_id = v_user;
end $fn$;

create or replace function public.push_drop_token(p_token text)
returns void language sql security definer set search_path = public as $fn$
  delete from public.device_tokens where token = p_token
$fn$;

-- Extensión que permite a la base hacer la llamada (en la prueba local no existe y se omite)
do $x$
begin
  if exists (select 1 from pg_available_extensions where name = 'pg_net') then
    create extension if not exists pg_net with schema extensions;
  end if;
end $x$;

-- Nunca impide guardar el aviso: si la llamada falla, el aviso igual queda en la app
create or replace function public.trg_notification_push()
returns trigger language plpgsql security definer set search_path = public as $fn$
declare v_url text;
begin
  if exists (select 1 from public.device_tokens where user_id = new.user_id)
     and to_regnamespace('net') is not null then
    select url into v_url from public.push_config;
    if v_url is not null then
      execute 'select net.http_post(url := $1, body := $2, headers := $3, timeout_milliseconds := 5000)'
        using v_url, jsonb_build_object('id', new.id), '{"Content-Type": "application/json"}'::jsonb;
    end if;
  end if;
  return null;
exception when others then
  return null;
end $fn$;
drop trigger if exists trg_notification_push on public.notifications;
create trigger trg_notification_push after insert on public.notifications
  for each row execute function public.trg_notification_push();

-- ---------------------------------------------------------------------
-- 4. Eliminar la cuenta: también historias y celulares registrados
-- ---------------------------------------------------------------------
create or replace function public.delete_my_account()
returns void language plpgsql security definer set search_path = public as $fn$
declare v_uid uuid := auth.uid();
begin
  if v_uid is null then raise exception 'Inicia sesión para eliminar tu cuenta'; end if;
  delete from public.user_blocks where blocker_id = v_uid or blocked_id = v_uid;
  delete from public.post_mentions where user_id = v_uid;
  delete from public.device_tokens where user_id = v_uid;
  delete from public.story_views where user_id = v_uid;
  update public.stories set deleted_at = now(), removed_reason = 'account' where author_id = v_uid and deleted_at is null;
  perform public._delete_my_account();
  update public.profiles set username = 'eliminado' || substr(replace(v_uid::text, '-', ''), 1, 12) where id = v_uid;
end $fn$;

-- ---------------------------------------------------------------------
-- 5. Permisos
-- ---------------------------------------------------------------------
revoke execute on function public._story_state(text, uuid), public.trg_notification_push(),
  public.push_claim(uuid), public.push_drop_token(text) from public, anon, authenticated;
grant execute on function public.push_claim(uuid), public.push_drop_token(text) to service_role;
revoke execute on function public.can_view_story(uuid), public.can_view_post_file(text), public.post_file_in_use(text),
  public.story_create(uuid, uuid, uuid, text, text, text, text, text, int, int, int, boolean), public.get_stories(text, uuid),
  public.story_seen(uuid, boolean), public.story_viewers(uuid), public.story_delete(uuid), public.report_story(uuid, text),
  public.purge_my_stories(), public.story_bar(), public.register_push_token(text), public.unregister_push_token(text),
  public.delete_my_account() from public, anon;
grant execute on function public.can_view_story(uuid), public.can_view_post_file(text), public.post_file_in_use(text),
  public.story_create(uuid, uuid, uuid, text, text, text, text, text, int, int, int, boolean), public.get_stories(text, uuid),
  public.story_seen(uuid, boolean), public.story_viewers(uuid), public.story_delete(uuid), public.report_story(uuid, text),
  public.purge_my_stories(), public.story_bar(), public.register_push_token(text), public.unregister_push_token(text),
  public.delete_my_account() to authenticated;

commit;
