# Revisión final de seguridad

Revisión hecha el 16 de noviembre de 2026 sobre la rama `rebuild/sportpro-v2`, con las 13 migraciones aplicadas en un Postgres local.

## Resumen

| Área | Resultado |
|---|---|
| Claves en el repositorio y en el historial de git | Sin claves secretas |
| Row Level Security | Activado en las 35 tablas |
| Permisos del rol anónimo | Ninguno sobre tablas; una sola función permitida |
| Hallazgos | 3, todos corregidos en la migración 013 |

## 1. Claves

Se buscaron patrones de claves en los archivos versionados y en todo el historial de git.

- **Archivos actuales:** no hay ninguna clave, ni URL de proyecto, ni contraseña.
- **Historial:** aparece una clave en un commit antiguo de octubre de 2026 (archivo `SupabaseClient.kt` de la primera versión). Se comprobó su tipo: es la clave **anónima**, que es pública por diseño. No da acceso por sí sola; los datos los protege RLS. No hay ninguna clave secreta, `service_role`, contraseña de Postgres ni clave de Gemini en el historial.
- **Cómo llegan las claves a la app:** `app/build.gradle.kts` lee `SUPABASE_URL` y `SUPABASE_PUBLISHABLE_KEY` de `local.properties`, que está en `.gitignore`.
- **Clave de Gemini:** la Edge Function la lee de sus secretos (`GEMINI_API_KEY`). No está en el código.

Recomendación: si el proyecto de Supabase actual es el mismo que usaba aquella primera versión, conviene rotar la clave anónima antigua desde **Project Settings → API**. No es urgente, porque esa clave es pública, pero deja el historial sin ninguna clave vigente.

## 2. Auditoría automática del esquema

`supabase/test/security_audit.sql` revisa el catálogo de Postgres después de aplicar las migraciones. Falla si alguna regla no se cumple. Lo ejecuta `supabase/test/run_local.sh`.

| # | Regla | Estado |
|---|---|---|
| 1 | Todas las tablas de `public` tienen RLS activado | OK |
| 2 | El rol anónimo no tiene permisos sobre ninguna tabla | OK |
| 3 | El rol anónimo no tiene permisos sobre ninguna columna | OK |
| 4 | El rol anónimo solo puede ejecutar `check_invitation` y las 4 funciones del árbitro | OK |
| 4b | Nadie lee ni escribe directo los códigos del árbitro | OK |
| 5 | Un usuario con sesión no tiene `TRUNCATE`, `TRIGGER` ni `REFERENCES` | OK |
| 6 | Las tablas sensibles solo se escriben por funciones | OK |
| 7 | No hay permiso de borrado sobre jugadores, plantel, partidos ni eventos | OK |
| 8 | Toda función `SECURITY DEFINER` fija su `search_path` | OK |
| 9 | Las funciones internas y de trigger no son ejecutables desde la app | OK |
| 10 | El bucket `documents` es privado | OK |
| 11 | No hay políticas de modificación ni borrado sobre los documentos | OK |

`check_invitation` es una excepción a propósito: valida un código de invitación en la pantalla de registro, antes de que exista una sesión. Solo devuelve si el código es válido y a qué academia corresponde.

La segunda excepción son las cuatro funciones de la página del árbitro (migración 016, posterior a esta revisión): `referee_match`, `referee_record_event`, `referee_change_state` y `referee_void_event`. Ver la sección 5.

## 3. Hallazgos y correcciones

### Hallazgo 1: permisos de más en `invitations` y `notifications`

- **Qué pasaba.** Estas dos tablas, creadas en la migración 003, nunca recibieron el `revoke` inicial. Supabase otorga por defecto todos los permisos de tabla a los roles `anon` y `authenticated`.
- **Impacto real.** RLS impedía que el rol anónimo leyera filas, así que no hubo fuga de datos. Pero un usuario con sesión podía cambiar el título o el texto de sus propias notificaciones, no solo marcarlas como leídas.
- **Corrección.** Migración 013: se revocan todos los permisos y se otorga solo lectura; en `notifications`, además, actualizar únicamente la columna `read_at`.

### Hallazgo 2: un administrador podía cambiar el estado de su academia

- **Qué pasaba.** La política de actualización de `academies` permite al administrador editar su academia, y la columna `status` estaba entre las editables.
- **Impacto real.** Una academia suspendida por el superadmin podía volver a marcarse como verificada por su propio administrador. Se reprodujo en la base local antes de corregirlo.
- **Corrección.** Migración 013: un trigger rechaza cualquier cambio de estado que no venga del superadmin.

### Hallazgo 3: funciones internas ejecutables por el rol anónimo

- **Qué pasaba.** Algunas funciones auxiliares y de trigger creadas después de la migración 001 conservaban el permiso de ejecución por defecto.
- **Impacto real.** Bajo: no devolvían datos sensibles y las funciones de trigger no se pueden invocar de forma útil. Aun así, eran superficie expuesta sin motivo.
- **Corrección.** Migración 013: se les quita el permiso.

Además, en la migración 012 se había cerrado otro hueco encontrado al trabajar el plantel: la app tenía permiso de borrado sobre `team_players` y podía dar de baja sin motivo.

## 4. Revisión de las tablas nuevas

Tablas agregadas en las migraciones 008 a 011, con su política de lectura. Ninguna acepta escrituras directas.

| Tabla | Quién puede leer |
|---|---|
| `fee_plans`, `fee_players`, `fee_charges` | El DT o administrador del equipo, y quien paga por ese jugador |
| `fee_payments` | Quien puede leer el cobro al que pertenece |
| `player_documents` | Quien sube (apoderado o jugador adulto), el staff de un equipo donde el jugador está activo y el administrador de esa academia |
| `notification_prefs` | Solo su dueño |
| `tryouts` | Cualquier usuario si el aviso está abierto y la academia verificada; quien lo gestiona; quien se inscribió |
| `tryout_applications` | Quien envió la inscripción y quien gestiona el aviso |
| `match_favorites` (migración 014, posterior a esta revisión) | Solo su dueño |
| `posts` (migración 031) | Quien puede ver la publicación según su audiencia |
| `post_media`, `post_saves`, `post_reports`, `profile_follows` (migración 031) | Nadie directo: solo por funciones |
| `user_blocks`, `post_mentions`, `post_hashtags`, `stories`, `story_views`, `device_tokens`, `push_config` (034 y 035) | Nadie directo: solo por funciones |

Cada política está cubierta por la prueba de humo con casos de «quién ve» y «quién no ve», incluido un usuario ajeno a la academia.

## 5. Página del árbitro sin cuenta (migración 016)

El árbitro registra el partido desde una página web sin crear cuenta. Es la decisión de seguridad más delicada del proyecto, así que se documenta aparte.

| Medida | Detalle |
|---|---|
| Código secreto | 64 caracteres hexadecimales al azar (244 bits). Solo sirve para un partido |
| Código fuera de los registros | Va después de `#` en el enlace: el navegador no lo envía al servidor de la página ni a otras páginas |
| Vencimiento | Deja de servir 3 horas después de terminar el partido |
| Control del DT | Puede generar un código nuevo (el anterior deja de servir al instante) o desactivarlo |
| Superficie mínima | La página no lee tablas. Solo llama a 4 funciones que validan el código y hacen una acción concreta |
| Mismas reglas | Los triggers de `match_events` validan tipo, equipo y jugador; iniciar exige alineaciones completas |
| Privacidad | Los menores aparecen como «Nombre I.»; no se muestran fotos |
| Trazabilidad | Cada acción va a `audit_log` con el enlace usado; anular exige motivo y guarda la versión anterior |
| Cabeceras web | `no-referrer`, `noindex`, sin incrustar en otras páginas y solo conexiones a Supabase |

**Riesgo aceptado:** quien obtenga el QR puede registrar eventos de ese partido hasta que el DT lo cambie o lo desactive. Se aceptó porque el usuario pidió que el árbitro no necesite cuenta; el daño queda limitado a un solo partido y todo lo que haga queda trazado y se puede anular.

### Manos libres en vivo (Gemini Live)

| Medida | Detalle |
|---|---|
| Clave protegida | `GEMINI_API_KEY` solo vive en el servidor. El celular recibe un permiso de un solo uso: 1 minuto para conectarse y 10 de duración |
| Permiso acotado | Modelo, instrucciones y acciones van fijados por el servidor; el cliente no puede cambiarlos |
| Acceso | La función exige sesión y que el plan incluya el asistente (`voice_access`) |
| Sin escritura directa | Ninguna acción de la IA escribe en la base: crear pasa por las mismas funciones del formulario |
| Micrófono | Se suelta al salir o pasar a segundo plano, y se pausa tras 2 minutos sin voz |

**Riesgo aceptado:** la capa gratuita permite a Google usar el contenido para mejorar sus productos. Se aceptó porque los datos son simulados y de uso institucional.

### Publicaciones y perfiles públicos (migraciones 031 a 033)

| Medida | Detalle |
|---|---|
| Quién publica | Solo administradores y entrenadores, mayores de edad, y solo en nombre de su club (`can_publish_as`). El superadmin no |
| Quién ve | `can_view_post` decide por audiencia: todos, seguidores, club o equipo. La usan las listas, Realtime y Storage |
| Archivos | Bucket privado, 20 MB, solo JPEG y MP4. No se modifican ni se borran una vez publicados |
| Ubicación | Las fotos se vuelven a crear y los videos se vuelven a empaquetar sin el GPS |
| Menores | Para subir fotos o video hay que declarar que se tiene autorización (queda en `media_consent` y en la auditoría). De un menor solo sale «Nombre I.»; su foto y su descripción, solo para su club |
| Guardados | Nadie los lee salvo su dueño, ni siquiera el autor |
| Perfil público | Sin correo, teléfono ni fecha de nacimiento. De un apoderado no se publica el club de su hijo |
| Moderación | Filtro de palabras, reportes (3 personas la retiran), edición con historial; nada se borra de la base |

**Límite conocido:** la autorización es una declaración de quien publica; la app no puede comprobarla.

### Bloqueos, menciones, historias y push (migraciones 034 y 035)

| Medida | Detalle |
|---|---|
| Bloqueo | Se aplica en `can_view_post`, `can_view_story`, perfiles, búsqueda, seguidores, comentarios y avisos. Nadie sabe quién lo bloqueó |
| Menciones | El aviso no lleva el texto: la persona mencionada podría no tener permiso para verlo. A un menor solo lo menciona alguien de su club |
| Nombre de usuario | El de un menor usa su primer nombre y una inicial |
| Búsqueda de personas | Solo cargos de club o gente de mi club. Los apoderados no aparecen para extraños |
| Historias | Mismas audiencias y autorización que las publicaciones; solo el autor ve quién las vio |
| Push | Firebase recibe solo el id y el tipo. `device_tokens` no se lee desde la app; `push_claim` solo lo ejecuta el servidor |
| Pantalla bloqueada | Convocatorias, vínculos, documentos y pagos muestran un texto genérico |
| Cuenta de servicio | Solo en los secretos de Supabase. `google-services.json` y las claves están en `.gitignore` |

**Aviso:** las dos funciones `send-push` y `voice-live-token` tienen «Verify JWT» desactivado a propósito; cada una valida por su cuenta.

### Mensajes directos (migración 036)

| Medida | Detalle |
|---|---|
| Quién escribe | Adultos con rol de administrador, entrenador o apoderado. Jugadores y anónimos, no |
| Entre clubes | Solicitud: un texto, sin archivos, hasta que se acepte. Dos apoderados de clubes distintos no pueden |
| Quién lee | Solo las dos personas (RLS con `is_chat_member`). Desde la app, el superadmin tampoco |
| Escritura | Las tablas no se escriben desde la app: solo por funciones. Máximo 30 mensajes por minuto |
| Archivos | Bucket privado `chat-media`, 20 MB, JPEG, MP4 y audio MP4. Los abren las dos personas con enlaces temporales |
| Ubicación | Fotos y videos pasan por la misma limpieza de GPS que las publicaciones |
| Publicación compartida | Quien la recibe solo la ve si `can_view_post` se lo permite |
| Anular envío | El contenido sale del chat y queda en `message_trash`, que nadie lee desde la app |
| Reportes | Copia del texto reportado, auditoría y aviso al superadmin sin el contenido |
| Push | Google recibe solo el id. Con el celular bloqueado se muestra un texto genérico |

**Límites conocidos:** sin cifrado de extremo a extremo, y los reportes se revisan desde el panel de Supabase.

### Invitados y enlaces (migraciones 037 y 038)

| Medida | Detalle |
|---|---|
| Tablas | anon sigue sin permisos sobre ninguna; solo ejecuta una lista cerrada de funciones (la auditoría la comprueba) |
| Publicaciones | Solo audiencia «Todos» de clubes verificados. Los archivos, por política de solo lectura en `post-media` |
| Personas | Solo adultos con cargo en un club. Apoderados y jugadores, no |
| Partidos | Solo los públicos, sin sede, alineación ni minuto a minuto |
| No ve | Comentarios, historias, mensajes, códigos de equipo |
| No hace | Nada que escriba: el servidor lo rechaza aunque la app fallara |
| Página del enlace | Clave publicable, texto con `textContent`, CSP cerrada y sin indexar |

**Riesgo aceptado:** lo publicado para «Todos» lo puede ver cualquiera en internet. Un resumen público nombra a menores como «Nombre I.».

### Mensualidades automáticas y listas (migración 039)

| Medida | Detalle |
|---|---|
| Crear cobros | Solo funciones internas; la app no puede ejecutarlas. `fee_sync_mine` toca únicamente a los jugadores por los que esa persona paga |
| Aviso | Apoderado aprobado o jugador mayor de edad |
| Seguidores | Cada quien ve solo sus listas: las de otro revelarían a qué equipos van sus hijos |
| Partidos | Seguir a alguien no amplía lo que se puede ver: manda `can_view_match` |

### Actualizaciones de la app

| Medida | Detalle |
|---|---|
| Origen fijo | Solo el repositorio del proyecto; la etiqueta y el nombre del archivo no pueden apuntar a otra parte |
| Integridad | SHA-256, paquete, número de versión y misma firma antes de instalar; Android la vuelve a comprobar |
| Firma | Se genera en la PC con contraseña aleatoria; `keystore.properties` está en `.gitignore` |
| Claves en el APK | Solo la URL y la clave publicable de Supabase, pensadas para ser públicas |

**Riesgo aceptado:** quien controle la cuenta de GitHub puede publicar un `version.json`, pero no un APK que se instale sin la firma. Conviene activar la verificación en dos pasos.

## 6. Límites de esta revisión

- **Entorno local.** La auditoría corre sobre un Postgres que imita lo mínimo de Supabase. Los permisos por defecto se configuraron igual que en Supabase, pero la comprobación definitiva es ejecutar la migración 013 en el proyecto real.
- **No es una prueba de penetración.** Se revisaron permisos, políticas y flujos; no se atacó la app ni la red.
- **Configuración del panel.** No se revisaron ajustes que viven fuera del repositorio, como los proveedores de inicio de sesión activos o los límites de envío de correo.

## 7. Cómo repetir la revisión

Con Docker Desktop abierto, desde Git Bash:

```bash
bash supabase/test/run_local.sh
```

La salida debe terminar con `AUDITORÍA DE SEGURIDAD: SIN HALLAZGOS` y `TODAS LAS PRUEBAS PASARON`.

Para comprobarlo en el proyecto real, ejecuta estas tres consultas en el **SQL Editor** de Supabase después de aplicar la migración 013. Las tres deben devolver cero filas.

Tablas sin RLS:

```sql
select c.relname
from pg_class c join pg_namespace n on n.oid = c.relnamespace
where n.nspname = 'public' and c.relkind = 'r' and not c.relrowsecurity;
```

Permisos del rol anónimo sobre tablas:

```sql
select table_name, privilege_type
from information_schema.role_table_grants
where grantee = 'anon' and table_schema = 'public';
```

Funciones que el rol anónimo puede ejecutar, aparte de las permitidas:

```sql
select p.proname
from pg_proc p join pg_namespace n on n.oid = p.pronamespace
where n.nspname = 'public'
  and has_function_privilege('anon', p.oid, 'execute')
  and p.proname not in ('check_invitation', 'referee_match', 'referee_record_event',
                        'referee_change_state', 'referee_void_event');
```
