$ErrorActionPreference = 'Stop'
Push-Location "$PSScriptRoot/.."
try {
    New-Item -ItemType Directory -Force build | Out-Null
    $files = @('server/dispatch.py','server/radio.py','server/mobile.py',
        'mediamtx/mediamtx.yml','termux/install.sh','termux/start.sh','termux/requirements.txt')
    foreach ($file in $files) {
        if ($file.EndsWith('.sh') -and (Get-Content -Raw $file).Contains("`r")) {
            throw "Save $file with LF line endings"
        }
    }
    tar -czf build/linkrescue.tar.gz @files
    if ($LASTEXITCODE) { throw 'Packaging failed' }
    Write-Output (Resolve-Path build/linkrescue.tar.gz).Path
} finally {
    Pop-Location
}
