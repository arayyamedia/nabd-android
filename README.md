# Nabd for Android

Push notifications and delivery receipts for Android apps, from [Nabd](https://trynabd.com).
Kotlin, Android 7.0+ (API 24), Firebase Cloud Messaging as the only pipe (no Analytics, no other Firebase).

- Registers the phone and keeps it registered (new token, permission, language, app version, once a day).
- Links the phone to your user with a token your server signs, so nobody else can sign in as them.
- Tags for segments, kept and sent again until Nabd has them, also after a restart or a network outage.
- Draws every notification itself: title, text, picture, up to 3 buttons, channel, color, badge count, replace by key.
- Taps and button presses, with the message link and your data. A tap is opened once, and only from a notification
  Nabd posted (a forged or replayed intent is ignored).
- «Delivered» and «opened» receipts.

The full API, every field and every error code: <https://trynabd.com/docs/api-reference>.

## 1. Add the library

```kotlin
// settings.gradle.kts: repositories { google(); mavenCentral() }
dependencies {
    implementation("com.arayya:nabd-android:1.0.1")
}
```

Firebase: add your app to a Firebase project and either put `google-services.json` in the app (with the Google
services Gradle plugin), or pass the four public client values to `Nabd.start` (step 2) and skip the plugin.

In the Nabd dashboard: **App settings → Android**, upload the Firebase **service account** file, then **Test**.

## 2. Application

```kotlin
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Nabd.start(this, appId = "YOUR-APP-ID")   // here, so a tap that started the app is kept
        // without google-services.json:
        // Nabd.start(this, "YOUR-APP-ID", firebase = NabdFirebaseOptions(projectId, appId, apiKey, senderId))
        Nabd.onOpened = { opened ->
            // opened.url, opened.data, opened.actionId: check the link like any outside link before you navigate
        }
    }
}
```

Taps open your launcher activity. Nabd watches your activities itself (`ComponentActivity`, which includes
`AppCompatActivity`), so there is nothing to add in `onCreate` or `onNewIntent`. For an activity that is not a
`ComponentActivity`, call `Nabd.handleIntent(intent)` from its `onNewIntent`.

Ask for permission (Android 13+) when it makes sense to the person (not at first launch):

```kotlin
lifecycleScope.launch {
    val answer = Nabd.promptForPermission(this@MainActivity)   // GRANTED, DENIED or NOT_ASKED
}
```

The small icon: add `<meta-data android:name="com.arayya.nabd.notification_icon" android:resource="@drawable/ic_stat_x" />`
to your manifest, or a drawable named `ic_stat_nabd`; otherwise the app icon is used.

## 3. Your user

Your server signs who is signed in with the app's identity secret (dashboard → App settings):

```
token = "<exp>.<base64url( HMAC_SHA256(identity_secret, "<app_id>|<external_id>|<exp>") )>"
```

Then, after sign-in and on each app start while signed in:

```kotlin
Nabd.login(externalId = user.id, identityToken = tokenFromYourServer)
Nabd.onLoginNeeded = { /* get a fresh token from your server and call login again */ }

Nabd.setTags(mapOf("plan" to "pro", "city" to null))   // null removes a tag
Nabd.setLanguage("ar")                                  // "ar" or "en"; default: the phone's language
Nabd.logout()                                           // on sign-out: the phone is linked to nobody
```

These are `suspend` functions (call them from a coroutine). `login` throws a `NabdException` with Nabd's error code:
`identity_*` when the token is refused, `not_registered` when the phone has no push token yet (call again later),
`not_sent` when Nabd could not be reached (it is retried while the token is still valid).

## Your own Firebase messaging service

Nabd brings the app's FCM service. If your app has its own `FirebaseMessagingService`, remove Nabd's in your manifest
and hand Nabd its messages:

```xml
<service android:name="com.arayya.nabd.android.NabdMessagingService" tools:node="remove" />
```

```kotlin
override fun onMessageReceived(message: RemoteMessage) {
    if (Nabd.handleMessage(this, message.data)) return   // a Nabd push: drawn and counted
    // your own messages
}
override fun onNewToken(token: String) {
    Nabd.handleNewToken(this, token)
}
```

## More

| | |
|---|---|
| `Nabd.deviceId` | this phone's Nabd id, for support and «Add as test device» |
| `Nabd.reachable(externalId)` | true when Nabd can reach this phone now, linked to that user |
| `Nabd.tagsSynced()` | true when every tag change was accepted |
| `Nabd.setPushEnabled(false)` | the person's own switch in your app's settings |
| `Nabd.onReceived` | a Nabd push that arrived while the app is on screen |
| `Nabd.clearBadge()` | resets Nabd's badge count |
| `Nabd.start(…, showInForeground = false)` | do not show Nabd pushes while the app is open |

A message can name a notification channel your app created; otherwise Nabd's default channel is used.

Privacy: the device secret and Nabd's small store live in `noBackupFilesDir`, so a backup restored on another phone
never carries this phone's identity.

## What it stores

| Where | What |
|---|---|
| `noBackupFilesDir`, its own file | the device secret |
| `noBackupFilesDir`, one JSON file | Nabd device id, last sent fields, tags and logout waiting to be sent; the FCM token; app id, endpoint and the Firebase values you passed; whether the permission was asked; the badge count; one-time open codes of recent notifications |

## License

MIT. Security reports: see [SECURITY.md](SECURITY.md).
