# Audio comparison

Compared the watch frontend with h4lfheart/PocketWalker desktop QtAudioSystem and ATEMVEGETA/PocketWalker desktop/Android QtAudioSystem.

| Property | Original desktop | ATEMVEGETA Android | Wear v0.11 |
| --- | --- | --- | --- |
| PCM | 32 kHz, mono, signed 16-bit | Same | Same |
| Buzzer waveform | Odd harmonics below Nyquist | Raw square wave | Filtered odd harmonics, following original desktop |
| Fade envelope | 96 samples, squared | Same | Same |
| Playback buffer | 100 ms | 120 ms | At least 120 ms |
| Pending queue | Direct Qt flush | Bounded 300 ms | Bounded 300 ms |

Wear retains lower amplitude for speaker headroom. Startup waits for 60 ms of actual generated audio. Empty queues do not manufacture silence. The core's existing integer sample callback clock is shared with upstream and was not changed.

A regression test generated a 7 kHz tone and measured unwanted 11 kHz energy from its aliased third harmonic. The old raw square wave failed; the filtered implementation passes the requirement that alias power is below 0.1% of fundamental power. Other native save, networking, motion, and audio checks pass. This verifies generated PCM, not physical watch listening quality.

Menu > Audio status shows AudioTrack underruns, written frames, native queue depth, and dropped frames. Native counts cover the engine session; screen-off walking intentionally closes playback and can increase the drop counter. Capture diagnostics while the screen is on if sound still breaks up.

Sources:
- https://github.com/h4lfheart/PocketWalker/blob/master/desktop/src/qt/audio/qt_audio_system.cpp
- https://github.com/ATEMVEGETA/PocketWalker/blob/main/desktop/src/qt/audio/qt_audio_system.cpp

## v0.12: producer starvation investigation

Watch diagnostics supplied by the user show 954 playback underruns, 471,662 generated frames over about 19 playback seconds, an empty queue, and zero drops. This indicates insufficient sample delivery; larger buffers alone cannot sustain that rate. The lifetime counters provide an approximate rate, not a precise CPU benchmark.

This update caches the filtered waveform in a 2,048-point interpolated table, raises the native emulation worker priority, and runs Android host-time housekeeping/debug snapshots once per 512-instruction batch. Emulated peripherals and PC-based motion counters still run every instruction; network polling remains every batch. Native regression checks pass, including the high-tone alias suppression test. Watch throughput and listening quality remain unverified.
