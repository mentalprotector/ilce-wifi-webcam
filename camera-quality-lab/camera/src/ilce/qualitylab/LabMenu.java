package ilce.qualitylab;

/** Keys navigate only; hardware changes require explicit confirmation. */
final class LabMenu {
  static final int CONNECT=0, FOCUS=1, STREAM=2;
  static final int NONE=0, FORGET=1, EXIT=2;
  int tab=CONNECT, row, confirm=NONE;
  boolean shown;

  void reset(){tab=CONNECT;row=0;confirm=NONE;shown=false;}
  void tabs(int direction){
    if(!shown||confirm!=NONE)return;
    tab=(tab+direction+3)%3;row=0;
  }
  void steps(int direction,int count){
    if(!shown)return;
    if(confirm==NONE&&count>0)row=Math.max(0,Math.min(count-1,row+direction));
  }
  void clamp(int count){row=Math.max(0,Math.min(count-1,row));}
  void back(){
    if(confirm!=NONE){confirm=NONE;return;}
    shown=false;
  }
  void toggle(){if(confirm!=NONE)confirm=NONE;else shown=!shown;}
  void ask(int action){if(shown)confirm=action;}
  int accept(){int result=confirm;confirm=NONE;return result;}
}
