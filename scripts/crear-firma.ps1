# Crea la firma de publicación de SportPro. Se ejecuta UNA sola vez en la vida de la app.
#
#   powershell -ExecutionPolicy Bypass -File scripts\crear-firma.ps1
#
# Android solo acepta actualizaciones firmadas con la misma clave: si se pierde, quienes tengan la app
# tendrán que desinstalarla. Por eso este script NUNCA reemplaza una firma que ya existe.
# La contraseña se genera al azar y queda solo en tu PC (keystore.properties no se sube a GitHub).
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$props = Join-Path $root 'keystore.properties'
$dir = Join-Path $HOME 'SportPro-firma'
$store = Join-Path $dir 'sportpro.jks'

if ((Test-Path $props) -or (Test-Path $store)) {
    Write-Host 'Ya tienes una firma. No se cambia nada.' -ForegroundColor Yellow
    Write-Host "  $store"
    exit 0
}
$keytool = @(
    (Join-Path $env:ProgramFiles 'Android\Android Studio\jbr\bin\keytool.exe'),
    (Join-Path $env:LOCALAPPDATA 'Programs\Android Studio\jbr\bin\keytool.exe')
) | Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $keytool) { $cmd = Get-Command keytool -ErrorAction SilentlyContinue; if ($cmd) { $keytool = $cmd.Source } }
if (-not $keytool) { throw 'No se encontró keytool. Instala Android Studio.' }

$bytes = New-Object byte[] 24
[Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
$pass = [Convert]::ToBase64String($bytes) -replace '[^A-Za-z0-9]', 'x'
New-Item -ItemType Directory -Force $dir | Out-Null
# Por variable de entorno: así la contraseña no queda en la lista de procesos
$env:SPORTPRO_PASS = $pass
& $keytool -genkeypair -keystore $store -storetype PKCS12 -alias sportpro -keyalg RSA -keysize 4096 -validity 10950 `
    -dname 'CN=SportPro' -storepass:env SPORTPRO_PASS -keypass:env SPORTPRO_PASS
$code = $LASTEXITCODE
Remove-Item Env:SPORTPRO_PASS
if ($code -ne 0) { throw 'No se pudo crear la firma.' }

$text = "storeFile=$($store -replace '\\', '/')`nstorePassword=$pass`nkeyAlias=sportpro`nkeyPassword=$pass`n"
[IO.File]::WriteAllText($props, $text)
[IO.File]::WriteAllText((Join-Path $dir 'keystore.properties'), $text)

Write-Host ''
Write-Host 'Firma creada.' -ForegroundColor Green
Write-Host "GUARDA UNA COPIA de esta carpeta en un USB o en tu Drive privado: $dir" -ForegroundColor Yellow
Write-Host 'No la subas a GitHub ni la mandes por chat.'
