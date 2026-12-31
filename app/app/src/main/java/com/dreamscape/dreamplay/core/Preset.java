package com.dreamscape.dreamplay.core;

/**
 * Built-in starting points. Defaults are tuned for the weak reference device
 * (Adreno 610): Sarek/WineD3D, 720p-class resolutions, capped FPS.
 * {@link CompatProfile#resolvedFor(DeviceProfile)} upgrades the graphics path
 * on strong devices; it never upgrades a weak device into an unsupported path.
 */
public enum Preset {
    DINO_STORM    (Engine.BOX64, GraphicsPath.DXVK_SAREK, 9,  960,  540, 30), // gate resolution (<=960x540)
    OLD_JAVA_32   (Engine.BOX86_WOW64, GraphicsPath.WINE_D3D,   0,  1024, 768, 30),
    DIRECT_DRAW   (Engine.BOX64, GraphicsPath.WINE_D3D,   7,  800,  600, 30),
    DX9           (Engine.BOX64, GraphicsPath.DXVK_SAREK, 9,  1280, 720, 30),
    DX11_LIGHT    (Engine.BOX64, GraphicsPath.DXVK_SAREK, 11, 1280, 720, 30),
    LINUX_LIGHT   (Engine.FEX,   GraphicsPath.DXVK_SAREK, 9,  1280, 720, 30),
    OFFICE        (Engine.BOX64, GraphicsPath.WINE_D3D,   0,  1280, 800, 60);

    private final Engine engine;
    private final GraphicsPath graphicsPath;
    private final int directX;
    private final int width;
    private final int height;
    private final int fpsCap;

    Preset(Engine engine, GraphicsPath graphicsPath, int directX, int width, int height, int fpsCap) {
        this.engine = engine;
        this.graphicsPath = graphicsPath;
        this.directX = directX;
        this.width = width;
        this.height = height;
        this.fpsCap = fpsCap;
    }

    public Engine engine() { return engine; }
    public GraphicsPath graphicsPath() { return graphicsPath; }
    public int directX() { return directX; }
    public int width() { return width; }
    public int height() { return height; }
    public int fpsCap() { return fpsCap; }
}
