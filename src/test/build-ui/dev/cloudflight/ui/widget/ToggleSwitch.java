package dev.cloudflight.ui.widget;

public final class ToggleSwitch {
    public final HubButton button;
    public final boolean checked;
    public boolean active=true;
    public ToggleSwitch(String label,int x,int y,boolean checked,Runnable action){
        this.checked=checked;button=new HubButton(label,x,y,30,15,HubButton.Variant.SECONDARY,()->{if(active)action.run();});
    }
    public ToggleSwitch tooltip(String text){button.tooltip(text);return this;}
}
