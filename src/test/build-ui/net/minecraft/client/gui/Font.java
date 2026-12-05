package net.minecraft.client.gui;
import java.util.*;import net.minecraft.network.chat.*;import net.minecraft.util.FormattedCharSequence;
public final class Font {
 public int width(String value){return value.codePoints().map(c->c>127?9:6).sum();}
 public String plainSubstrByWidth(String value,int max){int end=0;while(end<value.length()&&width(value.substring(0,end+1))<=max)end++;return value.substring(0,end);}
 public List<FormattedCharSequence> split(Component value,int max){var lines=new ArrayList<FormattedCharSequence>();String text=value.getString();while(!text.isEmpty()){String line=plainSubstrByWidth(text,max);if(line.isEmpty())line=text.substring(0,1);lines.add(FormattedCharSequence.forward(line,Style.EMPTY));text=text.substring(line.length());}return lines;}
}
