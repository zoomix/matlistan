# Carrot for Alacart

*På svenska: Morot för Matlistan.*

An unofficial [Alacart](https://api.alacart.io/docs) (Matlistan) shopping list app for Wear OS watches, so that you can shop without taking out your phone. It is not affiliated with or endorsed by Matlistan or Alacart.

![Lists, a list, editing an item, picking a store, shopping and the finished screen](docs/screens.png)

*Mockups with example data. The app on the watch differs slightly.*

## What it does

- Shows your shopping lists and how much is left on each.
- Adds items by voice (Swedish) to your favourite list, straight from the first screen.
- Edits amount and name, and deletes items.
- Shops a list sorted by the departments of a store, with a progress ring around the edge.
- Keeps working without signal while shopping.

## How it works

The watch talks directly to the [Alacart API](https://api.alacart.io/docs), so there is no phone companion app. The phone is only needed to sign in, using OAuth with PKCE, and the watch then keeps its own tokens.

- **Syncing:** while shopping, the app fetches changes every 30 seconds. The API has no push.
- **Offline:** ticks and added items are queued until the server has them. Unsynced ticks are grey in the progress ring. If it is unclear whether an added item arrived, the app asks before sending it again. Editing and deleting need a connection.
- **Ticked items:** they stay in place until you have paused for a few seconds, and then move to the bottom. After 180 minutes the server removes bought ones, and unticks permanent ones.
- **Store sorting:** ticks made through the API carry no store or position, so shopping with the watch does not teach the store sorting anything.

The code is Kotlin with Compose for Wear OS, and lives in `app/src/main/java/se/kvrgic/matlistan`.

## Requirements

- A Wear OS 3 (API 30) or later watch. Developed on a OnePlus Watch 2.
- An Android phone paired with the watch.
- An Alacart account with premium.
- JDK 17 or 21, for example the one bundled with Android Studio. JDK 25 is too new for this Gradle version.
- The Android SDK with platform 35.

## Build and install

1. **Register your own app** on the developer page of the Alacart web app. Choose a *public* app, with the redirect URI `https://wear.googleapis.com/3p_auth/se.kvrgic.carrot`. If you change the `applicationId` in `app/build.gradle.kts`, use that in the URI instead.
2. **Set your client id** as `CLIENT_ID` in `app/src/main/java/se/kvrgic/matlistan/Auth.kt`.
3. **Build.** Point `ANDROID_HOME` at your SDK (or set `sdk.dir` in `local.properties`) and run:

   ```sh
   ./gradlew assembleRelease
   ```

   Without a key of your own, the release build is signed with the debug key, which is fine for sideloading but not for a store. To sign with your own, set `carrot.storeFile`, `carrot.storePassword`, `carrot.keyAlias` and `carrot.keyPassword` in `~/.gradle/gradle.properties`, and build the bundle for Play with `./gradlew bundleRelease`. Use it rather than the debug build, which is very slow on a watch.
4. **Connect the watch.** Enable developer options (tap the build number seven times), then turn on *ADB debugging* and *Wireless debugging*. Pair using the code shown under *Pair new device*, then connect to the address on the *Wireless debugging* screen:

   ```sh
   adb pair <ip>:<pairing port> <code>
   adb connect <ip>:<port>
   ```
5. **Install:**

   ```sh
   adb install -r app/build/outputs/apk/release/app-release.apk
   ```

If signing in with Google hangs on the phone, sign in to the Alacart web app in the phone's default browser first, and then try again from the watch.

## Versions

The version is shown at the bottom of the lists screen, for example 0.9.0 (4).

- **Name** (`versionName`) is `major.minor.patch`: patch for fixes, minor for new features, major for big changes. It stays below 1.0.0 while the app is young.
- **Code** (`versionCode`, in brackets) goes up by one for every build uploaded to Google Play.
- Every upload is tagged in git, such as `v0.9.0`.

## License

[GPL-3.0](LICENSE)
