package ilce.qualitylab;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.SecureRandom;
import java.util.Locale;

/** Local HTTP pairing authority. UI owns open/close; server threads may only submit guesses. */
final class LocalPairing {
  static final long PIN_LIFETIME_MS=90000;
  static final int MAX_TRIES=5;
  static final String FORM="application/x-www-form-urlencoded";
  private static final String HEX="0123456789abcdef";

  interface Clock { long now(); }
  private final Clock clock;
  private final SecureRandom random;
  private String token,code;
  private long until;
  private int remaining;
  private boolean paired,stopped;

  LocalPairing(String token,SecureRandom random,Clock clock){
    if(!isToken(token))throw new IllegalArgumentException("Invalid stream token");
    this.token=token;this.random=random;this.clock=clock;
  }
  static boolean isToken(String value){return value!=null&&value.matches("[0-9a-f]{32}");}
  static String freshToken(SecureRandom rng){
    byte[] bytes=new byte[16];rng.nextBytes(bytes);
    StringBuilder s=new StringBuilder(32);
    for(byte b:bytes){s.append(HEX.charAt((b&255)>>>4));s.append(HEX.charAt(b&15));}
    return s.toString();
  }
  synchronized String root(){return "/"+token;}
  synchronized void open(){
    if(stopped)return;
    code=String.format(Locale.US,"%06d",random.nextInt(1000000));
    until=clock.now()+PIN_LIFETIME_MS;
    remaining=MAX_TRIES;
    paired=false;
  }
  synchronized void replaceToken(String replacement){
    if(!isToken(replacement))throw new IllegalArgumentException("Invalid stream token");
    token=replacement;
    code=null;remaining=0;until=0;paired=false;
  }
  synchronized void close(){stopped=true;code=null;remaining=0;until=0;paired=false;}
  static final class Display {
    final String code;final int seconds;final boolean locked,paired;
    Display(String c,int s,boolean l,boolean p){code=c;seconds=s;locked=l;paired=p;}
  }
  synchronized Display display(){
    long left=until-clock.now();
    return new Display(left>0&&remaining>0&&!stopped?code:null,
      left>0?(int)((left+999)/1000):0,!stopped&&left>0&&code!=null&&remaining==0,paired);
  }

  static final class Reply {
    final String status,body;
    Reply(String s,String b){status=s;body=b;}
  }
  static final class Request {
    final String method,path,type,length;
    final boolean encoded;
    Request(String m,String p,String t,String l,boolean e){method=m;path=p;type=t;length=l;encoded=e;}
  }
  static final class BadRequest extends IOException {
    private static final long serialVersionUID=1L;
    BadRequest(){super("Invalid request");}
  }

  /** Strict small form route; neither diagnostics nor errors contain PINs or access tokens. */
  Reply pair(Request req,InputStream in)throws IOException{
    if(!"POST".equals(req.method))return new Reply("405 Method Not Allowed","Use POST");
    String type=req.type;
    if(type==null||!FORM.equalsIgnoreCase(type.split(";",2)[0].trim())){
      return new Reply("415 Unsupported Media Type","Send a form");
    }
    if(req.encoded||!"11".equals(req.length))return new Reply("400 Bad Request","Invalid pairing form");
    byte[] body=new byte[11];
    int n=0;
    while(n<body.length){int read=in.read(body,n,body.length-n);if(read<0)return new Reply("400 Bad Request","Incomplete pairing form");n+=read;}
    String form=new String(body,"US-ASCII");
    if(!form.matches("code=[0-9]{6}"))return new Reply("400 Bad Request","Invalid pairing form");
    return submit(form.substring(5));
  }
  private synchronized Reply submit(String guess){
    if(stopped||code==null||clock.now()>=until)return new Reply("403 Forbidden","Pairing is closed or expired");
    if(remaining==0)return new Reply("429 Too Many Requests","Press Center on the camera to open a new code");
    int diff=0;
    for(int i=0;i<6;i++)diff|=guess.charAt(i)^code.charAt(i);
    if(diff!=0){
      --remaining;
      if(remaining==0)return new Reply("429 Too Many Requests","Press Center on the camera to open a new code");
      return new Reply("403 Forbidden","Incorrect pairing code");
    }
    code=null;paired=true;remaining=0;
    return new Reply("200 OK",root()+"/mjpeg");
  }

  static Request readRequest(InputStream in)throws IOException{
    String req=line(in);
    if(req==null)return null;
    String[] parts=req.split(" ");
    if(parts.length!=3||(!"HTTP/1.1".equals(parts[2])&&!"HTTP/1.0".equals(parts[2])))throw new BadRequest();
    String type=null,length=null;
    boolean encoded=false;
    for(int i=0;i<32;i++){
      String h=line(in);
      if(h==null)throw new BadRequest();
      if(h.length()==0)return new Request(parts[0],parts[1],type,length,encoded);
      int colon=h.indexOf(':');
      if(colon<=0)throw new BadRequest();
      String name=h.substring(0,colon).trim(),value=h.substring(colon+1).trim();
      if("Content-Type".equalsIgnoreCase(name)){
        if(type!=null)throw new BadRequest();
        type=value;
      }else if("Content-Length".equalsIgnoreCase(name)){
        if(length!=null)throw new BadRequest();
        length=value;
      }else if("Transfer-Encoding".equalsIgnoreCase(name))encoded=true;
    }
    throw new BadRequest();
  }
  private static String line(InputStream in)throws IOException{
    ByteArrayOutputStream b=new ByteArrayOutputStream(64);
    while(b.size()<2048){
      int c=in.read();
      if(c<0)return null;
      if(c==10)return new String(b.toByteArray(),"US-ASCII").trim();
      if(c!=13)b.write(c);
    }
    throw new BadRequest();
  }
}
