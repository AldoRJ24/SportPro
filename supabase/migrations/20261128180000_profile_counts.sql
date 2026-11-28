-- =====================================================================
-- SportPro · Migración 028: contadores del perfil (estilo red social).
--   my_profile_counts(): a cuántos sigo (jugadores, equipos y academias) y, si tengo ficha de
--   jugador, cuántos me siguen y cuántos «me gusta» recibieron mis comentarios.
-- Cómo ejecutarla: Supabase Dashboard → SQL Editor → pegar TODO → Run.
-- =====================================================================
begin;

create or replace function public.my_profile_counts()
returns jsonb language sql stable security definer set search_path = public as $fn$
  select jsonb_build_object(
    'following', (select count(*) from public.player_follows where user_id = auth.uid())
               + (select count(*) from public.follows where user_id = auth.uid()),
    'followers', (select count(*) from public.player_follows f join public.players pl on pl.id = f.player_id
                   where pl.user_id = auth.uid()),
    'likes', (select count(*) from public.post_comment_likes l join public.post_comments c on c.id = l.comment_id
               where c.user_id = auth.uid() and c.deleted_at is null))
$fn$;

revoke execute on function public.my_profile_counts() from public, anon;
grant execute on function public.my_profile_counts() to authenticated;

commit;
