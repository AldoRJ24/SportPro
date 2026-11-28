-- =====================================================================
-- SportPro · Migración 029: eliminar mi cuenta.
--   delete_my_account(): la persona borra su cuenta desde el menú ☰ del perfil.
--   No se borran filas con historia (partidos, eventos, pagos, documentos): se ANONIMIZA el perfil
--   («Cuenta eliminada»), se quitan sus accesos (roles, staff, apoderado, superadmin), se borra su
--   actividad social (seguidos, me gusta, favoritos, avisos), se ocultan sus comentarios y se
--   desactiva el usuario de Auth (correo liberado para registrarse de nuevo, sin contraseña,
--   bloqueado y sin sesiones). Su ficha de jugador, si tenía, queda en el equipo sin cuenta.
--   Si es el único administrador activo de una academia, primero debe nombrar a otro.
-- Cómo ejecutarla: Supabase Dashboard → SQL Editor → pegar TODO → Run.
-- =====================================================================
begin;

create or replace function public.delete_my_account()
returns void language plpgsql security definer set search_path = public as $fn$
declare
  v_uid   uuid := auth.uid();
  v_email text;
  v_lonely text;
begin
  if v_uid is null then raise exception 'Inicia sesión para eliminar tu cuenta'; end if;

  -- Una academia no puede quedarse sin administrador
  select a.name into v_lonely
    from public.academy_memberships m join public.academies a on a.id = m.academy_id
   where m.user_id = v_uid and m.role = 'adm' and m.status = 'active'
     and not exists (select 1 from public.academy_memberships o
                      where o.academy_id = m.academy_id and o.role = 'adm' and o.status = 'active' and o.user_id <> v_uid)
   limit 1;
  if v_lonely is not null then
    raise exception 'Eres el único administrador de «%». Primero invita a otro administrador.', v_lonely;
  end if;

  perform public.log_audit('account_deleted', 'profile', v_uid, jsonb_build_object(
    'teams_staff', (select coalesce(jsonb_agg(team_id), '[]'::jsonb) from public.team_staff where user_id = v_uid),
    'children', (select coalesce(jsonb_agg(player_id), '[]'::jsonb) from public.guardian_player_links
                  where guardian_user_id = v_uid and status = 'approved')));

  -- Accesos
  update public.academy_memberships set status = 'revoked' where user_id = v_uid and status <> 'revoked';
  delete from public.team_staff where user_id = v_uid;
  update public.guardian_player_links set status = 'revoked', decided_at = now()
   where guardian_user_id = v_uid and status in ('pending', 'approved');
  delete from public.platform_admins where user_id = v_uid;
  update public.players set user_id = null, updated_at = now() where user_id = v_uid;

  -- Actividad social y avisos
  delete from public.follows where user_id = v_uid;
  delete from public.player_follows where user_id = v_uid;
  delete from public.post_likes where user_id = v_uid;
  delete from public.post_comment_likes where user_id = v_uid;
  delete from public.match_favorites where user_id = v_uid;
  delete from public.team_favorites where user_id = v_uid;
  delete from public.notifications where user_id = v_uid;
  delete from public.notification_prefs where user_id = v_uid;
  update public.post_comments set deleted_at = now(), deleted_by = v_uid
   where user_id = v_uid and deleted_at is null;

  -- Perfil anónimo
  update public.profiles
     set full_name = 'Cuenta eliminada', avatar_path = null, birth_date = null, guardian_code = null, updated_at = now()
   where id = v_uid;

  -- Usuario de Auth: correo liberado, sin contraseña, bloqueado y sin sesiones
  v_email := 'eliminada-' || v_uid::text || '@cuenta-eliminada.invalid';
  update auth.users
     set email = v_email, phone = null, encrypted_password = '', banned_until = 'infinity',
         raw_user_meta_data = '{}'::jsonb, email_change = '', email_change_token_new = '', recovery_token = ''
   where id = v_uid;
  update auth.identities set identity_data = jsonb_build_object('sub', v_uid::text, 'email', v_email)
   where user_id = v_uid;
  delete from auth.sessions where user_id = v_uid;
end
$fn$;

revoke execute on function public.delete_my_account() from public, anon;
grant execute on function public.delete_my_account() to authenticated;

commit;
