package net.yudichev.googlephotosupload.ui;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import net.yudichev.jiotty.common.lang.PackagePrivateImmutablesStyle;
import org.immutables.value.Value.Immutable;

import java.util.Map;
import java.util.Set;

@Immutable
@PackagePrivateImmutablesStyle
@JsonSerialize
@JsonDeserialize
interface BaseSourceDirectories {
    Set<String> paths();

    /// Data, by path, that [FolderAccess] needs to restore access to a folder after a restart; empty outside the macOS App Sandbox.
    Map<String, String> accessDataByPath();
}
