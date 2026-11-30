-- =====================================================================
-- SportPro · Migración 033: descripción en la ficha del jugador.
--   player_bio(): la descripción que escribió el jugador en su cuenta. Adultos: la ve cualquiera.
--   Menores: solo su familia, su staff o él mismo. Un jugador sin cuenta no tiene descripción.
-- Cómo ejecutarla: Supabase Dashboard → SQL Editor → pegar TODO → Run.
-- =====================================================================
begin;

create or replace function public.player_bio(p_player uuid)
returns text language sql stable security definer set search_path = public as $fn$
  select pr.bio from public.players pl join public.profiles pr on pr.id = pl.user_id
   where pl.id = p_player and auth.uid() is not null
     and (public.age_years(pl.birth_date) >= 18 or public.can_view_player_private(pl.id))
$fn$;

revoke execute on function public.player_bio(uuid) from public, anon;
grant execute on function public.player_bio(uuid) to authenticated;

commit;
