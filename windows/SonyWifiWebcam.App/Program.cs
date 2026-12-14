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
        if(!isFirst){MessageBox.Show("Sony WiFi Webcam уже открыта. Найди её на панели задач.","Sony WiFi Webcam");return;}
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
    private Brush Tone(string key) => (Brush)FindResource(key);
    private void ShowLink(string text, string tone="Muted") { _link.Text=text;_link.Foreground=Tone(tone); }
    private void ShowCamera(string text, string tone="Muted") { _cam.Text=text;_cam.Foreground=Tone(tone); }
    private void Signal(bool live, bool waiting=false)
    {
        _signalLabel.Text=live?"В ЭФИРЕ":waiting?"ПОДКЛЮЧЕНИЕ":"НЕТ СИГНАЛА";
        _signalLabel.Foreground=_signalDot.Fill=Tone(live?"Green":waiting?"Accent":"Muted");
        _previewPlaceholder.Visibility=live?Visibility.Collapsed:Visibility.Visible;
        _placeholderTitle.Text=waiting?"Подключаем Sony":"Ожидаем камеру";
        if(!live)_metrics.Text="— × —  •  — к/с";
    }
    private void PairHint()
    {
        bool saved=_ip.Text.Trim()==_pairedIp&&_pairedPath!=null;
        _pairHint.Text=saved?"Эта Sony уже запомнена. Код можно не вводить.":"Нажми Pair на Sony, чтобы получить код.";
        _forget.IsEnabled=_active==null&&_pairedPath!=null;
    }
    public MainWindow()
    {
        InitializeComponent();
        _connect.Click+=(_,_)=>Connect();
        _webcam.Click+=(_,_)=>ToggleCamera();
        _forget.Click+=(_,_)=>Forget();
        _ip.KeyDown+=(_,e)=>{if(e.Key==System.Windows.Input.Key.Enter){if(_pairedPath!=null&&_ip.Text.Trim()==_pairedIp)Connect();else _pin.Focus();e.Handled=true;}};
        _pin.KeyDown+=(_,e)=>{if(e.Key==System.Windows.Input.Key.Enter){Connect();e.Handled=true;}};
        _ip.TextChanged+=(_,_)=>PairHint();
        if(PairStore.Read() is {} saved){_pairedIp=saved.ip;_pairedPath=saved.path;_ip.Text=saved.ip;ShowLink("Камера сохранена.");}
        else ShowLink("Камера не подключена.");
        PairHint();
        Loaded+=(_,_)=>{if(_pairedPath!=null)_connect.Focus();else _ip.Focus();};
        Closed+=(_,_)=>{_active?.Cancel();StopCamera();};
    }
    private void Forget()
    {
        _active?.Cancel();
        try {PairStore.Forget();}
        catch { ShowLink("Не удалось удалить сохранённую привязку.","Warn");return; }
        (_pairedIp,_pairedPath)=(null,null);_pin.Clear();
        _preview.Source=null;ShowLink("Привязка удалена из Windows.");Signal(false);PairHint();
        _ready=false;StopCamera();
    }
    private async void Connect()
    {
        if(_active!=null){_active.Cancel();return;}
        string ip=_ip.Text.Trim(),pin=_pin.Password.Trim();
        if(!CameraLink.IsLanIp(ip)){ShowLink("Введи локальный IP камеры, например 192.168.1.24.","Warn");_ip.Focus();return;}
        string? path=pin.Length==0 && ip==_pairedIp?_pairedPath:null;
        if(path==null && !CameraLink.IsCode(pin)){ShowLink("Введи шестизначный код с Sony.","Warn");_pin.Focus();return;}
        _pin.Clear();_ready=false;_webcam.IsEnabled=false;_preview.Source=null;
        using var c=new CancellationTokenSource();_active=c;
        Signal(false,true);_connect.Content="Отключить";_forget.IsEnabled=false;_ip.IsEnabled=false;_pin.IsEnabled=false;
        string? storageNotice=null;
        try {
            ShowLink(path==null?"Проверяю код…":"Подключаюсь к Sony…");
            if(path==null) {
                path=await CameraLink.Pair(ip,pin,c.Token);(_pairedIp,_pairedPath)=(ip,path);
                try{PairStore.Save(ip,path);}catch{storageNotice=" Код действует в этом окне, но не удалось сохранить привязку.";}
            }
            ShowLink("Жду первый кадр…"+storageNotice);
            string target=path;
            await Task.Run(()=>Pump(ip,target,storageNotice,c.Token),c.Token);
            ShowLink("Поток остановлен на Sony.","Warn");
        }
        catch(OperationCanceledException){ShowLink(c.IsCancellationRequested?"Камера отключена.":"Sony не прислала кадр. Проверь Wi-Fi и режим камеры.",c.IsCancellationRequested?"Muted":"Warn");}
        catch(InvalidDataException ex){ShowLink(ex.Message,"Warn");}
        catch(HttpRequestException){ShowLink("Sony недоступна. Проверь IP, Wi-Fi и приложение на камере.","Warn");}
        catch(IOException){ShowLink("Соединение прервалось. Подключи Sony снова.","Warn");}
        catch(Exception ex){ShowLink($"Ошибка чтения видео ({ex.GetType().Name}).","Warn");}
        finally {
            _active=null;_connect.Content="Подключить";_ip.IsEnabled=true;_pin.IsEnabled=true;PairHint();Signal(false);
            _ready=false;_preview.Source=null;StopCamera();_webcam.IsEnabled=false;
        }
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
                if(frame.PixelWidth!=W || frame.PixelHeight!=H) throw new InvalidDataException($"Sony прислала {frame.PixelWidth}×{frame.PixelHeight}; выбери режим 1024×768.");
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
                        if(first){Signal(true);_metrics.Text="1024 × 768  •  — к/с";ShowLink("Sony подключена."+notice,notice==null?"Green":"Warn");ShowCamera("Готово к включению. Микрофон выбери отдельно в звонке.");}
                        if(fps>0)_metrics.Text=$"1024 × 768  •  {fps:F1} к/с";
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
            ShowCamera("Компонент веб-камеры не установлен. Предпросмотр работает.","Warn");
            return;
        }
        try {
            _camera=new();_camera.Start();_output=true;_webcam.Content="Выключить веб-камеру";
            ShowCamera("Включена. В настройках видео выбери Sony WiFi Webcam.","Green");
        }
        catch(Exception ex){StopCamera();ShowCamera($"Windows не создала веб-камеру (0x{ex.HResult:X8}).","Warn");}
    }
    private void StopCamera()
    {
        _output=false;try {_camera?.Dispose();} catch {}
        _camera=null;_webcam.Content="Включить веб-камеру";ShowCamera(_ready?"Веб-камера выключена.":"Сначала подключи Sony. Микрофон выбери отдельно в звонке.");
    }
}
