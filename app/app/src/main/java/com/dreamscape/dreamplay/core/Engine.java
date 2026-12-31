package com.dreamscape.dreamplay.core;

/** x86/x86-64 translation engine. Declarative choice only; never a command line. */
public enum Engine {
    /** 64-bit x86-64 translation (Box64). */
    BOX64,
    /** 32-bit x86 translation for old 32-bit / Java-JNI titles (Box86 / WoW64 layer). */
    BOX86_WOW64,
    /** FEX-Emu x86/x86-64 translation. */
    FEX;

    /** True for the engine that runs 32-bit Windows binaries. */
    public boolean is32Bit() { return this == BOX86_WOW64; }
}
