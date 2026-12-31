package com.dreamscape.dreamplay.core;

/** Requested graphics path / DirectX level cannot run on this device. */
public final class UnsupportedGraphicsException extends IllegalArgumentException {
    public UnsupportedGraphicsException(String message) { super(message); }
}
