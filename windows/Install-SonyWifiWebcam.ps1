param([string]$OwnerSid = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value)
$ErrorActionPreference = 'Stop'
$identity = [Security.Principal.WindowsIdentity]::GetCurrent()
if (!([Security.Principal.WindowsPrincipal]$identity).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
  throw 'Open PowerShell as Administrator for this one-time registration. The app itself should run normally.'
}
if (![Environment]::Is64BitProcess) { throw 'Use 64-bit PowerShell.' }
$OwnerSid = ([Security.Principal.SecurityIdentifier]::new($OwnerSid)).Value
$clsid = '{DFEDE6E0-0CD1-4E31-B750-BCEF47007C59}'
$base = Join-Path $env:ProgramFiles 'Sony WiFi Webcam'
$dest = Join-Path $base 'CameraSource'
$src = Join-Path $PSScriptRoot 'CameraSource'
$co = Join-Path $dest 'SonyWifiWebcam.VCam.comhost.dll'
$fileList = 'SonyWifiWebcam.VCam.comhost.dll','SonyWifiWebcam.VCam.dll','SonyWifiWebcam.VCam.runtimeconfig.json','SonyWifiWebcam.VCam.deps.json','SonyWifiWebcam.Core.dll','DirectNCore.dll','Microsoft.Windows.SDK.NET.dll','WinRT.Runtime.dll'
foreach ($file in $fileList) {
  $item=Get-Item -LiteralPath (Join-Path $src $file)
  if ($item.PSIsContainer -or ($item.Attributes -band [IO.FileAttributes]::ReparsePoint)) { throw "Invalid source: $file" }
}
foreach($folder in $base,$dest) {
  if(Test-Path -LiteralPath $folder) {
    $item=Get-Item -LiteralPath $folder
    if(!$item.PSIsContainer -or ($item.Attributes -band [IO.FileAttributes]::ReparsePoint)) { throw "Invalid destination: $folder" }
  }
}
$classes = [Microsoft.Win32.RegistryKey]::OpenBaseKey([Microsoft.Win32.RegistryHive]::LocalMachine,[Microsoft.Win32.RegistryView]::Registry64)
try {
  $keyName = "SOFTWARE\Classes\CLSID\$clsid"
  $prior=$classes.OpenSubKey("$keyName\InprocServer32")
  if ($prior) {
    try { if ($prior.GetValue('') -ne $co) { throw 'COM identifier is already registered somewhere else.' } }
    finally {$prior.Dispose()}
  }
  New-Item -ItemType Directory -Path $base -Force | Out-Null
  New-Item -ItemType Directory -Path $dest -Force | Out-Null
  foreach ($file in $fileList) {
    $target = Join-Path $dest $file
    if (Test-Path -LiteralPath $target) {
      $item=Get-Item -LiteralPath $target
      if($item.PSIsContainer -or ($item.Attributes -band [IO.FileAttributes]::ReparsePoint)) { throw "Invalid destination file: $file" }
    }
    Copy-Item -LiteralPath (Join-Path $src $file) -Destination $target -Force
  }
  $key=$classes.CreateSubKey($keyName)
  try {
    $key.SetValue('', 'Sony WiFi Webcam Media Foundation Source')
    $key.SetValue('InstallOwnerSid',$OwnerSid)
    $proc=$key.CreateSubKey('InprocServer32')
    try { $proc.SetValue('',$co);$proc.SetValue('ThreadingModel','Both') }
    finally {$proc.Dispose()}
  } finally {$key.Dispose()}
} finally {$classes.Dispose()}
Write-Host 'Camera source installed. Launch App\SonyWifiWebcam.App.exe normally, not as administrator.'
