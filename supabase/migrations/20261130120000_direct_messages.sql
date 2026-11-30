-- =====================================================================
-- SportPro · Migración 036: mensajes directos entre dos personas.
--
--   1. QUIÉN: solo administradores de club, entrenadores y apoderados, mayores de edad. Los jugadores no.
--        · Si comparten un club, se escriben directo.
--        · Si no, hace falta que uno tenga cargo en un club, y el primer mensaje llega como SOLICITUD:
--          un solo texto, sin archivos, hasta que la otra persona acepte.
--        · Dos apoderados de clubes distintos no se pueden escribir.
--   2. QUÉ: texto, fotos, videos, notas de voz y publicaciones compartidas; responder, reaccionar,
--      anular el envío, silenciar, ocultar el chat y reportar.
--   3. ARCHIVOS: bucket PRIVADO «chat-media» (máx. 20 MB). Solo los abren las dos personas.
--   4. Nada se borra: al anular un envío el contenido pasa a message_trash (que nadie lee desde la app),
--      por si hay un reporte.
--
-- Cómo ejecutarla: Supabase Dashboard → SQL Editor → pegar TODO → Run (transaccional e idempotente).
-- =====================================================================
begin;

-- ---------------------------------------------------------------------
-- 1. Tablas
-- ---------------------------------------------------------------------
create table if not exists public.conversations (
  id              uuid primary key default gen_random_uuid(),
  user_a          uuid not null references public.profiles(id) on delete cascade,
  user_b          uuid not null references public.profiles(id) on delete cascade,
  created_by      uuid not null references public.profiles(id) on delete cascade,
  status          text not null check (status in ('active', 'request', 'declined')),
  created_at      timestamptz not null default now(),
  last_message_at timestamptz,
  check (user_a < user_b),
  unique (user_a, user_b)
);
create index if not exists conversations_b_idx on public.conversations (user_b);

create table if not exists public.conversation_members (
  conversation_id uuid not null references public.conversations(id) on delete cascade,
  user_id         uuid not null references public.profiles(id) on delete cascade,
  last_read_at    timestamptz,
  muted           boolean not null default false,
  hidden_before   timestamptz,           -- «eliminar chat» solo para mí
  primary key (conversation_id, user_id)
);
create index if not exists conversation_members_user_idx on public.conversation_members (user_id);

create table if not exists public.messages (
  id              uuid primary key,       -- lo crea la app: reintentar un envío no lo duplica
  conversation_id uuid not null references public.conversations(id) on delete cascade,
  sender_id       uuid not null references public.profiles(id) on delete cascade,
  kind            text not null check (kind in ('text', 'image', 'video', 'audio', 'post')),
  body            text not null default '' check (char_length(body) <= 2000),
  path            text unique,
  thumb_path      text,
  width           int check (width between 1 and 10000),
  height          int check (height between 1 and 10000),
  duration_ms     int check (duration_ms between 0 and 3600000),
  waveform        smallint[] check (waveform is null or array_length(waveform, 1) <= 64),
  reply_to        uuid references public.messages(id) on delete set null,
  post_id         uuid references public.posts(id) on delete set null,
  created_at      timestamptz not null default clock_timestamp(),
  deleted_at      timestamptz
);
create index if not exists messages_conversation_idx on public.messages (conversation_id, created_at desc);
create index if not exists messages_thumb_idx on public.messages (thumb_path);

create table if not exists public.message_reactions (
  message_id uuid not null references public.messages(id) on delete cascade,
  user_id    uuid not null references public.profiles(id) on delete cascade,
  emoji      text not null check (char_length(emoji) between 1 and 8),
  primary key (message_id, user_id)
);
create table if not exists public.message_trash (
  message_id uuid primary key references public.messages(id) on delete cascade,
  body       text, path text, thumb_path text, post_id uuid,
  deleted_at timestamptz not null default now()
);
create table if not exists public.message_reports (
  id          uuid primary key default gen_random_uuid(),
  message_id  uuid not null references public.messages(id) on delete cascade,
  reporter_id uuid not null references public.profiles(id) on delete cascade,
  reason      text not null check (reason in ('offensive','harassment','hate','spam','inappropriate','other')),
  body        text,
  created_at  timestamptz not null default now(),
  unique (message_id, reporter_id)
);

alter table public.conversations        enable row level security;
alter table public.conversation_members enable row level security;
alter table public.messages             enable row level security;
alter table public.message_reactions    enable row level security;
alter table public.message_trash        enable row level security;
alter table public.message_reports      enable row level security;
revoke all on public.conversations, public.conversation_members, public.messages, public.message_reactions,
  public.message_trash, public.message_reports from anon, authenticated;

-- ---------------------------------------------------------------------
-- 2. Quién puede escribirle a quién
-- ---------------------------------------------------------------------
-- adm, dt, pad o null (no puede usar mensajes)
create or replace function public._chat_role(p_user uuid)
returns text language sql stable security definer set search_path = public as $fn$
  select case
    when not exists (select 1 from public.profiles p where p.id = p_user and coalesce(public.age_years(p.birth_date), 18) >= 18) then null
    when exists (select 1 from public.academy_memberships m where m.user_id = p_user and m.status = 'active' and m.role = 'adm') then 'adm'
    when exists (select 1 from public.academy_memberships m where m.user_id = p_user and m.status = 'active' and m.role = 'dt')
      or exists (select 1 from public.team_staff s where s.user_id = p_user) then 'dt'
    when exists (select 1 from public.guardian_player_links g where g.guardian_user_id = p_user and g.status = 'approved')
      or exists (select 1 from public.academy_memberships m where m.user_id = p_user and m.status = 'active' and m.role = 'pad') then 'pad'
  end
$fn$;

-- Clubes de una persona: donde tiene cargo y donde juegan sus hijos
create or replace function public._person_academies(p_user uuid)
returns setof uuid language sql stable security definer set search_path = public as $fn$
  select m.academy_id from public.academy_memberships m
   where m.user_id = p_user and m.status = 'active' and m.role in ('adm', 'dt', 'pad')
  union
  select t.academy_id from public.team_staff s join public.teams t on t.id = s.team_id where s.user_id = p_user
  union
  select t.academy_id from public.guardian_player_links g
    join public.team_players tp on tp.player_id = g.player_id and tp.status = 'active'
    join public.teams t on t.id = tp.team_id
   where g.guardian_user_id = p_user and g.status = 'approved'
$fn$;

-- 0 = no se puede · 1 = como solicitud · 2 = directo
create or replace function public._can_message(p_a uuid, p_b uuid)
returns int language sql stable security definer set search_path = public as $fn$
  select case
    when p_a is null or p_b is null or p_a = p_b then 0
    when public._chat_role(p_a) is null or public._chat_role(p_b) is null then 0
    when public._blocked_pair(p_a, p_b) then 0
    when exists (select public._person_academies(p_a) intersect select public._person_academies(p_b)) then 2
    when public._chat_role(p_a) in ('adm', 'dt') or public._chat_role(p_b) in ('adm', 'dt') then 1
    else 0 end
$fn$;

-- Para la app: ¿tengo mensajes? ¿puedo escribirle a esta persona?
create or replace function public.can_use_chat()
returns boolean language sql stable security definer set search_path = public as $fn$
  select auth.uid() is not null and public._chat_role(auth.uid()) is not null
$fn$;
create or replace function public.can_message(p_user uuid)
returns int language sql stable security definer set search_path = public as $fn$
  select public._can_message(auth.uid(), p_user)
$fn$;

create or replace function public.is_chat_member(p_conversation uuid)
returns boolean language sql stable security definer set search_path = public as $fn$
  select exists (select 1 from public.conversation_members where conversation_id = p_conversation and user_id = auth.uid())
$fn$;

create or replace function public._chat_other(p_conversation uuid)
returns uuid language sql stable security definer set search_path = public as $fn$
  select case when c.user_a = auth.uid() then c.user_b when c.user_b = auth.uid() then c.user_a end
    from public.conversations c where c.id = p_conversation
$fn$;

-- Lectura directa solo para Realtime (mensajes nuevos y «visto»)
grant select on public.messages, public.conversation_members, public.message_reactions to authenticated;
drop policy if exists messages_select on public.messages;
create policy messages_select on public.messages for select to authenticated using (public.is_chat_member(conversation_id));
drop policy if exists conversation_members_select on public.conversation_members;
create policy conversation_members_select on public.conversation_members for select to authenticated using (public.is_chat_member(conversation_id));
drop policy if exists message_reactions_select on public.message_reactions;
create policy message_reactions_select on public.message_reactions for select to authenticated
  using (exists (select 1 from public.messages m where m.id = message_id and public.is_chat_member(m.conversation_id)));

-- ---------------------------------------------------------------------
-- 3. Archivos: {conversación}/{quien envía}/{archivo}
-- ---------------------------------------------------------------------
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('chat-media', 'chat-media', false, 20971520, array['image/jpeg', 'video/mp4', 'audio/mp4'])
on conflict (id) do update set public = false, file_size_limit = 20971520,
  allowed_mime_types = array['image/jpeg', 'video/mp4', 'audio/mp4'];

create or replace function public._chat_file_conversation(p_name text)
returns uuid language sql immutable set search_path = public as $fn$
  select case when p_name ~ '^[0-9a-f-]{36}/[0-9a-f-]{36}/[A-Za-z0-9._-]+$' then split_part(p_name, '/', 1)::uuid end
$fn$;
create or replace function public.can_upload_chat_file(p_name text)
returns boolean language sql stable security definer set search_path = public as $fn$
  select split_part(p_name, '/', 2) = auth.uid()::text
     and exists (select 1 from public.conversations c where c.id = public._chat_file_conversation(p_name) and c.status = 'active')
     and public.is_chat_member(public._chat_file_conversation(p_name))
     and public._can_message(auth.uid(), public._chat_other(public._chat_file_conversation(p_name))) > 0
$fn$;
create or replace function public.can_view_chat_file(p_name text)
returns boolean language sql stable security definer set search_path = public as $fn$
  select public.is_chat_member(public._chat_file_conversation(p_name))
     and (exists (select 1 from public.messages m where (m.path = p_name or m.thumb_path = p_name) and m.deleted_at is null)
          or (split_part(p_name, '/', 2) = auth.uid()::text
              and not exists (select 1 from public.message_trash t where t.path = p_name or t.thumb_path = p_name)))
$fn$;
create or replace function public.chat_file_in_use(p_name text)
returns boolean language sql stable security definer set search_path = public as $fn$
  select exists (select 1 from public.messages m where m.path = p_name or m.thumb_path = p_name)
      or exists (select 1 from public.message_trash t where t.path = p_name or t.thumb_path = p_name)
$fn$;
drop policy if exists chat_media_files_select on storage.objects;
create policy chat_media_files_select on storage.objects for select to authenticated
  using (bucket_id = 'chat-media' and public.can_view_chat_file(name));
drop policy if exists chat_media_files_insert on storage.objects;
create policy chat_media_files_insert on storage.objects for insert to authenticated
  with check (bucket_id = 'chat-media' and public.can_upload_chat_file(name));
-- Solo se limpian subidas que no llegaron a enviarse
drop policy if exists chat_media_files_delete on storage.objects;
create policy chat_media_files_delete on storage.objects for delete to authenticated
  using (bucket_id = 'chat-media' and (storage.foldername(name))[2] = (select auth.uid())::text and not public.chat_file_in_use(name));

-- ---------------------------------------------------------------------
-- 4. Abrir un chat y enviar
-- ---------------------------------------------------------------------
create or replace function public.chat_open(p_user uuid)
returns uuid language plpgsql security definer set search_path = public as $fn$
declare v_me uuid := auth.uid(); v_id uuid; v_can int;
begin
  if v_me is null then raise exception 'No autenticado'; end if;
  select id into v_id from public.conversations where user_a = least(v_me, p_user) and user_b = greatest(v_me, p_user);
  v_can := public._can_message(v_me, p_user);
  if v_id is not null then
    -- Ahora comparten un club: la solicitud deja de hacer falta
    if v_can = 2 then update public.conversations set status = 'active' where id = v_id and status = 'request'; end if;
    return v_id;
  end if;
  if v_can = 0 then raise exception 'No puedes enviarle mensajes a esta persona'; end if;
  insert into public.conversations (user_a, user_b, created_by, status)
  values (least(v_me, p_user), greatest(v_me, p_user), v_me, case v_can when 2 then 'active' else 'request' end)
  on conflict (user_a, user_b) do update set user_a = excluded.user_a returning id into v_id;
  insert into public.conversation_members (conversation_id, user_id) values (v_id, v_me), (v_id, p_user) on conflict do nothing;
  return v_id;
end $fn$;

create or replace function public.chat_send(
  p_id uuid, p_conversation uuid, p_kind text, p_body text default '', p_path text default null, p_thumb text default null,
  p_width int default null, p_height int default null, p_duration int default null, p_waveform smallint[] default null,
  p_reply uuid default null, p_post uuid default null)
returns timestamptz language plpgsql security definer set search_path = public as $fn$
declare c public.conversations%rowtype; v_me uuid := auth.uid(); v_other uuid; v_body text := trim(coalesce(p_body, '')); v_at timestamptz; v_prefix text;
begin
  if v_me is null then raise exception 'No autenticado'; end if;
  select created_at into v_at from public.messages where id = p_id and sender_id = v_me;
  if found then return v_at; end if;   -- reintento de un envío que sí había llegado
  select * into c from public.conversations where id = p_conversation and v_me in (user_a, user_b) for update;
  if not found then raise exception 'Chat no disponible'; end if;
  v_other := public._chat_other(p_conversation);
  if public._can_message(v_me, v_other) = 0 then raise exception 'Ya no pueden enviarse mensajes'; end if;
  if p_kind is null or p_kind not in ('text', 'image', 'video', 'audio', 'post') then raise exception 'Mensaje inválido'; end if;
  if char_length(v_body) > 2000 then raise exception 'El mensaje es muy largo (máx. 2000 caracteres)'; end if;
  if p_kind = 'text' and v_body = '' then raise exception 'Escribe un mensaje'; end if;
  if (select count(*) from public.messages where sender_id = v_me and created_at > now() - interval '1 minute') >= 30 then
    raise exception 'Vas muy rápido: espera un momento';
  end if;

  if c.status in ('request', 'declined') then
    if c.created_by = v_me then
      if p_kind <> 'text' then raise exception 'Podrás enviar archivos cuando acepte tu solicitud'; end if;
      if exists (select 1 from public.messages where conversation_id = c.id and sender_id = v_me) then
        raise exception 'Espera a que acepte tu solicitud para escribir de nuevo';
      end if;
    else
      update public.conversations set status = 'active' where id = c.id;   -- responder es aceptar
    end if;
  end if;

  if p_kind in ('image', 'video', 'audio') then
    v_prefix := '^' || c.id::text || '/' || v_me::text || '/[A-Za-z0-9._-]+$';
    if coalesce(p_path, '') !~ v_prefix or (p_thumb is not null and p_thumb !~ v_prefix) then raise exception 'Archivo inválido'; end if;
    if not exists (select 1 from storage.objects o where o.bucket_id = 'chat-media' and o.name = p_path) then
      raise exception 'El archivo no terminó de subirse. Inténtalo de nuevo.';
    end if;
  end if;
  if p_kind = 'post' and (p_post is null or not public.can_view_post(p_post)) then raise exception 'Publicación no disponible'; end if;
  if p_reply is not null and not exists (select 1 from public.messages where id = p_reply and conversation_id = c.id) then
    raise exception 'El mensaje que respondes no está en este chat';
  end if;

  insert into public.messages (id, conversation_id, sender_id, kind, body, path, thumb_path, width, height, duration_ms, waveform, reply_to, post_id)
  values (p_id, c.id, v_me, p_kind, v_body,
          case when p_kind in ('image', 'video', 'audio') then p_path end, case when p_kind in ('image', 'video') then p_thumb end,
          p_width, p_height, p_duration, case when p_kind = 'audio' then p_waveform end, p_reply, case when p_kind = 'post' then p_post end)
  returning created_at into v_at;
  update public.conversations set last_message_at = v_at where id = c.id;
  update public.conversation_members set last_read_at = v_at where conversation_id = c.id and user_id = v_me;

  -- Un solo aviso por chat (para la push): el nuevo reemplaza al que estaba sin leer. No lleva el texto.
  delete from public.notifications where user_id = v_other and kind = 'chat_message' and read_at is null and data->>'conversation_id' = c.id::text;
  if not exists (select 1 from public.conversation_members where conversation_id = c.id and user_id = v_other and muted) and c.status <> 'declined' then
    perform public._notify(v_other, 'chat_message', public._public_profile_name(v_me),
      case when c.status = 'request' and c.created_by = v_me then 'Quiere enviarte un mensaje' else 'Nuevo mensaje' end,
      jsonb_build_object('conversation_id', c.id, 'message_id', p_id, 'actor_id', v_me));
  end if;
  return v_at;
end $fn$;

-- ---------------------------------------------------------------------
-- 5. Leer, aceptar y cuidar el chat
-- ---------------------------------------------------------------------
create or replace function public.chat_read(p_conversation uuid)
returns void language plpgsql security definer set search_path = public as $fn$
begin
  update public.conversation_members set last_read_at = clock_timestamp() where conversation_id = p_conversation and user_id = auth.uid();
  update public.notifications set read_at = now()
   where user_id = auth.uid() and kind = 'chat_message' and read_at is null and data->>'conversation_id' = p_conversation::text;
end $fn$;

create or replace function public.chat_answer(p_conversation uuid, p_accept boolean)
returns void language plpgsql security definer set search_path = public as $fn$
begin
  update public.conversations set status = case when p_accept then 'active' else 'declined' end
   where id = p_conversation and auth.uid() in (user_a, user_b) and created_by <> auth.uid() and status in ('request', 'declined');
  if not found then raise exception 'Solicitud no disponible'; end if;
end $fn$;

create or replace function public.chat_mute(p_conversation uuid, p_muted boolean)
returns void language sql security definer set search_path = public as $fn$
  update public.conversation_members set muted = coalesce(p_muted, false) where conversation_id = p_conversation and user_id = auth.uid()
$fn$;

create or replace function public.chat_hide(p_conversation uuid)
returns void language sql security definer set search_path = public as $fn$
  update public.conversation_members set hidden_before = clock_timestamp(), last_read_at = clock_timestamp()
   where conversation_id = p_conversation and user_id = auth.uid()
$fn$;

create or replace function public.chat_react(p_message uuid, p_emoji text)
returns void language plpgsql security definer set search_path = public as $fn$
declare m public.messages%rowtype;
begin
  select * into m from public.messages where id = p_message and deleted_at is null;
  if not found or not public.is_chat_member(m.conversation_id) or public._can_message(auth.uid(), public._chat_other(m.conversation_id)) = 0 then
    raise exception 'Mensaje no disponible';
  end if;
  if nullif(trim(coalesce(p_emoji, '')), '') is null then
    delete from public.message_reactions where message_id = p_message and user_id = auth.uid();
  else
    insert into public.message_reactions (message_id, user_id, emoji) values (p_message, auth.uid(), p_emoji)
    on conflict (message_id, user_id) do update set emoji = excluded.emoji;
  end if;
end $fn$;

-- Anular el envío: el contenido sale del chat y queda en message_trash
create or replace function public.chat_unsend(p_message uuid)
returns void language plpgsql security definer set search_path = public as $fn$
declare m public.messages%rowtype;
begin
  select * into m from public.messages where id = p_message and sender_id = auth.uid() and deleted_at is null for update;
  if not found then raise exception 'No puedes anular este mensaje'; end if;
  insert into public.message_trash (message_id, body, path, thumb_path, post_id) values (m.id, m.body, m.path, m.thumb_path, m.post_id) on conflict do nothing;
  update public.messages set deleted_at = now(), body = '', path = null, thumb_path = null, waveform = null, post_id = null where id = m.id;
  delete from public.message_reactions where message_id = m.id;
  perform public.log_audit('message_unsent', 'message', m.id, jsonb_build_object('conversation_id', m.conversation_id, 'kind', m.kind));
end $fn$;

-- Reportar un mensaje ajeno: queda una copia y se avisa al superadmin
create or replace function public.chat_report(p_message uuid, p_reason text)
returns void language plpgsql security definer set search_path = public as $fn$
declare m public.messages%rowtype;
begin
  select * into m from public.messages where id = p_message;
  if not found or not public.is_chat_member(m.conversation_id) or m.sender_id = auth.uid() then raise exception 'Mensaje no disponible'; end if;
  if p_reason is null or p_reason not in ('offensive','harassment','hate','spam','inappropriate','other') then raise exception 'Elige el motivo del reporte'; end if;
  insert into public.message_reports (message_id, reporter_id, reason, body)
  values (m.id, auth.uid(), p_reason, left(m.kind || ': ' || m.body, 400)) on conflict do nothing;
  if not found then raise exception 'Ya reportaste este mensaje'; end if;
  perform public.log_audit('message_reported', 'message', m.id, jsonb_build_object('reason', p_reason, 'sender', m.sender_id));
  perform public._notify(a.user_id, 'moderation_message_report', 'Mensaje reportado',
    'Hay un mensaje privado reportado por revisar.', jsonb_build_object('message_id', m.id)) from public.platform_admins a;
end $fn$;

-- ---------------------------------------------------------------------
-- 6. Listas
-- ---------------------------------------------------------------------
create or replace function public._chat_person(p_user uuid)
returns jsonb language sql stable security definer set search_path = public as $fn$
  select jsonb_build_object('user_id', p.id, 'name', public._public_profile_name(p.id), 'photo', public._visible_photo(p.id),
    'username', p.username, 'role', public._chat_role(p.id),
    'detail', (select string_agg(distinct a.name, ', ') from public.academies a
                where a.id in (select public._person_academies(p.id)) and (public._chat_role(p.id) in ('adm', 'dt')
                   or a.id in (select public._person_academies(auth.uid())))))
  from public.profiles p where p.id = p_user
$fn$;

-- Texto corto para la bandeja
create or replace function public._chat_preview(p_kind text, p_body text, p_deleted boolean)
returns text language sql immutable set search_path = public as $fn$
  select case when p_deleted then 'Mensaje anulado'
    when p_kind = 'image' then '📷 Foto' when p_kind = 'video' then '🎬 Video' when p_kind = 'audio' then '🎤 Nota de voz'
    when p_kind = 'post' then '📰 Publicación' else left(p_body, 120) end
$fn$;

create or replace function public.chat_list()
returns table (id uuid, person jsonb, status text, i_started boolean, muted boolean, unread int,
               last_text text, last_mine boolean, last_at timestamptz, other_read_at timestamptz)
language sql stable security definer set search_path = public as $fn$
  select c.id, public._chat_person(o.uid), c.status, c.created_by = auth.uid(), me.muted,
         (select count(*) from public.messages x where x.conversation_id = c.id and x.sender_id <> auth.uid() and x.deleted_at is null
             and x.created_at > coalesce(me.last_read_at, '-infinity') and x.created_at > coalesce(me.hidden_before, '-infinity'))::int,
         public._chat_preview(m.kind, m.body, m.deleted_at is not null), m.sender_id = auth.uid(), m.created_at, om.last_read_at
  from public.conversation_members me
  join public.conversations c on c.id = me.conversation_id
  cross join lateral (select case when c.user_a = auth.uid() then c.user_b else c.user_a end as uid) o
  join public.conversation_members om on om.conversation_id = c.id and om.user_id = o.uid
  join lateral (select * from public.messages x where x.conversation_id = c.id and x.created_at > coalesce(me.hidden_before, '-infinity')
                 order by x.created_at desc limit 1) m on true
  where me.user_id = auth.uid() and not public._blocked_pair(auth.uid(), o.uid)
    -- Quien rechazó la solicitud ya no la ve; quien la envió sigue viéndola pendiente
    and (c.status <> 'declined' or c.created_by = auth.uid())
  order by m.created_at desc limit 200
$fn$;

create or replace function public.chat_info(p_conversation uuid)
returns jsonb language plpgsql stable security definer set search_path = public as $fn$
declare c public.conversations%rowtype; v_other uuid; v_can int;
begin
  select * into c from public.conversations where id = p_conversation and auth.uid() in (user_a, user_b);
  if not found then raise exception 'Chat no disponible'; end if;
  v_other := public._chat_other(c.id);
  v_can := public._can_message(auth.uid(), v_other);
  return jsonb_build_object('id', c.id, 'person', public._chat_person(v_other),
    -- A quien envió la solicitud no se le dice si la rechazaron
    'status', case when c.status = 'declined' and c.created_by = auth.uid() then 'request' else c.status end,
    'i_started', c.created_by = auth.uid(), 'can_send', v_can > 0,
    'can_attach', v_can > 0 and c.status = 'active',
    'waiting', c.status <> 'active' and c.created_by = auth.uid()
               and exists (select 1 from public.messages m where m.conversation_id = c.id and m.sender_id = auth.uid()),
    'muted', (select muted from public.conversation_members where conversation_id = c.id and user_id = auth.uid()),
    'other_read_at', (select last_read_at from public.conversation_members where conversation_id = c.id and user_id = v_other));
end $fn$;

-- Mensajes del más nuevo al más viejo. p_before: para cargar más antiguos.
create or replace function public.chat_messages(p_conversation uuid, p_before timestamptz default null, p_limit int default 40)
returns table (id uuid, sender_id uuid, mine boolean, kind text, body text, path text, thumb text, width int, height int,
               duration_ms int, waveform smallint[], created_at timestamptz, deleted boolean,
               reply jsonb, post jsonb, reactions jsonb)
language sql stable security definer set search_path = public as $fn$
  select m.id, m.sender_id, m.sender_id = auth.uid(), m.kind, m.body, m.path, m.thumb_path, m.width, m.height,
         m.duration_ms, m.waveform, m.created_at, m.deleted_at is not null,
         case when r.id is not null then jsonb_build_object('id', r.id, 'mine', r.sender_id = auth.uid(),
              'text', public._chat_preview(r.kind, r.body, r.deleted_at is not null), 'thumb', r.thumb_path) end,
         case when m.kind = 'post' and m.deleted_at is null then
           case when m.post_id is not null and public.can_view_post(m.post_id) then (
             select jsonb_build_object('id', p.id, 'author', public._public_profile_name(p.author_id), 'photo', public._visible_photo(p.author_id),
               'text', left(case when p.kind = 'summary' then coalesce(s.final_text, s.ai_text, '') else p.body end, 160),
               'video', p.kind = 'video',
               'thumb', (select coalesce(pm.thumb_path, pm.path) from public.post_media pm where pm.post_id = p.id order by pm.position limit 1))
             from public.posts p left join public.match_summaries s on s.match_id = p.match_id where p.id = m.post_id)
           else '{"id": null}'::jsonb end end,
         (select jsonb_agg(jsonb_build_object('emoji', x.emoji, 'mine', x.user_id = auth.uid())) from public.message_reactions x where x.message_id = m.id)
  from public.messages m
  left join public.messages r on r.id = m.reply_to
  join public.conversation_members me on me.conversation_id = m.conversation_id and me.user_id = auth.uid()
  where m.conversation_id = p_conversation and m.created_at > coalesce(me.hidden_before, '-infinity')
    and (p_before is null or m.created_at < p_before)
  order by m.created_at desc
  limit least(greatest(coalesce(p_limit, 40), 1), 100)
$fn$;

-- A quién le puedo escribir: sin texto, la gente de mis clubes; con texto, también otros clubes
create or replace function public.chat_people(p_q text default '')
returns table (person jsonb, direct boolean)
language sql stable security definer set search_path = public as $fn$
  with q as (select replace(replace(replace(lower(trim(both '@ ' from coalesce(p_q, ''))), '\', ''), '%', ''), '_', '\_') as t),
  near as (
    select m.user_id as id from public.academy_memberships m
     where m.status = 'active' and m.role in ('adm', 'dt', 'pad') and m.academy_id in (select public._person_academies(auth.uid()))
    union select s.user_id from public.team_staff s join public.teams t on t.id = s.team_id where t.academy_id in (select public._person_academies(auth.uid()))
    union select g.guardian_user_id from public.guardian_player_links g
      join public.team_players tp on tp.player_id = g.player_id and tp.status = 'active'
      join public.teams t on t.id = tp.team_id
     where g.status = 'approved' and t.academy_id in (select public._person_academies(auth.uid()))),
  pool as (
    select id, true as near from near
    union all
    select p.id, false from public.profiles p, q where char_length(q.t) >= 2 and public._is_club_person(p.id) and p.id not in (select id from near))
  select public._chat_person(p.id), bool_or(pool.near)
  from pool join public.profiles p on p.id = pool.id, q
  where p.id <> auth.uid() and public._chat_role(auth.uid()) is not null and p.full_name <> 'Cuenta eliminada'
    and (q.t = '' or p.username like q.t || '%' or lower(public._public_profile_name(p.id)) like '%' || q.t || '%')
    and public._can_message(auth.uid(), p.id) > 0
  group by p.id
  order by bool_or(pool.near) desc, public._public_profile_name(p.id) limit 60
$fn$;

-- Los avisos de chat no van en la campana (solo sirven para la push y para abrir el chat)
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
    and (p_id is not null or n.kind <> 'chat_message')
    and (a.id is null or not public._blocked_pair(auth.uid(), a.id))
  order by n.created_at desc
  limit least(greatest(coalesce(p_limit, 80), 1), 200)
$fn$;

-- ---------------------------------------------------------------------
-- 7. Permisos y tiempo real
-- ---------------------------------------------------------------------
revoke execute on function public._chat_role(uuid), public._person_academies(uuid), public._can_message(uuid, uuid),
  public._chat_other(uuid), public._chat_file_conversation(text), public._chat_person(uuid), public._chat_preview(text, text, boolean)
  from public, anon, authenticated;
revoke execute on function public.can_use_chat(), public.can_message(uuid), public.is_chat_member(uuid), public.can_upload_chat_file(text),
  public.can_view_chat_file(text), public.chat_file_in_use(text), public.chat_open(uuid),
  public.chat_send(uuid, uuid, text, text, text, text, int, int, int, smallint[], uuid, uuid), public.chat_read(uuid),
  public.chat_answer(uuid, boolean), public.chat_mute(uuid, boolean), public.chat_hide(uuid), public.chat_react(uuid, text),
  public.chat_unsend(uuid), public.chat_report(uuid, text), public.chat_list(), public.chat_info(uuid),
  public.chat_messages(uuid, timestamptz, int), public.chat_people(text), public.my_notifications(uuid, int) from public, anon;
grant execute on function public.can_use_chat(), public.can_message(uuid), public.is_chat_member(uuid), public.can_upload_chat_file(text),
  public.can_view_chat_file(text), public.chat_file_in_use(text), public.chat_open(uuid),
  public.chat_send(uuid, uuid, text, text, text, text, int, int, int, smallint[], uuid, uuid), public.chat_read(uuid),
  public.chat_answer(uuid, boolean), public.chat_mute(uuid, boolean), public.chat_hide(uuid), public.chat_react(uuid, text),
  public.chat_unsend(uuid), public.chat_report(uuid, text), public.chat_list(), public.chat_info(uuid),
  public.chat_messages(uuid, timestamptz, int), public.chat_people(text), public.my_notifications(uuid, int) to authenticated;

do $rt$
declare t text;
begin
  if exists (select 1 from pg_publication where pubname = 'supabase_realtime') then
    foreach t in array array['messages', 'conversation_members', 'message_reactions'] loop
      if not exists (select 1 from pg_publication_tables where pubname = 'supabase_realtime' and schemaname = 'public' and tablename = t) then
        execute format('alter publication supabase_realtime add table public.%I', t);
      end if;
    end loop;
  end if;
  -- «Escribiendo…» viaja por un canal privado de Realtime: solo las dos personas del chat
  if to_regclass('realtime.messages') is not null then
    execute 'drop policy if exists chat_typing_select on realtime.messages';
    execute 'drop policy if exists chat_typing_insert on realtime.messages';
    execute $p$create policy chat_typing_select on realtime.messages for select to authenticated
      using (realtime.topic() ~ '^chat:[0-9a-f-]{36}$' and public.is_chat_member(substr(realtime.topic(), 6)::uuid))$p$;
    execute $p$create policy chat_typing_insert on realtime.messages for insert to authenticated
      with check (realtime.topic() ~ '^chat:[0-9a-f-]{36}$' and public.is_chat_member(substr(realtime.topic(), 6)::uuid))$p$;
  end if;
end $rt$;

commit;
