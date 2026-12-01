-- =====================================================================
-- SportPro · Migración 038: un invitado nunca ve la sede de un partido.
--
--   La 037 la mostraba en los partidos terminados. Los equipos suelen repetir cancha (y a veces escriben un
--   domicilio): de los lugares donde juegan menores no sale nada sin cuenta.
--
-- Cómo ejecutarla: Supabase Dashboard → SQL Editor → pegar TODO → Run (transaccional e idempotente).
-- =====================================================================
begin;

do $do$
declare d text := pg_get_functiondef('public.guest_matches()'::regprocedure);
begin
  d := replace(d, '''venue'', case when m.status = ''finished'' then m.venue end', '''venue'', null');
  if d not like '%''venue'', null%' then raise exception 'guest_matches no tiene la forma esperada'; end if;
  execute d;
end $do$;

revoke all on function public.guest_matches() from public;
grant execute on function public.guest_matches() to anon, authenticated;

commit;
