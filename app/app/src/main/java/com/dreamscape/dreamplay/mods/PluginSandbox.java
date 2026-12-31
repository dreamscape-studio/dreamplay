package com.dreamscape.dreamplay.mods;

import com.dreamscape.dreamplay.core.WasmPluginPolicy;
import com.dreamscape.dreamplay.core.WasmPluginPolicy.Capability;
import java.util.*;

/**
 * Admission gate between core policy ({@link WasmPluginPolicy}, deny-by-
 * default) and a real WASM runtime. A module is admitted only if:
 * <ul>
 *   <li>every import is a known DreamPlay host function whose capability
 *       was requested <b>and</b> user-granted — any other import
 *       ({@code wasi_snapshot_preview1.*}, {@code env.*}, process/file/
 *       socket shaped names, …) is an escape attempt and rejects the
 *       whole module before instantiation;</li>
 *   <li>it imports no memory/table/global (the host offers functions only,
 *       so there is no shared state to reach through);</li>
 *   <li>it declares exactly one memory with an explicit maximum inside
 *       the manifest quota (no maximum = unbounded growth = rejected);</li>
 *   <li>it has no start section (nothing runs before the host calls the
 *       exported {@code run} entry point under quota);</li>
 *   <li>it exports {@code run} as a function.</li>
 * </ul>
 * The runtime must then instantiate with <b>only</b> the admitted host
 * functions in the import object (proven in tools/wasm-harness.mjs: an
 * escape module fails with LinkError even if this gate were bypassed),
 * in an isolated process per THREAT-MODEL §6, with {@link HostGate}
 * enforcing per-call quotas and immediate revocation.
 */
public final class PluginSandbox {
    private PluginSandbox() {}

    /** The complete host API. Anything not listed here does not exist. */
    public static final Map<String, Capability> HOST_API = Map.of(
            "dreamplay.meta.read_game_metadata", Capability.READ_GAME_METADATA,
            "dreamplay.meta.read_save_metadata", Capability.READ_SAVE_METADATA,
            "dreamplay.storage.write", Capability.WRITE_OWN_STORAGE,
            "dreamplay.storage.read", Capability.WRITE_OWN_STORAGE,
            "dreamplay.notify.show", Capability.SHOW_NOTIFICATION,
            "dreamplay.net.fetch", Capability.NETWORK);

    public record Admission(WasmPluginPolicy.Decision decision,
                            WasmModuleInspector.ModuleInfo module,
                            long memoryMaxPages) {}

    public static Admission admit(byte[] wasm,
                                  WasmPluginPolicy.PluginManifest manifest,
                                  Set<Capability> userGrants) {
        Objects.requireNonNull(manifest);
        WasmPluginPolicy.Decision decision =
                WasmPluginPolicy.evaluate(manifest, userGrants);
        WasmModuleInspector.ModuleInfo info = WasmModuleInspector.inspect(wasm);

        if (info.hasStartSection())
            throw new WasmModuleInspector.Rejected(
                    "Start section refused: nothing runs before host control");
        if (!info.exportsFunction("run"))
            throw new WasmModuleInspector.Rejected(
                    "Plugin must export a run function");

        for (WasmModuleInspector.Import imp : info.imports()) {
            if (imp.kind() != WasmModuleInspector.ImportKind.FUNCTION)
                throw new WasmModuleInspector.Rejected(
                        "Imported " + imp.kind() + " refused (host offers "
                        + "functions only): " + imp.module() + "." + imp.name());
            String key = imp.module() + "." + imp.name();
            Capability needed = HOST_API.get(key);
            if (needed == null)
                throw new WasmModuleInspector.Rejected(
                        "Unknown import refused (not a DreamPlay host "
                        + "function): " + key);
            if (!decision.mayUse(needed))
                throw new WasmModuleInspector.Rejected(
                        "Import " + key + " needs capability " + needed
                        + ", which was not granted to this plugin");
        }

        if (info.memories().size() != 1)
            throw new WasmModuleInspector.Rejected(
                    "Plugin must declare exactly one memory, found "
                    + info.memories().size());
        WasmModuleInspector.MemoryDecl mem = info.memories().get(0);
        if (mem.maxPages() < 0)
            throw new WasmModuleInspector.Rejected(
                    "Memory without a declared maximum refused "
                    + "(unbounded growth)");
        long quotaPages = (long) manifest.memoryMb() * 1024 * 1024
                / WasmModuleInspector.PAGE_BYTES;
        if (mem.maxPages() > quotaPages)
            throw new WasmModuleInspector.Rejected(
                    "Memory maximum " + mem.maxPages() + " pages exceeds quota "
                    + quotaPages + " pages (" + manifest.memoryMb() + " MB)");
        return new Admission(decision, info, mem.maxPages());
    }
}
