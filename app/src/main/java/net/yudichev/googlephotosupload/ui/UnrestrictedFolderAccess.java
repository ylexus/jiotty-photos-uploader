package net.yudichev.googlephotosupload.ui;

import java.nio.file.Path;
import java.util.Optional;

/// Outside the macOS App Sandbox the app can always read the folders the user chose, so there is nothing to remember or restore.
final class UnrestrictedFolderAccess implements FolderAccess {
    @Override
    public Optional<String> rememberAccess(Path folder) {
        return Optional.empty();
    }

    @Override
    public Optional<RestoredFolder> restoreAccess(Path folder, String accessData) {
        return Optional.of(new RestoredFolder(folder, accessData));
    }
}
