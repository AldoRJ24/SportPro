-- =====================================================================
-- SportPro · Migración 034: bloqueos, nombres de usuario, menciones, hashtags y avisos sociales.
--
--   1. NOMBRE DE USUARIO (@diego.ramirez): se crea solo y se puede cambiar. En un menor se arma con su
--      primer nombre y una inicial, nunca con el apellido completo.
--   2. BLOQUEAR: las dos personas dejan de ver sus perfiles, publicaciones y comentarios, y no se
--      notifican. Los resúmenes de partido no se ocultan (son información del equipo). La administración
--      del club conserva la vista para poder moderar.
--   3. MENCIONES y HASHTAGS: se leen del texto en el servidor. El aviso de mención NO lleva el texto,
--      porque la persona mencionada podría no tener permiso para ver la publicación.
--   4. AVISOS nuevos: me gusta, me gusta en un comentario y menciones; y la lista de avisos trae a
--      quién los causó y la miniatura (my_notifications), para poder agruparlos como en Instagram.
--
-- Cómo ejecutarla: Supabase Dashboard → SQL Editor → pegar TODO → Run (transaccional e idempotente).
-- =====================================================================
begin;

-- ---------------------------------------------------------------------
-- 1. Nombre de usuario
-- ---------------------------------------------------------------------
alter table public.profiles add column if not exists username text
  check (username is null or username ~ '^[a-z0-9][a-z0-9._]{1,22}[a-z0-9]$');
create unique index if not exists profiles_username_uq on public.profiles (username);

create or replace function public._make_username(p_name text, p_birth date)
returns text language plpgsql volatile security definer set search_path = public as $fn$
declare v_words text[]; v_base text; v_try text; i int := 0;
begin
  v_words := regexp_split_to_array(trim(regexp_replace(translate(lower(coalesce(p_name, '')),
               'áàäâéèëêíìïîóòöôúùüûñ', 'aaaaeeeeiiiioooouuuun'), '[^a-z0-9]+', ' ', 'g')), ' ');
  v_base := case when coalesce(public.age_years(p_birth), 18) < 18
                 then coalesce(v_words[1], '') || left(coalesce(v_words[2], ''), 1)
                 else concat_ws('.', nullif(v_words[1], ''), nullif(v_words[2], '')) end;
  v_base := left(v_base, 18);
  v_base := trim(both '.' from v_base);
  if char_length(v_base) < 3 then v_base := 'usuario'; end if;
  v_try := v_base;
  while exists (select 1 from public.profiles where username = v_try) loop
    i := i + 1;
    v_try := v_base || (case when i < 5 then i + 1 else 100 + floor(random() * 9900)::int end)::text;
  end loop;
  return v_try;
end $fn$;

create or replace function public.trg_profile_username()
returns trigger language plpgsql security definer set search_path = public as $fn$
begin
  if new.username is null then new.username := public._make_username(new.full_name, new.birth_date); end if;
  return new;
end $fn$;
drop trigger if exists trg_profile_username on public.profiles;
create trigger trg_profile_username before insert on public.profiles
  for each row execute function public.trg_profile_username();

do $b$
declare r record;
begin
  for r in select id, full_name, birth_date from public.profiles where username is null loop
    update public.profiles set username = public._make_username(r.full_name, r.birth_date) where id = r.id;
  end loop;
end $b$;

create or replace function public.set_username(p_username text)
returns text language plpgsql security definer set search_path = public as $fn$
declare v text := lower(trim(both from replace(coalesce(p_username, ''), '@', '')));
begin
  if auth.uid() is null then raise exception 'No autenticado'; end if;
  if v !~ '^[a-z0-9][a-z0-9._]{1,22}[a-z0-9]$' or v ~ '\.\.' then
    raise exception 'El usuario lleva de 3 a 24 letras sin tildes, números, puntos o guiones bajos';
  end if;
  if public._is_offensive(replace(replace(v, '.', ' '), '_', ' ')) then raise exception 'Elige otro nombre de usuario'; end if;
  if exists (select 1 from public.profiles where username = v and id <> auth.uid()) then
    raise exception 'Ese nombre de usuario ya está en uso';
  end if;
  update public.profiles set username = v where id = auth.uid();
  return v;
end $fn$;

-- ---------------------------------------------------------------------
-- 2. Bloqueos
-- ---------------------------------------------------------------------
create table if not exists public.user_blocks (
  blocker_id uuid not null references public.profiles(id) on delete cascade,
  blocked_id uuid not null references public.profiles(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (blocker_id, blocked_id),
  check (blocker_id <> blocked_id)
);
create index if not exists user_blocks_blocked_idx on public.user_blocks (blocked_id);
alter table public.user_blocks enable row level security;
revoke all on public.user_blocks from anon, authenticated;

-- ¿Alguna de las dos bloqueó a la otra?
create or replace function public._blocked_pair(p_a uuid, p_b uuid)
returns boolean language sql stable security definer set search_path = public as $fn$
  select exists (select 1 from public.user_blocks
                  where (blocker_id = p_a and blocked_id = p_b) or (blocker_id = p_b and blocked_id = p_a))
$fn$;

create or replace function public.toggle_block(p_user uuid)
returns boolean language plpgsql security definer set search_path = public as $fn$
begin
  if auth.uid() is null then raise exception 'No autenticado'; end if;
  if p_user = auth.uid() then raise exception 'No puedes bloquearte a ti mismo'; end if;
  delete from public.user_blocks where blocker_id = auth.uid() and blocked_id = p_user;
  if found then return false; end if;
  if not exists (select 1 from public.profiles where id = p_user) then raise exception 'Perfil no encontrado'; end if;
  insert into public.user_blocks (blocker_id, blocked_id) values (auth.uid(), p_user) on conflict do nothing;
  -- Dejan de seguirse
  delete from public.profile_follows where (user_id = auth.uid() and target_id = p_user) or (user_id = p_user and target_id = auth.uid());
  delete from public.player_follows f using public.players pl
   where pl.id = f.player_id and ((f.user_id = auth.uid() and pl.user_id = p_user) or (f.user_id = p_user and pl.user_id = auth.uid()));
  perform public.log_audit('user_blocked', 'profile', p_user, '{}'::jsonb);
  return true;
end $fn$;

-- A quiénes bloqueé (para desbloquearlos)
create or replace function public.my_blocks()
returns table (user_id uuid, name text, photo text)
language sql stable security definer set search_path = public as $fn$
  select b.blocked_id, public._public_profile_name(b.blocked_id),
         case when coalesce(public.age_years(p.birth_date), 18) >= 18 then p.avatar_path end
  from public.user_blocks b join public.profiles p on p.id = b.blocked_id
  where b.blocker_id = auth.uid() order by b.created_at desc
$fn$;

create or replace function public.trg_follow_block_check()
returns trigger language plpgsql security definer set search_path = public as $fn$
begin
  if public._blocked_pair(new.user_id, new.target_id) then raise exception 'No se puede seguir a esta persona'; end if;
  return new;
end $fn$;
drop trigger if exists trg_follow_block_check on public.profile_follows;
create trigger trg_follow_block_check before insert on public.profile_follows
  for each row execute function public.trg_follow_block_check();

-- Audiencia de una publicación o historia libre (sin contar al autor ni a quienes moderan)
create or replace function public._audience_ok(p_audience text, p_author uuid, p_academy uuid, p_team uuid)
returns boolean language sql stable security definer set search_path = public as $fn$
  select p_audience = 'public'
      or (p_audience in ('followers', 'academy') and public.is_academy_circle(p_academy))
      or (p_audience = 'followers' and (
            exists (select 1 from public.profile_follows f where f.user_id = auth.uid() and f.target_id = p_author)
            or exists (select 1 from public.follows f where f.user_id = auth.uid()
                        and (f.academy_id = p_academy or f.team_id = p_team))))
      or (p_audience = 'team' and p_team is not null and public.is_team_member_or_family(p_team))
$fn$;

create or replace function public.can_view_post(p_match uuid)
returns boolean language sql stable security definer set search_path = public as $fn$
  select auth.uid() is not null and (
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
              or (m.away_team_id is not null and public.is_academy_member(public.team_academy(m.away_team_id))))))))
$fn$;

-- El perfil público de la 032 pasa a ser interno y se envuelve con el bloqueo y el nombre de usuario
do $r$
begin
  if to_regprocedure('public._public_profile(text, uuid)') is null then
    alter function public.public_profile(text, uuid) rename to _public_profile;
  end if;
  if to_regprocedure('public._delete_my_account()') is null then
    alter function public.delete_my_account() rename to _delete_my_account;
  end if;
end $r$;

-- Foto que puedo ver de una persona (la de un menor, solo si comparte club conmigo)
create or replace function public._visible_photo(p_user uuid)
returns text language sql stable security definer set search_path = public as $fn$
  select case when coalesce(public.age_years(p.birth_date), 18) >= 18 or p.id = auth.uid()
                or public.shares_academy_with_user(p.id) then p.avatar_path end
  from public.profiles p where p.id = p_user
$fn$;

create or replace function public.public_profile(p_kind text, p_id uuid)
returns jsonb language plpgsql stable security definer set search_path = public as $fn$
declare v jsonb; v_mine boolean := false;
begin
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

-- ---------------------------------------------------------------------
-- 3. Avisos: quién los causó, bloqueos y categoría
-- ---------------------------------------------------------------------
create or replace function public._is_social_kind(p_kind text)
returns boolean language sql immutable set search_path = public as $fn$
  select p_kind in ('post_comment', 'post_like', 'comment_like', 'mention', 'profile_follow', 'player_follow')
$fn$;

create or replace function public._notify(p_user uuid, p_kind text, p_title text, p_body text, p_data jsonb default '{}')
returns void language sql security definer set search_path = public as $fn$
  insert into public.notifications (user_id, kind, title, body, data)
  select p_user, p_kind, p_title, p_body,
         coalesce(p_data, '{}'::jsonb)
           || case when public._is_social_kind(p_kind) and auth.uid() is not null
                   then jsonb_build_object('actor_id', auth.uid()) else '{}'::jsonb end
  where p_user is not null
    and not (public._is_social_kind(p_kind) and auth.uid() is not null and public._blocked_pair(p_user, auth.uid()))
    and not exists (select 1 from public.notification_prefs np
                    where np.user_id = p_user
                      and np.category = public._notification_category(p_kind)
                      and not np.enabled);
$fn$;

create or replace function public._notification_category(p_kind text)
returns text language sql immutable set search_path = public as $fn$
  select case
    when p_kind = 'callup' or p_kind like 'match\_lineup%'   then 'callups'
    when p_kind = 'match_live'                               then 'live'
    when p_kind like 'post\_comment%' or public._is_social_kind(p_kind) then 'comments'
    when p_kind like 'fee\_%'                                then 'payments'
    when p_kind like 'guardian\_%' or p_kind like 'team\_join\_%'
      or p_kind like 'document\_%' or p_kind like 'tryout\_%'
      or p_kind like 'match\_challenge%'
      or p_kind = 'invite_used'                              then 'requests'
    else null end
$fn$;

-- Me gusta en una publicación: un aviso por persona y día. Si lo quita antes de leerse, el aviso se va.
create or replace function public.trg_post_like_notify()
returns trigger language plpgsql security definer set search_path = public as $fn$
declare v_author uuid;
begin
  if tg_op = 'DELETE' then
    delete from public.notifications where kind = 'post_like' and read_at is null
       and data->>'post_id' = old.match_id::text and data->>'actor_id' = old.user_id::text;
    return null;
  end if;
  select author_id into v_author from public.posts where id = new.match_id;
  if v_author is not null and v_author <> new.user_id
     and not exists (select 1 from public.notifications where user_id = v_author and kind = 'post_like'
                      and data->>'post_id' = new.match_id::text and data->>'actor_id' = new.user_id::text
                      and created_at > now() - interval '1 day') then
    perform public._notify(v_author, 'post_like', 'Nuevo me gusta',
      'A ' || public._public_profile_name(new.user_id) || ' le gustó tu publicación.',
      jsonb_build_object('post_id', new.match_id));
  end if;
  return null;
end $fn$;
drop trigger if exists trg_post_like_notify on public.post_likes;
create trigger trg_post_like_notify after insert or delete on public.post_likes
  for each row execute function public.trg_post_like_notify();

create or replace function public.trg_comment_like_notify()
returns trigger language plpgsql security definer set search_path = public as $fn$
declare c public.post_comments%rowtype;
begin
  if tg_op = 'DELETE' then
    delete from public.notifications where kind = 'comment_like' and read_at is null
       and data->>'comment_id' = old.comment_id::text and data->>'actor_id' = old.user_id::text;
    return null;
  end if;
  select * into c from public.post_comments where id = new.comment_id;
  if c.user_id <> new.user_id
     and not exists (select 1 from public.notifications where user_id = c.user_id and kind = 'comment_like'
                      and data->>'comment_id' = new.comment_id::text and data->>'actor_id' = new.user_id::text
                      and created_at > now() - interval '1 day') then
    perform public._notify(c.user_id, 'comment_like', 'Nuevo me gusta',
      'A ' || public._public_profile_name(new.user_id) || ' le gustó tu comentario: «' || left(c.body, 60) || '»',
      jsonb_build_object('post_id', c.match_id, 'comment_id', c.id));
  end if;
  return null;
end $fn$;
drop trigger if exists trg_comment_like_notify on public.post_comment_likes;
create trigger trg_comment_like_notify after insert or delete on public.post_comment_likes
  for each row execute function public.trg_comment_like_notify();

-- Mis avisos con quién los causó y la miniatura de la publicación. p_id: uno solo.
create or replace function public.my_notifications(p_id uuid default null, p_limit int default 80)
returns table (id uuid, kind text, title text, body text, data jsonb, read_at timestamptz, created_at timestamptz,
               actor_id uuid, actor_name text, actor_photo text, i_follow boolean, can_follow boolean,
               post_thumb text, post_video boolean)
language sql stable security definer set search_path = public as $fn$
  select n.id, n.kind, n.title, n.body, n.data, n.read_at, n.created_at,
         a.id, case when a.id is not null then public._public_profile_name(a.id) end,
         case when a.id is not null then public._visible_photo(a.id) end,
         exists (select 1 from public.profile_follows f where f.user_id = auth.uid() and f.target_id = a.id),
         n.kind in ('profile_follow', 'player_follow') and a.id is not null and public._is_club_person(a.id),
         m.thumb, coalesce(m.video, false)
  from public.notifications n
  left join public.profiles a on a.id = case when n.data->>'actor_id' ~ '^[0-9a-f-]{36}$' then (n.data->>'actor_id')::uuid end
  left join lateral (
    select coalesce(pm.thumb_path, pm.path) as thumb, pm.kind = 'video' as video from public.post_media pm
     where pm.post_id = case when n.data->>'post_id' ~ '^[0-9a-f-]{36}$' then (n.data->>'post_id')::uuid end
     order by pm.position limit 1) m on true
  where n.user_id = auth.uid() and (p_id is null or n.id = p_id)
    and (a.id is null or not public._blocked_pair(auth.uid(), a.id))
  order by n.created_at desc
  limit least(greatest(coalesce(p_limit, 80), 1), 200)
$fn$;

-- ---------------------------------------------------------------------
-- 4. Menciones y hashtags
-- ---------------------------------------------------------------------
create table if not exists public.post_mentions (
  post_id    uuid not null references public.posts(id) on delete cascade,
  comment_id uuid references public.post_comments(id) on delete cascade,
  user_id    uuid not null references public.profiles(id) on delete cascade,
  created_at timestamptz not null default now()
);
create unique index if not exists post_mentions_uq on public.post_mentions (post_id, coalesce(comment_id, post_id), user_id);
create index if not exists post_mentions_user_idx on public.post_mentions (user_id);

create table if not exists public.post_hashtags (
  post_id uuid not null references public.posts(id) on delete cascade,
  tag     text not null,
  primary key (post_id, tag)
);
create index if not exists post_hashtags_tag_idx on public.post_hashtags (tag);

alter table public.post_mentions enable row level security;
alter table public.post_hashtags enable row level security;
revoke all on public.post_mentions, public.post_hashtags from anon, authenticated;

-- Avisa a los mencionados (máx. 10). A un menor solo lo menciona alguien de su club.
create or replace function public._process_mentions(p_post uuid, p_comment uuid, p_text text)
returns void language plpgsql security definer set search_path = public as $fn$
declare r record;
begin
  for r in
    select distinct p.id from regexp_matches(lower(coalesce(p_text, '')), '@([a-z0-9][a-z0-9._]{1,22}[a-z0-9])', 'g') x(m)
      join public.profiles p on p.username = x.m[1]
     where p.id is distinct from auth.uid() and not public._blocked_pair(auth.uid(), p.id)
       and (coalesce(public.age_years(p.birth_date), 18) >= 18 or public.shares_academy_with_user(p.id))
     limit 10
  loop
    insert into public.post_mentions (post_id, comment_id, user_id) values (p_post, p_comment, r.id) on conflict do nothing;
    if found then
      perform public._notify(r.id, 'mention', 'Te mencionaron',
        public._public_profile_name(auth.uid()) || ' te mencionó en ' || case when p_comment is null then 'una publicación.' else 'un comentario.' end,
        jsonb_build_object('post_id', p_post, 'comment_id', p_comment));
    end if;
  end loop;
end $fn$;

create or replace function public.trg_post_text()
returns trigger language plpgsql security definer set search_path = public as $fn$
begin
  if new.kind = 'summary' then return null; end if;
  delete from public.post_hashtags where post_id = new.id;
  insert into public.post_hashtags (post_id, tag)
  select distinct new.id, lower(x.m[1]) from regexp_matches(new.body, '#([[:alnum:]_]{2,40})', 'g') x(m) limit 30
  on conflict do nothing;
  perform public._process_mentions(new.id, null, new.body);
  return null;
end $fn$;
drop trigger if exists trg_post_text on public.posts;
create trigger trg_post_text after insert or update of body on public.posts
  for each row execute function public.trg_post_text();

create or replace function public.trg_comment_mentions()
returns trigger language plpgsql security definer set search_path = public as $fn$
begin
  perform public._process_mentions(new.match_id, new.id, new.body);
  return null;
end $fn$;
drop trigger if exists trg_comment_mentions on public.post_comments;
create trigger trg_comment_mentions after insert on public.post_comments
  for each row execute function public.trg_comment_mentions();

-- Buscar personas: con cargo en un club, o de mi club. Un menor se busca y se muestra como «Nombre I.».
create or replace function public.search_people(p_q text)
returns table (user_id uuid, name text, username text, photo text, detail text)
language sql stable security definer set search_path = public as $fn$
  with q as (select replace(replace(replace(lower(trim(both '@ ' from coalesce(p_q, ''))), '\', ''), '%', ''), '_', '\_') as t)
  select p.id, public._public_profile_name(p.id), p.username, public._visible_photo(p.id),
         (select string_agg(distinct a.name, ', ') from public.academies a
           where exists (select 1 from public.academy_memberships m where m.user_id = p.id and m.academy_id = a.id
                          and m.status = 'active' and m.role in ('adm', 'dt')))
  from public.profiles p, q
  where auth.uid() is not null and char_length(q.t) >= 2 and p.id <> auth.uid()
    and p.full_name <> 'Cuenta eliminada'
    and (public._is_club_person(p.id) or public.shares_academy_with_user(p.id))
    and not public._blocked_pair(auth.uid(), p.id)
    and (p.username like q.t || '%' or lower(public._public_profile_name(p.id)) like '%' || q.t || '%')
  order by (p.username = q.t) desc, 2 limit 20
$fn$;

create or replace function public.resolve_username(p_username text)
returns uuid language sql stable security definer set search_path = public as $fn$
  select p.id from public.profiles p where p.username = lower(trim(both '@ ' from coalesce(p_username, '')))
     and auth.uid() is not null and not public._blocked_pair(auth.uid(), p.id)
$fn$;

-- Hashtags de los últimos 30 días, contando solo lo que puedo ver
create or replace function public.search_tags(p_q text default '')
returns table (tag text, posts int)
language sql stable security definer set search_path = public as $fn$
  select h.tag, count(*)::int
  from public.post_hashtags h join public.posts p on p.id = h.post_id
  where p.deleted_at is null and p.created_at > now() - interval '30 days'
    and starts_with(h.tag, lower(trim(both '# ' from coalesce(p_q, ''))))
    and public.can_view_post(p.id)
  group by h.tag order by count(*) desc, h.tag limit 15
$fn$;

-- Listas: se agrega p_tag (scope «tag») y el usuario del autor
drop function if exists public.get_posts(text, uuid, timestamptz, int);
drop function if exists public.get_posts(text, uuid, timestamptz, int, text);
create function public.get_posts(
  p_scope text default 'home', p_id uuid default null, p_before timestamptz default null, p_limit int default 20,
  p_tag text default null)
returns table (
  post_id uuid, kind text, match_id uuid, published_at timestamptz, edited boolean, text text, visibility text,
  author_id uuid, author_name text, author_avatar text, author_username text,
  academy_id uuid, academy_name text, academy_crest text, team_id uuid, team_name text,
  home_name text, away_name text, home_crest text, away_crest text, home_score int, away_score int,
  likes int, liked boolean, comments int, comments_enabled boolean,
  saved boolean, sort_at timestamptz, is_mine boolean, can_moderate boolean, can_report boolean, media jsonb)
language sql stable security definer set search_path = public as $fn$
  select p.id, p.kind, p.match_id, p.created_at, p.edited_at is not null,
         case when p.kind = 'summary' then coalesce(s.final_text, s.ai_text, '') else p.body end,
         case when p.kind = 'summary' then s.visibility else p.audience end,
         p.author_id, public._public_profile_name(p.author_id), pr.avatar_path, pr.username,
         a.id, a.name, a.crest_path, t.id, t.name,
         ht.name, case when m.id is null then null else coalesce(at.name, m.away_external_name, 'Rival') end,
         ht.crest_path, at.crest_path, m.home_score::int, m.away_score::int,
         (select count(*) from public.post_likes l where l.match_id = p.id)::int,
         exists (select 1 from public.post_likes l where l.match_id = p.id and l.user_id = auth.uid()),
         (select count(*) from public.post_comments c where c.match_id = p.id and c.deleted_at is null
             and not public._blocked_pair(auth.uid(), c.user_id))::int,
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
          -- La administración ve lo de quien bloqueó solo al moderar (perfil del club), no en su inicio
          when 'home' then p.kind = 'summary' or not public._blocked_pair(auth.uid(), p.author_id)
          when 'following' then (p.kind = 'summary' or not public._blocked_pair(auth.uid(), p.author_id)) and (
               p.author_id = auth.uid()
               or exists (select 1 from public.profile_follows f where f.user_id = auth.uid() and f.target_id = p.author_id)
               or exists (select 1 from public.follows f where f.user_id = auth.uid()
                           and (f.academy_id = p.academy_id or f.team_id = p.team_id)))
          when 'author'  then p.author_id = p_id
          when 'academy' then p.academy_id = p_id
          when 'team'    then p.team_id = p_id
          when 'tag'     then exists (select 1 from public.post_hashtags h where h.post_id = p.id and h.tag = lower(p_tag))
          when 'saved_video' then sv.post_id is not null and p.kind = 'video'
          when 'saved_other' then sv.post_id is not null and p.kind <> 'video'
          when 'one' then p.id = p_id
          else false end
    and (p_before is null or case when p_scope like 'saved%' then sv.created_at else p.created_at end < p_before)
    and public.can_view_post(p.id)
  order by case when p_scope like 'saved%' then sv.created_at else p.created_at end desc, p.id
  limit least(greatest(coalesce(p_limit, 20), 1), 60)
$fn$;

drop function if exists public.get_post_comments(uuid);
create function public.get_post_comments(p_match uuid)
returns table (id uuid, user_id uuid, author_name text, author_avatar text, author_username text, body text,
               created_at timestamptz, is_mine boolean, can_delete boolean,
               can_report boolean, reported_by_me boolean, likes int, liked boolean)
language sql stable security definer set search_path = public as $fn$
  select c.id, c.user_id, public._public_profile_name(c.user_id), p.avatar_path, p.username, c.body, c.created_at,
         c.user_id = auth.uid(),
         c.user_id = auth.uid() or public.can_moderate_post(c.match_id),
         c.user_id <> auth.uid(),
         exists (select 1 from public.comment_reports r where r.comment_id = c.id and r.reporter_id = auth.uid()),
         (select count(*) from public.post_comment_likes l where l.comment_id = c.id)::int,
         exists (select 1 from public.post_comment_likes l where l.comment_id = c.id and l.user_id = auth.uid())
  from public.post_comments c
  left join public.profiles p on p.id = c.user_id
  where c.match_id = p_match and c.deleted_at is null and public.can_view_post(p_match)
    and not public._blocked_pair(auth.uid(), c.user_id)
  order by c.created_at asc
  limit 300
$fn$;

-- ---------------------------------------------------------------------
-- 5. Eliminar la cuenta: también bloqueos, menciones y usuario (la parte de siempre sigue igual)
-- ---------------------------------------------------------------------
create or replace function public.delete_my_account()
returns void language plpgsql security definer set search_path = public as $fn$
declare v_uid uuid := auth.uid();
begin
  if v_uid is null then raise exception 'Inicia sesión para eliminar tu cuenta'; end if;
  delete from public.user_blocks where blocker_id = v_uid or blocked_id = v_uid;
  delete from public.post_mentions where user_id = v_uid;
  perform public._delete_my_account();
  update public.profiles set username = 'eliminado' || substr(replace(v_uid::text, '-', ''), 1, 12) where id = v_uid;
end $fn$;

-- ---------------------------------------------------------------------
-- 6. Permisos
-- ---------------------------------------------------------------------
revoke execute on function public._make_username(text, date), public._blocked_pair(uuid, uuid), public._visible_photo(uuid),
  public._audience_ok(text, uuid, uuid, uuid), public._is_social_kind(text), public._process_mentions(uuid, uuid, text),
  public._public_profile(text, uuid), public._delete_my_account(), public.trg_profile_username(), public.trg_follow_block_check(),
  public.trg_post_like_notify(), public.trg_comment_like_notify(), public.trg_post_text(), public.trg_comment_mentions(),
  public._notify(uuid, text, text, text, jsonb), public._notification_category(text)
  from public, anon, authenticated;
revoke execute on function public.set_username(text), public.toggle_block(uuid), public.my_blocks(), public.can_view_post(uuid),
  public.public_profile(text, uuid), public.my_notifications(uuid, int), public.search_people(text), public.resolve_username(text),
  public.search_tags(text), public.get_posts(text, uuid, timestamptz, int, text), public.get_post_comments(uuid),
  public.delete_my_account() from public, anon;
grant execute on function public.set_username(text), public.toggle_block(uuid), public.my_blocks(), public.can_view_post(uuid),
  public.public_profile(text, uuid), public.my_notifications(uuid, int), public.search_people(text), public.resolve_username(text),
  public.search_tags(text), public.get_posts(text, uuid, timestamptz, int, text), public.get_post_comments(uuid),
  public.delete_my_account() to authenticated;

commit;
