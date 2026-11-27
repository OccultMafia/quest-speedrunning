# Builds the core into out/cli and runs the route tool. Needs a JDK 11+ (javac and java on PATH).
#   .\tools\route-tool.ps1 test [-v]
#   .\tools\route-tool.ps1 compile guides\my-guide.html [-o routes\x.json] [--quest "Name"]
#   .\tools\route-tool.ps1 validate routes\cooks-assistant.json
#   .\tools\route-tool.ps1 registry
$ErrorActionPreference = 'Stop'
Set-Location (Join-Path $PSScriptRoot '..')
if (Test-Path out/cli) { Remove-Item -Recurse -Force out/cli }
New-Item -ItemType Directory -Force out/cli | Out-Null
$sources = Get-ChildItem -Recurse -Filter *.java speedrun/core | ForEach-Object { $_.FullName }
& javac -encoding UTF-8 -d out/cli @sources
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& java -cp out/cli --source 11 tools/RouteTool.jtool @args
exit $LASTEXITCODE
