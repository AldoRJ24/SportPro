# Datos de prueba

`supabase/seed_pruebas.sql` llena Supabase con un escenario completo y **ficticio** para probar la app con 2 celulares. Ningún dato es de una persona real.

## Cómo cargarlo

1. Supabase → **SQL Editor** → **New query**.
2. Pega todo `supabase/seed_pruebas.sql` y pulsa **Run**.
3. Debe terminar con el aviso «Datos de prueba cargados».

Si las cuentas ya existen, el script no hace nada (no duplica). Todo ocurre en una sola transacción: si algo falla, no queda nada a medias.

Antes de dárselo al usuario se prueba en local: `bash supabase/test/run_seed_local.sh` (carga el seed dos veces y hace 35 comprobaciones entrando como cada usuario).

## Cuentas

La contraseña de **todas** es `12345678`.

| Correo | Quién es | Para probar |
|---|---|---|
| `superadmin@sportpro.test` | Carlos, superadmin de la plataforma | Invitar administradores (hay una invitación sin usar) |
| `adm.halcones@sportpro.test` | Andrea, administradora de Academia Los Halcones | Mensualidades (confirmar el pago por revisar), invitaciones, aviso de pruebas, operadora del partido de hoy |
| `adm.tigres@sportpro.test` | Ricardo, administrador de Club Deportivo Tigres | Mensualidades de Tigres Sub-12, invitación de DT pendiente |
| `dt.halcones@sportpro.test` | Jorge, DT de Halcones Sub-15 | Editor de alineación (formación propia «Presión alta»), amistoso contra Deportivo Barranco |
| `dt2.halcones@sportpro.test` | Patricia, DT de Halcones Sub-12 | Partido de hoy listo para iniciar con QR del árbitro, desafío pendiente por responder, solicitud de Rafael para unirse, resumen IA del partido contra San Borja |
| `dt.tigres@sportpro.test` | Miguel, DT de Tigres Sub-15 y Sub-12 | Partido en entretiempo (iniciar el 2.º tiempo), alineación pendiente por enviar, aviso de pruebas de arqueros |
| `apoderado.ana@sportpro.test` | Ana, apoderada de Santiago (11), Lía (11) y Mateo (14) | Confirmar convocatorias, pagar mensualidades, ver resumen en Inicio |
| `apoderado.luis@sportpro.test` | Luis, apoderado de Daniel (12) y Rafael (11) | Aceptar a Sofía como su apoderado, ver la solicitud y la inscripción de Rafael |
| `jugador.mateo@sportpro.test` | Mateo, 14 años, jugador de Halcones Sub-15 | Responder la convocatoria del partido en 3 días |
| `jugador.sofia@sportpro.test` | Sofía, 14 años, sin apoderado todavía | Pantalla «necesitas un apoderado» hasta que Luis la acepte |
| `hincha@sportpro.test` | Fabio, seguidor | Inicio, partidos favoritos y la cancha en vivo como público |

## Academias y equipos

| Academia | Equipo | Formato | DT | Jugadores |
|---|---|---|---|---|
| Academia Los Halcones | Halcones Sub-15 | Fútbol 11, 30 min | Jorge | 16 (el 10 es Mateo) |
| Academia Los Halcones | Halcones Sub-12 | Fútbol 7, 25 min | Patricia | 10 (el 5 es Santiago y el 11, Lía) |
| Club Deportivo Tigres | Tigres Sub-15 | Fútbol 11, 30 min | Miguel | 16 |
| Club Deportivo Tigres | Tigres Sub-12 | Fútbol 7, 25 min | Miguel | 10 (el 7 es Daniel) |

## Partidos

| # | Partido | Estado | Qué tiene |
|---|---|---|---|
| 1 | Halcones Sub-15 3-2 Tigres Sub-15 | Finalizado hace 7 días | Penal, goles con asistencia, amarillas, una roja y cambios. **MVP: el 9 de Halcones** (2 goles). Resumen público en Inicio con «me gusta» y 2 comentarios |
| 2 | Halcones Sub-12 2-2 Tigres Sub-12 | Finalizado hace 3 días | 4 goleadores con 1 gol cada uno: **sin MVP** (empate). Resumen visible para la academia |
| 3 | Halcones Sub-12 3-1 Escuela San Borja (externo) | Finalizado hace 10 días | **Sin resumen**: sirve para probar «Resumen IA» |
| 4 | Tigres Sub-15 2-1 Halcones Sub-15 | **Entretiempo** | Halcones juega con un lateral adelantado (lugares propios). MVP por ahora: el 9 de Tigres |
| 5 | Halcones Sub-12 vs Tigres Sub-12 | **Listo para iniciar** (en 2 horas) | Alineaciones confirmadas y QR del árbitro. La operadora es Andrea |
| 6 | Halcones Sub-15 vs Tigres Sub-15 | Alineación pendiente (en 3 días) | Halcones ya envió; Tigres no armó nada. Mateo no respondió la convocatoria |
| 7 | Halcones Sub-15 vs Deportivo Barranco (externo) | Programado (en 2 días) | Convocatoria a medias, sin alineación |
| 8 | Halcones Sub-12 vs Escuela San Borja (externo) | Programado (en 4 días) | Ana debe confirmar a Santiago y a Lía |

También hay un **desafío pendiente** (Tigres Sub-12 desafía a Halcones Sub-12) y uno **rechazado** con motivo.

## Otros datos

- **Mensualidades:** Halcones Sub-12 cobra S/ 120 y Sub-15, S/ 150. Octubre de Santiago está pagado; noviembre de Santiago espera revisión; octubre de Lía fue rechazado y quedó vencido; el arquero Benjamín tiene octubre exonerado («Beca deportiva»). Tigres Sub-12 cobra S/ 100.
- **Avisos de pruebas:** «Pruebas Sub-12 · temporada 2027» (Halcones, Rafael inscrito y pendiente) y «Captación de arqueros Sub-15» (Tigres, Mateo aceptado).
- **Solicitudes:** Rafael pidió unirse a Halcones Sub-12; Sofía pidió que Luis sea su apoderado.
- **Formaciones propias:** «Presión alta» (Jorge), «Bloque bajo» (Miguel) y «Lateral ofensivo» (Patricia).

## Lo que no incluye

- **Fotos y documentos:** son archivos y no se pueden crear con SQL. Súbelos desde la app (una foto de perfil con una cuenta adulta; un DNI desde la cuenta de Ana).
- **Reloj del partido en entretiempo:** está detenido. Cuando el DT de Tigres pulse «Iniciar 2.º tiempo», el reloj arrancará en 30'.

---

# Mayores y clubes Gold

`supabase/seed_mayores_gold.sql` agrega divisiones de **mayores de edad** y dos clubes con **plan Gold** (sus nombres y los de sus equipos se ven en dorado). Se carga **después** de `seed_pruebas.sql` (usa al superadmin). Si ya está cargado, no hace nada.

## Cuentas

La contraseña de **todas** es `12345678`.

| Correo | Quién es | Para probar |
|---|---|---|
| `adm.dorado@sportpro.test` | Valeria, administradora de Club Atlético Dorado (Gold anual) | Nombres dorados, plan Gold en el menú ☰ |
| `adm.inca@sportpro.test` | Hernán, administrador de Real Inca FC (Gold mensual) | Cambiar de plan, nombres dorados |
| `dt.dorado@sportpro.test` | Óscar, DT de Dorado Primera y Dorado Senior | Partido de mañana con alineación confirmada; fútbol 7 en 3 días |
| `dt.inca@sportpro.test` | Raúl, DT de Inca Primera e Inca Libre | Revancha de mañana (local en Cusco) |
| `jugador.renzo@sportpro.test` | Renzo Aliaga, 28 años, el 10 de Dorado Primera | Subir foto de perfil y verla en la alineación |
| `jugador.kevin@sportpro.test` | Kevin Huerta, 25 años, el 9 de Dorado Primera (2 goles) | Estadísticas y % de victorias en su perfil |
| `jugador.carlos@sportpro.test` | Carlos Prado, 42 años, el 10 de Dorado Senior | Mensualidades y documentos propios (es mayor de edad) |
| `jugador.paolo@sportpro.test` | Paolo Quispe, 30 años, el 10 de Inca Primera (1 gol) | Seguidores (lo siguen Fabio, Renzo y Yoshiro) |
| `jugador.yoshi@sportpro.test` | Yoshiro Tello, 23 años, el 9 de Inca Primera | Foto de perfil en la cancha del partido de mañana |

## Equipos

| Club | Equipo | Categoría | Formato | Jugadores |
|---|---|---|---|---|
| Club Atlético Dorado | Dorado Primera | Mayores | Fútbol 11, 45 min | 14 (9 Kevin, 10 Renzo) |
| Club Atlético Dorado | Dorado Senior | Senior +35 | Fútbol 7, 30 min | 8 (10 Carlos) |
| Real Inca FC | Inca Primera | Mayores | Fútbol 11, 45 min | 14 (9 Yoshiro, 10 Paolo) |
| Real Inca FC | Inca Libre | Libre | Fútbol 7, 30 min | 8 |

## Partidos

| Partido | Estado | Qué tiene |
|---|---|---|
| Dorado Primera 3-1 Inca Primera | Finalizado hace 4 días | 2 goles de Kevin, 1 de Renzo y 1 de Paolo; resumen público en Inicio |
| Inca Primera vs Dorado Primera | Mañana, alineaciones confirmadas | Abre «Alineación»: los jugadores con cuenta que suban foto la muestran en la cancha |
| Dorado Senior vs Inca Libre | En 3 días | Fútbol 7, sin alineación todavía |

**Fotos en la alineación:** los mayores de edad muestran su foto de perfil a todos; los menores, solo a su familia y a su staff. Entra como Renzo, Kevin, Paolo o Yoshiro, sube una foto en «Editar perfil» y abre el partido de mañana.
