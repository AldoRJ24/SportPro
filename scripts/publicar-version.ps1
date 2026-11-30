# Publica una versión de SportPro en GitHub. Las apps instaladas la detectan solas.
#
#   powershell -ExecutionPolicy Bypass -File scripts\publicar-version.ps1 -Version 1.1 -Notas "Historias y zoom de fotos"
#
#   -Opcional   La gente puede dejar la actualización para después. Sin esto, es OBLIGATORIA.
#   -SoloApk    Solo genera el APK en la carpeta «publicar»; no sube nada.
#
# Antes: haber creado la firma (crear-firma.ps1) y tener los cambios con commit.
param(
    [Parameter(Mandatory = $true)][string]$Version,
    [Parameter(Mandatory = $true)][string]$Notas,
    [switch]$Opcional,
    [switch]$SoloApk
)
$ErrorActionPreference = 'Stop'
$repo = 'AldoRJ24/SportPro'
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

function Stop-With([string]$msg) { Write-Host $msg -ForegroundColor Red; exit 1 }
if ($Version -notmatch '^\d+\.\d+(\.\d+)?$') { Stop-With 'La versión va así: 1.1 o 1.1.2' }
if (-not (Test-Path 'keystore.properties')) { Stop-With 'Primero crea tu firma: scripts\crear-firma.ps1' }
foreach ($k in 'SUPABASE_URL', 'SUPABASE_PUBLISHABLE_KEY') {
    if (-not (Select-String -Path 'local.properties' -Pattern "^$k=.+" -Quiet)) { Stop-With "Falta $k en local.properties: la app no funcionaría." }
}
if (-not (Test-Path 'app\google-services.json')) { Write-Host 'Aviso: sin app\google-services.json esta versión sale sin notificaciones push.' -ForegroundColor Yellow }

$branch = (git rev-parse --abbrev-ref HEAD).Trim()
if (-not $SoloApk) {
    # Se publica exactamente lo que está en GitHub
    $dirty = @(git status --porcelain --untracked-files=no) + @(git ls-files --others --exclude-standard -- app gradle scripts version.properties | ForEach-Object { "?? $_" })
    if ($dirty) { Stop-With "Tienes cambios sin commit. Haz el commit y vuelve a intentarlo:`n$($dirty -join "`n")" }
    if (git ls-remote --tags origin "v$Version") { Stop-With "La versión $Version ya está publicada. Usa un número mayor." }
}

# ---- Número de versión
$file = Join-Path $root 'version.properties'
$before = [IO.File]::ReadAllText($file)
$v = @{}
foreach ($line in ($before -split "`r?`n")) { if ($line -match '^([A-Z_]+)=(.+)$') { $v[$matches[1]] = $matches[2].Trim() } }
$code = [int]$v['VERSION_CODE']
if ($Version -ne $v['VERSION_NAME']) {
    if ([Version]$Version -le [Version]$v['VERSION_NAME']) { Stop-With "La versión debe ser mayor que $($v['VERSION_NAME'])." }
    $code++
}
$min = if ($Opcional) { [int]$v['MIN_VERSION_CODE'] } else { $code }
[IO.File]::WriteAllText($file, "# La cambia scripts/publicar-version.ps1. MIN_VERSION_CODE = desde qué versión se puede seguir usando la app.`nVERSION_CODE=$code`nVERSION_NAME=$Version`nMIN_VERSION_CODE=$min`n")

$done = $false
try {
    Write-Host "Compilando SportPro $Version (código $code)…" -ForegroundColor Cyan
    & .\gradlew.bat :app:testDebugUnitTest :app:assembleRelease --console=plain -q
    if ($LASTEXITCODE -ne 0) { throw 'No compiló o falló un test. No se publicó nada.' }
    $built = 'app\build\outputs\apk\release\app-release.apk'
    if (-not (Test-Path $built)) { throw 'El APK salió sin firmar. Revisa keystore.properties.' }

    $out = Join-Path $root 'publicar'
    New-Item -ItemType Directory -Force $out | Out-Null
    $apk = Join-Path $out 'SportPro.apk'
    Copy-Item $built $apk -Force
    $sha = (Get-FileHash $apk -Algorithm SHA256).Hash.ToLower()
    $json = [ordered]@{
        versionCode = $code; versionName = $Version; minVersionCode = $min
        tag = "v$Version"; apk = 'SportPro.apk'; sha256 = $sha; size = (Get-Item $apk).Length; notes = $Notas
    } | ConvertTo-Json
    $info = Join-Path $out 'version.json'
    [IO.File]::WriteAllText($info, $json)
    Write-Host ("APK listo: {0} ({1:N1} MB)" -f $apk, ((Get-Item $apk).Length / 1MB)) -ForegroundColor Green
    if ($SoloApk) { $done = $true; exit 0 }

    # ---- Guardar el número de versión y subirlo
    git add version.properties
    git diff --cached --quiet
    if ($LASTEXITCODE -ne 0) { git commit -q -m "chore: release $Version"; if ($LASTEXITCODE -ne 0) { throw 'No se pudo hacer el commit de la versión.' } }
    $done = $true   # desde aquí el número de versión ya quedó guardado
    git push -q origin $branch
    if ($LASTEXITCODE -ne 0) { throw 'No se pudo subir a GitHub. Revisa tu internet y vuelve a ejecutar el mismo comando.' }

    # ---- Publicar
    $notesFile = Join-Path $out 'notas.md'
    [IO.File]::WriteAllText($notesFile, "$Notas`n`n**Instalar:** descarga ``SportPro.apk`` y ábrelo en tu Android (10 o superior).")
    $gh = Get-Command gh -ErrorAction SilentlyContinue
    if (-not $gh) { $p = Join-Path $env:ProgramFiles 'GitHub CLI\gh.exe'; if (Test-Path $p) { $gh = Get-Command $p } }
    if ($gh) {
        & $gh.Source release create "v$Version" $apk $info --repo $repo --title "SportPro $Version" --notes-file $notesFile --target $branch --latest
        if ($LASTEXITCODE -ne 0) { throw 'GitHub no aceptó la publicación. Si dice que no iniciaste sesión: gh auth login' }
        Write-Host "Publicado: https://github.com/$repo/releases/tag/v$Version" -ForegroundColor Green
        Write-Host "Enlace fijo para compartir: https://github.com/$repo/releases/latest/download/SportPro.apk"
    } else {
        Write-Host 'No tienes GitHub CLI: se abre la página para publicar a mano.' -ForegroundColor Yellow
        Write-Host '  1. Arrastra SportPro.apk y version.json (los dos) al recuadro de archivos.'
        Write-Host '  2. Espera a que terminen de subir y pulsa «Publish release».'
        $title = [uri]::EscapeDataString("SportPro $Version"); $body = [uri]::EscapeDataString($Notas)
        Start-Process "https://github.com/$repo/releases/new?tag=v$Version&target=$branch&title=$title&body=$body"
        Start-Process explorer.exe $out
    }
} catch {
    Stop-With $_.Exception.Message
} finally {
    if (-not $done) { [IO.File]::WriteAllText($file, $before) }   # si algo falló, la versión no cambia
}
