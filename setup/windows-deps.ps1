param([Parameter(Mandatory)] [string]$Destination, [switch]$SkipWindowsRuntime, [switch]$FabricOnly)

$ErrorActionPreference = 'Stop'
New-Item -ItemType Directory -Force $Destination | Out-Null
$root = (Resolve-Path -LiteralPath $Destination).Path

function Download-Checked([string]$url, [string]$destination, [string]$checksum, [string]$algorithm) {
    New-Item -ItemType Directory -Force (Split-Path -Parent $destination) | Out-Null
    if (!(Test-Path -LiteralPath $destination) -or (Get-FileHash -LiteralPath $destination -Algorithm $algorithm).Hash -ine $checksum) {
        Invoke-WebRequest $url -OutFile "$destination.pending" -TimeoutSec 120
        if ((Get-FileHash -LiteralPath "$destination.pending" -Algorithm $algorithm).Hash -ine $checksum) {
            throw "Checksum mismatch for $url"
        }
        Move-Item -Force -LiteralPath "$destination.pending" -Destination $destination
    }
}

function Read-Checksum([string]$url) {
    $content = (Invoke-WebRequest $url -TimeoutSec 30).Content
    if ($content -is [byte[]]) { $content = [Text.Encoding]::ASCII.GetString($content) }
    return $content.Trim()
}

if (!$FabricOnly) {
    $paper = '2279e4e07120679c8847eee24565b37494b8189b7fd9f33767a3757f2f041364'
    Download-Checked "https://fill-data.papermc.io/v1/objects/$paper/paper-26.3-273.jar" "$root/paper.jar" $paper SHA256
    Download-Checked 'https://cdn.modrinth.com/data/9eGKb6K1/versions/3Br8wxJY/voicechat-bukkit-2.6.27.jar' "$root/paper-voice.jar" '9d55c64e79289da87b6c51295124477b4061f5820bd68370c1f6b82137c7ca19d5db7bc05828f12091f23c6ddf1b328b8c5018d4df85fa7c3ddacc6f8f114abe' SHA512
}

$fabric = "$root/fabric"
New-Item -ItemType Directory -Force $fabric | Out-Null
Invoke-WebRequest 'https://meta.fabricmc.net/v2/versions/loader/26.3/0.20.1/profile/json' -OutFile "$fabric/profile.json" -TimeoutSec 30
$profile = Get-Content -Raw -LiteralPath "$fabric/profile.json" | ConvertFrom-Json
if ($profile.inheritsFrom -ne '26.3') { throw 'Unexpected Fabric profile.' }
$versions = Invoke-RestMethod 'https://piston-meta.mojang.com/mc/game/version_manifest_v2.json' -TimeoutSec 30
$game = $versions.versions | Where-Object id -eq '26.3' | Select-Object -First 1
if (!$game -or $game.sha1 -notmatch '^[a-fA-F0-9]{40}$') { throw 'Could not verify the Minecraft launcher metadata.' }
Download-Checked $game.url "$fabric/game.json" $game.sha1 SHA1
foreach ($lib in $profile.libraries) {
    if ($lib.name -notmatch '^[A-Za-z0-9._+:-]+$' -or $lib.name.Split(':').Count -ne 3) { throw 'Invalid Fabric library name.' }
    $group,$name,$version = $lib.name.Split(':')
    $relative = "$($group.Replace('.','/'))/$name/$version/$name-$version.jar"
    $url = $lib.url.TrimEnd('/') + '/' + $relative
    $sha = if ($lib.sha1) { $lib.sha1 } else { Read-Checksum "$url.sha1" }
    if ($sha -notmatch '^[a-fA-F0-9]{40}$') { throw "Invalid library checksum for $url" }
    Download-Checked $url "$fabric/libraries/$relative" $sha SHA1
}

if ($SkipWindowsRuntime -or $FabricOnly) { return }
$runtime = "$root/runtime"
if (!(Test-Path -LiteralPath "$runtime/bin/javaw.exe")) {
    $jlink = (Get-Command jlink -ErrorAction Stop).Source
    $modules = Join-Path (Split-Path -Parent (Split-Path -Parent $jlink)) 'jmods'
    & $jlink --module-path $modules --add-modules ALL-MODULE-PATH --strip-debug --no-header-files --no-man-pages --output $runtime
    if ($LASTEXITCODE) { throw 'Could not create the bundled Java runtime.' }
}
foreach ($module in 'base','graphics','controls','fxml','media','web','swing') {
    $file = "javafx-$module-25.0.2-win.jar"
    $url = "https://repo.maven.apache.org/maven2/org/openjfx/javafx-$module/25.0.2/$file"
    $sha = Read-Checksum "$url.sha1"
    if ($sha -notmatch '^[a-fA-F0-9]{40}$') { throw "Invalid JavaFX checksum for $module" }
    Download-Checked $url "$runtime/fx/$file" $sha SHA1
}
