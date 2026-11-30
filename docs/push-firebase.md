# Activar las notificaciones push (Firebase)

Se hace **una sola vez** y toma unos 10 minutos. Es gratis. Mientras no lo hagas, la app funciona igual y los avisos llegan con la app abierta.

## 1. Crear el proyecto

1. Entra a <https://console.firebase.google.com> con tu cuenta de Google.
2. **Crear un proyecto** → nombre `SportPro` → **desactiva** Google Analytics → Crear.

## 2. Registrar la app y descargar el archivo

1. En la página del proyecto toca el icono de **Android**.
2. Nombre del paquete: `com.sportpro.app` (exactamente así). Lo demás puede ir vacío.
3. **Descarga `google-services.json`** y cópialo dentro de la carpeta `app` del proyecto, al lado de `build.gradle.kts`.
4. En la web pulsa Siguiente hasta terminar. **No** agregues los plugins que sugiere: ya está resuelto.
5. En Android Studio: **Sync** → **Rebuild** → instala la app.

## 3. Darle permiso al servidor para enviar

1. En Firebase: ⚙️ **Configuración del proyecto → Cuentas de servicio → Generar nueva clave privada**. Se descarga un archivo `.json`.
2. En Supabase: **Edge Functions → Secrets → Add new secret**.
3. Nombre: `FIREBASE_SERVICE_ACCOUNT`. Valor: abre el archivo con el Bloc de notas, copia **todo** y pégalo. Guarda.
4. **Borra el archivo descargado.** Es una clave secreta: no va en el proyecto, en GitHub ni en un chat.

## 4. Probar

1. Abre la app en un celular, acepta las notificaciones y **cierra la app**.
2. Desde otro celular, con otra cuenta, dale me gusta o comenta una publicación del primero.
3. La notificación debe llegar en pocos segundos.

## Si no llega

| Revisa | Dónde |
|---|---|
| Que el aviso esté en la campana | Si no está, el problema no es la push: quizá apagaste esa categoría |
| Que el celular permita las notificaciones | Ajustes de notificaciones de la app, tarjeta de arriba |
| Que el celular esté registrado | Supabase → Table Editor → `device_tokens` |
| El error de la función | Supabase → Edge Functions → `send-push` → Logs |
| Ahorro de batería (Xiaomi, Huawei, Oppo) | Permite que SportPro se ejecute en segundo plano |

## Cómo funciona

1. Nace un aviso en la base de datos. Un disparador llama a `send-push` con **solo el id**.
2. La función lo toma una única vez y le manda a Firebase **solo el id y el tipo**.
3. El celular despierta, pide el contenido a Supabase con su propia sesión y dibuja la notificación.

Por eso **Google nunca recibe el texto** de los avisos (nombres, pagos o documentos).
