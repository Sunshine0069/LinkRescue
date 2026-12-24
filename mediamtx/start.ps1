$ErrorActionPreference = 'Stop'
$archive = Join-Path $PSScriptRoot 'mediamtx_v1.23.0_windows_amd64.zip'
$bin = Join-Path $PSScriptRoot 'bin'
if (!(Test-Path $archive)) {
    $url = 'https://github.com/bluenviron/mediamtx/releases/download/v1.23.0/mediamtx_v1.23.0_windows_amd64.zip'
    curl.exe --fail --location --retry 3 --output "$archive.tmp" $url
    if ($LASTEXITCODE -ne 0) { throw 'Download failed' }
    Move-Item "$archive.tmp" $archive
}
if ((Get-FileHash $archive -Algorithm SHA256).Hash -ne '4BD2A2D5347C9644FAA1479AACFB6BD7D376870F4B27A60DE829AC8D3C5A1534') {
    throw 'Unexpected MediaMTX checksum'
}
Expand-Archive $archive $bin -Force
& "$bin/mediamtx.exe" "$PSScriptRoot/mediamtx.yml"
