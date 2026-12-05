package net.minecraft.client.gui;
import java.util.*;import net.minecraft.util.FormattedCharSequence;
public final class GuiGraphicsExtractor {
 public record Text(String text,int x,int y,int color){}public record Fill(int x,int y,int right,int bottom,int color){}
 public final List<Text> texts=new ArrayList<>();public final List<Fill> fills=new ArrayList<>();
 public void fill(int x,int y,int right,int bottom,int color){fills.add(new Fill(x,y,right,bottom,color));}
 public void text(Font font,String text,int x,int y,int color){texts.add(new Text(text,x,y,color));}
 public void text(Font font,FormattedCharSequence chars,int x,int y,int color){var value=new StringBuilder();chars.accept((index,style,code)->{value.appendCodePoint(code);return true;});text(font,value.toString(),x,y,color);}
}
