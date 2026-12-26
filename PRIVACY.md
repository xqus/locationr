# Privacy policy for Locationr

Last updated: 26 December 2026

Locationr is an Android app made by Audun Larsen. It keeps a record of where you have been on your own phone. Your history is never sent to us or anyone else. Your current position leaves the phone only if you share it with a friend. The app has no account, ads or analytics.

## What the app stores on your phone

- **Location:** your precise position and the time, also when the app is closed or not in use. The app uses this for your travel history, routes, visited places and coverage, and for live sharing if you turn it on. You can pause recording, or take back the permission in Android's settings.
- **Scanned posts:** the code of a Stolpejakten post, the number if you type it, the time and where you stood. The camera is used only to read codes, and no picture is kept.
- **Friends:** the name you give each friend, their public key and the address of their relay, which is a small server that passes on live positions.
- **Zones:** the name, place and size of each zone you make, and whether it is private.
- **Settings,** such as the recording mode, your relay's address, another map server, and the name you show to friends.
- **Relay numbers:** how many live positions your phone has sent and received through your relay, how many requests it answered, and when it last answered. They hold no positions or names, are not encrypted, and are not sent anywhere.

Your history, scanned posts, friends and zones are encrypted. They can be opened only after you unlock the app with your fingerprint, face or phone PIN. While you share, the app also keeps what it needs to send your position when it is locked, including the last position it sent. That is encrypted too, but does not need an unlock, and is removed when sharing ends. The settings are not encrypted. Nothing the app stores is included in Android's backups.

## What leaves your phone

- **Map requests:** when the map is open, the app loads it from OpenFreeMap. OpenFreeMap receives your IP address and which area you look at, which can be close to where you are. It says that its normal access logs leave out both, that error logs can include both for up to 7 days, and that logs from security incidents can hold IP addresses for up to 30 days. If you choose another map server, that server receives these requests instead. See [OpenFreeMap's privacy policy](https://openfreemap.org/privacy/).
- **Share cards:** a card is a picture that you make. It is saved in your phone's Pictures folder without encryption, and goes elsewhere only if you share it, or if another app backs up your pictures. Nothing recorded in a zone you marked as private is added to a card.
- **Live sharing:** only if you add friends and use it. See below.

We do not sell your data.

## How long data is kept

Your history stays on the phone until you delete it. You can delete all of it in the app, or by uninstalling the app. Pictures you saved stay until you delete them yourself.

## Live sharing with friends

Live sharing is off until you start it for a friend whose code you have scanned. You turn it on and off for each friend, and choose one hour, four hours, until midnight or until you stop it. You can also send your position just once, and the friend can see it for one hour. You can stop sharing at any time. Pausing recording also stops it.

While you share, the app sends your newest position, its accuracy and time, and when sharing ends. It does this after you have moved about 50 meters, and otherwise about every 15 minutes, but at most once a minute. It never sends your earlier routes or places. The position is encrypted on your phone, and only that friend's phone can read it. The app shows friends' positions but does not store them.

Positions pass through a relay. The app has none built in: you enter an address, or use the relay of a friend whose code you scan. The relay can't read the positions. Our relay software keeps only the newest message from each sender, in memory, until sharing ends and for at most 24 hours.

A relay sees your IP address and when your phone connects. If you have added friends, your phone contacts their relays every 30 seconds while the map is open, even when nobody is sharing. If you have entered a relay, your phone also checks that it answers: about once a minute while the map is open, and every 15 seconds while it does not answer or its page is open. This check holds nothing about you. Our relay software writes no addresses or requests to its log, and holds IP addresses in memory for about a minute to limit traffic. Whoever runs a relay is responsible for it, and their web server may keep its own log.

## Contact

Questions about privacy: audun@drup.no. We will update this page if the app starts handling data differently.
