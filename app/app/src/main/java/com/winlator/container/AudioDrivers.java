package com.winlator.container;

public abstract class AudioDrivers {
    public static final String ALSA = "alsa";
    /** Dropped in DreamPlay (unverified PulseAudio 13.0 prebuilts, lane J):
     *  kept only so saved containers migrate to ALSA. Not offered in UI. */
    public static final String PULSEAUDIO = "pulseaudio";
}
