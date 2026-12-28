# Lens

Opens any file on Android for a quick look, hands it to the right app, and files it away.

- `app/src/main/java/.../core/`: format detection and readers, plain Kotlin without Android.
- `Files.kt`: opening, renaming, moving. `Library.kt`: tags, labels, recents, main app per extension.
- `OpenWith.kt`: the "Open in" button. `Defaults.kt`: the "Make Lens the default" list.
- `Convert.kt`: picture conversion, location removal, PDF page writing. `PdfText.kt`: PDF search. `Rules.kt`: sorting rules.
- `Lang.kt`: Arabic. Write on-screen text as `tr("English")` and add the Arabic line; a test fails if one is missing.
- `ui/`: previews and the Manage sheet.

The app has no internet permission. Android 11 or later.

Build and test on this device: `~/.local/share/android-toolchain/build.sh . testReleaseUnitTest assembleRelease`
(output under `~/.local/share/android-toolchain/work/Lens/app/build/outputs/apk/release/`).
The signing key is in `~/.config/lens/`, never in this folder. Test files are made by `app/src/test/make_fixtures.py`.
