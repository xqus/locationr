# Privacy policy for Locationr

Last updated: 27 December 2026

Locationr is an Android app made by Audun Larsen. It keeps a record of where you have been on your own phone. Your history is never sent to us, and goes to someone else only if you export it and send the file yourself. Your current position leaves the phone only if you share it with a friend. The app has no account, ads or analytics.

## What the app stores on your phone

- **Location:** your precise position and the time, also when the app is closed or not in use. The app uses this for your travel history, routes, visited places and coverage, and for live sharing if you turn it on. You can pause recording, or take back the permission in Android's settings.
- **Scanned posts:** the code of a Stolpejakten post, the number if you type it, the time and where you stood. The camera is used only to read codes, and no picture is kept.
- **Friends and friend requests:** each friend's name, their public key, the address of their relay, which is a small server that passes on live positions, when you became friends, and whether you have compared fingerprints. Requests you have sent or received are kept until they are answered or run out, after 30 days at most.
- **Zones:** the name, place and size of each zone you make, and whether it is private.
- **The last file you exported,** in the app's own storage, so that the app you share it with can read it. A backup is encrypted, and a GPX file is not. The file is deleted when you make another, or when the app starts more than an hour later.
- **Settings,** such as the recording mode, your relay's address, another map server, the name you show to friends, and when you last made a backup.
- **Place lists:** which lists of places you have added, and which are shown on the map. Which places you have visited is worked out from your history each time and is not stored.
- **Relay numbers:** how many live positions your phone has sent and received through your relay, how many requests it answered, and when it last answered. They hold no positions or names, are not encrypted, and are not sent anywhere.

Your history, scanned posts, friends and zones are encrypted. They can be opened only after you unlock the app with your fingerprint, face or phone PIN. The app also keeps what it needs to send to your friends while it is locked: keys that can send but not read, the names of friends you share with now, and the last position it sent them. That is encrypted too, but does not need an unlock. The names and the position are removed when sharing ends, and the keys when the friendship ends. What is needed to tell a friend's phone that a friendship has ended is kept for up to 30 days. The settings and the place lists are not encrypted. Nothing the app stores is included in Android's backups.

## What leaves your phone

- **Map requests:** when the map is open, the app loads it from OpenFreeMap. OpenFreeMap receives your IP address and which area you look at, which can be close to where you are. It says that its normal access logs leave out both, that error logs can include both for up to 7 days, and that logs from security incidents can hold IP addresses for up to 30 days. If you choose another map server, that server receives these requests instead. See [OpenFreeMap's privacy policy](https://openfreemap.org/privacy/).
- **Place lists:** when you open "Find more lists", and when you add a list, the app downloads lists from this project's pages on GitHub. At most once a day, and after an update of the app, it also gets new versions of the lists you have. GitHub receives your IP address and which lists are downloaded, which can hint at the area you are interested in. It does not receive your position, your visits or what you search for. See [GitHub's privacy statement](https://docs.github.com/en/site-policy/privacy-policies/github-general-privacy-statement).
- **Share cards:** a card is a picture that you make. It is saved in your phone's Pictures folder without encryption, and goes elsewhere only if you share it, or if another app backs up your pictures. Nothing recorded in a zone you marked as private is added to a card.
- **Backups and GPX files:** only if you make one and share or save it. A backup holds your positions, scanned posts, zones and the place lists you added, encrypted with a password that you choose. Whoever gets the file can't open it without the password, but could try to guess it, so choose a long one. It holds no friends. A GPX file holds your routes and scanned posts without encryption, so whoever gets it can read them. What was recorded in your private zones is left out unless you choose to include it. The app or service you send a file to handles it under its own terms.
- **Live sharing:** only if you add friends and use it. See below.

We do not sell your data.

## How long data is kept

Your history stays on the phone until you delete it. You can delete all of it in the app, or by uninstalling the app. Pictures, backups and GPX files that you saved or shared stay until you delete them yourself.

## Live sharing with friends

To become friends, one of you scans the other's code and sends a request, and the other must approve it. The request holds your name, your relay's address and your public key, encrypted so that only that friend can read it. Being friends shares no position. If one of you removes the other, the friendship ends on both phones.

Live sharing is off until you start it for a friend. You turn it on and off for each friend, and choose one hour, four hours, until midnight or until you stop it. You can also send your position just once, and the friend can see it for one hour. You can stop sharing at any time. Pausing recording also stops it.

While you share, the app sends your newest position, its accuracy and time, and when sharing ends. With it go your speed, direction and height above sea level, your battery level and if it is charging, and if you are on Wi-Fi or a mobile network. It never sends the name of your Wi-Fi network or of your zones. It does this after you have moved about 50 meters, and otherwise about every 15 minutes. It sends at most once a minute while you move slowly, and up to every 10 seconds when you move fast or have picked Move mode. In Significant mode it sends about every 500 meters, and in Manual mode only the positions that you record yourself. It never sends your earlier routes or places. The position is encrypted on your phone, and only that friend's phone can read it. Each message has its own key. You and your friend can compare a fingerprint to check that nobody is in between. No outside expert has reviewed the encryption. The app shows friends' positions but does not store them.

Positions pass through a relay. The app has none built in: you enter an address, or use the relay of a friend whose code you scan. The relay can't read the positions. Requests, and short messages that say that you are still friends or that a friendship has ended, go the same way and are encrypted or hold only random-looking data. Our relay software keeps only the newest message from each sender, in memory, until it ends and for at most 24 hours.

A relay sees your IP address and when your phone connects. If you have added friends, your phone stays connected to their relays while the map is open, even when nobody is sharing, so that new positions show at once. The relay can see which mailboxes belong to the same phone, but not whose they are. A relay that can't keep a connection open is asked every 30 seconds instead. While you share, it also contacts them about once an hour to find out if a friendship has ended. After you have shown your code, your phone looks for a request on your relay for up to a day: every 5 seconds while the code is on the screen, and otherwise over the same connection, or every 5 minutes, while the map is open. While you wait for an answer with that page open, it looks every 5 seconds. Your phone can also contact a relay about once a day to tell a friend that you are there, or that a friendship has ended. If you have entered a relay, your phone also checks that it answers: about once a minute while the map is open without such a connection, and every 15 seconds while it does not answer or its page is open. This check holds nothing about you. Our relay software writes no addresses or requests to its log, and holds IP addresses in memory while a phone is connected and for about a minute after a request, to limit traffic. Its log has only totals, such as how many phones are connected. Whoever runs a relay is responsible for it, and their web server may keep its own log.

## The relay we run

Audun Larsen runs a relay that anyone may use, at `https://locationr.rootn0de.net`. The app uses it only if you type that address in, or have a friend who uses it. It runs our relay software as described above: it holds only encrypted messages that it can't read, keeps only the newest one from each sender, in memory, until it ends and for at most 24 hours, and forgets everything when it restarts. Like any server it sees your IP address while your phone is connected. It keeps no access logs, and holds IP addresses in memory while a phone is connected and for about a minute after a request, to limit traffic. You can use another relay or run your own instead.

## Contact

Questions about privacy: audun@drup.no. We will update this page if the app starts handling data differently.
