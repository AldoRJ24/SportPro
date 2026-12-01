# SportPro

App Android para academias de fútbol de menores. Reúne en un solo lugar la gestión de la academia, el registro del partido en vivo y la comunicación con las familias, cuidando especialmente los datos de los menores.

Proyecto universitario. Todo lo que aparece en la app funciona con datos reales en el servidor; las mensualidades son simuladas (se registran pagos hechos fuera de la app, no se mueve dinero).

## Qué hace

- **Academia:** el superadmin invita administradores; el administrador crea equipos e invita entrenadores (DT) con un código QR.
- **Familias y menores:** el apoderado crea el perfil de sus hijos menores de 13 años. Un jugador de 13 a 17 no puede usar la app hasta que su apoderado apruebe el vínculo.
- **Equipos:** el DT invita jugadores con el QR del equipo, acepta solicitudes, asigna dorsal y posición, y da de baja con motivo.
- **Partidos:** crear partido (rival registrado o externo), convocatoria, formación y alineación automática.
- **Partido en vivo:** registro de un evento en 3 toques, reloj compartido entre celulares, tiempo real y funcionamiento sin conexión sin duplicar eventos.
- **Correcciones:** corregir o anular un evento con motivo; nada se borra.
- **Resumen con IA:** al terminar, la IA redacta un borrador solo con los eventos registrados. El DT lo revisa, lo edita y lo publica.
- **Red social:** publicaciones de texto, fotos o video con audiencia, me gusta, comentarios moderados y guardados privados; perfiles públicos y burbujas «en vivo».
- **Invitados:** mirar la comunidad sin cuenta (publicaciones para todos, clubes, entrenadores y partidos públicos) y compartir publicaciones con un enlace.
- **Mensajes directos:** chat privado entre administradores, entrenadores y apoderados, con texto, fotos, videos, notas de voz y publicaciones compartidas.
- **Mensualidades (simuladas):** el DT elige quién paga, la familia informa el pago y el administrador lo confirma.
- **Documentos:** DNI, ficha médica, seguro y autorización de viaje en un almacenamiento privado, con aprobación del DT o el administrador.
- **Notificaciones:** en tiempo real, con ajustes por categoría; al tocarlas abren su pantalla.

## Instalar y actualizar

Descarga el APK de la [última versión](https://github.com/AldoRJ24/SportPro/releases/latest). La app avisa y se actualiza sola. Para publicar una versión: [docs/publicar-apk.md](docs/publicar-apk.md).

## Capturas

> Reemplaza cada línea por la imagen correspondiente (por ejemplo `![Inicio](docs/img/inicio.png)`).

| Inicio y feed | Partido en vivo | Registro en 3 toques |
|---|---|---|
| _captura pendiente_ | _captura pendiente_ | _captura pendiente_ |

| Alineación | Resumen con IA | Mensualidades |
|---|---|---|
| _captura pendiente_ | _captura pendiente_ | _captura pendiente_ |

| Documentos | Avisos de pruebas (retirado) | Notificaciones |
|---|---|---|
| _captura pendiente_ | _captura pendiente_ | _captura pendiente_ |

## Stack

| Parte | Tecnología |
|---|---|
| App | Kotlin 2.4.0, Jetpack Compose (BOM 2026.02.01, Material 3), Navigation Compose 2.10.2 con rutas tipadas |
| Compilación | Android Gradle Plugin 9.4.1, Gradle 9.6.0, `minSdk` 29 |
| Cliente de datos | supabase-kt 3.8.0 (Auth, PostgREST, Realtime, Storage, Functions) sobre Ktor OkHttp 3.5.1 |
| QR | ZXing 3.5.4 para generar y el escáner de Google Play services para leer |
| Servidor | Supabase: PostgreSQL con Row Level Security, funciones `SECURITY DEFINER`, triggers, Realtime y Storage |
| IA | Edge Function en Deno que llama a Gemini; la clave vive solo en el servidor |
| Pruebas | JUnit 4 para la lógica pura; SQL en un Postgres desechable con Docker |

## Arquitectura

La app sigue el patrón MVVM: cada pantalla observa el estado de su ViewModel, y el ViewModel pide los datos a un repositorio. Los repositorios son la única capa que habla con Supabase.

```mermaid
flowchart LR
    subgraph App["App Android"]
        UI["Pantallas Compose"] --> VM["ViewModels (StateFlow)"]
        VM --> REPO["Repositorios"]
        VM --> QUEUE["Cola sin conexión"]
        QUEUE --> REPO
    end

    subgraph Supabase
        AUTH["Auth"]
        API["PostgREST: tablas y funciones"]
        RT["Realtime"]
        ST["Storage"]
        EF["Edge Function: resumen con IA"]
        DB[("PostgreSQL + RLS + triggers")]
    end

    REPO --> AUTH
    REPO --> API
    REPO --> ST
    REPO --> EF
    RT -- "cambios en vivo" --> REPO
    API --> DB
    RT --- DB
    EF --> DB
    EF --> GEMINI["Gemini"]
```

Ideas principales:

- **Las reglas viven en el servidor.** Cada permiso y cada regla de negocio se valida en SQL. La app valida solo para mostrar un mensaje claro antes de enviar.
- **Lo calculado no se guarda.** El marcador, las estadísticas, el minuto del partido, los jugadores en cancha y el estado «vencido» de un cobro se calculan a partir de los datos base, así nunca se contradicen.
- **Nada se borra.** Los eventos se anulan, los pagos se anulan, los jugadores se dan de baja y los documentos se reemplazan; siempre con motivo y registro en la bitácora de auditoría.

Carpetas del código (`app/src/main/java/com/sportpro/app/`):

| Carpeta | Contenido |
|---|---|
| `core/` | Contenedor de dependencias, acceso a textos y enlaces de invitación y de equipo |
| `core/data/` | Modelos y lógica pura (posiciones, reloj, mensualidades, documentos, pruebas) |
| `core/data/repo/` | Repositorios: la única capa que llama a Supabase |
| `core/data/offline/` | Cola de eventos sin conexión |
| `ui/<pantalla>/` | Pantallas Compose y sus ViewModels |
| `ui/components/` | Componentes compartidos |

## Instalación

### 1. Requisitos

- Android Studio reciente y un celular o emulador con Android 10 o superior.
- Un proyecto de Supabase.
- Docker Desktop, solo si quieres correr las pruebas de SQL en tu PC.

### 2. Clonar y configurar la app

```bash
git clone https://github.com/AldoRJ24/SportPro.git
```

Crea el archivo `local.properties` en la raíz del proyecto con estas dos líneas:

```properties
SUPABASE_URL=https://<id-del-proyecto>.supabase.co
SUPABASE_PUBLISHABLE_KEY=<clave publicable>
REFEREE_WEB_URL=<dirección de la página del árbitro en Vercel>
```

Ambos valores están en Supabase → **Project Settings → API**. Usa siempre la clave **publicable**. La clave secreta y la contraseña de la base de datos no van en este archivo ni en ningún otro del proyecto. `local.properties` está en `.gitignore` y no se sube.

### 3. Base de datos

En Supabase → **SQL Editor**, ejecuta las migraciones de `supabase/migrations/` **una por una y en este orden**. Cada archivo es transaccional: si algo falla, no se aplica nada.

| # | Archivo | Contenido |
|---|---|---|
| 001 | `20261107000000_sportpro_core.sql` | Núcleo: academias, equipos, jugadores, partidos, eventos, resumen con IA, auditoría y RLS |
| 002 | `20261107120000_positions_formations.sql` | Posiciones, formaciones y la regla de un arquero titular |
| 003 | `20261107150000_accounts_invites_guardians.sql` | Tipos de cuenta, invitaciones, vínculo apoderado–menor y notificaciones |
| 004 | `20261107170000_avatars.sql` | Foto de perfil |
| 005 | `20261107180000_academy_logo.sql` | Foto de la academia, heredada por sus equipos |
| 006 | `20261107190000_feed_posts.sql` | Feed: me gusta y comentarios moderados |
| 007 | `20261107200000_team_join.sql` | Unirse a un equipo con código |
| 008 | `20261115100000_fees.sql` | Mensualidades simuladas |
| 009 | `20261115110000_documents.sql` | Documentos del jugador en un bucket privado |
| 010 | `20261116100000_notification_prefs.sql` | Ajustes de notificaciones y avisos de convocatoria y partido en vivo |
| 011 | `20261116110000_tryouts.sql` | Avisos de pruebas e inscripciones |
| 012 | `20261116120000_roster_admin.sql` | Dorsal y baja de jugadores con motivo |
| 013 | `20261116130000_security_hardening.sql` | Cierre de huecos de la revisión final de seguridad |
| 014 | `20261117100000_match_favorites.sql` | Partidos favoritos y lista «mis partidos» |
| 015 | `20261117110000_match_challenges.sql` | Desafíos entre equipos de distintas academias |
| 016 | `20261117120000_referee_links.sql` | QR del árbitro: registro desde una página web sin cuenta |
| 017 | `20261117130000_lineup_flow.sql` | Alineaciones de partidos acordados: envío, plazo, autocompletado y confirmación |
| 030 | `20261129100000_team_photos.sql` | Fotos de clubes y equipos |
| 031 | `20261129110000_social_posts.sql` | Publicaciones libres con fotos y video, audiencias, guardados y reportes |
| 032 | `20261129120000_public_profiles.sql` | Perfiles públicos, descripción, seguir personas y franja en vivo |
| 033 | `20261129130000_player_bio.sql` | Descripción en la ficha del jugador |
| 034 | `20261130100000_social_plus.sql` | Bloqueos, nombres de usuario, menciones, hashtags y avisos sociales |
| 035 | `20261130110000_stories_push.sql` | Historias de 24 horas y notificaciones push |
| 036 | `20261130120000_direct_messages.sql` | Mensajes directos entre dos personas, solicitudes y bucket privado de archivos |
| 037 | `20261130130000_guest_access.sql` | Entrar como invitado: lectura pública sin cuenta y enlaces de publicaciones |
| 038 | `20261130140000_guest_matches_no_venue.sql` | Un invitado nunca ve la sede de un partido |
| 039 | `20261130150000_matches_fees_follow_lists.sql` | Partidos de las personas que sigo, avisos de mensualidad y listas de seguidores |

Las migraciones 002 a 017 se pueden volver a ejecutar sin romper nada.

**Tarea programada (recomendado).** La migración 017 confirma las alineaciones 1 hora antes de cada partido acordado. Para que ocurra a la hora exacta, activa **pg_cron** en Supabase → **Database → Extensions** y vuelve a ejecutar la 017. Sin pg_cron también funciona, pero la confirmación (y sus avisos) ocurre recién cuando alguien abre el partido.

### 4. Autenticación

1. **Authentication → URL Configuration → Redirect URLs:** agrega `sportpro://auth-callback`.
2. **Authentication → Email Templates → Confirm signup:** pega el contenido de `supabase/email/confirm_signup.html`.

### 5. Edge Function del resumen con IA

1. **Edge Functions → Deploy a new function → Via Editor.** Nombre: `generate-match-summary`. Pega `supabase/functions/generate-match-summary/index.ts`.
2. Desactiva **Verify JWT**: la función valida al usuario por su cuenta.
3. En **Edge Functions → Secrets** crea estos secretos:

| Secreto | Para qué |
|---|---|
| `GEMINI_API_KEY` | Clave de Google AI Studio |
| `GEMINI_MODEL` | Opcional. Modelo del resumen y del modo por turnos; por defecto `gemini-3.6-flash`. No poner aquí un modelo Live |
| `GEMINI_LIVE_MODEL` | Opcional. Modelo del modo manos libres en vivo (función `voice-live-token`); por defecto `gemini-3.8-live` |
| `FIREBASE_SERVICE_ACCOUNT` | Opcional. Envío de push (función `send-push`). Pasos en [docs/push-firebase.md](docs/push-firebase.md) |

Los valores se escriben solo en esa pantalla de Supabase. No van en el código ni en el repositorio.

### 6. Primer superadmin y datos de demo

1. Regístrate desde la app con tu cuenta principal.
2. En el **SQL Editor**, conviértela en superadmin:

```sql
insert into public.platform_admins (user_id)
select id from auth.users where email = 'tu-correo@ejemplo.com';
```

3. Opcional: `supabase/seed_demo.sql` crea una academia de demostración con datos ficticios. Edita los dos correos del inicio del archivo antes de ejecutarlo.

### 7. Ejecutar

En Android Studio: **Sync Project with Gradle Files** y luego **Run**. Si la app muestra «Falta configuración», revisa `local.properties` y vuelve a sincronizar.

## Roles

| Rol | Cómo se obtiene | Qué puede hacer |
|---|---|---|
| Superadmin | Se inserta a mano en la base de datos | Invitar administradores. Es el único que puede cambiar el estado de una academia (verificada o suspendida); hoy se hace desde el SQL Editor, no hay pantalla |
| Administrador | Invitación del superadmin (`ADM-…`) | Crear equipos, invitar y asignar DT, fijar mensualidades y confirmar pagos, foto de la academia |
| DT | Invitación del administrador (`DT-…`) | Plantel, partidos, registro en vivo, correcciones, resumen con IA, revisar documentos, publicar pruebas |
| Operador | Lo designa el DT para un partido | Registrar eventos de ese partido mientras está en juego |
| Apoderado | Registro libre (18 años o más) | Crear y vincular a sus hijos, responder convocatorias, pagar, subir documentos, inscribir a pruebas |
| Jugador | Registro libre (13 años o más) | Ver sus partidos y estadísticas; si es menor, solo tras la aprobación de su apoderado |

Nadie puede darse a sí mismo un rol: el tipo de cuenta lo fija el servidor al registrarse y los roles de administrador y DT exigen una invitación válida.

## Seguridad y privacidad

- **Claves:** en el APK y en el repositorio solo va la clave publicable, leída de `local.properties` mediante `BuildConfig`. La clave secreta, `service_role`, la contraseña de Postgres y la clave de Gemini nunca salen del servidor.
- **Row Level Security** en las 71 tablas. El rol anónimo no tiene permisos sobre ninguna tabla y solo ejecuta una lista cerrada de funciones: validar una invitación, las cuatro de la página del árbitro (exigen el código secreto del QR) y las de lectura de invitado (migración 037).
- **Escritura por funciones:** las tablas sensibles (pagos, documentos, notificaciones, inscripciones, auditoría) no aceptan escrituras directas; solo funciones del servidor que validan permisos.
- **Menores:** aparecen como «Nombre I.» para quien no es su apoderado ni su staff, no tienen foto, sus datos sensibles están en una tabla aparte y la IA solo recibe seudónimos (`J1`, `R1`…).
- **Documentos:** bucket privado; cada archivo se abre con una URL firmada que vence en 5 minutos.
- **Trazabilidad:** toda acción importante queda en `audit_log`.

El detalle de la revisión final está en [docs/seguridad.md](docs/seguridad.md).

## Pruebas

Tests unitarios de la lógica pura (230 tests, sin red ni emulador):

```bash
./gradlew.bat testDebugUnitTest
```

Pruebas de SQL (auditoría de seguridad de 17 reglas y prueba de humo de 765 checks). Con Docker Desktop abierto y desde Git Bash:

```bash
bash supabase/test/run_local.sh
```

El script levanta un Postgres desechable, aplica las 39 migraciones dos veces para comprobar que son repetibles, audita los permisos y recorre los flujos completos con usuarios de prueba ficticios. No toca el proyecto real de Supabase.

## Documentación

| Documento | Contenido |
|---|---|
| [docs/modelo-de-datos.md](docs/modelo-de-datos.md) | Las 71 tablas y qué guarda cada una |
| [docs/partido-en-vivo.md](docs/partido-en-vivo.md) | Flujo del partido: reloj, registro, tiempo real y modo sin conexión |
| [docs/decisiones-tecnicas.md](docs/decisiones-tecnicas.md) | Decisiones de diseño y sus motivos |
| [referee-web/README.md](referee-web/README.md) | Página web del árbitro: cómo publicarla en Vercel y cómo se usa |
| [docs/seguridad.md](docs/seguridad.md) | Revisión final de seguridad y sus hallazgos |
| [docs/manual-de-usuario.md](docs/manual-de-usuario.md) | Manual de uso por rol y guion de demostración |

`DISEÑO_TECNICO_W7.md` es el diseño preliminar de la semana 7 y se conserva como antecedente; la implementación final es la descrita en `docs/`.

## Limitaciones conocidas

- **Notificaciones push:** con la app cerrada llegan por Firebase; hace falta Google Play Services en el celular.
- **Mensajes:** no van cifrados de extremo a extremo. Los reportes se revisan desde el panel de Supabase; la app todavía no tiene esa pantalla.
- **Mensualidades:** son un registro de pagos hechos por fuera; no hay pasarela de pago.
- **Idioma:** la interfaz está solo en español.
