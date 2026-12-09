package dev.cloudflight;
import dev.cloudflight.ui.widget.UpdateHistoryList;import dev.cloudflight.ui.settings.UpdateHistoryScroll;import java.util.*;import net.minecraft.client.gui.*;import net.minecraft.client.input.MouseButtonEvent;
public final class UpdateHistoryListTest {
 static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
 public static void main(String[] args){
  int total=105;var records=new ArrayList<HubUpdater.UpdateRecord>();for(int i=total;i>0;i--)records.add(new HubUpdater.UpdateRecord("0.10."+i,"2026-12-05","Notes "+i+"\n"+"detail ".repeat(20)));
  var font=new Font();var state=new UpdateHistoryScroll();var widget=new UpdateHistoryList(10,10,200,80,font,()->records,state);var graphics=new GuiGraphicsExtractor();widget.draw(graphics);
  check(state.shown(total)==20&&font.requests.stream().filter(s->s.startsWith("v0.10.")).count()==20,"initial layout did not limit to latest 20 releases");int wrapped=font.requests.size();widget.draw(graphics);check(wrapped==font.requests.size(),"unchanged frame rewrapped every release");
  check(!widget.mouseScrolled(0,0,0,-1)&&state.offset()==0,"wheel outside list scrolled history");
  state.scrollBy(state.maximum(),records.size());check(state.shown(total)==20,"reaching bottom eagerly loaded older releases");double old=state.offset();widget.mouseScrolled(20,20,0,-1);
  check(state.shown(total)==40&&state.offset()==old+26,"bottom overscroll did not append 20 or jumped the viewport");
  while(state.more(total)){int before=state.shown(total);state.scrollBy(state.maximum()-state.offset(),total);widget.mouseScrolled(20,20,0,-1);check(state.shown(total)==Math.min(total,before+20),"older history stopped loading after 64 releases");}
  widget.mouseScrolled(20,20,0,-10000);check(state.offset()==state.maximum()&&state.shown(total)==total,"end of full history grew or escaped bounds");
  double end=state.offset();widget.mouseScrolled(20,20,0,Double.NaN);check(state.offset()==end,"invalid wheel input corrupted scroll");widget.mouseScrolled(20,20,0,0.25);check(state.offset()<end,"smooth upward scrolling failed");
  var longFont=new Font();var longState=new UpdateHistoryScroll();var longWidget=new UpdateHistoryList(0,0,80,80,longFont,()->List.of(new HubUpdater.UpdateRecord("1","","START\n"+"x".repeat(1000)+"\nEND_OF_RELEASE")),longState);var longGraphics=new GuiGraphicsExtractor();
  for(int i=0;i<100;i++){longWidget.draw(longGraphics);longWidget.mouseScrolled(20,20,0,-1);}check(longGraphics.visible.stream().anyMatch(s->s.contains("END_OF_RELEASE")),"long release notes were truncated instead of scrollable");
  var dragState=new UpdateHistoryScroll();var dragWidget=new UpdateHistoryList(10,10,200,80,new Font(),()->records,dragState);dragWidget.draw(new GuiGraphicsExtractor());dragWidget.onClick(new MouseButtonEvent(205,15),false);dragWidget.drag(new MouseButtonEvent(205,300));check(dragState.shown(total)==40,"dragging past bottom did not load next batch");dragWidget.onRelease(new MouseButtonEvent(205,300));double released=dragState.offset();dragWidget.drag(new MouseButtonEvent(205,500));check(dragState.offset()==released,"released scrollbar kept dragging");
  var emptyState=new UpdateHistoryScroll();new UpdateHistoryList(0,0,100,60,new Font(),List::of,emptyState).draw(new GuiGraphicsExtractor());check(emptyState.shown(0)==0,"empty history showed phantom records");
  System.out.println("Passed real history widget: all 105 releases in batches of 20, bottom overscroll, stable offset, full long notes, clipping, layout cache, outside wheel, smooth scrolling and scrollbar drag/release");
 }
}
