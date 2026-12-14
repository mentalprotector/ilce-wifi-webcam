# Windows build
Build on x64 Windows with .NET 10 SDK:
```powershell
.\Build-Windows.ps1
```
Find the portable app in `dist/App` and the Media Foundation component in `dist/CameraSource`. The app needs the .NET Desktop Runtime 10 x64. To register the component, run `dist/Install-SonyWifiWebcam.ps1` once from an elevated 64-bit PowerShell. Launch the app normally afterwards. See the [installation guide](../README.md) and [third-party notices](../THIRD_PARTY_NOTICES.md).

Protocol tests:
```powershell
dotnet run --project ProtocolSmoke/ProtocolSmoke.csproj -c Release
```
