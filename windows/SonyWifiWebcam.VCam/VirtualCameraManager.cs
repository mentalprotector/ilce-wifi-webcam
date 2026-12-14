using System.Runtime.InteropServices;
using DirectN;
using Microsoft.Win32;
using SonyWifiWebcam.Core.Services;
using SonyWifiWebcam.VCam.Utilities;

namespace SonyWifiWebcam.VCam;

/// <summary>
/// Public API for creating and managing the virtual camera device.
/// Uses the registered COM source to manage the Media Foundation camera session.
/// </summary>
public sealed class VirtualCameraManager : IDisposable
{
    public string DeviceName => "Sony WiFi Webcam";
    public bool IsRunning { get; private set; }

    private IComObject<IMFVirtualCamera>? _camera;
    private bool _mfInitialised;
    private bool _disposed;


    /// <summary>
    /// Checks whether the COM class is registered and all required files are present.
    /// </summary>
    public static bool IsComRegistered()
    {
        string clsid = typeof(Activator).GUID.ToString("B").ToUpperInvariant();
        using var hklm = RegistryKey.OpenBaseKey(RegistryHive.LocalMachine, RegistryView.Registry64);
        using var key = hklm.OpenSubKey($@"Software\Classes\CLSID\{clsid}\InProcServer32");
        if (key?.GetValue(null) is not string comhostPath) return false;
        if (!File.Exists(comhostPath)) return false;

        // Verify essential companion files alongside comhost
        string comDir = Path.GetDirectoryName(comhostPath)!;
        string[] requiredFiles = ["SonyWifiWebcam.VCam.dll", "SonyWifiWebcam.VCam.runtimeconfig.json",
                                  "SonyWifiWebcam.VCam.deps.json", "SonyWifiWebcam.Core.dll"];
        return requiredFiles.All(f => File.Exists(Path.Combine(comDir, f)));
    }

    /// <summary>
    /// Start the current Windows user’s virtual camera session.
    /// </summary>
    public void Start()
    {
        ObjectDisposedException.ThrowIf(_disposed, this);
        if (IsRunning) return;

        EventProvider.LogInfo("Start() entered");

        if (!IsComRegistered())
            throw new InvalidOperationException(
                "COM class not registered. Run Install-SonyWifiWebcam.ps1 as Administrator.");
        EventProvider.LogInfo("COM class verified registered");

        try
        {
            MFFunctions.MFStartup();
            _mfInitialised = true;
            EventProvider.LogInfo("MFStartup succeeded");

            string clsid = $"{{{typeof(Activator).GUID.ToString().ToUpperInvariant()}}}";
            EventProvider.LogInfo($"CLSID={clsid}");

            var hr = Functions.MFCreateVirtualCamera(
                __MIDL___MIDL_itf_mfvirtualcamera_0000_0000_0001.MFVirtualCameraType_SoftwareCameraSource,
                __MIDL___MIDL_itf_mfvirtualcamera_0000_0000_0002.MFVirtualCameraLifetime_Session,
                __MIDL___MIDL_itf_mfvirtualcamera_0000_0000_0003.MFVirtualCameraAccess_CurrentUser,
                DeviceName,
                clsid,
                null,
                0,
                out var camera);
            hr.ThrowOnError();

            _camera = new ComObject<IMFVirtualCamera>(camera);
            EventProvider.LogInfo("MFCreateVirtualCamera succeeded");

            _camera.Object.Start(null).ThrowOnError();
            EventProvider.LogInfo("IMFVirtualCamera.Start succeeded");


            IsRunning = true;
        }
        catch
        {
            // Rollback partial initialization on failure

            _camera?.Dispose();
            _camera = null;

            if (_mfInitialised)
            {
                MFFunctions.MFShutdown();
                _mfInitialised = false;
            }
            throw;
        }
    }

    public void Stop()
    {
        if (!IsRunning) return;
        try
        {
            _camera?.Object.Remove();
        }
        finally
        {
            _camera?.Dispose();
            _camera = null;


            IsRunning = false;
            if (_mfInitialised)
            {
                MFFunctions.MFShutdown();
                _mfInitialised = false;
            }
        }
    }

    public void Dispose()
    {
        if (_disposed) return;
        _disposed = true;
        Stop();
    }

}
