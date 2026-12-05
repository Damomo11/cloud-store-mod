package dev.cloudflight.ui.settings;

/** Pixel scrolling with one additional batch only after the reader scrolls past the loaded bottom. */
public final class UpdateHistoryScroll {
    public static final int BATCH=20;
    private int loaded=BATCH,contentHeight,viewportHeight;
    private double offset;
    public int shown(int total){return Math.min(loaded,Math.max(0,total));}
    public boolean more(int total){return shown(total)<total;}
    public double offset(){return offset;}
    public int maximum(){return Math.max(0,contentHeight-viewportHeight);}
    public void bounds(int content,int viewport){
        contentHeight=Math.max(0,content);viewportHeight=Math.max(0,viewport);offset=Math.clamp(offset,0,maximum());
    }
    /** Returns true when text layout needs another batch. bounds() then clamps to its new height. */
    public boolean scrollBy(double pixels,int total){
        if(!Double.isFinite(pixels)||pixels==0)return false;
        double wanted=Math.max(0,offset+pixels);
        if(pixels>0&&wanted>maximum()&&more(total)){
            loaded=Math.min(total,loaded+BATCH);offset=wanted;return true;
        }
        offset=Math.clamp(wanted,0,maximum());return false;
    }
}
