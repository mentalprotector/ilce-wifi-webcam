package ilce.qualitylab;

import java.util.ArrayList;
import java.util.List;

final class FocusControls {
  private FocusControls(){}
  private static final String[] ORDER={"auto","continuous-picture","continuous-video","dmf","manual","fixed"};
  static List<String> choices(List<String> supported){
    List<String> selectable=new ArrayList<String>();
    if(supported!=null)for(String candidate:ORDER)if(supported.contains(candidate))selectable.add(candidate);
    return selectable;
  }
  static String label(String mode){
    if("auto".equals(mode))return "Single-shot AF (AF-S)";
    if("continuous-picture".equals(mode))return "Continuous AF (AF-C)";
    if("continuous-video".equals(mode))return "Continuous video AF";
    if("dmf".equals(mode))return "Direct manual (DMF)";
    if("manual".equals(mode))return "Manual Focus (MF)";
    if("fixed".equals(mode))return "Fixed focus";
    return mode==null||mode.length()==0?"Unavailable":mode;
  }
  static String next(List<String> supported,String current){
    if(supported==null)return null;
    List<String> selectable=new ArrayList<String>();
    for(String candidate:supported){
      if(candidate==null||selectable.contains(candidate))continue;
      if("auto".equals(candidate)||"continuous-picture".equals(candidate)||
         "continuous-video".equals(candidate)||"dmf".equals(candidate)||
         "manual".equals(candidate)||"fixed".equals(candidate))
        selectable.add(candidate);
    }
    if(selectable.size()==0||(selectable.size()==1&&selectable.contains(current)))return null;
    return selectable.get((selectable.indexOf(current)+1)%selectable.size());
  }
}
