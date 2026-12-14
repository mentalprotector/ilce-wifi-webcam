using System.IO;
using System.Net;
using System.Net.Http;
using System.Net.Sockets;
using System.Text;
using System.Text.RegularExpressions;

namespace SonyWifiWebcam.App;
internal sealed class CameraLink
{
    private static readonly HttpClient Http = new(new SocketsHttpHandler {
        AllowAutoRedirect=false, UseProxy=false, ConnectTimeout=TimeSpan.FromSeconds(4)
    }) { Timeout=Timeout.InfiniteTimeSpan };
    public static bool IsLanIp(string text)
    {
        if (!IPAddress.TryParse(text,out var ip) || ip.AddressFamily!=AddressFamily.InterNetwork || ip.ToString()!=text) return false;
        var a=ip.GetAddressBytes();
        return a[0]==10 || a[0]==192 && a[1]==168 || a[0]==172 && a[1]>=16 && a[1]<=31;
    }
    public static bool IsPath(string text) => Regex.IsMatch(text,@"\A/[a-f0-9]{32}/mjpeg\z",RegexOptions.CultureInvariant);
    public static bool IsCode(string text) => Regex.IsMatch(text,@"\A[0-9]{6}\z",RegexOptions.CultureInvariant);
    public static async Task<string> Pair(string ip,string code,CancellationToken cancel)
    {
        if(!IsLanIp(ip)||!IsCode(code)) throw new InvalidDataException("Проверь IP и шестизначный код с Sony.");
        using var c=CancellationTokenSource.CreateLinkedTokenSource(cancel);
        c.CancelAfter(TimeSpan.FromSeconds(6));
        using var req=new HttpRequestMessage(HttpMethod.Post,new Uri($"http://{ip}:8080/pair"));
        req.Content=new FormUrlEncodedContent([new("code",code)]);
        using var res=await Http.SendAsync(req,HttpCompletionOption.ResponseHeadersRead,c.Token);
        if(res.StatusCode!=HttpStatusCode.OK)
            throw new InvalidDataException(res.StatusCode switch {
                HttpStatusCode.NotFound => "На Sony нужен новый APK и активный режим Pair.",
                HttpStatusCode.Forbidden or HttpStatusCode.Unauthorized => "Код неверный или истёк. Открой Pair на Sony снова.",
                HttpStatusCode.TooManyRequests => "Слишком много попыток. Открой Pair на Sony снова.",
                _ => $"Sony не приняла код (HTTP {(int)res.StatusCode})."
            });
        if(res.Content.Headers.ContentType?.MediaType!="text/plain") throw new InvalidDataException("Sony вернула неожиданный ответ на подключение.");
        using var input=await res.Content.ReadAsStreamAsync(c.Token);
        byte[] buffer=new byte[80]; int n=0,r;
        while(n<buffer.Length && (r=await input.ReadAsync(buffer.AsMemory(n),c.Token))>0) n+=r;
        string path=Encoding.ASCII.GetString(buffer,0,n);
        if(!IsPath(path)) throw new InvalidDataException("Sony вернула неожиданный адрес потока.");
        return path;
    }
    public static async Task Receive(string ip,string path, Action<byte[]> onFrame,CancellationToken cancel)
    {
        if(!IsLanIp(ip)||!IsPath(path)) throw new InvalidDataException("Недопустимый адрес камеры.");
        using var c=CancellationTokenSource.CreateLinkedTokenSource(cancel);
        c.CancelAfter(TimeSpan.FromSeconds(10));
        using var res=await Http.GetAsync(new Uri($"http://{ip}:8080{path}"),HttpCompletionOption.ResponseHeadersRead,c.Token);
        if(res.StatusCode!=HttpStatusCode.OK) {
            if(res.StatusCode is HttpStatusCode.NotFound or HttpStatusCode.Forbidden) throw new InvalidDataException("Sony не приняла сохранённое подключение. Введи новый код.");
            if(res.StatusCode==HttpStatusCode.Conflict) throw new InvalidDataException("Камера уже передаёт видео. Закрой другой просмотр и попробуй снова.");
            if(res.StatusCode==HttpStatusCode.ServiceUnavailable) throw new InvalidDataException("Sony не получила кадры. Проверь, что она готова к съёмке.");
            throw new InvalidDataException($"Поток недоступен (HTTP {(int)res.StatusCode}).");
        }
        var type=res.Content.Headers.ContentType;
        var boundary=type?.Parameters.FirstOrDefault(x=>x.Name.Equals("boundary",StringComparison.OrdinalIgnoreCase))?.Value?.Trim('"');
        if(type?.MediaType!="multipart/x-mixed-replace" || boundary is null || !Regex.IsMatch(boundary,@"\A[A-Za-z0-9_.-]{1,60}\z"))
            throw new InvalidDataException("Ответ Sony не похож на поток MJPEG.");
        using var input=await res.Content.ReadAsStreamAsync(c.Token);
        await ReadMjpeg(input,boundary,onFrame,c);
    }
    // Camera sends a separate Content-Length on each part. Deliberately reject unspecified sizes.
    internal static async Task ReadMjpeg(Stream input,string boundary,Action<byte[]> onFrame,CancellationTokenSource c)
    {
        var reader=new BufferedReader(input,c.Token);
        bool hasFrame=false;
        while(true) {
            c.CancelAfter(TimeSpan.FromSeconds(5));
            string line=await reader.Line();
            if(line=="") line=await reader.Line();
            if(line=="--"+boundary+"--") {
                if(!hasFrame) throw new EndOfStreamException("Sony закрыла поток, не прислав кадры.");
                return;
            }
            if(line!="--"+boundary) throw new InvalidDataException("Неверная граница кадра Sony.");
            int size=0; bool jpeg=false, ended=false;
            for(int i=0;i<16;i++) {
                line=await reader.Line();
                if(line==""){ended=true;break;}
                int k=line.IndexOf(':');
                if(k<1) throw new InvalidDataException("Неизвестный заголовок кадра.");
                if(line[..k].Equals("Content-Length",StringComparison.OrdinalIgnoreCase)) {
                    if(size!=0 || !int.TryParse(line[(k+1)..].Trim(),out size) || size is <4 or >1_048_576)
                        throw new InvalidDataException("Недопустимый размер JPEG.");
                }
                if(line[..k].Equals("Content-Type",StringComparison.OrdinalIgnoreCase))
                    jpeg=line[(k+1)..].Trim().Equals("image/jpeg",StringComparison.OrdinalIgnoreCase);
            }
            if(!ended || size==0 || !jpeg) throw new InvalidDataException("Поток без JPEG или размера кадра.");
            var frame = new byte[size];
            await reader.Exact(frame);
            onFrame(TrimJpeg(frame));
            hasFrame=true;
        }
    }
    internal static byte[] TrimJpeg(byte[] frame)
    {
        if(frame.Length<4 || frame[0]!=0xff || frame[1]!=0xd8) throw new InvalidDataException("Sony прислала неполный JPEG.");
        // The Sony device buffer is aligned and may carry trailing padding after EOI.
        int last=Math.Max(2,frame.Length-512);
        for(int i=frame.Length-2;i>=last;i--)
            if(frame[i]==0xff&&frame[i+1]==0xd9)
                return i+2==frame.Length?frame:frame[..(i+2)];
        throw new InvalidDataException("Sony прислала неполный JPEG.");
    }
    private sealed class BufferedReader(Stream stream,CancellationToken token)
    {
        private readonly byte[] _buffer=new byte[32768];
        private int _offset,_available;
        public async Task<string> Line()
        {
            var line=new byte[1024]; int n=0;
            while(n<line.Length){
                if(_offset==_available) await Fill();
                byte b=_buffer[_offset++];
                if(b==10) return Encoding.ASCII.GetString(line,0,n>0 && line[n-1]==13?n-1:n);
                line[n++]=b;
            }
            throw new InvalidDataException("Слишком длинный заголовок кадра.");
        }
        public async Task Exact(byte[] frame)
        {
            int p=0;
            while(p<frame.Length) {
                if(_offset==_available) await Fill();
                int n=Math.Min(frame.Length-p,_available-_offset);
                Buffer.BlockCopy(_buffer,_offset,frame,p,n); _offset+=n;p+=n;
            }
        }
        private async Task Fill(){
            _offset=0;
            _available=await stream.ReadAsync(_buffer,token);
            if(_available==0) throw new EndOfStreamException("Sony закрыла поток.");
        }
    }
}
