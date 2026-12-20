package com.duo.gestures;

/** AIDL interface executed inside the Shizuku UserService process (shell uid, uid 2000). */
interface IAudioRouteService {
    /** Route media audio to the output device matching (type, address). Returns "" on success. */
    String setOutput(int type, String address);
    /** Removes our preferred output override so the system picks the default route. Returns "" on success. */
    String clearOutput();
    /** Diagnostic dump of the media strategy / preferred devices. */
    String probe();
}