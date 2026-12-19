param(
    [Parameter(Mandatory)] [string]$PaperJar,
    [Parameter(Mandatory)] [string]$OutputDirectory,
    [Parameter(Mandatory)] [string]$WindowsRuntime,
    [ValidateSet('Windows','Mac','Linux')] [string[]]$Platform = @('Windows','Mac','Linux')
)

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
$output = (New-Item -ItemType Directory -Force $OutputDirectory).FullName
$stage = (New-Item -ItemType Directory -Force (Join-Path $output ('stage-' + [Guid]::NewGuid().ToString('N')))).FullName
$wizard = Join-Path $stage 'DABOIS-Setup.jar'
Copy-Item -LiteralPath $PaperJar -Destination $wizard
$bundle = [IO.Compression.ZipFile]::OpenRead($wizard)
try {
    if (!$bundle.GetEntry('payload/paper-only')) { throw 'Pass the server-only JAR built with -PaperOnly.' }
} finally { $bundle.Dispose() }
& java -jar $wizard --verify
if ($LASTEXITCODE) { throw 'The packaged Paper server setup failed verification.' }

if ('Windows' -in $Platform) {
    $win = (New-Item -ItemType Directory (Join-Path $stage 'windows')).FullName
    Copy-Item -LiteralPath $wizard -Destination $win
    if (!(Test-Path -LiteralPath (Join-Path $WindowsRuntime 'bin/keytool.exe'))) { throw 'The Windows Java runtime is missing keytool.' }
    Copy-Item -LiteralPath (Resolve-Path -LiteralPath $WindowsRuntime).Path -Recurse -Destination (Join-Path $win 'runtime')
    $archive = Join-Path $stage 'windows.zip'
    [IO.Compression.ZipFile]::CreateFromDirectory($win, $archive)
    $exe = Join-Path $output 'DABOIS-Setup-Windows.exe'
    $csc = Join-Path $env:WINDIR 'Microsoft.NET/Framework64/v4.0.30319/csc.exe'
    & $csc /nologo /target:winexe /platform:x64 /define:HOST "/out:$exe" "/resource:$archive,DABOIS.Payload" /reference:System.IO.Compression.dll /reference:System.IO.Compression.FileSystem.dll /reference:System.Windows.Forms.dll (Join-Path $PSScriptRoot 'WindowsBootstrap.cs')
    if ($LASTEXITCODE) { throw 'Could not build the Windows executable.' }
    Get-Item -LiteralPath $exe
}

$runtimeRoot = (New-Item -ItemType Directory -Force (Join-Path $output 'runtimes')).FullName
$runtimeIndex = @{}
foreach ($row in Get-Content -LiteralPath (Join-Path $PSScriptRoot 'desktop-runtimes.tsv')) {
    $key, $sha256, $url = $row -split "`t"
    $runtimeIndex[$key] = @{ sha256 = $sha256; url = $url }
}

$stub = Get-Content -Raw (Join-Path $PSScriptRoot 'portable-launch.sh')
foreach ($system in @(@{ os = 'mac'; label = 'Mac'; ext = 'command' }, @{ os = 'linux'; label = 'Linux'; ext = 'run' })) {
    if ($system.label -notin $Platform) { continue }
    $folder = (New-Item -ItemType Directory (Join-Path $stage $system.os)).FullName
    Copy-Item -LiteralPath $wizard -Destination $folder
    foreach ($arch in 'x64','aarch64') {
        $key = "$($system.os)-$arch"
        $metadata = $runtimeIndex[$key]
        $runtime = Join-Path $runtimeRoot "$key.tar.gz"
        if (!(Test-Path -LiteralPath $runtime) -or (Get-FileHash -LiteralPath $runtime).Hash -ine $metadata.sha256) {
            Invoke-WebRequest $metadata.url -OutFile "$runtime.pending" -TimeoutSec 300
            if ((Get-FileHash -LiteralPath "$runtime.pending").Hash -ine $metadata.sha256) { throw "Runtime checksum mismatch for $key." }
            Move-Item -Force -LiteralPath "$runtime.pending" -Destination $runtime
        }
        $contents = & tar -tzf $runtime
        if ($LASTEXITCODE -or !($contents -match '/bin/keytool$')) { throw "The Java runtime for $key is missing keytool." }
        Copy-Item -LiteralPath $runtime -Destination (Join-Path $folder "runtime-$arch.tar.gz")
    }
    $archive = Join-Path $stage "$($system.os).tar.gz"
    & tar -czf $archive -C $folder DABOIS-Setup.jar runtime-x64.tar.gz runtime-aarch64.tar.gz
    if ($LASTEXITCODE) { throw "Could not package $($system.label) setup." }
    $digest = (Get-FileHash -LiteralPath $archive).Hash.ToLowerInvariant()
    $path = Join-Path $output "DABOIS-Setup-$($system.label).$($system.ext)"
    $header = ($stub.Replace('__ROLE__','setup').Replace('__PLATFORM__',$system.os).Replace('__CHECKSUM__',$digest) -replace '\r\n',"`n").TrimEnd() + "`n"
    [IO.File]::WriteAllText($path,$header,[Text.UTF8Encoding]::new($false))
    $target = [IO.File]::Open($path,[IO.FileMode]::Append)
    try {
        $source = [IO.File]::OpenRead($archive)
        try { $source.CopyTo($target) } finally { $source.Dispose() }
    } finally { $target.Dispose() }
    if (!$IsWindows) { & chmod +x $path }
    Get-Item -LiteralPath $path
}
