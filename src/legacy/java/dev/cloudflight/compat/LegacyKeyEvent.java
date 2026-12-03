package dev.cloudflight.compat;
/** Shared view input on game versions predating the native KeyEvent record. */
public record LegacyKeyEvent(int key,int scanCode,int modifiers) {}
