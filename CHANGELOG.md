# Changelog

## 1.0.1

- The default API address is now `https://push.trynabd.com` (the same Nabd service; apps that pass their own address are not affected).

## 1.0.0

- First release: registration, identity-verified login, tags (kept and re-sent until accepted), language, the
  person's own switch, notifications drawn by Nabd (picture, buttons, channel, color, badge, replace by key), taps
  and buttons opened once and only from Nabd's own notifications, delivered and opened receipts.
- Works with google-services.json or with the four Firebase client values passed to `Nabd.start`, and next to an
  app's own FirebaseMessagingService (`Nabd.handleMessage`).
- On Maven Central as `com.arayya:nabd-android` (sources, javadoc, signed).
- The same rules as the Flutter and iOS SDKs: the same core tests, plus an end-to-end test against a real Nabd server.
