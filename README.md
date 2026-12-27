# Locationr

A private location history for Android 11 and later. The recorder is based on OwnTracks.

## Build

Needs JDK 17 or later and the Android SDK (platform 37), with `ANDROID_HOME` set.

    ./gradlew test                  # unit tests
    ./gradlew :app:assembleRelease  # app/build/outputs/apk/release

Set `LOCATIONR_SIGNING` to the path of `signing.properties` to sign the release. The key is not part
of the source. Every update must be signed with the same key, and `versionCode` must go up.

## Releases and the F-Droid repository

Locationr has its own F-Droid repository, https://xqus.github.io/locationr/fdroid/repo.

Raising the version on `main` releases it. Phones get it from F-Droid without any further step, so
do this last, when the version is tested: raise `versionCode` and `versionName` in
`app/build.gradle.kts`, and in the same push write what is new in
`fdroid/metadata/com.xqus.locationr/en-US/changelogs/<versionCode>.txt` (500 characters at most).
Pushing a tag `v<versionName>` does the same.

`.github/workflows/app.yml` then tests, builds and signs the APK and publishes the release, and
`pages.yml` builds the F-Droid repository from all releases and publishes it with the website in
`site/` and the place lists in `lists/`. APKs that are not signed with Locationr's key are refused. The app's key is in the secret
`LOCATIONR_SIGNING_KEY`, and the repository's own key in `FDROID_REPO_KEY`.

## Modules

- `recorder`: the OwnTracks foreground service, location client and filters, changed for Locationr.
  Eclipse Public License 1.0, unlike the rest.
- `app`: lock, encrypted storage, map and screens. `geo` holds the place data, `track` works out
  stays, coverage, visits and hotspots from the stored positions, `scan` reads QR codes with ZXing,
  `share` draws the share cards, `lists` downloads place lists, and `live` shares the current position with friends.
- `relay`: the small server that passes on encrypted positions, written in Go. Its
  [README](relay/README.md) says how to run it, and [PROTOCOL.md](relay/PROTOCOL.md) what the phones
  and the relay say to each other.

A debug build has `DemoReceiver`, which fills the vault with made-up trips. It is not in the release.

## Place data

`app/src/main/assets/geo` is made by `tools/build_geo.py`, which lists its sources: Natural Earth
(public domain), GeoNames (CC BY 4.0) and Kartverket's borders (CC BY 4.0). All places are looked up
on the phone.

The peaks, landmarks and other places to visit are lists in `lists/`, and [anyone can add one](lists/README.md).
They are published with the website, with an index made by `tools/build_lists.py`. The app starts without any,
and downloads the ones that someone adds.

## How the history is protected

1. An RSA key pair lives in the Android Keystore. Its private half works only for 20 seconds after a
   fingerprint, face or the phone's PIN.
2. The recorder seals each position with an AES-256-GCM segment key, and stores that key encrypted
   to the public half. So it can write while the app is locked, but a restarted app can't read
   without an unlock.
3. After an unlock, segment keys are re-sealed with a master key that is held in memory until the
   app locks: at once when the screen turns off, or 30 seconds after leaving the app.

Android destroys the key if the phone's screen lock is removed. So the user can
make a backup, a file sealed with a key made from a password (PBKDF2, AES-256-GCM, see
`vault/Backup.kt`). It holds positions, scanned posts, zones and the choice of place lists, but no friends, because their keys
may be used by one phone only. The history can also be exported as GPX, which is not encrypted.

## Map

MapLibre Native (OpenGL build) with the OpenFreeMap "positron" style, or another style whose address
is set in About. Map images are not cached on disk.

`INTERNET` is used for the map and for live sharing, and `CAMERA` only while a scan screen is open.

## Live sharing

Two phones become friends when one scans the other's QR code and sends a request, and the other
approves it. Either can end the friendship, which ends it on both phones. Sharing is off until the
user starts it for a friend, for a limited time, until stopped, or for one position.

The newest position is encrypted on the phone to that friend, with a new key for each message, and
left in a mailbox on a relay that the user picks; only its own successor replaces it, so the relay holds no history.
The relay sees when mailboxes are used and from which IP address, but not who or where anyone is.
Pausing the recorder ends sharing. To spare the battery, `Outbox` sends after 50 m or 15 minutes, at
most once a minute, or every 10 seconds in Move mode and when 250 m have passed since the last one. It waits longer after each failure, and does not try without a network. Friends'
positions are fetched only while the map is on screen. The app shows whether the relay answers (`GET /health`) and counts,
on the phone, what passes through it. Release builds accept only `https` relay addresses.

The keys for sending work while the app is locked, so they are encrypted with a Keystore key that
needs no unlock. The keys for reading friends' positions are in the locked storage. Friends can
compare a fingerprint of their keys to check that nobody is in between. `Circle` holds the rules for
friendships and `Ratchet` the encryption. No outside expert has reviewed the encryption.

## License

MIT, see `LICENSE`, except for `recorder/`, which is under the Eclipse Public License 1.0 because it
is made from OwnTracks. `THIRD_PARTY.md` lists the libraries, fonts and data, and what their
licenses ask for. The About screen shows the same.
