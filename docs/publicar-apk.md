# Publicar el APK y que la app se actualice sola

La app instalada desde GitHub revisa si hay una versión nueva. Si es obligatoria, no deja seguir hasta actualizar. La descarga y la instalación se hacen dentro de la app.

## Una sola vez

1. **Crea tu firma.** En la terminal de Android Studio:

   ```powershell
   powershell -ExecutionPolicy Bypass -File scripts\crear-firma.ps1
   ```

2. **Copia la carpeta** `SportPro-firma` de tu usuario a un USB o a tu Drive privado. Si la pierdes, nadie podrá actualizar: tendrían que desinstalar.
3. **Instala GitHub CLI** (opcional, hace todo automático):

   ```powershell
   winget install --id GitHub.cli
   ```

   Cierra y abre la terminal, y entra con tu cuenta:

   ```powershell
   gh auth login
   ```

## Cada vez que quieras publicar

1. Haz el commit de tus cambios.
2. Publica (cambia el número y las novedades):

   ```powershell
   powershell -ExecutionPolicy Bypass -File scripts\publicar-version.ps1 -Version 1.1 -Notas "Historias y zoom de fotos"
   ```

El script corre los tests, sube el número de versión, firma el APK, lo publica y deja todo listo. Si algo falla, no publica nada.

| Opción | Para qué |
|---|---|
| (ninguna) | La actualización es **obligatoria** |
| `-Opcional` | La gente puede dejarla para después |
| `-SoloApk` | Solo genera `publicar\SportPro.apk`, sin subir nada |

La primera vez usa `-Version 1.0`.

## Instalar en un celular

1. Abre en el celular: `https://github.com/AldoRJ24/SportPro/releases/latest/download/SportPro.apk`
2. Acepta «instalar apps de esta fuente». Es normal que Play Protect avise: la app no está en Play Store. Toca **Más detalles → Instalar de todas formas**.
3. Si tenías la app instalada **desde Android Studio**, desinstálala antes: tiene otra firma.

## Qué ve la persona

- Al abrir la app (o al volver después de media hora) aparece la pantalla de actualización. Nunca corta a alguien que está registrando un partido.
- Con la app cerrada recibe un aviso, en unas 12 horas como mucho.
- La primera vez Android le pide permiso y confirmar. En Android 12 o superior, las siguientes suelen instalarse sin preguntar.
- Sus datos y su sesión se conservan.

## Cómo se protege

1. `version.json` y el APK se leen solo de las versiones publicadas en tu repositorio, por HTTPS.
2. La app comprueba la huella SHA-256, el paquete, el número de versión y que la firma sea la misma. Si algo no coincide, lo descarta.
3. Android vuelve a comprobar la firma antes de instalar.
