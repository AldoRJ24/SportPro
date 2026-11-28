-- =====================================================================
-- SportPro · DATOS DE PRUEBA: divisiones de MAYORES y clubes con plan GOLD (todo ficticio).
--
-- Agrega al escenario de seed_pruebas.sql (debe estar cargado antes: usa al superadmin):
--   - 2 clubes con plan Gold (nombres en dorado): Club Atlético Dorado (anual) y Real Inca FC (mensual).
--   - 4 equipos de adultos: Dorado Primera y Inca Primera (fútbol 11), Dorado Senior y Inca Libre (fútbol 7).
--   - 9 cuentas (contraseña de todas: 12345678): 2 administradores, 2 DT y 5 jugadores mayores de edad.
--   - Un partido FINALIZADO hace 4 días (Dorado 3-1 Inca, con goles de jugadores con cuenta),
--     uno PROGRAMADO para mañana con alineaciones confirmadas (para ver la cancha con fotos)
--     y uno de fútbol 7 en 3 días sin alineación.
-- Las cuentas están en docs/datos-de-prueba.md.
--
-- Fotos: son archivos y no se crean con SQL. Entra con una cuenta de jugador adulto y sube su foto
-- de perfil: como es mayor de edad, aparece en la alineación en lugar de sus iniciales.
--
-- Cómo ejecutarlo: Supabase Dashboard → SQL Editor → pegar TODO → Run.
-- Si las cuentas ya existen, no hace nada (no duplica). Todo ocurre en un solo bloque «do».
-- =====================================================================

create or replace function pg_temp.act(p_user uuid) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claim.sub', coalesce(p_user::text, ''), true);
  perform set_config('request.jwt.claims', case when p_user is null then '' else
    json_build_object('sub', p_user, 'role', 'authenticated')::text end, true);
end $$;

create or replace function pg_temp.new_user(p_email text, p_meta jsonb) returns uuid language plpgsql as $$
declare v_id uuid := gen_random_uuid();
begin
  insert into auth.users (instance_id, id, aud, role, email, encrypted_password, email_confirmed_at,
                          raw_app_meta_data, raw_user_meta_data, created_at, updated_at,
                          confirmation_token, recovery_token, email_change_token_new, email_change,
                          email_change_token_current, phone_change, phone_change_token, reauthentication_token)
  values ('00000000-0000-0000-0000-000000000000', v_id, 'authenticated', 'authenticated', lower(p_email),
          extensions.crypt('12345678', extensions.gen_salt('bf')), now(),
          '{"provider":"email","providers":["email"]}'::jsonb, p_meta, now(), now(),
          '', '', '', '', '', '', '', '');
  insert into auth.identities (id, user_id, provider_id, identity_data, provider, last_sign_in_at, created_at, updated_at)
  values (gen_random_uuid(), v_id, v_id::text,
          jsonb_build_object('sub', v_id::text, 'email', lower(p_email), 'email_verified', true),
          'email', now(), now(), now());
  return v_id;
end $$;

create or replace function pg_temp.pl(p_team text, p_jersey int) returns uuid language plpgsql as $$
begin
  return (select id from seed_adult where team = p_team and jersey = p_jersey);
end $$;

create or replace function pg_temp.enroll(p_key text, p_team uuid, p_jersey int, p_player uuid, p_pos text)
returns void language plpgsql as $$
begin
  insert into public.team_players (team_id, player_id, jersey_number, position) values (p_team, p_player, p_jersey, p_pos);
  insert into seed_adult values (p_key, p_jersey, p_player);
end $$;

create or replace function pg_temp.add_player(p_key text, p_team uuid, p_jersey int, p_first text, p_last text,
                                              p_birth date, p_pos text) returns uuid language plpgsql as $$
declare v_id uuid;
begin
  insert into public.players (first_name, last_name, birth_date, position) values (p_first, p_last, p_birth, p_pos)
  returning id into v_id;
  perform pg_temp.enroll(p_key, p_team, p_jersey, v_id, p_pos);
  return v_id;
end $$;

create or replace function pg_temp.lineup(p_team text, p_starters text, p_subs text) returns jsonb language plpgsql as $$
declare r jsonb := '[]'::jsonb; part text; f text[];
begin
  foreach part in array string_to_array(p_starters, ',') loop
    f := string_to_array(trim(part), ':');
    r := r || jsonb_build_object('player_id', pg_temp.pl(p_team, f[1]::int), 'is_starter', true,
                                 'field_position', f[2], 'jersey_number', f[1]::int);
  end loop;
  if coalesce(p_subs, '') <> '' then
    foreach part in array string_to_array(p_subs, ',') loop
      r := r || jsonb_build_object('player_id', pg_temp.pl(p_team, trim(part)::int), 'is_starter', false,
                                   'jersey_number', trim(part)::int);
    end loop;
  end if;
  return r;
end $$;

create or replace function pg_temp.callups(p_match uuid, p_team_key text, p_team uuid) returns void language plpgsql as $$
begin
  insert into public.match_callups (match_id, team_id, player_id, status)
  select p_match, p_team, s.id, 'confirmed' from seed_adult s where s.team = p_team_key;
end $$;

create or replace function pg_temp.ev(p_match uuid, p_code text, p_period int, p_minute int, p_side text,
                                      p_player uuid default null, p_payload jsonb default '{}') returns void language plpgsql as $$
begin
  insert into public.match_events (match_id, client_event_id, event_type_id, period, minute, team_side, player_id, payload)
  values (p_match, gen_random_uuid(), (select id from public.event_types where academy_id is null and code = p_code),
          p_period, p_minute, p_side, p_player, coalesce(p_payload, '{}'::jsonb));
end $$;

create or replace function pg_temp.goal(p_match uuid, p_period int, p_minute int, p_side text, p_team text,
                                        p_scorer int, p_assist int default null) returns void language plpgsql as $$
begin
  perform pg_temp.ev(p_match, 'goal', p_period, p_minute, p_side, pg_temp.pl(p_team, p_scorer),
    jsonb_strip_nulls(jsonb_build_object('own_goal', false,
      'assist_player_id', case when p_assist is not null then pg_temp.pl(p_team, p_assist) end)));
end $$;

create or replace function pg_temp.play(p_match uuid, p_minutes int, p_action text) returns void language plpgsql as $$
begin
  update public.matches set period_started_at = now() - make_interval(mins => p_minutes) where id = p_match;
  perform public.change_match_state(p_match, p_action);
end $$;

do $seed$
declare
  u_super uuid; u_admd uuid; u_admi uuid; u_dtd uuid; u_dti uuid;
  u_renzo uuid; u_kevin uuid; u_paolo uuid; u_yoshi uuid; u_carlos uuid; u_fan uuid;
  a_d uuid; a_i uuid; t_dp uuid; t_ds uuid; t_ip uuid; t_il uuid;
  m_fin uuid; m_next uuid; m_f7 uuid; c uuid; v_code text;
begin
  if exists (select 1 from auth.users where email = 'adm.dorado@sportpro.test') then
    raise notice 'Los datos de mayores y Gold ya estaban cargados: no se hizo nada.';
    return;
  end if;
  select id into u_super from auth.users where email = 'superadmin@sportpro.test';
  if u_super is null then raise exception 'Primero carga supabase/seed_pruebas.sql (falta el superadmin).'; end if;
  select id into u_fan from auth.users where email = 'hincha@sportpro.test';

  drop table if exists pg_temp.seed_adult;
  create temp table seed_adult (team text, jersey int, id uuid, primary key (team, jersey));

  -- =================== 1. Clubes Gold, administradores y DT ===================
  perform pg_temp.act(u_super);
  v_code := public.create_admin_invitation()->>'code';
  u_admd := pg_temp.new_user('adm.dorado@sportpro.test', jsonb_build_object(
    'full_name', 'Valeria Campos', 'birth_date', '1983-02-17', 'invite_code', v_code,
    'academy_name', 'Club Atlético Dorado', 'academy_city', 'Lima'));
  perform pg_temp.act(u_super);
  v_code := public.create_admin_invitation()->>'code';
  u_admi := pg_temp.new_user('adm.inca@sportpro.test', jsonb_build_object(
    'full_name', 'Hernán Villalobos', 'birth_date', '1978-10-05', 'invite_code', v_code,
    'academy_name', 'Real Inca FC', 'academy_city', 'Cusco'));
  select academy_id into a_d from public.academy_memberships where user_id = u_admd and role = 'adm';
  select academy_id into a_i from public.academy_memberships where user_id = u_admi and role = 'adm';

  -- Plan Gold (pago simulado): Dorado anual, Inca mensual
  perform pg_temp.act(u_admd);
  perform public.subscribe_academy(a_d, 'gold', 'annual');
  perform pg_temp.act(u_admi);
  perform public.subscribe_academy(a_i, 'gold', 'monthly');

  perform pg_temp.act(u_admd);
  v_code := public.create_coach_invitation(a_d)->>'code';
  u_dtd := pg_temp.new_user('dt.dorado@sportpro.test', jsonb_build_object(
    'full_name', 'Óscar Benavides', 'birth_date', '1980-07-22', 'invite_code', v_code));
  perform pg_temp.act(u_admi);
  v_code := public.create_coach_invitation(a_i)->>'code';
  u_dti := pg_temp.new_user('dt.inca@sportpro.test', jsonb_build_object(
    'full_name', 'Raúl Cornejo', 'birth_date', '1976-03-11', 'invite_code', v_code));

  -- Jugadores adultos con cuenta propia (su ficha se crea sola al registrarse)
  u_renzo  := pg_temp.new_user('jugador.renzo@sportpro.test',  '{"first_name":"Renzo","last_name":"Aliaga","birth_date":"1998-05-09","account_type":"jug"}');
  u_kevin  := pg_temp.new_user('jugador.kevin@sportpro.test',  '{"first_name":"Kevin","last_name":"Huerta","birth_date":"2001-11-23","account_type":"jug"}');
  u_carlos := pg_temp.new_user('jugador.carlos@sportpro.test', '{"first_name":"Carlos","last_name":"Prado","birth_date":"1984-01-30","account_type":"jug"}');
  u_paolo  := pg_temp.new_user('jugador.paolo@sportpro.test',  '{"first_name":"Paolo","last_name":"Quispe","birth_date":"1996-08-14","account_type":"jug"}');
  u_yoshi  := pg_temp.new_user('jugador.yoshi@sportpro.test',  '{"first_name":"Yoshiro","last_name":"Tello","birth_date":"2003-02-02","account_type":"jug"}');

  -- =================== 2. Equipos de mayores (sin edad máxima) ===================
  perform pg_temp.act(u_admd);
  insert into public.teams (academy_id, name, category, max_age, default_format_players, half_minutes)
  values (a_d, 'Dorado Primera', 'Mayores', null, 11, 45) returning id into t_dp;
  insert into public.teams (academy_id, name, category, max_age, default_format_players, half_minutes)
  values (a_d, 'Dorado Senior', 'Senior +35', null, 7, 30) returning id into t_ds;
  insert into public.team_staff (team_id, user_id, staff_role) values (t_dp, u_dtd, 'dt'), (t_ds, u_dtd, 'dt');
  perform pg_temp.act(u_admi);
  insert into public.teams (academy_id, name, category, max_age, default_format_players, half_minutes)
  values (a_i, 'Inca Primera', 'Mayores', null, 11, 45) returning id into t_ip;
  insert into public.teams (academy_id, name, category, max_age, default_format_players, half_minutes)
  values (a_i, 'Inca Libre', 'Libre', null, 7, 30) returning id into t_il;
  insert into public.team_staff (team_id, user_id, staff_role) values (t_ip, u_dti, 'dt'), (t_il, u_dti, 'dt');

  -- Dorado Primera (fútbol 11): el 9 es Kevin y el 10, Renzo (con cuenta)
  perform pg_temp.act(u_dtd);
  perform pg_temp.add_player('DP', t_dp, 1,  'Martín',   'Lazo',      date '1995-04-12', 'POR');
  perform pg_temp.add_player('DP', t_dp, 2,  'Jefferson','Ruiz',      date '1999-09-03', 'DEF');
  perform pg_temp.add_player('DP', t_dp, 3,  'Aldair',   'Ccahuana',  date '1997-12-19', 'DEF');
  perform pg_temp.add_player('DP', t_dp, 4,  'Gianfranco','Solís',    date '2000-06-07', 'DEF');
  perform pg_temp.add_player('DP', t_dp, 5,  'Rodrigo',  'Escobar',   date '1994-03-25', 'DEF');
  perform pg_temp.add_player('DP', t_dp, 6,  'Jhonatan', 'Ayala',     date '1998-01-14', 'MED');
  perform pg_temp.add_player('DP', t_dp, 7,  'Bryan',    'Saavedra',  date '2002-10-28', 'DEL');
  perform pg_temp.add_player('DP', t_dp, 8,  'Luis',     'Cabrera',   date '1996-07-08', 'MED');
  perform pg_temp.enroll('DP', t_dp, 9,  (select id from public.players where user_id = u_kevin), 'DEL');
  perform pg_temp.enroll('DP', t_dp, 10, (select id from public.players where user_id = u_renzo), 'MED');
  perform pg_temp.add_player('DP', t_dp, 11, 'Christian','Tafur',     date '2001-02-16', 'DEL');
  perform pg_temp.add_player('DP', t_dp, 12, 'Diego',    'Pinto',     date '2003-05-30', 'POR');
  perform pg_temp.add_player('DP', t_dp, 14, 'Franco',   'Medrano',   date '1999-11-11', 'MED');
  perform pg_temp.add_player('DP', t_dp, 16, 'Sergio',   'Chumpitaz', date '1997-08-21', 'DEF');

  -- Inca Primera (fútbol 11): el 9 es Yoshiro y el 10, Paolo (con cuenta)
  perform pg_temp.act(u_dti);
  perform pg_temp.add_player('IP', t_ip, 1,  'Wilmer',   'Huamaní',   date '1993-09-09', 'POR');
  perform pg_temp.add_player('IP', t_ip, 2,  'Edson',    'Condori',   date '1998-04-04', 'DEF');
  perform pg_temp.add_player('IP', t_ip, 3,  'Ronald',   'Mamani',    date '1995-12-01', 'DEF');
  perform pg_temp.add_player('IP', t_ip, 4,  'Iván',     'Ttito',     date '2000-02-22', 'DEF');
  perform pg_temp.add_player('IP', t_ip, 5,  'Percy',    'Apaza',     date '1996-06-18', 'DEF');
  perform pg_temp.add_player('IP', t_ip, 6,  'Alexis',   'Choque',    date '1999-03-27', 'MED');
  perform pg_temp.add_player('IP', t_ip, 7,  'Jean',     'Puma',      date '2002-08-05', 'DEL');
  perform pg_temp.add_player('IP', t_ip, 8,  'Hugo',     'Quispe',    date '1997-10-10', 'MED');
  perform pg_temp.enroll('IP', t_ip, 9,  (select id from public.players where user_id = u_yoshi), 'DEL');
  perform pg_temp.enroll('IP', t_ip, 10, (select id from public.players where user_id = u_paolo), 'MED');
  perform pg_temp.add_player('IP', t_ip, 11, 'Brayan',   'Ccori',     date '2001-01-19', 'DEL');
  perform pg_temp.add_player('IP', t_ip, 12, 'Elmer',    'Vilca',     date '2002-11-29', 'POR');
  perform pg_temp.add_player('IP', t_ip, 14, 'Nilton',   'Sullca',    date '1998-07-15', 'MED');
  perform pg_temp.add_player('IP', t_ip, 16, 'Abel',     'Huillca',   date '1994-05-06', 'DEF');

  -- Dorado Senior +35 (fútbol 7): el 10 es Carlos (con cuenta)
  perform pg_temp.act(u_dtd);
  perform pg_temp.add_player('DS', t_ds, 1,  'Julio',    'Rengifo',   date '1982-02-03', 'POR');
  perform pg_temp.add_player('DS', t_ds, 2,  'Manuel',   'Olivares',  date '1985-09-14', 'DEF');
  perform pg_temp.add_player('DS', t_ds, 3,  'Ernesto',  'Valle',     date '1980-12-08', 'DEF');
  perform pg_temp.add_player('DS', t_ds, 6,  'Fernando', 'Galarza',   date '1986-04-22', 'MED');
  perform pg_temp.add_player('DS', t_ds, 8,  'Alberto',  'Muñoz',     date '1983-06-17', 'MED');
  perform pg_temp.add_player('DS', t_ds, 9,  'Roberto',  'Cisneros',  date '1981-11-27', 'DEL');
  perform pg_temp.enroll('DS', t_ds, 10, (select id from public.players where user_id = u_carlos), 'MED');
  perform pg_temp.add_player('DS', t_ds, 12, 'César',    'Barrios',   date '1984-08-09', 'POR');

  -- Inca Libre (fútbol 7)
  perform pg_temp.act(u_dti);
  perform pg_temp.add_player('IL', t_il, 1,  'Teófilo',  'Ccama',     date '1990-03-03', 'POR');
  perform pg_temp.add_player('IL', t_il, 2,  'Rubén',    'Layme',     date '1992-07-21', 'DEF');
  perform pg_temp.add_player('IL', t_il, 3,  'Saúl',     'Pari',      date '1988-01-12', 'DEF');
  perform pg_temp.add_player('IL', t_il, 6,  'Gerson',   'Yupanqui',  date '1995-10-30', 'MED');
  perform pg_temp.add_player('IL', t_il, 8,  'Marco',    'Inca',      date '1993-05-24', 'MED');
  perform pg_temp.add_player('IL', t_il, 9,  'Darwin',   'Huanca',    date '1997-09-16', 'DEL');
  perform pg_temp.add_player('IL', t_il, 11, 'Omar',     'Cusi',      date '1991-12-05', 'DEL');
  perform pg_temp.add_player('IL', t_il, 12, 'Félix',    'Ayma',      date '1989-02-27', 'POR');

  -- Los jugadores con cuenta son miembros de su club
  insert into public.academy_memberships (academy_id, user_id, role) values
    (a_d, u_renzo, 'jug'), (a_d, u_kevin, 'jug'), (a_d, u_carlos, 'jug'), (a_i, u_paolo, 'jug'), (a_i, u_yoshi, 'jug');

  -- Seguidores (para ver contadores y nombres dorados en Explorar)
  if u_fan is not null then
    insert into public.follows (user_id, academy_id) values (u_fan, a_d), (u_fan, a_i);
    insert into public.player_follows (user_id, player_id)
    select u_fan, id from public.players where user_id in (u_renzo, u_paolo);
  end if;
  insert into public.player_follows (user_id, player_id) values
    (u_kevin, (select id from public.players where user_id = u_renzo)),
    (u_yoshi, (select id from public.players where user_id = u_paolo)),
    (u_renzo, (select id from public.players where user_id = u_paolo));

  -- =================== 3. Partido FINALIZADO hace 4 días: Dorado 3-1 Inca ===================
  perform pg_temp.act(u_dtd);
  c := public.challenge_create(t_dp, t_ip, 11, 45, now() + interval '2 hours', 'Estadio Dorado, Chorrillos', 'public');
  perform pg_temp.act(u_dti);
  m_fin := public.challenge_respond(c, true, null);
  perform pg_temp.act(u_dtd);
  perform pg_temp.callups(m_fin, 'DP', t_dp);
  perform public.lineup_save(m_fin, 'home', '4-3-3',
    pg_temp.lineup('DP', '1:POR,2:DEF,3:DEF,4:DEF,5:DEF,6:MED,8:MED,10:MED,7:DEL,9:DEL,11:DEL', '12,14,16'));
  perform public.lineup_submit(m_fin, 'home');
  perform pg_temp.act(u_dti);
  perform pg_temp.callups(m_fin, 'IP', t_ip);
  perform public.lineup_save(m_fin, 'away', '4-4-2',
    pg_temp.lineup('IP', '1:POR,2:DEF,3:DEF,4:DEF,5:DEF,6:MED,8:MED,10:MED,7:MED,9:DEL,11:DEL', '12,14,16'));
  perform public.lineup_submit(m_fin, 'away');
  perform pg_temp.act(null);
  perform public._lineups_lock(m_fin, true);
  perform pg_temp.act(u_dtd);
  perform public.change_match_state(m_fin, 'start');
  perform pg_temp.goal(m_fin, 1, 18, 'home', 'DP', 9, 10);
  perform pg_temp.ev(m_fin, 'yellow_card', 1, 29, 'away', pg_temp.pl('IP', 4));
  perform pg_temp.goal(m_fin, 1, 41, 'away', 'IP', 10, 9);
  perform pg_temp.play(m_fin, 45, 'halftime');
  perform public.change_match_state(m_fin, 'second_half');
  perform pg_temp.goal(m_fin, 2, 58, 'home', 'DP', 10, 7);
  perform pg_temp.ev(m_fin, 'save', 2, 70, 'away', pg_temp.pl('IP', 1));
  perform pg_temp.goal(m_fin, 2, 84, 'home', 'DP', 9, 8);
  perform pg_temp.play(m_fin, 45, 'finish');
  perform public.upsert_ai_summary(m_fin,
    'Dorado Primera venció 3-1 a Inca Primera en Chorrillos. Kevin Huerta abrió el marcador y, tras el empate de '
    || 'Paolo Quispe antes del descanso, Renzo Aliaga y otra vez Kevin sellaron la victoria en el segundo tiempo.',
    'gemini-3.6-flash');
  perform public.approve_summary(m_fin, 'public');
  -- «Mover en el tiempo» como dueño del proyecto (sin usuario: la regla de fechas acordadas no aplica)
  perform pg_temp.act(null);
  update public.matches set scheduled_at = now() - interval '4 days', started_at = now() - interval '4 days',
         finished_at = now() - interval '4 days' + interval '105 minutes' where id = m_fin;
  update public.match_summaries set approved_at = now() - interval '4 days' + interval '3 hours' where match_id = m_fin;

  -- =================== 4. Partido de MAÑANA con alineaciones confirmadas (revancha) ===================
  perform pg_temp.act(u_dti);
  c := public.challenge_create(t_ip, t_dp, 11, 45, now() + interval '1 day', 'Estadio Garcilaso, Cusco', 'public');
  perform pg_temp.act(u_dtd);
  m_next := public.challenge_respond(c, true, null);
  perform pg_temp.act(u_dti);
  perform pg_temp.callups(m_next, 'IP', t_ip);
  perform public.lineup_save(m_next, 'home', '4-3-3',
    pg_temp.lineup('IP', '1:POR,2:DEF,3:DEF,4:DEF,5:DEF,6:MED,8:MED,10:MED,7:DEL,9:DEL,11:DEL', '12,14,16'));
  perform public.lineup_submit(m_next, 'home');
  perform pg_temp.act(u_dtd);
  perform pg_temp.callups(m_next, 'DP', t_dp);
  perform public.lineup_save(m_next, 'away', '4-3-3',
    pg_temp.lineup('DP', '1:POR,2:DEF,3:DEF,4:DEF,5:DEF,6:MED,8:MED,10:MED,7:DEL,9:DEL,11:DEL', '12,14,16'));
  perform public.lineup_submit(m_next, 'away');
  perform pg_temp.act(null);
  perform public._lineups_lock(m_next, true);

  -- =================== 5. Fútbol 7 de mayores en 3 días (sin alineación) ===================
  perform pg_temp.act(u_dtd);
  c := public.challenge_create(t_ds, t_il, 7, 30, now() + interval '3 days', 'Complejo Dorado, Chorrillos', 'followers');
  perform pg_temp.act(u_dti);
  m_f7 := public.challenge_respond(c, true, null);

  perform pg_temp.act(null);
  raise notice 'Datos de mayores y Gold cargados: 2 clubes Gold, 4 equipos adultos, 9 cuentas y 3 partidos.';
end $seed$;
