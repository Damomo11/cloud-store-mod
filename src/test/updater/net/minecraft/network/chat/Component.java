package net.minecraft.network.chat;
public record Component(String value){public static Component literal(String text){return new Component(text);}}
