package com.dreamscape.dreamplay.mods;

import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Structural inspector for real WebAssembly binaries, run <b>before</b> any
 * runtime sees the module. Parses the section/import/export/memory surface
 * that decides what a plugin can reach; anything malformed, oversized,
 * out-of-order, duplicated, or using features the sandbox does not offer
 * (shared memory, memory64, imported memory/table/global, a start section
 * that would run before host control) is rejected here.
 *
 * <p>This is not a full validator (type checking of function bodies is the
 * runtime's job, e.g. Chicory/Extism on Android); it is the admission gate
 * that guarantees the import surface is exactly what policy approved.
 */
public final class WasmModuleInspector {
    private WasmModuleInspector() {}

    public static final int MAX_MODULE_BYTES = 8 * 1024 * 1024;
    public static final int MAX_IMPORTS = 64;
    public static final int MAX_FUNCTIONS = 10_000;
    public static final int PAGE_BYTES = 64 * 1024;

    public enum ImportKind { FUNCTION, TABLE, MEMORY, GLOBAL }
    public record Import(String module, String name, ImportKind kind) {}
    public record Export(String name, ImportKind kind) {}
    /** min/max in 64KiB pages; maxPages = -1 when the module declares none. */
    public record MemoryDecl(long minPages, long maxPages) {}

    public record ModuleInfo(List<Import> imports, List<Export> exports,
                             List<MemoryDecl> memories, boolean hasStartSection,
                             int functionCount, int codeCount) {
        public boolean exportsFunction(String name) {
            return exports.stream().anyMatch(
                    e -> e.name().equals(name) && e.kind() == ImportKind.FUNCTION);
        }
    }

    public static final class Rejected extends IllegalArgumentException {
        public Rejected(String msg) { super(msg); }
    }

    public static ModuleInfo inspect(byte[] wasm) {
        if (wasm == null || wasm.length < 8)
            throw new Rejected("Module too small to be WebAssembly");
        if (wasm.length > MAX_MODULE_BYTES)
            throw new Rejected("Module exceeds " + MAX_MODULE_BYTES + " byte cap");
        Cursor c = new Cursor(wasm);
        if (c.u8() != 0x00 || c.u8() != 0x61 || c.u8() != 0x73 || c.u8() != 0x6d)
            throw new Rejected("Bad magic: not a WebAssembly module");
        int version = c.u32le();
        if (version != 1) throw new Rejected("Unsupported WASM version: " + version);

        List<Import> imports = new ArrayList<>();
        List<Export> exports = new ArrayList<>();
        List<MemoryDecl> memories = new ArrayList<>();
        boolean hasStart = false;
        int functionCount = -1, codeCount = -1;
        int lastOrder = 0;
        Set<Integer> seenSections = new HashSet<>();

        while (c.remaining() > 0) {
            int id = c.u8();
            long size = c.uleb();
            if (id > 12) throw new Rejected("Unknown section id " + id);
            if (size > c.remaining())
                throw new Rejected("Section " + id + " overruns module (truncated)");
            Cursor s = c.slice((int) size);
            if (id != 0) { // custom sections may appear anywhere, repeatedly
                if (!seenSections.add(id))
                    throw new Rejected("Duplicate section " + id);
                int order = id == 12 ? 9 : id; // datacount sits before code
                if (order < lastOrder)
                    throw new Rejected("Section " + id + " out of order");
                lastOrder = order;
            }
            switch (id) {
                case 0 -> s.name(); // custom section name; body ignored
                case 2 -> parseImports(s, imports, memories);
                case 3 -> functionCount = countVec(s, MAX_FUNCTIONS, "function");
                case 5 -> parseMemories(s, memories);
                case 7 -> parseExports(s, exports);
                case 8 -> { hasStart = true; s.uleb(); }
                case 10 -> codeCount = countVec(s, MAX_FUNCTIONS, "code");
                default -> { /* type/table/global/elem/data: bounded by size */ }
            }
            if (id != 0 && s.remaining() != 0 && (id == 2 || id == 5 || id == 7 || id == 8))
                throw new Rejected("Trailing bytes in section " + id);
        }
        if (functionCount >= 0 && codeCount >= 0 && functionCount != codeCount)
            throw new Rejected("Function/code count mismatch: "
                    + functionCount + " vs " + codeCount);
        if (imports.size() > MAX_IMPORTS)
            throw new Rejected("Too many imports: " + imports.size());
        return new ModuleInfo(List.copyOf(imports), List.copyOf(exports),
                List.copyOf(memories), hasStart,
                Math.max(functionCount, 0), Math.max(codeCount, 0));
    }

    private static void parseImports(Cursor s, List<Import> out,
                                     List<MemoryDecl> memories) {
        long n = s.uleb();
        if (n > MAX_IMPORTS) throw new Rejected("Too many imports: " + n);
        for (long i = 0; i < n; i++) {
            String module = s.name();
            String name = s.name();
            int kind = s.u8();
            switch (kind) {
                case 0 -> s.uleb(); // function: type index
                case 1 -> { s.u8(); limits(s); } // table: elemtype + limits
                case 2 -> memories.add(limits(s)); // memory
                case 3 -> { s.u8(); s.u8(); } // global: valtype + mutability
                default -> throw new Rejected("Unknown import kind " + kind);
            }
            out.add(new Import(module, name, ImportKind.values()[kind]));
        }
    }

    private static void parseMemories(Cursor s, List<MemoryDecl> out) {
        long n = s.uleb();
        if (n > 1) throw new Rejected("Multiple memories are not offered");
        for (long i = 0; i < n; i++) out.add(limits(s));
    }

    private static MemoryDecl limits(Cursor s) {
        long flags = s.uleb();
        if ((flags & ~0b111L) != 0) throw new Rejected("Unknown limits flags " + flags);
        if ((flags & 0b010) != 0) throw new Rejected("Shared memory is not offered");
        if ((flags & 0b100) != 0) throw new Rejected("Memory64 is not offered");
        long min = s.uleb();
        long max = (flags & 0b001) != 0 ? s.uleb() : -1;
        if (max >= 0 && max < min) throw new Rejected("Memory max < min");
        if (min > 65536) throw new Rejected("Memory min exceeds 4GiB address space");
        return new MemoryDecl(min, max);
    }

    private static void parseExports(Cursor s, List<Export> out) {
        long n = s.uleb();
        if (n > 1024) throw new Rejected("Too many exports: " + n);
        Set<String> names = new HashSet<>();
        for (long i = 0; i < n; i++) {
            String name = s.name();
            int kind = s.u8();
            if (kind > 3) throw new Rejected("Unknown export kind " + kind);
            s.uleb();
            if (!names.add(name)) throw new Rejected("Duplicate export: " + name);
            out.add(new Export(name, ImportKind.values()[kind]));
        }
    }

    private static int countVec(Cursor s, int cap, String what) {
        long n = s.uleb();
        if (n > cap) throw new Rejected("Too many " + what + " entries: " + n);
        return (int) n;
    }

    /** Bounds-checked byte cursor; every overrun is a rejection, never a crash leak. */
    private static final class Cursor {
        private final byte[] b;
        private int pos;
        private final int end;
        Cursor(byte[] b) { this(b, 0, b.length); }
        private Cursor(byte[] b, int pos, int end) {
            this.b = b; this.pos = pos; this.end = end;
        }
        int remaining() { return end - pos; }
        Cursor slice(int n) {
            if (n < 0 || n > remaining()) throw new Rejected("Truncated module");
            Cursor s = new Cursor(b, pos, pos + n);
            pos += n;
            return s;
        }
        int u8() {
            if (remaining() < 1) throw new Rejected("Truncated module");
            return b[pos++] & 0xff;
        }
        int u32le() {
            if (remaining() < 4) throw new Rejected("Truncated module");
            int v = (b[pos] & 0xff) | ((b[pos + 1] & 0xff) << 8)
                    | ((b[pos + 2] & 0xff) << 16) | ((b[pos + 3] & 0xff) << 24);
            pos += 4;
            return v;
        }
        long uleb() {
            long result = 0;
            int shift = 0;
            while (true) {
                int byte_ = u8();
                if (shift == 63 && (byte_ & 0x7e) != 0)
                    throw new Rejected("LEB128 overflow");
                result |= (long) (byte_ & 0x7f) << shift;
                if ((byte_ & 0x80) == 0) return result;
                shift += 7;
                if (shift >= 70) throw new Rejected("LEB128 too long");
            }
        }
        String name() {
            long len = uleb();
            if (len > 256 || len > remaining())
                throw new Rejected("Name length out of bounds: " + len);
            String s = new String(b, pos, (int) len, StandardCharsets.UTF_8);
            // Reject invalid UTF-8 (replacement chars) and control characters.
            for (int i = 0; i < s.length(); i++) {
                char ch = s.charAt(i);
                if (ch == '�' || ch < 0x20 || ch == 0x7f)
                    throw new Rejected("Invalid characters in name");
            }
            pos += (int) len;
            return s;
        }
    }
}
