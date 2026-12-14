using System.ComponentModel;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;

namespace SonyWifiWebcam.App;
internal static class PairStore
{
    static readonly string FilePath=Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),"SonyWiFiWebcam","pair-v1.bin");
    internal static (string ip,string path)? Read()
    {
        try {
            if(!File.Exists(FilePath)||new FileInfo(FilePath).Length>4096) return null;
            var text=Encoding.ASCII.GetString(Protect(File.ReadAllBytes(FilePath),false)).Split('\n');
            return text.Length==2 && CameraLink.IsLanIp(text[0]) && CameraLink.IsPath(text[1])?(text[0],text[1]):null;
        } catch { return null; }
    }
    internal static void Save(string ip,string path)
    {
        Directory.CreateDirectory(Path.GetDirectoryName(FilePath)!);
        string tmp=FilePath+".tmp";
        File.WriteAllBytes(tmp,Protect(Encoding.ASCII.GetBytes(ip+"\n"+path),true));
        File.Move(tmp,FilePath,true);
    }
    internal static void Forget() { if(File.Exists(FilePath)) File.Delete(FilePath); }
    [StructLayout(LayoutKind.Sequential)] struct Blob { public int Count; public IntPtr Data; }
    [DllImport("crypt32.dll",CharSet=CharSet.Unicode,SetLastError=true)]
    [return:MarshalAs(UnmanagedType.Bool)]
    static extern bool CryptProtectData(ref Blob input,string? description,IntPtr extra,IntPtr reserved,IntPtr prompt,int flags,out Blob output);
    [DllImport("crypt32.dll",CharSet=CharSet.Unicode,SetLastError=true)]
    [return:MarshalAs(UnmanagedType.Bool)]
    static extern bool CryptUnprotectData(ref Blob input,IntPtr description,IntPtr extra,IntPtr reserved,IntPtr prompt,int flags,out Blob output);
    [DllImport("kernel32.dll")] static extern IntPtr LocalFree(IntPtr pointer);
    static byte[] Protect(byte[] bytes,bool encrypt)
    {
        var handle=GCHandle.Alloc(bytes,GCHandleType.Pinned);
        var input=new Blob{Count=bytes.Length,Data=handle.AddrOfPinnedObject()};
        Blob output=default;
        try {
            bool ok=encrypt
                ? CryptProtectData(ref input,null,IntPtr.Zero,IntPtr.Zero,IntPtr.Zero,1,out output)
                : CryptUnprotectData(ref input,IntPtr.Zero,IntPtr.Zero,IntPtr.Zero,IntPtr.Zero,1,out output);
            if(!ok) throw new Win32Exception(Marshal.GetLastWin32Error());
            var result=new byte[output.Count];
            Marshal.Copy(output.Data,result,0,result.Length);
            return result;
        } finally { if(output.Data!=IntPtr.Zero) LocalFree(output.Data); handle.Free(); }
    }
}
