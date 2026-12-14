using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Windows.Interop;
using System.Net.Http;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using SonyWifiWebcam.Core.Services;
using SonyWifiWebcam.VCam;

namespace SonyWifiWebcam.App;
internal static class Program
{
    [STAThread] public static void Main()
    {
        using var mutex=new Mutex(true,@"Local\SonyWifiWebcamDesktop-b1",out bool isFirst);
        if(!isFirst){MessageBox.Show("Sony WiFi Webcam is already open. Look for it on the taskbar.","Sony WiFi Webcam");return;}
        new Application().Run(new MainWindow());
    }
}

public partial class MainWindow : Window
{
    const int W=StreamConfig.CameraWidth,H=StreamConfig.CameraHeight;
    private CancellationTokenSource? _active;
    private VirtualCameraManager? _camera;
    private string? _pairedIp,_pairedPath;
    private volatile bool _output;
    private int _outputEpoch;
    private bool _ready;
    private long _lastWindow = -1;
    private void ShowLink(string text) => _link.Text=text;
    private void ShowCamera(string text)
    {
        _cam.Text=text;
        _cam.Visibility=string.IsNullOrEmpty(text)?Visibility.Collapsed:Visibility.Visible;
    }
    private bool _autoCloseSetup;

    private void Signal(bool live, bool waiting=false)
    {
        _emptyState.Visibility = live ? Visibility.Collapsed : Visibility.Visible;
        _connect.Style = (Style)FindResource(live || waiting ? "ControlButton" : "Primary");
        _deviceState.Text = live ? "Live from camera" : waiting ? "Connecting" : "No signal";
        _signalDot.Fill = (Brush)FindResource(live || waiting ? "Accent" : "Inactive");
        _previewPlaceholder.Text = waiting ? "Waiting for camera" : _pairedPath != null ? "Camera is offline" : "Connect your Sony";
        _emptyHint.Text = waiting ? "Video will appear as soon as the camera starts streaming."
            : _pairedPath != null ? "Reconnect to your saved Sony camera." : "Open pairing on the Sony to get its address and code.";
        RefreshSetup();
        if (!live) { _metrics.Text = ""; _metrics.ToolTip = null; }
    }

    private void RefreshSetup()
    {
        _quickConnect.Visibility = _setup.Visibility == Visibility.Collapsed && _active == null
            ? Visibility.Visible : Visibility.Collapsed;
        _quickConnect.Content = _pairedPath != null ? "Connect camera" : "Set up camera";
        _setupHint.Text = _pairedPath != null ? "A saved camera can connect without a code."
            : "Enter the address and pairing code shown on the Sony.";
    }

    private void SetSetup(bool open)
    {
        _setup.Visibility = open ? Visibility.Visible : Visibility.Collapsed;
        System.Windows.Automation.AutomationProperties.SetHelpText(_setupButton,
            open ? "Hide the connection panel." : "Show the connection panel.");
        RefreshSetup();
    }

    private void PairHint() => _forget.IsEnabled = _active == null && _pairedPath != null;
    public MainWindow() : this(true) { }

    internal MainWindow(bool loadPairing)
    {
        InitializeComponent();
        SourceInitialized += (_, _) => UseDarkCaption();
        _setupButton.Click += (_, _) =>
        {
            bool open = _setup.Visibility != Visibility.Visible;
            SetSetup(open);
            if (open && _ip.IsEnabled) _ip.Focus();
        };
        _quickConnect.Click += (_, _) =>
        {
            if (_pairedPath == null) { SetSetup(true); _ip.Focus(); }
            else Connect();
        };
        _connect.Click+=(_,_)=>Connect();
        _webcam.Click+=(_,_)=>ToggleCamera();
        _forget.Click+=(_,_)=>Forget();
        _ip.KeyDown+=(_,e)=>{if(e.Key==System.Windows.Input.Key.Enter){if(_pairedPath!=null&&_ip.Text.Trim()==_pairedIp)Connect();else _pin.Focus();e.Handled=true;}};
        _pin.KeyDown+=(_,e)=>{if(e.Key==System.Windows.Input.Key.Enter){Connect();e.Handled=true;}};
        _ip.TextChanged+=(_,_)=>PairHint();
        if(loadPairing && PairStore.Read() is {} saved){_pairedIp=saved.ip;_pairedPath=saved.path;_ip.Text=saved.ip;ShowLink("Saved camera. You can connect without a code.");}
        else ShowLink("Open pairing on the camera, then enter its address and code.");
        PairHint();
        SetSetup(_pairedPath == null);
        Signal(false);
        Loaded += (_, _) => { if (_pairedPath != null) _quickConnect.Focus(); else _ip.Focus(); };
        Closed+=(_,_)=>{_active?.Cancel();StopCamera();};
    }
    [DllImport("dwmapi.dll")]
    private static extern int DwmSetWindowAttribute(nint window, int attribute, ref int enabled, int size);

    private void UseDarkCaption()
    {
        var handle = new WindowInteropHelper(this).Handle;
        int enabled = 1;
        if (handle != 0 && OperatingSystem.IsWindowsVersionAtLeast(10, 0, 18985))
            _ = DwmSetWindowAttribute(handle, 20, ref enabled, sizeof(int));
    }

    private void Forget()
    {
        _active?.Cancel();
        try {PairStore.Forget();}
        catch { ShowLink("Could not remove the saved pairing.");return; }
        (_pairedIp,_pairedPath)=(null,null);_pin.Clear();SetSetup(true);
        _preview.Source=null;ShowLink("Pairing removed from this PC.");Signal(false);PairHint();
        _ready=false;StopCamera();
    }
    private async void Connect()
    {
        if(_active!=null){_active.Cancel();return;}
        string ip=_ip.Text.Trim(),pin=_pin.Password.Trim();
        if(!CameraLink.IsLanIp(ip)){ShowLink("Enter the camera’s local IPv4 address.");_ip.Focus();return;}
        string? path=pin.Length==0 && ip==_pairedIp?_pairedPath:null;
        if(path==null && !CameraLink.IsCode(pin)){ShowLink("Enter the six-digit code shown on the camera.");SetSetup(true);_pin.Focus();return;}
        _pin.Clear();_ready=false;_webcam.IsEnabled=false;_preview.Source=null;
        using var c=new CancellationTokenSource();_active=c;_autoCloseSetup=true;
        Signal(false,true);_connect.Content="Disconnect";_forget.IsEnabled=false;_ip.IsEnabled=false;_pin.IsEnabled=false;
        string? storageNotice=null;
        try {
            ShowLink(path==null?"Checking pairing code…":"Connecting to camera…");
            if(path==null) {
                path=await CameraLink.Pair(ip,pin,c.Token);(_pairedIp,_pairedPath)=(ip,path);
                try{PairStore.Save(ip,path);}catch{storageNotice=" Could not save the pairing.";}
            }
            ShowLink("Waiting for video…"+storageNotice);
            string target=path;
            await StreamSession.Run(
                (started, token) => Task.Run(() => Pump(ip, target, storageNotice, started, token), token),
                retry =>
                {
                    _ready = false;
                    _preview.Source = null;
                    _webcam.IsEnabled = _camera != null;
                    Signal(false, true);
                    ShowLink($"Reconnecting to the camera… {retry}/{StreamSession.RetryLimit}");
                }, c.Token);
            ShowLink("The camera stopped streaming.");
        }
        catch(OperationCanceledException){ShowLink(c.IsCancellationRequested?"Disconnected.":"No video received. Check that the camera is ready and on the same Wi-Fi network.");}
        catch(UnsupportedCameraSize ex){ShowLink($"Unsupported camera image ({ex.Size}). Select a size up to {CameraSize.MaxWidth} × {CameraSize.MaxHeight}.");}
        catch(InvalidDataException ex){ShowLink(ProtocolMessage(ex.Message,path==null));SetSetup(true);}
        catch(HttpRequestException){ShowLink("Camera not reachable. Check its address and Wi-Fi connection.");}
        catch(IOException){ShowLink("Connection lost. Reconnect to the camera.");}
        catch(Exception ex){ShowLink($"Could not read the video ({ex.GetType().Name}).");}
        finally {
            c.Cancel();_active=null;_connect.Content="Connect";_ip.IsEnabled=true;_pin.IsEnabled=true;PairHint();Signal(false);
            _ready=false;_preview.Source=null;StopCamera();_webcam.IsEnabled=false;
        }
    }
    // CameraLink’s transport exceptions are not a public localization interface.
    // Expose actionable English UI messages, never raw exception or HTTP body text.
    private static string ProtocolMessage(string detail,bool pairing)
    {
        if(detail.Contains("429",StringComparison.Ordinal) || detail.StartsWith("Too many attempts.",StringComparison.Ordinal) || detail.Contains("Слишком много попыток",StringComparison.Ordinal))
            return "Too many attempts. Open pairing on the camera again.";
        if(detail.StartsWith("The saved pairing was rejected.",StringComparison.Ordinal) || detail.Contains("сохранённое подключение",StringComparison.Ordinal))
            return "The camera did not accept the saved pairing. Enter a new code.";
        if(detail.StartsWith("The camera is already streaming.",StringComparison.Ordinal) || detail.Contains("уже передаёт",StringComparison.Ordinal))
            return "Another viewer is using the camera. Close it and reconnect.";
        if(detail.StartsWith("No video from the camera.",StringComparison.Ordinal) || detail.Contains("не получила кадры",StringComparison.Ordinal))
            return "The camera did not capture video. Check that it is ready.";
        return pairing
            ? "Could not pair. Open pairing on the camera and enter a fresh code."
            : "Could not read the camera stream. Reconnect to try again.";
    }
    private sealed record Preview(BitmapSource Image, ReceiverStats Stats, bool Enabled,
        ActiveArea? Active, bool Incompatible, long Skipped);

    private async Task Pump(string ip, string path, string? notice, Action started, CancellationToken cancel)
    {
        SharedFrameBuffer? writer = null;
        Nv12Surface? surface = null;
        BitmapSource? current = null;
        ActiveArea? active = null;
        bool incompatible = false, enabled = false;
        int epoch = -1, invalid = 0;
        long nextOpen = 0;
        var previews = new LatestPreview<Preview>(
            action => Dispatcher.InvokeAsync(action, System.Windows.Threading.DispatcherPriority.Background),
            value => ShowPreview(value, notice, cancel));

        FrameResult Process(byte[] jpeg)
        {
            cancel.ThrowIfCancellationRequested();
            try
            {
                bool first = current == null;
                current = CameraFrame.Decode(jpeg);
                if (first) started();
                invalid = 0;
            }
            catch (Exception ex) when (ex is FileFormatException or InvalidDataException)
            {
                // A single corrupt image should not interrupt a call. Do not mask an invalid stream.
                if (++invalid >= 5) throw new InvalidDataException("Repeated invalid JPEG data.", ex);
                return FrameResult.Rejected;
            }

            active = null;
            enabled = _output;
            int nextEpoch = Volatile.Read(ref _outputEpoch);
            if (!enabled || epoch != nextEpoch)
            {
                writer?.Dispose();
                writer = null;
                nextOpen = 0;
                epoch = nextEpoch;
                incompatible = false;
            }
            if (!enabled) return FrameResult.Preview;
            long now = Stopwatch.GetTimestamp();
            if (writer == null && now >= nextOpen)
            {
                writer = SharedFrameBuffer.OpenWriter();
                nextOpen = now + Stopwatch.Frequency / 5;
                incompatible = writer != null && (writer.Width != W || writer.Height != H ||
                    writer.PixelFormat != SharedFrameBuffer.PixelFormatNV12);
                if (incompatible) { writer!.Dispose(); writer = null; }
            }
            if (writer == null) return FrameResult.Preview;

            surface ??= new Nv12Surface(new CameraSize(W, H));
            var nv12 = CameraFrame.Convert(current, surface, out var area);
            cancel.ThrowIfCancellationRequested();
            if (!_output || Volatile.Read(ref _outputEpoch) != epoch) return FrameResult.Preview;
            writer.WriteFrame(nv12);
            active = area;
            return FrameResult.Written;
        }

        try
        {
            await FramePump.Run((submit, token) => StreamSession.Network(
                    () => CameraLink.Receive(ip, path, submit, token), token),
                Process, stats => previews.Post(new Preview(current!, stats, enabled, active, incompatible, previews.Skipped)),
                cancel).ConfigureAwait(false);
        }
        finally { writer?.Dispose(); }
    }

    private void ShowPreview(Preview value, string? notice, CancellationToken cancel)
    {
        if (cancel.IsCancellationRequested) return;
        var image = value.Image;
        if (!_ready)
        {
            _ready = true;
            _webcam.IsEnabled = true;
            Signal(true);
            if (_autoCloseSetup) { bool moveFocus = _setup.IsKeyboardFocusWithin; SetSetup(false); _autoCloseSetup = false; if (moveFocus) _webcam.Focus(); }
            ShowLink("Connected." + notice);
        }
        _preview.Source = image;
        var stats = value.Stats;
        string text = $"Source  {image.PixelWidth} × {image.PixelHeight}";
        if (stats.Window > 0) text += $"  /  {stats.InputFps:F1} fps  /  {stats.JpegMbps:F1} Mb/s";
        if (value.Enabled && _output)
        {
            text += value.Active is { } area
                ? $"\nWebcam  {W} × {H}" + (area.Width == W && area.Height == H ? "" : $"  /  image {area.Width} × {area.Height}")
                : value.Incompatible ? "\nUpdate the Windows camera source." : $"\nWebcam  {W} × {H}  /  waiting for a calling app…";
        }
        else if (image.PixelWidth != W || image.PixelHeight != H)
            text += $"\nWebcam  {W} × {H}  /  off";
        if (_metrics.Text == text && _lastWindow == stats.Window) return;
        _lastWindow = stats.Window;
        _metrics.Text = text;
        _metrics.ToolTip = $"JPEG input: {stats.Received} frames, {stats.JpegBytes:N0} bytes\n" +
            $"Processed: {stats.Processed} ({stats.ProcessFps:F1}/s) · Replaced before decode: {stats.Replaced} · Invalid: {stats.Rejected}\n" +
            $"Webcam writes: {stats.Written} ({stats.WriteFps:F1}/s) · Skipped UI updates: {value.Skipped}\n" +
            $"Processing: {stats.MeanWorkMs:F1} ms average, {stats.PeakWorkMs:F1} ms peak · Queue: {stats.PeakWaitMs:F1} ms peak\n" +
            "Rates are measured over the last interval. Webcam writes are not the calling app’s frame rate.";
    }

    private void ToggleCamera()
    {
        if(_camera!=null){StopCamera();return;}
        if(!_ready)return;
        if(!VirtualCameraManager.IsComRegistered()){
            ShowCamera("Install the Windows camera source to use this preview in calls.");
            return;
        }
        try {
            _camera=new();_camera.Start();Interlocked.Increment(ref _outputEpoch);_output=true;_webcam.Content="Disable webcam";
            ShowCamera("Webcam enabled. Select Sony WiFi Webcam in your calling app.");
        }
        catch(Exception ex){StopCamera();ShowCamera($"Windows could not start the webcam (0x{ex.HResult:X8}).");}
    }
    private void StopCamera()
    {
        _output=false;Interlocked.Increment(ref _outputEpoch);try {_camera?.Dispose();} catch {}
        _camera=null;_webcam.Content="Enable webcam";ShowCamera("");
    }
}
