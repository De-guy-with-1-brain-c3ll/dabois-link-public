param([Parameter(Mandatory)] [string]$Wizard, [Parameter(Mandatory)] [string]$OutputDirectory)
$ErrorActionPreference = 'Stop'
New-Item -ItemType Directory -Force $OutputDirectory | Out-Null
$output = (Resolve-Path -LiteralPath $OutputDirectory).Path
$wizardPath = (Resolve-Path -LiteralPath $Wizard).Path
$stub = Get-Content -Raw (Join-Path $PSScriptRoot 'portable-launch.sh')
$build = New-Item -ItemType Directory -Force (Join-Path $output 'portable-deps')

function Download-Checked([string]$Url, [string]$Path, [string]$Digest, [string]$Algorithm) {
    if (!(Test-Path -LiteralPath $Path) -or (Get-FileHash -LiteralPath $Path -Algorithm $Algorithm).Hash -ine $Digest) {
        Invoke-WebRequest $Url -OutFile "$Path.pending" -TimeoutSec 120
        if ((Get-FileHash -LiteralPath "$Path.pending" -Algorithm $Algorithm).Hash -ine $Digest) { throw "Checksum mismatch for $Url" }
        Move-Item -LiteralPath "$Path.pending" -Destination $Path -Force
    }
}

foreach ($platform in @(@{os='mac'; arch='aarch64'; suffix='Mac'; ext='command'; fx='mac-aarch64'},
        @{os='linux'; arch='x64'; suffix='Linux'; ext='run'; fx='linux'})) {
    $folder = New-Item -ItemType Directory -Force (Join-Path $build.FullName $platform.os)
    $root = $folder.FullName
    $url = "https://api.adoptium.net/v3/assets/latest/25/hotspot?architecture=$($platform.arch)&image_type=jre&os=$($platform.os)&vendor=eclipse"
    $metadata = @(Invoke-RestMethod $url -TimeoutSec 35)[0].binary.package
    if ($metadata.checksum -notmatch '^[a-f0-9]{64}$' -or !$metadata.link.StartsWith('https://github.com/adoptium/')) {
        throw "Unexpected Java runtime metadata for $($platform.os)."
    }
    Download-Checked $metadata.link "$root/runtime.tar.gz" $metadata.checksum SHA256
    Copy-Item -LiteralPath $wizardPath -Destination "$root/DABOIS-Setup.jar" -Force
    New-Item -ItemType Directory -Force "$root/fx" | Out-Null
    foreach ($module in 'base','graphics','controls','fxml','media','web','swing') {
        $file = "javafx-$module-25.0.2-$($platform.fx).jar"
        $source = "https://repo.maven.apache.org/maven2/org/openjfx/javafx-$module/25.0.2/$file"
        $checksum = (Invoke-WebRequest "$source.sha1" -TimeoutSec 30).Content
        if ($checksum -is [byte[]]) { $checksum = [Text.Encoding]::ASCII.GetString($checksum) }
        $checksum = $checksum.Trim()
        if ($checksum -notmatch '^[a-fA-F0-9]{40}$') { throw "Invalid JavaFX checksum for $module" }
        Download-Checked $source "$root/fx/$file" $checksum SHA1
    }
    $archive = Join-Path $build.FullName "$($platform.os).tar.gz"
    & tar -czf $archive -C $root DABOIS-Setup.jar runtime.tar.gz fx
    if ($LASTEXITCODE) { throw 'Could not package portable dependencies.' }
    $hash = (Get-FileHash -LiteralPath $archive).Hash.ToLowerInvariant()
    foreach ($kind in 'Play','Host') {
        $role = if ($kind -eq 'Host') { 'quick-server' } else { 'quick-play' }
        $path = Join-Path $output "DABOIS-$kind-$($platform.suffix).$($platform.ext)"
        $script = ($stub.Replace('__ROLE__',$role).Replace('__PLATFORM__',$platform.os).Replace('__CHECKSUM__',$hash) -replace '\r\n',"`n").TrimEnd() + "`n"
        [IO.File]::WriteAllText($path,$script,[Text.UTF8Encoding]::new($false))
        $file = [IO.File]::Open($path,[IO.FileMode]::Append)
        try {
            $payload = [IO.File]::OpenRead($archive)
            try { $payload.CopyTo($file) } finally { $payload.Dispose() }
        } finally { $file.Dispose() }
        if (!$IsWindows) { & chmod +x $path }
        Get-Item -LiteralPath $path
    }
}
