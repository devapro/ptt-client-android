# Multi-channel reception

Optional secondary receive-only sockets, one active TX channel. FIFO by floor arrival, paced 40-ms frames, bounded queue and raw history archival. Manual PTT pauses playback; the native buffered tail may be lost when stopped. No channel catalog or PIN dependencies. Existing server protocol. Independent CI and integration testing required, especially channel switching, reconnects, native playback and history. Secondary sockets count as separate relay peers. History behavior differs in multi-RX mode because received messages are archived even in foreground.
