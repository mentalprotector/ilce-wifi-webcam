package ilce.qualitylab;
import java.util.Arrays;
final class FocusControlsTest {
  public static void main(String[] args) {
    if(FocusControls.next(null,"auto")!=null ||
       FocusControls.next(Arrays.asList("auto","auto","macro",null),"auto")!=null ||
       !"manual".equals(FocusControls.next(Arrays.asList("auto","manual"),"auto")) ||
       !"auto".equals(FocusControls.next(Arrays.asList("auto","manual"),"manual")) ||
       !"continuous-video".equals(FocusControls.next(Arrays.asList("macro","continuous-video"),"macro")))
       throw new AssertionError("Focus mode selection");
    System.out.println("Focus mode selection: 5 checks pass");
  }
}
