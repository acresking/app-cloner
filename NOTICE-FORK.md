# App Cloner

Android app cloner built on the open-source virtual engine
[NewBlackbox](https://github.com/ALEX5402/NewBlackbox) (Apache-2.0, see `LICENSE`).

Changes in this fork: multi-clone home screen with folders, fast "add user to known package"
install path, safer user deletion, minimal Google-services set, manual diagnostics screen, Hebrew UI.
The upstream automatic log upload to a third-party server is removed.
Vendored libraries live in `vendor/` (FreeReflection, CornerLabelView, SimpleSearchView, RVAdapter)
and keep their own licenses.

Build: `./gradlew assembleDebug` (JDK 17+, Android SDK 35, NDK 29.0.13846066).
Never commit your signing keystore.

Fix: `ServiceConnectionDelegate` now implements the 4-argument
`IServiceConnection.connected(..., IBinderSession, boolean)` used by newer Android versions
(it caused an `AbstractMethodError` that crashed Google Play services inside a clone).
The `stubs/` module only provides the compile-time type and is never packaged.
