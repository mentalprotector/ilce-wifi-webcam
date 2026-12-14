using System.Diagnostics;
using System.IO;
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
    private bool _ready;
    private void ShowLink(string text) => _link.Text=text;
    private void ShowCamera(string text)
    {
        _cam.Text=text;
        _cam.Visibility=string.IsNullOrEmpty(text)?Visibility.Collapsed:Visibility.Visible;
    }
    private void Signal(bool live, bool waiting=false)
    {
        _previewPlaceholder.Visibility=live?Visibility.Collapsed:Visibility.Visible;
        _previewPlaceholder.Text=waiting?"Connecting…":"No preview";
        if(!live)_metrics.Text="";
    }
    private void PairHint() => _forget.IsEnabled=_active==null&&_pairedPath!=null;
    public MainWindow()
    {
        InitializeComponent();
        _connect.Click+=(_,_)=>Connect();
        _webcam.Click+=(_,_)=>ToggleCamera();
        _forget.Click+=(_,_)=>Forget();
        _ip.KeyDown+=(_,e)=>{if(e.Key==System.Windows.Input.Key.Enter){if(_pairedPath!=null&&_ip.Text.Trim()==_pairedIp)Connect();else _pin.Focus();e.Handled=true;}};
        _pin.KeyDown+=(_,e)=>{if(e.Key==System.Windows.Input.Key.Enter){Connect();e.Handled=true;}};
        _ip.TextChanged+=(_,_)=>PairHint();
        if(PairStore.Read() is {} saved){_pairedIp=saved.ip;_pairedPath=saved.path;_ip.Text=saved.ip;ShowLink("Saved camera. You can connect without a code.");}
        else ShowLink("Open pairing on the camera, then enter its address and code.");
        PairHint();
        Loaded+=(_,_)=>{if(_pairedPath!=null)_connect.Focus();else _ip.Focus();};
        Closed+=(_,_)=>{_active?.Cancel();StopCamera();};
    }
    private void Forget()
    {
        _active?.Cancel();
        try {PairStore.Forget();}
        catch { ShowLink("Could not remove the saved pairing.");return; }
        (_pairedIp,_pairedPath)=(null,null);_pin.Clear();
        _preview.Source=null;ShowLink("Pairing removed from this PC.");Signal(false);PairHint();
        _ready=false;StopCamera();
    }
    private async void Connect()
    {
        if(_active!=null){_active.Cancel();return;}
        string ip=_ip.Text.Trim(),pin=_pin.Password.Trim();
        if(!CameraLink.IsLanIp(ip)){ShowLink("Enter the camera’s local IPv4 address.");_ip.Focus();return;}
        string? path=pin.Length==0 && ip==_pairedIp?_pairedPath:null;
        if(path==null && !CameraLink.IsCode(pin)){ShowLink("Enter the six-digit code shown on the camera.");_pin.Focus();return;}
        _pin.Clear();_ready=false;_webcam.IsEnabled=false;_preview.Source=null;
        using var c=new CancellationTokenSource();_active=c;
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
            await Task.Run(()=>Pump(ip,target,storageNotice,c.Token),c.Token);
            ShowLink("The camera stopped streaming.");
        }
        catch(OperationCanceledException){ShowLink(c.IsCancellationRequested?"Disconnected.":"No video received. Check that the camera is ready and on the same Wi-Fi network.");}
        catch(UnexpectedCameraSize ex){ShowLink($"Camera sent {ex.Width} × {ex.Height}. Select 1024 × 768 on the camera.");}
        catch(InvalidDataException ex){ShowLink(ProtocolMessage(ex.Message,path==null));}
        catch(HttpRequestException){ShowLink("Camera not reachable. Check its address and Wi-Fi connection.");}
        catch(IOException){ShowLink("Connection lost. Reconnect to the camera.");}
        catch(Exception ex){ShowLink($"Could not read the video ({ex.GetType().Name}).");}
        finally {
            _active=null;_connect.Content="Connect";_ip.IsEnabled=true;_pin.IsEnabled=true;PairHint();Signal(false);
            _ready=false;_preview.Source=null;StopCamera();_webcam.IsEnabled=false;
        }
    }
    private sealed class UnexpectedCameraSize(int width,int height) : IOException
    {
        public int Width { get; }=width;
        public int Height { get; }=height;
    }

    // CameraLink’s transport exceptions are not a public localization interface.
    // Expose actionable English UI messages, never raw exception or HTTP body text.
    private static string ProtocolMessage(string detail,bool pairing)
    {
        if(detail.Contains("429",StringComparison.Ordinal) || detail.StartsWith("Too many attempts.",StringComparison.Ordinal))
            return "Too many attempts. Open pairing on the camera again.";
        if(detail.StartsWith("The saved pairing was rejected.",StringComparison.Ordinal))
            return "The camera did not accept the saved pairing. Enter a new code.";
        if(detail.StartsWith("The camera is already streaming.",StringComparison.Ordinal))
            return "Another viewer is using the camera. Close it and reconnect.";
        if(detail.StartsWith("No video from the camera.",StringComparison.Ordinal))
            return "The camera did not capture video. Check that it is ready.";
        return pairing
            ? "Could not pair. Open pairing on the camera and enter a fresh code."
            : "Could not read the camera stream. Reconnect to try again.";
    }
    private async Task Pump(string ip,string path,string? notice,CancellationToken cancel)
    {
        SharedFrameBuffer? writer=null;
        int n=0,frameCount=0; long sampleAt=Stopwatch.GetTimestamp(),uiAt=0,nextOpen=0;
        var bgra=new byte[W*H*4];var nv12=new byte[W*H*3/2];
        try {
            await CameraLink.Receive(ip,path,jpeg=>{
                cancel.ThrowIfCancellationRequested();
                long now=Stopwatch.GetTimestamp();
                var decoder=new JpegBitmapDecoder(new MemoryStream(jpeg,false),BitmapCreateOptions.PreservePixelFormat,BitmapCacheOption.OnLoad);
                var frame=decoder.Frames[0];
                if(frame.PixelWidth!=W || frame.PixelHeight!=H) throw new UnexpectedCameraSize(frame.PixelWidth,frame.PixelHeight);
                if(_output) {
                    if(writer==null && now>=nextOpen){writer=SharedFrameBuffer.OpenWriter();nextOpen=now+Stopwatch.Frequency/5;}
                    if(writer!=null){
                        if(frame.Format==PixelFormats.Bgr32 || frame.Format==PixelFormats.Bgra32)
                            frame.CopyPixels(bgra,W*4,0);
                        else new FormatConvertedBitmap(frame,PixelFormats.Bgr32,null,0).CopyPixels(bgra,W*4,0);
                        Color.Nv12(bgra,nv12,W,H);
                        writer.WriteFrame(nv12);
                    }
                } else if(writer!=null){writer.Dispose();writer=null;}
                frameCount++;n++;
                double elapsed=(now-sampleAt)/(double)Stopwatch.Frequency;
                double fps=elapsed>=1 ? frameCount/elapsed:0;
                if(elapsed>=1){frameCount=0;sampleAt=now;}
                bool first=n==1;
                if(first || now-uiAt>=Stopwatch.Frequency/10 || fps>0) {
                    uiAt=now; frame.Freeze();
                    Dispatcher.InvokeAsync(()=>{
                        if(cancel.IsCancellationRequested)return;
                        _ready=true;_preview.Source=frame;_webcam.IsEnabled=true;
                        if(first){Signal(true);_metrics.Text="1024 × 768";ShowLink("Connected."+notice);}
                        if(fps>0)_metrics.Text=$"1024 × 768  /  {fps:F1} fps";
                    },System.Windows.Threading.DispatcherPriority.Background);
                }
            },cancel);
        } finally {writer?.Dispose();}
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
            _camera=new();_camera.Start();_output=true;_webcam.Content="Disable webcam";
            ShowCamera("Webcam enabled. Select Sony WiFi Webcam in your calling app.");
        }
        catch(Exception ex){StopCamera();ShowCamera($"Windows could not start the webcam (0x{ex.HResult:X8}).");}
    }
    private void StopCamera()
    {
        _output=false;try {_camera?.Dispose();} catch {}
        _camera=null;_webcam.Content="Enable webcam";ShowCamera("");
    }
}
