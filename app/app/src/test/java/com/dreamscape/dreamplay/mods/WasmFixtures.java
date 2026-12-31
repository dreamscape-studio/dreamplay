package com.dreamscape.dreamplay.mods;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Hand-assembled real WASM modules (valid + planted escape attempts). */
final class WasmFixtures {
    private WasmFixtures() {}

    static byte[] leb(long v) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        do {
            int b = (int) (v & 0x7f);
            v >>>= 7;
            if (v != 0) b |= 0x80;
            o.write(b);
        } while (v != 0);
        return o.toByteArray();
    }
    static byte[] cat(byte[]... parts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] p : parts) o.writeBytes(p);
        return o.toByteArray();
    }
    static byte[] section(int id, byte[] body) {
        return cat(new byte[]{(byte) id}, leb(body.length), body);
    }
    static byte[] name(String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        return cat(leb(b.length), b);
    }
    static byte[] vec(List<byte[]> items) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.writeBytes(leb(items.size()));
        items.forEach(o::writeBytes);
        return o.toByteArray();
    }
    private static final byte[] TYPE_VOID = {0x60, 0x00, 0x00};       // () -> ()
    private static final byte[] TYPE_I32 = {0x60, 0x00, 0x01, 0x7f};  // () -> i32
    private static final byte[] HEADER = {0, 0x61, 0x73, 0x6d, 1, 0, 0, 0};

    private static byte[] importFn(String module, String field) {
        return cat(name(module), name(field), new byte[]{0x00, 0x00});
    }
    private static byte[] memory(long min, long max) { // max<0: no maximum
        return max < 0 ? cat(new byte[]{0x00}, leb(min))
                       : cat(new byte[]{0x01}, leb(min), leb(max));
    }
    private static byte[] export(String n, int kind, int idx) {
        return cat(name(n), new byte[]{(byte) kind, (byte) idx});
    }
    private static byte[] code(byte[] body) {
        byte[] fn = cat(new byte[]{0x00}, body, new byte[]{0x0b}); // 0 locals, end
        return vec(List.of(cat(leb(fn.length), fn)));
    }

    private static final byte[] TYPE_I32_VOID = {0x60, 0x01, 0x7f, 0x00};

    /** Imports dreamplay.notify.show, exports run+memory. The good plugin. */
    static byte[] valid() {
        return cat(HEADER,
                section(1, vec(List.of(TYPE_I32_VOID, TYPE_VOID))),
                section(2, vec(List.of(importFn("dreamplay.notify", "show")))),
                section(3, vec(List.of(new byte[]{0x01}))),
                section(5, vec(List.of(memory(1, 2)))),
                section(7, vec(List.of(export("run", 0, 1), export("memory", 2, 0)))),
                // run: i32.const 7; call 0
                section(10, code(new byte[]{0x41, 0x07, 0x10, 0x00})));
    }

    /** Escape: WASI import (fd_write = write anywhere the host lets it). */
    static byte[] escapeWasi() {
        return cat(HEADER,
                section(1, vec(List.of(TYPE_VOID))),
                section(2, vec(List.of(importFn("wasi_snapshot_preview1", "fd_write")))),
                section(3, vec(List.of(new byte[]{0x00}))),
                section(5, vec(List.of(memory(1, 2)))),
                section(7, vec(List.of(export("run", 0, 1)))),
                section(10, code(new byte[]{0x10, 0x00})));
    }

    /** Escape: env.exec style process import. */
    static byte[] escapeExec() {
        return cat(HEADER,
                section(1, vec(List.of(TYPE_VOID))),
                section(2, vec(List.of(importFn("env", "exec")))),
                section(3, vec(List.of(new byte[]{0x00}))),
                section(5, vec(List.of(memory(1, 2)))),
                section(7, vec(List.of(export("run", 0, 1)))),
                section(10, code(new byte[]{0x10, 0x00})));
    }

    /** Host function, but one the user never granted (network). */
    static byte[] ungrantedNet() {
        return cat(HEADER,
                section(1, vec(List.of(TYPE_VOID))),
                section(2, vec(List.of(importFn("dreamplay.net", "fetch")))),
                section(3, vec(List.of(new byte[]{0x00}))),
                section(5, vec(List.of(memory(1, 2)))),
                section(7, vec(List.of(export("run", 0, 1)))),
                section(10, code(new byte[]{0x10, 0x00})));
    }

    static byte[] noMaxMemory() {
        return cat(HEADER,
                section(1, vec(List.of(TYPE_VOID))),
                section(3, vec(List.of(new byte[]{0x00}))),
                section(5, vec(List.of(memory(1, -1)))),
                section(7, vec(List.of(export("run", 0, 0)))),
                section(10, code(new byte[]{})));
    }

    static byte[] overQuotaMemory() { // max 257 pages > 16MB quota (256)
        return cat(HEADER,
                section(1, vec(List.of(TYPE_VOID))),
                section(3, vec(List.of(new byte[]{0x00}))),
                section(5, vec(List.of(memory(1, 257)))),
                section(7, vec(List.of(export("run", 0, 0)))),
                section(10, code(new byte[]{})));
    }

    static byte[] sharedMemory() { // flags 0b011: has-max + shared
        return cat(HEADER,
                section(1, vec(List.of(TYPE_VOID))),
                section(3, vec(List.of(new byte[]{0x00}))),
                section(5, vec(List.of(cat(new byte[]{0x03}, leb(1), leb(2))))),
                section(7, vec(List.of(export("run", 0, 0)))),
                section(10, code(new byte[]{})));
    }

    static byte[] startSection() { // runs at instantiation, before host control
        return cat(HEADER,
                section(1, vec(List.of(TYPE_VOID))),
                section(3, vec(List.of(new byte[]{0x00}))),
                section(5, vec(List.of(memory(1, 2)))),
                section(7, vec(List.of(export("run", 0, 0)))),
                section(8, leb(0)),
                section(10, code(new byte[]{})));
    }

    static byte[] importedMemory() {
        return cat(HEADER,
                section(1, vec(List.of(TYPE_VOID))),
                section(2, vec(List.of(cat(name("env"), name("memory"),
                        new byte[]{0x02}, memory(1, 2))))),
                section(3, vec(List.of(new byte[]{0x00}))),
                section(7, vec(List.of(export("run", 0, 0)))),
                section(10, code(new byte[]{})));
    }

    static byte[] noRunExport() {
        return cat(HEADER,
                section(1, vec(List.of(TYPE_VOID))),
                section(3, vec(List.of(new byte[]{0x00}))),
                section(5, vec(List.of(memory(1, 2)))),
                section(7, vec(List.of(export("main", 0, 0)))),
                section(10, code(new byte[]{})));
    }

    static byte[] duplicateSection() {
        byte[] m = valid();
        return cat(m, section(5, vec(List.of(memory(1, 2)))));
    }

    /** Infinite loop: runtime quota must kill it (node harness timeout). */
    static byte[] loop() {
        return cat(HEADER,
                section(1, vec(List.of(TYPE_VOID))),
                section(3, vec(List.of(new byte[]{0x00}))),
                section(5, vec(List.of(memory(1, 2)))),
                section(7, vec(List.of(export("run", 0, 0)))),
                // loop { br 0 }
                section(10, code(new byte[]{0x03, 0x40, 0x0c, 0x00, 0x0b})));
    }

    /** memory.grow(10) against a host-capped imported memory (node proof). */
    static byte[] grow() {
        return cat(HEADER,
                section(1, vec(List.of(TYPE_I32))),
                section(2, vec(List.of(cat(name("env"), name("memory"),
                        new byte[]{0x02}, memory(1, 2))))),
                section(3, vec(List.of(new byte[]{0x00}))),
                section(7, vec(List.of(export("run", 0, 0)))),
                // i32.const 10; memory.grow 0
                section(10, code(new byte[]{0x41, 0x0a, 0x40, 0x00})));
    }
}
