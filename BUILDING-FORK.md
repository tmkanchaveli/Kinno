# Build Kinno for Android TV

The TV application is a fork of NuvioTV 1.1.0. See [third-party credits](THIRD_PARTY.md) for the pinned source revisions.

Use a full JDK 17, Android SDK 36 and NDK 29.0.14206865. Set JAVA_HOME and ANDROID_HOME for your machine. Clone this repository, open the checkout and run the wrapper. On Windows use .\gradlew.bat.

```sh
./gradlew -PkinnoPublic=true :app:testFullDebugUnitTest :app:lintFullDebug :app:assembleFullDebug
./gradlew -PkinnoPublic=true :app:assembleFullRelease
```

The development build uses app.nuviofork.tv.debug and a debug certificate. The full release uses app.nuviofork.tv. The two packages can coexist. APKs are under app/build/outputs/apk/full/ in the debug or release directory. Choose the universal APK for Downloader.

## Public and personal configuration

Use **-PkinnoPublic=true** for public artifacts. It excludes the app’s local.properties and local.dev.properties service settings, service environment variables, telemetry destination and CI debug signing override. It still accepts the four release signing environment variables. The Android SDK may use sdk.dir in local.properties.

Omit the flag for a personal build with your own registered client settings. Connection options include NUVIO_SUPABASE_URL, NUVIO_SUPABASE_ANON_KEY, TRAKT_CLIENT_ID, TMDB_API_KEY and WETRAKR_CLIENT_ID. An APK can be inspected. Never embed private service secrets in distributed builds. Keep local configuration and signing material outside Git.

## Sign and publish

For a locally signed release supply NUVIO_RELEASE_STORE_FILE (absolute path), NUVIO_RELEASE_KEY_ALIAS, NUVIO_RELEASE_STORE_PASSWORD and NUVIO_RELEASE_KEY_PASSWORD through the process environment. Without them, the Gradle release build is unsigned. An unsigned universal APK can also be signed separately with Android SDK apksigner. Preserve the release key for every update.

For a new version, increase versionCode and update versionName in app/build.gradle.kts. Test a clean install and an upgrade. Verify the signing certificate with apksigner verify --verbose --print-certs and check the package and version with aapt dump badging.

The manual Kinno TV release workflow runs checks by default. Its publish option signs on a separate runner and requires NUVIO_RELEASE_KEYSTORE_BASE64, NUVIO_RELEASE_KEY_ALIAS, NUVIO_RELEASE_STORE_PASSWORD and NUVIO_RELEASE_KEY_PASSWORD as GitHub Actions secrets. Publishing is restricted to main in the project repository. The same stable asset names can be used when publishing locally.

Publish a regular GitHub release tagged v followed by versionName. Attach the signed universal APK as **Kinno.apk** and its SHA-256 file as **Kinno.apk.sha256**. Mark the release latest so the [Downloader link](https://github.com/tmkanchaveli/Kinno/releases/latest/download/Kinno.apk) continues to work. Confirm the anonymous download matches the local digest.

The app has no automatic updater. Its custom deep link scheme is nuviofork. Stremio add-on links are supported.
