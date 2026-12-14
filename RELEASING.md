# Releasing

A release consists of macOS and Windows packages built in two places, attached to a GitHub release, plus Microsoft Store and Mac App Store
submissions:

| Package                                            | Built on                                     | Signed                                           |
|----------------------------------------------------|----------------------------------------------|--------------------------------------------------|
| `macOS-arm64-jiotty-photos-uploader-X.Y.Z.dmg`     | a Mac, natively                              | Developer ID, notarized                          |
| `macOS-x64-jiotty-photos-uploader-X.Y.Z.dmg`       | the same Mac, under Rosetta, with an x64 JDK | Developer ID, notarized                          |
| `Windows-jiotty-photos-uploader-X.Y.Z.msi`         | GitHub Actions, `Windows package` workflow   | no (SmartScreen warns; Smart App Control blocks) |
| `Windows-jiotty-photos-uploader-X.Y.Z.msix`        | the same workflow                            | by Microsoft, on Store submission                |
| `macOS-universal-jiotty-photos-uploader-X.Y.Z.pkg` | a Mac, natively and under Rosetta            | Apple Distribution, for the Mac App Store        |

The Google OAuth client secret is baked into every package: locally it comes from `CLIENT_SECRET_PATH`, on GitHub Actions from the
`GOOGLE_CLIENT_SECRET_JSON` repository secret.

## One-time setup

### macOS signing and notarization

1. A **Developer ID Application** certificate in the login keychain. Only the developer team's Account Holder can create it: Xcode > Settings > Apple
   Accounts > (team) > Manage Certificates > + > Developer ID Application. Check with `security find-identity -v -p codesigning`.
2. A notarytool keychain profile. Create an app-specific password at https://account.apple.com (Sign-In and Security), then:

       xcrun notarytool store-credentials jiotty-notary --apple-id <Apple ID> --team-id <team ID>

3. The app that runs the build (the terminal, or the IDE whose terminal you use) must be allowed to control Finder: jpackage lays out the DMG window
   with Finder, and the build fails otherwise. Allow it in System Settings > Privacy & Security > Automation.
4. For the Intel package, an **x64** Liberica JDK 25 *Full* (`bellsoft-jdk25...-macos-amd64-full.tar.gz` from https://bell-sw.com/pages/downloads/),
   unpacked somewhere outside `/Library/Java/JavaVirtualMachines` so that Gradle doesn't pick it for native builds, e.g. `/path/to/jdk-25-x64`.
   Rosetta must be installed (`softwareupdate --install-rosetta`).

### Mac App Store

1. An **Apple Distribution** and a **Mac Installer Distribution** certificate in the login keychain (Xcode > Settings > Apple Accounts > (team) >
   Manage Certificates > +). `security find-identity -v` lists the first as `Apple Distribution: ...` and the installer one, with
   `security find-identity -v -p basic`, as `3rd Party Mac Developer Installer: ...`.
2. An App ID for the bundle ID `net.yudichev.googlephotosupload.ui` (the DMG's) at https://developer.apple.com > Identifiers, and a **Mac App Store
   Connect** provisioning profile for it, downloaded somewhere outside the repository.
3. The app in App Store Connect, with that bundle ID.
4. The x64 JDK and Rosetta, as for the Intel DMG.
5. To let the build upload the package: an App Store Connect API key (App Store Connect > Users and Access > Integrations > App Store Connect
   API > Team Keys, role App Manager). Apple offers its private key file, `AuthKey_<key ID>.p8`, for download only once: keep it outside the
   repository, under that name, and as private as the signing certificates, as it works for every app in the team.

### Windows / Microsoft Store

1. Repository secret `GOOGLE_CLIENT_SECRET_JSON`: the client secret JSON file's contents.
2. Repository variables `MSIX_IDENTITY_NAME`, `MSIX_PUBLISHER`, `MSIX_PUBLISHER_DISPLAY_NAME`: the values on Partner Center's *Product management >
   Product identity* page (`Package/Identity/Name`, `Package/Identity/Publisher`, `Package/Properties/PublisherDisplayName`). Without them the MSIX
   gets placeholder values that the Store rejects.

## Each release

Use the version `X.Y.Z` throughout; the build rejects anything else.

1. **macOS, Apple Silicon:**

       export CLIENT_SECRET_PATH=/path/to/client_secret.json
       export MAC_SIGNING_IDENTITY="Developer ID Application: <name> (<team ID>)"
       export MAC_NOTARY_PROFILE=jiotty-notary
       ./gradlew clean fullpackage -DVERSION=X.Y.Z

   `fullpackage` runs the tests, signs the native libraries inside jars (which notarization inspects), lets jpackage sign the app with
   `app/src/main/packaging-resources/macOS/entitlements.plist`, builds the DMG, signs and notarizes it, staples the ticket and checks it with Gatekeeper.
   Copy `app/build/fullpackage/macOS-arm64-*.dmg` somewhere safe before the next step, which starts with `clean`.

2. **macOS, Intel** (same environment variables):

       X64_JDK=/path/to/jdk-25-x64/<jdk directory>.jdk
       arch -x86_64 env JAVA_HOME=$X64_JDK ./gradlew clean fullpackage -DVERSION=X.Y.Z \
           -Porg.gradle.java.installations.auto-detect=false -Porg.gradle.java.installations.paths=$X64_JDK

   Gradle itself must run as x64: the JavaFX artifacts and the runtime image follow the architecture of the JVM running the build. The result is
   `app/build/fullpackage/macOS-x64-*.dmg`; it runs on Apple Silicon too, under Rosetta, which is the only testing it gets without an Intel Mac.

3. **Windows:** GitHub > Actions > *Windows package* > Run workflow, with version `X.Y.Z`. It runs the tests, builds the MSI and the MSIX, and attaches
   both to the run as the `windows-packages-X.Y.Z` artifact.

4. **Test** the DMGs on a Mac and the MSI on Windows. To try the MSIX before submitting it, sign it with a self-signed
   certificate whose subject equals `MSIX_PUBLISHER` and trust that certificate on the test machine; the Store build itself is submitted unsigned.

5. **GitHub release:** tag `X.Y.Z`, attach the two DMGs and the MSI, publish. The app's update check offers any newer `X.Y.Z` release to existing users.

6. **Microsoft Store:** Partner Center > the app > new submission, upload the MSIX. Certification usually takes a few days. The Store package's
   launcher sets `-Djiotty.distribution=msstore`, which turns off the app's GitHub update check, as the Store updates the app. The Store requires the
   4th part of the package version to be 0 and never accepts a second, different package with a version it has seen before (even in a cancelled
   submission), so any replacement package needs a new app version `X.Y.Z`.

7. **Mac App Store:**

       export CLIENT_SECRET_PATH=/path/to/client_secret.json X64_JDK=/path/to/jdk-25-x64/<jdk directory>.jdk
       export MAS_APP_SIGNING_IDENTITY="Apple Distribution: <name> (<team ID>)"
       export MAS_INSTALLER_SIGNING_IDENTITY="3rd Party Mac Developer Installer: <name> (<team ID>)"
       export MAS_PROVISIONING_PROFILE=/path/to/profile.provisionprofile
       export MAS_API_KEY=/path/to/AuthKey_<key ID>.p8 MAS_API_ISSUER_ID=<issuer ID, shown above the keys>
       app/src/main/packaging-resources/macOS/app-store/build-app-store-package.sh X.Y.Z

   It builds the arm64 and x64 app images, merges them into one universal app, adapts it to the App Sandbox (the native libraries that jars would
   unpack at run time are shipped in the app instead, as the sandbox refuses to load unpacked ones), signs it, builds
   `build/mac-app-store/macOS-universal-*.pkg` and uploads it to App Store Connect, waiting until Apple has processed it (without the `MAS_API_*`
   variables it stops at the package; upload it with Apple's Transporter app then). Its launcher sets `-Djiotty.distribution=macappstore`,
   which turns off the GitHub update check. In the sandbox the app keeps access to the folders the user chose across restarts with security-scoped
   bookmarks.

   To try the sandboxed app before uploading, build it with `MAS_LOCAL_TEST=1` and `MAC_SIGNING_IDENTITY` (Developer ID) instead of the `MAS_*`
   variables: that signs it to run locally, as `net.yudichev.googlephotosupload.ui.sandboxtest`, its data in
   `~/Library/Containers/net.yudichev.googlephotosupload.ui.sandboxtest`.

   Test the uploaded build through TestFlight, then submit it for review in App Store Connect.
   The build number (`CFBundleVersion`), which App Store Connect needs to be higher than any uploaded before, is the build time, `YYYYMMDD.HHMM` in
   UTC, so another build of the same version needs nothing special. `MAS_BUILD_VERSION` overrides it, but App Store Connect accepts only a higher
   number, so once builds are numbered by date an override must be a later date too.
