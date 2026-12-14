package ilce.qualitylab;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.view.View;

/** Optical-size surface overlay; remains readable on the camera's small LCD. */
final class LabOverlay extends View {
  private static final int BAR=0xff252c35, TAB=0xff333c46, SHEET=0xee18202a,
      WHITE=0xfff0f3f5, MUTED=0xffb7c1cc, FAINT=0xff526171,
      ORANGE=0xffffa942, INK=0xff21170c, GREEN=0xff9fdfb7;
  private static final String[] TABS={"Wi-Fi","Focus","Stream"};
  private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Probe host;
  private final Drawable logo;
  LabOverlay(Probe h){
    super(h);host=h;
    int id=h.getResources().getIdentifier("ic_launcher","drawable",h.getPackageName());
    logo=id==0?null:h.getResources().getDrawable(id);
  }

  private void header(Canvas c,String state,boolean sheet){
    int ink="Connected".equals(state)?GREEN:"Ready".equals(state)?WHITE:ORANGE;
    fill(c,0,0,480,38,sheet?BAR:0xde151a22);
    if(logo!=null){logo.setBounds(9,4,39,34);logo.draw(c);}
    label(c,"ILCE WiFi Webcam",48,26,282,19,WHITE,true);
    fill(c,350,7,468,31,0xff121920);
    fill(c,359,16,365,22,ink);
    label(c,state,374,24,90,16,ink,true);
  }

  private void fill(Canvas c,float x,float y,float end,float bottom,int color){
    p.setColor(color);c.drawRect(x,y,end,bottom,p);
  }
  private void label(Canvas c,String s,float x,float y,float max,float size,int color,boolean bold){
    p.setColor(color);p.setTextSize(size);p.setTypeface(bold?Typeface.DEFAULT_BOLD:Typeface.DEFAULT);
    if(p.measureText(s)>max){
      int n=p.breakText(s,true,Math.max(0,max-p.measureText("...")),null);
      s=s.substring(0,n)+"...";
    }
    c.drawText(s,x,y,p);
  }

  @Override protected void onDraw(Canvas c){
    super.onDraw(c);
    if(getWidth()<=0||getHeight()<=0)return;
    c.save();c.scale(getWidth()/480f,getHeight()/320f);
    final LabMenu m=host.menu;
    header(c,host.viewState(),m.shown);
    if(!m.shown){
      fill(c,0,291,480,320,0xde151a22);
      label(c,"MENU",12,312,58,16,ORANGE,true);
      label(c,"Settings",73,312,99,16,WHITE,false);
      label(c,host.previewStatusLine(),171,312,297,15,MUTED,false);
      c.restore();return;
    }

    for(int i=0;i<3;i++){
      int x=i*160;fill(c,x,40,x+159,74,i==m.tab?TAB:BAR);
      if(i==m.tab)fill(c,x,71,x+159,74,ORANGE);
      label(c,TABS[i],x+13,63,131,18,i==m.tab?WHITE:MUTED,i==m.tab);
    }

    final int edge=m.tab==LabMenu.CONNECT?480:340;
    fill(c,0,74,edge,282,SHEET);
    fill(c,0,74,edge,75,FAINT);
    label(c,host.tabTitle(),12,98,edge-24,18,WHITE,true);
    label(c,host.tabSubtitle(),12,119,edge-24,15,MUTED,false);
    final int count=host.visibleRows();
    final int first=Math.max(0,Math.min(m.row-1,count-4));
    for(int i=first;i<count&&i<first+4;i++){
      final int top=128+(i-first)*36;
      boolean selected=i==m.row;
      fill(c,9,top,edge-9,top+33,selected?ORANGE:0xff2b3541);
      label(c,host.rowLabel(i),17,top+22,edge-89,17,selected?INK:WHITE,selected);
      if(host.rowActive(i))label(c,"SET",edge-57,top+22,40,13,selected?INK:GREEN,true);
    }
    if(count==0)label(c,"No selectable modes reported",12,154,edge-26,17,MUTED,true);

    fill(c,0,282,480,320,BAR);
    fill(c,0,282,480,283,FAINT);
    label(c,"L/R tabs    U/D rows    OK select    MENU preview",11,299,460,14,WHITE,false);
    label(c,host.menuFooter(),11,315,460,13,MUTED,false);

    if(m.confirm!=LabMenu.NONE){
      fill(c,0,74,480,282,0xca0e141b);
      fill(c,35,111,445,238,0xff26303b);
      fill(c,35,111,445,114,ORANGE);
      label(c,m.confirm==LabMenu.EXIT?"Exit webcam?":"Forget paired PCs?",52,147,375,25,WHITE,true);
      label(c,"This ends any active stream.",52,177,375,17,MUTED,false);
      label(c,"CENTER confirm   /   MENU or BACK cancel",52,214,375,16,ORANGE,true);
    }
    c.restore();
  }
}
