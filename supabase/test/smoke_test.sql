-- Prueba de humo de seguridad y flujo de partido. Pensada para correr en una base LIMPIA
-- de pruebas (local / dev), NUNCA en el proyecto con datos reales.
-- Cada bloque imprime OK o lanza una excepción.
\set ON_ERROR_STOP on
\set QUIET on
\pset tuples_only on

create or replace function pg_temp.as_user(u uuid) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claim.sub', u::text, false);
  execute 'set role authenticated';
end $$;
create or replace function pg_temp.as_su() returns void language plpgsql as $$
begin execute 'reset role'; perform set_config('request.jwt.claim.sub', '', false); end $$;
create or replace function pg_temp.expect_fail(p_sql text, p_label text) returns void language plpgsql as $$
begin
  begin execute p_sql; exception when others then raise notice 'OK  (bloqueado) %: %', p_label, sqlerrm; return; end;
  raise exception 'FALLO: debía bloquearse -> %', p_label;
end $$;
create or replace function pg_temp.expect_eq(p_actual anyelement, p_expected anyelement, p_label text) returns void language plpgsql as $$
begin
  if p_actual is distinct from p_expected then raise exception 'FALLO % : esperado %, obtenido %', p_label, p_expected, p_actual; end if;
  raise notice 'OK  %', p_label;
end $$;

-- ===== Usuarios (como si se registraran desde la app) =====
insert into auth.users (id, email, raw_user_meta_data) values
 ('a0000000-0000-0000-0000-000000000001','super@t.pe','{"full_name":"Aldo Super","birth_date":"1999-05-01"}'),
 ('a0000000-0000-0000-0000-000000000002','adm@t.pe',  '{"full_name":"Ana Admin","birth_date":"1985-03-10"}'),
 ('a0000000-0000-0000-0000-000000000003','dt@t.pe',   '{"full_name":"Diego DT","birth_date":"1980-07-07"}'),
 ('a0000000-0000-0000-0000-000000000004','op@t.pe',   '{"full_name":"Olga Operadora","birth_date":"1990-01-01"}'),
 ('a0000000-0000-0000-0000-000000000005','pad@t.pe',  '{"full_name":"Paola Apoderada","birth_date":"1984-09-09"}'),
 ('a0000000-0000-0000-0000-000000000006','fan@t.pe',  '{"full_name":"Fabio Seguidor","birth_date":"1995-02-02"}'),
 ('a0000000-0000-0000-0000-000000000007','out@t.pe',  '{"full_name":"Orlando Extraño","birth_date":"1992-02-02"}');
select pg_temp.expect_fail($$insert into auth.users (id,email,raw_user_meta_data) values (gen_random_uuid(),'kid@t.pe','{"full_name":"Niño","birth_date":"2018-01-01"}')$$,
  'registro de menor de 13 rechazado');
select pg_temp.expect_eq((select count(*) from public.profiles)::int, 7, '7 perfiles creados por trigger');

-- ===== Superadmin y academia (setup como dueño) =====
insert into public.platform_admins values ('a0000000-0000-0000-0000-000000000001');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000001');
insert into public.academies (id, name, city, status) values ('b0000000-0000-0000-0000-000000000001','Academia Demo','Lima','verified');
insert into public.academy_memberships (academy_id,user_id,role) values
 ('b0000000-0000-0000-0000-000000000001','a0000000-0000-0000-0000-000000000002','adm');
select pg_temp.as_su();
insert into public.academy_memberships (academy_id,user_id,role) values
 ('b0000000-0000-0000-0000-000000000001','a0000000-0000-0000-0000-000000000003','dt'),
 ('b0000000-0000-0000-0000-000000000001','a0000000-0000-0000-0000-000000000004','pad');

-- ADM: crea equipos, asigna DT; NO puede crear otro ADM; extraño no ve datos
select pg_temp.as_user('a0000000-0000-0000-0000-000000000002');
insert into public.teams (id, academy_id, name, category, max_age, default_format_players) values
 ('c0000000-0000-0000-0000-000000000001','b0000000-0000-0000-0000-000000000001','Halcones','Sub-15',15,7),
 ('c0000000-0000-0000-0000-000000000002','b0000000-0000-0000-0000-000000000001','Leones','Sub-15',15,7);
insert into public.team_staff values ('c0000000-0000-0000-0000-000000000001','a0000000-0000-0000-0000-000000000003','dt');
select pg_temp.expect_fail($$insert into public.academy_memberships (academy_id,user_id,role) values ('b0000000-0000-0000-0000-000000000001','a0000000-0000-0000-0000-000000000006','adm')$$,
  'ADM no puede crear otro ADM');
select pg_temp.expect_fail($$insert into public.platform_admins values ('a0000000-0000-0000-0000-000000000002')$$, 'cliente no escribe platform_admins');


-- ===== Apoderada crea perfil de hijo <13 =====
select pg_temp.as_su();
update public.profiles set birth_date = '1984-09-09' where id='a0000000-0000-0000-0000-000000000005';
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_fail($$select public.create_child_player('Teo','Mayor','2005-01-01')$$, 'perfil gestionado exige menor de 13');
do $$ declare v uuid; begin
  v := public.create_child_player('Mateo','Rojas','2016-04-04','Delantero');
  perform set_config('t.child', v::text, false);
end $$;
select pg_temp.expect_eq((select count(*) from public.guardian_player_links where status='approved')::int, 1, 'vínculo apoderado-hijo creado y aprobado');

-- Jugadores de los dos equipos (como superusuario, equivalente al seed)
select pg_temp.as_su();
insert into public.players (id, first_name, last_name, birth_date, position)
select ('d00000' || lpad(i::text, 2, '0') || '-0000-0000-0000-000000000001')::uuid, 'Jugador' || i, 'Halcon' || i, date '2012-06-01', 'MC' from generate_series(1,9) i;
insert into public.players (id, first_name, last_name, birth_date, position)
select ('d00000' || lpad(i::text, 2, '0') || '-0000-0000-0000-000000000002')::uuid, 'Rival' || i, 'Leon' || i, date '2012-06-01', 'MC' from generate_series(1,9) i;
insert into public.team_players (team_id, player_id, jersey_number)
select 'c0000000-0000-0000-0000-000000000001', ('d00000' || lpad(i::text, 2, '0') || '-0000-0000-0000-000000000001')::uuid, i from generate_series(1,9) i;
insert into public.team_players (team_id, player_id, jersey_number)
select 'c0000000-0000-0000-0000-000000000002', ('d00000' || lpad(i::text, 2, '0') || '-0000-0000-0000-000000000002')::uuid, i from generate_series(1,9) i;
insert into public.team_players (team_id, player_id, jersey_number)
values ('c0000000-0000-0000-0000-000000000001', current_setting('t.child')::uuid, 20);
-- edad vs categoría
insert into public.players (id, first_name, last_name, birth_date) values ('d9000000-0000-0000-0000-000000000009','Viejo','Veterano','1990-01-01');
select pg_temp.expect_fail($$insert into public.team_players (team_id, player_id) values ('c0000000-0000-0000-0000-000000000001','d9000000-0000-0000-0000-000000000009')$$, 'adulto no entra a Sub-15');
-- dorsal repetido
select pg_temp.expect_fail($$insert into public.team_players (team_id, player_id, jersey_number) values ('c0000000-0000-0000-0000-000000000001','d9000000-0000-0000-0000-000000000009',1)$$, 'dorsal duplicado / edad');

-- Privacidad: datos físicos
insert into public.player_private_data (player_id, height_cm, weight_kg, phone, emergency_contact_name, emergency_contact_phone)
values (current_setting('t.child')::uuid, 140, 35, '999', 'Paola', '988');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');  -- extraño
select pg_temp.expect_eq((select count(*) from public.player_private_data)::int, 0, 'extraño NO ve datos físicos/contactos');
select pg_temp.expect_eq((select count(*) from public.players)::int, 0, 'extraño NO ve jugadores');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');  -- apoderada
select pg_temp.expect_eq((select count(*) from public.player_private_data)::int, 1, 'apoderada SÍ ve datos de su hijo');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');  -- DT
select pg_temp.expect_eq((select count(*) from public.player_private_data)::int, 1, 'DT del equipo SÍ ve datos');

-- ===== Partido: DT crea, convoca, confirma, alinea, designa operador =====
-- Migración 021: el admin ya no crea directo un partido de un equipo que tiene DT (debe proponerlo), y
-- el DT tampoco decide por Leones (sin DT: decide el admin). Este partido base, creado directo entre
-- dos equipos registrados, se carga como superusuario a nombre del admin (equivale a uno creado antes
-- de la 021): así las secciones siguientes conservan el mismo partido. El camino nuevo (propuesta que
-- aceptan los dos lados) se prueba en la sección de la 021, al final.
select pg_temp.as_user('a0000000-0000-0000-0000-000000000002');
select pg_temp.expect_fail($$insert into public.matches (home_team_id, away_team_id, format_players, half_minutes) values ('c0000000-0000-0000-0000-000000000001','c0000000-0000-0000-0000-000000000002', 7, 25)$$, 'el admin no crea directo un partido de un equipo con DT (021)');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_fail($$insert into public.matches (home_team_id, away_team_id, format_players, half_minutes) values ('c0000000-0000-0000-0000-000000000001','c0000000-0000-0000-0000-000000000002', 7, 25)$$, 'el DT no crea directo un partido contra un equipo por el que no decide (021)');
select pg_temp.as_su();
select set_config('request.jwt.claim.sub', 'a0000000-0000-0000-0000-000000000002', false) is not null;
insert into public.matches (id, home_team_id, away_team_id, format_players, half_minutes, visibility, venue)
values ('e0000000-0000-0000-0000-000000000001','c0000000-0000-0000-0000-000000000001','c0000000-0000-0000-0000-000000000002', 7, 25, 'followers', 'Cancha 1');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq((select academy_id from public.matches where id='e0000000-0000-0000-0000-000000000001'), 'b0000000-0000-0000-0000-000000000001'::uuid, 'academia del partido derivada por trigger');
select pg_temp.expect_fail($$update public.matches set home_score=9 where id='e0000000-0000-0000-0000-000000000001'$$, 'cliente no puede editar marcador');
select pg_temp.expect_fail($$select public.change_match_state('e0000000-0000-0000-0000-000000000001','start')$$, 'no inicia sin alineación');

insert into public.match_callups (match_id, team_id, player_id)
select 'e0000000-0000-0000-0000-000000000001','c0000000-0000-0000-0000-000000000001', player_id from public.team_players where team_id='c0000000-0000-0000-0000-000000000001' and jersey_number <= 9;
-- el DT local NO puede convocar a jugadores del rival
select pg_temp.expect_fail($$insert into public.match_callups (match_id, team_id, player_id) select 'e0000000-0000-0000-0000-000000000001','c0000000-0000-0000-0000-000000000002', player_id from public.team_players where team_id='c0000000-0000-0000-0000-000000000002'$$, 'DT local no convoca jugadores del rival');
select pg_temp.expect_fail($$insert into public.match_lineup_players (match_id, team_side, player_id) values ('e0000000-0000-0000-0000-000000000001','home','d0000001-0000-0000-0000-000000000001')$$, 'no se alinea a un no confirmado');
-- DT local confirma lo suyo; el DT visitante (simulado como superusuario) convoca y confirma lo suyo
update public.match_callups set status='confirmed' where match_id='e0000000-0000-0000-0000-000000000001';
select pg_temp.as_su();
insert into public.match_callups (match_id, team_id, player_id, status)
select 'e0000000-0000-0000-0000-000000000001','c0000000-0000-0000-0000-000000000002', player_id, 'confirmed' from public.team_players where team_id='c0000000-0000-0000-0000-000000000002';
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
insert into public.match_lineup_players (match_id, team_side, player_id, is_starter)
select 'e0000000-0000-0000-0000-000000000001','home', player_id, true from public.team_players where team_id='c0000000-0000-0000-0000-000000000001' and jersey_number <= 7;
insert into public.match_lineup_players (match_id, team_side, player_id, is_starter)
select 'e0000000-0000-0000-0000-000000000001','away', player_id, true from public.team_players where team_id='c0000000-0000-0000-0000-000000000002' and jersey_number <= 7;
-- Migración 002: sin arquero titular no se puede iniciar
select pg_temp.expect_fail($$select public.change_match_state('e0000000-0000-0000-0000-000000000001','start')$$, 'no inicia sin arquero titular (002)');
select pg_temp.expect_fail($$update public.match_lineup_players set field_position='XXX' where match_id='e0000000-0000-0000-0000-000000000001'$$, 'posición inválida rechazada (002)');
update public.match_lineup_players l set field_position = case when tp.jersey_number = 1 then 'POR' when tp.jersey_number <= 3 then 'DEF' when tp.jersey_number <= 6 then 'MED' else 'DEL' end
  from public.team_players tp where tp.player_id = l.player_id and l.match_id='e0000000-0000-0000-0000-000000000001';
select pg_temp.expect_eq((select field_position from public.get_match_lineup('e0000000-0000-0000-0000-000000000001') where jersey_number = 1 and team_side='home'), 'POR', 'lineup RPC devuelve posición (002)');
select public.set_match_operator('e0000000-0000-0000-0000-000000000001','a0000000-0000-0000-0000-000000000004');
select pg_temp.expect_fail($$select public.set_match_operator('e0000000-0000-0000-0000-000000000001','a0000000-0000-0000-0000-000000000007')$$, 'operador debe ser de la academia');

-- ===== Operadora registra el partido =====
select pg_temp.as_user('a0000000-0000-0000-0000-000000000004');
select pg_temp.expect_fail($$insert into public.match_events (match_id, client_event_id, event_type_id, period, minute, team_side) select 'e0000000-0000-0000-0000-000000000001', gen_random_uuid(), id, 1, 5, 'home' from public.event_types where code='goal'$$, 'no se registra antes de iniciar');
select public.change_match_state('e0000000-0000-0000-0000-000000000001','start');
select pg_temp.expect_eq((select status::text from public.matches where id='e0000000-0000-0000-0000-000000000001'), 'live', 'partido en vivo');

-- gol local con jugador, gol local SIN jugador, gol visitante
insert into public.match_events (match_id, client_event_id, event_type_id, period, minute, team_side, player_id)
select 'e0000000-0000-0000-0000-000000000001','f0000000-0000-0000-0000-000000000001', id, 1, 10, 'home', 'd0000009-0000-0000-0000-000000000001' from public.event_types where code='goal';
-- (jugador 9 no está alineado pero sí en el plantel: válido)
insert into public.match_events (match_id, client_event_id, event_type_id, period, minute, team_side)
select 'e0000000-0000-0000-0000-000000000001','f0000000-0000-0000-0000-000000000002', id, 1, 15, 'home' from public.event_types where code='goal';
insert into public.match_events (match_id, client_event_id, event_type_id, period, minute, team_side, player_id)
select 'e0000000-0000-0000-0000-000000000001','f0000000-0000-0000-0000-000000000003', id, 1, 20, 'away', 'd0000003-0000-0000-0000-000000000002' from public.event_types where code='goal';
select pg_temp.expect_eq((select home_score from public.matches where id='e0000000-0000-0000-0000-000000000001')::int, 2, 'marcador local = 2 (con y sin jugador)');
select pg_temp.expect_eq((select away_score from public.matches where id='e0000000-0000-0000-0000-000000000001')::int, 1, 'marcador visitante = 1');
-- idempotencia: reenvío del mismo evento
select pg_temp.expect_fail($$insert into public.match_events (match_id, client_event_id, event_type_id, period, minute, team_side) select 'e0000000-0000-0000-0000-000000000001','f0000000-0000-0000-0000-000000000002', id, 1, 15, 'home' from public.event_types where code='goal'$$, 'reenvío duplicado rechazado (idempotencia)');
-- jugador del equipo equivocado
select pg_temp.expect_fail($$insert into public.match_events (match_id, client_event_id, event_type_id, period, minute, team_side, player_id) select 'e0000000-0000-0000-0000-000000000001', gen_random_uuid(), id, 1, 22, 'home', 'd0000003-0000-0000-0000-000000000002' from public.event_types where code='yellow_card'$$, 'jugador rival en equipo local rechazado');
-- datos obligatorios por tipo: penal sin resultado, cambio sin ids
select pg_temp.expect_fail($$insert into public.match_events (match_id, client_event_id, event_type_id, period, minute, team_side) select 'e0000000-0000-0000-0000-000000000001', gen_random_uuid(), id, 1, 25, 'home' from public.event_types where code='penalty'$$, 'penal sin resultado rechazado');
-- penal convertido cuenta como gol
insert into public.match_events (match_id, client_event_id, event_type_id, period, minute, team_side, player_id, payload)
select 'e0000000-0000-0000-0000-000000000001', gen_random_uuid(), id, 1, 25, 'away', 'd0000004-0000-0000-0000-000000000002', '{"result":"converted"}' from public.event_types where code='penalty';
select pg_temp.expect_eq((select away_score from public.matches where id='e0000000-0000-0000-0000-000000000001')::int, 2, 'penal convertido suma gol visitante');
-- gol en contra (jugador local anota en su arco) suma al visitante
insert into public.match_events (match_id, client_event_id, event_type_id, period, minute, team_side, player_id, payload)
select 'e0000000-0000-0000-0000-000000000001', gen_random_uuid(), id, 1, 28, 'home', 'd0000002-0000-0000-0000-000000000001', '{"own_goal":true}' from public.event_types where code='goal';
select pg_temp.expect_eq((select away_score from public.matches where id='e0000000-0000-0000-0000-000000000001')::int, 3, 'gol en contra suma al rival');
-- sin permisos de UPDATE/DELETE directos
select pg_temp.expect_fail($$update public.match_events set minute=99 where match_id='e0000000-0000-0000-0000-000000000001'$$, 'sin UPDATE directo a eventos');
select pg_temp.expect_fail($$delete from public.match_events where match_id='e0000000-0000-0000-0000-000000000001'$$, 'sin DELETE directo a eventos');

-- CORRECCIÓN: asignar jugador al gol que quedó "sin identificar" + trazabilidad
select public.correct_match_event(
  (select id from public.match_events where client_event_id='f0000000-0000-0000-0000-000000000002'),
  '{"player_id":"d0000005-0000-0000-0000-000000000001","minute":16}'::jsonb, 'Se identificó al anotador');
select pg_temp.expect_eq((select player_id from public.match_events where client_event_id='f0000000-0000-0000-0000-000000000002'), 'd0000005-0000-0000-0000-000000000001'::uuid, 'jugador asignado después');
select pg_temp.expect_fail($$select public.correct_match_event((select id from public.match_events where client_event_id='f0000000-0000-0000-0000-000000000002'), '{"minute":17}'::jsonb, '')$$, 'corrección exige motivo');
-- ANULACIÓN del gol visitante f..03 → marcador baja
select public.void_match_event((select id from public.match_events where client_event_id='f0000000-0000-0000-0000-000000000003'), 'Era fuera de juego');
select pg_temp.expect_eq((select away_score from public.matches where id='e0000000-0000-0000-0000-000000000001')::int, 2, 'anular gol baja el marcador');
select pg_temp.expect_fail($$select public.correct_match_event((select id from public.match_events where client_event_id='f0000000-0000-0000-0000-000000000003'), '{"minute":1}'::jsonb, 'x')$$, 'evento anulado no se edita');

-- Entretiempo y 2.º tiempo
select public.change_match_state('e0000000-0000-0000-0000-000000000001','halftime');
select public.change_match_state('e0000000-0000-0000-0000-000000000001','second_half');
-- Cambio con datos obligatorios
insert into public.match_events (match_id, client_event_id, event_type_id, period, minute, team_side, payload)
select 'e0000000-0000-0000-0000-000000000001', gen_random_uuid(), id, 2, 35, 'home',
  '{"player_out_id":"d0000001-0000-0000-0000-000000000001","player_in_id":"d0000008-0000-0000-0000-000000000001"}' from public.event_types where code='substitution';
-- rival externo no aplica aquí; la operadora NO puede finalizar sin permiso? sí puede
-- Extraño / seguidor
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_eq((select count(*) from public.matches)::int, 0, 'extraño NO ve el partido');
select pg_temp.expect_eq((select count(*) from public.get_match_timeline('e0000000-0000-0000-0000-000000000001'))::int, 0, 'extraño NO ve la cronología');
select pg_temp.expect_fail($$insert into public.match_events (match_id, client_event_id, event_type_id, period, minute, team_side) select 'e0000000-0000-0000-0000-000000000001', gen_random_uuid(), id, 1, 5, 'home' from public.event_types where code='goal'$$, 'extraño no registra eventos');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
insert into public.follows (team_id) values ('c0000000-0000-0000-0000-000000000001');
select pg_temp.expect_eq((select count(*) from public.matches)::int, 1, 'SEGUIDOR ve el partido en vivo');
select pg_temp.expect_eq((select count(*) from public.get_match_timeline('e0000000-0000-0000-0000-000000000001') where status='active')::int, 8, 'seguidor ve la cronología (8 eventos activos)');
select pg_temp.expect_fail($$select * from public.get_player_stats('d0000001-0000-0000-0000-000000000001')$$, 'seguidor NO ve estadísticas detalladas');
-- Seguidor ve menores como "Nombre + inicial"
select pg_temp.expect_eq((select player_name from public.get_match_timeline('e0000000-0000-0000-0000-000000000001') where player_id='d0000005-0000-0000-0000-000000000001'), 'Jugador5 H.', 'menor aparece como Nombre + inicial al público');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq((select player_name from public.get_match_timeline('e0000000-0000-0000-0000-000000000001') where player_id='d0000005-0000-0000-0000-000000000001'), 'Jugador5 Halcon5', 'DT ve el nombre completo');
select pg_temp.expect_eq((select count(*) from public.match_event_revisions)::int, 2, 'revisiones guardadas (corrección + anulación)');

-- ===== Fin del partido + estadísticas + IA =====
select public.change_match_state('e0000000-0000-0000-0000-000000000001','finish');
select pg_temp.expect_eq((select status::text from public.matches where id='e0000000-0000-0000-0000-000000000001'), 'finished', 'partido finalizado');
select pg_temp.expect_eq((select goals from public.get_player_stats('d0000005-0000-0000-0000-000000000001'))::int, 1, 'estadística: gol corregido cuenta al jugador asignado');
select pg_temp.expect_eq((select goals from public.get_player_stats('d0000009-0000-0000-0000-000000000001'))::int, 1, 'estadística: gol del jugador 9');
select pg_temp.expect_eq((select own_goals from public.get_player_stats('d0000002-0000-0000-0000-000000000001'))::int, 1, 'estadística: gol en contra registrado aparte');
select pg_temp.expect_eq((select wins from public.get_team_stats('c0000000-0000-0000-0000-000000000001'))::int, 0, 'estadística de equipo (local 2-2 → empate)');
select pg_temp.expect_eq((select draws from public.get_team_stats('c0000000-0000-0000-0000-000000000001'))::int, 1, 'estadística de equipo: empate');
select pg_temp.expect_eq(public.can_generate_summary('e0000000-0000-0000-0000-000000000001'), true, 'DT puede generar resumen');
-- padre ve estadísticas de su hijo; DT también
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_eq((select count(*) from public.get_player_stats(current_setting('t.child')::uuid))::int, 1, 'apoderada ve estadísticas de su hijo');
select pg_temp.expect_fail($$select * from public.get_player_stats('d0000001-0000-0000-0000-000000000001')$$, 'apoderada NO ve las de otro niño');

-- IA: la Edge Function (service_role) obtiene datos SIN nombres
select pg_temp.as_su();
set role service_role;
do $$
declare v jsonb; t text; id uuid;
begin
  v := public.build_ai_payload('e0000000-0000-0000-0000-000000000001');
  if v::text ~* 'Halcon[0-9]|Leon[0-9]|Jugador[0-9]|Rival[0-9]' then raise exception 'FALLO: el payload de IA contiene nombres: %', v; end if;
  raise notice 'OK  payload IA sin nombres: % eventos', jsonb_array_length(v->'events');
  t := public.render_ai_text('e0000000-0000-0000-0000-000000000001', 'Al minuto 10 anotó J1 y luego J10 o J2.');
  raise notice 'OK  texto IA con nombres restituidos: %', t;
  id := public.upsert_ai_summary('e0000000-0000-0000-0000-000000000001', 'Borrador 1', 'gemini');
  perform public.upsert_ai_summary('e0000000-0000-0000-0000-000000000001', 'Borrador 2', 'gemini');
  perform public.upsert_ai_summary('e0000000-0000-0000-0000-000000000001', 'Borrador 3', 'gemini');
  begin perform public.upsert_ai_summary('e0000000-0000-0000-0000-000000000001', 'Borrador 4', 'gemini');
    raise exception 'FALLO: debía limitar a 3 regeneraciones';
  exception when others then
    if sqlerrm like 'FALLO%' then raise; end if;
    raise notice 'OK  (bloqueado) 4.ª regeneración: %', sqlerrm;
  end;
end $$;
reset role;
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select public.save_summary_edit('e0000000-0000-0000-0000-000000000001', 'Texto corregido por el DT');
select public.approve_summary('e0000000-0000-0000-0000-000000000001', 'team');
select pg_temp.expect_eq((select status from public.match_summaries), 'approved', 'resumen aprobado por el DT');
select pg_temp.expect_fail($$select public.build_ai_payload('e0000000-0000-0000-0000-000000000001')$$, 'cliente no puede llamar funciones de IA internas');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select pg_temp.expect_fail($$select public.approve_summary('e0000000-0000-0000-0000-000000000001','public')$$, 'seguidor no aprueba resúmenes');
select pg_temp.expect_fail($$select public.change_match_state('e0000000-0000-0000-0000-000000000001','finish')$$, 'seguidor no controla el partido');

-- =====================================================================
-- MENSUALIDADES (migración 008). Actores: ADM = …002, DT de Halcones = …003,
-- apoderada de Mateo = …005, extraño = …007. Jugador1 no tiene apoderado.
-- =====================================================================
-- Plan: solo el admin
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_fail($$select public.fee_set_plan('c0000000-0000-0000-0000-000000000001', 120, 10)$$, 'DT no define el monto de la mensualidad');
select pg_temp.expect_fail($$select public.fee_generate_charges('c0000000-0000-0000-0000-000000000001')$$, 'no se generan cobros sin plan');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000002');
select pg_temp.expect_fail($$select public.fee_set_plan('c0000000-0000-0000-0000-000000000001', 0, 10)$$, 'monto 0 rechazado');
select pg_temp.expect_fail($$select public.fee_set_plan('c0000000-0000-0000-0000-000000000001', 120, 31)$$, 'día de vencimiento 31 rechazado');
select public.fee_set_plan('c0000000-0000-0000-0000-000000000001', 120, 10);

-- Selección de jugadores: el DT elige; un extraño no; solo jugadores del plantel
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_fail($$select public.fee_set_player('c0000000-0000-0000-0000-000000000001','d0000001-0000-0000-0000-000000000001', true)$$, 'extraño no elige quién paga');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_fail($$select public.fee_set_player('c0000000-0000-0000-0000-000000000001','d0000001-0000-0000-0000-000000000002', true)$$, 'jugador de otro equipo no entra a la mensualidad');
select public.fee_set_player('c0000000-0000-0000-0000-000000000001', current_setting('t.child')::uuid, true);
select public.fee_set_player('c0000000-0000-0000-0000-000000000001', 'd0000001-0000-0000-0000-000000000001', true);
select public.fee_set_player('c0000000-0000-0000-0000-000000000001', 'd0000002-0000-0000-0000-000000000001', true);
select public.fee_set_player('c0000000-0000-0000-0000-000000000001', 'd0000002-0000-0000-0000-000000000001', false);

-- Generar cobros: solo para los 2 seleccionados y sin duplicar al repetir
select pg_temp.expect_eq(public.fee_generate_charges('c0000000-0000-0000-0000-000000000001'), 2, 'cobros solo para los 2 jugadores seleccionados');
select pg_temp.expect_eq(public.fee_generate_charges('c0000000-0000-0000-0000-000000000001'), 0, 'generar otra vez no duplica (idempotente)');
select pg_temp.expect_fail($$select public.fee_generate_charges('c0000000-0000-0000-0000-000000000001', (current_date + interval '6 months')::date)$$, 'no se generan cobros de meses lejanos');
select pg_temp.as_su();
select set_config('t.c_mateo', (select id::text from public.fee_charges where player_id = current_setting('t.child')::uuid), false) is not null;
select set_config('t.c_j1', (select id::text from public.fee_charges where player_id = 'd0000001-0000-0000-0000-000000000001'), false) is not null;
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'fee_charge' and user_id = 'a0000000-0000-0000-0000-000000000005')::int, 1, 'apoderada recibe aviso de la nueva mensualidad');

-- Quién ve qué
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_eq((select count(*) from public.fee_statement())::int, 1, 'apoderada ve solo la mensualidad de su hijo');
select pg_temp.expect_eq((select count(*) from public.fee_charges)::int, 1, 'RLS: apoderada lee solo el cobro de su hijo');
select pg_temp.expect_eq((select count(*) from public.fee_statement('c0000000-0000-0000-0000-000000000001'))::int, 1, 'apoderada no ve cobros ajenos aunque pida el equipo');
select pg_temp.expect_fail($$select * from public.fee_team_players('c0000000-0000-0000-0000-000000000001')$$, 'apoderada no ve la deuda del equipo');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_eq((select count(*) from public.fee_charges)::int, 0, 'extraño NO ve cobros');
select pg_temp.expect_eq((select count(*) from public.fee_statement('c0000000-0000-0000-0000-000000000001'))::int, 0, 'extraño NO ve el estado de cuenta del equipo');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq((select count(*) from public.fee_statement())::int, 0, 'el DT no es pagador: su estado de cuenta propio está vacío');
select pg_temp.expect_eq((select count(*) from public.fee_statement('c0000000-0000-0000-0000-000000000001'))::int, 2, 'DT ve los movimientos de su equipo');
select pg_temp.expect_eq((select debt from public.fee_summary_for_me() where team_id = 'c0000000-0000-0000-0000-000000000001'), 240::numeric, 'DT ve la deuda total de su equipo');

-- Pagar: solo quien corresponde, y con número de operación
select pg_temp.expect_fail(format($$select public.fee_report_payment(%L, 'yape', '123456')$$, current_setting('t.c_mateo')), 'el DT no paga por el jugador');
select pg_temp.expect_fail(format($$select public.fee_register_payment(%L, 'cash')$$, current_setting('t.c_mateo')), 'el DT no registra pagos (el dinero va al admin)');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_fail(format($$select public.fee_report_payment(%L, 'yape', '123456')$$, current_setting('t.c_j1')), 'apoderada no paga la mensualidad de otro niño');
select pg_temp.expect_fail(format($$select public.fee_report_payment(%L, 'yape', '')$$, current_setting('t.c_mateo')), 'Yape exige número de operación');
select pg_temp.expect_fail(format($$select public.fee_report_payment(%L, 'bitcoin', '123456')$$, current_setting('t.c_mateo')), 'método de pago inválido rechazado');
select pg_temp.expect_fail(format($$insert into public.fee_payments (charge_id, amount, method, paid_on, status) values (%L, 120, 'cash', current_date, 'confirmed')$$, current_setting('t.c_mateo')), 'cliente no inserta pagos directo en la tabla');
select pg_temp.expect_fail(format($$update public.fee_charges set status = 'paid' where id = %L$$, current_setting('t.c_mateo')), 'cliente no marca cobros como pagados');
select public.fee_report_payment(current_setting('t.c_mateo')::uuid, 'yape', '123456', 'Pagado desde el Yape de Paola') is not null;
select pg_temp.expect_fail(format($$select public.fee_report_payment(%L, 'plin', '999999')$$, current_setting('t.c_mateo')), 'no se informa dos veces el mismo cobro');
select pg_temp.expect_eq((select payment_status from public.fee_statement()), 'reported', 'pago informado queda por confirmar');
select pg_temp.as_su();
select set_config('t.pay1', (select id::text from public.fee_payments where status = 'reported'), false) is not null;
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'fee_payment_reported' and user_id = 'a0000000-0000-0000-0000-000000000002')::int, 1, 'el admin recibe el aviso de pago por confirmar');

-- Confirmar / rechazar: solo el admin
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_fail(format($$select public.fee_decide_payment(%L, true)$$, current_setting('t.pay1')), 'el DT no confirma pagos');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_fail(format($$select public.fee_decide_payment(%L, true)$$, current_setting('t.pay1')), 'la apoderada no confirma su propio pago');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000002');
select pg_temp.expect_fail(format($$select public.fee_decide_payment(%L, false, '')$$, current_setting('t.pay1')), 'rechazar exige motivo');
select pg_temp.expect_fail(format($$select public.fee_register_payment(%L, 'cash')$$, current_setting('t.c_mateo')), 'no se registra otro pago mientras hay uno informado');
select public.fee_decide_payment(current_setting('t.pay1')::uuid, true);
select pg_temp.expect_eq((select status from public.fee_charges where id = current_setting('t.c_mateo')::uuid), 'paid', 'admin confirma y el cobro queda pagado');
select pg_temp.expect_fail(format($$select public.fee_decide_payment(%L, false, 'me equivoqué')$$, current_setting('t.pay1')), 'un pago ya revisado no se decide otra vez');

-- Anular (nada se borra) y registrar directo
select pg_temp.expect_fail(format($$select public.fee_void_payment(%L, '')$$, current_setting('t.pay1')), 'anular exige motivo');
select public.fee_void_payment(current_setting('t.pay1')::uuid, 'El Yape no llegó a la cuenta');
select pg_temp.expect_eq((select status from public.fee_charges where id = current_setting('t.c_mateo')::uuid), 'pending', 'anular el pago devuelve el cobro a pendiente');
select pg_temp.expect_eq((select count(*) from public.fee_payments where status = 'voided')::int, 1, 'el pago anulado se conserva con su motivo');
select pg_temp.expect_fail(format($$select public.fee_register_payment(%L, 'cash', (current_date + 5))$$, current_setting('t.c_mateo')), 'fecha de pago futura rechazada');
select public.fee_register_payment(current_setting('t.c_mateo')::uuid, 'cash', null, null, 'Pagó en efectivo en la academia') is not null;
select pg_temp.expect_eq((select status from public.fee_statement(null, current_setting('t.child')::uuid)), 'paid', 'admin registra un pago directo y queda pagado');

-- Vencidos, recordatorio y exoneración
select pg_temp.as_su();
update public.fee_charges set due_date = current_date - 5 where id = current_setting('t.c_j1')::uuid;
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq((select status from public.fee_statement('c0000000-0000-0000-0000-000000000001', 'd0000001-0000-0000-0000-000000000001')), 'overdue', 'cobro pendiente con fecha pasada se muestra vencido');
select pg_temp.expect_eq((select overdue_count from public.fee_team_players('c0000000-0000-0000-0000-000000000001') where player_id = 'd0000001-0000-0000-0000-000000000001'), 1, 'DT ve qué jugador está vencido');
select pg_temp.expect_eq(public.fee_send_reminders('c0000000-0000-0000-0000-000000000001'), 1, 'recordatorio enviado al cobro vencido');
select pg_temp.expect_eq(public.fee_send_reminders('c0000000-0000-0000-0000-000000000001'), 0, 'no se repite el recordatorio el mismo día');
select pg_temp.expect_fail(format($$select public.fee_waive_charge(%L, 'Beca deportiva')$$, current_setting('t.c_j1')), 'el DT no exonera cobros');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000002');
select pg_temp.expect_fail(format($$select public.fee_waive_charge(%L, '')$$, current_setting('t.c_j1')), 'exonerar exige motivo');
select public.fee_waive_charge(current_setting('t.c_j1')::uuid, 'Beca deportiva');
select pg_temp.expect_eq((select debt from public.fee_summary_for_me() where team_id = 'c0000000-0000-0000-0000-000000000001'), 0::numeric, 'deuda del equipo en 0 tras pago y exoneración');
select pg_temp.expect_fail(format($$select public.fee_waive_charge(%L, 'otra vez')$$, current_setting('t.c_mateo')), 'un cobro pagado no se exonera');

-- Auditoría y rol anónimo
select pg_temp.as_su();
select pg_temp.expect_eq((select count(*) from public.audit_log where action like 'fee_%') >= 12, true, 'las acciones de mensualidades quedan en audit_log');
set role anon;
select pg_temp.expect_fail($$select count(*) from public.fee_charges$$, 'anon no lee cobros');
select pg_temp.expect_fail($$select count(*) from public.fee_payments$$, 'anon no lee pagos');
select pg_temp.expect_fail($$select * from public.fee_statement()$$, 'anon no ejecuta el estado de cuenta');
reset role;

-- =====================================================================
-- DOCUMENTOS (migración 009). Mateo (hijo de la apoderada …005) juega en Halcones.
-- DT de Halcones = …003, ADM = …002, …004 es miembro de la academia pero NO staff.
-- storage.objects es la tabla real donde Storage guarda cada archivo: insertar ahí
-- como un usuario equivale a subir un archivo con su sesión.
-- =====================================================================
select pg_temp.as_su();
select set_config('t.f1', current_setting('t.child') || '/doc-dni-1.pdf', false) is not null;
select set_config('t.f2', current_setting('t.child') || '/doc-dni-2.jpg', false) is not null;
select set_config('t.f3', current_setting('t.child') || '/doc-med-1.pdf', false) is not null;
select set_config('t.f4', current_setting('t.child') || '/doc-seg-1.pdf', false) is not null;

-- Storage: solo el apoderado sube, y solo en la carpeta de su hijo
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_fail(format($$insert into storage.objects (bucket_id, name) values ('documents', %L)$$, current_setting('t.f1')), 'extraño no sube archivos a la carpeta de un jugador');
-- (Desde la 020 el staff sí puede subir: se prueba al final de esta sección)
select pg_temp.as_user('a0000000-0000-0000-0000-000000000004');
select pg_temp.expect_fail(format($$insert into storage.objects (bucket_id, name) values ('documents', %L)$$, current_setting('t.f1')), 'miembro de la academia que no es staff no sube documentos');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_fail($$insert into storage.objects (bucket_id, name) values ('documents', 'd0000001-0000-0000-0000-000000000001/x.pdf')$$, 'apoderada no sube a la carpeta de otro niño');
select pg_temp.expect_fail($$insert into storage.objects (bucket_id, name) values ('documents', 'carpeta-rara/x.pdf')$$, 'carpeta que no es un jugador rechazada');
insert into storage.objects (bucket_id, name)
select 'documents', unnest(array[current_setting('t.f1'), current_setting('t.f2'), current_setting('t.f3'), current_setting('t.f4')]);

-- Registrar el documento: validaciones
select pg_temp.expect_fail(format($$select public.doc_register(%L, 'dni', %L, 'application/pdf')$$, current_setting('t.child'), current_setting('t.child') || '/no-existe.pdf'), 'no se registra un archivo que no se subió');
select pg_temp.expect_fail(format($$select public.doc_register(%L, 'dni', 'd0000001-0000-0000-0000-000000000001/x.pdf', 'application/pdf')$$, current_setting('t.child')), 'no se registra una ruta de otra carpeta');
select pg_temp.expect_fail(format($$select public.doc_register(%L, 'pasaporte', %L, 'application/pdf')$$, current_setting('t.child'), current_setting('t.f1')), 'tipo de documento inválido rechazado');
select pg_temp.expect_fail(format($$select public.doc_register(%L, 'dni', %L, 'application/zip')$$, current_setting('t.child'), current_setting('t.f1')), 'formato de archivo no permitido rechazado');
select pg_temp.expect_fail(format($$select public.doc_register(%L, 'dni', %L, 'application/pdf', (current_date - 3))$$, current_setting('t.child'), current_setting('t.f1')), 'documento ya vencido rechazado');
select pg_temp.expect_fail(format($$select public.doc_register('d0000001-0000-0000-0000-000000000001', 'dni', %L, 'application/pdf')$$, current_setting('t.f1')), 'apoderada no registra documentos de otro niño');
select pg_temp.expect_fail(format($$insert into public.player_documents (player_id, doc_type, file_path, mime_type, status) values (%L, 'dni', 'x/y.pdf', 'application/pdf', 'approved')$$, current_setting('t.child')), 'cliente no inserta documentos directo en la tabla');
select public.doc_register(current_setting('t.child')::uuid, 'dni', current_setting('t.f1'), 'application/pdf') is not null;
select pg_temp.expect_eq((public.doc_list(current_setting('t.child')::uuid)->>'can_upload')::boolean, true, 'apoderada puede subir documentos de su hijo');
select pg_temp.expect_eq((public.doc_list(current_setting('t.child')::uuid)->>'can_review')::boolean, false, 'apoderada no puede aprobar documentos');

-- Los archivos no se modifican ni se borran (no hay política de UPDATE ni DELETE)
with u as (update storage.objects set name = name || '.x' where bucket_id = 'documents' returning 1) select pg_temp.expect_eq((select count(*) from u)::int, 0, 'un archivo subido no se puede modificar');
with u as (delete from storage.objects where bucket_id = 'documents' returning 1) select pg_temp.expect_eq((select count(*) from u)::int, 0, 'un archivo subido no se puede borrar');

-- Quién ve los documentos
select pg_temp.as_su();
select set_config('t.d1', (select id::text from public.player_documents where file_path = current_setting('t.f1')), false) is not null;
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'document_uploaded' and user_id in ('a0000000-0000-0000-0000-000000000003','a0000000-0000-0000-0000-000000000002'))::int, 2, 'DT y admin reciben aviso del documento por revisar');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq((select count(*) from public.player_documents)::int, 1, 'DT del equipo ve el documento');
select pg_temp.expect_eq((select count(*) from storage.objects where bucket_id = 'documents')::int, 4, 'DT del equipo puede abrir los archivos');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000002');
select pg_temp.expect_eq((select count(*) from public.player_documents)::int, 1, 'admin de la academia ve el documento');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000004');
select pg_temp.expect_eq((select count(*) from public.player_documents)::int, 0, 'miembro de la academia que no es staff NO ve documentos');
select pg_temp.expect_eq((select count(*) from storage.objects where bucket_id = 'documents')::int, 0, 'miembro que no es staff NO abre archivos');
select pg_temp.expect_fail(format($$select public.doc_list(%L)$$, current_setting('t.child')), 'miembro que no es staff no lista documentos');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_eq((select count(*) from public.player_documents)::int, 0, 'extraño NO ve documentos');
select pg_temp.expect_eq((select count(*) from storage.objects where bucket_id = 'documents')::int, 0, 'extraño NO abre archivos');

-- Revisar: solo DT / admin, con motivo al rechazar
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_fail(format($$select public.doc_review(%L, true)$$, current_setting('t.d1')), 'la apoderada no aprueba su propio documento');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000004');
select pg_temp.expect_fail(format($$select public.doc_review(%L, true)$$, current_setting('t.d1')), 'miembro que no es staff no aprueba documentos');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_fail(format($$select public.doc_review(%L, false, ' ')$$, current_setting('t.d1')), 'rechazar un documento exige motivo');
select public.doc_review(current_setting('t.d1')::uuid, false, 'La foto está borrosa');
select pg_temp.expect_eq((select status from public.player_documents where id = current_setting('t.d1')::uuid), 'rejected', 'DT rechaza el documento con motivo');
select pg_temp.expect_fail(format($$select public.doc_review(%L, true)$$, current_setting('t.d1')), 'un documento ya revisado no se revisa otra vez');
select pg_temp.as_su();
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'document_rejected' and user_id = 'a0000000-0000-0000-0000-000000000005')::int, 1, 'la apoderada recibe el aviso del rechazo');

-- Nueva versión: la anterior queda en el historial como reemplazada
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select public.doc_register(current_setting('t.child')::uuid, 'dni', current_setting('t.f2'), 'image/jpeg') is not null;
select pg_temp.expect_eq(jsonb_array_length(public.doc_list(current_setting('t.child')::uuid)->'docs'), 1, 'solo hay un DNI vigente tras subir la versión nueva');
select pg_temp.expect_eq((select count(*) from public.player_documents where doc_type = 'dni')::int, 2, 'la versión anterior se conserva en el historial');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_fail(format($$select public.doc_review(%L, true)$$, current_setting('t.d1')), 'no se revisa una versión reemplazada');
select public.doc_review((select id from public.player_documents where file_path = current_setting('t.f2')), true);
select pg_temp.expect_eq((select missing from public.doc_team_status('c0000000-0000-0000-0000-000000000001') where player_id = current_setting('t.child')::uuid), array['insurance','medical'], 'DT ve qué documentos le faltan al jugador');
select pg_temp.expect_eq((select count(*) from public.doc_team_status('c0000000-0000-0000-0000-000000000001') where complete)::int, 0, 'ningún jugador está completo todavía');

-- Completar y vencimiento
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select public.doc_register(current_setting('t.child')::uuid, 'medical', current_setting('t.f3'), 'application/pdf') is not null;
select public.doc_register(current_setting('t.child')::uuid, 'insurance', current_setting('t.f4'), 'application/pdf', (current_date + 30)) is not null;
select pg_temp.expect_fail($$select * from public.doc_team_status('c0000000-0000-0000-0000-000000000001')$$, 'la apoderada no ve los documentos del plantel');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000002');
select pg_temp.expect_eq((select pending_count from public.doc_team_status('c0000000-0000-0000-0000-000000000001') where player_id = current_setting('t.child')::uuid), 2, 'admin ve 2 documentos por revisar');
select public.doc_review((select id from public.player_documents where file_path = current_setting('t.f3')), true);
select public.doc_review((select id from public.player_documents where file_path = current_setting('t.f4')), true);
select pg_temp.expect_eq((select complete from public.doc_team_status('c0000000-0000-0000-0000-000000000001') where player_id = current_setting('t.child')::uuid), true, 'jugador completo con DNI, ficha médica y seguro aprobados');
select pg_temp.as_su();
update public.player_documents set expires_on = current_date - 3 where file_path = current_setting('t.f4');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq((select missing from public.doc_team_status('c0000000-0000-0000-0000-000000000001') where player_id = current_setting('t.child')::uuid), array['insurance'], 'un seguro vencido vuelve a figurar como faltante');
select pg_temp.expect_eq((select expired_count from public.doc_team_status('c0000000-0000-0000-0000-000000000001') where player_id = current_setting('t.child')::uuid), 1, 'DT ve el documento vencido');

-- Migración 020: el DT sube un documento de SU jugador; queda aprobado por él y se avisa al apoderado
select set_config('t.f5', current_setting('t.child') || '/doc-viaje-1.pdf', false) is not null;
select pg_temp.expect_eq((public.doc_list(current_setting('t.child')::uuid)->>'can_upload')::boolean, true, 'el DT puede subir documentos de su jugador (020)');
select pg_temp.expect_fail($$insert into storage.objects (bucket_id, name) values ('documents', 'd0000001-0000-0000-0000-000000000002/x.pdf')$$, 'el DT no sube documentos de un jugador de otro equipo (020)');
insert into storage.objects (bucket_id, name) values ('documents', current_setting('t.f5'));
select public.doc_register(current_setting('t.child')::uuid, 'travel', current_setting('t.f5'), 'application/pdf') is not null;
select pg_temp.as_su();
select pg_temp.expect_eq((select status || '|' || uploaded_by || '|' || reviewed_by from public.player_documents where file_path = current_setting('t.f5')), 'approved|a0000000-0000-0000-0000-000000000003|a0000000-0000-0000-0000-000000000003', 'lo que sube el DT queda aprobado a su nombre (020)');
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'document_uploaded_by_staff' and user_id = 'a0000000-0000-0000-0000-000000000005')::int, 1, 'la apoderada recibe el aviso de lo que subió el staff (020)');

-- Auditoría y rol anónimo
select pg_temp.as_su();
select pg_temp.expect_eq((select count(*) from public.audit_log where action like 'document_%') >= 8, true, 'las acciones de documentos quedan en audit_log');
select pg_temp.expect_eq((select public from storage.buckets where id = 'documents'), false, 'el bucket de documentos es privado');
set role anon;
select pg_temp.expect_fail($$select count(*) from public.player_documents$$, 'anon no lee documentos');
select pg_temp.expect_fail(format($$select public.doc_list(%L)$$, current_setting('t.child')), 'anon no lista documentos');
reset role;

-- =====================================================================
-- NOTIFICACIONES (migración 010): preferencias, convocatoria y partido en vivo.
-- Apoderada de Mateo = …005, seguidor de Halcones = …006, DT = …003, ADM = …002.
-- =====================================================================
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_eq((select count(*) from public.my_notification_prefs() where enabled)::int, 5, 'las 5 categorías empiezan encendidas');
select pg_temp.expect_fail($$select public.set_notification_pref('spam', false)$$, 'categoría de notificación inválida rechazada');
select pg_temp.expect_fail($$insert into public.notification_prefs (user_id, category, enabled) values (auth.uid(), 'live', false)$$, 'cliente no escribe preferencias directo en la tabla');

-- Convocatoria: llega al apoderado con el partido en «data»
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
insert into public.matches (id, home_team_id, away_external_name, format_players, half_minutes, visibility, venue)
values ('e0000000-0000-0000-0000-000000000002','c0000000-0000-0000-0000-000000000001','Rival Externo', 7, 25, 'followers', 'Cancha 2');
insert into public.match_callups (match_id, team_id, player_id)
values ('e0000000-0000-0000-0000-000000000002','c0000000-0000-0000-0000-000000000001', current_setting('t.child')::uuid);
select pg_temp.as_su();
select pg_temp.expect_eq((select data->>'match_id' from public.notifications where kind = 'callup' and user_id = 'a0000000-0000-0000-0000-000000000005'), 'e0000000-0000-0000-0000-000000000002', 'la apoderada recibe la convocatoria con el partido para abrirlo');

-- Partido en vivo: avisa a la familia del convocado y al seguidor del equipo.
-- (Solo en esta prueba se apaga la validación de alineación para poder poner el partido en vivo
--  sin armar los dos equipos otra vez; se vuelve a encender más abajo.)
alter table public.matches disable trigger trg_matches_start_formation;
update public.matches set status = 'live' where id = 'e0000000-0000-0000-0000-000000000002';
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'match_live' and data->>'match_id' = 'e0000000-0000-0000-0000-000000000002' and user_id = 'a0000000-0000-0000-0000-000000000005')::int, 1, 'la familia del convocado recibe partido en vivo');
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'match_live' and data->>'match_id' = 'e0000000-0000-0000-0000-000000000002' and user_id = 'a0000000-0000-0000-0000-000000000006')::int, 1, 'el seguidor del equipo recibe partido en vivo');
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'match_live' and user_id = 'a0000000-0000-0000-0000-000000000007')::int, 0, 'quien no sigue al equipo no recibe partido en vivo');
update public.matches set status = 'halftime' where id = 'e0000000-0000-0000-0000-000000000002';
update public.matches set status = 'live' where id = 'e0000000-0000-0000-0000-000000000002';
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'match_live' and data->>'match_id' = 'e0000000-0000-0000-0000-000000000002' and user_id = 'a0000000-0000-0000-0000-000000000006')::int, 1, 'al reanudar el segundo tiempo no se repite el aviso');

-- Apagar una categoría: _notify deja de crear esos avisos, y solo esos
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select public.set_notification_pref('payments', false);
select public.set_notification_pref('callups', false);
select pg_temp.expect_eq((select enabled from public.my_notification_prefs() where category = 'payments'), false, 'la apoderada apaga los avisos de mensualidades');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq(public.fee_generate_charges('c0000000-0000-0000-0000-000000000001', (date_trunc('month', current_date) + interval '1 month')::date) >= 1, true, 'se generan los cobros del mes siguiente');
insert into public.matches (id, home_team_id, away_external_name, format_players, half_minutes, visibility, venue)
values ('e0000000-0000-0000-0000-000000000003','c0000000-0000-0000-0000-000000000001','Otro Rival', 7, 25, 'followers', 'Cancha 3');
insert into public.match_callups (match_id, team_id, player_id)
values ('e0000000-0000-0000-0000-000000000003','c0000000-0000-0000-0000-000000000001', current_setting('t.child')::uuid);
select pg_temp.as_su();
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'fee_charge' and user_id = 'a0000000-0000-0000-0000-000000000005')::int, 1, 'con mensualidades apagadas no llega el aviso del cobro nuevo');
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'callup' and user_id = 'a0000000-0000-0000-0000-000000000005')::int, 1, 'con convocatorias apagadas no llega la convocatoria nueva');
update public.matches set status = 'live' where id = 'e0000000-0000-0000-0000-000000000003';
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'match_live' and data->>'match_id' = 'e0000000-0000-0000-0000-000000000003' and user_id = 'a0000000-0000-0000-0000-000000000005')::int, 1, 'las demás categorías siguen llegando');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select public.set_notification_pref('callups', true);
select pg_temp.expect_eq((select count(*) from public.notification_prefs)::int, 2, 'cada usuario ve solo sus preferencias');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq((select count(*) from public.notification_prefs)::int, 0, 'el DT no ve las preferencias de la apoderada');

-- Marcar todo como leído: solo lo mío
select pg_temp.as_su();
alter table public.matches enable trigger trg_matches_start_formation;
select pg_temp.as_su();
select set_config('t.unread_adm', (select count(*)::text from public.notifications where user_id = 'a0000000-0000-0000-0000-000000000002' and read_at is null), false) is not null;
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_eq(public.mark_all_notifications_read() > 0, true, 'marcar todo como leído devuelve cuántas marcó');
select pg_temp.expect_eq((select count(*) from public.notifications where read_at is null)::int, 0, 'no me quedan notificaciones sin leer');
select pg_temp.expect_eq(public.mark_all_notifications_read(), 0, 'marcar otra vez no cambia nada');
select pg_temp.as_su();
select pg_temp.expect_eq((select count(*)::text from public.notifications where user_id = 'a0000000-0000-0000-0000-000000000002' and read_at is null), current_setting('t.unread_adm'), 'las notificaciones de otra persona no se tocan');
set role anon;
select pg_temp.expect_fail($$select * from public.my_notification_prefs()$$, 'anon no lee preferencias');
select pg_temp.expect_fail($$select public.mark_all_notifications_read()$$, 'anon no marca notificaciones');
reset role;

-- =====================================================================
-- AVISOS DE PRUEBAS (migración 011). Academia Demo está verificada.
-- DT = …003 publica T1; ADM = …002 publica T2; apoderada = …005 (Mateo, nacido en 2016);
-- extraño = …007 solo busca. La apoderada apagó «mensualidades», no «solicitudes».
-- =====================================================================
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_fail($$select public.tryout_create('b0000000-0000-0000-0000-000000000001','Prueba pirata','Sub-12',9,12,'{}', now() + interval '5 days','Cancha X','Lima',10)$$, 'extraño no publica avisos de pruebas');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_fail($$select public.tryout_create('b0000000-0000-0000-0000-000000000001','Prueba','Sub-12',9,12,'{}', now() + interval '5 days','Cancha X','Lima',10)$$, 'apoderada no publica avisos de pruebas');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_fail($$select public.tryout_create('b0000000-0000-0000-0000-000000000001','Prueba','Sub-12',9,12,'{}', now() - interval '1 day','Cancha X','Lima',10)$$, 'fecha de prueba pasada rechazada');
select pg_temp.expect_fail($$select public.tryout_create('b0000000-0000-0000-0000-000000000001','Prueba','Sub-12',12,9,'{}', now() + interval '5 days','Cancha X','Lima',10)$$, 'rango de edad invertido rechazado');
select pg_temp.expect_fail($$select public.tryout_create('b0000000-0000-0000-0000-000000000001','Prueba','Sub-12',9,12,'{LIBERO}', now() + interval '5 days','Cancha X','Lima',10)$$, 'posición inválida rechazada');
select pg_temp.expect_fail($$select public.tryout_create('b0000000-0000-0000-0000-000000000001','Prueba','Sub-12',9,12,'{}', now() + interval '5 days','Cancha X','Lima',0)$$, 'cero cupos rechazado');
select set_config('t.t1', public.tryout_create('b0000000-0000-0000-0000-000000000001','Prueba de delanteros','Sub-12',9,12,'{DEL,DEL}', now() + interval '10 days','Cancha 1 de la academia','surco',1,'Traer canilleras')::text, false) is not null;
select pg_temp.as_user('a0000000-0000-0000-0000-000000000002');
select set_config('t.t2', public.tryout_create('b0000000-0000-0000-0000-000000000001','Prueba Sub-17','Sub-17',15,17,'{}', now() + interval '20 days','Estadio municipal','Miraflores',5)::text, false) is not null;
select pg_temp.expect_fail($$insert into public.tryouts (academy_id, title, category, min_age, max_age, event_at, venue, district, slots) values ('b0000000-0000-0000-0000-000000000001','Directo','Sub-12',9,12, now() + interval '5 days','Cancha','Lima',5)$$, 'cliente no inserta avisos directo en la tabla');

-- Buscar con filtros (se aplican en el servidor)
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_eq((select count(*) from public.tryout_search())::int, 2, 'cualquier usuario ve los avisos abiertos');
select pg_temp.expect_eq((select count(*) from public.tryout_search('sub-12'))::int, 1, 'filtro por categoría (sin distinguir mayúsculas)');
select pg_temp.expect_eq((select count(*) from public.tryout_search(null, 'DEL'))::int, 2, 'filtro por posición: incluye avisos que buscan todas');
select pg_temp.expect_eq((select title from public.tryout_search(null, 'POR')), 'Prueba Sub-17', 'filtro por posición: excluye avisos que buscan otra');
select pg_temp.expect_eq((select count(*) from public.tryout_search(null, null, (current_date + 15)))::int, 1, 'filtro por fecha desde');
select pg_temp.expect_eq((select count(*) from public.tryout_search(null, null, null, (current_date + 15)))::int, 1, 'filtro por fecha hasta');
select pg_temp.expect_eq((select title from public.tryout_search(null, null, null, null, 'SURCO')), 'Prueba de delanteros', 'filtro por distrito');
select pg_temp.expect_eq((select count(*) from public.tryout_search('Sub-12', 'DEL', null, null, 'Miraflores'))::int, 0, 'los filtros se combinan');
select pg_temp.expect_eq((select positions from public.tryout_search('Sub-12')), array['DEL'], 'posiciones repetidas se guardan una sola vez');
select pg_temp.expect_eq((select bool_or(can_manage) from public.tryout_search()), false, 'un extraño no gestiona ningún aviso');

-- Inscribir: solo a mi hijo y con la edad del aviso
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_fail(format($$select public.tryout_apply(%L, %L)$$, current_setting('t.t2'), current_setting('t.child')), 'la edad del jugador no entra en el rango del aviso');
select pg_temp.expect_fail(format($$select public.tryout_apply(%L, 'd0000001-0000-0000-0000-000000000001')$$, current_setting('t.t1')), 'apoderada no inscribe al hijo de otra persona');
select set_config('t.app1', public.tryout_apply(current_setting('t.t1')::uuid, current_setting('t.child')::uuid)::text, false) is not null;
select pg_temp.expect_fail(format($$select public.tryout_apply(%L, %L)$$, current_setting('t.t1'), current_setting('t.child')), 'no se inscribe dos veces al mismo jugador');
select set_config('t.child2', public.create_child_player('Luz','Rojas','2015-05-05','Delantera')::text, false) is not null;
select set_config('t.app2', public.tryout_apply(current_setting('t.t1')::uuid, current_setting('t.child2')::uuid)::text, false) is not null;
select pg_temp.expect_eq((select count(*) from public.my_tryout_applications())::int, 2, 'la apoderada ve sus 2 inscripciones');
select pg_temp.expect_eq((select my_applications from public.tryout_search('Sub-12')), 2, 'el aviso muestra cuántas inscripciones mías tiene');
select pg_temp.expect_fail(format($$select * from public.tryout_applications_list(%L)$$, current_setting('t.t1')), 'la apoderada no ve la lista de inscritos');
select pg_temp.as_su();
select pg_temp.expect_eq((select count(distinct user_id) from public.notifications where kind = 'tryout_application' and user_id in ('a0000000-0000-0000-0000-000000000002','a0000000-0000-0000-0000-000000000003'))::int, 2, 'admin y DT que publicó reciben el aviso de inscripción');

-- Privacidad y permisos sobre las inscripciones
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_eq((select count(*) from public.tryout_applications)::int, 0, 'extraño NO ve inscripciones');
select pg_temp.expect_fail(format($$select public.tryout_decide(%L, true)$$, current_setting('t.app1')), 'extraño no responde inscripciones');
select pg_temp.expect_fail(format($$select public.tryout_withdraw(%L)$$, current_setting('t.app1')), 'extraño no retira la inscripción de otro');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq((select player_name from public.tryout_applications_list(current_setting('t.t1')::uuid) where player_age = public.age_years('2016-04-04')), 'Mateo R.', 'quien revisa ve al menor como Nombre + inicial');
select pg_temp.expect_eq((select pending_count from public.tryout_search('Sub-12')), 2, 'quien gestiona ve cuántas inscripciones esperan respuesta');

-- Aceptar respetando los cupos (T1 tiene 1 cupo)
select public.tryout_decide(current_setting('t.app1')::uuid, true);
select pg_temp.expect_fail(format($$select public.tryout_decide(%L, true)$$, current_setting('t.app2')), 'no se acepta a más jugadores que cupos');
select pg_temp.expect_fail(format($$select public.tryout_decide(%L, false)$$, current_setting('t.app1')), 'una inscripción ya respondida no se responde otra vez');
select public.tryout_decide(current_setting('t.app2')::uuid, false, 'Ya no quedan cupos');
select pg_temp.as_su();
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'tryout_answer' and user_id = 'a0000000-0000-0000-0000-000000000005')::int, 2, 'la apoderada recibe la respuesta de cada inscripción');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_fail(format($$select public.tryout_apply(%L, %L)$$, current_setting('t.t1'), current_setting('t.child2')), 'no se inscribe en una prueba sin cupos');
select pg_temp.expect_eq((select reason from public.my_tryout_applications() where status = 'rejected'), 'Ya no quedan cupos', 'la apoderada ve el motivo del rechazo');

-- Retirar, cerrar y cancelar (nada se borra)
select public.tryout_withdraw(current_setting('t.app1')::uuid);
select pg_temp.expect_eq((select approved_count from public.tryout_search('Sub-12')), 0, 'al retirar la inscripción se libera el cupo');
select pg_temp.expect_fail(format($$select public.tryout_withdraw(%L)$$, current_setting('t.app1')), 'una inscripción retirada no se retira otra vez');
select pg_temp.expect_fail(format($$select public.tryout_set_status(%L, 'closed')$$, current_setting('t.t1')), 'la apoderada no cierra el aviso');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_fail(format($$select public.tryout_set_status(%L, 'closed')$$, current_setting('t.t2')), 'el DT no cierra un aviso que publicó el admin');
select public.tryout_set_status(current_setting('t.t1')::uuid, 'closed');
select pg_temp.expect_eq((select count(*) from public.tryout_search('Sub-12'))::int, 1, 'quien gestiona sigue viendo su aviso cerrado');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_eq((select count(*) from public.tryout_search())::int, 1, 'un aviso cerrado ya no aparece en la búsqueda');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_fail(format($$select public.tryout_apply(%L, %L)$$, current_setting('t.t1'), current_setting('t.child')), 'no se inscribe en un aviso cerrado');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000002');
select public.tryout_set_status(current_setting('t.t1')::uuid, 'cancelled');
select pg_temp.expect_fail(format($$select public.tryout_set_status(%L, 'open')$$, current_setting('t.t1')), 'un aviso cancelado no se reabre');
select pg_temp.as_su();
select pg_temp.expect_eq((select count(*) from public.tryout_applications)::int, 2, 'las inscripciones retiradas y rechazadas se conservan');
select pg_temp.expect_eq((select count(*) from public.audit_log where action like 'tryout_%') >= 8, true, 'las acciones de pruebas quedan en audit_log');
set role anon;
select pg_temp.expect_fail($$select * from public.tryout_search()$$, 'anon no busca avisos');
select pg_temp.expect_fail($$select count(*) from public.tryout_applications$$, 'anon no lee inscripciones');
reset role;

-- =====================================================================
-- PLANTEL (migración 012): dorsal y baja con motivo. Mateo juega en Halcones con el 20;
-- Jugador1 usa el 1. DT = …003, apoderada = …005.
-- =====================================================================
select pg_temp.as_su();
select set_config('t.tp', (select id::text from public.team_players where team_id = 'c0000000-0000-0000-0000-000000000001' and player_id = current_setting('t.child')::uuid), false) is not null;
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_fail(format($$select public.team_set_jersey(%L, 30)$$, current_setting('t.tp')), 'la apoderada no cambia dorsales');
select pg_temp.expect_fail(format($$select public.team_remove_player(%L, 'porque sí')$$, current_setting('t.tp')), 'la apoderada no da de baja jugadores');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_fail(format($$select public.team_set_jersey(%L, 1)$$, current_setting('t.tp')), 'dorsal repetido rechazado con mensaje claro');
select pg_temp.expect_fail(format($$select public.team_set_jersey(%L, 150)$$, current_setting('t.tp')), 'dorsal fuera de 0 a 99 rechazado');
select public.team_set_jersey(current_setting('t.tp')::uuid, 21);
select pg_temp.expect_eq((select jersey_number::int from public.team_players where id = current_setting('t.tp')::uuid), 21, 'el DT cambia el dorsal');
select public.team_set_jersey(current_setting('t.tp')::uuid, null);
select pg_temp.expect_eq((select jersey_number is null from public.team_players where id = current_setting('t.tp')::uuid), true, 'el DT puede dejar al jugador sin dorsal');
select public.team_set_jersey(current_setting('t.tp')::uuid, 21);

-- Nada se borra y toda baja lleva motivo, aunque se intente escribir directo en la tabla
select pg_temp.expect_fail(format($$delete from public.team_players where id = %L$$, current_setting('t.tp')), 'ni el DT puede borrar a un jugador del plantel');
select pg_temp.expect_fail(format($$update public.team_players set status = 'inactive' where id = %L$$, current_setting('t.tp')), 'baja directa en la tabla sin motivo rechazada');
select pg_temp.expect_fail(format($$select public.team_remove_player(%L, ' ')$$, current_setting('t.tp')), 'dar de baja exige motivo');
select public.team_remove_player(current_setting('t.tp')::uuid, 'Se mudó de ciudad');
select pg_temp.expect_eq((select status || ' / ' || inactive_reason from public.team_players where id = current_setting('t.tp')::uuid), 'inactive / Se mudó de ciudad', 'el jugador queda inactivo con su motivo');
select pg_temp.expect_eq((select left_at is not null from public.team_players where id = current_setting('t.tp')::uuid), true, 'se guarda la fecha de la baja');
select pg_temp.expect_fail(format($$select public.team_remove_player(%L, 'otra vez')$$, current_setting('t.tp')), 'no se da de baja dos veces');
select pg_temp.expect_fail(format($$select public.team_set_jersey(%L, 22)$$, current_setting('t.tp')), 'no se cambia el dorsal de un jugador dado de baja');
select pg_temp.expect_eq((select count(*) from public.fee_team_players('c0000000-0000-0000-0000-000000000001') where player_id = current_setting('t.child')::uuid)::int, 0, 'el jugador dado de baja sale de la lista de mensualidades');
select pg_temp.as_su();
select pg_temp.expect_eq((select active from public.fee_players where team_id = 'c0000000-0000-0000-0000-000000000001' and player_id = current_setting('t.child')::uuid), false, 'deja de generar mensualidades nuevas');
select pg_temp.expect_eq((select count(*) from public.fee_charges where player_id = current_setting('t.child')::uuid) >= 1, true, 'sus cobros anteriores se conservan');
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'team_player_removed' and user_id = 'a0000000-0000-0000-0000-000000000005')::int, 1, 'la apoderada recibe el aviso de la baja con el motivo');
select pg_temp.expect_eq((select count(*) from public.audit_log where action in ('team_jersey_changed','team_player_removed'))::int, 4, 'cambios de dorsal y baja quedan en audit_log');
-- Si vuelve a entrar al equipo (solicitud aceptada), el motivo anterior se limpia
update public.team_players set status = 'active' where id = current_setting('t.tp')::uuid;
select pg_temp.expect_eq((select inactive_reason is null and left_at is null from public.team_players where id = current_setting('t.tp')::uuid), true, 'al volver al equipo se limpia el motivo de la baja');

-- =====================================================================
-- FOTO DE ACADEMIA Y DE PERFIL (migraciones 004 y 005).
-- ADM = …002, DT = …003, apoderada = …005. Academia Demo = b…001 con Halcones y Leones.
-- =====================================================================
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_fail($$insert into storage.objects (bucket_id, name) values ('academy-logos', 'b0000000-0000-0000-0000-000000000001/logo.jpg')$$, 'el DT no sube la foto de la academia');
with u as (update public.academies set crest_path = 'b0000000-0000-0000-0000-000000000001/logo.jpg' where id = 'b0000000-0000-0000-0000-000000000001' returning 1)
select pg_temp.expect_eq((select count(*) from u)::int, 0, 'el DT no cambia la foto de la academia');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000002');
select pg_temp.expect_fail($$insert into storage.objects (bucket_id, name) values ('academy-logos', 'b0000000-0000-0000-0000-000000000099/logo.jpg')$$, 'el admin no sube fotos a la carpeta de otra academia');
insert into storage.objects (bucket_id, name) values ('academy-logos', 'b0000000-0000-0000-0000-000000000001/logo.jpg');
select pg_temp.expect_fail($$update public.academies set crest_path = 'otra-carpeta/logo.jpg' where id = 'b0000000-0000-0000-0000-000000000001'$$, 'la foto de la academia debe estar en su propia carpeta');
update public.academies set crest_path = 'b0000000-0000-0000-0000-000000000001/logo.jpg' where id = 'b0000000-0000-0000-0000-000000000001';
select pg_temp.expect_eq((select count(*) from public.teams where academy_id = 'b0000000-0000-0000-0000-000000000001' and crest_path = 'b0000000-0000-0000-0000-000000000001/logo.jpg')::int, 2, 'todos los equipos heredan la foto de su academia');
update public.teams set crest_path = 'x/otra.jpg' where id = 'c0000000-0000-0000-0000-000000000001';
select pg_temp.expect_eq((select crest_path from public.teams where id = 'c0000000-0000-0000-0000-000000000001'), 'b0000000-0000-0000-0000-000000000001/logo.jpg', 'un equipo no puede tener una foto distinta a la de su academia');
update public.academies set crest_path = null where id = 'b0000000-0000-0000-0000-000000000001';
select pg_temp.expect_eq((select count(*) from public.teams where academy_id = 'b0000000-0000-0000-0000-000000000001' and crest_path is not null)::int, 0, 'al quitar la foto de la academia se quita de sus equipos');
-- Foto de perfil: solo en mi carpeta
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_fail($$update public.profiles set avatar_path = 'a0000000-0000-0000-0000-000000000002/avatar.jpg' where id = auth.uid()$$, 'no se usa como foto de perfil un archivo de otra persona');
select pg_temp.expect_fail($$insert into storage.objects (bucket_id, name) values ('avatars', 'a0000000-0000-0000-0000-000000000002/avatar.jpg')$$, 'no se sube una foto a la carpeta de otra persona');
insert into storage.objects (bucket_id, name) values ('avatars', 'a0000000-0000-0000-0000-000000000005/avatar.jpg');
update public.profiles set avatar_path = 'a0000000-0000-0000-0000-000000000005/avatar.jpg' where id = auth.uid();
select pg_temp.expect_eq((select avatar_path from public.profiles where id = auth.uid()), 'a0000000-0000-0000-0000-000000000005/avatar.jpg', 'un adulto guarda su foto de perfil en su carpeta');

-- =====================================================================
-- FEED Y MODERACIÓN (migración 006). El resumen del partido e…001 lo aprobó el DT (…003)
-- con visibilidad «team»: lo ven el staff y las familias del equipo local (Halcones).
-- La apoderada (…005) es familia de Mateo, que juega en Halcones.
-- =====================================================================
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_eq((select count(*) from public.get_feed())::int, 1, 'la familia del equipo ve la publicación en su feed');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select pg_temp.expect_eq((select count(*) from public.get_feed())::int, 0, 'un seguidor NO ve una publicación solo para el equipo');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_eq((select count(*) from public.get_feed())::int, 0, 'un extraño NO ve la publicación');
select pg_temp.expect_fail($$select public.toggle_post_like('e0000000-0000-0000-0000-000000000001')$$, 'no se da me gusta a una publicación que no se puede ver');
select pg_temp.expect_fail($$select public.add_post_comment('e0000000-0000-0000-0000-000000000001', 'Hola')$$, 'no se comenta una publicación que no se puede ver');

-- Me gusta: alterna y no se duplica
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_eq((public.toggle_post_like('e0000000-0000-0000-0000-000000000001')->>'likes')::int, 1, 'dar me gusta suma 1');
select pg_temp.expect_eq((public.toggle_post_like('e0000000-0000-0000-0000-000000000001')->>'likes')::int, 0, 'tocar otra vez quita el me gusta');
select pg_temp.expect_eq((public.toggle_post_like('e0000000-0000-0000-0000-000000000001')->>'liked')::boolean, true, 'el me gusta queda marcado');
select pg_temp.expect_fail($$insert into public.post_likes (match_id, user_id) values ('e0000000-0000-0000-0000-000000000001', auth.uid())$$, 'cliente no inserta me gusta directo en la tabla');

-- Comentarios: validaciones
select pg_temp.expect_fail($$select public.add_post_comment('e0000000-0000-0000-0000-000000000001', '   ')$$, 'comentario vacío rechazado');
select pg_temp.expect_fail($$select public.add_post_comment('e0000000-0000-0000-0000-000000000001', repeat('a', 501))$$, 'comentario de más de 500 caracteres rechazado');
select pg_temp.expect_fail($$insert into public.post_comments (match_id, user_id, body) values ('e0000000-0000-0000-0000-000000000001', auth.uid(), 'directo')$$, 'cliente no inserta comentarios directo en la tabla');
-- (Desde la 022 add_post_comment devuelve un jsonb: id del comentario y si el filtro lo bloqueó)
select set_config('t.cm1', public.add_post_comment('e0000000-0000-0000-0000-000000000001', '¡Gran partido de los chicos!')->>'id', false) is not null;
select pg_temp.as_su();
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'post_comment' and user_id = 'a0000000-0000-0000-0000-000000000003')::int, 1, 'quien publicó recibe el aviso del comentario');

-- Moderación
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_eq((select count(*) from public.post_comments)::int, 0, 'un extraño NO lee los comentarios');
select pg_temp.expect_fail(format($$select public.delete_post_comment(%L)$$, current_setting('t.cm1')), 'un extraño no elimina comentarios');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_fail($$select public.set_post_comments_enabled('e0000000-0000-0000-0000-000000000001', false)$$, 'quien comenta no puede desactivar los comentarios');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq((select count(*) from public.get_post_comments('e0000000-0000-0000-0000-000000000001'))::int, 1, 'quien publicó ve el comentario');
select public.delete_post_comment(current_setting('t.cm1')::uuid);
select pg_temp.expect_fail(format($$select public.delete_post_comment(%L)$$, current_setting('t.cm1')), 'un comentario eliminado no se elimina otra vez');
select pg_temp.as_su();
select pg_temp.expect_eq((select body = '' and deleted_at is not null from public.post_comments where id = current_setting('t.cm1')::uuid), true, 'el comentario moderado queda vacío pero no se borra la fila');
select pg_temp.expect_eq((select data->>'original_text' from public.audit_log where action = 'delete_post_comment' and entity_id = current_setting('t.cm1')::uuid), '¡Gran partido de los chicos!', 'la auditoría conserva el texto original del comentario');
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'post_comment_removed' and user_id = 'a0000000-0000-0000-0000-000000000005')::int, 1, 'el autor recibe el aviso de que moderaron su comentario');

-- Desactivar comentarios y límite anti-spam
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select public.set_post_comments_enabled('e0000000-0000-0000-0000-000000000001', false);
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_fail($$select public.add_post_comment('e0000000-0000-0000-0000-000000000001', 'Otro')$$, 'no se comenta si los comentarios están desactivados');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select public.set_post_comments_enabled('e0000000-0000-0000-0000-000000000001', true);
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select count(public.add_post_comment('e0000000-0000-0000-0000-000000000001', 'Comentario ' || i)) = 4 from generate_series(1, 4) i;
select pg_temp.expect_fail($$select public.add_post_comment('e0000000-0000-0000-0000-000000000001', 'El sexto en un minuto')$$, 'anti-spam: máximo 5 comentarios por minuto');
set role anon;
select pg_temp.expect_fail($$select * from public.get_feed()$$, 'anon no lee el feed');
reset role;

-- =====================================================================
-- UNIRSE A UN EQUIPO CON CÓDIGO (migración 007).
-- Luz (hija de la apoderada, 11 años) pide entrar a Halcones (Sub-15) y luego a Leones.
-- =====================================================================
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_fail($$select public.team_join_code('c0000000-0000-0000-0000-000000000001')$$, 'la apoderada no obtiene el código del equipo');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select set_config('t.code1', public.team_join_code('c0000000-0000-0000-0000-000000000001'), false) is not null;
select pg_temp.expect_eq(current_setting('t.code1') ~ '^EQ-[A-Z2-9]{4}-[A-Z2-9]{4}$', true, 'el código del equipo tiene el formato EQ-XXXX-XXXX');
select pg_temp.expect_eq(public.team_join_code('c0000000-0000-0000-0000-000000000001'), current_setting('t.code1'), 'pedir el código otra vez devuelve el mismo');

-- Ver a qué equipo corresponde y enviar la solicitud
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_eq(public.check_team_code(lower(current_setting('t.code1')))->>'team_name', 'Halcones', 'el código (aun en minúsculas) muestra el equipo antes de solicitar');
select pg_temp.expect_eq((public.check_team_code('EQ-ZZZZ-ZZZZ')->>'valid')::boolean, false, 'un código inexistente se informa como no válido');
select pg_temp.expect_fail(format($$select public.request_team_join(%L, 'd0000001-0000-0000-0000-000000000001')$$, current_setting('t.code1')), 'no se envía una solicitud por el hijo de otra persona');
select pg_temp.expect_fail(format($$select public.request_team_join(%L, %L)$$, current_setting('t.code1'), current_setting('t.child')), 'no se solicita entrar a un equipo donde ya se juega');
select pg_temp.expect_fail(format($$select public.request_team_join('EQ-ZZZZ-ZZZZ', %L)$$, current_setting('t.child2')), 'no se envía una solicitud con un código inválido');
select set_config('t.rq1', public.request_team_join(current_setting('t.code1'), current_setting('t.child2')::uuid)::text, false) is not null;
select pg_temp.expect_fail(format($$select public.request_team_join(%L, %L)$$, current_setting('t.code1'), current_setting('t.child2')), 'no hay dos solicitudes pendientes para el mismo equipo');
select pg_temp.expect_fail(format($$insert into public.team_join_requests (team_id, player_id, requested_by) values ('c0000000-0000-0000-0000-000000000001', %L, auth.uid())$$, current_setting('t.child2')), 'cliente no inserta solicitudes directo en la tabla');
select pg_temp.expect_eq((select status from public.my_team_join_requests() limit 1), 'pending', 'la apoderada ve su solicitud como pendiente');
select pg_temp.expect_eq((select count(*) from public.team_join_requests_for_me())::int, 0, 'la apoderada no ve solicitudes para responder');
select pg_temp.expect_fail(format($$select public.respond_team_join(%L, true)$$, current_setting('t.rq1')), 'quien solicita no se acepta a sí mismo');

-- El DT recibe el aviso y decide
select pg_temp.as_su();
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'team_join_request' and user_id = 'a0000000-0000-0000-0000-000000000003' and data->>'request_id' = current_setting('t.rq1'))::int, 1, 'el DT recibe la notificación de la solicitud');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_eq((select count(*) from public.team_join_requests)::int, 0, 'un extraño NO ve solicitudes');
select pg_temp.expect_fail(format($$select public.respond_team_join(%L, true)$$, current_setting('t.rq1')), 'un extraño no responde solicitudes');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq((select by_guardian from public.team_join_requests_for_me() where id = current_setting('t.rq1')::uuid), true, 'el DT ve que la solicitud la envió un apoderado');
select public.respond_team_join(current_setting('t.rq1')::uuid, true);
select pg_temp.expect_fail(format($$select public.respond_team_join(%L, false)$$, current_setting('t.rq1')), 'una solicitud ya respondida no se responde otra vez');
select pg_temp.as_su();
select pg_temp.expect_eq((select status from public.team_players where team_id = 'c0000000-0000-0000-0000-000000000001' and player_id = current_setting('t.child2')::uuid), 'active', 'al aceptar, el jugador entra al plantel');
select pg_temp.expect_eq((select count(*) from public.academy_memberships where user_id = 'a0000000-0000-0000-0000-000000000005' and academy_id = 'b0000000-0000-0000-0000-000000000001' and role = 'pad' and status = 'active')::int, 1, 'al aceptar, el apoderado pasa a ser miembro de la academia');
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'team_join_answer' and user_id = 'a0000000-0000-0000-0000-000000000005')::int, 1, 'quien solicitó recibe la respuesta');

-- Regenerar el código invalida el anterior
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq(public.team_join_code('c0000000-0000-0000-0000-000000000001', true) <> current_setting('t.code1'), true, 'regenerar entrega un código distinto');
select pg_temp.expect_eq((public.check_team_code(current_setting('t.code1'))->>'valid')::boolean, false, 'el código anterior deja de servir');

-- Rechazo: equipo sin DT (Leones), responde el admin de la academia
select pg_temp.as_user('a0000000-0000-0000-0000-000000000002');
select set_config('t.code2', public.team_join_code('c0000000-0000-0000-0000-000000000002'), false) is not null;
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select set_config('t.rq2', public.request_team_join(current_setting('t.code2'), current_setting('t.child2')::uuid)::text, false) is not null;
select pg_temp.as_su();
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'team_join_request' and user_id = 'a0000000-0000-0000-0000-000000000002' and data->>'request_id' = current_setting('t.rq2'))::int, 1, 'si el equipo no tiene DT, el aviso llega al admin de la academia');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_fail(format($$select public.respond_team_join(%L, true)$$, current_setting('t.rq2')), 'el DT de otro equipo no responde esta solicitud');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000002');
select public.respond_team_join(current_setting('t.rq2')::uuid, false);
select pg_temp.as_su();
select pg_temp.expect_eq((select count(*) from public.team_players where team_id = 'c0000000-0000-0000-0000-000000000002' and player_id = current_setting('t.child2')::uuid)::int, 0, 'al rechazar, el jugador no entra al plantel');
select pg_temp.expect_eq((select status from public.team_join_requests where id = current_setting('t.rq2')::uuid), 'rejected', 'la solicitud rechazada se conserva con su estado');
set role anon;
select pg_temp.expect_fail($$select public.check_team_code('EQ-AAAA-BBBB')$$, 'anon no consulta códigos de equipo');
reset role;

-- =====================================================================
-- CIERRE DE HUECOS (migración 013).
-- =====================================================================
-- Estado de la academia: solo el superadmin (…001). El dueño del proyecto (SQL Editor) también.
select pg_temp.as_su();
update public.academies set status = 'suspended' where id = 'b0000000-0000-0000-0000-000000000001';
select pg_temp.as_user('a0000000-0000-0000-0000-000000000002');
select pg_temp.expect_fail($$update public.academies set status = 'verified' where id = 'b0000000-0000-0000-0000-000000000001'$$, 'el admin no puede volver a verificar su academia suspendida');
update public.academies set city = 'Lima Norte' where id = 'b0000000-0000-0000-0000-000000000001';
select pg_temp.expect_eq((select city from public.academies where id = 'b0000000-0000-0000-0000-000000000001'), 'Lima Norte', 'el admin sí puede editar los demás datos de su academia');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000001');
update public.academies set status = 'verified' where id = 'b0000000-0000-0000-0000-000000000001';
select pg_temp.expect_eq((select status from public.academies where id = 'b0000000-0000-0000-0000-000000000001'), 'verified', 'el superadmin sí cambia el estado de una academia');

-- Notificaciones: se pueden marcar como leídas, pero no reescribir ni borrar
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_fail($$update public.notifications set title = 'Cambiado' where user_id = auth.uid()$$, 'un usuario no reescribe el texto de sus notificaciones');
select pg_temp.expect_fail($$delete from public.notifications where user_id = auth.uid()$$, 'un usuario no borra notificaciones');
select pg_temp.expect_fail($$insert into public.notifications (user_id, kind, title) values (auth.uid(), 'falsa', 'Falsa')$$, 'un usuario no crea notificaciones a mano');
with u as (update public.notifications set read_at = now() where user_id = auth.uid() and read_at is null returning 1)
select pg_temp.expect_eq((select count(*) from u) > 0, true, 'marcar como leída sí está permitido');
select pg_temp.expect_fail($$insert into public.invitations (code, kind) values ('ADM-AAAA-BBBB', 'adm')$$, 'un usuario no crea invitaciones escribiendo en la tabla');
set role anon;
select pg_temp.expect_fail($$select count(*) from public.notifications$$, 'anon no lee notificaciones');
select pg_temp.expect_fail($$select count(*) from public.invitations$$, 'anon no lee invitaciones');
select pg_temp.expect_fail($$select public.can_publish_avatar('a0000000-0000-0000-0000-000000000002')$$, 'anon no ejecuta funciones internas de permisos');
select pg_temp.expect_eq((public.check_invitation('ADM-ZZZZ-ZZZZ')->>'valid')::boolean, false, 'anon sí puede validar un código de invitación antes de registrarse');
reset role;

-- =====================================================================
-- FAVORITOS Y «MIS PARTIDOS» (migración 014).
-- =====================================================================
-- Partido PÚBLICO de Leones (equipo sin DT y que nadie sigue): lo crea el admin
select pg_temp.as_user('a0000000-0000-0000-0000-000000000002');
insert into public.matches (id, home_team_id, away_external_name, format_players, half_minutes, visibility, venue)
values ('e0000000-0000-0000-0000-000000000009','c0000000-0000-0000-0000-000000000002','Visitante Libre', 7, 25, 'public', 'Cancha 9');
select pg_temp.expect_eq((select by_staff from public.my_matches() where match_id = 'e0000000-0000-0000-0000-000000000009'), true, 'el admin ve los partidos de su academia como propios');

-- Extraño: PUEDE ver el partido público, pero no aparece en «mis partidos»
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_eq((select count(*) from public.matches where id = 'e0000000-0000-0000-0000-000000000009')::int, 1, 'un partido público es visible para cualquiera con sesión');
select pg_temp.expect_eq((select count(*) from public.my_matches())::int, 0, 'quien no sigue a nadie no tiene partidos en su lista');

-- Favoritos: marcar, aparecer, desmarcar
select pg_temp.expect_eq(public.toggle_match_favorite('e0000000-0000-0000-0000-000000000009'), true, 'marcar favorito devuelve true');
select pg_temp.expect_eq((select is_favorite and not by_follow from public.my_matches() where match_id = 'e0000000-0000-0000-0000-000000000009'), true, 'el favorito entra a la lista aunque no siga al equipo');
select pg_temp.expect_fail($$select public.toggle_match_favorite('e0000000-0000-0000-0000-000000000001')$$, 'no se marca favorito un partido que no se puede ver');
select pg_temp.expect_fail($$insert into public.match_favorites (user_id, match_id) values (auth.uid(), 'e0000000-0000-0000-0000-000000000009')$$, 'los favoritos no se escriben directo en la tabla');
select pg_temp.expect_fail($$delete from public.match_favorites$$, 'los favoritos no se borran directo en la tabla');

-- Seguidor de Halcones: ve el partido de Halcones, no el de Leones ni los favoritos ajenos
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select pg_temp.expect_eq((select by_follow from public.my_matches() where match_id = 'e0000000-0000-0000-0000-000000000001'), true, 'el seguidor ve los partidos del equipo que sigue');
select pg_temp.expect_eq((select count(*) from public.my_matches() where match_id = 'e0000000-0000-0000-0000-000000000009')::int, 0, 'el seguidor no ve partidos de equipos que no sigue');
select pg_temp.expect_eq((select count(*) from public.match_favorites)::int, 0, 'nadie ve los favoritos de otro usuario');

-- Apoderada: partidos donde juega su hijo
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_eq((select by_child from public.my_matches() where match_id = 'e0000000-0000-0000-0000-000000000001'), true, 'la apoderada ve los partidos del equipo de su hijo');
select pg_temp.expect_eq((select count(*) from public.my_matches() where match_id = 'e0000000-0000-0000-0000-000000000009')::int, 0, 'la apoderada no ve partidos de otro equipo aunque sean de su academia');

-- DT: partidos de los equipos que dirige
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq((select by_staff from public.my_matches() where match_id = 'e0000000-0000-0000-0000-000000000001'), true, 'el DT ve los partidos del equipo que dirige');
select pg_temp.expect_eq((select count(*) from public.my_matches() where match_id = 'e0000000-0000-0000-0000-000000000009')::int, 0, 'el DT no ve partidos de un equipo que no dirige');

-- Operadora: el partido que le asignaron
select pg_temp.as_user('a0000000-0000-0000-0000-000000000004');
select pg_temp.expect_eq((select by_staff from public.my_matches() where match_id = 'e0000000-0000-0000-0000-000000000001'), true, 'la operadora ve el partido que registra');

-- Desmarcar
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_eq(public.toggle_match_favorite('e0000000-0000-0000-0000-000000000009'), false, 'desmarcar favorito devuelve false');
select pg_temp.expect_eq((select count(*) from public.my_matches())::int, 0, 'al desmarcar, el partido sale de la lista');
set role anon;
select pg_temp.expect_fail($$select * from public.my_matches()$$, 'anon no consulta mis partidos');
select pg_temp.expect_fail($$select public.toggle_match_favorite('e0000000-0000-0000-0000-000000000009')$$, 'anon no marca favoritos');
reset role;

-- =====================================================================
-- DESAFÍOS ENTRE EQUIPOS (migración 015).
-- =====================================================================
-- Segunda academia verificada: Orlando (…007) pasa a ser DT de «Tigres» (Sub-14)
select pg_temp.as_su();
insert into public.academies (id, name, city, status) values ('b0000000-0000-0000-0000-000000000002','Academia Rival','Lima','verified');
insert into public.academy_memberships (academy_id,user_id,role) values ('b0000000-0000-0000-0000-000000000002','a0000000-0000-0000-0000-000000000007','dt');
insert into public.teams (id, academy_id, name, category, max_age, default_format_players) values
 ('c0000000-0000-0000-0000-000000000011','b0000000-0000-0000-0000-000000000002','Tigres','Sub-14',14,7),
 ('c0000000-0000-0000-0000-000000000012','b0000000-0000-0000-0000-000000000002','Mayores','Sub-17',17,11);
insert into public.team_staff values ('c0000000-0000-0000-0000-000000000011','a0000000-0000-0000-0000-000000000007','dt');

-- El camino anterior queda cerrado: no se crea directo un partido contra el equipo de otro DT
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_fail($$insert into public.matches (home_team_id, away_team_id, format_players, half_minutes) values ('c0000000-0000-0000-0000-000000000001','c0000000-0000-0000-0000-000000000011', 7, 25)$$, 'no se crea directo un partido contra el equipo de otro entrenador');

-- Lista de rivales: nombre del entrenador y regla de división (Halcones es Sub-15)
select pg_temp.expect_eq((select eligible from public.challenge_rival_teams('c0000000-0000-0000-0000-000000000001','b0000000-0000-0000-0000-000000000002') where name = 'Tigres'), true, 'Sub-15 puede desafiar a Sub-14');
select pg_temp.expect_eq((select coach_name from public.challenge_rival_teams('c0000000-0000-0000-0000-000000000001','b0000000-0000-0000-0000-000000000002') where name = 'Tigres'), 'Orlando Extraño', 'la lista muestra el nombre del entrenador rival');
select pg_temp.expect_eq((select eligible from public.challenge_rival_teams('c0000000-0000-0000-0000-000000000001','b0000000-0000-0000-0000-000000000002') where name = 'Mayores'), false, 'Sub-15 no puede desafiar a Sub-17');
select pg_temp.expect_eq((select reason is not null from public.challenge_rival_teams('c0000000-0000-0000-0000-000000000001','b0000000-0000-0000-0000-000000000002') where name = 'Mayores'), true, 'un rival no disponible explica el motivo');

-- Validaciones al enviar
select pg_temp.expect_fail($$select public.challenge_create('c0000000-0000-0000-0000-000000000001','c0000000-0000-0000-0000-000000000012', 7, 25, now() + interval '2 days')$$, 'desafío fuera de división rechazado');
select pg_temp.expect_fail($$select public.challenge_create('c0000000-0000-0000-0000-000000000001','c0000000-0000-0000-0000-000000000011', 4, 25, now() + interval '2 days')$$, 'formato menor a 5 rechazado');
select pg_temp.expect_fail($$select public.challenge_create('c0000000-0000-0000-0000-000000000001','c0000000-0000-0000-0000-000000000011', 12, 25, now() + interval '2 days')$$, 'formato mayor a 11 rechazado');
select pg_temp.expect_fail($$select public.challenge_create('c0000000-0000-0000-0000-000000000001','c0000000-0000-0000-0000-000000000011', 7, 25, now() + interval '30 minutes')$$, 'desafío con menos de 1 hora de anticipación rechazado');
select pg_temp.expect_fail($$select public.challenge_create('c0000000-0000-0000-0000-000000000001','c0000000-0000-0000-0000-000000000001', 7, 25, now() + interval '2 days')$$, 'un equipo no se desafía a sí mismo');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select pg_temp.expect_fail($$select public.challenge_create('c0000000-0000-0000-0000-000000000001','c0000000-0000-0000-0000-000000000011', 7, 25, now() + interval '2 days')$$, 'un seguidor no puede desafiar');
select pg_temp.expect_fail($$select * from public.challenge_rival_teams('c0000000-0000-0000-0000-000000000001','b0000000-0000-0000-0000-000000000002')$$, 'un seguidor no consulta rivales de un equipo ajeno');

-- 1) Desafío RECHAZADO
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select set_config('t.ch1', public.challenge_create('c0000000-0000-0000-0000-000000000001','c0000000-0000-0000-0000-000000000011', 9, 30, now() + interval '2 days', 'Cancha Central', 'followers')::text, false) is not null;
select pg_temp.expect_fail($$select public.challenge_create('c0000000-0000-0000-0000-000000000001','c0000000-0000-0000-0000-000000000011', 7, 25, now() + interval '3 days')$$, 'no hay dos desafíos pendientes contra el mismo rival');
select pg_temp.expect_fail(format($$select public.challenge_respond(%L, true)$$, current_setting('t.ch1')), 'quien desafía no puede aceptarse a sí mismo');
select pg_temp.expect_fail($$insert into public.match_challenges (home_team_id, away_team_id, format_players, half_minutes, scheduled_at, created_by) values ('c0000000-0000-0000-0000-000000000001','c0000000-0000-0000-0000-000000000011', 7, 25, now() + interval '5 days', auth.uid())$$, 'los desafíos no se escriben directo en la tabla');
select pg_temp.expect_fail($$update public.match_challenges set status = 'accepted'$$, 'un desafío no se acepta escribiendo en la tabla');
select pg_temp.as_su();
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'match_challenge' and user_id = 'a0000000-0000-0000-0000-000000000007' and data->>'challenge_id' = current_setting('t.ch1'))::int, 1, 'el entrenador rival recibe el desafío');
select pg_temp.expect_eq((select body like '%9 vs 9%' and body like '%30 min por tiempo%' and body like '%Cancha Central%' from public.notifications where kind = 'match_challenge' and data->>'challenge_id' = current_setting('t.ch1')), true, 'la notificación trae los ajustes del partido');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select pg_temp.expect_eq((select count(*) from public.match_challenges)::int, 0, 'un tercero no ve desafíos ajenos');
select pg_temp.expect_eq((select count(*) from public.my_challenges())::int, 0, 'un tercero no tiene desafíos');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_eq((select incoming and not outgoing from public.my_challenges() where id = current_setting('t.ch1')::uuid), true, 'el desafiado lo ve como recibido');
select pg_temp.expect_eq((select home_coach_name from public.my_challenges() where id = current_setting('t.ch1')::uuid), 'Diego DT', 'el desafiado ve quién lo desafía');
select pg_temp.expect_eq(public.challenge_respond(current_setting('t.ch1')::uuid, false, 'Ese día tenemos torneo') is null, true, 'rechazar no crea partido');
select pg_temp.expect_fail(format($$select public.challenge_respond(%L, true)$$, current_setting('t.ch1')), 'un desafío respondido no se responde otra vez');
select pg_temp.as_su();
select pg_temp.expect_eq((select status from public.match_challenges where id = current_setting('t.ch1')::uuid), 'rejected', 'el desafío rechazado se conserva con su estado');
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'match_challenge_rejected' and user_id = 'a0000000-0000-0000-0000-000000000003' and body like '%torneo%')::int, 1, 'quien desafió recibe el rechazo con el motivo');

-- 2) Desafío CANCELADO por quien lo envió
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select set_config('t.ch2', public.challenge_create('c0000000-0000-0000-0000-000000000001','c0000000-0000-0000-0000-000000000011', 7, 25, now() + interval '2 days')::text, false) is not null;
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_fail(format($$select public.challenge_cancel(%L)$$, current_setting('t.ch2')), 'el desafiado no cancela: solo responde');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select public.challenge_cancel(current_setting('t.ch2')::uuid);
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_fail(format($$select public.challenge_respond(%L, true)$$, current_setting('t.ch2')), 'un desafío cancelado no se acepta');

-- 3) Desafío ACEPTADO: se crea el partido
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select set_config('t.ch3', public.challenge_create('c0000000-0000-0000-0000-000000000001','c0000000-0000-0000-0000-000000000011', 9, 30, now() + interval '2 days', 'Cancha Central', 'public')::text, false) is not null;
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select set_config('t.chm', public.challenge_respond(current_setting('t.ch3')::uuid, true)::text, false) is not null;
select pg_temp.as_su();
select pg_temp.expect_eq((select home_team_id::text || '|' || away_team_id::text || '|' || format_players || '|' || half_minutes || '|' || status || '|' || coalesce(venue, '')
                          from public.matches where id = current_setting('t.chm')::uuid),
  'c0000000-0000-0000-0000-000000000001|c0000000-0000-0000-0000-000000000011|9|30|scheduled|Cancha Central', 'al aceptar se crea el partido con los ajustes del desafío');
select pg_temp.expect_eq((select created_by from public.matches where id = current_setting('t.chm')::uuid), 'a0000000-0000-0000-0000-000000000003'::uuid, 'el partido queda a nombre de quien desafió');
select pg_temp.expect_eq((select academy_id from public.matches where id = current_setting('t.chm')::uuid), 'b0000000-0000-0000-0000-000000000001'::uuid, 'el partido pertenece a la academia local');
select pg_temp.expect_eq((select status || '|' || (match_id is not null) from public.match_challenges where id = current_setting('t.ch3')::uuid), 'accepted|true', 'el desafío queda aceptado y enlazado a su partido');
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'match_challenge_accepted' and user_id = 'a0000000-0000-0000-0000-000000000003' and data->>'match_id' = current_setting('t.chm'))::int, 1, 'quien desafió recibe la aceptación con el partido');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq((select by_staff from public.my_matches() where match_id = current_setting('t.chm')::uuid), true, 'el DT local ve el partido en su lista');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_eq((select by_staff from public.my_matches() where match_id = current_setting('t.chm')::uuid), true, 'el DT visitante ve el partido en su lista');

-- 4) Desafío VENCIDO: pendiente a menos de 1 hora del partido
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
-- Migración 027: a la hora del partido acordado (dentro de 2 días) los equipos ya están ocupados
select pg_temp.expect_fail($$select public.challenge_create('c0000000-0000-0000-0000-000000000001','c0000000-0000-0000-0000-000000000011', 7, 25, now() + interval '2 days')$$, 'no se desafía a una hora en que el equipo ya juega (027)');
select set_config('t.ch4', public.challenge_create('c0000000-0000-0000-0000-000000000001','c0000000-0000-0000-0000-000000000011', 7, 25, now() + interval '4 days')::text, false) is not null;
select pg_temp.as_su();
update public.match_challenges set scheduled_at = now() + interval '20 minutes' where id = current_setting('t.ch4')::uuid;
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_fail(format($$select public.challenge_respond(%L, true)$$, current_setting('t.ch4')), 'un desafío vencido no se acepta');
select pg_temp.expect_eq((select status from public.my_challenges() where id = current_setting('t.ch4')::uuid), 'expired', 'un pendiente fuera de plazo se muestra como vencido');
-- Quien lo envió lo cancela. Si no, la 027 lo sigue contando como horario ocupado de los dos equipos
-- hasta la hora del partido, y más abajo se adelanta el partido acordado justo a ese horario.
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select public.challenge_cancel(current_setting('t.ch4')::uuid);
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_eq((select status from public.my_challenges() where id = current_setting('t.ch4')::uuid), 'cancelled', 'quien envió un desafío vencido lo puede cancelar');

-- Ajustes de notificaciones: los desafíos son «solicitudes»
select pg_temp.as_su();
select pg_temp.expect_eq(public._notification_category('match_challenge_accepted'), 'requests', 'los avisos de desafíos entran en la categoría solicitudes');
set role anon;
select pg_temp.expect_fail($$select * from public.my_challenges()$$, 'anon no consulta desafíos');
select pg_temp.expect_fail($$select public.challenge_create('c0000000-0000-0000-0000-000000000001','c0000000-0000-0000-0000-000000000011', 7, 25, now() + interval '2 days')$$, 'anon no envía desafíos');
reset role;

-- =====================================================================
-- ENLACE DEL ÁRBITRO (migración 016). Partido …009: Leones (admin …002) vs rival externo.
-- =====================================================================
-- Solo quien gestiona el equipo local genera el código
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_fail($$select public.referee_link_get('e0000000-0000-0000-0000-000000000009')$$, 'un DT de otro equipo no genera el QR del árbitro');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000002');
select set_config('t.ref1', public.referee_link_get('e0000000-0000-0000-0000-000000000009'), false) is not null;
select pg_temp.expect_eq(current_setting('t.ref1') ~ '^[0-9a-f]{64}$', true, 'el código del árbitro tiene 64 caracteres al azar');
select pg_temp.expect_eq(public.referee_link_get('e0000000-0000-0000-0000-000000000009'), current_setting('t.ref1'), 'volver a pedirlo devuelve el mismo código');
select set_config('t.ref2', public.referee_link_get('e0000000-0000-0000-0000-000000000009', true), false) is not null;
select pg_temp.expect_eq(current_setting('t.ref2') <> current_setting('t.ref1'), true, 'regenerar entrega un código distinto');
select pg_temp.expect_fail($$select * from public.match_referee_links$$, 'el DT no lee la tabla de códigos directo');
select pg_temp.expect_fail($$insert into public.match_referee_links (match_id, token) values ('e0000000-0000-0000-0000-000000000009', repeat('a', 64))$$, 'nadie crea códigos escribiendo en la tabla');

-- Ids de tipos de evento (la página los recibe de referee_match; anon no lee la tabla)
select pg_temp.as_su();
select set_config('t.goal', (select id from public.event_types where code = 'goal' and academy_id is null)::text, false) is not null;
select set_config('t.mend', (select id from public.event_types where code = 'match_end' and academy_id is null)::text, false) is not null;
select set_config('t.pen', (select id from public.event_types where code = 'penalty' and academy_id is null)::text, false) is not null;

-- La página del árbitro, SIN sesión (rol anónimo)
select pg_temp.as_su();
set role anon;
select pg_temp.expect_fail(format($$select public.referee_match(%L)$$, current_setting('t.ref1')), 'el código anterior deja de servir al regenerar');
select pg_temp.expect_fail($$select public.referee_match('abc')$$, 'un código mal formado no sirve');
select pg_temp.expect_fail($$select public.referee_match(repeat('0', 64))$$, 'un código inventado no sirve');
select pg_temp.expect_fail($$select * from public.match_referee_links$$, 'anon no lee la tabla de códigos');
select pg_temp.expect_eq((public.referee_match(current_setting('t.ref2'))->'match'->>'home_name'), 'Leones', 'con el código, la página ve el partido');
select pg_temp.expect_eq((select count(*) from jsonb_array_elements(public.referee_match(current_setting('t.ref2'))->'event_types') t where t->>'group_kind' = 'control')::int, 0, 'la página no ofrece los eventos de control como botones');
select pg_temp.expect_fail(format($$select public.referee_record_event(%L, gen_random_uuid(), current_setting('t.goal')::uuid, 1, 5, 0, 'home')$$, current_setting('t.ref2')), 'no se registra antes de iniciar');
select pg_temp.expect_fail(format($$select public.referee_change_state(%L, 'start')$$, current_setting('t.ref2')), 'el árbitro no inicia sin alineaciones completas');
reset role;

-- Se fuerza el partido «en vivo» (como superusuario, solo en esta prueba)
alter table public.matches disable trigger trg_matches_start_formation;
update public.matches set status = 'live', period = 1, period_started_at = now(), clock_running = true, started_at = now()
 where id = 'e0000000-0000-0000-0000-000000000009';
alter table public.matches enable trigger trg_matches_start_formation;

set role anon;
select set_config('t.cev', gen_random_uuid()::text, false) is not null;
select set_config('t.rev', public.referee_record_event(current_setting('t.ref2'), current_setting('t.cev')::uuid,
  current_setting('t.goal')::uuid, 1, 7, 0, 'home',
  'd0000001-0000-0000-0000-000000000002')::text, false) is not null;
select pg_temp.expect_eq(public.referee_record_event(current_setting('t.ref2'), current_setting('t.cev')::uuid,
  current_setting('t.goal')::uuid, 1, 7, 0, 'home',
  'd0000001-0000-0000-0000-000000000002')::text, current_setting('t.rev'), 'un reintento devuelve el mismo evento (no duplica)');
select pg_temp.expect_eq((public.referee_match(current_setting('t.ref2'))->'match'->>'home_score'), '1', 'el gol del árbitro suma al marcador');
select pg_temp.expect_eq((select e->>'player_name' from jsonb_array_elements(public.referee_match(current_setting('t.ref2'))->'events') e where e->>'id' = current_setting('t.rev')), 'Rival1 L.', 'la página muestra al menor como «Nombre I.»');
select pg_temp.expect_fail(format($$select public.referee_record_event(%L, gen_random_uuid(), current_setting('t.goal')::uuid, 1, 8, 0, 'home', 'd0000001-0000-0000-0000-000000000001')$$, current_setting('t.ref2')), 'no se registra un jugador de otro equipo');
select pg_temp.expect_fail(format($$select public.referee_record_event(%L, gen_random_uuid(), current_setting('t.mend')::uuid, 1, 8, 0, 'none')$$, current_setting('t.ref2')), 'el final no se registra como evento suelto');
select pg_temp.expect_fail(format($$select public.referee_record_event(%L, gen_random_uuid(), current_setting('t.pen')::uuid, 1, 8, 0, 'home')$$, current_setting('t.ref2')), 'un penal sin resultado se rechaza');
select pg_temp.expect_fail(format($$select public.referee_void_event(%L, %L, 'x')$$, current_setting('t.ref2'), current_setting('t.rev')), 'anular exige motivo');
select public.referee_void_event(current_setting('t.ref2'), current_setting('t.rev')::uuid, 'Gol mal anotado');
select pg_temp.expect_eq((public.referee_match(current_setting('t.ref2'))->'match'->>'home_score'), '0', 'al anular, el marcador se recalcula');
-- Asistencia desde la página del árbitro (Bloque B): un compañero sí, un jugador del otro equipo no
select set_config('t.rast', public.referee_record_event(current_setting('t.ref2'), gen_random_uuid(),
  current_setting('t.goal')::uuid, 1, 9, 0, 'home', 'd0000001-0000-0000-0000-000000000002', null,
  '{"own_goal":false,"assist_player_id":"d0000002-0000-0000-0000-000000000002"}'::jsonb)::text, false) is not null;
select pg_temp.expect_fail(format($$select public.referee_record_event(%L, gen_random_uuid(), current_setting('t.goal')::uuid, 1, 10, 0, 'home', 'd0000001-0000-0000-0000-000000000002', null, '{"assist_player_id":"d0000001-0000-0000-0000-000000000001"}'::jsonb)$$, current_setting('t.ref2')), 'la asistencia de un jugador del otro equipo se rechaza');
reset role;
select pg_temp.expect_eq((select payload->>'assist_player_id' from public.match_events where id = current_setting('t.rast')::uuid), 'd0000002-0000-0000-0000-000000000002', 'el gol del árbitro guarda la asistencia de un compañero');
select pg_temp.expect_eq((select count(*) from public.match_events where id = current_setting('t.rev')::uuid and status = 'voided')::int, 1, 'el evento anulado no se borra');
select pg_temp.expect_eq((select reason from public.match_event_revisions where event_id = current_setting('t.rev')::uuid), 'Árbitro: Gol mal anotado', 'la anulación guarda la versión anterior con el motivo');
select pg_temp.expect_eq((select count(*) from public.audit_log where action = 'referee_event' and entity_id = current_setting('t.rev')::uuid)::int, 1, 'el registro del árbitro queda en auditoría');

-- Entretiempo, segundo tiempo y final desde la página
set role anon;
select public.referee_change_state(current_setting('t.ref2'), 'halftime');
select pg_temp.expect_eq((public.referee_match(current_setting('t.ref2'))->'match'->>'status'), 'halftime', 'el árbitro marca el entretiempo');
select public.referee_change_state(current_setting('t.ref2'), 'second_half');
select public.referee_change_state(current_setting('t.ref2'), 'finish');
select pg_temp.expect_eq((public.referee_match(current_setting('t.ref2'))->'match'->>'status'), 'finished', 'el árbitro finaliza el partido y la página aún lo muestra');
select pg_temp.expect_fail(format($$select public.referee_record_event(%L, gen_random_uuid(), current_setting('t.goal')::uuid, 2, 40, 0, 'home')$$, current_setting('t.ref2')), 'con el partido finalizado ya no se registra');
reset role;
select pg_temp.expect_eq((select count(*) from public.match_events e join public.event_types t on t.id = e.event_type_id where e.match_id = 'e0000000-0000-0000-0000-000000000009' and t.code in ('first_half_end','second_half_start','match_end'))::int, 3, 'cada cambio de estado deja su evento en la cronología');

-- Vence solo 3 horas después del final
update public.matches set finished_at = now() - interval '4 hours' where id = 'e0000000-0000-0000-0000-000000000009';
set role anon;
select pg_temp.expect_fail(format($$select public.referee_match(%L)$$, current_setting('t.ref2')), 'el código vence 3 horas después del final');
reset role;
select pg_temp.as_user('a0000000-0000-0000-0000-000000000002');
select pg_temp.expect_fail($$select public.referee_link_get('e0000000-0000-0000-0000-000000000009')$$, 'no se genera QR de árbitro para un partido terminado');

-- (Desactivar el QR se prueba con el partido acordado, en la sección de la migración 017)
select pg_temp.as_su();
set role anon;
select pg_temp.expect_fail($$select public.referee_link_get('e0000000-0000-0000-0000-000000000009')$$, 'anon no genera códigos');
reset role;

-- El cambio de estado desde la app sigue funcionando igual (lo usa el DT)
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select pg_temp.expect_fail(format($$select public.change_match_state(%L, 'start')$$, current_setting('t.chm')), 'un seguidor sigue sin poder cambiar el estado');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_fail(format($$select public.change_match_state(%L, 'start')$$, current_setting('t.chm')), 'el DT sigue sin poder iniciar sin alineaciones');

-- =====================================================================
-- ALINEACIONES DE PARTIDOS ACORDADOS (migración 017).
-- Partido t.chm: Halcones (DT …003, local) vs Tigres (DT …007, visitante), 9 vs 9.
-- =====================================================================
select pg_temp.as_su();
select pg_temp.expect_eq((select lineup_flow from public.matches where id = current_setting('t.chm')::uuid), true, 'el partido aceptado por desafío entra al flujo de alineaciones');
-- Posición habitual de Halcones y plantel de Tigres (6 jugadores ficticios: no alcanzan para 9)
update public.team_players set position = case when jersey_number = 1 then 'POR' when jersey_number <= 3 then 'DEF' when jersey_number <= 6 then 'MED' else 'DEL' end
 where team_id = 'c0000000-0000-0000-0000-000000000001';
insert into public.players (id, first_name, last_name, birth_date, position)
select ('d10000' || lpad(i::text, 2, '0') || '-0000-0000-0000-000000000011')::uuid, 'Tigre' || i, 'Prueba' || i, date '2013-03-01', null from generate_series(1,6) i;
insert into public.team_players (team_id, player_id, jersey_number, position)
select 'c0000000-0000-0000-0000-000000000011', ('d10000' || lpad(i::text, 2, '0') || '-0000-0000-0000-000000000011')::uuid, i,
       case when i = 4 then 'POR' when i <= 2 then 'DEF' else 'MED' end from generate_series(1,6) i;
-- Un Tigre avisa que no asiste: el autocompletado no debe usarlo
insert into public.match_callups (match_id, team_id, player_id, status)
values (current_setting('t.chm')::uuid, 'c0000000-0000-0000-0000-000000000011', 'd1000006-0000-0000-0000-000000000011', 'declined'),
       (current_setting('t.chm')::uuid, 'c0000000-0000-0000-0000-000000000011', 'd1000001-0000-0000-0000-000000000011', 'confirmed');

-- Halcones: convoca a todos; 1-8 confirman, el 9 no asiste
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
insert into public.match_callups (match_id, team_id, player_id)
select current_setting('t.chm')::uuid, 'c0000000-0000-0000-0000-000000000001', player_id
  from public.team_players where team_id = 'c0000000-0000-0000-0000-000000000001' and status = 'active'
   and jersey_number between 1 and 9;
update public.match_callups set status = case when player_id = 'd0000009-0000-0000-0000-000000000001' then 'declined' else 'confirmed' end
 where match_id = current_setting('t.chm')::uuid and team_id = 'c0000000-0000-0000-0000-000000000001';
insert into public.match_lineup_players (match_id, team_side, player_id, is_starter, field_position)
select current_setting('t.chm')::uuid, 'home', tp.player_id, true, tp.position
  from public.team_players tp where tp.team_id = 'c0000000-0000-0000-0000-000000000001' and tp.jersey_number between 1 and 8;
select pg_temp.expect_fail(format($$select public.lineup_submit(%L, 'home')$$, current_setting('t.chm')), 'no se envía una alineación con titulares de menos');
select pg_temp.expect_fail(format($$select public.lineup_submit(%L, 'away')$$, current_setting('t.chm')), 'un DT no envía la alineación del rival');
select pg_temp.expect_fail(format($$insert into public.match_lineup_players (match_id, team_side, player_id) values (%L, 'away', 'd1000001-0000-0000-0000-000000000011')$$, current_setting('t.chm')), 'un DT no arma la alineación del rival');
select pg_temp.expect_fail(format($$update public.matches set scheduled_at = scheduled_at + interval '1 day' where id = %L$$, current_setting('t.chm')), 'la fecha acordada no la cambia un solo entrenador');

-- El hijo de la apoderada (dorsal 20) confirma y completa los 9
select pg_temp.as_su();
insert into public.match_callups (match_id, team_id, player_id, status)
values (current_setting('t.chm')::uuid, 'c0000000-0000-0000-0000-000000000001', current_setting('t.child')::uuid, 'confirmed');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
insert into public.match_lineup_players (match_id, team_side, player_id, is_starter, field_position)
values (current_setting('t.chm')::uuid, 'home', current_setting('t.child')::uuid, true, 'MED');
select public.lineup_submit(current_setting('t.chm')::uuid, 'home');
select pg_temp.expect_eq((select count(*) from public.match_lineup_submissions where match_id = current_setting('t.chm')::uuid and team_side = 'home')::int, 1, 'el DT envía su alineación completa');
-- Editar después de enviar obliga a reenviar
update public.match_lineup_players set field_position = 'DEF' where match_id = current_setting('t.chm')::uuid and player_id = current_setting('t.child')::uuid;
select pg_temp.expect_eq((select count(*) from public.match_lineup_submissions where match_id = current_setting('t.chm')::uuid and team_side = 'home')::int, 0, 'si edita después de enviar, debe volver a enviar');
select public.lineup_submit(current_setting('t.chm')::uuid, 'home');
select pg_temp.expect_eq((select (status->'sides'->0->>'submitted_at') is not null from (select public.lineup_status(current_setting('t.chm')::uuid) as status) s), true, 'el estado muestra la alineación enviada');

select pg_temp.as_su();
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'match_lineup_submitted' and user_id = 'a0000000-0000-0000-0000-000000000007' and data->>'match_id' = current_setting('t.chm'))::int >= 1, true, 'el entrenador rival sabe que ya enviaron la alineación');

-- Nadie ve la alineación ajena antes de la confirmación
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_eq((select count(*) from public.match_lineup_players where match_id = current_setting('t.chm')::uuid and team_side = 'home')::int, 0, 'el DT rival no ve la alineación local antes de tiempo');
select pg_temp.expect_eq((select count(*) from public.get_match_lineup(current_setting('t.chm')::uuid) where team_side = 'home')::int, 0, 'la función de alineación tampoco la muestra antes de tiempo');
select pg_temp.expect_eq((select (s->'sides'->0->>'can_edit')::boolean from (select public.lineup_status(current_setting('t.chm')::uuid) s) x), false, 'el DT visitante no puede editar el lado local');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select pg_temp.expect_eq((select count(*) from public.my_matches() where match_id = current_setting('t.chm')::uuid)::int, 0, 'un seguidor no ve el partido hasta que se confirman las alineaciones');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_fail(format($$select public.referee_link_get(%L)$$, current_setting('t.chm')), 'el QR del árbitro espera la confirmación de las alineaciones');

-- Llega la hora límite (como superusuario se adelanta el partido a 30 minutos)
select pg_temp.as_su();
update public.matches set scheduled_at = now() + interval '30 minutes' where id = current_setting('t.chm')::uuid;
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_fail(format($$update public.match_lineup_players set field_position = 'DEL' where match_id = %L and player_id = %L$$, current_setting('t.chm'), current_setting('t.child')), 'pasado el plazo no se edita la alineación');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_fail(format($$select public.lineup_submit(%L, 'away')$$, current_setting('t.chm')), 'pasado el plazo no se envía la alineación');

-- La tarea programada cierra y confirma
select pg_temp.as_su();
select pg_temp.expect_eq(public._lineups_lock_due(), 1, 'la tarea programada confirma el partido que llegó a su hora');
select pg_temp.expect_eq(public._lineups_lock_due(), 0, 'una segunda pasada no vuelve a confirmar');
select pg_temp.expect_eq((select lineups_confirmed_at is not null from public.matches where id = current_setting('t.chm')::uuid), true, 'el partido queda con alineaciones confirmadas');
select pg_temp.expect_eq((select count(*) from public.match_lineup_players where match_id = current_setting('t.chm')::uuid and team_side = 'home' and auto_filled)::int, 0, 'la alineación enviada no se toca');
select pg_temp.expect_eq((select count(*) from public.match_lineup_players where match_id = current_setting('t.chm')::uuid and team_side = 'away' and is_starter)::int, 5, 'el lado sin alineación se autocompleta con los disponibles');
select pg_temp.expect_eq((select count(*) from public.match_lineup_players where match_id = current_setting('t.chm')::uuid and team_side = 'away' and is_starter and field_position = 'POR')::int, 1, 'el autocompletado pone exactamente 1 arquero');
select pg_temp.expect_eq((select player_id from public.match_lineup_players where match_id = current_setting('t.chm')::uuid and team_side = 'away' and field_position = 'POR'), 'd1000004-0000-0000-0000-000000000011'::uuid, 'al arco va quien juega de arquero habitualmente');
select pg_temp.expect_eq((select count(*) from public.match_lineup_players where match_id = current_setting('t.chm')::uuid and player_id = 'd1000006-0000-0000-0000-000000000011')::int, 0, 'quien avisó que no asiste no se alinea');
select pg_temp.expect_eq((select count(*) from public.match_lineup_players where match_id = current_setting('t.chm')::uuid and player_id = 'd0000009-0000-0000-0000-000000000001')::int, 0, 'tampoco en el equipo que sí envió');
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'match_lineup_autofilled' and user_id = 'a0000000-0000-0000-0000-000000000007' and body like '%faltan 4 titulares%')::int, 1, 'el DT del lado incompleto recibe el aviso de cuántos faltan');
select pg_temp.expect_eq((select count(distinct user_id) from public.notifications where kind = 'match_lineups' and data->>'match_id' = current_setting('t.chm')
                          and user_id in ('a0000000-0000-0000-0000-000000000003','a0000000-0000-0000-0000-000000000007',
                                          'a0000000-0000-0000-0000-000000000005','a0000000-0000-0000-0000-000000000006'))::int, 4,
  'avisan a los dos DT, a la apoderada del alineado y al seguidor');
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'match_lineups' and data->>'match_id' = current_setting('t.chm') and user_id = 'a0000000-0000-0000-0000-000000000005')::int, 1, 'cada persona recibe un solo aviso');

-- Después de confirmar
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_eq((select count(*) from public.get_match_lineup(current_setting('t.chm')::uuid) where team_side = 'home')::int, 9, 'con la confirmación, el rival ve la alineación local');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select pg_temp.expect_eq((select by_follow from public.my_matches() where match_id = current_setting('t.chm')::uuid), true, 'el seguidor ve el partido como próximo');
select pg_temp.expect_eq(public.toggle_match_favorite(current_setting('t.chm')::uuid), true, 'el seguidor puede marcarlo como favorito antes de empezar');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_fail(format($$delete from public.match_lineup_players where match_id = %L and team_side = 'home'$$, current_setting('t.chm')), 'confirmadas, las alineaciones ya no se cambian');
select pg_temp.expect_fail(format($$select public.change_match_state(%L, 'start')$$, current_setting('t.chm')), 'no inicia con el visitante incompleto');

-- QR del árbitro con alineaciones confirmadas; desactivarlo lo invalida
select set_config('t.ref3', public.referee_link_get(current_setting('t.chm')::uuid), false) is not null;
select pg_temp.expect_eq(current_setting('t.ref3') ~ '^[0-9a-f]{64}$', true, 'con las alineaciones confirmadas se genera el QR del árbitro');
select public.referee_link_revoke(current_setting('t.chm')::uuid);
select pg_temp.as_su();
set role anon;
select pg_temp.expect_fail(format($$select public.referee_match(%L)$$, current_setting('t.ref3')), 'un código desactivado por el DT deja de servir');
reset role;

-- Un partido acordado no se inicia sin confirmar (aunque se intente directo como superusuario)
insert into public.matches (id, home_team_id, away_team_id, format_players, half_minutes, scheduled_at, lineup_flow)
values ('e0000000-0000-0000-0000-000000000017', 'c0000000-0000-0000-0000-000000000001', 'c0000000-0000-0000-0000-000000000011', 7, 25, now() + interval '3 days', true);
select pg_temp.expect_fail($$update public.matches set status = 'live' where id = 'e0000000-0000-0000-0000-000000000017'$$, 'un partido acordado no inicia sin alineaciones confirmadas');
select pg_temp.expect_eq(public._lineups_lock('e0000000-0000-0000-0000-000000000017'), false, 'no se confirma antes de la hora límite');
set role anon;
select pg_temp.expect_fail($$select public.lineup_status('e0000000-0000-0000-0000-000000000017')$$, 'anon no consulta alineaciones');
reset role;

-- =====================================================================
-- ALINEACIÓN EN LA CANCHA (migración 018).
-- Partido e…018 sin flujo de desafío: Halcones (DT …003) vs Leones (sin DT, misma academia), fútbol 7.
-- =====================================================================
select pg_temp.as_su();
insert into public.matches (id, home_team_id, away_team_id, format_players, half_minutes, scheduled_at)
values ('e0000000-0000-0000-0000-000000000018', 'c0000000-0000-0000-0000-000000000001', 'c0000000-0000-0000-0000-000000000002', 7, 25, now() + interval '2 days');
-- Confirman los dorsales 1 a 8 de Halcones (el 9 no está convocado)
insert into public.match_callups (match_id, team_id, player_id, status)
select 'e0000000-0000-0000-0000-000000000018', 'c0000000-0000-0000-0000-000000000001', player_id, 'confirmed'
  from public.team_players where team_id = 'c0000000-0000-0000-0000-000000000001' and status = 'active' and jersey_number between 1 and 8;
-- Alineación válida: 7 titulares con su lugar en la cancha y 1 suplente sin lugar
select set_config('t.l18', (
  select jsonb_agg(jsonb_build_object(
           'player_id', tp.player_id, 'is_starter', tp.jersey_number <= 7, 'jersey_number', tp.jersey_number,
           'field_position', case when tp.jersey_number = 1 then 'POR' when tp.jersey_number <= 3 then 'DEF' when tp.jersey_number <= 6 then 'MED' else 'DEL' end,
           'slot_x', case when tp.jersey_number <= 7 then 0.5 end,
           'slot_y', case when tp.jersey_number <= 7 then tp.jersey_number / 10.0 end))::text
    from public.team_players tp where tp.team_id = 'c0000000-0000-0000-0000-000000000001' and tp.jersey_number between 1 and 8), false) is not null;
-- Variantes inválidas de la misma alineación
select set_config('t.l18_subxy', (select jsonb_agg(case when (x->>'is_starter')::boolean then x else x || '{"slot_x":0.5,"slot_y":0.5}' end)::text
  from jsonb_array_elements(current_setting('t.l18')::jsonb) x), false) is not null;
select set_config('t.l18_out', (select jsonb_agg(case when x->>'field_position' = 'DEL' then x || '{"slot_y":1.5}' else x end)::text
  from jsonb_array_elements(current_setting('t.l18')::jsonb) x), false) is not null;
select set_config('t.l18_nine', (select (current_setting('t.l18')::jsonb || jsonb_build_array(jsonb_build_object(
  'player_id', tp.player_id, 'is_starter', false, 'jersey_number', 9)))::text
  from public.team_players tp where tp.team_id = 'c0000000-0000-0000-0000-000000000001' and tp.jersey_number = 9), false) is not null;

select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select public.lineup_save('e0000000-0000-0000-0000-000000000018', 'home', '2-3-1', current_setting('t.l18')::jsonb);
select pg_temp.expect_eq((select count(*) from public.get_match_lineup_pitch('e0000000-0000-0000-0000-000000000018') where team_side = 'home')::int, 8, 'el DT guarda su alineación en una sola operación (018)');
select pg_temp.expect_eq((select count(*) from public.get_match_lineup_pitch('e0000000-0000-0000-0000-000000000018') where team_side = 'home' and is_starter and slot_x = 0.5)::int, 7, 'cada titular guarda su lugar en la cancha');
select pg_temp.expect_eq((select count(*) from public.get_match_lineup_pitch('e0000000-0000-0000-0000-000000000018') where team_side = 'home' and not is_starter and slot_x is null)::int, 1, 'el suplente no tiene lugar en la cancha');
select pg_temp.expect_eq((select formation from public.match_lineup_formations where match_id = 'e0000000-0000-0000-0000-000000000018' and team_side = 'home'), '2-3-1', 'se guarda el nombre de la formación');
select pg_temp.expect_fail($$select public.lineup_save('e0000000-0000-0000-0000-000000000018', 'home', '4-4-2', current_setting('t.l18')::jsonb)$$, 'una formación de fútbol 11 no sirve para fútbol 7');
select pg_temp.expect_fail($$select public.lineup_save('e0000000-0000-0000-0000-000000000018', 'home', '2-3-1', current_setting('t.l18_subxy')::jsonb)$$, 'un suplente no ocupa lugar en la cancha');
select pg_temp.expect_fail($$select public.lineup_save('e0000000-0000-0000-0000-000000000018', 'home', '2-3-1', current_setting('t.l18_out')::jsonb)$$, 'un lugar fuera de la cancha se rechaza');
select pg_temp.expect_fail($$select public.lineup_save('e0000000-0000-0000-0000-000000000018', 'home', '2-3-1', current_setting('t.l18_nine')::jsonb)$$, 'tampoco se alinea por función a un no confirmado');
select pg_temp.expect_eq((select count(*) from public.match_lineup_players where match_id = 'e0000000-0000-0000-0000-000000000018' and team_side = 'home')::int, 8, 'si el guardado falla, la alineación anterior queda intacta');
select pg_temp.as_su();
select pg_temp.expect_eq((select count(*) from public.audit_log where action = 'match_lineup_saved' and entity_id = 'e0000000-0000-0000-0000-000000000018')::int, 1, 'guardar la alineación queda en audit_log');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
-- Partido acordado ya confirmado: tampoco por la función nueva
select pg_temp.expect_fail(format($$select public.lineup_save(%L, 'home', '3-3-2', '[]'::jsonb)$$, current_setting('t.chm')), 'confirmadas, la función tampoco cambia la alineación');
-- Otro entrenador no arma la alineación ajena
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_fail($$select public.lineup_save('e0000000-0000-0000-0000-000000000018', 'home', '2-3-1', current_setting('t.l18')::jsonb)$$, 'un DT ajeno no guarda la alineación de otro equipo');
select pg_temp.expect_eq((select count(*) from public.match_lineup_formations where match_id = 'e0000000-0000-0000-0000-000000000018')::int, 0, 'quien no ve el partido tampoco ve su formación');

-- Formaciones propias del entrenador
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select set_config('t.cf', public.coach_formation_save(7, 'Lateral adelantado', '2-3-1',
  '[{"pos":"POR","x":0.5,"y":0.06},{"pos":"DEF","x":0.3,"y":0.25},{"pos":"DEF","x":0.8,"y":0.45},
    {"pos":"MED","x":0.2,"y":0.55},{"pos":"MED","x":0.5,"y":0.5},{"pos":"MED","x":0.8,"y":0.6},{"pos":"DEL","x":0.5,"y":0.85}]'::jsonb)::text, false) is not null;
select pg_temp.expect_eq((select count(*) from public.coach_formations where owner_id = auth.uid() and archived_at is null)::int, 1, 'el DT guarda una formación propia');
select pg_temp.expect_fail($$select public.coach_formation_save(7, 'lateral ADELANTADO', '2-3-1', (select slots from public.coach_formations limit 1))$$, 'no se repite el nombre de una formación propia');
select pg_temp.expect_fail($$select public.coach_formation_save(7, 'Dos arqueros', '2-3-1', '[{"pos":"POR","x":0.5,"y":0.1},{"pos":"POR","x":0.2,"y":0.2},{"pos":"DEF","x":0.3,"y":0.3},{"pos":"DEF","x":0.6,"y":0.3},{"pos":"MED","x":0.5,"y":0.5},{"pos":"MED","x":0.2,"y":0.5},{"pos":"DEL","x":0.5,"y":0.8}]'::jsonb)$$, 'una formación propia lleva exactamente 1 arquero');
select pg_temp.expect_fail($$select public.coach_formation_save(7, 'Corta', '2-3-1', '[{"pos":"POR","x":0.5,"y":0.1}]'::jsonb)$$, 'una formación propia tiene tantos lugares como jugadores');
select pg_temp.expect_fail($$insert into public.coach_formations (owner_id, format_players, name, base_formation, slots) values (auth.uid(), 7, 'x', '2-3-1', '[]')$$, 'las formaciones propias solo se escriben por función');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_eq((select count(*) from public.coach_formations)::int, 0, 'otro entrenador no ve las formaciones ajenas');
select pg_temp.expect_fail(format($$select public.coach_formation_archive(%L)$$, current_setting('t.cf')), 'otro entrenador no archiva formaciones ajenas');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select pg_temp.expect_fail($$select public.coach_formation_save(7, 'Hincha', '2-3-1', '[]'::jsonb)$$, 'quien no es entrenador no guarda formaciones');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select public.coach_formation_archive(current_setting('t.cf')::uuid, 'Ya no la uso');
select pg_temp.expect_eq((select archived_at is not null from public.coach_formations where id = current_setting('t.cf')::uuid), true, 'archivar no borra: queda guardada con fecha');

-- Foto en la alineación: un jugador menor con cuenta y foto (se fuerza como superusuario)
select pg_temp.as_su();
insert into auth.users (id, email, raw_user_meta_data) values
 ('a0000000-0000-0000-0000-000000000008', 'teen@t.pe', '{"full_name":"Tomas Adolescente","birth_date":"2012-06-01"}');
alter table public.profiles disable trigger trg_profiles_avatar_check;
update public.profiles set avatar_path = 'a0000000-0000-0000-0000-000000000008/foto.jpg' where id = 'a0000000-0000-0000-0000-000000000008';
alter table public.profiles enable trigger trg_profiles_avatar_check;
update public.players set user_id = 'a0000000-0000-0000-0000-000000000008' where id = 'd0000002-0000-0000-0000-000000000001';
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select pg_temp.expect_eq((select count(*) from public.get_match_lineup_pitch(current_setting('t.chm')::uuid) where player_id = 'd0000002-0000-0000-0000-000000000001' and photo_path is null)::int, 1, 'un seguidor no recibe la foto de un menor');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq((select photo_path from public.get_match_lineup_pitch(current_setting('t.chm')::uuid) where player_id = 'd0000002-0000-0000-0000-000000000001'), 'a0000000-0000-0000-0000-000000000008/foto.jpg', 'su entrenador sí ve la foto');
select pg_temp.expect_eq((select count(*) from public.get_roster_photos('c0000000-0000-0000-0000-000000000001'))::int, 1, 'el editor del DT recibe las fotos de su plantel');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select pg_temp.expect_eq((select count(*) from public.get_roster_photos('c0000000-0000-0000-0000-000000000001'))::int, 0, 'un seguidor no recibe las fotos del plantel');
select pg_temp.as_su();
set role anon;
select pg_temp.expect_fail($$select public.lineup_save('e0000000-0000-0000-0000-000000000018', 'home', '2-3-1', '[]'::jsonb)$$, 'anon no guarda alineaciones');
select pg_temp.expect_fail($$select public.coach_formation_save(7, 'x', '2-3-1', '[]'::jsonb)$$, 'anon no guarda formaciones');
reset role;

-- =====================================================================
-- EQUIPOS FAVORITOS Y APODERADOS EN EL PLANTEL (migración 019)
-- =====================================================================
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select pg_temp.expect_eq(public.toggle_team_favorite('c0000000-0000-0000-0000-000000000001'), true, 'el seguidor marca un equipo como favorito (019)');
select pg_temp.expect_eq((select count(*) from public.team_favorites)::int, 1, 've su equipo favorito');
select pg_temp.expect_fail($$select public.toggle_team_favorite(gen_random_uuid())$$, 'no se marca un equipo inexistente');
select pg_temp.expect_fail($$insert into public.team_favorites (user_id, team_id) values (auth.uid(), 'c0000000-0000-0000-0000-000000000002')$$, 'los favoritos solo se escriben por función');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_eq((select count(*) from public.team_favorites)::int, 0, 'nadie ve los favoritos ajenos');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select pg_temp.expect_eq(public.toggle_team_favorite('c0000000-0000-0000-0000-000000000001'), false, 'tocar otra vez lo quita de favoritos');

-- Apoderados: el DT de Halcones ve quién es el apoderado de cada menor; nadie más
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq((select guardian_names from public.team_guardians('c0000000-0000-0000-0000-000000000001') where player_id = current_setting('t.child')::uuid),
                         'Paola Apoderada', 'el DT ve al apoderado del menor');
select pg_temp.expect_eq((select count(*) from public.team_guardians('c0000000-0000-0000-0000-000000000001') where guardian_names is null)::int > 0, true,
                         'los menores sin apoderado aprobado aparecen sin nombre');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select pg_temp.expect_eq((select count(*) from public.team_guardians('c0000000-0000-0000-0000-000000000001'))::int, 0, 'un seguidor no ve a los apoderados');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_eq((select count(*) from public.team_guardians('c0000000-0000-0000-0000-000000000001'))::int, 0, 'otro DT tampoco');
select pg_temp.as_su();
set role anon;
select pg_temp.expect_fail($$select public.toggle_team_favorite('c0000000-0000-0000-0000-000000000001')$$, 'anon no marca favoritos');
select pg_temp.expect_fail($$select * from public.team_guardians('c0000000-0000-0000-0000-000000000001')$$, 'anon no ve apoderados');
reset role;

-- =====================================================================
-- PARTIDO PROPUESTO POR EL ADMINISTRADOR (migración 021). Reemplaza al camino directo:
-- el admin (…002) propone Halcones (DT …003) vs Leones (sin DT: por ese lado decide el admin).
-- =====================================================================
select pg_temp.as_user('a0000000-0000-0000-0000-000000000002');
select set_config('t.ch21', public.challenge_create('c0000000-0000-0000-0000-000000000001','c0000000-0000-0000-0000-000000000002', 7, 25, now() + interval '10 days', 'Cancha 21', 'followers')::text, false) is not null;
select pg_temp.expect_eq((select proposed_by_admin and not home_accepted and away_accepted and status = 'pending' from public.my_challenges() where id = current_setting('t.ch21')::uuid), true, 'la propuesta del admin espera al DT del equipo local (021)');
select pg_temp.expect_fail(format($$select public.challenge_respond(%L, true)$$, current_setting('t.ch21')), 'el admin no acepta en lugar del DT (021)');
select pg_temp.as_su();
select pg_temp.expect_eq((select count(*) from public.matches where venue = 'Cancha 21')::int, 0, 'sin la aceptación del DT todavía no hay partido (021)');
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'match_challenge' and user_id = 'a0000000-0000-0000-0000-000000000003' and data->>'challenge_id' = current_setting('t.ch21'))::int, 1, 'el DT recibe la propuesta de su academia (021)');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select set_config('t.m21', public.challenge_respond(current_setting('t.ch21')::uuid, true)::text, false) is not null;
select pg_temp.as_su();
select pg_temp.expect_eq((select created_by::text || '|' || lineup_flow from public.matches where id = current_setting('t.m21')::uuid), 'a0000000-0000-0000-0000-000000000002|true', 'al aceptar el DT se crea el partido, a nombre del admin (021)');

-- =====================================================================
-- FOTO DE EQUIPO Y DE CLUB (migración 030).
-- Super = …001, ADM = …002, DT de Halcones = …003, seguidor = …006.
-- =====================================================================
-- DT de Halcones: sí en su equipo, no en otro
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq(public.can_edit_team_photo('c0000000-0000-0000-0000-000000000001'), true, 'el DT puede cambiar la foto de su equipo (030)');
select pg_temp.expect_eq(public.can_edit_team_photo('c0000000-0000-0000-0000-000000000002'), false, 'el DT no puede cambiar la foto de otro equipo');
insert into storage.objects (bucket_id, name) values ('academy-logos', 'teams/c0000000-0000-0000-0000-000000000001/photo-1.jpg');
select pg_temp.expect_fail($$insert into storage.objects (bucket_id, name) values ('academy-logos', 'teams/c0000000-0000-0000-0000-000000000002/photo-1.jpg')$$, 'el DT no sube fotos a la carpeta de otro equipo');
select pg_temp.expect_fail($$insert into storage.objects (bucket_id, name) values ('academy-logos', 'teams/no-es-un-id/photo-1.jpg')$$, 'carpeta de equipo inválida rechazada');
select pg_temp.expect_fail($$insert into storage.objects (bucket_id, name) values ('academy-logos', 'teams/photo-1.jpg')$$, 'archivo suelto en teams rechazado');
select public.team_set_photo('c0000000-0000-0000-0000-000000000001', 'teams/c0000000-0000-0000-0000-000000000001/photo-1.jpg');
select pg_temp.expect_eq((select crest_path from public.teams where id = 'c0000000-0000-0000-0000-000000000001'), 'teams/c0000000-0000-0000-0000-000000000001/photo-1.jpg', 'el equipo muestra su foto propia');
select pg_temp.expect_fail($$select public.team_set_photo('c0000000-0000-0000-0000-000000000002', null)$$, 'el DT no quita la foto de otro equipo');
select pg_temp.expect_fail($$select public.team_set_photo('c0000000-0000-0000-0000-000000000001', 'teams/c0000000-0000-0000-0000-000000000002/photo-1.jpg')$$, 'la foto debe estar en la carpeta del propio equipo');
with u as (update public.teams set photo_path = null where id = 'c0000000-0000-0000-0000-000000000001' returning 1)
select pg_temp.expect_eq((select count(*) from u)::int, 0, 'el DT no edita la tabla teams directo');
-- ADM de la academia: cualquier equipo de su club
select pg_temp.as_user('a0000000-0000-0000-0000-000000000002');
insert into storage.objects (bucket_id, name) values ('academy-logos', 'teams/c0000000-0000-0000-0000-000000000002/photo-2.jpg');
select public.team_set_photo('c0000000-0000-0000-0000-000000000002', 'teams/c0000000-0000-0000-0000-000000000002/photo-2.jpg');
select pg_temp.expect_eq((select crest_path from public.teams where id = 'c0000000-0000-0000-0000-000000000002'), 'teams/c0000000-0000-0000-0000-000000000002/photo-2.jpg', 'el admin pone foto a un equipo de su club');
select pg_temp.expect_fail($$update public.teams set photo_path = 'x/otra.jpg' where id = 'c0000000-0000-0000-0000-000000000002'$$, 'ni el admin usa una ruta ajena con un UPDATE directo');
-- Foto del club: no pisa las fotos propias; al quitar la propia se vuelve a la del club
update public.academies set crest_path = 'b0000000-0000-0000-0000-000000000001/logo.jpg' where id = 'b0000000-0000-0000-0000-000000000001';
select pg_temp.expect_eq((select crest_path from public.teams where id = 'c0000000-0000-0000-0000-000000000002'), 'teams/c0000000-0000-0000-0000-000000000002/photo-2.jpg', 'la foto del club no pisa la del equipo');
select public.team_set_photo('c0000000-0000-0000-0000-000000000002', null);
select pg_temp.expect_eq((select crest_path from public.teams where id = 'c0000000-0000-0000-0000-000000000002'), 'b0000000-0000-0000-0000-000000000001/logo.jpg', 'sin foto propia, el equipo muestra la del club');
-- Superadmin: no cambia ninguna de las dos
select pg_temp.as_user('a0000000-0000-0000-0000-000000000001');
select pg_temp.expect_fail($$insert into storage.objects (bucket_id, name) values ('academy-logos', 'b0000000-0000-0000-0000-000000000001/super.jpg')$$, 'el superadmin no sube la foto del club');
select pg_temp.expect_fail($$update public.academies set crest_path = null where id = 'b0000000-0000-0000-0000-000000000001'$$, 'el superadmin no quita la foto del club');
select pg_temp.expect_fail($$insert into storage.objects (bucket_id, name) values ('academy-logos', 'teams/c0000000-0000-0000-0000-000000000001/super.jpg')$$, 'el superadmin no sube la foto de un equipo');
select pg_temp.expect_fail($$update public.teams set photo_path = null where id = 'c0000000-0000-0000-0000-000000000001'$$, 'el superadmin no quita la foto de un equipo');
-- Un seguidor tampoco
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select pg_temp.expect_fail($$insert into storage.objects (bucket_id, name) values ('academy-logos', 'teams/c0000000-0000-0000-0000-000000000001/fan.jpg')$$, 'un seguidor no sube la foto de un equipo');
select pg_temp.expect_fail($$select public.team_set_photo('c0000000-0000-0000-0000-000000000001', null)$$, 'un seguidor no quita la foto de un equipo');
select pg_temp.as_su();
select pg_temp.expect_eq((select count(*) from public.audit_log where action = 'team_photo_changed')::int, 3, 'cada cambio de foto de equipo queda en la auditoría');
set role anon;
select pg_temp.expect_fail($$select public.team_set_photo('c0000000-0000-0000-0000-000000000001', null)$$, 'anon no cambia fotos');
reset role;

-- =====================================================================
-- PUBLICACIONES LIBRES Y PERFILES (migraciones 031 y 032).
-- ADM = …002, DT de Halcones = …003, apoderada de Halcones = …005, seguidor = …006, extraño = …007.
-- =====================================================================
delete from public.follows where user_id in ('a0000000-0000-0000-0000-000000000006', 'a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_eq((select count(*) from public.posts where kind = 'summary' and id = match_id)::int > 0, true, 'los resúmenes aprobados tienen su publicación (031)');

-- Quién publica
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select pg_temp.expect_eq(public.can_publish_posts(), false, 'un seguidor no puede publicar (031)');
select pg_temp.expect_fail($$select public.post_create(gen_random_uuid(), 'b0000000-0000-0000-0000-000000000001', null, 'public', 'Hola')$$, 'un seguidor no publica en nombre de un club');
select pg_temp.expect_fail($$insert into storage.objects (bucket_id, name) values ('post-media', 'a0000000-0000-0000-0000-000000000006/x/0.jpg')$$, 'un seguidor no sube archivos de publicaciones');
select pg_temp.expect_fail($$insert into public.posts (kind, author_id, academy_id, body) values ('text', auth.uid(), 'b0000000-0000-0000-0000-000000000001', 'x')$$, 'nadie escribe directo en posts');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_eq(public.can_publish_posts(), false, 'una apoderada no puede publicar');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000001');
select pg_temp.expect_fail($$select public.post_create(gen_random_uuid(), 'b0000000-0000-0000-0000-000000000001', null, 'public', 'Hola')$$, 'el superadmin no publica en nombre de un club');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq(public.can_publish_posts(), true, 'el DT puede publicar');
select pg_temp.expect_fail($$select public.post_create(gen_random_uuid(), 'b0000000-0000-0000-0000-000000000001', null, 'public', '   ')$$, 'una publicación vacía se rechaza');
select pg_temp.expect_fail($$select public.post_create(gen_random_uuid(), 'b0000000-0000-0000-0000-000000000001', null, 'team', 'Hola')$$, 'para el equipo hay que elegir cuál');
select pg_temp.expect_fail($$select public.post_create(gen_random_uuid(), 'b0000000-0000-0000-0000-000000000001', 'c0000000-0000-0000-0000-000000000002', 'team', 'Hola')$$, 'el DT no publica para un equipo ajeno');
select pg_temp.expect_fail($$select public.post_create(gen_random_uuid(), 'b0000000-0000-0000-0000-000000000001', null, 'amigos', 'Hola')$$, 'audiencia inventada rechazada');
select pg_temp.expect_fail($$select public.post_create(gen_random_uuid(), 'b0000000-0000-0000-0000-000000000001', null, 'public', 'Son unos idiotas')$$, 'texto ofensivo rechazado');
select pg_temp.expect_fail($$select public.post_create(gen_random_uuid(), 'b0000000-0000-0000-0000-000000000001', null, 'public', repeat('a', 2201))$$, 'texto muy largo rechazado');

-- Archivos: en mi carpeta, subidos de verdad y con autorización declarada
insert into storage.objects (bucket_id, name) values
 ('post-media', 'a0000000-0000-0000-0000-000000000003/f0000000-0000-0000-0000-000000000001/0.jpg'),
 ('post-media', 'a0000000-0000-0000-0000-000000000003/f0000000-0000-0000-0000-000000000002/0.mp4'),
 ('post-media', 'a0000000-0000-0000-0000-000000000003/f0000000-0000-0000-0000-000000000002/0-thumb.jpg'),
 ('post-media', 'a0000000-0000-0000-0000-000000000003/f0000000-0000-0000-0000-000000000009/suelto.jpg');
select pg_temp.expect_fail($$insert into storage.objects (bucket_id, name) values ('post-media', 'a0000000-0000-0000-0000-000000000002/x/0.jpg')$$, 'no se sube a la carpeta de otra persona');
select pg_temp.expect_fail($$select public.post_create('f0000000-0000-0000-0000-000000000001', 'b0000000-0000-0000-0000-000000000001', 'c0000000-0000-0000-0000-000000000001', 'team', 'Entrenamiento', '[{"kind":"image","path":"a0000000-0000-0000-0000-000000000003/f0000000-0000-0000-0000-000000000001/0.jpg"}]')$$, 'sin autorización declarada no se publican fotos');
select pg_temp.expect_fail($$select public.post_create('f0000000-0000-0000-0000-000000000001', 'b0000000-0000-0000-0000-000000000001', null, 'public', 'x', '[{"kind":"image","path":"a0000000-0000-0000-0000-000000000003/f0000000-0000-0000-0000-000000000001/no-existe.jpg"}]', true, true)$$, 'no se publica un archivo que no se subió');
select pg_temp.expect_fail($$select public.post_create('f0000000-0000-0000-0000-000000000001', 'b0000000-0000-0000-0000-000000000001', null, 'public', 'x', '[{"kind":"image","path":"a0000000-0000-0000-0000-000000000002/f0000000-0000-0000-0000-000000000001/0.jpg"}]', true, true)$$, 'no se publica un archivo ajeno');
select pg_temp.expect_fail($$select public.post_create('f0000000-0000-0000-0000-000000000002', 'b0000000-0000-0000-0000-000000000001', null, 'public', 'x', '[{"kind":"video","path":"a0000000-0000-0000-0000-000000000003/f0000000-0000-0000-0000-000000000002/0.mp4"},{"kind":"image","path":"a0000000-0000-0000-0000-000000000003/f0000000-0000-0000-0000-000000000002/0-thumb.jpg"}]', true, true)$$, 'un video va solo, sin fotos');
select public.post_create('f0000000-0000-0000-0000-000000000001', 'b0000000-0000-0000-0000-000000000001', 'c0000000-0000-0000-0000-000000000001', 'team', 'Solo para el equipo', '[{"kind":"image","path":"a0000000-0000-0000-0000-000000000003/f0000000-0000-0000-0000-000000000001/0.jpg","width":1080,"height":1350}]', true, true) is not null;
select public.post_create('f0000000-0000-0000-0000-000000000002', 'b0000000-0000-0000-0000-000000000001', null, 'followers', 'Para seguidores', '[{"kind":"video","path":"a0000000-0000-0000-0000-000000000003/f0000000-0000-0000-0000-000000000002/0.mp4","thumb":"a0000000-0000-0000-0000-000000000003/f0000000-0000-0000-0000-000000000002/0-thumb.jpg","duration_ms":12000}]', true, true) is not null;
select public.post_create('f0000000-0000-0000-0000-000000000003', 'b0000000-0000-0000-0000-000000000001', null, 'academy', 'Solo para el club') is not null;
select pg_temp.expect_fail($$select public.post_create(gen_random_uuid(), 'b0000000-0000-0000-0000-000000000001', null, 'public', 'cuarta en un minuto')$$, 'anti-spam: máximo 3 publicaciones por minuto');
with d as (delete from storage.objects where bucket_id = 'post-media' and name like '%/0.jpg' returning 1)
select pg_temp.expect_eq((select count(*) from d)::int, 0, 'un archivo ya publicado no se borra');
with d as (delete from storage.objects where bucket_id = 'post-media' and name like '%/suelto.jpg' returning 1)
select pg_temp.expect_eq((select count(*) from d)::int, 1, 'una subida que no se publicó sí se limpia');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000002');
select public.post_create('f0000000-0000-0000-0000-000000000004', 'b0000000-0000-0000-0000-000000000001', null, 'public', 'Para todos') is not null;

-- Quién ve qué
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_eq((select string_agg(right(post_id::text, 1), '' order by post_id) from public.get_posts('home', null, null, 60) where kind <> 'summary'), '1234', 'la apoderada del equipo ve las cuatro');
select pg_temp.expect_eq((select count(*) from storage.objects where bucket_id = 'post-media')::int, 3, 'y puede abrir sus archivos');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select pg_temp.expect_eq((select string_agg(right(post_id::text, 1), '' order by post_id) from public.get_posts('home', null, null, 60) where kind <> 'summary'), '4', 'quien no sigue al club solo ve lo público');
select pg_temp.expect_eq((select count(*) from storage.objects where bucket_id = 'post-media')::int, 0, 'y no abre archivos que no puede ver');
select pg_temp.expect_eq((select count(*) from public.posts where kind <> 'summary')::int, 1, 'la lectura directa (Realtime) respeta la audiencia');
select pg_temp.expect_fail($$select public.toggle_post_save('f0000000-0000-0000-0000-000000000001')$$, 'no se guarda lo que no se puede ver');
select pg_temp.expect_fail($$select public.add_post_comment('f0000000-0000-0000-0000-000000000002', 'Hola')$$, 'no se comenta lo que no se puede ver');
select pg_temp.expect_eq((public.toggle_follow('user', 'a0000000-0000-0000-0000-000000000003')->>'following')::boolean, true, 'se puede seguir a un entrenador');
select pg_temp.expect_eq((select string_agg(right(post_id::text, 1), '' order by post_id) from public.get_posts('home', null, null, 60) where kind <> 'summary'), '24', 'al seguirlo ve sus publicaciones para seguidores, no las del club');
select pg_temp.expect_eq((select string_agg(right(post_id::text, 1), '' order by post_id) from public.get_posts('following', null, null, 60) where kind <> 'summary'), '2', '«Siguiendo» solo trae a quienes sigue');
select pg_temp.expect_eq((select count(*) from storage.objects where bucket_id = 'post-media')::int, 2, 'y abre solo el video y su portada');
select pg_temp.expect_fail($$select public.toggle_follow('user', 'a0000000-0000-0000-0000-000000000006')$$, 'nadie se sigue a sí mismo');
select pg_temp.expect_fail($$select public.toggle_follow('user', 'a0000000-0000-0000-0000-000000000005')$$, 'no se sigue a una apoderada');
select pg_temp.as_su();
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'profile_follow' and user_id = 'a0000000-0000-0000-0000-000000000003')::int, 1, 'el entrenador se entera de su nuevo seguidor');

-- Me gusta, comentarios y guardados (privados)
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select pg_temp.expect_eq((public.toggle_post_like('f0000000-0000-0000-0000-000000000002')->>'likes')::int, 1, 'me gusta en una publicación libre');
select pg_temp.expect_eq(public.toggle_post_save('f0000000-0000-0000-0000-000000000002'), true, 'guardar un video');
select pg_temp.expect_eq(public.toggle_post_save('f0000000-0000-0000-0000-000000000004'), true, 'guardar un texto');
select pg_temp.expect_eq((select string_agg(right(post_id::text, 1), '') from public.get_posts('saved_video')), '2', 'los videos guardados van en su apartado');
select pg_temp.expect_eq((select string_agg(right(post_id::text, 1), '') from public.get_posts('saved_other')), '4', 'las fotos y textos guardados van en otro');
select pg_temp.expect_fail($$select * from public.post_saves$$, 'nadie lee la tabla de guardados');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq((select count(*) from public.get_posts('saved_video'))::int, 0, 'nadie ve los guardados ajenos, ni el autor');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000002');
select public.add_post_comment('f0000000-0000-0000-0000-000000000002', '¡Buen video!')->>'blocked' = 'false';
select pg_temp.as_su();
select pg_temp.expect_eq((select data->>'post_id' from public.notifications where kind = 'post_comment' and user_id = 'a0000000-0000-0000-0000-000000000003' and data->>'post_id' = 'f0000000-0000-0000-0000-000000000002'), 'f0000000-0000-0000-0000-000000000002', 'el aviso de comentario lleva la publicación');

-- Editar, comentarios y eliminar
select pg_temp.as_user('a0000000-0000-0000-0000-000000000002');
select pg_temp.expect_fail($$select public.post_edit('f0000000-0000-0000-0000-000000000003', 'Cambiado')$$, 'ni el administrador edita el texto de otro');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select public.post_edit('f0000000-0000-0000-0000-000000000003', 'Solo para el club, corregido');
select pg_temp.expect_eq((select text || '|' || edited from public.get_posts('one', 'f0000000-0000-0000-0000-000000000003')), 'Solo para el club, corregido|true', 'editar se muestra como editado');
select pg_temp.expect_fail($$select public.post_edit('f0000000-0000-0000-0000-000000000003', '')$$, 'un texto no queda vacío');
select public.set_post_comments_enabled('f0000000-0000-0000-0000-000000000003', false);
select pg_temp.expect_fail($$select public.add_post_comment('f0000000-0000-0000-0000-000000000003', 'Hola')$$, 'con comentarios desactivados no se comenta');
select pg_temp.expect_fail($$select public.post_delete('f0000000-0000-0000-0000-000000000004')$$, 'el DT no elimina publicaciones del administrador');
select pg_temp.as_su();
select pg_temp.expect_eq((select data->>'old' from public.audit_log where action = 'post_edited' and entity_id = 'f0000000-0000-0000-0000-000000000003'), 'Solo para el club', 'el texto anterior queda en la auditoría');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000002');
select public.post_delete('f0000000-0000-0000-0000-000000000003');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq((select count(*) from public.get_posts('one', 'f0000000-0000-0000-0000-000000000003'))::int, 0, 'el administrador del club retira una publicación de su DT');
select pg_temp.as_su();
select pg_temp.expect_eq((select removed_reason from public.posts where id = 'f0000000-0000-0000-0000-000000000003'), 'moderator', 'la publicación retirada no se borra de la base');
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'moderation_post_removed' and user_id = 'a0000000-0000-0000-0000-000000000003')::int, 1, 'y se avisa a quien la publicó');

-- Reportes: con 3 personas se retira
select pg_temp.as_user('a0000000-0000-0000-0000-000000000002');
select pg_temp.expect_fail($$select public.report_post('f0000000-0000-0000-0000-000000000004', 'spam')$$, 'nadie reporta lo suyo');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_fail($$select public.report_post('f0000000-0000-0000-0000-000000000004', 'porque si')$$, 'motivo inventado rechazado');
select pg_temp.expect_eq((public.report_post('f0000000-0000-0000-0000-000000000004', 'spam')->>'removed')::boolean, false, 'un reporte no retira');
select pg_temp.expect_fail($$select public.report_post('f0000000-0000-0000-0000-000000000004', 'spam')$$, 'no se reporta dos veces');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select public.report_post('f0000000-0000-0000-0000-000000000004', 'spam') is not null;
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_eq((public.report_post('f0000000-0000-0000-0000-000000000004', 'spam')->>'removed')::boolean, true, 'con 3 reportes se retira');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select pg_temp.expect_eq((select count(*) from public.get_posts('saved_other'))::int, 0, 'lo retirado deja de verse en guardados');

-- Perfil público
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select set_config('t.pp', public.public_profile('user', 'a0000000-0000-0000-0000-000000000003')::text, false) is not null;
select pg_temp.expect_eq(current_setting('t.pp')::jsonb->'admins' @> '[{"name":"Ana Admin"}]', true, 'el DT ve en su perfil quién administra su club (032)');
select pg_temp.expect_eq(current_setting('t.pp')::jsonb->'roles'->0->>'academy', 'Academia Demo', 'y a qué club pertenece');
select public.set_bio('user', 'a0000000-0000-0000-0000-000000000003', 'Entrenador de menores');
select pg_temp.expect_fail($$select public.set_bio('user', 'a0000000-0000-0000-0000-000000000002', 'x')$$, 'nadie edita la descripción de otra persona');
select pg_temp.expect_fail($$select public.set_bio('academy', 'b0000000-0000-0000-0000-000000000001', 'x')$$, 'el DT no edita la descripción del club');
select public.set_bio('team', 'c0000000-0000-0000-0000-000000000001', 'Los Halcones de la Sub-15');
select pg_temp.expect_fail($$select public.set_bio('team', 'c0000000-0000-0000-0000-000000000002', 'x')$$, 'ni la de un equipo ajeno');
select pg_temp.expect_fail($$select public.set_bio('user', auth.uid(), 'soy un idiota')$$, 'descripción ofensiva rechazada');
select pg_temp.expect_fail($$select public.set_bio('user', auth.uid(), repeat('a', 161))$$, 'descripción muy larga rechazada');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000002');
select public.set_bio('academy', 'b0000000-0000-0000-0000-000000000001', 'Formamos jugadores');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select set_config('t.pp', public.public_profile('user', 'a0000000-0000-0000-0000-000000000003')::text, false) is not null;
select pg_temp.expect_eq(current_setting('t.pp')::jsonb->>'bio', 'Entrenador de menores', 'cualquiera ve la descripción de un entrenador');
select pg_temp.expect_eq(current_setting('t.pp')::jsonb ?| array['email', 'phone', 'birth_date'], false, 'sin correo, teléfono ni fecha de nacimiento');
select pg_temp.expect_eq(public.public_profile('academy', 'b0000000-0000-0000-0000-000000000001')->>'bio', 'Formamos jugadores', 'perfil público del club');
select pg_temp.expect_eq(public.public_profile('team', 'c0000000-0000-0000-0000-000000000001')->>'bio', 'Los Halcones de la Sub-15', 'perfil público del equipo');
select pg_temp.expect_eq(public.public_profile('user', 'a0000000-0000-0000-0000-000000000005')->'roles', '[]'::jsonb, 'de una apoderada no se publica en qué club está su hijo');
select pg_temp.as_su();
update public.profiles set bio = 'Mi colegio es…' where id = 'a0000000-0000-0000-0000-000000000008';
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select set_config('t.pp', public.public_profile('user', 'a0000000-0000-0000-0000-000000000008')::text, false) is not null;
select pg_temp.expect_eq(current_setting('t.pp')::jsonb->>'name', 'Tomas A.', 'de un menor solo sale «Nombre I.»');
select pg_temp.expect_eq((current_setting('t.pp')::jsonb->>'photo') is null and (current_setting('t.pp')::jsonb->>'bio') is null, true, 'sin foto ni descripción para un extraño');
select pg_temp.expect_fail($$select public.toggle_follow('user', 'a0000000-0000-0000-0000-000000000008')$$, 'no se sigue a un menor por su cuenta');

-- Franja de Inicio: en vivo
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select pg_temp.expect_eq((select live_match_id is null and has_new from public.story_bar() where kind = 'user'), true, 'a quien sigo sale en la franja, con novedad y sin partido (032)');
select public.toggle_follow('team', 'c0000000-0000-0000-0000-000000000001') is not null;
select pg_temp.as_su();
select set_config('t.live', (select id::text from public.matches where home_team_id = 'c0000000-0000-0000-0000-000000000001' and status = 'finished' limit 1), false) is not null;
alter table public.matches disable trigger user;
update public.matches set status = 'finished' where status in ('live', 'halftime');
update public.matches set status = 'live', visibility = 'followers' where id = current_setting('t.live')::uuid;
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select pg_temp.expect_eq((select count(*) from public.story_bar() where live_match_id = current_setting('t.live')::uuid)::int, 2, 'equipo y entrenador salen en vivo con su partido');
select public.toggle_follow('team', 'c0000000-0000-0000-0000-000000000001') is not null;
select pg_temp.expect_eq((select count(*) from public.story_bar() where live_match_id is not null)::int, 0, 'sin permiso para ver el partido no aparece en vivo');
select pg_temp.as_su();
update public.matches set status = 'finished' where id = current_setting('t.live')::uuid;
alter table public.matches enable trigger user;

-- Cuenta eliminada: sus publicaciones se retiran
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq((public.my_profile_counts()->>'posts')::int >= 2, true, 'contador de publicaciones de mi perfil');
select pg_temp.as_su();
begin;
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select public.delete_my_account();
select pg_temp.as_su();
select pg_temp.expect_eq((select count(*) from public.posts where author_id = 'a0000000-0000-0000-0000-000000000003' and kind <> 'summary' and deleted_at is null)::int, 0, 'al eliminar la cuenta se retiran sus publicaciones');
rollback;
select pg_temp.as_su();
set role anon;
select pg_temp.expect_fail($$select * from public.story_bar()$$, 'anon no ve la franja');
reset role;

select pg_temp.as_su();
-- =====================================================================
-- BLOQUEOS, MENCIONES, HASHTAGS, HISTORIAS Y PUSH (migraciones 034 y 035).
-- ADM = …002, DT de Halcones = …003, apoderada = …005, seguidor = …006, extraño = …007, menor = …008.
-- =====================================================================
-- Nombres de usuario
select pg_temp.expect_eq((select count(*) from public.profiles where username is null)::int, 0, 'toda cuenta tiene nombre de usuario (034)');
select pg_temp.expect_eq((select username from public.profiles where id = 'a0000000-0000-0000-0000-000000000003'), 'diego.dt', 'el usuario sale del nombre');
select pg_temp.expect_eq((select username from public.profiles where id = 'a0000000-0000-0000-0000-000000000008'), 'tomasa', 'el de un menor no lleva su apellido');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select pg_temp.expect_eq(public.set_username('@Fabio_FC'), 'fabio_fc', 'se puede cambiar el usuario');
select pg_temp.expect_fail($$select public.set_username('diego.dt')$$, 'no se repite un usuario');
select pg_temp.expect_fail($$select public.set_username('a b')$$, 'usuario con espacios rechazado');
select pg_temp.expect_fail($$select public.set_username('idiota')$$, 'usuario ofensivo rechazado');

-- Hashtags y menciones
select pg_temp.as_su();
update public.posts set created_at = now() - interval '2 hours' where kind <> 'summary';
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select public.post_create('f0000000-0000-0000-0000-000000000011', 'b0000000-0000-0000-0000-000000000001', null, 'public', 'Vamos #Halcones #sub15 con @fabio_fc y @tomasa y @nadie.x') is not null;
select public.post_create('f0000000-0000-0000-0000-000000000012', 'b0000000-0000-0000-0000-000000000001', null, 'academy', 'Interno #halcones') is not null;
select pg_temp.as_su();
select pg_temp.expect_eq((select string_agg(tag, ',' order by tag) from public.post_hashtags where post_id = 'f0000000-0000-0000-0000-000000000011'), 'halcones,sub15', 'los hashtags se leen del texto');
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'mention' and user_id = 'a0000000-0000-0000-0000-000000000006' and data->>'actor_id' = 'a0000000-0000-0000-0000-000000000003')::int, 1, 'se avisa a quien se menciona, con quién lo mencionó');
select pg_temp.expect_eq((select bool_or(body like '%Vamos%') from public.notifications where kind = 'mention'), false, 'el aviso de mención no lleva el texto');
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'mention' and user_id = 'a0000000-0000-0000-0000-000000000008')::int, 0, 'a un menor no lo menciona alguien de otro club');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select pg_temp.expect_eq((select posts from public.search_tags('#halc')), 1, 'un hashtag cuenta solo lo que puedo ver');
select pg_temp.expect_eq((select string_agg(right(post_id::text, 2), '') from public.get_posts('tag', null, null, 20, 'Halcones')), '11', 'y lista solo lo que puedo ver');
select pg_temp.expect_eq(public.resolve_username('@diego.dt'), 'a0000000-0000-0000-0000-000000000003'::uuid, 'una mención abre el perfil');
select pg_temp.expect_eq((select count(*) from public.search_people('diego'))::int, 1, 'se busca a un entrenador');
select pg_temp.expect_eq((select count(*) from public.search_people('paola'))::int, 0, 'no se busca a una apoderada ajena');
select pg_temp.expect_eq((select count(*) from public.search_people('%%'))::int, 0, 'un comodín no lista a todos');

-- Me gusta: un aviso, sin repetir, y se va si lo quita antes de leerse
select public.toggle_post_like('f0000000-0000-0000-0000-000000000011') is not null;
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq((select actor_name from public.my_notifications() where kind = 'post_like' and data->>'post_id' = 'f0000000-0000-0000-0000-000000000011'), 'Fabio Seguidor', 'el aviso dice quién dio me gusta');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select public.toggle_post_like('f0000000-0000-0000-0000-000000000011') is not null;
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq((select count(*) from public.my_notifications() where kind = 'post_like' and data->>'post_id' = 'f0000000-0000-0000-0000-000000000011')::int, 0, 'al quitar el me gusta se va el aviso sin leer');
select pg_temp.expect_eq((select count(*) from public.my_notifications() n where not exists (select 1 from public.notifications x where x.id = n.id))::int, 0, 'nadie ve avisos ajenos');

-- Bloqueos
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select pg_temp.expect_eq((select count(*) from public.get_posts('home', null, null, 60) where author_id = 'a0000000-0000-0000-0000-000000000003' and kind <> 'summary')::int > 0, true, 'antes de bloquear se ve');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq(public.toggle_block('a0000000-0000-0000-0000-000000000006'), true, 'el DT bloquea a un seguidor');
select pg_temp.expect_fail($$select public.toggle_block(auth.uid())$$, 'nadie se bloquea a sí mismo');
select pg_temp.expect_eq((select count(*) from public.my_blocks())::int, 1, 've a quién bloqueó');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select pg_temp.expect_eq((select count(*) from public.get_posts('home', null, null, 60) where author_id = 'a0000000-0000-0000-0000-000000000003' and kind <> 'summary')::int, 0, 'el bloqueado deja de ver sus publicaciones');
select pg_temp.expect_fail($$select public.public_profile('user', 'a0000000-0000-0000-0000-000000000003')$$, 'y su perfil');
select pg_temp.expect_fail($$select public.toggle_follow('user', 'a0000000-0000-0000-0000-000000000003')$$, 'y no puede seguirlo');
select pg_temp.expect_eq((select count(*) from public.search_people('diego'))::int, 0, 'ni encontrarlo');
select pg_temp.expect_fail($$select public.add_post_comment('f0000000-0000-0000-0000-000000000011', 'Hola')$$, 'ni comentarle');
select pg_temp.expect_eq((select count(*) from public.my_blocks())::int, 0, 'no ve bloqueos ajenos');
select pg_temp.expect_fail($$select * from public.user_blocks$$, 'nadie lee la tabla de bloqueos');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq((public.public_profile('user', 'a0000000-0000-0000-0000-000000000006')->>'i_blocked')::boolean, true, 'quien bloquea sí abre el perfil, para desbloquear');
select pg_temp.expect_eq(public.toggle_block('a0000000-0000-0000-0000-000000000006'), false, 'desbloquear');

-- Historias
insert into storage.objects (bucket_id, name) values ('post-media', 'a0000000-0000-0000-0000-000000000003/f0000000-0000-0000-0000-000000000021/0.jpg');
select pg_temp.expect_fail($$select public.story_create('f0000000-0000-0000-0000-000000000021', 'b0000000-0000-0000-0000-000000000001', null, 'academy', '', 'image', 'a0000000-0000-0000-0000-000000000003/f0000000-0000-0000-0000-000000000021/0.jpg', null, 10, 10, null, false)$$, 'una historia también pide autorización (035)');
select public.story_create('f0000000-0000-0000-0000-000000000021', 'b0000000-0000-0000-0000-000000000001', null, 'academy', 'Entrenando', 'image', 'a0000000-0000-0000-0000-000000000003/f0000000-0000-0000-0000-000000000021/0.jpg', null, 10, 10, null, true) is not null;
select pg_temp.expect_eq((select has_story and not story_seen from public.story_bar() where kind = 'me'), true, 'mi historia sale en mi burbuja');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select pg_temp.expect_fail($$select public.story_create(gen_random_uuid(), 'b0000000-0000-0000-0000-000000000001', null, 'public', '', 'image', 'x', null, 1, 1, null, true)$$, 'un seguidor no publica historias');
select pg_temp.expect_eq((select count(*) from public.get_stories('user', 'a0000000-0000-0000-0000-000000000003'))::int, 0, 'fuera del club no se ve una historia del club');
select pg_temp.expect_eq((select count(*) from storage.objects where bucket_id = 'post-media' and name like '%021/0.jpg')::int, 0, 'ni su archivo');
select pg_temp.expect_fail($$select public.story_seen('f0000000-0000-0000-0000-000000000021')$$, 'ni se marca como vista');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_eq((select count(*) from public.get_stories('user', 'a0000000-0000-0000-0000-000000000003'))::int, 1, 'la familia del club la ve');
select public.story_seen('f0000000-0000-0000-0000-000000000021', true);
select pg_temp.expect_eq((select count(*) from public.story_viewers('f0000000-0000-0000-0000-000000000021'))::int, 0, 'quien la ve no sabe quién más la vio');
select pg_temp.expect_fail($$select public.story_delete('f0000000-0000-0000-0000-000000000021')$$, 'ni la elimina');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq((select name || '|' || liked from public.story_viewers('f0000000-0000-0000-0000-000000000021')), 'Paola Apoderada|true', 'el autor ve quién la vio y si le gustó');
with d as (delete from storage.objects where bucket_id = 'post-media' and name like '%021/0.jpg' returning 1)
select pg_temp.expect_eq((select count(*) from d)::int, 0, 'el archivo de una historia vigente no se borra');
select pg_temp.as_su();
update public.stories set expires_at = now() - interval '1 minute' where id = 'f0000000-0000-0000-0000-000000000021';
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_eq((select count(*) from public.get_stories('user', 'a0000000-0000-0000-0000-000000000003'))::int, 0, 'a las 24 horas deja de verse');
select pg_temp.expect_eq((select count(*) from public.purge_my_stories())::int, 0, 'nadie limpia historias ajenas');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq((select count(*) from public.purge_my_stories())::int, 1, 'el autor recibe qué archivo limpiar');
with d as (delete from storage.objects where bucket_id = 'post-media' and name like '%021/0.jpg' returning 1)
select pg_temp.expect_eq((select count(*) from d)::int, 1, 'y entonces sí se borra el archivo vencido');

-- Push
select public.register_push_token('token-de-prueba-1234567890');
select pg_temp.expect_fail($$select * from public.device_tokens$$, 'nadie lee los tokens');
select pg_temp.expect_fail($$select * from public.push_claim(gen_random_uuid())$$, 'la app no puede pedir tokens');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select public.unregister_push_token('token-de-prueba-1234567890');
select pg_temp.as_su();
select pg_temp.expect_eq((select count(*) from public.device_tokens)::int, 1, 'nadie quita el celular de otra persona');
insert into public.notifications (id, user_id, kind, title) values ('f0000000-0000-0000-0000-000000000031', 'a0000000-0000-0000-0000-000000000003', 'callup', 'Prueba');
select pg_temp.expect_eq((select count(*) from public.push_claim('f0000000-0000-0000-0000-000000000031'))::int, 1, 'el servidor toma el aviso y su celular');
select pg_temp.expect_eq((select count(*) from public.push_claim('f0000000-0000-0000-0000-000000000031'))::int, 0, 'cada aviso se envía una sola vez');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select public.register_push_token('token-de-prueba-1234567890');
select pg_temp.as_su();
select pg_temp.expect_eq((select user_id from public.device_tokens), 'a0000000-0000-0000-0000-000000000006'::uuid, 'al entrar con otra cuenta el celular cambia de dueño');
set role anon;
select pg_temp.expect_fail($$select * from public.push_claim(gen_random_uuid())$$, 'anon no pide tokens');
select pg_temp.expect_fail($$select * from public.get_stories('user', gen_random_uuid())$$, 'anon no ve historias');
reset role;

select pg_temp.as_su();
-- =====================================================================
-- MENSAJES DIRECTOS (migración 036). ADM = …002, DT = …003, apoderada de Halcones = …005, seguidor = …006,
-- menor = …008; …091 = administrador de otro club, …092 = apoderado de otro club.
-- =====================================================================
insert into auth.users (id, email, raw_user_meta_data) values
 ('a0000000-0000-0000-0000-000000000091', 'adm91@t.pe', '{"full_name":"Ciro Otroclub","birth_date":"1985-01-01"}'),
 ('a0000000-0000-0000-0000-000000000092', 'pad92@t.pe', '{"full_name":"Pía Lejana","birth_date":"1986-01-01"}');
insert into public.academies (id, name, status) values ('b0000000-0000-0000-0000-000000000091', 'Otro Club', 'verified');
insert into public.academy_memberships (academy_id, user_id, role) values
 ('b0000000-0000-0000-0000-000000000091', 'a0000000-0000-0000-0000-000000000091', 'adm'),
 ('b0000000-0000-0000-0000-000000000091', 'a0000000-0000-0000-0000-000000000092', 'pad');
delete from public.academy_memberships where user_id in ('a0000000-0000-0000-0000-000000000006', 'a0000000-0000-0000-0000-000000000007');
delete from public.team_staff where user_id in ('a0000000-0000-0000-0000-000000000006', 'a0000000-0000-0000-0000-000000000007');

-- Quién puede
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select pg_temp.expect_eq(public.can_use_chat(), false, 'un seguidor no tiene mensajes (036)');
select pg_temp.expect_fail($$select public.chat_open('a0000000-0000-0000-0000-000000000003')$$, 'ni le escribe a un DT');
select pg_temp.expect_eq((select count(*) from public.chat_people('diego'))::int, 0, 'ni encuentra a quién escribirle');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000008');
select pg_temp.expect_eq(public.can_use_chat(), false, 'un jugador menor no tiene mensajes');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_eq(public.can_message('a0000000-0000-0000-0000-000000000003'), 2, 'la apoderada le escribe directo al DT de su club');
select pg_temp.expect_eq(public.can_message('a0000000-0000-0000-0000-000000000002'), 2, 'y al administrador');
select pg_temp.expect_eq(public.can_message('a0000000-0000-0000-0000-000000000091'), 1, 'a un administrador de otro club, como solicitud');
select pg_temp.expect_eq(public.can_message('a0000000-0000-0000-0000-000000000092'), 0, 'a una apoderada de otro club, no');
select pg_temp.expect_eq(public.can_message('a0000000-0000-0000-0000-000000000008'), 0, 'a un menor, nunca');
select pg_temp.expect_eq((select bool_and(person->>'role' is not null) from public.chat_people()), true, 'el buscador solo trae a quienes usan mensajes');
select pg_temp.expect_eq((select count(*) from public.chat_people('lejana'))::int, 0, 'no encuentra apoderados de otros clubes');

-- Conversación directa
select set_config('t.c1', public.chat_open('a0000000-0000-0000-0000-000000000003')::text, false) is not null;
select pg_temp.expect_eq(public.chat_open('a0000000-0000-0000-0000-000000000003')::text, current_setting('t.c1'), 'abrir otra vez usa el mismo chat');
select public.chat_send('f1000000-0000-0000-0000-000000000001', current_setting('t.c1')::uuid, 'text', 'Buenas tardes, profe') is not null;
select public.chat_send('f1000000-0000-0000-0000-000000000001', current_setting('t.c1')::uuid, 'text', 'Buenas tardes, profe') is not null;
select pg_temp.expect_eq((select count(*) from public.chat_messages(current_setting('t.c1')::uuid))::int, 1, 'reintentar un envío no lo duplica');
select pg_temp.expect_fail(format($$select public.chat_send(gen_random_uuid(), %L, 'text', '   ')$$, current_setting('t.c1')), 'un texto vacío no se envía');
select pg_temp.expect_fail(format($$select public.chat_send(gen_random_uuid(), %L, 'image', '', 'x/y/z.jpg')$$, current_setting('t.c1')), 'una ruta ajena se rechaza');
select pg_temp.expect_fail(format($$insert into public.messages (id, conversation_id, sender_id, kind, body) values (gen_random_uuid(), %L, auth.uid(), 'text', 'x')$$, current_setting('t.c1')), 'nadie escribe directo en la tabla');
insert into storage.objects (bucket_id, name) values ('chat-media', current_setting('t.c1') || '/a0000000-0000-0000-0000-000000000005/f1000000-0000-0000-0000-000000000002.m4a');
select pg_temp.expect_fail(format($$insert into storage.objects (bucket_id, name) values ('chat-media', %L)$$, current_setting('t.c1') || '/a0000000-0000-0000-0000-000000000003/x.jpg'), 'no se sube en la carpeta de la otra persona');
select public.chat_send('f1000000-0000-0000-0000-000000000002', current_setting('t.c1')::uuid, 'audio', '', current_setting('t.c1') || '/a0000000-0000-0000-0000-000000000005/f1000000-0000-0000-0000-000000000002.m4a', null, null, null, 3200, array[1,50,100]::smallint[]) is not null;
with d as (delete from storage.objects where bucket_id = 'chat-media' returning 1)
select pg_temp.expect_eq((select count(*) from d)::int, 0, 'un archivo enviado no se borra');
select pg_temp.as_su();
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'chat_message' and user_id = 'a0000000-0000-0000-0000-000000000003' and read_at is null)::int, 1, 'varios mensajes dejan un solo aviso por chat');
select pg_temp.expect_eq((select bool_or(body like '%Buenas%') from public.notifications where kind = 'chat_message'), false, 'el aviso no lleva el texto');

select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq((select unread || '|' || last_text from public.chat_list()), '2|🎤 Nota de voz', 'el DT ve el chat con 2 sin leer');
select pg_temp.expect_eq((select count(*) from storage.objects where bucket_id = 'chat-media')::int, 1, 'y puede abrir la nota de voz');
select pg_temp.expect_eq((select count(*) from public.my_notifications() where kind = 'chat_message')::int, 0, 'los chats no llenan la campana');
select public.chat_read(current_setting('t.c1')::uuid);
select pg_temp.expect_eq((select unread from public.chat_list()), 0, 'al leer ya no hay pendientes');
select public.chat_react('f1000000-0000-0000-0000-000000000001', '❤️');
select public.chat_send('f1000000-0000-0000-0000-000000000003', current_setting('t.c1')::uuid, 'text', 'Hola, dígame', null, null, null, null, null, null, 'f1000000-0000-0000-0000-000000000001') is not null;
select pg_temp.expect_fail($$select public.chat_unsend('f1000000-0000-0000-0000-000000000001')$$, 'no se anula un mensaje ajeno');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_eq((public.chat_info(current_setting('t.c1')::uuid)->>'other_read_at') is not null, true, 'quien envió sabe que lo vieron');
select pg_temp.expect_eq((select reply->>'text' from public.chat_messages(current_setting('t.c1')::uuid) where id = 'f1000000-0000-0000-0000-000000000003'), 'Buenas tardes, profe', 'una respuesta muestra a qué responde');
select pg_temp.expect_eq((select reactions->0->>'emoji' from public.chat_messages(current_setting('t.c1')::uuid) where id = 'f1000000-0000-0000-0000-000000000001'), '❤️', 'y las reacciones');
select public.chat_unsend('f1000000-0000-0000-0000-000000000002');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq((select deleted and path is null and body = '' from public.chat_messages(current_setting('t.c1')::uuid) where id = 'f1000000-0000-0000-0000-000000000002'), true, 'al anular el envío el contenido desaparece');
select pg_temp.expect_eq((select count(*) from storage.objects where bucket_id = 'chat-media')::int, 0, 'y el archivo ya no se abre');
select public.chat_report('f1000000-0000-0000-0000-000000000001', 'harassment');
select pg_temp.expect_fail($$select public.chat_report('f1000000-0000-0000-0000-000000000001', 'spam')$$, 'no se reporta dos veces');
select pg_temp.expect_fail($$select public.chat_report('f1000000-0000-0000-0000-000000000003', 'spam')$$, 'ni un mensaje propio');
select pg_temp.as_su();
select pg_temp.expect_eq((select path is not null from public.message_trash where message_id = 'f1000000-0000-0000-0000-000000000002'), true, 'lo anulado queda como registro');
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'moderation_message_report')::int > 0, true, 'el superadmin se entera del reporte');

-- Nadie más entra
select pg_temp.as_user('a0000000-0000-0000-0000-000000000002');
select pg_temp.expect_eq((select count(*) from public.messages)::int, 0, 'el administrador del club no lee chats ajenos');
select pg_temp.expect_eq((select count(*) from public.chat_messages(current_setting('t.c1')::uuid))::int, 0, 'tampoco con la función');
select pg_temp.expect_fail(format($$select public.chat_info(%L)$$, current_setting('t.c1')), 'ni ve con quién se habla');
select pg_temp.expect_fail(format($$select public.chat_send(gen_random_uuid(), %L, 'text', 'Hola')$$, current_setting('t.c1')), 'ni escribe en él');
select pg_temp.expect_fail($$select public.chat_react('f1000000-0000-0000-0000-000000000001', '👍')$$, 'ni reacciona');
select pg_temp.expect_fail($$select * from public.message_trash$$, 'nadie lee lo anulado');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000001');
select pg_temp.expect_eq((select count(*) from public.messages)::int, 0, 'ni el superadmin lee los chats');

-- Solicitud entre clubes
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select set_config('t.c2', public.chat_open('a0000000-0000-0000-0000-000000000091')::text, false) is not null;
select pg_temp.expect_fail(format($$insert into storage.objects (bucket_id, name) values ('chat-media', %L)$$, current_setting('t.c2') || '/a0000000-0000-0000-0000-000000000005/x.jpg'), 'en una solicitud no se suben archivos');
select public.chat_send('f1000000-0000-0000-0000-000000000011', current_setting('t.c2')::uuid, 'text', 'Quisiera información de las pruebas') is not null;
select pg_temp.expect_fail(format($$select public.chat_send(gen_random_uuid(), %L, 'text', 'insisto')$$, current_setting('t.c2')), 'solo un mensaje hasta que acepte');
select pg_temp.expect_eq((public.chat_info(current_setting('t.c2')::uuid)->>'waiting')::boolean, true, 'la app sabe que está esperando');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000091');
select pg_temp.expect_eq((select status || '|' || i_started from public.chat_list()), 'request|false', 'llega como solicitud');
select public.chat_answer(current_setting('t.c2')::uuid, false);
select pg_temp.expect_eq((select count(*) from public.chat_list())::int, 0, 'al rechazarla desaparece');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_eq(public.chat_info(current_setting('t.c2')::uuid)->>'status', 'request', 'a quien la envió no se le dice que la rechazaron');
select pg_temp.expect_fail(format($$select public.chat_answer(%L, true)$$, current_setting('t.c2')), 'nadie acepta su propia solicitud');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000091');
select public.chat_send('f1000000-0000-0000-0000-000000000012', current_setting('t.c2')::uuid, 'text', 'Claro, le cuento') is not null;
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select public.chat_send('f1000000-0000-0000-0000-000000000013', current_setting('t.c2')::uuid, 'text', 'Gracias') is not null;
select pg_temp.expect_eq((select status from public.chat_list() where id = current_setting('t.c2')::uuid), 'active', 'responder es aceptar');

-- Publicación compartida: cada quien ve solo lo que puede ver
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select public.chat_send('f1000000-0000-0000-0000-000000000021', current_setting('t.c1')::uuid, 'post', '', null, null, null, null, null, null, null, 'f0000000-0000-0000-0000-000000000012') is not null;
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_eq((select post->>'author' from public.chat_messages(current_setting('t.c1')::uuid) where id = 'f1000000-0000-0000-0000-000000000021'), 'Diego DT', 'se comparte una publicación');
select pg_temp.expect_fail(format($$select public.chat_send(gen_random_uuid(), %L, 'post', '', null, null, null, null, null, null, null, 'f0000000-0000-0000-0000-000000000003')$$, current_setting('t.c2')), 'no se comparte una que no se puede ver');

-- Silenciar, ocultar y bloquear
select public.chat_mute(current_setting('t.c1')::uuid, true);
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select public.chat_send('f1000000-0000-0000-0000-000000000031', current_setting('t.c1')::uuid, 'text', 'Mañana a las 4') is not null;
select pg_temp.as_su();
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'chat_message' and user_id = 'a0000000-0000-0000-0000-000000000005' and read_at is null and data->>'conversation_id' = current_setting('t.c1'))::int, 0, 'un chat silenciado no avisa');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select public.chat_hide(current_setting('t.c1')::uuid);
select pg_temp.expect_eq((select count(*) from public.chat_list() where id = current_setting('t.c1')::uuid)::int, 0, 'ocultar el chat lo quita de mi bandeja');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq((select count(*) from public.chat_messages(current_setting('t.c1')::uuid))::int > 3, true, 'pero la otra persona lo conserva');
select public.toggle_block('a0000000-0000-0000-0000-000000000005') is not null;
select pg_temp.expect_fail(format($$select public.chat_send(gen_random_uuid(), %L, 'text', 'Hola')$$, current_setting('t.c1')), 'con un bloqueo no se escribe');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select pg_temp.expect_fail(format($$select public.chat_send(gen_random_uuid(), %L, 'text', 'Hola')$$, current_setting('t.c1')), 'en ningún sentido');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select public.toggle_block('a0000000-0000-0000-0000-000000000005') is not null;
select pg_temp.as_su();
select pg_temp.expect_eq((select public from storage.buckets where id = 'chat-media'), false, 'el bucket de chats es privado');
set role anon;
select pg_temp.expect_fail($$select * from public.chat_list()$$, 'anon no ve chats');
select pg_temp.expect_fail($$select public.chat_open('a0000000-0000-0000-0000-000000000003')$$, 'anon no abre chats');
reset role;

-- ===== Invitado sin cuenta (migración 037) =====
select pg_temp.as_su();
select set_config('t.pub', (select id::text from public.posts where audience = 'public' and kind <> 'summary' and deleted_at is null limit 1), false) is not null;
select set_config('t.priv', (select id::text from public.posts where audience <> 'public' and kind <> 'summary' and deleted_at is null limit 1), false) is not null;
select set_config('t.file', (select coalesce(min(pm.path), 'x/y/z.jpg') from public.post_media pm join public.posts p on p.id = pm.post_id where p.audience <> 'public'), false) is not null;
update public.matches set visibility = 'public' where id = (select id from public.matches where status = 'finished' limit 1);
set role anon;
select pg_temp.expect_eq((select count(*) from public.get_posts())::int > 0, true, 'el invitado ve publicaciones');
select pg_temp.expect_eq((select count(*) from public.get_posts('home', null, null, 60) where visibility <> 'public')::int, 0, 'pero solo las que son para todos');
select pg_temp.expect_eq((select count(*) from public.get_posts('one', current_setting('t.pub')::uuid))::int, 1, 'abre una publicación compartida');
select pg_temp.expect_eq((select count(*) from public.get_posts('one', current_setting('t.priv')::uuid))::int, 0, 'una del club no se abre con el enlace');
select pg_temp.expect_eq((select count(*) from public.get_posts('saved_other'))::int, 0, 'no tiene guardados');
select pg_temp.expect_eq(public.can_view_post_file(current_setting('t.file')), false, 'ni ve los archivos de una publicación del club');
select pg_temp.expect_eq((select bool_or(is_mine or can_moderate or liked or saved) from public.get_posts('home', null, null, 60)), false, 'nada es suyo');
select pg_temp.expect_eq(public.public_profile('academy', 'b0000000-0000-0000-0000-000000000001')->>'name', 'Academia Demo', 've un club verificado');
select pg_temp.expect_eq(public.public_profile('user', 'a0000000-0000-0000-0000-000000000003')->>'name', 'Diego DT', 've a un entrenador');
select pg_temp.expect_eq(public.public_profile('user', 'a0000000-0000-0000-0000-000000000003')->>'can_edit', 'false', 'sin poder editarlo');
select pg_temp.expect_fail($$select public.public_profile('user', 'a0000000-0000-0000-0000-000000000005')$$, 'no ve el perfil de una apoderada');
select pg_temp.expect_fail($$select public._public_profile('user', 'a0000000-0000-0000-0000-000000000005')$$, 'ni por la función interna');
select pg_temp.expect_eq((select count(*) from public.search_people('diego'))::int > 0, true, 'busca entrenadores');
select pg_temp.expect_eq((select count(*) from public.search_people('paola'))::int, 0, 'pero no apoderados');
select pg_temp.expect_eq(jsonb_array_length(public.guest_directory()->'teams') > 0, true, 've los equipos');
select pg_temp.expect_eq(public.guest_directory()::text like '%join_code%', false, 'sin sus códigos');
select pg_temp.expect_eq((select bool_and(g->>'visibility' = 'public') from public.guest_matches() g), true, 've partidos públicos');
select pg_temp.expect_eq((select count(*) from public.guest_matches() g where g->>'venue' is not null)::int, 0, 'sin la sede');
select pg_temp.expect_fail($$select * from public.profiles$$, 'no lee perfiles');
select pg_temp.expect_fail($$select * from public.players$$, 'no lee jugadores');
select pg_temp.expect_fail($$select * from public.matches$$, 'no lee la tabla de partidos');
select pg_temp.expect_fail(format($$select * from public.get_post_comments(%L)$$, current_setting('t.pub')), 'los comentarios piden cuenta');
select pg_temp.expect_fail(format($$select public.toggle_post_like(%L)$$, current_setting('t.pub')), 'el me gusta pide cuenta');
select pg_temp.expect_fail(format($$select public.add_post_comment(%L, 'hola')$$, current_setting('t.pub')), 'comentar pide cuenta');
select pg_temp.expect_fail($$select public.toggle_follow('academy', 'b0000000-0000-0000-0000-000000000001')$$, 'seguir pide cuenta');
select pg_temp.expect_fail($$select * from public.get_stories('user', 'a0000000-0000-0000-0000-000000000003')$$, 'las historias piden cuenta');
select pg_temp.expect_fail($$select public.get_roster_photos(gen_random_uuid())$$, 'los jugadores piden cuenta');
reset role;
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select pg_temp.expect_eq(public.can_view_post(current_setting('t.priv')::uuid), false, 'con sesión la regla no cambia: un extraño no ve lo del club');

-- ===== Partidos de quienes sigo, mensualidades y listas de seguidores (migración 039) =====
select pg_temp.as_su();
delete from public.follows where user_id = 'a0000000-0000-0000-0000-000000000006';
delete from public.profile_follows where user_id = 'a0000000-0000-0000-0000-000000000006';
delete from public.player_follows where user_id = 'a0000000-0000-0000-0000-000000000006';
delete from public.match_favorites where user_id = 'a0000000-0000-0000-0000-000000000006';
delete from public.user_blocks;
select pg_temp.as_user('a0000000-0000-0000-0000-000000000006');
select pg_temp.expect_eq((select count(*) from public.my_matches() where by_follow)::int, 0, 'sin seguir a nadie no hay partidos por seguir');
select public.toggle_follow('user', 'a0000000-0000-0000-0000-000000000003') is not null;
select pg_temp.expect_eq((select count(*) from public.my_matches() where by_follow)::int > 0, true, 'al seguir al entrenador llegan los partidos de sus equipos');
select pg_temp.expect_eq((select bool_and(public.can_view_match(match_id)) from public.my_matches()), true, 'solo los que puede ver');
select pg_temp.expect_eq((select string_agg(kind || ':' || name, ',') from public.my_follow_list('following')), 'user:Diego DT', 'a quién sigo');
select pg_temp.expect_eq((select count(*) from public.my_follow_list('following', 'zzz'))::int, 0, 'con búsqueda');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000003');
select pg_temp.expect_eq((select bool_or(id = 'a0000000-0000-0000-0000-000000000006' and not can_follow) from public.my_follow_list('followers')), true, 'quién me sigue');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000007');
select pg_temp.expect_eq((select count(*) from public.my_follow_list('followers') where id = 'a0000000-0000-0000-0000-000000000006')::int, 0, 'cada quien ve solo sus listas');

-- Mensualidad: se crea sola, avisa una vez a quien paga y también a quien se vincula después
select pg_temp.as_su();
insert into public.players (id, first_name, last_name, birth_date) values ('d9900009-0000-0000-0000-000000000001', 'Mayor', 'Prueba', (current_date - interval '20 years')::date),
  ('d9900009-0000-0000-0000-000000000002', 'Menor', 'Prueba', (current_date - interval '14 years')::date);
update public.players set user_id = 'a0000000-0000-0000-0000-000000000006' where id = 'd9900009-0000-0000-0000-000000000001';
update public.teams set max_age = 60 where id = 'c0000000-0000-0000-0000-000000000001';
insert into public.team_players (team_id, player_id, jersey_number) values ('c0000000-0000-0000-0000-000000000001', 'd9900009-0000-0000-0000-000000000001', 81), ('c0000000-0000-0000-0000-000000000001', 'd9900009-0000-0000-0000-000000000002', 82);
insert into public.fee_players (team_id, player_id, active) values ('c0000000-0000-0000-0000-000000000001', 'd9900009-0000-0000-0000-000000000001', true), ('c0000000-0000-0000-0000-000000000001', 'd9900009-0000-0000-0000-000000000002', true);
select pg_temp.expect_eq(public._fee_create_due() >= 2, true, 'la mensualidad del mes se crea sola');
select pg_temp.expect_eq(public._fee_create_due(), 0, 'sin repetirse');
select pg_temp.expect_eq((select count(*) from public.notifications where user_id = 'a0000000-0000-0000-0000-000000000006' and kind = 'fee_charge' and data->>'player_id' = 'd9900009-0000-0000-0000-000000000001')::int, 1, 'el jugador mayor de edad recibe el aviso');
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'fee_charge' and data->>'player_id' = 'd9900009-0000-0000-0000-000000000002')::int, 0, 'nadie paga por el menor todavía');
insert into public.guardian_player_links (guardian_user_id, player_id, status) values ('a0000000-0000-0000-0000-000000000005', 'd9900009-0000-0000-0000-000000000002', 'approved');
select pg_temp.as_user('a0000000-0000-0000-0000-000000000005');
select public.set_notification_pref('payments', true);
select public.fee_sync_mine();
select public.fee_sync_mine();
select pg_temp.expect_eq((select count(*) from public.notifications where kind = 'fee_charge' and data->>'player_id' = 'd9900009-0000-0000-0000-000000000002')::int, 1, 'quien se vincula después se entera, una sola vez');
select pg_temp.expect_eq((select title from public.notifications where kind = 'fee_charge' and data->>'player_id' = 'd9900009-0000-0000-0000-000000000002'), 'Mensualidad disponible', 'con un texto claro');
select pg_temp.expect_fail($$select public._fee_create_due()$$, 'la app no crea cobros de todos');
select pg_temp.expect_fail($$select public._fee_daily()$$, 'ni ejecuta la tarea diaria');
select pg_temp.as_su();
set role anon;
select pg_temp.expect_fail($$select public.fee_sync_mine()$$, 'anon no revisa mensualidades');
select pg_temp.expect_fail($$select * from public.my_follow_list('followers')$$, 'anon no ve listas de seguidores');
reset role;

select pg_temp.as_su();
\echo '=== TODAS LAS PRUEBAS PASARON ==='
