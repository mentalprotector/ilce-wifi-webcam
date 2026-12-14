param([string]$Dotnet = 'dotnet', [string]$Output = (Join-Path $PSScriptRoot '.\dist'))
$ErrorActionPreference = 'Stop'
if ($env:OS -ne 'Windows_NT') { throw 'Build on Windows to embed the .NET COM host.' }
$outputPath = [IO.Path]::GetFullPath($Output)
$appPath = Join-Path $outputPath 'App'
$sourcePath = Join-Path $outputPath 'CameraSource'
function Publish([string]$project,[string]$destination) {
  & $Dotnet publish (Join-Path $PSScriptRoot $project) -c Release -r win-x64 --self-contained false '-p:UseSharedCompilation=false' '-m:1' '-nr:false' -o $destination
  if ($LASTEXITCODE -ne 0) { throw "Publish failed: $project ($LASTEXITCODE)" }
}
Publish 'SonyWifiWebcam.App\SonyWifiWebcam.App.csproj' $appPath
Publish 'SonyWifiWebcam.VCam\SonyWifiWebcam.VCam.csproj' $sourcePath
foreach ($file in 'SonyWifiWebcam.VCam.comhost.dll','SonyWifiWebcam.VCam.dll','SonyWifiWebcam.VCam.runtimeconfig.json','SonyWifiWebcam.VCam.deps.json','SonyWifiWebcam.Core.dll','DirectNCore.dll','Microsoft.Windows.SDK.NET.dll','WinRT.Runtime.dll') {
  if (!(Test-Path -LiteralPath (Join-Path $sourcePath $file) -PathType Leaf)) { throw "Missing COM dependency: $file" }
}
foreach ($file in 'Install-SonyWifiWebcam.ps1','README.md','NOTICE.txt') {
  Copy-Item -LiteralPath (Join-Path $PSScriptRoot $file) -Destination (Join-Path $outputPath $file)
}
Write-Host "Built app and Windows camera source: $outputPath"
