package dev.cloudflight.ui.widget;

import dev.cloudflight.HubUpdater;
import dev.cloudflight.ui.settings.UpdateHistoryScroll;
import dev.cloudflight.ui.theme.HubTheme;
import java.util.*;
import java.util.function.Supplier;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** Continuous release notes: wrapped once per batch/width, clipped and rendered only in the viewport. */
public final class UpdateHistoryList extends AbstractWidget {
    private static final int LINE=13,BAR=6;
    private record Row(FormattedCharSequence text,int color){}
    private final Font font;
    private final Supplier<List<HubUpdater.UpdateRecord>> source;
    private final UpdateHistoryScroll scroll;
    private List<HubUpdater.UpdateRecord> cached=List.of();
    private List<Row> lines=List.of();
    private int cachedWidth=-1,cachedCount=-1;
    private boolean dragging;
    private double dragOffset;

    public UpdateHistoryList(int x,int y,int w,int h,Font font,Supplier<List<HubUpdater.UpdateRecord>> source,UpdateHistoryScroll scroll){
        super(x,y,w,h,Component.literal("版本更新记录，滚轮查看，底部继续下滑加载更早记录"));
        this.font=font;this.source=source;this.scroll=scroll;
    }
    private void layout(){
        var records=source.get();int shown=scroll.shown(records.size());
        if(cachedWidth!=width||cachedCount!=shown||!cached.equals(records)){
            cached=List.copyOf(records);cachedWidth=width;cachedCount=shown;
            var next=new ArrayList<Row>();int textWidth=Math.max(1,width-22);
            for(var release:records.subList(0,shown)){
                append(next,"v"+release.version()+(release.date().isBlank()?"":" · "+release.date()),textWidth,HubTheme.ACCENT);
                append(next,release.notes().isBlank()?"此版本暂无详细说明":release.notes(),textWidth,HubTheme.TEXT);
                append(next," ",textWidth,HubTheme.TEXT);
            }
            append(next,records.isEmpty()?"暂无版本更新记录":scroll.more(records.size())?"继续向下滑动，加载更早的20个版本":"已显示全部 "+records.size()+" 个版本",textWidth,HubTheme.MUTED);
            lines=List.copyOf(next);
        }
        scroll.bounds(lines.size()*LINE+12,height);
    }
    private void append(List<Row> rows,String text,int width,int color){
        for(var line:font.split(Component.literal(text),width))rows.add(new Row(line,color));
    }
    @Override protected void extractWidgetRenderState(GuiGraphicsExtractor g,int mx,int my,float tick){
        layout();int x=getX(),y=getY();HubTheme.panel(g,x,y,width,height,HubTheme.CARD_ALT,HubTheme.BORDER_SUBTLE);
        g.enableScissor(x+1,y+1,x+width-BAR-5,y+height-1);
        int first=Math.max(0,(int)(scroll.offset()-6)/LINE),last=Math.min(lines.size(),(int)(scroll.offset()+height)/LINE+1);
        for(int i=first;i<last;i++){var row=lines.get(i);g.text(font,row.text(),x+8,y+6+i*LINE-(int)scroll.offset(),row.color());}
        g.disableScissor();
        int barX=x+width-BAR;g.fill(barX,y+1,barX+BAR-1,y+height-1,HubTheme.INPUT_BG);
        if(scroll.maximum()>0){int top=thumbTop(),size=thumbHeight();g.fill(barX+1,top,barX+BAR-2,top+size,dragging?HubTheme.ACCENT:HubTheme.BORDER_HOVER);}
    }
    @Override public boolean mouseScrolled(double mx,double my,double horizontal,double vertical){
        if(!isMouseOver(mx,my)||vertical==0||!Double.isFinite(vertical))return false;
        layout();if(scroll.scrollBy(-vertical*26,source.get().size()))layout();return true;
    }
    private int thumbHeight(){return Math.min(height,Math.max(16,(int)((double)height*height/Math.max(height,scroll.maximum()+height))));}
    private int thumbTop(){return getY()+(int)((height-thumbHeight())*scroll.offset()/Math.max(1,scroll.maximum()));}
    @Override public void onClick(MouseButtonEvent event, boolean doubleClick) {
        layout();if(event.x()<getX()+width-BAR-2||scroll.maximum()==0)return;
        int top=thumbTop();dragging=true;dragOffset=event.y()>=top&&event.y()<=top+thumbHeight()?event.y()-top:thumbHeight()/2.0;
        dragTo(event.y());
    }
    @Override protected void onDrag(MouseButtonEvent event, double dx, double dy) {if(dragging)dragTo(event.y());}
    @Override public void onRelease(MouseButtonEvent event) {dragging=false;}
    private void dragTo(double y){
        double track=Math.max(1,height-thumbHeight()),wanted=(y-dragOffset-getY())/track*scroll.maximum();
        if(scroll.scrollBy(wanted-scroll.offset(),source.get().size()))layout();
    }
    @Override protected void updateWidgetNarration(NarrationElementOutput output){defaultButtonNarrationText(output);}
}
