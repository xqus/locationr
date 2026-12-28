# Live sharing between Locationr phones, version 2

Positions are encrypted from one phone to the other, and the relay can't read them. All numbers are
big-endian, and `base64url` is without padding. Version 1 is what the app used up to 0.9.0, and is
described at the end. Version 2 came with 0.10.0.

## What the encryption gives

- **Only the friend can read a position.** The keys are made on the two phones and never leave them.
- **A stolen key does not open the past.** Each message has a key of its own, which is deleted. Someone
  who has recorded all traffic and then gets everything on a phone can read no message from before,
  except the newest one from each friend, whose key is kept until the next.
- **A stolen key stops working.** The phones agree on fresh keys as they hear from each other. A thief
  who only listens is shut out after both have sent to the other a time or two. One who also takes the
  user's place on the relay is not.
- **The relay can't pretend to be a friend,** if the two have compared the fingerprint. The key that was
  scanned is right in any case, unless someone swapped the code itself.

It does not hide from the relay which IP addresses use a mailbox and when, which mailboxes one phone reads, or that a request was sent. It
does not protect what is on an unlocked phone, or what a friend does with a position. The name and relay
address in a request can be read later by someone who has recorded it and gets both the token and one of
the two private keys. It does not withstand a future quantum computer that opens recorded traffic.

The design is the [Double Ratchet](https://signal.org/docs/specifications/doubleratchet/) of Signal with
P-256, SHA-256 and AES-256-GCM, which Android has built in. Existing libraries did not fit: libsignal is
AGPL, and vodozemac refuses a message after 2,000 missed ones, which is 33 hours of sharing at one a
minute. Both keep the keys for reading and sending together, but this app has to send while it is locked.
**No outside expert has reviewed this design or its code.**

## Names used here

    HKDF(input, info, n)  HKDF-SHA256 without a salt, n bytes. 32 if n is left out
    HMAC(key, data)       HMAC-SHA256
    DH(X, Y)              ECDH on P-256 between key pairs X and Y: the 32 byte x coordinate
    ||                    one after the other

`A` asks and `B` approves. `IA` and `IB` are their identity keys, one for each phone, made when sharing is
first used. `EA` and `EB` are key pairs made for this friendship only. `id` is 8 random bytes, new for each
request. `S` is the sender and `R` the receiver.

In a derivation a public key is always the 65 byte uncompressed point `04 || x || y`. Where a message
has a **short key**, it is the 33 byte compressed point: `02` or `03`, for even or odd `y`, then `x`.
Refuse a point that is not on the curve.

## The code

The QR code is this text:

    locationr://friend?v=2&k=<public key>&t=<token>&r=<relay URL>&n=<name>

- `k`: `IB`, 65 bytes, base64url. Refuse the phone's own key.
- `t`: 16 random bytes, base64url. One token is good for one request, and for 24 hours. After a request
  has arrived the phone makes a new one.
- `r`: the relay this phone sends to, percent-encoded. It must start with `https://` and be at most
  100 bytes. A friend fetches from here, so two friends can use different relays.
- `n`: a suggested name, percent-encoded, at most 40 characters. The user can change it.

Someone with a photo of the code can send a request, but gets nothing unless the user approves it. A
code with `v=1` is from an older app, whose user must update first. Older apps refuse `v=2`. A friend is
added only by scanning, never by opening a link.

## Request

    request mailbox = HKDF(token, "locationr/v2/request-box" || IB)
    outer key       = HKDF(token, "locationr/v2/request-key" || IB)
    inner key       = HKDF(DH(IA, IB), "locationr/v2/request" || IA || IB)

The inner plaintext is always 167 bytes:

| Offset | Size | Content |
| --- | --- | --- |
| 0 | 1 | Version, 2 |
| 1 | 8 | `id` |
| 9 | 8 | When the request was made, Unix time in milliseconds |
| 17 | 33 | `EA`, a short key |
| 50 | 1 | Bytes in the relay URL |
| 51 | 1 | Bytes in the name |
| 52 | 115 | The relay URL that A sends to, then A's name, both UTF-8, then zeros. Cut the name between two characters if it does not fit |

    inner   = nonce (12) || AES-256-GCM(inner key, nonce, plaintext, aad = "locationr/v2/request" || IA || IB)
    request = nonce (12) || AES-256-GCM(outer key, nonce, short IA || inner, aad = "locationr/v2/request" || request mailbox)

The request is 256 bytes, the most the relay takes. A puts it in the request mailbox on B's relay for 24
hours. The outer layer hides A's key from the relay. The inner layer can only be made with the private
key of `IA` or `IB`. B refuses a request from its own key or with a relay that is not `https://`,
deletes it from the relay, and asks the user. The name is only what A calls itself.

## Keys of a friendship

    pair    = DH(IA, IB) || DH(EA, IB)
    header  = HKDF(pair, "locationr/v2/header" || S || R || id)
    mailbox = HKDF(pair, "locationr/v2/box"    || S || R || id)
    end     = HKDF(pair, "locationr/v2/end"    || S || R || id)

There is one of each for each direction, with `S` and `R` the identity keys. A knows them once it has
asked, and B once it has read the request. When B approves, it makes `EB` and starts the ratchet:

    root (32) || chain (32) = HKDF(DH(IA, IB) || DH(IA, EB) || DH(EA, IB) || DH(EA, EB),
                                   "locationr/v2/start" || IA || IB || id || EA || EB, 64)

`chain` is B's first sending chain and A's first reading chain. B's own ratchet key is `EB`, and `EA` is
what B has from A. A can start when it reads B's first message, which holds `EB`.

**Each message** takes the next step in the chain, and what came before is overwritten:

    message key = HMAC(chain, 01)
    chain       = HMAC(chain, 02)

**New keys** are taken in when a message has a ratchet key that the reader has not seen. The reader makes
a new key pair of its own and takes two steps, one to read and one to send:

    step(theirs) :  root (32) || chain (32) = HKDF with salt = root, input = DH(own, theirs),
                                              info = "locationr/v2/ratchet", 64 bytes

1. Reading chain = `step(theirs)` with the old own key. For A's very first message this is the chain
   from the start, and there is no step.
2. Own key = a new random pair. The old private key is deleted, and for A at the start also `EA`.
3. Sending chain = `step(theirs)` with the new own key. The next message to send is number 0.

## Messages

Every message in a mailbox is 145 bytes, so the relay can't tell the kinds apart by size.

    head    = AES-256-GCM(header key, nonce, short ratchet key || number (4), aad = "locationr/v2" || mailbox)
    body    = AES-256-GCM(message key, nonce, plaintext (64), aad = "locationr/v2" || mailbox || head)
    message = nonce (12 random bytes) || head (53) || body (80)

`number` counts from 0 in each sending chain. The first byte of the plaintext says what it is.

**To send:** take the step, store the new chain and number, and only then seal and send. A request that
failed is made again with a new step, never with the same message key.

**To read:**

1. If the first 32 bytes are the end proof from the friend, compared in constant time, the friendship is
   over. See Ending it.
2. Open the head. Refuse if it fails.
3. If ratchet key and number are those of the newest message read, use its stored key. The same message is
   fetched many times. Its key is deleted when a later message is read, or when the message has ended.
4. Otherwise find the chain, with new keys if the ratchet key is new. Refuse a number that was passed,
   or that is more than 1,000,000 ahead. Step to it. Missed messages are gone from the relay, so their
   keys are not stored.
5. Open the body. **Only if that works, store the new state.** A refused message changes nothing.

### Position

The plaintext is always 64 bytes:

| Offset | Size | Content |
| --- | --- | --- |
| 0 | 1 | Kind, 1 |
| 1 | 1 | Flags, see below |
| 2 | 2 | Accuracy in whole metres, unsigned. 65535 if unknown |
| 4 | 8 | When the position was measured, Unix time in milliseconds |
| 12 | 8 | When this message was sent, Unix time in milliseconds |
| 20 | 8 | When this message ends, Unix time in milliseconds. At most 24 hours after it was sent |
| 28 | 8 | Latitude, IEEE 754 double |
| 36 | 8 | Longitude, IEEE 754 double |
| 44 | 1 | Battery in percent, plus 1 |
| 45 | 1 | Power: 1 not charging, 2 charging, 3 full |
| 46 | 2 | Speed in tenths of km/h, plus 1, unsigned |
| 48 | 2 | Course in whole degrees from true north, 0 to 359, plus 1, unsigned |
| 50 | 2 | Metres above sea level, plus 1000, unsigned |
| 52 | 1 | Network: 1 Wi-Fi, 2 mobile data |
| 53 | 11 | Zero |

| Flag | Meaning |
| --- | --- |
| 1 | The phone has not moved since the position sent before (less than 50 m), and would have noticed if it had. So the friend is there now, however old the measurement is |
| 2 | Open-ended: sharing goes on until the sender stops it. The end time is only that of this message, and each new message renews it |
| 4 | A single position. Nothing comes after it, and it ends 1 hour after it was sent |

Flags 2 and 4 came with version 0.9.0. A receiver ignores flags it does not know, so older versions
show such a message as ordinary sharing until its end time.

**The details, from offset 44,** are 0 when unknown, and a receiver shows nothing for what is 0 or outside
its range. Versions up to 0.11.0 send zeros and ignore what is there, so each phone can be updated when it
suits. A newer sender always knows its battery, so 0 there means an older version.

- Battery, power and network are from when the message was sent. The rest is from when the position was
  measured.
- Speed and course are 0 in a message with flag 1, and when the position is over 2 minutes old as it is
  sent. Course is also 0 below 3.6 km/h, where it is mostly noise.
- Height must be above sea level. Android's plain `altitude` is above the ellipsoid, which is about 40 m off
  in Norway. If the height above sea level is not known, or is less certain than 50 m, it is 0.
- **No detail is a reason to send.** They are read when a message goes out anyway, so a friend can see an
  older battery level for 15 minutes.
- Left out on purpose, though OwnTracks can send them: the name and address of the Wi-Fi network and the names
  of the user's zones, which tell more than the position does.

The receiver refuses a position that was sent earlier than the newest one seen from this friend, or has an
end time that has passed.

### Accept

| Offset | Size | Content |
| --- | --- | --- |
| 0 | 1 | Kind, 2 |
| 1 | 11 | Zero |
| 12 | 8 | When this message was sent, Unix time in milliseconds |
| 20 | 8 | When this message ends, 24 hours later |
| 28 | 36 | Zero |

### End

The 32 byte end proof of this direction and 113 random bytes.

## Approval

B approves by adding A and putting an accept message, or a position, in the mailbox to A. A becomes a
friend when it reads either. Until then A shares nothing with B.

- B can approve for 7 days after it read the request. A waits 30 days and then forgets it. The user can also
  cancel, which is the same as ending the friendship.
- Before B adds A, it reads the mailbox from A to B. An end message there means that A has cancelled.
- When B says no, it puts an end message in the mailbox to A, for 24 hours, and keeps nothing. To A, an
  end message before any accept means "not approved". If A does not look in those 24 hours, its request
  runs out as if B had not answered.
- B puts a new accept message once a day until it has read any message from A, but not beyond 30 days
  after it read the request. After that, B forgets A if nothing came. This limit is not for friends from
  version 1. B counts by its own clock, since A's can be wrong.
- When A has read B's first message and shares nothing, it puts an accept message. It does so again, at
  most once a day, if it reads a new accept message from B before it has seen a second ratchet key.
- If both have asked, neither user is asked again. The request of the one with the lower identity key
  counts, comparing bytes as unsigned numbers. The other request is dropped, and the one who made it
  deletes it from the relay. But if the request from the lower key is over 24 hours old and has no
  answer in the mailbox, it is gone from the relay, and then the other one counts.
- A request from someone who is a friend already is dropped if it was made before they became friends.
- "Once a day" is every 20 hours here and below, so that a message does not end before the next one.

A phone that only watches must also send now and then, or the friend gets no fresh keys. So when it has
read a *position*, is not sharing itself, and has sent nothing with its newest ratchet key, it puts an
accept message, at most once a day. When a phone stops sharing before the friend has answered, it puts an accept message
instead of `DELETE`.

## Ending it

When A removes B:

1. A forgets B and all keys for sending to and reading from B. **From here no new position can reach B,
   whatever B's phone or the relay does.**
2. A puts the end message in the mailbox to B, for 24 hours. It replaces the last position there. If the
   relay can't be reached, A tries again as for a stop, and the last position can still be read until it
   ends, at most 24 hours after it was sent.
3. A keeps only the two mailboxes, relays and end proofs, outside the vault. Once a day it looks for the
   end proof from B. If it is there, A is done. If not, it puts its own end message again. It gives up
   after 30 days.

When B reads the end proof from A, it stops sharing with A, puts its own end message once, forgets A and
tells the user. While the vault is locked, B does the first two and forgets A at the next unlock.

A phone that shares also has to find out in the background. So right after sending to a friend, at most
once an hour, it reads the friend's mailbox and compares only the first 32 bytes with the end proof.
That proof is kept outside the vault but the keys for reading are not, so nothing else can be read there.

If B does not open the app or share for 30 days after A's removal, or A's app is deleted, B is not told.
A stays in B's list as someone who does not share. That gives neither of them a position.

## Fingerprint

Both phones show the same 60 digits for a friendship, in 12 groups of 5. They are made of the two
identity keys, so they stay the same as long as the friendship lasts:

    half(I)     = SHA-512("locationr/fingerprint/v1" || I), bytes 0 to 29, in 6 groups of 5 bytes.
                  Each group as a number, modulo 100000, written with 5 digits
    fingerprint = half(lower identity key) || half(higher identity key), comparing bytes as unsigned numbers

Each half stands for one phone, about 100 bits. Someone in the middle would need a key with the same half,
and can't gain by trying many keys on both sides.

- It can be shown as soon as A has asked and B has read the request, so also **before** approving.
- The users compare it side by side or in a call, or one scans the other's screen. That code is
  `locationr://verify?v=1&f=<60 digits>`. If all digits are the same, the app marks the friend as
  verified, on this phone only.
- The app never marks a friend as verified by itself, and sharing works without it.

**A friend's identity key never changes.** A friend who has reinstalled the app or changed phone has a new
key, so it is a new request that needs approval, and a new fingerprint. The app never moves a friend, or
the verified mark, to another key. If the name is one the user already has, the request says that it comes
from another phone than before. After approving, the user removes the old one.

## Where keys are kept

| Kept | Where |
| --- | --- |
| Identity private key, root, own ratchet private key, reading chain, header key for reading, key of the newest message | The vault, which needs an unlock |
| Sending chain and number, own ratchet public key, header key for sending, the mailboxes and end proofs | Outside the vault, encrypted with an Android Keystore key that needs no unlock |

New keys change both places. Store them in the vault first, with the start of the new sending chain, then
outside, then delete that start from the vault. If the app dies in between, finish this at the next
unlock. Reading and sending for one friend must not run at the same time. Flash storage and
the log of the database may keep old bytes for a while after they are overwritten. They are encrypted, but
someone who also has the vault key could then open some messages before the newest.

## Friends from version 1

Those who were friends before stay friends, and their phones move to version 2 by themselves:

    token = HKDF(DH(I1, I2), "locationr/v2/upgrade" || I1 || I2, 16)

`I1` is the lower identity key. Its phone makes a normal request with this token, and puts the same request
once a day until it is answered. The other phone looks for it when the map opens, at most once an hour,
and approves it without asking, since each has scanned the other in person. It refuses such a request
from any other key. A friend may update much later, so none of this has a time limit.

If the first phone has lost what it was to repeat, it makes the same request again, with the same `id` and
keys. The other phone goes on looking until it has read a version 2 message. If it then finds a request with
another `id`, the first phone has lost its keys, and it approves again with new ones.

Until then they go on with version 1, and the phone that approved also reads the version 1 mailbox when
that of version 2 is empty. The app shows that the friend has to update for the new encryption.
From the first version 2 message, a phone never again sends or accepts version 1 with this friend, and
deletes what is left in the old mailbox. Removing a friend who is still on version 1 deletes the
mailbox and the request, and the other phone is not told. But if this phone has made a request, the friend
may just have approved it, so the end message is put as in Ending it.

## Relay

The mailbox goes in a header, never in the URL, because proxies log URLs.

| Request | Headers | Body | Answer |
| --- | --- | --- | --- |
| `PUT /v1/box` | `Mailbox: <base64url>`, `Expires-In: <seconds>` | the message, up to 256 bytes | 204 |
| `GET /v1/box` | `Mailbox: <base64url>` | | 200 with the message, or 404 |
| `DELETE /v1/box` | `Mailbox: <base64url>` | | 204 |
| `GET /v1/watch` | `Mailboxes: <base64url>,<base64url>`, up to 100 | | 200, and stays open. See below |
| `GET /health` | | | 204 when the relay is up |

Installed apps, from version 0.7.0, use `GET /health` to show whether the relay is connected, so its
answer must stay the same. It does not count towards the request limit.

Other answers: 400 bad request, 413 too large, 429 too many requests (wait `Retry-After` seconds),
503 the relay is full. A new message replaces the one before it. `Expires-In` is the time left until
the message ends, and the relay caps it at 24 hours. If the relay restarts it forgets everything, and the
next update fills the mailbox again.

### Waiting for news

The answer to `GET /v1/watch` stays open and brings what comes into the mailboxes, as server-sent events
(`text/event-stream`). Relays from before 28 December 2026 do not have it and answer 404. The app
then asks with `GET /v1/box` instead.

    data: <index> <message>

`index` is the place of the mailbox in the header, from 0, and the message is in base64url. It is left out,
after the space, when the mailbox is empty. The relay starts with one event for each mailbox, so nothing is
missed between two connections. After that there is one when a message arrives or is deleted, but not when
one ends by itself. A phone that is slow gets only the newest message. Every 45 seconds the relay
sends a comment, `:`, so that both sides and the proxies see that the connection works.

It counts as one request towards the limit, and there can be 50 connections from one address. The relay
answers 429 to more than that, and when it has no room for more.

## What the app does

- Sends to a friend when the phone has moved 50 m (or the accuracy of the position, if that is larger)
  since the last position sent to that friend, or when 15 minutes have passed. In Significant mode the
  app looks for a position only every 500 m, and 5 minutes after the last one, then every 14 minutes. Never more than once a
  minute, or once every 10 seconds if it has moved 250 m or the user picked Move mode. Android can
  delay the 15 minutes.
- Leaves the 15 minute message out while it could not notice a movement, such as when location is off
  or in Manual mode.
- Sends the 15 minute messages that are due within 7 minutes of each other together.
- After a failed request, waits 1, 2, 4, 8 and then 15 minutes, and at least 6 hours for what is not
  urgent, such as what is repeated once a day. New positions do not shorten the wait.
  Without a network it makes no request.
- Sends `DELETE` when the user stops sharing or pauses recording. If that fails, it tries again, with
  the same waits, until the last message has ended.
- Waits for news from friends' mailboxes, and from those where a request can come, with one open
  connection to each relay, only while the map is on screen. It connects again when the phone changes
  network, and within 30 seconds if the connection ends.
- Fetches the mailboxes every 30 seconds instead where that does not work, and always for a friend who may
  still use version 1. A relay that answers 404 is not tried again until the app is unlocked the next time.
- Reads accept and end messages in the same requests as positions, so a friend costs no more requests
  than before. A friend who has not answered yet is read in the same way.
- Shows the fingerprint and whether the user has compared it.
- Looks for requests every 5 seconds while the code is on the screen. While that code is still good, it
  also looks when the map opens and then every 5 minutes, only while the map is on screen, in case there
  is no open connection.
- Sends what is repeated once a day when the phone is awake anyway: when a position is recorded or sent,
  or the app is opened. It never sets an alarm for it.
- Always shows how old a position is. Keeps friends' positions in memory only.

## Test vectors

Alice asks Bob. The identity keys are Alice's and Bob's under Version 1 below. Alice's message 0 is not
shown, so that Bob has to step past a missed one.

- Alice asking key, private (hex): `2709e9e788806c9bc5412b977c685401e2a71d654743b55c507acd1c2de6c937`
- Bob approving key, private (hex): `740ff17b0710c4076723efbdebc24df72fbbccc6d1c031c2f1a83e7da000ae62`
- Alice next ratchet key, private (hex): `58faa7c6786b2355b54b1cc14baf5f60e08fe2a40d57b65346002e16719c3b1e`
- Id (hex): `a1a2a3a4a5a6a7a8`
- Token: `AAECAwQFBgcICQoLDA0ODw`
- Request mailbox: `wkwbDuHI7nracUswNXHXwLXuFQHywvgmfiZ51lduZSk`
- Outer key (hex): `9c2b35820b9b7e0404b97fcf4753686ac4bba6b32753ac1ff1d1b53089a7d9b5`
- Inner key (hex): `7210914a3c3b18e01db545f95b3f9cacdd7151da025d8e4b5ad021db58e80ecd`
- Request plaintext (hex): `02a1a2a3a4a5a6a7a8000001a2ae5c150003c79c957f6c2676cf43cb8c07260cf1d5242412678c75541e5cab05b12c7d6ce8190468747470733a2f2f72656c61792e6578616d706c652e636f6dc38573650000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000`
- Request, inner nonce 00 to 0b, outer nonce 0c to 17 (hex): `0c0d0e0f1011121314151617a44c67a9b1f18e8ed24e3ba31ed7143fad6f28a5acf9d7beadbcde6eabe125e4ebcb51e8d8fa6e40d03da089153c061f2459d0bc33ccb933808f249530432b1032cb9e3793513529f719fca020dd0dd18ca511b353610dddfb96d0a8e7d9976875dc5275ac7d61b35b20dcf9bbc76eaff3ed4fb25eeab22c36750d4dacfd615076e7ce59d405efad4aa67937129e0d66e7cdb5eed45b8a82f5dad781464a8b68c5c11b6af0e68e6b65ca1f6d23ffebf6a04446c15013b1ff24af09559abafc91fb7b66bf233a4f937d9a2c9555bb7454f1c74e6bd7c75a6f7b7124e0f1fc89d13a1e47dc68929bec7b5d7fddd47e077a4e9a8b81`
- Header key, Bob to Alice (hex): `a8da464d912a49581059f9a534ea2be0fd8698ce834ced5c0411bf138fb3e78e`
- Mailbox, Bob to Alice, version 2: `uPTM_ctZX7rua_-bqiCUctrfG0m7M99VK6bu5-C7UXY`
- End proof, Bob to Alice (hex): `b2bc705f87bc0847b31493f8aa9004df68c14c1f69d53cd687f34c63f9102d66`
- Header key, Alice to Bob (hex): `809d2b960bc985077148b4ef29119789cf49dbc825159da41665840eccfc20b9`
- Mailbox, Alice to Bob, version 2: `blVEVL_5bVplP9ADsSo8Cs69lFLvvFg71IOz9W4nJ5o`
- End proof, Alice to Bob (hex): `436012e841864e7a10d06588c07256df7bff94e49a9c1fff4a356531c304cfff`
- Root at the start (hex): `06f1a1982a5ac99eda0bf7e2eeb78817beb48acbf894d9f220a47348b520ea75`
- Chain at the start (hex): `b30cb4715f8faadbf7c3082ec847dd6e6e3cb91d8451b64ab12a28fe45400391`
- Accept plaintext (hex): `020000000000000000000000000001a2ae5c1500000001a2b3827100000000000000000000000000000000000000000000000000000000000000000000000000`
- Bob message 0, accept, nonce 00 to 0b (hex): `000102030405060708090a0b5e62e5c83be3973fadc90dd406726c94f326917bd8d211072eb5c85bc1a2f5e86accc44c5b04f197d521f35e9d213271cb763ca9c7e5916aa46b80fdb4e35f02465d84bc1cf11e2ad6f6d88c0bbdfe54dc2458566e3e532bd81f403cbe69992ee8f7509549bd59d5313467a10ee68262231cf3f6c22d70762f4fff79ab0a5fcb7113439aaf`
- Alice sending chain after reading it (hex): `17b9b149f88eac79e98dfaa072b115f8307bf57c3ac7d4d418a0616fff407326`
- Alice message 1, the position above, nonce 0c to 17 (hex): `0c0d0e0f10111213141516175c36c87a4107c3dcf760a06f4a3d27392ff50ab5af4cd34224780d4734ad6f1c0f1cd989c454350e02f61df58d0991dc7a78c90a4b039f51aa1d78c0b26c6407a57d0b1dffbf6811ebf35b6f80079fa1f790d72b47811380e2559041ac543fb8f15c7d686724842b50b37b96b456414c533ad0e7ff249a67eba5a94609d99c8261163f4041`
- Fingerprint: `35873 78483 37920 31040 35066 66158 88304 30443 75674 15812 92514 59917`
- Upgrade token: `Ds-EwLDYNo_0InbiUS1kew`
- The position above with 63 percent, charging, 4.8 km/h, 212 degrees, 642 m and mobile data (hex): `0100000c000001a2ae5c1500000001a2ae5c1cd0000001a2ae930380404e32786c22680a40154db8bac710cb4002003100d5066a020000000000000000000000`

## Version 1

Used up to version 0.9.0, and with friends who have not updated. The keys never change, so whoever gets a
private key can read all recorded traffic of that friend. That is why there is a version 2. Each phone
scanned the other's code, which had `v=1` and no `t`.

For each direction, with `S` the sender's and `R` the receiver's 65 byte public key:

    secret  = ECDH(P-256), the 32 byte x coordinate
    key     = HKDF(secret, "locationr/v1/key" || S || R)
    mailbox = HKDF(secret, "locationr/v1/box" || S || R)

The plaintext is a position as above, with 1 as the first byte.

    message = nonce (12 random bytes) || AES-256-GCM(key, nonce, plaintext, aad = "locationr/v1" || mailbox)

The message is 92 bytes, with the 16 byte tag last. The receiver refuses a message that does not
decrypt, has another version, was sent earlier than the newest one seen from this friend, or has an
end time that has passed.

### Test vectors for version 1

Alice sends to Bob.

- Alice private key (hex): `e72877d4dbbabf0a8842d90fd599644428d3d8dce5430688e5849f215b7ceaf2`
- Bob private key (hex): `4c5517f0f5d99be71844bfbde671161f2e2c36c108f90372f82cefe0777f5abd`
- Alice public key: `BL6hrdDrJEVBVPoVcZwkHZNxzQg0kx3AG7TLI_lQNDijXQoJ0uQ3u54wawHkiXR9APOHiTh67nbUArl02lWqz9o`
- Bob public key: `BKOKWfEMht3T5kdyZdS3cD_yTKk0nL-jRVOYGWFAGJAXRcy8El6OUmG_ifsE2vcCPapGfr9uw8XRkXTK9bYdjhk`
- Shared secret (hex): `daee3bf06cfc873b0d65f26cd60670883e1add32b880615f623efc52daee6d96`
- Key, Alice to Bob (hex): `5b3fa409c1b06f8040bee53c7c6bcd6bf481c987d59814537a007effd7febba0`
- Mailbox, Alice to Bob: `W9g5VYe8wtgqHrgsgVDk8vjmw_ON1wep3-cgyqRVEys`
- Plaintext (hex): `0100000c000001a2ae5c1500000001a2ae5c1cd0000001a2ae930380404e32786c22680a40154db8bac710cb0000000000000000000000000000000000000000`
- Nonce (hex): `000102030405060708090a0b`
- Message (hex): `000102030405060708090a0b271b6f6bc5359f2825ec3149d66b3970716bb8f75969400e6d3e1844c9a685b900a44653fbbf40dc3cb7ce9a4db2f8788fa12ca00fb2dff732a679338ac8cce99e350c21d0d86e4b0a8d16d216e83358`
