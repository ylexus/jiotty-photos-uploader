package net.yudichev.googlephotosupload.ui;

import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.PointerByReference;
import de.jangassen.jfa.foundation.ID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Base64;
import java.util.Optional;

import static de.jangassen.jfa.foundation.Foundation.getNSErrorText;
import static de.jangassen.jfa.foundation.Foundation.invoke;
import static de.jangassen.jfa.foundation.Foundation.isNil;
import static de.jangassen.jfa.foundation.Foundation.nsString;
import static de.jangassen.jfa.foundation.Foundation.toStringViaUTF8;

/// Keeps access to a folder across restarts in the macOS App Sandbox with a security-scoped bookmark: macOS creates it while the app has access to
/// the folder, and resolving it after a restart gives the access back.
final class SecurityScopedBookmarkFolderAccess implements FolderAccess {
    private static final Logger logger = LogManager.getLogger(SecurityScopedBookmarkFolderAccess.class);
    // NSURLBookmarkCreationWithSecurityScope | NSURLBookmarkCreationSecurityScopeAllowOnlyReadAccess (the app has only read access to the folders
    // the user chooses), and NSURLBookmarkResolutionWithSecurityScope
    private static final long BOOKMARK_CREATION_WITH_READ_ONLY_SECURITY_SCOPE = (1L << 11) | (1L << 12);
    private static final long BOOKMARK_RESOLUTION_WITH_SECURITY_SCOPE = 1L << 10;

    @Override
    public Optional<String> rememberAccess(Path folder) {
        try {
            return createBookmark(invoke("NSURL", "fileURLWithPath:isDirectory:", nsString(folder.toAbsolutePath().toString()), true), folder);
        } catch (RuntimeException | LinkageError e) {
            logger.warn("Could not create a security-scoped bookmark for {}", folder, e);
            return Optional.empty();
        }
    }

    @Override
    public Optional<RestoredFolder> restoreAccess(Path folder, String accessData) {
        try {
            return doRestoreAccess(folder, accessData);
        } catch (RuntimeException | LinkageError e) {
            logger.warn("Could not restore access to {}", folder, e);
            return Optional.empty();
        }
    }

    private static Optional<RestoredFolder> doRestoreAccess(Path folder, String accessData) {
        var bytes = Base64.getDecoder().decode(accessData);
        var bytesMemory = new Memory(bytes.length);
        bytesMemory.write(0, bytes, 0, bytes.length);
        var bookmark = invoke("NSData", "dataWithBytes:length:", bytesMemory, (long) bytes.length);
        var stale = new Memory(1);
        stale.setByte(0, (byte) 0);
        var error = new PointerByReference();
        var url = invoke("NSURL", "URLByResolvingBookmarkData:options:relativeToURL:bookmarkDataIsStale:error:",
                         bookmark, BOOKMARK_RESOLUTION_WITH_SECURITY_SCOPE, null, stale, error);
        if (isNil(url)) {
            logger.warn("Could not resolve the security-scoped bookmark for {}: {}", folder, errorText(error));
            return Optional.empty();
        }
        // BOOL is a single byte, the rest of the register is undefined
        var accessStarted = (invoke(url, "startAccessingSecurityScopedResource").longValue() & 0xFF) != 0;
        var resolvedFolder = Paths.get(toStringViaUTF8(invoke(url, "path")));
        if (!accessStarted) {
            logger.warn("macOS refused access to {} (now at {})", folder, resolvedFolder);
            return Optional.empty();
        }
        var isStale = stale.getByte(0) != 0;
        logger.info("Restored access to {} (now at {}, bookmark stale: {})", folder, resolvedFolder, isStale);
        // a stale bookmark still works, but needs replacing before it stops working
        var newAccessData = isStale ? createBookmark(url, resolvedFolder).orElse(accessData) : accessData;
        return Optional.of(new RestoredFolder(resolvedFolder, newAccessData));
    }

    private static Optional<String> createBookmark(ID url, Path folder) {
        var error = new PointerByReference();
        var bookmark = invoke(url, "bookmarkDataWithOptions:includingResourceValuesForKeys:relativeToURL:error:",
                              BOOKMARK_CREATION_WITH_READ_ONLY_SECURITY_SCOPE, null, null, error);
        if (isNil(bookmark)) {
            logger.warn("Could not create a security-scoped bookmark for {}: {}", folder, errorText(error));
            return Optional.empty();
        }
        var length = invoke(bookmark, "length").intValue();
        var bytes = new Pointer(invoke(bookmark, "bytes").longValue()).getByteArray(0, length);
        logger.info("Created a security-scoped bookmark for {}", folder);
        return Optional.of(Base64.getEncoder().encodeToString(bytes));
    }

    private static String errorText(PointerByReference error) {
        var errorPointer = error.getValue();
        return errorPointer == null ? "no error details" : getNSErrorText(new ID(Pointer.nativeValue(errorPointer)));
    }
}
