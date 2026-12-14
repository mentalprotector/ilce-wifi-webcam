using System.Text;
using SonyWifiWebcam.App;
static void Check(bool condition,string name){if(!condition)throw new Exception(name);Console.WriteLine("PASS "+name);}
static byte[] Multipart(int frameSize,byte[] jpg) => Encoding.ASCII.GetBytes($"--frame\r\nContent-Type: image/jpeg\r\nContent-Length: {frameSize}\r\n\r\n").Concat(jpg).Concat(Encoding.ASCII.GetBytes("\r\n--frame--\r\n")).ToArray();
Check(CameraLink.IsLanIp("10.0.0.1")&&CameraLink.IsLanIp("172.31.0.254")&&CameraLink.IsLanIp("192.168.10.148")&&!CameraLink.IsLanIp("8.8.8.8")&&!CameraLink.IsLanIp("127.0.0.1")&&!CameraLink.IsLanIp("0xC0A80001")&&!CameraLink.IsLanIp("192.168.1.1:8080"),"Canonical private IPv4 only");
Check(CameraLink.IsCode("012345")&&!CameraLink.IsCode("123456\n")&&!CameraLink.IsCode("１２３４５６")&&!CameraLink.IsCode("12345"),"Exactly six ASCII digits");
string token=new string('a',32);
Check(CameraLink.IsPath($"/{token}/mjpeg")&&!CameraLink.IsPath($"http://elsewhere/{token}/mjpeg")&&!CameraLink.IsPath($"/{token}/mjpeg?external=1")&&!CameraLink.IsPath($"/{token}/mjpeg\n")&&!CameraLink.IsPath($"//{token}/mjpeg"),"Only expected token path accepted");
byte[] jpg=[255,216,7,9,255,217];
using var cts=new CancellationTokenSource();
var received=new List<byte[]>();
await CameraLink.ReadMjpeg(new Fragmented(Multipart(jpg.Length,jpg)), "frame",received.Add,cts);
Check(received.Count==1&&received[0].SequenceEqual(jpg),"Fragmented multipart boundary, headers and JPEG reassembled");
try {await CameraLink.ReadMjpeg(new Fragmented(Multipart(1_048_577,jpg)), "frame",_=>{},cts);throw new Exception("Oversized part accepted");}
catch(InvalidDataException){Check(true,"Oversized part rejected");}
try {await CameraLink.ReadMjpeg(new Fragmented(Multipart(6,[255,216,7,9,0,0])), "frame",_=>{},cts);throw new Exception("Malformed JPEG accepted");}
catch(InvalidDataException){Check(true,"Missing JPEG EOI rejected");}
var padded=jpg.Concat(new byte[127]).ToArray();
Check(CameraLink.TrimJpeg(padded).SequenceEqual(jpg),"Sony aligned buffer padding removed");
try {CameraLink.TrimJpeg(jpg.Concat(new byte[512]).ToArray());throw new Exception("EOI outside final 512 bytes accepted");}
catch(InvalidDataException){Check(true,"EOI search remains bounded");}
Check(CameraLink.TrimJpeg(new byte[]{255,216,255,217,3,255,217,0}).Length==7,"Last trailing EOI wins");
var buf=new byte[6];
Color.Nv12(new byte[16],buf,2,2);
Check(buf.SequenceEqual(new byte[]{16,16,16,16,128,128}),"NV12 black fixture");
Color.Nv12(Enumerable.Repeat((byte)255,16).ToArray(),buf,2,2);
Check(buf.SequenceEqual(new byte[]{235,235,235,235,128,128}),"NV12 white fixture");
sealed class Fragmented(byte[] source):MemoryStream(source){
    public override ValueTask<int> ReadAsync(Memory<byte> b,CancellationToken cancel=default)=>base.ReadAsync(b[..Math.Min(3,b.Length)],cancel);
}
