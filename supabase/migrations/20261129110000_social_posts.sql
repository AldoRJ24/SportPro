-- =====================================================================
-- SportPro · Migración 031: publicaciones libres (texto, fotos o video).
--
--   1. TABLA CENTRAL «posts»: reúne los resúmenes de partido aprobados (kind = 'summary', cuyo id
--      es el del partido) y las publicaciones libres de entrenadores y administradores de club.
--      Los «me gusta» y comentarios que ya existían pasan a apuntar a ella: por eso la columna
--      match_id de post_likes, post_comments y comment_strikes es, desde aquí, el ID DE LA
--      PUBLICACIÓN (en un resumen coincide con el partido).
--   2. AUDIENCIA: public (todos) · followers (seguidores y el club) · academy (el club) · team.
--   3. ARCHIVOS en el bucket PRIVADO «post-media» (máx. 20 MB): solo los abre quien puede ver la
--      publicación, con enlaces temporales.
--   4. GUARDADOS: privados, solo los ve quien los guardó.
--   5. MODERACIÓN: filtro de palabras, edición con historial, eliminar sin borrar, reportes
--      (3 personas distintas la retiran) y autorización declarada al subir fotos o videos.
--   6. Seguir a personas del club (entrenadores y administradores): tabla profile_follows.
--
-- Cómo ejecutarla: Supabase Dashboard → SQL Editor → pegar TODO → Run (transaccional e idempotente).
-- =====================================================================
begin;

-- ---------------------------------------------------------------------
-- 1. Tablas
-- ---------------------------------------------------------------------
create table if not exists public.posts (
  id               uuid primary key default gen_random_uuid(),
  kind             text not null check (kind in ('summary', 'text', 'photo', 'video')),
  match_id         uuid unique references public.match_summaries(match_id) on delete cascade,
  author_id        uuid references public.profiles(id) on delete cascade,
  academy_id       uuid references public.academies(id) on delete cascade,
  team_id          uuid references public.teams(id) on delete set null,
  audience         text not null default 'public' check (audience in ('public', 'followers', 'academy', 'team')),
  body             text not null default '' check (char_length(body) <= 2200),
  comments_enabled boolean not null default true,
  -- Quien publica declara que tiene permiso de las personas que aparecen (y de los apoderados, si hay menores)
  media_consent    boolean not null default false,
  created_at       timestamptz not null default now(),
  edited_at        timestamptz,
  deleted_at       timestamptz,
  deleted_by       uuid references public.profiles(id) on delete set null,
  removed_reason   text check (removed_reason is null or removed_reason in ('author', 'moderator', 'reports', 'account')),
  check ((kind = 'summary') = (match_id is not null)),
  check (kind <> 'summary' or id = match_id),
  check (kind = 'summary' or (author_id is not null and academy_id is not null))
);
create index if not exists posts_created_idx on public.posts (created_at desc);
create index if not exists posts_author_idx  on public.posts (author_id, created_at desc);
create index if not exists posts_academy_idx on public.posts (academy_id, created_at desc);
create index if not exists posts_team_idx    on public.posts (team_id, created_at desc);

create table if not exists public.post_media (
  id          uuid primary key default gen_random_uuid(),
  post_id     uuid not null references public.posts(id) on delete cascade,
  position    smallint not null check (position between 0 and 4),
  kind        text not null check (kind in ('image', 'video')),
  path        text not null unique,
  thumb_path  text,
  width       int check (width between 1 and 10000),
  height      int check (height between 1 and 10000),
  duration_ms int check (duration_ms between 0 and 3600000),
  unique (post_id, position)
);
create index if not exists post_media_thumb_idx on public.post_media (thumb_path);

create table if not exists public.post_saves (
  user_id    uuid not null references public.profiles(id) on delete cascade,
  post_id    uuid not null references public.posts(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (user_id, post_id)
);
create index if not exists post_saves_post_idx on public.post_saves (post_id);

create table if not exists public.post_reports (
  id          uuid primary key default gen_random_uuid(),
  post_id     uuid not null references public.posts(id) on delete cascade,
  reporter_id uuid not null references public.profiles(id) on delete cascade,
  reason      text not null check (reason in ('offensive','harassment','hate','spam','inappropriate','other')),
  created_at  timestamptz not null default now(),
  unique (post_id, reporter_id)
);

-- Seguir a una persona (entrenador o administrador de club)
create table if not exists public.profile_follows (
  user_id    uuid not null references public.profiles(id) on delete cascade,
  target_id  uuid not null references public.profiles(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (user_id, target_id),
  check (user_id <> target_id)
);
create index if not exists profile_follows_target_idx on public.profile_follows (target_id);

alter table public.posts           enable row level security;
alter table public.post_media      enable row level security;
alter table public.post_saves      enable row level security;
alter table public.post_reports    enable row level security;
alter table public.profile_follows enable row level security;
revoke all on public.posts, public.post_media, public.post_saves, public.post_reports, public.profile_follows
  from anon, authenticated;

-- ---------------------------------------------------------------------
-- 2. Los resúmenes aprobados también son publicaciones
-- ---------------------------------------------------------------------
create or replace function public.trg_summary_post()
returns trigger language plpgsql security definer set search_path = public as $fn$
begin
  if new.status = 'approved' then
    insert into public.posts (id, kind, match_id, author_id, academy_id, team_id, audience, comments_enabled, created_at)
    select new.match_id, 'summary', new.match_id, new.approved_by, m.academy_id, m.home_team_id,
           coalesce(new.visibility, 'team'), new.comments_enabled, coalesce(new.approved_at, now())
      from public.matches m where m.id = new.match_id
    on conflict (id) do update
      set author_id = excluded.author_id, audience = excluded.audience,
          comments_enabled = excluded.comments_enabled, created_at = excluded.created_at;
  end if;
  return null;
end $fn$;
revoke execute on function public.trg_summary_post() from public, anon, authenticated;
drop trigger if exists trg_summary_post on public.match_summaries;
create trigger trg_summary_post after insert or update on public.match_summaries
  for each row execute function public.trg_summary_post();

-- Los que ya estaban aprobados (o tienen actividad)
insert into public.posts (id, kind, match_id, author_id, academy_id, team_id, audience, comments_enabled, created_at)
select s.match_id, 'summary', s.match_id, s.approved_by, m.academy_id, m.home_team_id,
       coalesce(s.visibility, 'team'), s.comments_enabled, coalesce(s.approved_at, s.updated_at)
  from public.match_summaries s join public.matches m on m.id = s.match_id
 where s.status = 'approved'
    or exists (select 1 from public.post_likes l where l.match_id = s.match_id)
    or exists (select 1 from public.post_comments c where c.match_id = s.match_id)
    or exists (select 1 from public.comment_strikes k where k.match_id = s.match_id)
on conflict (id) do nothing;

-- Me gusta, comentarios y strikes apuntan a la publicación (antes, solo a un resumen)
alter table public.post_likes      drop constraint if exists post_likes_match_id_fkey;
alter table public.post_likes      add  constraint post_likes_match_id_fkey
  foreign key (match_id) references public.posts(id) on delete cascade;
alter table public.post_comments   drop constraint if exists post_comments_match_id_fkey;
alter table public.post_comments   add  constraint post_comments_match_id_fkey
  foreign key (match_id) references public.posts(id) on delete cascade;
alter table public.comment_strikes drop constraint if exists comment_strikes_match_id_fkey;
alter table public.comment_strikes add  constraint comment_strikes_match_id_fkey
  foreign key (match_id) references public.posts(id) on delete set null;

-- ---------------------------------------------------------------------
-- 3. Permisos: quién publica, quién ve y quién modera
-- ---------------------------------------------------------------------
-- ¿Puedo publicar en nombre de este club? Su administrador o un entrenador suyo, mayor de edad.
create or replace function public.can_publish_as(p_academy uuid)
returns boolean language sql stable security definer set search_path = public as $fn$
  select coalesce(public.my_age(), 18) >= 18
     and exists (select 1 from public.academies a where a.id = p_academy and a.status <> 'suspended')
     and (public.has_academy_role(p_academy, 'adm')
          or public.has_academy_role(p_academy, 'dt')
          or exists (select 1 from public.team_staff ts join public.teams t on t.id = ts.team_id
                      where ts.user_id = auth.uid() and t.academy_id = p_academy))
$fn$;

-- ¿Puedo publicar en algún club? (para subir archivos y mostrar el «+»)
create or replace function public.can_publish_posts()
returns boolean language sql stable security definer set search_path = public as $fn$
  select exists (select 1 from public.academy_memberships m
                  where m.user_id = auth.uid() and m.status = 'active' and public.can_publish_as(m.academy_id))
      or exists (select 1 from public.team_staff ts join public.teams t on t.id = ts.team_id
                  where ts.user_id = auth.uid() and public.can_publish_as(t.academy_id))
$fn$;

-- El club «por dentro»: miembros, entrenadores, y jugadores o apoderados de cualquiera de sus equipos
create or replace function public.is_academy_circle(p_academy uuid)
returns boolean language sql stable security definer set search_path = public as $fn$
  select public.is_academy_member(p_academy)
      or exists (select 1 from public.team_staff ts join public.teams t on t.id = ts.team_id
                  where ts.user_id = auth.uid() and t.academy_id = p_academy)
      or exists (select 1 from public.teams t
                  join public.team_players tp on tp.team_id = t.id and tp.status = 'active'
                  join public.players pl on pl.id = tp.player_id
                 where t.academy_id = p_academy
                   and (pl.user_id = auth.uid() or public.is_guardian_of(pl.id)))
$fn$;

-- ¿Puedo ver esta publicación? (p_match = id de la publicación)
create or replace function public.can_view_post(p_match uuid)
returns boolean language sql stable security definer set search_path = public as $fn$
  select auth.uid() is not null and (
    -- Publicación libre
    exists (
      select 1 from public.posts p
      where p.id = p_match and p.kind <> 'summary' and p.deleted_at is null and (
        p.author_id = auth.uid()
        or p.audience = 'public'
        or public.is_platform_admin()
        or public.has_academy_role(p.academy_id, 'adm')
        or (p.audience in ('followers', 'academy') and public.is_academy_circle(p.academy_id))
        or (p.audience = 'followers' and (
              exists (select 1 from public.profile_follows f where f.user_id = auth.uid() and f.target_id = p.author_id)
              or exists (select 1 from public.follows f where f.user_id = auth.uid()
                          and (f.academy_id = p.academy_id or f.team_id = p.team_id))))
        or (p.audience = 'team' and p.team_id is not null and public.is_team_member_or_family(p.team_id))))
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
              or (m.away_team_id is not null and public.is_academy_member(public.team_academy(m.away_team_id))))))))
$fn$;

-- ¿Puedo moderarla? Quien la publicó, la administración del club o el superadmin.
create or replace function public.can_moderate_post(p_match uuid)
returns boolean language sql stable security definer set search_path = public as $fn$
  select exists (select 1 from public.posts p
                  where p.id = p_match and p.kind <> 'summary' and p.deleted_at is null
                    and (p.author_id = auth.uid() or public.is_platform_admin() or public.has_academy_role(p.academy_id, 'adm')))
      or exists (select 1 from public.match_summaries s
                  where s.match_id = p_match and s.status = 'approved'
                    and (s.approved_by = auth.uid() or public.is_match_manager(p_match)))
$fn$;

-- Lectura directa solo para Realtime (avisa de publicaciones nuevas a quien puede verlas)
grant select on public.posts to authenticated;
drop policy if exists posts_select on public.posts;
create policy posts_select on public.posts for select to authenticated using (public.can_view_post(id));

-- ---------------------------------------------------------------------
-- 4. Archivos: bucket privado
-- ---------------------------------------------------------------------
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('post-media', 'post-media', false, 20971520, array['image/jpeg', 'video/mp4'])
on conflict (id) do update set public = false, file_size_limit = 20971520,
  allowed_mime_types = array['image/jpeg', 'video/mp4'];

-- ¿Este archivo pertenece a una publicación que puedo ver?
create or replace function public.can_view_post_file(p_name text)
returns boolean language sql stable security definer set search_path = public as $fn$
  select exists (select 1 from public.post_media pm
                  where (pm.path = p_name or pm.thumb_path = p_name) and public.can_view_post(pm.post_id))
$fn$;

-- ¿Ya está en una publicación? (entonces no se puede borrar)
create or replace function public.post_file_in_use(p_name text)
returns boolean language sql stable security definer set search_path = public as $fn$
  select exists (select 1 from public.post_media pm where pm.path = p_name or pm.thumb_path = p_name)
$fn$;

-- Ruta: {mi_id}/{id_publicación}/{archivo}. No hay UPDATE: un archivo publicado no se cambia.
drop policy if exists post_media_files_select on storage.objects;
create policy post_media_files_select on storage.objects for select to authenticated
  using (bucket_id = 'post-media'
         and (public.can_view_post_file(name)
              or ((storage.foldername(name))[1] = (select auth.uid())::text and not public.post_file_in_use(name))));
drop policy if exists post_media_files_insert on storage.objects;
create policy post_media_files_insert on storage.objects for insert to authenticated
  with check (bucket_id = 'post-media'
              and (storage.foldername(name))[1] = (select auth.uid())::text
              and public.can_publish_posts());
-- Solo se limpian subidas que no llegaron a publicarse
drop policy if exists post_media_files_delete on storage.objects;
create policy post_media_files_delete on storage.objects for delete to authenticated
  using (bucket_id = 'post-media'
         and (storage.foldername(name))[1] = (select auth.uid())::text
         and not public.post_file_in_use(name));

-- ---------------------------------------------------------------------
-- 5. Publicar, editar, eliminar, guardar y reportar
-- ---------------------------------------------------------------------
-- p_media: [{kind, path, thumb, width, height, duration_ms}] · hasta 5 fotos o 1 video
create or replace function public.post_create(
  p_id uuid, p_academy uuid, p_team uuid, p_audience text, p_body text,
  p_media jsonb default '[]'::jsonb, p_comments boolean default true, p_consent boolean default false)
returns uuid language plpgsql security definer set search_path = public as $fn$
declare
  v_uid uuid := auth.uid(); v_body text := trim(coalesce(p_body, '')); v_media jsonb := coalesce(p_media, '[]'::jsonb);
  v_n int; v_videos int; v_kind text; r record; v_prefix text;
begin
  if v_uid is null then raise exception 'No autenticado'; end if;
  if p_id is null then raise exception 'Falta el identificador de la publicación'; end if;
  if not public.can_publish_as(p_academy) then
    raise exception 'Solo entrenadores y administradores del club pueden publicar';
  end if;
  if p_audience is null or p_audience not in ('public', 'followers', 'academy', 'team') then
    raise exception 'Elige quién puede ver la publicación';
  end if;
  if p_audience = 'team' and p_team is null then raise exception 'Elige el equipo que verá la publicación'; end if;
  if p_team is not null and (public.team_academy(p_team) is distinct from p_academy
      or not (public.has_academy_role(p_academy, 'adm') or public.is_team_staff(p_team))) then
    raise exception 'Solo puedes publicar para tus equipos';
  end if;
  if jsonb_typeof(v_media) <> 'array' then raise exception 'Archivos inválidos'; end if;
  select count(*), count(*) filter (where x->>'kind' = 'video') into v_n, v_videos from jsonb_array_elements(v_media) x;
  if v_n = 0 and v_body = '' then raise exception 'Escribe algo o agrega una foto o un video'; end if;
  if char_length(v_body) > 2200 then raise exception 'El texto es muy largo (máx. 2200 caracteres)'; end if;
  if v_videos > 0 and v_n > 1 then raise exception 'Se publica un solo video, sin fotos'; end if;
  if v_n > 5 then raise exception 'Se publican 5 fotos como máximo'; end if;
  if v_n > 0 and not coalesce(p_consent, false) then
    raise exception 'Confirma que tienes autorización de las personas que aparecen';
  end if;
  if public._is_offensive(v_body) then raise exception 'El texto tiene lenguaje ofensivo. Cámbialo para publicar.'; end if;
  if (select count(*) from public.posts where author_id = v_uid and kind <> 'summary' and created_at > now() - interval '1 minute') >= 3
     or (select count(*) from public.posts where author_id = v_uid and kind <> 'summary' and created_at > now() - interval '1 day') >= 20 then
    raise exception 'Vas muy rápido: espera un momento antes de publicar otra vez';
  end if;

  v_kind := case when v_videos > 0 then 'video' when v_n > 0 then 'photo' else 'text' end;
  insert into public.posts (id, kind, author_id, academy_id, team_id, audience, body, comments_enabled, media_consent)
  values (p_id, v_kind, v_uid, p_academy, p_team, p_audience, v_body, coalesce(p_comments, true), v_n > 0);

  v_prefix := v_uid::text || '/' || p_id::text || '/';
  for r in select x, ord from jsonb_array_elements(v_media) with ordinality t(x, ord) loop
    if coalesce(r.x->>'kind', '') not in ('image', 'video')
       or coalesce(r.x->>'path', '') !~ ('^' || v_prefix || '[A-Za-z0-9._-]+$')
       or (r.x->>'thumb' is not null and r.x->>'thumb' !~ ('^' || v_prefix || '[A-Za-z0-9._-]+$')) then
      raise exception 'Archivo inválido';
    end if;
    if not exists (select 1 from storage.objects o where o.bucket_id = 'post-media' and o.name = r.x->>'path')
       or (r.x->>'thumb' is not null
           and not exists (select 1 from storage.objects o where o.bucket_id = 'post-media' and o.name = r.x->>'thumb')) then
      raise exception 'El archivo no terminó de subirse. Inténtalo de nuevo.';
    end if;
    insert into public.post_media (post_id, position, kind, path, thumb_path, width, height, duration_ms)
    values (p_id, r.ord - 1, r.x->>'kind', r.x->>'path', r.x->>'thumb',
            (r.x->>'width')::int, (r.x->>'height')::int, (r.x->>'duration_ms')::int);
  end loop;
  perform public.log_audit('post_created', 'post', p_id,
    jsonb_build_object('kind', v_kind, 'audience', p_audience, 'academy_id', p_academy, 'team_id', p_team, 'consent', v_n > 0));
  return p_id;
end $fn$;

-- Editar el texto: solo quien la publicó. El texto anterior queda en la auditoría.
create or replace function public.post_edit(p_post uuid, p_body text)
returns void language plpgsql security definer set search_path = public as $fn$
declare p public.posts%rowtype; v_body text := trim(coalesce(p_body, ''));
begin
  select * into p from public.posts where id = p_post for update;
  if not found or p.kind = 'summary' or p.deleted_at is not null or p.author_id is distinct from auth.uid() then
    raise exception 'No puedes editar esta publicación';
  end if;
  if char_length(v_body) > 2200 then raise exception 'El texto es muy largo (máx. 2200 caracteres)'; end if;
  if v_body = '' and p.kind = 'text' then raise exception 'Escribe algo'; end if;
  if public._is_offensive(v_body) then raise exception 'El texto tiene lenguaje ofensivo. Cámbialo para publicar.'; end if;
  perform public.log_audit('post_edited', 'post', p.id, jsonb_build_object('old', p.body, 'new', v_body));
  update public.posts set body = v_body, edited_at = now() where id = p.id;
end $fn$;

-- Eliminar: deja de verse, pero la fila y los archivos quedan como registro.
create or replace function public.post_delete(p_post uuid)
returns void language plpgsql security definer set search_path = public as $fn$
declare p public.posts%rowtype; v_mine boolean;
begin
  select * into p from public.posts where id = p_post for update;
  if not found or p.kind = 'summary' or p.deleted_at is not null or not public.can_moderate_post(p_post) then
    raise exception 'No puedes eliminar esta publicación';
  end if;
  v_mine := p.author_id = auth.uid();
  update public.posts set deleted_at = now(), deleted_by = auth.uid(),
         removed_reason = case when v_mine then 'author' else 'moderator' end where id = p.id;
  perform public.log_audit('post_deleted', 'post', p.id,
    jsonb_build_object('author', p.author_id, 'by_moderator', not v_mine, 'body', p.body));
  if not v_mine then
    perform public._notify(p.author_id, 'moderation_post_removed', 'Publicación eliminada',
      'La administración eliminó una de tus publicaciones.', jsonb_build_object('post_id', p.id));
  end if;
end $fn$;

-- Guardar / quitar de guardados (privado). Devuelve true si quedó guardada.
create or replace function public.toggle_post_save(p_post uuid)
returns boolean language plpgsql security definer set search_path = public as $fn$
begin
  if auth.uid() is null then raise exception 'No autenticado'; end if;
  delete from public.post_saves where user_id = auth.uid() and post_id = p_post;
  if found then return false; end if;
  if not public.can_view_post(p_post) then raise exception 'Publicación no disponible'; end if;
  insert into public.post_saves (user_id, post_id) values (auth.uid(), p_post) on conflict do nothing;
  return true;
end $fn$;

-- Reportar una publicación libre ajena. Con 3 personas distintas se retira.
create or replace function public.report_post(p_post uuid, p_reason text)
returns jsonb language plpgsql security definer set search_path = public as $fn$
declare p public.posts%rowtype; v_n int;
begin
  if auth.uid() is null then raise exception 'No autenticado'; end if;
  select * into p from public.posts where id = p_post for update;
  if not found or p.kind = 'summary' or not public.can_view_post(p_post) then raise exception 'Publicación no disponible'; end if;
  if p.author_id = auth.uid() then raise exception 'No puedes reportar tu propia publicación'; end if;
  if p_reason is null or p_reason not in ('offensive','harassment','hate','spam','inappropriate','other') then
    raise exception 'Elige el motivo del reporte';
  end if;
  if exists (select 1 from public.post_reports where post_id = p.id and reporter_id = auth.uid()) then
    raise exception 'Ya reportaste esta publicación';
  end if;
  insert into public.post_reports (post_id, reporter_id, reason) values (p.id, auth.uid(), p_reason);
  select count(*) into v_n from public.post_reports where post_id = p.id;
  perform public.log_audit('post_reported', 'post', p.id, jsonb_build_object('reason', p_reason, 'reports', v_n));
  if v_n < 3 then return jsonb_build_object('reports', v_n, 'removed', false); end if;
  update public.posts set deleted_at = now(), removed_reason = 'reports' where id = p.id;
  perform public.log_audit('post_removed_by_reports', 'post', p.id, jsonb_build_object('author', p.author_id, 'body', p.body));
  perform public._notify(p.author_id, 'moderation_post_removed', 'Tu publicación fue retirada',
    'Una de tus publicaciones fue retirada por reportes de la comunidad.', jsonb_build_object('post_id', p.id));
  return jsonb_build_object('reports', v_n, 'removed', true);
end $fn$;

-- ---------------------------------------------------------------------
-- 6. Comentarios: las funciones de antes, ahora para cualquier publicación
-- ---------------------------------------------------------------------
create or replace function public.add_post_comment(p_match uuid, p_body text)
returns jsonb language plpgsql security definer set search_path = public as $fn$
declare v_id uuid; v_body text := trim(coalesce(p_body, '')); p public.posts%rowtype;
        v_until timestamptz; v_strikes int;
begin
  if auth.uid() is null then raise exception 'No autenticado'; end if;
  if not public.can_view_post(p_match) then raise exception 'Publicación no disponible'; end if;
  v_until := public._comment_ban_until(auth.uid());
  if v_until is not null then
    raise exception 'No puedes comentar hasta el % (se eliminaron 3 de tus comentarios en una semana)',
      to_char(v_until at time zone 'America/Lima', 'DD/MM/YYYY HH24:MI');
  end if;
  select * into p from public.posts where id = p_match;
  if not p.comments_enabled then raise exception 'Los comentarios están desactivados en esta publicación'; end if;
  if char_length(v_body) < 1 then raise exception 'Escribe un comentario'; end if;
  if char_length(v_body) > 500 then raise exception 'El comentario es muy largo (máx. 500 caracteres)'; end if;
  if (select count(*) from public.post_comments
       where user_id = auth.uid() and created_at > now() - interval '1 minute') >= 5 then
    raise exception 'Vas muy rápido: espera un momento antes de comentar otra vez';
  end if;

  -- Filtro: no se publica, cuenta como strike y se avisa
  if public._is_offensive(v_body) then
    v_strikes := public._comment_strike(auth.uid(), null, p_match, 'filter', v_body);
    perform public._notify(auth.uid(), 'moderation_comment_blocked', 'Comentario eliminado automáticamente',
      'Tu comentario «' || left(v_body, 80) || '» tenía lenguaje ofensivo y se eliminó automáticamente. Strike '
        || least(v_strikes, 3) || ' de 3 esta semana.',
      jsonb_build_object('post_id', p_match, 'match_id', p.match_id));
    perform public.log_audit('comment_blocked', 'post', p_match, jsonb_build_object('text', v_body));
    return jsonb_build_object('id', null, 'blocked', true, 'strikes', v_strikes,
                              'banned_until', public._comment_ban_until(auth.uid()));
  end if;

  insert into public.post_comments (match_id, user_id, body) values (p_match, auth.uid(), v_body)
  returning id into v_id;
  if p.author_id is not null and p.author_id <> auth.uid() then
    perform public._notify(p.author_id, 'post_comment', 'Nuevo comentario',
      public._public_profile_name(auth.uid()) || ' comentó tu publicación: «' || left(v_body, 80) || '»',
      jsonb_build_object('post_id', p_match, 'match_id', p.match_id, 'comment_id', v_id));
  end if;
  return jsonb_build_object('id', v_id, 'blocked', false, 'strikes', null, 'banned_until', null);
end $fn$;

create or replace function public.delete_post_comment(p_comment uuid)
returns void language plpgsql security definer set search_path = public as $fn$
declare c public.post_comments%rowtype; v_mod boolean;
begin
  select * into c from public.post_comments where id = p_comment for update;
  if not found or c.deleted_at is not null then raise exception 'Comentario no encontrado'; end if;
  v_mod := public.can_moderate_post(c.match_id);
  if c.user_id <> auth.uid() and not v_mod then raise exception 'No puedes eliminar este comentario'; end if;
  perform public.log_audit('delete_post_comment', 'post_comment', c.id,
    jsonb_build_object('post_id', c.match_id, 'author', c.user_id, 'original_text', c.body,
                       'by_moderator', c.user_id <> auth.uid()));
  update public.post_comments set deleted_at = now(), deleted_by = auth.uid(), body = '' where id = c.id;
  if c.user_id <> auth.uid() then
    perform public._notify(c.user_id, 'post_comment_removed', 'Comentario eliminado',
      'Quien modera la publicación eliminó tu comentario.', jsonb_build_object('post_id', c.match_id));
  end if;
end $fn$;

create or replace function public.set_post_comments_enabled(p_match uuid, p_enabled boolean)
returns void language plpgsql security definer set search_path = public as $fn$
begin
  if not public.can_moderate_post(p_match) then raise exception 'Solo quien publicó puede cambiar esto'; end if;
  -- En un resumen, el disparador copia el cambio a posts
  update public.match_summaries set comments_enabled = coalesce(p_enabled, true) where match_id = p_match;
  update public.posts set comments_enabled = coalesce(p_enabled, true) where id = p_match;
  perform public.log_audit('post_comments_enabled', 'post', p_match, jsonb_build_object('enabled', p_enabled));
end $fn$;

-- ---------------------------------------------------------------------
-- 7. Listas de publicaciones (una sola función para todas las pantallas)
--    p_scope: home (todo lo que puedo ver) · following (de quienes sigo y mías) · author / academy /
--    team (perfil de p_id) · saved_video / saved_other (mis guardados) · one (p_id)
--    p_before: para cargar más antiguas (valor sort_at de la última recibida).
-- ---------------------------------------------------------------------
create or replace function public.get_posts(
  p_scope text default 'home', p_id uuid default null, p_before timestamptz default null, p_limit int default 20)
returns table (
  post_id uuid, kind text, match_id uuid, published_at timestamptz, edited boolean, text text, visibility text,
  author_id uuid, author_name text, author_avatar text,
  academy_id uuid, academy_name text, academy_crest text, team_id uuid, team_name text,
  home_name text, away_name text, home_crest text, away_crest text, home_score int, away_score int,
  likes int, liked boolean, comments int, comments_enabled boolean,
  saved boolean, sort_at timestamptz, is_mine boolean, can_moderate boolean, can_report boolean, media jsonb)
language sql stable security definer set search_path = public as $fn$
  select p.id, p.kind, p.match_id, p.created_at, p.edited_at is not null,
         case when p.kind = 'summary' then coalesce(s.final_text, s.ai_text, '') else p.body end,
         case when p.kind = 'summary' then s.visibility else p.audience end,
         p.author_id, public._public_profile_name(p.author_id), pr.avatar_path,
         a.id, a.name, a.crest_path, t.id, t.name,
         ht.name, case when m.id is null then null else coalesce(at.name, m.away_external_name, 'Rival') end,
         ht.crest_path, at.crest_path, m.home_score::int, m.away_score::int,
         (select count(*) from public.post_likes l where l.match_id = p.id)::int,
         exists (select 1 from public.post_likes l where l.match_id = p.id and l.user_id = auth.uid()),
         (select count(*) from public.post_comments c where c.match_id = p.id and c.deleted_at is null)::int,
         p.comments_enabled,
         sv.post_id is not null,
         case when p_scope like 'saved%' then sv.created_at else p.created_at end,
         coalesce(p.author_id = auth.uid(), false),
         public.can_moderate_post(p.id),
         p.kind <> 'summary' and p.author_id is distinct from auth.uid()
           and not exists (select 1 from public.post_reports r where r.post_id = p.id and r.reporter_id = auth.uid()),
         coalesce((select jsonb_agg(jsonb_build_object('kind', pm.kind, 'path', pm.path, 'thumb', pm.thumb_path,
                     'width', pm.width, 'height', pm.height, 'duration_ms', pm.duration_ms) order by pm.position)
                     from public.post_media pm where pm.post_id = p.id), '[]'::jsonb)
  from public.posts p
  left join public.match_summaries s on s.match_id = p.match_id
  left join public.matches m on m.id = p.match_id
  left join public.teams ht on ht.id = m.home_team_id
  left join public.teams at on at.id = m.away_team_id
  left join public.academies a on a.id = p.academy_id
  left join public.teams t on t.id = p.team_id
  left join public.profiles pr on pr.id = p.author_id
  left join public.post_saves sv on sv.post_id = p.id and sv.user_id = auth.uid()
  where p.deleted_at is null
    and case p_scope
          when 'home' then true
          when 'following' then p.author_id = auth.uid()
               or exists (select 1 from public.profile_follows f where f.user_id = auth.uid() and f.target_id = p.author_id)
               or exists (select 1 from public.follows f where f.user_id = auth.uid()
                           and (f.academy_id = p.academy_id or f.team_id = p.team_id))
          when 'author'  then p.author_id = p_id
          when 'academy' then p.academy_id = p_id
          when 'team'    then p.team_id = p_id
          when 'saved_video' then sv.post_id is not null and p.kind = 'video'
          when 'saved_other' then sv.post_id is not null and p.kind <> 'video'
          when 'one' then p.id = p_id
          else false end
    and (p_before is null or case when p_scope like 'saved%' then sv.created_at else p.created_at end < p_before)
    and public.can_view_post(p.id)
  order by case when p_scope like 'saved%' then sv.created_at else p.created_at end desc, p.id
  limit least(greatest(coalesce(p_limit, 20), 1), 60)
$fn$;

-- ---------------------------------------------------------------------
-- 8. Permisos de las funciones y tiempo real
-- ---------------------------------------------------------------------
revoke execute on function public.can_publish_as(uuid), public.can_publish_posts(), public.is_academy_circle(uuid),
  public.can_view_post(uuid), public.can_moderate_post(uuid), public.can_view_post_file(text), public.post_file_in_use(text),
  public.post_create(uuid, uuid, uuid, text, text, jsonb, boolean, boolean), public.post_edit(uuid, text),
  public.post_delete(uuid), public.toggle_post_save(uuid), public.report_post(uuid, text),
  public.add_post_comment(uuid, text), public.delete_post_comment(uuid), public.set_post_comments_enabled(uuid, boolean),
  public.get_posts(text, uuid, timestamptz, int) from public, anon;
grant execute on function public.can_publish_as(uuid), public.can_publish_posts(), public.is_academy_circle(uuid),
  public.can_view_post(uuid), public.can_moderate_post(uuid), public.can_view_post_file(text), public.post_file_in_use(text),
  public.post_create(uuid, uuid, uuid, text, text, jsonb, boolean, boolean), public.post_edit(uuid, text),
  public.post_delete(uuid), public.toggle_post_save(uuid), public.report_post(uuid, text),
  public.add_post_comment(uuid, text), public.delete_post_comment(uuid), public.set_post_comments_enabled(uuid, boolean),
  public.get_posts(text, uuid, timestamptz, int) to authenticated;

do $rt$
begin
  if exists (select 1 from pg_publication where pubname = 'supabase_realtime')
     and not exists (select 1 from pg_publication_tables where pubname = 'supabase_realtime'
                      and schemaname = 'public' and tablename = 'posts') then
    alter publication supabase_realtime add table public.posts;
  end if;
end $rt$;

commit;
