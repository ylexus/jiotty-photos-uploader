package net.yudichev.googlephotosupload.ui;

import java.nio.file.Path;
import java.util.Optional;

/// Keeps the app's access to the folders the user chose to upload from across restarts. Only the macOS App Sandbox (the Mac App Store build) needs
/// this: it lets the app into a folder the user chose only until the app quits. Neither method throws: a failure is logged and leaves the folder
/// without access, which the user can repair by choosing the folder again.
interface FolderAccess {
    /// Called when the user chooses a folder, while the app has access to it.
    ///
    /// @return data to save with the folder that [#restoreAccess] needs later, or empty if nothing needs saving
    Optional<String> rememberAccess(Path folder);

    /// Restores access to a saved folder, using the data that [#rememberAccess] returned for it.
    ///
    /// @return where the folder is now, which differs from `folder` if the user moved or renamed it, and the data to save with it from now on;
    /// empty if access could not be restored
    Optional<RestoredFolder> restoreAccess(Path folder, String accessData);

    /// Whether the app runs in the macOS App Sandbox, which sets this variable for every sandboxed process.
    @SuppressWarnings("CallToSystemGetenv") // a macOS-only variable, absent elsewhere
    static boolean inMacAppSandbox() {
        return System.getenv("APP_SANDBOX_CONTAINER_ID") != null;
    }

    record RestoredFolder(Path folder, String accessData) {
    }
}
