package com.sysora.app.core.privileges;

import android.os.Bundle;

// Runs inside the Shizuku-spawned shell (uid 2000) or root (uid 0) process.
interface IShellService {
    // Reserved transaction code required by Shizuku to tear the service down.
    void destroy() = 16777114;

    // Bundle keys: "code" (int), "out" (String), "err" (String).
    Bundle exec(String command, long timeoutMs) = 1;

    // One entry per path; null when the file cannot be read.
    String[] readFiles(in String[] paths) = 2;

    // Null when the directory cannot be listed.
    String[] listDir(String path) = 3;
}
