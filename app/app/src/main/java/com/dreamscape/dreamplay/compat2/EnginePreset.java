package com.dreamscape.dreamplay.compat2;

/**
 * Declarative engine presets for DreamPlay lane-compat2. Data only: a preset
 * never carries a command line, DLL override, env var, or path.
 *
 * <p>Defaults are tuned for the weak reference class (OPPO A74, Adreno 610,
 * Vulkan 1.1, 6 GB RAM): 720p-class, 30 FPS cap, Sarek/WineD3D/GL4ES paths.
 *
 * <p><b>Device status: NOT RUN.</b> No preset here has run any game on a real
 * device. These are decision-logic defaults, not compatibility evidence.
 */
public enum EnginePreset {
    DX9        ("dx9",        Engine.BOX64, Graphics.DXVK_SAREK, 9,  1280, 720, 30, 1536, Bitness.ANY,  "DIRECT_DRAW",
                "DX9 via DXVK-Sarek (old-Adreno fork); WineD3D is the no-Vulkan fallback."),
    DX11       ("dx11",       Engine.BOX64, Graphics.DXVK_SAREK, 11, 1280, 720, 30, 2048, Bitness.ANY,  "DX9",
                "DX11-light via DXVK-Sarek. Heavy DX11 titles will still struggle on Adreno 610."),
    OPENGL     ("opengl",     Engine.BOX64, Graphics.GL4ES,      0,  1280, 720, 30, 1536, Bitness.ANY,  "LINUX",
                "Legacy OpenGL via GL4ES -> GLES (safer on stock Adreno driver than Zink/Turnip)."),
    DIRECT_DRAW("directdraw", Engine.BOX64, Graphics.CNC_DDRAW,  7,  800,  600, 30, 512,  Bitness.ANY,  null,
                "DirectDraw/DX7 2D via CNC-DDraw, WineD3D underneath. No Vulkan needed."),
    JAVA32     ("java32",     Engine.BOX64, Graphics.WINE_D3D,   0,  1024, 768, 30, 1536, Bitness.ONLY_32, "DIRECT_DRAW",
                "32-bit Windows JRE/JNI titles (Dino Storm class). Needs a 32-bit JRE + matching JNI DLLs; 64-bit natives cannot load."),
    LINUX      ("linux",      Engine.FEX,   Graphics.ZINK,       0,  1280, 720, 30, 1536, Bitness.ANY,  "OPENGL",
                "Linux x86/x86-64 binaries via FEX; OpenGL via Zink, GL4ES fallback for legacy GL.");

    public enum Engine { BOX64, FEX }
    public enum Graphics { DXVK_SAREK, WINE_D3D, GL4ES, ZINK, CNC_DDRAW }
    public enum Bitness { ANY, ONLY_32, ONLY_64 }

    private final String id;
    private final Engine engine;
    private final Graphics graphics;
    private final int directX;      // 0 = not DirectX (OpenGL/Java/Linux)
    private final int width, height, fpsCap;
    private final long ramLimitMb;
    private final Bitness bitness;
    private final String fallbackName; // enum name, resolved lazily (forward refs)
    private final String note;

    EnginePreset(String id, Engine engine, Graphics graphics, int directX,
                 int width, int height, int fpsCap, long ramLimitMb,
                 Bitness bitness, String fallbackName, String note) {
        this.id = id; this.engine = engine; this.graphics = graphics;
        this.directX = directX; this.width = width; this.height = height;
        this.fpsCap = fpsCap; this.ramLimitMb = ramLimitMb;
        this.bitness = bitness; this.fallbackName = fallbackName; this.note = note;
    }

    public String id() { return id; }
    public Engine engine() { return engine; }
    public Graphics graphics() { return graphics; }
    public int directX() { return directX; }
    public int width() { return width; }
    public int height() { return height; }
    public int fpsCap() { return fpsCap; }
    public long ramLimitMb() { return ramLimitMb; }
    public Bitness bitness() { return bitness; }
    public String note() { return note; }

    /** Safer preset to try after a failed launch, or null at the end of the chain. */
    public EnginePreset fallback() {
        return fallbackName == null ? null : EnginePreset.valueOf(fallbackName);
    }

    /** Graphics paths that cannot work without Vulkan 1.1+. */
    public boolean needsVulkan() {
        return graphics == Graphics.DXVK_SAREK || graphics == Graphics.ZINK;
    }

    public static EnginePreset byId(String id) {
        if (id != null) for (EnginePreset p : values()) if (p.id.equals(id)) return p;
        throw new IllegalArgumentException("Unknown preset id: " + id);
    }
}
